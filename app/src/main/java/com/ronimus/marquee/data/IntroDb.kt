package com.ronimus.marquee.data

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException

/**
 * Community skip times from IntroDB (introdb.app): intro, recap and end credits per episode or film,
 * looked up by IMDb id. Reads need no key or account; only "Live" (community-accepted) times are served.
 */
class IntroDb(private val http: OkHttpClient) {
    @Serializable
    data class Range(val startMs: Long, val endMs: Long)

    /** What's known for one episode or film; nulls mean nobody has timed it. */
    @Serializable
    data class Segments(val intro: Range? = null, val recap: Range? = null, val outro: Range? = null) {
        val isEmpty get() = intro == null && recap == null && outro == null
    }

    fun episode(imdbId: String, season: Int, episode: Int): Segments =
        get("imdb_id" to imdbId, "season" to season.toString(), "episode" to episode.toString())

    fun movie(imdbId: String): Segments = get("imdb_id" to imdbId, "is_movie" to "true")

    private fun get(vararg params: Pair<String, String>): Segments {
        val url = "https://api.introdb.app/segments".toHttpUrl().newBuilder().apply { params.forEach { (k, v) -> addQueryParameter(k, v) } }.build()
        http.newCall(Request.Builder().url(url).header("Accept", "application/json").build()).execute().use { resp ->
            if (resp.code == 404) return Segments() // not in the database
            if (!resp.isSuccessful) throw IOException("IntroDB ${resp.code}")
            return parse(resp.body!!.string())
        }
    }

    companion object {
        private val json = Json { ignoreUnknownKeys = true; explicitNulls = false; coerceInputValues = true }

        @Serializable private data class Seg(
            @SerialName("start_ms") val startMs: Long? = null, @SerialName("end_ms") val endMs: Long? = null,
            @SerialName("start_sec") val startSec: Double? = null, @SerialName("end_sec") val endSec: Double? = null,
        ) {
            fun range(): Range? {
                val s = startMs ?: startSec?.let { (it * 1000).toLong() } ?: 0L // a missing start means "from the beginning"
                val e = endMs ?: endSec?.let { (it * 1000).toLong() } ?: return null
                return if (e > s) Range(s, e) else null
            }
        }
        @Serializable private data class Body(val intro: Seg? = null, val recap: Seg? = null, val outro: Seg? = null)

        /** Parses a /segments response; unusable segments (no end, end before start) are dropped. */
        fun parse(body: String): Segments {
            val b = json.decodeFromString(Body.serializer(), body)
            return Segments(b.intro?.range(), b.recap?.range(), b.outro?.range())
        }
    }
}
