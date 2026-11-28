package com.onsite.app

import com.onsite.app.data.remote.AccessCodes
import com.onsite.app.data.remote.AccessCodes.Kind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AccessCodesTest {
    @Test fun generatedOwnerCodesClassifyAsOwner() = repeat(50) {
        val c = AccessCodes.generateOwner()
        assertTrue(c, Regex("^OWN-\\w{4}-\\w{4}-\\w{4}$").matches(c))
        assertEquals(Kind.OWNER, AccessCodes.classify(c))
    }

    @Test fun ownerCodeTypedLoosely() {
        assertEquals("OWN-7K2M-X9PQ-4HTR", AccessCodes.normalize(" own 7k2m x9pq 4htr "))
        assertEquals("OWN-7K2M-X9PQ-4HTR", AccessCodes.normalize("own7k2mx9pq4htr"))
        assertEquals(Kind.OWNER, AccessCodes.classify("own-7k2m-x9pq-4htr"))
    }

    @Test fun workerCodes() {
        assertEquals(Kind.WORKER, AccessCodes.classify("EMP101-7KQ2MX"))
        assertEquals(Kind.WORKER, AccessCodes.classify("emp1017kq2mx"))
        assertEquals(Kind.WORKER, AccessCodes.classify("onsite://pair?code=EMP101-7KQ2MX"))
    }

    @Test fun invalidCodes() {
        listOf("", "hello", "OWN-1234-5678", "OWN-OOOO-IIII-LLLL", "EMP-ABC").forEach {
            assertEquals(it, Kind.INVALID, AccessCodes.classify(it))
        }
    }

    @Test fun credentialsDeterministicAndDistinct() {
        val a = AccessCodes.ownerCredentials("OWN-7K2M-X9PQ-4HTR")
        assertEquals(a, AccessCodes.ownerCredentials("own7k2mx9pq4htr"))
        assertNotEquals(a.first, AccessCodes.ownerCredentials("OWN-7K2M-X9PQ-4HTS").first)
        assertTrue(a.first.endsWith("@" + AccessCodes.OWNER_EMAIL_DOMAIN))
        assertTrue(a.second.length >= 6)
    }
}
