package com.ronimus.marquee.data

/** Width and height from the first bytes of a JPEG, PNG or WebP file, without decoding it. */
object ImageSize {
    fun read(b: ByteArray): Pair<Int, Int>? = when {
        b.size >= 24 && b[0] == 0x89.toByte() && b[1] == 'P'.code.toByte() && b[2] == 'N'.code.toByte() -> be32(b, 16) to be32(b, 20)
        b.size >= 4 && b[0] == 0xFF.toByte() && b[1] == 0xD8.toByte() -> jpeg(b)
        b.size >= 30 && String(b, 0, 4, Charsets.US_ASCII) == "RIFF" && String(b, 8, 4, Charsets.US_ASCII) == "WEBP" -> webp(b)
        else -> null
    }?.takeIf { (w, h) -> w > 0 && h > 0 }

    private fun u8(b: ByteArray, i: Int) = b[i].toInt() and 0xFF
    private fun be16(b: ByteArray, i: Int) = (u8(b, i) shl 8) or u8(b, i + 1)
    private fun be32(b: ByteArray, i: Int) = (be16(b, i) shl 16) or be16(b, i + 2)
    private fun le16(b: ByteArray, i: Int) = u8(b, i) or (u8(b, i + 1) shl 8)

    private fun jpeg(b: ByteArray): Pair<Int, Int>? {
        var i = 2
        while (i + 9 < b.size) {
            if (u8(b, i) != 0xFF) { i++; continue }
            val marker = u8(b, i + 1)
            if (marker == 0xD8 || marker == 0x01 || marker in 0xD0..0xD7) { i += 2; continue }
            val len = be16(b, i + 2)
            // Start-of-frame markers (not DHT C4, JPG C8, DAC CC) carry the size.
            if (marker in 0xC0..0xCF && marker != 0xC4 && marker != 0xC8 && marker != 0xCC) return be16(b, i + 7) to be16(b, i + 5)
            if (len < 2) return null
            i += 2 + len
        }
        return null
    }

    private fun webp(b: ByteArray): Pair<Int, Int>? = when (String(b, 12, 4, Charsets.US_ASCII)) {
        "VP8X" -> (1 + (u8(b, 24) or (u8(b, 25) shl 8) or (u8(b, 26) shl 16))) to (1 + (u8(b, 27) or (u8(b, 28) shl 8) or (u8(b, 29) shl 16)))
        "VP8 " -> (le16(b, 26) and 0x3FFF) to (le16(b, 28) and 0x3FFF)
        "VP8L" -> {
            val bits = u8(b, 21) or (u8(b, 22) shl 8) or (u8(b, 23) shl 16) or (u8(b, 24) shl 24)
            (1 + (bits and 0x3FFF)) to (1 + ((bits shr 14) and 0x3FFF))
        }
        else -> null
    }

    /** A poster is portrait (about 2:3). Wide or square pictures, and tiny ones, are probably film stills or logos. */
    fun posterProblem(w: Int, h: Int): String? = when {
        w >= h * 0.85 -> "wide picture (${w}×$h) — probably a film still, not a poster"
        h < 300 -> "very small (${w}×$h)"
        else -> null
    }
}
