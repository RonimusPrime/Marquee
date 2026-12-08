package com.ronimus.marquee.data

import com.ronimus.marquee.model.CastMember
import com.ronimus.marquee.model.Meta
import com.ronimus.marquee.model.Movie
import com.ronimus.marquee.model.VideoFile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LibrarySearchTest {
    private fun m(id: String, title: String, year: Int, genres: List<String>, cast: List<String> = emptyList(), director: String? = null) =
        Movie(id, title, year, VideoFile(id, "s", "h", "Media", "$id.mkv", 1, 0),
            Meta(tmdbId = 1, genres = genres, people = cast.mapIndexed { i, n -> CastMember(i, n) }, director = director))
    private val alien = m("alien", "Alien", 1979, listOf("Horror", "Science Fiction"), listOf("Sigourney Weaver", "Tom Skerritt"), "Ridley Scott")
    private val aliens = m("aliens", "Aliens", 1986, listOf("Action", "Science Fiction"), listOf("Sigourney Weaver"), "James Cameron")
    private val thing = m("thing", "The Thing", 1982, listOf("Horror", "Science Fiction"), listOf("Kurt Russell"), "John Carpenter")
    private val spyKids = m("spykids", "Spy Kids", 2001, listOf("Action", "Family"))
    private val toy = m("toy", "Toy Story", 1995, listOf("Animation", "Family"), listOf("Tom Hanks"))
    private val all = listOf(alien, aliens, thing, spyKids, toy)

    private fun ids(q: String) = LibrarySearch.search(all, q).map { it.id }

    @Test fun peopleAndDirectors() {
        assertEquals(listOf("alien", "aliens"), ids("sigourney weaver"))
        assertEquals(listOf("alien"), ids("ridley scott"))
        assertEquals(listOf("thing"), ids("carpenter"))
    }

    @Test fun decadesAndGenres() {
        assertEquals(listOf("thing"), ids("80s horror"))
        assertEquals(listOf("aliens", "thing"), ids("1980s sci fi").sorted())
        assertEquals(listOf("alien", "thing"), ids("scary").sorted())
    }

    @Test fun nicknamesDontBreakTitles() {
        assertEquals("spykids", ids("spy kids").first())
        assertTrue("toy" in ids("kids"))           // Family genre
        assertTrue("spykids" in ids("kids"))       // title
        assertEquals(listOf("toy"), ids("cartoons"))
    }
}
