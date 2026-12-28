// ⚡ Wake-on-LAN (WoL) Magic Packet Builder & Broadcaster
// Because screaming "WAKE UP" at a sleeping OLED TV over Wi-Fi doesn't work,
// we yell 6 bytes of 0xFF followed by its MAC address 16 times into UDP port 9. 📣📺

import dgram from 'node:dgram';

const MAC_REGEX = /^([0-9a-fA-F]{2}[:-]?){5}[0-9a-fA-F]{2}$/;

/**
 * Normalize a MAC address into 6 raw bytes.
 * Accepts `AA:BB:CC:DD:EE:FF`, `AA-BB-CC-DD-EE-FF`, or `AABBCCDDEEFF`.
 */
export function parseMacAddress(mac) {
  if (typeof mac !== 'string' || !MAC_REGEX.test(mac.trim())) {
    throw new Error(`Invalid MAC address "${mac}" — expected format like AA:BB:CC:DD:EE:FF`);
  }
  const clean = mac.trim().replace(/[:-]/g, '');
  const bytes = Buffer.alloc(6);
  for (let i = 0; i < 6; i++) {
    bytes[i] = parseInt(clean.slice(i * 2, i * 2 + 2), 16);
  }
  return bytes;
}

/**
 * Build a standard 102-byte Wake-on-LAN magic packet:
 *   [0xFF x 6] + [MAC x 16] = 102 bytes of pure caffeine ☕
 */
export function buildMagicPacket(mac) {
  const macBytes = parseMacAddress(mac);
  const packet = Buffer.alloc(6 + 16 * 6);
  packet.fill(0xff, 0, 6);
  for (let i = 0; i < 16; i++) {
    macBytes.copy(packet, 6 + i * 6);
  }
  return packet;
}

/**
 * Broadcast a WoL magic packet on the LAN.
 * Sends 3 bursts spaced 80ms apart because UDP packets occasionally wander into the void.
 */
export async function sendWakeOnLan(mac, { broadcastAddress = '255.255.255.255', port = 9, bursts = 3 } = {}) {
  const packet = buildMagicPacket(mac);
  const socket = dgram.createSocket('udp4');

  await new Promise((resolve, reject) => {
    socket.once('error', reject);
    socket.bind(0, () => {
      try {
        socket.setBroadcast(true);
        resolve();
      } catch (err) {
        reject(err);
      }
    });
  });

  try {
    for (let i = 0; i < bursts; i++) {
      await new Promise((resolve, reject) => {
        socket.send(packet, 0, packet.length, port, broadcastAddress, (err) => {
          if (err) reject(err);
          else resolve();
        });
      });
      if (i + 1 < bursts) {
        await new Promise((r) => setTimeout(r, 80));
      }
    }
  } finally {
    socket.close();
  }

  return { mac: mac.trim().toUpperCase(), broadcastAddress, port, bytesSent: packet.length, bursts };
}
