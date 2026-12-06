package com.ronimus.marquee.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FilenameParserTest {

    private fun movie(path: String) = FilenameParser.parse(path, preferEpisode = false)
    private fun tv(path: String) = FilenameParser.parse(path, preferEpisode = true)

    @Test fun releaseStyleMovie() {
        val p = movie("The.Dark.Knight.2008.1080p.BluRay.x264-GRP.mkv")
        assertEquals("The Dark Knight", p.title)
        assertEquals(2008, p.year)
        assertFalse(p.isEpisode)
    }

    @Test fun parenthesisedYearAndBrackets() {
        val p = movie("Movies/Arrival (2016) [2160p HDR].mkv")
        assertEquals("Arrival", p.title)
        assertEquals(2016, p.year)
    }

    @Test fun titleThatIsAYear() {
        assertEquals("1917", movie("1917 (2019).mkv").title)
        assertEquals(2019, movie("1917 (2019).mkv").year)
        assertEquals("2001 A Space Odyssey", movie("2001.A.Space.Odyssey.1968.mkv").title)
        assertNull(movie("1917.mkv").year)
    }

    @Test fun folderWinsWhenFileHasNoYear() {
        val p = movie("Heat (1995)/heat.mkv")
        assertEquals("Heat", p.title)
        assertEquals(1995, p.year)
    }

    @Test fun movieWithoutYearStripsJunk() {
        assertEquals("Paprika", movie("Paprika 1080p WEB-DL DDP5.1 H.264.mkv").title)
    }

    @Test fun sxxexxWithEpisodeTitle() {
        val p = tv("Breaking.Bad.S02E05.Breakage.720p.HDTV.mkv")
        assertEquals("Breaking Bad", p.title)
        assertEquals(2, p.season)
        assertEquals(5, p.episode)
        assertEquals("Breakage", p.episodeTitle)
    }

    @Test fun showNameFromFolderWhenFileIsBare() {
        val p = tv("The Office (US)/Season 3/S03E01.mkv")
        assertEquals("The Office (US)", p.title)
        assertEquals(3, p.season)
        assertEquals(1, p.episode)
    }

    @Test fun nxnnFormat() {
        val p = tv("Firefly/Firefly 1x04 Shindig.avi")
        assertEquals("Firefly", p.title)
        assertEquals(1, p.season)
        assertEquals(4, p.episode)
    }

    @Test fun seasonFolderWithLeadingNumber() {
        val p = tv("Cosmos/Season 1/03 - Harmony of the Worlds.mkv")
        assertEquals("Cosmos", p.title)
        assertEquals(1, p.season)
        assertEquals(3, p.episode)
        assertEquals("Harmony of the Worlds", p.episodeTitle)
    }

    @Test fun showYearSplit() {
        val p = tv("Doctor.Who.2005.S01E01.Rose.mkv")
        assertEquals("Doctor Who", p.title)
        assertEquals(2005, p.year)
        assertTrue(p.isEpisode)
    }

    @Test fun resolutionIsNotAnEpisode() {
        assertFalse(movie("Some Film 1920x1080.mkv").isEpisode)
    }

    @Test fun idsIgnorePunctuationAndAccents() {
        assertEquals(FilenameParser.movieId("Amélie", 2001), FilenameParser.movieId("Amelie", 2001))
        assertEquals("s:law-and-order", FilenameParser.showId("Law & Order"))
    }
}
