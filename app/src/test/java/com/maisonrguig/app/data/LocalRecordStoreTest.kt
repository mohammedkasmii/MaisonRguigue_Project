package com.maisonrguig.app.data

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.maisonrguig.app.data.local.AppDatabase
import com.maisonrguig.app.data.local.OrderEntity
import com.maisonrguig.app.sync.CommandJson
import com.maisonrguig.app.sync.CommandTypes
import com.maisonrguig.app.sync.OutboxStatus
import com.maisonrguig.app.sync.SyncStatus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class LocalRecordStoreTest {
    private lateinit var db: AppDatabase
    private lateinit var store: LocalRecordStore

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build()
        store = LocalRecordStore(db, clock = TestFixtures.fixedClock)
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun savesOrderLinesAndPendingCommandTogether() =
        runBlocking {
            store.provisionTablet("A")

            val saved = store.createOrder(TestFixtures.order(), TestFixtures.ACTOR_ID)

            assertEquals("A-0001", saved.reference)
            val order = db.localRecordDao().order(saved.id)
            assertNotNull(order)
            assertEquals("2026-12-21", order!!.pickupLocalDate)
            assertEquals("17:00", order.pickupLocalTime)
            assertEquals("Africa/Casablanca", order.pickupTimeZone)
            assertEquals(43_075L, order.totalCentimes)
            assertEquals(listOf(1, 2), db.localRecordDao().orderLines(saved.id).map { it.lineNumber })

            val command = db.outboxDao().forAggregate(saved.id).single()
            assertEquals(saved.commandId, command.commandId)
            assertEquals(CommandTypes.CREATE_ORDER, command.commandType)
            assertEquals(OutboxStatus.PENDING.name, command.status)
            assertEquals(0, command.attemptCount)
            assertEquals(CommandJson.sha256Hex(command.payloadJson), command.payloadSha256)
            val payload = CommandJson.decodeOrder(command.payloadJson)
            assertEquals("A-0001", payload.reference)
            assertEquals(saved.id, payload.orderId)
            assertEquals(2, payload.lines.size)
            // The person who took the order is named in the upload and kept locally (schema v2).
            assertEquals(2, payload.schemaVersion)
            assertEquals(TestFixtures.ACTOR_ID, payload.actorStaffId)
            assertEquals(TestFixtures.ACTOR_ID, db.localRecordDao().order(saved.id)!!.takenByStaffId)
            assertEquals(
                listOf(TestFixtures.ACTOR_ID, TestFixtures.ACTOR_ID),
                db.localRecordDao().orderLines(saved.id).map { it.assignedByStaffId },
            )
        }

    @Test
    fun savesPassageRequestWithoutCustomerOrPrice() =
        runBlocking {
            store.provisionTablet("A")

            val saved = store.createPassageRequest(TestFixtures.passage(), TestFixtures.ACTOR_ID)

            assertEquals("A-P0001", saved.reference)
            assertNotNull(db.localRecordDao().passageRequest(saved.id))
            val command = db.outboxDao().forAggregate(saved.id).single()
            assertEquals(CommandTypes.CREATE_PASSAGE_REQUEST, command.commandType)
            assertEquals(OutboxStatus.PENDING.name, command.status)
            assertFalse(command.payloadJson.contains("customer", ignoreCase = true))
            assertFalse(command.payloadJson.contains("price", ignoreCase = true))
        }

    @Test
    fun failedSaveLeavesNothingBehindAndDoesNotConsumeAReference() =
        runBlocking {
            // The command ID is reused on purpose: the outbox insert of the second order violates its
            // unique index AFTER the order and its lines were inserted in the same transaction.
            val atomicStore = LocalRecordStore(db, clock = TestFixtures.fixedClock, newCommandId = { "duplicate-command-id" })
            atomicStore.provisionTablet("A")
            atomicStore.createOrder(TestFixtures.order("Premier client"), TestFixtures.ACTOR_ID)

            try {
                atomicStore.createOrder(TestFixtures.order("Second client"), TestFixtures.ACTOR_ID)
                fail("Expected the duplicate command ID to abort the transaction")
            } catch (expected: Exception) {
                assertUniqueViolation(expected)
            }

            val dao = db.localRecordDao()
            assertEquals(1, dao.orderCount())
            assertEquals(2, dao.orderLineCount())
            assertEquals(1, db.outboxDao().all().size)

            // The rolled-back save must not have used up number 0002.
            val next = store.createOrder(TestFixtures.order("Troisième client"), TestFixtures.ACTOR_ID)
            assertEquals("A-0002", next.reference)
        }

    @Test
    fun refusesToSaveBeforeTheTabletHasACode() =
        runBlocking {
            try {
                store.createOrder(TestFixtures.order(), TestFixtures.ACTOR_ID)
                fail("Expected TabletNotProvisionedException")
            } catch (expected: TabletNotProvisionedException) {
                // expected
            }
            assertEquals(0, db.localRecordDao().orderCount())
            assertTrue(db.outboxDao().all().isEmpty())
        }

    @Test
    fun tabletCodeCannotBeChangedOnceSet() =
        runBlocking {
            assertEquals("B2", store.provisionTablet(" b2 "))
            assertEquals("B2", store.provisionTablet("B2"))
            try {
                store.provisionTablet("C")
                fail("Expected TabletAlreadyProvisionedException")
            } catch (expected: TabletAlreadyProvisionedException) {
                // expected
            }
            assertEquals("B2", store.observeTabletCode().first())
        }

    @Test
    fun concurrentSavesGetUniqueGapFreeReferences() =
        runBlocking {
            store.provisionTablet("A")

            val orders = (1..40).map { i -> async(Dispatchers.IO) { store.createOrder(TestFixtures.order("Client $i"), TestFixtures.ACTOR_ID) } }
            val passages = (1..20).map { i -> async(Dispatchers.IO) { store.createPassageRequest(TestFixtures.passage("Article $i"), TestFixtures.ACTOR_ID) } }
            val orderRefs = orders.awaitAll().map { it.reference }
            val passageRefs = passages.awaitAll().map { it.reference }

            assertEquals((1..40).map { "A-%04d".format(it) }.toSet(), orderRefs.toSet())
            assertEquals((1..20).map { "A-P%04d".format(it) }.toSet(), passageRefs.toSet())
            assertEquals(60, db.outboxDao().all().map { it.commandId }.toSet().size)
        }

    @Test
    fun databaseRejectsADuplicateReference() =
        runBlocking {
            store.provisionTablet("A")
            val saved = store.createOrder(TestFixtures.order(), TestFixtures.ACTOR_ID)
            val existing = db.localRecordDao().order(saved.id)!!
            val clash: OrderEntity = existing.copy(id = "another-id")
            try {
                db.localRecordDao().insertOrder(clash)
                fail("Expected the unique reference index to reject the insert")
            } catch (expected: Exception) {
                assertUniqueViolation(expected)
            }
        }

    @Test
    fun listsShowPendingUntilTheCommandIsAccepted() =
        runBlocking {
            store.provisionTablet("A")
            val order = store.createOrder(TestFixtures.order(), TestFixtures.ACTOR_ID)
            val passage = store.createPassageRequest(TestFixtures.passage(), TestFixtures.ACTOR_ID)

            assertEquals(SyncStatus.LOCAL_PENDING, store.observeOrders().first().single().syncStatus)
            assertEquals(SyncStatus.LOCAL_PENDING, store.observePassageRequests().first().single().syncStatus)

            db.outboxDao().recordAttempt(order.commandId, OutboxStatus.ACCEPTED.name, attemptedAtEpochMs = 1L, error = null, errorCode = null)
            db.outboxDao().recordAttempt(passage.commandId, OutboxStatus.REJECTED.name, attemptedAtEpochMs = 1L, error = "test", errorCode = "TEST")

            assertEquals(SyncStatus.SYNCED, store.observeOrders().first().single().syncStatus)
            assertEquals(SyncStatus.NEEDS_ATTENTION, store.observePassageRequests().first().single().syncStatus)
            val rejected = db.outboxDao().forAggregate(passage.id).single()
            assertEquals(1, rejected.attemptCount)
            assertNull(db.outboxDao().pending(limit = 10).firstOrNull { it.commandId == passage.commandId })
        }

    /** SQLite reports "UNIQUE constraint failed"; the exception class differs between SQLite drivers. */
    private fun assertUniqueViolation(error: Exception) {
        assertTrue("Unexpected error: $error", error.message.orEmpty().contains("UNIQUE", ignoreCase = true))
    }
}
