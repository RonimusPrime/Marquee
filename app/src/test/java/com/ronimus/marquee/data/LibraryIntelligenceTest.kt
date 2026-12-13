package com.ronimus.marquee.data

import com.ronimus.marquee.model.Episode
import com.ronimus.marquee.model.Library
import com.ronimus.marquee.model.Movie
import com.ronimus.marquee.model.Show
import com.ronimus.marquee.model.VideoFile
import org.junit.Assert.assertEquals
import org.junit.Test

class LibraryIntelligenceTest {
    private fun file(key: String, bytes: Long) = VideoFile(key, "s", "nas", "media", "$key.mkv", bytes, 0)
    @Test fun includesMovieVersionsAndEpisodesInStorage() {
        val movie = Movie("m", "Film", 2024, file("4k", 100), versions = listOf(file("hd", 50)))
        val show = Show("s", "Show", 2024, listOf(Episode(1, 1, file("episode", 20))), null)
        val r = LibraryIntelligence.build(Library(listOf(movie), listOf(show))) { if (it.key == "4k") 2160 else 1080 }
        assertEquals(3, r.files)
        assertEquals(170L, r.bytes)
        assertEquals(1, r.multiVersionMovies)
        assertEquals(0, r.possibleRedundancy)
        assertEquals(2, r.missingMetadata)
        assertEquals(1, r.episodes)
        assertEquals(1, r.storage.size)
    }
    @Test fun emptyLibraryIsValid() {
        val r = LibraryIntelligence.build(Library()) { null }
        assertEquals(0L, r.bytes)
        assertEquals(0, r.files)
        assertEquals(0, r.storage.size)
    }
}
