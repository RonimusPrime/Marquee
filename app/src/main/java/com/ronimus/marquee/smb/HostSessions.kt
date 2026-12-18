package com.ronimus.marquee.smb

import java.util.concurrent.ConcurrentHashMap

/**
 * Each NAS has an independent monitor and session generation. A failed operation can retire
 * only the generation it used, even when another thread has already reconnected that NAS.
 */
internal class HostSessions<T>(private val create: () -> T) {
    private val hosts = ConcurrentHashMap<String, Slot<T>>()

    fun slot(host: String): Slot<T> = hosts.computeIfAbsent(host.trim().lowercase()) { Slot(create()) }

    internal class Slot<T>(private val state: T) {
        private var generation = 0L

        /** Connection/session setup and cache changes only; do not hold this during media reads. */
        fun <R> locked(block: (T) -> R): R = synchronized(this) { block(state) }

        fun epoch(): Long = synchronized(this) { generation }

        /** Bump before closing resources. The monitor remains held until cleanup completes. */
        fun invalidate(expected: Long? = null, close: (T) -> Unit): Boolean = synchronized(this) {
            if (expected != null && expected != generation) return@synchronized false
            generation++
            close(state)
            true
        }
    }
}
