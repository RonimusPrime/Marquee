package com.ronimus.marquee.data

import com.ronimus.marquee.model.Progress
import com.ronimus.marquee.model.UserState
import com.ronimus.marquee.model.Watch

/** The watch diary: a dated entry each time a file is played to the end. */
object History {
    /** Entries kept: the newest this many, plus removal tombstones for half a year (so sync forgets them too). */
    private const val KEEP = 5000
    private const val TOMBSTONE_MS = 180L * 24 * 3_600_000

    /**
     * [next] is the progress just recorded for [key]. A finish is logged when the file wasn't already
     * marked watched — so a film counts once per viewing, and again when watched again later.
     */
    fun afterProgress(s: UserState, key: String, previous: Progress?, next: Progress, now: Long): UserState {
        if (!next.watched || previous?.watched == true) return s
        val id = "w" + now.toString(36) + "-" + (key.hashCode().toUInt().toString(36))
        return prune(s.copy(history = s.history + (id to Watch(key, now, next.durationMs, now))), now)
    }

    fun remove(s: UserState, id: String, now: Long): UserState =
        s.history[id]?.let { prune(s.copy(history = s.history + (id to it.copy(deleted = true, updatedMs = now))), now) } ?: s

    /** Files moved or renamed: entries follow their file. */
    fun rekey(s: UserState, now: Long, map: (String) -> String?): UserState {
        var changed = false
        val h = s.history.mapValues { (_, w) ->
            val to = map(w.fileKey)
            if (to != null && to != w.fileKey) { changed = true; w.copy(fileKey = to, updatedMs = now) } else w
        }
        return if (changed) s.copy(history = h) else s
    }

    /** Live entries, newest first. */
    fun entries(s: UserState): List<Pair<String, Watch>> =
        s.history.entries.filter { !it.value.deleted }.sortedByDescending { it.value.finishedMs }.map { it.key to it.value }

    private fun prune(s: UserState, now: Long): UserState {
        val live = s.history.filterValues { !it.deleted }
        val dead = s.history.filterValues { it.deleted && now - it.updatedMs < TOMBSTONE_MS }
        if (live.size <= KEEP && dead.size + live.size == s.history.size) return s
        val keep = live.entries.sortedByDescending { it.value.finishedMs }.take(KEEP).associate { it.key to it.value }
        return s.copy(history = keep + dead)
    }
}
