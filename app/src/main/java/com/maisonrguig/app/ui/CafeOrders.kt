package com.maisonrguig.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.maisonrguig.app.orders.Cafe
import com.maisonrguig.app.orders.CafeNature
import com.maisonrguig.app.orders.Order
import com.maisonrguig.app.orders.UsualOrderInput
import com.maisonrguig.app.orders.formatDay
import com.maisonrguig.app.orders.formatPrice
import com.maisonrguig.app.orders.priceInput
import com.maisonrguig.app.orders.totalCentimes
import com.maisonrguig.app.orders.usualOrderKey
import com.maisonrguig.app.orders.validateDraft
import com.maisonrguig.app.tickets.PrintState
import java.time.LocalDate

/** The usual order as proposed, or as the staff changed it for this day. The template never changes here. */
private fun AppViewModel.proposal(cafe: Cafe, date: LocalDate): CafeDraft =
    cafeDrafts[usualOrderKey(cafe.id, date)] ?: CafeDraft(cafe.commandeHabituelle, priceInput(cafe.prixHabituelCentimes))

private fun AppViewModel.validateUsual(cafes: List<Cafe>, date: LocalDate, batch: Boolean) = run {
    val entries = cafes.map { cafe -> proposal(cafe, date).let { UsualOrderInput(cafe.id, it.contenu, it.prix) } }
    val saved = repository.createUsual(date, entries)
    cafes.forEach { editCafeDraft(it.id, date, null) }
    if (saved.isEmpty()) {
        tell("Commandes cafés", "Toutes les commandes sélectionnées sont déjà enregistrées.")
    } else {
        finish(saved, batch)
    }
}

@Composable
fun CafeDayScreen(viewModel: AppViewModel) {
    val today by viewModel.today.collectAsStateWithLifecycle()
    var tomorrow by rememberSaveable { mutableStateOf(false) }
    val date = if (tomorrow) today.plusDays(1) else today
    val cafes = load { viewModel.repository.observeActiveCafes() }
    val orders = load(date) { viewModel.repository.observeDay(date) }
    val ready = cafes.ready && orders.ready
    val dayOrders = orders.value.orEmpty().filter { it.cafeId != null && it.dateRecuperation == date.toString() }
    val usual = dayOrders.filter { it.nature == CafeNature.HABITUELLE }.associateBy { it.cafeId }
    val waiting = if (ready) cafes.value.orEmpty().filter { it.id !in usual } else emptyList()
    val invalid = waiting.filter { cafe -> viewModel.proposal(cafe, date).let { validateDraft(it.contenu, it.prix) }.isNotEmpty() }

    Column(Modifier.fillMaxSize()) {
        Box(Modifier.weight(1f)) {
            ListPage(Route.CafeDay.title) {
                item(key = "jour") {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        ButtonRow {
                            Choice("Aujourd’hui", !tomorrow) { tomorrow = false }
                            Choice("Demain", tomorrow) { tomorrow = true }
                        }
                        Text(formatDay(date), style = MaterialTheme.typography.titleLarge)
                        if (ready) MutedText("${waiting.size} à valider · ${usual.size} enregistrée(s)")
                    }
                }
                if (!ready) item(key = "etat") { LoadStatus(if (cafes.ready) orders else cafes) }
                if (ready && cafes.value.isNullOrEmpty()) {
                    item(key = "vide") {
                        AppCard {
                            Text("Aucun café actif.")
                            SecondaryButton("Ajouter un café") { viewModel.go(Route.CafeForm()) }
                        }
                    }
                }
                if (ready) {
                    items(cafes.value.orEmpty(), key = { "$date|${it.id}" }) { cafe ->
                        CafeCard(
                            viewModel,
                            cafe,
                            date,
                            usual[cafe.id],
                            dayOrders.filter { it.cafeId == cafe.id && it.nature == CafeNature.SUPPLEMENTAIRE },
                            allowExtra = !tomorrow,
                        )
                    }
                }
            }
        }
        if (waiting.isNotEmpty()) {
            ActionBar {
                if (invalid.isNotEmpty()) {
                    Text("À corriger : ${invalid.joinToString { it.nom }}", Modifier.weight(1f), color = Colors.Danger)
                }
                PrimaryButton("Tout valider et imprimer (${waiting.size})", enabled = invalid.isEmpty()) {
                    viewModel.validateUsual(waiting, date, batch = true)
                }
            }
        }
    }
}

@Composable
private fun CafeCard(
    viewModel: AppViewModel,
    cafe: Cafe,
    date: LocalDate,
    usual: Order?,
    extras: List<Order>,
    allowExtra: Boolean,
) {
    val today by viewModel.today.collectAsStateWithLifecycle()
    AppCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                SectionTitle(cafe.nom)
                MutedText(cafe.telephone)
            }
            if (usual != null) StatusBadge(usual, today) else MutedText("À valider")
        }
        if (usual != null) {
            Text("Commande habituelle n°${usual.id} enregistrée", style = MaterialTheme.typography.titleMedium)
            Text(usual.contenu)
            Text(formatPrice(usual.prixCentimes), style = MaterialTheme.typography.titleMedium)
            ButtonRow {
                SecondaryButton("Consulter / modifier") { viewModel.go(Route.OrderPage(usual.id)) }
                SecondaryButton("Réimprimer") { viewModel.printOrder(usual.id) }
            }
        } else {
            val key = usualOrderKey(cafe.id, date)
            val draft = viewModel.proposal(cafe, date)
            val errors = validateDraft(draft.contenu, draft.prix)
            ContentAndPrice(
                draft.contenu,
                { viewModel.editCafeDraft(cafe.id, date, draft.copy(contenu = it)) },
                draft.prix,
                { viewModel.editCafeDraft(cafe.id, date, draft.copy(prix = it)) },
                errors,
                contentLabel = "Commande habituelle",
            )
            if (key in viewModel.cafeDrafts) MutedText("Modifiée pour ce jour seulement. La commande habituelle du café ne change pas.")
            ButtonRow {
                SecondaryButton("Valider et imprimer", enabled = errors.isEmpty()) {
                    viewModel.validateUsual(listOf(cafe), date, batch = false)
                }
                if (key in viewModel.cafeDrafts) {
                    SecondaryButton("Reprendre l’habituelle") { viewModel.editCafeDraft(cafe.id, date, null) }
                }
            }
        }
        if (extras.isNotEmpty()) {
            Text("Commandes supplémentaires", style = MaterialTheme.typography.titleMedium)
            ButtonRow {
                extras.forEach { extra ->
                    SecondaryButton("n°${extra.id} · ${formatPrice(extra.prixCentimes)} · ${extra.statut.label}") {
                        viewModel.go(Route.OrderPage(extra.id))
                    }
                }
            }
        }
        if (allowExtra) SecondaryButton("Ajouter une commande supplémentaire") { viewModel.go(Route.Extra(cafe.id)) }
    }
}

@Composable
fun BatchScreen(viewModel: AppViewModel, orderIds: List<Long>) {
    val today by viewModel.today.collectAsStateWithLifecycle()
    val loaded = load(orderIds) { viewModel.repository.observeOrders(orderIds) }
    val jobs by viewModel.services.prints.jobs.collectAsStateWithLifecycle()
    val failed = latestPrints(jobs, orderIds).count { it.state == PrintState.FAILED }
    val orders = loaded.value.orEmpty()

    ListPage("Récapitulatif du lot") {
        item(key = "total") {
            AppCard {
                Text("${orders.size} commande(s) enregistrée(s)", style = MaterialTheme.typography.titleLarge)
                Text("Total hors annulées : ${formatPrice(totalCentimes(orders))}")
                if (failed > 0) {
                    ErrorText("$failed bon(s) non imprimé(s). Les commandes sont bien enregistrées.")
                    PrimaryButton("Réimprimer les bons en échec") { viewModel.reprintFailed(orderIds) }
                }
            }
        }
        if (!loaded.ready) item(key = "etat") { LoadStatus(loaded) }
        items(orders, key = { it.id }) { order ->
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                OrderRow(viewModel, order, today)
                PrintResults(latestPrints(jobs, listOf(order.id)))
            }
        }
    }
}
