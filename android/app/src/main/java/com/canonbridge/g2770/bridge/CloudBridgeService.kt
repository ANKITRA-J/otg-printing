package com.canonbridge.g2770.bridge

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import com.canonbridge.g2770.usb.UsbPrinterManager
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import okio.ByteString.Companion.toByteString
import org.json.JSONObject

/**
 * Optional Foreground Service allowing this Android phone (connected via USB-C to Canon G2770)
 * to act as the 24/7 wireless relay node for our Docker / Oracle Cloud server.
 */
class CloudBridgeService : Service() {
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private lateinit var usbManager: UsbPrinterManager
    private var bridgeLoopJob: Job? = null

    companion object {
        private const val CHANNEL_ID = "canon_bridge_service"
        private const val NOTIF_ID = 2770
        const val EXTRA_WS_URL = "ws_url"
        const val EXTRA_DEVICE_ID = "device_id"
        const val EXTRA_DEVICE_TOKEN = "device_token"

        private val _running = MutableStateFlow(false)
        val running: StateFlow<Boolean> = _running.asStateFlow()

        private val _bridgeStatus = MutableStateFlow("Bridge stopped")
        val bridgeStatus: StateFlow<String> = _bridgeStatus.asStateFlow()

        fun start(context: Context, wsUrl: String, deviceId: String, token: String) {
            val intent = Intent(context, CloudBridgeService::class.java).apply {
                putExtra(EXTRA_WS_URL, wsUrl)
                putExtra(EXTRA_DEVICE_ID, deviceId)
                putExtra(EXTRA_DEVICE_TOKEN, token)
            }
            context.startForegroundService(intent)
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, CloudBridgeService::class.java))
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        usbManager = UsbPrinterManager(this)
        usbManager.startMonitoring()
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val wsUrl = intent?.getStringExtra(EXTRA_WS_URL).orEmpty()
        val deviceId = intent?.getStringExtra(EXTRA_DEVICE_ID).orEmpty().ifBlank { "device1" }
        val token = intent?.getStringExtra(EXTRA_DEVICE_TOKEN).orEmpty()

        startForeground(NOTIF_ID, buildNotification("Connecting to $wsUrl"))
        _running.value = true

        bridgeLoopJob?.cancel()
        if (wsUrl.isBlank() || token.isBlank()) {
            _bridgeStatus.value = "Missing WebSocket URL or device token"
            stopSelf()
            return START_NOT_STICKY
        }

        bridgeLoopJob = serviceScope.launch {
            runBridgeLoop(wsUrl, deviceId, token)
        }
        return START_STICKY
    }

    private suspend fun runBridgeLoop(wsUrl: String, deviceId: String, token: String) {
        val client = OkHttpClient.Builder()
            .pingInterval(15, TimeUnit.SECONDS)
            .build()

        while (serviceScope.isActive) {
            val closedSignal = java.util.concurrent.CountDownLatch(1)
            val jobChunks = LinkedBlockingQueue<ByteArray>()
            val activeJobId = java.util.concurrent.atomic.AtomicReference<String?>(null)
            val jobCanceled = java.util.concurrent.atomic.AtomicBoolean(false)
            val usbTask = java.util.concurrent.atomic.AtomicReference<Job?>(null)

            _bridgeStatus.value = "Connecting to $wsUrl..."
            val req = Request.Builder().url(wsUrl).build()
            val ws = client.newWebSocket(req, object : WebSocketListener() {
                override fun onOpen(webSocket: WebSocket, response: Response) {
                    _bridgeStatus.value = "Connected as $deviceId"
                    updateNotification("Bridge online ($deviceId)")
                    val hello = JSONObject()
                        .put("type", "hello")
                        .put("device_id", deviceId)
                        .put("token", token)
                        .put("fw_version", "android-1.0.0")
                    webSocket.send(hello.toString())

                    serviceScope.launch {
                        val snap = usbManager.probePrinter()
                        webSocket.send(buildStatusPayload(snap))
                    }
                }

                override fun onMessage(webSocket: WebSocket, text: String) {
                    val obj = runCatching { JSONObject(text) }.getOrNull() ?: return
                    when (obj.optString("type")) {
                        "ping" -> webSocket.send("""{"type":"pong"}""")
                        "control" -> {
                            when (obj.optString("action")) {
                                "status" -> serviceScope.launch {
                                    webSocket.send(buildStatusPayload(usbManager.probePrinter()))
                                }
                                "soft_reset" -> {
                                    jobCanceled.set(true)
                                    jobChunks.offer(ByteArray(0))
                                    serviceScope.launch { usbManager.sendSoftReset() }
                                }
                            }
                        }
                        "job_start" -> {
                            val jid = obj.optString("job_id")
                            activeJobId.set(jid)
                            jobCanceled.set(false)
                            jobChunks.clear()
                            var seq = obj.optInt("seq_start", 0)
                            usbTask.getAndSet(serviceScope.launch {
                                var sentTotal = 0L
                                val res = usbManager.streamRawBridgeJob(
                                    chunkProvider = { writeChunk ->
                                        while (true) {
                                            val piece = jobChunks.poll(120, TimeUnit.SECONDS)
                                                ?: throw IllegalStateException("Timeout waiting for print chunk")
                                            if (piece.isEmpty() || jobCanceled.get()) break
                                            writeChunk(piece)
                                            sentTotal += piece.size
                                            val ack = JSONObject()
                                                .put("type", "ack")
                                                .put("job_id", jid)
                                                .put("seq", seq++)
                                            webSocket.send(ack.toString())
                                        }
                                    },
                                    onPrinterFeedback = { feedback ->
                                        webSocket.send(feedback.toByteString())
                                    }
                                )
                                if (res.isSuccess && !jobCanceled.get()) {
                                    val done = JSONObject()
                                        .put("type", "job_done")
                                        .put("job_id", jid)
                                        .put("total_bytes", sentTotal)
                                    webSocket.send(done.toString())
                                } else if (res.isFailure) {
                                    val err = JSONObject()
                                        .put("type", "error")
                                        .put("code", "usb_write_failed")
                                        .put("detail", res.exceptionOrNull()?.message ?: "USB error")
                                        .put("job_id", jid)
                                    webSocket.send(err.toString())
                                }
                            })?.cancel()
                        }
                        "job_end" -> {
                            if (obj.optString("job_id") == activeJobId.get()) {
                                jobChunks.offer(ByteArray(0))
                            }
                        }
                    }
                }

                override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
                    if (activeJobId.get() != null && bytes.size > 0) {
                        jobChunks.offer(bytes.toByteArray())
                    }
                }

                override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                    _bridgeStatus.value = "Disconnected (${t.message ?: "network error"})"
                    jobCanceled.set(true)
                    jobChunks.offer(ByteArray(0))
                    usbTask.get()?.cancel()
                    closedSignal.countDown()
                }

                override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                    _bridgeStatus.value = "Closed ($code $reason)"
                    jobCanceled.set(true)
                    jobChunks.offer(ByteArray(0))
                    usbTask.get()?.cancel()
                    closedSignal.countDown()
                }
            })

            while (serviceScope.isActive && closedSignal.count > 0) {
                delay(5000)
                if (closedSignal.count > 0) {
                    ws.send(buildStatusPayload(usbManager.snapshot.value))
                }
            }
            ws.cancel()
            delay(4000)
        }
    }

    private fun buildStatusPayload(snap: com.canonbridge.g2770.model.PrinterSnapshot): String {
        return JSONObject()
            .put("type", "status")
            .put("printer_connected", snap.usbAttached && snap.permissionGranted)
            .put("paper_empty", snap.paperEmpty)
            .put("port_error", snap.portError)
            .put("usb_vid_pid", snap.vidPid)
            .put("device_id_str", snap.ieee1284Id)
            .put("usb_debug", snap.activeDetail)
            .toString()
    }

    private fun createNotificationChannel() {
        val mgr = getSystemService(NotificationManager::class.java)
        mgr.createNotificationChannel(
            NotificationChannel(
                CHANNEL_ID,
                "Canon USB Wireless Bridge",
                NotificationManager.IMPORTANCE_LOW
            )
        )
    }

    private fun buildNotification(text: String): Notification {
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("Canon G2770 USB Bridge")
            .setContentText(text)
            .setSmallIcon(android.R.drawable.ic_menu_share)
            .setOngoing(true)
            .build()
    }

    private fun updateNotification(text: String) {
        val mgr = getSystemService(NotificationManager::class.java)
        mgr.notify(NOTIF_ID, buildNotification(text))
    }

    override fun onDestroy() {
        _running.value = false
        _bridgeStatus.value = "Bridge stopped"
        bridgeLoopJob?.cancel()
        usbManager.stopMonitoring()
        serviceScope.cancel()
        super.onDestroy()
    }
}
