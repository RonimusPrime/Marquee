package com.ronimus.marquee.data

import com.ronimus.marquee.model.Library
import com.ronimus.marquee.model.VideoFile

/** Read-only report of indexed media, not a fresh NAS audit. Alternative copies are not duplicates by default. */
object LibraryIntelligence {
    data class Storage(val label: String, val files: Int, val bytes: Long)
    data class Report(
        val movies: Int,
        val shows: Int,
        val episodes: Int,
        val files: Int,
        val bytes: Long,
        val multiVersionMovies: Int,
        val possibleRedundancy: Int,
        val missingMetadata: Int,
        val missingPosters: Int,
        val missingBackdrops: Int,
        val noSidecarSubtitles: Int,
        val quality: Map<QualityReport.Tier, Int>,
        val storage: List<Storage>,
        val scannedAtMs: Long,
    ) {
        fun text(): String = buildString {
            appendLine("Marquee Library Intelligence Center")
            appendLine("Indexed library only; totals are not NAS free-space measurements.")
            appendLine("Movies: $movies | Shows: $shows | Episodes: $episodes")
            appendLine("Video files: $files | Indexed bytes: $bytes")
            appendLine("Movies with alternatives: $multiVersionMovies")
            appendLine("Possible same-quality, same-cut copies: $possibleRedundancy")
            appendLine("Missing metadata: $missingMetadata | Missing posters: $missingPosters | Missing dedicated backdrops: $missingBackdrops")
            appendLine("Movie files without indexed sidecar subtitles: $noSidecarSubtitles (embedded tracks not checked)")
            appendLine("Movie quality (best copy):")
            quality.forEach { (tier, count) -> appendLine("  ${tier.label}: $count") }
            appendLine("Indexed storage by source:")
            storage.forEach { appendLine("  ${it.label}: ${it.files} files, ${it.bytes} bytes") }
        }
    }

    fun build(library: Library, heightOf: (VideoFile) -> Int?): Report {
        val titles = library.titles
        val movieFiles = library.movies.flatMap { it.allFiles }
        val files = (movieFiles + library.shows.flatMap { s -> s.episodes.map { it.file } })
            .distinctBy { Triple(it.host.lowercase(), it.share.lowercase(), it.path) }
        val quality = QualityReport.build(library.movies, library.shows, heightOf)
        return Report(
            movies = library.movies.size, shows = library.shows.size,
            episodes = library.shows.sumOf { it.episodes.size }, files = files.size,
            bytes = files.sumOf { it.size.coerceAtLeast(0L) },
            multiVersionMovies = quality.multiCopy.size,
            possibleRedundancy = quality.films.count { it.redundant },
            missingMetadata = titles.count { (it.meta?.tmdbId ?: 0) <= 0 },
            missingPosters = titles.count { it.posterUrl.isNullOrBlank() },
            missingBackdrops = titles.count { t -> listOf(t.meta?.userBackdrop, t.localBackdrop, t.meta?.backdrop).all { it.isNullOrBlank() } },
            noSidecarSubtitles = movieFiles.count { it.subtitles.isEmpty() },
            quality = quality.counts,
            storage = files.groupBy { it.host to it.share }.map { (key, values) ->
                Storage("${key.first}/${key.second}", values.size, values.sumOf { it.size.coerceAtLeast(0L) })
            }.sortedByDescending { it.bytes },
            scannedAtMs = library.scannedAtMs,
        )
    }
}
