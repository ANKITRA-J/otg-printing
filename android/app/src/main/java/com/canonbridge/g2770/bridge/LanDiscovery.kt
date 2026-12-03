package com.canonbridge.g2770.bridge

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import java.net.Inet4Address
import java.net.NetworkInterface
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import kotlin.coroutines.resume

/**
 * Zero-permission local network helper: inspects this phone's Wi-Fi IPv4 address
 * and discovers both Shrike-Fi direct Wi-Fi printer bridges (:9101 / mDNS _canonbridge._tcp)
 * and optional legacy Docker/Mac relay servers (:8080).
 */
object LanDiscovery {
    const val SHRIKE_HTTP_PORT = 9101
    const val SHRIKE_STREAM_PORT = 9102
    const val SHRIKE_NSD_SERVICE_TYPE = "_canonbridge._tcp."

    data class LanInfo(
        val phoneIp: String?,
        val subnetPrefix: String?
    )

    data class DiscoveredServer(
        val host: String,
        val httpUrl: String,
        val wsUrl: String
    )

    data class ShrikeBridgeStatus(
        val host: String,
        val httpPort: Int = SHRIKE_HTTP_PORT,
        val streamPort: Int = SHRIKE_STREAM_PORT,
        val fwVersion: String = "",
        val deviceId: String = "",
        val rssi: Int = 0,
        val printerConnected: Boolean = false,
        val usbVidPid: String = "",
        val ifaceProto: Int = 2,
        val ieee1284Id: String = "",
        val paperEmpty: Boolean = false,
        val portError: Boolean = false,
        val jobActive: Boolean = false,
        val usbDebug: String = ""
    ) {
        val printerName: String
            get() {
                val mdl = Regex("""(?:^|;)MDL:([^;]+)""").find(ieee1284Id)?.groupValues?.getOrNull(1)?.trim()
                return if (!mdl.isNullOrBlank()) {
                    if (mdl.startsWith("Canon", true)) mdl else "Canon $mdl"
                } else {
                    "Canon PIXMA G2770"
                }
            }
    }

    private val probeClient = OkHttpClient.Builder()
        .connectTimeout(350, TimeUnit.MILLISECONDS)
        .readTimeout(600, TimeUnit.MILLISECONDS)
        .build()

    fun inspectPhoneNetwork(): LanInfo {
        return runCatching {
            val candidates = mutableListOf<Pair<Int, String>>()
            val ifaces = NetworkInterface.getNetworkInterfaces() ?: return LanInfo(null, null)
            while (ifaces.hasMoreElements()) {
                val nif = ifaces.nextElement()
                if (!nif.isUp || nif.isLoopback || nif.isVirtual) continue
                val name = nif.name.lowercase()
                val addrs = nif.inetAddresses
                while (addrs.hasMoreElements()) {
                    val addr = addrs.nextElement()
                    if (addr is Inet4Address && !addr.isLoopbackAddress && addr.isSiteLocalAddress) {
                        val ip = addr.hostAddress ?: continue
                        val priority = when {
                            name.startsWith("wlan") || name.startsWith("wifi") -> 0
                            name.startsWith("ap") || name.startsWith("eth") || name.startsWith("en") -> 1
                            else -> 2
                        }
                        candidates.add(priority to ip)
                    }
                }
            }
            val bestIp = candidates.minByOrNull { it.first }?.second
            val prefix = bestIp?.substringBeforeLast('.', missingDelimiterValue = "")?.takeIf { it.isNotBlank() }
            LanInfo(phoneIp = bestIp, subnetPrefix = prefix)
        }.getOrDefault(LanInfo(null, null))
    }

    fun probeShrikeSync(host: String, port: Int = SHRIKE_HTTP_PORT): ShrikeBridgeStatus? {
        val cleanHost = host.trim()
        if (cleanHost.isBlank()) return null
        return runCatching {
            val req = Request.Builder().url("http://$cleanHost:$port/healthz").get().build()
            probeClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@runCatching null
                val raw = resp.body?.string().orEmpty()
                parseShrikeHealthJson(cleanHost, port, raw)
            }
        }.getOrNull()
    }

    suspend fun probeShrike(host: String, port: Int = SHRIKE_HTTP_PORT): ShrikeBridgeStatus? =
        withContext(Dispatchers.IO) { probeShrikeSync(host, port) }

    /**
     * Resolves Shrike-Fi on Wi-Fi, automatically sends /api/reset if it reports a wedged job or
     * USB port error from an earlier abort, and validates printer + paper readiness before rendering.
     */
    suspend fun resolveAndPrepareShrike(
        context: Context,
        preferredHost: String = "",
        port: Int = SHRIKE_HTTP_PORT,
        allowAutoReset: Boolean = true
    ): Result<ShrikeBridgeStatus> {
        var status = (if (preferredHost.isNotBlank()) probeShrike(preferredHost, port) else null)
            ?: discoverShrikeBridge(context, preferredHost = preferredHost, port = port)
            ?: return Result.failure(IllegalStateException("Shrike-Fi not found on Wi-Fi"))

        if (allowAutoReset && status.printerConnected && (status.jobActive || status.portError)) {
            BridgeLogStore.log("Shrike-Fi reported busy/error state before job; auto-resetting...")
            if (ShrikeWifiClient.sendSoftReset(status.host, status.httpPort)) {
                delay(350)
                probeShrike(status.host, status.httpPort)?.let { status = it }
            }
        }

        if (!status.printerConnected) {
            return Result.failure(IllegalStateException("Canon G2770 not detected on Shrike-Fi POWER port"))
        }
        if (status.paperEmpty) {
            return Result.failure(IllegalStateException("Printer out of paper — load paper in rear tray"))
        }
        if (status.portError) {
            return Result.failure(IllegalStateException("Printer reports an error (check cover, ink, or paper) — tap Reset Printer"))
        }
        if (status.jobActive) {
            return Result.failure(IllegalStateException("Shrike-Fi is busy with an active job — wait a few seconds or tap Reset Printer"))
        }
        return Result.success(status)
    }

    internal fun parseShrikeHealthJson(host: String, httpPort: Int, rawJson: String): ShrikeBridgeStatus? {
        val obj = runCatching { JSONObject(rawJson) }.getOrNull() ?: return null
        if (!obj.optBoolean("ok", false)) return null
        val service = obj.optString("service", "")
        if (service != "canon-g2770-shrike") return null
        return ShrikeBridgeStatus(
            host = obj.optString("ip").ifBlank { host },
            httpPort = httpPort,
            streamPort = obj.optInt("stream_port", SHRIKE_STREAM_PORT),
            fwVersion = obj.optString("fw_version", ""),
            deviceId = obj.optString("device_id", ""),
            rssi = obj.optInt("rssi", 0),
            printerConnected = obj.optBoolean("printer_connected", false),
            usbVidPid = obj.optString("usb_vid_pid", ""),
            ifaceProto = obj.optInt("iface_proto", 2),
            ieee1284Id = obj.optString("device_id_str", ""),
            paperEmpty = obj.optBoolean("paper_empty", false),
            portError = obj.optBoolean("port_error", false),
            jobActive = obj.optBoolean("job_active", false),
            usbDebug = obj.optString("usb_debug", "")
        )
    }

    suspend fun discoverShrikeBridge(
        context: Context,
        preferredHost: String = "",
        port: Int = SHRIKE_HTTP_PORT
    ): ShrikeBridgeStatus? = withContext(Dispatchers.IO) {
        if (preferredHost.isNotBlank()) {
            probeShrikeSync(preferredHost, port)?.let { return@withContext it }
        }

        // Fast path: Android NSD mDNS resolution (_canonbridge._tcp.)
        val nsdHit = withTimeoutOrNull(1800) {
            resolveShrikeViaNsd(context, port)
        }
        if (nsdHit != null) return@withContext nsdHit

        // Fallback: parallel /24 Wi-Fi subnet /healthz sweep
        val info = inspectPhoneNetwork()
        val prefix = info.subnetPrefix ?: return@withContext null
        val hosts = (1..254).map { "$prefix.$it" }.filter { it != info.phoneIp }
        val found = AtomicBoolean(false)
        val sem = Semaphore(48)

        coroutineScope {
            val checks = hosts.map { ip ->
                async {
                    if (found.get()) return@async null
                    sem.withPermit {
                        if (found.get()) return@withPermit null
                        val hit = probeShrikeSync(ip, port)
                        if (hit != null && found.compareAndSet(false, true)) hit else null
                    }
                }
            }
            checks.awaitAll().firstOrNull { it != null }
        }
    }

    @Suppress("DEPRECATION")
    private suspend fun resolveShrikeViaNsd(context: Context, port: Int): ShrikeBridgeStatus? {
        return suspendCancellableCoroutine { cont ->
            val mgr = context.applicationContext.getSystemService(Context.NSD_SERVICE) as? NsdManager
            if (mgr == null) {
                cont.resume(null)
                return@suspendCancellableCoroutine
            }
            val finished = AtomicBoolean(false)
            lateinit var discListener: NsdManager.DiscoveryListener
            val stopQuietly = {
                runCatching { mgr.stopServiceDiscovery(discListener) }
            }
            discListener = object : NsdManager.DiscoveryListener {
                override fun onDiscoveryStarted(regType: String) {}
                override fun onServiceFound(serviceInfo: NsdServiceInfo) {
                    if (finished.get()) return
                    if (!serviceInfo.serviceType.contains("canonbridge", ignoreCase = true)) return
                    mgr.resolveService(serviceInfo, object : NsdManager.ResolveListener {
                        override fun onResolveFailed(info: NsdServiceInfo, errorCode: Int) {}
                        override fun onServiceResolved(info: NsdServiceInfo) {
                            val ip = info.host?.hostAddress ?: return
                            val probed = probeShrikeSync(ip, port)
                            if (probed != null && finished.compareAndSet(false, true)) {
                                stopQuietly()
                                cont.resume(probed)
                            }
                        }
                    })
                }
                override fun onServiceLost(serviceInfo: NsdServiceInfo) {}
                override fun onDiscoveryStopped(serviceType: String) {}
                override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {
                    stopQuietly()
                    if (finished.compareAndSet(false, true)) cont.resume(null)
                }
                override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) {}
            }
            runCatching {
                mgr.discoverServices(SHRIKE_NSD_SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, discListener)
            }.onFailure {
                if (finished.compareAndSet(false, true)) cont.resume(null)
            }
            cont.invokeOnCancellation {
                finished.set(true)
                stopQuietly()
            }
        }
    }

    suspend fun scanForBridgeServer(port: Int = 8080): DiscoveredServer? = withContext(Dispatchers.IO) {
        val info = inspectPhoneNetwork()
        val prefix = info.subnetPrefix ?: return@withContext null

        val hosts = (1..254)
            .map { "$prefix.$it" }
            .filter { it != info.phoneIp }

        val found = AtomicBoolean(false)
        val sem = Semaphore(48)

        coroutineScope {
            val checks = hosts.map { ip ->
                async {
                    if (found.get()) return@async null
                    sem.withPermit {
                        if (found.get()) return@async null
                        val server = probeHost(probeClient, ip, port)
                        if (server != null && found.compareAndSet(false, true)) {
                            server
                        } else {
                            null
                        }
                    }
                }
            }
            checks.awaitAll().firstOrNull { it != null }
        }
    }

    private fun probeHost(client: OkHttpClient, ip: String, port: Int): DiscoveredServer? {
        return runCatching {
            val healthReq = Request.Builder().url("http://$ip:$port/healthz").get().build()
            client.newCall(healthReq).execute().use { resp ->
                if (!resp.isSuccessful) return@runCatching null
                val body = resp.body?.string().orEmpty()
                val obj = JSONObject(body)
                if (!obj.optBoolean("ok", false)) return@runCatching null
                if (obj.optString("service") == "canon-g2770-shrike") return@runCatching null
            }
            val pageReq = Request.Builder().url("http://$ip:$port/").get().build()
            client.newCall(pageReq).execute().use { resp ->
                if (!resp.isSuccessful) return@runCatching null
                val html = resp.body?.string().orEmpty()
                if (!html.contains("Canon", ignoreCase = true)) return@runCatching null
            }
            DiscoveredServer(
                host = ip,
                httpUrl = "http://$ip:$port",
                wsUrl = "ws://$ip:$port/ws/device"
            )
        }.getOrNull()
    }
}
