package com.maisonrguig.app.tickets

import com.maisonrguig.app.orders.CafeNature
import com.maisonrguig.app.orders.CafePeriod
import com.maisonrguig.app.orders.Order
import com.maisonrguig.app.orders.OrderType
import com.maisonrguig.app.orders.cafeTotals
import com.maisonrguig.app.orders.customerName
import com.maisonrguig.app.orders.formatDay
import com.maisonrguig.app.orders.formatMoment
import com.maisonrguig.app.orders.formatPrice
import com.maisonrguig.app.orders.pickupDate
import com.maisonrguig.app.orders.typeLabel
import java.time.LocalDate
import java.time.ZoneId

enum class TicketKind { CLIENT, LABORATOIRE, RECAP_CAFE, RECAP_JOUR, TEST }

/** [strong] lines are printed larger and bold: the shop name, the number and the pickup day. */
data class TicketLine(val text: String, val strong: Boolean = false)

data class Ticket(val kind: TicketKind, val title: String, val lines: List<TicketLine>, val orderId: Long? = null) {
    val text: String get() = lines.joinToString("\n") { it.text }
}

private const val SHOP = "MAISON RGUIG"
private const val RULE = "────────────────"

private class TicketBuilder {
    val lines = mutableListOf<TicketLine>()

    fun line(text: String = "", strong: Boolean = false) {
        lines += TicketLine(text, strong)
    }
}

private fun ticket(kind: TicketKind, title: String, orderId: Long? = null, build: TicketBuilder.() -> Unit): Ticket =
    Ticket(kind, title, TicketBuilder().apply(build).lines, orderId)

/**
 * The tickets of one order: customer (or café) and laboratory, or the café ticket alone for an extra order.
 * The laboratory ticket never carries the price or the phone number.
 */
fun orderTickets(order: Order, zone: ZoneId): List<Ticket> {
    val customer = customerTicket(order, zone)
    return if (order.nature == CafeNature.SUPPLEMENTAIRE) listOf(customer) else listOf(customer, laboratoryTicket(order))
}

private fun customerTicket(order: Order, zone: ZoneId): Ticket {
    val title = if (order.type == OrderType.CAFE) "BON CAFÉ · ${order.nature?.label}" else "BON CLIENT"
    return ticket(TicketKind.CLIENT, "$title · n°${order.id}", order.id) {
        line(SHOP, strong = true)
        line(title)
        line("Commande n°${order.id}", strong = true)
        line(order.customerName)
        line("Tél. ${order.telephone}")
        line("Enregistrée : ${formatMoment(order.createdAt, zone)}")
        line("Statut : ${order.statut.label}")
        line()
        line("RÉCUPÉRATION : ${formatDay(order.pickupDate)}", strong = true)
        line(RULE)
        line(order.contenu)
        line(RULE)
        line("TOTAL : ${formatPrice(order.prixCentimes)}", strong = true)
        line("Merci de votre confiance !")
    }
}

private fun laboratoryTicket(order: Order): Ticket =
    ticket(TicketKind.LABORATOIRE, "BON LABORATOIRE · n°${order.id}", order.id) {
        line(SHOP, strong = true)
        line("BON LABORATOIRE")
        line("Commande n°${order.id}", strong = true)
        line(order.customerName)
        line("Statut : ${order.statut.label}")
        line()
        line("RÉCUPÉRATION : ${formatDay(order.pickupDate)}", strong = true)
        line(RULE)
        line(order.contenu)
    }

/** One continuous ticket with every order of the day. */
fun dayTicket(date: LocalDate, orders: List<Order>): Ticket =
    ticket(TicketKind.RECAP_JOUR, "Récapitulatif du jour") {
        line(SHOP, strong = true)
        line("PLANNING DU ${formatDay(date)}", strong = true)
        line("${orders.size} commande(s)")
        orders.forEach { order ->
            line(RULE)
            line("n°${order.id} · ${order.customerName}")
            line("${order.typeLabel} · ${order.statut.label}")
            line(order.contenu)
            line(formatPrice(order.prixCentimes))
        }
        val totals = cafeTotals(orders)
        if (totals.isNotEmpty()) line(RULE)
        totals.forEach { line("Total ${it.name} hors annulées : ${formatPrice(it.totalCentimes)}") }
    }

/** One continuous ticket for a café, with the same orders and total as the screen and the Excel file. */
fun periodTicket(period: CafePeriod): Ticket =
    ticket(TicketKind.RECAP_CAFE, "Récapitulatif du café") {
        line(SHOP, strong = true)
        line("BON CAFÉ · RÉCAPITULATIF")
        line(period.cafe.nom, strong = true)
        line("Du ${formatDay(period.start)} au ${formatDay(period.end)}")
        line("${period.orders.size} commande(s)")
        period.orders.forEach { order ->
            line(RULE)
            line("n°${order.id} · ${formatDay(order.pickupDate)} · ${order.nature?.label}")
            line(order.contenu)
            line("${formatPrice(order.prixCentimes)} · ${order.statut.label}")
        }
        line(RULE)
        line("TOTAL HORS ANNULÉES : ${formatPrice(period.totalCentimes)}", strong = true)
    }

fun testTicket(today: LocalDate): Ticket =
    ticket(TicketKind.TEST, "Ticket de test") {
        line(SHOP, strong = true)
        line("TEST TECHNIQUE")
        line("RÉCUPÉRATION : ${formatDay(today)}", strong = true)
        line(RULE)
        line("Éclair, crème brûlée, gâteau, pâte à choux")
        line("Une longue ligne pour vérifier que le texte passe à la ligne sans être coupé au bord du papier.")
        line(RULE)
        line("Merci !")
    }
