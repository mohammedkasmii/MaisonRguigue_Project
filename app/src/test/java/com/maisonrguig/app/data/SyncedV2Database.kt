package com.maisonrguig.app.data

import android.content.Context
import android.database.sqlite.SQLiteDatabase

/**
 * A version-2 database (the PR #4 release) from the committed 2.json: tablet "A" enrolled, one
 * synced two-article order, its downloaded work items, and a download cursor past them.
 * Fictional data only.
 */
object SyncedV2Database {
    const val ORDER_ID = "order-v2"
    const val LAST_PULLED_SEQ = 42L

    fun create(context: Context, fileName: String) {
        val file = context.getDatabasePath(fileName).apply { parentFile?.mkdirs() }
        SQLiteDatabase.openOrCreateDatabase(file, null).use { sqlite ->
            CommittedSchema.createTables(sqlite, version = 2)
            sqlite.execSQL(
                "INSERT INTO device_settings (id, tabletCode, provisionedAtEpochMs, serverTabletId, tabletKind, enrolledAtEpochMs) " +
                    "VALUES (1, 'A', 1797000000000, 'tablet-id-A', 'counter', 1797000000000)",
            )
            sqlite.execSQL(
                "INSERT INTO staff_directory (id, displayName, active, roles, teamCodes, pinHash) " +
                    "VALUES ('staff-1', 'Karim Exemple', 1, 'caissier', '', NULL)",
            )
            sqlite.execSQL(
                "INSERT INTO orders (id, reference, tabletCode, customerName, customerPhone, pickupLocalDate, pickupLocalTime, " +
                    "pickupTimeZone, description, lifecycleState, totalCentimes, createdAtEpochMs, revision, takenByStaffId, origin, serverSeq) " +
                    "VALUES ('$ORDER_ID', 'A-0007', 'A', 'Client Fictif', '0600000000', '2026-12-24', '17:30', 'Africa/Casablanca', " +
                    "NULL, 'CONFIRMEE', 43075, 1797000000000, 1, 'staff-1', 'LOCAL', 40)",
            )
            sqlite.execSQL(
                "INSERT INTO order_lines (id, orderId, lineNumber, articleName, quantityMilli, unit, unitPriceCentimes, " +
                    "lineTotalCentimes, instructions, teamCode, assignedByStaffId) VALUES " +
                    "('line-v2-1', '$ORDER_ID', 1, 'Gâteau (fictif)', 1000, 'pièce', 25000, 25000, NULL, 'PAT', 'staff-1'), " +
                    "('line-v2-2', '$ORDER_ID', 2, 'Sablés (fictif)', 1500, 'kg', 12050, 18075, NULL, 'VIE', 'staff-1')",
            )
            sqlite.execSQL(
                "INSERT INTO work_items (id, sourceType, sourceReference, teamCode, articleName, quantityMilli, unit, instructions, " +
                    "dueLocalDate, dueLocalTime, status, serverSeq) VALUES " +
                    "('work-1', 'order_item', 'A-0007', 'PAT', 'Gâteau (fictif)', 1000, 'pièce', NULL, '2026-12-24', '17:30', 'a_faire', 41)",
            )
            sqlite.execSQL(
                "INSERT INTO sync_state (id, lastPulledSeq, lastAttemptAtEpochMs, lastSuccessAtEpochMs, lastProblem) " +
                    "VALUES (1, $LAST_PULLED_SEQ, NULL, NULL, NULL)",
            )
            sqlite.version = 2
        }
    }
}
