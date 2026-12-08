package com.ronimus.marquee.data

import com.ronimus.marquee.model.Library
import com.ronimus.marquee.model.Meta
import com.ronimus.marquee.model.Movie
import com.ronimus.marquee.model.VideoFile
import org.junit.Assert.assertEquals
import org.junit.Test

class CollectionGapsTest {
    private fun m(id: String, tmdb: Int) = Movie(id, id, 2000, VideoFile(id, "s", "h", "Media", "$id.mkv", 1, 0),
        Meta(tmdbId = tmdb, collectionId = 8091, collectionName = "Alien Collection"))
    private fun part(id: Int, title: String, date: String) = CollectionPart(id, title, date, null, "")

    @Test fun missingAndUpcomingSplitByDate() {
        val lib = Library(listOf(m("alien", 348), m("aliens", 679)))
        val parts = listOf(part(348, "Alien", "1979-05-25"), part(679, "Aliens", "1986-07-18"), part(8077, "Alien³", "1992-05-22"),
            part(8078, "Alien Resurrection", "1997-11-12"), part(999999, "Alien: Next", ""), part(888, "Alien 2027", "2027-06-01"))
        val g = CollectionGaps.gap(8091, "Alien Collection", parts, lib, "2026-12-08")
        assertEquals(2, g.owned)
        assertEquals(listOf("Alien³", "Alien Resurrection"), g.missing.map { it.title })
        assertEquals(listOf("Alien: Next", "Alien 2027"), g.upcoming.map { it.title })
        assertEquals(mapOf(8091 to "Alien Collection"), CollectionGaps.collectionsIn(lib))
    }
}
