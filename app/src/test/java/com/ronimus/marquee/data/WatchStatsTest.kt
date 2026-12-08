package com.ronimus.marquee.data

import com.ronimus.marquee.model.CastMember
import com.ronimus.marquee.model.Episode
import com.ronimus.marquee.model.Library
import com.ronimus.marquee.model.Meta
import com.ronimus.marquee.model.Movie
import com.ronimus.marquee.model.Progress
import com.ronimus.marquee.model.Show
import com.ronimus.marquee.model.UserState
import com.ronimus.marquee.model.VideoFile
import org.junit.Assert.assertEquals
import org.junit.Test

class WatchStatsTest {
    private fun f(k: String, size: Long = 10) = VideoFile(k, "s", "h", "Media", "$k.mkv", size, 0)
    private val sigourney = CastMember(1, "Sigourney Weaver")
    private val alien = Movie("alien", "Alien", 1979, f("alien"), Meta(tmdbId = 1, genres = listOf("Horror", "Science Fiction"), runtimeMin = 117, people = listOf(sigourney)))
    private val aliens = Movie("aliens", "Aliens", 1986, f("aliens"), Meta(tmdbId = 2, genres = listOf("Action", "Science Fiction"), runtimeMin = 137, people = listOf(sigourney)))
    private val heat = Movie("heat", "Heat", 1995, f("heat"), Meta(tmdbId = 3, genres = listOf("Crime")))
    private val lis = Show("lis", "Lost in Space", 2018, listOf(Episode(1, 1, f("e1")), Episode(1, 2, f("e2")), Episode(1, 3, f("e3"))), Meta(tmdbId = 4, genres = listOf("Sci-Fi & Fantasy")))
    private val lib = Library(listOf(alien, aliens, heat), listOf(lis))
    private val hour = 3_600_000L

    @Test fun countsFinishedAndPartlyWatchedInRange() {
        val st = UserState(progress = mapOf(
            "alien" to Progress(2 * hour, 2 * hour, 1_000, watched = true),
            "aliens" to Progress(2 * hour, 2 * hour, 2_000, watched = true),
            "heat" to Progress(hour, 3 * hour, 3_000),              // under way: 1 h counted
            "e1" to Progress(hour, hour, 1_500, watched = true),
            "e2" to Progress(hour, hour, 99_999, watched = true),  // outside the range
        ))
        val s = WatchStats.compute(lib, st, 0, 10_000) { 1 }
        assertEquals(2, s.films)
        assertEquals(1, s.episodes)
        assertEquals(6.0, s.hours, 0.001)
        assertEquals("Science Fiction" to 4.0, s.topGenres.first())
        assertEquals(listOf("Sigourney Weaver" to 2), s.topActors)
        assertEquals("Lost in Space" to 1, s.topShow)
        assertEquals("Aliens" to 137, s.longestFilm)
        val t = WatchStats.totals(lib, st)
        assertEquals(3, t.films); assertEquals(3, t.episodes); assertEquals(2, t.filmsWatched); assertEquals(2, t.episodesWatched); assertEquals(60L, t.bytes)
    }

    @Test fun historyCountsRewatchesAndMergesWithOldPlays() {
        var st = UserState()
        // Alien watched twice: first viewing logged, progress then reset by a rewatch, logged again.
        val p1 = Progress(0, 2 * hour, 1_000, watched = true)
        st = History.afterProgress(st.copy(progress = mapOf("alien" to p1)), "alien", null, p1, 1_000)
        val p2mid = Progress(hour, 2 * hour, 5_000)
        st = st.copy(progress = mapOf("alien" to p2mid))
        val p2 = Progress(0, 2 * hour, 6_000, watched = true)
        st = History.afterProgress(st.copy(progress = mapOf("alien" to p2)), "alien", p2mid, p2, 6_000)
        // Recording progress again while already watched adds nothing.
        st = History.afterProgress(st, "alien", p2, p2.copy(updatedMs = 6_500), 6_500)
        assertEquals(2, History.entries(st).size)
        // An old play from before the history: Aliens watched, no entry.
        st = st.copy(progress = st.progress + ("aliens" to Progress(0, 2 * hour, 3_000, watched = true)))
        val s = WatchStats.compute(lib, st, 0, 10_000) { 1 }
        assertEquals(3, s.films)       // two Alien viewings + Aliens
        assertEquals(6.0, s.hours, 0.001)
        // Removing an entry: gone from stats, and the removal wins when merged with another device's copy.
        val id = History.entries(st).first().first
        val removed = History.remove(st, id, 7_000)
        assertEquals(1, History.entries(StateMerge.merge(st, removed)).size)
        assertEquals(2, WatchStats.compute(lib, removed, 0, 10_000) { 1 }.films)
        // A file moved: its entries follow.
        val moved = History.rekey(removed, 8_000) { if (it == "alien") "alien-new" else null }
        assertEquals(listOf("alien-new"), History.entries(moved).map { it.second.fileKey })
    }
}
