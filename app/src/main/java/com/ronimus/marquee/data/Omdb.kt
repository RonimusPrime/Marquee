package com.ronimus.marquee.data

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException

/** The key is wrong, not yet activated, or today's 1,000 lookups are used up: stop asking until tomorrow. */
class OmdbKeyException(message: String) : IOException(message)

/** OMDb has no entry for this IMDb id. */
class OmdbNotFoundException(message: String) : IOException(message)

/** IMDb, Rotten Tomatoes and Metacritic scores from OMDb (omdbapi.com), looked up by IMDb id. */
class Omdb(private val http: OkHttpClient, private val key: String) {
    @Serializable private data class Source(@SerialName("Source") val source: String = "", @SerialName("Value") val value: String = "")
    @Serializable private data class Reply(
        @SerialName("Response") val response: String = "False",
        @SerialName("Error") val error: String? = null,
        val imdbRating: String? = null,
        val imdbVotes: String? = null,
        @SerialName("Ratings") val ratings: List<Source> = emptyList(),
    )

    private val json = Json { ignoreUnknownKeys = true }

    fun ratings(imdbId: String): OmdbRatings {
        val url = "https://www.omdbapi.com/".toHttpUrl().newBuilder().addQueryParameter("apikey", key).addQueryParameter("i", imdbId).build()
        http.newCall(Request.Builder().url(url).build()).execute().use { resp ->
            if (resp.code == 401) throw OmdbKeyException("OMDb rejected the key (check it in Settings, or its daily limit was reached)")
            if (!resp.isSuccessful) throw IOException("OMDb ${resp.code}")
            val r = json.decodeFromString(Reply.serializer(), resp.body!!.string())
            if (r.response != "True") {
                val why = r.error ?: "OMDb has no entry for $imdbId"
                // OMDb also answers 200 with Response=False for key and limit problems.
                if (why.contains("limit", true) || why.contains("key", true)) throw OmdbKeyException(why)
                throw OmdbNotFoundException(why)
            }
            return OmdbRatings.parse(r.imdbRating, r.imdbVotes, r.ratings.associate { it.source to it.value }, System.currentTimeMillis())
        }
    }
}
