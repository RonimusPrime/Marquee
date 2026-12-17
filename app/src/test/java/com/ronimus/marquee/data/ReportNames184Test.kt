package com.ronimus.marquee.data

import java.time.Instant
import java.util.UUID
import org.junit.Assert.*
import org.junit.Test

class ReportNames184Test {
    private val time = Instant.parse("2026-12-16T21:03:45.123Z")
    private val saved = Instant.parse("2026-12-17T01:02:03.456Z")
    private val id = UUID.fromString("9ebd8efd-ffde-4d10-a251-2f2fa18d5332")

    @Test fun crashUsesOccurrenceTimeNotLaterExportTime() {
        val text = "Marquee\n" + ReportNames.captureLine(time) + "\nThread: SeekThumbnails\n"
        val report = ReportNames.export(text, false, saved, id)
        assertEquals("problem-2026-12-16_21-03-45-123Z-$id.txt", report.name)
        assertTrue(report.body.contains("Captured (UTC): $time"))
        assertTrue(report.body.contains("Saved (UTC): $saved"))
    }

    @Test fun playbackAndLegacyReportsUseSaveTimeAndUniqueNames() {
        val report = ReportNames.export("Playback", true, saved, id)
        assertEquals("playback-2026-12-17_01-02-03-456Z-$id.txt", report.name)
        val other = ReportNames.export("Playback", true, saved, UUID.fromString("7475b2aa-9534-4d43-ab01-edefd2ffb935"))
        assertNotEquals(report.name, other.name)
        assertTrue(ReportNames.export("Old report", false, saved, id).name.startsWith("problem-2026-12-17_01-02-03-456Z"))
        assertFalse(report.name.any { it in "<>:\"/\\|?*" })
    }
}
