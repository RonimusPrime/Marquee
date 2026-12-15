package com.ronimus.marquee.stream

/** Limits aggregate request headers even when every individual line is valid. */
internal class HeaderBudget(private val maxFields: Int = 64, private val maxChars: Int = 32768) {
    private var fields = 0
    private var chars = 0
    fun accept(length: Int): Boolean {
        if (length < 0 || fields >= maxFields || length > maxChars - chars - 2) return false
        fields++
        chars += length + 2
        return true
    }
}
