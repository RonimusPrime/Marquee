package com.ronimus.marquee.player

import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.Assert.*
import org.junit.Test

class FrameDecodeSession184Test {
    @Test fun failureRetiresDecoderEvenWhenSoftwareRetryIsPossible() = runBlocking {
        var next = 0
        val released = mutableListOf<Int>()
        val session = FrameDecodeSession({ ++next }, {}, { released += it })
        assertEquals(1, session.read(1000) { it })
        assertEquals(1, session.read(1000) { it })
        try {
            session.read<Int>(1000) { throw IllegalStateException("codec failed") }
            fail("Expected codec failure")
        } catch (e: IllegalStateException) {
            assertEquals("codec failed", e.message)
        }
        assertEquals(listOf(1), released)
        assertEquals(2, session.read(1000) { it })
        session.close()
        session.close()
        assertEquals(listOf(1, 2), released)
    }

    @Test fun timeoutAndExternalCancellationBothRetireDecoder() = runBlocking {
        var next = 0
        val released = mutableListOf<Int>()
        val session = FrameDecodeSession({ ++next }, {}, { released += it })
        // Acquire first so the assertions do not depend on a short timer starting the coroutine.
        assertEquals(1, session.read(1000) { it })
        assertNull(session.read<Int>(30) { awaitCancellation() })
        assertEquals(listOf(1), released)
        assertEquals(2, session.read(1000) { it })
        assertNull(withTimeoutOrNull(30) { session.read<Int>(10_000) { awaitCancellation() } })
        assertEquals(listOf(1, 2), released)
        assertEquals(3, session.read(1000) { it })
        session.close()
        assertEquals(listOf(1, 2, 3), released)
    }

    @Test fun preparationFailureReleasesConstructedDecoder() = runBlocking {
        val released = mutableListOf<Int>()
        val session = FrameDecodeSession({ 7 }, { throw IllegalArgumentException("source") }, { released += it })
        try {
            session.read(1000) { it }
            fail("Expected source failure")
        } catch (e: IllegalArgumentException) {
            assertEquals("source", e.message)
        }
        session.close()
        assertEquals(listOf(7), released)
    }
}
