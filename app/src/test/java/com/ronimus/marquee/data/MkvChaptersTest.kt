package com.ronimus.marquee.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream

class MkvChaptersTest {
    // --- a tiny EBML writer for building test files

    private fun id(v: Long): ByteArray {
        val n = when { v > 0xFFFFFF -> 4; v > 0xFFFF -> 3; v > 0xFF -> 2; else -> 1 }
        return ByteArray(n) { i -> (v shr (8 * (n - 1 - i))).toByte() }
    }
    private fun size(v: Int): ByteArray = byteArrayOf(0x10, (v shr 16).toByte(), (v shr 8).toByte(), v.toByte()) // 4-byte vint
    private fun el(i: Long, vararg body: ByteArray): ByteArray {
        val data = body.fold(ByteArray(0)) { a, b -> a + b }
        return id(i) + size(data.size) + data
    }
    private fun uint(i: Long, v: Long): ByteArray = el(i, ByteArray(8) { k -> (v shr (8 * (7 - k))).toByte() })
    private fun str(i: Long, v: String): ByteArray = el(i, v.toByteArray())
    private fun atom(ms: Long, name: String?, hidden: Boolean = false): ByteArray {
        val parts = mutableListOf(uint(0x91, ms * 1_000_000))
        if (hidden) parts += uint(0x98, 1)
        if (name != null) parts += el(0x80, str(0x85, name), str(0x437C, "eng"))
        return el(0xB6, *parts.toTypedArray())
    }

    private fun reader(bytes: ByteArray) = MkvChapters.Reader { pos, len ->
        if (pos >= bytes.size) ByteArray(0) else bytes.copyOfRange(pos.toInt(), minOf(bytes.size, pos.toInt() + len))
    }

    private val ebmlHeader = el(0x1A45DFA3, str(0x4282, "matroska"))
    private val chapters = el(
        0x1043A770,
        el(0x45B9, uint(0x45BD, 1), atom(0, "Hidden edition")), // hidden edition: skipped
        el(0x45B9, atom(0, "Opening"), atom(600_000, null), atom(5_400_000, "End Credits"), atom(100, "secret", hidden = true)),
    )

    @Test fun readsChaptersPlacedBeforeClusters() {
        val segment = el(0x18538067, el(0x1549A966, uint(0x2AD7B1, 1_000_000)), chapters, el(0x1F43B675, byteArrayOf(1, 2, 3)))
        val list = MkvChapters.read(reader(ebmlHeader + segment))
        assertEquals(listOf(0L to "Opening", 600_000L to "Chapter 2", 5_400_000L to "End Credits"), list.map { it.startMs to it.title })
    }

    @Test fun followsTheSeekHeadToChaptersAfterClusters() {
        // SeekHead, then a cluster, then Chapters at the end; the seek position is relative to the segment's data.
        val clusters = el(0x1F43B675, ByteArray(500))
        fun seekHead(pos: Long) = el(0x114D9B74, el(0x4DBB, el(0x53AB, id(0x1043A770)), uint(0x53AC, pos)))
        val headLen = seekHead(0).size
        val body = seekHead((headLen + clusters.size).toLong()) + clusters + chapters
        val file = ebmlHeader + el(0x18538067, body)
        assertEquals(3, MkvChapters.read(reader(file)).size)
    }

    @Test fun notMkvOrNoChaptersGivesNothing() {
        assertTrue(MkvChapters.read(reader("not a video file at all".toByteArray())).isEmpty())
        val noChapters = ebmlHeader + el(0x18538067, el(0x1F43B675, ByteArray(10)))
        assertTrue(MkvChapters.read(reader(noChapters)).isEmpty())
    }

    @Test fun creditsOnlyNearTheEnd() {
        val ch = listOf(MkvChapters.Chapter(0, "Opening Credits"), MkvChapters.Chapter(60_000, "Act 1"), MkvChapters.Chapter(6_500_000, "End Credits"))
        assertEquals(6_500_000L, MkvChapters.creditsStart(ch, 7_000_000))
        assertNull(MkvChapters.creditsStart(ch.take(2), 7_000_000))
        assertEquals("Act 1", MkvChapters.at(ch, 100_000)?.title)
    }

    @Test fun readsTracksThroughSeekHead() {
        val tracks = el(0x1654AE6B,
            el(0xAE, uint(0x83, 1), str(0x86, "V_MPEGH/ISO/HEVC")),
            el(0xAE, uint(0x83, 2), str(0x86, "A_TRUEHD"), str(0x22B59C, "jpn"), uint(0x88, 1), el(0xE1, uint(0x9F, 8))),
            el(0xAE, uint(0x83, 2), str(0x86, "A_AC3"), el(0xE1, uint(0x9F, 2))), // no language: English by default
            el(0xAE, uint(0x83, 17), str(0x86, "S_TEXT/UTF8"), str(0x22B59C, "eng"), uint(0x55AA, 1), str(0x536E, "Forced")),
        )
        val head = el(0x114D9B74, el(0x4DBB, uint(0x53AB, 0x1654AE6B), uint(0x53AC, 0)))
        // SeekHead says Tracks is at segment offset 0... place Tracks first, then the SeekHead and a cluster.
        val body = tracks + head + el(0x1F43B675, uint(0xE7, 0))
        val file = ebmlHeader + el(0x18538067, body)
        val t = MkvChapters.tracks(reader(file))!!
        assertEquals(listOf(1, 2, 2, 17), t.map { it.type })
        assertEquals("jpn", t[1].language); assertEquals(8, t[1].channels); assertEquals("A_TRUEHD", t[1].codec)
        assertEquals("eng", t[2].language); assertEquals(2, t[2].channels)
        assertTrue(t[3].forced)
        assertEquals(null, MkvChapters.tracks(reader(byteArrayOf(1, 2, 3, 4))))
    }
}
