package com.ronimus.marquee.data

import com.ronimus.marquee.model.Library
import com.ronimus.marquee.model.Movie
import com.ronimus.marquee.model.Show
import com.ronimus.marquee.model.Title
import com.ronimus.marquee.model.UserState

/**
 * Viewing statistics for a profile, from its progress records. Marquee keeps when each file was
 * last played and whether it was finished, not a full diary, so a film watched twice counts once
 * and "when" is the last time it was played.
 */
object WatchStats {
    data class Stats(
        val films: Int,
        val episodes: Int,
        val hours: Double,
        val topGenres: List<Pair<String, Double>>,
        val topActors: List<Pair<String, Int>>,
        val topDecades: List<Pair<Int, Int>>,
        val topShow: Pair<String, Int>?,
        val longestFilm: Pair<String, Int>?,
        val busiestMonth: Pair<Int, Int>?,
    )

    data class LibraryTotals(val films: Int, val shows: Int, val episodes: Int, val bytes: Long, val filmsWatched: Int, val episodesWatched: Int)

    /**
     * Stats for plays last updated in [fromMs, toMs). Finished files count fully; files under way
     * count the part watched. [monthOf] gives 1–12 for a timestamp (time zone is the caller's).
     */
    fun compute(library: Library, state: UserState, fromMs: Long, toMs: Long, monthOf: (Long) -> Int): Stats {
        val inRange = state.progress.filterValues { it.updatedMs in fromMs until toMs && (it.watched || it.positionMs > 60_000) }
        fun msOf(key: String): Long = inRange[key]?.let { if (it.watched) maxOf(it.durationMs, it.positionMs) else it.positionMs } ?: 0L

        val filmsSeen = library.movies.filter { m -> m.allFiles.any { inRange[it.key]?.watched == true } }
        val showsSeen = library.shows.map { s -> s to s.episodes.count { inRange[it.file.key]?.watched == true } }.filter { it.second > 0 }
        val episodes = showsSeen.sumOf { it.second }

        val msByTitle: Map<Title, Long> = (library.movies.map { m -> m to m.allFiles.sumOf { msOf(it.key) } } +
            library.shows.map { s -> s to s.episodes.sumOf { msOf(it.file.key) } }).toMap().filterValues { it > 0 }
        val hours = msByTitle.values.sum() / 3_600_000.0

        val genres = HashMap<String, Double>()
        msByTitle.forEach { (t, ms) -> t.meta?.genres.orEmpty().forEach { g -> genres[g] = (genres[g] ?: 0.0) + ms / 3_600_000.0 } }

        val actors = HashMap<String, Int>()
        filmsSeen.forEach { m -> m.meta?.people.orEmpty().take(6).forEach { p -> actors[p.name] = (actors[p.name] ?: 0) + 1 } }

        val decades = filmsSeen.mapNotNull { it.displayYear }.groupingBy { it / 10 * 10 }.eachCount()

        val months = inRange.values.filter { it.watched }.groupingBy { monthOf(it.updatedMs) }.eachCount()

        return Stats(
            films = filmsSeen.size,
            episodes = episodes,
            hours = hours,
            topGenres = genres.entries.sortedByDescending { it.value }.take(5).map { it.key to it.value },
            topActors = actors.entries.filter { it.value >= 2 }.sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key }).take(5).map { it.key to it.value },
            topDecades = decades.entries.sortedByDescending { it.value }.take(3).map { it.key to it.value },
            topShow = showsSeen.maxByOrNull { it.second }?.let { it.first.displayTitle to it.second },
            longestFilm = filmsSeen.mapNotNull { m -> m.meta?.runtimeMin?.let { m.displayTitle to it } }.maxByOrNull { it.second },
            busiestMonth = months.maxByOrNull { it.value }?.toPair(),
        )
    }

    fun totals(library: Library, state: UserState): LibraryTotals = LibraryTotals(
        films = library.movies.size,
        shows = library.shows.size,
        episodes = library.shows.sumOf { it.episodes.size },
        bytes = library.movies.sumOf { m -> m.allFiles.sumOf { it.size } } + library.shows.sumOf { s -> s.episodes.sumOf { it.file.size } },
        filmsWatched = library.movies.count { m -> m.allFiles.any { state.progress[it.key]?.watched == true } },
        episodesWatched = library.shows.sumOf { s -> s.episodes.count { state.progress[it.file.key]?.watched == true } },
    )

}
