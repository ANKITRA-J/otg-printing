package com.canonbridge.g2770.bridge

import java.net.Inet4Address
import java.net.NetworkInterface
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject

/**
 * Zero-permission local network helper: inspects this phone's Wi-Fi IPv4 address
 * and discovers any Canon G2770 bridge server running on the same LAN subnet.
 */
object LanDiscovery {
    data class LanInfo(
        val phoneIp: String?,
        val subnetPrefix: String?
    )

    data class DiscoveredServer(
        val host: String,
        val httpUrl: String,
        val wsUrl: String
    )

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

    suspend fun scanForBridgeServer(port: Int = 8080): DiscoveredServer? = withContext(Dispatchers.IO) {
        val info = inspectPhoneNetwork()
        val prefix = info.subnetPrefix ?: return@withContext null

        val hosts = (1..254)
            .map { "$prefix.$it" }
            .filter { it != info.phoneIp }

        val client = OkHttpClient.Builder()
            .connectTimeout(280, TimeUnit.MILLISECONDS)
            .readTimeout(450, TimeUnit.MILLISECONDS)
            .build()

        val found = AtomicBoolean(false)
        val sem = Semaphore(48)

        coroutineScope {
            val checks = hosts.map { ip ->
                async {
                    if (found.get()) return@async null
                    sem.withPermit {
                        if (found.get()) return@async null
                        val server = probeHost(client, ip, port)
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
                if (!JSONObject(body).optBoolean("ok", false)) return@runCatching null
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
