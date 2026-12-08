package com.ronimus.marquee.data

import com.ronimus.marquee.model.Episode
import com.ronimus.marquee.model.Library
import com.ronimus.marquee.model.Meta
import com.ronimus.marquee.model.Movie
import com.ronimus.marquee.model.Progress
import com.ronimus.marquee.model.Show
import com.ronimus.marquee.model.UserState
import com.ronimus.marquee.model.VideoFile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MarathonTest {
    private fun f(k: String) = VideoFile(k, "s", "h", "Media", "$k.mkv", 1, 0)
    private fun m(id: String, year: Int, coll: Int? = 8091) = Movie(id, id, year, f(id), Meta(tmdbId = year, collectionId = coll, collectionName = "Alien"))
    private val alien = m("alien", 1979)
    private val aliens = m("aliens", 1986)
    private val alien3 = m("alien3", 1992)
    private val heat = m("heat", 1995, coll = null)
    private val lib = Library(listOf(alien, aliens, alien3, heat), emptyList())
    private fun watched(vararg ids: String) = UserState(progress = ids.associateWith { Progress(1, 1, 1, watched = true) })

    @Test fun nextIsTheFollowingFilm() {
        val c = Rows.collectionOf(alien, lib, UserState())
        assertEquals("aliens", Rows.nextInCollection(alien, c, UserState())?.id)
        assertEquals("alien3", Rows.nextInCollection(aliens, c, UserState())?.id)
        assertNull(Rows.nextInCollection(alien3, c, UserState()))
        assertNull(Rows.collectionOf(heat, lib, UserState()))
    }

    @Test fun skipsWatchedFilmsUnlessAllAre() {
        val st = watched("aliens")
        assertEquals("alien3", Rows.nextInCollection(alien, Rows.collectionOf(alien, lib, st), st)?.id)
        val all = watched("aliens", "alien3")
        assertEquals("aliens", Rows.nextInCollection(alien, Rows.collectionOf(alien, lib, all), all)?.id)
    }

    @Test fun shuffleKeepsEveryEpisodeAndIsStablePerSeed() {
        val show = Show("s", "S", 2000, (1..12).map { Episode(1, it, f("e$it")) }, null)
        val a = Rows.shuffled(show, 42)
        assertEquals(show.episodes.toSet(), a.toSet())
        assertEquals(a, Rows.shuffled(show, 42))
        assertNotEquals(show.episodes, a)
    }
}
