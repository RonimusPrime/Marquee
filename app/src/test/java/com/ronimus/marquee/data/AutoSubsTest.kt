package com.ronimus.marquee.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AutoSubsTest {
    @Test fun normalizesCodesAndNames() {
        assertEquals("eng", AutoSubs.normalize("en"))
        assertEquals("eng", AutoSubs.normalize("eng"))
        assertEquals("eng", AutoSubs.normalize("en-US"))
        assertEquals("fra", AutoSubs.normalize("fr"))
        assertEquals("eng", AutoSubs.normalize("English"))
        assertNull(AutoSubs.normalize("und"))
        assertNull(AutoSubs.normalize(null))
    }

    @Test fun onlyWhenAudioIsForeignAndNoSubsInYourLanguage() {
        val pref = AutoSubs.preferred("en, es")
        assertEquals("en", AutoSubs.needed("ja", emptyList(), pref))
        assertEquals("en", AutoSubs.needed("jpn", listOf("fr", null), pref))
        assertNull(AutoSubs.needed("eng", emptyList(), pref)) // English audio
        assertNull(AutoSubs.needed("spa", emptyList(), pref)) // Spanish is also preferred
        assertNull(AutoSubs.needed("ja", listOf("eng"), pref)) // already has English subs
        assertNull(AutoSubs.needed("ja", listOf("es"), pref)) // or Spanish ones
        assertNull(AutoSubs.needed(null, emptyList(), pref)) // unknown audio: leave it
        assertNull(AutoSubs.needed("und", emptyList(), pref))
    }

    @Test fun picksNonHiMostDownloadedInLanguage() {
        val r = listOf(
            SubtitleResult(1, "a", "en", 900, true, null),
            SubtitleResult(2, "b", "en", 500, false, null),
            SubtitleResult(3, "c", "fr", 5000, false, null),
            SubtitleResult(4, "d", "en", 700, false, null),
        )
        assertEquals(4L, AutoSubs.best(r, "en")!!.fileId)
        assertNull(AutoSubs.best(r.filter { it.language == "fr" }, "en"))
    }

    @Test fun exactFingerprintOutranksPopularTitleMatch() {
        val candidates = listOf(
            SubtitleResult(1, "different edition", "en", 50000, false, null),
            SubtitleResult(2, "this edition", "en", 5, true, null, hashMatched = true),
            SubtitleResult(3, "this edition", "fr", 5000, false, null, hashMatched = true),
        )
        assertEquals(2L, AutoSubs.best(candidates, "en")!!.fileId)
        assertEquals(1L, AutoSubs.best(candidates.take(1), "en")!!.fileId)
    }

    @Test fun alwaysModeWantsSubsForEveryFilm() {
        val pref = AutoSubs.preferred("en")
        assertEquals("en", AutoSubs.needed("eng", emptyList(), pref, always = true))
        assertEquals("en", AutoSubs.needed(null, emptyList(), pref, always = true))
        assertNull(AutoSubs.needed("eng", listOf("en"), pref, always = true))
        assertNull(AutoSubs.needed("eng", emptyList(), pref)) // not in always mode
    }
}
