package com.canonbridge.g2770.render

import java.io.ByteArrayOutputStream
import java.nio.charset.StandardCharsets
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class OfficeDocumentConverterTest {
    private fun makeSampleDocx(documentXml: String): ByteArray {
        val baos = ByteArrayOutputStream()
        ZipOutputStream(baos).use { zos ->
            zos.putNextEntry(ZipEntry("[Content_Types].xml"))
            zos.write("<Types/>".toByteArray(StandardCharsets.UTF_8))
            zos.closeEntry()

            zos.putNextEntry(ZipEntry("word/document.xml"))
            zos.write(documentXml.toByteArray(StandardCharsets.UTF_8))
            zos.closeEntry()
        }
        return baos.toByteArray()
    }

    @Test
    fun `parses docx headings paragraphs and tables`() {
        val xml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main">
              <w:body>
                <w:p><w:pPr><w:pStyle w:val="Heading1"/></w:pPr><w:r><w:t>Project Summary</w:t></w:r></w:p>
                <w:p><w:r><w:t>Printed via Canon G2770.</w:t></w:r></w:p>
                <w:tbl>
                  <w:tr><w:tc><w:p><w:r><w:t>Item</w:t></w:r></w:p></w:tc><w:tc><w:p><w:r><w:t>Qty</w:t></w:r></w:p></w:tc></w:tr>
                  <w:tr><w:tc><w:p><w:r><w:t>Ink</w:t></w:r></w:p></w:tc><w:tc><w:p><w:r><w:t>1</w:t></w:r></w:p></w:tc></w:tr>
                </w:tbl>
              </w:body>
            </w:document>
        """.trimIndent()
        val blocks = OfficeDocumentConverter.parseDocumentBytes(makeSampleDocx(xml), "docx")
        assertEquals(3, blocks.size)
        val h1 = blocks[0] as OfficeDocumentConverter.DocBlock.Paragraph
        assertEquals("Project Summary", h1.text)
        assertEquals(1, h1.headingLevel)
        val tbl = blocks[2] as OfficeDocumentConverter.DocBlock.Table
        assertEquals(listOf("Item", "Qty"), tbl.rows[0])
        assertEquals(listOf("Ink", "1"), tbl.rows[1])
    }

    @Test
    fun `parses rtf and markdown plain text`() {
        val rtf = "{\\rtf1\\ansi{\\fonttbl\\f0 Arial;}Hello \\b World\\par Line 2}"
        val rtfBlocks = OfficeDocumentConverter.parseDocumentBytes(rtf.toByteArray(StandardCharsets.US_ASCII), "rtf")
        val rtfText = rtfBlocks.filterIsInstance<OfficeDocumentConverter.DocBlock.Paragraph>().joinToString("|") { it.text }
        assertTrue(rtfText.contains("Hello World"))
        assertTrue(rtfText.contains("Line 2"))

        val md = "# Notes\n- First item\nRegular line"
        val mdBlocks = OfficeDocumentConverter.parseDocumentBytes(md.toByteArray(StandardCharsets.UTF_8), "md")
        val p0 = mdBlocks[0] as OfficeDocumentConverter.DocBlock.Paragraph
        val p1 = mdBlocks[1] as OfficeDocumentConverter.DocBlock.Paragraph
        assertEquals(1, p0.headingLevel)
        assertEquals("Notes", p0.text)
        assertTrue(p1.bullet)
    }
}
