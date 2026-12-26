package com.maisonrguig.app.tickets

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.maisonrguig.app.orders.ZONE
import com.maisonrguig.app.orders.order
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.GraphicsMode

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class EscPosTest {
    @Test
    fun dotsArePackedFromLeftToRight() {
        val white = -1
        val black = 0xff000000.toInt()
        val pixels = IntArray(16) { if (it == 0 || it == 15) black else white }
        assertArrayEquals(
            byteArrayOf(0x1d, 0x76, 0x30, 0, 2, 0, 1, 0, 0x80.toByte(), 0x01),
            EscPos.raster(pixels, 16, 1),
        )
    }

    /** Reads the command stream back the way a printer does. */
    @Test
    fun aTicketIsAValidCommandStreamWithInk() {
        PaperWidth.entries.forEach { paper ->
            val bytes = EscPos.encode(orderTickets(order(), ZONE).first(), paper.dots, cut = true)
            assertEquals(0x1b, bytes[0].toInt())
            assertEquals(0x40, bytes[1].toInt())
            var at = 2
            var rows = 0
            var ink = 0
            while (bytes[at].toInt() == 0x1d && bytes[at + 1].toInt() == 0x76) {
                assertEquals(paper.dots / 8, bytes[at + 4].toInt() and 0xff)
                val height = bytes[at + 6].toInt() and 0xff
                assertTrue(height in 1..96)
                val end = at + 8 + paper.dots / 8 * height
                ink += (at + 8 until end).count { bytes[it].toInt() != 0 }
                rows += height
                at = end
            }
            assertTrue("height $rows", rows > 300)
            assertTrue("ink $ink", ink > 500)
            assertArrayEquals(byteArrayOf(0x0a, 0x0a, 0x0a, 0x1d, 0x56, 0x41, 0x03), bytes.copyOfRange(at, bytes.size))
        }
    }

    @Test
    fun withoutACutterNoCutIsSent() {
        val bytes = EscPos.encode(orderTickets(order(), ZONE).first(), 384, cut = false)
        assertArrayEquals(byteArrayOf(0x0a, 0x0a, 0x0a), bytes.copyOfRange(bytes.size - 3, bytes.size))
    }
}
