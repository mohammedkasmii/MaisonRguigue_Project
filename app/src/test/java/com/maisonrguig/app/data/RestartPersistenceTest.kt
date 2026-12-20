package com.maisonrguig.app.data

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.maisonrguig.app.data.local.AppDatabase
import com.maisonrguig.app.sync.OutboxStatus
import com.maisonrguig.app.sync.SyncStatus
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Simulates an app restart: records are written to an on-disk database, the database is closed,
 * and a brand-new instance is opened on the same file (PROJECT_PLAN.md acceptance check 12).
 */
@RunWith(AndroidJUnit4::class)
class RestartPersistenceTest {
    private lateinit var context: Context
    private val fileName = "restart-test.db"

    @Before
    fun deleteLeftovers() {
        context = ApplicationProvider.getApplicationContext()
        context.deleteDatabase(fileName)
    }

    @After
    fun cleanUp() {
        context.deleteDatabase(fileName)
    }

    @Test
    fun recordsCommandsAndCountersSurviveARestart() =
        runBlocking {
            val firstRun = AppDatabase.open(context, fileName)
            val before = LocalRecordStore(firstRun, clock = TestFixtures.fixedClock)
            before.provisionTablet("A")
            val order = before.createOrder(TestFixtures.order(), TestFixtures.ACTOR_ID)
            val passage = before.createPassageRequest(TestFixtures.passage(), TestFixtures.ACTOR_ID)
            firstRun.close()

            val secondRun = AppDatabase.open(context, fileName)
            try {
                val after = LocalRecordStore(secondRun, clock = TestFixtures.fixedClock)

                assertEquals("A", after.observeTabletCode().first())
                val orders = after.observeOrders().first()
                assertEquals(listOf(order.reference), orders.map { it.reference })
                assertEquals(SyncStatus.LOCAL_PENDING, orders.single().syncStatus)
                assertEquals(2, secondRun.localRecordDao().orderLines(order.id).size)
                assertEquals(listOf(passage.reference), after.observePassageRequests().first().map { it.reference })

                val pending = secondRun.outboxDao().pending(limit = 10)
                assertEquals(listOf(order.commandId, passage.commandId), pending.map { it.commandId })
                assertEquals(listOf(OutboxStatus.PENDING.name, OutboxStatus.PENDING.name), pending.map { it.status })

                // Counters continue after the restart instead of reusing numbers.
                assertEquals("A-0002", after.createOrder(TestFixtures.order(), TestFixtures.ACTOR_ID).reference)
                assertEquals("A-P0002", after.createPassageRequest(TestFixtures.passage(), TestFixtures.ACTOR_ID).reference)
            } finally {
                secondRun.close()
            }
        }
}
