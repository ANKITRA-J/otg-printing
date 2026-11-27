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
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.MoreVert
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
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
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
import com.canonbridge.g2770.engine.PageSelector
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

// Official Apple iOS Light Print Sheet palette
private val CanvasBg = Color(0xFFF2F2F7)
private val CardWhite = Color(0xFFFFFFFF)
private val SubPanelBg = Color(0xFFFAFAFC)
private val TrackFill = Color(0xFFE9E9EE)
private val DividerHairline = Color(0xFFE5E5EA)
private val BorderInput = Color(0xFFC7C7CC)
private val TextPrimary = Color(0xFF1C1C1E)
private val TextSecondary = Color(0xFF6C6C70)

private val AppleBlue = Color(0xFF007AFF)
private val AppleBlueTint = Color(0xFFEBF4FF)
private val AppleGreen = Color(0xFF34C759)
private val AppleGreenTint = Color(0xFFEAF9EE)
private val AppleOrange = Color(0xFFFF9500)
private val AppleOrangeTint = Color(0xFFFFF4E5)
private val AppleRed = Color(0xFFFF3B30)
private val AppleRedTint = Color(0xFFFFECEB)

private val AppleLightColors = lightColorScheme(
    primary = AppleBlue,
    onPrimary = Color.White,
    background = CanvasBg,
    surface = CardWhite,
    surfaceVariant = TrackFill,
    onBackground = TextPrimary,
    onSurface = TextPrimary,
    outline = BorderInput
)

private val AppleTypography = Typography(
    titleLarge = TextStyle(fontSize = 19.sp, fontWeight = FontWeight.SemiBold, color = TextPrimary),
    titleMedium = TextStyle(fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = TextPrimary),
    bodyLarge = TextStyle(fontSize = 16.sp, fontWeight = FontWeight.Normal, color = TextPrimary),
    bodyMedium = TextStyle(fontSize = 14.sp, fontWeight = FontWeight.Normal, color = TextSecondary),
    labelMedium = TextStyle(fontSize = 12.sp, fontWeight = FontWeight.Medium, color = TextSecondary)
)

private val TabularNumStyle = TextStyle(fontFeatureSettings = "tnum")

data class PrintProgressUi(
    val active: Boolean = false,
    val progress: Float = 0f,
    val label: String = ""
)

data class BridgeSettingsUi(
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
    selectedTab: Int,
    onSelectTab: (Int) -> Unit,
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
    onPickFile: () -> Unit,
    onGrantUsbPermission: () -> Unit,
    onRefreshPrinter: () -> Unit,
    onResetPrinterConnection: () -> Unit,
    onPrintTestPage: () -> Unit,
    onPreviewPageChange: (Int) -> Unit,
    onOptionsChange: (PrintOptions) -> Unit,
    onStartPrint: () -> Unit,
    onCancelPrint: () -> Unit,
    onDismissStatus: () -> Unit,
    onDismissDuplexDialog: () -> Unit,
    onConfirmEvenStep: () -> Unit,
    onSaveBridgeSettings: (BridgeSettingsUi) -> Unit,
    onToggleBridgeService: (Boolean) -> Unit,
    onScanForServer: () -> Unit,
    onOpenSystemPrintSettings: () -> Unit
) {
    MaterialTheme(colorScheme = AppleLightColors, typography = AppleTypography) {
        var overflowExpanded by remember { mutableStateOf(false) }
        var setupDraft by remember { mutableStateOf(bridgeSettings) }
        var lastSyncedUrls by remember { mutableStateOf(bridgeSettings.httpBaseUrl to bridgeSettings.wsUrl) }

        LaunchedEffect(bridgeSettings) {
            val incoming = bridgeSettings.httpBaseUrl to bridgeSettings.wsUrl
            if (incoming != lastSyncedUrls) {
                setupDraft = setupDraft.copy(
                    httpBaseUrl = bridgeSettings.httpBaseUrl,
                    wsUrl = bridgeSettings.wsUrl
                )
                lastSyncedUrls = incoming
            }
        }

        val dotColor = when {
            printer.usbAttached && printer.permissionGranted && !printer.paperEmpty && !printer.portError -> AppleGreen
            printer.usbAttached -> AppleOrange
            else -> TextSecondary
        }

        Scaffold(
            containerColor = CanvasBg,
            topBar = {
                Surface(color = CardWhite, shadowElevation = 0.dp) {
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
                                        color = TextPrimary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            },
                            colors = TopAppBarDefaults.topAppBarColors(containerColor = CardWhite),
                            actions = {
                                IconButton(onClick = onRefreshPrinter) {
                                    Icon(
                                        Icons.Default.Refresh,
                                        contentDescription = "Refresh printer",
                                        tint = AppleBlue
                                    )
                                }
                                Box {
                                    IconButton(onClick = { overflowExpanded = true }) {
                                        Icon(
                                            Icons.Default.MoreVert,
                                            contentDescription = "Printer actions",
                                            tint = TextSecondary
                                        )
                                    }
                                    DropdownMenu(
                                        expanded = overflowExpanded,
                                        onDismissRequest = { overflowExpanded = false },
                                        modifier = Modifier.background(CardWhite)
                                    ) {
                                        DropdownMenuItem(
                                            text = { Text("Print Test Page", color = TextPrimary) },
                                            enabled = printer.usbAttached && printer.permissionGranted && !printProgress.active,
                                            onClick = {
                                                overflowExpanded = false
                                                onPrintTestPage()
                                            }
                                        )
                                        DropdownMenuItem(
                                            text = { Text("Reset Printer Connection", color = TextPrimary) },
                                            enabled = printer.usbAttached && printer.permissionGranted && !printProgress.active,
                                            onClick = {
                                                overflowExpanded = false
                                                onResetPrinterConnection()
                                            }
                                        )
                                    }
                                }
                            }
                        )
                        HorizontalDivider(thickness = 0.5.dp, color = DividerHairline)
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
                    onCancelPrint = onCancelPrint,
                    onDismissStatus = onDismissStatus
                )

                when (selectedTab) {
                    0 -> PrintTab(
                        printer = printer,
                        selectedDoc = selectedDoc,
                        previewBitmap = previewBitmap,
                        previewPageIndex = previewPageIndex,
                        options = options,
                        busy = printProgress.active,
                        hasRemoteServer = bridgeSettings.httpBaseUrl.isNotBlank(),
                        onGrantPermission = onGrantUsbPermission,
                        onTestPage = onPrintTestPage,
                        onPickFile = onPickFile,
                        onPreviewPageChange = onPreviewPageChange,
                        onOptionsChange = onOptionsChange,
                        onStartPrint = onStartPrint
                    )
                    1 -> HistoryTab(jobs = jobs, logs = logs)
                    2 -> SetupTab(
                        printer = printer,
                        options = options,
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
                        onOpenPrintSettings = onOpenSystemPrintSettings
                    )
                }
            }

            if (showDuplexStep2Dialog) {
                AlertDialog(
                    onDismissRequest = onDismissDuplexDialog,
                    containerColor = CardWhite,
                    title = {
                        Text(
                            "Front Sides Done — Flip Paper",
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 18.sp,
                            color = TextPrimary
                        )
                    },
                    text = {
                        Column(
                            modifier = Modifier.verticalScroll(rememberScrollState()),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                "1. Take the printed pages from the output tray.\n" +
                                    "2. Turn the stack face-down and place it in the rear paper tray with the top edge entering first.\n" +
                                    "3. Tap 'Print Back Sides' below to print the reverse sides now.",
                                color = TextPrimary,
                                fontSize = 15.sp,
                                lineHeight = 22.sp
                            )
                            if (duplexOddPageWarning) {
                                Surface(color = AppleOrangeTint, shape = RoundedCornerShape(10.dp)) {
                                    Text(
                                        "Note: Your document has an odd number of pages, so the last sheet stays one-sided.",
                                        fontSize = 13.sp,
                                        color = TextPrimary,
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
                            colors = ButtonDefaults.buttonColors(containerColor = AppleBlue)
                        ) {
                            Text("Print Back Sides", fontWeight = FontWeight.SemiBold)
                        }
                    },
                    dismissButton = {
                        TextButton(onClick = onDismissDuplexDialog) {
                            Text("Skip", color = TextSecondary)
                        }
                    }
                )
            }
        }
    }
}

@Composable
private fun AppleBottomBar(
    selectedTab: Int,
    onSelectTab: (Int) -> Unit
) {
    Surface(color = CardWhite) {
        Column(modifier = Modifier.navigationBarsPadding()) {
            HorizontalDivider(thickness = 0.5.dp, color = DividerHairline)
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
    val tint = if (selected) AppleBlue else TextSecondary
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
    onCancelPrint: () -> Unit,
    onDismissStatus: () -> Unit
) {
    if (printProgress.active) {
        Card(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp),
            colors = CardDefaults.cardColors(containerColor = CardWhite),
            shape = RoundedCornerShape(14.dp),
            border = BorderStroke(1.dp, AppleBlue),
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
                        color = AppleBlue,
                        modifier = Modifier.weight(1f),
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(Modifier.width(8.dp))
                    TextButton(
                        onClick = onCancelPrint,
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
                    ) {
                        Text("Stop", color = AppleRed, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                    }
                }
                Spacer(Modifier.height(6.dp))
                LinearProgressIndicator(
                    progress = { printProgress.progress.coerceIn(0f, 1f) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(5.dp)
                        .clip(RoundedCornerShape(3.dp)),
                    color = AppleBlue,
                    trackColor = TrackFill
                )
            }
        }
    } else if (!lastStatusMessage.isNullOrBlank()) {
        val isErr = lastStatusMessage.startsWith("Error", ignoreCase = true) ||
            lastStatusMessage.startsWith("Failed", ignoreCase = true) ||
            lastStatusMessage.startsWith("Could not", ignoreCase = true)
        val isDone = lastStatusMessage.startsWith("Printed", ignoreCase = true)
        val bg = when {
            isErr -> AppleRedTint
            isDone -> AppleGreenTint
            else -> AppleBlueTint
        }
        val fg = when {
            isErr -> AppleRed
            isDone -> Color(0xFF1E7E34)
            else -> TextPrimary
        }
        Surface(
            color = bg,
            shape = RoundedCornerShape(12.dp),
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 6.dp)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 14.dp, end = 6.dp, top = 8.dp, bottom = 8.dp),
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
                        contentDescription = "Dismiss message",
                        tint = TextSecondary,
                        modifier = Modifier.size(16.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun PrinterStatusCard(
    printer: PrinterSnapshot,
    onGrantPermission: () -> Unit,
    onTestPage: () -> Unit,
    busy: Boolean
) {
    val needsPerm = printer.usbAttached && !printer.permissionGranted
    val hasError = printer.usbAttached && printer.permissionGranted && (printer.paperEmpty || printer.portError)
    val isReady = printer.usbAttached && printer.permissionGranted && !hasError

    val badgeBg = when {
        !printer.usbAttached -> TrackFill
        needsPerm -> AppleOrangeTint
        hasError -> AppleRedTint
        else -> AppleGreenTint
    }
    val badgeFg = when {
        !printer.usbAttached -> TextSecondary
        needsPerm -> AppleOrange
        hasError -> AppleRed
        else -> AppleGreen
    }
    val friendlyReason = humanizeStateReasons(printer.stateReasons)

    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = CardWhite),
        shape = RoundedCornerShape(16.dp),
        border = if (needsPerm) BorderStroke(1.5.dp, AppleBlue) else BorderStroke(0.5.dp, DividerHairline),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp)
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                    Box(
                        modifier = Modifier
                            .size(38.dp)
                            .clip(CircleShape)
                            .background(badgeBg),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = if (isReady) Icons.Default.CheckCircle else Icons.Default.Usb,
                            contentDescription = null,
                            tint = badgeFg,
                            modifier = Modifier.size(21.dp)
                        )
                    }
                    Spacer(Modifier.width(12.dp))
                    Column {
                        Text(
                            text = when {
                                !printer.usbAttached -> "Connect Printer"
                                needsPerm -> "Allow USB Access"
                                printer.paperEmpty -> "Paper Tray Empty"
                                printer.portError -> "Printer Needs Attention"
                                else -> "Ready to Print"
                            },
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 16.sp,
                            color = TextPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = when {
                                !printer.usbAttached -> "Plug your Canon G2770 into this phone with USB-C"
                                needsPerm && printer.permissionDenied -> "Declined — tap Allow USB, then choose OK"
                                needsPerm -> "Tap the blue button to connect your printer"
                                friendlyReason.isNotBlank() -> friendlyReason
                                else -> printer.deviceName.ifBlank { "Canon PIXMA G2770" }
                            },
                            fontSize = 13.sp,
                            color = if (needsPerm && printer.permissionDenied) AppleOrange else TextSecondary,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                Spacer(Modifier.width(8.dp))
                when {
                    needsPerm -> {
                        Button(
                            onClick = onGrantPermission,
                            shape = RoundedCornerShape(20.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = AppleBlue),
                            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp)
                        ) {
                            Text("Allow USB", fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }
                    isReady -> {
                        OutlinedButton(
                            onClick = onTestPage,
                            enabled = !busy,
                            shape = RoundedCornerShape(20.dp),
                            border = BorderStroke(1.dp, AppleBlue.copy(alpha = 0.35f)),
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp)
                        ) {
                            Text("Test Page", fontSize = 13.sp, color = AppleBlue, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
            }

            if (printer.markerNames.isNotEmpty() && printer.markerLevels.size == printer.markerNames.size) {
                Spacer(Modifier.height(12.dp))
                HorizontalDivider(thickness = 0.5.dp, color = DividerHairline)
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
                                    name.contains("black", true) || name.contains("bk", true) -> TextPrimary
                                    else -> AppleBlue
                                }
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        label,
                                        fontSize = 11.sp,
                                        color = TextSecondary,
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
                                        trackColor = TrackFill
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
    selectedDoc: DocumentPrintPipeline.DocumentMetadata?,
    previewBitmap: Bitmap?,
    previewPageIndex: Int,
    options: PrintOptions,
    busy: Boolean,
    hasRemoteServer: Boolean,
    onGrantPermission: () -> Unit,
    onTestPage: () -> Unit,
    onPickFile: () -> Unit,
    onPreviewPageChange: (Int) -> Unit,
    onOptionsChange: (PrintOptions) -> Unit,
    onStartPrint: () -> Unit
) {
    var showMoreOptions by remember { mutableStateOf(false) }
    val highlightStep1 = selectedDoc == null

    val rangeError = remember(options.pageRanges, selectedDoc?.pageCount) {
        if (options.pageRanges.isBlank()) {
            null
        } else {
            val total = selectedDoc?.pageCount ?: 999
            runCatching {
                val parsed = PageSelector.selectZeroBasedPages(total, options.pageRanges, options.pageSet, options.pageOrder)
                if (selectedDoc != null && parsed.isEmpty()) "No pages match selection" else null
            }.getOrElse { it.message ?: "Use format like 1-5, 8" }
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
            onGrantPermission = onGrantPermission,
            onTestPage = onTestPage,
            busy = busy
        )

        // Document / Preview Card
        Card(
            colors = CardDefaults.cardColors(containerColor = CardWhite),
            shape = RoundedCornerShape(16.dp),
            border = if (highlightStep1) BorderStroke(1.5.dp, AppleBlue) else BorderStroke(0.5.dp, DividerHairline),
            elevation = CardDefaults.cardElevation(defaultElevation = 0.dp)
        ) {
            Column(modifier = Modifier.padding(14.dp)) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(if (highlightStep1) AppleBlueTint else CanvasBg)
                        .clickable(onClick = onPickFile)
                        .padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .size(42.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(AppleBlue),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = if (selectedDoc == null) Icons.Default.UploadFile else Icons.Default.Description,
                            contentDescription = null,
                            tint = Color.White,
                            modifier = Modifier.size(22.dp)
                        )
                    }
                    Spacer(Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = selectedDoc?.displayName ?: "Choose PDF or Photo",
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 16.sp,
                            color = if (highlightStep1) AppleBlue else TextPrimary,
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
                                "PDF · $selectedCount of ${selectedDoc.pageCount} pages · Tap to change"
                            } else {
                                "Photo · Tap to change"
                            }
                        } else {
                            "Or open any app and tap Share → Canon G2770"
                        }
                        Text(sub, fontSize = 13.sp, color = TextSecondary)
                    }
                    Icon(Icons.Default.ChevronRight, contentDescription = null, tint = TextSecondary)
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
                            .background(CanvasBg)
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
                                border = BorderStroke(1.dp, BorderInput),
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp)
                            ) {
                                Icon(Icons.Default.ChevronLeft, contentDescription = "Previous page", modifier = Modifier.size(18.dp))
                                Text("Prev", fontSize = 13.sp)
                            }
                            Text(
                                "Page ${previewPageIndex + 1} of ${selectedDoc.pageCount}",
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Medium,
                                color = TextPrimary,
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
                                border = BorderStroke(1.dp, BorderInput),
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp)
                            ) {
                                Text("Next", fontSize = 13.sp)
                                Icon(Icons.Default.ChevronRight, contentDescription = "Next page", modifier = Modifier.size(18.dp))
                            }
                        }
                    }
                }
            }
        }

        // Apple Grouped Print Options
        Card(
            colors = CardDefaults.cardColors(containerColor = CardWhite),
            shape = RoundedCornerShape(16.dp),
            border = BorderStroke(0.5.dp, DividerHairline),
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
                    Text("Color", fontSize = 16.sp, fontWeight = FontWeight.Medium, color = TextPrimary)
                    AppleSegmentedControl(
                        items = ColorMode.values().toList(),
                        selected = options.colorMode,
                        label = { if (it == ColorMode.BW) "B&W" else "Color" },
                        onSelect = { onOptionsChange(options.copy(colorMode = it)) }
                    )
                }

                HorizontalDivider(modifier = Modifier.padding(start = 16.dp), thickness = 0.5.dp, color = DividerHairline)

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Copies", fontSize = 16.sp, fontWeight = FontWeight.Medium, color = TextPrimary)
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .clip(RoundedCornerShape(10.dp))
                            .background(TrackFill)
                            .padding(2.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(width = 42.dp, height = 34.dp)
                                .clip(RoundedCornerShape(8.dp))
                                .background(CardWhite)
                                .clickable(enabled = options.copies > 1) {
                                    onOptionsChange(options.copy(copies = (options.copies - 1).coerceAtLeast(1)))
                                },
                            contentAlignment = Alignment.Center
                        ) {
                            Text("−", fontSize = 20.sp, fontWeight = FontWeight.Medium, color = if (options.copies > 1) TextPrimary else TextSecondary)
                        }
                        Text(
                            "${options.copies}",
                            modifier = Modifier.padding(horizontal = 16.dp),
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 16.sp,
                            style = TabularNumStyle,
                            color = TextPrimary
                        )
                        Box(
                            modifier = Modifier
                                .size(width = 42.dp, height = 34.dp)
                                .clip(RoundedCornerShape(8.dp))
                                .background(CardWhite)
                                .clickable(enabled = options.copies < 20) {
                                    onOptionsChange(options.copy(copies = (options.copies + 1).coerceAtMost(20)))
                                },
                            contentAlignment = Alignment.Center
                        ) {
                            Text("+", fontSize = 20.sp, fontWeight = FontWeight.Medium, color = if (options.copies < 20) TextPrimary else TextSecondary)
                        }
                    }
                }

                HorizontalDivider(modifier = Modifier.padding(start = 16.dp), thickness = 0.5.dp, color = DividerHairline)

                AppleMenuRow(
                    title = "Paper Size",
                    valueText = options.paperSize.label,
                    items = PaperSize.values().toList(),
                    selectedItem = options.paperSize,
                    itemLabel = { it.label },
                    onSelect = { onOptionsChange(options.copy(paperSize = it)) }
                )

                if (hasRemoteServer || options.transport == TransportPreference.CLOUD_BRIDGE) {
                    HorizontalDivider(modifier = Modifier.padding(start = 16.dp), thickness = 0.5.dp, color = DividerHairline)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Send Via", fontSize = 16.sp, fontWeight = FontWeight.Medium, color = TextPrimary)
                        val isRemote = options.transport == TransportPreference.CLOUD_BRIDGE
                        AppleSegmentedControl(
                            items = listOf(false, true),
                            selected = isRemote,
                            label = { if (it) "Remote" else "USB Cable" },
                            onSelect = { remote ->
                                onOptionsChange(
                                    options.copy(
                                        transport = if (remote) TransportPreference.CLOUD_BRIDGE else TransportPreference.AUTO
                                    )
                                )
                            }
                        )
                    }
                }

                HorizontalDivider(modifier = Modifier.padding(start = 16.dp), thickness = 0.5.dp, color = DividerHairline)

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
                        Text("More Options", fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = AppleBlue)
                        val summary = buildString {
                            append(options.mediaType.label)
                            if (options.pageSet != PageSet.ALL) append(" · ${options.pageSet.label} pages")
                            if (options.pageOrder == PageOrder.REVERSE) append(" · Reverse")
                            if (options.pageRanges.isNotBlank()) append(" · p.${options.pageRanges}")
                        }
                        Text(summary, fontSize = 12.sp, color = TextSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    Spacer(Modifier.width(8.dp))
                    Icon(
                        imageVector = if (showMoreOptions) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                        contentDescription = null,
                        tint = AppleBlue
                    )
                }

                AnimatedVisibility(visible = showMoreOptions) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(SubPanelBg)
                    ) {
                        HorizontalDivider(thickness = 0.5.dp, color = DividerHairline)
                        AppleMenuRow(
                            title = "Paper Type",
                            valueText = options.mediaType.label,
                            items = MediaType.values().toList(),
                            selectedItem = options.mediaType,
                            itemLabel = { it.label },
                            onSelect = { onOptionsChange(options.copy(mediaType = it)) }
                        )

                        HorizontalDivider(modifier = Modifier.padding(start = 16.dp), thickness = 0.5.dp, color = DividerHairline)

                        Column(
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text("Pages", fontSize = 15.sp, fontWeight = FontWeight.Medium, color = TextPrimary)
                                AppleSegmentedControl(
                                    items = PageSet.values().toList(),
                                    selected = options.pageSet,
                                    label = { it.label },
                                    onSelect = { onOptionsChange(options.copy(pageSet = it)) }
                                )
                            }

                            if (options.pageSet == PageSet.ODD) {
                                Surface(color = AppleBlueTint, shape = RoundedCornerShape(10.dp)) {
                                    Text(
                                        "Two-sided printing: Prints odd pages first, then guides you to flip the paper stack.",
                                        fontSize = 12.sp,
                                        color = TextPrimary,
                                        modifier = Modifier.padding(10.dp),
                                        lineHeight = 17.sp
                                    )
                                }
                            }

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text("Order", fontSize = 15.sp, fontWeight = FontWeight.Medium, color = TextPrimary)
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
                                label = { Text("Specific Pages (e.g. 1-5, 8)") },
                                singleLine = true,
                                isError = rangeError != null,
                                supportingText = rangeError?.let { err ->
                                    { Text(err, color = AppleRed, fontSize = 12.sp) }
                                },
                                keyboardOptions = KeyboardOptions(
                                    keyboardType = KeyboardType.Ascii,
                                    imeAction = ImeAction.Done
                                ),
                                modifier = Modifier.fillMaxWidth(),
                                colors = OutlinedTextFieldDefaults.colors(
                                    focusedBorderColor = AppleBlue,
                                    unfocusedBorderColor = BorderInput,
                                    errorBorderColor = AppleRed
                                )
                            )
                        }

                        HorizontalDivider(modifier = Modifier.padding(start = 16.dp), thickness = 0.5.dp, color = DividerHairline)

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 10.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                "Fit Whole Page Inside Margins",
                                fontSize = 15.sp,
                                color = TextPrimary,
                                modifier = Modifier.weight(1f)
                            )
                            Spacer(Modifier.width(12.dp))
                            Switch(
                                checked = options.fitToPage,
                                onCheckedChange = { onOptionsChange(options.copy(fitToPage = it)) },
                                colors = SwitchDefaults.colors(
                                    checkedThumbColor = Color.White,
                                    checkedTrackColor = AppleGreen,
                                    uncheckedThumbColor = Color.White,
                                    uncheckedTrackColor = TrackFill,
                                    uncheckedBorderColor = Color.Transparent
                                )
                            )
                        }
                    }
                }
            }
        }

        // Primary CTA Button
        val usbReady = printer.usbAttached && printer.permissionGranted
        val isRemote = options.transport == TransportPreference.CLOUD_BRIDGE
        val canPrint = !busy && selectedDoc != null && rangeError == null && (isRemote || usbReady)
        val buttonLabel = when {
            isRemote && selectedDoc != null -> "Send to Remote Printer"
            selectedDoc == null -> "Select a PDF or Photo"
            rangeError != null -> "Fix Page Range"
            !printer.usbAttached -> "Connect Printer Cable"
            !printer.permissionGranted -> "Allow USB to Print"
            else -> "Print"
        }

        Button(
            onClick = onStartPrint,
            enabled = canPrint,
            colors = ButtonDefaults.buttonColors(
                containerColor = AppleBlue,
                contentColor = Color.White,
                disabledContainerColor = DividerHairline,
                disabledContentColor = TextSecondary
            ),
            contentPadding = PaddingValues(horizontal = 20.dp, vertical = 14.dp),
            modifier = Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = 54.dp),
            shape = RoundedCornerShape(14.dp)
        ) {
            Icon(Icons.Default.Print, contentDescription = null, modifier = Modifier.size(21.dp))
            Spacer(Modifier.width(10.dp))
            Text(buttonLabel, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
        }
        Spacer(Modifier.height(12.dp))
    }
}

@Composable
private fun HistoryTab(
    jobs: List<PrintJobHistoryItem>,
    logs: List<String>
) {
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
                "RECENT PRINTS",
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                color = TextSecondary,
                modifier = Modifier.padding(start = 4.dp)
            )
        }
        if (jobs.isEmpty()) {
            item {
                Card(
                    colors = CardDefaults.cardColors(containerColor = CardWhite),
                    shape = RoundedCornerShape(16.dp),
                    border = BorderStroke(0.5.dp, DividerHairline)
                ) {
                    Text(
                        "No prints yet. Pick a PDF or photo on the Print tab to begin.",
                        modifier = Modifier.padding(16.dp),
                        fontSize = 14.sp,
                        color = TextSecondary
                    )
                }
            }
        } else {
            items(jobs, key = { it.id }) { j ->
                val timeStr = remember(j.timestampMs) { timeFormat.format(Date(j.timestampMs)) }
                Card(
                    colors = CardDefaults.cardColors(containerColor = CardWhite),
                    shape = RoundedCornerShape(14.dp),
                    border = BorderStroke(0.5.dp, DividerHairline)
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
                                "done" -> AppleGreen
                                "error" -> AppleRed
                                else -> AppleBlue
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
                                    color = TextPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                                Spacer(Modifier.width(8.dp))
                                Text(timeStr, fontSize = 12.sp, color = TextSecondary, style = TabularNumStyle)
                            }
                            Text(j.summary, fontSize = 13.sp, color = TextSecondary, style = TabularNumStyle)
                            Text(j.detail, fontSize = 12.sp, color = if (j.status == "error") AppleRed else AppleGreen)
                        }
                    }
                }
            }
        }

        item {
            Spacer(Modifier.height(4.dp))
            Card(
                colors = CardDefaults.cardColors(containerColor = CardWhite),
                shape = RoundedCornerShape(16.dp),
                border = BorderStroke(0.5.dp, DividerHairline)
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
                            "Technical USB Diagnostics (${logs.size})",
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Medium,
                            color = AppleBlue,
                            modifier = Modifier.weight(1f)
                        )
                        Icon(
                            imageVector = if (showLogs) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                            contentDescription = null,
                            tint = AppleBlue
                        )
                    }
                    AnimatedVisibility(visible = showLogs) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(CanvasBg)
                                .padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            if (logs.isEmpty()) {
                                Text("Waiting for USB events...", fontSize = 12.sp, color = TextSecondary, fontFamily = FontFamily.Monospace)
                            } else {
                                logs.asReversed().forEach { line ->
                                    Text(line, fontSize = 11.sp, color = TextPrimary, fontFamily = FontFamily.Monospace)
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
    options: PrintOptions,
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
    onOpenPrintSettings: () -> Unit
) {
    var showRemoteServer by remember {
        mutableStateOf(draft.httpBaseUrl.isNotBlank() || draft.wsUrl.isNotBlank() || bridgeRunning)
    }
    var showUsbAdvanced by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .imePadding()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Reassuring USB Plug & Print highlight
        Surface(
            color = AppleBlueTint,
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(modifier = Modifier.padding(14.dp), verticalAlignment = Alignment.Top) {
                Icon(Icons.Default.Info, contentDescription = null, tint = AppleBlue, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(10.dp))
                Text(
                    "For everyday USB-C printing from this phone, just plug in the cable — no Wi-Fi, IP address, or account needed.",
                    fontSize = 13.sp,
                    color = TextPrimary,
                    lineHeight = 19.sp
                )
            }
        }

        // Print Directly From Other Apps
        Card(
            colors = CardDefaults.cardColors(containerColor = CardWhite),
            shape = RoundedCornerShape(16.dp),
            border = BorderStroke(0.5.dp, DividerHairline)
        ) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Print From Other Apps", fontWeight = FontWeight.SemiBold, fontSize = 16.sp, color = TextPrimary)
                Text(
                    "In WhatsApp, Chrome, Files, or Gallery, tap Share → Canon G2770 Print. You can also enable System Printing below to use Android's built-in Print button.",
                    fontSize = 14.sp,
                    color = TextSecondary,
                    lineHeight = 20.sp
                )
                Button(
                    onClick = onOpenPrintSettings,
                    colors = ButtonDefaults.buttonColors(containerColor = AppleBlue),
                    shape = RoundedCornerShape(12.dp),
                    contentPadding = PaddingValues(vertical = 12.dp, horizontal = 16.dp),
                    modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = 46.dp)
                ) {
                    Text("Open Phone Print Settings", fontWeight = FontWeight.SemiBold)
                }
            }
        }

        // Collapsible Optional Remote / Wireless Print Relay
        Card(
            colors = CardDefaults.cardColors(containerColor = CardWhite),
            shape = RoundedCornerShape(16.dp),
            border = BorderStroke(0.5.dp, DividerHairline)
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
                        Icon(Icons.Default.Wifi, contentDescription = null, tint = AppleBlue, modifier = Modifier.size(20.dp))
                        Spacer(Modifier.width(10.dp))
                        Column {
                            Text("Optional: Remote Print Server", fontWeight = FontWeight.SemiBold, fontSize = 15.sp, color = TextPrimary)
                            Text("Print over Wi-Fi using a companion server", fontSize = 12.sp, color = TextSecondary)
                        }
                    }
                    Icon(
                        imageVector = if (showRemoteServer) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                        contentDescription = null,
                        tint = TextSecondary
                    )
                }

                AnimatedVisibility(visible = showRemoteServer) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(SubPanelBg)
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Surface(color = CardWhite, shape = RoundedCornerShape(10.dp), border = BorderStroke(0.5.dp, DividerHairline), modifier = Modifier.fillMaxWidth()) {
                            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(
                                    text = if (phoneIp != null) "This Phone's Wi-Fi IP: $phoneIp" else "Wi-Fi IP: Not connected to Wi-Fi",
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.Medium,
                                    style = TabularNumStyle,
                                    color = TextPrimary
                                )
                                if (!lanDiscoveryNote.isNullOrBlank()) {
                                    Text(lanDiscoveryNote, fontSize = 12.sp, color = TextSecondary)
                                }
                            }
                        }

                        Button(
                            onClick = onScanForServer,
                            enabled = !isScanningServer,
                            colors = ButtonDefaults.buttonColors(containerColor = AppleBlue),
                            shape = RoundedCornerShape(12.dp),
                            contentPadding = PaddingValues(vertical = 12.dp, horizontal = 16.dp),
                            modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = 46.dp)
                        ) {
                            if (isScanningServer) {
                                CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp, color = Color.White)
                                Spacer(Modifier.width(8.dp))
                                Text("Scanning Wi-Fi...")
                            } else {
                                Icon(Icons.Default.Search, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(8.dp))
                                Text("Find Server on Wi-Fi", fontWeight = FontWeight.SemiBold)
                            }
                        }

                        HorizontalDivider(thickness = 0.5.dp, color = DividerHairline)

                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Default.Cloud, contentDescription = null, tint = AppleBlue, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(8.dp))
                            Text("Status: $bridgeStatusText", fontSize = 13.sp, color = TextSecondary)
                        }

                        OutlinedTextField(
                            value = draft.httpBaseUrl,
                            onValueChange = { onDraftChange(draft.copy(httpBaseUrl = it)) },
                            label = { Text("Remote Server URL") },
                            placeholder = { Text("http://<server-ip>:8080") },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Next),
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                            colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = AppleBlue, unfocusedBorderColor = BorderInput)
                        )
                        OutlinedTextField(
                            value = draft.httpUsername,
                            onValueChange = { onDraftChange(draft.copy(httpUsername = it)) },
                            label = { Text("Username") },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Text, imeAction = ImeAction.Next),
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                            colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = AppleBlue, unfocusedBorderColor = BorderInput)
                        )
                        OutlinedTextField(
                            value = draft.httpPassword,
                            onValueChange = { onDraftChange(draft.copy(httpPassword = it)) },
                            label = { Text("Password") },
                            visualTransformation = PasswordVisualTransformation(),
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Next),
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                            colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = AppleBlue, unfocusedBorderColor = BorderInput)
                        )
                        OutlinedTextField(
                            value = draft.wsUrl,
                            onValueChange = { onDraftChange(draft.copy(wsUrl = it)) },
                            label = { Text("Relay WebSocket URL") },
                            placeholder = { Text("ws://<server-ip>:8080/ws/device") },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Next),
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                            colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = AppleBlue, unfocusedBorderColor = BorderInput)
                        )
                        OutlinedTextField(
                            value = draft.deviceId,
                            onValueChange = { onDraftChange(draft.copy(deviceId = it)) },
                            label = { Text("Printer ID") },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii, imeAction = ImeAction.Next),
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                            colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = AppleBlue, unfocusedBorderColor = BorderInput)
                        )
                        OutlinedTextField(
                            value = draft.deviceToken,
                            onValueChange = { onDraftChange(draft.copy(deviceToken = it)) },
                            label = { Text("Access Key") },
                            visualTransformation = PasswordVisualTransformation(),
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done),
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                            colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = AppleBlue, unfocusedBorderColor = BorderInput)
                        )

                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(
                                onClick = { onSaveSettings(draft) },
                                shape = RoundedCornerShape(12.dp),
                                border = BorderStroke(1.dp, BorderInput),
                                modifier = Modifier.weight(1f)
                            ) { Text("Save", color = AppleBlue, fontWeight = FontWeight.Medium) }
                            Button(
                                onClick = {
                                    onSaveSettings(draft)
                                    onToggleBridge(!bridgeRunning)
                                },
                                colors = ButtonDefaults.buttonColors(containerColor = if (bridgeRunning) AppleRed else AppleBlue),
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier.weight(1f)
                            ) { Text(if (bridgeRunning) "Turn Off" else "Turn On", fontWeight = FontWeight.SemiBold) }
                        }
                    }
                }
            }
        }

        // Collapsible Advanced USB Compatibility
        Card(
            colors = CardDefaults.cardColors(containerColor = CardWhite),
            shape = RoundedCornerShape(16.dp),
            border = BorderStroke(0.5.dp, DividerHairline)
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { showUsbAdvanced = !showUsbAdvanced }
                        .padding(16.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Advanced USB Compatibility", fontWeight = FontWeight.SemiBold, fontSize = 15.sp, color = TextPrimary)
                        Text("Mode: ${options.transport.label}", fontSize = 12.sp, color = TextSecondary)
                    }
                    Icon(
                        imageVector = if (showUsbAdvanced) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                        contentDescription = null,
                        tint = TextSecondary
                    )
                }

                AnimatedVisibility(visible = showUsbAdvanced) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(SubPanelBg)
                    ) {
                        HorizontalDivider(thickness = 0.5.dp, color = DividerHairline)
                        AppleMenuRow(
                            title = "USB Protocol",
                            valueText = options.transport.label,
                            items = TransportPreference.values().toList(),
                            selectedItem = options.transport,
                            itemLabel = { it.label },
                            onSelect = { onOptionsChange(options.copy(transport = it)) }
                        )
                        HorizontalDivider(modifier = Modifier.padding(start = 16.dp), thickness = 0.5.dp, color = DividerHairline)
                        Column(modifier = Modifier.padding(16.dp)) {
                            OutlinedButton(
                                onClick = onResetPrinterConnection,
                                enabled = printer.usbAttached && printer.permissionGranted,
                                shape = RoundedCornerShape(12.dp),
                                border = BorderStroke(1.dp, BorderInput),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(
                                    "Reset Printer Connection",
                                    color = if (printer.usbAttached && printer.permissionGranted) AppleBlue else TextSecondary,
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
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(10.dp))
            .background(TrackFill)
            .padding(2.dp),
        horizontalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        items.forEach { item ->
            val isSel = item == selected
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .background(if (isSel) CardWhite else Color.Transparent)
                    .clickable { onSelect(item) }
                    .padding(horizontal = 12.dp, vertical = 7.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    label(item),
                    fontSize = 13.sp,
                    fontWeight = if (isSel) FontWeight.SemiBold else FontWeight.Medium,
                    color = if (isSel) TextPrimary else TextSecondary,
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
                color = TextPrimary,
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
                    color = TextSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.End,
                    modifier = Modifier.widthIn(max = 200.dp)
                )
                Spacer(Modifier.width(4.dp))
                Icon(Icons.Default.ChevronRight, contentDescription = null, tint = TextSecondary, modifier = Modifier.size(18.dp))
            }
        }
        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
            modifier = Modifier.background(CardWhite)
        ) {
            items.forEach { item ->
                val isSelected = item == selectedItem
                DropdownMenuItem(
                    text = {
                        Text(
                            itemLabel(item),
                            color = if (isSelected) AppleBlue else TextPrimary,
                            fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal
                        )
                    },
                    trailingIcon = if (isSelected) {
                        { Icon(Icons.Default.Check, contentDescription = null, tint = AppleBlue, modifier = Modifier.size(18.dp)) }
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
