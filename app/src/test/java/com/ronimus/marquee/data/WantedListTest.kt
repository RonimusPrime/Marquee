package com.ronimus.marquee.data

import com.ronimus.marquee.model.Library
import com.ronimus.marquee.model.Meta
import com.ronimus.marquee.model.Movie
import com.ronimus.marquee.model.UserState
import com.ronimus.marquee.model.VideoFile
import com.ronimus.marquee.model.Wanted
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WantedListTest {
    private val aliens = Wanted(679, false, "Aliens", 1986, releaseDate = "1986-07-18")
    private val future = Wanted(999, false, "Alien 9", 2027, releaseDate = "2027-05-01")
    private val show = Wanted(679, true, "Same id, a show", 2020, releaseDate = "2020-01-01")
    private val today = "2026-12-08"

    @Test fun toggleAddsAndRemoves() {
        var s = WantedList.toggle(UserState(), aliens, 10)
        assertTrue(WantedList.has(s, 679, false)); assertFalse(WantedList.has(s, 679, true))
        s = WantedList.toggle(s, aliens, 20)
        assertFalse(WantedList.has(s, 679, false))
        assertEquals(20L, s.wanted["movie:679"]!!.updatedMs) // tombstone kept for sync
    }

    @Test fun activeOrdersReleasedThenUpcoming() {
        var s = UserState()
        s = WantedList.toggle(s, future, 1); s = WantedList.toggle(s, aliens, 2); s = WantedList.toggle(s, show, 3)
        assertEquals(listOf("Same id, a show", "Aliens", "Alien 9"), WantedList.active(s, today).map { it.title })
        val txt = WantedList.text(WantedList.active(s, today), today)
        assertTrue(txt.contains("Out now (2)") && txt.contains("Coming (1)") && txt.contains("Alien 9  2027-05-01"))
    }

    @Test fun arrivalsMatchKindAndAreMarked() {
        var s = WantedList.toggle(WantedList.toggle(UserState(), aliens, 1), show, 1)
        val lib = Library(listOf(Movie("aliens", "Aliens", 1986, VideoFile("k", "s", "h", "Media", "Aliens.mkv", 1, 0), Meta(tmdbId = 679))), emptyList())
        val got = WantedList.arrivals(s, lib)
        assertEquals(listOf(false), got.map { it.isShow })
        s = WantedList.markArrived(s, got, 100)
        assertFalse(WantedList.has(s, 679, false)); assertTrue(WantedList.has(s, 679, true))
        assertEquals(listOf("Aliens"), WantedList.recentlyArrived(s, 200).map { it.title })
        assertTrue(WantedList.arrivals(s, lib).isEmpty())
    }

    @Test fun mergeNewerWinsTieKeepsOn() {
        val a = WantedList.toggle(UserState(), aliens, 10)
        val b = WantedList.toggle(a, aliens, 20)
        assertFalse(StateMerge.merge(a, b).wanted["movie:679"]!!.on)
        assertFalse(StateMerge.merge(b, a).wanted["movie:679"]!!.on)
    }
}
