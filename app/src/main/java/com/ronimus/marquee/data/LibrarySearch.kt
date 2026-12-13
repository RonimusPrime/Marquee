package com.ronimus.marquee.data

import com.ronimus.marquee.model.Show
import com.ronimus.marquee.model.Title
import com.ronimus.marquee.model.CastMember

/**
 * Ranked search over titles, years, genres and episode names. Every query word must match
 * something; words of 4+ letters tolerate one typo ("godfater" finds "The Godfather").
 */
object LibrarySearch {

    /**
     * Everyday words for genres and decades. A query word still matches titles as typed ("Spy Kids");
     * these only add another way for it to match (kids → the Family genre).
     */
    private val SYNONYMS: Map<String, List<String>> = mapOf(
        "scifi" to listOf("science", "fiction"), "cartoons" to listOf("animation"), "cartoon" to listOf("animation"),
        "animated" to listOf("animation"), "anime" to listOf("animation"), "documentaries" to listOf("documentary"),
        "docs" to listOf("documentary"), "kids" to listOf("family"), "romcom" to listOf("romance", "comedy"),
        "scary" to listOf("horror"), "funny" to listOf("comedy"), "westerns" to listOf("western"),
        "fifties" to listOf("1950s"), "sixties" to listOf("1960s"), "seventies" to listOf("1970s"),
        "eighties" to listOf("1980s"), "nineties" to listOf("1990s"),
    )

    /** Two-word nicknames joined so they can be looked up: "sci fi" → "scifi". */
    private fun join(q: String): String = " $q ".replace(" sci fi ", " scifi ").replace(" rom com ", " romcom ").trim()

    /**
     * "Play Aliens on Marquee": the one title to start straight away, or null to show search results
     * instead. Taken when its name matches what was said, or when it's the only result.
     */
    fun voicePick(results: List<Title>, query: String): Title? {
        val q = FilenameParser.normalize(query).removePrefix("the ").trim()
        if (q.isEmpty()) return null
        fun n(t: Title) = FilenameParser.normalize(t.displayTitle).removePrefix("the ").trim()
        val exact = results.filter { n(it) == q || "${n(it)} ${it.displayYear}" == q }
        return when {
            exact.size == 1 -> exact.single()
            exact.size > 1 -> exact.maxByOrNull { it.displayYear ?: 0 } // same name: the newest (e.g. a remake), as people usually mean
            results.size == 1 -> results.single()
            else -> null
        }
    }

    /** Search results by kind, for the grouped results page. */
    data class Grouped(
        val movies: List<Title>, val shows: List<Title>,
        val collections: List<MovieCollection>, val people: List<CastMember>,
    ) {
        val isEmpty get() = movies.isEmpty() && shows.isEmpty() && collections.isEmpty() && people.isEmpty()
    }

    /**
     * [search] split into films and shows, plus collections whose name matches every word, and people in
     * the library (cast, top-billed) whose name does: most films first.
     */
    fun grouped(titles: List<Title>, collections: List<MovieCollection>, query: String, includePeople: Boolean = true): Grouped {
        val hits = search(titles, query)
        val words = join(FilenameParser.normalize(query)).split(' ').filter { it.isNotEmpty() }
        if (words.isEmpty()) return Grouped(emptyList(), emptyList(), emptyList(), emptyList())
        fun nameMatches(name: String): Boolean {
            val parts = FilenameParser.normalize(name).split(' ').filter { it.isNotEmpty() }
            return words.isNotEmpty() && words.all { w -> parts.any { it == w || (w.length >= 2 && it.startsWith(w)) } }
        }
        val colls = collections.filter { nameMatches(it.name.removeSuffix(" Collection")) }
        val people = if (!includePeople) emptyList() else titles.asSequence()
            .flatMap { t -> t.meta?.people.orEmpty().take(10).asSequence() }
            .filter { it.id > 0 && nameMatches(it.name) }
            .groupBy { it.id }
            .values.sortedByDescending { it.size }
            .take(12)
            .map { group -> group.firstOrNull { it.photo != null } ?: group.first() }
        return Grouped(hits.filterIsInstance<com.ronimus.marquee.model.Movie>(), hits.filterIsInstance<Show>(), colls, people)
    }

    fun search(titles: List<Title>, query: String, limit: Int = 60): List<Title> {
        val words = join(FilenameParser.normalize(query)).split(' ').filter { it.isNotEmpty() }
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
            t.displayYear?.let { y ->
                add(y.toString())
                // Decades: "1980s" and "80s" (and "2010s"/"10s").
                val d = y / 10 * 10
                add("${d}s"); add("${d % 100}s".padStart(3, '0'))
            }
            t.meta?.genres?.forEach { addAll(FilenameParser.normalize(it).split(' ')) }
        }
        // Cast (top billed) and director, so "sigourney weaver" or "ridley scott" finds their films.
        val people = (t.meta?.people.orEmpty().take(10).map { it.name } + listOfNotNull(t.meta?.director)).map { FilenameParser.normalize(it) }
        val peopleWords = people.flatMap { it.split(' ') }.filter { it.length >= 2 }.toSet()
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
                peopleWords.contains(w) -> 12
                w.length >= 3 && peopleWords.any { it.startsWith(w) } -> 9
                episodeWords.any { it == w || (w.length >= 3 && it.startsWith(w)) } -> 4
                SYNONYMS[w]?.all { alt -> extraWords.contains(alt) } == true -> 10
                else -> return null
            }
        }
        // The whole query is a person's name: their films first.
        if (words.size >= 2 && people.any { it == fullQuery || it.contains(fullQuery) }) total += 40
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

/**
 * TMDB images at a size that suits the screen: on a 4K TV a 1280-pixel backdrop is visibly soft,
 * so TVs ask for the original; posters shown large step up from 500 to 780 pixels. Other URLs
 * (NAS artwork) are returned as they are.
 */
object TmdbImages {
    fun backdrop(url: String?, tv: Boolean): String? =
        if (!tv || url == null) url else url.replace("image.tmdb.org/t/p/w1280/", "image.tmdb.org/t/p/original/")

    fun largePoster(url: String?, tv: Boolean): String? =
        if (!tv || url == null) url else url.replace("image.tmdb.org/t/p/w500/", "image.tmdb.org/t/p/w780/")
}
