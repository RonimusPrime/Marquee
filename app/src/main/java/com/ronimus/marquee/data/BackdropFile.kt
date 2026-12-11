package com.ronimus.marquee.data

/** Where a backdrop picked from a video frame is saved, and which moments to offer. */
object BackdropFile {
    private val SEASON_DIR = Regex("""(?i)^(season|series|s)\s*\d+$|^specials$""")

    /**
     * Films: "<video name>-fanart.jpg" beside the video (what the scanner reads). Shows: "fanart.jpg" in the
     * show's folder, above any "Season 01" folder. Falls back to "-backdrop"/"backdrop.jpg"; null when both
     * exist, because an existing file is never overwritten.
     */
    fun target(videoPath: String, isShow: Boolean, exists: (String) -> Boolean): String? {
        val path = videoPath.trim('/')
        val dir = path.substringBeforeLast('/', "")
        fun inDir(d: String, name: String) = if (d.isEmpty()) name else "$d/$name"
        val candidates = if (!isShow) {
            val stem = path.substringAfterLast('/').substringBeforeLast('.')
            listOf(inDir(dir, "$stem-fanart.jpg"), inDir(dir, "$stem-backdrop.jpg"))
        } else {
            val showDir = if (SEASON_DIR.matches(dir.substringAfterLast('/'))) dir.substringBeforeLast('/', "") else dir
            if (showDir.isEmpty()) return null // a loose episode at the share root has no show folder to hold it
            listOf(inDir(showDir, "fanart.jpg"), inDir(showDir, "backdrop.jpg"))
        }
        return candidates.firstOrNull { !exists(it) }
    }

    /** [count] moments spread over the middle of the video, avoiding opening titles and end credits. */
    fun positions(durationMs: Long, count: Int = 6): List<Long> {
        val d = durationMs.coerceAtLeast(60_000L)
        return (0 until count).map { i -> (d * (0.12 + 0.6 * i / (count - 1).coerceAtLeast(1))).toLong() }
    }
}
