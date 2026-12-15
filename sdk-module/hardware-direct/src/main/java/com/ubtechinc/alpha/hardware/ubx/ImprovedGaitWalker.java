package com.ubtechinc.alpha.hardware.ubx;

import com.ubtechinc.alpha.hardware.MotionLock;

/**
 * Direct-servo hardware-calibrated walking controller for UBTECH Alpha2 with two distinct,
 * seamlessly switchable walking engines:
 *
 * <ul>
 *   <li><b>Slow Balanced Walk (default, {@code 370 ms/frame})</b>: preserves the exact verified
 *       3D IK stability envelope ({@code X_BASE_M = 0.044 m}, {@code LIFT_HEIGHT_M = 0.018 m},
 *       same-sign hip/ankle ZMP roll coupling, forward-only half-step start, phase-aligned closing
 *       stop) at a calm ~370 ms motor-correction cadence, with <b>real Android Accelerometer
 *       feedback enabled</b> to detect pitch/roll mistakes or stumbles and gently self-correct.</li>
 *   <li><b>Fast Static Walk ({@code 300 ms/frame})</b>: a pure open-loop precomputed 8-frame
 *       static loop ({@code 2.40 s} full L+R cycle) with <b>zero accelerometer feedback and zero
 *       self-correction</b> — nothing fancy, deterministic, brisk, and seamless across wrap.</li>
 *   <li><b>Seamless In-Phase Switching (Cycle Mode)</b>: calling {@link #setFastStaticMode(boolean)}
 *       while walking switches cleanly at the next flat-footed double-support boundary
 *       ({@code phi = 0} or {@code pi}) without stopping or standing up.</li>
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

    // Real-hardware-verified Alpha2 stability envelope (PRESERVED EXACTLY — do not alter!).
    private static final double X_BASE_M = 0.044;          // +44 mm puts CG squarely over sole center
    private static final double Z_STAND_M = -0.199;        // stable athletic stance (close to BOOT -213 mm)
    private static final double STEP_AMP_M = 0.016;        // 32 mm symmetric stride (+28..+60 mm, never behind heel!)
    private static final double LIFT_HEIGHT_M = 0.018;     // 18 mm clean vertical clearance (~3x stock UBX walk)
    private static final double PELVIS_BOB_M = 0.0012;     // subtle smooth vertical weight rhythm
    private static final double ROLL_HIP_AMP_DEG = 10.2;   // matches walk_fwd.json 110..130 deg hip roll
    private static final double ROLL_ANKLE_AMP_DEG = 14.2; // matches walk_fwd.json same-sign 106..134 deg ankle roll
    private static final double FOOT_PITCH_DEG = -8.5;     // matches walk_fwd.json -8.5 deg torso-sole balance
    private static final double ARM_SWING_DEG = 12.0;      // balanced anti-phase shoulder counter-torque
    private static final double ELBOW_FLEX_FWD_DEG = 8.5;
    private static final double ELBOW_EXTEND_BACK_DEG = 2.0;
    private static final double SHOULDER_ROLL_SWAY_DEG = 2.5;
    private static final double WRIST_SWING_DEG = 3.0;
    private static final double HEAD_STAB_PAN_DEG = 2.4;
    private static final double HEAD_STAB_TILT_DEG = 1.4;

    // Slow Balanced Walk cadence (~370 ms motor-correction window; NOT snail speed: 4.44 s full L+R cycle)
    public static final int SLOW_PERIOD_MS = 370;
    public static final int BASE_PERIOD_MS = SLOW_PERIOD_MS;
    public static final int MIN_PERIOD_MS = GaitWalker.WALK_MIN_UPDATE_MS; // 300 ms chest-board floor
    public static final int SAMPLES_PER_CYCLE = 12;        // 12 * 370 ms = 4.44 s full L+R cycle (exact 30 deg steps)
    private static final double STEP_PHI_RAD = TWO_PI / SAMPLES_PER_CYCLE;

    // Fast Static Walk cadence (pure static 8-frame open-loop loop: 8 * 300 ms = 2.40 s full L+R cycle)
    public static final int FAST_PERIOD_MS = GaitWalker.WALK_MIN_UPDATE_MS; // 300 ms crisp static loop
    public static final int FAST_SAMPLES_PER_CYCLE = 8;    // 8 * 300 ms = 2.40 s full L+R cycle (~1.85x faster)

    private static final float MOVE_OVERLAP = 1.04f;       // clean handoff without command backlog
    private static final int MAX_SLEW_PER_TICK = 24;       // steady, stall-free servo speed
    private static final int MAX_SEND_FAILS = 5;
    private static final int STAND_SEND_TRIES = 3;
    private static final long WAIT_SLICE_MS = 40;
    private static final float SPEED_SMOOTH = 0.35f;

    // Single-support lift window in normalized half-cycle [0, pi]:
    private static final double LIFT_START_RAD = 0.12 * Math.PI;
    private static final double LIFT_END_RAD = 0.88 * Math.PI;
    private static final double LIFT_SPAN_RAD = LIFT_END_RAD - LIFT_START_RAD;

    // Accelerometer balance-mistake detection thresholds (ONLY active during Slow Walk!)
    // Matches Alpha2 real-hardware verified sensor->head axes: "-y+x+z" (Alpha2PolicyIo.DEFAULT_ACCEL_AXES).
    private static final double ACCEL_PITCH_DEADBAND_DEG = 4.5;
    private static final double ACCEL_ROLL_DEADBAND_DEG = 5.5;
    private static final double ACCEL_PITCH_TRIM_MAX_DEG = 3.2;
    private static final double ACCEL_ROLL_TRIM_MAX_DEG = 2.8;
    private static final double ACCEL_STUMBLE_PITCH_DEG = 15.0;
    private static final double ACCEL_STUMBLE_ROLL_DEG = 16.0;
    private static final double ACCEL_STUMBLE_TILT_DEG = 19.0;
    private static final double ACCEL_IMMEDIATE_STUMBLE_DEG = 23.0;
    private static final double ACCEL_RECOVERED_TILT_DEG = 10.5;
    private static final double ACCEL_FALL_TILT_DEG = 42.0;
    private static final double ACCEL_EXPECTED_SWAY_ROLL_DEG = 5.5;

    private final boolean backward;
    private final GaitWalker.Sender sender;
    private final int[] startPose;
    private final int[] lo;
    private final int[] hi;
    private final Object lock = new Object();

    // Precomputed pure static open-loop keyframe cycle for Fast Walk (zero self-correction!)
    private final int[][] fastStaticCycle;

    private volatile AccelProvider accelProvider;
    private volatile boolean targetFastStatic;
    private volatile boolean activeFastStatic;

    private volatile float targetSpeed;
    private volatile long leaseMs;
    private volatile long lastBeatMs;
    private volatile boolean releaseReq;
    private volatile int phase = GaitWalker.PHASE_IDLE;
    private volatile float effSpeed;
    private volatile int cycles;
    private volatile String endReason = "";
    private volatile double gazePanOffsetDeg = 0.0;
    private volatile double gazeTiltOffsetDeg = 0.0;

    // Live accelerometer feedback state & telemetry (Slow Walk only)
    private double pitchTrimDeg = 0.0;
    private double rollTrimDeg = 0.0;
    private int consecutiveStumbleTicks = 0;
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
        this(backward, sender, startPose, lo20, hi20, speed, leaseMs, false, null);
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
        this.fastStaticCycle = buildFastStaticCycle(backward ? -1.0 : 1.0);
    }

    /**
     * Precomputes the fixed static open-loop keyframe table for Fast Static Walk once.
     * Nothing dynamic, no accelerometer, no self-correction — just a clean seamless loop.
     */
    private int[][] buildFastStaticCycle(double dir) {
        int[][] table = new int[FAST_SAMPLES_PER_CYCLE][AXES];
        for (int i = 0; i < FAST_SAMPLES_PER_CYCLE; i++) {
            double phi = (TWO_PI * i) / FAST_SAMPLES_PER_CYCLE;
            table[i] = evaluatePoseWithTrim(
                    phi,
                    rollWave(phi),
                    strideWave(phi),
                    smoothLiftArc(phi),
                    smoothLiftArc(phi - Math.PI),
                    dir,
                    1.0,
                    0.0,
                    0.0);
        }
        return table;
    }

    /** Returns a copy of the precomputed Fast Static Walk keyframe table (for deterministic verification). */
    public int[][] getFastStaticCycle() {
        int[][] copy = new int[fastStaticCycle.length][AXES];
        for (int i = 0; i < fastStaticCycle.length; i++) {
            System.arraycopy(fastStaticCycle[i], 0, copy[i], 0, AXES);
        }
        return copy;
    }

    /** Seamlessly switches between Slow Accel Walk (false) and Fast Static Walk (true) at the next flat-footed boundary. */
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
        final double dir = backward ? -1.0 : 1.0;
        long next = nowMs();
        activeFastStatic = targetFastStatic;
        pitchTrimDeg = 0.0;
        rollTrimDeg = 0.0;
        consecutiveStumbleTicks = 0;

        // 1) Gentle crouch lead-in: settle smoothly into neutral centered athletic stance
        //    (both feet side-by-side at X = +44 mm, Z = -199 mm, roll = 0).
        phase = GaitWalker.PHASE_LEAD_IN;
        int[] readyPose = evaluatePoseWithTrim(0.0, 0.0, 0.0, 0.0, 0.0, dir, 0.0, 0.0, 0.0);
        int dev = maxDelta(cmdPose, readyPose);
        int crouchSteps = dev <= 4 ? 1 : 2;
        int crouchPeriod = activeFastStatic ? FAST_PERIOD_MS : SLOW_PERIOD_MS;
        int crouchStepMs = Math.max(crouchPeriod, Math.min(480, Math.max(340, dev * 18) / crouchSteps));
        int[] basePose = cmdPose.clone();
        for (int s = 1; s <= crouchSteps && !shouldRelease(); s++) {
            if (MotionLock.isLocked()) {
                endReason = "motion-lock";
                return;
            }
            double u = (double) s / crouchSteps;
            int[] wp = lerpPose(basePose, readyPose, quintic(u));
            if (!emit(wp, Math.round(crouchStepMs * MOVE_OVERLAP))) return;
            next = advance(next, crouchStepMs, nowMs());
            if (!waitUntil(next)) break;
        }

        // 2) Clean forward-only half-step startup (phi: 0 -> pi):
        //    Weight shifts cleanly onto Left foot while Right foot lifts and steps ONLY FORWARD
        //    from 0 -> +STEP_AMP (never dragging backward on startup).
        int stepIdx = 0;  // Slow index 0..11
        int fastIdx = 0;  // Fast static index 0..7
        double currentStrideR = 0.0;
        final int halfStepsSlow = SAMPLES_PER_CYCLE / 2;       // 6
        final int halfStepsFast = FAST_SAMPLES_PER_CYCLE / 2;  // 4
        final int startHalfSteps = activeFastStatic ? halfStepsFast : halfStepsSlow;

        for (int s = 1; s <= startHalfSteps && !shouldRelease(); s++) {
            if (MotionLock.isLocked()) {
                endReason = "motion-lock";
                return;
            }
            effSpeed = smooth(effSpeed, GaitWalker.clampSpeed(targetSpeed));
            double phi = (Math.PI * s) / startHalfSteps;
            if (activeFastStatic) {
                fastIdx = s;
                stepIdx = (s * SAMPLES_PER_CYCLE) / FAST_SAMPLES_PER_CYCLE;
            } else {
                stepIdx = s;
                fastIdx = (s * FAST_SAMPLES_PER_CYCLE) / SAMPLES_PER_CYCLE;
            }
            double rollNorm = rollWave(phi);
            double liftR = smoothLiftArc(phi);
            double liftL = smoothLiftArc(phi - Math.PI);
            currentStrideR = 0.5 * (1.0 - Math.cos(phi));
            double upperScale = quintic((double) s / startHalfSteps);

            int periodMs;
            int[] target;
            if (activeFastStatic) {
                // Fast static mode: NO accelerometer reads, NO self-correction
                accelActiveNow = false;
                periodMs = FAST_PERIOD_MS;
                target = evaluatePoseWithTrim(phi, rollNorm, currentStrideR, liftR, liftL, dir, upperScale, 0.0, 0.0);
            } else {
                // Slow balanced mode: ~370 ms motor-correction window + accelerometer enabled
                AccelAction act = sampleAccelerometerSlow(rollNorm);
                if (act.fallDetected) {
                    endReason = "accel-fall";
                    return;
                }
                if (act.stumblePause) {
                    if (!performStumbleStabilize(readyPose, currentStrideR, dir)) return;
                    currentStrideR = 0.0;
                    stepIdx = 0;
                    fastIdx = 0;
                    next = nowMs();
                    break;
                }
                periodMs = slowStepPeriodMs(effSpeed) + act.extraSettleMs;
                target = evaluatePoseWithTrim(phi, rollNorm, currentStrideR, liftR, liftL,
                        dir, upperScale, pitchTrimDeg, rollTrimDeg);
            }

            int[] wp = slewLimit(cmdPose, target, MAX_SLEW_PER_TICK);
            int moveMs = Math.round(periodMs * MOVE_OVERLAP) + carryMs;
            if (!emit(wp, moveMs)) return;
            carryMs = lastEmitOk ? 0 : carryMs + periodMs;
            next = advance(next, periodMs, nowMs());
            if (!waitUntil(next)) break;
        }

        // 3) Continuous walking loop:
        //    - In Slow Walk: exact 12-frame stability cycle (~370 ms/frame) + live accelerometer mistake detection.
        //    - In Fast Static Walk: pure precomputed 8-frame static loop (300 ms/frame), ZERO self-correction.
        //    - Switching between Slow & Fast happens cleanly at flat-footed double-support (phi = 0 or pi)
        //      so the robot NEVER stops, NEVER stands up, and NEVER glitches mid-stride!
        phase = GaitWalker.PHASE_WALKING;
        while (!shouldRelease()) {
            if (MotionLock.isLocked()) {
                endReason = "motion-lock";
                return;
            }

            // Check for seamless flat-footed double-support mode transition (Slow <-> Fast Static)
            boolean wantFast = targetFastStatic;
            if (wantFast != activeFastStatic) {
                boolean atBoundary = activeFastStatic
                        ? (fastIdx == 0 || fastIdx == halfStepsFast)
                        : (stepIdx == 0 || stepIdx == halfStepsSlow);
                if (atBoundary) {
                    boolean atPi = activeFastStatic ? (fastIdx == halfStepsFast) : (stepIdx == halfStepsSlow);
                    activeFastStatic = wantFast;
                    if (activeFastStatic) {
                        fastIdx = atPi ? halfStepsFast : 0;
                        pitchTrimDeg = 0.0;
                        rollTrimDeg = 0.0;
                        consecutiveStumbleTicks = 0;
                        accelActiveNow = false;
                    } else {
                        stepIdx = atPi ? halfStepsSlow : 0;
                    }
                }
            }

            if (activeFastStatic) {
                // ---- FAST STATIC WALK: pure static open-loop loop, NO accelerometer, NO self-correction ----
                accelActiveNow = false;
                fastIdx = (fastIdx + 1) % FAST_SAMPLES_PER_CYCLE;
                if (fastIdx == 0) {
                    cycles++;
                }
                stepIdx = (fastIdx * SAMPLES_PER_CYCLE) / FAST_SAMPLES_PER_CYCLE;
                double phi = (TWO_PI * fastIdx) / FAST_SAMPLES_PER_CYCLE;
                currentStrideR = strideWave(phi);
                int[] staticFrame = fastStaticCycle[fastIdx];
                int[] wp = applyGazeToStaticFrame(staticFrame);
                int periodMs = FAST_PERIOD_MS;
                int moveMs = Math.round(periodMs * MOVE_OVERLAP) + carryMs;
                if (!emit(wp, moveMs)) return;
                carryMs = lastEmitOk ? 0 : carryMs + periodMs;
                next = advance(next, periodMs, nowMs());
                if (!waitUntil(next)) break;
            } else {
                // ---- SLOW BALANCED WALK: ~370 ms cadence + Accelerometer enabled for mistake detection ----
                effSpeed = smooth(effSpeed, GaitWalker.clampSpeed(targetSpeed));
                int nextIdx = (stepIdx + 1) % SAMPLES_PER_CYCLE;
                double nextPhi = nextIdx * STEP_PHI_RAD;
                double nextRollNorm = rollWave(nextPhi);

                AccelAction act = sampleAccelerometerSlow(nextRollNorm);
                if (act.fallDetected) {
                    endReason = "accel-fall";
                    return;
                }
                if (act.stumblePause) {
                    if (!performStumbleStabilize(readyPose, currentStrideR, dir)) return;
                    // Resume cleanly from flat-footed double-support
                    currentStrideR = 0.0;
                    stepIdx = 0;
                    fastIdx = 0;
                    next = nowMs();
                    continue;
                }

                stepIdx = nextIdx;
                if (stepIdx == 0) {
                    cycles++;
                }
                fastIdx = (stepIdx * FAST_SAMPLES_PER_CYCLE) / SAMPLES_PER_CYCLE;
                currentStrideR = strideWave(nextPhi);
                int[] target = evaluatePoseWithTrim(
                        nextPhi,
                        nextRollNorm,
                        currentStrideR,
                        smoothLiftArc(nextPhi),
                        smoothLiftArc(nextPhi - Math.PI),
                        dir,
                        1.0,
                        pitchTrimDeg,
                        rollTrimDeg);
                int[] wp = slewLimit(cmdPose, target, MAX_SLEW_PER_TICK);
                int periodMs = slowStepPeriodMs(effSpeed) + act.extraSettleMs;
                int moveMs = Math.round(periodMs * MOVE_OVERLAP) + carryMs;
                if (!emit(wp, moveMs)) return;
                carryMs = lastEmitOk ? 0 : carryMs + periodMs;
                next = advance(next, periodMs, nowMs());
                if (!waitUntil(next)) break;
            }
        }
        if (endReason.isEmpty()) endReason = releaseReq ? "released" : "lease";

        // 4) Human-like phase-aligned stop (eliminates end-of-loop backward leg jerk & tipping!):
        //    Works seamlessly whether stopping from Slow Walk OR Fast Static Walk!
        phase = GaitWalker.PHASE_STANDING;
        accelActiveNow = false;
        if (!sentAny || MotionLock.isLocked()) return;

        int stopPeriod = activeFastStatic ? FAST_PERIOD_MS : SLOW_PERIOD_MS;
        int inHalf = stepIdx % halfStepsSlow; // 0..5
        if (inHalf > 3) {
            for (int rem = inHalf + 1; rem <= halfStepsSlow; rem++) {
                if (MotionLock.isLocked()) return;
                stepIdx = (stepIdx + 1) % SAMPLES_PER_CYCLE;
                double phi = stepIdx * STEP_PHI_RAD;
                currentStrideR = strideWave(phi);
                int[] wp = slewLimit(cmdPose, samplePose(phi, dir, 1.0), MAX_SLEW_PER_TICK);
                if (!sender.send(wp, Math.round(stopPeriod * MOVE_OVERLAP))) break;
                cmdPose = wp;
                sleepQuiet(nowMs() + stopPeriod);
            }
            inHalf = 0;
        }

        // Closing half-step: lifts trailing foot cleanly off the floor and sets it beside front foot
        int closeTicks = halfStepsSlow - inHalf;
        double strideStart = currentStrideR;
        if (Math.abs(strideStart) > 0.05 || inHalf > 0) {
            for (int k = 1; k <= closeTicks; k++) {
                if (MotionLock.isLocked()) return;
                stepIdx = (stepIdx + 1) % SAMPLES_PER_CYCLE;
                double phi = stepIdx * STEP_PHI_RAD;
                double u = (double) k / closeTicks;
                double strideNow = strideStart * (1.0 - quintic(u));
                double rollNow = rollWave(phi);
                double liftR = smoothLiftArc(phi);
                double liftL = smoothLiftArc(phi - Math.PI);
                double upperNow = 1.0 - quintic(u);
                int[] target = evaluatePoseWithTrim(phi, rollNow, strideNow, liftR, liftL, dir, upperNow, 0.0, 0.0);
                int[] wp = slewLimit(cmdPose, target, MAX_SLEW_PER_TICK);
                if (!sender.send(wp, Math.round(stopPeriod * MOVE_OVERLAP))) break;
                cmdPose = wp;
                sleepQuiet(nowMs() + stopPeriod);
            }
        }

        // Brief settled double-support pause in centered neutral crouch before rising upright.
        if (!MotionLock.isLocked()) {
            int[] wpNeutral = slewLimit(cmdPose, readyPose, MAX_SLEW_PER_TICK);
            if (sender.send(wpNeutral, 380)) {
                cmdPose = wpNeutral;
                sleepQuiet(nowMs() + 360);
            }
        }

        // Smooth rise to upright BOOT_POSE.
        int[] home = clampPose(BOOT_POSE);
        int standDev = maxDelta(cmdPose, home);
        int standMs = Math.max(520, Math.min(960, standDev * 18));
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

    // ---- Accelerometer Mistake Detection & Gentle Self-Correction (Slow Walk ONLY) ----

    private static final class AccelAction {
        final int extraSettleMs;
        final boolean stumblePause;
        final boolean fallDetected;

        AccelAction(int extraSettleMs, boolean stumblePause, boolean fallDetected) {
            this.extraSettleMs = extraSettleMs;
            this.stumblePause = stumblePause;
            this.fallDetected = fallDetected;
        }
    }

    /**
     * Reads the Android accelerometer (Slow Walk only), projects gravity into the robot's torso
     * base frame using Alpha2's verified real-hardware "-y+x+z" axes and current head angles,
     * and computes bounded pitch/roll balance trims or triggers a safe double-support stumble recovery.
     */
    private AccelAction sampleAccelerometerSlow(double expectedRollNorm) {
        AccelProvider ap = this.accelProvider;
        if (ap == null) {
            accelActiveNow = false;
            decayTrims();
            return new AccelAction(0, false, false);
        }
        double[] raw;
        try {
            raw = ap.readAccel();
        } catch (Throwable t) {
            accelActiveNow = false;
            decayTrims();
            return new AccelAction(0, false, false);
        }
        double[] g = computeGravityBase(raw, cmdPose != null ? cmdPose[18] : 120,
                cmdPose != null ? cmdPose[19] : 120);
        if (g == null) {
            accelActiveNow = false;
            decayTrims();
            return new AccelAction(0, false, false);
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
            return new AccelAction(0, false, true);
        }

        // Subtract normal lateral sway so intentional weight shift isn't misread as an error
        double rollErr = rollDeg - (ACCEL_EXPECTED_SWAY_ROLL_DEG * expectedRollNorm);
        double pitchErr = pitchDeg;

        boolean severeTilt = tiltDeg >= ACCEL_IMMEDIATE_STUMBLE_DEG;
        boolean moderateStumble = Math.abs(pitchErr) >= ACCEL_STUMBLE_PITCH_DEG
                || Math.abs(rollErr) >= ACCEL_STUMBLE_ROLL_DEG
                || tiltDeg >= ACCEL_STUMBLE_TILT_DEG;
        if (moderateStumble) {
            consecutiveStumbleTicks++;
        } else {
            consecutiveStumbleTicks = 0;
        }

        if (severeTilt || consecutiveStumbleTicks >= 2) {
            consecutiveStumbleTicks = 0;
            accelMistakesDetected++;
            // Set gentle counter-trim for recovery stance
            pitchTrimDeg = clampDouble(-pitchErr * 0.16, -ACCEL_PITCH_TRIM_MAX_DEG, ACCEL_PITCH_TRIM_MAX_DEG);
            rollTrimDeg = clampDouble(-rollErr * 0.14, -ACCEL_ROLL_TRIM_MAX_DEG, ACCEL_ROLL_TRIM_MAX_DEG);
            return new AccelAction(50, true, false);
        }

        // Gentle bounded self-correction for minor walking tilt mistakes
        int extraSettle = 0;
        boolean corrected = false;
        if (Math.abs(pitchErr) > ACCEL_PITCH_DEADBAND_DEG) {
            double excess = pitchErr - Math.signum(pitchErr) * ACCEL_PITCH_DEADBAND_DEG;
            double desiredPitch = clampDouble(-excess * 0.25, -ACCEL_PITCH_TRIM_MAX_DEG, ACCEL_PITCH_TRIM_MAX_DEG);
            pitchTrimDeg += clampDouble(desiredPitch - pitchTrimDeg, -1.2, 1.2);
            extraSettle = Math.max(extraSettle, 30);
            corrected = true;
        } else {
            pitchTrimDeg *= 0.72;
            if (Math.abs(pitchTrimDeg) < 0.15) pitchTrimDeg = 0.0;
        }

        if (Math.abs(rollErr) > ACCEL_ROLL_DEADBAND_DEG) {
            double excess = rollErr - Math.signum(rollErr) * ACCEL_ROLL_DEADBAND_DEG;
            double desiredRoll = clampDouble(-excess * 0.20, -ACCEL_ROLL_TRIM_MAX_DEG, ACCEL_ROLL_TRIM_MAX_DEG);
            rollTrimDeg += clampDouble(desiredRoll - rollTrimDeg, -1.0, 1.0);
            extraSettle = Math.max(extraSettle, 30);
            corrected = true;
        } else {
            rollTrimDeg *= 0.72;
            if (Math.abs(rollTrimDeg) < 0.15) rollTrimDeg = 0.0;
        }

        if (corrected) {
            accelCorrections++;
        }
        return new AccelAction(extraSettle, false, false);
    }

    private void decayTrims() {
        pitchTrimDeg *= 0.75;
        rollTrimDeg *= 0.75;
        if (Math.abs(pitchTrimDeg) < 0.15) pitchTrimDeg = 0.0;
        if (Math.abs(rollTrimDeg) < 0.15) rollTrimDeg = 0.0;
        consecutiveStumbleTicks = 0;
    }

    /**
     * Recover cleanly from an accelerometer-detected walking mistake/stumble:
     * lowers both feet into balanced double-support stance without standing up or snapping legs,
     * waits until torso stabilizes upright (< 10.5 deg), then resumes walking smoothly.
     */
    private boolean performStumbleStabilize(int[] readyPose, double currentStrideR, double dir)
            throws InterruptedException {
        if (MotionLock.isLocked()) {
            endReason = "motion-lock";
            return false;
        }
        // Step 1: Drop any lifted foot gently to flat floor at reduced stride with counter-trim
        int[] plantPose = evaluatePoseWithTrim(0.0, 0.0, currentStrideR * 0.35, 0.0, 0.0, dir, 0.0,
                pitchTrimDeg, rollTrimDeg);
        if (!emit(slewLimit(cmdPose, plantPose, MAX_SLEW_PER_TICK), 380)) return false;
        if (!waitUntil(nowMs() + 380)) return false;

        // Step 2: Center smoothly into neutral athletic crouch
        int[] centerPose = evaluatePoseWithTrim(0.0, 0.0, 0.0, 0.0, 0.0, dir, 0.0,
                pitchTrimDeg * 0.5, rollTrimDeg * 0.5);
        if (!emit(slewLimit(cmdPose, centerPose, MAX_SLEW_PER_TICK), 400)) return false;
        if (!waitUntil(nowMs() + 400)) return false;

        // Step 3: Wait briefly until accelerometer confirms torso is upright again (max 1.2 s)
        long waitEnd = nowMs() + 1200L;
        while (nowMs() < waitEnd && !shouldRelease()) {
            AccelProvider ap = this.accelProvider;
            if (ap == null) break;
            double[] raw = null;
            try { raw = ap.readAccel(); } catch (Throwable ignored) {}
            double[] g = computeGravityBase(raw, cmdPose[18], cmdPose[19]);
            if (g != null) {
                double tilt = Math.acos(clampDouble(-g[2], -1.0, 1.0)) * R2D;
                lastTiltDeg = tilt;
                if (tilt >= ACCEL_FALL_TILT_DEG) {
                    endReason = "accel-fall";
                    return false;
                }
                if (tilt <= ACCEL_RECOVERED_TILT_DEG) {
                    break;
                }
            }
            if (!waitUntil(nowMs() + 120L)) return false;
        }
        pitchTrimDeg = 0.0;
        rollTrimDeg = 0.0;
        return !shouldRelease();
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

    // ---- Continuous 100% periodic 3D IK biomechanical gait trajectory ----

    /**
     * Evaluates a 20-servo pose on the steady-state periodic walking cycle for gait phase
     * {@code phi} (radians), {@code dir} (+1 fwd / -1 back), and {@code ampScale} in [0, 1.1].
     * Public for deterministic unit verification.
     */
    public int[] samplePose(double phi, double dir, double ampScale) {
        double p = ((phi % TWO_PI) + TWO_PI) % TWO_PI;
        double rollNorm = rollWave(p) * ampScale;
        double strideR = strideWave(p) * ampScale;
        double liftR = smoothLiftArc(p) * ampScale;
        double liftL = smoothLiftArc(p - Math.PI) * ampScale;
        return evaluatePoseWithTrim(p, rollNorm, strideR, liftR, liftL, dir, Math.min(1.0, ampScale), 0.0, 0.0);
    }

    /**
     * Evaluates a 20-servo pose from explicit normalized gait coordinates plus optional bounded
     * accelerometer balance trim (always 0 in Fast Static Walk; active in Slow Walk only).
     */
    private int[] evaluatePoseWithTrim(double phiRad, double rollNorm, double strideR,
            double liftR, double liftL, double dir, double upperScale,
            double pitchTrim, double rollTrim) {
        double p = ((phiRad % TWO_PI) + TWO_PI) % TWO_PI;
        double strideL = -strideR;

        // Smooth double-frequency pelvis rhythm (C-infinity periodic)
        double bobNorm = -Math.cos(2.0 * p);
        double comBobM = -upperScale * PELVIS_BOB_M * bobNorm;

        double rx = X_BASE_M + dir * STEP_AMP_M * strideR;
        double rz = Z_STAND_M + comBobM + LIFT_HEIGHT_M * liftR;
        double lx = X_BASE_M + dir * STEP_AMP_M * strideL;
        double lz = Z_STAND_M + comBobM + LIFT_HEIGHT_M * liftL;

        // Hardware-calibrated same-sign hip & ankle lateral ZMP coupling (matches walk_fwd.json!)
        double hrR = 120.0 + ROLL_HIP_AMP_DEG * rollNorm + rollTrim * 0.7;
        double arR = 120.0 + ROLL_ANKLE_AMP_DEG * rollNorm + rollTrim;
        double hrL = 120.0 + ROLL_HIP_AMP_DEG * rollNorm + rollTrim * 0.7;
        double arL = 120.0 + ROLL_ANKLE_AMP_DEG * rollNorm + rollTrim;

        // Solve 2-DOF sagittal DLS IK with walk_fwd-matched equilibrium pitch (-8.5 deg + bounded trim)
        double footPitch = FOOT_PITCH_DEG + pitchTrim;
        double[] rSag = solveXzPitch(true, hrR, arR, rx, rz, footPitch, 52.0, 124.0);
        double[] lSag = solveXzPitch(false, hrL, arL, lx, lz, footPitch, 188.0, 116.0);

        // Natural anti-phase arm counter-swing & coupled elbow flexion
        double armPhase = dir * strideR;
        double leftStanceW = smoothPos(rollNorm);
        double rightStanceW = smoothPos(-rollNorm);
        double rightFwd = smoothPos(-armPhase);
        double rightBack = smoothPos(armPhase);
        double leftFwd = smoothPos(armPhase);
        double leftBack = smoothPos(-armPhase);

        double rElbow = 124.0 + upperScale * (ELBOW_FLEX_FWD_DEG * rightFwd - ELBOW_EXTEND_BACK_DEG * rightBack);
        double lElbow = 116.0 - upperScale * (ELBOW_FLEX_FWD_DEG * leftFwd - ELBOW_EXTEND_BACK_DEG * leftBack);

        double rShoulderRoll = 202.0 - upperScale * SHOULDER_ROLL_SWAY_DEG * leftStanceW;
        double lShoulderRoll = 38.0 + upperScale * SHOULDER_ROLL_SWAY_DEG * rightStanceW;

        double rWrist = 120.0 + upperScale * WRIST_SWING_DEG * armPhase;
        double lWrist = 120.0 + upperScale * WRIST_SWING_DEG * armPhase;

        // Vestibulo-ocular head stabilization + live gaze offset
        double headPan = 120.0 - upperScale * HEAD_STAB_PAN_DEG * rollNorm + gazePanOffsetDeg;
        double headTilt = 119.0 + upperScale * HEAD_STAB_TILT_DEG * bobNorm + gazeTiltOffsetDeg;

        int[] raw = new int[AXES];
        raw[0] = (int) Math.round(120.0 + ARM_SWING_DEG * armPhase);
        raw[1] = (int) Math.round(rShoulderRoll);
        raw[2] = (int) Math.round(rElbow);
        raw[3] = (int) Math.round(120.0 + ARM_SWING_DEG * armPhase);
        raw[4] = (int) Math.round(lShoulderRoll);
        raw[5] = (int) Math.round(lElbow);

        raw[6] = (int) Math.round(hrR);
        raw[7] = (int) Math.round(rSag[0]);
        raw[8] = (int) Math.round(rSag[1]);
        raw[9] = (int) Math.round(rSag[2]);
        raw[10] = (int) Math.round(arR);

        raw[11] = (int) Math.round(hrL);
        raw[12] = (int) Math.round(lSag[0]);
        raw[13] = (int) Math.round(lSag[1]);
        raw[14] = (int) Math.round(lSag[2]);
        raw[15] = (int) Math.round(arL);

        raw[16] = (int) Math.round(rWrist);
        raw[17] = (int) Math.round(lWrist);
        raw[18] = (int) Math.round(headPan);
        raw[19] = (int) Math.round(headTilt);
        return clampPose(raw);
    }

    /** Maximally-flat C-infinity lateral ZMP roll waveform in [-1, +1]. */
    private static double rollWave(double p) {
        return 1.125 * Math.sin(p) + 0.125 * Math.sin(3.0 * p);
    }

    /** C-infinity horizontal stride waveform in [-1, +1] with zero velocity/accel at double support. */
    private static double strideWave(double p) {
        return -1.125 * Math.cos(p) + 0.125 * Math.cos(3.0 * p);
    }

    /**
     * Smooth C2-continuous vertical lift arc in [0, 1] for phase angle {@code phiRad}.
     * Zero value AND zero slope at both lift-off and touchdown.
     */
    private static double smoothLiftArc(double phiRad) {
        double p = ((phiRad % TWO_PI) + TWO_PI) % TWO_PI;
        if (p <= LIFT_START_RAD || p >= LIFT_END_RAD) return 0.0;
        double s = (p - LIFT_START_RAD) / LIFT_SPAN_RAD;
        double sinPi = Math.sin(Math.PI * s);
        return sinPi * sinPi;
    }

    /** Smooth C-infinity positive part approximating max(0, x) without a sharp corner at x = 0. */
    private static double smoothPos(double x) {
        return 0.5 * (x + Math.sqrt(x * x + 0.04)) - 0.1;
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

    private long advance(long next, int dur, long sentAt) {
        long n = next + dur;
        long now = nowMs();
        if (n < now) n = now;
        long floor = sentAt + MIN_PERIOD_MS;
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

    private int[] slewLimit(int[] from, int[] target, int maxDelta) {
        int[] out = new int[AXES];
        for (int i = 0; i < AXES; i++) {
            int d = target[i] - from[i];
            if (d > maxDelta) d = maxDelta;
            else if (d < -maxDelta) d = -maxDelta;
            int v = from[i] + d;
            if (v < lo[i]) v = lo[i];
            if (v > hi[i]) v = hi[i];
            out[i] = v;
        }
        return out;
    }

    private int[] lerpPose(int[] a, int[] b, double t) {
        int[] out = new int[AXES];
        for (int i = 0; i < AXES; i++) {
            out[i] = (int) Math.round(a[i] + (b[i] - a[i]) * t);
        }
        return clampPose(out);
    }

    private static int maxDelta(int[] a, int[] b) {
        int m = 0;
        for (int i = 0; i < AXES; i++) {
            int d = Math.abs(a[i] - b[i]);
            if (d > m) m = d;
        }
        return m;
    }

    private static int slowStepPeriodMs(float speed) {
        // Keeps Slow Walk anchored right around ~370 ms motor-correction window (340..370 ms)
        double p = SLOW_PERIOD_MS / (1.0 + (speed - 1.0) * 0.08);
        int v = (int) Math.round(p);
        if (v < 340) return 340;
        if (v > SLOW_PERIOD_MS) return SLOW_PERIOD_MS;
        return v;
    }

    private static float smooth(float cur, float target) {
        float d = target - cur;
        if (Math.abs(d) < 0.01f) return target;
        return cur + d * SPEED_SMOOTH;
    }

    private static double quintic(double t) {
        if (t <= 0.0) return 0.0;
        if (t >= 1.0) return 1.0;
        return t * t * t * (t * (t * 6.0 - 15.0) + 10.0);
    }

    private static double clampDouble(double v, double lo, double hi) {
        return v < lo ? lo : (v > hi ? hi : v);
    }

    private static long nowMs() { return System.nanoTime() / 1000000L; }
}
