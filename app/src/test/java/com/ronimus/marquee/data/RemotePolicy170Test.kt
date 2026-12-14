package com.ronimus.marquee.data
import org.junit.Assert.*
import org.junit.Test
class RemotePolicy170Test {
    @Test fun rejectsUnboundedSeek() {
        assertFalse(RemotePolicy.allowedAction("seekBy", Long.MAX_VALUE, ""))
        assertFalse(RemotePolicy.allowedAction("seekTo", -1, ""))
        assertTrue(RemotePolicy.allowedAction("seekBy", -30_000, ""))
    }
    @Test fun rejectsUnknownCommandsAndOversizedSearch() {
        assertFalse(RemotePolicy.allowedAction("unknown", 0, ""))
        assertFalse(RemotePolicy.allowedAction("search", 0, "x".repeat(513)))
        assertTrue(RemotePolicy.allowedAction("next", 0, ""))
    }
}
