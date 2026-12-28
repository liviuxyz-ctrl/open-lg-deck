// 🔇⚡ YouTube Ad Guard (100% legit, standard LG Mute + standard YouTube `skipAd`!)
// - Auto-Mute Ads: mutes your LG TV the millisecond YouTube enters an ad break and
//   unmutes the millisecond your actual video returns (respecting manual mute!).
// - Auto-Skip Skippable Ads: presses YouTube's standard Skip Ad button once skippable.

export class YouTubeAdGuard {
  constructor({ autoMute = true, autoSkip = true } = {}) {
    this.autoMute = Boolean(autoMute);
    this.autoSkip = Boolean(autoSkip);
    this.mutedByGuard = false;
    this.inAd = false;
    this.lastSkipAt = 0;
    this._skipTimer = null;
  }

  getConfig() {
    return {
      autoMute: this.autoMute,
      autoSkip: this.autoSkip,
      inAd: this.inAd,
      mutedByGuard: this.mutedByGuard,
    };
  }

  updateConfig({ autoMute, autoSkip } = {}) {
    if (typeof autoMute === 'boolean') this.autoMute = autoMute;
    if (typeof autoSkip === 'boolean') this.autoSkip = autoSkip;
    return this.getConfig();
  }

  clearTimer() {
    if (this._skipTimer) {
      clearTimeout(this._skipTimer);
      this._skipTimer = null;
    }
  }

  /**
   * Process a YouTube Lounge state snapshot and trigger mute/unmute/skipAd callbacks as needed.
   */
  async handleSnapshot(snap, { getTvMuted, setTvMute, skipAd, onEvent = () => {} }) {
    const adNow = Boolean(snap?.adPlaying || snap?.playerState === 1081);

    if (adNow && !this.inAd) {
      // Ad just started!
      this.inAd = true;
      if (this.autoMute && setTvMute) {
        const alreadyMuted = getTvMuted ? await getTvMuted().catch(() => false) : false;
        if (!alreadyMuted) {
          this.mutedByGuard = true;
          await setTvMute(true).catch(() => {});
          onEvent('Muted TV during YouTube ad 🔇');
        }
      }
      if (this.autoSkip && skipAd) {
        this.clearTimer();
        // Skippable YouTube ads typically unlock at 5 seconds — fire at 5.5s
        this._skipTimer = setTimeout(async () => {
          if (!this.inAd || !this.autoSkip) return;
          this.lastSkipAt = Date.now();
          await skipAd().catch(() => {});
          onEvent('Sent Skip Ad ⚡');
        }, 5500);
      }
      return;
    }

    if (adNow && this.inAd && this.autoSkip && skipAd) {
      const cur = Number(snap?.currentTime || 0);
      if (cur >= 5 && Date.now() - this.lastSkipAt > 3500) {
        this.lastSkipAt = Date.now();
        await skipAd().catch(() => {});
        onEvent('Sent Skip Ad ⚡');
      }
      return;
    }

    if (!adNow && this.inAd) {
      // Ad ended — actual video is back!
      this.inAd = false;
      this.clearTimer();
      if (this.mutedByGuard && setTvMute) {
        this.mutedByGuard = false;
        await setTvMute(false).catch(() => {});
        onEvent('Unmuted TV — video resumed 🔊');
      }
    }
  }
}
