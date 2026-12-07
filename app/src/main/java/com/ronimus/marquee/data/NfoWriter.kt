package com.ronimus.marquee.data

/**
 * Minimal Kodi-format .nfo files (title, year, TMDB id), readable by Kodi, Jellyfin and Emby.
 * Pure; unit-tested. Plot, cast and ratings are deliberately left out: they go stale, and the id
 * alone makes every reader match exactly.
 */
object NfoWriter {
    const val MARKER = "<!-- Written by Marquee -->"

    sealed interface Result {
        data class Write(val text: String) : Result
        /** Already says this; nothing to do. */
        data object Unchanged : Result
        /** Not ours and not safe to edit (unparseable, DTD, URL-only); left alone. */
        data class Skip(val reason: String) : Result
    }

    fun build(isShow: Boolean, title: String, year: Int?, tmdbId: Int): String {
        val root = if (isShow) "tvshow" else "movie"
        return buildString {
            append("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>\n")
            append(MARKER).append('\n')
            append("<$root>\n")
            append("  <title>").append(escape(title)).append("</title>\n")
            if (year != null) append("  <year>").append(year).append("</year>\n")
            append("  <uniqueid type=\"tmdb\" default=\"true\">").append(tmdbId).append("</uniqueid>\n")
            append("</$root>\n")
        }
    }

    /**
     * Brings [existing] in line with the match. Our own files are rewritten whole; another program's
     * file only gets its TMDB id changed (or added), everything else byte-for-byte as it was.
     */
    fun merge(existing: String, isShow: Boolean, title: String, year: Int?, tmdbId: Int): Result {
        if (existing.contains(MARKER)) {
            val fresh = build(isShow, title, year, tmdbId)
            return if (fresh == existing) Result.Unchanged else Result.Write(fresh)
        }
        if (existing.contains("<!DOCTYPE", ignoreCase = true) || existing.contains("<!ENTITY", ignoreCase = true))
            return Result.Skip("has a DTD")
        val root = ROOT.find(existing)?.groupValues?.get(1)?.lowercase() ?: return Result.Skip("not an XML .nfo")
        if (root !in ROOTS) return Result.Skip("unexpected <$root> file")
        val close = Regex("(?is)</\\s*$root\\s*>\\s*\\z").find(existing.trimEnd() + "\n")
            ?: return Result.Skip("trailing text after </$root> (URL-style nfo)")
        if (!balanced(existing)) return Result.Skip("malformed XML")

        UNIQUE_TMDB.find(existing)?.let { m ->
            if (m.groupValues[2].trim() == tmdbId.toString()) return Result.Unchanged
            return Result.Write(existing.replaceRange(m.groups[2]!!.range, tmdbId.toString()))
        }
        TMDBID.find(existing)?.let { m ->
            if (m.groupValues[1].trim() == tmdbId.toString()) return Result.Unchanged
            return Result.Write(existing.replaceRange(m.groups[1]!!.range, tmdbId.toString()))
        }
        val text = existing.trimEnd() + "\n"
        val insertAt = close.range.first
        val indent = INDENT.find(text)?.groupValues?.get(1) ?: "  "
        return Result.Write(text.substring(0, insertAt) + "$indent<uniqueid type=\"tmdb\">$tmdbId</uniqueid>\n" + text.substring(insertAt))
    }

    /**
     * The show's own folder for tvshow.nfo: the deepest folder holding every episode, stepping out of
     * a "Season 2"/"Specials" folder. Null when episodes sit loose at the share root (no show folder).
     */
    fun showFolder(episodePaths: List<String>): String? {
        if (episodePaths.isEmpty()) return null
        val dirs = episodePaths.map { it.trim('/').split('/').dropLast(1) }
        var common = dirs.first()
        for (d in dirs.drop(1)) common = common.zip(d).takeWhile { (a, b) -> a.equals(b, ignoreCase = true) }.map { it.first }
        if (common.isNotEmpty() && SEASON_DIR.matches(common.last())) common = common.dropLast(1)
        return common.joinToString("/").ifEmpty { null }
    }

    /** True when a search result is the same title and year the file name gave, so writing it down is safe. */
    /**
     * Same film: the names agree (ignoring punctuation, a leading "The", Roman vs Arabic numbers) and the
     * years are within one (release names often carry the festival or home-release year). A name that
     * matches only the part before TMDB's subtitle ("Terminator 2" / "Terminator 2: Judgment Day") also
     * counts, but then the year must be exact.
     */
    fun sameTitle(parsedTitle: String, parsedYear: Int?, tmdbTitle: String?, tmdbYear: Int?): Boolean {
        if (tmdbTitle == null || parsedYear == null || tmdbYear == null) return false
        val a = norm(parsedTitle)
        if (a.isEmpty()) return false
        if (a == norm(tmdbTitle) && kotlin.math.abs(parsedYear - tmdbYear) <= 1) return true
        return ':' in tmdbTitle && parsedYear == tmdbYear && a == norm(tmdbTitle.substringBefore(':'))
    }

    /** Show names: years are often missing from folder names, so only the name has to agree. */
    fun sameName(parsedTitle: String, tmdbTitle: String?): Boolean = tmdbTitle != null && norm(parsedTitle) == norm(tmdbTitle)

    private val ROMAN = mapOf("ii" to "2", "iii" to "3", "iv" to "4", "v" to "5", "vi" to "6", "vii" to "7", "viii" to "8", "ix" to "9")

    private fun norm(s: String): String {
        val t = s.lowercase().replace("&", " and ").replace("æ", "ae").replace("œ", "oe").replace("²", " 2").replace("³", " 3")
        val words = java.text.Normalizer.normalize(t, java.text.Normalizer.Form.NFD).replace(Regex("""\p{M}+"""), "")
            .replace("'", "").split(Regex("""[^a-z0-9]+""")).filter { it.isNotEmpty() }.map { ROMAN[it] ?: it }
        return (if (words.firstOrNull() == "the") words.drop(1) else words).joinToString("")
    }

    /** Cheap well-formedness check: every opening tag is closed in order. Catches truncated or hand-mangled files. */
    private fun balanced(text: String): Boolean {
        val body = COMMENTS.replace(CDATA.replace(text, ""), "")
        val stack = ArrayDeque<String>()
        for (m in TAG.findAll(body)) {
            val (slash, name, selfClose) = m.destructured
            when {
                name.startsWith("?") || name.startsWith("!") -> {}
                selfClose == "/" -> {}
                slash == "/" -> if (stack.removeLastOrNull()?.equals(name, true) != true) return false
                else -> stack.addLast(name)
            }
        }
        return stack.isEmpty()
    }

    private fun escape(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")

    private val ROOTS = setOf("movie", "tvshow")
    private val ROOT = Regex("""(?s)^(?:\s|<\?.*?\?>|<!--.*?-->)*<\s*([A-Za-z_][\w.-]*)""")
    private val UNIQUE_TMDB = Regex("""(?is)(<uniqueid[^>]*type\s*=\s*["']tmdb["'][^>]*>)([^<]*)</uniqueid>""")
    private val TMDBID = Regex("""(?is)<tmdbid>([^<]*)</tmdbid>""")
    private val INDENT = Regex("""\n([ \t]+)<""")
    private val TAG = Regex("""<(/?)([?!]?[A-Za-z_][\w.:-]*)[^>]*?(/?)>""")
    private val COMMENTS = Regex("""(?s)<!--.*?-->""")
    private val CDATA = Regex("""(?s)<!\[CDATA\[.*?]]>""")
    private val SEASON_DIR = Regex("""(?i)(season|series|staffel|saison|temporada)[ ._-]*\d+|s\d{1,2}|specials?|extras?""")
}
