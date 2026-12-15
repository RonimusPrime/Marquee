package com.ronimus.marquee.player

import org.junit.Assert.assertEquals
import org.junit.Test

class SubtitleDiagnostics177Test {
    @Test fun countsTextBitmapAndClearEventsWithoutStoringCueText() {
        val trace = StartupTrace()
        trace.recordCues(2, 0)
        trace.recordCues(1, 1)
        trace.recordCues(0, 0)
        assertEquals(3L, trace.cueUpdates)
        assertEquals(1L, trace.bitmapCueUpdates)
        assertEquals(0, trace.activeCues)
        assertEquals(emptyList<String>(), trace.snapshot())
    }
}
