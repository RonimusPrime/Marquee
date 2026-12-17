package com.ronimus.marquee.data

import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.UUID

/** Timestamped, Windows-safe NAS filenames; UTC avoids ambiguous daylight-saving times. */
internal object ReportNames {
    private const val CAPTURED = "Captured (UTC): "
    private val stamp = DateTimeFormatter.ofPattern("uuuu-MM-dd_HH-mm-ss-SSS'Z'", Locale.ROOT)
        .withZone(ZoneOffset.UTC)

    data class Export(val name: String, val body: String)

    fun captureLine(at: Instant = Instant.now()): String = CAPTURED + at

    fun export(
        text: String,
        playback: Boolean,
        savedAt: Instant = Instant.now(),
        id: UUID = UUID.randomUUID(),
    ): Export {
        // Crash/ANR reports carry the original occurrence time. Old reports and playback
        // snapshots use the save time. Repeated exports still get distinct names.
        val captured = text.lineSequence().take(6).firstOrNull { it.startsWith(CAPTURED) }
            ?.removePrefix(CAPTURED)?.let { runCatching { Instant.parse(it) }.getOrNull() }
        val prefix = if (playback) "playback" else "problem"
        val name = "$prefix-${stamp.format(captured ?: savedAt)}-${id}.txt"
        val body = text.trimEnd() + "\n\nSaved (UTC): $savedAt\n"
        return Export(name, body)
    }
}
