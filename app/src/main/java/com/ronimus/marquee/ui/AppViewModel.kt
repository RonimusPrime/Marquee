package com.ronimus.marquee.ui

import android.app.Application
import android.content.Intent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.ronimus.marquee.MarqueeApp
import com.ronimus.marquee.data.AppSettings
import com.ronimus.marquee.data.NasConnection
import com.ronimus.marquee.data.NasConnections
import com.ronimus.marquee.smb.SmbBrowser
import com.ronimus.marquee.data.FallbackMode
import com.ronimus.marquee.data.HomeTab
import com.ronimus.marquee.data.Rows
import com.ronimus.marquee.data.RenamePlan
import com.ronimus.marquee.data.ShowRenamePlan
import com.ronimus.marquee.data.Tmdb
import kotlinx.coroutines.withContext
import kotlinx.coroutines.ensureActive
import com.ronimus.marquee.model.Episode
import com.ronimus.marquee.model.Movie
import com.ronimus.marquee.model.Show
import com.ronimus.marquee.model.Source
import com.ronimus.marquee.model.SourceType
import com.ronimus.marquee.model.Title
import com.ronimus.marquee.model.VideoFile
import com.ronimus.marquee.player.ExternalPlayers
import com.ronimus.marquee.player.ExternalResult
import com.ronimus.marquee.player.PlayerChoice
import com.ronimus.marquee.player.PlayerOption
import com.ronimus.marquee.data.defaultPlayer
import com.ronimus.marquee.data.externalOption
import com.ronimus.marquee.smb.SmbCredentials
import com.ronimus.marquee.stream.HttpRange
import com.ronimus.marquee.stream.StreamService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.Job
import com.ronimus.marquee.data.NfoWriter
import com.ronimus.marquee.data.LibraryRepository
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import com.ronimus.marquee.data.forProfile
import com.ronimus.marquee.data.Profile
import com.ronimus.marquee.data.Pin
import kotlinx.coroutines.launch

sealed interface Screen {
    data class Home(val tab: HomeTab = HomeTab.HOME) : Screen
    data class Details(val titleId: String) : Screen
    data object Search : Screen
    data object Settings : Screen
    data class Collection(val id: String) : Screen
    data class Person(val id: Int, val name: String) : Screen
    data class Player(val request: PlayRequest) : Screen
    data object Stats : Screen
    data object History : Screen
    data object Wanted : Screen
    data object Help : Screen
    /** The tablet as a remote for Marquee on a TV. */
    data class Remote(val device: com.ronimus.marquee.data.RemoteLink.Device) : Screen
}

/** A request to play [titleId] starting at [episodeKey] (shows) from [startMs]. */
/** [extraPath], when set, plays that local extra (trailer, featurette…) of the film instead of the film. */
data class PlayRequest(
    val titleId: String, val episodeKey: String?, val startMs: Long, val extraPath: String? = null,
    /** Shows: play every episode in a random order. Built-in player only. */
    val shuffleSeed: Long? = null,
    /** Explicit cinema session: remaining movie IDs, empty means stop at this film; null means normal playback. */
    val cinemaRemaining: List<String>? = null,
)

/** Shown when the user must pick a player ("Ask every time", or built-in can't decode). */
data class PlayerPrompt(val request: PlayRequest, val reason: String?, val includeBuiltIn: Boolean)

class AppViewModel(app: Application) : AndroidViewModel(app) {
    private val c = (app as MarqueeApp).container
    val settings: StateFlow<AppSettings> = c.settings.settings
    /** The library as the current profile sees it (a kids profile sees only what its rating allows). */
    val library: StateFlow<com.ronimus.marquee.model.Library> =
        kotlinx.coroutines.flow.combine(
            c.library.library,
            c.settings.settings.map { it.currentProfile }.distinctUntilChanged(),
        ) { lib, p -> lib.forProfile(p) }
            .stateIn(viewModelScope, kotlinx.coroutines.flow.SharingStarted.Eagerly,
                c.library.library.value.forProfile(c.settings.current.currentProfile))
    val scan = c.library.scan
    val userState = c.userState.state
    val syncError = c.userState.lastSyncError

    private val _backStack = MutableStateFlow<List<Screen>>(listOf(Screen.Home()))
    val backStack: StateFlow<List<Screen>> = _backStack.asStateFlow()

    private val _prompt = MutableStateFlow<PlayerPrompt?>(null)
    val prompt: StateFlow<PlayerPrompt?> = _prompt.asStateFlow()

    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message.asStateFlow()

    val searchQuery = MutableStateFlow("")

    /** The last searches that led somewhere (a title opened), newest first; kept on this device. */
    private val searchPrefs by lazy { getApplication<Application>().getSharedPreferences("searches", android.content.Context.MODE_PRIVATE) }
    private val _recentSearches by lazy { MutableStateFlow(searchPrefs.getString("recent", "").orEmpty().split('\n').filter { it.isNotBlank() }) }
    val recentSearches: StateFlow<List<String>> get() = _recentSearches
    fun rememberSearch(query: String) {
        val q = query.trim().takeIf { it.length >= 2 } ?: return
        val list = (listOf(q) + _recentSearches.value.filterNot { it.equals(q, ignoreCase = true) }).take(8)
        _recentSearches.value = list
        searchPrefs.edit().putString("recent", list.joinToString("\n")).apply()
    }
    fun clearRecentSearches() { _recentSearches.value = emptyList(); searchPrefs.edit().remove("recent").apply() }

    private val _voiceRequests = Channel<Unit>(Channel.CONFLATED)
    val voiceRequests = _voiceRequests.receiveAsFlow()

    /** Opens Android's speech recogniser; the result lands in [searchQuery]. */
    fun startVoiceSearch() { _voiceRequests.trySend(Unit) }

    private val _voiceListening = MutableStateFlow(false)
    val voiceListening: StateFlow<Boolean> = _voiceListening.asStateFlow()
    fun setVoiceListening(on: Boolean) { _voiceListening.value = on }

    fun onVoiceResult(text: String?) {
        if (!text.isNullOrBlank()) searchQuery.value = text.trim()
    }

    /** Intents for MainActivity to launch for a result. */
    private val _launches = Channel<Intent>(Channel.BUFFERED)
    val launches = _launches.receiveAsFlow()

    private data class PendingExternal(val fileKey: String, val player: PlayerChoice, val startMs: Long)
    private var pendingExternal: PendingExternal? = null

    sealed interface UpdateState {
        data object Idle : UpdateState
        data object Checking : UpdateState
        data object UpToDate : UpdateState
        data class Available(val info: com.ronimus.marquee.data.UpdateInfo) : UpdateState
        data class Downloading(val progress: Float) : UpdateState
        data class Failed(val message: String) : UpdateState
    }

    private val _update = MutableStateFlow<UpdateState>(UpdateState.Idle)
    val update: StateFlow<UpdateState> = _update.asStateFlow()
    /** Set when a launch-time check finds an update, so MainActivity can offer it once. */
    val updatePrompt = MutableStateFlow<com.ronimus.marquee.data.UpdateInfo?>(null)

    // --- configuration backup

    sealed interface BackupUi {
        data object Idle : BackupUi
        data object Working : BackupUi
        data class NeedPassphrase(val bytes: ByteArray) : BackupUi
        data class ConfirmRestore(val snapshot: com.ronimus.marquee.data.ConfigSnapshot, val passphrase: String?) : BackupUi
        data class Failed(val message: String) : BackupUi
    }

    private val _backupUi = MutableStateFlow<BackupUi>(BackupUi.Idle)
    val backupUi: StateFlow<BackupUi> = _backupUi.asStateFlow()

    fun backupPassphrase(): String = c.settings.backupPassphrase
    fun lastBackupMs(): Long = c.settings.lastBackupMs

    fun backupNow(passphrase: String) = viewModelScope.launch {
        _backupUi.value = BackupUi.Working
        try {
            require(passphrase.isNotBlank()) { "Enter a backup passphrase to protect your NAS logins and tokens" }
            c.settings.backupPassphrase = passphrase
            c.backup.backupNow()
            updateSettings { it.copy(autoBackup = true) }
            _message.value = "Backed up to the NAS (encrypted)"
            _backupUi.value = BackupUi.Idle
        } catch (e: Exception) {
            _backupUi.value = BackupUi.Failed(e.message ?: e.javaClass.simpleName)
        }
    }

    fun startRestore() = viewModelScope.launch {
        _backupUi.value = BackupUi.Working
        try {
            val bytes = c.backup.readBackup()
            _backupUi.value = if (com.ronimus.marquee.data.ConfigBackup.isEncrypted(bytes)) BackupUi.NeedPassphrase(bytes)
            else BackupUi.ConfirmRestore(com.ronimus.marquee.data.ConfigBackup.decode(bytes, null), null)
        } catch (e: Exception) {
            _backupUi.value = BackupUi.Failed(e.message ?: e.javaClass.simpleName)
        }
    }

    fun unlockBackup(bytes: ByteArray, passphrase: String) = viewModelScope.launch {
        _backupUi.value = try {
            val snap = withContext(Dispatchers.Default) { com.ronimus.marquee.data.ConfigBackup.decode(bytes, passphrase) }
            BackupUi.ConfirmRestore(snap, passphrase)
        } catch (e: com.ronimus.marquee.data.WrongPassphraseException) {
            BackupUi.Failed(e.message!!)
        } catch (e: Exception) {
            BackupUi.Failed(e.message ?: e.javaClass.simpleName)
        }
    }

    fun applyRestore(snapshot: com.ronimus.marquee.data.ConfigSnapshot, passphrase: String?) = viewModelScope.launch(Dispatchers.IO) {
        c.backup.restore(snapshot, passphrase)
        snapshot.settings.sources.filter { it.type == SourceType.SMB }.map { it.host }.distinct().forEach(c.watcher::refresh)
        _backupUi.value = BackupUi.Idle
        _message.value = "Settings restored from ${snapshot.fromDevice}. Rescanning…"
        rescan(waitForCurrent = true)
    }

    fun dismissBackupUi() { _backupUi.value = BackupUi.Idle }

    // --- online subtitles

    fun hasOpenSubtitles() = c.settings.openSubtitlesKey.isNotBlank()
    fun setOpenSubtitlesKey(v: String) { c.settings.openSubtitlesKey = v }
    fun setOpenSubtitlesPassword(v: String) { c.settings.openSubtitlesPassword = v }
    fun hasOpenSubtitlesPassword() = c.settings.openSubtitlesPassword.isNotBlank()

    private fun openSubtitles() = com.ronimus.marquee.data.OpenSubtitles(
        c.http, c.settings.openSubtitlesKey, settings.value.openSubtitlesUser, c.settings.openSubtitlesPassword,
    )

    val subtitleTest = MutableStateFlow<String?>(null)

    fun testOpenSubtitles() = viewModelScope.launch {
        subtitleTest.value = "Testing…"
        subtitleTest.value = try {
            if (!hasOpenSubtitles()) "No API key set yet"
            else withContext(Dispatchers.IO) { openSubtitles().test(settings.value.subtitleLanguages) }
        } catch (e: Exception) {
            "Failed: ${e.message ?: e.javaClass.simpleName}"
        }
    }

    /** Searches for the video in [request]: by TMDB id (movie) or show id + season/episode. */
    suspend fun searchSubtitles(request: PlayRequest, fileKey: String): List<com.ronimus.marquee.data.SubtitleResult> = withContext(Dispatchers.IO) {
        if (!hasOpenSubtitles()) throw IllegalStateException("Add an OpenSubtitles API key in Settings → Subtitles")
        val title = library.value.find(request.titleId)
        val langs = settings.value.subtitleLanguages.ifBlank { "en" }
        val os = openSubtitles()
        val file = when (title) {
            is Show -> title.episodes.firstOrNull { it.file.key == fileKey }?.file
            is Movie -> title.allFiles.firstOrNull { it.key == fileKey }
            null -> null
        }
        // A renamed or alternate edition still has its own content fingerprint. Only the hash,
        // not media bytes, is sent with the existing subtitle search.
        val hash = file?.let { f ->
            try {
                c.fs.open(f.host, f.share, f.path).use { source ->
                    com.ronimus.marquee.data.MovieHash.calculate(source.size, source::read)
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                android.util.Log.w("Marquee", "Subtitle fingerprint unavailable; searching by title", e)
                null
            }
        }
        when (title) {
            is Show -> {
                val ep = title.episodes.firstOrNull { it.file.key == fileKey }
                os.search(null, title.meta?.tmdbId?.takeIf { it > 0 }, ep?.season, ep?.episode,
                    "${title.displayTitle} ${ep?.code.orEmpty()}", langs, movieHash = hash)
            }
            is Movie -> os.search(title.meta?.tmdbId?.takeIf { it > 0 }, null, null, null,
                listOfNotNull(title.displayTitle, title.displayYear?.toString()).joinToString(" "), langs, movieHash = hash)
            null -> emptyList()
        }
    }

    /** Downloads, saves next to the video on the NAS, and returns the new file's path. */
    /**
     * Fetches subtitles in [lang] for a foreign-language video that has none in the user's languages.
     * Returns the saved path, or null when OpenSubtitles had nothing suitable. Throws on network/account errors.
     */
    suspend fun autoSubtitle(request: PlayRequest, fileKey: String, lang: String): String? = withContext(Dispatchers.IO) {
        val results = searchSubtitles(request, fileKey)
        val best = com.ronimus.marquee.data.AutoSubs.best(results, lang) ?: return@withContext null
        downloadSubtitle(fileKey, best)
    }

    suspend fun downloadSubtitle(fileKey: String, result: com.ronimus.marquee.data.SubtitleResult): String = withContext(Dispatchers.IO) {
        val bytes = openSubtitles().download(result.fileId)
        c.library.addSubtitle(fileKey, result.language, bytes)
    }

    suspend fun refreshSubtitles(fileKey: String): List<String> = c.library.refreshSubtitles(fileKey)

    fun hasGithubToken() = c.settings.githubToken.isNotBlank()

    fun setGithubToken(token: String) {
        c.settings.githubToken = token
        checkForUpdates(manual = true)
    }

    fun checkForUpdates(manual: Boolean) = viewModelScope.launch {
        val token = c.settings.githubToken
        if (_update.value is UpdateState.Checking || _update.value is UpdateState.Downloading) return@launch
        _update.value = UpdateState.Checking
        _update.value = try {
            val info = c.updater.check(token)
            if (info != null) {
                if (!manual) updatePrompt.value = info
                UpdateState.Available(info)
            } else UpdateState.UpToDate
        } catch (e: Exception) {
            UpdateState.Failed(e.message ?: e.javaClass.simpleName)
        }
    }

    fun installUpdate(info: com.ronimus.marquee.data.UpdateInfo) = viewModelScope.launch {
        if (_update.value is UpdateState.Downloading || _update.value is UpdateState.Checking) return@launch
        updatePrompt.value = null
        _update.value = UpdateState.Downloading(0f)
        try {
            c.updater.downloadAndInstall(c.settings.githubToken, info) { p -> _update.value = UpdateState.Downloading(p) }
            _update.value = UpdateState.Available(info) // Android's installer takes over from here
        } catch (e: Exception) {
            _update.value = UpdateState.Failed(e.message ?: e.javaClass.simpleName)
        }
    }

    val trakt = c.trakt

    init {
        // Whatever changes the active profile (switching, or restoring a backup), progress follows it.
        viewModelScope.launch {
            settings.map { it.activeProfile }.distinctUntilChanged().collect { id -> c.userState.switchTo(id) }
        }
        c.trakt.syncIfDue()
        checkForUpdates(manual = false)
        val stale = System.currentTimeMillis() - library.value.scannedAtMs > 6 * 3_600_000L
        if (settings.value.sources.isNotEmpty() && stale) rescan()
        // A TV app stays open for hours: keep checking for new media while it's running.
        viewModelScope.launch {
            while (true) {
                kotlinx.coroutines.delay(30 * 60_000L)
                val old = System.currentTimeMillis() - library.value.scannedAtMs > 6 * 3_600_000L
                if (!c.playbackActive.value && settings.value.sources.isNotEmpty() && old && scan.value !is com.ronimus.marquee.data.ScanState.Scanning) rescan()
            }
        }
    }

    /** When Marquee first saw each file (by key); drives the NEW badge. */
    val firstSeen = c.library.firstSeen

    // --- navigation

    fun navigate(screen: Screen) = _backStack.update { it + screen }

    fun replaceTop(screen: Screen) = _backStack.update { it.dropLast(1) + screen }

    /** @return false when already at the root, so the activity can finish. */
    fun back(): Boolean {
        val stack = _backStack.value
        if (stack.size <= 1) {
            // Back from Movies/Shows/My List goes to Home before leaving the app.
            val top = stack.firstOrNull() as? Screen.Home
            if (top != null && top.tab != HomeTab.HOME) { goHome(); return true }
            return false
        }
        _backStack.update { it.dropLast(1) }
        return true
    }

    fun setTab(tab: HomeTab) = _backStack.update { listOf(Screen.Home(tab)) }

    /**
     * Where Home was left: scroll positions and the focused poster, per tab and filter, so Back from a
     * film's page returns to the same row and poster. Kept in memory only (a fresh start begins at the top).
     */
    class HomeMemory {
        var listIndex = 0
        var listOffset = 0
        val rowScroll = HashMap<String, Pair<Int, Int>>()
        var focusRow: String? = null
        var focusId: String? = null
    }
    // Search queries can create a new entry on every keystroke. Bound retained navigation state.
    private val homeMemories = object : LinkedHashMap<String, HomeMemory>(128, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, HomeMemory>?): Boolean = size > 128
    }
    fun homeMemory(key: String): HomeMemory = homeMemories.getOrPut(key) { HomeMemory() }

    fun goHome() = _backStack.update { listOf(Screen.Home(HomeTab.HOME)) }

    /** Opens Search/Settings without stacking duplicates when hopping between them. */
    fun openTop(screen: Screen) = _backStack.update { stack ->
        val trimmed = stack.dropLastWhile { it == Screen.Search || it == Screen.Settings }
        if (trimmed.lastOrNull() == screen) trimmed else trimmed + screen
    }

    fun showMessage(text: String?) { _message.value = text }

    // --- library / state

    fun rescan(waitForCurrent: Boolean = false) = viewModelScope.launch(Dispatchers.IO) {
        try {
            c.library.scan(waitForCurrent = waitForCurrent)
            c.userState.syncNow()
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            android.util.Log.e("AppViewModel", "scan failed", e)
            _message.value = "Scan failed: ${e.message ?: e.javaClass.simpleName}"
        }
    }

    fun onForeground() = viewModelScope.launch(Dispatchers.IO) { c.userState.syncNow() }

    fun toggleFavorite(titleId: String) = c.userState.toggleFavorite(titleId)

    /** The quick-actions menu (hold OK on a poster). */
    private val _titleMenu = MutableStateFlow<Title?>(null)
    val titleMenu: StateFlow<Title?> = _titleMenu.asStateFlow()
    fun openTitleMenu(t: Title) { _titleMenu.value = t }
    fun closeTitleMenu() { _titleMenu.value = null }

    /** A poster-menu action that opens on the film's page (its dialogs live there). */
    private var detailsAction: Pair<String, String>? = null
    fun openDetailsFor(titleId: String, action: String) { detailsAction = titleId to action; navigate(Screen.Details(titleId)) }
    fun takeDetailsAction(titleId: String): String? = detailsAction?.takeIf { it.first == titleId }?.second.also { detailsAction = null }

    /** Delete from the poster menu: the same two-step dialog as on the film's page. */
    private val _deleteRequest = MutableStateFlow<Movie?>(null)
    val deleteRequest: StateFlow<Movie?> = _deleteRequest.asStateFlow()
    fun askDelete(m: Movie) { _deleteRequest.value = m }
    fun closeDelete() { _deleteRequest.value = null }

    fun createCollection(name: String, firstTitleId: String?) = c.userState.createCollection(name, firstTitleId)
    fun toggleInCollection(collectionId: String, titleId: String, name: String = "") = c.userState.toggleInCollection(collectionId, titleId, name)
    fun renameCollection(collectionId: String, name: String) = c.userState.renameCollection(collectionId, name)
    fun setCollectionArt(collectionId: String, name: String, poster: String?, backdrop: String?) =
        c.userState.setCollectionArt(collectionId, name, poster, backdrop)
    fun setCollectionOnHome(collectionId: String, onHome: Boolean) = c.userState.setCollectionOnHome(collectionId, onHome)

    /** Where your own collection pictures go: <first NAS share>/.marquee/collections, created on first look. */
    data class CollectionArtFolder(val display: String, val images: List<String>)

    suspend fun collectionArtFolder(): CollectionArtFolder? = withContext(Dispatchers.IO) {
        val src = c.settings.current.sources.firstOrNull { it.type == com.ronimus.marquee.model.SourceType.SMB } ?: return@withContext null
        val dir = ".marquee/collections"
        val display = "\\\\${src.host}\\${src.share}\\.marquee\\collections"
        runCatching {
            if (!c.smb.folderExists(src.host, src.share, dir)) {
                if (!c.smb.folderExists(src.host, src.share, ".marquee")) c.smb.mkdir(src.host, src.share, ".marquee")
                c.smb.mkdir(src.host, src.share, dir)
            }
            val images = c.smb.list(src.host, src.share, dir)
                .filter { !it.isDirectory && it.name.substringAfterLast('.', "").lowercase() in setOf("jpg", "jpeg", "png", "webp") }
                .sortedBy { it.name.lowercase() }
                .map { com.ronimus.marquee.smb.SmbUri.build(src.host, src.share, "$dir/${it.name}").toString() }
            CollectionArtFolder(display, images)
        }.getOrElse { e ->
            android.util.Log.w("Marquee", "collection art folder", e)
            CollectionArtFolder(display, emptyList())
        }
    }
    fun deleteCollection(collectionId: String) {
        c.userState.deleteCollection(collectionId)
        back()
    }

    fun setIntro(key: String, startMs: Long?, endMs: Long?) = c.userState.setIntro(key, startMs, endMs)
    fun clearIntro(key: String) = c.userState.clearIntro(key)
    fun dismissFromContinue(titleId: String) = c.userState.dismissFromContinue(titleId)
    fun restoreToContinue(titleId: String) = c.userState.restoreToContinue(titleId)

    fun setHidden(titleId: String, hidden: Boolean) = c.userState.setHidden(titleId, hidden)

    fun unhideAll() = c.userState.unhideAll()

    fun loadExtras(titleId: String) = viewModelScope.launch { c.library.loadExtras(titleId) }

    suspend fun artworkChoices(titleId: String) = c.library.artworkChoices(titleId)

    suspend fun setArtwork(titleId: String, poster: String?, backdrop: String?, expectedTmdbId: Int? = null) =
        withContext(Dispatchers.IO) { c.library.setArtwork(titleId, poster, backdrop, expectedTmdbId) }

    fun setWatched(title: Title, watched: Boolean) {
        val keys = when (title) {
            is Movie -> title.allFiles.map { it.key }
            is Show -> title.episodes.map { it.file.key }
        }
        c.userState.setWatched(keys, watched)
        c.trakt.pushWatched(keys, watched)
    }

    fun setEpisodesWatched(episodes: List<Episode>, watched: Boolean) {
        if (episodes.isEmpty()) return
        val keys = episodes.map { it.file.key }
        c.userState.setWatched(keys, watched)
        c.trakt.pushWatched(keys, watched)
    }

    fun setEpisodeWatched(episode: Episode, watched: Boolean) {
        c.userState.setWatched(listOf(episode.file.key), watched)
        c.trakt.pushWatched(listOf(episode.file.key), watched)
    }

    fun traktSignIn() = c.trakt.signIn { _message.value = it }
    fun traktSyncNow() = viewModelScope.launch { _message.value = c.trakt.syncNow() }

    /** Built-in player → Trakt scrobble. [progress] is 0–100. */
    fun scrobble(action: String, titleId: String, fileKey: String, progress: Float) {
        val t = library.value.find(titleId) ?: return
        c.trakt.scrobble(action, c.trakt.itemFor(t, fileKey), progress)
    }

    fun recordProgress(fileKey: String, positionMs: Long, durationMs: Long) =
        c.userState.recordProgress(fileKey, positionMs, durationMs)

    fun rematch(titleId: String) {
        c.library.forgetMetadata(titleId)
        rescan(waitForCurrent = true)
    }

    // --- fix match / rename

    suspend fun planShowRename(show: Show): ShowRenamePlan = c.library.planShowRename(show)

    suspend fun executeShowRename(show: Show, plan: ShowRenamePlan): String {
        val r = c.library.executeShowRename(show, plan)
        c.userState.migrateMany(r.keyMap, r.oldId, r.show.id)
        if (r.oldId != r.show.id) _backStack.update { stack -> stack.map { if (it is Screen.Details && it.titleId == r.oldId) Screen.Details(r.show.id) else it } }
        return r.show.id
    }

    suspend fun listTrash() = c.library.listTrash()
    suspend fun restoreTrash(entry: LibraryRepository.TrashEntry): Int = try {
        c.library.restoreTrash(entry)
    } finally {
        // A partially successful restore also needs a fresh scan, even if another scan was active.
        rescan(waitForCurrent = true)
    }

    suspend fun filesToDelete(movie: Movie): List<String> = c.library.filesToDelete(movie)

    suspend fun deleteMovie(movie: Movie, paths: List<String>) {
        c.library.deleteMovie(movie, paths)
        _backStack.update { stack -> stack.filterNot { it is Screen.Details && it.titleId == movie.id }.ifEmpty { listOf(Screen.Home()) } }
        _message.value = "Moved ${movie.displayTitle} to .marquee/trash on the NAS"
    }

    fun redirect(titleId: String): String? = c.library.redirect(titleId)

    fun hasTmdbKey(): Boolean = settings.value.tmdbKey.isNotBlank()

    suspend fun searchMatches(title: Title, query: String, year: Int?): List<Tmdb.Candidate> = withContext(Dispatchers.IO) {
        val tmdb = c.library.tmdbClient() ?: throw IllegalStateException("Add a TMDB API key in Settings to search")
        if (title is Show) tmdb.searchShows(query, year) else tmdb.searchMovies(query, year)
    }

    /** Saves the match, then writes it into the title's .nfo on the NAS (before any rename, so the rename carries it). */
    suspend fun applyMatch(titleId: String, tmdbId: Int, name: String, year: Int?): Title {
        val t = c.library.applyMatch(titleId, tmdbId, name, year)
        if (tmdbId > 0) {
            _message.value = try {
                when (val r = c.library.writeNfo(titleId)) {
                    is LibraryRepository.NfoOutcome.Written -> "Match saved to ${r.path.substringAfterLast('/')} on the NAS"
                    LibraryRepository.NfoOutcome.Unchanged -> null
                    is LibraryRepository.NfoOutcome.Skipped -> if (r.reason.contains("NAS folders only")) null else "Match saved; .nfo not written: ${r.reason}"
                }
            } catch (e: Exception) {
                "Match saved, but the .nfo couldn't be written: ${e.message ?: e.javaClass.simpleName}"
            }
        }
        return t
    }

    sealed interface NfoUi {
        data object Idle : NfoUi
        data class Working(val done: Int, val total: Int) : NfoUi
        data class Done(val report: LibraryRepository.NfoReport) : NfoUi
    }
    private val _nfoUi = MutableStateFlow<NfoUi>(NfoUi.Idle)
    val nfoUi: StateFlow<NfoUi> = _nfoUi.asStateFlow()
    private var nfoJob: Job? = null

    fun writeAllNfos() {
        if (nfoJob?.isActive == true) return
        nfoJob = viewModelScope.launch {
            _nfoUi.value = NfoUi.Working(0, 0)
            val r = try {
                c.library.writeNfos { d, t -> _nfoUi.value = NfoUi.Working(d, t) }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                LibraryRepository.NfoReport(0, 0, emptyList(), listOf(e.message ?: e.javaClass.simpleName))
            }
            _nfoUi.value = NfoUi.Done(r)
        }
    }

    fun dismissNfoReport() { _nfoUi.value = NfoUi.Idle }

    // --- Organize library: every confidently matched title into its own folder, with its .nfo.

    data class Unsure(val titleId: String, val fileName: String, val matchedAs: String?)

    data class OrganizeItem(val titleId: String, val label: String, val isShow: Boolean, val from: String, val to: String)

    sealed interface OrganizeUi {
        data object Idle : OrganizeUi
        data class Planning(val done: Int, val total: Int) : OrganizeUi
        data class Preview(
            val items: List<OrganizeItem>, val alreadyOrganized: List<String>, val skipped: List<String>, val errors: List<String>,
            /** The skipped titles with what Marquee thinks they are, so they can be confirmed right here. */
            val unsure: List<Unsure> = emptyList(),
        ) : OrganizeUi
        data class Running(val done: Int, val total: Int, val current: String) : OrganizeUi
        data class Done(val moved: Int, val nfoWritten: Int, val failed: List<String>, val skipped: List<String>, val stopped: Boolean) : OrganizeUi
    }
    private val _organizeUi = MutableStateFlow<OrganizeUi>(OrganizeUi.Idle)
    val organizeUi: StateFlow<OrganizeUi> = _organizeUi.asStateFlow()
    private var organizeJob: Job? = null
    @Volatile private var organizeStop = false

    /** Plans every title without touching anything, for the preview. */
    private fun Title.firstFile() = if (this is Movie) file else (this as Show).episodes.first().file
    private fun topFolder(f: VideoFile) = f.path.substringBefore('/', "")

    /** Top-level folders of the NAS titles, with how many titles each holds, for scoping Organize. */
    fun organizeFolders(): List<Pair<String, Int>> {
        val lib = c.library.library.value
        return (lib.movies + lib.shows.filter { it.episodes.isNotEmpty() })
            .map { it.firstFile() }.filter { it.host != com.ronimus.marquee.smb.LocalFs.HOST }
            .groupingBy { topFolder(it) }.eachCount().toList().sortedBy { it.first.lowercase() }
    }

    /**
     * Plans every title (or only those under one top-level [folder], or only [onlyIds]) without
     * touching anything, for the preview.
     */
    private var lastOrganizeScope: Pair<String?, Set<String>?> = null to null

    /** Plans again with the same folder/titles as the last preview (after confirming matches in it). */
    fun replanOrganize() = planOrganize(lastOrganizeScope.first, lastOrganizeScope.second)

    /** Confirms a skipped title's current match from the Organize preview. */
    fun confirmUnsure(titleId: String) {
        val t = c.library.library.value.find(titleId) ?: return
        confirmMatch(t)
    }

    fun planOrganize(folder: String? = null, onlyIds: Set<String>? = null) {
        if (organizeJob?.isActive == true) return
        lastOrganizeScope = folder to onlyIds
        organizeJob = viewModelScope.launch(Dispatchers.IO) {
            val lib = c.library.library.value
            val titles: List<Title> = (lib.movies + lib.shows.filter { it.episodes.isNotEmpty() }).filter { t ->
                val f = t.firstFile()
                f.host != com.ronimus.marquee.smb.LocalFs.HOST && (folder == null || topFolder(f) == folder) && (onlyIds == null || t.id in onlyIds)
            }.sortedBy { it.displayTitle.lowercase() }
            val items = mutableListOf<OrganizeItem>()
            val already = mutableListOf<String>()
            val skipped = mutableListOf<String>()
            val unsure = mutableListOf<Unsure>()
            val errors = mutableListOf<String>()
            titles.forEachIndexed { i, t ->
                _organizeUi.value = OrganizeUi.Planning(i + 1, titles.size)
                if ((t.meta?.tmdbId ?: 0) <= 0 || !c.library.isConfidentMatch(t)) {
                    skipped += t.displayTitle
                    unsure += Unsure(t.id, t.firstFile().fileName,
                        t.meta?.takeIf { it.tmdbId > 0 }?.let { (it.tmdbTitle ?: t.displayTitle) + (it.year?.let { y -> " ($y)" } ?: "") })
                    return@forEachIndexed
                }
                try {
                    when (t) {
                        is Movie -> {
                            val plan = c.library.planRename(t, ownFolder = true)
                            if (plan.isNoOp) already += t.id else items += OrganizeItem(t.id, t.displayTitle, false, t.file.path, plan.newVideoPath)
                        }
                        is Show -> {
                            val plan = c.library.planShowRename(t)
                            if (plan.isNoOp) already += t.id
                            else items += OrganizeItem(t.id, t.displayTitle, true,
                                NfoWriter.showFolder(t.episodes.map { it.file.path }) ?: "(loose episodes)",
                                plan.showDirChange?.second ?: "${plan.moves.size} file(s) into season folders")
                        }
                    }
                } catch (e: Exception) {
                    errors += "${t.displayTitle}: ${e.message ?: e.javaClass.simpleName}"
                }
            }
            _organizeUi.value = OrganizeUi.Preview(items, already, skipped, errors, unsure.sortedBy { it.fileName.lowercase() })
        }
    }

    // --- New arrivals that aren't named like the rest of the library: ask once, then open the usual
    // Organize preview for just those. Never moves anything by itself.

    data class TidyPrompt(val ids: Set<String>, val labels: List<String>)
    private val _tidyPrompt = MutableStateFlow<TidyPrompt?>(null)
    val tidyPrompt: StateFlow<TidyPrompt?> = _tidyPrompt.asStateFlow()
    private val tidyPrefs by lazy { getApplication<Application>().getSharedPreferences("tidy", android.content.Context.MODE_PRIVATE) }
    /** Titles already asked about (or already tidy): never asked again. */
    private fun tidyHandled(): Set<String> = tidyPrefs.getStringSet("handled", emptySet()).orEmpty()
    private fun markTidyHandled(ids: Collection<String>) {
        if (ids.isEmpty()) return
        tidyPrefs.edit().putStringSet("handled", (tidyHandled() + ids).toSet()).apply()
    }

    // --- NAS reachability: a quick TCP check of port 445 while Marquee is on screen, so a NAS that's
    // asleep or off shows as a banner instead of every film failing after a long timeout.
    private val _nasDown = MutableStateFlow<List<String>>(emptyList())
    val nasDown: StateFlow<List<String>> = _nasDown.asStateFlow()
    private val nasRecheck = kotlinx.coroutines.channels.Channel<Unit>(kotlinx.coroutines.channels.Channel.CONFLATED)

    private fun nasHosts(s: AppSettings): List<String> =
        s.sources.filter { it.type == SourceType.SMB }.map { it.host }
            .filter { it.isNotBlank() }.distinctBy { it.lowercase() }

    private suspend fun probeNas(hosts: List<String>): List<String> = coroutineScope {
        val slots = Semaphore(4)
        // A sleeping or unreachable NAS must not serially delay checks for every other NAS.
        hosts.map { host ->
            async(Dispatchers.IO) {
                slots.withPermit {
                    val reachable = (1..2).any {
                        kotlinx.coroutines.currentCoroutineContext().ensureActive()
                        try {
                            java.net.Socket().use { s -> s.connect(java.net.InetSocketAddress(host, 445), 2_500) }
                            true
                        } catch (_: Exception) {
                            kotlinx.coroutines.currentCoroutineContext().ensureActive()
                            false
                        }
                    }
                    if (reachable) null else host
                }
            }
        }.awaitAll().filterNotNull()
    }

    /** Runs while the app is on screen. Changing the configured addresses cancels old probes. */
    suspend fun monitorNas() {
        settings.map { nasHosts(it) }.distinctUntilChanged().collectLatest { hosts ->
            _nasDown.update { down -> down.filter { failed -> hosts.any { it.equals(failed, true) } } }
            while (true) {
                val down = probeNas(hosts)
                // Also check the current settings, in case a host edit raced the last probe result.
                if (nasHosts(settings.value) != hosts) return@collectLatest
                val recovered = _nasDown.value.filter { old -> down.none { it.equals(old, true) } }
                _nasDown.value = down
                // Repair a partial scan promptly when a NAS wakes up, but honor the normal
                // playback-aware debounce rather than starting a scan during a movie.
                settings.value.sources.filter { src -> src.type == SourceType.SMB &&
                    recovered.any { it.equals(src.host, true) } }.forEach { c.rescanSoon(it.id) }
                kotlinx.coroutines.withTimeoutOrNull(if (down.isEmpty()) 60_000L else 10_000L) { nasRecheck.receive() }
            }
        }
    }

    fun recheckNas() { nasRecheck.trySend(Unit) }

    // --- What's new after an update (shown once), and from Settings → About.
    private val _whatsNew = MutableStateFlow<List<com.ronimus.marquee.data.WhatsNew.Entry>>(emptyList())
    val whatsNew: StateFlow<List<com.ronimus.marquee.data.WhatsNew.Entry>> = _whatsNew.asStateFlow()
    private fun checkWhatsNew() {
        val prefs = getApplication<Application>().getSharedPreferences("whats_new", android.content.Context.MODE_PRIVATE)
        val current = com.ronimus.marquee.BuildConfig.VERSION_CODE - 100
        val last = prefs.getInt("seen", -1).takeIf { it >= 0 }
        _whatsNew.value = com.ronimus.marquee.data.WhatsNew.since(last, current)
        prefs.edit().putInt("seen", current).apply()
    }
    fun showWhatsNew() { _whatsNew.value = com.ronimus.marquee.data.WhatsNew.entries.take(8) }
    fun closeWhatsNew() { _whatsNew.value = emptyList() }
    init { checkWhatsNew() }

    /** "Review & organize": the Organize preview with only the new titles. */
    fun reviewTidy() {
        val p = _tidyPrompt.value ?: return
        _tidyPrompt.value = null
        markTidyHandled(p.ids)
        navigate(Screen.Settings)
        planOrganize(onlyIds = p.ids)
    }

    fun dismissTidy() {
        _tidyPrompt.value?.let { markTidyHandled(it.ids) }
        _tidyPrompt.value = null
    }

    @OptIn(kotlinx.coroutines.FlowPreview::class)
    private fun watchArrivalsForTidy() = viewModelScope.launch(Dispatchers.IO) {
        kotlinx.coroutines.flow.combine(c.library.library, c.library.firstSeen) { lib, seen -> lib to seen }
            .debounce(30_000)
            .collect { (lib, seen) ->
                if (organizeJob?.isActive == true || _tidyPrompt.value != null || settings.value.currentProfile.kids) return@collect
                val now = System.currentTimeMillis()
                val handled = tidyHandled()
                // New in the last week, on the NAS, matched for certain, and settled for 3 minutes
                // (a film still being copied is seen before the copy ends).
                val fresh = (lib.movies + lib.shows.filter { it.episodes.isNotEmpty() }).filter { t ->
                    val keys = if (t is Movie) t.allFiles.map { it.key } else (t as Show).episodes.map { it.file.key }
                    val first = keys.mapNotNull { seen[it] }.filter { it > 0 }.maxOrNull() ?: return@filter false
                    t.id !in handled && first > now - 7 * 86_400_000L && first < now - 180_000L &&
                        t.firstFile().host != com.ronimus.marquee.smb.LocalFs.HOST &&
                        (t.meta?.tmdbId ?: 0) > 0 && c.library.isConfidentMatch(t)
                }
                if (fresh.isEmpty()) return@collect
                val untidy = fresh.filter { t ->
                    runCatching { if (t is Movie) !c.library.planRename(t, ownFolder = true).isNoOp else !c.library.planShowRename(t as Show).isNoOp }
                        .getOrDefault(false)
                }
                markTidyHandled((fresh - untidy.toSet()).map { it.id }) // already named properly
                if (untidy.isNotEmpty()) _tidyPrompt.value = TidyPrompt(untidy.map { it.id }.toSet(), untidy.map { t -> t.displayTitle + (t.displayYear?.let { " ($it)" } ?: "") })
            }
    }

    init { watchArrivalsForTidy() }

    /**
     * Moves one title at a time, each re-planned against a fresh folder listing first. A failure undoes
     * that title's own moves (executeRename/executeShowRename roll back) and the run carries on.
     */
    fun runOrganize(preview: OrganizeUi.Preview) {
        if (organizeJob?.isActive == true) return
        organizeStop = false
        organizeJob = viewModelScope.launch(Dispatchers.IO) {
            var moved = 0; var nfos = 0
            val failed = mutableListOf<String>()
            val nfoTargets = preview.alreadyOrganized.toMutableList()
            fun countNfo(id: String) {
                try {
                    if (c.library.writeNfoBlocking(id) is LibraryRepository.NfoOutcome.Written) nfos++
                } catch (e: Exception) {
                    failed += ".nfo for ${c.library.library.value.find(id)?.displayTitle ?: id}: ${e.message}"
                }
            }
            for ((i, item) in preview.items.withIndex()) {
                if (organizeStop) break
                _organizeUi.value = OrganizeUi.Running(i + 1, preview.items.size + nfoTargets.size, item.label)
                val t = c.library.library.value.find(c.library.redirect(item.titleId) ?: item.titleId)
                if (t == null) { failed += "${item.label}: no longer in the library"; continue }
                try {
                    val newId = when (t) {
                        is Movie -> { val plan = c.library.planRename(t, ownFolder = true); if (plan.isNoOp) t.id else executeRename(t, plan) }
                        is Show -> { val plan = c.library.planShowRename(t); if (plan.isNoOp) t.id else executeShowRename(t, plan) }
                    }
                    moved++
                    countNfo(newId)
                } catch (e: Exception) {
                    failed += "${item.label}: ${e.message ?: e.javaClass.simpleName}"
                    // A read-only share fails every title the same way.
                    if (moved == 0 && failed.size >= 3) break
                }
            }
            if (!organizeStop && (moved > 0 || preview.items.isEmpty())) {
                for ((n, id) in nfoTargets.withIndex()) {
                    if (organizeStop) break
                    _organizeUi.value = OrganizeUi.Running(preview.items.size + n + 1, preview.items.size + nfoTargets.size, "Checking .nfo files")
                    countNfo(id)
                }
            }
            _organizeUi.value = OrganizeUi.Done(moved, nfos, failed, preview.skipped, organizeStop)
            rescan()
        }
    }

    val auditStatus = MutableStateFlow<String?>(null)
    private var auditJob: Job? = null

    fun writeAudit() {
        if (auditJob?.isActive == true) return
        auditJob = viewModelScope.launch {
            auditStatus.value = "Starting…"
            auditStatus.value = try {
                val where = c.library.writeAudit(com.ronimus.marquee.BuildConfig.VERSION_NAME) { auditStatus.value = it }
                "Saved to $where — open it on your PC"
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                "Failed: ${e.message ?: e.javaClass.simpleName}"
            }
        }
    }

    sealed interface CleanupUi {
        data object Idle : CleanupUi
        data class Finding(val seen: Int) : CleanupUi
        data class Confirm(val items: List<LibraryRepository.Leftover>) : CleanupUi
        data class Deleting(val done: Int, val total: Int) : CleanupUi
        data class Done(val deleted: Int, val failed: List<String>) : CleanupUi
    }
    private val _cleanupUi = MutableStateFlow<CleanupUi>(CleanupUi.Idle)
    val cleanupUi: StateFlow<CleanupUi> = _cleanupUi.asStateFlow()
    private var cleanupJob: Job? = null

    fun findLeftovers() {
        if (cleanupJob?.isActive == true) return
        cleanupJob = viewModelScope.launch {
            _cleanupUi.value = CleanupUi.Finding(0)
            _cleanupUi.value = try {
                CleanupUi.Confirm(c.library.findLeftovers { _cleanupUi.value = CleanupUi.Finding(it) })
            } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) {
                CleanupUi.Done(0, listOf(e.message ?: e.javaClass.simpleName))
            }
        }
    }

    fun deleteLeftovers(items: List<LibraryRepository.Leftover>) {
        if (cleanupJob?.isActive == true) return
        cleanupJob = viewModelScope.launch {
            val failed = try {
                c.library.deleteLeftovers(items) { d, t -> _cleanupUi.value = CleanupUi.Deleting(d, t) }
            } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) {
                listOf(e.message ?: e.javaClass.simpleName)
            }
            _cleanupUi.value = CleanupUi.Done(items.size - failed.size, failed)
        }
    }

    fun dismissCleanup() { if (cleanupJob?.isActive != true) _cleanupUi.value = CleanupUi.Idle }

    fun saveProblemReport(text: String, playback: Boolean = false) {
        val report = com.ronimus.marquee.data.ReportNames.export(text, playback)
        viewModelScope.launch {
            _message.value = try {
                "Saved to " + c.library.writeReport(report.name, report.body)
            } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) {
                "Couldn't save to the NAS: ${e.message ?: e.javaClass.simpleName}"
            }
        }
    }

    /** A title whose match isn't certain (or is missing), for the Review matches screen. */
    data class ReviewItem(val title: Title, val file: String, val parsed: String, val matched: String?, val poster: String?)

    fun reviewItems(lib: com.ronimus.marquee.model.Library): List<ReviewItem> =
        (lib.movies + lib.shows.filter { it.episodes.isNotEmpty() })
            .filter { (it.meta?.tmdbId ?: 0) <= 0 || !c.library.isConfidentMatch(it) }
            .map { t ->
                val f = if (t is Movie) t.file else (t as Show).episodes.first().file
                val m = t.meta?.takeIf { it.tmdbId > 0 }
                ReviewItem(t, f.path, t.title + (t.year?.let { " ($it)" } ?: ""),
                    m?.let { (it.tmdbTitle ?: t.title) + (it.year?.let { y -> " ($y)" } ?: "") }, t.posterUrl)
            }
            .sortedWith(compareBy<ReviewItem> { it.matched != null }.thenBy { it.parsed.lowercase() })

    /** "This match is right": saved like a Fix Info choice, so it's certain from now on and gets its .nfo. */
    fun confirmMatch(t: Title) {
        val m = t.meta?.takeIf { it.tmdbId > 0 } ?: return
        viewModelScope.launch {
            try { applyMatch(t.id, m.tmdbId, m.tmdbTitle ?: t.title, m.year) }
            catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch (e: Exception) { _message.value = "Couldn't save: ${e.message ?: e.javaClass.simpleName}" }
        }
    }

    /** Opens a random film you haven't watched (any film if you've seen them all). */
    fun surpriseMe() {
        val st = userState.value
        val movies = library.value.movies // the profile's library: kids get kids films
        val unseen = movies.filter { m -> m.allFiles.none { st.progress[it.key]?.watched == true } && !st.isHidden(m.id) }
        val pick = (unseen.ifEmpty { movies }).randomOrNull() ?: run { _message.value = "No films in the library yet"; return }
        navigate(Screen.Details(pick.id))
    }

    // Home's rows, genres and collections, kept between visits: rebuilding them for the whole library
    // every time Home came back into view is what made backing out feel slow. Keyed by the exact
    // library/state objects (identity, not deep equality) plus the screen's filters.
    private class Same(val v: Any?) {
        override fun equals(other: Any?) = other is Same && other.v === v
        override fun hashCode() = System.identityHashCode(v)
    }
    private val homeMemo = object : LinkedHashMap<List<Any?>, Any?>(32, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<List<Any?>, Any?>?) = size > 40
    }

    @Suppress("UNCHECKED_CAST")
    private companion object { const val BACKGROUND_LOOKUPS_PER_DAY = 600 }

    fun <T> homeCached(name: String, library: Any?, state: Any?, vararg keys: Any?, compute: () -> T): T {
        val key = listOf(name, Same(library), Same(state)) + keys.toList()
        synchronized(homeMemo) { if (homeMemo.containsKey(key)) return homeMemo[key] as T }
        val v = compute()
        synchronized(homeMemo) { homeMemo[key] = v }
        return v
    }

    // --- Audio/subtitle choices remembered per title (a show counts as one title): the language you
    // picked in the player is used the next time that title plays. Kept on this device.
    data class TrackMemory(val audio: String?, val text: String?)
    private val trackPrefs by lazy { getApplication<Application>().getSharedPreferences("track_memory", android.content.Context.MODE_PRIVATE) }

    fun trackMemory(titleId: String): TrackMemory? {
        val a = trackPrefs.getString("a:$titleId", null)
        val t = trackPrefs.getString("t:$titleId", null)
        return if (a == null && t == null) null else TrackMemory(a, t)
    }

    /** Explicit subtitle selection belongs to the actual video edition, not just the language/title. */
    fun subtitleTrackMemory(fileKey: String): String? = trackPrefs.getString("sub-track:$fileKey", null)

    fun rememberSubtitleTrack(fileKey: String, key: String?) {
        trackPrefs.edit().apply {
            if (key == null) remove("sub-track:$fileKey") else putString("sub-track:$fileKey", key)
        }.apply()
    }

    /** [audio]/[text] are language codes; text "off" means subtitles off. A null leaves that part as it was. */
    fun rememberTracks(titleId: String, audio: String?, text: String?) {
        trackPrefs.edit().apply {
            audio?.takeIf { it.isNotBlank() && it != "und" }?.let { putString("a:$titleId", it) }
            text?.takeIf { it.isNotBlank() && it != "und" }?.let { putString("t:$titleId", it) }
        }.apply()
    }

    /** A person's page: who they are and which of their films/shows are in the library. */
    data class PersonPage(val credits: com.ronimus.marquee.data.Tmdb.PersonCredits, val titles: List<Title>)

    suspend fun personPage(id: Int, name: String): PersonPage = withContext(Dispatchers.IO) {
        val tmdb = c.library.tmdbClient() ?: throw IllegalStateException("Add a TMDB key in Settings")
        val pid = id.takeIf { it > 0 } ?: tmdb.findPerson(name) ?: throw IllegalStateException("Couldn't find $name on TMDB")
        val credits = tmdb.person(pid)
        val lib = library.value
        val owned: List<Title> = lib.movies.filter { (it.meta?.tmdbId ?: 0) in credits.movieIds } +
            lib.shows.filter { (it.meta?.tmdbId ?: 0) in credits.tvIds }
        PersonPage(credits, owned.sortedByDescending { it.displayYear ?: 0 })
    }

    data class MissingEpisode(val season: Int, val episode: Int, val name: String?, val airDate: String?)

    /** Aired episodes TMDB lists for this show that aren't in the library (specials left out). */
    suspend fun missingEpisodes(show: Show): List<MissingEpisode> = withContext(Dispatchers.IO) {
        val tmdb = c.library.tmdbClient() ?: throw IllegalStateException("Add a TMDB key in Settings")
        val id = show.meta?.tmdbId?.takeIf { it > 0 } ?: throw IllegalStateException("This show isn't matched yet — use Fix Info")
        val today = java.time.LocalDate.now().toString()
        val have = show.episodes.map { it.season to it.episode }.toSet()
        tmdb.seasonCounts(id).toSortedMap().flatMap { (season, count) ->
            if (have.count { it.first == season } >= count) emptyList()
            else tmdb.season(id, season)
                .filter { (season to it.number) !in have && it.airDate != null && it.airDate <= today }
                .map { MissingEpisode(season, it.number, it.name?.ifBlank { null }, it.airDate) }
        }
    }

    /** Subtitle timing per video file (ms, positive = later), kept on this device. */
    fun subtitleOffset(fileKey: String): Long = trackPrefs.getLong("sub:$fileKey", 0L)
    fun saveSubtitleOffset(fileKey: String, ms: Long) {
        trackPrefs.edit().apply { if (ms == 0L) remove("sub:$fileKey") else putLong("sub:$fileKey", ms) }.apply()
    }

    /** Subtitle timeline stretch in basis points (10 = +0.10%), local to this device. */
    fun subtitleStretch(fileKey: String): Int = trackPrefs.getInt("sub-stretch:$fileKey", 0)
    fun saveSubtitleStretch(fileKey: String, bps: Int) {
        trackPrefs.edit().apply { if (bps == 0) remove("sub-stretch:$fileKey") else putInt("sub-stretch:$fileKey", bps) }.apply()
    }

    // --- Version labels: edition and real resolution. The resolution comes from the file's header
    // (organized names like "Alien Romulus (2024).mkv" no longer say 4K) and is cached per file.
    private fun resolutionLabel(h: Int) = when { h >= 1600 -> "4K"; h >= 1000 -> "1080p"; h >= 700 -> "720p"; else -> "SD" }

    fun cachedVersionLabel(f: VideoFile): String {
        val quality = trackPrefs.getInt("h:${f.key}", 0).takeIf { it > 0 }?.let(::resolutionLabel)
            ?: com.ronimus.marquee.data.MediaTags.parse(f.fileName).firstOrNull { it in setOf("4K", "1080p", "720p", "480p") }
        val ed = f.edition?.takeUnless { it == quality }
        return listOfNotNull(ed, quality).joinToString(" · ").ifEmpty { "Standard" }
    }

    /** Picture/sound labels read from the file, or null if it hasn't been read yet. */
    fun cachedProbedTags(f: VideoFile): List<String>? = trackPrefs.getString("t:${f.key}", null)?.split('|')?.filter { it.isNotEmpty() }

    /** Reads the file's header once (a few seconds over SMB) and returns its labels; cached per file. */
    suspend fun probedTags(f: VideoFile): List<String>? = withContext(Dispatchers.IO) {
        cachedProbedTags(f) ?: run { probeVideoSize(getApplication(), f); cachedProbedTags(f) }
    }

    /** Saves a file's video size; wide (scope) films count by width, so a 3840×1600 film is 4K. */
    fun rememberVideoSize(fileKey: String, width: Int, height: Int) {
        if (width <= 0 || height <= 0) return
        val h = maxOf(height, width * 9 / 16)
        if (trackPrefs.getInt("h:$fileKey", 0) != h) trackPrefs.edit().putInt("h:$fileKey", h).apply()
    }

    /**
     * Reads each version's resolution if not known yet (Media3's own extractors through Marquee's file
     * access, the same path playback uses; header only), then labels them.
     */
    suspend fun versionLabels(m: Movie): List<String> = withContext(Dispatchers.IO) {
        val ctx = getApplication<Application>()
        m.allFiles.forEach { f ->
            kotlin.coroutines.coroutineContext.ensureActive()
            if (!c.playbackActive.value && trackPrefs.getInt("h:${f.key}", 0) == 0) probeVideoSize(ctx, f)
        }
        m.allFiles.map { cachedVersionLabel(it) }
    }

    /** Reads a file's video size from its header (Media3's extractors, same file access as playback); blocking. */
    @Suppress("DEPRECATION") // the static retriever still works in 1.8; its replacement isn't needed for one-off probes
    private fun probeVideoSize(ctx: Application, f: VideoFile): Boolean = runCatching {
        val pending = androidx.media3.exoplayer.MetadataRetriever.retrieveMetadata(
            androidx.media3.exoplayer.source.DefaultMediaSourceFactory(com.ronimus.marquee.smb.SmbDataSource.Factory(ctx, c.fs)),
            androidx.media3.common.MediaItem.fromUri(com.ronimus.marquee.smb.SmbUri.build(f.host, f.share, f.path)),
        )
        val groups = try {
            pending.get(15, java.util.concurrent.TimeUnit.SECONDS)
        } finally {
            if (!pending.isDone) pending.cancel(false)
        }
        val formats = (0 until groups.length).map { groups[it] }.flatMap { g -> (0 until g.length).map { g.getFormat(it) } }
        // Picture and sound labels for the film page, from the same read.
        val tags = com.ronimus.marquee.data.ProbedTags.tags(formats.map {
            com.ronimus.marquee.data.ProbedTags.Stream(it.sampleMimeType, it.codecs, it.width, it.height, it.colorInfo?.colorTransfer ?: -1, it.channelCount, it.label)
        })
        trackPrefs.edit().putString("t:${f.key}", tags.joinToString("|")).apply()
        val v = formats.filter { androidx.media3.common.MimeTypes.isVideo(it.sampleMimeType) && it.height > 0 }
            .maxByOrNull { it.height } ?: return@runCatching false
        rememberVideoSize(f.key, v.width, v.height)
        true
    }.onFailure { android.util.Log.w("Marquee", "resolution probe failed for ${f.path}", it) }.getOrDefault(false)

    // --- quality & duplicates report

    /** Known height: measured, else read from a 2160p/1080p/720p tag in the file name. */
    fun knownHeight(f: VideoFile): Int? = trackPrefs.getInt("h:${f.key}", 0).takeIf { it > 0 }
        ?: when (com.ronimus.marquee.data.MediaTags.parse(f.fileName).firstOrNull { it in setOf("4K", "1080p", "720p", "480p") }) {
            "4K" -> 2160; "1080p" -> 1080; "720p" -> 720; "480p" -> 480; else -> null
        }

    fun hasUhdCopy(m: Movie): Boolean = m.allFiles.any { (knownHeight(it) ?: 0) >= 1600 }

    /** Bumped as resolutions are measured, so an open report refreshes. */
    private val _qualityRevision = MutableStateFlow(0)
    val qualityRevision: StateFlow<Int> = _qualityRevision.asStateFlow()
    /** (checked, total) while "Check resolutions" runs; null otherwise. */
    private val _qualityCheck = MutableStateFlow<Pair<Int, Int>?>(null)
    val qualityCheck: StateFlow<Pair<Int, Int>?> = _qualityCheck.asStateFlow()
    private var qualityJob: kotlinx.coroutines.Job? = null

    fun qualityReport(): com.ronimus.marquee.data.QualityReport.Report =
        com.ronimus.marquee.data.QualityReport.build(library.value.movies, library.value.shows, ::knownHeight)

    /** Measures every film file whose resolution isn't known yet, three at a time; results are kept. */
    fun checkResolutions() {
        if (qualityJob?.isActive == true) return
        val todo = library.value.movies.flatMap { it.allFiles }.filter { trackPrefs.getInt("h:${it.key}", 0) == 0 }
        if (todo.isEmpty()) return
        val ctx = getApplication<Application>()
        qualityJob = viewModelScope.launch(Dispatchers.IO) {
            val done = java.util.concurrent.atomic.AtomicInteger(0)
            _qualityCheck.value = 0 to todo.size
            val gate = kotlinx.coroutines.sync.Semaphore(3)
            try {
                kotlinx.coroutines.coroutineScope {
                    todo.forEach { f ->
                        launch {
                            gate.acquire()
                            try {
                                probeVideoSize(ctx, f)
                            } finally {
                                gate.release()
                            }
                            val n = done.incrementAndGet()
                            _qualityCheck.value = n to todo.size
                            if (n % 10 == 0 || n == todo.size) _qualityRevision.value++
                        }
                    }
                }
            } finally {
                _qualityCheck.value = null
                _qualityRevision.value++
            }
        }
    }

    fun stopResolutionCheck() { qualityJob?.cancel() }

    /** Report texts, for printing (the same text Save to NAS writes). */
    suspend fun qualityReportText(): String = withContext(Dispatchers.Default) { com.ronimus.marquee.data.QualityReport.text(qualityReport(), ::formatSize) }
    fun gapsReportText(): String = com.ronimus.marquee.data.CollectionGaps.text(_gaps.value)
    fun wantedListText(): String {
        val today = java.time.LocalDate.now().toString()
        return com.ronimus.marquee.data.WantedList.text(com.ronimus.marquee.data.WantedList.active(userState.value, today), today)
    }

    /** Writes the report to .marquee/quality-<time>.txt on the NAS. */
    fun saveQualityReport() = viewModelScope.launch {
        _message.value = runCatching {
            val stamp = java.text.SimpleDateFormat("yyyyMMdd-HHmm", java.util.Locale.US).format(java.util.Date())
            val text = com.ronimus.marquee.data.QualityReport.text(qualityReport(), ::formatSize)
            "Saved to " + c.library.writeReport("quality-$stamp.txt", text)
        }.getOrElse { "Couldn't save the report: ${it.message}" }
    }

    fun saveIntelligenceReport(report: com.ronimus.marquee.data.LibraryIntelligence.Report) = viewModelScope.launch {
        try {
            val stamp = java.text.SimpleDateFormat("yyyyMMdd-HHmm", java.util.Locale.US).format(java.util.Date())
            val text = withContext(Dispatchers.Default) { report.text() }
            _message.value = "Saved to " + c.library.writeReport("library-intelligence-$stamp.txt", text)
        } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) {
            _message.value = "Couldn't save the report: ${e.message}"
        }
    }

    fun stopOrganize() { organizeStop = true }
    fun dismissOrganize() { if (organizeJob?.isActive != true) _organizeUi.value = OrganizeUi.Idle }

    suspend fun planRename(movie: Movie, ownFolder: Boolean): RenamePlan = c.library.planRename(movie, ownFolder)

    /** Renames on the NAS, then carries progress and My List over to the new names. Returns the new title id. */
    suspend fun executeRename(movie: Movie, plan: RenamePlan): String {
        val r = c.library.executeRename(movie, plan)
        // One call for every version's key, so My List moves once (a second migrate would copy its tombstone).
        c.userState.migrateMany(mapOf(r.oldKey to r.movie.file.key) + r.versionKeys, r.oldId, r.movie.id)
        if (r.oldId != r.movie.id) _backStack.update { stack -> stack.map { if (it is Screen.Details && it.titleId == r.oldId) Screen.Details(r.movie.id) else it } }
        return r.movie.id
    }

    // --- playback

    /** Resolves what Play means for [title] and starts it with the user's default player (or [option]). */
    fun play(title: Title, episode: Episode? = null, fromStart: Boolean = false, option: PlayerOption? = null, version: VideoFile? = null) {
        val target = Rows.playTarget(title, userState.value)
        // A film with several versions asks which one, unless we're resuming the one watched last.
        if (title is Movie && title.versions.isNotEmpty() && version == null && (fromStart || target.startMs == 0L)) {
            _versionPrompt.value = VersionPrompt(title, fromStart, option)
            return
        }
        _versionPrompt.value = null
        val ep = episode ?: target.episode
        val start = when {
            fromStart -> 0L
            episode != null -> userState.value.progress[episode.file.key]?.takeIf { it.inProgress }?.positionMs ?: 0L
            version != null -> userState.value.progress[version.key]?.takeIf { it.inProgress }?.positionMs ?: 0L
            else -> target.startMs
        }
        // For films the request's key names the version (episodes use it for the episode).
        val key = ep?.file?.key ?: (version ?: target.movieFile)?.key
        start(PlayRequest(title.id, key, start), option ?: settings.value.defaultPlayer(), reason = null)
    }

    // --- offline copies (tablet)

    val offlineItems = c.offline.items
    val offlineStatus = c.offline.status
    val offlineUsedBytes: Long get() = c.offline.usedBytes
    val offlineFreeBytes: Long get() = c.offline.freeBytes

    /** Copies [file] of [title] to this device. */
    fun download(title: Title, file: VideoFile) {
        val label = when (title) {
            is Movie -> title.displayTitle + (file.edition?.let { " · $it" } ?: "")
            is Show -> title.episodes.firstOrNull { it.file.key == file.key }?.let { "${title.displayTitle} · ${it.code}" } ?: title.displayTitle
        }
        c.offline.enqueue(file, title.id, label)?.let { showMessage("$label: $it") }
    }

    /**
     * Where new downloads go: a folder the user picked (kept with read/write access), or null for
     * Marquee's private storage. Downloads already made stay where they are.
     */
    fun setDownloadFolder(uri: android.net.Uri?) {
        val app = getApplication<Application>()
        if (uri == null) {
            c.settings.update { it.copy(downloadFolder = "", downloadFolderName = "") }
            showMessage("New downloads go to Marquee's private storage")
            return
        }
        val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        val ok = runCatching { app.contentResolver.takePersistableUriPermission(uri, flags) }.isSuccess
        if (!ok) { showMessage("Marquee couldn't get permission to write to that folder. Try another one."); return }
        val docId = runCatching { android.provider.DocumentsContract.getTreeDocumentId(uri) }.getOrDefault("")
        val volume = docId.substringBefore(':')
        val name = (if (volume == "primary") "Device storage" else if (volume.isNotEmpty()) "SD card" else "Folder") +
            docId.substringAfter(':', "").takeIf { it.isNotEmpty() }?.let { "/$it" }.orEmpty()
        c.settings.update { it.copy(downloadFolder = uri.toString(), downloadFolderName = name) }
        showMessage("New downloads go to $name")
    }

    fun removeDownload(key: String) = c.offline.remove(key)

    /** TV side: this TV's address for typing into a tablet. */
    val tvRemotePort: StateFlow<Int?> = c.remote.listeningPort
    fun tvAddress(): String? = c.remote.address()
    fun removeAllDownloads() = c.offline.removeAll()

    // --- profiles

    /** "Who's watching?" is showing. */
    private val _profilePicker = MutableStateFlow(
        c.settings.current.let { it.askProfileAtStart && it.allProfiles.size > 1 },
    )
    val profilePicker: StateFlow<Boolean> = _profilePicker.asStateFlow()
    fun openProfilePicker() { _profilePicker.value = true }
    fun closeProfilePicker() { _profilePicker.value = false }

    /** Settings opened with the PIN in a kids profile, until the profile changes. */
    var settingsUnlocked by androidx.compose.runtime.mutableStateOf(false)
        private set

    fun settingsLocked(s: com.ronimus.marquee.data.AppSettings = settings.value) =
        s.currentProfile.kids && s.pinHash.isNotBlank() && !settingsUnlocked

    private var failedPinAttempts = 0
    private var pinRetryAfterMs = 0L
    fun checkPin(pin: String): Boolean {
        val now = android.os.SystemClock.elapsedRealtime()
        if (now < pinRetryAfterMs) { showMessage("Too many PIN attempts. Try again in a moment."); return false }
        val stored = settings.value.pinHash
        if (!Pin.verify(pin, stored)) {
            if (++failedPinAttempts >= 5) { pinRetryAfterMs = now + 30_000; failedPinAttempts = 0 }
            return false
        }
        failedPinAttempts = 0
        pinRetryAfterMs = 0
        if (Pin.legacy(stored)) {
            val protected = Pin.protect(pin)
            c.settings.update { if (it.pinHash == stored) it.copy(pinHash = protected) else it }
        }
        return true
    }

    fun unlockSettings(pin: String): Boolean = checkPin(pin).also { if (it) settingsUnlocked = true }

    /** Leaving a kids profile for a grown-up one needs the PIN (when one is set). */
    fun switchNeedsPin(to: Profile): Boolean {
        val s = settings.value
        return s.currentProfile.kids && !to.kids && s.pinHash.isNotBlank()
    }

    /** Makes [p] the current profile: its own progress and My List load, and Home starts fresh. */
    fun switchProfile(p: Profile) {
        homeMemories.clear()
        settingsUnlocked = false
        _profilePicker.value = false
        if (p.id != settings.value.activeProfile) c.settings.update { it.copy(activeProfile = p.id) }
        _backStack.value = listOf(Screen.Home(com.ronimus.marquee.data.HomeTab.HOME))
    }

    fun addProfile(name: String, kids: Boolean): Profile? {
        val s = settings.value
        val clean = name.trim().take(24)
        if (clean.isEmpty()) return null
        var id = Profile.idFor(clean)
        if (s.allProfiles.any { it.id == id }) {
            var n = 2
            while (s.allProfiles.any { it.id == "$id-$n" }) n++
            id = "$id-$n"
        }
        val p = Profile(id, clean, kids = kids, color = Profile.COLORS[s.allProfiles.size % Profile.COLORS.size])
        c.settings.update { it.copy(profiles = it.profiles + p) }
        return p
    }

    /** Main is renamed through its own setting; others are edited in place (the id, and so the saved state, stays). */
    fun updateProfile(p: Profile) = c.settings.update { s ->
        if (p.id == Profile.MAIN) s.copy(mainProfileName = p.name.trim().ifEmpty { "Main" })
        else s.copy(profiles = s.profiles.map { if (it.id == p.id) p else it })
    }

    /** Removes a profile from this device. Its progress stays on the NAS, so adding the same name brings it back. */
    fun deleteProfile(p: Profile) {
        if (p.id == Profile.MAIN || p.id == settings.value.activeProfile) return
        c.settings.update { s -> s.copy(profiles = s.profiles.filterNot { it.id == p.id }) }
    }

    fun setPin(pin: String?) = c.settings.update { it.copy(pinHash = pin?.let(Pin::protect) ?: "") }

    fun setAskProfileAtStart(on: Boolean) = c.settings.update { it.copy(askProfileAtStart = on) }

    /** Home's rows in its own order (Collections included), for the Home rows editor. */
    fun homeRowNames(): List<String> {
        val lib = library.value; val st = userState.value
        return com.ronimus.marquee.data.HomeLayout.natural(
            Rows.build(lib, st, com.ronimus.marquee.data.HomeTab.HOME, ::hasUhdCopy, settings.value.customRows,
                becauseRows(lib, st, recommendations.value), scoreLookup(scores.value)).map { it.title },
            Rows.collections(lib, st).isNotEmpty(),
        )
    }

    // --- "Because you watched …"

    /** TMDB recommendations per seed (Recommendations.key → TMDB ids), kept on disk for a week. */
    @kotlinx.serialization.Serializable
    private data class RecCache(val ids: List<Int>, val fetchedMs: Long)
    private val recFile = com.ronimus.marquee.data.JsonFile(
        java.io.File(getApplication<Application>().filesDir, "recommendations.json"),
        kotlinx.serialization.builtins.MapSerializer(kotlinx.serialization.serializer<String>(), RecCache.serializer()),
    )
    private val _recs = MutableStateFlow<Map<String, List<Int>>>(emptyMap())
    val recommendations: StateFlow<Map<String, List<Int>>> = _recs.asStateFlow()

    @OptIn(kotlinx.coroutines.FlowPreview::class)
    private fun watchRecommendations() = viewModelScope.launch(Dispatchers.IO) {
        val cache = (recFile.read() ?: emptyMap()).toMutableMap()
        _recs.value = cache.mapValues { it.value.ids }
        kotlinx.coroutines.flow.combine(library, userState) { lib, st -> com.ronimus.marquee.data.Recommendations.seeds(lib.titles, st) }
            .distinctUntilChanged()
            .debounce(2_000)
            .collect { seeds ->
                val tmdb = c.library.tmdbClient() ?: return@collect
                val week = 7 * 24 * 3_600_000L
                var changed = false
                for (seed in seeds) {
                    val k = com.ronimus.marquee.data.Recommendations.key(seed)
                    if (cache[k]?.let { System.currentTimeMillis() - it.fetchedMs < week } == true) continue
                    val ids = runCatching { tmdb.recommendations(seed.meta!!.tmdbId, seed is Show) }.getOrNull() ?: continue
                    cache[k] = RecCache(ids, System.currentTimeMillis())
                    changed = true
                }
                if (changed) {
                    // Keep the file small: only the 30 most recently fetched seeds.
                    val keep = cache.entries.sortedByDescending { it.value.fetchedMs }.take(30).associate { it.key to it.value }
                    cache.clear(); cache.putAll(keep)
                    runCatching { recFile.write(keep) }
                    _recs.value = keep.mapValues { it.value.ids }
                }
            }
    }

    init { watchRecommendations() }

    /** The "Because you watched …" rows for Home, from the profile's library and progress. */
    fun becauseRows(lib: com.ronimus.marquee.model.Library, st: com.ronimus.marquee.model.UserState, recs: Map<String, List<Int>>) =
        com.ronimus.marquee.data.Recommendations.rows(com.ronimus.marquee.data.Recommendations.seeds(lib.titles, st), recs, lib.titles, st)

    // --- Marquee on the TV, driven from a phone or tablet

    fun remoteDevices() = c.remote.discover()
    suspend fun remoteToken(d: com.ronimus.marquee.data.RemoteLink.Device): String? = c.remote.tokenFor(d)
    suspend fun requestRemotePairing(d: com.ronimus.marquee.data.RemoteLink.Device) = c.remote.requestPair(d)
    suspend fun pairRemote(d: com.ronimus.marquee.data.RemoteLink.Device, code: String) = c.remote.pair(d, code)
    suspend fun remoteStatus(d: com.ronimus.marquee.data.RemoteLink.Device, token: String) = c.remote.status(d, token)
    suspend fun remoteControl(d: com.ronimus.marquee.data.RemoteLink.Device, token: String, action: String, ms: Long = 0, text: String = "") =
        c.remote.control(d, token, com.ronimus.marquee.data.RemoteLink.Control(action, ms, text))

    /** TV side: a paired tablet typed a search. Opens Search with it (over whatever is showing). */
    fun searchFromRemote(text: String) {
        val q = text.trim().take(100).takeIf { it.isNotEmpty() } ?: return
        searchQuery.value = q
        if (_backStack.value.lastOrNull() !is Screen.Search) navigate(Screen.Search)
    }

    /** Starts [title] on the TV (it resumes from its own synced progress) and opens the remote. */
    suspend fun playOnTv(d: com.ronimus.marquee.data.RemoteLink.Device, token: String, title: Title) {
        c.remote.play(d, token, com.ronimus.marquee.data.RemoteLink.Play(title.id))
        navigate(Screen.Remote(d))
    }

    /** Stops [now] on the TV and carries on here from the same spot, in the built-in player. */
    suspend fun continueHere(d: com.ronimus.marquee.data.RemoteLink.Device, token: String, now: com.ronimus.marquee.data.RemoteLink.NowPlaying) {
        if (library.value.find(now.titleId) == null) { showMessage("This profile doesn't have that title"); return }
        runCatching { c.remote.control(d, token, com.ronimus.marquee.data.RemoteLink.Control("stop")) }
        back()
        start(
            PlayRequest(now.titleId, now.fileKey.takeIf { now.isEpisode && it.isNotEmpty() }, (now.positionMs - 3_000).coerceAtLeast(0)),
            PlayerOption(PlayerChoice.BUILT_IN), reason = null,
        )
    }

    /** TV side: a paired tablet asked to play something. Same as choosing it here. */
    fun playFromRemote(p: com.ronimus.marquee.data.RemoteLink.Play) {
        val t = library.value.find(p.titleId) ?: run { showMessage("A remote asked for a title this profile doesn't have"); return }
        val ep = (t as? Show)?.episodes?.firstOrNull { it.file.key == p.episodeKey }
        play(t, episode = ep, fromStart = p.fromStart)
    }

    // --- films missing from TMDB collections

    private val collectionPartsCache = java.util.concurrent.ConcurrentHashMap<Int, List<com.ronimus.marquee.data.CollectionPart>>()

    private fun today(): String = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).format(java.util.Date())

    /** What a TMDB collection has that the library doesn't (null without a TMDB key or on error). */
    suspend fun collectionGap(collectionId: Int, name: String): com.ronimus.marquee.data.CollectionGaps.Gap? = withContext(Dispatchers.IO) {
        val parts = collectionPartsCache[collectionId] ?: run {
            val tmdb = c.library.tmdbClient() ?: return@withContext null
            runCatching { tmdb.collectionParts(collectionId) }.getOrNull()?.also { collectionPartsCache[collectionId] = it } ?: return@withContext null
        }
        com.ronimus.marquee.data.CollectionGaps.gap(collectionId, name, parts, c.library.library.value, today())
    }

    /** Settings report: every TMDB collection with a film in the library. (done, total) while checking. */
    private val _gapCheck = MutableStateFlow<Pair<Int, Int>?>(null)
    val gapCheck: StateFlow<Pair<Int, Int>?> = _gapCheck.asStateFlow()
    private val _gaps = MutableStateFlow<List<com.ronimus.marquee.data.CollectionGaps.Gap>>(emptyList())
    val gaps: StateFlow<List<com.ronimus.marquee.data.CollectionGaps.Gap>> = _gaps.asStateFlow()

    fun checkCollections() {
        if (_gapCheck.value != null) return
        val all = com.ronimus.marquee.data.CollectionGaps.collectionsIn(c.library.library.value)
        viewModelScope.launch {
            _gapCheck.value = 0 to all.size
            val out = mutableListOf<com.ronimus.marquee.data.CollectionGaps.Gap>()
            try {
                all.entries.forEachIndexed { i, (id, name) ->
                    collectionGap(id, name)?.let(out::add)
                    _gapCheck.value = (i + 1) to all.size
                    if ((i + 1) % 10 == 0) _gaps.value = out.toList()
                }
            } finally {
                _gaps.value = out.toList()
                _gapCheck.value = null
            }
            if (out.isEmpty() && all.isNotEmpty()) showMessage("Couldn't reach TMDB. Is the TMDB key set in Settings?")
        }
    }

    // --- Show status ("Next episode: S03E05 — Friday"), asked of TMDB when a show's page opens; kept 6 hours.
    private val showStatusCache = java.util.concurrent.ConcurrentHashMap<Int, Pair<Long, String?>>()
    suspend fun showStatusLine(show: Show): String? = withContext(Dispatchers.IO) {
        val id = show.meta?.tmdbId?.takeIf { it > 0 } ?: return@withContext null
        showStatusCache[id]?.takeIf { System.currentTimeMillis() - it.first < 6 * 3_600_000L }?.let { return@withContext it.second }
        val tmdb = c.library.tmdbClient() ?: return@withContext null
        val line = runCatching {
            val s = tmdb.showStatus(id)
            com.ronimus.marquee.data.ShowStatusText.line(s.status, s.next?.season, s.next?.episode, s.next?.name, s.next?.airDate, s.lastAirDate,
                s.networks.firstOrNull()?.name, java.time.LocalDate.now())
        }.getOrNull()
        showStatusCache[id] = System.currentTimeMillis() to line
        line
    }

    // --- Next air dates for every show, for "New Episodes This Week". Asked of TMDB at most every
    // 12 hours (one call per show), kept in filesDir/upcoming.json.
    @kotlinx.serialization.Serializable
    data class Upcoming(val fetchedMs: Long = 0, val dates: Map<String, String> = emptyMap())
    private val upcomingFile = com.ronimus.marquee.data.JsonFile(java.io.File(getApplication<Application>().filesDir, "upcoming.json"), Upcoming.serializer())
    private val _nextAirs = MutableStateFlow(upcomingFile.read()?.dates ?: emptyMap())
    val nextAirs: StateFlow<Map<String, String>> = _nextAirs.asStateFlow()

    @OptIn(kotlinx.coroutines.FlowPreview::class)
    private fun refreshUpcoming() = viewModelScope.launch(Dispatchers.IO) {
        c.library.library.map { lib -> lib.shows.mapNotNull { s -> s.meta?.tmdbId?.takeIf { it > 0 }?.let { s.id to it } } }
            .distinctUntilChanged().debounce(15_000)
            .collectLatest { shows ->
                val saved = upcomingFile.read() ?: Upcoming()
                val now = System.currentTimeMillis()
                val missing = shows.any { (id, _) -> id !in saved.dates && now - saved.fetchedMs >= 3_600_000L }
                if (shows.isEmpty() || (now - saved.fetchedMs < 12 * 3_600_000L && !missing)) return@collectLatest
                val tmdb = c.library.tmdbClient() ?: return@collectLatest
                val dates = HashMap<String, String>()
                for ((id, tmdbId) in shows) {
                    runCatching { tmdb.showStatus(tmdbId).next?.airDate }.getOrNull()?.let { dates[id] = it }
                    kotlinx.coroutines.delay(250)
                }
                upcomingFile.write(Upcoming(now, dates))
                _nextAirs.value = dates
            }
    }

    init { refreshUpcoming() }

    // --- Community skip times (IntroDB). Cached per episode/film in filesDir/segments.json: found times
    // for 30 days, "nothing known" for 3 days (the community may have added it since). IMDb ids are cached too.
    @kotlinx.serialization.Serializable
    data class CachedSegments(val fetchedMs: Long, val segments: com.ronimus.marquee.data.IntroDb.Segments)
    @kotlinx.serialization.Serializable
    data class SegmentCache(val entries: Map<String, CachedSegments> = emptyMap(), val imdb: Map<String, String> = emptyMap())
    private val segmentFile = com.ronimus.marquee.data.JsonFile(java.io.File(getApplication<Application>().filesDir, "segments.json"), SegmentCache.serializer())
    private val segmentLock = kotlinx.coroutines.sync.Mutex()
    private val introDb by lazy { com.ronimus.marquee.data.IntroDb(c.http) }

    /** Intro/recap/credits for this episode (or film when [season] is null); null when off, unknown or offline. */
    suspend fun communitySegments(t: Title, season: Int?, episode: Int?): com.ronimus.marquee.data.IntroDb.Segments? = withContext(Dispatchers.IO) {
        if (!settings.value.communitySkips) return@withContext null
        val tmdbId = t.meta?.tmdbId?.takeIf { it > 0 } ?: return@withContext null
        segmentLock.withLock {
            var cache = segmentFile.read() ?: SegmentCache()
            val imdbKey = "${if (t is Show) "tv" else "movie"}:$tmdbId"
            val imdb = cache.imdb[imdbKey] ?: run {
                val id = runCatching { c.library.tmdbClient()?.imdbId(tmdbId, t is Show) }.getOrNull() ?: return@withLock null
                cache = cache.copy(imdb = cache.imdb + (imdbKey to id)); segmentFile.write(cache); id
            }
            val key = if (season != null && episode != null) "$imdb|$season|$episode" else "$imdb|movie"
            val now = System.currentTimeMillis()
            cache.entries[key]?.let { hit ->
                val ttl = if (hit.segments.isEmpty) 3 * 86_400_000L else 30 * 86_400_000L
                if (now - hit.fetchedMs < ttl) return@withLock hit.segments
            }
            val fresh = runCatching { if (season != null && episode != null) introDb.episode(imdb, season, episode) else introDb.movie(imdb) }
                .onFailure { android.util.Log.w("Marquee", "IntroDB $key", it) }
                .getOrNull() ?: return@withLock cache.entries[key]?.segments // offline: use what we had
            segmentFile.write(cache.copy(entries = cache.entries + (key to CachedSegments(now, fresh))))
            fresh
        }
    }

    // --- Season posters for show pages, from TMDB, cached per show in filesDir/seasonposters.json (refreshed
    // after a week so a new season's poster turns up).
    @kotlinx.serialization.Serializable
    data class SeasonPosters(val byShow: Map<String, Map<Int, String>> = emptyMap(), val fetchedMs: Map<String, Long> = emptyMap())
    private val seasonPosterFile = com.ronimus.marquee.data.JsonFile(java.io.File(getApplication<Application>().filesDir, "seasonposters.json"), SeasonPosters.serializer())
    private val _seasonPosters = MutableStateFlow(seasonPosterFile.read() ?: SeasonPosters())
    val seasonPosters: StateFlow<SeasonPosters> = _seasonPosters.asStateFlow()

    fun requestSeasonPosters(show: Show) {
        val tmdbId = show.meta?.tmdbId?.takeIf { it > 0 } ?: return
        val age = System.currentTimeMillis() - (_seasonPosters.value.fetchedMs[show.id] ?: 0L)
        if (age < 7 * 86_400_000L) return
        viewModelScope.launch(Dispatchers.IO) {
            val tmdb = c.library.tmdbClient() ?: return@launch
            val posters = runCatching { tmdb.seasonPosters(tmdbId) }.onFailure { android.util.Log.w("Marquee", "season posters ${show.id}", it) }.getOrNull() ?: return@launch
            val cur = _seasonPosters.value
            val next = SeasonPosters(cur.byShow + (show.id to posters), cur.fetchedMs + (show.id to System.currentTimeMillis()))
            _seasonPosters.value = next
            seasonPosterFile.write(next)
        }
    }

    // --- Title logos (TMDB's transparent title art) for the Home banner and film pages. Fetched once per
    // title when first shown, one at a time; "" records "TMDB has none" so it isn't asked again.
    @kotlinx.serialization.Serializable
    data class Logos(val urls: Map<String, String> = emptyMap())
    private val logosFile = com.ronimus.marquee.data.JsonFile(java.io.File(getApplication<Application>().filesDir, "logos.json"), Logos.serializer())
    private val _logos = MutableStateFlow(logosFile.read()?.urls ?: emptyMap())
    val logos: StateFlow<Map<String, String>> = _logos.asStateFlow()
    private val logoLock = kotlinx.coroutines.sync.Mutex()

    fun requestLogo(t: Title) {
        if (t.id in _logos.value || !settings.value.titleLogos) return
        val tmdbId = t.meta?.tmdbId?.takeIf { it > 0 } ?: return
        viewModelScope.launch(Dispatchers.IO) {
            logoLock.withLock {
                if (t.id in _logos.value) return@withLock
                val tmdb = c.library.tmdbClient() ?: return@withLock
                val url = runCatching { tmdb.logo(tmdbId, t is Show) }
                    .onFailure { android.util.Log.w("Marquee", "logo for ${t.id}", it) }
                    .getOrElse { return@withLock } // network trouble: try again next time it's shown
                _logos.value = _logos.value + (t.id to (url ?: ""))
                logosFile.write(Logos(_logos.value))
            }
        }
    }

    // --- Audio & subtitles check: reads each MKV film's track list (header only, a few KB) and lists
    // foreign-language films with no subtitles in your languages, and films with stereo-only audio.
    // Results are cached per file (key + size) in filesDir/tracks.json.
    @kotlinx.serialization.Serializable
    data class CachedTracks(val size: Long, val audio: List<String>, val subs: List<String>, val label: String? = null, val needs: String? = null, val stereo: Boolean = false)
    data class TrackIssue(val titleId: String, val fileKey: String, val label: String, val detail: String, val lang: String? = null)
    data class TracksReport(val needSubs: List<TrackIssue>, val stereo: List<TrackIssue>, val checked: Int, val notMkv: Int, val unreadable: Int) {
        fun text(): String = buildString {
            appendLine("Marquee — Audio & subtitles check ($checked MKV films checked; $notMkv not MKV, $unreadable unreadable)")
            appendLine()
            appendLine("Foreign language, no subtitles in your languages (${needSubs.size})")
            needSubs.forEach { appendLine("  ${it.label} — ${it.detail}") }
            appendLine()
            appendLine("Stereo or mono audio only (${stereo.size})")
            stereo.forEach { appendLine("  ${it.label} — ${it.detail}") }
        }
    }
    sealed interface TracksUi {
        data class Checking(val done: Int, val total: Int) : TracksUi
        data class Done(val report: TracksReport) : TracksUi
    }
    private val _tracks = MutableStateFlow<TracksUi?>(null)
    val tracksUi: StateFlow<TracksUi?> = _tracks.asStateFlow()
    private var tracksJob: kotlinx.coroutines.Job? = null
    private val tracksFile = com.ronimus.marquee.data.JsonFile(
        java.io.File(getApplication<Application>().filesDir, "tracks.json"),
        kotlinx.serialization.builtins.MapSerializer(kotlinx.serialization.serializer<String>(), CachedTracks.serializer()),
    )

    private fun readTracks(f: com.ronimus.marquee.model.VideoFile): List<com.ronimus.marquee.data.MkvChapters.Track>? =
        runCatching {
            c.fs.open(f.host, f.share, f.path).use { src ->
                com.ronimus.marquee.data.MkvChapters.tracks { pos, len ->
                    if (pos >= src.size) ByteArray(0) else {
                        val want = minOf(len.toLong(), src.size - pos).toInt()
                        val buf = ByteArray(want)
                        var got = 0
                        while (got < want) { val n = src.read(buf, pos + got, got, want - got); if (n <= 0) break; got += n }
                        buf.copyOf(got)
                    }
                }
            }
        }.getOrNull()

    fun checkTracks() {
        if (tracksJob?.isActive == true) return
        tracksJob = viewModelScope.launch(Dispatchers.IO) {
            val preferred = com.ronimus.marquee.data.AutoSubs.preferred(settings.value.subtitleLanguages.ifBlank { "en" })
            val cache = HashMap(tracksFile.read() ?: emptyMap())
            val movies = c.library.library.value.movies.sortedBy { it.displayTitle.lowercase() }
            val need = mutableListOf<TrackIssue>(); val stereo = mutableListOf<TrackIssue>()
            var checked = 0; var notMkv = 0; var unreadable = 0
            movies.forEachIndexed { i, m ->
                if (i % 5 == 0) _tracks.value = TracksUi.Checking(i, movies.size)
                val f = m.file
                val ext = f.fileName.substringAfterLast('.').lowercase()
                if (ext != "mkv" && ext != "webm") { notMkv++; return@forEachIndexed }
                val label = m.displayTitle + (m.displayYear?.let { " ($it)" } ?: "")
                val hit = cache[f.key]?.takeIf { it.size == f.size }
                val entry = hit ?: readTracks(f)?.let { t ->
                    CachedTracks(
                        f.size,
                        t.filter { it.isAudio }.map { "${it.language}:${it.channels}:${it.codec}" },
                        t.filter { it.isSubtitle }.map { it.language + if (it.forced) " (forced)" else "" },
                        com.ronimus.marquee.data.TrackReport.bestAudioLabel(t),
                        com.ronimus.marquee.data.TrackReport.neededSubtitles(t, f.subtitles, preferred),
                        com.ronimus.marquee.data.TrackReport.stereoOnly(t),
                    ).also { cache[f.key] = it }
                }
                if (entry == null) { unreadable++; return@forEachIndexed }
                checked++
                // Sidecars added since the cache was written still count.
                val stillNeeds = entry.needs?.takeIf { _ -> f.subtitles.none { s -> com.ronimus.marquee.data.AutoSubs.normalize(s.substringBeforeLast('.').substringAfterLast('.')) == com.ronimus.marquee.data.AutoSubs.normalize(entry.needs) } }
                if (stillNeeds != null) {
                    val audioLang = entry.audio.firstOrNull()?.substringBefore(':')?.let { java.util.Locale(it).getDisplayLanguage(java.util.Locale.ENGLISH).ifBlank { it } } ?: "?"
                    need += TrackIssue(m.id, f.key, label, "$audioLang audio" + (if (entry.subs.isEmpty()) ", no subtitles" else ", subtitles: ${entry.subs.joinToString()}"), stillNeeds)
                }
                if (entry.stereo) stereo += TrackIssue(m.id, f.key, label, entry.label ?: "stereo")
                if (i % 50 == 0) runCatching { tracksFile.write(HashMap(cache)) }
            }
            runCatching { tracksFile.write(HashMap(cache)) }
            _tracks.value = TracksUi.Done(TracksReport(need, stereo, checked, notMkv, unreadable))
        }
    }

    fun closeTracks() { tracksJob?.cancel(); _tracks.value = null }

    // --- Prepare subtitles in the background (Settings → Subtitles): while Marquee is open on the TV,
    // fetch missing subtitles for the library a few a day, newest films first, so playback doesn't wait.
    // Leaves 2 OpenSubtitles downloads a day for films you actually start; a film with no match isn't
    // asked again for 30 days.
    private val prepPrefs by lazy { getApplication<Application>().getSharedPreferences("sub_prep", android.content.Context.MODE_PRIVATE) }
    private val _prepStatus = MutableStateFlow("")
    val prepStatus: StateFlow<String> = _prepStatus.asStateFlow()

    @OptIn(kotlinx.coroutines.FlowPreview::class)
    private fun prepareSubtitlesInBackground() = viewModelScope.launch(Dispatchers.IO) {
        if (!getApplication<Application>().packageManager.hasSystemFeature(android.content.pm.PackageManager.FEATURE_LEANBACK)) return@launch
        kotlinx.coroutines.flow.combine(c.library.library, settings.map { Triple(it.prepareSubtitles, it.prepareSubtitlesPerDay, it.subtitleMode) }.distinctUntilChanged()) { lib, s -> lib to s }
            .debounce(60_000)
            .collectLatest { (lib, s) ->
                val (on, perDay, mode) = s
                if (!on || !hasOpenSubtitles() || settings.value.currentProfile.kids) return@collectLatest
                val today = System.currentTimeMillis() / 86_400_000L
                if (prepPrefs.getLong("day", -1) != today) prepPrefs.edit().putLong("day", today).putInt("used", 0).apply()
                val preferred = com.ronimus.marquee.data.AutoSubs.preferred(settings.value.subtitleLanguages.ifBlank { "en" })
                val tried = prepPrefs.getStringSet("tried", emptySet()).orEmpty().mapNotNull { e ->
                    e.substringBefore('|') to (e.substringAfter('|').toLongOrNull() ?: return@mapNotNull null)
                }.toMap()
                val cache = HashMap(tracksFile.read() ?: emptyMap())
                val now = System.currentTimeMillis()
                for (m in lib.movies.sortedByDescending { it.addedMs }) {
                    c.playbackActive.first { !it }
                    if (!settings.value.prepareSubtitles || settings.value.currentProfile.kids) break
                    val used = prepPrefs.getInt("used", 0)
                    if (used >= perDay || (com.ronimus.marquee.data.OpenSubtitles.lastRemaining ?: 99) <= 2) break
                    val f = m.file
                    if (f.host == com.ronimus.marquee.smb.LocalFs.HOST) continue
                    if ((tried[f.key] ?: 0L) > now - 30 * 86_400_000L) continue
                    val ext = f.fileName.substringAfterLast('.').lowercase()
                    val sideLangs = com.ronimus.marquee.data.SubtitleDiscovery.playable(f.subtitles).map { com.ronimus.marquee.data.SubtitleDiscovery.language(f.fileName, it) }
                    val lang = if (ext == "mkv" || ext == "webm") {
                        val t = cache[f.key]?.takeIf { it.size == f.size } ?: readTracks(f)?.let { tr ->
                            CachedTracks(f.size, tr.filter { it.isAudio }.map { "${it.language}:${it.channels}:${it.codec}" },
                                tr.filter { it.isSubtitle }.map { it.language + if (it.forced) " (forced)" else "" },
                                com.ronimus.marquee.data.TrackReport.bestAudioLabel(tr),
                                com.ronimus.marquee.data.TrackReport.neededSubtitles(tr, f.subtitles, preferred),
                                com.ronimus.marquee.data.TrackReport.stereoOnly(tr)).also { cache[f.key] = it }
                        } ?: continue
                        val embedded = t.subs.filterNot { it.endsWith("(forced)") }
                        com.ronimus.marquee.data.AutoSubs.needed(t.audio.firstOrNull()?.substringBefore(':'), embedded + sideLangs, preferred, always = mode == "ALWAYS")
                    } else if (mode == "ALWAYS") {
                        com.ronimus.marquee.data.AutoSubs.needed(null, sideLangs, preferred, always = true)
                    } else null
                    if (lang == null) continue
                    c.playbackActive.first { !it }
                    if (!settings.value.prepareSubtitles || settings.value.currentProfile.kids) break
                    _prepStatus.value = "Fetching subtitles for ${m.displayTitle}…"
                    val ok = try {
                        Result.success(autoSubtitle(PlayRequest(m.id, null, 0), f.key, lang) != null)
                    } catch (e: kotlinx.coroutines.CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        Result.failure(e)
                    }
                    prepPrefs.edit().putInt("used", used + 1)
                        .putStringSet("tried", (prepPrefs.getStringSet("tried", emptySet()).orEmpty().filterNot { it.startsWith(f.key + "|") } + "${f.key}|$now").toSet()).apply()
                    if (ok.isFailure) break // network, account or quota trouble: try again tomorrow
                    kotlinx.coroutines.delay(5_000)
                }
                runCatching { tracksFile.write(HashMap(cache)) }
                _prepStatus.value = "Today: ${prepPrefs.getInt("used", 0)} of $perDay" +
                    (com.ronimus.marquee.data.OpenSubtitles.lastRemaining?.let { " · OpenSubtitles downloads left: $it" } ?: "")
            }
    }

    init { prepareSubtitlesInBackground() }

    /** Fetch from the report: the best OpenSubtitles match, saved next to the film. */
    fun fetchSubtitlesFor(issue: TrackIssue) = viewModelScope.launch {
        val lang = issue.lang ?: return@launch
        _message.value = runCatching {
            val path = autoSubtitle(PlayRequest(issue.titleId, null, 0), issue.fileKey, lang)
            if (path == null) "No ${lang.uppercase()} subtitles found for ${issue.label}" else "Saved ${path.substringAfterLast('/')}"
        }.getOrElse { "Couldn't fetch subtitles: ${it.message}" }
    }

    fun saveTracksReport() = viewModelScope.launch {
        val r = (_tracks.value as? TracksUi.Done)?.report ?: return@launch
        _message.value = runCatching {
            val stamp = java.text.SimpleDateFormat("yyyyMMdd-HHmm", java.util.Locale.US).format(java.util.Date())
            "Saved to " + c.library.writeReport("audio-subtitles-$stamp.txt", r.text())
        }.getOrElse { "Couldn't save the report: ${it.message}" }
    }

    // --- Artwork check: titles with no poster, a NAS "poster" that's the wrong shape (a still or a
    // logo), or no backdrop. NAS images are measured from their first bytes, not downloaded.
    data class ArtIssue(val titleId: String, val label: String, val why: String)
    data class ArtworkReport(val noPoster: List<ArtIssue>, val suspect: List<ArtIssue>, val noBackdrop: List<ArtIssue>) {
        fun text(): String = buildString {
            fun block(name: String, l: List<ArtIssue>) {
                appendLine("$name (${l.size})")
                l.forEach { appendLine("  ${it.label}" + if (it.why.isNotEmpty()) " — ${it.why}" else "") }
                appendLine()
            }
            appendLine("Marquee — Artwork check")
            appendLine()
            block("No poster", noPoster); block("Poster looks wrong", suspect); block("No backdrop", noBackdrop)
        }
    }
    sealed interface ArtworkUi {
        data class Checking(val done: Int, val total: Int) : ArtworkUi
        data class Done(val report: ArtworkReport) : ArtworkUi
    }
    private val _artwork = MutableStateFlow<ArtworkUi?>(null)
    val artwork: StateFlow<ArtworkUi?> = _artwork.asStateFlow()
    private var artworkJob: kotlinx.coroutines.Job? = null

    fun checkArtwork() {
        if (artworkJob?.isActive == true) return
        artworkJob = viewModelScope.launch(Dispatchers.IO) {
            val titles = c.library.library.value.titles.sortedBy { it.displayTitle.lowercase() }
            fun label(t: Title) = t.displayTitle + (t.displayYear?.let { " ($it)" } ?: "") + if (t is Show) "  · TV" else ""
            val none = mutableListOf<ArtIssue>(); val odd = mutableListOf<ArtIssue>(); val noBack = mutableListOf<ArtIssue>()
            titles.forEachIndexed { i, t ->
                if (i % 10 == 0) _artwork.value = ArtworkUi.Checking(i, titles.size)
                val poster = t.posterUrl
                when {
                    poster == null -> none += ArtIssue(t.id, label(t), "")
                    // Only NAS pictures can be the wrong shape; TMDB and chosen posters are real posters.
                    t.meta?.userPoster == null && t.localPoster != null && poster == t.localPoster ->
                        c.library.imageSize(poster)?.let { (w, h) -> com.ronimus.marquee.data.ImageSize.posterProblem(w, h) }
                            ?.let { why -> odd += ArtIssue(t.id, label(t), "$why: ${poster.substringAfterLast('/')}") }
                }
                if ((t.meta?.userBackdrop ?: t.localBackdrop ?: t.meta?.backdrop) == null) noBack += ArtIssue(t.id, label(t), "")
            }
            _artwork.value = ArtworkUi.Done(ArtworkReport(none, odd, noBack))
        }
    }

    fun closeArtwork() { artworkJob?.cancel(); _artwork.value = null }

    // --- Backdrop from a video frame: for titles TMDB has no backdrop for (obscure documentaries, old shorts).
    sealed interface FramePickUi {
        val label: String
        data class Loading(override val label: String, val got: Int, val total: Int) : FramePickUi
        data class Ready(override val label: String, val titleId: String, val frames: List<android.graphics.Bitmap>) : FramePickUi
        data class Saving(override val label: String) : FramePickUi
        data class Failed(override val label: String, val why: String) : FramePickUi
    }
    private val _framePick = MutableStateFlow<FramePickUi?>(null)
    val framePick: StateFlow<FramePickUi?> = _framePick.asStateFlow()
    private var framePickJob: kotlinx.coroutines.Job? = null

    private fun frameSource(t: Title): VideoFile? = when (t) {
        is Movie -> t.file
        is Show -> t.episodes.firstOrNull()?.file
    }

    fun pickBackdropFrame(titleId: String) {
        val t = c.library.library.value.find(titleId) ?: return
        val label = t.displayTitle
        val f = frameSource(t) ?: run { _framePick.value = FramePickUi.Failed(label, "No video file found for this title."); return }
        if (f.host == com.ronimus.marquee.smb.LocalFs.HOST) { _framePick.value = FramePickUi.Failed(label, "Only titles on the NAS can be given a backdrop this way."); return }
        val minutes = t.meta?.runtimeMin ?: if (t is Show) 40 else 90
        val positions = com.ronimus.marquee.data.BackdropFile.positions(minutes * 60_000L)
        framePickJob?.cancel()
        _framePick.value = FramePickUi.Loading(label, 0, positions.size)
        framePickJob = viewModelScope.launch {
            val url = c.streamServer.urlFor(f.host, f.share, f.path).toString()
            val frames = com.ronimus.marquee.player.grabFrames(getApplication(), url, positions) { n ->
                _framePick.value = FramePickUi.Loading(label, n, positions.size)
            }.map { it.second }
            _framePick.value = if (frames.isEmpty()) FramePickUi.Failed(label, "Couldn't read pictures from the video.")
            else FramePickUi.Ready(label, titleId, frames)
        }
    }

    /** Saves the chosen frame next to the video as a new file (never overwrites) and uses it as the backdrop. */
    fun saveBackdropFrame(index: Int) {
        val ready = _framePick.value as? FramePickUi.Ready ?: return
        val t = c.library.library.value.find(ready.titleId) ?: return
        val f = frameSource(t) ?: return
        val bmp = ready.frames.getOrNull(index) ?: return
        _framePick.value = FramePickUi.Saving(ready.label)
        framePickJob = viewModelScope.launch(Dispatchers.IO) {
            val result = runCatching {
                val path = com.ronimus.marquee.data.BackdropFile.target(f.path, t is Show) { c.smb.exists(f.host, f.share, it) }
                    ?: throw IllegalStateException("A fanart and a backdrop picture already exist there; nothing was overwritten.")
                val soft = if (bmp.config == android.graphics.Bitmap.Config.HARDWARE) bmp.copy(android.graphics.Bitmap.Config.ARGB_8888, false) else bmp
                val bytes = java.io.ByteArrayOutputStream().use { out -> soft.compress(android.graphics.Bitmap.CompressFormat.JPEG, 90, out); out.toByteArray() }
                c.smb.writeAtomically(f.host, f.share, path, bytes)
                val uri = com.ronimus.marquee.smb.SmbUri.build(f.host, f.share, path).toString()
                c.library.setArtwork(t.id, null, uri, t.meta?.tmdbId)
                path
            }
            result.onSuccess { path ->
                _framePick.value = null
                (_artwork.value as? ArtworkUi.Done)?.let { d ->
                    _artwork.value = ArtworkUi.Done(d.report.copy(noBackdrop = d.report.noBackdrop.filter { it.titleId != t.id }))
                }
                showMessage("Backdrop saved: ${path.substringAfterLast('/')}")
            }.onFailure { e ->
                _framePick.value = FramePickUi.Failed(ready.label, "Couldn't save it: ${e.message ?: e.javaClass.simpleName}")
            }
        }
    }

    fun closeFramePick() { framePickJob?.cancel(); _framePick.value = null }

    /** "Use TMDB posters": for every wrong-shaped NAS poster, use the TMDB poster instead (NAS files untouched). */
    fun useTmdbPostersForSuspects() {
        val r = (_artwork.value as? ArtworkUi.Done)?.report ?: return
        val lib = c.library.library.value
        var n = 0
        r.suspect.forEach { i -> lib.find(i.titleId)?.meta?.poster?.let { c.library.setArtwork(i.titleId, it, null); n++ } }
        _artwork.value = ArtworkUi.Done(r.copy(suspect = r.suspect.filter { i -> lib.find(i.titleId)?.meta?.poster == null }))
        showMessage(if (n == 0) "None of these has a TMDB poster to use" else "Using the TMDB poster for $n title${if (n == 1) "" else "s"}")
    }

    fun saveArtworkReport() = viewModelScope.launch {
        val r = (_artwork.value as? ArtworkUi.Done)?.report ?: return@launch
        _message.value = runCatching {
            val stamp = java.text.SimpleDateFormat("yyyyMMdd-HHmm", java.util.Locale.US).format(java.util.Date())
            "Saved to " + c.library.writeReport("artwork-$stamp.txt", r.text())
        }.getOrElse { "Couldn't save the report: ${it.message}" }
    }

    fun saveGapsReport() = viewModelScope.launch {
        _message.value = runCatching {
            val stamp = java.text.SimpleDateFormat("yyyyMMdd-HHmm", java.util.Locale.US).format(java.util.Date())
            "Saved to " + c.library.writeReport("collections-$stamp.txt", com.ronimus.marquee.data.CollectionGaps.text(_gaps.value))
        }.getOrElse { "Couldn't save the report: ${it.message}" }
    }

    // --- IMDb / Rotten Tomatoes / Metacritic (OMDb), cached on this device for 30 days. Film pages
    // look a title up when opened; in the background the rest of the library is filled in slowly,
    // within a daily allowance, so sorting and the score rows work for everything.

    private val ratingsFile = com.ronimus.marquee.data.JsonFile(
        java.io.File(getApplication<Application>().filesDir, "ratings.json"),
        kotlinx.serialization.builtins.MapSerializer(kotlinx.serialization.serializer<String>(), com.ronimus.marquee.data.OmdbRatings.serializer()),
    )
    /** Every answer so far, including remembered "no scores" ones. Written to disk in batches. */
    private val ratingsCache: MutableMap<String, com.ronimus.marquee.data.OmdbRatings> by lazy {
        java.util.concurrent.ConcurrentHashMap(ratingsFile.read() ?: emptyMap())
    }
    /** What Home and sorting read. Published in batches so Home isn't rebuilt on every lookup. */
    private val _scores = MutableStateFlow<Map<String, com.ronimus.marquee.data.OmdbRatings>>(emptyMap())
    val scores: StateFlow<Map<String, com.ronimus.marquee.data.OmdbRatings>> = _scores.asStateFlow()
    private val omdbKeyChanged = MutableStateFlow(0)
    private val budgetPrefs by lazy { getApplication<Application>().getSharedPreferences("omdb_budget", android.content.Context.MODE_PRIVATE) }

    val hasOmdbKey: Boolean get() = c.settings.omdbKey.isNotBlank()

    fun scoreLookup(map: Map<String, com.ronimus.marquee.data.OmdbRatings>): com.ronimus.marquee.data.ScoreLookup =
        { t -> com.ronimus.marquee.data.OmdbRatings.keyFor(t)?.let { map[it] }?.takeUnless { it.isEmpty } }

    private fun publishScores() { _scores.value = HashMap(ratingsCache) }
    private fun saveScores() { runCatching { ratingsFile.write(HashMap(ratingsCache)) } }

    /** Lookups left today for the background fill. Film pages don't count against it, so they always work. */
    private fun backgroundLookupsLeft(): Int {
        val today = System.currentTimeMillis() / 86_400_000L
        if (budgetPrefs.getLong("day", -1) != today) budgetPrefs.edit().putLong("day", today).putInt("used", 0).putBoolean("blocked", false).apply()
        if (budgetPrefs.getBoolean("blocked", false)) return 0
        return (BACKGROUND_LOOKUPS_PER_DAY - budgetPrefs.getInt("used", 0)).coerceAtLeast(0)
    }
    private fun spendLookup() = budgetPrefs.edit().putInt("used", budgetPrefs.getInt("used", 0) + 1).apply()
    private fun blockForToday() = budgetPrefs.edit().putBoolean("blocked", true).apply()

    /**
     * Looks [t] up and caches the answer, including "OMDb has nothing", so it isn't asked again for a month.
     * Null when it couldn't ask (no network, no TMDB). Throws [com.ronimus.marquee.data.OmdbKeyException].
     */
    private fun fetchScores(t: Title, key: String, cacheKey: String): com.ronimus.marquee.data.OmdbRatings? {
        val tmdb = c.library.tmdbClient() ?: return null
        val now = System.currentTimeMillis()
        val result = try {
            val imdbId = tmdb.imdbId(t.meta!!.tmdbId, t is Show)
            if (imdbId == null) com.ronimus.marquee.data.OmdbRatings.none(now)
            else com.ronimus.marquee.data.Omdb(c.http, key).ratings(imdbId)
        } catch (e: com.ronimus.marquee.data.OmdbKeyException) {
            throw e
        } catch (e: com.ronimus.marquee.data.OmdbNotFoundException) {
            com.ronimus.marquee.data.OmdbRatings.none(now)
        } catch (e: Exception) {
            android.util.Log.w("Marquee", "ratings for ${t.displayTitle}", e)
            return null
        }
        ratingsCache[cacheKey] = result
        return result
    }

    /** Scores for [t], or null without an OMDb key, a TMDB match, or an answer. Never throws. */
    suspend fun externalRatings(t: Title): com.ronimus.marquee.data.OmdbRatings? = withContext(Dispatchers.IO) {
        val key = c.settings.omdbKey.takeIf { it.isNotBlank() } ?: return@withContext null
        val cacheKey = com.ronimus.marquee.data.OmdbRatings.keyFor(t) ?: return@withContext null
        val cached = ratingsCache[cacheKey]
        if (cached != null && cached.isFresh(System.currentTimeMillis())) return@withContext cached.takeUnless { it.isEmpty }
        val fresh = runCatching { fetchScores(t, key, cacheKey) }
            .onFailure { android.util.Log.w("Marquee", "ratings for ${t.displayTitle}", it) }.getOrNull()
        if (fresh != null) { saveScores(); publishScores() }
        (fresh ?: cached)?.takeUnless { it.isEmpty } // an old answer beats none
    }

    @OptIn(kotlinx.coroutines.FlowPreview::class, kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    private fun fillScoresInBackground() = viewModelScope.launch(Dispatchers.IO) {
        publishScores()
        kotlinx.coroutines.flow.combine(library, omdbKeyChanged) { lib, _ -> lib }
            .debounce(5_000)
            .collectLatest { lib ->
                val key = c.settings.omdbKey.takeIf { it.isNotBlank() } ?: return@collectLatest
                val now = System.currentTimeMillis()
                // Never-asked titles first, newest additions first; then answers past a month old.
                val todo = lib.titles.mapNotNull { t -> com.ronimus.marquee.data.OmdbRatings.keyFor(t)?.let { t to it } }
                    .distinctBy { it.second }
                    .filter { (_, k) -> ratingsCache[k]?.isFresh(now) != true }
                    .sortedWith(compareBy<Pair<Title, String>> { ratingsCache[it.second] != null }.thenByDescending { it.first.addedMs })
                var sinceSave = 0
                try {
                    for ((t, k) in todo) {
                        if (backgroundLookupsLeft() <= 0) break
                        spendLookup()
                        fetchScores(t, key, k)
                        if (++sinceSave >= 25) { saveScores(); publishScores(); sinceSave = 0 }
                        kotlinx.coroutines.delay(400)
                    }
                } catch (e: com.ronimus.marquee.data.OmdbKeyException) {
                    android.util.Log.w("Marquee", "OMDb stopped the background fill", e)
                    blockForToday()
                } finally {
                    if (sinceSave > 0) { saveScores(); publishScores() }
                }
            }
    }

    /** "312 of 340 titles" for Settings: how much of the library has been asked about. */
    fun scoreCoverage(): Pair<Int, Int> {
        val keys = library.value.titles.mapNotNull { com.ronimus.marquee.data.OmdbRatings.keyFor(it) }.toSet()
        val done = keys.count { ratingsCache.containsKey(it) }
        return done to keys.size
    }

    fun setOmdbKey(key: String) {
        c.settings.omdbKey = key
        ratingsCache.clear()
        saveScores(); publishScores()
        budgetPrefs.edit().putBoolean("blocked", false).apply()
        omdbKeyChanged.value++
        showMessage(if (key.isBlank()) "OMDb key removed" else "OMDb key saved: scores appear on film pages and fill in across the library")
    }

    init { fillScoresInBackground() }

    // --- Wanted list: films and shows to get; they come off by themselves when they turn up in the library.

    fun toggleWanted(item: com.ronimus.marquee.model.Wanted) {
        val was = com.ronimus.marquee.data.WantedList.has(userState.value, item.tmdbId, item.isShow)
        c.userState.toggleWanted(item)
        showMessage(if (was) "Removed ${item.title} from your Wanted list" else "Added ${item.title} to your Wanted list")
    }

    fun wantedFrom(p: com.ronimus.marquee.data.CollectionPart) =
        com.ronimus.marquee.model.Wanted(p.tmdbId, false, p.title, p.year, p.poster, p.releaseDate)

    fun wantedFrom(cand: com.ronimus.marquee.data.Tmdb.Candidate, isShow: Boolean) =
        com.ronimus.marquee.model.Wanted(cand.id, isShow, cand.title, cand.year, cand.poster, cand.releaseDate)

    /** TMDB films and shows matching [query] that aren't in the library, for "Not in your library" in Search. */
    suspend fun searchOutside(query: String): List<Pair<com.ronimus.marquee.data.Tmdb.Candidate, Boolean>> = withContext(Dispatchers.IO) {
        val tmdb = c.library.tmdbClient() ?: return@withContext emptyList()
        val lib = library.value
        val ownedMovies = lib.movies.mapNotNull { it.meta?.tmdbId }.toSet()
        val ownedShows = lib.shows.mapNotNull { it.meta?.tmdbId }.toSet()
        val movies = runCatching { tmdb.searchMovies(query, null) }.getOrDefault(emptyList()).filter { it.id !in ownedMovies }.take(12)
        val shows = runCatching { tmdb.searchShows(query, null) }.getOrDefault(emptyList()).filter { it.id !in ownedShows }.take(6)
        movies.map { it to false } + shows.map { it to true }
    }

    fun saveWantedList() = viewModelScope.launch {
        _message.value = runCatching {
            val today = java.time.LocalDate.now().toString()
            val text = com.ronimus.marquee.data.WantedList.text(com.ronimus.marquee.data.WantedList.active(userState.value, today), today)
            "Saved to " + c.library.writeReport("wanted-$today.txt", text)
        }.getOrElse { "Couldn't save the list: ${it.message}" }
    }

    @OptIn(kotlinx.coroutines.FlowPreview::class)
    private fun watchWantedArrivals() = viewModelScope.launch(Dispatchers.Default) {
        kotlinx.coroutines.flow.combine(library, userState) { lib, st -> com.ronimus.marquee.data.WantedList.arrivals(st, lib) }
            .debounce(3_000)
            .collect { got ->
                if (got.isEmpty()) return@collect
                c.userState.markArrived(got)
                showMessage(
                    if (got.size == 1) "${got.first().title} from your Wanted list is now in your library"
                    else "${got.size} films from your Wanted list are now in your library: " + got.take(3).joinToString(", ") { it.title },
                )
            }
    }

    init { watchWantedArrivals() }

    // --- stats

    /** [period]: 0 = this year, 1 = last year, 2 = all time. */
    fun watchStats(period: Int): com.ronimus.marquee.data.WatchStats.Stats {
        val cal = java.util.Calendar.getInstance()
        val year = cal.get(java.util.Calendar.YEAR)
        fun startOf(y: Int) = java.util.Calendar.getInstance().apply { clear(); set(y, 0, 1) }.timeInMillis
        val (from, to) = when (period) {
            0 -> startOf(year) to Long.MAX_VALUE
            1 -> startOf(year - 1) to startOf(year)
            else -> 0L to Long.MAX_VALUE
        }
        return com.ronimus.marquee.data.WatchStats.compute(library.value, userState.value, from, to) { ms ->
            java.util.Calendar.getInstance().apply { timeInMillis = ms }.get(java.util.Calendar.MONTH) + 1
        }
    }

    fun removeFromHistory(id: String) = c.userState.removeFromHistory(id)

    fun libraryTotals() = com.ronimus.marquee.data.WatchStats.totals(library.value, userState.value)

    // --- new episodes across all shows

    data class NewEpisodes(val show: Show, val episodes: List<MissingEpisode>)
    private val _newEpisodes = MutableStateFlow<List<NewEpisodes>?>(null)
    val newEpisodes: StateFlow<List<NewEpisodes>?> = _newEpisodes.asStateFlow()
    private val _newEpisodesCheck = MutableStateFlow<Pair<Int, Int>?>(null)
    val newEpisodesCheck: StateFlow<Pair<Int, Int>?> = _newEpisodesCheck.asStateFlow()

    /** Episodes aired in the last [days] days that aren't in the library, for every matched show. */
    fun checkNewEpisodes(days: Int = 120) {
        if (_newEpisodesCheck.value != null) return
        val shows = library.value.shows.filter { (it.meta?.tmdbId ?: 0) > 0 }
        val since = java.time.LocalDate.now().minusDays(days.toLong()).toString()
        viewModelScope.launch {
            _newEpisodesCheck.value = 0 to shows.size
            val out = mutableListOf<NewEpisodes>()
            try {
                shows.forEachIndexed { i, sh ->
                    runCatching { missingEpisodes(sh) }.getOrNull()
                        ?.filter { (it.airDate ?: "") >= since && it.season > 0 }
                        ?.takeIf { it.isNotEmpty() }?.let { out += NewEpisodes(sh, it) }
                    _newEpisodesCheck.value = (i + 1) to shows.size
                }
            } finally {
                _newEpisodes.value = out.sortedByDescending { n -> n.episodes.maxOf { it.airDate ?: "" } }
                _newEpisodesCheck.value = null
            }
        }
    }

    // --- custom rows

    /** Genres in the library, for the custom row editor. */
    fun libraryGenres(): List<String> = library.value.titles.flatMap { it.meta?.genres.orEmpty() }.distinct().sorted()

    fun libraryDecades(): List<Int> = library.value.titles.mapNotNull { it.displayYear }.filter { it >= 1900 }.map { it / 10 * 10 }.distinct().sorted()

    /** How many titles [row] would show right now. */
    fun customRowCount(row: com.ronimus.marquee.data.CustomRow): Int =
        library.value.titles.filterNot { userState.value.isHidden(it.id) }.count { row.matches(it, userState.value, ::hasUhdCopy, scoreLookup(scores.value)) }

    /** Saves a new or edited custom row; its name is kept unique among all Home rows. */
    fun saveCustomRow(row: com.ronimus.marquee.data.CustomRow): com.ronimus.marquee.data.CustomRow {
        val s = settings.value
        val oldName = s.customRows.firstOrNull { it.id == row.id }?.name
        val taken = (homeRowNames() + s.customRows.map { it.name }).toSet() - setOfNotNull(oldName)
        val saved = row.copy(name = com.ronimus.marquee.data.CustomRow.uniqueName(row.name, taken))
        c.settings.update { st ->
            val list = if (st.customRows.any { it.id == row.id }) st.customRows.map { if (it.id == row.id) saved else it } else st.customRows + saved
            // A rename keeps the row's place and visibility in every profile's layout.
            fun ren(l: List<String>) = if (oldName != null && oldName != saved.name) l.map { if (it == oldName) saved.name else it } else l
            st.copy(
                customRows = list,
                homeRowOrder = ren(st.homeRowOrder), homeHiddenRows = ren(st.homeHiddenRows),
                profileHomeRows = st.profileHomeRows.mapValues { (_, v) -> v.copy(order = ren(v.order), hidden = ren(v.hidden)) },
            )
        }
        return saved
    }

    fun deleteCustomRow(id: String) = c.settings.update { st -> st.copy(customRows = st.customRows.filterNot { it.id == id }) }

    fun setHomeLayout(order: List<String>, hidden: List<String>) =
        c.settings.update { s ->
            if (s.activeProfile == Profile.MAIN) s.copy(homeRowOrder = order, homeHiddenRows = hidden)
            else s.copy(profileHomeRows = s.profileHomeRows + (s.activeProfile to com.ronimus.marquee.data.HomeRowsSetting(order, hidden)))
        }

    /** Plays a local extra in the built-in player; it doesn't count as watching the film or show. */
    /** Every episode of [show] in a random order, in Marquee's own player (other players can't shuffle). */
    fun shuffle(show: Show) = navigate(Screen.Player(PlayRequest(show.id, null, 0L, shuffleSeed = System.nanoTime())))

    fun startCinema(collection: com.ronimus.marquee.data.MovieCollection) {
        val films = collection.titles.filterIsInstance<Movie>().filter { library.value.find(it.id) != null && !userState.value.isHidden(it.id) }
        val queue = films.filterNot { Rows.watched(it, userState.value) }.ifEmpty { films }
        val first = queue.firstOrNull() ?: return
        val target = Rows.playTarget(first, userState.value)
        navigate(Screen.Player(PlayRequest(first.id, target.file.key, target.startMs, cinemaRemaining = queue.drop(1).map { it.id })))
    }

    /** Marathon: the player hands over to the next film in the collection, replacing itself so Back still goes to where you were. */
    fun continueWithFilm(next: Title) {
        val current = _backStack.value.lastOrNull() as? Screen.Player
        val target = Rows.playTarget(next, userState.value)
        val remaining = current?.request?.cinemaRemaining?.dropWhile { it != next.id }?.drop(1)
        val screen = Screen.Player(PlayRequest(next.id, target.file.key, target.startMs, cinemaRemaining = remaining))
        if (current != null) replaceTop(screen) else navigate(screen)
    }

    fun playExtra(title: Title, path: String) = navigate(Screen.Player(PlayRequest(title.id, null, 0L, extraPath = path)))

    data class VersionPrompt(val movie: Movie, val fromStart: Boolean, val option: PlayerOption?)
    private val _versionPrompt = MutableStateFlow<VersionPrompt?>(null)
    val versionPrompt: StateFlow<VersionPrompt?> = _versionPrompt.asStateFlow()
    /** Explicit selection must be available even when a movie has saved resume progress. */
    fun selectVersion(movie: Movie) {
        val current = library.value.find(movie.id) as? Movie ?: return
        if (current.versions.isNotEmpty()) _versionPrompt.value = VersionPrompt(current, false, null)
    }
    fun dismissVersionPrompt() { _versionPrompt.value = null }

    fun start(request: PlayRequest, option: PlayerOption, reason: String?, remember: Boolean = false) {
        _prompt.value = null
        if (remember && option.choice != PlayerChoice.ASK) {
            updateSettings { it.copy(player = option.choice, playerApp = option.pkg, playerAppLabel = option.label) }
            _message.value = "${option.label} is now your default player (change it in Settings)"
        }
        when (option.choice) {
            PlayerChoice.BUILT_IN -> navigate(Screen.Player(request))
            PlayerChoice.ASK -> _prompt.value = PlayerPrompt(request, reason, includeBuiltIn = true)
            else -> launchExternal(request, option)
        }
    }

    fun dismissPrompt() { _prompt.value = null }

    /**
     * From the assistant or system search: play the title asked for when it's clear which one,
     * otherwise open Search with the words. Waits briefly for the library on a cold start.
     */
    fun voiceRequest(query: String, play: Boolean) = viewModelScope.launch {
        val q = query.trim()
        if (q.isEmpty()) { if (play) goHome(); return@launch }
        val lib = kotlinx.coroutines.withTimeoutOrNull(20_000) { library.first { it.titles.isNotEmpty() } } ?: library.value
        val results = com.ronimus.marquee.data.LibrarySearch.search(lib.titles, q, limit = 10)
        val pick = if (play) com.ronimus.marquee.data.LibrarySearch.voicePick(results, q) else null
        if (pick != null) {
            _backStack.value = listOf(Screen.Home(), Screen.Details(pick.id))
            play(pick)
        } else {
            searchQuery.value = q
            _backStack.value = listOf(Screen.Home(), Screen.Search)
        }
    }

    /** marquee://details?title=… from the "Recently added" row on the TV home screen. */
    fun openDetailsFromLauncher(uri: android.net.Uri) {
        val titleId = uri.getQueryParameter("title") ?: return
        val t = library.value.find(titleId)
        _backStack.value = if (t != null) listOf(Screen.Home(), Screen.Details(t.id)) else listOf(Screen.Home())
    }

    /** marquee://play?title=…&key=… from the TV home screen: resume that title (or episode) directly. */
    fun openFromLauncher(uri: android.net.Uri) {
        val titleId = uri.getQueryParameter("title") ?: return
        val key = uri.getQueryParameter("key")
        val t = library.value.find(titleId) ?: return
        _backStack.value = listOf(Screen.Home(), Screen.Details(t.id))
        val ep = (t as? Show)?.episodes?.firstOrNull { it.file.key == key }
        val version = (t as? Movie)?.allFiles?.firstOrNull { it.key == key }
        play(t, episode = ep, version = version)
    }

    /** Called by the built-in player when it can't decode the file (e.g. TrueHD/DTS-HD audio on many TVs). */
    fun builtInCannotPlay(request: PlayRequest, reason: String) {
        if (_backStack.value.lastOrNull() is Screen.Player) back()
        val s = settings.value
        val ext = s.externalOption().takeIf {
            it.choice != PlayerChoice.BUILT_IN && it.choice != PlayerChoice.ASK && ExternalPlayers.isAvailable(getApplication<Application>(), it.choice)
        }
        if (s.fallback == FallbackMode.AUTO && ext != null) {
            _message.value = "$reason — opening in ${ext.label}"
            launchExternal(request, ext)
        } else {
            _prompt.value = PlayerPrompt(request, reason, includeBuiltIn = false)
        }
    }

    fun playerOptions(includeBuiltIn: Boolean, includeAsk: Boolean): List<PlayerOption> =
        ExternalPlayers.options(getApplication<Application>(), includeBuiltIn, includeAsk)

    private fun launchExternal(request: PlayRequest, option: PlayerOption) {
        val file = fileFor(request) ?: return
        val app = getApplication<Application>()
        if (!ExternalPlayers.isAvailable(app, option.choice)) {
            _message.value = "${option.label} isn't installed"
            return
        }
        StreamService.start(app)
        val server = c.streamServer
        val video = server.urlFor(file.host, file.share, file.path)
        val subs = file.subtitles.map { server.urlFor(file.host, file.share, it) }
        val title = titleText(request, file)
        val launch = ExternalPlayers.intent(app, option.choice, video, title, request.startMs, HttpRange.mimeType(file.path), subs, option.pkg)
        if (launch == null) {
            _message.value = "Couldn't start ${option.label}"
            return
        }
        pendingExternal = PendingExternal(file.key, option.choice, request.startMs)
        _launches.trySend(launch.intent)
    }

    /** MainActivity reports the external player's result here. */
    fun onExternalResult(data: Intent?) {
        val pending = pendingExternal ?: return
        pendingExternal = null
        val r: ExternalResult = ExternalPlayers.parseResult(pending.player, data)
        val finished = r.completed || (r.positionMs != null && r.durationMs != null && Rows.isWatched(r.positionMs, r.durationMs))
        if (finished) c.trakt.pushWatched(listOf(pending.fileKey), true)
        when {
            r.completed -> c.userState.recordProgress(pending.fileKey, 0, r.durationMs ?: 0, forceWatched = true)
            r.positionMs != null && r.durationMs != null -> c.userState.recordProgress(pending.fileKey, r.positionMs, r.durationMs)
            r.positionMs != null -> {
                val dur = userState.value.progress[pending.fileKey]?.durationMs ?: 0
                if (dur > 0) c.userState.recordProgress(pending.fileKey, r.positionMs, dur)
            }
        }
        // VLC/MX/Just return when the user leaves them; a chooser-picked app may still be streaming.
        if (pending.player != PlayerChoice.OTHER) StreamService.stop(getApplication<Application>())
    }

    fun onExternalLaunchFailed() {
        pendingExternal = null
        _message.value = "That player couldn't be opened"
        StreamService.stop(getApplication<Application>())
    }

    fun fileFor(request: PlayRequest): VideoFile? = when (val t = library.value.find(request.titleId)) {
        is Movie -> t.fileFor(request.episodeKey)
        is Show -> t.episodes.firstOrNull { it.file.key == request.episodeKey }?.file ?: t.episodes.firstOrNull()?.file
        null -> null
    }

    private fun titleText(request: PlayRequest, file: VideoFile): String = when (val t = library.value.find(request.titleId)) {
        is Show -> t.episodes.firstOrNull { it.file.key == file.key }?.let { "${t.displayTitle} ${it.code}" + (it.name?.let { n -> " · $n" } ?: "") } ?: t.displayTitle
        is Movie -> t.displayTitle
        null -> file.fileName
    }

    // --- settings

    fun updateSettings(transform: (AppSettings) -> AppSettings) = c.settings.update(transform)

    fun nasConnections(): List<NasConnection> = c.settings.nasConnections()

    /** Test real media-folder access on a fresh session, not merely mDNS discovery. */
    private suspend fun checkNas(login: NasConnection, credentials: SmbCredentials, folders: List<Source>): String =
        withContext(Dispatchers.IO) {
            SmbBrowser(login.host, credentials).use { browser ->
                browser.testAuthentication()
                if (folders.isEmpty()) {
                    val shares = try {
                        browser.listShares()
                    } catch (e: kotlinx.coroutines.CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        null
                    }
                    if (shares == null) "Connected, but share listing is not permitted. Enter a known share name when adding a media folder."
                    else "Connected. ${shares.size} visible shares. Add a media folder to verify access."
                } else {
                    folders.distinctBy { it.share.lowercase() to it.path.lowercase() }.forEach { folder ->
                        try {
                            browser.listFolders(folder.share, folder.path)
                        } catch (e: Exception) {
                            throw IllegalStateException("Connected, but can't open ${folder.share}/${folder.path}. Check share names and folder permissions. ${e.message.orEmpty()}", e)
                        }
                    }
                    "Connected. All ${folders.size} linked media folders are accessible."
                }
            }
        }

    suspend fun manageNas(old: NasConnection?, next: NasConnection, typedPassword: String, save: Boolean): String {
        val snapshot = settings.value
        NasConnections.validate(snapshot, old, next, nasConnections())
        val affected = NasConnections.affected(snapshot, old, next)
        val credentials = browserCredentials(next.host, next.username, typedPassword, next.domain)
        val result = checkNas(next, credentials, affected)
        if (save) {
            // Refuse to apply an outdated test if sources changed while the network request ran.
            check(settings.value.sources == snapshot.sources && settings.value.nasConnections == snapshot.nasConnections) {
                "Connections changed during the test. Please reopen the manager and try again."
            }
            if (next.username.isNotBlank()) c.settings.setPassword(next.host, next.username, credentials.password)
            c.settings.update { NasConnections.save(it, old, next) }
            c.watcher.refresh(next.host)
            // Finish reconnect/rescan even if the manager is dismissed after settings are saved.
            viewModelScope.launch(Dispatchers.IO) {
                if (old != null && !old.host.equals(next.host, true)) c.smb.invalidate(old.host)
                c.smb.invalidate(next.host)
                rescan(waitForCurrent = true)
            }
        }
        return result
    }

    suspend fun reconnectNas(login: NasConnection): String {
        c.watcher.refresh(login.host)
        withContext(Dispatchers.IO) { c.smb.invalidate(login.host) }
        return try {
            val result = checkNas(login, browserCredentials(login.host, login.username, "", login.domain),
                NasConnections.folders(settings.value, login.host))
            rescan(waitForCurrent = true)
            result
        } finally { recheckNas() }
    }

    suspend fun removeNas(login: NasConnection) {
        c.settings.removeNasConnection(login.host)
        withContext(Dispatchers.IO) { c.smb.invalidate(login.host) }
    }

    fun saveSource(source: Source, password: String?) {
        if (password != null && source.username.isNotBlank()) c.settings.setPassword(source.host, source.username, password)
        // Same NAS, renamed share: carry watch progress over. Only when no other folder still uses the old name.
        val before = settings.value.sources.firstOrNull { it.id == source.id }
        if (before != null && before.type == SourceType.SMB && before.host.equals(source.host, true) && !before.share.equals(source.share, true) &&
            settings.value.sources.none { it.id != source.id && it.share.equals(before.share, true) }) {
            c.userState.migrateShare(before.share, source.share)
            c.offline.migrateShare(before.share, source.share)
        }
        c.settings.update { original ->
            val s = NasConnections.withRegistered(original)
            val others = s.sources.filterNot { it.id == source.id }
            val idx = s.sources.indexOfFirst { it.id == source.id }
            val updated = s.copy(sources = if (idx < 0) others + source else others.toMutableList().apply { add(idx, source) })
            if (source.type == SourceType.SMB) {
                val login = NasConnection(source.host, source.username, source.domain)
                NasConnections.save(updated, login, login)
            } else updated
        }
        if (source.type == SourceType.SMB) c.watcher.refresh(source.host)
        viewModelScope.launch(Dispatchers.IO) {
            if (before?.type == SourceType.SMB && (!before.host.equals(source.host, true) || source.type != SourceType.SMB)) c.smb.invalidate(before.host)
            if (source.type == SourceType.SMB) c.smb.invalidate(source.host)
            rescan(waitForCurrent = true)
        }
    }

    // --- a NAS share that was renamed

    /** A folder whose share has gone, and the shares the NAS does have (to offer as the new name). */
    data class ShareFix(val source: Source, val choices: List<String>)
    private val _shareFix = MutableStateFlow<ShareFix?>(null)
    val shareFix: StateFlow<ShareFix?> = _shareFix.asStateFlow()
    private val dismissedShareFixes = mutableSetOf<String>()

    private fun watchMissingShares() = viewModelScope.launch {
        c.library.missingShares.collect { list ->
            val src = list.firstOrNull { "${it.host}/${it.share}".lowercase() !in dismissedShareFixes }
            if (src == null) { _shareFix.value = null; return@collect }
            val choices = withContext(Dispatchers.IO) {
                runCatching {
                    com.ronimus.marquee.smb.SmbBrowser(src.host, c.settings.credentialsFor(src.host)).use { it.listShares() }
                }.getOrDefault(emptyList())
            }.filterNot { it.equals(src.share, true) }
            _shareFix.value = ShareFix(src, choices)
        }
    }

    // Started here, after the fields it uses: Kotlin runs init blocks and field initializers in file
    // order, and the collector runs at once (Main.immediate), so starting it in the first init block
    // read _shareFix before it existed and crashed the app on launch (build 79).
    init { watchMissingShares() }

    /** Points every folder on the old share at [newShare], keeps progress, and rescans. */
    fun fixShare(fix: ShareFix, newShare: String) {
        val old = fix.source.share
        val host = fix.source.host
        c.userState.migrateShare(old, newShare)
        c.offline.migrateShare(old, newShare)
        c.settings.update { s ->
            s.copy(sources = s.sources.map {
                if (it.type == SourceType.SMB && it.host.equals(host, true) && it.share.equals(old, true)) it.copy(share = newShare) else it
            })
        }
        _shareFix.value = null
        viewModelScope.launch(Dispatchers.IO) {
            c.smb.invalidate(host)
            rescan(waitForCurrent = true)
        }
        showMessage("Switched to \"$newShare\": rescanning")
    }

    fun dismissShareFix() {
        _shareFix.value?.let { dismissedShareFixes += "${it.source.host}/${it.source.share}".lowercase() }
        _shareFix.value = null
    }

    fun deleteSource(id: String) {
        c.settings.update { s -> NasConnections.withRegistered(s).copy(sources = s.sources.filterNot { it.id == id }) }
        rescan(waitForCurrent = true)
    }

    // --- device folder picker (Storage Access Framework)

    private val _folderPicks = Channel<Unit>(Channel.CONFLATED)
    val folderPickRequests = _folderPicks.receiveAsFlow()
    /** (tree URI, folder name) of the last pick, for the Add-folder dialog. */
    val pickedFolder = MutableStateFlow<Pair<String, String>?>(null)

    fun requestFolderPick() {
        pickedFolder.value = null
        _folderPicks.trySend(Unit)
    }

    fun onFolderPicked(uri: android.net.Uri?) {
        if (uri == null) return
        val app = getApplication<Application>()
        runCatching { app.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
        val name = runCatching { android.provider.DocumentsContract.getTreeDocumentId(uri) }.getOrDefault("")
            .substringAfterLast(':').substringAfterLast('/').ifBlank { "Device folder" }
        pickedFolder.value = uri.toString() to name
    }

    fun hasPassword(host: String, user: String) = c.settings.hasPassword(host, user)

    fun lastSmbSource(): Source? = settings.value.sources.lastOrNull { it.type == SourceType.SMB && it.host.isNotBlank() }

    /** Login already used for this host by another folder, if any. */
    fun savedLoginFor(host: String): NasConnection? =
        NasConnections.configured(settings.value).firstOrNull { NasConnections.key(it.host) == NasConnections.key(host) }

    /** Credentials for the folder picker: what's typed, else the saved password for that host/user. */
    fun browserCredentials(host: String, user: String, typedPassword: String, domain: String): SmbCredentials =
        if (user.isBlank()) SmbCredentials.GUEST
        else SmbCredentials(user, typedPassword.ifEmpty { c.settings.password(host, user).orEmpty() }, domain)
}
