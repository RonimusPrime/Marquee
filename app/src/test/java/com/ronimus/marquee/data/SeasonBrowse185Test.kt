package com.ronimus.marquee.data

import com.ronimus.marquee.model.Episode
import com.ronimus.marquee.model.Show
import com.ronimus.marquee.model.VideoFile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SeasonBrowse185Test {
    private fun episode(season: Int, number: Int): Episode {
        val key = "s${season}e${number}"
        return Episode(season, number, VideoFile(key, "source", "nas", "TV", "$key.mkv", 1, 0))
    }

    private val special = episode(0, 1)
    private val one = episode(1, 1)
    private val two = episode(2, 1)
    private val twoNext = episode(2, 2)
    private val later = episode(4, 1)
    private val show = Show("show", "TV show", null, listOf(special, one, two, twoNext, later))

    @Test fun explicitSelectionOverridesResumeAndIncludesOnlyThatSeason() {
        assertEquals(SeasonBrowse(2, listOf(two, twoNext)), SeasonBrowse.resolve(show, 2, 1))
        assertEquals(SeasonBrowse(4, listOf(later)), SeasonBrowse.resolve(show, 4, 2))
        assertEquals(SeasonBrowse(1, listOf(one)), SeasonBrowse.resolve(show, 1, 4))
    }

    @Test fun specialsAndNonConsecutiveSeasonsAreSelectable() {
        assertEquals(SeasonBrowse(0, listOf(special)), SeasonBrowse.resolve(show, 0, 1))
        assertEquals(SeasonBrowse(4, listOf(later)), SeasonBrowse.resolve(show, 4, 1))
    }

    @Test fun missingSelectionFallsBackToAvailableResumeOrFirstSeason() {
        val rescanned = show.copy(episodes = listOf(one, later))
        assertEquals(SeasonBrowse(4, listOf(later)), SeasonBrowse.resolve(rescanned, 2, 4))
        assertEquals(SeasonBrowse(1, listOf(one)), SeasonBrowse.resolve(rescanned, 2, 3))
        assertNull(SeasonBrowse.resolve(show.copy(episodes = emptyList()), 2, 1))
    }
}
