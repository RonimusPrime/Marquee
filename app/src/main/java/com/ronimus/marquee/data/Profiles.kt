package com.ronimus.marquee.data

import kotlinx.serialization.Serializable

/**
 * A viewer. Each profile has its own progress, My List and collections, kept on the NAS as
 * `.marquee/state-<id>.json` (the main profile keeps `state.json`). The id comes from the name, so
 * creating "Kids" on the TV and on the tablet gives both the same Kids profile.
 */
@Serializable
data class Profile(
    val id: String,
    val name: String,
    val kids: Boolean = false,
    /** Highest rating a kids profile sees: "G", "PG" or "PG-13". */
    val kidsLevel: String = "PG",
    val color: Long = 0xFFE50914,
) {
    companion object {
        const val MAIN = "main"
        val COLORS = listOf(0xFFE50914, 0xFF2196F3, 0xFF4CAF50, 0xFFFF9800, 0xFF9C27B0, 0xFF00BCD4)

        /** "Kids", "kids " and "KIDS" are the same profile; never "main". */
        fun idFor(name: String): String {
            val slug = name.trim().lowercase().replace(Regex("[^a-z0-9]+"), "-").trim('-').ifEmpty { "profile" }
            return if (slug == MAIN) "main-2" else slug
        }
    }
}

/** What a kids profile may see. */
object KidsFilter {
    private val G = setOf("G", "TV-Y", "TV-Y7", "TV-Y7-FV", "TV-G")
    private val PG = G + setOf("PG", "TV-PG")
    private val PG13 = PG + setOf("PG-13", "TV-14")

    fun allowed(level: String): Set<String> = when (level) { "G" -> G; "PG-13" -> PG13; else -> PG }

    /**
     * Rated titles pass by rating. Unrated ones pass only when TMDB files them as Animation or Family
     * and not Horror, so an unrated adult film never slips through.
     */
    fun allows(certification: String?, genres: List<String>, level: String): Boolean {
        val cert = certification?.trim()?.uppercase()?.takeIf { it.isNotEmpty() && it != "NR" && it != "UNRATED" && it != "NOT RATED" }
        if (cert != null) return cert in allowed(level)
        return ("Animation" in genres || "Family" in genres) && "Horror" !in genres
    }
}

/** The part of the library [p] may see: everything, or for a kids profile what [KidsFilter] allows. */
fun com.ronimus.marquee.model.Library.forProfile(p: Profile): com.ronimus.marquee.model.Library =
    if (!p.kids) this else copy(
        movies = movies.filter { KidsFilter.allows(it.meta?.certification, it.meta?.genres.orEmpty(), p.kidsLevel) },
        shows = shows.filter { KidsFilter.allows(it.meta?.certification, it.meta?.genres.orEmpty(), p.kidsLevel) },
    )

object Pin {
    fun hash(pin: String): String = java.security.MessageDigest.getInstance("SHA-256")
        .digest(("marquee-pin:" + pin).toByteArray()).joinToString("") { "%02x".format(it) }
}
