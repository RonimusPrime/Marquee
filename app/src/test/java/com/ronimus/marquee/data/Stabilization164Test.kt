package com.ronimus.marquee.data

import com.ronimus.marquee.model.*
import org.junit.Assert.*
import org.junit.Test

class Stabilization164Test {
    private fun state(n: Int) = UserState(
        progress = mapOf("f" to Progress(100, 200L + n, 50, n == 2)),
        collections = mapOf("c" to CustomCollection("Collection $n", updatedMs = 50, deleted = n == 2)),
        intros = mapOf("s" to IntroMark(10L + n, 40, 50)),
        history = mapOf("h" to Watch("f$n", 100, 200, 50, n == 2)),
        wanted = mapOf("w" to Wanted(1, title = "Film $n", updatedMs = 50, on = n != 2))
    )

    @Test fun equalTimestampMergesAreCommutativeAndIdempotent() {
        for (a in 0..2) for (b in 0..2) {
            assertEquals(StateMerge.merge(state(a), state(b)), StateMerge.merge(state(b), state(a)))
            assertEquals(state(a), StateMerge.merge(state(a), state(a)))
        }
    }

    @Test fun threeDevicesConvergeRegardlessOfMergeGrouping() {
        val a = state(0); val b = state(1); val c = state(2)
        assertEquals(StateMerge.merge(StateMerge.merge(a,b),c), StateMerge.merge(a,StateMerge.merge(b,c)))
        val merged = StateMerge.merge(a,c)
        assertTrue(merged.progress.getValue("f").watched)
        assertTrue(merged.collections.getValue("c").deleted)
        assertTrue(merged.history.getValue("h").deleted)
    }

    @Test fun newerProgressCanOverrideCompletedTieWinner() {
        val newer = UserState(progress = mapOf("f" to Progress(60_000, 200_000, 51)))
        assertEquals(newer.progress, StateMerge.merge(state(2), newer).progress)
    }
}
