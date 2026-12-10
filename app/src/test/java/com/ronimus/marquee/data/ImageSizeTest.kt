package com.ronimus.marquee.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ImageSizeTest {
    private fun bytes(vararg v: Int) = ByteArray(v.size) { v[it].toByte() }

    @Test fun png() {
        val b = bytes(0x89, 'P'.code, 'N'.code, 'G'.code, 13, 10, 26, 10, 0, 0, 0, 13, 'I'.code, 'H'.code, 'D'.code, 'R'.code,
            0, 0, 0x02, 0xEE, 0, 0, 0x04, 0x65)
        assertEquals(750 to 1125, ImageSize.read(b))
    }

    @Test fun jpegSkipsSegmentsToFrame() {
        // SOI, APP0 (len 16), SOF0: len 17, precision 8, height 1080, width 1920.
        val app0 = intArrayOf(0xFF, 0xE0, 0, 16) + IntArray(14)
        val sof = intArrayOf(0xFF, 0xC0, 0, 17, 8, 0x04, 0x38, 0x07, 0x80) + IntArray(12)
        val b = bytes(0xFF, 0xD8, *app0, *sof)
        assertEquals(1920 to 1080, ImageSize.read(b))
    }

    @Test fun unknownIsNull() {
        assertNull(ImageSize.read(bytes(1, 2, 3, 4, 5)))
        assertNull(ImageSize.read(ByteArray(0)))
    }

    @Test fun posterShape() {
        assertTrue(ImageSize.posterProblem(1920, 1080)!!.startsWith("wide"))
        assertNull(ImageSize.posterProblem(1000, 1500))
        assertTrue(ImageSize.posterProblem(100, 150)!!.startsWith("very small"))
    }
}
