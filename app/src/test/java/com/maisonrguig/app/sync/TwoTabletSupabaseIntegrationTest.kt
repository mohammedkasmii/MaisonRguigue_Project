package com.maisonrguig.app.sync

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.maisonrguig.app.data.LocalRecordStore
import com.maisonrguig.app.data.StaffSession
import com.maisonrguig.app.data.TestFixtures
import com.maisonrguig.app.data.UnlockResult
import com.maisonrguig.app.data.local.AppDatabase
import io.github.jan.supabase.auth.MemorySessionManager
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The milestone proof against a REAL local Supabase stack (Auth + REST + the SQL functions):
 * tablet A takes an order offline, restarts, reconnects and uploads it; tablet B receives it once,
 * with its reference and the people who took and assigned it.
 *
 * Runs only when Backend CI (or a developer) provides the stack and two enrolled tablet accounts:
 * MAISONRGUIG_IT_SUPABASE_URL, MAISONRGUIG_IT_SUPABASE_KEY, and MAISONRGUIG_IT_TABLET_A/B (counter) and _P (production, PAT) as
 * "email:password" (supabase/scripts/dev_tablets.py enroll ... --credentials-only). Otherwise it is
 * skipped, so Android CI needs no backend.
 */
@RunWith(AndroidJUnit4::class)
class TwoTabletSupabaseIntegrationTest {
    private lateinit var context: Context
    private val opened = mutableListOf<AppDatabase>()

    private val url = System.getenv("MAISONRGUIG_IT_SUPABASE_URL").orEmpty()
    private val key = System.getenv("MAISONRGUIG_IT_SUPABASE_KEY").orEmpty()
    private val tabletA = System.getenv("MAISONRGUIG_IT_TABLET_A").orEmpty()
    private val tabletB = System.getenv("MAISONRGUIG_IT_TABLET_B").orEmpty()
    private val tabletP = System.getenv("MAISONRGUIG_IT_TABLET_P").orEmpty()

    @Before
    fun setUp() {
        assumeTrue("Local Supabase stack not provided", listOf(url, key, tabletA, tabletB, tabletP).all { it.isNotBlank() })
        context = ApplicationProvider.getApplicationContext()
        listOf(FILE_A, FILE_B, FILE_P).forEach(context::deleteDatabase)
    }

    @After
    fun tearDown() {
        opened.forEach { it.close() }
        if (::context.isInitialized) listOf(FILE_A, FILE_B, FILE_P).forEach(context::deleteDatabase)
    }

    /** Lets the test cut tablet A's connection without touching the real server. */
    private class Switchable(private val real: RemoteApi) : RemoteApi by real {
        var offline = false

        override suspend fun submit(command: OutgoingCommand): SubmitResult =
            if (offline) SubmitResult.RetryLater(OFFLINE) else real.submit(command)

        override suspend fun pullDirectory(): DirectoryDto = if (offline) throw RemoteProblem(OFFLINE) else real.pullDirectory()

        override suspend fun pullChanges(afterSeq: Long, limit: Int): ChangesDto =
            if (offline) throw RemoteProblem(OFFLINE) else real.pullChanges(afterSeq, limit)
    }

    private class Tablet(val db: AppDatabase, val api: RemoteApi) {
        val store = LocalRecordStore(db)
        val engine = SyncEngine(db, store, api)
    }

    private fun open(file: String, api: RemoteApi) = Tablet(AppDatabase.open(context, file).also { opened += it }, api)

    private fun realApi() = SupabaseRemoteApi(url, key, MemorySessionManager())

    private fun credentials(value: String) = value.substringBefore(':') to value.substringAfter(':')

    @Test
    fun offlineOrderFromTabletAReachesTabletBOnceWithItsPeople() =
        runBlocking {
            val apiA = Switchable(realApi())
            val firstRun = open(FILE_A, apiA)
            val (emailA, passwordA) = credentials(tabletA)
            val codeA = firstRun.engine.enroll(emailA, passwordA)

            // The fictional caissier from supabase/seed.sql signs in with development PIN 333333,
            // checked offline against the hash the server sent.
            val session = StaffSession(firstRun.db.directoryDao())
            val caissier = session.unlock(TestFixtures.ACTOR_ID, "333333")
            assertTrue("caissier PIN accepted", caissier is UnlockResult.Unlocked)

            apiA.offline = true
            val saved = firstRun.store.createOrder(TestFixtures.order(), TestFixtures.ACTOR_ID)
            assertEquals(OFFLINE, firstRun.engine.syncOnce().problem)
            assertEquals(SyncStatus.LOCAL_PENDING, firstRun.store.observeOrders().first().single().syncStatus)

            firstRun.db.close()
            opened.remove(firstRun.db)
            val restarted = open(FILE_A, apiA)
            apiA.offline = false
            val upload = restarted.engine.syncOnce()
            assertTrue("upload completed: ${upload.problem}", upload.completed)
            assertEquals(1, upload.accepted)
            assertEquals(SyncStatus.SYNCED, restarted.store.observeOrders().first().single { it.id == saved.id }.syncStatus)

            // A lost response is harmless: sending the same command again returns the recorded result.
            val row = restarted.db.outboxDao().byCommandId(saved.commandId)!!
            val replay =
                apiA.submit(OutgoingCommand(row.commandId, row.commandType, row.payloadJson, row.payloadSha256, null))
            assertEquals(SubmitResult.Accepted(saved.reference), replay)

            val b = open(FILE_B, realApi())
            val (emailB, passwordB) = credentials(tabletB)
            b.engine.enroll(emailB, passwordB)
            assertTrue(b.engine.syncOnce().completed)
            assertTrue(b.engine.syncOnce().completed)

            val copies = b.store.observeOrders().first().filter { it.reference == saved.reference }
            assertEquals("tablet B has the order exactly once", 1, copies.size)
            assertEquals(codeA, copies.single().tabletCode)
            assertEquals("Karim Exemple (caissier)", copies.single().takenByName)
            assertEquals(SyncStatus.SYNCED, copies.single().syncStatus)
            val lines = b.db.localRecordDao().orderLines(saved.id)
            assertEquals(2, lines.size)
            assertTrue("each article keeps who assigned it", lines.all { it.assignedByStaffId == TestFixtures.ACTOR_ID })
            assertEquals(listOf("PAT", "VIE"), lines.map { it.teamCode })
        }

    @Test
    fun productionTabletReceivesOnlyItsTeamsWork() =
        runBlocking {
            val a = open(FILE_A, realApi())
            val (emailA, passwordA) = credentials(tabletA)
            a.engine.enroll(emailA, passwordA)
            val saved = a.store.createOrder(TestFixtures.order(), TestFixtures.ACTOR_ID)
            assertTrue(a.engine.syncOnce().completed)

            // Production tablet enrolled for team PAT only (dev_tablets.py enroll IP production --teams PAT).
            val p = open(FILE_P, realApi())
            val (emailP, passwordP) = credentials(tabletP)
            p.engine.enroll(emailP, passwordP)
            assertTrue(p.engine.syncOnce().completed)
            assertTrue(p.engine.syncOnce().completed)

            val mine = p.db.workItemDao().all().filter { it.sourceReference == saved.reference }
            assertEquals("exactly one work item for this order (the PAT article)", 1, mine.size)
            assertEquals("PAT", mine.single().teamCode)
            assertEquals("Gâteau d'anniversaire (fictif)", mine.single().articleName)
            assertEquals("a_faire", mine.single().status)
            assertTrue("no team other than PAT", p.db.workItemDao().all().all { it.teamCode == "PAT" })
            assertTrue("no orders with customer or price data", p.store.observeOrders().first().isEmpty())
            assertTrue(p.db.syncStateDao().get()!!.lastPulledSeq >= mine.single().serverSeq)
        }

    @Test
    fun refusedOrderIsVisibleOnTheTablet() =
        runBlocking {
            val a = open(FILE_A, realApi())
            val (email, password) = credentials(tabletA)
            a.engine.enroll(email, password)
            // Fictional production employee from seed.sql: may not take orders.
            val refused = a.store.createOrder(TestFixtures.order("Client Refusé"), "10000000-0000-4000-8000-000000000004")

            val outcome = a.engine.syncOnce()
            assertTrue(outcome.completed)
            assertEquals(1, outcome.rejected)
            val command = a.db.outboxDao().byCommandId(refused.commandId)!!
            assertEquals("REJECTED", command.status)
            assertEquals("ACTOR_NOT_PERMITTED", command.lastErrorCode)
            val listed = a.store.observeOrders().first().single { it.id == refused.id }
            assertEquals(SyncStatus.NEEDS_ATTENTION, listed.syncStatus)
            assertTrue(listed.problem!!.isNotBlank())
        }

    private companion object {
        const val FILE_A = "it-tablet-a.db"
        const val FILE_B = "it-tablet-b.db"
        const val FILE_P = "it-tablet-p.db"
        const val OFFLINE = "Pas de connexion (simulée)."
    }
}
