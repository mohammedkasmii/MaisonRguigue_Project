package com.maisonrguig.app.domain

/** Which per-tablet sequence a permanent local reference is drawn from. */
enum class ReferenceKind(val storageKey: String) {
    ORDER("order"),
    PASSAGE("passage"),
}

/**
 * Tablet codes identify the tablet in every reference (PROJECT_PLAN.md §3.1).
 * Format: a letter followed by up to two letters or digits, e.g. "A", "B2", "CPT".
 * Codes must be registered centrally and never reused; that registry is not built yet.
 */
object TabletCodes {
    private val PATTERN = Regex("^[A-Z][A-Z0-9]{0,2}$")

    fun normalize(raw: String): String? = raw.trim().uppercase().takeIf { PATTERN.matches(it) }
}

/**
 * Permanent, human-readable references assigned when a record is saved locally, offline included.
 * Orders: "A-0147". Passage requests: "A-P0012". Numbers grow past 9999 without changing format rules.
 */
object LocalReferences {
    fun format(tabletCode: String, kind: ReferenceKind, sequence: Long): String {
        require(sequence > 0) { "Sequence must start at 1" }
        val number = sequence.toString().padStart(4, '0')
        return when (kind) {
            ReferenceKind.ORDER -> "$tabletCode-$number"
            ReferenceKind.PASSAGE -> "$tabletCode-P$number"
        }
    }

    /** The sequence number of [reference] if it was issued by [tabletCode] for [kind]; otherwise null. */
    fun sequenceOf(reference: String, tabletCode: String, kind: ReferenceKind): Long? {
        val prefix =
            when (kind) {
                ReferenceKind.ORDER -> "$tabletCode-"
                ReferenceKind.PASSAGE -> "$tabletCode-P"
            }
        if (!reference.startsWith(prefix)) return null
        return reference.removePrefix(prefix).takeIf { digits -> digits.isNotEmpty() && digits.all(Char::isDigit) }?.toLongOrNull()
    }
}
