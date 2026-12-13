package com.ronimus.marquee.data

import com.ronimus.marquee.model.Favorite
import com.ronimus.marquee.model.UserState

/** Merge used by NAS sync: per key, the newer write wins. Commutative and idempotent. */
object StateMerge {
    fun merge(a: UserState, b: UserState): UserState = UserState(
        progress = mergeMaps(a.progress, b.progress) { x, y ->
            when {
                y.updatedMs != x.updatedMs -> if (y.updatedMs > x.updatedMs) y else x
                else -> maxOf(x, y, compareBy<com.ronimus.marquee.model.Progress> { it.watched }.thenBy { it.positionMs }.thenBy { it.durationMs })
            }
        },
        favorites = mergeMaps(a.favorites, b.favorites, ::pickFlag),
        hidden = mergeMaps(a.hidden, b.hidden, ::pickFlag),
        collections = mergeMaps(a.collections, b.collections) { x, y ->
            maxOf(x, y, compareBy<com.ronimus.marquee.model.CustomCollection> { it.updatedMs }.thenBy { it.deleted }.thenBy { JsonFile.JSON.encodeToString(com.ronimus.marquee.model.CustomCollection.serializer(), it) })
        },
        intros = mergeMaps(a.intros, b.intros) { x, y ->
            maxOf(x, y, compareBy<com.ronimus.marquee.model.IntroMark> { it.updatedMs }.thenBy { it.startMs }.thenBy { it.endMs })
        },
        dismissed = mergeMaps(a.dismissed, b.dismissed, ::pickFlag),
        // A removal wins over the entry it removes; otherwise the later edit (e.g. a file moved).
        history = mergeMaps(a.history, b.history) { x, y ->
            when {
                x.deleted != y.deleted -> if (x.deleted) x else y
                else -> maxOf(x, y, compareBy<com.ronimus.marquee.model.Watch> { it.updatedMs }.thenBy { it.finishedMs }.thenBy { it.durationMs }.thenBy { it.fileKey })
            }
        },
        wanted = mergeMaps(a.wanted, b.wanted) { x, y ->
            maxOf(x, y, compareBy<com.ronimus.marquee.model.Wanted> { it.updatedMs }.thenBy { it.on }.thenBy { JsonFile.JSON.encodeToString(com.ronimus.marquee.model.Wanted.serializer(), it) })
        },
    )

    private fun pickFlag(x: Favorite, y: Favorite): Favorite =
        if (y.updatedMs != x.updatedMs) (if (y.updatedMs > x.updatedMs) y else x) else if (y.on) y else x

    private inline fun <V> mergeMaps(a: Map<String, V>, b: Map<String, V>, pick: (V, V) -> V): Map<String, V> {
        if (b.isEmpty()) return a
        if (a.isEmpty()) return b
        val out = HashMap<String, V>(a.size + b.size)
        out.putAll(a)
        for ((k, v) in b) out[k] = out[k]?.let { pick(it, v) } ?: v
        return out
    }
}
