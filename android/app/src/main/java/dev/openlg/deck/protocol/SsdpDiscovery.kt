package dev.openlg.deck.protocol

import android.content.Context
import android.net.wifi.WifiManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.SocketTimeoutException
import java.net.URLDecoder

data class DiscoveredTv(
    val ip: String,
    val name: String,
    val location: String = "",
    val mac: String = ""
)

/**
 * 📡 SSDP Multicast Discovery for LG webOS TVs.
 *
 * Remember the 5 Dalvik instructions we decompiled with `zword 0.2.4`?
 * `ST: urn:lge-com:service:webos-second-screen:1` — that's the magic bat-signal! 🦇📺
 */
object SsdpDiscovery {
    private const val MULTICAST_ADDR = "239.255.255.250"
    private const val SSDP_PORT = 1900
    const val LG_WEBOS_ST = "urn:lge-com:service:webos-second-screen:1"

    private val searchPayload = buildString {
        append("M-SEARCH * HTTP/1.1\r\n")
        append("HOST: $MULTICAST_ADDR:$SSDP_PORT\r\n")
        append("MAN: \"ssdp:discover\"\r\n")
        append("MX: 2\r\n")
        append("ST: $LG_WEBOS_ST\r\n\r\n")
    }.toByteArray(Charsets.UTF_8)

    suspend fun discover(context: Context, timeoutMs: Int = 2500): List<DiscoveredTv> =
        withContext(Dispatchers.IO) {
            val wifi = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
            val multicastLock = wifi?.createMulticastLock("openlg-ssdp")?.apply {
                setReferenceCounted(true)
                acquire()
            }

            val found = linkedMapOf<String, DiscoveredTv>()
            try {
                DatagramSocket().use { socket ->
                    socket.soTimeout = 450
                    val group = InetAddress.getByName(MULTICAST_ADDR)
                    // Send two pings in case Wi-Fi drops the first one 🙃
                    socket.send(DatagramPacket(searchPayload, searchPayload.size, group, SSDP_PORT))
                    socket.send(DatagramPacket(searchPayload, searchPayload.size, group, SSDP_PORT))

                    val deadline = System.currentTimeMillis() + timeoutMs
                    val buf = ByteArray(4096)
                    while (System.currentTimeMillis() < deadline) {
                        val rx = DatagramPacket(buf, buf.size)
                        try {
                            socket.receive(rx)
                            val raw = String(rx.data, 0, rx.length, Charsets.UTF_8)
                            parseResponse(raw, rx.address.hostAddress ?: "")?.let { tv ->
                                found[tv.ip] = tv
                            }
                        } catch (_: SocketTimeoutException) {
                            // keep looping until deadline
                        }
                    }
                }
            } finally {
                if (multicastLock?.isHeld == true) multicastLock.release()
            }
            found.values.toList()
        }

    fun parseResponse(raw: String, remoteIp: String): DiscoveredTv? {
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
        val isLg = st.contains("webos-second-screen", ignoreCase = true) ||
            server.contains("webos", ignoreCase = true) ||
            usn.contains("lge", ignoreCase = true)
        if (!isLg || remoteIp.isBlank()) return null

        val rawName = headers["dlna-devicename.lge.com"]
        val name = if (!rawName.isNullOrBlank()) {
            runCatching { URLDecoder.decode(rawName, "UTF-8") }.getOrDefault(rawName)
        } else {
            server.ifBlank { "LG webOS TV ($remoteIp)" }
        }
        return DiscoveredTv(ip = remoteIp, name = name, location = headers["location"].orEmpty())
    }
}
