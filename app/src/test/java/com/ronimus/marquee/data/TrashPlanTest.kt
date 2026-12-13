package com.ronimus.marquee.data
import org.junit.Assert.*
import org.junit.Test
class TrashPlanTest {
    @Test fun sameNamesHaveDistinctDestinations() {
        val moves = TrashPlan.moves(".marquee/trash/test", listOf("a/movie.mkv", "b/movie.mkv"))
        assertEquals(2, moves.map { it.to }.distinct().size)
        assertTrue(TrashPlan.manifest("Film", moves).contains("b/movie.mkv"))
    }
    @Test(expected = IllegalArgumentException::class)
    fun rejectsTraversal() { TrashPlan.moves(".marquee/trash/test", listOf("../movie.mkv")) }
    @Test(expected = IllegalArgumentException::class)
    fun rejectsTrashRecursion() { TrashPlan.moves(".marquee/trash/test", listOf(".marquee/trash/movie.mkv")) }
}
