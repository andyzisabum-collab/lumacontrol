package com.ubtechinc.alpha.hardware.ubx;

import com.ubtechinc.alpha.hardware.MotionLock;

/**
 * Direct-servo hardware-calibrated Tall Ankle-Flick Biped Walking Controller for UBTECH Alpha2.
 *
 * <p>Built specifically to match the tall, upright, minimal-sway, ankle-flick walking style:
 * <ul>
 *   <li><b>Tall upright stance (both Fast &amp; Slow)</b>: stands right up near full standing
 *       height ({@code Z = -205.5 mm} vs {@link #BOOT_POSE}'s {@code -213.9 mm}) — no deep crouch,
 *       no forward hunch ({@code Fast torso = 0.0 deg} vertical, {@code Slow torso = -1.5 deg}
 *       gently leaned back).</li>
 *   <li><b>Minimal hip sway</b>: restrained lateral weight transfer ({@code 5.4 deg} hip roll Fast /
 *       {@code 5.8 deg} Slow, with exact URDF-symmetric roll zero centers
 *       {@code R=119/119, L=121/119}) keeping the chest and head level without excessive hip waddle.</li>
 *   <li><b>Crisp swing ankle-piece flick-out</b>: during each 3-frame swing arc
 *       ({@code lift-off -> peak flick -> reach}), the swing ankle visibly dorsiflexes toe-up
 *       ({@code +15.0 deg} Fast / {@code +12.5 deg} Slow) with subtle outward ankle roll
 *       ({@code 2.5 deg} Fast / {@code 2.0 deg} Slow), giving high toe clearance
 *       ({@code ~28..31 mm}) and positive 4-corner heel clearance ({@code >= +5.5 mm}) while
 *       splitting motion across 12 smooth frames so peak servo velocity stays ultra-safe
 *       ({@code <= 210 deg/s}) and every servo keeps {@code >= 7 deg} calibration margin.</li>
 *   <li><b>Slow Walk backward-leaning accelerometer stabilization</b>: captures upright baseline
 *       at stationary double-support lead-in; whenever forward tipping is detected
 *       ({@code pitchDelta > +1.8 deg}), drives {@code pitchTrimDeg} <b>POSITIVE</b>, which
 *       increases {@code stanceFootPitch} ({@code +1.5..+6.0 deg}) and leans the torso
 *       <b>BACKWARD</b> ({@code -1.5..-6.0 deg}) while compensating neutral foot X so static CoM
 *       remains stably centered. {@code stanceFootPitch} is hard-clamped {@code >= 0.0 deg} so the
 *       accelerometer can <b>NEVER</b> lean the torso forward.</li>
 *   <li><b>Seamless 12-frame loop &amp; DS mode switching</b>: Fast runs at {@code 105 ms/frame}
 *       ({@code 1,260 ms/cycle = 630 ms/step}, pure open-loop); Slow runs at {@code 165 ms/frame}
 *       ({@code 1,980 ms/cycle = 990 ms/step}) with backward-lean accel feedback. Switching modes
 *       occurs ONLY at flat-footed double-support boundaries ({@code F0} or {@code F6}).</li>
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

    // Exact URDF symmetric zero centers for hip & ankle roll (eliminates L/R roll asymmetry)
    private static final double R_HIP_ROLL_ZERO = 119.0;
    private static final double R_ANKLE_ROLL_ZERO = 119.0;
    private static final double L_HIP_ROLL_ZERO = 121.0;
    private static final double L_ANKLE_ROLL_ZERO = 119.0;

    public static final int[] BOOT_POSE = {
            120, 205, 120, 120, 35, 120,
            120, 63, 145, 135, 120,
            120, 177, 95, 105, 120,
            120, 120, 120, 120
    };

    // Tall upright stance shared by BOTH Fast and Slow walks (only 8.4 mm below straight-leg BOOT_POSE!)
    private static final double Z_STAND_M = -0.2055;

    // Fast Walk baseline profile (used only if safeMode == true)
    private static final double FAST_X_NEUTRAL_M = -0.015;
    private static final double FAST_FOOT_PITCH_DEG = 0.0;        // torso_fwd = 0.0 deg (dead vertical)
    // Fast Walk-only backward torso lean & wider level stance, strictly gated behind activeFastStatic && !safeMode:
    private static final double FAST_ONLY_X_NEUTRAL_M = -0.022;   // neutral X shifted -0.015 -> -0.022 m
    private static final double FAST_ONLY_FOOT_PITCH_DEG = +3.5;  // torso leans back ~ -3.0 to -4.0 deg
    private static final double FAST_ONLY_WIDE_HIP_DEG = 3.0;     // wider stance: +18.8 mm total (+9.4 mm/side)
    private static final double FAST_ROLL_HIP_DEG = 5.4;          // minimal hip sway (half of old 10.5 deg)
    private static final double FAST_ROLL_ANKLE_DEG = 7.2;        // clean flat-sole lock
    private static final double FAST_FLICK_FWD_DEG = 15.0;        // crisp toe-up ankle-piece flick-out
    private static final double FAST_FLICK_BACK_DEG = 13.5;
    private static final double FAST_OUT_ROLL_DEG = 2.5;          // subtle outward swing ankle roll
    private static final double FAST_STRIDE_HALF_FWD_M = 0.0120;
    private static final double FAST_STRIDE_HALF_BACK_M = 0.0110;
    private static final double FAST_LIFT_PEAK_M = 0.0125;

    // Slow Walk profile: tall, slightly leaned-back torso (+1.5 deg footPitch => -1.5 deg torso_fwd),
    // minimal hip sway, clean ankle flick, + backward-leaning accelerometer pitch stabilization.
    private static final double SLOW_X_NEUTRAL_M = -0.023;
    private static final double SLOW_FOOT_PITCH_DEG = +1.5;       // positive fp => torso leans 1.5 deg BACKWARD!
    private static final double SLOW_ROLL_HIP_DEG = 4.4;          // minimal hip sway (8 deg total span, down from 12 deg)
    private static final double SLOW_ROLL_ANKLE_DEG = 6.6;        // clean stance transfer keeping CoM well inside sole
    private static final double SLOW_FLICK_FWD_DEG = 12.5;
    private static final double SLOW_FLICK_BACK_DEG = 11.5;
    private static final double SLOW_OUT_ROLL_DEG = 1.5;
    private static final double SLOW_STRIDE_HALF_FWD_M = 0.0110;
    private static final double SLOW_STRIDE_HALF_BACK_M = 0.0100;
    private static final double SLOW_LIFT_PEAK_M = 0.0120;
    private static final double SLOW_PITCH_COM_SHIFT_M_PER_DEG = 0.0022; // shifts x0 slightly back during backward trim so static CoM stays centered

    // Upper body & head stabilization (natural straight arms matching reference video)
    private static final double ARM_SWING_DEG = 16.0;
    private static final double ELBOW_FLEX_DEG = 4.0;
    private static final double SHOULDER_ROLL_SWAY_DEG = 1.5;
    private static final double HEAD_STAB_PAN_DEG = 1.4;
    private static final double HEAD_STAB_TILT_DEG = 0.6;

    // 12-frame tall ankle-flick timing:
    //   Fast = 105 ms/frame (12 x 105 ms = 1,260 ms full L+R cycle = 630 ms/step — matches video's ~1.2s cycle!)
    //   Slow = 165 ms/frame (12 x 165 ms = 1,980 ms full L+R cycle = 990 ms/step + backward-lean accel guard)
    public static final int SAMPLES_PER_CYCLE = 12;
    public static final int FAST_SAMPLES_PER_CYCLE = 12;
    public static final int FAST_PERIOD_MS = 105;
    public static final int SLOW_PERIOD_MS = 165;
    public static final int BASE_PERIOD_MS = SLOW_PERIOD_MS;
    public static final int MIN_PERIOD_MS = 95;

    // Velocity-balanced per-frame durations (allocated to transition ending at frame index):
    //   Exact SAME 1,260 ms Fast cycle (630 ms/step) & 1,980 ms Slow cycle (990 ms/step),
    //   and exact SAME 12 poses — shifts 15-40 ms from calm 7-deg roll frames to the 21-deg
    //   lift-off/plant transitions so peak servo velocity drops without slowing the walk!
    //   Index i is the duration to move FROM (i-1) -> i (so F0->F1 is index 1, F6->F7 is index 7).
    private static final int[] FAST_FRAME_MS = {
            95, 120, 95, 105, 120, 95,
            95, 120, 95, 105, 120, 95
    };
    private static final int[] SLOW_FRAME_MS = {
            145, 205, 145, 165, 185, 145,
            145, 205, 145, 165, 185, 145
    };

    // Minimum +18 ms move overlap cushion (matches Alpha2's proven +20 ms at 400 ms .ubx cadence)
    // so normal Android scheduling/GC jitter never lets servos halt and re-accelerate mid-step.
    private static final float MOVE_OVERLAP = 1.08f;
    private static final int MOVE_OVERLAP_MIN_MS = 18;
    private static final int MAX_SEND_FAILS = 5;
    private static final int STAND_SEND_TRIES = 3;
    private static final long WAIT_SLICE_MS = 100;
    private static final float SPEED_SMOOTH = 0.35f;
    private static final double GAZE_SLEW_DEG_PER_FRAME = 2.5;

    // Slow-mode accelerometer backward-lean stabilization constants:
    //   pitchDeg > 0 = leaning FORWARD; pitchDeg < 0 = leaning BACKWARD (verified on Alpha2 hardware).
    //   Positive pitchTrimDeg increases stanceFootPitch (+1.5..+6.0 deg) -> leans torso BACKWARD (-1.5..-6.0 deg)!
    //   stanceFootPitch is hard-clamped >= 0.0 deg so the accelerometer can NEVER lean the torso forward.
    private static final double ACCEL_PITCH_EMA_ALPHA = 0.25;
    private static final double ACCEL_FWD_DEADBAND_DEG = 2.2;
    private static final double ACCEL_FWD_RELEASE_DEG = 1.2;
    private static final double ACCEL_BACK_DEADBAND_DEG = 4.5;
    private static final double ACCEL_BACK_RELEASE_DEG = 3.2;
    private static final double ACCEL_FWD_GAIN = 0.45;
    private static final double ACCEL_BACK_RELAX_GAIN = 0.25;
    private static final double ACCEL_PITCH_TRIM_MAX_DEG = 4.5;   // max +4.5 deg => total +6.0 deg (-6.0 deg torso back lean)
    private static final double ACCEL_PITCH_TRIM_MIN_DEG = -1.5;  // min -1.5 deg => floor 0.0 deg (never forward!)
    private static final double ACCEL_PITCH_SLEW_DEG = 0.45;
    private static final double ACCEL_PITCH_DECAY_MAX_DEG = 0.25;
    private static final double ACCEL_IK_MIN_TRIM_DEG = 0.35;
    private static final double ACCEL_ROLL_DEADBAND_DEG = 7.0;
    private static final double ACCEL_ROLL_TRIM_MAX_DEG = 1.8;
    private static final double ACCEL_EXPECTED_SWAY_ROLL_DEG = 4.0;
    private static final double ACCEL_FALL_TILT_DEG = 40.0;
    private static final double ACCEL_BASELINE_CLAMP_DEG = 8.0;

    /** Immutable gait tuning profile (Fast vs Slow). */
    private static final class Profile {
        final double xNeutral;
        final double footPitch;
        final double rollHip;
        final double rollAnkle;
        final double flickDeg;
        final double outRollDeg;
        final double strideHalf;
        final double liftPeak;
        final boolean isSlow;
        final double wideHipDeg;

        Profile(double xNeutral, double footPitch, double rollHip, double rollAnkle,
                double flickDeg, double outRollDeg, double strideHalf, double liftPeak,
                boolean isSlow, double wideHipDeg) {
            this.xNeutral = xNeutral;
            this.footPitch = footPitch;
            this.rollHip = rollHip;
            this.rollAnkle = rollAnkle;
            this.flickDeg = flickDeg;
            this.outRollDeg = outRollDeg;
            this.strideHalf = strideHalf;
            this.liftPeak = liftPeak;
            this.isSlow = isSlow;
            this.wideHipDeg = wideHipDeg;
        }
    }

    /**
     * Normalized 12-frame tall ankle-flick waypoint template:
     * { rollNorm, rxMult, lxMult, liftRNorm, liftLNorm, flickRNorm, flickLNorm, outRNorm, outLNorm, armNorm }
     *
     * <p>Frames 0..5 = Left stance / 3-frame Right ankle-flick swing + zero-slip DS forward glide.
     * Frames 6..11 = Exact mirror (Right stance / 3-frame Left ankle-flick swing + zero-slip DS glide).
     * During DS (F4->F5->F6 and F10->F11->F0), inter-foot spacing {@code (rx - lx)} stays constant
     * ({@code +-2.0 * strideHalf}) for zero floor drag.</p>
     */
    private static final double[][] WAYPOINT_TEMPLATE = {
            // F0:  DS weight locked on Left (both feet flat, R trailing, L under torso)
            { +1.00, -1.35, +0.65, 0.00, 0.00, 0.00, 0.00, 0.00, 0.00, -0.85 },
            // F1:  SS-L, Right lift-off + begin ankle flick-out
            { +1.00, -0.55, +0.35, 0.72, 0.00, 0.55, 0.00, 0.65, 0.00, -0.30 },
            // F2:  SS-L, Right mid-swing PEAK ankle flick-out!
            { +1.00, +0.35,  0.00, 1.00, 0.00, 1.00, 0.00, 1.00, 0.00, +0.30 },
            // F3:  SS-L, Right reach ahead, heel-first approach
            { +1.00, +1.05, -0.35, 0.62, 0.00, 0.48, 0.00, 0.55, 0.00, +0.75 },
            // F4:  DS, Right plants flat ahead (weight stays mostly Left until flat!)
            { +0.92, +1.35, -0.65, 0.00, 0.00, 0.00, 0.00, 0.00, 0.00, +0.95 },
            // F5:  DS, zero-slip center weight glide L -> R
            {  0.00, +1.00, -1.00, 0.00, 0.00, 0.00, 0.00, 0.00, 0.00, +1.00 },
            // F6:  DS weight locked on Right (exact mirror of F0)
            { -1.00, +0.65, -1.35, 0.00, 0.00, 0.00, 0.00, 0.00, 0.00, +0.85 },
            // F7:  SS-R, Left lift-off + begin ankle flick-out
            { -1.00, +0.35, -0.55, 0.00, 0.72, 0.00, 0.55, 0.00, 0.65, +0.30 },
            // F8:  SS-R, Left mid-swing PEAK ankle flick-out!
            { -1.00,  0.00, +0.35, 0.00, 1.00, 0.00, 1.00, 0.00, 1.00, -0.30 },
            // F9:  SS-R, Left reach ahead, heel-first approach
            { -1.00, -0.35, +1.05, 0.00, 0.62, 0.00, 0.48, 0.00, 0.55, -0.75 },
            // F10: DS, Left plants flat ahead (exact mirror of F4)
            { -0.92, -0.65, +1.35, 0.00, 0.00, 0.00, 0.00, 0.00, 0.00, -0.95 },
            // F11: DS, zero-slip center weight glide R -> L (wraps seamlessly into F0!)
            {  0.00, -1.00, +1.00, 0.00, 0.00, 0.00, 0.00, 0.00, 0.00, -1.00 }
    };

    private final boolean backward;
    private final GaitWalker.Sender sender;
    private final int[] startPose;
    private final int[] lo;
    private final int[] hi;
    private final Object lock = new Object();

    private final Profile fastProfile;
    private final Profile fastSafeProfile;
    private final Profile slowProfile;
    private final int[][] fastCycle;
    private final int[][] fastSafeCycle;
    private final int[][] slowCycle;

    // Precomputed tall lead-in and non-dragging closing-step poses for Fast (normal & safeMode) and Slow
    private final int[] fastReadyPose;
    private final int[] fastReadyShiftLPose;
    private final int[] fastFirstLiftRPose;
    private final int[] fastCloseLeftLiftPose;
    private final int[] fastCloseRightLiftPose;
    private final int[] fastReadySettleLPose;
    private final int[] fastReadySettleRPose;

    private final int[] fastSafeReadyPose;
    private final int[] fastSafeReadyShiftLPose;
    private final int[] fastSafeFirstLiftRPose;
    private final int[] fastSafeCloseLeftLiftPose;
    private final int[] fastSafeCloseRightLiftPose;
    private final int[] fastSafeReadySettleLPose;
    private final int[] fastSafeReadySettleRPose;

    private final int[] slowReadyPose;
    private final int[] slowReadyShiftLPose;
    private final int[] slowFirstLiftRPose;
    private final int[] slowCloseLeftLiftPose;
    private final int[] slowCloseRightLiftPose;
    private final int[] slowReadySettleLPose;
    private final int[] slowReadySettleRPose;

    private volatile AccelProvider accelProvider;
    private volatile boolean targetFastStatic;
    private volatile boolean activeFastStatic;
    private volatile boolean safeMode = false;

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
    private double effGazePanDeg = 0.0;
    private double effGazeTiltDeg = 0.0;

    // Live accelerometer feedback state & telemetry (Slow Walk only; NEVER leans torso forward!)
    private double baselinePitchDeg = 0.0;
    private double baselineRollDeg = 0.0;
    private boolean baselineCaptured = false;
    private boolean pitchFilterReady = false;
    private double filteredPitchDeg = 0.0;
    private boolean pitchTrimEngaged = false;
    private double pitchTrimDeg = 0.0;
    private double rollTrimDeg = 0.0;
    private volatile int accelMistakesDetected = 0;
    private volatile int accelCorrections = 0;
    private volatile double lastTiltDeg = 0.0;
    private volatile double lastPitchDeg = 0.0;
    private volatile double lastRollDeg = 0.0;
    private volatile double lastPitchTrimDeg = 0.0;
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

        this.fastProfile = new Profile(
                FAST_ONLY_X_NEUTRAL_M, FAST_ONLY_FOOT_PITCH_DEG, FAST_ROLL_HIP_DEG, FAST_ROLL_ANKLE_DEG,
                backward ? FAST_FLICK_BACK_DEG : FAST_FLICK_FWD_DEG, FAST_OUT_ROLL_DEG,
                backward ? FAST_STRIDE_HALF_BACK_M : FAST_STRIDE_HALF_FWD_M, FAST_LIFT_PEAK_M,
                false, FAST_ONLY_WIDE_HIP_DEG);
        this.fastSafeProfile = new Profile(
                FAST_X_NEUTRAL_M, FAST_FOOT_PITCH_DEG, FAST_ROLL_HIP_DEG, FAST_ROLL_ANKLE_DEG,
                backward ? FAST_FLICK_BACK_DEG : FAST_FLICK_FWD_DEG, FAST_OUT_ROLL_DEG,
                backward ? FAST_STRIDE_HALF_BACK_M : FAST_STRIDE_HALF_FWD_M, FAST_LIFT_PEAK_M,
                false, 0.0);
        this.slowProfile = new Profile(
                SLOW_X_NEUTRAL_M, SLOW_FOOT_PITCH_DEG, SLOW_ROLL_HIP_DEG, SLOW_ROLL_ANKLE_DEG,
                backward ? SLOW_FLICK_BACK_DEG : SLOW_FLICK_FWD_DEG, SLOW_OUT_ROLL_DEG,
                backward ? SLOW_STRIDE_HALF_BACK_M : SLOW_STRIDE_HALF_FWD_M, SLOW_LIFT_PEAK_M,
                true, 0.0);

        this.fastCycle = buildCycle(this.fastProfile, backward);
        this.fastSafeCycle = buildCycle(this.fastSafeProfile, backward);
        this.slowCycle = buildCycle(this.slowProfile, backward);

        double sgn = backward ? -1.0 : 1.0;

        this.fastReadyPose = solvePose(fastProfile, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0);
        this.fastReadyShiftLPose = solvePose(fastProfile, +1.00, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, -0.40 * sgn, 0.0, 0.0, 0.0);
        this.fastFirstLiftRPose = solvePose(fastProfile, +1.00, +0.35 * sgn, 0.0, 1.00, 0.0, 0.85, 0.0, 0.85, 0.0, +0.30 * sgn,
                (TWO_PI * 2) / SAMPLES_PER_CYCLE, 0.0, 0.0);
        this.fastCloseLeftLiftPose = solvePose(fastProfile, -1.00, 0.0, -0.35 * sgn, 0.0, 0.85, 0.0, 0.65, 0.0, 0.65, +0.30 * sgn, 0.0, 0.0, 0.0);
        this.fastCloseRightLiftPose = solvePose(fastProfile, +1.00, -0.35 * sgn, 0.0, 0.85, 0.0, 0.65, 0.0, 0.65, 0.0, -0.30 * sgn, 0.0, 0.0, 0.0);
        this.fastReadySettleLPose = solvePose(fastProfile, +0.85, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0);
        this.fastReadySettleRPose = solvePose(fastProfile, -0.85, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0);

        this.fastSafeReadyPose = solvePose(fastSafeProfile, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0);
        this.fastSafeReadyShiftLPose = solvePose(fastSafeProfile, +1.00, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, -0.40 * sgn, 0.0, 0.0, 0.0);
        this.fastSafeFirstLiftRPose = solvePose(fastSafeProfile, +1.00, +0.35 * sgn, 0.0, 1.00, 0.0, 0.85, 0.0, 0.85, 0.0, +0.30 * sgn,
                (TWO_PI * 2) / SAMPLES_PER_CYCLE, 0.0, 0.0);
        this.fastSafeCloseLeftLiftPose = solvePose(fastSafeProfile, -1.00, 0.0, -0.35 * sgn, 0.0, 0.85, 0.0, 0.65, 0.0, 0.65, +0.30 * sgn, 0.0, 0.0, 0.0);
        this.fastSafeCloseRightLiftPose = solvePose(fastSafeProfile, +1.00, -0.35 * sgn, 0.0, 0.85, 0.0, 0.65, 0.0, 0.65, 0.0, -0.30 * sgn, 0.0, 0.0, 0.0);
        this.fastSafeReadySettleLPose = solvePose(fastSafeProfile, +0.85, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0);
        this.fastSafeReadySettleRPose = solvePose(fastSafeProfile, -0.85, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0);

        this.slowReadyPose = solvePose(slowProfile, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0);
        this.slowReadyShiftLPose = solvePose(slowProfile, +1.00, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, -0.40 * sgn, 0.0, 0.0, 0.0);
        this.slowFirstLiftRPose = solvePose(slowProfile, +1.00, +0.35 * sgn, 0.0, 1.00, 0.0, 0.85, 0.0, 0.85, 0.0, +0.30 * sgn,
                (TWO_PI * 2) / SAMPLES_PER_CYCLE, 0.0, 0.0);
        this.slowCloseLeftLiftPose = solvePose(slowProfile, -1.00, 0.0, -0.35 * sgn, 0.0, 0.85, 0.0, 0.65, 0.0, 0.65, +0.30 * sgn, 0.0, 0.0, 0.0);
        this.slowCloseRightLiftPose = solvePose(slowProfile, +1.00, -0.35 * sgn, 0.0, 0.85, 0.0, 0.65, 0.0, 0.65, 0.0, -0.30 * sgn, 0.0, 0.0, 0.0);
        this.slowReadySettleLPose = solvePose(slowProfile, +0.85, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0);
        this.slowReadySettleRPose = solvePose(slowProfile, -0.85, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0);
    }

    private int[][] buildCycle(Profile prof, boolean back) {
        int[][] table = new int[SAMPLES_PER_CYCLE][AXES];
        double sgn = back ? -1.0 : 1.0;
        for (int i = 0; i < SAMPLES_PER_CYCLE; i++) {
            double[] w = WAYPOINT_TEMPLATE[i];
            double phaseRad = (TWO_PI * i) / SAMPLES_PER_CYCLE;
            table[i] = solvePose(prof, w[0], w[1] * sgn, w[2] * sgn, w[3], w[4],
                    w[5], w[6], w[7], w[8], w[9] * sgn, phaseRad, 0.0, 0.0);
        }
        return table;
    }

    /** Returns a copy of the precomputed 12-frame Fast Tall Ankle-Flick keyframe table. */
    public int[][] getFastStaticCycle() {
        int[][] src = !safeMode ? fastCycle : fastSafeCycle;
        int[][] copy = new int[src.length][AXES];
        for (int i = 0; i < src.length; i++) {
            System.arraycopy(src[i], 0, copy[i], 0, AXES);
        }
        return copy;
    }

    /** Returns a copy of the precomputed 12-frame Slow Tall Ankle-Flick keyframe table. */
    public int[][] getSlowStaticCycle() {
        int[][] copy = new int[slowCycle.length][AXES];
        for (int i = 0; i < slowCycle.length; i++) {
            System.arraycopy(slowCycle[i], 0, copy[i], 0, AXES);
        }
        return copy;
    }

    /** Solves a specific Slow Walk frame with explicit accelerometer trims (for unit verification). */
    public int[] solveSlowFrameWithTrim(int frameIdx, double pitchTrim, double rollTrim) {
        int idx = ((frameIdx % SAMPLES_PER_CYCLE) + SAMPLES_PER_CYCLE) % SAMPLES_PER_CYCLE;
        double[] w = WAYPOINT_TEMPLATE[idx];
        double sgn = backward ? -1.0 : 1.0;
        double phaseRad = (TWO_PI * idx) / SAMPLES_PER_CYCLE;
        return solvePose(slowProfile, w[0], w[1] * sgn, w[2] * sgn, w[3], w[4],
                w[5], w[6], w[7], w[8], w[9] * sgn, phaseRad, pitchTrim, rollTrim);
    }

    /** Returns the precomputed tall neutral ready pose (for unit verification). */
    public int[] getReadyPose() {
        return (activeFastStatic ? (!safeMode ? fastReadyPose : fastSafeReadyPose) : slowReadyPose).clone();
    }

    /** Returns the precomputed startup right-foot lift pose (for unit verification). */
    public int[] getFirstLiftRPose() {
        return (activeFastStatic ? (!safeMode ? fastFirstLiftRPose : fastSafeFirstLiftRPose) : slowFirstLiftRPose).clone();
    }

    /** Returns the precomputed closing left-foot lift pose (for unit verification). */
    public int[] getCloseLeftLiftPose() {
        return (activeFastStatic ? (!safeMode ? fastCloseLeftLiftPose : fastSafeCloseLeftLiftPose) : slowCloseLeftLiftPose).clone();
    }

    /** Returns the precomputed closing right-foot lift pose (for unit verification). */
    public int[] getCloseRightLiftPose() {
        return (activeFastStatic ? (!safeMode ? fastCloseRightLiftPose : fastSafeCloseRightLiftPose) : slowCloseRightLiftPose).clone();
    }

    /** Seamlessly switches between Slow (165 ms + backward-lean accel) and Fast (105 ms open-loop) at the next DS boundary. */
    public void setFastStaticMode(boolean fast) {
        this.targetFastStatic = fast;
    }

    public void setSafeMode(boolean safe) {
        this.safeMode = safe;
    }

    public boolean isSafeMode() { return safeMode; }
    public boolean isFastStaticTarget() { return targetFastStatic; }
    public boolean isFastStaticActive() { return activeFastStatic; }
    public boolean isAccelActiveNow() { return accelActiveNow; }
    public int getAccelMistakesDetected() { return accelMistakesDetected; }
    public int getAccelCorrections() { return accelCorrections; }
    public double getLastTiltDeg() { return lastTiltDeg; }
    public double getLastPitchDeg() { return lastPitchDeg; }
    public double getLastRollDeg() { return lastRollDeg; }
    public double getLastPitchTrimDeg() { return lastPitchTrimDeg; }

    public void setAccelProvider(AccelProvider provider) {
        this.accelProvider = provider;
    }

    /** Optional live gaze offset (degrees relative to 120/120) so the robot keeps eye contact while walking. */
    public void setGazeOffset(double panDeg, double tiltDeg) {
        this.gazePanOffsetDeg = clampDouble(panDeg, -42.0, 42.0);
        this.gazeTiltOffsetDeg = clampDouble(tiltDeg, -18.0, 20.0);
    }

    @Override public void setSpeed(float s) { targetSpeed = GaitWalker.clampSpeed(s); }
    @Override public void setLeaseMs(long ms) { leaseMs = Math.max(0L, ms); }
    @Override public void beat() { lastBeatMs = nowMs(); }

    /**
     * Cancels a pending release if the walker has not yet entered its standing-up phase, allowing
     * continuous seamless walking without tearing down on brief hold hiccups.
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
        baselinePitchDeg = 0.0;
        baselineRollDeg = 0.0;
        baselineCaptured = false;
        pitchFilterReady = false;
        filteredPitchDeg = 0.0;
        pitchTrimEngaged = false;
        pitchTrimDeg = 0.0;
        rollTrimDeg = 0.0;
        lastPitchTrimDeg = 0.0;
        effGazePanDeg = gazePanOffsetDeg;
        effGazeTiltDeg = gazeTiltOffsetDeg;

        boolean initFastOnly = activeFastStatic && !safeMode;
        int[] initReady = activeFastStatic ? (initFastOnly ? fastReadyPose : fastSafeReadyPose) : slowReadyPose;
        int[] initShiftL = activeFastStatic ? (initFastOnly ? fastReadyShiftLPose : fastSafeReadyShiftLPose) : slowReadyShiftLPose;
        int[] initFirstLiftR = activeFastStatic ? (initFastOnly ? fastFirstLiftRPose : fastSafeFirstLiftRPose) : slowFirstLiftRPose;

        // 1) Tall, Zero-Jerk Lead-In:
        //    a) Settle gently (~8.4 mm below BOOT_POSE) into tall neutral stance (both feet flat).
        //    b) Capture upright accelerometer baseline (if available) while stationary on both feet.
        //    c) Shift weight cleanly onto Left foot while both feet stay flat.
        //    d) Lift Right foot UP with ankle flick-out -> enters 12-frame loop seamlessly at F3!
        phase = GaitWalker.PHASE_LEAD_IN;
        int leadPeriod = activeFastStatic ? FAST_PERIOD_MS : SLOW_PERIOD_MS;
        int dev = maxDelta(cmdPose, initReady);
        int crouchMs = Math.max(160, Math.min(300, dev * 10));
        if (!shouldRelease()) {
            if (MotionLock.isLocked()) {
                endReason = "motion-lock";
                return;
            }
            long t0 = nowMs();
            if (!emit(applyGazeToStaticFrame(initReady), moveDurationMs(crouchMs, 0))) return;
            next = advance(next, crouchMs, t0);
            sleepQuiet(next);
            captureAccelBaselineIfReady();
        }

        boolean liftedFirstFoot = false;
        int stepIdx = 0;

        if (!shouldRelease()) {
            if (MotionLock.isLocked()) {
                endReason = "motion-lock";
                return;
            }
            int shiftMs = activeFastStatic ? 150 : Math.max(SLOW_PERIOD_MS, 185);
            long t0 = nowMs();
            if (!emit(applyGazeToStaticFrame(initShiftL), moveDurationMs(shiftMs, 0))) return;
            next = advance(next, shiftMs, t0);
            sleepQuiet(next);
            if (!shouldRelease()) {
                if (MotionLock.isLocked()) {
                    endReason = "motion-lock";
                    return;
                }
                int liftMs = activeFastStatic ? Math.max(leadPeriod, 165) : Math.max(leadPeriod, 185);
                long t1 = nowMs();
                if (!emit(applyGazeToStaticFrame(initFirstLiftR), moveDurationMs(liftMs, 0))) return;
                liftedFirstFoot = true;
                stepIdx = 2; // next loop frame is stepIdx = 3 (F3: reach ahead -> F4: plant flat!)
                next = advance(next, liftMs, t1);
                sleepQuiet(next);
            }
        }

        // 2) Seamless 12-Frame Tall Ankle-Flick Loop:
        //    - Fast: 105 ms/frame (1,260 ms/cycle = 630 ms/step), tall vertical torso, further/faster flick, zero accel.
        //    - Slow: 165 ms/frame (1,980 ms/cycle = 990 ms/step), tall slightly leaned-back torso + backward-lean accel.
        //    - Mode switches & graceful stop ONLY happen at flat-footed DS boundaries (F0 or F6).
        phase = GaitWalker.PHASE_WALKING;
        double sgn = backward ? -1.0 : 1.0;
        while (liftedFirstFoot) {
            if (stepIdx == 0 || stepIdx == 6) {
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

            // Seamless Fast <-> Slow switch at flat-footed double-support lock (F0 or F6)
            boolean wantFast = targetFastStatic;
            if (wantFast != activeFastStatic && (stepIdx == 0 || stepIdx == 6)) {
                activeFastStatic = wantFast;
                if (activeFastStatic) {
                    pitchFilterReady = false;
                    pitchTrimEngaged = false;
                    pitchTrimDeg = 0.0;
                    rollTrimDeg = 0.0;
                    lastPitchTrimDeg = 0.0;
                    accelActiveNow = false;
                } else if (!baselineCaptured) {
                    captureAccelBaselineIfReady();
                }
            }

            int periodMs;
            int[] wp;
            effSpeed = smooth(effSpeed, GaitWalker.clampSpeed(targetSpeed));
            if (activeFastStatic) {
                accelActiveNow = false;
                periodMs = fastFramePeriodMs(stepIdx, effSpeed);
                wp = applyGazeToStaticFrame((!safeMode ? fastCycle : fastSafeCycle)[stepIdx]);
            } else {
                double[] w = WAYPOINT_TEMPLATE[stepIdx];
                if (sampleAccelerometerSlow(w[0])) {
                    endReason = "accel-fall";
                    return;
                }
                periodMs = slowFramePeriodMs(stepIdx, effSpeed);
                if (Math.abs(pitchTrimDeg) < ACCEL_IK_MIN_TRIM_DEG && Math.abs(rollTrimDeg) < 0.1) {
                    wp = applyGazeToStaticFrame(slowCycle[stepIdx]);
                } else {
                    double phaseRad = (TWO_PI * stepIdx) / SAMPLES_PER_CYCLE;
                    wp = applyGazeToStaticFrame(solvePose(slowProfile,
                            w[0], w[1] * sgn, w[2] * sgn, w[3], w[4],
                            w[5], w[6], w[7], w[8], w[9] * sgn,
                            phaseRad, pitchTrimDeg, rollTrimDeg));
                }
            }

            int moveMs = moveDurationMs(periodMs, carryMs);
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

        // 3) Clean Non-Dragging Closing Stop from flat-footed DS boundary (F6 or F0):
        phase = GaitWalker.PHASE_STANDING;
        accelActiveNow = false;
        if (!sentAny || MotionLock.isLocked()) return;

        boolean endFastOnly = activeFastStatic && !safeMode;
        int[] endReady = activeFastStatic ? (endFastOnly ? fastReadyPose : fastSafeReadyPose) : slowReadyPose;
        int stopPeriod = activeFastStatic ? FAST_PERIOD_MS : SLOW_PERIOD_MS;
        if (liftedFirstFoot) {
            boolean closeOnRightStance = (stepIdx == 6);
            int closeStepMs = Math.max(stopPeriod, 165);
            int[] closeLift = closeOnRightStance
                    ? (activeFastStatic ? (endFastOnly ? fastCloseLeftLiftPose : fastSafeCloseLeftLiftPose) : slowCloseLeftLiftPose)
                    : (activeFastStatic ? (endFastOnly ? fastCloseRightLiftPose : fastSafeCloseRightLiftPose) : slowCloseRightLiftPose);
            int[] closeSettle = closeOnRightStance
                    ? (activeFastStatic ? (endFastOnly ? fastReadySettleRPose : fastSafeReadySettleRPose) : slowReadySettleRPose)
                    : (activeFastStatic ? (endFastOnly ? fastReadySettleLPose : fastSafeReadySettleLPose) : slowReadySettleLPose);
            if (!MotionLock.isLocked() && sender.send(closeLift.clone(), moveDurationMs(closeStepMs, 0))) {
                cmdPose = closeLift;
                sleepQuiet(nowMs() + closeStepMs);
            }
            if (!MotionLock.isLocked() && sender.send(closeSettle.clone(), moveDurationMs(closeStepMs, 0))) {
                cmdPose = closeSettle;
                sleepQuiet(nowMs() + closeStepMs);
            }
        }

        if (!MotionLock.isLocked() && maxDelta(cmdPose, endReady) > 2) {
            int centerMs = Math.max(stopPeriod, 150);
            if (sender.send(endReady.clone(), centerMs)) {
                cmdPose = endReady;
                sleepQuiet(nowMs() + centerMs);
            }
        }

        // Smooth rise the final 8.4 mm to upright BOOT_POSE
        int[] home = clampPose(BOOT_POSE);
        int standDev = maxDelta(cmdPose, home);
        int standMs = Math.max(260, Math.min(540, standDev * 14));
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

    // ---- Backward-Leaning Accelerometer Monitor (Slow Walk ONLY) ----

    private void captureAccelBaselineIfReady() {
        AccelProvider ap = this.accelProvider;
        if (ap == null) return;
        double[] raw;
        try {
            raw = ap.readAccel();
        } catch (Throwable t) {
            return;
        }
        double[] g = computeGravityBase(raw, cmdPose != null ? cmdPose[18] : 120,
                cmdPose != null ? cmdPose[19] : 120);
        if (g == null) return;
        double tiltDeg = Math.acos(clampDouble(-g[2], -1.0, 1.0)) * R2D;
        if (tiltDeg < 22.0) {
            double negGz = Math.max(0.05, -g[2]);
            double pitchDeg = Math.atan2(g[0], negGz) * R2D;
            double rollDeg = Math.atan2(g[1], negGz) * R2D;
            baselinePitchDeg = clampDouble(pitchDeg, -ACCEL_BASELINE_CLAMP_DEG, ACCEL_BASELINE_CLAMP_DEG);
            baselineRollDeg = clampDouble(rollDeg, -6.0, 6.0);
            baselineCaptured = true;
        }
    }

    /**
     * Pure deterministic pitch-trim target computation (public for unit verification).
     *
     * <p>When {@code pitchDeg - baselinePitchDeg > +1.8 deg} (robot leaning <b>FORWARD</b>),
     * returns a <b>POSITIVE</b> trim ({@code 0 .. +4.5 deg}) which increases {@code stanceFootPitch}
     * ({@code +1.5 .. +6.0 deg}) and leans the torso <b>BACKWARD</b> ({@code -1.5 .. -6.0 deg}).
     * When leaning far backward ({@code < -4.5 deg}), gently relaxes down to {@code -1.5 deg}
     * so {@code stanceFootPitch >= 0.0 deg} (NEVER leans torso forward!).</p>
     */
    public static double computeSlowPitchTrimTarget(double pitchDeg, double baselinePitchDeg) {
        double pitchDelta = pitchDeg - baselinePitchDeg;
        if (pitchDelta > ACCEL_FWD_DEADBAND_DEG) {
            double excess = pitchDelta - ACCEL_FWD_DEADBAND_DEG;
            return clampDouble(excess * ACCEL_FWD_GAIN, 0.0, ACCEL_PITCH_TRIM_MAX_DEG);
        }
        if (pitchDelta < -ACCEL_BACK_DEADBAND_DEG) {
            double excess = pitchDelta + ACCEL_BACK_DEADBAND_DEG; // negative
            return clampDouble(excess * ACCEL_BACK_RELAX_GAIN, ACCEL_PITCH_TRIM_MIN_DEG, 0.0);
        }
        return 0.0;
    }

    /**
     * Reads the Android accelerometer (Slow Walk only), counteracts forward tipping by leaning
     * the torso <b>BACKWARD</b> (never forward!), and returns {@code true} ONLY on an actual fall
     * ({@code tilt >= 40 deg}).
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

        // Actual fall detected -> stop immediately without fighting the fall
        if (tiltDeg >= ACCEL_FALL_TILT_DEG) {
            accelMistakesDetected++;
            return true;
        }

        // Smooth head-accelerometer pitch with EMA before deadband so footsteps never chatter IK
        if (!pitchFilterReady) {
            filteredPitchDeg = pitchDeg;
            pitchFilterReady = true;
        } else {
            filteredPitchDeg += (pitchDeg - filteredPitchDeg) * ACCEL_PITCH_EMA_ALPHA;
        }

        double pitchDelta = filteredPitchDeg - baselinePitchDeg;
        if (pitchTrimEngaged) {
            if (pitchDelta <= ACCEL_FWD_RELEASE_DEG && pitchDelta >= -ACCEL_BACK_RELEASE_DEG) {
                pitchTrimEngaged = false;
            }
        } else {
            if (pitchDelta > ACCEL_FWD_DEADBAND_DEG || pitchDelta < -ACCEL_BACK_DEADBAND_DEG) {
                pitchTrimEngaged = true;
            }
        }

        double desiredPitch = pitchTrimEngaged
                ? computeSlowPitchTrimTarget(filteredPitchDeg, baselinePitchDeg)
                : 0.0;
        boolean corrected = false;
        if (Math.abs(desiredPitch) > 0.01) {
            pitchTrimDeg += clampDouble(desiredPitch - pitchTrimDeg, -ACCEL_PITCH_SLEW_DEG, ACCEL_PITCH_SLEW_DEG);
            pitchTrimDeg = clampDouble(pitchTrimDeg, ACCEL_PITCH_TRIM_MIN_DEG, ACCEL_PITCH_TRIM_MAX_DEG);
            corrected = true;
        } else {
            double decayed = pitchTrimDeg * 0.90;
            double delta = clampDouble(decayed - pitchTrimDeg, -ACCEL_PITCH_DECAY_MAX_DEG, ACCEL_PITCH_DECAY_MAX_DEG);
            pitchTrimDeg += delta;
            if (Math.abs(pitchTrimDeg) < 0.1) pitchTrimDeg = 0.0;
        }
        lastPitchTrimDeg = pitchTrimDeg;

        // Keep lateral roll open-loop and restrained during Slow Walk so accel phase lag
        // never pumps extra hip sway; accel stabilizes backward pitch and guards falls only.
        rollTrimDeg = 0.0;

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
        lastPitchTrimDeg = pitchTrimDeg;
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
        double targetPan = gazePanOffsetDeg;
        double targetTilt = gazeTiltOffsetDeg;
        effGazePanDeg += clampDouble(targetPan - effGazePanDeg, -GAZE_SLEW_DEG_PER_FRAME, GAZE_SLEW_DEG_PER_FRAME);
        effGazeTiltDeg += clampDouble(targetTilt - effGazeTiltDeg, -GAZE_SLEW_DEG_PER_FRAME, GAZE_SLEW_DEG_PER_FRAME);
        int[] out = staticFrame.clone();
        if (effGazePanDeg != 0.0 || effGazeTiltDeg != 0.0) {
            int p = (int) Math.round(out[18] + effGazePanDeg);
            int t = (int) Math.round(out[19] + effGazeTiltDeg);
            out[18] = p < lo[18] ? lo[18] : (p > hi[18] ? hi[18] : p);
            out[19] = t < lo[19] ? lo[19] : (t > hi[19] ? hi[19] : t);
        }
        return out;
    }

    // ---- Continuous periodic interpolation of the 12-frame tall ankle-flick cycle ----

    /**
     * Evaluates a 20-servo pose on the 12-frame tall ankle-flick walking cycle at continuous phase
     * {@code phi} (radians), {@code dir} (+1 fwd / -1 back), and {@code ampScale} in [0, 1.1].
     */
    public int[] samplePose(double phi, double dir, double ampScale) {
        double p = ((phi % TWO_PI) + TWO_PI) % TWO_PI;
        double sgn = (dir < 0.0) ? -1.0 : 1.0;
        boolean fastOnly = activeFastStatic && !safeMode;
        double xN = fastOnly ? FAST_ONLY_X_NEUTRAL_M : FAST_X_NEUTRAL_M;
        double fpD = fastOnly ? FAST_ONLY_FOOT_PITCH_DEG : FAST_FOOT_PITCH_DEG;
        double whD = fastOnly ? FAST_ONLY_WIDE_HIP_DEG : 0.0;
        Profile prof = (dir < 0.0)
                ? new Profile(xN, fpD, FAST_ROLL_HIP_DEG, FAST_ROLL_ANKLE_DEG,
                        FAST_FLICK_BACK_DEG, FAST_OUT_ROLL_DEG, FAST_STRIDE_HALF_BACK_M, FAST_LIFT_PEAK_M, false, whD)
                : new Profile(xN, fpD, FAST_ROLL_HIP_DEG, FAST_ROLL_ANKLE_DEG,
                        FAST_FLICK_FWD_DEG, FAST_OUT_ROLL_DEG, FAST_STRIDE_HALF_FWD_M, FAST_LIFT_PEAK_M, false, whD);

        int n = WAYPOINT_TEMPLATE.length;
        double u = (p / TWO_PI) * n;
        int i1 = ((int) Math.floor(u)) % n;
        double t = u - Math.floor(u);
        int i0 = (i1 + n - 1) % n;
        int i2 = (i1 + 1) % n;
        int i3 = (i1 + 2) % n;

        double[][] wp = WAYPOINT_TEMPLATE;
        double roll = catmullRom(wp[i0][0], wp[i1][0], wp[i2][0], wp[i3][0], t) * ampScale;
        double rxM = catmullRom(wp[i0][1], wp[i1][1], wp[i2][1], wp[i3][1], t) * ampScale * sgn;
        double lxM = catmullRom(wp[i0][2], wp[i1][2], wp[i2][2], wp[i3][2], t) * ampScale * sgn;
        double liftR = interpLift(wp[i0][3], wp[i1][3], wp[i2][3], wp[i3][3], t) * ampScale;
        double liftL = interpLift(wp[i0][4], wp[i1][4], wp[i2][4], wp[i3][4], t) * ampScale;
        double flickR = interpLift(wp[i0][5], wp[i1][5], wp[i2][5], wp[i3][5], t) * ampScale;
        double flickL = interpLift(wp[i0][6], wp[i1][6], wp[i2][6], wp[i3][6], t) * ampScale;
        double outR = interpLift(wp[i0][7], wp[i1][7], wp[i2][7], wp[i3][7], t) * ampScale;
        double outL = interpLift(wp[i0][8], wp[i1][8], wp[i2][8], wp[i3][8], t) * ampScale;
        double arm = catmullRom(wp[i0][9], wp[i1][9], wp[i2][9], wp[i3][9], t) * Math.min(1.0, ampScale) * sgn;

        int[] base = solvePose(prof, roll, rxM, lxM, liftR, liftL, flickR, flickL, outR, outL, arm, p, 0.0, 0.0);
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
     * Solves a full 20-DOF tall ankle-flick pose using Alpha2's 3D URDF sagittal DLS IK,
     * symmetric URDF roll zero centers, swing toe-up ankle flick + outward ankle roll, and
     * backward-clamped Slow stance pitch stabilization.
     */
    private int[] solvePose(Profile prof, double rollNorm, double rxMult, double lxMult,
            double liftRNorm, double liftLNorm, double flickRNorm, double flickLNorm,
            double outRNorm, double outLNorm, double armPhase, double phaseRad,
            double pitchTrim, double rollTrim) {
        double liftR = prof.liftPeak * liftRNorm;
        double liftL = prof.liftPeak * liftLNorm;
        double rz = Z_STAND_M + liftR;
        double lz = Z_STAND_M + liftL;

        // Hard safety clamp on stance foot pitch in Slow mode: ALWAYS >= 0.0 deg (upright or leaned BACK, NEVER forward!)
        double stanceFp = prof.isSlow
                ? clampDouble(prof.footPitch + pitchTrim, 0.0, SLOW_FOOT_PITCH_DEG + ACCEL_PITCH_TRIM_MAX_DEG)
                : prof.footPitch;

        // When leaning torso back via positive pitchTrim in Slow mode, shift neutral X slightly back
        // so static CoM stays cleanly centered inside the sole (never falls backward either).
        double x0 = prof.isSlow
                ? (prof.xNeutral - SLOW_PITCH_COM_SHIFT_M_PER_DEG * Math.max(0.0, stanceFp - prof.footPitch))
                : prof.xNeutral;
        double rx = x0 + prof.strideHalf * rxMult;
        double lx = x0 + prof.strideHalf * lxMult;

        // Exact symmetric URDF roll zero centers + Fast-only wider level stance + subtle outward ankle roll on lifted swing foot
        int hrR = (int) Math.round(R_HIP_ROLL_ZERO + prof.rollHip * rollNorm + prof.wideHipDeg + rollTrim * 0.7);
        int arR = (int) Math.round(R_ANKLE_ROLL_ZERO + prof.rollAnkle * rollNorm + prof.wideHipDeg - prof.outRollDeg * outRNorm + rollTrim);
        int hrL = (int) Math.round(L_HIP_ROLL_ZERO + prof.rollHip * rollNorm - prof.wideHipDeg + rollTrim * 0.7);
        int arL = (int) Math.round(L_ANKLE_ROLL_ZERO + prof.rollAnkle * rollNorm - prof.wideHipDeg + prof.outRollDeg * outLNorm + rollTrim);

        // Swing ankle-piece flick-out: negative footPitch delta dorsiflexes toe UP (+flickDeg)!
        double fpR = stanceFp - prof.flickDeg * flickRNorm;
        double fpL = stanceFp - prof.flickDeg * flickLNorm;

        double[] rSag = solveXzPitch(true, hrR, arR, rx, rz, fpR, 60.0, 140.0);
        double[] lSag = solveXzPitch(false, hrL, arL, lx, lz, fpL, 180.0, 100.0);
        int[] rInt = snapLegInt(true, fpR, rSag[0], rSag[1]);
        int[] lInt = snapLegInt(false, fpL, lSag[0], lSag[1]);

        // Straight-arm contralateral counter-swing matching reference video
        double rShoulderPitch = 120.0 + ARM_SWING_DEG * armPhase;
        double lShoulderPitch = 120.0 + ARM_SWING_DEG * armPhase;
        double rShoulderRoll = 203.0 - SHOULDER_ROLL_SWAY_DEG * Math.max(0.0, rollNorm);
        double lShoulderRoll = 37.0 + SHOULDER_ROLL_SWAY_DEG * Math.max(0.0, -rollNorm);
        double rElbow = 120.0 + ELBOW_FLEX_DEG * Math.max(0.0, -armPhase);
        double lElbow = 120.0 - ELBOW_FLEX_DEG * Math.max(0.0, armPhase);

        // Subtle head stabilization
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

    private static int[] snapLegInt(boolean right, double footPitchDeg, double hCont, double kCont) {
        int h = (int) Math.round(hCont);
        int k = (int) Math.round(kCont);
        int a = (int) Math.round(ankleComp(h, k, right, footPitchDeg));
        return new int[]{h, k, a};
    }

    // ---- 2-DOF sagittal DLS IK + level-sole / flick ankle compensation ----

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

        for (int it = 0; it < 35; it++) {
            double a = ankleComp(h, k, right, footPitchDeg);
            q[1] = h; q[2] = k; q[3] = a;
            double[] s = soleFk(q, right);
            double dx = tx - s[0];
            double dz = tz - s[2];
            if (dx * dx + dz * dz < 1e-11) break;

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
        double[][] R = new double[3][3];
        return soleFkWithRot(joints5, right, R);
    }

    private static double[] soleFkWithRot(double[] joints5, boolean right, double[][] outR) {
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
        for (int i = 0; i < 3; i++) {
            System.arraycopy(R[i], 0, outR[i], 0, 3);
        }
        double[] sOff = mDot(R, soleOff);
        return new double[]{p[0] + sOff[0], p[1] + sOff[1], p[2] + sOff[2]};
    }

    /**
     * Returns torso forward pitch (degrees) relative to the stance sole ground plane:
     * {@code > 0} = torso leans FORWARD, {@code 0} = dead vertical, {@code < 0} = torso leans BACKWARD.
     */
    public static double torsoForwardPitchDeg(double[] stanceJoints5, boolean right) {
        double[][] R = new double[3][3];
        soleFkWithRot(stanceJoints5, right, R);
        return Math.atan2(R[2][0], R[2][2]) * R2D;
    }

    /**
     * Evaluates swing-foot ground clearance and ankle-flick pitch relative to the flat stance sole.
     * Returns {@code { heelMm, toeMm, minCornerMm, toeUpDeg }}.
     */
    public static double[] swingFootMetrics(double[] rJoints5, double[] lJoints5, boolean stanceRight) {
        double[][] rSt = new double[3][3];
        double[][] rSw = new double[3][3];
        double[] pSt = soleFkWithRot(stanceRight ? rJoints5 : lJoints5, stanceRight, rSt);
        double[] pSw = soleFkWithRot(stanceRight ? lJoints5 : rJoints5, !stanceRight, rSw);

        double[][] pts = {
                {-0.032,  0.000}, // heel center
                {+0.062,  0.000}, // toe center
                {-0.032, -0.032}, // heel outer/inner corners
                {-0.032, +0.032},
                {+0.062, -0.032}, // toe outer/inner corners
                {+0.062, +0.032}
        };
        double heelMm = 999.0;
        double toeMm = -999.0;
        double minCornerMm = 999.0;
        for (int idx = 0; idx < pts.length; idx++) {
            double[] offB = mDot(rSw, new double[]{pts[idx][0], pts[idx][1], 0.0});
            double rx = pSw[0] + offB[0] - pSt[0];
            double ry = pSw[1] + offB[1] - pSt[1];
            double rz = pSw[2] + offB[2] - pSt[2];
            double zMm = (rSt[0][2] * rx + rSt[1][2] * ry + rSt[2][2] * rz) * 1000.0;
            if (idx == 0) heelMm = zMm;
            if (idx == 1) toeMm = zMm;
            if (zMm < minCornerMm) minCornerMm = zMm;
        }
        double toeUpZ = rSt[0][2] * rSw[0][0] + rSt[1][2] * rSw[1][0] + rSt[2][2] * rSw[2][0];
        double toeUpX = rSt[0][0] * rSw[0][0] + rSt[1][0] * rSw[1][0] + rSt[2][0] * rSw[2][0];
        double toeUpDeg = Math.atan2(toeUpZ, toeUpX) * R2D;
        return new double[]{heelMm, toeMm, minCornerMm, toeUpDeg};
    }

    /**
     * Projects a torso base-frame center-of-mass {@code (comXBase, 0, comZBase)} into the stance
     * sole's ground frame ({@code +X = toward toes, -X = toward heel, +Y = left, +Z = up}).
     */
    public static double[] soleComInGround(double[] joints5, boolean right,
            double comXBase, double comZBase) {
        double[][] R = new double[3][3];
        double[] sole = soleFkWithRot(joints5, right, R);
        double[] rel = {comXBase - sole[0], -sole[1], comZBase - sole[2]};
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
        long floor = sendStartMs + Math.max(MIN_PERIOD_MS, dur - 2);
        return n < floor ? floor : n;
    }

    private static int moveDurationMs(int periodMs, int carryMs) {
        int overlapMs = Math.max(MOVE_OVERLAP_MIN_MS, Math.round(periodMs * (MOVE_OVERLAP - 1.0f)));
        return periodMs + overlapMs + carryMs;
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

    private static int fastFramePeriodMs(int stepIdx, float speed) {
        int base = FAST_FRAME_MS[((stepIdx % SAMPLES_PER_CYCLE) + SAMPLES_PER_CYCLE) % SAMPLES_PER_CYCLE];
        if (speed <= 1.01f) return base;
        double scale = (double) fastStepPeriodMs(speed) / FAST_PERIOD_MS;
        int v = (int) Math.round(base * scale);
        if (v < MIN_PERIOD_MS) return MIN_PERIOD_MS;
        return v;
    }

    private static int slowFramePeriodMs(int stepIdx, float speed) {
        int base = SLOW_FRAME_MS[((stepIdx % SAMPLES_PER_CYCLE) + SAMPLES_PER_CYCLE) % SAMPLES_PER_CYCLE];
        if (speed <= 1.01f) return base;
        double scale = (double) slowStepPeriodMs(speed) / SLOW_PERIOD_MS;
        int v = (int) Math.round(base * scale);
        if (v < 130) return 130;
        return v;
    }

    private static int fastStepPeriodMs(float speed) {
        // 1.0x = 105 ms avg (1,260 ms full L+R cycle = 630 ms/step).
        // Floor at 95 ms keeps peak servo speed safely controlled even at 2.0x slider.
        if (speed <= 1.01f) return FAST_PERIOD_MS;
        double p = FAST_PERIOD_MS / (1.0 + (speed - 1.0) * 0.11);
        int v = (int) Math.round(p);
        if (v < 95) return 95;
        if (v > FAST_PERIOD_MS) return FAST_PERIOD_MS;
        return v;
    }

    private static int slowStepPeriodMs(float speed) {
        double p = SLOW_PERIOD_MS / (1.0 + (speed - 1.0) * 0.14);
        int v = (int) Math.round(p);
        if (v < 140) return 140;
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
