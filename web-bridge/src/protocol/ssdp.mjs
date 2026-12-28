// 📡 SSDP Discovery for LG webOS Smart TVs
// Shout "MARCO!" to 239.255.255.250:1900 asking for `urn:lge-com:service:webos-second-screen:1`
// and every awake LG TV on your Wi-Fi shouts back "POLO!" with its IP & metadata. 🏊‍♂️📺

import dgram from 'node:dgram';

export const SSDP_MULTICAST_ADDR = '239.255.255.250';
export const SSDP_PORT = 1900;
export const LG_WEBOS_ST = 'urn:lge-com:service:webos-second-screen:1';

/**
 * Build a spec-compliant SSDP M-SEARCH datagram for LG webOS TVs.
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
 * Parse raw HTTP-like SSDP response headers into a clean device descriptor.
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

  // Try to extract IP from LOCATION header if remoteAddress wasn't provided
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

  return {
    ip,
    name: headers['dlna-devicename.lge.com']
      ? decodeURIComponent(headers['dlna-devicename.lge.com'])
      : server || `LG webOS TV (${ip || 'unknown'})`,
    location,
    usn,
    st,
    server,
    isLgWebOs,
  };
}

/**
 * Scan the local Wi-Fi for LG webOS TVs via UDP multicast SSDP.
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
    if (parsed.isLgWebOs && parsed.ip) {
      found.set(parsed.ip, parsed);
    }
  });

  const packet = buildSsdpSearchPacket(LG_WEBOS_ST, Math.max(1, Math.floor(timeoutMs / 1000)));
  // Fire twice for flaky home routers 🙃
  socket.send(packet, 0, packet.length, SSDP_PORT, SSDP_MULTICAST_ADDR);
  setTimeout(() => {
    try {
      socket.send(packet, 0, packet.length, SSDP_PORT, SSDP_MULTICAST_ADDR);
    } catch {
      // socket may already be closed
    }
  }, 400);

  await new Promise((r) => setTimeout(r, timeoutMs));
  socket.close();
  return [...found.values()];
}
