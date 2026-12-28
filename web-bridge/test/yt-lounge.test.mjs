import test from 'node:test';
import assert from 'node:assert/strict';
import { normalizePairingCode, parseLoungeChunks, YouTubeLoungeClient } from '../src/protocol/yt-lounge.mjs';
import { YouTubeAdGuard } from '../src/protocol/ad-guard.mjs';

test('YouTube Lounge pairing code normalizer strips dashes and spaces', () => {
  assert.equal(normalizePairingCode('123 456 789 012'), '123456789012');
  assert.equal(normalizePairingCode('123-456-789-012'), '123456789012');
  assert.throws(() => normalizePairingCode('123'));
});

test('YouTube Lounge length-prefixed chunk parser extracts SID, gsessionid, and nowPlaying', () => {
  const frame1 = JSON.stringify([[0, ['c', 'SID_ABC123']], [1, ['S', 'GSESS_XYZ']]]);
  const frame2 = JSON.stringify([[2, ['nowPlaying', { videoId: 'dQw4w9WgXcQ', currentTime: '42', duration: '212', state: '1' }]]]);
  const raw = `${frame1.length}\n${frame1}\n${frame2.length}\n${frame2}\n`;

  const { events, rest } = parseLoungeChunks(raw);
  assert.equal(rest, '');
  assert.equal(events.length, 3);
  assert.equal(events[0].type, 'c');
  assert.equal(events[0].data, 'SID_ABC123');
  assert.equal(events[1].type, 'S');
  assert.equal(events[2].type, 'nowPlaying');
  assert.equal(events[2].data.videoId, 'dQw4w9WgXcQ');
});

test('YouTubeLoungeClient snapshot interpolates progress percentage cleanly', () => {
  const yt = new YouTubeLoungeClient({ screenId: 'scr1', loungeToken: 'tok1', screenName: 'Living Room YT' });
  yt.state.videoId = 'dQw4w9WgXcQ';
  yt.state.playerState = 2; // Paused
  yt.state.currentTime = 50;
  yt.state.duration = 200;
  const snap = yt.getSnapshot();
  assert.equal(snap.progressPct, 25);
  assert.equal(snap.stateLabel, 'Paused');
});

test('YouTubeAdGuard auto-mutes during ads, triggers skipAd, and restores unmuted state (respecting manual mute)', async () => {
  const guard = new YouTubeAdGuard({ autoMute: true, autoSkip: true });
  let tvMuted = false;
  let skippedCount = 0;

  const hooks = {
    getTvMuted: async () => tvMuted,
    setTvMute: async (m) => { tvMuted = m; },
    skipAd: async () => { skippedCount += 1; },
  };

  // 1. Ad starts -> TV auto-mutes
  await guard.handleSnapshot({ adPlaying: true, currentTime: 1 }, hooks);
  assert.equal(tvMuted, true);
  assert.equal(guard.mutedByGuard, true);

  // 2. Ad reaches 5s -> auto-skip fires
  await guard.handleSnapshot({ adPlaying: true, currentTime: 6 }, hooks);
  assert.equal(skippedCount, 1);

  // 3. Ad ends -> TV unmutes back to normal
  await guard.handleSnapshot({ adPlaying: false, playerState: 1, currentTime: 0 }, hooks);
  assert.equal(tvMuted, false);
  assert.equal(guard.mutedByGuard, false);

  // 4. If user manually muted before ad, guard must NOT unmute when ad ends!
  tvMuted = true;
  await guard.handleSnapshot({ adPlaying: true, currentTime: 1 }, hooks);
  assert.equal(guard.mutedByGuard, false);
  await guard.handleSnapshot({ adPlaying: false, playerState: 1, currentTime: 0 }, hooks);
  assert.equal(tvMuted, true);
  guard.clearTimer();
});

test('YouTubeLoungeClient tracks TV queue (mdxExpandedReceiverVideoIdList), nextVideo, autoplayUpNext, speed, and devices', async () => {
  const yt = new YouTubeLoungeClient({ screenId: 'scr1', loungeToken: 'tok1', screenName: 'Living Room YT' });
  // Pre-seed cache so unit test runs 100% offline with zero network calls
  yt._metaCache.set('vidA1111111', { videoId: 'vidA1111111', title: 'Episode 1', author: 'Creator', thumbnail: 't1', url: 'u1' });
  yt._metaCache.set('vidB2222222', { videoId: 'vidB2222222', title: 'Episode 2', author: 'Creator', thumbnail: 't2', url: 'u2' });
  yt._metaCache.set('vidC3333333', { videoId: 'vidC3333333', title: 'Autoplay Pick', author: 'Other', thumbnail: 't3', url: 'u3' });

  await yt._processEvents([
    { seq: 1, type: 'loungeStatus', data: { queueId: 'Q_123', devices: JSON.stringify([{ name: 'YouTube on TV', type: 'LOUNGE_SCREEN', app: 'lb-v4' }]) } },
    { seq: 2, type: 'onHasPreviousNextChanged', data: { hasPrevious: 'false', hasNext: 'true' } },
    { seq: 3, type: 'onAutoplayModeChanged', data: { autoplayMode: 'ENABLED' } },
    { seq: 4, type: 'onPlaybackSpeedChanged', data: { playbackSpeed: '1.25' } },
    { seq: 5, type: 'nowPlaying', data: { videoId: 'vidA1111111', listId: 'Q_123', mdxExpandedReceiverVideoIdList: 'vidA1111111,vidB2222222', currentTime: '10', duration: '100', state: '1' } },
  ]);

  let snap = yt.getSnapshot();
  assert.equal(snap.listId, 'Q_123');
  assert.equal(snap.hasNext, true);
  assert.equal(snap.autoplayMode, 'ENABLED');
  assert.equal(snap.playbackSpeed, 1.25);
  assert.equal(snap.connectedDevices.length, 1);
  assert.equal(snap.queue.length, 2);
  assert.equal(snap.queue[0].isCurrent, true);
  assert.equal(snap.queue[1].isNext, true);
  assert.equal(snap.nextVideo?.videoId, 'vidB2222222');
  assert.equal(snap.nextVideo?.source, 'queue');

  // When queue only has current video, autoplayUpNext fills nextVideo!
  await yt._processEvents([
    { seq: 6, type: 'playlistModified', data: { videoIds: 'vidA1111111' } },
    { seq: 7, type: 'autoplayUpNext', data: { videoId: 'vidC3333333' } },
  ]);
  snap = yt.getSnapshot();
  assert.equal(snap.queue.length, 1);
  assert.equal(snap.nextVideo?.videoId, 'vidC3333333');
  assert.equal(snap.nextVideo?.source, 'autoplay');
});
