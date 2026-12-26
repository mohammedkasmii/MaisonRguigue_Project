package com.maisonrguig.app.tickets

import com.maisonrguig.app.orders.UserMessageException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.Closeable
import java.util.concurrent.atomic.AtomicLong

enum class PrintState { WAITING, SENDING, SENT, FAILED }

data class PrintJob(
    val id: Long,
    val batchId: Long,
    val ticket: Ticket,
    val state: PrintState,
    val message: String,
)

data class PairedPrinter(val name: String, val address: String)

/** An open connection. Closing it must also interrupt a blocked [send]. */
interface PrinterLink : Closeable {
    fun send(bytes: ByteArray)
}

/** Opens a connection to a paired printer or throws a [UserMessageException] saying why it cannot. */
fun interface PrinterConnector {
    fun open(address: String): PrinterLink
}

/**
 * Sends tickets one after the other, on its own thread, so a printer that does not answer never
 * delays saving an order. A batch uses one connection; after a failure the rest of the batch is
 * marked as not sent instead of waiting for each ticket.
 */
class PrintCenter(
    scope: CoroutineScope,
    dispatcher: CoroutineDispatcher,
    private val settings: StateFlow<PrinterSettings>,
    private val connector: PrinterConnector,
    private val encode: (Ticket, PrinterSettings) -> ByteArray = { ticket, s -> EscPos.encode(ticket, s.paper.dots, s.cut) },
) {
    private val ids = AtomicLong()
    private val queue = Channel<Long>(Channel.UNLIMITED)
    private val state = MutableStateFlow<List<PrintJob>>(emptyList())
    val jobs: StateFlow<List<PrintJob>> = state

    init {
        scope.launch(dispatcher) { for (batch in queue) printBatch(batch) }
    }

    /** Queues the tickets and returns at once. The result of each one appears in [jobs]. */
    fun submit(tickets: List<Ticket>): Long {
        val batch = ids.incrementAndGet()
        val added = tickets.map { PrintJob(ids.incrementAndGet(), batch, it, PrintState.WAITING, "En attente d’envoi…") }
        state.update { (it + added).takeLast(HISTORY) }
        queue.trySend(batch)
        return batch
    }

    private fun printBatch(batch: Long) {
        val tickets = state.value.filter { it.batchId == batch }
        val current = settings.value
        when (current.mode) {
            PrinterMode.SIMULATION -> tickets.forEach { report(it, PrintState.SENT, SIMULATED) }
            PrinterMode.PANNE -> tickets.forEach { report(it, PrintState.FAILED, "Simulation : imprimante déconnectée.") }
            PrinterMode.PARTIEL ->
                tickets.forEachIndexed { index, job ->
                    if (index == 0) {
                        report(job, PrintState.SENT, SIMULATED)
                    } else {
                        report(job, PrintState.FAILED, "Simulation : connexion interrompue.")
                    }
                }
            PrinterMode.BLUETOOTH -> sendBatch(tickets, current)
        }
    }

    private fun sendBatch(tickets: List<PrintJob>, current: PrinterSettings) {
        var next = 0
        try {
            if (current.address.isEmpty()) throw UserMessageException("Sélectionnez une imprimante appairée.")
            tickets.firstOrNull()?.let { report(it, PrintState.SENDING, "Connexion à l’imprimante…") }
            connector.open(current.address).use { link ->
                tickets.forEach { job ->
                    report(job, PrintState.SENDING, "Envoi en cours…")
                    link.send(encode(job.ticket, current))
                    report(job, PrintState.SENT, "Données envoyées ; vérifiez le papier.")
                    next++
                }
            }
        } catch (e: Exception) {
            val reason = (e as? UserMessageException)?.message ?: "La connexion à l’imprimante a été interrompue."
            tickets.drop(next).forEachIndexed { index, job ->
                report(job, PrintState.FAILED, if (index == 0) reason else "Non envoyé : $reason")
            }
        }
    }

    private fun report(job: PrintJob, newState: PrintState, message: String) {
        state.update { all -> all.map { if (it.id == job.id) it.copy(state = newState, message = message) else it } }
    }

    companion object {
        private const val HISTORY = 400
        const val SIMULATED = "Simulation : aperçu généré, rien n’est imprimé."
    }
}
