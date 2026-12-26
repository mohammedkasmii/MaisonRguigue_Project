package com.maisonrguig.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.maisonrguig.app.exports.ExportRequest
import com.maisonrguig.app.orders.cafeTotals
import com.maisonrguig.app.orders.countStatuses
import com.maisonrguig.app.orders.formatLongDay
import com.maisonrguig.app.orders.formatPrice
import java.time.LocalDate

/** Long lists are read in parts, so the tablet stays fast after years of orders. */
const val PART = 50

fun LazyListScope.more(shown: Int, limit: Int, onMore: () -> Unit) {
    if (shown >= limit) item(key = "suite") { SecondaryButton("Afficher plus", onClick = onMore) }
}

@Composable
fun PlanningScreen(viewModel: AppViewModel) {
    val today by viewModel.today.collectAsStateWithLifecycle()
    // Null follows the current day, even past midnight.
    var chosen by rememberSaveable { mutableStateOf<String?>(null) }
    val date = chosen?.let(LocalDate::parse) ?: today
    val loaded = load(date) { viewModel.repository.observeDay(date) }
    val orders = loaded.value.orEmpty()

    ListPage(Route.Planning.title) {
        item(key = "jour") {
            AppCard {
                DateField("Jour", date, { chosen = it.toString() })
                ButtonRow {
                    Choice("Aujourd’hui", date == today) { chosen = null }
                    Choice("Demain", date == today.plusDays(1)) { chosen = today.plusDays(1).toString() }
                }
            }
        }
        item(key = "resume") {
            AppCard {
                SectionTitle(formatLongDay(date))
                LoadStatus(loaded)
                if (loaded.ready) {
                    val counts = countStatuses(orders)
                    Text(
                        "${counts.total} commande(s) · ${counts.pending} en attente · ${counts.collected} récupérée(s) · ${counts.cancelled} annulée(s)",
                    )
                    cafeTotals(orders).forEach { Fact("${it.name} (hors annulées)", formatPrice(it.totalCentimes)) }
                    ButtonRow {
                        SecondaryButton("Imprimer le récapitulatif", enabled = orders.isNotEmpty()) { viewModel.printDay(date) }
                        SecondaryButton("Exporter vers Excel", enabled = orders.isNotEmpty()) {
                            viewModel.export(ExportRequest.DayPlan(date.toString()))
                        }
                    }
                }
            }
        }
        if (loaded.ready && orders.isEmpty()) item(key = "vide") { MutedText("Aucune commande pour cette date.") }
        items(orders, key = { it.id }) { OrderRow(viewModel, it, today, collectable = true) }
    }
}

@Composable
fun OverdueScreen(viewModel: AppViewModel) {
    val today by viewModel.today.collectAsStateWithLifecycle()
    var limit by rememberSaveable { mutableIntStateOf(PART) }
    val loaded = load(today, limit) { viewModel.repository.observeOverdue(today, limit) }
    val orders = loaded.value.orEmpty()
    ListPage(Route.Overdue.title) {
        item(key = "aide") {
            MutedText("La date est passée et personne n’a confirmé la récupération. Marquez chaque commande récupérée, ou ouvrez-la pour l’annuler ou changer la date.")
        }
        if (!loaded.ready) item(key = "etat") { LoadStatus(loaded) }
        if (loaded.ready && orders.isEmpty()) item(key = "vide") { Text("Aucune commande en retard.") }
        items(orders, key = { it.id }) { OrderRow(viewModel, it, today, collectable = true) }
        more(orders.size, limit) { limit += PART }
    }
}

@Composable
fun HistoryScreen(viewModel: AppViewModel) {
    val today by viewModel.today.collectAsStateWithLifecycle()
    var search by rememberSaveable { mutableStateOf("") }
    var limit by rememberSaveable { mutableIntStateOf(PART) }
    val loaded = load(search, limit) { viewModel.repository.searchIndividuals(search, limit) }
    val orders = loaded.value.orEmpty()
    ListPage(Route.History.title) {
        item(key = "recherche") {
            SearchField(
                search,
                {
                    search = it
                    limit = PART
                },
                "Nom, téléphone ou n° de commande",
            )
        }
        if (!loaded.ready) item(key = "etat") { LoadStatus(loaded) }
        if (loaded.ready && orders.isEmpty()) item(key = "vide") { MutedText("Aucune commande trouvée.") }
        items(orders, key = { it.id }) { OrderRow(viewModel, it, today, collectable = true) }
        more(orders.size, limit) { limit += PART }
    }
}

@Composable
fun ClientsScreen(viewModel: AppViewModel) {
    var search by rememberSaveable { mutableStateOf("") }
    var limit by rememberSaveable { mutableIntStateOf(PART) }
    val loaded = load(search, limit) { viewModel.repository.searchClients(search, limit) }
    val clients = loaded.value.orEmpty()
    ListPage(Route.Clients.title) {
        item(key = "recherche") {
            SearchField(
                search,
                {
                    search = it
                    limit = PART
                },
                "Nom ou téléphone",
            )
        }
        item(key = "aide") { MutedText("Un client est ajouté automatiquement avec sa première commande.") }
        if (!loaded.ready) item(key = "etat") { LoadStatus(loaded) }
        if (loaded.ready && clients.isEmpty()) item(key = "vide") { Text("Aucun client trouvé.") }
        items(clients, key = { it.client.id }) { entry ->
            AppCard(onClick = { viewModel.go(Route.ClientPage(entry.client.id)) }) {
                Text("${entry.client.nom} ${entry.client.prenom}", style = MaterialTheme.typography.titleMedium)
                MutedText("${entry.client.telephone} · ${entry.nombreCommandes} commande(s)")
            }
        }
        more(clients.size, limit) { limit += PART }
    }
}

@Composable
fun CafesScreen(viewModel: AppViewModel) {
    var search by rememberSaveable { mutableStateOf("") }
    val loaded = load(search) { viewModel.repository.searchCafes(search) }
    val cafes = loaded.value.orEmpty()
    ListPage(Route.Cafes.title) {
        item(key = "ajout") {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                PrimaryButton("Ajouter un café") { viewModel.go(Route.CafeForm()) }
                SearchField(search, { search = it }, "Nom ou téléphone")
            }
        }
        if (!loaded.ready) item(key = "etat") { LoadStatus(loaded) }
        if (loaded.ready && cafes.isEmpty()) item(key = "vide") { MutedText("Aucun café trouvé.") }
        items(cafes, key = { it.id }) { cafe ->
            AppCard(onClick = { viewModel.go(Route.CafePage(cafe.id)) }) {
                Text(cafe.nom, style = MaterialTheme.typography.titleMedium)
                MutedText(cafe.telephone + if (cafe.actif) "" else " · Retiré de la liste quotidienne")
                Text("${cafe.commandeHabituelle.lineSequence().first()} · ${formatPrice(cafe.prixHabituelCentimes)}", maxLines = 1)
            }
        }
    }
}
