package com.ronimus.marquee.data

/**
 * Shifts every timestamp in a text subtitle file by [offsetMs] (positive = later). Media3 has no
 * subtitle offset of its own, so the player plays a shifted copy instead. Pure; unit-tested.
 * Supports SubRip (.srt), WebVTT (.vtt) and SSA/ASS (.ass/.ssa); times never go below zero.
 */
object SubtitleShift {
    // 00:01:02,345 (SRT) or 00:01:02.345 / 01:02.345 (VTT).
    private val SRT_VTT = Regex("""(?<![\d:])(?:(\d{1,2}):)?(\d{2}):(\d{2})([,.])(\d{3})(?!\d)""")
    // 0:01:02.34 in ASS Dialogue lines (centiseconds).
    private val ASS = Regex("""(?<![\d:])(\d):(\d{2}):(\d{2})\.(\d{2})(?!\d)""")

    fun supports(fileName: String) = FilenameParser.extension(fileName).lowercase() in setOf("srt", "vtt", "ass", "ssa")

    fun shift(text: String, fileName: String, offsetMs: Long): String {
        if (offsetMs == 0L) return text
        return when (FilenameParser.extension(fileName).lowercase()) {
            "ass", "ssa" -> text.lines().joinToString("\n") { line ->
                if (!line.startsWith("Dialogue:", ignoreCase = true)) line
                else ASS.replace(line) { m ->
                    val (h, mi, s, cs) = m.destructured
                    val ms = ((h.toLong() * 60 + mi.toLong()) * 60 + s.toLong()) * 1000 + cs.toLong() * 10 + offsetMs
                    val t = ms.coerceAtLeast(0)
                    "%d:%02d:%02d.%02d".format(t / 3_600_000, t / 60_000 % 60, t / 1000 % 60, t % 1000 / 10)
                }
            }
            else -> text.lines().joinToString("\n") { line ->
                // Only timing lines ("a --> b"), so numbers in the dialogue are never touched.
                if ("-->" !in line) line
                else SRT_VTT.replace(line) { m ->
                    val (h, mi, s, sep, ms) = m.destructured
                    val total = ((h.ifEmpty { "0" }.toLong() * 60 + mi.toLong()) * 60 + s.toLong()) * 1000 + ms.toLong() + offsetMs
                    val t = total.coerceAtLeast(0)
                    "%02d:%02d:%02d%s%03d".format(t / 3_600_000, t / 60_000 % 60, t / 1000 % 60, sep, t % 1000)
                }
            }
        }
    }
}
