package com.ronimus.marquee.data

/** One file-system step, paths relative to the share root (forward slashes). */
data class FileMove(val from: String, val to: String, val isFolder: Boolean = false)

data class RenamePlan(
    val moves: List<FileMove>,
    val newVideoPath: String,
    val newSubtitles: List<String>,
    /** Old artwork path → new path, for patching stored smb:// URIs. */
    val artworkMap: Map<String, String>,
) {
    val isNoOp: Boolean get() = moves.isEmpty()
}

/**
 * Plans renaming a movie's files to "Title (Year)" — video, sidecar subtitles and matching
 * artwork — optionally inside a "Title (Year)" folder. Pure, so it can be previewed and tested;
 * [MovieRenamer] executes it. Never plans an overwrite: callers check targets don't exist.
 */
object RenamePlanner {
    private val ILLEGAL = Regex("""[<>:"/\\|?*\x00-\x1F]""")
    private val ARTWORK_EXT = setOf("jpg", "jpeg", "png", "webp")
    /** Same-stem files that travel with the video but aren't artwork (no URI patching needed). */
    private val OTHER_SIDECAR_EXT = setOf("nfo")

    fun baseName(title: String, year: Int?): String {
        val clean = title.replace(ILLEGAL, " ").replace(Regex("""\s+"""), " ").trim().trimEnd('.', ' ')
        return if (year != null) "$clean ($year)" else clean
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
    ): RenamePlan {
        val base = baseName(title, year)
        require(base.isNotBlank()) { "Title is empty" }
        val dir = videoPath.substringBeforeLast('/', "")
        val fileName = videoPath.substringAfterLast('/')
        val stem = fileName.substringBeforeLast('.')
        val ext = fileName.substringAfterLast('.', "")
        val root = sourceRoot.trim('/')

        val videosHere = dirEntries.count { FilenameParser.isVideo(it) }
        val aloneInFolder = videosHere == 1 && dir.isNotEmpty() && !dir.equals(root, ignoreCase = true) && !folderHasOtherTitles

        // Files belonging to this movie: same stem followed by '.', '-', '_' or nothing (e.g. "Old.en.srt", "Old-poster.jpg").
        val companions = dirEntries.filter { name ->
            name != fileName && name.startsWith(stem, ignoreCase = true) &&
                (name.length == stem.length || name[stem.length] in ".-_") &&
                (FilenameParser.isSubtitle(name) || FilenameParser.extension(name).lowercase().let { it in ARTWORK_EXT || it in OTHER_SIDECAR_EXT })
        }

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
        // After a folder rename, files are addressed by their new parent.
        val currentDir = if (ownFolder && aloneInFolder) targetDir else dir
        fun join(d: String, n: String) = if (d.isEmpty()) n else "$d/$n"

        val newVideo = join(targetDir, "$base.$ext")
        val oldVideoNow = join(currentDir, fileName)
        if (oldVideoNow != newVideo) moves += FileMove(oldVideoNow, newVideo)

        val subs = mutableListOf<String>()
        val art = mutableMapOf<String, String>()
        for (c in companions) {
            val suffix = c.substring(stem.length) // ".en.srt", "-poster.jpg"
            val target = join(targetDir, base + suffix)
            val now = join(currentDir, c)
            if (now != target) moves += FileMove(now, target)
            when {
                FilenameParser.isSubtitle(c) -> subs += target
                FilenameParser.extension(c).lowercase() in OTHER_SIDECAR_EXT -> {}
                else -> art[join(dir, c)] = target
            }
        }
        // Folder-level art (poster.jpg, fanart.jpg) follows a renamed folder automatically.
        if (ownFolder && aloneInFolder) {
            dirEntries.filter { it !in companions && it != fileName && FilenameParser.extension(it) in ARTWORK_EXT }
                .forEach { art[join(dir, it)] = join(targetDir, it) }
        }
        return RenamePlan(moves, newVideo, subs, art)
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
