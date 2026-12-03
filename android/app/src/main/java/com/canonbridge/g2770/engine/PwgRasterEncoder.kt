package com.canonbridge.g2770.engine

import com.canonbridge.g2770.model.ColorMode
import com.canonbridge.g2770.model.PaperSize
import java.io.ByteArrayOutputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.StandardCharsets

/**
 * Pure-Kotlin CUPS PWG-Raster v2 encoder matching <cups/raster.h> and Canon tocnpwg output.
 * Generates 1796-byte big-endian page headers and PackBits compressed scanlines with row repeat.
 */
object PwgRasterEncoder {
    val MAGIC_BYTES = "RaS2".toByteArray(StandardCharsets.US_ASCII)
    const val HEADER_BYTES = 1796

    private const val OFF_MEDIA_CLASS = 0
    private const val OFF_MEDIA_TYPE = 128
    private const val OFF_CUT_MEDIA = 268
    private const val OFF_DUPLEX = 272
    private const val OFF_HW_RES = 276
    private const val OFF_BBOX = 284
    private const val OFF_INSERT_SHEET = 300
    private const val OFF_JOG = 304
    private const val OFF_LEADING_EDGE = 308
    private const val OFF_MANUAL_FEED = 320
    private const val OFF_MEDIA_POSITION = 324
    private const val OFF_MEDIA_WEIGHT = 328
    private const val OFF_NUM_COPIES = 340
    private const val OFF_ORIENTATION = 344
    private const val OFF_PAGE_SIZE = 352
    private const val OFF_TUMBLE = 368
    private const val OFF_CUPS_WIDTH = 372
    private const val OFF_CUPS_HEIGHT = 376
    private const val OFF_BITS_PER_COLOR = 384
    private const val OFF_BITS_PER_PIXEL = 388
    private const val OFF_BYTES_PER_LINE = 392
    private const val OFF_COLOR_ORDER = 396
    private const val OFF_COLOR_SPACE = 400
    private const val OFF_NUM_COLORS = 420
    private const val OFF_CUPS_INT = 452
    private const val OFF_RENDER_INTENT = 1668
    private const val OFF_PAGE_SIZE_NAME = 1732

    private const val CUPS_ORDER_CHUNKED = 0
    private const val CUPS_CSPACE_SW = 18
    private const val CUPS_CSPACE_SRGB = 19

    fun buildPageHeader(
        widthPx: Int,
        heightPx: Int,
        dpi: Int,
        colorMode: ColorMode,
        paperSize: PaperSize,
        mediaTypeId: String,
        copies: Int = 1,
        totalPageCountHeader: Int = 1
    ): ByteArray {
        val header = ByteArray(HEADER_BYTES)
        val bb = ByteBuffer.wrap(header).order(ByteOrder.BIG_ENDIAN)

        putCString(header, OFF_MEDIA_CLASS, 64, "PwgRaster")
        putCString(header, OFF_MEDIA_TYPE, 64, mediaTypeId)
        putCString(header, OFF_RENDER_INTENT, 64, "auto")
        putCString(header, OFF_PAGE_SIZE_NAME, 64, paperSize.ppdName)

        val numColors = if (colorMode == ColorMode.BW) 1 else 3
        val bitsPerPixel = numColors * 8
        val bytesPerLine = widthPx * numColors
        val colorSpace = if (colorMode == ColorMode.BW) CUPS_CSPACE_SW else CUPS_CSPACE_SRGB

        bb.putInt(OFF_CUT_MEDIA, 0)
        bb.putInt(OFF_DUPLEX, 0)
        bb.putInt(OFF_HW_RES, dpi)
        bb.putInt(OFF_HW_RES + 4, dpi)
        bb.putInt(OFF_BBOX, 0)
        bb.putInt(OFF_BBOX + 4, 0)
        bb.putInt(OFF_BBOX + 8, paperSize.widthPt)
        bb.putInt(OFF_BBOX + 12, paperSize.heightPt)
        bb.putInt(OFF_INSERT_SHEET, 0)
        bb.putInt(OFF_JOG, 0)
        bb.putInt(OFF_LEADING_EDGE, 0)
        bb.putInt(OFF_MANUAL_FEED, 0)
        bb.putInt(OFF_MEDIA_POSITION, 0)
        bb.putInt(OFF_MEDIA_WEIGHT, 0)
        bb.putInt(OFF_NUM_COPIES, copies.coerceAtLeast(1))
        bb.putInt(OFF_ORIENTATION, 0)
        bb.putInt(OFF_PAGE_SIZE, paperSize.widthPt)
        bb.putInt(OFF_PAGE_SIZE + 4, paperSize.heightPt)
        bb.putInt(OFF_TUMBLE, 0)

        bb.putInt(OFF_CUPS_WIDTH, widthPx)
        bb.putInt(OFF_CUPS_HEIGHT, heightPx)
        bb.putInt(OFF_BITS_PER_COLOR, 8)
        bb.putInt(OFF_BITS_PER_PIXEL, bitsPerPixel)
        bb.putInt(OFF_BYTES_PER_LINE, bytesPerLine)
        bb.putInt(OFF_COLOR_ORDER, CUPS_ORDER_CHUNKED)
        bb.putInt(OFF_COLOR_SPACE, colorSpace)
        bb.putInt(OFF_NUM_COLORS, numColors)

        // PWG Raster v2 transform & image box integers (PWG-5102.4)
        bb.putInt(OFF_CUPS_INT, totalPageCountHeader)
        bb.putInt(OFF_CUPS_INT + 4, 1) // CrossFeedTransform
        bb.putInt(OFF_CUPS_INT + 8, 1) // FeedTransform
        bb.putInt(OFF_CUPS_INT + 12, 0) // ImageBoxLeft
        bb.putInt(OFF_CUPS_INT + 16, 0) // ImageBoxTop
        bb.putInt(OFF_CUPS_INT + 20, widthPx) // ImageBoxRight
        bb.putInt(OFF_CUPS_INT + 24, heightPx) // ImageBoxBottom
        bb.putInt(OFF_CUPS_INT + 28, 0x00FFFFFF) // PwgRaster white background hint

        return header
    }

    private fun putCString(dst: ByteArray, offset: Int, maxLen: Int, value: String) {
        val raw = value.toByteArray(StandardCharsets.US_ASCII)
        val count = raw.size.coerceAtMost(maxLen - 1)
        System.arraycopy(raw, 0, dst, offset, count)
    }

    /**
     * Streams a single band-compressed PWG-Raster page using constant memory.
     * Supports repeated-line coalescing (up to 256 identical lines per RLE group) and
     * PackBits pixel runs matching CUPS / Canon tocnpwg.
     */
    class PageStreamWriter(
        private val out: OutputStream,
        private val widthPx: Int,
        private val heightPx: Int,
        private val colorMode: ColorMode,
        writeMagic: Boolean,
        dpi: Int,
        paperSize: PaperSize,
        mediaTypeId: String,
        copies: Int = 1
    ) {
        private val bpp = if (colorMode == ColorMode.BW) 1 else 3
        private val lineBytes = widthPx * bpp
        private var prevRow: ByteArray? = null
        private var repeatCount = 0
        private var rowsWritten = 0
        private val compressedBuf = ByteArrayOutputStream(lineBytes * 2)

        init {
            if (writeMagic) {
                out.write(MAGIC_BYTES)
            }
            out.write(
                buildPageHeader(
                    widthPx = widthPx,
                    heightPx = heightPx,
                    dpi = dpi,
                    colorMode = colorMode,
                    paperSize = paperSize,
                    mediaTypeId = mediaTypeId,
                    copies = copies
                )
            )
        }

        fun writeArgbRow(argbRow: IntArray, dstRowBuf: ByteArray) {
            require(rowsWritten < heightPx) { "Too many rows written ($rowsWritten >= $heightPx)" }
            encodeArgbRowIntoBuffer(argbRow, widthPx, dstRowBuf, colorMode, quantizeStep = 1)
            writeEncodedRow(dstRowBuf, copies = 1)
            rowsWritten++
        }

        /**
         * Expands a half-resolution scanline ([halfWidthPx] pixels) 2x horizontally and up to
         * [repeatLines]x vertically into the full 600 DPI PWG stream, handling odd page widths/heights cleanly.
         */
        fun writeDoubledHalfResArgbRow(
            halfArgbRow: IntArray,
            halfWidthPx: Int,
            dstFullRowBuf: ByteArray,
            repeatLines: Int = 2,
            quantizeStep: Int = 8
        ) {
            if (rowsWritten >= heightPx) return
            val actualRepeats = minOf(repeatLines.coerceIn(1, 256), heightPx - rowsWritten)
            if (colorMode == ColorMode.BW) {
                for (hx in 0 until halfWidthPx) {
                    val x0 = hx * 2
                    if (x0 >= widthPx) break
                    val px = halfArgbRow[hx]
                    val lum = argbToLuminance(px)
                    val q = quantizeByte(lum, quantizeStep).toByte()
                    dstFullRowBuf[x0] = q
                    if (x0 + 1 < widthPx) {
                        dstFullRowBuf[x0 + 1] = q
                    }
                }
            } else {
                for (hx in 0 until halfWidthPx) {
                    val x0 = hx * 2
                    if (x0 >= widthPx) break
                    val px = halfArgbRow[hx]
                    val (r, g, b) = argbToOpaqueRgb(px)
                    val qr = quantizeByte(r, quantizeStep).toByte()
                    val qg = quantizeByte(g, quantizeStep).toByte()
                    val qb = quantizeByte(b, quantizeStep).toByte()
                    val idx0 = x0 * 3
                    dstFullRowBuf[idx0] = qr
                    dstFullRowBuf[idx0 + 1] = qg
                    dstFullRowBuf[idx0 + 2] = qb
                    if (x0 + 1 < widthPx) {
                        dstFullRowBuf[idx0 + 3] = qr
                        dstFullRowBuf[idx0 + 4] = qg
                        dstFullRowBuf[idx0 + 5] = qb
                    }
                }
            }
            writeEncodedRow(dstFullRowBuf, copies = actualRepeats)
            rowsWritten += actualRepeats
        }

        fun writeEncodedRow(row: ByteArray, copies: Int = 1) {
            val count = copies.coerceIn(1, 256)
            val prev = prevRow
            if (prev == null) {
                prevRow = row.copyOf()
                repeatCount = count
                return
            }
            if (repeatCount + count <= 256 && row.contentEquals(prev)) {
                repeatCount += count
                return
            }
            flushRow(prev, repeatCount)
            System.arraycopy(row, 0, prev, 0, lineBytes)
            repeatCount = count
        }

        private fun quantizeByte(v: Int, step: Int): Int {
            if (step <= 1) return v
            if (step == 8) return if (v >= 252) 255 else ((v + 4) and 0xF8)
            val half = step / 2
            val snapped = ((v + half) / step) * step
            return snapped.coerceIn(0, 255)
        }

        private fun argbToOpaqueRgb(px: Int): Triple<Int, Int, Int> {
            val a = (px ushr 24) and 0xFF
            var r = (px ushr 16) and 0xFF
            var g = (px ushr 8) and 0xFF
            var b = px and 0xFF
            if (a < 255) {
                val inv = 255 - a
                r = (r * a + 255 * inv) / 255
                g = (g * a + 255 * inv) / 255
                b = (b * a + 255 * inv) / 255
            }
            return Triple(r, g, b)
        }

        private fun argbToLuminance(px: Int): Int {
            val (r, g, b) = argbToOpaqueRgb(px)
            return ((299 * r + 587 * g + 114 * b) / 1000).coerceIn(0, 255)
        }

        private fun encodeArgbRowIntoBuffer(
            argbRow: IntArray,
            width: Int,
            dstRowBuf: ByteArray,
            mode: ColorMode,
            quantizeStep: Int
        ) {
            if (mode == ColorMode.BW) {
                for (x in 0 until width) {
                    dstRowBuf[x] = quantizeByte(argbToLuminance(argbRow[x]), quantizeStep).toByte()
                }
            } else {
                var idx = 0
                for (x in 0 until width) {
                    val (r, g, b) = argbToOpaqueRgb(argbRow[x])
                    dstRowBuf[idx++] = quantizeByte(r, quantizeStep).toByte()
                    dstRowBuf[idx++] = quantizeByte(g, quantizeStep).toByte()
                    dstRowBuf[idx++] = quantizeByte(b, quantizeStep).toByte()
                }
            }
        }

        fun finish() {
            val prev = prevRow
            if (prev != null && repeatCount > 0) {
                flushRow(prev, repeatCount)
                prevRow = null
                repeatCount = 0
            }
        }

        private fun flushRow(row: ByteArray, repeats: Int) {
            compressedBuf.reset()
            compressedBuf.write((repeats - 1) and 0xFF)
            encodePackBitsRow(row, widthPx, bpp, compressedBuf)
            compressedBuf.writeTo(out)
        }
    }

    /**
     * Compresses one scanline of [widthPx] pixels of width [bpp] (1 or 3 bytes) using PWG PackBits.
     */
    fun encodePackBitsRow(row: ByteArray, widthPx: Int, bpp: Int, out: ByteArrayOutputStream) {
        val totalBytes = widthPx * bpp
        val lastPixelByte = totalBytes - bpp
        var pos = 0

        while (pos < totalBytes) {
            val start = pos
            pos += bpp
            if (pos >= totalBytes) {
                // Single trailing pixel
                out.write(0)
                out.write(row, start, bpp)
            } else if (pixelsEqual(row, start, pos, bpp)) {
                var count = 2
                while (count < 128 && pos < lastPixelByte && pixelsEqual(row, pos, pos + bpp, bpp)) {
                    count++
                    pos += bpp
                }
                out.write(count - 1)
                out.write(row, start, bpp)
                pos += bpp
            } else {
                var count = 1
                while (count < 128 && pos < lastPixelByte && !pixelsEqual(row, pos, pos + bpp, bpp)) {
                    count++
                    pos += bpp
                }
                if (pos >= lastPixelByte && count < 128) {
                    count++
                    pos += bpp
                }
                out.write((257 - count) and 0xFF)
                out.write(row, start, count * bpp)
            }
        }
    }

    private fun pixelsEqual(buf: ByteArray, a: Int, b: Int, bpp: Int): Boolean {
        for (i in 0 until bpp) {
            if (buf[a + i] != buf[b + i]) return false
        }
        return true
    }
}
