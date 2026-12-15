package com.ronimus.marquee.player

import org.junit.Assert.*
import org.junit.Test

class Startup173Test {
    @Test fun orphanReleaseCannotActivateNewPlayer() {
        val guard = StartupKeyGuard(emptySet())
        assertTrue(guard.consume(23, false, 0))
        assertFalse(guard.consume(23, true, 0))
        assertFalse(guard.consume(23, false, 0))
        assertTrue(guard.consume(23, false, 0))
    }
    @Test fun startupHistoryIsBounded() {
        val trace = StartupTrace(2)
        trace.add("one")
        trace.add("two")
        trace.add("three")
        assertEquals(2, trace.snapshot().size)
        assertTrue(trace.snapshot().first().endsWith("two"))
        assertTrue(trace.snapshot().last().endsWith("three"))
    }
}
