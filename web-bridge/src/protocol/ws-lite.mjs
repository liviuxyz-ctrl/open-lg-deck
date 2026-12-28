// 🔌 Minimal RFC 6455 WebSocket Client & Server (Zero External Dependencies!)
// Why write ~160 lines instead of installing 47 npm packages?
// 1. Real LG webOS 5+/22+/23+/24+ TVs use self-signed TLS on wss://<tv>:3001 —
//    our client supports `rejectUnauthorized: false` cleanly per-connection.
// 2. Our Mock LG TV Simulator needs a WebSocket server with zero `npm install`. 🦀⚡

import crypto from 'node:crypto';
import EventEmitter from 'node:events';
import net from 'node:net';
import tls from 'node:tls';

const WS_GUID = '258EAFA5-E914-47DA-95CA-C5AB0DC85B11';

export function computeAcceptKey(secKey) {
  return crypto.createHash('sha1').update(secKey + WS_GUID).digest('base64');
}

export function encodeWsFrame(payload, { opcode = 0x1, mask = false } = {}) {
  const body = Buffer.isBuffer(payload) ? payload : Buffer.from(String(payload), 'utf8');
  const len = body.length;
  let headerLen = 2;
  if (len >= 126 && len <= 65535) headerLen += 2;
  else if (len > 65535) headerLen += 8;
  if (mask) headerLen += 4;

  const frame = Buffer.alloc(headerLen + len);
  frame[0] = 0x80 | (opcode & 0x0f); // FIN=1
  let offset = 2;

  if (len < 126) {
    frame[1] = (mask ? 0x80 : 0) | len;
  } else if (len <= 65535) {
    frame[1] = (mask ? 0x80 : 0) | 126;
    frame.writeUInt16BE(len, offset);
    offset += 2;
  } else {
    frame[1] = (mask ? 0x80 : 0) | 127;
    frame.writeBigUInt64BE(BigInt(len), offset);
    offset += 8;
  }

  if (mask) {
    const maskKey = crypto.randomBytes(4);
    maskKey.copy(frame, offset);
    offset += 4;
    for (let i = 0; i < len; i++) {
      frame[offset + i] = body[i] ^ maskKey[i & 3];
    }
  } else {
    body.copy(frame, offset);
  }
  return frame;
}

/**
 * Stateful incremental RFC 6455 frame parser.
 * Handles fragmented TCP chunks, ping/pong, close frames, and multi-byte lengths.
 */
export class WsFrameDecoder extends EventEmitter {
  constructor() {
    super();
    this.buffer = Buffer.alloc(0);
  }

  push(chunk) {
    this.buffer = Buffer.concat([this.buffer, chunk]);
    while (this.buffer.length >= 2) {
      const b0 = this.buffer[0];
      const b1 = this.buffer[1];
      const opcode = b0 & 0x0f;
      const masked = (b1 & 0x80) !== 0;
      let payloadLen = b1 & 0x7f;
      let offset = 2;

      if (payloadLen === 126) {
        if (this.buffer.length < offset + 2) return;
        payloadLen = this.buffer.readUInt16BE(offset);
        offset += 2;
      } else if (payloadLen === 127) {
        if (this.buffer.length < offset + 8) return;
        payloadLen = Number(this.buffer.readBigUInt64BE(offset));
        offset += 8;
      }

      const maskLen = masked ? 4 : 0;
      if (this.buffer.length < offset + maskLen + payloadLen) return;

      let payload = this.buffer.subarray(offset + maskLen, offset + maskLen + payloadLen);
      if (masked) {
        const maskKey = this.buffer.subarray(offset, offset + 4);
        const unmasked = Buffer.alloc(payloadLen);
        for (let i = 0; i < payloadLen; i++) {
          unmasked[i] = payload[i] ^ maskKey[i & 3];
        }
        payload = unmasked;
      } else {
        payload = Buffer.from(payload);
      }

      this.buffer = this.buffer.subarray(offset + maskLen + payloadLen);
      this.emit('frame', { opcode, payload });
    }
  }
}

export class LiteWebSocket extends EventEmitter {
  constructor(socket, { isClient = true } = {}) {
    super();
    this.socket = socket;
    this.isClient = isClient;
    this.open = true;
    this.decoder = new WsFrameDecoder();

    this.decoder.on('frame', ({ opcode, payload }) => {
      if (opcode === 0x1) {
        this.emit('message', payload.toString('utf8'));
      } else if (opcode === 0x2) {
        this.emit('message', payload);
      } else if (opcode === 0x8) {
        this.close();
      } else if (opcode === 0x9) {
        // Ping -> Pong 🏓
        if (this.open) this.socket.write(encodeWsFrame(payload, { opcode: 0xa, mask: this.isClient }));
      }
    });

    socket.on('data', (chunk) => this.decoder.push(chunk));
    socket.on('error', (err) => this.emit('error', err));
    socket.on('close', () => {
      if (this.open) {
        this.open = false;
        this.emit('close');
      }
    });
  }

  send(data) {
    if (!this.open || this.socket.destroyed || !this.socket.writable) {
      this.open = false;
      throw new Error('WebSocket is closed');
    }
    const opcode = Buffer.isBuffer(data) ? 0x2 : 0x1;
    this.socket.write(encodeWsFrame(data, { opcode, mask: this.isClient }));
  }

  ping() {
    if (!this.open || this.socket.destroyed || !this.socket.writable) return false;
    try {
      this.socket.write(encodeWsFrame(Buffer.alloc(0), { opcode: 0x9, mask: this.isClient }));
      return true;
    } catch {
      return false;
    }
  }

  close() {
    if (!this.open) return;
    this.open = false;
    try {
      this.socket.write(encodeWsFrame(Buffer.alloc(0), { opcode: 0x8, mask: this.isClient }));
    } catch {
      // ignore broken pipe on close
    }
    this.socket.end();
    this.emit('close');
  }
}

/**
 * Connect to a ws:// or wss:// endpoint (with self-signed LAN TLS opt-in for LG webOS).
 */
export function connectLiteWebSocket(urlStr, { rejectUnauthorized = false, timeoutMs = 5000 } = {}) {
  const url = new URL(urlStr);
  const isTls = url.protocol === 'wss:';
  const port = Number(url.port) || (isTls ? 443 : 80);
  const path = `${url.pathname || '/'}${url.search || ''}`;
  const secKey = crypto.randomBytes(16).toString('base64');

  return new Promise((resolve, reject) => {
    const timer = setTimeout(() => {
      socket.destroy();
      reject(new Error(`WebSocket connection timeout (${timeoutMs}ms) to ${urlStr}`));
    }, timeoutMs);

    const isIp = net.isIP(url.hostname) !== 0;
    const socket = isTls
      ? tls.connect({
          host: url.hostname,
          port,
          rejectUnauthorized,
          ...(isIp ? {} : { servername: url.hostname }), // RFC 6066: no SNI for raw IP addresses
        })
      : net.connect({ host: url.hostname, port });

    let handshakeBuf = Buffer.alloc(0);

    const onError = (err) => {
      clearTimeout(timer);
      reject(err);
    };
    socket.once('error', onError);

    socket.once(isTls ? 'secureConnect' : 'connect', () => {
      const req = [
        `GET ${path} HTTP/1.1`,
        `Host: ${url.hostname}:${port}`,
        'Upgrade: websocket',
        'Connection: Upgrade',
        `Sec-WebSocket-Key: ${secKey}`,
        'Sec-WebSocket-Version: 13',
        '',
        '',
      ].join('\r\n');
      socket.write(req);
    });

    const onData = (chunk) => {
      handshakeBuf = Buffer.concat([handshakeBuf, chunk]);
      const endIdx = handshakeBuf.indexOf('\r\n\r\n');
      if (endIdx === -1) return;

      const headerStr = handshakeBuf.subarray(0, endIdx).toString('utf8');
      const leftover = handshakeBuf.subarray(endIdx + 4);
      socket.off('data', onData);
      socket.off('error', onError);
      clearTimeout(timer);

      if (!headerStr.startsWith('HTTP/1.1 101')) {
        socket.destroy();
        reject(new Error(`WebSocket upgrade failed: ${headerStr.split('\r\n')[0]}`));
        return;
      }

      const ws = new LiteWebSocket(socket, { isClient: true });
      if (leftover.length > 0) ws.decoder.push(leftover);
      resolve(ws);
    };

    socket.on('data', onData);
  });
}

/**
 * Upgrade an incoming Node `http.Server` 'upgrade' event into a LiteWebSocket.
 */
export function acceptLiteWebSocket(req, socket, head) {
  const key = req.headers['sec-websocket-key'];
  if (!key) {
    socket.destroy();
    return null;
  }
  const accept = computeAcceptKey(key);
  const headers = [
    'HTTP/1.1 101 Switching Protocols',
    'Upgrade: websocket',
    'Connection: Upgrade',
    `Sec-WebSocket-Accept: ${accept}`,
    '',
    '',
  ].join('\r\n');
  socket.write(headers);
  const ws = new LiteWebSocket(socket, { isClient: false });
  if (head && head.length > 0) ws.decoder.push(head);
  return ws;
}
