package com.ronimus.marquee.player

import org.junit.Assert.*
import org.junit.Test

class SubtitleTiming182Test {
    @Test fun stretchCorrectsIncreasingLeadWithoutChangingVideoClock() {
        val timing = SubtitleTiming(delayMs = 250, stretchBps = 10)
        assertEquals(250L, timing.dueAt(0))
        assertEquals(1_802_050L, timing.dueAt(1_800_000))
        assertEquals(3_603_850L, timing.dueAt(3_600_000))
    }

    @Test fun cueAndItsClearFollowTheSameMediaClockMapping() {
        val history = SubtitleCueHistory<String>()
        history.append(1_000L, "line", 16)
        history.append(3_000L, "", 16)
        val timing = SubtitleTiming(500, 100)
        assertNull(history.current(1_509, timing))
        assertEquals("line", history.current(1_510, timing)?.value)
        assertEquals(3_530L, history.next(2_000, timing))
        assertEquals("", history.current(3_530, timing)?.value)
    }

    @Test fun seekClearsOldCuesAndLimitsMemory() {
        val history = SubtitleCueHistory<String>(maxEntries = 3, maxWeight = 8)
        history.append(100, "one", 4)
        history.append(200, "two", 4)
        history.append(300, "three", 4)
        assertTrue(history.limited)
        assertNull(history.current(100, SubtitleTiming()))
        assertEquals("three", history.current(300, SubtitleTiming())?.value)
        history.clear()
        assertFalse(history.limited)
        assertNull(history.current(300, SubtitleTiming()))
    }

    @Test fun pruneKeepsTheActivePrecedingState() {
        val history = SubtitleCueHistory<String>()
        history.append(100, "first", 1)
        history.append(200, "second", 1)
        history.append(400, "", 1)
        history.prune(300)
        assertEquals("second", history.current(350, SubtitleTiming())?.value)
        assertEquals("", history.current(400, SubtitleTiming())?.value)
    }
}
