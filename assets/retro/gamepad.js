/* Simplified, mobile-first Rudra Pocket Controller client. */
(function () {
  'use strict';
  const panel = $('gamepadPanel'), deck = $('padDeck'), direction = $('padDirection');
  const cross = direction.querySelector('.pad-cross'), actions = deck.querySelector('.pad-actions');
  const stick = $('padStick');
  const join = $('joinGamepad'), leave = $('leaveGamepad');
  const connPill = $('padConnPill'), sysPill = $('padSysPill'), banner = $('padBanner'), bannerBtn = $('padBannerAction');
  const pauseBtn = $('padPauseTv'), playPauseBtn = $('padPlayPauseTv'), play = $('padPlay'), exitPlay = $('padExitPlay');
  const pingPills = [$('padPingPill'), $('padPlayPing')].filter(Boolean);
  const quickSaveBtns = [$('padPlayQuickSave'), $('padQuickSave')].filter(Boolean);
  const quickLoadBtns = [$('padPlayQuickLoad'), $('padQuickLoad')].filter(Boolean);
  const playEditBtn = $('padPlayEdit'), settingsEditBtn = $('padSettingsEdit');
  const editBar = $('padEditBar'), editLabel = $('padEditLabel'), editShrink = $('padEditShrink'), editGrow = $('padEditGrow');
  const editBindWrap = $('padEditBindWrap'), editBind = $('padEditBind'), editHideBtn = $('padEditToggleHide');
  const editResetOne = $('padEditResetOne'), editResetPos = $('padEditResetPos'), editResetAll = $('padEditResetAll'), editDone = $('padEditDone');
  const settingsEl = $('padSettings'), settingsToggle = $('padSettingsToggle'), settingsDone = $('padSettingsDone');
  const ergoPresetEl = $('padErgoPreset');
  const padTabBtns = [...panel.querySelectorAll('[data-pad-tab]')];
  const padTabPanels = [...panel.querySelectorAll('[data-pad-panel]')];
  const picker = $('padPicker'), pickerSearch = $('padPickerSearch'), pickerGrid = $('padPickerGrid'), moreGames = $('padMoreGames');

  const buttons = [...deck.querySelectorAll('[data-pad]')];
  const options = [...panel.querySelectorAll('[data-option]')];
  const zones = [...deck.querySelectorAll('.pad-zone')];

  const sizePresets = {
    compact: { classicSize: 136, glideSize: 144, radius: 56, aSize: 54, bSize: 52, startSize: 54, selectSize: 54, spacing: 8 },
    classic: { classicSize: 156, glideSize: 164, radius: 68, aSize: 70, bSize: 66, startSize: 64, selectSize: 64, spacing: 12 },
    large:   { classicSize: 192, glideSize: 196, radius: 80, aSize: 92, bSize: 88, startSize: 78, selectSize: 78, spacing: 14 }
  };
  const defaults = {
    theme: 'classic', shape: 'round', motion: true, mode: 'classic',
    sensitivity: 100, dead: 15, diagonal: true, directionBuzz: true,
    buzz: true, hapticMode: 'hybrid', hapticStrength: '3',
    turboA: false, turboB: false, speed: 5, console: 'auto',
    preset: 'classic', ergoPreset: 'standard', handedness: 'right',
    ...sizePresets.classic,
    customLayout: {}
  };
  const storageKey = 'detoxGamepadSettings';
  const sysNames = {
    ps1: 'PlayStation', snes: 'SNES',
    gba: 'GBA', gb: 'Game Boy', gbc: 'Game Boy Color', genesis: 'Genesis',
    arcade: 'Arcade / Neo Geo / CPS1–3', sms: 'Master System', gg: 'Game Gear', nes: 'NES'
  };

  let saved = {};
  try { saved = JSON.parse(localStorage.getItem(storageKey)) || {}; } catch (_) {}
  const config = { ...defaults, customLayout: {} };
  for (const el of options) {
    const key = el.dataset.option, value = saved[key];
    if (el.type === 'checkbox' && typeof value === 'boolean') config[key] = value;
    if (el.type === 'range' && Number.isFinite(value))
      config[key] = Math.round(Math.max(+el.min, Math.min(+el.max, value)));
    if (el.tagName === 'SELECT' && [...el.options].some(item => item.value === value))
      config[key] = value;
  }
  if (sizePresets[saved.preset]) {
    config.preset = saved.preset;
    Object.assign(config, sizePresets[config.preset]);
  }
  if (['standard', 'claw', 'bigface', 'compact'].includes(saved.ergoPreset)) {
    config.ergoPreset = saved.ergoPreset;
  }
  if (saved.handedness === 'left' || saved.handedness === 'right') {
    config.handedness = saved.handedness;
  } else if (Array.isArray(saved.layout) && saved.layout[0] === 'action') {
    config.handedness = 'left';
  }
  const sanitizeLayoutBucket = bucket => {
    const clean = {};
    if (!bucket || typeof bucket !== 'object') return clean;
    for (const [id, item] of Object.entries(bucket)) {
      if (!item || typeof item !== 'object') continue;
      const entry = {};
      if (Number.isFinite(item.nx)) entry.nx = Math.max(-0.85, Math.min(0.85, item.nx));
      if (Number.isFinite(item.ny)) entry.ny = Math.max(-0.85, Math.min(0.85, item.ny));
      if (Number.isFinite(item.scale)) entry.scale = Math.max(0.65, Math.min(1.5, item.scale));
      if (typeof item.hidden === 'boolean') entry.hidden = item.hidden;
      if (Number.isInteger(item.bind) && item.bind >= 0 && item.bind <= 15) entry.bind = item.bind;
      if (Number.isInteger(item.mask) && item.mask > 0 && item.mask <= 0x3fff) entry.mask = item.mask;
      if (Object.keys(entry).length) clean[id] = entry;
    }
    return clean;
  };
  if (saved.customLayout && typeof saved.customLayout === 'object') {
    for (const [key, bucket] of Object.entries(saved.customLayout)) {
      if (!/^(landscape|portrait)(:[a-z0-9]+)?$/.test(key)) continue;
      const clean = sanitizeLayoutBucket(bucket);
      if (key.includes(':') || Object.keys(clean).length) config.customLayout[key] = clean;
    }
  }

  let slot = 0, active = false, busy = false, epoch = 0, sequence = 0;
  let gameConsole = 'nes', gameSystem = 'nes';
  let inFlight = false, lastSent = 0, directionPointer = null;
  let allowSlotRecovery = true;
  let retryAt = 0, retryDelay = 350, retryJoin = false, transientFailures = 0;
  let resetPending = false, lastErrorMsg = '';
  let quickStatusText = '', quickStatusUntil = 0;
  let smoothedPing = 0, lastPingPaint = 0;
  let padWs = null, padWsToken = '', padWsAuthed = false, padWsSeq = 0, padWsCooldownUntil = 0;
  const wsWaiters = new Map();
  let focused = !document.hidden, turboPhase = 0, turboTimer = 0;
  const held = new Map();
  const actionPointers = new Set();
  const pending = [];
  const dpad = 0xf0;

  const selected = () => !panel.classList.contains('hidden') || document.querySelector('[data-tab="gamepad"]')?.getAttribute('aria-selected') === 'true';
  const pickerOpen = () => !picker.classList.contains('hidden') && !picker.classList.contains('is-closing');
  const matchesGame = () => config.console === 'auto' || config.console === gameSystem;
  const usable = () => !editMode && !pickerOpen() && slot && token && active && matchesGame() && !document.hidden && (focused || (typeof document.hasFocus === 'function' && document.hasFocus()));
  const message = (value, kind = '') => {
    const el = $('gamepadStatus');
    if (el.textContent !== value || (el.dataset.state || '') !== kind) status('gamepadStatus', value, kind);
  };
  const notice = value => { $('padNotice').textContent = value; };

  let editMode = false, editSelectedId = '', editDrag = null;
  const editItems = new Map();
  if (direction) {
    direction.dataset.editId = 'dpad';
    editItems.set('dpad', { el: direction, label: 'D-Pad' });
  }
  for (const button of buttons) {
    const idx = Number(button.dataset.pad);
    if ((1 << idx) & dpad) continue;
    const eid = button.classList.contains('pad-saturn-face') ? ('pad-' + idx + '-face') : ('pad-' + idx);
    button.dataset.editId = eid;
    editItems.set(eid, { el: button, button, defaultIdx: idx });
  }
  const orientationKey = () => (panel.hasAttribute('data-play-mode') || panel.hasAttribute('data-fullscreen') || panel.hasAttribute('data-rotated-landscape') || window.innerWidth > window.innerHeight) ? 'landscape' : 'portrait';
  const layoutSystemKey = () => (config.console === 'auto' ? gameSystem : config.console) || 'nes';
  const bucketKey = (ori = orientationKey(), sys = layoutSystemKey()) => ori + ':' + sys;
  const layoutBucket = (ori = orientationKey(), sys = layoutSystemKey()) => {
    const key = bucketKey(ori, sys);
    if (Object.prototype.hasOwnProperty.call(config.customLayout, key)) return config.customLayout[key];
    return config.customLayout[ori] || {};
  };
  const writeLayoutBucket = (ori = orientationKey(), sys = layoutSystemKey()) => {
    const key = bucketKey(ori, sys);
    if (!Object.prototype.hasOwnProperty.call(config.customLayout, key)) {
      const legacy = config.customLayout[ori];
      config.customLayout[key] = legacy && typeof legacy === 'object'
        ? Object.fromEntries(Object.entries(legacy).map(([id, entry]) => [id, { ...entry }]))
        : {};
    }
    return config.customLayout[key];
  };
  const visualHost = id => {
    const item = editItems.get(id);
    if (!item) return null;
    if (item.button && item.button.parentElement?.classList.contains('pad-well') && getComputedStyle(item.button.parentElement).display !== 'contents') {
      return item.button.parentElement;
    }
    return item.el;
  };
  const isExtendedSystem = sys => sys === 'ps1' || sys === 'snes' || sys === 'gba' || sys === 'genesis' || sys === 'arcade';
  const effectivePadIndex = button => {
    const eid = button?.dataset?.editId;
    const entry = eid ? layoutBucket()[eid] : null;
    if (entry && Number.isInteger(entry.bind)) {
      const sys = config.console === 'auto' ? gameSystem : config.console;
      if (isExtendedSystem(sys) || entry.bind <= 7) return entry.bind;
    }
    return Number(button.dataset.pad);
  };
  const bit = button => {
    const eid = button?.dataset?.editId;
    const entry = eid ? layoutBucket()[eid] : null;
    if (entry && Number.isInteger(entry.mask) && entry.mask > 0) {
      const sys = config.console === 'auto' ? gameSystem : config.console;
      if (isExtendedSystem(sys) || entry.mask <= 255) return entry.mask;
    }
    return 1 << effectivePadIndex(button);
  };

  let lastBuzzAt = 0, lastVibAt = 0;
  let audioCtx = null;
  let audioOut = null;
  let pendingResumePulse = null;
  let iosSwitchLabel = null;
  let lastHapticReport = null;
  const testHapticBtn = $('padTestHaptic'), hapticInfoEl = $('padHapticInfo');
  const setHapticInfo = (text, state = '') => {
    if (!hapticInfoEl) return;
    hapticInfoEl.textContent = text;
    if (state) hapticInfoEl.dataset.state = state;
    else delete hapticInfoEl.dataset.state;
  };
  const updateHapticDiagnostic = () => {
    if (!hapticInfoEl) return;
    if (!config.buzz) { setHapticInfo('Haptics Off — turn on Vibration above', 'warn'); return; }
    if (lastHapticReport) { setHapticInfo(lastHapticReport.text, lastHapticReport.state); return; }
    const mode = config.hapticMode || 'hybrid';
    const hasVib = typeof navigator.vibrate === 'function';
    const audioRunning = audioCtx && audioCtx.state === 'running';
    if (mode === 'audio') {
      setHapticInfo(audioRunning ? 'Speaker Thump active (keep media volume up)' : 'Speaker Thump ready · tap Test to wake audio', audioRunning ? 'ready' : '');
      return;
    }
    if (isIosDevice) {
      setHapticInfo('iOS Taptic Switch' + (mode === 'hybrid' ? ' + Sound Click ready' : ' ready · tap Test'), 'ready');
      return;
    }
    if (!hasVib || !window.isSecureContext) {
      if (mode === 'vibrate') {
        setHapticInfo(!window.isSecureContext ? 'HTTP LAN blocks Vibrate API — switch to Vibrate + Sound Click' : 'Motor API unavailable — switch to Vibrate + Sound Click', 'warn');
      } else {
        setHapticInfo(!window.isSecureContext ? 'HTTP LAN may block motor → Sound Click fallback ready' : 'Sound Click tactile pulse ready', '');
      }
      return;
    }
    setHapticInfo('Vibrate API' + (mode === 'hybrid' ? ' + Sound Click' : '') + ' ready · tap Test', '');
  };
  const unlockTactileAudio = () => {
    try {
      const Ctx = window.AudioContext || window.webkitAudioContext;
      if (!Ctx) return null;
      if (!audioCtx) audioCtx = new Ctx();
      if (audioCtx.state === 'suspended') audioCtx.resume().catch(() => {});
      return audioCtx;
    } catch (_) { return null; }
  };
  const isIosDevice = /iPhone|iPad|iPod/i.test(navigator.userAgent || '')
    || (navigator.platform === 'MacIntel' && navigator.maxTouchPoints > 1);
  const getAudioOut = ctx => {
    if (audioOut && audioOut.context === ctx) return audioOut;
    try {
      if (typeof ctx.createDynamicsCompressor === 'function') {
        const comp = ctx.createDynamicsCompressor();
        comp.threshold.value = -10;
        comp.knee.value = 12;
        comp.ratio.value = 6;
        comp.attack.value = 0.001;
        comp.release.value = 0.05;
        comp.connect(ctx.destination);
        audioOut = comp;
        return audioOut;
      }
    } catch (_) {}
    audioOut = ctx.destination;
    return audioOut;
  };
  const emitPulse = (ctx, soft) => {
    try {
      const t = ctx.currentTime;
      const out = getAudioOut(ctx);
      const lvl = Math.max(1, Math.min(4, Number(config.hapticStrength) || 3));
      const mult = (soft ? 0.65 : 1) * (0.45 + lvl * 0.13);
      // Layer 1: Punchy low-mid body thump tuned so budget phone speakers reproduce it clearly
      const bodyOsc = ctx.createOscillator();
      const bodyGain = ctx.createGain();
      bodyOsc.type = 'triangle';
      bodyOsc.frequency.setValueAtTime(soft ? 280 : 320, t);
      bodyOsc.frequency.exponentialRampToValueAtTime(115, t + (soft ? 0.028 : 0.038));
      bodyGain.gain.setValueAtTime(0.001, t);
      bodyGain.gain.linearRampToValueAtTime(Math.min(0.68, 0.50 * mult), t + 0.002);
      bodyGain.gain.exponentialRampToValueAtTime(0.001, t + (soft ? 0.030 : 0.040));
      bodyOsc.connect(bodyGain);
      bodyGain.connect(out);
      bodyOsc.start(t);
      bodyOsc.stop(t + 0.042);

      // Layer 2: Crisp mechanical micro-switch click transient
      const clickOsc = ctx.createOscillator();
      const clickGain = ctx.createGain();
      clickOsc.type = 'sine';
      clickOsc.frequency.setValueAtTime(soft ? 1450 : 1800, t);
      clickOsc.frequency.exponentialRampToValueAtTime(520, t + 0.016);
      clickGain.gain.setValueAtTime(0.001, t);
      clickGain.gain.linearRampToValueAtTime(Math.min(0.42, 0.30 * mult), t + 0.0015);
      clickGain.gain.exponentialRampToValueAtTime(0.001, t + 0.018);
      clickOsc.connect(clickGain);
      clickGain.connect(out);
      clickOsc.start(t);
      clickOsc.stop(t + 0.020);
      return true;
    } catch (_) { return false; }
  };
  const playTactilePulse = soft => {
    try {
      const ctx = unlockTactileAudio();
      if (!ctx) return false;
      if (ctx.state === 'running') {
        pendingResumePulse = null;
        return emitPulse(ctx, soft);
      }
      const hadPending = !!pendingResumePulse;
      pendingResumePulse = { soft, at: performance.now() };
      if (!hadPending) {
        ctx.resume().then(() => {
          const pending = pendingResumePulse;
          pendingResumePulse = null;
          if (pending && ctx.state === 'running' && performance.now() - pending.at < 350) {
            emitPulse(ctx, pending.soft);
          }
        }).catch(() => { pendingResumePulse = null; });
      }
      return true;
    } catch (_) { return false; }
  };
  const triggerIosSwitchHaptic = () => {
    if (!isIosDevice) return false;
    try {
      if (!iosSwitchLabel) {
        iosSwitchLabel = document.createElement('label');
        iosSwitchLabel.setAttribute('aria-hidden', 'true');
        iosSwitchLabel.style.cssText = 'position:fixed;left:0;top:0;width:2px;height:2px;opacity:0.001;clip-path:inset(50%);pointer-events:none';
        const sw = document.createElement('input');
        sw.type = 'checkbox';
        sw.tabIndex = -1;
        sw.setAttribute('aria-hidden', 'true');
        sw.setAttribute('switch', '');
        iosSwitchLabel.appendChild(sw);
        document.body.appendChild(iosSwitchLabel);
      }
      iosSwitchLabel.click();
      return true;
    } catch (_) { return false; }
  };
  const hapticDurationMs = base => {
    const lvl = Math.max(1, Math.min(4, Number(config.hapticStrength) || 3));
    const scale = [0, 0.72, 0.92, 1.18, 1.45][lvl] || 1.18;
    const raw = Math.round((base || 26) * scale);
    // Low-end ERM coin motors need >=24-30ms to spin up before stopping.
    const floor = (base || 26) <= 20 ? 24 : 30;
    return Math.max(floor, Math.min(60, raw));
  };
  const vibrate = (duration, force = false) => {
    if (!force && !config.buzz) return false;
    const now = performance.now();
    if (!force && now - lastBuzzAt < 16) return false;
    lastBuzzAt = now;
    const mode = config.hapticMode || 'hybrid';
    const ms = hapticDurationMs(duration);
    let vibOk = false;
    if (mode !== 'audio' && typeof navigator.vibrate === 'function') {
      // Avoid cancelling an active ERM motor pulse before it finishes spinning up.
      if (force || now - lastVibAt >= 28) {
        lastVibAt = now;
        try { vibOk = !!navigator.vibrate(ms); } catch (_) {}
      }
    }
    if (mode !== 'audio' && !vibOk && isIosDevice) {
      vibOk = triggerIosSwitchHaptic();
    }
    const wantAudio = mode === 'audio' || mode === 'hybrid' || (mode === 'vibrate' && !vibOk && force);
    const pulseOk = wantAudio ? playTactilePulse((duration || 28) <= 22) : false;
    return vibOk || pulseOk;
  };

  deck.addEventListener('pointerdown', () => { if (!document.hidden) focused = true; unlockTactileAudio(); }, true);
  deck.addEventListener('touchstart', () => {
    if (!document.hidden) focused = true;
    unlockTactileAudio();
  }, { passive: true });
  deck.addEventListener('touchend', () => { unlockTactileAudio(); }, { passive: true });

  function save() {
    const layout = config.handedness === 'left' ? ['action', 'system', 'direction'] : ['direction', 'system', 'action'];
    try { localStorage.setItem(storageKey, JSON.stringify({ ...config, layout })); }
    catch (_) { notice('Changes apply for this session.'); }
  }

  function renderSettings() {
    for (const el of options) {
      if (el.type === 'checkbox') el.checked = config[el.dataset.option];
      else el.value = config[el.dataset.option];
    }
    $('padPreset').value = config.preset;
    $('padHandedness').value = config.handedness;
    if (ergoPresetEl && ergoPresetEl.options) {
      ergoPresetEl.value = [...ergoPresetEl.options].some(o => o.value === config.ergoPreset) ? config.ergoPreset : 'standard';
    }
    panel.dataset.theme = config.theme;
    deck.dataset.shape = config.shape;
    deck.toggleAttribute('data-motion', config.motion);
    direction.dataset.mode = config.mode;
    direction.style.setProperty('--dir-size', (config.mode === 'glide' ? config.glideSize : config.classicSize) + 'px');
    deck.style.setProperty('--spacing', config.spacing + 'px');
    ['aSize', 'bSize', 'selectSize', 'startSize'].forEach((name, i) => {
      const btn = deck.querySelector('[data-pad="' + i + '"]');
      if (btn) btn.style.setProperty('--size', config[name] + 'px');
    });
    const xBtn = deck.querySelector('[data-pad="9"]'), yBtn = deck.querySelector('[data-pad="8"]');
    if (xBtn) xBtn.style.setProperty('--size', config.aSize + 'px');
    if (yBtn) yBtn.style.setProperty('--size', config.bSize + 'px');
    for (const faceBtn of deck.querySelectorAll('.pad-saturn-face')) {
      faceBtn.style.setProperty('--size', config.bSize + 'px');
    }
    const order = config.handedness === 'left' ? ['action', 'system', 'direction'] : ['direction', 'system', 'action'];
    for (const [i, zone] of zones.entries()) zone.dataset.zone = order[i];
    paint(true);
    renderLayoutEdits();
    updateHapticDiagnostic();
  }

  let bannerActionFn = null;
  bannerBtn.addEventListener('click', () => { if (bannerActionFn) bannerActionFn(); });

  function updateBanner(mismatch, consoleName) {
    let text = '', btnText = '', state = '', fn = null;
    if (!slot && !busy) {
      text = lastErrorMsg || 'Controller disconnected. Tap Reconnect to claim a player slot.';
      btnText = 'Reconnect';
      state = 'error';
      fn = () => connect();
    } else if (slot && active && mismatch) {
      text = 'TV is playing ' + consoleName + '. Reset layout to Auto to enable controls.';
      btnText = 'Use Auto';
      state = 'error';
      fn = () => {
        config.console = 'auto';
        save();
        clear();
        renderSettings();
      };
    } else if (slot && !active && !pickerOpen()) {
      text = 'No game is running on the TV. Open one on TV or tap Games.';
      btnText = 'Games';
      fn = () => $('padPick').click();
    }
    banner.classList.toggle('hidden', !text);
    if (text) {
      banner.dataset.state = state;
      message(text, state);
      bannerBtn.textContent = btnText;
      bannerBtn.classList.toggle('hidden', !btnText);
      bannerActionFn = fn;
    } else {
      delete banner.dataset.state;
      bannerActionFn = null;
    }
  }

  function comboMacrosForSystem(sys) {
    if (sys === 'ps1') {
      return [
        { mask: 3, label: '✕+○' },
        { mask: 768, label: '□+△' },
        { mask: 3072, label: 'L1+R1' },
        { mask: 12, label: 'Sel+St' }
      ];
    }
    if (sys === 'snes') {
      return [
        { mask: 3, label: 'A+B' },
        { mask: 768, label: 'X+Y' },
        { mask: 3072, label: 'L+R' },
        { mask: 12, label: 'Sel+St' }
      ];
    }
    if (sys === 'genesis') {
      return [
        { mask: 3, label: 'B+C' },
        { mask: 768, label: 'A+Y' },
        { mask: 3072, label: 'X+Z' },
        { mask: 12, label: 'Sel+St' }
      ];
    }
    if (sys === 'arcade') {
      return [
        { mask: 3, label: 'LK+MK' },
        { mask: 768, label: 'LP+MP' },
        { mask: 3072, label: 'HP+HK' },
        { mask: 12, label: 'Coin+St' }
      ];
    }
    if (sys === 'gba') {
      return [
        { mask: 3, label: 'A+B' },
        { mask: 3072, label: 'L+R' },
        { mask: 12, label: 'Sel+St' }
      ];
    }
    return [
      { mask: 3, label: 'A+B' },
      { mask: 12, label: 'Sel+St' }
    ];
  }

  function systemLabels(sys) {
    return sys === 'ps1' ? { 0: '✕', 1: '○', 2: 'SELECT', 3: 'START', 8: '□', 9: '△', 10: 'L1', 11: 'R1', 12: 'L2', 13: 'R2' }
      : sys === 'snes' ? { 0: 'B', 1: 'A', 2: 'SELECT', 3: 'START', 8: 'Y', 9: 'X', 10: 'L', 11: 'R' }
      : sys === 'gba' ? { 0: 'B', 1: 'A', 2: 'SELECT', 3: 'START', 10: 'L', 11: 'R' }
      : sys === 'genesis' ? { 0: 'B', 1: 'C', 2: 'SELECT', 3: 'START', 8: 'A', 9: 'Y', 10: 'X', 11: 'Z' }
      : sys === 'arcade' ? { 0: 'LK', 1: 'MK', 2: 'COIN', 3: 'START', 8: 'LP', 9: 'MP', 10: 'HP', 11: 'HK' }
      : (sys === 'gb' || sys === 'gbc' || sys === 'sms' || sys === 'gg') ? { 0: 'B', 1: 'A', 2: 'SELECT', 3: 'START' }
      : { 0: 'A', 1: 'B', 2: 'SELECT', 3: 'START' };
  }

  function paint(forceLabels = false) {
    const sys = config.console === 'auto' ? gameSystem : config.console;
    const labels = systemLabels(sys);
    const showShoulders = sys === 'ps1' || sys === 'snes' || sys === 'gba';
    const showXY = sys === 'ps1' || sys === 'snes' || sys === 'genesis' || sys === 'arcade';
    const showL2R2 = sys === 'ps1';
    const sixFace = sys === 'genesis' || sys === 'arcade';

    if (deck.dataset.layout !== sys || forceLabels) {
      deck.dataset.layout = sys;
      $('padShoulders').classList.toggle('hidden', !showShoulders);
      for (const button of buttons) {
        const index = Number(button.dataset.pad);
        const saturnFace = button.classList.contains('pad-saturn-face');
        if (index === 2) button.classList.remove('hidden');
        if (index === 8 || index === 9) button.classList.toggle('hidden', !showXY);
        if ((index === 10 || index === 11) && !saturnFace) button.classList.toggle('hidden', sixFace);
        if (saturnFace) button.classList.toggle('hidden', !sixFace);
        if (index === 12 || index === 13) button.classList.toggle('hidden', !showL2R2);
        const eid = button.dataset.editId;
        const entry = eid ? layoutBucket()[eid] : null;
        const macro = entry && Number.isInteger(entry.mask) ? comboMacrosForSystem(sys).find(c => c.mask === entry.mask) : null;
        const effIdx = effectivePadIndex(button);
        const label = macro ? macro.label : (labels[effIdx] || labels[index]);
        if (label) {
          button.textContent = label;
          button.setAttribute('aria-label', label);
          if (button.parentElement?.classList.contains('pad-well')) button.parentElement.dataset.cap = label;
        }
      }
    }

    paintInputs();

    const mismatch = active && !matchesGame();
    const consoleName = sysNames[gameSystem] || 'NES';
    join.disabled = busy;
    join.classList.toggle('hidden', !!slot);
    leave.disabled = busy || !slot;
    pauseBtn.classList.toggle('hidden', !slot || !active);
    if (playPauseBtn) playPauseBtn.disabled = !slot || !active;
    for (const b of quickSaveBtns) b.disabled = busy || !slot || !active;
    for (const b of quickLoadBtns) b.disabled = busy || !slot || !active;
    play.disabled = pickerOpen();

    if (busy && !slot) {
      connPill.textContent = 'Connecting…';
      connPill.dataset.state = 'waiting';
    } else if (!slot) {
      connPill.textContent = retryJoin ? 'Reconnecting…' : 'Disconnected';
      connPill.dataset.state = 'offline';
    } else if (!active) {
      connPill.textContent = 'P' + slot + ' · Standby';
      connPill.dataset.state = 'waiting';
    } else if (mismatch) {
      connPill.textContent = 'P' + slot + ' · Mismatch';
      connPill.dataset.state = 'waiting';
    } else {
      connPill.textContent = 'P' + slot + ' · Ready';
      connPill.dataset.state = 'ready';
    }

    sysPill.textContent = active ? consoleName : (config.console === 'auto' ? 'Auto' : (sysNames[config.console] || 'Auto'));
    const playStatus = (quickStatusText && performance.now() < quickStatusUntil)
      ? quickStatusText
      : (slot ? 'Player ' + slot + ' · ' + (active ? consoleName : 'Waiting for TV') : 'Disconnected');
    if ($('padPlayStatus').textContent !== playStatus) $('padPlayStatus').textContent = playStatus;
    updateBanner(mismatch, consoleName);
  }

  function paintInputs() {
    const sys = config.console === 'auto' ? gameSystem : config.console;
    const showShoulders = sys === 'ps1' || sys === 'snes' || sys === 'gba';
    const showXY = sys === 'ps1' || sys === 'snes' || sys === 'genesis' || sys === 'arcade';
    const showL2R2 = sys === 'ps1';
    const sixFace = sys === 'genesis' || sys === 'arcade';
    const value = mask(false);
    for (const button of buttons) {
      const idx = Number(button.dataset.pad);
      const supported = !button.classList.contains('hidden') && (idx < 8 || (idx <= 9 && showXY) || ((idx === 10 || idx === 11) && (showShoulders || sixFace)) || (idx >= 12 && showL2R2));
      const wantDisabled = editMode ? !supported : (!usable() || !supported);
      if (button.disabled !== wantDisabled) button.disabled = wantDisabled;
      const b = bit(button);
      button.classList.toggle('pad-held', !editMode && (value & b) === b);
    }
    if (cross) {
      const tilt = (value & 16 ? 'u' : '') + (value & 32 ? 'd' : '') + (value & 64 ? 'l' : '') + (value & 128 ? 'r' : '');
      if (cross.dataset.tilt !== tilt) cross.dataset.tilt = tilt;
    }
  }

  function mask(applyTurbo = true) {
    if (!usable()) return 0;
    let combined = 0;
    for (const value of held.values()) combined |= value;
    if ((combined & 0x30) === 0x30) combined &= ~0x30;
    if ((combined & 0xc0) === 0xc0) combined &= ~0xc0;
    return applyTurbo ? combined & ~(turboBits() & ~turboPhase) : combined;
  }

  function turboBits() {
    const sys = config.console === 'auto' ? gameSystem : config.console;
    const aBit = sys === 'nes' ? 1 : sys === 'genesis' ? 256 : sys === 'arcade' ? 256 : 2;
    const bBit = sys === 'nes' ? 2 : 1;
    return (config.turboA ? aBit : 0) | (config.turboB ? bBit : 0);
  }

  function syncTurbo() {
    const enabled = mask(false) & turboBits();
    turboPhase &= enabled;
    if (!enabled) { clearInterval(turboTimer); turboTimer = 0; return; }
    if (!turboTimer) turboTimer = setInterval(() => {
      turboPhase ^= mask(false) & turboBits();
      enqueue();
    }, 500 / config.speed);
  }

  function update(id, value) {
    if ((held.get(id) || 0) === value) return;
    const prior = mask(false);
    if (value) held.set(id, value);
    else held.delete(id);
    const current = mask(false);
    const releasedTurbo = prior & ~current & turboBits();
    if (releasedTurbo) for (const snapshot of pending) snapshot.value &= ~releasedTurbo;
    turboPhase |= (current & ~prior) & turboBits();
    syncTurbo();
    paintInputs();
    enqueue();
  }

  function enqueue() {
    const value = mask();
    if (value !== (pending[pending.length - 1]?.value ?? (resetPending ? 0 : lastSent))) {
      while (pending.length >= 12) pending.shift();
      pending.push({ value, time: performance.now() });
    }
    flush();
  }

  function clear() {
    held.clear();
    actionPointers.clear();
    pending.length = 0;
    resetPending = !!slot;
    syncTurbo();
    directionPointer = null;
    stick.classList.add('hidden');
    paint();
    flush();
  }

  function closePadSocket(cooldownMs = 0, intentional = false) {
    if (cooldownMs > 0) padWsCooldownUntil = performance.now() + cooldownMs;
    for (const [id, waiter] of wsWaiters.entries()) {
      clearTimeout(waiter.timer);
      wsWaiters.delete(id);
      waiter.reject(Object.assign(Error('Controller stream closed'), { expired: false, intentional }));
    }
    const ws = padWs;
    padWs = null;
    padWsToken = '';
    padWsAuthed = false;
    if (ws) {
      ws.onopen = ws.onmessage = ws.onerror = ws.onclose = null;
      try { if (ws.readyState === WebSocket.OPEN || ws.readyState === WebSocket.CONNECTING) ws.close(); } catch (_) {}
    }
  }

  function ensurePadSocket() {
    if (typeof WebSocket !== 'function' || !token || !location.host) return;
    if (padWs && padWsToken === token && (padWs.readyState === WebSocket.OPEN || padWs.readyState === WebSocket.CONNECTING)) return;
    if (performance.now() < padWsCooldownUntil) return;
    closePadSocket(0, true);
    try {
      const scheme = location.protocol === 'https:' ? 'wss://' : 'ws://';
      const session = token;
      const ws = new WebSocket(scheme + location.host + '/ws/gamepad');
      padWs = ws;
      padWsToken = session;
      padWsAuthed = false;
      ws.onopen = () => {
        if (padWs !== ws || token !== session) { try { ws.close(); } catch (_) {} return; }
        const id = ++padWsSeq;
        const timer = setTimeout(() => {
          if (wsWaiters.delete(id)) closePadSocket(2500);
        }, 3500);
        wsWaiters.set(id, {
          timer,
          resolve: () => {
            if (padWs === ws && token === session) {
              padWsAuthed = true;
              if (slot) updatePingDisplay(0, true);
            }
          },
          reject: err => {
            if (err?.intentional) return;
            if (err?.expired && session === token && typeof window.expireCompanionToken === 'function') {
              closePadSocket(0, true);
              window.expireCompanionToken();
              return;
            }
            closePadSocket(err?.expired ? 0 : 2500);
          }
        });
        try { ws.send(JSON.stringify({ id, action: 'auth', token: session })); }
        catch (_) { clearTimeout(timer); wsWaiters.delete(id); closePadSocket(2500); }
      };
      ws.onmessage = event => {
        if (padWs !== ws) return;
        let data;
        try { data = JSON.parse(event.data); } catch (_) { return; }
        const waiter = wsWaiters.get(data.id);
        if (!waiter) return;
        wsWaiters.delete(data.id);
        clearTimeout(waiter.timer);
        if (data.error) {
          waiter.reject(Object.assign(Error(data.error), {
            status: data.expired ? 401 : 409,
            expired: !!data.expired,
            rateLimited: /rate exceeded/i.test(data.error)
          }));
        } else {
          waiter.resolve(data);
        }
      };
      ws.onerror = () => { if (padWs === ws) closePadSocket(2500); };
      ws.onclose = () => { if (padWs === ws) closePadSocket(2500); };
    } catch (_) {
      closePadSocket(2500);
    }
  }

  async function request(action, body) {
    if (token && action !== 'leave' && !padWs) ensurePadSocket();
    if (padWs && padWs.readyState === WebSocket.OPEN && padWsAuthed && padWsToken === token) {
      return new Promise((resolvePromise, rejectPromise) => {
        const id = ++padWsSeq;
        const timeoutMs = action === 'input' ? 2200 : 3500;
        const timer = setTimeout(() => {
          wsWaiters.delete(id);
          closePadSocket(2500);
          rejectPromise(Error('Controller WebSocket timeout'));
        }, timeoutMs);
        wsWaiters.set(id, { timer, resolve: resolvePromise, reject: rejectPromise });
        try {
          padWs.send(JSON.stringify({ ...(body || {}), id, action }));
        } catch (err) {
          wsWaiters.delete(id);
          clearTimeout(timer);
          closePadSocket(2500);
          rejectPromise(err);
        }
      });
    }
    const response = await api('/api/gamepad/' + action, {
      method: 'POST', timeout: action === 'input' ? 3000 : 4000, headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify(body || {})
    });
    const data = await response.json();
    if (!response.ok || data.error) throw Object.assign(Error(data.error || 'Controller unavailable'), {
      status: response.status,
      expired: response.status === 401,
      rateLimited: response.status === 429
    });
    return data;
  }

  function accept(data) {
    transientFailures = 0;
    lastErrorMsg = '';
    const wasActive = active;
    const previousSystem = gameSystem;
    gameConsole = data.layout === 'ps1' ? 'ps1' : 'nes';
    gameSystem = data.system || gameConsole;
    slot = data.slot || 0;
    active = !!data.active;
    if (!slot && token && allowSlotRecovery && !retryJoin) {
      retryJoin = true;
      scheduleRetry();
    }
    if ((wasActive && (!active || !slot)) || previousSystem !== gameSystem) clear();
    paint(previousSystem !== gameSystem);
    if (!editDrag && (!editMode || previousSystem !== gameSystem)) renderLayoutEdits();
    const badge = $('padSlotBadge');
    if (badge) {
      badge.classList.toggle('hidden', !slot);
      if (slot) { badge.textContent = 'P' + slot; badge.dataset.slot = String(slot); }
    }
    if (!slot) updatePingDisplay(0, true);
  }

  function updatePingDisplay(rttMs, force = false) {
    if (!pingPills.length) return;
    if (!slot) {
      smoothedPing = 0;
      for (const pill of pingPills) { pill.classList.add('hidden'); delete pill.dataset.state; }
      return;
    }
    if (rttMs > 0) smoothedPing = smoothedPing ? Math.round(smoothedPing * 0.65 + rttMs * 0.35) : rttMs;
    const now = performance.now();
    if (!force && now - lastPingPaint < 450) return;
    lastPingPaint = now;
    if (!smoothedPing) return;
    const state = smoothedPing <= 45 ? 'good' : smoothedPing <= 110 ? 'warn' : 'bad';
    const label = smoothedPing + ' ms';
    const transport = (padWs && padWs.readyState === WebSocket.OPEN && padWsAuthed) ? 'Live latency (WebSocket)' : 'Live latency (HTTP)';
    for (const pill of pingPills) {
      pill.classList.remove('hidden');
      if (pill.textContent !== label) pill.textContent = label;
      if (pill.dataset.state !== state) pill.dataset.state = state;
      if (pill.title !== transport) pill.title = transport;
    }
  }

  async function flush(heartbeat = false) {
    if (!slot || !token || busy || inFlight) return;
    while (pending.length && performance.now() - pending[0].time > 220) pending.shift();
    const reset = resetPending;
    while (!reset && pending.length && pending[0].value === lastSent) pending.shift();
    const value = reset ? 0 : pending.shift()?.value ?? mask();
    if (!reset && !heartbeat && value === lastSent) return;
    resetPending = false;
    const generation = epoch, session = token;
    const sentMask = value;
    inFlight = true;
    let rateLimited = false;
    let transientFailed = false;
    try {
      const startedAt = performance.now();
      const payload = { seq: ++sequence, mask: sentMask, reset, layout: gameConsole };
      const data = await request('input', payload);
      if (generation === epoch && session === token) {
        lastSent = sentMask;
        updatePingDisplay(Math.max(1, Math.round(performance.now() - startedAt)), false);
        accept(data);
      }
    } catch (error) {
      if (generation === epoch && session === token) {
        if (reset) resetPending = true;
        if (error.rateLimited) {
          rateLimited = true;
          return;
        }
        if (!error.expired && ++transientFailures < 3) {
          transientFailed = true;
          for (const pill of pingPills) { pill.classList.remove('hidden'); pill.textContent = 'Lag…'; pill.dataset.state = 'bad'; }
          return;
        }
        if (error.expired && typeof window.expireCompanionToken === 'function') {
          window.expireCompanionToken();
          return;
        }
        transientFailures = 0;
        slot = 0;
        active = false;
        lastErrorMsg = navigator.onLine === false ? 'Wi-Fi disconnected on phone' : error.message;
        clear();
        updatePingDisplay(0, true);
        retryJoin = !!token && allowSlotRecovery;
        scheduleRetry();
        paint();
      }
    } finally {
      if (generation === epoch) {
        inFlight = false;
        if (session === token) {
          if (rateLimited) setTimeout(flush, 25);
          else if (transientFailed) setTimeout(flush, 80);
          else flush();
        }
      }
    }
  }

  function scheduleRetry() {
    retryAt = performance.now() + retryDelay;
    retryDelay = Math.min(4000, retryDelay * 2);
  }

  async function connect(retrying = false) {
    if (busy || slot || !token) return;
    allowSlotRecovery = true;
    busy = true;
    lastErrorMsg = '';
    const generation = epoch, session = token;
    paint();
    try {
      const data = await request('join');
      if (generation === epoch && session === token) {
        sequence = Math.max(sequence, Date.now(), Number(data.lastSeq) || 0);
        lastSent = 0;
        resetPending = true;
        retryJoin = false;
        retryDelay = 350;
        transientFailures = 0;
        accept(data);
      }
    } catch (error) {
      if (generation === epoch && session === token) {
        lastErrorMsg = error.message;
        if (retrying) scheduleRetry();
      }
    } finally {
      if (generation === epoch && session === token) {
        busy = false;
        paint();
        flush(true);
      }
    }
  }

  async function disconnect() {
    allowSlotRecovery = false;
    retryJoin = false;
    setPlayMode(false);
    closePicker();
    setSettingsOpen(false);
    ++epoch;
    inFlight = false;
    const wasJoined = !!slot;
    slot = 0;
    active = false;
    gameConsole = 'nes';
    lastErrorMsg = 'Disconnected. Tap Reconnect whenever you want to play.';
    clear();
    if (!wasJoined || !token) { closePadSocket(); return; }
    busy = true;
    paint();
    try { await request('leave'); } catch (_) {}
    finally { closePadSocket(); busy = false; paint(); }
  }

  function capture(element, event) {
    event.preventDefault();
    try { element.setPointerCapture(event.pointerId); } catch (_) {}
  }

  function handleRelease(element, fn) {
    for (const event of ['pointerup', 'pointercancel', 'lostpointercapture']) element.addEventListener(event, fn);
  }

  function compass(dx, dy, radius, previous) {
    const distance = Math.hypot(dx, dy);
    const threshold = radius * config.dead / config.sensitivity;
    if (!distance || distance < threshold * (previous ? .8 : 1)) return 0;
    const step = config.diagonal ? Math.PI / 4 : Math.PI / 2;
    const angle = Math.atan2(dy, dx);
    const directions = config.diagonal ? [128, 160, 32, 96, 64, 80, 16, 144] : [128, 32, 64, 16];
    const prev = directions.indexOf(previous);
    if (prev >= 0) {
      const delta = angle - prev * step;
      if (Math.abs(Math.atan2(Math.sin(delta), Math.cos(delta))) < step / 2 + .12) return previous;
    }
    return directions[(Math.round(angle / step) + directions.length) % directions.length];
  }

  direction.addEventListener('pointerdown', event => {
    if (!usable() || directionPointer || event.button !== 0) return;
    const target = event.target.closest('button[data-pad]');
    const crossEl = cross || direction.querySelector('.pad-cross');
    const crossRect = crossEl.getBoundingClientRect();
    const inCross = event.clientX >= crossRect.left && event.clientX <= crossRect.right
      && event.clientY >= crossRect.top && event.clientY <= crossRect.bottom;
    if (config.mode === 'classic' && !target && !(config.diagonal && inCross)) return;
    capture(direction, event);
    const bounds = direction.getBoundingClientRect();
    const floating = config.mode === 'floating';
    const rotated = panel.hasAttribute('data-rotated-landscape');
    const dpadEdit = layoutBucket().dpad;
    const dpadScale = (dpadEdit && Number.isFinite(dpadEdit.scale)) ? dpadEdit.scale : 1;
    const localW = direction.clientWidth || ((rotated ? bounds.height : bounds.width) / dpadScale);
    const localH = direction.clientHeight || ((rotated ? bounds.width : bounds.height) / dpadScale);
    const localRadius = Math.min(config.radius, localW / 2, localH / 2);
    const clamp = (value, max) => Math.min(max - localRadius, Math.max(localRadius, value));
    let ptrX = floating ? event.clientX : crossRect.left + crossRect.width / 2;
    let ptrY = floating ? event.clientY : crossRect.top + crossRect.height / 2;
    if (floating) {
      const lx = (rotated ? (event.clientY - bounds.top) : (event.clientX - bounds.left)) / dpadScale;
      const ly = (rotated ? (bounds.right - event.clientX) : (event.clientY - bounds.top)) / dpadScale;
      const clx = clamp(lx, localW);
      const cly = clamp(ly, localH);
      const dlx = (clx - lx) * dpadScale;
      const dly = (cly - ly) * dpadScale;
      ptrX += rotated ? -dly : dlx;
      ptrY += rotated ? dlx : dly;
      stick.style.left = clx + 'px';
      stick.style.top = cly + 'px';
      stick.style.setProperty('--radius', localRadius + 'px');
      stick.style.setProperty('--dx', '0px');
      stick.style.setProperty('--dy', '0px');
      stick.classList.remove('hidden');
    }
    const cachedCrossRects = [];
    if (crossEl) {
      for (const btn of crossEl.querySelectorAll('button[data-pad]')) {
        cachedCrossRects.push({ btn, rect: btn.getBoundingClientRect() });
      }
    }
    directionPointer = {
      id: event.pointerId,
      x: ptrX,
      y: ptrY,
      radius: floating ? (localRadius * dpadScale) : (Math.min(crossRect.width, crossRect.height) / 2),
      scale: dpadScale,
      crossRects: cachedCrossRects
    };
    if (target) {
      update(event.pointerId, bit(target));
      if (config.directionBuzz) vibrate(20);
    } else if (!floating) {
      moveDirection(event);
    }
  });

  function moveDirection(event) {
    const pointer = directionPointer;
    if (!pointer || pointer.id !== event.pointerId || !usable()) return;
    const previous = held.get(pointer.id) || 0;
    const rotated = panel.hasAttribute('data-rotated-landscape');
    let next;
    if (config.mode === 'classic') {
      let target = null;
      const rects = pointer.crossRects;
      if (rects && rects.length) {
        for (let i = 0; i < rects.length; i++) {
          const item = rects[i], r = item.rect;
          if (event.clientX >= r.left && event.clientX <= r.right && event.clientY >= r.top && event.clientY <= r.bottom) {
            target = item.btn;
            break;
          }
        }
      } else {
        const hit = document.elementFromPoint(event.clientX, event.clientY)?.closest('button[data-pad]');
        target = hit && direction.contains(hit) ? hit : null;
      }
      next = target ? bit(target) : 0;
      if (!next && config.diagonal && !target) {
        const rawDx = event.clientX - pointer.x, rawDy = event.clientY - pointer.y;
        const dx = rotated ? rawDy : rawDx, dy = rotated ? -rawDx : rawDy;
        if (Math.min(Math.abs(dx), Math.abs(dy)) > pointer.radius * 0.22) {
          next = (dx < 0 ? 64 : 128) | (dy < 0 ? 16 : 32);
        }
      }
    } else {
      const rawDx = event.clientX - pointer.x, rawDy = event.clientY - pointer.y;
      const dx = rotated ? rawDy : rawDx, dy = rotated ? -rawDx : rawDy;
      next = compass(dx, dy, pointer.radius, previous);
      if (config.mode === 'floating') {
        const scale = Math.min(.76, pointer.radius * .67 / (Math.hypot(dx, dy) || 1));
        const invScale = 1 / (pointer.scale || 1);
        stick.style.setProperty('--dx', (dx * scale * invScale) + 'px');
        stick.style.setProperty('--dy', (dy * scale * invScale) + 'px');
      }
    }
    if ((next & ~previous) && config.directionBuzz) vibrate(16);
    update(pointer.id, next);
  }
  direction.addEventListener('pointermove', moveDirection);
  handleRelease(direction, event => {
    if (directionPointer?.id !== event.pointerId) return;
    directionPointer = null;
    stick.classList.add('hidden');
    update(event.pointerId, 0);
  });

  deck.addEventListener('contextmenu', event => event.preventDefault());

  if (actions) {
    let cachedActionRects = [];
    const cacheActionRects = () => {
      cachedActionRects = [];
      for (const btn of actions.querySelectorAll('button[data-pad]')) {
        if (btn.disabled || btn.classList.contains('hidden')) continue;
        cachedActionRects.push({ btn, rect: btn.getBoundingClientRect() });
      }
    };
    const hitCachedAction = (clientX, clientY, slop) => {
      let exact = null, best = null, bestDist = slop;
      for (let i = 0; i < cachedActionRects.length; i++) {
        const item = cachedActionRects[i], r = item.rect;
        if (clientX >= r.left && clientX <= r.right && clientY >= r.top && clientY <= r.bottom) {
          exact = item.btn;
          break;
        }
        const cx = Math.max(r.left, Math.min(clientX, r.right));
        const cy = Math.max(r.top, Math.min(clientY, r.bottom));
        const d = Math.hypot(clientX - cx, clientY - cy);
        if (d < bestDist) { bestDist = d; best = item.btn; }
      }
      return exact || best;
    };
    actions.addEventListener('pointerdown', event => {
      if (!usable() || event.button !== 0) return;
      cacheActionRects();
      const target = hitCachedAction(event.clientX, event.clientY, 0);
      if (!target) return;
      capture(actions, event);
      actionPointers.add(event.pointerId);
      update(event.pointerId, bit(target));
      vibrate(28);
    });
    actions.addEventListener('pointermove', event => {
      if (!actionPointers.has(event.pointerId) || !usable()) return;
      const target = hitCachedAction(event.clientX, event.clientY, 16);
      const next = target ? bit(target) : 0;
      const previous = held.get(event.pointerId) || 0;
      if (next && next !== previous) vibrate(28);
      update(event.pointerId, next);
    });
    handleRelease(actions, event => {
      actionPointers.delete(event.pointerId);
      update(event.pointerId, 0);
    });
  }

  for (const button of buttons) {
    const rawIndex = Number(button.dataset.pad);
    const value = 1 << rawIndex;
    if (!(value & dpad) && (!actions || !actions.contains(button))) {
      button.addEventListener('pointerdown', event => {
        if (!usable() || button.disabled || event.button !== 0) return;
        capture(button, event);
        update(event.pointerId, bit(button));
        vibrate(28);
      });
      handleRelease(button, event => update(event.pointerId, 0));
    }
    const keyId = 'key:' + rawIndex;
    button.addEventListener('keydown', event => {
      if (!usable() || button.disabled || ![' ', 'Enter'].includes(event.key)) return;
      event.preventDefault();
      if (!event.repeat) {
        const b = bit(button);
        update(keyId, b);
        if (!(b & dpad)) vibrate(18);
      }
    });
    button.addEventListener('keyup', event => {
      if ([' ', 'Enter'].includes(event.key)) update(keyId, 0);
    });
    button.addEventListener('blur', () => update(keyId, 0));
  }

  function clearEditVisuals(host) {
    if (!host) return;
    host.style.removeProperty('--edit-x');
    host.style.removeProperty('--edit-y');
    host.style.removeProperty('--edit-scale');
    host.removeAttribute('data-edit-hidden');
    host.removeAttribute('data-edit-selected');
  }

  function updateEditBar() {
    if (!editBar) return;
    editBar.classList.toggle('hidden', !editMode);
    if (playEditBtn) playEditBtn.textContent = editMode ? 'Done Edit' : 'Edit Layout';
    if (!editMode) return;
    const item = editSelectedId ? editItems.get(editSelectedId) : null;
    if (!item) {
      const oriLabel = orientationKey() === 'landscape' ? 'Landscape Edit' : 'Portrait Edit';
      const sysLabel = sysNames[layoutSystemKey()] || 'NES';
      editLabel.textContent = oriLabel + ' · ' + sysLabel + ' · Tap or drag';
      editShrink.disabled = true;
      editGrow.disabled = true;
      editHideBtn.disabled = true;
      editResetOne.disabled = true;
      editBindWrap.classList.add('hidden');
      return;
    }
    const entry = layoutBucket()[editSelectedId] || {};
    const pct = Math.round((entry.scale || 1) * 100);
    const name = item.button ? (item.button.getAttribute('aria-label') || item.button.textContent || 'Button') : item.label;
    editLabel.textContent = name + ' · ' + pct + '%' + (entry.hidden ? ' (Hidden)' : '');
    editShrink.disabled = (entry.scale || 1) <= 0.66;
    editGrow.disabled = (entry.scale || 1) >= 1.49;
    editHideBtn.disabled = false;
    editHideBtn.textContent = entry.hidden ? 'Show' : 'Hide';
    editResetOne.disabled = !layoutBucket()[editSelectedId];
    if (item.button) {
      const sys = config.console === 'auto' ? gameSystem : config.console;
      const labels = systemLabels(sys);
      editBind.replaceChildren();
      const defOpt = document.createElement('option');
      defOpt.value = '';
      defOpt.textContent = 'Default (' + (labels[item.defaultIdx] || '') + ')';
      editBind.appendChild(defOpt);
      for (const [k, v] of Object.entries(labels)) {
        const opt = document.createElement('option');
        opt.value = k;
        opt.textContent = v;
        editBind.appendChild(opt);
      }
      const macroGroup = document.createElement('optgroup');
      macroGroup.label = 'Combo Macros';
      for (const c of comboMacrosForSystem(sys)) {
        const opt = document.createElement('option');
        opt.value = 'm:' + c.mask;
        opt.textContent = c.label + ' (Combo)';
        macroGroup.appendChild(opt);
      }
      editBind.appendChild(macroGroup);
      editBind.value = Number.isInteger(entry.mask) ? ('m:' + entry.mask) : (Number.isInteger(entry.bind) ? String(entry.bind) : '');
      editBindWrap.classList.remove('hidden');
    } else {
      editBindWrap.classList.add('hidden');
    }
  }

  function renderLayoutEdits() {
    for (const well of deck.querySelectorAll('.pad-well')) clearEditVisuals(well);
    for (const [id, item] of editItems.entries()) {
      clearEditVisuals(item.el);
      const host = visualHost(id);
      const entry = layoutBucket()[id];
      if (host && entry) {
        const deckW = Math.max(240, deck.clientWidth || 480);
        const deckH = Math.max(160, deck.clientHeight || 240);
        if (Number.isFinite(entry.nx)) host.style.setProperty('--edit-x', Math.round(entry.nx * deckW) + 'px');
        if (Number.isFinite(entry.ny)) host.style.setProperty('--edit-y', Math.round(entry.ny * deckH) + 'px');
        if (Number.isFinite(entry.scale)) host.style.setProperty('--edit-scale', entry.scale.toFixed(2));
        if (entry.hidden) host.dataset.editHidden = 'true';
      }
      if (editMode && editSelectedId === id && host) host.dataset.editSelected = 'true';
    }
    updateEditBar();
  }

  function setEditMode(enabled) {
    if (editMode === !!enabled) return;
    editMode = !!enabled;
    editDrag = null;
    if (editMode) {
      clear();
      setSettingsOpen(false);
    } else {
      editSelectedId = '';
    }
    deck.toggleAttribute('data-editing', editMode);
    paint(true);
    renderLayoutEdits();
    requestAnimationFrame(() => { if (!editDrag) renderLayoutEdits(); });
    updateHapticDiagnostic();
  }

  function ensureEditEntry(id) {
    const bucket = writeLayoutBucket();
    return bucket[id] || (bucket[id] = {});
  }

  if (playEditBtn) playEditBtn.addEventListener('click', () => setEditMode(!editMode));
  if (settingsEditBtn) settingsEditBtn.addEventListener('click', () => setEditMode(true));
  if (editDone) editDone.addEventListener('click', () => setEditMode(false));
  if (editShrink) editShrink.addEventListener('click', () => {
    if (!editSelectedId) return;
    const entry = ensureEditEntry(editSelectedId);
    entry.scale = +Math.max(0.65, (entry.scale || 1) - 0.1).toFixed(2);
    save(); renderLayoutEdits();
  });
  if (editGrow) editGrow.addEventListener('click', () => {
    if (!editSelectedId) return;
    const entry = ensureEditEntry(editSelectedId);
    entry.scale = +Math.min(1.5, (entry.scale || 1) + 0.1).toFixed(2);
    save(); renderLayoutEdits();
  });
  if (editBind) editBind.addEventListener('change', () => {
    if (!editSelectedId) return;
    const entry = ensureEditEntry(editSelectedId);
    const val = editBind.value;
    if (val === '') { delete entry.bind; delete entry.mask; }
    else if (val.startsWith('m:')) { delete entry.bind; entry.mask = Number(val.slice(2)); }
    else { delete entry.mask; entry.bind = Number(val); }
    if (!Object.keys(entry).length) delete writeLayoutBucket()[editSelectedId];
    save(); paint(true); renderLayoutEdits();
  });
  if (editHideBtn) editHideBtn.addEventListener('click', () => {
    if (!editSelectedId) return;
    const entry = ensureEditEntry(editSelectedId);
    entry.hidden = !entry.hidden;
    if (!entry.hidden) delete entry.hidden;
    if (!Object.keys(entry).length) delete writeLayoutBucket()[editSelectedId];
    save(); renderLayoutEdits();
  });
  if (editResetOne) editResetOne.addEventListener('click', () => {
    if (!editSelectedId) return;
    delete writeLayoutBucket()[editSelectedId];
    save(); paint(true); renderLayoutEdits();
  });
  if (editResetPos) editResetPos.addEventListener('click', () => {
    resetBucketPositionsKeepBinds();
    config.ergoPreset = 'standard';
    if (ergoPresetEl) ergoPresetEl.value = 'standard';
    save(); paint(true); renderLayoutEdits();
    notice('Reset ' + (sysNames[layoutSystemKey()] || 'NES') + ' positions (kept custom remaps).');
  });
  if (editResetAll) editResetAll.addEventListener('click', () => {
    config.customLayout[bucketKey()] = {};
    config.ergoPreset = 'standard';
    if (ergoPresetEl) ergoPresetEl.value = 'standard';
    save(); paint(true); renderLayoutEdits();
    notice('Reset ' + (sysNames[layoutSystemKey()] || 'NES') + ' (' + orientationKey() + ') placement.');
  });

  deck.addEventListener('pointerdown', event => {
    if (!editMode || event.button !== 0) return;
    const rawTarget = event.target.closest('[data-edit-id], .pad-well');
    let eid = rawTarget?.dataset?.editId || '';
    if (!eid && rawTarget?.classList.contains('pad-well')) {
      eid = rawTarget.querySelector('[data-edit-id]')?.dataset?.editId || '';
    }
    if (!eid || !editItems.has(eid)) return;
    event.preventDefault();
    event.stopPropagation();
    editSelectedId = eid;
    renderLayoutEdits();
    const deckW = Math.max(240, deck.clientWidth || 480);
    const deckH = Math.max(160, deck.clientHeight || 240);
    const entry = layoutBucket()[eid] || {};
    const startX = Number.isFinite(entry.nx) ? entry.nx * deckW : 0;
    const startY = Number.isFinite(entry.ny) ? entry.ny * deckH : 0;
    editDrag = { id: eid, pointerId: event.pointerId, startClientX: event.clientX, startClientY: event.clientY, startX, startY, deckW, deckH, nextX: startX, nextY: startY, moved: false };
    try { deck.setPointerCapture(event.pointerId); } catch (_) {}
  }, true);
  deck.addEventListener('pointermove', event => {
    if (!editMode || !editDrag || editDrag.pointerId !== event.pointerId) return;
    event.preventDefault();
    event.stopPropagation();
    const rawDx = event.clientX - editDrag.startClientX;
    const rawDy = event.clientY - editDrag.startClientY;
    const rotated = panel.hasAttribute('data-rotated-landscape');
    const dx = rotated ? rawDy : rawDx;
    const dy = rotated ? -rawDx : rawDy;
    if (!editDrag.moved && Math.hypot(dx, dy) < 4) return;
    editDrag.moved = true;
    const maxX = editDrag.deckW * 0.72, maxY = editDrag.deckH * 0.72;
    const snapCoord = v => (Math.abs(v) <= 6 ? 0 : Math.round(v / 8) * 8);
    editDrag.nextX = Math.max(-maxX, Math.min(maxX, snapCoord(editDrag.startX + dx)));
    editDrag.nextY = Math.max(-maxY, Math.min(maxY, snapCoord(editDrag.startY + dy)));
    const host = visualHost(editDrag.id);
    if (host) {
      host.style.setProperty('--edit-x', Math.round(editDrag.nextX) + 'px');
      host.style.setProperty('--edit-y', Math.round(editDrag.nextY) + 'px');
    }
    if (editLabel) {
      const baseLabel = editLabel.textContent.replace(/\s*·\s*Center(?: [XY])?$/, '');
      if (editDrag.nextX === 0 || editDrag.nextY === 0) {
        const snappedAxis = editDrag.nextX === 0 && editDrag.nextY === 0 ? 'Center' : (editDrag.nextX === 0 ? 'Center X' : 'Center Y');
        const nextLabel = baseLabel + ' · ' + snappedAxis;
        if (editLabel.textContent !== nextLabel) editLabel.textContent = nextLabel;
      } else if (editLabel.textContent !== baseLabel) {
        editLabel.textContent = baseLabel;
      }
    }
  }, true);
  const finishEditDrag = event => {
    if (!editDrag || editDrag.pointerId !== event.pointerId) return;
    event.stopPropagation();
    const finished = editDrag;
    editDrag = null;
    try { if (deck.hasPointerCapture?.(event.pointerId)) deck.releasePointerCapture(event.pointerId); } catch (_) {}
    if (finished.moved) {
      const entry = ensureEditEntry(finished.id);
      entry.nx = +(finished.nextX / finished.deckW).toFixed(4);
      entry.ny = +(finished.nextY / finished.deckH).toFixed(4);
      save();
    }
    renderLayoutEdits();
  };
  deck.addEventListener('pointerup', finishEditDrag, true);
  deck.addEventListener('pointercancel', finishEditDrag, true);
  deck.addEventListener('lostpointercapture', finishEditDrag, true);

  join.addEventListener('click', () => connect());
  leave.addEventListener('click', disconnect);

  function setSettingsOpen(open) {
    settingsEl.classList.toggle('hidden', !open);
    settingsToggle.setAttribute('aria-expanded', String(open));
    if (open) updateHapticDiagnostic();
  }
  settingsToggle.addEventListener('click', () => {
    if (!pickerOpen()) setSettingsOpen(settingsEl.classList.contains('hidden'));
  });
  settingsDone.addEventListener('click', () => setSettingsOpen(false));

  for (const el of options) el.addEventListener('input', () => {
    const key = el.dataset.option;
    if (key === 'mode' && directionPointer) {
      const id = directionPointer.id;
      directionPointer = null;
      stick.classList.add('hidden');
      update(id, 0);
    }
    config[key] = el.type === 'checkbox' ? el.checked : el.type === 'range' ? +el.value : el.value;
    if (key === 'console') clear();
    if (['buzz', 'hapticMode', 'hapticStrength'].includes(key)) lastHapticReport = null;
    if (['speed', 'turboA', 'turboB'].includes(key)) {
      clearInterval(turboTimer);
      turboTimer = 0;
      turboPhase = mask(false) & turboBits();
      syncTurbo();
      enqueue();
    }
    save();
    renderSettings();
  });

  if (testHapticBtn) testHapticBtn.addEventListener('click', () => {
    const mode = config.hapticMode || 'hybrid';
    const ms = hapticDurationMs(32);
    let vibOk = false;
    if (mode !== 'audio' && typeof navigator.vibrate === 'function') {
      try { vibOk = !!navigator.vibrate([ms, 35, Math.min(95, ms + 15)]); } catch (_) {}
    }
    const iosOk = mode !== 'audio' && !vibOk && isIosDevice ? triggerIosSwitchHaptic() : false;
    const wantAudio = mode === 'audio' || mode === 'hybrid' || (mode === 'vibrate' && !vibOk && !iosOk);
    const audioOk = wantAudio ? playTactilePulse(false) : false;
    if (wantAudio) setTimeout(() => playTactilePulse(true), 80);
    if (mode === 'audio') {
      lastHapticReport = audioOk
        ? { text: 'Speaker Thump active (check phone media volume)', state: 'ready' }
        : { text: 'Audio blocked — tap gamepad once', state: 'warn' };
    } else if (vibOk) {
      lastHapticReport = {
        text: 'Vibrate API triggered (' + ms + 'ms)' + (mode === 'hybrid' ? ' + Sound Click' : '') + ' · If unfelt, turn off Battery Saver & check Touch Vibration',
        state: 'ready'
      };
    } else if (iosOk) {
      lastHapticReport = { text: 'iOS Taptic Switch' + (mode === 'hybrid' ? ' + Sound Click' : '') + ' triggered', state: 'ready' };
    } else {
      const httpHint = !window.isSecureContext ? ' (blocked on HTTP)' : '';
      lastHapticReport = { text: 'Hardware Vibrate unavailable' + httpHint + ' · Using Sound Click', state: 'warn' };
    }
    updateHapticDiagnostic();
  });

  const ergoTemplates = {
    standard: {},
    claw: {
      'pad-10': { ny: -0.04, scale: 1.08 },
      'pad-11': { ny: -0.04, scale: 1.08 },
      'pad-12': { ny: -0.06, scale: 1.05 },
      'pad-13': { ny: -0.06, scale: 1.05 },
      'pad-0':  { ny: 0.04, scale: 1.05 },
      'pad-1':  { ny: 0.04, scale: 1.05 },
      'pad-8':  { ny: 0.04, scale: 1.05 },
      'pad-9':  { ny: 0.04, scale: 1.05 }
    },
    bigface: {
      'pad-0': { ny: 0.04, scale: 1.25 },
      'pad-1': { nx: 0.03, scale: 1.25 },
      'pad-8': { nx: -0.03, scale: 1.25 },
      'pad-9': { ny: -0.04, scale: 1.25 },
      'pad-10-face': { scale: 1.15 },
      'pad-11-face': { scale: 1.15 },
      'pad-2': { scale: 0.85 },
      'pad-3': { scale: 0.85 }
    },
    compact: {
      'dpad':   { nx: 0.05, scale: 0.90 },
      'pad-0':  { nx: -0.05, scale: 0.90 },
      'pad-1':  { nx: -0.05, scale: 0.90 },
      'pad-8':  { nx: -0.04, scale: 0.90 },
      'pad-9':  { nx: -0.04, scale: 0.90 }
    }
  };

  function resetBucketPositionsKeepBinds() {
    const bucket = writeLayoutBucket();
    for (const [id, item] of Object.entries(bucket)) {
      if (!item || typeof item !== 'object') { delete bucket[id]; continue; }
      delete item.nx; delete item.ny; delete item.scale; delete item.hidden;
      if (!Object.keys(item).length) delete bucket[id];
    }
    return bucket;
  }

  for (const tabBtn of padTabBtns) {
    tabBtn.addEventListener('click', () => {
      const targetTab = tabBtn.dataset.padTab;
      for (const b of padTabBtns) b.setAttribute('aria-selected', String(b === tabBtn));
      for (const p of padTabPanels) p.classList.toggle('hidden', p.dataset.padPanel !== targetTab);
      if (targetTab === 'feel') updateHapticDiagnostic();
    });
  }

  if (ergoPresetEl) ergoPresetEl.addEventListener('change', e => {
    const tplName = ergoTemplates[e.target.value] ? e.target.value : 'standard';
    config.ergoPreset = tplName;
    const bucket = resetBucketPositionsKeepBinds();
    for (const [id, spec] of Object.entries(ergoTemplates[tplName])) {
      bucket[id] = { ...(bucket[id] || {}), ...spec };
    }
    save();
    paint(true);
    renderLayoutEdits();
    notice('Applied ' + e.target.options[e.target.selectedIndex].textContent + ' to ' + (sysNames[layoutSystemKey()] || 'NES') + '.');
  });

  $('padPreset').addEventListener('change', e => {
    const p = sizePresets[e.target.value] ? e.target.value : 'classic';
    config.preset = p;
    Object.assign(config, sizePresets[p]);
    save();
    renderSettings();
  });
  $('padHandedness').addEventListener('change', e => {
    config.handedness = e.target.value === 'left' ? 'left' : 'right';
    clear();
    save();
    renderSettings();
  });
  $('padReset').addEventListener('click', () => {
    lastHapticReport = null;
    Object.assign(config, defaults, { customLayout: {} });
    setEditMode(false);
    clear();
    save();
    renderSettings();
    notice('Controller reset to defaults.');
  });

  let pickerEpoch = 0, pickerMotionEpoch = 0, pickerMotionTimer = 0;
  let pickerGames = [], filteredGames = [], shown = 0, coverUrls = [], selectedPickerGame = null;
  let pendingPick = null;

  async function pickerRequest(action, body = {}) {
    const response = await api('/api/gamepad/library/' + action, {
      method: 'POST', timeout: 4500, headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify(body)
    });
    if (!response.ok) {
      const error = await response.json();
      throw Error(error.error || 'Game picker unavailable');
    }
    return action === 'cover' ? response.blob() : response.json();
  }

  function closePicker(restoreFocus = false) {
    if (!pickerOpen()) return;
    ++pickerEpoch;
    if (pickerMotionTimer) clearTimeout(pickerMotionTimer);
    const motionTicket = ++pickerMotionEpoch;
    const returnFocus = restoreFocus || picker.contains(document.activeElement);
    const request = pendingPick;
    pendingPick = null;
    if (request) request.accepted.then(() => {
      if (request.session === token) return pickerRequest('cancel', { requestId: request.id });
    }).catch(() => {});
    picker.classList.remove('is-opening');
    picker.classList.add('is-closing');
    pickerGrid.replaceChildren();
    selectedPickerGame = null;
    $('padSelectedGame').classList.add('hidden');
    $('padSelectedTitle').textContent = '';
    $('padLaunchGame').disabled = true;
    for (const url of coverUrls) URL.revokeObjectURL(url);
    coverUrls = [];
    if (returnFocus && selected()) $('padPick').focus({ preventScroll: true });
    pickerMotionTimer = window.setTimeout(() => {
      if (motionTicket !== pickerMotionEpoch || !picker.classList.contains('is-closing')) return;
      picker.classList.add('hidden'); picker.classList.remove('is-closing');
      deck.classList.remove('hidden'); pickerMotionTimer = 0; paint();
    }, 180);
  }

  async function appendGames(ticket) {
    moreGames.disabled = true;
    const end = Math.min(shown + 16, filteredGames.length);
    const covers = [];
    for (; shown < end; shown++) {
      const game = filteredGames[shown], card = document.createElement('button');
      const fallback = document.createElement('span'), title = document.createElement('span');
      const badge = document.createElement('span');
      card.type = 'button';
      card.dataset.gameId = game.id;
      fallback.className = 'pad-picker-cover';
      fallback.textContent = game.platform || 'ROM';
      fallback.setAttribute('aria-hidden', 'true');
      badge.className = 'pad-picker-badge';
      badge.textContent = game.platform || 'Retro';
      title.textContent = game.title;
      card.append(fallback, badge, title);
      card.setAttribute('aria-pressed', 'false');
      card.addEventListener('click', () => selectPickerGame(game, ticket));
      pickerGrid.append(card);
      if (game.cover) covers.push({ game, fallback });
    }
    moreGames.classList.toggle('hidden', shown >= filteredGames.length);
    let nextCover = 0;
    const loadCoverWorker = async () => {
      while (ticket === pickerEpoch && nextCover < covers.length) {
        const { game, fallback } = covers[nextCover++];
        try {
          const blob = await pickerRequest('cover', { id: game.id });
          if (ticket !== pickerEpoch) return;
          const url = URL.createObjectURL(blob), image = document.createElement('img');
          coverUrls.push(url);
          image.className = fallback.className;
          image.alt = '';
          image.src = url;
          fallback.replaceWith(image);
        } catch (_) {}
      }
    };
    const workers = Array.from({ length: Math.min(4, covers.length) }, loadCoverWorker);
    await Promise.all(workers);
    if (ticket === pickerEpoch) moreGames.disabled = false;
  }

  function applyPickerFilter(ticket) {
    const q = (pickerSearch.value || '').trim().toLowerCase();
    filteredGames = q ? pickerGames.filter(g => g.title.toLowerCase().includes(q) || (g.platform || '').toLowerCase().includes(q)) : pickerGames;
    pickerGrid.replaceChildren();
    shown = 0;
    $('padPickerStatus').textContent = filteredGames.length ? 'Tap a game to play it on the TV.' : 'No matching games found.';
    appendGames(ticket);
  }
  pickerSearch.addEventListener('input', () => { if (pickerOpen()) applyPickerFilter(pickerEpoch); });

  function selectPickerGame(game, ticket) {
    if (ticket !== pickerEpoch || pendingPick) return;
    selectedPickerGame = game;
    pickerGrid.querySelectorAll('button').forEach(card => {
      card.setAttribute('aria-pressed', String(card.dataset.gameId === game.id));
    });
    $('padSelectedTitle').textContent = game.title;
    $('padSelectedGame').classList.remove('hidden');
    $('padLaunchGame').disabled = false;
    $('padPickerStatus').textContent = 'Ready. Tap Play on TV to start ' + game.title + '.';
    $('padLaunchGame').focus({ preventScroll: true });
  }

  async function launchFromPicker(game, ticket) {
    if (ticket !== pickerEpoch || pendingPick || !game) return;
    const controls = [...pickerGrid.querySelectorAll('button'), moreGames, $('padLaunchGame')];
    controls.forEach(button => { button.disabled = true; });
    const hint = $('padPickerStatus');
    hint.textContent = 'Starting ' + game.title + ' on TV…';
    try {
      const id = Array.from(crypto.getRandomValues(new Uint8Array(16)),
        byte => byte.toString(16).padStart(2, '0')).join('');
      const req = { id, session: token, accepted: pickerRequest('launch', { id: game.id, requestId: id }) };
      pendingPick = req;
      await req.accepted;
      const deadline = Date.now() + 45000;
      while (ticket === pickerEpoch && Date.now() < deadline) {
        await new Promise(done => setTimeout(done, 650));
        if (ticket !== pickerEpoch) return;
        const result = await pickerRequest('status', { requestId: id });
        if (ticket !== pickerEpoch) return;
        if (result.state === 'pending') continue;
        if (result.state === 'launched') {
          pendingPick = null;
          closePicker();
          if (!slot && token) connect();
          return;
        }
        hint.textContent = result.state === 'cancelled' ? 'Launch cancelled on TV.' : 'Open Retro Station on the TV first.';
        return;
      }
      if (ticket === pickerEpoch) hint.textContent = 'TV did not confirm in time.';
    } catch (error) {
      if (ticket === pickerEpoch) hint.textContent = error.message;
    } finally {
      if (ticket === pickerEpoch) {
        pendingPick = null;
        controls.forEach(button => { button.disabled = button === $('padLaunchGame') ? !selectedPickerGame : false; });
      }
    }
  }

  $('padPick').addEventListener('click', async () => {
    if (pickerOpen() || !token) return;
    if (pickerMotionTimer) clearTimeout(pickerMotionTimer);
    const motionTicket = ++pickerMotionEpoch;
    pickerMotionTimer = window.setTimeout(() => {
      if (motionTicket === pickerMotionEpoch) { picker.classList.remove('is-opening'); pickerMotionTimer = 0; }
    }, 180);
    const ticket = ++pickerEpoch;
    picker.classList.remove('hidden', 'is-closing');
    picker.classList.add('is-opening');
    deck.classList.add('hidden');
    banner.classList.add('hidden');
    setSettingsOpen(false);
    clear();
    pickerSearch.value = '';
    selectedPickerGame = null;
    $('padSelectedGame').classList.add('hidden');
    $('padSelectedTitle').textContent = '';
    $('padLaunchGame').disabled = true;
    $('padPickerStatus').textContent = 'Loading Retro games…';
    $('padClosePicker').focus({ preventScroll: true });
    try {
      const data = await pickerRequest('list');
      if (ticket !== pickerEpoch) return;
      pickerGames = data.games.sort((a, b) => a.title.localeCompare(b.title));
      filteredGames = pickerGames;
      shown = 0;
      $('padPickerStatus').textContent = pickerGames.length ? 'Tap a game to play it on the TV.' : 'Add a game folder in Retro Station on the TV.';
      await appendGames(ticket);
    } catch (error) {
      if (ticket === pickerEpoch) $('padPickerStatus').textContent = error.message;
    }
  });
  $('padLaunchGame').addEventListener('click', () => launchFromPicker(selectedPickerGame, pickerEpoch));
  $('padClosePicker').addEventListener('click', () => closePicker(true));
  moreGames.addEventListener('click', () => appendGames(pickerEpoch));

  function lockLandscape(enable) {
    try {
      if (enable && screen.orientation && screen.orientation.lock) {
        screen.orientation.lock('landscape').catch(() => {});
      } else if (!enable && screen.orientation && screen.orientation.unlock) {
        screen.orientation.unlock();
      }
    } catch (ignore) {}
  }

  let enteredFullscreen = false;
  let lastOrientationKey = '';
  function syncRotatedLandscape() {
    const playing = panel.hasAttribute('data-play-mode');
    const portrait = window.innerHeight > window.innerWidth + 40;
    panel.toggleAttribute('data-rotated-landscape', playing && portrait);
    const ori = orientationKey();
    if (ori !== lastOrientationKey) {
      lastOrientationKey = ori;
      paint(true);
    }
    if (!editDrag) renderLayoutEdits();
    requestAnimationFrame(() => { if (!editDrag) renderLayoutEdits(); });
  }
  function setPlayMode(enabled) {
    if (enabled && !selected()) return;
    if (panel.hasAttribute('data-play-mode') === enabled) return;
    clear();
    setSettingsOpen(false);
    panel.toggleAttribute('data-play-mode', enabled);
    document.body.classList.toggle('gamepad-playing', enabled);
    if (enabled) {
      unlockTactileAudio();
      const fsTarget = document.documentElement || panel;
      const req = fsTarget.requestFullscreen
        ? fsTarget.requestFullscreen({ navigationUI: 'hide' }).catch(() => fsTarget.requestFullscreen())
        : (fsTarget.webkitRequestFullscreen ? Promise.resolve(fsTarget.webkitRequestFullscreen()) : Promise.reject());
      Promise.resolve(req)
        .then(() => { enteredFullscreen = true; lockLandscape(true); syncRotatedLandscape(); })
        .catch(() => { enteredFullscreen = false; lockLandscape(true); syncRotatedLandscape(); });
      syncRotatedLandscape();
    } else {
      enteredFullscreen = false;
      setEditMode(false);
      panel.removeAttribute('data-rotated-landscape');
      lockLandscape(false);
      const fsEl = document.fullscreenElement || document.webkitFullscreenElement;
      if (fsEl && document.exitFullscreen) document.exitFullscreen().catch(() => {});
      else if (fsEl && document.webkitExitFullscreen) document.webkitExitFullscreen();
      syncRotatedLandscape();
    }
    const target = enabled ? exitPlay : play;
    if (!target.disabled) target.focus({ preventScroll: true });
  }

  play.addEventListener('click', () => setPlayMode(true));
  exitPlay.addEventListener('click', () => setPlayMode(false));

  const triggerPause = () => {
    if (!token || !active) return;
    request('pause', {}).catch(() => {});
    vibrate(14);
  };
  if (pauseBtn) pauseBtn.addEventListener('click', triggerPause);
  if (playPauseBtn) playPauseBtn.addEventListener('click', triggerPause);
  const triggerQuickState = async saveState => {
    if (!token || !active || busy) return;
    vibrate(saveState ? 22 : 16);
    try {
      await request(saveState ? 'quicksave' : 'quickload', {});
      const msgText = saveState ? 'Quick saved Slot 1' : 'Quick loaded Slot 1';
      quickStatusText = msgText;
      quickStatusUntil = performance.now() + 2200;
      notice(msgText);
      const playStatus = $('padPlayStatus');
      if (playStatus) playStatus.textContent = msgText;
    } catch (error) {
      notice(error.message || 'Quick state unavailable');
    }
  };
  for (const b of quickSaveBtns) b.addEventListener('click', () => triggerQuickState(true));
  for (const b of quickLoadBtns) b.addEventListener('click', () => triggerQuickState(false));

  const onFullscreenChange = () => {
    const fsEl = document.fullscreenElement || document.webkitFullscreenElement;
    const fs = fsEl === panel || fsEl === document.documentElement;
    panel.toggleAttribute('data-fullscreen', fs);
    document.body.classList.toggle('gamepad-fullscreen', fs);
    if (!fs && enteredFullscreen && panel.hasAttribute('data-play-mode')) {
      enteredFullscreen = false;
      clear();
      setEditMode(false);
      lockLandscape(false);
      panel.removeAttribute('data-play-mode');
      panel.removeAttribute('data-rotated-landscape');
      document.body.classList.remove('gamepad-playing');
      if (!play.disabled) play.focus({ preventScroll: true });
    }
    syncRotatedLandscape();
  };
  document.addEventListener('fullscreenchange', onFullscreenChange);
  document.addEventListener('webkitfullscreenchange', onFullscreenChange);
  let rotateSyncTimer = 0;
  window.addEventListener('resize', () => {
    clearTimeout(rotateSyncTimer);
    rotateSyncTimer = setTimeout(syncRotatedLandscape, 60);
  });
  window.addEventListener('orientationchange', () => {
    clear();
    clearTimeout(rotateSyncTimer);
    rotateSyncTimer = setTimeout(syncRotatedLandscape, 140);
  });

  window.addEventListener('keydown', event => {
    if (event.key === 'Escape' && editMode) { event.preventDefault(); setEditMode(false); return; }
    if (event.key === 'Escape' && pickerOpen()) { event.preventDefault(); closePicker(true); return; }
    if (event.key === 'Escape' && !settingsEl.classList.contains('hidden')) { event.preventDefault(); setSettingsOpen(false); return; }
    if (event.key === 'Escape' && panel.hasAttribute('data-play-mode')) { event.preventDefault(); setPlayMode(false); }
  });

  function refreshRole() {
    for (const tab of document.querySelectorAll('[data-tab]')) {
      if (tab.dataset.tab !== 'gamepad') tab.classList.toggle('hidden', !!gamepadOnly);
      if (gamepadOnly) tab.setAttribute('aria-selected', String(tab.dataset.tab === 'gamepad'));
    }
    if (gamepadOnly) for (const view of document.querySelectorAll('[data-companion-view]')) {
      view.classList.toggle('hidden', view !== panel);
    }
  }
  window.retroCompanionScope = function () {
    refreshRole();
    if (!token) { disconnect(); allowSlotRecovery = true; return; }
    if ((gamepadOnly || selected()) && allowSlotRecovery && !retryJoin && !slot && !busy) {
      connect(true);
    }
  };
  for (const tab of document.querySelectorAll('[data-tab]')) tab.addEventListener('click', () => {
    if (!selected()) { setEditMode(false); setPlayMode(false); closePicker(); setSettingsOpen(false); clear(); return; }
    clear();
    if (token && allowSlotRecovery && !slot && !busy) connect(true);
  });

  window.addEventListener('blur', () => { focused = false; clear(); });
  window.addEventListener('focus', () => { focused = true; paint(); });
  window.addEventListener('online', () => {
    if (token && allowSlotRecovery && !slot && !busy) { retryDelay = 350; connect(true); }
  });
  window.addEventListener('offline', () => {
    lastErrorMsg = 'Wi-Fi disconnected on phone';
    updatePingDisplay(0, true);
    paint();
  });
  document.addEventListener('visibilitychange', () => { focused = !document.hidden; clear(); if (!document.hidden && slot) flush(true); });
  $('disconnect').addEventListener('click', () => {
    allowSlotRecovery = false;
    retryJoin = false;
    setPlayMode(false);
    closePicker();
    setSettingsOpen(false);
    ++epoch;
    inFlight = false;
    slot = 0;
    active = false;
    closePadSocket(0, true);
    clear();
    resetPending = false;
    paint();
  });
  window.addEventListener('pagehide', () => {
    closePadSocket(0, true);
    if (slot && token) fetch('/api/gamepad/leave', {
      method: 'POST', keepalive: true, headers: { Authorization: 'Bearer ' + token, 'Content-Type': 'application/json' }, body: '{}'
    }).catch(() => {});
    ++epoch;
    inFlight = false;
    slot = 0;
    clear();
  });

  setInterval(() => {
    if (!token && (slot || retryJoin)) disconnect();
    else if (slot && !document.hidden && selected()) flush(true);
    else if (retryJoin && !document.hidden && selected() && !inFlight && !busy && performance.now() >= retryAt) connect(true);
  }, 450);

  renderSettings();
  refreshRole();
})();
