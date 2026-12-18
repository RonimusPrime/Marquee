package com.ronimus.marquee.smb

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream

/** Local input limit, not a failed NAS connection. */
internal class ArtworkTooLargeException(limit: Int) : IOException("Artwork exceeds the ${limit / (1024 * 1024)} MB limit")

/** Limits apply only to artwork, not videos, subtitles, backups or other NAS reads. */
internal object ArtworkLimits {
    const val MAX_BYTES = 16 * 1024 * 1024
    private const val MAX_PIXELS = 3_000_000L
    private const val MAX_EDGE = 2400

    /** Bound the encoded input even for an unknown or stale file size. */
    fun read(input: InputStream, limit: Int = MAX_BYTES): ByteArray {
        require(limit > 0)
        val buffer = ByteArray(minOf(64 * 1024, limit))
        val output = ByteArrayOutputStream()
        while (true) {
            // Read at most one byte beyond the cap, to distinguish exact-size files from oversized ones.
            val allowed = minOf(buffer.size, limit - output.size())
            if (allowed == 0) {
                if (input.read() != -1) throw ArtworkTooLargeException(limit)
                return output.toByteArray()
            }
            val n = input.read(buffer, 0, allowed)
            if (n == -1) return output.toByteArray()
            if (n == 0) {
                val one = input.read()
                if (one == -1) return output.toByteArray()
                output.write(one)
            } else output.write(buffer, 0, n)
        }
    }

    /** Keep poster/backdrop quality while guarding both dimensions and total decoded pixels. */
    fun sampleSize(width: Int, height: Int): Int {
        if (width <= 0 || height <= 0) return 1
        val maxWidth = if (height > width) 600 else 1600
        val maxHeight = 1000
        var sample = 1
        fun scaled(value: Int): Long = (value.toLong() + sample - 1) / sample
        while (scaled(width) >= maxWidth * 2L || scaled(height) >= maxHeight * 2L ||
            scaled(width) > MAX_EDGE || scaled(height) > MAX_EDGE || scaled(width) * scaled(height) > MAX_PIXELS) {
            sample *= 2
        }
        return sample
    }
}
