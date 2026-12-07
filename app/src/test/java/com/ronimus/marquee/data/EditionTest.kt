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
}
