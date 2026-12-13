package com.ronimus.marquee.data
import org.junit.Assert.*
import org.junit.Test
class Hardening163Test {
    @Test fun mediaRootUsesFolderBoundary() {
        assertTrue(TrashPlan.insideRoots("Movies/Film/a.mkv", listOf("movies")))
        assertFalse(TrashPlan.insideRoots("Movies2/a.mkv", listOf("Movies")))
    }
    @Test(expected = IllegalArgumentException::class) fun rejectsInvalidBatch() {
        TrashPlan.validateBatch(".marquee/trash/../other")
    }
}
