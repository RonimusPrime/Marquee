package com.ronimus.marquee.data

import com.ronimus.marquee.smb.SmbEntry

/** A targeted sidecar scan uses the same ownership rules as a full library scan. */
internal object SubtitleDiscovery {
    val directories = setOf("subs", "subtitles", "sub")

    fun isSingleVideo(entries: List<SmbEntry>): Boolean = entries.count {
        !it.isDirectory && FilenameParser.isVideo(it.name) && !FilenameParser.isExtraFile(it.name)
    } == 1

    /** [nested] contains relative names from the subtitle-only subfolders of a single-video folder. */
    fun paths(videoPath: String, entries: List<SmbEntry>, nested: List<String>): List<String> {
        val dir = videoPath.substringBeforeLast('/', "")
        val videoName = videoPath.substringAfterLast('/')
        val videos = entries.filter { !it.isDirectory && FilenameParser.isVideo(it.name) }
        check(videos.any { it.name.equals(videoName, true) }) { "Video is no longer in its folder" }
        val stems = videos.map { it.name.substringBeforeLast('.').lowercase() }
        val stem = videoName.substringBeforeLast('.').lowercase()
        val single = isSingleVideo(entries)
        val names = entries.filter { !it.isDirectory && FilenameParser.isSubtitle(it.name) }.map { it.name }
        val owned = names.filter {
            val owner = SubtitleIdentity.owner(it, stems)
            owner == stem || (owner == null && single)
        }
        return (owned + if (single) nested else emptyList()).distinct().sortedBy { it.lowercase() }
            .map { if (dir.isEmpty()) it else "$dir/$it" }
    }

    /** Numbered sidecars (Film.en.2.srt) retain their language instead of being treated as "2". */
    fun tags(videoName: String, path: String): String {
        val name = path.substringAfterLast('/').substringBeforeLast('.')
        val stem = videoName.substringBeforeLast('.')
        return (if (name.startsWith(stem, ignoreCase = true)) name.drop(stem.length) else name)
            .trim('.', ' ', '_', '-')
    }

    fun language(videoName: String, path: String): String? =
        tags(videoName, path).split('.', '_', '-', ' ').firstOrNull {
            it.length in 2..3 && it.all(Char::isLetter)
        } ?: AutoSubs.normalize(tags(videoName, path))

    fun playable(paths: List<String>): List<String> = paths.filter(SubtitleShift::supports)
}
