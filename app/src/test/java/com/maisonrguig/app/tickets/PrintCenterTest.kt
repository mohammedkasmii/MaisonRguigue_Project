package com.maisonrguig.app.tickets

import com.maisonrguig.app.orders.DAY
import com.maisonrguig.app.orders.UserMessageException
import com.maisonrguig.app.orders.ZONE
import com.maisonrguig.app.orders.order
import com.maisonrguig.app.orders.usual
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch

class PrintCenterTest {
    private val scope = CoroutineScope(Dispatchers.Default)
    private val settings = MutableStateFlow(PrinterSettings(PrinterMode.BLUETOOTH, address = "00:11"))
    private val sent = mutableListOf<String>()
    private var opened = 0
    private var failAt = Int.MAX_VALUE
    private var offline = false

    private fun center(connector: PrinterConnector = PrinterConnector { link() }) =
        PrintCenter(scope, Dispatchers.IO, settings, connector) { ticket, _ -> ticket.title.toByteArray() }

    private fun link(): PrinterLink {
        opened++
        if (offline) throw UserMessageException("Imprimante injoignable.")
        return object : PrinterLink {
            override fun send(bytes: ByteArray) {
                if (sent.size == failAt) throw UserMessageException("Connexion coupée.")
                sent += bytes.decodeToString()
            }

            override fun close() = Unit
        }
    }

    private fun PrintCenter.result(batch: Long): List<PrintJob> =
        runBlocking {
            withTimeout(5_000) {
                jobs.first { all ->
                    all.filter { it.batchId == batch }.all { it.state == PrintState.SENT || it.state == PrintState.FAILED }
                }.filter { it.batchId == batch }
            }
        }

    private val fourTickets = orderTickets(order(), ZONE) + orderTickets(usual(), ZONE)

    @After fun stop() = scope.cancel()

    @Test
    fun aBatchIsSentInOrderOverOneConnection() {
        val center = center()
        val result = center.result(center.submit(fourTickets))
        assertTrue(result.all { it.state == PrintState.SENT })
        assertEquals("Données envoyées ; vérifiez le papier.", result.first().message)
        assertEquals(fourTickets.map { it.title }, sent)
        assertEquals(1, opened)
    }

    @Test
    fun anUnreachablePrinterFailsTheBatchAfterOneAttempt() {
        offline = true
        val center = center()
        val result = center.result(center.submit(fourTickets))
        assertTrue(result.all { it.state == PrintState.FAILED })
        assertEquals("Imprimante injoignable.", result[0].message)
        assertEquals("Non envoyé : Imprimante injoignable.", result[3].message)
        assertEquals(1, opened)
        offline = false
        assertTrue(center.result(center.submit(fourTickets)).all { it.state == PrintState.SENT })
    }

    @Test
    fun onlyTheMissingTicketsNeedReprintingAfterAFailure() {
        failAt = 1
        val center = center()
        val result = center.result(center.submit(fourTickets))
        assertEquals(listOf(PrintState.SENT, PrintState.FAILED, PrintState.FAILED, PrintState.FAILED), result.map { it.state })
        failAt = Int.MAX_VALUE
        center.result(center.submit(result.filter { it.state == PrintState.FAILED }.map { it.ticket }))
        assertEquals(fourTickets.map { it.title }, sent)
    }

    @Test
    fun submittingNeverWaitsForThePrinter() {
        val release = CountDownLatch(1)
        val center = center { release.await(); link() }
        val batch = center.submit(fourTickets)
        assertEquals(4, center.jobs.value.count { it.batchId == batch })
        assertEquals(0, sent.size)
        release.countDown()
        assertEquals(4, center.result(batch).size)
    }

    @Test
    fun simulationsNeverOpenAConnection() {
        val center = center()
        settings.value = PrinterSettings(PrinterMode.SIMULATION)
        val simulated = center.result(center.submit(fourTickets))
        assertTrue(simulated.all { it.message == PrintCenter.SIMULATED })
        settings.value = PrinterSettings(PrinterMode.PANNE)
        assertTrue(center.result(center.submit(fourTickets)).all { it.state == PrintState.FAILED })
        settings.value = PrinterSettings(PrinterMode.PARTIEL)
        assertEquals(1, center.result(center.submit(fourTickets)).count { it.state == PrintState.SENT })
        assertEquals(0, opened)
    }

    @Test
    fun bluetoothWithoutAPrinterExplainsWhatToDo() {
        settings.value = PrinterSettings(PrinterMode.BLUETOOTH)
        val center = center()
        assertEquals(
            "Sélectionnez une imprimante appairée.",
            center.result(center.submit(listOf(testTicket(DAY)))).single().message,
        )
    }
}
