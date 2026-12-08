package com.ronimus.marquee.data

import com.ronimus.marquee.model.Library
import com.ronimus.marquee.model.Meta
import com.ronimus.marquee.model.Movie
import com.ronimus.marquee.model.Title
import com.ronimus.marquee.model.UserState
import com.ronimus.marquee.model.VideoFile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ScoresTest {
    private fun f(k: String) = VideoFile(k, "s", "h", "Media", "$k.mkv", 1, 0)
    private fun m(id: String, tmdb: Int, rating: Double) = Movie(id, id, 2000, f(id), Meta(tmdbId = tmdb, rating = rating))
    private fun r(imdb: String?, rt: String?, meta: String? = null) = OmdbRatings(imdb = imdb, rottenTomatoes = rt, metacritic = meta, fetchedMs = 1)

    private val a = m("a", 1, 6.0)
    private val b = m("b", 2, 8.0)
    private val c = m("c", 3, 7.0)
    private val d = m("d", 4, 9.0) // no outside scores yet
    private val table = mapOf("movie:1" to r("8.1", "95%", "80"), "movie:2" to r("7.2", "40%", "55"), "movie:3" to r("8.1", null, "N/A"))
    private val scores: ScoreLookup = { t -> OmdbRatings.keyFor(t)?.let { table[it] } }

    @Test fun numbersParse() {
        val x = r("6.6", "63%", "48")
        assertEquals(6.6, x.imdbScore!!, 1e-9); assertEquals(63, x.rtPercent); assertEquals(48, x.metascore)
        assertNull(r(null, null, "N/A").metascore)
        assertTrue(OmdbRatings.none(5).isEmpty)
        assertTrue(r("1", null).copy(fetchedMs = 10).isFresh(10 + OmdbRatings.MAX_AGE_MS - 1))
        assertFalse(r("1", null).copy(fetchedMs = 10).isFresh(10 + OmdbRatings.MAX_AGE_MS))
    }

    @Test fun keysSeparateFilmsAndShows() {
        assertEquals("movie:1", OmdbRatings.keyFor(a))
        assertNull(OmdbRatings.keyFor(Movie("x", "x", 2000, f("x"), null)))
    }

    @Test fun sortsByScoreUnscoredLastByTmdb() {
        val pool = listOf(a, b, c, d)
        // a and c tie on IMDb 8.1; TMDB rating breaks the tie. d has no score, so it's last despite TMDB 9.
        assertEquals(listOf("c", "a", "b", "d"), Rows.filterSort(pool, null, SortOrder.IMDB, scores = scores).map { it.id })
        // c has no RT score, so it joins d at the end in TMDB order.
        assertEquals(listOf("a", "b", "d", "c"), Rows.filterSort(pool, null, SortOrder.ROTTEN, scores = scores).map { it.id })
        assertEquals(listOf("a", "b", "d", "c"), Rows.filterSort(pool, null, SortOrder.METACRITIC, scores = scores).map { it.id })
    }

    @Test fun customRulesNeedAScore() {
        val pool: List<Title> = listOf(a, b, c, d)
        assertEquals(listOf("c", "a"), CustomRow("r", "r", minImdb = 8.0, sort = "imdb").apply(pool, UserState(), { false }, scores = scores).map { it.id })
        assertEquals(listOf("a"), CustomRow("r", "r", minRotten = 90).apply(pool, UserState(), { false }, scores = scores).map { it.id })
        // Without scores, a score rule matches nothing rather than everything.
        assertTrue(CustomRow("r", "r", minImdb = 6.5).apply(pool, UserState(), { false }).isEmpty())
    }

    @Test fun scoreRowsAreOptInAndNeedFive() {
        val many = (1..6).map { m("t$it", 100 + it, 7.0) }
        val all = many.associate { "movie:${it.meta!!.tmdbId}" to r("8.${it.id.last()}", "9${it.id.last()}%") }
        val rows = Rows.build(Library(many, emptyList()), UserState(), HomeTab.HOME, scores = { t -> all[OmdbRatings.keyFor(t)] })
        val imdb = rows.first { it.title == HomeLayout.IMDB_TOP }
        assertEquals("t6", imdb.items.first().id)
        assertTrue(rows.any { it.title == HomeLayout.CRITICS })
        assertTrue(HomeLayout.isOptIn(HomeLayout.IMDB_TOP) && HomeLayout.isOptIn(HomeLayout.CRITICS))
        assertFalse(Rows.build(Library(many.take(4), emptyList()), UserState(), HomeTab.HOME, scores = { t -> all[OmdbRatings.keyFor(t)] }).any { it.title == HomeLayout.IMDB_TOP })
    }
}
