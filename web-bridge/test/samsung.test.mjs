import test from 'node:test';
import assert from 'node:assert/strict';
import http from 'node:http';
import crypto from 'node:crypto';
import { parseSsdpResponse } from '../src/protocol/ssdp.mjs';
import { SamsungTvClient, mapToSamsungKey, buildSamsungKeyPayload } from '../src/protocol/samsung-client.mjs';

function encodeServerTextFrame(text) {
  const payload = Buffer.from(text, 'utf8');
  if (payload.length < 126) {
    return Buffer.concat([Buffer.from([0x81, payload.length]), payload]);
  }
  const hdr = Buffer.alloc(4);
  hdr[0] = 0x81;
  hdr[1] = 126;
  hdr.writeUInt16BE(payload.length, 2);
  return Buffer.concat([hdr, payload]);
}

function decodeMaskedClientFrames(buf) {
  const out = [];
  let off = 0;
  while (off + 2 <= buf.length) {
    const masked = (buf[off + 1] & 0x80) !== 0;
    let len = buf[off + 1] & 0x7f;
    let pos = off + 2;
    if (len === 126) { len = buf.readUInt16BE(pos); pos += 2; }
    const mask = masked ? buf.subarray(pos, pos + 4) : null;
    if (masked) pos += 4;
    if (pos + len > buf.length) break;
    const data = Buffer.from(buf.subarray(pos, pos + len));
    if (mask) for (let i = 0; i < data.length; i++) data[i] ^= mask[i % 4];
    out.push(data.toString('utf8'));
    off = pos + len;
  }
  return out;
}

test('SSDP parser distinguishes LG webOS vs Samsung Tizen responses cleanly', () => {
  const samRaw = [
    'HTTP/1.1 200 OK',
    'LOCATION: http://192.168.0.115:9197/dmr',
    'SERVER: SHP, UPnP/1.0, Samsung UPnP SDK/1.0',
    'ST: urn:samsung.com:device:RemoteControlReceiver:1',
    'USN: uuid:1234-samsung::urn:samsung.com:device:RemoteControlReceiver:1',
    '',
  ].join('\r\n');

  const parsed = parseSsdpResponse(samRaw, '192.168.0.115');
  assert.equal(parsed.brand, 'samsung');
  assert.equal(parsed.isSamsung, true);
  assert.equal(parsed.isLgWebOs, false);
  assert.equal(parsed.port, 8002);

  const lg4Raw = [
    'HTTP/1.1 200 OK',
    'SERVER: Linux/4.1 UPnP/1.0 LGE WebOS TV/4.1.0',
    'ST: urn:lge-com:service:webos-second-screen:1',
    '',
  ].join('\r\n');
  const parsedLg = parseSsdpResponse(lg4Raw, '192.168.0.108');
  assert.equal(parsedLg.brand, 'lg');
  assert.equal(parsedLg.useTls, false);
  assert.equal(parsedLg.port, 3000);
});

test('Samsung key mapper and payload builder format standard Tizen remote commands', () => {
  assert.equal(mapToSamsungKey('BACK'), 'KEY_RETURN');
  assert.equal(mapToSamsungKey('ENTER'), 'KEY_ENTER');
  assert.equal(mapToSamsungKey('LIST'), 'KEY_GUIDE');
  assert.equal(mapToSamsungKey('KEY_VOLUP'), 'KEY_VOLUP');

  const payload = buildSamsungKeyPayload('HOME');
  assert.equal(payload.method, 'ms.remote.control');
  assert.equal(payload.params.DataOfCmd, 'KEY_HOME');
  assert.equal(payload.params.TypeOfRemote, 'SendRemoteKey');
});

test('SamsungTvClient connects, captures ms.channel.connect token, and sends remote keys & app launches', async () => {
  const received = [];
  const sockets = new Set();
  const server = http.createServer();
  server.on('upgrade', (req, socket) => {
    sockets.add(socket);
    socket.on('close', () => sockets.delete(socket));
    const key = req.headers['sec-websocket-key'];
    const accept = crypto.createHash('sha1').update(`${key}258EAFA5-E914-47DA-95CA-C5AB0DC85B11`).digest('base64');
    socket.write(
      `HTTP/1.1 101 Switching Protocols\r\nUpgrade: websocket\r\nConnection: Upgrade\r\nSec-WebSocket-Accept: ${accept}\r\n\r\n`
    );
    setTimeout(() => {
      if (!socket.destroyed) {
        socket.write(encodeServerTextFrame(JSON.stringify({ event: 'ms.channel.connect', data: { token: 'SAM_TOK_999' } })));
      }
    }, 15);
    socket.on('data', (chunk) => {
      for (const txt of decodeMaskedClientFrames(chunk)) {
        try { received.push(JSON.parse(txt)); } catch {}
      }
    });
  });

  await new Promise((r) => server.listen(0, '127.0.0.1', r));
  const port = server.address().port;

  try {
    const tv = new SamsungTvClient({ host: '127.0.0.1', port, useTls: false });
    const reg = await tv.connect({ timeoutMs: 2000, authTimeoutMs: 2000 });
    assert.equal(reg.status, 'registered');
    assert.equal(reg.clientKey, 'SAM_TOK_999');

    await tv.sendButton('BACK');
    await tv.volumeUp();
    await tv.launchApp('111299001912');
    await new Promise((r) => setTimeout(r, 60));

    assert.equal(received[0]?.params?.DataOfCmd, 'KEY_RETURN');
    assert.equal(received[1]?.params?.DataOfCmd, 'KEY_VOLUP');
    assert.equal(received[2]?.params?.event, 'ed.apps.launch');
    assert.equal(received[2]?.params?.data?.appId, '111299001912');

    tv.disconnect();
  } finally {
    for (const s of sockets) s.destroy();
    await new Promise((r) => server.close(r));
  }
});
