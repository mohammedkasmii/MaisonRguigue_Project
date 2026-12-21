package com.maisonrguig.app.ui

import com.maisonrguig.app.domain.Amounts
import com.maisonrguig.app.domain.BAKERY_TIME_ZONE
import com.maisonrguig.app.domain.StaffRole
import com.maisonrguig.app.sync.HistoryEventDto
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.math.abs

/** French text for the order history (PROJECT_PLAN.md §3.4). */
object HistoryText {
    /**
     * Shown above every history: the tablet is authenticated, the person is not. Staff choose their
     * name and enter a PIN on the shared tablet; the server cannot verify who was holding it.
     */
    const val ATTRIBUTION_NOTE =
        "Les personnes sont celles indiquées par la tablette authentifiée (session ouverte avec un code PIN) : " +
            "le serveur ne vérifie pas lui-même l'identité de la personne."

    private val ZONE: ZoneId = ZoneId.of(BAKERY_TIME_ZONE)
    private val DATE_TIME: DateTimeFormatter = DateTimeFormatter.ofPattern("dd/MM/yyyy 'à' HH:mm")
    private val TIME: DateTimeFormatter = DateTimeFormatter.ofPattern("dd/MM HH:mm")

    /** A server receipt this much later than the action means it was recorded offline and sent later. */
    private const val LATE_RECEIPT_MS = 2 * 60_000L

    fun title(event: HistoryEventDto): String {
        val line = int(event, "lineNumber")
        val article = text(event, "articleName")
        val articleLabel = listOfNotNull(line?.let { "article $it" }, article?.let { "« $it »" }).joinToString(" ")
        return when (event.eventType) {
            "order_created" -> {
                val parts =
                    listOfNotNull(
                        int(event, "lineCount")?.let { "$it article(s)" },
                        long(event, "totalCentimes")?.let { "total ${Amounts.formatMad(it)}" },
                    )
                if (parts.isEmpty()) "Commande enregistrée" else "Commande enregistrée (${parts.joinToString(", ")})"
            }
            "order_item_assigned" -> "Équipe ${text(event, "newTeamCode") ?: "?"} assignée : $articleLabel".trimEnd(' ', ':')
            "work_completed" -> "Travail terminé : $articleLabel (équipe ${text(event, "teamCode") ?: "?"})"
            "order_collected" ->
                text(event, "overrideReason")?.let { "Récupérée avant la fin de la production. Raison : « $it »" }
                    ?: "Récupérée par le client"
            else -> event.eventType
        }
    }

    /** "Par Nadia Exemple (Manager) · tablette A · 21/12/2026 à 14:03", plus the receipt time if sent later. */
    fun attribution(event: HistoryEventDto): String {
        val roles = event.actorRoles.mapNotNull { StaffRole.fromWire(it)?.label }.joinToString(", ")
        val who = if (roles.isEmpty()) event.actorName else "${event.actorName} ($roles)"
        val at = format(event.localActionAtEpochMs, DATE_TIME)
        val late = abs(event.serverReceivedAtEpochMs - event.localActionAtEpochMs) > LATE_RECEIPT_MS
        val receipt = if (late) " · reçu par le serveur le ${format(event.serverReceivedAtEpochMs, TIME)}" else ""
        return "Par $who · tablette ${event.tabletCode} · $at$receipt"
    }

    private fun format(epochMs: Long, formatter: DateTimeFormatter): String =
        Instant.ofEpochMilli(epochMs).atZone(ZONE).format(formatter)

    private fun primitive(event: HistoryEventDto, key: String): JsonPrimitive? = event.details[key] as? JsonPrimitive

    private fun text(event: HistoryEventDto, key: String): String? = primitive(event, key)?.contentOrNull?.takeIf { it.isNotBlank() }

    private fun int(event: HistoryEventDto, key: String): Int? = primitive(event, key)?.intOrNull

    private fun long(event: HistoryEventDto, key: String): Long? = primitive(event, key)?.longOrNull
}
