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
 * Upgrades a real version-1 database and opens it with the current Room code. Room checks every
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
}
