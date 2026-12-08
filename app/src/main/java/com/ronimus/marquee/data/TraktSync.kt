package com.ronimus.marquee.data

import android.util.Log
import com.ronimus.marquee.BuildConfig
import com.ronimus.marquee.model.Library
import com.ronimus.marquee.model.Movie
import com.ronimus.marquee.model.Show
import com.ronimus.marquee.model.Title
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient

sealed interface TraktState {
    data object NotConfigured : TraktState
    data object SignedOut : TraktState
    data class Activating(val code: DeviceCode) : TraktState
    data class SignedIn(val username: String) : TraktState
}

/**
 * Glue between Marquee and Trakt: sign-in, scrobbling from the built-in player, pushing "mark
 * watched", and a two-way watched sync plus watchlist → My List import. Every call is best-effort:
 * Trakt being down never blocks playback.
 */
class TraktSync(
    private val http: OkHttpClient,
    private val settings: SettingsStore,
    private val library: LibraryRepository,
    private val userState: UserStateStore,
    private val scope: CoroutineScope,
) {
    private val json = Json { ignoreUnknownKeys = true }
    private val _state = MutableStateFlow<TraktState>(initialState())
    val state: StateFlow<TraktState> = _state.asStateFlow()
    private val _lastSync = MutableStateFlow<String?>(null)
    val lastSync: StateFlow<String?> = _lastSync.asStateFlow()

    private val clientId get() = BuildConfig.TRAKT_CLIENT_ID.ifBlank { settings.secret("trakt_client_id") }
    private val clientSecret get() = BuildConfig.TRAKT_CLIENT_SECRET.ifBlank { settings.secret("trakt_client_secret") }
    // Trakt's newer apps are public (PKCE) clients with no secret: only the Client ID is required.
    val hasBuiltInClient: Boolean get() = BuildConfig.TRAKT_CLIENT_ID.isNotBlank()

    private fun tokens(): TraktTokens? = settings.secret("trakt_tokens").takeIf { it.isNotBlank() }
        ?.let { runCatching { json.decodeFromString(TraktTokens.serializer(), it) }.getOrNull() }

    private fun client(): Trakt? {
        if (clientId.isBlank()) return null
        return Trakt(http, clientId, clientSecret, ::tokens) { t ->
            settings.setSecret("trakt_tokens", t?.let { json.encodeToString(TraktTokens.serializer(), it) } ?: "")
        }
    }

    private fun initialState(): TraktState = when {
        clientId.isBlank() -> TraktState.NotConfigured
        tokens() == null -> TraktState.SignedOut
        else -> TraktState.SignedIn(settings.secret("trakt_username"))
    }

    fun refreshState() { _state.value = initialState() }

    fun setClient(id: String, secret: String) {
        settings.setSecret("trakt_client_id", id.trim())
        settings.setSecret("trakt_client_secret", secret.trim())
        refreshState()
    }

    /** Starts device sign-in; the code shows on screen while we poll in the background. */
    fun signIn(onError: (String) -> Unit) = scope.launch(Dispatchers.IO) {
        val c = client() ?: return@launch onError("Trakt app credentials are missing")
        try {
            val code = c.requestDeviceCode()
            _state.value = TraktState.Activating(code)
            val deadline = System.currentTimeMillis() + code.expiresInSec * 1000L
            while (System.currentTimeMillis() < deadline && _state.value is TraktState.Activating) {
                delay(code.intervalSec * 1000L)
                try {
                    c.pollDeviceToken(code)
                    val name = runCatching { c.username() }.getOrDefault("")
                    settings.setSecret("trakt_username", name)
                    _state.value = TraktState.SignedIn(name)
                    syncNow()
                    return@launch
                } catch (_: TraktAuthPending) {
                }
            }
            if (_state.value is TraktState.Activating) { refreshState(); onError("The code expired — try again") }
        } catch (e: Exception) {
            refreshState()
            onError(e.message ?: "Trakt sign-in failed")
        }
    }

    fun cancelSignIn() = refreshState()

    fun signOut() {
        client()?.signOut()
        settings.setSecret("trakt_username", "")
        refreshState()
    }

    private val signedIn get() = _state.value is TraktState.SignedIn

    // --- items

    fun itemFor(title: Title, fileKey: String?): TraktItem? {
        val tmdb = title.meta?.tmdbId?.takeIf { it > 0 } ?: return null
        return when (title) {
            is Movie -> TraktItem.MovieItem(tmdb)
            is Show -> title.episodes.firstOrNull { it.file.key == fileKey }?.let { TraktItem.EpisodeItem(tmdb, it.season, it.episode) }
        }
    }

    private fun itemsForKeys(keys: Collection<String>, lib: Library): List<TraktItem> {
        val set = keys.toSet()
        val movies = lib.movies.filter { it.file.key in set }.mapNotNull { itemFor(it, it.file.key) }
        val eps = lib.shows.flatMap { s -> s.episodes.filter { it.file.key in set }.mapNotNull { itemFor(s, it.file.key) } }
        return movies + eps
    }

    // --- scrobbling (built-in player)

    fun scrobble(action: String, item: TraktItem?, progress: Float) {
        if (!signedIn || item == null || !settings.current.traktScrobble || !onMainProfile) return
        scope.launch(Dispatchers.IO) { runCatching { client()?.scrobble(action, item, progress) }.onFailure { Log.w(TAG, "scrobble $action failed", it) } }
    }

    /** Mark watched / unwatched in Marquee (or an external player finished). */
    fun pushWatched(keys: Collection<String>, watched: Boolean) {
        if (!signedIn || !settings.current.traktSyncWatched || !onMainProfile) return
        scope.launch(Dispatchers.IO) {
            val items = itemsForKeys(keys, library.library.value)
            if (items.isEmpty()) return@launch
            runCatching { if (watched) client()?.addToHistory(items) else client()?.removeFromHistory(items) }
                .onFailure { Log.w(TAG, "history push failed", it) }
        }
    }

    // --- sync

    /**
     * Two-way watched sync: Trakt's watched → Marquee, Marquee's watched that Trakt lacks → Trakt.
     * Watchlist → My List (adds only; nothing is removed from My List).
     */
    suspend fun syncNow(): String = withContext(Dispatchers.IO) {
        val c = client() ?: return@withContext "Trakt isn't set up"
        if (!signedIn) return@withContext "Not signed in"
        if (!onMainProfile) return@withContext "Trakt syncs the main profile only"
        try {
            val lib = library.library.value
            val st = userState.state.value
            var pulled = 0
            var pushed = 0
            var listed = 0
            if (settings.current.traktSyncWatched) {
                val w = c.watched()
                val toMark = mutableListOf<String>()
                val toPush = mutableListOf<TraktItem>()
                lib.movies.forEach { m ->
                    val tmdb = m.meta?.tmdbId?.takeIf { it > 0 } ?: return@forEach
                    val local = st.progress[m.file.key]?.watched == true
                    if (tmdb in w.movies && !local) toMark += m.file.key
                    if (local && tmdb !in w.movies) toPush += TraktItem.MovieItem(tmdb)
                }
                lib.shows.forEach { s ->
                    val tmdb = s.meta?.tmdbId?.takeIf { it > 0 } ?: return@forEach
                    s.episodes.forEach { e ->
                        val onTrakt = Triple(tmdb, e.season, e.episode) in w.episodes
                        val local = st.progress[e.file.key]?.watched == true
                        if (onTrakt && !local) toMark += e.file.key
                        if (local && !onTrakt) toPush += TraktItem.EpisodeItem(tmdb, e.season, e.episode)
                    }
                }
                if (toMark.isNotEmpty()) userState.setWatched(toMark, true)
                if (toPush.isNotEmpty()) toPush.chunked(200).forEach { c.addToHistory(it) }
                pulled = toMark.size
                pushed = toPush.size
            }
            if (settings.current.traktImportWatchlist) {
                val (wm, ws) = c.watchlist()
                lib.titles.filter { t ->
                    val id = t.meta?.tmdbId ?: return@filter false
                    !st.isFavorite(t.id) && ((t is Movie && id in wm) || (t is Show && id in ws))
                }.forEach { userState.toggleFavorite(it.id); listed++ }
            }
            val msg = "Synced: $pulled marked watched from Trakt, $pushed sent to Trakt, $listed added to My List"
            settings.lastTraktSyncMs = System.currentTimeMillis()
            _lastSync.value = msg
            msg
        } catch (e: Exception) {
            Log.w(TAG, "sync failed", e)
            ("Trakt sync failed: ${e.message}").also { _lastSync.value = it }
        }
    }

    /** On launch: sync if signed in and it's been a while. */
    /** Trakt is one account: only the main profile's watching is sent to it or filled from it. */
    private val onMainProfile: Boolean get() = settings.current.activeProfile == Profile.MAIN

    fun syncIfDue() {
        if (!signedIn || !onMainProfile) return
        if (System.currentTimeMillis() - settings.lastTraktSyncMs < 3 * 3_600_000L) return
        scope.launch { delay(15_000); syncNow() }
    }

    companion object {
        private const val TAG = "TraktSync"
    }
}
