package com.maisonrguig.app.domain

import java.math.BigDecimal
import java.math.RoundingMode

/** Money is stored in centimes (2 decimals); quantities in thousandths (3 decimals, e.g. 1.5 kg = 1500). */
object Amounts {
    const val CENTIMES_SCALE = 2
    const val QUANTITY_SCALE = 3

    private val DECIMAL_PATTERN = Regex("""\d+(\.\d+)?""")

    /**
     * Parses a non-negative decimal typed by staff ("120,50", "120.50", "1 250") into an integer
     * scaled by 10^[scale]. Returns null for empty, negative, malformed, or over-precise input.
     */
    fun parseScaled(input: String, scale: Int): Long? {
        val normalized = input.trim().replace(" ", "").replace('\u00A0'.toString(), "").replace(',', '.')
        if (!DECIMAL_PATTERN.matches(normalized)) return null
        val value = BigDecimal(normalized)
        if (value.stripTrailingZeros().scale() > scale) return null
        return try {
            value.movePointRight(scale).longValueExact()
        } catch (overflow: ArithmeticException) {
            null
        }
    }

    /**
     * Line total in centimes: unit price × quantity, rounded half-up to the centime.
     * PROVISIONAL rule: PROJECT_PLAN.md §5 still requires the bakery's rounding rules.
     */
    fun lineTotalCentimes(unitPriceCentimes: Long, quantityMilli: Long): Long {
        require(unitPriceCentimes >= 0) { "Unit price must not be negative" }
        require(quantityMilli > 0) { "Quantity must be positive" }
        return BigDecimal.valueOf(unitPriceCentimes)
            .multiply(BigDecimal.valueOf(quantityMilli, QUANTITY_SCALE))
            .setScale(0, RoundingMode.HALF_UP)
            .longValueExact()
    }

    /** French display: 12050 -> "120,50 MAD". */
    fun formatMad(centimes: Long): String =
        BigDecimal.valueOf(centimes, CENTIMES_SCALE).toPlainString().replace('.', ',') + " MAD"

    /** French display of a quantity: 1500 -> "1,5"; 30000 -> "30". */
    fun formatQuantity(quantityMilli: Long): String {
        val plain = BigDecimal.valueOf(quantityMilli, QUANTITY_SCALE).stripTrailingZeros().toPlainString()
        return plain.replace('.', ',')
    }
}
