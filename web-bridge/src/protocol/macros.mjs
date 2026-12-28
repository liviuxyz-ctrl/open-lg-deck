// 🎛️ One-Tap Multi-Step Macro Engine (Power-User Extension!)
// ControllaLG makes you tap 6 buttons and dodge 2 banner ads.
// OpenLG Deck chains whole living-room routines in one tap. 🍿🔥

export const BUILTIN_MACROS = [
  {
    id: 'movie-night',
    name: 'Movie Night 🍿',
    description: 'Switch to HDMI 2, set cozy volume 18, unmute, and pop a cinema toast.',
    steps: [
      { action: 'switchInput', inputId: 'HDMI_2' },
      { action: 'setMute', mute: false },
      { action: 'setVolume', volume: 18 },
      { action: 'toast', message: '🍿 Movie Night activated — phones down!' },
    ],
  },
  {
    id: 'night-mode',
    name: 'Night Mode 🌙',
    description: 'Cap volume at 10 so you do not wake the neighbors (or your cat).',
    steps: [
      { action: 'setMute', mute: false },
      { action: 'setVolume', volume: 10 },
      { action: 'toast', message: '🌙 Night Mode: Volume capped at 10' },
    ],
  },
  {
    id: 'oled-music',
    name: 'OLED Music Saver 🎵',
    description: 'Launch Spotify/Music and turn OFF the OLED panel while audio keeps playing.',
    steps: [
      { action: 'launchApp', appId: 'spotify-beehive' },
      { action: 'toast', message: '🎵 Audio-only mode — saving your OLED pixels!' },
      { action: 'delay', ms: 300 },
      { action: 'screenOff' },
    ],
  },
  {
    id: 'boss-panic',
    name: 'Panic Mute 🤫',
    description: 'Instant mute + pause media + jump to Home before anyone sees your guilty-pleasure show.',
    steps: [
      { action: 'setMute', mute: true },
      { action: 'pause' },
      { action: 'button', name: 'HOME' },
    ],
  },
];

/**
 * Execute a macro's ordered steps against a connected WebOsClient.
 */
export async function runMacro(client, macro) {
  if (!macro || !Array.isArray(macro.steps)) {
    throw new Error('Invalid macro definition');
  }
  const results = [];
  for (const step of macro.steps) {
    switch (step.action) {
      case 'delay':
        await new Promise((r) => setTimeout(r, Math.min(5000, Number(step.ms) || 100)));
        results.push({ action: 'delay', ms: step.ms });
        break;
      case 'setVolume':
        results.push({ action: 'setVolume', res: await client.setVolume(step.volume) });
        break;
      case 'setMute':
        results.push({ action: 'setMute', res: await client.setMute(step.mute) });
        break;
      case 'switchInput':
        results.push({ action: 'switchInput', res: await client.switchInput(step.inputId) });
        break;
      case 'launchApp':
        results.push({ action: 'launchApp', res: await client.launchApp(step.appId) });
        break;
      case 'toast':
        results.push({ action: 'toast', res: await client.createToast(step.message) });
        break;
      case 'screenOff':
        results.push({ action: 'screenOff', res: await client.turnOffScreen() });
        break;
      case 'screenOn':
        results.push({ action: 'screenOn', res: await client.turnOnScreen() });
        break;
      case 'pause':
        results.push({ action: 'pause', res: await client.pause() });
        break;
      case 'play':
        results.push({ action: 'play', res: await client.play() });
        break;
      case 'button':
        results.push({ action: 'button', res: await client.sendButton(step.name) });
        break;
      case 'soundOutput':
        results.push({ action: 'soundOutput', res: await client.changeSoundOutput(step.output) });
        break;
      case 'openUrl':
        results.push({ action: 'openUrl', res: await client.openUrl(step.url) });
        break;
      default:
        throw new Error(`Unsupported macro action: ${step.action}`);
    }
  }
  return { macroId: macro.id, name: macro.name, stepsExecuted: results.length, results };
}
