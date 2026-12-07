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
    ): RenamePlan {
        val base = baseName(title, year)
        require(base.isNotBlank()) { "Title is empty" }
        val dir = videoPath.substringBeforeLast('/', "")
        val fileName = videoPath.substringAfterLast('/')
        val stem = fileName.substringBeforeLast('.')
        val ext = fileName.substringAfterLast('.', "")
        val root = sourceRoot.trim('/')

        val videosHere = dirEntries.count { FilenameParser.isVideo(it) }
        val aloneInFolder = videosHere == 1 && dir.isNotEmpty() && !dir.equals(root, ignoreCase = true)

        // Files belonging to this movie: same stem followed by '.', '-', '_' or nothing (e.g. "Old.en.srt", "Old-poster.jpg").
        val companions = dirEntries.filter { name ->
            name != fileName && name.startsWith(stem, ignoreCase = true) &&
                (name.length == stem.length || name[stem.length] in ".-_") &&
                (FilenameParser.isSubtitle(name) || FilenameParser.extension(name) in ARTWORK_EXT)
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
            if (FilenameParser.isSubtitle(c)) subs += target else art[join(dir, c)] = target
        }
        // Folder-level art (poster.jpg, fanart.jpg) follows a renamed folder automatically.
        if (ownFolder && aloneInFolder) {
            dirEntries.filter { it !in companions && it != fileName && FilenameParser.extension(it) in ARTWORK_EXT }
                .forEach { art[join(dir, it)] = join(targetDir, it) }
        }
        return RenamePlan(moves, newVideo, subs, art)
    }
}
