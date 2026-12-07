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
import com.ronimus.marquee.model.Title
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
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

@Serializable
data class MatchOverride(
    val tmdbId: Int,
    val title: String,
    val year: Int?,
    val userPoster: String? = null,
    val userBackdrop: String? = null,
)

sealed interface ScanState {
    data object Idle : ScanState
    data class Scanning(val phase: String, val found: Int, val total: Int? = null) : ScanState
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

    /** User-chosen matches from Fix Match, keyed by title id. Survive rescans. */
    private val overridesStore = JsonFile(File(dir, "overrides.json"), MapSerializer(String.serializer(), MatchOverride.serializer()))
    @Volatile private var overrides: Map<String, MatchOverride> = overridesStore.read() ?: emptyMap()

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
            if (out.size % 50 == 0) _scan.value = ScanState.Scanning("Reading ${src.label} — videos found", out.size)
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
                val o = overrides[id]
                showInfo.putIfAbsent(id, (o?.title ?: parsed.title) to (o?.year ?: parsed.year))
                val prev = prevEpisodes[f.key]
                episodesByShow.getOrPut(id) { mutableListOf() } += Episode(
                    parsed.season!!, parsed.episode!!, f,
                    name = prev?.name ?: parsed.episodeTitle, overview = prev?.overview, still = prev?.still,
                )
            } else {
                val id = FilenameParser.movieId(parsed.title, parsed.year)
                val o = overrides[id]
                // Two files for one film (e.g. 1080p and 4K): keep the larger.
                val existing = movies[id]
                if (existing == null || f.size > existing.file.size) {
                    val meta = prevMeta[id]?.takeUnless { o != null && it.tmdbId != o.tmdbId }
                    movies[id] = Movie(id, o?.title ?: parsed.title, o?.year ?: parsed.year, f, meta)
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
            val o = overrides[id]
            Show(id, title, year, unique.sortedWith(compareBy({ it.season }, { it.episode })), prevMeta[id]?.takeUnless { o != null && it.tmdbId != o.tmdbId })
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
                _scan.value = ScanState.Scanning("Fetching artwork & info", ++done, total)
                val o = overrides[movies[i].id]
                val meta = runCatching {
                    when {
                        o == null -> tmdb.movie(movies[i].title, movies[i].year)
                        o.tmdbId > 0 -> tmdb.movieById(o.tmdbId)
                        else -> Meta(tmdbId = 0, tmdbTitle = o.title, year = o.year)
                    }
                }.getOrElse { if (it is TmdbAuthException) throw it else null }
                movies[i] = movies[i].copy(meta = (meta ?: Meta(tmdbId = 0)).withUserArt(o))
                if (done % 25 == 0) publish(lib.copy(movies = movies, shows = shows))
            }
            for (i in shows.indices) {
                val s = shows[i]
                val needsEpisodes = s.episodes.any { it.overview == null }
                if (s.meta != null && (s.meta.tmdbId == 0 || !needsEpisodes)) continue
                coroutineContext.ensureActive()
                _scan.value = ScanState.Scanning("Fetching artwork & info", ++done, total)
                val o = overrides[s.id]
                val meta = s.meta ?: runCatching {
                    when {
                        o == null -> tmdb.show(s.title, s.year)
                        o.tmdbId > 0 -> tmdb.showById(o.tmdbId)
                        else -> Meta(tmdbId = 0, tmdbTitle = o.title, year = o.year)
                    }
                }.getOrElse { if (it is TmdbAuthException) throw it else null } ?: Meta(tmdbId = 0)
                shows[i] = s.copy(meta = meta.withUserArt(o), episodes = withEpisodeInfo(s.episodes, s.seasons, meta, tmdb))
            }
        } catch (e: TmdbAuthException) {
            warnings += "TMDB rejected the API key; library kept without new posters."
        }
        if (total > 0) Log.i(TAG, "metadata pass touched $done of $total titles")
        return lib.copy(movies = movies, shows = shows)
    }

    private fun withEpisodeInfo(episodes: List<Episode>, seasons: List<Int>, meta: Meta, tmdb: Tmdb): List<Episode> {
        if (meta.tmdbId == 0) return episodes
        val bySeason = seasons.associateWith { tmdb.season(meta.tmdbId, it).associateBy { e -> e.number } }
        return episodes.map { e ->
            val t = bySeason[e.season]?.get(e.episode) ?: return@map e
            e.copy(
                name = t.name ?: e.name,
                overview = t.overview?.takeIf { it.isNotBlank() } ?: e.overview ?: "",
                still = t.still?.let { "https://image.tmdb.org/t/p/w300$it" } ?: e.still,
            )
        }
    }

    private fun Meta.withUserArt(o: MatchOverride?): Meta =
        if (o == null) this else copy(userPoster = o.userPoster ?: userPoster, userBackdrop = o.userBackdrop ?: userBackdrop)

    private fun replaceTitle(updated: Title) {
        val lib = _library.value
        publish(lib.copy(
            movies = lib.movies.map { if (it.id == updated.id && updated is Movie) updated else it },
            shows = lib.shows.map { if (it.id == updated.id && updated is Show) updated else it },
        ))
    }

    /** Fetches runtime/certificate/cast/trailer once per title, when its details page opens. */
    suspend fun loadExtras(titleId: String) = withContext(Dispatchers.IO) {
        val t = _library.value.find(titleId) ?: return@withContext
        val meta = t.meta ?: return@withContext
        if (meta.extrasLoaded || meta.tmdbId <= 0) return@withContext
        val tmdb = tmdbClient() ?: return@withContext
        val full = runCatching { tmdb.extras(meta, t is Show) }.getOrElse { Log.w(TAG, "extras failed", it); return@withContext }
        // Re-read: the library may have changed while we were fetching.
        when (val cur = _library.value.find(titleId)) {
            is Movie -> replaceTitle(cur.copy(meta = full.copy(userPoster = cur.meta?.userPoster, userBackdrop = cur.meta?.userBackdrop)))
            is Show -> replaceTitle(cur.copy(meta = full.copy(userPoster = cur.meta?.userPoster, userBackdrop = cur.meta?.userBackdrop)))
            null -> {}
        }
    }

    suspend fun artworkChoices(titleId: String): Pair<List<String>, List<String>> = withContext(Dispatchers.IO) {
        val t = _library.value.find(titleId) ?: throw IllegalStateException("Title no longer in the library")
        val id = t.meta?.tmdbId?.takeIf { it > 0 } ?: throw IllegalStateException("Match it on TMDB first to choose artwork")
        val tmdb = tmdbClient() ?: throw IllegalStateException("Add a TMDB API key in Settings first")
        tmdb.images(id, t is Show)
    }

    /** Saves the user's artwork choice (null keeps the current one) and remembers it across rescans. */
    fun setArtwork(titleId: String, poster: String?, backdrop: String?) {
        val t = _library.value.find(titleId) ?: return
        val meta = (t.meta ?: Meta(tmdbId = 0)).let { m -> m.copy(userPoster = poster ?: m.userPoster, userBackdrop = backdrop ?: m.userBackdrop) }
        val o = overrides[titleId] ?: MatchOverride(meta.tmdbId, t.displayTitle, t.displayYear)
        saveOverride(titleId, o.copy(userPoster = meta.userPoster, userBackdrop = meta.userBackdrop))
        when (t) {
            is Movie -> replaceTitle(t.copy(meta = meta))
            is Show -> replaceTitle(t.copy(meta = meta))
        }
    }

    fun tmdbClient(): Tmdb? = settings.current.tmdbKey.trim().takeIf { it.isNotEmpty() }?.let { Tmdb(http, it) }

    /**
     * Applies a Fix Match choice: [tmdbId] > 0 pulls that TMDB entry; 0 just sets the title/year
     * by hand. Saved as an override so later scans keep it.
     */
    suspend fun applyMatch(titleId: String, tmdbId: Int, title: String, year: Int?): Title = withContext(Dispatchers.IO) {
        val lib = _library.value
        val current = lib.find(titleId) ?: throw IllegalStateException("Title no longer in the library")
        val tmdb = tmdbClient()
        val meta: Meta = when {
            tmdbId == 0 -> Meta(tmdbId = 0, tmdbTitle = title, year = year)
            tmdb == null -> throw IllegalStateException("Add a TMDB API key in Settings first")
            current is Show -> tmdb.showById(tmdbId)
            else -> tmdb.movieById(tmdbId)
        }
        saveOverride(titleId, MatchOverride(tmdbId, meta.tmdbTitle ?: title, meta.year ?: year))
        // A different match means different artwork; drop any earlier pick.
        val updated: Title = when (current) {
            is Movie -> current.copy(title = meta.tmdbTitle ?: title, year = meta.year ?: year, meta = meta)
            is Show -> current.copy(
                title = meta.tmdbTitle ?: title, year = meta.year ?: year, meta = meta,
                episodes = if (tmdb != null) withEpisodeInfo(current.episodes, current.seasons, meta, tmdb) else current.episodes,
            )
        }
        publish(lib.copy(
            movies = lib.movies.map { if (it.id == titleId && updated is Movie) updated else it },
            shows = lib.shows.map { if (it.id == titleId && updated is Show) updated else it },
        ))
        updated
    }

    private fun saveOverride(id: String, o: MatchOverride) {
        overrides = overrides + (id to o)
        overridesStore.write(overrides)
    }

    data class RenameResult(val movie: Movie, val oldKey: String, val oldId: String)

    /** Lists the video's folder and plans the rename, for the preview. */
    suspend fun planRename(movie: Movie, ownFolder: Boolean): RenamePlan = withContext(Dispatchers.IO) {
        val f = movie.file
        val src = settings.current.sources.firstOrNull { it.id == f.sourceId } ?: throw IllegalStateException("Its source folder was removed")
        val dir = f.path.substringBeforeLast('/', "")
        val names = pool.list(f.host, f.share, dir).filter { !it.isDirectory }.map { it.name }
        RenamePlanner.plan(f.path, names, src.path, movie.displayTitle, movie.displayYear, ownFolder)
    }

    /**
     * Executes a rename plan over SMB. Checks every target first and never overwrites; if a step
     * fails, completed steps are undone in reverse so files aren't left half-renamed.
     */
    suspend fun executeRename(movie: Movie, plan: RenamePlan): RenameResult = withContext(Dispatchers.IO) {
        val f = movie.file
        if (plan.isNoOp) return@withContext RenameResult(movie, f.key, movie.id)
        // Targets of the folder move must be free; file targets inside a freshly created folder are free by definition.
        for (m in plan.moves) {
            if (m.to.equals(m.from, ignoreCase = true)) continue // case-only change on a case-insensitive share
            val exists = if (m.isFolder) pool.folderExists(f.host, f.share, m.to) else pool.exists(f.host, f.share, m.to)
            if (exists) throw IllegalStateException("\"${m.to.substringAfterLast('/')}\" already exists — nothing was changed")
        }
        val newDir = plan.newVideoPath.substringBeforeLast('/', "")
        val createdDir = plan.moves.none { it.isFolder } && newDir != f.path.substringBeforeLast('/', "") &&
            !pool.folderExists(f.host, f.share, newDir)
        if (createdDir) pool.mkdir(f.host, f.share, newDir)
        val done = mutableListOf<FileMove>()
        try {
            for (m in plan.moves) {
                pool.rename(f.host, f.share, m.from, m.to)
                done += m
            }
        } catch (e: Exception) {
            Log.e(TAG, "rename failed at step ${done.size + 1}", e)
            for (m in done.asReversed()) runCatching { pool.rename(f.host, f.share, m.to, m.from) }
            if (createdDir) runCatching { pool.rmdir(f.host, f.share, newDir) }
            throw IllegalStateException("Rename failed (${e.message}). Changes were undone. Does the NAS account have write access?", e)
        }

        fun mapArt(uri: String?): String? {
            if (uri == null || !uri.startsWith("smb:")) return uri
            val p = SmbUri.parse(android.net.Uri.parse(uri))
            val to = plan.artworkMap[p.path] ?: return uri
            return SmbUri.build(f.host, f.share, to).toString()
        }
        val newFile = f.copy(
            key = "${f.share}/${plan.newVideoPath}".lowercase(),
            path = plan.newVideoPath,
            subtitles = plan.newSubtitles,
            localPoster = mapArt(f.localPoster),
            localBackdrop = mapArt(f.localBackdrop),
        )
        val newId = FilenameParser.movieId(movie.displayTitle, movie.displayYear)
        overrides[movie.id]?.let { saveOverride(newId, it) }
        val updated = movie.copy(id = newId, title = movie.displayTitle, year = movie.displayYear, file = newFile)
        val lib = _library.value
        publish(lib.copy(movies = (lib.movies.filterNot { it.id == movie.id || it.id == newId } + updated)))
        RenameResult(updated, f.key, movie.id)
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
