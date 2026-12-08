package com.ronimus.marquee.data

import java.text.Normalizer
import java.util.Locale

data class ParsedName(
    val title: String,
    val year: Int?,
    val season: Int? = null,
    val episode: Int? = null,
    val episodeTitle: String? = null,
) {
    val isEpisode: Boolean get() = season != null && episode != null
}

/** Turns release-style paths into titles. Pure: unit-tested without Android. */
object FilenameParser {
    val VIDEO_EXTENSIONS = setOf("mkv", "mp4", "m4v", "avi", "mov", "wmv", "ts", "m2ts", "mpg", "mpeg", "webm", "flv", "iso")
    val SUBTITLE_EXTENSIONS = setOf("srt", "ass", "ssa", "vtt", "sub")

    private val SXXEXX = Regex("""(?i)\bS(\d{1,2})[ ._-]?E(\d{1,3})(?:[ ._-]?E\d{1,3})*\b""")
    private val LEADING_SXE = Regex("""^(\d{1,2})[.x ](\d{2,3})(?:[ ._-]+(.*))?$""")
    private val NXNN = Regex("""(?i)\b(\d{1,2})x(\d{2,3})\b""")
    private val SEASON_FOLDER = Regex("""(?i)^(?:season|series|staffel|saison|s)[ ._-]*(\d{1,2})$""")
    private val EPISODE_ONLY = Regex("""(?i)(?:^|[ ._-])(?:e|ep|episode)[ ._-]?(\d{1,3})\b""")
    private val LEADING_NUMBER = Regex("""^(\d{1,3})(?:[ ._-]|$)""")
    // Look-around, not consuming the separators, so "Wonder Woman 1984 2020" sees both years.
    private val YEAR = Regex("""(?<![^ (\[])((?:19|20)\d{2})(?=[ )\]]|$)""")
    // Escape every bracket: Android's ICU regex rejects "[^]]" even though the JVM accepts it.
    private val ID_TAG = Regex("""(?i)(?<![a-z])(?:tmdb|tvdb|imdb)(?:id)?-[a-z0-9]+""")
    private val BRACKETS = Regex("""\[[^\]]*\]|\{[^}]*\}""")
    private val JUNK = Regex(
        """(?i)\b(2160p|1080p|1080i|720p|576p|480p|4k|uhd|hdr10\+?|hdr|dv|dolby ?vision|bluray|blu-ray|bdrip|brrip|""" +
            """web-?dl|webrip|web|hdtv|dvdrip|dvd|remux|x264|x265|h ?264|h ?265|hevc|avc|xvid|divx|aac\d?(?: \d\.\d)?|ac3|eac3|""" +
            """ddp?\d?(?: \d\.\d)?|dts(?:-hd)?|truehd|atmos|flac|10bit|8bit|proper|repack|extended|unrated|remastered|""" +
            """imax|internal|limited|multi|subbed|dubbed|complete)\b.*$""",
    )

    // Spelled-out editions, most specific first. Only searched after the year, so a film titled
    // "The Final Cut (2004)" isn't mistaken for an edition.
    private val EDITIONS: List<Pair<Regex, String>> = listOf(
        "director'?s[ ._-]?cut" to "Director's Cut",
        "final[ ._-]?cut" to "Final Cut",
        "legacy[ ._-]?cut" to "Legacy Cut",
        "assembly[ ._-]?cut" to "Assembly Cut",
        "extended[ ._-]?(?:cut|edition|version)?" to "Extended",
        "ultimate[ ._-]?(?:cut|edition)" to "Ultimate Edition",
        "special[ ._-]?edition" to "Special Edition",
        "collector'?s[ ._-]?edition" to "Collector's Edition",
        "(?:\\d+(?:th|st|nd|rd)[ ._-]?)?anniversary[ ._-]?edition" to "Anniversary Edition",
        "criterion(?:[ ._-]?collection)?" to "Criterion",
        "theatrical(?:[ ._-]?(?:cut|version|edition))?" to "Theatrical",
        "unrated(?:[ ._-]?(?:cut|edition))?" to "Unrated",
        "uncut" to "Uncut",
        "redux" to "Redux",
        "open[ ._-]?matte" to "Open Matte",
        "imax(?:[ ._-]?edition)?" to "IMAX",
        "remastered" to "Remastered",
    ).map { (p, label) -> Regex("(?i)(?<![a-z])$p(?![a-z])") to label }
    private val PART = Regex("""(?i)(?<![a-z])(?:part|pt|cd|disc|disk)[ ._-]?(\d{1,2})(?!\d)""")
    private val EDITION_TAG = Regex("""(?i)\{edition-([^}]+)\}""")

    /** The edition named in a file name: a Plex-style {edition-…} tag, or a spelled-out one after the year. */
    fun edition(fileName: String): String? {
        EDITION_TAG.find(fileName)?.let { return it.groupValues[1].trim().ifEmpty { null } }
        val stem = fileName.substringBeforeLast('.').replace(Regex("""[._]"""), " ")
        val year = YEAR.findAll(stem).lastOrNull() ?: return null
        val tail = stem.substring(year.range.last + 1)
        val before = stem.substring(0, year.range.first)
        // Multi-file films ("Part2", "CD1") after the year: each part is offered like a version.
        PART.find(tail)?.let { return "Part ${it.groupValues[1].toInt()}" }
        EDITIONS.firstOrNull { (r, _) -> r.containsMatchIn(tail) }?.second?.let { return it }
        // "Alien.Directors.Cut.1979": an unambiguous edition phrase right before the year.
        val trailing = TRAILING_EDITION.find(before.trimEnd(' ', '(', '[', '-')) ?: return null
        return EDITIONS.firstOrNull { (r, _) -> r.containsMatchIn(trailing.value) }?.second
    }

    fun extension(name: String): String = name.substringAfterLast('.', "").lowercase(Locale.ROOT)
    fun isVideo(name: String): Boolean = extension(name) in VIDEO_EXTENSIONS

    // Plex/Kodi-style local extras named after the film: "Alien (1979)-trailer.mkv", "...-behindthescenes2.mp4".
    private val EXTRA_SUFFIX = Regex("""(?i)-(trailer|teaser|behindthescenes|deleted|deletedscene|featurette|interview|scene|short|other|extra)(\d*)$""")
    private val EXTRA_KINDS = mapOf(
        "trailer" to "Trailer", "teaser" to "Teaser", "behindthescenes" to "Behind the Scenes", "deleted" to "Deleted Scene",
        "deletedscene" to "Deleted Scene", "featurette" to "Featurette", "interview" to "Interview", "scene" to "Scene",
        "short" to "Short", "other" to "Extra", "extra" to "Extra",
    )

    /** True for a video named as an extra of the film beside it ("Title (Year)-trailer.mkv"). */
    fun isExtraFile(name: String): Boolean = isVideo(name) && EXTRA_SUFFIX.containsMatchIn(name.substringBeforeLast('.'))

    /** A readable label for an extra at [path] (a suffixed file, or a file in an Extras/Featurettes… folder). */
    fun extraLabel(path: String): String {
        val name = path.substringAfterLast('/')
        val stem = name.substringBeforeLast('.')
        EXTRA_SUFFIX.find(stem)?.let { m ->
            val kind = EXTRA_KINDS[m.groupValues[1].lowercase()] ?: "Extra"
            return kind + m.groupValues[2].takeIf { it.isNotEmpty() }?.let { " $it" }.orEmpty()
        }
        val clean = stem.replace('_', ' ').replace('.', ' ').replace(Regex("\\s+"), " ").trim()
        val folder = path.substringBeforeLast('/', "").substringAfterLast('/')
        val group = folder.split(' ').joinToString(" ") { w -> w.replaceFirstChar { it.uppercase() } }
        return if (group.isBlank()) clean else "$group: $clean"
    }
    fun isSubtitle(name: String): Boolean = extension(name) in SUBTITLE_EXTENSIONS

    /** [path] is the file path relative to the source root, forward slashes. */
    fun parse(path: String, preferEpisode: Boolean): ParsedName {
        val segments = path.split('/').filter { it.isNotBlank() }
        val fileName = segments.lastOrNull() ?: return ParsedName("", null)
        val folders = segments.dropLast(1)
        val stem = fileName.substringBeforeLast('.')
            .replace(Regex("""[._]"""), " ")

        episodeFrom(stem, folders, preferEpisode)?.let { return it }

        val fromFile = movieFrom(stem)
        // "Movie (2010)/movie.mkv" or "Movie (2010)/CD1.mkv": the folder is more reliable when the file lacks a year.
        val folder = folders.lastOrNull()?.let { movieFrom(it) }
        return when {
            folder != null && folder.year != null && fromFile.year == null -> folder
            fromFile.title.isBlank() && folder != null -> folder
            else -> fromFile
        }
    }

    private fun episodeFrom(stem: String, folders: List<String>, preferEpisode: Boolean): ParsedName? {
        val showFolders = folders.filterNot { SEASON_FOLDER.matches(it.trim()) }
        val folderSeason = folders.asReversed().firstNotNullOfOrNull { SEASON_FOLDER.matchEntire(it.trim())?.groupValues?.get(1)?.toInt() }

        val match = SXXEXX.find(stem) ?: NXNN.find(stem)?.takeIf { YEAR.find(it.value) == null }
        if (match != null) {
            val season = match.groupValues[1].toInt()
            val episode = match.groupValues[2].toInt()
            val before = clean(stem.substring(0, match.range.first))
            val after = cleanEpisodeTitle(stem.substring(match.range.last + 1))
            val (title, year) = splitYear(before.ifBlank { showFolders.lastOrNull()?.let(::clean).orEmpty() })
            return ParsedName(title, year, season, episode, after)
        }

        // "4.01.Perfect Order" inside a season-4 folder: season.episode at the start of the name.
        if (folderSeason != null) LEADING_SXE.matchEntire(stem)?.let { m ->
            val season = m.groupValues[1].toInt()
            if (season == folderSeason) {
                val (title, year) = splitYear(showFolders.lastOrNull()?.let(::clean).orEmpty())
                return ParsedName(title, year, season, m.groupValues[2].toInt(), cleanEpisodeTitle(m.groupValues[3]))
            }
        }

        if (!preferEpisode && folderSeason == null) return null
        val episode = EPISODE_ONLY.find(stem)?.groupValues?.get(1)?.toInt()
            ?: LEADING_NUMBER.find(stem.trim())?.groupValues?.get(1)?.toInt()
            ?: return null
        val showName = showFolders.lastOrNull()?.let(::clean) ?: return null
        val (title, year) = splitYear(showName)
        val epTitle = cleanEpisodeTitle(
            stem.replace(EPISODE_ONLY, " ").replaceFirst(LEADING_NUMBER, " "),
        )?.takeUnless { normalize(it) == normalize(title) }
        return ParsedName(title, year, folderSeason ?: 1, episode, epTitle)
    }

    private fun movieFrom(stem: String): ParsedName {
        // Find the year before dropping release junk: junk words like UNRATED or EXTENDED often come
        // before it ("Saw.II.UNRATED.2005") and cutting there would lose the year.
        val (rawTitle, year) = splitYear(separators(stem))
        val title = stripTrailingEdition(clean(rawTitle)).ifBlank { clean(rawTitle) }
        return if (year == null) ParsedName(stripTrailingEdition(clean(stem)).ifBlank { clean(stem) }, null) else ParsedName(title, year)
    }

    private fun separators(raw: String): String =
        raw.replace(BRACKETS, " ").replace(ID_TAG, " ").replace('_', ' ')
            .replace(Regex("""(?<=\S)\.(?=\S)"""), " ").replace(Regex("""(?<=\s)\.(?=\S)"""), " ")
            .replace(Regex("""\s+"""), " ").trim()

    // Editions that can end a title in a release name ("Alien.Directors.Cut.1979"). Only unambiguous
    // phrases: "The Final Cut" and "Uncut Gems" are films, so those words aren't stripped here.
    private val TRAILING_EDITION = Regex(
        """(?i)\s+(director'?s cut|extended(?: cut| edition| version)?|unrated(?: cut| edition)?|ultimate (?:cut|edition)|special edition|""" +
            """theatrical (?:cut|version)|remastered|collector'?s edition|anniversary edition|legacy cut|assembly cut)\s*$""")

    private fun stripTrailingEdition(title: String): String {
        var t = title.trim()
        while (true) {
            val m = TRAILING_EDITION.find(t) ?: return t
            val rest = t.substring(0, m.range.first).trim()
            if (rest.isBlank()) return t
            t = rest
        }
    }

    private fun splitYear(text: String): Pair<String, Int?> {
        // Take the last year so "2001 A Space Odyssey 1968" keeps its title.
        val matches = YEAR.findAll(text).toList()
        val m = matches.lastOrNull { it.range.first > 0 } ?: return text.trim() to null
        val title = text.substring(0, m.range.first).trim().trimEnd('(', '[', '-', ' ')
        return if (title.isBlank()) text.trim() to null else title to m.groupValues[1].toInt()
    }

    private fun clean(raw: String): String {
        var s = raw.replace(BRACKETS, " ").replace(ID_TAG, " ")
        // Dots/underscores are word separators in release names, but keep "Mr. Robot"-style abbreviations readable.
        s = s.replace('_', ' ').replace(Regex("""(?<=\S)\.(?=\S)"""), " ").replace(Regex("""(?<=\s)\.(?=\S)"""), " ")
        s = s.replace(JUNK, " ")
        s = s.replace(Regex("""\s+-\s*$"""), " ").replace(Regex("""\s+"""), " ")
        return s.trim().trim('-', ' ', '.')
    }

    private fun cleanEpisodeTitle(raw: String): String? =
        clean(raw).trim('-', ' ').takeIf { it.length >= 2 && it.any(Char::isLetter) }

    /** Lower-case ASCII folding used for ids and search. */
    fun normalize(s: String): String {
        val folded = Normalizer.normalize(s, Normalizer.Form.NFD).replace(Regex("""\p{M}+"""), "")
        return folded.lowercase(Locale.ROOT)
            .replace("&", " and ")
            .replace(Regex("""[^a-z0-9]+"""), " ")
            .trim()
    }

    fun movieId(title: String, year: Int?): String = "m:" + normalize(title).replace(' ', '-') + (year?.let { "-$it" } ?: "")
    fun showId(title: String): String = "s:" + normalize(title).replace(' ', '-')
}
