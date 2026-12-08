package com.ronimus.marquee.data

import com.ronimus.marquee.model.Movie
import com.ronimus.marquee.model.Show
import com.ronimus.marquee.model.Title
import com.ronimus.marquee.model.UserState

/**
 * "Because you watched …" rows: TMDB's recommendations for what was watched lately, limited to
 * titles already in the library and not yet watched.
 */
object Recommendations {
    const val PREFIX = "Because you watched "

    /** Recently watched (or well under way) titles with a TMDB id, most recent first. */
    fun seeds(pool: List<Title>, state: UserState, max: Int = 3): List<Title> =
        pool.filter { (it.meta?.tmdbId ?: 0) > 0 }
            .mapNotNull { t ->
                val p = files(t).mapNotNull { state.progress[it] }
                    .filter { it.watched || it.fraction >= 0.3f }
                    .maxByOrNull { it.updatedMs } ?: return@mapNotNull null
                t to p.updatedMs
            }
            .sortedByDescending { it.second }
            .take(max)
            .map { it.first }

    /** Cache key for a seed's recommendations. */
    fun key(t: Title): String = (if (t is Show) "tv:" else "movie:") + (t.meta?.tmdbId ?: 0)

    /**
     * One row per seed with at least [min] owned, unwatched matches, in TMDB's order. A title only
     * appears in the first row that has it, so rows don't repeat each other.
     */
    fun rows(seeds: List<Title>, recs: Map<String, List<Int>>, pool: List<Title>, state: UserState, min: Int = 3): List<Row> {
        val movies = pool.filterIsInstance<Movie>().filter { (it.meta?.tmdbId ?: 0) > 0 }.associateBy { it.meta!!.tmdbId }
        val shows = pool.filterIsInstance<Show>().filter { (it.meta?.tmdbId ?: 0) > 0 }.associateBy { it.meta!!.tmdbId }
        // Titles that are themselves seeds were just watched or are under way: Continue Watching covers them.
        val used = seeds.map { it.id }.toMutableSet()
        return seeds.mapNotNull { seed ->
            val ids = recs[key(seed)] ?: return@mapNotNull null
            val owned = if (seed is Show) shows else movies
            val items = ids.mapNotNull { owned[it] }
                .filter { it.id !in used && !CustomRow.watched(it, state) }
                .take(20)
            if (items.size < min) return@mapNotNull null
            used += items.map { it.id }
            Row(PREFIX + seed.displayTitle, items)
        }
    }

    private fun files(t: Title): List<String> = when (t) {
        is Movie -> t.allFiles.map { it.key }
        is Show -> t.episodes.map { it.file.key }
    }
}
