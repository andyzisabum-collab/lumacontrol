package com.ubtechinc.alpha.hardware.ubx;

import com.ubtechinc.alpha.hardware.MotionLock;

/**
 * Direct-servo lifelike biomechanical 3D IK continuous walking controller.
 *
 * <p>Generates organic, zero-seam bipedal locomotion trajectories in real time from continuous
 * gait phase {@code phi in [0, 2*pi)} using Alpha2's verified leg URDF forward/inverse
 * kinematics, sending 20-axis {@code playAllServos} waypoints at a rock-steady hardware cadence:</p>
 * <ul>
 *   <li><b>100% C-infinity / C2 periodic loop curves</b>: horizontal stride, lateral ZMP roll,
 *       pelvis bob, arm swing, and head stabilization are pure periodic harmonics in {@code phi}
 *       with exact matching position, velocity, and acceleration across {@code 2*pi -> 0} and
 *       {@code pi}, eliminating loop wrap jitter completely.</li>
 *   <li><b>High, floor-clearing swing foot lift (~28 mm)</b> with maximally-flat lateral ZMP
 *       weight transfer ({@code 1.125*sin(phi) + 0.125*sin(3*phi)}) and swing-ankle inner-edge
 *       clearance tilt so feet lift cleanly off carpet/hardwood instead of sliding or scuffing.</li>
 *   <li><b>Exact L/R kinematic symmetry &amp; flat level soles</b> with near-zero double-support
 *       floor scrub ({@code -1.125*cos(phi) + 0.125*cos(3*phi)}) for straight-line tracking.</li>
 *   <li><b>Live gaze offset support</b> so Follow Human mode keeps looking at a person's face
 *       while walking without yanking the head down to home.</li>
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

    // High-clearance, straight-tracking biomechanical gait tuning for real Alpha2 hardware.
    private static final double X_BASE_M = 0.024;
    private static final double Z_STAND_M = -0.186;       // athletic crouch gives generous knee-lift headroom
    private static final double STEP_AMP_M = 0.024;       // 48 mm total symmetric stride
    private static final double LIFT_HEIGHT_M = 0.028;    // 28 mm crisp foot clearance (prevents floor sliding!)
    private static final double PELVIS_BOB_M = 0.0020;    // subtle C-inf vertical bounce
    private static final double ROLL_AMP_DEG = 10.6;      // decisive lateral ZMP weight transfer onto stance foot
    private static final double ANKLE_SWING_COMP_DEG = 4.2; // lifts inner edge of swing sole cleanly off floor
    private static final double ANKLE_STANCE_COMP_DEG = 2.2; // keeps stance sole firmly planted flat under load
    private static final double FOOT_PITCH_DEG = -7.5;    // strictly level sole (no toe/heel floor scuffing)
    private static final double ARM_SWING_DEG = 13.5;     // natural anti-phase human shoulder swing
    private static final double ELBOW_FLEX_FWD_DEG = 9.5; // smooth elbow flexion on forward swing
    private static final double ELBOW_EXTEND_BACK_DEG = 2.5;
    private static final double SHOULDER_ROLL_SWAY_DEG = 3.2;
    private static final double WRIST_SWING_DEG = 3.5;
    private static final double HEAD_STAB_PAN_DEG = 2.6;
    private static final double HEAD_STAB_TILT_DEG = 1.6;

    // Exact integer frames per cycle at 1.0x speed eliminates phase-wrap aliasing jitter.
    private static final int BASE_PERIOD_MS = 160;
    private static final int MIN_PERIOD_MS = 130;
    private static final int SAMPLES_PER_CYCLE = 12;      // 12 * 160 ms = 1.92 s per full L+R stride
    private static final double BASE_CYCLE_HZ = 1000.0 / (SAMPLES_PER_CYCLE * (double) BASE_PERIOD_MS);
    private static final float MOVE_OVERLAP = 1.08f;      // smooth servo handoff without reversal bounce
    private static final int MAX_SLEW_PER_TICK = 34;      // allows full 28 mm knee lift without flattening
    private static final int MAX_SEND_FAILS = 5;
    private static final int STAND_SEND_TRIES = 3;
    private static final long WAIT_SLICE_MS = 40;
    private static final float SPEED_SMOOTH = 0.35f;

    // Single-support lift window in normalized half-cycle [0, pi]:
    // Outside [LIFT_START_RAD, LIFT_END_RAD] both feet are down while ZMP shifts laterally.
    private static final double LIFT_START_RAD = 0.18 * Math.PI;
    private static final double LIFT_END_RAD = 0.82 * Math.PI;
    private static final double LIFT_SPAN_RAD = LIFT_END_RAD - LIFT_START_RAD;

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
            phase = GaitWalker.PHASE_DONE;
        }
    }

    private void walk() throws InterruptedException {
        effSpeed = GaitWalker.clampSpeed(targetSpeed);
        cmdPose = startPose != null ? clampPose(startPose) : clampPose(BOOT_POSE);
        final double dir = backward ? -1.0 : 1.0;
        long next = nowMs();

        // 1) Fluid quintic crouch lead-in: settle cleanly from current pose into neutral athletic crouch.
        phase = GaitWalker.PHASE_LEAD_IN;
        int[] readyPose = samplePose(0.0, dir, 0.0);
        int dev = maxDelta(cmdPose, readyPose);
        int crouchSteps = dev <= 2 ? 1 : (dev <= 18 ? 2 : 3);
        int totalCrouchMs = Math.max(240, Math.min(820, dev * 15));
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

        // 2) Seamless continuous walking loop:
        //    ampScale ramps smoothly from 0 -> 1 over the first 4 ticks right along the continuous
        //    phase circle, so lead-in -> steady-state AND cycle N -> cycle N+1 have zero discontinuity.
        double phi = 0.0;
        double ampScale = 0.0;
        int rampTicks = 0;
        final int RAMP_TOTAL_TICKS = 4;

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

            if (rampTicks < RAMP_TOTAL_TICKS) {
                rampTicks++;
                ampScale = quintic((double) rampTicks / RAMP_TOTAL_TICKS);
                if (rampTicks >= RAMP_TOTAL_TICKS) {
                    phase = GaitWalker.PHASE_WALKING;
                }
            } else {
                phase = GaitWalker.PHASE_WALKING;
                ampScale = 1.0;
            }

            int[] target = samplePose(phi, dir, ampScale);
            int[] wp = slewLimit(cmdPose, target, MAX_SLEW_PER_TICK);
            int moveMs = Math.round(periodMs * MOVE_OVERLAP) + carryMs;
            if (!emit(wp, moveMs)) return;
            carryMs = lastEmitOk ? 0 : carryMs + periodMs;
            next = advance(next, periodMs, nowMs());
            if (!waitUntil(next)) break;
        }
        if (endReason.isEmpty()) endReason = releaseReq ? "released" : "lease";

        // 3) Graceful cushioned deceleration: settle swing foot cleanly to level stance,
        //    then rise smoothly back to BOOT_POSE.
        phase = GaitWalker.PHASE_STANDING;
        if (!sentAny || MotionLock.isLocked()) return;

        double[] landGains = {0.55, 0.20, 0.0};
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

    // ---- Continuous 100% periodic 3D IK biomechanical gait trajectory ----

    /**
     * Evaluates a 20-servo pose for gait phase {@code phi} (radians), {@code dir} (+1 fwd / -1 back),
     * and {@code ampScale} in [0, 1.1]. Public for deterministic unit verification.
     *
     * <p>Every coordinate is a smooth periodic function of {@code phi} with exact matching position
     * and velocity across {@code phi = 0, pi, 2*pi}, guaranteeing a completely invisible loop seam
     * and exact left/right symmetry for straight-line walking.</p>
     */
    public int[] samplePose(double phi, double dir, double ampScale) {
        double p = ((phi % TWO_PI) + TWO_PI) % TWO_PI; // [0, 2*pi)
        double stepAmp = STEP_AMP_M * ampScale;
        double liftH = LIFT_HEIGHT_M * ampScale;
        double rollAmp = ROLL_AMP_DEG * ampScale;
        double ankSwing = ANKLE_SWING_COMP_DEG * ampScale;
        double ankStance = ANKLE_STANCE_COMP_DEG * ampScale;
        double armAmp = ARM_SWING_DEG * ampScale;
        double upperScale = Math.min(1.0, ampScale);

        // 1) Maximally-flat C-infinity lateral ZMP roll:
        //    Exact peak +-1.0 at pi/2 and 3*pi/2, already 0.884 at pi/4 and 0.974 at pi/3,
        //    so weight shifts decisively over the stance foot BEFORE the swing foot lifts.
        double rollNorm = 1.125 * Math.sin(p) + 0.125 * Math.sin(3.0 * p);
        double rollDeg = rollAmp * rollNorm;

        // 2) C-infinity symmetric horizontal stride with near-zero double-support floor scrub:
        //    g(p) = -1.125*cos(p) + 0.125*cos(3*p) has g'(0)=g''(0)=g'''(0)=0 and g'(pi)=g''(pi)=g'''(pi)=0!
        //    Both feet move < 1.2 mm while both touch the floor, then swing 95% of the stride while lifted.
        double strideR = -1.125 * Math.cos(p) + 0.125 * Math.cos(3.0 * p);
        double strideL = -strideR;

        // 3) Smooth C2-continuous vertical foot lift curves (exact L/R phase mirror by pi):
        //    Right foot lifts while p in (0.18*pi, 0.82*pi) (left stance);
        //    Left foot lifts while p in (1.18*pi, 1.82*pi) (right stance).
        double liftR = smoothLiftArc(p);
        double liftL = smoothLiftArc(p - Math.PI);

        // 4) Smooth double-frequency pelvis vertical bob (C-infinity periodic):
        //    Subtle mid-stance rise (-z in pelvis frame) & double-support knee cushion (+z).
        double bobNorm = -Math.cos(2.0 * p);
        double comBobM = -upperScale * PELVIS_BOB_M * bobNorm;

        double rx = X_BASE_M + dir * stepAmp * strideR;
        double rz = Z_STAND_M + comBobM + liftH * liftR;
        double lx = X_BASE_M + dir * stepAmp * strideL;
        double lz = Z_STAND_M + comBobM + liftH * liftL;

        // 5) Smooth stance + swing ankle roll compensation:
        //    Stance foot adds compliance roll to stay flat under body weight;
        //    Swing foot tilts slightly away from floor so inner sole edge NEVER catches/drags!
        double leftStanceW = smoothPos(rollNorm);
        double rightStanceW = smoothPos(-rollNorm);
        double rAnkExtra = -ankSwing * liftR - ankStance * rightStanceW;
        double lAnkExtra = +ankSwing * liftL + ankStance * leftStanceW;

        double hrR = 120.0 + rollDeg;
        double arR = 120.0 + rollDeg + rAnkExtra;
        double hrL = 120.0 + rollDeg;
        double arL = 120.0 + rollDeg + lAnkExtra;

        // 6) Solve 2-DOF sagittal DLS IK with strictly flat level soles (zero floor-scuff pitch)
        double[] rSag = solveXzPitch(true, hrR, arR, rx, rz, FOOT_PITCH_DEG, 44.0, 96.0);
        double[] lSag = solveXzPitch(false, hrL, arL, lx, lz, FOOT_PITCH_DEG, 196.0, 144.0);

        // 7) Natural C-infinity anti-phase arm swing & coupled elbow flexion:
        //    Right leg forward (strideR > 0) => left arm forward (#4 > 120) & right arm back (#1 > 120).
        double armPhase = dir * strideR;
        double rightFwd = smoothPos(-armPhase);
        double rightBack = smoothPos(armPhase);
        double leftFwd = smoothPos(armPhase);
        double leftBack = smoothPos(-armPhase);

        double rElbow = 124.0 + upperScale * (ELBOW_FLEX_FWD_DEG * rightFwd - ELBOW_EXTEND_BACK_DEG * rightBack);
        double lElbow = 116.0 - upperScale * (ELBOW_FLEX_FWD_DEG * leftFwd - ELBOW_EXTEND_BACK_DEG * leftBack);

        double rShoulderRoll = 201.0 - upperScale * SHOULDER_ROLL_SWAY_DEG * leftStanceW;
        double lShoulderRoll = 39.0 + upperScale * SHOULDER_ROLL_SWAY_DEG * rightStanceW;

        double rWrist = 120.0 + upperScale * WRIST_SWING_DEG * armPhase;
        double lWrist = 120.0 + upperScale * WRIST_SWING_DEG * armPhase;

        // 8) Vestibulo-ocular head stabilization + live gaze offset (keeps eye contact in Follow Me!)
        double headPan = 120.0 - upperScale * HEAD_STAB_PAN_DEG * rollNorm + gazePanOffsetDeg;
        double headTilt = 119.0 + upperScale * HEAD_STAB_TILT_DEG * bobNorm + gazeTiltOffsetDeg;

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
     * Smooth C2-continuous vertical lift arc in [0, 1] for phase angle {@code phiRad}.
     * Zero value AND zero slope at both lift-off ({@link #LIFT_START_RAD}) and touchdown
     * ({@link #LIFT_END_RAD}), with a broad high plateau across mid-swing for maximum floor clearance.
     */
    private static double smoothLiftArc(double phiRad) {
        double p = ((phiRad % TWO_PI) + TWO_PI) % TWO_PI;
        if (p <= LIFT_START_RAD || p >= LIFT_END_RAD) return 0.0;
        double s = (p - LIFT_START_RAD) / LIFT_SPAN_RAD; // (0, 1)
        double sinPi = Math.sin(Math.PI * s);
        double sw = sinPi * sinPi; // sin^2(pi*s): zero slope at s=0 and s=1
        // Broadened high-clearance plateau: reaches ~58% height at s=0.25, 100% at s=0.50
        return sw * (1.30 - 0.30 * sw);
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
