package com.maisonrguig.app.orders

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

val ZONE: ZoneId = ZoneId.of("Africa/Casablanca")
val DAY: LocalDate = LocalDate.of(2026, 12, 25)

/** A tablet clock the test can move. */
class TestClock(at: LocalDateTime = DAY.atTime(10, 35)) {
    var now: LocalDateTime = at

    fun clock(): Clock = Clock.fixed(now.atZone(ZONE).toInstant(), ZONE)

    val instant: Instant get() = clock().instant()
}

fun memoryDatabase(): MaisonDatabase =
    Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext<Context>(), MaisonDatabase::class.java)
        .allowMainThreadQueries()
        .build()

/** Fictional customers and orders only. */
val SALMA = ContactInput("Alaoui", "Salma", "0600000001")

fun draft(
    contenu: String = "1 fraisier pour 8 personnes\n12 briouates",
    prix: String = "275,50",
    date: LocalDate = DAY,
) = DraftInput(contenu, prix, date)

fun order(
    id: Long = 42,
    prix: Long = 35025,
    statut: OrderStatus = OrderStatus.EN_ATTENTE,
    date: LocalDate = DAY,
) = Order(
    id = id,
    type = OrderType.PARTICULIER,
    clientId = 1,
    nom = "Él Alami",
    prenom = "Ahmed",
    telephone = "0612345678",
    telephoneNormalise = "0612345678",
    recherche = personSearchKey("Él Alami", "Ahmed"),
    contenu = "1 gâteau\n2 éclairs",
    prixCentimes = prix,
    dateRecuperation = date.toString(),
    statut = statut,
    createdAt = DAY.minusDays(3).atTime(10, 35).atZone(ZONE).toInstant().toEpochMilli(),
    updatedAt = 0,
)

fun usual(id: Long = 50, prix: Long = 20000, date: LocalDate = DAY, cafeId: Long = 3) =
    order(id, prix, date = date).copy(
        type = OrderType.CAFE,
        nature = CafeNature.HABITUELLE,
        clientId = null,
        cafeId = cafeId,
        nom = "Café Atlas",
        prenom = "",
        cleHabituelle = usualOrderKey(cafeId, date),
    )

fun extra(id: Long = 51, prix: Long = 12525, date: LocalDate = DAY, statut: OrderStatus = OrderStatus.EN_ATTENTE) =
    usual(id, prix, date).copy(nature = CafeNature.SUPPLEMENTAIRE, cleHabituelle = null, statut = statut)

val ATLAS =
    Cafe(
        id = 3,
        nom = "Café Atlas",
        telephone = "0600000051",
        telephoneNormalise = "0600000051",
        recherche = "cafe atlas",
        commandeHabituelle = "20 croissants",
        prixHabituelCentimes = 20000,
        createdAt = 0,
    )
