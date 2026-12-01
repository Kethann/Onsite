package com.onsite.app.sms

import java.util.Locale

/**
 * The text a worker phone sends to the owner when it has no internet, and how the owner's phone reads it back.
 *
 *   OnSite LOC1 <workerId> <lat>,<lng> <epochSeconds> <battery%> [note]
 *   OnSite LOC1 5b1c...-... 17.38512,78.48671 1764500000 76 ALERT Left site - Ravi
 *
 * Everything before the note is plain ASCII so the message stays one 160-character SMS (a single non-GSM character
 * would shrink it to 70). The note is only for a person reading the text; the app ignores it.
 * Pure Kotlin so it is unit-tested.
 */
object SmsLocationCodec {
    const val PREFIX = "OnSite LOC1"
    private const val MAX_LEN = 160
    private const val MAX_FUTURE_MS = 10 * 60_000L
    private const val MAX_AGE_MS = 7L * 24 * 60 * 60_000L

    data class Parsed(val workerId: String, val lat: Double, val lng: Double, val atMs: Long, val battery: Int, val note: String)

    fun encode(workerId: String, lat: Double, lng: Double, atMs: Long, battery: Int, note: String = ""): String {
        val head = "$PREFIX $workerId ${"%.5f".format(Locale.US, lat)},${"%.5f".format(Locale.US, lng)} " +
            "${atMs / 1000} ${battery.coerceIn(0, 100)}"
        val clean = note.filter { it.code in 32..126 }.trim()
        return if (clean.isEmpty()) head else "$head $clean".take(MAX_LEN).trimEnd()
    }

    private val pattern = Regex(
        """^OnSite LOC1 ([A-Za-z0-9-]{8,64}) (-?\d{1,3}\.\d+),(-?\d{1,3}\.\d+) (\d{9,11}) (\d{1,3})(?: (.*))?$""",
        RegexOption.DOT_MATCHES_ALL,
    )

    /** The location in [body], or null when it isn't one of ours or its numbers make no sense. */
    fun parse(body: String, nowMs: Long): Parsed? {
        val m = pattern.matchEntire(body.trim()) ?: return null
        val lat = m.groupValues[2].toDoubleOrNull() ?: return null
        val lng = m.groupValues[3].toDoubleOrNull() ?: return null
        val atMs = (m.groupValues[4].toLongOrNull() ?: return null) * 1000
        val battery = m.groupValues[5].toIntOrNull() ?: return null
        if (lat !in -90.0..90.0 || lng !in -180.0..180.0 || battery !in 0..100) return null
        if (atMs > nowMs + MAX_FUTURE_MS || atMs < nowMs - MAX_AGE_MS) return null // a clock far off, or an old replay
        return Parsed(m.groupValues[1], lat, lng, atMs, battery, m.groupValues[6].trim())
    }
}
