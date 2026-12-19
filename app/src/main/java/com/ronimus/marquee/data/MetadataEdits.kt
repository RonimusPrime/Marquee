package com.ronimus.marquee.data

import com.ronimus.marquee.model.Episode
import com.ronimus.marquee.model.Library
import com.ronimus.marquee.model.Meta
import com.ronimus.marquee.model.Movie
import com.ronimus.marquee.model.Show
import com.ronimus.marquee.model.Title

/** In-process edit sequence: distinguish user commits from network requests that have not finished. */
internal class MetadataEdits {
    private var clock = 0L
    private val changes = mutableMapOf<String, Long>()
    private val requests = mutableMapOf<String, Long>()

    @Synchronized fun snapshot(): Long = clock
    @Synchronized fun changed(id: String) { changes[id] = ++clock }
    @Synchronized fun since(snapshot: Long): Set<String> =
        changes.filterValues { it > snapshot }.keys.toSet()

    @Synchronized fun beginMatch(id: String): Long = (++clock).also { requests[id] = it }
    @Synchronized fun isCurrent(id: String, ticket: Long): Boolean = requests[id] == ticket
    @Synchronized fun finishMatch(id: String, ticket: Long) {
        if (requests[id] == ticket) requests.remove(id)
    }
    @Synchronized fun cancelMatch(id: String) { requests.remove(id) }
}

/** Metadata is not media inventory: never copy old paths, editions or episode files over a fresh walk. */
internal object MetadataMerge {
    /** Only fields actually returned by the details endpoint; the latest match/art/base info wins. */
    fun details(latest: Meta, fetched: Meta): Meta? {
        if (latest.tmdbId <= 0 || latest.tmdbId != fetched.tmdbId) return null
        return latest.copy(
            extrasLoaded = fetched.extrasLoaded, runtimeMin = fetched.runtimeMin,
            certification = fetched.certification, tagline = fetched.tagline, director = fetched.director,
            cast = fetched.cast, people = fetched.people, trailerKey = fetched.trailerKey,
            collectionId = fetched.collectionId, collectionName = fetched.collectionName,
            collectionPoster = fetched.collectionPoster, collectionBackdrop = fetched.collectionBackdrop,
        )
    }

    fun clearEpisodeInfo(episode: Episode): Episode = episode.copy(
        name = FilenameParser.parse(episode.file.path, preferEpisode = true).episodeTitle,
        overview = null, still = null,
    )

    /**
     * Apply authoritative title metadata to the inventory in [base]. Season/episode identifiers
     * match descriptions, never file references. When the match changed, do not keep descriptions
     * belonging to the prior show.
     */
    fun apply(base: Title, authoritative: Title, preferScanEpisodeInfo: Boolean = false): Title = when {
        base is Movie && authoritative is Movie ->
            base.copy(title = authoritative.title, year = authoritative.year, meta = authoritative.meta)
        base is Show && authoritative is Show -> {
            val byEpisode = authoritative.episodes.associateBy { it.season to it.episode }
            val reset = base.meta?.tmdbId != authoritative.meta?.tmdbId || authoritative.meta == null
            base.copy(title = authoritative.title, year = authoritative.year, meta = authoritative.meta,
                episodes = base.episodes.map { e ->
                    val old = if (reset) clearEpisodeInfo(e) else e
                    val info = byEpisode[e.season to e.episode]
                    if (info == null) old
                    else if (preferScanEpisodeInfo && !reset && (old.overview != null || old.still != null)) {
                        old.copy(name = old.name ?: info.name, overview = old.overview ?: info.overview,
                            still = old.still ?: info.still)
                    } else old.copy(
                        name = info.name ?: old.name,
                        overview = info.overview ?: old.overview,
                        still = info.still ?: old.still,
                    )
                })
        }
        else -> base
    }

    /** Scan results stay authoritative for inventory, newer explicit edits for metadata. */
    fun preserve(scan: Library, latest: Library, edited: Set<String>): Library {
        if (edited.isEmpty() && latest.titles.none { it.meta?.extrasLoaded == true }) return scan
        val current = latest.titles.associateBy { it.id }
        fun merge(title: Title): Title {
            val now = current[title.id] ?: return title
            if ((title is Movie) != (now is Movie)) return title
            var result = if (title.id in edited) apply(title, now, preferScanEpisodeInfo = true) else title
            val base = result.meta
            // A details screen may have loaded cast/runtime while the scan was in flight.
            val available = listOfNotNull(now.meta, title.meta).firstOrNull {
                it.extrasLoaded && it.tmdbId == base?.tmdbId
            }
            if (base != null && !base.extrasLoaded && available != null) {
                val full = details(base, available) ?: return result
                result = when (val r = result) {
                    is Movie -> r.copy(meta = full)
                    is Show -> r.copy(meta = full)
                }
            }
            return result
        }
        return scan.copy(movies = scan.movies.map { merge(it) as Movie }, shows = scan.shows.map { merge(it) as Show })
    }
}
