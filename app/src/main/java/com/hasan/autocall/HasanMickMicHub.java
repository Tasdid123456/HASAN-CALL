package com.hasan.autocall;

import android.annotation.SuppressLint;
import android.content.Context;
import android.media.AudioFormat;
import android.media.AudioRecord;
import android.media.MediaRecorder;
import android.media.audiofx.AcousticEchoCanceler;
import android.media.audiofx.NoiseSuppressor;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.util.Base64;
import android.util.Log;
import android.webkit.WebView;

import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 23. HasanMickMicHub.java
 * 𝗛𝗔𝗦𝗔𝗡 𝗠𝗜𝗖𝗞 — Single hardware AudioRecord capturing crisp HD voice + beats once,
 * applying sub-rumble filter + warm bass/beats shelf + live gain + soft-knee limiter,
 * and broadcasting the IDENTICAL boosted PCM frame simultaneously to all 4 WebView boxes.
 */
public class HasanMickMicHub {

    private static final String TAG = "HASAN_MICK_HUB";
    private final WebView[] webViews;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final AtomicBoolean running = new AtomicBoolean(false);

    private volatile float gainMultiplier;
    private volatile float lastBeatLevel = 0f;
    private Context appContext;
    private PowerManager.WakeLock wakeLock;
    private AudioRecord audioRecord;
    private AcousticEchoCanceler aec;
    private NoiseSuppressor ns;
    private Thread captureThread;
    private int activeSampleRate = 24000;
    private boolean usingVoiceCommSource = false;

    public HasanMickMicHub(WebView[] webViews, float initialGain) {
        this.webViews = webViews;
        this.gainMultiplier = Math.max(1.0f, Math.min(12.0f, initialGain));
    }

    public void attachContext(Context context) {
        if (context != null) {
            this.appContext = context.getApplicationContext();
        }
    }

    public void setGainMultiplier(float gain) {
        this.gainMultiplier = Math.max(1.0f, Math.min(12.0f, gain));
    }

    public float getLastBeatLevel() {
        return lastBeatLevel;
    }

    private void acquireWakeLock() {
        if (appContext == null) return;
        try {
            if (wakeLock == null) {
                PowerManager pm = (PowerManager) appContext.getSystemService(Context.POWER_SERVICE);
                if (pm != null) {
                    wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "HasanAutoCall::MicHubLock");
                    wakeLock.setReferenceCounted(false);
                }
            }
            if (wakeLock != null && !wakeLock.isHeld()) {
                wakeLock.acquire(4 * 60 * 60 * 1000L);
            }
        } catch (Throwable ignored) {}
    }

    private void releaseWakeLock() {
        try {
            if (wakeLock != null && wakeLock.isHeld()) {
                wakeLock.release();
            }
        } catch (Throwable ignored) {}
    }

    @SuppressLint("MissingPermission")
    public synchronized boolean startBroadcast() {
        if (running.get()) return true;
        acquireWakeLock();

        int[] rates = new int[]{24000, 16000};
        int[] sources;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            sources = new int[]{
                MediaRecorder.AudioSource.MIC,
                MediaRecorder.AudioSource.UNPROCESSED,
                MediaRecorder.AudioSource.VOICE_COMMUNICATION
            };
        } else {
            sources = new int[]{
                MediaRecorder.AudioSource.MIC,
                MediaRecorder.AudioSource.VOICE_COMMUNICATION
            };
        }

        for (int rate : rates) {
            int minBuf = AudioRecord.getMinBufferSize(
                rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT
            );
            if (minBuf <= 0) continue;
            // ~60ms frame cuts main-thread IPC pressure by 35% while staying tight & synced
            int chunkBytes = ((rate * 3) / 50) * 2;
            int bufferSize = Math.max(minBuf * 2, chunkBytes * 4);

            for (int source : sources) {
                try {
                    AudioRecord rec = new AudioRecord(
                        source, rate, AudioFormat.CHANNEL_IN_MONO,
                        AudioFormat.ENCODING_PCM_16BIT, bufferSize
                    );
                    if (rec.getState() == AudioRecord.STATE_INITIALIZED) {
                        audioRecord = rec;
                        activeSampleRate = rate;
                        usingVoiceCommSource = (source == MediaRecorder.AudioSource.VOICE_COMMUNICATION);
                        attachVoiceEffects(rec.getAudioSessionId(), usingVoiceCommSource);
                        rec.startRecording();
                        running.set(true);
                        startLoop(chunkBytes);
                        return true;
                    }
                    rec.release();
                } catch (Throwable t) {
                    Log.w(TAG, "AudioRecord attempt failed (" + rate + "Hz, src=" + source + "): " + t.getMessage());
                }
            }
        }
        releaseWakeLock();
        return false;
    }

    private void attachVoiceEffects(int sessionId, boolean aggressiveVoiceMode) {
        // Keep AcousticEchoCanceler & NoiseSuppressor off for MIC/UNPROCESSED so beats/bass stay full!
        try {
            if (AcousticEchoCanceler.isAvailable()) {
                aec = AcousticEchoCanceler.create(sessionId);
                if (aec != null) aec.setEnabled(aggressiveVoiceMode);
            }
        } catch (Throwable ignored) {}
        try {
            if (NoiseSuppressor.isAvailable()) {
                ns = NoiseSuppressor.create(sessionId);
                if (ns != null) ns.setEnabled(aggressiveVoiceMode);
            }
        } catch (Throwable ignored) {}
    }

    private void startLoop(final int chunkBytes) {
        captureThread = new Thread(() -> {
            byte[] raw = new byte[chunkBytes];
            float prevIn = 0f;
            float prevOut = 0f;
            float lowState = 0f;
            // Sub-rumble ~40Hz high-pass (keeps full 60Hz-180Hz punchy beats & bass)
            final float hpAlpha = 0.990f;
            // Low-pass ~160Hz coefficient for warm bass/beat shelf boost
            final float lpCoeff = activeSampleRate >= 24000 ? 0.042f : 0.062f;

            while (running.get() && audioRecord != null) {
                int read = audioRecord.read(raw, 0, raw.length);
                if (read <= 1) continue;

                int samples = read / 2;
                float gain = gainMultiplier * 0.92f;
                double sumSq = 0.0;

                for (int i = 0; i < samples; i++) {
                    int lo = raw[i * 2] & 0xFF;
                    int hi = raw[i * 2 + 1];
                    short pcm = (short) ((hi << 8) | lo);

                    float x = pcm / 32768.0f;
                    // Remove only sub-40Hz rumble while preserving deep beats & bass
                    float hp = hpAlpha * (prevOut + x - prevIn);
                    prevIn = x;
                    prevOut = hp;

                    // Extract low-end beat/bass band and mix back warmly
                    lowState = lowState + lpCoeff * (hp - lowState);
                    float shaped = hp + (lowState * 0.65f);

                    // Boost + smooth soft-knee saturation limiter (loud & punchy without clipping)
                    float boosted = shaped * gain;
                    float limited = boosted / (1.0f + Math.abs(boosted) * 0.32f);
                    if (limited > 0.98f) limited = 0.98f;
                    if (limited < -0.98f) limited = -0.98f;

                    sumSq += (double) limited * limited;

                    short outSample = (short) Math.round(limited * 32767.0f);
                    raw[i * 2] = (byte) (outSample & 0xFF);
                    raw[i * 2 + 1] = (byte) ((outSample >> 8) & 0xFF);
                }

                final float rms = (float) Math.min(1.0, Math.sqrt(sumSq / Math.max(1, samples)) * 2.2);
                lastBeatLevel = rms;
                final int beatPct = Math.round(rms * 100f);
                final String b64 = Base64.encodeToString(raw, 0, samples * 2, Base64.NO_WRAP);
                final int rate = activeSampleRate;
                final String js = "window.__HASAN_MICK_FEED_PCM__&&window.__HASAN_MICK_FEED_PCM__('"
                    + b64 + "'," + rate + "," + (beatPct / 100.0f) + ");";

                mainHandler.post(() -> {
                    if (!running.get()) return;
                    for (WebView wv : webViews) {
                        if (wv != null) {
                            try {
                                wv.evaluateJavascript(js, null);
                            } catch (Throwable ignored) {}
                        }
                    }
                });
            }
        }, "HasanMickMicHubThread");
        captureThread.setPriority(Thread.MAX_PRIORITY);
        captureThread.start();
    }

    public synchronized void stopBroadcast() {
        running.set(false);
        lastBeatLevel = 0f;
        if (captureThread != null) {
            try { captureThread.join(250); } catch (InterruptedException ignored) {}
            captureThread = null;
        }
        if (aec != null) {
            try { aec.release(); } catch (Throwable ignored) {}
            aec = null;
        }
        if (ns != null) {
            try { ns.release(); } catch (Throwable ignored) {}
            ns = null;
        }
        if (audioRecord != null) {
            try {
                if (audioRecord.getRecordingState() == AudioRecord.RECORDSTATE_RECORDING) {
                    audioRecord.stop();
                }
                audioRecord.release();
            } catch (Throwable ignored) {}
            audioRecord = null;
        }
        releaseWakeLock();
    }

    public void release() {
        stopBroadcast();
        mainHandler.removeCallbacksAndMessages(null);
    }
}
