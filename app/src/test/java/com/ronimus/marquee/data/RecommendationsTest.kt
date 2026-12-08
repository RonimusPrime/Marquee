package com.ronimus.marquee.data

import com.ronimus.marquee.model.Meta
import com.ronimus.marquee.model.Movie
import com.ronimus.marquee.model.Progress
import com.ronimus.marquee.model.UserState
import com.ronimus.marquee.model.VideoFile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RecommendationsTest {
    private fun m(id: String, tmdb: Int) = Movie(id, id, 2000, VideoFile(id, "s", "h", "Media", "$id.mkv", 1, 0), Meta(tmdbId = tmdb))
    private val alien = m("alien", 348); private val aliens = m("aliens", 679); private val a3 = m("alien3", 8077)
    private val prom = m("prometheus", 70981); private val heat = m("heat", 949); private val noTmdb = m("x", 0)
    private val pool = listOf(alien, aliens, a3, prom, heat, noTmdb)

    private fun st(vararg p: Pair<String, Progress>) = UserState(progress = mapOf(*p))

    @Test fun seedsAreRecentWatchedOrWellUnderWay() {
        val s = st("alien" to Progress(1, 1, 100, watched = true), "heat" to Progress(10, 100, 300), "prometheus" to Progress(50, 100, 200))
        // heat is only 10% in: not a seed.
        assertEquals(listOf("prometheus", "alien"), Recommendations.seeds(pool, s).map { it.id })
    }

    @Test fun rowsOnlyOwnedUnwatchedAndNotRepeated() {
        val s = st("alien" to Progress(1, 1, 100, watched = true), "aliens" to Progress(1, 1, 50, watched = true), "prometheus" to Progress(60, 100, 90))
        val recs = mapOf(
            "movie:70981" to listOf(348, 999, 8077, 949, 679),   // prometheus → alien(watched), unowned, alien3, heat, aliens(watched)
            "movie:348" to listOf(8077, 949, 70981, 12345),     // alien → alien3, heat already used above; prometheus
        )
        val rows = Recommendations.rows(Recommendations.seeds(pool, s), recs, pool, s, min = 2)
        // Seeds by recency: alien (100), prometheus (90), aliens (50). Alien's row gets alien3 and heat;
        // prometheus is a seed itself so it's left out, and nothing is left for prometheus's row.
        assertEquals(listOf("Because you watched alien"), rows.map { it.title })
        assertEquals(listOf("alien3", "heat"), rows[0].items.map { it.id })
        assertTrue(Recommendations.rows(emptyList(), recs, pool, s).isEmpty())
    }
}
