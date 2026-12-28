import test from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs/promises';
import os from 'node:os';
import path from 'node:path';
import { createBridgeServer } from '../src/server.mjs';
import { createMockLgTv } from '../src/sim/mock-lg-tv.mjs';

test('End-to-end LAN bridge + Mock LG webOS TV (volume, pointer, keyboard, OLED off, toast, macros)', async () => {
  const bridge = createBridgeServer({ host: '127.0.0.1', port: 0, demo: true });
  const { port } = await bridge.start();
  const base = `http://127.0.0.1:${port}`;

  try {
    const post = async (p, body = {}, expectedStatus = 200) => {
      const r = await fetch(`${base}${p}`, {
        method: 'POST',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify(body),
      });
      assert.equal(r.status, expectedStatus, `Expected ${expectedStatus} for POST ${p}`);
      return r.json();
    };

    // 1. Health & auto-connected simulated TV
    const health = await fetch(`${base}/api/health`).then((r) => r.json());
    assert.equal(health.connected, true);
    assert.equal(health.demo, true);

    // 2. Volume + Mute
    await post('/api/volume', { volume: 33 });
    const vol = await fetch(`${base}/api/volume`).then((r) => r.json());
    assert.equal(vol.volume, 33);

    // 3. Pointer Input Socket (buttons + trackpad)
    await post('/api/button', { name: 'HOME' });
    await post('/api/pointer/move', { dx: 40, dy: -25 });
    await post('/api/pointer/click');

    // 4. Remote Keyboard (IME)
    await post('/api/keyboard', { action: 'insert', text: 'lofi beats' });
    await post('/api/keyboard', { action: 'delete', count: 1 });

    // 5. TV Toast + OLED Screen Off
    await post('/api/toast', { message: 'Pizza arrived 🍕' });
    await post('/api/power/screen', { on: false });

    // 6. Multi-step Macro ("movie-night")
    const macroRes = await post('/api/macros/movie-night/run');
    assert.equal(macroRes.stepsExecuted, 4);

    // 7. Audio Output Switcher + Beam URL + Native YouTube + Interactive Alert + EPG + System Apps + Picture Settings + Sleep + Custom Macro
    await post('/api/audio/output', { output: 'external_arc' });
    await post('/api/url', { url: 'https://youtube.com/watch?v=dQw4w9WgXcQ' });
    await post('/api/youtube', { query: 'https://youtu.be/dQw4w9WgXcQ' });
    await post('/api/alert', { title: 'Dinner', message: 'Pause movie?', buttons: ['Yes', 'No'] });
    const epg = await fetch(`${base}/api/epg`).then((r) => r.json());
    assert.ok(epg.programs.length >= 1);
    const sysApps = await fetch(`${base}/api/expert/system-apps`).then((r) => r.json());
    assert.ok(sysApps.count >= 2);
    await post('/api/settings', { category: 'picture', settings: { pictureMode: 'game', backlight: 60 } });
    const settingsRes = await fetch(`${base}/api/settings`).then((r) => r.json());
    assert.equal(settingsRes.picture.pictureMode, 'game');
    assert.equal(settingsRes.picture.backlight, 60);
    const status = await fetch(`${base}/api/tv/status`).then((r) => r.json());
    assert.equal(status.soundOutput, 'external_arc');
    assert.equal(status.webOsVersion, '24.1.0');

    const sleepRes = await post('/api/sleep', { minutes: 15, mode: 'screenOff' });
    assert.equal(sleepRes.active, true);
    await post('/api/sleep', { minutes: 0 });

    const created = await post('/api/macros', {
      name: 'Gaming Mode 🎮',
      description: 'HDMI 1 + Soundbar + Vol 22',
      steps: [
        { action: 'switchInput', inputId: 'HDMI_1' },
        { action: 'soundOutput', output: 'external_arc' },
        { action: 'setVolume', volume: 22 },
      ],
    }, 201);
    assert.equal(created.macro.id, 'gaming-mode');
    const customRun = await post('/api/macros/gaming-mode/run');
    assert.equal(customRun.stepsExecuted, 3);
    await fetch(`${base}/api/macros/gaming-mode`, { method: 'DELETE' });

    // Verify full simulated TV state reflects every single command!
    const { state } = await fetch(`${base}/api/sim/state`).then((r) => r.json());
    assert.equal(state.volume, 22); // set by gaming-mode macro
    assert.equal(state.activeInput, 'HDMI_1'); // set by gaming-mode macro
    assert.equal(state.soundOutput, 'external_arc');
    assert.equal(state.lastOpenedUrl, 'https://youtube.com/watch?v=dQw4w9WgXcQ');
    assert.equal(state.screenOn, false);
    assert.equal(state.lastButton, 'HOME');
    assert.equal(state.pointer.x, 1000);
    assert.equal(state.pointer.y, 515);
    assert.equal(state.keyboardText, 'lofi beat');
    assert.ok(state.toasts.some((t) => t.message.includes('Movie Night')));
    assert.ok(state.toasts.some((t) => t.message === 'Pizza arrived 🍕'));
  } finally {
    await bridge.stop();
  }
});

test('8-digit PIN pairing flow + persistent client-key reuse across reconnects', async () => {
  const tmpStore = path.join(os.tmpdir(), `openlg-test-${Date.now()}.json`);
  const tv = createMockLgTv({ host: '127.0.0.1', port: 0 });
  const tvInfo = await tv.start();
  const bridge = createBridgeServer({ host: '127.0.0.1', port: 0, demo: false, storePath: tmpStore });
  const { port } = await bridge.start();
  const base = `http://127.0.0.1:${port}`;

  try {
    // 1. Start PIN pairing -> bridge returns awaiting_pin without blocking
    const r1 = await fetch(`${base}/api/connect`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ host: tvInfo.host, port: tvInfo.port, pairingType: 'PIN' }),
    }).then((r) => r.json());
    assert.equal(r1.status, 'awaiting_pin');

    // 2. Wrong PIN fails cleanly
    const bad = await fetch(`${base}/api/pair/pin`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ pin: '00000000' }),
    });
    assert.equal(bad.status, 500);

    // 3. Correct PIN completes registration and persists client-key to disk!
    const ok = await fetch(`${base}/api/pair/pin`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ pin: '12345678' }),
    }).then((r) => r.json());
    assert.equal(ok.status, 'registered');
    assert.equal(ok.clientKey, 'mock-lg-client-key-9001');

    // 4. Reconnect with same IP -> reuses saved client-key immediately (no PIN needed!)
    const r2 = await fetch(`${base}/api/connect`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ host: tvInfo.host, port: tvInfo.port, pairingType: 'PIN' }),
    }).then((r) => r.json());
    assert.equal(r2.status, 'registered');
    assert.equal(r2.connected, true);
  } finally {
    await bridge.stop();
    await tv.stop();
    await fs.rm(tmpStore, { force: true });
  }
});
