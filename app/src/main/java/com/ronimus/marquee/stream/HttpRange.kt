package com.ronimus.marquee.stream

/** Inclusive byte range resolved against a known file size. */
data class ByteRange(val start: Long, val endInclusive: Long) {
    val length: Long get() = endInclusive - start + 1
}

sealed interface RangeResult {
    data object Full : RangeResult
    data class Partial(val range: ByteRange) : RangeResult
    data object Unsatisfiable : RangeResult
}

object HttpRange {
    private val SINGLE = Regex("""^\s*bytes\s*=\s*(\d*)\s*-\s*(\d*)\s*$""", RegexOption.IGNORE_CASE)

    /**
     * Parses a Range header (RFC 9110). Only single ranges are honoured; multi-range requests
     * get the full body, which every video player accepts.
     */
    fun parse(header: String?, size: Long): RangeResult {
        if (header.isNullOrBlank() || header.contains(',')) return RangeResult.Full
        val m = SINGLE.matchEntire(header) ?: return RangeResult.Full
        val (a, b) = m.destructured
        if (size <= 0) return RangeResult.Unsatisfiable
        return when {
            a.isEmpty() && b.isEmpty() -> RangeResult.Full
            a.isEmpty() -> {
                val suffix = b.toLongOrNull() ?: return RangeResult.Full
                if (suffix == 0L) RangeResult.Unsatisfiable
                else RangeResult.Partial(ByteRange((size - suffix).coerceAtLeast(0), size - 1))
            }
            else -> {
                val start = a.toLongOrNull() ?: return RangeResult.Full
                if (start >= size) return RangeResult.Unsatisfiable
                val end = if (b.isEmpty()) size - 1 else (b.toLongOrNull() ?: return RangeResult.Full).coerceAtMost(size - 1)
                if (end < start) RangeResult.Full else RangeResult.Partial(ByteRange(start, end))
            }
        }
    }

    fun mimeType(fileName: String): String = when (fileName.substringAfterLast('.', "").lowercase()) {
        "mkv" -> "video/x-matroska"
        "mp4", "m4v" -> "video/mp4"
        "webm" -> "video/webm"
        "avi" -> "video/x-msvideo"
        "mov" -> "video/quicktime"
        "ts", "m2ts" -> "video/mp2t"
        "mpg", "mpeg" -> "video/mpeg"
        "wmv" -> "video/x-ms-wmv"
        "flv" -> "video/x-flv"
        "srt" -> "application/x-subrip"
        "vtt" -> "text/vtt"
        "ass", "ssa" -> "text/x-ssa"
        else -> "application/octet-stream"
    }
}
