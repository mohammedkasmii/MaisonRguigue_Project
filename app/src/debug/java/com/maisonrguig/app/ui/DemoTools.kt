package com.maisonrguig.app.ui

import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import com.maisonrguig.app.orders.Cafe
import com.maisonrguig.app.orders.CafeNature
import com.maisonrguig.app.orders.Client
import com.maisonrguig.app.orders.DataSnapshot
import com.maisonrguig.app.orders.Order
import com.maisonrguig.app.orders.OrderStatus
import com.maisonrguig.app.orders.OrderType
import com.maisonrguig.app.orders.personSearchKey
import com.maisonrguig.app.orders.searchKey
import com.maisonrguig.app.orders.usualOrderKey
import java.time.LocalDate
import java.time.ZoneId
import kotlin.random.Random

/** Test builds only: fills an empty app with fictional data. */
@Composable
fun DemoTools(viewModel: AppViewModel) {
    AppCard(color = Colors.LateBackground) {
        SectionTitle("Version d’essai")
        Text("Remplit une application vide avec 50 clients, 10 cafés et environ 500 commandes fictives.")
        SecondaryButton("Charger des données fictives") {
            viewModel.run {
                if (viewModel.repository.hasData()) {
                    viewModel.tell("Version d’essai", "L’application contient déjà des données. Rien n’a été modifié.")
                } else {
                    viewModel.repository.replaceAll(demoData(viewModel.repository.today(), viewModel.services.clock().zone))
                    viewModel.tell("Version d’essai", "Données fictives chargées.")
                }
            }
        }
    }
}

/** The same data for the same day. Past orders are collected, except a few left overdue on purpose. */
fun demoData(today: LocalDate, zone: ZoneId): DataSnapshot {
    val random = Random(42)
    fun at(day: LocalDate, hour: Int) = day.atTime(hour, random.nextInt(60)).atZone(zone).toInstant().toEpochMilli()
    val lastNames = listOf("Alaoui", "Bennani", "Chraibi", "Daoudi", "El Fassi", "Idrissi", "Kabbaj", "Lahlou", "Mansouri", "Tazi")
    val firstNames = listOf("Salma", "Youssef", "Inès", "Karim", "Leïla")
    val clients =
        (0 until 50).map { i ->
            val nom = lastNames[i % 10]
            val prenom = firstNames[i / 10]
            val phone = "06000000${(i + 1).toString().padStart(2, '0')}"
            Client(i + 1L, nom, prenom, phone, phone, personSearchKey(nom, prenom), at(today.minusDays(120), 9))
        }
    val cafeNames = listOf("Atlas", "Jardin", "Oasis", "Médina", "Corniche", "Palmier", "Central", "Horizon", "Andalous", "du Port")
    val cafes =
        cafeNames.mapIndexed { i, name ->
            val nom = "Café $name"
            val phone = "05000000${(i + 1).toString().padStart(2, '0')}"
            Cafe(i + 1L, nom, phone, phone, searchKey(nom), "${20 + 5 * i} croissants\n${10 + i} pains au chocolat", 15_000L + 2_500 * i, at(today.minusDays(120), 9))
        }
    val cakes = listOf("1 fraisier pour 8 personnes", "2 kg de cornes de gazelle", "1 mille-feuille pour 12", "30 briouates aux amandes\nBoîte cadeau", "1 gâteau au chocolat\nÉcrire « Joyeux anniversaire »")
    val orders = mutableListOf<Order>()

    fun add(day: LocalDate, order: Order) {
        val status =
            when {
                random.nextInt(25) == 0 -> OrderStatus.ANNULEE
                day < today && !(day >= today.minusDays(3) && random.nextInt(8) == 0) -> OrderStatus.RECUPEREE
                else -> OrderStatus.EN_ATTENTE
            }
        orders +=
            order.copy(
                id = orders.size + 1L,
                statut = status,
                recupereeAt = if (status == OrderStatus.RECUPEREE) at(day, 17) else null,
                annuleeAt = if (status == OrderStatus.ANNULEE) at(day, 8) else null,
            )
    }

    fun cafeOrder(cafe: Cafe, day: LocalDate, nature: CafeNature, contenu: String, prix: Long) =
        Order(
            type = OrderType.CAFE,
            nature = nature,
            cafeId = cafe.id,
            nom = cafe.nom,
            prenom = "",
            telephone = cafe.telephone,
            telephoneNormalise = cafe.telephoneNormalise,
            recherche = cafe.recherche,
            contenu = contenu,
            prixCentimes = prix,
            dateRecuperation = day.toString(),
            createdAt = at(day, 7),
            updatedAt = at(day, 7),
            cleHabituelle = if (nature == CafeNature.HABITUELLE) usualOrderKey(cafe.id, day) else null,
        )

    for (offset in -30..5) {
        val day = today.plusDays(offset.toLong())
        // Today is left to validate for some cafés, and tomorrow for all of them.
        cafes.filter { offset < 0 || (offset == 0 && it.id <= 6) }
            .forEach { add(day, cafeOrder(it, day, CafeNature.HABITUELLE, it.commandeHabituelle, it.prixHabituelCentimes)) }
        if (offset <= 0) {
            val cafe = cafes[random.nextInt(cafes.size)]
            add(day, cafeOrder(cafe, day, CafeNature.SUPPLEMENTAIRE, "10 brioches", 5_500))
        }
        repeat(5) {
            val client = clients[random.nextInt(clients.size)]
            val created = at(minOf(day.minusDays(2), today.minusDays(1)), 11)
            add(
                day,
                Order(
                    type = OrderType.PARTICULIER,
                    clientId = client.id,
                    nom = client.nom,
                    prenom = client.prenom,
                    telephone = client.telephone,
                    telephoneNormalise = client.telephoneNormalise,
                    recherche = client.recherche,
                    contenu = cakes[random.nextInt(cakes.size)],
                    prixCentimes = 100L * random.nextInt(80, 900),
                    dateRecuperation = day.toString(),
                    createdAt = created,
                    updatedAt = created,
                ),
            )
        }
    }
    return DataSnapshot(clients, cafes, orders, mapOf("clients" to 50L, "cafes" to 10L, "commandes" to orders.size.toLong()))
}
