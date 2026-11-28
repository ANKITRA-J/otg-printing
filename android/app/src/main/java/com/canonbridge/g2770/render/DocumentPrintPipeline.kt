package com.canonbridge.g2770.render

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import androidx.exifinterface.media.ExifInterface
import com.canonbridge.g2770.engine.PageSelector
import com.canonbridge.g2770.engine.PwgRasterEncoder
import com.canonbridge.g2770.model.PrintOptions
import com.canonbridge.g2770.model.PrinterSnapshot
import com.canonbridge.g2770.model.QualityMode
import com.canonbridge.g2770.model.TransportPreference
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Low-memory banded renderer for PDF documents and camera images.
 * Renders horizontal strips so even 600 DPI A4 pages keep Bitmap RAM under ~15 MB.
 */
object DocumentPrintPipeline {
    private const val BAND_HEIGHT = 256

    data class DocumentMetadata(
        val displayName: String,
        val isPdf: Boolean,
        val pageCount: Int,
        val fileSizeBytes: Long
    )

    data class EncodedJobFiles(
        val combinedPwgFile: File,
        val perPagePwgFiles: List<File>,
        val renderedPageCount: Int
    ) {
        fun cleanup() {
            runCatching { combinedPwgFile.delete() }
            perPagePwgFiles.forEach { runCatching { it.delete() } }
        }
    }

    suspend fun inspectDocument(context: Context, uri: Uri, displayName: String): DocumentMetadata =
        withContext(Dispatchers.IO) {
            val resolver = context.contentResolver
            val mime = resolver.getType(uri).orEmpty()
            val isPdf = mime == "application/pdf" || displayName.endsWith(".pdf", ignoreCase = true)
            val sizeBytes = resolver.openAssetFileDescriptor(uri, "r")?.use { it.length } ?: -1L

            if (isPdf) {
                val pfd = resolver.openFileDescriptor(uri, "r")
                    ?: throw IllegalStateException("Cannot open PDF file")
                pfd.use { fd ->
                    PdfRenderer(fd).use { renderer ->
                        DocumentMetadata(displayName, true, renderer.pageCount, sizeBytes)
                    }
                }
            } else {
                val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                resolver.openInputStream(uri)?.use { input ->
                    BitmapFactory.decodeStream(input, null, opts)
                } ?: throw IllegalStateException("Cannot read selected file")
                if (opts.outWidth <= 0 || opts.outHeight <= 0) {
                    throw IllegalArgumentException("Unsupported file type. Choose a PDF or image (JPG, PNG, WEBP).")
                }
                DocumentMetadata(displayName, false, 1, sizeBytes)
            }
        }

    suspend fun renderPreviewBitmap(
        context: Context,
        uri: Uri,
        isPdf: Boolean,
        zeroBasedPage: Int,
        maxEdgePx: Int = 960
    ): Bitmap? = withContext(Dispatchers.IO) {
        val resolver = context.contentResolver
        if (isPdf) {
            val pfd = resolver.openFileDescriptor(uri, "r") ?: return@withContext null
            pfd.use { fd ->
                PdfRenderer(fd).use { renderer ->
                    if (renderer.pageCount <= 0) return@withContext null
                    val idx = zeroBasedPage.coerceIn(0, renderer.pageCount - 1)
                    renderer.openPage(idx).use { page ->
                        val scale = maxEdgePx.toFloat() / maxOf(page.width, page.height).coerceAtLeast(1)
                        val w = Math.round(page.width * scale).coerceAtLeast(1)
                        val h = Math.round(page.height * scale).coerceAtLeast(1)
                        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                        bmp.eraseColor(Color.WHITE)
                        page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                        bmp
                    }
                }
            }
        } else {
            loadNormalizedImage(context, uri, maxEdgePx)
        }
    }

    /**
     * Resolves safe raster DPI: Canon G2770 IVEC requires 600 DPI (hardware resolution_base),
     * while 300 DPI is used only when verified IPP-over-USB advertises 300 DPI support.
     */
    fun resolveEncodeDpi(snapshot: PrinterSnapshot, options: PrintOptions): Int {
        if (options.quality == QualityMode.HIGH_600) return 600
        return when (options.transport) {
            TransportPreference.CANON_IVEC -> 600
            TransportPreference.IPP_USB -> {
                if (snapshot.supportedResolutions.isEmpty() || 300 in snapshot.supportedResolutions) 300 else 600
            }
            TransportPreference.SHRIKE_WIFI -> 600
            TransportPreference.CLOUD_BRIDGE -> options.quality.dpi
            TransportPreference.AUTO -> {
                if (snapshot.ippVerified && 300 in snapshot.supportedResolutions) 300 else 600
            }
        }
    }

    /**
     * Generates a fallback Canon-style nozzle check matching Canon firmware layout (used when
     * printing over IPP-only or Remote Server instead of USB Canon IVEC maintenance).
     */
    suspend fun encodeDiagnosticTestPage(
        context: Context,
        options: PrintOptions,
        dpiOverride: Int? = null
    ): EncodedJobFiles = withContext(Dispatchers.IO) {
        val dpi = dpiOverride ?: options.quality.dpi
        val (widthPx, heightPx) = options.paperSize.pixelSizeForDpi(dpi)
        val combinedFile = File.createTempFile("canon_test_all_", ".pwg", context.cacheDir)
        val singleFile = File.createTempFile("canon_test_p0_", ".pwg", context.cacheDir)

        // Safe top offset (~16mm at 600 DPI) avoids edge clipping while fitting neatly at top of sheet:
        // Left guide column ([bar] BK / C / C / M / M / Y / Y [bar]) + right BK grid & 6 separated CMY bars
        val scale = dpi / 600f
        val topY = (380f * scale).coerceAtLeast(48f)
        val leftX = (140f * scale).coerceAtLeast(24f)

        val markerW = (28f * scale).coerceAtLeast(8f)
        val labelBoxW = (190f * scale).coerceAtLeast(52f)
        val markerRightX = leftX + labelBoxW
        val patternStartX = markerRightX + (48f * scale).coerceAtLeast(14f)
        val patternW = (widthPx * 0.44f).coerceAtLeast(220f)
        val patternEndX = (patternStartX + patternW).coerceAtMost(widthPx - 60f * scale)

        val gridCols = 42
        val gridRows = 10
        val cellW = (patternEndX - patternStartX) / gridCols
        val cellH = (22f * scale).coerceAtLeast(6f)
        val gridH = gridRows * cellH
        val stroke = (2.2f * scale).coerceAtLeast(1.5f)

        val rowGap = (18f * scale).coerceAtLeast(6f)
        val bandH = (56f * scale).coerceAtLeast(16f)
        val bottomPad = (80f * scale).coerceAtLeast(20f)

        data class ToneStrip(val label: String, val color: Int, val markerColor: Int)
        val strips = listOf(
            ToneStrip("C", Color.rgb(0, 255, 255), Color.rgb(65, 110, 155)),
            ToneStrip("C", Color.rgb(155, 255, 255), Color.rgb(115, 145, 175)),
            ToneStrip("M", Color.rgb(255, 0, 255), Color.rgb(125, 70, 130)),
            ToneStrip("M", Color.rgb(255, 155, 255), Color.rgb(170, 125, 175)),
            ToneStrip("Y", Color.rgb(255, 255, 0), Color.rgb(150, 130, 55)),
            ToneStrip("Y", Color.rgb(255, 255, 140), Color.rgb(190, 175, 110))
        )

        val bandsStartY = topY + gridH + rowGap
        val totalContentH = bandsStartY + strips.size * bandH + (strips.size - 1) * rowGap + bottomPad
        val bmpHeight = minOf(heightPx, kotlin.math.ceil(totalContentH).toInt().coerceAtLeast(120))

        val bmp = Bitmap.createBitmap(widthPx, bmpHeight, Bitmap.Config.ARGB_8888)
        try {
            val canvas = Canvas(bmp)
            canvas.drawColor(Color.WHITE)

            val linePaint = Paint().apply {
                color = Color.BLACK
                style = Paint.Style.FILL
                isAntiAlias = false
            }
            val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.BLACK
                textAlign = Paint.Align.CENTER
                textSize = (34f * scale).coerceAtLeast(10f)
            }
            val markerPaint = Paint().apply {
                style = Paint.Style.FILL
                isAntiAlias = false
            }

            // 1. BK label markers + staggered Black alignment mesh grid
            val bkMarkerTop = topY + (gridH - bandH * 1.15f).coerceAtLeast(0f) * 0.5f
            val bkMarkerBottom = bkMarkerTop + bandH * 1.15f
            markerPaint.color = Color.BLACK
            canvas.drawRect(leftX, bkMarkerTop, leftX + markerW, bkMarkerBottom, markerPaint)
            canvas.drawRect(markerRightX - markerW, bkMarkerTop, markerRightX, bkMarkerBottom, markerPaint)
            canvas.drawText(
                "BK",
                (leftX + markerRightX) * 0.5f,
                (bkMarkerTop + bkMarkerBottom) * 0.5f - (textPaint.descent() + textPaint.ascent()) * 0.5f,
                textPaint
            )

            for (r in 0..gridRows) {
                val y = topY + r * cellH
                canvas.drawRect(patternStartX, y, patternEndX, y + stroke, linePaint)
            }
            for (r in 0 until gridRows) {
                val rowTop = topY + r * cellH
                val rowBottom = rowTop + cellH + stroke
                val halfShift = if (r % 2 == 1) cellW * 0.5f else 0f
                canvas.drawRect(patternStartX, rowTop, patternStartX + stroke, rowBottom, linePaint)
                canvas.drawRect(patternEndX - stroke, rowTop, patternEndX, rowBottom, linePaint)
                for (c in 1 until gridCols) {
                    val x = patternStartX + c * cellW - halfShift
                    if (x > patternStartX + stroke && x < patternEndX - stroke) {
                        canvas.drawRect(x, rowTop, x + stroke, rowBottom, linePaint)
                    }
                }
                if (halfShift > 0f) {
                    val lastX = patternStartX + gridCols * cellW - halfShift
                    if (lastX < patternEndX - stroke) {
                        canvas.drawRect(lastX, rowTop, lastX + stroke, rowBottom, linePaint)
                    }
                }
            }

            // 2. Separated C / C / M / M / Y / Y rows (dark then light per channel)
            val fillPaint = Paint().apply {
                style = Paint.Style.FILL
                isAntiAlias = false
            }
            strips.forEachIndexed { idx, strip ->
                val yTop = bandsStartY + idx * (bandH + rowGap)
                val yBot = yTop + bandH
                markerPaint.color = strip.markerColor
                canvas.drawRect(leftX, yTop, leftX + markerW, yBot, markerPaint)
                canvas.drawRect(markerRightX - markerW, yTop, markerRightX, yBot, markerPaint)
                canvas.drawText(
                    strip.label,
                    (leftX + markerRightX) * 0.5f,
                    (yTop + yBot) * 0.5f - (textPaint.descent() + textPaint.ascent()) * 0.5f,
                    textPaint
                )

                fillPaint.color = strip.color
                canvas.drawRect(patternStartX, yTop, patternEndX, yBot, fillPaint)
            }

            writeBitmapAsSinglePwg(bmp, widthPx, heightPx, singleFile, combinedFile, options, dpi)
        } finally {
            bmp.recycle()
        }
        EncodedJobFiles(combinedFile, listOf(singleFile), 1)
    }

    suspend fun encodeDocumentToPwg(
        context: Context,
        uri: Uri,
        isPdf: Boolean,
        options: PrintOptions,
        cancelFlag: AtomicBoolean,
        dpiOverride: Int? = null,
        onStatus: (String) -> Unit
    ): EncodedJobFiles = withContext(Dispatchers.IO) {
        val dpi = dpiOverride ?: options.quality.dpi
        val (targetW, targetH) = options.paperSize.pixelSizeForDpi(dpi)
        val combinedFile = File.createTempFile("canon_job_", ".pwg", context.cacheDir)
        val pageFiles = mutableListOf<File>()

        try {
            if (isPdf) {
                val pfd: ParcelFileDescriptor = context.contentResolver.openFileDescriptor(uri, "r")
                    ?: throw IllegalStateException("Cannot open PDF file")
                pfd.use { fd ->
                    PdfRenderer(fd).use { renderer ->
                        val pages = PageSelector.selectZeroBasedPages(
                            totalPages = renderer.pageCount,
                            rangeSpec = options.pageRanges,
                            pageSet = options.pageSet,
                            pageOrder = options.pageOrder
                        )
                        if (pages.isEmpty()) {
                            throw IllegalArgumentException("No pages matched your Odd/Even/Range selection")
                        }
                        BufferedOutputStream(FileOutputStream(combinedFile), 65536).use { combinedOut ->
                            combinedOut.write(PwgRasterEncoder.MAGIC_BYTES)
                            pages.forEachIndexed { orderIdx, pageIdx ->
                                if (cancelFlag.get()) throw IllegalStateException("Canceled")
                                onStatus("Preparing page ${orderIdx + 1}/${pages.size}...")
                                val pFile = File.createTempFile("canon_p${orderIdx}_", ".pwg", context.cacheDir)
                                pageFiles.add(pFile)
                                renderer.openPage(pageIdx).use { page ->
                                    renderPdfPageBanded(
                                        page = page,
                                        targetW = targetW,
                                        targetH = targetH,
                                        dpi = dpi,
                                        options = options,
                                        pageFile = pFile,
                                        combinedOut = combinedOut,
                                        cancelFlag = cancelFlag
                                    )
                                }
                            }
                        }
                    }
                }
            } else {
                onStatus("Preparing image...")
                val pFile = File.createTempFile("canon_img_", ".pwg", context.cacheDir)
                pageFiles.add(pFile)
                val maxEdge = maxOf(targetW, targetH)
                val bmp = loadNormalizedImage(context, uri, maxEdge)
                    ?: throw IllegalStateException("Could not decode image")
                try {
                    BufferedOutputStream(FileOutputStream(combinedFile), 65536).use { combinedOut ->
                        combinedOut.write(PwgRasterEncoder.MAGIC_BYTES)
                        BufferedOutputStream(FileOutputStream(pFile), 65536).use { pageOut ->
                            writeScaledBitmapBanded(
                                srcBmp = bmp,
                                targetW = targetW,
                                targetH = targetH,
                                dpi = dpi,
                                options = options,
                                pageOut = pageOut,
                                combinedOut = combinedOut,
                                cancelFlag = cancelFlag
                            )
                        }
                    }
                } finally {
                    bmp.recycle()
                }
            }
            EncodedJobFiles(combinedFile, pageFiles, pageFiles.size)
        } catch (t: Throwable) {
            runCatching { combinedFile.delete() }
            pageFiles.forEach { runCatching { it.delete() } }
            throw t
        }
    }

    private fun renderPdfPageBanded(
        page: PdfRenderer.Page,
        targetW: Int,
        targetH: Int,
        dpi: Int,
        options: PrintOptions,
        pageFile: File,
        combinedOut: BufferedOutputStream,
        cancelFlag: AtomicBoolean
    ) {
        val pageW = page.width.toFloat().coerceAtLeast(1f)
        val pageH = page.height.toFloat().coerceAtLeast(1f)
        val scale = if (options.fitToPage) {
            minOf(targetW / pageW, targetH / pageH)
        } else {
            maxOf(targetW / pageW, targetH / pageH)
        }
        val drawW = pageW * scale
        val drawH = pageH * scale
        val dx = (targetW - drawW) / 2f
        val dy = (targetH - drawH) / 2f

        val stripBmp = Bitmap.createBitmap(targetW, BAND_HEIGHT, Bitmap.Config.ARGB_8888)
        val argbRow = IntArray(targetW)
        val encRow = ByteArray(targetW * if (options.colorMode.id == "bw") 1 else 3)

        BufferedOutputStream(FileOutputStream(pageFile), 65536).use { pageOut ->
            val singleWriter = PwgRasterEncoder.PageStreamWriter(
                out = pageOut,
                widthPx = targetW,
                heightPx = targetH,
                colorMode = options.colorMode,
                writeMagic = true,
                dpi = dpi,
                paperSize = options.paperSize,
                mediaTypeId = options.mediaType.id,
                copies = options.copies
            )
            val combinedWriter = PwgRasterEncoder.PageStreamWriter(
                out = combinedOut,
                widthPx = targetW,
                heightPx = targetH,
                colorMode = options.colorMode,
                writeMagic = false,
                dpi = dpi,
                paperSize = options.paperSize,
                mediaTypeId = options.mediaType.id,
                copies = options.copies
            )

            try {
                var y = 0
                val matrix = Matrix()
                while (y < targetH) {
                    if (cancelFlag.get()) throw IllegalStateException("Canceled")
                    val bandH = minOf(BAND_HEIGHT, targetH - y)
                    stripBmp.eraseColor(Color.WHITE)
                    matrix.reset()
                    matrix.postScale(scale, scale)
                    matrix.postTranslate(dx, dy - y)
                    page.render(stripBmp, null, matrix, PdfRenderer.Page.RENDER_MODE_FOR_PRINT)

                    for (row in 0 until bandH) {
                        stripBmp.getPixels(argbRow, 0, targetW, 0, row, targetW, 1)
                        singleWriter.writeArgbRow(argbRow, encRow)
                        combinedWriter.writeArgbRow(argbRow, encRow)
                    }
                    y += bandH
                }
                singleWriter.finish()
                combinedWriter.finish()
            } finally {
                stripBmp.recycle()
            }
        }
    }

    private fun writeScaledBitmapBanded(
        srcBmp: Bitmap,
        targetW: Int,
        targetH: Int,
        dpi: Int,
        options: PrintOptions,
        pageOut: BufferedOutputStream,
        combinedOut: BufferedOutputStream,
        cancelFlag: AtomicBoolean
    ) {
        val sw = srcBmp.width.toFloat().coerceAtLeast(1f)
        val sh = srcBmp.height.toFloat().coerceAtLeast(1f)
        // Auto-match orientation for photos when beneficial
        val shouldRotateForPaper = ((sw > sh) != (targetW > targetH))
        val effectiveW = if (shouldRotateForPaper) sh else sw
        val effectiveH = if (shouldRotateForPaper) sw else sh

        val scale = if (options.fitToPage) {
            minOf(targetW / effectiveW, targetH / effectiveH)
        } else {
            maxOf(targetW / effectiveW, targetH / effectiveH)
        }

        val stripBmp = Bitmap.createBitmap(targetW, BAND_HEIGHT, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(stripBmp)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        val matrix = Matrix()
        val argbRow = IntArray(targetW)
        val encRow = ByteArray(targetW * if (options.colorMode.id == "bw") 1 else 3)

        val singleWriter = PwgRasterEncoder.PageStreamWriter(
            out = pageOut,
            widthPx = targetW,
            heightPx = targetH,
            colorMode = options.colorMode,
            writeMagic = true,
            dpi = dpi,
            paperSize = options.paperSize,
            mediaTypeId = options.mediaType.id,
            copies = options.copies
        )
        val combinedWriter = PwgRasterEncoder.PageStreamWriter(
            out = combinedOut,
            widthPx = targetW,
            heightPx = targetH,
            colorMode = options.colorMode,
            writeMagic = false,
            dpi = dpi,
            paperSize = options.paperSize,
            mediaTypeId = options.mediaType.id,
            copies = options.copies
        )

        try {
            var y = 0
            while (y < targetH) {
                if (cancelFlag.get()) throw IllegalStateException("Canceled")
                val bandH = minOf(BAND_HEIGHT, targetH - y)
                canvas.drawColor(Color.WHITE)

                matrix.reset()
                matrix.postTranslate(-sw / 2f, -sh / 2f)
                if (shouldRotateForPaper) {
                    matrix.postRotate(90f)
                }
                matrix.postScale(scale, scale)
                matrix.postTranslate(targetW / 2f, (targetH / 2f) - y)
                canvas.drawBitmap(srcBmp, matrix, paint)

                for (row in 0 until bandH) {
                    stripBmp.getPixels(argbRow, 0, targetW, 0, row, targetW, 1)
                    singleWriter.writeArgbRow(argbRow, encRow)
                    combinedWriter.writeArgbRow(argbRow, encRow)
                }
                y += bandH
            }
            singleWriter.finish()
            combinedWriter.finish()
        } finally {
            stripBmp.recycle()
        }
    }

    private fun writeBitmapAsSinglePwg(
        srcBmp: Bitmap,
        widthPx: Int,
        heightPx: Int,
        singleFile: File,
        combinedFile: File,
        options: PrintOptions,
        dpi: Int
    ) {
        val argbRow = IntArray(widthPx)
        val encRow = ByteArray(widthPx * if (options.colorMode.id == "bw") 1 else 3)
        val whiteRow = IntArray(widthPx) { Color.WHITE }

        BufferedOutputStream(FileOutputStream(combinedFile), 65536).use { combinedOut ->
            combinedOut.write(PwgRasterEncoder.MAGIC_BYTES)
            BufferedOutputStream(FileOutputStream(singleFile), 65536).use { pageOut ->
                val sw = PwgRasterEncoder.PageStreamWriter(
                    pageOut, widthPx, heightPx, options.colorMode, true, dpi, options.paperSize, options.mediaType.id, 1
                )
                val cw = PwgRasterEncoder.PageStreamWriter(
                    combinedOut, widthPx, heightPx, options.colorMode, false, dpi, options.paperSize, options.mediaType.id, 1
                )
                for (y in 0 until heightPx) {
                    if (y < srcBmp.height) {
                        srcBmp.getPixels(argbRow, 0, widthPx, 0, y, widthPx, 1)
                        sw.writeArgbRow(argbRow, encRow)
                        cw.writeArgbRow(argbRow, encRow)
                    } else {
                        sw.writeArgbRow(whiteRow, encRow)
                        cw.writeArgbRow(whiteRow, encRow)
                    }
                }
                sw.finish()
                cw.finish()
            }
        }
    }

    private fun loadNormalizedImage(context: Context, uri: Uri, maxEdgePx: Int): Bitmap? {
        val resolver = context.contentResolver
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        val maxDim = maxOf(bounds.outWidth, bounds.outHeight)
        var sample = 1
        while (maxDim / sample > maxEdgePx * 2) {
            sample *= 2
        }

        val decodeOpts = BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val decoded = resolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, decodeOpts)
        } ?: return null

        val orientation = resolver.openInputStream(uri)?.use { stream ->
            ExifInterface(stream).getAttributeInt(
                ExifInterface.TAG_ORIENTATION,
                ExifInterface.ORIENTATION_NORMAL
            )
        } ?: ExifInterface.ORIENTATION_NORMAL

        val matrix = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> matrix.postRotate(90f)
            ExifInterface.ORIENTATION_ROTATE_180 -> matrix.postRotate(180f)
            ExifInterface.ORIENTATION_ROTATE_270 -> matrix.postRotate(270f)
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.preScale(-1f, 1f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.preScale(1f, -1f)
            else -> return decoded
        }

        val rotated = Bitmap.createBitmap(decoded, 0, 0, decoded.width, decoded.height, matrix, true)
        if (rotated != decoded) decoded.recycle()
        return rotated
    }
}
