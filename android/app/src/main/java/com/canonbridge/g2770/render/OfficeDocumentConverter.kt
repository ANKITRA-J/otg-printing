package com.canonbridge.g2770.render

import android.content.ContentResolver
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.net.Uri
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import com.canonbridge.g2770.model.PaperSize
import java.io.BufferedOutputStream
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.nio.charset.StandardCharsets
import java.util.Locale
import java.util.zip.ZipInputStream
import javax.xml.parsers.DocumentBuilderFactory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.w3c.dom.Element
import org.w3c.dom.Node

/**
 * Pure-Kotlin offline document converter supporting Word (.docx), OpenDocument (.odt),
 * Rich Text (.rtf), and plain text/Markdown (.txt, .md, .csv) -> multi-page PDF.
 */
object OfficeDocumentConverter {
    sealed class DocBlock {
        data class Paragraph(
            val text: String,
            val headingLevel: Int = 0,
            val bold: Boolean = false,
            val italic: Boolean = false,
            val bullet: Boolean = false
        ) : DocBlock()

        data class Table(val rows: List<List<String>>) : DocBlock()
        data class ImageBytes(val bytes: ByteArray) : DocBlock()
        object PageBreak : DocBlock()
    }

    private val SUPPORTED_EXTS = setOf("docx", "doc", "odt", "rtf", "txt", "md", "csv")
    private val SUPPORTED_MIMES = setOf(
        "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
        "application/msword",
        "application/vnd.oasis.opendocument.text",
        "application/rtf",
        "text/rtf",
        "text/plain",
        "text/markdown",
        "text/csv"
    )

    fun isSupportedDocument(resolver: ContentResolver, uri: Uri, displayName: String): Boolean {
        val mime = resolver.getType(uri).orEmpty().lowercase(Locale.US)
        if (mime in SUPPORTED_MIMES) return true
        val ext = displayName.substringAfterLast('.', "").lowercase(Locale.US)
        return ext in SUPPORTED_EXTS
    }

    suspend fun convertToPdf(
        context: Context,
        uri: Uri,
        displayName: String,
        paperSize: PaperSize
    ): File = withContext(Dispatchers.IO) {
        val bytes = context.contentResolver.openInputStream(uri)?.use { inp ->
            val out = ByteArrayOutputStream()
            inp.copyTo(out)
            out.toByteArray()
        } ?: throw IllegalStateException("Cannot read selected document")

        if (bytes.isEmpty()) throw IllegalStateException("Selected document is empty")

        val ext = displayName.substringAfterLast('.', "").lowercase(Locale.US)
        val mime = context.contentResolver.getType(uri).orEmpty().lowercase(Locale.US)
        val blocks = parseDocumentBytes(bytes, ext, mime)
        renderBlocksToPdfFile(context.cacheDir, blocks, paperSize)
    }

    internal fun parseDocumentBytes(bytes: ByteArray, ext: String, mime: String = ""): List<DocBlock> {
        val isZip = bytes.size >= 4 && bytes[0] == 0x50.toByte() && bytes[1] == 0x4B.toByte()
        val headerStr = String(bytes, 0, minOf(bytes.size, 32), StandardCharsets.US_ASCII).trimStart()
        val isRtf = headerStr.startsWith("{\\rtf")
        val isOle2 = bytes.size >= 8 &&
            bytes[0] == 0xD0.toByte() && bytes[1] == 0xCF.toByte() &&
            bytes[2] == 0x11.toByte() && bytes[3] == 0xE0.toByte()

        if (isZip) {
            val zipEntries = readZipEntries(bytes)
            if (zipEntries.containsKey("word/document.xml")) {
                return parseDocxEntries(zipEntries)
            }
            if (zipEntries.containsKey("content.xml")) {
                return parseOdtContentXml(zipEntries.getValue("content.xml"))
            }
            throw IllegalArgumentException("Unsupported archive container (expected Word .docx or OpenDocument .odt)")
        }

        if (isRtf || ext == "rtf" || mime.contains("rtf")) {
            return parseRtfBlocks(bytes)
        }

        if (isOle2 || ext == "doc") {
            val extracted = extractReadableOleText(bytes)
            if (extracted.isNotEmpty()) return extracted
            throw IllegalArgumentException("Legacy binary .doc cannot be parsed offline; re-save as .docx/.pdf or use Cloud Print")
        }

        if (ext in setOf("txt", "md", "csv") || mime.startsWith("text/")) {
            return parsePlainTextBlocks(String(bytes, StandardCharsets.UTF_8), isMarkdown = ext == "md")
        }

        throw IllegalArgumentException("Unsupported document format ($ext)")
    }

    private fun readZipEntries(zipBytes: ByteArray): Map<String, ByteArray> {
        val map = LinkedHashMap<String, ByteArray>()
        ZipInputStream(ByteArrayInputStream(zipBytes)).use { zis ->
            var entry = zis.nextEntry
            var totalBytes = 0L
            while (entry != null) {
                if (!entry.isDirectory && !entry.name.contains("..")) {
                    val buf = ByteArrayOutputStream()
                    val chunk = ByteArray(8192)
                    while (true) {
                        val n = zis.read(chunk)
                        if (n <= 0) break
                        totalBytes += n
                        if (totalBytes > 64L * 1024L * 1024L) {
                            throw IllegalStateException("Document archive too large")
                        }
                        buf.write(chunk, 0, n)
                    }
                    map[entry.name] = buf.toByteArray()
                }
                zis.closeEntry()
                entry = zis.nextEntry
            }
        }
        return map
    }

    internal fun parseDocxEntries(entries: Map<String, ByteArray>): List<DocBlock> {
        val docXml = entries["word/document.xml"]
            ?: throw IllegalArgumentException("Invalid .docx: missing word/document.xml")

        val relTargets = HashMap<String, String>()
        entries["word/_rels/document.xml.rels"]?.let { relBytes ->
            val relDoc = parseXmlDom(relBytes)
            val relNodes = relDoc.getElementsByTagName("*")
            for (i in 0 until relNodes.length) {
                val el = relNodes.item(i) as? Element ?: continue
                if (localTagName(el) == "Relationship") {
                    val id = el.getAttribute("Id")
                    val target = el.getAttribute("Target")
                    if (id.isNotBlank() && target.isNotBlank()) {
                        val normalized = if (target.startsWith("/")) target.trimStart('/') else "word/$target"
                        relTargets[id] = normalized
                    }
                }
            }
        }

        val root = parseXmlDom(docXml).documentElement ?: return emptyList()
        val body = childElements(root).firstOrNull { localTagName(it) == "body" } ?: root
        val blocks = mutableListOf<DocBlock>()

        fun extractParagraph(pEl: Element, collectTextOnly: Boolean): String {
            val sb = StringBuilder()
            var heading = 0
            var bold = false
            var italic = false
            var bullet = false

            fun walk(node: Node) {
                if (node.nodeType != Node.ELEMENT_NODE) return
                val el = node as Element
                when (localTagName(el)) {
                    "pStyle" -> {
                        val v = attrValDom(el, "val").orEmpty()
                        heading = when {
                            v.equals("Title", true) || v.contains("Heading1", true) -> 1
                            v.contains("Heading2", true) -> 2
                            v.contains("Heading", true) -> 3
                            else -> 0
                        }
                    }
                    "numPr" -> bullet = true
                    "b" -> {
                        val v = attrValDom(el, "val")
                        if (v == null || (v != "0" && !v.equals("false", true))) bold = true
                    }
                    "i" -> {
                        val v = attrValDom(el, "val")
                        if (v == null || (v != "0" && !v.equals("false", true))) italic = true
                    }
                    "tab" -> sb.append("    ")
                    "br" -> {
                        if (!collectTextOnly && attrValDom(el, "type").equals("page", true)) {
                            val pending = sb.toString().trim()
                            if (pending.isNotEmpty()) {
                                blocks.add(DocBlock.Paragraph(pending, heading, bold, italic, bullet))
                                sb.clear()
                            }
                            blocks.add(DocBlock.PageBreak)
                        } else {
                            sb.append('\n')
                        }
                    }
                    "blip" -> if (!collectTextOnly) {
                        val rId = attrValDom(el, "embed")
                        val imgBytes = rId?.let { relTargets[it] }?.let { entries[it] }
                        if (imgBytes != null) blocks.add(DocBlock.ImageBytes(imgBytes))
                    }
                    "imagedata" -> if (!collectTextOnly) {
                        val rId = attrValDom(el, "id")
                        val imgBytes = rId?.let { relTargets[it] }?.let { entries[it] }
                        if (imgBytes != null) blocks.add(DocBlock.ImageBytes(imgBytes))
                    }
                    "t", "delText" -> sb.append(el.textContent.orEmpty())
                    else -> {
                        val children = el.childNodes
                        for (i in 0 until children.length) {
                            walk(children.item(i))
                        }
                    }
                }
            }

            walk(pEl)
            val txt = sb.toString().trimEnd()
            if (!collectTextOnly && txt.isNotBlank()) {
                blocks.add(DocBlock.Paragraph(txt, heading, bold, italic, bullet))
            }
            return txt
        }

        for (child in childElements(body)) {
            when (localTagName(child)) {
                "p" -> extractParagraph(child, collectTextOnly = false)
                "tbl" -> {
                    val rows = mutableListOf<List<String>>()
                    for (tr in childElements(child).filter { localTagName(it) == "tr" }) {
                        val row = mutableListOf<String>()
                        for (tc in childElements(tr).filter { localTagName(it) == "tc" }) {
                            val cellLines = childElements(tc)
                                .filter { localTagName(it) == "p" }
                                .map { extractParagraph(it, collectTextOnly = true).trim() }
                                .filter { it.isNotEmpty() }
                            row.add(cellLines.joinToString("\n"))
                        }
                        if (row.any { it.isNotEmpty() }) rows.add(row)
                    }
                    if (rows.isNotEmpty()) blocks.add(DocBlock.Table(rows))
                }
            }
        }
        return blocks
    }

    internal fun parseOdtContentXml(xmlBytes: ByteArray): List<DocBlock> {
        val doc = parseXmlDom(xmlBytes)
        val blocks = mutableListOf<DocBlock>()

        fun extractText(el: Element): String {
            val sb = StringBuilder()
            val children = el.childNodes
            for (i in 0 until children.length) {
                val n = children.item(i)
                when (n.nodeType) {
                    Node.TEXT_NODE, Node.CDATA_SECTION_NODE -> sb.append(n.nodeValue.orEmpty())
                    Node.ELEMENT_NODE -> {
                        val ce = n as Element
                        when (localTagName(ce)) {
                            "s" -> sb.append(' ')
                            "tab" -> sb.append("    ")
                            "line-break" -> sb.append('\n')
                            else -> sb.append(extractText(ce))
                        }
                    }
                }
            }
            return sb.toString()
        }

        fun walkOdt(el: Element, inListItem: Boolean) {
            when (localTagName(el)) {
                "h" -> {
                    val t = extractText(el).trim()
                    val lvl = attrValDom(el, "outline-level")?.toIntOrNull()?.coerceIn(1, 3) ?: 1
                    if (t.isNotEmpty()) blocks.add(DocBlock.Paragraph(t, headingLevel = lvl))
                }
                "p" -> {
                    val t = extractText(el).trim()
                    if (t.isNotEmpty()) blocks.add(DocBlock.Paragraph(t, bullet = inListItem))
                }
                "table" -> {
                    val rows = mutableListOf<List<String>>()
                    for (tr in childElements(el).filter { localTagName(it) == "table-row" }) {
                        val row = childElements(tr)
                            .filter { localTagName(it) == "table-cell" }
                            .map { cell ->
                                childElements(cell)
                                    .map { extractText(it).trim() }
                                    .filter { it.isNotEmpty() }
                                    .joinToString("\n")
                            }
                        if (row.any { it.isNotEmpty() }) rows.add(row)
                    }
                    if (rows.isNotEmpty()) blocks.add(DocBlock.Table(rows))
                }
                "list-item" -> childElements(el).forEach { walkOdt(it, true) }
                else -> childElements(el).forEach { walkOdt(it, inListItem) }
            }
        }

        doc.documentElement?.let { walkOdt(it, false) }
        return blocks
    }

    internal fun parseRtfBlocks(bytes: ByteArray): List<DocBlock> {
        val raw = String(bytes, StandardCharsets.ISO_8859_1)
        val out = StringBuilder()
        var i = 0
        var depth = 0
        var skipDepth = -1
        val skipGroups = setOf("fonttbl", "colortbl", "stylesheet", "info", "pict", "object", "header", "footer")

        while (i < raw.length) {
            val ch = raw[i]
            when (ch) {
                '{' -> {
                    depth++
                    i++
                }
                '}' -> {
                    if (depth == skipDepth) skipDepth = -1
                    depth = (depth - 1).coerceAtLeast(0)
                    i++
                }
                '\\' -> {
                    i++
                    if (i >= raw.length) break
                    val next = raw[i]
                    if (next == '\'' && i + 2 < raw.length) {
                        val hex = raw.substring(i + 1, i + 3).toIntOrNull(16)
                        if (hex != null && skipDepth < 0) out.append(hex.toChar())
                        i += 3
                    } else if (!next.isLetter()) {
                        if (skipDepth < 0 && next in setOf('\\', '{', '}')) out.append(next)
                        i++
                    } else {
                        val start = i
                        while (i < raw.length && raw[i].isLetter()) i++
                        val word = raw.substring(start, i)
                        while (i < raw.length && (raw[i].isDigit() || raw[i] == '-')) i++
                        if (i < raw.length && raw[i] == ' ') i++
                        if (word in skipGroups && skipDepth < 0) {
                            skipDepth = depth
                        } else if (skipDepth < 0) {
                            when (word) {
                                "par", "line" -> out.append('\n')
                                "tab" -> out.append("    ")
                            }
                        }
                    }
                }
                '\r', '\n' -> i++
                else -> {
                    if (skipDepth < 0) out.append(ch)
                    i++
                }
            }
        }
        return parsePlainTextBlocks(out.toString(), isMarkdown = false)
    }

    internal fun parsePlainTextBlocks(text: String, isMarkdown: Boolean): List<DocBlock> {
        val lines = text.replace("\r\n", "\n").replace('\r', '\n').split('\n')
        return lines.mapNotNull { line ->
            val trimmed = line.trimEnd()
            if (trimmed.isBlank()) {
                DocBlock.Paragraph("")
            } else if (isMarkdown && trimmed.startsWith("#")) {
                val lvl = trimmed.takeWhile { it == '#' }.length.coerceIn(1, 3)
                DocBlock.Paragraph(trimmed.drop(lvl).trim(), headingLevel = lvl)
            } else if (isMarkdown && (trimmed.startsWith("- ") || trimmed.startsWith("* "))) {
                DocBlock.Paragraph(trimmed.drop(2).trim(), bullet = true)
            } else {
                DocBlock.Paragraph(trimmed)
            }
        }
    }

    private fun extractReadableOleText(bytes: ByteArray): List<DocBlock> {
        val runs = mutableListOf<String>()
        // Scan UTF-16LE runs commonly used in modern Word .doc WordDocument streams
        val cur = StringBuilder()
        var i = 0
        while (i + 1 < bytes.size) {
            val lo = bytes[i].toInt() and 0xFF
            val hi = bytes[i + 1].toInt() and 0xFF
            val code = lo or (hi shl 8)
            val isPrintable = (code in 32..126) || code == 9 || code == 10 || code == 13 || (code in 0x0900..0x097F)
            if (isPrintable && hi == 0 || (code in 0x0900..0x097F)) {
                cur.append(code.toChar())
            } else {
                if (cur.length >= 24) {
                    val s = cur.toString().trim()
                    if (s.count { it.isLetterOrDigit() } >= 12) runs.add(s)
                }
                cur.clear()
            }
            i += 2
        }
        if (cur.length >= 24) runs.add(cur.toString().trim())
        val filtered = runs.filter { !it.contains("Microsoft Word") && !it.contains("Root Entry") && !it.contains("Normal.dotm") }
        if (filtered.isEmpty()) return emptyList()
        return parsePlainTextBlocks(filtered.joinToString("\n\n"), isMarkdown = false)
    }

    private fun renderBlocksToPdfFile(cacheDir: File, blocks: List<DocBlock>, paperSize: PaperSize): File {
        val pageW = paperSize.widthPt.coerceAtLeast(288)
        val pageH = paperSize.heightPt.coerceAtLeast(360)
        val margin = 38f
        val contentW = (pageW - margin * 2).toInt().coerceAtLeast(100)
        val maxY = pageH - margin

        val bodyPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.BLACK
            textSize = 11f
            typeface = Typeface.SERIF
        }
        val boldPaint = TextPaint(bodyPaint).apply {
            typeface = Typeface.create(Typeface.SERIF, Typeface.BOLD)
        }
        val italicPaint = TextPaint(bodyPaint).apply {
            typeface = Typeface.create(Typeface.SERIF, Typeface.ITALIC)
        }
        val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.rgb(180, 180, 180)
            strokeWidth = 0.75f
            style = Paint.Style.STROKE
        }
        val imgPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)

        val outFile = File.createTempFile("canon_doc_", ".pdf", cacheDir)
        val doc = PdfDocument()
        try {
            var pageNum = 1
            var page = doc.startPage(PdfDocument.PageInfo.Builder(pageW, pageH, pageNum).create())
            page.canvas.drawColor(Color.WHITE)
            var cursorY = margin

            fun newPage() {
                doc.finishPage(page)
                pageNum++
                page = doc.startPage(PdfDocument.PageInfo.Builder(pageW, pageH, pageNum).create())
                page.canvas.drawColor(Color.WHITE)
                cursorY = margin
            }

            val items = if (blocks.isEmpty()) listOf(DocBlock.Paragraph("(Empty document)")) else blocks
            for (block in items) {
                when (block) {
                    is DocBlock.PageBreak -> if (cursorY > margin + 2f) newPage()
                    is DocBlock.Paragraph -> {
                        if (block.text.isEmpty()) {
                            cursorY += 8f
                            if (cursorY > maxY - 12f) newPage()
                            continue
                        }
                        val paint = when {
                            block.headingLevel == 1 -> TextPaint(boldPaint).apply { textSize = 17f }
                            block.headingLevel == 2 -> TextPaint(boldPaint).apply { textSize = 14f }
                            block.headingLevel >= 3 || block.bold -> boldPaint
                            block.italic -> italicPaint
                            else -> bodyPaint
                        }
                        val indent = if (block.bullet) 14 else 0
                        val display = if (block.bullet) "•  ${block.text}" else block.text
                        val layout = StaticLayout.Builder
                            .obtain(display, 0, display.length, paint, (contentW - indent).coerceAtLeast(60))
                            .setAlignment(Layout.Alignment.ALIGN_NORMAL)
                            .setLineSpacing(2f, 1.12f)
                            .build()
                        val h = layout.height.toFloat()
                        if (cursorY + h > maxY && cursorY > margin + 2f) newPage()
                        page.canvas.save()
                        page.canvas.translate(margin + indent, cursorY)
                        layout.draw(page.canvas)
                        page.canvas.restore()
                        cursorY += h + (if (block.headingLevel > 0) 8f else 5f)
                    }
                    is DocBlock.Table -> {
                        for (row in block.rows) {
                            val cols = row.size.coerceAtLeast(1)
                            val colW = contentW / cols
                            val layouts = row.map { cell ->
                                StaticLayout.Builder
                                    .obtain(cell, 0, cell.length, bodyPaint, (colW - 8).coerceAtLeast(30))
                                    .setAlignment(Layout.Alignment.ALIGN_NORMAL)
                                    .build()
                            }
                            val rowH = (layouts.maxOfOrNull { it.height } ?: 14) + 8f
                            if (cursorY + rowH > maxY && cursorY > margin + 2f) newPage()
                            for (c in row.indices) {
                                val x = margin + c * colW
                                page.canvas.drawRect(x, cursorY, x + colW, cursorY + rowH, borderPaint)
                                page.canvas.save()
                                page.canvas.translate(x + 4f, cursorY + 4f)
                                layouts[c].draw(page.canvas)
                                page.canvas.restore()
                            }
                            cursorY += rowH
                        }
                        cursorY += 8f
                    }
                    is DocBlock.ImageBytes -> {
                        val bmp = BitmapFactory.decodeByteArray(block.bytes, 0, block.bytes.size)
                        if (bmp != null) {
                            try {
                                val maxImgW = contentW.toFloat()
                                val maxImgH = (maxY - margin) * 0.75f
                                val scale = minOf(maxImgW / bmp.width, maxImgH / bmp.height, 1f)
                                val drawW = bmp.width * scale
                                val drawH = bmp.height * scale
                                if (cursorY + drawH > maxY && cursorY > margin + 2f) newPage()
                                val dst = android.graphics.RectF(margin, cursorY, margin + drawW, cursorY + drawH)
                                page.canvas.drawBitmap(bmp, null, dst, imgPaint)
                                cursorY += drawH + 8f
                            } finally {
                                bmp.recycle()
                            }
                        }
                    }
                }
            }
            doc.finishPage(page)
            BufferedOutputStream(FileOutputStream(outFile), 65536).use { doc.writeTo(it) }
            return outFile
        } catch (t: Throwable) {
            outFile.delete()
            throw t
        } finally {
            doc.close()
        }
    }

    private fun parseXmlDom(xmlBytes: ByteArray): org.w3c.dom.Document {
        val factory = DocumentBuilderFactory.newInstance().apply {
            isNamespaceAware = true
            isExpandEntityReferences = false
            runCatching { setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
        }
        return factory.newDocumentBuilder().parse(ByteArrayInputStream(xmlBytes))
    }

    private fun localTagName(el: Element): String {
        return el.localName ?: el.tagName.substringAfter(':')
    }

    private fun childElements(el: Element): List<Element> {
        val out = mutableListOf<Element>()
        val children = el.childNodes
        for (i in 0 until children.length) {
            val n = children.item(i)
            if (n.nodeType == Node.ELEMENT_NODE) out.add(n as Element)
        }
        return out
    }

    private fun attrValDom(el: Element, localName: String): String? {
        val attrs = el.attributes
        for (i in 0 until attrs.length) {
            val attr = attrs.item(i)
            val name = attr.localName ?: attr.nodeName.substringAfter(':')
            if (name == localName) return attr.nodeValue
        }
        return null
    }
}
