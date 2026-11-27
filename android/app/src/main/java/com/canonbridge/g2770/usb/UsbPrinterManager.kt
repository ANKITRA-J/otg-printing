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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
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

    private val _snapshot = MutableStateFlow(PrinterSnapshot())
    val snapshot: StateFlow<PrinterSnapshot> = _snapshot.asStateFlow()

    private val _logs = MutableStateFlow<List<String>>(emptyList())
    val logs: StateFlow<List<String>> = _logs.asStateFlow()

    private var activeDevice: UsbDevice? = null
    private var receiverRegistered = false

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

    private val usbReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.action) {
                ACTION_USB_PERMISSION -> {
                    val dev = usbDeviceExtra(intent)
                    val granted = intent.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false)
                    log("USB permission ${if (granted) "granted" else "denied"} for ${dev?.productName ?: "device"}")
                    refreshSync()
                }
                UsbManager.ACTION_USB_DEVICE_ATTACHED -> {
                    val dev = usbDeviceExtra(intent)
                    log("USB attached: ${dev?.productName ?: ""} (${vidPid(dev)})")
                    refreshSync()
                }
                UsbManager.ACTION_USB_DEVICE_DETACHED -> {
                    val dev = usbDeviceExtra(intent)
                    log("USB detached: ${dev?.productName ?: ""}")
                    if (dev == null || dev.deviceName == activeDevice?.deviceName) {
                        activeDevice = null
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
            val filter = IntentFilter().apply {
                addAction(ACTION_USB_PERMISSION)
                addAction(UsbManager.ACTION_USB_DEVICE_ATTACHED)
                addAction(UsbManager.ACTION_USB_DEVICE_DETACHED)
            }
            ContextCompat.registerReceiver(
                appContext,
                usbReceiver,
                filter,
                ContextCompat.RECEIVER_NOT_EXPORTED
            )
            receiverRegistered = true
        }
        refreshSync()
    }

    fun stopMonitoring() {
        if (receiverRegistered) {
            try {
                appContext.unregisterReceiver(usbReceiver)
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

    private fun findEndpointPair(dev: UsbDevice, preferredProto: Int): EndpointPair? {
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
                return EndpointPair(iface, epOut, epIn)
            }
        }
        return null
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
        val dev = findCandidatePrinter() ?: return false
        if (usbManager.hasPermission(dev)) return true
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
            _snapshot.value = PrinterSnapshot(
                usbAttached = false,
                activeDetail = "Plug Canon G2770 into your phone via USB-C OTG"
            )
            return
        }
        val permitted = usbManager.hasPermission(dev)
        val hasIpp = findEndpointPair(dev, USB_PROTO_IPP_USB) != null
        val hasIvec = findEndpointPair(dev, USB_PROTO_BIDIR) != null
        _snapshot.value = _snapshot.value.copy(
            usbAttached = true,
            permissionGranted = permitted,
            deviceName = dev.productName ?: "Canon Printer",
            vidPid = vidPid(dev),
            supportsIppUsb = hasIpp,
            supportsCanonIvec = hasIvec,
            printerState = if (permitted) _snapshot.value.printerState else "permission_required",
            activeDetail = if (!permitted) {
                "Tap Grant USB Permission to connect ${vidPid(dev)}"
            } else {
                "Connected (${if (hasIpp) "IPP-USB + " else ""}${if (hasIvec) "Canon IVEC" else "USB"})"
            }
        )
    }

    suspend fun probePrinter(): PrinterSnapshot = withContext(Dispatchers.IO) {
        usbMutex.withLock {
            refreshSync()
            val dev = findCandidatePrinter() ?: return@withContext _snapshot.value
            if (!usbManager.hasPermission(dev)) return@withContext _snapshot.value

            val ippEp = findEndpointPair(dev, USB_PROTO_IPP_USB)
            val ivecEp = findAnyBidirOrOutPrinterInterface(dev)
            val conn = usbManager.openDevice(dev)
                ?: run {
                    log("Failed to open USB device ${vidPid(dev)}")
                    return@withContext _snapshot.value
                }

            try {
                val primaryIface = (ivecEp ?: ippEp)?.iface
                var ieee1284 = ""
                var portStatus = -1
                if (primaryIface != null && conn.claimInterface(primaryIface, true)) {
                    try {
                        ieee1284 = queryDeviceId(conn, primaryIface.id)
                        portStatus = queryPortStatus(conn, primaryIface.id)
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

                if (ippEp != null && conn.claimInterface(ippEp.iface, true)) {
                    try {
                        val reqBytes = IppProtocol.encodeGetPrinterAttributesRequest()
                        val rawResp = sendIppHttpRequest(conn, ippEp, reqBytes, null, null, 4000)
                        if (rawResp != null) {
                            val ipp = IppProtocol.parseResponse(rawResp)
                            if (ipp.isOk) {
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
                                log("IPP probe OK: $modelName formats=$formats res=$resolutions reasons=$reasons")
                            } else {
                                log("IPP probe status=0x${ipp.statusCode.toString(16)}")
                            }
                        }
                    } catch (e: Exception) {
                        log("IPP probe failed: ${e.message}")
                    } finally {
                        conn.releaseInterface(ippEp.iface)
                    }
                }

                val paperEmpty = (portStatus >= 0 && (portStatus and 0x20) != 0) || reasons.contains("media-empty")
                val portErr = (portStatus >= 0 && (portStatus and 0x08) == 0) || state == "stopped"
                val detail = buildString {
                    append(modelName)
                    if (ieee1284.isNotBlank()) append(" | IEEE-1284 OK")
                    if (reasons.isNotBlank()) append(" | $reasons")
                }

                val snap = PrinterSnapshot(
                    usbAttached = true,
                    permissionGranted = true,
                    deviceName = modelName,
                    vidPid = vidPid(dev),
                    serialNumber = runCatching { dev.serialNumber ?: "" }.getOrDefault(""),
                    ieee1284Id = ieee1284,
                    supportsIppUsb = ippEp != null,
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
        onProgress: (Long, Long, String) -> Unit
    ): Result<String> = withContext(Dispatchers.IO) {
        usbMutex.withLock {
            val dev = findCandidatePrinter()
                ?: return@withContext Result.failure(IllegalStateException("Printer not connected via USB-C"))
            if (!usbManager.hasPermission(dev)) {
                return@withContext Result.failure(IllegalStateException("USB permission not granted"))
            }

            val ippEp = findEndpointPair(dev, USB_PROTO_IPP_USB)
            val ivecEp = findAnyBidirOrOutPrinterInterface(dev)

            val useIpp = when (options.transport) {
                TransportPreference.IPP_USB -> ippEp != null
                TransportPreference.CANON_IVEC -> false
                else -> ippEp != null
            }

            val conn = usbManager.openDevice(dev)
                ?: return@withContext Result.failure(IllegalStateException("Cannot open USB device"))

            try {
                if (useIpp && ippEp != null) {
                    return@withContext sendViaIppUsb(conn, ippEp, jobTitle, pwgFile, options, cancelFlag, onProgress)
                }
                if (ivecEp != null) {
                    return@withContext sendViaCanonIvec(conn, ivecEp, jobTitle, pageFiles, options, cancelFlag, onProgress)
                }
                Result.failure(IllegalStateException("No compatible USB Printer interface found"))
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
        onProgress: (Long, Long, String) -> Unit
    ): Result<String> {
        if (!conn.claimInterface(ep.iface, true)) {
            return Result.failure(IllegalStateException("Failed to claim IPP-over-USB interface"))
        }
        var activeJobId: Int? = null
        try {
            val ippHeader = IppProtocol.encodePrintJobHeader(jobTitle, options, "image/pwg-raster")
            val totalSize = pwgFile.length()
            onProgress(0, totalSize, "Sending IPP job over USB...")
            val rawResp = sendIppHttpRequest(conn, ep, ippHeader, pwgFile, cancelFlag, 60000) { sent ->
                onProgress(sent, totalSize, "Streaming to Canon G2770...")
            }
            if (cancelFlag.get()) {
                if (activeJobId != null) {
                    sendIppHttpRequest(conn, ep, IppProtocol.encodeCancelJobRequest(activeJobId), null, null, 3000)
                }
                softResetInterface(conn, ep.iface.id)
                return Result.failure(IllegalStateException("Job canceled"))
            }
            if (rawResp == null) {
                return Result.failure(IllegalStateException("No HTTP/IPP response from printer"))
            }
            val parsed = IppProtocol.parseResponse(rawResp)
            activeJobId = parsed.intList("job-id").firstOrNull()
            if (!parsed.isOk) {
                val msg = parsed.firstString("status-message").ifBlank { "IPP status 0x${parsed.statusCode.toString(16)}" }
                return Result.failure(IllegalStateException(msg))
            }
            log("IPP Print-Job accepted (job-id=${activeJobId ?: "?"}), $totalSize bytes")
            return Result.success("Printed via IPP-over-USB (${totalSize / 1024} KB)")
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
        onProgress: (Long, Long, String) -> Unit
    ): Result<String> {
        if (!conn.claimInterface(ep.iface, true)) {
            return Result.failure(IllegalStateException("Failed to claim Canon USB Printer interface"))
        }
        try {
            val totalBytes = pageFiles.sumOf { it.length() }
            var sentBytes = 0L
            val jobId = "00000001"
            val copies = options.copies.coerceIn(1, 20)

            for (copy in 1..copies) {
                if (cancelFlag.get()) {
                    softResetInterface(conn, ep.iface.id)
                    return Result.failure(IllegalStateException("Job canceled"))
                }
                writeBulkAll(conn, ep.bulkOut, CanonIvecProtocol.startJob(jobId, jobTitle))
                drainBulkInStatus(conn, ep.bulkIn)
                writeBulkAll(conn, ep.bulkOut, CanonIvecProtocol.setJobConfiguration(jobId))
                drainBulkInStatus(conn, ep.bulkIn)
                writeBulkAll(conn, ep.bulkOut, CanonIvecProtocol.setConfiguration(jobId, options))
                drainBulkInStatus(conn, ep.bulkIn)

                pageFiles.forEachIndexed { idx, file ->
                    if (cancelFlag.get()) {
                        softResetInterface(conn, ep.iface.id)
                        return Result.failure(IllegalStateException("Job canceled"))
                    }
                    val hasNext = idx < pageFiles.lastIndex
                    writeBulkAll(conn, ep.bulkOut, CanonIvecProtocol.setPageConfiguration(jobId, hasNext))
                    writeBulkAll(conn, ep.bulkOut, CanonIvecProtocol.sendDataHeader(jobId, file.length()))

                    FileInputStream(file).use { fis ->
                        val buf = ByteArray(BULK_CHUNK_SIZE)
                        while (true) {
                            if (cancelFlag.get()) {
                                softResetInterface(conn, ep.iface.id)
                                return Result.failure(IllegalStateException("Job canceled"))
                            }
                            val n = fis.read(buf)
                            if (n <= 0) break
                            writeBulkAll(conn, ep.bulkOut, if (n == buf.size) buf else buf.copyOf(n))
                            sentBytes += n
                            onProgress(sentBytes / copies, totalBytes, "Copy $copy/$copies · Page ${idx + 1}/${pageFiles.size}")
                        }
                    }
                    drainBulkInStatus(conn, ep.bulkIn)
                }

                writeBulkAll(conn, ep.bulkOut, CanonIvecProtocol.endJob(jobId))
                drainBulkInStatus(conn, ep.bulkIn)
            }
            log("Canon IVEC job completed ($sentBytes bytes)")
            return Result.success("Printed via Canon IVEC USB (${sentBytes / 1024} KB)")
        } finally {
            conn.releaseInterface(ep.iface)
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
            if (!conn.claimInterface(ep.iface, true)) {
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
                if (!conn.claimInterface(ep.iface, true)) return@withContext false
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
    ): ByteArray? {
        val totalLength = ippBytes.size.toLong() + (payloadFile?.length() ?: 0L)
        val httpHeader = (
            "POST /ipp/print HTTP/1.1\r\n" +
                "Host: localhost\r\n" +
                "Content-Type: application/ipp\r\n" +
                "Content-Length: $totalLength\r\n" +
                "Connection: keep-alive\r\n\r\n"
            ).toByteArray(StandardCharsets.US_ASCII)

        writeBulkAll(conn, ep.bulkOut, httpHeader)
        writeBulkAll(conn, ep.bulkOut, ippBytes)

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
    ): ByteArray? {
        if (epIn == null) return null
        val acc = ByteArrayOutputStream()
        val buf = ByteArray(4096)
        val deadline = System.currentTimeMillis() + timeoutMs
        var headerEnd = -1
        var contentLength = -1
        var chunked = false
        var idleAfterHeader = 0

        while (System.currentTimeMillis() < deadline) {
            val n = conn.bulkTransfer(epIn, buf, buf.size, 600)
            if (n > 0) {
                idleAfterHeader = 0
                acc.write(buf, 0, n)
                val raw = acc.toByteArray()

                if (headerEnd < 0) {
                    val idx = indexOfCrlfCrlf(raw)
                    if (idx >= 0) {
                        val hdrText = String(raw, 0, idx, StandardCharsets.US_ASCII)
                        if (hdrText.startsWith("HTTP/1.1 100")) {
                            val rem = raw.copyOfRange(idx + 4, raw.size)
                            acc.reset()
                            acc.write(rem)
                            continue
                        }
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
                        return raw.copyOfRange(headerEnd, headerEnd + contentLength)
                    }
                    if (chunked) {
                        val decoded = decodeChunkedIfComplete(raw, headerEnd)
                        if (decoded != null) return decoded
                    }
                }
            } else if (headerEnd >= 0 && contentLength < 0 && !chunked) {
                idleAfterHeader++
                if (idleAfterHeader >= 2 && acc.size() > headerEnd) {
                    val raw = acc.toByteArray()
                    return raw.copyOfRange(headerEnd, raw.size)
                }
            }
        }
        val fallback = acc.toByteArray()
        return if (headerEnd >= 0 && fallback.size > headerEnd) {
            fallback.copyOfRange(headerEnd, fallback.size)
        } else null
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

    private fun drainBulkInStatus(conn: UsbDeviceConnection, epIn: UsbEndpoint?) {
        val data = readBulkOnce(conn, epIn, 1024, 30)
        if (data != null && data.isNotEmpty()) {
            val parsed = CanonIvecProtocol.parseStatusXml(data)
            if (parsed.supportCode.isNotBlank() || parsed.detail.isNotBlank()) {
                log("Printer IVEC: ${parsed.operationState} ${parsed.detail} ${parsed.supportCode}".trim())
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
        val n = conn.controlTransfer(0xA1, 0x00, 0, ifNum, buf, buf.size, 2000)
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
        return conn.controlTransfer(0x21, 0x02, 0, ifNum, null, 0, 2000) >= 0
    }

    private fun vidPid(dev: UsbDevice?): String {
        if (dev == null) return ""
        return String.format("%04x:%04x", dev.vendorId, dev.productId)
    }

    fun log(msg: String) {
        val list = (_logs.value + msg).takeLast(80)
        _logs.value = list
    }
}
