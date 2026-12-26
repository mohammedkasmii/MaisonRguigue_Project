package com.maisonrguig.app.exports

import com.maisonrguig.app.orders.ATLAS
import com.maisonrguig.app.orders.CafePeriod
import com.maisonrguig.app.orders.Client
import com.maisonrguig.app.orders.DAY
import com.maisonrguig.app.orders.OrderStatus
import com.maisonrguig.app.orders.ZONE
import com.maisonrguig.app.orders.extra
import com.maisonrguig.app.orders.order
import com.maisonrguig.app.orders.usual
import com.maisonrguig.app.tickets.dayTicket
import com.maisonrguig.app.tickets.orderTickets
import com.maisonrguig.app.tickets.periodTicket
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipInputStream
import javax.xml.parsers.DocumentBuilderFactory

class ExportsTest {
    private fun bytes(sheets: List<Sheet>): ByteArray = ByteArrayOutputStream().also { Workbook.write(it, sheets) }.toByteArray()

    /** Cell reference to (type, value), read from the generated file. */
    private fun read(file: ByteArray, sheet: Int = 1): Map<String, Pair<String, String>> {
        ZipInputStream(file.inputStream()).use { zip ->
            generateSequence { zip.nextEntry }.forEach { entry ->
                // Every part must be well-formed XML.
                val xml = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(zip.readBytes().inputStream())
                if (entry.name == "xl/worksheets/sheet$sheet.xml") {
                    val cells = xml.getElementsByTagName("c")
                    return (0 until cells.length).associate { i ->
                        val cell = cells.item(i) as Element
                        cell.getAttribute("r") to (cell.getAttribute("t") to cell.textContent)
                    }
                }
            }
        }
        error("Sheet $sheet missing")
    }

    private val period =
        CafePeriod(ATLAS, DAY, DAY, listOf(usual(), extra(), extra(id = 52, statut = OrderStatus.ANNULEE)))

    @Test
    fun anOrderKeepsPhoneAsTextAndPriceAsNumber() {
        val cells = read(bytes(orderSheets(order().copy(telephone = "0612345678", contenu = "1 gâteau <&>\n2 éclairs"), ZONE)))
        assertEquals("Numéro", cells["A1"]!!.second)
        assertEquals("" to "42", cells["A2"])
        assertEquals("inlineStr" to "0612345678", cells["F2"])
        assertEquals("1 gâteau <&>\n2 éclairs", cells["I2"]!!.second)
        assertEquals("En attente", cells["J2"]!!.second)
        assertEquals("" to "350.25", cells["L2"])
        assertEquals("25/12/2026 as an Excel day", "" to "46381", cells["H2"])
    }

    @Test
    fun totalsAreUnderThePrices() {
        val day = read(bytes(daySheets(period.orders + order(), ZONE)))
        assertEquals("Total Café Atlas hors annulées", day["A6"]!!.second)
        assertEquals("Prix (DH)", day["L1"]!!.second)
        assertEquals("" to "325.25", day["L6"])
        val history = read(bytes(periodSheets(period)))
        assertEquals("Prix (DH)", history["F4"]!!.second)
        assertEquals("Annulée", history["E7"]!!.second)
        assertEquals("" to "125.25", history["F7"])
        assertEquals("Total hors annulées (DH)", history["A8"]!!.second)
        assertEquals("" to "325.25", history["F8"])
    }

    @Test
    fun aFormulaTypedByStaffStaysText() {
        val cells = read(bytes(orderSheets(order().copy(contenu = "=1+1\u0001"), ZONE)))
        assertEquals("inlineStr" to "=1+1", cells["I2"])
    }

    @Test
    fun columnNamesContinueAfterZ() {
        assertEquals(listOf("A", "Z", "AA", "AB"), listOf(0, 25, 26, 27).map(Workbook::column))
    }

    /** Files that CI publishes so a person can open them in Excel. Fictional data only. */
    @Test
    fun writesSamplesForReview() {
        val folder = File("build/samples").apply { mkdirs() }
        val client = Client(1, "Él Alami", "Ahmed", "0612345678", "0612345678", "", order().createdAt)
        mapOf(
            "Commande_42.xlsx" to orderSheets(order(), ZONE),
            "Client_1.xlsx" to clientSheets(client, listOf(order(), order(id = 43, statut = OrderStatus.RECUPEREE).copy(recupereeAt = order().createdAt)), ZONE),
            "Planning_2026-12-25.xlsx" to daySheets(period.orders + order(), ZONE),
            "Cafe_3_2026-12-25_2026-12-25.xlsx" to periodSheets(period),
        ).forEach { (name, sheets) -> File(folder, name).writeBytes(bytes(sheets)) }
        val tickets =
            orderTickets(order(), ZONE) + orderTickets(usual(), ZONE) + orderTickets(extra(), ZONE) +
                periodTicket(period) + dayTicket(DAY, period.orders + order())
        File(folder, "tickets.txt").writeText(tickets.joinToString("\n\n--- Bon suivant ---\n\n") { it.text })
        assertTrue(folder.listFiles()!!.size >= 5)
    }
}
