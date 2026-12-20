package com.maisonrguig.app.printing

/*
 * Printer contracts only. The printer model and connection type are unknown (PROJECT_PLAN.md §2 #7),
 * so this PR deliberately has no implementation.
 *
 * Rendering is separate from transport: a ticket can be rendered once (for example as an ESC/POS
 * raster image, which also handles Arabic text) and sent over network, Bluetooth, USB, or a vendor SDK.
 * Saving an order never waits for printing; print jobs get their own status and retry later.
 */

data class TicketLine(
    val articleName: String,
    val quantity: String,
    val unit: String,
    val instructions: String?,
)

sealed interface PrintDocument {
    val reference: String

    /** Reprints must be visibly marked so they cannot be mistaken for a new order (PROJECT_PLAN.md §3.5). */
    val isReprint: Boolean

    /** For a production team: no customer phone, no prices. */
    data class ProductionTicket(
        override val reference: String,
        override val isReprint: Boolean,
        val teamCode: String?,
        val pickupLabel: String?,
        val lines: List<TicketLine>,
    ) : PrintDocument

    data class CustomerOrderSummary(
        override val reference: String,
        override val isReprint: Boolean,
        val customerName: String,
        val pickupLabel: String,
        val lines: List<TicketLine>,
        val totalLabel: String,
    ) : PrintDocument
}

sealed interface PrintResult {
    data object Printed : PrintResult

    data class Failed(val reason: String, val retryable: Boolean) : PrintResult
}

/** Turns a document into printer bytes for one printer profile (paper width, command set). */
interface TicketRenderer {
    fun render(document: PrintDocument): ByteArray
}

/** Delivers rendered bytes over one connection type. */
interface PrinterTransport {
    suspend fun send(bytes: ByteArray): PrintResult
}

/** What the rest of the app calls. */
interface TicketPrinter {
    suspend fun print(document: PrintDocument): PrintResult
}
