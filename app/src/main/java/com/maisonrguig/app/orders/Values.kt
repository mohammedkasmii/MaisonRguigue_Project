package com.maisonrguig.app.orders

import java.text.Normalizer
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** A failure whose [message] is written in French for the staff. It never contains customer data. */
class UserMessageException(override val message: String, cause: Throwable? = null) : Exception(message, cause)

/** Arabic-Indic and other digits typed on some keyboards become 0-9. */
private fun asciiDigits(text: String): String =
    buildString(text.length) {
        text.forEach { char -> if (char.isDigit()) append(Character.digit(char, 10)) else append(char) }
    }

private val PRICE = Regex("""[0-9]{1,9}(\.[0-9]{1,2})?""")
private val PHONE = Regex("""\+?[0-9\s().-]+""")

/** « 350,25 », « 350.25 » or « 1 350 » in centimes; null when it is not a positive amount with at most two decimals. */
fun parsePrice(text: String): Long? {
    val clean = asciiDigits(text).filterNot { it.isWhitespace() || it == '\u00A0' || it == '\u202F' }.replace(',', '.')
    if (!PRICE.matches(clean)) return null
    val whole = clean.substringBefore('.')
    val decimals = clean.substringAfter('.', "").padEnd(2, '0')
    return whole.toLong() * 100 + decimals.toLong()
}

fun priceInput(centimes: Long): String = "${centimes / 100},${(centimes % 100).toString().padStart(2, '0')}"

fun formatPrice(centimes: Long): String = "${priceInput(centimes)} DH"

/** Comparable form of a phone number: +212 6…, 00212 6… and 06… are the same number. */
fun normalizePhone(text: String): String {
    val digits = asciiDigits(text).filter { it in '0'..'9' }
    return when {
        digits.startsWith("00212") -> "0" + digits.drop(5)
        digits.startsWith("212") && digits.length == 12 -> "0" + digits.drop(3)
        else -> digits
    }
}

fun isValidPhone(text: String): Boolean =
    PHONE.matches(asciiDigits(text).trim()) && normalizePhone(text).length in 8..15

private val ACCENTS = Regex("""\p{Mn}+""")
private val SPACES = Regex("""\s+""")

/** Lower case without accents, so « el alami » finds « Él Alami ». */
fun searchKey(text: String): String =
    Normalizer.normalize(text, Normalizer.Form.NFD).replace(ACCENTS, "").lowercase(Locale.ROOT).replace(SPACES, " ").trim()

/** First name and last name can be typed in either order. */
fun personSearchKey(lastName: String, firstName: String): String =
    searchKey("$lastName $firstName $lastName")

/** What the staff typed in a search field, split into the comparisons the database makes. */
data class SearchTerm(val text: String, val phone: String, val number: Long) {
    val isEmpty: Boolean get() = text.isEmpty()

    companion object {
        const val NO_NUMBER = -1L

        fun of(input: String): SearchTerm {
            val key = searchKey(asciiDigits(input))
            val escaped = key.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_")
            return SearchTerm(
                text = escaped,
                phone = if (PHONE.matches(key)) normalizePhone(key) else "",
                number = key.removePrefix("#").removePrefix("n°").trim().toLongOrNull() ?: NO_NUMBER,
            )
        }
    }
}

private val DAY = DateTimeFormatter.ofPattern("dd/MM/yyyy")
private val DAY_TIME = DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm")
private val LONG_DAY = DateTimeFormatter.ofPattern("EEEE d MMMM yyyy", Locale.FRENCH)

fun formatDay(date: LocalDate): String = date.format(DAY)

fun formatLongDay(date: LocalDate): String =
    date.format(LONG_DAY).replaceFirstChar { it.titlecase(Locale.FRENCH) }

fun formatMoment(epochMs: Long, zone: ZoneId): String = Instant.ofEpochMilli(epochMs).atZone(zone).format(DAY_TIME)
