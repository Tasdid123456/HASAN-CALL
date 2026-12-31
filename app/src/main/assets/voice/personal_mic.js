/**
 * 26. personal_mic.js
 * =====================================================================
 * আপনার পার্সোনাল মাইক / বিটস ফাইল (GitHub Auto-Load Slot)
 * =====================================================================
 * এই ফাইলটি GitHub-এ:
 *   app/src/main/assets/voice/personal_mic.js
 *
 * ব্যবহার করার নিয়ম:
 * 1) আপনি চাইলে এই ফাইলের নিচের কোড মুছে আপনার নিজের পার্সোনাল মাইক JS কোড
 *    বসিয়ে Commit করতে পারেন — 4টি বক্সেই 100% অটোমেটিক লোড ও কাজ করবে!
 * 2) চাইলে এই ফোল্ডারে (app/src/main/assets/voice/) নতুন যেকোনো .js ফাইল
 *    আপলোড করতে পারেন — HasanMickInjector.java সেগুলোও অটোমেটিক চালাবে।
 *
 * বিল্ট-ইন হুক (ইচ্ছা হলে ব্যবহার করুন):
 *   - window.__HASAN_MICK_CONFIG__       (গ্লোবাল গেইন/EQ সেটিংস)
 *   - window.__HASAN_MICK_ACTIVE_NODES__ (live preamp, bassBeat, body, presence, air)
 *   - window.__HASAN_MICK_SHARED_INPUT__ (4 বক্সের একক HD মাইক ইনপুট নোড)
 *   - window.__HASAN_MICK_BEATS__        (.level এবং .setBassDb(db))
 */
(function () {
  if (window.__HASAN_PERSONAL_MIC_LOADED__) return;
  window.__HASAN_PERSONAL_MIC_LOADED__ = true;

  var PERSONAL_MIC_CONFIG = {
    enabled: true,
    extraBassDb: 6.0,
    extraPresenceDb: 4.5,
    extraGainBoost: 1.15
  };

  window.__HASAN_PERSONAL_MIC__ = PERSONAL_MIC_CONFIG;

  function applyPersonalTuning() {
    if (!PERSONAL_MIC_CONFIG.enabled) return;
    try {
      if (window.__HASAN_MICK_BEATS__ && typeof window.__HASAN_MICK_BEATS__.setBassDb === 'function') {
        window.__HASAN_MICK_BEATS__.setBassDb(PERSONAL_MIC_CONFIG.extraBassDb);
      }
      var nodes = window.__HASAN_MICK_ACTIVE_NODES__;
      if (nodes) {
        if (nodes.presence) {
          nodes.presence.gain.value = Math.max(nodes.presence.gain.value || 0, PERSONAL_MIC_CONFIG.extraPresenceDb);
        }
        if (nodes.preamp) {
          var baseGain = (window.__HASAN_MICK_CONFIG__ && window.__HASAN_MICK_CONFIG__.preampGain) || 1.0;
          if (baseGain > 0 && nodes.preamp.gain.value < baseGain * PERSONAL_MIC_CONFIG.extraGainBoost) {
            nodes.preamp.gain.value = Math.min(12.0, baseGain * PERSONAL_MIC_CONFIG.extraGainBoost);
          }
        }
      }
    } catch (e) {}
  }

  applyPersonalTuning();
  setInterval(applyPersonalTuning, 2500);
})();
