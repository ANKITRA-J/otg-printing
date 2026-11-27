package com.canonbridge.g2770.engine

import com.canonbridge.g2770.model.ColorMode
import com.canonbridge.g2770.model.PaperSize
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

class PwgRasterEncoderTest {
    @Test
    fun `builds 1796-byte PWG header matching CUPS offsets`() {
        val hdr = PwgRasterEncoder.buildPageHeader(
            widthPx = 2400,
            heightPx = 3413,
            dpi = 300,
            colorMode = ColorMode.COLOR,
            paperSize = PaperSize.A4,
            mediaTypeId = "plain",
            copies = 2
        )
        assertEquals(1796, hdr.size)

        val bb = ByteBuffer.wrap(hdr).order(ByteOrder.BIG_ENDIAN)
        assertEquals("PwgRaster", String(hdr, 0, 9))
        assertEquals("plain", String(hdr, 128, 5))
        assertEquals(300, bb.getInt(276))
        assertEquals(300, bb.getInt(280))
        assertEquals(2, bb.getInt(340))
        assertEquals(595, bb.getInt(352))
        assertEquals(842, bb.getInt(356))
        assertEquals(2400, bb.getInt(372))
        assertEquals(3413, bb.getInt(376))
        assertEquals(8, bb.getInt(384))
        assertEquals(24, bb.getInt(388))
        assertEquals(7200, bb.getInt(392))
        assertEquals(19, bb.getInt(400))
        assertEquals(3, bb.getInt(420))
        assertEquals("auto", String(hdr, 1668, 4))
        assertEquals("A4", String(hdr, 1732, 2))
    }

    @Test
    fun `packbits compresses repeating and literal pixels accurately`() {
        // 3 identical RGB pixels -> count-1 = 2 followed by single RGB pixel
        val repeatOut = ByteArrayOutputStream()
        val repeatRow = byteArrayOf(
            0x11, 0x22, 0x33,
            0x11, 0x22, 0x33,
            0x11, 0x22, 0x33
        )
        PwgRasterEncoder.encodePackBitsRow(repeatRow, 3, 3, repeatOut)
        assertArrayEquals(byteArrayOf(0x02, 0x11, 0x22, 0x33), repeatOut.toByteArray())

        // 2 distinct Gray pixels -> 257-2 = 255 (-1 signed) followed by 2 raw bytes
        val litOut = ByteArrayOutputStream()
        val litRow = byteArrayOf(0x10, 0x20)
        PwgRasterEncoder.encodePackBitsRow(litRow, 2, 1, litOut)
        assertArrayEquals(byteArrayOf(255.toByte(), 0x10, 0x20), litOut.toByteArray())
    }

    @Test
    fun `bw conversion writes 8-bit grayscale PWG stream`() {
        val out = ByteArrayOutputStream()
        val writer = PwgRasterEncoder.PageStreamWriter(
            out = out,
            widthPx = 4,
            heightPx = 2,
            colorMode = ColorMode.BW,
            writeMagic = true,
            dpi = 300,
            paperSize = PaperSize.A4,
            mediaTypeId = "plain"
        )
        val row = intArrayOf(0xFFFFFFFF.toInt(), 0xFF000000.toInt(), 0xFFFF0000.toInt(), 0xFF00FF00.toInt())
        val scratch = ByteArray(4)
        writer.writeArgbRow(row, scratch)
        writer.writeArgbRow(row, scratch)
        writer.finish()

        val bytes = out.toByteArray()
        assertEquals("RaS2", String(bytes, 0, 4))
        // Repeated-line count for 2 identical rows must be 1 (= 2 rows) at offset 4 + 1796
        assertEquals(1, bytes[4 + 1796].toInt() and 0xFF)
    }
}
