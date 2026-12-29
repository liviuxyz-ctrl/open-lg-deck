#!/usr/bin/env node
// 🤖 OpenLG Deck MCP Server (Zero-Dependency Stdio JSON-RPC 2.0)
// Lets ANY MCP-capable AI agent (Claude Code, Antigravity, Cursor, Codex, OpenCode)
// inspect live telemetry (channel, EPG show, 234-channel tuner, MACs, volume, foreground app)
// AND control your LG webOS TV directly over LAN! 📺⚡

import fs from 'node:fs/promises';
import path from 'node:path';
import readline from 'node:readline';
import { fileURLToPath } from 'node:url';
import { WebOsClient } from '../web-bridge/src/protocol/webos-client.mjs';
import { discoverLgTvs } from '../web-bridge/src/protocol/ssdp.mjs';
import { sendWakeOnLan } from '../web-bridge/src/protocol/wol.mjs';
import { BUILTIN_MACROS, runMacro } from '../web-bridge/src/protocol/macros.mjs';
import { loadTvProfiles, findProfile, listProfilesSorted } from '../web-bridge/src/protocol/tv-store.mjs';

const __dirname = path.dirname(fileURLToPath(import.meta.url));
function getStorePath() {
  return process.env.OPENLG_STORE_PATH || path.resolve(__dirname, '../web-bridge/data/paired-tvs.json');
}
function getMacrosPath() {
  return path.join(path.dirname(getStorePath()), 'custom-macros.json');
}

let activeClient = null;
let activeTv = null;

async function loadSavedTvs() {
  return loadTvProfiles(getStorePath());
}

async function loadAllMacros() {
  try {
    const custom = JSON.parse(await fs.readFile(getMacrosPath(), 'utf8'));
    if (Array.isArray(custom)) {
      const ids = new Set(BUILTIN_MACROS.map((m) => m.id));
      return [...BUILTIN_MACROS, ...custom.filter((m) => m?.id && !ids.has(m.id))];
    }
  } catch {
    // built-ins only
  }
  return [...BUILTIN_MACROS];
}

async function resolveTarget(override = {}) {
  const saved = await loadSavedTvs();
  const entries = listProfilesSorted(saved);

  // Explicit env OPENLG_TV_HOST wins when no per-call host override is given
  const preferredHost = override.host || process.env.OPENLG_TV_HOST || '';
  let rec = null;
  if (preferredHost) {
    rec = findProfile(saved, { host: preferredHost, mac: override.mac || '', profileId: override.profileId || '' });
  } else {
    rec = entries[0] || null;
  }

  const host = preferredHost && !rec?.host ? preferredHost : (rec?.host || '');
  if (!host) throw new Error('No paired LG TV found. Pair once via web-bridge or set OPENLG_TV_HOST.');

  const useTls = override.useTls ?? rec?.useTls ?? (process.env.OPENLG_TV_TLS === '1');
  const port = Number(override.port || rec?.port || process.env.OPENLG_TV_PORT || (useTls ? 3001 : 3000));
  const clientKey = override.clientKey || rec?.clientKey || process.env.OPENLG_CLIENT_KEY || '';
  const mac = override.mac || rec?.mac || rec?.wifiMac || rec?.wiredMac || '';
  return { host, port, useTls, clientKey, mac, nickname: rec?.nickname || null, profileId: rec?.id || null };
}

async function ensureClient(override = {}) {
  const target = await resolveTarget(override);
  if (activeClient?.connected && activeTv?.host === target.host && activeTv?.port === target.port) {
    return { client: activeClient, target: activeTv };
  }
  if (activeClient) activeClient.disconnect();
  const client = new WebOsClient({
    host: target.host,
    port: target.port,
    useTls: target.useTls,
    clientKey: target.clientKey,
  });
  client.on('error', () => { /* TV may enter standby between MCP calls */ });
  await client.connect();
  activeClient = client;
  activeTv = target;
  return { client, target };
}

export const MCP_TOOLS = [
  {
    name: 'tv_telemetry',
    description: 'Fetch full live telemetry from the LG webOS TV: model, serial, Wi-Fi/Wired/P2P MACs, power state, live volume/mute, sound output, foreground app, current TV channel & EPG program guide, channel count, HDMI inputs, and exposed SSAP services.',
    inputSchema: { type: 'object', properties: { host: { type: 'string', description: 'Optional TV IP or saved room nickname' } } },
  },
  {
    name: 'tv_discover',
    description: 'List saved/paired LG TVs (with MACs and room names) and optionally scan LAN via SSDP.',
    inputSchema: { type: 'object', properties: { scan: { type: 'boolean', description: 'Also run a 2s UDP SSDP multicast scan' } } },
  },
  {
    name: 'tv_wake',
    description: 'Send a Wake-on-LAN UDP magic packet to wake a sleeping LG TV using its saved or provided MAC address.',
    inputSchema: { type: 'object', properties: { mac: { type: 'string' }, host: { type: 'string' } } },
  },
  {
    name: 'tv_power',
    description: 'Control TV power or OLED panel screen-off (keeps audio playing without burn-in).',
    inputSchema: {
      type: 'object',
      required: ['action'],
      properties: {
        action: { type: 'string', enum: ['turn_off', 'screen_off', 'screen_on', 'state'] },
        host: { type: 'string' },
      },
    },
  },
  {
    name: 'tv_volume',
    description: 'Get or change TV volume and mute state.',
    inputSchema: {
      type: 'object',
      required: ['action'],
      properties: {
        action: { type: 'string', enum: ['get', 'set', 'up', 'down', 'mute', 'unmute'] },
        volume: { type: 'number', minimum: 0, maximum: 100 },
        host: { type: 'string' },
      },
    },
  },
  {
    name: 'tv_audio_output',
    description: 'Get or switch LG TV sound output (tv_speaker, external_arc, external_optical, bt_soundbar, tv_external_speaker).',
    inputSchema: {
      type: 'object',
      properties: {
        output: { type: 'string', description: 'Omit to read current output; pass output ID to switch' },
        host: { type: 'string' },
      },
    },
  },
  {
    name: 'tv_channel',
    description: 'Read the currently tuned TV channel + live EPG program info, zap up/down, search all tuned channels, or open a specific channel by number/name/ID.',
    inputSchema: {
      type: 'object',
      required: ['action'],
      properties: {
        action: { type: 'string', enum: ['current', 'up', 'down', 'search', 'open'] },
        query: { type: 'string', description: 'Search text or channel name/number for search/open' },
        channelId: { type: 'string' },
        channelNumber: { type: 'string' },
        host: { type: 'string' },
      },
    },
  },
  {
    name: 'tv_apps',
    description: 'List installed webOS apps or launch/close an app (supports fuzzy name match like "youtube", "netflix", "disney", "prime").',
    inputSchema: {
      type: 'object',
      required: ['action'],
      properties: {
        action: { type: 'string', enum: ['list', 'launch', 'close'] },
        app: { type: 'string', description: 'App title or webOS appId (e.g. "YouTube" or "netflix")' },
        host: { type: 'string' },
      },
    },
  },
  {
    name: 'tv_inputs',
    description: 'List external HDMI/AV inputs or switch to an input (e.g. "HDMI_1", "HDMI_2").',
    inputSchema: {
      type: 'object',
      required: ['action'],
      properties: {
        action: { type: 'string', enum: ['list', 'switch'] },
        inputId: { type: 'string' },
        host: { type: 'string' },
      },
    },
  },
  {
    name: 'tv_button',
    description: 'Press a physical LG remote button over the Pointer Input Socket (HOME, BACK, UP, DOWN, LEFT, RIGHT, ENTER, INFO, MENU, EXIT, GUIDE, RED, GREEN, YELLOW, BLUE, 0-9).',
    inputSchema: {
      type: 'object',
      required: ['name'],
      properties: { name: { type: 'string' }, host: { type: 'string' } },
    },
  },
  {
    name: 'tv_media',
    description: 'Control media playback (play, pause, stop, rewind, fastForward).',
    inputSchema: {
      type: 'object',
      required: ['action'],
      properties: {
        action: { type: 'string', enum: ['play', 'pause', 'stop', 'rewind', 'fastForward'] },
        host: { type: 'string' },
      },
    },
  },
  {
    name: 'tv_type',
    description: 'Type text directly into the TV keyboard input field, delete characters, or press Enter.',
    inputSchema: {
      type: 'object',
      properties: {
        text: { type: 'string' },
        enter: { type: 'boolean', description: 'Send Enter after typing' },
        deleteCount: { type: 'number', description: 'Delete N characters instead of typing' },
        host: { type: 'string' },
      },
    },
  },
  {
    name: 'tv_toast',
    description: 'Pop a visible toast notification banner straight onto the LG TV screen (supports optional base64 PNG iconData).',
    inputSchema: {
      type: 'object',
      required: ['message'],
      properties: {
        message: { type: 'string' },
        iconData: { type: 'string', description: 'Optional base64-encoded PNG icon' },
        host: { type: 'string' },
      },
    },
  },
  {
    name: 'tv_alert',
    description: 'Show an interactive modal dialog popup with clickable buttons on the LG TV screen (ssap://system.notifications/createAlert).',
    inputSchema: {
      type: 'object',
      required: ['message'],
      properties: {
        title: { type: 'string' },
        message: { type: 'string' },
        buttons: { type: 'array', items: { type: 'string' }, description: 'Button labels (e.g. ["Yes", "No"])' },
        host: { type: 'string' },
      },
    },
  },
  {
    name: 'tv_youtube',
    description: 'Play a YouTube video URL/ID or open a YouTube search directly inside the native YouTube TV app (youtube.leanback.v4).',
    inputSchema: {
      type: 'object',
      required: ['query'],
      properties: { query: { type: 'string', description: 'YouTube URL, 11-char video ID, or search phrase' }, host: { type: 'string' } },
    },
  },
  {
    name: 'tv_youtube_live',
    description: 'Inspect or control live YouTube TV playback via the paired YouTube Lounge session on the local bridge (live video title, exact currentTime/duration timestamp, Up Next / TV queue list, playback speed, seek, play/pause/next/skipAd, queueVideo, or removeVideo).',
    inputSchema: {
      type: 'object',
      required: ['action'],
      properties: {
        action: { type: 'string', enum: ['status', 'play', 'pause', 'next', 'previous', 'skipAd', 'seek', 'playVideo', 'queueVideo', 'removeVideo'] },
        seconds: { type: 'number', description: 'Target timestamp in seconds for seek' },
        query: { type: 'string', description: 'YouTube URL or video ID for playVideo / queueVideo / removeVideo' },
      },
    },
  },
  {
    name: 'tv_epg',
    description: 'Read the full upcoming EPG TV program guide (titles, start/end times, descriptions) for the currently tuned Live TV channel.',
    inputSchema: { type: 'object', properties: { host: { type: 'string' } } },
  },
  {
    name: 'tv_system_apps',
    description: 'List all hidden and internal webOS system apps via listApps (optionally filtered by query).',
    inputSchema: { type: 'object', properties: { query: { type: 'string' }, host: { type: 'string' } } },
  },
  {
    name: 'tv_settings',
    description: 'Read or update LG TV picture/sound settings (e.g. pictureMode: cinema/game/vivid/eco/filmMaker, backlight: 0-100, soundMode). Requires a client-key paired with READ/WRITE_SETTINGS.',
    inputSchema: {
      type: 'object',
      required: ['action'],
      properties: {
        action: { type: 'string', enum: ['get', 'set'] },
        category: { type: 'string', enum: ['picture', 'sound'] },
        settings: { type: 'object', description: 'Key/value map when action is "set"' },
        host: { type: 'string' },
      },
    },
  },
  {
    name: 'tv_open_url',
    description: 'Open any HTTP/HTTPS URL directly in the LG TV web browser.',
    inputSchema: {
      type: 'object',
      required: ['url'],
      properties: { url: { type: 'string' }, host: { type: 'string' } },
    },
  },
  {
    name: 'tv_macro',
    description: 'List available built-in/custom multi-step TV macros or run one by ID (e.g. "movie-night", "night-mode", "oled-music", "boss-panic").',
    inputSchema: {
      type: 'object',
      required: ['action'],
      properties: {
        action: { type: 'string', enum: ['list', 'run'] },
        id: { type: 'string' },
        host: { type: 'string' },
      },
    },
  },
];

export async function callTool(name, args = {}) {
  switch (name) {
    case 'tv_discover': {
      const saved = Object.values(await loadSavedTvs());
      const discovered = args.scan ? await discoverLgTvs({ timeoutMs: 2000 }) : [];
      return { saved, discovered };
    }
    case 'tv_wake': {
      const target = await resolveTarget(args).catch(() => ({ mac: args.mac }));
      const mac = args.mac || target.mac;
      if (!mac) throw new Error('No MAC address saved or provided for Wake-on-LAN.');
      return await sendWakeOnLan(mac);
    }
    case 'tv_telemetry': {
      const { client, target } = await ensureClient(args);
      const [sys, conn, pwr, vol, sound, fg, ch, epg, chList, inputs, apps, svcs] = await Promise.all([
        client.getSystemInfo().catch((e) => ({ error: e.message })),
        client.getConnectionInfo().catch((e) => ({ error: e.message })),
        client.getPowerState().catch((e) => ({ error: e.message })),
        client.getVolume().catch((e) => ({ error: e.message })),
        client.getSoundOutput().catch((e) => ({ error: e.message })),
        client.getForegroundApp().catch((e) => ({ error: e.message })),
        client.getCurrentChannel().catch((e) => ({ error: e.message })),
        client.getChannelProgramInfo().catch((e) => ({ error: e.message })),
        client.getChannelList().catch((e) => ({ error: e.message })),
        client.getExternalInputs().catch((e) => ({ error: e.message })),
        client.listApps().catch((e) => ({ error: e.message })),
        client.getServiceList().catch((e) => ({ error: e.message })),
      ]);
      return {
        target: { host: target.host, port: target.port, nickname: target.nickname },
        model: sys.modelName || null,
        serialNumber: sys.serialNumber || null,
        receiverType: sys.receiverType || null,
        macs: {
          wifi: conn.wifiInfo?.macAddress || null,
          wired: conn.wiredInfo?.macAddress || null,
          p2p: conn.p2pInfo?.macAddress || null,
        },
        powerState: pwr.state || null,
        volume: vol.volume ?? vol.volumeStatus?.volume ?? null,
        muted: Boolean(vol.muted ?? vol.volumeStatus?.muteStatus ?? false),
        soundOutput: sound.soundOutput || vol.volumeStatus?.soundOutput || null,
        foregroundApp: fg.appId || null,
        currentChannel: {
          number: ch.channelNumber || null,
          name: ch.channelName || null,
          id: ch.channelId || null,
          type: ch.channelTypeName || null,
          physicalNumber: ch.physicalNumber || null,
        },
        nowPlayingProgram: epg.programList?.[0] || null,
        tunedChannelsCount: chList.channelListCount ?? chList.channelList?.length ?? 0,
        inputs: (inputs.devices || []).map((d) => ({ id: d.id, label: d.label, connected: d.connected })),
        installedAppsCount: apps.launchPoints?.length ?? 0,
        services: (svcs.services || []).map((s) => `${s.name}@v${s.version}`),
      };
    }
    case 'tv_power': {
      const { client } = await ensureClient(args);
      if (args.action === 'turn_off') return await client.turnOff();
      if (args.action === 'screen_off') return await client.turnOffScreen();
      if (args.action === 'screen_on') return await client.turnOnScreen();
      return await client.getPowerState();
    }
    case 'tv_volume': {
      const { client } = await ensureClient(args);
      if (args.action === 'get') return await client.getVolume();
      if (args.action === 'set') return await client.setVolume(args.volume);
      if (args.action === 'up') return await client.volumeUp();
      if (args.action === 'down') return await client.volumeDown();
      if (args.action === 'mute') return await client.setMute(true);
      if (args.action === 'unmute') return await client.setMute(false);
      throw new Error(`Unknown volume action: ${args.action}`);
    }
    case 'tv_audio_output': {
      const { client } = await ensureClient(args);
      if (!args.output) return await client.getSoundOutput();
      return await client.changeSoundOutput(args.output);
    }
    case 'tv_channel': {
      const { client } = await ensureClient(args);
      if (args.action === 'current') {
        const [ch, epg] = await Promise.all([
          client.getCurrentChannel().catch(() => ({})),
          client.getChannelProgramInfo().catch(() => ({})),
        ]);
        return { channel: ch, program: epg.programList?.slice(0, 3) || [] };
      }
      if (args.action === 'up') return await client.channelUp();
      if (args.action === 'down') return await client.channelDown();
      if (args.action === 'search') {
        const list = await client.getChannelList();
        const q = String(args.query || '').toLowerCase();
        const matches = (list.channelList || [])
          .filter((ch) => !q || `${ch.channelNumber} ${ch.channelName}`.toLowerCase().includes(q))
          .slice(0, 30)
          .map((ch) => ({ number: ch.channelNumber, name: ch.channelName, id: ch.channelId, type: ch.channelType }));
        return { total: list.channelListCount ?? 0, returned: matches.length, channels: matches };
      }
      if (args.action === 'open') {
        if (args.channelId || args.channelNumber) {
          return await client.openChannel({ channelId: args.channelId, channelNumber: args.channelNumber });
        }
        const q = String(args.query || '').toLowerCase();
        const list = await client.getChannelList();
        const hit = (list.channelList || []).find(
          (ch) => String(ch.channelNumber) === q || String(ch.channelName || '').toLowerCase().includes(q)
        );
        if (!hit) throw new Error(`No channel matching "${args.query}"`);
        return await client.openChannel({ channelId: hit.channelId, channelNumber: hit.channelNumber });
      }
      throw new Error(`Unknown channel action: ${args.action}`);
    }
    case 'tv_apps': {
      const { client } = await ensureClient(args);
      const list = await client.listApps();
      const apps = (list.launchPoints || []).map((a) => ({ id: a.id, title: a.title, systemApp: Boolean(a.systemApp) }));
      if (args.action === 'list') return { count: apps.length, apps };
      const q = String(args.app || '').toLowerCase();
      const hit = apps.find((a) => a.id.toLowerCase() === q || a.title.toLowerCase() === q)
        || apps.find((a) => a.title.toLowerCase().includes(q) || a.id.toLowerCase().includes(q));
      const appId = hit ? hit.id : args.app;
      if (!appId) throw new Error('Provide app title or id');
      return args.action === 'close' ? await client.closeApp(appId) : await client.launchApp(appId);
    }
    case 'tv_inputs': {
      const { client } = await ensureClient(args);
      if (args.action === 'list') return await client.getExternalInputs();
      if (!args.inputId) throw new Error('Provide inputId (e.g. HDMI_1)');
      return await client.switchInput(args.inputId);
    }
    case 'tv_button': {
      const { client } = await ensureClient(args);
      return await client.sendButton(args.name);
    }
    case 'tv_media': {
      const { client } = await ensureClient(args);
      return await client[args.action]();
    }
    case 'tv_type': {
      const { client } = await ensureClient(args);
      const out = {};
      if (args.deleteCount) out.deleted = await client.deleteCharacters(args.deleteCount);
      if (args.text) out.inserted = await client.insertText(args.text);
      if (args.enter) out.enter = await client.sendEnterKey();
      return out;
    }
    case 'tv_toast': {
      const { client } = await ensureClient(args);
      return await client.createToast(args.message, { iconData: args.iconData || '' });
    }
    case 'tv_alert': {
      const { client } = await ensureClient(args);
      return await client.createAlert({
        title: args.title || 'OpenLG Deck',
        message: args.message,
        buttons: args.buttons || ['OK', 'Dismiss'],
      });
    }
    case 'tv_youtube': {
      const { client } = await ensureClient(args);
      return await client.playYoutube(args.query);
    }
    case 'tv_youtube_live': {
      const bridgeBase = process.env.OPENLG_BRIDGE_URL || 'http://127.0.0.1:4173';
      if (args.action === 'status') {
        const r = await fetch(`${bridgeBase}/api/yt-lounge/state`);
        return await r.json();
      }
      const r = await fetch(`${bridgeBase}/api/yt-lounge/control`, {
        method: 'POST',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({ action: args.action, seconds: args.seconds, query: args.query }),
      });
      const data = await r.json();
      if (!r.ok) throw new Error(data.error || `HTTP ${r.status}`);
      return data;
    }
    case 'tv_epg': {
      const { client } = await ensureClient(args);
      const [cur, epg] = await Promise.all([
        client.getCurrentChannel().catch(() => ({})),
        client.getChannelProgramInfo().catch(() => ({})),
      ]);
      const parseLg = (s) => {
        const p = String(s || '').split(',').map(Number);
        return p.length >= 6 && !p.some(Number.isNaN) ? new Date(p[0], p[1] - 1, p[2], p[3], p[4], p[5]).getTime() : null;
      };
      const now = Date.now();
      const ch = epg.channel || {};
      const programs = (epg.programList || []).map((p) => {
        const sMs = parseLg(p.localStartTime || p.startTime);
        const eMs = parseLg(p.localEndTime || p.endTime);
        const isLive = Boolean(sMs && eMs && now >= sMs && now < eMs);
        return {
          title: p.programName,
          startTime: p.localStartTime || p.startTime,
          endTime: p.localEndTime || p.endTime,
          durationMin: p.duration ? Math.round(p.duration / 60) : null,
          isLive,
          progressPct: isLive ? Math.round(((now - sMs) / (eMs - sMs)) * 100) : 0,
        };
      });
      return {
        channel: cur.channelName || ch.channelName || null,
        channelNumber: cur.channelNumber || ch.channelNumber || null,
        dvbSignal: {
          frequencyMhz: ch.Frequency ? Number((ch.Frequency / 1000).toFixed(1)) : null,
          physicalMux: cur.physicalNumber ?? ch.physicalNumber ?? null,
          tsid: ch.TSID ?? null,
          svcid: ch.SVCID ?? null,
          isScrambled: Boolean(cur.isScrambled ?? ch.scrambled),
          isHevc: Boolean(cur.isHEVCChannel),
        },
        liveNow: programs.find((p) => p.isLive) || null,
        upcoming: programs.filter((p) => !p.isLive).slice(0, 12),
      };
    }
    case 'tv_system_apps': {
      const { client } = await ensureClient(args);
      const res = await client.listAllSystemApps();
      const q = String(args.query || '').toLowerCase();
      const apps = (res.apps || [])
        .filter((a) => !q || `${a.id} ${a.title} ${a.vendor}`.toLowerCase().includes(q))
        .slice(0, 80)
        .map((a) => ({ id: a.id, title: a.title, version: a.version, vendor: a.vendor, systemApp: Boolean(a.systemApp) }));
      return { total: res.apps?.length ?? 0, returned: apps.length, apps };
    }
    case 'tv_settings': {
      const { client } = await ensureClient(args);
      const cat = args.category || 'picture';
      if (args.action === 'set') return await client.setSystemSettings(cat, args.settings || {});
      const keys = cat === 'sound' ? ['soundMode'] : ['pictureMode', 'backlight', 'brightness', 'contrast', 'color'];
      return await client.getSystemSettings(cat, keys);
    }
    case 'tv_open_url': {
      const { client } = await ensureClient(args);
      return await client.openUrl(args.url);
    }
    case 'tv_macro': {
      const macros = await loadAllMacros();
      if (args.action === 'list') return { macros };
      const macro = macros.find((m) => m.id === args.id);
      if (!macro) throw new Error(`Macro "${args.id}" not found`);
      const { client } = await ensureClient(args);
      return await runMacro(client, macro);
    }
    default:
      throw new Error(`Unknown MCP tool: ${name}`);
  }
}

export async function handleRpcMessage(msg) {
  if (!msg || typeof msg !== 'object') return null;
  const { id, method, params } = msg;

  if (method === 'initialize') {
    return {
      jsonrpc: '2.0',
      id,
      result: {
        protocolVersion: '2024-11-05',
        capabilities: { tools: {} },
        serverInfo: { name: 'openlg-mcp', version: '0.1.0' },
      },
    };
  }
  if (method === 'notifications/initialized') return null;
  if (method === 'ping') return { jsonrpc: '2.0', id, result: {} };
  if (method === 'tools/list') return { jsonrpc: '2.0', id, result: { tools: MCP_TOOLS } };

  if (method === 'tools/call') {
    try {
      const data = await callTool(params?.name, params?.arguments || {});
      return {
        jsonrpc: '2.0',
        id,
        result: { content: [{ type: 'text', text: JSON.stringify(data, null, 2) }] },
      };
    } catch (err) {
      return {
        jsonrpc: '2.0',
        id,
        result: { isError: true, content: [{ type: 'text', text: `Error: ${err.message}` }] },
      };
    }
  }

  if (id === undefined) return null;
  return { jsonrpc: '2.0', id, error: { code: -32601, message: `Method not found: ${method}` } };
}

export function disconnectMcpClient() {
  if (activeClient) activeClient.disconnect();
  activeClient = null;
  activeTv = null;
}

// Stdio NDJSON MCP transport
if (import.meta.url === `file://${process.argv[1]}`) {
  const rl = readline.createInterface({ input: process.stdin, crlfDelay: Infinity });
  rl.on('line', async (line) => {
    const trimmed = line.trim();
    if (!trimmed) return;
    try {
      const msg = JSON.parse(trimmed);
      const reply = await handleRpcMessage(msg);
      if (reply) process.stdout.write(JSON.stringify(reply) + '\n');
    } catch (err) {
      process.stdout.write(JSON.stringify({ jsonrpc: '2.0', id: null, error: { code: -32700, message: err.message } }) + '\n');
    }
  });
  process.on('SIGINT', () => { disconnectMcpClient(); process.exit(0); });
  process.on('SIGTERM', () => { disconnectMcpClient(); process.exit(0); });
}
