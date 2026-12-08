package com.ronimus.marquee.data

import com.ronimus.marquee.model.Favorite
import com.ronimus.marquee.model.UserState

/** Merge used by NAS sync: per key, the newer write wins. Commutative and idempotent. */
object StateMerge {
    fun merge(a: UserState, b: UserState): UserState = UserState(
        progress = mergeMaps(a.progress, b.progress) { x, y ->
            when {
                y.updatedMs != x.updatedMs -> if (y.updatedMs > x.updatedMs) y else x
                else -> if (y.positionMs > x.positionMs) y else x // deterministic tie-break
            }
        },
        favorites = mergeMaps(a.favorites, b.favorites, ::pickFlag),
        hidden = mergeMaps(a.hidden, b.hidden, ::pickFlag),
        collections = mergeMaps(a.collections, b.collections) { x, y -> if (y.updatedMs > x.updatedMs) y else x },
        intros = mergeMaps(a.intros, b.intros) { x, y -> if (y.updatedMs > x.updatedMs) y else x },
        dismissed = mergeMaps(a.dismissed, b.dismissed, ::pickFlag),
        // A removal wins over the entry it removes; otherwise the later edit (e.g. a file moved).
        history = mergeMaps(a.history, b.history) { x, y ->
            when {
                x.deleted != y.deleted -> if (x.deleted) x else y
                else -> if (y.updatedMs > x.updatedMs) y else x
            }
        },
        wanted = mergeMaps(a.wanted, b.wanted) { x, y ->
            if (y.updatedMs != x.updatedMs) (if (y.updatedMs > x.updatedMs) y else x) else if (y.on) y else x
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
