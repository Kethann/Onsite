package com.onsite.app

import com.onsite.app.core.PinHasher
import com.onsite.app.core.PinHasher.toHex
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PinHasherTest {
    @Test fun verifiesCorrectPinOnly() {
        val h = PinHasher.create("4821")
        assertTrue(PinHasher.verify("4821", h.saltHex, h.hashHex))
        assertFalse(PinHasher.verify("4822", h.saltHex, h.hashHex))
        assertFalse(PinHasher.verify("", h.saltHex, h.hashHex))
    }

    @Test fun samePinDifferentSaltGivesDifferentHash() {
        assertNotEquals(PinHasher.create("1234").hashHex, PinHasher.create("1234").hashHex)
    }

    @Test fun singleIterationMatchesPlainSaltedSha256() {
        val salt = ByteArray(16) { it.toByte() }
        val md = java.security.MessageDigest.getInstance("SHA-256")
        md.update(salt)
        val expected = md.digest("1234".toByteArray()).toHex()
        assertEquals(expected, PinHasher.hash("1234", salt, iterations = 1).toHex())
    }

    @Test fun hashIsNotThePin() {
        val h = PinHasher.create("123456")
        assertFalse(h.hashHex.contains("123456"))
        assertEquals(64, h.hashHex.length)
    }

    @Test fun pinValidation() {
        assertTrue(PinHasher.isValidPin("1234"))
        assertTrue(PinHasher.isValidPin("12345678"))
        assertFalse(PinHasher.isValidPin("123"))
        assertFalse(PinHasher.isValidPin("12a4"))
    }

    @Test fun corruptStoredValuesFailClosed() {
        assertFalse(PinHasher.verify("1234", "zz", "abc"))
    }
}
