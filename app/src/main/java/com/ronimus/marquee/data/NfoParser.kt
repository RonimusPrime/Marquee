package com.ronimus.marquee.data

/**
 * Exact-match hints already present in a library: Kodi/Jellyfin/Emby .nfo files and id tags in
 * folder or file names ("{tmdb-603}", "[tmdbid-603]", "tmdb-603"). Pure; unit-tested.
 */
object NfoParser {
    data class Hint(val tmdbId: Int?, val title: String?, val year: Int?)

    private val TAG = Regex("""(?i)[\[{(]\s*tmdb(?:id)?\s*[-=:]\s*(\d+)\s*[\]})]|(?<![a-z])tmdb(?:id)?-(\d+)""")
    private val UNIQUE_TMDB = Regex("""(?is)<uniqueid[^>]*type\s*=\s*["']tmdb["'][^>]*>\s*(\d+)\s*</uniqueid>""")
    private val TMDBID = Regex("""(?is)<tmdbid>\s*(\d+)\s*</tmdbid>""")
    private val TMDB_URL = Regex("""(?i)themoviedb\.org/(?:movie|tv)/(\d+)""")
    private val TITLE = Regex("""(?is)<title>\s*(.*?)\s*</title>""")
    private val YEAR = Regex("""(?is)<year>\s*(\d{4})\s*</year>""")
    private val PREMIERED = Regex("""(?is)<premiered>\s*(\d{4})""")

    /** TMDB id from a path's folder or file names, innermost first. */
    fun tmdbIdFromPath(path: String): Int? =
        path.split('/').asReversed().firstNotNullOfOrNull { seg ->
            TAG.find(seg)?.let { m -> (m.groupValues[1].ifEmpty { m.groupValues[2] }).toIntOrNull() }
        }

    /** Parses an .nfo (XML) or a bare URL-style nfo that just contains a TMDB link. */
    fun parse(text: String): Hint {
        val id = UNIQUE_TMDB.find(text)?.groupValues?.get(1)?.toIntOrNull()
            ?: TMDBID.find(text)?.groupValues?.get(1)?.toIntOrNull()
            ?: TMDB_URL.find(text)?.groupValues?.get(1)?.toIntOrNull()
        val title = TITLE.find(text)?.groupValues?.get(1)?.let(::unescape)?.takeIf { it.isNotBlank() }
        val year = YEAR.find(text)?.groupValues?.get(1)?.toIntOrNull() ?: PREMIERED.find(text)?.groupValues?.get(1)?.toIntOrNull()
        return Hint(id, title, year)
    }

    private fun unescape(s: String) = s.replace("&amp;", "&").replace("&lt;", "<").replace("&gt;", ">")
        .replace("&quot;", "\"").replace("&apos;", "'").replace("&#39;", "'")
}
