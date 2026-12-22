package com.maisonrguig.app.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.maisonrguig.app.data.OrderDetail
import com.maisonrguig.app.data.OrderLineDetail
import com.maisonrguig.app.data.OrderListItem
import com.maisonrguig.app.data.PassageListItem
import com.maisonrguig.app.data.local.OrderLifecycle
import com.maisonrguig.app.domain.Amounts
import com.maisonrguig.app.domain.BAKERY_TIME_ZONE
import com.maisonrguig.app.domain.Permission
import com.maisonrguig.app.domain.StaffMember
import com.maisonrguig.app.sync.SyncStatus
import com.maisonrguig.app.ui.theme.CountStyle
import com.maisonrguig.app.ui.theme.MaisonColors
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale

private val FRENCH = Locale.FRANCE
private val DAY_TITLE: DateTimeFormatter = DateTimeFormatter.ofPattern("EEEE d MMMM yyyy", FRENCH)
private val SHORT_DAY: DateTimeFormatter = DateTimeFormatter.ofPattern("dd/MM", FRENCH)
private val STAMP: DateTimeFormatter = DateTimeFormatter.ofPattern("dd/MM/yyyy 'à' HH:mm", FRENCH)

/** The manager's (and caissier's) home: counts by pickup date, then the matching orders. */
@Composable
internal fun DashboardScreen(manager: ManagerViewModel, onNewOrder: () -> Unit) {
    val view by manager.dashboard.collectAsStateWithLifecycle()
    val bucket by manager.bucket.collectAsStateWithLifecycle()
    val query by manager.query.collectAsStateWithLifecycle()
    val now by manager.currentTime.collectAsStateWithLifecycle()

    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Tableau de bord", style = MaterialTheme.typography.headlineSmall)
                Text(
                    now.toLocalDate().format(DAY_TITLE).replaceFirstChar { it.titlecase(FRENCH) } + " · heure d'Oujda " +
                        now.toLocalTime().withSecond(0).withNano(0),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Button(onClick = onNewOrder, modifier = Modifier.heightIn(min = 56.dp)) { Text("+ Nouvelle commande") }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            DashboardBucket.entries.forEach { entry ->
                BucketCard(
                    bucket = entry,
                    count = view.counts[entry] ?: 0,
                    selected = entry == bucket,
                    onClick = { manager.selectBucket(entry) },
                    modifier = Modifier.weight(1f),
                )
            }
        }
        OutlinedTextField(
            value = query,
            onValueChange = manager::search,
            label = { Text("Rechercher : référence, nom du client ou téléphone") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        if (view.orders.isEmpty()) {
            Text(
                if (query.isBlank()) "Aucune commande dans « ${bucket.label} »." else "Aucune commande ne correspond à « $query » dans « ${bucket.label} ».",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxSize()) {
            items(view.orders, key = { it.id }) { order ->
                OrderRow(order = order, now = now, onClick = { manager.openOrder(order.id) })
            }
        }
    }
}

@Composable
private fun BucketCard(bucket: DashboardBucket, count: Int, selected: Boolean, onClick: () -> Unit, modifier: Modifier) {
    val alarming = bucket == DashboardBucket.OVERDUE && count > 0
    val container =
        when {
            alarming -> MaisonColors.OverdueContainer
            selected -> MaterialTheme.colorScheme.primaryContainer
            else -> MaterialTheme.colorScheme.surface
        }
    val content = if (alarming) MaisonColors.Overdue else MaterialTheme.colorScheme.onSurface
    Surface(
        onClick = onClick,
        color = container,
        contentColor = content,
        shape = RoundedCornerShape(16.dp),
        border = BorderStroke(if (selected) 3.dp else 1.dp, if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant),
        modifier = modifier.heightIn(min = 112.dp),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(count.toString(), style = CountStyle)
            Text(bucket.label, style = MaterialTheme.typography.titleMedium)
        }
    }
}

@Composable
private fun OrderRow(order: OrderListItem, now: LocalDateTime, onClick: () -> Unit) {
    val overdue = Dashboard.isOverdue(order, now)
    Card(
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(if (overdue) 2.dp else 1.dp, if (overdue) MaisonColors.Overdue else MaterialTheme.colorScheme.outlineVariant),
    ) {
        Row(Modifier.padding(16.dp).heightIn(min = 56.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.width(150.dp)) {
                Text(pickupLabel(order, now), style = MaterialTheme.typography.titleMedium, color = if (overdue) MaisonColors.Overdue else Color.Unspecified)
                Text(order.reference, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(order.customerName, style = MaterialTheme.typography.titleMedium)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (overdue) Pill("En retard", MaisonColors.OverdueContainer, MaisonColors.Overdue)
                    LifecyclePill(order.lifecycleState, Dashboard.readiness(order), order.doneCount, order.assignedCount)
                    if (order.refreshPending) RefreshPendingPill()
                    if (order.syncStatus != SyncStatus.SYNCED) SyncBadge(order.syncStatus)
                }
            }
            Text(Amounts.formatMad(order.totalCentimes), style = MaterialTheme.typography.titleMedium)
        }
    }
}

@Composable
internal fun Pill(text: String, background: Color, foreground: Color) {
    Surface(color = background, contentColor = foreground, shape = RoundedCornerShape(50)) {
        Text(text, modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp), style = MaterialTheme.typography.labelMedium)
    }
}

@Composable
private fun LifecyclePill(lifecycle: String, readiness: Readiness, done: Int, assigned: Int) {
    when {
        lifecycle == OrderLifecycle.RECUPEREE -> Pill("Récupérée", MaterialTheme.colorScheme.surfaceVariant, MaterialTheme.colorScheme.onSurfaceVariant)
        lifecycle != OrderLifecycle.CONFIRMEE -> Pill(lifecycle.lowercase(), MaterialTheme.colorScheme.surfaceVariant, MaterialTheme.colorScheme.onSurfaceVariant)
        readiness == Readiness.READY -> Pill(readiness.label, MaisonColors.ReadyContainer, MaisonColors.Ready)
        readiness == Readiness.IN_PRODUCTION -> Pill("Production $done/$assigned terminé(s)", MaterialTheme.colorScheme.secondaryContainer, MaterialTheme.colorScheme.onSecondaryContainer)
        else -> Pill(readiness.label, MaterialTheme.colorScheme.secondaryContainer, MaterialTheme.colorScheme.onSecondaryContainer)
    }
}

private fun pickupLabel(order: OrderListItem, now: LocalDateTime): String {
    val pickup = Dashboard.pickupOf(order) ?: return "${order.pickupLocalDate} ${order.pickupLocalTime}"
    val day =
        when (pickup.toLocalDate()) {
            now.toLocalDate() -> "Aujourd'hui"
            now.toLocalDate().plusDays(1) -> "Demain"
            else -> pickup.dayOfWeek.getDisplayName(TextStyle.SHORT, FRENCH).replaceFirstChar { it.titlecase(FRENCH) } + " " + pickup.format(SHORT_DAY)
        }
    return "$day ${order.pickupLocalTime}"
}

/** Every detail of one order, with the manager's actions and the history. */
@Composable
internal fun OrderDetailScreen(manager: ManagerViewModel, staff: StaffMember, onBack: () -> Unit) {
    val detail by manager.openOrder.collectAsStateWithLifecycle()
    val history by manager.history.collectAsStateWithLifecycle()
    val busy by manager.busy.collectAsStateWithLifecycle()
    val feedback by manager.detailFeedback.collectAsStateWithLifecycle()
    val now by manager.currentTime.collectAsStateWithLifecycle()
    var collecting by rememberSaveable { mutableStateOf(false) }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        TextButton(onClick = onBack) { Text("← Retour au tableau de bord") }
        val current = detail
        if (current == null) {
            Text("Commande introuvable sur cette tablette.")
            return@Column
        }
        val order = current.order
        // Done on the server but not downloaded yet counts as done: the server will not ask for a reason.
        val unfinished = current.lines.count { it.needsProduction && !it.isDone && !it.completionPendingRefresh }
        val synced = current.syncStatus == SyncStatus.SYNCED
        val overdue = order.lifecycleState == OrderLifecycle.CONFIRMEE && pickupOf(order.pickupLocalDate, order.pickupLocalTime)?.isBefore(now) == true

        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Commande ${order.reference}", style = MaterialTheme.typography.headlineSmall)
            SyncBadge(current.syncStatus)
            if (overdue) Pill("En retard", MaisonColors.OverdueContainer, MaisonColors.Overdue)
            if (order.lifecycleState == OrderLifecycle.RECUPEREE) {
                Pill("Récupérée", MaterialTheme.colorScheme.surfaceVariant, MaterialTheme.colorScheme.onSurfaceVariant)
            } else if (current.lines.any { it.needsProduction } && unfinished == 0) {
                Pill(Readiness.READY.label, MaisonColors.ReadyContainer, MaisonColors.Ready)
            }
        }
        current.problem?.let { Text(it, color = problemColor(current.syncStatus)) }
        FeedbackText(feedback)

        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Section("Client", Modifier.weight(1f)) {
                Text(order.customerName, style = MaterialTheme.typography.titleMedium)
                Text("Téléphone : ${order.customerPhone}")
            }
            Section("Retrait", Modifier.weight(1f)) {
                Text(
                    pickupOf(order.pickupLocalDate, order.pickupLocalTime)?.let { "${it.toLocalDate().format(DAY_TITLE)} à ${order.pickupLocalTime}" }
                        ?: "${order.pickupLocalDate} ${order.pickupLocalTime}",
                    style = MaterialTheme.typography.titleMedium,
                )
                Text("Heure d'Oujda (${order.pickupTimeZone})", color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        Section("Prise de commande") {
            Text("Prise par ${current.takenByName ?: "personne inconnue sur cette tablette"} · tablette ${order.tabletCode}")
            Text("Enregistrée le ${stamp(order.createdAtEpochMs)} (heure de la tablette)", color = MaterialTheme.colorScheme.onSurfaceVariant)
            order.description?.let { Text("Description : $it") }
        }

        Section("Articles (${current.lines.size})") {
            current.lines.forEachIndexed { index, line ->
                if (index > 0) HorizontalDivider()
                LineDetail(
                    line = line,
                    canComplete =
                        staff.may(Permission.COMPLETE_WORK) && synced && order.lifecycleState == OrderLifecycle.CONFIRMEE &&
                            !current.collectionPendingRefresh,
                    busy = busy,
                    onComplete = { manager.completeLineWork(line.line.id) },
                )
            }
            HorizontalDivider()
            Row {
                Text("Total", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                Text(Amounts.formatMad(order.totalCentimes), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            }
            Text("Prix convenus avec le client : une modification du catalogue ne les change pas.", color = MaterialTheme.colorScheme.onSurfaceVariant)
        }

        Section("Retrait par le client") {
            when (order.lifecycleState) {
                OrderLifecycle.RECUPEREE -> {
                    Text("Récupérée le ${order.collectedAtEpochMs?.let(::stamp) ?: "?"} · enregistré par ${current.collectedByName ?: "personne inconnue"}")
                    order.collectionOverrideReason?.let { Text("Remise avant la fin de la production. Raison : « $it »") }
                }
                OrderLifecycle.CONFIRMEE -> {
                    if (current.collectionPendingRefresh) {
                        RefreshPendingPill("Récupérée : enregistré sur le serveur")
                        Text(REFRESH_PENDING_TITLE)
                        Text(REFRESH_PENDING_DETAIL, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    } else {
                        Text(
                            when {
                                current.lines.none { it.needsProduction } -> "Aucun travail de production : la commande peut être remise."
                                unfinished == 0 -> "Toute la production est terminée : la commande est prête."
                                else -> "$unfinished article(s) pas encore terminé(s) en production."
                            },
                        )
                        if (staff.may(Permission.COLLECT_ORDER)) {
                            Button(
                                onClick = { collecting = true },
                                enabled = !busy && synced,
                                modifier = Modifier.heightIn(min = 56.dp),
                            ) { Text("Marquer « Récupérée »") }
                            OnlineNote(synced)
                        }
                    }
                }
                else -> Text("État : ${order.lifecycleState.lowercase()}")
            }
        }

        if (staff.may(Permission.VIEW_AUDIT)) {
            Section("Historique") {
                Text(HistoryText.ATTRIBUTION_NOTE, color = MaterialTheme.colorScheme.onSurfaceVariant)
                when (val state = history) {
                    HistoryState.NotAllowed -> Unit
                    HistoryState.Loading -> Text("Chargement de l'historique…")
                    is HistoryState.Unavailable -> Text(state.message, color = MaterialTheme.colorScheme.error)
                    is HistoryState.Loaded ->
                        if (state.events.isEmpty()) {
                            Text("Aucun événement sur le serveur pour cette commande (pas encore synchronisée ?).")
                        } else {
                            state.events.forEach { event ->
                                Column(Modifier.padding(vertical = 4.dp)) {
                                    Text(HistoryText.title(event), style = MaterialTheme.typography.bodyLarge)
                                    Text(HistoryText.attribution(event), color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                        }
                }
                OutlinedButton(onClick = manager::loadHistory, enabled = history != HistoryState.Loading) { Text("Actualiser l'historique") }
            }
        }
        Spacer(Modifier.heightIn(min = 24.dp))

        if (collecting) {
            CollectDialog(
                reference = order.reference,
                unfinished = unfinished,
                onConfirm = { reason ->
                    collecting = false
                    manager.collect(order.id, reason)
                },
                onDismiss = { collecting = false },
            )
        }
    }
}

@Composable
private fun LineDetail(line: OrderLineDetail, canComplete: Boolean, busy: Boolean, onComplete: () -> Unit) {
    val entity = line.line
    Column(Modifier.padding(vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("${entity.lineNumber}. ${entity.articleName}", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
            Pill(
                if (entity.catalogueItemId != null) "Catalogue" else "Saisie manuelle",
                MaterialTheme.colorScheme.surfaceVariant,
                MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(Amounts.formatMad(entity.lineTotalCentimes), style = MaterialTheme.typography.titleMedium)
        }
        Text("${Amounts.formatQuantity(entity.quantityMilli)} ${entity.unit} × ${Amounts.formatMad(entity.unitPriceCentimes)} (prix convenu)")
        entity.instructions?.let { Text("Instructions : $it") }
        if (entity.teamCode == null) {
            Text("Aucune équipe de production.", color = MaterialTheme.colorScheme.onSurfaceVariant)
        } else {
            Text("Équipe ${entity.teamCode} · assignée par ${line.assignedByName ?: "personne inconnue"}")
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                when {
                    line.completionPendingRefresh && !line.isDone -> RefreshPendingPill("Terminé : enregistré sur le serveur")
                    line.isDone ->
                        Pill(
                            "Terminé" + (line.workCompletedAtEpochMs?.let { " le ${stamp(it)}" } ?: "") +
                                (line.workCompletedByName?.let { " · enregistré par $it" } ?: ""),
                            MaisonColors.ReadyContainer,
                            MaisonColors.Ready,
                        )
                    line.workStatus == null ->
                        Pill("Pas encore transmis : synchronisez la commande", MaterialTheme.colorScheme.secondaryContainer, MaterialTheme.colorScheme.onSecondaryContainer)
                    else -> Pill("À faire", MaterialTheme.colorScheme.secondaryContainer, MaterialTheme.colorScheme.onSecondaryContainer)
                }
                if (canComplete && line.workStatus != null && !line.isDone && !line.completionPendingRefresh) {
                    OutlinedButton(onClick = onComplete, enabled = !busy, modifier = Modifier.heightIn(min = 48.dp)) { Text("Marquer terminé") }
                }
            }
        }
    }
}

@Composable
private fun CollectDialog(reference: String, unfinished: Int, onConfirm: (String?) -> Unit, onDismiss: () -> Unit) {
    var reason by rememberSaveable { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Commande $reference récupérée ?") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (unfinished == 0) {
                    Text("Confirmez que le client a récupéré sa commande. L'action est enregistrée avec votre nom, la tablette et l'heure.")
                } else {
                    Text(
                        "$unfinished article(s) ne sont pas marqués terminés. Pour remettre la commande quand même, " +
                            "indiquez la raison : elle est enregistrée dans l'historique.",
                    )
                    OutlinedTextField(
                        value = reason,
                        onValueChange = { reason = it.take(500) },
                        label = { Text("Raison de la remise") },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        },
        confirmButton = {
            Button(onClick = { onConfirm(reason.takeIf { unfinished > 0 }) }, enabled = unfinished == 0 || reason.isNotBlank()) {
                Text("Confirmer")
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Annuler") } },
    )
}

/** The server has the change; this tablet has not downloaded it yet. */
@Composable
internal fun RefreshPendingPill(text: String = "Mise à jour de la tablette en attente") {
    Pill("$text · tablette pas encore à jour", MaterialTheme.colorScheme.secondaryContainer, MaterialTheme.colorScheme.onSecondaryContainer)
}

/** Says plainly that an action needs a connection, and why it may be unavailable. */
@Composable
internal fun OnlineNote(available: Boolean) {
    Text(
        if (available) {
            "Connexion au serveur nécessaire : l'action est enregistrée sur le serveur, pas seulement sur la tablette."
        } else {
            "Disponible après la synchronisation de la commande (connexion nécessaire)."
        },
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
internal fun Section(title: String, modifier: Modifier = Modifier.fillMaxWidth(), content: @Composable () -> Unit) {
    Card(
        modifier = modifier,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
            content()
        }
    }
}

/** Passage requests with their production state; the manager records completion here. */
@Composable
internal fun PassageListScreen(manager: ManagerViewModel, staff: StaffMember) {
    val passages by manager.passages.collectAsStateWithLifecycle()
    val busy by manager.busy.collectAsStateWithLifecycle()
    val feedback by manager.passageFeedback.collectAsStateWithLifecycle()
    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Production passage", style = MaterialTheme.typography.headlineSmall)
        Text("Demandes pour la vitrine : sans client ni prix. Créez-en une depuis « Nouvelle saisie ».", color = MaterialTheme.colorScheme.onSurfaceVariant)
        FeedbackText(feedback)
        if (passages.isEmpty()) Text("Aucune demande de passage sur cette tablette.")
        LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(passages, key = { it.id }) { request -> PassageRow(request, staff, busy) { manager.completePassage(request.id) } }
        }
    }
}

@Composable
private fun PassageRow(request: PassageListItem, staff: StaffMember, busy: Boolean, onComplete: () -> Unit) {
    val done = request.workStatus == com.maisonrguig.app.data.local.WorkStatus.SERVER_DONE
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(request.reference, fontWeight = FontWeight.Bold)
                    if (request.syncStatus != SyncStatus.SYNCED) SyncBadge(request.syncStatus)
                    when {
                        request.completionPendingRefresh && !done -> RefreshPendingPill("Terminé : enregistré sur le serveur")
                        done -> Pill("Terminé", MaisonColors.ReadyContainer, MaisonColors.Ready)
                        request.teamCode == null -> Pill("Sans équipe", MaterialTheme.colorScheme.surfaceVariant, MaterialTheme.colorScheme.onSurfaceVariant)
                        request.workStatus != null -> Pill("À faire", MaterialTheme.colorScheme.secondaryContainer, MaterialTheme.colorScheme.onSecondaryContainer)
                    }
                }
                Text("${Amounts.formatQuantity(request.quantityMilli)} ${request.unit} · ${request.articleName}", style = MaterialTheme.typography.titleMedium)
                Text(
                    "Équipe ${request.teamCode ?: "—"} · demandée par ${request.createdByName ?: "personne inconnue"} · tablette ${request.tabletCode}",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                request.problem?.let { Text(it, color = problemColor(request.syncStatus)) }
            }
            if (staff.may(Permission.COMPLETE_WORK) && request.workStatus != null && !done && !request.completionPendingRefresh) {
                Column(horizontalAlignment = Alignment.End) {
                    OutlinedButton(onClick = onComplete, enabled = !busy, modifier = Modifier.heightIn(min = 48.dp)) { Text("Marquer terminé") }
                    Text("Connexion nécessaire", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}

private fun pickupOf(date: String, time: String): LocalDateTime? =
    runCatching { LocalDateTime.of(LocalDate.parse(date), java.time.LocalTime.parse(time)) }.getOrNull()

private fun stamp(epochMs: Long): String = Instant.ofEpochMilli(epochMs).atZone(ZoneId.of(BAKERY_TIME_ZONE)).format(STAMP)
