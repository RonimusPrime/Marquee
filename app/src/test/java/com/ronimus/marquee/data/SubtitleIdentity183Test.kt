package com.ronimus.marquee.data

import org.junit.Assert.*
import org.junit.Test

class SubtitleIdentity183Test {
    @Test fun stableSidecarIdentityDoesNotDependOnMergeOrder() {
        val a = SubtitleIdentity.sidecarId("Movies/Film.en.srt")
        val b = SubtitleIdentity.sidecarId("Movies/Film.en.2.srt")
        assertNotEquals(a, b)
        assertEquals(a, SubtitleIdentity.key("1:$a", true))
        assertEquals(a, SubtitleIdentity.key("4:$a", true))
        assertEquals("embedded:7", SubtitleIdentity.key("0:7", true))
        assertEquals("embedded:7", SubtitleIdentity.key("7", false))
        assertNull(SubtitleIdentity.key("0:", true))
    }

    @Test fun matchingChoosesLongestStemAndRejectsUnrelatedPrefixes() {
        val stems = listOf("Film", "Film 2", "Film {edition-4K}", "Episode S01E01")
        assertEquals("Film 2", SubtitleIdentity.owner("film 2.en.srt", stems))
        assertEquals("Film {edition-4K}", SubtitleIdentity.owner("Film {edition-4K}.English.srt", stems))
        assertEquals("Film", SubtitleIdentity.owner("Film.en.2.srt", stems))
        assertNull(SubtitleIdentity.owner("Filmography.en.srt", stems))
        assertNull(SubtitleIdentity.owner("Episode S01E010.en.srt", stems))
    }
}
