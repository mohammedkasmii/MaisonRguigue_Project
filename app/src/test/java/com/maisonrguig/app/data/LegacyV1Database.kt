package com.maisonrguig.app.data

import android.content.Context
import android.database.sqlite.SQLiteDatabase

/**
 * Writes a database exactly as the first released schema (version 1) left it, from the committed
 * app/schemas/.../1.json, with a tablet "A" that has one order still waiting to sync.
 */
object LegacyV1Database {
    const val ORDER_ID = "order-1"
    const val ORDER_REFERENCE = "A-0001"
    const val COMMAND_ID = "cmd-1"

    fun create(context: Context, fileName: String) {
        val file = context.getDatabasePath(fileName).apply { parentFile?.mkdirs() }
        SQLiteDatabase.openOrCreateDatabase(file, null).use { sqlite ->
            CommittedSchema.createTables(sqlite, version = 1)

            sqlite.execSQL("INSERT INTO device_settings (id, tabletCode, provisionedAtEpochMs) VALUES (1, 'A', 1797000000000)")
            sqlite.execSQL("INSERT INTO reference_counters (kind, lastValue) VALUES ('order', 1)")
            sqlite.execSQL(
                "INSERT INTO orders (id, reference, tabletCode, customerName, customerPhone, pickupLocalDate, pickupLocalTime, " +
                    "pickupTimeZone, description, lifecycleState, totalCentimes, createdAtEpochMs, revision) VALUES " +
                    "('$ORDER_ID', '$ORDER_REFERENCE', 'A', 'Client Fictif', '0600000000', '2026-12-24', '17:30', " +
                    "'Africa/Casablanca', NULL, 'CONFIRMEE', 25000, 1797000000000, 1)",
            )
            sqlite.execSQL(
                "INSERT INTO order_lines (id, orderId, lineNumber, articleName, quantityMilli, unit, unitPriceCentimes, " +
                    "lineTotalCentimes, instructions, teamCode) VALUES " +
                    "('line-1', '$ORDER_ID', 1, 'Gâteau (fictif)', 1000, 'pièce', 25000, 25000, NULL, 'PAT')",
            )
            // A version-1 payload: schemaVersion 1 and no acting staff member.
            val payload =
                """{"schemaVersion":1,"orderId":"$ORDER_ID","reference":"$ORDER_REFERENCE","tabletCode":"A"}"""
            sqlite.execSQL(
                "INSERT INTO outbox_commands (commandId, commandType, aggregateType, aggregateId, payloadJson, payloadSha256, " +
                    "dependsOnCommandId, status, attemptCount, lastAttemptAtEpochMs, lastError, createdAtEpochMs) VALUES " +
                    "('$COMMAND_ID', 'CREATE_ORDER', 'order', '$ORDER_ID', ?, 'hash', NULL, 'PENDING', 0, NULL, NULL, 1797000000000)",
                arrayOf(payload),
            )
            sqlite.version = 1
        }
    }
}
