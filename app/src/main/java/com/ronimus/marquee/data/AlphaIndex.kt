package com.ronimus.marquee.data

import com.ronimus.marquee.model.Title

/** The A–Z jump bar: which letters exist in an A–Z-sorted list and where each starts. */
object AlphaIndex {
    const val OTHER = '#'

    /** The bar letter for a title, matching Rows' A–Z sort (ignores "The"/"A"/"An"); digits and symbols → [OTHER]. */
    fun letterOf(title: String): Char {
        val c = Rows.sortKey(title).firstOrNull { it.isLetterOrDigit() }?.uppercaseChar() ?: return OTHER
        return if (c in 'A'..'Z') c else OTHER
    }

    /** First index of each letter in [titles], in list order. Assumes [titles] is already A–Z sorted. */
    fun starts(titles: List<Title>): List<Pair<Char, Int>> {
        val seen = LinkedHashMap<Char, Int>()
        titles.forEachIndexed { i, t -> seen.getOrPut(letterOf(t.displayTitle)) { i } }
        return seen.entries.map { it.key to it.value }
    }
}
