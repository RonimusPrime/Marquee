package com.ronimus.marquee.data

import java.io.File
import java.io.IOException
import org.junit.Assert.*
import org.junit.Test

class UpdateIntegrity171Test {
    @Test fun verifiesKnownDigestAndRejectsModifiedFile() {
        val file = File.createTempFile("update-test", ".apk")
        try {
            file.writeText("abc")
            val expected = UpdateIntegrity.parseDigest("sha256:ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad")
            assertTrue(UpdateIntegrity.matches(file, expected))
            file.appendText("d")
            assertFalse(UpdateIntegrity.matches(file, expected))
        } finally { file.delete() }
    }
    @Test(expected = IOException::class) fun malformedDigestRejected() {
        UpdateIntegrity.parseDigest("sha256:123")
    }
}
