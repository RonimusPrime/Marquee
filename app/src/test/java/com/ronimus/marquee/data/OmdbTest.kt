package com.ronimus.marquee.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OmdbTest {
    @Test fun parsesScoresAndDropsNA() {
        val r = OmdbRatings.parse("8.5", "1,012,345", mapOf("Internet Movie Database" to "8.5/10", "Rotten Tomatoes" to "93%", "Metacritic" to "89/100"), 1)
        assertEquals("8.5", r.imdb); assertEquals("93%", r.rottenTomatoes); assertEquals("89", r.metacritic)
        val n = OmdbRatings.parse("N/A", "N/A", mapOf("Internet Movie Database" to "7.1/10"), 1)
        assertEquals("7.1", n.imdb); assertNull(n.imdbVotes); assertNull(n.rottenTomatoes)
        assertTrue(OmdbRatings.parse(null, null, emptyMap(), 1).isEmpty)
    }
}
