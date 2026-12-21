package com.maisonrguig.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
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
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.maisonrguig.app.data.local.CatalogueItemEntity
import com.maisonrguig.app.data.local.TeamEntity
import com.maisonrguig.app.domain.Amounts
import com.maisonrguig.app.domain.BAKERY_TIME_ZONE
import com.maisonrguig.app.domain.DraftValidator
import com.maisonrguig.app.domain.OrderDraft
import com.maisonrguig.app.domain.OrderLineDraft
import com.maisonrguig.app.domain.OrderSearch
import com.maisonrguig.app.domain.PassageDraft
import com.maisonrguig.app.domain.Permission
import com.maisonrguig.app.domain.StaffMember
import com.maisonrguig.app.sync.SyncStatus
import java.time.LocalDate
import java.time.ZoneId

@Composable
fun HomeScreen(viewModel: HomeViewModel) {
    val tabletState by viewModel.tabletState.collectAsStateWithLifecycle()
    val isSaving by viewModel.isSaving.collectAsStateWithLifecycle()

    Scaffold(containerColor = MaterialTheme.colorScheme.background) { padding ->
        Box(Modifier.padding(padding).fillMaxSize()) {
            when (val state = tabletState) {
                TabletState.Loading -> CircularProgressIndicator(Modifier.align(Alignment.Center))
                TabletState.NotProvisioned -> {
                    val feedback by viewModel.setupFeedback.collectAsStateWithLifecycle()
                    TabletSetup(isSaving = isSaving, feedback = feedback, onSubmit = viewModel::provisionTablet)
                }
                is TabletState.NeedsEnrollment -> {
                    val feedback by viewModel.setupFeedback.collectAsStateWithLifecycle()
                    TabletSignIn(
                        isSaving = isSaving,
                        feedback = feedback,
                        existingCode = state.existingCode,
                        onSubmit = viewModel::enrollTablet,
                    )
                }
                is TabletState.Ready -> {
                    val staff by viewModel.currentStaff.collectAsStateWithLifecycle()
                    when (val person = staff) {
                        null -> {
                            val candidates by viewModel.signInCandidates.collectAsStateWithLifecycle()
                            val feedback by viewModel.staffFeedback.collectAsStateWithLifecycle()
                            val banner by viewModel.syncBanner.collectAsStateWithLifecycle()
                            val syncing by viewModel.isSyncing.collectAsStateWithLifecycle()
                            StaffPicker(
                                tabletCode = state.code,
                                candidates = candidates,
                                isChecking = isSaving,
                                feedback = feedback,
                                banner = banner,
                                isSyncing = syncing,
                                onUnlock = viewModel::unlockStaff,
                                onSyncNow = viewModel::syncNow,
                            )
                        }
                        else -> MainContent(viewModel = viewModel, tabletCode = state.code, staff = person, isSaving = isSaving)
                    }
                }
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

/** What the left-hand menu offers; each role sees only its own sections (PROJECT_PLAN.md §8). */
private enum class HomeSection { DASHBOARD, NEW, PASSAGES, CATALOGUE }

private fun sectionsFor(staff: StaffMember): List<HomeSection> =
    buildList {
        if (staff.may(Permission.CREATE_ORDER)) add(HomeSection.DASHBOARD)
        if (staff.may(Permission.CREATE_ORDER) || staff.may(Permission.CREATE_PASSAGE)) add(HomeSection.NEW)
        if (staff.may(Permission.CREATE_PASSAGE) || staff.may(Permission.COMPLETE_WORK)) add(HomeSection.PASSAGES)
        if (staff.may(Permission.MANAGE_CATALOGUE)) add(HomeSection.CATALOGUE)
    }

private fun HomeSection.label(staff: StaffMember): String =
    when (this) {
        HomeSection.DASHBOARD -> if (staff.may(Permission.COLLECT_ORDER)) "Tableau de bord" else "Commandes"
        HomeSection.NEW -> if (staff.may(Permission.CREATE_PASSAGE)) "Nouvelle saisie" else "Nouvelle commande"
        HomeSection.PASSAGES -> "Production passage"
        HomeSection.CATALOGUE -> "Catalogue"
    }

@Composable
private fun MainContent(viewModel: HomeViewModel, tabletCode: String, staff: StaffMember, isSaving: Boolean) {
    val manager: ManagerViewModel = viewModel(factory = ManagerViewModel.Factory)
    val orderFeedback by viewModel.orderFeedback.collectAsStateWithLifecycle()
    val passageFeedback by viewModel.passageFeedback.collectAsStateWithLifecycle()
    val banner by viewModel.syncBanner.collectAsStateWithLifecycle()
    val syncing by viewModel.isSyncing.collectAsStateWithLifecycle()
    val catalogue by manager.catalogue.collectAsStateWithLifecycle()
    val teams by manager.teams.collectAsStateWithLifecycle()
    // Collected here so customer lookup in the order form always has the current orders.
    val orders by manager.orders.collectAsStateWithLifecycle()
    val openOrderId by manager.openOrderId.collectAsStateWithLifecycle()
    val sections = sectionsFor(staff)
    var chosen by rememberSaveable { mutableStateOf(HomeSection.DASHBOARD) }
    // Each section keeps its unsaved state (for example an order draft) while another one is shown.
    val sectionStates = rememberSaveableStateHolder()

    Column(Modifier.fillMaxSize().padding(16.dp)) {
        StaffBar(
            tabletCode = tabletCode,
            staff = staff,
            onSwitch = {
                manager.closeOrder()
                viewModel.lockStaff()
            },
        )
        SyncBannerView(banner = banner, isSyncing = syncing, onSyncNow = viewModel::syncNow)
        Spacer(Modifier.height(12.dp))
        if (sections.isEmpty()) {
            Text(
                "Votre rôle n'a pas de saisie sur cette tablette. La file de production de votre équipe " +
                    "arrive dans une prochaine version ; en attendant, le manager vous transmet le travail.",
            )
            return@Column
        }
        val section = if (chosen in sections) chosen else sections.first()
        Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(20.dp)) {
            Column(Modifier.width(220.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                sections.forEach { entry ->
                    SectionButton(entry.label(staff), selected = entry == section && openOrderId == null) {
                        manager.closeOrder()
                        chosen = entry
                    }
                }
            }
            Box(Modifier.weight(1f).fillMaxSize()) {
                if (openOrderId != null) {
                    BackHandler(onBack = manager::closeOrder)
                    OrderDetailScreen(manager = manager, staff = staff, onBack = manager::closeOrder)
                } else {
                    sectionStates.SaveableStateProvider(section.name) {
                        when (section) {
                            HomeSection.DASHBOARD -> DashboardScreen(manager, onNewOrder = { chosen = HomeSection.NEW })
                            HomeSection.NEW ->
                                FormsPane(
                                    isSaving = isSaving,
                                    orderFeedback = orderFeedback,
                                    passageFeedback = passageFeedback,
                                    onSaveOrder = viewModel::saveOrder,
                                    onSavePassage = viewModel::savePassageRequest,
                                    allowOrders = staff.may(Permission.CREATE_ORDER),
                                    allowPassages = staff.may(Permission.CREATE_PASSAGE),
                                    catalogue = catalogue,
                                    teams = teams,
                                    knownCustomers = { phone -> knownCustomers(orders, phone) },
                                    modifier = Modifier.widthIn(max = 980.dp),
                                )
                            HomeSection.PASSAGES -> PassageListScreen(manager, staff)
                            HomeSection.CATALOGUE -> CatalogueScreen(manager)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SectionButton(label: String, selected: Boolean, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(14.dp),
        color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surface,
        contentColor = if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.fillMaxWidth().heightIn(min = 64.dp),
    ) {
        Box(Modifier.padding(horizontal = 16.dp, vertical = 18.dp)) {
            Text(label, style = MaterialTheme.typography.titleMedium)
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
    allowOrders: Boolean = true,
    allowPassages: Boolean = true,
    catalogue: List<CatalogueItemEntity> = emptyList(),
    teams: List<TeamEntity> = emptyList(),
    knownCustomers: (String) -> List<KnownCustomer> = { emptyList() },
) {
    var chosenMode by rememberSaveable { mutableStateOf(if (allowOrders) FormMode.ORDER else FormMode.PASSAGE) }
    // Only modes the signed-in role allows can be shown, even after a staff switch.
    val mode =
        when {
            chosenMode == FormMode.ORDER && !allowOrders -> FormMode.PASSAGE
            chosenMode == FormMode.PASSAGE && !allowPassages -> FormMode.ORDER
            else -> chosenMode
        }
    val formStates = rememberSaveableStateHolder()
    Column(modifier.verticalScroll(rememberScrollState())) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (allowOrders) ModeButton("Commande client", selected = mode == FormMode.ORDER) { chosenMode = FormMode.ORDER }
            if (allowPassages) ModeButton("Production passage", selected = mode == FormMode.PASSAGE) { chosenMode = FormMode.PASSAGE }
        }
        Spacer(Modifier.height(12.dp))
        formStates.SaveableStateProvider(mode.name) {
            when (mode) {
                FormMode.ORDER ->
                    OrderForm(
                        isSaving = isSaving,
                        feedback = orderFeedback,
                        onSave = onSaveOrder,
                        catalogue = catalogue,
                        teams = teams,
                        knownCustomers = knownCustomers,
                    )
                FormMode.PASSAGE -> PassageForm(isSaving = isSaving, feedback = passageFeedback, onSave = onSavePassage, teams = teams)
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

/**
 * Customer order entry. Articles come from the downloaded catalogue (works offline) or are typed
 * by hand; a manual article is never added to the catalogue. The catalogue price is only a
 * suggestion: the agreed price stays editable, and the team defaults to the article's team.
 */
@Composable
internal fun OrderForm(
    isSaving: Boolean,
    feedback: FormFeedback?,
    onSave: (OrderDraft, () -> Unit) -> Unit,
    catalogue: List<CatalogueItemEntity> = emptyList(),
    teams: List<TeamEntity> = emptyList(),
    knownCustomers: (String) -> List<KnownCustomer> = { emptyList() },
) {
    // rememberSaveable keeps the unsaved draft, with every article line, across rotation.
    var draft by rememberSaveable(stateSaver = OrderDraftSaver) { mutableStateOf(OrderDraft()) }
    var pickingFor by rememberSaveable { mutableStateOf(-1) }
    val activeCatalogue = catalogue.filter { it.active }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        TextButton(onClick = { draft = fictionalOrder() }) { Text("Remplir avec un exemple fictif") }
        Field("Téléphone", draft.customerPhone, KeyboardType.Phone) { draft = draft.copy(customerPhone = it) }
        val matches = knownCustomers(draft.customerPhone).filter { it.name != draft.customerName.trim() }
        if (matches.isNotEmpty()) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Client connu :", color = MaterialTheme.colorScheme.onSurfaceVariant)
                matches.take(3).forEach { customer ->
                    OutlinedButton(onClick = { draft = draft.copy(customerName = customer.name) }) {
                        Text("${customer.name} (${customer.orderCount} commande(s))")
                    }
                }
            }
        }
        Field("Nom complet du client", draft.customerName) { draft = draft.copy(customerName = it) }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Field("Date de retrait (JJ/MM/AAAA)", draft.pickupDate, modifier = Modifier.weight(1f)) {
                draft = draft.copy(pickupDate = it)
            }
            val today = LocalDate.now(ZoneId.of(BAKERY_TIME_ZONE))
            TextButton(onClick = { draft = draft.copy(pickupDate = today.format(DraftValidator.DATE_FORMAT)) }) { Text("Aujourd'hui") }
            TextButton(onClick = { draft = draft.copy(pickupDate = today.plusDays(1).format(DraftValidator.DATE_FORMAT)) }) { Text("Demain") }
            Field("Heure (HH:MM)", draft.pickupTime, modifier = Modifier.weight(1f)) { draft = draft.copy(pickupTime = it) }
        }
        Field("Description", draft.description, singleLine = false) { draft = draft.copy(description = it) }

        draft.lines.forEachIndexed { index, line ->
            HorizontalDivider()
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Article ${index + 1}", style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                if (activeCatalogue.isNotEmpty()) {
                    OutlinedButton(onClick = { pickingFor = index }) { Text("Choisir dans le catalogue") }
                }
            }
            OrderLineFields(line, catalogue, teams) { updated ->
                draft = draft.copy(lines = draft.lines.toMutableList().also { it[index] = updated })
            }
            if (draft.lines.size > 1) {
                TextButton(onClick = { draft = draft.copy(lines = draft.lines.filterIndexed { i, _ -> i != index }) }) {
                    Text("Retirer l'article ${index + 1}")
                }
            }
        }
        TextButton(onClick = { draft = draft.copy(lines = draft.lines + OrderLineDraft()) }) { Text("+ Ajouter un article") }
        draftTotal(draft)?.let { total ->
            Text("Total de la commande : ${Amounts.formatMad(total)}", style = MaterialTheme.typography.titleLarge)
        }
        FeedbackText(feedback)
        Button(
            onClick = { onSave(draft) { draft = OrderDraft() } },
            enabled = !isSaving,
            modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp),
        ) {
            Text(if (isSaving) "Enregistrement…" else "Enregistrer la commande")
        }
        Text(
            "L'enregistrement fonctionne sans connexion : la commande garde son numéro et sera envoyée dès que possible.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
    val target = pickingFor
    if (target in draft.lines.indices) {
        CataloguePicker(
            articles = activeCatalogue,
            onPick = { item ->
                pickingFor = -1
                draft = draft.copy(lines = draft.lines.toMutableList().also { it[target] = it[target].fromCatalogue(item) })
            },
            onDismiss = { pickingFor = -1 },
        )
    }
}

/** Fills a line from a catalogue article: name, unit, suggested price, and default team, all still editable. */
private fun OrderLineDraft.fromCatalogue(item: CatalogueItemEntity): OrderLineDraft =
    copy(
        articleName = item.name,
        unit = item.unit,
        unitPrice = Amounts.formatPrice(item.suggestedUnitPriceCentimes),
        teamCode = item.defaultTeamCode.orEmpty(),
        catalogueItemId = item.id,
        quantity = quantity.ifBlank { "1" },
    )

/** The total of the lines typed so far, or null while any line is incomplete. */
private fun draftTotal(draft: OrderDraft): Long? {
    val totals =
        draft.lines.filterNot { it.articleName.isBlank() && it.quantity.isBlank() && it.unitPrice.isBlank() }.map { line ->
            val quantity = Amounts.parseScaled(line.quantity, Amounts.QUANTITY_SCALE)?.takeIf { it > 0 } ?: return null
            val price = Amounts.parseScaled(line.unitPrice, Amounts.CENTIMES_SCALE) ?: return null
            Amounts.lineTotalCentimesOrNull(price, quantity) ?: return null
        }
    return if (totals.isEmpty()) null else Amounts.sumOrNull(totals)
}

@Composable
private fun OrderLineFields(
    line: OrderLineDraft,
    catalogue: List<CatalogueItemEntity>,
    teams: List<TeamEntity>,
    onChange: (OrderLineDraft) -> Unit,
) {
    val linked = catalogue.firstOrNull { it.id == line.catalogueItemId }
    if (linked != null) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                "Catalogue : ${linked.name} · prix suggéré ${Amounts.formatMad(linked.suggestedUnitPriceCentimes)} " +
                    "(le prix convenu reste modifiable)",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f),
            )
            TextButton(onClick = { onChange(line.copy(catalogueItemId = "")) }) { Text("Passer en saisie manuelle") }
        }
    } else if (line.catalogueItemId.isBlank() && line.articleName.isNotBlank()) {
        Text("Saisie manuelle : l'article n'est pas ajouté au catalogue.", color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    Field("Article", line.articleName) { onChange(line.copy(articleName = it)) }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Field("Quantité", line.quantity, KeyboardType.Decimal, Modifier.weight(1f)) { onChange(line.copy(quantity = it)) }
        Field("Unité", line.unit, modifier = Modifier.weight(1f)) { onChange(line.copy(unit = it)) }
        Field("Prix unitaire (MAD)", line.unitPrice, KeyboardType.Decimal, Modifier.weight(1f)) {
            onChange(line.copy(unitPrice = it))
        }
    }
    val quantity = Amounts.parseScaled(line.quantity, Amounts.QUANTITY_SCALE)?.takeIf { it > 0 }
    val price = Amounts.parseScaled(line.unitPrice, Amounts.CENTIMES_SCALE)
    if (quantity != null && price != null) {
        Amounts.lineTotalCentimesOrNull(price, quantity)?.let { Text("Montant de la ligne : ${Amounts.formatMad(it)}") }
    }
    if (teams.isEmpty()) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Field("Instructions", line.instructions, modifier = Modifier.weight(2f)) { onChange(line.copy(instructions = it)) }
            Field("Équipe", line.teamCode, modifier = Modifier.weight(1f)) { onChange(line.copy(teamCode = it)) }
        }
    } else {
        Field("Instructions", line.instructions) { onChange(line.copy(instructions = it)) }
        Text("Équipe responsable", style = MaterialTheme.typography.titleSmall)
        TeamChips(teams = teams, selected = line.teamCode) { onChange(line.copy(teamCode = it)) }
    }
}

/** Active catalogue articles, searchable by name or category. */
@Composable
private fun CataloguePicker(articles: List<CatalogueItemEntity>, onPick: (CatalogueItemEntity) -> Unit, onDismiss: () -> Unit) {
    var filter by rememberSaveable { mutableStateOf("") }
    Dialog(onDismissRequest = onDismiss) {
        Surface(shape = RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.surface, modifier = Modifier.widthIn(max = 640.dp)) {
            Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("Choisir un article", style = MaterialTheme.typography.titleLarge)
                OutlinedTextField(
                    value = filter,
                    onValueChange = { filter = it },
                    label = { Text("Rechercher dans le catalogue") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                val shown = articles.filter { OrderSearch.fold(it.name + " " + it.category.orEmpty()).contains(OrderSearch.fold(filter.trim())) }
                LazyColumn(Modifier.heightIn(max = 420.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(shown, key = { it.id }) { item ->
                        Surface(
                            onClick = { onPick(item) },
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.surfaceVariant,
                            modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp),
                        ) {
                            Row(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text(item.name, style = MaterialTheme.typography.titleMedium)
                                    Text(
                                        listOfNotNull(item.category, item.unit, item.defaultTeamCode?.let { "équipe $it" }).joinToString(" · "),
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                Text(Amounts.formatMad(item.suggestedUnitPriceCentimes))
                            }
                        }
                    }
                }
                TextButton(onClick = onDismiss, modifier = Modifier.align(Alignment.End)) { Text("Annuler") }
            }
        }
    }
}

@Composable
internal fun PassageForm(
    isSaving: Boolean,
    feedback: FormFeedback?,
    onSave: (PassageDraft, () -> Unit) -> Unit,
    teams: List<TeamEntity> = emptyList(),
) {
    var draft by rememberSaveable(stateSaver = PassageDraftSaver) { mutableStateOf(PassageDraft()) }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Production pour la vitrine : sans client ni prix.", style = MaterialTheme.typography.bodyMedium)
        TextButton(onClick = { draft = fictionalPassage() }) { Text("Remplir avec un exemple fictif") }
        Field("Article", draft.articleName) { draft = draft.copy(articleName = it) }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Field("Quantité", draft.quantity, KeyboardType.Decimal, Modifier.weight(1f)) { draft = draft.copy(quantity = it) }
            Field("Unité", draft.unit, modifier = Modifier.weight(1f)) { draft = draft.copy(unit = it) }
            if (teams.isEmpty()) Field("Équipe", draft.teamCode, modifier = Modifier.weight(1f)) { draft = draft.copy(teamCode = it) }
        }
        if (teams.isNotEmpty()) {
            Text("Équipe responsable", style = MaterialTheme.typography.titleSmall)
            TeamChips(teams = teams, selected = draft.teamCode) { draft = draft.copy(teamCode = it) }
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
internal fun FeedbackText(feedback: FormFeedback?) {
    if (feedback == null) return
    val color = if (feedback.isError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
    Column {
        feedback.messages.forEach { message -> Text(message, color = color) }
    }
}

/** A server refusal is an error; a record kept from before the update is only information. */
@Composable
internal fun problemColor(status: SyncStatus): Color =
    if (status == SyncStatus.LOCAL_ONLY) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error

@Composable
internal fun SyncBadge(status: SyncStatus) {
    val (label, background, foreground) =
        when (status) {
            SyncStatus.LOCAL_PENDING -> Triple("En attente de synchronisation", Color(0xFFFFE0B2), Color(0xFF4E342E))
            SyncStatus.SYNCING -> Triple("Synchronisation…", Color(0xFFBBDEFB), Color(0xFF0D47A1))
            SyncStatus.SYNCED -> Triple("Synchronisée", Color(0xFFC8E6C9), Color(0xFF1B5E20))
            SyncStatus.NEEDS_ATTENTION -> Triple(NEEDS_ATTENTION_LABEL, Color(0xFFFFCDD2), Color(0xFFB71C1C))
            SyncStatus.LOCAL_ONLY -> Triple(LOCAL_ONLY_LABEL, Color(0xFFE0E0E0), Color(0xFF424242))
            SyncStatus.MISSING_COMMAND -> Triple("Erreur : envoi non programmé", Color(0xFFFFCDD2), Color(0xFFB71C1C))
        }
    Surface(color = background, contentColor = foreground, shape = RoundedCornerShape(50)) {
        Text(label, modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp), style = MaterialTheme.typography.labelMedium)
    }
}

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
