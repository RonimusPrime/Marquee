package com.ronimus.marquee.data

import com.ronimus.marquee.model.Favorite
import com.ronimus.marquee.model.Movie
import com.ronimus.marquee.model.Progress
import com.ronimus.marquee.model.UserState
import com.ronimus.marquee.model.VideoFile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class VersionResumeTest {
    private fun file(key: String) = VideoFile(key, "s", "nas", "Movies", "$key.mkv", 1, 0)
    private val uhd = file("uhd")
    private val hd = file("hd")
    private val movie = Movie("movie", "Movie", 2024, uhd, versions = listOf(hd))
    private val saved = Progress(900_000, 7_200_000, 100)

    @Test fun briefAlternateVersionDoesNotHideResume() {
        val state = UserState(progress = mapOf(uhd.key to saved, hd.key to Progress(5_000, 7_200_000, 200)))
        assertEquals(listOf(movie), Rows.continueWatching(listOf(movie), state))
        assertEquals(uhd, Rows.playTarget(movie, state).file)
        assertEquals(saved.positionMs, Rows.playTarget(movie, state).startMs)
    }

    @Test fun meaningfulAlternateProgressBecomesResumeTarget() {
        val state = UserState(progress = mapOf(uhd.key to saved, hd.key to Progress(60_000, 7_200_000, 200)))
        assertEquals(hd, Rows.playTarget(movie, state).file)
        assertEquals(60_000L, Rows.playTarget(movie, state).startMs)
    }

    @Test fun dismissalAndRestoreKeepSavedPosition() {
        val state = UserState(progress = mapOf(uhd.key to saved), dismissed = mapOf(movie.id to Favorite(true, 200)))
        assertTrue(Rows.continueWatching(listOf(movie), state).isEmpty())
        val restored = state.copy(dismissed = mapOf(movie.id to Favorite(false, 300)))
        assertEquals(listOf(movie), Rows.continueWatching(listOf(movie), restored))
        assertEquals(saved.positionMs, Rows.playTarget(movie, restored).startMs)
    }

    @Test fun completedLatestVersionDoesNotReturnToContinue() {
        val state = UserState(progress = mapOf(uhd.key to saved, hd.key to Progress(0, 7_200_000, 200, watched = true)))
        assertTrue(Rows.continueWatching(listOf(movie), state).isEmpty())
    }
}
