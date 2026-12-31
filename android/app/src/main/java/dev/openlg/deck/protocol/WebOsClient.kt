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
import org.json.JSONArray
import org.json.JSONObject
import java.net.URI
import java.net.URLEncoder
import java.security.SecureRandom
import java.security.cert.X509Certificate
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManager
import javax.net.ssl.X509TrustManager

data class TvApp(val id: String, val title: String)
data class TvInput(val id: String, val label: String)

data class TvSystemApp(
    val id: String,
    val title: String,
    val version: String = "",
    val vendor: String = "",
    val systemApp: Boolean = false,
    val type: String = ""
)

data class TvServiceInfo(
    val name: String,
    val version: String
)

data class TvSystemInfo(
    val modelName: String = "",
    val serialNumber: String = ""
)

data class TvConnectionInfo(
    val wifiMac: String = "",
    val wiredMac: String = "",
    val p2pMac: String = ""
) {
    val primaryMac: String get() = wifiMac.ifBlank { wiredMac }
}

data class TvChannel(
    val id: String,
    val number: String,
    val name: String,
    val type: String = "",
    val hd: Boolean = false,
    val serviceType: Int = 0,
    val scrambled: Boolean = false,
    val radio: Boolean = false,
    val adult: Boolean = false,
    val locked: Boolean = false,
    val frequencyKhz: Long? = null
)

data class TvCurrentChannel(
    val id: String = "",
    val number: String = "",
    val name: String = "",
    val type: String = "",
    val physicalNumber: Int? = null,
    val frequencyKhz: Long? = null,
    val tsid: Int? = null,
    val svcid: Int? = null,
    val onid: Int? = null,
    val isScrambled: Boolean = false,
    val isDescrambled: Boolean = false,
    val isHevc: Boolean = false
) {
    val frequencyMhz: Double?
        get() = frequencyKhz?.let { Math.round((it / 1000.0) * 10.0) / 10.0 }
}

data class TvSettingsSnapshot(
    val locked: Boolean = false,
    val error: String? = null,
    val picture: Map<String, String> = emptyMap(),
    val sound: Map<String, String> = emptyMap(),
    val option: Map<String, String> = emptyMap(),
    val network: Map<String, String> = emptyMap()
)

data class TvSoftwareInfo(
    val modelName: String = "",
    val productName: String = "",
    val majorVersion: String = "",
    val minorVersion: String = ""
) {
    /** Compact display label for the hardware console readout strip 📟 */
    val displayLabel: String
        get() = buildString {
            val base = modelName.ifBlank { productName.ifBlank { "LG webOS TV" } }
            append(base)
            if (majorVersion.isNotBlank()) {
                append(" · v")
                append(majorVersion)
                if (minorVersion.isNotBlank()) {
                    append('.')
                    append(minorVersion)
                }
            }
        }
}

private val YT_ID_REGEX = Regex("^[a-zA-Z0-9_-]{11}$")
private val YT_PATH_REGEX = Regex("/(?:shorts|embed|live)/([a-zA-Z0-9_-]{11})")
private val ADULT_CHANNEL_REGEX = Regex(
    "\\b(18\\+|xxx|adult|hustler|dorcel|private|brazzers|redlight|playboy|vivid|superone|erox|penthouse)\\b",
    RegexOption.IGNORE_CASE
)

/**
 * Extract an 11-char YouTube video ID from any youtube.com, youtu.be, shorts, or raw ID string.
 */
fun extractYoutubeId(input: String?): String? {
    val raw = input?.trim().orEmpty()
    if (raw.isEmpty()) return null
    if (YT_ID_REGEX.matches(raw)) return raw
    return runCatching {
        val u = URI(if (raw.startsWith("http://", true) || raw.startsWith("https://", true)) raw else "https://$raw")
        val host = u.host?.lowercase().orEmpty()
        val path = u.path.orEmpty()
        if (host.contains("youtu.be")) {
            val id = path.trimStart('/').substringBefore('/')
            if (YT_ID_REGEX.matches(id)) return id
        }
        if (host.contains("youtube.com")) {
            val query = u.rawQuery.orEmpty()
            for (pair in query.split('&')) {
                val eq = pair.indexOf('=')
                if (eq > 0 && pair.substring(0, eq) == "v") {
                    val v = pair.substring(eq + 1)
                    if (YT_ID_REGEX.matches(v)) return v
                }
            }
            val m = YT_PATH_REGEX.find(path)
            if (m != null) return m.groupValues[1]
        }
        null
    }.getOrNull()
}

/**
 * 📺 Clean-Room LG webOS SSAP + Pointer Input Socket Client (OkHttp).
 *
 * Talks directly to your LG TV over Wi-Fi (`ws://<ip>:3000` or `wss://<ip>:3001`).
 * Supports live SSAP subscriptions, pointer keepalive + auto-retry, 234-channel tuner + EPG,
 * picture/sound settings, interactive TV alerts, and native YouTube launching. 🫡
 */
class WebOsClient {
    private val reqSeq = AtomicInteger(1)
    private val pending = ConcurrentHashMap<String, CompletableDeferred<JSONObject>>()
    private val subscriptions = ConcurrentHashMap<String, (JSONObject) -> Unit>()
    private var controlSocket: WebSocket? = null
    @Volatile
    private var pointerSocket: WebSocket? = null
    private val httpClient: OkHttpClient = buildLanOkHttpClient()

    @Volatile
    var isConnected: Boolean = false
        private set

    @Volatile
    var clientKey: String = ""
        private set

    var onPairingPrompt: ((String) -> Unit)? = null
    var onDisconnected: (() -> Unit)? = null

    /**
     * LG webOS 5+/22+/23+/24+ uses a self-signed TLS cert on local LAN port 3001.
     * This scoped OkHttpClient is used ONLY for local LG TV WebSocket sessions.
     */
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
        savedClientKey: String = "",
        pairingType: String = "PROMPT",
        forcePairing: Boolean = false
    ): String = withContext(Dispatchers.IO) {
        disconnect()
        clientKey = if (forcePairing) "" else savedClientKey
        val scheme = if (useTls) "wss" else "ws"
        val port = if (useTls) 3001 else 3000
        val url = "$scheme://$host:$port"

        val regDeferred = CompletableDeferred<JSONObject>()
        pending["register_0"] = regDeferred

        val req = Request.Builder().url(url).build()
        controlSocket = httpClient.newWebSocket(req, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                isConnected = true
                webSocket.send(buildRegisterJson(clientKey, pairingType, forcePairing).toString())
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                val msg = runCatching { JSONObject(text) }.getOrNull() ?: return
                val id = msg.optString("id")
                val type = msg.optString("type")
                val payload = msg.optJSONObject("payload") ?: JSONObject()

                when (type) {
                    "response" -> {
                        val isPinMode = pairingType.equals("PIN", ignoreCase = true)
                        if (id == "register_0" && (payload.has("pairingType") || isPinMode)) {
                            val mode = payload.optString("pairingType").ifBlank { if (isPinMode) "PIN" else "PROMPT" }
                            onPairingPrompt?.invoke(mode)
                        } else {
                            pending.remove(id)?.complete(payload)
                            subscriptions[id]?.let { cb -> runCatching { cb(payload) } }
                        }
                    }
                    "registered" -> pending.remove(id)?.complete(payload)
                    "error" -> {
                        val err = RuntimeException(msg.optString("error", "webOS SSAP error"))
                        pending.remove(id)?.completeExceptionally(err)
                    }
                }
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) = handleDrop()
            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                pending.values.forEach { it.completeExceptionally(t) }
                pending.clear()
                handleDrop()
            }
        })

        val registered = withTimeout(90_000) { regDeferred.await() }
        val newKey = registered.optString("client-key", clientKey)
        clientKey = newKey
        newKey
    }

    private fun handleDrop() {
        isConnected = false
        subscriptions.clear()
        pointerSocket?.close(1000, "control dropped")
        pointerSocket = null
        onDisconnected?.invoke()
    }

    suspend fun request(uri: String, payload: JSONObject = JSONObject(), timeoutMs: Long = 6_000): JSONObject =
        withContext(Dispatchers.IO) {
            val ws = controlSocket ?: error("Not connected to an LG TV")
            val id = "req_${reqSeq.getAndIncrement()}"
            val deferred = CompletableDeferred<JSONObject>()
            pending[id] = deferred

            val envelope = JSONObject()
                .put("id", id)
                .put("type", "request")
                .put("uri", uri)
                .put("payload", payload)
            if (!ws.send(envelope.toString())) {
                pending.remove(id)
                error("WebSocket send failed for $uri")
            }

            withTimeout(timeoutMs) { deferred.await() }
        }

    /** 🔔 Live SSAP Push Subscription (instant updates when someone presses the physical remote!) */
    fun subscribe(uri: String, payload: JSONObject = JSONObject(), onEvent: (JSONObject) -> Unit): String? {
        val ws = controlSocket ?: return null
        if (!isConnected) return null
        val id = "sub_${reqSeq.getAndIncrement()}"
        subscriptions[id] = onEvent
        val envelope = JSONObject()
            .put("id", id)
            .put("type", "subscribe")
            .put("uri", uri)
            .put("payload", payload)
        ws.send(envelope.toString())
        return id
    }

    // --- 🔐 PIN Pairing (`ssap://pairing/setPin`) ---
    suspend fun submitPin(pin: String): JSONObject {
        val digits = pin.replace(Regex("\\D+"), "")
        require(digits.isNotEmpty()) { "Enter the 8-digit PIN shown on your LG TV" }
        return request("ssap://pairing/setPin", JSONObject().put("pin", digits))
    }

    // --- 🔊 Audio & Output Routing ---
    suspend fun getVolume(): Pair<Int, Boolean> {
        val r = request("ssap://audio/getVolume")
        val vs = r.optJSONObject("volumeStatus")
        val vol = when {
            r.has("volume") -> r.optInt("volume", 20)
            vs != null && vs.has("volume") -> vs.optInt("volume", 20)
            else -> 20
        }
        val muted = r.optBoolean("muted", r.optBoolean("mute", vs?.optBoolean("muteStatus", false) ?: false))
        return vol to muted
    }
    suspend fun setVolume(volume: Int) = request("ssap://audio/setVolume", JSONObject().put("volume", volume.coerceIn(0, 100)))
    suspend fun volumeUp() = request("ssap://audio/volumeUp")
    suspend fun volumeDown() = request("ssap://audio/volumeDown")
    suspend fun setMute(mute: Boolean) = request("ssap://audio/setMute", JSONObject().put("mute", mute))
    suspend fun getSoundOutput(): String = request("ssap://audio/getSoundOutput").optString("soundOutput")
    suspend fun changeSoundOutput(output: String): JSONObject =
        request("ssap://audio/changeSoundOutput", JSONObject().put("output", output))

    // --- ⚡ Power & OLED Burn-In Saver ---
    suspend fun getPowerState(): String =
        request("ssap://com.webos.service.tvpower/power/getPowerState").optString("state")
    suspend fun turnOff() = request("ssap://system/turnOff")
    suspend fun turnOffScreen() = request("ssap://com.webos.service.tvpower/power/turnOffScreen", JSONObject().put("standbyMode", "active"))
    suspend fun turnOnScreen() = request("ssap://com.webos.service.tvpower/power/turnOnScreen", JSONObject().put("standbyMode", "active"))

    // --- 📺 Channels, Live EPG & HDMI ---
    suspend fun channelUp() = request("ssap://tv/channelUp")
    suspend fun channelDown() = request("ssap://tv/channelDown")
    suspend fun openChannel(channelId: String = "", channelNumber: String = ""): JSONObject {
        val payload = JSONObject()
        if (channelId.isNotBlank()) payload.put("channelId", channelId)
        if (channelNumber.isNotBlank()) payload.put("channelNumber", channelNumber)
        return request("ssap://tv/openChannel", payload)
    }

    suspend fun getChannelList(): List<TvChannel> {
        val arr = request("ssap://tv/getChannelList", timeoutMs = 10_000).optJSONArray("channelList") ?: JSONArray()
        return List(arr.length()) { i ->
            val ch = arr.getJSONObject(i)
            val name = ch.optString("channelName")
            val svcType = ch.optInt("serviceType", 0)
            TvChannel(
                id = ch.optString("channelId"),
                number = ch.optString("channelNumber"),
                name = name,
                type = ch.optString("channelType").ifBlank { ch.optString("channelTypeName") },
                hd = ch.optBoolean("HD", false) || ch.optBoolean("HDTV", false) || svcType == 25,
                serviceType = svcType,
                scrambled = ch.optBoolean("scrambled", false),
                radio = ch.optBoolean("Radio", false) || svcType == 2,
                adult = ch.optBoolean("adultFlag", false) || ADULT_CHANNEL_REGEX.containsMatchIn(name),
                locked = ch.optBoolean("locked", false),
                frequencyKhz = if (ch.has("Frequency")) ch.optLong("Frequency") else null
            )
        }
    }

    suspend fun getCurrentChannel(): TvCurrentChannel {
        val cur = request("ssap://tv/getCurrentChannel")
        return TvCurrentChannel(
            id = cur.optString("channelId"),
            number = cur.optString("channelNumber"),
            name = cur.optString("channelName"),
            type = cur.optString("channelTypeName").ifBlank { cur.optString("channelType") },
            physicalNumber = if (cur.has("physicalNumber")) cur.optInt("physicalNumber") else null,
            isScrambled = cur.optBoolean("isScrambled", false),
            isDescrambled = cur.optBoolean("isDescrambled", false),
            isHevc = cur.optBoolean("isHEVCChannel", false)
        )
    }

    suspend fun getChannelProgramInfoRaw(): JSONObject =
        request("ssap://tv/getChannelProgramInfo", timeoutMs = 8_000)

    suspend fun switchInput(inputId: String) = request("ssap://tv/switchInput", JSONObject().put("inputId", inputId))
    suspend fun getExternalInputs(): List<TvInput> {
        val arr = request("ssap://tv/getExternalInputList").optJSONArray("devices") ?: JSONArray()
        return List(arr.length()) { i ->
            val o = arr.getJSONObject(i)
            TvInput(id = o.optString("id"), label = o.optString("label", o.optString("id")))
        }
    }

    // --- 🚀 Apps, System Apps, Native YouTube, Browser & Telemetry ---
    suspend fun listApps(): List<TvApp> {
        val arr = request("ssap://com.webos.applicationManager/listLaunchPoints").optJSONArray("launchPoints") ?: JSONArray()
        return List(arr.length()) { i ->
            val o = arr.getJSONObject(i)
            TvApp(id = o.optString("id"), title = o.optString("title", o.optString("id")))
        }
    }

    suspend fun listAllSystemApps(): List<TvSystemApp> {
        val arr = request("ssap://com.webos.applicationManager/listApps", timeoutMs = 8_000)
            .optJSONArray("apps") ?: JSONArray()
        return List(arr.length()) { i ->
            val a = arr.getJSONObject(i)
            TvSystemApp(
                id = a.optString("id"),
                title = a.optString("title").ifBlank { a.optString("id") },
                version = a.optString("version"),
                vendor = a.optString("vendor"),
                systemApp = a.optBoolean("systemApp", false),
                type = a.optString("type")
            )
        }
    }

    suspend fun launchApp(appId: String, params: JSONObject = JSONObject()) =
        request("ssap://system.launcher/launch", JSONObject().put("id", appId).put("params", params))

    suspend fun closeApp(appId: String): JSONObject =
        request("ssap://system.launcher/close", JSONObject().put("id", appId))

    suspend fun playYoutube(urlOrQuery: String): JSONObject {
        val trimmed = urlOrQuery.trim()
        require(trimmed.isNotBlank()) { "Enter a YouTube URL, video ID, or search query" }
        val videoId = extractYoutubeId(trimmed)
        val contentTarget = if (videoId != null) {
            "https://www.youtube.com/tv?v=$videoId"
        } else {
            "https://www.youtube.com/tv#/results?q=${URLEncoder.encode(trimmed, "UTF-8")}"
        }
        return launchApp("youtube.leanback.v4", JSONObject().put("contentTarget", contentTarget))
    }

    suspend fun getForegroundApp(): String =
        request("ssap://com.webos.applicationManager/getForegroundAppInfo").optString("appId")

    suspend fun getSystemInfo(): TvSystemInfo {
        val r = request("ssap://system/getSystemInfo")
        return TvSystemInfo(
            modelName = r.optString("modelName"),
            serialNumber = r.optString("serialNumber")
        )
    }

    suspend fun getConnectionInfo(): TvConnectionInfo {
        val r = request("ssap://com.webos.service.connectionmanager/getinfo")
        return TvConnectionInfo(
            wifiMac = r.optJSONObject("wifiInfo")?.optString("macAddress").orEmpty(),
            wiredMac = r.optJSONObject("wiredInfo")?.optString("macAddress").orEmpty(),
            p2pMac = r.optJSONObject("p2pInfo")?.optString("macAddress").orEmpty()
        )
    }

    suspend fun getServiceList(): List<TvServiceInfo> {
        val arr = request("ssap://api/getServiceList").optJSONArray("services") ?: JSONArray()
        return List(arr.length()) { i ->
            val s = arr.getJSONObject(i)
            TvServiceInfo(name = s.optString("name"), version = s.optString("version"))
        }
    }

    suspend fun getSoftwareInfo(): TvSoftwareInfo {
        val r = request("ssap://com.webos.service.update/getCurrentSWInformation")
        return TvSoftwareInfo(
            modelName = r.optString("model_name"),
            productName = r.optString("product_name"),
            majorVersion = r.optString("major_ver"),
            minorVersion = r.optString("minor_ver")
        )
    }

    suspend fun openUrl(url: String): JSONObject {
        val trimmed = url.trim()
        require(trimmed.isNotBlank()) { "URL cannot be empty" }
        val normalized = if (trimmed.startsWith("http://", ignoreCase = true) ||
            trimmed.startsWith("https://", ignoreCase = true)
        ) {
            trimmed
        } else {
            "https://$trimmed"
        }
        return request("ssap://system.launcher/open", JSONObject().put("target", normalized))
    }

    // --- 🎨 Picture & Sound Settings (per-key safe read so unsupported keys never break the UI) ---
    suspend fun getSystemSettingKey(category: String, key: String): String? {
        val r = request(
            "ssap://settings/getSystemSettings",
            JSONObject().put("category", category).put("keys", JSONArray(listOf(key)))
        )
        val settings = r.optJSONObject("settings") ?: return null
        return if (settings.has(key)) settings.opt(key)?.toString() else null
    }

    suspend fun setSystemSetting(category: String, key: String, value: Any): JSONObject =
        request(
            "ssap://settings/setSystemSettings",
            JSONObject()
                .put("category", category)
                .put("settings", JSONObject().put(key, value))
        )

    suspend fun readAllSettings(): TvSettingsSnapshot {
        var permError: String? = null
        suspend fun readCategory(category: String, keys: List<String>): Map<String, String> {
            val out = LinkedHashMap<String, String>()
            for (k in keys) {
                runCatching { getSystemSettingKey(category, k) }
                    .onSuccess { v -> if (v != null) out[k] = v }
                    .onFailure { err ->
                        val msg = err.message.orEmpty()
                        if (msg.contains("401") || msg.contains("403") || msg.contains("permission", true) || msg.contains("denied", true)) {
                            permError = msg
                        }
                    }
            }
            return out
        }

        val pic = readCategory("picture", listOf("pictureMode", "backlight", "brightness", "contrast", "color", "energySaving"))
        val snd = readCategory("sound", listOf("soundMode", "avSync", "soundOutput"))
        val opt = readCategory("option", listOf("country", "storeMode"))
        val net = readCategory("network", listOf("deviceName", "wolwowlOnOff"))
        val total = pic.size + snd.size + opt.size + net.size
        return TvSettingsSnapshot(
            locked = total == 0 && permError != null,
            error = if (total == 0) permError else null,
            picture = pic,
            sound = snd,
            option = opt,
            network = net
        )
    }

    // --- ⏯️ Media ---
    suspend fun play() = request("ssap://media.controls/play")
    suspend fun pause() = request("ssap://media.controls/pause")
    suspend fun rewind() = request("ssap://media.controls/rewind")
    suspend fun fastForward() = request("ssap://media.controls/fastForward")

    // --- ⌨️ Keyboard (IME) ---
    suspend fun insertText(text: String) = request("ssap://com.webos.service.ime/insertText", JSONObject().put("text", text).put("replace", 0))
    suspend fun deleteCharacters(count: Int = 1) = request("ssap://com.webos.service.ime/deleteCharacters", JSONObject().put("count", count))
    suspend fun sendEnterKey() = request("ssap://com.webos.service.ime/sendEnterKey")

    // --- 🍕 Fun Extensions: Toasts & Interactive TV Alert Dialogs ---
    suspend fun createToast(message: String) = request("ssap://system.notifications/createToast", JSONObject().put("message", message))

    suspend fun createAlert(
        title: String = "OpenTV Deck",
        message: String,
        buttons: List<String> = listOf("Got it!", "Dismiss")
    ): JSONObject {
        val btns = JSONArray()
        buttons.forEachIndexed { idx, label ->
            btns.put(JSONObject().put("label", label).put("focus", idx == 0))
        }
        return request(
            "ssap://system.notifications/createAlert",
            JSONObject()
                .put("title", title.ifBlank { "OpenTV Deck" })
                .put("message", message)
                .put("modal", true)
                .put("buttons", btns)
        )
    }

    // --- 🖱️ Pointer Input Socket (Trackpad + Hardware Buttons with Transparent Auto-Retry) ---
    private suspend fun ensurePointerSocket(forceFresh: Boolean = false): WebSocket {
        if (forceFresh) {
            pointerSocket?.close(1000, "refresh")
            pointerSocket = null
        }
        pointerSocket?.let { return it }
        val socketPath = request("ssap://com.webos.service.networkinput/getPointerInputSocket")
            .optString("socketPath")
        require(socketPath.isNotBlank()) { "TV did not return a pointer socketPath" }

        val openSignal = CompletableDeferred<WebSocket>()
        val ws = httpClient.newWebSocket(Request.Builder().url(socketPath).build(), object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                if (!openSignal.isCompleted) openSignal.complete(webSocket)
            }
            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                if (pointerSocket === webSocket) pointerSocket = null
            }
            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                if (pointerSocket === webSocket) pointerSocket = null
                if (!openSignal.isCompleted) openSignal.completeExceptionally(t)
            }
        })
        val ready = withTimeout(5_000) { openSignal.await() }
        pointerSocket = ready
        return ready
    }

    private suspend fun sendPointerFrame(frame: String) {
        val ok = runCatching { ensurePointerSocket(false).send(frame) }.getOrDefault(false)
        if (!ok) {
            // Transparently re-acquire pointer socket once if TV silently dropped an idle socket
            val retryOk = ensurePointerSocket(true).send(frame)
            if (!retryOk) error("Pointer input socket send failed")
        }
    }

    suspend fun sendButton(name: String) = sendPointerFrame("type:button\nname:${name.uppercase()}\n\n")
    suspend fun movePointer(dx: Int, dy: Int) = sendPointerFrame("type:move\ndx:$dx\ndy:$dy\ndown:0\n\n")
    suspend fun scrollPointer(dx: Int, dy: Int) = sendPointerFrame("type:scroll\ndx:$dx\ndy:$dy\n\n")
    suspend fun clickPointer() = sendPointerFrame("type:click\n\n")

    fun disconnect() {
        subscriptions.clear()
        pointerSocket?.close(1000, "bye")
        pointerSocket = null
        controlSocket?.close(1000, "bye")
        controlSocket = null
        isConnected = false
    }

    private fun buildRegisterJson(savedKey: String, pairingType: String, forcePairing: Boolean): JSONObject {
        val perms = JSONArray(
            listOf(
                "LAUNCH", "LAUNCH_WEBAPP", "APP_TO_APP", "CLOSE",
                "TEST_OPEN", "TEST_PROTECTED",
                "CONTROL_AUDIO", "CONTROL_DISPLAY", "CONTROL_INPUT_JOYSTICK",
                "CONTROL_INPUT_MEDIA_RECORDING", "CONTROL_INPUT_MEDIA_PLAYBACK",
                "CONTROL_INPUT_TV", "CONTROL_POWER",
                "READ_APP_STATUS", "READ_CURRENT_CHANNEL", "READ_INPUT_DEVICE_LIST",
                "READ_NETWORK_STATE", "READ_RUNNING_APPS", "READ_TV_CHANNEL_LIST",
                "WRITE_NOTIFICATION_TOAST", "READ_POWER_STATE", "READ_COUNTRY_INFO",
                "CONTROL_INPUT_TEXT", "CONTROL_MOUSE_AND_KEYBOARD",
                "READ_INSTALLED_APPS", "READ_SETTINGS", "WRITE_SETTINGS",
                "READ_NOTIFICATIONS", "READ_LGE_SDX"
            )
        )
        val payload = JSONObject()
            .put("forcePairing", forcePairing)
            .put("pairingType", pairingType)
            .put("manifest", JSONObject().put("manifestVersion", 1).put("appVersion", "1.1.0").put("permissions", perms))
        if (savedKey.isNotBlank() && !forcePairing) payload.put("client-key", savedKey)
        return JSONObject().put("type", "register").put("id", "register_0").put("payload", payload)
    }
}
