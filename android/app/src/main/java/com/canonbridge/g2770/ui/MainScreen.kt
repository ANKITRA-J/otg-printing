package com.canonbridge.g2770.ui

import android.graphics.Bitmap
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ChevronLeft
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Print
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.RestartAlt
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
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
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
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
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

// Clean Apple iOS Light Print Sheet palette
private val CanvasBg = Color(0xFFF2F2F7)
private val CardWhite = Color(0xFFFFFFFF)
private val TrackFill = Color(0xFFE9E9EE)
private val DividerHairline = Color(0xFFE5E5EA)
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
    outline = DividerHairline
)

data class PrintProgressUi(
    val active: Boolean = false,
    val progress: Float = 0f,
    val label: String = ""
)

data class BridgeSettingsUi(
    val wsUrl: String = "",
    val deviceId: String = "device1",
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
    showDuplexStep2Dialog: Boolean,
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
    onSoftResetPrinter: () -> Unit,
    onPrintTestPage: () -> Unit,
    onPreviewPageChange: (Int) -> Unit,
    onOptionsChange: (PrintOptions) -> Unit,
    onStartPrint: () -> Unit,
    onCancelPrint: () -> Unit,
    onDismissDuplexDialog: () -> Unit,
    onConfirmEvenStep: () -> Unit,
    onSaveBridgeSettings: (BridgeSettingsUi) -> Unit,
    onToggleBridgeService: (Boolean) -> Unit,
    onScanForServer: () -> Unit,
    onOpenSystemPrintSettings: () -> Unit
) {
    MaterialTheme(colorScheme = AppleLightColors) {
        var selectedTab by remember { mutableIntStateOf(0) }

        Scaffold(
            containerColor = CanvasBg,
            topBar = {
                Surface(color = CardWhite, shadowElevation = 0.dp) {
                    Column {
                        TopAppBar(
                            title = {
                                Column {
                                    Text(
                                        "Canon G2770",
                                        fontWeight = FontWeight.SemiBold,
                                        fontSize = 20.sp,
                                        color = TextPrimary
                                    )
                                    Text(
                                        when {
                                            printer.usbAttached && printer.permissionGranted -> "Connected via USB-C"
                                            printer.usbAttached -> "Waiting for USB Permission"
                                            else -> "Plug Printer Cable to Start"
                                        },
                                        fontSize = 12.sp,
                                        color = if (printer.usbAttached && printer.permissionGranted) AppleGreen else TextSecondary
                                    )
                                }
                            },
                            colors = TopAppBarDefaults.topAppBarColors(containerColor = CardWhite),
                            actions = {
                                IconButton(onClick = onRefreshPrinter) {
                                    Icon(Icons.Default.Refresh, contentDescription = "Refresh printer", tint = AppleBlue)
                                }
                                IconButton(
                                    onClick = onSoftResetPrinter,
                                    enabled = printer.usbAttached && printer.permissionGranted
                                ) {
                                    Icon(
                                        Icons.Default.RestartAlt,
                                        contentDescription = "Reset printer",
                                        tint = if (printer.usbAttached && printer.permissionGranted) TextSecondary else DividerHairline
                                    )
                                }
                            }
                        )
                        HorizontalDivider(thickness = 0.5.dp, color = DividerHairline)
                    }
                }
            },
            bottomBar = {
                Surface(color = CardWhite) {
                    Column {
                        HorizontalDivider(thickness = 0.5.dp, color = DividerHairline)
                        NavigationBar(containerColor = CardWhite, tonalElevation = 0.dp) {
                            NavigationBarItem(
                                selected = selectedTab == 0,
                                onClick = { selectedTab = 0 },
                                icon = { Icon(Icons.Default.Print, contentDescription = null) },
                                label = { Text("Print", fontWeight = if (selectedTab == 0) FontWeight.SemiBold else FontWeight.Normal) },
                                colors = NavigationBarItemDefaults.colors(
                                    selectedIconColor = AppleBlue,
                                    selectedTextColor = AppleBlue,
                                    indicatorColor = AppleBlueTint,
                                    unselectedIconColor = TextSecondary,
                                    unselectedTextColor = TextSecondary
                                )
                            )
                            NavigationBarItem(
                                selected = selectedTab == 1,
                                onClick = { selectedTab = 1 },
                                icon = { Icon(Icons.AutoMirrored.Filled.List, contentDescription = null) },
                                label = { Text("Activity", fontWeight = if (selectedTab == 1) FontWeight.SemiBold else FontWeight.Normal) },
                                colors = NavigationBarItemDefaults.colors(
                                    selectedIconColor = AppleBlue,
                                    selectedTextColor = AppleBlue,
                                    indicatorColor = AppleBlueTint,
                                    unselectedIconColor = TextSecondary,
                                    unselectedTextColor = TextSecondary
                                )
                            )
                            NavigationBarItem(
                                selected = selectedTab == 2,
                                onClick = { selectedTab = 2 },
                                icon = { Icon(Icons.Default.Settings, contentDescription = null) },
                                label = { Text("Setup", fontWeight = if (selectedTab == 2) FontWeight.SemiBold else FontWeight.Normal) },
                                colors = NavigationBarItemDefaults.colors(
                                    selectedIconColor = AppleBlue,
                                    selectedTextColor = AppleBlue,
                                    indicatorColor = AppleBlueTint,
                                    unselectedIconColor = TextSecondary,
                                    unselectedTextColor = TextSecondary
                                )
                            )
                        }
                    }
                }
            }
        ) { innerPadding ->
            Column(
                modifier = Modifier
                    .padding(innerPadding)
                    .fillMaxSize()
            ) {
                PrinterStatusCard(
                    printer = printer,
                    onGrantPermission = onGrantUsbPermission,
                    onTestPage = onPrintTestPage,
                    busy = printProgress.active
                )

                when (selectedTab) {
                    0 -> PrintTab(
                        printer = printer,
                        selectedDoc = selectedDoc,
                        previewBitmap = previewBitmap,
                        previewPageIndex = previewPageIndex,
                        options = options,
                        printProgress = printProgress,
                        lastStatusMessage = lastStatusMessage,
                        onPickFile = onPickFile,
                        onPreviewPageChange = onPreviewPageChange,
                        onOptionsChange = onOptionsChange,
                        onStartPrint = onStartPrint,
                        onCancelPrint = onCancelPrint
                    )
                    1 -> ActivityTab(jobs = jobs, logs = logs)
                    2 -> SetupTab(
                        settings = bridgeSettings,
                        bridgeRunning = bridgeRunning,
                        bridgeStatusText = bridgeStatusText,
                        phoneIp = phoneIp,
                        isScanningServer = isScanningServer,
                        lanDiscoveryNote = lanDiscoveryNote,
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
                            color = TextPrimary
                        )
                    },
                    text = {
                        Text(
                            "1. Take the printed pages from the output tray.\n" +
                                "2. Place the stack face-down back into the rear paper tray.\n" +
                                "3. Tap 'Print Back Sides' below, then tap Print Now.",
                            color = TextSecondary,
                            fontSize = 15.sp,
                            lineHeight = 22.sp
                        )
                    },
                    confirmButton = {
                        Button(
                            onClick = onConfirmEvenStep,
                            colors = ButtonDefaults.buttonColors(containerColor = AppleBlue)
                        ) {
                            Text("Print Back Sides")
                        }
                    },
                    dismissButton = {
                        TextButton(onClick = onDismissDuplexDialog) {
                            Text("Done", color = TextSecondary)
                        }
                    }
                )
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

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 10.dp),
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
                            .size(36.dp)
                            .clip(CircleShape)
                            .background(badgeBg),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = if (isReady) Icons.Default.CheckCircle else Icons.Default.Usb,
                            contentDescription = null,
                            tint = badgeFg,
                            modifier = Modifier.size(20.dp)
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
                                needsPerm -> "Tap the blue button to let this app print"
                                printer.stateReasons.isNotBlank() -> printer.stateReasons
                                else -> printer.deviceName.ifBlank { "Canon PIXMA G2770" }
                            },
                            fontSize = 13.sp,
                            color = TextSecondary,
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
                            border = BorderStroke(1.dp, DividerHairline),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                        ) {
                            Text("Test Print", fontSize = 13.sp, color = AppleBlue, fontWeight = FontWeight.Medium)
                        }
                    }
                }
            }

            if (printer.markerNames.isNotEmpty() && printer.markerLevels.size == printer.markerNames.size) {
                Spacer(Modifier.height(12.dp))
                HorizontalDivider(thickness = 0.5.dp, color = DividerHairline)
                Spacer(Modifier.height(10.dp))
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    printer.markerNames.zip(printer.markerLevels).take(6).chunked(4).forEach { rowItems ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            rowItems.forEach { (name, rawLvl) ->
                                val shortName = name.take(10)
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
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PrintTab(
    printer: PrinterSnapshot,
    selectedDoc: DocumentPrintPipeline.DocumentMetadata?,
    previewBitmap: Bitmap?,
    previewPageIndex: Int,
    options: PrintOptions,
    printProgress: PrintProgressUi,
    lastStatusMessage: String?,
    onPickFile: () -> Unit,
    onPreviewPageChange: (Int) -> Unit,
    onOptionsChange: (PrintOptions) -> Unit,
    onStartPrint: () -> Unit,
    onCancelPrint: () -> Unit
) {
    var showMoreOptions by remember { mutableStateOf(false) }
    val highlightStep1 = selectedDoc == null

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Step 1: Choose Document / Preview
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
                            text = selectedDoc?.displayName ?: "Choose a PDF or Photo",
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
                            "Or open any file & tap Share → Canon G2770"
                        }
                        Text(sub, fontSize = 13.sp, color = TextSecondary)
                    }
                    Icon(Icons.Default.ChevronRight, contentDescription = null, tint = TextSecondary)
                }

                if (previewBitmap != null) {
                    Spacer(Modifier.height(12.dp))
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(220.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(CanvasBg)
                            .padding(10.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Surface(
                            color = Color.White,
                            shadowElevation = 2.dp,
                            shape = RoundedCornerShape(4.dp)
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
                                .padding(top = 8.dp),
                            horizontalArrangement = Arrangement.Center,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            OutlinedButton(
                                onClick = { onPreviewPageChange((previewPageIndex - 1).coerceAtLeast(0)) },
                                enabled = previewPageIndex > 0,
                                shape = RoundedCornerShape(18.dp),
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
                                modifier = Modifier.padding(horizontal = 14.dp)
                            )
                            OutlinedButton(
                                onClick = { onPreviewPageChange((previewPageIndex + 1).coerceAtMost(selectedDoc.pageCount - 1)) },
                                enabled = previewPageIndex < selectedDoc.pageCount - 1,
                                shape = RoundedCornerShape(18.dp),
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

        // Step 2: Clean Apple-style Grouped Print Options (No DPI clutter)
        Card(
            colors = CardDefaults.cardColors(containerColor = CardWhite),
            shape = RoundedCornerShape(16.dp),
            border = BorderStroke(0.5.dp, DividerHairline),
            elevation = CardDefaults.cardElevation(defaultElevation = 0.dp)
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                // Color Segmented Row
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

                // Copies Stepper Row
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

                // Paper Size Row
                AppleMenuRow(
                    title = "Paper Size",
                    valueText = options.paperSize.label,
                    items = PaperSize.values().toList(),
                    itemLabel = { it.label },
                    onSelect = { onOptionsChange(options.copy(paperSize = it)) }
                )

                HorizontalDivider(modifier = Modifier.padding(start = 16.dp), thickness = 0.5.dp, color = DividerHairline)

                // Expandable Advanced Options (keeps first screen calm and readable for anyone)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { showMoreOptions = !showMoreOptions }
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column {
                        Text("Two-Sided, Pages & Paper Type", fontSize = 15.sp, fontWeight = FontWeight.Medium, color = AppleBlue)
                        val summary = buildString {
                            append(options.mediaType.label)
                            if (options.pageSet != PageSet.ALL) append(" · ${options.pageSet.label}")
                            if (options.pageRanges.isNotBlank()) append(" · p.${options.pageRanges}")
                        }
                        Text(summary, fontSize = 12.sp, color = TextSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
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
                            .background(Color(0xFFFAFAFC))
                    ) {
                        HorizontalDivider(thickness = 0.5.dp, color = DividerHairline)
                        AppleMenuRow(
                            title = "Paper Type",
                            valueText = options.mediaType.label,
                            items = MediaType.values().toList(),
                            itemLabel = { it.label },
                            onSelect = { onOptionsChange(options.copy(mediaType = it)) }
                        )
                        HorizontalDivider(modifier = Modifier.padding(start = 16.dp), thickness = 0.5.dp, color = DividerHairline)
                        Column(
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text("Two-Sided Helper & Page Order", fontSize = 13.sp, color = TextSecondary, fontWeight = FontWeight.Medium)
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                PageSet.values().forEach { ps ->
                                    FilterChip(
                                        selected = options.pageSet == ps,
                                        onClick = { onOptionsChange(options.copy(pageSet = ps)) },
                                        label = { Text(ps.label) },
                                        colors = FilterChipDefaults.filterChipColors(
                                            selectedContainerColor = AppleBlue,
                                            selectedLabelColor = Color.White
                                        )
                                    )
                                }
                                PageOrder.values().forEach { ord ->
                                    FilterChip(
                                        selected = options.pageOrder == ord,
                                        onClick = { onOptionsChange(options.copy(pageOrder = ord)) },
                                        label = { Text("Order: ${ord.label}") },
                                        colors = FilterChipDefaults.filterChipColors(
                                            selectedContainerColor = AppleBlue,
                                            selectedLabelColor = Color.White
                                        )
                                    )
                                }
                            }
                            OutlinedTextField(
                                value = options.pageRanges,
                                onValueChange = { onOptionsChange(options.copy(pageRanges = it)) },
                                label = { Text("Specific Pages (e.g. 1-5, 8)") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth(),
                                colors = OutlinedTextFieldDefaults.colors(
                                    focusedBorderColor = AppleBlue,
                                    unfocusedBorderColor = DividerHairline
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
                            Text("Fit Whole Page Inside Margins", fontSize = 15.sp, color = TextPrimary)
                            Switch(
                                checked = options.fitToPage,
                                onCheckedChange = { onOptionsChange(options.copy(fitToPage = it)) },
                                colors = SwitchDefaults.colors(checkedThumbColor = Color.White, checkedTrackColor = AppleGreen)
                            )
                        }
                        HorizontalDivider(modifier = Modifier.padding(start = 16.dp), thickness = 0.5.dp, color = DividerHairline)
                        AppleMenuRow(
                            title = "Connection Mode",
                            valueText = options.transport.label,
                            items = TransportPreference.values().toList(),
                            itemLabel = { it.label },
                            onSelect = { onOptionsChange(options.copy(transport = it)) }
                        )
                    }
                }
            }
        }

        // Primary Action CTA
        if (printProgress.active) {
            Card(
                colors = CardDefaults.cardColors(containerColor = CardWhite),
                shape = RoundedCornerShape(16.dp),
                border = BorderStroke(1.dp, AppleBlue)
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text(printProgress.label, fontSize = 15.sp, color = AppleBlue, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(10.dp))
                    LinearProgressIndicator(
                        progress = { printProgress.progress.coerceIn(0f, 1f) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(6.dp)
                            .clip(RoundedCornerShape(3.dp)),
                        color = AppleBlue,
                        trackColor = TrackFill
                    )
                    Spacer(Modifier.height(12.dp))
                    Button(
                        onClick = onCancelPrint,
                        colors = ButtonDefaults.buttonColors(containerColor = AppleRed),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                    ) {
                        Text("Stop Printing", fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        } else {
            val usbReady = printer.usbAttached && printer.permissionGranted
            val canPrint = selectedDoc != null && (options.transport == TransportPreference.CLOUD_BRIDGE || usbReady)
            val buttonLabel = when {
                options.transport == TransportPreference.CLOUD_BRIDGE && selectedDoc != null -> "Send to Bridge Server"
                selectedDoc == null -> "Choose a PDF or Photo Above"
                !printer.usbAttached -> "Connect USB Printer Cable"
                !printer.permissionGranted -> "Tap 'Allow USB' Above First"
                else -> "Print Now"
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
                modifier = Modifier
                    .fillMaxWidth()
                    .height(56.dp),
                shape = RoundedCornerShape(16.dp)
            ) {
                Icon(Icons.Default.Print, contentDescription = null, modifier = Modifier.size(22.dp))
                Spacer(Modifier.width(10.dp))
                Text(buttonLabel, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
            }
        }

        if (!lastStatusMessage.isNullOrBlank()) {
            val isErr = lastStatusMessage.startsWith("Error", ignoreCase = true) ||
                lastStatusMessage.startsWith("Failed", ignoreCase = true)
            Surface(
                color = if (isErr) AppleRedTint else AppleBlueTint,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    lastStatusMessage,
                    fontSize = 13.sp,
                    color = if (isErr) AppleRed else TextPrimary,
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                    textAlign = TextAlign.Center
                )
            }
        }
        Spacer(Modifier.height(14.dp))
    }
}

@Composable
private fun ActivityTab(
    jobs: List<PrintJobHistoryItem>,
    logs: List<String>
) {
    var showLogs by remember { mutableStateOf(false) }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
        contentPadding = PaddingValues(vertical = 8.dp)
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
                        "No prints yet. Pick a PDF or photo on the Print tab or tap Test Print above.",
                        modifier = Modifier.padding(16.dp),
                        fontSize = 14.sp,
                        color = TextSecondary
                    )
                }
            }
        } else {
            items(jobs, key = { it.id }) { j ->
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
                            Text(j.title, fontWeight = FontWeight.SemiBold, fontSize = 15.sp, color = TextPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(j.summary, fontSize = 13.sp, color = TextSecondary)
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
                        Text("Technical USB Diagnostics (${logs.size})", fontSize = 15.sp, fontWeight = FontWeight.Medium, color = AppleBlue)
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
    settings: BridgeSettingsUi,
    bridgeRunning: Boolean,
    bridgeStatusText: String,
    phoneIp: String?,
    isScanningServer: Boolean,
    lanDiscoveryNote: String?,
    onSaveSettings: (BridgeSettingsUi) -> Unit,
    onToggleBridge: (Boolean) -> Unit,
    onScanForServer: () -> Unit,
    onOpenPrintSettings: () -> Unit
) {
    var draft by remember(settings) { mutableStateOf(settings) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Reassuring highlight for everyday users
        Surface(
            color = AppleBlueTint,
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(modifier = Modifier.padding(14.dp), verticalAlignment = Alignment.Top) {
                Icon(Icons.Default.Info, contentDescription = null, tint = AppleBlue, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(10.dp))
                Text(
                    "For normal USB-C printing from this phone, no Wi-Fi, server, or IP address is needed.",
                    fontSize = 13.sp,
                    color = TextPrimary,
                    lineHeight = 19.sp
                )
            }
        }

        // System Print Service Card
        Card(
            colors = CardDefaults.cardColors(containerColor = CardWhite),
            shape = RoundedCornerShape(16.dp),
            border = BorderStroke(0.5.dp, DividerHairline)
        ) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Print Directly From Other Apps", fontWeight = FontWeight.SemiBold, fontSize = 16.sp, color = TextPrimary)
                Text(
                    "Turn on 'Canon G2770 Print' once in Android Printing Settings so you can print directly inside WhatsApp, Chrome, Files, and Photos.",
                    fontSize = 14.sp,
                    color = TextSecondary,
                    lineHeight = 20.sp
                )
                Button(
                    onClick = onOpenPrintSettings,
                    colors = ButtonDefaults.buttonColors(containerColor = AppleBlue),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth().height(46.dp)
                ) {
                    Text("Open Phone Print Settings", fontWeight = FontWeight.SemiBold)
                }
            }
        }

        // Auto IP & LAN Bridge Card (No personal IPs baked in!)
        Card(
            colors = CardDefaults.cardColors(containerColor = CardWhite),
            shape = RoundedCornerShape(16.dp),
            border = BorderStroke(0.5.dp, DividerHairline)
        ) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.Wifi, contentDescription = null, tint = AppleBlue)
                    Spacer(Modifier.width(8.dp))
                    Text("Phone Wi-Fi & Bridge Server", fontWeight = FontWeight.SemiBold, fontSize = 16.sp, color = TextPrimary)
                }
                Surface(color = CanvasBg, shape = RoundedCornerShape(10.dp), modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            text = if (phoneIp != null) "This Phone's Wi-Fi IP: $phoneIp" else "Wi-Fi IP: Not connected to Wi-Fi",
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Medium,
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
                    modifier = Modifier.fillMaxWidth().height(46.dp)
                ) {
                    if (isScanningServer) {
                        CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp, color = Color.White)
                        Spacer(Modifier.width(8.dp))
                        Text("Scanning Wi-Fi for Server...")
                    } else {
                        Icon(Icons.Default.Search, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("Auto-Find Bridge Server on Wi-Fi", fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }

        // Optional USB Relay Mode
        Card(
            colors = CardDefaults.cardColors(containerColor = CardWhite),
            shape = RoundedCornerShape(16.dp),
            border = BorderStroke(0.5.dp, DividerHairline)
        ) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.Cloud, contentDescription = null, tint = AppleBlue)
                    Spacer(Modifier.width(8.dp))
                    Text("Optional Remote Server & Relay", fontWeight = FontWeight.SemiBold, fontSize = 16.sp, color = TextPrimary)
                }
                Text(
                    "Status: $bridgeStatusText",
                    fontSize = 13.sp,
                    color = TextSecondary
                )
                OutlinedTextField(
                    value = draft.wsUrl,
                    onValueChange = { draft = draft.copy(wsUrl = it) },
                    label = { Text("Relay WebSocket URL") },
                    placeholder = { Text("ws://<server-ip>:8080/ws/device") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = draft.deviceId,
                        onValueChange = { draft = draft.copy(deviceId = it) },
                        label = { Text("Device ID") },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                    OutlinedTextField(
                        value = draft.deviceToken,
                        onValueChange = { draft = draft.copy(deviceToken = it) },
                        label = { Text("Device Token") },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                }
                OutlinedTextField(
                    value = draft.httpBaseUrl,
                    onValueChange = { draft = draft.copy(httpBaseUrl = it) },
                    label = { Text("Remote Print Server URL") },
                    placeholder = { Text("https://print.yourdomain.com or http://<ip>:8080") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = draft.httpUsername,
                        onValueChange = { draft = draft.copy(httpUsername = it) },
                        label = { Text("Username") },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                    OutlinedTextField(
                        value = draft.httpPassword,
                        onValueChange = { draft = draft.copy(httpPassword = it) },
                        label = { Text("Password") },
                        visualTransformation = PasswordVisualTransformation(),
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = { onSaveSettings(draft) },
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.weight(1f)
                    ) { Text("Save", color = AppleBlue) }
                    Button(
                        onClick = {
                            onSaveSettings(draft)
                            onToggleBridge(!bridgeRunning)
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = if (bridgeRunning) AppleRed else AppleBlue),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.weight(1f)
                    ) { Text(if (bridgeRunning) "Stop Relay" else "Start Relay") }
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
                    .padding(horizontal = 14.dp, vertical = 7.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    label(item),
                    fontSize = 14.sp,
                    fontWeight = if (isSel) FontWeight.SemiBold else FontWeight.Medium,
                    color = if (isSel) TextPrimary else TextSecondary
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
            Text(title, fontSize = 16.sp, fontWeight = FontWeight.Medium, color = TextPrimary)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    valueText,
                    fontSize = 15.sp,
                    color = TextSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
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
                DropdownMenuItem(
                    text = { Text(itemLabel(item), color = TextPrimary) },
                    onClick = {
                        expanded = false
                        onSelect(item)
                    }
                )
            }
        }
    }
}
