# 🔬 Zword Reverse-Engineering Lab Notes

> **Goal:** Learn how Android `.apks` split bundles are structured and how LG Smart TV remote apps actually talk to your TV — using **`zword 0.2.4`** (Rust decompiler & binary explorer) — then build a **100% clean-room, zero-bloat** implementation from scratch.
>
> **Rules we followed:** Zero proprietary code copied, zero copyrighted assets reused, zero paywall/billing/ad code touched or bypassed. Everything in this repo is written cleanly against the open LG webOS SSAP + SSDP + Wake-on-LAN specifications.

---

## 1. The Punchline (Before vs. After)

When you crack open a typical "free" TV remote APK (`ControllaLG.ver.4.15.build.50.apks`, 41 MB `base.apk`) with `zword`, the class breakdown is genuinely hilarious:

| Component | Observed in `base.apk` | Needed for an LG TV Remote? |
| --- | ---: | --- |
| `ads_mobile_sdk` | **2,101 classes** | Nope 🗑️ |
| `com.android.billingclient` | **289 classes** | Nope 🗑️ |
| `com.apm.insight` + Crashlytics | **209+ classes** | Nope 🗑️ |
| `com.tiktok.*` + AppLovin + ByteDance + Facebook Ads | **200+ classes** | Nope 🗑️ |
| Native `.so` libraries (`applovin`, `pglarmor`, `tt_ugen`, `gstreamer`, `objectbox`) | **48 `.so` files** | Only GStreamer if you do RTP screen mirroring |
| Actual app code (`com.controlla.lgremoteapp.*`) | **45 classes** | This is the whole app! |
| Open-source `com.connectsdk.*` (LG ConnectSDK) | **21+ classes** | Standard LG webOS SSAP + SSDP! |

And look at `AndroidManifest.xml`: **17 permissions** requested (including `ACCESS_ADSERVICES_AD_ID`, `ACCESS_ADSERVICES_ATTRIBUTION`, `READ_BASIC_PHONE_STATE`, `CAMERA`, `RECORD_AUDIO`, `WRITE_EXTERNAL_STORAGE`, `WRITE_SETTINGS`, `DUMP`), whereas a clean-room LG Wi-Fi remote needs **4 permissions** (`INTERNET`, `ACCESS_WIFI_STATE`, `CHANGE_WIFI_MULTICAST_STATE`, and optional `VIBRATE`).

---

## 2. Step-by-Step `zword 0.2.4` Walkthrough

Here is the exact workflow we ran in WSL so you can repeat it on any open-source or personal APK you want to study:

### Step A — Install `zword` in WSL (Linux x86-64)

```bash
TAG="v0.2.4"
ARCHIVE="zword-${TAG}-x86_64-unknown-linux-gnu.tar.gz"
BASE="https://github.com/sai2fast/zword/releases/download/${TAG}"
curl -fL -o "$ARCHIVE" "${BASE}/${ARCHIVE}"
curl -fL -o SHA256SUMS "${BASE}/SHA256SUMS"
grep "  ${ARCHIVE}$" SHA256SUMS | sha256sum -c -
tar -xzf "$ARCHIVE" -C ~/.local/opt/zword
ln -sfn ~/.local/opt/zword/zword-${TAG}-x86_64-unknown-linux-gnu/zword ~/.local/bin/zword
ln -sfn ~/.local/opt/zword/zword-${TAG}-x86_64-unknown-linux-gnu/zword-mcp ~/.local/bin/zword-mcp
```

### Step B — Unpack `.apks` split bundle & materialize DEX inside `zword`

An `.apks` file is just a ZIP container holding `base.apk` plus split density/ABI APKs (`split_config.xxhdpi.apk`).

```bash
# 1. Extract base.apk into a scratch folder
python3 -c "import zipfile; zipfile.ZipFile('ControllaLG.ver.4.15.build.50.apks').extract('base.apk', '.')"

# 2. Import base.apk into a local content-addressed zword store (.zword/)
zword import base.apk

# 3. Materialize classes.dex (entry 117), classes2.dex (118), classes3.dex (119)
zword materialize base.apk 117
zword materialize base.apk 118
zword materialize base.apk 119
```

`zword materialize` records exact ZIP header offsets and SHA-256 digests:
- `classes.dex` → SHA-256 `f7d00e12f6ee8fed774b63aa46baad001ff483f7eb7e177f51e7c37cbcd568e9` (3,932,868 bytes, 3,060 classes, 30,796 method IDs)

### Step C — Inspect & decompile a Dalvik method with exact byte evidence

Let's inspect the open-source `Lcom/connectsdk/service/WebOSTVService;` class (`class_index = 1140`) and decompile `discoveryFilter()` (`method_index = 9466`):

```bash
DEX1_BID="f7d00e12f6ee8fed774b63aa46baad001ff483f7eb7e177f51e7c37cbcd568e9"
zword import ".zword/objects/${DEX1_BID}"

# List methods in WebOSTVService
zword dex-class-methods "$DEX1_BID" 1140 --limit 32

# Decompile discoveryFilter() (method_index 9466)
zword dex-decompile "$DEX1_BID" 1140 9466

# Read byte-backed Dalvik pseudocode using the returned artifact_id
zword dex-read-decompilation "$DEX1_BID" 1140 9466 \
  c807f23dd3a96ea21c2aeed6ca4c8c2f0262b04887a7d19ec7102a877b8726bd
```

**Observed output from `zword 0.2.4`** (`status: "complete"`, `code_item_offset: 1215244`, 10 code units):

| File Offset | Raw Bytes | Dalvik Mnemonic | Decompiled Pseudocode |
| --- | --- | --- | --- |
| `1215260` | `2200770c` | `new-instance` | `v0 = new_uninitialized_instance(type@3191("Lez0;"));` |
| `1215264` | `1a01bd63` | `const-string` | `v1 = const_string(string@25533("webOS TV"));` |
| `1215268` | `1a021363` | `const-string` | `v2 = const_string(string@25363("urn:lge-com:service:webos-second-screen:1"));` |
| `1215272` | `703008361002` | `invoke-direct` | `invoke-direct Lez0;.<init>(v0, v1, v2);` |
| `1215278` | `1100` | `return-object` | `return_object(v0);` |

Boom 💥 — in 5 instructions, with byte-level proof, we confirmed how LG webOS TV discovery works: standard **SSDP M-SEARCH** for `ST: urn:lge-com:service:webos-second-screen:1`.

---

## 3. Protocol Surface Mapped (LG webOS SSAP)

Every single remote control feature maps cleanly onto standard LG webOS **SSAP** (Second Screen Application Protocol) over `ws://<TV_IP>:3000` (older webOS) or `wss://<TV_IP>:3001` (webOS 5+/6+/22+/23+/24+ with self-signed TLS):

| Feature Group | SSAP URI / Transport | Implemented in OpenLG Deck? |
| --- | --- | --- |
| **Discovery** | UDP Multicast `239.255.255.250:1900` (`urn:lge-com:service:webos-second-screen:1`) | ✅ Android + Web Bridge |
| **Pairing** | `register` handshake (`PROMPT` or `PIN` + `ssap://pairing/setPin`) | ✅ Android + Web Bridge |
| **Wake-on-LAN** | UDP broadcast port 9 (`6x 0xFF` + `16x MAC`) | ✅ Android + Web Bridge |
| **Power** | `ssap://system/turnOff`, `ssap://com.webos.service.tvpower/power/getPowerState` | ✅ Android + Web Bridge |
| **OLED Screen Off** *(Extension!)* | `ssap://com.webos.service.tvpower/power/turnOffScreen` / `turnOnScreen` | ✅ Android + Web Bridge |
| **Audio** | `ssap://audio/getVolume`, `setVolume`, `volumeUp`, `volumeDown`, `getMute`, `setMute` | ✅ Android + Web Bridge |
| **Channels** | `ssap://tv/channelUp`, `channelDown`, `getChannelList`, `openChannel` | ✅ Android + Web Bridge |
| **Inputs (HDMI)** | `ssap://tv/getExternalInputList`, `ssap://tv/switchInput` | ✅ Android + Web Bridge |
| **App Launcher** | `ssap://com.webos.applicationManager/listLaunchPoints`, `ssap://system.launcher/launch` | ✅ Android + Web Bridge |
| **Media Transport** | `ssap://media.controls/play`, `pause`, `stop`, `rewind`, `fastForward` | ✅ Android + Web Bridge |
| **Remote Keyboard** | `ssap://com.webos.service.ime/registerRemoteKeyboard`, `insertText`, `deleteCharacters`, `sendEnterKey` | ✅ Android + Web Bridge |
| **Trackpad & Buttons** | `ssap://com.webos.service.networkinput/getPointerInputSocket` (`move`, `click`, `scroll`, `button`) | ✅ Android + Web Bridge |
| **TV Toasts** *(Extension!)* | `ssap://system.notifications/createToast` | ✅ Android + Web Bridge |
| **Multi-Step Macros** *(Extension!)* | Composed async runner (e.g., *Movie Night*, *Night Mode*, *Game Mode*) | ✅ Android + Web Bridge |

---

## 4. Ideas to Extend Next 🚀

Want to push this even further for fun? Here are the tastiest next experiments:

1. **Physical Phone Volume Rocker Hijack** — Map your Android hardware volume buttons to `ssap://audio/volumeUp` / `volumeDown` while the app is open (or via foreground MediaSession!).
2. **Android Quick Settings Tile & Home Screen Widget** — One swipe down from the notification shade to toggle Mute, OLED Screen Off, or *Movie Night* without opening the app.
3. **OLED Burn-In Saver Mode** — Auto-dim / turn off panel when Spotify or YouTube Music is the foreground webOS app (`ssap://com.webos.applicationManager/getForegroundAppInfo`).
4. **LAN Multi-TV Party Mode** — Broadcast a toast (`"PIZZA IS HERE 🍕"`) or pause *every* LG TV in the house at once.
5. **Home Assistant / MQTT / Stream Deck Webhook** — The `web-bridge/` already exposes clean REST endpoints (`POST /api/macro`, `POST /api/toast`, `POST /api/button`), so wiring a Stream Deck or cron job takes 3 lines of `curl`.
6. **Hardware IR Blaster Fallback** — For ancient pre-webOS LG TVs on phones that still ship an IR LED (`ConsumerIrManager` NEC protocol `0x20DF`).
