package dev.openlg.deck.data

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import org.json.JSONArray
import org.json.JSONObject

private val Context.tvDataStore by preferencesDataStore(name = "openlg_tv_prefs")

private val NON_HEX_REGEX = Regex("[^0-9a-fA-F]")

/**
 * Normalize a MAC address to uppercase colon-separated form (e.g. "AA:BB:CC:11:22:33").
 * Returns "" if input is not a valid 6-byte MAC address.
 */
fun normalizeMac(raw: String?): String {
    val hex = raw.orEmpty().replace(NON_HEX_REGEX, "").uppercase()
    if (hex.length != 12) return ""
    return hex.chunked(2).joinToString(":")
}

/**
 * Returns true ONLY when both MACs are valid 6-byte hardware addresses and differ.
 */
fun isDifferentHardwareMac(macA: String?, macB: String?): Boolean {
    val a = normalizeMac(macA)
    val b = normalizeMac(macB)
    return a.isNotEmpty() && b.isNotEmpty() && a != b
}

/**
 * 🏠 Multi-Home, MAC-Keyed LG TV Profile with strictly per-TV YouTube Lounge binding!
 * Two homes sharing the exact same LAN IP (e.g. 192.168.1.50) stay completely isolated by hardware MAC.
 */
data class SavedTvProfile(
    val id: String,
    val ip: String = "",
    val mac: String = "",
    val brand: String = "lg", // "lg" or "samsung"
    val nickname: String = "",
    val model: String = "",
    val clientKey: String = "",
    val useTls: Boolean = true,
    val ytScreenId: String = "",
    val ytLoungeToken: String = "",
    val ytScreenName: String = "",
    val updatedAtMs: Long = 0L
) {
    val hasYouTube: Boolean get() = ytScreenId.isNotBlank()
    val isSamsung: Boolean get() = brand.equals("samsung", ignoreCase = true)
    val displayLabel: String
        get() = nickname.ifBlank { model.ifBlank { ip.ifBlank { id } } }
}

data class SavedTvConfig(
    val profiles: List<SavedTvProfile> = emptyList(),
    val lastProfileId: String = "",
    val volumeRockerHijack: Boolean = true,
    val autoReconnect: Boolean = true,
    val adGuardAutoMute: Boolean = true,
    val adGuardAutoSkip: Boolean = true
) {
    val activeOrLatest: SavedTvProfile?
        get() = profiles.firstOrNull { it.id == lastProfileId } ?: profiles.firstOrNull()
}

/**
 * Pure, JVM-testable multi-home MAC-keyed profile store logic (mirrors `web-bridge/src/protocol/tv-store.mjs`).
 */
object TvProfileCodec {
    fun parse(json: String?): List<SavedTvProfile> {
        if (json.isNullOrBlank()) return emptyList()
        return runCatching {
            val arr = JSONArray(json)
            List(arr.length()) { i ->
                val o = arr.getJSONObject(i)
                val mac = normalizeMac(o.optString("mac"))
                val ip = o.optString("ip").trim()
                val rawId = o.optString("id").trim()
                val canonicalId = mac.ifBlank {
                    normalizeMac(rawId).ifBlank { if (ip.isNotBlank()) "ip:$ip" else rawId }
                }
                SavedTvProfile(
                    id = canonicalId,
                    ip = ip,
                    mac = mac,
                    brand = o.optString("brand").ifBlank { "lg" }.lowercase(),
                    nickname = o.optString("nickname"),
                    model = o.optString("model"),
                    clientKey = o.optString("clientKey"),
                    useTls = o.optBoolean("useTls", true),
                    ytScreenId = o.optString("ytScreenId"),
                    ytLoungeToken = o.optString("ytLoungeToken"),
                    ytScreenName = o.optString("ytScreenName"),
                    updatedAtMs = o.optLong("updatedAtMs", 0L)
                )
            }.filter { it.id.isNotBlank() }.sortedByDescending { it.updatedAtMs }
        }.getOrDefault(emptyList())
    }

    fun serialize(profiles: List<SavedTvProfile>): String {
        val arr = JSONArray()
        profiles.sortedByDescending { it.updatedAtMs }.forEach { p ->
            arr.put(
                JSONObject()
                    .put("id", p.id)
                    .put("ip", p.ip)
                    .put("mac", p.mac)
                    .put("brand", p.brand.ifBlank { "lg" })
                    .put("nickname", p.nickname)
                    .put("model", p.model)
                    .put("clientKey", p.clientKey)
                    .put("useTls", p.useTls)
                    .put("ytScreenId", p.ytScreenId)
                    .put("ytLoungeToken", p.ytLoungeToken)
                    .put("ytScreenName", p.ytScreenName)
                    .put("updatedAtMs", p.updatedAtMs)
            )
        }
        return arr.toString()
    }

    /**
     * Upserts a TV profile keyed strictly by hardware MAC (or `ip:<ip>` until MAC is read).
     * Anti-collision rule: NEVER overwrites an existing profile whose MAC differs from `incomingMac`,
     * even if both TVs share the exact same LAN IP (e.g. 192.168.1.50 in two different homes)!
     */
    fun upsertProfile(
        existingList: List<SavedTvProfile>,
        ip: String = "",
        mac: String = "",
        brand: String? = null,
        explicitId: String = "",
        nickname: String? = null,
        model: String? = null,
        clientKey: String? = null,
        useTls: Boolean? = null,
        ytScreenId: String? = null,
        ytLoungeToken: String? = null,
        ytScreenName: String? = null,
        clearYouTube: Boolean = false,
        nowMs: Long = System.currentTimeMillis()
    ): Pair<List<SavedTvProfile>, SavedTvProfile> {
        val map = LinkedHashMap<String, SavedTvProfile>()
        existingList.forEach { map[it.id] = it }

        val normMac = normalizeMac(mac)
        val cleanIp = ip.trim()

        var existing: SavedTvProfile? = when {
            normMac.isNotEmpty() && map.containsKey(normMac) -> map[normMac]
            explicitId.isNotBlank() && map.containsKey(explicitId) &&
                !isDifferentHardwareMac(map[explicitId]?.mac, normMac) -> map[explicitId]
            cleanIp.isNotBlank() && map.containsKey("ip:$cleanIp") &&
                !isDifferentHardwareMac(map["ip:$cleanIp"]?.mac, normMac) -> map["ip:$cleanIp"]
            normMac.isEmpty() && cleanIp.isNotBlank() ->
                map.values.sortedByDescending { it.updatedAtMs }.firstOrNull { it.ip == cleanIp }
            else -> null
        }

        val finalMac = normMac.ifBlank { normalizeMac(existing?.mac) }
        val finalIp = cleanIp.ifBlank { existing?.ip.orEmpty() }
        val finalId = finalMac.ifBlank { if (finalIp.isNotBlank()) "ip:$finalIp" else explicitId }
        require(finalId.isNotBlank()) { "Cannot save TV profile without MAC or IP" }

        // Upgrade temporary `ip:<host>` entry into canonical MAC key without losing saved fields
        if (finalMac.isNotEmpty()) {
            val prevId = existing?.id
            if (prevId != null && prevId != finalId && prevId.startsWith("ip:")) {
                map.remove(prevId)
            }
            val tempIpEntry = if (finalIp.isNotBlank()) map["ip:$finalIp"] else null
            if (tempIpEntry != null && !isDifferentHardwareMac(tempIpEntry.mac, finalMac)) {
                existing = existing ?: tempIpEntry
                map.remove("ip:$finalIp")
            }
        }

        val next = SavedTvProfile(
            id = finalId,
            ip = finalIp,
            mac = finalMac,
            brand = brand?.takeIf { it.isNotBlank() }?.lowercase() ?: existing?.brand?.ifBlank { "lg" } ?: "lg",
            nickname = nickname?.takeIf { it.isNotBlank() } ?: existing?.nickname.orEmpty(),
            model = model?.takeIf { it.isNotBlank() } ?: existing?.model.orEmpty(),
            clientKey = clientKey?.takeIf { it.isNotBlank() } ?: existing?.clientKey.orEmpty(),
            useTls = useTls ?: existing?.useTls ?: true,
            ytScreenId = if (clearYouTube) "" else (ytScreenId?.takeIf { it.isNotBlank() } ?: existing?.ytScreenId.orEmpty()),
            ytLoungeToken = if (clearYouTube) "" else (ytLoungeToken?.takeIf { it.isNotBlank() } ?: existing?.ytLoungeToken.orEmpty()),
            ytScreenName = if (clearYouTube) "" else (ytScreenName?.takeIf { it.isNotBlank() } ?: existing?.ytScreenName.orEmpty()),
            updatedAtMs = nowMs
        )

        map[finalId] = next
        return map.values.sortedByDescending { it.updatedAtMs } to next
    }

    /**
     * Imports profiles from either:
     * 1. Android OpenLG Deck backup JSON (`[{ id, ip, mac, ... }]` or `{ profiles: [...] }`)
     * 2. Node web-bridge `paired-tvs.json` (`{ "AA:BB:...": { host, mac, clientKey, youtube: {...} } }`)
     * Safely merges into `existingList` by MAC so existing TVs are never lost.
     */
    fun importFromJson(
        existingList: List<SavedTvProfile>,
        rawJson: String,
        nowMs: Long = System.currentTimeMillis()
    ): Pair<List<SavedTvProfile>, Int> {
        val trimmed = rawJson.trim()
        require(trimmed.isNotEmpty()) { "Backup file is empty" }
        val incoming = mutableListOf<SavedTvProfile>()

        if (trimmed.startsWith("[")) {
            incoming.addAll(parse(trimmed))
        } else {
            val obj = JSONObject(trimmed)
            val arr = obj.optJSONArray("profiles")
            if (arr != null) {
                incoming.addAll(parse(arr.toString()))
            } else {
                // web-bridge `paired-tvs.json` object keyed by MAC or IP
                val keys = obj.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    val rec = obj.optJSONObject(k) ?: continue
                    val yt = rec.optJSONObject("youtube")
                    val mac = normalizeMac(rec.optString("mac"))
                        .ifBlank { normalizeMac(rec.optString("wifiMac")) }
                        .ifBlank { normalizeMac(rec.optString("wiredMac")) }
                        .ifBlank { normalizeMac(k) }
                    val ip = rec.optString("host").ifBlank { rec.optString("ip") }.trim()
                    val id = mac.ifBlank { if (ip.isNotBlank()) "ip:$ip" else k }
                    incoming.add(
                        SavedTvProfile(
                            id = id,
                            ip = ip,
                            mac = mac,
                            brand = rec.optString("brand").ifBlank { "lg" }.lowercase(),
                            nickname = rec.optString("nickname"),
                            model = rec.optString("model"),
                            clientKey = rec.optString("clientKey"),
                            useTls = rec.optBoolean("useTls", true),
                            ytScreenId = yt?.optString("screenId").orEmpty().ifBlank { rec.optString("ytScreenId") },
                            ytLoungeToken = yt?.optString("loungeToken").orEmpty().ifBlank { rec.optString("ytLoungeToken") },
                            ytScreenName = yt?.optString("screenName").orEmpty().ifBlank { rec.optString("ytScreenName") },
                            updatedAtMs = nowMs
                        )
                    )
                }
            }
        }

        require(incoming.isNotEmpty()) { "No valid TV profiles found in backup JSON" }
        var current = existingList
        var imported = 0
        for (p in incoming) {
            if (p.ip.isBlank() && p.mac.isBlank()) continue
            val (next, _) = upsertProfile(
                existingList = current,
                ip = p.ip,
                mac = p.mac,
                brand = p.brand,
                explicitId = p.id,
                nickname = p.nickname,
                model = p.model,
                clientKey = p.clientKey,
                useTls = p.useTls,
                ytScreenId = p.ytScreenId,
                ytLoungeToken = p.ytLoungeToken,
                ytScreenName = p.ytScreenName,
                nowMs = p.updatedAtMs.takeIf { it > 0L } ?: nowMs
            )
            current = next
            imported++
        }
        return current to imported
    }

    fun findProfile(
        profiles: List<SavedTvProfile>,
        profileId: String = "",
        mac: String = "",
        ip: String = ""
    ): SavedTvProfile? {
        val sorted = profiles.sortedByDescending { it.updatedAtMs }
        val normMac = normalizeMac(mac).ifBlank { normalizeMac(profileId) }
        if (profileId.isNotBlank()) {
            sorted.firstOrNull { it.id == profileId && !isDifferentHardwareMac(it.mac, normMac) }?.let { return it }
        }
        if (normMac.isNotEmpty()) {
            sorted.firstOrNull { normalizeMac(it.mac) == normMac || it.id == normMac }?.let { return it }
            // Never return a different physical TV just because its IP matches!
            return null
        }
        if (ip.isNotBlank()) {
            return sorted.firstOrNull { it.ip == ip.trim() }
        }
        return null
    }
}

/**
 * 💾 DataStore wrapper with multi-home MAC-keyed TV profiles, seamless legacy migration,
 * and strictly per-TV YouTube Lounge credentials (never global across homes!).
 */
class TvStore(private val context: Context) {
    private object Keys {
        val PROFILES_JSON = stringPreferencesKey("tv_profiles_json")
        val LAST_PROFILE_ID = stringPreferencesKey("last_profile_id")
        // Legacy single-TV keys (migrated automatically on first read)
        val LEGACY_IP = stringPreferencesKey("tv_ip")
        val LEGACY_MAC = stringPreferencesKey("tv_mac")
        val LEGACY_CLIENT_KEY = stringPreferencesKey("client_key")
        val LEGACY_USE_TLS = booleanPreferencesKey("use_tls")
        val LEGACY_YT_SCREEN_ID = stringPreferencesKey("yt_screen_id")
        val LEGACY_YT_LOUNGE_TOKEN = stringPreferencesKey("yt_lounge_token")
        val LEGACY_YT_SCREEN_NAME = stringPreferencesKey("yt_screen_name")
        // Global UI/guard preferences
        val VOLUME_ROCKER_HIJACK = booleanPreferencesKey("volume_rocker_hijack")
        val AUTO_RECONNECT = booleanPreferencesKey("auto_reconnect")
        val AD_GUARD_AUTO_MUTE = booleanPreferencesKey("ad_guard_auto_mute")
        val AD_GUARD_AUTO_SKIP = booleanPreferencesKey("ad_guard_auto_skip")
    }

    val config: Flow<SavedTvConfig> = context.tvDataStore.data.map { prefs ->
        var profiles = TvProfileCodec.parse(prefs[Keys.PROFILES_JSON])
        // Seamless one-time in-memory migration from v0.1.0 single-TV keys
        if (profiles.isEmpty()) {
            val oldIp = prefs[Keys.LEGACY_IP].orEmpty().trim()
            val oldMac = normalizeMac(prefs[Keys.LEGACY_MAC])
            if (oldIp.isNotBlank() || oldMac.isNotEmpty()) {
                val id = oldMac.ifBlank { "ip:$oldIp" }
                profiles = listOf(
                    SavedTvProfile(
                        id = id,
                        ip = oldIp,
                        mac = oldMac,
                        clientKey = prefs[Keys.LEGACY_CLIENT_KEY].orEmpty(),
                        useTls = prefs[Keys.LEGACY_USE_TLS] ?: true,
                        ytScreenId = prefs[Keys.LEGACY_YT_SCREEN_ID].orEmpty(),
                        ytLoungeToken = prefs[Keys.LEGACY_YT_LOUNGE_TOKEN].orEmpty(),
                        ytScreenName = prefs[Keys.LEGACY_YT_SCREEN_NAME].orEmpty(),
                        updatedAtMs = 1L
                    )
                )
            }
        }
        SavedTvConfig(
            profiles = profiles,
            lastProfileId = prefs[Keys.LAST_PROFILE_ID].orEmpty(),
            volumeRockerHijack = prefs[Keys.VOLUME_ROCKER_HIJACK] ?: true,
            autoReconnect = prefs[Keys.AUTO_RECONNECT] ?: true,
            adGuardAutoMute = prefs[Keys.AD_GUARD_AUTO_MUTE] ?: true,
            adGuardAutoSkip = prefs[Keys.AD_GUARD_AUTO_SKIP] ?: true
        )
    }

    suspend fun upsertProfile(
        ip: String = "",
        mac: String = "",
        brand: String? = null,
        explicitId: String = "",
        nickname: String? = null,
        model: String? = null,
        clientKey: String? = null,
        useTls: Boolean? = null,
        ytScreenId: String? = null,
        ytLoungeToken: String? = null,
        ytScreenName: String? = null,
        clearYouTube: Boolean = false
    ): Pair<List<SavedTvProfile>, SavedTvProfile> {
        val current = config.first().profiles
        val (updated, saved) = TvProfileCodec.upsertProfile(
            existingList = current,
            ip = ip,
            mac = mac,
            brand = brand,
            explicitId = explicitId,
            nickname = nickname,
            model = model,
            clientKey = clientKey,
            useTls = useTls,
            ytScreenId = ytScreenId,
            ytLoungeToken = ytLoungeToken,
            ytScreenName = ytScreenName,
            clearYouTube = clearYouTube
        )
        context.tvDataStore.edit { prefs ->
            prefs[Keys.PROFILES_JSON] = TvProfileCodec.serialize(updated)
            prefs[Keys.LAST_PROFILE_ID] = saved.id
            // Clean up legacy single-TV keys once migrated
            prefs.remove(Keys.LEGACY_YT_SCREEN_ID)
            prefs.remove(Keys.LEGACY_YT_LOUNGE_TOKEN)
            prefs.remove(Keys.LEGACY_YT_SCREEN_NAME)
        }
        return updated to saved
    }

    suspend fun exportBackupJson(): String {
        val profiles = config.first().profiles
        return JSONObject()
            .put("app", "open-lg-deck")
            .put("version", 1)
            .put("profiles", JSONArray(TvProfileCodec.serialize(profiles)))
            .toString(2)
    }

    suspend fun importBackupJson(rawJson: String): Pair<List<SavedTvProfile>, Int> {
        val current = config.first().profiles
        val (merged, count) = TvProfileCodec.importFromJson(current, rawJson)
        context.tvDataStore.edit { prefs ->
            prefs[Keys.PROFILES_JSON] = TvProfileCodec.serialize(merged)
            merged.firstOrNull()?.let { prefs[Keys.LAST_PROFILE_ID] = it.id }
        }
        return merged to count
    }

    suspend fun saveVolumeRockerHijack(enabled: Boolean) {
        context.tvDataStore.edit { prefs -> prefs[Keys.VOLUME_ROCKER_HIJACK] = enabled }
    }

    suspend fun saveAdGuard(autoMute: Boolean, autoSkip: Boolean) {
        context.tvDataStore.edit { prefs ->
            prefs[Keys.AD_GUARD_AUTO_MUTE] = autoMute
            prefs[Keys.AD_GUARD_AUTO_SKIP] = autoSkip
        }
    }
}
