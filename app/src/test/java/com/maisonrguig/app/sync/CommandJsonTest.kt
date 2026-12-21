package com.maisonrguig.app.sync

import com.maisonrguig.app.data.local.AppDatabase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CommandJsonTest {
    private val passage =
        CreatePassagePayload(
            requestId = "req-1",
            reference = "A-P0001",
            tabletCode = "A",
            actorStaffId = "10000000-0000-4000-8000-000000000002",
            articleName = "Croissant (fictif)",
            quantityMilli = 60_000,
            unit = "pièce",
            teamCode = "VIE",
            note = null,
            createdAtEpochMs = 1_766_300_000_000,
        )

    @Test
    fun payloadRoundTripsAndIncludesSchemaVersion() {
        val json = CommandJson.encode(passage)
        // The server accepts only version 2, which names the acting staff member.
        assertTrue(json.contains("\"schemaVersion\":2"))
        assertTrue(json.contains("\"actorStaffId\":\"10000000-0000-4000-8000-000000000002\""))
        assertEquals(passage, CommandJson.decodePassage(json))
    }

    @Test
    fun hashIsStableAndChangesWithContent() {
        val json = CommandJson.encode(passage)
        val hash = CommandJson.sha256Hex(json)
        assertEquals(64, hash.length)
        assertEquals(hash, CommandJson.sha256Hex(CommandJson.encode(passage.copy())))
        assertNotEquals(hash, CommandJson.sha256Hex(CommandJson.encode(passage.copy(quantityMilli = 61_000))))
    }

    @Test
    fun passagePayloadHasNoCustomerOrPriceFields() {
        val json = CommandJson.encode(passage)
        assertFalse(json.contains("customer", ignoreCase = true))
        assertFalse(json.contains("price", ignoreCase = true))
        assertFalse(json.contains("centimes", ignoreCase = true))
    }

    @Test
    fun outboxStatusMapsToVisibleSyncStatus() {
        assertEquals(SyncStatus.LOCAL_PENDING, SyncStatus.fromOutboxStatus("PENDING"))
        assertEquals(SyncStatus.SYNCING, SyncStatus.fromOutboxStatus("IN_FLIGHT"))
        assertEquals(SyncStatus.SYNCED, SyncStatus.fromOutboxStatus("ACCEPTED"))
        assertEquals(SyncStatus.NEEDS_ATTENTION, SyncStatus.fromOutboxStatus("REJECTED"))
        assertEquals(SyncStatus.NEEDS_ATTENTION, SyncStatus.fromOutboxStatus("REJECTED", "ORDER_INVALID"))
        assertEquals(SyncStatus.LOCAL_ONLY, SyncStatus.fromOutboxStatus("REJECTED", AppDatabase.LEGACY_V1_CODE))
        assertEquals(SyncStatus.MISSING_COMMAND, SyncStatus.fromOutboxStatus(null))
    }
}
