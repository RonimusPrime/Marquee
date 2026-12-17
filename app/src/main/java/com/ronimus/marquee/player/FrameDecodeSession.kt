package com.ronimus.marquee.player

import kotlinx.coroutines.withTimeoutOrNull

/**
 * One decoder on its owning Looper. A failed, cancelled or timed-out frame invalidates the
 * entire instance: the external future may finish after its caller stops waiting.
 */
internal class FrameDecodeSession<T : Any>(
    private val create: () -> T,
    private val prepare: (T) -> Unit,
    private val release: (T) -> Unit,
) : AutoCloseable {
    private var active: T? = null

    suspend fun <R : Any> read(timeoutMs: Long, frame: suspend (T) -> R): R? {
        var completed = false
        try {
            val result = withTimeoutOrNull(timeoutMs) {
                val decoder = active ?: create().also {
                    active = it
                    prepare(it)
                }
                frame(decoder)
            }
            completed = result != null
            return result
        } finally {
            if (!completed) close()
        }
    }

    override fun close() {
        val decoder = active ?: return
        active = null
        release(decoder)
    }
}
