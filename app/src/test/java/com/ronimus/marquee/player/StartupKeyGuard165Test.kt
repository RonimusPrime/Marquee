package com.ronimus.marquee.player

import org.junit.Assert.*
import org.junit.Test

class StartupKeyGuard165Test {
    @Test fun inheritedPressCannotPauseNewPlayer() {
        val guard = StartupKeyGuard(setOf(23))
        assertTrue(guard.consume(23, true, 1))
        assertTrue(guard.consume(23, false, 0))
        assertFalse(guard.consume(23, true, 0))
        assertFalse(guard.consume(23, false, 0))
    }
    @Test fun freshPressWorksEvenIfOldReleaseWasLost() {
        val guard = StartupKeyGuard(setOf(23))
        assertFalse(guard.consume(23, true, 0))
        assertFalse(guard.consume(23, false, 0))
    }
    @Test fun repeatCannotTogglePlayback() {
        assertTrue(StartupKeyGuard(emptySet()).consume(23, true, 2))
    }
}
