package com.maisonrguig.app.ui

import com.maisonrguig.app.sync.HistoryEventDto
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId
import java.time.ZonedDateTime

class HistoryTextTest {
    /** 14:03 in Oujda, whatever the UTC offset that day. */
    private val at = ZonedDateTime.of(2026, 12, 21, 14, 3, 0, 0, ZoneId.of("Africa/Casablanca")).toInstant().toEpochMilli()

    private fun event(type: String, receivedLaterMs: Long = 0, details: Map<String, Any?> = emptyMap()) =
        HistoryEventDto(
            eventId = "e1",
            eventType = type,
            entityType = "order",
            actorStaffId = "s1",
            actorName = "Nadia Exemple",
            actorRoles = listOf("manager"),
            actorAttribution = "tablet_reported",
            tabletCode = "A",
            localActionAtEpochMs = at,
            serverReceivedAtEpochMs = at + receivedLaterMs,
            details =
                buildJsonObject {
                    details.forEach { (key, value) ->
                        when (value) {
                            is Number -> put(key, JsonPrimitive(value))
                            is String -> put(key, value)
                        }
                    }
                },
        )

    @Test
    fun eventsReadAsFrenchSentences() {
        assertEquals("Commande enregistrée (2 article(s), total 310,00 MAD)", HistoryText.title(event("order_created", details = mapOf("lineCount" to 2, "totalCentimes" to 31_000))))
        assertEquals("Équipe PAT assignée : article 1 « Tarte »", HistoryText.title(event("order_item_assigned", details = mapOf("lineNumber" to 1, "articleName" to "Tarte", "newTeamCode" to "PAT"))))
        assertEquals("Travail terminé : article 2 « Msemen » (équipe BOU)", HistoryText.title(event("work_completed", details = mapOf("lineNumber" to 2, "articleName" to "Msemen", "teamCode" to "BOU"))))
        assertEquals("Récupérée par le client", HistoryText.title(event("order_collected")))
        assertEquals("Récupérée avant la fin de la production. Raison : « Client pressé »", HistoryText.title(event("order_collected", details = mapOf("overrideReason" to "Client pressé"))))
    }

    @Test
    fun attributionNamesTheTabletAndOujdaTime() {
        assertEquals("Par Nadia Exemple (Manager) · tablette A · 21/12/2026 à 14:03", HistoryText.attribution(event("order_created")))
        val late = HistoryText.attribution(event("order_created", receivedLaterMs = 3 * 3_600_000L))
        assertTrue(late.endsWith("reçu par le serveur le 21/12 17:03"))
        assertTrue(HistoryText.ATTRIBUTION_NOTE.contains("tablette authentifiée"))
    }
}
