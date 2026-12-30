// 📺 Zero-Dependency Samsung Tizen Smart TV Wi-Fi Client
// Speaks Samsung's official LAN WebSocket Remote API:
//   - 2018+ Tizen (TokenAuthSupport=true): wss://<ip>:8002/api/v2/channels/samsung.remote.control?name=<b64>&token=<token>
//   - 2016–2017 Tizen:                      ws://<ip>:8001/api/v2/channels/samsung.remote.control?name=<b64>
// Exposes the exact same high-level interface as WebOsClient so OpenLG Deck's Browser UI,
// REST bridge, Macros, and 21-tool MCP server control LG webOS & Samsung Tizen seamlessly! 🚀

import EventEmitter from 'node:events';
import { connectLiteWebSocket } from './ws-lite.mjs';
import { extractYoutubeId } from './webos-client.mjs';

export const SAMSUNG_KEY_MAP = {
  UP: 'KEY_UP',
  DOWN: 'KEY_DOWN',
  LEFT: 'KEY_LEFT',
  RIGHT: 'KEY_RIGHT',
  ENTER: 'KEY_ENTER',
  OK: 'KEY_ENTER',
  BACK: 'KEY_RETURN',
  RETURN: 'KEY_RETURN',
  EXIT: 'KEY_EXIT',
  HOME: 'KEY_HOME',
  MENU: 'KEY_MENU',
  INFO: 'KEY_INFO',
  LIST: 'KEY_GUIDE',
  GUIDE: 'KEY_GUIDE',
  SOURCE: 'KEY_SOURCE',
  POWER: 'KEY_POWER',
  VOLUMEUP: 'KEY_VOLUP',
  VOLUMEDOWN: 'KEY_VOLDOWN',
  MUTE: 'KEY_MUTE',
  CHANNELUP: 'KEY_CHUP',
  CHANNELDOWN: 'KEY_CHDOWN',
  PLAY: 'KEY_PLAY',
  PAUSE: 'KEY_PAUSE',
  STOP: 'KEY_STOP',
  REWIND: 'KEY_REWIND',
  FASTFORWARD: 'KEY_FF',
  RED: 'KEY_RED',
  GREEN: 'KEY_GREEN',
  YELLOW: 'KEY_YELLOW',
  BLUE: 'KEY_BLUE',
  '0': 'KEY_0',
  '1': 'KEY_1',
  '2': 'KEY_2',
  '3': 'KEY_3',
  '4': 'KEY_4',
  '5': 'KEY_5',
  '6': 'KEY_6',
  '7': 'KEY_7',
  '8': 'KEY_8',
  '9': 'KEY_9',
};

export const SAMSUNG_BUILTIN_APPS = [
  { id: '111299001912', title: 'YouTube', icon: '▶' },
  { id: '3201907018807', title: 'Netflix', icon: 'N' },
  { id: '3201910019365', title: 'Prime Video', icon: 'P' },
  { id: '3201901017640', title: 'Disney+', icon: 'D+' },
  { id: '3201606009684', title: 'Spotify', icon: '♫' },
  { id: '3201807016597', title: 'Apple TV', icon: 'tv' },
  { id: 'org.tizen.browser', title: 'Web Browser', icon: '🌐' },
];

export const SAMSUNG_INPUTS = [
  { id: 'KEY_SOURCE', label: 'Source Menu', connected: true },
  { id: 'KEY_HDMI', label: 'Cycle HDMI', connected: true },
  { id: 'KEY_HDMI1', label: 'HDMI 1', connected: true },
  { id: 'KEY_HDMI2', label: 'HDMI 2', connected: true },
  { id: 'KEY_HDMI3', label: 'HDMI 3', connected: true },
  { id: 'KEY_HDMI4', label: 'HDMI 4', connected: true },
  { id: 'KEY_TV', label: 'Live TV', connected: true },
];

export function mapToSamsungKey(name) {
  const upper = String(name || '').trim().toUpperCase();
  if (upper.startsWith('KEY_')) return upper;
  return SAMSUNG_KEY_MAP[upper] || `KEY_${upper}`;
}

export function buildSamsungKeyPayload(key) {
  return {
    method: 'ms.remote.control',
    params: {
      Cmd: 'Click',
      DataOfCmd: mapToSamsungKey(key),
      Option: 'false',
      TypeOfRemote: 'SendRemoteKey',
    },
  };
}

/**
 * Probe Samsung Tizen REST info endpoint (`http://<ip>:8001/api/v2/`).
 * Returns modelName, wifiMac, TokenAuthSupport, PowerState, OS, etc. — zero auth needed!
 */
export async function fetchSamsungDeviceInfo(host, { timeoutMs = 1800 } = {}) {
  const ac = new AbortController();
  const timer = setTimeout(() => ac.abort(), timeoutMs);
  try {
    const res = await fetch(`http://${host}:8001/api/v2/`, { signal: ac.signal });
    if (!res.ok) return null;
    const data = await res.json();
    const dev = data?.device || {};
    return {
      name: data.name || dev.name || `Samsung TV (${host})`,
      modelName: dev.modelName || data.name || 'Samsung Tizen TV',
      wifiMac: dev.wifiMac || '',
      os: dev.OS || 'Tizen',
      powerState: dev.PowerState || 'on',
      tokenAuthSupport: String(dev.TokenAuthSupport).toLowerCase() === 'true',
      frameTvSupport: String(dev.FrameTVSupport).toLowerCase() === 'true',
      raw: data,
    };
  } catch {
    return null;
  } finally {
    clearTimeout(timer);
  }
}

export class SamsungTvClient extends EventEmitter {
  constructor({ host, port, useTls = true, clientKey = '', appName = 'OpenLG Deck' } = {}) {
    super();
    this.brand = 'samsung';
    this.host = host;
    this.useTls = Boolean(useTls);
    this.port = Number(port || (this.useTls ? 8002 : 8001));
    this.clientKey = clientKey || ''; // Samsung calls this `token`
    this.appName = appName;
    this.ws = null;
    this.connected = false;
    this.registered = false;
    this.deviceInfo = null;
    this._pingTimer = null;
  }

  get wsUrl() {
    const scheme = this.useTls ? 'wss' : 'ws';
    const b64Name = Buffer.from(this.appName, 'utf8').toString('base64');
    const tokenPart = this.clientKey ? `&token=${encodeURIComponent(this.clientKey)}` : '';
    return `${scheme}://${this.host}:${this.port}/api/v2/channels/samsung.remote.control?name=${encodeURIComponent(b64Name)}${tokenPart}`;
  }

  async connect({ timeoutMs = 6000, authTimeoutMs = 45000 } = {}) {
    this.deviceInfo = await fetchSamsungDeviceInfo(this.host, { timeoutMs: Math.min(2000, timeoutMs) }).catch(() => null);
    // Auto-select :8001 vs :8002 when TV explicitly advertises TokenAuthSupport
    if (this.deviceInfo && !this.deviceInfo.tokenAuthSupport && this.port === 8002) {
      this.useTls = false;
      this.port = 8001;
    }

    this.ws = await connectLiteWebSocket(this.wsUrl, {
      rejectUnauthorized: false,
      timeoutMs,
    });
    this.connected = true;

    this._pingTimer = setInterval(() => {
      if (this.ws?.open) this.ws.ping();
    }, 20000);
    this._pingTimer.unref?.();

    return new Promise((resolve, reject) => {
      let settled = false;
      const timer = setTimeout(() => {
        if (!settled) {
          settled = true;
          reject(new Error('Samsung TV pairing timed out — press ALLOW on your TV screen!'));
        }
      }, authTimeoutMs);

      this.ws.on('message', (raw) => {
        let msg;
        try { msg = JSON.parse(raw); } catch { return; }
        if (msg.event === 'ms.channel.connect') {
          if (msg.data?.token) this.clientKey = String(msg.data.token);
          this.registered = true;
          if (!settled) {
            settled = true;
            clearTimeout(timer);
            this.emit('registered', { clientKey: this.clientKey });
            resolve({ status: 'registered', clientKey: this.clientKey });
          }
        } else if (msg.event === 'ms.channel.unauthorized' || msg.event === 'ms.channel.timeOut') {
          if (!settled) {
            settled = true;
            clearTimeout(timer);
            reject(new Error(`Samsung TV rejected pairing (${msg.event}) — allow OpenLG Deck in TV External Device Manager`));
          }
        }
      });

      this.ws.on('close', () => {
        clearInterval(this._pingTimer);
        this.connected = false;
        this.registered = false;
        if (!settled) {
          settled = true;
          clearTimeout(timer);
          reject(new Error('Samsung TV closed connection during pairing'));
        }
        this.emit('disconnected');
      });

      this.ws.on('error', (err) => {
        this.emit('socket-error', err);
        if (this.listenerCount('error') > 0) this.emit('error', err);
      });
    });
  }

  _sendJson(obj) {
    if (!this.ws || !this.connected) throw new Error('Not connected to a Samsung TV');
    this.ws.send(JSON.stringify(obj));
    return { ok: true, brand: 'samsung' };
  }

  async sendKey(key) {
    const mapped = mapToSamsungKey(key);
    this._sendJson(buildSamsungKeyPayload(mapped));
    return { ok: true, key: mapped };
  }

  // --- WebOsClient-compatible high-level API surface ---
  sendButton(name) { return this.sendKey(name); }
  volumeUp() { return this.sendKey('KEY_VOLUP'); }
  volumeDown() { return this.sendKey('KEY_VOLDOWN'); }
  setMute() { return this.sendKey('KEY_MUTE'); }
  async setVolume() { return this.sendKey('KEY_VOLUP'); }
  async getVolume() { return { volume: null, muted: false, note: 'Samsung WS remote does not report numeric volume' }; }
  async getSoundOutput() { return { soundOutput: null }; }
  async changeSoundOutput() { return this.sendKey('KEY_MENU'); }

  channelUp() { return this.sendKey('KEY_CHUP'); }
  channelDown() { return this.sendKey('KEY_CHDOWN'); }
  async openChannel({ channelNumber } = {}) {
    const digits = String(channelNumber || '').replace(/\D+/g, '');
    for (const d of digits) {
      await this.sendKey(`KEY_${d}`);
      await new Promise((r) => setTimeout(r, 120));
    }
    if (digits) await this.sendKey('KEY_ENTER');
    return { ok: true, channelNumber: digits };
  }
  async getCurrentChannel() { return {}; }
  async getChannelProgramInfo() { return { programList: [] }; }
  async getChannelList() { return { channelList: [], channelListCount: 0 }; }

  play() { return this.sendKey('KEY_PLAY'); }
  pause() { return this.sendKey('KEY_PAUSE'); }
  stop() { return this.sendKey('KEY_STOP'); }
  rewind() { return this.sendKey('KEY_REWIND'); }
  fastForward() { return this.sendKey('KEY_FF'); }

  turnOff() { return this.sendKey('KEY_POWER'); }
  turnOffScreen() { return this.sendKey('KEY_AMBIENT'); }
  turnOnScreen() { return this.sendKey('KEY_HOME'); }

  async insertText(text) {
    const b64 = Buffer.from(String(text || ''), 'utf8').toString('base64');
    return this._sendJson({
      method: 'ms.remote.control',
      params: { Cmd: b64, DataOfCmd: 'base64', TypeOfRemote: 'SendInputString' },
    });
  }
  deleteCharacters() { return this.sendKey('KEY_RETURN'); }
  sendEnterKey() { return this.sendKey('KEY_ENTER'); }

  async movePointer(dx, dy) {
    // Map strong trackpad flicks to D-pad navigation on Samsung TVs
    if (Math.abs(dx) > Math.abs(dy) && Math.abs(dx) > 25) return this.sendKey(dx > 0 ? 'KEY_RIGHT' : 'KEY_LEFT');
    if (Math.abs(dy) > 25) return this.sendKey(dy > 0 ? 'KEY_DOWN' : 'KEY_UP');
    return { ok: true };
  }
  clickPointer() { return this.sendKey('KEY_ENTER'); }
  scrollPointer(dx, dy) { return this.sendKey(dy > 0 ? 'KEY_DOWN' : 'KEY_UP'); }

  async listApps() { return { launchPoints: SAMSUNG_BUILTIN_APPS }; }
  async listAllSystemApps() { return { apps: SAMSUNG_BUILTIN_APPS }; }
  async launchApp(appId, metaTag = '') {
    const data = { appId: String(appId), action_type: 'DEEP_LINK' };
    if (metaTag) data.metaTag = String(metaTag);
    return this._sendJson({
      method: 'ms.channel.emit',
      params: { event: 'ed.apps.launch', to: 'host', data },
    });
  }
  async openUrl(targetUrl) {
    return this.launchApp('org.tizen.browser', String(targetUrl));
  }
  async playYoutube(urlOrQuery) {
    const videoId = extractYoutubeId(urlOrQuery);
    const metaTag = videoId ? `https://www.youtube.com/watch?v=${videoId}` : '';
    // Launch Samsung YouTube app (111299001912)
    return this.launchApp('111299001912', metaTag);
  }

  async getExternalInputs() { return { devices: SAMSUNG_INPUTS }; }
  async switchInput(inputId) { return this.sendKey(inputId || 'KEY_SOURCE'); }

  async getSystemInfo() {
    const info = this.deviceInfo || (await fetchSamsungDeviceInfo(this.host));
    return { modelName: info?.modelName || 'Samsung Tizen TV', os: info?.os || 'Tizen', brand: 'samsung' };
  }
  async getSoftwareInfo() {
    const info = this.deviceInfo || (await fetchSamsungDeviceInfo(this.host));
    return { product_name: info?.modelName || 'Samsung Tizen TV', major_ver: info?.os || 'Tizen', minor_ver: '' };
  }
  async getConnectionInfo() {
    const info = this.deviceInfo || (await fetchSamsungDeviceInfo(this.host));
    return { wifiInfo: { macAddress: info?.wifiMac || '' }, wiredInfo: { macAddress: '' } };
  }
  async getPowerState() {
    const info = await fetchSamsungDeviceInfo(this.host).catch(() => this.deviceInfo);
    return { state: info?.powerState || 'Active' };
  }
  async getForegroundApp() { return { appId: 'samsung.tizen' }; }
  async getServiceList() { return { services: [{ name: 'samsung.remote.control', version: 'v2' }] }; }
  async createToast(message) { return { ok: true, note: `Samsung Tizen does not expose system toasts (${message})` }; }
  async createAlert() { return { ok: true, note: 'Samsung Tizen does not expose system modal alerts' }; }
  subscribe() { return null; }

  disconnect() {
    clearInterval(this._pingTimer);
    if (this.ws) this.ws.close();
    this.connected = false;
    this.registered = false;
  }
}
