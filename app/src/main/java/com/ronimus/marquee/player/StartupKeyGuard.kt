package com.ronimus.marquee.player

/** Only a fresh down observed by this player can authorize an activation release. */
internal class StartupKeyGuard(keysDown: Set<Int>) {
    private val inherited = keysDown.toMutableSet()
    private val fresh = mutableSetOf<Int>()

    fun consume(key: Int, down: Boolean, repeatCount: Int): Boolean {
        if (down && repeatCount == 0) {
            inherited.remove(key)
            fresh.add(key)
            return false
        }
        if (!down) {
            inherited.remove(key)
            return !fresh.remove(key)
        }
        return true
    }
}
