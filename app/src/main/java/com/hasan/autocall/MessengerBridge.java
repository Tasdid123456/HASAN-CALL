package com.hasan.autocall;

import android.os.Handler;
import android.os.Looper;
import android.webkit.WebView;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 11. MessengerBridge.java
 * Synchronizes ALL CALL, CALL END, Speaker On/Off, and live 𝗛𝗔𝗦𝗔𝗡 𝗠𝗜𝗖𝗞 gain across all 4 boxes
 * with staggered multi-step retry so Messenger's 2-step call join & leave flows succeed in ALL 4 boxes.
 */
public class MessengerBridge {

    private static final long[] JOIN_RETRY_DELAYS_MS = new long[]{0L, 650L, 1450L, 2400L, 3500L};
    private static final long[] END_RETRY_DELAYS_MS = new long[]{0L, 450L, 1050L, 1800L};

    private final WebView[] webViews;
    private final HasanMickInjector injector;
    private final HasanMickBoostEngine audioEngine;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final AtomicInteger actionToken = new AtomicInteger(0);

    public MessengerBridge(WebView[] webViews, HasanMickInjector injector, HasanMickBoostEngine audioEngine) {
        this.webViews = webViews;
        this.injector = injector;
        this.audioEngine = audioEngine;
    }

    private void wakeBox(WebView wv, int boxNumber) {
        if (wv == null) return;
        try {
            wv.onResume();
            wv.resumeTimers();
            injector.injectHasanMick(wv, boxNumber);
        } catch (Throwable ignored) {}
    }

    public void joinAllBoxes() {
        final int token = actionToken.incrementAndGet();
        audioEngine.enableHighLoudnessCommunicationMode();
        final String js = injector.getJoinCallJs();
        final boolean[] boxDone = new boolean[webViews.length];

        for (int i = 0; i < webViews.length; i++) {
            wakeBox(webViews[i], i + 1);
        }

        for (final long delay : JOIN_RETRY_DELAYS_MS) {
            handler.postDelayed(() -> {
                if (actionToken.get() != token) return;
                audioEngine.enableHighLoudnessCommunicationMode();
                for (int i = 0; i < webViews.length; i++) {
                    final int idx = i;
                    if (boxDone[idx]) continue;
                    WebView wv = webViews[idx];
                    if (wv == null) continue;
                    try {
                        wv.evaluateJavascript(js, value -> {
                            if (value != null && (value.contains("JOINED_CONFIRM") || value.contains("ALREADY_IN_CALL"))) {
                                boxDone[idx] = true;
                            }
                        });
                    } catch (Throwable ignored) {}
                }
            }, delay);
        }
    }

    public void endAllBoxes() {
        final int token = actionToken.incrementAndGet();
        final String js = injector.getEndCallJs();
        final boolean[] boxEnded = new boolean[webViews.length];

        for (final long delay : END_RETRY_DELAYS_MS) {
            handler.postDelayed(() -> {
                if (actionToken.get() != token) return;
                for (int i = 0; i < webViews.length; i++) {
                    final int idx = i;
                    if (boxEnded[idx] && delay > 500L) continue;
                    WebView wv = webViews[idx];
                    if (wv == null) continue;
                    try {
                        wv.evaluateJavascript(js, value -> {
                            if (value != null && value.contains("ENDED:")) {
                                boxEnded[idx] = true;
                            }
                        });
                    } catch (Throwable ignored) {}
                }
            }, delay);
        }
    }

    public void setGlobalMickGain(float gain) {
        String js = injector.getSetMickGainJs(gain);
        for (WebView wv : webViews) {
            if (wv != null) wv.evaluateJavascript(js, null);
        }
    }

    public void joinSingleBox(int index) {
        if (index < 0 || index >= webViews.length || webViews[index] == null) return;
        final int token = actionToken.incrementAndGet();
        final WebView wv = webViews[index];
        final String js = injector.getJoinCallJs();
        final boolean[] done = new boolean[]{false};
        wakeBox(wv, index + 1);
        for (final long delay : JOIN_RETRY_DELAYS_MS) {
            handler.postDelayed(() -> {
                if (actionToken.get() != token || done[0]) return;
                try {
                    wv.evaluateJavascript(js, value -> {
                        if (value != null && (value.contains("JOINED_CONFIRM") || value.contains("ALREADY_IN_CALL"))) {
                            done[0] = true;
                        }
                    });
                } catch (Throwable ignored) {}
            }, delay);
        }
    }

    public void endSingleBox(int index) {
        if (index < 0 || index >= webViews.length || webViews[index] == null) return;
        final int token = actionToken.incrementAndGet();
        final WebView wv = webViews[index];
        final String js = injector.getEndCallJs();
        for (final long delay : END_RETRY_DELAYS_MS) {
            handler.postDelayed(() -> {
                if (actionToken.get() != token) return;
                try {
                    wv.evaluateJavascript(js, null);
                } catch (Throwable ignored) {}
            }, delay);
        }
    }

    public void setBoxSpeaker(int index, boolean speakerOn) {
        if (index < 0 || index >= webViews.length || webViews[index] == null) return;
        webViews[index].evaluateJavascript(injector.getSpeakerToggleJs(speakerOn), null);
    }
}
