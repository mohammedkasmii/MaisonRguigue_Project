package com.maisonrguig.app.orders

import androidx.room.Embedded
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import kotlinx.serialization.Serializable
import java.time.LocalDate

@Serializable
enum class OrderType { PARTICULIER, CAFE }

@Serializable
enum class CafeNature(val label: String) { HABITUELLE("Habituelle"), SUPPLEMENTAIRE("Supplémentaire") }

/** The date never changes a status: only a staff action does. */
@Serializable
enum class OrderStatus(val label: String) {
    EN_ATTENTE("En attente"),
    RECUPEREE("Récupérée"),
    ANNULEE("Annulée"),
}

@Serializable
@Entity(tableName = "clients", indices = [Index("telephoneNormalise"), Index("recherche")])
data class Client(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val nom: String,
    val prenom: String,
    val telephone: String,
    val telephoneNormalise: String,
    val recherche: String,
    val createdAt: Long,
)

@Serializable
@Entity(tableName = "cafes")
data class Cafe(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val nom: String,
    val telephone: String,
    val telephoneNormalise: String,
    val recherche: String,
    val commandeHabituelle: String,
    val prixHabituelCentimes: Long,
    val createdAt: Long,
    /** A removed café keeps its history and leaves the daily list. */
    val actif: Boolean = true,
)

/**
 * One order. [id] is the number printed on the tickets; AUTOINCREMENT never gives a deleted number again.
 * The contact fields are a copy taken when the order was saved, so correcting a directory entry
 * later does not rewrite old tickets.
 */
@Serializable
@Entity(
    tableName = "commandes",
    foreignKeys = [
        ForeignKey(Client::class, ["id"], ["clientId"], onDelete = ForeignKey.CASCADE),
        ForeignKey(Cafe::class, ["id"], ["cafeId"], onDelete = ForeignKey.RESTRICT),
    ],
    indices = [
        Index("clientId"),
        Index("cafeId", "dateRecuperation"),
        Index("dateRecuperation"),
        Index("statut", "dateRecuperation"),
        Index("cleHabituelle", unique = true),
        Index("soumissionId", unique = true),
    ],
)
data class Order(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val type: OrderType,
    val nature: CafeNature? = null,
    val clientId: Long? = null,
    val cafeId: Long? = null,
    val nom: String,
    val prenom: String,
    val telephone: String,
    val telephoneNormalise: String,
    val recherche: String,
    val contenu: String,
    val prixCentimes: Long,
    /** ISO day, yyyy-MM-dd. */
    val dateRecuperation: String,
    val statut: OrderStatus = OrderStatus.EN_ATTENTE,
    val createdAt: Long,
    val updatedAt: Long,
    val recupereeAt: Long? = null,
    val annuleeAt: Long? = null,
    /** "café|day" for a HABITUELLE order only. Unique, so the database refuses a second one. */
    val cleHabituelle: String? = null,
    /** Identifies one filled form. Saving the same form twice returns the first order. */
    val soumissionId: String? = null,
)

/** Small counters kept beside the data. */
@Entity(tableName = "meta")
data class Meta(@PrimaryKey val cle: String, val valeur: Long)

data class ClientWithCount(@Embedded val client: Client, val nombreCommandes: Int)

val Order.pickupDate: LocalDate get() = LocalDate.parse(dateRecuperation)
val Order.customerName: String get() = "$nom $prenom".trim()
val Client.fullName: String get() = "$nom $prenom".trim()
val Order.typeLabel: String get() = if (type == OrderType.CAFE) "Café · ${nature?.label.orEmpty()}" else "Particulier"

/** Past its pickup day and nobody confirmed the collection. */
fun Order.isOverdue(today: LocalDate): Boolean =
    statut == OrderStatus.EN_ATTENTE && dateRecuperation < today.toString()

fun usualOrderKey(cafeId: Long, date: LocalDate): String = "$cafeId|$date"

data class StatusCounts(val total: Int, val pending: Int, val collected: Int, val cancelled: Int)

fun countStatuses(orders: List<Order>): StatusCounts =
    StatusCounts(
        total = orders.size,
        pending = orders.count { it.statut == OrderStatus.EN_ATTENTE },
        collected = orders.count { it.statut == OrderStatus.RECUPEREE },
        cancelled = orders.count { it.statut == OrderStatus.ANNULEE },
    )

/** Cancelled orders stay visible with their price but never count in a total. */
fun totalCentimes(orders: List<Order>): Long =
    orders.filter { it.statut != OrderStatus.ANNULEE }.sumOf { it.prixCentimes }

data class CafeTotal(val cafeId: Long, val name: String, val totalCentimes: Long)

fun cafeTotals(orders: List<Order>): List<CafeTotal> =
    orders.filter { it.cafeId != null }
        .groupBy { it.cafeId!! }
        .map { (id, group) -> CafeTotal(id, group.first().nom, totalCentimes(group)) }
        .sortedBy { searchKey(it.name) }

/** The same selection feeds the screen, the ticket and the Excel file, so their totals cannot differ. */
data class CafePeriod(val cafe: Cafe, val start: LocalDate, val end: LocalDate, val orders: List<Order>) {
    val totalCentimes: Long get() = totalCentimes(orders)
}

fun periodError(start: LocalDate, end: LocalDate, today: LocalDate): String? =
    when {
        start > today || end > today -> "Les dates de l’historique ne peuvent pas dépasser aujourd’hui."
        start > end -> "La date de début doit précéder ou égaler la date de fin."
        else -> null
    }
