package com.hasan.autocall;

import android.os.Handler;
import android.os.Looper;
import android.webkit.WebView;
import android.widget.Toast;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 11. MessengerBridge.java
 * Synchronizes ALL CALL, CALL END, Speaker On/Off, and live 𝗛𝗔𝗦𝗔𝗡 𝗠𝗜𝗖𝗞 gain across all 4 boxes
 * with focus-cycled staggered multi-step retry so Messenger's 2-step call join & leave flows succeed in ALL 4 boxes.
 */
public class MessengerBridge {

    private static final long[] JOIN_RETRY_DELAYS_MS = new long[]{0L, 650L, 1450L, 2500L, 3800L, 5200L};
    private static final long[] END_RETRY_DELAYS_MS = new long[]{0L, 500L, 1150L, 2000L};
    private static final long BOX_FOCUS_STAGGER_MS = 90L;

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
            wv.evaluateJavascript("(function(){return !!window.__HASAN_MICK_CORE_INSTALLED__;})()", res -> {
                if (res == null || !res.contains("true")) {
                    try {
                        injector.injectHasanMick(wv, boxNumber);
                    } catch (Throwable ignored) {}
                }
            });
        } catch (Throwable ignored) {}
    }

    private void showStatusToast(String prefix, String[] states) {
        WebView any = null;
        for (WebView wv : webViews) {
            if (wv != null) {
                any = wv;
                break;
            }
        }
        if (any == null) return;
        StringBuilder sb = new StringBuilder(prefix).append(" ");
        for (int i = 0; i < states.length; i++) {
            if (i > 0) sb.append(" ");
            sb.append("ID").append(i + 1).append(":").append(states[i] != null ? states[i] : "WAIT");
        }
        try {
            Toast.makeText(any.getContext(), sb.toString(), Toast.LENGTH_LONG).show();
        } catch (Throwable ignored) {}
    }

    public void joinAllBoxes() {
        final int token = actionToken.incrementAndGet();
        audioEngine.enableHighLoudnessCommunicationMode();
        final String js = injector.getJoinCallJs();
        final boolean[] boxDone = new boolean[webViews.length];
        final String[] boxStatus = new String[webViews.length];
        final boolean[] toastShown = new boolean[]{false};

        for (int i = 0; i < webViews.length; i++) {
            boxStatus[i] = webViews[i] == null ? "OFF" : "WAIT";
            wakeBox(webViews[i], i + 1);
        }

        for (final long delay : JOIN_RETRY_DELAYS_MS) {
            for (int i = 0; i < webViews.length; i++) {
                final int idx = i;
                handler.postDelayed(() -> {
                    if (actionToken.get() != token || boxDone[idx]) return;
                    WebView wv = webViews[idx];
                    if (wv == null) return;
                    try {
                        wv.onResume();
                        wv.resumeTimers();
                        wv.requestFocus();
                        audioEngine.enableHighLoudnessCommunicationMode();
                        wv.evaluateJavascript(js, value -> {
                            if (actionToken.get() != token) return;
                            if (value != null && (value.contains("JOINED_CONFIRM") || value.contains("ALREADY_IN_CALL"))) {
                                boxDone[idx] = true;
                                boxStatus[idx] = "OK";
                            } else if (value != null && value.contains("JOINED_START")) {
                                boxStatus[idx] = "RING";
                            } else if (!boxDone[idx]) {
                                boxStatus[idx] = "NO_BTN";
                            }
                            boolean allDone = true;
                            for (int b = 0; b < boxDone.length; b++) {
                                if (webViews[b] != null && !boxDone[b]) {
                                    allDone = false;
                                    break;
                                }
                            }
                            if (allDone && !toastShown[0]) {
                                toastShown[0] = true;
                                showStatusToast("ALL CALL:", boxStatus);
                            }
                        });
                    } catch (Throwable ignored) {}
                }, delay + (idx * BOX_FOCUS_STAGGER_MS));
            }
        }

        long finalDelay = JOIN_RETRY_DELAYS_MS[JOIN_RETRY_DELAYS_MS.length - 1] + (webViews.length * BOX_FOCUS_STAGGER_MS) + 600L;
        handler.postDelayed(() -> {
            if (actionToken.get() != token || toastShown[0]) return;
            toastShown[0] = true;
            showStatusToast("ALL CALL:", boxStatus);
        }, finalDelay);
    }

    public void endAllBoxes() {
        final int token = actionToken.incrementAndGet();
        final String js = injector.getEndCallJs();
        final boolean[] boxEnded = new boolean[webViews.length];

        for (final long delay : END_RETRY_DELAYS_MS) {
            for (int i = 0; i < webViews.length; i++) {
                final int idx = i;
                handler.postDelayed(() -> {
                    if (actionToken.get() != token) return;
                    if (boxEnded[idx] && delay > 500L) return;
                    WebView wv = webViews[idx];
                    if (wv == null) return;
                    try {
                        wv.onResume();
                        wv.resumeTimers();
                        wv.requestFocus();
                        wv.evaluateJavascript(js, value -> {
                            if (value != null && value.contains("ENDED:")) {
                                boxEnded[idx] = true;
                            }
                        });
                    } catch (Throwable ignored) {}
                }, delay + (idx * BOX_FOCUS_STAGGER_MS));
            }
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
                    wv.onResume();
                    wv.resumeTimers();
                    wv.requestFocus();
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
                    wv.onResume();
                    wv.resumeTimers();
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
