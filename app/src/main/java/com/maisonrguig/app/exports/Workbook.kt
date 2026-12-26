package com.maisonrguig.app.exports

import java.io.OutputStream
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.temporal.ChronoUnit
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

sealed interface Cell {
    data class Text(val value: String) : Cell

    data class Header(val value: String) : Cell

    data class Number(val value: Long) : Cell

    /** Written as a number in DH, so Excel can add it up. */
    data class Price(val centimes: Long, val bold: Boolean = false) : Cell

    data class Day(val value: LocalDate) : Cell

    data class Moment(val value: LocalDateTime) : Cell

    data object Empty : Cell
}

data class Sheet(val name: String, val rows: List<List<Cell>>, val widths: List<Int>)

/** Writes a real .xlsx file (Office Open XML) without any library or connection. */
object Workbook {
    const val MIME = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"

    private const val MAIN = "http://schemas.openxmlformats.org/spreadsheetml/2006/main"
    private const val REL = "http://schemas.openxmlformats.org/officeDocument/2006/relationships"
    private const val PKG = "http://schemas.openxmlformats.org/package/2006/relationships"
    private const val SHEET_TYPE = "application/vnd.openxmlformats-officedocument.spreadsheetml"

    // Positions in cellXfs below.
    private const val TEXT = 1
    private const val HEADER = 2
    private const val PRICE = 3
    private const val DAY = 4
    private const val MOMENT = 5
    private const val PRICE_BOLD = 6

    private val EPOCH = LocalDate.of(1899, 12, 30)

    fun write(output: OutputStream, sheets: List<Sheet>) {
        val zip = ZipOutputStream(output)
        fun part(name: String, body: String) {
            zip.putNextEntry(ZipEntry(name))
            zip.write("""<?xml version="1.0" encoding="UTF-8" standalone="yes"?>$body""".toByteArray(Charsets.UTF_8))
            zip.closeEntry()
        }
        part("[Content_Types].xml", contentTypes(sheets.size))
        part(
            "_rels/.rels",
            """<Relationships xmlns="$PKG"><Relationship Id="rId1" Type="$REL/officeDocument" Target="xl/workbook.xml"/></Relationships>""",
        )
        part(
            "xl/workbook.xml",
            sheets.withIndex().joinToString(
                "",
                """<workbook xmlns="$MAIN" xmlns:r="$REL"><sheets>""",
                "</sheets></workbook>",
            ) { (i, sheet) -> """<sheet name="${escape(sheet.name)}" sheetId="${i + 1}" r:id="rId${i + 1}"/>""" },
        )
        part(
            "xl/_rels/workbook.xml.rels",
            sheets.indices.joinToString(
                "",
                """<Relationships xmlns="$PKG">""",
                """<Relationship Id="rIdStyles" Type="$REL/styles" Target="styles.xml"/></Relationships>""",
            ) { """<Relationship Id="rId${it + 1}" Type="$REL/worksheet" Target="worksheets/sheet${it + 1}.xml"/>""" },
        )
        part("xl/styles.xml", styles())
        sheets.forEachIndexed { i, sheet -> part("xl/worksheets/sheet${i + 1}.xml", worksheet(sheet)) }
        zip.finish()
        zip.flush()
    }

    private fun contentTypes(count: Int): String =
        (1..count).joinToString(
            "",
            """<Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">""" +
                """<Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/>""" +
                """<Default Extension="xml" ContentType="application/xml"/>""" +
                """<Override PartName="/xl/workbook.xml" ContentType="$SHEET_TYPE.sheet.main+xml"/>""" +
                """<Override PartName="/xl/styles.xml" ContentType="$SHEET_TYPE.styles+xml"/>""",
            "</Types>",
        ) { """<Override PartName="/xl/worksheets/sheet$it.xml" ContentType="$SHEET_TYPE.worksheet+xml"/>""" }

    private fun styles(): String {
        fun format(numFmt: Int, font: Int = 0, fill: Int = 0, wrap: Boolean = false): String =
            """<xf numFmtId="$numFmt" fontId="$font" fillId="$fill" borderId="0" xfId="0" applyNumberFormat="1" applyFont="1" applyFill="1" applyAlignment="1">""" +
                """<alignment vertical="top"${if (wrap) " wrapText=\"1\"" else ""}/></xf>"""
        return """<styleSheet xmlns="$MAIN">""" +
            """<numFmts count="3"><numFmt numFmtId="164" formatCode="#,##0.00"/><numFmt numFmtId="165" formatCode="dd/mm/yyyy"/><numFmt numFmtId="166" formatCode="dd/mm/yyyy\ hh:mm"/></numFmts>""" +
            """<fonts count="2"><font><sz val="11"/><name val="Calibri"/></font><font><b/><sz val="11"/><name val="Calibri"/></font></fonts>""" +
            """<fills count="3"><fill><patternFill patternType="none"/></fill><fill><patternFill patternType="gray125"/></fill>""" +
            """<fill><patternFill patternType="solid"><fgColor rgb="FFF5EEE5"/><bgColor indexed="64"/></patternFill></fill></fills>""" +
            """<borders count="1"><border><left/><right/><top/><bottom/><diagonal/></border></borders>""" +
            """<cellStyleXfs count="1"><xf numFmtId="0" fontId="0" fillId="0" borderId="0"/></cellStyleXfs>""" +
            """<cellXfs count="7">""" +
            format(0) + format(0, wrap = true) + format(0, font = 1, fill = 2, wrap = true) + format(164) +
            format(165) + format(166) + format(164, font = 1) +
            """</cellXfs><cellStyles count="1"><cellStyle name="Normal" xfId="0" builtinId="0"/></cellStyles></styleSheet>"""
    }

    private fun worksheet(sheet: Sheet): String =
        buildString {
            append("""<worksheet xmlns="$MAIN"><cols>""")
            sheet.widths.forEachIndexed { i, width ->
                append("""<col min="${i + 1}" max="${i + 1}" width="$width" customWidth="1"/>""")
            }
            append("</cols><sheetData>")
            sheet.rows.forEachIndexed { y, row ->
                append("""<row r="${y + 1}">""")
                row.forEachIndexed { x, cell -> append(cell("${column(x)}${y + 1}", cell)) }
                append("</row>")
            }
            append("</sheetData></worksheet>")
        }

    private fun cell(ref: String, cell: Cell): String =
        when (cell) {
            is Cell.Text -> text(ref, TEXT, cell.value)
            is Cell.Header -> text(ref, HEADER, cell.value)
            is Cell.Number -> """<c r="$ref"><v>${cell.value}</v></c>"""
            is Cell.Price ->
                """<c r="$ref" s="${if (cell.bold) PRICE_BOLD else PRICE}"><v>${cell.centimes / 100}.${(cell.centimes % 100).toString().padStart(2, '0')}</v></c>"""
            is Cell.Day -> """<c r="$ref" s="$DAY"><v>${ChronoUnit.DAYS.between(EPOCH, cell.value)}</v></c>"""
            is Cell.Moment -> {
                val days = ChronoUnit.DAYS.between(EPOCH, cell.value.toLocalDate())
                """<c r="$ref" s="$MOMENT"><v>${days + cell.value.toLocalTime().toSecondOfDay() / 86_400.0}</v></c>"""
            }
            Cell.Empty -> ""
        }

    /** Inline text is never read as a formula, whatever the staff typed. */
    private fun text(ref: String, style: Int, value: String): String =
        """<c r="$ref" s="$style" t="inlineStr"><is><t xml:space="preserve">${escape(value)}</t></is></c>"""

    internal fun column(index: Int): String {
        var n = index + 1
        var name = ""
        while (n > 0) {
            n--
            name = ('A' + n % 26) + name
            n /= 26
        }
        return name
    }

    private fun escape(value: String): String =
        buildString(value.length) {
            value.forEach { char ->
                when {
                    char == '&' -> append("&amp;")
                    char == '<' -> append("&lt;")
                    char == '>' -> append("&gt;")
                    char == '"' -> append("&quot;")
                    char == '\n' || char == '\t' -> append(char)
                    // Not allowed in XML 1.0, except surrogates that form an emoji.
                    char < ' ' || char == '\uFFFE' || char == '\uFFFF' -> Unit
                    else -> append(char)
                }
            }
        }
}
