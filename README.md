<p align="center">
  <img src="docs/hero-banner.svg" width="900" alt="OpenLG Deck — Clean-room LG webOS remote for Android, Browser, and AI Agents">
</p>

<h1 align="center">OpenLG Deck</h1>

<p align="center"><strong>Your 2.0 MB, zero-bloat, clean-room LG webOS TV command center — for Android, any Browser on Wi-Fi, and AI Agents (MCP).</strong></p>

<p align="center">
  <img src="docs/tech-stack.svg" width="560" alt="Built with Kotlin Jetpack Compose, Node 22 Web Bridge, LG webOS SSAP, and Zword Lab">
</p>

<p align="center">
  <strong>Control</strong> · Full D-pad, media transport, live volume slider, audio output switcher, 234-channel zapper, HDMI inputs, and proxied app launcher.<br>
  <strong>YouTube Live + Ad Guard</strong> · Live video title, 1-second scrubber, Up Next TV queue, <strong>Auto-Mute Ads</strong> &amp; <strong>Auto-Skip Skippable Ads</strong> on both Android &amp; Browser.<br>
  <strong>Multi-Home Ready</strong> · MAC-keyed TV profiles + per-TV YouTube Lounge isolation (zero collisions even if two homes share <code>192.168.100.x</code>).<br>
  <strong>Glide, Automate &amp; Learn</strong> · Pointer-Lock laptop mouse, WebRTC screen mirror, OLED screen-off, Bluetooth HID fallback, 21-tool MCP server, and byte-backed <code>zword 0.2.4</code> RE lab.
</p>

<p align="center">
  <a href="https://github.com/liviuxyz-ctrl/open-lg-deck/releases">Download APK (2.0 MB)</a> ·
  <a href="#quick-start">Quick Start</a> ·
  <a href="#why-we-built-this">Why this exists</a> ·
  <a href="#how-it-works">Architecture</a> ·
  <a href="docs/REVERSE_ENGINEERING.md">Zword RE Lab</a> ·
  <a href="#privacy-and-permissions">Privacy</a>
</p>

---

## Live Screenshots

<p align="center">
  <a href="docs/screenshot-console.png"><img src="docs/screenshot-console.png" width="420" alt="OpenLG Deck Air-Mouse Hardware Console"></a>
  <a href="docs/screenshot-youtube.png"><img src="docs/screenshot-youtube.png" width="420" alt="OpenLG Deck YouTube Live tab with live scrubber, Ad Guard, and Up Next TV Queue"></a><br>
  <a href="docs/screenshot-apps.png"><img src="docs/screenshot-apps.png" width="420" alt="OpenLG Deck Apps and HDMI Inputs tab with 19 proxied LG TV app icons"></a>
  <a href="docs/screenshot-expert.png"><img src="docs/screenshot-expert.png" width="420" alt="OpenLG Deck Expert Telemetry and 234-Channel Zapper with HD dedupe, category pills, and live EPG"></a><br>
  <em>Top: Air-Mouse Hardware Console · YouTube Live (Scrubber, Ad Guard &amp; Up Next Queue)<br>Bottom: 19 Real Proxied LG App Icons · Expert Telemetry, HD-Deduped Channel Zapper &amp; Live EPG</em>
</p>

---

## Quick start

### Option A — Native Android APK (`2.0 MB` Release · Kotlin + Jetpack Compose)

Full feature parity with the Browser Deck — runs **100% directly on your phone over Wi-Fi** (zero middleman PC/server required):

1. Download **`OpenLGDeck-v0.2.1-release-signed.apk` (`2.0 MB`, R8-shrunk, `v2+v3` signed, custom Adaptive Icon + Material You monochrome)** from [Releases](https://github.com/liviuxyz-ctrl/open-lg-deck/releases) (or build from [android/](android/) with `./gradlew assembleRelease`).
2. Connect your phone to the same Wi-Fi as your LG TV, tap **Scan** (or enter the TV IP), pick **Prompt** or **8-Digit PIN**, and keep **WSS :3001** enabled for 2021+ LG TVs.
3. Pair once — your TV profile is saved **by hardware MAC** in DataStore with its own room label, `client-key`, and optional YouTube TV Link Code.
4. Highlights on Android `v0.2.1`:
   - **Redesigned Zero-Emoji Hardware Console UI:** Pure vector iconography, machined-graphite surfaces, tactile keycaps, and `ModalBottomSheet` drawers across 5 tabs: `Remote` · `Touch` (2D Magic Air-Mouse + live TV IME keyboard + Bluetooth HID fallback) · `YouTube Live` (scrubber, Up Next queue, Ad Guard Auto-Mute &amp; Auto-Skip) · `Expert &amp; Channels` (234-channel zapper, HD dedupe, `Hide 18+`, live EPG + Wikidata IMDb `tt...` poster/synopsis, live picture/sound sliders) · `More` (Apps, HDMI, Macros, OLED Sleep Timer, Toasts &amp; Interactive Dialogs).
   - **Physical Volume Rocker Hijack:** Your phone's hardware volume buttons steer TV volume directly while the app is open.
   - **Multi-Home Smart Auto-Reconnect:** Traveling between homes? Startup SSDP scan verifies the TV's real hardware MAC and only reconnects the YouTube Lounge link belonging to the TV actually on your current Wi-Fi.

### Option B — Browser Hardware Console + Node 22 LAN Bridge (Real Laptop Mouse!)

Zero npm runtime dependencies — pure Node 22 built-ins (`node:http`, `node:tls`, `node:dgram`, `node:crypto`):

```bash
cd web-bridge
npm test          # 12/12 automated tests (protocol, PIN pairing, multi-home MAC store, YouTube Lounge, Ad Guard, Mock TV)
npm start         # smart multi-home auto-reconnect + serves Hardware Console UI on http://0.0.0.0:4173

# No LG TV handy? Try instant offline simulator mode:
npm run demo      # starts Mock LG OLED C4 + LAN Bridge on http://127.0.0.1:4173
```

Open `http://127.0.0.1:4173` on your laptop (or `http://<YOUR_PC_IP>:4173` on any phone/tablet on your Wi-Fi):
- **Pointer-Lock Air-Mouse:** Click **Capture Mouse** to lock your real laptop mouse to the LG Magic Cursor (**Left Click** = Select, **Right Click** = Back, **Middle Click** = Home, **Wheel** = Scroll, **Esc** = Release).
- **Keyboard Remote Mode:** Control the TV with `Arrow Keys`, `Enter`, `Backspace`, `Space` (Play/Pause), `+/-`, `M` (Mute), and `O` (OLED Screen Off).
- **1-Click LAN Screen Mirror (`/screen`):** Stream your laptop screen to the LG TV browser at 30–60fps over local WebRTC P2P.

### Option C — Control Your TV From Any AI Agent (21-Tool MCP Server + Skill)

`mcp-server/` ships a zero-dependency **Model Context Protocol (MCP)** server (`openlg-mcp`, **21 tools**) plus the [openlg-tv Agent Skill](skills/openlg-tv/SKILL.md) — auto-reading your MAC-keyed TV profiles from `web-bridge/data/paired-tvs.json` (target any TV by room nickname, MAC, or IP). Ask your AI agent *"Switch to PRO TV HD"*, *"What movie is on HBO HD and how many minutes are left?"*, *"What YouTube video is up next?"*, *"Skip the ad"*, *"Pop a dinner dialog on screen"*, or *"Turn off the OLED panel while Spotify plays"*.

```bash
claude mcp add openlg-tv -- node /path/to/open-lg-deck/mcp-server/server.mjs
```

<details>
<summary>All 21 MCP tools exposed by <code>openlg-mcp</code></summary>

| Category | Tools |
| --- | --- |
| **Discovery &amp; Wake** | `tv_discover` · `tv_wake` (Wake-on-LAN) |
| **Live Telemetry &amp; EPG** | `tv_telemetry` (model, serial, 3× MACs, volume, channel, EPG, services) · `tv_epg` (live now + `remainingMin` + DVB RF signal) · `tv_system_apps` (all 122+ hidden/system apps via `listApps`) |
| **Power &amp; Settings** | `tv_power` (`turn_off`, `screen_off`, `screen_on`, `state`) · `tv_settings` (Backlight, Brightness, Contrast, Color, Energy Saving, Sound Mode) |
| **Audio &amp; Channels** | `tv_volume` · `tv_audio_output` · `tv_channel` (`current`, `up`, `down`, `search`, `open`) |
| **Apps, YouTube &amp; HDMI** | `tv_apps` (fuzzy match launch/close) · `tv_youtube` (native launch/search) · `tv_youtube_live` (live title, timestamp, Up Next TV queue, playback speed, seek, skip-ad, `queueVideo`, `removeVideo`) · `tv_inputs` · `tv_open_url` |
| **Input &amp; Media** | `tv_button` · `tv_media` · `tv_type` |
| **Notifications &amp; Routines** | `tv_toast` (optional base64 PNG icon) · `tv_alert` (interactive modal dialog with remote buttons) · `tv_macro` |

</details>

See [mcp-server/README.md](mcp-server/README.md) for Antigravity, Cursor, and Codex setup.

---

## Why we built this

We inspected a popular "free" LG remote APK (`ControllaLG.ver.4.15.build.50.apks`, 41 MB `base.apk`) with [`zword 0.2.4`](docs/REVERSE_ENGINEERING.md) to learn how Android TV remotes talk to LG TVs. Inside: **45 app classes buried under 2,700+ classes of ad, billing, and telemetry SDKs** — all wrapping LG's open-source `ConnectSDK` and standard webOS SSAP WebSockets.

So we built **OpenLG Deck** clean-room from scratch — smaller, faster, multi-home aware, and packed with power-user tools the bloated store apps don't even offer:

| Metric / Feature | Typical "Free" Store Remote | OpenLG Deck (`v0.2.1`) |
| --- | --- | --- |
| **Release APK Size** | **40–80+ MB** | **2.0 MB** (R8-optimized, zero bloat, adaptive icon) |
| **Ad / Tracking SDKs** | AppLovin, ByteDance, Facebook Ads, TikTok, Crashlytics, APM | **0** |
| **Android Permissions** | **17** (Ad ID, Phone State, Camera, Mic, Write Settings…) | **4 core** (+ 1 optional `BLUETOOTH_CONNECT` with `neverForLocation`) |
| **Multi-Home MAC Profiles** | Overwrites on same subnet/IP | **Yes** — keyed by hardware MAC + per-TV YouTube Lounge isolation (Android + Node Bridge) |
| **Browser / Laptop Remote + Mouse** | No | **Yes** (Pointer-Lock Air-Mouse, Keyboard Mode, 1-click LAN WebRTC Screen Mirror) |
| **YouTube Live + Ad Guard** | No | **Yes** (Live scrubber, Up Next TV queue, playback speed, Auto-Mute Ads &amp; Auto-Skip Skippable Ads) |
| **Audio Output Switcher** | Buried in TV menus | **One-tap** (`TV Speaker` / `HDMI ARC` / `Optical` / `Bluetooth`) |
| **Physical Volume Rocker Hijack** | No | **Yes** (Android hardware volume keys steer TV volume directly) |
| **Bluetooth HID Fallback** | No | **Yes** (Control *any* TV/PC/Fire Stick without Wi-Fi via `BluetoothHidDevice`) |
| **OLED Screen-Off &amp; Sleep Timer** | No | **Yes** (`turnOffScreen` + 15/30/60m timer) |
| **Expert Telemetry, EPG &amp; Channels** | No | **Yes** (3× MACs, live SSE feed, LIVE EPG + exact Wikidata IMDb `tt...` links, HD dedupe, `Hide 18+`, category pills, 122+ system apps, live Picture/Sound sliders) |
| **AI Agent Control (MCP + Skill)** | No | **Yes** (21-tool zero-dependency `openlg-mcp` + `openlg-tv` skill) |
| **Offline Simulator &amp; Automated Tests** | No | **Yes** (Mock LG OLED C4 + **18 automated tests**: 12 bridge, 1 MCP, 5 Android JVM) |
| **Paywall / Subscription** | Weekly trial nag screens | **MIT Open Source. Free forever.** |

---

## Multi-Home Architecture (Why MAC-Keyed Matters)

Most home routers (especially ISP routers) hand out the exact same LAN IP range (`192.168.100.x` or `192.168.1.x`) in different houses. OpenLG Deck solves all three multi-home pitfalls automatically across **both** the Node bridge ([tv-store.mjs](web-bridge/src/protocol/tv-store.mjs)) and Android ([TvStore.kt](android/app/src/main/java/dev/openlg/deck/data/TvStore.kt)):

1. **No IP Collisions:** Saved TVs are keyed by **normalized hardware MAC** (`AA:BB:CC:11:22:33`), not IP. Two homes sharing `192.168.1.42` stay completely separate — and if DHCP moves your TV to a new IP, it updates in place without losing your `client-key` or room name.
2. **Smart LAN Auto-Reconnect:** On startup, SSDP discovery prioritizes whichever saved TV is alive on your current Wi-Fi, then verifies its real hardware MAC before connecting.
3. **Zero Remote YouTube Accidents:** Because YouTube Lounge runs over the internet (`youtube.com`), each YouTube TV Link token is bound **strictly inside its parent LG TV profile**. OpenLG Deck **only** auto-connects the YouTube session belonging to the LG TV reachable on your current Wi-Fi — so opening the app in another city will never pause whoever is watching TV back home.

---

<a name="architecture"></a>

## How it works

[![OpenLG Deck architecture showing Android app, Browser PWA, Node 22 LAN Bridge, and LG webOS TV](docs/architecture.svg)](docs/architecture.svg)

**Option A (Android)** talks directly to your LG TV over local Wi-Fi — no PC needed. **Option B (Browser Deck)** talks through the lightweight **Node 22 LAN Bridge** (`web-bridge/`), because browsers cannot send raw UDP SSDP/WoL packets or trust LG's self-signed `wss://:3001` certificates directly.

### Wi-Fi vs. Bluetooth vs. IR — what does a phone actually use?

| Transport | What it can do | Used by OpenLG Deck? |
| --- | --- | --- |
| **Wi-Fi LAN (SSAP + SSDP + WoL)** | Full two-way superpowers: live volume slider, installed apps, HDMI switcher, real keyboard, Magic Air-Mouse, OLED screen-off, EPG, picture/sound settings, toasts, alerts, and macros | **Yes — Primary engine** (Android &amp; Browser) |
| **YouTube Lounge (12-Digit TV Code)** | Live video title, channel, 1-second scrubber, exact seek, Up Next TV queue, playback speed, Skip Ad &amp; Ad Guard Auto-Mute | **Yes — Built-in** (Android &amp; Browser) |
| **Bluetooth HID (`BluetoothHidDevice`)** | One-way virtual mouse + scroll + 6KRO keyboard + media keys (works with no Wi-Fi, or on non-LG TVs/PCs/Fire Sticks) | **Yes — Built-in Android fallback** ([BluetoothHidRemote.kt](android/app/src/main/java/dev/openlg/deck/protocol/BluetoothHidRemote.kt)) |
| **IR Blaster (`ConsumerIrManager`)** | Classic infrared pulses (`0x20DF` NEC) — for ancient pre-webOS TVs on phones with an IR LED | **Planned extension** |

<details>
<summary>Trace SSDP discovery, SSAP pairing, commands, and the Pointer Input Socket</summary>

[![LG webOS protocol sequence from SSDP M-SEARCH to SSAP registration and pointer input](docs/protocol-flow.svg)](docs/protocol-flow.svg)

1. **Discover:** Multicast an SSDP `M-SEARCH` for `urn:lge-com:service:webos-second-screen:1`. Every awake LG webOS TV responds with its IP and device description XML URL.
2. **Wake (if asleep):** Broadcast a 102-byte Wake-on-LAN magic packet (`6× 0xFF` + `16× MAC`) on UDP port `9`.
3. **Register:** Open a WebSocket to `ws://<ip>:3000` (or `wss://<ip>:3001` on newer webOS) and send a `register` payload with the capability manifest + stored `client-key`.
4. **Control &amp; Subscribe:** Send `request` messages to `ssap://...` URIs and `subscribe` to live volume, foreground app, channel, and power push notifications.
5. **Pointer &amp; Buttons:** Request `ssap://com.webos.service.networkinput/getPointerInputSocket`, open the returned secondary WebSocket (with RFC 6455 ping keepalive + auto-reconnect), and stream newline-delimited frames (`type:move`, `type:click`, `type:scroll`, `type:button`).

</details>

### Explore the code

| Question | Web Bridge (Node 22 + Browser UI) | Native Android (Kotlin + Compose) |
| --- | --- | --- |
| SSDP discovery &amp; Wake-on-LAN | [ssdp.mjs](web-bridge/src/protocol/ssdp.mjs) · [wol.mjs](web-bridge/src/protocol/wol.mjs) | [SsdpDiscovery.kt](android/app/src/main/java/dev/openlg/deck/protocol/SsdpDiscovery.kt) · [WakeOnLan.kt](android/app/src/main/java/dev/openlg/deck/protocol/WakeOnLan.kt) |
| SSAP + Pointer Input Socket | [webos-client.mjs](web-bridge/src/protocol/webos-client.mjs) · [ws-lite.mjs](web-bridge/src/protocol/ws-lite.mjs) | [WebOsClient.kt](android/app/src/main/java/dev/openlg/deck/protocol/WebOsClient.kt) |
| Multi-home MAC profile store | [tv-store.mjs](web-bridge/src/protocol/tv-store.mjs) | [TvStore.kt](android/app/src/main/java/dev/openlg/deck/data/TvStore.kt) |
| YouTube Live Lounge + Ad Guard | [yt-lounge.mjs](web-bridge/src/protocol/yt-lounge.mjs) · [ad-guard.mjs](web-bridge/src/protocol/ad-guard.mjs) | [YouTubeLoungeClient.kt](android/app/src/main/java/dev/openlg/deck/protocol/YouTubeLoungeClient.kt) |
| EPG + Wikidata IMDb + Channels | [server.mjs](web-bridge/src/server.mjs) | [ChannelEpgHelper.kt](android/app/src/main/java/dev/openlg/deck/protocol/ChannelEpgHelper.kt) |
| Multi-step Macros &amp; Simulator | [macros.mjs](web-bridge/src/protocol/macros.mjs) · [mock-lg-tv.mjs](web-bridge/src/sim/mock-lg-tv.mjs) | [MacroEngine.kt](android/app/src/main/java/dev/openlg/deck/protocol/MacroEngine.kt) |
| Hardware Console UI | [index.html](web-bridge/public/index.html) · [styles.css](web-bridge/public/styles.css) · [app.js](web-bridge/public/app.js) · [screen.html](web-bridge/public/screen.html) | [RemoteScreen.kt](android/app/src/main/java/dev/openlg/deck/ui/RemoteScreen.kt) · [YouTubeLiveTab.kt](android/app/src/main/java/dev/openlg/deck/ui/YouTubeLiveTab.kt) · [ExpertChannelsTab.kt](android/app/src/main/java/dev/openlg/deck/ui/ExpertChannelsTab.kt) · [ConsolePrimitives.kt](android/app/src/main/java/dev/openlg/deck/ui/ConsolePrimitives.kt) · [RemoteViewModel.kt](android/app/src/main/java/dev/openlg/deck/ui/RemoteViewModel.kt) |
| Bluetooth HID fallback | — | [BluetoothHidRemote.kt](android/app/src/main/java/dev/openlg/deck/protocol/BluetoothHidRemote.kt) |
| AI MCP server &amp; Agent Skill | [mcp-server/server.mjs](mcp-server/server.mjs) · [skills/openlg-tv/SKILL.md](skills/openlg-tv/SKILL.md) | — |
| Automated tests (18 total) | [protocol.test.mjs](web-bridge/test/protocol.test.mjs) · [bridge.test.mjs](web-bridge/test/bridge.test.mjs) · [tv-store.test.mjs](web-bridge/test/tv-store.test.mjs) · [yt-lounge.test.mjs](web-bridge/test/yt-lounge.test.mjs) · [mcp.test.mjs](mcp-server/test/mcp.test.mjs) | [OpenLgProtocolTest.kt](android/app/src/test/java/dev/openlg/deck/protocol/OpenLgProtocolTest.kt) · [build-apk.yml](.github/workflows/build-apk.yml) |
| `zword 0.2.4` RE Lab Notes | [docs/REVERSE_ENGINEERING.md](docs/REVERSE_ENGINEERING.md) | — |

---

## REST API &amp; Live SSE (for curl, Stream Deck &amp; Home Automation)

When `web-bridge` is running on `http://127.0.0.1:4173`, you can script or stream live events anywhere on your LAN:

```bash
# Play a YouTube video natively in the TV YouTube app ▶
curl -X POST http://127.0.0.1:4173/api/youtube \
  -H "Content-Type: application/json" \
  -d '{"query":"https://youtu.be/dQw4w9WgXcQ"}'

# Inspect live YouTube playback, Up Next TV queue, speed & Ad Guard state
curl -s http://127.0.0.1:4173/api/yt-lounge/state

# Pop an interactive modal dialog onto the TV screen
curl -X POST http://127.0.0.1:4173/api/alert \
  -H "Content-Type: application/json" \
  -d '{"title":"Dinner","message":"Pizza arrived — pause the boss fight? 🍕","buttons":["Yes","5 more mins"]}'

# Pull full live telemetry (model, serial, 3x MACs, EPG, channel count, SSAP services)
curl -s http://127.0.0.1:4173/api/expert/telemetry

# Stream live volume/channel/app/YouTube updates via a single shared SSE stream
curl -N http://127.0.0.1:4173/api/events

# Fire Movie Night macro or turn off ONLY the OLED panel while audio keeps playing
curl -X POST http://127.0.0.1:4173/api/macros/movie-night/run
curl -X POST http://127.0.0.1:4173/api/power/screen -H "Content-Type: application/json" -d '{"on":false}'
```

---

## Privacy and permissions

All TV control stays strictly on your local network. External calls happen **only** when you explicitly use optional features: YouTube TV Link Code (`youtube.com/api/lounge` &amp; `oembed`) or EPG movie lookup (public Wikipedia / Wikidata REST API). Zero analytics, zero crash reporters, zero ad SDKs.

<details>
<summary>Android permissions declared in AndroidManifest.xml (4 core + 1 optional)</summary>

| Permission | Why it is needed |
| --- | --- |
| `android.permission.INTERNET` | Connect to your LG TV's local WebSocket (`:3000` / `:3001`), send UDP WoL/SSDP packets, and optional YouTube Lounge / EPG lookup |
| `android.permission.ACCESS_WIFI_STATE` | Verify Wi-Fi is active and compute broadcast address for Wake-on-LAN |
| `android.permission.CHANGE_WIFI_MULTICAST_STATE` | Hold a `WifiManager.MulticastLock` briefly during SSDP TV discovery |
| `android.permission.VIBRATE` | Optional crisp tactile haptics when pressing remote buttons |
| `android.permission.BLUETOOTH_CONNECT` *(optional, `neverForLocation`)* | Only used if you enable the built-in Bluetooth HID mouse/keyboard fallback |

</details>

---

## License &amp; Legal

Clean-room educational implementation licensed under **MIT**. Not affiliated with, endorsed by, or sponsored by LG Electronics or Controlla. All protocol interactions use documented local-network standards (SSDP, Wake-on-LAN, Bluetooth HID, and LG webOS SSAP).
