package dev.openlg.deck.protocol

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.FormBody
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

private const val LOUNGE_BASE = "https://www.youtube.com/api/lounge"
private const val YT_UA = "Mozilla/5.0 (OpenLGDeck/0.2)"

data class YouTubeVideoMeta(
    val videoId: String,
    val title: String,
    val author: String = "",
    val thumbnail: String = "https://i.ytimg.com/vi/$videoId/hqdefault.jpg",
    val url: String = "https://www.youtube.com/watch?v=$videoId",
    val isCurrent: Boolean = false,
    val isNext: Boolean = false,
    val source: String = "queue"
)

data class YouTubeLinkedDevice(
    val name: String,
    val type: String = ""
)

data class YouTubeLiveSnapshot(
    val linked: Boolean = false,
    val connected: Boolean = false,
    val screenName: String = "",
    val screenId: String = "",
    val videoId: String = "",
    val title: String = "",
    val author: String = "",
    val thumbnail: String = "",
    val playerState: Int = -1, // -1 idle, 1 playing, 2 paused, 3 buffering, 1081 ad
    val currentTime: Double = 0.0,
    val duration: Double = 0.0,
    val updatedAtMs: Long = System.currentTimeMillis(),
    val adPlaying: Boolean = false,
    val queue: List<YouTubeVideoMeta> = emptyList(),
    val nextVideo: YouTubeVideoMeta? = null,
    val hasNext: Boolean = false,
    val hasPrevious: Boolean = false,
    val autoplayMode: String = "",
    val playbackSpeed: Double = 1.0,
    val connectedDevices: List<YouTubeLinkedDevice> = emptyList()
) {
    val stateLabel: String
        get() = when (playerState) {
            1 -> "Playing"
            2 -> "Paused"
            3 -> "Buffering"
            1081 -> "Ad"
            else -> if (connected) "Idle" else if (linked) "Disconnected" else "Not Linked"
        }

    fun liveCurrentTime(nowMs: Long = System.currentTimeMillis()): Double {
        if (playerState == 1 && duration > 0.0) {
            val elapsed = (nowMs - updatedAtMs).coerceAtLeast(0L) / 1000.0
            return (currentTime + elapsed).coerceIn(0.0, duration)
        }
        return currentTime.coerceAtLeast(0.0)
    }
}

data class YouTubePairingResult(
    val screenId: String,
    val loungeToken: String,
    val screenName: String
)

private data class LoungeEvent(
    val seq: Int,
    val type: String,
    val data: Any?
)

private data class LoungeChunkResult(
    val events: List<LoungeEvent>,
    val rest: String
)

fun normalizeYouTubePairingCode(code: String): String {
    val digits = code.replace(Regex("\\D+"), "")
    require(digits.length in 9..15) {
        "Enter the 12-digit code from TV YouTube → Settings → Link with TV code"
    }
    return digits
}

private fun parseLoungeChunks(bufferText: String): LoungeChunkResult {
    val events = mutableListOf<LoungeEvent>()
    var pos = 0

    fun extractEvents(jsonText: String) {
        runCatching {
            val arr = JSONArray(jsonText)
            for (i in 0 until arr.length()) {
                val item = arr.optJSONArray(i) ?: continue
                val seq = item.optInt(0, 0)
                val inner = item.optJSONArray(1) ?: continue
                val type = inner.optString(0)
                val data = if (inner.length() > 1) inner.opt(1) else null
                if (type.isNotBlank()) {
                    events.add(LoungeEvent(seq, type, data))
                }
            }
        }
    }

    while (pos < bufferText.length) {
        while (pos < bufferText.length && (bufferText[pos] == '\n' || bufferText[pos] == '\r' || bufferText[pos] == ' ')) {
            pos++
        }
        if (pos >= bufferText.length) break

        val nl = bufferText.indexOf('\n', pos)
        if (nl == -1) break
        val lenLine = bufferText.substring(pos, nl).trim()
        val chunkLen = lenLine.toIntOrNull()
        if (chunkLen == null || chunkLen <= 0) {
            val line = bufferText.substring(pos, nl)
            extractEvents(line)
            pos = nl + 1
            continue
        }

        val bodyStart = nl + 1
        val bodyEnd = bodyStart + chunkLen
        if (bodyEnd > bufferText.length) break

        extractEvents(bufferText.substring(bodyStart, bodyEnd))
        pos = bodyEnd
    }

    return LoungeChunkResult(events, bufferText.substring(pos))
}

/**
 * ▶️ Clean-Room YouTube TV Lounge Client (12-Digit TV Link Code Protocol)
 * Gives native Android live video title, channel, 1-second scrubber, seek, Skip Ad,
 * live Up Next TV Queue, and Ad Guard support — zero API key, 100% standalone! 📺🔥
 */
class YouTubeLoungeClient(private val scope: CoroutineScope) {
    private val http: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(65, TimeUnit.SECONDS)
        .pingInterval(25, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .build()

    private val shortHttp: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(12, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .build()

    private val metaCache = ConcurrentHashMap<String, YouTubeVideoMeta>()
    private val bindMutex = Mutex()
    private val ridCounter = AtomicInteger(1)
    private val ofsCounter = AtomicInteger(0)

    @Volatile var screenId: String = ""
        private set
    @Volatile var loungeToken: String = ""
        private set
    @Volatile var screenName: String = "LG TV YouTube"
        private set
    @Volatile var isConnected: Boolean = false
        private set

    @Volatile private var sid: String = ""
    @Volatile private var gsessionid: String = ""
    @Volatile private var aid: Int = 0
    private var queueVideoIds: List<String> = emptyList()
    private var autoplayUpNextVideoId: String? = null
    private var pollJob: Job? = null
    private var activePollCall: Call? = null

    private val _snapshot = MutableStateFlow(YouTubeLiveSnapshot())
    val snapshot: StateFlow<YouTubeLiveSnapshot> = _snapshot.asStateFlow()

    var onStateChanged: ((YouTubeLiveSnapshot) -> Unit)? = null
    var onTokenRefreshed: ((String) -> Unit)? = null

    fun restoreSaved(screenId: String, loungeToken: String, screenName: String) {
        this.screenId = screenId
        this.loungeToken = loungeToken
        this.screenName = screenName.ifBlank { "LG TV YouTube" }
        _snapshot.value = _snapshot.value.copy(
            linked = screenId.isNotBlank(),
            screenId = screenId,
            screenName = this.screenName
        )
    }

    private suspend fun getVideoMeta(videoId: String): YouTubeVideoMeta = withContext(Dispatchers.IO) {
        metaCache[videoId]?.let { return@withContext it }
        val fallback = YouTubeVideoMeta(videoId = videoId, title = videoId)
        val fetched = runCatching {
            val encoded = URLEncoder.encode("https://www.youtube.com/watch?v=$videoId", "UTF-8")
            val req = Request.Builder()
                .url("https://www.youtube.com/oembed?url=$encoded&format=json")
                .header("User-Agent", YT_UA)
                .build()
            shortHttp.newCall(req).execute().use { res ->
                if (!res.isSuccessful) return@runCatching fallback
                val json = JSONObject(res.body?.string().orEmpty())
                YouTubeVideoMeta(
                    videoId = videoId,
                    title = json.optString("title").ifBlank { videoId },
                    author = json.optString("author_name"),
                    thumbnail = json.optString("thumbnail_url")
                        .ifBlank { "https://i.ytimg.com/vi/$videoId/hqdefault.jpg" }
                )
            }
        }.getOrDefault(fallback)
        metaCache[videoId] = fetched
        fetched
    }

    suspend fun pairWithCode(code: String): YouTubePairingResult = withContext(Dispatchers.IO) {
        val digits = normalizeYouTubePairingCode(code)
        val body = FormBody.Builder().add("pairing_code", digits).build()
        val req = Request.Builder()
            .url("$LOUNGE_BASE/pairing/get_screen")
            .header("User-Agent", YT_UA)
            .post(body)
            .build()
        shortHttp.newCall(req).execute().use { res ->
            if (!res.isSuccessful) {
                error("YouTube pairing failed (HTTP ${res.code}) — double-check the 12-digit TV code")
            }
            val data = JSONObject(res.body?.string().orEmpty())
            val scr = data.optJSONObject("screen") ?: error("YouTube did not return screen details")
            val sId = scr.optString("screenId")
            val token = scr.optString("loungeToken")
            val name = scr.optString("name").ifBlank { "LG TV YouTube" }
            require(sId.isNotBlank() && token.isNotBlank()) { "Invalid YouTube screenId / loungeToken" }
            screenId = sId
            loungeToken = token
            screenName = name
            _snapshot.value = _snapshot.value.copy(linked = true, screenId = sId, screenName = name)
            YouTubePairingResult(sId, token, name)
        }
    }

    suspend fun refreshLoungeToken(): String = withContext(Dispatchers.IO) {
        require(screenId.isNotBlank()) { "No YouTube TV screenId saved" }
        val body = FormBody.Builder().add("screen_ids", screenId).build()
        val req = Request.Builder()
            .url("$LOUNGE_BASE/pairing/get_lounge_token_batch")
            .header("User-Agent", YT_UA)
            .post(body)
            .build()
        shortHttp.newCall(req).execute().use { res ->
            if (!res.isSuccessful) error("Failed to refresh Lounge token (HTTP ${res.code})")
            val data = JSONObject(res.body?.string().orEmpty())
            val token = data.optJSONArray("screens")?.optJSONObject(0)?.optString("loungeToken").orEmpty()
            require(token.isNotBlank()) { "No loungeToken returned for saved screenId" }
            loungeToken = token
            onTokenRefreshed?.invoke(token)
            token
        }
    }

    private fun buildBindUrl(extra: Map<String, String> = emptyMap()): String {
        val builder = "$LOUNGE_BASE/bc/bind".toHttpUrl().newBuilder()
            .addQueryParameter("device", "REMOTE_CONTROL")
            .addQueryParameter("id", "openlg-deck-android")
            .addQueryParameter("name", "OpenTV Deck")
            .addQueryParameter("mdx-version", "3")
            .addQueryParameter("loungeIdToken", loungeToken)
            .addQueryParameter("VER", "8")
            .addQueryParameter("v", "2")
            .addQueryParameter("CVER", "1")
            .addQueryParameter("RID", extra["RID"] ?: ridCounter.getAndIncrement().toString())
        for ((k, v) in extra) {
            if (k != "RID") builder.addQueryParameter(k, v)
        }
        return builder.build().toString()
    }

    /**
     * Performs a serialized BrowserChannel session bind (obtains fresh SID & gsessionid).
     * When [silent] is true, keeps `connected = true` during seamless background re-bind so
     * the UI never flashes back to the "Reconnect" screen on routine Google SID rotations!
     */
    private suspend fun bindSessionLocked(forceTokenRefresh: Boolean = false): Unit = withContext(Dispatchers.IO) {
        if ((forceTokenRefresh || loungeToken.isBlank()) && screenId.isNotBlank()) {
            refreshLoungeToken()
        }
        require(loungeToken.isNotBlank()) { "Not paired with YouTube TV yet" }

        sid = ""
        gsessionid = ""
        ridCounter.set(1)
        ofsCounter.set(0)
        aid = 0

        suspend fun doInitialBind(allowTokenRetry: Boolean): String {
            val bindUrl = buildBindUrl(mapOf("RID" to "0"))
            val req = Request.Builder()
                .url(bindUrl)
                .header("User-Agent", YT_UA)
                .post(FormBody.Builder().add("count", "0").build())
                .build()

            return shortHttp.newCall(req).execute().use { res ->
                if ((res.code == 401 || res.code == 403) && allowTokenRetry && screenId.isNotBlank()) {
                    refreshLoungeToken()
                    return doInitialBind(allowTokenRetry = false)
                }
                if (!res.isSuccessful) error("YouTube Lounge bind failed (HTTP ${res.code})")
                res.body?.string().orEmpty()
            }
        }

        val initialBody = doInitialBind(allowTokenRetry = !forceTokenRefresh)
        val parsed = parseLoungeChunks(initialBody)
        processEvents(parsed.events)

        if (sid.isBlank()) {
            error("YouTube Lounge did not return a session ID (is YouTube open on the TV?)")
        }
    }

    suspend fun connect(retriedAuth: Boolean = false): YouTubeLiveSnapshot = withContext(Dispatchers.IO) {
        bindMutex.withLock {
            pollJob?.cancel()
            pollJob = null
            activePollCall?.cancel()
            activePollCall = null

            bindSessionLocked(forceTokenRefresh = retriedAuth)
            isConnected = true
            emitState(_snapshot.value.copy(linked = true, connected = true, screenId = screenId, screenName = screenName))
            startLongPoll()
        }
        runCatching { sendCommand("getNowPlaying") }
        _snapshot.value
    }

    /**
     * Silently re-binds a fresh SID/gsessionid without unmounting the YouTube Live UI.
     */
    suspend fun ensureConnected(): Boolean = withContext(Dispatchers.IO) {
        if (screenId.isBlank()) return@withContext false
        if (isConnected && sid.isNotBlank() && pollJob?.isActive == true) {
            runCatching { sendCommand("getNowPlaying") }
            return@withContext true
        }
        runCatching {
            bindMutex.withLock {
                pollJob?.cancel()
                pollJob = null
                activePollCall?.cancel()
                activePollCall = null
                bindSessionLocked(forceTokenRefresh = false)
                isConnected = true
                emitState(_snapshot.value.copy(linked = true, connected = true, screenId = screenId, screenName = screenName))
                startLongPoll()
            }
            runCatching { sendCommand("getNowPlaying") }
            true
        }.getOrDefault(false)
    }

    private fun startLongPoll() {
        pollJob?.cancel()
        pollJob = scope.launch(Dispatchers.IO) {
            var consecutiveFailures = 0
            while (isActive && isConnected) {
                try {
                    val curSid = sid
                    val curGsession = gsessionid
                    if (curSid.isBlank()) {
                        bindMutex.withLock { bindSessionLocked(forceTokenRefresh = false) }
                        continue
                    }

                    val pollUrl = buildBindUrl(
                        mapOf(
                            "RID" to "rpc",
                            "SID" to curSid,
                            "gsessionid" to curGsession,
                            "CI" to "0",
                            "AID" to aid.toString(),
                            "TYPE" to "xmlhttp",
                            "t" to "1"
                        )
                    )
                    val req = Request.Builder().url(pollUrl).header("User-Agent", YT_UA).get().build()
                    val call = http.newCall(req)
                    activePollCall = call
                    call.execute().use { res ->
                        if (!res.isSuccessful) {
                            // Routine SID rotation (400/410) or expired loungeToken (401/403):
                            // silently refresh & rebind instead of dropping the user back to "Reconnect"!
                            if (res.code == 400 || res.code == 401 || res.code == 403 || res.code == 410) {
                                consecutiveFailures++
                                if (screenId.isNotBlank() && consecutiveFailures <= 4) {
                                    delay((1000L * consecutiveFailures).coerceAtMost(4000L))
                                    val rebound = runCatching {
                                        bindMutex.withLock {
                                            bindSessionLocked(forceTokenRefresh = res.code == 401 || res.code == 403)
                                        }
                                    }.isSuccess
                                    if (rebound) {
                                        consecutiveFailures = 0
                                        runCatching { sendCommand("getNowPlaying") }
                                    }
                                    return@use
                                }
                                isConnected = false
                                emitState(_snapshot.value.copy(connected = false))
                                return@launch
                            }
                            delay(1500)
                            return@use
                        }
                        consecutiveFailures = 0
                        val reader = res.body?.charStream() ?: return@use
                        val chunk = CharArray(2048)
                        val buf = StringBuilder()
                        while (isActive && isConnected) {
                            val n = reader.read(chunk)
                            if (n == -1) break
                            buf.append(chunk, 0, n)
                            val parsed = parseLoungeChunks(buf.toString())
                            buf.clear()
                            buf.append(parsed.rest)
                            if (parsed.events.isNotEmpty()) {
                                processEvents(parsed.events)
                            }
                        }
                    }
                } catch (_: Exception) {
                    if (!isActive || !isConnected) break
                    consecutiveFailures++
                    // After a socket timeout / Wi-Fi hiccup, silently verify & rebind if needed
                    if (consecutiveFailures >= 2 && screenId.isNotBlank()) {
                        val rebound = runCatching {
                            bindMutex.withLock { bindSessionLocked(forceTokenRefresh = false) }
                        }.isSuccess
                        if (rebound) {
                            consecutiveFailures = 0
                            runCatching { sendCommand("getNowPlaying") }
                            continue
                        }
                    }
                    delay((1500L * consecutiveFailures).coerceAtMost(5000L))
                }
            }
        }
    }

    private suspend fun processEvents(events: List<LoungeEvent>) {
        var cur = _snapshot.value
        var changed = false
        var queueDirty = false

        for (ev in events) {
            if (ev.seq > aid) aid = ev.seq
            when (ev.type) {
                "c" -> if (ev.data is String) sid = ev.data
                "S" -> if (ev.data is String) gsessionid = ev.data
                "loungeStatus" -> {
                    val d = ev.data as? JSONObject ?: continue
                    val devStr = d.optString("devices")
                    if (devStr.isNotBlank()) {
                        runCatching {
                            val arr = JSONArray(devStr)
                            val devices = List(arr.length()) { i ->
                                val o = arr.getJSONObject(i)
                                YouTubeLinkedDevice(
                                    name = o.optString("name").ifBlank { o.optString("id", "Device") },
                                    type = o.optString("type")
                                )
                            }
                            cur = cur.copy(connectedDevices = devices)
                            changed = true
                        }
                    }
                }
                "nowPlaying", "onStateChange" -> {
                    val d = ev.data as? JSONObject ?: continue
                    val expanded = d.optString("mdxExpandedReceiverVideoIdList")
                    if (expanded.isNotBlank()) {
                        val ids = expanded.split(',').map { it.trim() }.filter { it.isNotBlank() }
                        if (ids != queueVideoIds) {
                            queueVideoIds = ids
                            queueDirty = true
                        }
                    }
                    val vid = d.optString("videoId")
                    if (vid.isNotBlank()) {
                        val needsMeta = vid != cur.videoId || cur.title.isBlank()
                        cur = cur.copy(videoId = vid)
                        if (needsMeta) {
                            queueDirty = true
                            val meta = getVideoMeta(vid)
                            cur = cur.copy(title = meta.title, author = meta.author, thumbnail = meta.thumbnail)
                        }
                        if (queueVideoIds.isEmpty()) {
                            queueVideoIds = listOf(vid)
                            queueDirty = true
                        }
                    }
                    val time = if (d.has("currentTime")) d.optString("currentTime").toDoubleOrNull() ?: cur.currentTime else cur.currentTime
                    val dur = if (d.has("duration")) d.optString("duration").toDoubleOrNull() ?: cur.duration else cur.duration
                    val pState = if (d.has("state")) d.optString("state").toIntOrNull() ?: cur.playerState else cur.playerState
                    cur = cur.copy(
                        currentTime = time,
                        duration = dur,
                        playerState = pState,
                        adPlaying = pState == 1081,
                        updatedAtMs = System.currentTimeMillis()
                    )
                    changed = true
                }
                "playlistModified" -> {
                    val d = ev.data as? JSONObject ?: continue
                    val vIdsRaw = d.opt("videoIds")
                    when (vIdsRaw) {
                        is String -> if (vIdsRaw.isNotBlank()) {
                            queueVideoIds = vIdsRaw.split(',').map { it.trim() }.filter { it.isNotBlank() }
                            queueDirty = true
                        }
                        is JSONArray -> {
                            queueVideoIds = List(vIdsRaw.length()) { vIdsRaw.optString(it).trim() }.filter { it.isNotBlank() }
                            queueDirty = true
                        }
                        else -> {
                            val single = d.optString("videoId")
                            if (single.isNotBlank() && single !in queueVideoIds) {
                                queueVideoIds = queueVideoIds + single
                                queueDirty = true
                            }
                        }
                    }
                    val singleVid = d.optString("videoId")
                    if (singleVid.isNotBlank() && cur.videoId.isBlank()) {
                        cur = cur.copy(videoId = singleVid)
                        queueDirty = true
                    }
                    changed = true
                }
                "autoplayUpNext" -> {
                    val d = ev.data as? JSONObject ?: continue
                    autoplayUpNextVideoId = d.optString("videoId").ifBlank { null }
                    queueDirty = true
                    changed = true
                }
                "onHasPreviousNextChanged" -> {
                    val d = ev.data as? JSONObject ?: continue
                    cur = cur.copy(
                        hasNext = d.optString("hasNext") == "true" || d.optBoolean("hasNext", false),
                        hasPrevious = d.optString("hasPrevious") == "true" || d.optBoolean("hasPrevious", false)
                    )
                    changed = true
                }
                "onAutoplayModeChanged" -> {
                    val d = ev.data as? JSONObject ?: continue
                    cur = cur.copy(autoplayMode = d.optString("autoplayMode"))
                    changed = true
                }
                "onPlaybackSpeedChanged" -> {
                    val d = ev.data as? JSONObject ?: continue
                    val spd = d.optString("playbackSpeed").toDoubleOrNull() ?: 1.0
                    cur = cur.copy(playbackSpeed = spd)
                    changed = true
                }
                "onAdStateChange" -> {
                    val d = ev.data as? JSONObject ?: continue
                    val time = if (d.has("currentTime")) d.optString("currentTime").toDoubleOrNull() ?: cur.currentTime else cur.currentTime
                    val dur = if (d.has("duration")) d.optString("duration").toDoubleOrNull() ?: cur.duration else cur.duration
                    cur = cur.copy(
                        adPlaying = true,
                        currentTime = time,
                        duration = dur,
                        updatedAtMs = System.currentTimeMillis()
                    )
                    changed = true
                }
                "loungeScreenDisconnected" -> {
                    cur = cur.copy(playerState = -1)
                    changed = true
                }
            }
        }

        if (queueDirty) {
            cur = syncQueueMetadata(cur)
            changed = true
        }
        if (changed) emitState(cur)
    }

    private suspend fun syncQueueMetadata(state: YouTubeLiveSnapshot): YouTubeLiveSnapshot {
        val ids = queueVideoIds.take(20)
        val currentId = state.videoId
        val currentIdx = if (currentId.isNotBlank()) ids.indexOf(currentId) else -1
        val resolved = ids.mapIndexed { idx, id ->
            val meta = getVideoMeta(id)
            meta.copy(
                isCurrent = if (currentId.isNotBlank()) id == currentId else idx == 0,
                isNext = currentIdx >= 0 && idx == currentIdx + 1,
                source = "queue"
            )
        }
        var updated = state.copy(queue = resolved)
        // Keep top-level title/author/thumbnail synced even if playlistModified arrived before nowPlaying
        val currentItem = resolved.firstOrNull { it.isCurrent }
        if (currentItem != null && (updated.title.isBlank() || updated.videoId == currentItem.videoId)) {
            updated = updated.copy(
                title = currentItem.title,
                author = currentItem.author,
                thumbnail = currentItem.thumbnail
            )
        }
        val nextFromQueue = if (currentIdx >= 0 && currentIdx + 1 < resolved.size) {
            resolved[currentIdx + 1].copy(source = "queue")
        } else null
        val nextItem = nextFromQueue ?: autoplayUpNextVideoId
            ?.takeIf { it != currentId }
            ?.let { getVideoMeta(it).copy(source = "autoplay") }

        return updated.copy(nextVideo = nextItem)
    }

    private fun emitState(snap: YouTubeLiveSnapshot) {
        _snapshot.value = snap
        onStateChanged?.invoke(snap)
    }

    suspend fun sendCommand(
        cmd: String,
        params: Map<String, String> = emptyMap(),
        retrying: Boolean = false
    ): Unit = withContext(Dispatchers.IO) {
        if ((sid.isBlank() || gsessionid.isBlank() || !isConnected) && screenId.isNotBlank() && !retrying) {
            ensureConnected()
        }
        val curSid = sid
        val curGsession = gsessionid
        require(curSid.isNotBlank() && curGsession.isNotBlank()) { "YouTube Lounge not connected — link your TV code first" }

        val url = buildBindUrl(mapOf("SID" to curSid, "gsessionid" to curGsession, "t" to "1"))
        val form = FormBody.Builder()
            .add("count", "1")
            .add("ofs", ofsCounter.getAndIncrement().toString())
            .add("req0__sc", cmd)
        for ((k, v) in params) {
            form.add("req0_$k", v)
        }
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", YT_UA)
            .post(form.build())
            .build()

        shortHttp.newCall(req).execute().use { res ->
            if ((res.code == 400 || res.code == 401 || res.code == 403 || res.code == 410) && !retrying && screenId.isNotBlank()) {
                // Silently rebind a fresh SID/loungeToken without flashing "Disconnected" in the UI!
                bindMutex.withLock {
                    bindSessionLocked(forceTokenRefresh = res.code == 401 || res.code == 403)
                    isConnected = true
                    emitState(_snapshot.value.copy(linked = true, connected = true, screenId = screenId, screenName = screenName))
                    if (pollJob?.isActive != true) startLongPoll()
                }
                sendCommand(cmd, params, retrying = true)
                return@withContext
            }
            if (!res.isSuccessful) error("YouTube Lounge command '$cmd' failed (HTTP ${res.code})")
        }
    }

    suspend fun play() {
        sendCommand("play")
        emitState(_snapshot.value.copy(playerState = 1, updatedAtMs = System.currentTimeMillis()))
    }

    suspend fun pause() {
        sendCommand("pause")
        emitState(_snapshot.value.copy(playerState = 2, updatedAtMs = System.currentTimeMillis()))
    }

    suspend fun next() = sendCommand("next")
    suspend fun previous() = sendCommand("previous")
    suspend fun skipAd() = sendCommand("skipAd")

    suspend fun seekTo(seconds: Double) {
        val s = seconds.coerceAtLeast(0.0).toInt()
        emitState(_snapshot.value.copy(currentTime = s.toDouble(), updatedAtMs = System.currentTimeMillis()))
        sendCommand("seekTo", mapOf("newTime" to s.toString()))
    }

    suspend fun playVideo(urlOrId: String) {
        val vid = extractYoutubeId(urlOrId) ?: error("Provide a valid YouTube URL or 11-character video ID")
        sendCommand("setPlaylist", mapOf("videoId" to vid, "currentTime" to "0", "currentIndex" to "0"))
    }

    suspend fun queueVideo(urlOrId: String) {
        val vid = extractYoutubeId(urlOrId) ?: error("Provide a valid YouTube URL or 11-character video ID")
        sendCommand("addVideo", mapOf("videoId" to vid))
        if (vid !in queueVideoIds) {
            queueVideoIds = queueVideoIds + vid
            emitState(syncQueueMetadata(_snapshot.value))
        }
    }

    suspend fun removeVideo(urlOrId: String) {
        val vid = extractYoutubeId(urlOrId) ?: urlOrId.trim()
        require(vid.isNotBlank()) { "Provide a valid YouTube video ID to remove" }
        sendCommand("removeVideo", mapOf("videoId" to vid))
        queueVideoIds = queueVideoIds.filterNot { it == vid }
        emitState(syncQueueMetadata(_snapshot.value))
    }

    fun disconnect() {
        isConnected = false
        pollJob?.cancel()
        pollJob = null
        activePollCall?.cancel()
        activePollCall = null
        _snapshot.value = _snapshot.value.copy(connected = false)
    }

    fun unlink() {
        disconnect()
        screenId = ""
        loungeToken = ""
        screenName = ""
        queueVideoIds = emptyList()
        autoplayUpNextVideoId = null
        _snapshot.value = YouTubeLiveSnapshot()
    }
}

/**
 * 🔇⚡ YouTube Ad Guard (100% legit standard LG Mute + standard YouTube `skipAd`).
 * Automatically mutes TV during YouTube ad breaks, unmutes when video returns (respecting manual mute),
 * and triggers YouTube's standard `skipAd` button once skippable!
 */
class YouTubeAdGuard(private val scope: CoroutineScope) {
    @Volatile var autoMute: Boolean = true
    @Volatile var autoSkip: Boolean = true
    @Volatile var inAd: Boolean = false
        private set
    @Volatile var mutedByGuard: Boolean = false
        private set

    private var lastSkipAtMs: Long = 0L
    private var skipJob: Job? = null

    fun clearTimer() {
        skipJob?.cancel()
        skipJob = null
    }

    suspend fun handleSnapshot(
        snap: YouTubeLiveSnapshot,
        getTvMuted: suspend () -> Boolean,
        setTvMute: suspend (Boolean) -> Unit,
        skipAd: suspend () -> Unit,
        onEvent: (String) -> Unit
    ) {
        val adNow = snap.adPlaying || snap.playerState == 1081

        if (adNow && !inAd) {
            inAd = true
            if (autoMute) {
                val alreadyMuted = runCatching { getTvMuted() }.getOrDefault(false)
                if (!alreadyMuted) {
                    mutedByGuard = true
                    runCatching { setTvMute(true) }
                    onEvent("Muted TV during YouTube ad")
                }
            }
            if (autoSkip) {
                clearTimer()
                skipJob = scope.launch {
                    delay(5500)
                    if (!inAd || !autoSkip) return@launch
                    lastSkipAtMs = System.currentTimeMillis()
                    runCatching { skipAd() }
                    onEvent("Sent Skip Ad")
                }
            }
            return
        }

        if (adNow && inAd && autoSkip) {
            val now = System.currentTimeMillis()
            if (snap.currentTime >= 5.0 && now - lastSkipAtMs > 3500L) {
                lastSkipAtMs = now
                runCatching { skipAd() }
                onEvent("Sent Skip Ad")
            }
            return
        }

        if (!adNow && inAd) {
            inAd = false
            clearTimer()
            if (mutedByGuard) {
                mutedByGuard = false
                runCatching { setTvMute(false) }
                onEvent("Unmuted TV — video resumed")
            }
        }
    }
}
