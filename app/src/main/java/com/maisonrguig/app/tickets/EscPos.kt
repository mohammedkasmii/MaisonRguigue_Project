package com.maisonrguig.app.tickets

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Typeface
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import java.io.ByteArrayOutputStream

/**
 * Prints the ticket as an image, so accents do not depend on the printer's character tables.
 * Commands: ESC @ (reset), GS v 0 (raster image), GS V 65 (feed and cut).
 */
object EscPos {
    private const val BAND_HEIGHT = 96
    private const val MARGIN = 12
    private const val DARK = 150

    fun encode(ticket: Ticket, widthDots: Int, cut: Boolean): ByteArray {
        require(widthDots == PaperWidth.MM_58.dots || widthDots == PaperWidth.MM_80.dots)
        val out = ByteArrayOutputStream()
        out.write(byteArrayOf(0x1b, 0x40))
        ticket.lines.forEach { line ->
            val layout = layout(line, widthDots)
            for (top in 0 until layout.height step BAND_HEIGHT) {
                val height = minOf(BAND_HEIGHT, layout.height - top)
                out.write(raster(pixels(layout, widthDots, top, height), widthDots, height))
            }
        }
        out.write(byteArrayOf(0x0a, 0x0a, 0x0a))
        if (cut) out.write(byteArrayOf(0x1d, 0x56, 0x41, 0x03))
        return out.toByteArray()
    }

    private fun layout(line: TicketLine, widthDots: Int): StaticLayout {
        val base = if (widthDots == PaperWidth.MM_80.dots) 27f else 22f
        val paint =
            TextPaint(TextPaint.ANTI_ALIAS_FLAG).apply {
                color = Color.BLACK
                textSize = if (line.strong) base * 1.3f else base
                typeface = Typeface.create(Typeface.MONOSPACE, if (line.strong) Typeface.BOLD else Typeface.NORMAL)
            }
        // An empty line still needs its height.
        val text = line.text.ifEmpty { " " }
        return StaticLayout.Builder.obtain(text, 0, text.length, paint, widthDots - 2 * MARGIN)
            .setAlignment(Layout.Alignment.ALIGN_NORMAL)
            .setIncludePad(true)
            .build()
    }

    private fun pixels(layout: StaticLayout, width: Int, top: Int, height: Int): IntArray {
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        try {
            Canvas(bitmap).apply {
                drawColor(Color.WHITE)
                translate(MARGIN.toFloat(), -top.toFloat())
                layout.draw(this)
            }
            return IntArray(width * height).also { bitmap.getPixels(it, 0, width, 0, 0, width, height) }
        } finally {
            bitmap.recycle()
        }
    }

    /** One bit per dot, most significant bit on the left, 1 = black. */
    internal fun raster(pixels: IntArray, width: Int, height: Int): ByteArray {
        val rowBytes = width / 8
        val header = byteArrayOf(0x1d, 0x76, 0x30, 0, rowBytes.toByte(), 0, height.toByte(), 0)
        val image = ByteArray(rowBytes * height)
        for (y in 0 until height) {
            for (x in 0 until width) {
                if ((pixels[y * width + x] shr 16 and 0xff) < DARK) {
                    val index = y * rowBytes + x / 8
                    image[index] = (image[index].toInt() or (0x80 shr (x % 8))).toByte()
                }
            }
        }
        return header + image
    }
}
