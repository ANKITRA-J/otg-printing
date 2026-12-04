package com.canonbridge.g2770.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.Uri
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import com.canonbridge.g2770.MainActivity
import com.canonbridge.g2770.R
import com.canonbridge.g2770.bridge.BridgeLogStore
import com.canonbridge.g2770.bridge.CloudPrintClient
import com.canonbridge.g2770.bridge.LanDiscovery
import com.canonbridge.g2770.bridge.PrintPowerLock
import com.canonbridge.g2770.bridge.ShrikeWifiClient
import com.canonbridge.g2770.engine.PageSelector
import com.canonbridge.g2770.model.ColorMode
import com.canonbridge.g2770.model.MediaType
import com.canonbridge.g2770.model.PageOrder
import com.canonbridge.g2770.model.PageSet
import com.canonbridge.g2770.model.PaperSize
import com.canonbridge.g2770.model.PrintJobHistoryItem
import com.canonbridge.g2770.model.PrintOptions
import com.canonbridge.g2770.model.PrintStateStore
import com.canonbridge.g2770.model.TransportPreference
import com.canonbridge.g2770.render.DocumentPrintPipeline
import com.canonbridge.g2770.ui.PrintProgressUi
import com.canonbridge.g2770.usb.UsbPrinterManager
import java.io.File
import java.io.FileOutputStream
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

data class DirectPrintOutcome(
    val eventId: String,
    val statusMessage: String,
    val historyItem: PrintJobHistoryItem,
    val shrikeStatus: LanDiscovery.ShrikeBridgeStatus? = null,
    val resumePageRange: String? = null,
    val needsPrinterReset: Boolean = false,
    val showDuplexEvenDialog: Boolean = false,
    val duplexOddPageWarning: Boolean = false,
    val resetPageSetToAll: Boolean = false
)

/**
 * Foreground print execution service so Shrike-Fi Wi-Fi, USB-C, and Cloud print streams
 * survive app backgrounding, screen lock, or closing the Activity from Recents.
 * Also tracks page-level checkpoints so interrupted multi-page jobs offer 1-tap Resume.
 */
class DirectPrintService : Service() {
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private lateinit var usbManager: UsbPrinterManager
    private var activeJob: Job? = null
    private var activeCancelFlag: AtomicBoolean? = null
    private var activeShrikeHost: String = ""
    private var lastNotifMs = 0L

    companion object {
        private const val CHANNEL_ID = "canon_direct_print"
        private const val NOTIF_ID = 2771
        private const val RESULT_NOTIF_ID = 2772

        private const val ACTION_PRINT = "com.canonbridge.g2770.action.START_PRINT"
        private const val ACTION_NOZZLE = "com.canonbridge.g2770.action.NOZZLE_CHECK"
        private const val ACTION_CANCEL = "com.canonbridge.g2770.action.CANCEL_PRINT"

        private const val EXTRA_TITLE = "title"
        private const val EXTRA_IS_PDF = "is_pdf"
        private const val EXTRA_PAGE_COUNT = "page_count"
        private const val EXTRA_SIZE_BYTES = "size_bytes"
        private const val EXTRA_PAPER = "paper"
        private const val EXTRA_MEDIA = "media"
        private const val EXTRA_COLOR = "color"
        private const val EXTRA_COPIES = "copies"
        private const val EXTRA_PAGESET = "pageset"
        private const val EXTRA_RANGES = "ranges"
        private const val EXTRA_ORDER = "order"
        private const val EXTRA_FIT = "fit"
        private const val EXTRA_TRANSPORT = "transport"
        private const val EXTRA_FAST_PHOTO = "fast_photo"
        private const val EXTRA_SHRIKE_HOST = "shrike_host"
        private const val EXTRA_HTTP_URL = "http_url"
        private const val EXTRA_HTTP_USER = "http_user"
        private const val EXTRA_HTTP_PASS = "http_pass"

        private val _progress = MutableStateFlow(PrintProgressUi())
        val progress: StateFlow<PrintProgressUi> = _progress.asStateFlow()

        private val _outcome = MutableStateFlow<DirectPrintOutcome?>(null)
        val outcome: StateFlow<DirectPrintOutcome?> = _outcome.asStateFlow()

        fun startPrint(
            context: Context,
            uri: Uri,
            displayName: String,
            isPdf: Boolean,
            pageCount: Int,
            fileSizeBytes: Long,
            options: PrintOptions,
            shrikeHost: String,
            httpBaseUrl: String,
            httpUsername: String,
            httpPassword: String
        ) {
            val intent = Intent(context, DirectPrintService::class.java).apply {
                action = ACTION_PRINT
                data = uri
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                putExtra(EXTRA_TITLE, displayName)
                putExtra(EXTRA_IS_PDF, isPdf)
                putExtra(EXTRA_PAGE_COUNT, pageCount)
                putExtra(EXTRA_SIZE_BYTES, fileSizeBytes)
                putExtra(EXTRA_PAPER, options.paperSize.id)
                putExtra(EXTRA_MEDIA, options.mediaType.id)
                putExtra(EXTRA_COLOR, options.colorMode.name)
                putExtra(EXTRA_COPIES, options.copies)
                putExtra(EXTRA_PAGESET, options.pageSet.name)
                putExtra(EXTRA_RANGES, options.pageRanges)
                putExtra(EXTRA_ORDER, options.pageOrder.name)
                putExtra(EXTRA_FIT, options.fitToPage)
                putExtra(EXTRA_TRANSPORT, options.transport.name)
                putExtra(EXTRA_FAST_PHOTO, options.fastPhotoMode)
                putExtra(EXTRA_SHRIKE_HOST, shrikeHost)
                putExtra(EXTRA_HTTP_URL, httpBaseUrl)
                putExtra(EXTRA_HTTP_USER, httpUsername)
                putExtra(EXTRA_HTTP_PASS, httpPassword)
            }
            context.startForegroundService(intent)
        }

        fun startNozzleCheck(context: Context, options: PrintOptions, shrikeHost: String) {
            val intent = Intent(context, DirectPrintService::class.java).apply {
                action = ACTION_NOZZLE
                putExtra(EXTRA_PAPER, options.paperSize.id)
                putExtra(EXTRA_MEDIA, options.mediaType.id)
                putExtra(EXTRA_FIT, options.fitToPage)
                putExtra(EXTRA_TRANSPORT, options.transport.name)
                putExtra(EXTRA_SHRIKE_HOST, shrikeHost)
            }
            context.startForegroundService(intent)
        }

        fun cancel(context: Context) {
            val intent = Intent(context, DirectPrintService::class.java).apply {
                action = ACTION_CANCEL
            }
            runCatching { context.startService(intent) }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        usbManager = UsbPrinterManager(this)
        usbManager.startMonitoring()
        createNotificationChannel()
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        // Keep foreground print execution alive when the user swipes the app from Recents.
        super.onTaskRemoved(rootIntent)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_CANCEL -> {
                activeCancelFlag?.set(true)
                val host = activeShrikeHost
                serviceScope.launch {
                    if (usbManager.snapshot.value.usbAttached) {
                        usbManager.sendSoftReset()
                    } else if (host.isNotBlank()) {
                        ShrikeWifiClient.sendSoftReset(host)
                    }
                }
                return START_NOT_STICKY
            }
            ACTION_NOZZLE -> {
                if (_progress.value.active) return START_NOT_STICKY
                promoteForeground("Checking printer for Nozzle Check...")
                val opts = parseOptions(intent).copy(colorMode = ColorMode.COLOR, copies = 1)
                val host = intent.getStringExtra(EXTRA_SHRIKE_HOST).orEmpty().trim()
                activeShrikeHost = host
                activeJob = serviceScope.launch { runNozzleJob(opts, host) }
                return START_NOT_STICKY
            }
            ACTION_PRINT -> {
                if (_progress.value.active) return START_NOT_STICKY
                val uri = intent.data
                if (uri == null) {
                    stopSelf()
                    return START_NOT_STICKY
                }
                val title = intent.getStringExtra(EXTRA_TITLE).orEmpty().ifBlank { "Document" }
                promoteForeground("Preparing $title...")
                val isPdf = intent.getBooleanExtra(EXTRA_IS_PDF, true)
                val pageCount = intent.getIntExtra(EXTRA_PAGE_COUNT, 1)
                val sizeBytes = intent.getLongExtra(EXTRA_SIZE_BYTES, -1L)
                val opts = parseOptions(intent)
                val host = intent.getStringExtra(EXTRA_SHRIKE_HOST).orEmpty().trim()
                val httpUrl = intent.getStringExtra(EXTRA_HTTP_URL).orEmpty()
                val httpUser = intent.getStringExtra(EXTRA_HTTP_USER).orEmpty()
                val httpPass = intent.getStringExtra(EXTRA_HTTP_PASS).orEmpty()
                activeShrikeHost = host
                activeJob = serviceScope.launch {
                    runDocumentJob(uri, title, isPdf, pageCount, sizeBytes, opts, host, httpUrl, httpUser, httpPass)
                }
                return START_NOT_STICKY
            }
            else -> {
                stopSelf()
                return START_NOT_STICKY
            }
        }
    }

    private fun parseOptions(intent: Intent): PrintOptions {
        return PrintOptions(
            paperSize = intent.getStringExtra(EXTRA_PAPER)?.let { PaperSize.fromId(it) } ?: PaperSize.A4,
            mediaType = intent.getStringExtra(EXTRA_MEDIA)?.let { MediaType.fromId(it) } ?: MediaType.PLAIN,
            colorMode = runCatching { ColorMode.valueOf(intent.getStringExtra(EXTRA_COLOR).orEmpty()) }
                .getOrDefault(ColorMode.COLOR),
            copies = intent.getIntExtra(EXTRA_COPIES, 1).coerceIn(1, 20),
            pageSet = runCatching { PageSet.valueOf(intent.getStringExtra(EXTRA_PAGESET).orEmpty()) }
                .getOrDefault(PageSet.ALL),
            pageRanges = intent.getStringExtra(EXTRA_RANGES).orEmpty(),
            pageOrder = runCatching { PageOrder.valueOf(intent.getStringExtra(EXTRA_ORDER).orEmpty()) }
                .getOrDefault(PageOrder.NORMAL),
            fitToPage = intent.getBooleanExtra(EXTRA_FIT, true),
            transport = runCatching { TransportPreference.valueOf(intent.getStringExtra(EXTRA_TRANSPORT).orEmpty()) }
                .getOrDefault(TransportPreference.AUTO),
            fastPhotoMode = intent.getBooleanExtra(EXTRA_FAST_PHOTO, false)
        )
    }

    private fun promoteForeground(initialText: String) {
        val notif = buildProgressNotification(initialText, 0.05f, indeterminate = true)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIF_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            startForeground(NOTIF_ID, notif)
        }
        _progress.value = PrintProgressUi(true, 0.05f, initialText)
    }

    private fun updateProgress(frac: Float, label: String) {
        _progress.value = PrintProgressUi(true, frac, label)
        val now = System.currentTimeMillis()
        if (now - lastNotifMs >= 450L) {
            lastNotifMs = now
            val mgr = getSystemService(NotificationManager::class.java)
            mgr.notify(NOTIF_ID, buildProgressNotification(label, frac, indeterminate = frac <= 0.1f))
        }
    }

    private suspend fun runNozzleJob(testOptions: PrintOptions, preferredHost: String) {
        val cancelFlag = AtomicBoolean(false)
        activeCancelFlag = cancelFlag
        val powerLock = PrintPowerLock.acquire(this, "NozzleCheck")
        var encoded: DocumentPrintPipeline.EncodedJobFiles? = null
        var discoveredShrike: LanDiscovery.ShrikeBridgeStatus? = null
        try {
            updateProgress(0.1f, "Checking printer...")
            usbManager.refreshSync()
            val snap = if (usbManager.snapshot.value.usbAttached && usbManager.snapshot.value.permissionGranted && !usbManager.snapshot.value.probed) {
                usbManager.probePrinter()
            } else {
                usbManager.snapshot.value
            }
            val usbReady = snap.usbAttached && snap.permissionGranted
            val useShrikeWifi = when (testOptions.transport) {
                TransportPreference.SHRIKE_WIFI -> true
                TransportPreference.AUTO -> !usbReady
                else -> false
            }

            if (useShrikeWifi) {
                val prep = LanDiscovery.resolveAndPrepareShrike(this, preferredHost = preferredHost)
                val shrike = prep.getOrNull()
                if (shrike == null) {
                    emitOutcome(
                        "Nozzle Check",
                        testOptions.copy(transport = TransportPreference.SHRIKE_WIFI),
                        0L,
                        Result.failure(prep.exceptionOrNull() ?: IllegalStateException("Shrike-Fi unavailable"))
                    )
                    return
                }
                discoveredShrike = shrike
                activeShrikeHost = shrike.host
                if (shrike.ifaceProto != 4) {
                    updateProgress(0.5f, "Printing nozzle check via Shrike-Fi...")
                    val hwRes = ShrikeWifiClient.runHardwareNozzleCheck(shrike) { BridgeLogStore.log(it) }
                    if (hwRes.isSuccess) {
                        emitOutcome("Nozzle Check", testOptions.copy(transport = TransportPreference.SHRIKE_WIFI), 0L, hwRes, shrikeStatus = shrike)
                        return
                    }
                    BridgeLogStore.log("Shrike hardware nozzle fallback: ${hwRes.exceptionOrNull()?.message}")
                }
                updateProgress(0.35f, "Preparing test page...")
                encoded = DocumentPrintPipeline.encodeDiagnosticTestPage(this, testOptions, 600)
                val res = ShrikeWifiClient.printPwgJob(
                    status = shrike,
                    jobTitle = "G2770 Nozzle Check",
                    pwgFile = encoded.combinedPwgFile,
                    pageFiles = encoded.perPagePwgFiles,
                    options = testOptions,
                    cancelFlag = cancelFlag,
                    onLog = { BridgeLogStore.log(it) }
                ) { sent, total, lbl ->
                    val frac = if (total > 0) 0.35f + 0.65f * (sent.toFloat() / total) else 0.5f
                    updateProgress(frac, lbl)
                }
                emitOutcome("Nozzle Check", testOptions.copy(transport = TransportPreference.SHRIKE_WIFI), encoded.combinedPwgFile.length(), res, shrikeStatus = shrike)
                return
            }

            if (testOptions.transport != TransportPreference.IPP_USB &&
                testOptions.transport != TransportPreference.CLOUD_BRIDGE &&
                usbReady &&
                snap.supportsCanonIvec
            ) {
                updateProgress(0.5f, "Printing nozzle check...")
                val hwRes = usbManager.runHardwareNozzleCheck()
                if (hwRes.isSuccess) {
                    emitOutcome("Nozzle Check", testOptions, 0L, hwRes)
                    return
                }
                BridgeLogStore.log("Hardware nozzle check fallback: ${hwRes.exceptionOrNull()?.message}")
            }

            val effectiveDpi = DocumentPrintPipeline.resolveEncodeDpi(snap, testOptions)
            updateProgress(0.3f, "Preparing test page...")
            encoded = DocumentPrintPipeline.encodeDiagnosticTestPage(this, testOptions, effectiveDpi)
            val res = usbManager.printPwgJobFile(
                jobTitle = "G2770 Nozzle Check",
                pwgFile = encoded.combinedPwgFile,
                pageFiles = encoded.perPagePwgFiles,
                options = testOptions,
                cancelFlag = cancelFlag
            ) { sent, total, lbl ->
                val frac = if (total > 0) 0.3f + 0.7f * (sent.toFloat() / total) else 0.5f
                updateProgress(frac, lbl)
            }
            emitOutcome("Nozzle Check", testOptions, encoded.combinedPwgFile.length(), res, shrikeStatus = discoveredShrike)
        } catch (t: Throwable) {
            emitOutcome("Nozzle Check", testOptions, 0L, Result.failure(t), shrikeStatus = discoveredShrike)
        } finally {
            powerLock.close()
            encoded?.cleanup()
            finishForeground()
        }
    }

    private suspend fun runDocumentJob(
        inputUri: Uri,
        title: String,
        isPdf: Boolean,
        pageCount: Int,
        sizeBytes: Long,
        options: PrintOptions,
        preferredHost: String,
        httpBaseUrl: String,
        httpUsername: String,
        httpPassword: String
    ) {
        val cancelFlag = AtomicBoolean(false)
        activeCancelFlag = cancelFlag
        val powerLock = PrintPowerLock.acquire(this, "DirectPrintSvc")
        var localCopy: File? = null
        var encoded: DocumentPrintPipeline.EncodedJobFiles? = null
        var discoveredShrike: LanDiscovery.ShrikeBridgeStatus? = null
        val completedOrderIndices = LinkedHashSet<Int>()

        try {
            // Snapshot URI into service-private storage immediately so closing MainActivity never revokes read access.
            val safeUri = runCatching {
                val tmp = File.createTempFile("svc_doc_", if (isPdf) ".pdf" else ".img", cacheDir)
                contentResolver.openInputStream(inputUri)?.use { inp ->
                    FileOutputStream(tmp).use { out -> inp.copyTo(out) }
                }
                if (tmp.length() > 0L) {
                    localCopy = tmp
                    Uri.fromFile(tmp)
                } else {
                    runCatching { tmp.delete() }
                    inputUri
                }
            }.getOrDefault(inputUri)

            if (options.transport == TransportPreference.CLOUD_BRIDGE) {
                updateProgress(0.35f, "Uploading to remote printer...")
                val res = CloudPrintClient.submitToServer(
                    context = this,
                    baseUrl = httpBaseUrl,
                    username = httpUsername,
                    password = httpPassword,
                    fileUri = safeUri,
                    fileName = title,
                    options = options
                )
                emitOutcome(title, options, sizeBytes.coerceAtLeast(0L), res)
                return
            }

            usbManager.refreshSync()
            val snap = if (usbManager.snapshot.value.usbAttached && usbManager.snapshot.value.permissionGranted && !usbManager.snapshot.value.probed) {
                usbManager.probePrinter()
            } else {
                usbManager.snapshot.value
            }
            val usbReady = snap.usbAttached && snap.permissionGranted
            val useShrikeWifi = when (options.transport) {
                TransportPreference.SHRIKE_WIFI -> true
                TransportPreference.AUTO -> !usbReady
                else -> false
            }

            val targetShrike = if (useShrikeWifi) {
                val prep = LanDiscovery.resolveAndPrepareShrike(this, preferredHost = preferredHost)
                val prepared = prep.getOrNull()
                if (prepared == null) {
                    emitOutcome(
                        title,
                        options.copy(transport = TransportPreference.SHRIKE_WIFI),
                        0L,
                        Result.failure(prep.exceptionOrNull() ?: IllegalStateException("Shrike-Fi unavailable"))
                    )
                    return
                }
                discoveredShrike = prepared
                activeShrikeHost = prepared.host
                prepared
            } else {
                if (!usbReady) {
                    emitOutcome(title, options, 0L, Result.failure(IllegalStateException("Printer not connected via USB-C or Shrike-Fi")))
                    return
                }
                val (paperOut, portErr) = usbManager.checkPrePrintStatus()
                if (paperOut) {
                    emitOutcome(title, options, 0L, Result.failure(IllegalStateException("Printer out of paper — load paper in rear tray")))
                    return
                }
                if (portErr) {
                    BridgeLogStore.log("USB port error flagged before job; trying soft reset...")
                    usbManager.sendSoftReset()
                }
                null
            }

            val effectiveDpi = if (targetShrike != null) 600 else DocumentPrintPipeline.resolveEncodeDpi(snap, options)
            encoded = DocumentPrintPipeline.encodeDocumentToPwg(
                context = this,
                uri = safeUri,
                isPdf = isPdf,
                options = options,
                cancelFlag = cancelFlag,
                dpiOverride = effectiveDpi
            ) { status ->
                updateProgress(0.25f, status)
            }

            val res = if (targetShrike != null) {
                ShrikeWifiClient.printPwgJob(
                    status = targetShrike,
                    jobTitle = title,
                    pwgFile = encoded.combinedPwgFile,
                    pageFiles = encoded.perPagePwgFiles,
                    options = options,
                    cancelFlag = cancelFlag,
                    onLog = { BridgeLogStore.log(it) },
                    onPageSent = { idx -> completedOrderIndices.add(idx) }
                ) { sent, total, lbl ->
                    val frac = if (total > 0) 0.35f + 0.65f * (sent.toFloat() / total) else 0.5f
                    updateProgress(frac, lbl)
                }
            } else {
                usbManager.printPwgJobFile(
                    jobTitle = title,
                    pwgFile = encoded.combinedPwgFile,
                    pageFiles = encoded.perPagePwgFiles,
                    options = options,
                    cancelFlag = cancelFlag,
                    onPageSent = { idx -> completedOrderIndices.add(idx) }
                ) { sent, total, lbl ->
                    val frac = if (total > 0) 0.35f + 0.65f * (sent.toFloat() / total) else 0.5f
                    updateProgress(frac, lbl)
                }
            }

            val usedTransport = if (targetShrike != null) TransportPreference.SHRIKE_WIFI else options.transport
            var resumeSpec: String? = null
            if (res.isFailure && encoded.selectedZeroBasedPages.size > 1) {
                val remainingOneBased = encoded.selectedZeroBasedPages.mapIndexedNotNull { orderIdx, zeroPage ->
                    if (orderIdx !in completedOrderIndices) zeroPage + 1 else null
                }
                if (remainingOneBased.isNotEmpty() && remainingOneBased.size < encoded.selectedZeroBasedPages.size) {
                    resumeSpec = PageSelector.formatPageRangeSpec(remainingOneBased)
                }
            }

            var showDuplexEven = false
            var oddWarning = false
            var resetPageSet = false
            if (res.isSuccess && isPdf && options.pageSet == PageSet.ODD) {
                val oddPages = runCatching {
                    PageSelector.selectZeroBasedPages(pageCount, options.pageRanges, PageSet.ODD, options.pageOrder)
                }.getOrDefault(emptyList())
                val evenPages = runCatching {
                    PageSelector.selectZeroBasedPages(pageCount, options.pageRanges, PageSet.EVEN, options.pageOrder)
                }.getOrDefault(emptyList())
                if (evenPages.isNotEmpty()) {
                    oddWarning = oddPages.size > evenPages.size
                    showDuplexEven = true
                } else {
                    resetPageSet = true
                }
            } else if (res.isSuccess && options.pageSet == PageSet.EVEN) {
                resetPageSet = true
            }

            val emitted = emitOutcome(
                title = title,
                opts = options.copy(transport = usedTransport),
                bytes = encoded.combinedPwgFile.length(),
                res = res,
                shrikeStatus = targetShrike,
                resumePageRange = resumeSpec,
                needsPrinterReset = res.isFailure,
                showDuplexEvenDialog = showDuplexEven,
                duplexOddPageWarning = oddWarning,
                resetPageSetToAll = resetPageSet
            )
            if (res.isSuccess) {
                PrintStateStore.clearResumeCheckpoint(this)
            } else if (resumeSpec != null) {
                PrintStateStore.saveResumeCheckpoint(
                    context = this,
                    sourceFile = localCopy,
                    fallbackUri = inputUri,
                    title = title,
                    isPdf = isPdf,
                    pageCount = pageCount,
                    sizeBytes = sizeBytes,
                    options = options.copy(transport = usedTransport),
                    resumeRange = resumeSpec,
                    statusMessage = emitted.statusMessage,
                    needsPrinterReset = emitted.needsPrinterReset
                )
            }
        } catch (t: Throwable) {
            emitOutcome(
                title = title,
                opts = options,
                bytes = 0L,
                res = Result.failure(t),
                shrikeStatus = discoveredShrike,
                needsPrinterReset = true
            )
        } finally {
            powerLock.close()
            encoded?.cleanup()
            localCopy?.let { runCatching { it.delete() } }
            finishForeground()
        }
    }

    private fun emitOutcome(
        title: String,
        opts: PrintOptions,
        bytes: Long,
        res: Result<String>,
        shrikeStatus: LanDiscovery.ShrikeBridgeStatus? = null,
        resumePageRange: String? = null,
        needsPrinterReset: Boolean = false,
        showDuplexEvenDialog: Boolean = false,
        duplexOddPageWarning: Boolean = false,
        resetPageSetToAll: Boolean = false
    ): DirectPrintOutcome {
        val ok = res.isSuccess
        val detail = res.getOrElse { it.message ?: "Print failed" }
        val statusMsg = when {
            ok -> detail
            resumePageRange != null -> "Stopped early: $detail · Resume pages $resumePageRange"
            else -> "Error: $detail"
        }
        val item = PrintJobHistoryItem(
            id = UUID.randomUUID().toString(),
            title = title,
            transportUsed = opts.transport.label,
            summary = "${opts.paperSize.label} · ${opts.colorMode.label} · ${opts.pageSet.label} · ×${opts.copies}",
            bytesSent = bytes,
            status = if (ok) "done" else "error",
            detail = detail
        )
        PrintStateStore.appendHistory(this, item)
        val outcomeObj = DirectPrintOutcome(
            eventId = item.id,
            statusMessage = statusMsg,
            historyItem = item,
            shrikeStatus = shrikeStatus,
            resumePageRange = resumePageRange,
            needsPrinterReset = needsPrinterReset,
            showDuplexEvenDialog = showDuplexEvenDialog,
            duplexOddPageWarning = duplexOddPageWarning,
            resetPageSetToAll = resetPageSetToAll
        )
        _outcome.value = outcomeObj
        postResultNotification(title, statusMsg, ok)
        return outcomeObj
    }

    private fun finishForeground() {
        _progress.value = PrintProgressUi(false)
        activeCancelFlag = null
        activeShrikeHost = ""
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun createNotificationChannel() {
        val mgr = getSystemService(NotificationManager::class.java)
        mgr.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "Canon G2770 Printing", NotificationManager.IMPORTANCE_LOW)
        )
    }

    private fun buildProgressNotification(text: String, frac: Float, indeterminate: Boolean): Notification {
        val launchIntent = Intent(this, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        }
        val contentPi = PendingIntent.getActivity(
            this,
            100,
            launchIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val cancelIntent = Intent(this, DirectPrintService::class.java).apply {
            action = ACTION_CANCEL
        }
        val cancelPi = PendingIntent.getService(
            this,
            101,
            cancelIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("Canon G2770 Print")
            .setContentText(text)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(contentPi)
            .setProgress(100, (frac * 100).toInt().coerceIn(0, 100), indeterminate)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Stop", cancelPi)
            .build()
    }

    private fun postResultNotification(title: String, message: String, success: Boolean) {
        val mgr = getSystemService(NotificationManager::class.java)
        val launchIntent = Intent(this, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        }
        val pi = PendingIntent.getActivity(
            this,
            102,
            launchIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notif = NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle(if (success) "Printed: $title" else "Print Interrupted: $title")
            .setContentText(message)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setAutoCancel(true)
            .setContentIntent(pi)
            .build()
        mgr.notify(RESULT_NOTIF_ID, notif)
    }

    override fun onDestroy() {
        activeJob?.cancel()
        usbManager.stopMonitoring()
        serviceScope.cancel()
        super.onDestroy()
    }
}
