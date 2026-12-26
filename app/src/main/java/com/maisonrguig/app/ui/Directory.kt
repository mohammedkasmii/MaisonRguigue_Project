package com.maisonrguig.app.ui

import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.maisonrguig.app.exports.ExportRequest
import com.maisonrguig.app.orders.Cafe
import com.maisonrguig.app.orders.Client
import com.maisonrguig.app.orders.ContactInput
import com.maisonrguig.app.orders.FormField
import com.maisonrguig.app.orders.Messages
import com.maisonrguig.app.orders.formatPrice
import com.maisonrguig.app.orders.fullName
import com.maisonrguig.app.orders.periodError
import com.maisonrguig.app.orders.priceInput
import com.maisonrguig.app.orders.totalCentimes
import com.maisonrguig.app.orders.validateContact
import com.maisonrguig.app.orders.validateDraft
import java.time.LocalDate

// ---- Customers ----

@Composable
fun ClientScreen(viewModel: AppViewModel, id: Long) {
    val today by viewModel.today.collectAsStateWithLifecycle()
    val loaded = load(id) { viewModel.repository.observeClient(id) }
    val history = load(id) { viewModel.repository.observeClientOrders(id) }
    val orders = history.value.orEmpty()
    var deleting by rememberSaveable { mutableStateOf(false) }
    val client = loaded.value

    ListPage(client?.fullName ?: "Fiche client") {
        if (client == null) {
            item(key = "etat") { if (loaded.ready) MutedText(Messages.NOT_FOUND) else LoadStatus(loaded) }
            return@ListPage
        }
        item(key = "fiche") {
            AppCard {
                Fact("Téléphone", client.telephone)
                Fact("Commandes", "${orders.size}")
                ButtonRow {
                    SecondaryButton("Modifier") { viewModel.go(Route.ClientForm(id)) }
                    SecondaryButton("Exporter vers Excel") { viewModel.export(ExportRequest.OneClient(id)) }
                    SecondaryButton("Supprimer", danger = true, enabled = history.ready) { deleting = true }
                }
            }
            if (deleting) {
                ConfirmDialog(
                    title = "Supprimer ce client ?",
                    text = "${client.fullName} et ${orders.size} commande(s) seront supprimés définitivement. Cette action est irréversible.",
                    confirm = "Supprimer",
                    danger = true,
                    onDismiss = { deleting = false },
                ) {
                    viewModel.run {
                        viewModel.repository.deleteClient(id)
                        viewModel.back()
                    }
                }
            }
        }
        item(key = "titre-historique") { SectionTitle("Historique") }
        if (!history.ready) item(key = "etat-historique") { LoadStatus(history) }
        if (history.ready && orders.isEmpty()) item(key = "vide") { MutedText("Aucune commande.") }
        items(orders, key = { it.id }) { OrderRow(viewModel, it, today) }
    }
}

@Composable
fun ClientFormScreen(viewModel: AppViewModel, id: Long) {
    val loaded = load(id) { viewModel.repository.observeClient(id) }
    val client = loaded.value
    if (client == null) {
        ListPage("Modifier le client") { item { if (loaded.ready) MutedText(Messages.NOT_FOUND) else LoadStatus(loaded) } }
    } else {
        ClientForm(viewModel, client)
    }
}

@Composable
private fun ClientForm(viewModel: AppViewModel, client: Client) {
    var telephone by rememberSaveable { mutableStateOf(client.telephone) }
    var nom by rememberSaveable { mutableStateOf(client.nom) }
    var prenom by rememberSaveable { mutableStateOf(client.prenom) }
    var duplicate by rememberSaveable { mutableStateOf<String?>(null) }
    val contact = ContactInput(nom, prenom, telephone)
    val errors = validateContact(contact, isCafe = false)
    val save: suspend () -> Unit = {
        viewModel.repository.updateClient(client.id, contact)
        viewModel.back()
    }

    ConfirmLeaving(telephone != client.telephone || nom != client.nom || prenom != client.prenom, viewModel::back)
    FormPage(
        title = "Modifier le client",
        actions = {
            FormProblem(errors, Modifier.weight(1f))
            PrimaryButton("Enregistrer", enabled = errors.isEmpty()) {
                viewModel.run {
                    val others = viewModel.repository.othersWithPhone(client.id, telephone)
                    if (others.isEmpty()) save() else duplicate = others.joinToString { it.fullName }
                }
            }
        },
    ) {
        AppCard {
            Field("Téléphone", telephone, { telephone = it }, kind = FieldKind.PHONE, error = errors[FormField.PHONE])
            Field("Nom", nom, { nom = it }, kind = FieldKind.NAME, error = errors[FormField.LAST_NAME])
            Field("Prénom", prenom, { prenom = it }, kind = FieldKind.NAME, error = errors[FormField.FIRST_NAME], last = true)
            MutedText("Les commandes déjà enregistrées gardent leurs coordonnées.")
        }
    }
    duplicate?.let { names ->
        ConfirmDialog(
            title = "Numéro déjà utilisé",
            text = "Ce numéro est aussi celui de $names. Enregistrer quand même ?",
            confirm = "Enregistrer",
            onDismiss = { duplicate = null },
        ) { viewModel.run(save) }
    }
}

// ---- Cafés ----

@Composable
fun CafeScreen(viewModel: AppViewModel, id: Long) {
    val today by viewModel.today.collectAsStateWithLifecycle()
    val loaded = load(id) { viewModel.repository.observeCafe(id) }
    // Null follows the current day.
    var from by rememberSaveable { mutableStateOf<String?>(null) }
    var to by rememberSaveable { mutableStateOf<String?>(null) }
    val start = from?.let(LocalDate::parse) ?: today
    val end = to?.let(LocalDate::parse) ?: today
    val problem = periodError(start, end, today)
    val history = load(id, start, end) { viewModel.repository.observeCafeOrders(id, start, end) }
    val orders = if (problem == null) history.value.orEmpty() else emptyList()
    val cafe = loaded.value

    ListPage(cafe?.nom ?: "Fiche café") {
        if (cafe == null) {
            item(key = "etat") { if (loaded.ready) MutedText(Messages.NOT_FOUND) else LoadStatus(loaded) }
            return@ListPage
        }
        item(key = "fiche") {
            TwoPanes(
                first = { CafeDetails(viewModel, cafe) },
                second = {
                    AppCard {
                        SectionTitle("Historique de la période")
                        ButtonRow {
                            DateField("Du", start, { from = it.toString() }, max = today)
                            DateField("Au", end, { to = it.toString() }, max = today)
                        }
                        SecondaryButton("Aujourd’hui") {
                            from = null
                            to = null
                        }
                        if (problem != null) ErrorText(problem)
                        Fact("Commandes", "${orders.size}")
                        Fact("Total hors annulées", formatPrice(totalCentimes(orders)))
                        ButtonRow {
                            SecondaryButton("Imprimer le récapitulatif", enabled = problem == null) { viewModel.printPeriod(id, start, end) }
                            SecondaryButton("Exporter la période vers Excel", enabled = problem == null) {
                                viewModel.export(ExportRequest.CafeHistory(id, start.toString(), end.toString()))
                            }
                        }
                    }
                },
            )
        }
        if (!history.ready) item(key = "etat-historique") { LoadStatus(history) }
        if (history.ready && problem == null && orders.isEmpty()) {
            item(key = "vide") { MutedText("Aucune commande sur cette période.") }
        }
        items(orders, key = { it.id }) { OrderRow(viewModel, it, today) }
    }
}

@Composable
private fun CafeDetails(viewModel: AppViewModel, cafe: Cafe) {
    var removing by rememberSaveable { mutableStateOf(false) }
    AppCard {
        Fact("Téléphone", cafe.telephone)
        Text("Commande habituelle", style = MaterialTheme.typography.titleMedium)
        Text(cafe.commandeHabituelle)
        Fact("Prix habituel", formatPrice(cafe.prixHabituelCentimes))
        if (!cafe.actif) ErrorText("Retiré de la liste quotidienne.")
        ButtonRow {
            if (cafe.actif) PrimaryButton("Ajouter une commande supplémentaire") { viewModel.go(Route.Extra(cafe.id)) }
            SecondaryButton("Modifier") { viewModel.go(Route.CafeForm(cafe.id)) }
            if (cafe.actif) {
                SecondaryButton("Retirer de la liste", danger = true) { removing = true }
            } else {
                SecondaryButton("Remettre dans la liste") { viewModel.run { viewModel.repository.setCafeActive(cafe.id, true) } }
            }
        }
    }
    if (removing) {
        ConfirmDialog(
            title = "Retirer ${cafe.nom} ?",
            text = "Le café sera retiré des commandes quotidiennes. Son historique sera conservé.",
            confirm = "Retirer",
            danger = true,
            onDismiss = { removing = false },
        ) { viewModel.run { viewModel.repository.setCafeActive(cafe.id, false) } }
    }
}

@Composable
fun CafeFormScreen(viewModel: AppViewModel, id: Long?) {
    if (id == null) {
        CafeForm(viewModel, null)
        return
    }
    val loaded = load(id) { viewModel.repository.observeCafe(id) }
    val cafe = loaded.value
    if (cafe == null) {
        ListPage("Modifier le café") { item { if (loaded.ready) MutedText(Messages.NOT_FOUND) else LoadStatus(loaded) } }
    } else {
        CafeForm(viewModel, cafe)
    }
}

@Composable
private fun CafeForm(viewModel: AppViewModel, cafe: Cafe?) {
    val oldPrice = cafe?.let { priceInput(it.prixHabituelCentimes) }.orEmpty()
    var telephone by rememberSaveable { mutableStateOf(cafe?.telephone.orEmpty()) }
    var nom by rememberSaveable { mutableStateOf(cafe?.nom.orEmpty()) }
    var contenu by rememberSaveable { mutableStateOf(cafe?.commandeHabituelle.orEmpty()) }
    var prix by rememberSaveable { mutableStateOf(oldPrice) }
    var attempted by rememberSaveable { mutableStateOf(false) }
    val errors = validateContact(ContactInput(nom, "", telephone), isCafe = true) + validateDraft(contenu, prix, usual = true)
    val shown = if (attempted) errors else emptyMap()
    val changed =
        telephone != cafe?.telephone.orEmpty() || nom != cafe?.nom.orEmpty() ||
            contenu != cafe?.commandeHabituelle.orEmpty() || prix != oldPrice

    ConfirmLeaving(changed, viewModel::back)
    FormPage(
        title = if (cafe == null) "Nouveau café" else "Modifier le café",
        actions = {
            FormProblem(shown, Modifier.weight(1f))
            PrimaryButton("Enregistrer") {
                attempted = true
                if (errors.isEmpty()) {
                    viewModel.run {
                        viewModel.repository.saveCafe(cafe?.id, nom, telephone, contenu, prix)
                        viewModel.back()
                    }
                }
            }
        },
    ) {
        AppCard {
            Field("Nom du café", nom, { nom = it }, kind = FieldKind.NAME, error = shown[FormField.LAST_NAME])
            Field("Téléphone", telephone, { telephone = it }, kind = FieldKind.PHONE, error = shown[FormField.PHONE])
            ContentAndPrice(
                contenu,
                { contenu = it },
                prix,
                { prix = it },
                shown,
                contentLabel = "Commande habituelle",
                priceLabel = "Prix habituel (DH)",
            )
            MutedText("Un changement ne modifie pas les commandes déjà enregistrées.")
        }
    }
}
