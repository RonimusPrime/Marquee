package com.ronimus.marquee.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ShowRenamePlannerTest {

    @Test fun renamesShowFolderAndFilesIntoSeasonFolders() {
        val plan = ShowRenamePlanner.plan(
            episodes = listOf(
                EpisodeInput("TV/breaking bad/S01/bb.s01e01.mkv", 1, 1, "Pilot"),
                EpisodeInput("TV/breaking bad/S01/bb.s01e02.mkv", 1, 2, "Cat's in the Bag..."),
            ),
            dirEntries = mapOf("TV/breaking bad/S01" to listOf("bb.s01e01.mkv", "bb.s01e01.en.srt", "bb.s01e02.mkv")),
            sourceRoot = "TV", title = "Breaking Bad", year = 2008,
        )
        assertEquals(FileMove("TV/breaking bad", "TV/Breaking Bad (2008)", isFolder = true), plan.folderMove)
        assertEquals(listOf("TV/Breaking Bad (2008)/Season 01"), plan.mkdirs)
        assertEquals("TV/Breaking Bad (2008)/Season 01/Breaking Bad (2008) - S01E01 - Pilot.mkv", plan.newVideoPaths["TV/breaking bad/S01/bb.s01e01.mkv"])
        assertEquals(
            FileMove("TV/Breaking Bad (2008)/S01/bb.s01e01.en.srt", "TV/Breaking Bad (2008)/Season 01/Breaking Bad (2008) - S01E01 - Pilot.en.srt"),
            plan.moves[1],
        )
        assertEquals(listOf("TV/Breaking Bad (2008)/Season 01/Breaking Bad (2008) - S01E01 - Pilot.en.srt"), plan.newSubtitles["TV/breaking bad/S01/bb.s01e01.mkv"])
        assertTrue(plan.newVideoPaths.values.last().endsWith("S01E02 - Cat's in the Bag.mkv"))
    }

    @Test fun looseEpisodesGetANewShowFolder() {
        val plan = ShowRenamePlanner.plan(
            listOf(EpisodeInput("TV/firefly.1x01.avi", 1, 1, null)), mapOf("TV" to listOf("firefly.1x01.avi")), "TV", "Firefly", 2002,
        )
        assertEquals(null, plan.folderMove)
        assertEquals(listOf("TV/Firefly (2002)", "TV/Firefly (2002)/Season 01"), plan.mkdirs)
        assertEquals(listOf(FileMove("TV/firefly.1x01.avi", "TV/Firefly (2002)/Season 01/Firefly (2002) - S01E01.avi")), plan.moves)
    }

    @Test fun alreadyTidyIsNoOp() {
        val p = "TV/Firefly (2002)/Season 01/Firefly (2002) - S01E01 - Serenity.mkv"
        val plan = ShowRenamePlanner.plan(listOf(EpisodeInput(p, 1, 1, "Serenity")), emptyMap(), "TV", "Firefly", 2002)
        assertTrue(plan.isNoOp)
    }
}
