package com.canonbridge.g2770.service

import android.app.PendingIntent
import android.content.Intent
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
import com.canonbridge.g2770.MainActivity
import com.canonbridge.g2770.bridge.LanDiscovery
import com.canonbridge.g2770.bridge.PrintPowerLock
import com.canonbridge.g2770.bridge.ShrikeWifiClient
import com.canonbridge.g2770.model.ColorMode
import com.canonbridge.g2770.model.PageOrder
import com.canonbridge.g2770.model.PageSet
import com.canonbridge.g2770.model.PaperSize
import com.canonbridge.g2770.model.PrintOptions
import com.canonbridge.g2770.model.PrinterSnapshot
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
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

/**
 * Native Android System PrintService allowing Chrome, WhatsApp, Gallery, Files, and Drive
 * to print directly to the Canon PIXMA G2770 over USB-C OTG or wirelessly via Shrike-Fi.
 */
class CanonPrintService : PrintService() {
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private lateinit var usbManager: UsbPrinterManager
    private val cancelFlags = ConcurrentHashMap<String, AtomicBoolean>()
    private val prefs by lazy { getSharedPreferences("canon_bridge_prefs", MODE_PRIVATE) }

    @Volatile
    private var cachedShrike: LanDiscovery.ShrikeBridgeStatus? = null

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
            private var observerJob: Job? = null
            private var shrikePollJob: Job? = null
            private val pid: PrinterId by lazy { generatePrinterId("canon-g2770-bridge") }

            private fun buildPrinterInfo(
                snap: PrinterSnapshot,
                shrike: LanDiscovery.ShrikeBridgeStatus?
            ): PrinterInfo {
                val usbReady = snap.usbAttached && snap.permissionGranted && !snap.portError
                val shrikeReady = shrike?.printerConnected == true && !shrike.portError
                val status = when {
                    usbReady || shrikeReady -> PrinterInfo.STATUS_IDLE
                    else -> PrinterInfo.STATUS_UNAVAILABLE
                }
                val description = when {
                    usbReady -> if (snap.paperEmpty) "Load paper in rear tray (USB-C)" else "Ready via USB-C"
                    snap.usbAttached && !snap.permissionGranted -> "Tap to allow USB access in Canon G2770 Print"
                    shrikeReady -> if (shrike?.paperEmpty == true) "Load paper in rear tray (Shrike-Fi)" else "Ready via Shrike-Fi (${shrike?.host})"
                    shrike != null -> "Shrike-Fi ${shrike.host} online — plug G2770 into POWER port"
                    else -> "Connect Canon G2770 (USB-C or Shrike-Fi Wi-Fi)"
                }
                val caps = PrinterCapabilitiesInfo.Builder(pid)
                    .addMediaSize(PrintAttributes.MediaSize.ISO_A4, true)
                    .addMediaSize(PrintAttributes.MediaSize.NA_LETTER, false)
                    .addMediaSize(PrintAttributes.MediaSize.ISO_A5, false)
                    .addMediaSize(PrintAttributes.MediaSize.NA_INDEX_4X6, false)
                    .addMediaSize(PrintAttributes.MediaSize("NA_INDEX_5X7", "5\" × 7\"", 5000, 7000), false)
                    .addMediaSize(PrintAttributes.MediaSize.NA_LEGAL, false)
                    .addResolution(PrintAttributes.Resolution("600dpi", "Canon 600 DPI", 600, 600), true)
                    .setColorModes(
                        PrintAttributes.COLOR_MODE_COLOR or PrintAttributes.COLOR_MODE_MONOCHROME,
                        PrintAttributes.COLOR_MODE_COLOR
                    )
                    .setMinMargins(PrintAttributes.Margins.NO_MARGINS)
                    .build()

                val name = when {
                    snap.usbAttached -> snap.deviceName.ifBlank { "Canon PIXMA G2770 (USB-C)" }
                    shrike != null -> "${shrike.printerName} (Wi-Fi)"
                    else -> "Canon PIXMA G2770"
                }
                val builder = PrinterInfo.Builder(pid, name, status)
                    .setDescription(description)
                    .setCapabilities(caps)

                if (status != PrinterInfo.STATUS_IDLE) {
                    val launchIntent = Intent(this@CanonPrintService, MainActivity::class.java).apply {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                    }
                    val pi = PendingIntent.getActivity(
                        this@CanonPrintService,
                        1001,
                        launchIntent,
                        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                    )
                    builder.setInfoIntent(pi)
                }

                return builder.build()
            }

            override fun onStartPrinterDiscovery(priorityList: List<PrinterId>) {
                usbManager.refreshSync()
                addPrinters(listOf(buildPrinterInfo(usbManager.snapshot.value, cachedShrike)))
                observerJob?.cancel()
                observerJob = serviceScope.launch(Dispatchers.Main) {
                    usbManager.snapshot.collectLatest { snap ->
                        addPrinters(listOf(buildPrinterInfo(snap, cachedShrike)))
                    }
                }
                if (usbManager.snapshot.value.usbAttached && usbManager.snapshot.value.permissionGranted) {
                    serviceScope.launch {
                        val updated = usbManager.probePrinter()
                        serviceScope.launch(Dispatchers.Main) {
                            addPrinters(listOf(buildPrinterInfo(updated, cachedShrike)))
                        }
                    }
                }
                shrikePollJob?.cancel()
                shrikePollJob = serviceScope.launch {
                    val savedHost = prefs.getString("shrike_host", "").orEmpty()
                    val found = LanDiscovery.discoverShrikeBridge(applicationContext, preferredHost = savedHost)
                    cachedShrike = found
                    if (found != null && found.host != savedHost) {
                        prefs.edit().putString("shrike_host", found.host).apply()
                    }
                    serviceScope.launch(Dispatchers.Main) {
                        addPrinters(listOf(buildPrinterInfo(usbManager.snapshot.value, found)))
                    }
                }
            }

            override fun onStopPrinterDiscovery() {
                observerJob?.cancel()
                observerJob = null
                shrikePollJob?.cancel()
                shrikePollJob = null
            }

            override fun onValidatePrinters(printerIds: List<PrinterId>) {
                usbManager.refreshSync()
                addPrinters(listOf(buildPrinterInfo(usbManager.snapshot.value, cachedShrike)))
            }

            override fun onStartPrinterStateTracking(printerId: PrinterId) {
                serviceScope.launch {
                    val usbUpdated = if (usbManager.snapshot.value.usbAttached && usbManager.snapshot.value.permissionGranted) {
                        usbManager.probePrinter()
                    } else {
                        usbManager.snapshot.value
                    }
                    val savedHost = cachedShrike?.host ?: prefs.getString("shrike_host", "").orEmpty()
                    val shrikeUpdated = if (savedHost.isNotBlank()) LanDiscovery.probeShrike(savedHost) else null
                    cachedShrike = shrikeUpdated ?: cachedShrike
                    serviceScope.launch(Dispatchers.Main) {
                        addPrinters(listOf(buildPrinterInfo(usbUpdated, cachedShrike)))
                    }
                }
            }

            override fun onStopPrinterStateTracking(printerId: PrinterId) {}

            override fun onDestroy() {
                observerJob?.cancel()
                shrikePollJob?.cancel()
                observerJob = null
                shrikePollJob = null
            }
        }
    }

    override fun onRequestCancelPrintJob(printJob: PrintJob) {
        val key = printJob.id.toString()
        cancelFlags[key]?.set(true)
        serviceScope.launch {
            if (usbManager.snapshot.value.usbAttached) {
                usbManager.sendSoftReset()
            } else {
                val host = cachedShrike?.host ?: prefs.getString("shrike_host", "").orEmpty()
                if (host.isNotBlank()) ShrikeWifiClient.sendSoftReset(host)
            }
        }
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
        val opts = PrintOptions(
            paperSize = paper,
            colorMode = color,
            quality = QualityMode.HIGH_600,
            copies = info.copies.coerceIn(1, 20),
            pageSet = PageSet.ALL,
            pageOrder = PageOrder.NORMAL,
            fitToPage = true
        )

        serviceScope.launch {
            val tempPdf = File.createTempFile("android_spool_", ".pdf", cacheDir)
            val powerLock = PrintPowerLock.acquire(applicationContext, "PrintService")
            try {
                FileInputStream(docFd.fileDescriptor).use { input ->
                    FileOutputStream(tempPdf).use { output ->
                        input.copyTo(output)
                    }
                }
                docFd.close()

                val usbReady = usbManager.snapshot.value.usbAttached && usbManager.snapshot.value.permissionGranted
                val snap = if (usbReady && !usbManager.snapshot.value.probed) {
                    usbManager.probePrinter()
                } else {
                    usbManager.snapshot.value
                }

                val shrike = if (!usbReady) {
                    val preferred = cachedShrike?.host ?: prefs.getString("shrike_host", "").orEmpty()
                    val prep = LanDiscovery.resolveAndPrepareShrike(applicationContext, preferredHost = preferred)
                    val resolved = prep.getOrNull()
                    if (resolved == null) {
                        printJob.fail(prep.exceptionOrNull()?.message ?: "Connect USB-C cable or Shrike-Fi on Wi-Fi")
                        return@launch
                    }
                    cachedShrike = resolved
                    resolved
                } else {
                    val (paperOut, portErr) = usbManager.checkPrePrintStatus()
                    if (paperOut) {
                        printJob.fail("Printer out of paper — load paper in rear tray")
                        return@launch
                    }
                    if (portErr) {
                        usbManager.sendSoftReset()
                    }
                    null
                }

                val effectiveDpi = if (usbReady) DocumentPrintPipeline.resolveEncodeDpi(snap, opts) else 600
                val encoded = DocumentPrintPipeline.encodeDocumentToPwg(
                    context = applicationContext,
                    uri = Uri.fromFile(tempPdf),
                    isPdf = true,
                    options = opts,
                    cancelFlag = cancelFlag,
                    dpiOverride = effectiveDpi
                ) {}

                try {
                    val res = if (usbReady) {
                        usbManager.printPwgJobFile(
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
                    } else {
                        ShrikeWifiClient.printPwgJob(
                            status = shrike!!,
                            jobTitle = info.label.ifBlank { "Android Print" },
                            pwgFile = encoded.combinedPwgFile,
                            pageFiles = encoded.perPagePwgFiles,
                            options = opts,
                            cancelFlag = cancelFlag,
                            onLog = { usbManager.log(it) }
                        ) { sent, total, _ ->
                            if (total > 0) {
                                printJob.setProgress((sent.toFloat() / total.toFloat()).coerceIn(0f, 1f))
                            }
                        }
                    }
                    if (res.isSuccess) {
                        printJob.complete()
                    } else {
                        printJob.fail(res.exceptionOrNull()?.message ?: "Print failed")
                    }
                } finally {
                    encoded.cleanup()
                }
            } catch (t: Throwable) {
                printJob.fail(t.message ?: "Print error")
            } finally {
                powerLock.close()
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
