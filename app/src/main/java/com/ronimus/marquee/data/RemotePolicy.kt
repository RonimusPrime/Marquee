package com.ronimus.marquee.data

/** Bound remote input before it reaches the player or navigation layer. */
internal object RemotePolicy {
    fun allowedAction(action: String, ms: Long, text: String): Boolean = when (action) {
        "seekBy" -> ms in -86_400_000L..86_400_000L
        "seekTo" -> ms in 0L..86_400_000L
        "search" -> text.length <= 512
        "play", "pause", "toggle", "next", "stop" -> true
        else -> false
    }
}
