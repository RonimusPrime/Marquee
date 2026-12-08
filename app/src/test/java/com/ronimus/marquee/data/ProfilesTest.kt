package com.ronimus.marquee.data

import com.ronimus.marquee.model.Library
import com.ronimus.marquee.model.Meta
import com.ronimus.marquee.model.Movie
import com.ronimus.marquee.model.VideoFile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ProfilesTest {
    @Test fun ratingsByLevel() {
        assertTrue(KidsFilter.allows("PG", emptyList(), "PG"))
        assertTrue(KidsFilter.allows("TV-Y7", emptyList(), "G"))
        assertFalse(KidsFilter.allows("PG", emptyList(), "G"))
        assertFalse(KidsFilter.allows("PG-13", emptyList(), "PG"))
        assertTrue(KidsFilter.allows("PG-13", emptyList(), "PG-13"))
        assertFalse(KidsFilter.allows("R", listOf("Animation"), "PG-13"))
        assertFalse(KidsFilter.allows("TV-MA", listOf("Family"), "PG-13"))
    }

    @Test fun unratedOnlyWhenAnimationOrFamilyAndNotHorror() {
        assertTrue(KidsFilter.allows(null, listOf("Animation", "Comedy"), "PG"))
        assertTrue(KidsFilter.allows("NR", listOf("Family"), "G"))
        assertFalse(KidsFilter.allows(null, listOf("Animation", "Horror"), "PG"))
        assertFalse(KidsFilter.allows("", listOf("Drama"), "PG-13"))
    }

    @Test fun idsComeFromNamesAndNeverClashWithMain() {
        assertEquals("kids", Profile.idFor(" Kids "))
        assertEquals("mary-ann", Profile.idFor("Mary Ann!"))
        assertEquals("main-2", Profile.idFor("Main"))
        assertEquals("profile", Profile.idFor("!!!"))
    }

    @Test fun pinHashIsStableAndSalted() {
        assertEquals(Pin.hash("1234"), Pin.hash("1234"))
        assertNotEquals(Pin.hash("1234"), Pin.hash("1235"))
        assertEquals(64, Pin.hash("0000").length)
    }

    @Test fun kidsProfileSeesOnlyAllowedTitles() {
        fun m(id: String, cert: String?, vararg genres: String) =
            Movie(id, id, 2000, VideoFile(id, "s", "h", "Media", "$id.mkv", 1, 0), Meta(tmdbId = 1, certification = cert, genres = genres.toList()))
        val lib = Library(listOf(m("toy", "G"), m("alien", "R"), m("anime", null, "Animation"), m("doc", null, "Documentary")))
        assertEquals(listOf("toy", "anime"), lib.forProfile(Profile("kids", "Kids", kids = true)).movies.map { it.id })
        assertTrue(lib.forProfile(Profile(Profile.MAIN, "Main")) === lib)
    }
}
