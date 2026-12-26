package com.maisonrguig.app.orders

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class OrderRepositoryTest {
    private val clock = TestClock()
    private val database = memoryDatabase()
    private val repository = OrderRepository(database, clock::clock)

    @After fun close() = database.close()

    private suspend fun refused(message: String, block: suspend () -> Unit) {
        try {
            block()
        } catch (e: UserMessageException) {
            assertEquals(message, e.message)
            return
        }
        fail("Expected: $message")
    }

    private suspend fun cafe(name: String = "Café Atlas"): Long =
        repository.saveCafe(null, name, "0600000051", "30 croissants", "200")

    // ---- Individual orders ----

    @Test
    fun firstOrderCreatesTheCustomerAndKeepsTheText() = runBlocking {
        val saved = repository.createIndividual(SALMA, draft(), null, "a")
        assertEquals(1L, saved.id)
        assertEquals("1 fraisier pour 8 personnes\n12 briouates", saved.contenu)
        assertEquals(27550L, saved.prixCentimes)
        assertEquals(OrderStatus.EN_ATTENTE, saved.statut)
        assertEquals(clock.instant.toEpochMilli(), saved.createdAt)
        assertEquals(saved, repository.order(1))
        val client = repository.client(saved.clientId!!)
        assertEquals("Alaoui Salma", client.fullName)
        assertEquals(1, repository.searchClients("salma", 10).first().single().nombreCommandes)
    }

    @Test
    fun aKnownNumberMustBeSelectedNotDuplicated() = runBlocking {
        val first = repository.createIndividual(SALMA, draft(), null, "a")
        refused(Messages.PHONE_KNOWN) {
            repository.createIndividual(ContactInput("Autre", "Nom", "+212 600 000 001"), draft(), null, "b")
        }
        val second = repository.createIndividual(ContactInput(), draft(prix = "10"), first.clientId, "c")
        assertEquals(first.clientId, second.clientId)
        assertEquals("Alaoui", second.nom)
        assertEquals(2, repository.clientOrders(first.clientId!!).size)
        assertEquals(1, repository.exportAll().clients.size)
    }

    @Test
    fun savingTheSameFormTwiceKeepsOneOrder() = runBlocking {
        val first = repository.createIndividual(SALMA, draft(), null, "same-form")
        val again = repository.createIndividual(SALMA, draft(), null, "same-form")
        assertEquals(first, again)
        val cafe = cafe()
        assertEquals(repository.createExtra(cafe, "x", "1", "e").id, repository.createExtra(cafe, "x", "1", "e").id)
        assertEquals(2, repository.exportAll().orders.size)
    }

    @Test
    fun invalidOrdersSaveNothingNotEvenTheCustomer() = runBlocking {
        refused(Messages.CONTENT) { repository.createIndividual(SALMA, draft(contenu = " \n"), null, "a") }
        refused(Messages.PRICE) { repository.createIndividual(SALMA, draft(prix = "-3"), null, "a") }
        refused(Messages.PAST_DATE) { repository.createIndividual(SALMA, draft(date = DAY.minusDays(1)), null, "a") }
        refused(Messages.PHONE_INVALID) { repository.createIndividual(SALMA.copy(telephone = "12"), draft(), null, "a") }
        assertEquals(false, repository.hasData())
    }

    // ---- Collection ----

    @Test
    fun anOverdueOrderStaysUncollectedUntilStaffConfirm() = runBlocking {
        val saved = repository.createIndividual(SALMA, draft(), null, "a")
        clock.now = DAY.plusDays(40).atTime(0, 1)
        val later = repository.order(saved.id)
        assertEquals(OrderStatus.EN_ATTENTE, later.statut)
        assertTrue(later.isOverdue(repository.today()))
        assertEquals(1, repository.countOverdue(repository.today()).first())

        val collected = repository.markCollected(saved.id)
        assertEquals(OrderStatus.RECUPEREE, collected.statut)
        val time = collected.recupereeAt
        assertEquals(clock.instant.toEpochMilli(), time)
        clock.now = clock.now.plusHours(1)
        assertEquals("a second tap keeps the first time", time, repository.markCollected(saved.id).recupereeAt)
        assertEquals(0, repository.countOverdue(repository.today()).first())
    }

    @Test
    fun anOrderDueTodayIsNotOverdue() = runBlocking {
        repository.createIndividual(SALMA, draft(), null, "a")
        clock.now = DAY.atTime(23, 59)
        assertEquals(0, repository.countOverdue(repository.today()).first())
    }

    @Test
    fun cancellationAndCollectionExcludeEachOtherAndCanBeCorrected() = runBlocking {
        val id = repository.createIndividual(SALMA, draft(), null, "a").id
        assertEquals(OrderStatus.ANNULEE, repository.cancel(id).statut)
        refused("Cette commande est annulée. Remettez-la d’abord en attente.") { repository.markCollected(id) }
        val edited = repository.updateOrder(id, SALMA, draft(prix = "300", date = DAY.plusDays(2)))
        assertEquals("editing keeps the cancellation", OrderStatus.ANNULEE, edited.statut)
        val reopened = repository.reopen(id)
        assertEquals(OrderStatus.EN_ATTENTE, reopened.statut)
        assertNull(reopened.annuleeAt)
        repository.markCollected(id)
        refused("Cette commande est déjà récupérée. Remettez-la d’abord en attente.") { repository.cancel(id) }
        assertNull(repository.reopen(id).recupereeAt)
    }

    // ---- Editing and deletion ----

    @Test
    fun editingKeepsNumberCreationAndDirectoryEntry() = runBlocking {
        val saved = repository.createIndividual(SALMA, draft(), null, "a")
        clock.now = clock.now.plusHours(2)
        val edited = repository.updateOrder(saved.id, SALMA.copy(nom = "Alaoui-Test"), draft("Autre", "12"))
        assertEquals(saved.id, edited.id)
        assertEquals(saved.createdAt, edited.createdAt)
        assertNotEquals(saved.updatedAt, edited.updatedAt)
        assertEquals("Alaoui", repository.client(saved.clientId!!).nom)
        repository.updateClient(saved.clientId!!, ContactInput("Nouveau", "Nom", "0699999999"))
        assertEquals("old tickets keep their name", "Alaoui-Test", repository.order(saved.id).nom)
    }

    @Test
    fun aDeletedNumberIsNeverGivenAgain() = runBlocking {
        val first = repository.createIndividual(SALMA, draft(), null, "a")
        repository.deleteOrder(first.id)
        assertEquals("the customer stays", 1, repository.exportAll().clients.size)
        val next = repository.createIndividual(ContactInput(), draft(), first.clientId, "b")
        assertEquals(first.id + 1, next.id)
        refused(Messages.NOT_FOUND) { repository.deleteOrder(first.id) }
    }

    @Test
    fun deletingACustomerDeletesOnlyTheirOrders() = runBlocking {
        val salma = repository.createIndividual(SALMA, draft(), null, "a")
        repository.createIndividual(ContactInput(), draft(), salma.clientId, "b")
        val other = repository.createIndividual(ContactInput("Tazi", "Inès", "0600000002"), draft(), null, "c")
        repository.deleteClient(salma.clientId!!)
        assertEquals(listOf(other.id), repository.exportAll().orders.map { it.id })
    }

    // ---- Cafés ----

    @Test
    fun aBatchCreatesOnlyMissingUsualOrders() = runBlocking {
        val cafes = listOf(cafe("Café Atlas"), cafe("Café Jardin"), cafe("Café Oasis"))
        repository.createUsual(DAY, listOf(UsualOrderInput(cafes[0], "50 croissants", "300")))
        val entries = cafes.map { UsualOrderInput(it, "30 croissants", "200") }
        assertEquals(cafes.drop(1), repository.createUsual(DAY, entries).map { it.cafeId })
        assertEquals(emptyList<Order>(), repository.createUsual(DAY, entries))
        assertEquals("tomorrow is separate", 3, repository.createUsual(DAY.plusDays(1), entries).size)
        assertEquals("50 croissants", repository.ordersOn(DAY).single { it.cafeId == cafes[0] }.contenu)
        assertEquals("the template is unchanged", "30 croissants", database.cafes().byId(cafes[0])!!.commandeHabituelle)
    }

    @Test
    fun oneInvalidEntryCancelsTheWholeBatch() = runBlocking {
        val cafes = listOf(cafe("Café Atlas"), cafe("Café Jardin"))
        repository.setCafeActive(cafes[1], false)
        refused(Messages.CAFE_REMOVED) { repository.createUsual(DAY, cafes.map { UsualOrderInput(it, "x", "1") }) }
        assertEquals(0, repository.ordersOn(DAY).size)
    }

    @Test
    fun theDatabaseItselfRefusesASecondUsualOrder() = runBlocking {
        val cafe = cafe()
        val saved = repository.createUsual(DAY, listOf(UsualOrderInput(cafe, "x", "1"))).single()
        val copy = saved.copy(id = 0)
        assertTrue(runCatching { database.orders().insert(copy) }.isFailure)
        assertTrue(runCatching { database.orders().insert(copy.copy(cleHabituelle = null)) }.isSuccess)
    }

    @Test
    fun extraOrdersAreUnlimitedAndAlwaysForToday() = runBlocking {
        val cafe = cafe()
        val first = repository.createExtra(cafe, "10 brioches", "55", "a")
        repository.createExtra(cafe, "10 brioches", "55", "b")
        repository.createUsual(DAY, listOf(UsualOrderInput(cafe, "30 croissants", "200")))
        assertEquals(3, repository.ordersOn(DAY).size)
        refused(Messages.EXTRA_DATE) {
            repository.updateOrder(first.id, ContactInput("Café Atlas", "", "0600000051"), draft(date = DAY.plusDays(1)))
        }
    }

    @Test
    fun movingAUsualOrderOntoAnotherIsRefused() = runBlocking {
        val cafe = cafe()
        val contact = ContactInput("Café Atlas", "", "0600000051")
        val entry = listOf(UsualOrderInput(cafe, "x", "1"))
        val today = repository.createUsual(DAY, entry).single()
        repository.createUsual(DAY.plusDays(1), entry)
        refused(Messages.USUAL_EXISTS) { repository.updateOrder(today.id, contact, draft(date = DAY.plusDays(1))) }
        repository.updateOrder(today.id, contact, draft(date = DAY.plusDays(2)))
        assertEquals("the freed day can be used again", 1, repository.createUsual(DAY, entry).size)
    }

    @Test
    fun aRemovedCafeKeepsItsHistoryAndCanComeBack() = runBlocking {
        val cafe = cafe()
        repository.createExtra(cafe, "x", "1", "a")
        repository.setCafeActive(cafe, false)
        assertEquals(0, repository.observeActiveCafes().first().size)
        assertEquals(1, repository.cafePeriod(cafe, DAY, DAY).orders.size)
        refused(Messages.CAFE_REMOVED) { repository.createExtra(cafe, "x", "1", "b") }
        repository.setCafeActive(cafe, true)
        assertEquals(1, repository.observeActiveCafes().first().size)
    }

    @Test
    fun aPeriodIncludesItsBoundsAndNothingElse() = runBlocking {
        val cafe = cafe("Café Atlas")
        val other = cafe("Café Jardin")
        clock.now = DAY.minusDays(3).atTime(9, 0)
        repository.createExtra(cafe, "avant", "1000", "0")
        clock.now = DAY.minusDays(2).atTime(9, 0)
        repository.createExtra(cafe, "a", "200", "1")
        repository.createExtra(other, "autre", "999", "2")
        clock.now = DAY.atTime(9, 0)
        val cancelled = repository.createExtra(cafe, "b", "50", "3")
        repository.createExtra(cafe, "c", "125,25", "4")
        repository.cancel(cancelled.id)
        val period = repository.cafePeriod(cafe, DAY.minusDays(2), DAY)
        assertEquals(listOf("a", "b", "c"), period.orders.map { it.contenu })
        assertEquals(32525L, period.totalCentimes)
        assertEquals(period.orders, repository.observeCafeOrders(cafe, DAY.minusDays(2), DAY).first())
        assertEquals(0L, repository.cafePeriod(other, DAY, DAY).totalCentimes)
        refused("La date de début doit précéder ou égaler la date de fin.") { repository.cafePeriod(cafe, DAY, DAY.minusDays(1)) }
    }

    // ---- Search ----

    @Test
    fun historyFindsIndividualsByNamePhoneOrNumber() = runBlocking {
        val salma = repository.createIndividual(SALMA, draft(), null, "a")
        repository.createIndividual(ContactInput("Tazi", "Inès", "0600000002"), draft(), null, "b")
        repository.createExtra(cafe("Café Salma"), "x", "1", "c")
        suspend fun find(term: String) = repository.searchIndividuals(term, 50).first().map { it.id }
        assertEquals(listOf(salma.id), find("SALMA alaoui"))
        assertEquals(listOf(salma.id), find("alaoui sal"))
        assertEquals(listOf(salma.id), find("+212 600000001"))
        assertEquals(listOf(salma.id), find("#1"))
        assertEquals(listOf(2L), find("ines"))
        assertEquals(emptyList<Long>(), find("9999999999"))
        assertEquals(emptyList<Long>(), find("%"))
        assertEquals("cafés are not in this history", listOf(2L, 1L), find(""))
        assertEquals("one line when limited", 1, repository.searchIndividuals("", 1).first().size)
    }

    @Test
    fun suggestionsStartAtTheFourthDigit() = runBlocking {
        repository.createIndividual(SALMA, draft(), null, "a")
        assertEquals(0, repository.suggestClients("060").first().size)
        assertEquals("Alaoui", repository.suggestClients("06 00").first().single().nom)
    }

    // ---- Storage ----

    @Test
    fun dataSurvivesClosingTheApp() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val name = "restart-test.db"
        val first = MaisonDatabase.open(context, name)
        val saved = OrderRepository(first, clock::clock).createIndividual(SALMA, draft(), null, "a")
        first.close()
        val second = MaisonDatabase.open(context, name)
        assertEquals(saved, OrderRepository(second, clock::clock).order(saved.id))
        second.close()
        context.deleteDatabase(name)
        Unit
    }
}
