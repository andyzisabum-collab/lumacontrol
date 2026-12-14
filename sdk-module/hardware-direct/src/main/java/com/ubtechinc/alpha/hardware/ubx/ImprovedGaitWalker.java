package com.ubtechinc.alpha.hardware.ubx;

import com.ubtechinc.alpha.hardware.MotionLock;

/**
 * Direct-servo lifelike biomechanical 3D IK continuous walking controller.
 *
 * <p>Generates organic, human-like bipedal locomotion trajectories in real time from continuous
 * gait phase {@code phi in [0, 2*pi)} using Alpha2's verified leg URDF forward/inverse
 * kinematics, sending 20-axis {@code playAllServos} waypoints at a fluid ~140-175 ms
 * hardware cadence with move-time overlap:</p>
 * <ul>
 *   <li><b>Minimum-jerk quintic lateral weight transfer</b> with ZMP anticipation prior to
 *       swing lift-off and cushioned contralateral transfer on touchdown.</li>
 *   <li><b>Double-frequency vertical pelvis bob</b> (natural mid-stance inverted-pendulum rise
 *       and compliant double-support knee absorption dip — eliminating stiff rail-like gliding).</li>
 *   <li><b>Articulated heel-strike &amp; toe-off foot pitch</b> solved analytically through
 *       2-DOF sagittal DLS IK + level-sole ankle compensation, keeping stance soles firmly
 *       planted while giving swing feet lifelike toe clearance and heel-first landing.</li>
 *   <li><b>Natural anti-phase human arm swing</b> with coupled forward-swing elbow flexion,
 *       dynamic shoulder-roll counterbalance sway, and subtle wrist pronation.</li>
 *   <li><b>Vestibulo-ocular head stabilization</b> (micro pitch/yaw horizon stabilization plus
 *       optional live gaze offset so the robot looks alive even while striding).</li>
 *   <li><b>Symmetric forward &amp; backward walking</b> with smooth quintic crouch lead-in
 *       and cushioned two-stage landing recovery on release.</li>
 * </ul>
 */
public final class ImprovedGaitWalker implements WalkSession {
    public static final int AXES = 20;

    private static final double D2R = Math.PI / 180.0;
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

    // Lifelike biomechanical gait tuning calibrated for Alpha2 tabletop & floor balance.
    private static final double X_BASE_M = 0.025;
    private static final double Z_STAND_M = -0.193;
    private static final double STEP_AMP_M = 0.024;
    private static final double LIFT_HEIGHT_M = 0.0125;
    private static final double PELVIS_RISE_M = 0.0028;   // mid-stance vaulting rise
    private static final double PELVIS_DIP_M = 0.0022;    // double-support knee cushion dip
    private static final double ROLL_AMP_DEG = 7.8;
    private static final double ANKLE_SWING_COMP_DEG = 2.2;
    private static final double ANKLE_STANCE_COMP_DEG = 1.6;
    private static final double FOOT_PITCH_DEG = -7.5;
    private static final double HEEL_STRIKE_PITCH_DEG = -3.0; // gentle dorsiflexion before landing
    private static final double TOE_OFF_PITCH_DEG = 2.4;      // subtle terminal push-off pitch
    private static final double ARM_SWING_DEG = 14.0;         // natural human anti-phase shoulder swing
    private static final double ELBOW_FLEX_FWD_DEG = 10.5;    // natural elbow bend on forward swing
    private static final double ELBOW_EXTEND_BACK_DEG = 3.0;  // relaxed extension on back swing
    private static final double SHOULDER_ROLL_SWAY_DEG = 3.6; // counterbalance lateral arm sway
    private static final double WRIST_SWING_DEG = 4.0;        // subtle hand pronation/supination
    private static final double HEAD_STAB_PAN_DEG = 3.2;      // subtle organic gaze counter-yaw
    private static final double HEAD_STAB_TILT_DEG = 2.2;     // vestibulo-ocular horizon stabilization

    private static final int BASE_PERIOD_MS = 170;
    private static final int MIN_PERIOD_MS = 138;
    private static final float MOVE_OVERLAP = 1.07f;
    private static final double BASE_CYCLE_HZ = 0.65; // ~1.54 s per L+R cycle (0.77 s/step)
    private static final int MAX_SLEW_PER_TICK = 24;
    private static final int MAX_SEND_FAILS = 5;
    private static final int STAND_SEND_TRIES = 3;
    private static final long WAIT_SLICE_MS = 40;
    private static final float SPEED_SMOOTH = 0.45f;

    private final boolean backward;
    private final GaitWalker.Sender sender;
    private final int[] startPose;
    private final int[] lo;
    private final int[] hi;
    private final Object lock = new Object();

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

    private int[] cmdPose;
    private boolean sentAny;
    private int sendFails;
    private boolean lastEmitOk;
    private int carryMs;

    public ImprovedGaitWalker(boolean backward, GaitWalker.Sender sender, int[] startPose,
            int[] lo20, int[] hi20, float speed, long leaseMs) {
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
    }

    /** Optional live gaze offset (degrees relative to 120/120) so Luma can glance around while walking. */
    public void setGazeOffset(double panDeg, double tiltDeg) {
        this.gazePanOffsetDeg = clampDouble(panDeg, -22.0, 22.0);
        this.gazeTiltOffsetDeg = clampDouble(tiltDeg, -12.0, 12.0);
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
            phase = GaitWalker.PHASE_DONE;
        }
    }

    private void walk() throws InterruptedException {
        effSpeed = GaitWalker.clampSpeed(targetSpeed);
        cmdPose = startPose != null ? clampPose(startPose) : clampPose(BOOT_POSE);
        final double dir = backward ? -1.0 : 1.0;
        long next = nowMs();

        // 1) Fluid quintic lead-in: settle smoothly into balanced athletic crouch,
        //    then progressively blossom into full stride/arm/pelvis dynamics (0 -> 1).
        phase = GaitWalker.PHASE_LEAD_IN;
        int[] readyPose = samplePose(0.0, dir, 0.0);
        int dev = maxDelta(cmdPose, readyPose);
        int crouchSteps = dev <= 2 ? 1 : (dev <= 18 ? 2 : 3);
        int totalCrouchMs = Math.max(240, Math.min(860, dev * 15));
        int stepMs = Math.max(150, Math.round((float) totalCrouchMs / crouchSteps));
        int[] basePose = cmdPose.clone();
        for (int s = 1; s <= crouchSteps && !shouldRelease(); s++) {
            if (MotionLock.isLocked()) {
                endReason = "motion-lock";
                return;
            }
            double u = (double) s / crouchSteps;
            int[] wp = lerpPose(basePose, readyPose, quintic(u));
            int moveMs = Math.round(stepMs * MOVE_OVERLAP);
            if (!emit(wp, moveMs)) return;
            next = advance(next, stepMs, nowMs());
            if (!waitUntil(next)) break;
        }

        double phi = 0.0;
        double[] rampGains = {0.35, 0.68, 0.92};
        for (int r = 0; r < rampGains.length && !shouldRelease(); r++) {
            if (MotionLock.isLocked()) {
                endReason = "motion-lock";
                return;
            }
            int periodMs = stepPeriodMs(effSpeed);
            phi += TWO_PI * (periodMs / 1000.0) * cycleRateHz(effSpeed);
            if (phi >= TWO_PI) phi -= TWO_PI;
            int[] target = samplePose(phi, dir, rampGains[r]);
            int[] wp = slewLimit(cmdPose, target, MAX_SLEW_PER_TICK);
            int moveMs = Math.round(periodMs * MOVE_OVERLAP) + carryMs;
            if (!emit(wp, moveMs)) return;
            carryMs = lastEmitOk ? 0 : carryMs + periodMs;
            next = advance(next, periodMs, nowMs());
            if (!waitUntil(next)) break;
        }

        // 2) Continuous organic walking loop
        phase = GaitWalker.PHASE_WALKING;
        while (!shouldRelease()) {
            if (MotionLock.isLocked()) {
                endReason = "motion-lock";
                return;
            }
            effSpeed = smooth(effSpeed, GaitWalker.clampSpeed(targetSpeed));
            int periodMs = stepPeriodMs(effSpeed);
            double dPhi = TWO_PI * (periodMs / 1000.0) * cycleRateHz(effSpeed);
            phi += dPhi;
            if (phi >= TWO_PI) {
                phi -= TWO_PI;
                cycles++;
            }
            // Subtle stride energy modulation with walking speed (0.94..1.08)
            double speedEnergy = clampDouble(0.95 + (effSpeed - 1.0) * 0.12, 0.90, 1.08);
            int[] target = samplePose(phi, dir, speedEnergy);
            int[] wp = slewLimit(cmdPose, target, MAX_SLEW_PER_TICK);
            int moveMs = Math.round(periodMs * MOVE_OVERLAP) + carryMs;
            if (!emit(wp, moveMs)) return;
            carryMs = lastEmitOk ? 0 : carryMs + periodMs;
            next = advance(next, periodMs, nowMs());
            if (!waitUntil(next)) break;
        }
        if (endReason.isEmpty()) endReason = releaseReq ? "released" : "lease";

        // 3) Graceful cushioned deceleration: settle swing foot cleanly to level stance,
        //    absorb residual momentum, and rise fluidly back to BOOT_POSE.
        phase = GaitWalker.PHASE_STANDING;
        if (!sentAny || MotionLock.isLocked()) return;

        double[] landGains = {0.52, 0.18, 0.0};
        for (int r = 0; r < landGains.length; r++) {
            int[] wp = slewLimit(cmdPose, samplePose(phi, dir, landGains[r]), MAX_SLEW_PER_TICK);
            int landPeriod = BASE_PERIOD_MS;
            if (!sender.send(wp, Math.round(landPeriod * MOVE_OVERLAP))) break;
            cmdPose = wp;
            sleepQuiet(nowMs() + landPeriod);
        }

        int[] home = clampPose(BOOT_POSE);
        int standDev = maxDelta(cmdPose, home);
        int standMs = Math.max(400, Math.min(920, standDev * 15));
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

    // ---- Continuous 3D IK lifelike biomechanical gait trajectory ----

    /**
     * Evaluates a 20-servo pose for gait phase {@code phi} (radians), {@code dir} (+1 fwd / -1 back),
     * and {@code ampScale} in [0, 1.1]. Public/package-accessible for deterministic unit verification.
     */
    public int[] samplePose(double phi, double dir, double ampScale) {
        double pNorm = ((phi % TWO_PI) + TWO_PI) % TWO_PI / TWO_PI; // [0, 1)
        double stepAmp = STEP_AMP_M * ampScale;
        double liftH = LIFT_HEIGHT_M * ampScale;
        double rollAmp = ROLL_AMP_DEG * ampScale;
        double ankSwing = ANKLE_SWING_COMP_DEG * ampScale;
        double ankStance = ANKLE_STANCE_COMP_DEG * ampScale;
        double armAmp = ARM_SWING_DEG * ampScale;
        double bobScale = Math.min(1.0, ampScale);

        double rx, rz, lx, lz, rollDeg, rAnkExtra, lAnkExtra, armPhase;
        double rFootPitch, lFootPitch, comBobM, headBobWave;

        if (pNorm < 0.5) {
            // Left foot stance, Right foot swing
            double u = pNorm * 2.0;
            double[] ht = halfCycle(u);
            double xSw = ht[0], zSw = ht[1], xSt = ht[2], rollU = ht[3], liftSw = ht[4];
            double swPitchOff = ht[5], stPitchOff = ht[6], bobNorm = ht[7];

            // Positive bobNorm = mid-stance pelvis rise -> sole shifts slightly DOWN (-z) in pelvis frame
            comBobM = bobScale * (bobNorm >= 0.0 ? (-PELVIS_RISE_M * bobNorm) : (-PELVIS_DIP_M * bobNorm));
            headBobWave = bobNorm;

            rx = X_BASE_M + dir * stepAmp * xSw;
            rz = Z_STAND_M + comBobM + liftH * zSw;
            lx = X_BASE_M + dir * stepAmp * xSt;
            lz = Z_STAND_M + comBobM;

            rollDeg = +rollAmp * rollU;
            rAnkExtra = -ankSwing * liftSw;
            lAnkExtra = +ankStance * rollU;
            rFootPitch = FOOT_PITCH_DEG + dir * bobScale * swPitchOff;
            lFootPitch = FOOT_PITCH_DEG + dir * bobScale * stPitchOff;
            // Anti-phase arm wave: right foot forward (u->1) => left arm forward (#4>120), right arm back (#1>120)
            armPhase = -dir * Math.cos(Math.PI * u);
        } else {
            // Right foot stance, Left foot swing
            double u = (pNorm - 0.5) * 2.0;
            double[] ht = halfCycle(u);
            double xSw = ht[0], zSw = ht[1], xSt = ht[2], rollU = ht[3], liftSw = ht[4];
            double swPitchOff = ht[5], stPitchOff = ht[6], bobNorm = ht[7];

            comBobM = bobScale * (bobNorm >= 0.0 ? (-PELVIS_RISE_M * bobNorm) : (-PELVIS_DIP_M * bobNorm));
            headBobWave = bobNorm;

            lx = X_BASE_M + dir * stepAmp * xSw;
            lz = Z_STAND_M + comBobM + liftH * zSw;
            rx = X_BASE_M + dir * stepAmp * xSt;
            rz = Z_STAND_M + comBobM;

            rollDeg = -rollAmp * rollU;
            rAnkExtra = -ankStance * rollU;
            lAnkExtra = +ankSwing * liftSw;
            lFootPitch = FOOT_PITCH_DEG + dir * bobScale * swPitchOff;
            rFootPitch = FOOT_PITCH_DEG + dir * bobScale * stPitchOff;
            armPhase = +dir * Math.cos(Math.PI * u);
        }

        double hrR = 120.0 + rollDeg;
        double arR = 120.0 + rollDeg + rAnkExtra;
        double hrL = 120.0 + rollDeg;
        double arL = 120.0 + rollDeg + lAnkExtra;

        double[] rSag = solveXzPitch(true, hrR, arR, rx, rz, rFootPitch, 42.0, 96.0);
        double[] lSag = solveXzPitch(false, hrL, arL, lx, lz, lFootPitch, 198.0, 144.0);

        // Upper-body human arm coordination:
        // #1 < 120 = Right arm forward; #4 > 120 = Left arm forward (mirrored pair).
        // Coupled elbow flexion bends the forward-swinging elbow naturally & relaxes on backswing.
        double rightFwd = Math.max(0.0, -armPhase);
        double rightBack = Math.max(0.0, armPhase);
        double leftFwd = Math.max(0.0, armPhase);
        double leftBack = Math.max(0.0, -armPhase);

        double rElbow = 124.0 + bobScale * (ELBOW_FLEX_FWD_DEG * rightFwd - ELBOW_EXTEND_BACK_DEG * rightBack);
        double lElbow = 116.0 - bobScale * (ELBOW_FLEX_FWD_DEG * leftFwd - ELBOW_EXTEND_BACK_DEG * leftBack);

        // Subtle counterbalance lateral arm flare synced with torso roll (keeps arms sleek, never flailing)
        double rollNorm = rollAmp > 1e-4 ? (rollDeg / rollAmp) : 0.0;
        double rShoulderRoll = 201.0 - bobScale * SHOULDER_ROLL_SWAY_DEG * Math.max(0.0, rollNorm);
        double lShoulderRoll = 39.0 + bobScale * SHOULDER_ROLL_SWAY_DEG * Math.max(0.0, -rollNorm);

        // Subtle natural wrist pronation/supination coupled to arm swing
        double rWrist = 120.0 + bobScale * WRIST_SWING_DEG * armPhase;
        double lWrist = 120.0 + bobScale * WRIST_SWING_DEG * armPhase;

        // Living vestibulo-ocular head stabilization: counter-sway yaw + horizon pitch stabilization
        double headPan = 120.0 - bobScale * HEAD_STAB_PAN_DEG * rollNorm + gazePanOffsetDeg;
        double headTilt = 119.0 + bobScale * HEAD_STAB_TILT_DEG * headBobWave + gazeTiltOffsetDeg;

        int[] raw = new int[AXES];
        raw[0] = (int) Math.round(120.0 + armAmp * armPhase);
        raw[1] = (int) Math.round(rShoulderRoll);
        raw[2] = (int) Math.round(rElbow);
        raw[3] = (int) Math.round(120.0 + armAmp * armPhase);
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

    /**
     * Evaluates normalized half-cycle biomechanical curves for {@code u in [0, 1]}.
     *
     * <p>Returns {@code {xSw, zSw, xSt, rollU, liftSw, swPitchOffDeg, stPitchOffDeg, bobNorm}}:
     * <ul>
     *   <li>{@code u in [0, 0.20)}: double-support ZMP weight-shift anticipation &amp; knee cushion.</li>
     *   <li>{@code u in [0.20, 0.80)}: single-support swing with early toe clearance, mid-stance
     *       pelvis vaulting crest, and heel-strike dorsiflexion preparation.</li>
     *   <li>{@code u in [0.80, 1.0]}: cushioned double-support touchdown &amp; terminal push-off.</li>
     * </ul>
     */
    private static double[] halfCycle(double u) {
        double xSw, zSw, roll, liftSw;
        double swPitchOff = 0.0;
        double stPitchOff = 0.0;

        if (u < 0.20) {
            double w = quintic(u / 0.20);
            xSw = -1.0 + 0.07 * w;
            zSw = 0.0;
            roll = 0.94 * w;
            liftSw = 0.0;
            // Residual toe-off angle smoothly unwinding before lift
            swPitchOff = TOE_OFF_PITCH_DEG * (0.55 + 0.45 * w);
        } else if (u < 0.80) {
            double s = (u - 0.20) / 0.60; // [0, 1] swing phase
            // Organic lateral apex cresting gently at mid-swing (0.94 -> 1.00 -> 0.94)
            roll = 0.94 + 0.06 * Math.sin(Math.PI * s);
            // Smooth minimum-jerk forward foot progression
            xSw = -0.93 + 1.86 * quintic(s);
            // Asymmetric vertical arc peaking slightly earlier (~s=0.44) for crisp toe clearance
            double sSkew = Math.pow(s, 0.84);
            double sinS = Math.sin(Math.PI * sSkew);
            zSw = Math.pow(Math.max(0.0, sinS), 1.10);
            liftSw = Math.sin(Math.PI * s);
            // Swing foot pitch: subtle toe-down follow-through early, neutral mid-swing,
            // gentle heel-strike dorsiflexion approaching landing, flat at s=1
            if (s < 0.30) {
                swPitchOff = TOE_OFF_PITCH_DEG * (1.0 - smoothstep(s / 0.30));
            } else if (s < 0.86) {
                double hs = (s - 0.30) / 0.56;
                swPitchOff = HEEL_STRIKE_PITCH_DEG * Math.sin(Math.PI * hs);
            } else {
                swPitchOff = 0.0;
            }
        } else {
            double w = quintic((u - 0.80) / 0.20);
            roll = 0.94 * (1.0 - w);
            xSw = 0.93 + 0.07 * w;
            zSw = 0.0;
            liftSw = 0.0;
            swPitchOff = 0.0;
        }

        // Stance foot stays solidly flat through mid-stance, gentle push-off pitch at terminal stance
        if (u > 0.78) {
            stPitchOff = TOE_OFF_PITCH_DEG * 0.55 * smoothstep((u - 0.78) / 0.22);
        }

        // Smooth velocity-shaped stance progression (less mechanical than raw linear ramp)
        double xSt = 1.0 - 2.0 * (0.88 * u + 0.12 * (0.5 - 0.5 * Math.cos(Math.PI * u)));

        // Double-frequency pelvis bob: dips smoothly at u=0 & u=1 (-1), crests at mid-stance u=0.5 (+1)
        double bobNorm = -Math.cos(TWO_PI * u);

        return new double[]{xSw, zSw, xSt, roll, liftSw, swPitchOff, stPitchOff, bobNorm};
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

    private static double[] soleFk(double[] joints5, boolean right) {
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

    private static int stepPeriodMs(float speed) {
        double p = BASE_PERIOD_MS / (1.0 + (speed - 1.0) * 0.22);
        int v = (int) Math.round(p);
        if (v < MIN_PERIOD_MS) return MIN_PERIOD_MS;
        if (v > BASE_PERIOD_MS) return BASE_PERIOD_MS;
        return v;
    }

    private static double cycleRateHz(float speed) {
        return BASE_CYCLE_HZ * (1.0 + (speed - 1.0) * 0.62);
    }

    private static float smooth(float cur, float target) {
        float d = target - cur;
        if (Math.abs(d) < 0.01f) return target;
        return cur + d * SPEED_SMOOTH;
    }

    private static double smoothstep(double t) {
        if (t <= 0.0) return 0.0;
        if (t >= 1.0) return 1.0;
        return t * t * (3.0 - 2.0 * t);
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
