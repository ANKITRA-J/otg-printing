package com.canonbridge.g2770.service

import android.net.Uri
import android.os.ParcelFileDescriptor
import android.print.PrintAttributes
import android.print.PrintJobInfo
import android.print.PrinterCapabilitiesInfo
import android.print.PrinterId
import android.print.PrinterInfo
import android.printservice.PrintJob
import android.printservice.PrintService
import android.printservice.PrinterDiscoverySession
import com.canonbridge.g2770.model.ColorMode
import com.canonbridge.g2770.model.PageOrder
import com.canonbridge.g2770.model.PageSet
import com.canonbridge.g2770.model.PaperSize
import com.canonbridge.g2770.model.PrintOptions
import com.canonbridge.g2770.model.QualityMode
import com.canonbridge.g2770.render.DocumentPrintPipeline
import com.canonbridge.g2770.usb.UsbPrinterManager
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * Native Android System PrintService allowing Chrome, WhatsApp, Gallery, Files, and Drive
 * to print directly to the Canon PIXMA G2770 over USB-C OTG without leaving the source app.
 */
class CanonPrintService : PrintService() {
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private lateinit var usbManager: UsbPrinterManager
    private val cancelFlags = ConcurrentHashMap<String, AtomicBoolean>()

    override fun onCreate() {
        super.onCreate()
        usbManager = UsbPrinterManager(this)
        usbManager.startMonitoring()
    }

    override fun onDestroy() {
        usbManager.stopMonitoring()
        serviceScope.cancel()
        super.onDestroy()
    }

    override fun onCreatePrinterDiscoverySession(): PrinterDiscoverySession {
        return object : PrinterDiscoverySession() {
            override fun onStartPrinterDiscovery(priorityList: List<PrinterId>) {
                usbManager.refreshSync()
                val snap = usbManager.snapshot.value
                val pid = generatePrinterId("canon-g2770-usb")
                val status = when {
                    snap.usbAttached && snap.permissionGranted -> PrinterInfo.STATUS_IDLE
                    snap.usbAttached -> PrinterInfo.STATUS_UNAVAILABLE
                    else -> PrinterInfo.STATUS_UNAVAILABLE
                }
                val caps = PrinterCapabilitiesInfo.Builder(pid)
                    .addMediaSize(PrintAttributes.MediaSize.ISO_A4, true)
                    .addMediaSize(PrintAttributes.MediaSize.NA_LETTER, false)
                    .addMediaSize(PrintAttributes.MediaSize.ISO_A5, false)
                    .addMediaSize(PrintAttributes.MediaSize.NA_INDEX_4X6, false)
                    .addMediaSize(PrintAttributes.MediaSize("NA_INDEX_5X7", "5\" × 7\"", 5000, 7000), false)
                    .addMediaSize(PrintAttributes.MediaSize.NA_LEGAL, false)
                    .addResolution(PrintAttributes.Resolution("300dpi", "Standard 300 DPI", 300, 300), true)
                    .addResolution(PrintAttributes.Resolution("600dpi", "High 600 DPI", 600, 600), false)
                    .setColorModes(
                        PrintAttributes.COLOR_MODE_COLOR or PrintAttributes.COLOR_MODE_MONOCHROME,
                        PrintAttributes.COLOR_MODE_COLOR
                    )
                    .setMinMargins(PrintAttributes.Margins.NO_MARGINS)
                    .build()

                val info = PrinterInfo.Builder(
                    pid,
                    snap.deviceName.ifBlank { "Canon PIXMA G2770 (USB-C)" },
                    status
                )
                    .setDescription(snap.activeDetail)
                    .setCapabilities(caps)
                    .build()

                addPrinters(listOf(info))
            }

            override fun onStopPrinterDiscovery() {}
            override fun onValidatePrinters(printerIds: List<PrinterId>) {}
            override fun onStartPrinterStateTracking(printerId: PrinterId) {
                serviceScope.launch { usbManager.probePrinter() }
            }
            override fun onStopPrinterStateTracking(printerId: PrinterId) {}
            override fun onDestroy() {}
        }
    }

    override fun onRequestCancelPrintJob(printJob: PrintJob) {
        val key = printJob.id.toString()
        cancelFlags[key]?.set(true)
        serviceScope.launch { usbManager.sendSoftReset() }
        printJob.cancel()
    }

    override fun onPrintJobQueued(printJob: PrintJob) {
        if (!printJob.start()) return
        val info: PrintJobInfo = printJob.info
        val docFd: ParcelFileDescriptor = printJob.document.data ?: run {
            printJob.fail("Empty print document")
            return
        }

        val cancelFlag = AtomicBoolean(false)
        val jobKey = printJob.id.toString()
        cancelFlags[jobKey] = cancelFlag

        val attrs = info.attributes
        val paper = mapMediaSize(attrs.mediaSize)
        val color = if (attrs.colorMode == PrintAttributes.COLOR_MODE_MONOCHROME) ColorMode.BW else ColorMode.COLOR
        val quality = if ((attrs.resolution?.horizontalDpi ?: 300) >= 600) QualityMode.HIGH_600 else QualityMode.FAST_300
        val opts = PrintOptions(
            paperSize = paper,
            colorMode = color,
            quality = quality,
            copies = info.copies.coerceIn(1, 20),
            pageSet = PageSet.ALL,
            pageOrder = PageOrder.NORMAL,
            fitToPage = true
        )

        serviceScope.launch {
            val tempPdf = File.createTempFile("android_spool_", ".pdf", cacheDir)
            try {
                FileInputStream(docFd.fileDescriptor).use { input ->
                    FileOutputStream(tempPdf).use { output ->
                        input.copyTo(output)
                    }
                }
                docFd.close()

                val snap = if (usbManager.snapshot.value.usbAttached && usbManager.snapshot.value.permissionGranted && !usbManager.snapshot.value.probed) {
                    usbManager.probePrinter()
                } else {
                    usbManager.snapshot.value
                }
                val effectiveDpi = DocumentPrintPipeline.resolveEncodeDpi(snap, opts)
                val encoded = DocumentPrintPipeline.encodeDocumentToPwg(
                    context = applicationContext,
                    uri = Uri.fromFile(tempPdf),
                    isPdf = true,
                    options = opts,
                    cancelFlag = cancelFlag,
                    dpiOverride = effectiveDpi
                ) {}

                try {
                    val res = usbManager.printPwgJobFile(
                        jobTitle = info.label.ifBlank { "Android Print" },
                        pwgFile = encoded.combinedPwgFile,
                        pageFiles = encoded.perPagePwgFiles,
                        options = opts,
                        cancelFlag = cancelFlag
                    ) { sent, total, _ ->
                        if (total > 0) {
                            printJob.setProgress((sent.toFloat() / total.toFloat()).coerceIn(0f, 1f))
                        }
                    }
                    if (res.isSuccess) {
                        printJob.complete()
                    } else {
                        printJob.fail(res.exceptionOrNull()?.message ?: "USB print failed")
                    }
                } finally {
                    encoded.cleanup()
                }
            } catch (t: Throwable) {
                printJob.fail(t.message ?: "Print error")
            } finally {
                cancelFlags.remove(jobKey)
                runCatching { tempPdf.delete() }
            }
        }
    }

    private fun mapMediaSize(size: PrintAttributes.MediaSize?): PaperSize {
        val id = size?.id.orEmpty()
        return when {
            id.contains("4X6", ignoreCase = true) -> PaperSize.PHOTO_4X6
            id.contains("5X7", ignoreCase = true) -> PaperSize.PHOTO_5X7
            id.contains("LETTER", ignoreCase = true) -> PaperSize.LETTER
            id.contains("A5", ignoreCase = true) -> PaperSize.A5
            id.contains("LEGAL", ignoreCase = true) -> PaperSize.LEGAL
            else -> PaperSize.A4
        }
    }
}
