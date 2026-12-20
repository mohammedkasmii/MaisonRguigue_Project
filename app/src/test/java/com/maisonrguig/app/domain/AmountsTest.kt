package com.maisonrguig.app.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AmountsTest {
    @Test
    fun parsesFrenchAndDotDecimalsIntoCentimes() {
        assertEquals(12050L, Amounts.parseScaled("120,50", Amounts.CENTIMES_SCALE))
        assertEquals(12050L, Amounts.parseScaled("120.5", Amounts.CENTIMES_SCALE))
        assertEquals(125000L, Amounts.parseScaled("1 250", Amounts.CENTIMES_SCALE))
        assertEquals(150L, Amounts.parseScaled("1.500", Amounts.CENTIMES_SCALE))
    }

    @Test
    fun rejectsInvalidOrOverPreciseInput() {
        assertNull(Amounts.parseScaled("", Amounts.CENTIMES_SCALE))
        assertNull(Amounts.parseScaled("abc", Amounts.CENTIMES_SCALE))
        assertNull(Amounts.parseScaled("-5", Amounts.CENTIMES_SCALE))
        assertNull(Amounts.parseScaled("0,005", Amounts.CENTIMES_SCALE))
        assertNull(Amounts.parseScaled("1,2345", Amounts.QUANTITY_SCALE))
        assertNull(Amounts.parseScaled("99999999999999999999", Amounts.CENTIMES_SCALE))
    }

    @Test
    fun lineTotalUsesDecimalQuantityAndRoundsHalfUpToTheCentime() {
        // 1.5 kg at 120.50 MAD/kg = 180.75 MAD
        assertEquals(18075L, Amounts.lineTotalCentimesOrNull(unitPriceCentimes = 12050, quantityMilli = 1500))
        // 0.5 x 3.33 MAD = 1.665 MAD -> 1.67 MAD
        assertEquals(167L, Amounts.lineTotalCentimesOrNull(unitPriceCentimes = 333, quantityMilli = 500))
        // 30 pieces at 2.50 MAD
        assertEquals(7500L, Amounts.lineTotalCentimesOrNull(unitPriceCentimes = 250, quantityMilli = 30_000))
    }

    @Test
    fun parseAcceptsLongMaxAndReportsAnythingLargerAsTooLarge() {
        // Long.MAX_VALUE = 9223372036854775807
        assertEquals(ScaledInput.Value(Long.MAX_VALUE), Amounts.parse("92233720368547758,07", Amounts.CENTIMES_SCALE))
        assertEquals(ScaledInput.TooLarge, Amounts.parse("92233720368547758,08", Amounts.CENTIMES_SCALE))
        assertEquals(ScaledInput.Value(Long.MAX_VALUE), Amounts.parse("9223372036854775,807", Amounts.QUANTITY_SCALE))
        assertEquals(ScaledInput.TooLarge, Amounts.parse("9223372036854775,808", Amounts.QUANTITY_SCALE))
        assertEquals(ScaledInput.TooLarge, Amounts.parse("1" + "0".repeat(40), Amounts.CENTIMES_SCALE))
        assertEquals(ScaledInput.TooPrecise, Amounts.parse("0,005", Amounts.CENTIMES_SCALE))
        assertEquals(ScaledInput.Malformed, Amounts.parse("-1", Amounts.CENTIMES_SCALE))
    }

    @Test
    fun lineTotalReturnsNullInsteadOfOverflowing() {
        assertEquals(Long.MAX_VALUE, Amounts.lineTotalCentimesOrNull(Long.MAX_VALUE, quantityMilli = 1_000))
        assertNull(Amounts.lineTotalCentimesOrNull(Long.MAX_VALUE, quantityMilli = 1_001))
        assertNull(Amounts.lineTotalCentimesOrNull(Long.MAX_VALUE, quantityMilli = Long.MAX_VALUE))
    }

    @Test
    fun sumReturnsNullInsteadOfOverflowing() {
        assertEquals(0L, Amounts.sumOrNull(emptyList()))
        assertEquals(Long.MAX_VALUE, Amounts.sumOrNull(listOf(Long.MAX_VALUE, 0L)))
        assertNull(Amounts.sumOrNull(listOf(Long.MAX_VALUE, 1L)))
    }

    @Test
    fun formatsForFrenchDisplay() {
        assertEquals("120,50 MAD", Amounts.formatMad(12050))
        assertEquals("0,05 MAD", Amounts.formatMad(5))
        assertEquals("1,5", Amounts.formatQuantity(1500))
        assertEquals("30", Amounts.formatQuantity(30_000))
    }
}
