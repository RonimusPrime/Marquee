package com.ronimus.marquee.player

/** Bounded per-player history; accessed on the application looper. No media paths or credentials. */
internal class StartupTrace(private val capacity: Int = 12) {
    init { require(capacity > 0) }
    var started = false
    private val events = ArrayDeque<String>()
    var cueUpdates = 0L
        private set
    var bitmapCueUpdates = 0L
        private set
    var activeCues = 0
        private set
    fun recordCues(count: Int, bitmapCount: Int) {
        cueUpdates++
        if (bitmapCount > 0) bitmapCueUpdates++
        activeCues = count
    }
    private val origin = System.nanoTime()
    fun add(event: String) {
        if (events.size == capacity) events.removeFirst()
        events.addLast("${(System.nanoTime() - origin) / 1_000_000}ms $event")
    }
    fun snapshot(): List<String> = events.toList()
}
