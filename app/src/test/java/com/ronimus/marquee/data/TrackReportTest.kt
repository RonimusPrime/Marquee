package com.ronimus.marquee.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TrackReportTest {
    private fun a(lang: String, ch: Int, codec: String = "A_AC3", def: Boolean = true) = MkvChapters.Track(2, codec, lang, "", def, false, ch)
    private fun s(lang: String, forced: Boolean = false) = MkvChapters.Track(17, "S_TEXT/UTF8", lang, "", false, forced, 0)
    private val en = listOf("en")

    @Test fun subtitlesNeededForForeignAudio() {
        assertEquals("en", TrackReport.neededSubtitles(listOf(a("jpn", 6)), emptyList(), en))
        assertEquals("en", TrackReport.neededSubtitles(listOf(a("jpn", 6), s("eng", forced = true)), emptyList(), en)) // forced only
        assertNull(TrackReport.neededSubtitles(listOf(a("jpn", 6), s("eng")), emptyList(), en))
        assertNull(TrackReport.neededSubtitles(listOf(a("jpn", 6)), listOf("Movies/Film/Film.en.srt"), en))
        assertNull(TrackReport.neededSubtitles(listOf(a("eng", 6)), emptyList(), en))
        // The default track decides, not the first.
        assertNull(TrackReport.neededSubtitles(listOf(a("jpn", 2, def = false), a("eng", 6)), emptyList(), en))
    }

    @Test fun stereoAndLabels() {
        assertTrue(TrackReport.stereoOnly(listOf(a("eng", 2), a("fra", 1))))
        assertFalse(TrackReport.stereoOnly(listOf(a("eng", 2), a("eng", 6))))
        assertFalse(TrackReport.stereoOnly(emptyList()))
        assertEquals("TrueHD 7.1", TrackReport.bestAudioLabel(listOf(a("eng", 6, "A_AC3"), a("eng", 8, "A_TRUEHD"))))
        assertEquals("AAC 2.0", TrackReport.bestAudioLabel(listOf(a("eng", 2, "A_AAC"))))
    }
}
