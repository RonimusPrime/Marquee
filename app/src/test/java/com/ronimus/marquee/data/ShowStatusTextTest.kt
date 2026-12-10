package com.ronimus.marquee.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate

class ShowStatusTextTest {
    private val today = LocalDate.of(2026, 12, 10) // a Thursday

    @Test fun nextEpisodeDates() {
        assertEquals("Next episode: S03E05 “The Hunt” — tomorrow on HBO",
            ShowStatusText.line("Returning Series", 3, 5, "The Hunt", "2026-12-11", null, "HBO", today))
        assertEquals("Next episode: S03E06 — Monday (in 4 days)",
            ShowStatusText.line("Returning Series", 3, 6, "Episode 6", "2026-12-14", null, null, today))
        assertEquals("Next episode: S04E01 — Fri, Mar 5, 2027",
            ShowStatusText.line("Returning Series", 4, 1, null, "2027-03-05", null, "", today))
    }

    @Test fun endedAndUnknown() {
        assertEquals("Ended in 2019", ShowStatusText.line("Ended", null, null, null, null, "2019-05-19", null, today))
        assertEquals("Cancelled in 2022", ShowStatusText.line("Canceled", null, null, null, null, "2022-01-02", null, today))
        assertEquals("Returning series on Netflix — no date for the next episode yet", ShowStatusText.line("Returning Series", null, null, null, null, null, "Netflix", today))
        assertNull(ShowStatusText.line(null, null, null, null, null, null, null, today))
    }
}
