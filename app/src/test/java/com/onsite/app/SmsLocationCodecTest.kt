package com.onsite.app

import com.onsite.app.sms.SmsLocationCodec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SmsLocationCodecTest {
    private val id = "5b1c2d3e-4f50-4a61-8b72-93c4d5e6f708"
    private val now = 1_764_500_000_000L

    @Test fun roundTrip() {
        val text = SmsLocationCodec.encode(id, 17.385123, 78.486712, now, 76, "ALERT Left site - Ravi")
        val p = SmsLocationCodec.parse(text, now)!!
        assertEquals(id, p.workerId)
        assertEquals(17.38512, p.lat, 1e-9)
        assertEquals(78.48671, p.lng, 1e-9)
        assertEquals(now, p.atMs)
        assertEquals(76, p.battery)
        assertEquals("ALERT Left site - Ravi", p.note)
    }

    @Test fun negativeCoordinatesAndNoNote() {
        val p = SmsLocationCodec.parse(SmsLocationCodec.encode(id, -33.86882, -151.20929, now, 5), now)!!
        assertEquals(-33.86882, p.lat, 1e-9)
        assertEquals(-151.20929, p.lng, 1e-9)
        assertEquals("", p.note)
    }

    @Test fun staysInOneSmsEvenWithLongOrNonAsciiNotes() {
        val long = SmsLocationCodec.encode(id, 17.38, 78.48, now, 100, "x".repeat(400))
        assertTrue(long.length <= 160)
        assertNotNull(SmsLocationCodec.parse(long, now))
        val telugu = SmsLocationCodec.encode(id, 17.38, 78.48, now, 100, "రవి కుమార్ left")
        assertTrue(telugu.all { it.code in 32..126 }) // one non-GSM character would cut the message to 70
        assertNotNull(SmsLocationCodec.parse(telugu, now))
    }

    @Test fun ignoresOtherTexts() {
        assertNull(SmsLocationCodec.parse("Hello, your OTP is 123456", now))
        assertNull(SmsLocationCodec.parse("OnSite ALERT 14:05: Ravi - Left site.", now))
        assertNull(SmsLocationCodec.parse("OnSite LOC1 short 17.38,78.48 1764500000 76", now)) // id too short
    }

    @Test fun rejectsImpossibleValues() {
        fun text(lat: String, lng: String, sec: Long, bat: Int) = "OnSite LOC1 $id $lat,$lng $sec $bat"
        assertNull(SmsLocationCodec.parse(text("91.0", "78.48", now / 1000, 50), now))
        assertNull(SmsLocationCodec.parse(text("17.38", "181.0", now / 1000, 50), now))
        assertNull(SmsLocationCodec.parse(text("17.38", "78.48", now / 1000, 101), now))
    }

    @Test fun rejectsFutureAndVeryOldTimes() {
        fun text(sec: Long) = "OnSite LOC1 $id 17.38,78.48 $sec 50"
        assertNotNull(SmsLocationCodec.parse(text(now / 1000 - 3600), now)) // an hour old: fine (SMS can be delayed)
        assertNull(SmsLocationCodec.parse(text(now / 1000 + 3600), now))
        assertNull(SmsLocationCodec.parse(text(now / 1000 - 8 * 24 * 3600), now))
    }
}
