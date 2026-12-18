package com.open.alpha2;

import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioTrack;
import android.os.SystemClock;
import android.util.Log;

import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Hardware-verified streaming {@link AudioTrack} player for Autonomous Life act sound effects,
 * with zero-latency real-time PCM rainbow head LED synchronization for musical acts
 * (Air Guitar, Air Drums, Funk Groove, Robot Pop-Lock, Symphony, Ballet).
 *
 * <p>Uses {@link AudioTrack#MODE_STREAM} on {@link AudioManager#STREAM_MUSIC} at 16 kHz mono
 * 16-bit PCM — matching the exact format verified on Alpha2 hardware in
 * {@link AudioPlaybackController}. Writes in 50 ms chunks so {@link #stop()} cancels playback
 * almost instantaneously whenever an act is interrupted by fall recovery, stop, or user action.</p>
 */
public final class AutonomousActAudioPlayer {

    private static final String TAG = "ActAudioPlayer";
    private static final int CHUNK_BYTES = (AutonomousActSoundSynth.SAMPLE_RATE_HZ * 2) * 50 / 1000; // 50ms = 1600B

    private final Object lock = new Object();
    private Thread playThread;
    private AtomicBoolean cancelFlag;
    private LedCenter activeSyncLedCenter;

    /** Legacy overload without LED sync. */
    public void startAsync(final AutonomousLifeRepertoire.LivelyAct act, final int durationMs) {
        startAsync(act, durationMs, null);
    }

    /**
     * Starts streaming synthesized audio for {@code act} in the background.
     * When {@code act.isMusicalRainbowAct()} is true and {@code ledCenter} is provided,
     * drives live rainbow head LEDs in tight real-time sync with the PCM audio stream!
     */
    public void startAsync(final AutonomousLifeRepertoire.LivelyAct act,
                           final int durationMs,
                           final LedCenter ledCenter) {
        stop();
        if (act == null || !act.hasSound()) return;
        final boolean syncRainbow = (ledCenter != null && act.isMusicalRainbowAct());
        final AtomicBoolean cancelled = new AtomicBoolean(false);
        Thread t = new Thread(new Runnable() {
            @Override
            public void run() {
                byte[] pcm = AutonomousActSoundSynth.synthesize(act, durationMs);
                if (pcm == null || pcm.length == 0 || cancelled.get()) return;
                if (syncRainbow) {
                    try { ledCenter.startMusicRainbowSync(LedCenter.MUSIC_SRC_ACT); } catch (Throwable ignored) {}
                }
                try {
                    streamPcm(pcm, cancelled, syncRainbow ? ledCenter : null);
                } finally {
                    if (syncRainbow) {
                        try { ledCenter.stopMusicRainbowSync(LedCenter.MUSIC_SRC_ACT); } catch (Throwable ignored) {}
                    }
                }
            }
        }, "Alpha2ActAudio");
        t.setDaemon(true);
        synchronized (lock) {
            cancelFlag = cancelled;
            playThread = t;
            activeSyncLedCenter = syncRainbow ? ledCenter : null;
        }
        t.start();
    }

    /** Immediately interrupts and cleanly tears down any active sound effect playback &amp; rainbow sync. */
    public void stop() {
        Thread oldThread;
        AtomicBoolean oldFlag;
        LedCenter oldLed;
        synchronized (lock) {
            oldFlag = cancelFlag;
            oldThread = playThread;
            oldLed = activeSyncLedCenter;
            cancelFlag = null;
            playThread = null;
            activeSyncLedCenter = null;
        }
        if (oldFlag != null) oldFlag.set(true);
        if (oldThread != null) {
            oldThread.interrupt();
        }
        if (oldLed != null) {
            try { oldLed.stopMusicRainbowSync(LedCenter.MUSIC_SRC_ACT); } catch (Throwable ignored) {}
        }
    }

    @SuppressWarnings("deprecation")
    private static void streamPcm(byte[] pcm, AtomicBoolean cancelled, LedCenter rainbowLed) {
        AudioTrack track = null;
        try {
            int minBuf = AudioTrack.getMinBufferSize(
                    AutonomousActSoundSynth.SAMPLE_RATE_HZ,
                    AudioFormat.CHANNEL_OUT_MONO,
                    AudioFormat.ENCODING_PCM_16BIT);
            if (minBuf <= 0) minBuf = CHUNK_BYTES * 2;
            int bufBytes = Math.max(minBuf * 2, CHUNK_BYTES * 4);
            track = new AudioTrack(
                    AudioManager.STREAM_MUSIC,
                    AutonomousActSoundSynth.SAMPLE_RATE_HZ,
                    AudioFormat.CHANNEL_OUT_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                    bufBytes,
                    AudioTrack.MODE_STREAM);
            if (track.getState() != AudioTrack.STATE_INITIALIZED) {
                Log.w(TAG, "AudioTrack init failed (state=" + track.getState() + ")");
                return;
            }
            if (cancelled.get()) return;
            track.play();
            int offset = 0;
            while (offset < pcm.length && !cancelled.get() && !Thread.currentThread().isInterrupted()) {
                int toWrite = Math.min(CHUNK_BYTES, pcm.length - offset);
                if (rainbowLed != null) {
                    double[] bh = HeadLedPatterns.analyzePcm16BassHigh(pcm, offset, toWrite);
                    rainbowLed.pushMusicRainbowSample(
                            LedCenter.MUSIC_SRC_ACT, bh[0], bh[1], SystemClock.elapsedRealtime());
                }
                int written = track.write(pcm, offset, toWrite);
                if (written <= 0) break;
                offset += written;
            }
            if (cancelled.get()) {
                try { track.pause(); track.flush(); } catch (Throwable ignored) {}
            } else {
                // Allow the final buffered tail (~120ms) to finish cleanly unless cancelled
                long endWait = System.currentTimeMillis() + 180L;
                while (System.currentTimeMillis() < endWait && !cancelled.get()) {
                    try { Thread.sleep(30L); } catch (InterruptedException ie) { break; }
                }
            }
        } catch (Throwable t) {
            Log.w(TAG, "Act audio playback error: " + t.getMessage());
        } finally {
            if (track != null) {
                try { track.stop(); } catch (Throwable ignored) {}
                try { track.release(); } catch (Throwable ignored) {}
            }
        }
    }
}
