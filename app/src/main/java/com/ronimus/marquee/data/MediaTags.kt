package com.ronimus.marquee.data

/**
 * Quality badges read from a release-style file name ("1080p", "HDR", "HEVC", "5.1"…), shown on
 * the details page before the file has ever been played. Pure; unit-tested.
 */
object MediaTags {
    private data class Rule(val label: String, val pattern: Regex)

    private fun r(label: String, p: String) = Rule(label, Regex(p, RegexOption.IGNORE_CASE))

    private val resolution = listOf(
        r("4K", """\b(2160p|4k|uhd)\b"""),
        r("1080p", """\b1080[pi]\b"""),
        r("720p", """\b720p\b"""),
        r("480p", """\b(480p|576p|dvdrip)\b"""),
    )
    private val dynamicRange = listOf(
        r("Dolby Vision", """\b(dv|dovi|dolby[ .]?vision)\b"""),
        r("HDR10+", """\bhdr10(\+|plus)"""),
        r("HDR", """\bhdr(10)?\b"""),
    )
    private val video = listOf(
        r("HEVC", """\b(x265|h[ .]?265|hevc)\b"""),
        r("AV1", """\bav1\b"""),
        r("H.264", """\b(x264|h[ .]?264|avc)\b"""),
    )
    private val audio = listOf(
        r("Atmos", """\batmos\b"""),
        r("TrueHD", """\btruehd\b"""),
        r("DTS-HD", """\bdts[ .-]?(hd|ma|x)\b"""),
        r("DTS", """\bdts\b"""),
        r("DD+", """\b(ddp|eac3|e-ac-3|dd\+)"""),
        r("DD", """\b(ac3|dd)(?=[ .]?\d|\b)"""),
        r("AAC", """\baac"""),
    )
    private val channels = listOf(
        r("7.1", """(?<!\d)7[ .]1(?![\d])"""),
        r("5.1", """(?<!\d)5[ .]1(?![\d])"""),
    )
    private val source = listOf(
        r("Remux", """\bremux\b"""),
        r("Blu-ray", """\b(bluray|blu-ray|bdrip|brrip)\b"""),
        r("WEB", """\b(web[ .-]?dl|webrip|web)\b"""),
    )

    /** The few tags worth a corner of a poster: 4K, the HDR flavour (shortened), Atmos. */
    fun posterBadges(fileName: String): List<String> = parse(fileName).mapNotNull {
        when (it) {
            "4K" -> "4K"
            "Dolby Vision" -> "DV"
            "HDR10+", "HDR" -> "HDR"
            "Atmos" -> "ATMOS"
            else -> null
        }
    }

    fun parse(fileName: String): List<String> {
        val name = fileName.substringBeforeLast('.').replace('_', ' ')
        fun first(rules: List<Rule>) = rules.firstOrNull { it.pattern.containsMatchIn(name) }?.label
        return listOfNotNull(
            first(resolution), first(dynamicRange), first(video), first(audio), first(channels), first(source),
        )
    }
}
