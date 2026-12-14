package com.ronimus.marquee.data

import org.junit.Assert.*
import org.junit.Test

class Recovery167Test {
    private val batch = ".marquee/trash/12345678-1234-1234-1234-123456789abc"
    @Test fun recoveryMapRoundTripPreservesAllPaths() {
        val moves = TrashPlan.moves(batch, listOf("Movies/A/film.mkv", "Movies/B/film.mkv", "Movies/A/film.en.srt"))
        val recovery = TrashPlan.parse(batch, TrashPlan.manifest("Film", moves))
        assertEquals("Film", recovery.title)
        assertEquals(moves, recovery.moves)
    }
    @Test(expected = IllegalArgumentException::class)
    fun rejectsModifiedTrashDestination() {
        val moves = TrashPlan.moves(batch, listOf("Movies/A/film.mkv"))
        TrashPlan.parse(batch, TrashPlan.manifest("Film", moves).replace("1-film.mkv", "2-film.mkv"))
    }
    @Test(expected = IllegalArgumentException::class)
    fun rejectsDuplicateOriginals() {
        TrashPlan.moves(batch, listOf("Movies/A/film.mkv", "Movies/A/film.mkv"))
    }
}
