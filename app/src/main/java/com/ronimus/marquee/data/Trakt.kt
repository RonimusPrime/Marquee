package com.ronimus.marquee.data

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException

/** What Trakt needs to identify a video: a movie by TMDB id, or an episode by show TMDB id + numbers. */
sealed interface TraktItem {
    data class MovieItem(val tmdbId: Int) : TraktItem
    data class EpisodeItem(val showTmdbId: Int, val season: Int, val episode: Int) : TraktItem
}

@Serializable
data class TraktTokens(val access: String, val refresh: String, val expiresAtMs: Long)

data class DeviceCode(val deviceCode: String, val userCode: String, val verificationUrl: String, val expiresInSec: Int, val intervalSec: Int)

class TraktAuthPending : Exception("waiting for approval")

/** Watched state pulled from Trakt, by TMDB ids. */
data class TraktWatched(val movies: Set<Int>, val episodes: Set<Triple<Int, Int, Int>>)

/**
 * Trakt API v2 (https://trakt.docs.apiary.io). Device-code sign-in suits a TV: the user approves on
 * trakt.tv/activate from a phone. Calls refresh the access token once on 401.
 */
class Trakt(
    private val http: OkHttpClient,
    private val clientId: String,
    private val clientSecret: String,
    private val loadTokens: () -> TraktTokens?,
    private val saveTokens: (TraktTokens?) -> Unit,
) {
    private val json = Json { ignoreUnknownKeys = true }

    @Serializable private data class CodeResponse(
        @SerialName("device_code") val deviceCode: String, @SerialName("user_code") val userCode: String,
        @SerialName("verification_url") val verificationUrl: String, @SerialName("expires_in") val expiresIn: Int,
        val interval: Int = 5,
    )
    @Serializable private data class TokenResponse(
        @SerialName("access_token") val access: String, @SerialName("refresh_token") val refresh: String,
        @SerialName("expires_in") val expiresIn: Long = 7_776_000, @SerialName("created_at") val createdAt: Long = 0,
    )
    @Serializable private data class Ids(val tmdb: Int? = null)
    @Serializable private data class Media(val ids: Ids = Ids())
    @Serializable private data class WatchedMovie(val movie: Media)
    @Serializable private data class WEp(val number: Int)
    @Serializable private data class WSeason(val number: Int, val episodes: List<WEp> = emptyList())
    @Serializable private data class WatchedShow(val show: Media, val seasons: List<WSeason> = emptyList())
    @Serializable private data class ListMovie(val movie: Media? = null)
    @Serializable private data class ListShow(val show: Media? = null)
    @Serializable private data class UserSettings(val user: User)
    @Serializable private data class User(val username: String = "")

    // --- sign-in

    fun requestDeviceCode(): DeviceCode {
        val r = json.decodeFromString(CodeResponse.serializer(), post("/oauth/device/code", buildJsonObject { put("client_id", clientId) }, auth = false))
        return DeviceCode(r.deviceCode, r.userCode, r.verificationUrl, r.expiresIn, r.interval)
    }

    /** One poll. Throws [TraktAuthPending] until the user approves. */
    fun pollDeviceToken(code: DeviceCode) {
        // Apps without a secret (Trakt's PKCE apps) leave it out rather than sending an empty one.
        val body = buildJsonObject { put("code", code.deviceCode); put("client_id", clientId); if (clientSecret.isNotBlank()) put("client_secret", clientSecret) }
        val req = request("/oauth/device/token", auth = false).post(body.toString().toRequestBody(JSON)).build()
        http.newCall(req).execute().use { resp ->
            when (resp.code) {
                200 -> saveTokenResponse(resp.body!!.string())
                400, 429 -> throw TraktAuthPending()
                404 -> throw IOException("Invalid code")
                409 -> throw IOException("Code already used")
                410 -> throw IOException("Code expired — try again")
                418 -> throw IOException("Sign-in was denied on trakt.tv")
                else -> throw IOException("Trakt error ${resp.code}")
            }
        }
    }

    fun username(): String = json.decodeFromString(UserSettings.serializer(), get("/users/settings")).user.username

    fun signOut() = saveTokens(null)

    // --- scrobbling

    fun scrobble(action: String, item: TraktItem, progress: Float) {
        require(action == "start" || action == "pause" || action == "stop")
        val body = buildJsonObject {
            itemJson(item)
            put("progress", progress.coerceIn(0f, 100f).toDouble())
        }
        post("/scrobble/$action", body)
    }

    // --- history / watchlist

    fun addToHistory(items: List<TraktItem>) = post("/sync/history", historyBody(items)).let { }
    fun removeFromHistory(items: List<TraktItem>) = post("/sync/history/remove", historyBody(items)).let { }

    fun watched(): TraktWatched {
        val movies = json.decodeFromString<List<WatchedMovie>>(get("/sync/watched/movies")).mapNotNull { it.movie.ids.tmdb }.toSet()
        val episodes = json.decodeFromString<List<WatchedShow>>(get("/sync/watched/shows")).flatMap { s ->
            val id = s.show.ids.tmdb ?: return@flatMap emptyList()
            s.seasons.flatMap { season -> season.episodes.map { Triple(id, season.number, it.number) } }
        }.toSet()
        return TraktWatched(movies, episodes)
    }

    /** TMDB ids on the user's Trakt watchlist: (movies, shows). */
    fun watchlist(): Pair<Set<Int>, Set<Int>> {
        val m = json.decodeFromString<List<ListMovie>>(get("/sync/watchlist/movies")).mapNotNull { it.movie?.ids?.tmdb }.toSet()
        val s = json.decodeFromString<List<ListShow>>(get("/sync/watchlist/shows")).mapNotNull { it.show?.ids?.tmdb }.toSet()
        return m to s
    }

    private fun historyBody(items: List<TraktItem>): JsonObject = buildJsonObject {
        val movies = items.filterIsInstance<TraktItem.MovieItem>()
        val eps = items.filterIsInstance<TraktItem.EpisodeItem>().groupBy { it.showTmdbId }
        putJsonArray("movies") { movies.forEach { m -> add(buildJsonObject { putJsonObject("ids") { put("tmdb", m.tmdbId) } }) } }
        putJsonArray("shows") {
            eps.forEach { (showId, list) ->
                add(buildJsonObject {
                    putJsonObject("ids") { put("tmdb", showId) }
                    putJsonArray("seasons") {
                        list.groupBy { it.season }.forEach { (season, inSeason) ->
                            add(buildJsonObject {
                                put("number", season)
                                put("episodes", buildJsonArray { inSeason.forEach { add(buildJsonObject { put("number", it.episode) }) } })
                            })
                        }
                    }
                })
            }
        }
    }

    private fun kotlinx.serialization.json.JsonObjectBuilder.itemJson(item: TraktItem) {
        when (item) {
            is TraktItem.MovieItem -> putJsonObject("movie") { putJsonObject("ids") { put("tmdb", item.tmdbId) } }
            is TraktItem.EpisodeItem -> {
                putJsonObject("show") { putJsonObject("ids") { put("tmdb", item.showTmdbId) } }
                putJsonObject("episode") { put("season", item.season); put("number", item.episode) }
            }
        }
    }

    // --- HTTP

    private fun request(path: String, auth: Boolean): Request.Builder {
        val b = Request.Builder().url("$BASE$path")
            .header("Content-Type", "application/json")
            .header("trakt-api-version", "2")
            .header("trakt-api-key", clientId)
            .header("User-Agent", "Marquee/0.2")
        if (auth) {
            val t = loadTokens() ?: throw IOException("Not signed in to Trakt")
            b.header("Authorization", "Bearer ${t.access}")
        }
        return b
    }

    private fun get(path: String): String = send { request(path, auth = true).get().build() }

    private fun post(path: String, body: JsonObject, auth: Boolean = true): String =
        send { request(path, auth).post(body.toString().toRequestBody(JSON)).build() }

    private fun send(build: () -> Request): String {
        refreshIfExpiring()
        repeat(2) { attempt ->
            http.newCall(build()).execute().use { resp ->
                val text = resp.body?.string().orEmpty()
                if (resp.code == 401 && attempt == 0 && loadTokens() != null) { refresh(); return@repeat }
                if (resp.code == 409) return text // scrobble "already scrobbled": harmless
                if (!resp.isSuccessful) throw IOException("Trakt error ${resp.code}")
                return text
            }
        }
        throw IOException("Trakt sign-in expired — sign in again in Settings")
    }

    private fun refreshIfExpiring() {
        val t = loadTokens() ?: return
        if (t.expiresAtMs - System.currentTimeMillis() < 24 * 3_600_000L) runCatching { refresh() }
    }

    private fun refresh() {
        val t = loadTokens() ?: return
        val body = buildJsonObject {
            put("refresh_token", t.refresh); put("client_id", clientId); if (clientSecret.isNotBlank()) put("client_secret", clientSecret)
            put("redirect_uri", "urn:ietf:wg:oauth:2.0:oob"); put("grant_type", "refresh_token")
        }
        val req = request("/oauth/token", auth = false).post(body.toString().toRequestBody(JSON)).build()
        http.newCall(req).execute().use { resp ->
            if (resp.code == 401 || resp.code == 400) { saveTokens(null); throw IOException("Trakt sign-in expired — sign in again in Settings") }
            if (!resp.isSuccessful) throw IOException("Trakt token refresh failed (${resp.code})")
            saveTokenResponse(resp.body!!.string())
        }
    }

    private fun saveTokenResponse(text: String) {
        val r = json.decodeFromString(TokenResponse.serializer(), text)
        val created = if (r.createdAt > 0) r.createdAt * 1000 else System.currentTimeMillis()
        saveTokens(TraktTokens(r.access, r.refresh, created + r.expiresIn * 1000))
    }

    companion object {
        private const val BASE = "https://api.trakt.tv"
        private val JSON = "application/json".toMediaType()
    }
}

