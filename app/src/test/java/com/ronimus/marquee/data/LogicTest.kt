package com.ronimus.marquee.data

import com.ronimus.marquee.model.Episode
import com.ronimus.marquee.model.Favorite
import com.ronimus.marquee.model.Library
import com.ronimus.marquee.model.Meta
import com.ronimus.marquee.model.Movie
import com.ronimus.marquee.model.Progress
import com.ronimus.marquee.model.Show
import com.ronimus.marquee.model.UserState
import com.ronimus.marquee.model.VideoFile
import com.ronimus.marquee.stream.ByteRange
import com.ronimus.marquee.stream.HttpRange
import com.ronimus.marquee.stream.RangeResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LogicTest {

    private fun file(path: String, modified: Long = 0) =
        VideoFile("media/$path".lowercase(), "src", "nas", "media", path, 1, modified)

    private fun movie(title: String, year: Int, genres: List<String> = emptyList(), rating: Double? = null) =
        Movie(FilenameParser.movieId(title, year), title, year, file("$title.mkv"), Meta(1, genres = genres, rating = rating))

    private val show = Show(
        FilenameParser.showId("Cosmos"), "Cosmos", null,
        listOf(
            Episode(1, 1, file("c/s1e1.mkv"), name = "The Shores of the Cosmic Ocean"),
            Episode(1, 2, file("c/s1e2.mkv")),
            Episode(2, 1, file("c/s2e1.mkv")),
        ),
    )

    // --- search

    @Test fun searchToleratesOneTypoAndRanksExactFirst() {
        val titles = listOf(movie("The Godfather", 1972), movie("The Godfather Part II", 1974), movie("Goodfellas", 1990))
        val r = LibrarySearch.search(titles, "godfater")
        assertEquals(2, r.size)
        assertEquals("The Godfather", r.first().title)
        assertEquals("The Godfather", LibrarySearch.search(titles, "the godfather").first().title)
    }

    @Test fun searchMatchesYearGenreAndEpisodeName() {
        val titles = listOf(movie("Alien", 1979, listOf("Horror")), movie("Up", 2009, listOf("Animation")), show)
        assertEquals(listOf("Alien"), LibrarySearch.search(titles, "1979").map { it.title })
        assertEquals(listOf("Up"), LibrarySearch.search(titles, "anim").map { it.title })
        assertEquals(listOf("Cosmos"), LibrarySearch.search(titles, "shores").map { it.title })
        assertTrue(LibrarySearch.search(titles, "zzzz").isEmpty())
    }

    @Test fun oneEdit() {
        assertTrue(LibrarySearch.withinOneEdit("kitten", "kiten"))
        assertTrue(LibrarySearch.withinOneEdit("kitten", "sitten"))
        assertFalse(LibrarySearch.withinOneEdit("kitten", "sitting"))
        assertFalse(LibrarySearch.withinOneEdit("ab", "ba1"))
    }

    // --- next up / rows

    @Test fun nextUpAdvancesAfterWatchedEpisode() {
        val state = UserState(progress = mapOf(show.episodes[0].file.key to Progress(1, 1, 10, watched = true)))
        assertEquals(show.episodes[1], Rows.nextUp(show, state))
        assertEquals(show.episodes[0], Rows.nextUp(show, UserState()))
    }

    @Test fun nextUpResumesInProgressEpisode() {
        val state = UserState(progress = mapOf(
            show.episodes[0].file.key to Progress(1, 1, 10, watched = true),
            show.episodes[2].file.key to Progress(600_000, 2_400_000, 20),
        ))
        val t = Rows.playTarget(show, state)
        assertEquals(show.episodes[2], t.episode)
        assertEquals(600_000L, t.startMs)
    }

    @Test fun finishedShowLeavesContinueWatching() {
        val state = UserState(progress = mapOf(show.episodes[2].file.key to Progress(1, 1, 10, watched = true)))
        assertTrue(Rows.continueWatching(listOf(show), state).isEmpty())
    }

    @Test fun rowsIncludeMyListAndGenres() {
        val movies = (1..5).map { movie("Film $it", 2000 + it, listOf("Drama"), rating = it.toDouble()) }
        val lib = Library(movies = movies, shows = listOf(show))
        val state = UserState(favorites = mapOf(movies[0].id to Favorite(true, 5), movies[1].id to Favorite(false, 6)))
        val rows = Rows.build(lib, state, HomeTab.HOME).associate { it.title to it.items }
        assertEquals(listOf(movies[0]), rows["My List"])
        assertEquals(5, rows["Drama"]?.size)
        assertEquals(movies[4], rows["Top Rated Movies"]?.first())
        assertEquals(6, rows["A–Z"]?.size)
    }

    @Test fun watchedThreshold() {
        assertTrue(Rows.isWatched(93, 100))
        assertFalse(Rows.isWatched(50, 100))
        assertTrue(Rows.isWatched(5_300_000, 5_400_000))
        assertFalse(Rows.isWatched(10_000, 120_000)) // short clip just started
    }

    // --- merge

    @Test fun mergeIsLastWriterWinsAndCommutative() {
        val a = UserState(
            progress = mapOf("x" to Progress(10, 100, 1), "y" to Progress(50, 100, 9)),
            favorites = mapOf("m:a" to Favorite(true, 1)),
        )
        val b = UserState(
            progress = mapOf("x" to Progress(80, 100, 5)),
            favorites = mapOf("m:a" to Favorite(false, 2)),
        )
        val ab = StateMerge.merge(a, b)
        assertEquals(ab, StateMerge.merge(b, a))
        assertEquals(80L, ab.progress["x"]?.positionMs)
        assertEquals(50L, ab.progress["y"]?.positionMs)
        assertFalse(ab.isFavorite("m:a"))
        assertEquals(ab, StateMerge.merge(ab, b))
    }

    // --- http range

    @Test fun rangeParsing() {
        assertEquals(RangeResult.Full, HttpRange.parse(null, 100))
        assertEquals(RangeResult.Partial(ByteRange(0, 99)), HttpRange.parse("bytes=0-", 100))
        assertEquals(RangeResult.Partial(ByteRange(10, 19)), HttpRange.parse("bytes=10-19", 100))
        assertEquals(RangeResult.Partial(ByteRange(90, 99)), HttpRange.parse("bytes=-10", 100))
        assertEquals(RangeResult.Partial(ByteRange(50, 99)), HttpRange.parse("bytes=50-500", 100))
        assertEquals(RangeResult.Unsatisfiable, HttpRange.parse("bytes=100-", 100))
        assertEquals(RangeResult.Full, HttpRange.parse("bytes=0-1,5-6", 100))
        assertEquals(RangeResult.Full, HttpRange.parse("items=0-1", 100))
    }
}
