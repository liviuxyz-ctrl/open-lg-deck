---
name: openlg-tv
description: Control and inspect your LG webOS Smart TV over local Wi-Fi using the OpenLG Deck MCP server (`openlg-mcp`) or local LAN bridge REST API. Use when the user asks to control their TV, check what channel/app/show is on, change volume/mute/audio output, launch YouTube/Netflix/apps, switch HDMI inputs, turn off the OLED panel, beam a toast message or URL to the TV, run living-room macros, or wake the TV via Wake-on-LAN.
license: MIT
---

# OpenLG TV Control Skill

Use this skill whenever the user wants to inspect or control their LG webOS Smart TV.

## Preferred path: `openlg-mcp` MCP tools

If the `openlg-tv` MCP server is connected, call its tools directly:

| User intent | MCP tool | Example arguments |
| --- | --- | --- |
| "What's on my TV / what channel / model / MAC?" | `tv_telemetry` | `{}` |
| "Turn volume to 15 / mute / unmute" | `tv_volume` | `{"action":"set","volume":15}` or `{"action":"mute"}` |
| "Switch to HDMI ARC / TV speakers / Bluetooth" | `tv_audio_output` | `{"output":"external_arc"}` |
| "Put on channel 89 / search Digi / what show is on?" | `tv_channel` | `{"action":"open","query":"89"}` or `{"action":"search","query":"Digi"}` |
| "Open YouTube / Netflix / Disney+" | `tv_apps` | `{"action":"launch","app":"youtube"}` |
| "Switch to HDMI 2 / PS5" | `tv_inputs` | `{"action":"switch","inputId":"HDMI_2"}` |
| "Turn off the OLED screen (keep music on)" | `tv_power` | `{"action":"screen_off"}` |
| "Turn off the TV" | `tv_power` | `{"action":"turn_off"}` |
| "Wake up the TV" | `tv_wake` | `{}` (uses saved MAC automatically) |
| "Send a message / toast to the TV screen" | `tv_toast` | `{"message":"Dinner is ready! 🍕"}` |
| "Pop an interactive dialog on the TV" | `tv_alert` | `{"title":"Dinner","message":"Pause movie?","buttons":["Yes","No"]}` |
| "Play this YouTube video/search natively on TV" | `tv_youtube` | `{"query":"https://youtu.be/dQw4w9WgXcQ"}` |
| "What YouTube video/timestamp is playing, seek, skip ad, or queue?" | `tv_youtube_live` | `{"action":"status"}` · `{"action":"seek","seconds":120}` · `{"action":"queueVideo","query":"..."}` |
| "What shows are coming up on this channel (EPG)?" | `tv_epg` | `{}` |
| "List hidden/system webOS apps" | `tv_system_apps` | `{"query":"settings"}` |
| "Change TV picture mode / backlight" | `tv_settings` | `{"action":"set","category":"picture","settings":{"pictureMode":"cinema"}}` |
| "Open this link on my TV" | `tv_open_url` | `{"url":"https://..."}` |
| "Run Movie Night / Night Mode / Panic Mute" | `tv_macro` | `{"action":"run","id":"movie-night"}` |
| "Press Home / Back / OK / Up / Down" | `tv_button` | `{"name":"HOME"}` |
| "Pause / Play / Rewind" | `tv_media` | `{"action":"pause"}` |
| "Type text into TV search box" | `tv_type` | `{"text":"lofi beats","enter":true}` |

## Fallback path: Local LAN Bridge REST API (`http://127.0.0.1:4173`)

If MCP tools are not loaded in the current session, use the running `open-lg-deck` bridge (`http://127.0.0.1:4173`) or run `openlg-mcp` directly:

```bash
# Live full telemetry (model, 3x MACs, volume, channel, EPG, services)
curl -s http://127.0.0.1:4173/api/expert/telemetry

# Beam a toast onto the TV
curl -s -X POST http://127.0.0.1:4173/api/toast -H "Content-Type: application/json" -d '{"message":"Hello from AI 🤖"}'

# Launch an app or switch HDMI
curl -s -X POST http://127.0.0.1:4173/api/apps/launch -H "Content-Type: application/json" -d '{"id":"youtube.leanback.v4"}'
curl -s -X POST http://127.0.0.1:4173/api/inputs/switch -H "Content-Type: application/json" -d '{"inputId":"HDMI_2"}'

# Zap to a channel
curl -s -X POST http://127.0.0.1:4173/api/channel -H "Content-Type: application/json" -d '{"channelNumber":"89"}'
```

## Safety & Etiquette
- Never power off the TV (`tv_power turn_off`) unless the user explicitly asked to turn it off.
- When launching apps, prefer fuzzy matching via `tv_apps {"action":"launch","app":"<name>"}` so you don't guess wrong webOS package IDs.
- Saved TV profiles (IP, TLS port, `client-key`, room nickname, and Wi-Fi/Wired MACs) live in `<repo>/web-bridge/data/paired-tvs.json` (gitignored, local LAN only).
