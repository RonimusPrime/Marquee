package com.ronimus.marquee.data

import com.ronimus.marquee.model.Movie
import com.ronimus.marquee.model.Show
import com.ronimus.marquee.model.Title
import com.ronimus.marquee.model.UserState
import kotlinx.serialization.Serializable

/**
 * A Home row the user defines by rules. It's rebuilt from the library every time, so new titles
 * that fit appear on their own. Every rule left empty matches everything.
 */
@Serializable
data class CustomRow(
    val id: String,
    val name: String,
    /** "all", "movies" or "shows". */
    val kind: String = "all",
    /** Any of these TMDB genres (empty = any genre). */
    val genres: List<String> = emptyList(),
    /** Any of these decades, as 1980, 1990… (empty = any year). */
    val decades: List<Int> = emptyList(),
    /** TMDB rating out of 10 (0 = any). */
    val minRating: Double = 0.0,
    /** IMDb score out of 10 (0 = any). Titles without a score yet don't match. */
    val minImdb: Double = 0.0,
    /** Rotten Tomatoes percent (0 = any). Titles without a score yet don't match. */
    val minRotten: Int = 0,
    /** Films only: longest runtime in minutes (0 = any). */
    val maxRuntime: Int = 0,
    val uhdOnly: Boolean = false,
    val unwatchedOnly: Boolean = false,
    /** "rating", "imdb", "rotten", "added", "title", "year" or "random". */
    val sort: String = "rating",
) {
    fun matches(t: Title, state: UserState, isUhd: (Movie) -> Boolean, scores: ScoreLookup = { null }): Boolean {
        when (kind) {
            "movies" -> if (t !is Movie) return false
            "shows" -> if (t !is Show) return false
        }
        val meta = t.meta
        if (genres.isNotEmpty() && meta?.genres.orEmpty().none { it in genres }) return false
        if (decades.isNotEmpty() && (t.displayYear ?: return false) / 10 * 10 !in decades) return false
        if (minRating > 0 && (meta?.rating ?: 0.0) < minRating) return false
        if (minImdb > 0 && (scores(t)?.imdbScore ?: return false) < minImdb) return false
        if (minRotten > 0 && (scores(t)?.rtPercent ?: return false) < minRotten) return false
        if (maxRuntime > 0 && t is Movie && (meta?.runtimeMin ?: return false) > maxRuntime) return false
        if (uhdOnly && (t !is Movie || !isUhd(t))) return false
        if (unwatchedOnly && watched(t, state)) return false
        return true
    }

    fun apply(pool: List<Title>, state: UserState, isUhd: (Movie) -> Boolean, limit: Int = 40, scores: ScoreLookup = { null }): List<Title> {
        val hits = pool.filter { matches(it, state, isUhd, scores) }
        val sorted = when (sort) {
            "added" -> hits.sortedByDescending { it.addedMs }
            "title" -> hits.sortedBy { Rows.sortKey(it.displayTitle) }
            "year" -> hits.sortedByDescending { it.displayYear ?: 0 }
            "imdb" -> hits.sortedWith(Rows.byScore(SortOrder.IMDB, scores))
            "rotten" -> hits.sortedWith(Rows.byScore(SortOrder.ROTTEN, scores))
            // Stable for the day so the row doesn't reshuffle every time Home redraws.
            "random" -> hits.shuffled(java.util.Random(id.hashCode().toLong() + System.currentTimeMillis() / 86_400_000L))
            else -> hits.sortedWith(compareByDescending<Title> { it.meta?.rating ?: 0.0 }.thenBy { Rows.sortKey(it.displayTitle) })
        }
        return sorted.take(limit)
    }

    companion object {
        val KINDS = listOf("all" to "Films and shows", "movies" to "Films", "shows" to "Shows")
        val SORTS = listOf("rating" to "Best rated (TMDB)", "imdb" to "IMDb score", "rotten" to "Rotten Tomatoes", "added" to "Newest added", "year" to "Newest release", "title" to "A–Z", "random" to "Shuffle daily")
        val RATINGS = listOf(0.0, 6.0, 7.0, 8.0)
        val IMDB_MINS = listOf(0.0, 6.5, 7.0, 7.5, 8.0)
        val ROTTEN_MINS = listOf(0, 60, 75, 90)
        /** Sorts that need OMDb scores, hidden without a key. */
        val SCORE_SORTS = setOf("imdb", "rotten")
        val RUNTIMES = listOf(0, 90, 100, 120, 150)

        /** A film is watched when any copy is; a show when every episode is. */
        fun watched(t: Title, state: UserState): Boolean = when (t) {
            is Movie -> t.allFiles.any { state.progress[it.key]?.watched == true }
            is Show -> t.episodes.isNotEmpty() && t.episodes.all { state.progress[it.file.key]?.watched == true }
        }

        /** A name no built-in or other custom row uses, so rows never share a name. */
        fun uniqueName(wanted: String, taken: Collection<String>): String {
            val base = wanted.trim().ifEmpty { "My row" }.take(40)
            if (base !in taken) return base
            var n = 2
            while ("$base $n" in taken) n++
            return "$base $n"
        }
    }
}
