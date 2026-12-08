package com.ronimus.marquee.data

/** Which changes the NAS reports are worth a rescan. */
object NasChanges {
    /** Files that never change what's in the library (Marquee writes some of them itself). */
    private val IGNORED = setOf("nfo", "srt", "ass", "ssa", "sub", "idx", "vtt", "sup", "jpg", "jpeg", "png", "webp", "tbn",
        "txt", "xml", "json", "log", "tmp", "part", "db", "ini", "lnk", "url", "nzb", "torrent", "sfv", "md5")

    /**
     * Worth a rescan: a video file or a folder. Hidden and system names, and sidecar files
     * (subtitles, artwork, .nfo — Marquee writes some itself), don't.
     */
    fun matters(relativePath: String): Boolean {
        val parts = relativePath.replace('\\', '/').split('/').filter { it.isNotEmpty() }
        val name = parts.lastOrNull() ?: return false
        if (parts.any { it.startsWith('.') || it.startsWith('@') || it.startsWith('#') }) return false
        if (FilenameParser.isVideo(name)) return true
        // Folders ("Alien.1979", "Dr. Strangelove (1964)") and anything unknown count; known sidecars don't.
        return name.substringAfterLast('.', "").lowercase() !in IGNORED
    }
}
