package com.ronimus.marquee.data
import com.ronimus.marquee.model.*
import org.junit.Assert.assertEquals
import org.junit.Test

class SmartSearchTest {
    private val hd = VideoFile("hd", "s", "nas", "movies", "film.mkv", 100, 0)
    private val uhd = hd.copy(key = "4k", path = "film4k.mkv")
    private val film = Movie("film", "Film", 2024, hd, meta = Meta(1, genres = listOf("Horror")), versions = listOf(uhd))
    @Test fun combinesGenreAndAlternateResolution() {
        val titles = listOf(film)
        val height: (VideoFile) -> Int? = { if (it.key == "4k") 2160 else 1080 }
        assertEquals(titles, SmartSearch.apply(titles, UserState(), SmartSearch.Filters("Movies", "4K", "Unwatched", "Horror"), height))
        assertEquals(emptyList<Title>(), SmartSearch.apply(titles, UserState(), SmartSearch.Filters("Movies", "4K", "Unwatched", "Comedy"), height))
    }
    @Test fun unknownIsNotUhd() {
        assertEquals(emptyList<Title>(), SmartSearch.apply(listOf(film), UserState(), SmartSearch.Filters(quality = "4K")) { null })
    }
}
