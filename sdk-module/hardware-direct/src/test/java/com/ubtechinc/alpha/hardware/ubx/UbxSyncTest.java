package com.ubtechinc.alpha.hardware.ubx;

import java.io.File;
import java.io.FileOutputStream;
import java.util.Arrays;
import java.util.Collections;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Deterministic JVM unit tests for UbxPlayer action planning &amp; dance-to-music start sync.
 * Executed via {@code python3 scripts/test-ubx-sync.py}.
 */
public final class UbxSyncTest {

    private static int passed = 0;

    private static void check(boolean cond, String msg) {
        if (!cond) {
            throw new AssertionError("FAIL: " + msg);
        }
        passed++;
    }

    private static void checkEq(long actual, long expected, String msg) {
        if (actual != expected) {
            throw new AssertionError("FAIL: " + msg + " expected=" + expected + " actual=" + actual);
        }
        passed++;
    }

    private static File makeTempDir(String prefix) throws Exception {
        File dir = File.createTempFile(prefix, "");
        if (!dir.delete() || !dir.mkdirs()) {
            throw new IllegalStateException("Cannot create temp dir " + dir);
        }
        return dir;
    }

    private static void touch(File f) throws Exception {
        File p = f.getParentFile();
        if (p != null && !p.exists()) p.mkdirs();
        FileOutputStream fos = new FileOutputStream(f);
        try {
            fos.write(new byte[]{0x49, 0x44, 0x33}); // minimal ID3 bytes
        } finally {
            fos.close();
        }
    }

    private static void deleteTree(File f) {
        if (f == null || !f.exists()) return;
        if (f.isDirectory()) {
            File[] kids = f.listFiles();
            if (kids != null) {
                for (File k : kids) deleteTree(k);
            }
        }
        f.delete();
    }

    private static UbxFile.UbxServoFrame makeServo(int start, int end, int angle) {
        UbxFile.UbxServoFrame sf = new UbxFile.UbxServoFrame();
        sf.start = start;
        sf.end = end;
        sf.groupBytes = 160;
        Arrays.fill(sf.angles20, (byte) angle);
        return sf;
    }

    private static UbxFile.UbxServoFrame makeVoice(int start, int end, String music) {
        UbxFile.UbxServoFrame sf = new UbxFile.UbxServoFrame();
        sf.voice = true;
        sf.start = start;
        sf.end = end;
        sf.music = music;
        return sf;
    }

    /** 1. SyncClock barrier releases servo thread in lock-step with delayed audio prepare. */
    private static void testSyncClockBarrier() throws Exception {
        final UbxPlayer.SyncClock sync = new UbxPlayer.SyncClock(true);
        final AtomicLong servoWokeAt = new AtomicLong(-1L);
        final AtomicLong servoReceivedStart = new AtomicLong(-1L);

        Thread servoThread = new Thread(new Runnable() {
            @Override public void run() {
                try {
                    long start = sync.awaitStart(2_000L);
                    servoWokeAt.set(System.nanoTime() / 1_000_000L);
                    servoReceivedStart.set(start);
                } catch (InterruptedException ignored) {}
            }
        });
        servoThread.start();

        // Simulate MediaPlayer.prepare() + AudioFlinger warmup taking ~140ms
        Thread.sleep(140L);
        check(!sync.isReleased(), "SyncClock must still hold servo thread while audio prepares");

        long audioReadyMs = System.nanoTime() / 1_000_000L;
        sync.releaseAt(audioReadyMs);
        servoThread.join(1_000L);

        check(sync.isReleased(), "SyncClock should be released");
        checkEq(servoReceivedStart.get(), audioReadyMs, "Servo thread receives exact audioStartMonoMs");
        long wakeDelta = Math.abs(servoWokeAt.get() - audioReadyMs);
        check(wakeDelta <= 40L, "Servo thread wakes immediately after audio ready, delta=" + wakeDelta + "ms");
    }

    /** 2. SyncClock DAC adjustment applies valid ±26..350ms drift and rejects noise/spikes. */
    private static void testSyncClockAdjust() {
        UbxPlayer.SyncClock sync = new UbxPlayer.SyncClock(true);
        sync.releaseAt(10_000L);

        sync.adjustStartMonoMs(10_010L); // <= 25ms jitter ignored
        checkEq(sync.startMonoMs(), 10_000L, "Small <=25ms jitter ignored");

        sync.adjustStartMonoMs(10_180L); // valid 180ms DAC warmup shift applied
        checkEq(sync.startMonoMs(), 10_180L, "Valid 180ms DAC offset applied");

        sync.adjustStartMonoMs(10_900L); // > 350ms wild spike ignored
        checkEq(sync.startMonoMs(), 10_180L, "Wild >350ms spike rejected");
    }

    /** 3. SyncClock.abort immediately unblocks a waiting servo thread with -1. */
    private static void testSyncClockAbort() throws Exception {
        final UbxPlayer.SyncClock sync = new UbxPlayer.SyncClock(true);
        final AtomicLong res = new AtomicLong(999L);

        Thread t = new Thread(new Runnable() {
            @Override public void run() {
                try {
                    res.set(sync.awaitStart(5_000L));
                } catch (InterruptedException ignored) {}
            }
        });
        t.start();
        Thread.sleep(40L);
        long t0 = System.nanoTime() / 1_000_000L;
        sync.abort();
        t.join(1_000L);
        long elapsed = (System.nanoTime() / 1_000_000L) - t0;

        checkEq(res.get(), -1L, "Aborted SyncClock returns -1");
        check(elapsed <= 100L, "Aborted SyncClock wakes promptly, elapsed=" + elapsed + "ms");
    }

    private static void addBlock(UbxFile.UbxTrack tr, int blkE, int prevBlkE, int tickMs,
            UbxFile.UbxServoFrame... frames) {
        int startIdx = tr.frames.size();
        for (UbxFile.UbxServoFrame f : frames) tr.frames.add(f);
        int endIdx = tr.frames.size();

        tr.daAll.add(new int[]{blkE, 0, 0});
        tr.daSpans.add(new int[]{startIdx, endIdx});
        UbxFile.UbxKeyRow row = new UbxFile.UbxKeyRow();
        row.a = 0;
        row.d = 0;
        tr.blockRows.add(Collections.singletonList(row));
        tr.blockTicks.add(tickMs);
        tr.blockSubs.add(0);
        tr.blockLoops.add(null);

        if (prevBlkE < 0) {
            tr.leafRows.add(new int[]{-1, 0, blkE, 0});
        } else {
            tr.leafRows.add(new int[]{prevBlkE, 2, blkE, 0});
        }
    }

    /**
     * 4. Multi-block alignment:
     *    - Node 0 has 2000ms servos (no music)
     *    - Node 1 has dance servos (1000ms) + 60s song in the same block
     *    - Node 2 has 1500ms follow-up servos (no music)
     *    Verifies song starts at 2000ms (NOT 0ms!), AND Node 2 servos start at 3000ms (NOT delayed 60s!).
     */
    private static void testMultiBlockTimelineAlignment() throws Exception {
        File tmp = makeTempDir("ubx-plan-multi-");
        try {
            File ubxFile = new File(tmp, "dance.ubx");
            File mp3 = new File(new File(tmp, "dance"), "beat.mp3");
            touch(ubxFile);
            touch(mp3);

            UbxFile ubx = new UbxFile();
            ubx.timeBaseMs = 50; // 1 tick = 50ms

            UbxFile.UbxTrack tr = new UbxFile.UbxTrack();
            tr.id = 0;
            tr.timeBaseMs = 50;
            tr.musicName = "beat.mp3";

            // Node 0 (servo intro only): 40 ticks * 50ms = 2000ms
            addBlock(tr, 1, -1, 50, makeServo(20, 20, 100));
            // Node 1 (dance servo 1000ms + 60000ms song running in parallel)
            addBlock(tr, 2, 1, 50, makeVoice(1200, 0, "beat.mp3"), makeServo(10, 10, 140));
            // Node 2 (follow-up servo 1500ms while song continues)
            addBlock(tr, 3, 2, 50, makeServo(15, 15, 120));
            tr.leafRows.add(new int[]{3, 2, -2, 0});

            ubx.tracks.add(tr);

            UbxPlayer.PlaybackPlan plan = UbxPlayer.buildPlan(ubx, "dance.ubx", ubxFile, 1.0f);
            checkEq(plan.slots.size(), 3, "3 servo slots expected");
            checkEq(plan.vsongs.size(), 1, "1 song expected");

            checkEq(plan.slots.get(0).startMs, 0L, "Node 0 servo starts at 0ms");
            checkEq(plan.vsongs.get(0).startMs, 2_000L, "Song aligns with Node 0 servo end (2000ms)");
            checkEq(plan.slots.get(1).startMs, 2_000L, "Node 1 dance servo starts at 2000ms (with song)");
            checkEq(plan.slots.get(2).startMs, 3_000L, "Node 2 servo starts at 3000ms (NOT delayed 60s by song!)");
            checkEq(plan.totalServoMs, 4_500L, "Total servo duration = 4500ms");
        } finally {
            deleteTree(tmp);
        }
    }

    /**
     * 5. Silent voice lead-in frame (sf.music == null) followed by named track:
     *    Must NOT substitute tr.musicName into the silent lead-in frame!
     */
    private static void testSilentVoiceLeadInNotDuplicated() throws Exception {
        File tmp = makeTempDir("ubx-plan-silent-");
        try {
            File ubxFile = new File(tmp, "intro.ubx");
            File mp3 = new File(new File(tmp, "intro"), "song.mp3");
            touch(ubxFile);
            touch(mp3);

            UbxFile ubx = new UbxFile();
            ubx.timeBaseMs = 50;
            UbxFile.UbxTrack tr = new UbxFile.UbxTrack();
            tr.id = 0;
            tr.timeBaseMs = 50;
            tr.musicName = "song.mp3";

            addBlock(tr, 1, -1, 50,
                    makeVoice(20, 0, null),        // 1000ms silent lead-in
                    makeVoice(400, 0, "song.mp3")); // 20000ms song starting at 1000ms
            tr.leafRows.add(new int[]{1, 2, -2, 0});

            ubx.tracks.add(tr);

            UbxPlayer.PlaybackPlan plan = UbxPlayer.buildPlan(ubx, "intro.ubx", ubxFile, 1.0f);
            checkEq(plan.vsongs.size(), 1, "Only 1 song scheduled (silent lead-in not filled with track musicName)");
            checkEq(plan.vsongs.get(0).startMs, 1_000L, "Song starts after 1000ms silent lead-in");
            checkEq(plan.vsongs.get(0).boundMs, 20_000L, "Song bound is 20000ms");
        } finally {
            deleteTree(tmp);
        }
    }

    /**
     * 6. Slow moveMs > 32767ms (at 0.5x speed) must clamp to 30000ms instead of wrapping negative (short).
     *    Also tests boundMs fallback when sf.start == 0 but sf.end > 0 and case-insensitive MP3 lookup.
     */
    private static void testMoveMsClampAndZeroBoundFallback() throws Exception {
        File tmp = makeTempDir("ubx-plan-clamp-");
        try {
            File ubxFile = new File(tmp, "SLOW.UBX");
            File mp3 = new File(new File(tmp, "SLOW"), "Track.MP3");
            touch(ubxFile);
            touch(mp3);

            UbxFile ubx = new UbxFile();
            ubx.timeBaseMs = 50;
            UbxFile.UbxTrack tr = new UbxFile.UbxTrack();
            tr.id = 0;
            tr.timeBaseMs = 50;
            tr.musicName = "track.mp3"; // different case -> tests case-insensitive resolveVoiceFile

            // 400 ticks * 50ms = 20000ms at 1x -> 40000ms at 0.5x -> exceeds Short.MAX_VALUE (32767)!
            // Voice: start=0, end=200 -> boundMs must fall back to slotMs (20000ms at 0.5x), NOT 0ms!
            addBlock(tr, 1, -1, 50,
                    makeServo(400, 10, 120),
                    makeVoice(0, 200, "track.mp3"));
            tr.leafRows.add(new int[]{1, 2, -2, 0});

            ubx.tracks.add(tr);

            UbxPlayer.PlaybackPlan plan = UbxPlayer.buildPlan(ubx, "SLOW.UBX", ubxFile, 0.5f);
            checkEq(plan.slots.size(), 1, "1 servo slot");
            int mv = plan.slots.get(0).moveMs;
            check(mv >= 20 && mv <= 30000 && ((short) mv) > 0,
                    "moveMs clamped safely to positive short <= 30000, got " + mv);
            checkEq(mv, 30000, "40000ms moveMs clamps to 30000ms");

            checkEq(plan.vsongs.size(), 1, "Case-insensitive .UBX dir & .MP3 resolved");
            check(plan.vsongs.get(0).file.getName().equals("Track.MP3"), "Resolved Track.MP3 case-insensitively");
            checkEq(plan.vsongs.get(0).boundMs, 20_000L, "Zero sf.start boundMs falls back to positive slotMs");
        } finally {
            deleteTree(tmp);
        }
    }

    /** 7. SyncClock.resetStartMonoMs re-anchors t=0 cleanly after Living Presence drain. */
    private static void testSyncClockResetAfterIdleDrain() {
        UbxPlayer.SyncClock sync = new UbxPlayer.SyncClock(false);
        sync.resetStartMonoMs(50_000L);
        checkEq(sync.startMonoMs(), 50_000L, "resetStartMonoMs shifts non-audio-wait t=0 cleanly");
        sync.abort();
        sync.resetStartMonoMs(60_000L);
        checkEq(sync.startMonoMs(), 50_000L, "resetStartMonoMs ignored once aborted");
    }

    public static void main(String[] args) throws Exception {
        testSyncClockBarrier();
        testSyncClockAdjust();
        testSyncClockAbort();
        testMultiBlockTimelineAlignment();
        testSilentVoiceLeadInNotDuplicated();
        testMoveMsClampAndZeroBoundFallback();
        testSyncClockResetAfterIdleDrain();
        System.out.println("UbxSyncTest: " + passed + " checks passed.");
    }
}
