package com.ronimus.marquee.data

import com.ronimus.marquee.model.Library
import com.ronimus.marquee.model.UserState
import com.ronimus.marquee.model.Wanted

/** The Wanted list: films and shows to get, taken off on their own when they turn up in the library. */
object WantedList {
    fun key(tmdbId: Int, isShow: Boolean) = (if (isShow) "tv:" else "movie:") + tmdbId

    fun has(state: UserState, tmdbId: Int, isShow: Boolean) = state.wanted[key(tmdbId, isShow)]?.on == true

    /** On the list: already released first (newest added first), then upcoming by release date. */
    fun active(state: UserState, today: String): List<Wanted> {
        val on = state.wanted.values.filter { it.on }
        val (released, upcoming) = on.partition { it.releaseDate.isEmpty() || it.releaseDate <= today }
        return released.sortedByDescending { it.addedMs } + upcoming.sortedBy { it.releaseDate }
    }

    /** Taken off in the last [days] days because they arrived, newest first. */
    fun recentlyArrived(state: UserState, now: Long, days: Int = 30): List<Wanted> =
        state.wanted.values.filter { !it.on && it.arrivedMs > 0 && now - it.arrivedMs < days * 86_400_000L }.sortedByDescending { it.arrivedMs }

    /** Items on the list whose TMDB id is now in the library. */
    fun arrivals(state: UserState, library: Library): List<Wanted> {
        val movies = library.movies.mapNotNull { it.meta?.tmdbId?.takeIf { id -> id > 0 } }.toSet()
        val shows = library.shows.mapNotNull { it.meta?.tmdbId?.takeIf { id -> id > 0 } }.toSet()
        return state.wanted.values.filter { it.on && it.tmdbId in (if (it.isShow) shows else movies) }
    }

    /** Takes [items] off the list as arrived. */
    fun markArrived(state: UserState, items: List<Wanted>, now: Long): UserState =
        state.copy(wanted = state.wanted + items.associate { key(it.tmdbId, it.isShow) to it.copy(on = false, updatedMs = now, arrivedMs = now) })

    fun toggle(state: UserState, item: Wanted, now: Long): UserState {
        val k = key(item.tmdbId, item.isShow)
        val cur = state.wanted[k]
        val next = if (cur?.on == true) cur.copy(on = false, updatedMs = now, arrivedMs = 0)
            else item.copy(on = true, addedMs = now, updatedMs = now, arrivedMs = 0)
        return state.copy(wanted = state.wanted + (k to next))
    }

    /** A plain shopping list for the NAS. */
    fun text(items: List<Wanted>, today: String): String = buildString {
        appendLine("Marquee — Wanted list ($today)")
        appendLine()
        val (released, upcoming) = items.partition { it.releaseDate.isEmpty() || it.releaseDate <= today }
        if (released.isNotEmpty()) {
            appendLine("Out now (${released.size})")
            released.forEach { appendLine("  ${it.title}${it.year?.let { y -> " ($y)" } ?: ""}${if (it.isShow) "  [TV]" else ""}") }
        }
        if (upcoming.isNotEmpty()) {
            if (released.isNotEmpty()) appendLine()
            appendLine("Coming (${upcoming.size})")
            upcoming.forEach { appendLine("  ${it.title}  ${it.releaseDate}${if (it.isShow) "  [TV]" else ""}") }
        }
        if (items.isEmpty()) appendLine("Nothing on the list.")
    }
}
