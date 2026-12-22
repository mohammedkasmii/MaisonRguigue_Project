package com.maisonrguig.app.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SearchTest {
    @Test
    fun moroccanNumbersNormaliseToTheLocalForm() {
        assertEquals("0600000000", PhoneNumbers.normalize("+212 6 00-00-00-00"))
        assertEquals("0600000000", PhoneNumbers.normalize("00212600000000"))
        assertEquals("0600000000", PhoneNumbers.normalize("06.00.00.00.00"))
        assertEquals("0600000000", PhoneNumbers.normalize("0600000000"))
        assertEquals("0661", PhoneNumbers.normalize("+212 661"))
        assertEquals("212661", PhoneNumbers.normalize("212661"))
    }

    @Test
    fun searchByReferenceNameOrPhone() {
        fun match(query: String) = OrderSearch.matches(query, "A-0042", "Hélène Fictive", "06 61 23 45 67")
        assertTrue(match(""))
        assertTrue(match("a-0042"))
        assertTrue(match("0042"))
        assertTrue(match("helene"))
        assertTrue(match("FICTIVE"))
        assertTrue(match("0661 23"))
        assertTrue(match("+212 661"))
        assertFalse(match("Karim"))
        assertFalse("Two digits are too few for a phone search", match("67"))
        assertFalse(match("0700"))
    }
}
