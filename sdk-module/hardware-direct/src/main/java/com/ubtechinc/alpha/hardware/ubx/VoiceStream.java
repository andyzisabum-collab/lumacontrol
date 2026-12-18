package com.ubtechinc.alpha.hardware.ubx;

import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioTrack;
import android.media.MediaCodec;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.media.MediaMetadataRetriever;
import android.util.Log;

import java.io.File;
import java.nio.ByteBuffer;

/**
 * 變速配樂流播（decode + 線性重採樣 + AudioTrack，API 19 可用 API 面）。
 *
 * <p>背景：機身 Android 5.1（API 22），{@code MediaPlayer.setPlaybackParams}
 * 要 API 23+，無變速能力。這裡按官方配樂語義（槽位起播、播至多 b*timeBase、
 * 切幀打斷）自行實現變速：MediaExtractor + MediaCodec 解 mp3 → PCM，
 * 按步進 {@code speed} 線性插值重採樣（變速不變調是 Sonic/WSOLA 量級的工作，
 * 此處與速度鎖定 pitch，即“磁帶式”變速，特此說明），
 * 經 AudioTrack(STREAM_MUSIC) 播出。</p>
 *
 * <p>流式環形輸入（只留約 1.5s 解碼幀），不整曲進記憶體；輸出按小塊寫入，
 * stop 延遲不超過一塊（約 50ms）。所用 MediaCodec API（getInputBuffers 等）
 * 均為 API 16+，在 minSdk 19 上安全。若 caller 的 bound 接近整首歌長
 * （≥90%），改用 decoder EOS 收尾而不按 deadline 腰斬，尾緩衝亦會 drain。</p>
 */
final class VoiceStream {
    private static final String TAG = "VoiceStream";
    /** 環夠大（約 1.5 秒），慢速時 decoder 不會因為環滿而丟 PCM。 */
    private static final int RING_FRAMES = 65536;
    private static final int OUT_CHUNK_FRAMES = 2048;
    /** 歌長與 caller bound 相差少於 10% 當作「唱完成首」，尾位不腰斬。 */
    private static final double FULL_SONG_MIN_RATIO = 0.9;

    /** 另一線程可見的停止請求（UbxPlayer.stop/stopVoice 置位）。 */
    interface StopFlag { boolean isStopped(); }

    /** AudioTrack session lifecycle callback (audioSessionId > 0) for optional EQ attachment. */
    interface SessionListener {
        void onSessionStart(int audioSessionId);
        void onSessionEnd(int audioSessionId);
    }

    /** Callback fired the moment audio output is primed and clocking out to the speaker. */
    interface StartCallback {
        void onAudioReady(long audioStartMonoMs);
    }

    private static final long AUDIO_HEAD_WAIT_CAP_MS = 160L;

    private volatile boolean abort;
    private volatile AudioTrack liveTrack;

    void abort() {
        abort = true;
        AudioTrack t = liveTrack;
        if (t != null) {
            try { t.stop(); } catch (Exception ignore) {
                // 忽略
            }
        }
    }

    void play(File file, float speed, long deadlineMonoMs, StopFlag stop) {
        play(file, speed, deadlineMonoMs, stop, null, null);
    }

    void play(File file, float speed, long deadlineMonoMs, StopFlag stop, SessionListener sessionListener) {
        play(file, speed, deadlineMonoMs, stop, sessionListener, null);
    }

    /**
     * 播 file，變速 speed（=輸出幀對應的輸入步進，2x 取每 2 幀其一），
     * 至自然播完 / 到達 deadlineMonoMs / stop 三者之一即收尾（stop+release 全關）。
     * 阻塞調用，設計跑在 UbxPlayer 的 voice 線程。
     *
     * <p>若提供 {@code startCallback}，會在完成 MediaExtractor/MediaCodec/AudioTrack 初始化、
     * 預解第一塊 PCM 並呼叫 {@code track.play()}、確認播放頭推進後才觸發 {@code onAudioReady}，
     * 確保舵機第 0 幀與音樂第 1 拍精準同步（即使 0.5x–2.0x 變速亦零起步滯後）。</p>
     */
    void play(File file, float speed, long deadlineMonoMs, StopFlag stop,
              SessionListener sessionListener, StartCallback startCallback) {
        abort = false;
        final long callMono = nowMs();
        final long requestedSpanMs = (deadlineMonoMs == Long.MAX_VALUE)
                ? Long.MAX_VALUE : Math.max(0L, deadlineMonoMs - callMono);
        MediaExtractor ex = null;
        MediaCodec codec = null;
        AudioTrack track = null;
        int sessionId = 0;
        boolean callbackFired = false;
        try {
            ex = new MediaExtractor();
            ex.setDataSource(file.getAbsolutePath());
            int audioIdx = -1;
            MediaFormat srcFmt = null;
            for (int i = 0; i < ex.getTrackCount(); i++) {
                MediaFormat f = ex.getTrackFormat(i);
                String mime = f.getString(MediaFormat.KEY_MIME);
                if (mime != null && mime.startsWith("audio/")) {
                    audioIdx = i;
                    srcFmt = f;
                    break;
                }
            }
            if (audioIdx < 0 || srcFmt == null) {
                Log.w(TAG, "no audio track: " + file.getName());
                return;
            }
            long fullDurationMs = -1;
            try {
                if (srcFmt.containsKey(MediaFormat.KEY_DURATION)) {
                    long us = srcFmt.getLong(MediaFormat.KEY_DURATION);
                    if (us > 0) fullDurationMs = us / 1000L;
                }
            } catch (Exception ignore) {
                // duration 只作完整播放判斷，沒有都照播
            }
            if (fullDurationMs <= 0) {
                MediaMetadataRetriever mmr = null;
                try {
                    mmr = new MediaMetadataRetriever();
                    mmr.setDataSource(file.getAbsolutePath());
                    String d = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION);
                    if (d != null) fullDurationMs = Long.parseLong(d);
                } catch (Exception ignore) {
                    // 舊機型個別 mp3 取不到 duration：維持 caller bound 行為
                } finally {
                    if (mmr != null) {
                        try { mmr.release(); } catch (Exception ignore) {
                            // 忽略
                        }
                    }
                }
            }
            String mime = srcFmt.getString(MediaFormat.KEY_MIME);
            ex.selectTrack(audioIdx);
            codec = MediaCodec.createDecoderByType(mime);
            codec.configure(srcFmt, null, null, 0);
            codec.start();
            int sampleRate = srcFmt.containsKey(MediaFormat.KEY_SAMPLE_RATE)
                    ? srcFmt.getInteger(MediaFormat.KEY_SAMPLE_RATE) : 44100;
            int channels = srcFmt.containsKey(MediaFormat.KEY_CHANNEL_COUNT)
                    ? srcFmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT) : 2;
            if (channels < 1) channels = 1;
            if (channels > 2) channels = 2;
            // 畸形 mp3（sampleRate 0/離譜值）不要落到 new AudioTrack 先炸，早拒。
            if (sampleRate < 8000 || sampleRate > 48000) {
                Log.w(TAG, "bad sample rate " + sampleRate + ": " + file.getName());
                return;
            }
            int chCfg = channels == 1 ? AudioFormat.CHANNEL_OUT_MONO : AudioFormat.CHANNEL_OUT_STEREO;
            int minBuf = AudioTrack.getMinBufferSize(sampleRate, chCfg, AudioFormat.ENCODING_PCM_16BIT);
            int bufSize = Math.max(minBuf * 4, 65536);
            track = new AudioTrack(AudioManager.STREAM_MUSIC, sampleRate, chCfg,
                    AudioFormat.ENCODING_PCM_16BIT, bufSize, AudioTrack.MODE_STREAM);
            liveTrack = track;
            if (track.getState() != AudioTrack.STATE_INITIALIZED) {
                Log.w(TAG, "audiotrack init failed");
                return;
            }
            sessionId = track.getAudioSessionId();

            // Pre-decode initial PCM chunk BEFORE track.play() so audio starts instantaneously
            // when the sync barrier releases servo Frame 0 (zero MediaCodec cold-start lag).
            PumpState st = new PumpState(codec, channels);
            byte[] primeBytes = predecodeFirstChunk(ex, codec, st, channels, speed, stop);
            if (abort || (stop != null && stop.isStopped())) {
                return;
            }

            track.play();
            if (primeBytes != null && primeBytes.length > 0) {
                int off = 0;
                while (off < primeBytes.length) {
                    if (abort || (stop != null && stop.isStopped())) return;
                    int w = track.write(primeBytes, off, primeBytes.length - off);
                    if (w < 0) return;
                    if (w == 0) {
                        try { Thread.sleep(4); } catch (InterruptedException e) { return; }
                        continue;
                    }
                    off += w;
                }
            }

            // Wait briefly for AudioFlinger hardware sink to begin advancing playback head.
            long playCallMs = nowMs();
            long headPosFrames = 0;
            while (!abort && (stop == null || !stop.isStopped())
                    && (nowMs() - playCallMs) < AUDIO_HEAD_WAIT_CAP_MS) {
                try {
                    headPosFrames = track.getPlaybackHeadPosition() & 0xFFFFFFFFL;
                } catch (Exception ignore) {
                    break;
                }
                if (headPosFrames > 0) break;
                try { Thread.sleep(4); } catch (InterruptedException e) { return; }
            }
            long playedMs = (headPosFrames > 0 && sampleRate > 0)
                    ? Math.min(80L, (headPosFrames * 1000L) / sampleRate) : 0L;
            final long audioStart = nowMs() - playedMs;

            // Release servo start barrier FIRST so EQ attachment never delays Frame 0.
            if (startCallback != null) {
                callbackFired = true;
                try { startCallback.onAudioReady(audioStart); } catch (Throwable ignore) {}
            }
            if (sessionListener != null && sessionId > 0) {
                try { sessionListener.onSessionStart(sessionId); } catch (Throwable ignore) {}
            }

            // Compute deadline directly from actual audible audioStart so prep time never trims the song.
            long effectiveDeadline = (requestedSpanMs == Long.MAX_VALUE)
                    ? Long.MAX_VALUE : (audioStart + requestedSpanMs);
            if (fullDurationMs > 0 && effectiveDeadline != Long.MAX_VALUE) {
                long requestedContentMs = (long) Math.max(0,
                        (effectiveDeadline - audioStart) * (double) speed);
                if (requestedContentMs >= (long) (fullDurationMs * FULL_SONG_MIN_RATIO)) {
                    // 當作要唱完成首：不再用時間 deadline 腰斬，交由 decoder EOS 自然收尾。
                    effectiveDeadline = Long.MAX_VALUE;
                    Log.i(TAG, "full-song mode " + fullDurationMs + "ms @ " + speed + "x");
                }
            }
            Log.i(TAG, "streaming " + file.getName() + " " + speed + "x sr=" + sampleRate
                    + " ch=" + channels + " songMs=" + fullDurationMs
                    + " prepMs=" + (audioStart - callMono)
                    + " deadlineMs=" + (effectiveDeadline == Long.MAX_VALUE ? -1 : effectiveDeadline - audioStart));
            String why = pump(ex, codec, track, st, channels, speed, effectiveDeadline, stop);
            Log.i(TAG, "stream end " + file.getName() + " " + why);
        } catch (Exception e) {
            Log.w(TAG, "voice stream failed " + file.getName() + ": " + e.getMessage());
        } finally {
            if (startCallback != null && !callbackFired) {
                try { startCallback.onAudioReady(nowMs()); } catch (Throwable ignore) {}
            }
            liveTrack = null;
            if (track != null) {
                // 正常播完/自停：等 AudioTrack 緩衝區真正播完才 stop，否則尾音會被丟。
                if (!abort && stop != null && !stop.isStopped()) drainTail(track);
                try { track.stop(); } catch (Exception ignore) {
                    // 忽略
                }
                try { track.release(); } catch (Exception ignore) {
                    // 忽略
                }
            }
            if (sessionListener != null && sessionId > 0) {
                try { sessionListener.onSessionEnd(sessionId); } catch (Throwable ignore) {}
            }
            if (codec != null) {
                try { codec.stop(); } catch (Exception ignore) {
                    // 忽略
                }
                try { codec.release(); } catch (Exception ignore) {
                    // 忽略
                }
            }
            if (ex != null) {
                try { ex.release(); } catch (Exception ignore) {
                    // 忽略
                }
            }
        }
    }

    private static long nowMs() {
        return System.nanoTime() / 1000000L;
    }

    /** 正常播完/自停：等 AudioTrack 緩衝區真正播完（playback head 穩定）先收工。 */
    private static void drainTail(AudioTrack track) {
        int last = -1;
        int stable = 0;
        for (int i = 0; i < 12; i++) { // 最多約 360ms
            try {
                Thread.sleep(30);
            } catch (InterruptedException e) {
                return;
            }
            int pos;
            try {
                pos = track.getPlaybackHeadPosition();
            } catch (Exception e) {
                return;
            }
            if (pos == last) {
                if (++stable >= 2) return;
            } else {
                stable = 0;
                last = pos;
            }
        }
    }

    /** decoder 單個 output buffer 最多多少幀；環要預留這麼多空間才不會丟 PCM。 */
    private static int maxOutputFrames(ByteBuffer[] outBufs, int channels) {
        int maxBytes = 0;
        if (outBufs != null) {
            for (ByteBuffer b : outBufs) {
                if (b != null) maxBytes = Math.max(maxBytes, b.capacity());
            }
        }
        int frames = maxBytes / (2 * channels);
        return Math.max(1024, Math.min(frames, RING_FRAMES / 2));
    }

    /** Shared decoder/resampler ring state across pre-decode prime and continuous pump. */
    private static final class PumpState {
        ByteBuffer[] inBufs;
        ByteBuffer[] outBufs;
        int maxOutFrames;
        final MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
        final short[] ring;
        int ringStart = 0;
        int ringAvail = 0;
        boolean inputEos = false;
        boolean outEosSeen = false;
        double pos = 0;
        final short[] out;

        PumpState(MediaCodec codec, int channels) {
            this.inBufs = codec.getInputBuffers();
            this.outBufs = codec.getOutputBuffers();
            this.maxOutFrames = maxOutputFrames(this.outBufs, channels);
            this.ring = new short[RING_FRAMES * channels];
            this.out = new short[OUT_CHUNK_FRAMES * channels];
        }
    }

    /** Pre-decodes up to one output chunk before track.play() so playback starts immediately. */
    private byte[] predecodeFirstChunk(MediaExtractor ex, MediaCodec codec, PumpState st,
                                       int channels, float speed, StopFlag stop) {
        long deadline = nowMs() + 1200L;
        while (nowMs() < deadline) {
            if (abort || (stop != null && stop.isStopped())) return null;
            stepDecode(ex, codec, st, channels);
            int produced = resampleChunk(st, channels, speed);
            if (produced > 0) {
                return shortsToLeBytes(st.out, produced * channels);
            }
            if (st.outEosSeen) return null;
        }
        return null;
    }

    private boolean stepDecode(MediaExtractor ex, MediaCodec codec, PumpState st, int channels) {
        if (!st.inputEos && (RING_FRAMES - st.ringAvail) > Math.max(4096, st.maxOutFrames)) {
            int ii = codec.dequeueInputBuffer(10000);
            if (ii >= 0) {
                ByteBuffer ib = st.inBufs[ii];
                int n = ex.readSampleData(ib, 0);
                if (n < 0) {
                    codec.queueInputBuffer(ii, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM);
                    st.inputEos = true;
                } else {
                    codec.queueInputBuffer(ii, 0, n, ex.getSampleTime(), 0);
                    ex.advance();
                }
            }
        }
        boolean progressed = false;
        for (int k = 0; k < 4; k++) {
            if (RING_FRAMES - st.ringAvail < st.maxOutFrames) break;
            int oi = codec.dequeueOutputBuffer(st.info, 10000);
            if (oi >= 0) {
                progressed = true;
                if (st.info.size > 0) {
                    ByteBuffer ob = st.outBufs[oi];
                    int frames = st.info.size / (2 * channels);
                    int space = RING_FRAMES - st.ringAvail;
                    if (frames > space) {
                        Log.w(TAG, "ring full, dropped " + (frames - space) + " frames");
                        frames = space;
                    }
                    ob.position(st.info.offset);
                    for (int f = 0; f < frames; f++) {
                        for (int c = 0; c < channels; c++) {
                            st.ring[st.ringAvail * channels + c] = ob.getShort();
                        }
                        st.ringAvail++;
                    }
                }
                codec.releaseOutputBuffer(oi, false);
                if ((st.info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) st.outEosSeen = true;
            } else if (oi == MediaCodec.INFO_OUTPUT_BUFFERS_CHANGED) {
                st.outBufs = codec.getOutputBuffers();
                st.maxOutFrames = maxOutputFrames(st.outBufs, channels);
            } else {
                break;
            }
        }
        return progressed;
    }

    private static int resampleChunk(PumpState st, int channels, float speed) {
        int produced = 0;
        while (produced < OUT_CHUNK_FRAMES) {
            int need = (int) Math.floor(st.pos) + 2 - st.ringStart;
            if (need > st.ringAvail) {
                if (st.outEosSeen && st.ringAvail > 0 && st.pos < st.ringStart + st.ringAvail) {
                    // 尾幀：用末幀頂住
                } else {
                    break;
                }
            }
            int i0 = (int) Math.floor(st.pos);
            double frac = st.pos - i0;
            int r0 = i0 - st.ringStart;
            int r1 = r0 + 1;
            if (r0 < 0) { r0 = 0; frac = 0; }
            if (r1 >= st.ringAvail) r1 = st.ringAvail - 1;
            for (int c = 0; c < channels; c++) {
                double v = st.ring[r0 * channels + c] * (1 - frac) + st.ring[r1 * channels + c] * frac;
                st.out[produced * channels + c] = (short) Math.max(-32768, Math.min(32767, Math.round(v)));
            }
            produced++;
            st.pos += speed;
            int consumed = (int) Math.floor(st.pos) - st.ringStart;
            if (consumed > RING_FRAMES / 2) {
                int remain = st.ringAvail - consumed;
                if (remain > 0) {
                    System.arraycopy(st.ring, consumed * channels, st.ring, 0, remain * channels);
                }
                st.ringStart += consumed;
                st.ringAvail = Math.max(0, remain);
            }
        }
        return produced;
    }

    private static byte[] shortsToLeBytes(short[] samples, int count) {
        byte[] bytes = new byte[count * 2];
        for (int i = 0; i < count; i++) {
            bytes[i * 2] = (byte) (samples[i] & 0xFF);
            bytes[i * 2 + 1] = (byte) ((samples[i] >> 8) & 0xFF);
        }
        return bytes;
    }

    /** @return 結束原因：eos（自然播完）/bound（b*timeBase 自停）/stopped（打斷）/track-dead. */
    private String pump(MediaExtractor ex, MediaCodec codec, AudioTrack track, PumpState st, int channels,
                        float speed, long deadlineMonoMs, StopFlag stop) {
        int stallRounds = 0; // 連續無進展計數：壞歌不要空轉到 bound（可以幾分鐘）

        while (true) {
            if (abort || stop.isStopped()) return "stopped";
            if (System.nanoTime() / 1000000L >= deadlineMonoMs) return "bound"; // b*timeBase 自停
            boolean progressed = stepDecode(ex, codec, st, channels);
            int produced = resampleChunk(st, channels, speed);
            if (produced > 0) {
                stallRounds = 0; // 有出聲即是有進展，清計數
                byte[] bytes = shortsToLeBytes(st.out, produced * channels);
                int off = 0;
                while (off < bytes.length) {
                    if (abort || stop.isStopped()) return "stopped";
                    int w = track.write(bytes, off, bytes.length - off);
                    if (w < 0) return "track-dead"; // track 失效
                    if (w == 0) {
                        try { Thread.sleep(5); } catch (InterruptedException e) { return "stopped"; }
                        continue;
                    }
                    off += w;
                }
            } else if (st.outEosSeen && st.pos >= st.ringStart + st.ringAvail) {
                return "eos"; // 自然播完
            } else if (!progressed) {
                if (++stallRounds > 400) return "stalled";
                try { Thread.sleep(5); } catch (InterruptedException e) { return "stopped"; }
            } else {
                stallRounds = 0;
            }
        }
    }
}
