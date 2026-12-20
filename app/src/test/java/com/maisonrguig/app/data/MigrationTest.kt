package com.maisonrguig.app.data

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.maisonrguig.app.data.local.AppDatabase
import com.maisonrguig.app.data.local.RecordOrigin
import com.maisonrguig.app.sync.SyncStatus
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * Upgrades a real version-1 database, built from the committed schema app/schemas/.../1.json, and
 * opens it with the current Room code. Room checks every table against the current schema when it
 * opens, so a migration that leaves any difference fails here.
 */
@RunWith(AndroidJUnit4::class)
class MigrationTest {
    private lateinit var context: Context
    private val fileName = "migration-test.db"

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        context.deleteDatabase(fileName)
    }

    @After
    fun tearDown() {
        context.deleteDatabase(fileName)
    }

    @Test
    fun version1DataSurvivesTheUpgradeToVersion2() {
        createVersion1Database()

        val db = AppDatabase.open(context, fileName)
        try {
            runBlocking {
                val records = db.localRecordDao()
                val order = records.order("order-1")!!
                assertEquals("A-0001", order.reference)
                assertEquals(RecordOrigin.LOCAL, order.origin)
                assertNull(order.takenByStaffId)
                assertEquals(1, records.orderLines("order-1").size)
                assertEquals("A", records.deviceSettings()!!.tabletCode)
                assertNull(records.deviceSettings()!!.serverTabletId)
                assertEquals(1L, records.lastReferenceValue("order"))

                val queued = db.outboxDao().all().single()
                assertEquals("PENDING", queued.status)
                assertNull(queued.lastErrorCode)

                // The pre-v2 order still shows as waiting, not as received by other tablets.
                val listed = LocalRecordStore(db).observeOrders().first().single()
                assertEquals(SyncStatus.LOCAL_PENDING, listed.syncStatus)
            }
        } finally {
            db.close()
        }
    }

    private fun createVersion1Database() {
        val schema =
            Json.parseToJsonElement(File("schemas/com.maisonrguig.app.data.local.AppDatabase/1.json").readText())
                .jsonObject.getValue("database").jsonObject
        val file = context.getDatabasePath(fileName).apply { parentFile?.mkdirs() }
        SQLiteDatabase.openOrCreateDatabase(file, null).use { sqlite ->
            for (entity in schema.getValue("entities").jsonArray) {
                val table = entity.jsonObject.getValue("tableName").jsonPrimitive.content
                sqlite.execSQL(entity.jsonObject.getValue("createSql").jsonPrimitive.content.replace("\${TABLE_NAME}", table))
                entity.jsonObject["indices"]?.jsonArray?.forEach { index ->
                    sqlite.execSQL(index.jsonObject.getValue("createSql").jsonPrimitive.content.replace("\${TABLE_NAME}", table))
                }
            }
            schema.getValue("setupQueries").jsonArray.forEach { sqlite.execSQL(it.jsonPrimitive.content) }

            sqlite.execSQL("INSERT INTO device_settings (id, tabletCode, provisionedAtEpochMs) VALUES (1, 'A', 1797000000000)")
            sqlite.execSQL("INSERT INTO reference_counters (kind, lastValue) VALUES ('order', 1)")
            sqlite.execSQL(
                "INSERT INTO orders (id, reference, tabletCode, customerName, customerPhone, pickupLocalDate, pickupLocalTime, " +
                    "pickupTimeZone, description, lifecycleState, totalCentimes, createdAtEpochMs, revision) VALUES " +
                    "('order-1', 'A-0001', 'A', 'Client Fictif', '0600000000', '2026-12-24', '17:30', 'Africa/Casablanca', " +
                    "NULL, 'CONFIRMEE', 25000, 1797000000000, 1)",
            )
            sqlite.execSQL(
                "INSERT INTO order_lines (id, orderId, lineNumber, articleName, quantityMilli, unit, unitPriceCentimes, " +
                    "lineTotalCentimes, instructions, teamCode) VALUES " +
                    "('line-1', 'order-1', 1, 'Gâteau (fictif)', 1000, 'pièce', 25000, 25000, NULL, 'PAT')",
            )
            sqlite.execSQL(
                "INSERT INTO outbox_commands (commandId, commandType, aggregateType, aggregateId, payloadJson, payloadSha256, " +
                    "dependsOnCommandId, status, attemptCount, lastAttemptAtEpochMs, lastError, createdAtEpochMs) VALUES " +
                    "('cmd-1', 'CREATE_ORDER', 'order', 'order-1', '{}', 'hash', NULL, 'PENDING', 0, NULL, NULL, 1797000000000)",
            )
            sqlite.version = 1
        }
    }
}
