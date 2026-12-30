// OpenLG Deck — Industrial Hardware Console Controller
// Zero dependencies, pure ES module, talks to our Node LAN bridge over clean JSON.
// Fun fact: LG webOS speaks SSAP over WebSocket AND a separate raw-text socket just
// for the Magic Remote air-mouse. We tame both so your laptop mouse feels native.

const $ = (sel) => document.querySelector(sel);
const $$ = (sel) => [...document.querySelectorAll(sel)];

const state = {
  connected: false,
  demo: false,
  profileId: null,
  savedTvs: [],
  muted: false,
  screenOn: true,
  isPlaying: true,
  soundOutput: null,
  foregroundApp: null,
  activeInput: null,
  sleepEndsAt: null,
  sleepMode: 'powerOff',
  selectedSleepMode: 'powerOff',
  sensitivity: 1.6,
  kbRemoteActive: false,
  inputs: [],
  apps: [],
  macros: [],
};

function esc(value) {
  return String(value ?? '')
    .replace(/&/g, '&amp;')
    .replace(/</g, '&lt;')
    .replace(/>/g, '&gt;')
    .replace(/"/g, '&quot;')
    .replace(/'/g, '&#39;');
}

function flash(msg) {
  const el = $('#feedback');
  if (el) el.textContent = msg;
}

async function api(path, opts = {}) {
  const res = await fetch(path, {
    headers: { 'Content-Type': 'application/json' },
    ...opts,
    body: opts.body !== undefined ? JSON.stringify(opts.body) : undefined,
  });
  const data = await res.json().catch(() => ({}));
  if (!res.ok) throw new Error(data.error || `HTTP ${res.status}`);
  if (state.demo && !path.startsWith('/api/pointer/')) {
    refreshSimHud();
  }
  return data;
}

$('#btn-save-room')?.addEventListener('click', async () => {
  const nickname = $('#room-name-input')?.value.trim();
  const host = $('#ip-input')?.value.trim();
  const mac = $('#wol-mac-input')?.value.trim();
  if (!nickname) {
    flash('Type a room label like "Living Room OLED" first.');
    return;
  }
  try {
    await api('/api/saved/rename', { method: 'POST', body: { profileId: state.profileId, mac, host, nickname } });
    flash(`Saved room name: "${nickname}"`);
    await Promise.all([refreshTvStatus(), loadSavedTvsList()]);
  } catch (err) {
    flash(`Save failed: ${err.message}`);
  }
});

async function loadSavedTvsList() {
  try {
    const { tvs } = await api('/api/saved');
    state.savedTvs = tvs || [];
    const container = $('#discovered-list');
    if (container && state.savedTvs.length && !container.dataset.hasScanResults) {
      container.innerHTML = state.savedTvs
        .map((t) => {
          const active = state.profileId && state.profileId === t.id;
          const label = t.nickname || t.model || t.host;
          const brandTag = t.brand === 'samsung' ? 'SAMSUNG · ' : '';
          const ytTag = t.youtube?.screenId ? ' · YT' : '';
          return `<button class="hw-chip ${active ? 'is-selected' : ''}" type="button" data-pick-ip="${esc(t.host || '')}" data-pick-mac="${esc(t.mac || '')}" data-pick-profile="${esc(t.id || '')}" data-pick-brand="${esc(t.brand || 'lg')}" data-pick-tls="${t.useTls ? '1' : '0'}" title="${esc(t.mac || t.host || '')}">
            <span class="led ${active ? 'led-emerald' : 'led-amber'}" aria-hidden="true"></span>
            <span>${esc(brandTag + label)}</span>
            <span class="mono muted-note">${esc(t.host || '')}${ytTag}</span>
          </button>`;
        })
        .join('');
    }
  } catch { /* ignore */ }
}

// --- Connection LED & Drawer Helpers ---

function setConnLed(mode) {
  const led = $('#conn-led');
  led.className = 'led';
  if (mode === 'connected') led.classList.add('led-emerald');
  else if (mode === 'pending') led.classList.add('led-amber');
  else if (mode === 'error') led.classList.add('led-crimson');
}

function setDrawerOpen(open) {
  $('#conn-drawer').classList.toggle('hidden', !open);
  $('#btn-toggle-drawer').setAttribute('aria-expanded', String(open));
}

function pulseKey(selector) {
  const el = $(selector);
  if (!el) return;
  el.classList.add('is-pressed');
  setTimeout(() => el.classList.remove('is-pressed'), 130);
}

// --- Live Telemetry & Simulated TV HUD ---

function formatAppLabel(appId) {
  if (!appId) return '—';
  const match = state.apps.find((a) => a.id === appId);
  if (match?.title) return match.title;
  const tail = appId.split('.').pop();
  return tail || appId;
}

function updateVolumeUI(volume, muted) {
  if (typeof volume === 'number') {
    $('#vol-slider').value = volume;
    $('#vol-label').textContent = muted ? `${volume}% (Muted)` : `${volume}%`;
    $('#readout-vol').textContent = muted ? 'MUTE' : `${volume}`;
  }
  if (typeof muted === 'boolean') {
    state.muted = muted;
    $('#btn-mute').classList.toggle('is-muted', muted);
  }
}

function updateAudioOutputUI(output) {
  state.soundOutput = output || null;
  $$('[data-audio-out]').forEach((btn) => {
    btn.classList.toggle('active', btn.dataset.audioOut === state.soundOutput);
  });
}

function updateScreenButtonUI() {
  const btn = $('#btn-screen');
  const label = $('#btn-screen-label');
  btn.classList.toggle('is-active', !state.screenOn);
  label.textContent = state.screenOn ? 'OLED Off' : 'OLED On';
}

function updateSleepCountdown() {
  const cell = $('#readout-sleep-cell');
  const readout = $('#readout-sleep');
  const statusEl = $('#sleep-status-text');

  if (!state.sleepEndsAt) {
    cell.classList.add('hidden');
    statusEl.textContent = 'Inactive';
    return;
  }

  const remainingMs = new Date(state.sleepEndsAt).getTime() - Date.now();
  if (remainingMs <= 0) {
    state.sleepEndsAt = null;
    cell.classList.add('hidden');
    statusEl.textContent = 'Completed';
    return;
  }

  const totalSec = Math.ceil(remainingMs / 1000);
  const mins = Math.floor(totalSec / 60);
  const secs = String(totalSec % 60).padStart(2, '0');
  const clock = `${mins}:${secs}`;
  const modeLabel = state.sleepMode === 'screenOff' ? 'OLED Off' : 'Power Off';

  cell.classList.remove('hidden');
  readout.textContent = clock;
  statusEl.textContent = `${clock} → ${modeLabel}`;
}

async function refreshTvStatus() {
  if (!state.connected) return;
  try {
    const status = await api('/api/tv/status');
    const modelStr = [status.nickname, status.tvModel, status.webOsVersion ? `webOS ${status.webOsVersion}` : '']
      .filter(Boolean)
      .join(' · ');
    $('#readout-model').textContent = modelStr || 'LG webOS';
    if (status.profileId) state.profileId = status.profileId;
    if ($('#readout-mac')) $('#readout-mac').textContent = status.mac || '—';
    if (status.mac && $('#wol-mac-input') && !$('#wol-mac-input').value) {
      $('#wol-mac-input').value = status.mac;
    }
    if (status.nickname && $('#room-name-input') && !$('#room-name-input').value) {
      $('#room-name-input').value = status.nickname;
    }
    state.foregroundApp = status.foregroundApp;
    $('#readout-app').textContent = formatAppLabel(status.foregroundApp);
    updateVolumeUI(status.volume, status.muted);
    updateAudioOutputUI(status.soundOutput);
    state.sleepEndsAt = status.sleepEndsAt || null;
    state.sleepMode = status.sleepMode || 'powerOff';
    updateSleepCountdown();
    renderAppsAndInputs();
  } catch {
    // Keep last known good telemetry if a transient poll blips
  }
}

async function refreshSimHud() {
  try {
    const { demo, state: sim } = await fetch('/api/sim/state').then((r) => r.json());
    state.demo = Boolean(demo);
    if (!demo || !sim) return;

    $('#sim-hud').classList.remove('hidden');
    $('#sim-tv-name').textContent = sim.name;
    $('#sim-vol').textContent = sim.muted ? `${sim.volume} (M)` : String(sim.volume);
    $('#sim-ch').textContent = String(sim.channel);
    $('#sim-input').textContent = sim.activeInput;
    $('#sim-app').textContent = sim.activeApp.split('.').pop();
    $('#sim-audio').textContent = sim.soundOutput || 'tv_speaker';
    $('#sim-cursor').textContent = `${Math.round(sim.pointer.x)}, ${Math.round(sim.pointer.y)}`;

    state.activeInput = sim.activeInput;
    state.screenOn = Boolean(sim.screenOn);
    updateScreenButtonUI();

    const badge = $('#sim-screen-badge');
    badge.textContent = sim.powerOn ? (sim.screenOn ? 'Screen On' : 'OLED Off') : 'Standby';
    badge.classList.toggle('off', !sim.screenOn || !sim.powerOn);

    const toastEl = $('#sim-toast');
    if (sim.toasts && sim.toasts[0]) {
      toastEl.classList.remove('hidden');
      toastEl.textContent = `TV Toast: ${sim.toasts[0].message}`;
    } else {
      toastEl.classList.add('hidden');
    }
  } catch {
    // Simulator HUD is optional — never break the remote if poll fails
  }
}

// --- Apps, HDMI Inputs & Macros Rendering ---

function renderAppsAndInputs() {
  const query = ($('#apps-search')?.value || '').trim().toLowerCase();

  const filteredInputs = state.inputs.filter((d) =>
    `${d.label || ''} ${d.id || ''}`.toLowerCase().includes(query)
  );
  const filteredApps = state.apps.filter((a) =>
    `${a.title || ''} ${a.id || ''}`.toLowerCase().includes(query)
  );

  $('#inputs-count').textContent = String(filteredInputs.length);
  $('#apps-count').textContent = String(filteredApps.length);

  $('#inputs-grid').innerHTML = filteredInputs.length
    ? filteredInputs
        .map((d) => {
          const isCurrent = state.activeInput === d.id || state.foregroundApp === `com.webos.app.${String(d.id).toLowerCase()}`;
          const dotClass = d.connected === false ? 'led' : 'led led-emerald';
          return `
            <button class="tile-btn ${isCurrent ? 'is-active' : ''}" type="button" data-switch="${esc(d.id)}">
              <span class="tile-main">
                <span class="${dotClass}" aria-hidden="true"></span>
                <span class="tile-title">${esc(d.label || d.id)}</span>
              </span>
              <span class="mono muted-note">${esc(d.id)}</span>
            </button>`;
        })
        .join('')
    : `<div class="empty-state">${state.connected ? 'No matching HDMI inputs.' : 'Connect a TV to load HDMI inputs.'}</div>`;

  $('#apps-grid').innerHTML = filteredApps.length
    ? filteredApps
        .map((a) => {
          const isCurrent = state.foregroundApp === a.id;
          const rawIcon = String(a.icon || '');
          const isUrlIcon = /^https?:\/\//i.test(rawIcon);
          const bgStyle = a.bgColor ? `style="background:${esc(a.bgColor)}"` : '';
          const iconHtml = isUrlIcon
            ? `<span class="app-icon-wrap" ${bgStyle}><img class="app-icon-img" src="/api/icon?url=${encodeURIComponent(rawIcon)}" alt="" loading="lazy" onerror="this.style.display='none'" /></span>`
            : `<span class="app-icon-glyph">${esc(rawIcon || '▪')}</span>`;
          return `
            <button class="tile-btn ${isCurrent ? 'is-active' : ''}" type="button" data-launch="${esc(a.id)}" title="${esc(a.title || a.id)} (${esc(a.id)})">
              <span class="tile-main">
                ${iconHtml}
                <span class="tile-title">${esc(a.title || a.id)}</span>
              </span>
              ${isCurrent ? '<span class="led led-amber" title="Active app"></span>' : ''}
            </button>`;
        })
        .join('')
    : `<div class="empty-state">${state.connected ? 'No matching webOS apps.' : 'Connect a TV to load installed apps.'}</div>`;
}

async function loadAppsAndInputs() {
  if (!state.connected) {
    renderAppsAndInputs();
    return;
  }
  try {
    const [inputsRes, appsRes] = await Promise.all([api('/api/inputs'), api('/api/apps')]);
    state.inputs = inputsRes.devices || [];
    state.apps = appsRes.launchPoints || [];
    renderAppsAndInputs();
  } catch (err) {
    flash(`Could not load apps or inputs: ${err.message}`);
  }
}

function renderMacros() {
  $('#macros-count').textContent = String(state.macros.length);
  $('#macros-list').innerHTML = state.macros.length
    ? state.macros
        .map((m) => `
          <div class="macro-row">
            <div class="macro-meta">
              <span class="macro-title">${esc(m.name)}</span>
              <span class="macro-desc">${esc(m.description || `${m.steps?.length || 0} steps`)}</span>
            </div>
            <div class="macro-actions">
              <button class="hw-btn hw-btn-amber" type="button" data-macro-run="${esc(m.id)}">Run</button>
              ${m.custom ? `<button class="hw-btn hw-btn-danger-ghost" type="button" data-macro-delete="${esc(m.id)}" title="Delete custom macro">Delete</button>` : ''}
            </div>
          </div>`)
        .join('')
    : '<div class="empty-state">No macros defined yet.</div>';
}

async function loadMacros() {
  try {
    const { macros } = await api('/api/macros');
    state.macros = macros || [];
    renderMacros();
  } catch (err) {
    flash(`Failed to load macros: ${err.message}`);
  }
}

// --- Bootstrapping ---

async function init() {
  const health = await api('/api/health');
  state.demo = Boolean(health.demo);
  state.connected = Boolean(health.connected);

  if (health.target?.profileId) state.profileId = health.target.profileId;
  if (health.target?.host) $('#ip-input').value = health.target.host;
  if (health.target?.mac) $('#wol-mac-input').value = health.target.mac;
  if (health.target?.useTls) $('#tls-check').checked = true;
  if (health.target?.pairingType) $('#pair-mode').value = health.target.pairingType;

  if (health.awaitingPin) {
    setConnLed('pending');
    setDrawerOpen(true);
    $('#pin-bar').classList.remove('hidden');
    $('#status-line').textContent = `Awaiting 8-digit PIN for ${health.target?.host || 'TV'}`;
  } else if (health.connected) {
    setConnLed('connected');
    setDrawerOpen(false);
    const label = health.target?.nickname || health.target?.name || `${health.target?.host}:${health.target?.port}`;
    $('#status-line').textContent = state.demo ? `Demo connected: ${label}` : `Connected: ${label}`;
    await Promise.all([loadAppsAndInputs(), loadMacros(), refreshTvStatus(), refreshSimHud(), loadSavedTvsList()]);
  } else {
    setConnLed('off');
    setDrawerOpen(true);
    $('#status-line').textContent = 'Not connected — scan LAN or pick a saved TV';
    await loadSavedTvsList();
    if (state.savedTvs[0]) {
      $('#ip-input').value = state.savedTvs[0].host || '';
      $('#wol-mac-input').value = state.savedTvs[0].mac || '';
      $('#tls-check').checked = Boolean(state.savedTvs[0].useTls);
      $('#pair-mode').value = state.savedTvs[0].pairingType || 'PROMPT';
      $('#status-line').textContent = `Saved TV ready: ${state.savedTvs[0].nickname || state.savedTvs[0].host}`;
    }
    renderAppsAndInputs();
    await loadMacros();
  }

  // Keep sleep countdown crisp every second
  setInterval(updateSleepCountdown, 1000);
  // Gentle telemetry refresh when connected and tab is visible
  setInterval(() => {
    if (state.connected && !document.hidden) {
      refreshTvStatus();
    }
  }, 10000);
}

// --- Tabs & Collapsible Drawers ---

$$('.deck-tab').forEach((tab) => {
  tab.addEventListener('click', () => {
    $$('.deck-tab').forEach((t) => {
      t.classList.remove('active');
      t.setAttribute('aria-selected', 'false');
    });
    $$('.deck-panel').forEach((p) => p.classList.remove('active'));
    tab.classList.add('active');
    tab.setAttribute('aria-selected', 'true');
    $(`#tab-${tab.dataset.tab}`).classList.add('active');
  });
});

$('#btn-toggle-drawer').addEventListener('click', () => {
  const isHidden = $('#conn-drawer').classList.contains('hidden');
  setDrawerOpen(isHidden);
});

$('#btn-toggle-numpad').addEventListener('click', () => {
  const grid = $('#numpad-grid');
  const open = grid.classList.contains('hidden');
  grid.classList.toggle('hidden', !open);
  $('#btn-toggle-numpad').setAttribute('aria-expanded', String(open));
});

// --- Connection, PIN Pairing, Scan LAN & Wake-on-LAN ---

$('#btn-scan').addEventListener('click', async () => {
  flash('Scanning local Wi-Fi (SSDP + /24 TCP sweep) for LG & Samsung TVs…');
  try {
    const { devices } = await api('/api/discover');
    const savedHtml = (state.savedTvs || [])
      .map((t) => {
        const active = state.profileId && state.profileId === t.id;
        const label = t.nickname || t.model || t.host;
        const brandTag = t.brand === 'samsung' ? 'SAMSUNG · ' : '';
        const ytTag = t.youtube?.screenId ? ' · YT' : '';
        return `<button class="hw-chip ${active ? 'is-selected' : ''}" type="button" data-pick-ip="${esc(t.host || '')}" data-pick-mac="${esc(t.mac || '')}" data-pick-profile="${esc(t.id || '')}" data-pick-brand="${esc(t.brand || 'lg')}" data-pick-tls="${t.useTls ? '1' : '0'}" title="Saved: ${esc(t.mac || t.host || '')}">
          <span class="led ${active ? 'led-emerald' : 'led-amber'}" aria-hidden="true"></span>
          <span>Saved: ${esc(brandTag + label)}</span>
          <span class="mono muted-note">${esc(t.host || '')}${ytTag}</span>
        </button>`;
      })
      .join('');
    const foundHtml = devices
      .map(
        (d) => `<button class="hw-chip" type="button" data-pick-ip="${esc(d.ip)}" data-pick-mac="${esc(d.mac || '')}" data-pick-brand="${esc(d.brand || 'lg')}" data-pick-tls="${d.useTls ? '1' : '0'}" data-pick-name="${esc(d.name || '')}">
          <span class="led led-emerald" aria-hidden="true"></span>
          <span>${d.brand === 'samsung' ? 'SAMSUNG' : 'LG'} · ${esc(d.name || 'Smart TV')}</span>
          <span class="mono muted-note">${esc(d.ip)}</span>
        </button>`
      )
      .join('');
    $('#discovered-list').dataset.hasScanResults = '1';
    $('#discovered-list').innerHTML =
      (foundHtml || '<span class="muted-note">No awake LG/Samsung TVs found on this LAN right now (turn TV on or tap Wake TV).</span>') +
      savedHtml;
    flash(`LAN scan complete: ${devices.length} awake TV(s) found.`);
  } catch (err) {
    flash(`Scan failed: ${err.message}`);
  }
});

$('#btn-connect').addEventListener('click', async () => {
  const host = $('#ip-input').value.trim();
  const brand = $('#brand-select')?.value || 'lg';
  const useTls = $('#tls-check').checked;
  const pairingType = $('#pair-mode').value;
  const mac = $('#wol-mac-input').value.trim();
  if (!host) {
    flash('Enter a TV IP address first.');
    $('#ip-input').focus();
    return;
  }

  $('#pin-bar').classList.add('hidden');
  setConnLed('pending');
  flash(pairingType === 'PIN' ? `Requesting 8-digit PIN on ${host}…` : `Connecting to ${host} (approve prompt on TV if asked)…`);

  try {
    const res = await api('/api/connect', {
      method: 'POST',
      body: { host, brand, useTls, pairingType, mac, profileId: state.pendingProfileId || '' },
    });
    state.pendingProfileId = '';

    if (res.status === 'awaiting_pin') {
      state.connected = false;
      $('#pin-bar').classList.remove('hidden');
      $('#pin-input').focus();
      $('#status-line').textContent = `Enter PIN shown on ${host}`;
      flash('Check your TV screen and submit the 8-digit PIN.');
      return;
    }

    state.connected = true;
    state.profileId = res.target?.profileId || null;
    setConnLed('connected');
    setDrawerOpen(false);
    $('#status-line').textContent = `Connected: ${res.target.nickname || res.target.host}:${res.target.port}`;
    await Promise.all([loadAppsAndInputs(), refreshTvStatus(), refreshSimHud(), refreshYoutubeLive(), loadSavedTvsList()]);
    flash(`Connected to ${res.target.nickname || res.target.host}. Profile saved by MAC (${res.target.mac || 'pending'}).`);
  } catch (err) {
    state.connected = false;
    setConnLed('error');
    flash(`Connection failed: ${err.message}`);
  }
});

$('#btn-submit-pin').addEventListener('click', async () => {
  const pin = $('#pin-input').value.trim();
  if (!pin) return;
  flash('Verifying 8-digit PIN…');
  try {
    const res = await api('/api/pair/pin', { method: 'POST', body: { pin } });
    state.connected = true;
    setConnLed('connected');
    $('#pin-bar').classList.add('hidden');
    $('#pin-input').value = '';
    setDrawerOpen(false);
    $('#status-line').textContent = `Connected: ${res.target.host}:${res.target.port}`;
    await Promise.all([loadAppsAndInputs(), refreshTvStatus(), refreshSimHud()]);
    flash('PIN accepted and client key stored.');
  } catch (err) {
    flash(`PIN pairing failed: ${err.message}`);
  }
});

$('#pin-input').addEventListener('keydown', (e) => {
  if (e.key === 'Enter') $('#btn-submit-pin').click();
});

$('#btn-disconnect').addEventListener('click', async () => {
  try {
    await api('/api/disconnect', { method: 'POST' });
    state.connected = false;
    state.profileId = null;
    setConnLed('off');
    $('#pin-bar').classList.add('hidden');
    $('#status-line').textContent = 'Disconnected';
    $('#readout-model').textContent = '—';
    $('#readout-app').textContent = '—';
    $('#readout-vol').textContent = '--';
    await Promise.all([refreshYoutubeLive(), loadSavedTvsList()]);
    flash('Disconnected from TV.');
  } catch (err) {
    flash(`Disconnect error: ${err.message}`);
  }
});

$('#btn-wol').addEventListener('click', async () => {
  const mac = $('#wol-mac-input').value.trim();
  if (!mac && !state.demo) {
    flash('Enter your TV MAC address to send a Wake-on-LAN magic packet.');
    $('#wol-mac-input').focus();
    return;
  }
  try {
    const res = await api('/api/wol', { method: 'POST', body: { mac } });
    flash(`Wake-on-LAN magic packet dispatched to ${res.mac || mac}.`);
  } catch (err) {
    flash(`Wake-on-LAN failed: ${err.message}`);
  }
});

// --- Delegated Click Handler (Remote Keys, Apps, Inputs, Macros, Toasts, Sleep) ---

document.body.addEventListener('click', async (e) => {
  const btn = e.target.closest('button');
  if (!btn) return;

  try {
    if (btn.dataset.btn) {
      await api('/api/button', { method: 'POST', body: { name: btn.dataset.btn } });
      flash(`Key sent: ${btn.dataset.btn}`);
    } else if (btn.dataset.vol) {
      const r = await api('/api/volume', { method: 'POST', body: { action: btn.dataset.vol } });
      if (typeof r.volume === 'number') updateVolumeUI(r.volume, state.muted);
      flash(`Volume ${btn.dataset.vol}`);
    } else if (btn.dataset.ch) {
      await api('/api/channel', { method: 'POST', body: { action: btn.dataset.ch } });
      flash(`Channel ${btn.dataset.ch}`);
    } else if (btn.dataset.media) {
      await api('/api/media', { method: 'POST', body: { action: btn.dataset.media } });
      if (btn.dataset.media === 'play') state.isPlaying = true;
      if (btn.dataset.media === 'pause' || btn.dataset.media === 'stop') state.isPlaying = false;
      flash(`Transport: ${btn.dataset.media}`);
    } else if (btn.dataset.action === 'power-off') {
      await api('/api/power/off', { method: 'POST' });
      flash('Power off command sent.');
    } else if (btn.dataset.audioOut) {
      const output = btn.dataset.audioOut;
      await api('/api/audio/output', { method: 'POST', body: { output } });
      updateAudioOutputUI(output);
      flash(`Audio output switched to ${btn.textContent.trim()}.`);
    } else if (btn.dataset.switch) {
      await api('/api/inputs/switch', { method: 'POST', body: { inputId: btn.dataset.switch } });
      state.activeInput = btn.dataset.switch;
      renderAppsAndInputs();
      refreshTvStatus();
      flash(`Switched input to ${btn.dataset.switch}.`);
    } else if (btn.dataset.launch) {
      await api('/api/apps/launch', { method: 'POST', body: { id: btn.dataset.launch } });
      state.foregroundApp = btn.dataset.launch;
      $('#readout-app').textContent = formatAppLabel(btn.dataset.launch);
      renderAppsAndInputs();
      flash(`Launched ${formatAppLabel(btn.dataset.launch)}.`);
    } else if (btn.dataset.quickToast) {
      const message = btn.dataset.quickToast;
      await api('/api/toast', { method: 'POST', body: { message } });
      flash(`TV toast sent: "${message}"`);
    } else if (btn.dataset.sleepMode) {
      state.selectedSleepMode = btn.dataset.sleepMode;
      $$('[data-sleep-mode]').forEach((b) =>
        b.classList.toggle('active', b.dataset.sleepMode === state.selectedSleepMode)
      );
    } else if (btn.dataset.sleepMin !== undefined) {
      const minutes = Number(btn.dataset.sleepMin);
      const res = await api('/api/sleep', {
        method: 'POST',
        body: { minutes, mode: state.selectedSleepMode },
      });
      state.sleepEndsAt = res.sleepEndsAt || null;
      state.sleepMode = res.mode || state.selectedSleepMode;
      updateSleepCountdown();
      flash(
        minutes > 0
          ? `Sleep timer armed for ${minutes} min (${state.sleepMode === 'screenOff' ? 'OLED Off' : 'Power Off'}).`
          : 'Sleep timer cancelled.'
      );
    } else if (btn.dataset.macroRun) {
      const r = await api(`/api/macros/${encodeURIComponent(btn.dataset.macroRun)}/run`, { method: 'POST' });
      flash(`Executed "${r.name}" (${r.stepsExecuted} step${r.stepsExecuted === 1 ? '' : 's'}).`);
      refreshTvStatus();
    } else if (btn.dataset.macroDelete) {
      await api(`/api/macros/${encodeURIComponent(btn.dataset.macroDelete)}`, { method: 'DELETE' });
      await loadMacros();
      flash('Custom macro deleted.');
    } else if (btn.dataset.pickIp) {
      $('#ip-input').value = btn.dataset.pickIp;
      // Clear stale MAC & Room Name when picking a newly discovered TV so we never collide with another saved TV!
      $('#wol-mac-input').value = btn.dataset.pickMac || '';
      if (!btn.dataset.pickProfile && $('#room-name-input')) {
        $('#room-name-input').value = btn.dataset.pickName || '';
      }
      if (btn.dataset.pickBrand && $('#brand-select')) $('#brand-select').value = btn.dataset.pickBrand;
      if (btn.dataset.pickTls !== undefined) $('#tls-check').checked = btn.dataset.pickTls === '1';
      state.pendingProfileId = btn.dataset.pickProfile || '';
      $('#btn-connect').click();
    }
  } catch (err) {
    flash(`Error: ${err.message}`);
  }
});

// --- Volume Slider, Mute & OLED Toggle ---

$('#btn-mute').addEventListener('click', async () => {
  try {
    const nextMuted = !state.muted;
    await api('/api/volume', { method: 'POST', body: { mute: nextMuted } });
    updateVolumeUI(Number($('#vol-slider').value), nextMuted);
    flash(nextMuted ? 'Audio muted.' : 'Audio unmuted.');
  } catch (err) {
    flash(`Mute error: ${err.message}`);
  }
});

$('#vol-slider').addEventListener('input', (e) => {
  const volume = Number(e.target.value);
  $('#vol-label').textContent = `${volume}%`;
  $('#readout-vol').textContent = `${volume}`;
});

$('#vol-slider').addEventListener('change', async (e) => {
  try {
    const volume = Number(e.target.value);
    await api('/api/volume', { method: 'POST', body: { volume } });
    updateVolumeUI(volume, false);
    flash(`Volume set to ${volume}%.`);
  } catch (err) {
    flash(`Volume error: ${err.message}`);
  }
});

async function toggleOledScreen() {
  const nextOn = !state.screenOn;
  await api('/api/power/screen', { method: 'POST', body: { on: nextOn } });
  state.screenOn = nextOn;
  updateScreenButtonUI();
  flash(nextOn ? 'OLED panel turned back on.' : 'OLED panel off — audio continues.');
}

$('#btn-screen').addEventListener('click', () => {
  toggleOledScreen().catch((err) => flash(`OLED toggle error: ${err.message}`));
});

// --- Apps Search & Refresh ---

$('#apps-search').addEventListener('input', renderAppsAndInputs);
$('#btn-refresh-apps').addEventListener('click', async () => {
  await loadAppsAndInputs();
  flash('Refreshed HDMI inputs and installed apps.');
});

// --- Live Keyboard & Beam URL ---

async function sendKeyboardText() {
  const input = $('#kb-input');
  const text = input.value;
  if (!text) return;
  try {
    await api('/api/keyboard', { method: 'POST', body: { action: 'insert', text } });
    input.value = '';
    flash(`Typed "${text}" on TV.`);
  } catch (err) {
    flash(`Keyboard error: ${err.message}`);
  }
}

$('#btn-kb-send').addEventListener('click', sendKeyboardText);
$('#kb-input').addEventListener('keydown', (e) => {
  if (e.key === 'Enter') {
    e.preventDefault();
    sendKeyboardText();
  }
});
$('#btn-kb-del').addEventListener('click', () =>
  api('/api/keyboard', { method: 'POST', body: { action: 'delete', count: 1 } })
    .then(() => flash('Sent backspace to TV.'))
    .catch((err) => flash(`Keyboard error: ${err.message}`))
);
$('#btn-kb-enter').addEventListener('click', () =>
  api('/api/keyboard', { method: 'POST', body: { action: 'enter' } })
    .then(() => flash('Sent Enter key to TV.'))
    .catch((err) => flash(`Keyboard error: ${err.message}`))
);

async function beamUrl() {
  const input = $('#url-input');
  let targetUrl = input.value.trim();
  if (!targetUrl) return;
  if (!/^https?:\/\//i.test(targetUrl)) {
    targetUrl = `https://${targetUrl}`;
  }
  try {
    await api('/api/url', { method: 'POST', body: { url: targetUrl } });
    input.value = '';
    flash(`Beamed URL to TV: ${targetUrl}`);
  } catch (err) {
    flash(`Beam URL error: ${err.message}`);
  }
}

$('#btn-beam-url').addEventListener('click', beamUrl);
$('#url-input').addEventListener('keydown', (e) => {
  if (e.key === 'Enter') {
    e.preventDefault();
    beamUrl();
  }
});

// --- Quick Toast & Custom Macro Builder ---

async function sendCustomToast() {
  const input = $('#toast-input');
  const message = input.value.trim();
  if (!message) return;
  try {
    await api('/api/toast', { method: 'POST', body: { message } });
    input.value = '';
    flash(`TV toast sent: "${message}"`);
  } catch (err) {
    flash(`Toast error: ${err.message}`);
  }
}

$('#btn-toast').addEventListener('click', sendCustomToast);
$('#toast-input').addEventListener('keydown', (e) => {
  if (e.key === 'Enter') {
    e.preventDefault();
    sendCustomToast();
  }
});

$('#macro-form').addEventListener('submit', async (e) => {
  e.preventDefault();
  const name = $('#macro-name').value.trim();
  const inputId = $('#macro-input').value;
  const volRaw = $('#macro-volume').value.trim();
  const sound = $('#macro-sound').value;
  const toastMsg = $('#macro-toast').value.trim();

  const steps = [];
  const summaryParts = [];

  if (inputId) {
    steps.push({ action: 'switchInput', inputId });
    summaryParts.push(inputId.replace('_', ' '));
  }
  if (volRaw !== '') {
    const volume = Math.max(0, Math.min(100, Number(volRaw)));
    steps.push({ action: 'setVolume', volume });
    summaryParts.push(`Vol ${volume}`);
  }
  if (sound) {
    steps.push({ action: 'soundOutput', output: sound });
    summaryParts.push(sound.replace('_', ' '));
  }
  if (toastMsg) {
    steps.push({ action: 'toast', message: toastMsg });
    summaryParts.push(`"${toastMsg}"`);
  }

  if (!name || steps.length === 0) {
    flash('Provide a macro name and at least one action (input, volume, sound, or toast).');
    return;
  }

  try {
    await api('/api/macros', {
      method: 'POST',
      body: {
        name,
        description: summaryParts.join(' → '),
        steps,
      },
    });
    e.target.reset();
    await loadMacros();
    flash(`Saved custom macro "${name}".`);
  } catch (err) {
    flash(`Could not save macro: ${err.message}`);
  }
});

// --- LIVE AIR-MOUSE & TRACKPAD ENGINE ---
// Batches high-frequency pointer deltas on requestAnimationFrame (~40-60Hz)
// with a small in-flight guard so rapid mouse flicks stay silky and never pile up HTTP.

const pad = $('#trackpad');
const dot = $('#trackpad-cursor-dot');
const lockLed = $('#lock-led');
const lockBtn = $('#btn-pointer-lock');
const lockLabel = $('#pointer-lock-label');
const trackpadStatus = $('#trackpad-status');

let pendingDx = 0;
let pendingDy = 0;
let moveRaf = null;
let moveInFlight = false;
let lastMoveFlushAt = 0;
const MIN_MOVE_INTERVAL_MS = 22; // ~45Hz sweet spot for LAN HTTP without queue bloat

let pendingScrollDx = 0;
let pendingScrollDy = 0;
let scrollRaf = null;
let lastScrollFlushAt = 0;

// Subtle visual telemetry dot that deflects inside the recessed pad while moving
let dotResetTimer = null;
function nudgePadDot(dx, dy) {
  const clampedX = Math.max(-72, Math.min(72, dx * 1.4));
  const clampedY = Math.max(-52, Math.min(52, dy * 1.4));
  dot.style.transform = `translate(${clampedX}px, ${clampedY}px)`;
  clearTimeout(dotResetTimer);
  dotResetTimer = setTimeout(() => {
    dot.style.transform = 'translate(0px, 0px)';
  }, 180);
}

function scheduleMoveFlush() {
  if (moveRaf) return;
  moveRaf = requestAnimationFrame(flushMoveQueue);
}

async function flushMoveQueue(now) {
  moveRaf = null;
  if (moveInFlight) {
    if (pendingDx || pendingDy) scheduleMoveFlush();
    return;
  }
  if (now - lastMoveFlushAt < MIN_MOVE_INTERVAL_MS) {
    if (pendingDx || pendingDy) scheduleMoveFlush();
    return;
  }

  const dx = Math.round(pendingDx);
  const dy = Math.round(pendingDy);
  pendingDx -= dx;
  pendingDy -= dy;

  if (dx === 0 && dy === 0) return;

  moveInFlight = true;
  lastMoveFlushAt = now;
  nudgePadDot(dx, dy);

  try {
    await api('/api/pointer/move', { method: 'POST', body: { dx, dy } });
    if (state.demo) refreshSimHud();
  } catch {
    // Drop transient move errors quietly so cursor control stays responsive
  } finally {
    moveInFlight = false;
    if (Math.abs(pendingDx) >= 1 || Math.abs(pendingDy) >= 1) {
      scheduleMoveFlush();
    }
  }
}

function queuePointerMove(rawDx, rawDy) {
  pendingDx += rawDx * state.sensitivity;
  pendingDy += rawDy * state.sensitivity;
  scheduleMoveFlush();
}

function queuePointerScroll(rawDx, rawDy) {
  pendingScrollDx += rawDx;
  pendingScrollDy += rawDy;
  if (scrollRaf) return;
  scrollRaf = requestAnimationFrame(async (now) => {
    scrollRaf = null;
    if (now - lastScrollFlushAt < 35) {
      if (pendingScrollDx || pendingScrollDy) queuePointerScroll(0, 0);
      return;
    }
    const dx = Math.round(pendingScrollDx);
    const dy = Math.round(pendingScrollDy);
    pendingScrollDx = 0;
    pendingScrollDy = 0;
    if (!dx && !dy) return;
    lastScrollFlushAt = now;
    try {
      await api('/api/pointer/scroll', { method: 'POST', body: { dx, dy } });
    } catch {
      // ignore transient scroll blip
    }
  });
}

// Sensitivity Slider
$('#sens-slider').addEventListener('input', (e) => {
  state.sensitivity = Number(e.target.value);
  $('#sens-value').textContent = `${state.sensitivity.toFixed(1)}x`;
});

// Pointer Lock Mode (Real Physical Air-Mouse!)
function isPointerLocked() {
  return document.pointerLockElement === pad;
}

function updatePointerLockUI() {
  const locked = isPointerLocked();
  pad.classList.toggle('is-locked', locked);
  lockBtn.classList.toggle('hw-btn-locked', locked);
  lockLed.className = locked ? 'led led-emerald' : 'led';
  lockLabel.textContent = locked ? 'Mouse Captured (Esc)' : 'Capture Mouse';
  trackpadStatus.textContent = locked
    ? 'Live Air-Mouse active — move your mouse freely, press Esc to release'
    : 'Drag to glide cursor, tap to click, or capture your mouse';
}

lockBtn.addEventListener('click', () => {
  if (isPointerLocked()) {
    document.exitPointerLock();
    return;
  }
  if (!pad.requestPointerLock) {
    flash('Pointer Lock is not supported in this browser — drag directly on the pad instead.');
    return;
  }
  pad.requestPointerLock();
});

document.addEventListener('pointerlockchange', () => {
  updatePointerLockUI();
  if (isPointerLocked()) {
    flash('Air-Mouse locked — Left: Click, Right: Back, Middle: Home, Wheel: Scroll, Esc: Release.');
  } else {
    flash('Air-Mouse released.');
  }
});

document.addEventListener('pointerlockerror', () => {
  flash('Browser blocked Pointer Lock — click "Capture Mouse" again directly.');
});

// Mouse movement & clicks while Pointer Lock is active
document.addEventListener('mousemove', (e) => {
  if (!isPointerLocked()) return;
  if (e.movementX === 0 && e.movementY === 0) return;
  queuePointerMove(e.movementX, e.movementY);
});

pad.addEventListener('contextmenu', (e) => e.preventDefault());

document.addEventListener('mousedown', (e) => {
  if (!isPointerLocked()) return;
  e.preventDefault();
  if (e.button === 0) {
    api('/api/pointer/click', { method: 'POST' })
      .then(() => flash('Air-Mouse: Click'))
      .catch((err) => flash(`Click error: ${err.message}`));
  } else if (e.button === 2) {
    api('/api/button', { method: 'POST', body: { name: 'BACK' } })
      .then(() => flash('Air-Mouse: Back'))
      .catch((err) => flash(`Back error: ${err.message}`));
  } else if (e.button === 1) {
    api('/api/button', { method: 'POST', body: { name: 'HOME' } })
      .then(() => flash('Air-Mouse: Home'))
      .catch((err) => flash(`Home error: ${err.message}`));
  }
});

// Wheel scroll (works both locked and unlocked over the trackpad)
pad.addEventListener(
  'wheel',
  (e) => {
    e.preventDefault();
    // webOS scroll expects inverted natural delta for intuitive TV scrolling
    const dy = Math.sign(-e.deltaY) * Math.min(120, Math.max(18, Math.abs(e.deltaY) * 0.4));
    const dx = Math.sign(-e.deltaX) * Math.min(120, Math.abs(e.deltaX) * 0.4);
    queuePointerScroll(dx, dy);
  },
  { passive: false }
);

// Standard Drag / Tap / Two-Finger Touch Scroll (no Pointer Lock required!)
const activePointers = new Map();
let dragOrigin = null;
let dragMoved = false;
let twoFingerLastY = null;

pad.addEventListener('pointerdown', (e) => {
  if (isPointerLocked()) return;
  // Right-click on pad without lock still sends Back
  if (e.button === 2) {
    api('/api/button', { method: 'POST', body: { name: 'BACK' } }).catch(() => {});
    flash('Trackpad: Back');
    return;
  }
  if (e.button === 1) {
    e.preventDefault();
    api('/api/button', { method: 'POST', body: { name: 'HOME' } }).catch(() => {});
    flash('Trackpad: Home');
    return;
  }

  pad.setPointerCapture(e.pointerId);
  activePointers.set(e.pointerId, { x: e.clientX, y: e.clientY });

  if (activePointers.size === 1) {
    dragOrigin = { x: e.clientX, y: e.clientY };
    dragMoved = false;
    twoFingerLastY = null;
  } else if (activePointers.size === 2) {
    dragMoved = true;
    const pts = [...activePointers.values()];
    twoFingerLastY = (pts[0].y + pts[1].y) / 2;
  }
});

pad.addEventListener('pointermove', (e) => {
  if (isPointerLocked() || !activePointers.has(e.pointerId)) return;
  const prev = activePointers.get(e.pointerId);
  activePointers.set(e.pointerId, { x: e.clientX, y: e.clientY });

  if (activePointers.size === 2) {
    const pts = [...activePointers.values()];
    const avgY = (pts[0].y + pts[1].y) / 2;
    if (twoFingerLastY !== null) {
      const dy = (avgY - twoFingerLastY) * 1.8;
      if (Math.abs(dy) >= 2) queuePointerScroll(0, dy);
    }
    twoFingerLastY = avgY;
    return;
  }

  const dx = e.clientX - prev.x;
  const dy = e.clientY - prev.y;
  if (dragOrigin && Math.hypot(e.clientX - dragOrigin.x, e.clientY - dragOrigin.y) > 4) {
    dragMoved = true;
  }
  if (Math.abs(dx) + Math.abs(dy) < 0.5) return;
  queuePointerMove(dx * 1.25, dy * 1.25);
});

function releaseTrackpadPointer(e) {
  if (!activePointers.has(e.pointerId)) return;
  const wasSingle = activePointers.size === 1;
  activePointers.delete(e.pointerId);

  if (wasSingle && !dragMoved && !isPointerLocked()) {
    api('/api/pointer/click', { method: 'POST' })
      .then(() => flash('Trackpad: Tap click'))
      .catch((err) => flash(`Click error: ${err.message}`));
  }
  if (activePointers.size < 2) twoFingerLastY = null;
  if (activePointers.size === 0) dragOrigin = null;
}

pad.addEventListener('pointerup', releaseTrackpadPointer);
pad.addEventListener('pointercancel', releaseTrackpadPointer);

// --- Keyboard Remote Mode ---

const kbRemoteBtn = $('#btn-kb-remote');
const kbLegend = $('#kb-legend');

kbRemoteBtn.addEventListener('click', () => {
  state.kbRemoteActive = !state.kbRemoteActive;
  kbRemoteBtn.setAttribute('aria-pressed', String(state.kbRemoteActive));
  kbRemoteBtn.classList.toggle('hw-btn-active', state.kbRemoteActive);
  kbLegend.classList.toggle('hidden', !state.kbRemoteActive);
  flash(
    state.kbRemoteActive
      ? 'Keyboard Remote ON — Arrows, Enter, Backspace, Space, +/-, M, O now drive your TV.'
      : 'Keyboard Remote OFF.'
  );
});

function isTypingTarget(el) {
  if (!el) return false;
  const tag = el.tagName;
  return tag === 'INPUT' || tag === 'TEXTAREA' || tag === 'SELECT' || el.isContentEditable;
}

document.addEventListener('keydown', async (e) => {
  if (!state.kbRemoteActive || isTypingTarget(document.activeElement)) return;
  if (e.metaKey || e.ctrlKey || e.altKey) return;

  const keyMap = {
    ArrowUp: { btn: 'UP', sel: '[data-btn="UP"]' },
    ArrowDown: { btn: 'DOWN', sel: '[data-btn="DOWN"]' },
    ArrowLeft: { btn: 'LEFT', sel: '[data-btn="LEFT"]' },
    ArrowRight: { btn: 'RIGHT', sel: '[data-btn="RIGHT"]' },
    Enter: { btn: 'ENTER', sel: '[data-btn="ENTER"]' },
    Backspace: { btn: 'BACK', sel: '[data-btn="BACK"]' },
  };

  try {
    if (keyMap[e.key]) {
      e.preventDefault();
      const { btn, sel } = keyMap[e.key];
      pulseKey(sel);
      await api('/api/button', { method: 'POST', body: { name: btn } });
      flash(`Keyboard Remote: ${btn}`);
    } else if (e.code === 'Space') {
      e.preventDefault();
      const action = state.isPlaying ? 'pause' : 'play';
      state.isPlaying = !state.isPlaying;
      pulseKey(`[data-media="${action}"]`);
      await api('/api/media', { method: 'POST', body: { action } });
      flash(`Keyboard Remote: ${action}`);
    } else if (e.key === '+' || e.key === '=') {
      e.preventDefault();
      pulseKey('[data-vol="up"]');
      const r = await api('/api/volume', { method: 'POST', body: { action: 'up' } });
      if (typeof r.volume === 'number') updateVolumeUI(r.volume, state.muted);
      flash('Keyboard Remote: Volume +');
    } else if (e.key === '-' || e.key === '_') {
      e.preventDefault();
      pulseKey('[data-vol="down"]');
      const r = await api('/api/volume', { method: 'POST', body: { action: 'down' } });
      if (typeof r.volume === 'number') updateVolumeUI(r.volume, state.muted);
      flash('Keyboard Remote: Volume −');
    } else if (e.key === 'm' || e.key === 'M') {
      e.preventDefault();
      pulseKey('#btn-mute');
      $('#btn-mute').click();
    } else if (e.key === 'o' || e.key === 'O') {
      e.preventDefault();
      pulseKey('#btn-screen');
      await toggleOledScreen();
    }
  } catch (err) {
    flash(`Keyboard Remote error: ${err.message}`);
  }
});

init().catch((err) => {
  setConnLed('error');
  flash(`Bridge initialization error: ${err.message}`);
});

// --- Tab 4: Expert Telemetry, 3x MACs & 234-Channel Zapper ---
let expertChannels = [];
let lastExpertDump = null;

function normalizeChannelBaseName(name) {
  return String(name || '')
    .toLowerCase()
    .replace(/\b(uhd|4k|fhd|full\s*hd|hd|sd)\b/g, '')
    .replace(/[^a-z0-9]+/g, ' ')
    .trim();
}

function isChannelHd(ch) {
  return Boolean(ch.hd) || /\b(hd|fhd|4k|uhd)\b/i.test(ch.name || '');
}

let activeChannelCategory = 'all';

function classifyChannelCategory(ch) {
  const n = String(ch.name || '').toLowerCase();
  if (/(sport|eurosport|prima sport|digi sport|arena|fight|golf|motor)/.test(n)) return 'sports';
  if (/(hbo|cinemax|film|axn|amc|diva|epic drama|comedy|warner|tnt|pro cinema|paramount|fx|movie|cinema)/.test(n)) return 'movies';
  if (/(news|digi 24|digi24|cnn|bbc|euronews|romania tv|antena 3|realitatea|b1|tvr info|bloomberg|cnbc|france 24)/.test(n)) return 'news';
  if (/(discovery|nat geo|national geographic|history|viasat|animal|bbc earth|digi world|digi life|digi animal|travel|docu|science)/.test(n)) return 'docs';
  if (/(cartoon|nickelodeon|nick |disney|minimax|jimjam|boomerang|duck|baby|kids|trala)/.test(n)) return 'kids';
  if (/(mtv|kiss|utv|zu tv|magic tv|hit music|mezzo|music|rock|vh1|radio)/.test(n)) return 'music';
  return 'general';
}

function renderExpertChannels() {
  const q = ($('#channel-search')?.value || '').trim().toLowerCase();
  const dedupeHd = Boolean($('#channels-hd-dedupe')?.checked);
  const hideAdult = Boolean($('#channels-hide-adult')?.checked);
  const hideRadio = Boolean($('#channels-hide-radio')?.checked);

  let pool = expertChannels;
  let hiddenAdult = 0;
  if (hideAdult) {
    pool = pool.filter((ch) => {
      if (ch.adult || ch.locked) { hiddenAdult += 1; return false; }
      return true;
    });
  }
  if (hideRadio) {
    pool = pool.filter((ch) => !ch.radio);
  }

  let hiddenDupes = 0;
  if (dedupeHd) {
    const hdBases = new Set(
      pool.filter(isChannelHd).map((ch) => normalizeChannelBaseName(ch.name)).filter(Boolean)
    );
    pool = pool.filter((ch) => {
      if (isChannelHd(ch)) return true;
      const base = normalizeChannelBaseName(ch.name);
      if (base && hdBases.has(base)) {
        hiddenDupes += 1;
        return false;
      }
      return true;
    });
  }

  if (activeChannelCategory !== 'all') {
    pool = pool.filter((ch) => classifyChannelCategory(ch) === activeChannelCategory);
  }

  const filtered = pool.filter((ch) =>
    `${ch.number || ''} ${ch.name || ''} ${ch.type || ''}`.toLowerCase().includes(q)
  );
  const notes = [];
  if (hiddenDupes) notes.push(`${hiddenDupes} SD dupes`);
  if (hiddenAdult) notes.push(`${hiddenAdult} 18+`);
  $('#channels-count').textContent = notes.length
    ? `${filtered.length} shown (hid ${notes.join(', ')})`
    : `${filtered.length} / ${expertChannels.length}`;

  const grid = $('#channels-grid');
  if (!grid) return;
  grid.innerHTML = filtered.length
    ? filtered
        .slice(0, 140)
        .map(
          (ch) => `
          <button class="tile-btn" type="button" data-open-channel="${esc(ch.id)}" data-open-channel-num="${esc(ch.number)}" title="${esc(ch.name)} (${esc(ch.type)})">
            <span class="tile-main">
              <span class="ch-num-badge">${esc(ch.number || '?')}</span>
              <span class="tile-title">${esc(ch.name || ch.id)}</span>
            </span>
            ${ch.adult ? '<span class="adult-badge">18+</span>' : (isChannelHd(ch) ? '<span class="hd-badge">HD</span>' : '')}
          </button>`
        )
        .join('')
    : '<div class="empty-state">No matching channels found.</div>';
}

async function loadExpertTelemetry() {
  if (!state.connected) {
    flash('Connect to a TV first to inspect Expert Telemetry.');
    return;
  }
  flash('Fetching full LG webOS telemetry & channel tuner…');
  try {
    const [dump, chData] = await Promise.all([api('/api/expert/telemetry'), api('/api/channels')]);
    lastExpertDump = dump;
    expertChannels = chData.channels || [];

    const sys = dump.systemInfo || {};
    const conn = dump.connectionInfo || {};
    const curCh = dump.currentChannel || {};
    const epg = dump.programInfo?.programList?.[0];

    $('#exp-model').textContent = [sys.modelName, sys.serialNumber].filter(Boolean).join(' · ') || '—';
    $('#exp-wifi-mac').textContent = conn.wifiInfo?.macAddress || '—';
    $('#exp-wired-mac').textContent = conn.wiredInfo?.macAddress || '—';
    $('#exp-p2p-mac').textContent = conn.p2pInfo?.macAddress || '—';
    $('#exp-power').textContent = `${dump.powerState?.state || '—'} · ${dump.soundOutput?.soundOutput || '—'}`;

    const chSummary = curCh.channelNumber
      ? `#${curCh.channelNumber} ${curCh.channelName || ''}${epg?.programName ? ` — ${epg.programName}` : ''}`
      : 'Not on Live TV';
    $('#exp-channel').textContent = chSummary;

    const svcs = dump.services || [];
    $('#services-count').textContent = String(svcs.length);
    $('#services-pills').innerHTML = svcs
      .map((s) => `<span class="svc-pill">${esc(s.name)} v${esc(s.version)}</span>`)
      .join('');

    $('#expert-raw-json').textContent = JSON.stringify(dump, null, 2);
    renderExpertChannels();
    flash(`Loaded full telemetry: ${expertChannels.length} channels, ${svcs.length} SSAP services.`);
  } catch (err) {
    flash(`Telemetry error: ${err.message}`);
  }
}

$('#btn-refresh-expert')?.addEventListener('click', loadExpertTelemetry);
$('#channel-search')?.addEventListener('input', renderExpertChannels);
$('#btn-copy-expert')?.addEventListener('click', async () => {
  if (!lastExpertDump) return;
  await navigator.clipboard.writeText(JSON.stringify(lastExpertDump, null, 2));
  flash('Copied raw LG TV telemetry JSON to clipboard.');
});

document.addEventListener('click', async (e) => {
  const tab = e.target.closest('.deck-tab[data-tab="expert"]');
  if (tab && !lastExpertDump && state.connected) {
    loadExpertTelemetry();
  }
  const chBtn = e.target.closest('[data-open-channel]');
  if (chBtn) {
    try {
      await api('/api/channel', {
        method: 'POST',
        body: { channelId: chBtn.dataset.openChannel, channelNumber: chBtn.dataset.openChannelNum },
      });
      flash(`Zapped to channel #${chBtn.dataset.openChannelNum}`);
      setTimeout(loadExpertTelemetry, 450);
    } catch (err) {
      flash(`Channel zap failed: ${err.message}`);
    }
  }
});

// --- Superpowers: Live SSE Push, Native YouTube, Custom-Icon Toast, Interactive Alerts, EPG, System Apps & Picture Settings ---

let expertSystemApps = [];

function renderToastIconBase64(preset) {
  if (!preset) return '';
  const map = {
    pizza: { bg: '#E11D48', glyph: '🍕' },
    bot: { bg: '#0284C7', glyph: '🤖' },
    film: { bg: '#D97706', glyph: '🎬' },
    warn: { bg: '#B45309', glyph: '⚠️' },
  };
  const cfg = map[preset];
  if (!cfg) return '';
  const canvas = document.createElement('canvas');
  canvas.width = 80;
  canvas.height = 80;
  const ctx = canvas.getContext('2d');
  ctx.fillStyle = cfg.bg;
  ctx.fillRect(0, 0, 80, 80);
  ctx.font = '46px sans-serif';
  ctx.textAlign = 'center';
  ctx.textBaseline = 'middle';
  ctx.fillText(cfg.glyph, 40, 44);
  return canvas.toDataURL('image/png');
}

// Single shared SSE connection per browser tab (prevents exhausting Chrome's 6-connection HTTP/1.1 per-origin cap!)
let sharedEventSource = null;
function getSharedEventSource() {
  if (typeof EventSource === 'undefined') return null;
  if (!sharedEventSource || sharedEventSource.readyState === EventSource.CLOSED) {
    sharedEventSource = new EventSource('/api/events');
  }
  return sharedEventSource;
}
window.addEventListener('pagehide', () => {
  if (sharedEventSource) {
    sharedEventSource.close();
    sharedEventSource = null;
  }
});

function connectLiveEvents() {
  const es = getSharedEventSource();
  if (!es) return;
  es.addEventListener('volume', (ev) => {
    try {
      const d = JSON.parse(ev.data);
      updateVolumeUI(d.volume, d.muted);
      if (d.soundOutput) updateAudioOutputUI(d.soundOutput);
    } catch { /* ignore */ }
  });
  es.addEventListener('app', (ev) => {
    try {
      const d = JSON.parse(ev.data);
      state.foregroundApp = d.appId;
      $('#readout-app').textContent = formatAppLabel(d.appId);
      renderAppsAndInputs();
    } catch { /* ignore */ }
  });
  es.addEventListener('channel', (ev) => {
    try {
      const d = JSON.parse(ev.data);
      if ($('#exp-channel') && d.number) {
        $('#exp-channel').textContent = `#${d.number} ${d.name || ''}`.trim();
      }
      flash(`Live TV → #${d.number || ''} ${d.name || ''}`);
    } catch { /* ignore */ }
  });
  es.addEventListener('power', (ev) => {
    try {
      const d = JSON.parse(ev.data);
      if ($('#exp-power')) $('#exp-power').textContent = d.state;
    } catch { /* ignore */ }
  });
}
connectLiveEvents();

// Native YouTube Launcher
$('#btn-play-yt')?.addEventListener('click', async () => {
  const input = $('#yt-input')?.value.trim();
  if (!input) return;
  try {
    await api('/api/youtube', { method: 'POST', body: { query: input } });
    flash(`▶ Launching YouTube natively on TV: "${input}"`);
  } catch (err) {
    flash(`YouTube error: ${err.message}`);
  }
});
$('#yt-input')?.addEventListener('keydown', (e) => {
  if (e.key === 'Enter') $('#btn-play-yt')?.click();
});

// Upgrade Toast button with custom PNG badge support
$('#btn-toast')?.addEventListener('click', async () => {
  const preset = $('#toast-icon-preset')?.value || '';
  if (!preset) return; // existing handler covers plain toast; preset sends iconData below
  const message = $('#toast-input')?.value.trim();
  if (!message) return;
  try {
    const iconData = renderToastIconBase64(preset);
    await api('/api/toast', { method: 'POST', body: { message, iconData, iconExtension: 'png' } });
    $('#toast-input').value = '';
    flash(`Beamed custom-icon toast: "${message}"`);
  } catch (err) {
    flash(`Toast error: ${err.message}`);
  }
}, true);

// Interactive TV Alert Dialog
$('#btn-send-alert')?.addEventListener('click', async () => {
  const title = $('#alert-title')?.value.trim() || 'OpenLG Deck';
  const message = $('#alert-msg')?.value.trim();
  if (!message) {
    flash('Type a dialog message first.');
    return;
  }
  try {
    await api('/api/alert', { method: 'POST', body: { title, message, buttons: ['Got it!', 'Dismiss'] } });
    $('#alert-msg').value = '';
    flash(`Popped interactive TV dialog: "${title}"`);
  } catch (err) {
    flash(`Alert error: ${err.message}`);
  }
});

// System Apps filter & render
function renderSystemApps() {
  const q = ($('#sysapps-search')?.value || '').trim().toLowerCase();
  const filtered = expertSystemApps.filter((a) =>
    `${a.title} ${a.id} ${a.vendor}`.toLowerCase().includes(q)
  );
  $('#sysapps-count').textContent = `${filtered.length} / ${expertSystemApps.length}`;
  const grid = $('#sysapps-grid');
  if (!grid) return;
  grid.innerHTML = filtered.length
    ? filtered
        .slice(0, 120)
        .map(
          (a) => `
          <button class="tile-btn" type="button" data-launch="${esc(a.id)}" title="${esc(a.id)} v${esc(a.version)} (${esc(a.vendor)})">
            <span class="tile-main">
              <span class="ch-num-badge">${a.systemApp ? 'SYS' : 'APP'}</span>
              <span class="tile-title">${esc(a.title)}</span>
            </span>
          </button>`
        )
        .join('')
    : '<div class="empty-state">No matching internal webOS apps.</div>';
}
$('#sysapps-search')?.addEventListener('input', renderSystemApps);

async function loadExpertExtras() {
  if (!state.connected) return;
  const [epg, sysApps, settings] = await Promise.all([
    api('/api/epg').catch(() => ({ programs: [] })),
    api('/api/expert/system-apps').catch(() => ({ apps: [] })),
    api('/api/settings').catch(() => ({ locked: true, error: 'Unavailable' })),
  ]);

  // 1. Smart Live EPG Schedule + DVB RF Signal Telemetry
  lastEpgPayload = epg;
  renderSmartEpg();

  // 2. Hidden & System Apps
  expertSystemApps = sysApps.apps || [];
  renderSystemApps();

  // 3. Picture, Sound, Option & Network Settings
  if (settings.locked) {
    $('#settings-status').textContent = `Locked (${settings.error || '401'}) — click "Re-pair to Unlock Settings" and accept on TV once.`;
    $('#btn-repair-settings')?.classList.remove('hidden');
    $('#settings-controls')?.classList.add('hidden');
  } else {
    $('#btn-repair-settings')?.classList.add('hidden');
    $('#settings-controls')?.classList.remove('hidden');
    const pic = settings.picture || {};
    const snd = settings.sound || {};
    const opt = settings.option || {};
    const net = settings.network || {};
    const parts = [
      net.deviceName,
      net.wolwowlOnOff ? `WoL: ${net.wolwowlOnOff}` : null,
      opt.country ? `Region: ${opt.country}` : null,
      snd.soundMode ? `Sound: ${snd.soundMode}` : null,
      pic.energySaving ? `Energy: ${pic.energySaving}` : null,
    ].filter(Boolean);
    $('#settings-status').textContent = parts.join(' · ') || 'Settings unlocked';

    for (const k of ['backlight', 'brightness', 'contrast', 'color']) {
      if (pic[k] !== undefined) {
        const el = $(`#pic-${k}`);
        const valEl = $(`#pic-${k}-val`);
        if (el) el.value = Number(pic[k]);
        if (valEl) valEl.textContent = String(pic[k]);
      }
    }
  }
}

$('#btn-refresh-expert')?.addEventListener('click', loadExpertExtras);
document.addEventListener('click', async (e) => {
  if (e.target.closest('.deck-tab[data-tab="expert"]') && state.connected && expertSystemApps.length === 0) {
    loadExpertExtras();
  }
  const energyBtn = e.target.closest('[data-energy-mode]');
  if (energyBtn) {
    try {
      await api('/api/settings', { method: 'POST', body: { category: 'picture', settings: { energySaving: energyBtn.dataset.energyMode } } });
      flash(`Energy Saving → ${energyBtn.dataset.energyMode}`);
      loadExpertExtras();
    } catch (err) {
      flash(`Energy Saving error: ${err.message}`);
    }
  }
  const soundBtn = e.target.closest('[data-sound-mode]');
  if (soundBtn) {
    try {
      await api('/api/settings', { method: 'POST', body: { category: 'sound', settings: { soundMode: soundBtn.dataset.soundMode } } });
      flash(`Sound Mode → ${soundBtn.dataset.soundMode}`);
      loadExpertExtras();
    } catch (err) {
      flash(`Sound Mode error: ${err.message}`);
    }
  }
});

document.addEventListener('change', async (e) => {
  const slider = e.target.closest('[data-pic-slider]');
  if (!slider) return;
  const key = slider.dataset.picSlider;
  const val = Number(slider.value);
  const valEl = $(`#pic-${key}-val`);
  if (valEl) valEl.textContent = String(val);
  try {
    await api('/api/settings', { method: 'POST', body: { category: 'picture', settings: { [key]: val } } });
    flash(`TV ${key} → ${val}`);
  } catch (err) {
    flash(`${key} error: ${err.message}`);
  }
});

$('#btn-repair-settings')?.addEventListener('click', async () => {
  const host = $('#ip-input')?.value.trim();
  const useTls = $('#tls-check')?.checked;
  const pairingType = $('#pair-mode')?.value || 'PROMPT';
  flash('🔓 Re-pairing with READ/WRITE_SETTINGS — click ACCEPT on your TV screen!');
  try {
    const res = await api('/api/connect', { method: 'POST', body: { host, useTls, pairingType, forceFresh: true } });
    if (res.connected) {
      flash('✅ Re-paired with expanded permissions! Refreshing settings…');
      await loadExpertExtras();
    }
  } catch (err) {
    flash(`Re-pair failed: ${err.message}`);
  }
});

// --- Smart Live EPG Renderer + Click-to-Lookup Movie Poster & Synopsis ---
let lastEpgPayload = null;

function renderSmartEpg() {
  const epg = lastEpgPayload;
  const programs = epg?.programs || [];
  const ch = epg?.channel || {};
  const showPast = Boolean($('#epg-show-past')?.checked);

  // DVB RF signal chips
  const rfEl = $('#dvb-rf-strip');
  if (rfEl) {
    const chips = [
      ch.frequencyMhz ? `RF ${ch.frequencyMhz} MHz` : null,
      ch.physicalNumber != null ? `Mux #${ch.physicalNumber}` : null,
      ch.tsid != null ? `TSID ${ch.tsid}` : null,
      ch.svcid != null ? `SVCID ${ch.svcid}` : null,
      ch.onid != null ? `ONID ${ch.onid}` : null,
      ch.isHevc ? 'HEVC' : null,
      ch.isScrambled ? (ch.isDescrambled ? 'CI+ Descrambled' : 'Scrambled') : 'FTA / Clear',
    ].filter(Boolean);
    rfEl.innerHTML = chips.map((c) => `<span class="svc-pill">${esc(c)}</span>`).join('');
  }

  const visible = showPast ? programs : programs.filter((pr) => !pr.isPast);
  const shown = visible.length ? visible : programs;
  $('#epg-count').textContent = `${shown.length} / ${programs.length}`;

  $('#epg-list').innerHTML = shown.length
    ? shown
        .slice(0, 20)
        .map((pr) => {
          const timeRange = [pr.startClock, pr.endClock].filter(Boolean).join('–');
          const leftLabel = pr.isLive && pr.remainingMin != null ? `${pr.remainingMin}m left` : (pr.durationMin ? `${pr.durationMin}m` : null);
          const meta = [timeRange, leftLabel].filter(Boolean).join(' · ');
          const sub = pr.isLive
            ? `Started ${pr.startClock} (${pr.elapsedMin ?? 0}m in · ${pr.progressPct}% done) — click for IMDb & synopsis →`
            : (pr.description ? pr.description.slice(0, 140) : 'Click for IMDb, poster & synopsis →');
          return `
            <div class="epg-row ${pr.isLive ? 'is-live' : ''}" data-epg-title="${esc(pr.title)}" title="Click to fetch IMDb link, poster & synopsis">
              <div class="epg-row-head">
                <strong>${pr.isLive ? '<span class="epg-live-pill">LIVE</span>' : ''}${esc(pr.title)}</strong>
                <span class="mono muted-note">${esc(meta)}</span>
              </div>
              ${pr.isLive ? `<div class="epg-bar-track"><div class="epg-bar-fill" style="width:${pr.progressPct}%"></div></div>` : ''}
              <small>${esc(sub)}</small>
            </div>`;
        })
        .join('')
    : '<div class="empty-state">No EPG program guide returned (switch to a Live TV channel).</div>';
}

$('#epg-show-past')?.addEventListener('change', renderSmartEpg);
$('#channels-hd-dedupe')?.addEventListener('change', renderExpertChannels);

document.addEventListener('click', async (e) => {
  const row = e.target.closest('[data-epg-title]');
  if (!row) return;
  const title = row.dataset.epgTitle;
  const card = $('#epg-info-card');
  if (!card) return;
  card.classList.remove('hidden');
  card.innerHTML = `<div class="epg-info-body"><strong>Searching IMDb &amp; synopsis for "${esc(title)}"…</strong></div>`;
  try {
    const res = await api(`/api/epg/lookup?title=${encodeURIComponent(title)}`);
    const info = res.info;
    if (!info) {
      card.innerHTML = `<div class="epg-info-body"><strong>${esc(title)}</strong><p>No metadata found.</p></div>`;
      return;
    }
    card.innerHTML = `
      ${info.thumbnail ? `<img class="epg-info-thumb" src="${esc(info.thumbnail)}" alt="" />` : ''}
      <div class="epg-info-body">
        <div class="epg-row-head">
          <strong>${esc(info.title)}</strong>
          <span class="svc-pill">${esc((info.imdbId || info.lang || 'INFO').toUpperCase())}</span>
        </div>
        ${info.description ? `<small style="color:#f59e0b;">${esc(info.description)}</small>` : ''}
        <p>${esc((info.extract || '').slice(0, 340))}${(info.extract || '').length > 340 ? '…' : ''}</p>
        <div class="field-row" style="margin-top:4px;flex-wrap:wrap;">
          ${info.imdbUrl ? `<a class="hw-chip" href="${esc(info.imdbUrl)}" target="_blank" rel="noopener">⭐ IMDb${info.imdbId ? ` (${esc(info.imdbId)})` : ''}</a>` : ''}
          ${info.url ? `<a class="hw-chip" href="${esc(info.url)}" target="_blank" rel="noopener">📖 Wiki</a>` : ''}
          ${info.imdbUrl ? `<button class="hw-chip" type="button" data-beam-wiki="${esc(info.imdbUrl)}">📺 Open IMDb on TV</button>` : ''}
          <button class="hw-chip" type="button" onclick="document.querySelector('#epg-info-card').classList.add('hidden')">Close</button>
        </div>
      </div>`;
  } catch (err) {
    card.innerHTML = `<div class="epg-info-body"><strong>Lookup failed</strong><p>${esc(err.message)}</p></div>`;
  }
});

document.addEventListener('click', async (e) => {
  const btn = e.target.closest('[data-beam-wiki]');
  if (!btn) return;
  try {
    await api('/api/url', { method: 'POST', body: { url: btn.dataset.beamWiki } });
    flash('Opened info page on your LG TV browser!');
  } catch (err) {
    flash(`Beam error: ${err.message}`);
  }
});

// --- Live SSE Activity Feed + 1-Click LAN WebRTC Screen Mirror ---
const liveFeedItems = [];
function pushLiveFeed(kind, text) {
  const now = new Date();
  const ts = `${String(now.getHours()).padStart(2, '0')}:${String(now.getMinutes()).padStart(2, '0')}:${String(now.getSeconds()).padStart(2, '0')}`;
  liveFeedItems.unshift({ ts, kind, text });
  if (liveFeedItems.length > 40) liveFeedItems.length = 40;
  const countEl = $('#event-feed-count');
  const feedEl = $('#event-feed');
  if (countEl) countEl.textContent = String(liveFeedItems.length);
  if (feedEl) {
    feedEl.innerHTML = liveFeedItems
      .map((it) => `<div class="event-feed-row"><span class="ts">${esc(it.ts)}</span><span>[${esc(it.kind)}] ${esc(it.text)}</span></div>`)
      .join('');
  }
}

{
  const feedEs = getSharedEventSource();
  if (feedEs) {
    feedEs.addEventListener('volume', (ev) => {
      try {
        const d = JSON.parse(ev.data);
        pushLiveFeed('VOL', `${d.volume ?? '--'}%${d.muted ? ' (muted)' : ''}${d.soundOutput ? ` · ${d.soundOutput}` : ''}`);
      } catch {}
    });
    feedEs.addEventListener('channel', (ev) => {
      try {
        const d = JSON.parse(ev.data);
        pushLiveFeed('CH', `#${d.number || '?'} ${d.name || ''}`);
      } catch {}
    });
    feedEs.addEventListener('app', (ev) => {
      try {
        const d = JSON.parse(ev.data);
        pushLiveFeed('APP', formatAppLabel(d.appId));
      } catch {}
    });
    feedEs.addEventListener('power', (ev) => {
      try {
        const d = JSON.parse(ev.data);
        pushLiveFeed('PWR', d.state || 'Changed');
      } catch {}
    });
  }
}

// Auto-fill LAN IP helper for WebRTC Screen Mirror
fetch('/api/lan-ip')
  .then((r) => r.json())
  .then((d) => {
    const inp = $('#lan-ip-input');
    if (inp && !inp.value && d.ips?.length) {
      const preferred = d.ips.find((x) => x.ip.startsWith('192.168.')) || d.ips[0];
      inp.value = preferred.ip;
    }
  })
  .catch(() => {});

let mirrorPc = null;
let mirrorStream = null;
let mirrorPollTimer = null;

async function stopScreenMirror() {
  if (mirrorPollTimer) { clearInterval(mirrorPollTimer); mirrorPollTimer = null; }
  if (mirrorPc) { mirrorPc.close(); mirrorPc = null; }
  if (mirrorStream) { mirrorStream.getTracks().forEach((t) => t.stop()); mirrorStream = null; }
  $('#btn-screen-stop')?.classList.add('hidden');
  $('#btn-screen-mirror')?.classList.remove('hidden');
  await fetch('/api/screen/stop', { method: 'POST' }).catch(() => {});
  flash('Stopped LAN screen mirror.');
}

$('#btn-screen-stop')?.addEventListener('click', stopScreenMirror);
$('#btn-screen-mirror')?.addEventListener('click', async () => {
  if (!navigator.mediaDevices?.getDisplayMedia) {
    flash('Screen capture requires a desktop browser on localhost or HTTPS.');
    return;
  }
  const lanIp = $('#lan-ip-input')?.value.trim() || window.location.hostname;
  const port = window.location.port || '4173';
  const receiverUrl = `http://${lanIp}:${port}/screen`;
  try {
    mirrorStream = await navigator.mediaDevices.getDisplayMedia({ video: { frameRate: 30 }, audio: false });
    mirrorStream.getVideoTracks()[0]?.addEventListener('ended', stopScreenMirror);

    mirrorPc = new RTCPeerConnection({ iceServers: [] });
    mirrorStream.getTracks().forEach((track) => mirrorPc.addTrack(track, mirrorStream));
    mirrorPc.onicecandidate = (ev) => {
      if (ev.candidate) {
        api('/api/screen/ice', { method: 'POST', body: { role: 'sender', candidate: ev.candidate } }).catch(() => {});
      }
    };

    const offer = await mirrorPc.createOffer();
    await mirrorPc.setLocalDescription(offer);
    await api('/api/screen/start', { method: 'POST', body: { offer, tvReceiverUrl: receiverUrl } });

    $('#btn-screen-mirror')?.classList.add('hidden');
    $('#btn-screen-stop')?.classList.remove('hidden');
    flash(`🖥️ Opened ${receiverUrl} on TV — waiting for TV WebRTC handshake…`);

    let answerSet = false;
    let addedTvIce = 0;
    mirrorPollTimer = setInterval(async () => {
      if (!mirrorPc) return;
      try {
        const st = await fetch('/api/screen/state').then((r) => r.json());
        if (!answerSet && st.answer) {
          answerSet = true;
          await mirrorPc.setRemoteDescription(st.answer);
          flash('🟢 Live LAN WebRTC screen mirror streaming to TV!');
        }
        if (Array.isArray(st.tvIce)) {
          while (addedTvIce < st.tvIce.length) {
            await mirrorPc.addIceCandidate(st.tvIce[addedTvIce++]).catch(() => {});
          }
        }
      } catch {}
    }, 450);
  } catch (err) {
    await stopScreenMirror();
    flash(`Screen mirror error: ${err.message}`);
  }
});

// --- Channel Adult/Radio/Category Filter Wiring + Dedicated YouTube Live Tab ---
$('#channels-hide-adult')?.addEventListener('change', renderExpertChannels);
$('#channels-hide-radio')?.addEventListener('change', renderExpertChannels);
document.addEventListener('click', (e) => {
  const pill = e.target.closest('[data-ch-cat]');
  if (!pill) return;
  activeChannelCategory = pill.dataset.chCat;
  $$('[data-ch-cat]').forEach((b) => b.classList.toggle('is-selected', b === pill));
  renderExpertChannels();
});

let ytSnap = { connected: false, playerState: -1, currentTime: 0, duration: 0, updatedAtMs: Date.now() };
function fmtSec(s) {
  const total = Math.max(0, Math.floor(Number(s) || 0));
  const h = Math.floor(total / 3600);
  const m = Math.floor((total % 3600) / 60);
  const sec = String(total % 60).padStart(2, '0');
  return h > 0 ? `${h}:${String(m).padStart(2, '0')}:${sec}` : `${m}:${sec}`;
}

function renderYoutubeLive(snap) {
  ytSnap = { ...ytSnap, ...snap, updatedAtMs: Date.now() };
  if (ytSnap.playerState === 1 || ytSnap.playerState === 2) {
    state.isPlaying = ytSnap.playerState === 1;
  }
  const led = $('#yt-lounge-led');
  if (led) {
    led.className = 'led ' + (ytSnap.connected ? 'led-emerald' : ytSnap.linked ? 'led-amber' : 'led-off');
  }
  $('#btn-yt-unlink')?.classList.toggle('hidden', !ytSnap.linked);
  if ($('#yt-state-badge')) $('#yt-state-badge').textContent = ytSnap.stateLabel || (ytSnap.connected ? 'Connected' : 'Not Linked');
  if ($('#yt-lounge-status')) {
    $('#yt-lounge-status').textContent = ytSnap.connected
      ? `Linked to ${ytSnap.screenName || 'LG TV YouTube'} — live scrubber & queue active.`
      : ytSnap.linked
        ? `Saved link (${ytSnap.screenName || 'TV YouTube'}) — open YouTube on TV and click Reconnect.`
        : 'Link once with the 12-digit code from TV YouTube → Settings → Link with TV code.';
  }
  if (ytSnap.videoId) {
    $('#yt-now-title').textContent = ytSnap.title || ytSnap.videoId;
    $('#yt-now-author').textContent = ytSnap.author || `Video ID: ${ytSnap.videoId}`;
    const thumb = $('#yt-thumb');
    if (thumb && ytSnap.thumbnail) {
      thumb.src = ytSnap.thumbnail;
      thumb.classList.remove('hidden');
    }
  }
  const metaPills = $('#yt-meta-pills');
  if (metaPills) {
    const pills = [
      ytSnap.playbackSpeed ? `${ytSnap.playbackSpeed}x speed` : null,
      ytSnap.autoplayMode ? `Autoplay: ${ytSnap.autoplayMode}` : null,
      ytSnap.connectedDevices?.length ? `${ytSnap.connectedDevices.length} linked devices` : null,
    ].filter(Boolean);
    metaPills.innerHTML = pills.map((p) => `<span class="svc-pill">${esc(p)}</span>`).join('');
  }
  const dur = Number(ytSnap.duration) || 0;
  const cur = Number(ytSnap.currentTime) || 0;
  if ($('#yt-scrubber')) {
    $('#yt-scrubber').max = String(Math.max(1, Math.round(dur)));
    $('#yt-scrubber').value = String(Math.min(Math.round(dur), Math.round(cur)));
  }
  if ($('#yt-cur-time')) $('#yt-cur-time').textContent = fmtSec(cur);
  if ($('#yt-dur-time')) $('#yt-dur-time').textContent = fmtSec(dur);

  // Up Next highlight banner + live TV queue list
  const queue = Array.isArray(ytSnap.queue) ? ytSnap.queue : [];
  const nextVid = ytSnap.nextVideo || null;
  if ($('#yt-queue-count')) {
    $('#yt-queue-count').textContent = `${queue.length} ${queue.length === 1 ? 'video' : 'videos'}`;
  }
  const upNextEl = $('#yt-upnext-banner');
  if (upNextEl) {
    if (nextVid) {
      upNextEl.classList.remove('hidden');
      upNextEl.innerHTML = `
        <img class="yt-queue-thumb" src="${esc(nextVid.thumbnail || '')}" alt="" />
        <div class="yt-queue-meta">
          <span class="yt-queue-title"><span class="epg-live-pill" style="margin-right:6px;">UP NEXT</span>${esc(nextVid.title || nextVid.videoId)}</span>
          <small class="muted-note">${esc(nextVid.author || nextVid.videoId)} · ${nextVid.source === 'autoplay' ? 'YouTube Autoplay' : 'TV Queue'}</small>
        </div>
        <button class="hw-chip" type="button" data-yt-play-id="${esc(nextVid.videoId)}">▶ Play</button>
      `;
    } else {
      upNextEl.classList.add('hidden');
      upNextEl.innerHTML = '';
    }
  }
  const qListEl = $('#yt-queue-list');
  if (qListEl) {
    if (queue.length > 0) {
      const hint = !nextVid
        ? `<div class="muted-note" style="font-size:0.74rem;padding:2px 4px;">No next video queued on TV yet${ytSnap.autoplayMode === 'UNSUPPORTED' ? ' (YouTube disables Autoplay while a Lounge remote is linked)' : ''}. Use <strong>+ Queue</strong> below or Cast from your phone to add upcoming videos.</div>`
        : '';
      qListEl.innerHTML = queue
        .map((item) => `
          <div class="yt-queue-row ${item.isCurrent ? 'is-current' : item.isNext ? 'is-next' : ''}">
            <img class="yt-queue-thumb" src="${esc(item.thumbnail || '')}" alt="" />
            <div class="yt-queue-meta">
              <span class="yt-queue-title">
                ${item.isCurrent ? '<span class="epg-live-pill" style="margin-right:5px;">NOW</span>' : item.isNext ? '<span class="svc-pill" style="margin-right:5px;color:#f59e0b;border-color:#f59e0b;">NEXT</span>' : ''}
                ${esc(item.title || item.videoId)}
              </span>
              <small class="muted-note">${esc(item.author || item.videoId)}</small>
            </div>
            <div class="yt-queue-actions">
              ${!item.isCurrent ? `<button class="hw-chip" type="button" data-yt-play-id="${esc(item.videoId)}" title="Play now">▶</button>` : ''}
              <button class="hw-chip" type="button" data-yt-remove-id="${esc(item.videoId)}" title="Remove from queue">✕</button>
            </div>
          </div>
        `)
        .join('') + hint;
    } else {
      qListEl.innerHTML = '<div class="empty-state">No TV queue active yet. Play a video on TV or add one with + Queue below.</div>';
    }
  }
}

// Tick scrubber smoothly every second while YouTube is playing
setInterval(() => {
  if (ytSnap.connected && ytSnap.playerState === 1 && ytSnap.duration > 0) {
    const next = Math.min(ytSnap.duration, ytSnap.currentTime + 1);
    ytSnap.currentTime = next;
    if ($('#yt-scrubber')) $('#yt-scrubber').value = String(Math.round(next));
    if ($('#yt-cur-time')) $('#yt-cur-time').textContent = fmtSec(next);
  }
}, 1000);

async function refreshYoutubeLive() {
  try {
    const snap = await api('/api/yt-lounge/state');
    renderYoutubeLive(snap);
  } catch {}
}
refreshYoutubeLive();

{
  const ytEs = getSharedEventSource();
  if (ytEs) {
    ytEs.addEventListener('youtube', (ev) => {
      try {
        const snap = JSON.parse(ev.data);
        renderYoutubeLive(snap);
        if (snap.title) pushLiveFeed('YT', `${snap.stateLabel}: ${snap.title} (${fmtSec(snap.currentTime)}/${fmtSec(snap.duration)})`);
      } catch {}
    });
  }
}

$('#btn-yt-open-tv')?.addEventListener('click', async () => {
  try {
    await api('/api/apps/launch', { method: 'POST', body: { id: 'youtube.leanback.v4' } });
    flash('📺 Opened YouTube on TV — go to Settings → Link with TV code');
  } catch (err) { flash(`Error: ${err.message}`); }
});

$('#btn-yt-pair')?.addEventListener('click', async () => {
  const code = $('#yt-code-input')?.value.trim();
  if (!code) return;
  flash('🤝 Linking with YouTube TV code…');
  try {
    const snap = await api('/api/yt-lounge/pair', { method: 'POST', body: { code } });
    $('#yt-code-input').value = '';
    renderYoutubeLive(snap);
    flash(`✅ Linked YouTube Live (${snap.screenName})!`);
  } catch (err) { flash(`YouTube link failed: ${err.message}`); }
});

$('#btn-yt-reconnect')?.addEventListener('click', async () => {
  flash('↻ Reconnecting YouTube Lounge…');
  try {
    const snap = await api('/api/yt-lounge/connect', { method: 'POST' });
    renderYoutubeLive(snap);
    flash('✅ YouTube Live reconnected!');
  } catch (err) { flash(`Reconnect failed: ${err.message}`); }
});

$('#btn-yt-unlink')?.addEventListener('click', async () => {
  await api('/api/yt-lounge/unlink', { method: 'POST' }).catch(() => {});
  renderYoutubeLive({ linked: false, connected: false, videoId: null, stateLabel: 'Not Linked', currentTime: 0, duration: 0 });
  flash('Unlinked YouTube TV.');
});

$('#yt-scrubber')?.addEventListener('change', async (e) => {
  const seconds = Number(e.target.value);
  try {
    await api('/api/yt-lounge/control', { method: 'POST', body: { action: 'seek', seconds } });
    flash(`⏩ Seeked YouTube to ${fmtSec(seconds)}`);
  } catch (err) { flash(`Seek error: ${err.message}`); }
});

document.addEventListener('click', async (e) => {
  const cmdBtn = e.target.closest('[data-yt-cmd]');
  if (cmdBtn) {
    try {
      await api('/api/yt-lounge/control', { method: 'POST', body: { action: cmdBtn.dataset.ytCmd } });
      flash(`YouTube → ${cmdBtn.dataset.ytCmd}`);
    } catch (err) { flash(`YouTube error: ${err.message}`); }
  }
  const relBtn = e.target.closest('[data-yt-seek-rel]');
  if (relBtn) {
    const target = Math.max(0, Math.round(ytSnap.currentTime + Number(relBtn.dataset.ytSeekRel)));
    try {
      await api('/api/yt-lounge/control', { method: 'POST', body: { action: 'seek', seconds: target } });
      flash(`YouTube seek → ${fmtSec(target)}`);
    } catch (err) { flash(`Seek error: ${err.message}`); }
  }
  const playIdBtn = e.target.closest('[data-yt-play-id]');
  if (playIdBtn) {
    try {
      await api('/api/yt-lounge/control', { method: 'POST', body: { action: 'playVideo', query: playIdBtn.dataset.ytPlayId } });
      flash('▶ Playing selected queue video on TV!');
    } catch (err) { flash(`Play error: ${err.message}`); }
  }
  const removeIdBtn = e.target.closest('[data-yt-remove-id]');
  if (removeIdBtn) {
    try {
      await api('/api/yt-lounge/control', { method: 'POST', body: { action: 'removeVideo', query: removeIdBtn.dataset.ytRemoveId } });
      flash('✕ Removed video from TV queue.');
    } catch (err) { flash(`Remove error: ${err.message}`); }
  }
});

$('#btn-yt-play-now')?.addEventListener('click', async () => {
  const query = $('#yt-queue-input')?.value.trim();
  if (!query) return;
  try {
    await api('/api/yt-lounge/control', { method: 'POST', body: { action: 'playVideo', query } });
    $('#yt-queue-input').value = '';
    flash('▶ Playing video now on TV YouTube!');
  } catch (err) { flash(`Play failed: ${err.message}`); }
});

$('#btn-yt-add-queue')?.addEventListener('click', async () => {
  const query = $('#yt-queue-input')?.value.trim();
  if (!query) return;
  try {
    await api('/api/yt-lounge/control', { method: 'POST', body: { action: 'queueVideo', query } });
    $('#yt-queue-input').value = '';
    flash('➕ Added video to TV Up Next queue!');
  } catch (err) { flash(`Queue failed: ${err.message}`); }
});

// --- YouTube Ad Guard (Auto-Mute Ads + Auto-Skip Skippable Ads) ---
async function syncAdGuardConfig() {
  const autoMute = Boolean($('#yt-auto-mute')?.checked);
  const autoSkip = Boolean($('#yt-auto-skip')?.checked);
  try {
    await api('/api/yt-lounge/ad-guard', { method: 'POST', body: { autoMute, autoSkip } });
    flash(`Ad Guard updated: Auto-Mute ${autoMute ? 'ON' : 'OFF'} · Auto-Skip ${autoSkip ? 'ON' : 'OFF'}`);
  } catch (err) {
    flash(`Ad Guard error: ${err.message}`);
  }
}
$('#yt-auto-mute')?.addEventListener('change', syncAdGuardConfig);
$('#yt-auto-skip')?.addEventListener('change', syncAdGuardConfig);

{
  const agEs = getSharedEventSource();
  if (agEs) {
    agEs.addEventListener('ad-guard', (ev) => {
      try {
        const d = JSON.parse(ev.data);
        if (d.message) {
          flash(d.message);
          pushLiveFeed('AD', d.message);
        }
      } catch {}
    });
  }
}
