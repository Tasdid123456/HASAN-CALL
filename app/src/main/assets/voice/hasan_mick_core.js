/**
 * 12. hasan_mick_core.js
 * 𝗛𝗔𝗦𝗔𝗡 𝗠𝗜𝗖𝗞 — Core Voice & Beats Engine (Always-On Android WebView Engine)
 * Applies warm bass/beats punch EQ, vocal presence boost, high-gain preamp,
 * soft limiting, background AudioContext keep-alive, and 4-box identical voice sync.
 */
(function () {
  if (window.__HASAN_MICK_CORE_INSTALLED__) return;
  window.__HASAN_MICK_CORE_INSTALLED__ = true;

  var CONFIG = {
    engineName: '𝗛𝗔𝗦𝗔𝗡 𝗠𝗜𝗖𝗞',
    enabled: true,
    preampGain: 6.00,
    lowCutHz: Math.min(55, 95),
    bassBeatDb: 5.5,
    bodyBoostDb: 2.5,
    presenceBoostDb: 9.0,
    airBoostDb: 2.5,
    compressorThresholdDb: -18.0,
    limiterCeilingDb: -0.8,
    alwaysOnInCall: true
  };

  window.__HASAN_MICK_CONFIG__ = CONFIG;
  window.__HASAN_MICK_BEATS__ = {
    level: 0,
    bassDb: CONFIG.bassBeatDb,
    setBassDb: function (db) {
      var v = Math.max(-6, Math.min(14, Number(db) || 0));
      CONFIG.bassBeatDb = v;
      window.__HASAN_MICK_BEATS__.bassDb = v;
      if (window.__HASAN_MICK_ACTIVE_NODES__ && window.__HASAN_MICK_ACTIVE_NODES__.bassBeat) {
        window.__HASAN_MICK_ACTIVE_NODES__.bassBeat.gain.value = v;
      }
      if (window.__HASAN_MICK_SHARED_BASS__) {
        window.__HASAN_MICK_SHARED_BASS__.gain.value = v;
      }
    },
    setEnabled: function (on) {
      CONFIG.enabled = !!on;
    }
  };

  function createToneChain(ctx, sourceNode, initialGain) {
    var lowCut = ctx.createBiquadFilter();
    lowCut.type = 'highpass';
    lowCut.frequency.value = Math.min(55, CONFIG.lowCutHz);

    var bassBeat = ctx.createBiquadFilter();
    bassBeat.type = 'lowshelf';
    bassBeat.frequency.value = 125;
    bassBeat.gain.value = CONFIG.bassBeatDb;

    var body = ctx.createBiquadFilter();
    body.type = 'peaking';
    body.frequency.value = 280;
    body.Q.value = 0.9;
    body.gain.value = CONFIG.bodyBoostDb;

    var presence = ctx.createBiquadFilter();
    presence.type = 'peaking';
    presence.frequency.value = 2600;
    presence.Q.value = 1.1;
    presence.gain.value = Math.min(9, CONFIG.presenceBoostDb);

    var air = ctx.createBiquadFilter();
    air.type = 'highshelf';
    air.frequency.value = 6800;
    air.gain.value = CONFIG.airBoostDb;

    var preamp = ctx.createGain();
    preamp.gain.value = initialGain;

    var compressor = ctx.createDynamicsCompressor();
    compressor.threshold.value = CONFIG.compressorThresholdDb;
    compressor.knee.value = 12;
    compressor.ratio.value = 7;
    compressor.attack.value = 0.003;
    compressor.release.value = 0.13;

    var limiter = ctx.createDynamicsCompressor();
    limiter.threshold.value = CONFIG.limiterCeilingDb;
    limiter.knee.value = 0;
    limiter.ratio.value = 20;
    limiter.attack.value = 0.001;
    limiter.release.value = 0.05;

    sourceNode.connect(lowCut);
    lowCut.connect(bassBeat);
    bassBeat.connect(body);
    body.connect(presence);
    presence.connect(air);
    air.connect(preamp);
    preamp.connect(compressor);
    compressor.connect(limiter);

    return {
      out: limiter,
      lowCut: lowCut,
      bassBeat: bassBeat,
      body: body,
      presence: presence,
      air: air,
      preamp: preamp,
      compressor: compressor,
      limiter: limiter,
      ctx: ctx
    };
  }

  function keepContextAlive(ctx) {
    try {
      if (ctx.__hasanKeepAliveStarted) return;
      ctx.__hasanKeepAliveStarted = true;
      var osc = ctx.createOscillator();
      var silent = ctx.createGain();
      osc.frequency.value = 40;
      silent.gain.value = 0.00001;
      osc.connect(silent);
      silent.connect(ctx.destination);
      osc.start(0);
    } catch (e) {}
  }

  function getSharedAudioContext() {
    var AudioCtx = window.AudioContext || window.webkitAudioContext;
    if (!window.__HASAN_MICK_AUDIO_CTX__ || window.__HASAN_MICK_AUDIO_CTX__.state === 'closed') {
      window.__HASAN_MICK_AUDIO_CTX__ = new AudioCtx({ latencyHint: 'interactive' });
    }
    var ctx = window.__HASAN_MICK_AUDIO_CTX__;
    if (ctx.state === 'suspended') {
      ctx.resume().catch(function () {});
    }
    keepContextAlive(ctx);
    return ctx;
  }

  // Keep AudioContext awake even when the app is minimized or switching between 4 boxes
  if (!window.__HASAN_MICK_RESUME_TIMER__) {
    window.__HASAN_MICK_RESUME_TIMER__ = setInterval(function () {
      try {
        var ctx = window.__HASAN_MICK_AUDIO_CTX__;
        if (ctx && ctx.state === 'suspended') ctx.resume().catch(function () {});
      } catch (e) {}
    }, 2200);
  }

  if (navigator.mediaDevices && typeof navigator.mediaDevices.getUserMedia === 'function') {
    var originalGetUserMedia = navigator.mediaDevices.getUserMedia.bind(navigator.mediaDevices);

    // Shared 4-Box HD PCM Broadcast Receiver (fed simultaneously by HasanMickMicHub.java)
    var sharedDest = null;
    var sharedNextTime = 0;

    function ensureSharedBroadcastDest() {
      var ctx = getSharedAudioContext();
      if (!sharedDest) {
        var inputGain = ctx.createGain();
        inputGain.gain.value = 1.05;
        var chain = createToneChain(ctx, inputGain, 1.0);
        sharedDest = ctx.createMediaStreamDestination();
        chain.out.connect(sharedDest);
        window.__HASAN_MICK_SHARED_INPUT__ = inputGain;
        window.__HASAN_MICK_SHARED_BASS__ = chain.bassBeat;
        window.__HASAN_MICK_ACTIVE_NODES__ = chain;
      }
      return { ctx: ctx, dest: sharedDest, input: window.__HASAN_MICK_SHARED_INPUT__ };
    }

    window.__HASAN_MICK_FEED_PCM__ = function (base64Pcm, sampleRate, beatLevel) {
      if (!CONFIG.enabled || !base64Pcm) return;
      try {
        var hub = ensureSharedBroadcastDest();
        var ctx = hub.ctx;
        if (ctx.state === 'suspended') ctx.resume().catch(function () {});

        var bin = atob(base64Pcm);
        var len = bin.length >> 1;
        if (len <= 0) return;

        var buf = ctx.createBuffer(1, len, sampleRate || 24000);
        var ch = buf.getChannelData(0);
        for (var i = 0; i < len; i++) {
          var lo = bin.charCodeAt(i * 2);
          var hi = bin.charCodeAt(i * 2 + 1);
          var sample = (hi << 8) | lo;
          if (sample >= 0x8000) sample -= 0x10000;
          ch[i] = sample / 32768.0;
        }

        var src = ctx.createBufferSource();
        src.buffer = buf;
        src.connect(hub.input);

        var now = ctx.currentTime;
        if (sharedNextTime < now - 0.01 || sharedNextTime - now > 0.30) {
          sharedNextTime = now + 0.08;
        }
        src.start(sharedNextTime);
        sharedNextTime += buf.duration;
        window.__HASAN_MICK_SHARED_MIC_ACTIVE__ = true;
        if (typeof beatLevel === 'number') {
          window.__HASAN_MICK_BEATS__.level = beatLevel;
        }
      } catch (e) {}
    };

    navigator.mediaDevices.getUserMedia = function (constraints) {
      // Unified native 4-box HD mic hub so all 4 boxes send identical boosted voice + beats
      if (
        CONFIG.enabled &&
        constraints &&
        constraints.audio &&
        window.HasanMickNative &&
        typeof window.HasanMickNative.requestSharedMic === 'function'
      ) {
        try {
          var started = window.HasanMickNative.requestSharedMic();
          if (started) {
            var hub = ensureSharedBroadcastDest();
            var sharedTracks = hub.dest.stream.getAudioTracks().filter(function (t) {
              return !t.readyState || t.readyState === 'live';
            });
            if (sharedTracks && sharedTracks.length > 0) {
              var out = new MediaStream();
              sharedTracks.forEach(function (t) { out.addTrack(t.clone ? t.clone() : t); });
              if (constraints.video) {
                return originalGetUserMedia({ video: constraints.video, audio: false })
                  .then(function (vStream) {
                    vStream.getVideoTracks().forEach(function (vt) { out.addTrack(vt); });
                    return out;
                  })
                  .catch(function () { return out; });
              }
              return Promise.resolve(out);
            }
          }
        } catch (hubErr) {}
      }

      return originalGetUserMedia(constraints).then(function (rawStream) {
        if (!CONFIG.enabled || !constraints || !constraints.audio) return rawStream;
        try {
          var ctx = getSharedAudioContext();
          var source = ctx.createMediaStreamSource(rawStream);
          var chain = createToneChain(ctx, source, CONFIG.preampGain);
          var dest = ctx.createMediaStreamDestination();
          chain.out.connect(dest);

          var audioTracks = dest.stream.getAudioTracks();
          if (!audioTracks || audioTracks.length === 0) return rawStream;

          var outputStream = new MediaStream();
          audioTracks.forEach(function (t) { outputStream.addTrack(t); });
          rawStream.getVideoTracks().forEach(function (t) { outputStream.addTrack(t); });

          window.__HASAN_MICK_ACTIVE_NODES__ = chain;
          if (window.HasanMickNative && window.HasanMickNative.onCallDetected) {
            window.HasanMickNative.onCallDetected(true);
          }
          return outputStream;
        } catch (err) {
          return rawStream;
        }
      });
    };
  }
})();
