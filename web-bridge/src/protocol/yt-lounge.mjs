// ▶️ Zero-Dependency YouTube TV Lounge Client (TV Link Code Protocol)
// Speaks the same HTTP/long-poll Lounge API that the YouTube phone app uses when
// you tap Cast or enter the 12-digit code from TV YouTube → Settings → Link with TV code.
// Gives us live video title, thumbnail, exact currentTime/duration scrubber, seek, & Up Next queue! 📺🔥

import EventEmitter from 'node:events';
import { extractYoutubeId } from './webos-client.mjs';

const LOUNGE_BASE = 'https://www.youtube.com/api/lounge';
const UA = 'Mozilla/5.0 (OpenLGDeck/0.1)';

/**
 * Normalize a 12-digit YouTube TV pairing code (strips spaces/dashes).
 */
export function normalizePairingCode(code) {
  const digits = String(code || '').replace(/\D+/g, '');
  if (digits.length < 9 || digits.length > 15) {
    throw new Error('Enter the 12-digit code from TV YouTube → Settings → Link with TV code');
  }
  return digits;
}

/**
 * Parse YouTube Lounge length-prefixed JSON chunk frames:
 *   `<length>\n[[seq, ["eventName", {...}]], ...]\n`
 */
export function parseLoungeChunks(bufferText) {
  const events = [];
  let text = String(bufferText || '');
  let pos = 0;

  while (pos < text.length) {
    // Skip whitespace/newlines between chunks
    while (pos < text.length && (text[pos] === '\n' || text[pos] === '\r' || text[pos] === ' ')) pos++;
    if (pos >= text.length) break;

    const nl = text.indexOf('\n', pos);
    if (nl === -1) break;
    const lenLine = text.slice(pos, nl).trim();
    const chunkLen = Number(lenLine);
    if (!Number.isFinite(chunkLen) || chunkLen <= 0) {
      // Fallback: try parsing a raw JSON array line directly
      const endLine = text.indexOf('\n', pos);
      const line = endLine === -1 ? text.slice(pos) : text.slice(pos, endLine);
      try {
        const arr = JSON.parse(line);
        if (Array.isArray(arr)) {
          for (const item of arr) {
            if (Array.isArray(item) && Array.isArray(item[1])) {
              events.push({ seq: item[0], type: item[1][0], data: item[1][1] });
            }
          }
        }
      } catch {
        // incomplete or non-JSON line
      }
      pos = endLine === -1 ? text.length : endLine + 1;
      continue;
    }

    const bodyStart = nl + 1;
    const bodyEnd = bodyStart + chunkLen;
    if (bodyEnd > text.length) break; // wait for more bytes

    const chunkBody = text.slice(bodyStart, bodyEnd);
    pos = bodyEnd;
    try {
      const arr = JSON.parse(chunkBody);
      if (Array.isArray(arr)) {
        for (const item of arr) {
          if (Array.isArray(item) && Array.isArray(item[1])) {
            events.push({ seq: item[0], type: item[1][0], data: item[1][1] });
          }
        }
      }
    } catch {
      // ignore malformed frame
    }
  }

  return { events, rest: text.slice(pos) };
}

/**
 * Fetch clean title, channel author, and thumbnail for any YouTube videoId (no API key required!).
 */
export async function fetchVideoMetadata(videoId) {
  if (!videoId) return null;
  try {
    const url = `https://www.youtube.com/oembed?url=${encodeURIComponent(`https://www.youtube.com/watch?v=${videoId}`)}&format=json`;
    const r = await fetch(url, { headers: { 'User-Agent': UA } });
    if (!r.ok) return null;
    const d = await r.json();
    return {
      videoId,
      title: d.title || videoId,
      author: d.author_name || '',
      thumbnail: d.thumbnail_url || `https://i.ytimg.com/vi/${videoId}/hqdefault.jpg`,
      url: `https://www.youtube.com/watch?v=${videoId}`,
    };
  } catch {
    return {
      videoId,
      title: videoId,
      author: '',
      thumbnail: `https://i.ytimg.com/vi/${videoId}/hqdefault.jpg`,
      url: `https://www.youtube.com/watch?v=${videoId}`,
    };
  }
}

export class YouTubeLoungeClient extends EventEmitter {
  constructor({ screenId = '', loungeToken = '', screenName = 'LG TV YouTube' } = {}) {
    super();
    this.screenId = screenId;
    this.loungeToken = loungeToken;
    this.screenName = screenName;
    this.sid = '';
    this.gsessionid = '';
    this.rid = 1;
    this.ofs = 0;
    this.aid = 0;
    this.connected = false;
    this._abort = null;
    this._metaCache = new Map();
    this.state = {
      linked: Boolean(screenId && loungeToken),
      connected: false,
      screenName,
      screenId,
      videoId: null,
      title: null,
      author: null,
      thumbnail: null,
      url: null,
      playerState: -1, // -1 idle, 1 playing, 2 paused, 3 buffering, 1081 ad
      currentTime: 0,
      duration: 0,
      updatedAtMs: Date.now(),
      adPlaying: false,
      listId: null,
      queueVideoIds: [],
      queue: [],
      autoplayUpNextVideoId: null,
      nextVideo: null,
      hasNext: false,
      hasPrevious: false,
      autoplayMode: null,
      playbackSpeed: 1,
      connectedDevices: [],
    };
  }

  async _getVideoMeta(videoId) {
    if (!videoId) return null;
    if (this._metaCache.has(videoId)) return this._metaCache.get(videoId);
    const meta = await fetchVideoMetadata(videoId);
    if (meta) this._metaCache.set(videoId, meta);
    return meta;
  }

  async _syncQueueMetadata() {
    const ids = (this.state.queueVideoIds || []).filter(Boolean).slice(0, 20);
    const currentId = this.state.videoId;
    const currentIdx = currentId ? ids.indexOf(currentId) : -1;

    const resolved = await Promise.all(
      ids.map(async (id, idx) => {
        const meta = (await this._getVideoMeta(id)) || {
          videoId: id,
          title: id,
          author: '',
          thumbnail: `https://i.ytimg.com/vi/${id}/hqdefault.jpg`,
          url: `https://www.youtube.com/watch?v=${id}`,
        };
        return {
          ...meta,
          isCurrent: currentId ? id === currentId : idx === 0,
          isNext: currentIdx >= 0 && idx === currentIdx + 1,
        };
      })
    );

    this.state.queue = resolved;

    // Keep top-level now-playing title/author/thumbnail synced even when playlistModified arrived before nowPlaying
    const currentItem = resolved.find((x) => x.isCurrent);
    if (currentItem && (!this.state.title || this.state.videoId === currentItem.videoId)) {
      this.state.title = currentItem.title;
      this.state.author = currentItem.author;
      this.state.thumbnail = currentItem.thumbnail;
      this.state.url = currentItem.url;
    }

    // Determine exact next video: next item in TV queue first, else YouTube Autoplay Up Next!
    let nextItem = currentIdx >= 0 && currentIdx + 1 < resolved.length ? resolved[currentIdx + 1] : null;
    if (!nextItem && this.state.autoplayUpNextVideoId && this.state.autoplayUpNextVideoId !== currentId) {
      const autoMeta = await this._getVideoMeta(this.state.autoplayUpNextVideoId);
      if (autoMeta) nextItem = { ...autoMeta, source: 'autoplay' };
    } else if (nextItem) {
      nextItem = { ...nextItem, source: 'queue' };
    }
    this.state.nextVideo = nextItem;
  }

  /**
   * Pair with the 12-digit code shown on TV YouTube → Settings → Link with TV code.
   */
  async pairWithCode(code) {
    const digits = normalizePairingCode(code);
    const res = await fetch(`${LOUNGE_BASE}/pairing/get_screen`, {
      method: 'POST',
      headers: {
        'Content-Type': 'application/x-www-form-urlencoded',
        'User-Agent': UA,
      },
      body: new URLSearchParams({ pairing_code: digits }).toString(),
    });
    if (!res.ok) {
      throw new Error(`YouTube pairing failed (HTTP ${res.status}) — double-check the 12-digit TV code`);
    }
    const data = await res.json();
    const scr = data?.screen;
    if (!scr?.screenId || !scr?.loungeToken) {
      throw new Error('YouTube did not return a valid screenId / loungeToken');
    }
    this.screenId = scr.screenId;
    this.loungeToken = scr.loungeToken;
    this.screenName = scr.name || 'LG TV YouTube';
    this.state.linked = true;
    this.state.screenId = this.screenId;
    this.state.screenName = this.screenName;
    return { screenId: this.screenId, loungeToken: this.loungeToken, screenName: this.screenName };
  }

  async refreshLoungeToken() {
    if (!this.screenId) throw new Error('No YouTube TV screenId saved');
    const res = await fetch(`${LOUNGE_BASE}/pairing/get_lounge_token_batch`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/x-www-form-urlencoded', 'User-Agent': UA },
      body: new URLSearchParams({ screen_ids: this.screenId }).toString(),
    });
    if (!res.ok) throw new Error(`Failed to refresh Lounge token (HTTP ${res.status})`);
    const data = await res.json();
    const token = data?.screens?.[0]?.loungeToken;
    if (!token) throw new Error('No loungeToken returned for saved screenId');
    this.loungeToken = token;
    return token;
  }

  _bindParams(extra = {}) {
    const ridVal = extra.RID !== undefined ? String(extra.RID) : String(this.rid++);
    return new URLSearchParams({
      device: 'REMOTE_CONTROL',
      id: 'openlg-deck-remote',
      name: 'OpenLG Deck',
      'mdx-version': '3',
      loungeIdToken: this.loungeToken,
      VER: '8',
      v: '2',
      RID: ridVal,
      CVER: '1',
      ...extra,
    });
  }

  async connect() {
    if (!this.loungeToken && this.screenId) await this.refreshLoungeToken();
    if (!this.loungeToken) throw new Error('Not paired with YouTube TV yet');

    this.disconnect();
    this.sid = '';
    this.gsessionid = '';
    this.rid = 1;
    this.ofs = 0;
    this.aid = 0;

    // Initial session bind POST to obtain SID & gsessionid
    const bindUrl = `${LOUNGE_BASE}/bc/bind?${this._bindParams({ RID: '0' }).toString()}`;
    const res = await fetch(bindUrl, {
      method: 'POST',
      headers: { 'Content-Type': 'application/x-www-form-urlencoded', 'User-Agent': UA },
      body: 'count=0',
    });
    if (res.status === 401 || res.status === 403) {
      // Token expired — refresh once and retry!
      await this.refreshLoungeToken();
      return this.connect();
    }
    if (!res.ok) throw new Error(`YouTube Lounge bind failed (HTTP ${res.status})`);

    const initialBody = await res.text();
    const { events } = parseLoungeChunks(initialBody);
    await this._processEvents(events);

    if (!this.sid) {
      throw new Error('YouTube Lounge did not return a session ID (is YouTube open on the TV?)');
    }

    this.connected = true;
    this.state.connected = true;
    this.emit('state', this.getSnapshot());
    this._startLongPoll();
    // Ask TV to push current playback state immediately
    this.sendCommand('getNowPlaying').catch(() => {});
    return this.getSnapshot();
  }

  async _startLongPoll() {
    this._abort = new AbortController();
    const signal = this._abort.signal;

    while (this.connected && !signal.aborted) {
      try {
        const pollUrl = `${LOUNGE_BASE}/bc/bind?${this._bindParams({
          RID: 'rpc',
          SID: this.sid,
          gsessionid: this.gsessionid,
          CI: '0',
          AID: String(this.aid),
          TYPE: 'xmlhttp',
          t: '1',
        }).toString()}`;

        const res = await fetch(pollUrl, { headers: { 'User-Agent': UA }, signal });
        if (!res.ok || !res.body) {
          if (res.status === 400 || res.status === 401) {
            this.connected = false;
            this.state.connected = false;
            this.emit('state', this.getSnapshot());
            return;
          }
          await new Promise((r) => setTimeout(r, 1500));
          continue;
        }

        const reader = res.body.getReader();
        const decoder = new TextDecoder();
        let buf = '';
        while (!signal.aborted) {
          const { value, done } = await reader.read();
          if (done) break;
          buf += decoder.decode(value, { stream: true });
          const parsed = parseLoungeChunks(buf);
          buf = parsed.rest;
          if (parsed.events.length) {
            await this._processEvents(parsed.events);
          }
        }
      } catch (err) {
        if (signal.aborted) return;
        await new Promise((r) => setTimeout(r, 2000));
      }
    }
  }

  async _processEvents(events) {
    let changed = false;
    let queueDirty = false;
    for (const ev of events) {
      if (typeof ev.seq === 'number' && ev.seq > this.aid) this.aid = ev.seq;

      if (ev.type === 'c' && typeof ev.data === 'string') {
        this.sid = ev.data;
      } else if (ev.type === 'S' && typeof ev.data === 'string') {
        this.gsessionid = ev.data;
      } else if (ev.type === 'loungeStatus') {
        const d = ev.data || {};
        if (d.queueId) this.state.listId = d.queueId;
        if (typeof d.devices === 'string') {
          try {
            const parsed = JSON.parse(d.devices);
            if (Array.isArray(parsed)) {
              this.state.connectedDevices = parsed.map((dev) => ({
                name: dev.name || dev.id || 'Device',
                type: dev.type || '',
                app: dev.app || '',
              }));
              changed = true;
            }
          } catch {
            // ignore malformed devices JSON
          }
        }
      } else if (ev.type === 'nowPlaying' || ev.type === 'onStateChange') {
        const d = ev.data || {};
        if (d.listId) this.state.listId = d.listId;
        if (typeof d.mdxExpandedReceiverVideoIdList === 'string') {
          const parsedIds = d.mdxExpandedReceiverVideoIdList.split(',').map((s) => s.trim()).filter(Boolean);
          if (parsedIds.join(',') !== this.state.queueVideoIds.join(',')) {
            this.state.queueVideoIds = parsedIds;
            queueDirty = true;
          }
        }
        if (d.videoId) {
          const needsMeta = d.videoId !== this.state.videoId || !this.state.title;
          this.state.videoId = d.videoId;
          if (needsMeta) {
            queueDirty = true;
            const meta = await this._getVideoMeta(d.videoId);
            if (meta) {
              this.state.title = meta.title;
              this.state.author = meta.author;
              this.state.thumbnail = meta.thumbnail;
              this.state.url = meta.url;
            }
          }
          if (this.state.queueVideoIds.length === 0) {
            this.state.queueVideoIds = [d.videoId];
            queueDirty = true;
          }
        }
        if (d.currentTime !== undefined) this.state.currentTime = Number(d.currentTime) || 0;
        if (d.duration !== undefined) this.state.duration = Number(d.duration) || 0;
        if (d.state !== undefined) this.state.playerState = Number(d.state);
        this.state.adPlaying = this.state.playerState === 1081;
        this.state.updatedAtMs = Date.now();
        changed = true;
      } else if (ev.type === 'playlistModified') {
        const d = ev.data || {};
        if (d.listId) this.state.listId = d.listId;
        if (typeof d.videoIds === 'string' && d.videoIds.trim()) {
          this.state.queueVideoIds = d.videoIds.split(',').map((s) => s.trim()).filter(Boolean);
          queueDirty = true;
        } else if (Array.isArray(d.videoIds)) {
          this.state.queueVideoIds = d.videoIds.map((s) => String(s).trim()).filter(Boolean);
          queueDirty = true;
        } else if (d.videoId && !this.state.queueVideoIds.includes(d.videoId)) {
          this.state.queueVideoIds = [...this.state.queueVideoIds, d.videoId];
          queueDirty = true;
        }
        if (d.videoId && !this.state.videoId) {
          this.state.videoId = d.videoId;
          queueDirty = true;
        }
        changed = true;
      } else if (ev.type === 'autoplayUpNext') {
        const d = ev.data || {};
        this.state.autoplayUpNextVideoId = d.videoId || null;
        queueDirty = true;
        changed = true;
      } else if (ev.type === 'onHasPreviousNextChanged') {
        const d = ev.data || {};
        this.state.hasNext = d.hasNext === true || d.hasNext === 'true';
        this.state.hasPrevious = d.hasPrevious === true || d.hasPrevious === 'true';
        changed = true;
      } else if (ev.type === 'onAutoplayModeChanged') {
        const d = ev.data || {};
        this.state.autoplayMode = d.autoplayMode || null;
        changed = true;
      } else if (ev.type === 'onPlaybackSpeedChanged') {
        const d = ev.data || {};
        if (d.playbackSpeed !== undefined) {
          this.state.playbackSpeed = Number(d.playbackSpeed) || 1;
          changed = true;
        }
      } else if (ev.type === 'onAdStateChange') {
        const d = ev.data || {};
        this.state.adPlaying = true;
        if (d.currentTime !== undefined) this.state.currentTime = Number(d.currentTime) || 0;
        if (d.duration !== undefined) this.state.duration = Number(d.duration) || 0;
        this.state.updatedAtMs = Date.now();
        changed = true;
      } else if (ev.type === 'loungeScreenDisconnected') {
        this.state.playerState = -1;
        changed = true;
      }
    }
    if (queueDirty) {
      await this._syncQueueMetadata();
      changed = true;
    }
    if (changed) this.emit('state', this.getSnapshot());
  }

  /**
   * Return current playback snapshot with live-interpolated currentTime when playing.
   */
  getSnapshot() {
    let liveTime = this.state.currentTime;
    if (this.state.playerState === 1 && this.state.duration > 0) {
      const elapsedSec = (Date.now() - this.state.updatedAtMs) / 1000;
      liveTime = Math.min(this.state.duration, Math.max(0, liveTime + elapsedSec));
    }
    const pct = this.state.duration > 0 ? Math.round((liveTime / this.state.duration) * 100) : 0;
    return {
      ...this.state,
      currentTime: Number(liveTime.toFixed(1)),
      progressPct: pct,
      stateLabel:
        this.state.playerState === 1 ? 'Playing' :
        this.state.playerState === 2 ? 'Paused' :
        this.state.playerState === 3 ? 'Buffering' :
        this.state.playerState === 1081 ? 'Ad' : 'Idle',
    };
  }

  async sendCommand(cmd, params = {}, _retrying = false) {
    if ((!this.sid || !this.gsessionid || !this.connected) && this.screenId && !_retrying) {
      await this.connect();
    }
    if (!this.sid || !this.gsessionid) {
      throw new Error('YouTube Lounge not connected — link your TV code first');
    }
    const url = `${LOUNGE_BASE}/bc/bind?${this._bindParams({
      SID: this.sid,
      gsessionid: this.gsessionid,
      t: '1',
    }).toString()}`;

    const body = new URLSearchParams({ count: '1', ofs: String(this.ofs++), req0__sc: cmd });
    for (const [k, v] of Object.entries(params)) {
      body.set(`req0_${k}`, String(v));
    }
    const res = await fetch(url, {
      method: 'POST',
      headers: { 'Content-Type': 'application/x-www-form-urlencoded', 'User-Agent': UA },
      body: body.toString(),
    });
    if ((res.status === 400 || res.status === 401 || res.status === 403) && !_retrying && this.screenId) {
      // Session expired silently on YouTube's side — transparently re-bind once and retry!
      await this.connect();
      return this.sendCommand(cmd, params, true);
    }
    if (!res.ok) throw new Error(`YouTube Lounge command "${cmd}" failed (HTTP ${res.status})`);
    return { ok: true, cmd, params };
  }

  async play() {
    const r = await this.sendCommand('play');
    this.state.playerState = 1;
    this.state.updatedAtMs = Date.now();
    this.emit('state', this.getSnapshot());
    return r;
  }
  async pause() {
    const r = await this.sendCommand('pause');
    this.state.playerState = 2;
    this.state.updatedAtMs = Date.now();
    this.emit('state', this.getSnapshot());
    return r;
  }
  next() { return this.sendCommand('next'); }
  previous() { return this.sendCommand('previous'); }
  skipAd() { return this.sendCommand('skipAd'); }
  seekTo(seconds) {
    const s = Math.max(0, Math.round(Number(seconds) || 0));
    this.state.currentTime = s;
    this.state.updatedAtMs = Date.now();
    this.emit('state', this.getSnapshot());
    return this.sendCommand('seekTo', { newTime: s });
  }
  playVideo(urlOrId) {
    const videoId = extractYoutubeId(urlOrId);
    if (!videoId) throw new Error('Provide a valid YouTube URL or 11-character video ID');
    return this.sendCommand('setPlaylist', { videoId, currentTime: 0, currentIndex: 0 });
  }
  async queueVideo(urlOrId) {
    const videoId = extractYoutubeId(urlOrId);
    if (!videoId) throw new Error('Provide a valid YouTube URL or 11-character video ID');
    const r = await this.sendCommand('addVideo', { videoId });
    if (!this.state.queueVideoIds.includes(videoId)) {
      this.state.queueVideoIds = [...this.state.queueVideoIds, videoId];
      await this._syncQueueMetadata();
      this.emit('state', this.getSnapshot());
    }
    return r;
  }
  async removeVideo(urlOrId) {
    const videoId = extractYoutubeId(urlOrId) || String(urlOrId || '').trim();
    if (!videoId) throw new Error('Provide a valid YouTube video ID to remove');
    const r = await this.sendCommand('removeVideo', { videoId });
    this.state.queueVideoIds = this.state.queueVideoIds.filter((id) => id !== videoId);
    await this._syncQueueMetadata();
    this.emit('state', this.getSnapshot());
    return r;
  }

  disconnect() {
    this.connected = false;
    this.state.connected = false;
    if (this._abort) {
      this._abort.abort();
      this._abort = null;
    }
  }
}
