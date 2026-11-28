package com.onsite.app.data.remote

import java.security.MessageDigest
import java.security.SecureRandom

/**
 * One code box decides what this phone becomes:
 *  - `OWN-XXXX-XXXX-XXXX` → owner (supervisor) dashboard
 *  - `EMP101-7KQ2MX`      → worker phone, linked to that worker
 *
 * An owner code is turned into a hidden Firebase email/password login, so no
 * server code is needed (works on the Spark plan). 12 random characters from a
 * 31-letter alphabet ≈ 59 bits — not guessable, and Firebase rate-limits sign-ins.
 */
object AccessCodes {
    enum class Kind { OWNER, WORKER, INVALID }

    private const val ALPHABET = "23456789ABCDEFGHJKMNPQRSTUVWXYZ"
    private val OWNER_FORMAT = Regex("^OWN-[$ALPHABET]{4}-[$ALPHABET]{4}-[$ALPHABET]{4}$")

    /** Reserved domain (RFC 2606): these addresses never receive mail; we never send any. */
    const val OWNER_EMAIL_DOMAIN = "owner.onsite.example.com"

    fun generateOwner(random: SecureRandom = SecureRandom()): String =
        "OWN-" + (1..3).joinToString("-") { (1..4).map { ALPHABET[random.nextInt(ALPHABET.length)] }.joinToString("") }

    /** Uppercases, strips spaces, the QR prefix and accepts owner codes typed without dashes. */
    fun normalize(input: String): String {
        val raw = input.trim().removePrefix(PairingCodes.QR_PREFIX).uppercase().replace(" ", "")
        if (raw.startsWith("OWN")) {
            val body = raw.removePrefix("OWN").replace("-", "")
            return if (body.length == 12) "OWN-" + body.chunked(4).joinToString("-") else raw
        }
        return PairingCodes.normalize(raw)
    }

    fun classify(input: String): Kind {
        val c = normalize(input)
        return when {
            OWNER_FORMAT.matches(c) -> Kind.OWNER
            PairingCodes.isValid(c) -> Kind.WORKER
            else -> Kind.INVALID
        }
    }

    /** Deterministic hidden login for an owner code. */
    fun ownerCredentials(code: String): Pair<String, String> {
        val c = normalize(code)
        val hash = MessageDigest.getInstance("SHA-256").digest(c.toByteArray()).joinToString("") { "%02x".format(it) }
        return "o${hash.take(24)}@$OWNER_EMAIL_DOMAIN" to "onsite:$c"
    }
}
