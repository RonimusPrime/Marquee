package com.ronimus.marquee.data

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException


/**
 * OpenSubtitles.com REST v1 (https://api.opensubtitles.com/api/v1). Needs the user's own API key
 * (a "consumer" on opensubtitles.com); an account login raises the daily download quota.
 */
class OpenSubtitles(private val http: OkHttpClient, private val apiKey: String, private val username: String, private val password: String) {
    private val json = Json { ignoreUnknownKeys = true }
    private var token: String? = null

    @Serializable private data class FileRef(@SerialName("file_id") val fileId: Long, @SerialName("file_name") val fileName: String? = null)
    @Serializable private data class Attrs(
        val language: String? = null,
        val release: String? = null,
        @SerialName("download_count") val downloads: Int = 0,
        @SerialName("hearing_impaired") val hearingImpaired: Boolean = false,
        @SerialName("moviehash_match") val movieHashMatch: Boolean = false,
        val files: List<FileRef> = emptyList(),
    )
    @Serializable private data class Item(val attributes: Attrs)
    @Serializable private data class SearchResponse(val data: List<Item> = emptyList())
    @Serializable private data class LoginResponse(val token: String? = null)
    @Serializable private data class DownloadResponse(val link: String? = null, val remaining: Int? = null, val message: String? = null)

    /** Movies: [tmdbId]. Episodes: [parentTmdbId] + season + episode. [query] is the fallback. */
    fun search(tmdbId: Int?, parentTmdbId: Int?, season: Int?, episode: Int?, query: String?, languages: String, movieHash: String? = null): List<SubtitleResult> {
        val url = "$BASE/subtitles".toHttpUrl().newBuilder().apply {
            when {
                parentTmdbId != null && season != null && episode != null -> {
                    addQueryParameter("parent_tmdb_id", parentTmdbId.toString())
                    addQueryParameter("season_number", season.toString())
                    addQueryParameter("episode_number", episode.toString())
                }
                tmdbId != null -> addQueryParameter("tmdb_id", tmdbId.toString())
                query != null -> addQueryParameter("query", query)
            }
            addQueryParameter("languages", languages)
            if (movieHash != null) addQueryParameter("moviehash", movieHash)
        }.build()
        val body = call(Request.Builder().url(url).get())
        val matches = json.decodeFromString(SearchResponse.serializer(), body).data.mapNotNull { item ->
            val a = item.attributes
            val f = a.files.firstOrNull() ?: return@mapNotNull null
            SubtitleResult(f.fileId, a.release ?: f.fileName ?: "Subtitle", a.language ?: languages, a.downloads, a.hearingImpaired, f.fileName,
                hashMatched = movieHash != null && a.movieHashMatch)
        }.sortedWith(compareByDescending<SubtitleResult> { it.hashMatched }.thenByDescending { it.downloads })
        // Some searches may return no candidates with a hash filter even though title matches exist.
        return if (matches.isEmpty() && movieHash != null)
            search(tmdbId, parentTmdbId, season, episode, query, languages) else matches
    }

    /** Returns the subtitle file's bytes. Logs in first when a username is set (bigger quota). */
    fun download(fileId: Long): ByteArray {
        if (token == null && username.isNotBlank()) login()
        val body = call(
            Request.Builder().url("$BASE/download")
                .post("""{"file_id":$fileId}""".toRequestBody(JSON))
                .apply { token?.let { header("Authorization", "Bearer $it") } },
        )
        val r = json.decodeFromString(DownloadResponse.serializer(), body)
        r.remaining?.let { lastRemaining = it }
        val link = r.link ?: throw IOException(r.message ?: "OpenSubtitles didn't return a download link")
        http.newCall(Request.Builder().url(link).header("User-Agent", USER_AGENT).build()).execute().use { resp ->
            if (!resp.isSuccessful) throw IOException("Subtitle download failed (${resp.code})")
            return resp.body!!.bytes()
        }
    }

    @Serializable private data class UserInfo(
        @SerialName("allowed_downloads") val allowed: Int? = null,
        @SerialName("remaining_downloads") val remaining: Int? = null,
        val level: String? = null,
    )
    @Serializable private data class UserInfoResponse(val data: UserInfo? = null)

    /**
     * Connection check for Settings, step by step so it's clear which part fails:
     * 1) API key (a real search), 2) account login, 3) the day's download allowance.
     */
    fun test(languages: String): String {
        val lines = mutableListOf<String>()
        try {
            val found = search(27205, null, null, null, null, languages.ifBlank { "en" }).size
            lines += "✓ API key works (test search: $found results)"
        } catch (e: Exception) {
            return "✗ API key: ${e.message}"
        }
        when {
            username.isBlank() -> lines += "– Login skipped: no username saved"
            password.isBlank() -> lines += "✗ Login: username \"$username\" is saved but no password"
            else -> {
                token = null
                try {
                    login()
                    if (token == null) lines += "✗ Login as $username: no token returned"
                    else {
                        lines += "✓ Logged in as $username"
                        runCatching {
                            val info = json.decodeFromString(
                                UserInfoResponse.serializer(),
                                call(Request.Builder().url("$BASE/infos/user").get().header("Authorization", "Bearer $token")),
                            ).data
                            if (info?.remaining != null) lines += "✓ Downloads left today: ${info.remaining}" + (info.allowed?.let { " of $it" } ?: "") + (info.level?.let { " ($it)" } ?: "")
                        }
                    }
                } catch (e: Exception) {
                    lines += "✗ Login as $username: ${e.message}"
                }
            }
        }
        return lines.joinToString("\n")
    }

    private fun login() {
        if (password.isBlank()) throw IOException("no password saved")
        val body = call(
            Request.Builder().url("$BASE/login")
                .post(json.encodeToString(Login.serializer(), Login(username, password)).toRequestBody(JSON)),
        )
        token = json.decodeFromString(LoginResponse.serializer(), body).token
    }

    @Serializable private data class Login(val username: String, val password: String)

    private fun call(builder: Request.Builder): String {
        val req = builder.header("Api-Key", apiKey).header("User-Agent", USER_AGENT).header("Accept", "application/json").build()
        http.newCall(req).execute().use { resp ->
            val text = resp.body?.string().orEmpty()
            when (resp.code) {
                401 -> throw IOException("OpenSubtitles rejected the API key or login")
                406, 429 -> throw IOException("OpenSubtitles download limit reached for today")
            }
            if (!resp.isSuccessful) throw IOException("OpenSubtitles error ${resp.code}")
            return text
        }
    }

    companion object {
        /** Downloads left today, as OpenSubtitles last reported it (null until the first download). */
        @Volatile var lastRemaining: Int? = null

        private const val BASE = "https://api.opensubtitles.com/api/v1"
        private const val USER_AGENT = "Marquee v0.2"
        private val JSON = "application/json".toMediaType()
    }
}
