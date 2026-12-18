package com.ronimus.marquee.smb

import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class HostSessions190Test {
    @Test fun oldReadFailureCannotCloseFreshConnection() {
        val slots = HostSessions { mutableListOf<String>() }
        val nas = slots.slot("NAS.local")
        nas.locked { it += "original" }
        val old = nas.epoch()
        assertTrue(nas.invalidate(old) { it.clear() })
        nas.locked { it += "replacement" }
        assertFalse(nas.invalidate(old) { it.clear() })
        assertEquals(listOf("replacement"), nas.locked { it.toList() })
        assertEquals(old + 1, nas.epoch())
        // Explicit reconnect still retires the latest connection intentionally.
        assertTrue(nas.invalidate { it.clear() })
        assertTrue(nas.locked { it.isEmpty() })
    }

    @Test fun simultaneousFailuresRetireOnlyOneGeneration() {
        val slot = HostSessions { Unit }.slot("nas")
        val old = slot.epoch()
        val closed = AtomicInteger()
        val start = CountDownLatch(1)
        val workers = Executors.newFixedThreadPool(4)
        try {
            val calls = List(4) {
                workers.submit<Boolean> {
                    assertTrue(start.await(5, TimeUnit.SECONDS))
                    slot.invalidate(old) { closed.incrementAndGet() }
                }
            }
            start.countDown()
            assertEquals(1, calls.count { it.get(5, TimeUnit.SECONDS) })
            assertEquals(1, closed.get())
            assertEquals(old + 1, slot.epoch())
        } finally {
            workers.shutdownNow()
        }
    }

    @Test fun blockedCloseOnOneNasDoesNotLockAnotherNas() {
        val slots = HostSessions { mutableListOf<String>() }
        val bad = slots.slot("offline-nas")
        val good = slots.slot("healthy-nas")
        assertSame(good, slots.slot(" HEALTHY-NAS "))
        assertNotSame(good, bad)
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val workers = Executors.newFixedThreadPool(2)
        try {
            val teardown = workers.submit<Boolean> {
                bad.invalidate {
                    entered.countDown()
                    assertTrue(release.await(5, TimeUnit.SECONDS))
                }
            }
            assertTrue(entered.await(5, TimeUnit.SECONDS))
            val healthyRead = workers.submit<List<String>> { good.locked { it += "playback"; it.toList() } }
            assertEquals(listOf("playback"), healthyRead.get(3, TimeUnit.SECONDS))
            release.countDown()
            assertTrue(teardown.get(5, TimeUnit.SECONDS))
            assertEquals(0L, good.epoch())
        } finally {
            release.countDown()
            workers.shutdownNow()
        }
    }

    @Test fun localArtworkSizeLimitCannotRetireHealthyNas() {
        assertFalse(NasRetry.shouldReconnect(ArtworkTooLargeException(ArtworkLimits.MAX_BYTES)))
    }
}
