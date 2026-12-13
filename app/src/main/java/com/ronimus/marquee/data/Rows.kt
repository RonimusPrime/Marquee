package com.ronimus.marquee.data

import com.ronimus.marquee.model.Episode
import com.ronimus.marquee.model.Library
import com.ronimus.marquee.model.Movie
import com.ronimus.marquee.model.Progress
import com.ronimus.marquee.model.Show
import com.ronimus.marquee.model.Title
import com.ronimus.marquee.model.UserState
import com.ronimus.marquee.model.VideoFile

enum class HomeTab { HOME, MOVIES, SHOWS, MY_LIST }

enum class ViewMode(val label: String) { ROWS("Rows"), GRID("Poster grid"), LIST("Detailed list") }

enum class WatchFilter(val label: String) { ALL("All"), UNWATCHED("Unwatched"), WATCHED("Watched") }

/** Order of the Collections shelf (Settings → Library → Collections order). */
enum class CollectionOrder(val label: String) {
    YOURS_FIRST("Yours first, then the biggest series"), YOURS_ALPHABETICAL("Yours first, then alphabetical"), TITLE("A–Z"), SIZE("Most titles first"), RECENT("Newest additions first"),
}

enum class SortOrder(val label: String, val needsScores: Boolean = false) {
    ADDED("Recently added"), TITLE("A–Z"), YEAR("Year (newest)"), RATING("Rating (TMDB)"),
    IMDB("IMDb score", true), ROTTEN("Rotten Tomatoes", true), METACRITIC("Metacritic", true),
}

data class Row(val title: String, val items: List<Title>)

/**
 * A group of titles: a TMDB movie collection ("tmdb:<id>") or one the user made ("user:<id>"),
 * which can mix movies and shows.
 */
data class MovieCollection(
    val id: String, val name: String, val poster: String?, val backdrop: String?, val titles: List<Title>,
    val onHome: Boolean = false,
) {
    val isUser: Boolean get() = id.startsWith("user:")
    val isMosaic: Boolean get() = poster == com.ronimus.marquee.model.CustomCollection.MOSAIC
    /** Posters for the 2×2 mosaic card. */
    val mosaic: List<String> get() = titles.mapNotNull { it.posterUrl }.take(4)
    val countLabel: String get() = when {
        titles.all { it is Movie } -> "${titles.size} films"
        titles.all { it is Show } -> "${titles.size} shows"
        else -> "${titles.size} titles"
    }
}

/** What "Play" means for a title right now: the file and where to start. */
data class PlayTarget(val title: Title, val episode: Episode?, val startMs: Long, val movieFile: VideoFile? = null) {
    val file get() = episode?.file ?: movieFile ?: (title as Movie).file
}

object Rows {
    /** A brief attempt to open another copy must not mask meaningful resume/completion history. */
    fun latestMovieProgress(m: Movie, state: UserState): Pair<VideoFile, Progress>? {
        val entries = m.allFiles.mapNotNull { f -> state.progress[f.key]?.let { f to it } }
        return entries.filter { it.second.inProgress || it.second.watched }.maxByOrNull { it.second.updatedMs }
            ?: entries.maxByOrNull { it.second.updatedMs }
    }

    const val WATCHED_FRACTION = 0.92f
    private const val ROW_LIMIT = 40
    private val ALWAYS_SHOWN_GENRES = setOf("Documentary", "Animation")

    fun isWatched(positionMs: Long, durationMs: Long): Boolean =
        durationMs > 0 && (positionMs >= durationMs * WATCHED_FRACTION ||
            (positionMs > durationMs / 2 && durationMs - positionMs < 120_000))

    /** [isUhd] says whether a film has a 4K copy (measured or from its file name), for the "In 4K" row. */
    fun build(
        library: Library, state: UserState, tab: HomeTab, isUhd: (Movie) -> Boolean = { false },
        /** The user's own rule-based rows (Home only). */
        custom: List<CustomRow> = emptyList(),
        /** "Because you watched …" rows, already built (Home only). */
        because: List<Row> = emptyList(),
        /** IMDb / Rotten Tomatoes scores, for the score rows and custom rules. */
        scores: ScoreLookup = { null },
        /** Show id → next episode's air date ("2026-12-12"), for "New Episodes This Week". */
        nextAirs: Map<String, String> = emptyMap(),
        today: String = "",
    ): List<Row> {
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
        if (tab == HomeTab.HOME) pinnedCollections(library, state).forEach { rows += it }
        if (tab == HomeTab.HOME || tab == HomeTab.SHOWS) upcoming(pool, nextAirs, today)?.let { rows += it }
        fun topRated(list: List<Title>) = list.filter { (it.meta?.rating ?: 0.0) > 0 }
            .sortedByDescending { it.meta!!.rating }.take(ROW_LIMIT).takeIf { it.size >= 5 }
        if (tab == HomeTab.HOME) {
            // Home mixes both, but in separate rows so neither crowds the other out.
            rows += Row("Recently Added", pool.sortedByDescending { it.addedMs }.take(ROW_LIMIT))
            val movies = pool.filterIsInstance<Movie>()
            val shows = pool.filterIsInstance<Show>()
            if (movies.isNotEmpty()) rows += Row("Movies", movies.sortedByDescending { it.addedMs }.take(ROW_LIMIT))
            if (shows.isNotEmpty()) rows += Row("TV Shows · New Episodes", shows.sortedByDescending { it.addedMs }.take(ROW_LIMIT))
            topRated(movies)?.let { rows += Row("Top Rated Movies", it) }
            topRated(shows)?.let { rows += Row("Top Rated TV", it) }
            rows += because
            // Smart rows: off until switched on in Settings → Home rows (see HomeLayout.isOptIn).
            fun byRating(list: List<Title>) = list.sortedWith(compareByDescending<Title> { it.meta?.rating ?: 0.0 }.thenBy { sortKey(it.displayTitle) })
            movies.filter { m -> m.allFiles.none { state.progress[it.key] != null } }
                .let(::byRating).take(ROW_LIMIT).takeIf { it.size >= 5 }?.let { rows += Row(HomeLayout.UNWATCHED, it) }
            movies.filter(isUhd).sortedByDescending { it.addedMs }.take(ROW_LIMIT).takeIf { it.isNotEmpty() }?.let { rows += Row(HomeLayout.UHD, it) }
            movies.filter { (it.meta?.runtimeMin ?: 0) in 1..100 }
                .let(::byRating).take(ROW_LIMIT).takeIf { it.size >= 5 }?.let { rows += Row(HomeLayout.SHORT, it) }
            movies.filter { (it.displayYear ?: 0) >= 1920 }.groupBy { it.displayYear!! / 10 * 10 }
                .filterValues { it.size >= 8 }.toSortedMap()
                .forEach { (decade, list) -> rows += Row(HomeLayout.decade(decade), byRating(list).take(ROW_LIMIT)) }
            pool.filter { (scores(it)?.imdbScore ?: 0.0) >= 8.0 }.sortedWith(byScore(SortOrder.IMDB, scores))
                .take(ROW_LIMIT).takeIf { it.size >= 5 }?.let { rows += Row(HomeLayout.IMDB_TOP, it) }
            pool.filter { (scores(it)?.rtPercent ?: 0) >= 90 }.sortedWith(byScore(SortOrder.ROTTEN, scores))
                .take(ROW_LIMIT).takeIf { it.size >= 5 }?.let { rows += Row(HomeLayout.CRITICS, it) }
            // Films you've finished, most recently finished first (opt-in).
            movies.mapNotNull { m -> latestMovieProgress(m, state)?.second?.takeIf { it.watched }?.let { m to it.updatedMs } }
                .sortedByDescending { it.second }.map { it.first }.take(ROW_LIMIT).takeIf { it.size >= 3 }
                ?.let { rows += Row(HomeLayout.AGAIN, it) }
            custom.forEach { cr -> cr.apply(pool, state, isUhd, ROW_LIMIT, scores).takeIf { it.isNotEmpty() }?.let { rows += Row(cr.name, it) } }
        } else {
            rows += Row("Recently Added", pool.sortedByDescending { it.addedMs }.take(ROW_LIMIT))
            topRated(pool)?.let { rows += Row("Top Rated", it) }
        }
        val byGenre = pool.flatMap { t -> t.meta?.genres.orEmpty().map { it to t } }.groupBy({ it.first }, { it.second })
        val genreRows = byGenre.entries.filter { it.value.size >= 3 }.sortedByDescending { it.value.size }.take(12).map { it.key }.toMutableList()
        // Documentaries and animation are easy to lose among bigger genres; always give them a row when there are any.
        byGenre.keys.filter { it in ALWAYS_SHOWN_GENRES && it !in genreRows }.forEach { genreRows += it }
        genreRows.forEach { genre -> rows += Row(if (genre == "Documentary") "Documentaries" else genre, byGenre.getValue(genre).sortedByDescending { it.addedMs }.take(ROW_LIMIT)) }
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
        is Movie -> t.allFiles.any { state.progress[it.key]?.watched == true }
        is Show -> t.episodes.all { state.progress[it.file.key]?.watched == true }
    }

    fun filterSort(
        titles: List<Title>,
        genre: String?,
        sort: SortOrder,
        watch: WatchFilter = WatchFilter.ALL,
        state: UserState = UserState(),
        scores: ScoreLookup = { null },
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
            SortOrder.IMDB, SortOrder.ROTTEN, SortOrder.METACRITIC -> filtered.sortedWith(byScore(sort, scores))
        }
    }

    /**
     * Best first by the chosen outside score. Titles without one go after every scored title, in
     * TMDB rating order, so a half-filled cache still gives a sensible list.
     */
    fun byScore(sort: SortOrder, scores: ScoreLookup): Comparator<Title> {
        fun value(t: Title): Double? = scores(t)?.let { r ->
            when (sort) {
                SortOrder.ROTTEN -> r.rtPercent?.toDouble()
                SortOrder.METACRITIC -> r.metascore?.toDouble()
                else -> r.imdbScore
            }
        }
        return compareBy<Title> { value(it) == null }
            .thenByDescending { value(it) ?: 0.0 }
            .thenByDescending { it.meta?.rating ?: 0.0 }
            .thenBy { sortKey(it.displayTitle) }
    }

    /** The user's collections marked "Show on Home", each as a row right after My List, in name order. */
    fun pinnedCollections(library: Library, state: UserState): List<Row> {
        val byId = library.titles.associateBy { it.id }
        val reserved = setOf("Continue Watching", "My List", "Recently Added", "Collections", "A–Z")
        return state.collections.filter { (id, c) -> !id.startsWith("tmdb:") && !c.deleted && c.onHome }
            .values.sortedBy { it.name.lowercase() }
            .mapNotNull { c ->
                val titles = c.titleIds.mapNotNull { byId[it] }.filterNot { state.isHidden(it.id) }
                if (titles.isEmpty()) null else Row(if (c.name in reserved) "${c.name} (collection)" else c.name, titles)
            }
    }

    /** TMDB collections with 2+ films in the library, then the user's own collections. */
    fun collections(library: Library, state: UserState): List<MovieCollection> {
        val byId = library.titles.associateBy { it.id }
        // Titles the user added to a TMDB collection (e.g. a reboot TMDB keeps apart), stored under "tmdb:<id>".
        val added = state.collections.filterKeys { it.startsWith("tmdb:") }.filterValues { !it.deleted }
        val tmdb = library.movies.filter { it.meta?.collectionId != null && !state.isHidden(it.id) }
            .groupBy { it.meta!!.collectionId!! }
            .mapValues { (id, movies) ->
                val extra = added["tmdb:$id"]?.titleIds.orEmpty().mapNotNull { byId[it] }.filterNot { state.isHidden(it.id) }
                (movies + extra).distinctBy { it.id }
            }
            .filterValues { it.size >= 2 }
            .map { (id, titles) ->
                val first = titles.firstOrNull { it.meta?.collectionId == id } ?: titles.first()
                val m = first.meta!!
                val chosen = added["tmdb:$id"]
                MovieCollection(
                    "tmdb:$id", (m.collectionName ?: first.displayTitle).removeSuffix(" Collection").trim() + " Collection",
                    chosen?.poster ?: m.collectionPoster ?: first.posterUrl, chosen?.backdrop ?: m.collectionBackdrop,
                    titles.sortedBy { it.displayYear ?: 9999 },
                )
            }
            .sortedWith(compareByDescending<MovieCollection> { it.titles.size }.thenBy { it.name })
        val user = state.collections.filterKeys { !it.startsWith("tmdb:") }.filterValues { !it.deleted }.map { (id, c) ->
            val titles = c.titleIds.mapNotNull { byId[it] }.filterNot { state.isHidden(it.id) }
            // Automatic art: a mosaic once there are four posters to fill it, else the first title's.
            val auto = if (titles.count { it.posterUrl != null } >= 4) com.ronimus.marquee.model.CustomCollection.MOSAIC else titles.firstOrNull()?.posterUrl
            MovieCollection(id, c.name, c.poster ?: auto, c.backdrop ?: titles.firstNotNullOfOrNull { it.backdropUrl }, titles, c.onHome)
        }.sortedBy { it.name.lowercase() }
        return user + tmdb
    }

    /** [list] as Rows.collections builds it (yours A–Z, then TMDB series by size), reordered for [order]. */
    fun sortCollections(list: List<MovieCollection>, order: CollectionOrder): List<MovieCollection> = when (order) {
        CollectionOrder.YOURS_FIRST -> list
        CollectionOrder.YOURS_ALPHABETICAL -> list.sortedWith(compareByDescending<MovieCollection> { it.isUser }.thenBy { sortKey(it.name) }.thenBy { it.id })
        CollectionOrder.TITLE -> list.sortedBy { sortKey(it.name) }
        CollectionOrder.SIZE -> list.sortedWith(compareByDescending<MovieCollection> { it.titles.size }.thenBy { sortKey(it.name) })
        CollectionOrder.RECENT -> list.sortedWith(compareByDescending<MovieCollection> { c -> c.titles.maxOfOrNull { it.addedMs } ?: 0L }.thenBy { sortKey(it.name) })
    }

    fun sortKey(title: String): String =
        FilenameParser.normalize(title).removePrefix("the ").removePrefix("a ").removePrefix("an ")

    private fun favorites(pool: List<Title>, state: UserState): List<Title> =
        pool.filter { state.isFavorite(it.id) }
            .sortedByDescending { state.favorites[it.id]?.updatedMs ?: 0 }

    /** Titles with something half-watched, or a show whose next episode is queued up, most recent first. */
    fun continueWatching(pool: List<Title>, state: UserState): List<Title> =
        pool.mapNotNull { t ->
            val gone = state.dismissed[t.id]?.takeIf { it.on }?.updatedMs ?: 0L
            when (t) {
                is Movie -> latestMovieProgress(t, state)?.second?.takeIf { it.inProgress && it.updatedMs > gone }?.let { t to it.updatedMs }
                is Show -> {
                    val last = lastActivity(t, state) ?: return@mapNotNull null
                    val (ep, p) = last
                    val hasNext = p.inProgress || t.episodes.indexOf(ep) < t.episodes.lastIndex
                    if (hasNext && p.updatedMs > gone) t to p.updatedMs else null
                }
            }
        }.sortedByDescending { it.second }.map { it.first }.take(ROW_LIMIT)

    private fun lastActivity(show: Show, state: UserState): Pair<Episode, Progress>? =
        show.episodes.mapNotNull { e -> state.progress[e.file.key]?.let { e to it } }.maxByOrNull { it.second.updatedMs }

    fun playTarget(title: Title, state: UserState): PlayTarget = when (title) {
        is Movie -> {
            // Resume whichever version was watched last.
            val (f, p) = latestMovieProgress(title, state) ?: (title.file to null)
            PlayTarget(title, null, if (p?.inProgress == true) p.positionMs else 0L, f)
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

    const val UPCOMING = "New Episodes This Week"

    /** Shows with an episode airing in the next 7 days (or today), soonest first. */
    fun upcoming(pool: List<Title>, nextAirs: Map<String, String>, today: String): Row? {
        if (today.isEmpty() || nextAirs.isEmpty()) return null
        val end = runCatching { java.time.LocalDate.parse(today).plusDays(7).toString() }.getOrNull() ?: return null
        val shows = pool.filterIsInstance<Show>().mapNotNull { s -> nextAirs[s.id]?.takeIf { it >= today && it <= end }?.let { s to it } }
            .sortedBy { it.second }.map { it.first }
        return if (shows.isEmpty()) null else Row(UPCOMING, shows)
    }

    /** The TMDB collection a film belongs to, when the library has 2+ of its films. */
    fun collectionOf(title: Title, library: Library, state: UserState): MovieCollection? =
        (title as? Movie)?.meta?.collectionId?.let { cid -> collections(library, state).firstOrNull { it.id == "tmdb:$cid" } }

    /**
     * The film to watch after [title] in its collection: the first later film (by year) not yet watched,
     * or the very next one when all later films are watched. Null at the end of the series.
     */
    fun nextInCollection(title: Title, collection: MovieCollection?, state: UserState): Title? {
        val y = title.displayYear ?: 0
        val later = collection?.titles?.filter { it.id != title.id && (it.displayYear ?: 0) > y }?.sortedBy { it.displayYear ?: 0 }
            ?: return null
        return later.firstOrNull { !watched(it, state) } ?: later.firstOrNull()
    }

    /**
     * Surprise me: a random title from [pool] not watched or started, from the well-rated ones
     * (IMDb or TMDB 7+) when there are at least 5 of those. [skip] holds earlier picks this session.
     */
    fun surprise(pool: List<Title>, state: UserState, scores: ScoreLookup, skip: Set<String>, random: java.util.Random): Title? {
        fun started(t: Title) = when (t) {
            is Movie -> latestMovieProgress(t, state)?.second?.inProgress == true
            is Show -> t.episodes.any { e -> state.progress[e.file.key]?.let { it.watched || it.inProgress } == true }
        }
        val fresh = pool.filter { !watched(it, state) && !started(it) }
        val good = fresh.filter { (scores(it)?.imdbScore ?: it.meta?.rating ?: 0.0) >= 7.0 }
        val base = if (good.size >= 5) good else fresh
        val choices = base.filter { it.id !in skip }.ifEmpty { base }
        return if (choices.isEmpty()) null else choices[random.nextInt(choices.size)]
    }

    /** Every episode in a random order that differs each time, for Shuffle. [seed] keeps it stable for one session. */
    fun shuffled(show: Show, seed: Long): List<Episode> = show.episodes.shuffled(java.util.Random(seed))

    /** The episodes from [from] to the end of the show, for auto-advance. */
    fun queueFrom(show: Show, from: Episode): List<Episode> {
        val idx = show.episodes.indexOf(from).coerceAtLeast(0)
        return show.episodes.drop(idx)
    }
}

/** The user's Home row order and hidden rows, applied to the rows Home would show anyway. */
object HomeLayout {
    /** The Collections shelf, which isn't a [Row] but can be moved and hidden like one. */
    const val COLLECTIONS = "Collections"
    const val UNWATCHED = "Unwatched Movies"
    const val UHD = "In 4K"
    const val SHORT = "Under 100 Minutes"
    const val IMDB_TOP = "IMDb 8+"
    const val CRITICS = "Critics' Favorites"
    const val AGAIN = "Watch It Again"
    fun decade(year: Int) = "${year}s Films"
    private val DECADE = Regex("""\d{4}s Films""")

    /** Smart rows start hidden; the user switches them on in Home rows. */
    fun isOptIn(name: String) = name == UNWATCHED || name == UHD || name == SHORT || name == IMDB_TOP || name == CRITICS || name == AGAIN || DECADE.matches(name)

    /** Hidden rows: the user's, plus smart rows they haven't placed yet (placing one means they've seen it in the editor). */
    fun effectiveHidden(natural: List<String>, order: List<String>, hidden: Collection<String>): Set<String> =
        hidden.toSet() + natural.filter { isOptIn(it) && it !in order }

    /** Home's own order: Collections sits right after Recently Added. */
    fun natural(rowTitles: List<String>, hasCollections: Boolean): List<String> {
        if (!hasCollections) return rowTitles
        val at = rowTitles.indexOf("Recently Added")
        return if (at < 0) listOf(COLLECTIONS) + rowTitles
        else rowTitles.take(at + 1) + COLLECTIONS + rowTitles.drop(at + 1)
    }

    /**
     * Rows in the saved [order], without [hidden] ones. A row the user hasn't placed yet (a new genre)
     * goes right after the row it follows in Home's own order, so it doesn't sink to the bottom.
     */
    fun arrange(natural: List<String>, order: List<String>, hidden: Collection<String>): List<String> {
        val result = order.filter { it in natural }.distinct().toMutableList()
        natural.forEachIndexed { i, name ->
            if (name in result) return@forEachIndexed
            val before = natural.take(i).lastOrNull { it in result }
            result.add(if (before == null) 0 else result.indexOf(before) + 1, name)
        }
        return result.filter { it !in hidden }
    }
}
