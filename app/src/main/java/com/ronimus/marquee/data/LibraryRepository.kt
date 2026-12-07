package com.ronimus.marquee.data

import android.util.Log
import com.ronimus.marquee.model.Episode
import com.ronimus.marquee.model.Library
import com.ronimus.marquee.model.Meta
import com.ronimus.marquee.model.Movie
import com.ronimus.marquee.model.Show
import com.ronimus.marquee.model.Source
import com.ronimus.marquee.model.SourceKind
import com.ronimus.marquee.model.VideoFile
import com.ronimus.marquee.smb.SmbPool
import com.ronimus.marquee.smb.SmbUri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import java.io.File
import kotlin.coroutines.coroutineContext

sealed interface ScanState {
    data object Idle : ScanState
    data class Scanning(val phase: String, val found: Int) : ScanState
    data class Done(val warnings: List<String>) : ScanState
}

/**
 * Library scan in two phases so the shelves fill quickly: (1) walk the shares and publish parsed
 * titles, keeping metadata from the previous scan; (2) fetch TMDB metadata only for titles that
 * don't have it yet. A bad TMDB key stops phase 2 but never loses the library.
 */
class LibraryRepository(
    dir: File,
    private val pool: SmbPool,
    private val settings: SettingsStore,
    private val http: OkHttpClient,
) {
    private val store = JsonFile(File(dir, "library.json"), Library.serializer())
    private val _library = MutableStateFlow(store.read() ?: Library())
    val library: StateFlow<Library> = _library.asStateFlow()
    private val _scan = MutableStateFlow<ScanState>(ScanState.Idle)
    val scan: StateFlow<ScanState> = _scan.asStateFlow()
    private val scanLock = Mutex()

    suspend fun scan() = withContext(Dispatchers.IO) {
        if (!scanLock.tryLock()) return@withContext
        try {
            runScan()
        } finally {
            scanLock.unlock()
        }
    }

    private suspend fun runScan() {
        val sources = settings.current.sources
        val warnings = mutableListOf<String>()
        val files = mutableListOf<Pair<Source, VideoFile>>()
        for (src in sources) {
            _scan.value = ScanState.Scanning("Reading ${src.label}", files.size)
            try {
                walk(src, src.path.trim('/'), 0, files)
            } catch (e: Exception) {
                Log.w(TAG, "scan failed for ${src.label}", e)
                warnings += "${src.label}: ${e.message}"
            }
        }

        val previous = _library.value
        val failedSourceIds = sources.filter { s -> warnings.any { it.startsWith(s.label) } }.map { it.id }.toSet()
        var lib = try {
            assemble(files, previous, failedSourceIds)
        } catch (e: Exception) {
            Log.e(TAG, "assemble failed", e)
            _scan.value = ScanState.Done(warnings + "Couldn't build the library: ${e.message}")
            return
        }
        publish(lib)

        val key = settings.current.tmdbKey.trim()
        if (key.isEmpty()) {
            warnings += "No TMDB key: posters and descriptions are off (Settings → TMDB)."
        } else {
            lib = enrich(lib, Tmdb(http, key), warnings)
            publish(lib)
        }
        _scan.value = ScanState.Done(warnings)
    }

    private fun publish(lib: Library) {
        _library.value = lib
        store.write(lib)
    }

    /** Artwork inherited by sub-folders, so "Show/poster.jpg" covers "Show/Season 1/…". */
    private data class Art(val poster: String?, val backdrop: String?)

    private suspend fun walk(
        src: Source,
        dir: String,
        depth: Int,
        out: MutableList<Pair<Source, VideoFile>>,
        inherited: Art = Art(null, null),
    ) {
        coroutineContext.ensureActive()
        if (depth > MAX_DEPTH) return
        val entries = pool.list(src.host, src.share, dir)
        val files = entries.filter { !it.isDirectory }
        val subtitleNames = files.filter { FilenameParser.isSubtitle(it.name) }.map { it.name }
        val images = files.filter { it.name.substringAfterLast('.').lowercase() in IMAGE_EXTENSIONS }
            .associateBy { it.name.substringBeforeLast('.').lowercase() }
        fun uri(name: String) = SmbUri.build(src.host, src.share, if (dir.isEmpty()) name else "$dir/$name").toString()
        fun image(vararg stems: String): String? = stems.firstNotNullOfOrNull { images[it] }?.let { uri(it.name) }

        // Movie-per-folder libraries can't inherit a parent's art: a "Movies/poster.jpg" isn't every film's poster.
        val here = Art(image("poster", "folder", "cover", "show"), image("fanart", "backdrop", "background", "art"))
        val forChildren = if (src.kind == SourceKind.TV) Art(here.poster ?: inherited.poster, here.backdrop ?: inherited.backdrop) else Art(null, null)

        for (e in entries) {
            if (e.name.startsWith('.') || e.name.startsWith('@') || e.name.startsWith('#') || e.name.equals("\$RECYCLE.BIN", true)) continue
            val path = if (dir.isEmpty()) e.name else "$dir/${e.name}"
            if (e.isDirectory) {
                if (!e.name.equals("extras", true) && !e.name.equals("featurettes", true)) walk(src, path, depth + 1, out, forChildren)
                continue
            }
            if (!FilenameParser.isVideo(e.name)) continue
            if (e.name.contains("sample", true) && e.size < 300L * 1024 * 1024) continue
            val stem = e.name.substringBeforeLast('.')
            val lstem = stem.lowercase()
            val subs = subtitleNames.filter { it.startsWith(stem, ignoreCase = true) }.map { if (dir.isEmpty()) it else "$dir/$it" }
            val (poster, backdrop) = if (src.kind == SourceKind.TV) {
                (here.poster ?: inherited.poster) to (here.backdrop ?: inherited.backdrop)
            } else {
                // Folder-level art only counts for movies when this folder holds a single film.
                val single = files.count { FilenameParser.isVideo(it.name) } == 1 && dir.isNotEmpty()
                (image("$lstem-poster", lstem) ?: here.poster?.takeIf { single }) to
                    (image("$lstem-fanart", "$lstem-backdrop") ?: here.backdrop?.takeIf { single })
            }
            out += src to VideoFile(
                key = "${src.share}/$path".lowercase(),
                sourceId = src.id, host = src.host, share = src.share, path = path,
                size = e.size, modifiedMs = e.modifiedMs, subtitles = subs,
                localPoster = poster, localBackdrop = backdrop,
            )
            if (out.size % 50 == 0) _scan.value = ScanState.Scanning("Reading ${src.label}", out.size)
        }
    }

    /**
     * Builds titles from files. Files from a source that failed to scan this time are carried over
     * from [previous] so an offline NAS doesn't empty the library.
     */
    private fun assemble(files: List<Pair<Source, VideoFile>>, previous: Library, failedSourceIds: Set<String>): Library {
        val prevMeta = previous.titles.associate { it.id to it.meta }
        val prevEpisodes = previous.shows.flatMap { it.episodes }.associateBy { it.file.key }

        val movies = LinkedHashMap<String, Movie>()
        val episodesByShow = LinkedHashMap<String, MutableList<Episode>>()
        val showInfo = HashMap<String, Pair<String, Int?>>()

        for ((src, f) in files) {
            val rel = f.path.removePrefix(src.path.trim('/')).trimStart('/')
            val parsed = FilenameParser.parse(rel, preferEpisode = src.kind == SourceKind.TV)
            if (parsed.title.isBlank()) continue
            if (src.kind == SourceKind.TV || parsed.isEpisode) {
                if (!parsed.isEpisode) continue
                val id = FilenameParser.showId(parsed.title)
                showInfo.putIfAbsent(id, parsed.title to parsed.year)
                val prev = prevEpisodes[f.key]
                episodesByShow.getOrPut(id) { mutableListOf() } += Episode(
                    parsed.season!!, parsed.episode!!, f,
                    name = prev?.name ?: parsed.episodeTitle, overview = prev?.overview, still = prev?.still,
                )
            } else {
                val id = FilenameParser.movieId(parsed.title, parsed.year)
                // Two files for one film (e.g. 1080p and 4K): keep the larger.
                val existing = movies[id]
                if (existing == null || f.size > existing.file.size) {
                    movies[id] = Movie(id, parsed.title, parsed.year, f, prevMeta[id])
                }
            }
        }

        if (failedSourceIds.isNotEmpty()) {
            previous.movies.filter { it.file.sourceId in failedSourceIds && it.id !in movies }.forEach { movies[it.id] = it }
            previous.shows.forEach { s ->
                s.episodes.filter { it.file.sourceId in failedSourceIds }.forEach { e ->
                    showInfo.putIfAbsent(s.id, s.title to s.year)
                    episodesByShow.getOrPut(s.id) { mutableListOf() } += e
                }
            }
        }

        val shows = episodesByShow.map { (id, eps) ->
            val (title, year) = showInfo.getValue(id)
            val unique = eps.groupBy { it.season to it.episode }.map { (_, dupes) -> dupes.maxBy { it.file.size } }
            Show(id, title, year, unique.sortedWith(compareBy({ it.season }, { it.episode })), prevMeta[id])
        }
        return Library(movies.values.toList(), shows, System.currentTimeMillis())
    }

    private suspend fun enrich(lib: Library, tmdb: Tmdb, warnings: MutableList<String>): Library {
        val movies = lib.movies.toMutableList()
        val shows = lib.shows.toMutableList()
        val total = movies.count { it.meta == null } + shows.count { it.meta == null || it.episodes.any { e -> e.name == null } }
        var done = 0
        try {
            for (i in movies.indices) {
                if (movies[i].meta != null) continue
                coroutineContext.ensureActive()
                _scan.value = ScanState.Scanning("Fetching posters", ++done)
                val meta = runCatching { tmdb.movie(movies[i].title, movies[i].year) }.getOrElse { if (it is TmdbAuthException) throw it else null }
                movies[i] = movies[i].copy(meta = meta ?: Meta(tmdbId = 0))
                if (done % 25 == 0) publish(lib.copy(movies = movies, shows = shows))
            }
            for (i in shows.indices) {
                val s = shows[i]
                val needsEpisodes = s.episodes.any { it.overview == null }
                if (s.meta != null && (s.meta.tmdbId == 0 || !needsEpisodes)) continue
                coroutineContext.ensureActive()
                _scan.value = ScanState.Scanning("Fetching posters", ++done)
                val meta = s.meta ?: runCatching { tmdb.show(s.title, s.year) }.getOrElse { if (it is TmdbAuthException) throw it else null } ?: Meta(tmdbId = 0)
                var episodes = s.episodes
                if (meta.tmdbId != 0) {
                    val bySeason = s.seasons.associateWith { tmdb.season(meta.tmdbId, it).associateBy { e -> e.number } }
                    episodes = episodes.map { e ->
                        val t = bySeason[e.season]?.get(e.episode) ?: return@map e
                        e.copy(
                            name = t.name ?: e.name,
                            overview = t.overview?.takeIf { it.isNotBlank() } ?: e.overview ?: "",
                            still = t.still?.let { "https://image.tmdb.org/t/p/w300$it" } ?: e.still,
                        )
                    }
                }
                shows[i] = s.copy(meta = meta, episodes = episodes)
            }
        } catch (e: TmdbAuthException) {
            warnings += "TMDB rejected the API key; library kept without new posters."
        }
        if (total > 0) Log.i(TAG, "metadata pass touched $done of $total titles")
        return lib.copy(movies = movies, shows = shows)
    }

    /** Clears stored metadata for one title so the next scan re-matches it. */
    fun forgetMetadata(titleId: String) {
        val lib = _library.value
        publish(lib.copy(
            movies = lib.movies.map { if (it.id == titleId) it.copy(meta = null) else it },
            shows = lib.shows.map { if (it.id == titleId) it.copy(meta = null) else it },
        ))
    }

    companion object {
        private const val TAG = "LibraryRepository"
        private const val MAX_DEPTH = 6
        private val IMAGE_EXTENSIONS = setOf("jpg", "jpeg", "png", "webp")
    }
}
