import test from 'node:test';
import assert from 'node:assert/strict';
import { createMockLgTv } from '../../web-bridge/src/sim/mock-lg-tv.mjs';
import { handleRpcMessage, disconnectMcpClient } from '../server.mjs';

test('openlg-mcp handles initialize, tools/list, telemetry, channel zap, fuzzy app launch, and toast', async () => {
  const tv = createMockLgTv({ host: '127.0.0.1', port: 0 });
  const tvInfo = await tv.start();
  process.env.OPENLG_TV_HOST = tvInfo.host;
  process.env.OPENLG_TV_PORT = String(tvInfo.port);
  process.env.OPENLG_TV_TLS = '0';

  try {
    const init = await handleRpcMessage({ jsonrpc: '2.0', id: 1, method: 'initialize', params: {} });
    assert.equal(init.result.serverInfo.name, 'openlg-mcp');

    const list = await handleRpcMessage({ jsonrpc: '2.0', id: 2, method: 'tools/list', params: {} });
    assert.ok(list.result.tools.length >= 14);

    // Full telemetry dump
    const tel = await handleRpcMessage({
      jsonrpc: '2.0',
      id: 3,
      method: 'tools/call',
      params: { name: 'tv_telemetry', arguments: { host: tvInfo.host } },
    });
    const parsedTel = JSON.parse(tel.result.content[0].text);
    assert.equal(parsedTel.model, 'OLED55C4PUA');
    assert.equal(parsedTel.tunedChannelsCount, 3);
    assert.equal(parsedTel.currentChannel.number, '7');

    // Channel zap by query
    await handleRpcMessage({
      jsonrpc: '2.0',
      id: 4,
      method: 'tools/call',
      params: { name: 'tv_channel', arguments: { action: 'open', query: 'Sci-Fi' } },
    });
    assert.equal(tv.state.channel, 42);

    // Fuzzy app launch ("youtube" -> youtube.leanback.v4) + Toast
    await handleRpcMessage({
      jsonrpc: '2.0',
      id: 5,
      method: 'tools/call',
      params: { name: 'tv_apps', arguments: { action: 'launch', app: 'youtube' } },
    });
    assert.equal(tv.state.activeApp, 'youtube.leanback.v4');

    await handleRpcMessage({
      jsonrpc: '2.0',
      id: 6,
      method: 'tools/call',
      params: { name: 'tv_toast', arguments: { message: 'MCP says hi 🤖' } },
    });
    assert.equal(tv.state.toasts[0].message, 'MCP says hi 🤖');

    // Native YouTube deep-link + Interactive Alert + System Apps + Picture Settings
    await handleRpcMessage({
      jsonrpc: '2.0',
      id: 7,
      method: 'tools/call',
      params: { name: 'tv_youtube', arguments: { query: 'https://youtu.be/dQw4w9WgXcQ' } },
    });
    assert.equal(tv.state.lastYoutubeTarget, 'https://www.youtube.com/tv?v=dQw4w9WgXcQ');

    await handleRpcMessage({
      jsonrpc: '2.0',
      id: 8,
      method: 'tools/call',
      params: { name: 'tv_alert', arguments: { title: 'Test', message: 'Pop!', buttons: ['OK'] } },
    });
    assert.equal(tv.state.alerts[0].title, 'Test');

    const sysAppsReply = await handleRpcMessage({
      jsonrpc: '2.0',
      id: 9,
      method: 'tools/call',
      params: { name: 'tv_system_apps', arguments: {} },
    });
    assert.ok(JSON.parse(sysAppsReply.result.content[0].text).total >= 2);

    await handleRpcMessage({
      jsonrpc: '2.0',
      id: 10,
      method: 'tools/call',
      params: { name: 'tv_settings', arguments: { action: 'set', category: 'picture', settings: { pictureMode: 'filmMaker' } } },
    });
    assert.equal(tv.state.settings.picture.pictureMode, 'filmMaker');
  } finally {
    disconnectMcpClient();
    await tv.stop();
  }
});
