package com.maisonrguig.app.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.maisonrguig.app.orders.CafeNature
import com.maisonrguig.app.orders.ContactInput
import com.maisonrguig.app.orders.DraftInput
import com.maisonrguig.app.orders.FormErrors
import com.maisonrguig.app.orders.FormField
import com.maisonrguig.app.orders.Messages
import com.maisonrguig.app.orders.Order
import com.maisonrguig.app.orders.OrderType
import com.maisonrguig.app.orders.formatDay
import com.maisonrguig.app.orders.fullName
import com.maisonrguig.app.orders.normalizePhone
import com.maisonrguig.app.orders.priceInput
import com.maisonrguig.app.orders.validateContact
import com.maisonrguig.app.orders.validateDraft
import com.maisonrguig.app.orders.validateNewDate
import java.time.LocalDate
import java.util.UUID

/** Keeps the button next to a sentence saying what is missing, since the field may be off screen. */
@Composable
fun FormProblem(errors: FormErrors, modifier: Modifier = Modifier) {
    val count = errors.size
    if (count > 0) {
        Text(
            if (count == 1) errors.values.first() else "$count champs à corriger",
            modifier,
            color = Colors.Danger,
            style = MaterialTheme.typography.titleMedium,
        )
    }
}

@Composable
fun ContentAndPrice(
    contenu: String,
    onContenu: (String) -> Unit,
    prix: String,
    onPrix: (String) -> Unit,
    errors: FormErrors,
    contentLabel: String = "Détails de la commande",
    priceLabel: String = "Prix total (DH)",
) {
    Field(
        contentLabel,
        contenu,
        onContenu,
        kind = FieldKind.LONG,
        placeholder = "Articles, quantités et consignes",
        error = errors[FormField.CONTENT],
    )
    Field(priceLabel, prix, onPrix, kind = FieldKind.PRICE, error = errors[FormField.PRICE], last = true)
}

@Composable
fun NewOrderScreen(viewModel: AppViewModel) {
    val repository = viewModel.repository
    val today by viewModel.today.collectAsStateWithLifecycle()
    var telephone by rememberSaveable { mutableStateOf("") }
    var nom by rememberSaveable { mutableStateOf("") }
    var prenom by rememberSaveable { mutableStateOf("") }
    var clientId by rememberSaveable { mutableStateOf<Long?>(null) }
    var date by rememberSaveable { mutableStateOf(today.toString()) }
    var contenu by rememberSaveable { mutableStateOf("") }
    var prix by rememberSaveable { mutableStateOf("") }
    var attempted by rememberSaveable { mutableStateOf(false) }
    val submission = rememberSaveable { UUID.randomUUID().toString() }

    val query = if (clientId == null) telephone else ""
    val matches = load(query) { repository.suggestClients(query) }.value.orEmpty()
    val known = clientId == null && matches.any { it.telephoneNormalise == normalizePhone(telephone) }

    val contact = ContactInput(nom, prenom, telephone)
    val pickup = LocalDate.parse(date)
    val dateErrors = validateNewDate(pickup, today)
    val errors: FormErrors =
        buildMap {
            if (clientId == null) putAll(validateContact(contact, isCafe = false))
            if (known) put(FormField.PHONE, Messages.PHONE_KNOWN)
            putAll(dateErrors)
            putAll(validateDraft(contenu, prix))
        }
    // A passed date and a known number are explained at once; the rest only after a first try.
    val shown = if (attempted) errors else errors.filter { (field, text) -> field in dateErrors || text == Messages.PHONE_KNOWN }

    ConfirmLeaving(listOf(telephone, nom, prenom, contenu, prix).any { it.isNotBlank() }, viewModel::back)
    FormPage(
        title = Route.NewOrder.title,
        actions = {
            if (attempted) FormProblem(errors, Modifier.weight(1f))
            PrimaryButton("Valider et imprimer") {
                attempted = true
                if (errors.isEmpty()) {
                    viewModel.run {
                        val saved = repository.createIndividual(contact, DraftInput(contenu, prix, pickup), clientId, submission)
                        viewModel.finish(listOf(saved), batch = false)
                    }
                }
            }
        },
    ) {
        TwoPanes(
            first = {
                AppCard {
                    SectionTitle("Client")
                    Field(
                        "Téléphone",
                        telephone,
                        { telephone = it },
                        kind = FieldKind.PHONE,
                        error = shown[FormField.PHONE],
                        enabled = clientId == null,
                    )
                    if (clientId == null && matches.isNotEmpty()) {
                        MutedText("Clients enregistrés avec ce numéro :")
                        ButtonRow {
                            matches.forEach { client ->
                                SecondaryButton("${client.fullName} · ${client.telephone}") {
                                    clientId = client.id
                                    telephone = client.telephone
                                    nom = client.nom
                                    prenom = client.prenom
                                }
                            }
                        }
                    }
                    Field("Nom", nom, { nom = it }, kind = FieldKind.NAME, error = shown[FormField.LAST_NAME], enabled = clientId == null)
                    Field(
                        "Prénom",
                        prenom,
                        { prenom = it },
                        kind = FieldKind.NAME,
                        error = shown[FormField.FIRST_NAME],
                        enabled = clientId == null,
                    )
                    if (clientId != null) {
                        SecondaryButton("Changer de client") {
                            clientId = null
                            telephone = ""
                            nom = ""
                            prenom = ""
                        }
                    }
                }
            },
            second = {
                AppCard {
                    SectionTitle("Commande")
                    DateField("Date de récupération", pickup, { date = it.toString() }, min = today, error = shown[FormField.DATE])
                    ButtonRow {
                        Choice("Aujourd’hui", pickup == today) { date = today.toString() }
                        Choice("Demain", pickup == today.plusDays(1)) { date = today.plusDays(1).toString() }
                    }
                    ContentAndPrice(contenu, { contenu = it }, prix, { prix = it }, shown)
                }
            },
        )
    }
}

@Composable
fun ExtraScreen(viewModel: AppViewModel, cafeId: Long) {
    val repository = viewModel.repository
    val today by viewModel.today.collectAsStateWithLifecycle()
    val cafe = load(cafeId) { repository.observeCafe(cafeId) }
    var contenu by rememberSaveable { mutableStateOf("") }
    var prix by rememberSaveable { mutableStateOf("") }
    var attempted by rememberSaveable { mutableStateOf(false) }
    val submission = rememberSaveable { UUID.randomUUID().toString() }
    val errors = validateDraft(contenu, prix)
    val shown = if (attempted) errors else emptyMap()

    ConfirmLeaving(contenu.isNotBlank() || prix.isNotBlank(), viewModel::back)
    FormPage(
        title = "Commande supplémentaire",
        actions = {
            FormProblem(shown, Modifier.weight(1f))
            PrimaryButton("Valider et imprimer") {
                attempted = true
                if (errors.isEmpty()) {
                    viewModel.run {
                        val saved = repository.createExtra(cafeId, contenu, prix, submission)
                        viewModel.finish(listOf(saved), batch = false)
                    }
                }
            }
        },
    ) {
        LoadStatus(cafe)
        AppCard {
            SectionTitle(cafe.value?.nom.orEmpty())
            MutedText("Récupération aujourd’hui, ${formatDay(today)} · un seul bon café, sans bon laboratoire")
            ContentAndPrice(contenu, { contenu = it }, prix, { prix = it }, shown)
        }
    }
}

@Composable
fun EditOrderScreen(viewModel: AppViewModel, id: Long) {
    val loaded = load(id) { viewModel.repository.observeOrder(id) }
    val order = loaded.value
    if (order == null) {
        ListPage("Modifier la commande") { item { if (loaded.ready) MutedText(Messages.NOT_FOUND) else LoadStatus(loaded) } }
    } else {
        EditOrderForm(viewModel, order)
    }
}

@Composable
private fun EditOrderForm(viewModel: AppViewModel, order: Order) {
    val isCafe = order.type == OrderType.CAFE
    var telephone by rememberSaveable { mutableStateOf(order.telephone) }
    var nom by rememberSaveable { mutableStateOf(order.nom) }
    var prenom by rememberSaveable { mutableStateOf(order.prenom) }
    var date by rememberSaveable { mutableStateOf(order.dateRecuperation) }
    var contenu by rememberSaveable { mutableStateOf(order.contenu) }
    var prix by rememberSaveable { mutableStateOf(priceInput(order.prixCentimes)) }
    val contact = ContactInput(nom, prenom, telephone)
    val errors = validateContact(contact, isCafe) + validateDraft(contenu, prix)
    val changed =
        telephone != order.telephone || nom != order.nom || prenom != order.prenom ||
            date != order.dateRecuperation || contenu != order.contenu || prix != priceInput(order.prixCentimes)

    ConfirmLeaving(changed, viewModel::back)
    FormPage(
        title = "Modifier la commande n°${order.id}",
        actions = {
            FormProblem(errors, Modifier.weight(1f))
            PrimaryButton("Enregistrer les modifications", enabled = errors.isEmpty()) {
                viewModel.run {
                    viewModel.repository.updateOrder(order.id, contact, DraftInput(contenu, prix, LocalDate.parse(date)))
                    viewModel.back()
                }
            }
        },
    ) {
        TwoPanes(
            first = {
                AppCard {
                    SectionTitle(if (isCafe) "Café" else "Client")
                    MutedText("Ces coordonnées changent sur ce bon seulement, pas dans le répertoire.")
                    Field("Téléphone", telephone, { telephone = it }, kind = FieldKind.PHONE, error = errors[FormField.PHONE])
                    Field(if (isCafe) "Nom du café" else "Nom", nom, { nom = it }, kind = FieldKind.NAME, error = errors[FormField.LAST_NAME])
                    if (!isCafe) Field("Prénom", prenom, { prenom = it }, kind = FieldKind.NAME, error = errors[FormField.FIRST_NAME])
                }
            },
            second = {
                AppCard {
                    SectionTitle("Commande")
                    DateField(
                        "Date de récupération",
                        LocalDate.parse(date),
                        { date = it.toString() },
                        enabled = order.nature != CafeNature.SUPPLEMENTAIRE,
                    )
                    if (order.nature == CafeNature.SUPPLEMENTAIRE) MutedText("La date d’une commande supplémentaire est fixe.")
                    ContentAndPrice(contenu, { contenu = it }, prix, { prix = it }, errors)
                    if (changed) MutedText("Pensez à réimprimer les bons après l’enregistrement.")
                }
            },
        )
    }
}
