package com.homehub.app.feature.filetools.data

import android.content.Context
import android.graphics.Color
import android.graphics.Paint
import android.graphics.pdf.PdfDocument
import android.net.Uri
import android.util.Xml
import com.homehub.app.core.util.Result
import com.homehub.app.feature.filetools.domain.model.FileToolResult
import org.xmlpull.v1.XmlPullParser
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.nio.charset.StandardCharsets
import java.util.zip.ZipInputStream

/**
 * Lightweight offline converter for OOXML documents (`.docx`, `.xlsx`, `.pptx`)
 * using built-in `ZipInputStream`, `XmlPullParser`, and `PdfDocument`.
 */
class OfficeConverterHelper(
    private val context: Context,
    private val documentSaver: DocumentSaver = DocumentSaver(context)
) {

    enum class OutputFormat(val extension: String, val mimeType: String) {
        PDF("pdf", "application/pdf"),
        TXT("txt", "text/plain"),
        CSV("csv", "text/csv")
    }

    fun convert(uri: Uri, outputFormat: OutputFormat): Result<FileToolResult> {
        val displayName = documentSaver.resolveDisplayName(uri)
        val entries = readZipEntries(uri)
            ?: return Result.Error("Unable to open document. Make sure it is a valid .docx, .xlsx, or .pptx file.")

        val docType = detectType(displayName, entries.keys)
            ?: return Result.Error("Unsupported file. Only .docx, .xlsx, and .pptx are supported offline.")

        val extractedText = try {
            when (docType) {
                OfficeType.DOCX -> extractDocx(entries)
                OfficeType.XLSX -> extractXlsx(entries, asCsv = outputFormat == OutputFormat.CSV)
                OfficeType.PPTX -> extractPptx(entries)
            }
        } catch (t: Throwable) {
            return Result.Error("Failed to parse document XML: ${t.message ?: "corrupt file"}")
        }

        if (extractedText.isBlank()) {
            return Result.Error("No readable text content found inside $displayName.")
        }

        val effectiveFormat = if (outputFormat == OutputFormat.CSV && docType != OfficeType.XLSX) {
            OutputFormat.TXT
        } else {
            outputFormat
        }

        val baseName = displayName.substringBeforeLast('.').ifBlank { "converted_office" }
        val outFileName = "${baseName}_${System.currentTimeMillis()}.${effectiveFormat.extension}"

        val outBytes = when (effectiveFormat) {
            OutputFormat.TXT, OutputFormat.CSV -> extractedText.toByteArray(StandardCharsets.UTF_8)
            OutputFormat.PDF -> renderTextToPdf(extractedText)
        }

        return when (val saved = documentSaver.saveBytes(outFileName, effectiveFormat.mimeType, outBytes)) {
            is Result.Success -> Result.Success(
                FileToolResult(
                    title = "Converted ${docType.name} to ${effectiveFormat.name}",
                    outputFileNames = listOf(saved.data),
                    locationLabel = "Documents/GuturGu/",
                    totalBytes = outBytes.size.toLong()
                )
            )
            is Result.Error -> saved
            is Result.Loading -> Result.Error("Unexpected loading state.")
        }
    }

    private fun readZipEntries(uri: Uri): Map<String, ByteArray>? {
        return try {
            val map = mutableMapOf<String, ByteArray>()
            var entryCount = 0
            var totalBytes = 0L
            val maxEntries = 200
            val maxTotalBytes = 50L * 1024L * 1024L
            val bufCopy = ByteArray(8192)
            context.contentResolver.openInputStream(uri)?.use { raw ->
                ZipInputStream(raw).use { zis ->
                    var entry = zis.nextEntry
                    while (entry != null && entryCount < maxEntries) {
                        entryCount++
                        if (!entry.isDirectory && isRelevantXml(entry.name)) {
                            val buf = ByteArrayOutputStream()
                            while (true) {
                                val read = zis.read(bufCopy)
                                if (read <= 0) break
                                totalBytes += read
                                if (totalBytes > maxTotalBytes) {
                                    throw IllegalStateException("Office document XML exceeds 50 MB limit.")
                                }
                                buf.write(bufCopy, 0, read)
                            }
                            map[entry.name] = buf.toByteArray()
                        }
                        zis.closeEntry()
                        entry = zis.nextEntry
                    }
                }
            } ?: return null
            map
        } catch (_: Throwable) {
            null
        }
    }

    private fun isRelevantXml(name: String): Boolean {
        return name == "word/document.xml" ||
            name == "xl/sharedStrings.xml" ||
            (name.startsWith("xl/worksheets/sheet") && name.endsWith(".xml")) ||
            (name.startsWith("ppt/slides/slide") && name.endsWith(".xml"))
    }

    private fun detectType(fileName: String, keys: Set<String>): OfficeType? {
        return when {
            "word/document.xml" in keys || fileName.endsWith(".docx", ignoreCase = true) -> OfficeType.DOCX
            keys.any { it.startsWith("xl/worksheets/") } || fileName.endsWith(".xlsx", ignoreCase = true) -> OfficeType.XLSX
            keys.any { it.startsWith("ppt/slides/") } || fileName.endsWith(".pptx", ignoreCase = true) -> OfficeType.PPTX
            else -> null
        }
    }

    private fun extractDocx(entries: Map<String, ByteArray>): String {
        val xmlBytes = entries["word/document.xml"] ?: return ""
        val sb = StringBuilder()
        val parser = Xml.newPullParser().apply {
            setInput(ByteArrayInputStream(xmlBytes), "UTF-8")
        }
        var inText = false
        var event = parser.eventType
        while (event != XmlPullParser.END_DOCUMENT) {
            when (event) {
                XmlPullParser.START_TAG -> {
                    when (parser.name) {
                        "t", "w:t" -> inText = true
                        "tab", "w:tab" -> sb.append('\t')
                        "br", "w:br" -> sb.append('\n')
                    }
                }
                XmlPullParser.TEXT -> if (inText) sb.append(parser.text)
                XmlPullParser.END_TAG -> {
                    when (parser.name) {
                        "t", "w:t" -> inText = false
                        "p", "w:p" -> sb.append('\n')
                    }
                }
            }
            event = parser.next()
        }
        return sb.toString().trim()
    }

    private fun extractXlsx(entries: Map<String, ByteArray>, asCsv: Boolean): String {
        val sharedStrings = entries["xl/sharedStrings.xml"]?.let { parseSharedStrings(it) } ?: emptyList()
        val sheets = entries.keys
            .filter { it.startsWith("xl/worksheets/sheet") && it.endsWith(".xml") }
            .sortedBy { extractTrailingNumber(it) }

        val sb = StringBuilder()
        sheets.forEachIndexed { idx, sheetPath ->
            if (!asCsv && sheets.size > 1) {
                if (idx > 0) sb.append("\n\n")
                sb.append("=== Sheet ${idx + 1} ===\n")
            } else if (asCsv && idx > 0) {
                sb.append('\n')
            }
            val xmlBytes = entries[sheetPath] ?: return@forEachIndexed
            sb.append(parseWorksheet(xmlBytes, sharedStrings, asCsv))
        }
        return sb.toString().trim()
    }

    private fun parseSharedStrings(xmlBytes: ByteArray): List<String> {
        val list = mutableListOf<String>()
        val parser = Xml.newPullParser().apply {
            setInput(ByteArrayInputStream(xmlBytes), "UTF-8")
        }
        var current = StringBuilder()
        var inSi = false
        var inT = false
        var event = parser.eventType
        while (event != XmlPullParser.END_DOCUMENT) {
            when (event) {
                XmlPullParser.START_TAG -> {
                    if (parser.name == "si") {
                        inSi = true
                        current = StringBuilder()
                    } else if (inSi && parser.name == "t") {
                        inT = true
                    }
                }
                XmlPullParser.TEXT -> if (inSi && inT) current.append(parser.text)
                XmlPullParser.END_TAG -> {
                    if (parser.name == "t") inT = false
                    else if (parser.name == "si") {
                        list.add(current.toString())
                        inSi = false
                    }
                }
            }
            event = parser.next()
        }
        return list
    }

    private fun parseWorksheet(
        xmlBytes: ByteArray,
        sharedStrings: List<String>,
        asCsv: Boolean
    ): String {
        val sb = StringBuilder()
        val parser = Xml.newPullParser().apply {
            setInput(ByteArrayInputStream(xmlBytes), "UTF-8")
        }
        var currentRow = mutableListOf<String>()
        var cellType: String? = null
        var inValue = false
        var inInlineText = false
        var cellValue = StringBuilder()

        var event = parser.eventType
        while (event != XmlPullParser.END_DOCUMENT) {
            when (event) {
                XmlPullParser.START_TAG -> {
                    when (parser.name) {
                        "row" -> currentRow = mutableListOf()
                        "c" -> {
                            cellType = parser.getAttributeValue(null, "t")
                            cellValue = StringBuilder()
                        }
                        "v" -> inValue = true
                        "t" -> inInlineText = true
                    }
                }
                XmlPullParser.TEXT -> {
                    if (inValue || inInlineText) cellValue.append(parser.text)
                }
                XmlPullParser.END_TAG -> {
                    when (parser.name) {
                        "v" -> inValue = false
                        "t" -> inInlineText = false
                        "c" -> {
                            val raw = cellValue.toString()
                            val resolved = if (cellType == "s") {
                                raw.toIntOrNull()?.let { idx -> sharedStrings.getOrNull(idx) } ?: raw
                            } else {
                                raw
                            }
                            currentRow.add(resolved)
                        }
                        "row" -> {
                            if (currentRow.isNotEmpty()) {
                                val line = if (asCsv) {
                                    currentRow.joinToString(",") { escapeCsv(it) }
                                } else {
                                    currentRow.joinToString(" | ")
                                }
                                sb.append(line).append('\n')
                            }
                        }
                    }
                }
            }
            event = parser.next()
        }
        return sb.toString()
    }

    private fun extractPptx(entries: Map<String, ByteArray>): String {
        val slides = entries.keys
            .filter { it.startsWith("ppt/slides/slide") && it.endsWith(".xml") }
            .sortedBy { extractTrailingNumber(it) }

        val sb = StringBuilder()
        slides.forEachIndexed { idx, slidePath ->
            val xmlBytes = entries[slidePath] ?: return@forEachIndexed
            val slideText = extractSlideText(xmlBytes)
            if (slideText.isNotBlank()) {
                if (sb.isNotEmpty()) sb.append("\n\n")
                sb.append("--- Slide ${idx + 1} ---\n").append(slideText)
            }
        }
        return sb.toString().trim()
    }

    private fun extractSlideText(xmlBytes: ByteArray): String {
        val sb = StringBuilder()
        val parser = Xml.newPullParser().apply {
            setInput(ByteArrayInputStream(xmlBytes), "UTF-8")
        }
        var inText = false
        var event = parser.eventType
        while (event != XmlPullParser.END_DOCUMENT) {
            when (event) {
                XmlPullParser.START_TAG -> if (parser.name == "t" || parser.name == "a:t") inText = true
                XmlPullParser.TEXT -> if (inText) sb.append(parser.text)
                XmlPullParser.END_TAG -> {
                    if (parser.name == "t" || parser.name == "a:t") inText = false
                    else if (parser.name == "p" || parser.name == "a:p") sb.append('\n')
                }
            }
            event = parser.next()
        }
        return sb.toString().trim()
    }

    private fun renderTextToPdf(text: String): ByteArray {
        val pdf = PdfDocument()
        return try {
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.BLACK
                textSize = 11f
            }
            val pageW = 595
            val pageH = 842
            val margin = 40f
            val maxLineW = pageW - margin * 2
            val lineHeight = 16f

            val wrappedLines = wrapLines(text, paint, maxLineW)
            val linesPerPage = ((pageH - margin * 2) / lineHeight).toInt().coerceAtLeast(1)

            var pageNum = 1
            var index = 0
            while (index < wrappedLines.size) {
                val pageInfo = PdfDocument.PageInfo.Builder(pageW, pageH, pageNum++).create()
                val page = pdf.startPage(pageInfo)
                page.canvas.drawColor(Color.WHITE)
                var y = margin + lineHeight
                val end = (index + linesPerPage).coerceAtMost(wrappedLines.size)
                for (i in index until end) {
                    page.canvas.drawText(wrappedLines[i], margin, y, paint)
                    y += lineHeight
                }
                pdf.finishPage(page)
                index = end
            }

            val out = ByteArrayOutputStream()
            pdf.writeTo(out)
            out.toByteArray()
        } finally {
            pdf.close()
        }
    }

    private fun wrapLines(text: String, paint: Paint, maxWidth: Float): List<String> {
        val result = mutableListOf<String>()
        text.split('\n').forEach { paragraph ->
            if (paragraph.isEmpty()) {
                result.add("")
                return@forEach
            }
            var start = 0
            while (start < paragraph.length) {
                val count = paint.breakText(paragraph, start, paragraph.length, true, maxWidth, null)
                    .coerceAtLeast(1)
                result.add(paragraph.substring(start, start + count))
                start += count
            }
        }
        return result
    }

    private fun extractTrailingNumber(path: String): Int {
        val digits = path.substringAfterLast('/').filter { it.isDigit() }
        return digits.toIntOrNull() ?: 0
    }

    private fun escapeCsv(value: String): String {
        val needsQuotes = value.contains(',') || value.contains('"') || value.contains('\n')
        return if (needsQuotes) "\"${value.replace("\"", "\"\"")}\"" else value
    }

    private enum class OfficeType { DOCX, XLSX, PPTX }
}
