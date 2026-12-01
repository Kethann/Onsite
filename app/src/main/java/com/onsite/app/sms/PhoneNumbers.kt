package com.onsite.app.sms

/** Cleans a typed mobile number for SMS. Pure Kotlin so it is unit-tested. */
object PhoneNumbers {
    /** "+91 90000-00000" and "90000 00000" both become "+919000000000"; null if it can't be a phone number (7 to 15 digits). */
    fun normalize(raw: String): String? {
        val t = raw.trim()
        if (t.isEmpty()) return null
        if (t.any { !(it.isDigit() || it in " +-()." ) }) return null
        if (t.count { it == '+' } > 1 || ('+' in t && !t.startsWith("+"))) return null
        val digits = t.filter { it.isDigit() }
        if (digits.length !in 7..15) return null
        if (t.startsWith("+")) return "+$digits"
        // No country code typed: assume India (+91) for the usual 10-digit mobile, and also accept 0 / 91 prefixes.
        return when {
            digits.length == 10 -> "+91$digits"
            digits.length == 11 && digits.startsWith("0") -> "+91" + digits.drop(1)
            digits.length == 12 && digits.startsWith("91") -> "+$digits"
            else -> digits
        }
    }
}
