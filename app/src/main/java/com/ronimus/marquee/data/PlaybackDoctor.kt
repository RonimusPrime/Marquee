package com.ronimus.marquee.data

/** Advisory diagnostics only: averages and sampled throughput are not peak bitrate guarantees. */
object PlaybackDoctor {
    fun averageBitrate(bytes: Long, durationMs: Long): Long? =
        if (bytes <= 0 || durationMs <= 0) null
        else (bytes.toDouble() * 8000.0 / durationMs).toLong().takeIf { it > 0 }

    fun hints(average: Long?, bandwidth: Long, bufferedMs: Long, droppedFrames: Int, buffering: Boolean, network: Boolean): List<String> = buildList {
        if (buffering) add("Buffering now; inspect connection and source.")
        if (network && average != null && bandwidth > 0 && bandwidth.toDouble() < average * 1.25)
            add("Estimated network headroom is low relative to average file bitrate.")
        if (network && buffering && bufferedMs < 2000) add("Little buffered media available.")
        if (droppedFrames > 0) add("Dropped frames recorded; inspect decoder and display mode.")
        if (isEmpty()) add("No current warning from available counters.")
    }
}
