package com.ronimus.marquee.data

import java.io.File
import java.io.IOException
import java.security.MessageDigest

internal object UpdateIntegrity {
    fun parseDigest(value: String): String {
        if (!value.matches(Regex("sha256:[0-9a-fA-F]{64}"))) throw IOException("Invalid release asset digest")
        return value.substringAfter(':').lowercase(java.util.Locale.ROOT)
    }

    fun hex(bytes: ByteArray): String = bytes.joinToString("") { "%02x".format(it) }

    fun matches(file: File, expected: String): Boolean {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                digest.update(buffer, 0, n)
            }
        }
        return MessageDigest.isEqual(hex(digest.digest()).toByteArray(Charsets.US_ASCII), expected.toByteArray(Charsets.US_ASCII))
    }
}
