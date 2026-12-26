package com.maisonrguig.app.exports

import com.maisonrguig.app.orders.CafePeriod
import com.maisonrguig.app.orders.Client
import com.maisonrguig.app.orders.Order
import com.maisonrguig.app.orders.OrderRepository
import com.maisonrguig.app.orders.OrderType
import com.maisonrguig.app.orders.cafeTotals
import com.maisonrguig.app.orders.pickupDate
import kotlinx.serialization.Serializable
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

/** What to export. Kept while Android's file picker is open, even if the app is closed meanwhile. */
@Serializable
sealed interface ExportRequest {
    val fileName: String

    @Serializable
    data class OneOrder(val orderId: Long) : ExportRequest {
        override val fileName: String get() = "Commande_$orderId.xlsx"
    }

    @Serializable
    data class OneClient(val clientId: Long) : ExportRequest {
        override val fileName: String get() = "Client_$clientId.xlsx"
    }

    @Serializable
    data class DayPlan(val date: String) : ExportRequest {
        override val fileName: String get() = "Planning_$date.xlsx"
    }

    @Serializable
    data class CafeHistory(val cafeId: Long, val start: String, val end: String) : ExportRequest {
        override val fileName: String get() = "Cafe_${cafeId}_${start}_$end.xlsx"
    }
}

class Exports(private val repository: OrderRepository, private val zone: () -> ZoneId = ZoneId::systemDefault) {
    suspend fun build(request: ExportRequest): List<Sheet> =
        when (request) {
            is ExportRequest.OneOrder -> orderSheets(repository.order(request.orderId), zone())
            is ExportRequest.OneClient ->
                clientSheets(repository.client(request.clientId), repository.clientOrders(request.clientId), zone())
            is ExportRequest.DayPlan -> daySheets(repository.ordersOn(LocalDate.parse(request.date)), zone())
            is ExportRequest.CafeHistory ->
                periodSheets(
                    repository.cafePeriod(request.cafeId, LocalDate.parse(request.start), LocalDate.parse(request.end)),
                )
        }
}

private val ORDER_HEADERS =
    listOf(
        "Numéro", "Type", "Nature", "Nom", "Prénom", "Téléphone", "Enregistrée le",
        "Récupération prévue", "Détails", "Statut", "Récupérée le", "Prix (DH)",
    )
private val ORDER_WIDTHS = listOf(10, 13, 16, 22, 18, 17, 18, 20, 48, 13, 18, 13)

private fun Long.toMoment(zone: ZoneId): Cell.Moment =
    Cell.Moment(LocalDateTime.ofInstant(Instant.ofEpochMilli(this), zone))

private fun headers(names: List<String>): List<Cell> = names.map { Cell.Header(it) }

private fun orderRow(order: Order, zone: ZoneId): List<Cell> =
    listOf(
        Cell.Number(order.id),
        Cell.Text(if (order.type == OrderType.CAFE) "Café" else "Particulier"),
        Cell.Text(order.nature?.label.orEmpty()),
        Cell.Text(order.nom),
        Cell.Text(order.prenom),
        Cell.Text(order.telephone),
        order.createdAt.toMoment(zone),
        Cell.Day(order.pickupDate),
        Cell.Text(order.contenu),
        Cell.Text(order.statut.label),
        order.recupereeAt?.toMoment(zone) ?: Cell.Empty,
        Cell.Price(order.prixCentimes),
    )

private fun orderRows(orders: List<Order>, zone: ZoneId): List<List<Cell>> =
    listOf(headers(ORDER_HEADERS)) + orders.map { orderRow(it, zone) }

/** Puts the label in the first column and the amount under the prices. */
private fun totalRow(label: String, centimes: Long, columns: Int): List<Cell> =
    listOf(Cell.Header(label)) + List(columns - 2) { Cell.Empty } + Cell.Price(centimes, bold = true)

fun orderSheets(order: Order, zone: ZoneId): List<Sheet> =
    listOf(Sheet("Commande", orderRows(listOf(order), zone), ORDER_WIDTHS))

fun clientSheets(client: Client, orders: List<Order>, zone: ZoneId): List<Sheet> =
    listOf(
        Sheet(
            "Client",
            listOf(
                headers(listOf("Nom", "Prénom", "Téléphone", "Inscription")),
                listOf(
                    Cell.Text(client.nom),
                    Cell.Text(client.prenom),
                    Cell.Text(client.telephone),
                    client.createdAt.toMoment(zone),
                ),
            ),
            listOf(24, 24, 20, 20),
        ),
        Sheet("Historique", orderRows(orders, zone), ORDER_WIDTHS),
    )

fun daySheets(orders: List<Order>, zone: ZoneId): List<Sheet> =
    listOf(
        Sheet(
            "Commandes",
            orderRows(orders, zone) +
                cafeTotals(orders).map { totalRow("Total ${it.name} hors annulées", it.totalCentimes, ORDER_HEADERS.size) },
            ORDER_WIDTHS,
        ),
    )

fun periodSheets(period: CafePeriod): List<Sheet> {
    val columns = listOf("Numéro", "Récupération prévue", "Nature", "Détails", "Statut", "Prix (DH)")
    val rows =
        buildList {
            add(listOf(Cell.Header("Café"), Cell.Text(period.cafe.nom)))
            add(listOf(Cell.Header("Du"), Cell.Day(period.start), Cell.Header("Au"), Cell.Day(period.end)))
            add(listOf(Cell.Header("Commandes"), Cell.Number(period.orders.size.toLong())))
            add(headers(columns))
            period.orders.forEach { order ->
                add(
                    listOf(
                        Cell.Number(order.id),
                        Cell.Day(order.pickupDate),
                        Cell.Text(order.nature?.label.orEmpty()),
                        Cell.Text(order.contenu),
                        Cell.Text(order.statut.label),
                        Cell.Price(order.prixCentimes),
                    ),
                )
            }
            add(totalRow("Total hors annulées (DH)", period.totalCentimes, columns.size))
        }
    return listOf(Sheet("Période", rows, listOf(26, 22, 17, 48, 14, 14)))
}
