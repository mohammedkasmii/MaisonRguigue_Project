package com.maisonrguig.app.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalTime

class DraftValidatorTest {
    private val validDraft =
        OrderDraft(
            customerName = " Client Fictif ",
            customerPhone = "06 00 00 00 00",
            pickupDate = "21/12/2026",
            pickupTime = "17:30",
            description = "",
            lines =
                listOf(
                    OrderLineDraft(articleName = "Gâteau", quantity = "1", unitPrice = "250,00", instructions = "Joyeux anniversaire"),
                    OrderLineDraft(articleName = "Sablés", quantity = "1,5", unit = "kg", unitPrice = "120,50"),
                    OrderLineDraft(), // untouched empty line is ignored
                ),
        )

    @Test
    fun validOrderIsTrimmedAndTotalled() {
        val result = DraftValidator.validateOrder(validDraft)
        assertTrue(result is Validation.Valid)
        val order = (result as Validation.Valid).value
        assertEquals("Client Fictif", order.customerName)
        assertEquals(LocalDate.of(2026, 12, 21), order.pickupDate)
        assertEquals(LocalTime.of(17, 30), order.pickupTime)
        assertEquals(null, order.description)
        assertEquals(2, order.lines.size)
        assertEquals(25000L + 18075L, order.totalCentimes)
    }

    @Test
    fun reportsEveryMissingField() {
        val result = DraftValidator.validateOrder(OrderDraft())
        assertTrue(result is Validation.Invalid)
        val errors = (result as Validation.Invalid).errors
        assertEquals(5, errors.size) // name, phone, date, time, no article
    }

    @Test
    fun rejectsImpossibleDatesAndBadLines() {
        val result =
            DraftValidator.validateOrder(
                validDraft.copy(
                    pickupDate = "31/02/2026",
                    lines = listOf(OrderLineDraft(articleName = "Gâteau", quantity = "0", unitPrice = "x")),
                ),
            )
        val errors = (result as Validation.Invalid).errors
        assertTrue(errors.any { it.startsWith("Date de retrait") })
        assertTrue(errors.any { it.startsWith("Ligne 1 : quantité") })
        assertTrue(errors.any { it.startsWith("Ligne 1 : prix") })
    }

    @Test
    fun passageNeedsOnlyArticleAndQuantity() {
        val result = DraftValidator.validatePassage(PassageDraft(articleName = "Croissant", quantity = "60"))
        val request = (result as Validation.Valid).value
        assertEquals(60_000L, request.quantityMilli)
        assertEquals(null, request.teamCode)

        val invalid = DraftValidator.validatePassage(PassageDraft(articleName = "", quantity = ""))
        assertEquals(2, (invalid as Validation.Invalid).errors.size)
    }
}
