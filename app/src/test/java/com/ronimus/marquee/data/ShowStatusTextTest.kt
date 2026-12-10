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

class UpcomingRowTest {
    private fun f(k: String) = com.ronimus.marquee.model.VideoFile(k, "s", "h", "Media", "$k.mkv", 1, 0)
    private fun show(id: String) = com.ronimus.marquee.model.Show(id, id, 2020, listOf(com.ronimus.marquee.model.Episode(1, 1, f(id))), null)

    @org.junit.Test fun soonestFirstWithinAWeek() {
        val pool = listOf(show("a"), show("b"), show("c"), show("d"))
        val airs = mapOf("a" to "2026-12-15", "b" to "2026-12-10", "c" to "2026-12-30", "d" to "2026-12-01")
        val row = Rows.upcoming(pool, airs, "2026-12-10")!!
        org.junit.Assert.assertEquals(listOf("b", "a"), row.items.map { it.id })
        org.junit.Assert.assertNull(Rows.upcoming(pool, emptyMap(), "2026-12-10"))
        org.junit.Assert.assertNull(Rows.upcoming(pool, mapOf("c" to "2026-12-30"), "2026-12-10"))
    }
}

class VoicePickTest {
    private fun f(k: String) = com.ronimus.marquee.model.VideoFile(k, "s", "h", "Media", "$k.mkv", 1, 0)
    private fun m(id: String, t: String, y: Int) = com.ronimus.marquee.model.Movie(id, t, y, f(id), null)

    @org.junit.Test fun picksExactOrOnlyResult() {
        val aliens = m("a", "Aliens", 1986); val alien = m("b", "Alien", 1979); val romulus = m("c", "Alien: Romulus", 2024)
        org.junit.Assert.assertEquals("a", LibrarySearch.voicePick(listOf(alien, aliens, romulus), "aliens")?.id)
        org.junit.Assert.assertEquals("b", LibrarySearch.voicePick(listOf(alien, aliens, romulus), "Alien")?.id)
        org.junit.Assert.assertNull(LibrarySearch.voicePick(listOf(alien, romulus), "alien movies"))
        org.junit.Assert.assertEquals("c", LibrarySearch.voicePick(listOf(romulus), "romulus")?.id)
        // Same title twice: the newer one.
        val fog1 = m("f1", "The Fog", 1980); val fog2 = m("f2", "The Fog", 2005)
        org.junit.Assert.assertEquals("f2", LibrarySearch.voicePick(listOf(fog1, fog2), "the fog")?.id)
        org.junit.Assert.assertEquals("f1", LibrarySearch.voicePick(listOf(fog1, fog2), "the fog 1980")?.id)
    }
}

class WatchAgainTest {
    private fun f(k: String) = com.ronimus.marquee.model.VideoFile(k, "s", "h", "Media", "$k.mkv", 1, 0)
    private fun m(id: String) = com.ronimus.marquee.model.Movie(id, id, 2000, f(id), null)

    @org.junit.Test fun finishedFilmsNewestFirstOptIn() {
        val films = listOf(m("a"), m("b"), m("c"), m("d"))
        val p = { t: Long -> com.ronimus.marquee.model.Progress(1, 1, t, watched = true) }
        val st = com.ronimus.marquee.model.UserState(progress = mapOf("a" to p(10), "b" to p(30), "c" to p(20)))
        val rows = Rows.build(com.ronimus.marquee.model.Library(films, emptyList()), st, HomeTab.HOME)
        org.junit.Assert.assertEquals(listOf("b", "c", "a"), rows.first { it.title == HomeLayout.AGAIN }.items.map { it.id })
        org.junit.Assert.assertTrue(HomeLayout.isOptIn(HomeLayout.AGAIN))
    }
}

class TimeLeftTest {
    @org.junit.Test fun wording() {
        org.junit.Assert.assertEquals("1 h 12 min left", TimeLeft.left(72 * 60_000L))
        org.junit.Assert.assertEquals("52 min left", TimeLeft.left(52 * 60_000L + 10_000))
        org.junit.Assert.assertEquals("2 h left", TimeLeft.left(120 * 60_000L))
        org.junit.Assert.assertEquals("under a minute left", TimeLeft.left(20_000))
        org.junit.Assert.assertEquals("ending", TimeLeft.left(0))
    }
}
