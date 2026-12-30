// 🌐 OpenLG Deck LAN Bridge + Static Browser Deck Server
// Gives any phone, tablet, or laptop browser full LG webOS control over Wi-Fi —
// plus `--demo` mode with an instant offline Mock LG TV so you can play immediately! 🛋️🚀

import fs from 'node:fs/promises';
import http from 'node:http';
import https from 'node:https';
import os from 'node:os';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { discoverLgTvs } from './protocol/ssdp.mjs';
import { sendWakeOnLan } from './protocol/wol.mjs';
import { WebOsClient } from './protocol/webos-client.mjs';
import { SamsungTvClient } from './protocol/samsung-client.mjs';
import { BUILTIN_MACROS, runMacro } from './protocol/macros.mjs';
import { YouTubeLoungeClient } from './protocol/yt-lounge.mjs';
import { YouTubeAdGuard } from './protocol/ad-guard.mjs';
import {
  loadTvProfiles,
  saveTvProfile,
  findProfile,
  listProfilesSorted,
  normalizeMac,
  isDifferentHardwareMac,
} from './protocol/tv-store.mjs';
import { createMockLgTv } from './sim/mock-lg-tv.mjs';

const __dirname = path.dirname(fileURLToPath(import.meta.url));
const PUBLIC_DIR = path.resolve(__dirname, '../public');
const DEFAULT_STORE_PATH = path.resolve(__dirname, '../data/paired-tvs.json');

const MIME_TYPES = {
  '.html': 'text/html; charset=utf-8',
  '.css': 'text/css; charset=utf-8',
  '.js': 'application/javascript; charset=utf-8',
  '.json': 'application/json; charset=utf-8',
  '.svg': 'image/svg+xml',
};

async function readJsonBody(req) {
  const chunks = [];
  for await (const chunk of req) chunks.push(chunk);
  const raw = Buffer.concat(chunks).toString('utf8').trim();
  if (!raw) return {};
  return JSON.parse(raw);
}

function sendJson(res, status, data) {
  res.writeHead(status, { 'Content-Type': 'application/json; charset=utf-8' });
  res.end(JSON.stringify(data));
}

export function createBridgeServer({ host = '0.0.0.0', port = 4173, demo = false, storePath = DEFAULT_STORE_PATH } = {}) {
  let activeClient = null;
  let activeTarget = null;
  let awaitingPin = false;
  let mockTv = null;
  let mockInfo = null;
  const macrosPath = path.join(path.dirname(storePath), 'custom-macros.json');
  const ytStorePath = path.join(path.dirname(storePath), 'yt-lounge.json');
  let ytClient = null;
  const adGuard = new YouTubeAdGuard({ autoMute: true, autoSkip: true });
  let customMacros = [...BUILTIN_MACROS];

  async function loadAllProfiles() {
    return loadTvProfiles(storePath, { legacyYtPath: demo ? '' : ytStorePath });
  }

  async function loadSavedYt() {
    // Prefer the YouTube Lounge link bound to the currently connected LG TV!
    if (activeTarget && !demo) {
      const profiles = await loadAllProfiles();
      const prof = findProfile(profiles, {
        profileId: activeTarget.profileId,
        mac: activeTarget.mac,
        host: activeTarget.host,
      });
      return prof?.youtube || null;
    }
    // Standalone fallback only when no LG TV is connected
    try {
      return JSON.parse(await fs.readFile(ytStorePath, 'utf8'));
    } catch {
      return null;
    }
  }

  async function saveYtProfile(profile) {
    if (activeTarget && !demo) {
      const saved = await saveTvProfile(
        storePath,
        {
          profileId: activeTarget.profileId,
          mac: activeTarget.mac,
          host: activeTarget.host,
          youtube: {
            screenId: profile.screenId,
            loungeToken: profile.loungeToken,
            screenName: profile.screenName,
          },
        },
        { legacyYtPath: ytStorePath }
      );
      activeTarget = { ...activeTarget, profileId: saved.id, mac: saved.mac || activeTarget.mac };
      return;
    }
    await fs.mkdir(path.dirname(ytStorePath), { recursive: true });
    await fs.writeFile(ytStorePath, JSON.stringify({ ...profile, updatedAt: new Date().toISOString() }, null, 2), 'utf8');
  }

  async function clearSavedYt() {
    if (activeTarget && !demo) {
      await saveTvProfile(
        storePath,
        {
          profileId: activeTarget.profileId,
          mac: activeTarget.mac,
          host: activeTarget.host,
          youtube: null,
        },
        { legacyYtPath: ytStorePath }
      ).catch(() => {});
    }
    await fs.rm(ytStorePath, { force: true }).catch(() => {});
  }

  async function readConnectedTvIdentity(client) {
    const [sys, sw, conn] = await Promise.all([
      client.getSystemInfo().catch(() => ({})),
      client.getSoftwareInfo().catch(() => ({})),
      client.getConnectionInfo().catch(() => ({})),
    ]);
    const wifiMac = normalizeMac(conn.wifiInfo?.macAddress);
    const wiredMac = normalizeMac(conn.wiredInfo?.macAddress);
    const mac = wifiMac || wiredMac || normalizeMac(sw.device_id);
    const model = sys.modelName || sw.product_name || '';
    return { mac, wifiMac, wiredMac, model };
  }

  async function syncYoutubeForActiveTv() {
    // Always drop previous TV's YouTube Lounge session so we NEVER accidentally control another home's TV!
    if (ytClient) {
      ytClient.disconnect();
      ytClient = null;
    }
    if (!activeTarget || demo) return;
    const savedYt = await loadSavedYt();
    if (!savedYt?.screenId) {
      broadcastEvent('youtube', {
        linked: false,
        connected: false,
        screenName: null,
        screenId: null,
        videoId: null,
        playerState: -1,
        stateLabel: 'Not Linked',
        currentTime: 0,
        duration: 0,
        progressPct: 0,
        queue: [],
        nextVideo: null,
        hasNext: false,
        hasPrevious: false,
        autoplayMode: null,
        playbackSpeed: 1,
        connectedDevices: [],
        adGuard: adGuard.getConfig(),
      });
      return;
    }
    try {
      const client = new YouTubeLoungeClient(savedYt);
      wireYtClient(client);
      await client.connect();
      await saveYtProfile({ screenId: client.screenId, loungeToken: client.loungeToken, screenName: client.screenName });
      console.log(`🔄 Auto-reconnected YouTube Live for ${activeTarget.nickname || activeTarget.mac || activeTarget.host}: ${client.screenName}`);
    } catch {
      // YouTube app may not be open yet on this TV — state still shows linked for 1-click Reconnect
    }
  }

  function wireYtClient(client) {
    client.on('state', (snap) => {
      broadcastEvent('youtube', { ...snap, adGuard: adGuard.getConfig() });
      adGuard.handleSnapshot(snap, {
        getTvMuted: async () => {
          if (!activeClient?.connected) return false;
          const v = await activeClient.getVolume();
          return Boolean(v?.muted ?? v?.volumeStatus?.muteStatus ?? false);
        },
        setTvMute: async (mute) => {
          if (activeClient?.connected) await activeClient.setMute(mute);
        },
        skipAd: async () => {
          if (ytClient?.connected) await ytClient.skipAd();
        },
        onEvent: (msg) => broadcastEvent('ad-guard', { message: msg }),
      });
    });
    ytClient = client;
  }
  let sleepTimer = null;
  let sleepEndsAt = null;
  let sleepMode = 'powerOff'; // 'powerOff' | 'screenOff'
  let currentForegroundApp = null;
  const sseClients = new Set();
  // Lightweight in-memory WebRTC signaling mailbox for 1-click LAN Screen Mirroring -> TV browser
  let screenSession = { offer: null, answer: null, senderIce: [], tvIce: [], updatedAt: 0 };

  function getLanIpv4Candidates() {
    const out = [];
    const nets = os.networkInterfaces();
    for (const [iface, addrs] of Object.entries(nets)) {
      for (const a of addrs || []) {
        if (a.family === 'IPv4' && !a.internal) {
          out.push({ iface, ip: a.address });
        }
      }
    }
    return out;
  }

  function broadcastEvent(type, payload) {
    const frame = `event: ${type}\ndata: ${JSON.stringify(payload)}\n\n`;
    for (const res of sseClients) {
      try { res.write(frame); } catch { sseClients.delete(res); }
    }
  }

  function attachLiveSubscriptions(client) {
    client.on('error', (err) => {
      console.log(`ℹ️ LG TV socket error (${err?.code || err?.message || 'disconnected'}) — bridge staying online.`);
    });
    client.on('disconnected', () => {
      broadcastEvent('power', { state: 'Disconnected' });
    });
    client.subscribe('ssap://audio/getVolume', {}, (payload) => {
      const volume = payload?.volume ?? payload?.volumeStatus?.volume ?? null;
      const muted = Boolean(payload?.muted ?? payload?.mute ?? payload?.volumeStatus?.muteStatus ?? false);
      broadcastEvent('volume', { volume, muted, soundOutput: payload?.volumeStatus?.soundOutput || null });
    });
    client.subscribe('ssap://com.webos.applicationManager/getForegroundAppInfo', {}, (payload) => {
      if (payload?.appId) {
        currentForegroundApp = payload.appId;
        broadcastEvent('app', { appId: payload.appId });
      }
    });
    client.subscribe('ssap://tv/getCurrentChannel', {}, (payload) => {
      if (payload?.channelNumber || payload?.channelName) {
        broadcastEvent('channel', {
          number: payload.channelNumber || null,
          name: payload.channelName || null,
          id: payload.channelId || null,
        });
      }
    });
    client.subscribe('ssap://com.webos.service.tvpower/power/getPowerState', {}, (payload) => {
      if (payload?.state) broadcastEvent('power', { state: payload.state });
    });
  }

  async function loadAllMacros() {
    try {
      const userMacros = JSON.parse(await fs.readFile(macrosPath, 'utf8'));
      if (Array.isArray(userMacros)) {
        const ids = new Set(BUILTIN_MACROS.map((m) => m.id));
        customMacros = [...BUILTIN_MACROS, ...userMacros.filter((m) => m?.id && !ids.has(m.id))];
      }
    } catch {
      // first run, built-ins only
    }
    return customMacros;
  }

  async function persistUserMacros() {
    const builtinIds = new Set(BUILTIN_MACROS.map((m) => m.id));
    const userOnly = customMacros.filter((m) => !builtinIds.has(m.id));
    await fs.mkdir(path.dirname(macrosPath), { recursive: true });
    await fs.writeFile(macrosPath, JSON.stringify(userOnly, null, 2), 'utf8');
  }

  function clearSleepTimer() {
    if (sleepTimer) {
      clearTimeout(sleepTimer);
      sleepTimer = null;
    }
    sleepEndsAt = null;
  }

  function requireClient() {
    if (!activeClient || !activeClient.connected) {
      const err = new Error('No LG TV connected yet — scan or connect first!');
      err.statusCode = 409;
      throw err;
    }
    return activeClient;
  }

  const server = http.createServer(async (req, res) => {
    const url = new URL(req.url || '/', `http://${req.headers.host || 'localhost'}`);
    const p = url.pathname;

    try {
      // --- API routes ---
      if (p === '/api/events' && req.method === 'GET') {
        res.writeHead(200, {
          'Content-Type': 'text/event-stream; charset=utf-8',
          'Cache-Control': 'no-cache',
          Connection: 'keep-alive',
        });
        res.write(`event: ready\ndata: ${JSON.stringify({ connected: Boolean(activeClient?.connected) })}\n\n`);
        sseClients.add(res);
        req.on('close', () => sseClients.delete(res));
        return;
      }

      if (p === '/api/health' && req.method === 'GET') {
        return sendJson(res, 200, {
          ok: true,
          demo,
          connected: Boolean(activeClient?.connected && activeClient?.registered),
          awaitingPin,
          target: activeTarget,
        });
      }

      if (p === '/api/saved' && req.method === 'GET') {
        const saved = await loadAllProfiles();
        return sendJson(res, 200, { tvs: listProfilesSorted(saved) });
      }

      if (p === '/api/sim/state' && req.method === 'GET') {
        return sendJson(res, 200, { demo, state: mockTv ? mockTv.state : null });
      }

      if (p === '/api/discover' && req.method === 'GET') {
        const tvs = demo && mockInfo
          ? [{ ip: mockInfo.host, port: mockInfo.port, name: mockTv.state.name, mac: mockTv.state.mac, simulated: true }]
          : await discoverLgTvs({ timeoutMs: 2200 });
        return sendJson(res, 200, { devices: tvs });
      }

      if (p === '/api/connect' && req.method === 'POST') {
        const body = await readJsonBody(req);
        const targetHost = body.host || mockInfo?.host;
        const targetPort = Number(body.port || (body.useTls ? 3001 : (mockInfo?.port || 3000)));
        if (!targetHost) return sendJson(res, 400, { error: 'Missing host IP' });

        if (activeClient) activeClient.disconnect();
        awaitingPin = false;

        // Auto-reuse saved client-key matched by profileId -> MAC -> host (unless forceFresh)
        const profiles = await loadAllProfiles();
        const matched = findProfile(profiles, {
          profileId: body.profileId || '',
          mac: body.mac || '',
          host: targetHost,
        });
        const brand = body.brand || matched?.brand || (targetPort === 8001 || targetPort === 8002 ? 'samsung' : 'lg');
        const resolvedPort = Number(
          body.port || (brand === 'samsung' ? (body.useTls === false ? 8001 : 8002) : (body.useTls ? 3001 : (mockInfo?.port || 3000)))
        );
        const savedKey = body.forceFresh ? '' : (body.clientKey || matched?.clientKey || '');

        const client = brand === 'samsung'
          ? new SamsungTvClient({
              host: targetHost,
              port: resolvedPort,
              useTls: body.useTls !== false,
              clientKey: savedKey,
            })
          : new WebOsClient({
              host: targetHost,
              port: resolvedPort,
              useTls: Boolean(body.useTls),
              clientKey: savedKey,
              pairingType: body.pairingType || 'PROMPT',
              forcePairing: Boolean(body.forceFresh),
            });
        const reg = await client.connect();
        activeClient = client;
        activeTarget = {
          profileId: matched?.id || '',
          brand,
          host: targetHost,
          port: client.port,
          useTls: Boolean(client.useTls),
          mac: normalizeMac(body.mac) || matched?.mac || '',
          nickname: matched?.nickname || '',
          pairingType: body.pairingType || 'PROMPT',
        };

        if (reg.status === 'awaiting_pin') {
          awaitingPin = true;
          return sendJson(res, 200, { status: 'awaiting_pin', connected: false, target: activeTarget });
        }

        attachLiveSubscriptions(client);
        if (!demo) {
          const ident = await readConnectedTvIdentity(client);
          const realMac = ident.mac || activeTarget.mac;
          // If another home's TV shares the same IP (e.g. 192.168.1.42), keep them strictly separate by MAC!
          const isOtherTv = isDifferentHardwareMac(matched?.mac, realMac);
          const savedRec = await saveTvProfile(
            storePath,
            {
              profileId: isOtherTv ? '' : (matched?.id || ''),
              brand,
              host: targetHost,
              port: client.port,
              useTls: Boolean(client.useTls),
              pairingType: body.pairingType || 'PROMPT',
              mac: realMac,
              wifiMac: ident.wifiMac || undefined,
              wiredMac: ident.wiredMac || undefined,
              model: ident.model || undefined,
              ...(reg.clientKey ? { clientKey: reg.clientKey } : {}),
            },
            { legacyYtPath: ytStorePath }
          );
          activeTarget = {
            ...activeTarget,
            profileId: savedRec.id,
            mac: savedRec.mac || realMac,
            model: savedRec.model || ident.model || '',
            nickname: savedRec.nickname || '',
          };
          syncYoutubeForActiveTv().catch(() => {});
        }
        return sendJson(res, 200, { status: 'registered', connected: true, target: activeTarget, clientKey: reg.clientKey });
      }

      if (p === '/api/pair/pin' && req.method === 'POST') {
        const { pin } = await readJsonBody(req);
        if (!pin || !String(pin).trim()) return sendJson(res, 400, { error: 'Enter the 8-digit PIN shown on your TV' });
        const client = requireClient();
        const reg = await client.completePinPairing(String(pin).trim());
        awaitingPin = false;
        attachLiveSubscriptions(client);
        if (reg.clientKey && activeTarget?.host && !demo) {
          const ident = await readConnectedTvIdentity(client);
          const realMac = ident.mac || activeTarget.mac;
          const savedRec = await saveTvProfile(
            storePath,
            {
              ...activeTarget,
              mac: realMac,
              wifiMac: ident.wifiMac || undefined,
              wiredMac: ident.wiredMac || undefined,
              model: ident.model || undefined,
              clientKey: reg.clientKey,
            },
            { legacyYtPath: ytStorePath }
          );
          activeTarget = {
            ...activeTarget,
            profileId: savedRec.id,
            mac: savedRec.mac || realMac,
            model: savedRec.model || '',
            nickname: savedRec.nickname || '',
          };
          syncYoutubeForActiveTv().catch(() => {});
        }
        return sendJson(res, 200, { status: 'registered', connected: true, target: activeTarget, clientKey: reg.clientKey });
      }

      if (p === '/api/disconnect' && req.method === 'POST') {
        if (activeClient) activeClient.disconnect();
        if (ytClient) {
          ytClient.disconnect();
          ytClient = null;
        }
        activeClient = null;
        activeTarget = null;
        awaitingPin = false;
        return sendJson(res, 200, { disconnected: true });
      }

      if (p === '/api/wol' && req.method === 'POST') {
        const { mac, broadcastAddress } = await readJsonBody(req);
        if (demo && mockTv) {
          mockTv.state.powerOn = true;
          mockTv.state.screenOn = true;
          return sendJson(res, 200, { simulated: true, woken: true, mac: mac || mockTv.state.mac });
        }
        const out = await sendWakeOnLan(mac, { broadcastAddress });
        return sendJson(res, 200, out);
      }

      if (p === '/api/volume' && req.method === 'GET') {
        return sendJson(res, 200, await requireClient().getVolume());
      }

      if (p === '/api/volume' && req.method === 'POST') {
        const { action, volume, mute } = await readJsonBody(req);
        const c = requireClient();
        if (action === 'up') return sendJson(res, 200, await c.volumeUp());
        if (action === 'down') return sendJson(res, 200, await c.volumeDown());
        if (typeof mute === 'boolean') return sendJson(res, 200, await c.setMute(mute));
        if (typeof volume === 'number') return sendJson(res, 200, await c.setVolume(volume));
        return sendJson(res, 400, { error: 'Provide action (up/down), volume (0-100), or mute (boolean)' });
      }

      if (p === '/api/channel' && req.method === 'POST') {
        const { action, channelId, channelNumber } = await readJsonBody(req);
        const c = requireClient();
        if (channelId || channelNumber) return sendJson(res, 200, await c.openChannel({ channelId, channelNumber }));
        if (action === 'up') return sendJson(res, 200, await c.channelUp());
        if (action === 'down') return sendJson(res, 200, await c.channelDown());
        return sendJson(res, 400, { error: 'Provide action (up/down) or channelId / channelNumber' });
      }

      if (p === '/api/channels' && req.method === 'GET') {
        const c = requireClient();
        const [list, current, program] = await Promise.all([
          c.getChannelList().catch(() => ({})),
          c.getCurrentChannel().catch(() => ({})),
          c.getChannelProgramInfo().catch(() => ({})),
        ]);
        const channels = (list.channelList || []).map((ch) => ({
          id: ch.channelId,
          number: ch.channelNumber,
          name: ch.channelName,
          type: ch.channelType || ch.channelTypeName || '',
          hd: Boolean(ch.HD || ch.HDTV),
          scrambled: Boolean(ch.scrambled),
          radio: Boolean(ch.Radio),
          adult: Boolean(ch.adultFlag) || /\b(18\+|xxx|adult|hustler|dorcel|private|brazzers|redlight|playboy|vivid|superone|erox|penthouse)\b/i.test(ch.channelName || ''),
          locked: Boolean(ch.locked),
          frequencyKhz: ch.Frequency || null,
        }));
        return sendJson(res, 200, {
          total: list.channelListCount ?? channels.length,
          current,
          program,
          channels,
        });
      }

      if (p === '/api/expert/telemetry' && req.method === 'GET') {
        const c = requireClient();
        const [
          systemInfo,
          connectionInfo,
          powerState,
          volume,
          soundOutput,
          foregroundApp,
          currentChannel,
          programInfo,
          channelList,
          inputs,
          apps,
          serviceList,
        ] = await Promise.all([
          c.getSystemInfo().catch((e) => ({ error: e.message })),
          c.getConnectionInfo().catch((e) => ({ error: e.message })),
          c.getPowerState().catch((e) => ({ error: e.message })),
          c.getVolume().catch((e) => ({ error: e.message })),
          c.getSoundOutput().catch((e) => ({ error: e.message })),
          c.getForegroundApp().catch((e) => ({ error: e.message })),
          c.getCurrentChannel().catch((e) => ({ error: e.message })),
          c.getChannelProgramInfo().catch((e) => ({ error: e.message })),
          c.getChannelList().catch((e) => ({ error: e.message })),
          c.getExternalInputs().catch((e) => ({ error: e.message })),
          c.listApps().catch((e) => ({ error: e.message })),
          c.getServiceList().catch((e) => ({ error: e.message })),
        ]);

        return sendJson(res, 200, {
          capturedAt: new Date().toISOString(),
          target: activeTarget,
          systemInfo,
          connectionInfo,
          powerState,
          volume,
          soundOutput,
          foregroundApp,
          currentChannel,
          programInfo,
          channelSummary: {
            count: channelList.channelListCount ?? channelList.channelList?.length ?? 0,
            sample: (channelList.channelList || []).slice(0, 10).map((ch) => ({
              number: ch.channelNumber,
              name: ch.channelName,
              id: ch.channelId,
            })),
          },
          inputsCount: inputs.devices?.length ?? 0,
          inputs: inputs.devices || [],
          appsCount: apps.launchPoints?.length ?? 0,
          services: serviceList.services || [],
        });
      }

      if (p === '/api/power/off' && req.method === 'POST') {
        return sendJson(res, 200, await requireClient().turnOff());
      }

      if (p === '/api/power/screen' && req.method === 'POST') {
        const { on } = await readJsonBody(req);
        const c = requireClient();
        return sendJson(res, 200, on ? await c.turnOnScreen() : await c.turnOffScreen());
      }

      if (p === '/api/media' && req.method === 'POST') {
        const { action } = await readJsonBody(req);
        const c = requireClient();
        const onYoutube = currentForegroundApp === 'youtube.leanback.v4';
        // Smart YouTube Lounge routing when a YouTube video is active (instant Play/Pause/-15s/+15s!)
        if (ytClient?.connected) {
          const snap = ytClient.getSnapshot();
          const ytActive = Boolean(snap.videoId) && (onYoutube || snap.playerState === 1 || snap.playerState === 2 || snap.playerState === 3 || snap.playerState === 1081);
          if (ytActive) {
            try {
              if (action === 'play') return sendJson(res, 200, await ytClient.play());
              if (action === 'pause') return sendJson(res, 200, await ytClient.pause());
              if (action === 'rewind') return sendJson(res, 200, await ytClient.seekTo(Math.max(0, snap.currentTime - 15)));
              if (action === 'fastForward') return sendJson(res, 200, await ytClient.seekTo(snap.currentTime + 15));
            } catch {
              // Fall through cleanly to LG TV hardware key / SSAP transport below
            }
          }
        }
        // LG webOS YouTube (Cobalt) often ignores ssap://media.controls/pause,
        // whereas hardware pointer button PAUSE/PLAY is delivered directly to the player!
        if (onYoutube && (action === 'play' || action === 'pause')) {
          await c.sendButton(action.toUpperCase()).catch(() => {});
          return sendJson(res, 200, { ok: true, routed: 'pointer-button', action });
        }
        const allowed = { play: () => c.play(), pause: () => c.pause(), stop: () => c.stop(), rewind: () => c.rewind(), fastForward: () => c.fastForward() };
        if (!allowed[action]) return sendJson(res, 400, { error: `Unknown media action: ${action}` });
        return sendJson(res, 200, await allowed[action]());
      }

      if (p === '/api/button' && req.method === 'POST') {
        const { name } = await readJsonBody(req);
        if (!name) return sendJson(res, 400, { error: 'Missing button name' });
        return sendJson(res, 200, await requireClient().sendButton(name));
      }

      if (p === '/api/pointer/move' && req.method === 'POST') {
        const { dx = 0, dy = 0, down = 0 } = await readJsonBody(req);
        return sendJson(res, 200, await requireClient().movePointer(dx, dy, down));
      }

      if (p === '/api/pointer/click' && req.method === 'POST') {
        return sendJson(res, 200, await requireClient().clickPointer());
      }

      if (p === '/api/pointer/scroll' && req.method === 'POST') {
        const { dx = 0, dy = 0 } = await readJsonBody(req);
        return sendJson(res, 200, await requireClient().scrollPointer(dx, dy));
      }

      if (p === '/api/keyboard' && req.method === 'POST') {
        const { action = 'insert', text = '', count = 1 } = await readJsonBody(req);
        const c = requireClient();
        if (action === 'enter') return sendJson(res, 200, await c.sendEnterKey());
        if (action === 'delete') return sendJson(res, 200, await c.deleteCharacters(count));
        return sendJson(res, 200, await c.insertText(text));
      }

      if (p === '/api/apps' && req.method === 'GET') {
        return sendJson(res, 200, await requireClient().listApps());
      }

      // 🖼️ Safe TV-only App Icon Proxy (handles LG's self-signed https://<tv>:3001/resources/*.png)
      if (p === '/api/icon' && req.method === 'GET') {
        const rawUrl = url.searchParams.get('url') || '';
        if (!activeTarget?.host) return sendJson(res, 409, { error: 'No TV connected' });
        let parsed;
        try {
          parsed = new URL(rawUrl);
        } catch {
          return sendJson(res, 400, { error: 'Invalid icon URL' });
        }
        // Strictly lock proxy to ONLY the connected TV's own IP + /resources/ path (zero SSRF!)
        if (parsed.hostname !== activeTarget.host || !parsed.pathname.startsWith('/resources/')) {
          return sendJson(res, 403, { error: 'Icon proxy only allows connected TV resources' });
        }
        const transport = parsed.protocol === 'https:' ? https : http;
        await new Promise((resolve) => {
          const proxyReq = transport.get(
            parsed,
            { rejectUnauthorized: false, timeout: 4000 },
            (proxyRes) => {
              res.writeHead(proxyRes.statusCode || 200, {
                'Content-Type': proxyRes.headers['content-type'] || 'image/png',
                'Cache-Control': 'public, max-age=3600',
              });
              proxyRes.pipe(res);
              proxyRes.on('end', resolve);
            }
          );
          proxyReq.on('error', () => {
            if (!res.headersSent) res.writeHead(404);
            res.end();
            resolve();
          });
          proxyReq.on('timeout', () => {
            proxyReq.destroy();
            if (!res.headersSent) res.writeHead(504);
            res.end();
            resolve();
          });
        });
        return;
      }

      if (p === '/api/apps/launch' && req.method === 'POST') {
        const { id } = await readJsonBody(req);
        if (!id) return sendJson(res, 400, { error: 'Missing app id' });
        return sendJson(res, 200, await requireClient().launchApp(id));
      }

      if (p === '/api/inputs' && req.method === 'GET') {
        return sendJson(res, 200, await requireClient().getExternalInputs());
      }

      if (p === '/api/inputs/switch' && req.method === 'POST') {
        const { inputId } = await readJsonBody(req);
        if (!inputId) return sendJson(res, 400, { error: 'Missing inputId' });
        return sendJson(res, 200, await requireClient().switchInput(inputId));
      }

      if (p === '/api/toast' && req.method === 'POST') {
        const { message, iconData = '', iconExtension = 'png' } = await readJsonBody(req);
        if (!message) return sendJson(res, 400, { error: 'Missing toast message' });
        return sendJson(res, 200, await requireClient().createToast(message, { iconData, iconExtension }));
      }

      if (p === '/api/alert' && req.method === 'POST') {
        const { title = 'OpenLG Deck', message, buttons = ['OK', 'Dismiss'], modal = true } = await readJsonBody(req);
        if (!message) return sendJson(res, 400, { error: 'Missing alert message' });
        return sendJson(res, 200, await requireClient().createAlert({ title, message, buttons, modal }));
      }

      if (p === '/api/youtube' && req.method === 'POST') {
        const { query, url: ytUrl } = await readJsonBody(req);
        const input = String(ytUrl || query || '').trim();
        if (!input) return sendJson(res, 400, { error: 'Provide a YouTube URL, video ID, or search query' });
        return sendJson(res, 200, await requireClient().playYoutube(input));
      }

      // ▶️ YouTube Lounge (TV Link Code) — live video title, timestamp, scrubber seek & Up Next queue!
      if (p === '/api/yt-lounge/state' && req.method === 'GET') {
        const saved = await loadSavedYt();
        if (ytClient) return sendJson(res, 200, { ...ytClient.getSnapshot(), adGuard: adGuard.getConfig() });
        return sendJson(res, 200, {
          linked: Boolean(saved?.screenId),
          connected: false,
          screenName: saved?.screenName || null,
          screenId: saved?.screenId || null,
          videoId: null,
          playerState: -1,
          stateLabel: saved?.screenId ? 'Disconnected' : 'Not Linked',
          currentTime: 0,
          duration: 0,
          progressPct: 0,
          queue: [],
          nextVideo: null,
          hasNext: false,
          hasPrevious: false,
          autoplayMode: null,
          playbackSpeed: 1,
          connectedDevices: [],
          adGuard: adGuard.getConfig(),
        });
      }

      if (p === '/api/yt-lounge/ad-guard' && req.method === 'POST') {
        const body = await readJsonBody(req);
        return sendJson(res, 200, adGuard.updateConfig(body));
      }

      if (p === '/api/yt-lounge/pair' && req.method === 'POST') {
        const { code } = await readJsonBody(req);
        if (ytClient) ytClient.disconnect();
        const client = new YouTubeLoungeClient();
        const paired = await client.pairWithCode(code);
        await saveYtProfile(paired);
        wireYtClient(client);
        const snap = await client.connect();
        return sendJson(res, 200, snap);
      }

      if (p === '/api/yt-lounge/connect' && req.method === 'POST') {
        const saved = await loadSavedYt();
        if (!saved?.screenId) return sendJson(res, 404, { error: 'No saved YouTube TV link — enter the 12-digit TV code first' });
        if (ytClient) ytClient.disconnect();
        const client = new YouTubeLoungeClient(saved);
        wireYtClient(client);
        const snap = await client.connect();
        await saveYtProfile({ screenId: client.screenId, loungeToken: client.loungeToken, screenName: client.screenName });
        return sendJson(res, 200, snap);
      }

      if (p === '/api/yt-lounge/unlink' && req.method === 'POST') {
        if (ytClient) ytClient.disconnect();
        ytClient = null;
        await clearSavedYt();
        return sendJson(res, 200, { unlinked: true });
      }

      if (p === '/api/yt-lounge/control' && req.method === 'POST') {
        const { action, seconds, query, url: vidUrl } = await readJsonBody(req);
        // Auto-reconnect once if saved YouTube Lounge session dropped silently
        if (!ytClient || !ytClient.connected) {
          const saved = await loadSavedYt();
          if (saved?.screenId) {
            try {
              if (ytClient) ytClient.disconnect();
              const client = new YouTubeLoungeClient(saved);
              wireYtClient(client);
              await client.connect();
              await saveYtProfile({ screenId: client.screenId, loungeToken: client.loungeToken, screenName: client.screenName });
            } catch {
              // handled below
            }
          }
        }
        if (!ytClient || !ytClient.connected) {
          // Last-resort fallback for play/pause via LG TV pointer hardware key
          if ((action === 'pause' || action === 'play') && activeClient?.connected) {
            await activeClient.sendButton(action.toUpperCase()).catch(() => {});
            return sendJson(res, 200, { ok: true, routed: 'pointer-button', action });
          }
          return sendJson(res, 409, { error: 'YouTube Lounge not connected — link TV code or click Reconnect' });
        }
        try {
          if (action === 'play') return sendJson(res, 200, await ytClient.play());
          if (action === 'pause') return sendJson(res, 200, await ytClient.pause());
          if (action === 'next') return sendJson(res, 200, await ytClient.next());
          if (action === 'previous') return sendJson(res, 200, await ytClient.previous());
          if (action === 'skipAd') return sendJson(res, 200, await ytClient.skipAd());
          if (action === 'seek') return sendJson(res, 200, await ytClient.seekTo(seconds));
          if (action === 'playVideo') return sendJson(res, 200, await ytClient.playVideo(vidUrl || query));
          if (action === 'queueVideo') return sendJson(res, 200, await ytClient.queueVideo(vidUrl || query));
          if (action === 'removeVideo') return sendJson(res, 200, await ytClient.removeVideo(vidUrl || query));
          return sendJson(res, 400, { error: `Unknown YouTube Lounge action: ${action}` });
        } catch (err) {
          if ((action === 'pause' || action === 'play') && activeClient?.connected) {
            await activeClient.sendButton(action.toUpperCase()).catch(() => {});
            return sendJson(res, 200, { ok: true, routed: 'pointer-button-fallback', action });
          }
          throw err;
        }
      }

      if (p === '/api/epg' && req.method === 'GET') {
        const c = requireClient();
        const [cur, epg] = await Promise.all([
          c.getCurrentChannel().catch(() => ({})),
          c.getChannelProgramInfo().catch(() => ({})),
        ]);
        const parseLgTime = (str) => {
          const parts = String(str || '').split(',').map(Number);
          if (parts.length < 6 || parts.some(Number.isNaN)) return null;
          return new Date(parts[0], parts[1] - 1, parts[2], parts[3], parts[4], parts[5]);
        };
        const fmtClock = (d) =>
          d ? `${String(d.getHours()).padStart(2, '0')}:${String(d.getMinutes()).padStart(2, '0')}` : '';

        const nowMs = Date.now();
        const ch = epg.channel || {};
        const programs = (epg.programList || []).map((pr) => {
          const start = parseLgTime(pr.localStartTime || pr.startTime);
          const end = parseLgTime(pr.localEndTime || pr.endTime);
          const startMs = start?.getTime() ?? null;
          const endMs = end?.getTime() ?? null;
          const isLive = Boolean(startMs && endMs && nowMs >= startMs && nowMs < endMs);
          const isPast = Boolean(endMs && nowMs >= endMs);
          const progressPct = isLive ? Math.max(0, Math.min(100, Math.round(((nowMs - startMs) / (endMs - startMs)) * 100))) : 0;
          const durationMin = pr.duration ? Math.round(pr.duration / 60) : (startMs && endMs ? Math.round((endMs - startMs) / 60000) : null);
          const elapsedMin = isLive ? Math.max(0, Math.round((nowMs - startMs) / 60000)) : 0;
          const remainingMin = isLive ? Math.max(0, Math.round((endMs - nowMs) / 60000)) : null;
          return {
            id: pr.programId || '',
            title: pr.programName || 'Untitled',
            description: pr.description || '',
            genre: pr.genre || '',
            startTime: pr.localStartTime || pr.startTime || '',
            endTime: pr.localEndTime || pr.endTime || '',
            startClock: fmtClock(start),
            endClock: fmtClock(end),
            durationMin,
            elapsedMin,
            remainingMin,
            isLive,
            isPast,
            progressPct,
            ratingValue: pr.rating?.[0]?.ratingValue ?? null,
          };
        });
        return sendJson(res, 200, {
          channel: {
            number: cur.channelNumber || ch.channelNumber || null,
            name: cur.channelName || ch.channelName || null,
            type: cur.channelTypeName || ch.channelType || null,
            frequencyKhz: ch.Frequency || null,
            frequencyMhz: ch.Frequency ? Number((ch.Frequency / 1000).toFixed(1)) : null,
            physicalNumber: cur.physicalNumber ?? ch.physicalNumber ?? null,
            tsid: ch.TSID ?? null,
            svcid: ch.SVCID ?? null,
            onid: ch.ONID ?? null,
            isScrambled: Boolean(cur.isScrambled ?? ch.scrambled),
            isDescrambled: Boolean(cur.isDescrambled ?? ch.descrambled),
            isHevc: Boolean(cur.isHEVCChannel),
          },
          programs,
        });
      }

      // 🎬 Movie / Show Synopsis, Poster & Exact IMDb Link Lookup (Zero-key Wikipedia + Wikidata P345)
      if (p === '/api/epg/lookup' && req.method === 'GET') {
        const rawTitle = (url.searchParams.get('title') || '').trim();
        if (!rawTitle) return sendJson(res, 400, { error: 'Provide ?title=' });
        const ua = { 'User-Agent': 'OpenLGDeck/0.1 (LAN TV Remote)' };

        const fetchImdbFromWikidata = async (qid) => {
          if (!qid) return null;
          try {
            const wd = await fetch(`https://www.wikidata.org/wiki/Special:EntityData/${encodeURIComponent(qid)}.json`, { headers: ua }).then((r) => r.json());
            const imdbId = wd?.entities?.[qid]?.claims?.P345?.[0]?.mainsnak?.datavalue?.value;
            return imdbId ? { imdbId, imdbUrl: `https://www.imdb.com/title/${imdbId}/` } : null;
          } catch {
            return null;
          }
        };

        const lookupWiki = async (lang, query) => {
          // Prefer film/TV matches first so titles like "Dune" don't land on a disambiguation page!
          const queries = [lang === 'ro' ? `${query} film` : `${query} film`, query];
          for (const q of queries) {
            const searchUrl = `https://${lang}.wikipedia.org/w/api.php?action=query&list=search&srsearch=${encodeURIComponent(q)}&srlimit=5&format=json`;
            const sr = await fetch(searchUrl, { headers: ua }).then((r) => r.json());
            const hits = sr?.query?.search || [];
            for (const hit of hits) {
              const sumUrl = `https://${lang}.wikipedia.org/api/rest_v1/page/summary/${encodeURIComponent(hit.title)}`;
              const sum = await fetch(sumUrl, { headers: ua }).then((r) => r.json());
              if (!sum?.extract || sum.type === 'disambiguation' || /dezambiguizare|disambiguation/i.test(sum.description || '')) {
                continue;
              }
              const wdImdb = await fetchImdbFromWikidata(sum.wikibase_item);
              return {
                lang,
                title: sum.title || hit.title,
                description: sum.description || '',
                extract: sum.extract || '',
                thumbnail: sum.thumbnail?.source || null,
                url: sum.content_urls?.desktop?.page || null,
                imdbId: wdImdb?.imdbId || null,
                imdbUrl: wdImdb?.imdbUrl || `https://www.imdb.com/find/?q=${encodeURIComponent(rawTitle)}`,
              };
            }
          }
          return null;
        };

        let result = null;
        try {
          result = (await lookupWiki('ro', rawTitle)) || (await lookupWiki('en', rawTitle));
        } catch (err) {
          return sendJson(res, 502, { error: `Metadata lookup failed: ${err.message}` });
        }
        return sendJson(res, 200, {
          query: rawTitle,
          found: Boolean(result),
          info: result || {
            title: rawTitle,
            lang: 'en',
            description: 'Direct IMDb search',
            extract: 'No Wikipedia article matched — jump directly to IMDb search below.',
            imdbUrl: `https://www.imdb.com/find/?q=${encodeURIComponent(rawTitle)}`,
          },
        });
      }

      // 🖥️ LAN WebRTC Screen Mirror Signaling (Laptop -> LG TV Browser at /screen)
      if (p === '/api/lan-ip' && req.method === 'GET') {
        return sendJson(res, 200, { ips: getLanIpv4Candidates(), port: server.address()?.port || port });
      }
      if (p === '/api/screen/start' && req.method === 'POST') {
        const { offer, tvReceiverUrl } = await readJsonBody(req);
        if (!offer) return sendJson(res, 400, { error: 'Missing WebRTC SDP offer' });
        screenSession = { offer, answer: null, senderIce: [], tvIce: [], updatedAt: Date.now() };
        let launched = false;
        if (tvReceiverUrl && activeClient?.connected) {
          await activeClient.openUrl(tvReceiverUrl).catch(() => {});
          launched = true;
        }
        return sendJson(res, 200, { ok: true, launched });
      }
      if (p === '/api/screen/state' && req.method === 'GET') {
        return sendJson(res, 200, screenSession);
      }
      if (p === '/api/screen/answer' && req.method === 'POST') {
        const { answer } = await readJsonBody(req);
        if (!answer) return sendJson(res, 400, { error: 'Missing WebRTC SDP answer' });
        screenSession.answer = answer;
        screenSession.updatedAt = Date.now();
        return sendJson(res, 200, { ok: true });
      }
      if (p === '/api/screen/ice' && req.method === 'POST') {
        const { role, candidate } = await readJsonBody(req);
        if (candidate) {
          if (role === 'tv') screenSession.tvIce.push(candidate);
          else screenSession.senderIce.push(candidate);
        }
        return sendJson(res, 200, { ok: true });
      }
      if (p === '/api/screen/stop' && req.method === 'POST') {
        screenSession = { offer: null, answer: null, senderIce: [], tvIce: [], updatedAt: Date.now() };
        return sendJson(res, 200, { ok: true });
      }

      if (p === '/api/expert/system-apps' && req.method === 'GET') {
        const resApps = await requireClient().listAllSystemApps();
        const apps = (resApps.apps || []).map((a) => ({
          id: a.id,
          title: a.title || a.id,
          version: a.version || '',
          vendor: a.vendor || '',
          systemApp: Boolean(a.systemApp),
          type: a.type || '',
          bgRun: Boolean(a.enableBackgroundRun),
        }));
        return sendJson(res, 200, { count: apps.length, apps });
      }

      if (p === '/api/settings' && req.method === 'GET') {
        const c = requireClient();
        // Query keys safely per-key so one unsupported key on a specific LG model never 500s the whole category!
        async function safeReadKeys(category, keys) {
          const out = {};
          let permErr = null;
          await Promise.all(
            keys.map(async (k) => {
              try {
                const r = await c.getSystemSettings(category, [k]);
                if (r?.settings && k in r.settings) out[k] = r.settings[k];
              } catch (err) {
                if (/401|403|permission|denied/i.test(err.message)) permErr = err.message;
              }
            })
          );
          return { settings: out, permErr };
        }

        const [pic, snd, opt, net] = await Promise.all([
          safeReadKeys('picture', ['pictureMode', 'backlight', 'brightness', 'contrast', 'color', 'energySaving']),
          safeReadKeys('sound', ['soundMode', 'avSync', 'soundOutput']),
          safeReadKeys('option', ['country', 'storeMode', 'audioGuidance']),
          safeReadKeys('network', ['deviceName', 'wolwowlOnOff']),
        ]);

        const totalKeys =
          Object.keys(pic.settings).length +
          Object.keys(snd.settings).length +
          Object.keys(opt.settings).length +
          Object.keys(net.settings).length;
        const permErr = pic.permErr || snd.permErr || opt.permErr || net.permErr;

        return sendJson(res, 200, {
          locked: totalKeys === 0 && Boolean(permErr),
          error: totalKeys === 0 ? permErr : null,
          picture: pic.settings,
          sound: snd.settings,
          option: opt.settings,
          network: net.settings,
        });
      }

      if (p === '/api/settings' && req.method === 'POST') {
        const { category = 'picture', settings } = await readJsonBody(req);
        if (!settings || typeof settings !== 'object') return sendJson(res, 400, { error: 'Provide settings object' });
        return sendJson(res, 200, await requireClient().setSystemSettings(category, settings));
      }

      if (p === '/api/tv/status' && req.method === 'GET') {
        const c = requireClient();
        const [vol, fg, sys, sw, conn, sound] = await Promise.all([
          c.getVolume().catch(() => ({})),
          c.getForegroundApp().catch(() => ({})),
          c.getSystemInfo().catch(() => ({})),
          c.getSoftwareInfo().catch(() => ({})),
          c.getConnectionInfo().catch(() => ({})),
          c.getSoundOutput().catch(() => ({})),
        ]);
        const volume = vol.volume ?? vol.volumeStatus?.volume ?? null;
        const muted = Boolean(vol.muted ?? vol.mute ?? vol.volumeStatus?.muteStatus ?? false);
        const wifiMac = conn.wifiInfo?.macAddress || '';
        const wiredMac = conn.wiredInfo?.macAddress || '';
        const mac = wifiMac || wiredMac || sw.device_id || activeTarget?.mac || '';
        const tvModel = sys.modelName || sw.product_name || null;

        // Auto-enrich saved TV profile keyed by MAC (never overwrites a different TV sharing the same IP!)
        if (activeTarget?.host && !demo && (mac || tvModel)) {
          const normMac = normalizeMac(mac) || activeTarget.mac || '';
          const updated = await saveTvProfile(
            storePath,
            {
              profileId: activeTarget.profileId,
              host: activeTarget.host,
              mac: normMac,
              wiredMac: normalizeMac(wiredMac) || undefined,
              wifiMac: normalizeMac(wifiMac) || undefined,
              model: tvModel || activeTarget.model || undefined,
            },
            { legacyYtPath: ytStorePath }
          ).catch(() => null);
          if (updated) {
            activeTarget = {
              ...activeTarget,
              profileId: updated.id,
              mac: updated.mac || normMac,
              model: updated.model || tvModel || activeTarget.model,
              nickname: updated.nickname || activeTarget.nickname || '',
            };
          }
        }
        const profiles = await loadAllProfiles();
        const prof = activeTarget
          ? findProfile(profiles, { profileId: activeTarget.profileId, mac: activeTarget.mac, host: activeTarget.host })
          : null;
        const nickname = prof?.nickname || activeTarget?.nickname || '';

        return sendJson(res, 200, {
          volume,
          muted,
          foregroundApp: fg.appId || null,
          tvModel,
          webOsVersion: sw.major_ver ? `${sw.major_ver}.${sw.minor_ver || '0'}` : null,
          mac: mac || null,
          wifiMac: wifiMac || null,
          wiredMac: wiredMac || null,
          nickname: nickname || null,
          profileId: activeTarget?.profileId || prof?.id || null,
          soundOutput: sound.soundOutput || null,
          sleepEndsAt,
          sleepMode,
        });
      }

      if (p === '/api/saved/rename' && req.method === 'POST') {
        const { profileId, mac, host: targetHost, nickname } = await readJsonBody(req);
        const h = targetHost || activeTarget?.host || '';
        const m = normalizeMac(mac) || activeTarget?.mac || '';
        const id = profileId || activeTarget?.profileId || '';
        if ((!id && !m && !h) || !nickname) {
          return sendJson(res, 400, { error: 'Provide TV profile (or connect first) and nickname (e.g. "Living Room OLED")' });
        }
        const updated = await saveTvProfile(
          storePath,
          { profileId: id, mac: m, host: h, nickname: String(nickname).trim() },
          { legacyYtPath: ytStorePath }
        );
        if (activeTarget && (activeTarget.profileId === updated.id || activeTarget.host === updated.host)) {
          activeTarget = { ...activeTarget, profileId: updated.id, nickname: updated.nickname };
        }
        return sendJson(res, 200, { tv: updated });
      }

      if (p === '/api/audio/output' && req.method === 'POST') {
        const { output } = await readJsonBody(req);
        if (!output) return sendJson(res, 400, { error: 'Missing output (tv_speaker, external_arc, external_optical, bt_soundbar)' });
        return sendJson(res, 200, await requireClient().changeSoundOutput(output));
      }

      if (p === '/api/url' && req.method === 'POST') {
        const { url: targetUrl } = await readJsonBody(req);
        if (!targetUrl || !/^https?:\/\//i.test(targetUrl)) {
          return sendJson(res, 400, { error: 'Provide a valid http:// or https:// URL to beam to the TV' });
        }
        return sendJson(res, 200, await requireClient().openUrl(targetUrl));
      }

      if (p === '/api/sleep' && req.method === 'POST') {
        const { minutes = 0, mode = 'powerOff' } = await readJsonBody(req);
        clearSleepTimer();
        const mins = Number(minutes);
        if (!mins || mins <= 0) {
          if (activeClient?.connected) {
            await activeClient.createToast('⏱️ Sleep timer cancelled').catch(() => {});
          }
          return sendJson(res, 200, { active: false, sleepEndsAt: null });
        }
        sleepMode = mode === 'screenOff' ? 'screenOff' : 'powerOff';
        const ms = Math.min(240, mins) * 60 * 1000;
        sleepEndsAt = new Date(Date.now() + ms).toISOString();
        const c = requireClient();
        await c.createToast(`⏱️ Sleep timer set: ${mins} min (${sleepMode === 'screenOff' ? 'OLED Off' : 'Power Off'})`).catch(() => {});
        sleepTimer = setTimeout(async () => {
          sleepTimer = null;
          sleepEndsAt = null;
          if (!activeClient?.connected) return;
          if (sleepMode === 'screenOff') await activeClient.turnOffScreen().catch(() => {});
          else await activeClient.turnOff().catch(() => {});
        }, ms);
        return sendJson(res, 200, { active: true, minutes: mins, mode: sleepMode, sleepEndsAt });
      }

      if (p === '/api/macros' && req.method === 'GET') {
        await loadAllMacros();
        return sendJson(res, 200, { macros: customMacros });
      }

      if (p === '/api/macros' && req.method === 'POST') {
        await loadAllMacros();
        const body = await readJsonBody(req);
        if (!body.name || !Array.isArray(body.steps) || body.steps.length === 0) {
          return sendJson(res, 400, { error: 'Provide name and non-empty steps[]' });
        }
        const id = (body.id || body.name).toLowerCase().replace(/[^a-z0-9]+/g, '-').replace(/^-|-$/g, '') || `macro-${Date.now()}`;
        const macro = { id, name: String(body.name), description: String(body.description || 'Custom routine'), steps: body.steps, custom: true };
        customMacros = [...customMacros.filter((m) => m.id !== id), macro];
        await persistUserMacros();
        return sendJson(res, 201, { macro });
      }

      const delMacroMatch = p.match(/^\/api\/macros\/([^/]+)$/);
      if (delMacroMatch && req.method === 'DELETE') {
        await loadAllMacros();
        const id = delMacroMatch[1];
        if (BUILTIN_MACROS.some((m) => m.id === id)) {
          return sendJson(res, 400, { error: 'Built-in macros cannot be deleted' });
        }
        customMacros = customMacros.filter((m) => m.id !== id);
        await persistUserMacros();
        return sendJson(res, 200, { deleted: id });
      }

      const macroMatch = p.match(/^\/api\/macros\/([^/]+)\/run$/);
      if (macroMatch && req.method === 'POST') {
        await loadAllMacros();
        const macro = customMacros.find((m) => m.id === macroMatch[1]);
        if (!macro) return sendJson(res, 404, { error: `Macro "${macroMatch[1]}" not found` });
        return sendJson(res, 200, await runMacro(requireClient(), macro));
      }

      // --- Static Browser Deck PWA ---
      const safeRel = p === '/' ? 'index.html' : (p === '/screen' ? 'screen.html' : p.replace(/^\/+/, ''));
      const fullPath = path.resolve(PUBLIC_DIR, safeRel);
      if (!fullPath.startsWith(PUBLIC_DIR)) {
        return sendJson(res, 403, { error: 'Forbidden' });
      }
      try {
        const fileData = await fs.readFile(fullPath);
        const ext = path.extname(fullPath);
        res.writeHead(200, { 'Content-Type': MIME_TYPES[ext] || 'application/octet-stream' });
        return res.end(fileData);
      } catch {
        return sendJson(res, 404, { error: 'Not found' });
      }
    } catch (err) {
      return sendJson(res, err.statusCode || 500, { error: err.message });
    }
  });

  return {
    async start() {
      if (demo) {
        mockTv = createMockLgTv({ host: '127.0.0.1', port: 0 });
        mockInfo = await mockTv.start();
        // Auto-connect to the simulated TV for zero-friction demo magic ✨
        activeClient = new WebOsClient({ host: mockInfo.host, port: mockInfo.port });
        await activeClient.connect();
        attachLiveSubscriptions(activeClient);
        activeTarget = { host: mockInfo.host, port: mockInfo.port, simulated: true, name: mockTv.state.name };
      }

      const listenInfo = await new Promise((resolve) => {
        server.listen(port, host, () => {
          const addr = server.address();
          const done = () => resolve({ host: addr.address, port: addr.port, mockInfo });
          if (port === 0) setTimeout(done, 30);
          else done();
        });
      });

      // 🔄 Smart Multi-Home Auto-Reconnect: matches ONLY a saved LG TV actually on THIS Wi-Fi
      // (verifying hardware MAC to prevent cross-home IP collisions!), then binds ONLY that TV's YouTube Lounge!
      if (!demo) {
        (async () => {
          try {
            const profiles = await loadAllProfiles();
            const savedList = listProfilesSorted(profiles).filter((t) => t?.host && t?.clientKey);
            if (!savedList.length || activeClient?.connected) return;

            // Fast LAN SSDP scan so we prioritize whichever saved TV is alive on the current Wi-Fi
            const discovered = await discoverLgTvs({ timeoutMs: 1600 }).catch(() => []);
            const discoveredIps = new Set(discovered.map((d) => d.ip).filter(Boolean));

            // Order candidates: SSDP-seen saved TVs first, then remaining saved TVs (most recent first)
            const candidates = [
              ...savedList.filter((t) => discoveredIps.has(t.host)),
              ...savedList.filter((t) => !discoveredIps.has(t.host)),
            ];

            for (const tv of candidates) {
              if (activeClient?.connected) break;
              try {
                const tvBrand = tv.brand || (Number(tv.port) === 8001 || Number(tv.port) === 8002 ? 'samsung' : 'lg');
                const client = tvBrand === 'samsung'
                  ? new SamsungTvClient({
                      host: tv.host,
                      port: Number(tv.port || (tv.useTls === false ? 8001 : 8002)),
                      useTls: tv.useTls !== false,
                      clientKey: tv.clientKey,
                    })
                  : new WebOsClient({
                      host: tv.host,
                      port: Number(tv.port || (tv.useTls ? 3001 : 3000)),
                      useTls: Boolean(tv.useTls),
                      clientKey: tv.clientKey,
                      pairingType: tv.pairingType || 'PROMPT',
                    });
                await client.connect({ timeoutMs: 2500, authTimeoutMs: 3000 });
                const ident = await readConnectedTvIdentity(client);
                // Guard against two different homes sharing the same LAN IP (e.g. 192.168.1.42!)
                if (isDifferentHardwareMac(tv.mac, ident.mac)) {
                  client.disconnect();
                  console.log(`⚠️ Skipping ${tv.host}: hardware MAC ${ident.mac} != saved ${tv.nickname || tv.mac} (${tv.mac})`);
                  continue;
                }
                activeClient = client;
                const savedRec = await saveTvProfile(
                  storePath,
                  {
                    profileId: tv.id,
                    host: tv.host,
                    mac: ident.mac || tv.mac || '',
                    wifiMac: ident.wifiMac || tv.wifiMac || undefined,
                    wiredMac: ident.wiredMac || tv.wiredMac || undefined,
                    model: ident.model || tv.model || undefined,
                  },
                  { legacyYtPath: ytStorePath }
                ).catch(() => tv);
                activeTarget = {
                  profileId: savedRec.id || tv.id,
                  host: tv.host,
                  port: client.port,
                  useTls: client.useTls,
                  mac: savedRec.mac || ident.mac || tv.mac || '',
                  model: savedRec.model || ident.model || tv.model || '',
                  nickname: savedRec.nickname || tv.nickname || '',
                };
                attachLiveSubscriptions(client);
                console.log(`🔄 Auto-reconnected saved LG TV: ${activeTarget.nickname || tv.host} (${tv.host}:${client.port} · ${activeTarget.mac || 'MAC pending'})`);
                await syncYoutubeForActiveTv();
                break;
              } catch {
                // Not on this Wi-Fi — try next saved TV profile
              }
            }

            if (!activeClient?.connected) {
              console.log('ℹ️ No saved LG TV reachable on this Wi-Fi — staying local (YouTube Lounge will not auto-connect remotely).');
            }
          } catch (err) {
            console.log(`ℹ️ Startup multi-home auto-reconnect skipped (${err.message})`);
          }
        })();
      }

      return listenInfo;
    },
    async stop() {
      clearSleepTimer();
      adGuard.clearTimer();
      if (ytClient) ytClient.disconnect();
      for (const res of sseClients) {
        try { res.end(); } catch { /* ignore */ }
      }
      sseClients.clear();
      if (activeClient) activeClient.disconnect();
      if (mockTv) await mockTv.stop();
      return new Promise((resolve) => server.close(() => resolve()));
    },
  };
}

if (import.meta.url === `file://${process.argv[1]}`) {
  const demo = process.argv.includes('--demo');
  const port = Number(process.env.PORT || 4173);
  const host = demo ? '127.0.0.1' : (process.env.HOST || '0.0.0.0');
  const bridge = createBridgeServer({ host, port, demo });
  bridge.start().then((info) => {
    console.log(`🚀 OpenLG Deck Browser UI ready at http://127.0.0.1:${info.port}`);
    if (demo) {
      console.log(`🧪 Demo mode ON — auto-connected to Mock LG TV on ws://${info.mockInfo.host}:${info.mockInfo.port}`);
    } else {
      console.log(`📡 LAN mode ON — click "Scan LAN" in the UI to discover your LG webOS TV`);
    }
  });
}
