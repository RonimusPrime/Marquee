package com.ronimus.marquee.model

import kotlinx.serialization.Serializable

enum class SourceKind { MOVIES, TV }

/** Where a source lives: an SMB share, or a folder on this device / USB drive (Storage Access Framework). */
enum class SourceType { SMB, LOCAL }

/** A folder on an SMB share that holds one kind of media. The password lives in [com.ronimus.marquee.data.SecretBox]. */
@Serializable
data class Source(
    val id: String,
    val host: String,
    val share: String,
    /** Folder inside the share, forward slashes, no leading slash. Empty = share root. */
    val path: String,
    val kind: SourceKind,
    val username: String = "",
    val domain: String = "",
    val type: SourceType = SourceType.SMB,
    /** For LOCAL: the persisted tree URI and a readable folder name. */
    val treeUri: String = "",
    val displayName: String = "",
) {
    val label: String get() = if (type == SourceType.LOCAL) "Device: ${displayName.ifBlank { "folder" }}"
    else "\\\\$host\\$share" + if (path.isEmpty()) "" else "\\" + path.replace('/', '\\')
}

/**
 * One video file. [key] is "share/path" lower-cased: stable across devices even when one
 * device reaches the NAS by IP and another by name, so synced progress lines up.
 */
@Serializable
data class VideoFile(
    val key: String,
    val sourceId: String,
    val host: String,
    val share: String,
    /** Path within the share, forward slashes. */
    val path: String,
    val size: Long,
    val modifiedMs: Long,
    /** Sidecar subtitle paths within the same share. */
    val subtitles: List<String> = emptyList(),
    /** Artwork found on the NAS next to the file (smb:// URIs), used before TMDB art. */
    val localPoster: String? = null,
    val localBackdrop: String? = null,
    /** A .nfo describing this movie (or, for TV, the show's tvshow.nfo), path within the share. */
    val nfo: String? = null,
    /** Local extras for this film (paths within the share): Extras/Featurettes folders and "-trailer" files. */
    val extras: List<String> = emptyList(),
) {
    /** "Director's Cut", "Extended"… read from the file name; null for the standard cut. */
    val edition: String? get() = com.ronimus.marquee.data.FilenameParser.edition(path.substringAfterLast('/'))
    val fileName: String get() = path.substringAfterLast('/')
}

@Serializable
data class Meta(
    val tmdbId: Int,
    val overview: String = "",
    val poster: String? = null,
    val backdrop: String? = null,
    val rating: Double? = null,
    val genres: List<String> = emptyList(),
    val tmdbTitle: String? = null,
    val year: Int? = null,
    // Filled lazily the first time the details page opens (one extra TMDB call per title).
    val extrasLoaded: Boolean = false,
    val runtimeMin: Int? = null,
    val certification: String? = null,
    val tagline: String? = null,
    val director: String? = null,
    val cast: List<String> = emptyList(),
    /** Top cast with TMDB person ids and photos, for browsing an actor's films in the library. */
    val people: List<CastMember> = emptyList(),
    val trailerKey: String? = null,
    /** TMDB collection (e.g. "Mission: Impossible Collection"), movies only. */
    val collectionId: Int? = null,
    val collectionName: String? = null,
    val collectionPoster: String? = null,
    val collectionBackdrop: String? = null,
    /** Artwork the user picked in Fix match; wins over NAS and default TMDB art. */
    val userPoster: String? = null,
    val userBackdrop: String? = null,
)

@Serializable
data class CastMember(val id: Int, val name: String, val character: String? = null, val photo: String? = null)

sealed interface Title {
    val id: String
    val title: String
    val year: Int?
    val meta: Meta?
    val addedMs: Long
    val displayTitle: String get() = meta?.tmdbTitle ?: title
    val displayYear: Int? get() = meta?.year ?: year
    val localPoster: String?
    val localBackdrop: String?
    val posterUrl: String? get() = meta?.userPoster ?: localPoster ?: meta?.poster
    val backdropUrl: String? get() = meta?.userBackdrop ?: localBackdrop ?: meta?.backdrop ?: posterUrl
}

@Serializable
data class Movie(
    override val id: String,
    override val title: String,
    override val year: Int?,
    val file: VideoFile,
    override val meta: Meta? = null,
    /** Other copies of the same film: editions (Director's Cut, Extended…) or other qualities. */
    val versions: List<VideoFile> = emptyList(),
) : Title {
    val allFiles: List<VideoFile> get() = listOf(file) + versions
    val extras: List<String> get() = allFiles.flatMap { it.extras }.distinct()
    fun fileFor(key: String?): VideoFile = key?.let { k -> allFiles.firstOrNull { it.key == k } } ?: file
    override val addedMs: Long get() = file.modifiedMs
    override val localPoster: String? get() = file.localPoster
    override val localBackdrop: String? get() = file.localBackdrop
}

@Serializable
data class Episode(
    val season: Int,
    val episode: Int,
    val file: VideoFile,
    val name: String? = null,
    val overview: String? = null,
    val still: String? = null,
) {
    val code: String get() = "S%02dE%02d".format(season, episode)
}

@Serializable
data class Show(
    override val id: String,
    override val title: String,
    override val year: Int?,
    /** Sorted by (season, episode). */
    val episodes: List<Episode>,
    override val meta: Meta? = null,
) : Title {
    override val addedMs: Long get() = episodes.maxOfOrNull { it.file.modifiedMs } ?: 0L
    val seasons: List<Int> get() = episodes.map { it.season }.distinct().sorted()
    /** Extras from the show's folder and its season folders. */
    val extras: List<String> get() = episodes.flatMap { it.file.extras }.distinct()
    // Show-level art lives in the show folder; every episode file carries the same inherited value.
    override val localPoster: String? get() = episodes.firstNotNullOfOrNull { it.file.localPoster }
    override val localBackdrop: String? get() = episodes.firstNotNullOfOrNull { it.file.localBackdrop }
}

@Serializable
data class Library(
    val movies: List<Movie> = emptyList(),
    val shows: List<Show> = emptyList(),
    val scannedAtMs: Long = 0L,
) {
    val titles: List<Title> get() = movies + shows
    fun find(id: String): Title? = movies.firstOrNull { it.id == id } ?: shows.firstOrNull { it.id == id }
}

/** Last-writer-wins per key, so two devices syncing through the NAS converge. */
@Serializable
data class Progress(
    val positionMs: Long,
    val durationMs: Long,
    val updatedMs: Long,
    val watched: Boolean = false,
) {
    val fraction: Float get() = if (durationMs <= 0) 0f else (positionMs.toFloat() / durationMs).coerceIn(0f, 1f)
    val inProgress: Boolean get() = !watched && positionMs > 30_000
}

/** A collection the user made (works for shows too). [deleted] is a tombstone for NAS sync. */
@Serializable
data class CustomCollection(
    val name: String,
    val titleIds: List<String> = emptyList(),
    val updatedMs: Long,
    val deleted: Boolean = false,
    /** Chosen card artwork: an image URL, or [MOSAIC]; null = automatic. Also used on "tmdb:" entries. */
    val poster: String? = null,
    val backdrop: String? = null,
    /** User collections only: shown as its own row on Home. */
    val onHome: Boolean = false,
) {
    companion object {
        /** [poster] value meaning "draw the first four posters as a 2×2 grid". */
        const val MOSAIC = "mosaic:"
    }
}

/** Where a season's intro runs, marked once by the user in the player. */
@Serializable
data class IntroMark(val startMs: Long, val endMs: Long, val updatedMs: Long)

/** One finished viewing of a file. [updatedMs] orders edits (a removal, a file moved) for sync. */
@Serializable
data class Watch(val fileKey: String, val finishedMs: Long, val durationMs: Long, val updatedMs: Long, val deleted: Boolean = false)

/** Favorites keep tombstones ([on] = false) so a removal on one device isn't undone by another. */
@Serializable
data class Favorite(val on: Boolean, val updatedMs: Long)

/** A film or show on the Wanted list. [on] = false means removed or arrived (kept so sync doesn't bring it back). */
@Serializable
data class Wanted(
    val tmdbId: Int,
    val isShow: Boolean = false,
    val title: String,
    val year: Int? = null,
    val poster: String? = null,
    /** "2027-05-21", or "" when unknown. */
    val releaseDate: String = "",
    val on: Boolean = true,
    val addedMs: Long = 0,
    val updatedMs: Long = 0,
    /** Set when it was taken off because it turned up in the library. */
    val arrivedMs: Long = 0,
)

@Serializable
data class UserState(
    val progress: Map<String, Progress> = emptyMap(),
    val favorites: Map<String, Favorite> = emptyMap(),
    /** Titles hidden from shelves and search; same tombstone scheme as favorites. */
    val hidden: Map<String, Favorite> = emptyMap(),
    /** User collections by id; last writer wins per collection. */
    val collections: Map<String, CustomCollection> = emptyMap(),
    /** "showId|season" → intro span. */
    val intros: Map<String, IntroMark> = emptyMap(),
    /** Titles removed from Continue Watching; hidden until watched again after [Favorite.updatedMs]. */
    val dismissed: Map<String, Favorite> = emptyMap(),
    /** Every time a file was watched to the end, by entry id; removals are tombstones (synced like the rest). */
    val history: Map<String, Watch> = emptyMap(),
    /** Films and shows the user wants but doesn't have, by WantedList.key; removals are kept as on = false. */
    val wanted: Map<String, Wanted> = emptyMap(),
) {
    fun isFavorite(titleId: String): Boolean = favorites[titleId]?.on == true
    fun isHidden(titleId: String): Boolean = hidden[titleId]?.on == true
}

/** Local extras of a film or show (paths within the share). */
val Title.localExtras: List<String> get() = when (this) {
    is Movie -> extras
    is Show -> extras
}
