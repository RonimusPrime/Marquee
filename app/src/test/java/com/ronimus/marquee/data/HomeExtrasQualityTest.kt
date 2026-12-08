package com.ronimus.marquee.data

import com.ronimus.marquee.model.Episode
import com.ronimus.marquee.model.Movie
import com.ronimus.marquee.model.Show
import com.ronimus.marquee.model.VideoFile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeExtrasQualityTest {
    private val natural = listOf("Continue Watching", "Recently Added", "Movies", "Action", "A–Z")

    @Test fun collectionsGoAfterRecentlyAdded() {
        assertEquals(listOf("Continue Watching", "Recently Added", "Collections", "Movies", "Action", "A–Z"), HomeLayout.natural(natural, true))
        assertEquals(natural, HomeLayout.natural(natural, false))
        assertEquals(listOf("Collections", "Movies"), HomeLayout.natural(listOf("Movies"), true))
    }

    @Test fun savedOrderAndHiddenRows() {
        val order = listOf("Movies", "Recently Added", "Continue Watching", "Action", "A–Z")
        assertEquals(listOf("Movies", "Recently Added", "Action", "A–Z"), HomeLayout.arrange(natural, order, listOf("Continue Watching")))
        // Empty order = Home's own order.
        assertEquals(natural, HomeLayout.arrange(natural, emptyList(), emptyList()))
    }

    @Test fun newRowLandsAfterItsNaturalNeighbourAndGoneRowsDrop() {
        val saved = listOf("A–Z", "Movies", "Recently Added", "Continue Watching", "Old Genre")
        val now = listOf("Continue Watching", "Recently Added", "Movies", "Horror", "A–Z")
        assertEquals(listOf("A–Z", "Movies", "Horror", "Recently Added", "Continue Watching"), HomeLayout.arrange(now, saved, emptyList()))
        // A new first row with nothing before it goes to the top.
        assertEquals(listOf("New", "B", "A"), HomeLayout.arrange(listOf("New", "A", "B"), listOf("B", "A"), emptyList()))
    }

    @Test fun extraFilesAreRecognisedAndLabelled() {
        assertTrue(FilenameParser.isExtraFile("Alien (1979)-trailer.mkv"))
        assertTrue(FilenameParser.isExtraFile("Alien (1979)-behindthescenes2.mp4"))
        assertFalse(FilenameParser.isExtraFile("Alien (1979).mkv"))
        assertFalse(FilenameParser.isExtraFile("Spider-Man (2002).mkv"))
        assertFalse(FilenameParser.isExtraFile("Alien (1979)-trailer.srt"))
        assertEquals("Trailer", FilenameParser.extraLabel("Movies/Alien (1979)/Alien (1979)-trailer.mkv"))
        assertEquals("Behind the Scenes 2", FilenameParser.extraLabel("Movies/Alien (1979)/Alien (1979)-behindthescenes2.mp4"))
        assertEquals("Featurettes: Making of Alien", FilenameParser.extraLabel("Movies/Alien (1979)/featurettes/Making.of_Alien.mkv"))
    }

    private fun f(path: String, size: Long = 1000) = VideoFile(path.lowercase(), "s", "h", "Media", path, size, 0)

    @Test fun qualityReportTiersCopiesAndEpisodeDupes() {
        val alien = Movie("a", "Alien", 1979, f("Movies/Alien (1979)/Alien (1979).mkv", 5000),
            versions = listOf(f("Movies/Alien (1979)/Alien (1979) {edition-Director's Cut}.mkv", 6000)))
        val heat = Movie("h", "Heat", 1995, f("Movies/Heat (1995)/Heat (1995).mkv"),
            versions = listOf(f("Movies/Heat (1995)/Heat (1995) - copy.mkv")))
        val old = Movie("o", "Old", 1950, f("Movies/Old.avi", 700))
        val show = Show("s", "Show", 2001, listOf(
            Episode(1, 1, f("TV/Show/S01E01.mkv")), Episode(1, 1, f("TV/Show/S01E01 (1).mkv")), Episode(1, 2, f("TV/Show/S01E02.mkv")),
        ))
        val heights = mapOf(alien.file.key to 2160, alien.versions[0].key to 1080, heat.file.key to 1080, heat.versions[0].key to 1080, old.file.key to 480)
        val r = QualityReport.build(listOf(alien, heat, old), listOf(show)) { heights[it.key] }
        assertEquals(mapOf(QualityReport.Tier.UHD to 1, QualityReport.Tier.FHD to 1, QualityReport.Tier.HD to 0, QualityReport.Tier.SD to 1, QualityReport.Tier.UNKNOWN to 0), r.counts)
        assertEquals(listOf("Old (1950)"), r.belowHd.map { it.name })
        assertEquals(listOf("Alien (1979)", "Heat (1995)"), r.multiCopy.map { it.name })
        assertFalse(r.multiCopy[0].redundant) // different cut
        assertTrue(r.multiCopy[1].redundant)  // same cut, same quality
        assertEquals(listOf("Show — S01E01"), r.episodeDuplicates.map { it.first })
        assertEquals(QualityReport.Tier.UHD, QualityReport.tier(3840 * 9 / 16))
        assertEquals(QualityReport.Tier.UNKNOWN, QualityReport.tier(null))
    }

    @Test fun smartRowsStartHiddenUntilPlaced() {
        val nat = listOf("Recently Added", "In 4K", "1980s Films", "Action")
        assertEquals(setOf("In 4K", "1980s Films"), HomeLayout.effectiveHidden(nat, emptyList(), emptyList()))
        // Placed in the editor and not hidden: shown.
        assertEquals(setOf("Action"), HomeLayout.effectiveHidden(nat, nat, listOf("Action")))
        assertTrue(HomeLayout.isOptIn(HomeLayout.decade(1990)))
        assertFalse(HomeLayout.isOptIn("Action"))
    }
}
