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
        assertEquals(1, bb.getInt(452))
        assertEquals(1, bb.getInt(456)) // CrossFeedTransform
        assertEquals(1, bb.getInt(460)) // FeedTransform
        assertEquals(2400, bb.getInt(472)) // ImageBoxRight
        assertEquals(3413, bb.getInt(476)) // ImageBoxBottom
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

    @Test
    fun `diagnostic test page CMYK bar geometry roundtrips 4800px rows cleanly`() {
        val w = 4800
        val h = 400 // Spans > 256 identical rows to exercise repeat boundary cleanly
        val out = ByteArrayOutputStream()
        val writer = PwgRasterEncoder.PageStreamWriter(
            out = out,
            widthPx = w,
            heightPx = h,
            colorMode = ColorMode.COLOR,
            writeMagic = true,
            dpi = 600,
            paperSize = PaperSize.A4,
            mediaTypeId = "plain"
        )
        val whiteRow = IntArray(w) { 0xFFFFFFFF.toInt() }
        val barRow = IntArray(w) { x ->
            when {
                x in 50..69 || x in 4730..4749 -> 0xFF000000.toInt()
                x in 110..1244 -> 0xFF00FFFF.toInt()
                x in 1260..2394 -> 0xFFFF00FF.toInt()
                x in 2410..3544 -> 0xFFFFFF00.toInt()
                x in 3560..4694 -> 0xFF000000.toInt()
                else -> 0xFFFFFFFF.toInt()
            }
        }
        val gradRow = IntArray(w) { x ->
            (0xFF shl 24) or (((x * 7) and 0xFF) shl 16) or (((x * 13) and 0xFF) shl 8) or ((x * 29) and 0xFF)
        }

        val scratch = ByteArray(w * 3)
        repeat(60) { writer.writeArgbRow(whiteRow, scratch) }
        writer.writeArgbRow(gradRow, scratch)
        repeat(270) { writer.writeArgbRow(barRow, scratch) }
        repeat(h - 331) { writer.writeArgbRow(whiteRow, scratch) }
        writer.finish()

        val encoded = out.toByteArray()
        var pos = 4 + 1796
        var decodedRows = 0
        val rowBuf = ByteArray(w * 3)
        while (pos < encoded.size) {
            val rep = (encoded[pos++].toInt() and 0xFF) + 1
            var outIdx = 0
            while (outIdx < w * 3) {
                val cmd = encoded[pos++].toInt() and 0xFF
                if (cmd < 128) {
                    val cnt = cmd + 1
                    val r = encoded[pos++]
                    val g = encoded[pos++]
                    val b = encoded[pos++]
                    repeat(cnt) {
                        rowBuf[outIdx++] = r
                        rowBuf[outIdx++] = g
                        rowBuf[outIdx++] = b
                    }
                } else {
                    val cnt = 257 - cmd
                    System.arraycopy(encoded, pos, rowBuf, outIdx, cnt * 3)
                    pos += cnt * 3
                    outIdx += cnt * 3
                }
            }
            assertEquals(w * 3, outIdx)
            repeat(rep) {
                val y = decodedRows++
                val expected = when {
                    y == 60 -> gradRow
                    y in 61..330 -> barRow
                    else -> whiteRow
                }
                for (x in 0 until w) {
                    val px = expected[x]
                    assertEquals("R mismatch at ($x,$y)", (px ushr 16) and 0xFF, rowBuf[x * 3].toInt() and 0xFF)
                    assertEquals("G mismatch at ($x,$y)", (px ushr 8) and 0xFF, rowBuf[x * 3 + 1].toInt() and 0xFF)
                    assertEquals("B mismatch at ($x,$y)", px and 0xFF, rowBuf[x * 3 + 2].toInt() and 0xFF)
                }
            }
        }
        assertEquals(h, decodedRows)
    }

    @Test
    fun `doubled half-res encoder handles odd dimensions and slashes photo stream size`() {
        val targetW = 479
        val targetH = 313
        val halfW = (targetW + 1) / 2
        val halfH = (targetH + 1) / 2

        val fastOut = ByteArrayOutputStream()
        val fastWriter = PwgRasterEncoder.PageStreamWriter(
            out = fastOut,
            widthPx = targetW,
            heightPx = targetH,
            colorMode = ColorMode.COLOR,
            writeMagic = true,
            dpi = 600,
            paperSize = PaperSize.PHOTO_4X6,
            mediaTypeId = "plain"
        )
        val fullOut = ByteArrayOutputStream()
        val fullWriter = PwgRasterEncoder.PageStreamWriter(
            out = fullOut,
            widthPx = targetW,
            heightPx = targetH,
            colorMode = ColorMode.COLOR,
            writeMagic = true,
            dpi = 600,
            paperSize = PaperSize.PHOTO_4X6,
            mediaTypeId = "plain"
        )
        val halfRow = IntArray(halfW)
        val fullRow = IntArray(targetW)
        val scratchFast = ByteArray(targetW * 3)
        val scratchFull = ByteArray(targetW * 3)
        for (hy in 0 until halfH) {
            for (hx in 0 until halfW) {
                halfRow[hx] = (0xFF shl 24) or
                    (((hx * 5 + hy * 3) and 0xFF) shl 16) or
                    (((hx * 2 + hy * 7) and 0xFF) shl 8) or
                    ((180 + ((hx + hy) % 5)) and 0xFF)
            }
            fastWriter.writeDoubledHalfResArgbRow(halfRow, halfW, scratchFast, repeatLines = 2, quantizeStep = 8)
        }
        for (y in 0 until targetH) {
            val hy = y / 2
            for (x in 0 until targetW) {
                val hx = x / 2
                fullRow[x] = (0xFF shl 24) or
                    (((hx * 5 + hy * 3 + (x % 3)) and 0xFF) shl 16) or
                    (((hx * 2 + hy * 7 + (y % 3)) and 0xFF) shl 8) or
                    ((180 + ((hx + hy + x + y) % 5)) and 0xFF)
            }
            fullWriter.writeArgbRow(fullRow, scratchFull)
        }
        fastWriter.finish()
        fullWriter.finish()

        val encoded = fastOut.toByteArray()
        val fullBytes = fullOut.toByteArray()
        assertEquals(true, encoded.size < fullBytes.size / 2)

        var pos = 4 + 1796
        var decodedRows = 0
        while (pos < encoded.size) {
            val rep = (encoded[pos++].toInt() and 0xFF) + 1
            var outBytes = 0
            while (outBytes < targetW * 3) {
                val cmd = encoded[pos++].toInt() and 0xFF
                if (cmd < 128) {
                    val cnt = cmd + 1
                    pos += 3
                    outBytes += cnt * 3
                } else {
                    val cnt = 257 - cmd
                    pos += cnt * 3
                    outBytes += cnt * 3
                }
            }
            assertEquals(targetW * 3, outBytes)
            decodedRows += rep
        }
        assertEquals(targetH, decodedRows)
    }
}
