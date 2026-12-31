/**
 * 26. personal_mic.js
 * =====================================================================
 * 𝗛𝗔𝗦𝗔𝗡 𝗠𝗜𝗖𝗞 PRO — High-Volume, Heavy-Beats, Crystal-HD 4-Box Mic
 * =====================================================================
 * GitHub Path: app/src/main/assets/voice/personal_mic.js
 * - Reuses 1 shared AudioContext per box (zero silence on Box 2/3/4)
 * - Heavy voice beats & bass punch (38Hz sub-cut + 135Hz lowshelf +9.5dB + 250Hz punch +4.5dB)
 * - High-volume dual compressor + warm soft saturator + hard peak limiter
 * - Does NOT double-wrap getUserMedia; boosts the unified 4-box HasanMickMicHub stream
 */
(() => {
  if (window.__HASAN_MIC_MAX_PRO_READY__) return;
  window.__HASAN_MIC_MAX_PRO_READY__ = true;
  window.__micMaxInjectorReady = true;

  const DEFAULTS = {
    enabled: true,
    micVolume: 115,
    masterBoost: 3.0,
    gainDb: 12,
    thresholdDb: -28,
    knee: 8,
    ratio: 10,
    attack: 0.003,
    release: 0.11,
    lowShelfDb: 9.5,
    punchDb: 4.5,
    presenceDb: 8.0,
    highShelfDb: 4.5,
    limiterDb: -0.6,
    drive: 0.28,
    loudness: 2.4,
    maxBoost: 12,
    clarity: 1.4,
    voiceFocus: 85,
    presenceFreq: 2750,
    clarityFreq: 2200,
    comp2Ratio: 12,
    outputGain: 1.75,
    peakTarget: -0.6,
    djWet: 0.0,
    djDelayMs: 120,
    djFeedback: 0.15
  };

  window.__HASAN_PERSONAL_MIC__ = DEFAULTS;

  const MSG_CFG = 'MIC_MAXIMIZER_CONFIG';
  const AUDIO_SEND_MAX_BITRATE = 128000;
  const state = {
    config: { ...DEFAULTS },
    pipelines: new Set(),
    trackMap: new WeakMap(),
    processedTracks: new WeakSet(),
    processedMeta: new WeakMap(),
    peerConnections: new Set()
  };

  const clamp = (value, min, max) => Math.min(max, Math.max(min, Number.isFinite(Number(value)) ? Number(value) : min));
  const dbToLinear = (db) => Math.pow(10, db / 20);

  function cfg(input = state.config) {
    const merged = { ...DEFAULTS, ...(input || {}) };
    merged.enabled = Boolean(merged.enabled);
    merged.micVolume = clamp(merged.micVolume, 0, 200);
    merged.maxBoost = 12;
    merged.masterBoost = clamp(merged.masterBoost, 0.5, 4.5);
    merged.loudness = clamp(merged.loudness, 0.5, 4.0);
    merged.clarity = clamp(merged.clarity, 0, 2.2);
    merged.voiceFocus = clamp(merged.voiceFocus, 0, 100);
    merged.presenceFreq = clamp(merged.presenceFreq, 1600, 5000);
    merged.clarityFreq = clamp(merged.clarityFreq, 1800, 4200);
    merged.comp2Ratio = clamp(merged.comp2Ratio, 1, 20);
    merged.outputGain = clamp(merged.outputGain, 0.5, 3.0);
    merged.peakTarget = clamp(merged.peakTarget, -2.0, -0.3);
    merged.gainDb = clamp(merged.gainDb, 0, 18);
    merged.drive = clamp(merged.drive, 0, 1.5);
    merged.djWet = clamp(merged.djWet, 0, 0.35);
    merged.djDelayMs = clamp(merged.djDelayMs, 40, 260);
    merged.djFeedback = clamp(merged.djFeedback, 0, 0.25);
    merged.thresholdDb = clamp(merged.thresholdDb, -100, 0);
    merged.knee = clamp(merged.knee, 0, 40);
    merged.ratio = clamp(merged.ratio, 1, 20);
    merged.attack = clamp(merged.attack, 0.0005, 1);
    merged.release = clamp(merged.release, 0.01, 1);
    merged.lowShelfDb = clamp(merged.lowShelfDb, -12, 16);
    merged.punchDb = clamp(merged.punchDb, -12, 14);
    merged.presenceDb = clamp(merged.presenceDb, -12, 16);
    merged.highShelfDb = clamp(merged.highShelfDb, -12, 14);
    merged.limiterDb = clamp(merged.limiterDb, -24, 0);
    return merged;
  }

  function makeSaturationCurve(amount = 0.28) {
    const k = Math.max(0.0001, amount * 45);
    const n = 2048;
    const curve = new Float32Array(n);
    for (let i = 0; i < n; i += 1) {
      const x = (i * 2) / n - 1;
      curve[i] = ((Math.PI + k) * x) / (Math.PI + k * Math.abs(x));
    }
    return curve;
  }

  function setParam(param, value, ctx) {
    if (!param) return;
    const safeValue = clamp(value, param.minValue ?? -Infinity, param.maxValue ?? Infinity);
    const now = ctx?.currentTime || 0;
    try {
      if (typeof param.cancelScheduledValues === 'function') param.cancelScheduledValues(now);
      if (typeof param.setTargetAtTime === 'function') param.setTargetAtTime(safeValue, now, 0.008);
      else param.value = safeValue;
    } catch (_) {
      try { param.value = safeValue; } catch (_) {}
    }
  }

  function getSharedContext() {
    const AC = window.AudioContext || window.webkitAudioContext;
    if (!AC) return null;
    if (!window.__HASAN_MICK_AUDIO_CTX__ || window.__HASAN_MICK_AUDIO_CTX__.state === 'closed') {
      try {
        window.__HASAN_MICK_AUDIO_CTX__ = new AC({ latencyHint: 'interactive' });
      } catch (_) {
        return null;
      }
    }
    const ctx = window.__HASAN_MICK_AUDIO_CTX__;
    if (ctx.state === 'suspended' && typeof ctx.resume === 'function') {
      ctx.resume().catch(() => {});
    }
    return ctx;
  }

  function syncCoreBeats() {
    try {
      const c = cfg(state.config);
      if (window.__HASAN_MICK_BEATS__ && typeof window.__HASAN_MICK_BEATS__.setBassDb === 'function') {
        window.__HASAN_MICK_BEATS__.setBassDb(c.lowShelfDb);
      }
    } catch (_) {}
  }

  function applyPipeline(pipeline, inputConfig = state.config) {
    const raw = cfg(inputConfig);
    const c = raw.enabled ? raw : {
      ...raw,
      lowShelfDb: 0,
      punchDb: 0,
      presenceDb: 0,
      highShelfDb: 0,
      thresholdDb: -6,
      knee: 0,
      ratio: 1,
      loudness: 1,
      gainDb: 0,
      drive: 0,
      masterBoost: 1,
      outputGain: 1
    };
    const { ctx, nodes } = pipeline;
    setParam(nodes.inputGain.gain, c.micVolume / 100, ctx);
    setParam(nodes.low.gain, c.lowShelfDb, ctx);
    setParam(nodes.punch.gain, c.punchDb, ctx);
    nodes.pres.frequency.value = c.presenceFreq;
    nodes.clarityBand.frequency.value = c.clarityFreq;
    setParam(nodes.pres.gain, c.presenceDb + (c.clarity * 1.8) + (c.voiceFocus * 0.02), ctx);
    setParam(nodes.clarityBand.gain, c.clarity * 1.8, ctx);
    setParam(nodes.high.gain, c.highShelfDb, ctx);
    setParam(nodes.comp1.threshold, c.thresholdDb, ctx);
    setParam(nodes.comp1.knee, c.knee, ctx);
    setParam(nodes.comp1.ratio, c.ratio, ctx);
    setParam(nodes.comp1.attack, c.attack, ctx);
    setParam(nodes.comp1.release, c.release, ctx);
    setParam(nodes.comp2.ratio, c.comp2Ratio, ctx);
    setParam(nodes.output.gain, c.outputGain, ctx);
    setParam(nodes.djWet.gain, c.djWet, ctx);
    setParam(nodes.djFeedback.gain, c.djFeedback, ctx);
    nodes.djDelay.delayTime.value = c.djDelayMs / 1000;
    setParam(nodes.loudness.gain, c.loudness, ctx);
    setParam(nodes.gain.gain, Math.min(11.0, dbToLinear(c.gainDb) * (c.masterBoost * 0.65)), ctx);
    nodes.saturator.curve = makeSaturationCurve(c.drive);
    setParam(nodes.limiter.threshold, c.peakTarget, ctx);
  }

  function updateAllPipelines(inputConfig = state.config) {
    for (const pipeline of state.pipelines) applyPipeline(pipeline, inputConfig);
    syncCoreBeats();
  }

  function resumeAllPipelines() {
    const ctx = window.__HASAN_MICK_AUDIO_CTX__;
    if (ctx && ctx.state === 'suspended') ctx.resume().catch(() => {});
  }

  function buildTrack(track, inputConfig) {
    const ctx = getSharedContext();
    if (!ctx || !track || track.kind !== 'audio') return track;

    const source = ctx.createMediaStreamSource(new MediaStream([track]));
    const inputGain = ctx.createGain();

    // Sub-38Hz rumble cut keeps full heavy kick & voice bass beats alive
    const hp = ctx.createBiquadFilter();
    hp.type = 'highpass';
    hp.frequency.value = 38;
    hp.Q.value = 0.7;

    const low = ctx.createBiquadFilter();
    low.type = 'lowshelf';
    low.frequency.value = 135;

    const punch = ctx.createBiquadFilter();
    punch.type = 'peaking';
    punch.frequency.value = 250;
    punch.Q.value = 1.0;

    const pres = ctx.createBiquadFilter();
    pres.type = 'peaking';
    pres.frequency.value = 2750;
    pres.Q.value = 1.0;

    const clarityBand = ctx.createBiquadFilter();
    clarityBand.type = 'peaking';
    clarityBand.frequency.value = 2200;
    clarityBand.Q.value = 0.95;

    const high = ctx.createBiquadFilter();
    high.type = 'highshelf';
    high.frequency.value = 6500;

    const comp1 = ctx.createDynamicsCompressor();
    const comp2 = ctx.createDynamicsCompressor();
    comp2.threshold.value = -12;
    comp2.knee.value = 4;
    comp2.ratio.value = 12;
    comp2.attack.value = 0.0015;
    comp2.release.value = 0.06;

    const loudness = ctx.createGain();
    const gain = ctx.createGain();
    const output = ctx.createGain();
    const djDelay = ctx.createDelay(0.5);
    const djWet = ctx.createGain();
    const djFeedback = ctx.createGain();

    const saturator = ctx.createWaveShaper();
    saturator.oversample = '2x';

    const limiter = ctx.createDynamicsCompressor();
    limiter.knee.value = 0;
    limiter.ratio.value = 20;
    limiter.attack.value = 0.0003;
    limiter.release.value = 0.015;

    const dst = ctx.createMediaStreamDestination();
    source.connect(inputGain);
    inputGain.connect(hp);
    hp.connect(low);
    low.connect(punch);
    punch.connect(pres);
    pres.connect(clarityBand);
    clarityBand.connect(high);
    high.connect(comp1);
    comp1.connect(comp2);
    comp2.connect(loudness);
    loudness.connect(gain);
    gain.connect(saturator);
    saturator.connect(output);
    saturator.connect(djDelay);
    djDelay.connect(djWet);
    djWet.connect(output);
    djDelay.connect(djFeedback);
    djFeedback.connect(djDelay);
    output.connect(limiter);
    limiter.connect(dst);

    const analyser = ctx.createAnalyser();
    analyser.fftSize = 256;
    limiter.connect(analyser);
    const meterData = new Uint8Array(analyser.fftSize);
    const meterTimer = setInterval(() => {
      if (ctx.state === 'closed') return;
      try {
        analyser.getByteTimeDomainData(meterData);
        let sum = 0;
        for (let i = 0; i < meterData.length; i++) {
          const d = (meterData[i] - 128) / 128;
          sum += d * d;
        }
        const level = Math.min(1, Math.sqrt(sum / meterData.length) * 3.0);
        if (window.__HASAN_MICK_BEATS__) window.__HASAN_MICK_BEATS__.level = level;
        window.postMessage({ type: 'MUSA_AUDIO_METER', level }, '*');
      } catch (_) {}
    }, 110);

    const pipeline = {
      ctx,
      nodes: { inputGain, low, punch, pres, clarityBand, high, comp1, comp2, loudness, gain, output, djDelay, djWet, djFeedback, saturator, limiter },
      meterTimer
    };
    applyPipeline(pipeline, inputConfig);
    state.pipelines.add(pipeline);

    const processedTrack = dst.stream.getAudioTracks()[0] || track;
    if (processedTrack !== track) {
      state.processedTracks.add(processedTrack);
      state.processedMeta.set(processedTrack, { source: track, pipeline });
      state.trackMap.set(track, processedTrack);
      track.addEventListener('ended', () => {
        state.pipelines.delete(pipeline);
        try { clearInterval(meterTimer); } catch (_) {}
        try { processedTrack.stop(); } catch (_) {}
      }, { once: true });
    }
    return processedTrack;
  }

  function processAudioTrack(track) {
    if (!track || track.kind !== 'audio') return track;
    if (!cfg().enabled) return track;
    if (state.processedTracks.has(track)) return track;
    const existing = state.trackMap.get(track);
    if (existing && existing.readyState !== 'ended') return existing;
    try {
      return buildTrack(track, state.config);
    } catch (_) {
      return track;
    }
  }

  function tuneAudioSender(sender) {
    if (!sender || typeof sender.getParameters !== 'function' || typeof sender.setParameters !== 'function') return;
    try {
      const params = sender.getParameters() || {};
      const encodings = Array.isArray(params.encodings) && params.encodings.length ? params.encodings : [{}];
      params.encodings = encodings.map((encoding) => ({
        ...encoding,
        active: encoding.active !== false,
        dtx: false,
        maxBitrate: Math.max(Number(encoding.maxBitrate) || 0, AUDIO_SEND_MAX_BITRATE),
        networkPriority: 'high',
        priority: 'high'
      }));
      sender.setParameters(params).catch(() => {});
    } catch (_) {}
  }

  function processedStreamFor(originalStream, rawTrack, processedTrack) {
    if (!originalStream || typeof originalStream.getTracks !== 'function') return new MediaStream([processedTrack]);
    return new MediaStream(originalStream.getTracks().map((t) => (t === rawTrack ? processedTrack : t)));
  }

  function patchPeerConnectionPaths() {
    const PC = window.RTCPeerConnection || window.webkitRTCPeerConnection;
    if (PC?.prototype && !PC.prototype.__micMaxPcPatched) {
      const originalAddTrack = PC.prototype.addTrack;
      if (typeof originalAddTrack === 'function') {
        PC.prototype.addTrack = function addTrack(track, ...streams) {
          state.peerConnections.add(this);
          if (cfg().enabled && track?.kind === 'audio') {
            const processedTrack = processAudioTrack(track);
            const patchedStreams = streams.length
              ? streams.map((s) => processedStreamFor(s, track, processedTrack))
              : [new MediaStream([processedTrack])];
            const sender = originalAddTrack.call(this, processedTrack, ...patchedStreams);
            tuneAudioSender(sender);
            return sender;
          }
          return originalAddTrack.call(this, track, ...streams);
        };
      }

      const originalAddTransceiver = PC.prototype.addTransceiver;
      if (typeof originalAddTransceiver === 'function') {
        PC.prototype.addTransceiver = function addTransceiver(trackOrKind, init = undefined) {
          state.peerConnections.add(this);
          if (cfg().enabled && trackOrKind?.kind === 'audio') {
            const processedTrack = processAudioTrack(trackOrKind);
            const patchedInit = init?.streams
              ? { ...init, streams: init.streams.map((s) => processedStreamFor(s, trackOrKind, processedTrack)) }
              : init;
            const transceiver = originalAddTransceiver.call(this, processedTrack, patchedInit);
            tuneAudioSender(transceiver?.sender);
            return transceiver;
          }
          return originalAddTransceiver.call(this, trackOrKind, init);
        };
      }
      PC.prototype.__micMaxPcPatched = true;
    }

    const Sender = window.RTCRtpSender;
    if (Sender?.prototype && !Sender.prototype.__micMaxSenderPatched) {
      const originalReplaceTrack = Sender.prototype.replaceTrack;
      if (typeof originalReplaceTrack === 'function') {
        Sender.prototype.replaceTrack = function replaceTrack(track) {
          const nextTrack = cfg().enabled && track?.kind === 'audio' ? processAudioTrack(track) : track;
          const result = originalReplaceTrack.call(this, nextTrack);
          if (nextTrack?.kind === 'audio') {
            Promise.resolve(result).then(() => tuneAudioSender(this)).catch(() => {});
          }
          return result;
        };
      }
      Sender.prototype.__micMaxSenderPatched = true;
    }
  }

  patchPeerConnectionPaths();
  syncCoreBeats();

  window.addEventListener('message', (event) => {
    if (event.source !== window || !event.data) return;
    if (event.data.type === 'ABIR_MIC_CONFIG' || event.data.type === MSG_CFG) {
      state.config = cfg({ ...state.config, ...(event.data.payload || {}) });
      updateAllPipelines(state.config);
      resumeAllPipelines();
    }
  });

  ['focus', 'pageshow', 'online', 'pointerdown', 'touchstart'].forEach((type) => {
    window.addEventListener(type, resumeAllPipelines, { passive: true });
  });
  setInterval(() => {
    resumeAllPipelines();
    syncCoreBeats();
  }, 2000);
  window.postMessage({ type: 'MIC_MAXIMIZER_READY' }, '*');
})();
