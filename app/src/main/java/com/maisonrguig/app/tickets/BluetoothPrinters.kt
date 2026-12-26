package com.maisonrguig.app.tickets

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothSocket
import android.content.Context
import com.maisonrguig.app.orders.UserMessageException
import java.io.IOException
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit

/**
 * Classic Bluetooth serial port (SPP), used by most ESC/POS receipt printers.
 * Not tried on a physical printer yet: see the hardware checklist in docs/TEST_FINAL.md.
 */
@SuppressLint("MissingPermission")
class BluetoothPrinters(private val context: Context) : PrinterConnector {
    private val watchdog: ScheduledExecutorService =
        Executors.newSingleThreadScheduledExecutor { Thread(it, "printer-watchdog").apply { isDaemon = true } }

    private fun adapter(): BluetoothAdapter {
        val adapter =
            context.getSystemService(BluetoothManager::class.java)?.adapter
                ?: throw UserMessageException("Cette tablette n’a pas de Bluetooth.")
        if (!adapter.isEnabled) throw UserMessageException("Activez le Bluetooth dans les réglages Android.")
        return adapter
    }

    fun paired(): List<PairedPrinter> =
        withPermission {
            adapter().bondedDevices.orEmpty()
                .map { PairedPrinter(it.name ?: "Appareil sans nom", it.address) }
                .sortedBy { it.name.lowercase() }
        }

    override fun open(address: String): PrinterLink =
        withPermission {
            val device =
                adapter().bondedDevices.orEmpty().firstOrNull { it.address == address }
                    ?: throw UserMessageException("L’imprimante n’est plus appairée. Appairez-la dans les réglages Android.")
            val socket = device.createRfcommSocketToServiceRecord(SERIAL_PORT)
            try {
                withTimeout(socket, CONNECT_SECONDS) { socket.connect() }
            } catch (e: IOException) {
                socket.closeQuietly()
                throw UserMessageException("Imprimante injoignable. Vérifiez qu’elle est allumée et à proximité.", e)
            }
            SocketLink(socket)
        }

    private inner class SocketLink(private val socket: BluetoothSocket) : PrinterLink {
        override fun send(bytes: ByteArray) {
            try {
                withTimeout(socket, SEND_SECONDS) {
                    socket.outputStream.write(bytes)
                    socket.outputStream.flush()
                }
            } catch (e: IOException) {
                throw UserMessageException("La connexion a été coupée. Vérifiez le papier avant de réimprimer ce bon.", e)
            }
        }

        override fun close() {
            // Closing right after the last byte can cut the end of the ticket on some printers.
            Thread.sleep(DRAIN_MS)
            socket.closeQuietly()
        }
    }

    /** A blocked connect or write only ends when its socket is closed. */
    private fun withTimeout(socket: BluetoothSocket, seconds: Long, block: () -> Unit) {
        val guard = watchdog.schedule({ socket.closeQuietly() }, seconds, TimeUnit.SECONDS)
        try {
            block()
        } finally {
            guard.cancel(false)
        }
    }

    private fun <T> withPermission(block: () -> T): T =
        try {
            block()
        } catch (e: SecurityException) {
            throw UserMessageException("Autorisation Bluetooth refusée. Accordez-la depuis l’écran Imprimante.", e)
        }

    private fun BluetoothSocket.closeQuietly() {
        try {
            close()
        } catch (_: IOException) {
            // Nothing left to close.
        }
    }

    private companion object {
        val SERIAL_PORT: UUID = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB")
        const val CONNECT_SECONDS = 12L
        const val SEND_SECONDS = 30L
        const val DRAIN_MS = 500L
    }
}
