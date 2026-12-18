package com.ronimus.marquee.smb

import org.junit.Assert.*
import org.junit.Test
import java.io.EOFException
import java.io.FileNotFoundException
import java.io.IOException
import java.net.SocketTimeoutException
import java.util.concurrent.CancellationException

class NasReliability189Test {
    @Test fun serverFileErrorsDoNotReconnectTheEntireNas() {
        listOf(
            "STATUS_OBJECT_NAME_NOT_FOUND", "STATUS_OBJECT_PATH_NOT_FOUND",
            "STATUS_ACCESS_DENIED", "STATUS_SHARING_VIOLATION", "STATUS_BAD_NETWORK_NAME",
            "STATUS_DISK_FULL", "STATUS_INVALID_HANDLE", "STATUS_FILE_CLOSED",
        ).forEach { assertFalse(it, NasRetry.reconnectForStatus(it)) }
        assertFalse(NasRetry.reconnectForStatus(null))
        assertFalse(NasRetry.shouldReconnect(ShareMissingException("nas", "video")))
        assertFalse(NasRetry.shouldReconnect(SmbAccessException("Sign-in to nas failed")))
        assertFalse(NasRetry.shouldReconnect(IOException("wrapped", FileNotFoundException("poster.jpg"))))
        assertFalse(NasRetry.shouldReconnect(MediaTruncatedException()))
        assertFalse(NasRetry.shouldReconnect(CancellationException()))
        assertFalse(NasRetry.shouldReconnect(InterruptedException()))
    }

    @Test fun staleSessionOrTransportErrorsStillReconnect() {
        listOf("STATUS_NETWORK_NAME_DELETED", "STATUS_USER_SESSION_DELETED", "STATUS_NETWORK_SESSION_EXPIRED",
            "STATUS_CONNECTION_RESET", "STATUS_IO_TIMEOUT").forEach { assertTrue(it, NasRetry.reconnectForStatus(it)) }
        assertTrue(NasRetry.shouldReconnect(IOException("wrapped", SocketTimeoutException())))
        assertTrue(NasRetry.shouldReconnect(SmbAccessException("Can't reach nas")))
        assertTrue(NasRetry.shouldReconnect(IOException("transport", EOFException("socket closed"))))
    }

    @Test fun artworkReadsAreBoundedEvenWithoutAReportedSize() {
        val small = ByteArray(31) { it.toByte() }
        assertArrayEquals(small, ArtworkLimits.read(small.inputStream(), 32))
        val exact = ByteArray(32) { it.toByte() }
        assertArrayEquals(exact, ArtworkLimits.read(exact.inputStream(), 32))
        val oversize = ByteArray(128).inputStream()
        assertThrows(IOException::class.java) { ArtworkLimits.read(oversize, 32) }
        assertEquals(95, oversize.available()) // exactly limit + one byte consumed
    }

    @Test fun samplesLargePortraitLandscapeAndExtremeDimensions() {
        assertEquals(1, ArtworkLimits.sampleSize(600, 900))
        assertEquals(1, ArtworkLimits.sampleSize(1600, 900))
        assertEquals(4, ArtworkLimits.sampleSize(2400, 3600))
        assertEquals(2, ArtworkLimits.sampleSize(3840, 2160))
        assertTrue(ArtworkLimits.sampleSize(800, 12000) >= 8)
        val factor = ArtworkLimits.sampleSize(Int.MAX_VALUE, Int.MAX_VALUE)
        assertTrue(factor > 1 && factor.countOneBits() == 1)
        val dimension = (Int.MAX_VALUE.toLong() + factor - 1) / factor
        assertTrue(dimension * dimension <= 3_000_000L)
    }
}
