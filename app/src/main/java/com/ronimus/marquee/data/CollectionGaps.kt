package com.ronimus.marquee.data

import com.ronimus.marquee.model.Library

/** One film of a TMDB collection. */
@kotlinx.serialization.Serializable
data class CollectionPart(val tmdbId: Int, val title: String, val releaseDate: String, val poster: String?, val overview: String) {
    val year: Int? get() = releaseDate.take(4).toIntOrNull()
}

/** Films in TMDB collections that aren't in the library ("You have 3 of 4 Alien films"). */
object CollectionGaps {
    data class Gap(val collectionId: Int, val name: String, val owned: Int, val missing: List<CollectionPart>, val upcoming: List<CollectionPart>)

    /** TMDB collections with at least one film in the library: id → name. */
    fun collectionsIn(library: Library): Map<Int, String> =
        library.movies.mapNotNull { m -> m.meta?.collectionId?.let { it to (m.meta?.collectionName ?: m.displayTitle) } }.toMap()

    /**
     * What's missing from one collection: released films not owned, and ones not out yet
     * ([today] is "yyyy-MM-dd"). Owned is matched by TMDB id.
     */
    fun gap(collectionId: Int, name: String, parts: List<CollectionPart>, library: Library, today: String): Gap {
        val owned = library.movies.mapNotNull { it.meta?.tmdbId }.toSet()
        val notOwned = parts.filter { it.tmdbId !in owned }
        val (released, upcoming) = notOwned.partition { it.releaseDate.isNotEmpty() && it.releaseDate <= today }
        return Gap(collectionId, name.removeSuffix(" Collection").trim() + " Collection", parts.size - notOwned.size, released, upcoming)
    }

    fun text(gaps: List<Gap>): String = buildString {
        appendLine("Marquee: films missing from your collections")
        appendLine()
        val incomplete = gaps.filter { it.missing.isNotEmpty() }.sortedBy { it.name.lowercase() }
        appendLine("${incomplete.size} of ${gaps.size} collections are incomplete; ${incomplete.sumOf { it.missing.size }} films missing.")
        incomplete.forEach { g ->
            appendLine()
            appendLine("${g.name}  (have ${g.owned} of ${g.owned + g.missing.size + g.upcoming.size})")
            g.missing.forEach { appendLine("    ${it.title} (${it.year ?: "?"})") }
            g.upcoming.forEach { appendLine("    ${it.title} (coming ${it.releaseDate.ifEmpty { "TBA" }})") }
        }
    }
}
