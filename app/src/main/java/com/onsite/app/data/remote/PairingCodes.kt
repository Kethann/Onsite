package com.onsite.app.data.remote

import java.security.SecureRandom

/**
 * Server-issued pairing codes look like `EMP101-7KQ2MX`: a human-friendly
 * worker number plus 6 random characters (~1 billion combinations) from an
 * alphabet without look-alikes (no 0/O, 1/I/L).
 */
object PairingCodes {
    private const val ALPHABET = "23456789ABCDEFGHJKMNPQRSTUVWXYZ"
    private val FORMAT = Regex("^[A-Z]{3}\\d{3,4}-[A-Z0-9]{6}$")
    const val QR_PREFIX = "onsite://pair?code="

    fun generate(workerNumber: Int, random: SecureRandom = SecureRandom()): String {
        val suffix = (1..6).map { ALPHABET[random.nextInt(ALPHABET.length)] }.joinToString("")
        return "EMP%03d-%s".format(workerNumber, suffix)
    }

    fun normalize(input: String): String {
        val raw = input.trim().removePrefix(QR_PREFIX).uppercase().replace(" ", "")
        // Accept codes typed without the dash: EMP1017KQ2MX
        return if (!raw.contains('-') && raw.length >= 12) raw.dropLast(6) + "-" + raw.takeLast(6) else raw
    }

    fun isValid(code: String) = FORMAT.matches(code)

    fun qrPayload(code: String) = QR_PREFIX + code
}
