package com.canonbridge.g2770.ui

import android.graphics.Bitmap
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ChevronLeft
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.Print
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.UploadFile
import androidx.compose.material.icons.filled.Usb
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.canonbridge.g2770.bridge.LanDiscovery
import com.canonbridge.g2770.engine.PageSelector
import com.canonbridge.g2770.model.AppThemeMode
import com.canonbridge.g2770.model.ColorMode
import com.canonbridge.g2770.model.MediaType
import com.canonbridge.g2770.model.PageOrder
import com.canonbridge.g2770.model.PageSet
import com.canonbridge.g2770.model.PaperSize
import com.canonbridge.g2770.model.PrintJobHistoryItem
import com.canonbridge.g2770.model.PrintOptions
import com.canonbridge.g2770.model.PrinterSnapshot
import com.canonbridge.g2770.model.TransportPreference
import com.canonbridge.g2770.render.DocumentPrintPipeline
import java.text.DateFormat
import java.util.Date

@Immutable
private data class AppPalette(
    val canvasBg: Color,
    val cardBg: Color,
    val subPanelBg: Color,
    val trackFill: Color,
    val segmentedThumb: Color,
    val divider: Color,
    val inputBorder: Color,
    val textPrimary: Color,
    val textSecondary: Color,
    val blue: Color,
    val blueTint: Color,
    val green: Color,
    val greenTint: Color,
    val greenText: Color,
    val orange: Color,
    val orangeTint: Color,
    val red: Color,
    val redTint: Color,
    val blackInk: Color
)

private val LightPalette = AppPalette(
    canvasBg = Color(0xFFF2F2F7),
    cardBg = Color(0xFFFFFFFF),
    subPanelBg = Color(0xFFF9F9FB),
    trackFill = Color(0xFFE5E5EA),
    segmentedThumb = Color(0xFFFFFFFF),
    divider = Color(0xFFE5E5EA),
    inputBorder = Color(0xFFC7C7CC),
    textPrimary = Color(0xFF1C1C1E),
    textSecondary = Color(0xFF6C6C70),
    blue = Color(0xFF007AFF),
    blueTint = Color(0xFFEBF4FF),
    green = Color(0xFF34C759),
    greenTint = Color(0xFFEAF9EE),
    greenText = Color(0xFF1E7E34),
    orange = Color(0xFFFF9500),
    orangeTint = Color(0xFFFFF4E5),
    red = Color(0xFFFF3B30),
    redTint = Color(0xFFFFECEB),
    blackInk = Color(0xFF1C1C1E)
)

private val DarkPalette = AppPalette(
    canvasBg = Color(0xFF000000),
    cardBg = Color(0xFF1C1C1E),
    subPanelBg = Color(0xFF262629),
    trackFill = Color(0xFF2C2C2E),
    segmentedThumb = Color(0xFF3A3A3C),
    divider = Color(0xFF38383A),
    inputBorder = Color(0xFF48484A),
    textPrimary = Color(0xFFFFFFFF),
    textSecondary = Color(0xFF98989D),
    blue = Color(0xFF0A84FF),
    blueTint = Color(0xFF0D2847),
    green = Color(0xFF30D158),
    greenTint = Color(0xFF0C2E17),
    greenText = Color(0xFF30D158),
    orange = Color(0xFFFF9F0A),
    orangeTint = Color(0xFF3A2404),
    red = Color(0xFFFF453A),
    redTint = Color(0xFF3B110F),
    blackInk = Color(0xFFE5E5EA)
)

private val LocalAppPalette = staticCompositionLocalOf { LightPalette }
private val TabularNumStyle = TextStyle(fontFeatureSettings = "tnum")

data class PrintProgressUi(
    val active: Boolean = false,
    val progress: Float = 0f,
    val label: String = ""
)

data class BridgeSettingsUi(
    val shrikeHost: String = "",
    val wsUrl: String = "",
    val deviceId: String = "printer-1",
    val deviceToken: String = "",
    val httpBaseUrl: String = "",
    val httpUsername: String = "admin",
    val httpPassword: String = ""
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CanonBridgeAppScreen(
    printer: PrinterSnapshot,
    selectedDoc: DocumentPrintPipeline.DocumentMetadata?,
    previewBitmap: Bitmap?,
    previewPageIndex: Int,
    options: PrintOptions,
    printProgress: PrintProgressUi,
    lastStatusMessage: String?,
    resumePageRange: String?,
    needsPrinterReset: Boolean,
    selectedTab: Int,
    onSelectTab: (Int) -> Unit,
    themeMode: AppThemeMode,
    isDarkTheme: Boolean,
    onThemeModeChange: (AppThemeMode) -> Unit,
    showDuplexStep2Dialog: Boolean,
    duplexOddPageWarning: Boolean,
    jobs: List<PrintJobHistoryItem>,
    logs: List<String>,
    bridgeRunning: Boolean,
    bridgeStatusText: String,
    bridgeSettings: BridgeSettingsUi,
    phoneIp: String?,
    isScanningServer: Boolean,
    lanDiscoveryNote: String?,
    shrikeBridge: LanDiscovery.ShrikeBridgeStatus?,
    isScanningShrike: Boolean,
    shrikeNote: String?,
    batteryUnrestricted: Boolean,
    onPickFile: () -> Unit,
    onPickPhotos: () -> Unit,
    onGrantUsbPermission: () -> Unit,
    onRefreshPrinter: () -> Unit,
    onResetPrinterConnection: () -> Unit,
    onPrintTestPage: () -> Unit,
    onPreviewPageChange: (Int) -> Unit,
    onOptionsChange: (PrintOptions) -> Unit,
    onStartPrint: () -> Unit,
    onResumePrint: (String) -> Unit,
    onCancelPrint: () -> Unit,
    onDismissStatus: () -> Unit,
    onDismissDuplexDialog: () -> Unit,
    onConfirmEvenStep: () -> Unit,
    onSaveBridgeSettings: (BridgeSettingsUi) -> Unit,
    onToggleBridgeService: (Boolean) -> Unit,
    onScanForServer: () -> Unit,
    onScanForShrike: () -> Unit,
    onResetShrikePrinter: () -> Unit,
    onOpenSystemPrintSettings: () -> Unit,
    onRequestBatteryExemption: () -> Unit
) {
    val palette = if (isDarkTheme) DarkPalette else LightPalette
    val colorScheme = if (isDarkTheme) {
        darkColorScheme(
            primary = palette.blue,
            onPrimary = Color.White,
            background = palette.canvasBg,
            surface = palette.cardBg,
            surfaceVariant = palette.trackFill,
            onBackground = palette.textPrimary,
            onSurface = palette.textPrimary,
            outline = palette.inputBorder
        )
    } else {
        lightColorScheme(
            primary = palette.blue,
            onPrimary = Color.White,
            background = palette.canvasBg,
            surface = palette.cardBg,
            surfaceVariant = palette.trackFill,
            onBackground = palette.textPrimary,
            onSurface = palette.textPrimary,
            outline = palette.inputBorder
        )
    }
    val typography = remember(palette) {
        Typography(
            titleLarge = TextStyle(fontSize = 19.sp, fontWeight = FontWeight.SemiBold, color = palette.textPrimary),
            titleMedium = TextStyle(fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = palette.textPrimary),
            bodyLarge = TextStyle(fontSize = 16.sp, fontWeight = FontWeight.Normal, color = palette.textPrimary),
            bodyMedium = TextStyle(fontSize = 14.sp, fontWeight = FontWeight.Normal, color = palette.textSecondary),
            labelMedium = TextStyle(fontSize = 12.sp, fontWeight = FontWeight.Medium, color = palette.textSecondary)
        )
    }

    CompositionLocalProvider(LocalAppPalette provides palette) {
        MaterialTheme(colorScheme = colorScheme, typography = typography) {
            var overflowExpanded by remember { mutableStateOf(false) }
            var setupDraft by remember { mutableStateOf(bridgeSettings) }
            var lastSyncedKeys by remember {
                mutableStateOf(Triple(bridgeSettings.shrikeHost, bridgeSettings.httpBaseUrl, bridgeSettings.wsUrl))
            }

            LaunchedEffect(bridgeSettings) {
                val incoming = Triple(bridgeSettings.shrikeHost, bridgeSettings.httpBaseUrl, bridgeSettings.wsUrl)
                if (incoming != lastSyncedKeys) {
                    setupDraft = setupDraft.copy(
                        shrikeHost = bridgeSettings.shrikeHost,
                        httpBaseUrl = bridgeSettings.httpBaseUrl,
                        wsUrl = bridgeSettings.wsUrl
                    )
                    lastSyncedKeys = incoming
                }
            }

            val usbReady = printer.usbAttached && printer.permissionGranted
            val shrikeReady = shrikeBridge?.printerConnected == true
            val anyReady = usbReady || shrikeReady
            val dotColor = when {
                usbReady && !printer.paperEmpty && !printer.portError -> palette.green
                !usbReady && shrikeReady && shrikeBridge?.paperEmpty == false && !shrikeBridge.portError -> palette.green
                printer.usbAttached || shrikeBridge != null -> palette.orange
                else -> palette.textSecondary
            }

            Scaffold(
                containerColor = palette.canvasBg,
                topBar = {
                    Surface(color = palette.cardBg, shadowElevation = 0.dp) {
                        Column {
                            TopAppBar(
                                title = {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Box(
                                            modifier = Modifier
                                                .size(9.dp)
                                                .clip(CircleShape)
                                                .background(dotColor)
                                        )
                                        Spacer(Modifier.width(10.dp))
                                        Text(
                                            "Canon G2770",
                                            fontWeight = FontWeight.SemiBold,
                                            fontSize = 19.sp,
                                            color = palette.textPrimary,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                },
                                colors = TopAppBarDefaults.topAppBarColors(containerColor = palette.cardBg),
                                actions = {
                                    IconButton(onClick = onRefreshPrinter) {
                                        Icon(
                                            Icons.Default.Refresh,
                                            contentDescription = "Refresh printer",
                                            tint = palette.blue
                                        )
                                    }
                                    Box {
                                        IconButton(onClick = { overflowExpanded = true }) {
                                            Icon(
                                                Icons.Default.MoreVert,
                                                contentDescription = "Actions",
                                                tint = palette.textSecondary
                                            )
                                        }
                                        DropdownMenu(
                                            expanded = overflowExpanded,
                                            onDismissRequest = { overflowExpanded = false },
                                            modifier = Modifier.background(palette.cardBg)
                                        ) {
                                            DropdownMenuItem(
                                                text = { Text("Nozzle Check", color = palette.textPrimary) },
                                                enabled = anyReady && !printProgress.active,
                                                onClick = {
                                                    overflowExpanded = false
                                                    onPrintTestPage()
                                                }
                                            )
                                            DropdownMenuItem(
                                                text = { Text("Reset Connection", color = palette.textPrimary) },
                                                enabled = (usbReady || shrikeBridge != null) && !printProgress.active,
                                                onClick = {
                                                    overflowExpanded = false
                                                    onResetPrinterConnection()
                                                }
                                            )
                                        }
                                    }
                                }
                            )
                            HorizontalDivider(thickness = 0.5.dp, color = palette.divider)
                        }
                    }
                },
                bottomBar = {
                    AppleBottomBar(
                        selectedTab = selectedTab,
                        onSelectTab = onSelectTab
                    )
                }
            ) { innerPadding ->
                Column(
                    modifier = Modifier
                        .padding(innerPadding)
                        .fillMaxSize()
                ) {
                    GlobalActivityBanner(
                        printProgress = printProgress,
                        lastStatusMessage = lastStatusMessage,
                        resumePageRange = resumePageRange,
                        needsPrinterReset = needsPrinterReset,
                        onResumePrint = onResumePrint,
                        onResetPrinterConnection = onResetPrinterConnection,
                        onCancelPrint = onCancelPrint,
                        onDismissStatus = onDismissStatus
                    )

                    when (selectedTab) {
                        0 -> PrintTab(
                            printer = printer,
                            shrikeBridge = shrikeBridge,
                            isScanningShrike = isScanningShrike,
                            selectedDoc = selectedDoc,
                            previewBitmap = previewBitmap,
                            previewPageIndex = previewPageIndex,
                            options = options,
                            busy = printProgress.active,
                            hasRemoteServer = bridgeSettings.httpBaseUrl.isNotBlank(),
                            onGrantPermission = onGrantUsbPermission,
                            onScanShrike = onScanForShrike,
                            onTestPage = onPrintTestPage,
                            onPickFile = onPickFile,
                            onPickPhotos = onPickPhotos,
                            onPreviewPageChange = onPreviewPageChange,
                            onOptionsChange = onOptionsChange,
                            onStartPrint = onStartPrint
                        )
                        1 -> HistoryTab(jobs = jobs, logs = logs)
                        2 -> SetupTab(
                            printer = printer,
                            shrikeBridge = shrikeBridge,
                            isScanningShrike = isScanningShrike,
                            shrikeNote = shrikeNote,
                            options = options,
                            themeMode = themeMode,
                            onThemeModeChange = onThemeModeChange,
                            draft = setupDraft,
                            onDraftChange = { setupDraft = it },
                            bridgeRunning = bridgeRunning,
                            bridgeStatusText = bridgeStatusText,
                            phoneIp = phoneIp,
                            isScanningServer = isScanningServer,
                            lanDiscoveryNote = lanDiscoveryNote,
                            onOptionsChange = onOptionsChange,
                            onResetPrinterConnection = onResetPrinterConnection,
                            onSaveSettings = onSaveBridgeSettings,
                            onToggleBridge = onToggleBridgeService,
                            onScanForServer = onScanForServer,
                            onScanForShrike = onScanForShrike,
                            onResetShrikePrinter = onResetShrikePrinter,
                            onOpenPrintSettings = onOpenSystemPrintSettings,
                            batteryUnrestricted = batteryUnrestricted,
                            onRequestBatteryExemption = onRequestBatteryExemption
                        )
                    }
                }

                if (showDuplexStep2Dialog) {
                    AlertDialog(
                        onDismissRequest = onDismissDuplexDialog,
                        containerColor = palette.cardBg,
                        title = {
                            Text(
                                "Print Back Sides",
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 18.sp,
                                color = palette.textPrimary
                            )
                        },
                        text = {
                            Column(
                                modifier = Modifier.verticalScroll(rememberScrollState()),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Text(
                                    "1. Remove the stack from the output tray (Page 1 is on top).\n" +
                                        "2. Flip it over (blank side facing you, Page 1 sheet in front) into the rear tray.\n" +
                                        "3. Tap Print for Even pages (2 → 4 → ...).",
                                    color = palette.textPrimary,
                                    fontSize = 15.sp,
                                    lineHeight = 22.sp
                                )
                                if (duplexOddPageWarning) {
                                    Surface(color = palette.orangeTint, shape = RoundedCornerShape(10.dp)) {
                                        Text(
                                            "Odd page count: set aside the bottom single-sided sheet before loading backs.",
                                            fontSize = 13.sp,
                                            color = palette.textPrimary,
                                            modifier = Modifier.padding(10.dp),
                                            lineHeight = 18.sp
                                        )
                                    }
                                }
                            }
                        },
                        confirmButton = {
                            Button(
                                onClick = onConfirmEvenStep,
                                shape = RoundedCornerShape(12.dp),
                                colors = ButtonDefaults.buttonColors(containerColor = palette.blue, contentColor = Color.White)
                            ) {
                                Text("Print", fontWeight = FontWeight.SemiBold)
                            }
                        },
                        dismissButton = {
                            TextButton(onClick = onDismissDuplexDialog) {
                                Text("Cancel", color = palette.textSecondary)
                            }
                        }
                    )
                }
            }
        }
    }
}

@Composable
private fun AppleBottomBar(
    selectedTab: Int,
    onSelectTab: (Int) -> Unit
) {
    val palette = LocalAppPalette.current
    Surface(color = palette.cardBg) {
        Column(modifier = Modifier.navigationBarsPadding()) {
            HorizontalDivider(thickness = 0.5.dp, color = palette.divider)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(58.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                AppleTabItem(
                    selected = selectedTab == 0,
                    icon = Icons.Default.Print,
                    label = "Print",
                    onClick = { onSelectTab(0) },
                    modifier = Modifier.weight(1f)
                )
                AppleTabItem(
                    selected = selectedTab == 1,
                    icon = Icons.AutoMirrored.Filled.List,
                    label = "History",
                    onClick = { onSelectTab(1) },
                    modifier = Modifier.weight(1f)
                )
                AppleTabItem(
                    selected = selectedTab == 2,
                    icon = Icons.Default.Settings,
                    label = "Setup",
                    onClick = { onSelectTab(2) },
                    modifier = Modifier.weight(1f)
                )
            }
        }
    }
}

@Composable
private fun AppleTabItem(
    selected: Boolean,
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = LocalAppPalette.current
    val tint = if (selected) palette.blue else palette.textSecondary
    Column(
        modifier = modifier
            .fillMaxHeight()
            .clickable(onClick = onClick),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Icon(icon, contentDescription = label, tint = tint, modifier = Modifier.size(22.dp))
        Spacer(Modifier.height(2.dp))
        Text(
            label,
            fontSize = 11.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            color = tint,
            maxLines = 1
        )
    }
}

@Composable
private fun GlobalActivityBanner(
    printProgress: PrintProgressUi,
    lastStatusMessage: String?,
    resumePageRange: String?,
    needsPrinterReset: Boolean,
    onResumePrint: (String) -> Unit,
    onResetPrinterConnection: () -> Unit,
    onCancelPrint: () -> Unit,
    onDismissStatus: () -> Unit
) {
    val palette = LocalAppPalette.current
    if (printProgress.active) {
        Card(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp),
            colors = CardDefaults.cardColors(containerColor = palette.cardBg),
            shape = RoundedCornerShape(14.dp),
            border = BorderStroke(1.dp, palette.blue),
            elevation = CardDefaults.cardElevation(defaultElevation = 0.dp)
        ) {
            Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        printProgress.label,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = palette.blue,
                        modifier = Modifier.weight(1f),
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(Modifier.width(8.dp))
                    TextButton(
                        onClick = onCancelPrint,
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
                    ) {
                        Text("Stop", color = palette.red, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                    }
                }
                Spacer(Modifier.height(6.dp))
                LinearProgressIndicator(
                    progress = { printProgress.progress.coerceIn(0f, 1f) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(5.dp)
                        .clip(RoundedCornerShape(3.dp)),
                    color = palette.blue,
                    trackColor = palette.trackFill
                )
            }
        }
    } else if (!lastStatusMessage.isNullOrBlank()) {
        val isErr = lastStatusMessage.startsWith("Error", ignoreCase = true) ||
            lastStatusMessage.startsWith("Failed", ignoreCase = true) ||
            lastStatusMessage.startsWith("Could not", ignoreCase = true) ||
            lastStatusMessage.startsWith("Stopped", ignoreCase = true)
        val isDone = lastStatusMessage.startsWith("Printed", ignoreCase = true)
        val bg = when {
            isErr -> palette.redTint
            isDone -> palette.greenTint
            else -> palette.blueTint
        }
        val fg = when {
            isErr -> palette.red
            isDone -> palette.greenText
            else -> palette.textPrimary
        }
        Surface(
            color = bg,
            shape = RoundedCornerShape(12.dp),
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 6.dp)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 14.dp, end = 6.dp, top = 8.dp, bottom = 8.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        lastStatusMessage,
                        fontSize = 13.sp,
                        color = fg,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.weight(1f)
                    )
                    IconButton(onClick = onDismissStatus, modifier = Modifier.size(30.dp)) {
                        Icon(
                            Icons.Default.Close,
                            contentDescription = "Dismiss",
                            tint = palette.textSecondary,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }
                if (resumePageRange != null || needsPrinterReset) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 6.dp, end = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        if (resumePageRange != null) {
                            Button(
                                onClick = { onResumePrint(resumePageRange) },
                                shape = RoundedCornerShape(8.dp),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = palette.blue,
                                    contentColor = Color.White
                                ),
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                                modifier = Modifier.defaultMinSize(minHeight = 32.dp)
                            ) {
                                Text(
                                    "Resume P.$resumePageRange",
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                        }
                        if (needsPrinterReset) {
                            OutlinedButton(
                                onClick = onResetPrinterConnection,
                                shape = RoundedCornerShape(8.dp),
                                border = BorderStroke(1.dp, fg.copy(alpha = 0.4f)),
                                colors = ButtonDefaults.outlinedButtonColors(contentColor = fg),
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                                modifier = Modifier.defaultMinSize(minHeight = 32.dp)
                            ) {
                                Text(
                                    "Reset Printer",
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PrinterStatusCard(
    printer: PrinterSnapshot,
    shrikeBridge: LanDiscovery.ShrikeBridgeStatus?,
    isScanningShrike: Boolean,
    onGrantPermission: () -> Unit,
    onScanShrike: () -> Unit,
    onTestPage: () -> Unit,
    busy: Boolean
) {
    val palette = LocalAppPalette.current
    val needsPerm = printer.usbAttached && !printer.permissionGranted
    val usbReady = printer.usbAttached && printer.permissionGranted
    val usbError = usbReady && (printer.paperEmpty || printer.portError)
    val shrikeOnline = shrikeBridge != null
    val shrikeReady = shrikeBridge?.printerConnected == true
    val shrikeError = shrikeReady && (shrikeBridge?.paperEmpty == true || shrikeBridge?.portError == true)

    val useShrikeDisplay = !printer.usbAttached && shrikeOnline
    val isReady = if (useShrikeDisplay) (shrikeReady && !shrikeError) else (usbReady && !usbError)
    val hasError = if (useShrikeDisplay) shrikeError else usbError

    val badgeBg = when {
        !printer.usbAttached && !shrikeOnline -> palette.trackFill
        needsPerm || (useShrikeDisplay && !shrikeReady) -> palette.orangeTint
        hasError -> palette.redTint
        else -> palette.greenTint
    }
    val badgeFg = when {
        !printer.usbAttached && !shrikeOnline -> palette.textSecondary
        needsPerm || (useShrikeDisplay && !shrikeReady) -> palette.orange
        hasError -> palette.red
        else -> palette.green
    }
    val friendlyReason = humanizeStateReasons(printer.stateReasons)

    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = palette.cardBg),
        shape = RoundedCornerShape(16.dp),
        border = if (needsPerm) BorderStroke(1.5.dp, palette.blue) else BorderStroke(0.5.dp, palette.divider),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp)
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(38.dp)
                        .clip(CircleShape)
                        .background(badgeBg),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = when {
                            isReady -> Icons.Default.CheckCircle
                            useShrikeDisplay -> Icons.Default.Wifi
                            else -> Icons.Default.Usb
                        },
                        contentDescription = null,
                        tint = badgeFg,
                        modifier = Modifier.size(21.dp)
                    )
                }
                Spacer(Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = when {
                            printer.usbAttached -> when {
                                printer.paperEmpty -> "Paper Tray Empty"
                                printer.portError -> "Printer Needs Attention"
                                else -> printer.deviceName.ifBlank { "Canon PIXMA G2770" }
                            }
                            shrikeReady -> when {
                                shrikeBridge?.paperEmpty == true -> "Paper Tray Empty"
                                shrikeBridge?.portError == true -> "Printer Needs Attention"
                                else -> shrikeBridge?.printerName ?: "Canon PIXMA G2770"
                            }
                            shrikeOnline -> "Shrike-Fi Online (${shrikeBridge?.host})"
                            else -> "Printer Not Connected"
                        },
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 16.sp,
                        color = palette.textPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = when {
                            needsPerm && printer.permissionDenied -> "USB permission denied"
                            needsPerm -> "USB permission required"
                            usbReady && friendlyReason.isNotBlank() -> friendlyReason
                            usbReady -> "Ready via USB-C"
                            shrikeReady -> "Ready via Shrike-Fi (${shrikeBridge?.host})"
                            shrikeOnline -> "Plug G2770 into Shrike-Fi POWER port"
                            isScanningShrike -> "Searching Wi-Fi for Shrike-Fi..."
                            else -> "Connect USB-C or Shrike-Fi Wi-Fi"
                        },
                        fontSize = 13.sp,
                        color = if ((needsPerm && printer.permissionDenied) || (shrikeOnline && !shrikeReady)) palette.orange else palette.textSecondary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            if (needsPerm || isReady || !printer.usbAttached) {
                Spacer(Modifier.height(10.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = when {
                            needsPerm -> "USB permission required to print"
                            isReady -> "Canon ROM hardware self-test"
                            isScanningShrike -> "Scanning subnet for Shrike-Fi"
                            else -> "Search Wi-Fi for Shrike-Fi bridge"
                        },
                        fontSize = 12.sp,
                        color = palette.textSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    Spacer(Modifier.width(10.dp))
                    when {
                        needsPerm -> {
                            Button(
                                onClick = onGrantPermission,
                                shape = RoundedCornerShape(20.dp),
                                colors = ButtonDefaults.buttonColors(containerColor = palette.blue, contentColor = Color.White),
                                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp)
                            ) {
                                Text(
                                    if (printer.permissionDenied) "Retry" else "Allow",
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                        }
                        isReady -> {
                            OutlinedButton(
                                onClick = onTestPage,
                                enabled = !busy,
                                shape = RoundedCornerShape(20.dp),
                                border = BorderStroke(1.dp, palette.blue.copy(alpha = 0.45f)),
                                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp)
                            ) {
                                Text("Nozzle Check", fontSize = 13.sp, color = palette.blue, fontWeight = FontWeight.SemiBold)
                            }
                        }
                        !printer.usbAttached -> {
                            OutlinedButton(
                                onClick = onScanShrike,
                                enabled = !busy && !isScanningShrike,
                                shape = RoundedCornerShape(20.dp),
                                border = BorderStroke(1.dp, palette.blue.copy(alpha = 0.45f)),
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                            ) {
                                Text(
                                    if (isScanningShrike) "Scanning" else "Find Wi-Fi",
                                    fontSize = 13.sp,
                                    color = palette.blue,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                        }
                    }
                }
            }

            if (printer.markerNames.isNotEmpty() && printer.markerLevels.size == printer.markerNames.size) {
                Spacer(Modifier.height(12.dp))
                HorizontalDivider(thickness = 0.5.dp, color = palette.divider)
                Spacer(Modifier.height(10.dp))
                val pairs = printer.markerNames.zip(printer.markerLevels).take(6)
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    pairs.chunked(4).forEach { rowItems ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            rowItems.forEach { (name, rawLvl) ->
                                val shortName = friendlyMarkerName(name)
                                val label = when {
                                    rawLvl >= 0 -> "$shortName ${rawLvl.coerceIn(0, 100)}%"
                                    rawLvl == -3 -> "$shortName OK"
                                    else -> "$shortName --"
                                }
                                val frac = when {
                                    rawLvl >= 0 -> rawLvl.coerceIn(0, 100) / 100f
                                    rawLvl == -3 -> 1f
                                    else -> 0f
                                }
                                val barColor = when {
                                    name.contains("cyan", true) -> Color(0xFF00B4D8)
                                    name.contains("magenta", true) -> Color(0xFFD946EF)
                                    name.contains("yellow", true) -> Color(0xFFEAB308)
                                    name.contains("black", true) || name.contains("bk", true) -> palette.blackInk
                                    else -> palette.blue
                                }
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        label,
                                        fontSize = 11.sp,
                                        color = palette.textSecondary,
                                        fontWeight = FontWeight.Medium,
                                        style = TabularNumStyle,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Spacer(Modifier.height(4.dp))
                                    LinearProgressIndicator(
                                        progress = { frac },
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(5.dp)
                                            .clip(RoundedCornerShape(3.dp)),
                                        color = barColor,
                                        trackColor = palette.trackFill
                                    )
                                }
                            }
                            repeat(4 - rowItems.size) {
                                Spacer(Modifier.weight(1f))
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PrintTab(
    printer: PrinterSnapshot,
    shrikeBridge: LanDiscovery.ShrikeBridgeStatus?,
    isScanningShrike: Boolean,
    selectedDoc: DocumentPrintPipeline.DocumentMetadata?,
    previewBitmap: Bitmap?,
    previewPageIndex: Int,
    options: PrintOptions,
    busy: Boolean,
    hasRemoteServer: Boolean,
    onGrantPermission: () -> Unit,
    onScanShrike: () -> Unit,
    onTestPage: () -> Unit,
    onPickFile: () -> Unit,
    onPickPhotos: () -> Unit,
    onPreviewPageChange: (Int) -> Unit,
    onOptionsChange: (PrintOptions) -> Unit,
    onStartPrint: () -> Unit
) {
    val palette = LocalAppPalette.current
    var showMoreOptions by remember { mutableStateOf(false) }
    val highlightPicker = selectedDoc == null

    val rangeError = remember(options.pageRanges, selectedDoc?.pageCount) {
        if (options.pageRanges.isBlank()) {
            null
        } else {
            val total = selectedDoc?.pageCount ?: 999
            runCatching {
                val parsed = PageSelector.selectZeroBasedPages(total, options.pageRanges, options.pageSet, options.pageOrder)
                if (selectedDoc != null && parsed.isEmpty()) "No matching pages" else null
            }.getOrElse { it.message ?: "Invalid range" }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .imePadding()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        PrinterStatusCard(
            printer = printer,
            shrikeBridge = shrikeBridge,
            isScanningShrike = isScanningShrike,
            onGrantPermission = onGrantPermission,
            onScanShrike = onScanShrike,
            onTestPage = onTestPage,
            busy = busy
        )

        // Document Selector & Preview Card
        Card(
            colors = CardDefaults.cardColors(containerColor = palette.cardBg),
            shape = RoundedCornerShape(16.dp),
            border = if (highlightPicker) BorderStroke(1.5.dp, palette.blue) else BorderStroke(0.5.dp, palette.divider),
            elevation = CardDefaults.cardElevation(defaultElevation = 0.dp)
        ) {
            Column(modifier = Modifier.padding(14.dp)) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(if (highlightPicker) palette.blueTint else palette.canvasBg)
                        .clickable(enabled = !busy, onClick = onPickFile)
                        .padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .size(40.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(palette.blue),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = if (selectedDoc == null) Icons.Default.UploadFile else Icons.Default.Description,
                            contentDescription = null,
                            tint = Color.White,
                            modifier = Modifier.size(21.dp)
                        )
                    }
                    Spacer(Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = selectedDoc?.displayName ?: "Select PDF or Photos",
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 16.sp,
                            color = if (highlightPicker) palette.blue else palette.textPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        val sub = if (selectedDoc != null) {
                            val selectedCount = runCatching {
                                PageSelector.selectZeroBasedPages(
                                    selectedDoc.pageCount,
                                    options.pageRanges,
                                    options.pageSet,
                                    options.pageOrder
                                ).size
                            }.getOrDefault(0)
                            if (selectedDoc.isPdf) {
                                if (selectedCount == selectedDoc.pageCount) {
                                    "${selectedDoc.pageCount} pages · PDF"
                                } else {
                                    "$selectedCount of ${selectedDoc.pageCount} pages · PDF"
                                }
                            } else {
                                "Image"
                            }
                        } else {
                            "PDFs or multiple photos (auto-converted to PDF)"
                        }
                        Text(sub, fontSize = 13.sp, color = palette.textSecondary, style = TabularNumStyle)
                    }
                    Icon(Icons.Default.ChevronRight, contentDescription = null, tint = palette.textSecondary)
                }

                Spacer(Modifier.height(10.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(
                        onClick = onPickPhotos,
                        enabled = !busy,
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, palette.blue.copy(alpha = 0.45f)),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.PhotoLibrary,
                            contentDescription = null,
                            tint = palette.blue,
                            modifier = Modifier.size(17.dp)
                        )
                        Spacer(Modifier.width(6.dp))
                        Text("Photos", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = palette.blue)
                    }
                    OutlinedButton(
                        onClick = onPickFile,
                        enabled = !busy,
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, palette.blue.copy(alpha = 0.45f)),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.UploadFile,
                            contentDescription = null,
                            tint = palette.blue,
                            modifier = Modifier.size(17.dp)
                        )
                        Spacer(Modifier.width(6.dp))
                        Text("PDF / File", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = palette.blue)
                    }
                }

                if (previewBitmap != null) {
                    Spacer(Modifier.height(12.dp))
                    val ratio = (previewBitmap.width.toFloat() / previewBitmap.height.coerceAtLeast(1).toFloat())
                        .coerceIn(0.45f, 2.2f)
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(220.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(palette.canvasBg)
                            .padding(12.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Surface(
                            color = Color.White,
                            shadowElevation = 3.dp,
                            shape = RoundedCornerShape(4.dp),
                            modifier = Modifier
                                .fillMaxHeight()
                                .aspectRatio(ratio, matchHeightConstraintsFirst = true)
                        ) {
                            Image(
                                bitmap = previewBitmap.asImageBitmap(),
                                contentDescription = "Document preview",
                                modifier = Modifier.fillMaxSize(),
                                contentScale = ContentScale.Fit
                            )
                        }
                    }
                    if (selectedDoc != null && selectedDoc.pageCount > 1) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            OutlinedButton(
                                onClick = { onPreviewPageChange((previewPageIndex - 1).coerceAtLeast(0)) },
                                enabled = previewPageIndex > 0,
                                shape = RoundedCornerShape(18.dp),
                                border = BorderStroke(1.dp, palette.inputBorder),
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp)
                            ) {
                                Icon(Icons.Default.ChevronLeft, contentDescription = "Previous", modifier = Modifier.size(18.dp))
                                Text("Prev", fontSize = 13.sp)
                            }
                            Text(
                                "${previewPageIndex + 1} / ${selectedDoc.pageCount}",
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Medium,
                                color = palette.textPrimary,
                                style = TabularNumStyle,
                                textAlign = TextAlign.Center,
                                modifier = Modifier
                                    .weight(1f)
                                    .padding(horizontal = 8.dp)
                            )
                            OutlinedButton(
                                onClick = { onPreviewPageChange((previewPageIndex + 1).coerceAtMost(selectedDoc.pageCount - 1)) },
                                enabled = previewPageIndex < selectedDoc.pageCount - 1,
                                shape = RoundedCornerShape(18.dp),
                                border = BorderStroke(1.dp, palette.inputBorder),
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp)
                            ) {
                                Text("Next", fontSize = 13.sp)
                                Icon(Icons.Default.ChevronRight, contentDescription = "Next", modifier = Modifier.size(18.dp))
                            }
                        }
                    }
                }
            }
        }

        // Apple Grouped Print Options
        Card(
            colors = CardDefaults.cardColors(containerColor = palette.cardBg),
            shape = RoundedCornerShape(16.dp),
            border = BorderStroke(0.5.dp, palette.divider),
            elevation = CardDefaults.cardElevation(defaultElevation = 0.dp)
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Color", fontSize = 16.sp, fontWeight = FontWeight.Medium, color = palette.textPrimary)
                    AppleSegmentedControl(
                        items = ColorMode.values().toList(),
                        selected = options.colorMode,
                        label = { it.label },
                        onSelect = { onOptionsChange(options.copy(colorMode = it)) }
                    )
                }

                HorizontalDivider(modifier = Modifier.padding(start = 16.dp), thickness = 0.5.dp, color = palette.divider)

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Copies", fontSize = 16.sp, fontWeight = FontWeight.Medium, color = palette.textPrimary)
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .clip(RoundedCornerShape(10.dp))
                            .background(palette.trackFill)
                            .padding(2.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(width = 42.dp, height = 34.dp)
                                .clip(RoundedCornerShape(8.dp))
                                .background(palette.segmentedThumb)
                                .clickable(enabled = options.copies > 1) {
                                    onOptionsChange(options.copy(copies = (options.copies - 1).coerceAtLeast(1)))
                                },
                            contentAlignment = Alignment.Center
                        ) {
                            Text("−", fontSize = 20.sp, fontWeight = FontWeight.Medium, color = if (options.copies > 1) palette.textPrimary else palette.textSecondary)
                        }
                        Text(
                            "${options.copies}",
                            modifier = Modifier.padding(horizontal = 16.dp),
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 16.sp,
                            style = TabularNumStyle,
                            color = palette.textPrimary
                        )
                        Box(
                            modifier = Modifier
                                .size(width = 42.dp, height = 34.dp)
                                .clip(RoundedCornerShape(8.dp))
                                .background(palette.segmentedThumb)
                                .clickable(enabled = options.copies < 20) {
                                    onOptionsChange(options.copy(copies = (options.copies + 1).coerceAtMost(20)))
                                },
                            contentAlignment = Alignment.Center
                        ) {
                            Text("+", fontSize = 20.sp, fontWeight = FontWeight.Medium, color = if (options.copies < 20) palette.textPrimary else palette.textSecondary)
                        }
                    }
                }

                HorizontalDivider(modifier = Modifier.padding(start = 16.dp), thickness = 0.5.dp, color = palette.divider)

                AppleMenuRow(
                    title = "Paper Size",
                    valueText = options.paperSize.label,
                    items = PaperSize.values().toList(),
                    selectedItem = options.paperSize,
                    itemLabel = { it.label },
                    onSelect = { onOptionsChange(options.copy(paperSize = it)) }
                )

                if (shrikeBridge != null || hasRemoteServer ||
                    options.transport == TransportPreference.SHRIKE_WIFI ||
                    options.transport == TransportPreference.CLOUD_BRIDGE
                ) {
                    HorizontalDivider(modifier = Modifier.padding(start = 16.dp), thickness = 0.5.dp, color = palette.divider)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Print Via", fontSize = 16.sp, fontWeight = FontWeight.Medium, color = palette.textPrimary)
                        val modeChoices = buildList {
                            add(TransportPreference.AUTO to "Auto")
                            add(TransportPreference.SHRIKE_WIFI to "Shrike-Fi")
                            if (hasRemoteServer || options.transport == TransportPreference.CLOUD_BRIDGE) {
                                add(TransportPreference.CLOUD_BRIDGE to "Remote")
                            }
                        }
                        val selectedChoice = modeChoices.firstOrNull { it.first == options.transport }?.first
                            ?: TransportPreference.AUTO
                        AppleSegmentedControl(
                            items = modeChoices.map { it.first },
                            selected = selectedChoice,
                            label = { pref -> modeChoices.first { it.first == pref }.second },
                            onSelect = { onOptionsChange(options.copy(transport = it)) }
                        )
                    }
                }

                HorizontalDivider(modifier = Modifier.padding(start = 16.dp), thickness = 0.5.dp, color = palette.divider)

                // Expandable More Options
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { showMoreOptions = !showMoreOptions }
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("More Options", fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = palette.blue)
                        val summary = buildString {
                            append(options.mediaType.label)
                            if (options.fastPhotoMode) append(" · Fast Photo")
                            if (options.pageSet != PageSet.ALL) append(" · ${options.pageSet.label}")
                            if (options.pageOrder == PageOrder.REVERSE) append(" · Reverse")
                            if (options.pageRanges.isNotBlank()) append(" · ${options.pageRanges}")
                        }
                        Text(summary, fontSize = 12.sp, color = palette.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    Spacer(Modifier.width(8.dp))
                    Icon(
                        imageVector = if (showMoreOptions) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                        contentDescription = null,
                        tint = palette.blue
                    )
                }

                AnimatedVisibility(visible = showMoreOptions) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(palette.subPanelBg)
                    ) {
                        HorizontalDivider(thickness = 0.5.dp, color = palette.divider)
                        AppleMenuRow(
                            title = "Paper Type",
                            valueText = options.mediaType.label,
                            items = MediaType.values().toList(),
                            selectedItem = options.mediaType,
                            itemLabel = { it.label },
                            onSelect = { onOptionsChange(options.copy(mediaType = it)) }
                        )

                        HorizontalDivider(modifier = Modifier.padding(start = 16.dp), thickness = 0.5.dp, color = palette.divider)

                        Column(
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text("Pages", fontSize = 15.sp, fontWeight = FontWeight.Medium, color = palette.textPrimary)
                                AppleSegmentedControl(
                                    items = PageSet.values().toList(),
                                    selected = options.pageSet,
                                    label = { it.label },
                                    onSelect = { nextSet ->
                                        // Canon rear-tray duplex: print Odd pages in Reverse first so Page 1 lands on top, then Even Normal.
                                        val nextOrder = when (nextSet) {
                                            PageSet.ODD -> PageOrder.REVERSE
                                            PageSet.EVEN, PageSet.ALL -> PageOrder.NORMAL
                                        }
                                        onOptionsChange(options.copy(pageSet = nextSet, pageOrder = nextOrder))
                                    }
                                )
                            }

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text("Order", fontSize = 15.sp, fontWeight = FontWeight.Medium, color = palette.textPrimary)
                                AppleSegmentedControl(
                                    items = PageOrder.values().toList(),
                                    selected = options.pageOrder,
                                    label = { it.label },
                                    onSelect = { onOptionsChange(options.copy(pageOrder = it)) }
                                )
                            }

                            OutlinedTextField(
                                value = options.pageRanges,
                                onValueChange = { onOptionsChange(options.copy(pageRanges = it)) },
                                label = { Text("Page Range") },
                                placeholder = { Text("1-5, 8") },
                                singleLine = true,
                                isError = rangeError != null,
                                supportingText = rangeError?.let { err ->
                                    { Text(err, color = palette.red, fontSize = 12.sp) }
                                },
                                keyboardOptions = KeyboardOptions(
                                    keyboardType = KeyboardType.Ascii,
                                    imeAction = ImeAction.Done
                                ),
                                modifier = Modifier.fillMaxWidth(),
                                colors = OutlinedTextFieldDefaults.colors(
                                    focusedBorderColor = palette.blue,
                                    unfocusedBorderColor = palette.inputBorder,
                                    errorBorderColor = palette.red
                                )
                            )
                        }

                        HorizontalDivider(modifier = Modifier.padding(start = 16.dp), thickness = 0.5.dp, color = palette.divider)

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 10.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("Fast Photo Wi-Fi", fontSize = 15.sp, color = palette.textPrimary)
                                Text(
                                    "~5× faster wireless image printing",
                                    fontSize = 12.sp,
                                    color = palette.textSecondary
                                )
                            }
                            Spacer(Modifier.width(12.dp))
                            Switch(
                                checked = options.fastPhotoMode,
                                onCheckedChange = { onOptionsChange(options.copy(fastPhotoMode = it)) },
                                colors = SwitchDefaults.colors(
                                    checkedThumbColor = Color.White,
                                    checkedTrackColor = palette.green,
                                    uncheckedThumbColor = Color.White,
                                    uncheckedTrackColor = palette.trackFill,
                                    uncheckedBorderColor = Color.Transparent
                                )
                            )
                        }

                        HorizontalDivider(modifier = Modifier.padding(start = 16.dp), thickness = 0.5.dp, color = palette.divider)

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 10.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                "Scale to Fit",
                                fontSize = 15.sp,
                                color = palette.textPrimary,
                                modifier = Modifier.weight(1f)
                            )
                            Spacer(Modifier.width(12.dp))
                            Switch(
                                checked = options.fitToPage,
                                onCheckedChange = { onOptionsChange(options.copy(fitToPage = it)) },
                                colors = SwitchDefaults.colors(
                                    checkedThumbColor = Color.White,
                                    checkedTrackColor = palette.green,
                                    uncheckedThumbColor = Color.White,
                                    uncheckedTrackColor = palette.trackFill,
                                    uncheckedBorderColor = Color.Transparent
                                )
                            )
                        }
                    }
                }
            }
        }

        // Primary CTA Button (always concise action text, never cluttered with helper prose)
        val usbReady = printer.usbAttached && printer.permissionGranted
        val shrikeReady = shrikeBridge?.printerConnected == true
        val isRemote = options.transport == TransportPreference.CLOUD_BRIDGE
        val canPrint = !busy && selectedDoc != null && rangeError == null && when (options.transport) {
            TransportPreference.CLOUD_BRIDGE -> true
            TransportPreference.SHRIKE_WIFI -> shrikeReady
            TransportPreference.AUTO -> usbReady || shrikeReady
            TransportPreference.IPP_USB, TransportPreference.CANON_IVEC -> usbReady
        }

        Button(
            onClick = onStartPrint,
            enabled = canPrint,
            colors = ButtonDefaults.buttonColors(
                containerColor = palette.blue,
                contentColor = Color.White,
                disabledContainerColor = palette.divider,
                disabledContentColor = palette.textSecondary
            ),
            contentPadding = PaddingValues(horizontal = 20.dp, vertical = 14.dp),
            modifier = Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = 52.dp),
            shape = RoundedCornerShape(14.dp)
        ) {
            Icon(Icons.Default.Print, contentDescription = null, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(8.dp))
            Text(
                if (isRemote) "Send to Remote" else "Print",
                fontSize = 17.sp,
                fontWeight = FontWeight.SemiBold
            )
        }
        Spacer(Modifier.height(12.dp))
    }
}

@Composable
private fun HistoryTab(
    jobs: List<PrintJobHistoryItem>,
    logs: List<String>
) {
    val palette = LocalAppPalette.current
    var showLogs by remember { mutableStateOf(false) }
    val timeFormat = remember { DateFormat.getTimeInstance(DateFormat.SHORT) }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
        contentPadding = PaddingValues(vertical = 10.dp)
    ) {
        item {
            Text(
                "RECENT",
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                color = palette.textSecondary,
                modifier = Modifier.padding(start = 4.dp)
            )
        }
        if (jobs.isEmpty()) {
            item {
                Card(
                    colors = CardDefaults.cardColors(containerColor = palette.cardBg),
                    shape = RoundedCornerShape(16.dp),
                    border = BorderStroke(0.5.dp, palette.divider)
                ) {
                    Text(
                        "No recent print jobs.",
                        modifier = Modifier.padding(16.dp),
                        fontSize = 14.sp,
                        color = palette.textSecondary
                    )
                }
            }
        } else {
            items(jobs, key = { it.id }) { j ->
                val timeStr = remember(j.timestampMs) { timeFormat.format(Date(j.timestampMs)) }
                Card(
                    colors = CardDefaults.cardColors(containerColor = palette.cardBg),
                    shape = RoundedCornerShape(14.dp),
                    border = BorderStroke(0.5.dp, palette.divider)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = when (j.status) {
                                "done" -> Icons.Default.CheckCircle
                                "error" -> Icons.Default.Error
                                else -> Icons.Default.Description
                            },
                            contentDescription = null,
                            tint = when (j.status) {
                                "done" -> palette.green
                                "error" -> palette.red
                                else -> palette.blue
                            }
                        )
                        Spacer(Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    j.title,
                                    fontWeight = FontWeight.SemiBold,
                                    fontSize = 15.sp,
                                    color = palette.textPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                                Spacer(Modifier.width(8.dp))
                                Text(timeStr, fontSize = 12.sp, color = palette.textSecondary, style = TabularNumStyle)
                            }
                            Text(j.summary, fontSize = 13.sp, color = palette.textSecondary, style = TabularNumStyle)
                            Text(j.detail, fontSize = 12.sp, color = if (j.status == "error") palette.red else palette.greenText)
                        }
                    }
                }
            }
        }

        item {
            Spacer(Modifier.height(4.dp))
            Card(
                colors = CardDefaults.cardColors(containerColor = palette.cardBg),
                shape = RoundedCornerShape(16.dp),
                border = BorderStroke(0.5.dp, palette.divider)
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { showLogs = !showLogs }
                            .padding(16.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            "System Diagnostics (${logs.size})",
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Medium,
                            color = palette.blue,
                            modifier = Modifier.weight(1f)
                        )
                        Icon(
                            imageVector = if (showLogs) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                            contentDescription = null,
                            tint = palette.blue
                        )
                    }
                    AnimatedVisibility(visible = showLogs) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(palette.canvasBg)
                                .padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            if (logs.isEmpty()) {
                                Text("No diagnostic events.", fontSize = 12.sp, color = palette.textSecondary, fontFamily = FontFamily.Monospace)
                            } else {
                                logs.asReversed().forEach { line ->
                                    Text(line, fontSize = 11.sp, color = palette.textPrimary, fontFamily = FontFamily.Monospace)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SetupTab(
    printer: PrinterSnapshot,
    shrikeBridge: LanDiscovery.ShrikeBridgeStatus?,
    isScanningShrike: Boolean,
    shrikeNote: String?,
    options: PrintOptions,
    themeMode: AppThemeMode,
    onThemeModeChange: (AppThemeMode) -> Unit,
    draft: BridgeSettingsUi,
    onDraftChange: (BridgeSettingsUi) -> Unit,
    bridgeRunning: Boolean,
    bridgeStatusText: String,
    phoneIp: String?,
    isScanningServer: Boolean,
    lanDiscoveryNote: String?,
    onOptionsChange: (PrintOptions) -> Unit,
    onResetPrinterConnection: () -> Unit,
    onSaveSettings: (BridgeSettingsUi) -> Unit,
    onToggleBridge: (Boolean) -> Unit,
    onScanForServer: () -> Unit,
    onScanForShrike: () -> Unit,
    onResetShrikePrinter: () -> Unit,
    onOpenPrintSettings: () -> Unit,
    batteryUnrestricted: Boolean,
    onRequestBatteryExemption: () -> Unit
) {
    val palette = LocalAppPalette.current
    var showShrikeConfig by remember { mutableStateOf(true) }
    var showRemoteServer by remember {
        mutableStateOf(draft.httpBaseUrl.isNotBlank() || draft.wsUrl.isNotBlank() || bridgeRunning)
    }
    var showUsbDriver by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .imePadding()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Appearance (Auto / Light / Dark)
        Card(
            colors = CardDefaults.cardColors(containerColor = palette.cardBg),
            shape = RoundedCornerShape(16.dp),
            border = BorderStroke(0.5.dp, palette.divider)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Appearance", fontSize = 16.sp, fontWeight = FontWeight.Medium, color = palette.textPrimary)
                AppleSegmentedControl(
                    items = AppThemeMode.values().toList(),
                    selected = themeMode,
                    label = { it.label },
                    onSelect = onThemeModeChange
                )
            }
        }

        // System Print Service
        Card(
            colors = CardDefaults.cardColors(containerColor = palette.cardBg),
            shape = RoundedCornerShape(16.dp),
            border = BorderStroke(0.5.dp, palette.divider)
        ) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("System Printing", fontWeight = FontWeight.SemiBold, fontSize = 16.sp, color = palette.textPrimary)
                Text(
                    "Enable Canon G2770 Print in Android Printing Settings to print directly from any app.",
                    fontSize = 14.sp,
                    color = palette.textSecondary,
                    lineHeight = 20.sp
                )
                Button(
                    onClick = onOpenPrintSettings,
                    colors = ButtonDefaults.buttonColors(containerColor = palette.blue, contentColor = Color.White),
                    shape = RoundedCornerShape(12.dp),
                    contentPadding = PaddingValues(vertical = 12.dp, horizontal = 16.dp),
                    modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = 46.dp)
                ) {
                    Text("Print Settings", fontWeight = FontWeight.SemiBold)
                }
            }
        }

        // Background Power & Wi-Fi Reliability
        Card(
            colors = CardDefaults.cardColors(containerColor = palette.cardBg),
            shape = RoundedCornerShape(16.dp),
            border = BorderStroke(0.5.dp, palette.divider)
        ) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Background Printing", fontWeight = FontWeight.SemiBold, fontSize = 16.sp, color = palette.textPrimary)
                    Surface(
                        color = if (batteryUnrestricted) palette.greenTint else palette.orangeTint,
                        shape = RoundedCornerShape(8.dp)
                    ) {
                        Text(
                            text = if (batteryUnrestricted) "Unrestricted ✓" else "Battery Saver On",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = if (batteryUnrestricted) palette.greenText else palette.orange,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                        )
                    }
                }
                Text(
                    text = if (batteryUnrestricted) {
                        "Battery optimization is bypassed so multi-page Wi-Fi jobs finish cleanly with the screen off or app closed."
                    } else {
                        "Allow unrestricted battery usage so Android does not throttle Wi-Fi print streams when the screen turns off or app is closed."
                    },
                    fontSize = 14.sp,
                    color = palette.textSecondary,
                    lineHeight = 20.sp
                )
                if (!batteryUnrestricted) {
                    Button(
                        onClick = onRequestBatteryExemption,
                        colors = ButtonDefaults.buttonColors(containerColor = palette.blue, contentColor = Color.White),
                        shape = RoundedCornerShape(12.dp),
                        contentPadding = PaddingValues(vertical = 12.dp, horizontal = 16.dp),
                        modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = 46.dp)
                    ) {
                        Text("Allow Unrestricted Background", fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }

        // Shrike-Fi Direct Wi-Fi Bridge
        Card(
            colors = CardDefaults.cardColors(containerColor = palette.cardBg),
            shape = RoundedCornerShape(16.dp),
            border = BorderStroke(0.5.dp, palette.divider)
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { showShrikeConfig = !showShrikeConfig }
                        .padding(16.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                        Icon(
                            Icons.Default.Wifi,
                            contentDescription = null,
                            tint = when {
                                shrikeBridge?.printerConnected == true -> palette.green
                                shrikeBridge != null -> palette.orange
                                else -> palette.blue
                            },
                            modifier = Modifier.size(20.dp)
                        )
                        Spacer(Modifier.width(10.dp))
                        Column {
                            Text("Shrike-Fi Wi-Fi Bridge", fontWeight = FontWeight.SemiBold, fontSize = 15.sp, color = palette.textPrimary)
                            val sub = when {
                                shrikeBridge?.printerConnected == true -> "${shrikeBridge.host} · ${shrikeBridge.printerName} ready"
                                shrikeBridge != null -> "${shrikeBridge.host} · Waiting for printer on POWER"
                                isScanningShrike -> "Searching Wi-Fi..."
                                draft.shrikeHost.isNotBlank() -> "Saved: ${draft.shrikeHost}"
                                else -> "Tap Scan Wi-Fi to connect"
                            }
                            Text(sub, fontSize = 12.sp, color = palette.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                    Icon(
                        imageVector = if (showShrikeConfig) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                        contentDescription = null,
                        tint = palette.textSecondary
                    )
                }

                AnimatedVisibility(visible = showShrikeConfig) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(palette.subPanelBg)
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Surface(
                            color = palette.cardBg,
                            shape = RoundedCornerShape(10.dp),
                            border = BorderStroke(0.5.dp, palette.divider),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(
                                    text = if (phoneIp != null) "Phone IP: $phoneIp" else "Wi-Fi not connected",
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.Medium,
                                    style = TabularNumStyle,
                                    color = palette.textPrimary
                                )
                                if (shrikeBridge != null) {
                                    Text(
                                        text = if (shrikeBridge.printerConnected) {
                                            "Shrike-Fi ${shrikeBridge.host} · USB ${shrikeBridge.usbVidPid} · ${shrikeBridge.rssi} dBm"
                                        } else {
                                            "Shrike-Fi ${shrikeBridge.host} online (${shrikeBridge.rssi} dBm) · Plug printer into POWER port"
                                        },
                                        fontSize = 12.sp,
                                        color = if (shrikeBridge.printerConnected) palette.greenText else palette.orange,
                                        style = TabularNumStyle
                                    )
                                } else if (!shrikeNote.isNullOrBlank()) {
                                    Text(shrikeNote, fontSize = 12.sp, color = palette.textSecondary)
                                }
                            }
                        }

                        Button(
                            onClick = onScanForShrike,
                            enabled = !isScanningShrike,
                            colors = ButtonDefaults.buttonColors(containerColor = palette.blue, contentColor = Color.White),
                            shape = RoundedCornerShape(12.dp),
                            contentPadding = PaddingValues(vertical = 12.dp, horizontal = 16.dp),
                            modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = 46.dp)
                        ) {
                            if (isScanningShrike) {
                                CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp, color = Color.White)
                                Spacer(Modifier.width(8.dp))
                                Text("Scanning...")
                            } else {
                                Icon(Icons.Default.Search, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(8.dp))
                                Text("Scan Wi-Fi for Shrike-Fi", fontWeight = FontWeight.SemiBold)
                            }
                        }

                        OutlinedTextField(
                            value = draft.shrikeHost,
                            onValueChange = { onDraftChange(draft.copy(shrikeHost = it)) },
                            label = { Text("Shrike-Fi IP (Optional)") },
                            placeholder = { Text("192.168.1.12") },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Done),
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                            colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = palette.blue, unfocusedBorderColor = palette.inputBorder)
                        )

                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(
                                onClick = {
                                    onSaveSettings(draft)
                                    onScanForShrike()
                                },
                                shape = RoundedCornerShape(12.dp),
                                border = BorderStroke(1.dp, palette.inputBorder),
                                modifier = Modifier.weight(1f)
                            ) { Text("Save & Check", color = palette.blue, fontWeight = FontWeight.Medium) }
                            OutlinedButton(
                                onClick = onResetShrikePrinter,
                                enabled = shrikeBridge != null || draft.shrikeHost.isNotBlank(),
                                shape = RoundedCornerShape(12.dp),
                                border = BorderStroke(1.dp, palette.inputBorder),
                                modifier = Modifier.weight(1f)
                            ) { Text("Reset Printer", color = palette.textPrimary, fontWeight = FontWeight.Medium) }
                        }
                    }
                }
            }
        }

        // Remote Server (collapsed by default)
        Card(
            colors = CardDefaults.cardColors(containerColor = palette.cardBg),
            shape = RoundedCornerShape(16.dp),
            border = BorderStroke(0.5.dp, palette.divider)
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { showRemoteServer = !showRemoteServer }
                        .padding(16.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                        Icon(Icons.Default.Wifi, contentDescription = null, tint = palette.blue, modifier = Modifier.size(20.dp))
                        Spacer(Modifier.width(10.dp))
                        Column {
                            Text("Remote Server", fontWeight = FontWeight.SemiBold, fontSize = 15.sp, color = palette.textPrimary)
                            val subtitle = when {
                                bridgeRunning -> bridgeStatusText
                                draft.httpBaseUrl.isNotBlank() -> draft.httpBaseUrl
                                else -> "Off"
                            }
                            Text(subtitle, fontSize = 12.sp, color = palette.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                    Icon(
                        imageVector = if (showRemoteServer) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                        contentDescription = null,
                        tint = palette.textSecondary
                    )
                }

                AnimatedVisibility(visible = showRemoteServer) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(palette.subPanelBg)
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Surface(
                            color = palette.cardBg,
                            shape = RoundedCornerShape(10.dp),
                            border = BorderStroke(0.5.dp, palette.divider),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(
                                    text = if (phoneIp != null) "Phone IP: $phoneIp" else "Wi-Fi not connected",
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.Medium,
                                    style = TabularNumStyle,
                                    color = palette.textPrimary
                                )
                                if (!lanDiscoveryNote.isNullOrBlank()) {
                                    Text(lanDiscoveryNote, fontSize = 12.sp, color = palette.textSecondary)
                                }
                            }
                        }

                        Button(
                            onClick = onScanForServer,
                            enabled = !isScanningServer,
                            colors = ButtonDefaults.buttonColors(containerColor = palette.blue, contentColor = Color.White),
                            shape = RoundedCornerShape(12.dp),
                            contentPadding = PaddingValues(vertical = 12.dp, horizontal = 16.dp),
                            modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = 46.dp)
                        ) {
                            if (isScanningServer) {
                                CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp, color = Color.White)
                                Spacer(Modifier.width(8.dp))
                                Text("Scanning...")
                            } else {
                                Icon(Icons.Default.Search, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(8.dp))
                                Text("Find Server", fontWeight = FontWeight.SemiBold)
                            }
                        }

                        HorizontalDivider(thickness = 0.5.dp, color = palette.divider)

                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Default.Cloud, contentDescription = null, tint = palette.blue, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(8.dp))
                            Text(bridgeStatusText, fontSize = 13.sp, color = palette.textSecondary)
                        }

                        OutlinedTextField(
                            value = draft.httpBaseUrl,
                            onValueChange = { onDraftChange(draft.copy(httpBaseUrl = it)) },
                            label = { Text("Server URL") },
                            placeholder = { Text("http://<host>:8080") },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Next),
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                            colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = palette.blue, unfocusedBorderColor = palette.inputBorder)
                        )
                        OutlinedTextField(
                            value = draft.httpUsername,
                            onValueChange = { onDraftChange(draft.copy(httpUsername = it)) },
                            label = { Text("Username") },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Text, imeAction = ImeAction.Next),
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                            colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = palette.blue, unfocusedBorderColor = palette.inputBorder)
                        )
                        OutlinedTextField(
                            value = draft.httpPassword,
                            onValueChange = { onDraftChange(draft.copy(httpPassword = it)) },
                            label = { Text("Password") },
                            visualTransformation = PasswordVisualTransformation(),
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Next),
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                            colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = palette.blue, unfocusedBorderColor = palette.inputBorder)
                        )
                        OutlinedTextField(
                            value = draft.wsUrl,
                            onValueChange = { onDraftChange(draft.copy(wsUrl = it)) },
                            label = { Text("Relay URL") },
                            placeholder = { Text("ws://<host>:8080/ws/device") },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Next),
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                            colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = palette.blue, unfocusedBorderColor = palette.inputBorder)
                        )
                        OutlinedTextField(
                            value = draft.deviceId,
                            onValueChange = { onDraftChange(draft.copy(deviceId = it)) },
                            label = { Text("Printer ID") },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii, imeAction = ImeAction.Next),
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                            colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = palette.blue, unfocusedBorderColor = palette.inputBorder)
                        )
                        OutlinedTextField(
                            value = draft.deviceToken,
                            onValueChange = { onDraftChange(draft.copy(deviceToken = it)) },
                            label = { Text("Access Key") },
                            visualTransformation = PasswordVisualTransformation(),
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done),
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                            colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = palette.blue, unfocusedBorderColor = palette.inputBorder)
                        )

                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(
                                onClick = { onSaveSettings(draft) },
                                shape = RoundedCornerShape(12.dp),
                                border = BorderStroke(1.dp, palette.inputBorder),
                                modifier = Modifier.weight(1f)
                            ) { Text("Save", color = palette.blue, fontWeight = FontWeight.Medium) }
                            Button(
                                onClick = {
                                    onSaveSettings(draft)
                                    onToggleBridge(!bridgeRunning)
                                },
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = if (bridgeRunning) palette.red else palette.blue,
                                    contentColor = Color.White
                                ),
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier.weight(1f)
                            ) { Text(if (bridgeRunning) "Disconnect" else "Connect", fontWeight = FontWeight.SemiBold) }
                        }
                    }
                }
            }
        }

        // USB Driver Settings (collapsed by default)
        Card(
            colors = CardDefaults.cardColors(containerColor = palette.cardBg),
            shape = RoundedCornerShape(16.dp),
            border = BorderStroke(0.5.dp, palette.divider)
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { showUsbDriver = !showUsbDriver }
                        .padding(16.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Printer Connection", fontWeight = FontWeight.SemiBold, fontSize = 15.sp, color = palette.textPrimary)
                        Text(options.transport.label, fontSize = 12.sp, color = palette.textSecondary)
                    }
                    Icon(
                        imageVector = if (showUsbDriver) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                        contentDescription = null,
                        tint = palette.textSecondary
                    )
                }

                AnimatedVisibility(visible = showUsbDriver) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(palette.subPanelBg)
                    ) {
                        HorizontalDivider(thickness = 0.5.dp, color = palette.divider)
                        AppleMenuRow(
                            title = "Driver Mode",
                            valueText = options.transport.label,
                            items = TransportPreference.values().toList(),
                            selectedItem = options.transport,
                            itemLabel = { it.label },
                            onSelect = { onOptionsChange(options.copy(transport = it)) }
                        )
                        HorizontalDivider(modifier = Modifier.padding(start = 16.dp), thickness = 0.5.dp, color = palette.divider)
                        Column(modifier = Modifier.padding(16.dp)) {
                            OutlinedButton(
                                onClick = onResetPrinterConnection,
                                enabled = printer.usbAttached && printer.permissionGranted,
                                shape = RoundedCornerShape(12.dp),
                                border = BorderStroke(1.dp, palette.inputBorder),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(
                                    "Reset Connection",
                                    color = if (printer.usbAttached && printer.permissionGranted) palette.blue else palette.textSecondary,
                                    fontWeight = FontWeight.Medium
                                )
                            }
                        }
                    }
                }
            }
        }
        Spacer(Modifier.height(12.dp))
    }
}

@Composable
private fun <T> AppleSegmentedControl(
    items: List<T>,
    selected: T,
    label: (T) -> String,
    onSelect: (T) -> Unit
) {
    val palette = LocalAppPalette.current
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(10.dp))
            .background(palette.trackFill)
            .padding(2.dp),
        horizontalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        items.forEach { item ->
            val isSel = item == selected
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .background(if (isSel) palette.segmentedThumb else Color.Transparent)
                    .clickable { onSelect(item) }
                    .padding(horizontal = 12.dp, vertical = 7.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    label(item),
                    fontSize = 13.sp,
                    fontWeight = if (isSel) FontWeight.SemiBold else FontWeight.Medium,
                    color = if (isSel) palette.textPrimary else palette.textSecondary,
                    maxLines = 1
                )
            }
        }
    }
}

@Composable
private fun <T> AppleMenuRow(
    title: String,
    valueText: String,
    items: List<T>,
    selectedItem: T,
    itemLabel: (T) -> String,
    onSelect: (T) -> Unit
) {
    val palette = LocalAppPalette.current
    var expanded by remember { mutableStateOf(false) }
    Box(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable { expanded = true }
                .padding(horizontal = 16.dp, vertical = 14.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                title,
                fontSize = 16.sp,
                fontWeight = FontWeight.Medium,
                color = palette.textPrimary,
                modifier = Modifier.padding(end = 12.dp)
            )
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.End,
                modifier = Modifier.weight(1f, fill = false)
            ) {
                Text(
                    valueText,
                    fontSize = 15.sp,
                    color = palette.textSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.End,
                    modifier = Modifier.widthIn(max = 200.dp)
                )
                Spacer(Modifier.width(4.dp))
                Icon(Icons.Default.ChevronRight, contentDescription = null, tint = palette.textSecondary, modifier = Modifier.size(18.dp))
            }
        }
        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
            modifier = Modifier.background(palette.cardBg)
        ) {
            items.forEach { item ->
                val isSelected = item == selectedItem
                DropdownMenuItem(
                    text = {
                        Text(
                            itemLabel(item),
                            color = if (isSelected) palette.blue else palette.textPrimary,
                            fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal
                        )
                    },
                    trailingIcon = if (isSelected) {
                        { Icon(Icons.Default.Check, contentDescription = null, tint = palette.blue, modifier = Modifier.size(18.dp)) }
                    } else {
                        null
                    },
                    onClick = {
                        expanded = false
                        onSelect(item)
                    }
                )
            }
        }
    }
}

private fun friendlyMarkerName(raw: String): String {
    return when {
        raw.contains("maint", ignoreCase = true) || raw.contains("waste", ignoreCase = true) -> "Maint."
        raw.contains("black", ignoreCase = true) || raw.equals("bk", ignoreCase = true) || raw.equals("pgbk", ignoreCase = true) -> "Black"
        raw.contains("cyan", ignoreCase = true) -> "Cyan"
        raw.contains("magenta", ignoreCase = true) -> "Magenta"
        raw.contains("yellow", ignoreCase = true) -> "Yellow"
        else -> raw.trim().take(8)
    }
}

private fun humanizeStateReasons(raw: String): String {
    if (raw.isBlank()) return ""
    val mapped = raw.split(",").mapNotNull { token ->
        val t = token.trim().lowercase()
        when {
            t.isBlank() || t == "none" -> null
            "media-needed" in t || "media-empty" in t -> "Load paper in rear tray"
            "media-jam" in t -> "Paper jam detected"
            "cover-open" in t || "door-open" in t -> "Close printer cover"
            "marker-supply-empty" in t -> "Ink tank empty"
            "marker-supply-low" in t -> "Ink level low"
            "marker-waste" in t -> "Maintenance cartridge nearly full"
            "offline" in t -> "Printer offline"
            else -> t.replace("-", " ").replaceFirstChar { ch -> ch.uppercase() }
        }
    }.distinct()
    return mapped.joinToString(" · ")
}
