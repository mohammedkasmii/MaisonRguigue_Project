package com.maisonrguig.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.maisonrguig.app.data.OrderListItem
import com.maisonrguig.app.data.PassageListItem
import com.maisonrguig.app.domain.Amounts
import com.maisonrguig.app.domain.BAKERY_TIME_ZONE
import com.maisonrguig.app.domain.DraftValidator
import com.maisonrguig.app.domain.OrderDraft
import com.maisonrguig.app.domain.OrderLineDraft
import com.maisonrguig.app.domain.PassageDraft
import com.maisonrguig.app.sync.SyncStatus
import java.time.LocalDate
import java.time.ZoneId

@Composable
fun HomeScreen(viewModel: HomeViewModel) {
    val tabletState by viewModel.tabletState.collectAsStateWithLifecycle()
    val isSaving by viewModel.isSaving.collectAsStateWithLifecycle()

    Scaffold { padding ->
        Box(Modifier.padding(padding).fillMaxSize()) {
            when (val state = tabletState) {
                TabletState.Loading -> CircularProgressIndicator(Modifier.align(Alignment.Center))
                TabletState.NotProvisioned -> {
                    val feedback by viewModel.setupFeedback.collectAsStateWithLifecycle()
                    TabletSetup(isSaving = isSaving, feedback = feedback, onSubmit = viewModel::provisionTablet)
                }
                is TabletState.Ready -> MainContent(viewModel = viewModel, tabletCode = state.code, isSaving = isSaving)
            }
        }
    }
}

@Composable
private fun TabletSetup(isSaving: Boolean, feedback: FormFeedback?, onSubmit: (String) -> Unit) {
    var code by rememberSaveable { mutableStateOf("") }
    Column(
        modifier = Modifier.padding(32.dp).widthIn(max = 560.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text("Configurer cette tablette", style = MaterialTheme.typography.headlineSmall)
        Text(
            "Chaque tablette a un code unique (ex. A, B2) qui préfixe ses numéros de commande. " +
                "Le code ne pourra plus être modifié. Ne réutilisez jamais le code d'une autre tablette, même remplacée.",
        )
        OutlinedTextField(
            value = code,
            onValueChange = { code = it },
            label = { Text("Code tablette") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        FeedbackText(feedback)
        Button(onClick = { onSubmit(code) }, enabled = !isSaving && code.isNotBlank()) {
            Text("Enregistrer le code")
        }
    }
}

private enum class FormMode { ORDER, PASSAGE }

@Composable
private fun MainContent(viewModel: HomeViewModel, tabletCode: String, isSaving: Boolean) {
    val orders by viewModel.orders.collectAsStateWithLifecycle()
    val passages by viewModel.passageRequests.collectAsStateWithLifecycle()
    val orderFeedback by viewModel.orderFeedback.collectAsStateWithLifecycle()
    val passageFeedback by viewModel.passageFeedback.collectAsStateWithLifecycle()

    Column(Modifier.fillMaxSize().padding(16.dp)) {
        Text("Maison Rguig · Tablette $tabletCode", style = MaterialTheme.typography.headlineSmall)
        Text(
            "Version de développement : les enregistrements restent sur cette tablette. " +
                "La synchronisation avec les autres tablettes n'est pas encore active.",
            style = MaterialTheme.typography.bodyMedium,
        )
        Spacer(Modifier.height(12.dp))
        Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(24.dp)) {
            FormsPane(
                isSaving = isSaving,
                orderFeedback = orderFeedback,
                passageFeedback = passageFeedback,
                onSaveOrder = viewModel::saveOrder,
                onSavePassage = viewModel::savePassageRequest,
                modifier = Modifier.weight(1f),
            )
            RecordsPane(orders = orders, passages = passages, modifier = Modifier.weight(1f))
        }
    }
}

/**
 * Order and passage forms behind a mode switch. Both unsaved drafts survive rotation
 * (rememberSaveable) and switching modes (the hidden form's state stays in a SaveableStateHolder).
 */
@Composable
internal fun FormsPane(
    isSaving: Boolean,
    orderFeedback: FormFeedback?,
    passageFeedback: FormFeedback?,
    onSaveOrder: (OrderDraft, () -> Unit) -> Unit,
    onSavePassage: (PassageDraft, () -> Unit) -> Unit,
    modifier: Modifier = Modifier,
) {
    var mode by rememberSaveable { mutableStateOf(FormMode.ORDER) }
    val formStates = rememberSaveableStateHolder()
    Column(modifier.verticalScroll(rememberScrollState())) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ModeButton("Commande client", selected = mode == FormMode.ORDER) { mode = FormMode.ORDER }
            ModeButton("Production passage", selected = mode == FormMode.PASSAGE) { mode = FormMode.PASSAGE }
        }
        Spacer(Modifier.height(12.dp))
        formStates.SaveableStateProvider(mode.name) {
            when (mode) {
                FormMode.ORDER -> OrderForm(isSaving = isSaving, feedback = orderFeedback, onSave = onSaveOrder)
                FormMode.PASSAGE -> PassageForm(isSaving = isSaving, feedback = passageFeedback, onSave = onSavePassage)
            }
        }
    }
}

@Composable
private fun ModeButton(label: String, selected: Boolean, onClick: () -> Unit) {
    if (selected) {
        Button(onClick = onClick) { Text(label) }
    } else {
        OutlinedButton(onClick = onClick) { Text(label) }
    }
}

@Composable
internal fun OrderForm(isSaving: Boolean, feedback: FormFeedback?, onSave: (OrderDraft, () -> Unit) -> Unit) {
    // rememberSaveable keeps the unsaved draft, with every article line, across rotation.
    var draft by rememberSaveable(stateSaver = OrderDraftSaver) { mutableStateOf(OrderDraft()) }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        TextButton(onClick = { draft = fictionalOrder() }) { Text("Remplir avec un exemple fictif") }
        Field("Nom complet du client", draft.customerName) { draft = draft.copy(customerName = it) }
        Field("Téléphone", draft.customerPhone, KeyboardType.Phone) { draft = draft.copy(customerPhone = it) }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Field("Date de retrait (JJ/MM/AAAA)", draft.pickupDate, modifier = Modifier.weight(1f)) {
                draft = draft.copy(pickupDate = it)
            }
            Field("Heure (HH:MM)", draft.pickupTime, modifier = Modifier.weight(1f)) { draft = draft.copy(pickupTime = it) }
        }
        Field("Description", draft.description, singleLine = false) { draft = draft.copy(description = it) }

        draft.lines.forEachIndexed { index, line ->
            HorizontalDivider()
            Text("Article ${index + 1}", style = MaterialTheme.typography.titleSmall)
            OrderLineFields(line) { updated ->
                draft = draft.copy(lines = draft.lines.toMutableList().also { it[index] = updated })
            }
            if (draft.lines.size > 1) {
                TextButton(onClick = { draft = draft.copy(lines = draft.lines.filterIndexed { i, _ -> i != index }) }) {
                    Text("Retirer l'article ${index + 1}")
                }
            }
        }
        TextButton(onClick = { draft = draft.copy(lines = draft.lines + OrderLineDraft()) }) { Text("+ Ajouter un article") }
        FeedbackText(feedback)
        Button(
            onClick = { onSave(draft) { draft = OrderDraft() } },
            enabled = !isSaving,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(if (isSaving) "Enregistrement…" else "Enregistrer la commande")
        }
    }
}

@Composable
private fun OrderLineFields(line: OrderLineDraft, onChange: (OrderLineDraft) -> Unit) {
    Field("Article", line.articleName) { onChange(line.copy(articleName = it)) }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Field("Quantité", line.quantity, KeyboardType.Decimal, Modifier.weight(1f)) { onChange(line.copy(quantity = it)) }
        Field("Unité", line.unit, modifier = Modifier.weight(1f)) { onChange(line.copy(unit = it)) }
        Field("Prix unitaire (MAD)", line.unitPrice, KeyboardType.Decimal, Modifier.weight(1f)) {
            onChange(line.copy(unitPrice = it))
        }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Field("Instructions", line.instructions, modifier = Modifier.weight(2f)) { onChange(line.copy(instructions = it)) }
        Field("Équipe", line.teamCode, modifier = Modifier.weight(1f)) { onChange(line.copy(teamCode = it)) }
    }
}

@Composable
internal fun PassageForm(isSaving: Boolean, feedback: FormFeedback?, onSave: (PassageDraft, () -> Unit) -> Unit) {
    var draft by rememberSaveable(stateSaver = PassageDraftSaver) { mutableStateOf(PassageDraft()) }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Production pour la vitrine : sans client ni prix.", style = MaterialTheme.typography.bodyMedium)
        TextButton(onClick = { draft = fictionalPassage() }) { Text("Remplir avec un exemple fictif") }
        Field("Article", draft.articleName) { draft = draft.copy(articleName = it) }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Field("Quantité", draft.quantity, KeyboardType.Decimal, Modifier.weight(1f)) { draft = draft.copy(quantity = it) }
            Field("Unité", draft.unit, modifier = Modifier.weight(1f)) { draft = draft.copy(unit = it) }
            Field("Équipe", draft.teamCode, modifier = Modifier.weight(1f)) { draft = draft.copy(teamCode = it) }
        }
        Field("Note", draft.note, singleLine = false) { draft = draft.copy(note = it) }
        FeedbackText(feedback)
        Button(
            onClick = { onSave(draft) { draft = PassageDraft() } },
            enabled = !isSaving,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(if (isSaving) "Enregistrement…" else "Enregistrer la demande")
        }
    }
}

@Composable
private fun Field(
    label: String,
    value: String,
    keyboardType: KeyboardType = KeyboardType.Text,
    modifier: Modifier = Modifier.fillMaxWidth(),
    singleLine: Boolean = true,
    onValueChange: (String) -> Unit,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = { Text(label) },
        singleLine = singleLine,
        keyboardOptions = KeyboardOptions(keyboardType = keyboardType),
        modifier = modifier,
    )
}

@Composable
private fun FeedbackText(feedback: FormFeedback?) {
    if (feedback == null) return
    val color = if (feedback.isError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
    Column {
        feedback.messages.forEach { message -> Text(message, color = color) }
    }
}

@Composable
private fun RecordsPane(orders: List<OrderListItem>, passages: List<PassageListItem>, modifier: Modifier) {
    LazyColumn(modifier = modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item { Text("Commandes (${orders.size})", style = MaterialTheme.typography.titleMedium) }
        if (orders.isEmpty()) item { Text("Aucune commande enregistrée sur cette tablette.") }
        items(orders, key = { it.id }) { order ->
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(order.reference, fontWeight = FontWeight.Bold)
                        SyncBadge(order.syncStatus)
                    }
                    Text(order.customerName)
                    Text("Retrait : ${displayDate(order.pickupLocalDate)} à ${order.pickupLocalTime}")
                    Text("Total : ${Amounts.formatMad(order.totalCentimes)}")
                }
            }
        }
        item {
            Spacer(Modifier.height(8.dp))
            Text("Production passage (${passages.size})", style = MaterialTheme.typography.titleMedium)
        }
        if (passages.isEmpty()) item { Text("Aucune demande de passage enregistrée sur cette tablette.") }
        items(passages, key = { it.id }) { request ->
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(request.reference, fontWeight = FontWeight.Bold)
                        SyncBadge(request.syncStatus)
                    }
                    Text("${Amounts.formatQuantity(request.quantityMilli)} ${request.unit} · ${request.articleName}")
                    request.teamCode?.let { Text("Équipe : $it") }
                }
            }
        }
    }
}

@Composable
private fun SyncBadge(status: SyncStatus) {
    val (label, background, foreground) =
        when (status) {
            SyncStatus.LOCAL_PENDING -> Triple("En attente de synchronisation", Color(0xFFFFE0B2), Color(0xFF4E342E))
            SyncStatus.SYNCING -> Triple("Synchronisation…", Color(0xFFBBDEFB), Color(0xFF0D47A1))
            SyncStatus.SYNCED -> Triple("Synchronisée", Color(0xFFC8E6C9), Color(0xFF1B5E20))
            SyncStatus.NEEDS_ATTENTION -> Triple("À vérifier : refusée", Color(0xFFFFCDD2), Color(0xFFB71C1C))
            SyncStatus.MISSING_COMMAND -> Triple("Erreur : envoi non programmé", Color(0xFFFFCDD2), Color(0xFFB71C1C))
        }
    Surface(color = background, contentColor = foreground, shape = RoundedCornerShape(50)) {
        Text(label, modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp), style = MaterialTheme.typography.labelMedium)
    }
}

private fun displayDate(isoDate: String): String =
    runCatching { LocalDate.parse(isoDate).format(DraftValidator.DATE_FORMAT) }.getOrDefault(isoDate)

private fun fictionalOrder(): OrderDraft {
    val tomorrow = LocalDate.now(ZoneId.of(BAKERY_TIME_ZONE)).plusDays(1)
    return OrderDraft(
        customerName = "Client Fictif",
        customerPhone = "0600000000",
        pickupDate = tomorrow.format(DraftValidator.DATE_FORMAT),
        pickupTime = "17:00",
        description = "Commande d'essai (données fictives)",
        lines =
            listOf(
                OrderLineDraft(
                    articleName = "Gâteau d'anniversaire (fictif)",
                    quantity = "1",
                    unit = "pièce",
                    unitPrice = "250,00",
                    instructions = "Inscription : Joyeux anniversaire",
                    teamCode = "PAT",
                ),
                OrderLineDraft(articleName = "Mini-croissants (fictif)", quantity = "30", unit = "pièce", unitPrice = "2,50", teamCode = "VIE"),
            ),
    )
}

private fun fictionalPassage(): PassageDraft =
    PassageDraft(articleName = "Pain au chocolat (fictif)", quantity = "60", unit = "pièce", teamCode = "VIE", note = "Pour la vitrine du matin")
