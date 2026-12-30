// 🧪 Offline Mock LG webOS Smart TV Simulator
// No LG TV in your office? No problem! This tiny server speaks real LG webOS SSAP
// AND the secondary Pointer Input Socket so you can test every button, trackpad swipe,
// toast popup, OLED screen-off, and macro live in your browser or CI! 📺✨

import http from 'node:http';
import { acceptLiteWebSocket } from '../protocol/ws-lite.mjs';

export function createMockLgTv({ host = '127.0.0.1', port = 0, name = 'LG OLED C4 (Simulated)' } = {}) {
  const state = {
    name,
    mac: 'AA:BB:CC:11:22:33',
    powerOn: true,
    screenOn: true,
    volume: 24,
    muted: false,
    soundOutput: 'tv_speaker',
    channel: 7,
    activeInput: 'HDMI_1',
    activeApp: 'com.webos.app.livetv',
    lastOpenedUrl: null,
    playback: 'playing',
    keyboardText: '',
    pointer: { x: 960, y: 540 },
    lastButton: null,
    toasts: [],
    alerts: [],
    lastYoutubeTarget: null,
    settings: {
      picture: { pictureMode: 'cinema', backlight: 75, brightness: 50, contrast: 85, color: 55 },
      sound: { soundMode: 'standard' },
    },
    clientKey: 'mock-lg-client-key-9001',
    pairingPin: '12345678',
    awaitingPinRegId: null,
    apps: [
      { id: 'youtube.leanback.v4', title: 'YouTube', icon: '▶️' },
      { id: 'netflix', title: 'Netflix', icon: '🎬' },
      { id: 'spotify-beehive', title: 'Spotify', icon: '🎵' },
      { id: 'cdp-30', title: 'Plex', icon: '🍿' },
      { id: 'com.webos.app.browser', title: 'Web Browser', icon: '🌐' },
      { id: 'com.webos.app.livetv', title: 'Live TV', icon: '📺' },
    ],
    inputs: [
      { id: 'HDMI_1', label: 'HDMI 1 · PS5 / Console', connected: true },
      { id: 'HDMI_2', label: 'HDMI 2 · Apple TV / HTPC', connected: true },
      { id: 'HDMI_3', label: 'HDMI 3 · eARC Soundbar', connected: true },
      { id: 'HDMI_4', label: 'HDMI 4 · Free', connected: false },
    ],
    eventLog: [],
  };

  function logEvent(evt) {
    state.eventLog.unshift({ ts: new Date().toISOString(), ...evt });
    if (state.eventLog.length > 40) state.eventLog.length = 40;
  }

  let actualPort = port;

  const server = http.createServer((req, res) => {
    res.writeHead(200, { 'Content-Type': 'application/json' });
    res.end(JSON.stringify({ ok: true, tv: state.name }));
  });

  server.on('upgrade', (req, socket, head) => {
    const ws = acceptLiteWebSocket(req, socket, head);
    if (!ws) return;

    // Secondary Pointer Input Socket (`/resources/pointer`)
    if (req.url?.startsWith('/resources/pointer')) {
      ws.on('message', (raw) => {
        const text = String(raw);
        const fields = {};
        for (const line of text.split(/\r?\n/)) {
          const idx = line.indexOf(':');
          if (idx > 0) fields[line.slice(0, idx).trim()] = line.slice(idx + 1).trim();
        }
        if (fields.type === 'button') {
          state.lastButton = fields.name;
          logEvent({ kind: 'button', name: fields.name });
        } else if (fields.type === 'move') {
          state.pointer.x = Math.max(0, Math.min(1920, state.pointer.x + Number(fields.dx || 0)));
          state.pointer.y = Math.max(0, Math.min(1080, state.pointer.y + Number(fields.dy || 0)));
          logEvent({ kind: 'move', dx: Number(fields.dx || 0), dy: Number(fields.dy || 0), x: state.pointer.x, y: state.pointer.y });
        } else if (fields.type === 'click') {
          logEvent({ kind: 'click', x: state.pointer.x, y: state.pointer.y });
        } else if (fields.type === 'scroll') {
          logEvent({ kind: 'scroll', dx: Number(fields.dx || 0), dy: Number(fields.dy || 0) });
        }
      });
      return;
    }

    // Main SSAP Control Socket
    ws.on('message', (raw) => {
      let msg;
      try {
        msg = JSON.parse(String(raw));
      } catch {
        return;
      }

      if (msg.type === 'register') {
        const pairingType = msg.payload?.pairingType || 'PROMPT';
        const suppliedKey = msg.payload?.['client-key'];
        logEvent({ kind: 'register', pairingType });
        ws.send(JSON.stringify({ type: 'response', id: msg.id, payload: { pairingType, returnValue: true } }));
        if (pairingType === 'PIN' && suppliedKey !== state.clientKey) {
          // Hold registration until the client submits the 8-digit PIN shown on screen!
          state.awaitingPinRegId = msg.id;
          return;
        }
        ws.send(JSON.stringify({ type: 'registered', id: msg.id, payload: { 'client-key': state.clientKey } }));
        return;
      }

      if (msg.type === 'subscribe') {
        const { id, uri } = msg;
        if (uri === 'ssap://audio/getVolume') {
          ws.send(JSON.stringify({ type: 'response', id, payload: { returnValue: true, subscribed: true, volume: state.volume, muted: state.muted } }));
        } else if (uri === 'ssap://com.webos.applicationManager/getForegroundAppInfo') {
          ws.send(JSON.stringify({ type: 'response', id, payload: { returnValue: true, subscribed: true, appId: state.activeApp } }));
        } else if (uri === 'ssap://tv/getCurrentChannel') {
          ws.send(JSON.stringify({ type: 'response', id, payload: { returnValue: true, subscribed: true, channelNumber: String(state.channel), channelName: `Demo HD ${state.channel}` } }));
        } else {
          ws.send(JSON.stringify({ type: 'response', id, payload: { returnValue: true, subscribed: true } }));
        }
        return;
      }

      if (msg.type !== 'request') return;
      const { id, uri, payload = {} } = msg;
      const reply = (body) => ws.send(JSON.stringify({ type: 'response', id, payload: { returnValue: true, ...body } }));

      switch (uri) {
        case 'ssap://audio/getVolume':
          return reply({ volume: state.volume, muted: state.muted });
        case 'ssap://audio/setVolume':
          state.volume = Math.max(0, Math.min(100, Number(payload.volume ?? state.volume)));
          logEvent({ kind: 'volume', volume: state.volume });
          return reply({ volume: state.volume });
        case 'ssap://audio/volumeUp':
          state.volume = Math.min(100, state.volume + 1);
          logEvent({ kind: 'volume', volume: state.volume });
          return reply({ volume: state.volume });
        case 'ssap://audio/volumeDown':
          state.volume = Math.max(0, state.volume - 1);
          logEvent({ kind: 'volume', volume: state.volume });
          return reply({ volume: state.volume });
        case 'ssap://audio/getMute':
          return reply({ mute: state.muted });
        case 'ssap://audio/setMute':
          state.muted = Boolean(payload.mute);
          logEvent({ kind: 'mute', muted: state.muted });
          return reply({ mute: state.muted });
        case 'ssap://audio/getSoundOutput':
          return reply({ soundOutput: state.soundOutput });
        case 'ssap://audio/changeSoundOutput':
          state.soundOutput = String(payload.output || 'tv_speaker');
          logEvent({ kind: 'soundOutput', soundOutput: state.soundOutput });
          return reply({ soundOutput: state.soundOutput });
        case 'ssap://system/getSystemInfo':
          return reply({ modelName: 'OLED55C4PUA', receiverType: 'atsc' });
        case 'ssap://com.webos.service.update/getCurrentSWInformation':
          return reply({ product_name: state.name, major_ver: '24', minor_ver: '1.0', country: 'US', device_id: state.mac });
        case 'ssap://com.webos.service.connectionmanager/getinfo':
          return reply({ wifiInfo: { macAddress: state.mac }, wiredInfo: { macAddress: 'AA:BB:CC:11:22:34' } });
        case 'ssap://com.webos.applicationManager/getForegroundAppInfo':
          return reply({ appId: state.activeApp });
        case 'ssap://system.launcher/open':
          state.lastOpenedUrl = String(payload.target || '');
          state.activeApp = 'com.webos.app.browser';
          logEvent({ kind: 'openUrl', url: state.lastOpenedUrl });
          return reply({ target: state.lastOpenedUrl });
        case 'ssap://system.launcher/close':
          logEvent({ kind: 'closeApp', id: payload.id });
          return reply({ id: payload.id });
        case 'ssap://com.webos.service.tvpower/power/getPowerState':
          return reply({ state: state.powerOn ? (state.screenOn ? 'Active' : 'Screen Off') : 'Standby' });
        case 'ssap://system/turnOff':
          state.powerOn = false;
          state.screenOn = false;
          logEvent({ kind: 'power', powerOn: false });
          return reply({});
        case 'ssap://com.webos.service.tvpower/power/turnOffScreen':
          state.screenOn = false;
          logEvent({ kind: 'screen', screenOn: false });
          return reply({});
        case 'ssap://com.webos.service.tvpower/power/turnOnScreen':
          state.powerOn = true;
          state.screenOn = true;
          logEvent({ kind: 'screen', screenOn: true });
          return reply({});
        case 'ssap://tv/channelUp':
          state.channel += 1;
          logEvent({ kind: 'channel', channel: state.channel });
          return reply({ channel: state.channel });
        case 'ssap://tv/channelDown':
          state.channel = Math.max(1, state.channel - 1);
          logEvent({ kind: 'channel', channel: state.channel });
          return reply({ channel: state.channel });
        case 'ssap://tv/getCurrentChannel':
          return reply({
            channelId: `mock_ch_${state.channel}`,
            channelNumber: String(state.channel),
            channelName: `Demo HD ${state.channel}`,
            channelTypeName: 'Cable Digital TV',
            physicalNumber: 54,
            isScrambled: false,
          });
        case 'ssap://tv/getChannelProgramInfo':
          return reply({
            channel: { channelId: `mock_ch_${state.channel}`, channelName: `Demo HD ${state.channel}`, Frequency: 474000, DTV: true },
            programList: [{ programName: 'Simulated Tech Documentary', startTime: '2026,12,28,22,00,00', endTime: '2026,12,28,23,00,00' }],
          });
        case 'ssap://tv/getChannelList':
          return reply({
            channelListCount: 3,
            channelList: [
              { channelId: 'mock_ch_1', channelNumber: '1', channelName: 'Demo News HD', channelType: 'Cable Digital TV' },
              { channelId: 'mock_ch_7', channelNumber: '7', channelName: 'Demo HD 7', channelType: 'Cable Digital TV' },
              { channelId: 'mock_ch_42', channelNumber: '42', channelName: 'Sci-Fi 4K', channelType: 'Cable Digital TV' },
            ],
          });
        case 'ssap://tv/openChannel': {
          const num = Number(payload.channelNumber || String(payload.channelId || '').replace(/\D+/g, '')) || state.channel;
          state.channel = num;
          logEvent({ kind: 'openChannel', channel: state.channel });
          return reply({ channel: state.channel });
        }
        case 'ssap://api/getServiceList':
          return reply({
            services: [
              { name: 'api', version: 1 },
              { name: 'audio', version: 1 },
              { name: 'media.controls', version: 1 },
              { name: 'pairing', version: 1 },
              { name: 'system', version: 1 },
              { name: 'tv', version: 1 },
            ],
          });
        case 'ssap://tv/getExternalInputList':
          return reply({ devices: state.inputs });
        case 'ssap://tv/switchInput':
          state.activeInput = payload.inputId || state.activeInput;
          state.activeApp = `com.webos.app.${state.activeInput.toLowerCase()}`;
          logEvent({ kind: 'input', inputId: state.activeInput });
          return reply({ inputId: state.activeInput });
        case 'ssap://com.webos.applicationManager/listLaunchPoints':
          return reply({ launchPoints: state.apps });
        case 'ssap://com.webos.applicationManager/listApps':
          return reply({
            apps: [
              ...state.apps.map((a) => ({ id: a.id, title: a.title, version: '2.0.0', vendor: 'Partner', systemApp: false })),
              { id: 'com.webos.app.home', title: 'Home Launcher', version: '24.1.0', vendor: 'LG Electronics', systemApp: true },
              { id: 'com.webos.app.settings', title: 'Settings', version: '24.1.0', vendor: 'LG Electronics', systemApp: true },
            ],
          });
        case 'ssap://system.launcher/launch':
          state.activeApp = payload.id || state.activeApp;
          if (payload.id === 'youtube.leanback.v4' && payload.params?.contentTarget) {
            state.lastYoutubeTarget = payload.params.contentTarget;
          }
          logEvent({ kind: 'launch', appId: state.activeApp, params: payload.params });
          return reply({ id: state.activeApp });
        case 'ssap://settings/getSystemSettings': {
          const cat = state.settings[payload.category] || {};
          return reply({ category: payload.category, settings: cat });
        }
        case 'ssap://settings/setSystemSettings': {
          const cat = payload.category || 'picture';
          state.settings[cat] = { ...(state.settings[cat] || {}), ...(payload.settings || {}) };
          logEvent({ kind: 'settings', category: cat, settings: payload.settings });
          return reply({ category: cat, settings: state.settings[cat] });
        }
        case 'ssap://system.notifications/createAlert': {
          const alert = { id: `alert_${Date.now()}`, title: payload.title, message: payload.message, buttons: payload.buttons || [] };
          state.alerts.unshift(alert);
          logEvent({ kind: 'alert', ...alert });
          return reply({ alertId: alert.id });
        }
        case 'ssap://media.controls/play':
        case 'ssap://media.controls/pause':
        case 'ssap://media.controls/stop':
        case 'ssap://media.controls/rewind':
        case 'ssap://media.controls/fastForward': {
          const action = uri.split('/').pop();
          state.playback = action;
          logEvent({ kind: 'media', action });
          return reply({ playback: action });
        }
        case 'ssap://com.webos.service.ime/insertText':
          state.keyboardText += String(payload.text || '');
          logEvent({ kind: 'ime', text: payload.text, buffer: state.keyboardText });
          return reply({ text: state.keyboardText });
        case 'ssap://com.webos.service.ime/deleteCharacters': {
          const n = Math.max(1, Number(payload.count || 1));
          state.keyboardText = state.keyboardText.slice(0, -n);
          logEvent({ kind: 'ime-delete', count: n, buffer: state.keyboardText });
          return reply({ text: state.keyboardText });
        }
        case 'ssap://com.webos.service.ime/sendEnterKey':
          logEvent({ kind: 'ime-enter', submitted: state.keyboardText });
          state.keyboardText = '';
          return reply({});
        case 'ssap://system.notifications/createToast': {
          const toast = { id: `toast_${Date.now()}`, message: String(payload.message || ''), ts: new Date().toISOString() };
          state.toasts.unshift(toast);
          if (state.toasts.length > 10) state.toasts.length = 10;
          logEvent({ kind: 'toast', message: toast.message });
          return reply({ toastId: toast.id });
        }
        case 'ssap://pairing/setPin': {
          logEvent({ kind: 'pin', pin: payload.pin });
          if (String(payload.pin) !== state.pairingPin) {
            return ws.send(JSON.stringify({ type: 'error', id, error: '403 Invalid PIN code' }));
          }
          reply({ paired: true });
          if (state.awaitingPinRegId) {
            const regId = state.awaitingPinRegId;
            state.awaitingPinRegId = null;
            ws.send(JSON.stringify({ type: 'registered', id: regId, payload: { 'client-key': state.clientKey } }));
          }
          return;
        }
        case 'ssap://com.webos.service.networkinput/getPointerInputSocket':
          return reply({ socketPath: `ws://${host}:${actualPort}/resources/pointer` });
        default:
          return ws.send(JSON.stringify({ type: 'error', id, error: `404 Unknown SSAP URI: ${uri}` }));
      }
    });
  });

  return {
    state,
    start() {
      return new Promise((resolve) => {
        server.listen(port, host, () => {
          actualPort = server.address().port;
          // Brief settle for WSL2 mirrored-loopback ephemeral port registration
          setTimeout(() => resolve({ host, port: actualPort }), 30);
        });
      });
    },
    stop() {
      return new Promise((resolve) => server.close(() => resolve()));
    },
  };
}

// Allow standalone launch: `npm run sim`
if (import.meta.url === `file://${process.argv[1]}`) {
  const tv = createMockLgTv({ port: Number(process.env.MOCK_TV_PORT || 3000) });
  tv.start().then(({ host, port }) => {
    console.log(`📺 Mock LG webOS TV listening on ws://${host}:${port}`);
  });
}
