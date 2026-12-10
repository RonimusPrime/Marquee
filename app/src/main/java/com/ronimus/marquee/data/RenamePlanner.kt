package com.ronimus.marquee.data

/** One file-system step, paths relative to the share root (forward slashes). */
data class FileMove(val from: String, val to: String, val isFolder: Boolean = false)

data class RenamePlan(
    val moves: List<FileMove>,
    val newVideoPath: String,
    val newSubtitles: List<String>,
    /** Old artwork path → new path, for patching stored smb:// URIs. */
    val artworkMap: Map<String, String>,
    /** Other versions of the film: old video path → new video path. */
    val newVersionPaths: Map<String, String> = emptyMap(),
    /** Other versions: old video path → its subtitle paths after the move. */
    val versionSubtitles: Map<String, List<String>> = emptyMap(),
) {
    val isNoOp: Boolean get() = moves.isEmpty()
}

/** Another copy of the same film (an edition or another quality) that moves along with it. */
data class VersionInput(val path: String, val edition: String?, val quality: String?, val dirEntries: List<String>)

/**
 * Plans renaming a movie's files to "Title (Year)" — video, sidecar subtitles and matching
 * artwork — optionally inside a "Title (Year)" folder. Other versions become
 * "Title (Year) {edition-Director's Cut}.mkv" (the Plex convention, which Marquee reads back) in the
 * same folder. Pure, so it can be previewed and tested. Never plans an overwrite: callers check targets.
 */
object RenamePlanner {
    private val ILLEGAL = Regex("""[<>:"/\\|?*\x00-\x1F{}]""")
    private val ARTWORK_EXT = setOf("jpg", "jpeg", "png", "webp", "svg")
    /** Same-stem files that travel with the video but aren't artwork (no URI patching needed). */
    // .idx is the index half of a VobSub (.idx + .sub) subtitle pair.
    private val OTHER_SIDECAR_EXT = setOf("nfo", "idx")

    fun baseName(title: String, year: Int?): String {
        val clean = title.replace(ILLEGAL, " ").replace(Regex("""\s+"""), " ").trim().trimEnd('.', ' ')
        return if (year != null) "$clean ($year)" else clean
    }

    /**
     * Names that keep every version apart: its edition; if two share one (or both have none), the
     * quality is added; failing that a number. The main file keeps the plain name when it has no edition.
     */
    fun versionLabels(items: List<Pair<String?, String?>>): List<String?> {
        val taken = mutableSetOf<String?>()
        return items.map { (edition, quality) ->
            var label = edition?.replace(ILLEGAL, " ")?.replace(Regex("""\s+"""), " ")?.trim()?.ifEmpty { null }
            if (label in taken) label = listOfNotNull(label, quality).joinToString(" ").ifEmpty { null }
            val stem = label
            var n = 2
            while (label in taken) { label = if (stem == null) "Version $n" else "$stem $n"; n++ }
            taken += label
            label
        }
    }

    private fun isSidecar(name: String) =
        FilenameParser.isSubtitle(name) || FilenameParser.isExtraFile(name) || FilenameParser.extension(name).lowercase().let { it in ARTWORK_EXT || it in OTHER_SIDECAR_EXT }

    /**
     * Sidecars of [fileName]: same stem followed by '.', '-', '_' or nothing ("Old.en.srt", "Old-poster.jpg"),
     * unless a longer video stem in the folder claims them ("Heat.Directors.Cut.en.srt" isn't "Heat"'s).
     */
    private fun companionsOf(fileName: String, entries: List<String>): List<String> {
        val stem = fileName.substringBeforeLast('.')
        // "-trailer" style extras are the film's companions, not other films.
        val stems = entries.filter { FilenameParser.isVideo(it) && !FilenameParser.isExtraFile(it) }.map { it.substringBeforeLast('.') }
        fun matches(name: String, st: String) = name.startsWith(st, ignoreCase = true) && (name.length == st.length || name[st.length] in ".-_")
        return entries.filter { name ->
            name != fileName && isSidecar(name) && matches(name, stem) &&
                stems.none { other -> other.length > stem.length && matches(name, other) }
        }
    }

    /**
     * @param videoPath path of the video within the share.
     * @param dirEntries names of the files in the video's folder (not sub-folders).
     * @param sourceRoot the source folder; a video directly in it is never treated as "in its own folder".
     */
    fun plan(
        videoPath: String,
        dirEntries: List<String>,
        sourceRoot: String,
        title: String,
        year: Int?,
        ownFolder: Boolean,
        /** True when another title lives anywhere under this video's folder (e.g. a category folder): never rename it. */
        folderHasOtherTitles: Boolean = false,
        edition: String? = null,
        quality: String? = null,
        versions: List<VersionInput> = emptyList(),
    ): RenamePlan {
        val base = baseName(title, year)
        require(base.isNotBlank()) { "Title is empty" }
        val dir = videoPath.substringBeforeLast('/', "")
        val fileName = videoPath.substringAfterLast('/')
        val ext = fileName.substringAfterLast('.', "")
        val root = sourceRoot.trim('/')
        val labels = versionLabels(listOf(edition to quality) + versions.map { it.edition to it.quality })
        fun fileBase(label: String?) = if (label == null) base else "$base {edition-$label}"

        // Versions sitting in the same folder don't stop it counting as the film's own folder.
        val siblingNames = versions.filter { it.path.substringBeforeLast('/', "") == dir }.map { it.path.substringAfterLast('/') }.toSet()
        val videosHere = dirEntries.count { FilenameParser.isVideo(it) && !FilenameParser.isExtraFile(it) && it !in siblingNames }
        val aloneInFolder = videosHere == 1 && dir.isNotEmpty() && !dir.equals(root, ignoreCase = true) && !folderHasOtherTitles

        val moves = mutableListOf<FileMove>()
        // Where the files end up, and whether the whole folder moves with them.
        val targetDir: String = when {
            !ownFolder -> dir
            aloneInFolder -> {
                val parent = dir.substringBeforeLast('/', "")
                val renamed = if (parent.isEmpty()) base else "$parent/$base"
                if (!renamed.equals(dir, ignoreCase = false)) moves += FileMove(dir, renamed, isFolder = true)
                renamed
            }
            else -> if (dir.isEmpty()) base else "$dir/$base"
        }
        // After a folder rename, files in that folder are addressed by their new parent.
        val folderMoved = ownFolder && aloneInFolder
        fun join(d: String, n: String) = if (d.isEmpty()) n else "$d/$n"

        val art = mutableMapOf<String, String>()
        /** Moves one video and its sidecars; returns (new video path, new subtitle paths). */
        fun moveVideo(path: String, entries: List<String>, newBase: String): Pair<String, List<String>> {
            val vDir = path.substringBeforeLast('/', "")
            val name = path.substringAfterLast('/')
            val stem = name.substringBeforeLast('.')
            val nowDir = if (folderMoved && vDir == dir) targetDir else vDir
            val vExt = name.substringAfterLast('.', "")
            val newVideo = join(targetDir, "$newBase.$vExt")
            if (join(nowDir, name) != newVideo) moves += FileMove(join(nowDir, name), newVideo)
            val subs = mutableListOf<String>()
            for (c in companionsOf(name, entries)) {
                val target = join(targetDir, newBase + c.substring(stem.length))
                if (join(nowDir, c) != target) moves += FileMove(join(nowDir, c), target)
                when {
                    FilenameParser.isExtraFile(c) -> {}
                    FilenameParser.isSubtitle(c) -> subs += target
                    FilenameParser.extension(c).lowercase() in OTHER_SIDECAR_EXT -> {}
                    else -> art[join(vDir, c)] = target
                }
            }
            return newVideo to subs
        }

        val (newVideo, subs) = moveVideo(videoPath, dirEntries, fileBase(labels[0]))
        val newVersionPaths = mutableMapOf<String, String>()
        val versionSubs = mutableMapOf<String, List<String>>()
        versions.forEachIndexed { i, v ->
            val (p, vs) = moveVideo(v.path, v.dirEntries, fileBase(labels[i + 1]))
            newVersionPaths[v.path] = p
            versionSubs[v.path] = vs
        }
        // Folder-level art (poster.jpg, fanart.jpg) follows a renamed folder automatically.
        if (folderMoved) {
            val claimed = (listOf(fileName) + siblingNames).flatMap { companionsOf(it, dirEntries) + it }.toSet()
            dirEntries.filter { it !in claimed && FilenameParser.extension(it) in ARTWORK_EXT }
                .forEach { art[join(dir, it)] = join(targetDir, it) }
        }
        check(moves.map { it.to.lowercase() }.toSet().size == moves.size) { "Two files would get the same name" }
        return RenamePlan(moves, newVideo, subs, art, newVersionPaths, versionSubs)
    }
}

/** One episode as the show planner sees it. */
data class EpisodeInput(val path: String, val season: Int, val episode: Int, val name: String?)

data class ShowRenamePlan(
    /** Renames the existing show folder first (all later paths assume it happened). */
    val folderMove: FileMove?,
    /** Folders to create (if missing) before the file moves, parents first. */
    val mkdirs: List<String>,
    val moves: List<FileMove>,
    /** Original video path → new video path. */
    val newVideoPaths: Map<String, String>,
    /** Original video path → its subtitle paths after the move. */
    val newSubtitles: Map<String, List<String>>,
    /** Original show folder → new show folder, for patching artwork URIs; null if unchanged. */
    val showDirChange: Pair<String, String>?,
) {
    val isNoOp: Boolean get() = folderMove == null && moves.isEmpty()
    val allSteps: List<FileMove> get() = listOfNotNull(folderMove) + moves
}

/**
 * Plans the standard TV layout: "Show (Year)/Season 01/Show (Year) - S01E02 - Episode Title.ext",
 * carrying subtitles and per-episode artwork along. Pure; executed by LibraryRepository.
 */
object ShowRenamePlanner {
    private const val MAX_NAME = 180

    fun plan(
        episodes: List<EpisodeInput>,
        dirEntries: Map<String, List<String>>,
        sourceRoot: String,
        title: String,
        year: Int?,
        /**
         * The folder that belongs to this show alone (null when its episodes sit loose in a folder shared
         * with other titles). The caller checks exclusivity against the library; the default only
         * excludes the source root.
         */
        ownShowDir: String? = NfoWriter.showFolder(episodes.map { it.path })?.takeUnless { it.equals(sourceRoot.trim('/'), ignoreCase = true) },
    ): ShowRenamePlan {
        val base = RenamePlanner.baseName(title, year)
        require(base.isNotBlank()) { "Title is empty" }
        require(episodes.isNotEmpty()) { "No episodes" }
        fun join(d: String, n: String) = if (d.isEmpty()) n else "$d/$n"

        // Everything stays where it was found: the show's own folder is renamed in place (same parent);
        // loose episodes get a new show folder inside the folder they're in.
        val oldShowDir = ownShowDir?.trim('/')
        val targetShowDir = if (oldShowDir != null) join(oldShowDir.substringBeforeLast('/', ""), base)
            else join(NfoWriter.showFolder(episodes.map { it.path }) ?: "", base)
        val folderMove = if (oldShowDir != null && oldShowDir != targetShowDir) FileMove(oldShowDir, targetShowDir, isFolder = true) else null
        val currentTop = oldShowDir
        fun afterFolderMove(p: String): String =
            if (folderMove != null && oldShowDir != null && (p == oldShowDir || p.startsWith("$oldShowDir/"))) targetShowDir + p.removePrefix(oldShowDir) else p

        val mkdirs = linkedSetOf<String>()
        if (currentTop == null) mkdirs += targetShowDir
        val moves = mutableListOf<FileMove>()
        val newPaths = mutableMapOf<String, String>()
        val newSubs = mutableMapOf<String, List<String>>()

        for (ep in episodes.sortedWith(compareBy({ it.season }, { it.episode }))) {
            val oldDir = ep.path.substringBeforeLast('/', "")
            val fileName = ep.path.substringAfterLast('/')
            val stem = fileName.substringBeforeLast('.')
            val ext = fileName.substringAfterLast('.', "")
            val seasonDir = join(targetShowDir, if (ep.season == 0) "Specials" else "Season %02d".format(ep.season))
            mkdirs += seasonDir

            val epTitle = ep.name?.let { RenamePlanner.baseName(it, null) }?.takeIf { it.isNotBlank() }
            var newStem = "$base - S%02dE%02d".format(ep.season, ep.episode) + (epTitle?.let { " - $it" } ?: "")
            if (newStem.length > MAX_NAME) newStem = newStem.take(MAX_NAME).trimEnd()

            val nowDir = afterFolderMove(oldDir)
            val newVideo = join(seasonDir, "$newStem.$ext")
            val nowVideo = join(nowDir, fileName)
            if (nowVideo != newVideo) moves += FileMove(nowVideo, newVideo)
            newPaths[ep.path] = newVideo

            val subs = mutableListOf<String>()
            dirEntries[oldDir].orEmpty().filter { name ->
                name != fileName && name.startsWith(stem, ignoreCase = true) &&
                    (name.length == stem.length || name[stem.length] in ".-_") &&
                    (FilenameParser.isSubtitle(name) || FilenameParser.extension(name).lowercase() in setOf("jpg", "jpeg", "png", "webp", "nfo"))
            }.forEach { c ->
                val target = join(seasonDir, newStem + c.substring(stem.length))
                val now = join(nowDir, c)
                if (now != target) moves += FileMove(now, target)
                if (FilenameParser.isSubtitle(c)) subs += target
            }
            newSubs[ep.path] = subs
        }
        return ShowRenamePlan(
            folderMove = folderMove,
            mkdirs = mkdirs.toList(),
            moves = moves,
            newVideoPaths = newPaths,
            newSubtitles = newSubs,
            showDirChange = if (folderMove != null && oldShowDir != null) oldShowDir to targetShowDir else null,
        )
    }
}
