package com.ronimus.marquee.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WhatsNewTest {
    @Test fun showsOnlyBuildsSinceLastSeenNewestFirst() {
        assertEquals(listOf(114, 113), WhatsNew.since(112, 114).map { it.build })
        assertTrue(WhatsNew.since(null, 115).isEmpty()) // fresh install
        assertTrue(WhatsNew.since(115, 115).isEmpty())
        assertEquals(2, WhatsNew.since(100, 115, max = 2).size)
    }

    @Test fun entriesAreNewestFirstAndUnique() {
        val builds = WhatsNew.entries.map { it.build }
        assertEquals(builds.sortedDescending(), builds)
        assertEquals(builds.toSet().size, builds.size)
    }
}
