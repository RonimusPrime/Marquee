package com.ronimus.marquee.player

/** Discard only an inherited key sequence; a new physical press is always allowed. */
internal class StartupKeyGuard(keysDown: Set<Int>) {
    private val inherited = keysDown.toMutableSet()

    fun consume(key: Int, down: Boolean, repeatCount: Int): Boolean {
        if (down && repeatCount == 0) {
            inherited.remove(key)
            return false
        }
        if (!down) {
            // An orphan release must not activate a newly attached PlayerView control.
            return inherited.remove(key)
        }
        // Repeats never constitute a new activation in the player interceptor.
        return true
    }
}
