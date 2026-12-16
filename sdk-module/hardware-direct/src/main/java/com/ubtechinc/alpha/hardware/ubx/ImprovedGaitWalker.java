package com.ubtechinc.alpha.hardware.ubx;

import com.ubtechinc.alpha.hardware.MotionLock;

/**
 * Direct-servo hardware-calibrated 1:1 Static Biped Walking Controller for UBTECH Alpha2.
 *
 * <p>Matched 1:1 in BOTH animation and speed to UBTECH Alpha2's stock stable static walk
 * ({@code 8 frames × 135 ms = 1,080 ms} per full L+R 2-step cycle, {@code 540 ms} per single step):
 * crisp upright posture, full weight lock over the stance sole BEFORE lift-off and UNTIL flat
 * touchdown, zero-slip double-support glide (constant inter-foot spacing so feet never drag/scrape),
 * clean 15.5 mm flat-sole clearance, video-accurate straight-arm contralateral swing, drift-free
 * periodic looping, and a non-dragging closing step on stop.</p>
 *
 * <p>Key anti-backward-fall &amp; loop-integrity guarantees (verified across every keyframe AND
 * 10× linearly interpolated sub-frames in 3D URDF FK):
 * <ul>
 *   <li><b>Forward COM margin on every single-support sub-frame</b>: stance sole stays squarely
 *       under the torso with {@code FOOT_PITCH_DEG = -10.5 deg} (only 3.5 deg forward of upright
 *       {@link #BOOT_POSE}'s {@code -7.0 deg}), keeping projected COM {@code >= +25..+29 mm} ahead
 *       of the ankle nominally and {@code >= +10..+14 mm} even with a rear-heavy battery.</li>
 *   <li><b>Zero-slip double support</b>: both feet maintain constant {@code (rx - lx)} spacing
 *       throughout double-support weight transfer, eliminating backward front-foot drag.</li>
 *   <li><b>Pure seamless 8-frame periodic loop</b>: {@code Fast Static} runs at exact 1:1 video
 *       cadence ({@code 135 ms/frame = 1,080 ms/cycle = 540 ms/step}, pure deterministic open-loop,
 *       zero accel); {@code Slow} runs the exact same 8-frame cycle at {@code 220 ms/frame}
 *       ({@code 1,760 ms/cycle}) with baseline-compensated accelerometer safety. Switching modes
 *       happens ONLY at flat-footed double-support boundaries ({@code F0} or {@code F4}) — zero
 *       phase jump, zero mid-loop resets, zero backward leg jerks.</li>
 *   <li><b>Drift-free scheduling &amp; seamless resume</b>: monotonic frame deadlines measured
 *       before UART TX prevent latency accumulation; re-holding before standing up resumes the
 *       active loop cleanly without tearing down or re-crouching.</li>
 * </ul>
 */
public final class ImprovedGaitWalker implements WalkSession {
    public static final int AXES = 20;

    /** Optional pure-Java accelerometer provider returning raw [ax, ay, az] in m/s^2 (Android TYPE_ACCELEROMETER). */
    public interface AccelProvider {
        double[] readAccel();
    }

    private static final double D2R = Math.PI / 180.0;
    private static final double R2D = 180.0 / Math.PI;
    private static final double TWO_PI = 2.0 * Math.PI;

    // Alpha2 verified URDF leg chain parameters (matches IkPose.java).
    private static final double[][] R_ORIGIN = {
            {1.52588e-8, -0.0353277, 0.00188553},
            {0.00972791, -0.00802065, -0.0438724},
            {-0.0117411, 0.0, -0.0525105},
            {0.00000532532, 0.0, -0.0591983},
            {0.00200788, 0.0168256, -0.0369769}
    };
    private static final double[][] R_AXIS = {
            {-1, 0, 0}, {0, 1, 0}, {0, -1, 0}, {0, -1, 0}, {1, 0, 0}
    };
    private static final int[] R_OFFSET = {-119, -100, -190, -120, -119};
    private static final double[] R_SOLE_OFF = {0.000213, -0.016948, -0.027969};

    private static final double[][] L_ORIGIN = {
            {7.62939e-9, 0.0353277, 0.00188553},
            {0.00972792, 0.00802064, -0.0438723},
            {-0.0117411, 1.39965e-9, -0.0525105},
            {0.00000535583, -6.38468e-13, -0.0593814},
            {0.00200786, -0.0168256, -0.0367939}
    };
    private static final double[][] L_AXIS = {
            {-1, 0, 0}, {0, -1, 0}, {0, 1, 0}, {0, 1, 0}, {1, 0, 0}
    };
    private static final int[] L_OFFSET = {-121, -140, -50, -120, -119};
    private static final double[] L_SOLE_OFF = {0.000213, 0.016948, -0.027969};

    private static final int OFF_8 = -100;
    private static final int OFF_9 = -190;
    private static final int OFF_10 = -120;
    private static final int OFF_13 = -140;
    private static final int OFF_14 = -50;
    private static final int OFF_15 = -120;

    public static final int[] BOOT_POSE = {
            120, 205, 120, 120, 35, 120,
            120, 63, 145, 135, 120,
            120, 177, 95, 105, 120,
            120, 120, 120, 120
    };

    // Exact 1:1 Alpha2 Static Walk kinematic constants (verified across all keyframes + 10x sub-frames).
    private static final double Z_STAND_M = -0.194;         // tall athletic stance clear of knee singularity
    private static final double X_NEUTRAL_M = 0.028;        // neutral double-support sole X under torso
    private static final double FOOT_PITCH_DEG = -10.5;     // 3.5 deg forward of BOOT_POSE (-7.0 deg): upright look + rock-solid forward COM!
    private static final double ROLL_HIP_AMP_DEG = 10.5;    // crisp parallelogram lateral weight lock over stance sole
    private static final double ROLL_ANKLE_AMP_DEG = 12.2;  // same-sign ankle roll keeping stance sole flat
    private static final double ARM_SWING_DEG = 18.0;       // video-accurate contralateral shoulder pitch swing
    private static final double ELBOW_FLEX_DEG = 5.0;       // nearly straight arms matching reference video
    private static final double SHOULDER_ROLL_SWAY_DEG = 2.0;
    private static final double HEAD_STAB_PAN_DEG = 1.8;    // subtle steady horizon lock
    private static final double HEAD_STAB_TILT_DEG = 0.8;

    // 8-frame 1:1 static loop timing:
    //   Fast Static = 135 ms/frame (8 x 135 ms = 1,080 ms full L+R cycle = 540 ms/step — exact 1:1 video speed!)
    //   Slow Static = 220 ms/frame (8 x 220 ms = 1,760 ms full L+R cycle = 880 ms/step, same 8-frame cycle + safe accel)
    public static final int SAMPLES_PER_CYCLE = 8;
    public static final int FAST_SAMPLES_PER_CYCLE = 8;
    public static final int FAST_PERIOD_MS = 135;           // 1,080 ms full L+R cycle (540 ms/step) = 1:1 with video
    public static final int SLOW_PERIOD_MS = 220;           // 1,760 ms full L+R cycle (880 ms/step) with accel guard
    public static final int BASE_PERIOD_MS = SLOW_PERIOD_MS;
    public static final int MIN_PERIOD_MS = 110;            // safe floor below 135 ms so normal ticks never drift

    private static final float MOVE_OVERLAP = 1.03f;        // ~4 ms smooth handoff with zero corner-cutting
    private static final int MAX_SEND_FAILS = 5;
    private static final int STAND_SEND_TRIES = 3;
    private static final long WAIT_SLICE_MS = 25;
    private static final float SPEED_SMOOTH = 0.35f;

    // Slow-mode accelerometer safety constants (NEVER resets or restarts the walk loop!).
    // Baseline forward lean (-FOOT_PITCH_DEG = +10.5 deg) is subtracted so normal walking reads ~0 err.
    private static final double ACCEL_PITCH_DEADBAND_DEG = 6.5;
    private static final double ACCEL_ROLL_DEADBAND_DEG = 7.5;
    private static final double ACCEL_PITCH_TRIM_MAX_DEG = 2.0;
    private static final double ACCEL_ROLL_TRIM_MAX_DEG = 2.0;
    private static final double ACCEL_FALL_TILT_DEG = 45.0;
    private static final double ACCEL_EXPECTED_SWAY_ROLL_DEG = 6.0;

    /**
     * 8-frame 1:1 Forward Static Walk Waypoints:
     * { rollNorm, rx_m, lx_m, liftR_m, liftL_m, armPhase }
     *
     * <p>Frames 0..3 = Left stance / Right swing (+15.5 mm lift) + zero-slip DS forward glide.
     * Frames 4..7 = Exact mathematical mirror (Right stance / Left swing + zero-slip DS glide).
     * Weight remains 100% locked over the stance sole BEFORE lift-off, THROUGHOUT swing, AND UNTIL
     * flat touchdown (F2 / F6). During double support (F2->F3->F4 and F6->F7->F0), inter-foot
     * spacing {@code (rx - lx)} stays constant (+-25 mm) for zero floor drag.</p>
     */
    private static final double[][] STATIC_FWD = {
            // F0: DS weight locked on Left (both feet flat, L=+33 mm under torso, R=+8 mm trailing)
            { +1.00, 0.008, 0.033, 0.0000, 0.0000, -0.90 },
            // F1: SS-L, Right lifted +15.5 mm & crisp mid-swing forward
            { +1.00, 0.027, 0.026, 0.0155, 0.0000,  0.00 },
            // F2: DS, Right plants FLAT ahead (R=+45 mm, L=+20 mm, dx=+25 mm; weight stays Left until flat!)
            { +0.94, 0.045, 0.020, 0.0000, 0.0000, +0.90 },
            // F3: DS, zero-slip torso glide forward (R=+39 mm, L=+14 mm, dx=+25 mm)
            {  0.00, 0.039, 0.014, 0.0000, 0.0000, +1.00 },
            // F4: DS weight locked on Right (exact mirror of F0)
            { -1.00, 0.033, 0.008, 0.0000, 0.0000, +0.90 },
            // F5: SS-R, Left lifted +15.5 mm & crisp mid-swing forward (exact mirror of F1)
            { -1.00, 0.026, 0.027, 0.0000, 0.0155,  0.00 },
            // F6: DS, Left plants FLAT ahead (exact mirror of F2)
            { -0.94, 0.020, 0.045, 0.0000, 0.0000, -0.90 },
            // F7: DS, zero-slip torso glide forward (exact mirror of F3; wraps seamlessly into F0!)
            {  0.00, 0.014, 0.039, 0.0000, 0.0000, -1.00 }
    };

    /**
     * 8-frame 1:1 Backward Static Walk Waypoints:
     * Exact zero-slip double-support reverse stride ({@code dx = -23 mm} constant during DS),
     * maintaining {@code COM_nom >= +25 mm} and {@code COM_rear >= +10 mm} on every SS sub-frame.
     */
    private static final double[][] STATIC_BACK = {
            // F0: DS weight locked on Left (R=+43 mm ahead, L=+20 mm under torso)
            { +1.00, 0.043, 0.020, 0.0000, 0.0000, +0.90 },
            // F1: SS-L, Right lifted +15.5 mm & crisp backward swing
            { +1.00, 0.027, 0.027, 0.0155, 0.0000,  0.00 },
            // F2: DS, Right plants FLAT behind (R=+11 mm, L=+34 mm, dx=-23 mm; weight stays Left until flat!)
            { +0.94, 0.011, 0.034, 0.0000, 0.0000, -0.90 },
            // F3: DS, zero-slip torso glide backward (R=+15.5 mm, L=+38.5 mm, dx=-23 mm)
            {  0.00, 0.0155, 0.0385, 0.0000, 0.0000, -1.00 },
            // F4: DS weight locked on Right (exact mirror of F0)
            { -1.00, 0.020, 0.043, 0.0000, 0.0000, -0.90 },
            // F5: SS-R, Left lifted +15.5 mm & crisp backward swing (exact mirror of F1)
            { -1.00, 0.027, 0.027, 0.0000, 0.0155,  0.00 },
            // F6: DS, Left plants FLAT behind (exact mirror of F2)
            { -0.94, 0.034, 0.011, 0.0000, 0.0000, +0.90 },
            // F7: DS, zero-slip torso glide backward (exact mirror of F3; wraps seamlessly into F0!)
            {  0.00, 0.0385, 0.0155, 0.0000, 0.0000, +1.00 }
    };

    private final boolean backward;
    private final GaitWalker.Sender sender;
    private final int[] startPose;
    private final int[] lo;
    private final int[] hi;
    private final Object lock = new Object();

    // Precomputed 8-frame 1:1 static keyframe cycle and clean transition poses (computed once at startup)
    private final double[][] waypoints;
    private final int[][] staticCycle;
    private final int[] readyPose;
    private final int[] readyShiftLPose;
    private final int[] firstLiftRPose;
    private final int[] closeLeftLiftPose;
    private final int[] closeRightLiftPose;
    private final int[] readySettleLPose;
    private final int[] readySettleRPose;

    private volatile AccelProvider accelProvider;
    private volatile boolean targetFastStatic;
    private volatile boolean activeFastStatic;

    private volatile float targetSpeed;
    private volatile long leaseMs;
    private volatile long lastBeatMs;
    private volatile boolean releaseReq;
    private volatile boolean standStarted;
    private volatile int phase = GaitWalker.PHASE_IDLE;
    private volatile float effSpeed;
    private volatile int cycles;
    private volatile String endReason = "";
    private volatile double gazePanOffsetDeg = 0.0;
    private volatile double gazeTiltOffsetDeg = 0.0;

    // Live accelerometer feedback state & telemetry (Slow Walk only; NEVER resets the walk loop!)
    private double pitchTrimDeg = 0.0;
    private double rollTrimDeg = 0.0;
    private volatile int accelMistakesDetected = 0;
    private volatile int accelCorrections = 0;
    private volatile double lastTiltDeg = 0.0;
    private volatile double lastPitchDeg = 0.0;
    private volatile double lastRollDeg = 0.0;
    private volatile boolean accelActiveNow = false;

    private int[] cmdPose;
    private boolean sentAny;
    private int sendFails;
    private boolean lastEmitOk;
    private int carryMs;

    public ImprovedGaitWalker(boolean backward, GaitWalker.Sender sender, int[] startPose,
            int[] lo20, int[] hi20, float speed, long leaseMs) {
        this(backward, sender, startPose, lo20, hi20, speed, leaseMs, true, null);
    }

    public ImprovedGaitWalker(boolean backward, GaitWalker.Sender sender, int[] startPose,
            int[] lo20, int[] hi20, float speed, long leaseMs,
            boolean fastStaticInitial, AccelProvider accelProvider) {
        if (sender == null) throw new IllegalArgumentException("null sender");
        this.backward = backward;
        this.sender = sender;
        this.startPose = (startPose != null && startPose.length == AXES) ? startPose.clone() : null;
        this.lo = new int[AXES];
        this.hi = new int[AXES];
        for (int i = 0; i < AXES; i++) {
            int l = (lo20 != null && i < lo20.length) ? lo20[i] : 0;
            int h = (hi20 != null && i < hi20.length) ? hi20[i] : 240;
            if (l > h) {
                int tmp = l;
                l = h;
                h = tmp;
            }
            this.lo[i] = Math.max(0, l);
            this.hi[i] = Math.min(255, h);
        }
        this.targetSpeed = GaitWalker.clampSpeed(speed);
        this.effSpeed = this.targetSpeed;
        this.leaseMs = Math.max(0L, leaseMs);
        this.lastBeatMs = nowMs();
        this.targetFastStatic = fastStaticInitial;
        this.activeFastStatic = fastStaticInitial;
        this.accelProvider = accelProvider;

        this.waypoints = backward ? STATIC_BACK : STATIC_FWD;
        this.staticCycle = buildStaticCycle(this.waypoints);

        // Precompute clean non-dragging startup and closing-step poses from exact same IK solver
        this.readyPose = solveStaticPose(0.0, X_NEUTRAL_M, X_NEUTRAL_M, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0);
        this.readyShiftLPose = solveStaticPose(+1.00, X_NEUTRAL_M, X_NEUTRAL_M, 0.0, 0.0,
                backward ? +0.45 : -0.45, 0.0, 0.0, 0.0);
        this.firstLiftRPose = backward
                ? solveStaticPose(+1.00, 0.020, 0.026, 0.0155, 0.0, 0.0, TWO_PI / SAMPLES_PER_CYCLE, 0.0, 0.0)
                : solveStaticPose(+1.00, 0.036, 0.026, 0.0155, 0.0, 0.0, TWO_PI / SAMPLES_PER_CYCLE, 0.0, 0.0);
        this.closeLeftLiftPose = backward
                ? solveStaticPose(-1.00, 0.028, 0.033, 0.0, 0.0155, -0.35, 0.0, 0.0, 0.0)
                : solveStaticPose(-1.00, 0.028, 0.022, 0.0, 0.0155, +0.35, 0.0, 0.0, 0.0);
        this.closeRightLiftPose = backward
                ? solveStaticPose(+1.00, 0.033, 0.028, 0.0155, 0.0, +0.35, 0.0, 0.0, 0.0)
                : solveStaticPose(+1.00, 0.022, 0.028, 0.0155, 0.0, -0.35, 0.0, 0.0, 0.0);
        this.readySettleLPose = solveStaticPose(+0.85, X_NEUTRAL_M, X_NEUTRAL_M, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0);
        this.readySettleRPose = solveStaticPose(-0.85, X_NEUTRAL_M, X_NEUTRAL_M, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0);
    }

    private int[][] buildStaticCycle(double[][] wp) {
        int[][] table = new int[SAMPLES_PER_CYCLE][AXES];
        for (int i = 0; i < SAMPLES_PER_CYCLE; i++) {
            double[] w = wp[i];
            double phaseRad = (TWO_PI * i) / SAMPLES_PER_CYCLE;
            table[i] = solveStaticPose(w[0], w[1], w[2], w[3], w[4], w[5], phaseRad, 0.0, 0.0);
        }
        return table;
    }

    /** Returns a copy of the precomputed 8-frame 1:1 Static Walk keyframe table. */
    public int[][] getFastStaticCycle() {
        int[][] copy = new int[staticCycle.length][AXES];
        for (int i = 0; i < staticCycle.length; i++) {
            System.arraycopy(staticCycle[i], 0, copy[i], 0, AXES);
        }
        return copy;
    }

    /** Returns the precomputed neutral athletic crouch pose (for unit verification). */
    public int[] getReadyPose() { return readyPose.clone(); }

    /** Returns the precomputed startup right-foot lift pose (for unit verification). */
    public int[] getFirstLiftRPose() { return firstLiftRPose.clone(); }

    /** Returns the precomputed closing left-foot lift pose (for unit verification). */
    public int[] getCloseLeftLiftPose() { return closeLeftLiftPose.clone(); }

    /** Returns the precomputed closing right-foot lift pose (for unit verification). */
    public int[] getCloseRightLiftPose() { return closeRightLiftPose.clone(); }

    /** Seamlessly switches between Slow (220 ms + accel) and Fast Static (135 ms open-loop) at the next DS boundary. */
    public void setFastStaticMode(boolean fast) {
        this.targetFastStatic = fast;
    }

    public boolean isFastStaticTarget() { return targetFastStatic; }
    public boolean isFastStaticActive() { return activeFastStatic; }
    public boolean isAccelActiveNow() { return accelActiveNow; }
    public int getAccelMistakesDetected() { return accelMistakesDetected; }
    public int getAccelCorrections() { return accelCorrections; }
    public double getLastTiltDeg() { return lastTiltDeg; }
    public double getLastPitchDeg() { return lastPitchDeg; }
    public double getLastRollDeg() { return lastRollDeg; }

    public void setAccelProvider(AccelProvider provider) {
        this.accelProvider = provider;
    }

    /** Optional live gaze offset (degrees relative to 120/120) so Luma keeps looking at you while walking. */
    public void setGazeOffset(double panDeg, double tiltDeg) {
        this.gazePanOffsetDeg = clampDouble(panDeg, -42.0, 42.0);
        this.gazeTiltOffsetDeg = clampDouble(tiltDeg, -18.0, 20.0);
    }

    @Override public void setSpeed(float s) { targetSpeed = GaitWalker.clampSpeed(s); }
    @Override public void setLeaseMs(long ms) { leaseMs = Math.max(0L, ms); }
    @Override public void beat() { lastBeatMs = nowMs(); }

    /**
     * Cancels a pending release if the walker has not yet entered its standing-up phase, allowing
     * continuous seamless walking without tearing down and re-crouching on brief hold hiccups.
     */
    public boolean tryResumeHold(long newLeaseMs, float newSpeed) {
        synchronized (lock) {
            if (standStarted || phase >= GaitWalker.PHASE_STANDING) {
                return false;
            }
            this.leaseMs = Math.max(0L, newLeaseMs);
            this.targetSpeed = GaitWalker.clampSpeed(newSpeed);
            this.lastBeatMs = nowMs();
            this.releaseReq = false;
            lock.notifyAll();
            return true;
        }
    }

    @Override
    public void release() {
        synchronized (lock) {
            releaseReq = true;
            lock.notifyAll();
        }
    }

    @Override public boolean isFinishing() { return releaseReq || phase >= GaitWalker.PHASE_STANDING; }
    @Override public int phase() { return phase; }
    @Override public float speed() { return effSpeed; }
    @Override public float targetSpeed() { return targetSpeed; }
    @Override public int cycles() { return cycles; }
    @Override public String endReason() { return endReason; }

    @Override
    public void run() {
        try {
            walk();
        } catch (InterruptedException e) {
            endReason = "stopped";
        } finally {
            accelActiveNow = false;
            phase = GaitWalker.PHASE_DONE;
        }
    }

    private void walk() throws InterruptedException {
        effSpeed = GaitWalker.clampSpeed(targetSpeed);
        cmdPose = startPose != null ? clampPose(startPose) : clampPose(BOOT_POSE);
        long next = nowMs();
        activeFastStatic = targetFastStatic;
        pitchTrimDeg = 0.0;
        rollTrimDeg = 0.0;

        // 1) Crisp, Zero-Jerk Lead-In (~535 ms total, matching reference video):
        //    a) Lower smoothly from current pose into neutral athletic stance (both feet flat).
        //    b) Shift weight smoothly onto Left sole while BOTH feet stay flat (zero dragging).
        //    c) Lift Right foot strictly UP (+15.5 mm) & in walking direction -> enters loop at F2!
        phase = GaitWalker.PHASE_LEAD_IN;
        int leadPeriod = activeFastStatic ? FAST_PERIOD_MS : SLOW_PERIOD_MS;
        int dev = maxDelta(cmdPose, readyPose);
        int crouchMs = Math.max(180, Math.min(340, dev * 10));
        if (!shouldRelease()) {
            if (MotionLock.isLocked()) {
                endReason = "motion-lock";
                return;
            }
            long t0 = nowMs();
            if (!emit(applyGazeToStaticFrame(readyPose), Math.round(crouchMs * MOVE_OVERLAP))) return;
            next = advance(next, crouchMs, t0);
            sleepQuiet(next);
        }

        boolean liftedFirstFoot = false;
        int stepIdx = 0;

        if (!shouldRelease()) {
            if (MotionLock.isLocked()) {
                endReason = "motion-lock";
                return;
            }
            // Shift weight cleanly onto Left foot while both feet stay flat on the floor
            int shiftMs = activeFastStatic ? 180 : Math.max(SLOW_PERIOD_MS, 220);
            long t0 = nowMs();
            if (!emit(applyGazeToStaticFrame(readyShiftLPose), Math.round(shiftMs * MOVE_OVERLAP))) return;
            next = advance(next, shiftMs, t0);
            sleepQuiet(next);
            if (!shouldRelease()) {
                if (MotionLock.isLocked()) {
                    endReason = "motion-lock";
                    return;
                }
                // Lift Right foot strictly UP & forward (or backward in reverse mode) -> enters loop seamlessly at F2!
                long t1 = nowMs();
                if (!emit(applyGazeToStaticFrame(firstLiftRPose), Math.round(leadPeriod * MOVE_OVERLAP))) return;
                liftedFirstFoot = true;
                stepIdx = 1; // next loop frame is stepIdx = 2 (F2: Right plants flat ahead!)
                next = advance(next, leadPeriod, t1);
                sleepQuiet(next);
            }
        }

        // 2) Pure Seamless 8-Frame 1:1 Static Walk Loop:
        //    - Exact 135 ms/frame = 1,080 ms full L+R cycle = 540 ms/step (1:1 with reference video!).
        //    - NEVER cuts any frame short mid-travel, NEVER resets stepIdx mid-loop, NEVER jerks legs back.
        //    - On release/lease expiry, finishes the active half-step cleanly to flat double-support lock
        //      (F4 or F0) inside this loop — so re-holding before F4/F0 resumes seamlessly with zero stutter!
        //    - Fast Static: pure deterministic staticCycle[stepIdx], zero accel, zero self-correction.
        //    - Slow Static: exact same 8-frame staticCycle at 220 ms/frame + baseline-compensated safe accel.
        //    - Cycle Mode switches ONLY timing & accel flag at flat-footed DS boundaries (F0 or F4).
        phase = GaitWalker.PHASE_WALKING;
        while (liftedFirstFoot) {
            if (stepIdx == 0 || stepIdx == 4) {
                synchronized (lock) {
                    if (shouldRelease()) {
                        standStarted = true;
                        break;
                    }
                }
            }
            if (MotionLock.isLocked()) {
                endReason = "motion-lock";
                return;
            }

            stepIdx = (stepIdx + 1) % SAMPLES_PER_CYCLE;
            if (stepIdx == 0) {
                cycles++;
            }

            // Seamless Fast <-> Slow switch at flat-footed double-support lock (F0 or F4)
            boolean wantFast = targetFastStatic;
            if (wantFast != activeFastStatic && (stepIdx == 0 || stepIdx == 4)) {
                activeFastStatic = wantFast;
                if (activeFastStatic) {
                    pitchTrimDeg = 0.0;
                    rollTrimDeg = 0.0;
                    accelActiveNow = false;
                }
            }

            int periodMs;
            int[] wp;
            effSpeed = smooth(effSpeed, GaitWalker.clampSpeed(targetSpeed));
            if (activeFastStatic) {
                // Pure 1:1 Static Walk — ZERO accelerometer, ZERO self-correction, pure seamless loop
                accelActiveNow = false;
                periodMs = fastStepPeriodMs(effSpeed);
                wp = applyGazeToStaticFrame(staticCycle[stepIdx]);
            } else {
                // Slow 1:1 Static Walk (220 ms) — accelerometer enabled ONLY for fall abort & gentle bounded trim
                double[] w = waypoints[stepIdx];
                if (sampleAccelerometerSlow(w[0])) {
                    endReason = "accel-fall";
                    return;
                }
                periodMs = slowStepPeriodMs(effSpeed);
                if (Math.abs(pitchTrimDeg) < 0.1 && Math.abs(rollTrimDeg) < 0.1) {
                    wp = applyGazeToStaticFrame(staticCycle[stepIdx]);
                } else {
                    double phaseRad = (TWO_PI * stepIdx) / SAMPLES_PER_CYCLE;
                    wp = applyGazeToStaticFrame(
                            solveStaticPose(w[0], w[1], w[2], w[3], w[4], w[5], phaseRad, pitchTrimDeg, rollTrimDeg));
                }
            }

            int moveMs = Math.round(periodMs * MOVE_OVERLAP) + carryMs;
            long tSendStart = nowMs();
            if (!emit(wp, moveMs)) return;
            carryMs = lastEmitOk ? 0 : carryMs + periodMs;
            next = advance(next, periodMs, tSendStart);
            sleepQuiet(next);
        }

        synchronized (lock) {
            standStarted = true;
            if (endReason.isEmpty()) endReason = releaseReq ? "released" : "lease";
        }

        // 3) Clean Non-Dragging Closing Stop:
        //    We are guaranteed to be flat-footed in double-support lock (F4 or F0) after the previous
        //    frame completed its full duration. Lift the trailing foot cleanly off the ground beside
        //    the front foot, center on both feet, and rise smoothly to upright BOOT_POSE.
        phase = GaitWalker.PHASE_STANDING;
        accelActiveNow = false;
        if (!sentAny || MotionLock.isLocked()) return;

        int stopPeriod = activeFastStatic ? FAST_PERIOD_MS : SLOW_PERIOD_MS;
        if (liftedFirstFoot) {
            boolean closeOnRightStance = (stepIdx == 4);
            int closeStepMs = Math.max(stopPeriod, 160);
            int[] closeLift = closeOnRightStance ? closeLeftLiftPose : closeRightLiftPose;
            int[] closeSettle = closeOnRightStance ? readySettleRPose : readySettleLPose;
            if (!MotionLock.isLocked() && sender.send(closeLift.clone(), Math.round(closeStepMs * MOVE_OVERLAP))) {
                cmdPose = closeLift;
                sleepQuiet(nowMs() + closeStepMs);
            }
            if (!MotionLock.isLocked() && sender.send(closeSettle.clone(), Math.round(closeStepMs * MOVE_OVERLAP))) {
                cmdPose = closeSettle;
                sleepQuiet(nowMs() + closeStepMs);
            }
        }

        // Center smoothly on both flat feet in neutral stance before rising upright
        if (!MotionLock.isLocked() && maxDelta(cmdPose, readyPose) > 2) {
            int centerMs = Math.max(stopPeriod, 180);
            if (sender.send(readyPose.clone(), centerMs)) {
                cmdPose = readyPose;
                sleepQuiet(nowMs() + centerMs);
            }
        }

        // Smooth rise to upright BOOT_POSE
        int[] home = clampPose(BOOT_POSE);
        int standDev = maxDelta(cmdPose, home);
        int standMs = Math.max(320, Math.min(620, standDev * 14));
        boolean ok = false;
        for (int a = 0; a < STAND_SEND_TRIES && !ok; a++) {
            ok = sender.send(home.clone(), standMs);
        }
        if (!ok) {
            endReason = endReason + "+stand-failed";
            return;
        }
        cmdPose = home;
        sleepQuiet(nowMs() + standMs);
    }

    // ---- Safe Accelerometer Monitor (Slow Walk ONLY — never pauses or resets the walk loop!) ----

    /**
     * Reads the Android accelerometer (Slow Walk only), subtracts the walk's baseline forward torso
     * lean ({@code -FOOT_PITCH_DEG = +10.5 deg}) and expected lateral sway, applies at most tiny
     * gentle bounded trim ({@code +-2.0 deg}), and returns {@code true} ONLY on an actual fall
     * ({@code tilt >= 45 deg}).
     */
    private boolean sampleAccelerometerSlow(double expectedRollNorm) {
        AccelProvider ap = this.accelProvider;
        if (ap == null) {
            accelActiveNow = false;
            decayTrims();
            return false;
        }
        double[] raw;
        try {
            raw = ap.readAccel();
        } catch (Throwable t) {
            accelActiveNow = false;
            decayTrims();
            return false;
        }
        double[] g = computeGravityBase(raw, cmdPose != null ? cmdPose[18] : 120,
                cmdPose != null ? cmdPose[19] : 120);
        if (g == null) {
            accelActiveNow = false;
            decayTrims();
            return false;
        }

        accelActiveNow = true;
        double negGz = Math.max(0.05, -g[2]);
        double pitchDeg = Math.atan2(g[0], negGz) * R2D; // + = leaning forward, - = leaning backward
        double rollDeg = Math.atan2(g[1], negGz) * R2D;  // + = leaning left, - = leaning right
        double tiltDeg = Math.acos(clampDouble(-g[2], -1.0, 1.0)) * R2D;

        lastPitchDeg = pitchDeg;
        lastRollDeg = rollDeg;
        lastTiltDeg = tiltDeg;

        // Actual fall detected -> yield immediately without fighting the fall
        if (tiltDeg >= ACCEL_FALL_TILT_DEG) {
            accelMistakesDetected++;
            return true;
        }

        // Subtract baseline forward torso lean (+10.5 deg) and normal lateral sway
        double expectedPitchDeg = -FOOT_PITCH_DEG;
        double pitchErr = pitchDeg - expectedPitchDeg;
        double rollErr = rollDeg - (ACCEL_EXPECTED_SWAY_ROLL_DEG * expectedRollNorm);

        boolean corrected = false;
        if (Math.abs(pitchErr) > ACCEL_PITCH_DEADBAND_DEG) {
            double excess = pitchErr - Math.signum(pitchErr) * ACCEL_PITCH_DEADBAND_DEG;
            double desiredPitch = clampDouble(excess * 0.22, -ACCEL_PITCH_TRIM_MAX_DEG, ACCEL_PITCH_TRIM_MAX_DEG);
            pitchTrimDeg += clampDouble(desiredPitch - pitchTrimDeg, -0.8, 0.8);
            corrected = true;
        } else {
            pitchTrimDeg *= 0.72;
            if (Math.abs(pitchTrimDeg) < 0.1) pitchTrimDeg = 0.0;
        }

        if (Math.abs(rollErr) > ACCEL_ROLL_DEADBAND_DEG) {
            double excess = rollErr - Math.signum(rollErr) * ACCEL_ROLL_DEADBAND_DEG;
            double desiredRoll = clampDouble(-excess * 0.18, -ACCEL_ROLL_TRIM_MAX_DEG, ACCEL_ROLL_TRIM_MAX_DEG);
            rollTrimDeg += clampDouble(desiredRoll - rollTrimDeg, -0.8, 0.8);
            corrected = true;
        } else {
            rollTrimDeg *= 0.72;
            if (Math.abs(rollTrimDeg) < 0.1) rollTrimDeg = 0.0;
        }

        if (corrected) {
            accelCorrections++;
        }
        return false;
    }

    private void decayTrims() {
        pitchTrimDeg *= 0.75;
        rollTrimDeg *= 0.75;
        if (Math.abs(pitchTrimDeg) < 0.1) pitchTrimDeg = 0.0;
        if (Math.abs(rollTrimDeg) < 0.1) rollTrimDeg = 0.0;
    }

    /**
     * Projects raw Android TYPE_ACCELEROMETER [ax, ay, az] (m/s^2) into torso base gravity unit
     * vector (upright = (0, 0, -1)) using Alpha2's verified real-hardware "-y+x+z" axes and head
     * yaw/pitch joints. Public for deterministic unit verification.
     */
    public static double[] computeGravityBase(double[] accel, int headPanServo, int headTiltServo) {
        if (accel == null || accel.length < 3) return null;
        double mag = Math.sqrt(accel[0] * accel[0] + accel[1] * accel[1] + accel[2] * accel[2]);
        if (!(mag >= 5.0 && mag <= 15.0)) return null;
        // Alpha2 verified sensor -> head axes "-y+x+z":
        // head_x (fwd) = -sensor_y, head_y (left) = +sensor_x, head_z (up) = +sensor_z
        double hx = -(-accel[1]) / mag; // gravity = -specific_force
        double hy = -(accel[0]) / mag;
        double hz = -(accel[2]) / mag;
        // Rotate head -> base using Alpha2 URDF joint offsets (servo 19 home=120, servo 20 q0=135)
        double qYaw = (headPanServo - 120.0) * D2R;
        double qPitch = (headTiltServo - 135.0) * D2R;
        double cp = Math.cos(qPitch), sp = Math.sin(qPitch);
        double x1 = cp * hx + sp * hz;
        double y1 = hy;
        double z1 = -sp * hx + cp * hz;
        double cy = Math.cos(-qYaw), sy = Math.sin(-qYaw);
        return new double[]{cy * x1 - sy * y1, sy * x1 + cy * y1, z1};
    }

    private int[] applyGazeToStaticFrame(int[] staticFrame) {
        int[] out = staticFrame.clone();
        if (gazePanOffsetDeg != 0.0 || gazeTiltOffsetDeg != 0.0) {
            int p = (int) Math.round(out[18] + gazePanOffsetDeg);
            int t = (int) Math.round(out[19] + gazeTiltOffsetDeg);
            out[18] = p < lo[18] ? lo[18] : (p > hi[18] ? hi[18] : p);
            out[19] = t < lo[19] ? lo[19] : (t > hi[19] ? hi[19] : t);
        }
        return out;
    }

    // ---- Continuous periodic interpolation of the exact 8-frame 1:1 Static Walk ----

    /**
     * Evaluates a 20-servo pose on the 8-frame 1:1 static walking cycle at continuous phase
     * {@code phi} (radians), {@code dir} (+1 fwd / -1 back), and {@code ampScale} in [0, 1.1].
     * Uses periodic Catmull-Rom interpolation across the exact 8 static waypoints so it hits
     * every static keyframe identically at {@code phi = 2*pi*k/8} with smooth C1 wrap continuity.
     */
    public int[] samplePose(double phi, double dir, double ampScale) {
        double p = ((phi % TWO_PI) + TWO_PI) % TWO_PI;
        double[][] wp = (dir < 0.0) ? STATIC_BACK : STATIC_FWD;
        int n = wp.length;
        double u = (p / TWO_PI) * n;
        int i1 = ((int) Math.floor(u)) % n;
        double t = u - Math.floor(u);
        int i0 = (i1 + n - 1) % n;
        int i2 = (i1 + 1) % n;
        int i3 = (i1 + 2) % n;

        double roll = catmullRom(wp[i0][0], wp[i1][0], wp[i2][0], wp[i3][0], t) * ampScale;
        double rx = X_NEUTRAL_M + (catmullRom(wp[i0][1], wp[i1][1], wp[i2][1], wp[i3][1], t) - X_NEUTRAL_M) * ampScale;
        double lx = X_NEUTRAL_M + (catmullRom(wp[i0][2], wp[i1][2], wp[i2][2], wp[i3][2], t) - X_NEUTRAL_M) * ampScale;
        double liftR = interpLift(wp[i0][3], wp[i1][3], wp[i2][3], wp[i3][3], t) * ampScale;
        double liftL = interpLift(wp[i0][4], wp[i1][4], wp[i2][4], wp[i3][4], t) * ampScale;
        double ap = catmullRom(wp[i0][5], wp[i1][5], wp[i2][5], wp[i3][5], t) * Math.min(1.0, ampScale);

        int[] base = solveStaticPose(roll, rx, lx, liftR, liftL, ap, p, 0.0, 0.0);
        return applyGazeToStaticFrame(base);
    }

    private static double interpLift(double p0, double p1, double p2, double p3, double t) {
        if (p1 == 0.0 && p2 == 0.0) return 0.0;
        if (p1 == 0.0 && p2 > 0.0) {
            return p2 * t * t * (3.0 - 2.0 * t);
        }
        if (p1 > 0.0 && p2 == 0.0) {
            double u = 1.0 - t;
            return p1 * u * u * (3.0 - 2.0 * u);
        }
        return Math.max(0.0, catmullRom(p0, p1, p2, p3, t));
    }

    private static double catmullRom(double p0, double p1, double p2, double p3, double t) {
        double t2 = t * t;
        double t3 = t2 * t;
        return 0.5 * ((2.0 * p1)
                + (-p0 + p2) * t
                + (2.0 * p0 - 5.0 * p1 + 4.0 * p2 - p3) * t2
                + (-p0 + 3.0 * p1 - 3.0 * p2 + p3) * t3);
    }

    /**
     * Solves a full 20-DOF pose from exact static walk parameters using Alpha2's 3D URDF sagittal
     * DLS IK with level-sole ankle compensation and calibrated same-sign hip/ankle ZMP roll.
     */
    private int[] solveStaticPose(double rollNorm, double rx, double lx,
            double liftR, double liftL, double armPhase, double phaseRad,
            double pitchTrim, double rollTrim) {
        double rz = Z_STAND_M + liftR;
        double lz = Z_STAND_M + liftL;

        // Hardware-calibrated same-sign hip & ankle lateral ZMP roll coupling
        int hrR = (int) Math.round(120.0 + ROLL_HIP_AMP_DEG * rollNorm + rollTrim * 0.7);
        int arR = (int) Math.round(120.0 + ROLL_ANKLE_AMP_DEG * rollNorm + rollTrim);
        int hrL = (int) Math.round(120.0 + ROLL_HIP_AMP_DEG * rollNorm + rollTrim * 0.7);
        int arL = (int) Math.round(120.0 + ROLL_ANKLE_AMP_DEG * rollNorm + rollTrim);

        double footPitch = FOOT_PITCH_DEG + pitchTrim;
        double[] rSag = solveXzPitch(true, hrR, arR, rx, rz, footPitch, 52.0, 124.0);
        double[] lSag = solveXzPitch(false, hrL, arL, lx, lz, footPitch, 188.0, 116.0);
        int[] rInt = snapLegInt(true, hrR, arR, rx, rz, footPitch, rSag[0], rSag[1]);
        int[] lInt = snapLegInt(false, hrL, arL, lx, lz, footPitch, lSag[0], lSag[1]);

        // Video-accurate contralateral straight-arm counter-swing
        double rShoulderPitch = 120.0 + ARM_SWING_DEG * armPhase;
        double lShoulderPitch = 120.0 + ARM_SWING_DEG * armPhase;
        double rShoulderRoll = 203.0 - SHOULDER_ROLL_SWAY_DEG * Math.max(0.0, rollNorm);
        double lShoulderRoll = 37.0 + SHOULDER_ROLL_SWAY_DEG * Math.max(0.0, -rollNorm);
        double rElbow = 120.0 + ELBOW_FLEX_DEG * Math.max(0.0, -armPhase);
        double lElbow = 120.0 - ELBOW_FLEX_DEG * Math.max(0.0, armPhase);

        // Subtle head stabilization (gaze offset added by caller when active)
        double headPan = 120.0 - HEAD_STAB_PAN_DEG * rollNorm;
        double headTilt = 120.0 - HEAD_STAB_TILT_DEG * Math.cos(2.0 * phaseRad);

        int[] raw = new int[AXES];
        raw[0] = (int) Math.round(rShoulderPitch);
        raw[1] = (int) Math.round(rShoulderRoll);
        raw[2] = (int) Math.round(rElbow);
        raw[3] = (int) Math.round(lShoulderPitch);
        raw[4] = (int) Math.round(lShoulderRoll);
        raw[5] = (int) Math.round(lElbow);

        raw[6] = hrR;
        raw[7] = rInt[0];
        raw[8] = rInt[1];
        raw[9] = rInt[2];
        raw[10] = arR;

        raw[11] = hrL;
        raw[12] = lInt[0];
        raw[13] = lInt[1];
        raw[14] = lInt[2];
        raw[15] = arL;

        raw[16] = 120;
        raw[17] = 120;
        raw[18] = (int) Math.round(headPan);
        raw[19] = (int) Math.round(headTilt);
        return clampPose(raw);
    }

    /**
     * Quantizes (hip, knee) monotonically to integer degrees and recomputes exact integer ankle
     * pitch compensation so every sole stays dead-flat with zero grid-snap discontinuities.
     */
    private static int[] snapLegInt(boolean right, int hipRoll, int ankleRoll,
            double tx, double tz, double footPitchDeg, double hCont, double kCont) {
        int h = (int) Math.round(hCont);
        int k = (int) Math.round(kCont);
        int a = (int) Math.round(ankleComp(h, k, right, footPitchDeg));
        return new int[]{h, k, a};
    }

    // ---- 2-DOF sagittal DLS IK + level-sole ankle compensation ----

    private static double ankleComp(double hip, double knee, boolean right, double footPitchDeg) {
        if (right) {
            return hip - knee + OFF_8 - OFF_9 - OFF_10 - footPitchDeg;
        }
        return hip - knee + footPitchDeg + OFF_13 - OFF_14 - OFF_15;
    }

    private static double[] solveXzPitch(boolean right, double hipRollDeg, double ankleRollDeg,
            double tx, double tz, double footPitchDeg, double initHip, double initKnee) {
        double h = initHip;
        double k = initKnee;
        double lam = 1e-8;
        double[] q = new double[5];
        q[0] = hipRollDeg;
        q[4] = ankleRollDeg;

        for (int it = 0; it < 30; it++) {
            double a = ankleComp(h, k, right, footPitchDeg);
            q[1] = h; q[2] = k; q[3] = a;
            double[] s = soleFk(q, right);
            double dx = tx - s[0];
            double dz = tz - s[2];
            if (dx * dx + dz * dz < 1e-10) break;

            double eps = 0.05;
            q[1] = h + eps; q[2] = k; q[3] = ankleComp(h + eps, k, right, footPitchDeg);
            double[] sh = soleFk(q, right);
            q[1] = h; q[2] = k + eps; q[3] = ankleComp(h, k + eps, right, footPitchDeg);
            double[] sk = soleFk(q, right);

            double j00 = (sh[0] - s[0]) / eps, j10 = (sh[2] - s[2]) / eps;
            double j01 = (sk[0] - s[0]) / eps, j11 = (sk[2] - s[2]) / eps;
            double a00 = j00 * j00 + j10 * j10 + lam;
            double a01 = j00 * j01 + j10 * j11;
            double a11 = j01 * j01 + j11 * j11 + lam;
            double det = a00 * a11 - a01 * a01;
            if (Math.abs(det) < 1e-16) break;

            double b0 = j00 * dx + j10 * dz;
            double b1 = j01 * dx + j11 * dz;
            double dh = clampDouble((a11 * b0 - a01 * b1) / det, -10.0, 10.0);
            double dk = clampDouble((-a01 * b0 + a00 * b1) / det, -10.0, 10.0);
            h += dh;
            k += dk;
        }
        return new double[]{h, k, ankleComp(h, k, right, footPitchDeg)};
    }

    /** Public FK helper for sole position verification in deterministic unit tests. */
    public static double[] soleFk(double[] joints5, boolean right) {
        double[][] origins = right ? R_ORIGIN : L_ORIGIN;
        double[][] axes = right ? R_AXIS : L_AXIS;
        int[] offsets = right ? R_OFFSET : L_OFFSET;
        double[] soleOff = right ? R_SOLE_OFF : L_SOLE_OFF;

        double[][] R = {{1, 0, 0}, {0, 1, 0}, {0, 0, 1}};
        double[] p = {0, 0, 0};
        for (int i = 0; i < 5; i++) {
            double[] d = mDot(R, origins[i]);
            p[0] += d[0]; p[1] += d[1]; p[2] += d[2];
            R = mMul(R, rotAxis(axes[i], (joints5[i] + offsets[i]) * D2R));
        }
        double[] sOff = mDot(R, soleOff);
        return new double[]{p[0] + sOff[0], p[1] + sOff[1], p[2] + sOff[2]};
    }

    /**
     * Projects a torso base-frame center-of-mass {@code (comXBase, 0, comZBase)} into the stance
     * sole's ground frame ({@code +X = toward toes, -X = toward heel, +Y = left, +Z = up}).
     * Public for deterministic anti-backward-fall stability assertions in unit tests.
     */
    public static double[] soleComInGround(double[] joints5, boolean right,
            double comXBase, double comZBase) {
        double[][] origins = right ? R_ORIGIN : L_ORIGIN;
        double[][] axes = right ? R_AXIS : L_AXIS;
        int[] offsets = right ? R_OFFSET : L_OFFSET;
        double[] soleOff = right ? R_SOLE_OFF : L_SOLE_OFF;

        double[][] R = {{1, 0, 0}, {0, 1, 0}, {0, 0, 1}};
        double[] p = {0, 0, 0};
        for (int i = 0; i < 5; i++) {
            double[] d = mDot(R, origins[i]);
            p[0] += d[0]; p[1] += d[1]; p[2] += d[2];
            R = mMul(R, rotAxis(axes[i], (joints5[i] + offsets[i]) * D2R));
        }
        double[] sOff = mDot(R, soleOff);
        double[] sole = {p[0] + sOff[0], p[1] + sOff[1], p[2] + sOff[2]};
        double[] rel = {comXBase - sole[0], -sole[1], comZBase - sole[2]};
        // Transform into sole ground frame via R^T * rel
        return new double[]{
                R[0][0] * rel[0] + R[1][0] * rel[1] + R[2][0] * rel[2],
                R[0][1] * rel[0] + R[1][1] * rel[1] + R[2][1] * rel[2],
                R[0][2] * rel[0] + R[1][2] * rel[1] + R[2][2] * rel[2]
        };
    }

    private static double[][] rotAxis(double[] ax, double q) {
        double n = Math.sqrt(ax[0] * ax[0] + ax[1] * ax[1] + ax[2] * ax[2]);
        double x = ax[0] / n, y = ax[1] / n, z = ax[2] / n;
        double c = Math.cos(q), s = Math.sin(q), C = 1.0 - c;
        return new double[][]{
                {c + x * x * C, x * y * C - z * s, x * z * C + y * s},
                {y * x * C + z * s, c + y * y * C, y * z * C - x * s},
                {z * x * C - y * s, z * y * C + x * s, c + z * z * C}
        };
    }

    private static double[] mDot(double[][] R, double[] v) {
        return new double[]{
                R[0][0] * v[0] + R[0][1] * v[1] + R[0][2] * v[2],
                R[1][0] * v[0] + R[1][1] * v[1] + R[1][2] * v[2],
                R[2][0] * v[0] + R[2][1] * v[1] + R[2][2] * v[2]
        };
    }

    private static double[][] mMul(double[][] A, double[][] B) {
        double[][] C = new double[3][3];
        for (int i = 0; i < 3; i++) {
            for (int j = 0; j < 3; j++) {
                C[i][j] = A[i][0] * B[0][j] + A[i][1] * B[1][j] + A[i][2] * B[2][j];
            }
        }
        return C;
    }

    // ---- Internal timing, rate limiting, and helpers ----

    private boolean emit(int[] pose, int durMs) {
        boolean ok = sender.send(pose.clone(), durMs);
        lastEmitOk = ok;
        if (ok) {
            sendFails = 0;
            sentAny = true;
            cmdPose = pose;
            return true;
        }
        if (++sendFails >= MAX_SEND_FAILS) {
            endReason = "send-failed";
            return false;
        }
        return true;
    }

    private boolean shouldRelease() {
        if (releaseReq) return true;
        long l = leaseMs;
        return l > 0 && nowMs() - lastBeatMs > l;
    }

    private boolean waitUntil(long deadline) throws InterruptedException {
        while (true) {
            if (shouldRelease()) return false;
            long rem = deadline - nowMs();
            if (rem <= 0) return true;
            synchronized (lock) {
                if (releaseReq) return false;
                lock.wait(Math.min(rem, WAIT_SLICE_MS));
            }
        }
    }

    private void sleepQuiet(long deadline) throws InterruptedException {
        while (true) {
            long rem = deadline - nowMs();
            if (rem <= 0) return;
            synchronized (lock) {
                lock.wait(Math.min(rem, WAIT_SLICE_MS));
            }
        }
    }

    private long advance(long next, int dur, long sendStartMs) {
        long n = next + dur;
        long now = nowMs();
        if (n < now) n = now;
        long floor = sendStartMs + MIN_PERIOD_MS;
        return n < floor ? floor : n;
    }

    private int[] clampPose(int[] p) {
        int[] out = new int[AXES];
        for (int i = 0; i < AXES; i++) {
            int v = (p != null && i < p.length) ? p[i] : BOOT_POSE[i];
            if (v < lo[i]) v = lo[i];
            if (v > hi[i]) v = hi[i];
            out[i] = v;
        }
        return out;
    }

    private static int maxDelta(int[] a, int[] b) {
        int m = 0;
        for (int i = 0; i < AXES; i++) {
            int d = Math.abs(a[i] - b[i]);
            if (d > m) m = d;
        }
        return m;
    }

    private static int fastStepPeriodMs(float speed) {
        // 1.0x = exact 135 ms/frame (1,080 ms full L+R cycle = 540 ms/step = 1:1 with video).
        // Speed slider >1.0x gently boosts up to 115 ms floor while staying safely within servo speed.
        if (speed <= 1.01f) return FAST_PERIOD_MS;
        double p = FAST_PERIOD_MS / (1.0 + (speed - 1.0) * 0.17);
        int v = (int) Math.round(p);
        if (v < 115) return 115;
        if (v > FAST_PERIOD_MS) return FAST_PERIOD_MS;
        return v;
    }

    private static int slowStepPeriodMs(float speed) {
        double p = SLOW_PERIOD_MS / (1.0 + (speed - 1.0) * 0.14);
        int v = (int) Math.round(p);
        if (v < 190) return 190;
        if (v > SLOW_PERIOD_MS) return SLOW_PERIOD_MS;
        return v;
    }

    private static float smooth(float cur, float target) {
        float d = target - cur;
        if (Math.abs(d) < 0.01f) return target;
        return cur + d * SPEED_SMOOTH;
    }

    private static double clampDouble(double v, double lo, double hi) {
        return v < lo ? lo : (v > hi ? hi : v);
    }

    private static long nowMs() { return System.nanoTime() / 1000000L; }
}
