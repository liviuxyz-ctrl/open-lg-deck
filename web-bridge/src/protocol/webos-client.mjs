// 📺 Clean-Room LG webOS SSAP + Pointer Input Socket Client
// Speaks fluent JSON-RPC over ws://:3000 (or wss://:3001) AND newline-framed
// magic-remote pointer packets (`type:move`, `type:click`, `type:button`).
// Zero ad SDKs were harmed (or invited) in the making of this client. 🫡

import EventEmitter from 'node:events';
import { connectLiteWebSocket } from './ws-lite.mjs';

export const WEBOS_PERMISSIONS = [
  'LAUNCH',
  'LAUNCH_WEBAPP',
  'APP_TO_APP',
  'CLOSE',
  'TEST_OPEN',
  'TEST_PROTECTED',
  'CONTROL_AUDIO',
  'CONTROL_DISPLAY',
  'CONTROL_INPUT_JOYSTICK',
  'CONTROL_INPUT_MEDIA_RECORDING',
  'CONTROL_INPUT_MEDIA_PLAYBACK',
  'CONTROL_INPUT_TV',
  'CONTROL_POWER',
  'READ_APP_STATUS',
  'READ_CURRENT_CHANNEL',
  'READ_INPUT_DEVICE_LIST',
  'READ_NETWORK_STATE',
  'READ_RUNNING_APPS',
  'READ_TV_CHANNEL_LIST',
  'WRITE_NOTIFICATION_TOAST',
  'READ_POWER_STATE',
  'READ_COUNTRY_INFO',
  'CONTROL_INPUT_TEXT',
  'CONTROL_MOUSE_AND_KEYBOARD',
  'READ_INSTALLED_APPS',
  'READ_SETTINGS',
  'WRITE_SETTINGS',
  'READ_NOTIFICATIONS',
  'READ_LGE_SDX',
];

/**
 * Extract an 11-char YouTube video ID from any youtube.com, youtu.be, shorts, or raw ID string.
 */
export function extractYoutubeId(input) {
  const raw = String(input || '').trim();
  if (/^[a-zA-Z0-9_-]{11}$/.test(raw)) return raw;
  try {
    const u = new URL(raw.startsWith('http') ? raw : `https://${raw}`);
    if (u.hostname.includes('youtu.be')) {
      const id = u.pathname.replace(/^\/+/, '').split('/')[0];
      if (/^[a-zA-Z0-9_-]{11}$/.test(id)) return id;
    }
    if (u.hostname.includes('youtube.com')) {
      const v = u.searchParams.get('v');
      if (v && /^[a-zA-Z0-9_-]{11}$/.test(v)) return v;
      const m = u.pathname.match(/\/(?:shorts|embed|live)\/([a-zA-Z0-9_-]{11})/);
      if (m) return m[1];
    }
  } catch {
    // plain search query
  }
  return null;
}

/**
 * Build the standard LG webOS SSAP registration handshake payload.
 */
export function buildRegisterPayload({ clientKey = '', pairingType = 'PROMPT', forcePairing = false } = {}) {
  const payload = {
    forcePairing: Boolean(forcePairing),
    pairingType,
    manifest: {
      manifestVersion: 1,
      appVersion: '1.1.0',
      permissions: WEBOS_PERMISSIONS,
    },
  };
  if (clientKey && !forcePairing) payload['client-key'] = clientKey;
  return {
    type: 'register',
    id: 'register_0',
    payload,
  };
}

/**
 * Format a webOS Pointer Input Socket text frame.
 * Example: `type:button\nname:HOME\n\n` or `type:move\ndx:12\ndy:-4\ndown:0\n\n`
 */
export function formatPointerFrame(fields) {
  return (
    Object.entries(fields)
      .map(([k, v]) => `${k}:${v}`)
      .join('\n') + '\n\n'
  );
}

export class WebOsClient extends EventEmitter {
  constructor({ host, port = 3000, useTls = false, clientKey = '', pairingType = 'PROMPT', forcePairing = false } = {}) {
    super();
    this.host = host;
    this.port = port;
    this.useTls = useTls;
    this.clientKey = clientKey;
    this.pairingType = pairingType;
    this.forcePairing = Boolean(forcePairing);
    this.ws = null;
    this.pointerWs = null;
    this.reqSeq = 1;
    this.pending = new Map();
    this.subscriptions = new Map();
    this.connected = false;
    this.registered = false;
  }

  get wsUrl() {
    const scheme = this.useTls ? 'wss' : 'ws';
    return `${scheme}://${this.host}:${this.port}`;
  }

  async connect({ timeoutMs = 6000 } = {}) {
    this.ws = await connectLiteWebSocket(this.wsUrl, {
      rejectUnauthorized: false, // LG TVs ship self-signed LAN certs on :3001
      timeoutMs,
    });
    this.connected = true;

    this.ws.on('message', (raw) => this._handleMessage(raw));
    this.ws.on('close', () => {
      this.connected = false;
      this.registered = false;
      for (const [, p] of this.pending) {
        p.reject(new Error('TV connection closed'));
      }
      this.pending.clear();
      this.emit('disconnected');
    });
    this.ws.on('error', (err) => {
      // Avoid Node EventEmitter throwing an unhandled 'error' crash when the TV powers off (ECONNRESET)
      this.emit('socket-error', err);
      if (this.listenerCount('error') > 0) {
        this.emit('error', err);
      }
    });

    // Kick off SSAP registration handshake 🤝
    const regMsg = buildRegisterPayload({
      clientKey: this.clientKey,
      pairingType: this.pairingType,
      forcePairing: this.forcePairing,
    });

    // For PIN pairing (when we don't already have a saved client-key), resolve early
    // once the TV shows the 8-digit PIN so the UI can collect & submit it via submitPin()!
    this._registrationPromise = new Promise((resolve, reject) => {
      const timer = setTimeout(() => {
        this.pending.delete(regMsg.id);
        reject(new Error('TV pairing timed out — check the TV screen for Accept / PIN'));
      }, 60000);

      this.pending.set(regMsg.id, {
        resolve: (data) => {
          clearTimeout(timer);
          this.registered = true;
          if (data?.['client-key']) this.clientKey = data['client-key'];
          this.emit('registered', { clientKey: this.clientKey });
          resolve({ status: 'registered', clientKey: this.clientKey });
        },
        reject: (err) => {
          clearTimeout(timer);
          reject(err);
        },
      });
    });

    if (this.pairingType === 'PIN' && !this.clientKey) {
      const promptReady = new Promise((resolve) => {
        const onPrompt = (payload) => {
          this.off('registered', onReg);
          resolve({ status: 'awaiting_pin', pairingType: payload?.pairingType || 'PIN' });
        };
        const onReg = (info) => {
          this.off('prompt', onPrompt);
          resolve({ status: 'registered', clientKey: info.clientKey });
        };
        this.once('prompt', onPrompt);
        this.once('registered', onReg);
      });
      this.ws.send(JSON.stringify(regMsg));
      return await Promise.race([promptReady, this._registrationPromise]);
    }

    this.ws.send(JSON.stringify(regMsg));
    return await this._registrationPromise;
  }

  /**
   * Submit the 8-digit PIN shown on the LG TV screen and wait for `registered` + `client-key`.
   */
  async completePinPairing(pin) {
    await this.submitPin(pin);
    if (this.registered) return { status: 'registered', clientKey: this.clientKey };
    return await this._registrationPromise;
  }

  _handleMessage(raw) {
    let msg;
    try {
      msg = JSON.parse(String(raw));
    } catch {
      return;
    }

    if (msg.type === 'response' && msg.id === 'register_0' && msg.payload?.pairingType) {
      // TV is showing the Accept prompt or PIN dialog!
      this.emit('prompt', msg.payload);
      return;
    }

    if (msg.type === 'registered') {
      const entry = this.pending.get(msg.id);
      if (entry) {
        this.pending.delete(msg.id);
        entry.resolve(msg.payload);
      }
      return;
    }

    if (msg.type === 'response') {
      const entry = this.pending.get(msg.id);
      if (entry) {
        this.pending.delete(msg.id);
        entry.resolve(msg.payload);
      }
      const sub = this.subscriptions.get(msg.id);
      if (sub) {
        try { sub(msg.payload); } catch { /* never crash listener loop */ }
      }
      this.emit('response', msg);
      return;
    }

    if (msg.type === 'error') {
      const entry = this.pending.get(msg.id);
      const err = new Error(msg.error || 'webOS SSAP error');
      if (entry) {
        this.pending.delete(msg.id);
        entry.reject(err);
      }
      this.emit('ssap-error', msg);
    }
  }

  request(uri, payload = {}, { timeoutMs = 5000 } = {}) {
    if (!this.ws || !this.connected) {
      return Promise.reject(new Error('Not connected to an LG TV'));
    }
    const id = `req_${this.reqSeq++}`;
    return new Promise((resolve, reject) => {
      const timer = setTimeout(() => {
        this.pending.delete(id);
        reject(new Error(`SSAP request timeout for ${uri}`));
      }, timeoutMs);

      this.pending.set(id, {
        resolve: (res) => {
          clearTimeout(timer);
          resolve(res);
        },
        reject: (err) => {
          clearTimeout(timer);
          reject(err);
        },
      });

      this.ws.send(JSON.stringify({ id, type: 'request', uri, payload }));
    });
  }

  // --- High-level LG webOS commands (all mapped cleanly from open SSAP spec!) ---
  submitPin(pin) { return this.request('ssap://pairing/setPin', { pin: String(pin) }); }

  // 🔊 Audio & Output Switcher (TV Speaker / HDMI eARC / Optical / Bluetooth!)
  getVolume() { return this.request('ssap://audio/getVolume'); }
  setVolume(volume) { return this.request('ssap://audio/setVolume', { volume: Math.max(0, Math.min(100, Number(volume))) }); }
  volumeUp() { return this.request('ssap://audio/volumeUp'); }
  volumeDown() { return this.request('ssap://audio/volumeDown'); }
  getMute() { return this.request('ssap://audio/getMute'); }
  setMute(mute) { return this.request('ssap://audio/setMute', { mute: Boolean(mute) }); }
  getSoundOutput() { return this.request('ssap://audio/getSoundOutput'); }
  changeSoundOutput(output) { return this.request('ssap://audio/changeSoundOutput', { output: String(output) }); }

  // 🩺 TV Info, MAC Address, Services & Live Foreground App
  getSystemInfo() { return this.request('ssap://system/getSystemInfo'); }
  getSoftwareInfo() { return this.request('ssap://com.webos.service.update/getCurrentSWInformation'); }
  getConnectionInfo() { return this.request('ssap://com.webos.service.connectionmanager/getinfo'); }
  getServiceList() { return this.request('ssap://api/getServiceList'); }
  getForegroundApp() { return this.request('ssap://com.webos.applicationManager/getForegroundAppInfo'); }

  // ⚡ Power & OLED Burn-In Saver!
  getPowerState() { return this.request('ssap://com.webos.service.tvpower/power/getPowerState'); }
  turnOff() { return this.request('ssap://system/turnOff'); }
  turnOffScreen() { return this.request('ssap://com.webos.service.tvpower/power/turnOffScreen', { standbyMode: 'active' }); }
  turnOnScreen() { return this.request('ssap://com.webos.service.tvpower/power/turnOnScreen', { standbyMode: 'active' }); }

  // 📺 Channels, Live EPG Program Guide & HDMI Inputs
  channelUp() { return this.request('ssap://tv/channelUp'); }
  channelDown() { return this.request('ssap://tv/channelDown'); }
  getCurrentChannel() { return this.request('ssap://tv/getCurrentChannel'); }
  getChannelProgramInfo() { return this.request('ssap://tv/getChannelProgramInfo'); }
  getChannelList() { return this.request('ssap://tv/getChannelList'); }
  openChannel({ channelId, channelNumber } = {}) {
    const payload = {};
    if (channelId) payload.channelId = String(channelId);
    if (channelNumber) payload.channelNumber = String(channelNumber);
    return this.request('ssap://tv/openChannel', payload);
  }
  getExternalInputs() { return this.request('ssap://tv/getExternalInputList'); }
  switchInput(inputId) { return this.request('ssap://tv/switchInput', { inputId }); }

  // 🔔 Live SSAP Push Subscriptions (instant updates when someone presses the physical remote!)
  subscribe(uri, payload = {}, onEvent = () => {}) {
    if (!this.ws || !this.connected) return null;
    const id = `sub_${this.reqSeq++}`;
    this.subscriptions.set(id, onEvent);
    this.ws.send(JSON.stringify({ id, type: 'subscribe', uri, payload }));
    return id;
  }

  // 🚀 Apps, Hidden/System Apps, Native YouTube Player & Beam URL
  listApps() { return this.request('ssap://com.webos.applicationManager/listLaunchPoints'); }
  listAllSystemApps() { return this.request('ssap://com.webos.applicationManager/listApps'); }
  launchApp(id, params = {}) { return this.request('ssap://system.launcher/launch', { id, params }); }
  closeApp(id) { return this.request('ssap://system.launcher/close', { id }); }
  openUrl(target) { return this.request('ssap://system.launcher/open', { target: String(target) }); }

  playYoutube(urlOrQuery) {
    const videoId = extractYoutubeId(urlOrQuery);
    const contentTarget = videoId
      ? `https://www.youtube.com/tv?v=${videoId}`
      : `https://www.youtube.com/tv#/results?q=${encodeURIComponent(String(urlOrQuery || '').trim())}`;
    return this.launchApp('youtube.leanback.v4', { contentTarget });
  }

  // 🎨 Picture & Sound Settings (requires READ_SETTINGS / WRITE_SETTINGS paired client-key)
  getSystemSettings(category, keys) {
    return this.request('ssap://settings/getSystemSettings', { category, keys });
  }
  setSystemSettings(category, settings) {
    return this.request('ssap://settings/setSystemSettings', { category, settings });
  }

  // ⏯️ Media Transport
  play() { return this.request('ssap://media.controls/play'); }
  pause() { return this.request('ssap://media.controls/pause'); }
  stop() { return this.request('ssap://media.controls/stop'); }
  rewind() { return this.request('ssap://media.controls/rewind'); }
  fastForward() { return this.request('ssap://media.controls/fastForward'); }

  // ⌨️ Remote Keyboard (IME)
  insertText(text, replace = 0) { return this.request('ssap://com.webos.service.ime/insertText', { text: String(text), replace }); }
  deleteCharacters(count = 1) { return this.request('ssap://com.webos.service.ime/deleteCharacters', { count: Number(count) }); }
  sendEnterKey() { return this.request('ssap://com.webos.service.ime/sendEnterKey'); }

  // 🍕 Fun Extensions: Custom-Icon Toasts & Interactive TV Dialogs (createAlert)!
  createToast(message, { iconData = '', iconExtension = 'png' } = {}) {
    const payload = { message: String(message) };
    if (iconData) {
      payload.iconData = String(iconData).replace(/^data:image\/[a-z+]+;base64,/i, '');
      payload.iconExtension = iconExtension;
    }
    return this.request('ssap://system.notifications/createToast', payload);
  }

  createAlert({ title = 'OpenLG Deck', message, buttons = [{ label: 'OK' }], modal = true } = {}) {
    const formattedButtons = buttons.map((b) =>
      typeof b === 'string' ? { label: b, focus: false } : { label: b.label || 'OK', focus: Boolean(b.focus), ...(b.onClick ? { onClick: b.onClick, params: b.params || {} } : {}) }
    );
    if (formattedButtons.length > 0 && !formattedButtons.some((b) => b.focus)) {
      formattedButtons[0].focus = true;
    }
    return this.request('ssap://system.notifications/createAlert', {
      title: String(title),
      message: String(message),
      modal: Boolean(modal),
      buttons: formattedButtons,
    });
  }

  // 🖱️ Pointer Input Socket (Trackpad + Hardware Buttons like HOME/BACK/UP/DOWN/LEFT/RIGHT/ENTER)
  async ensurePointerSocket(forceFresh = false) {
    if (forceFresh && this.pointerWs) {
      try { this.pointerWs.close(); } catch {}
      this.pointerWs = null;
    }
    if (this.pointerWs && this.pointerWs.open && !this.pointerWs.socket?.destroyed) {
      return this.pointerWs;
    }
    const res = await this.request('ssap://com.webos.service.networkinput/getPointerInputSocket');
    if (!res?.socketPath) throw new Error('TV did not return a pointer socketPath');
    this.pointerWs = await connectLiteWebSocket(res.socketPath, { rejectUnauthorized: false });
    const pingTimer = setInterval(() => {
      if (!this.pointerWs || !this.pointerWs.open) {
        clearInterval(pingTimer);
        return;
      }
      this.pointerWs.ping();
    }, 20000);
    pingTimer.unref?.();
    this.pointerWs.on('close', () => {
      clearInterval(pingTimer);
      this.pointerWs = null;
    });
    this.pointerWs.on('error', () => {
      clearInterval(pingTimer);
      this.pointerWs = null;
    });
    return this.pointerWs;
  }

  async _sendPointerFrame(frame) {
    try {
      const pws = await this.ensurePointerSocket(false);
      pws.send(frame);
    } catch {
      // Transparently re-acquire pointer socket once if TV silently dropped an idle socket
      const pws = await this.ensurePointerSocket(true);
      pws.send(frame);
    }
  }

  async sendButton(name) {
    await this._sendPointerFrame(formatPointerFrame({ type: 'button', name: String(name).toUpperCase() }));
    return { button: String(name).toUpperCase() };
  }

  async movePointer(dx, dy, down = 0) {
    await this._sendPointerFrame(formatPointerFrame({ type: 'move', dx: Math.round(dx), dy: Math.round(dy), down: down ? 1 : 0 }));
    return { dx: Math.round(dx), dy: Math.round(dy) };
  }

  async clickPointer() {
    await this._sendPointerFrame(formatPointerFrame({ type: 'click' }));
    return { clicked: true };
  }

  async scrollPointer(dx, dy) {
    await this._sendPointerFrame(formatPointerFrame({ type: 'scroll', dx: Math.round(dx), dy: Math.round(dy) }));
    return { dx: Math.round(dx), dy: Math.round(dy) };
  }

  disconnect() {
    if (this.pointerWs) this.pointerWs.close();
    if (this.ws) this.ws.close();
    this.connected = false;
    this.registered = false;
  }
}
