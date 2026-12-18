package com.ronimus.marquee.data

import com.ronimus.marquee.smb.SmbEntry
import org.junit.Assert.*
import org.junit.Test

class SubtitleDiscovery186Test {
    private fun file(name: String) = SmbEntry(name, false, 100, 0)
    private fun folder(name: String) = SmbEntry(name, true, 0, 0)

    @Test fun findsAllDownloadedAndNumberedSidecars() {
        val entries = listOf(file("Movie.mkv"), file("Movie.en.srt"), file("Movie.en.2.srt"),
            file("movie.es.srt"), file("Movie.en.srt.tmp"), folder("Subs"))
        assertEquals(listOf("Films/Movie/Movie.en.2.srt", "Films/Movie/Movie.en.srt",
            "Films/Movie/movie.es.srt", "Films/Movie/Subs/English.vtt"),
            SubtitleDiscovery.paths("Films/Movie/Movie.mkv", entries, listOf("Subs/English.vtt")))
        assertEquals("en", SubtitleDiscovery.language("Movie.mkv", "Films/Movie/Movie.en.2.srt"))
        assertEquals("es", SubtitleDiscovery.language("Movie.mkv", "Films/Movie/movie.es.srt"))
        assertEquals("eng", SubtitleDiscovery.language("Movie.mkv", "Subs/English.vtt"))
    }

    @Test fun doesNotAttachOtherEditionsOrEpisodes() {
        val entries = listOf(file("Film.mkv"), file("Film 2.mkv"), file("Film.en.srt"),
            file("Film 2.en.srt"), file("English.srt"), folder("Subs"))
        assertFalse(SubtitleDiscovery.isSingleVideo(entries))
        assertEquals(listOf("Film.en.srt"),
            SubtitleDiscovery.paths("Film.mkv", entries, listOf("Subs/English.srt")))
        assertEquals(listOf("Film 2.en.srt"), SubtitleDiscovery.paths("Film 2.mkv", entries, emptyList()))
    }

    @Test fun removedFileDisappearsAndUnsupportedFormatIsNotLoaded() {
        val entries = listOf(file("Film.mkv"), file("Film.en.sub"), file("Film.en.vtt"))
        val found = SubtitleDiscovery.paths("Film.mkv", entries, emptyList())
        assertEquals(listOf("Film.en.sub", "Film.en.vtt"), found)
        assertEquals(listOf("Film.en.vtt"), SubtitleDiscovery.playable(found))
        assertEquals(emptyList<String>(), SubtitleDiscovery.paths("Film.mkv", listOf(file("Film.mkv")), emptyList()))
    }

    @Test(expected = IllegalStateException::class)
    fun missingVideoDoesNotReplaceSavedRecordWithAnEmptyList() {
        SubtitleDiscovery.paths("Film.mkv", listOf(file("Other.mkv"), file("Other.en.srt")), emptyList())
    }
}
