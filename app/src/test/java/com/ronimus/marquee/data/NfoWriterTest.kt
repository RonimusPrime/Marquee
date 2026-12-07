package com.ronimus.marquee.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NfoWriterTest {
    @Test fun builtFileRoundTripsThroughParser() {
        val text = NfoWriter.build(isShow = false, title = "Fast & Furious <5>", year = 2011, tmdbId = 51497)
        val hint = NfoParser.parse(text)
        assertEquals(51497, hint.tmdbId)
        assertEquals("Fast & Furious <5>", hint.title)
        assertEquals(2011, hint.year)
        assertTrue(text.contains("<movie>"))
    }

    @Test fun ownFileIsRewrittenOrUnchanged() {
        val old = NfoWriter.build(false, "Heat", 1995, 1)
        assertEquals(NfoWriter.Result.Unchanged, NfoWriter.merge(old, false, "Heat", 1995, 1))
        val r = NfoWriter.merge(old, false, "Heat", 1995, 949)
        assertTrue(r is NfoWriter.Result.Write && NfoParser.parse(r.text).tmdbId == 949)
    }

    @Test fun foreignFileOnlyGetsIdChanged() {
        val kodi = "<?xml version=\"1.0\"?>\n<movie>\n    <title>Heat</title>\n    <plot>Cops &amp; robbers</plot>\n    <uniqueid type=\"tmdb\" default=\"true\">1</uniqueid>\n</movie>\n"
        val r = NfoWriter.merge(kodi, false, "Ignored", 1999, 949) as NfoWriter.Result.Write
        assertEquals(kodi.replace(">1</uniqueid>", ">949</uniqueid>"), r.text)
    }

    @Test fun foreignFileWithoutIdGetsOneInserted() {
        val kodi = "<movie>\n    <title>Heat</title>\n</movie>"
        val r = NfoWriter.merge(kodi, false, "Heat", 1995, 949) as NfoWriter.Result.Write
        assertEquals("<movie>\n    <title>Heat</title>\n    <uniqueid type=\"tmdb\">949</uniqueid>\n</movie>\n", r.text)
        assertEquals(NfoWriter.Result.Unchanged, NfoWriter.merge(r.text, false, "Heat", 1995, 949))
    }

    @Test fun legacyTmdbidTagIsUpdated() {
        val r = NfoWriter.merge("<tvshow><tmdbid>5</tmdbid></tvshow>", true, "X", null, 1399) as NfoWriter.Result.Write
        assertEquals("<tvshow><tmdbid>1399</tmdbid></tvshow>", r.text)
    }

    @Test fun unsafeFilesAreLeftAlone() {
        assertTrue(NfoWriter.merge("https://www.themoviedb.org/movie/949", false, "Heat", 1995, 949) is NfoWriter.Result.Skip)
        assertTrue(NfoWriter.merge("<movie><title>Heat</title></movie>\nhttps://imdb.com/title/tt0113277", false, "Heat", 1995, 949) is NfoWriter.Result.Skip)
        assertTrue(NfoWriter.merge("<!DOCTYPE x [<!ENTITY a \"b\">]><movie></movie>", false, "Heat", 1995, 949) is NfoWriter.Result.Skip)
        assertTrue(NfoWriter.merge("<movie><title>Heat</movie>", false, "Heat", 1995, 949) is NfoWriter.Result.Skip)
        assertTrue(NfoWriter.merge("<episodedetails></episodedetails>", false, "Heat", 1995, 949) is NfoWriter.Result.Skip)
    }

    @Test fun showFolderStepsOutOfSeasonFolders() {
        assertEquals("TV/Severance", NfoWriter.showFolder(listOf("TV/Severance/Season 1/S01E01.mkv", "TV/Severance/Season 2/S02E01.mkv")))
        assertEquals("TV/Severance", NfoWriter.showFolder(listOf("TV/Severance/Season 01/a.mkv")))
        assertEquals("Shows/Dark", NfoWriter.showFolder(listOf("Shows/Dark/Dark.S01E01.mkv", "Shows/Dark/Dark.S01E02.mkv")))
        assertNull(NfoWriter.showFolder(listOf("Dark.S01E01.mkv", "Dark.S01E02.mkv")))
        assertNull(NfoWriter.showFolder(listOf("Season 1/x.mkv")))
    }

    @Test fun confidenceNeedsTitleAndYear() {
        assertTrue(NfoWriter.sameTitle("Fast and Furious", 2009, "Fast & Furious", 2009))
        assertTrue(!NfoWriter.sameTitle("Heat", null, "Heat", 1995))
        assertTrue(!NfoWriter.sameTitle("Heat", 1995, "Heat", 1986))
        assertTrue(!NfoWriter.sameTitle("Into the Dark", 2018, "Into Darkness", 2018))
    }
}
