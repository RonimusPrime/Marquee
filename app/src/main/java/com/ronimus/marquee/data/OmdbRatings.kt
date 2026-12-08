package com.ronimus.marquee.data

import kotlinx.serialization.Serializable

/** IMDb, Rotten Tomatoes and Metacritic scores for one title, as OMDb gives them. */
@Serializable
data class OmdbRatings(
    val imdb: String? = null,
    val imdbVotes: String? = null,
    val rottenTomatoes: String? = null,
    val metacritic: String? = null,
    val fetchedMs: Long = 0,
) {
    val isEmpty: Boolean get() = imdb == null && rottenTomatoes == null && metacritic == null

    companion object {
        /** OMDb writes "N/A" for missing values; those become null. */
        fun parse(imdbRating: String?, imdbVotes: String?, sources: Map<String, String>, now: Long): OmdbRatings {
            fun clean(v: String?) = v?.trim()?.takeIf { it.isNotEmpty() && it != "N/A" }
            return OmdbRatings(
                imdb = clean(imdbRating) ?: clean(sources["Internet Movie Database"])?.substringBefore('/'),
                imdbVotes = clean(imdbVotes),
                rottenTomatoes = clean(sources["Rotten Tomatoes"]),
                metacritic = clean(sources["Metacritic"])?.substringBefore('/'),
                fetchedMs = now,
            )
        }
    }
}
