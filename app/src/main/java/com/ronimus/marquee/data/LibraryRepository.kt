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
import kotlinx.coroutines.CancellationException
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
    private val fs: com.ronimus.marquee.smb.MediaFs,
) {
    private val store = JsonFile(File(dir, "library.json"), Library.serializer())
    private val _library = MutableStateFlow(store.read() ?: Library())
    val library: StateFlow<Library> = _library.asStateFlow()
    private val _scan = MutableStateFlow<ScanState>(ScanState.Idle)
    val scan: StateFlow<ScanState> = _scan.asStateFlow()
    private val scanLock = Mutex()
    private class SourcesChangedDuringScan : Exception("Media folders or restored matches changed during scan")
    private val metadataEdits = MetadataEdits()
    @Volatile private var importedOverridesRevision = 0L
    // Only successful source walks from this process are eligible for reuse.
    private val sourceCache = HashMap<Source, List<Pair<Source, VideoFile>>>()

    /** User-chosen matches from Fix Match, keyed by title id. Survive rescans. */
    private val overridesStore = JsonFile(File(dir, "overrides.json"), MapSerializer(String.serializer(), MatchOverride.serializer()))
    @Volatile private var overrides: Map<String, MatchOverride> = overridesStore.read() ?: emptyMap()

    // When each file was first seen (by key), so "new" means new to the library, whatever the file's
    // own date says (Windows copies keep the old modified time). The first scan sets a 0 baseline.
    private val seenStore = JsonFile(File(dir, "first_seen.json"), MapSerializer(String.serializer(), Long.serializer()))
    private val _firstSeen = MutableStateFlow(seenStore.read() ?: emptyMap())
    val firstSeen: StateFlow<Map<String, Long>> = _firstSeen.asStateFlow()

    private fun recordSeen(lib: Library, complete: Boolean) {
        val keys = lib.movies.flatMap { m -> m.allFiles.map { it.key } } + lib.shows.flatMap { s -> s.episodes.map { it.file.key } }
        val keySet = keys.toHashSet()
        val old = _firstSeen.value
        val now = System.currentTimeMillis()
        val baseline = old.isEmpty()
        val next = (if (complete) old.filterKeys { it in keySet } else old).toMutableMap()
        keys.forEach { k -> if (k !in next) next[k] = if (baseline) 0L else now }
        if (next != old) { _firstSeen.value = next; runCatching { seenStore.write(next) } }
    }

    /** A rename moves files to new keys: they keep their first-seen time. */
    private fun carrySeen(keyMap: Map<String, String>) {
        if (keyMap.isEmpty()) return
        val next = _firstSeen.value.toMutableMap()
        keyMap.forEach { (from, to) -> next[from]?.let { next[to] = it } }
        _firstSeen.value = next
        runCatching { seenStore.write(next) }
    }

    val isScanning: Boolean get() = scanLock.isLocked

    suspend fun scan(changedSourceIds: Set<String>? = null, waitForCurrent: Boolean = false) = withContext(Dispatchers.IO) {
        if (changedSourceIds == null && !waitForCurrent) {
            if (!scanLock.tryLock()) return@withContext
        } else scanLock.lock()
        try {
            var requested = changedSourceIds
            while (true) {
                coroutineContext.ensureActive()
                try {
                    runScan(requested)
                    break
                } catch (_: SourcesChangedDuringScan) {
                    // A replacement/removal during an active scan must not leave the old library
                    // as the final result. Restart with a fresh full snapshot under this scan lock.
                    requested = null
                    progress(ScanState.Scanning("Media folders or matches changed — restarting scan", 0))
                }
            }
        } catch (e: CancellationException) {
            _scan.value = ScanState.Done(listOf("Scan cancelled"))
            throw e
        } catch (e: Exception) {
            _scan.value = ScanState.Done(listOf("Scan failed: ${e.message ?: e.javaClass.simpleName}"))
            throw e
        } finally {
            scanLock.unlock()
        }
    }

    /** Folders whose NAS share wasn't found in the last scan (usually renamed). */
    private val _missingShares = kotlinx.coroutines.flow.MutableStateFlow<List<Source>>(emptyList())
    val missingShares: kotlinx.coroutines.flow.StateFlow<List<Source>> = _missingShares

    // Confirmed matches (Fix Info, Review matches) are shared through the NAS in .marquee/matches.json,
    // so a film confirmed on the tablet counts as certain on the TV too. Local choices win on conflict.
    private val matchesJson = kotlinx.serialization.json.Json { ignoreUnknownKeys = true }
    private val matchesSerializer = MapSerializer(String.serializer(), MatchOverride.serializer())
    private fun matchesHome() = settings.current.sources.firstOrNull { it.type == com.ronimus.marquee.model.SourceType.SMB }

    private fun readNasMatches(): Map<String, MatchOverride>? {
        val t = matchesHome() ?: return null
        if (!pool.exists(t.host, t.share, NAS_MATCHES)) return emptyMap()
        return matchesJson.decodeFromString(matchesSerializer, pool.readAll(t.host, t.share, NAS_MATCHES).decodeToString())
    }

    private fun pullNasMatches() {
        val nas = runCatching { readNasMatches() }.onFailure { Log.w(TAG, "reading shared matches", it) }.getOrNull() ?: return
        synchronized(this) {
            val add = nas.filterKeys { it !in overrides }
            if (add.isNotEmpty()) {
                val next = overrides + add
                overridesStore.write(next)
                overrides = next
            }
        }
    }

    // One background thread: callers (e.g. choosing artwork) may be on the main thread, and pushes
    // run in order so a later choice never lands before an earlier one.
    private val matchesPusher = java.util.concurrent.Executors.newSingleThreadExecutor()

    private fun pushNasMatches() = matchesPusher.execute { pushNasMatchesNow() }

    private fun pushNasMatchesNow() {
        val t = matchesHome() ?: return
        runCatching {
            val merged = (readNasMatches() ?: emptyMap()) + overrides
            pool.writeAtomically(t.host, t.share, NAS_MATCHES, matchesJson.encodeToString(matchesSerializer, merged).encodeToByteArray())
        }.onFailure { Log.w(TAG, "sharing matches", it) }
    }

    private suspend fun runScan(changedSourceIds: Set<String>?) {
        val sources = settings.current.sources
        val (editBaseline, importedBaseline) = synchronized(this) {
            metadataEdits.snapshot() to importedOverridesRevision
        }
        fun requireCurrentSources() {
            if (settings.current.sources != sources || importedOverridesRevision != importedBaseline) throw SourcesChangedDuringScan()
        }
        pullNasMatches()
        requireCurrentSources()
        synchronized(nfoCache) { nfoCache.clear() }
        val scanStartedMs = System.currentTimeMillis()
        sourceCache.keys.retainAll(sources.toSet())
        val incremental = changedSourceIds != null && !settings.current.writeNfo && remaps.isEmpty() && showRemaps.isEmpty() && deletedKeys.isEmpty()
        if (!incremental) sourceCache.clear()
        val warnings = mutableListOf<String>()
        val files = mutableListOf<Pair<Source, VideoFile>>()
        val missing = mutableListOf<Source>()
        val coverage = ScanCoverage()
        var skippedWarnings = 0
        fun reportGap(src: Source, path: String, e: Exception) {
            coverage.mark(src, path)
            val location = "${src.host}/${src.share}/$path"
            Log.w(TAG, "scan listing failed for $location", e)
            if (warnings.size < 20) warnings += "$location: ${e.message ?: e.javaClass.simpleName}"
            else skippedWarnings++
        }
        for (src in sources) {
            coroutineContext.ensureActive()
            requireCurrentSources()
            val cached = if (incremental && src.id !in changedSourceIds.orEmpty()) sourceCache[src] else null
            if (cached != null) { files.addAll(cached); continue }
            sourceCache.remove(src)
            progress(ScanState.Scanning("Reading ${src.label}", files.size))
            val scanned = mutableListOf<Pair<Source, VideoFile>>()
            try {
                walk(src, src.path.trim('/'), 0, scanned, guard = ::requireCurrentSources, onGap = { path, e -> reportGap(src, path, e) })
                if (coverage.complete(src)) sourceCache[src] = scanned.toList()
            } catch (e: SourcesChangedDuringScan) {
                throw e
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // Stop walking a failed transport instead of timing out on every remaining
                // folder. Keep discovered files and retain earlier entries across the root.
                reportGap(src, src.path.trim('/'), e)
                if (generateSequence<Throwable>(e) { it.cause }.any { it is com.ronimus.marquee.smb.ShareMissingException }) missing += src
            }
            files.addAll(scanned)
        }
        requireCurrentSources()
        _missingShares.value = missing
        if (skippedWarnings > 0) warnings += "$skippedWarnings additional unreadable folders."
        if (coverage.incomplete) warnings += "Partial scan: previous media in unreadable folders was retained. Accessible folders were refreshed."

        val previous = _library.value
        var lib = try {
            assemble(files, previous, coverage)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "assemble failed", e)
            _scan.value = ScanState.Done(warnings + "Couldn't build the library: ${e.message}")
            return
        }
        requireCurrentSources()
        lib = publishScan(lib, editBaseline, ::requireCurrentSources)
        requireCurrentSources()
        recordSeen(lib, complete = !coverage.incomplete)

        val key = settings.current.tmdbKey.trim()
        if (key.isEmpty()) {
            warnings += "No TMDB key: posters and descriptions are off (Settings → TMDB)."
        } else {
            lib = enrich(lib, Tmdb(http, key), warnings, ::requireCurrentSources, coverage, editBaseline)
            requireCurrentSources()
            lib = publishScan(lib, editBaseline, ::requireCurrentSources, mergeFilms = true)
        }
        if (settings.current.writeNfo && key.isNotEmpty() && !coverage.incomplete) {
            val r = writeNfos(lib = _library.value) { done, total ->
                requireCurrentSources()
                progress(ScanState.Scanning("Saving matches to .nfo", done, total))
            }
            if (r.failed.isNotEmpty()) warnings += "Couldn't write ${r.failed.size} .nfo file(s): ${r.failed.first()}"
        } else if (settings.current.writeNfo && coverage.incomplete) {
            warnings += "Automatic .nfo writes postponed until a complete scan."
        }
        requireCurrentSources()
        // This scan listed the folders after any earlier rename, so those remaps are now in the data.
        val hadStale = remaps.values.any { it.atMs < scanStartedMs } || showRemaps.values.any { it.atMs < scanStartedMs } || deletedKeys.values.any { it < scanStartedMs }
        remaps.entries.removeIf { it.value.atMs < scanStartedMs }
        showRemaps.entries.removeIf { it.value.atMs < scanStartedMs }
        deletedKeys.entries.removeIf { it.value < scanStartedMs }
        // The publishes above still laid the pre-scan copies of moved titles over what this scan read
        // (e.g. without the .nfo written after the move). Show the scan's own view now, keeping any
        // .nfo paths written while it ran.
        if (hadStale) {
            val nfoByKey = _library.value.let { cur -> cur.movies.associate { it.file.key to it.file.nfo } + cur.shows.flatMap { s -> s.episodes.map { it.file.key to it.file.nfo } } }
            requireCurrentSources()
            publishScan(lib.copy(
                movies = lib.movies.map { m -> if (m.file.nfo != null) m else m.copy(file = m.file.copy(nfo = nfoByKey[m.file.key])) },
                shows = lib.shows.map { s -> s.copy(episodes = s.episodes.map { e -> if (e.file.nfo != null) e else e.copy(file = e.file.copy(nfo = nfoByKey[e.file.key])) }) },
            ), editBaseline, ::requireCurrentSources)
        }
        _scan.value = ScanState.Done(warnings)
    }

    /** Merge user commits under the same monitor as publication, before duplicate-film merging. */
    @Synchronized
    private fun publishScan(candidate: Library, baseline: Long, guard: () -> Unit, mergeFilms: Boolean = false): Library {
        guard()
        val edited = metadataEdits.since(baseline)
        val protected = MetadataMerge.preserve(candidate, _library.value, edited)
        val next = if (mergeFilms) mergeSameFilm(protected, edited) else protected
        publish(next)
        return next
    }

    @Synchronized
    private fun publish(lib: Library) {
        val fixed = applyRemaps(lib)
        if (_library.value == fixed) return
        store.write(fixed)
        _library.value = fixed
    }

    /**
     * Renames made while a scan is running would be overwritten when that scan (which listed the old
     * paths) publishes. Keep them here and apply them on every publish until a scan that started
     * after the rename has finished.
     */
    private data class Remap(val movie: Movie, val atMs: Long)

    @Volatile private var lastProgressMs = 0L

    /** Scan progress for the UI, at most ~4 updates a second (each one redraws whatever shows it). */
    private fun progress(state: ScanState.Scanning) {
        val now = android.os.SystemClock.uptimeMillis()
        if (now - lastProgressMs < 250 && _scan.value is ScanState.Scanning) return
        lastProgressMs = now
        _scan.value = state
    }

    /** Where [path] is after [moves] (folder moves first, then files addressed by their new folder). */
    private fun afterMoves(path: String?, moves: List<FileMove>): String? {
        var p = path ?: return null
        for (m in moves) {
            if (m.isFolder) { if (p.startsWith(m.from + "/")) p = m.to + p.removePrefix(m.from) }
            else if (p == m.from) p = m.to
        }
        return p
    }
    private val remaps = java.util.concurrent.ConcurrentHashMap<String, Remap>()
    private val idRedirects = java.util.concurrent.ConcurrentHashMap<String, String>()
    /** Renamed shows, keyed by their old id; same lifetime rules as [remaps]. */
    private data class ShowRemap(val show: Show, val atMs: Long)
    private val showRemaps = java.util.concurrent.ConcurrentHashMap<String, ShowRemap>()
    /** Files deleted while a scan may still hold them; filtered out until a later scan completes. */
    private val deletedKeys = java.util.concurrent.ConcurrentHashMap<String, Long>()

    /** New id for a title that was renamed, so stale screens can follow it. */
    fun redirect(id: String): String? {
        var cur = idRedirects[id] ?: return null
        repeat(5) { cur = idRedirects[cur] ?: return cur }
        return cur
    }

    private fun applyRemaps(lib: Library): Library {
        if (remaps.isEmpty() && showRemaps.isEmpty() && deletedKeys.isEmpty()) return lib
        // A film's versions share one remap entry per key: keep the newest copy of each film once.
        val moved = remaps.values.sortedByDescending { it.atMs }.map { it.movie }.distinctBy { it.id }
        val movedIds = moved.map { it.id }.toSet()
        val movies = (lib.movies.filterNot { m -> m.allFiles.any { it.key in remaps.keys } || m.id in movedIds } + moved).mapNotNull { m ->
            if (m.allFiles.none { deletedKeys.containsKey(it.key) }) m
            else m.allFiles.filterNot { deletedKeys.containsKey(it.key) }.takeIf { it.isNotEmpty() }?.let { left -> m.copy(file = left.first(), versions = left.drop(1)) }
        }
        val movedShows = showRemaps.values.map { it.show }
        val showIds = showRemaps.keys + movedShows.map { it.id }
        val shows = lib.shows.filterNot { it.id in showIds } + movedShows
        return lib.copy(movies = movies.toList(), shows = shows.toList())
    }

    /** Artwork inherited by sub-folders, so "Show/poster.jpg" covers "Show/Season 1/…". */
    /** What a folder passes down to the folders inside it (TV: show art, tvshow.nfo and show extras). */
    private data class Art(val poster: String?, val backdrop: String?, val nfo: String? = null, val extras: List<String> = emptyList())

    private suspend fun walk(
        src: Source,
        dir: String,
        depth: Int,
        out: MutableList<Pair<Source, VideoFile>>,
        inherited: Art = Art(null, null),
        guard: () -> Unit,
        onGap: (String, Exception) -> Unit,
    ) {
        coroutineContext.ensureActive()
        guard()
        if (depth > MAX_DEPTH) return
        fun sourceWide(e: Exception): Boolean = generateSequence<Throwable>(e) { it.cause }.take(16).any {
            it is com.ronimus.marquee.smb.ShareMissingException ||
                (it is com.ronimus.marquee.smb.SmbAccessException && it.message?.startsWith("Sign-in") == true)
        } || com.ronimus.marquee.smb.NasRetry.shouldReconnect(e)
        val entries = try {
            fs.list(src.host, src.share, dir)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (depth == 0 || sourceWide(e)) throw e
            onGap(dir, e)
            return
        }
        guard()
        fun optionalListing(path: String): List<com.ronimus.marquee.smb.SmbEntry> {
            guard()
            return try { fs.list(src.host, src.share, path) }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                if (sourceWide(e)) throw e
                onGap(path, e)
                emptyList()
            }
        }
        val files = entries.filter { !it.isDirectory }
        val subtitleNames = files.filter { FilenameParser.isSubtitle(it.name) }.map { it.name }
        // Release folders often keep subtitles in "Subs/" (English.srt, 2_English.srt). They belong to
        // the folder's film when it holds just one, and aren't a folder to scan.
        val subsDirs = entries.filter { it.isDirectory && it.name.lowercase() in SUBS_DIRS }
        // Extras named after the film ("-trailer") aren't films themselves.
        val mainVideos = files.filter { FilenameParser.isVideo(it.name) && !FilenameParser.isExtraFile(it.name) }
        val singleVideo = mainVideos.size == 1
        val videoStems = files.filter { FilenameParser.isVideo(it.name) }.map { it.name.substringBeforeLast('.').lowercase() }
        val subtitleOwners = subtitleNames.associateWith { SubtitleIdentity.owner(it, videoStems) }
        val looseSubs = if (!singleVideo) emptyList() else subtitleNames.filter { subtitleOwners[it] == null }
        val folderSubs = if (!singleVideo) emptyList() else looseSubs + subsDirs.flatMap { d ->
            optionalListing(if (dir.isEmpty()) d.name else "$dir/${d.name}")
                .filter { !it.isDirectory && FilenameParser.isSubtitle(it.name) }.map { "${d.name}/${it.name}" }
        }
        val images = files.filter { it.name.substringAfterLast('.').lowercase() in IMAGE_EXTENSIONS }
            .associateBy { it.name.substringBeforeLast('.').lowercase() }
        fun uri(name: String) = SmbUri.build(src.host, src.share, if (dir.isEmpty()) name else "$dir/$name").toString()
        fun image(vararg stems: String): String? = stems.firstNotNullOfOrNull { images[it] }?.let { uri(it.name) }

        // Movie-per-folder libraries can't inherit a parent's art: a "Movies/poster.jpg" isn't every film's poster.
        val nfoNames = files.filter { it.name.endsWith(".nfo", ignoreCase = true) }.associateBy { it.name.lowercase() }
        fun rel(name: String) = if (dir.isEmpty()) name else "$dir/$name"
        val showNfo = nfoNames["tvshow.nfo"]?.let { rel(it.name) }
        val here = Art(image("poster", "folder", "cover", "show"), image("fanart", "backdrop", "background", "art", "landscape"), showNfo)
        val isTv = src.kind == SourceKind.TV
        // Videos in this folder's Extras/Featurettes… folders. A film gets them when it has the folder to
        // itself; a show gets them from its own folder and from season folders (passed down to episodes).
        val dirExtras: List<String> = if (dir.isEmpty() || (!isTv && !singleVideo)) emptyList() else
            entries.filter { it.isDirectory && it.name.lowercase() in EXTRAS_DIRS && !it.name.lowercase().startsWith("sample") }
                .flatMap { d ->
                    optionalListing(rel(d.name))
                        .filter { !it.isDirectory && FilenameParser.isVideo(it.name) }
                        .sortedBy { it.name.lowercase() }
                        .map { "${rel(d.name)}/${it.name}" }
                }
        val folderExtras: List<String> = if (isTv) inherited.extras + dirExtras
        else if (!singleVideo || dir.isEmpty()) emptyList()
        else files.filter { FilenameParser.isExtraFile(it.name) }.map { rel(it.name) }.sortedBy { it.lowercase() } + dirExtras
        val forChildren = if (isTv) Art(here.poster ?: inherited.poster, here.backdrop ?: inherited.backdrop, here.nfo ?: inherited.nfo, folderExtras) else Art(null, null)

        for (e in entries) {
            if (e.name.startsWith('.') || e.name.startsWith('@') || e.name.startsWith('#') || e.name.equals("\$RECYCLE.BIN", true)) continue
            val path = if (dir.isEmpty()) e.name else "$dir/${e.name}"
            if (e.isDirectory) {
                if (e.name.lowercase() !in EXTRAS_DIRS && e.name.lowercase() !in SUBS_DIRS) walk(src, path, depth + 1, out, forChildren, guard, onGap)
                continue
            }
            if (!FilenameParser.isVideo(e.name) || FilenameParser.isExtraFile(e.name)) continue
            if (e.name.contains("sample", true) && e.size < 300L * 1024 * 1024) continue
            val stem = e.name.substringBeforeLast('.')
            val lstem = stem.lowercase()
            val subs = (subtitleNames.filter { subtitleOwners[it] == lstem } + folderSubs)
                .distinct().sortedBy { it.lowercase() }.map { if (dir.isEmpty()) it else "$dir/$it" }
            val (poster, backdrop) = if (src.kind == SourceKind.TV) {
                (here.poster ?: inherited.poster) to (here.backdrop ?: inherited.backdrop)
            } else {
                // Folder-level art only counts for movies when this folder holds a single film.
                val single = singleVideo && dir.isNotEmpty()
                (image("$lstem-poster", lstem) ?: here.poster?.takeIf { single }) to
                    (image("$lstem-fanart", "$lstem-backdrop", "$lstem-background", "$lstem-landscape", "$lstem-art") ?: here.backdrop?.takeIf { single })
            }
            out += src to VideoFile(
                key = "${src.share}/$path".lowercase(),
                sourceId = src.id, host = src.host, share = src.share, path = path,
                size = e.size, modifiedMs = e.modifiedMs, subtitles = subs,
                localPoster = poster, localBackdrop = backdrop,
                nfo = if (src.kind == SourceKind.TV) (here.nfo ?: inherited.nfo)
                else (nfoNames["$lstem.nfo"] ?: nfoNames["movie.nfo"]?.takeIf { singleVideo })?.let { rel(it.name) },
                extras = folderExtras,
            )
            if (out.size % 50 == 0) progress(ScanState.Scanning("Reading ${src.label} — videos found", out.size))
        }
    }

    /**
     * Builds titles from files. Files from a source that failed to scan this time are carried over
     * from [previous] so an offline NAS doesn't empty the library.
     */
    private fun assemble(files: List<Pair<Source, VideoFile>>, previous: Library, coverage: ScanCoverage): Library {
        val prevMeta = previous.titles.associate { it.id to it.meta }
        val prevEpisodes = previous.shows.flatMap { it.episodes }.associateBy { it.file.key }
        val prevFiles: Map<Pair<String, String>, VideoFile> = if (coverage.incomplete) (previous.movies.flatMap { it.allFiles } +
            previous.shows.flatMap { show -> show.episodes.map { it.file } }).associateBy { it.sourceId to it.key }
        else emptyMap()

        val movies = LinkedHashMap<String, Movie>()
        val episodesByShow = LinkedHashMap<String, MutableList<Episode>>()
        val showInfo = HashMap<String, Pair<String, Int?>>()

        for ((src, fresh) in files) {
            val prior = prevFiles[src.id to fresh.key]
            val f = if (prior == null) fresh else {
                // Don't erase discovered subtitles or extras simply because their optional folder
                // could not be read. Successful listings remain authoritative.
                val subs = prior.subtitles.filter { coverage.unreadable(src.id, src.share, it) }
                val extras = prior.extras.filter { coverage.unreadable(src.id, src.share, it) }
                fresh.copy(subtitles = (fresh.subtitles + subs).distinct(), extras = (fresh.extras + extras).distinct())
            }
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
                // Several files for one film (an edition, or 1080p and 4K) become versions of one title.
                // The main file is the standard cut if there is one, then the largest.
                val existing = movies[id]
                if (existing == null) {
                    val meta = prevMeta[id]?.takeUnless { o != null && it.tmdbId != o.tmdbId }?.withUserArt(o)
                    movies[id] = Movie(id, o?.title ?: parsed.title, o?.year ?: parsed.year, f, meta)
                } else if (existing.allFiles.none { it.key == f.key }) {
                    val all = (existing.allFiles + f).sortedWith(compareBy<VideoFile> { it.edition != null }.thenByDescending { it.size })
                    movies[id] = existing.copy(file = all.first(), versions = all.drop(1))
                }
            }
        }

        if (coverage.incomplete) {
            previous.movies.forEach { old ->
                val current = movies[old.id]
                val filesFromFailedSources = old.allFiles.mapNotNull { file -> coverage.retainedSource(file)?.let { carryToSource(file, it) } }
                if (filesFromFailedSources.isNotEmpty()) {
                    val all = (current?.allFiles.orEmpty() + filesFromFailedSources).distinctBy { it.key }
                        .sortedWith(compareBy<VideoFile> { it.edition != null }.thenByDescending { it.size })
                    movies[old.id] = (current ?: old).copy(file = all.first(), versions = all.drop(1))
                }
            }
            previous.shows.forEach { s ->
                s.episodes.forEach episode@ { e ->
                    val source = coverage.retainedSource(e.file) ?: return@episode
                    showInfo.putIfAbsent(s.id, s.title to s.year)
                    episodesByShow.getOrPut(s.id) { mutableListOf() } += e.copy(file = carryToSource(e.file, source))
                }
            }
        }

        val shows = episodesByShow.map { (id, eps) ->
            val (title, year) = showInfo.getValue(id)
            val unique = eps.distinctBy { it.file.key }.groupBy { it.season to it.episode }.map { (_, dupes) -> dupes.maxBy { it.file.size } }
            val o = overrides[id]
            val previousMeta = prevMeta[id]
            val changedMatch = o != null && previousMeta?.tmdbId != o.tmdbId
            val episodes = if (changedMatch) unique.map(MetadataMerge::clearEpisodeInfo) else unique
            Show(id, title, year, episodes.sortedWith(compareBy({ it.season }, { it.episode })),
                previousMeta?.takeUnless { changedMatch }?.withUserArt(o))
        }
        return Library(movies.values.toList(), shows, if (coverage.incomplete) previous.scannedAtMs else System.currentTimeMillis())
    }

    /** Keep cached file identity and metadata, but do not point retained files at a replaced NAS address. */
    private fun carryToSource(file: VideoFile, source: Source): VideoFile {
        if (file.host.equals(source.host, true)) return file
        fun art(uri: String?): String? = uri?.let { value ->
            runCatching {
                val p = SmbUri.parse(android.net.Uri.parse(value))
                if (p.host.equals(file.host, true) && p.share.equals(file.share, true))
                    SmbUri.build(source.host, source.share, p.path).toString()
                else value
            }.getOrDefault(value)
        }
        return file.copy(host = source.host, localPoster = art(file.localPoster), localBackdrop = art(file.localBackdrop))
    }

    private suspend fun enrich(lib: Library, tmdb: Tmdb, warnings: MutableList<String>, guard: () -> Unit, coverage: ScanCoverage, editBaseline: Long): Library {
        val movies = lib.movies.toMutableList()
        val shows = lib.shows.toMutableList()
        val total = movies.count { it.meta == null && it.allFiles.any { f -> coverage.retainedSource(f) == null } } +
            shows.count { s -> (s.meta == null || s.episodes.any { e -> e.overview == null }) &&
                s.episodes.any { e -> coverage.retainedSource(e.file) == null } }
        var done = 0
        try {
            for (i in movies.indices) {
                if (movies[i].meta != null || movies[i].allFiles.all { coverage.retainedSource(it) != null }) continue
                coroutineContext.ensureActive()
                guard()
                progress(ScanState.Scanning("Fetching artwork & info", ++done, total))
                val o = overrides[movies[i].id]
                val hintFile = movies[i].allFiles.firstOrNull { coverage.retainedSource(it) == null }
                val hintId = if (o == null && hintFile != null) exactTmdbId(hintFile, isTv = false) else null
                val meta = try {
                    when {
                        hintId != null -> tmdb.movieById(hintId)
                        o == null -> tmdb.movie(movies[i].title, movies[i].year)
                        o.tmdbId > 0 -> tmdb.movieById(o.tmdbId)
                        else -> Meta(tmdbId = 0, tmdbTitle = o.title, year = o.year)
                    }
                } catch (e: TmdbAuthException) {
                    throw e
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w(TAG, "movie metadata lookup failed for ${movies[i].id}", e)
                    if ("Some metadata lookups failed; they will retry on the next scan." !in warnings)
                        warnings += "Some metadata lookups failed; they will retry on the next scan."
                    continue
                }
                movies[i] = movies[i].copy(meta = (meta ?: Meta(tmdbId = 0)).withUserArt(o))
                if (done % 25 == 0) { guard(); publishScan(lib.copy(movies = movies.toList(), shows = shows.toList()), editBaseline, guard) }
            }
            for (i in shows.indices) {
                val s = shows[i]
                if (s.episodes.all { coverage.retainedSource(it.file) != null }) continue
                val needsEpisodes = s.episodes.any { it.overview == null }
                if (s.meta != null && (s.meta.tmdbId == 0 || !needsEpisodes)) continue
                coroutineContext.ensureActive()
                guard()
                progress(ScanState.Scanning("Fetching artwork & info", ++done, total))
                val o = overrides[s.id]
                var meta = s.meta ?: runCatching {
                    when {
                        o == null -> null // chosen below by checking episodes
                        o.tmdbId > 0 -> tmdb.showById(o.tmdbId)
                        else -> Meta(tmdbId = 0, tmdbTitle = o.title, year = o.year)
                    }
                }.getOrElse { if (it is TmdbAuthException) throw it else null }
                var episodes = meta?.let { withEpisodeInfo(s.episodes, s.seasons, it, tmdb) } ?: s.episodes
                // No user override and no episode matched TMDB's seasons (or no match yet): the title probably
                // hit a different show with the same name, so try the next few candidates.
                // A .nfo or {tmdb-…} tag names the show exactly: trust it over any search.
                val hintId = if (o == null && meta == null) s.episodes.firstNotNullOfOrNull { if (coverage.retainedSource(it.file) == null) exactTmdbId(it.file, isTv = true) else null } else null
                if (hintId != null) {
                    val m = runCatching { tmdb.showById(hintId) }.getOrNull()
                    if (m != null) {
                        meta = m
                        episodes = withEpisodeInfo(s.episodes.map(MetadataMerge::clearEpisodeInfo), s.seasons, m, tmdb)
                    }
                }
                if (hintId == null && o == null && (meta == null || (meta.tmdbId > 0 && matchedEpisodes(episodes) == 0))) {
                    val candidates = runCatching { tmdb.showCandidates(s.title, s.year) }.getOrElse { if (it is TmdbAuthException) throw it else emptyList() }
                    val scored = candidates.map { m -> m to withEpisodeInfo(s.episodes.map(MetadataMerge::clearEpisodeInfo), s.seasons, m, tmdb) }
                    val best = scored.maxByOrNull { matchedEpisodes(it.second) } ?: (null to s.episodes)
                    if (best.first != null) { meta = best.first; episodes = best.second }
                }
                shows[i] = s.copy(meta = (meta ?: Meta(tmdbId = 0)).withUserArt(o), episodes = episodes)
            }
            // Details pass: runtime, certificate, cast, trailer and collection for anything matched but not yet detailed.
            val needDetails = movies.indices.filter { movies[it].meta?.let { m -> m.tmdbId > 0 && !m.extrasLoaded } == true }
            needDetails.forEachIndexed { n, i ->
                coroutineContext.ensureActive()
                guard()
                progress(ScanState.Scanning("Fetching details", n + 1, needDetails.size))
                val m = movies[i].meta!!
                runCatching { tmdb.extras(m, isShow = false) }
                    .onSuccess { movies[i] = movies[i].copy(meta = it.copy(userPoster = m.userPoster, userBackdrop = m.userBackdrop)) }
                    .onFailure { if (it is TmdbAuthException) throw it }
                if ((n + 1) % 25 == 0) { guard(); publishScan(lib.copy(movies = movies.toList(), shows = shows.toList()), editBaseline, guard) }
            }
            // Shows too: kids profiles need their TV rating, and Details reads cast and creator from here.
            val showDetails = shows.indices.filter { shows[it].meta?.let { m -> m.tmdbId > 0 && !m.extrasLoaded } == true }
            showDetails.forEach { i ->
                coroutineContext.ensureActive()
                guard()
                val m = shows[i].meta!!
                runCatching { tmdb.extras(m, isShow = true) }
                    .onSuccess { shows[i] = shows[i].copy(meta = it.copy(userPoster = m.userPoster, userBackdrop = m.userBackdrop)) }
                    .onFailure { if (it is TmdbAuthException) throw it }
            }
        } catch (e: TmdbAuthException) {
            warnings += "TMDB rejected the API key; library kept without new posters."
        }
        if (total > 0) Log.i(TAG, "metadata pass touched $done of $total titles")
        return lib.copy(movies = movies.toList(), shows = shows.toList())
    }

    private val nfoCache = HashMap<String, NfoParser.Hint?>()

    /** TMDB id from a {tmdb-…} tag in the path, else from the .nfo next to it (read once per scan). */
    private fun exactTmdbId(f: VideoFile, isTv: Boolean): Int? {
        val src = settings.current.sources.firstOrNull { it.id == f.sourceId }
        val relPath = src?.path?.trim('/')?.let { root -> if (root.isEmpty()) f.path else f.path.removePrefix(root).trimStart('/') } ?: f.path
        // For TV only the show folder counts (a tag on an episode file would name the episode).
        val tagged = NfoParser.tmdbIdFromPath(if (isTv) relPath.substringBefore('/') else relPath)
        if (tagged != null) return tagged
        val nfo = f.nfo ?: return null
        val cacheKey = "${f.host}/${f.share}/$nfo"
        val cached = synchronized(nfoCache) { nfoCache.containsKey(cacheKey) to nfoCache[cacheKey] }
        if (cached.first) return cached.second?.tmdbId
        val hint = runCatching {
            NfoParser.parse(fs.readAll(f.host, f.share, nfo).decodeToString())
        }.getOrNull().also { synchronized(nfoCache) { nfoCache[cacheKey] = it } }
        return hint?.tmdbId
    }

    /** Episodes that got a name or summary from TMDB: a quick check that the show match is right. */
    private fun matchedEpisodes(episodes: List<Episode>): Int = episodes.count { !it.overview.isNullOrBlank() || it.still != null }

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
        if (o == null || o.tmdbId != tmdbId) this else copy(userPoster = o.userPoster, userBackdrop = o.userBackdrop)

    /** Must run under this repository's monitor. Remap overlays must carry the same metadata. */
    @Synchronized
    private fun replaceMetadata(updated: Title) {
        val lib = _library.value
        remaps.replaceAll { _, r -> if (r.movie.id == updated.id && updated is Movie)
            r.copy(movie = MetadataMerge.apply(r.movie, updated) as Movie) else r }
        showRemaps.replaceAll { _, r -> if (r.show.id == updated.id && updated is Show)
            r.copy(show = MetadataMerge.apply(r.show, updated) as Show) else r }
        publish(lib.copy(
            movies = lib.movies.map { if (it.id == updated.id && updated is Movie) MetadataMerge.apply(it, updated) as Movie else it },
            shows = lib.shows.map { if (it.id == updated.id && updated is Show) MetadataMerge.apply(it, updated) as Show else it },
        ))
    }

    /** Fetch runtime/cast/etc. without holding the publication monitor during the network call. */
    suspend fun loadExtras(titleId: String) = withContext(Dispatchers.IO) {
        val t = _library.value.find(titleId) ?: return@withContext
        val meta = t.meta ?: return@withContext
        if ((meta.extrasLoaded && (meta.people.isNotEmpty() || meta.cast.isEmpty())) || meta.tmdbId <= 0) return@withContext
        val tmdb = tmdbClient() ?: return@withContext
        val full = runCatching { tmdb.extras(meta, t is Show) }.getOrElse { Log.w(TAG, "extras failed", it); return@withContext }
        synchronized(this@LibraryRepository) {
            val cur = _library.value.find(titleId) ?: return@synchronized
            if ((cur is Show) != (t is Show)) return@synchronized
            val latest = cur.meta ?: return@synchronized
            val merged = MetadataMerge.details(latest, full) ?: return@synchronized
            when (cur) {
                is Movie -> replaceMetadata(cur.copy(meta = merged))
                is Show -> replaceMetadata(cur.copy(meta = merged))
            }
        }
    }

    suspend fun artworkChoices(titleId: String): Pair<List<String>, List<String>> = withContext(Dispatchers.IO) {
        val t = _library.value.find(titleId) ?: throw IllegalStateException("Title no longer in the library")
        val id = t.meta?.tmdbId?.takeIf { it > 0 } ?: throw IllegalStateException("Match it on TMDB first to choose artwork")
        val tmdb = tmdbClient() ?: throw IllegalStateException("Add a TMDB API key in Settings first")
        tmdb.images(id, t is Show)
    }

    /** Saves the user's artwork choice (null keeps the current one) across rescans. */
    @Synchronized
    fun setArtwork(titleId: String, poster: String?, backdrop: String?, expectedTmdbId: Int? = null) {
        val t = _library.value.find(titleId) ?: run {
            if (expectedTmdbId != null) error("Title no longer in the library")
            return
        }
        check(expectedTmdbId == null || t.meta?.tmdbId == expectedTmdbId) {
            "The match changed while choosing artwork. Reopen Fix Info and choose artwork again."
        }
        if (poster == null && backdrop == null) return
        val meta = (t.meta ?: Meta(tmdbId = 0)).let { m -> m.copy(userPoster = poster ?: m.userPoster, userBackdrop = backdrop ?: m.userBackdrop) }
        val o = overrides[titleId]?.takeIf { it.tmdbId == meta.tmdbId }
            ?: MatchOverride(meta.tmdbId, t.displayTitle, t.displayYear)
        saveOverride(titleId, o.copy(userPoster = meta.userPoster, userBackdrop = meta.userBackdrop))
        metadataEdits.changed(titleId)
        when (t) {
            is Movie -> replaceMetadata(t.copy(meta = meta))
            is Show -> replaceMetadata(t.copy(meta = meta))
        }
    }

    fun tmdbClient(): Tmdb? = settings.current.tmdbKey.trim().takeIf { it.isNotEmpty() }?.let { Tmdb(http, it) }

    /**
     * Fetch the selected match first. Commit only the newest request, onto the current inventory,
     * so a slow network response cannot restore an earlier library or discard new episodes.
     */
    suspend fun applyMatch(titleId: String, tmdbId: Int, title: String, year: Int?): Title = withContext(Dispatchers.IO) {
        val (current, ticket) = synchronized(this@LibraryRepository) {
            val t = _library.value.find(titleId) ?: throw IllegalStateException("Title no longer in the library")
            t to metadataEdits.beginMatch(titleId)
        }
        try {
            val tmdb = tmdbClient()
            val meta: Meta = when {
                tmdbId == 0 -> Meta(tmdbId = 0, tmdbTitle = title, year = year)
                tmdb == null -> throw IllegalStateException("Add a TMDB API key in Settings first")
                current is Show -> tmdb.showById(tmdbId)
                else -> tmdb.movieById(tmdbId)
            }
            val updated: Title = when (current) {
                is Movie -> current.copy(title = meta.tmdbTitle ?: title, year = meta.year ?: year, meta = meta)
                is Show -> {
                    val episodes = if (current.meta?.tmdbId == tmdbId) current.episodes else current.episodes.map(MetadataMerge::clearEpisodeInfo)
                    current.copy(title = meta.tmdbTitle ?: title, year = meta.year ?: year, meta = meta,
                        episodes = if (tmdb != null && tmdbId > 0) withEpisodeInfo(episodes, current.seasons, meta, tmdb) else episodes)
                }
            }
            coroutineContext.ensureActive()
            synchronized(this@LibraryRepository) {
                check(metadataEdits.isCurrent(titleId, ticket)) { "A newer match was requested. Please reopen Fix Info." }
                val latest = _library.value.find(titleId) ?: error("Title no longer in the library")
                check((latest is Show) == (current is Show)) { "Title changed while matching. Please reopen Fix Info." }
                // Reselecting the same TMDB entry keeps custom art and any details loaded while
                // the request was running. A different match intentionally clears old artwork.
                val previousMeta = latest.meta?.takeIf { tmdbId > 0 && it.tmdbId == tmdbId }
                val chosen = if (previousMeta != null) {
                    val base = meta.copy(userPoster = previousMeta.userPoster, userBackdrop = previousMeta.userBackdrop)
                    if (previousMeta.extrasLoaded && !base.extrasLoaded) MetadataMerge.details(base, previousMeta) ?: base else base
                } else meta
                val selected = when (updated) {
                    is Movie -> updated.copy(meta = chosen)
                    is Show -> updated.copy(meta = chosen)
                }
                saveOverride(titleId, MatchOverride(tmdbId, chosen.tmdbTitle ?: title, chosen.year ?: year, chosen.userPoster, chosen.userBackdrop))
                metadataEdits.changed(titleId)
                val merged = MetadataMerge.apply(latest, selected)
                replaceMetadata(merged)
                _library.value.find(titleId) ?: merged
            }
        } finally {
            metadataEdits.finishMatch(titleId, ticket)
        }
    }

    private fun Library.video(fileKey: String): VideoFile? =
        movies.firstNotNullOfOrNull { m -> m.allFiles.firstOrNull { it.key == fileKey } }
            ?: shows.firstNotNullOfOrNull { s -> s.episodes.firstOrNull { it.file.key == fileKey }?.file }

    /** Only changes subtitle paths on the exact video; keep other edits, editions and episodes. */
    @Synchronized
    private fun publishSubtitlePaths(file: VideoFile, paths: List<String>): List<String> {
        val lib = _library.value
        val latest = lib.video(file.key)?.takeIf { it.host == file.host && it.share == file.share && it.path == file.path }
            ?: throw IllegalStateException("Video changed while refreshing subtitles")
        if (latest.subtitles == paths) return paths
        val updated = latest.copy(subtitles = paths)
        fun movie(m: Movie): Movie = when {
            m.file.key == file.key -> m.copy(file = updated)
            m.versions.any { it.key == file.key } -> m.copy(versions = m.versions.map { if (it.key == file.key) updated else it })
            else -> m
        }
        fun show(s: Show): Show = if (s.episodes.any { it.file.key == file.key })
            s.copy(episodes = s.episodes.map { if (it.file.key == file.key) it.copy(file = updated) else it }) else s
        // Renames are overlaid by publish(); keep their copies current too.
        remaps.replaceAll { _, r -> r.copy(movie = movie(r.movie)) }
        showRemaps.replaceAll { _, r -> r.copy(show = show(r.show)) }
        publish(lib.copy(movies = lib.movies.map(::movie), shows = lib.shows.map(::show)))
        // The next incremental scan must not reintroduce the pre-download subtitle list.
        sourceCache.entries.forEach { entry ->
            if (entry.key.id == file.sourceId) entry.setValue(entry.value.map { (src, f) ->
                src to if (f.key == file.key) f.copy(subtitles = paths) else f
            })
        }
        return paths
    }

    /** Re-read only this video's folder, not metadata or the rest of the library. A failed listing
     * leaves the previous record intact. Serialize with scans and other subtitle writes. */
    suspend fun refreshSubtitles(fileKey: String): List<String> = withContext(Dispatchers.IO) {
        scanLock.withLock {
            val file = _library.value.video(fileKey) ?: error("Video no longer in the library")
            val dir = file.path.substringBeforeLast('/', "")
            val entries = fs.list(file.host, file.share, dir)
            val nested = if (SubtitleDiscovery.isSingleVideo(entries)) entries
                .filter { it.isDirectory && it.name.lowercase() in SubtitleDiscovery.directories }
                .flatMap { folder ->
                    val path = if (dir.isEmpty()) folder.name else "$dir/${folder.name}"
                    fs.list(file.host, file.share, path)
                        .filter { !it.isDirectory && FilenameParser.isSubtitle(it.name) }
                        .map { "${folder.name}/${it.name}" }
                } else emptyList()
            publishSubtitlePaths(file, SubtitleDiscovery.paths(file.path, entries, nested))
        }
    }

    /** Saves a downloaded subtitle next to the video and publishes the exact new path. */
    suspend fun addSubtitle(fileKey: String, language: String, bytes: ByteArray): String = withContext(Dispatchers.IO) {
        scanLock.withLock {
            val file = _library.value.video(fileKey) ?: error("Video no longer in the library")
            fs.requireNas(file.host, "Saving downloaded subtitles")
            require(bytes.isNotEmpty()) { "Downloaded subtitle is empty" }
            val stem = file.path.substringBeforeLast('.')
            val lang = language.lowercase().filter { it.isLetter() }.take(3).ifEmpty { "und" }
            var path = "$stem.$lang.srt"
            var n = 2
            while (pool.exists(file.host, file.share, path)) path = "$stem.$lang.${n++}.srt"
            pool.writeAtomically(file.host, file.share, path, bytes)
            val latest = _library.value.video(fileKey) ?: error("Video no longer in the library")
            publishSubtitlePaths(file, (latest.subtitles + path).distinct())
            path
        }
    }

    /** Width × height of a NAS image from its first 64 KB, or null if it can't be read. */
    fun imageSize(uri: String): Pair<Int, Int>? = runCatching {
        val p = com.ronimus.marquee.smb.SmbUri.parse(android.net.Uri.parse(uri))
        if (p.host == com.ronimus.marquee.smb.LocalFs.HOST) return null
        val bytes = pool.readFile(p.host, p.share, p.path) { f ->
            val buf = ByteArray(64 * 1024)
            val n = f.read(buf, 0L)
            if (n <= 0) ByteArray(0) else buf.copyOf(n)
        }
        ImageSize.read(bytes)
    }.getOrNull()

    /**
     * Everything Delete would remove, as paths within the share; folders end with "/" and come after
     * their contents (deepest first). A film in a folder of its own loses the whole folder (extras,
     * Subs/, artwork, leftovers and all); a film sharing a folder with other titles loses only its
     * own files (same-name subtitles, artwork, .nfo, Archos files). Every version is included.
     */
    suspend fun filesToDelete(movie: Movie): List<String> = withContext(Dispatchers.IO) {
        val f = movie.file
        fs.requireNas(f.host, "Deleting files")
        val out = LinkedHashSet<String>()
        val folders = mutableListOf<String>()
        for (v in movie.allFiles.filter { it.host == f.host && it.share == f.share }) {
            if (out.contains(v.path)) continue
            val dir = v.path.substringBeforeLast('/', "")
            if (ownFolderOf(movie, v) && folders.none { dir == it || dir.startsWith("$it/") }) {
                folders += dir
                walkForDelete(f.host, f.share, dir, out)
            } else out += companionsForDelete(f.host, f.share, v)
        }
        // Files first, then folders deepest first, so each folder is empty when its turn comes.
        out.filterNot { it.endsWith("/") } + out.filter { it.endsWith("/") }.sortedByDescending { it.count { c -> c == '/' } }
    }

    /** The video's folder holds only this film (any of its versions/extras), and isn't the source folder. */
    private fun ownFolderOf(movie: Movie, v: VideoFile): Boolean {
        val dir = v.path.substringBeforeLast('/', "")
        val root = settings.current.sources.firstOrNull { it.id == v.sourceId }?.path?.trim('/') ?: return false
        if (dir.isEmpty() || dir.equals(root, ignoreCase = true)) return false
        val prefix = "$dir/".lowercase()
        val mine = movie.allFiles.map { it.key }.toSet()
        fun under(o: VideoFile) = o.host == v.host && o.share == v.share && o.key !in mine && o.path.lowercase().startsWith(prefix)
        val lib = _library.value
        return lib.movies.none { m -> m.id != movie.id && m.allFiles.any(::under) } && lib.shows.none { s -> s.episodes.any { under(it.file) } }
    }

    private fun walkForDelete(host: String, share: String, dir: String, out: MutableSet<String>, depth: Int = 0) {
        check(depth < 8) { "folder nesting too deep" }
        for (e in pool.list(host, share, dir)) {
            val p = "$dir/${e.name}"
            if (e.isDirectory) walkForDelete(host, share, p, out, depth + 1) else out += p
        }
        out += "$dir/"
    }

    /** A video in a shared folder: it plus its same-name sidecars (subtitles, artwork, .nfo, Archos files). */
    private fun companionsForDelete(host: String, share: String, v: VideoFile): List<String> {
        val dir = v.path.substringBeforeLast('/', "")
        val stem = v.fileName.substringBeforeLast('.')
        val names = pool.list(host, share, dir).filter { !it.isDirectory }.map { it.name }
        fun matches(name: String, st: String) = name.startsWith(st, ignoreCase = true) && (name.length == st.length || name[st.length] in ".-_")
        // A longer video stem claims its own sidecars ("Heat.Directors.Cut.en.srt" belongs to that version).
        val longer = names.filter { FilenameParser.isVideo(it) }.map { it.substringBeforeLast('.') }.filter { it.length > stem.length }
        val sidecarExt = setOf("jpg", "jpeg", "png", "webp", "svg", "nfo", "idx", "sub", "tbn", "xml")
        val companions = names.filter { name ->
            val bare = name.removePrefix(".") // Archos: ".<video>.archos.resume.xml"
            name != v.fileName && (matches(name, stem) || (name.startsWith(".") && matches(bare, stem))) && longer.none { matches(bare, it) } &&
                !FilenameParser.isVideo(name) && (FilenameParser.isSubtitle(name) || FilenameParser.extension(name).lowercase() in sidecarExt)
        }
        return listOf(v.path) + companions.map { if (dir.isEmpty()) it else "$dir/$it" }
    }

    /**
     * Deletes the confirmed files, then the confirmed folders (rmdir refuses one that isn't empty, so
     * nothing unlisted can go). Removes the film from the library; versions not deleted stay.
     */
    suspend fun deleteMovie(movie: Movie, paths: List<String>) = withContext(Dispatchers.IO) {
        restoreLock.withLock {
        val f = movie.file
        val files = paths.filterNot { it.endsWith("/") }.distinct()
        check(files.isNotEmpty()) { "No files selected" }
        // Revalidate the preview before making any changes.
        check(filesToDelete(movie).filterNot { it.endsWith("/") }.toSet() == files.toSet()) {
            "Folder contents changed; close and reopen the preview"
        }
        val batch = ".marquee/trash/${java.util.UUID.randomUUID()}"
        val moves = TrashPlan.moves(batch, files)
        pool.mkdir(f.host, f.share, ".marquee")
        pool.mkdir(f.host, f.share, ".marquee/trash")
        pool.mkdir(f.host, f.share, batch)
        // Write the complete recovery map before moving anything. No file is permanently deleted.
        pool.writeAtomically(f.host, f.share, "$batch/restore.txt", TrashPlan.manifest(movie.displayTitle, moves).encodeToByteArray())
        val moved = mutableSetOf<String>()
        var failure: Exception? = null
        for (move in moves) {
            try {
                coroutineContext.ensureActive()
                pool.rename(f.host, f.share, move.from, move.to)
                moved += move.from
            } catch (e: Exception) {
                failure = e
                break
            }
        }
        val gone = movie.allFiles.filter { v -> v.host == f.host && v.share == f.share && v.path in moved }
        if (gone.isNotEmpty()) {
            synchronized(this@LibraryRepository) {
                gone.forEach { deletedKeys[it.key] = System.currentTimeMillis() }
                val goneKeys = gone.map { it.key }.toSet()
                val lib = _library.value
                // Keep current editions that weren't moved, including ones found after the dialog opened.
                publish(lib.copy(movies = lib.movies.mapNotNull { m ->
                    val left = m.allFiles.filterNot { it.key in goneKeys }
                    left.firstOrNull()?.let { next -> m.copy(file = next, versions = left.drop(1)) }
                }))
            }
        }
        failure?.let {
            if (it is CancellationException) throw it
            throw IllegalStateException("Move interrupted. Check recovery map at $batch/restore.txt before retrying.", it)
        }
        }
    }

    data class TrashEntry(val host: String, val share: String, val batch: String, val title: String, val remaining: Int)
    data class TrashListing(val entries: List<TrashEntry>, val errors: List<String>)
    private val restoreLock = Mutex()

    suspend fun listTrash(): TrashListing = withContext(Dispatchers.IO) {
        val entries = mutableListOf<TrashEntry>()
        val errors = mutableListOf<String>()
        for (src in settings.current.sources.filter { it.type == com.ronimus.marquee.model.SourceType.SMB }.distinctBy { it.host to it.share }) {
            try {
                if (!pool.folderExists(src.host, src.share, ".marquee/trash")) continue
                for (folder in pool.list(src.host, src.share, ".marquee/trash").filter { it.isDirectory }) {
                    coroutineContext.ensureActive()
                    val batch = ".marquee/trash/${folder.name}"
                    try {
                        TrashPlan.validateBatch(batch)
                        val recovery = TrashPlan.parse(batch, pool.readAll(src.host, src.share, "$batch/restore.txt").decodeToString())
                        val names = pool.list(src.host, src.share, batch).filterNot { it.isDirectory }.map { it.name }.toSet()
                        val count = recovery.moves.count { it.to.substringAfterLast('/') in names }
                        if (count > 0) entries += TrashEntry(src.host, src.share, batch, recovery.title, count)
                    } catch (e: CancellationException) { throw e } catch (e: Exception) {
                        errors += "${src.share}/${folder.name}: ${e.message ?: "Unreadable recovery map"}"
                    }
                }
            } catch (e: CancellationException) { throw e } catch (e: Exception) {
                errors += "${src.host}/${src.share}: ${e.message ?: "Unavailable"}"
            }
        }
        TrashListing(entries.sortedBy { it.title.lowercase() }, errors)
    }

    suspend fun restoreTrash(entry: TrashEntry): Int = withContext(Dispatchers.IO) {
        restoreLock.withLock {
            scanLock.withLock {
            val roots = settings.current.sources.filter { it.type == com.ronimus.marquee.model.SourceType.SMB && it.host == entry.host && it.share == entry.share }.map { it.path }
            check(roots.isNotEmpty()) { "NAS source removed" }
            TrashPlan.validateBatch(entry.batch)
            val recovery = TrashPlan.parse(entry.batch, pool.readAll(entry.host, entry.share, "${entry.batch}/restore.txt").decodeToString())
            check(recovery.moves.all { TrashPlan.insideRoots(it.from, roots) }) { "Recovery map points outside configured media folders" }
            val pending = recovery.moves.filter { pool.exists(entry.host, entry.share, it.to) }
            // Preflight the whole batch; never overwrite a recreated original.
            for (move in pending) {
                check(!pool.exists(entry.host, entry.share, move.from) && !pool.folderExists(entry.host, entry.share, move.from)) { "Original already exists: ${move.from}" }
                val parent = move.from.substringBeforeLast('/', "")
                check(parent.isEmpty() || pool.folderExists(entry.host, entry.share, parent)) { "Original folder missing: $parent" }
            }
            var restored = 0
            try {
                for (move in pending) {
                    coroutineContext.ensureActive()
                    pool.rename(entry.host, entry.share, move.to, move.from)
                    deletedKeys.remove("${entry.share}/${move.from}".lowercase())
                    restored++
                }
            } catch (e: CancellationException) { throw e } catch (e: Exception) {
                throw IllegalStateException("Restored $restored files; remaining files and recovery map retained. ${e.message}", e)
            }
            restored
            }
        }
    }

    // --- .nfo files: the match saved next to the video, so every device and other apps agree.

    sealed interface NfoOutcome {
        data class Written(val path: String) : NfoOutcome
        data object Unchanged : NfoOutcome
        data class Skipped(val reason: String) : NfoOutcome
    }

    data class NfoReport(val written: Int, val unchanged: Int, val skipped: List<String>, val failed: List<String>)

    /** After Fix Info: the user confirmed this match, so write or update its .nfo whatever the confidence rule says. */
    suspend fun writeNfo(titleId: String): NfoOutcome = withContext(Dispatchers.IO) {
        val t = _library.value.find(titleId) ?: return@withContext NfoOutcome.Skipped("title no longer in the library")
        writeNfoFor(t)
    }

    /** For callers already on an IO thread. */
    fun writeNfoBlocking(titleId: String): NfoOutcome {
        val t = _library.value.find(titleId) ?: return NfoOutcome.Skipped("title no longer in the library")
        return writeNfoFor(t)
    }

    /**
     * Writes .nfo files for titles that have none, but only where the match is certain: chosen with
     * Fix Info, named by a {tmdb-…} tag, or a search hit whose title and year equal the file name's
     * (shows: same name and most episodes found on TMDB). Everything else is listed as skipped.
     */
    suspend fun writeNfos(lib: Library = _library.value, onProgress: (Int, Int) -> Unit = { _, _ -> }): NfoReport = withContext(Dispatchers.IO) {
        val titles: List<Title> = (lib.movies.filter { it.file.nfo == null } + lib.shows.filter { s -> s.episodes.isNotEmpty() && s.episodes.none { it.file.nfo != null } })
            .filter { it.file().host != com.ronimus.marquee.smb.LocalFs.HOST && (it.meta?.tmdbId ?: 0) > 0 }
        var written = 0; var unchanged = 0
        val skipped = mutableListOf<String>(); val failed = mutableListOf<String>()
        titles.forEachIndexed { i, t ->
            coroutineContext.ensureActive()
            onProgress(i + 1, titles.size)
            if (!confident(t)) { skipped += t.displayTitle; return@forEachIndexed }
            try {
                when (val r = writeNfoFor(t)) {
                    is NfoOutcome.Written -> written++
                    NfoOutcome.Unchanged -> unchanged++
                    is NfoOutcome.Skipped -> skipped += "${t.displayTitle} (${r.reason})"
                }
            } catch (e: Exception) {
                Log.w(TAG, "nfo write failed for ${t.id}", e)
                failed += "${t.displayTitle}: ${e.message ?: e.javaClass.simpleName}"
                // A read-only share fails every file the same way; stop rather than hammer it 800 times.
                if (failed.size >= 5 && written == 0) return@withContext NfoReport(written, unchanged, skipped, failed)
            }
        }
        NfoReport(written, unchanged, skipped, failed)
    }

    private fun Title.file(): VideoFile = when (this) { is Movie -> file; is Show -> episodes.first().file }

    /**
     * Two titles that confidently match the same TMDB film (file names carrying different years, e.g.
     * a 2019 and a 2020 copy) become one title with versions. Doubtful matches are never merged, so a
     * wrong match can't swallow another film.
     */
    private fun mergeSameFilm(lib: Library, edited: Set<String>): Library {
        val groups = lib.movies.filter { (it.meta?.tmdbId ?: 0) > 0 && confident(it) }
            .groupBy { it.meta!!.tmdbId }.values.filter { it.size > 1 }
        if (groups.isEmpty()) return lib
        val drop = mutableSetOf<String>()
        val replace = mutableMapOf<String, Movie>()
        for (ms in groups) {
            // Prefer the user's explicit choice rather than dropping its artwork/identity
            // when a second filename for the same film is discovered.
            val keep = ms.firstOrNull { it.id in edited }
                ?: ms.firstOrNull { overrides[it.id]?.tmdbId == it.meta?.tmdbId }
                ?: ms.firstOrNull { it.year == it.meta?.year } ?: ms.first()
            val all = ms.flatMap { it.allFiles }.distinctBy { it.key }
                .sortedWith(compareBy<VideoFile> { it.edition != null }.thenByDescending { it.size })
            replace[keep.id] = keep.copy(file = all.first(), versions = all.drop(1))
            ms.filter { it.id != keep.id }.forEach { drop += it.id }
        }
        return lib.copy(movies = lib.movies.filterNot { it.id in drop }.map { replace[it.id] ?: it })
    }

    fun isConfidentMatch(t: Title): Boolean = confident(t)

    private fun confident(t: Title): Boolean {
        val m = t.meta ?: return false
        if ((overrides[t.id]?.tmdbId ?: 0) > 0) return true
        return when (t) {
            is Movie -> NfoParser.tmdbIdFromPath(t.file.path) == m.tmdbId || NfoWriter.sameTitle(t.title, t.year, m.tmdbTitle, m.year)
            is Show -> t.episodes.any { NfoParser.tmdbIdFromPath(it.file.path) == m.tmdbId } || run {
                val matched = matchedEpisodes(t.episodes)
                matched > 0 && matched * 5 >= t.episodes.size * 4 && NfoWriter.sameName(t.title, m.tmdbTitle)
            }
        }
    }

    /** The show's folder, unless it is the source folder itself or also holds another show (a shared "TV" folder). */
    private fun showOwnFolder(show: Show): String? {
        val dir = NfoWriter.showFolder(show.episodes.map { it.file.path }) ?: return null
        val f = show.episodes.first().file
        val root = settings.current.sources.firstOrNull { it.id == f.sourceId }?.path?.trim('/') ?: return null
        if (dir.equals(root, ignoreCase = true)) return null
        val prefix = "$dir/".lowercase()
        val shared = _library.value.shows.any { o -> o.id != show.id && o.episodes.any { it.file.host == f.host && it.file.share == f.share && it.file.path.lowercase().startsWith(prefix) } } ||
            _library.value.movies.any { it.file.host == f.host && it.file.share == f.share && it.file.path.lowercase().startsWith(prefix) }
        return if (shared) null else dir
    }

    private val nfoWriteLock = Any()

    private fun sameFile(a: VideoFile, b: VideoFile): Boolean =
        a.sourceId == b.sourceId && a.host.equals(b.host, true) && a.share.equals(b.share, true) && a.path == b.path

    /** Serialize .nfo updates; stale requests cannot overwrite a later match's on-disk record. */
    private fun writeNfoFor(requested: Title): NfoOutcome = synchronized(nfoWriteLock) {
        val t = _library.value.find(requested.id) ?: return@synchronized NfoOutcome.Skipped("title no longer in the library")
        if (t.meta?.tmdbId != requested.meta?.tmdbId || (t is Show) != (requested is Show) ||
            !sameFile(t.file(), requested.file())) return@synchronized NfoOutcome.Skipped("title changed before .nfo write")
        writeCurrentNfo(t)
    }

    private fun writeCurrentNfo(t: Title): NfoOutcome {
        val m = t.meta
        if (m == null || m.tmdbId <= 0) return NfoOutcome.Skipped("no TMDB match to save")
        val f = t.file()
        if (f.host == com.ronimus.marquee.smb.LocalFs.HOST) return NfoOutcome.Skipped(".nfo files are saved on NAS folders only")
        val title = m.tmdbTitle ?: t.title
        val year = m.year ?: t.year
        val (path, isShow) = when (t) {
            is Movie -> (f.nfo?.takeIf { pool.exists(f.host, f.share, it) } ?: (f.path.substringBeforeLast('.') + ".nfo")) to false
            is Show -> (t.episodes.filter { it.file.host.equals(f.host, true) && it.file.share.equals(f.share, true) }
                .firstNotNullOfOrNull { e -> e.file.nfo?.takeIf { it.substringAfterLast('/').equals("tvshow.nfo", true) } }
                ?: showOwnFolder(t)?.let { "$it/tvshow.nfo" }
                ?: return NfoOutcome.Skipped("episodes aren't in a folder of their own")) to true
        }
        val existing = if (pool.exists(f.host, f.share, path)) pool.readAll(f.host, f.share, path).decodeToString() else null
        val text = if (existing == null) NfoWriter.build(isShow, title, year, m.tmdbId) else when (val r = NfoWriter.merge(existing, isShow, title, year, m.tmdbId)) {
            is NfoWriter.Result.Write -> r.text
            NfoWriter.Result.Unchanged -> return NfoOutcome.Unchanged
            is NfoWriter.Result.Skip -> return NfoOutcome.Skipped("existing ${path.substringAfterLast('/')} ${r.reason}; left alone")
        }
        val beforeWrite = _library.value.find(t.id)
        if (beforeWrite == null || beforeWrite.meta?.tmdbId != m.tmdbId || !sameFile(beforeWrite.file(), f))
            return NfoOutcome.Skipped("title changed before .nfo write")
        pool.writeAtomically(f.host, f.share, path, text.encodeToByteArray())
        synchronized(nfoCache) { nfoCache.remove("${f.host}/${f.share}/$path") }
        // Publish only the newly written sidecar path, never a title snapshot captured before IO.
        synchronized(this) {
            val lib = _library.value
            val current = lib.find(t.id)
            if (current != null && current.meta?.tmdbId == m.tmdbId && sameFile(current.file(), f)) {
                fun movie(v: Movie): Movie = if (v.id != t.id) v else v.copy(
                    file = v.file.let { if (sameFile(it, f)) it.copy(nfo = path) else it },
                    versions = v.versions.map { if (sameFile(it, f)) it.copy(nfo = path) else it })
                val parent = path.substringBeforeLast('/', "")
                fun show(v: Show): Show = if (v.id != t.id) v else v.copy(episodes = v.episodes.map { e ->
                    val file = e.file
                    if (file.host.equals(f.host, true) && file.share.equals(f.share, true) &&
                        (parent.isEmpty() || file.path.startsWith("$parent/", true))) e.copy(file = file.copy(nfo = path)) else e
                })
                remaps.replaceAll { _, r -> r.copy(movie = movie(r.movie)) }
                showRemaps.replaceAll { _, r -> r.copy(show = show(r.show)) }
                publish(when (t) {
                    is Movie -> lib.copy(movies = lib.movies.map(::movie))
                    is Show -> lib.copy(shows = lib.shows.map(::show))
                })
            }
        }
        return NfoOutcome.Written(path)
    }

    /**
     * Appends completed moves to `.marquee/rename-log.txt` on the media's share: a record of every
     * change Marquee made, for audits and for undoing by hand. Never fails the rename itself.
     */
    private fun logRenames(host: String, share: String, title: String, moves: List<FileMove>) {
        if (moves.isEmpty()) return
        try {
            val stamp = java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss", java.util.Locale.US).format(java.util.Date())
            val add = buildString {
                moves.forEach { m -> append(stamp).append('\t').append(title).append('\t').append(if (m.isFolder) "FOLDER" else "FILE")
                    .append('\t').append(m.from).append('\t').append(m.to).append('\n') }
            }
            synchronized(logLock) {
                val old = if (pool.exists(host, share, RENAME_LOG)) pool.readAll(host, share, RENAME_LOG).decodeToString() else "time\ttitle\tkind\tfrom\tto\n"
                pool.writeAtomically(host, share, RENAME_LOG, (old + add).encodeToByteArray())
            }
        } catch (e: Exception) {
            Log.w(TAG, "rename log write failed", e)
        }
    }
    private val logLock = Any()

    /**
     * Walks every NAS folder (deeper than a scan, every file), compares it with the library and writes
     * `.marquee/audit-<time>.txt` to the first NAS folder's share. Returns "share/path" of the report.
     */
    suspend fun writeAudit(appVersion: String, onProgress: (String) -> Unit): String = withContext(Dispatchers.IO) {
        val srcs = settings.current.sources.filter { it.type == com.ronimus.marquee.model.SourceType.SMB }
        val target = srcs.firstOrNull() ?: throw IllegalStateException("Add a NAS folder first")
        val lib = _library.value
        val titles = (lib.movies.map { m ->
            LibraryAudit.TitleInfo(m.displayTitle + (m.displayYear?.let { " ($it)" } ?: ""), false, m.meta?.tmdbId ?: 0, confident(m), m.file.nfo != null, m.allFiles.map { it.path }) to m.file
        } + lib.shows.filter { it.episodes.isNotEmpty() }.map { s ->
            LibraryAudit.TitleInfo(s.displayTitle + (s.displayYear?.let { " ($it)" } ?: ""), true, s.meta?.tmdbId ?: 0, confident(s), s.episodes.any { it.file.nfo != null }, s.episodes.map { it.file.path }) to s.episodes.first().file
        })
        val sources = srcs.map { src ->
            onProgress("Reading ${src.label}")
            val out = mutableListOf<LibraryAudit.Entry>()
            val error = try {
                fun walkAll(dir: String, depth: Int) {
                    if (depth > 12) return
                    for (e in pool.list(src.host, src.share, dir)) {
                        if (e.name.startsWith(".")) continue
                        val p = if (dir.isEmpty()) e.name else "$dir/${e.name}"
                        out += LibraryAudit.Entry(p, e.isDirectory, e.size)
                        if (e.isDirectory) walkAll(p, depth + 1)
                    }
                    if (out.size % 500 == 0) onProgress("Reading ${src.label}: ${out.size} items")
                }
                walkAll(src.path.trim('/'), 0)
                null
            } catch (e: Exception) { e.message ?: e.javaClass.simpleName }
            val mine = titles.filter { (_, f) -> f.host.equals(src.host, true) && f.share.equals(src.share, true) }.map { it.first }
            LibraryAudit.Source("${src.label}  (\\\\${src.host}\\${src.share}${if (src.path.isBlank()) "" else "\\" + src.path.replace('/', '\\')})", src.path.trim('/'), out, error) to mine
        }
        onProgress("Writing report")
        val now = java.util.Date()
        val header = listOf(
            "Marquee library audit — " + java.text.SimpleDateFormat("yyyy-MM-dd HH:mm", java.util.Locale.US).format(now),
            "App $appVersion · ${lib.movies.size} movies, ${lib.shows.size} shows in the library",
            "Paths are relative to each share. Rename history: .marquee/rename-log.txt on each share (moves from build 33 on).",
        )
        val text = sources.joinToString("") { (src, mine) -> LibraryAudit.report(emptyList(), listOf(src), mine) }
        val path = ".marquee/audit-" + java.text.SimpleDateFormat("yyyyMMdd-HHmm", java.util.Locale.US).format(now) + ".txt"
        pool.writeAtomically(target.host, target.share, path, (header.joinToString("\n") + "\n\n" + text).encodeToByteArray())
        "\\\\${target.host}\\${target.share}\\" + path.replace('/', '\\')
    }

    // --- Leftover files: Archos player files, .nfo files Marquee wrote whose video has moved on, empty folders.

    enum class LeftoverKind {
        ARCHOS, ORPHAN_NFO, EMPTY_FOLDER, STRAY_SUBTITLE,
        /** Thumbs.db, desktop.ini, .DS_Store, .sfv checksum lists: nothing reads them. */
        JUNK,
        /** "-logo.svg", "-poster.jpg" … whose film moved on without them: moved to the film. */
        STRAY_ARTWORK,
        /** A stray subtitle or artwork file identical to one already beside its film: deleted. */
        DUPLICATE,
        /** A stray subtitle or artwork file Marquee can't tie to one film: listed, left alone. */
        UNPLACED,
    }
    /** [target] is set for STRAY_SUBTITLE: where the subtitle goes, beside its film. */
    data class Leftover(val host: String, val share: String, val path: String, val kind: LeftoverKind, val target: String? = null)

    private val LANG_TAIL = Regex("""(?i)[._ -](eng|en|english)$""")

    /**
     * A subtitle left loose after its video moved ("Back.To.The.Future.Part2…YIFY.srt" in Movies/):
     * read its name like a film's and find the one film it certainly belongs to. Null if none, or if
     * that film's folder already has a subtitle by the name it would get.
     */
    private fun strayTarget(host: String, share: String, path: String): String? =
        (strayPlace(host, share, path) as? StrayPlace.MoveTo)?.target

    private sealed interface StrayPlace {
        data class MoveTo(val target: String) : StrayPlace
        data class SameAs(val existing: String) : StrayPlace
        data class Unplaced(val why: String) : StrayPlace
    }

    /**
     * Where a stray subtitle or artwork file belongs: next to the film its name points at
     * ("Red.2010.720p.BrRip.x264.YIFY.srt", "The.Fog.1980.2160p…-logo.svg"), named after that film's video.
     */
    private fun strayPlace(host: String, share: String, path: String, size: Long = -1): StrayPlace {
        val name = path.substringAfterLast('/')
        val ext = name.substringAfterLast('.')
        var stem = name.substringBeforeLast('.')
        // Artwork: "<video stem>-logo.svg" keeps its "-logo" suffix on the new name.
        val artSuffix = ART_SUFFIX.find(stem)?.value.orEmpty()
        stem = stem.removeSuffix(artSuffix)
        val english = artSuffix.isEmpty() && LANG_TAIL.containsMatchIn(stem)
        val p = FilenameParser.parse(path.substringBeforeLast('/', "") + "/" + LANG_TAIL.replace(stem, "") + ".mkv", preferEpisode = false)
        if (p.season != null) return StrayPlace.Unplaced("looks like an episode")
        val matches = _library.value.movies.filter { m ->
            m.file.host.equals(host, true) && m.file.share.equals(share, true) &&
                NfoWriter.sameTitle(p.title, p.year, m.displayTitle, m.displayYear)
        }
        val movie = when (matches.size) {
            0 -> return StrayPlace.Unplaced("no film in the library called \"${p.title}\"${p.year?.let { " ($it)" } ?: ""}")
            1 -> matches.single()
            else -> return StrayPlace.Unplaced("more than one film matches \"${p.title}\"")
        }
        val vStem = movie.file.path.substringBeforeLast('.')
        val target = "$vStem$artSuffix${if (english) ".en" else ""}.$ext"
        if (target.equals(path, true)) return StrayPlace.Unplaced("already beside its film")
        if (pool.exists(host, share, target)) {
            // Same size and same bytes: a leftover copy of what's already there.
            val same = runCatching {
                val dir = target.substringBeforeLast('/', "")
                val there = pool.list(host, share, dir).firstOrNull { it.name.equals(target.substringAfterLast('/'), true) }
                there != null && (size < 0 || there.size == size) && there.size < 8L * 1024 * 1024 &&
                    pool.readAll(host, share, target).contentEquals(pool.readAll(host, share, path))
            }.getOrDefault(false)
            return if (same) StrayPlace.SameAs(target) else StrayPlace.Unplaced("its film already has a different ${target.substringAfterLast('/')}")
        }
        return StrayPlace.MoveTo(target)
    }

    private fun isJunk(name: String): Boolean {
        val n = name.lowercase()
        return n == "thumbs.db" || n == "desktop.ini" || n == ".ds_store" || n.endsWith(".sfv") || (n.startsWith("._") && n.length > 2)
    }

    private fun isArchosLeftover(name: String): Boolean {
        val n = name.lowercase()
        return n.endsWith(".archos.nfo") || n.endsWith(".archos.resume.xml") || ARCHOS_ART.matches(n)
    }

    /** A .nfo Marquee wrote (marker inside) with no video of that name beside it. */
    private fun isOrphanMarqueeNfo(host: String, share: String, path: String, siblings: List<String>): Boolean {
        val name = path.substringAfterLast('/')
        if (!name.endsWith(".nfo", true) || name.equals("tvshow.nfo", true) || name.equals("movie.nfo", true) || isArchosLeftover(name)) return false
        val stem = name.substringBeforeLast('.').lowercase()
        if (siblings.any { FilenameParser.isVideo(it) && it.substringBeforeLast('.').lowercase() == stem }) return false
        val text = runCatching { pool.readAll(host, share, path) }.getOrNull()?.takeIf { it.size < 64 * 1024 }?.decodeToString() ?: return false
        return text.contains(NfoWriter.MARKER)
    }

    /** Every leftover on the NAS folders. Read-only. */
    suspend fun findLeftovers(onProgress: (Int) -> Unit): List<Leftover> = withContext(Dispatchers.IO) {
        val out = mutableListOf<Leftover>()
        var seen = 0
        for (src in settings.current.sources.filter { it.type == com.ronimus.marquee.model.SourceType.SMB }.distinctBy { "${it.host}|${it.share}|${it.path}" }) {
            val root = src.path.trim('/')
            fun walkAll(dir: String, depth: Int) {
                if (depth > 12) return
                val all = pool.list(src.host, src.share, dir).filter { !it.name.equals("\$RECYCLE.BIN", true) && !it.name.equals("System Volume Information", true) }
                // Hidden folders (.marquee, @eaDir…) are skipped; hidden files only count when they're
                // known leftovers (Archos keeps resume points in ".<video>.archos.resume.xml").
                val entries = all.filter { !it.name.startsWith(".") || (!it.isDirectory && (isArchosLeftover(it.name) || isJunk(it.name))) }
                if (all.none { !it.name.startsWith(".") } && entries.isEmpty() && dir.isNotEmpty() && dir != root) { out += Leftover(src.host, src.share, dir, LeftoverKind.EMPTY_FOLDER); return }
                val names = entries.filter { !it.isDirectory }.map { it.name }
                val videoStems = names.filter { FilenameParser.isVideo(it) }.map { it.substringBeforeLast('.').lowercase() }
                for (e in entries) {
                    coroutineContext.ensureActive()
                    val p = if (dir.isEmpty()) e.name else "$dir/${e.name}"
                    when {
                        e.isDirectory -> walkAll(p, depth + 1)
                        isArchosLeftover(e.name) -> out += Leftover(src.host, src.share, p, LeftoverKind.ARCHOS)
                        isJunk(e.name) -> out += Leftover(src.host, src.share, p, LeftoverKind.JUNK)
                        isOrphanMarqueeNfo(src.host, src.share, p, names) -> out += Leftover(src.host, src.share, p, LeftoverKind.ORPHAN_NFO)
                        // Loose subtitle in a folder whose videos (if any) it doesn't belong to.
                        // Loose subtitle or artwork whose video isn't beside it (e.g. left behind by an
                        // earlier move): to its film, deleted if an identical copy is already there, or listed.
                        (FilenameParser.isSubtitle(e.name) || e.name.lowercase().substringAfterLast('.') == "idx" || isStrayArtName(e.name)) &&
                            videoStems.size != 1 && dir.substringAfterLast('/').lowercase() !in SUBS_DIRS &&
                            videoStems.none { e.name.lowercase().startsWith(it) } -> {
                            val art = isStrayArtName(e.name)
                            when (val place = strayPlace(src.host, src.share, p, e.size)) {
                                is StrayPlace.MoveTo -> out += Leftover(src.host, src.share, p, if (art) LeftoverKind.STRAY_ARTWORK else LeftoverKind.STRAY_SUBTITLE, place.target)
                                is StrayPlace.SameAs -> out += Leftover(src.host, src.share, p, LeftoverKind.DUPLICATE, place.existing)
                                is StrayPlace.Unplaced -> out += Leftover(src.host, src.share, p, LeftoverKind.UNPLACED, place.why)
                            }
                        }
                    }
                    if (++seen % 500 == 0) onProgress(seen)
                }
            }
            walkAll(root, 0)
        }
        out.distinct()
    }

    /**
     * Deletes the confirmed leftovers, re-checking each just before: only Archos names, only .nfo files
     * Marquee wrote with still no video beside them, and folders only if empty (rmdir refuses otherwise).
     */
    suspend fun deleteLeftovers(items: List<Leftover>, onProgress: (Int, Int) -> Unit): List<String> = withContext(Dispatchers.IO) {
        val failed = mutableListOf<String>()
        // Files first, so folders they emptied can go too; deepest folders first.
        val ordered = items.filter { it.kind != LeftoverKind.EMPTY_FOLDER } + items.filter { it.kind == LeftoverKind.EMPTY_FOLDER }.sortedByDescending { it.path.count { c -> c == '/' } }
        ordered.forEachIndexed { i, l ->
            coroutineContext.ensureActive()
            onProgress(i + 1, ordered.size)
            try {
                when (l.kind) {
                    LeftoverKind.ARCHOS -> { check(isArchosLeftover(l.path.substringAfterLast('/'))) { "not an Archos file" }; pool.deleteFile(l.host, l.share, l.path) }
                    LeftoverKind.ORPHAN_NFO -> {
                        val dir = l.path.substringBeforeLast('/', "")
                        val siblings = pool.list(l.host, l.share, dir).filter { !it.isDirectory }.map { it.name }
                        check(isOrphanMarqueeNfo(l.host, l.share, l.path, siblings)) { "its video is back, kept" }
                        pool.deleteFile(l.host, l.share, l.path)
                    }
                    LeftoverKind.EMPTY_FOLDER -> pool.rmdir(l.host, l.share, l.path)
                    LeftoverKind.STRAY_SUBTITLE, LeftoverKind.STRAY_ARTWORK -> {
                        val to = checkNotNull(l.target)
                        val name = l.path.substringAfterLast('/')
                        check(FilenameParser.isSubtitle(name) || name.lowercase().endsWith(".idx") || isStrayArtName(name)) { "not a subtitle or artwork file" }
                        check(!pool.exists(l.host, l.share, to)) { "target exists, left as is" }
                        pool.rename(l.host, l.share, l.path, to)
                    }
                    LeftoverKind.JUNK -> { check(isJunk(l.path.substringAfterLast('/'))) { "not a junk file" }; pool.deleteFile(l.host, l.share, l.path) }
                    LeftoverKind.DUPLICATE -> {
                        // Re-checked byte for byte just before deleting.
                        val keep = checkNotNull(l.target)
                        check(pool.readAll(l.host, l.share, keep).contentEquals(pool.readAll(l.host, l.share, l.path))) { "no longer identical, kept" }
                        pool.deleteFile(l.host, l.share, l.path)
                    }
                    LeftoverKind.UNPLACED -> {} // listed only
                }
            } catch (e: Exception) {
                failed += "${l.path}: ${e.message ?: e.javaClass.simpleName}"
                if (failed.size >= 5 && failed.size == i + 1) return@withContext failed // read-only share: stop early
            }
        }
        failed
    }

    /** Writes a text report to `.marquee/<name>` on the first NAS folder's share; returns its UNC path. */
    suspend fun writeReport(name: String, text: String): String = withContext(Dispatchers.IO) {
        val target = settings.current.sources.firstOrNull { it.type == com.ronimus.marquee.model.SourceType.SMB }
            ?: throw IllegalStateException("No NAS folder")
        pool.writeAtomically(target.host, target.share, ".marquee/$name", text.encodeToByteArray())
        "\\\\${target.host}\\${target.share}\\.marquee\\$name"
    }

    fun exportOverrides(): Map<String, MatchOverride> = overrides

    /** Restore: merge backed-up matches over current ones and persist. */
    @Synchronized
    fun importOverrides(values: Map<String, MatchOverride>) {
        val next = overrides + values
        overridesStore.write(next)
        overrides = next
        importedOverridesRevision++
        values.keys.forEach(metadataEdits::cancelMatch)
    }

    @Synchronized
    private fun saveOverride(id: String, o: MatchOverride) {
        val next = overrides + (id to o)
        overridesStore.write(next)
        overrides = next
        pushNasMatches()
    }

    data class RenameResult(val movie: Movie, val oldKey: String, val oldId: String, val versionKeys: Map<String, String> = emptyMap())

    /** Lists the video's folder and plans the rename, for the preview. */
    suspend fun planRename(movie: Movie, ownFolder: Boolean): RenamePlan = withContext(Dispatchers.IO) {
        val f = movie.file
        fs.requireNas(f.host, "Renaming files")
        val src = settings.current.sources.firstOrNull { it.id == f.sourceId } ?: throw IllegalStateException("Its source folder was removed")
        val dir = f.path.substringBeforeLast('/', "")
        val listing = pool.list(f.host, f.share, dir)
        val names = listing.filter { !it.isDirectory }.map { it.name }
        val subsDirNames = listing.filter { it.isDirectory && it.name.lowercase() in SUBS_DIRS }.map { it.name }
        val prefix = "$dir/".lowercase()
        val mine = movie.allFiles.map { it.key }.toSet()
        fun under(v: VideoFile) = v.host == f.host && v.share == f.share && v.key !in mine && v.path.lowercase().startsWith(prefix)
        val lib = _library.value
        val others = dir.isNotEmpty() && (lib.movies.any { m -> m.allFiles.any { under(it) } } || lib.shows.any { s -> s.episodes.any { under(it.file) } })
        fun quality(v: VideoFile) = MediaTags.parse(v.fileName).firstOrNull { it in RESOLUTIONS }
        // Versions on another share can't be moved with a rename; they stay where they are.
        val versions = movie.versions.filter { it.host == f.host && it.share == f.share }.map { v ->
            val vDir = v.path.substringBeforeLast('/', "")
            VersionInput(v.path, v.edition, quality(v), if (vDir == dir) names else pool.list(f.host, f.share, vDir).filter { !it.isDirectory }.map { it.name })
        }
        val plan = RenamePlanner.plan(f.path, names, src.path, movie.displayTitle, movie.displayYear, ownFolder, folderHasOtherTitles = others,
            edition = f.edition, quality = quality(f), versions = versions)
        // The film leaves a folder it had to itself (no folder rename): its Subs/ folder goes with it.
        val newDir = plan.newVideoPath.substringBeforeLast('/', "")
        val soleVideo = names.count { FilenameParser.isVideo(it) } == 1
        if (soleVideo && newDir != dir && plan.moves.none { it.isFolder } && subsDirNames.isNotEmpty()) {
            plan.copy(moves = plan.moves + subsDirNames.map { FileMove(if (dir.isEmpty()) it else "$dir/$it", "$newDir/$it", isFolder = true) })
        } else plan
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
        // A new folder is needed unless the film's own folder is being renamed (a Subs/ move doesn't count).
        val createdDir = plan.moves.none { it.isFolder && it.from == f.path.substringBeforeLast('/', "") } && newDir != f.path.substringBeforeLast('/', "") &&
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
            val recovery = mutableListOf<String>()
            for (m in done.asReversed()) runCatching { pool.rename(f.host, f.share, m.to, m.from) }
                .onFailure { recovery += m.to; Log.e(TAG, "rollback failed for ${m.to}", it) }
            if (createdDir) runCatching { pool.rmdir(f.host, f.share, newDir) }
                .onFailure { recovery += newDir; Log.e(TAG, "rollback cleanup failed", it) }
            val detail = if (recovery.isEmpty()) "Completed steps reversed; verify the failed step on the NAS." else "Recovery incomplete; check: ${recovery.joinToString()}"
            throw IllegalStateException("Rename failed (${e.message}). $detail", e)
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
            // Subtitles in a Subs/ folder aren't renamed; they move only if the whole folder does.
            subtitles = plan.newSubtitles + f.subtitles.filter { it.substringBeforeLast('/').substringAfterLast('/').lowercase() in SUBS_DIRS }
                .map { old -> plan.moves.firstOrNull { it.isFolder && old.startsWith(it.from + "/") }?.let { m -> m.to + old.removePrefix(m.from) } ?: old },
            localPoster = mapArt(f.localPoster),
            localBackdrop = mapArt(f.localBackdrop),
            // The .nfo moved with the video (or its folder); pointing at the old place made the next
            // .nfo write recreate it there.
            nfo = afterMoves(f.nfo, plan.moves),
        )
        val versionKeys = mutableMapOf<String, String>()
        val newVersions = movie.versions.map { v ->
            val to = plan.newVersionPaths[v.path] ?: return@map v
            val moved = v.copy(key = "${v.share}/$to".lowercase(), path = to, subtitles = plan.versionSubtitles[v.path] ?: v.subtitles, nfo = afterMoves(v.nfo, plan.moves),
                localPoster = mapArt(v.localPoster), localBackdrop = mapArt(v.localBackdrop))
            versionKeys[v.key] = moved.key
            moved
        }
        val newId = FilenameParser.movieId(movie.displayTitle, movie.displayYear)
        overrides[movie.id]?.let { saveOverride(newId, it) }
        val updated = movie.copy(id = newId, title = movie.displayTitle, year = movie.displayYear, file = newFile, versions = newVersions)
        versionKeys.keys.forEach { remaps[it] = Remap(updated, System.currentTimeMillis()) }
        remaps[f.key] = Remap(updated, System.currentTimeMillis())
        if (newId != movie.id) idRedirects[movie.id] = newId
        val lib = _library.value
        publish(lib.copy(movies = (lib.movies.filterNot { it.id == movie.id || it.id == newId } + updated)))
        logRenames(f.host, f.share, movie.displayTitle, plan.moves)
        carrySeen(mapOf(f.key to newFile.key) + versionKeys)
        RenameResult(updated, f.key, movie.id, versionKeys)
    }

    data class ShowRenameResult(val show: Show, val keyMap: Map<String, String>, val oldId: String)

    suspend fun planShowRename(show: Show): ShowRenamePlan = withContext(Dispatchers.IO) {
        val first = show.episodes.first().file
        fs.requireNas(first.host, "Renaming files")
        val src = settings.current.sources.firstOrNull { it.id == first.sourceId } ?: throw IllegalStateException("Its source folder was removed")
        if (show.episodes.any { it.file.sourceId != first.sourceId }) throw IllegalStateException("This show spans several folders; rename isn't supported for it")
        val dirs = show.episodes.map { it.file.path.substringBeforeLast('/', "") }.distinct()
        val entries = dirs.associateWith { d -> pool.list(first.host, first.share, d).filter { !it.isDirectory }.map { it.name } }
        ShowRenamePlanner.plan(
            show.episodes.map { EpisodeInput(it.file.path, it.season, it.episode, it.name) },
            entries, src.path, show.displayTitle, show.displayYear, ownShowDir = showOwnFolder(show),
        )
    }

    /** Same safety rules as movies: check targets, never overwrite, undo on failure. */
    suspend fun executeShowRename(show: Show, plan: ShowRenamePlan): ShowRenameResult = withContext(Dispatchers.IO) {
        val f = show.episodes.first().file
        val host = f.host
        val share = f.share
        if (plan.isNoOp) return@withContext ShowRenameResult(show, emptyMap(), show.id)
        plan.folderMove?.let { m ->
            if (!m.to.equals(m.from, ignoreCase = true) && pool.folderExists(host, share, m.to)) {
                throw IllegalStateException("\"${m.to.substringAfterLast('/')}\" already exists — nothing was changed")
            }
        }
        val done = mutableListOf<FileMove>()
        val created = mutableListOf<String>()
        try {
            plan.folderMove?.let { pool.rename(host, share, it.from, it.to); done += it }
            for (d in plan.mkdirs) if (!pool.folderExists(host, share, d)) { pool.mkdir(host, share, d); created += d }
            for (m in plan.moves) {
                if (!m.to.equals(m.from, ignoreCase = true) && pool.exists(host, share, m.to)) {
                    throw IllegalStateException("\"${m.to.substringAfterLast('/')}\" already exists")
                }
                pool.rename(host, share, m.from, m.to)
                done += m
            }
        } catch (e: Exception) {
            Log.e(TAG, "show rename failed at step ${done.size + 1}", e)
            val recovery = mutableListOf<String>()
            for (m in done.asReversed()) runCatching { pool.rename(host, share, m.to, m.from) }
                .onFailure { recovery += m.to; Log.e(TAG, "rollback failed for ${m.to}", it) }
            for (d in created.asReversed()) runCatching { pool.rmdir(host, share, d) }
                .onFailure { recovery += d; Log.e(TAG, "rollback cleanup failed", it) }
            val detail = if (recovery.isEmpty()) "Completed steps reversed; verify the failed step on the NAS." else "Recovery incomplete; check: ${recovery.joinToString()}"
            throw IllegalStateException("Rename failed (${e.message}). $detail", e)
        }
        // Tidy up season folders that are now empty (rmdir refuses non-empty folders, so nothing else is touched).
        plan.moves.map { it.from.substringBeforeLast('/', "") }.distinct().filter { it !in plan.mkdirs }
            .forEach { runCatching { pool.rmdir(host, share, it) } }

        fun mapArt(uri: String?): String? {
            val change = plan.showDirChange ?: return uri
            if (uri == null || !uri.startsWith("smb:")) return uri
            val p = SmbUri.parse(android.net.Uri.parse(uri))
            if (!(p.path == change.first || p.path.startsWith(change.first + "/"))) return uri
            return SmbUri.build(host, share, change.second + p.path.removePrefix(change.first)).toString()
        }
        val keyMap = mutableMapOf<String, String>()
        val episodes = show.episodes.map { e ->
            val newPath = plan.newVideoPaths[e.file.path] ?: return@map e
            val newKey = "${e.file.share}/$newPath".lowercase()
            keyMap[e.file.key] = newKey
            e.copy(file = e.file.copy(
                key = newKey, path = newPath,
                subtitles = plan.newSubtitles[e.file.path] ?: e.file.subtitles,
                localPoster = mapArt(e.file.localPoster), localBackdrop = mapArt(e.file.localBackdrop),
                nfo = afterMoves(e.file.nfo, plan.allSteps),
            ))
        }
        val newId = FilenameParser.showId(show.displayTitle)
        overrides[show.id]?.let { saveOverride(newId, it) }
        val updated = show.copy(id = newId, title = show.displayTitle, year = show.displayYear, episodes = episodes)
        showRemaps[show.id] = ShowRemap(updated, System.currentTimeMillis())
        if (newId != show.id) idRedirects[show.id] = newId
        val lib = _library.value
        publish(lib.copy(shows = lib.shows.filterNot { it.id == show.id || it.id == newId } + updated))
        logRenames(host, share, show.displayTitle, plan.allSteps)
        carrySeen(keyMap)
        ShowRenameResult(updated, keyMap, show.id)
    }

    /** Clears stored metadata so a queued scan refreshes even if another scan was active. */
    @Synchronized
    fun forgetMetadata(titleId: String) {
        val current = _library.value.find(titleId) ?: return
        metadataEdits.cancelMatch(titleId)
        metadataEdits.changed(titleId)
        when (current) {
            is Movie -> replaceMetadata(current.copy(meta = null))
            is Show -> replaceMetadata(current.copy(meta = null, episodes = current.episodes.map(MetadataMerge::clearEpisodeInfo)))
        }
    }

    companion object {
        private const val TAG = "LibraryRepository"
        private const val MAX_DEPTH = 6
        const val RENAME_LOG = ".marquee/rename-log.txt"
        private val RESOLUTIONS = setOf("4K", "1080p", "720p", "480p")
        val SUBS_DIRS = SubtitleDiscovery.directories
        /** "-logo", "-poster", "-fanart"… at the end of an artwork file's name. */
        private val ART_SUFFIX = Regex("""(?i)-(logo|clearlogo|poster|fanart|backdrop|banner|thumb|landscape|clearart|disc|discart)$""")
        private fun isStrayArtName(name: String): Boolean {
            val ext = name.substringAfterLast('.', "").lowercase()
            return ext in setOf("jpg", "jpeg", "png", "webp", "svg") && ART_SUFFIX.containsMatchIn(name.substringBeforeLast('.'))
        }
        private const val NAS_MATCHES = ".marquee/matches.json"
        private val ARCHOS_ART = Regex("""^.+-(poster|fanart|backdrop|thumb)\.archos\.(jpg|jpeg|png)$""")
        val EXTRAS_DIRS = setOf("extras", "featurettes", "behind the scenes", "deleted scenes", "interviews", "trailers", "samples", "sample", "bonus", "specials features", "special features")
        private val IMAGE_EXTENSIONS = setOf("jpg", "jpeg", "png", "webp")
    }
}
