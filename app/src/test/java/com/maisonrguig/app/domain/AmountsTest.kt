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
        assertEquals(18075L, Amounts.lineTotalCentimes(unitPriceCentimes = 12050, quantityMilli = 1500))
        // 0.5 x 3.33 MAD = 1.665 MAD -> 1.67 MAD
        assertEquals(167L, Amounts.lineTotalCentimes(unitPriceCentimes = 333, quantityMilli = 500))
        // 30 pieces at 2.50 MAD
        assertEquals(7500L, Amounts.lineTotalCentimes(unitPriceCentimes = 250, quantityMilli = 30_000))
    }

    @Test
    fun formatsForFrenchDisplay() {
        assertEquals("120,50 MAD", Amounts.formatMad(12050))
        assertEquals("0,05 MAD", Amounts.formatMad(5))
        assertEquals("1,5", Amounts.formatQuantity(1500))
        assertEquals("30", Amounts.formatQuantity(30_000))
    }
}
