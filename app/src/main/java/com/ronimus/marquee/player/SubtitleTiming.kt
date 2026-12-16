package com.ronimus.marquee.player

/** Positive delay and linear timeline stretch, independent of audio/video playback speed. */
internal data class SubtitleTiming(val delayMs: Long = 0L, val stretchBps: Int = 0) {
    val active: Boolean get() = delayMs > 0L || stretchBps > 0

    fun dueAt(sourceMs: Long): Long {
        val source = sourceMs.coerceAtLeast(0L)
        return source + delayMs.coerceIn(0L, MAX_DELAY_MS) +
            source * stretchBps.coerceIn(0, MAX_STRETCH_BPS) / 10_000L
    }

    companion object {
        const val MAX_DELAY_MS = 30_000L
        const val MAX_STRETCH_BPS = 500
    }
}

/** Retains a bounded history of cue states, including empty states that end a cue. */
internal class SubtitleCueHistory<T>(
    private val maxEntries: Int = 1024,
    private val maxWeight: Long = 24L * 1024 * 1024,
) {
    data class Event<T>(val sourceMs: Long, val value: T, val weight: Long)

    private val events = ArrayDeque<Event<T>>()
    private var weight = 0L
    val last: Event<T>? get() = events.lastOrNull()
    var limited = false
        private set

    fun append(sourceMs: Long, value: T, bytes: Long) {
        val time = maxOf(sourceMs, last?.sourceMs ?: sourceMs)
        if (last?.sourceMs == time) {
            weight -= events.removeLast().weight
        }
        val event = Event(time, value, bytes.coerceAtLeast(0L))
        events.addLast(event)
        weight += event.weight
        while (events.size > 1 && (events.size > maxEntries || weight > maxWeight)) {
            weight -= events.removeFirst().weight
            limited = true
        }
    }

    // Retain one preceding state so a sustained cue is still selectable after pruning.
    fun prune(beforeMs: Long) {
        while (events.size > 1 && events[1].sourceMs <= beforeMs) {
            weight -= events.removeFirst().weight
        }
    }

    fun current(positionMs: Long, timing: SubtitleTiming): Event<T>? =
        events.lastOrNull { timing.dueAt(it.sourceMs) <= positionMs }

    fun next(positionMs: Long, timing: SubtitleTiming): Long? =
        events.firstOrNull { timing.dueAt(it.sourceMs) > positionMs }?.let { timing.dueAt(it.sourceMs) }

    fun clear() {
        events.clear()
        weight = 0L
        limited = false
    }
}
