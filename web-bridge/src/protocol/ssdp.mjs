// 📡 Multi-Brand SSDP Discovery for LG webOS & Samsung Tizen Smart TVs
// Shouts "MARCO!" to 239.255.255.250:1900 for BOTH LG webOS and Samsung Tizen TVs,
// and enriches discovered Samsung TVs with real model name, Wi-Fi MAC & port via :8001/api/v2/! 📺🚀

import dgram from 'node:dgram';
import { fetchSamsungDeviceInfo } from './samsung-client.mjs';

export const SSDP_MULTICAST_ADDR = '239.255.255.250';
export const SSDP_PORT = 1900;
export const LG_WEBOS_ST = 'urn:lge-com:service:webos-second-screen:1';
export const SAMSUNG_TV_ST = 'urn:samsung.com:device:RemoteControlReceiver:1';
export const DIAL_ST = 'urn:dial-multiscreen-org:service:dial:1';

/**
 * Build a spec-compliant SSDP M-SEARCH datagram.
 */
export function buildSsdpSearchPacket(searchTarget = LG_WEBOS_ST, mxSeconds = 2) {
  return Buffer.from(
    [
      'M-SEARCH * HTTP/1.1',
      `HOST: ${SSDP_MULTICAST_ADDR}:${SSDP_PORT}`,
      'MAN: "ssdp:discover"',
      `MX: ${mxSeconds}`,
      `ST: ${searchTarget}`,
      '',
      '',
    ].join('\r\n'),
    'utf8'
  );
}

/**
 * Parse raw HTTP-like SSDP response headers into a clean LG or Samsung TV descriptor.
 */
export function parseSsdpResponse(rawText, remoteAddress = '') {
  const lines = String(rawText).split(/\r?\n/);
  const headers = {};
  for (const line of lines.slice(1)) {
    const colon = line.indexOf(':');
    if (colon <= 0) continue;
    const key = line.slice(0, colon).trim().toLowerCase();
    const val = line.slice(colon + 1).trim();
    headers[key] = val;
  }

  const st = headers.st || headers.nt || '';
  const server = headers.server || '';
  const location = headers.location || '';
  const usn = headers.usn || '';

  let ip = remoteAddress;
  if (!ip && location) {
    try {
      ip = new URL(location).hostname;
    } catch {
      // ignore malformed URL
    }
  }

  const isLgWebOs =
    st.includes('webos-second-screen') ||
    server.toLowerCase().includes('webos') ||
    usn.toLowerCase().includes('lge');

  const isSamsung =
    !isLgWebOs &&
    (st.toLowerCase().includes('samsung') ||
      server.toLowerCase().includes('samsung') ||
      server.toLowerCase().includes('tizen') ||
      usn.toLowerCase().includes('samsung') ||
      /:(8001|9197|7676)\b/.test(location));

  const brand = isLgWebOs ? 'lg' : isSamsung ? 'samsung' : null;
  const lgWebOs4 = isLgWebOs && /webos[^0-9]{0,6}[1-4]\./i.test(server);

  return {
    ip,
    brand,
    name: headers['dlna-devicename.lge.com']
      ? decodeURIComponent(headers['dlna-devicename.lge.com'])
      : server || (isSamsung ? `Samsung Tizen TV (${ip || 'unknown'})` : `LG webOS TV (${ip || 'unknown'})`),
    location,
    usn,
    st,
    server,
    port: isSamsung ? 8002 : (lgWebOs4 ? 3000 : 3001),
    useTls: isSamsung ? true : !lgWebOs4,
    isLgWebOs,
    isSamsung,
  };
}

/**
 * Scan the local Wi-Fi for BOTH LG webOS and Samsung Tizen TVs via UDP multicast SSDP.
 */
export async function discoverLgTvs({ timeoutMs = 2500 } = {}) {
  const socket = dgram.createSocket({ type: 'udp4', reuseAddr: true });
  const found = new Map();

  await new Promise((resolve, reject) => {
    socket.once('error', reject);
    socket.bind(0, () => resolve());
  });

  socket.on('message', (msg, rinfo) => {
    const parsed = parseSsdpResponse(msg.toString('utf8'), rinfo.address);
    if ((parsed.isLgWebOs || parsed.isSamsung) && parsed.ip) {
      // Prefer explicit brand match over generic DIAL match if both arrive for same IP
      const existing = found.get(parsed.ip);
      if (!existing || (existing.st === DIAL_ST && parsed.st !== DIAL_ST)) {
        found.set(parsed.ip, parsed);
      }
    }
  });

  const mx = Math.max(1, Math.floor(timeoutMs / 1000));
  const packets = [
    buildSsdpSearchPacket(LG_WEBOS_ST, mx),
    buildSsdpSearchPacket(SAMSUNG_TV_ST, mx),
    buildSsdpSearchPacket(DIAL_ST, mx),
  ];

  for (const pkt of packets) {
    socket.send(pkt, 0, pkt.length, SSDP_PORT, SSDP_MULTICAST_ADDR);
  }
  setTimeout(() => {
    for (const pkt of packets) {
      try {
        socket.send(pkt, 0, pkt.length, SSDP_PORT, SSDP_MULTICAST_ADDR);
      } catch {
        // socket may already be closed
      }
    }
  }, 400);

  await new Promise((r) => setTimeout(r, timeoutMs));
  socket.close();

  // Enrich any discovered Samsung TVs with real model name, Wi-Fi MAC & TokenAuthSupport via :8001/api/v2/
  const devices = [...found.values()];
  await Promise.all(
    devices
      .filter((d) => d.brand === 'samsung')
      .map(async (d) => {
        const info = await fetchSamsungDeviceInfo(d.ip, { timeoutMs: 1200 }).catch(() => null);
        if (info) {
          d.name = info.name || info.modelName || d.name;
          d.model = info.modelName || '';
          d.mac = info.wifiMac || '';
          d.useTls = info.tokenAuthSupport;
          d.port = info.tokenAuthSupport ? 8002 : 8001;
        }
      })
  );

  return devices;
}
