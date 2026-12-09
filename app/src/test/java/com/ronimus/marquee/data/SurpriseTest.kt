package com.ronimus.marquee.data

import com.ronimus.marquee.model.Meta
import com.ronimus.marquee.model.Movie
import com.ronimus.marquee.model.Progress
import com.ronimus.marquee.model.UserState
import com.ronimus.marquee.model.VideoFile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SurpriseTest {
    private fun m(id: String, rating: Double) = Movie(id, id, 2000, VideoFile(id, "s", "h", "Media", "$id.mkv", 1, 0), Meta(tmdbId = id.hashCode(), rating = rating))
    private val none: ScoreLookup = { null }

    @Test fun skipsWatchedAndStartedPrefersWellRated() {
        val good = (1..5).map { m("g$it", 7.5) }
        val pool = good + m("meh", 5.0) + m("seen", 9.0) + m("half", 9.0)
        val st = UserState(progress = mapOf("seen" to Progress(1, 1, 1, watched = true), "half" to Progress(1_800_000, 6_000_000, 1)))
        repeat(50) { i ->
            val pick = Rows.surprise(pool, st, none, emptySet(), java.util.Random(i.toLong()))!!
            assertTrue(pick.id, pick.id.startsWith("g"))
        }
    }

    @Test fun fallsBackToAnyUnwatchedAndAvoidsRepeats() {
        val pool = listOf(m("a", 5.0), m("b", 6.0))
        val first = Rows.surprise(pool, UserState(), none, emptySet(), java.util.Random(1))!!
        val second = Rows.surprise(pool, UserState(), none, setOf(first.id), java.util.Random(1))!!
        assertTrue(first.id != second.id)
        // Everything already shown: starts over rather than giving up.
        assertTrue(Rows.surprise(pool, UserState(), none, setOf("a", "b"), java.util.Random(1)) != null)
        assertNull(Rows.surprise(emptyList(), UserState(), none, emptySet(), java.util.Random(1)))
    }
}
