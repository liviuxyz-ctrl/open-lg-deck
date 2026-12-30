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
 * Clean-Room Samsung Tizen Smart TV WebSocket Client (2016–2025+ models).
 *
 * - 2018+ Tizen (`useTls = true`): `wss://<ip>:8002/api/v2/channels/samsung.remote.control?name=<b64>[&token=<token>]`
 * - 2016–2017 Tizen (`useTls = false`): `ws://<ip>:8001/api/v2/channels/samsung.remote.control?name=<b64>`
 */
class SamsungTvClient {
    companion object {
        const val DEFAULT_CLIENT_NAME = "OpenLG Deck"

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
            return if (useTls && savedToken.isNotBlank()) {
                "$base&token=${URLEncoder.encode(savedToken.trim(), "UTF-8")}"
            } else {
                base
            }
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

    private var socket: WebSocket? = null
    private val httpClient: OkHttpClient = buildLanOkHttpClient()

    @Volatile
    var isConnected: Boolean = false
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
            .connectTimeout(6, TimeUnit.SECONDS)
            .readTimeout(0, TimeUnit.MILLISECONDS)
            .build()
    }

    suspend fun connect(
        host: String,
        useTls: Boolean = true,
        savedToken: String = ""
    ): String = withContext(Dispatchers.IO) {
        disconnect()
        token = savedToken
        val url = buildWsUrl(host, useTls, savedToken)
        val ready = CompletableDeferred<String>()

        socket = httpClient.newWebSocket(Request.Builder().url(url).build(), object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                isConnected = true
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                val msg = runCatching { JSONObject(text) }.getOrNull() ?: return
                when (msg.optString("event")) {
                    "ms.channel.connect" -> {
                        val newToken = msg.optJSONObject("data")?.optString("token").orEmpty()
                        val resolved = newToken.ifBlank { savedToken }
                        token = resolved
                        isConnected = true
                        if (!ready.isCompleted) ready.complete(resolved)
                    }
                    "ms.channel.unauthorized" -> {
                        val err = RuntimeException("Samsung TV denied access — tap Allow on your TV screen")
                        if (!ready.isCompleted) ready.completeExceptionally(err)
                    }
                    "ms.channel.timeOut" -> {
                        val err = RuntimeException("Samsung TV pairing timed out — tap Allow on TV")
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

        withTimeout(45_000) { ready.await() }
    }

    private fun handleDrop() {
        isConnected = false
        socket = null
        onDisconnected?.invoke()
    }

    private suspend fun sendJson(payload: JSONObject) = withContext(Dispatchers.IO) {
        val ws = socket ?: error("Not connected to a Samsung TV")
        if (!ws.send(payload.toString())) {
            error("Failed to send command to Samsung TV")
        }
    }

    suspend fun sendKey(samsungKey: String) = sendJson(buildRemoteKeyPayload(samsungKey))
    suspend fun sendButton(name: String) = sendKey(mapButtonToSamsungKey(name))
    suspend fun volumeUp() = sendKey("KEY_VOLUP")
    suspend fun volumeDown() = sendKey("KEY_VOLDOWN")
    suspend fun toggleMute() = sendKey("KEY_MUTE")
    suspend fun channelUp() = sendKey("KEY_CHUP")
    suspend fun channelDown() = sendKey("KEY_CHDOWN")
    suspend fun powerOff() = sendKey("KEY_POWER")
    suspend fun openSourceMenu() = sendKey("KEY_SOURCE")
    suspend fun play() = sendKey("KEY_PLAY")
    suspend fun pause() = sendKey("KEY_PAUSE")
    suspend fun rewind() = sendKey("KEY_REWIND")
    suspend fun fastForward() = sendKey("KEY_FF")
    suspend fun insertText(text: String) = sendJson(buildTextInputPayload(text))
    suspend fun launchApp(appId: String) = sendJson(buildAppLaunchPayload(appId))

    fun disconnect() {
        isConnected = false
        socket?.close(1000, "bye")
        socket = null
    }
}
