// 🏠 Multi-Home, MAC-Keyed TV & Per-TV YouTube Lounge Profile Store
// Keys every paired LG TV by its hardware MAC address (fallback: `ip:<host>` until MAC is read)
// so two different homes on the same home subnet (e.g. both using 192.168.1.42!) NEVER
// overwrite each other's clientKey, room name, or YouTube Lounge link! 📺🌍

import fs from 'node:fs/promises';
import path from 'node:path';

/**
 * Normalize a MAC address to uppercase colon-separated form (e.g. "AA:BB:CC:11:22:33").
 * Returns '' if input isn't a valid 6-byte MAC address.
 */
export function normalizeMac(raw) {
  const hex = String(raw || '').replace(/[^0-9a-f]/gi, '').toUpperCase();
  if (hex.length !== 12) return '';
  return hex.match(/.{2}/g).join(':');
}

/**
 * Extract the best canonical MAC from a TV record (mac / wifiMac / wiredMac).
 */
export function extractRecordMac(rec = {}) {
  return normalizeMac(rec.mac) || normalizeMac(rec.wifiMac) || normalizeMac(rec.wiredMac) || '';
}

/**
 * Compute canonical storage key for a TV record.
 */
export function profileKeyFor(rec = {}) {
  const mac = extractRecordMac(rec);
  if (mac) return mac;
  if (rec.profileId && !String(rec.profileId).startsWith('ip:')) {
    const idMac = normalizeMac(rec.profileId);
    if (idMac) return idMac;
  }
  const host = String(rec.host || '').trim();
  return host ? `ip:${host}` : '';
}

/**
 * Check whether two TV records definitely refer to DIFFERENT physical TVs (both have MACs and they differ).
 */
export function isDifferentHardwareMac(macA, macB) {
  const a = normalizeMac(macA);
  const b = normalizeMac(macB);
  return Boolean(a && b && a !== b);
}

/**
 * Load all saved TV profiles from disk, seamlessly migrating:
 *   1. Legacy IP-keyed entries ("192.168.1.42": { mac: "AA:..." }) -> MAC-keyed entries ("AA:...": { ... })
 *   2. Legacy standalone `yt-lounge.json` -> attached to the most recent TV profile if none has YouTube yet
 */
export async function loadTvProfiles(storePath, { legacyYtPath = '' } = {}) {
  let raw = {};
  try {
    raw = JSON.parse(await fs.readFile(storePath, 'utf8'));
  } catch {
    raw = {};
  }

  const migrated = {};
  let dirty = false;

  for (const [oldKey, val] of Object.entries(raw || {})) {
    if (!val || typeof val !== 'object') continue;
    const host = val.host || (/^\d+\.\d+\.\d+\.\d+$/.test(oldKey) ? oldKey : '');
    const mac = extractRecordMac(val) || normalizeMac(oldKey);
    const id = mac || (host ? `ip:${host}` : oldKey);
    if (id !== oldKey || val.id !== id) dirty = true;

    const existing = migrated[id];
    const merged = existing
      ? {
          ...existing,
          ...val,
          id,
          host: val.host || host || existing.host || '',
          mac: mac || existing.mac || '',
          youtube: val.youtube || existing.youtube || undefined,
        }
      : {
          ...val,
          id,
          host,
          mac: mac || '',
        };
    if (!merged.youtube) delete merged.youtube;
    migrated[id] = merged;
  }

  // One-time migration of legacy global yt-lounge.json onto the most recent TV profile
  if (legacyYtPath) {
    const list = listProfilesSorted(migrated);
    const anyHasYt = list.some((p) => p.youtube?.screenId);
    if (!anyHasYt && list.length > 0) {
      try {
        const legacyYt = JSON.parse(await fs.readFile(legacyYtPath, 'utf8'));
        if (legacyYt?.screenId) {
          const target = list[0];
          migrated[target.id] = {
            ...target,
            youtube: {
              screenId: legacyYt.screenId,
              loungeToken: legacyYt.loungeToken || '',
              screenName: legacyYt.screenName || 'YouTube on TV',
              updatedAt: legacyYt.updatedAt || new Date().toISOString(),
            },
          };
          dirty = true;
        }
      } catch {
        // No legacy yt-lounge.json — totally fine
      }
    }
  }

  if (dirty && Object.keys(migrated).length > 0) {
    await writeProfilesRaw(storePath, migrated).catch(() => {});
  }

  return migrated;
}

async function writeProfilesRaw(storePath, profiles) {
  await fs.mkdir(path.dirname(storePath), { recursive: true });
  await fs.writeFile(storePath, JSON.stringify(profiles, null, 2), 'utf8');
}

/**
 * Save or update a TV profile safely keyed by MAC (or `ip:<host>` before MAC is known).
 * Never overwrites a different physical TV that happens to share the same LAN IP in another home!
 */
export async function saveTvProfile(storePath, patch = {}, { legacyYtPath = '' } = {}) {
  const profiles = await loadTvProfiles(storePath, { legacyYtPath });
  const incomingMac = extractRecordMac(patch);
  const incomingHost = String(patch.host || '').trim();
  const explicitId = patch.profileId || patch.id || '';

  // Find existing record safely (never match a record with a DIFFERENT hardware MAC!)
  let existing = null;
  if (incomingMac && profiles[incomingMac]) {
    existing = profiles[incomingMac];
  } else if (explicitId && profiles[explicitId] && !isDifferentHardwareMac(profiles[explicitId].mac, incomingMac)) {
    existing = profiles[explicitId];
  } else if (incomingHost && profiles[`ip:${incomingHost}`] && !isDifferentHardwareMac(profiles[`ip:${incomingHost}`].mac, incomingMac)) {
    existing = profiles[`ip:${incomingHost}`];
  } else if (!incomingMac && incomingHost) {
    // Only fall back to host match when caller didn't supply a conflicting MAC
    existing = listProfilesSorted(profiles).find((p) => p.host === incomingHost) || null;
  }

  const finalMac = incomingMac || extractRecordMac(existing) || '';
  const finalHost = incomingHost || existing?.host || '';
  const finalId = finalMac || (finalHost ? `ip:${finalHost}` : explicitId);
  if (!finalId) throw new Error('Cannot save TV profile without MAC or host IP');

  // If upgrading a temporary `ip:<host>` record to a canonical MAC key, remove the temp IP key
  if (finalMac && existing?.id && existing.id !== finalId && existing.id.startsWith('ip:')) {
    delete profiles[existing.id];
  }
  if (finalMac && finalHost && profiles[`ip:${finalHost}`] && !isDifferentHardwareMac(profiles[`ip:${finalHost}`].mac, finalMac)) {
    existing = { ...profiles[`ip:${finalHost}`], ...existing };
    delete profiles[`ip:${finalHost}`];
  }

  const next = {
    ...(existing || {}),
    ...patch,
    id: finalId,
    host: finalHost,
    mac: finalMac,
    updatedAt: new Date().toISOString(),
  };
  delete next.profileId;
  if (patch.youtube === null) {
    delete next.youtube;
  } else if (patch.youtube) {
    next.youtube = { ...patch.youtube, updatedAt: new Date().toISOString() };
  } else if (existing?.youtube) {
    next.youtube = existing.youtube;
  }

  profiles[finalId] = next;
  await writeProfilesRaw(storePath, profiles);
  return next;
}

/**
 * Look up a saved TV profile by profileId, MAC address, nickname, or IP address.
 */
export function findProfile(profiles, { profileId = '', mac = '', host = '', nickname = '' } = {}) {
  const all = listProfilesSorted(profiles);
  if (profileId && profiles[profileId]) return profiles[profileId];

  const normMac = normalizeMac(mac) || normalizeMac(profileId);
  if (normMac) {
    const byMac =
      profiles[normMac] ||
      all.find((p) =>
        normalizeMac(p.mac) === normMac ||
        normalizeMac(p.wifiMac) === normMac ||
        normalizeMac(p.wiredMac) === normMac
      );
    if (byMac) return byMac;
  }

  if (nickname) {
    const q = String(nickname).trim().toLowerCase();
    const byNick = all.find((p) => String(p.nickname || '').trim().toLowerCase() === q);
    if (byNick) return byNick;
  }

  if (host) {
    // Also allow passing a room nickname or MAC in the host field (e.g., MCP `host: "Living Room"`)
    const q = String(host).trim().toLowerCase();
    const byNick = all.find((p) => String(p.nickname || '').trim().toLowerCase() === q);
    if (byNick) return byNick;

    const byHost = all.find((p) => p.host === host);
    if (byHost) return byHost;
  }

  return null;
}

/**
 * Return saved TV profiles sorted most-recently-used first.
 */
export function listProfilesSorted(profiles = {}) {
  return Object.values(profiles)
    .filter((p) => p && typeof p === 'object')
    .sort((a, b) => String(b.updatedAt || '').localeCompare(String(a.updatedAt || '')));
}
