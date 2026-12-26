package com.maisonrguig.app.orders

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ValuesTest {
    @Test
    fun pricesAreReadExactlyInCentimes() {
        assertEquals(35025L, parsePrice("350,25"))
        assertEquals(35025L, parsePrice(" 350.25 "))
        assertEquals(35050L, parsePrice("350,5"))
        assertEquals(135000L, parsePrice("1 350"))
        assertEquals(0L, parsePrice("0"))
        assertEquals(1200L, parsePrice("١٢"))
        listOf("", "-1", "12,345", "abc", "1,2,3", ",5", "12345678901").forEach { assertNull(it, parsePrice(it)) }
        assertEquals("275,50 DH", formatPrice(27550))
        assertEquals("0,05 DH", formatPrice(5))
    }

    @Test
    fun moroccanPhoneFormatsAreTheSameNumber() {
        listOf("+212 612-345-678", "00212612345678", "06 12 34 56 78", "212612345678").forEach {
            assertEquals("0612345678", normalizePhone(it))
            assertTrue(isValidPhone(it))
        }
        listOf("12", "abcdefgh", "0612345678901234", "").forEach { assertFalse(it, isValidPhone(it)) }
    }

    @Test
    fun searchIgnoresAccentsAndCase() {
        assertEquals("el alami ahmed", searchKey("  Él  ALAMI Ahmed "))
        val number = SearchTerm.of("#42")
        assertEquals(42L, number.number)
        assertEquals("", number.phone)
        assertEquals("0612345678", SearchTerm.of("+212 612 345 678").phone)
        assertEquals("50\\%", SearchTerm.of("50%").text)
    }

    @Test
    fun formErrorsNameEachField() {
        val errors = validateContact(ContactInput("", "", "12"), isCafe = false) + validateDraft(" ", "x")
        assertEquals(
            setOf(FormField.PHONE, FormField.LAST_NAME, FormField.FIRST_NAME, FormField.CONTENT, FormField.PRICE),
            errors.keys,
        )
        assertEquals(emptyMap<FormField, String>(), validateContact(ContactInput("Café Atlas", "", "0600000051"), isCafe = true))
        assertEquals(setOf(FormField.DATE), validateNewDate(DAY.minusDays(1), DAY).keys)
    }

    @Test
    fun periodsCannotBeReversedOrInTheFuture() {
        assertNull(periodError(DAY, DAY, DAY))
        assertEquals("La date de début doit précéder ou égaler la date de fin.", periodError(DAY, DAY.minusDays(1), DAY))
        assertTrue(periodError(DAY, DAY.plusDays(1), DAY)!!.contains("dépasser aujourd’hui"))
    }

    @Test
    fun cancelledOrdersNeverCountInTotals() {
        val orders = listOf(usual(), extra(), extra(id = 52, statut = OrderStatus.ANNULEE), order())
        assertEquals(listOf(CafeTotal(3, "Café Atlas", 32525)), cafeTotals(orders))
        assertEquals(StatusCounts(total = 4, pending = 3, collected = 0, cancelled = 1), countStatuses(orders))
    }
}
