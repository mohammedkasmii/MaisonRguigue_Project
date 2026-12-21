package com.maisonrguig.app.domain

import java.text.Normalizer

/** Moroccan telephone numbers as digits, so "+212 6 00-00-00-00", "00212600000000" and "0600000000" match. */
object PhoneNumbers {
    fun normalize(raw: String): String {
        val digits = raw.filter(Char::isDigit)
        return when {
            digits.startsWith("00212") && digits.length > 5 -> "0" + digits.drop(5)
            // "+212…" even while still being typed; a bare "212" only as a full 12-digit number.
            digits.startsWith("212") && (raw.trimStart().startsWith("+") || digits.length == 12) -> "0" + digits.drop(3)
            else -> digits
        }
    }
}

/** Order search by reference, customer name, or telephone number (PROJECT_PLAN.md §3.3). */
object OrderSearch {
    private const val MIN_PHONE_DIGITS = 3
    private val MARKS = Regex("\\p{M}+")

    fun matches(query: String, reference: String, customerName: String, customerPhone: String): Boolean {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return true
        if (reference.contains(trimmed, ignoreCase = true)) return true
        if (fold(customerName).contains(fold(trimmed))) return true
        val looksLikePhone = trimmed.all { it.isDigit() || it in " +-./" }
        val digits = PhoneNumbers.normalize(trimmed)
        return looksLikePhone && digits.length >= MIN_PHONE_DIGITS && PhoneNumbers.normalize(customerPhone).contains(digits)
    }

    /** Lower case without accents, so "helene" finds "Hélène". */
    fun fold(text: String): String = MARKS.replace(Normalizer.normalize(text.lowercase(), Normalizer.Form.NFD), "")
}
