package com.canonbridge.g2770

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Color as AndroidColor
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.OpenableColumns
import android.provider.Settings
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.LaunchedEffect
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
import com.canonbridge.g2770.bridge.PrintPowerLock
import com.canonbridge.g2770.bridge.ShrikeWifiClient
import com.canonbridge.g2770.engine.PageSelector
import com.canonbridge.g2770.model.AppThemeMode
import com.canonbridge.g2770.model.ColorMode
import com.canonbridge.g2770.model.MediaType
import com.canonbridge.g2770.model.PageOrder
import com.canonbridge.g2770.model.PageSet
import com.canonbridge.g2770.model.PaperSize
import com.canonbridge.g2770.model.PrintJobHistoryItem
import com.canonbridge.g2770.model.PrintOptions
import com.canonbridge.g2770.model.QualityMode
import com.canonbridge.g2770.model.TransportPreference
import com.canonbridge.g2770.render.DocumentPrintPipeline
import com.canonbridge.g2770.ui.BridgeSettingsUi
import com.canonbridge.g2770.ui.CanonBridgeAppScreen
import com.canonbridge.g2770.ui.PrintProgressUi
import com.canonbridge.g2770.usb.UsbPrinterManager
import java.io.File
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {
    private lateinit var usbManager: UsbPrinterManager
    private val prefs by lazy { getSharedPreferences("canon_bridge_prefs", MODE_PRIVATE) }

    private var activeTab by mutableIntStateOf(0)
    private var themeMode by mutableStateOf(AppThemeMode.SYSTEM)
    private var selectedUri by mutableStateOf<Uri?>(null)
    private var selectedDoc by mutableStateOf<DocumentPrintPipeline.DocumentMetadata?>(null)
    private var previewBitmap by mutableStateOf<Bitmap?>(null)
    private var previewPageIndex by mutableIntStateOf(0)
    private var printOptions by mutableStateOf(PrintOptions())
    private var printProgress by mutableStateOf(PrintProgressUi())
    private var statusMessage by mutableStateOf<String?>(null)
    private var showDuplexDialog by mutableStateOf(false)
    private var duplexOddPageWarning by mutableStateOf(false)
    private var jobHistory by mutableStateOf<List<PrintJobHistoryItem>>(emptyList())
    private var bridgeSettings by mutableStateOf(BridgeSettingsUi())
    private var phoneIp by mutableStateOf<String?>(null)
    private var isScanningServer by mutableStateOf(false)
    private var lanDiscoveryNote by mutableStateOf<String?>(null)
    private var shrikeBridge by mutableStateOf<LanDiscovery.ShrikeBridgeStatus?>(null)
    private var isScanningShrike by mutableStateOf(false)
    private var shrikeNote by mutableStateOf<String?>(null)

    private var activeCancelFlag: AtomicBoolean? = null
    private var pendingBridgeStart = false
    private var cachedImageFiles: List<File> = emptyList()
    private var generatedImagePdf: File? = null
    private var importedImageDisplayName: String = "Photos.pdf"
    private var imagePdfRebuildJob: Job? = null

    private val openDocLauncher = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            runCatching {
                contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            activeTab = 0
            loadDocument(uri, resetPrintSelection = true)
        }
    }

    private val pickPhotosLauncher = registerForActivityResult(
        ActivityResultContracts.PickMultipleVisualMedia(20)
    ) { uris ->
        if (uris.isNotEmpty()) {
            activeTab = 0
            importImageUrisAsPdf(uris)
        }
    }

    private val notifPermLauncher = registerForActivityResult(ActivityResultContracts.RequestPermission()) {
        if (pendingBridgeStart) {
            pendingBridgeStart = false
            CloudBridgeService.start(
                this,
                bridgeSettings.wsUrl,
                bridgeSettings.deviceId,
                bridgeSettings.deviceToken
            )
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)

        usbManager = UsbPrinterManager(this)
        usbManager.startMonitoring()
        loadSavedSettings()

        phoneIp = LanDiscovery.inspectPhoneNetwork().phoneIp
        if (phoneIp != null) {
            triggerShrikeDiscovery(userInitiated = false)
        }
        if (bridgeSettings.httpBaseUrl.isBlank() && bridgeSettings.wsUrl.isBlank() && phoneIp != null) {
            triggerLanScan(userInitiated = false)
        }
        lifecycleScope.launch {
            while (isActive) {
                delay(4000)
                val targetHost = shrikeBridge?.host ?: bridgeSettings.shrikeHost.trim()
                if (targetHost.isNotBlank() && !isScanningShrike && !printProgress.active) {
                    val fresh = LanDiscovery.probeShrike(targetHost)
                    if (fresh != null) {
                        shrikeBridge = fresh
                    }
                }
            }
        }

        if (savedInstanceState != null) {
            restoreUiState(savedInstanceState)
        } else {
            handleIncomingIntent(intent)
        }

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

            val sysDark = isSystemInDarkTheme()
            val isDark = when (themeMode) {
                AppThemeMode.SYSTEM -> sysDark
                AppThemeMode.LIGHT -> false
                AppThemeMode.DARK -> true
            }
            LaunchedEffect(isDark) {
                val darkBar = AndroidColor.rgb(28, 28, 30)
                enableEdgeToEdge(
                    statusBarStyle = if (isDark) SystemBarStyle.dark(darkBar) else SystemBarStyle.light(AndroidColor.WHITE, AndroidColor.WHITE),
                    navigationBarStyle = if (isDark) SystemBarStyle.dark(darkBar) else SystemBarStyle.light(AndroidColor.WHITE, AndroidColor.WHITE)
                )
            }
            LaunchedEffect(printProgress.active) {
                if (printProgress.active) {
                    window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                } else {
                    window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                }
            }

            CanonBridgeAppScreen(
                printer = printer,
                selectedDoc = selectedDoc,
                previewBitmap = previewBitmap,
                previewPageIndex = previewPageIndex,
                options = printOptions,
                printProgress = printProgress,
                lastStatusMessage = statusMessage,
                selectedTab = activeTab,
                onSelectTab = { activeTab = it },
                themeMode = themeMode,
                isDarkTheme = isDark,
                onThemeModeChange = {
                    themeMode = it
                    prefs.edit().putString("theme_mode", it.name).apply()
                },
                showDuplexStep2Dialog = showDuplexDialog,
                duplexOddPageWarning = duplexOddPageWarning,
                jobs = jobHistory,
                logs = logs,
                bridgeRunning = bridgeRunning,
                bridgeStatusText = bridgeStatus,
                bridgeSettings = bridgeSettings,
                phoneIp = phoneIp,
                isScanningServer = isScanningServer,
                lanDiscoveryNote = lanDiscoveryNote,
                shrikeBridge = shrikeBridge,
                isScanningShrike = isScanningShrike,
                shrikeNote = shrikeNote,
                onPickFile = {
                    openDocLauncher.launch(arrayOf("application/pdf", "image/*"))
                },
                onPickPhotos = {
                    pickPhotosLauncher.launch(
                        PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                    )
                },
                onGrantUsbPermission = { usbManager.requestPermissionIfNeeded() },
                onRefreshPrinter = {
                    lifecycleScope.launch {
                        usbManager.refreshSync()
                        if (usbManager.snapshot.value.usbAttached) {
                            if (usbManager.snapshot.value.permissionGranted) {
                                usbManager.probePrinter()
                            } else {
                                usbManager.requestPermissionIfNeeded()
                            }
                        }
                        triggerShrikeDiscovery(userInitiated = false)
                    }
                },
                onResetPrinterConnection = {
                    lifecycleScope.launch {
                        val usbReady = usbManager.snapshot.value.usbAttached && usbManager.snapshot.value.permissionGranted
                        val shrikeHost = shrikeBridge?.host ?: bridgeSettings.shrikeHost.trim()
                        val ok = when {
                            usbReady -> usbManager.sendSoftReset()
                            shrikeHost.isNotBlank() -> ShrikeWifiClient.sendSoftReset(shrikeHost)
                            else -> false
                        }
                        statusMessage = if (ok) {
                            "Printer connection refreshed"
                        } else {
                            "Could not reset printer connection"
                        }
                    }
                },
                onPrintTestPage = { runTestPagePrint() },
                onPreviewPageChange = { newIdx ->
                    previewPageIndex = newIdx
                    refreshPreview()
                },
                onOptionsChange = { updated ->
                    val layoutChanged = cachedImageFiles.isNotEmpty() &&
                        (updated.paperSize != printOptions.paperSize || updated.fitToPage != printOptions.fitToPage)
                    printOptions = updated
                    if (layoutChanged) {
                        rebuildPdfFromCachedImages(updated)
                    }
                },
                onStartPrint = { startPrintJob() },
                onCancelPrint = {
                    activeCancelFlag?.set(true)
                    lifecycleScope.launch {
                        val usbReady = usbManager.snapshot.value.usbAttached && usbManager.snapshot.value.permissionGranted
                        val shrikeHost = shrikeBridge?.host ?: bridgeSettings.shrikeHost.trim()
                        if (usbReady) {
                            usbManager.sendSoftReset()
                        } else if (shrikeHost.isNotBlank()) {
                            ShrikeWifiClient.sendSoftReset(shrikeHost)
                        }
                    }
                },
                onDismissStatus = { statusMessage = null },
                onDismissDuplexDialog = {
                    showDuplexDialog = false
                    printOptions = printOptions.copy(pageSet = PageSet.ALL, pageOrder = PageOrder.NORMAL)
                },
                onConfirmEvenStep = {
                    showDuplexDialog = false
                    printOptions = printOptions.copy(
                        pageSet = PageSet.EVEN,
                        pageOrder = PageOrder.REVERSE
                    )
                    startPrintJob()
                },
                onSaveBridgeSettings = { saveSettings(it, showMessage = true) },
                onToggleBridgeService = { enable -> toggleRelayService(enable) },
                onScanForServer = { triggerLanScan(userInitiated = true) },
                onScanForShrike = { triggerShrikeDiscovery(userInitiated = true) },
                onResetShrikePrinter = {
                    lifecycleScope.launch {
                        val host = shrikeBridge?.host ?: bridgeSettings.shrikeHost.trim()
                        val ok = host.isNotBlank() && ShrikeWifiClient.sendSoftReset(host)
                        statusMessage = if (ok) "Shrike-Fi printer reset sent" else "Shrike-Fi unreachable"
                    }
                },
                onOpenSystemPrintSettings = {
                    runCatching {
                        startActivity(Intent(Settings.ACTION_PRINT_SETTINGS))
                    }.onFailure {
                        statusMessage = "Open Android Settings -> Printing -> Canon G2770 Print"
                    }
                }
            )
        }
    }

    override fun onResume() {
        super.onResume()
        phoneIp = LanDiscovery.inspectPhoneNetwork().phoneIp
        usbManager.refreshSync()
        if (usbManager.snapshot.value.usbAttached && usbManager.snapshot.value.permissionGranted) {
            lifecycleScope.launch { usbManager.probePrinter() }
        }
        if (phoneIp != null) {
            triggerShrikeDiscovery(userInitiated = false)
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt("active_tab", activeTab)
        outState.putString("selected_uri", selectedUri?.toString())
        outState.putInt("preview_page_index", previewPageIndex)
        outState.putStringArrayList("imported_img_paths", ArrayList(cachedImageFiles.map { it.absolutePath }))
        outState.putString("imported_img_name", importedImageDisplayName)
        outState.putString("opt_paper", printOptions.paperSize.id)
        outState.putString("opt_media", printOptions.mediaType.id)
        outState.putString("opt_color", printOptions.colorMode.name)
        outState.putInt("opt_copies", printOptions.copies)
        outState.putString("opt_pageset", printOptions.pageSet.name)
        outState.putString("opt_ranges", printOptions.pageRanges)
        outState.putString("opt_order", printOptions.pageOrder.name)
        outState.putBoolean("opt_fit", printOptions.fitToPage)
        outState.putString("opt_transport", printOptions.transport.name)
        outState.putBoolean("opt_fast_photo", printOptions.fastPhotoMode)
    }

    private fun restoreUiState(state: Bundle) {
        activeTab = state.getInt("active_tab", 0)
        previewPageIndex = state.getInt("preview_page_index", 0)
        printOptions = PrintOptions(
            paperSize = state.getString("opt_paper")?.let { PaperSize.fromId(it) } ?: PaperSize.A4,
            mediaType = state.getString("opt_media")?.let { MediaType.fromId(it) } ?: MediaType.PLAIN,
            colorMode = runCatching {
                ColorMode.valueOf(state.getString("opt_color").orEmpty())
            }.getOrDefault(ColorMode.COLOR),
            quality = QualityMode.HIGH_600,
            copies = state.getInt("opt_copies", 1).coerceIn(1, 20),
            pageSet = runCatching {
                PageSet.valueOf(state.getString("opt_pageset").orEmpty())
            }.getOrDefault(PageSet.ALL),
            pageRanges = state.getString("opt_ranges").orEmpty(),
            pageOrder = runCatching {
                PageOrder.valueOf(state.getString("opt_order").orEmpty())
            }.getOrDefault(PageOrder.NORMAL),
            fitToPage = state.getBoolean("opt_fit", true),
            transport = runCatching {
                TransportPreference.valueOf(state.getString("opt_transport").orEmpty())
            }.getOrDefault(TransportPreference.AUTO),
            fastPhotoMode = state.getBoolean("opt_fast_photo", false)
        )
        val savedImgPaths = state.getStringArrayList("imported_img_paths")
            ?.map { File(it) }
            ?.filter { it.isFile && it.length() > 0L }
            .orEmpty()
        importedImageDisplayName = state.getString("imported_img_name").orEmpty().ifBlank { "Photos.pdf" }
        cachedImageFiles = savedImgPaths
        state.getString("selected_uri")?.let { rawUri ->
            val parsed = runCatching { Uri.parse(rawUri) }.getOrNull()
            if (parsed != null) {
                if (savedImgPaths.isNotEmpty() && parsed.scheme == "file") {
                    val f = parsed.path?.let { File(it) }
                    if (f != null && f.isFile) {
                        generatedImagePdf = f
                        loadPdfDirectly(parsed, importedImageDisplayName, resetPrintSelection = false)
                    } else {
                        rebuildPdfFromCachedImages(printOptions)
                    }
                } else {
                    loadDocument(parsed, resetPrintSelection = false)
                }
            }
        }
    }

    private fun toggleRelayService(enable: Boolean) {
        if (!enable) {
            CloudBridgeService.stop(this)
            return
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            pendingBridgeStart = true
            notifPermLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            CloudBridgeService.start(
                this,
                bridgeSettings.wsUrl,
                bridgeSettings.deviceId,
                bridgeSettings.deviceToken
            )
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncomingIntent(intent)
    }

    override fun onDestroy() {
        imagePdfRebuildJob?.cancel()
        if (!isChangingConfigurations) {
            clearImportedImageCache()
        }
        usbManager.stopMonitoring()
        previewBitmap?.recycle()
        super.onDestroy()
    }

    @Suppress("DEPRECATION")
    private fun handleIncomingIntent(intent: Intent?) {
        if (intent == null) return
        when (intent.action) {
            Intent.ACTION_SEND -> {
                activeTab = 0
                val streamUri = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
                } else {
                    intent.getParcelableExtra(Intent.EXTRA_STREAM)
                }
                val uri = streamUri ?: extractFirstClipUri(intent) ?: intent.data
                if (uri != null) {
                    loadDocument(uri, resetPrintSelection = true)
                } else {
                    statusMessage = "Share a PDF or image file to print"
                }
            }
            Intent.ACTION_SEND_MULTIPLE -> {
                activeTab = 0
                val streamList = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM, Uri::class.java)
                } else {
                    intent.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM)
                }
                val uris = (streamList ?: extractAllClipUris(intent)).filterNotNull()
                if (uris.size > 1) {
                    lifecycleScope.launch {
                        val firstIsPdf = withContext(Dispatchers.IO) {
                            val name = queryDisplayName(uris.first())
                            DocumentPrintPipeline.isPdfDocument(contentResolver, uris.first(), name)
                        }
                        if (firstIsPdf) {
                            loadDocument(uris.first(), resetPrintSelection = true)
                            statusMessage = "Loaded first PDF (${uris.size} shared)"
                        } else {
                            importImageUrisAsPdf(uris)
                        }
                    }
                } else if (uris.size == 1) {
                    loadDocument(uris.first(), resetPrintSelection = true)
                } else {
                    statusMessage = "Share a PDF or image file to print"
                }
            }
            Intent.ACTION_VIEW -> {
                activeTab = 0
                val uri = intent.data ?: extractFirstClipUri(intent)
                uri?.let { loadDocument(it, resetPrintSelection = true) }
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

    private fun extractFirstClipUri(intent: Intent): Uri? = extractAllClipUris(intent).firstOrNull()

    private fun extractAllClipUris(intent: Intent): List<Uri> {
        val clip = intent.clipData ?: return emptyList()
        val out = mutableListOf<Uri>()
        for (i in 0 until clip.itemCount) {
            clip.getItemAt(i)?.uri?.let { out.add(it) }
        }
        return out
    }

    private fun clearImportedImageCache() {
        cachedImageFiles.forEach { runCatching { it.delete() } }
        cachedImageFiles = emptyList()
        generatedImagePdf?.let { runCatching { it.delete() } }
        generatedImagePdf = null
    }

    private fun loadDocument(uri: Uri, resetPrintSelection: Boolean) {
        lifecycleScope.launch {
            val (name, isPdf) = withContext(Dispatchers.IO) {
                val display = queryDisplayName(uri)
                val pdf = runCatching {
                    DocumentPrintPipeline.isPdfDocument(contentResolver, uri, display)
                }.getOrDefault(false)
                display to pdf
            }
            if (isPdf) {
                clearImportedImageCache()
                loadPdfDirectly(uri, name, resetPrintSelection)
            } else {
                importImageUrisAsPdf(listOf(uri), forcedDisplayName = name)
            }
        }
    }

    private fun loadPdfDirectly(uri: Uri, knownName: String?, resetPrintSelection: Boolean) {
        selectedUri = uri
        if (resetPrintSelection) {
            previewPageIndex = 0
            printOptions = printOptions.copy(
                pageSet = PageSet.ALL,
                pageOrder = PageOrder.NORMAL,
                pageRanges = "",
                fastPhotoMode = false
            )
        }
        lifecycleScope.launch {
            runCatching {
                val name = knownName ?: withContext(Dispatchers.IO) { queryDisplayName(uri) }
                val meta = DocumentPrintPipeline.inspectDocument(this@MainActivity, uri, name)
                selectedDoc = meta
                previewPageIndex = previewPageIndex.coerceIn(0, (meta.pageCount - 1).coerceAtLeast(0))
                if (resetPrintSelection) {
                    statusMessage = null
                }
                refreshPreview()
            }.onFailure { err ->
                selectedUri = null
                selectedDoc = null
                val old = previewBitmap
                previewBitmap = null
                old?.recycle()
                statusMessage = "Failed to open file: ${err.message}"
            }
        }
    }

    private fun importImageUrisAsPdf(uris: List<Uri>, forcedDisplayName: String? = null) {
        if (uris.isEmpty()) return
        imagePdfRebuildJob?.cancel()
        imagePdfRebuildJob = lifecycleScope.launch {
            try {
                printProgress = PrintProgressUi(true, 0.25f, if (uris.size == 1) "Converting photo to PDF..." else "Converting ${uris.size} photos to PDF...")
                val cached = DocumentPrintPipeline.cacheImagesToTempFiles(this@MainActivity, uris)
                val baseName = when {
                    !forcedDisplayName.isNullOrBlank() -> {
                        val stripped = forcedDisplayName.substringBeforeLast('.', forcedDisplayName)
                        "$stripped.pdf"
                    }
                    uris.size == 1 -> {
                        val raw = withContext(Dispatchers.IO) { queryDisplayName(uris.first()) }
                        "${raw.substringBeforeLast('.', raw)}.pdf"
                    }
                    else -> "${uris.size} Photos.pdf"
                }
                val pdfFile = DocumentPrintPipeline.buildPdfFromImageFiles(this@MainActivity, cached, printOptions)
                clearImportedImageCache()
                cachedImageFiles = cached
                generatedImagePdf = pdfFile
                importedImageDisplayName = baseName
                val pdfUri = Uri.fromFile(pdfFile)
                selectedUri = pdfUri
                previewPageIndex = 0
                printOptions = printOptions.copy(
                    pageSet = PageSet.ALL,
                    pageOrder = PageOrder.NORMAL,
                    pageRanges = "",
                    fastPhotoMode = true
                )
                selectedDoc = DocumentPrintPipeline.DocumentMetadata(
                    displayName = baseName,
                    isPdf = true,
                    pageCount = cached.size,
                    fileSizeBytes = pdfFile.length()
                )
                statusMessage = if (cached.size == 1) "Photo converted to PDF for printing" else "${cached.size} photos converted to PDF"
                refreshPreview()
            } catch (t: Throwable) {
                selectedUri = null
                selectedDoc = null
                val old = previewBitmap
                previewBitmap = null
                old?.recycle()
                statusMessage = "Failed to import image: ${t.message}"
            } finally {
                printProgress = PrintProgressUi(false)
            }
        }
    }

    private fun rebuildPdfFromCachedImages(optionsForLayout: PrintOptions) {
        val sources = cachedImageFiles
        if (sources.isEmpty()) return
        imagePdfRebuildJob?.cancel()
        imagePdfRebuildJob = lifecycleScope.launch {
            runCatching {
                val newPdf = DocumentPrintPipeline.buildPdfFromImageFiles(this@MainActivity, sources, optionsForLayout)
                val oldPdf = generatedImagePdf
                generatedImagePdf = newPdf
                if (oldPdf != null && oldPdf != newPdf) {
                    runCatching { oldPdf.delete() }
                }
                val pdfUri = Uri.fromFile(newPdf)
                selectedUri = pdfUri
                selectedDoc = DocumentPrintPipeline.DocumentMetadata(
                    displayName = importedImageDisplayName,
                    isPdf = true,
                    pageCount = sources.size,
                    fileSizeBytes = newPdf.length()
                )
                refreshPreview()
            }.onFailure { err ->
                statusMessage = "Failed to update photo layout: ${err.message}"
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
        if (printProgress.active) return
        val cancelFlag = AtomicBoolean(false)
        activeCancelFlag = cancelFlag
        val testOptions = printOptions.copy(colorMode = ColorMode.COLOR, copies = 1)
        lifecycleScope.launch {
            var encoded: DocumentPrintPipeline.EncodedJobFiles? = null
            try {
                printProgress = PrintProgressUi(true, 0.1f, "Checking printer...")
                val snap = if (usbManager.snapshot.value.usbAttached && usbManager.snapshot.value.permissionGranted && !usbManager.snapshot.value.probed) {
                    usbManager.probePrinter()
                } else {
                    usbManager.snapshot.value
                }
                val usbReady = snap.usbAttached && snap.permissionGranted
                val useShrikeWifi = when (printOptions.transport) {
                    TransportPreference.SHRIKE_WIFI -> true
                    TransportPreference.AUTO -> !usbReady
                    else -> false
                }

                if (useShrikeWifi) {
                    val targetHost = shrikeBridge?.host ?: bridgeSettings.shrikeHost.trim()
                    val shrike = (if (targetHost.isNotBlank()) LanDiscovery.probeShrike(targetHost) else null)
                        ?: LanDiscovery.discoverShrikeBridge(this@MainActivity, preferredHost = targetHost)
                    if (shrike == null) {
                        recordHistory("Nozzle Check", testOptions.copy(transport = TransportPreference.SHRIKE_WIFI), 0L, Result.failure(IllegalStateException("Shrike-Fi not found on Wi-Fi")))
                        return@launch
                    }
                    shrikeBridge = shrike
                    if (!shrike.printerConnected) {
                        recordHistory("Nozzle Check", testOptions.copy(transport = TransportPreference.SHRIKE_WIFI), 0L, Result.failure(IllegalStateException("Plug Canon G2770 into Shrike-Fi POWER port")))
                        return@launch
                    }
                    if (shrike.ifaceProto != 4) {
                        printProgress = PrintProgressUi(true, 0.5f, "Printing nozzle check via Shrike-Fi...")
                        val hwRes = ShrikeWifiClient.runHardwareNozzleCheck(shrike) { usbManager.log(it) }
                        if (hwRes.isSuccess) {
                            recordHistory("Nozzle Check", testOptions.copy(transport = TransportPreference.SHRIKE_WIFI), 0L, hwRes)
                            return@launch
                        }
                        usbManager.log("Shrike hardware nozzle fallback: ${hwRes.exceptionOrNull()?.message}")
                    }
                    printProgress = PrintProgressUi(true, 0.3f, "Preparing test page...")
                    encoded = DocumentPrintPipeline.encodeDiagnosticTestPage(this@MainActivity, testOptions, 600)
                    val res = ShrikeWifiClient.printPwgJob(
                        status = shrike,
                        jobTitle = "G2770 Nozzle Check",
                        pwgFile = encoded.combinedPwgFile,
                        pageFiles = encoded.perPagePwgFiles,
                        options = testOptions,
                        cancelFlag = cancelFlag,
                        onLog = { usbManager.log(it) }
                    ) { sent, total, lbl ->
                        val frac = if (total > 0) 0.3f + 0.7f * (sent.toFloat() / total) else 0.5f
                        printProgress = PrintProgressUi(true, frac, lbl)
                    }
                    recordHistory("Nozzle Check", testOptions.copy(transport = TransportPreference.SHRIKE_WIFI), encoded.combinedPwgFile.length(), res)
                    return@launch
                }

                // Prefer Canon's built-in firmware nozzle check command on USB IVEC (prints exact Canon grid)
                if (printOptions.transport != TransportPreference.IPP_USB &&
                    printOptions.transport != TransportPreference.CLOUD_BRIDGE &&
                    usbReady &&
                    snap.supportsCanonIvec
                ) {
                    printProgress = PrintProgressUi(true, 0.5f, "Printing nozzle check...")
                    val hwRes = usbManager.runHardwareNozzleCheck()
                    if (hwRes.isSuccess) {
                        recordHistory("Nozzle Check", testOptions, 0L, hwRes)
                        return@launch
                    }
                    usbManager.log("Hardware nozzle check fallback: ${hwRes.exceptionOrNull()?.message}")
                }

                val effectiveDpi = DocumentPrintPipeline.resolveEncodeDpi(snap, testOptions)
                printProgress = PrintProgressUi(true, 0.3f, "Preparing test page...")
                encoded = DocumentPrintPipeline.encodeDiagnosticTestPage(this@MainActivity, testOptions, effectiveDpi)
                val res = usbManager.printPwgJobFile(
                    jobTitle = "G2770 Nozzle Check",
                    pwgFile = encoded.combinedPwgFile,
                    pageFiles = encoded.perPagePwgFiles,
                    options = testOptions,
                    cancelFlag = cancelFlag
                ) { sent, total, lbl ->
                    val frac = if (total > 0) 0.3f + 0.7f * (sent.toFloat() / total) else 0.5f
                    printProgress = PrintProgressUi(true, frac, lbl)
                }
                recordHistory("Nozzle Check", testOptions, encoded.combinedPwgFile.length(), res)
            } catch (t: Throwable) {
                recordHistory("Nozzle Check", testOptions, 0L, Result.failure(t))
            } finally {
                encoded?.cleanup()
                printProgress = PrintProgressUi(false)
                activeCancelFlag = null
            }
        }
    }

    private fun startPrintJob() {
        if (printProgress.active) return
        val cancelFlag = AtomicBoolean(false)
        activeCancelFlag = cancelFlag

        lifecycleScope.launch {
            if (imagePdfRebuildJob?.isActive == true) {
                imagePdfRebuildJob?.join()
            }
            val uri = selectedUri ?: run {
                activeCancelFlag = null
                return@launch
            }
            val doc = selectedDoc ?: run {
                activeCancelFlag = null
                return@launch
            }
            if (printOptions.transport == TransportPreference.CLOUD_BRIDGE) {
                try {
                    printProgress = PrintProgressUi(true, 0.35f, "Uploading to remote printer...")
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
                } catch (t: Throwable) {
                    recordHistory(doc.displayName, printOptions, 0L, Result.failure(t))
                } finally {
                    printProgress = PrintProgressUi(false)
                    activeCancelFlag = null
                }
                return@launch
            }

            printProgress = PrintProgressUi(true, 0.05f, "Preparing document...")
            var encoded: DocumentPrintPipeline.EncodedJobFiles? = null
            val powerLock = PrintPowerLock.acquire(this@MainActivity, "DirectPrint")
            try {
                val snap = if (usbManager.snapshot.value.usbAttached && usbManager.snapshot.value.permissionGranted && !usbManager.snapshot.value.probed) {
                    usbManager.probePrinter()
                } else {
                    usbManager.snapshot.value
                }
                val usbReady = snap.usbAttached && snap.permissionGranted
                val useShrikeWifi = when (printOptions.transport) {
                    TransportPreference.SHRIKE_WIFI -> true
                    TransportPreference.AUTO -> !usbReady && (shrikeBridge?.printerConnected == true || bridgeSettings.shrikeHost.isNotBlank())
                    else -> false
                }

                val targetShrike = if (useShrikeWifi) {
                    val targetHost = shrikeBridge?.host ?: bridgeSettings.shrikeHost.trim()
                    val probed = (if (targetHost.isNotBlank()) LanDiscovery.probeShrike(targetHost) else null)
                        ?: LanDiscovery.discoverShrikeBridge(this@MainActivity, preferredHost = targetHost)
                    if (probed == null) {
                        recordHistory(doc.displayName, printOptions.copy(transport = TransportPreference.SHRIKE_WIFI), 0L, Result.failure(IllegalStateException("Shrike-Fi not found on Wi-Fi")))
                        return@launch
                    }
                    shrikeBridge = probed
                    if (!probed.printerConnected) {
                        recordHistory(doc.displayName, printOptions.copy(transport = TransportPreference.SHRIKE_WIFI), 0L, Result.failure(IllegalStateException("Canon G2770 not detected on Shrike-Fi POWER port")))
                        return@launch
                    }
                    probed
                } else {
                    null
                }

                val effectiveDpi = if (targetShrike != null) 600 else DocumentPrintPipeline.resolveEncodeDpi(snap, printOptions)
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

                val res = if (targetShrike != null) {
                    ShrikeWifiClient.printPwgJob(
                        status = targetShrike,
                        jobTitle = doc.displayName,
                        pwgFile = encoded.combinedPwgFile,
                        pageFiles = encoded.perPagePwgFiles,
                        options = printOptions,
                        cancelFlag = cancelFlag,
                        onLog = { usbManager.log(it) }
                    ) { sent, total, lbl ->
                        val frac = if (total > 0) 0.35f + 0.65f * (sent.toFloat() / total) else 0.5f
                        printProgress = PrintProgressUi(true, frac, lbl)
                    }
                } else {
                    usbManager.printPwgJobFile(
                        jobTitle = doc.displayName,
                        pwgFile = encoded.combinedPwgFile,
                        pageFiles = encoded.perPagePwgFiles,
                        options = printOptions,
                        cancelFlag = cancelFlag
                    ) { sent, total, lbl ->
                        val frac = if (total > 0) 0.35f + 0.65f * (sent.toFloat() / total) else 0.5f
                        printProgress = PrintProgressUi(true, frac, lbl)
                    }
                }
                val usedTransport = if (targetShrike != null) TransportPreference.SHRIKE_WIFI else printOptions.transport
                recordHistory(doc.displayName, printOptions.copy(transport = usedTransport), encoded.combinedPwgFile.length(), res)
                if (res.isSuccess && doc.isPdf && printOptions.pageSet == PageSet.ODD) {
                    val oddPages = runCatching {
                        PageSelector.selectZeroBasedPages(doc.pageCount, printOptions.pageRanges, PageSet.ODD, PageOrder.NORMAL)
                    }.getOrDefault(emptyList())
                    val evenPages = runCatching {
                        PageSelector.selectZeroBasedPages(doc.pageCount, printOptions.pageRanges, PageSet.EVEN, PageOrder.REVERSE)
                    }.getOrDefault(emptyList())
                    if (evenPages.isNotEmpty()) {
                        duplexOddPageWarning = oddPages.size > evenPages.size
                        showDuplexDialog = true
                    } else {
                        printOptions = printOptions.copy(pageSet = PageSet.ALL, pageOrder = PageOrder.NORMAL)
                    }
                } else if (res.isSuccess && printOptions.pageSet == PageSet.EVEN) {
                    printOptions = printOptions.copy(pageSet = PageSet.ALL, pageOrder = PageOrder.NORMAL)
                }
            } catch (t: Throwable) {
                recordHistory(doc.displayName, printOptions, 0L, Result.failure(t))
            } finally {
                powerLock.close()
                encoded?.cleanup()
                printProgress = PrintProgressUi(false)
                activeCancelFlag = null
            }
        }
    }

    private fun recordHistory(title: String, opts: PrintOptions, bytes: Long, res: Result<String>) {
        val ok = res.isSuccess
        val detail = res.getOrElse { it.message ?: "Print failed" }
        statusMessage = if (ok) detail else "Error: $detail"
        val item = PrintJobHistoryItem(
            id = UUID.randomUUID().toString(),
            title = title,
            transportUsed = opts.transport.label,
            summary = "${opts.paperSize.label} · ${opts.colorMode.label} · ${opts.pageSet.label} · ×${opts.copies}",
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

    private fun triggerShrikeDiscovery(userInitiated: Boolean) {
        if (isScanningShrike) return
        val netInfo = LanDiscovery.inspectPhoneNetwork()
        phoneIp = netInfo.phoneIp
        if (netInfo.subnetPrefix == null && bridgeSettings.shrikeHost.isBlank()) {
            if (userInitiated) {
                shrikeNote = "Connect to Wi-Fi to search"
            }
            return
        }
        isScanningShrike = true
        shrikeNote = "Searching Wi-Fi for Shrike-Fi..."
        lifecycleScope.launch {
            try {
                val found = LanDiscovery.discoverShrikeBridge(
                    context = this@MainActivity,
                    preferredHost = bridgeSettings.shrikeHost.trim()
                )
                if (found != null) {
                    shrikeBridge = found
                    if (found.host != bridgeSettings.shrikeHost) {
                        saveSettings(bridgeSettings.copy(shrikeHost = found.host), showMessage = false)
                    }
                    shrikeNote = if (found.printerConnected) {
                        "Shrike-Fi ${found.host} · ${found.printerName} ready"
                    } else {
                        "Shrike-Fi ${found.host} online · waiting for printer on POWER port"
                    }
                } else {
                    shrikeBridge = null
                    shrikeNote = if (userInitiated) {
                        "No Shrike-Fi found on ${netInfo.subnetPrefix ?: "LAN"}"
                    } else {
                        null
                    }
                }
            } finally {
                isScanningShrike = false
            }
        }
    }

    private fun triggerLanScan(userInitiated: Boolean) {
        if (isScanningServer) return
        val netInfo = LanDiscovery.inspectPhoneNetwork()
        phoneIp = netInfo.phoneIp
        if (netInfo.subnetPrefix == null) {
            if (userInitiated) {
                lanDiscoveryNote = "Connect to Wi-Fi to search"
            }
            return
        }
        isScanningServer = true
        lanDiscoveryNote = "Scanning ${netInfo.subnetPrefix}.x..."
        lifecycleScope.launch {
            try {
                val found = LanDiscovery.scanForBridgeServer()
                if (found != null) {
                    if (userInitiated || (bridgeSettings.httpBaseUrl.isBlank() && bridgeSettings.wsUrl.isBlank())) {
                        val updated = bridgeSettings.copy(
                            wsUrl = found.wsUrl,
                            httpBaseUrl = found.httpUrl
                        )
                        saveSettings(updated, showMessage = false)
                    }
                    lanDiscoveryNote = "Server: ${found.host}:8080"
                } else {
                    lanDiscoveryNote = if (userInitiated) {
                        "No server found on ${netInfo.subnetPrefix}.x"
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
        val rawTheme = prefs.getString("theme_mode", AppThemeMode.SYSTEM.name).orEmpty()
        themeMode = runCatching { AppThemeMode.valueOf(rawTheme) }.getOrDefault(AppThemeMode.SYSTEM)
        val hasCustomUrls = prefs.getBoolean("user_configured_urls", false)
        val rawWs = if (hasCustomUrls) prefs.getString("ws_url", "").orEmpty() else ""
        val rawHttp = if (hasCustomUrls) prefs.getString("http_url", "").orEmpty() else ""
        bridgeSettings = BridgeSettingsUi(
            shrikeHost = prefs.getString("shrike_host", "") ?: "",
            wsUrl = rawWs,
            deviceId = prefs.getString("device_id", "printer-1") ?: "printer-1",
            deviceToken = prefs.getString("device_token", "") ?: "",
            httpBaseUrl = rawHttp,
            httpUsername = prefs.getString("http_user", "admin") ?: "admin",
            httpPassword = prefs.getString("http_pass", "") ?: ""
        )
    }

    private fun saveSettings(newSettings: BridgeSettingsUi, showMessage: Boolean) {
        bridgeSettings = newSettings
        prefs.edit()
            .putBoolean("user_configured_urls", true)
            .putString("shrike_host", newSettings.shrikeHost.trim())
            .putString("ws_url", newSettings.wsUrl.trim())
            .putString("device_id", newSettings.deviceId.trim())
            .putString("device_token", newSettings.deviceToken.trim())
            .putString("http_url", newSettings.httpBaseUrl.trim())
            .putString("http_user", newSettings.httpUsername.trim())
            .putString("http_pass", newSettings.httpPassword)
            .apply()
        if (showMessage) {
            statusMessage = "Settings saved"
        }
    }
}
