package com.maisonrguig.app.domain

import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException
import java.time.format.ResolverStyle

/** Oujda wall-clock pickups are stored as local date + local time + this zone (PROJECT_PLAN.md §7). */
const val BAKERY_TIME_ZONE = "Africa/Casablanca"

/**
 * Raw form input, exactly as typed. [catalogueItemId] is set when the article was chosen from the
 * catalogue (empty for a manual article); the name, price and team can still be changed.
 */
data class OrderLineDraft(
    val articleName: String = "",
    val quantity: String = "",
    val unit: String = "pièce",
    val unitPrice: String = "",
    val instructions: String = "",
    val teamCode: String = "",
    val catalogueItemId: String = "",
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
    /** Catalogue article the line came from; null for a manual article. */
    val catalogueItemId: String? = null,
)

data class ValidOrder(
    val customerName: String,
    val customerPhone: String,
    val pickupDate: LocalDate,
    val pickupTime: LocalTime,
    val description: String?,
    val lines: List<ValidOrderLine>,
) {
    /** The validator checks this sum first, so constructing an order whose total overflows is a programming error. */
    val totalCentimes: Long =
        checkNotNull(Amounts.sumOrNull(lines.map { it.lineTotalCentimes })) { "Order total does not fit in a Long" }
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
        if (errors.isEmpty() && Amounts.sumOrNull(lines.map { it.lineTotalCentimes }) == null) {
            errors += "Total de la commande trop élevé."
        }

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
        val quantity = parseQuantity(draft.quantity, prefix = "", errors = errors)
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
        val prefix = "Ligne $number : "
        val quantity = parseQuantity(line.quantity, prefix, errors)
        val unit = line.unit.trim()
        if (unit.isEmpty()) errors += "${prefix}unité obligatoire."
        val price = parsePrice(line.unitPrice, prefix, errors)
        if (errors.size != before || quantity == null || price == null) return null
        val lineTotal = Amounts.lineTotalCentimesOrNull(price, quantity)
        if (lineTotal == null) {
            errors += "${prefix}montant (prix × quantité) trop élevé."
            return null
        }
        return ValidOrderLine(
            articleName = article,
            quantityMilli = quantity,
            unit = unit,
            unitPriceCentimes = price,
            lineTotalCentimes = lineTotal,
            instructions = line.instructions.trim().ifEmpty { null },
            teamCode = line.teamCode.trim().uppercase().ifEmpty { null },
            catalogueItemId = line.catalogueItemId.trim().ifEmpty { null },
        )
    }

    /** [prefix] is "" for the passage form or "Ligne n : " for an order line; messages start in lower case after it. */
    private fun parseQuantity(input: String, prefix: String, errors: MutableList<String>): Long? {
        val problem =
            when (val parsed = Amounts.parse(input, Amounts.QUANTITY_SCALE)) {
                is ScaledInput.Value -> if (parsed.scaled > 0) return parsed.scaled else "quantité positive obligatoire."
                ScaledInput.Malformed -> "quantité positive obligatoire."
                ScaledInput.TooPrecise -> "quantité : 3 décimales au plus."
                ScaledInput.TooLarge -> "quantité trop élevée."
            }
        errors += sentence(prefix, problem)
        return null
    }

    private fun parsePrice(input: String, prefix: String, errors: MutableList<String>): Long? {
        val problem =
            when (val parsed = Amounts.parse(input, Amounts.CENTIMES_SCALE)) {
                is ScaledInput.Value -> return parsed.scaled
                ScaledInput.Malformed -> "prix unitaire obligatoire."
                ScaledInput.TooPrecise -> "prix unitaire : 2 décimales au plus."
                ScaledInput.TooLarge -> "prix unitaire trop élevé."
            }
        errors += sentence(prefix, problem)
        return null
    }

    /** "Ligne 1 : quantité trop élevée." or, without a prefix, "Quantité trop élevée." */
    private fun sentence(prefix: String, message: String): String =
        if (prefix.isEmpty()) message.replaceFirstChar { it.uppercaseChar() } else prefix + message

    private fun OrderLineDraft.isBlank(): Boolean =
        articleName.isBlank() && quantity.isBlank() && unitPrice.isBlank() && instructions.isBlank()

    private inline fun <T> parseOrNull(block: () -> T): T? =
        try {
            block()
        } catch (invalid: DateTimeParseException) {
            null
        }
}
