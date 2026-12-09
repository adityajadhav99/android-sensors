package com.pixel7.sensors.domain.logging

import com.pixel7.sensors.domain.model.Vec3
import java.io.BufferedWriter
import java.io.Closeable
import java.io.OutputStream
import java.io.OutputStreamWriter
import java.nio.charset.StandardCharsets
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Pure-Kotlin zero-dependency streaming OpenXML (.xlsx) workbook writer.
 * Uses built-in java.util.zip.ZipOutputStream and inline strings / sparse numeric cells
 * to keep memory usage O(1) even for long multi-minute 100 Hz telemetry recordings.
 */
class XlsxWorkbookWriter(
    outputStream: OutputStream,
    private val headers: List<String> = CsvLogFormatter.COLUMNS,
) : Closeable {

    private val zipOut = ZipOutputStream(outputStream)
    private val sheetWriter = BufferedWriter(OutputStreamWriter(zipOut, StandardCharsets.UTF_8), SHEET_BUFFER_BYTES)
    private val colLetters = Array(headers.size) { CsvLogFormatter.excelColumnName(it) }
    private val rowBuilder = StringBuilder(1024)

    private var currentRowNumber: Int = 1 // Row 1 is frozen bold header
    private var closed: Boolean = false

    init {
        writeStaticEntry("[Content_Types].xml", CONTENT_TYPES_XML)
        writeStaticEntry("_rels/.rels", ROOT_RELS_XML)
        writeStaticEntry("xl/workbook.xml", WORKBOOK_XML)
        writeStaticEntry("xl/_rels/workbook.xml.rels", WORKBOOK_RELS_XML)
        writeStaticEntry("xl/styles.xml", STYLES_XML)

        zipOut.putNextEntry(ZipEntry("xl/worksheets/sheet1.xml"))
        sheetWriter.write(SHEET_HEADER_XML)
        writeHeaderRow()
    }

    fun writeRow(sample: CsvRowSample) {
        if (closed) return
        currentRowNumber++
        val r = currentRowNumber
        val sb = rowBuilder
        sb.setLength(0)

        sb.append("<row r=\"").append(r).append("\">")

        // 0: timestamp_iso_utc
        appendInlineStrCell(sb, 0, r, CsvLogFormatter.formatIsoUtcMillis(sample.epochNs))
        // 1: epoch_ms
        val epochMs = if (sample.epochNs <= 0L) 0L else sample.epochNs / 1_000_000L
        appendLongCell(sb, 1, r, epochMs)
        // 2: elapsed_ns (preserve full 64-bit precision above 2^53)
        appendLongCell(sb, 2, r, sample.elapsedRealtimeNs.coerceAtLeast(0L))
        // 3: rel_time_s
        appendDoubleCell(sb, 3, r, sample.relTimeSec.coerceAtLeast(0.0), "%.6f")

        // 4..15: IMU
        appendVec3Cells(sb, 4, r, sample.accelTotal, "%.6f")
        appendVec3Cells(sb, 7, r, sample.accelLinear, "%.6f")
        appendVec3Cells(sb, 10, r, sample.gravity, "%.6f")
        appendVec3Cells(sb, 13, r, sample.gyroRadPerSec, "%.6f")

        // 16..23: Orientation
        appendFloatCell(sb, 16, r, sample.quatX, "%.6f")
        appendFloatCell(sb, 17, r, sample.quatY, "%.6f")
        appendFloatCell(sb, 18, r, sample.quatZ, "%.6f")
        appendFloatCell(sb, 19, r, sample.quatW, "%.6f")
        appendFloatCell(sb, 20, r, sample.headingMagDeg, "%.2f")
        appendFloatCell(sb, 21, r, sample.headingTrueDeg, "%.2f")
        appendFloatCell(sb, 22, r, sample.pitchDeg, "%.2f")
        appendFloatCell(sb, 23, r, sample.rollDeg, "%.2f")

        // 24..28: Magnetometer
        appendVec3Cells(sb, 24, r, sample.magMicroTesla, "%.3f")
        appendFloatCell(sb, 27, r, sample.magNormMicroTesla, "%.3f")
        appendIntCell(sb, 28, r, sample.magAccuracy)

        // 29..41: GNSS
        if (sample.gnssEnabled) {
            appendIntCell(sb, 29, r, if (sample.gnssUpdated) 1 else 0)
        }
        sample.gnssElapsedNs?.let { appendLongCell(sb, 30, r, it) }
        appendDoubleCell(sb, 31, r, sample.latDeg, "%.8f")
        appendDoubleCell(sb, 32, r, sample.lonDeg, "%.8f")
        appendDoubleCell(sb, 33, r, sample.altWgs84M, "%.3f")
        appendFloatCell(sb, 34, r, sample.speedRawMps, "%.4f")
        appendFloatCell(sb, 35, r, sample.speedFilteredMps, "%.4f")
        appendFloatCell(sb, 36, r, sample.speedAccMps, "%.4f")
        appendFloatCell(sb, 37, r, sample.bearingDeg, "%.2f")
        appendFloatCell(sb, 38, r, sample.horizAccM, "%.3f")
        appendFloatCell(sb, 39, r, sample.vertAccM, "%.3f")
        appendIntCell(sb, 40, r, sample.satsUsed)
        sample.hasL5?.let { appendIntCell(sb, 41, r, if (it) 1 else 0) }

        // 42..46: Environment
        appendFloatCell(sb, 42, r, sample.pressureHpa, "%.3f")
        appendFloatCell(sb, 43, r, sample.baroAltM, "%.3f")
        appendFloatCell(sb, 44, r, sample.variometerMps, "%.3f")
        appendFloatCell(sb, 45, r, sample.lightLux, "%.2f")
        appendFloatCell(sb, 46, r, sample.proximityCm, "%.2f")

        sb.append("</row>\n")
        sheetWriter.write(sb.toString())
    }

    fun flush() {
        if (closed) return
        sheetWriter.flush()
        zipOut.flush()
    }

    override fun close() {
        if (closed) return
        closed = true
        runCatching {
            sheetWriter.write("</sheetData></worksheet>")
            sheetWriter.flush()
            zipOut.closeEntry()
            zipOut.finish()
        }
        runCatching { zipOut.close() }
    }

    private fun writeHeaderRow() {
        val sb = rowBuilder
        sb.setLength(0)
        sb.append("<row r=\"1\">")
        for (i in headers.indices) {
            sb.append("<c r=\"").append(colLetters[i]).append("1\" s=\"1\" t=\"inlineStr\"><is><t>")
                .append(escapeXml(headers[i]))
                .append("</t></is></c>")
        }
        sb.append("</row>\n")
        sheetWriter.write(sb.toString())
    }

    private fun writeStaticEntry(entryName: String, xml: String) {
        zipOut.putNextEntry(ZipEntry(entryName))
        zipOut.write(xml.toByteArray(StandardCharsets.UTF_8))
        zipOut.closeEntry()
    }

    private fun appendInlineStrCell(sb: StringBuilder, col: Int, row: Int, value: String) {
        if (col >= colLetters.size) return
        sb.append("<c r=\"").append(colLetters[col]).append(row).append("\" t=\"inlineStr\"><is><t>")
            .append(escapeXml(value))
            .append("</t></is></c>")
    }

    private fun appendIntCell(sb: StringBuilder, col: Int, row: Int, value: Int?) {
        if (value == null || col >= colLetters.size) return
        sb.append("<c r=\"").append(colLetters[col]).append(row).append("\"><v>").append(value).append("</v></c>")
    }

    private fun appendLongCell(sb: StringBuilder, col: Int, row: Int, value: Long) {
        if (col >= colLetters.size) return
        if (value >= MAX_EXACT_IEEE754_INT || value <= -MAX_EXACT_IEEE754_INT) {
            appendInlineStrCell(sb, col, row, value.toString())
        } else {
            sb.append("<c r=\"").append(colLetters[col]).append(row).append("\"><v>").append(value).append("</v></c>")
        }
    }

    private fun appendFloatCell(sb: StringBuilder, col: Int, row: Int, value: Float?, pattern: String) {
        if (value == null || !value.isFinite() || col >= colLetters.size) return
        sb.append("<c r=\"").append(colLetters[col]).append(row).append("\"><v>")
            .append(String.format(Locale.US, pattern, value))
            .append("</v></c>")
    }

    private fun appendDoubleCell(sb: StringBuilder, col: Int, row: Int, value: Double?, pattern: String) {
        if (value == null || !value.isFinite() || col >= colLetters.size) return
        sb.append("<c r=\"").append(colLetters[col]).append(row).append("\"><v>")
            .append(String.format(Locale.US, pattern, value))
            .append("</v></c>")
    }

    private fun appendVec3Cells(sb: StringBuilder, startCol: Int, row: Int, v: Vec3?, pattern: String) {
        if (v == null) return
        appendFloatCell(sb, startCol, row, v.x, pattern)
        appendFloatCell(sb, startCol + 1, row, v.y, pattern)
        appendFloatCell(sb, startCol + 2, row, v.z, pattern)
    }

    companion object {
        private const val SHEET_BUFFER_BYTES = 64 * 1024
        private const val MAX_EXACT_IEEE754_INT = 9_000_000_000_000_000L

        private const val CONTENT_TYPES_XML = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">
<Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/>
<Default Extension="xml" ContentType="application/xml"/>
<Override PartName="/xl/workbook.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml"/>
<Override PartName="/xl/worksheets/sheet1.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml"/>
<Override PartName="/xl/styles.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.styles+xml"/>
</Types>"""

        private const val ROOT_RELS_XML = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
<Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="xl/workbook.xml"/>
</Relationships>"""

        private const val WORKBOOK_XML = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<workbook xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main" xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships">
<sheets>
<sheet name="Telemetry" sheetId="1" r:id="rId1"/>
</sheets>
</workbook>"""

        private const val WORKBOOK_RELS_XML = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
<Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet" Target="worksheets/sheet1.xml"/>
<Relationship Id="rId2" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/styles" Target="styles.xml"/>
</Relationships>"""

        private const val STYLES_XML = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<styleSheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">
<fonts count="2">
<font><sz val="11"/><name val="Calibri"/></font>
<font><b/><sz val="11"/><name val="Calibri"/></font>
</fonts>
<fills count="2">
<fill><patternFill patternType="none"/></fill>
<fill><patternFill patternType="gray125"/></fill>
</fills>
<borders count="1">
<border><left/><right/><top/><bottom/><diagonal/></border>
</borders>
<cellStyleXfs count="1">
<xf numFmtId="0" fontId="0" fillId="0" borderId="0"/>
</cellStyleXfs>
<cellXfs count="2">
<xf numFmtId="0" fontId="0" fillId="0" borderId="0" xfId="0"/>
<xf numFmtId="0" fontId="1" fillId="0" borderId="0" xfId="0" applyFont="1"/>
</cellXfs>
<cellStyles count="1">
<cellStyle name="Normal" xfId="0" builtinId="0"/>
</cellStyles>
</styleSheet>"""

        private const val SHEET_HEADER_XML = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main"><sheetViews><sheetView tabSelected="1" workbookViewId="0"><pane ySplit="1" topLeftCell="A2" activePane="bottomLeft" state="frozen"/></sheetView></sheetViews><sheetData>
"""

        internal fun escapeXml(text: String): String = buildString(text.length) {
            for (ch in text) {
                when (ch) {
                    '&' -> append("&amp;")
                    '<' -> append("&lt;")
                    '>' -> append("&gt;")
                    '"' -> append("&quot;")
                    '\'' -> append("&apos;")
                    else -> append(ch)
                }
            }
        }
    }
}
