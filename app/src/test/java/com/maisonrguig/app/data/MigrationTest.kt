package com.maisonrguig.app.data

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.maisonrguig.app.data.local.AppDatabase
import com.maisonrguig.app.data.local.RecordOrigin
import com.maisonrguig.app.data.local.OutboxCounts
import com.maisonrguig.app.sync.SyncStatus
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Upgrades real version-1 and version-2 databases and opens them with the current Room code. Room checks every
 * table against the current schema when it opens, so a migration that leaves any difference fails.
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
        LegacyV1Database.create(context, fileName)

        val db = AppDatabase.open(context, fileName)
        try {
            runBlocking {
                val records = db.localRecordDao()
                val order = records.order(LegacyV1Database.ORDER_ID)!!
                assertEquals(LegacyV1Database.ORDER_REFERENCE, order.reference)
                assertEquals(RecordOrigin.LOCAL, order.origin)
                assertNull(order.takenByStaffId)
                assertEquals(1, records.orderLines(LegacyV1Database.ORDER_ID).size)
                assertEquals("A", records.deviceSettings()!!.tabletCode)
                assertNull(records.deviceSettings()!!.serverTabletId)
                assertEquals(1L, records.lastReferenceValue("order"))
                assertTrue(db.workItemDao().all().isEmpty())

                // The v1 command names nobody, so it can never be accepted: it is kept on this tablet,
                // marked as not syncable, and never sent.
                val queued = db.outboxDao().all().single()
                assertEquals("REJECTED", queued.status)
                assertEquals(AppDatabase.LEGACY_V1_CODE, queued.lastErrorCode)
                assertTrue(db.outboxDao().pending(limit = 10).isEmpty())

                val listed = LocalRecordStore(db).observeOrders().first().single()
                assertEquals(SyncStatus.LOCAL_ONLY, listed.syncStatus)
                assertEquals(AppDatabase.LEGACY_V1_MESSAGE, listed.problem)

                // The banner must not count it as sent, waiting, or refused by the server.
                val counts = db.outboxDao().observeCounts().first()
                assertEquals(OutboxCounts(pending = 0, rejected = 0, localOnly = 1), counts)
            }
        } finally {
            db.close()
        }
    }

    @Test
    fun version2OrdersSurviveTheUpgradesAndWorkIsDownloadedAgain() {
        SyncedV2Database.create(context, fileName)

        val db = AppDatabase.open(context, fileName)
        try {
            runBlocking {
                val records = db.localRecordDao()
                val order = records.order(SyncedV2Database.ORDER_ID)!!
                assertEquals("A-0007", order.reference)
                assertEquals(43_075L, order.totalCentimes)
                assertEquals("staff-1", order.takenByStaffId)
                assertNull(order.collectedAtEpochMs)
                assertNull(order.collectedByStaffId)
                assertNull(order.collectionOverrideReason)

                // Existing lines keep their agreed price; they were typed by hand, not from a catalogue.
                val lines = records.orderLines(SyncedV2Database.ORDER_ID)
                assertEquals(listOf(25_000L, 12_050L), lines.map { it.unitPriceCentimes })
                assertTrue(lines.all { it.catalogueItemId == null })

                // Work items lacked the link to their order line: they are cleared and the next sync
                // downloads everything again from the start, with the catalogue (new in version 3).
                assertTrue(db.workItemDao().all().isEmpty())
                assertTrue(db.catalogueDao().all().isEmpty())
                assertEquals(0L, db.syncStateDao().get()!!.lastPulledSeq)
                assertEquals("tablet-id-A", records.deviceSettings()!!.serverTabletId)
                // Version 4: online manager actions start empty.
                assertTrue(db.onlineActionDao().all().isEmpty())

                val summary = LocalRecordStore(db).observeOrders().first().single()
                assertEquals(2, summary.assignedCount)
                assertEquals(0, summary.doneCount)
                assertEquals("Karim Exemple", summary.takenByName)
            }
        } finally {
            db.close()
        }
    }

    @Test
    fun version3CatalogueSurvivesTheUpgradeToVersion4() {
        val file = context.getDatabasePath(fileName).apply { parentFile?.mkdirs() }
        android.database.sqlite.SQLiteDatabase.openOrCreateDatabase(file, null).use { sqlite ->
            CommittedSchema.createTables(sqlite, version = 3)
            sqlite.execSQL(
                "INSERT INTO device_settings (id, tabletCode, provisionedAtEpochMs, serverTabletId, tabletKind, enrolledAtEpochMs) " +
                    "VALUES (1, 'A', 1797000000000, 'tablet-id-A', 'counter', 1797000000000)",
            )
            sqlite.execSQL(
                "INSERT INTO catalogue_items (id, name, category, unit, suggestedUnitPriceCentimes, defaultTeamCode, active, revision, serverSeq) " +
                    "VALUES ('item-1', 'Croissant (fictif)', 'Viennoiserie', 'pièce', 300, 'VIE', 1, 2, 7)",
            )
            sqlite.version = 3
        }

        val db = AppDatabase.open(context, fileName)
        try {
            runBlocking {
                val item = db.catalogueDao().byId("item-1")!!
                assertEquals("Croissant (fictif)", item.name)
                assertEquals(2, item.revision)
                assertTrue(db.onlineActionDao().all().isEmpty())
            }
        } finally {
            db.close()
        }
    }
}
