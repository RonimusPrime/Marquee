package com.ronimus.marquee.data

import com.ronimus.marquee.model.Show
import com.ronimus.marquee.model.Title

/**
 * Ranked search over titles, years, genres and episode names. Every query word must match
 * something; words of 4+ letters tolerate one typo ("godfater" finds "The Godfather").
 */
object LibrarySearch {

    fun search(titles: List<Title>, query: String, limit: Int = 60): List<Title> {
        val words = FilenameParser.normalize(query).split(' ').filter { it.isNotEmpty() }
        if (words.isEmpty()) return emptyList()
        val fullQuery = words.joinToString(" ")

        return titles.asSequence()
            .mapNotNull { t -> score(t, words, fullQuery)?.let { t to it } }
            .sortedWith(compareByDescending<Pair<Title, Int>> { it.second }.thenBy { it.first.displayTitle.lowercase() })
            .take(limit)
            .map { it.first }
            .toList()
    }

    private fun score(t: Title, words: List<String>, fullQuery: String): Int? {
        val name = FilenameParser.normalize(t.displayTitle)
        val alt = FilenameParser.normalize(t.title).takeIf { it != name }
        val nameWords = (name.split(' ') + (alt?.split(' ') ?: emptyList())).filter { it.isNotEmpty() }
        val extraWords = buildList {
            t.displayYear?.let { add(it.toString()) }
            t.meta?.genres?.forEach { addAll(FilenameParser.normalize(it).split(' ')) }
        }
        val episodeWords = (t as? Show)?.episodes
            ?.flatMap { e -> e.name?.let { FilenameParser.normalize(it).split(' ') } ?: emptyList() }
            ?.toSet() ?: emptySet()

        var total = 0
        for (w in words) {
            total += when {
                nameWords.any { it == w } -> 30
                nameWords.any { it.startsWith(w) } -> 20
                extraWords.any { it == w || (w.length >= 3 && it.startsWith(w)) } -> 10
                w.length >= 4 && nameWords.any { withinOneEdit(it, w) || (it.length > w.length && withinOneEdit(it.take(w.length), w)) } -> 8
                episodeWords.any { it == w || (w.length >= 3 && it.startsWith(w)) } -> 4
                else -> return null
            }
        }
        if (name == fullQuery || alt == fullQuery) total += 100
        else if (name.startsWith(fullQuery) || alt?.startsWith(fullQuery) == true) total += 50
        else if (name.contains(fullQuery)) total += 15
        return total
    }

    /** True when a and b differ by at most one insertion, deletion or substitution. */
    fun withinOneEdit(a: String, b: String): Boolean {
        if (a == b) return true
        val (s, l) = if (a.length <= b.length) a to b else b to a
        if (l.length - s.length > 1) return false
        var i = 0
        var j = 0
        var edits = 0
        while (i < s.length && j < l.length) {
            if (s[i] == l[j]) { i++; j++; continue }
            if (++edits > 1) return false
            if (s.length == l.length) i++
            j++
        }
        return edits + (l.length - j) + (s.length - i) <= 1
    }
}
