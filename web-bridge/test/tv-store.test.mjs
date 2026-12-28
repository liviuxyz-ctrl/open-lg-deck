import test from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs/promises';
import os from 'node:os';
import path from 'node:path';
import {
  loadTvProfiles,
  saveTvProfile,
  findProfile,
  normalizeMac,
  isDifferentHardwareMac,
} from '../src/protocol/tv-store.mjs';

test('normalizeMac and isDifferentHardwareMac handle standard formats cleanly', () => {
  assert.equal(normalizeMac('aa-bb-cc-11-22-33'), 'AA:BB:CC:11:22:33');
  assert.equal(normalizeMac('not-a-mac'), '');
  assert.equal(isDifferentHardwareMac('aa:bb:cc:11:22:33', 'AA:BB:CC:11:22:33'), false);
  assert.equal(isDifferentHardwareMac('AA:BB:CC:11:22:33', 'AA:BB:CC:44:55:66'), true);
  assert.equal(isDifferentHardwareMac('AA:BB:CC:11:22:33', ''), false);
});

test('Multi-home TV store keeps two homes on the EXACT SAME IP (192.168.1.42) isolated by MAC with per-TV YouTube links', async () => {
  const dir = await fs.mkdtemp(path.join(os.tmpdir(), 'openlg-multihome-'));
  const storePath = path.join(dir, 'paired-tvs.json');
  const legacyYtPath = path.join(dir, 'yt-lounge.json');

  try {
    // 1. Seed legacy IP-keyed paired-tvs.json + legacy global yt-lounge.json (House #1)
    await fs.writeFile(
      storePath,
      JSON.stringify({
        '192.168.1.42': {
          host: '192.168.1.42',
          port: 3001,
          useTls: true,
          mac: 'AA:BB:CC:11:22:33',
          clientKey: 'KEY_HOME_1',
          nickname: 'Living Room',
          updatedAt: '2026-12-28T20:00:00.000Z',
        },
      }),
      'utf8'
    );
    await fs.writeFile(
      legacyYtPath,
      JSON.stringify({
        screenId: 'YT_SCREEN_HOME_1',
        loungeToken: 'YT_TOK_1',
        screenName: 'Home 1 YouTube',
      }),
      'utf8'
    );

    // 2. Load triggers automatic MAC migration + attaches legacy YouTube link to House #1
    const migrated = await loadTvProfiles(storePath, { legacyYtPath });
    assert.ok(migrated['AA:BB:CC:11:22:33']);
    assert.equal(migrated['192.168.1.42'], undefined);
    assert.equal(migrated['AA:BB:CC:11:22:33'].youtube?.screenId, 'YT_SCREEN_HOME_1');

    // 3. Travel to second home where router ALSO assigns 192.168.1.42 to a DIFFERENT LG TV!
    await saveTvProfile(storePath, {
      host: '192.168.1.42',
      port: 3001,
      useTls: true,
      mac: 'AA:BB:CC:44:55:66',
      clientKey: 'KEY_HOME_2',
      nickname: 'Cabin Living Room',
    });

    // 4. Attach second home's own YouTube Lounge link
    await saveTvProfile(storePath, {
      mac: 'AA:BB:CC:44:55:66',
      host: '192.168.1.42',
      youtube: {
        screenId: 'YT_SCREEN_HOME_2',
        loungeToken: 'YT_TOK_2',
        screenName: 'Cabin YouTube',
      },
    });

    const both = await loadTvProfiles(storePath);
    assert.equal(Object.keys(both).length, 2);

    // House #1 is 100% intact!
    assert.equal(both['AA:BB:CC:11:22:33'].clientKey, 'KEY_HOME_1');
    assert.equal(both['AA:BB:CC:11:22:33'].nickname, 'Living Room');
    assert.equal(both['AA:BB:CC:11:22:33'].youtube?.screenId, 'YT_SCREEN_HOME_1');

    // Second home has its own key & YouTube link!
    assert.equal(both['AA:BB:CC:44:55:66'].clientKey, 'KEY_HOME_2');
    assert.equal(both['AA:BB:CC:44:55:66'].nickname, 'Cabin Living Room');
    assert.equal(both['AA:BB:CC:44:55:66'].youtube?.screenId, 'YT_SCREEN_HOME_2');

    // Lookup by room nickname works cleanly (for MCP & UI!)
    assert.equal(findProfile(both, { host: 'Living Room' })?.id, 'AA:BB:CC:11:22:33');
    assert.equal(findProfile(both, { host: 'Cabin Living Room' })?.id, 'AA:BB:CC:44:55:66');

    // 5. If DHCP shifts second home TV from .9 -> .42, saving by MAC updates host in place without losing YouTube link!
    await saveTvProfile(storePath, {
      mac: 'AA:BB:CC:44:55:66',
      host: '192.168.100.42',
    });
    const afterDhcp = await loadTvProfiles(storePath);
    assert.equal(Object.keys(afterDhcp).length, 2);
    assert.equal(afterDhcp['AA:BB:CC:44:55:66'].host, '192.168.100.42');
    assert.equal(afterDhcp['AA:BB:CC:44:55:66'].clientKey, 'KEY_HOME_2');
    assert.equal(afterDhcp['AA:BB:CC:44:55:66'].youtube?.screenId, 'YT_SCREEN_HOME_2');
  } finally {
    await fs.rm(dir, { recursive: true, force: true });
  }
});
