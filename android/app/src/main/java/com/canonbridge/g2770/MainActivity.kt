package com.canonbridge.g2770

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.OpenableColumns
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.canonbridge.g2770.bridge.CloudBridgeService
import com.canonbridge.g2770.bridge.CloudPrintClient
import com.canonbridge.g2770.bridge.LanDiscovery
import com.canonbridge.g2770.model.PageOrder
import com.canonbridge.g2770.model.PageSet
import com.canonbridge.g2770.model.PrintJobHistoryItem
import com.canonbridge.g2770.model.PrintOptions
import com.canonbridge.g2770.model.TransportPreference
import com.canonbridge.g2770.render.DocumentPrintPipeline
import com.canonbridge.g2770.ui.BridgeSettingsUi
import com.canonbridge.g2770.ui.CanonBridgeAppScreen
import com.canonbridge.g2770.ui.PrintProgressUi
import com.canonbridge.g2770.usb.UsbPrinterManager
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private lateinit var usbManager: UsbPrinterManager
    private val prefs by lazy { getSharedPreferences("canon_bridge_prefs", MODE_PRIVATE) }

    private var selectedUri by mutableStateOf<Uri?>(null)
    private var selectedDoc by mutableStateOf<DocumentPrintPipeline.DocumentMetadata?>(null)
    private var previewBitmap by mutableStateOf<Bitmap?>(null)
    private var previewPageIndex by mutableIntStateOf(0)
    private var printOptions by mutableStateOf(PrintOptions())
    private var printProgress by mutableStateOf(PrintProgressUi())
    private var statusMessage by mutableStateOf<String?>(null)
    private var showDuplexDialog by mutableStateOf(false)
    private var jobHistory by mutableStateOf<List<PrintJobHistoryItem>>(emptyList())
    private var bridgeSettings by mutableStateOf(BridgeSettingsUi())
    private var phoneIp by mutableStateOf<String?>(null)
    private var isScanningServer by mutableStateOf(false)
    private var lanDiscoveryNote by mutableStateOf<String?>(null)

    private var activeCancelFlag: AtomicBoolean? = null

    private val openDocLauncher = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            runCatching {
                contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            loadDocument(uri)
        }
    }

    private val notifPermLauncher = registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        usbManager = UsbPrinterManager(this)
        usbManager.startMonitoring()
        loadSavedSettings()
        phoneIp = LanDiscovery.inspectPhoneNetwork().phoneIp
        if (bridgeSettings.httpBaseUrl.isBlank() && bridgeSettings.wsUrl.isBlank() && phoneIp != null) {
            triggerLanScan(userInitiated = false)
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                notifPermLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }

        handleIncomingIntent(intent)
        lifecycleScope.launch {
            if (usbManager.snapshot.value.usbAttached && usbManager.snapshot.value.permissionGranted) {
                usbManager.probePrinter()
            }
        }

        setContent {
            val printer by usbManager.snapshot.collectAsState()
            val logs by usbManager.logs.collectAsState()
            val bridgeRunning by CloudBridgeService.running.collectAsState()
            val bridgeStatus by CloudBridgeService.bridgeStatus.collectAsState()

            CanonBridgeAppScreen(
                printer = printer,
                selectedDoc = selectedDoc,
                previewBitmap = previewBitmap,
                previewPageIndex = previewPageIndex,
                options = printOptions,
                printProgress = printProgress,
                lastStatusMessage = statusMessage,
                showDuplexStep2Dialog = showDuplexDialog,
                jobs = jobHistory,
                logs = logs,
                bridgeRunning = bridgeRunning,
                bridgeStatusText = bridgeStatus,
                bridgeSettings = bridgeSettings,
                phoneIp = phoneIp,
                isScanningServer = isScanningServer,
                lanDiscoveryNote = lanDiscoveryNote,
                onPickFile = {
                    openDocLauncher.launch(arrayOf("application/pdf", "image/jpeg", "image/png", "image/*"))
                },
                onGrantUsbPermission = { usbManager.requestPermissionIfNeeded() },
                onRefreshPrinter = {
                    lifecycleScope.launch {
                        usbManager.refreshSync()
                        if (usbManager.snapshot.value.permissionGranted) {
                            usbManager.probePrinter()
                        } else {
                            usbManager.requestPermissionIfNeeded()
                        }
                    }
                },
                onSoftResetPrinter = {
                    lifecycleScope.launch {
                        val ok = usbManager.sendSoftReset()
                        statusMessage = if (ok) "Sent USB SOFT_RESET to printer" else "SOFT_RESET failed"
                    }
                },
                onPrintTestPage = { runTestPagePrint() },
                onPreviewPageChange = { newIdx ->
                    previewPageIndex = newIdx
                    refreshPreview()
                },
                onOptionsChange = { printOptions = it },
                onStartPrint = { startPrintJob() },
                onCancelPrint = {
                    activeCancelFlag?.set(true)
                    lifecycleScope.launch { usbManager.sendSoftReset() }
                },
                onDismissDuplexDialog = { showDuplexDialog = false },
                onConfirmEvenStep = {
                    showDuplexDialog = false
                    printOptions = printOptions.copy(
                        pageSet = PageSet.EVEN,
                        pageOrder = PageOrder.REVERSE
                    )
                    statusMessage = "Switched to Back Sides (Even, Reverse) — tap Print Now when ready"
                },
                onSaveBridgeSettings = { saveSettings(it) },
                onToggleBridgeService = { enable ->
                    if (enable) {
                        CloudBridgeService.start(
                            this,
                            bridgeSettings.wsUrl,
                            bridgeSettings.deviceId,
                            bridgeSettings.deviceToken
                        )
                    } else {
                        CloudBridgeService.stop(this)
                    }
                },
                onScanForServer = { triggerLanScan(userInitiated = true) },
                onOpenSystemPrintSettings = {
                    startActivity(Intent(Settings.ACTION_PRINT_SETTINGS))
                }
            )
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIncomingIntent(intent)
    }

    override fun onDestroy() {
        usbManager.stopMonitoring()
        previewBitmap?.recycle()
        super.onDestroy()
    }

    @Suppress("DEPRECATION")
    private fun handleIncomingIntent(intent: Intent?) {
        if (intent == null) return
        when (intent.action) {
            Intent.ACTION_SEND -> {
                val uri = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
                } else {
                    intent.getParcelableExtra(Intent.EXTRA_STREAM)
                }
                if (uri != null) loadDocument(uri)
            }
            Intent.ACTION_VIEW -> {
                intent.data?.let { loadDocument(it) }
            }
            "android.hardware.usb.action.USB_DEVICE_ATTACHED" -> {
                lifecycleScope.launch {
                    usbManager.refreshSync()
                    if (usbManager.requestPermissionIfNeeded()) {
                        usbManager.probePrinter()
                    }
                }
            }
        }
    }

    private fun loadDocument(uri: Uri) {
        selectedUri = uri
        previewPageIndex = 0
        lifecycleScope.launch {
            runCatching {
                val name = queryDisplayName(uri)
                val meta = DocumentPrintPipeline.inspectDocument(this@MainActivity, uri, name)
                selectedDoc = meta
                statusMessage = "Loaded ${meta.displayName}"
                refreshPreview()
            }.onFailure { err ->
                statusMessage = "Failed to load file: ${err.message}"
            }
        }
    }

    private fun refreshPreview() {
        val uri = selectedUri ?: return
        val doc = selectedDoc ?: return
        lifecycleScope.launch {
            val bmp = DocumentPrintPipeline.renderPreviewBitmap(
                context = this@MainActivity,
                uri = uri,
                isPdf = doc.isPdf,
                zeroBasedPage = previewPageIndex
            )
            val old = previewBitmap
            previewBitmap = bmp
            if (old != null && old != bmp) old.recycle()
        }
    }

    private fun runTestPagePrint() {
        val cancelFlag = AtomicBoolean(false)
        activeCancelFlag = cancelFlag
        lifecycleScope.launch {
            printProgress = PrintProgressUi(true, 0.1f, "Probing Canon G2770 USB interfaces...")
            val snap = if (usbManager.snapshot.value.usbAttached && usbManager.snapshot.value.permissionGranted && !usbManager.snapshot.value.probed) {
                usbManager.probePrinter()
            } else {
                usbManager.snapshot.value
            }
            val effectiveDpi = DocumentPrintPipeline.resolveEncodeDpi(snap, printOptions)
            printProgress = PrintProgressUi(true, 0.25f, "Generating test print...")
            val encoded = DocumentPrintPipeline.encodeDiagnosticTestPage(this@MainActivity, printOptions, effectiveDpi)
            try {
                val res = usbManager.printPwgJobFile(
                    jobTitle = "G2770 Test Page",
                    pwgFile = encoded.combinedPwgFile,
                    pageFiles = encoded.perPagePwgFiles,
                    options = printOptions,
                    cancelFlag = cancelFlag
                ) { sent, total, lbl ->
                    val frac = if (total > 0) sent.toFloat() / total else 0.5f
                    printProgress = PrintProgressUi(true, frac, lbl)
                }
                recordHistory("Test Page", printOptions, encoded.combinedPwgFile.length(), res)
            } finally {
                encoded.cleanup()
                printProgress = PrintProgressUi(false)
                activeCancelFlag = null
            }
        }
    }

    private fun startPrintJob() {
        val uri = selectedUri ?: return
        val doc = selectedDoc ?: return
        val cancelFlag = AtomicBoolean(false)
        activeCancelFlag = cancelFlag

        lifecycleScope.launch {
            if (printOptions.transport == TransportPreference.CLOUD_BRIDGE) {
                printProgress = PrintProgressUi(true, 0.35f, "Uploading to Bridge Server...")
                val res = CloudPrintClient.submitToServer(
                    context = this@MainActivity,
                    baseUrl = bridgeSettings.httpBaseUrl,
                    username = bridgeSettings.httpUsername,
                    password = bridgeSettings.httpPassword,
                    fileUri = uri,
                    fileName = doc.displayName,
                    options = printOptions
                )
                recordHistory(doc.displayName, printOptions, doc.fileSizeBytes.coerceAtLeast(0L), res)
                printProgress = PrintProgressUi(false)
                activeCancelFlag = null
                return@launch
            }

            printProgress = PrintProgressUi(true, 0.05f, "Checking printer & preparing pages...")
            var encoded: DocumentPrintPipeline.EncodedJobFiles? = null
            try {
                val snap = if (usbManager.snapshot.value.usbAttached && usbManager.snapshot.value.permissionGranted && !usbManager.snapshot.value.probed) {
                    usbManager.probePrinter()
                } else {
                    usbManager.snapshot.value
                }
                val effectiveDpi = DocumentPrintPipeline.resolveEncodeDpi(snap, printOptions)
                encoded = DocumentPrintPipeline.encodeDocumentToPwg(
                    context = this@MainActivity,
                    uri = uri,
                    isPdf = doc.isPdf,
                    options = printOptions,
                    cancelFlag = cancelFlag,
                    dpiOverride = effectiveDpi
                ) { status ->
                    printProgress = PrintProgressUi(true, 0.3f, status)
                }

                val res = usbManager.printPwgJobFile(
                    jobTitle = doc.displayName,
                    pwgFile = encoded.combinedPwgFile,
                    pageFiles = encoded.perPagePwgFiles,
                    options = printOptions,
                    cancelFlag = cancelFlag
                ) { sent, total, lbl ->
                    val frac = if (total > 0) 0.35f + 0.65f * (sent.toFloat() / total) else 0.5f
                    printProgress = PrintProgressUi(true, frac, lbl)
                }
                recordHistory(doc.displayName, printOptions, encoded.combinedPwgFile.length(), res)
                if (res.isSuccess && doc.isPdf && doc.pageCount > 1 && printOptions.pageSet == PageSet.ODD) {
                    showDuplexDialog = true
                }
            } catch (t: Throwable) {
                recordHistory(doc.displayName, printOptions, 0L, Result.failure(t))
            } finally {
                encoded?.cleanup()
                printProgress = PrintProgressUi(false)
                activeCancelFlag = null
            }
        }
    }

    private fun recordHistory(title: String, opts: PrintOptions, bytes: Long, res: Result<String>) {
        val ok = res.isSuccess
        val detail = res.getOrElse { it.message ?: "Failed" }
        statusMessage = if (ok) detail else "Error: $detail"
        val item = PrintJobHistoryItem(
            id = UUID.randomUUID().toString(),
            title = title,
            transportUsed = opts.transport.label,
            summary = "${opts.paperSize.label} · ${opts.colorMode.label} · ${opts.pageSet.label} · x${opts.copies}",
            bytesSent = bytes,
            status = if (ok) "done" else "error",
            detail = detail
        )
        jobHistory = (listOf(item) + jobHistory).take(30)
    }

    private fun queryDisplayName(uri: Uri): String {
        contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) {
                val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (idx >= 0) {
                    val v = c.getString(idx)
                    if (!v.isNullOrBlank()) return v
                }
            }
        }
        return uri.lastPathSegment ?: "document"
    }

    private fun triggerLanScan(userInitiated: Boolean) {
        if (isScanningServer) return
        val netInfo = LanDiscovery.inspectPhoneNetwork()
        phoneIp = netInfo.phoneIp
        if (netInfo.subnetPrefix == null) {
            if (userInitiated) {
                lanDiscoveryNote = "Connect to Wi-Fi first to find a bridge server on your network."
            }
            return
        }
        isScanningServer = true
        lanDiscoveryNote = "Scanning ${netInfo.subnetPrefix}.x for Canon Bridge Server..."
        lifecycleScope.launch {
            try {
                val found = LanDiscovery.scanForBridgeServer()
                if (found != null) {
                    val updated = bridgeSettings.copy(
                        wsUrl = found.wsUrl,
                        httpBaseUrl = found.httpUrl
                    )
                    saveSettings(updated)
                    lanDiscoveryNote = "Found Bridge Server at ${found.host}:8080"
                } else {
                    lanDiscoveryNote = if (userInitiated) {
                        "No Bridge Server found on ${netInfo.subnetPrefix}.x:8080 (not needed for USB-C printing)."
                    } else {
                        null
                    }
                }
            } finally {
                isScanningServer = false
            }
        }
    }

    private fun loadSavedSettings() {
        val hasCustomUrls = prefs.getBoolean("user_configured_urls", false)
        val rawWs = if (hasCustomUrls) prefs.getString("ws_url", "").orEmpty() else ""
        val rawHttp = if (hasCustomUrls) prefs.getString("http_url", "").orEmpty() else ""
        bridgeSettings = BridgeSettingsUi(
            wsUrl = rawWs,
            deviceId = prefs.getString("device_id", "device1") ?: "device1",
            deviceToken = prefs.getString("device_token", "") ?: "",
            httpBaseUrl = rawHttp,
            httpUsername = prefs.getString("http_user", "admin") ?: "admin",
            httpPassword = prefs.getString("http_pass", "") ?: ""
        )
    }

    private fun saveSettings(newSettings: BridgeSettingsUi) {
        bridgeSettings = newSettings
        prefs.edit()
            .putBoolean("user_configured_urls", true)
            .putString("ws_url", newSettings.wsUrl.trim())
            .putString("device_id", newSettings.deviceId.trim())
            .putString("device_token", newSettings.deviceToken.trim())
            .putString("http_url", newSettings.httpBaseUrl.trim())
            .putString("http_user", newSettings.httpUsername.trim())
            .putString("http_pass", newSettings.httpPassword)
            .apply()
        statusMessage = "Saved Bridge & Cloud settings"
    }
}
