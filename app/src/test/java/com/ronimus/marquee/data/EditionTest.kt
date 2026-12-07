package com.ronimus.marquee.data

import org.junit.Assert.assertEquals
import org.junit.Test

class EditionTest {
    @Test fun readsEditions() {
        assertEquals("Final Cut", FilenameParser.edition("Blade Runner (1982) {edition-Final Cut}.mkv"))
        assertEquals("Director's Cut", FilenameParser.edition("Kingdom.of.Heaven.2005.Directors.Cut.1080p.BluRay.x264.mkv"))
        assertEquals("Extended", FilenameParser.edition("The.Lord.of.the.Rings.2001.EXTENDED.2160p.mkv"))
        assertEquals("Theatrical", FilenameParser.edition("Aliens (1986) Theatrical Cut.mkv"))
        assertEquals(null, FilenameParser.edition("The Final Cut (2004).mkv"))
        assertEquals(null, FilenameParser.edition("Uncut Gems (2019).mkv"))
        assertEquals(null, FilenameParser.edition("Heat.1995.1080p.mkv"))
    }

    @Test fun editionDoesNotLeakIntoTitle() {
        val p = FilenameParser.parse("Movies/Kingdom.of.Heaven.2005.Directors.Cut.1080p.mkv", preferEpisode = false)
        assertEquals("Kingdom of Heaven", p.title)
        assertEquals(2005, p.year)
        assertEquals("Uncut Gems", FilenameParser.parse("Movies/Uncut Gems (2019).mkv", false).title)
    }

    @Test fun partsAndAuditFindings() {
        assertEquals("Part 2", FilenameParser.edition("Superheroes.A.Never-Ending.Battle.2013.Part2.1080p.BluRay.mp4"))
        assertEquals(null, FilenameParser.edition("Justice League Crisis On Infinite Earths Part Three (2024).mkv"))
        val ep = FilenameParser.parse("TV Series/The Hitchhiker (1983)/S04/4.01.Perfect Order.avi", preferEpisode = false)
        assertEquals("The Hitchhiker", ep.title)
        assertEquals(4, ep.season)
        assertEquals(1, ep.episode)
        assertEquals("Perfect Order", ep.episodeTitle)
        val g = FilenameParser.parse("Movies/Thir13en.Ghosts .2001.1080p.BrRip.x264.YIFY.mp4", preferEpisode = false)
        assertEquals("Thir13en Ghosts", g.title)
        assertEquals(2001, g.year)
    }
}
