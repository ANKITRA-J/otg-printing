package com.canonbridge.g2770.bridge

import android.content.Context
import android.net.wifi.WifiManager
import android.os.Build
import android.os.PowerManager
import com.canonbridge.g2770.engine.CanonIvecProtocol
import com.canonbridge.g2770.engine.IppProtocol
import com.canonbridge.g2770.model.PrintOptions
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.Closeable
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.io.File
import java.io.FileInputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketTimeoutException
import java.nio.charset.StandardCharsets
import java.util.Locale
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

object BridgeLogStore {
    private val _logs = MutableStateFlow<List<String>>(emptyList())
    val logs: StateFlow<List<String>> = _logs.asStateFlow()

    fun log(msg: String) {
        synchronized(this) {
            _logs.value = (_logs.value + msg).takeLast(80)
        }
    }
}

object PrintPowerLock {
    fun acquire(context: Context, tagSuffix: String): Closeable {
        val appCtx = context.applicationContext
        val pm = appCtx.getSystemService(Context.POWER_SERVICE) as? PowerManager
        val wm = appCtx.getSystemService(Context.WIFI_SERVICE) as? WifiManager
        val wakeLock = runCatching {
            pm?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "canonbridge:$tagSuffix")?.apply {
                setReferenceCounted(false)
                acquire(15 * 60 * 1000L)
            }
        }.getOrNull()
        val wifiLock = runCatching {
            val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                WifiManager.WIFI_MODE_FULL_LOW_LATENCY
            } else {
                @Suppress("DEPRECATION")
                WifiManager.WIFI_MODE_FULL_HIGH_PERF
            }
            wm?.createWifiLock(mode, "canonbridge:$tagSuffix")?.apply {
                setReferenceCounted(false)
                acquire()
            }
        }.getOrNull()
        return Closeable {
            runCatching { if (wakeLock?.isHeld == true) wakeLock.release() }
            runCatching { if (wifiLock?.isHeld == true) wifiLock.release() }
        }
    }
}

/**
 * Direct Phone -> Shrike-Fi local Wi-Fi streaming client.
 * Streams already-rendered PWG-Raster + Canon IVEC XML (or IPP-over-USB HTTP/IPP)
 * directly to Shrike-Fi over TCP :9102 with zero Mac or Cloud server required.
 */
object ShrikeWifiClient {
    private const val OP_DATA: Int = 0x01
    private const val OP_END: Int = 0x02
    private const val OP_DONE: Int = 0x03
    private const val OP_USB_IN: Int = 0x04
    private const val OP_ERROR: Int = 0x05
    private const val OP_SOFT_RESET: Int = 0x06
    private const val OP_FLUSH_IN: Int = 0x07

    private const val MAX_FRAME_CHUNK = 16384

    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(2, TimeUnit.SECONDS)
        .readTimeout(4, TimeUnit.SECONDS)
        .build()

    // Serialize direct TCP :9102 jobs across DirectPrintService and Android CanonPrintService.
    private val streamMutex = Mutex()

    suspend fun sendSoftReset(host: String, httpPort: Int = LanDiscovery.SHRIKE_HTTP_PORT): Boolean =
        withContext(Dispatchers.IO) {
            runCatching {
                val req = Request.Builder()
                    .url("http://$host:$httpPort/api/reset")
                    .post(ByteArray(0).toRequestBody(null))
                    .build()
                httpClient.newCall(req).execute().use { it.isSuccessful }
            }.getOrDefault(false)
        }

    suspend fun printPwgJob(
        status: LanDiscovery.ShrikeBridgeStatus,
        jobTitle: String,
        pwgFile: File,
        pageFiles: List<File>,
        options: PrintOptions,
        cancelFlag: AtomicBoolean,
        onLog: (String) -> Unit,
        onPageSent: ((Int) -> Unit)? = null,
        onProgress: (Long, Long, String) -> Unit
    ): Result<String> = withContext(Dispatchers.IO) {
        if (!status.printerConnected) {
            return@withContext Result.failure(IllegalStateException("Printer not connected to Shrike-Fi"))
        }
        streamMutex.withLock {
            runCatching {
                val socket = Socket()
                socket.tcpNoDelay = true
                socket.keepAlive = true
                socket.sendBufferSize = 65536
                socket.connect(InetSocketAddress(status.host, status.streamPort), 4000)
                socket.soTimeout = 180000
                socket.use { sock ->
                    val out = DataOutputStream(BufferedOutputStream(sock.getOutputStream(), 65536))
                    val inp = DataInputStream(BufferedInputStream(sock.getInputStream(), 8192))

                    try {
                        if (status.ifaceProto == 4) {
                            sendViaIppStream(out, inp, jobTitle, pwgFile, options, cancelFlag, onLog, onProgress)
                        } else {
                            sendViaCanonIvecStream(out, inp, jobTitle, pageFiles, options, cancelFlag, onLog, onPageSent, onProgress)
                        }
                    } catch (t: Throwable) {
                        sendSoftResetFrame(out)
                        throw t
                    }
                }
            }.fold(
                onSuccess = { it },
                onFailure = { err -> Result.failure(err) }
            )
        }
    }

    suspend fun runHardwareNozzleCheck(
        status: LanDiscovery.ShrikeBridgeStatus,
        onLog: (String) -> Unit
    ): Result<String> = withContext(Dispatchers.IO) {
        if (!status.printerConnected) {
            return@withContext Result.failure(IllegalStateException("Printer not connected to Shrike-Fi"))
        }
        if (status.ifaceProto == 4) {
            return@withContext Result.failure(IllegalStateException("Shrike-Fi opened IPP-only interface; using PWG nozzle page"))
        }
        streamMutex.withLock {
            runCatching {
            val socket = Socket()
            socket.tcpNoDelay = true
            socket.connect(InetSocketAddress(status.host, status.streamPort), 4000)
            socket.soTimeout = 15000
            socket.use { sock ->
                val out = DataOutputStream(BufferedOutputStream(sock.getOutputStream(), 16384))
                val inp = DataInputStream(BufferedInputStream(sock.getInputStream(), 8192))
                val jobId = CanonIvecProtocol.DEFAULT_JOB_ID

                sendData(out, CanonIvecProtocol.startMaintenanceJob(jobId))
                val startReplies = flushAndWaitDone(out, inp)
                for (reply in startReplies) {
                    val st = CanonIvecProtocol.parseStatusXml(reply)
                    onLog("Wi-Fi Maintenance StartJob: ${st.status} ${st.detail} ${st.supportCode}".trim())
                    if (st.status == "ng" || st.operationState == "ng" || "not_support" in st.detail) {
                        runCatching {
                            sendData(out, CanonIvecProtocol.endMaintenanceJob(jobId))
                            endAndWaitDone(out, inp)
                        }
                        return@runCatching Result.failure(IllegalStateException("Hardware nozzle check declined"))
                    }
                }

                sendData(out, CanonIvecProtocol.setMaintenanceJobConfiguration(jobId))
                flushAndWaitDone(out, inp)

                sendData(out, CanonIvecProtocol.testPrintNozzleCheck(jobId))
                val testReplies = flushAndWaitDone(out, inp)
                for (reply in testReplies) {
                    val st = CanonIvecProtocol.parseStatusXml(reply)
                    onLog("Wi-Fi Maintenance TestPrint: ${st.status} ${st.detail} ${st.supportCode}".trim())
                    if (st.status == "ng" || st.operationState == "ng" || "not_support" in st.detail) {
                        runCatching {
                            sendData(out, CanonIvecProtocol.endMaintenanceJob(jobId))
                            endAndWaitDone(out, inp)
                        }
                        return@runCatching Result.failure(IllegalStateException("Hardware nozzle check rejected"))
                    }
                }

                sendData(out, CanonIvecProtocol.endMaintenanceJob(jobId))
                endAndWaitDone(out, inp)
                Result.success("Printed Canon nozzle check via Shrike-Fi")
            }
            }.fold(
                onSuccess = { it },
                onFailure = { err -> Result.failure(err) }
            )
        }
    }

    private fun sendViaCanonIvecStream(
        out: DataOutputStream,
        inp: DataInputStream,
        jobTitle: String,
        pageFiles: List<File>,
        options: PrintOptions,
        cancelFlag: AtomicBoolean,
        onLog: (String) -> Unit,
        onPageSent: ((Int) -> Unit)? = null,
        onProgress: (Long, Long, String) -> Unit
    ): Result<String> {
        val totalBytes = pageFiles.sumOf { it.length() }.coerceAtLeast(1L)
        var sentBytes = 0L
        val jobId = CanonIvecProtocol.DEFAULT_JOB_ID
        val copies = options.copies.coerceIn(1, 20)

        onLog("Streaming via Shrike-Fi Wi-Fi (IVEC): ${options.paperSize.label}, ${pageFiles.size}p x$copies (${totalBytes / 1024} KB/copy)")

        for (copy in 1..copies) {
            if (cancelFlag.get()) {
                sendSoftResetFrame(out)
                return Result.failure(IllegalStateException("Print canceled"))
            }
            sendData(out, CanonIvecProtocol.startJob(jobId, jobTitle))
            sendData(out, CanonIvecProtocol.setJobConfiguration(jobId))
            sendData(out, CanonIvecProtocol.setConfiguration(jobId, options))
            drainNonBlocking(inp, onLog)

            pageFiles.forEachIndexed { idx, file ->
                if (cancelFlag.get()) {
                    sendSoftResetFrame(out)
                    return Result.failure(IllegalStateException("Print canceled"))
                }
                val hasNext = idx < pageFiles.lastIndex
                sendData(out, CanonIvecProtocol.setPageConfiguration(jobId, hasNext))
                sendData(out, CanonIvecProtocol.sendDataHeader(jobId, file.length()))

                val buf = ByteArray(MAX_FRAME_CHUNK)
                var chunkCount = 0
                FileInputStream(file).use { fis ->
                    while (true) {
                        if (cancelFlag.get()) {
                            sendSoftResetFrame(out)
                            return Result.failure(IllegalStateException("Print canceled"))
                        }
                        val n = fis.read(buf)
                        if (n <= 0) break
                        chunkCount++
                        val shouldFlush = (chunkCount % 4 == 0)
                        sendFrame(out, OP_DATA, buf, n, flush = shouldFlush)
                        sentBytes += n
                        if (shouldFlush) {
                            drainNonBlocking(inp, onLog)
                        }
                        val sentPerCopy = sentBytes / copies
                        val sentMb = String.format(Locale.US, "%.1f", sentPerCopy / (1024f * 1024f))
                        val totalMb = String.format(Locale.US, "%.1f", totalBytes / (1024f * 1024f))
                        val label = if (copies > 1) {
                            "Wi-Fi · copy $copy/$copies · ${sentMb}/${totalMb} MB"
                        } else {
                            "Printing via Wi-Fi · ${sentMb}/${totalMb} MB"
                        }
                        onProgress(sentPerCopy, totalBytes, label)
                    }
                    out.flush()
                }
                if (pageFiles.size > 1 && idx < pageFiles.lastIndex) {
                    logIvecReplies(flushAndWaitDone(out, inp), onLog)
                    if (copy == 1) onPageSent?.invoke(idx)
                }
            }
            sendData(out, CanonIvecProtocol.endJob(jobId))
            val feedback = if (copy == copies) endAndWaitDone(out, inp) else flushAndWaitDone(out, inp)
            logIvecReplies(feedback, onLog)
            if (copy == 1 && pageFiles.isNotEmpty()) {
                onPageSent?.invoke(pageFiles.lastIndex)
            }
        }
        return Result.success("Printed via Shrike-Fi (${sentBytes / 1024} KB)")
    }

    private fun sendViaIppStream(
        out: DataOutputStream,
        inp: DataInputStream,
        jobTitle: String,
        pwgFile: File,
        options: PrintOptions,
        cancelFlag: AtomicBoolean,
        onLog: (String) -> Unit,
        onProgress: (Long, Long, String) -> Unit
    ): Result<String> {
        val ippHeader = IppProtocol.encodePrintJobHeader(jobTitle, options, "image/pwg-raster")
        val totalLen = ippHeader.size.toLong() + pwgFile.length()
        val httpHeader = (
            "POST /ipp/print HTTP/1.1\r\n" +
                "Host: localhost\r\n" +
                "User-Agent: ipp-usb\r\n" +
                "Content-Type: application/ipp\r\n" +
                "Content-Length: $totalLen\r\n" +
                "Connection: keep-alive\r\n\r\n"
            ).toByteArray(StandardCharsets.US_ASCII)

        onLog("Streaming via Shrike-Fi Wi-Fi (IPP): ${pwgFile.length() / 1024} KB")
        sendData(out, httpHeader)
        sendData(out, ippHeader)

        val buf = ByteArray(MAX_FRAME_CHUNK)
        var sent = 0L
        var chunkCount = 0
        val fileLen = pwgFile.length().coerceAtLeast(1L)
        FileInputStream(pwgFile).use { fis ->
            while (true) {
                if (cancelFlag.get()) {
                    sendSoftResetFrame(out)
                    return Result.failure(IllegalStateException("Print canceled"))
                }
                val n = fis.read(buf)
                if (n <= 0) break
                chunkCount++
                val shouldFlush = (chunkCount % 4 == 0)
                sendFrame(out, OP_DATA, buf, n, flush = shouldFlush)
                sent += n
                if (shouldFlush) {
                    drainNonBlocking(inp, onLog)
                }
                val sentMb = String.format(Locale.US, "%.1f", sent / (1024f * 1024f))
                val totalMb = String.format(Locale.US, "%.1f", fileLen / (1024f * 1024f))
                onProgress(sent, fileLen, "Printing via Shrike-Fi · ${sentMb}/${totalMb} MB")
            }
            out.flush()
        }
        val replies = endAndWaitDone(out, inp)
        val combined = replies.fold(java.io.ByteArrayOutputStream()) { acc, b -> acc.write(b); acc }.toByteArray()
        onLog("Wi-Fi IPP reply: ${combined.size} bytes")
        return Result.success("Printed via Shrike-Fi (${pwgFile.length() / 1024} KB)")
    }

    private fun sendData(out: DataOutputStream, bytes: ByteArray) {
        var off = 0
        while (off < bytes.size) {
            val chunk = minOf(MAX_FRAME_CHUNK, bytes.size - off)
            out.writeByte(OP_DATA)
            out.writeInt(chunk)
            out.write(bytes, off, chunk)
            off += chunk
        }
        out.flush()
    }

    private fun sendFrame(out: DataOutputStream, op: Int, buf: ByteArray, len: Int, flush: Boolean = true) {
        out.writeByte(op)
        out.writeInt(len)
        if (len > 0) {
            out.write(buf, 0, len)
        }
        if (flush) {
            out.flush()
        }
    }

    private fun sendSoftResetFrame(out: DataOutputStream) {
        runCatching {
            out.writeByte(OP_SOFT_RESET)
            out.writeInt(0)
            out.flush()
        }
    }

    private fun flushAndWaitDone(out: DataOutputStream, inp: DataInputStream): List<ByteArray> =
        sendSyncOpAndCollect(OP_FLUSH_IN, out, inp)

    private fun endAndWaitDone(out: DataOutputStream, inp: DataInputStream): List<ByteArray> =
        sendSyncOpAndCollect(OP_END, out, inp)

    private fun sendSyncOpAndCollect(op: Int, out: DataOutputStream, inp: DataInputStream): List<ByteArray> {
        out.writeByte(op)
        out.writeInt(0)
        out.flush()
        val replies = mutableListOf<ByteArray>()
        while (true) {
            val frame = readFrame(inp) ?: break
            when (frame.first) {
                OP_USB_IN -> if (frame.second.isNotEmpty()) replies.add(frame.second)
                OP_DONE -> return replies
                OP_ERROR -> throw IllegalStateException(String(frame.second, StandardCharsets.UTF_8).ifBlank { "Shrike-Fi USB error" })
            }
        }
        return replies
    }

    private fun drainNonBlocking(inp: DataInputStream, onLog: (String) -> Unit) {
        while (inp.available() >= 5) {
            val frame = readFrame(inp) ?: break
            when (frame.first) {
                OP_USB_IN -> logIvecReplies(listOf(frame.second), onLog)
                OP_ERROR -> throw IllegalStateException(String(frame.second, StandardCharsets.UTF_8).ifBlank { "Shrike-Fi USB error" })
            }
        }
    }

    private fun readFrame(inp: DataInputStream): Pair<Int, ByteArray>? {
        return try {
            val op = inp.readUnsignedByte()
            val len = inp.readInt()
            if (len < 0 || len > 1024 * 1024) {
                throw IllegalStateException("Invalid Shrike-Fi frame length: $len")
            }
            val payload = ByteArray(len)
            if (len > 0) {
                inp.readFully(payload)
            }
            op to payload
        } catch (_: EOFException) {
            null
        } catch (_: SocketTimeoutException) {
            null
        }
    }

    private fun logIvecReplies(replies: List<ByteArray>, onLog: (String) -> Unit) {
        for (raw in replies) {
            val (logMsg, fatalErr) = CanonIvecProtocol.inspectStatusReply(raw)
            if (logMsg != null) onLog(logMsg)
            if (fatalErr != null) {
                throw IllegalStateException(fatalErr)
            }
        }
    }
}
