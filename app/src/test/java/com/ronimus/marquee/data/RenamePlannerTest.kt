package com.ronimus.marquee.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RenamePlannerTest {

    @Test fun versionsShareTheFolderWithEditionNames() {
        val entries = listOf("heat.1995.1080p.mkv", "heat.1995.1080p.en.srt", "heat.1995.directors.cut.2160p.mkv", "heat.1995.directors.cut.2160p.en.srt", "poster.jpg")
        val plan = RenamePlanner.plan(
            videoPath = "Movies/heat/heat.1995.1080p.mkv", dirEntries = entries, sourceRoot = "Movies",
            title = "Heat", year = 1995, ownFolder = true, edition = null, quality = "1080p",
            versions = listOf(VersionInput("Movies/heat/heat.1995.directors.cut.2160p.mkv", "Director's Cut", "4K", entries)),
        )
        assertEquals(listOf(
            FileMove("Movies/heat", "Movies/Heat (1995)", isFolder = true),
            FileMove("Movies/Heat (1995)/heat.1995.1080p.mkv", "Movies/Heat (1995)/Heat (1995).mkv"),
            FileMove("Movies/Heat (1995)/heat.1995.1080p.en.srt", "Movies/Heat (1995)/Heat (1995).en.srt"),
            FileMove("Movies/Heat (1995)/heat.1995.directors.cut.2160p.mkv", "Movies/Heat (1995)/Heat (1995) {edition-Director's Cut}.mkv"),
            FileMove("Movies/Heat (1995)/heat.1995.directors.cut.2160p.en.srt", "Movies/Heat (1995)/Heat (1995) {edition-Director's Cut}.en.srt"),
        ), plan.moves)
        assertEquals("Movies/Heat (1995)/Heat (1995) {edition-Director's Cut}.mkv", plan.newVersionPaths["Movies/heat/heat.1995.directors.cut.2160p.mkv"])
        assertEquals("Director's Cut", FilenameParser.edition("Heat (1995) {edition-Director's Cut}.mkv"))
        assertEquals("Heat", FilenameParser.parse("Movies/Heat (1995)/Heat (1995) {edition-Director's Cut}.mkv", false).title)
    }

    @Test fun twoStandardCopiesAreToldApartByQuality() {
        assertEquals(listOf(null, "4K", "Extended", "Extended 4K", "Version 2"),
            RenamePlanner.versionLabels(listOf(null to "1080p", null to "4K", "Extended" to "1080p", "Extended" to "4K", null to null)))
    }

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

    @Test fun trailerFilesMoveAndRenameWithTheirFilm() {
        val entries = listOf("Movies.Old.mkv", "Movies.Old-trailer.mkv", "Movies.Old-featurette2.mp4", "Movies.Old.en.srt", "Other.mkv")
        val plan = RenamePlanner.plan(
            videoPath = "Movies/Misc/Movies.Old.mkv", dirEntries = entries, sourceRoot = "Movies",
            title = "Old", year = 1950, ownFolder = true,
        )
        assertEquals(listOf(
            FileMove("Movies/Misc/Movies.Old.mkv", "Movies/Misc/Old (1950)/Old (1950).mkv"),
            FileMove("Movies/Misc/Movies.Old-trailer.mkv", "Movies/Misc/Old (1950)/Old (1950)-trailer.mkv"),
            FileMove("Movies/Misc/Movies.Old-featurette2.mp4", "Movies/Misc/Old (1950)/Old (1950)-featurette2.mp4"),
            FileMove("Movies/Misc/Movies.Old.en.srt", "Movies/Misc/Old (1950)/Old (1950).en.srt"),
        ).sortedBy { it.from }, plan.moves.sortedBy { it.from })
        // A film alone in its folder apart from its trailer still counts as having its own folder.
        val alone = RenamePlanner.plan(
            videoPath = "Movies/old/old.mkv", dirEntries = listOf("old.mkv", "old-trailer.mkv"), sourceRoot = "Movies",
            title = "Old", year = 1950, ownFolder = true,
        )
        assertTrue(alone.moves.first().isFolder)
    }
}
