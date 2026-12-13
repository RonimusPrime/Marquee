package com.ronimus.marquee.data

import org.junit.Test

class DownloadIntegrityTest {
    @Test fun acceptsMatchingSourceAndPartialLength() {
        DownloadIntegrity.validate(1000, 123, 1000, 123, 500)
        DownloadIntegrity.validate(1000, 0, 1000, 123, 0)
        DownloadIntegrity.validate(1000, 123, 1000, 123, 1000)
    }

    @Test(expected = IllegalStateException::class)
    fun rejectsChangedSize() {
        DownloadIntegrity.validate(1000, 123, 1200, 123, 500)
    }

    @Test(expected = IllegalStateException::class)
    fun rejectsSameSizeReplacement() {
        DownloadIntegrity.validate(1000, 123, 1000, 456, 500)
    }

    @Test(expected = IllegalStateException::class)
    fun rejectsOversizedPartial() {
        DownloadIntegrity.validate(1000, 123, 1000, 123, 1001)
    }
}
