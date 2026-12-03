package com.canonbridge.g2770.usb

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbDeviceConnection
import android.hardware.usb.UsbEndpoint
import android.hardware.usb.UsbInterface
import android.hardware.usb.UsbManager
import android.os.Build
import androidx.core.content.ContextCompat
import com.canonbridge.g2770.bridge.BridgeLogStore
import com.canonbridge.g2770.engine.CanonIvecProtocol
import com.canonbridge.g2770.engine.IppProtocol
import com.canonbridge.g2770.model.PrintOptions
import com.canonbridge.g2770.model.PrinterSnapshot
import com.canonbridge.g2770.model.TransportPreference
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.nio.charset.StandardCharsets
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Thread-safe Android USB Host manager for Canon PIXMA G2770 (04a9:18f5) and USB Printer Class devices.
 * Supports both IPP-over-USB (Class 7/1/4) and Canon IVEC (Class 7/1/2) endpoints cleanly.
 */
class UsbPrinterManager(context: Context) {
    private val appContext = context.applicationContext
    private val usbManager = appContext.getSystemService(Context.USB_SERVICE) as UsbManager
    private val usbMutex = Mutex()
    private val managerScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _snapshot = MutableStateFlow(PrinterSnapshot())
    val snapshot: StateFlow<PrinterSnapshot> = _snapshot.asStateFlow()

    val logs: StateFlow<List<String>> = BridgeLogStore.logs

    private var activeDevice: UsbDevice? = null
    private var receiverRegistered = false
    @Volatile
    private var lastPermissionDenied = false

    companion object {
        const val CANON_VID = 0x04A9
        const val CANON_G2070_PID = 0x18F5
        const val ACTION_USB_PERMISSION = "com.canonbridge.g2770.USB_PERMISSION"
        private const val USB_PROTO_IPP_USB = 4
        private const val USB_PROTO_BIDIR = 2
        private const val BULK_CHUNK_SIZE = 16384
    }

    private data class EndpointPair(
        val iface: UsbInterface,
        val bulkOut: UsbEndpoint,
        val bulkIn: UsbEndpoint?
    )

    private data class HttpIppResult(
        val httpStatus: Int,
        val statusLine: String,
        val body: ByteArray?,
        val errorReason: String? = null
    )

    private val usbPermissionReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action != ACTION_USB_PERMISSION) return
            val dev = usbDeviceExtra(intent)
            val granted = intent.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false)
            log("USB permission ${if (granted) "granted" else "denied"} for ${dev?.productName ?: "device"}")
            lastPermissionDenied = !granted
            refreshSync()
            if (granted) {
                managerScope.launch { probePrinter() }
            }
        }
    }

    private val usbHardwareReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.action) {
                UsbManager.ACTION_USB_DEVICE_ATTACHED -> {
                    val dev = usbDeviceExtra(intent)
                    log("USB attached: ${dev?.productName ?: ""} (${vidPid(dev)})")
                    lastPermissionDenied = false
                    refreshSync()
                    val candidate = findCandidatePrinter()
                    if (candidate != null && usbManager.hasPermission(candidate)) {
                        managerScope.launch { probePrinter() }
                    }
                }
                UsbManager.ACTION_USB_DEVICE_DETACHED -> {
                    val dev = usbDeviceExtra(intent)
                    log("USB detached: ${dev?.productName ?: ""}")
                    if (dev == null || dev.deviceName == activeDevice?.deviceName) {
                        activeDevice = null
                        lastPermissionDenied = false
                    }
                    refreshSync()
                }
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun usbDeviceExtra(intent: Intent): UsbDevice? {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableExtra(UsbManager.EXTRA_DEVICE, UsbDevice::class.java)
        } else {
            intent.getParcelableExtra(UsbManager.EXTRA_DEVICE)
        }
    }

    fun startMonitoring() {
        if (!receiverRegistered) {
            ContextCompat.registerReceiver(
                appContext,
                usbPermissionReceiver,
                IntentFilter(ACTION_USB_PERMISSION),
                ContextCompat.RECEIVER_NOT_EXPORTED
            )
            val hardwareFilter = IntentFilter().apply {
                addAction(UsbManager.ACTION_USB_DEVICE_ATTACHED)
                addAction(UsbManager.ACTION_USB_DEVICE_DETACHED)
            }
            ContextCompat.registerReceiver(
                appContext,
                usbHardwareReceiver,
                hardwareFilter,
                ContextCompat.RECEIVER_EXPORTED
            )
            receiverRegistered = true
        }
        refreshSync()
    }

    fun stopMonitoring() {
        if (receiverRegistered) {
            try {
                appContext.unregisterReceiver(usbPermissionReceiver)
            } catch (_: IllegalArgumentException) {
            }
            try {
                appContext.unregisterReceiver(usbHardwareReceiver)
            } catch (_: IllegalArgumentException) {
            }
            receiverRegistered = false
        }
    }

    fun findCandidatePrinter(): UsbDevice? {
        val devices = usbManager.deviceList.values
        return devices.firstOrNull { it.vendorId == CANON_VID && it.productId == CANON_G2070_PID }
            ?: devices.firstOrNull { it.vendorId == CANON_VID && hasPrinterInterface(it) }
            ?: devices.firstOrNull { hasPrinterInterface(it) }
    }

    private fun hasPrinterInterface(dev: UsbDevice): Boolean {
        for (i in 0 until dev.interfaceCount) {
            if (dev.getInterface(i).interfaceClass == UsbConstants.USB_CLASS_PRINTER) {
                return true
            }
        }
        return false
    }

    private fun findAllEndpointPairs(dev: UsbDevice, preferredProto: Int): List<EndpointPair> {
        val result = mutableListOf<EndpointPair>()
        for (i in 0 until dev.interfaceCount) {
            val iface = dev.getInterface(i)
            if (iface.interfaceClass != UsbConstants.USB_CLASS_PRINTER) continue
            if (iface.interfaceProtocol != preferredProto) continue
            var epOut: UsbEndpoint? = null
            var epIn: UsbEndpoint? = null
            for (e in 0 until iface.endpointCount) {
                val ep = iface.getEndpoint(e)
                if (ep.type == UsbConstants.USB_ENDPOINT_XFER_BULK) {
                    if (ep.direction == UsbConstants.USB_DIR_OUT && epOut == null) epOut = ep
                    if (ep.direction == UsbConstants.USB_DIR_IN && epIn == null) epIn = ep
                }
            }
            if (epOut != null) {
                result.add(EndpointPair(iface, epOut, epIn))
            }
        }
        return result
    }

    private fun findEndpointPair(dev: UsbDevice, preferredProto: Int): EndpointPair? =
        findAllEndpointPairs(dev, preferredProto).firstOrNull()

    private fun describeUsbInterfaces(dev: UsbDevice): String {
        val parts = mutableListOf<String>()
        for (i in 0 until dev.interfaceCount) {
            val iface = dev.getInterface(i)
            var outAddr = "-"
            var inAddr = "-"
            for (e in 0 until iface.endpointCount) {
                val ep = iface.getEndpoint(e)
                if (ep.type == UsbConstants.USB_ENDPOINT_XFER_BULK) {
                    val addr = "0x${ep.address.toString(16)}"
                    if (ep.direction == UsbConstants.USB_DIR_OUT && outAddr == "-") outAddr = addr
                    if (ep.direction == UsbConstants.USB_DIR_IN && inAddr == "-") inAddr = addr
                }
            }
            parts.add("if${iface.id}.a${iface.alternateSetting}(${iface.interfaceClass}/${iface.interfaceSubclass}/${iface.interfaceProtocol} out=$outAddr in=$inAddr)")
        }
        return parts.joinToString("; ")
    }

    private fun claimAndSelectInterface(
        conn: UsbDeviceConnection,
        iface: UsbInterface,
        label: String
    ): Boolean {
        if (!conn.claimInterface(iface, true)) {
            log("USB claimInterface failed ($label if=${iface.id} alt=${iface.alternateSetting})")
            return false
        }
        val switched = conn.setInterface(iface)
        if (!switched && iface.alternateSetting != 0) {
            log("USB setInterface failed ($label if=${iface.id} alt=${iface.alternateSetting})")
        }
        return true
    }

    private fun findAnyBidirOrOutPrinterInterface(dev: UsbDevice): EndpointPair? {
        return findEndpointPair(dev, USB_PROTO_BIDIR)
            ?: findEndpointPair(dev, 1)
            ?: run {
                for (i in 0 until dev.interfaceCount) {
                    val iface = dev.getInterface(i)
                    if (iface.interfaceClass != UsbConstants.USB_CLASS_PRINTER) continue
                    var epOut: UsbEndpoint? = null
                    var epIn: UsbEndpoint? = null
                    for (e in 0 until iface.endpointCount) {
                        val ep = iface.getEndpoint(e)
                        if (ep.type == UsbConstants.USB_ENDPOINT_XFER_BULK) {
                            if (ep.direction == UsbConstants.USB_DIR_OUT && epOut == null) epOut = ep
                            if (ep.direction == UsbConstants.USB_DIR_IN && epIn == null) epIn = ep
                        }
                    }
                    if (epOut != null) return@run EndpointPair(iface, epOut, epIn)
                }
                null
            }
    }

    fun requestPermissionIfNeeded(): Boolean {
        val dev = findCandidatePrinter()
        if (dev == null) {
            refreshSync()
            return false
        }
        if (usbManager.hasPermission(dev)) {
            lastPermissionDenied = false
            refreshSync()
            managerScope.launch { probePrinter() }
            return true
        }
        lastPermissionDenied = false
        val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
        } else {
            PendingIntent.FLAG_UPDATE_CURRENT
        }
        val permIntent = Intent(ACTION_USB_PERMISSION).apply {
            setPackage(appContext.packageName)
        }
        val pi = PendingIntent.getBroadcast(appContext, 0, permIntent, flags)
        usbManager.requestPermission(dev, pi)
        log("Requested Android USB Host permission for ${vidPid(dev)}")
        return false
    }

    fun refreshSync() {
        val dev = findCandidatePrinter()
        activeDevice = dev
        if (dev == null) {
            lastPermissionDenied = false
            _snapshot.value = PrinterSnapshot(
                usbAttached = false,
                activeDetail = "Plug Canon G2770 into your phone with USB-C"
            )
            return
        }
        val permitted = usbManager.hasPermission(dev)
        if (permitted) lastPermissionDenied = false
        val vp = vidPid(dev)
        val samePermitted = permitted && _snapshot.value.vidPid == vp
        val hasIpp = findEndpointPair(dev, USB_PROTO_IPP_USB) != null
        val hasIvec = findEndpointPair(dev, USB_PROTO_BIDIR) != null
        _snapshot.value = _snapshot.value.copy(
            usbAttached = true,
            permissionGranted = permitted,
            permissionDenied = !permitted && lastPermissionDenied,
            probed = samePermitted && _snapshot.value.probed,
            ippVerified = samePermitted && _snapshot.value.ippVerified,
            deviceName = dev.productName ?: "Canon G2770",
            vidPid = vp,
            supportsIppUsb = hasIpp,
            supportsCanonIvec = hasIvec,
            printerState = if (permitted) _snapshot.value.printerState else "permission_required",
            activeDetail = when {
                !permitted && lastPermissionDenied -> "USB access declined — tap Allow USB again"
                !permitted -> "Tap Allow USB to connect printer"
                samePermitted && _snapshot.value.probed -> _snapshot.value.activeDetail
                else -> "Connected over USB-C"
            }
        )
    }

    suspend fun probePrinter(): PrinterSnapshot = withContext(Dispatchers.IO) {
        usbMutex.withLock {
            refreshSync()
            val dev = findCandidatePrinter() ?: return@withContext _snapshot.value
            if (!usbManager.hasPermission(dev)) return@withContext _snapshot.value

            log("USB descriptors ${vidPid(dev)}: ${describeUsbInterfaces(dev)}")
            val ippEps = findAllEndpointPairs(dev, USB_PROTO_IPP_USB)
            val ivecEp = findAnyBidirOrOutPrinterInterface(dev)
            val conn = usbManager.openDevice(dev)
                ?: run {
                    log("Failed to open USB device ${vidPid(dev)}")
                    return@withContext _snapshot.value
                }

            try {
                val primaryIface = (ivecEp ?: ippEps.firstOrNull())?.iface
                var ieee1284 = ""
                var portStatus = -1
                if (primaryIface != null && claimAndSelectInterface(conn, primaryIface, "probe")) {
                    try {
                        ieee1284 = queryDeviceId(conn, primaryIface.id)
                        portStatus = queryPortStatus(conn, primaryIface.id)
                        if (ieee1284.isNotBlank()) log("IEEE-1284 ID: $ieee1284")
                    } finally {
                        conn.releaseInterface(primaryIface)
                    }
                }

                var state = "ready"
                var reasons = ""
                var markers = emptyList<String>()
                var levels = emptyList<Int>()
                var formats = emptyList<String>()
                var resolutions = emptyList<Int>()
                var modelName = dev.productName ?: "Canon G2070 series"
                var ippVerified = false

                for (ippEp in ippEps) {
                    if (!claimAndSelectInterface(conn, ippEp.iface, "IPP probe")) continue
                    try {
                        val reqBytes = IppProtocol.encodeGetPrinterAttributesRequest()
                        val httpRes = sendIppHttpRequest(conn, ippEp, reqBytes, null, null, 2500)
                        if (httpRes.body != null && httpRes.httpStatus in 200..299) {
                            val ipp = IppProtocol.parseResponse(httpRes.body)
                            if (ipp.isOk) {
                                ippVerified = true
                                val stCode = ipp.intList("printer-state").firstOrNull()
                                state = when (stCode) {
                                    3 -> "idle"
                                    4 -> "processing"
                                    5 -> "stopped"
                                    else -> "ready"
                                }
                                reasons = ipp.stringList("printer-state-reasons").joinToString(", ")
                                    .let { if (it == "none") "" else it }
                                markers = ipp.stringList("marker-names")
                                levels = ipp.intList("marker-levels")
                                formats = ipp.stringList("document-format-supported")
                                resolutions = ipp.intList("pwg-raster-document-resolution-supported")
                                val makeModel = ipp.firstString("printer-make-and-model")
                                if (makeModel.isNotBlank()) modelName = makeModel
                                log("IPP probe OK (if=${ippEp.iface.id} alt=${ippEp.iface.alternateSetting}): $modelName formats=$formats res=$resolutions")
                                break
                            } else {
                                log("IPP probe if=${ippEp.iface.id} alt=${ippEp.iface.alternateSetting} status=0x${ipp.statusCode.toString(16)}")
                            }
                        } else {
                            log("IPP probe if=${ippEp.iface.id} alt=${ippEp.iface.alternateSetting}: ${httpRes.errorReason ?: "HTTP ${httpRes.httpStatus}"}")
                        }
                    } catch (e: Exception) {
                        log("IPP probe if=${ippEp.iface.id} alt=${ippEp.iface.alternateSetting} failed: ${e.message}")
                    } finally {
                        conn.releaseInterface(ippEp.iface)
                    }
                }

                // Restore Alt 0 (Canon IVEC) so printer does not remain parked on an alternate setting
                if (ivecEp != null && claimAndSelectInterface(conn, ivecEp.iface, "restore Alt0")) {
                    conn.releaseInterface(ivecEp.iface)
                }

                val paperEmpty = (portStatus >= 0 && (portStatus and 0x20) != 0) || reasons.contains("media-empty")
                val portErr = (portStatus >= 0 && (portStatus and 0x08) == 0) || state == "stopped"
                val detail = buildString {
                    append(modelName)
                    if (ippVerified) append(" | IPP-USB ✓")
                    if (ivecEp != null) append(if (ippVerified) " + IVEC ✓" else " | Canon IVEC Ready")
                    if (ieee1284.isNotBlank()) append(" | IEEE-1284")
                    if (reasons.isNotBlank()) append(" | $reasons")
                }

                val snap = PrinterSnapshot(
                    usbAttached = true,
                    permissionGranted = true,
                    probed = true,
                    deviceName = modelName,
                    vidPid = vidPid(dev),
                    serialNumber = runCatching { dev.serialNumber ?: "" }.getOrDefault(""),
                    ieee1284Id = ieee1284,
                    supportsIppUsb = ippEps.isNotEmpty(),
                    ippVerified = ippVerified,
                    supportsCanonIvec = ivecEp != null,
                    printerState = if (paperEmpty) "paper_empty" else state,
                    stateReasons = reasons,
                    paperEmpty = paperEmpty,
                    portError = portErr,
                    markerNames = markers,
                    markerLevels = levels,
                    supportedFormats = formats,
                    supportedResolutions = resolutions,
                    activeDetail = detail
                )
                _snapshot.value = snap
                return@withContext snap
            } finally {
                conn.close()
            }
        }
    }

    suspend fun printPwgJobFile(
        jobTitle: String,
        pwgFile: File,
        pageFiles: List<File>,
        options: PrintOptions,
        cancelFlag: AtomicBoolean,
        onPageSent: ((Int) -> Unit)? = null,
        onProgress: (Long, Long, String) -> Unit
    ): Result<String> = withContext(Dispatchers.IO) {
        usbMutex.withLock {
            val dev = findCandidatePrinter()
                ?: return@withContext Result.failure(IllegalStateException("Printer not connected via USB-C"))
            if (!usbManager.hasPermission(dev)) {
                return@withContext Result.failure(IllegalStateException("USB permission not granted"))
            }

            val ippEps = findAllEndpointPairs(dev, USB_PROTO_IPP_USB)
            val ivecEp = findAnyBidirOrOutPrinterInterface(dev)

            val conn = usbManager.openDevice(dev)
                ?: return@withContext Result.failure(IllegalStateException("Cannot open USB device"))

            try {
                when (options.transport) {
                    TransportPreference.CANON_IVEC -> {
                        if (ivecEp == null) {
                            return@withContext Result.failure(IllegalStateException("No Canon IVEC (7/1/2) interface found"))
                        }
                        return@withContext sendViaCanonIvec(conn, ivecEp, jobTitle, pageFiles, options, cancelFlag, onPageSent, onProgress)
                    }
                    TransportPreference.IPP_USB -> {
                        if (ippEps.isEmpty()) {
                            return@withContext Result.failure(IllegalStateException("No IPP-over-USB (7/1/4) interface found"))
                        }
                        var lastErr: Throwable? = null
                        for (ep in ippEps) {
                            val res = sendViaIppUsb(conn, ep, jobTitle, pwgFile, options, cancelFlag, onProgress, checkAttrsFirst = true)
                            if (res.isSuccess || cancelFlag.get()) return@withContext res
                            lastErr = res.exceptionOrNull()
                        }
                        return@withContext Result.failure(lastErr ?: IllegalStateException("IPP-over-USB failed"))
                    }
                    else -> {
                        var ippErr: String? = null
                        if (ippEps.isNotEmpty()) {
                            for (ep in ippEps) {
                                val res = sendViaIppUsb(conn, ep, jobTitle, pwgFile, options, cancelFlag, onProgress, checkAttrsFirst = true)
                                if (res.isSuccess || cancelFlag.get()) return@withContext res
                                ippErr = res.exceptionOrNull()?.message
                                log("IPP-USB attempt on if=${ep.iface.id} alt=${ep.iface.alternateSetting} skipped ($ippErr)")
                            }
                        }
                        if (ivecEp != null) {
                            if (ippErr != null) {
                                log("Falling back cleanly to Canon IVEC (7/1/2)")
                            }
                            return@withContext sendViaCanonIvec(conn, ivecEp, jobTitle, pageFiles, options, cancelFlag, onPageSent, onProgress)
                        }
                        return@withContext Result.failure(
                            IllegalStateException(ippErr ?: "No compatible USB Printer interface found")
                        )
                    }
                }
            } catch (e: Exception) {
                Result.failure(e)
            } finally {
                conn.close()
            }
        }
    }

    private fun sendViaIppUsb(
        conn: UsbDeviceConnection,
        ep: EndpointPair,
        jobTitle: String,
        pwgFile: File,
        options: PrintOptions,
        cancelFlag: AtomicBoolean,
        onProgress: (Long, Long, String) -> Unit,
        checkAttrsFirst: Boolean = true
    ): Result<String> {
        if (!claimAndSelectInterface(conn, ep.iface, "IPP-USB")) {
            return Result.failure(IllegalStateException("Failed to claim IPP-over-USB interface"))
        }
        var activeJobId: Int? = null
        try {
            if (checkAttrsFirst) {
                onProgress(0, pwgFile.length(), "Checking printer...")
                val probe = sendIppHttpRequest(
                    conn, ep, IppProtocol.encodeGetPrinterAttributesRequest(), null, cancelFlag, 2500
                )
                if (probe.body == null || probe.httpStatus !in 200..299) {
                    val reason = probe.errorReason ?: "HTTP ${probe.httpStatus} (${probe.statusLine})"
                    return Result.failure(IllegalStateException(reason))
                }
                val parsedProbe = IppProtocol.parseResponse(probe.body)
                if (!parsedProbe.isOk) {
                    return Result.failure(IllegalStateException("IPP handshake 0x${parsedProbe.statusCode.toString(16)}"))
                }
                val formats = parsedProbe.stringList("document-format-supported")
                if (formats.isNotEmpty() && "image/pwg-raster" !in formats) {
                    return Result.failure(IllegalStateException("IPP endpoint lacks image/pwg-raster ($formats)"))
                }
            }

            val ippHeader = IppProtocol.encodePrintJobHeader(jobTitle, options, "image/pwg-raster")
            val totalSize = pwgFile.length()
            onProgress(0, totalSize, "Sending to printer...")
            val httpRes = sendIppHttpRequest(conn, ep, ippHeader, pwgFile, cancelFlag, 60000) { sent ->
                onProgress(sent, totalSize, "Sending to printer...")
            }
            if (cancelFlag.get()) {
                if (activeJobId != null) {
                    sendIppHttpRequest(conn, ep, IppProtocol.encodeCancelJobRequest(activeJobId), null, null, 3000)
                }
                softResetInterface(conn, ep.iface.id)
                return Result.failure(IllegalStateException("Print canceled"))
            }
            if (httpRes.body == null) {
                val reason = httpRes.errorReason ?: "No response from printer (${httpRes.statusLine})"
                return Result.failure(IllegalStateException(reason))
            }
            if (httpRes.httpStatus !in 200..299) {
                return Result.failure(IllegalStateException("Printer returned HTTP ${httpRes.httpStatus}"))
            }
            val parsed = IppProtocol.parseResponse(httpRes.body)
            activeJobId = parsed.intList("job-id").firstOrNull()
            if (!parsed.isOk) {
                val msg = parsed.firstString("status-message").ifBlank { "Printer rejected job (0x${parsed.statusCode.toString(16)})" }
                return Result.failure(IllegalStateException(msg))
            }
            log("IPP Print-Job accepted (job-id=${activeJobId ?: "?"}), $totalSize bytes")
            return Result.success("Printed successfully (${totalSize / 1024} KB)")
        } finally {
            conn.releaseInterface(ep.iface)
        }
    }

    private fun sendViaCanonIvec(
        conn: UsbDeviceConnection,
        ep: EndpointPair,
        jobTitle: String,
        pageFiles: List<File>,
        options: PrintOptions,
        cancelFlag: AtomicBoolean,
        onPageSent: ((Int) -> Unit)? = null,
        onProgress: (Long, Long, String) -> Unit
    ): Result<String> {
        if (!claimAndSelectInterface(conn, ep.iface, "Canon IVEC")) {
            return Result.failure(IllegalStateException("Failed to claim Canon USB Printer interface"))
        }
        try {
            val totalBytes = pageFiles.sumOf { it.length() }.coerceAtLeast(1L)
            var sentBytes = 0L
            val jobId = CanonIvecProtocol.DEFAULT_JOB_ID
            val copies = options.copies.coerceIn(1, 20)

            drainBulkInStatus(conn, ep.bulkIn, 30, failOnError = false)
            log("Starting Canon IVEC job: ${options.paperSize.label}, ${pageFiles.size}p x$copies (${totalBytes / 1024} KB/copy)")

            for (copy in 1..copies) {
                if (cancelFlag.get()) {
                    softResetInterface(conn, ep.iface.id)
                    return Result.failure(IllegalStateException("Job canceled"))
                }
                writeBulkAll(conn, ep.bulkOut, CanonIvecProtocol.startJob(jobId, jobTitle))
                drainBulkInStatus(conn, ep.bulkIn, 120, failOnError = true, resetIfaceId = ep.iface.id)
                writeBulkAll(conn, ep.bulkOut, CanonIvecProtocol.setJobConfiguration(jobId))
                drainBulkInStatus(conn, ep.bulkIn, 80, failOnError = true, resetIfaceId = ep.iface.id)
                writeBulkAll(conn, ep.bulkOut, CanonIvecProtocol.setConfiguration(jobId, options))
                drainBulkInStatus(conn, ep.bulkIn, 80, failOnError = true, resetIfaceId = ep.iface.id)

                pageFiles.forEachIndexed { idx, file ->
                    if (cancelFlag.get()) {
                        softResetInterface(conn, ep.iface.id)
                        return Result.failure(IllegalStateException("Job canceled"))
                    }
                    val hasNext = idx < pageFiles.lastIndex
                    writeBulkAll(conn, ep.bulkOut, CanonIvecProtocol.setPageConfiguration(jobId, hasNext))
                    writeBulkAll(conn, ep.bulkOut, CanonIvecProtocol.sendDataHeader(jobId, file.length()))

                    var sincePoll = 0L
                    FileInputStream(file).use { fis ->
                        val buf = ByteArray(BULK_CHUNK_SIZE)
                        while (true) {
                            if (cancelFlag.get()) {
                                softResetInterface(conn, ep.iface.id)
                                return Result.failure(IllegalStateException("Print canceled"))
                            }
                            val n = fis.read(buf)
                            if (n <= 0) break
                            writeBulkAll(conn, ep.bulkOut, if (n == buf.size) buf else buf.copyOf(n))
                            sentBytes += n
                            sincePoll += n
                            if (sincePoll >= 524288L) {
                                sincePoll = 0L
                                drainBulkInStatus(conn, ep.bulkIn, 15, failOnError = true, resetIfaceId = ep.iface.id)
                            }
                            val label = if (copies > 1) {
                                "Printing copy $copy of $copies · Page ${idx + 1} of ${pageFiles.size}"
                            } else {
                                "Printing page ${idx + 1} of ${pageFiles.size}..."
                            }
                            onProgress(sentBytes / copies, totalBytes, label)
                        }
                    }
                    drainBulkInStatus(conn, ep.bulkIn, 150, failOnError = true, resetIfaceId = ep.iface.id)
                    if (copy == 1 && idx < pageFiles.lastIndex) {
                        onPageSent?.invoke(idx)
                    }
                }

                writeBulkAll(conn, ep.bulkOut, CanonIvecProtocol.endJob(jobId))
                drainBulkInStatus(conn, ep.bulkIn, 300, failOnError = true, resetIfaceId = ep.iface.id)
                if (copy == 1 && pageFiles.isNotEmpty()) {
                    onPageSent?.invoke(pageFiles.lastIndex)
                }
            }
            log("Canon IVEC job completed ($sentBytes bytes)")
            return Result.success("Printed successfully (${sentBytes / 1024} KB)")
        } finally {
            conn.releaseInterface(ep.iface)
        }
    }

    /**
     * Fast pre-print USB GET_PORT_STATUS check returning (paperEmpty, portError).
     */
    suspend fun checkPrePrintStatus(): Pair<Boolean, Boolean> = withContext(Dispatchers.IO) {
        usbMutex.withLock {
            val dev = findCandidatePrinter() ?: return@withContext (false to false)
            if (!usbManager.hasPermission(dev)) return@withContext (false to false)
            val ep = findAnyBidirOrOutPrinterInterface(dev) ?: return@withContext (false to false)
            val conn = usbManager.openDevice(dev) ?: return@withContext (false to false)
            try {
                if (!claimAndSelectInterface(conn, ep.iface, "precheck")) {
                    return@withContext (false to false)
                }
                try {
                    val ps = queryPortStatus(conn, ep.iface.id)
                    if (ps < 0) return@withContext (false to false)
                    val paperEmpty = (ps and 0x20) != 0
                    val portErr = (ps and 0x08) == 0
                    paperEmpty to portErr
                } finally {
                    conn.releaseInterface(ep.iface)
                }
            } finally {
                conn.close()
            }
        }
    }

    /**
     * Triggers the Canon printer's built-in hardware nozzle check pattern (firmware maintenance ROM)
     * over Canon IVEC USB Class 7/1/2.
     */
    suspend fun runHardwareNozzleCheck(): Result<String> = withContext(Dispatchers.IO) {
        usbMutex.withLock {
            val dev = findCandidatePrinter()
                ?: return@withContext Result.failure(IllegalStateException("Printer not connected via USB-C"))
            if (!usbManager.hasPermission(dev)) {
                return@withContext Result.failure(IllegalStateException("USB permission not granted"))
            }
            val ep = findAnyBidirOrOutPrinterInterface(dev)
                ?: return@withContext Result.failure(IllegalStateException("Canon IVEC interface unavailable"))
            val conn = usbManager.openDevice(dev)
                ?: return@withContext Result.failure(IllegalStateException("Cannot open USB device"))
            if (!claimAndSelectInterface(conn, ep.iface, "Canon Nozzle Check")) {
                conn.close()
                return@withContext Result.failure(IllegalStateException("Failed to claim USB printer interface"))
            }
            val jobId = CanonIvecProtocol.DEFAULT_JOB_ID
            try {
                drainBulkInStatus(conn, ep.bulkIn, 30)
                writeBulkAll(conn, ep.bulkOut, CanonIvecProtocol.startMaintenanceJob(jobId))
                val startResp = readBulkOnce(conn, ep.bulkIn, 2048, 400)
                if (startResp != null) {
                    val st = CanonIvecProtocol.parseStatusXml(startResp)
                    log("Maintenance StartJob: ${st.status} ${st.detail} ${st.supportCode}".trim())
                    if (st.status == "ng" || st.operationState == "ng" || "not_support" in st.detail) {
                        runCatching { writeBulkAll(conn, ep.bulkOut, CanonIvecProtocol.endMaintenanceJob(jobId)) }
                        return@withContext Result.failure(IllegalStateException("Hardware nozzle check declined"))
                    }
                }
                writeBulkAll(conn, ep.bulkOut, CanonIvecProtocol.setMaintenanceJobConfiguration(jobId))
                drainBulkInStatus(conn, ep.bulkIn, 80)
                writeBulkAll(conn, ep.bulkOut, CanonIvecProtocol.testPrintNozzleCheck(jobId))
                val testResp = readBulkOnce(conn, ep.bulkIn, 2048, 500)
                if (testResp != null) {
                    val st = CanonIvecProtocol.parseStatusXml(testResp)
                    log("Maintenance TestPrint: ${st.status} ${st.detail} ${st.supportCode}".trim())
                    if (st.status == "ng" || st.operationState == "ng" || "not_support" in st.detail) {
                        runCatching { writeBulkAll(conn, ep.bulkOut, CanonIvecProtocol.endMaintenanceJob(jobId)) }
                        return@withContext Result.failure(IllegalStateException("Hardware nozzle check rejected"))
                    }
                }
                writeBulkAll(conn, ep.bulkOut, CanonIvecProtocol.endMaintenanceJob(jobId))
                drainBulkInStatus(conn, ep.bulkIn, 250)
                return@withContext Result.success("Printed Canon nozzle check")
            } catch (e: Exception) {
                return@withContext Result.failure(e)
            } finally {
                conn.releaseInterface(ep.iface)
                conn.close()
            }
        }
    }

    /**
     * Streams raw bytes directly over USB Class 7/1/2 for the Cloud/Docker WebSocket bridge mode.
     */
    suspend fun streamRawBridgeJob(
        chunkProvider: suspend (writeChunk: suspend (ByteArray) -> Unit) -> Unit,
        onPrinterFeedback: (ByteArray) -> Unit
    ): Result<Unit> = withContext(Dispatchers.IO) {
        usbMutex.withLock {
            val dev = findCandidatePrinter()
                ?: return@withContext Result.failure(IllegalStateException("Printer disconnected"))
            if (!usbManager.hasPermission(dev)) {
                return@withContext Result.failure(IllegalStateException("USB permission denied"))
            }
            val ep = findAnyBidirOrOutPrinterInterface(dev)
                ?: return@withContext Result.failure(IllegalStateException("No USB Printer interface"))
            val conn = usbManager.openDevice(dev)
                ?: return@withContext Result.failure(IllegalStateException("Cannot open USB printer"))
            if (!claimAndSelectInterface(conn, ep.iface, "bridge")) {
                conn.close()
                return@withContext Result.failure(IllegalStateException("Cannot claim USB printer interface"))
            }
            try {
                chunkProvider { bytes ->
                    writeBulkAll(conn, ep.bulkOut, bytes)
                    val feedback = readBulkOnce(conn, ep.bulkIn, 512, 20)
                    if (feedback != null && feedback.isNotEmpty()) {
                        onPrinterFeedback(feedback)
                    }
                }
                // Drain final printer status response
                for (i in 0 until 8) {
                    val tail = readBulkOnce(conn, ep.bulkIn, 1024, 150)
                    if (tail != null && tail.isNotEmpty()) {
                        onPrinterFeedback(tail)
                    } else {
                        break
                    }
                }
                Result.success(Unit)
            } finally {
                conn.releaseInterface(ep.iface)
                conn.close()
            }
        }
    }

    suspend fun sendSoftReset(): Boolean = withContext(Dispatchers.IO) {
        usbMutex.withLock {
            val dev = findCandidatePrinter() ?: return@withContext false
            if (!usbManager.hasPermission(dev)) return@withContext false
            val ep = findAnyBidirOrOutPrinterInterface(dev) ?: return@withContext false
            val conn = usbManager.openDevice(dev) ?: return@withContext false
            try {
                if (!claimAndSelectInterface(conn, ep.iface, "soft_reset")) return@withContext false
                try {
                    val ok = softResetInterface(conn, ep.iface.id)
                    log("USB SOFT_RESET -> $ok")
                    ok
                } finally {
                    conn.releaseInterface(ep.iface)
                }
            } finally {
                conn.close()
            }
        }
    }

    private fun sendIppHttpRequest(
        conn: UsbDeviceConnection,
        ep: EndpointPair,
        ippBytes: ByteArray,
        payloadFile: File?,
        cancelFlag: AtomicBoolean?,
        readTimeoutMs: Int,
        onBytesSent: ((Long) -> Unit)? = null
    ): HttpIppResult {
        val totalLength = ippBytes.size.toLong() + (payloadFile?.length() ?: 0L)
        val httpHeader = (
            "POST /ipp/print HTTP/1.1\r\n" +
                "Host: localhost\r\n" +
                "User-Agent: ipp-usb\r\n" +
                "Content-Type: application/ipp\r\n" +
                "Content-Length: $totalLength\r\n" +
                "Connection: keep-alive\r\n\r\n"
            ).toByteArray(StandardCharsets.US_ASCII)

        val headPacket = ByteArray(httpHeader.size + ippBytes.size)
        System.arraycopy(httpHeader, 0, headPacket, 0, httpHeader.size)
        System.arraycopy(ippBytes, 0, headPacket, httpHeader.size, ippBytes.size)
        writeBulkAll(conn, ep.bulkOut, headPacket)

        if (payloadFile != null) {
            var sent = 0L
            FileInputStream(payloadFile).use { fis ->
                val buf = ByteArray(BULK_CHUNK_SIZE)
                while (true) {
                    if (cancelFlag?.get() == true) break
                    val n = fis.read(buf)
                    if (n <= 0) break
                    writeBulkAll(conn, ep.bulkOut, if (n == buf.size) buf else buf.copyOf(n))
                    sent += n
                    onBytesSent?.invoke(sent)
                }
            }
        }
        return readHttpResponseBody(conn, ep.bulkIn, readTimeoutMs)
    }

    private fun readHttpResponseBody(
        conn: UsbDeviceConnection,
        epIn: UsbEndpoint?,
        timeoutMs: Int
    ): HttpIppResult {
        if (epIn == null) {
            return HttpIppResult(0, "", null, "Printer has no Bulk IN endpoint for HTTP/IPP reply")
        }
        val acc = ByteArrayOutputStream()
        val buf = ByteArray(4096)
        val deadline = System.currentTimeMillis() + timeoutMs
        var headerEnd = -1
        var statusLine = ""
        var httpStatus = 0
        var contentLength = -1
        var chunked = false
        var idleAfterHeader = 0

        while (System.currentTimeMillis() < deadline) {
            val n = conn.bulkTransfer(epIn, buf, buf.size, 250)
            if (n > 0) {
                idleAfterHeader = 0
                acc.write(buf, 0, n)
                val raw = acc.toByteArray()

                if (headerEnd < 0) {
                    val idx = indexOfCrlfCrlf(raw)
                    if (idx >= 0) {
                        val hdrText = String(raw, 0, idx, StandardCharsets.US_ASCII)
                        statusLine = hdrText.lineSequence().firstOrNull()?.trim().orEmpty()
                        if (statusLine.startsWith("HTTP/1.1 100") || statusLine.startsWith("HTTP/1.0 100")) {
                            val rem = raw.copyOfRange(idx + 4, raw.size)
                            acc.reset()
                            acc.write(rem)
                            statusLine = ""
                            continue
                        }
                        httpStatus = statusLine.split(Regex("""\s+""")).getOrNull(1)?.toIntOrNull() ?: 0
                        headerEnd = idx + 4
                        hdrText.lines().forEach { line ->
                            val low = line.lowercase()
                            if (low.startsWith("content-length:")) {
                                contentLength = low.substringAfter(":").trim().toIntOrNull() ?: -1
                            } else if (low.startsWith("transfer-encoding:") && low.contains("chunked")) {
                                chunked = true
                            }
                        }
                    }
                }

                if (headerEnd >= 0) {
                    val bodyLen = raw.size - headerEnd
                    if (contentLength >= 0 && bodyLen >= contentLength) {
                        return HttpIppResult(httpStatus, statusLine, raw.copyOfRange(headerEnd, headerEnd + contentLength))
                    }
                    if (chunked) {
                        val decoded = decodeChunkedIfComplete(raw, headerEnd)
                        if (decoded != null) return HttpIppResult(httpStatus, statusLine, decoded)
                    }
                }
            } else if (headerEnd >= 0 && contentLength < 0 && !chunked) {
                idleAfterHeader++
                if (idleAfterHeader >= 2 && acc.size() > headerEnd) {
                    val raw = acc.toByteArray()
                    return HttpIppResult(httpStatus, statusLine, raw.copyOfRange(headerEnd, raw.size))
                }
            }
        }
        val fallback = acc.toByteArray()
        return if (headerEnd >= 0 && fallback.size > headerEnd) {
            HttpIppResult(httpStatus, statusLine, fallback.copyOfRange(headerEnd, fallback.size))
        } else if (fallback.isNotEmpty()) {
            val preview = String(fallback, 0, minOf(fallback.size, 80), StandardCharsets.US_ASCII).replace(Regex("""[\r\n]+"""), " ")
            HttpIppResult(httpStatus, statusLine, null, "Partial HTTP response (${fallback.size}B): $preview")
        } else {
            HttpIppResult(0, "", null, "No HTTP/IPP response from printer (in=0x${epIn.address.toString(16)})")
        }
    }

    private fun indexOfCrlfCrlf(data: ByteArray): Int {
        for (i in 0 until data.size - 3) {
            if (data[i] == '\r'.code.toByte() &&
                data[i + 1] == '\n'.code.toByte() &&
                data[i + 2] == '\r'.code.toByte() &&
                data[i + 3] == '\n'.code.toByte()
            ) {
                return i
            }
        }
        return -1
    }

    private fun decodeChunkedIfComplete(raw: ByteArray, startOffset: Int): ByteArray? {
        val out = ByteArrayOutputStream()
        var pos = startOffset
        while (true) {
            var lineEnd = -1
            for (i in pos until raw.size - 1) {
                if (raw[i] == '\r'.code.toByte() && raw[i + 1] == '\n'.code.toByte()) {
                    lineEnd = i
                    break
                }
            }
            if (lineEnd < 0) return null
            val hex = String(raw, pos, lineEnd - pos, StandardCharsets.US_ASCII).trim().substringBefore(";")
            val size = hex.toIntOrNull(16) ?: return null
            pos = lineEnd + 2
            if (size == 0) {
                return if (raw.size >= pos + 2) out.toByteArray() else null
            }
            if (raw.size < pos + size + 2) return null
            out.write(raw, pos, size)
            pos += size + 2
        }
    }

    private fun writeBulkAll(conn: UsbDeviceConnection, epOut: UsbEndpoint, data: ByteArray) {
        var offset = 0
        while (offset < data.size) {
            val len = minOf(BULK_CHUNK_SIZE, data.size - offset)
            val slice = if (offset == 0 && len == data.size) data else data.copyOfRange(offset, offset + len)
            val written = conn.bulkTransfer(epOut, slice, len, 30000)
            if (written <= 0) {
                throw IllegalStateException("USB Bulk OUT write failed (ret=$written)")
            }
            offset += written
        }
    }

    private fun drainBulkInStatus(
        conn: UsbDeviceConnection,
        epIn: UsbEndpoint?,
        timeoutMs: Int = 40,
        failOnError: Boolean = false,
        resetIfaceId: Int = -1
    ) {
        val data = readBulkOnce(conn, epIn, 2048, timeoutMs)
        if (data != null && data.isNotEmpty()) {
            val (logMsg, fatalErr) = CanonIvecProtocol.inspectStatusReply(data)
            if (logMsg != null) log(logMsg)
            if (failOnError && fatalErr != null) {
                if (resetIfaceId >= 0) softResetInterface(conn, resetIfaceId)
                throw IllegalStateException(fatalErr)
            }
        }
    }

    private fun readBulkOnce(
        conn: UsbDeviceConnection,
        epIn: UsbEndpoint?,
        size: Int,
        timeoutMs: Int
    ): ByteArray? {
        if (epIn == null) return null
        val buf = ByteArray(size)
        val n = conn.bulkTransfer(epIn, buf, buf.size, timeoutMs)
        return if (n > 0) buf.copyOf(n) else null
    }

    private fun queryDeviceId(conn: UsbDeviceConnection, ifNum: Int): String {
        val buf = ByteArray(512)
        // USB Print 1.1 spec uses wIndex=(ifNum << 8) | alt; Canon cnijifusb uses wIndex=ifNum
        var n = conn.controlTransfer(0xA1, 0x00, 0, ifNum, buf, buf.size, 2000)
        if (n <= 2) {
            n = conn.controlTransfer(0xA1, 0x00, 0, ifNum shl 8, buf, buf.size, 2000)
        }
        if (n <= 2) return ""
        val declared = ((buf[0].toInt() and 0xFF) shl 8) or (buf[1].toInt() and 0xFF)
        val len = (declared - 2).coerceIn(0, n - 2)
        return String(buf, 2, len, StandardCharsets.UTF_8).trimEnd('\u0000')
    }

    private fun queryPortStatus(conn: UsbDeviceConnection, ifNum: Int): Int {
        val buf = ByteArray(1)
        val n = conn.controlTransfer(0xA1, 0x01, 0, ifNum, buf, 1, 2000)
        return if (n >= 1) buf[0].toInt() and 0xFF else -1
    }

    private fun softResetInterface(conn: UsbDeviceConnection, ifNum: Int): Boolean {
        return conn.controlTransfer(0x21, 0x02, 0, ifNum, null, 0, 2000) >= 0 ||
            conn.controlTransfer(0x23, 0x02, 0, ifNum, null, 0, 2000) >= 0
    }

    private fun vidPid(dev: UsbDevice?): String {
        if (dev == null) return ""
        return String.format("%04x:%04x", dev.vendorId, dev.productId)
    }

    fun log(msg: String) {
        BridgeLogStore.log(msg)
    }
}
