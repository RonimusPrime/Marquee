package com.ronimus.marquee.data

/**
 * Plain-text audit of the NAS folders against the library: what looks wrong, then the full tree.
 * Pure (the repository does the walking); unit-tested.
 */
object LibraryAudit {
    data class Entry(val path: String, val isDir: Boolean, val size: Long)

    /** One library title, as the audit needs it. */
    data class TitleInfo(
        val label: String,
        val isShow: Boolean,
        val tmdbId: Int,
        val confident: Boolean,
        val hasNfo: Boolean,
        val videoPaths: List<String>,
    )

    data class Source(val label: String, val root: String, val entries: List<Entry>, val error: String? = null)

    private val SUBS_DIRS = setOf("subs", "subtitles", "sub")
    private val EXTRAS_DIRS = setOf("extras", "featurettes", "behind the scenes", "deleted scenes", "interviews", "trailers", "samples", "sample", "bonus", "special features")
    private val TITLE_FOLDER = Regex("""^.+\s\((\d{4})\)$""")

    fun report(header: List<String>, sources: List<Source>, titles: List<TitleInfo>): String {
        val ownerOf = HashMap<String, TitleInfo>()
        titles.forEach { t -> t.videoPaths.forEach { ownerOf[it.lowercase()] = t } }
        val sb = StringBuilder()
        header.forEach { sb.append(it).append('\n') }
        sb.append('\n')

        for (src in sources) {
            sb.append("==================== ").append(src.label).append(" ====================\n")
            if (src.error != null) { sb.append("Couldn't read this folder: ").append(src.error).append("\n\n"); continue }
            fun inDir(path: String, names: Set<String>) = path.split('/').dropLast(1).any { it.lowercase() in names }
            // Bonus material isn't scanned on purpose; Subs/ folders belong to the film beside them.
            val extras = src.entries.filter { !it.isDir && FilenameParser.isVideo(it.path) && inDir(it.path, EXTRAS_DIRS) }
            val files = src.entries.filter { !it.isDir && it !in extras }
            val dirs = src.entries.filter { it.isDir }.map { it.path }
            val videos = files.filter { FilenameParser.isVideo(it.path) }
            val problems = mutableListOf<Pair<String, String>>() // section → line

            // 1. A folder named like one title ("X (1999)") holding several titles: most likely a category folder renamed by mistake.
            for (d in dirs) {
                val name = d.substringAfterLast('/')
                if (!TITLE_FOLDER.matches(name)) continue
                val prefix = "$d/".lowercase()
                val owners = videos.filter { it.path.lowercase().startsWith(prefix) }.mapNotNull { ownerOf[it.path.lowercase()] }.distinct()
                if (owners.size >= 2) problems += "FOLDER NAMED LIKE ONE TITLE BUT HOLDS ${owners.size}" to
                    "$d\n      contains: ${owners.take(8).joinToString(", ") { it.label }}${if (owners.size > 8) ", …" else ""}"
            }
            // 2. Videos the scan couldn't turn into a title.
            videos.filter { ownerOf[it.path.lowercase()] == null }.forEach { problems += "VIDEO NOT IN THE LIBRARY" to it.path }

            val srcTitles = titles.filter { t -> t.videoPaths.any { p -> videos.any { it.path.equals(p, true) } } }
            val paths = src.entries.map { it.path.lowercase() }.toHashSet()
            for (t in srcTitles) {
                // A show's .nfo is tvshow.nfo in its own folder, not beside the episodes.
                val hasNfo = t.hasNfo || (t.isShow && homeFolder(t, src.root)?.let { "$it/tvshow.nfo".lowercase() in paths } == true)
                when {
                    t.tmdbId <= 0 -> problems += "NOT MATCHED (use Fix Info)" to "${t.label}  —  ${t.videoPaths.first()}"
                    !t.confident -> problems += "MATCH NOT CERTAIN (check with Fix Info)" to "${t.label}  —  ${t.videoPaths.first()}"
                    !hasNfo -> problems += "NO .nfo" to "${t.label}  —  ${t.videoPaths.first()}"
                }
                val home = homeFolder(t, src.root)
                val sharedWith = if (home == null) emptyList() else {
                    val prefix = "$home/".lowercase()
                    videos.filter { it.path.lowercase().startsWith(prefix) }.mapNotNull { ownerOf[it.path.lowercase()] }.filter { it !== t }.distinct()
                }
                if (home == null || sharedWith.isNotEmpty())
                    problems += "NOT IN ITS OWN FOLDER" to "${t.label}  —  ${home ?: src.root.ifEmpty { "(share root)" }}" +
                        if (sharedWith.isNotEmpty()) "  (shared with ${sharedWith.take(3).joinToString { it.label }}${if (sharedWith.size > 3) ", …" else ""})" else ""
            }
            // 3. Subtitles/.nfo whose video isn't next to them (left behind by a move).
            val videoCountByDir = videos.groupingBy { it.path.substringBeforeLast('/', "") }.eachCount()
            files.filter { it.path.endsWith(".archos.nfo", ignoreCase = true) }
                .forEach { problems += "LEFTOVER .nfo FROM THE ARCHOS APP (safe to delete)" to it.path }
            files.filter { FilenameParser.isSubtitle(it.path) && it.path.substringBeforeLast('/', "").substringAfterLast('/').lowercase() in SUBS_DIRS }
                .filter { videoCountByDir[it.path.substringBeforeLast('/', "").substringBeforeLast('/', "")] != 1 }
                .forEach { problems += "SUBTITLE/.nfo WITH NO MATCHING VIDEO" to it.path }
            val byDir = files.filter { f -> f.path.substringBeforeLast('/', "").substringAfterLast('/').lowercase() !in SUBS_DIRS && !f.path.endsWith(".archos.nfo", true) }
                .groupBy { it.path.substringBeforeLast('/', "") }
            for ((_, inDir) in byDir) {
                val stems = inDir.filter { FilenameParser.isVideo(it.path) }.map { it.path.substringAfterLast('/').substringBeforeLast('.').lowercase() }
                val folderOwned = stems.size == 1
                inDir.filter { f ->
                    val n = f.path.substringAfterLast('/')
                    if (folderOwned && FilenameParser.isSubtitle(n)) return@filter false
                    val ext = FilenameParser.extension(n)
                    (FilenameParser.isSubtitle(n) || ext == "nfo") && !n.equals("tvshow.nfo", true) &&
                        !(ext == "nfo" && n.equals("movie.nfo", true) && folderOwned) &&
                        stems.none { s -> n.lowercase().let { it.startsWith(s) && (it.length == s.length || it[s.length] in ".-_") } }
                }.forEach { problems += "SUBTITLE/.nfo WITH NO MATCHING VIDEO" to it.path }
            }
            // 4. Empty folders (left over after moves).
            val nonEmpty = src.entries.map { it.path.substringBeforeLast('/', "") }.toSet()
            dirs.filter { it !in nonEmpty }.forEach { problems += "EMPTY FOLDER" to it }

            sb.append("Files: ${files.size} (videos ${videos.size}, plus ${extras.size} in extras folders, not scanned)   Folders: ${dirs.size}   Titles: ${srcTitles.size}\n\n")
            if (problems.isEmpty()) sb.append("No problems found.\n\n")
            for ((section, lines) in problems.groupBy({ it.first }, { it.second })) {
                sb.append("-- ").append(section).append(" (").append(lines.size).append(")\n")
                lines.sorted().forEach { sb.append("   ").append(it).append('\n') }
                sb.append('\n')
            }
            sb.append("-- FULL TREE\n")
            for (e in src.entries.sortedBy { it.path.lowercase() }) {
                val rel = if (src.root.isEmpty()) e.path else e.path.removePrefix(src.root).trimStart('/')
                val depth = rel.count { it == '/' }
                sb.append("   ").append("  ".repeat(depth)).append(rel.substringAfterLast('/'))
                if (e.isDir) sb.append('/') else sb.append("  [").append(humanSize(e.size)).append(']')
                sb.append('\n')
            }
            sb.append('\n')
        }
        return sb.toString()
    }

    /** The folder a title lives in: the movie's folder, or the show's folder above any season folders. Null at the source root. */
    fun homeFolder(t: TitleInfo, root: String): String? {
        val dir = if (t.isShow) NfoWriter.showFolder(t.videoPaths) ?: "" else t.videoPaths.first().substringBeforeLast('/', "")
        return dir.takeUnless { it.isEmpty() || it.equals(root.trim('/'), ignoreCase = true) }
    }

    private fun humanSize(b: Long): String = when {
        b >= 1L shl 30 -> "%.1f GB".format(b / (1L shl 30).toDouble())
        b >= 1L shl 20 -> "%.0f MB".format(b / (1L shl 20).toDouble())
        b >= 1L shl 10 -> "%.0f KB".format(b / (1L shl 10).toDouble())
        else -> "$b B"
    }
}
