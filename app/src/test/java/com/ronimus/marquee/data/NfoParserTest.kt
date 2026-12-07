package com.ronimus.marquee.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class NfoParserTest {
    @Test fun idFromFolderTags() {
        assertEquals(603, NfoParser.tmdbIdFromPath("Movies/The Matrix (1999) {tmdb-603}/The Matrix.mkv"))
        assertEquals(603, NfoParser.tmdbIdFromPath("Movies/The Matrix (1999) [tmdbid-603]/m.mkv"))
        assertEquals(1399, NfoParser.tmdbIdFromPath("TV/Game of Thrones tmdb-1399/Season 1/x.mkv"))
        assertNull(NfoParser.tmdbIdFromPath("Movies/Heat (1995)/Heat.mkv"))
    }

    @Test fun kodiMovieNfo() {
        val nfo = """
            <movie>
              <title>Léon: The Professional</title>
              <year>1994</year>
              <uniqueid type="imdb">tt0110413</uniqueid>
              <uniqueid type="tmdb" default="true">101</uniqueid>
            </movie>
        """.trimIndent()
        assertEquals(NfoParser.Hint(101, "Léon: The Professional", 1994), NfoParser.parse(nfo))
    }

    @Test fun legacyTagsAndUrlNfo() {
        assertEquals(1399, NfoParser.parse("<tvshow><title>Game of Thrones</title><tmdbid>1399</tmdbid><premiered>2011-04-17</premiered></tvshow>").tmdbId)
        assertEquals(2011, NfoParser.parse("<tvshow><premiered>2011-04-17</premiered></tvshow>").year)
        assertEquals(27205, NfoParser.parse("https://www.themoviedb.org/movie/27205-inception").tmdbId)
        assertEquals("Fast & Furious", NfoParser.parse("<movie><title>Fast &amp; Furious</title></movie>").title)
    }
}
