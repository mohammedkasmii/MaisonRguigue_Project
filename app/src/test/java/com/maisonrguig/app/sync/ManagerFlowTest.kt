package com.maisonrguig.app.sync

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.maisonrguig.app.data.LocalRecordStore
import com.maisonrguig.app.data.ManagerActions
import com.maisonrguig.app.data.TestFixtures
import com.maisonrguig.app.data.local.AppDatabase
import com.maisonrguig.app.data.local.OnlineActionState
import com.maisonrguig.app.data.local.OrderLifecycle
import com.maisonrguig.app.data.local.WorkStatus
import com.maisonrguig.app.domain.ValidCatalogueItem
import com.maisonrguig.app.domain.ValidOrder
import com.maisonrguig.app.domain.ValidOrderLine
import com.maisonrguig.app.ui.Dashboard
import com.maisonrguig.app.ui.REFRESH_PENDING_TITLE
import com.maisonrguig.app.ui.Readiness
import com.maisonrguig.app.ui.actionFeedback
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.time.LocalDate
import java.time.LocalTime

/**
 * The manager demo end to end on real Room databases and the in-memory server: catalogue, order
 * with catalogue and manual articles, work completion, collection, history, the online-only rules,
 * and "accepted by the server, tablet not updated yet". Fictional data only.
 */
@RunWith(AndroidJUnit4::class)
class ManagerFlowTest {
    private lateinit var context: Context
    private val backend = FakeBackend()
    private val counterA = backend.enroll("A")
    private val production = backend.enroll("P", kind = "production", teams = listOf("PAT"))
    private val opened = mutableListOf<AppDatabase>()

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        listOf(FILE_A, FILE_P).forEach(context::deleteDatabase)
    }

    @After
    fun tearDown() {
        opened.forEach { it.close() }
        listOf(FILE_A, FILE_P).forEach(context::deleteDatabase)
    }

    private class Tablet(val db: AppDatabase, val api: FakeRemoteApi) {
        val store = LocalRecordStore(db, clock = TestFixtures.fixedClock)
        val engine = SyncEngine(db, store, api, TestFixtures.fixedClock)
        val actions = ManagerActions(db, store, engine, TestFixtures.fixedClock)
    }

    private fun open(file: String, api: FakeRemoteApi): Tablet = Tablet(AppDatabase.open(context, file).also { opened += it }, api)

    private suspend fun enrolled(file: String, tablet: FakeBackend.Tablet): Tablet =
        open(file, backend.api()).also { it.engine.enroll(tablet.email, tablet.password) }

    /** The app is killed and started again: same database file and signed-in session. */
    private fun restart(tablet: Tablet, file: String): Tablet {
        tablet.db.close()
        opened.remove(tablet.db)
        return open(file, tablet.api)
    }

    private val tarte =
        ValidCatalogueItem(
            name = "Tarte aux fraises (fictif)",
            category = "Pâtisserie",
            unit = "pièce",
            suggestedUnitPriceCentimes = 12_000,
            defaultTeamCode = "PAT",
            active = true,
        )

    /** One catalogue article at an agreed price below the suggestion, and one manual article. */
    private fun twoArticleOrder(catalogueItemId: String) =
        ValidOrder(
            customerName = "Client Fictif",
            customerPhone = "0600000000",
            pickupDate = LocalDate.of(2026, 12, 21),
            pickupTime = LocalTime.of(17, 0),
            description = null,
            lines =
                listOf(
                    ValidOrderLine("Tarte aux fraises (fictif)", 2_000, "pièce", 11_000, 22_000, "Sans gluten", "PAT", catalogueItemId = catalogueItemId),
                    ValidOrderLine("Plateau de dégustation (fictif)", 1_000, "plateau", 9_000, 9_000, null, "VIE"),
                ),
        )

    private suspend fun addTarte(a: Tablet): String {
        assertEquals(OnlineResult.Done, a.actions.saveCatalogueItem(null, tarte, FakeBackend.MANAGER))
        return a.db.catalogueDao().all().single().id
    }

    private fun refused(result: OnlineResult): String = (result as OnlineResult.Refused).code

    @Test
    fun catalogueChangesNeverChangeAnExistingOrder() =
        runBlocking {
            val a = enrolled(FILE_A, counterA)
            val itemId = addTarte(a)
            val stored = a.db.catalogueDao().byId(itemId)!!
            assertEquals(12_000L, stored.suggestedUnitPriceCentimes)
            assertEquals(1, stored.revision)

            val saved = a.store.createOrder(twoArticleOrder(itemId), FakeBackend.CAISSIER)
            assertTrue(a.engine.syncOnce().completed)

            // The manager raises the suggested price and renames the article afterwards.
            val raised = tarte.copy(name = "Tarte aux fraises XL (fictif)", suggestedUnitPriceCentimes = 15_000)
            assertEquals(OnlineResult.Done, a.actions.saveCatalogueItem(stored, raised, FakeBackend.MANAGER))
            assertEquals(15_000L, a.db.catalogueDao().byId(itemId)!!.suggestedUnitPriceCentimes)
            assertEquals(2, a.db.catalogueDao().byId(itemId)!!.revision)

            // Both the tablet's copy and the server keep the agreed name and price.
            val lines = a.db.localRecordDao().orderLines(saved.id)
            assertEquals("Tarte aux fraises (fictif)", lines[0].articleName)
            assertEquals(11_000L, lines[0].unitPriceCentimes)
            assertEquals(itemId, lines[0].catalogueItemId)
            assertNull("A manual article stays out of the catalogue", lines[1].catalogueItemId)
            assertEquals(31_000L, a.db.localRecordDao().order(saved.id)!!.totalCentimes)
            val remote = backend.orders.single().lines
            assertEquals(listOf(11_000L, 9_000L), remote.map { it.unitPriceCentimes })
            assertEquals(1, backend.catalogue.size)

            // An edit based on a stale revision is refused rather than overwriting the newer one.
            val stale = a.actions.saveCatalogueItem(stored, tarte.copy(suggestedUnitPriceCentimes = 1), FakeBackend.MANAGER)
            assertEquals("CATALOGUE_CONFLICT", refused(stale))
            assertTrue("refused actions are not kept", a.db.onlineActionDao().all().isEmpty())
        }

    @Test
    fun workCompletionThenCollectionWithHistory() =
        runBlocking {
            val a = enrolled(FILE_A, counterA)
            val itemId = addTarte(a)
            val saved = a.store.createOrder(twoArticleOrder(itemId), FakeBackend.CAISSIER)
            a.engine.syncOnce()
            suspend fun order() = a.store.observeOrders().first().single()
            assertEquals(Readiness.IN_PRODUCTION, Dashboard.readiness(order()))
            assertEquals(2, order().assignedCount)

            // Collection waits for production, unless the manager gives a reason.
            assertEquals("WORK_NOT_COMPLETE", refused(a.actions.collect(saved.id, null, FakeBackend.MANAGER)))

            val lineIds = a.db.localRecordDao().orderLines(saved.id).map { it.id }
            for (lineId in lineIds) {
                assertEquals(OnlineResult.Done, a.actions.completeWork(WorkSourceTypes.ORDER_ITEM, lineId, FakeBackend.MANAGER))
            }
            assertEquals("WORK_ALREADY_DONE", refused(a.actions.completeWork(WorkSourceTypes.ORDER_ITEM, lineIds[0], FakeBackend.MANAGER)))
            assertEquals(Readiness.READY, Dashboard.readiness(order()))
            val detail = a.store.observeOrderDetail(saved.id).first()!!
            assertTrue(detail.lines.all { it.workStatus == WorkStatus.SERVER_DONE })
            assertEquals("Nadia Exemple", detail.lines[0].workCompletedByName)
            assertEquals("Karim Exemple", detail.takenByName)
            assertEquals("Karim Exemple", detail.lines[0].assignedByName)

            // Collection is a separate step, recorded with the manager and the tablet.
            assertEquals(OnlineResult.Done, a.actions.collect(saved.id, null, FakeBackend.MANAGER))
            val collected = a.store.observeOrderDetail(saved.id).first()!!
            assertEquals(OrderLifecycle.RECUPEREE, collected.order.lifecycleState)
            assertEquals("Nadia Exemple", collected.collectedByName)
            assertNull(collected.order.collectionOverrideReason)
            assertEquals(TestFixtures.fixedClock.millis(), collected.order.collectedAtEpochMs)
            assertTrue(a.db.onlineActionDao().all().isEmpty())

            val history = a.engine.orderHistory(saved.id, FakeBackend.MANAGER) as HistoryResult.Events
            assertEquals(listOf("order_created", "work_completed", "work_completed", "order_collected"), history.events.map { it.eventType })
            assertTrue(history.events.all { it.actorAttribution == "tablet_reported" && it.tabletCode == "A" })
            assertTrue(a.engine.orderHistory(saved.id, FakeBackend.CAISSIER) is HistoryResult.Refused)
        }

    @Test
    fun overrideReasonIsRecordedWhenWorkIsUnfinished() =
        runBlocking {
            val a = enrolled(FILE_A, counterA)
            val saved = a.store.createOrder(TestFixtures.order(), FakeBackend.CAISSIER)
            a.engine.syncOnce()
            assertEquals(OnlineResult.Done, a.actions.collect(saved.id, "  Client pressé, gâteau remis tel quel  ", FakeBackend.MANAGER))
            val stored = a.db.localRecordDao().order(saved.id)!!
            assertEquals(OrderLifecycle.RECUPEREE, stored.lifecycleState)
            assertEquals("Client pressé, gâteau remis tel quel", stored.collectionOverrideReason)
        }

    @Test
    fun caissierCanOrderButCannotCollectCompleteOrEditTheCatalogue() =
        runBlocking {
            val a = enrolled(FILE_A, counterA)
            val saved = a.store.createOrder(TestFixtures.order(), FakeBackend.CAISSIER)
            a.engine.syncOnce()
            val lineId = a.db.localRecordDao().orderLines(saved.id).first().id
            assertEquals("ACTOR_NOT_PERMITTED", refused(a.actions.collect(saved.id, "raison", FakeBackend.CAISSIER)))
            assertEquals("ACTOR_NOT_PERMITTED", refused(a.actions.completeWork(WorkSourceTypes.ORDER_ITEM, lineId, FakeBackend.CAISSIER)))
            assertEquals("ACTOR_NOT_PERMITTED", refused(a.actions.saveCatalogueItem(null, tarte, FakeBackend.CAISSIER)))
            assertEquals(OrderLifecycle.CONFIRMEE, a.db.localRecordDao().order(saved.id)!!.lifecycleState)
            assertTrue(backend.catalogue.isEmpty())
        }

    @Test
    fun withoutConnectionActionsSaySoAndTheSameCommandIsReplayedOnce() =
        runBlocking {
            var a = enrolled(FILE_A, counterA)
            val saved = a.store.createOrder(TestFixtures.order(), FakeBackend.CAISSIER)
            a.engine.syncOnce()

            backend.offline = true
            assertTrue(a.actions.collect(saved.id, "Remise anticipée", FakeBackend.MANAGER) is OnlineResult.NeedsConnection)
            assertEquals(OrderLifecycle.CONFIRMEE, a.db.localRecordDao().order(saved.id)!!.lifecycleState)
            val prepared = a.db.onlineActionDao().all().single()
            assertEquals(OnlineActionState.PREPARED, prepared.state)

            // Back online, the server applies it but the answer is lost: the tablet still says "retry".
            backend.offline = false
            backend.loseNextResponse = true
            assertTrue(a.actions.collect(saved.id, "Remise anticipée", FakeBackend.MANAGER) is OnlineResult.NeedsConnection)

            // Even after a restart, the retry sends the SAME command, which the server replays
            // instead of refusing it as already collected.
            a = restart(a, FILE_A)
            assertEquals(prepared.commandId, a.db.onlineActionDao().all().single().commandId)
            assertEquals(OnlineResult.Done, a.actions.collect(saved.id, "Remise anticipée", FakeBackend.MANAGER))
            assertEquals(OrderLifecycle.RECUPEREE, a.db.localRecordDao().order(saved.id)!!.lifecycleState)
            assertEquals(1, backend.processedCommands(CommandTypes.COLLECT_ORDER))
            assertEquals(1, backend.events.count { it.second.eventType == "order_collected" })
            assertTrue(a.db.onlineActionDao().all().isEmpty())

            // Order creation still works offline and is sent later.
            backend.offline = true
            val offline = a.store.createOrder(TestFixtures.order("Client Hors Ligne"), FakeBackend.CAISSIER)
            assertEquals(SyncStatus.LOCAL_PENDING, a.store.observeOrderDetail(offline.id).first()!!.syncStatus)
            backend.offline = false
            assertEquals(1, a.engine.syncOnce().accepted)
            assertEquals(SyncStatus.SYNCED, a.store.observeOrderDetail(offline.id).first()!!.syncStatus)
        }

    @Test
    fun collectionAcceptedButNotDownloadedIsShownAsPendingUntilTheNextSync() =
        runBlocking {
            var a = enrolled(FILE_A, counterA)
            val saved = a.store.createOrder(TestFixtures.order(), FakeBackend.CAISSIER)
            a.engine.syncOnce()

            // 1. The server accepts the collection, then the download right after it fails.
            backend.failPulls = true
            val result = a.actions.collect(saved.id, "Client pressé", FakeBackend.MANAGER)
            assertTrue(result is OnlineResult.AcceptedRefreshPending)

            // 2. The screen says it is on the server but not on this tablet, and never claims success.
            val feedback = actionFeedback(result, "Commande marquée « Récupérée ».")
            assertFalse(feedback.isError)
            assertEquals(REFRESH_PENDING_TITLE, feedback.messages.first())
            assertFalse(feedback.messages.any { it.contains("marquée « Récupérée »") })
            val detail = a.store.observeOrderDetail(saved.id).first()!!
            assertEquals("the tablet still holds the old state", OrderLifecycle.CONFIRMEE, detail.order.lifecycleState)
            assertTrue(detail.collectionPendingRefresh)
            assertTrue(a.store.observeOrders().first().single().refreshPending)

            // A second tap, even with another reason, sends nothing.
            val submitted = backend.submitCalls
            assertTrue(a.actions.collect(saved.id, "Client pressé", FakeBackend.MANAGER) is OnlineResult.AcceptedRefreshPending)
            assertTrue(a.actions.collect(saved.id, "Autre raison", FakeBackend.MANAGER) is OnlineResult.AcceptedRefreshPending)
            assertEquals(submitted, backend.submitCalls)

            // Still blocked after a restart while downloads keep failing.
            a = restart(a, FILE_A)
            assertTrue(a.store.observeOrderDetail(saved.id).first()!!.collectionPendingRefresh)
            assertTrue(a.actions.collect(saved.id, null, FakeBackend.MANAGER) is OnlineResult.AcceptedRefreshPending)
            assertFalse(a.engine.syncOnce().completed)
            assertTrue(a.store.observeOrderDetail(saved.id).first()!!.collectionPendingRefresh)
            assertEquals(submitted, backend.submitCalls)

            // 3. Connection restored: the next sync updates Room and clears the pending state.
            backend.failPulls = false
            assertTrue(a.engine.syncOnce().completed)
            val updated = a.store.observeOrderDetail(saved.id).first()!!
            assertEquals(OrderLifecycle.RECUPEREE, updated.order.lifecycleState)
            assertEquals("Client pressé", updated.order.collectionOverrideReason)
            assertFalse(updated.collectionPendingRefresh)
            assertFalse(a.store.observeOrders().first().single().refreshPending)
            assertTrue(a.db.onlineActionDao().all().isEmpty())

            // 4. Applied and audited exactly once.
            assertEquals(1, backend.processedCommands(CommandTypes.COLLECT_ORDER))
            assertEquals(1, backend.events.count { it.second.eventType == "order_collected" })
            assertEquals("recuperee", backend.orders.single().lifecycleState)
        }

    @Test
    fun workCompletionAcceptedButNotDownloadedIsShownAsPendingUntilTheNextSync() =
        runBlocking {
            val a = enrolled(FILE_A, counterA)
            val saved = a.store.createOrder(TestFixtures.order(), FakeBackend.CAISSIER)
            val passage = a.store.createPassageRequest(TestFixtures.passage(), FakeBackend.MANAGER)
            a.engine.syncOnce()
            val lineId = a.db.localRecordDao().orderLines(saved.id).first().id

            backend.failPulls = true
            assertTrue(a.actions.completeWork(WorkSourceTypes.ORDER_ITEM, lineId, FakeBackend.MANAGER) is OnlineResult.AcceptedRefreshPending)
            assertTrue(a.actions.completeWork(WorkSourceTypes.PASSAGE, passage.id, FakeBackend.MANAGER) is OnlineResult.AcceptedRefreshPending)

            val line = a.store.observeOrderDetail(saved.id).first()!!.lines.first()
            assertEquals("the tablet still holds the old state", "a_faire", line.workStatus)
            assertTrue(line.completionPendingRefresh)
            assertTrue(a.store.observeOrders().first().single().refreshPending)
            assertTrue(a.store.observePassageRequests().first().single().completionPendingRefresh)
            val submitted = backend.submitCalls
            assertTrue(a.actions.completeWork(WorkSourceTypes.ORDER_ITEM, lineId, FakeBackend.MANAGER) is OnlineResult.AcceptedRefreshPending)
            assertEquals(submitted, backend.submitCalls)

            backend.failPulls = false
            assertTrue(a.engine.syncOnce().completed)
            val after = a.store.observeOrderDetail(saved.id).first()!!.lines.first()
            assertEquals(WorkStatus.SERVER_DONE, after.workStatus)
            assertFalse(after.completionPendingRefresh)
            assertEquals(WorkStatus.SERVER_DONE, a.store.observePassageRequests().first().single().workStatus)
            assertEquals(2, backend.processedCommands(CommandTypes.COMPLETE_WORK))
            assertEquals(1, backend.events.count { it.second.eventType == "work_completed" })
            assertTrue(a.db.onlineActionDao().all().isEmpty())
        }

    @Test
    fun catalogueEditAcceptedButNotDownloadedBlocksAStaleSecondEdit() =
        runBlocking {
            val a = enrolled(FILE_A, counterA)
            val itemId = addTarte(a)
            val stored = a.db.catalogueDao().byId(itemId)!!

            backend.failPulls = true
            val raised = tarte.copy(suggestedUnitPriceCentimes = 13_000)
            assertTrue(a.actions.saveCatalogueItem(stored, raised, FakeBackend.MANAGER) is OnlineResult.AcceptedRefreshPending)
            val brioche = tarte.copy(name = "Brioche (fictif)", suggestedUnitPriceCentimes = 500, defaultTeamCode = "VIE")
            assertTrue(a.actions.saveCatalogueItem(null, brioche, FakeBackend.MANAGER) is OnlineResult.AcceptedRefreshPending)

            // The tablet still has the old price and no brioche; both are listed as waiting.
            assertEquals(12_000L, a.db.catalogueDao().byId(itemId)!!.suggestedUnitPriceCentimes)
            val waiting = a.store.observeCatalogueChangesPendingRefresh().first()
            assertEquals(setOf("Tarte aux fraises (fictif)", "Brioche (fictif)"), waiting.values.toSet())
            assertTrue(itemId in waiting)
            assertNull(a.db.catalogueDao().all().firstOrNull { it.name == "Brioche (fictif)" })

            // An edit from the stale copy is not sent (it would conflict).
            val submitted = backend.submitCalls
            val again = a.actions.saveCatalogueItem(stored, tarte.copy(suggestedUnitPriceCentimes = 14_000), FakeBackend.MANAGER)
            assertTrue(again is OnlineResult.AcceptedRefreshPending)
            assertEquals(submitted, backend.submitCalls)

            backend.failPulls = false
            assertTrue(a.engine.syncOnce().completed)
            assertEquals(13_000L, a.db.catalogueDao().byId(itemId)!!.suggestedUnitPriceCentimes)
            assertEquals(2, a.db.catalogueDao().byId(itemId)!!.revision)
            assertNotNull(a.db.catalogueDao().all().firstOrNull { it.name == "Brioche (fictif)" })
            assertTrue(a.store.observeCatalogueChangesPendingRefresh().first().isEmpty())
            assertEquals(3, backend.processedCommands(CommandTypes.UPSERT_CATALOGUE_ITEM))
            assertEquals(2, backend.catalogue.size)
        }

    @Test
    fun productionTabletNeverReceivesTheCatalogueOrPrices() =
        runBlocking {
            val a = enrolled(FILE_A, counterA)
            val itemId = addTarte(a)
            a.store.createOrder(twoArticleOrder(itemId), FakeBackend.CAISSIER)
            a.engine.syncOnce()

            val p = enrolled(FILE_P, production)
            p.engine.syncOnce()
            assertTrue(p.db.catalogueDao().all().isEmpty())
            assertTrue(p.store.observeOrders().first().isEmpty())
            val work = p.db.workItemDao().all()
            assertEquals(listOf("PAT"), work.map { it.teamCode })
            assertNotNull(work.single().sourceId)
        }

    private companion object {
        const val FILE_A = "manager-flow-a.db"
        const val FILE_P = "manager-flow-p.db"
    }
}
