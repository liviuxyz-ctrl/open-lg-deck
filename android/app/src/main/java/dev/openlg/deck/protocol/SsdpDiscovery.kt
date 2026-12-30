package dev.openlg.deck.protocol

import android.content.Context
import android.net.wifi.WifiManager
import dev.openlg.deck.data.normalizeMac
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
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.Socket
import java.net.SocketTimeoutException
import java.net.URLDecoder
import java.util.concurrent.TimeUnit

data class DiscoveredTv(
    val ip: String,
    val name: String,
    val location: String = "",
    val mac: String = "",
    val brand: String = "lg", // "lg" or "samsung"
    val tokenAuthSupport: Boolean = true,
    val suggestedTls: Boolean = true
)

data class SamsungRestDeviceInfo(
    val name: String = "",
    val modelName: String = "",
    val wifiMac: String = "",
    val tokenAuthSupport: Boolean = true
) {
    val displayName: String
        get() = when {
            name.isNotBlank() -> name
            modelName.isNotBlank() -> "Samsung $modelName"
            else -> "Samsung Smart TV"
        }
}

/**
 * Multi-Brand SSDP Multicast Discovery for LG webOS and Samsung Tizen Smart TVs.
 */
object SsdpDiscovery {
    private const val MULTICAST_ADDR = "239.255.255.250"
    private const val SSDP_PORT = 1900

    const val LG_WEBOS_ST = "urn:lge-com:service:webos-second-screen:1"
    const val SAMSUNG_REMOTE_ST = "urn:samsung.com:device:RemoteControlReceiver:1"
    const val DIAL_ST = "urn:dial-multiscreen-org:service:dial:1"

    private val LEGACY_WEBOS_REGEX = Regex("webos[/\\s]?([1-4])\\b", RegexOption.IGNORE_CASE)
    private val SAMSUNG_PORT_REGEX = Regex(":(8001|8002|9197|7676|55000)(?:/|$)")
    private val XML_FRIENDLY_NAME_REGEX = Regex("<friendlyName>\\s*([^<]+?)\\s*</friendlyName>", RegexOption.IGNORE_CASE)
    private val XML_MODEL_NAME_REGEX = Regex("<modelName>\\s*([^<]+?)\\s*</modelName>", RegexOption.IGNORE_CASE)

    private val probeHttp: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(1500, TimeUnit.MILLISECONDS)
        .readTimeout(1500, TimeUnit.MILLISECONDS)
        .build()

    private fun buildSearchPacket(st: String): ByteArray = buildString {
        append("M-SEARCH * HTTP/1.1\r\n")
        append("HOST: $MULTICAST_ADDR:$SSDP_PORT\r\n")
        append("MAN: \"ssdp:discover\"\r\n")
        append("MX: 2\r\n")
        append("ST: $st\r\n\r\n")
    }.toByteArray(Charsets.UTF_8)

    private val searchPayloads = listOf(
        buildSearchPacket(LG_WEBOS_ST),
        buildSearchPacket(SAMSUNG_REMOTE_ST),
        buildSearchPacket(DIAL_ST)
    )

    suspend fun discover(context: Context, timeoutMs: Int = 2200): List<DiscoveredTv> =
        withContext(Dispatchers.IO) {
            coroutineScope {
                val ssdpDeferred = async { discoverViaSsdp(context, timeoutMs) }
                val sweepDeferred = async {
                    val (prefixes, selfIps) = detectLocalLanPrefixes(context)
                    if (prefixes.isEmpty()) emptyList()
                    else prefixes.flatMap { prefix ->
                        sweepSubnet(prefix = prefix, skipIps = selfIps, concurrency = 48, connectTimeoutMs = 350)
                    }
                }

                val ssdpHits = ssdpDeferred.await()
                val sweepHits = sweepDeferred.await()
                val merged = mergeDiscoveredTvs(ssdpHits, sweepHits)

                // Enrich any Samsung TVs with REST metadata (:8001/api/v2/) or UPnP XML friendlyName (SHP/Legacy models)
                merged.map { tv ->
                    async {
                        if (tv.brand == "samsung" && (tv.mac.isBlank() || tv.name.startsWith("Samsung Smart TV") || tv.name.startsWith("SHP", true))) {
                            val info = fetchSamsungRestInfo(tv.ip)
                            if (info != null) {
                                tv.copy(
                                    name = info.displayName,
                                    mac = info.wifiMac.ifBlank { tv.mac },
                                    tokenAuthSupport = info.tokenAuthSupport,
                                    suggestedTls = info.tokenAuthSupport
                                )
                            } else {
                                val upnpName = fetchUpnpFriendlyName(tv.location)
                                val hasLegacy55000 = isTcpPortOpen(tv.ip, 55000, 450)
                                tv.copy(
                                    name = upnpName ?: "Samsung TV (${tv.ip})",
                                    tokenAuthSupport = !hasLegacy55000 && tv.tokenAuthSupport,
                                    suggestedTls = !hasLegacy55000 && tv.suggestedTls
                                )
                            }
                        } else tv
                    }
                }.awaitAll()
            }
        }

    private fun discoverViaSsdp(context: Context, timeoutMs: Int): List<DiscoveredTv> {
        val wifi = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
        val multicastLock = wifi?.createMulticastLock("openlg-ssdp")?.apply {
            setReferenceCounted(true)
            acquire()
        }

        val found = linkedMapOf<String, DiscoveredTv>()
        try {
            DatagramSocket().use { socket ->
                socket.soTimeout = 350
                val group = InetAddress.getByName(MULTICAST_ADDR)
                // Send two bursts across LG webOS + Samsung Tizen SSDP targets
                repeat(2) {
                    for (payload in searchPayloads) {
                        runCatching {
                            socket.send(DatagramPacket(payload, payload.size, group, SSDP_PORT))
                        }
                    }
                }

                val deadline = System.currentTimeMillis() + timeoutMs
                val buf = ByteArray(4096)
                while (System.currentTimeMillis() < deadline) {
                    val rx = DatagramPacket(buf, buf.size)
                    try {
                        socket.receive(rx)
                        val raw = String(rx.data, 0, rx.length, Charsets.UTF_8)
                        parseResponse(raw, rx.address.hostAddress ?: "")?.let { tv ->
                            val prev = found[tv.ip]
                            if (prev == null || (prev.mac.isBlank() && tv.mac.isNotBlank()) || prev.name.startsWith("Samsung Smart TV")) {
                                found[tv.ip] = tv
                            }
                        }
                    } catch (_: SocketTimeoutException) {
                        // keep listening until deadline
                    }
                }
            }
        } finally {
            if (multicastLock?.isHeld == true) multicastLock.release()
        }
        return found.values.toList()
    }

    /**
     * Extracts a /24 prefix (e.g. "192.168.0") from RFC1918 private LAN IPv4 addresses only.
     * Explicitly rejects Tailscale CGNAT (100.64.0.0/10), loopback (127.x), and link-local (169.254.x).
     */
    fun extractPrivateLanPrefix(ip: String): String? {
        val parts = ip.trim().split('.')
        if (parts.size != 4) return null
        val a = parts[0].toIntOrNull() ?: return null
        val b = parts[1].toIntOrNull() ?: return null
        val c = parts[2].toIntOrNull() ?: return null
        val d = parts[3].toIntOrNull() ?: return null
        if (a !in 0..255 || b !in 0..255 || c !in 0..255 || d !in 0..255) return null

        val isPrivateLan = (a == 192 && b == 168) ||
            (a == 10) ||
            (a == 172 && b in 16..31)
        if (!isPrivateLan) return null
        return "$a.$b.$c"
    }

    private fun detectLocalLanPrefixes(context: Context): Pair<List<String>, Set<String>> {
        val prefixes = linkedSetOf<String>()
        val selfIps = linkedSetOf<String>()

        // 1. Prefer Wi-Fi IPv4 directly from WifiManager
        runCatching {
            val wifi = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
            @Suppress("DEPRECATION")
            val ipInt = wifi?.connectionInfo?.ipAddress ?: 0
            if (ipInt != 0) {
                val ipStr = "${ipInt and 0xff}.${(ipInt shr 8) and 0xff}.${(ipInt shr 16) and 0xff}.${(ipInt shr 24) and 0xff}"
                selfIps += ipStr
                extractPrivateLanPrefix(ipStr)?.let { prefixes += it }
            }
        }

        // 2. Fallback / secondary scan of non-VPN NetworkInterfaces (ignores tun/tailscale/wg)
        runCatching {
            val ifaces = NetworkInterface.getNetworkInterfaces() ?: return@runCatching
            while (ifaces.hasMoreElements()) {
                val iface = ifaces.nextElement()
                if (!iface.isUp || iface.isLoopback) continue
                val ifaceName = iface.name.orEmpty().lowercase()
                if (ifaceName.startsWith("tun") || ifaceName.startsWith("tap") ||
                    ifaceName.startsWith("tailscale") || ifaceName.startsWith("wg") ||
                    ifaceName.startsWith("rmnet") || ifaceName.startsWith("ccmni")
                ) continue
                val addrs = iface.inetAddresses
                while (addrs.hasMoreElements()) {
                    val addr = addrs.nextElement()
                    if (addr is Inet4Address && !addr.isLoopbackAddress) {
                        val ipStr = addr.hostAddress ?: continue
                        selfIps += ipStr
                        extractPrivateLanPrefix(ipStr)?.let { prefixes += it }
                    }
                }
            }
        }

        return prefixes.toList() to selfIps
    }

    /**
     * Fast parallel /24 TCP+HTTP fallback sweep for Samsung Tizen (:8001) and LG webOS (:3001 / :3000).
     * Works reliably even when routers drop UDP SSDP multicast or Tailscale VPN is active.
     */
    suspend fun sweepSubnet(
        prefix: String,
        skipIps: Set<String> = emptySet(),
        concurrency: Int = 48,
        connectTimeoutMs: Int = 350
    ): List<DiscoveredTv> = coroutineScope {
        val sem = Semaphore(concurrency)
        (1..254).mapNotNull { host ->
            val ip = "$prefix.$host"
            if (ip in skipIps) return@mapNotNull null
            async(Dispatchers.IO) {
                sem.withPermit {
                    probeHostForTv(ip, connectTimeoutMs)
                }
            }
        }.awaitAll().filterNotNull()
    }

    private suspend fun probeHostForTv(ip: String, connectTimeoutMs: Int): DiscoveredTv? = coroutineScope {
        // Probe Samsung Tizen (:8001), Samsung Legacy SHP (:55000), and LG webOS (:3001 WSS, :3000 WS) concurrently
        val p8001 = async { isTcpPortOpen(ip, 8001, connectTimeoutMs) }
        val p55000 = async { isTcpPortOpen(ip, 55000, connectTimeoutMs) }
        val p3001 = async { isTcpPortOpen(ip, 3001, connectTimeoutMs) }
        val p3000 = async { isTcpPortOpen(ip, 3000, connectTimeoutMs) }

        if (p8001.await()) {
            val info = fetchSamsungRestInfo(ip)
            if (info != null) {
                return@coroutineScope DiscoveredTv(
                    ip = ip,
                    name = info.displayName,
                    mac = info.wifiMac,
                    brand = "samsung",
                    tokenAuthSupport = info.tokenAuthSupport,
                    suggestedTls = info.tokenAuthSupport
                )
            }
        }
        if (p55000.await()) {
            return@coroutineScope DiscoveredTv(
                ip = ip,
                name = "Samsung TV ($ip)",
                brand = "samsung",
                tokenAuthSupport = false,
                suggestedTls = false
            )
        }
        val lg3001 = p3001.await()
        val lg3000 = p3000.await()
        if (lg3001 || lg3000) {
            return@coroutineScope DiscoveredTv(
                ip = ip,
                name = "LG webOS TV ($ip)",
                brand = "lg",
                tokenAuthSupport = lg3001,
                suggestedTls = lg3001
            )
        }
        null
    }

    private fun isTcpPortOpen(ip: String, port: Int, timeoutMs: Int): Boolean = runCatching {
        Socket().use { sock ->
            sock.connect(InetSocketAddress(ip, port), timeoutMs)
            true
        }
    }.getOrDefault(false)

    /**
     * Merges SSDP and /24 TCP sweep hits by IP, preferring richer names, MACs, and Samsung REST metadata.
     */
    fun mergeDiscoveredTvs(ssdpHits: List<DiscoveredTv>, sweepHits: List<DiscoveredTv>): List<DiscoveredTv> {
        val byIp = linkedMapOf<String, DiscoveredTv>()
        for (tv in ssdpHits) {
            byIp[tv.ip] = tv
        }
        for (tv in sweepHits) {
            val prev = byIp[tv.ip]
            if (prev == null) {
                byIp[tv.ip] = tv
            } else {
                val keepPrevName = prev.name.isNotBlank() &&
                    !prev.name.startsWith("LG webOS TV (") &&
                    !prev.name.startsWith("Samsung Smart TV")
                byIp[tv.ip] = prev.copy(
                    name = if (keepPrevName) prev.name else tv.name.ifBlank { prev.name },
                    mac = prev.mac.ifBlank { tv.mac },
                    brand = if (tv.brand == "samsung" && tv.mac.isNotBlank()) "samsung" else prev.brand,
                    tokenAuthSupport = if (tv.brand == "samsung" && tv.mac.isNotBlank()) tv.tokenAuthSupport else prev.tokenAuthSupport,
                    suggestedTls = if (tv.brand == "samsung" && tv.mac.isNotBlank()) tv.suggestedTls else prev.suggestedTls
                )
            }
        }
        return byIp.values.toList()
    }

    fun fetchUpnpFriendlyName(locationUrl: String): String? {
        if (locationUrl.isBlank() || !locationUrl.startsWith("http", ignoreCase = true)) return null
        return runCatching {
            val req = Request.Builder()
                .url(locationUrl)
                .header("User-Agent", "OpenLGDeck/0.3")
                .get()
                .build()
            probeHttp.newCall(req).execute().use { res ->
                if (!res.isSuccessful) return@runCatching null
                parseUpnpFriendlyName(res.body?.string().orEmpty())
            }
        }.getOrNull()
    }

    fun parseUpnpFriendlyName(xml: String): String? {
        if (xml.isBlank()) return null
        val friendly = XML_FRIENDLY_NAME_REGEX.find(xml)?.groupValues?.getOrNull(1)?.trim()
        val model = XML_MODEL_NAME_REGEX.find(xml)?.groupValues?.getOrNull(1)?.trim()
        return when {
            !friendly.isNullOrBlank() -> friendly
            !model.isNullOrBlank() -> "Samsung $model"
            else -> null
        }
    }

    fun fetchSamsungRestInfo(ip: String): SamsungRestDeviceInfo? = runCatching {
        val req = Request.Builder()
            .url("http://$ip:8001/api/v2/")
            .header("User-Agent", "OpenLGDeck/0.3")
            .get()
            .build()
        probeHttp.newCall(req).execute().use { res ->
            if (!res.isSuccessful) return@runCatching null
            parseSamsungDeviceInfoJson(res.body?.string().orEmpty())
        }
    }.getOrNull()

    fun parseSamsungDeviceInfoJson(jsonText: String): SamsungRestDeviceInfo? {
        if (jsonText.isBlank()) return null
        return runCatching {
            val root = JSONObject(jsonText)
            val dev = root.optJSONObject("device") ?: return@runCatching null
            val rawName = dev.optString("name").ifBlank { root.optString("name") }
            val modelName = dev.optString("modelName").ifBlank { dev.optString("model") }
            val wifiMac = normalizeMac(dev.optString("wifiMac").ifBlank { dev.optString("mac") })
            val tokenStr = dev.optString("TokenAuthSupport")
            val tokenAuth = when {
                tokenStr.equals("false", ignoreCase = true) -> false
                tokenStr.equals("true", ignoreCase = true) -> true
                dev.has("TokenAuthSupport") -> dev.optBoolean("TokenAuthSupport", true)
                else -> true
            }
            SamsungRestDeviceInfo(
                name = rawName.trim(),
                modelName = modelName.trim(),
                wifiMac = wifiMac,
                tokenAuthSupport = tokenAuth
            )
        }.getOrNull()
    }

    fun parseResponse(raw: String, remoteIp: String): DiscoveredTv? {
        if (remoteIp.isBlank()) return null
        val headers = raw.lines()
            .drop(1)
            .mapNotNull { line ->
                val idx = line.indexOf(':')
                if (idx <= 0) null
                else line.substring(0, idx).trim().lowercase() to line.substring(idx + 1).trim()
            }
            .toMap()

        val st = headers["st"] ?: headers["nt"] ?: ""
        val server = headers["server"] ?: ""
        val usn = headers["usn"] ?: ""
        val location = headers["location"].orEmpty()

        val isLg = st.contains("webos-second-screen", ignoreCase = true) ||
            server.contains("webos", ignoreCase = true) ||
            usn.contains("lge", ignoreCase = true)

        if (isLg) {
            val rawName = headers["dlna-devicename.lge.com"]
            val name = if (!rawName.isNullOrBlank()) {
                runCatching { URLDecoder.decode(rawName, "UTF-8") }.getOrDefault(rawName)
            } else {
                server.ifBlank { "LG webOS TV ($remoteIp)" }
            }
            // LG WebOS 1.x–4.x uses ws://:3000; WebOS 5+ (2020/2021+) uses wss://:3001
            val isLegacyWebOs = LEGACY_WEBOS_REGEX.containsMatchIn("$server $name")
            return DiscoveredTv(
                ip = remoteIp,
                name = name,
                location = location,
                brand = "lg",
                tokenAuthSupport = !isLegacyWebOs,
                suggestedTls = !isLegacyWebOs
            )
        }

        val isSamsung = st.contains("samsung", ignoreCase = true) ||
            usn.contains("samsung", ignoreCase = true) ||
            server.contains("samsung", ignoreCase = true) ||
            server.contains("tizen", ignoreCase = true) ||
            SAMSUNG_PORT_REGEX.containsMatchIn(location)

        if (isSamsung) {
            val isLegacyShp = server.contains("SHP", ignoreCase = true)
            val cleanName = server.takeIf {
                it.isNotBlank() &&
                    !it.startsWith("Linux", true) &&
                    !it.startsWith("SHP", true) &&
                    !it.contains("UPnP", true)
            } ?: "Samsung Smart TV ($remoteIp)"
            return DiscoveredTv(
                ip = remoteIp,
                name = cleanName,
                location = location,
                brand = "samsung",
                tokenAuthSupport = !isLegacyShp,
                suggestedTls = !isLegacyShp
            )
        }

        return null
    }
}
