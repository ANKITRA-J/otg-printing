package com.canonbridge.g2770.ui

import android.graphics.Bitmap
import android.net.Uri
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
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Cancel
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ChevronLeft
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.Print
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.UploadFile
import androidx.compose.material.icons.filled.Usb
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.MaterialTheme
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
import com.canonbridge.g2770.model.QualityMode
import com.canonbridge.g2770.model.TransportPreference
import com.canonbridge.g2770.render.DocumentPrintPipeline

private val BgDark = Color(0xFF0B1220)
private val CardDark = Color(0xFF151E31)
private val PanelDark = Color(0xFF0F172A)
private val BorderDark = Color(0xFF2A3750)
private val AccentSky = Color(0xFF38BDF8)
private val OkGreen = Color(0xFF22C55E)
private val WarnAmber = Color(0xFFF59E0B)
private val ErrRed = Color(0xFFEF4444)

private val AppColors = darkColorScheme(
    primary = AccentSky,
    onPrimary = Color(0xFF082F49),
    background = BgDark,
    surface = CardDark,
    surfaceVariant = PanelDark,
    onBackground = Color(0xFFF8FAFC),
    onSurface = Color(0xFFF8FAFC)
)

data class PrintProgressUi(
    val active: Boolean = false,
    val progress: Float = 0f,
    val label: String = ""
)

data class BridgeSettingsUi(
    val wsUrl: String = "ws://192.168.1.6:8080/ws/device",
    val deviceId: String = "device1",
    val deviceToken: String = "",
    val httpBaseUrl: String = "http://192.168.1.6:8080",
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
    onOpenSystemPrintSettings: () -> Unit
) {
    MaterialTheme(colorScheme = AppColors) {
        var selectedTab by remember { mutableIntStateOf(0) }

        Scaffold(
            containerColor = BgDark,
            topBar = {
                TopAppBar(
                    title = {
                        Column {
                            Text("Canon G2770 Native", fontWeight = FontWeight.Bold, fontSize = 18.sp)
                            Text(
                                if (printer.usbAttached) printer.vidPid.ifBlank { "USB Printer" } else "USB-C OTG & Bridge",
                                fontSize = 12.sp,
                                color = Color(0xFF94A3B8)
                            )
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(containerColor = CardDark),
                    actions = {
                        IconButton(onClick = onRefreshPrinter) {
                            Icon(Icons.Default.Refresh, contentDescription = "Refresh USB")
                        }
                        IconButton(onClick = onSoftResetPrinter, enabled = printer.usbAttached && printer.permissionGranted) {
                            Icon(Icons.Default.RestartAlt, contentDescription = "Reset Printer")
                        }
                    }
                )
            },
            bottomBar = {
                NavigationBar(containerColor = CardDark) {
                    NavigationBarItem(
                        selected = selectedTab == 0,
                        onClick = { selectedTab = 0 },
                        icon = { Icon(Icons.Default.Print, contentDescription = null) },
                        label = { Text("Print") }
                    )
                    NavigationBarItem(
                        selected = selectedTab == 1,
                        onClick = { selectedTab = 1 },
                        icon = { Icon(Icons.AutoMirrored.Filled.List, contentDescription = null) },
                        label = { Text("Queue & Logs") }
                    )
                    NavigationBarItem(
                        selected = selectedTab == 2,
                        onClick = { selectedTab = 2 },
                        icon = { Icon(Icons.Default.Settings, contentDescription = null) },
                        label = { Text("Bridge & System") }
                    )
                }
            }
        ) { innerPadding ->
            Column(
                modifier = Modifier
                    .padding(innerPadding)
                    .fillMaxSize()
            ) {
                PrinterBannerCard(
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
                    1 -> QueueAndLogsTab(jobs = jobs, logs = logs)
                    2 -> BridgeAndSystemTab(
                        settings = bridgeSettings,
                        bridgeRunning = bridgeRunning,
                        bridgeStatusText = bridgeStatusText,
                        onSaveSettings = onSaveBridgeSettings,
                        onToggleBridge = onToggleBridgeService,
                        onOpenPrintSettings = onOpenSystemPrintSettings
                    )
                }
            }

            if (showDuplexStep2Dialog) {
                AlertDialog(
                    onDismissRequest = onDismissDuplexDialog,
                    title = { Text("Step 1 (Odd Pages) Complete") },
                    text = {
                        Text(
                            "1. Take the printed stack from the front output tray.\n" +
                                "2. Place the sheets face-down with the top edge going back into the G2770 rear tray.\n" +
                                "3. Tap 'Switch to Even' (enable Reverse Order if page 1 is on top)."
                        )
                    },
                    confirmButton = {
                        Button(onClick = onConfirmEvenStep) {
                            Text("Switch to Even")
                        }
                    },
                    dismissButton = {
                        TextButton(onClick = onDismissDuplexDialog) {
                            Text("Close")
                        }
                    }
                )
            }
        }
    }
}

@Composable
private fun PrinterBannerCard(
    printer: PrinterSnapshot,
    onGrantPermission: () -> Unit,
    onTestPage: () -> Unit,
    busy: Boolean
) {
    val statusColor = when {
        !printer.usbAttached -> ErrRed
        !printer.permissionGranted -> WarnAmber
        printer.paperEmpty || printer.portError -> ErrRed
        else -> OkGreen
    }
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 8.dp),
        colors = CardDefaults.cardColors(containerColor = CardDark),
        shape = RoundedCornerShape(14.dp)
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                    Box(
                        modifier = Modifier
                            .size(10.dp)
                            .clip(CircleShape)
                            .background(statusColor)
                    )
                    Spacer(Modifier.width(8.dp))
                    Column {
                        Text(
                            text = when {
                                !printer.usbAttached -> "No USB Printer"
                                !printer.permissionGranted -> "USB Permission Needed"
                                printer.paperEmpty -> "Paper Empty!"
                                printer.portError -> "Printer Error (${printer.stateReasons})"
                                else -> printer.deviceName.ifBlank { "Canon G2770 Ready" }
                            },
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 14.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = printer.activeDetail,
                            fontSize = 11.sp,
                            color = Color(0xFF94A3B8),
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                Spacer(Modifier.width(8.dp))
                if (printer.usbAttached && !printer.permissionGranted) {
                    Button(
                        onClick = onGrantPermission,
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                    ) {
                        Text("Allow USB", fontSize = 12.sp)
                    }
                } else if (printer.usbAttached && printer.permissionGranted) {
                    OutlinedButton(
                        onClick = onTestPage,
                        enabled = !busy,
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)
                    ) {
                        Text("Test Page", fontSize = 12.sp)
                    }
                }
            }

            if (printer.markerNames.isNotEmpty() && printer.markerLevels.size == printer.markerNames.size) {
                Spacer(Modifier.height(8.dp))
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    printer.markerNames.zip(printer.markerLevels).take(6).chunked(4).forEach { rowItems ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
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
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        label,
                                        fontSize = 10.sp,
                                        color = Color(0xFFCBD5E1),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    LinearProgressIndicator(
                                        progress = { frac },
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(4.dp)
                                            .clip(RoundedCornerShape(2.dp)),
                                        color = AccentSky,
                                        trackColor = PanelDark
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
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 12.dp, vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        // File selector & live page preview
        Card(
            colors = CardDefaults.cardColors(containerColor = CardDark),
            shape = RoundedCornerShape(14.dp)
        ) {
            Column(modifier = Modifier.padding(14.dp)) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(PanelDark)
                        .border(1.dp, BorderDark, RoundedCornerShape(10.dp))
                        .clickable(onClick = onPickFile)
                        .padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(Icons.Default.UploadFile, contentDescription = null, tint = AccentSky, modifier = Modifier.size(28.dp))
                    Spacer(Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            selectedDoc?.displayName ?: "Tap to choose PDF, JPG, or PNG",
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 14.sp,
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
                            val typeTag = if (selectedDoc.isPdf) "PDF · ${selectedDoc.pageCount} pages ($selectedCount selected)" else "Image"
                            typeTag
                        } else {
                            "Or Share directly from Chrome, WhatsApp, or Gallery"
                        }
                        Text(sub, fontSize = 12.sp, color = Color(0xFF94A3B8))
                    }
                }

                if (previewBitmap != null) {
                    Spacer(Modifier.height(10.dp))
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(210.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(Color.White),
                        contentAlignment = Alignment.Center
                    ) {
                        Image(
                            bitmap = previewBitmap.asImageBitmap(),
                            contentDescription = "Page preview",
                            modifier = Modifier.fillMaxSize(),
                            contentScale = ContentScale.Fit
                        )
                    }
                    if (selectedDoc != null && selectedDoc.pageCount > 1) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 6.dp),
                            horizontalArrangement = Arrangement.Center,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            IconButton(
                                onClick = { onPreviewPageChange((previewPageIndex - 1).coerceAtLeast(0)) },
                                enabled = previewPageIndex > 0
                            ) {
                                Icon(Icons.Default.ChevronLeft, contentDescription = "Previous page")
                            }
                            Text(
                                "Page ${previewPageIndex + 1} / ${selectedDoc.pageCount}",
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Medium
                            )
                            IconButton(
                                onClick = { onPreviewPageChange((previewPageIndex + 1).coerceAtMost(selectedDoc.pageCount - 1)) },
                                enabled = previewPageIndex < selectedDoc.pageCount - 1
                            ) {
                                Icon(Icons.Default.ChevronRight, contentDescription = "Next page")
                            }
                        }
                    }
                }
            }
        }

        // Paper & Color settings
        Card(colors = CardDefaults.cardColors(containerColor = CardDark), shape = RoundedCornerShape(14.dp)) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("PAPER & QUALITY", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = Color(0xFFCBD5E1))

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    EnumDropdown(
                        label = "Paper Size",
                        valueText = options.paperSize.label,
                        items = PaperSize.values().toList(),
                        itemLabel = { it.label },
                        onSelect = { onOptionsChange(options.copy(paperSize = it)) },
                        modifier = Modifier.weight(1f)
                    )
                    EnumDropdown(
                        label = "Media Type",
                        valueText = options.mediaType.label,
                        items = MediaType.values().toList(),
                        itemLabel = { it.label },
                        onSelect = { onOptionsChange(options.copy(mediaType = it)) },
                        modifier = Modifier.weight(1f)
                    )
                }

                Text("Color Mode", fontSize = 12.sp, color = Color(0xFF94A3B8))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ColorMode.values().forEach { cm ->
                        FilterChip(
                            selected = options.colorMode == cm,
                            onClick = { onOptionsChange(options.copy(colorMode = cm)) },
                            label = { Text(cm.label) },
                            colors = FilterChipDefaults.filterChipColors(selectedContainerColor = AccentSky, selectedLabelColor = Color(0xFF082F49))
                        )
                    }
                    QualityMode.values().forEach { q ->
                        FilterChip(
                            selected = options.quality == q,
                            onClick = { onOptionsChange(options.copy(quality = q)) },
                            label = { Text("${q.dpi} DPI") },
                            colors = FilterChipDefaults.filterChipColors(selectedContainerColor = AccentSky, selectedLabelColor = Color(0xFF082F49))
                        )
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Copies", fontSize = 14.sp)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        OutlinedButton(
                            onClick = { onOptionsChange(options.copy(copies = (options.copies - 1).coerceAtLeast(1))) },
                            contentPadding = PaddingValues(0.dp),
                            modifier = Modifier.size(36.dp)
                        ) { Text("-") }
                        Text(
                            "${options.copies}",
                            modifier = Modifier.padding(horizontal = 14.dp),
                            fontWeight = FontWeight.Bold,
                            fontSize = 16.sp
                        )
                        OutlinedButton(
                            onClick = { onOptionsChange(options.copy(copies = (options.copies + 1).coerceAtMost(20))) },
                            contentPadding = PaddingValues(0.dp),
                            modifier = Modifier.size(36.dp)
                        ) { Text("+") }
                    }
                }
            }
        }

        // Manual Duplex & Page Ranges
        Card(colors = CardDefaults.cardColors(containerColor = CardDark), shape = RoundedCornerShape(14.dp)) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("PAGES & MANUAL DUPLEX", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = Color(0xFFCBD5E1))

                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    PageSet.values().forEach { ps ->
                        FilterChip(
                            selected = options.pageSet == ps,
                            onClick = { onOptionsChange(options.copy(pageSet = ps)) },
                            label = { Text(ps.label) },
                            colors = FilterChipDefaults.filterChipColors(selectedContainerColor = AccentSky, selectedLabelColor = Color(0xFF082F49))
                        )
                    }
                }

                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    PageOrder.values().forEach { ord ->
                        FilterChip(
                            selected = options.pageOrder == ord,
                            onClick = { onOptionsChange(options.copy(pageOrder = ord)) },
                            label = { Text("Order: ${ord.label}") },
                            colors = FilterChipDefaults.filterChipColors(selectedContainerColor = AccentSky, selectedLabelColor = Color(0xFF082F49))
                        )
                    }
                }

                OutlinedTextField(
                    value = options.pageRanges,
                    onValueChange = { onOptionsChange(options.copy(pageRanges = it)) },
                    label = { Text("Page Range (optional, e.g. 1-5, 8)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Fit to Page (no edge crop)", fontSize = 14.sp)
                    Switch(
                        checked = options.fitToPage,
                        onCheckedChange = { onOptionsChange(options.copy(fitToPage = it)) }
                    )
                }

                EnumDropdown(
                    label = "Transport Mode",
                    valueText = options.transport.label,
                    items = TransportPreference.values().toList(),
                    itemLabel = { it.label },
                    onSelect = { onOptionsChange(options.copy(transport = it)) },
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }

        // Action Bar
        if (printProgress.active) {
            Card(colors = CardDefaults.cardColors(containerColor = CardDark), shape = RoundedCornerShape(14.dp)) {
                Column(modifier = Modifier.padding(14.dp)) {
                    Text(printProgress.label, fontSize = 13.sp, color = AccentSky, fontWeight = FontWeight.Medium)
                    Spacer(Modifier.height(8.dp))
                    LinearProgressIndicator(
                        progress = { printProgress.progress.coerceIn(0f, 1f) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(6.dp)
                            .clip(RoundedCornerShape(3.dp)),
                        color = AccentSky
                    )
                    Spacer(Modifier.height(10.dp))
                    Button(
                        onClick = onCancelPrint,
                        colors = ButtonDefaults.buttonColors(containerColor = ErrRed),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Default.Cancel, contentDescription = null)
                        Spacer(Modifier.width(8.dp))
                        Text("Cancel Print Job (SOFT_RESET)")
                    }
                }
            }
        } else {
            val canPrint = selectedDoc != null && (
                options.transport == TransportPreference.CLOUD_BRIDGE ||
                    (printer.usbAttached && printer.permissionGranted)
                )
            Button(
                onClick = onStartPrint,
                enabled = canPrint,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(52.dp),
                shape = RoundedCornerShape(12.dp)
            ) {
                Icon(Icons.Default.Print, contentDescription = null)
                Spacer(Modifier.width(8.dp))
                Text(
                    if (options.transport == TransportPreference.CLOUD_BRIDGE) "Print via Server"
                    else "Print Directly via USB-C",
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold
                )
            }
        }

        if (!lastStatusMessage.isNullOrBlank()) {
            Text(lastStatusMessage, fontSize = 13.sp, color = Color(0xFFBAE6FD), modifier = Modifier.padding(horizontal = 4.dp))
        }
        Spacer(Modifier.height(12.dp))
    }
}

@Composable
private fun QueueAndLogsTab(
    jobs: List<PrintJobHistoryItem>,
    logs: List<String>
) {
    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        contentPadding = PaddingValues(vertical = 8.dp)
    ) {
        item {
            Text("RECENT PRINT JOBS", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = Color(0xFFCBD5E1))
        }
        if (jobs.isEmpty()) {
            item {
                Card(colors = CardDefaults.cardColors(containerColor = CardDark)) {
                    Text(
                        "No local jobs yet. Pick a PDF/photo or tap Test Page above.",
                        modifier = Modifier.padding(14.dp),
                        fontSize = 13.sp,
                        color = Color(0xFF94A3B8)
                    )
                }
            }
        } else {
            items(jobs, key = { it.id }) { j ->
                Card(colors = CardDefaults.cardColors(containerColor = CardDark)) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(12.dp),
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
                                "done" -> OkGreen
                                "error" -> ErrRed
                                else -> AccentSky
                            }
                        )
                        Spacer(Modifier.width(10.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(j.title, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text("${j.transportUsed} · ${j.summary}", fontSize = 12.sp, color = Color(0xFF94A3B8))
                            Text(j.detail, fontSize = 11.sp, color = Color(0xFFCBD5E1))
                        }
                    }
                }
            }
        }

        item {
            Spacer(Modifier.height(6.dp))
            Text("USB & PROTOCOL DIAGNOSTICS", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = Color(0xFFCBD5E1))
        }
        item {
            Card(colors = CardDefaults.cardColors(containerColor = PanelDark)) {
                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (logs.isEmpty()) {
                        Text("Waiting for USB events...", fontSize = 12.sp, color = Color(0xFF94A3B8), fontFamily = FontFamily.Monospace)
                    } else {
                        logs.asReversed().forEach { line ->
                            Text(line, fontSize = 11.sp, color = Color(0xFFE2E8F0), fontFamily = FontFamily.Monospace)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun BridgeAndSystemTab(
    settings: BridgeSettingsUi,
    bridgeRunning: Boolean,
    bridgeStatusText: String,
    onSaveSettings: (BridgeSettingsUi) -> Unit,
    onToggleBridge: (Boolean) -> Unit,
    onOpenPrintSettings: () -> Unit
) {
    var draft by remember(settings) { mutableStateOf(settings) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Card(colors = CardDefaults.cardColors(containerColor = CardDark), shape = RoundedCornerShape(14.dp)) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.Build, contentDescription = null, tint = AccentSky)
                    Spacer(Modifier.width(8.dp))
                    Text("Android System Print Service", fontWeight = FontWeight.Bold, fontSize = 15.sp)
                }
                Text(
                    "Enable 'Canon G2770 Print' in Android System Printing to print directly from Chrome, WhatsApp, Drive, and Gallery over USB-C.",
                    fontSize = 13.sp,
                    color = Color(0xFF94A3B8)
                )
                Button(onClick = onOpenPrintSettings, modifier = Modifier.fillMaxWidth()) {
                    Text("Open Android Printing Settings")
                }
            }
        }

        Card(colors = CardDefaults.cardColors(containerColor = CardDark), shape = RoundedCornerShape(14.dp)) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.Usb, contentDescription = null, tint = AccentSky)
                    Spacer(Modifier.width(8.dp))
                    Text("24/7 Wireless USB Relay Mode (Optional)", fontWeight = FontWeight.Bold, fontSize = 15.sp)
                }
                Text(
                    "Turn an old Android phone plugged into Canon G2770 into a wireless bridge node connected to our Docker / Oracle Cloud server ($bridgeStatusText).",
                    fontSize = 12.sp,
                    color = Color(0xFF94A3B8)
                )
                OutlinedTextField(
                    value = draft.wsUrl,
                    onValueChange = { draft = draft.copy(wsUrl = it) },
                    label = { Text("Bridge WebSocket URL (ws:// or wss://)") },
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
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = { onSaveSettings(draft) },
                        modifier = Modifier.weight(1f)
                    ) { Text("Save Settings") }
                    Button(
                        onClick = {
                            onSaveSettings(draft)
                            onToggleBridge(!bridgeRunning)
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = if (bridgeRunning) ErrRed else AccentSky),
                        modifier = Modifier.weight(1f)
                    ) { Text(if (bridgeRunning) "Stop Relay" else "Start Relay") }
                }
            }
        }

        Card(colors = CardDefaults.cardColors(containerColor = CardDark), shape = RoundedCornerShape(14.dp)) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.Cloud, contentDescription = null, tint = AccentSky)
                    Spacer(Modifier.width(8.dp))
                    Text("Remote Cloud / Docker Server (When Away)", fontWeight = FontWeight.Bold, fontSize = 15.sp)
                }
                OutlinedTextField(
                    value = draft.httpBaseUrl,
                    onValueChange = { draft = draft.copy(httpBaseUrl = it) },
                    label = { Text("Server Web URL (http:// or https://)") },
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
                OutlinedButton(
                    onClick = { onSaveSettings(draft) },
                    modifier = Modifier.fillMaxWidth()
                ) { Text("Save Remote Login") }
            }
        }
    }
}

@Composable
private fun <T> EnumDropdown(
    label: String,
    valueText: String,
    items: List<T>,
    itemLabel: (T) -> String,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier
) {
    var expanded by remember { mutableStateOf(false) }
    Box(modifier = modifier) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(10.dp))
                .background(PanelDark)
                .border(1.dp, BorderDark, RoundedCornerShape(10.dp))
                .clickable { expanded = true }
                .padding(horizontal = 12.dp, vertical = 10.dp)
        ) {
            Text(label, fontSize = 11.sp, color = Color(0xFF94A3B8))
            Text(valueText, fontSize = 14.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            items.forEach { item ->
                DropdownMenuItem(
                    text = { Text(itemLabel(item)) },
                    onClick = {
                        expanded = false
                        onSelect(item)
                    }
                )
            }
        }
    }
}
