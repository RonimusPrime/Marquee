package com.ronimus.marquee.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RenamePlannerTest {

    @Test fun categoryFolderIsNeverRenamed() {
        val plan = RenamePlanner.plan(
            videoPath = "Movies/Action/heat.mkv", dirEntries = listOf("heat.mkv"),
            sourceRoot = "Movies", title = "Heat", year = 1995, ownFolder = true, folderHasOtherTitles = true,
        )
        assertTrue(plan.moves.none { it.isFolder })
        assertEquals("Movies/Action/Heat (1995)/Heat (1995).mkv", plan.newVideoPath)
    }

    @Test fun nfoTravelsWithTheVideoButIsNotArtwork() {
        val plan = RenamePlanner.plan(
            videoPath = "Movies/heat.mkv", dirEntries = listOf("heat.mkv", "heat.nfo", "heat.en.srt", "other.mkv"),
            sourceRoot = "Movies", title = "Heat", year = 1995, ownFolder = true,
        )
        assertTrue(plan.moves.contains(FileMove("Movies/heat.nfo", "Movies/Heat (1995)/Heat (1995).nfo")))
        assertTrue(plan.artworkMap.isEmpty())
    }

    @Test fun looseFileGetsItsOwnFolderWithCompanions() {
        val plan = RenamePlanner.plan(
            videoPath = "Movies/the.matrix.1080p.mkv",
            dirEntries = listOf("the.matrix.1080p.mkv", "the.matrix.1080p.en.srt", "the.matrix.1080p-poster.jpg", "Other Film.mkv", "Other Film.srt"),
            sourceRoot = "Movies", title = "The Matrix", year = 1999, ownFolder = true,
        )
        assertEquals("Movies/The Matrix (1999)/The Matrix (1999).mkv", plan.newVideoPath)
        assertEquals(listOf("Movies/The Matrix (1999)/The Matrix (1999).en.srt"), plan.newSubtitles)
        assertEquals("Movies/The Matrix (1999)/The Matrix (1999)-poster.jpg", plan.artworkMap["Movies/the.matrix.1080p-poster.jpg"])
        assertEquals(3, plan.moves.size)
        assertTrue(plan.moves.none { it.from.contains("Other Film") })
    }

    @Test fun movieAloneInFolderRenamesTheFolderFirst() {
        val plan = RenamePlanner.plan(
            videoPath = "Movies/matrix/movie.mkv",
            dirEntries = listOf("movie.mkv", "movie.srt", "poster.jpg"),
            sourceRoot = "Movies", title = "The Matrix", year = 1999, ownFolder = true,
        )
        assertEquals(FileMove("Movies/matrix", "Movies/The Matrix (1999)", isFolder = true), plan.moves.first())
        assertEquals(FileMove("Movies/The Matrix (1999)/movie.mkv", "Movies/The Matrix (1999)/The Matrix (1999).mkv"), plan.moves[1])
        assertEquals("Movies/The Matrix (1999)/poster.jpg", plan.artworkMap["Movies/matrix/poster.jpg"])
    }

    @Test fun renameInPlaceWithoutFolder() {
        val plan = RenamePlanner.plan("Movies/x.mkv", listOf("x.mkv", "y.mkv"), "Movies", "Heat", 1995, ownFolder = false)
        assertEquals(listOf(FileMove("Movies/x.mkv", "Movies/Heat (1995).mkv")), plan.moves)
    }

    @Test fun alreadyCorrectIsNoOp() {
        val plan = RenamePlanner.plan("Movies/Heat (1995)/Heat (1995).mkv", listOf("Heat (1995).mkv"), "Movies", "Heat", 1995, ownFolder = true)
        assertTrue(plan.isNoOp)
    }

    @Test fun illegalCharactersAreRemoved() {
        assertEquals("Mission Impossible – Dead Reckoning (2023)", RenamePlanner.baseName("Mission: Impossible – Dead Reckoning", 2023))
        assertEquals("What If (2014)", RenamePlanner.baseName("What If?", 2014))
    }
}
