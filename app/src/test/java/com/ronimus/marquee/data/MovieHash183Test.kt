package com.ronimus.marquee.data

import java.io.EOFException
import org.junit.Assert.*
import org.junit.Test

class MovieHash183Test {
    @Test fun readsExactlyTwoChunksAndHandlesPartialReads() {
        val bytes = ByteArray(196_608) { i -> (i * 17 + i / 97).toByte() }
        var total = 0
        val actual = MovieHash.calculate(bytes.size.toLong()) { out, pos, offset, length ->
            val n = minOf(length, 1379)
            bytes.copyInto(out, offset, pos.toInt(), pos.toInt() + n)
            total += n
            n
        }
        assertEquals("b0085db40a619510", actual)
        assertEquals(131_072, total)
    }

    @Test fun rejectsSmallAndUniformInputs() {
        assertNull(MovieHash.calculate(1024) { _, _, _, _ -> error("must not read") })
        assertNull(MovieHash.calculate(131_072) { out, _, offset, length ->
            out.fill(0, offset, offset + length)
            length
        })
    }

    @Test(expected = EOFException::class)
    fun rejectsTruncatedRead() {
        MovieHash.calculate(131_072) { _, _, _, _ -> -1 }
    }
}
