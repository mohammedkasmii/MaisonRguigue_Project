package com.maisonrguig.app.domain

import java.math.BigDecimal
import java.math.RoundingMode

/** Outcome of parsing a decimal typed by staff. */
sealed interface ScaledInput {
    data class Value(val scaled: Long) : ScaledInput

    /** Empty, negative, or not a number. */
    data object Malformed : ScaledInput

    /** More decimals than the field allows. */
    data object TooPrecise : ScaledInput

    /** Does not fit in the stored integer (Long) once scaled. */
    data object TooLarge : ScaledInput
}

/** Money is stored in centimes (2 decimals); quantities in thousandths (3 decimals, e.g. 1.5 kg = 1500). */
object Amounts {
    const val CENTIMES_SCALE = 2
    const val QUANTITY_SCALE = 3

    private val DECIMAL_PATTERN = Regex("""\d+(\.\d+)?""")

    /**
     * Parses a non-negative decimal typed by staff ("120,50", "120.50", "1 250") into an integer
     * scaled by 10^[scale], or says why it cannot.
     */
    fun parse(input: String, scale: Int): ScaledInput {
        val normalized = input.trim().replace(" ", "").replace('\u00A0'.toString(), "").replace(',', '.')
        if (!DECIMAL_PATTERN.matches(normalized)) return ScaledInput.Malformed
        val value = BigDecimal(normalized)
        if (value.stripTrailingZeros().scale() > scale) return ScaledInput.TooPrecise
        return try {
            ScaledInput.Value(value.movePointRight(scale).longValueExact())
        } catch (overflow: ArithmeticException) {
            ScaledInput.TooLarge
        }
    }

    /** Convenience form of [parse]: the scaled value, or null for any invalid input. */
    fun parseScaled(input: String, scale: Int): Long? = (parse(input, scale) as? ScaledInput.Value)?.scaled

    /**
     * Line total in centimes: unit price × quantity, rounded half-up to the centime.
     * PROVISIONAL rule: PROJECT_PLAN.md §5 still requires the bakery's rounding rules.
     * Returns null when the result does not fit in a Long.
     */
    fun lineTotalCentimesOrNull(unitPriceCentimes: Long, quantityMilli: Long): Long? {
        require(unitPriceCentimes >= 0) { "Unit price must not be negative" }
        require(quantityMilli > 0) { "Quantity must be positive" }
        return try {
            BigDecimal.valueOf(unitPriceCentimes)
                .multiply(BigDecimal.valueOf(quantityMilli, QUANTITY_SCALE))
                .setScale(0, RoundingMode.HALF_UP)
                .longValueExact()
        } catch (overflow: ArithmeticException) {
            null
        }
    }

    /** Sum of amounts in centimes, or null when it does not fit in a Long. */
    fun sumOrNull(amounts: List<Long>): Long? =
        try {
            amounts.fold(0L) { sum, amount -> Math.addExact(sum, amount) }
        } catch (overflow: ArithmeticException) {
            null
        }

    /** French display: 12050 -> "120,50 MAD". */
    fun formatMad(centimes: Long): String = formatPrice(centimes) + " MAD"

    /** A price as staff type it: 12050 -> "120,50". */
    fun formatPrice(centimes: Long): String = BigDecimal.valueOf(centimes, CENTIMES_SCALE).toPlainString().replace('.', ',')

    /** French display of a quantity: 1500 -> "1,5"; 30000 -> "30". */
    fun formatQuantity(quantityMilli: Long): String {
        val plain = BigDecimal.valueOf(quantityMilli, QUANTITY_SCALE).stripTrailingZeros().toPlainString()
        return plain.replace('.', ',')
    }
}
