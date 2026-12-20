package com.maisonrguig.app.domain

import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException
import java.time.format.ResolverStyle

/** Oujda wall-clock pickups are stored as local date + local time + this zone (PROJECT_PLAN.md §7). */
const val BAKERY_TIME_ZONE = "Africa/Casablanca"

/** Raw form input, exactly as typed. */
data class OrderLineDraft(
    val articleName: String = "",
    val quantity: String = "",
    val unit: String = "pièce",
    val unitPrice: String = "",
    val instructions: String = "",
    val teamCode: String = "",
)

data class OrderDraft(
    val customerName: String = "",
    val customerPhone: String = "",
    val pickupDate: String = "",
    val pickupTime: String = "",
    val description: String = "",
    val lines: List<OrderLineDraft> = listOf(OrderLineDraft()),
)

data class PassageDraft(
    val articleName: String = "",
    val quantity: String = "",
    val unit: String = "pièce",
    val teamCode: String = "",
    val note: String = "",
)

data class ValidOrderLine(
    val articleName: String,
    val quantityMilli: Long,
    val unit: String,
    val unitPriceCentimes: Long,
    val lineTotalCentimes: Long,
    val instructions: String?,
    val teamCode: String?,
)

data class ValidOrder(
    val customerName: String,
    val customerPhone: String,
    val pickupDate: LocalDate,
    val pickupTime: LocalTime,
    val description: String?,
    val lines: List<ValidOrderLine>,
) {
    val totalCentimes: Long = lines.fold(0L) { sum, line -> Math.addExact(sum, line.lineTotalCentimes) }
}

data class ValidPassageRequest(
    val articleName: String,
    val quantityMilli: Long,
    val unit: String,
    val teamCode: String?,
    val note: String?,
)

sealed interface Validation<out T> {
    data class Valid<T>(val value: T) : Validation<T>
    data class Invalid(val errors: List<String>) : Validation<Nothing>
}

/** Form validation with French messages for staff. */
object DraftValidator {
    val DATE_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("dd/MM/uuuu").withResolverStyle(ResolverStyle.STRICT)
    val TIME_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm").withResolverStyle(ResolverStyle.STRICT)

    private const val MIN_PHONE_DIGITS = 8

    fun validateOrder(draft: OrderDraft): Validation<ValidOrder> {
        val errors = mutableListOf<String>()
        val name = draft.customerName.trim()
        if (name.isEmpty()) errors += "Nom du client obligatoire."
        val phone = draft.customerPhone.trim()
        if (phone.count { it.isDigit() } < MIN_PHONE_DIGITS) errors += "Téléphone : au moins $MIN_PHONE_DIGITS chiffres."
        val date = parseOrNull { LocalDate.parse(draft.pickupDate.trim(), DATE_FORMAT) }
        if (date == null) errors += "Date de retrait au format JJ/MM/AAAA."
        val time = parseOrNull { LocalTime.parse(draft.pickupTime.trim(), TIME_FORMAT) }
        if (time == null) errors += "Heure de retrait au format HH:MM."

        val filledLines = draft.lines.filterNot { it.isBlank() }
        if (filledLines.isEmpty()) errors += "Ajoutez au moins un article."
        val lines = filledLines.mapIndexedNotNull { index, line -> validateLine(index + 1, line, errors) }

        return if (errors.isEmpty() && date != null && time != null) {
            Validation.Valid(
                ValidOrder(
                    customerName = name,
                    customerPhone = phone,
                    pickupDate = date,
                    pickupTime = time,
                    description = draft.description.trim().ifEmpty { null },
                    lines = lines,
                ),
            )
        } else {
            Validation.Invalid(errors)
        }
    }

    fun validatePassage(draft: PassageDraft): Validation<ValidPassageRequest> {
        val errors = mutableListOf<String>()
        val article = draft.articleName.trim()
        if (article.isEmpty()) errors += "Article obligatoire."
        val quantity = Amounts.parseScaled(draft.quantity, Amounts.QUANTITY_SCALE)?.takeIf { it > 0 }
        if (quantity == null) errors += "Quantité positive obligatoire (3 décimales au plus)."
        val unit = draft.unit.trim()
        if (unit.isEmpty()) errors += "Unité obligatoire."
        return if (errors.isEmpty() && quantity != null) {
            Validation.Valid(
                ValidPassageRequest(
                    articleName = article,
                    quantityMilli = quantity,
                    unit = unit,
                    teamCode = draft.teamCode.trim().ifEmpty { null },
                    note = draft.note.trim().ifEmpty { null },
                ),
            )
        } else {
            Validation.Invalid(errors)
        }
    }

    private fun validateLine(number: Int, line: OrderLineDraft, errors: MutableList<String>): ValidOrderLine? {
        val before = errors.size
        val article = line.articleName.trim()
        if (article.isEmpty()) errors += "Ligne $number : article obligatoire."
        val quantity = Amounts.parseScaled(line.quantity, Amounts.QUANTITY_SCALE)?.takeIf { it > 0 }
        if (quantity == null) errors += "Ligne $number : quantité positive obligatoire (3 décimales au plus)."
        val unit = line.unit.trim()
        if (unit.isEmpty()) errors += "Ligne $number : unité obligatoire."
        val price = Amounts.parseScaled(line.unitPrice, Amounts.CENTIMES_SCALE)
        if (price == null) errors += "Ligne $number : prix unitaire obligatoire (2 décimales au plus)."
        if (errors.size != before || quantity == null || price == null) return null
        return ValidOrderLine(
            articleName = article,
            quantityMilli = quantity,
            unit = unit,
            unitPriceCentimes = price,
            lineTotalCentimes = Amounts.lineTotalCentimes(price, quantity),
            instructions = line.instructions.trim().ifEmpty { null },
            teamCode = line.teamCode.trim().ifEmpty { null },
        )
    }

    private fun OrderLineDraft.isBlank(): Boolean =
        articleName.isBlank() && quantity.isBlank() && unitPrice.isBlank() && instructions.isBlank()

    private inline fun <T> parseOrNull(block: () -> T): T? =
        try {
            block()
        } catch (invalid: DateTimeParseException) {
            null
        }
}
