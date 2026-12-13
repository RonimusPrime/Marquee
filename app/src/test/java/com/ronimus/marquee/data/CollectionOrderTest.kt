package com.ronimus.marquee.data

import org.junit.Assert.assertEquals
import org.junit.Test

class PersonalFirstAlphabeticalTest {
    @Test fun personalCollectionsFirstThenAlphabetical() {
        fun c(id: String, name: String) = MovieCollection(id, name, null, null, emptyList())
        val z = c("user:z", "Zebra")
        val b = c("tmdb:2", "Beta")
        val a = c("user:a", "Alpha")
        val c = c("tmdb:3", "Avengers")
        assertEquals(listOf(a, z, c, b), Rows.sortCollections(listOf(z, b, a, c), CollectionOrder.YOURS_ALPHABETICAL))
    }
}
