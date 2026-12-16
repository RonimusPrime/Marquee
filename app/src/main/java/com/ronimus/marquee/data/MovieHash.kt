package com.ronimus.marquee.data

import java.io.EOFException
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** OpenSubtitles moviehash: content fingerprint, not a cryptographic integrity check.
 * Reads just the first and last 64 KiB. See https://opensubtitles.github.io/oshash/ .
 */
internal object MovieHash {
    private const val CHUNK = 65_536

    fun calculate(size: Long, read: (ByteArray, Long, Int, Int) -> Int): String? {
        if (size < 2L * CHUNK) return null
        fun sumAt(position: Long): Long? {
            val bytes = ByteArray(CHUNK)
            var offset = 0
            while (offset < bytes.size) {
                val n = read(bytes, position + offset, offset, bytes.size - offset)
                if (n <= 0 || n > bytes.size - offset) throw EOFException("Incomplete movie hash read")
                offset += n
            }
            val buffer = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
            val first = buffer.long
            var sum = first
            var varied = false
            while (buffer.hasRemaining()) {
                val word = buffer.long
                sum += word // Natural 64-bit wraparound, as required by the hash.
                if (word != first) varied = true
            }
            return sum.takeIf { varied }
        }
        val first = sumAt(0L) ?: return null
        val last = sumAt(size - CHUNK) ?: return null
        if (first + last == 0L) return null
        return (size + first + last).toULong().toString(16).padStart(16, '0')
    }
}
