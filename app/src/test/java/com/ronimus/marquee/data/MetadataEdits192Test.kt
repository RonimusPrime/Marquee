package com.ronimus.marquee.data

import com.ronimus.marquee.model.Episode
import com.ronimus.marquee.model.Library
import com.ronimus.marquee.model.Meta
import com.ronimus.marquee.model.Movie
import com.ronimus.marquee.model.Show
import com.ronimus.marquee.model.VideoFile
import org.junit.Assert.*
import org.junit.Test

class MetadataEdits192Test {
    private fun file(path: String, host: String = "nas") =
        VideoFile("media/$path", "source", host, "media", path, 100L, 1L)

    @Test fun latestMatchRequestWinsEvenWhenOlderRequestFinishesLater() {
        val edits = MetadataEdits()
        val baseline = edits.snapshot()
        val old = edits.beginMatch("film")
        val newer = edits.beginMatch("film")
        assertTrue(edits.since(baseline).isEmpty())
        assertFalse(edits.isCurrent("film", old))
        assertTrue(edits.isCurrent("film", newer))
        edits.finishMatch("film", old)
        assertTrue(edits.isCurrent("film", newer))
        edits.changed("film")
        edits.finishMatch("film", newer)
        assertEquals(setOf("film"), edits.since(baseline))
        assertFalse(edits.isCurrent("film", newer))
        assertTrue(edits.since(edits.snapshot()).isEmpty())
    }

    @Test fun restoringOrRefreshingOneTitleInvalidatesOnlyItsPendingMatch() {
        val edits = MetadataEdits()
        val film = edits.beginMatch("film")
        val show = edits.beginMatch("show")
        edits.cancelMatch("film")
        assertFalse(edits.isCurrent("film", film))
        assertTrue(edits.isCurrent("show", show))
    }

    @Test fun scanPreservesExplicitMatchAndArtworkButUsesFreshMovieInventory() {
        val original = file("Film.mkv")
        val fresh = original.copy(host = "replacement", subtitles = listOf("Film.en.srt"))
        val edition = file("Film Extended.mkv", "replacement")
        val removed = file("Film Old.mkv")
        val latest = Movie("film", "Correct Film", 2024, original,
            Meta(25, tmdbTitle = "Correct Film", userPoster = "new-poster"), listOf(removed))
        val scanned = Movie("film", "Wrong Film", 2023, fresh, Meta(14), listOf(edition))
        val merged = MetadataMerge.preserve(Library(movies = listOf(scanned), scannedAtMs = 8),
            Library(movies = listOf(latest)), setOf("film"))
        val film = merged.movies.single()
        assertEquals("Correct Film", film.displayTitle)
        assertEquals(25, film.meta!!.tmdbId)
        assertEquals("new-poster", film.meta!!.userPoster)
        assertEquals(listOf(fresh, edition), film.allFiles)
        assertEquals(8L, merged.scannedAtMs)
        assertTrue(MetadataMerge.preserve(Library(), Library(movies = listOf(latest)), setOf("film")).movies.isEmpty())
    }

    @Test fun changingShowMatchDoesNotRestoreOldEpisodeInfoOrOldFiles() {
        val first = Episode(1, 1, file("Show/S01E01.mkv"), "Wrong", "Wrong overview", "wrong-still")
        val added = Episode(2, 1, file("Show/S02E01.mkv"), "Wrong", "Wrong overview", "wrong-still")
        val scanned = Show("show", "Wrong show", null, listOf(first, added), Meta(1))
        val edited = Show("show", "Correct show", null,
            listOf(first.copy(file = file("old-location/S01E01.mkv"), name = "Right", overview = "Right overview", still = "right-still")), Meta(2))
        val merged = MetadataMerge.apply(scanned, edited) as Show
        assertEquals(2, merged.meta!!.tmdbId)
        assertEquals(listOf(first.file, added.file), merged.episodes.map { it.file })
        assertEquals("Right overview", merged.episodes[0].overview)
        assertEquals("right-still", merged.episodes[0].still)
        assertNull(merged.episodes[1].overview)
        assertNull(merged.episodes[1].still)
        assertNotEquals("Wrong", merged.episodes[1].name)
        assertEquals(listOf(1, 2), merged.seasons)
    }

    @Test fun sameMatchArtworkEditPreservesNewEpisodeDetailsFromScan() {
        val first = Episode(1, 1, file("Show/S01E01.mkv"), name = "Filename label")
        val added = Episode(2, 1, file("Show/S02E01.mkv"), "New season", "New description", "new-still")
        val latest = Show("show", "Show", null, listOf(first), Meta(5, userBackdrop = "custom"))
        val scanned = latest.copy(episodes = listOf(first.copy(name = "TMDB name", overview = "First description"), added),
            meta = Meta(5, extrasLoaded = true, runtimeMin = 45))
        val merged = MetadataMerge.preserve(Library(shows = listOf(scanned)),
            Library(shows = listOf(latest)), setOf("show")).shows.single()
        assertEquals("custom", merged.meta!!.userBackdrop)
        assertEquals(45, merged.meta!!.runtimeMin)
        assertEquals("First description", merged.episodes[0].overview)
        assertEquals("TMDB name", merged.episodes[0].name)
        assertEquals(added, merged.episodes[1])
    }

    @Test fun staleDetailsCannotReplaceMatchOrCurrentArtwork() {
        val latest = Meta(7, tmdbTitle = "New label", userPoster = "new", overview = "new overview")
        assertNull(MetadataMerge.details(latest, Meta(6, extrasLoaded = true)))
        assertNull(MetadataMerge.details(Meta(0), Meta(0, extrasLoaded = true)))
        val fetched = Meta(7, tmdbTitle = "Old label", userPoster = "old", overview = "old overview",
            extrasLoaded = true, runtimeMin = 120, cast = listOf("Cast"))
        val merged = MetadataMerge.details(latest, fetched)!!
        assertEquals("New label", merged.tmdbTitle)
        assertEquals("new", merged.userPoster)
        assertEquals("new overview", merged.overview)
        assertEquals(120, merged.runtimeMin)
        assertEquals(listOf("Cast"), merged.cast)
        assertTrue(merged.extrasLoaded)
    }

    @Test fun refreshClearSurvivesStaleScanPublication() {
        val e = Episode(1, 1, file("Show/S01E01.mkv"), "Old", "Old overview", "old-still")
        val scanned = Show("show", "Show", null, listOf(e), Meta(23, extrasLoaded = true))
        val latest = scanned.copy(meta = null, episodes = listOf(MetadataMerge.clearEpisodeInfo(e)))
        val merged = MetadataMerge.preserve(Library(shows = listOf(scanned)),
            Library(shows = listOf(latest)), setOf("show")).shows.single()
        assertNull(merged.meta)
        assertNull(merged.episodes.single().overview)
        assertNull(merged.episodes.single().still)
        assertEquals(e.file, merged.episodes.single().file)
    }
}
