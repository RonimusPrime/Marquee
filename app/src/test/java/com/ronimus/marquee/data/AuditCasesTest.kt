package com.ronimus.marquee.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** File names from Ron's library that were parsed or judged wrongly (audit, 2026-12-07). */
class AuditCasesTest {
    private fun movie(name: String) = FilenameParser.parse("Movies/$name", preferEpisode = false).let { it.title to it.year }

    @Test fun yearsAreFoundPastEditionWordsAndSecondYears() {
        assertEquals("Saw I" to 2004, movie("Saw.I.UNRATED.2004.1080p.BRrip.x264.YIFY.mp4"))
        assertEquals("Saw II" to 2005, movie("Saw.II.UNRATED.2005.1080p.BRrip.x264.YIFY.mp4"))
        assertEquals("Wonder Woman 1984" to 2020, movie("Wonder.Woman.1984.2020.2160p.HMAX.WEB-DL.DDP5.1.Atmos.HDR.HEVC-TOMMY.mkv"))
        assertEquals("Blade Runner 2049" to 2017, movie("Blade.Runner.2049.2017.1080p.WEB-DL.DD5.1.H264-FGT.mkv"))
        assertEquals("Alien" to 1979, movie("Alien.Directors.Cut.1979.1080p.BRrip.x264...mp4"))
        assertEquals("Stargate" to 1994, movie("Stargate.EXTENDED.1994.1080p.BrRip.x264..mp4"))
        assertEquals("Watchmen" to 2009, movie("Watchmen.Ultimate.Cut.2009.1080p.BrRip.x264.YIFY.mp4"))
        assertEquals("The Lord of the Rings The Fellowship of the Ring" to 2001, movie("The.Lord.of.the.Rings.The.Fellowship.of.the.Ring.EXTENDED.2001.1080p.BrRip.x264.YIFY.mp4"))
        assertEquals("Dawn Of The Dead" to null, movie("Dawn Of The Dead Unrated Directors Cut.mkv"))
        assertEquals("The Final Cut" to 2004, movie("The Final Cut (2004).mkv"))
        assertEquals("1917" to 2019, movie("1917 (2019).mkv"))
        assertEquals("2001 A Space Odyssey" to 1968, movie("2001.A.Space.Odyssey.1968.1080p.mkv"))
        assertEquals("Director's Cut", FilenameParser.edition("Alien.Directors.Cut.1979.1080p.BRrip.x264...mp4"))
        assertEquals("Unrated", FilenameParser.edition("Saw.II.UNRATED.2005.1080p.BRrip.x264.YIFY.mp4"))
        assertEquals(null, FilenameParser.edition("The Final Cut (2004).mkv"))
        assertEquals("Legacy Cut", FilenameParser.edition("Alien 3 (1992) [THE LEGACY CUT] [2160p] [4K] [WEB] [5.1] [YTS.MX].mkv"))
        assertEquals("Assembly Cut", FilenameParser.edition("Alien.3.1992.Assembly.Cut.1080p.mkv"))
    }

    @Test fun certainMatchesAllowNearYearsAndSubtitles() {
        assertTrue(NfoWriter.sameTitle("Anna and the Apocalypse", 2017, "Anna and the Apocalypse", 2018))
        assertTrue(NfoWriter.sameTitle("Back to the Future Part 2", 1989, "Back to the Future Part II", 1989))
        assertTrue(NfoWriter.sameTitle("The Accountant 2", 2025, "The Accountant²", 2025))
        assertTrue(NfoWriter.sameTitle("AEon Flux", 2005, "Æon Flux", 2005))
        assertTrue(NfoWriter.sameTitle("Terminator 2", 1991, "Terminator 2: Judgment Day", 1991))
        assertTrue(NfoWriter.sameTitle("Mutant Chronicles", 2008, "Mutant Chronicles", 2008))
        assertTrue(NfoWriter.sameTitle("The Mutant Chronicles", 2008, "Mutant Chronicles", 2008))
        assertTrue(!NfoWriter.sameTitle("Saw I", 2004, "I Saw the Devil", 2010))
        assertTrue(!NfoWriter.sameTitle("Wishmaster 3 Beyond the Gates of Hell", 2001, "Wishmaster 3: Beyond the Gates of Hell", 2004))
        assertTrue(!NfoWriter.sameTitle("Terminator 2", 1990, "Terminator 2: Judgment Day", 1991))
    }
}
