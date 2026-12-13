package com.ronimus.marquee.data

import org.junit.Assert.*
import org.junit.Test

class PlaybackDoctorTest {
    @Test fun averageUsesBitsPerSecond() {
        assertEquals(80_000_000L, PlaybackDoctor.averageBitrate(10_000_000, 1000))
        assertNull(PlaybackDoctor.averageBitrate(10, 0))
        assertNull(PlaybackDoctor.averageBitrate(0, 100))
    }
    @Test fun lowNetworkHeadroomIsAdvisory() {
        assertTrue(PlaybackDoctor.hints(80_000_000, 85_000_000, 1000, 0, true, true).any { it.contains("headroom") })
        assertFalse(PlaybackDoctor.hints(80_000_000, 85_000_000, 1000, 0, true, false).any { it.contains("headroom") })
    }
    @Test fun unknownBandwidthDoesNotInventWarning() {
        assertFalse(PlaybackDoctor.hints(80_000_000, 0, 10000, 0, false, true).any { it.contains("headroom") })
    }
}
