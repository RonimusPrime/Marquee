package com.ronimus.marquee.data

import com.ronimus.marquee.model.Episode
import com.ronimus.marquee.model.Library
import com.ronimus.marquee.model.Movie
import com.ronimus.marquee.model.Progress
import com.ronimus.marquee.model.Show
import com.ronimus.marquee.model.Title
import com.ronimus.marquee.model.UserState

enum class HomeTab { HOME, MOVIES, SHOWS, MY_LIST }

enum class ViewMode(val label: String) { ROWS("Rows"), GRID("Poster grid"), LIST("Detailed list") }

enum class WatchFilter(val label: String) { ALL("All"), UNWATCHED("Unwatched"), WATCHED("Watched") }

enum class SortOrder(val label: String) { ADDED("Recently added"), TITLE("A–Z"), YEAR("Year (newest)"), RATING("Rating") }

data class Row(val title: String, val items: List<Title>)

/** Movies from one TMDB collection that are in the library. */
data class MovieCollection(val id: Int, val name: String, val poster: String?, val backdrop: String?, val movies: List<Movie>)

/** What "Play" means for a title right now: the file and where to start. */
data class PlayTarget(val title: Title, val episode: Episode?, val startMs: Long) {
    val file get() = episode?.file ?: (title as Movie).file
}

object Rows {
    const val WATCHED_FRACTION = 0.92f
    private const val ROW_LIMIT = 40

    fun isWatched(positionMs: Long, durationMs: Long): Boolean =
        durationMs > 0 && (positionMs >= durationMs * WATCHED_FRACTION ||
            (positionMs > durationMs / 2 && durationMs - positionMs < 120_000))

    fun build(library: Library, state: UserState, tab: HomeTab): List<Row> {
        val pool: List<Title> = when (tab) {
            HomeTab.HOME, HomeTab.MY_LIST -> library.titles
            HomeTab.MOVIES -> library.movies
            HomeTab.SHOWS -> library.shows
        }.filterNot { state.isHidden(it.id) }
        if (tab == HomeTab.MY_LIST) {
            val fav = favorites(pool, state)
            return if (fav.isEmpty()) emptyList() else listOf(Row("My List", fav))
        }
        val rows = mutableListOf<Row>()
        continueWatching(pool, state).takeIf { it.isNotEmpty() }?.let { rows += Row("Continue Watching", it) }
        favorites(pool, state).takeIf { it.isNotEmpty() }?.let { rows += Row("My List", it) }
        rows += Row("Recently Added", pool.sortedByDescending { it.addedMs }.take(ROW_LIMIT))
        pool.filter { (it.meta?.rating ?: 0.0) > 0 }
            .sortedByDescending { it.meta!!.rating }
            .take(ROW_LIMIT)
            .takeIf { it.size >= 5 }
            ?.let { rows += Row("Top Rated", it) }
        val byGenre = pool.flatMap { t -> t.meta?.genres.orEmpty().map { it to t } }.groupBy({ it.first }, { it.second })
        byGenre.entries.filter { it.value.size >= 3 }
            .sortedByDescending { it.value.size }
            .take(12)
            .forEach { (genre, titles) -> rows += Row(genre, titles.sortedByDescending { it.addedMs }.take(ROW_LIMIT)) }
        rows += Row("A–Z", pool.sortedBy { sortKey(it.displayTitle) })
        // Lazy lists crash on duplicate keys; guard against a title appearing twice in a row or two rows sharing a name.
        return rows.map { it.copy(items = it.items.distinctBy { t -> t.id }) }
            .filter { it.items.isNotEmpty() }
            .distinctBy { it.title }
    }

    /** Titles for a tab, before genre/sort. */
    fun pool(library: Library, state: UserState, tab: HomeTab): List<Title> = when (tab) {
        HomeTab.HOME -> library.titles
        HomeTab.MOVIES -> library.movies
        HomeTab.SHOWS -> library.shows
        HomeTab.MY_LIST -> library.titles.filter { state.isFavorite(it.id) }
    }.filterNot { state.isHidden(it.id) }

    /** "More like this": library titles sharing the most genres with [t], then best rated. */
    fun similar(t: Title, library: Library, state: UserState, limit: Int = 15): List<Title> {
        val genres = t.meta?.genres.orEmpty().toSet()
        if (genres.isEmpty()) return emptyList()
        return library.titles.asSequence()
            .filter { it.id != t.id && !state.isHidden(it.id) }
            .map { it to it.meta?.genres.orEmpty().count { g -> g in genres } }
            .filter { it.second > 0 }
            .sortedWith(compareByDescending<Pair<Title, Int>> { it.second }.thenByDescending { it.first.meta?.rating ?: 0.0 })
            .take(limit).map { it.first }.toList()
    }

    /** Genres in [titles], most common first. */
    fun genres(titles: List<Title>): List<String> =
        titles.flatMap { it.meta?.genres.orEmpty() }.groupingBy { it }.eachCount().entries
            .sortedByDescending { it.value }.map { it.key }

    fun watched(t: Title, state: UserState): Boolean = when (t) {
        is Movie -> state.progress[t.file.key]?.watched == true
        is Show -> t.episodes.all { state.progress[it.file.key]?.watched == true }
    }

    fun filterSort(
        titles: List<Title>,
        genre: String?,
        sort: SortOrder,
        watch: WatchFilter = WatchFilter.ALL,
        state: UserState = UserState(),
    ): List<Title> {
        val byGenre = if (genre == null) titles else titles.filter { genre in it.meta?.genres.orEmpty() }
        val filtered = when (watch) {
            WatchFilter.ALL -> byGenre
            WatchFilter.UNWATCHED -> byGenre.filterNot { watched(it, state) }
            WatchFilter.WATCHED -> byGenre.filter { watched(it, state) }
        }
        return when (sort) {
            SortOrder.ADDED -> filtered.sortedByDescending { it.addedMs }
            SortOrder.TITLE -> filtered.sortedBy { sortKey(it.displayTitle) }
            SortOrder.YEAR -> filtered.sortedWith(compareByDescending<Title> { it.displayYear ?: 0 }.thenBy { sortKey(it.displayTitle) })
            SortOrder.RATING -> filtered.sortedWith(compareByDescending<Title> { it.meta?.rating ?: 0.0 }.thenBy { sortKey(it.displayTitle) })
        }
    }

    /** Collections with at least two films in the library, biggest first; films in release order. */
    fun collections(library: Library, state: UserState): List<MovieCollection> =
        library.movies.filter { it.meta?.collectionId != null && !state.isHidden(it.id) }
            .groupBy { it.meta!!.collectionId!! }
            .filterValues { it.size >= 2 }
            .map { (id, movies) ->
                val m = movies.first().meta!!
                MovieCollection(
                    id, (m.collectionName ?: movies.first().displayTitle).removeSuffix(" Collection").trim() + " Collection",
                    m.collectionPoster ?: movies.first().posterUrl, m.collectionBackdrop,
                    movies.sortedBy { it.displayYear ?: 9999 },
                )
            }
            .sortedWith(compareByDescending<MovieCollection> { it.movies.size }.thenBy { it.name })

    fun sortKey(title: String): String =
        FilenameParser.normalize(title).removePrefix("the ").removePrefix("a ").removePrefix("an ")

    private fun favorites(pool: List<Title>, state: UserState): List<Title> =
        pool.filter { state.isFavorite(it.id) }
            .sortedByDescending { state.favorites[it.id]?.updatedMs ?: 0 }

    /** Titles with something half-watched, or a show whose next episode is queued up, most recent first. */
    fun continueWatching(pool: List<Title>, state: UserState): List<Title> =
        pool.mapNotNull { t ->
            when (t) {
                is Movie -> state.progress[t.file.key]?.takeIf { it.inProgress }?.let { t to it.updatedMs }
                is Show -> {
                    val last = lastActivity(t, state) ?: return@mapNotNull null
                    val (ep, p) = last
                    val hasNext = p.inProgress || t.episodes.indexOf(ep) < t.episodes.lastIndex
                    if (hasNext) t to p.updatedMs else null
                }
            }
        }.sortedByDescending { it.second }.map { it.first }.take(ROW_LIMIT)

    private fun lastActivity(show: Show, state: UserState): Pair<Episode, Progress>? =
        show.episodes.mapNotNull { e -> state.progress[e.file.key]?.let { e to it } }.maxByOrNull { it.second.updatedMs }

    fun playTarget(title: Title, state: UserState): PlayTarget = when (title) {
        is Movie -> {
            val p = state.progress[title.file.key]
            PlayTarget(title, null, if (p?.inProgress == true) p.positionMs else 0L)
        }
        is Show -> {
            val ep = nextUp(title, state)
            val p = state.progress[ep.file.key]
            PlayTarget(title, ep, if (p?.inProgress == true) p.positionMs else 0L)
        }
    }

    /** In-progress episode if any; otherwise the one after the last watched; otherwise the first. */
    fun nextUp(show: Show, state: UserState): Episode {
        val last = lastActivity(show, state) ?: return show.episodes.first()
        val (ep, p) = last
        if (!p.watched) return ep
        val idx = show.episodes.indexOf(ep)
        return show.episodes.getOrNull(idx + 1) ?: show.episodes.first()
    }

    /** The episodes from [from] to the end of the show, for auto-advance. */
    fun queueFrom(show: Show, from: Episode): List<Episode> {
        val idx = show.episodes.indexOf(from).coerceAtLeast(0)
        return show.episodes.drop(idx)
    }
}
