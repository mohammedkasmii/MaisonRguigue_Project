package com.maisonrguig.app.tickets

import com.maisonrguig.app.orders.ATLAS
import com.maisonrguig.app.orders.CafePeriod
import com.maisonrguig.app.orders.DAY
import com.maisonrguig.app.orders.OrderStatus
import com.maisonrguig.app.orders.ZONE
import com.maisonrguig.app.orders.extra
import com.maisonrguig.app.orders.order
import com.maisonrguig.app.orders.usual
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TicketsTest {
    @Test
    fun customerTicketHasEverythingTheClientNeeds() {
        assertEquals(
            """
            MAISON RGUIG
            BON CLIENT
            Commande n°42
            Él Alami Ahmed
            Tél. 0612345678
            Enregistrée : 22/12/2026 10:35
            Statut : En attente

            RÉCUPÉRATION : 25/12/2026
            ────────────────
            1 gâteau
            2 éclairs
            ────────────────
            TOTAL : 350,25 DH
            Merci de votre confiance !
            """.trimIndent(),
            orderTickets(order(), ZONE).first().text,
        )
    }

    @Test
    fun laboratoryTicketNeverShowsPriceOrPhone() {
        listOf(order(), usual()).forEach {
            val lab = orderTickets(it, ZONE)[1]
            assertEquals(TicketKind.LABORATOIRE, lab.kind)
            assertFalse(lab.text.contains("DH"))
            assertFalse(lab.text.contains("Tél"))
            assertFalse(lab.text.contains(it.telephone))
            assertTrue(lab.text.contains("1 gâteau\n2 éclairs"))
        }
    }

    @Test
    fun anExtraOrderHasOnlyTheCafeTicket() {
        val ticket = orderTickets(extra(), ZONE).single()
        assertTrue(ticket.text.contains("BON CAFÉ · Supplémentaire"))
        assertTrue(ticket.text.contains("125,25 DH"))
        assertEquals("BON CAFÉ · Habituelle · n°50", orderTickets(usual(), ZONE).first().title)
    }

    @Test
    fun aPastOrderIsPrintedAsWaitingUntilCollected() {
        val past = order(date = DAY.minusDays(30))
        assertTrue(orderTickets(past, ZONE).all { it.text.contains("Statut : En attente") })
        assertTrue(orderTickets(past.copy(statut = OrderStatus.RECUPEREE), ZONE).all { it.text.contains("Statut : Récupérée") })
    }

    @Test
    fun summariesListEveryOrderAndExcludeCancelledPrices() {
        val orders = listOf(usual(), extra(), extra(id = 52, statut = OrderStatus.ANNULEE))
        val period = periodTicket(CafePeriod(ATLAS, DAY, DAY, orders)).text
        assertTrue(period.contains("3 commande(s)"))
        assertTrue(period.contains("125,25 DH · Annulée"))
        assertTrue(period.endsWith("TOTAL HORS ANNULÉES : 325,25 DH"))
        val day = dayTicket(DAY, orders + order()).text
        assertTrue(day.contains("4 commande(s)"))
        assertTrue(day.endsWith("Total Café Atlas hors annulées : 325,25 DH"))
        assertTrue(periodTicket(CafePeriod(ATLAS, DAY, DAY, emptyList())).text.contains("0,00 DH"))
    }
}
