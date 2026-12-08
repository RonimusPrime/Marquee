package com.ronimus.marquee.data

import com.ronimus.marquee.model.Library
import com.ronimus.marquee.model.Movie
import com.ronimus.marquee.model.Show
import com.ronimus.marquee.model.Title
import com.ronimus.marquee.model.UserState

/**
 * Viewing statistics for a profile: from the watch history (one entry per viewing, since build 87),
 * plus earlier plays known only from progress (counted once, at their last play).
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
        // Finishes: the watch history, plus plays from before it existed (a file marked watched with no history entry).
        data class Finish(val key: String, val atMs: Long, val ms: Long)
        val logged = state.history.values.filter { !it.deleted }
        val loggedKeys = logged.map { it.fileKey }.toSet()
        val finishes = logged.filter { it.finishedMs in fromMs until toMs }.map { Finish(it.fileKey, it.finishedMs, it.durationMs) } +
            state.progress.filter { (k, p) -> p.watched && p.updatedMs in fromMs until toMs && k !in loggedKeys }
                .map { (k, p) -> Finish(k, p.updatedMs, maxOf(p.durationMs, p.positionMs)) }
        // Files under way (not finished) count the part watched.
        val partial = state.progress.filter { (_, p) -> !p.watched && p.updatedMs in fromMs until toMs && p.positionMs > 60_000 }

        val movieOf = HashMap<String, Movie>().apply { library.movies.forEach { m -> m.allFiles.forEach { put(it.key, m) } } }
        val showOf = HashMap<String, Show>().apply { library.shows.forEach { s -> s.episodes.forEach { put(it.file.key, s) } } }
        fun titleOf(key: String): Title? = movieOf[key] ?: showOf[key]

        val filmFinishes = finishes.filter { it.key in movieOf }
        val episodeFinishes = finishes.filter { it.key in showOf }
        val filmsSeen = filmFinishes.mapNotNull { movieOf[it.key] }.distinct()

        val msByTitle = HashMap<Title, Long>()
        finishes.forEach { f -> titleOf(f.key)?.let { msByTitle[it] = (msByTitle[it] ?: 0) + f.ms } }
        partial.forEach { (k, p) -> titleOf(k)?.let { msByTitle[it] = (msByTitle[it] ?: 0) + p.positionMs } }
        val hours = msByTitle.values.sum() / 3_600_000.0

        val genres = HashMap<String, Double>()
        msByTitle.forEach { (t, ms) -> t.meta?.genres.orEmpty().forEach { g -> genres[g] = (genres[g] ?: 0.0) + ms / 3_600_000.0 } }

        val actors = HashMap<String, Int>()
        filmsSeen.forEach { m -> m.meta?.people.orEmpty().take(6).forEach { p -> actors[p.name] = (actors[p.name] ?: 0) + 1 } }

        val decades = filmsSeen.mapNotNull { it.displayYear }.groupingBy { it / 10 * 10 }.eachCount()
        val months = finishes.filter { titleOf(it.key) != null }.groupingBy { monthOf(it.atMs) }.eachCount()
        val episodesByShow = episodeFinishes.mapNotNull { showOf[it.key] }.groupingBy { it }.eachCount()

        return Stats(
            films = filmFinishes.size,
            episodes = episodeFinishes.size,
            hours = hours,
            topGenres = genres.entries.sortedByDescending { it.value }.take(5).map { it.key to it.value },
            topActors = actors.entries.filter { it.value >= 2 }.sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key }).take(5).map { it.key to it.value },
            topDecades = decades.entries.sortedByDescending { it.value }.take(3).map { it.key to it.value },
            topShow = episodesByShow.maxByOrNull { it.value }?.let { it.key.displayTitle to it.value },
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
