package com.ronimus.marquee.data

/**
 * Picture and sound labels read from the file itself (Media3's extractors), not guessed from its name.
 * Kept free of Media3 types so it can be unit-tested: callers map each Format to a [Stream].
 */
object ProbedTags {
    data class Stream(
        val mime: String?, val codecs: String? = null, val width: Int = 0, val height: Int = 0,
        /** Media3 C.COLOR_TRANSFER_*: 6 = PQ (HDR10), 7 = HLG. */
        val colorTransfer: Int = -1, val channels: Int = 0, val label: String? = null,
    )

    private const val PQ = 6
    private const val HLG = 7

    fun tags(streams: List<Stream>): List<String> {
        val video = streams.filter { it.mime?.startsWith("video/") == true }.maxByOrNull { it.height }
        val audio = streams.filter { it.mime?.startsWith("audio/") == true }
        val out = mutableListOf<String>()
        video?.let { v ->
            // Scope films count by width, so 3840×1600 is 4K.
            val h = maxOf(v.height, v.width * 9 / 16)
            when {
                h >= 2000 -> out += "4K"
                h >= 1000 -> out += "1080p"
                h >= 700 -> out += "720p"
            }
            val dv = streams.any { it.mime == "video/dolby-vision" || it.codecs?.let { c -> c.startsWith("dvhe") || c.startsWith("dvh1") || c.startsWith("dav1") } == true }
            when {
                dv -> out += "Dolby Vision"
                v.colorTransfer == PQ -> out += "HDR10"
                v.colorTransfer == HLG -> out += "HLG"
            }
        }
        val best = audio.maxByOrNull { rank(it) }
        best?.let { a ->
            val atmos = audio.any { it.mime == "audio/eac3-joc" || it.label?.contains("atmos", ignoreCase = true) == true }
            val dtsX = audio.any { it.mime?.startsWith("audio/vnd.dts.uhd") == true || it.label?.contains("DTS:X", ignoreCase = true) == true || it.label?.contains("DTS-X", ignoreCase = true) == true }
            if (atmos) out += "Atmos" else if (dtsX) out += "DTS:X"
            codecName(a)?.let { name ->
                val ch = when { a.channels >= 8 -> " 7.1"; a.channels >= 6 -> " 5.1"; a.channels == 2 -> " 2.0"; else -> "" }
                out += name + ch
            }
        }
        return out
    }

    private fun rank(a: Stream): Int = when (a.mime) {
        "audio/true-hd" -> 90
        "audio/vnd.dts.uhd", "audio/vnd.dts.uhd;profile=p2" -> 88
        "audio/vnd.dts.hd" -> 85
        "audio/eac3-joc" -> 80
        "audio/eac3" -> 70
        "audio/flac", "audio/raw" -> 65
        "audio/vnd.dts" -> 60
        "audio/ac3" -> 50
        else -> 10
    } * 10 + a.channels.coerceAtMost(9)

    private fun codecName(a: Stream): String? = when {
        a.mime == "audio/true-hd" -> "TrueHD"
        a.mime?.startsWith("audio/vnd.dts.uhd") == true -> "DTS:X"
        a.mime == "audio/vnd.dts.hd" -> "DTS-HD MA"
        a.mime == "audio/vnd.dts" -> "DTS"
        a.mime == "audio/eac3" || a.mime == "audio/eac3-joc" -> "DD+"
        a.mime == "audio/ac3" -> "DD"
        a.mime == "audio/flac" -> "FLAC"
        a.mime == "audio/raw" -> "PCM"
        a.mime == "audio/mp4a-latm" -> "AAC"
        a.mime == "audio/opus" -> "Opus"
        else -> null
    }.let { if (it == "DTS:X") null else it } // DTS:X is already named on its own badge
}
