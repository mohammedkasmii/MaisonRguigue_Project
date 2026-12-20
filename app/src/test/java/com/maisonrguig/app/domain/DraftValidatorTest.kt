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

    private fun withLines(vararg lines: OrderLineDraft): OrderDraft = validDraft.copy(lines = lines.toList())

    private fun errorsFor(draft: OrderDraft): List<String> = (DraftValidator.validateOrder(draft) as Validation.Invalid).errors

    @Test
    fun acceptsThePriceAtTheStorageLimit() {
        val result = DraftValidator.validateOrder(withLines(OrderLineDraft("Pièce montée", "1", unitPrice = "92233720368547758,07")))
        assertEquals(Long.MAX_VALUE, (result as Validation.Valid).value.totalCentimes)
    }

    @Test
    fun oversizedPriceIsAFrenchErrorNotACrash() {
        val errors = errorsFor(withLines(OrderLineDraft("Pièce montée", "1", unitPrice = "92233720368547758,08")))
        assertEquals(listOf("Ligne 1 : prix unitaire trop élevé."), errors)
    }

    @Test
    fun oversizedQuantityIsAFrenchErrorNotACrash() {
        val errors = errorsFor(withLines(OrderLineDraft("Croissant", "9223372036854775,808", unitPrice = "2,50")))
        assertEquals(listOf("Ligne 1 : quantité trop élevée."), errors)
    }

    @Test
    fun tooManyDecimalsGetsItsOwnMessage() {
        val errors = errorsFor(withLines(OrderLineDraft("Sablés", "1,2345", unit = "kg", unitPrice = "120,505")))
        assertEquals(listOf("Ligne 1 : quantité : 3 décimales au plus.", "Ligne 1 : prix unitaire : 2 décimales au plus."), errors)
    }

    @Test
    fun lineTotalOverflowIsAFrenchError() {
        // Both values fit on their own; price x quantity does not.
        val errors = errorsFor(withLines(OrderLineDraft("Pièce montée", "2", unitPrice = "92233720368547758,07")))
        assertEquals(listOf("Ligne 1 : montant (prix × quantité) trop élevé."), errors)
    }

    @Test
    fun orderTotalOverflowIsAFrenchError() {
        // Each line is 5e18 centimes and fits in a Long; the sum (1e19) does not.
        val line = OrderLineDraft("Pièce montée", "1", unitPrice = "50000000000000000")
        assertEquals(listOf("Total de la commande trop élevé."), errorsFor(withLines(line, line)))
    }

    @Test
    fun oversizedPassageQuantityIsAFrenchError() {
        val result = DraftValidator.validatePassage(PassageDraft(articleName = "Croissant", quantity = "1" + "0".repeat(30)))
        assertEquals(listOf("Quantité trop élevée."), (result as Validation.Invalid).errors)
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
