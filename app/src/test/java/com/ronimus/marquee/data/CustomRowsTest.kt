package com.ronimus.marquee.data

import com.ronimus.marquee.model.Episode
import com.ronimus.marquee.model.Library
import com.ronimus.marquee.model.Meta
import com.ronimus.marquee.model.Movie
import com.ronimus.marquee.model.Progress
import com.ronimus.marquee.model.Show
import com.ronimus.marquee.model.UserState
import com.ronimus.marquee.model.VideoFile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CustomRowsTest {
    private fun f(k: String) = VideoFile(k, "s", "h", "Media", "$k.mkv", 1, 0)
    private fun m(id: String, year: Int, rating: Double, runtime: Int, vararg genres: String) =
        Movie(id, id, year, f(id), Meta(tmdbId = 1, rating = rating, runtimeMin = runtime, genres = genres.toList()))
    private val alien = m("alien", 1979, 8.2, 117, "Horror", "Science Fiction")
    private val aliens = m("aliens", 1986, 7.9, 137, "Action", "Science Fiction")
    private val et = m("et", 1982, 7.5, 115, "Family", "Science Fiction")
    private val heat = m("heat", 1995, 7.9, 170, "Crime")
    private val show = Show("lis", "Lost in Space", 2018, listOf(Episode(1, 1, f("lis1"))), Meta(tmdbId = 2, rating = 7.0, genres = listOf("Sci-Fi & Fantasy")))
    private val pool = listOf(alien, aliens, et, heat, show)

    @Test fun genresDecadesAndRatingCombine() {
        val row = CustomRow("r", "80s sci-fi", genres = listOf("Science Fiction"), decades = listOf(1980), minRating = 7.8)
        assertEquals(listOf("aliens"), row.apply(pool, UserState(), { false }).map { it.id })
    }

    @Test fun emptyRulesMatchEverythingAndKindFilters() {
        assertEquals(5, CustomRow("r", "all").apply(pool, UserState(), { false }).size)
        assertEquals(listOf("lis"), CustomRow("r", "s", kind = "shows").apply(pool, UserState(), { false }).map { it.id })
    }

    @Test fun runtime4kAndUnwatched() {
        val watched = UserState(progress = mapOf("alien" to Progress(1, 1, 1, watched = true)))
        val row = CustomRow("r", "r", kind = "movies", maxRuntime = 120, unwatchedOnly = true, sort = "title")
        assertEquals(listOf("et"), row.apply(pool, watched, { false }).map { it.id })
        assertEquals(listOf("heat"), CustomRow("r", "r", uhdOnly = true).apply(pool, UserState(), { it.id == "heat" }).map { it.id })
    }

    @Test fun sortOrders() {
        assertEquals(listOf("heat", "aliens", "et", "alien"), CustomRow("r", "r", kind = "movies", sort = "year").apply(pool, UserState(), { false }).map { it.id })
        assertEquals("alien", CustomRow("r", "r", sort = "rating").apply(pool, UserState(), { false }).first().id)
    }

    @Test fun uniqueNames() {
        assertEquals("Favourites", CustomRow.uniqueName(" Favourites ", setOf("Movies")))
        assertEquals("Movies 2", CustomRow.uniqueName("Movies", setOf("Movies")))
        assertEquals("Movies 3", CustomRow.uniqueName("Movies", setOf("Movies", "Movies 2")))
        assertEquals("My row", CustomRow.uniqueName("  ", emptySet()))
    }

    @Test fun customRowsAppearOnHome() {
        val rows = Rows.build(Library(listOf(alien, aliens, et, heat), listOf(show)), UserState(), HomeTab.HOME,
            custom = listOf(CustomRow("r", "Crime time", genres = listOf("Crime")), CustomRow("x", "Nothing", genres = listOf("Western"))))
        assertTrue(rows.any { it.title == "Crime time" && it.items.map { t -> t.id } == listOf("heat") })
        assertTrue(rows.none { it.title == "Nothing" })
    }
}
