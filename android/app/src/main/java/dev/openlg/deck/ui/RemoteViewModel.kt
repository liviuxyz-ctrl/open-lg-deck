package dev.openlg.deck.ui

import android.app.Application
import android.bluetooth.BluetoothDevice
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import dev.openlg.deck.data.SavedTvProfile
import dev.openlg.deck.data.TvProfileCodec
import dev.openlg.deck.data.TvStore
import dev.openlg.deck.data.isDifferentHardwareMac
import dev.openlg.deck.data.normalizeMac
import dev.openlg.deck.protocol.BluetoothHidRemote
import dev.openlg.deck.protocol.ChannelEpgHelper
import dev.openlg.deck.protocol.DiscoveredTv
import dev.openlg.deck.protocol.EpgMovieInfo
import dev.openlg.deck.protocol.HidConnectionState
import dev.openlg.deck.protocol.MacroEngine
import dev.openlg.deck.protocol.SAMSUNG_POPULAR_APPS
import dev.openlg.deck.protocol.SamsungTvClient
import dev.openlg.deck.protocol.SsdpDiscovery
import dev.openlg.deck.protocol.TvApp
import dev.openlg.deck.protocol.TvChannel
import dev.openlg.deck.protocol.TvConnectionInfo
import dev.openlg.deck.protocol.TvCurrentChannel
import dev.openlg.deck.protocol.TvEpgPayload
import dev.openlg.deck.protocol.TvInput
import dev.openlg.deck.protocol.TvMacro
import dev.openlg.deck.protocol.TvServiceInfo
import dev.openlg.deck.protocol.TvSettingsSnapshot
import dev.openlg.deck.protocol.TvSystemApp
import dev.openlg.deck.protocol.TvSystemInfo
import dev.openlg.deck.protocol.WakeOnLan
import dev.openlg.deck.protocol.WebOsClient
import dev.openlg.deck.protocol.YouTubeAdGuard
import dev.openlg.deck.protocol.YouTubeLiveSnapshot
import dev.openlg.deck.protocol.YouTubeLoungeClient
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class SoundOutputOption(
    val id: String,
    val label: String,
    val emoji: String
)

val LG_SOUND_OUTPUTS = listOf(
    SoundOutputOption("tv_speaker", "TV Speaker", ""),
    SoundOutputOption("external_arc", "HDMI ARC", ""),
    SoundOutputOption("external_optical", "Optical", ""),
    SoundOutputOption("bt_soundbar", "Bluetooth", "")
)

data class LiveEventEntry(
    val time: String,
    val kind: String,
    val text: String
)

data class RemoteUiState(
    val tvIp: String = "",
    val tvMac: String = "",
    val tvBrand: String = "lg", // "lg" or "samsung"
    val samsungLegacyMode: Boolean = false,
    val samsungTransportLabel: String = "",
    val tvNickname: String = "",
    val activeProfileId: String = "",
    val savedProfiles: List<SavedTvProfile> = emptyList(),
    val useTls: Boolean = true,
    val usePinPairing: Boolean = false,
    val awaitingPin: Boolean = false,
    val connected: Boolean = false,
    val connectingIp: String = "",
    val pairingHint: String = "",
    val connectError: String = "",
    val showConnectionPanel: Boolean = false,
    val scanning: Boolean = false,
    val discovered: List<DiscoveredTv> = emptyList(),
    val volume: Int = 20,
    val muted: Boolean = false,
    val screenOn: Boolean = true,
    val soundOutput: String = "",
    val powerState: String = "",
    val tvModelLabel: String = "",
    val foregroundAppId: String = "",
    val volumeRockerHijack: Boolean = true,
    val pointerSensitivity: Float = 1.8f,
    val apps: List<TvApp> = emptyList(),
    val systemApps: List<TvSystemApp> = emptyList(),
    val inputs: List<TvInput> = emptyList(),
    val bondedBtHosts: List<BluetoothDevice> = emptyList(),
    // 📡 Expert Telemetry, Channels & EPG
    val loadingExpert: Boolean = false,
    val systemInfo: TvSystemInfo = TvSystemInfo(),
    val connectionInfo: TvConnectionInfo = TvConnectionInfo(),
    val services: List<TvServiceInfo> = emptyList(),
    val channels: List<TvChannel> = emptyList(),
    val currentChannel: TvCurrentChannel = TvCurrentChannel(),
    val epg: TvEpgPayload = TvEpgPayload(),
    val epgLookupLoading: Boolean = false,
    val epgMovieInfo: EpgMovieInfo? = null,
    val settings: TvSettingsSnapshot = TvSettingsSnapshot(),
    val eventFeed: List<LiveEventEntry> = emptyList(),
    // ▶️ YouTube Live + Ad Guard
    val adGuardAutoMute: Boolean = true,
    val adGuardAutoSkip: Boolean = true,
    val ytBusy: Boolean = false,
    // ⏱️ Sleep Timer
    val sleepEndsAtMs: Long? = null,
    val sleepMode: String = "screen_off",
    val status: String = "Tap Scan LAN or enter your LG TV IP"
) {
    val foregroundAppLabel: String
        get() {
            if (foregroundAppId.isBlank()) return "—"
            val match = apps.firstOrNull { it.id == foregroundAppId }?.title
            if (!match.isNullOrBlank()) return match
            return foregroundAppId.removePrefix("com.webos.app.").uppercase()
        }
}

class RemoteViewModel(application: Application) : AndroidViewModel(application) {
    private val store = TvStore(application)
    private val client = WebOsClient()
    private val samsungClient = SamsungTvClient()
    private val btHid = BluetoothHidRemote(application)
    private val ytClient = YouTubeLoungeClient(viewModelScope)
    private val adGuard = YouTubeAdGuard(viewModelScope)
    private val timeFmt = SimpleDateFormat("HH:mm:ss", Locale.US)

    private val _ui = MutableStateFlow(RemoteUiState())
    val ui: StateFlow<RemoteUiState> = _ui.asStateFlow()
    val btHidState: StateFlow<HidConnectionState> = btHid.state
    val ytState: StateFlow<YouTubeLiveSnapshot> = ytClient.snapshot

    private var sleepTimerJob: Job? = null

    init {
        client.onPairingPrompt = { mode ->
            val isPin = mode.equals("PIN", ignoreCase = true) || _ui.value.usePinPairing
            val hint = if (isPin) {
                "Enter the 8-digit PIN shown on your LG TV screen."
            } else {
                "Check your LG TV screen and select Accept."
            }
            _ui.update { s ->
                s.copy(
                    awaitingPin = isPin,
                    pairingHint = hint,
                    status = hint
                )
            }
        }
        client.onDisconnected = {
            _ui.update { s ->
                s.copy(
                    connected = false,
                    awaitingPin = false,
                    status = "Disconnected from TV"
                )
            }
            pushEvent("TV", "Disconnected")
        }

        samsungClient.onDisconnected = {
            if (_ui.value.tvBrand.equals("samsung", ignoreCase = true)) {
                _ui.update { s ->
                    s.copy(
                        connected = false,
                        awaitingPin = false,
                        status = "Disconnected from Samsung TV"
                    )
                }
                pushEvent("TV", "Samsung disconnected")
            }
        }

        ytClient.onTokenRefreshed = { freshToken ->
            viewModelScope.launch {
                val st = _ui.value
                if (ytClient.screenId.isNotBlank() && (st.activeProfileId.isNotBlank() || st.tvIp.isNotBlank())) {
                    runCatching {
                        val (profs, _) = store.upsertProfile(
                            explicitId = st.activeProfileId,
                            ip = st.tvIp,
                            mac = st.tvMac,
                            brand = st.tvBrand,
                            ytScreenId = ytClient.screenId,
                            ytLoungeToken = freshToken,
                            ytScreenName = ytClient.screenName
                        )
                        _ui.update { it.copy(savedProfiles = profs) }
                    }
                }
            }
        }

        ytClient.onStateChanged = { snap ->
            viewModelScope.launch {
                adGuard.handleSnapshot(
                    snap = snap,
                    getTvMuted = {
                        if (client.isConnected) runCatching { client.getVolume().second }.getOrDefault(_ui.value.muted)
                        else _ui.value.muted
                    },
                    setTvMute = { mute ->
                        if (client.isConnected) {
                            client.setMute(mute)
                            _ui.update { it.copy(muted = mute) }
                        } else if (samsungClient.isConnected && _ui.value.muted != mute) {
                            samsungClient.toggleMute()
                            _ui.update { it.copy(muted = mute) }
                        }
                    },
                    skipAd = { ytClient.skipAd() },
                    onEvent = { msg ->
                        _ui.update { it.copy(status = msg) }
                        pushEvent("AD", msg)
                    }
                )
            }
        }

        viewModelScope.launch {
            val saved = store.config.first()
            adGuard.autoMute = saved.adGuardAutoMute
            adGuard.autoSkip = saved.adGuardAutoSkip
            val latest = saved.activeOrLatest
            _ui.update {
                it.copy(
                    savedProfiles = saved.profiles,
                    tvIp = latest?.ip.orEmpty(),
                    tvMac = latest?.mac.orEmpty(),
                    tvBrand = latest?.brand?.ifBlank { "lg" } ?: "lg",
                    tvNickname = latest?.nickname.orEmpty(),
                    useTls = latest?.useTls ?: true,
                    volumeRockerHijack = saved.volumeRockerHijack,
                    adGuardAutoMute = saved.adGuardAutoMute,
                    adGuardAutoSkip = saved.adGuardAutoSkip
                )
            }

            // Multi-Home Startup Auto-Reconnect (SSDP-first + MAC anti-collision + strictly per-TV YouTube!)
            if (saved.autoReconnect && saved.profiles.isNotEmpty()) {
                launch { autoReconnectHomeTv(saved.profiles) }
            }
        }
    }

    /**
     * Multi-home safe startup reconnect:
     * 1. Quick SSDP scan to discover LG TVs actually awake on *this* Wi-Fi network.
     * 2. Try saved profiles whose IP appeared on SSDP first, then remaining saved profiles with clientKey.
     * 3. Verify the connected TV's real hardware MAC matches the profile's saved MAC (abort if another home's TV owns that IP!).
     * 4. ONLY connect the YouTube Lounge `ytScreenId` bound to the exact LG TV that connected on this Wi-Fi!
     */
    private suspend fun autoReconnectHomeTv(profiles: List<SavedTvProfile>) {
        val pairable = profiles.filter { it.ip.isNotBlank() && it.clientKey.isNotBlank() }
        if (pairable.isEmpty()) return

        _ui.update { it.copy(status = "Scanning Wi-Fi for saved LG TVs…") }
        val discovered = runCatching { SsdpDiscovery.discover(getApplication(), timeoutMs = 1500) }
            .getOrDefault(emptyList())
        if (discovered.isNotEmpty()) {
            _ui.update { it.copy(discovered = discovered) }
        }
        val lanIps = discovered.map { it.ip }.toSet()

        val ordered = buildList {
            // Profiles whose IP was spotted on this LAN first
            addAll(pairable.filter { it.ip in lanIps })
            // Fallback: try remaining saved profiles with clientKeys (in case SSDP multicast is filtered)
            addAll(pairable.filter { it.ip !in lanIps })
            // Bonus: if a saved TV moved IPs via DHCP, try discovered LAN IPs against saved clientKeys?
            // Safer: only auto-try saved profile IPs so we never pop a pairing prompt on an unpaired TV!
        }

        for (prof in ordered) {
            _ui.update { it.copy(status = "Checking ${prof.displayLabel} (${prof.ip})...") }
            val ok = connectInternal(
                ip = prof.ip,
                brand = prof.brand,
                useTls = prof.useTls,
                savedKey = prof.clientKey,
                pairingType = "PROMPT",
                forceFresh = false,
                expectedMac = prof.mac,
                profileHint = prof,
                silentFail = true
            )
            if (ok) return
        }

        val first = pairable.first()
        _ui.update {
            it.copy(
                status = if (discovered.isNotEmpty()) {
                    "Found ${discovered.size} Smart TV(s) on this Wi-Fi — tap to Pair"
                } else {
                    "Saved TV ${first.displayLabel} ready — tap Pair or Wake"
                }
            )
        }
    }

    private fun pushEvent(kind: String, text: String) {
        val entry = LiveEventEntry(timeFmt.format(Date()), kind, text)
        _ui.update { s ->
            s.copy(eventFeed = (listOf(entry) + s.eventFeed).take(40))
        }
    }

    private fun attachLiveSubscriptions() {
        client.subscribe("ssap://audio/getVolume") { payload ->
            val vs = payload.optJSONObject("volumeStatus")
            val vol = when {
                payload.has("volume") -> payload.optInt("volume", _ui.value.volume)
                vs != null && vs.has("volume") -> vs.optInt("volume", _ui.value.volume)
                else -> _ui.value.volume
            }
            val muted = payload.optBoolean(
                "muted",
                payload.optBoolean("mute", vs?.optBoolean("muteStatus", _ui.value.muted) ?: _ui.value.muted)
            )
            val soundOut = vs?.optString("soundOutput").orEmpty().ifBlank { _ui.value.soundOutput }
            _ui.update { it.copy(volume = vol, muted = muted, soundOutput = soundOut) }
            pushEvent("VOL", "$vol%${if (muted)" (muted)"else""}")
        }
        client.subscribe("ssap://com.webos.applicationManager/getForegroundAppInfo") { payload ->
            val appId = payload.optString("appId")
            if (appId.isNotBlank()) {
                _ui.update { it.copy(foregroundAppId = appId) }
                pushEvent("APP", appId.removePrefix("com.webos.app."))
            }
        }
        client.subscribe("ssap://tv/getCurrentChannel") { payload ->
            val num = payload.optString("channelNumber")
            val name = payload.optString("channelName")
            if (num.isNotBlank() || name.isNotBlank()) {
                _ui.update { s ->
                    s.copy(
                        currentChannel = s.currentChannel.copy(
                            id = payload.optString("channelId").ifBlank { s.currentChannel.id },
                            number = num,
                            name = name
                        )
                    )
                }
                pushEvent("CH", "#$num $name".trim())
            }
        }
        client.subscribe("ssap://com.webos.service.tvpower/power/getPowerState") { payload ->
            val st = payload.optString("state")
            if (st.isNotBlank()) {
                _ui.update { it.copy(powerState = st) }
                pushEvent("PWR", st)
            }
        }
    }

    fun shouldHijackVolumeRocker(): Boolean = _ui.value.connected && _ui.value.volumeRockerHijack

    fun updateIp(ip: String) = _ui.update { it.copy(tvIp = ip) }
    fun updateMac(mac: String) = _ui.update { it.copy(tvMac = mac) }
    fun updateBrand(brand: String) = _ui.update {
        val norm = if (brand.equals("samsung", ignoreCase = true)) "samsung" else "lg"
        it.copy(
            tvBrand = norm,
            usePinPairing = if (norm == "samsung") false else it.usePinPairing,
            useTls = if (norm == "samsung") true else it.useTls
        )
    }
    fun updateNickname(name: String) = _ui.update { it.copy(tvNickname = name) }
    fun toggleTls(useTls: Boolean) = _ui.update { it.copy(useTls = useTls) }
    fun togglePinPairing(usePin: Boolean) = _ui.update { it.copy(usePinPairing = usePin) }
    fun toggleConnectionPanel() = _ui.update { it.copy(showConnectionPanel = !it.showConnectionPanel) }
    fun updatePointerSensitivity(value: Float) = _ui.update { it.copy(pointerSensitivity = value.coerceIn(0.6f, 4.0f)) }

    fun toggleVolumeRockerHijack(enabled: Boolean) {
        _ui.update {
            it.copy(
                volumeRockerHijack = enabled,
                status = if (enabled) "Phone volume keys now steer your LG TV!" else "Phone volume keys restored to system audio"
            )
        }
        viewModelScope.launch { store.saveVolumeRockerHijack(enabled) }
    }

    fun submitPin(pin: String) = viewModelScope.launch {
        if (pin.isBlank()) return@launch
        _ui.update { it.copy(status = "Verifying TV PIN…") }
        runCatching { client.submitPin(pin) }
            .onFailure { err -> _ui.update { it.copy(status = "PIN error: ${err.message}") } }
    }

    fun scanLan() = viewModelScope.launch {
        if (_ui.value.scanning) return@launch
        _ui.update { it.copy(scanning = true, connectError = "", status = "Scanning Wi-Fi for LG & Samsung TVs...") }
        runCatching { SsdpDiscovery.discover(getApplication()) }
            .onSuccess { list ->
                _ui.update {
                    it.copy(
                        scanning = false,
                        discovered = list,
                        status = if (list.isEmpty()) "No TVs found on this Wi-Fi" else "Found ${list.size} TV(s) on Wi-Fi"
                    )
                }
            }
            .onFailure { err ->
                _ui.update { it.copy(scanning = false, status = "Scan error: ${err.message}") }
            }
    }

    fun clearConnectError() {
        _ui.update { it.copy(connectError = "") }
    }

    fun cancelConnect() {
        client.disconnect()
        samsungClient.disconnect()
        _ui.update {
            it.copy(
                connectingIp = "",
                pairingHint = "",
                awaitingPin = false,
                status = "Connection cancelled"
            )
        }
    }

    fun wakeProfile(profile: SavedTvProfile) = runSafe("Wake signal sent to ${profile.displayLabel}") {
        if (profile.mac.isBlank()) error("No MAC address saved for ${profile.displayLabel}")
        WakeOnLan.wake(profile.mac)
    }

    fun renameProfile(profile: SavedTvProfile, newName: String) = viewModelScope.launch {
        val cleaned = newName.trim()
        runCatching {
            val (profs, updated) = store.upsertProfile(
                explicitId = profile.id,
                ip = profile.ip,
                mac = profile.mac,
                brand = profile.brand,
                nickname = cleaned,
                model = profile.model,
                clientKey = profile.clientKey,
                useTls = profile.useTls
            )
            _ui.update { s ->
                val isActive = s.activeProfileId == updated.id
                s.copy(
                    savedProfiles = profs,
                    tvNickname = if (isActive) cleaned else s.tvNickname,
                    tvModelLabel = if (isActive) {
                        buildString {
                            if (cleaned.isNotBlank()) append("$cleaned · ")
                            append(updated.model.ifBlank { updated.ip })
                        }
                    } else s.tvModelLabel,
                    status = if (cleaned.isNotBlank()) "Renamed TV to $cleaned" else "Cleared TV nickname"
                )
            }
        }
    }

    /** 1-tap connect to a newly discovered TV — never leaks the previous TV's MAC or Room Name! */
    fun connectDiscovered(tv: DiscoveredTv) = viewModelScope.launch {
        val profiles = store.config.first().profiles
        val matched = when {
            tv.mac.isNotBlank() -> TvProfileCodec.findProfile(profiles, mac = tv.mac)
            else -> profiles.firstOrNull { it.ip == tv.ip && it.brand.equals(tv.brand, ignoreCase = true) }
        }

        val targetUseTls = matched?.useTls ?: tv.suggestedTls
        val targetMac = tv.mac.ifBlank { matched?.mac.orEmpty() }
        val targetNickname = matched?.nickname.orEmpty()
        val isSamsung = tv.brand.equals("samsung", ignoreCase = true)
        val hint = when {
            isSamsung && matched?.clientKey.isNullOrBlank() ->
                "Connecting to ${tv.name}. Grab your Samsung remote and select Allow on the TV."
            isSamsung ->
                "Reconnecting to ${tv.name}..."
            !isSamsung && _ui.value.usePinPairing ->
                "Connecting to ${tv.name}. Wait for the 8-digit PIN on your LG TV."
            else ->
                "Connecting to ${tv.name}. Select Accept on your TV if prompted."
        }

        _ui.update {
            it.copy(
                tvIp = tv.ip,
                tvMac = targetMac,
                tvBrand = tv.brand,
                tvNickname = targetNickname,
                activeProfileId = matched?.id.orEmpty(),
                useTls = targetUseTls,
                usePinPairing = if (isSamsung) false else it.usePinPairing,
                connectingIp = tv.ip,
                pairingHint = hint,
                connectError = "",
                status = "Connecting to ${tv.name}..."
            )
        }
        connectInternal(
            ip = tv.ip,
            brand = tv.brand,
            useTls = targetUseTls,
            savedKey = matched?.clientKey.orEmpty(),
            pairingType = if (!isSamsung && _ui.value.usePinPairing) "PIN" else "PROMPT",
            forceFresh = false,
            expectedMac = matched?.mac.orEmpty(),
            profileHint = matched,
            silentFail = false
        )
    }

    /** 1-tap connect to a specific saved TV profile (preserves its brand, MAC, clientKey & per-TV YouTube link). */
    fun connectSavedProfile(profile: SavedTvProfile) = viewModelScope.launch {
        val hint = if (profile.isSamsung) {
            "Connecting to ${profile.displayLabel}. Select Allow on your TV if prompted."
        } else {
            "Connecting to ${profile.displayLabel}..."
        }
        _ui.update {
            it.copy(
                tvIp = profile.ip,
                tvMac = profile.mac,
                tvBrand = profile.brand,
                tvNickname = profile.nickname,
                useTls = profile.useTls,
                usePinPairing = if (profile.isSamsung) false else it.usePinPairing,
                connectingIp = profile.ip,
                pairingHint = hint,
                connectError = "",
                status = "Connecting to ${profile.displayLabel}..."
            )
        }
        connectInternal(
            ip = profile.ip,
            brand = profile.brand,
            useTls = profile.useTls,
            savedKey = profile.clientKey,
            pairingType = if (!profile.isSamsung && _ui.value.usePinPairing) "PIN" else "PROMPT",
            forceFresh = false,
            expectedMac = profile.mac,
            profileHint = profile,
            silentFail = false
        )
    }

    fun connect(ipOverride: String? = null, forceFresh: Boolean = false) = viewModelScope.launch {
        val state = _ui.value
        val ip = (ipOverride ?: state.tvIp).trim()
        if (ip.isBlank()) {
            _ui.update { it.copy(connectError = "Enter your TV's IP address first.", status = "Enter your TV's IP address first") }
            return@launch
        }
        val brand = state.tvBrand.ifBlank { "lg" }
        val hint = when {
            forceFresh -> "Re-pairing with expanded permissions. Select Accept on your TV."
            brand == "samsung" -> "Connecting to Samsung TV ($ip). Select Allow on your TV."
            state.usePinPairing -> "Connecting to LG TV ($ip). Wait for the 8-digit PIN on screen."
            else -> "Connecting to LG TV ($ip). Select Accept on your TV if prompted."
        }
        _ui.update {
            it.copy(
                tvIp = ip,
                connectingIp = ip,
                pairingHint = hint,
                connectError = "",
                status = hint
            )
        }
        val profiles = store.config.first().profiles
        val matched = TvProfileCodec.findProfile(
            profiles = profiles,
            profileId = if (ipOverride == null) state.activeProfileId else "",
            mac = if (ipOverride == null) state.tvMac else "",
            ip = ip
        )?.takeIf { it.brand.equals(brand, ignoreCase = true) }

        connectInternal(
            ip = ip,
            brand = brand,
            useTls = state.useTls,
            savedKey = if (!forceFresh) matched?.clientKey.orEmpty() else "",
            pairingType = if (brand == "lg" && state.usePinPairing) "PIN" else "PROMPT",
            forceFresh = forceFresh,
            expectedMac = "",
            profileHint = matched,
            silentFail = false
        )
    }

    private suspend fun connectInternal(
        ip: String,
        brand: String,
        useTls: Boolean,
        savedKey: String,
        pairingType: String,
        forceFresh: Boolean,
        expectedMac: String,
        profileHint: SavedTvProfile?,
        silentFail: Boolean
    ): Boolean {
        val isSamsung = brand.equals("samsung", ignoreCase = true)
        val keepExistingYt = profileHint != null &&
            profileHint.ytScreenId.isNotBlank() &&
            profileHint.ytScreenId == ytClient.screenId &&
            ytClient.isConnected
        if (!keepExistingYt) {
            ytClient.unlink()
        }

        return runCatching {
            if (isSamsung) {
                client.disconnect()
                val restInfoDef = viewModelScope.async(kotlinx.coroutines.Dispatchers.IO) {
                    SsdpDiscovery.fetchSamsungRestInfo(ip)
                }
                val token = samsungClient.connect(
                    host = ip,
                    useTls = useTls,
                    savedToken = savedKey
                )
                val restInfo = restInfoDef.await()
                val detectedMac = normalizeMac(restInfo?.wifiMac)

                if (expectedMac.isNotBlank() && isDifferentHardwareMac(expectedMac, detectedMac)) {
                    samsungClient.disconnect()
                    error("Different Samsung TV detected at $ip (MAC $detectedMac != $expectedMac)")
                }

                val safeExplicitId = if (profileHint != null && !isDifferentHardwareMac(profileHint.mac, detectedMac)) {
                    profileHint.id
                } else ""
                val safeNickname = _ui.value.tvNickname.takeIf {
                    it.isNotBlank() && !isDifferentHardwareMac(profileHint?.mac, detectedMac)
                }
                val finalMac = detectedMac.ifBlank {
                    if (!isDifferentHardwareMac(profileHint?.mac, detectedMac)) _ui.value.tvMac else ""
                }
                val (updatedProfiles, savedProfile) = store.upsertProfile(
                    ip = ip,
                    mac = finalMac,
                    brand = "samsung",
                    explicitId = safeExplicitId,
                    nickname = safeNickname,
                    model = restInfo?.displayName?.ifBlank { "Samsung Tizen TV" } ?: "Samsung Tizen TV",
                    clientKey = token,
                    useTls = useTls
                )

                _ui.update {
                    it.copy(
                        connected = true,
                        connectingIp = "",
                        pairingHint = "",
                        connectError = "",
                        showConnectionPanel = false,
                        awaitingPin = false,
                        tvBrand = "samsung",
                        samsungLegacyMode = samsungClient.isLegacyMode,
                        samsungTransportLabel = samsungClient.activeTransportLabel,
                        activeProfileId = savedProfile.id,
                        savedProfiles = updatedProfiles,
                        tvIp = savedProfile.ip,
                        tvMac = savedProfile.mac,
                        tvNickname = savedProfile.nickname,
                        apps = SAMSUNG_POPULAR_APPS,
                        inputs = listOf(TvInput("KEY_SOURCE", "Switch Source / HDMI")),
                        foregroundAppId = "",
                        connectionInfo = TvConnectionInfo(wifiMac = savedProfile.mac),
                        systemInfo = TvSystemInfo(modelName = savedProfile.model.ifBlank { "Samsung Tizen TV" }),
                        tvModelLabel = buildString {
                            if (savedProfile.nickname.isNotBlank()) append("${savedProfile.nickname} · ")
                            append(savedProfile.model.ifBlank { "Samsung Tizen ($ip)" })
                        },
                        status = "Connected to ${savedProfile.displayLabel}"
                    )
                }
                pushEvent("TV", "Connected to Samsung ${savedProfile.displayLabel} ($ip)")
                syncYouTubeForProfile(savedProfile)
                return@runCatching true
            }

            // LG webOS SSAP connection
            samsungClient.disconnect()
            val key = client.connect(
                host = ip,
                useTls = useTls,
                savedClientKey = savedKey,
                pairingType = pairingType,
                forcePairing = forceFresh
            )

            // Read real hardware MAC immediately to enforce multi-home anti-collision!
            val connDef = viewModelScope.async { runCatching { client.getConnectionInfo() }.getOrDefault(TvConnectionInfo()) }
            val swDef = viewModelScope.async { runCatching { client.getSoftwareInfo() }.getOrNull() }
            val connInfo = connDef.await()
            val swInfo = swDef.await()
            val detectedMac = normalizeMac(connInfo.primaryMac)

            if (expectedMac.isNotBlank() && isDifferentHardwareMac(expectedMac, detectedMac)) {
                client.disconnect()
                error("Different LG TV detected at $ip (MAC $detectedMac != $expectedMac)")
            }

            attachLiveSubscriptions()

            val volDef = viewModelScope.async { runCatching { client.getVolume() }.getOrDefault(20 to false) }
            val appsDef = viewModelScope.async { runCatching { client.listApps() }.getOrDefault(emptyList()) }
            val inputsDef = viewModelScope.async { runCatching { client.getExternalInputs() }.getOrDefault(emptyList()) }
            val soundDef = viewModelScope.async { runCatching { client.getSoundOutput() }.getOrDefault("") }
            val fgDef = viewModelScope.async { runCatching { client.getForegroundApp() }.getOrDefault("") }
            val powerDef = viewModelScope.async { runCatching { client.getPowerState() }.getOrDefault("") }

            val (vol, muted) = volDef.await()
            val apps = appsDef.await()
            val inputs = inputsDef.await()
            val soundOut = soundDef.await()
            val fgApp = fgDef.await()
            val powerState = powerDef.await()

            val safeExplicitId = if (profileHint != null && !isDifferentHardwareMac(profileHint.mac, detectedMac)) {
                profileHint.id
            } else ""
            val safeNickname = _ui.value.tvNickname.takeIf {
                it.isNotBlank() && !isDifferentHardwareMac(profileHint?.mac, detectedMac)
            }

            val (updatedProfiles, savedProfile) = store.upsertProfile(
                ip = ip,
                mac = detectedMac.ifBlank { if (!isDifferentHardwareMac(profileHint?.mac, detectedMac)) _ui.value.tvMac else "" },
                brand = "lg",
                explicitId = safeExplicitId,
                nickname = safeNickname,
                model = swInfo?.modelName,
                clientKey = key,
                useTls = useTls
            )

            _ui.update {
                it.copy(
                    connected = true,
                    connectingIp = "",
                    pairingHint = "",
                    connectError = "",
                    showConnectionPanel = false,
                    awaitingPin = false,
                    tvBrand = "lg",
                    samsungLegacyMode = false,
                    samsungTransportLabel = "",
                    activeProfileId = savedProfile.id,
                    savedProfiles = updatedProfiles,
                    tvIp = savedProfile.ip,
                    tvMac = savedProfile.mac,
                    tvNickname = savedProfile.nickname,
                    volume = vol,
                    muted = muted,
                    apps = apps,
                    inputs = inputs,
                    soundOutput = soundOut,
                    powerState = powerState,
                    foregroundAppId = fgApp,
                    connectionInfo = connInfo,
                    tvModelLabel = buildString {
                        if (savedProfile.nickname.isNotBlank()) append("${savedProfile.nickname} · ")
                        append(swInfo?.displayLabel ?: "LG TV ($ip)")
                    },
                    status = "Connected to ${savedProfile.displayLabel}"
                )
            }
            pushEvent("TV", "Connected to ${savedProfile.displayLabel} ($ip)")
            syncYouTubeForProfile(savedProfile)
            true
        }.onFailure { err ->
            if (!silentFail) {
                val msg = err.message?.ifBlank { "Could not reach TV at $ip" } ?: "Could not reach TV at $ip"
                _ui.update {
                    it.copy(
                        connected = false,
                        connectingIp = "",
                        pairingHint = "",
                        connectError = msg,
                        awaitingPin = false,
                        status = msg
                    )
                }
            }
        }.getOrDefault(false)
    }

    private fun syncYouTubeForProfile(savedProfile: SavedTvProfile) {
        if (savedProfile.hasYouTube) {
            val alreadyActiveForThisTv = ytClient.isConnected && ytClient.screenId == savedProfile.ytScreenId
            if (!alreadyActiveForThisTv) {
                ytClient.restoreSaved(savedProfile.ytScreenId, savedProfile.ytLoungeToken, savedProfile.ytScreenName)
                viewModelScope.launch {
                    runCatching { ytClient.connect() }
                        .onSuccess {
                            val (profs, _) = store.upsertProfile(
                                explicitId = savedProfile.id,
                                ip = savedProfile.ip,
                                mac = savedProfile.mac,
                                brand = savedProfile.brand,
                                ytScreenId = ytClient.screenId,
                                ytLoungeToken = ytClient.loungeToken,
                                ytScreenName = ytClient.screenName
                            )
                            _ui.update { s -> s.copy(savedProfiles = profs) }
                            pushEvent("YT", "Auto-reconnected ${ytClient.screenName}")
                        }
                }
            }
        } else if (ytClient.isConnected) {
            ytClient.unlink()
        }
    }

    fun onAppResumed() = viewModelScope.launch {
        val st = _ui.value
        val anyTvConnected = client.isConnected || samsungClient.isConnected
        if (!anyTvConnected && st.tvIp.isNotBlank()) {
            val saved = store.config.first().profiles
            val match = TvProfileCodec.findProfile(saved, profileId = st.activeProfileId, mac = st.tvMac, ip = st.tvIp)
            if (match != null && (match.clientKey.isNotBlank() || match.isSamsung)) {
                connectInternal(
                    ip = match.ip,
                    brand = match.brand,
                    useTls = match.useTls,
                    savedKey = match.clientKey,
                    pairingType = "PROMPT",
                    forceFresh = false,
                    expectedMac = match.mac,
                    profileHint = match,
                    silentFail = true
                )
                return@launch
            }
        }
        if (ytClient.screenId.isNotBlank()) {
            ytClient.ensureConnected()
        }
    }

    fun disconnect() {
        client.disconnect()
        samsungClient.disconnect()
        ytClient.unlink()
        _ui.update {
            it.copy(
                connected = false,
                samsungLegacyMode = false,
                samsungTransportLabel = "",
                activeProfileId = "",
                status = "Disconnected from TV"
            )
        }
    }

    suspend fun buildBackupJson(): String = store.exportBackupJson()

    fun importBackupJson(rawJson: String) = viewModelScope.launch {
        runCatching { store.importBackupJson(rawJson) }
            .onSuccess { (merged, count) ->
                val latest = merged.firstOrNull()
                _ui.update {
                    it.copy(
                        savedProfiles = merged,
                        tvIp = if (it.tvIp.isBlank()) latest?.ip.orEmpty() else it.tvIp,
                        tvMac = if (it.tvMac.isBlank()) latest?.mac.orEmpty() else it.tvMac,
                        status = "Restored $count TV profile(s) from backup"
                    )
                }
            }
            .onFailure { err ->
                _ui.update { it.copy(status = "Backup import failed: ${err.message}") }
            }
    }

    fun refreshTvInfo() = runSafe("Telemetry synced") {
        val (vol, muted) = runCatching { client.getVolume() }.getOrDefault(_ui.value.volume to _ui.value.muted)
        val soundOut = runCatching { client.getSoundOutput() }.getOrDefault(_ui.value.soundOutput)
        val fgApp = runCatching { client.getForegroundApp() }.getOrDefault(_ui.value.foregroundAppId)
        val swInfo = runCatching { client.getSoftwareInfo() }.getOrNull()
        val power = runCatching { client.getPowerState() }.getOrDefault(_ui.value.powerState)
        _ui.update {
            it.copy(
                volume = vol,
                muted = muted,
                soundOutput = soundOut,
                foregroundAppId = fgApp,
                powerState = power,
                tvModelLabel = swInfo?.displayLabel ?: it.tvModelLabel
            )
        }
    }

    // --- 📡 Expert Telemetry, 234-Channel Zapper, LIVE EPG & Picture/Sound Settings ---
    fun loadExpertData() = viewModelScope.launch {
        if (!client.isConnected) {
            _ui.update { it.copy(status = "Connect to your LG TV first!") }
            return@launch
        }
        _ui.update { it.copy(loadingExpert = true, status = "Loading channels, EPG, MACs & settings…") }
        runCatching {
            val sysDef = async { runCatching { client.getSystemInfo() }.getOrDefault(TvSystemInfo()) }
            val connDef = async { runCatching { client.getConnectionInfo() }.getOrDefault(TvConnectionInfo()) }
            val svcDef = async { runCatching { client.getServiceList() }.getOrDefault(emptyList()) }
            val chListDef = async { runCatching { client.getChannelList() }.getOrDefault(emptyList()) }
            val curChDef = async { runCatching { client.getCurrentChannel() }.getOrDefault(TvCurrentChannel()) }
            val epgRawDef = async { runCatching { client.getChannelProgramInfoRaw() }.getOrNull() }
            val sysAppsDef = async { runCatching { client.listAllSystemApps() }.getOrDefault(emptyList()) }
            val settingsDef = async { runCatching { client.readAllSettings() }.getOrDefault(TvSettingsSnapshot(locked = true)) }

            val sysInfo = sysDef.await()
            val connInfo = connDef.await()
            val services = svcDef.await()
            val channels = chListDef.await()
            val curCh = curChDef.await()
            val epgRaw = epgRawDef.await()
            val epg = if (epgRaw != null) ChannelEpgHelper.parseEpg(curCh, epgRaw) else TvEpgPayload(curCh)
            val sysApps = sysAppsDef.await()
            val settings = settingsDef.await()

            val detectedMac = normalizeMac(connInfo.primaryMac)
            var updatedProfiles = _ui.value.savedProfiles
            var activeId = _ui.value.activeProfileId
            if (detectedMac.isNotEmpty() || _ui.value.tvIp.isNotBlank()) {
                val (profs, saved) = store.upsertProfile(
                    explicitId = activeId,
                    ip = _ui.value.tvIp,
                    mac = detectedMac,
                    model = sysInfo.modelName
                )
                updatedProfiles = profs
                activeId = saved.id
            }

            _ui.update {
                it.copy(
                    loadingExpert = false,
                    activeProfileId = activeId,
                    savedProfiles = updatedProfiles,
                    tvMac = detectedMac.ifBlank { it.tvMac },
                    systemInfo = sysInfo,
                    connectionInfo = connInfo,
                    services = services,
                    channels = channels,
                    currentChannel = epg.channel,
                    epg = epg,
                    systemApps = sysApps,
                    settings = settings,
                    status = "Loaded ${channels.size} channels · ${services.size} services · ${sysApps.size} apps"
                )
            }
        }.onFailure { err ->
            _ui.update { it.copy(loadingExpert = false, status = "Expert load error: ${err.message}") }
        }
    }

    fun zapChannel(ch: TvChannel) = viewModelScope.launch {
        runCatching { client.openChannel(channelId = ch.id, channelNumber = ch.number) }
            .onSuccess {
                _ui.update { it.copy(status = "Zapped to #${ch.number} ${ch.name}") }
                delay(550)
                refreshEpgOnly()
            }
            .onFailure { err -> _ui.update { it.copy(status = "Channel zap failed: ${err.message}") } }
    }

    fun refreshEpgOnly() = viewModelScope.launch {
        if (!client.isConnected) return@launch
        runCatching {
            val cur = client.getCurrentChannel()
            val raw = client.getChannelProgramInfoRaw()
            val epg = ChannelEpgHelper.parseEpg(cur, raw)
            _ui.update { it.copy(currentChannel = epg.channel, epg = epg) }
        }
    }

    fun lookupEpgMovie(title: String) = viewModelScope.launch {
        _ui.update { it.copy(epgLookupLoading = true, epgMovieInfo = null) }
        val info = ChannelEpgHelper.lookupMovieInfo(title)
        _ui.update { it.copy(epgLookupLoading = false, epgMovieInfo = info) }
    }

    fun clearEpgMovieInfo() = _ui.update { it.copy(epgMovieInfo = null) }

    fun setPictureSetting(key: String, value: Any) = runSafe("TV $key → $value") {
        client.setSystemSetting("picture", key, value)
        _ui.update { s ->
            val updated = s.settings.picture.toMutableMap().apply { put(key, value.toString()) }
            s.copy(settings = s.settings.copy(picture = updated))
        }
    }

    fun setSoundSetting(key: String, value: Any) = runSafe("Sound $key → $value") {
        client.setSystemSetting("sound", key, value)
        _ui.update { s ->
            val updated = s.settings.sound.toMutableMap().apply { put(key, value.toString()) }
            s.copy(settings = s.settings.copy(sound = updated))
        }
    }

    // --- Per-TV YouTube Live Lounge + Ad Guard ---
    fun openYouTubeOnTv() = runSafe("Opened YouTube on TV — go to Settings, Link with TV code") {
        if (samsungClient.isConnected) {
            samsungClient.launchApp("111299001912")
        } else {
            client.launchApp("youtube.leanback.v4")
        }
    }

    fun playYoutubeNative(queryOrUrl: String) = runSafe("Launching YouTube on TV...") {
        if (samsungClient.isConnected) {
            if (ytClient.isConnected) ytClient.playVideo(queryOrUrl) else samsungClient.launchApp("111299001912")
        } else {
            client.playYoutube(queryOrUrl)
        }
    }

    fun pairYouTubeCode(code: String) = viewModelScope.launch {
        val state = _ui.value
        _ui.update { it.copy(ytBusy = true, status = "Linking with YouTube TV code…") }
        runCatching {
            val paired = ytClient.pairWithCode(code)
            ytClient.connect()
            // Bind strictly to the currently connected LG TV profile!
            if (state.activeProfileId.isNotBlank() || state.tvIp.isNotBlank() || state.tvMac.isNotBlank()) {
                val (profs, saved) = store.upsertProfile(
                    explicitId = state.activeProfileId,
                    ip = state.tvIp,
                    mac = state.tvMac,
                    ytScreenId = paired.screenId,
                    ytLoungeToken = paired.loungeToken,
                    ytScreenName = paired.screenName
                )
                _ui.update { it.copy(savedProfiles = profs, activeProfileId = saved.id) }
            }
            paired
        }.onSuccess { paired ->
            _ui.update { it.copy(ytBusy = false, status = "Linked YouTube Live (${paired.screenName}) to this TV!") }
            pushEvent("YT", "Linked ${paired.screenName}")
        }.onFailure { err ->
            _ui.update { it.copy(ytBusy = false, status = "YouTube link: ${err.message}") }
        }
    }

    fun reconnectYouTube() = viewModelScope.launch {
        _ui.update { it.copy(ytBusy = true, status = "Reconnecting YouTube Live...") }
        runCatching {
            ytClient.connect()
            if (_ui.value.activeProfileId.isNotBlank() || _ui.value.tvIp.isNotBlank() || _ui.value.tvMac.isNotBlank()) {
                val (profs, _) = store.upsertProfile(
                    explicitId = _ui.value.activeProfileId,
                    ip = _ui.value.tvIp,
                    mac = _ui.value.tvMac,
                    ytScreenId = ytClient.screenId,
                    ytLoungeToken = ytClient.loungeToken,
                    ytScreenName = ytClient.screenName
                )
                _ui.update { it.copy(savedProfiles = profs) }
            }
        }.onSuccess {
            _ui.update { it.copy(ytBusy = false, status = "YouTube Live connected") }
        }.onFailure { err ->
            _ui.update { it.copy(ytBusy = false, status = "YouTube reconnect: ${err.message}") }
        }
    }

    fun ensureYouTubeConnected() = viewModelScope.launch {
        if (ytClient.screenId.isNotBlank() && !ytClient.isConnected) {
            ytClient.ensureConnected()
        }
    }

    fun unlinkYouTube() = viewModelScope.launch {
        val state = _ui.value
        ytClient.unlink()
        if (state.activeProfileId.isNotBlank() || state.tvIp.isNotBlank() || state.tvMac.isNotBlank()) {
            val (profs, _) = store.upsertProfile(
                explicitId = state.activeProfileId,
                ip = state.tvIp,
                mac = state.tvMac,
                clearYouTube = true
            )
            _ui.update { it.copy(savedProfiles = profs) }
        }
        _ui.update { it.copy(status = "Unlinked YouTube Live for this TV") }
    }

    fun ytControl(action: String, seconds: Double? = null, queryOrId: String? = null) = viewModelScope.launch {
        runCatching {
            when (action) {
                "play" -> ytClient.play()
                "pause" -> ytClient.pause()
                "next" -> ytClient.next()
                "previous" -> ytClient.previous()
                "skipAd" -> ytClient.skipAd()
                "seek" -> ytClient.seekTo(seconds ?: 0.0)
                "seekRel" -> {
                    val live = ytClient.snapshot.value.liveCurrentTime()
                    ytClient.seekTo((live + (seconds ?: 0.0)).coerceAtLeast(0.0))
                }
                "playVideo" -> ytClient.playVideo(queryOrId.orEmpty())
                "queueVideo" -> ytClient.queueVideo(queryOrId.orEmpty())
                "removeVideo" -> ytClient.removeVideo(queryOrId.orEmpty())
            }
        }.onSuccess {
            _ui.update { it.copy(status = "YouTube → $action") }
        }.onFailure { err ->
            if ((action == "play" || action == "pause") && client.isConnected) {
                runCatching { client.sendButton(action.uppercase()) }
                _ui.update { it.copy(status = "YouTube → $action (TV key)") }
            } else {
                _ui.update { it.copy(status = "YouTube $action: ${err.message}") }
            }
        }
    }

    fun updateAdGuard(autoMute: Boolean, autoSkip: Boolean) {
        adGuard.autoMute = autoMute
        adGuard.autoSkip = autoSkip
        _ui.update {
            it.copy(
                adGuardAutoMute = autoMute,
                adGuardAutoSkip = autoSkip,
                status = "Ad Guard: Mute ${if (autoMute)"ON"else"OFF"} · Skip ${if (autoSkip)"ON"else"OFF"}"
            )
        }
        viewModelScope.launch { store.saveAdGuard(autoMute, autoSkip) }
    }

    // --- ⏱️ Sleep Timer ---
    fun startSleepTimer(minutes: Int, mode: String) {
        sleepTimerJob?.cancel()
        val endsAt = System.currentTimeMillis() + minutes * 60_000L
        _ui.update {
            it.copy(
                sleepEndsAtMs = endsAt,
                sleepMode = mode,
                status = "Sleep timer set: ${minutes}m (${if (mode =="power_off")"Power Off"else"OLED Off"})"
            )
        }
        sleepTimerJob = viewModelScope.launch {
            delay(minutes * 60_000L)
            runCatching {
                if (mode == "power_off") client.turnOff() else client.turnOffScreen()
            }
            _ui.update {
                it.copy(
                    sleepEndsAtMs = null,
                    screenOn = if (mode == "screen_off") false else it.screenOn,
                    status = "Sleep timer executed!"
                )
            }
        }
    }

    fun cancelSleepTimer() {
        sleepTimerJob?.cancel()
        sleepTimerJob = null
        _ui.update { it.copy(sleepEndsAtMs = null, status = "Sleep timer cancelled") }
    }

    fun wakeTv() = runSafe("WoL burst sent to ${_ui.value.tvMac}!") {
        WakeOnLan.wake(_ui.value.tvMac)
    }

    // --- Remote & Hardware Keys (LG webOS + Samsung Tizen + Bluetooth HID) ---
    fun sendButton(name: String) = runSafe("Button: $name") {
        if (samsungClient.isConnected) {
            samsungClient.sendButton(name)
        } else if (client.isConnected) {
            client.sendButton(name)
        } else if (btHidState.value.connected) {
            when (name.uppercase()) {
                "UP" -> btHid.sendKeyTap(BluetoothHidRemote.HidKeys.UP)
                "DOWN" -> btHid.sendKeyTap(BluetoothHidRemote.HidKeys.DOWN)
                "LEFT" -> btHid.sendKeyTap(BluetoothHidRemote.HidKeys.LEFT)
                "RIGHT" -> btHid.sendKeyTap(BluetoothHidRemote.HidKeys.RIGHT)
                "ENTER" -> btHid.sendKeyTap(BluetoothHidRemote.HidKeys.ENTER)
                "BACK" -> btHid.sendConsumerKey(BluetoothHidRemote.ConsumerKeys.BACK)
                "HOME" -> btHid.sendConsumerKey(BluetoothHidRemote.ConsumerKeys.HOME)
                else -> btHid.sendKeyTap(BluetoothHidRemote.HidKeys.ESCAPE)
            }
        } else {
            client.sendButton(name)
        }
    }

    fun sendNumber(digit: Int) = runSafe("Digit $digit") {
        val clamped = digit.coerceIn(0, 9)
        if (samsungClient.isConnected) {
            samsungClient.sendKey("KEY_$clamped")
        } else if (client.isConnected) {
            client.sendButton(clamped.toString())
        } else if (btHidState.value.connected) {
            btHid.sendText(clamped.toString())
        } else {
            client.sendButton(clamped.toString())
        }
    }

    // --- Volume & Audio Output Routing ---
    fun volumeUp() = runSafe("Volume +") {
        if (samsungClient.isConnected) {
            samsungClient.volumeUp()
        } else if (client.isConnected) {
            client.volumeUp()
            refreshVolume()
        } else if (btHidState.value.connected) {
            btHid.sendConsumerKey(BluetoothHidRemote.ConsumerKeys.VOLUME_UP)
        } else {
            client.volumeUp()
        }
    }

    fun volumeDown() = runSafe("Volume -") {
        if (samsungClient.isConnected) {
            samsungClient.volumeDown()
        } else if (client.isConnected) {
            client.volumeDown()
            refreshVolume()
        } else if (btHidState.value.connected) {
            btHid.sendConsumerKey(BluetoothHidRemote.ConsumerKeys.VOLUME_DOWN)
        } else {
            client.volumeDown()
        }
    }

    fun setVolume(v: Int) = runSafe("Volume $v%") {
        if (samsungClient.isConnected) {
            error("Samsung Tizen uses Volume + / - keys (no absolute slider API)")
        }
        client.setVolume(v)
        _ui.update { it.copy(volume = v) }
    }

    fun toggleMute() = runSafe("Mute toggle") {
        if (samsungClient.isConnected) {
            samsungClient.toggleMute()
            val next = !_ui.value.muted
            _ui.update { it.copy(muted = next, status = if (next) "Muted" else "Unmuted") }
            return@runSafe
        }
        if (!client.isConnected && btHidState.value.connected) {
            btHid.sendConsumerKey(BluetoothHidRemote.ConsumerKeys.MUTE)
            return@runSafe
        }
        val next = !_ui.value.muted
        client.setMute(next)
        _ui.update { it.copy(muted = next, status = if (next) "Muted" else "Unmuted") }
    }

    fun changeSoundOutput(output: String, label: String) = runSafe("Audio -> $label") {
        client.changeSoundOutput(output)
        _ui.update { it.copy(soundOutput = output) }
    }

    // --- Channels, Power & OLED Saver ---
    fun channelUp() = runSafe("CH +") {
        if (samsungClient.isConnected) samsungClient.channelUp() else client.channelUp()
    }
    fun channelDown() = runSafe("CH -") {
        if (samsungClient.isConnected) samsungClient.channelDown() else client.channelDown()
    }
    fun powerOff() = runSafe("Power Off") {
        if (samsungClient.isConnected) samsungClient.powerOff() else client.turnOff()
    }
    fun toggleOledScreen() = runSafe("OLED screen toggle") {
        val next = !_ui.value.screenOn
        if (next) client.turnOnScreen() else client.turnOffScreen()
        _ui.update { it.copy(screenOn = next, status = if (next) "OLED Screen On" else "OLED Screen Off (Audio On)") }
    }

    // --- Smart Media Transport ---
    fun media(action: String) = runSafe("Media: $action") {
        if (!client.isConnected && !samsungClient.isConnected && btHidState.value.connected) {
            when (action) {
                "play", "pause" -> btHid.sendConsumerKey(BluetoothHidRemote.ConsumerKeys.PLAY_PAUSE)
                "rewind" -> btHid.sendConsumerKey(BluetoothHidRemote.ConsumerKeys.PREV_TRACK)
                "ff" -> btHid.sendConsumerKey(BluetoothHidRemote.ConsumerKeys.NEXT_TRACK)
            }
            return@runSafe
        }

        val onYoutube = _ui.value.foregroundAppId == "youtube.leanback.v4" || _ui.value.foregroundAppId == "111299001912"
        val snap = ytClient.snapshot.value
        val ytActive = ytClient.isConnected && snap.videoId.isNotBlank() &&
            (onYoutube || snap.playerState in listOf(1, 2, 3, 1081))

        if (ytActive) {
            val handled = runCatching {
                when (action) {
                    "play" -> ytClient.play()
                    "pause" -> ytClient.pause()
                    "rewind" -> ytClient.seekTo((snap.liveCurrentTime() - 15.0).coerceAtLeast(0.0))
                    "ff" -> ytClient.seekTo(snap.liveCurrentTime() + 15.0)
                }
            }.isSuccess
            if (handled) return@runSafe
        }

        if (samsungClient.isConnected) {
            when (action) {
                "play" -> samsungClient.play()
                "pause" -> samsungClient.pause()
                "rewind" -> samsungClient.rewind()
                "ff" -> samsungClient.fastForward()
            }
            return@runSafe
        }

        if (onYoutube && (action == "play" || action == "pause") && client.isConnected) {
            client.sendButton(action.uppercase())
            return@runSafe
        }

        when (action) {
            "play" -> client.play()
            "pause" -> client.pause()
            "rewind" -> client.rewind()
            "ff" -> client.fastForward()
        }
    }

    // --- Trackpad, Scroll & Keyboard ---
    fun movePointer(dx: Int, dy: Int) = viewModelScope.launch {
        if (client.isConnected) {
            runCatching { client.movePointer(dx, dy) }
        } else if (btHidState.value.connected) {
            btHid.moveMouse(dx, dy)
        }
    }

    fun scrollPointer(dx: Int, dy: Int) = viewModelScope.launch {
        if (client.isConnected) {
            runCatching { client.scrollPointer(dx, dy) }
        } else if (btHidState.value.connected) {
            btHid.moveMouse(dx = 0, dy = 0, wheel = (dy / 16).coerceIn(-12, 12))
        }
    }

    fun clickPointer() = runSafe("Click") {
        if (samsungClient.isConnected) samsungClient.sendKey("KEY_ENTER")
        else if (client.isConnected) client.clickPointer()
        else btHid.clickMouse()
    }

    fun sendText(text: String) = runSafe("Typed text") {
        if (samsungClient.isConnected) samsungClient.insertText(text)
        else if (client.isConnected) client.insertText(text)
        else btHid.sendText(text)
    }

    fun backspace() = runSafe("Backspace") {
        if (samsungClient.isConnected) samsungClient.sendKey("KEY_RETURN")
        else if (client.isConnected) client.deleteCharacters(1)
        else btHid.sendKeyTap(BluetoothHidRemote.HidKeys.BACKSPACE)
    }

    fun sendEnter() = runSafe("Enter") {
        if (samsungClient.isConnected) samsungClient.sendKey("KEY_ENTER")
        else if (client.isConnected) client.sendEnterKey()
        else btHid.sendKeyTap(BluetoothHidRemote.HidKeys.ENTER)
    }

    // --- Apps, Inputs, Browser URL, Toasts & Alerts ---
    fun launchApp(id: String) = runSafe("Launching $id") {
        if (samsungClient.isConnected) samsungClient.launchApp(id) else client.launchApp(id)
        _ui.update { it.copy(foregroundAppId = id) }
    }

    fun closeApp(id: String) = runSafe("Closed $id") {
        if (id.isBlank()) return@runSafe
        if (samsungClient.isConnected) {
            samsungClient.sendKey("KEY_EXIT")
            _ui.update { it.copy(foregroundAppId = "") }
            return@runSafe
        }
        client.closeApp(id)
        val fg = runCatching { client.getForegroundApp() }.getOrDefault("")
        _ui.update { it.copy(foregroundAppId = fg) }
    }

    fun switchInput(id: String) = runSafe("Switched input") {
        if (samsungClient.isConnected) {
            samsungClient.openSourceMenu()
            return@runSafe
        }
        client.switchInput(id)
        val fg = runCatching { client.getForegroundApp() }.getOrDefault("")
        _ui.update { it.copy(foregroundAppId = fg) }
    }

    fun openUrl(url: String) = runSafe("Beamed URL to TV browser!") {
        client.openUrl(url)
    }

    fun sendToast(msg: String) = runSafe("Toast beamed to TV!") { client.createToast(msg) }

    fun sendAlert(title: String, msg: String) = runSafe("Popped TV Alert dialog!") {
        client.createAlert(title = title.ifBlank { "OpenTV Deck" }, message = msg)
    }

    fun runMacro(macro: TvMacro) = runSafe("Ran ${macro.name}!") { MacroEngine.run(client, macro) }

    // --- 🔵 Optional Bluetooth HID Fallback ---
    fun hasBluetoothPermission(): Boolean = btHid.hasPermission()

    fun startBluetoothHid() {
        val ok = btHid.start()
        if (ok) {
            _ui.update { it.copy(bondedBtHosts = btHid.bondedDevices()) }
        }
    }

    fun refreshBondedBtHosts() {
        _ui.update { it.copy(bondedBtHosts = btHid.bondedDevices()) }
    }

    fun connectBluetoothHost(device: BluetoothDevice) {
        btHid.connectHost(device)
    }

    fun stopBluetoothHid() {
        btHid.stop()
        _ui.update { it.copy(bondedBtHosts = emptyList()) }
    }

    private suspend fun refreshVolume() {
        runCatching { client.getVolume() }.onSuccess { (v, m) -> _ui.update { it.copy(volume = v, muted = m) } }
    }

    private fun runSafe(okMsg: String, block: suspend () -> Unit) = viewModelScope.launch {
        runCatching { block() }
            .onSuccess { _ui.update { it.copy(status = okMsg) } }
            .onFailure { err -> _ui.update { it.copy(status = "${err.message}") } }
    }

    override fun onCleared() {
        sleepTimerJob?.cancel()
        adGuard.clearTimer()
        ytClient.disconnect()
        client.disconnect()
        samsungClient.disconnect()
        btHid.stop()
        super.onCleared()
    }
}
