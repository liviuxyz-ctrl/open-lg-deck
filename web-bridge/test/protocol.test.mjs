import test from 'node:test';
import assert from 'node:assert/strict';
import { buildMagicPacket, parseMacAddress } from '../src/protocol/wol.mjs';
import { buildSsdpSearchPacket, parseSsdpResponse, LG_WEBOS_ST } from '../src/protocol/ssdp.mjs';
import { buildRegisterPayload, formatPointerFrame } from '../src/protocol/webos-client.mjs';

test('Wake-on-LAN builds exact 102-byte magic packet (6x 0xFF + 16x MAC)', () => {
  const mac = parseMacAddress('AA:BB:CC:11:22:33');
  assert.deepEqual([...mac], [0xaa, 0xbb, 0xcc, 0x11, 0x22, 0x33]);

  const pkt = buildMagicPacket('aa-bb-cc-11-22-33');
  assert.equal(pkt.length, 102);
  for (let i = 0; i < 6; i++) assert.equal(pkt[i], 0xff);
  for (let rep = 0; rep < 16; rep++) {
    assert.deepEqual([...pkt.subarray(6 + rep * 6, 12 + rep * 6)], [0xaa, 0xbb, 0xcc, 0x11, 0x22, 0x33]);
  }
  assert.throws(() => parseMacAddress('not-a-mac'));
});

test('SSDP packet targets LG webOS second-screen URN and parses responses', () => {
  const raw = buildSsdpSearchPacket().toString('utf8');
  assert.match(raw, /M-SEARCH \* HTTP\/1\.1/);
  assert.match(raw, new RegExp(`ST: ${LG_WEBOS_ST}`));

  const sampleResp = [
    'HTTP/1.1 200 OK',
    'LOCATION: http://192.168.1.77:1676/',
    'SERVER: Linux/4.4 UPnP/1.0 LGE WebOS TV/1.0',
    'ST: urn:lge-com:service:webos-second-screen:1',
    'DLNA-DeviceName.lge.com: Living%20Room%20OLED',
    '',
    '',
  ].join('\r\n');

  const parsed = parseSsdpResponse(sampleResp, '192.168.1.77');
  assert.equal(parsed.isLgWebOs, true);
  assert.equal(parsed.ip, '192.168.1.77');
  assert.equal(parsed.name, 'Living Room OLED');
});

test('SSAP register payload and Pointer Input Socket frames match spec', () => {
  const reg = buildRegisterPayload({ clientKey: 'abc123' });
  assert.equal(reg.type, 'register');
  assert.equal(reg.payload['client-key'], 'abc123');
  assert.ok(reg.payload.manifest.permissions.includes('WRITE_NOTIFICATION_TOAST'));

  const frame = formatPointerFrame({ type: 'button', name: 'HOME' });
  assert.equal(frame, 'type:button\nname:HOME\n\n');
});
