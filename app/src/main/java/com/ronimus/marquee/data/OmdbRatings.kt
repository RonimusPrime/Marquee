package com.ronimus.marquee.data

import com.ronimus.marquee.model.Show
import com.ronimus.marquee.model.Title
import kotlinx.serialization.Serializable

/** Scores for a title from the device's cache, or null when there are none yet. */
typealias ScoreLookup = (Title) -> OmdbRatings?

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

    /** IMDb out of 10, e.g. 6.6. */
    val imdbScore: Double? get() = imdb?.toDoubleOrNull()
    /** Rotten Tomatoes Tomatometer, 0–100. */
    val rtPercent: Int? get() = rottenTomatoes?.removeSuffix("%")?.trim()?.toIntOrNull()
    /** Metascore, 0–100. */
    val metascore: Int? get() = metacritic?.trim()?.toIntOrNull()

    fun isFresh(now: Long): Boolean = now - fetchedMs < MAX_AGE_MS

    companion object {
        const val MAX_AGE_MS = 30L * 24 * 3_600_000

        /** The cache key for a title: its TMDB id, as "movie:603" or "tv:1399". Null when it isn't matched. */
        fun keyFor(t: Title): String? = t.meta?.tmdbId?.takeIf { it > 0 }?.let { (if (t is Show) "tv:" else "movie:") + it }

        /** A remembered "OMDb has nothing for this title", so it isn't asked again for 30 days. */
        fun none(now: Long) = OmdbRatings(fetchedMs = now)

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
