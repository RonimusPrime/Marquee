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

class HelpTest {
    @org.junit.Test fun topicsAreWellFormed() {
        org.junit.Assert.assertEquals(Help.topics.size, Help.topics.map { it.id }.toSet().size)
        Help.topics.forEach { t ->
            org.junit.Assert.assertTrue(t.items.isNotEmpty())
            org.junit.Assert.assertEquals(t.items.size, t.items.map { it.question }.toSet().size)
        }
    }

    @org.junit.Test fun searchNeedsEveryWord() {
        val hits = Help.search("time LEFT")
        org.junit.Assert.assertTrue(hits.any { it.second.question == "How much is left?" })
        org.junit.Assert.assertTrue(Help.search("   ").isEmpty())
        org.junit.Assert.assertTrue(Help.search("zebra quokka").isEmpty())
    }

    /** "Settings → Section → Row" in an answer must name a real section and row, so Help can't drift from the UI. */
    @org.junit.Test fun settingsPathsExist() {
        val rel = "src/main/java/com/ronimus/marquee/ui/SettingsScreen.kt"
        val file = listOf(rel, "app/$rel", "/home/claude/marquee/app/$rel").map { java.io.File(it) }.firstOrNull { it.exists() } ?: return
        val src = file.readText()
        val sections = Regex("""section\("([^"]+)"\)""").findAll(src).map { it.groupValues[1] }.toList()
        val literals = Regex(""""([A-Z][^"$]{3,})"""").findAll(src).map { it.groupValues[1] }.toList()
        val bad = mutableListOf<String>()
        val arrow = "Settings → "
        Help.topics.flatMap { it.items }.forEach { item ->
            var at = item.answer.indexOf(arrow)
            while (at >= 0) {
                val rest = item.answer.substring(at + arrow.length)
                // "the TV's Settings → …" is Android's own Settings app, not Marquee's.
                if (!item.answer.substring(0, at).endsWith("TV's ")) {
                    val section = sections.filter { rest.startsWith(it) }.maxByOrNull { it.length }
                    if (section == null) bad += "section in '${rest.take(30)}' (${item.question})"
                    else if (rest.startsWith("$section → ")) {
                        val row = rest.substring(section.length + 3)
                        if (literals.none { row.startsWith(it) }) bad += "row '${row.take(30)}' (${item.question})"
                    }
                }
                at = item.answer.indexOf(arrow, at + 1)
            }
        }
        org.junit.Assert.assertEquals("", bad.joinToString("\n"))
    }
}

class BackdropFileTest {
    @org.junit.Test fun filmsGoBesideTheVideo() {
        org.junit.Assert.assertEquals("Movies/Nintendo Quest (2015)/Nintendo Quest (2015)-fanart.jpg",
            BackdropFile.target("Movies/Nintendo Quest (2015)/Nintendo Quest (2015).mkv", false) { false })
        org.junit.Assert.assertEquals("Movies/A (1946)-backdrop.jpg",
            BackdropFile.target("/Movies/A (1946).mp4", false) { it.endsWith("-fanart.jpg") })
        org.junit.Assert.assertEquals(null, BackdropFile.target("Movies/A.mkv", false) { true })
    }

    @org.junit.Test fun showsGoInTheShowFolder() {
        org.junit.Assert.assertEquals("TV/Show/fanart.jpg", BackdropFile.target("TV/Show/Season 01/Show - S01E01.mkv", true) { false })
        org.junit.Assert.assertEquals("TV/Show/fanart.jpg", BackdropFile.target("TV/Show/Show - S01E01.mkv", true) { false })
        org.junit.Assert.assertEquals(null, BackdropFile.target("Show - S01E01.mkv", true) { false })
    }

    @org.junit.Test fun positionsStayInTheMiddle() {
        val p = BackdropFile.positions(100 * 60_000L)
        org.junit.Assert.assertEquals(6, p.size)
        org.junit.Assert.assertEquals(12 * 60_000L, p.first())
        org.junit.Assert.assertEquals(72 * 60_000L, p.last())
    }
}
