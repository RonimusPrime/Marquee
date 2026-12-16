package com.ronimus.marquee.data

import java.security.MessageDigest
import java.util.Locale

/** Stable sidecar identity survives a Media3 merged-source index change and shifted local copies. */
internal object SubtitleIdentity {
    private const val PREFIX = "mq-sub-"
    private val SIDE_ID = Regex("mq-sub-[0-9a-f]{64}")

    fun sidecarId(path: String): String = PREFIX + MessageDigest.getInstance("SHA-256")
        .digest(path.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(Locale.ROOT, it) }

    fun sidecarKey(formatId: String?): String? =
        formatId?.substringAfterLast(':')?.takeIf { SIDE_ID.matches(it) }

    /** Media3 MergingMediaPeriod prefixes the original Format.id with its child index. */
    fun key(formatId: String?, merged: Boolean): String? {
        sidecarKey(formatId)?.let { return it }
        val id = formatId?.takeIf { it.isNotBlank() } ?: return null
        if (merged && !id.startsWith("0:")) return null
        val original = if (merged) id.removePrefix("0:") else id
        return original.takeIf { it.isNotBlank() }?.let { "embedded:$it" }
    }

    /** Longest matching video stem owns the subtitle; require a separator, not a bare prefix. */
    fun owner(subtitleName: String, videoStems: List<String>): String? {
        val stem = subtitleName.substringBeforeLast('.')
        return videoStems
            .filter { video ->
                stem.equals(video, true) ||
                    (stem.length > video.length && stem.startsWith(video, true) && stem[video.length] in "._- ")
            }
            .maxByOrNull { it.length }
    }
}
