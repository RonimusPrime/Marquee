package com.ronimus.marquee.data

internal object DownloadIntegrity {
    fun validate(expectedSize: Long, expectedModifiedMs: Long, currentSize: Long, currentModifiedMs: Long, partialBytes: Long) {
        check(expectedSize > 0 && currentSize == expectedSize) {
            "Source size changed; remove this download and queue it again"
        }
        check(expectedModifiedMs <= 0 || currentModifiedMs == expectedModifiedMs) {
            "Source modification time changed; remove this download and queue it again"
        }
        check(partialBytes in 0..expectedSize) {
            "Partial download length is invalid; remove this download and queue it again"
        }
    }
}
