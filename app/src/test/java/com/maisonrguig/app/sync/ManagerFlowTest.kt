package com.maisonrguig.app.sync

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.maisonrguig.app.data.LocalRecordStore
import com.maisonrguig.app.data.ManagerActions
import com.maisonrguig.app.data.TestFixtures
import com.maisonrguig.app.data.local.AppDatabase
import com.maisonrguig.app.data.local.OrderLifecycle
import com.maisonrguig.app.data.local.WorkStatus
import com.maisonrguig.app.domain.ValidCatalogueItem
import com.maisonrguig.app.domain.ValidOrder
import com.maisonrguig.app.domain.ValidOrderLine
import com.maisonrguig.app.ui.Dashboard
import com.maisonrguig.app.ui.Readiness
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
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
 * with catalogue and manual articles, work completion, collection, history, and the online-only
 * rules. Fictional data only.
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

    private class Tablet(val db: AppDatabase, api: FakeRemoteApi) {
        val store = LocalRecordStore(db, clock = TestFixtures.fixedClock)
        val engine = SyncEngine(db, store, api, TestFixtures.fixedClock)
        val actions = ManagerActions(store, engine, TestFixtures.fixedClock)
    }

    private suspend fun enrolled(file: String, tablet: FakeBackend.Tablet): Tablet =
        Tablet(AppDatabase.open(context, file).also { opened += it }, backend.api()).also { it.engine.enroll(tablet.email, tablet.password) }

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
        val command = a.actions.prepareCatalogueItem(null, tarte, FakeBackend.MANAGER)
        assertEquals(OnlineResult.Done, a.actions.send(command))
        return a.db.catalogueDao().all().single().id
    }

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
            val raise = a.actions.prepareCatalogueItem(stored, tarte.copy(name = "Tarte aux fraises XL (fictif)", suggestedUnitPriceCentimes = 15_000), FakeBackend.MANAGER)
            assertEquals(OnlineResult.Done, a.actions.send(raise))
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
            val stale = a.actions.prepareCatalogueItem(stored, tarte.copy(suggestedUnitPriceCentimes = 1), FakeBackend.MANAGER)
            assertEquals("CATALOGUE_CONFLICT", (a.actions.send(stale) as OnlineResult.Refused).code)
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
            val early = a.actions.prepareCollect(saved.id, null, FakeBackend.MANAGER)
            assertEquals("WORK_NOT_COMPLETE", (a.actions.send(early) as OnlineResult.Refused).code)

            val lineIds = a.db.localRecordDao().orderLines(saved.id).map { it.id }
            for (lineId in lineIds) {
                val done = a.actions.prepareCompleteWork(WorkSourceTypes.ORDER_ITEM, lineId, FakeBackend.MANAGER)
                assertEquals(OnlineResult.Done, a.actions.send(done))
            }
            val again = a.actions.prepareCompleteWork(WorkSourceTypes.ORDER_ITEM, lineIds[0], FakeBackend.MANAGER)
            assertEquals("WORK_ALREADY_DONE", (a.actions.send(again) as OnlineResult.Refused).code)
            assertEquals(Readiness.READY, Dashboard.readiness(order()))
            val detail = a.store.observeOrderDetail(saved.id).first()!!
            assertTrue(detail.lines.all { it.workStatus == WorkStatus.SERVER_DONE })
            assertEquals("Nadia Exemple", detail.lines[0].workCompletedByName)
            assertEquals("Karim Exemple", detail.takenByName)
            assertEquals("Karim Exemple", detail.lines[0].assignedByName)

            // Collection is a separate step, recorded with the manager and the tablet.
            val collect = a.actions.prepareCollect(saved.id, null, FakeBackend.MANAGER)
            assertEquals(OnlineResult.Done, a.actions.send(collect))
            val collected = a.store.observeOrderDetail(saved.id).first()!!
            assertEquals(OrderLifecycle.RECUPEREE, collected.order.lifecycleState)
            assertEquals("Nadia Exemple", collected.collectedByName)
            assertNull(collected.order.collectionOverrideReason)
            assertEquals(TestFixtures.fixedClock.millis(), collected.order.collectedAtEpochMs)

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
            val collect = a.actions.prepareCollect(saved.id, "  Client pressé, gâteau remis tel quel  ", FakeBackend.MANAGER)
            assertEquals(OnlineResult.Done, a.actions.send(collect))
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
            val attempts =
                listOf(
                    a.actions.prepareCollect(saved.id, "raison", FakeBackend.CAISSIER),
                    a.actions.prepareCompleteWork(WorkSourceTypes.ORDER_ITEM, lineId, FakeBackend.CAISSIER),
                    a.actions.prepareCatalogueItem(null, tarte, FakeBackend.CAISSIER),
                )
            for (command in attempts) {
                assertEquals("ACTOR_NOT_PERMITTED", (a.actions.send(command) as OnlineResult.Refused).code)
            }
            assertEquals(OrderLifecycle.CONFIRMEE, a.db.localRecordDao().order(saved.id)!!.lifecycleState)
            assertTrue(backend.catalogue.isEmpty())
        }

    @Test
    fun withoutConnectionActionsSaySoAndTheSameCommandIsReplayedOnce() =
        runBlocking {
            val a = enrolled(FILE_A, counterA)
            val saved = a.store.createOrder(TestFixtures.order(), FakeBackend.CAISSIER)
            a.engine.syncOnce()
            val collect = a.actions.prepareCollect(saved.id, "Remise anticipée", FakeBackend.MANAGER)

            backend.offline = true
            assertTrue(a.actions.send(collect) is OnlineResult.NeedsConnection)
            assertEquals(OrderLifecycle.CONFIRMEE, a.db.localRecordDao().order(saved.id)!!.lifecycleState)

            // Back online, the server applies it but the answer is lost: the tablet still says "retry".
            backend.offline = false
            backend.loseNextResponse = true
            assertTrue(a.actions.send(collect) is OnlineResult.NeedsConnection)

            // The retry sends the same command, which the server replays instead of refusing it as
            // already collected.
            assertEquals(OnlineResult.Done, a.actions.send(collect))
            assertEquals(OrderLifecycle.RECUPEREE, a.db.localRecordDao().order(saved.id)!!.lifecycleState)
            assertEquals(1, backend.events.count { it.second.eventType == "order_collected" })

            // Order creation still works offline and is sent later.
            backend.offline = true
            val offline = a.store.createOrder(TestFixtures.order("Client Hors Ligne"), FakeBackend.CAISSIER)
            assertEquals(SyncStatus.LOCAL_PENDING, a.store.observeOrderDetail(offline.id).first()!!.syncStatus)
            backend.offline = false
            assertEquals(1, a.engine.syncOnce().accepted)
            assertEquals(SyncStatus.SYNCED, a.store.observeOrderDetail(offline.id).first()!!.syncStatus)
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
