package com.onsite.app

import com.onsite.app.sms.PhoneNumbers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PhoneNumbersTest {
    @Test fun cleansSeparators() {
        assertEquals("+919000000000", PhoneNumbers.normalize(" +91 90000-00000 "))
        assertEquals("+919000000000", PhoneNumbers.normalize("(900) 000.0000"))
        assertEquals("+919000000000", PhoneNumbers.normalize("09000000000"))
        assertEquals("+919000000000", PhoneNumbers.normalize("919000000000"))
        assertEquals("+14155550123", PhoneNumbers.normalize("+1 415 555 0123")) // other countries untouched
        assertEquals("1234567", PhoneNumbers.normalize("1234567")) // short local number kept as typed
    }

    @Test fun rejectsNonNumbers() {
        assertNull(PhoneNumbers.normalize(""))
        assertNull(PhoneNumbers.normalize("abc"))
        assertNull(PhoneNumbers.normalize("12345")) // too short
        assertNull(PhoneNumbers.normalize("1234567890123456")) // too long
        assertNull(PhoneNumbers.normalize("90000+00000")) // plus in the middle
        assertNull(PhoneNumbers.normalize("++919000000000"))
    }
}
