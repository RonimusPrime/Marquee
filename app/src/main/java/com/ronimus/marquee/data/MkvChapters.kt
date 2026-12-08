package com.ronimus.marquee.data

/**
 * Reads chapter markers from a Matroska (.mkv/.webm) file. Media3 plays MKV but ignores its
 * chapters, so Marquee reads them itself: only the file's header area is touched (the SeekHead
 * says where Chapters are), a few KB in a typical file.
 */
object MkvChapters {
    data class Chapter(val startMs: Long, val title: String)

    /** Reads [length] bytes at [position]; may return fewer at the end of the file. */
    fun interface Reader { fun read(position: Long, length: Int): ByteArray }

    private const val ID_EBML = 0x1A45DFA3L
    private const val ID_SEGMENT = 0x18538067L
    private const val ID_SEEK_HEAD = 0x114D9B74L
    private const val ID_SEEK = 0x4DBBL
    private const val ID_SEEK_ID = 0x53ABL
    private const val ID_SEEK_POSITION = 0x53ACL
    private const val ID_CHAPTERS = 0x1043A770L
    private const val ID_CLUSTER = 0x1F43B675L
    private const val ID_EDITION = 0x45B9L
    private const val ID_EDITION_HIDDEN = 0x45BDL
    private const val ID_EDITION_DEFAULT = 0x45DBL
    private const val ID_ATOM = 0xB6L
    private const val ID_TIME_START = 0x91L
    private const val ID_ATOM_HIDDEN = 0x98L
    private const val ID_ATOM_ENABLED = 0x4598L
    private const val ID_DISPLAY = 0x80L
    private const val ID_STRING = 0x85L

    /** Chapters are small; anything bigger than this is not a chapter list we want to load. */
    private const val MAX_CHAPTERS_BYTES = 1 shl 20
    private const val UNKNOWN = -1L

    /** The chapters of the first visible edition, in time order; empty if there are none or it isn't MKV. */
    fun read(reader: Reader): List<Chapter> = runCatching { readOrThrow(reader) }.getOrDefault(emptyList())

    private fun readOrThrow(reader: Reader): List<Chapter> {
        var pos = 0L
        val ebml = header(reader, pos) ?: return emptyList()
        if (ebml.id != ID_EBML || ebml.size == UNKNOWN) return emptyList()
        pos = ebml.dataStart + ebml.size
        val segment = header(reader, pos) ?: return emptyList()
        if (segment.id != ID_SEGMENT) return emptyList()
        val segStart = segment.dataStart
        val segEnd = if (segment.size == UNKNOWN) Long.MAX_VALUE else segStart + segment.size

        // Walk the top level until clusters start: Chapters may be there directly, or a SeekHead points to it.
        pos = segStart
        var chaptersAt: Long? = null
        repeat(64) {
            if (pos >= segEnd) return@repeat
            val el = header(reader, pos) ?: return@repeat
            when (el.id) {
                ID_CHAPTERS -> return chapters(reader, el)
                ID_SEEK_HEAD -> if (el.size in 1..MAX_CHAPTERS_BYTES) {
                    seekTo(reader.read(el.dataStart, el.size.toInt()), ID_CHAPTERS)?.let { chaptersAt = segStart + it }
                }
                ID_CLUSTER -> {
                    val at = chaptersAt ?: return emptyList()
                    val ch = header(reader, at) ?: return emptyList()
                    return if (ch.id == ID_CHAPTERS) chapters(reader, ch) else emptyList()
                }
            }
            if (el.size == UNKNOWN) return@repeat
            pos = el.dataStart + el.size
        }
        val at = chaptersAt ?: return emptyList()
        val ch = header(reader, at) ?: return emptyList()
        return if (ch.id == ID_CHAPTERS) chapters(reader, ch) else emptyList()
    }

    private fun chapters(reader: Reader, el: Element): List<Chapter> {
        if (el.size !in 1..MAX_CHAPTERS_BYTES) return emptyList()
        val data = reader.read(el.dataStart, el.size.toInt())
        val editions = children(data, 0, data.size).filter { it.id == ID_EDITION }
        // The default edition if one is flagged, else the first one not hidden.
        val edition = editions.firstOrNull { e -> children(data, e.start, e.end).any { it.id == ID_EDITION_DEFAULT && uint(data, it) == 1L } }
            ?: editions.firstOrNull { e -> children(data, e.start, e.end).none { it.id == ID_EDITION_HIDDEN && uint(data, it) == 1L } }
            ?: return emptyList()
        val list = children(data, edition.start, edition.end).filter { it.id == ID_ATOM }.mapNotNull { atom ->
            val parts = children(data, atom.start, atom.end)
            if (parts.any { it.id == ID_ATOM_HIDDEN && uint(data, it) == 1L }) return@mapNotNull null
            if (parts.any { it.id == ID_ATOM_ENABLED && uint(data, it) == 0L }) return@mapNotNull null
            val startNs = parts.firstOrNull { it.id == ID_TIME_START }?.let { uint(data, it) } ?: return@mapNotNull null
            val name = parts.firstOrNull { it.id == ID_DISPLAY }
                ?.let { d -> children(data, d.start, d.end).firstOrNull { it.id == ID_STRING } }
                ?.let { String(data, it.start, it.end - it.start, Charsets.UTF_8).trim().trimEnd('\u0000') }
                .orEmpty()
            startNs / 1_000_000 to name
        }.sortedBy { it.first }
        return list.mapIndexed { i, (ms, name) -> Chapter(ms, name.ifBlank { "Chapter ${i + 1}" }) }
    }

    /** SeekPosition (relative to the segment's data) of the element with [wanted] ID, from a SeekHead body. */
    private fun seekTo(data: ByteArray, wanted: Long): Long? =
        children(data, 0, data.size).filter { it.id == ID_SEEK }.firstNotNullOfOrNull { seek ->
            val parts = children(data, seek.start, seek.end)
            val id = parts.firstOrNull { it.id == ID_SEEK_ID }?.let { uint(data, it) }
            if (id == wanted) parts.firstOrNull { it.id == ID_SEEK_POSITION }?.let { uint(data, it) } else null
        }

    private val CREDITS = Regex("""(?i)\b(end\s*credits|credits|closing|outro|ending|end titles)\b""")

    /**
     * Where the credits start, from a chapter named like "End Credits" in the last quarter of the
     * film (so an "Opening credits" chapter near the start doesn't count).
     */
    fun creditsStart(chapters: List<Chapter>, durationMs: Long): Long? {
        if (durationMs <= 0) return null
        return chapters.lastOrNull { it.startMs >= durationMs * 3 / 4 && CREDITS.containsMatchIn(it.title) && !it.title.contains("opening", true) }?.startMs
    }

    /** The chapter playing at [positionMs]. */
    fun at(chapters: List<Chapter>, positionMs: Long): Chapter? = chapters.lastOrNull { it.startMs <= positionMs }

    // --- EBML

    private class Element(val id: Long, val size: Long, val dataStart: Long)
    private class Child(val id: Long, val start: Int, val end: Int)

    private fun header(reader: Reader, at: Long): Element? {
        val b = reader.read(at, 12)
        if (b.isEmpty()) return null
        val (id, idLen) = vint(b, 0, keepMarker = true) ?: return null
        val (size, sizeLen) = vint(b, idLen, keepMarker = false) ?: return null
        return Element(id, size, at + idLen + sizeLen)
    }

    private fun children(data: ByteArray, from: Int, to: Int): List<Child> {
        val out = mutableListOf<Child>()
        var p = from
        while (p < to) {
            val (id, idLen) = vint(data, p, keepMarker = true) ?: break
            val (size, sizeLen) = vint(data, p + idLen, keepMarker = false) ?: break
            val start = p + idLen + sizeLen
            if (size == UNKNOWN || size < 0 || start + size > to) break
            out += Child(id, start, (start + size).toInt())
            p = (start + size).toInt()
        }
        return out
    }

    /** A variable-length integer: (value, bytes used). IDs keep their length marker; sizes don't. */
    private fun vint(b: ByteArray, at: Int, keepMarker: Boolean): Pair<Long, Int>? {
        if (at >= b.size) return null
        val first = b[at].toInt() and 0xFF
        if (first == 0) return null
        val len = Integer.numberOfLeadingZeros(first) - 23 // 1..8
        if (len !in 1..8 || at + len > b.size) return null
        var v = if (keepMarker) first.toLong() else (first and (0xFF shr len)).toLong()
        var allOnes = !keepMarker && v == ((1L shl (8 - len)) - 1)
        for (i in 1 until len) {
            val x = b[at + i].toInt() and 0xFF
            if (x != 0xFF) allOnes = false
            v = (v shl 8) or x.toLong()
        }
        return (if (allOnes) UNKNOWN else v) to len
    }

    private fun uint(data: ByteArray, c: Child): Long {
        var v = 0L
        for (i in c.start until c.end) v = (v shl 8) or (data[i].toLong() and 0xFF)
        return v
    }
}
