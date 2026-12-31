package dev.openlg.deck.protocol

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URLEncoder
import java.security.SecureRandom
import java.security.cert.X509Certificate
import java.util.Base64
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManager
import javax.net.ssl.X509TrustManager

val SAMSUNG_POPULAR_APPS = listOf(
    TvApp("111299001912", "YouTube"),
    TvApp("3201907018807", "Netflix"),
    TvApp("3201910019365", "Prime Video"),
    TvApp("3201901017640", "Disney+"),
    TvApp("3201606009684", "Spotify"),
    TvApp("3201807016597", "Apple TV"),
    TvApp("org.tizen.browser", "Web Browser")
)

/**
 * Clean-Room Multi-Generation Samsung Smart TV Client (2010–2025+ models).
 *
 * Automatically negotiates the right protocol for the TV:
 * 1. 2018+ Tizen (`wss://<ip>:8002/api/v2/channels/samsung.remote.control?name=<b64>[&token=<token>]`)
 * 2. 2016–2017 Tizen (`ws://<ip>:8001/api/v2/channels/samsung.remote.control?name=<b64>`)
 * 3. Pre-2016 Legacy SHP / Orsay (`tcp://<ip>:55000`, `iphone.livingroom.iapp.samsung` binary protocol)
 */
class SamsungTvClient {
    companion object {
        const val DEFAULT_CLIENT_NAME = "OpenTV Deck"
        const val LEGACY_APP_STRING = "iphone.livingroom.iapp.samsung"
        const val LEGACY_55000_TOKEN = "legacy-55000"
        const val WS_8001_TOKEN = "ws-8001"

        fun encodeBase64(text: String): String =
            Base64.getEncoder().encodeToString(text.toByteArray(Charsets.UTF_8))

        fun buildWsUrl(
            host: String,
            useTls: Boolean = true,
            savedToken: String = "",
            clientName: String = DEFAULT_CLIENT_NAME
        ): String {
            val scheme = if (useTls) "wss" else "ws"
            val port = if (useTls) 8002 else 8001
            val b64Name = URLEncoder.encode(encodeBase64(clientName), "UTF-8")
            val base = "$scheme://$host:$port/api/v2/channels/samsung.remote.control?name=$b64Name"
            val cleanToken = savedToken.trim()
                .takeIf { it.isNotBlank() && it != LEGACY_55000_TOKEN && it != WS_8001_TOKEN }
            return if (useTls && !cleanToken.isNullOrBlank()) {
                "$base&token=${URLEncoder.encode(cleanToken, "UTF-8")}"
            } else {
                base
            }
        }

        private fun writeLe16Bytes(out: ByteArrayOutputStream, data: ByteArray) {
            out.write(data.size and 0xFF)
            out.write((data.size shr 8) and 0xFF)
            out.write(data)
        }

        private fun writeLe16Utf8(out: ByteArrayOutputStream, value: String) {
            writeLe16Bytes(out, value.toByteArray(Charsets.UTF_8))
        }

        /**
         * Pre-2016 Samsung C/D/E/F-series Legacy TCP (:55000) authentication packet.
         */
        fun buildLegacyAuthPacket(
            localIp: String = "192.168.0.1",
            clientId: String = "00-00-00-00-00-00",
            clientName: String = DEFAULT_CLIENT_NAME
        ): ByteArray {
            val payload = ByteArrayOutputStream().apply {
                write(0x64)
                write(0x00)
                writeLe16Utf8(this, encodeBase64(localIp))
                writeLe16Utf8(this, encodeBase64(clientId))
                writeLe16Utf8(this, encodeBase64(clientName))
            }.toByteArray()

            return ByteArrayOutputStream().apply {
                write(0x00)
                writeLe16Utf8(this, LEGACY_APP_STRING)
                writeLe16Bytes(this, payload)
            }.toByteArray()
        }

        /**
         * Pre-2016 Samsung C/D/E/F-series Legacy TCP (:55000) remote key packet.
         */
        fun buildLegacyKeyPacket(samsungKey: String): ByteArray {
            val payload = ByteArrayOutputStream().apply {
                write(0x00)
                write(0x00)
                write(0x00)
                writeLe16Utf8(this, encodeBase64(samsungKey))
            }.toByteArray()

            return ByteArrayOutputStream().apply {
                write(0x00)
                writeLe16Utf8(this, LEGACY_APP_STRING)
                writeLe16Bytes(this, payload)
            }.toByteArray()
        }

        fun buildRemoteKeyPayload(samsungKey: String, cmd: String = "Click"): JSONObject =
            JSONObject()
                .put("method", "ms.remote.control")
                .put(
                    "params",
                    JSONObject()
                        .put("Cmd", cmd)
                        .put("DataOfCmd", samsungKey)
                        .put("Option", "false")
                        .put("TypeOfRemote", "SendRemoteKey")
                )

        fun buildTextInputPayload(text: String): JSONObject =
            JSONObject()
                .put("method", "ms.remote.control")
                .put(
                    "params",
                    JSONObject()
                        .put("Cmd", encodeBase64(text))
                        .put("DataOfCmd", "base64")
                        .put("TypeOfRemote", "SendInputString")
                )

        fun buildAppLaunchPayload(appId: String): JSONObject =
            JSONObject()
                .put("method", "ms.channel.emit")
                .put(
                    "params",
                    JSONObject()
                        .put("event", "ed.apps.launch")
                        .put("to", "host")
                        .put(
                            "data",
                            JSONObject()
                                .put("appId", appId)
                                .put("action_type", "DEEP_LINK")
                        )
                )

        fun mapButtonToSamsungKey(name: String): String {
            val upper = name.trim().uppercase()
            if (upper.startsWith("KEY_")) return upper
            return when (upper) {
                "UP" -> "KEY_UP"
                "DOWN" -> "KEY_DOWN"
                "LEFT" -> "KEY_LEFT"
                "RIGHT" -> "KEY_RIGHT"
                "ENTER", "OK" -> "KEY_ENTER"
                "BACK" -> "KEY_RETURN"
                "EXIT" -> "KEY_EXIT"
                "HOME" -> "KEY_HOME"
                "MENU" -> "KEY_MENU"
                "INFO" -> "KEY_INFO"
                "LIST", "GUIDE" -> "KEY_GUIDE"
                "CHLIST", "CH_LIST" -> "KEY_CH_LIST"
                "PRECH", "PREVCH" -> "KEY_PRECH"
                "CONTENTS", "SMARTHUB" -> "KEY_CONTENTS"
                "DASH", "MINUS" -> "KEY_MINUS"
                "SOURCE", "HDMI" -> "KEY_SOURCE"
                "POWER", "OFF" -> "KEY_POWER"
                "VOLUP" -> "KEY_VOLUP"
                "VOLDOWN" -> "KEY_VOLDOWN"
                "MUTE" -> "KEY_MUTE"
                "CHUP" -> "KEY_CHUP"
                "CHDOWN" -> "KEY_CHDOWN"
                "PLAY" -> "KEY_PLAY"
                "PAUSE" -> "KEY_PAUSE"
                "STOP" -> "KEY_STOP"
                "REWIND" -> "KEY_REWIND"
                "FF", "FASTFORWARD" -> "KEY_FF"
                "RED" -> "KEY_RED"
                "GREEN" -> "KEY_GREEN"
                "YELLOW" -> "KEY_YELLOW"
                "BLUE" -> "KEY_BLUE"
                "0", "1", "2", "3", "4", "5", "6", "7", "8", "9" -> "KEY_$upper"
                else -> "KEY_$upper"
            }
        }
    }

    private class PairingRejectedException(message: String) : RuntimeException(message)

    private var socket: WebSocket? = null
    private var legacySocket: Socket? = null
    private var legacyHost: String = ""
    private var legacyLocalIp: String = "192.168.0.1"
    private val httpClient: OkHttpClient = buildLanOkHttpClient()

    @Volatile
    var isConnected: Boolean = false
        private set

    @Volatile
    var isLegacyMode: Boolean = false
        private set

    @Volatile
    var activeTransportLabel: String = ""
        private set

    @Volatile
    var token: String = ""
        private set

    var onDisconnected: (() -> Unit)? = null

    private fun buildLanOkHttpClient(): OkHttpClient {
        val trustManager = object : X509TrustManager {
            override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) = Unit
            override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) = Unit
            override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
        }
        val sslContext = SSLContext.getInstance("TLS").apply {
            init(null, arrayOf<TrustManager>(trustManager), SecureRandom())
        }
        return OkHttpClient.Builder()
            .sslSocketFactory(sslContext.socketFactory, trustManager)
            .hostnameVerifier { _, _ -> true }
            .pingInterval(20, TimeUnit.SECONDS)
            .connectTimeout(4, TimeUnit.SECONDS)
            .readTimeout(0, TimeUnit.MILLISECONDS)
            .build()
    }

    /**
     * Auto-negotiates the right Samsung remote protocol:
     * - Known legacy token -> `:55000` directly
     * - Otherwise tries Tizen `:8002` (TLS) -> Tizen `:8001` (WS) -> Legacy SHP/Orsay `:55000` (TCP)
     */
    suspend fun connect(
        host: String,
        useTls: Boolean = true,
        savedToken: String = ""
    ): String = withContext(Dispatchers.IO) {
        disconnect()
        token = savedToken

        val attempts: List<String> = when {
            savedToken == LEGACY_55000_TOKEN -> listOf("legacy55000", "ws8001", "wss8002")
            useTls -> listOf("wss8002", "ws8001", "legacy55000")
            else -> listOf("ws8001", "legacy55000", "wss8002")
        }

        var lastError: Throwable? = null
        for (mode in attempts) {
            try {
                return@withContext when (mode) {
                    "wss8002" -> connectWebSocket(host, useTls = true, savedToken = savedToken)
                    "ws8001" -> connectWebSocket(host, useTls = false, savedToken = "")
                    else -> connectLegacy55000(host)
                }
            } catch (rejected: PairingRejectedException) {
                throw rejected
            } catch (err: Throwable) {
                lastError = err
                disconnectSilent()
            }
        }

        throw RuntimeException(
            "Samsung TV at $host didn't respond on ports 8002, 8001, or 55000. " +
                "Check TV Settings -> Network / External Device Manager, or use Deck -> Bluetooth HID. " +
                "(${lastError?.message ?: "connection refused"})"
        )
    }

    private suspend fun connectWebSocket(
        host: String,
        useTls: Boolean,
        savedToken: String
    ): String {
        val url = buildWsUrl(host, useTls, savedToken)
        val ready = CompletableDeferred<String>()

        val ws = httpClient.newWebSocket(Request.Builder().url(url).build(), object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                isLegacyMode = false
                isConnected = true
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                val msg = runCatching { JSONObject(text) }.getOrNull() ?: return
                when (msg.optString("event")) {
                    "ms.channel.connect" -> {
                        val newToken = msg.optJSONObject("data")?.optString("token").orEmpty()
                        val resolved = when {
                            newToken.isNotBlank() -> newToken
                            useTls -> savedToken
                            else -> WS_8001_TOKEN
                        }
                        token = resolved
                        isLegacyMode = false
                        activeTransportLabel = if (useTls) "Tizen WSS :8002" else "Tizen WS :8001"
                        isConnected = true
                        if (!ready.isCompleted) ready.complete(resolved)
                    }
                    "ms.channel.unauthorized" -> {
                        val err = PairingRejectedException("Samsung TV denied access — select Allow on your TV screen.")
                        if (!ready.isCompleted) ready.completeExceptionally(err)
                    }
                    "ms.channel.timeOut" -> {
                        val err = PairingRejectedException("Samsung TV pairing timed out — select Allow on your TV screen.")
                        if (!ready.isCompleted) ready.completeExceptionally(err)
                    }
                }
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                if (socket === webSocket) handleDrop()
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                if (!ready.isCompleted) ready.completeExceptionally(t)
                if (socket === webSocket) handleDrop()
            }
        })
        socket = ws

        return withTimeout(45_000) { ready.await() }
    }

    /**
     * Pre-2016 Samsung C/D/E/F-series Legacy TCP (:55000) handshake.
     */
    private fun connectLegacy55000(host: String): String {
        val sock = Socket()
        sock.connect(InetSocketAddress(host, 55000), 3500)
        sock.soTimeout = 45_000
        val localIp = sock.localAddress?.hostAddress ?: "192.168.0.1"
        val out = sock.getOutputStream()
        val input = DataInputStream(sock.getInputStream())

        out.write(buildLegacyAuthPacket(localIp = localIp))
        out.flush()

        // Read TV handshake reply frames (0x0A 0x00 = waiting for user Allow, 0x64 0x00 0x01 = granted, 0x64 0x00 0x00 = denied)
        val deadline = System.currentTimeMillis() + 45_000
        while (System.currentTimeMillis() < deadline) {
            val firstByte = input.read()
            if (firstByte == -1) break
            val appLen = readLe16(input)
            if (appLen < 0 || appLen > 4096) break
            val appBytes = ByteArray(appLen)
            input.readFully(appBytes)
            val payloadLen = readLe16(input)
            if (payloadLen < 0 || payloadLen > 4096) break
            val payload = ByteArray(payloadLen)
            input.readFully(payload)

            if (payload.size >= 4 && payload[0] == 0x64.toByte() && payload[1] == 0x00.toByte()) {
                if (payload[2] == 0x01.toByte()) {
                    // Granted!
                    legacySocket = sock
                    legacyHost = host
                    legacyLocalIp = localIp
                    isLegacyMode = true
                    activeTransportLabel = "Legacy SHP :55000"
                    isConnected = true
                    token = LEGACY_55000_TOKEN
                    return LEGACY_55000_TOKEN
                } else if (payload[2] == 0x00.toByte()) {
                    runCatching { sock.close() }
                    throw PairingRejectedException("Samsung TV denied access — select Allow on your TV screen.")
                }
            }
            if (payload.size >= 2 && payload[0] == 0x65.toByte() && payload[1] == 0x00.toByte()) {
                runCatching { sock.close() }
                throw PairingRejectedException("Samsung TV pairing timed out — try again and select Allow on TV.")
            }
            // 0x0A 0x00 = TV is showing Allow prompt on screen — keep waiting for next frame
        }

        // Some older C/D-series TVs accept commands immediately after auth without a 0x64 reply
        legacySocket = sock
        legacyHost = host
        legacyLocalIp = localIp
        isLegacyMode = true
        activeTransportLabel = "Legacy SHP :55000"
        isConnected = true
        token = LEGACY_55000_TOKEN
        return LEGACY_55000_TOKEN
    }

    private fun readLe16(input: DataInputStream): Int {
        val lo = input.read()
        val hi = input.read()
        if (lo == -1 || hi == -1) return -1
        return lo or (hi shl 8)
    }

    private fun sendLegacyKey(samsungKey: String) {
        val packet = buildLegacyKeyPacket(samsungKey)
        val firstTry = runCatching {
            val s = legacySocket
            if (s == null || s.isClosed || !s.isConnected) error("closed")
            s.getOutputStream().apply {
                write(packet)
                flush()
            }
        }
        if (firstTry.isSuccess) return

        // Samsung E/F series often drops idle :55000 sockets after ~10s — transparently reopen + resend!
        runCatching { legacySocket?.close() }
        val fresh = Socket()
        fresh.connect(InetSocketAddress(legacyHost, 55000), 3000)
        fresh.soTimeout = 3000
        val out = fresh.getOutputStream()
        out.write(buildLegacyAuthPacket(localIp = legacyLocalIp))
        out.write(packet)
        out.flush()
        legacySocket = fresh
    }

    private fun handleDrop() {
        isConnected = false
        socket = null
        onDisconnected?.invoke()
    }

    private fun disconnectSilent() {
        isConnected = false
        isLegacyMode = false
        activeTransportLabel = ""
        socket?.close(1000, "bye")
        socket = null
        runCatching { legacySocket?.close() }
        legacySocket = null
    }

    private suspend fun sendJson(payload: JSONObject) = withContext(Dispatchers.IO) {
        val ws = socket ?: error("Not connected to a Samsung TV")
        if (!ws.send(payload.toString())) {
            error("Failed to send command to Samsung TV")
        }
    }

    suspend fun sendKey(samsungKey: String) = withContext(Dispatchers.IO) {
        if (isLegacyMode) {
            sendLegacyKey(samsungKey)
        } else {
            sendJson(buildRemoteKeyPayload(samsungKey))
        }
    }

    suspend fun sendButton(name: String) = sendKey(mapButtonToSamsungKey(name))
    suspend fun volumeUp() = sendKey("KEY_VOLUP")
    suspend fun volumeDown() = sendKey("KEY_VOLDOWN")
    suspend fun toggleMute() = sendKey("KEY_MUTE")
    suspend fun channelUp() = sendKey("KEY_CHUP")
    suspend fun channelDown() = sendKey("KEY_CHDOWN")
    suspend fun powerOff() = sendKey(if (isLegacyMode) "KEY_POWEROFF" else "KEY_POWER")
    suspend fun openSourceMenu() = sendKey("KEY_SOURCE")
    suspend fun play() = sendKey("KEY_PLAY")
    suspend fun pause() = sendKey("KEY_PAUSE")
    suspend fun rewind() = sendKey("KEY_REWIND")
    suspend fun fastForward() = sendKey("KEY_FF")

    suspend fun insertText(text: String) {
        if (isLegacyMode) error("Direct keyboard typing requires a 2016+ Samsung Tizen TV")
        sendJson(buildTextInputPayload(text))
    }

    suspend fun launchApp(appId: String) {
        if (isLegacyMode) error("Direct app launching requires a 2016+ Samsung Tizen TV — use Smart Hub / Menu on remote")
        sendJson(buildAppLaunchPayload(appId))
    }

    fun disconnect() {
        disconnectSilent()
    }
}
