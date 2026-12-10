package com.ronimus.marquee.data

/** "1 h 12 min left", "52 min left", "under a minute left" for the player. */
object TimeLeft {
    fun left(remainingMs: Long): String {
        val min = ((remainingMs + 30_000) / 60_000).toInt()
        return when {
            remainingMs <= 0 -> "ending"
            min < 1 -> "under a minute left"
            min < 60 -> "$min min left"
            min % 60 == 0 -> "${min / 60} h left"
            else -> "${min / 60} h ${min % 60} min left"
        }
    }
}
