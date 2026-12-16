package com.ronimus.marquee.data

import java.util.Locale

/** One OpenSubtitles search result. */
data class SubtitleResult(
    val fileId: Long,
    val release: String,
    val language: String,
    val downloads: Int,
    val hearingImpaired: Boolean,
    val fileName: String?,
    val hashMatched: Boolean = false,
)

/**
 * Foreign-language films: when the audio isn't in one of the user's subtitle languages and the file
 * has no subtitles in them either, fetch the best match from OpenSubtitles on its own.
 */
object AutoSubs {
    /** "en", "eng", "en-US", "English" → "eng"; null when unknown. */
    fun normalize(lang: String?): String? {
        val l = lang?.trim()?.lowercase()?.takeIf { it.isNotEmpty() && it != "und" && it != "mul" && it != "zxx" } ?: return null
        val base = l.substringBefore('-').substringBefore('_')
        if (base.length == 2 || base.length == 3) {
            return runCatching { Locale(base).isO3Language }.getOrNull()?.takeIf { it.isNotEmpty() } ?: base
        }
        // A language name ("english").
        return Locale.getAvailableLocales().firstOrNull { it.getDisplayLanguage(Locale.ENGLISH).equals(base, true) }
            ?.let { runCatching { it.isO3Language }.getOrNull() }
    }

    /** The user's subtitle languages ("en,es") in their order. */
    fun preferred(setting: String): List<String> = setting.split(',', ';', ' ').mapNotNull { it.trim().takeIf { s -> s.isNotEmpty() } }

    /**
     * The language to fetch (as written in [preferred], e.g. "en"), or null when nothing is needed:
     * unknown audio, audio already in a preferred language, or subtitles in one already there.
     */
    fun needed(audioLang: String?, textLangs: List<String?>, preferred: List<String>, always: Boolean = false): String? {
        val want = preferred.mapNotNull { p -> normalize(p)?.let { p to it } }
        if (want.isEmpty()) return null
        // Subtitles always on: wanted whatever the audio is (and even when its language is unknown).
        if (!always) {
            val audio = normalize(audioLang) ?: return null
            if (want.any { it.second == audio }) return null
        }
        val have = textLangs.mapNotNull(::normalize).toSet()
        if (want.any { it.second in have }) return null
        return want.first().first
    }

    /** Prefer an exact video hash match before hearing-impaired status or download popularity. */
    fun best(results: List<SubtitleResult>, lang: String): SubtitleResult? {
        val target = normalize(lang) ?: return null
        val inLang = results.filter { normalize(it.language) == target }
        return inLang.sortedWith(compareByDescending<SubtitleResult> { it.hashMatched }
            .thenBy { it.hearingImpaired }.thenByDescending { it.downloads }).firstOrNull()
    }
}
