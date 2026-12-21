package com.maisonrguig.app.sync

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.maisonrguig.app.data.LegacyV1Database
import com.maisonrguig.app.data.LocalRecordStore
import com.maisonrguig.app.data.MemoryUnlockAttemptStore
import com.maisonrguig.app.data.StaffSession
import com.maisonrguig.app.data.TabletCodeMismatchException
import com.maisonrguig.app.data.TestFixtures
import com.maisonrguig.app.data.UnlockResult
import com.maisonrguig.app.data.local.AppDatabase
import com.maisonrguig.app.data.local.OutboxCounts
import com.maisonrguig.app.data.local.RecordOrigin
import com.maisonrguig.app.ui.TabletState
import com.maisonrguig.app.ui.tabletStateOf
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Two simulated tablets with real Room databases and an in-memory server
 * (PROJECT_PLAN.md §9 acceptance checks 4, 5, 10, 12, 13 and 16).
 */
@RunWith(AndroidJUnit4::class)
class SyncEngineTest {
    private lateinit var context: Context
    private val backend = FakeBackend()
    private val tabletA = backend.enroll("A")
    private val tabletB = backend.enroll("B")
    private val opened = mutableListOf<AppDatabase>()

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        listOf(FILE_A, FILE_B).forEach(context::deleteDatabase)
    }

    @After
    fun tearDown() {
        opened.forEach { it.close() }
        listOf(FILE_A, FILE_B).forEach(context::deleteDatabase)
    }

    private class Tablet(val db: AppDatabase, val api: FakeRemoteApi) {
        val store = LocalRecordStore(db, clock = TestFixtures.fixedClock)
        val engine = SyncEngine(db, store, api, TestFixtures.fixedClock)
    }

    private fun open(file: String, api: FakeRemoteApi = backend.api()): Tablet =
        Tablet(AppDatabase.open(context, file).also { opened += it }, api)

    private suspend fun enrolled(file: String, tablet: FakeBackend.Tablet): Tablet =
        open(file).also { it.engine.enroll(tablet.email, tablet.password) }

    @Test
    fun offlineOrderSurvivesRestartThenReachesTabletBExactlyOnce() =
        runBlocking {
            val firstRun = enrolled(FILE_A, tabletA)
            backend.offline = true
            val saved = firstRun.store.createOrder(TestFixtures.order(), FakeBackend.CAISSIER)

            val offlinePass = firstRun.engine.syncOnce()
            assertEquals(FakeBackend.OFFLINE, offlinePass.problem)
            assertEquals("PENDING", firstRun.db.outboxDao().byCommandId(saved.commandId)!!.status)
            assertEquals(FakeBackend.OFFLINE, firstRun.db.syncStateDao().get()!!.lastProblem)
            assertEquals(SyncStatus.LOCAL_PENDING, firstRun.store.observeOrders().first().single().syncStatus)

            // The app is killed and restarted while still offline; the queue is on disk.
            firstRun.db.close()
            opened.remove(firstRun.db)
            val restarted = open(FILE_A, firstRun.api)
            backend.offline = false

            val onlinePass = restarted.engine.syncOnce()
            assertTrue(onlinePass.completed)
            assertEquals(1, onlinePass.accepted)
            assertEquals(SyncStatus.SYNCED, restarted.store.observeOrders().first().single().syncStatus)
            assertNull(restarted.db.syncStateDao().get()!!.lastProblem)

            // Enrollment already downloads existing records; later passes add nothing new.
            val b = enrolled(FILE_B, tabletB)
            assertTrue(b.engine.syncOnce().completed)
            assertEquals(0, b.engine.syncOnce().received)
            assertEquals(1, b.store.observeOrders().first().size)

            val onB = b.store.observeOrders().first().single()
            assertEquals(saved.reference, onB.reference)
            assertEquals("A", onB.tabletCode)
            assertEquals("Karim Exemple", onB.takenByName)
            assertEquals(SyncStatus.SYNCED, onB.syncStatus)
            val stored = b.db.localRecordDao().order(saved.id)!!
            assertEquals(RecordOrigin.REMOTE, stored.origin)
            assertEquals(FakeBackend.CAISSIER, stored.takenByStaffId)
            val lines = b.db.localRecordDao().orderLines(saved.id)
            assertEquals(listOf(FakeBackend.CAISSIER, FakeBackend.CAISSIER), lines.map { it.assignedByStaffId })
            assertEquals(1, backend.orders.size)
        }

    @Test
    fun lostResponseIsRetriedWithoutADuplicate() =
        runBlocking {
            val a = enrolled(FILE_A, tabletA)
            val saved = a.store.createOrder(TestFixtures.order(), FakeBackend.CAISSIER)
            backend.loseNextResponse = true

            assertEquals("Délai dépassé", a.engine.syncOnce().problem)
            assertEquals("PENDING", a.db.outboxDao().byCommandId(saved.commandId)!!.status)

            assertTrue(a.engine.syncOnce().completed)
            assertEquals("ACCEPTED", a.db.outboxDao().byCommandId(saved.commandId)!!.status)
            assertEquals(2, backend.submitCalls)
            assertEquals(1, backend.orders.size)
        }

    @Test
    fun uploadInterruptedByACrashIsSentAgain() =
        runBlocking {
            val a = enrolled(FILE_A, tabletA)
            val saved = a.store.createOrder(TestFixtures.order(), FakeBackend.CAISSIER)
            // The process died after marking the command IN_FLIGHT.
            a.db.outboxDao().markInFlight(saved.commandId)

            assertTrue(a.engine.syncOnce().completed)
            assertEquals("ACCEPTED", a.db.outboxDao().byCommandId(saved.commandId)!!.status)
            assertEquals(1, backend.orders.size)
        }

    @Test
    fun refusedOrderStaysVisibleAndDoesNotBlockTheNextOne() =
        runBlocking {
            val a = enrolled(FILE_A, tabletA)
            val refused = a.store.createOrder(TestFixtures.order("Client Refusé"), FakeBackend.CAISSIER)
            val accepted = a.store.createPassageRequest(TestFixtures.passage(), FakeBackend.MANAGER)
            // The caissier is deactivated while the tablet is offline.
            backend.staff.first { it.id == FakeBackend.CAISSIER }.active = false

            val outcome = a.engine.syncOnce()
            assertEquals(1, outcome.rejected)
            assertEquals(1, outcome.accepted)

            val command = a.db.outboxDao().byCommandId(refused.commandId)!!
            assertEquals("REJECTED", command.status)
            assertEquals("ACTOR_INACTIVE", command.lastErrorCode)
            val listed = a.store.observeOrders().first().single()
            assertEquals(SyncStatus.NEEDS_ATTENTION, listed.syncStatus)
            assertTrue(listed.problem!!.contains("désactivé"))
            assertEquals("ACCEPTED", a.db.outboxDao().byCommandId(accepted.commandId)!!.status)
            assertEquals(OutboxCounts(pending = 0, rejected = 1, localOnly = 0), a.db.outboxDao().observeCounts().first())
        }

    @Test
    fun reinstalledTabletContinuesItsReferencesInsteadOfReusingThem() =
        runBlocking {
            val before = enrolled(FILE_A, tabletA)
            val first = before.store.createOrder(TestFixtures.order(), FakeBackend.CAISSIER)
            val firstPassage = before.store.createPassageRequest(TestFixtures.passage(), FakeBackend.MANAGER)
            assertTrue(before.engine.syncOnce().completed)

            // App data wiped (reinstall): a new local database signs in with the same tablet account.
            val after = enrolled(FILE_B, tabletA)
            assertEquals(first.reference, after.store.observeOrders().first().single().reference)

            assertEquals("A-0002", after.store.createOrder(TestFixtures.order(), FakeBackend.CAISSIER).reference)
            assertEquals("A-P0002", after.store.createPassageRequest(TestFixtures.passage(), FakeBackend.MANAGER).reference)
            assertEquals("A-P0001", firstPassage.reference)
            assertEquals(2, after.engine.syncOnce().accepted)
            assertEquals(2, backend.orders.size)
        }

    @Test
    fun tabletUpgradedFromVersion1SignsInAndSyncsNewWorkOnly() =
        runBlocking {
            LegacyV1Database.create(context, FILE_A)
            val a = open(FILE_A)

            // The upgraded tablet keeps its code but is not signed in: it must reach the sign-in screen.
            assertEquals(
                TabletState.NeedsEnrollment(existingCode = "A"),
                tabletStateOf(a.db.localRecordDao().deviceSettings(), backendConfigured = true),
            )
            assertEquals(SyncEngine.NOT_ENROLLED, a.engine.syncOnce().problem)

            // Only the account for tablet A is accepted.
            try {
                a.engine.enroll(tabletB.email, tabletB.password)
                fail("Expected TabletCodeMismatchException")
            } catch (expected: TabletCodeMismatchException) {
                assertTrue(expected.message!!.contains("B"))
            }
            assertEquals("A", a.engine.enroll(tabletA.email, tabletA.password))
            assertEquals(TabletState.Ready("A"), tabletStateOf(a.db.localRecordDao().deviceSettings(), backendConfigured = true))

            // New work continues the tablet's numbering and syncs; the v1 order is never sent.
            val created = a.store.createOrder(TestFixtures.order(), FakeBackend.CAISSIER)
            assertEquals("A-0002", created.reference)
            val outcome = a.engine.syncOnce()
            assertTrue(outcome.completed)
            assertEquals(1, outcome.accepted)
            assertEquals(1, backend.submitCalls)
            assertEquals(listOf(created.reference), backend.orders.map { it.reference })

            val listed = a.store.observeOrders().first().associateBy { it.reference }
            assertEquals(SyncStatus.SYNCED, listed.getValue("A-0002").syncStatus)
            assertEquals(SyncStatus.LOCAL_ONLY, listed.getValue(LegacyV1Database.ORDER_REFERENCE).syncStatus)
            assertEquals(AppDatabase.LEGACY_V1_MESSAGE, listed.getValue(LegacyV1Database.ORDER_REFERENCE).problem)
            val counts = a.db.outboxDao().observeCounts().first()
            assertEquals(0, counts.pending)
            assertEquals(0, counts.rejected)
            assertEquals(1, counts.localOnly)
        }

    @Test
    fun productionTabletStoresItsTeamsWorkBeforeMovingTheCursor() =
        runBlocking {
            val production = backend.enroll("P", kind = "production", teams = listOf("PAT"))
            val p = enrolled(FILE_B, production)
            val a = enrolled(FILE_A, tabletA)
            val order = a.store.createOrder(TestFixtures.order(), FakeBackend.CAISSIER)
            a.store.createPassageRequest(TestFixtures.passage(), FakeBackend.MANAGER)
            assertTrue(a.engine.syncOnce().completed)

            val pass = p.engine.syncOnce()
            assertTrue(pass.completed)
            assertEquals(1, pass.received)
            val stored = p.db.workItemDao().all().single()
            assertEquals("PAT", stored.teamCode)
            assertEquals(order.reference, stored.sourceReference)
            assertEquals("a_faire", stored.status)
            assertEquals("2026-12-21", stored.dueLocalDate)
            // No customer, price, or other team's work on a production tablet.
            assertTrue(p.store.observeOrders().first().isEmpty())
            assertTrue(p.store.observePassageRequests().first().isEmpty())
            // The cursor stops at the item it stored, and nothing more arrives.
            assertEquals(backend.workItems.single { it.teamCode == "PAT" }.serverSeq, p.db.syncStateDao().get()!!.lastPulledSeq)
            assertEquals(0, p.engine.syncOnce().received)
            assertEquals(1, p.db.workItemDao().all().size)

            // Counter tablets keep every team's work items too (one per assigned article and passage).
            assertEquals(3, a.db.workItemDao().all().size)
        }

    @Test
    fun withoutABackendNothingIsSentAndStaffAreTold() =
        runBlocking {
            val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build().also { opened += it }
            val store = LocalRecordStore(db, clock = TestFixtures.fixedClock)
            store.provisionTablet("A")
            store.createOrder(TestFixtures.order(), FakeBackend.CAISSIER)

            val outcome = SyncEngine(db, store, api = null).syncOnce()
            assertEquals(SyncEngine.NOT_CONFIGURED, outcome.problem)
            assertEquals("PENDING", db.outboxDao().all().single().status)
        }

    @Test
    fun enrollmentRefusesAnAccountForAnotherTabletCode() =
        runBlocking {
            val a = open(FILE_A)
            a.store.provisionTablet("A")
            try {
                a.engine.enroll(tabletB.email, tabletB.password)
                fail("Expected TabletCodeMismatchException")
            } catch (expected: TabletCodeMismatchException) {
                assertTrue(expected.message!!.contains("B"))
            }
        }

    @Test
    fun staffUnlockWithTheDownloadedDirectory() =
        runBlocking {
            val a = enrolled(FILE_A, tabletA)
            val attempts = MemoryUnlockAttemptStore()
            val session = StaffSession(a.db.directoryDao(), attempts, TestFixtures.fixedClock)

            assertTrue(session.unlock(FakeBackend.CAISSIER, "999999") is UnlockResult.Refused)
            assertNull(session.current.value)
            // Production staff get no PIN hash on a counter tablet, so they cannot sign in here.
            assertTrue(session.unlock(FakeBackend.BAKER, FakeBackend.PIN) is UnlockResult.Refused)

            val unlocked = session.unlock(FakeBackend.CAISSIER, FakeBackend.PIN)
            assertTrue(unlocked is UnlockResult.Unlocked)
            assertEquals("Karim Exemple", session.current.value!!.displayName)
            session.lock()
            assertNull(session.current.value)

            repeat(4) { session.unlock(FakeBackend.MANAGER, "000000") }
            val locked = session.unlock(FakeBackend.MANAGER, "000000") as UnlockResult.Refused
            assertTrue(locked.message.contains("Trop d'essais"))
            // Even the right PIN waits until the pause ends.
            assertTrue(session.unlock(FakeBackend.MANAGER, FakeBackend.PIN) is UnlockResult.Refused)
            // Restarting the app does not reset the pause, and it applies only to that person.
            val afterRestart = StaffSession(a.db.directoryDao(), attempts, TestFixtures.fixedClock)
            assertTrue(afterRestart.unlock(FakeBackend.MANAGER, FakeBackend.PIN) is UnlockResult.Refused)
            assertTrue(afterRestart.unlock(FakeBackend.CAISSIER, FakeBackend.PIN) is UnlockResult.Unlocked)
        }

    private companion object {
        const val FILE_A = "sync-tablet-a.db"
        const val FILE_B = "sync-tablet-b.db"
    }
}
