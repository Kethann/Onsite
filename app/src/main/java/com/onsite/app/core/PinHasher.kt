package com.onsite.app.core

import java.security.MessageDigest
import java.security.SecureRandom

/**
 * Salted SHA-256 PIN hashing. The PIN itself is never stored. We iterate the
 * digest to slow down offline brute force of a short numeric PIN, and compare
 * in constant time.
 */
object PinHasher {
    const val ITERATIONS = 20_000
    private const val SALT_BYTES = 16

    data class Hashed(val saltHex: String, val hashHex: String)

    fun newSalt(random: SecureRandom = SecureRandom()): ByteArray =
        ByteArray(SALT_BYTES).also { random.nextBytes(it) }

    fun hash(pin: String, salt: ByteArray, iterations: Int = ITERATIONS): ByteArray {
        val md = MessageDigest.getInstance("SHA-256")
        md.update(salt)
        var out = md.digest(pin.toByteArray(Charsets.UTF_8))
        repeat(iterations - 1) {
            md.reset()
            md.update(salt)
            out = md.digest(out)
        }
        return out
    }

    fun create(pin: String): Hashed {
        val salt = newSalt()
        return Hashed(salt.toHex(), hash(pin, salt).toHex())
    }

    fun verify(pin: String, saltHex: String, hashHex: String): Boolean {
        val expected = hashHex.fromHex() ?: return false
        val salt = saltHex.fromHex() ?: return false
        return MessageDigest.isEqual(expected, hash(pin, salt))
    }

    fun isValidPin(pin: String) = pin.length in 4..8 && pin.all { it.isDigit() }

    fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it) }

    fun String.fromHex(): ByteArray? {
        if (length % 2 != 0) return null
        return runCatching { ByteArray(length / 2) { substring(it * 2, it * 2 + 2).toInt(16).toByte() } }.getOrNull()
    }
}
