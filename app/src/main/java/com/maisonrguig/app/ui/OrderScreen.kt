package com.maisonrguig.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.maisonrguig.app.exports.ExportRequest
import com.maisonrguig.app.orders.CafeNature
import com.maisonrguig.app.orders.Messages
import com.maisonrguig.app.orders.Order
import com.maisonrguig.app.orders.OrderStatus
import com.maisonrguig.app.orders.OrderType
import com.maisonrguig.app.orders.customerName
import com.maisonrguig.app.orders.formatDay
import com.maisonrguig.app.orders.formatMoment
import com.maisonrguig.app.orders.formatPrice
import com.maisonrguig.app.orders.isOverdue
import com.maisonrguig.app.orders.pickupDate
import com.maisonrguig.app.orders.typeLabel
import com.maisonrguig.app.tickets.PrintJob
import com.maisonrguig.app.tickets.PrintState
import com.maisonrguig.app.tickets.TicketKind

/** The latest attempt of each ticket of these orders. */
fun latestPrints(jobs: List<PrintJob>, orderIds: List<Long>): List<PrintJob> =
    jobs.filter { it.ticket.orderId in orderIds }
        .groupBy { it.ticket.orderId to it.ticket.kind }
        .map { it.value.last() }

private val PrintJob.color
    get() =
        when (state) {
            PrintState.SENT -> Colors.Green
            PrintState.FAILED -> Colors.Danger
            else -> Colors.Muted
        }

@Composable
fun PrintResults(jobs: List<PrintJob>, onReprint: ((TicketKind) -> Unit)? = null) {
    jobs.forEach { job ->
        Row(
            Modifier.padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column(Modifier.weight(1f)) {
                Text(job.ticket.title, fontWeight = FontWeight.SemiBold)
                Text(job.message, color = job.color, style = MaterialTheme.typography.bodyMedium)
            }
            if (onReprint != null) SecondaryButton("Réimprimer ce bon") { onReprint(job.ticket.kind) }
        }
    }
}

@Composable
fun OrderScreen(viewModel: AppViewModel, id: Long) {
    val loaded = load(id) { viewModel.repository.observeOrder(id) }
    val order = loaded.value
    ListPage("Commande n°$id") {
        item(key = "fiche") {
            when {
                order != null -> TwoPanes(first = { OrderDetails(viewModel, order) }, second = { OrderActions(viewModel, order) })
                loaded.ready -> MutedText(Messages.NOT_FOUND)
                else -> LoadStatus(loaded)
            }
        }
    }
}

@Composable
private fun OrderDetails(viewModel: AppViewModel, order: Order) {
    val today by viewModel.today.collectAsStateWithLifecycle()
    val zone = viewModel.services.clock().zone
    AppCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(order.customerName, Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
            StatusBadge(order, today)
        }
        MutedText("${order.typeLabel} · Enregistrée le ${formatMoment(order.createdAt, zone)}")
        Fact("Téléphone", order.telephone)
        Fact("Récupération", formatDay(order.pickupDate))
        Fact("Prix total", formatPrice(order.prixCentimes))
        order.recupereeAt?.let { Fact("Récupérée le", formatMoment(it, zone)) }
        order.annuleeAt?.let { Fact("Annulée le", formatMoment(it, zone)) }
        if (order.isOverdue(today)) {
            Text("Date passée. La commande reste en attente jusqu’à confirmation.", color = Colors.Late)
        }
    }
    AppCard {
        SectionTitle("Détails de la commande")
        Text(order.contenu)
    }
}

private enum class Ask { PRINT, CANCEL, DELETE, REOPEN }

@Composable
private fun OrderActions(viewModel: AppViewModel, order: Order) {
    val jobs by viewModel.services.prints.jobs.collectAsStateWithLifecycle()
    var ask by rememberSaveable { mutableStateOf<Ask?>(null) }
    val prints = latestPrints(jobs, listOf(order.id))
    if (prints.isNotEmpty()) {
        AppCard {
            SectionTitle("Impression")
            PrintResults(prints) { viewModel.reprintInPlace(order.id, it) }
        }
    }
    AppCard {
        SectionTitle("Actions")
        ButtonRow {
            if (order.statut == OrderStatus.EN_ATTENTE) {
                CollectButton(viewModel, order, primary = true)
            } else {
                PrimaryButton("Remettre en attente") { ask = Ask.REOPEN }
            }
            SecondaryButton("Modifier") { viewModel.go(Route.EditOrder(order.id)) }
            SecondaryButton("Imprimer / réimprimer") {
                if (order.nature == CafeNature.SUPPLEMENTAIRE) viewModel.printOrder(order.id) else ask = Ask.PRINT
            }
            SecondaryButton("Exporter vers Excel") { viewModel.export(ExportRequest.OneOrder(order.id)) }
            if (order.statut == OrderStatus.EN_ATTENTE) {
                SecondaryButton("Annuler la commande", danger = true) { ask = Ask.CANCEL }
            }
            SecondaryButton("Supprimer", danger = true) { ask = Ask.DELETE }
        }
    }
    val close = { ask = null }
    when (ask) {
        Ask.PRINT -> PrintChoice(viewModel, order, close)
        Ask.CANCEL ->
            ConfirmDialog(
                title = "Annuler la commande n°${order.id} ?",
                text = "La commande reste accessible dans l’historique et ne compte plus dans les totaux.",
                confirm = "Annuler la commande",
                danger = true,
                onDismiss = close,
            ) { viewModel.run { viewModel.repository.cancel(order.id) } }
        Ask.REOPEN ->
            ConfirmDialog(
                title = "Remettre la commande n°${order.id} en attente ?",
                text = "Elle est actuellement « ${order.statut.label} ». À utiliser pour corriger une erreur.",
                confirm = "Remettre en attente",
                onDismiss = close,
            ) { viewModel.run { viewModel.repository.reopen(order.id) } }
        Ask.DELETE ->
            ConfirmDialog(
                title = "Supprimer définitivement la commande n°${order.id} ?",
                text = "Cette action est irréversible. Pour garder une trace, choisissez plutôt l’annulation.",
                confirm = "Supprimer",
                danger = true,
                onDismiss = close,
            ) {
                viewModel.run {
                    viewModel.repository.deleteOrder(order.id)
                    viewModel.back()
                }
            }
        null -> Unit
    }
}

@Composable
private fun PrintChoice(viewModel: AppViewModel, order: Order, close: () -> Unit) {
    fun choose(kinds: Set<TicketKind>?): () -> Unit = {
        close()
        viewModel.printOrder(order.id, kinds)
    }
    AlertDialog(
        onDismissRequest = close,
        title = { Text("Quels bons imprimer ?") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                PrimaryButton("Les deux", onClick = choose(null))
                SecondaryButton(
                    if (order.type == OrderType.CAFE) "Bon café" else "Bon client",
                    onClick = choose(setOf(TicketKind.CLIENT)),
                )
                SecondaryButton("Bon laboratoire", onClick = choose(setOf(TicketKind.LABORATOIRE)))
            }
        },
        confirmButton = { SecondaryButton("Retour", onClick = close) },
    )
}
