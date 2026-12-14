package com.ronimus.marquee.data
import org.junit.Assert.*
import org.junit.Test

class Security166Test {
    @Test fun saltedPinAndLegacyMigrationCompatibility() {
        val a = Pin.protect("1234")
        val b = Pin.protect("1234")
        assertNotEquals(a, b)
        assertTrue(Pin.verify("1234", a))
        assertFalse(Pin.verify("1235", a))
        assertTrue(Pin.legacy(Pin.hash("1234")))
        assertTrue(Pin.verify("1234", Pin.hash("1234")))
        assertFalse(Pin.legacy(a))
    }
    @Test fun malformedVerifierFailsClosed() {
        assertFalse(Pin.verify("1234", "pbkdf2:bad:bad"))
        assertFalse(Pin.verify("1234", ""))
        assertFalse(Pin.verify("abcd", Pin.hash("abcd")))
    }
}
