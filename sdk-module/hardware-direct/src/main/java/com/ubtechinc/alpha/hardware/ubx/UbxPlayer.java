package com.ubtechinc.alpha.hardware.ubx;

import android.media.AudioManager;
import android.util.Log;

import com.ubtechinc.alpha.hardware.DirectChestController;
import com.ubtechinc.alpha.hardware.MotionLock;
import com.ubtechinc.alpha.hardware.ServoPoseTracker;

import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * .ubx 動作播放器（pure-direct，clean-room）。
 *
 * <p>播放語義按 1.1.7.3 smali 原文：
 * <pre>
 * f/i$a.run：每輪 sleep(i) 後 a/d.c(1) 前進 1 tick，其中 i = a/p.f() = static
 *   timeBase（type-0 塊第一個 int，單位 ms；a/p.b 只是循環 cap 上限，非周期）。
 * a/m.a(I)：tick 累加入 b；b &gt;= c 時切下一幀並即時發送。幀 i 槽位 = (b_i + c_i)
 *   tick（b()=start 為動作時長部，c()=end 為保持部）；發送 time 實參 = b_i * timeBase。
 * 發送包：胸 cmd 3 [20軸byte + short time]，angles[i] = LE32(e[i*8+8..+4]) &amp; 0xFF。
 * 例 tiny.ubx：槽 (20+10)+(20+40)+(20+10)=120 tick × 50ms = 6s。
 * 配樂（a/d type==4 → a/j/a/o，與舵機同一 unit clock 並行）：
 *   每 voice 幀槽位起：打斷上一首，起新 o$a 線程播 path = ubx去擴展名/music名；
 *   播至多 b*timeBase（自停），切幀/停止時打斷；pause 連歌與停。
 * </pre>
 * v1 簡化：
 * <ul>
 *   <li>只播 servo 幀（groupBytes&gt;0；d.f 關鍵幀表不發送）。</li>
 *   <li>幀序＝官方 Alpha2Services 1.1.7.3 完整流程（見
 *       {@link UbxParser#computeOfficialPlan}）：入口 (-1,0) 葉、block 內置 f 表
 *       gate（row[a==leaf.d].d：0/3 播、1 中斷、2 跳過）、f==1 跳 track（g＝目標 id）、
 *       f==2 subtype2 Loop 重播（(track,block) 快取 f/g/h）、f==4 TTS、
 *       每段完成跟 (a==e,b==outIdx) 找與 track 下一批葉；c==-2：track id==0 全完，
 *       否則跨 track 續接（有 block.g==當前 id 的 track，由 marker row[d==2] 續）。
 *       timebase＝static 後蓋前（即 per-block）。</li>
 *   <li>自然播完停在尾格：不加送任何修正幀，播什麼就是什麼（stop() 中斷同樣
 *       保持末位姿）。</li>
 *   <li>單調 deadline 調度，累計漂移消除；stop() 中斷雙線，舵機保持末位姿。</li>
 *   <li>變速（0.5–2.0 倍，黏性）：舵機槽位與 move 時長與除以倍率；
 *       配樂 1x 走 MediaPlayer（即時起播），非 1x 走 decode+線性重採樣“磁帶式”
 *       變速（不變調，0.5x 低沉、2x 尖細，機身 API 22 無 PlaybackParams）。
 *       正在播途中改速由調用方停舊重播即時生效（player 內快照隔離進行中計劃）。
 *       非 1x 配樂若 bound 接近全曲會播到 decoder EOS（不按時間腰斬），
 *       舊 playback 線程有 generation guard，不會停新一輪播放。</li>
 * </ul>
 * </p>
 */
public final class UbxPlayer {
    private static final String TAG = "UbxPlayer";
    private static final int MIN_TIME_MS = 20;
    private static final int MAX_TIME_MS = 30000;
    /** Maximum time servo thread waits for initial audio MediaPlayer/VoiceStream prepare before fallback. */
    private static final long AUDIO_PREPARE_TIMEOUT_MS = 4000L;
    /** Maximum time to poll MediaPlayer.getCurrentPosition() > 0 right after start() for AudioFlinger warmup. */
    private static final long AUDIO_PIPELINE_WAIT_CAP_MS = 220L;
    /** How early before a delayed voice cue (startMs > 0) to pre-prepare MediaPlayer. */
    private static final long VOICE_PREPREPARE_LEAD_MS = 1500L;
    /** Same 90% full-song threshold as VoiceStream so 1x dances don't chop off the final beat. */
    private static final double FULL_SONG_MIN_RATIO = 0.9;

    private Thread playThread;
    private Thread voiceThread;
    /** 每次 play() 遞增；舊線程收尾只准清自己的資源，不准停新一輪播放。 */
    private volatile int playbackGen;
    private volatile boolean stopReq;
    private volatile boolean voiceStopReq;
    private volatile SyncClock activeSync;
    private volatile String currentName = "";
    private volatile int framesSent;
    private volatile int framesTotal;
    private volatile String lastError = "";
    private volatile String voiceSong = "";
    private android.media.MediaPlayer voicePlayer;
    private volatile VoiceStream curStream;
    private volatile VoiceSessionListener voiceSessionListener;
    private int activeVoiceSessionId = 0;

    /** Listener notified when a .ubx dance/voice audio session starts or ends. */
    public interface VoiceSessionListener {
        void onVoiceSessionStart(int audioSessionId);
        void onVoiceSessionEnd(int audioSessionId);
    }

    public void setVoiceSessionListener(VoiceSessionListener listener) {
        this.voiceSessionListener = listener;
    }

    public synchronized int activeVoiceSessionId() {
        return activeVoiceSessionId;
    }

    private void notifySessionStart(int sid) {
        VoiceSessionListener l = voiceSessionListener;
        if (l != null && sid > 0) {
            try { l.onVoiceSessionStart(sid); } catch (Throwable ignore) {}
        }
    }

    private void notifySessionEnd(int sid) {
        VoiceSessionListener l = voiceSessionListener;
        if (l != null && sid > 0) {
            try { l.onVoiceSessionEnd(sid); } catch (Throwable ignore) {}
        }
    }
    /** 命令位姿（最後一次成功 cmd3 的 20 轴；開機未動過則未知）。 */
    private final ServoPoseTracker poseTracker = new ServoPoseTracker();

    /** 當前命令位姿拷贝；未知返回 null（調用方须如實報 unknown）。 */
    public int[] pose() { return poseTracker.snapshot(); }

    public boolean poseKnown() { return poseTracker.isKnown(); }

    /** 外部 cmd3 發送成功後同步位姿（如 servo/all 直發）。 */
    public void notePose(int[] angles20) { poseTracker.update(angles20); }

    /** 外部 cmd05 單發成功後同步那一軸位姿（如 servo/one 直發）。 */
    public void notePoseOne(int id, int angle) { poseTracker.updateOne(id, angle); }

    /** 逐軸版位姿（未知那軸 null；servoAngleAllResponse 命令位姿榜用）。 */
    public Integer[] poseBoxed() { return poseTracker.snapshotBoxed(); }

    /** 變速倍率（黏性，作用於下次播放；正在播途中改只影響下一次）。 */
    private volatile float speed = 1.0f;
    /** Optional head-tilt lock (108..142 deg, -1 = disabled) applied to servo #20 during .ubx playback (e.g. Soccer). */
    private volatile int forcedHeadTiltDeg = -1;

    private static final float MIN_SPEED = 0.5f;
    private static final float MAX_SPEED = 2.0f;

    /** 設變速（0.5–2.0 倍合法）；正在播時由調用方重播即時生效，返回是否接受。 */
    public synchronized boolean setSpeed(float s) {
        if (Float.isNaN(s) || s < MIN_SPEED || s > MAX_SPEED) return false;
        speed = s;
        Log.i(TAG, "speed set " + s + "x (next play)");
        return true;
    }

    public float getSpeed() { return speed; }

    private static long nowMs() {
        return System.nanoTime() / 1000000L;
    }

    /**
     * Shared monotonic clock + start barrier locking servo Frame 0 to audible beat 0.
     *
     * <p>When a dance/action has music starting at t=0, the voice thread prepares MediaPlayer or
     * VoiceStream first, starts audio output, waits until the audio pipeline actually begins
     * clocking samples out, records the exact monotonic zero timestamp, and releases the servo
     * thread so Frame 0 hits the chest servos in lock-step with beat 1.</p>
     */
    static final class SyncClock {
        private final boolean waitForAudio;
        private final CountDownLatch latch;
        private volatile long startMonoMs;
        private volatile boolean released;
        private volatile boolean aborted;

        SyncClock(boolean waitForAudio) {
            this.waitForAudio = waitForAudio;
            this.latch = new CountDownLatch(waitForAudio ? 1 : 0);
            this.startMonoMs = waitForAudio ? 0L : nowMs();
            this.released = !waitForAudio;
        }

        boolean waitsForAudio() { return waitForAudio; }

        boolean isReleased() { return released; }

        boolean isAborted() { return aborted; }

        /** Releases the servo thread anchored at {@code audioStartMonoMs} (idempotent). */
        void releaseAt(long audioStartMonoMs) {
            if (!released) {
                startMonoMs = audioStartMonoMs;
                released = true;
            }
            latch.countDown();
        }

        /**
         * Fine-tunes the shared monotonic zero once AudioFlinger settles (~250 ms after start)
         * so any residual initial hardware DMA latency is cancelled out on all subsequent beats.
         */
        void adjustStartMonoMs(long adjustedStartMonoMs) {
            long cur = startMonoMs;
            if (!released || aborted || cur == 0L) return;
            long delta = adjustedStartMonoMs - cur;
            if (Math.abs(delta) > 25L && Math.abs(delta) <= 350L) {
                startMonoMs = adjustedStartMonoMs;
            }
        }

        /** Re-anchors monotonic zero before Frame 0 after draining an in-flight idle move. */
        void resetStartMonoMs(long newStartMonoMs) {
            if (!aborted && newStartMonoMs > 0L) {
                startMonoMs = newStartMonoMs;
            }
        }

        /** Aborts waiting immediately (called by stop() or fatal interruption). */
        void abort() {
            aborted = true;
            if (!released) {
                startMonoMs = nowMs();
                released = true;
            }
            latch.countDown();
        }

        /** Waits for audio start barrier. Returns shared t=0 monotonic ms, or -1 if aborted. */
        long awaitStart(long timeoutMs) throws InterruptedException {
            if (waitForAudio && !released) {
                boolean ok = latch.await(timeoutMs, TimeUnit.MILLISECONDS);
                if (!ok && !released) {
                    startMonoMs = nowMs();
                    released = true;
                }
            }
            return aborted ? -1L : startMonoMs();
        }

        long startMonoMs() {
            long s = startMonoMs;
            return s != 0L ? s : nowMs();
        }
    }

    /** 一幀的播放項：沿用官方 leaf-order 幀列，槽位與發送時長按 a.m 原文分別計算。 */
    static final class Slot {
        final UbxFile.UbxServoFrame sf;
        final long startMs; // 共享時間軸上的起點
        final long slotMs;  // (start+end) * T：本幀槽位
        final int moveMs;   // start * timeBase：cmd3 time 實參（鉗位 [20, 30000] 防 short 溢位）
        Slot(UbxFile.UbxServoFrame sf, long startMs, long slotMs, int moveMs) {
            this.sf = sf; this.startMs = startMs; this.slotMs = slotMs; this.moveMs = moveMs;
        }
    }

    /** voice 播放項：與 clock 下並行 schedule，起播/自停按 a/o 原文。 */
    static final class VSong {
        final long startMs; // 本槽起點（共享 clock 下偏移）
        final long boundMs; // b*timeBase：mp3 自停上限（Long.MAX_VALUE 表自然播完）
        final File file;    // 已解析出的本地 mp3（null 表缺文件，槽照走）
        final String name;
        VSong(long startMs, long boundMs, File file, String name) {
            this.startMs = startMs; this.boundMs = boundMs; this.file = file; this.name = name;
        }
    }

    /** Compiled servo + voice playback schedule on a single unified timeline. */
    static final class PlaybackPlan {
        final List<Slot> slots;
        final List<VSong> vsongs;
        final long totalServoMs;
        PlaybackPlan(List<Slot> slots, List<VSong> vsongs, long totalServoMs) {
            this.slots = slots;
            this.vsongs = vsongs;
            this.totalServoMs = totalServoMs;
        }
    }

    /** T 回退：track.timeBaseMs &gt; 0 用它；否則用文件 timeBase；再否則 50。 */
    static int resolveTickMs(UbxFile ubx, UbxFile.UbxTrack t) {
        int base = t != null ? t.timeBaseMs : -1;
        if (base <= 0 && ubx != null) base = ubx.timeBaseMs;
        return base > 0 ? base : 50;
    }

    /**
     * 官方 leaf-order 幀列（smali f/b.f 實證，見 UbxParser.computePlayOrder）。
     * playOrder==null（無葉列）先回退解析序，行為與舊版一致；
     * 空表＝官方指明不播，跟播零格。
     */
    static List<UbxFile.UbxServoFrame> orderedFrames(UbxFile.UbxTrack t) {
        if (t == null) return new ArrayList<UbxFile.UbxServoFrame>();
        if (t.playOrder == null) return t.frames;
        List<UbxFile.UbxServoFrame> out = new ArrayList<>();
        for (int idx : t.playOrder) {
            if (idx < 0 || idx >= t.daSpans.size()) continue;
            int[] span = t.daSpans.get(idx);
            if (span == null || span.length < 2) continue;
            int s = Math.max(0, span[0]);
            int e = Math.min(t.frames.size(), span[1]);
            for (int i = s; i < e; i++) out.add(t.frames.get(i));
        }
        return out;
    }

    /**
     * 配樂文件解析（a/o.b(I) 原文）：path = ubx去擴展名/music名。
     * 精確命中 → 不分大小寫精確命中 → 目錄下排序首首 *.mp3 → 父目錄同名 fallback；無音樂返回 null。
     */
    static File resolveVoiceFile(File ubxFile, String base, String music) {
        if (ubxFile == null || music == null || music.isEmpty()) return null;
        File parent = ubxFile.getParentFile();
        if (parent == null) return null;
        File dir = base != null && !base.isEmpty() ? new File(parent, base) : parent;
        if (dir.isDirectory()) {
            File hit = new File(dir, music);
            if (hit.isFile()) return hit;
            File[] all = dir.listFiles();
            if (all != null) {
                Arrays.sort(all, new Comparator<File>() {
                    @Override public int compare(File a, File b) {
                        return a.getName().compareToIgnoreCase(b.getName());
                    }
                });
                // 1) Case-insensitive exact filename match
                for (File f : all) {
                    if (f.isFile() && f.getName().equalsIgnoreCase(music)) {
                        return f;
                    }
                }
                // 2) Deterministic first .mp3 fallback in action folder
                for (File f : all) {
                    if (f.isFile() && f.getName().toLowerCase(Locale.US).endsWith(".mp3")) {
                        return f;
                    }
                }
            }
        }
        File directParentHit = new File(parent, music);
        if (directParentHit.isFile()) return directParentHit;
        return null;
    }

    /**
     * Builds the unified servo + voice timeline from a parsed {@link UbxFile}.
     *
     * <p>Synchronizes voice start cursors across {@link UbxParser.UbxPlanNode} blocks so an intro
     * block without music never causes a later block's song to fire at t=0, preserves silent voice
     * lead-in frames without wrongly substituting {@code track.musicName}, clamps servo
     * {@code moveMs} to {@code [20, 30000]} to prevent {@code short} overflow, and guarantees a
     * positive audio bound so songs are never cut off at 0 ms.</p>
     */
    static PlaybackPlan buildPlan(UbxFile ubx, String name, File ubxFile, float sp) {
        List<Slot> seq = new ArrayList<>();
        List<VSong> vsongs = new ArrayList<>();
        String base = name;
        if (base != null && base.toLowerCase(Locale.US).endsWith(".ubx")) {
            base = base.substring(0, base.length() - 4);
        }
        long servoElapsed = 0L;
        long voiceElapsed = 0L;
        if (ubx != null) {
            List<UbxParser.UbxPlanNode> planNodes = UbxParser.computeOfficialPlan(ubx);
            for (UbxParser.UbxPlanNode node : planNodes) {
                int[] span = node.spanIdx < node.track.daSpans.size() ? node.track.daSpans.get(node.spanIdx) : null;
                if (span == null) continue;
                int tickMs = node.tickMs > 0 ? node.tickMs : resolveTickMs(ubx, node.track);
                // Align voice timeline to at least this block's servo start when prior blocks had
                // no voice (or shorter voice), while never delaying servos for an ongoing long song.
                if (voiceElapsed < servoElapsed) {
                    voiceElapsed = servoElapsed;
                }
                boolean spanHasExplicitVoiceMusic = false;
                for (int fi = span[0]; fi < span[1] && fi < node.track.frames.size(); fi++) {
                    UbxFile.UbxServoFrame sf = node.track.frames.get(fi);
                    if (sf.voice && sf.music != null && !sf.music.isEmpty()) {
                        spanHasExplicitVoiceMusic = true;
                        break;
                    }
                }
                for (int fi = span[0]; fi < span[1] && fi < node.track.frames.size(); fi++) {
                    UbxFile.UbxServoFrame sf = node.track.frames.get(fi);
                    if (sf.voice) {
                        long slotMs = scaleTime((long) (sf.start + sf.end) * (long) tickMs, sp);
                        String music = (sf.music != null && !sf.music.isEmpty())
                                ? sf.music
                                : (spanHasExplicitVoiceMusic ? null : node.track.musicName);
                        if (ubxFile != null && music != null && !music.isEmpty()) {
                            File mf = resolveVoiceFile(ubxFile, base, music);
                            long boundMs = scaleTime((long) sf.start * (long) tickMs, sp);
                            if (boundMs <= 0L) {
                                boundMs = slotMs > 0L ? slotMs : Long.MAX_VALUE;
                            }
                            vsongs.add(new VSong(voiceElapsed, boundMs, mf,
                                    mf != null ? mf.getName() : music));
                        }
                        voiceElapsed += slotMs;
                        continue;
                    }
                    if (sf.groupBytes <= 0) continue; // d.f 關鍵幀表葉：只作位姿參考不發送
                    int moveMs = scaleTimeClamped((long) sf.start * (long) tickMs, sp);
                    long slotMs = scaleTime((long) (sf.start + sf.end) * (long) tickMs, sp);
                    seq.add(new Slot(sf, servoElapsed, slotMs, moveMs));
                    servoElapsed += slotMs;
                }
            }
        }
        return new PlaybackPlan(seq, vsongs, servoElapsed);
    }

    /** 開始播放（已在播則返回 false）。ubxFile 供配樂尋址（null 則無聲）。 */
    public synchronized boolean play(UbxFile ubx, String name, DirectChestController chest, File ubxFile) {
        if (MotionLock.refusesPlay(name)) {
            lastError = com.ubtechinc.alpha.hardware.DirectChestController.isGlobalSlackened()
                    ? "servos slackened — reactivate in the Home tab"
                    : "low battery motion lock";
            return false;
        }
        if ((playThread != null && playThread.isAlive())
                || (voiceThread != null && voiceThread.isAlive())) {
            lastError = "already playing " + currentName;
            return false;
        }
        final float sp = speed; // 本次播放快照；途中改速不影響正在播的
        final PlaybackPlan built = buildPlan(ubx, name, ubxFile, sp);
        final List<Slot> plan = built.slots;
        final List<VSong> vplan = built.vsongs;
        if (plan.isEmpty() && vplan.isEmpty()) {
            lastError = "no timed frames";
            return false;
        }
        if (!plan.isEmpty() && (chest == null || !chest.isAvailable())) {
            lastError = "chest not available";
            return false;
        }
        stopReq = false;
        voiceStopReq = false;
        framesSent = 0;
        framesTotal = plan.size();
        currentName = name != null ? name : "";
        lastError = "";
        voiceSong = "";
        final int gen = ++playbackGen;
        final DirectChestController c = chest;
        // Lock servo Frame 0 to beat 0 whenever a playable audio track starts at t=0.
        boolean waitForAudioStart = !plan.isEmpty() && !vplan.isEmpty()
                && vplan.get(0).startMs == 0L
                && vplan.get(0).file != null && vplan.get(0).file.isFile();
        final SyncClock sync = new SyncClock(waitForAudioStart);
        activeSync = sync;
        DirectChestController.claimExternalMotion(5_000L);
        if (!plan.isEmpty()) {
            final String playName = name;
            playThread = new Thread(new Runnable() {
                @Override public void run() {
                    MotionLock.enterPlay(playName);
                    try {
                        loop(plan, built.totalServoMs, c, gen, sync);
                    } finally {
                        MotionLock.leavePlay();
                    }
                }
            }, "ubx-play");
            playThread.start();
        }
        if (!vplan.isEmpty()) {
            final float vsp = sp; // 配樂與舵機用同一個快照：播音起線前改速不要聲畫分裂
            voiceThread = new Thread(new Runnable() {
                @Override public void run() { voiceLoop(vplan, vsp, gen, sync); }
            }, "ubx-voice");
            voiceThread.start();
        }
        Log.i(TAG, "play start " + currentName + " frames=" + framesTotal
                + " vsongs=" + vplan.size() + " totalMs=" + built.totalServoMs
                + " speed=" + sp + "x syncAudioStart=" + waitForAudioStart);
        return true;
    }

    /** 變速縮放：long 核心（配樂 bound/slot 用，不鉗）；clamped 版加鉗 [20,30000] 保胸協議。 */
    private static long scaleTime(long ms, float sp) {
        long v = Math.round(ms / (double) sp);
        return v < 0 ? 0 : v;
    }

    static int scaleTimeClamped(long ms, float sp) {
        long v = scaleTime(ms, sp);
        if (v < MIN_TIME_MS) v = MIN_TIME_MS;
        if (v > MAX_TIME_MS) v = MAX_TIME_MS;
        return (int) v;
    }

    /** 兼容舊三參（無聲版，配樂禁用）。 */
    public synchronized boolean play(UbxFile ubx, String name, DirectChestController chest) {
        return play(ubx, name, chest, null);
    }

    private void loop(List<Slot> plan, long totalServoMs, DirectChestController chest, int gen, SyncClock sync) {
        try {
            DirectChestController.claimExternalMotion(AUDIO_PREPARE_TIMEOUT_MS + 1_500L);
            long initialStart;
            try {
                initialStart = sync.awaitStart(AUDIO_PREPARE_TIMEOUT_MS);
            } catch (InterruptedException e) {
                return;
            }
            if (initialStart < 0L || gen != playbackGen || stopReq || Thread.currentThread().isInterrupted()) {
                return;
            }
            // When not gated on a t=0 audio track (silent actions or delayed music cues), wait out
            // any in-flight Living Presence idle servo move before Frame 0 and re-anchor t=0 so both
            // Frame 0 and any delayed music stay locked together.
            if (!sync.waitsForAudio()) {
                long idleRemMs = DirectChestController.remainingIdleSettleMs();
                if (idleRemMs > 0L) {
                    long drainMs = idleRemMs + 50L;
                    DirectChestController.claimExternalMotion(drainMs + 2_000L);
                    if (!sleepInterruptibly(drainMs)) return;
                    if (gen != playbackGen || stopReq || Thread.currentThread().isInterrupted()) return;
                    sync.resetStartMonoMs(nowMs());
                }
            }
            for (Slot s : plan) {
                if (gen != playbackGen || stopReq || Thread.currentThread().isInterrupted()) break;
                long wait = sync.startMonoMs() + s.startMs - nowMs();
                if (wait > 0L) {
                    try {
                        Thread.sleep(wait);
                    } catch (InterruptedException e) {
                        break;
                    }
                }
                if (gen != playbackGen || stopReq || Thread.currentThread().isInterrupted()) break;
                // Keep external motion priority claimed across the full slot duration (incl. long pose holds)
                DirectChestController.claimExternalMotion(Math.max(s.slotMs, (long) s.moveMs) + 1_500L);
                int[] angles = new int[20];
                for (int i = 0; i < 20; i++) angles[i] = s.sf.angles20[i] & 0xFF;
                int fTilt = forcedHeadTiltDeg;
                if (fTilt >= 108 && fTilt <= 142) {
                    int[] prev = poseTracker.snapshot();
                    int curTilt = (prev != null && prev.length >= 20) ? prev[19] : angles[19];
                    int maxStep = Math.max(4, Math.round(s.moveMs * 0.04f));
                    int delta = fTilt - curTilt;
                    if (Math.abs(delta) > maxStep) {
                        angles[19] = curTilt + (delta > 0 ? maxStep : -maxStep);
                    } else {
                        angles[19] = fTilt;
                    }
                }
                try {
                    if (chest.playAllServos(angles, (short) s.moveMs)) {
                        poseTracker.update(angles); // 命令位姿追蹤（成功發送才記）
                        framesSent++;               // 只計成功送出的幀（與 walk 路徑一致）
                    }
                } catch (Exception e) {
                    Log.w(TAG, "send failed: " + e.getMessage());
                }
            }
            // Hold until the final frame's slot completes so isPlaying() stays true through the move.
            if (gen == playbackGen && !stopReq && !Thread.currentThread().isInterrupted()) {
                long tailWait = sync.startMonoMs() + totalServoMs - nowMs();
                if (tailWait > 0L) {
                    try {
                        Thread.sleep(tailWait);
                    } catch (InterruptedException ignore) {
                        // interrupted on stop
                    }
                }
            }
            // 自然播完不加送任何額外位姿：停在 .ubx 尾格，播什麼就是什麼
        } finally {
            DirectChestController.claimExternalMotion(1_500L);
            Log.i(TAG, "play end " + currentName + " sent=" + framesSent + "/" + framesTotal);
        }
    }

    private void voiceLoop(List<VSong> plan, float sp, int gen, final SyncClock sync) {
        try {
            for (int i = 0; i < plan.size(); i++) {
                if (gen != playbackGen || voiceStopReq || Thread.currentThread().isInterrupted()) break;
                VSong v = plan.get(i);
                final boolean isInitialSyncSong = (i == 0 && sync.waitsForAudio());
                long nextStart = (i + 1 < plan.size()) ? plan.get(i + 1).startMs : Long.MAX_VALUE;
                long rawEnd = (v.boundMs == Long.MAX_VALUE) ? Long.MAX_VALUE : (v.startMs + v.boundMs);
                long playUntil = Math.min(rawEnd, nextStart); // 自停或被下首打斷
                boolean isLastSong = (i + 1 == plan.size());

                if (v.file == null || !v.file.isFile()) {
                    Log.w(TAG, "voice missing: " + v.name);
                    if (isInitialSyncSong) sync.releaseAt(nowMs());
                    long waitMiss = sync.startMonoMs() + v.startMs - nowMs();
                    if (waitMiss > 0L && !sleepInterruptibly(waitMiss)) break;
                    continue;
                }

                if (sp == 1.0f) {
                    // For delayed cues (startMs > 0), wake up early to pre-prepare MediaPlayer so
                    // start() fires right on the exact beat with zero prepare() lag.
                    if (!isInitialSyncSong) {
                        long waitPre = sync.startMonoMs() + v.startMs - VOICE_PREPREPARE_LEAD_MS - nowMs();
                        if (waitPre > 0L && !sleepInterruptibly(waitPre)) break;
                        if (gen != playbackGen || voiceStopReq || Thread.currentThread().isInterrupted()) break;
                    }

                    long prepStartMs = nowMs();
                    android.media.MediaPlayer prepared = prepareMediaPlayer(v, gen);
                    if (prepared == null) {
                        if (isInitialSyncSong) sync.releaseAt(nowMs());
                        continue;
                    }
                    if (isInitialSyncSong) {
                        // Drain any in-flight Living Presence servo move AFTER MediaPlayer.prepare()
                        // finishes (overlapping prepare with drain) so the chest MCU is 100% idle
                        // the instant music starts and SyncClock releases Frame 0.
                        long idleRemMs = DirectChestController.remainingIdleSettleMs();
                        if (idleRemMs > 0L) {
                            long drainMs = idleRemMs + 50L;
                            Log.i(TAG, "waiting " + drainMs + "ms for Living Presence move to settle before music start");
                            DirectChestController.claimExternalMotion(drainMs + AUDIO_PREPARE_TIMEOUT_MS);
                            if (!sleepInterruptibly(drainMs)) {
                                releaseQuietly(prepared);
                                break;
                            }
                            if (gen != playbackGen || voiceStopReq || Thread.currentThread().isInterrupted()) {
                                releaseQuietly(prepared);
                                break;
                            }
                        }
                    } else {
                        long idleRemMs = DirectChestController.remainingIdleSettleMs();
                        if (idleRemMs > 0L && v.startMs < 1_000L) {
                            long drainMs = idleRemMs + 50L;
                            if (!sleepInterruptibly(drainMs)) {
                                releaseQuietly(prepared);
                                break;
                            }
                            if (gen != playbackGen || voiceStopReq || Thread.currentThread().isInterrupted()) {
                                releaseQuietly(prepared);
                                break;
                            }
                        }
                        long waitExact = sync.startMonoMs() + v.startMs - nowMs();
                        if (waitExact > 0L && !sleepInterruptibly(waitExact)) {
                            releaseQuietly(prepared);
                            break;
                        }
                        if (gen != playbackGen || voiceStopReq || Thread.currentThread().isInterrupted()) {
                            releaseQuietly(prepared);
                            break;
                        }
                    }

                    Log.i(TAG, "voice plan " + v.name + " start=" + v.startMs
                            + " bound=" + v.boundMs + " prepMs=" + (nowMs() - prepStartMs)
                            + " speed=" + sp + " gen=" + gen);

                    int startedSid = startPreparedMediaPlayer(prepared, v, gen);
                    if (startedSid < 0) {
                        if (isInitialSyncSong) sync.releaseAt(nowMs());
                        continue;
                    }

                    if (isInitialSyncSong) {
                        long audioZeroMs = waitForMediaPlayerAudible(prepared, gen);
                        sync.releaseAt(audioZeroMs);
                        Log.i(TAG, "dance-music sync locked " + v.name
                                + " totalStartupMs=" + (nowMs() - prepStartMs));
                    }
                    // Attach optional Equalizer AFTER releasing servo barrier so Frame 0 is never delayed.
                    notifySessionStart(startedSid);

                    // One-shot DAC sync calibration ~250 ms in: cancels any residual AudioFlinger
                    // hardware DMA latency on all remaining beats of the dance.
                    if (isInitialSyncSong && !voiceStopReq && gen == playbackGen) {
                        if (!sleepInterruptibly(250L)) break;
                        calibrateSyncFromMediaPlayer(prepared, gen, sync);
                    }

                    // Determine effective end time: match VoiceStream's 90% full-song rule on the
                    // final track so 1x dances never clip off the last fraction of a second.
                    long effectiveEndMs = playUntil;
                    if (isLastSong && effectiveEndMs != Long.MAX_VALUE) {
                        int durMs = safeDurationMs(prepared);
                        if (durMs > 0 && v.boundMs >= (long) (durMs * FULL_SONG_MIN_RATIO)) {
                            long naturalEnd = v.startMs + (long) durMs + 800L;
                            if (naturalEnd > effectiveEndMs) effectiveEndMs = naturalEnd;
                        }
                    }

                    // Wait until scheduled end or natural completion.
                    while (gen == playbackGen && !voiceStopReq && !Thread.currentThread().isInterrupted()) {
                        synchronized (UbxPlayer.this) {
                            if (voicePlayer != prepared) break; // already completed or replaced
                        }
                        if (effectiveEndMs != Long.MAX_VALUE) {
                            long remain = sync.startMonoMs() + effectiveEndMs - nowMs();
                            if (remain <= 0L) break;
                            long step = Math.min(remain, 120L);
                            if (!sleepInterruptibly(step)) break;
                        } else {
                            if (!sleepInterruptibly(120L)) break;
                        }
                    }
                    stopVoiceAndNotify(gen);
                } else {
                    if (isInitialSyncSong) {
                        long idleRemMs = DirectChestController.remainingIdleSettleMs();
                        if (idleRemMs > 0L) {
                            long drainMs = idleRemMs + 50L;
                            Log.i(TAG, "waiting " + drainMs + "ms for Living Presence move to settle before stream start");
                            DirectChestController.claimExternalMotion(drainMs + AUDIO_PREPARE_TIMEOUT_MS);
                            if (!sleepInterruptibly(drainMs)) break;
                            if (gen != playbackGen || voiceStopReq || Thread.currentThread().isInterrupted()) break;
                        }
                    } else {
                        long wait = sync.startMonoMs() + v.startMs - nowMs();
                        if (wait > 0L && !sleepInterruptibly(wait)) break;
                        if (gen != playbackGen || voiceStopReq || Thread.currentThread().isInterrupted()) break;
                    }
                    Log.i(TAG, "voice plan " + v.name + " start=" + v.startMs
                            + " bound=" + v.boundMs + " speed=" + sp + " gen=" + gen);
                    VoiceStream vs = new VoiceStream();
                    synchronized (UbxPlayer.this) {
                        if (gen != playbackGen) break;
                        curStream = vs;
                        voiceSong = v.name;
                    }
                    Log.i(TAG, "voice stream " + v.name + " " + sp + "x");
                    long streamDeadline = (playUntil == Long.MAX_VALUE)
                            ? Long.MAX_VALUE
                            : (isInitialSyncSong
                                    ? (nowMs() + Math.max(0L, playUntil - v.startMs))
                                    : (sync.startMonoMs() + playUntil));
                    VoiceStream.StartCallback startCb = isInitialSyncSong
                            ? new VoiceStream.StartCallback() {
                                @Override public void onAudioReady(long audioStartMonoMs) {
                                    sync.releaseAt(audioStartMonoMs);
                                }
                            } : null;
                    try {
                        vs.play(v.file, sp, streamDeadline, new VoiceStream.StopFlag() {
                            @Override public boolean isStopped() {
                                return gen != playbackGen || voiceStopReq
                                        || Thread.currentThread().isInterrupted();
                            }
                        }, new VoiceStream.SessionListener() {
                            @Override public void onSessionStart(int sid) {
                                synchronized (UbxPlayer.this) {
                                    if (gen == playbackGen && curStream == vs) {
                                        activeVoiceSessionId = sid;
                                    }
                                }
                                notifySessionStart(sid);
                            }

                            @Override public void onSessionEnd(int sid) {
                                synchronized (UbxPlayer.this) {
                                    if (activeVoiceSessionId == sid) {
                                        activeVoiceSessionId = 0;
                                    }
                                }
                                notifySessionEnd(sid);
                            }
                        }, startCb);
                    } finally {
                        if (isInitialSyncSong && !sync.isReleased()) {
                            sync.releaseAt(nowMs());
                        }
                        // 只清自己那條 stream；舊線程收尾不可以停新一輪播放。
                        synchronized (UbxPlayer.this) {
                            if (curStream == vs) curStream = null;
                            if (gen == playbackGen) voiceSong = "";
                        }
                    }
                }
            }
        } finally {
            if (sync.waitsForAudio() && !sync.isReleased()) {
                sync.releaseAt(nowMs());
            }
            stopVoiceAndNotify(gen);
            Log.i(TAG, "voice end " + currentName);
        }
    }

    private static boolean sleepInterruptibly(long ms) {
        if (ms <= 0L) return true;
        try {
            Thread.sleep(ms);
            return true;
        } catch (InterruptedException e) {
            return false;
        }
    }

    private static void releaseQuietly(android.media.MediaPlayer mp) {
        if (mp == null) return;
        try { mp.release(); } catch (Exception ignore) {}
    }

    private int safeDurationMs(android.media.MediaPlayer mp) {
        synchronized (this) {
            if (voicePlayer != mp) return -1;
            try { return mp.getDuration(); } catch (Exception ignore) { return -1; }
        }
    }

    /**
     * Polls {@code mp.getCurrentPosition()} briefly right after {@code mp.start()} so servo
     * Frame 0 waits out AudioFlinger's initial sink open/prime latency (~40–130 ms on Android 5.1).
     */
    private long waitForMediaPlayerAudible(android.media.MediaPlayer mp, int gen) {
        long startCall = nowMs();
        int lastPos = 0;
        while (gen == playbackGen && !voiceStopReq && !Thread.currentThread().isInterrupted()
                && (nowMs() - startCall) < AUDIO_PIPELINE_WAIT_CAP_MS) {
            synchronized (this) {
                if (voicePlayer != mp) return nowMs();
                try {
                    lastPos = mp.getCurrentPosition();
                } catch (Exception ignore) {
                    return nowMs();
                }
            }
            if (lastPos > 0) {
                return nowMs() - Math.min(lastPos, 100L);
            }
            if (!sleepInterruptibly(4L)) return nowMs();
        }
        return nowMs() - Math.min(Math.max(lastPos, 0), 100L);
    }

    /** One-shot DAC clock lock ~250 ms into playback to remove any residual pipeline offset. */
    private void calibrateSyncFromMediaPlayer(android.media.MediaPlayer mp, int gen, SyncClock sync) {
        if (gen != playbackGen || voiceStopReq) return;
        int pos;
        synchronized (this) {
            if (voicePlayer != mp) return;
            try {
                if (!mp.isPlaying()) return;
                pos = mp.getCurrentPosition();
            } catch (Exception ignore) {
                return;
            }
        }
        if (pos > 50) {
            sync.adjustStartMonoMs(nowMs() - pos);
        }
    }

    private void stopVoiceAndNotify(int gen) {
        int endedSid;
        synchronized (this) {
            endedSid = stopVoiceLocked(gen);
        }
        notifySessionEnd(endedSid);
    }

    /** Prepares a MediaPlayer on STREAM_MUSIC ahead of the start barrier so start() is instant. */
    private android.media.MediaPlayer prepareMediaPlayer(VSong v, int gen) {
        if (v.file == null || !v.file.isFile()) {
            Log.w(TAG, "voice missing: " + v.name);
            return null;
        }
        android.media.MediaPlayer mp = null;
        try {
            mp = new android.media.MediaPlayer();
            mp.setAudioStreamType(AudioManager.STREAM_MUSIC);
            mp.setDataSource(v.file.getAbsolutePath());
            final android.media.MediaPlayer self = mp;
            mp.setOnCompletionListener(new android.media.MediaPlayer.OnCompletionListener() {
                @Override public void onCompletion(android.media.MediaPlayer mpc) {
                    int endedSid = 0;
                    synchronized (UbxPlayer.this) {
                        if (voicePlayer == self) {
                            try { self.release(); } catch (Exception ignore) {}
                            voicePlayer = null;
                            voiceSong = "";
                            endedSid = activeVoiceSessionId;
                            activeVoiceSessionId = 0;
                        }
                    }
                    notifySessionEnd(endedSid);
                }
            });
            mp.prepare();
            if (gen != playbackGen || voiceStopReq || Thread.currentThread().isInterrupted()) {
                releaseQuietly(mp);
                return null;
            }
            return mp;
        } catch (Exception e) {
            Log.w(TAG, "voice prepare failed " + v.name + ": " + e.getMessage());
            releaseQuietly(mp);
            return null;
        }
    }

    /** Starts an already-prepared MediaPlayer; returns audioSessionId (>=0) on success or -1 on abort/fail. */
    private int startPreparedMediaPlayer(android.media.MediaPlayer mp, VSong v, int gen) {
        int prevSid = 0;
        int startedSid = -1;
        synchronized (this) {
            if (gen != playbackGen || voiceStopReq) {
                releaseQuietly(mp);
                return -1;
            }
            prevSid = stopVoiceLocked(gen);
            try {
                mp.start();
                startedSid = mp.getAudioSessionId();
                voicePlayer = mp;
                activeVoiceSessionId = startedSid;
                voiceSong = v.name;
            } catch (Exception e) {
                Log.w(TAG, "voice start failed " + v.name + ": " + e.getMessage());
                releaseQuietly(mp);
                voiceSong = "";
                startedSid = -1;
            }
        }
        notifySessionEnd(prevSid);
        if (startedSid >= 0) {
            Log.i(TAG, "voice start " + v.name);
        }
        return startedSid;
    }

    private synchronized int stopVoiceLocked(int gen) {
        if (gen != playbackGen) return 0;
        VoiceStream vs = curStream;
        curStream = null;
        if (vs != null) vs.abort();
        voiceSong = "";
        int endedSid = activeVoiceSessionId;
        activeVoiceSessionId = 0;
        if (voicePlayer != null) {
            try {
                voicePlayer.stop();
            } catch (Exception ignored) {
                // 中途狀態 race，照 release，吞掉。
            }
            try {
                voicePlayer.release();
            } catch (Exception ignored) {
                // 忽略
            }
            voicePlayer = null;
        }
        return endedSid;
    }

    /** join 不可以在鎖內做：voiceLoop 尾 finally 與 OnCompletion 都要同一把鎖，
     * 握住鎖 join 會與收尾線程互等（帶聲 stop 卡足 2s）。先快照、解鎖 join、再回來清。 */
    private static void joinQuietly(Thread t) {
        if (t == null) return;
        try {
            t.join(2000);
        } catch (InterruptedException ignore) {
            // 忽略
        }
    }

    // ---- 按住連行（GaitWalker；放入 play 線程，所以 stop()／isPlaying() 搶佔語義照舊）----

    private volatile WalkSession walker;
    /** 最近一次 startWalk 的方向名（WALK_FWD／WALK_BACK）。 */
    private volatile String walkName = WALK_FWD;
    private volatile boolean walkImproved = false;

    /** 正在行（或最近一次）路的方向：{@link #WALK_FWD}／{@link #WALK_BACK}。 */
    public String walkName() {
        return walkName;
    }

    /** 當前／最近一次步態是否使用「改進步行」直接舵機 IK 引擎。 */
    public boolean isWalkImproved() {
        return walkImproved;
    }

    /**
     * 開始按住連行。已有普通播放／正在行路 → false（lastError 有原因）；
     * 例外：上一次行路已放手、正在收步，就截停它再起（連按不必等收步完）。
     *
     * @param leaseMs 0＝無租約（本機 key-up 可靠）；&gt;0＝超時未 {@link #beatWalk()} 即自動放手
     */
    public boolean startWalk(GaitProgram prog, DirectChestController chest, float speed, long leaseMs) {
        return startWalk(prog, chest, speed, leaseMs, WALK_FWD);
    }

    /** 行路名：{@link #WALK_FWD}（向前行）／{@link #WALK_BACK}（向後行）；同時是 currentName。 */
    public static final String WALK_FWD = "walk:fwd";
    public static final String WALK_BACK = "walk:back";

    /**
     * 與 {@link #startWalk(GaitProgram, DirectChestController, float, long)}，但可指定行路名
     * （方向）。名只是標籤（狀態／日誌用）；實際步態由傳入的 {@code prog} 決定。
     */
    public boolean startWalk(GaitProgram prog, DirectChestController chest, float speed, long leaseMs,
            String name) {
        WalkSession old = walker;
        if (old != null && old.isFinishing() && playThread != null && playThread.isAlive()) {
            stop(); // 不可以在 synchronized 內 stop()（join 會與收尾線程互等）
        }
        return startWalkLocked(prog, chest, speed, leaseMs,
                WALK_BACK.equals(name) ? WALK_BACK : WALK_FWD);
    }

    /**
     * 實驗性「改進步行」：實時 3D IK 直接舵機控制，支援前進／後退。
     */
    public boolean startImprovedWalk(DirectChestController chest, int[] lo20, int[] hi20,
            boolean backward, float speed, long leaseMs) {
        return startImprovedWalk(chest, lo20, hi20, backward, speed, leaseMs, false, null, null);
    }

    /**
     * 改進步行（完整版）：支援慢速加速度計防失誤步態、快速靜態循環步態，以及步中無縫切換。
     */
    public boolean startImprovedWalk(DirectChestController chest, int[] lo20, int[] hi20,
            boolean backward, float speed, long leaseMs, boolean fastStatic,
            ImprovedGaitWalker.AccelProvider accelProvider, Runnable onEnd) {
        return startImprovedWalk(chest, lo20, hi20, backward, speed, leaseMs,
                fastStatic, false, accelProvider, onEnd);
    }

    public boolean startImprovedWalk(DirectChestController chest, int[] lo20, int[] hi20,
            boolean backward, float speed, long leaseMs, boolean fastStatic, boolean safeWalk,
            ImprovedGaitWalker.AccelProvider accelProvider, Runnable onEnd) {
        WalkSession old = walker;
        Thread pt = playThread;
        if (old != null && old.isFinishing() && pt != null && pt.isAlive()) {
            try {
                pt.join(2500L);
            } catch (InterruptedException ie) {
                Thread.currentThread().interrupt();
            }
            if (pt.isAlive()) {
                stop();
            }
        }
        return startImprovedWalkLocked(chest, lo20, hi20, backward, speed, leaseMs,
                fastStatic, safeWalk, accelProvider, onEnd);
    }

    private synchronized boolean startWalkLocked(GaitProgram prog, final DirectChestController chest,
            float speed, long leaseMs, String name) {
        if (MotionLock.isLocked()) {
            lastError = "low battery motion lock";
            return false;
        }
        if ((playThread != null && playThread.isAlive())
                || (voiceThread != null && voiceThread.isAlive())) {
            lastError = "already playing " + currentName;
            return false;
        }
        if (prog == null || chest == null || !chest.isAvailable()) {
            lastError = "chest not available";
            return false;
        }
        stopReq = false;
        voiceStopReq = false;
        framesSent = 0;
        framesTotal = 0;
        currentName = name;
        walkName = name;
        walkImproved = false;
        lastError = "";
        voiceSong = "";
        final int gen = ++playbackGen;
        final GaitWalker w = new GaitWalker(prog, new GaitWalker.Sender() {
            @Override public boolean send(int[] angles, int timeMs) {
                try {
                    if (chest.playAllServos(angles, (short) timeMs)) {
                        poseTracker.update(angles); // 命令位姿追蹤（成功發送才記）
                        framesSent++;
                        return true;
                    }
                    Log.w(TAG, "walk send rejected (playAllServos=false)");
                } catch (Exception e) {
                    Log.w(TAG, "walk send failed: " + e.getMessage());
                }
                return false;
            }
        }, poseTracker.snapshot(), speed, leaseMs);
        w.setMinUpdateMs(GaitWalker.WALK_MIN_UPDATE_MS);   // 步態更新不快過 300ms（實機穩定性）
        w.setMoveOverlap(GaitWalker.WALK_MOVE_OVERLAP);
        walker = w;
        playThread = new Thread(new Runnable() {
            @Override public void run() {
                try {
                    w.run();
                } finally {
                    Log.i(TAG, "walk end reason=" + w.endReason() + " cycles=" + w.cycles()
                            + " gen=" + gen);
                }
            }
        }, "ubx-walk");
        playThread.setPriority(Math.min(Thread.MAX_PRIORITY, Thread.NORM_PRIORITY + 2));
        playThread.start();
        Log.i(TAG, "walk start speed=" + speed + "x lease=" + leaseMs + "ms");
        return true;
    }

    private synchronized boolean startImprovedWalkLocked(final DirectChestController chest,
            int[] lo20, int[] hi20, boolean backward, float speed, long leaseMs,
            boolean fastStatic, boolean safeWalk, ImprovedGaitWalker.AccelProvider accelProvider, final Runnable onEnd) {
        if (MotionLock.isLocked()) {
            lastError = "low battery motion lock";
            return false;
        }
        if ((playThread != null && playThread.isAlive())
                || (voiceThread != null && voiceThread.isAlive())) {
            lastError = "already playing " + currentName;
            return false;
        }
        if (chest == null || !chest.isAvailable()) {
            lastError = "chest not available";
            return false;
        }
        String name = backward ? WALK_BACK : WALK_FWD;
        stopReq = false;
        voiceStopReq = false;
        framesSent = 0;
        framesTotal = 0;
        currentName = name;
        walkName = name;
        walkImproved = true;
        lastError = "";
        voiceSong = "";
        final int gen = ++playbackGen;
        final ImprovedGaitWalker.AccelProvider effectiveAccelProvider =
                (accelProvider == null) ? null : new ImprovedGaitWalker.AccelProvider() {
                    @Override public double[] readAccel() {
                        double[] raw = accelProvider.readAccel();
                        if (raw == null || raw.length < 3) return raw;
                        int fTilt = forcedHeadTiltDeg;
                        if (fTilt > 140 && fTilt <= 155) {
                            // Compensate extra downward head pitch above ImprovedGaitWalker's +20 deg gaze clamp
                            // (140 deg) so Slow Accel Walk sees the exact true torso gravity vector.
                            double dRad = Math.toRadians(fTilt - 140.0);
                            double c = Math.cos(dRad);
                            double s = Math.sin(dRad);
                            double hx = -raw[1];
                            double hz = raw[2];
                            double hxComp = c * hx + s * hz;
                            double hzComp = -s * hx + c * hz;
                            return new double[] { raw[0], -hxComp, hzComp };
                        }
                        return raw;
                    }
                };
        final ImprovedGaitWalker w = new ImprovedGaitWalker(backward, new GaitWalker.Sender() {
            @Override public boolean send(int[] angles, int timeMs) {
                try {
                    if (chest.playAllServos(angles, (short) timeMs)) {
                        poseTracker.update(angles);
                        framesSent++;
                        return true;
                    }
                    Log.w(TAG, "improved walk send rejected (playAllServos=false)");
                } catch (Exception e) {
                    Log.w(TAG, "improved walk send failed: " + e.getMessage());
                }
                return false;
            }
        }, poseTracker.snapshot(), lo20, hi20, speed, leaseMs, fastStatic, effectiveAccelProvider);
        w.setSafeMode(safeWalk);
        w.setForcedHeadTiltDeg(forcedHeadTiltDeg);
        walker = w;
        playThread = new Thread(new Runnable() {
            @Override public void run() {
                chest.setQuietTx(true);
                try {
                    w.run();
                } finally {
                    chest.setQuietTx(false);
                    if (onEnd != null) {
                        try { onEnd.run(); } catch (Throwable ignored) {}
                    }
                    Log.i(TAG, "improved walk end reason=" + w.endReason() + " cycles=" + w.cycles()
                            + " gen=" + gen);
                }
            }
        }, "ubx-walk");
        playThread.setPriority(Math.min(Thread.MAX_PRIORITY, Thread.NORM_PRIORITY + 2));
        playThread.start();
        Log.i(TAG, "improved walk start dir=" + (backward ? "back" : "fwd")
                + " style=" + (safeWalk ? "safe_300ms" : (fastStatic ? "fast_static" : "slow_accel"))
                + " safeWalk=" + safeWalk
                + " speed=" + speed + "x lease=" + leaseMs + "ms build=safewalk-v1");
        return true;
    }

    /**
     * 通用長任務入口（ONNX policy 迴圈）：在 play 線程跑 {@code body}，所以 {@link #stop()} 搶佔
     * （interrupt＝硬停，舵機保持末位姿）與 {@link #isPlaying()} 判斷全部自動適用，與
     * {@link #startWalk} 一樣。{@code body} 必須響應 interrupt。已有播放／行路／配樂就回 false
     * （{@link #lastError()} 有原因）。
     */
    public synchronized boolean startTask(final String name, final Runnable body) {
        if (MotionLock.isLocked()) {
            lastError = "low battery motion lock";
            return false;
        }
        if ((playThread != null && playThread.isAlive())
                || (voiceThread != null && voiceThread.isAlive())) {
            lastError = "already playing " + currentName;
            return false;
        }
        if (body == null) {
            lastError = "no task body";
            return false;
        }
        stopReq = false;
        voiceStopReq = false;
        framesSent = 0;
        framesTotal = 0;
        currentName = name != null ? name : "task";
        walker = null;          // 不可以留下上一次的 GaitWalker，否則 isWalking() 會誤報
        lastError = "";
        voiceSong = "";
        final int gen = ++playbackGen;
        playThread = new Thread(new Runnable() {
            @Override public void run() {
                try {
                    body.run();
                } finally {
                    Log.i(TAG, "task end " + currentName + " gen=" + gen);
                }
            }
        }, "ubx-task");
        playThread.start();
        Log.i(TAG, "task start " + currentName);
        return true;
    }

    /** 正在行路？（含收步中；收步完線程結束即 false）。 */
    public boolean isWalking() {
        WalkSession w = walker;
        Thread t = playThread;
        return w != null && t != null && t.isAlive();
    }

    /** 行路已放手／收步中（此時再按會截停後重起）。 */
    public boolean isWalkFinishing() {
        WalkSession w = walker;
        return w != null && w.isFinishing();
    }

    /** 放手：優雅收步回站定（線程自己結束）。沒有正在行即 no-op。 */
    public void releaseWalk() {
        WalkSession w = walker;
        if (w != null) w.release();
    }

    /** 行路變速（即時、逐格平滑）。 */
    public void setWalkSpeed(float s) {
        WalkSession w = walker;
        if (w != null) w.setSpeed(s);
    }

    /** 租約續期。 */
    public void beatWalk() {
        WalkSession w = walker;
        if (w != null) w.beat();
    }

    public void setWalkLeaseMs(long ms) {
        WalkSession w = walker;
        if (w != null) w.setLeaseMs(ms);
    }

    /** Resumes an active ImprovedGaitWalker if release/lease expiry happened before standing started. */
    public boolean tryResumeWalk(long leaseMs, float speed) {
        WalkSession w = walker;
        if (isWalking() && w instanceof ImprovedGaitWalker) {
            return ((ImprovedGaitWalker) w).tryResumeHold(leaseMs, speed);
        }
        return false;
    }

    /** Live head gaze offset while walking with ImprovedGaitWalker (keeps eye contact in Follow Me / Soccer). */
    public void setWalkGazeOffset(double panDeg, double tiltDeg) {
        WalkSession w = walker;
        if (w instanceof ImprovedGaitWalker) {
            ((ImprovedGaitWalker) w).setGazeOffset(panDeg, tiltDeg);
        }
    }

    /** Switches Safe Walk (300 ms floor, zero overlap, steady neck) on an active ImprovedGaitWalker. */
    public void setWalkSafeMode(boolean safe) {
        WalkSession w = walker;
        if (w instanceof ImprovedGaitWalker) {
            ((ImprovedGaitWalker) w).setSafeMode(safe);
        }
    }

    /** Optional head-tilt lock (108..142 deg, or -1 to disable) applied during .ubx action playback (e.g., Soccer turns). */
    public void setForcedHeadTiltDeg(int deg) {
        int clean = (deg >= 108 && deg <= 142) ? deg : -1;
        this.forcedHeadTiltDeg = clean;
        WalkSession w = walker;
        if (w instanceof ImprovedGaitWalker) {
            ((ImprovedGaitWalker) w).setForcedHeadTiltDeg(clean);
        }
    }

    /** Seamlessly switch Slow Accel Walk <-> Fast Static Walk at the next flat-footed boundary. */
    public void setWalkFastStatic(boolean fast) {
        WalkSession w = walker;
        if (w instanceof ImprovedGaitWalker) {
            ((ImprovedGaitWalker) w).setFastStaticMode(fast);
        }
    }

    public boolean isWalkFastStaticActive() {
        WalkSession w = walker;
        return w instanceof ImprovedGaitWalker && ((ImprovedGaitWalker) w).isFastStaticActive();
    }

    public boolean isWalkAccelActive() {
        WalkSession w = walker;
        return isWalking() && w instanceof ImprovedGaitWalker && ((ImprovedGaitWalker) w).isAccelActiveNow();
    }

    public int walkAccelMistakes() {
        WalkSession w = walker;
        return (w instanceof ImprovedGaitWalker) ? ((ImprovedGaitWalker) w).getAccelMistakesDetected() : 0;
    }

    public int walkAccelCorrections() {
        WalkSession w = walker;
        return (w instanceof ImprovedGaitWalker) ? ((ImprovedGaitWalker) w).getAccelCorrections() : 0;
    }

    public double walkTiltDeg() {
        WalkSession w = walker;
        return (w instanceof ImprovedGaitWalker) ? ((ImprovedGaitWalker) w).getLastTiltDeg() : 0.0;
    }

    /** 行路狀態 JSON 片段（無行路時 walking=false）。 */
    public String walkStatusJson() {
        WalkSession w = walker;
        boolean walking = isWalking();
        String phase = "idle";
        if (walking && w != null) {
            switch (w.phase()) {
                case GaitWalker.PHASE_LEAD_IN: phase = "lead_in"; break;
                case GaitWalker.PHASE_WALKING: phase = "walking"; break;
                case GaitWalker.PHASE_STANDING: phase = "standing"; break;
                default: phase = "idle"; break;
            }
        }
        boolean fastActive = walking && isWalkFastStaticActive();
        boolean accelActive = isWalkAccelActive();
        double tiltDeg = Math.round(walkTiltDeg() * 10.0) / 10.0;
        return "\"walking\":" + walking
                + ",\"dir\":\"" + (WALK_BACK.equals(walkName) ? "back" : "fwd") + "\""
                + ",\"phase\":\"" + phase + "\""
                + ",\"speed\":" + (walking && w != null ? w.speed() : 0f)
                + ",\"cycles\":" + (walking && w != null ? w.cycles() : 0)
                + ",\"fastStaticActive\":" + fastActive
                + ",\"accelActive\":" + accelActive
                + ",\"accelMistakes\":" + walkAccelMistakes()
                + ",\"accelCorrections\":" + walkAccelCorrections()
                + ",\"tiltDeg\":" + tiltDeg
                + ",\"endReason\":\"" + (w != null && !walking ? esc(w.endReason()) : "") + "\"";
    }

    /** 停止播放（中斷雙線，停歌，舵機保持末位姿）。 */
    public void stop() {
        // 低電量運動鎖：正在蹲下的動作不給任何入口（全停／搶佔播放）打斷。
        synchronized (this) {
            if (MotionLock.isLocked() && !MotionLock.refusesPlay(currentName)
                    && playThread != null && playThread.isAlive()) {
                return;
            }
        }
        final Thread pt;
        final Thread vt;
        final int gen;
        int ended1 = 0;
        synchronized (this) {
            gen = playbackGen;
            stopReq = true;
            voiceStopReq = true;
            if (activeSync != null) activeSync.abort();
            // 先 abort 流（AudioTrack.write 阻塞時 interrupt 叫不醒，須 track.stop 鬆綁），再 join。
            if (playThread != null) playThread.interrupt();
            if (voiceThread != null) voiceThread.interrupt();
            ended1 = stopVoiceLocked(gen);
            pt = playThread;
            vt = voiceThread;
        }
        notifySessionEnd(ended1);
        joinQuietly(pt);
        joinQuietly(vt);
        int ended2 = 0;
        synchronized (this) {
            if (playThread == pt) playThread = null;
            if (voiceThread == vt) voiceThread = null;
            ended2 = stopVoiceLocked(gen);
        }
        notifySessionEnd(ended2);
    }

    /** 只停配樂（本地音樂等搶聲場景），舵機繼續。join 同樣不可以在鎖內（見 stop）。 */
    public void stopVoice() {
        final Thread vt;
        final int gen;
        int ended1 = 0;
        synchronized (this) {
            gen = playbackGen;
            voiceStopReq = true;
            if (activeSync != null && !activeSync.isReleased()) {
                activeSync.releaseAt(nowMs());
            }
            if (voiceThread != null) voiceThread.interrupt();
            ended1 = stopVoiceLocked(gen);
            vt = voiceThread;
        }
        notifySessionEnd(ended1);
        joinQuietly(vt);
        int ended2 = 0;
        synchronized (this) {
            if (voiceThread == vt) voiceThread = null;
            ended2 = stopVoiceLocked(gen);
        }
        notifySessionEnd(ended2);
    }

    public synchronized boolean isPlaying() {
        return (playThread != null && playThread.isAlive())
                || (voiceThread != null && voiceThread.isAlive());
    }

    public int sent() { return framesSent; }

    public int total() { return framesTotal; }

    public String name() { return currentName; }

    public String voice() { return voiceSong; }

    public String lastError() { return lastError; }

    /** /api/ubx/status 直接用的 JSON（調用方包一層 ok 即成）。 */
    public synchronized String statusJson() {
        boolean playing = (playThread != null && playThread.isAlive())
                || (voiceThread != null && voiceThread.isAlive());
        return "{\"ok\":true,\"playing\":" + playing
                + ",\"name\":\"" + esc(currentName) + "\""
                + ",\"sent\":" + framesSent + ",\"total\":" + framesTotal
                + ",\"voice\":\"" + esc(voiceSong) + "\""
                + ",\"speed\":" + speed
                + ",\"lastError\":\"" + esc(lastError) + "\"}";
    }

    private static String esc(String s) {
        if (s == null) return "";
        StringBuilder sb = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '\\': sb.append("\\\\"); break;
                case '"': sb.append("\\\""); break;
                case '\n': sb.append("\\n"); break;
                case '\r': sb.append("\\r"); break;
                case '\t': sb.append("\\t"); break;
                case '\b': sb.append("\\b"); break;
                case '\f': sb.append("\\f"); break;
                default:
                    if (c < 0x20) sb.append(String.format("\\u%04x", (int) c));
                    else sb.append(c);
                    break;
            }
        }
        return sb.toString();
    }
}
