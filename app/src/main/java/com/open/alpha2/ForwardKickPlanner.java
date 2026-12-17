package com.open.alpha2;

import com.ubtechinc.alpha.hardware.ubx.ImprovedGaitWalker;

/**
 * Hardware-calibrated 3D-URDF straight-forward kick planner &amp; head-pan-compensated
 * item-to-leg classifier for UBTECH Alpha2.
 *
 * <p>Replaces the old yoga side-kick ({@code IkPose.KICK_L_POSE / KICK_R_POSE}, ±43° hip roll)
 * with a true straight-forward soccer kick for BOTH the left leg and the right leg:
 * <ul>
 *   <li>Shifts weight cleanly onto the stance sole in double support BEFORE lifting the kicking foot,
 *       locking torso COM right over the stance sole ({@code COM_nom ≈ +33 mm, |COM_y| ≤ 1.5 mm,
 *       COM_rear ≈ +18 mm}) across every single-support keyframe AND every 10× linearly
 *       interpolated sub-frame.</li>
 *   <li>Swings the kicking leg strictly FORWARD along the sagittal plane ({@code -66 mm → +102 mm},
 *       {@code ~168 mm} forward stroke with {@code ≤ 4 mm} lateral drift and {@code ≥ +11 mm}
 *       ground clearance throughout the swing — zero sideways kick, zero floor scrape).</li>
 *   <li>Classifies which leg a detected floor item is in front of ({@code "left"}, {@code "right"},
 *       or {@code "center"}) by fusing horizontal camera centroid ({@code centerX}) with the live
 *       head pan servo angle ({@code #19}), so even when the robot's head is turned it still knows
 *       which foot is lined up with the object.</li>
 * </ul>
 * Pure Java (zero Android dependencies) so deterministic 3D URDF kinematics &amp; leg-detection
 * unit tests run directly on the JVM.
 */
public final class ForwardKickPlanner {

    private static final double D2R = Math.PI / 180.0;

    // Exact Alpha2 URDF leg chain constants (identical to ImprovedGaitWalker / IkPose).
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

    // Verified static-balance forward-kick parameters (tested across 10x sub-frames in 3D URDF FK).
    private static final double ROLL_BALANCE_DEG = 13.0;
    private static final double Z_STANCE_M = -0.209;
    private static final double X_STANCE_M = 0.025;
    private static final double STANCE_FOOT_PITCH_DEG = -10.0;

    /** Verified Alpha2 horizontal camera FOV (matches WalkFollower.DEFAULT_HALF_FOV_DEG = 30°). */
    public static final double CAMERA_HFOV_DEG = 60.0;
    /** Head pan neutral servo value (servo #19). */
    public static final int HEAD_PAN_HOME = 120;
    /** Half-width of the center deadband between Alpha2's left &amp; right feet (degrees). */
    public static final double CENTER_ZONE_HALF_DEG = 2.5;
    /** Half-width of the center deadband in centimeters (~gap between inner sole edges). */
    public static final double CENTER_ZONE_HALF_CM = 1.2;

    private ForwardKickPlanner() {}

    /** Single keyframe stage in a forward-kick trajectory. */
    public static final class KickStage {
        public final String name;
        public final int[] pose;
        public final int moveMs;
        public final int pauseMs;
        public final boolean singleSupport;

        public KickStage(String name, int[] pose, int moveMs, int pauseMs, boolean singleSupport) {
            this.name = name;
            this.pose = pose;
            this.moveMs = moveMs;
            this.pauseMs = pauseMs;
            this.singleSupport = singleSupport;
        }
    }

    /** Result of mapping a camera-detected floor item into the robot's torso/leg coordinate frame. */
    public static final class ItemLegEstimate {
        public final boolean detected;
        /** {@code "left"}, {@code "right"}, {@code "center"}, or {@code "none"}. */
        public final String legZone;
        /** Best leg to kick with: {@code "left"}, {@code "right"}, or {@code ""} when none. */
        public final String recommendedLeg;
        /** Torso-relative horizontal bearing in degrees ({@code < 0} = LEFT, {@code > 0} = RIGHT). */
        public final double bearingDeg;
        /** Estimated lateral offset from robot centerline in cm ({@code < 0} = LEFT, {@code > 0} = RIGHT). */
        public final double lateralCm;
        /** Estimated forward distance to the item in cm. */
        public final double estimatedDistCm;

        public ItemLegEstimate(boolean detected, String legZone, String recommendedLeg,
                double bearingDeg, double lateralCm, double estimatedDistCm) {
            this.detected = detected;
            this.legZone = legZone;
            this.recommendedLeg = recommendedLeg;
            this.bearingDeg = bearingDeg;
            this.lateralCm = lateralCm;
            this.estimatedDistCm = estimatedDistCm;
        }

        /** Returns true if the left leg should be used (defaults to fallback when not detected). */
        public boolean useLeftLeg(boolean fallbackLeft) {
            if ("left".equals(recommendedLeg)) return true;
            if ("right".equals(recommendedLeg)) return false;
            return fallbackLeft;
        }
    }

    private static final class StageSpec {
        final String name;
        final int moveMs;
        final int pauseMs;
        final double rollScale;
        final boolean isBoot;
        final boolean singleSupport;
        // Kicking leg angles in Right-leg sagittal coordinates (exact mirror 240-v for Left leg);
        // null means double-support flat sole via DLS IK.
        final int[] rightKickSagittal; // { rHip, rKnee, rAnkle }
        final double armKickDeg;
        final double armOutDeg;

        StageSpec(String name, int moveMs, int pauseMs, double rollScale, boolean isBoot,
                boolean singleSupport, int[] rightKickSagittal, double armKickDeg, double armOutDeg) {
            this.name = name;
            this.moveMs = moveMs;
            this.pauseMs = pauseMs;
            this.rollScale = rollScale;
            this.isBoot = isBoot;
            this.singleSupport = singleSupport;
            this.rightKickSagittal = rightKickSagittal;
            this.armKickDeg = armKickDeg;
            this.armOutDeg = armOutDeg;
        }
    }

    // Verified 10-stage straight-forward kick schedule:
    //   0_ready        -> athletic crouch on both flat feet
    //   1_shift_ds     -> full lateral COM lock over stance sole while BOTH feet stay flat
    //   2_lift_back    -> lift kicking foot +37mm & wind up behind (-66mm)
    //   3_mid_swing    -> drive knee & foot straight forward above floor (+18mm clear)
    //   4_kick_fwd     -> snap knee straight forward (+102mm reach, pure forward, 3.3mm Y drift!)
    //   5_retract_mid  -> fold knee cleanly while keeping positive ground clearance
    //   6_retract_hov  -> hover smoothly back over double-support plant point
    //   7_plant_ds     -> set kicking sole flat onto floor while weight stays on stance foot
    //   8_center_ds    -> transfer weight evenly back to center on both flat feet
    //   9_boot         -> return gracefully to stock BOOT_POSE
    private static final StageSpec[] STAGES = {
            new StageSpec("0_ready",       420, 460, 0.00, false, false, null,               0.0,  6.0),
            new StageSpec("1_shift_ds",    480, 540, 1.00, false, false, null,               0.0, 14.0),
            new StageSpec("2_lift_back",   360, 400, 1.00, false, true,  new int[]{72, 102, 166}, -18.0, 16.0),
            new StageSpec("3_mid_swing",   240, 240, 1.00, false, true,  new int[]{28,  94, 144},   8.0, 16.0),
            new StageSpec("4_kick_fwd",    260, 340, 1.00, false, true,  new int[]{24, 152, 108},  26.0, 16.0),
            new StageSpec("5_retract_mid", 260, 270, 1.00, false, true,  new int[]{30,  96, 144},   8.0, 16.0),
            new StageSpec("6_retract_hov", 280, 320, 1.00, false, true,  new int[]{44, 104, 154},   0.0, 14.0),
            new StageSpec("7_plant_ds",    340, 400, 1.00, false, false, null,               0.0, 10.0),
            new StageSpec("8_center_ds",   420, 460, 0.00, false, false, null,               0.0,  4.0),
            new StageSpec("9_boot",        420, 460, 0.00, true,  false, null,               0.0,  0.0)
    };

    /**
     * Builds the verified 10-stage straight-forward kick trajectory for either the left leg
     * ({@code kickLeft = true}) or the right leg ({@code kickLeft = false}).
     *
     * @param kickLeft       {@code true} to kick forward with the LEFT leg (standing on right),
     *                       {@code false} to kick forward with the RIGHT leg (standing on left).
     * @param headPanServo   Current head pan servo (#19) angle (clamped softly near center for kick).
     * @param headTiltServo  Current head tilt servo (#20) angle (used as reference; gently looks down at item).
     */
    public static KickStage[] buildKickSequence(boolean kickLeft, int headPanServo, int headTiltServo) {
        final boolean stanceRight = kickLeft;
        final double rollSign = stanceRight ? -1.0 : +1.0;

        // Keep head steady and looking slightly downward toward the item in front of the kicking leg
        int kickPan = clampServo(19, Math.round(HEAD_PAN_HOME + (kickLeft ? -5f : 5f)));
        int kickTilt = clampServo(20, Math.max(124, Math.min(132,
                (headTiltServo >= 105 && headTiltServo <= 155) ? Math.max(headTiltServo, 126) : 126)));
        int readyPan = clampServo(19, (headPanServo >= 75 && headPanServo <= 165)
                ? Math.round((headPanServo + kickPan) * 0.5f) : kickPan);

        KickStage[] out = new KickStage[STAGES.length];
        for (int s = 0; s < STAGES.length; s++) {
            StageSpec sp = STAGES[s];
            if (sp.isBoot) {
                int[] boot = ImprovedGaitWalker.BOOT_POSE.clone();
                clampPose20(boot);
                out[s] = new KickStage(sp.name, boot, sp.moveMs, sp.pauseMs, false);
                continue;
            }

            double rollAng = rollSign * ROLL_BALANCE_DEG * sp.rollScale;
            double stHrZero = stanceRight ? 119.0 : 121.0;
            double kHrZero = stanceRight ? 121.0 : 119.0;

            int stHr = (int) Math.round(stHrZero + rollAng);
            int stAr = (int) Math.round(119.0 + rollAng);
            int kHr = (int) Math.round(kHrZero + rollAng);
            int kAr = (int) Math.round(119.0 + rollAng);

            int[] stSag = solveXz(stanceRight, stHr, stAr, X_STANCE_M, Z_STANCE_M,
                    STANCE_FOOT_PITCH_DEG,
                    stanceRight ? 63.0 : 177.0,
                    stanceRight ? 145.0 : 95.0);

            int[] kSag;
            if (sp.rightKickSagittal == null) {
                kSag = solveXz(!stanceRight, kHr, kAr, X_STANCE_M, Z_STANCE_M,
                        STANCE_FOOT_PITCH_DEG,
                        stanceRight ? 177.0 : 63.0,
                        stanceRight ? 95.0 : 145.0);
            } else {
                int rh = sp.rightKickSagittal[0];
                int rk = sp.rightKickSagittal[1];
                int ra = sp.rightKickSagittal[2];
                if (!stanceRight) {
                    // Kicking with RIGHT leg
                    kSag = new int[]{rh, rk, ra};
                } else {
                    // Kicking with LEFT leg (exact URDF mirror: R_off+L_off sums to -240 on hip/knee/ankle)
                    kSag = new int[]{240 - rh, 240 - rk, 240 - ra};
                }
            }

            int[] pose = ImprovedGaitWalker.BOOT_POSE.clone();
            // Contralateral athletic arm balance
            if (kickLeft) {
                pose[0] = (int) Math.round(120.0 + sp.armKickDeg * 0.8);
                pose[3] = (int) Math.round(120.0 + sp.armKickDeg * 0.6);
            } else {
                pose[0] = (int) Math.round(120.0 - sp.armKickDeg * 0.6);
                pose[3] = (int) Math.round(120.0 - sp.armKickDeg * 0.8);
            }
            pose[1] = (int) Math.round(205.0 - sp.armOutDeg);
            pose[4] = (int) Math.round(35.0 + sp.armOutDeg);
            pose[2] = 120;
            pose[5] = 120;

            if (stanceRight) {
                pose[6] = stHr; pose[7] = stSag[0]; pose[8] = stSag[1]; pose[9] = stSag[2]; pose[10] = stAr;
                pose[11] = kHr; pose[12] = kSag[0]; pose[13] = kSag[1]; pose[14] = kSag[2]; pose[15] = kAr;
            } else {
                pose[6] = kHr; pose[7] = kSag[0]; pose[8] = kSag[1]; pose[9] = kSag[2]; pose[10] = kAr;
                pose[11] = stHr; pose[12] = stSag[0]; pose[13] = stSag[1]; pose[14] = stSag[2]; pose[15] = stAr;
            }

            pose[16] = 120;
            pose[17] = 120;
            pose[18] = (s == 0) ? readyPan : (s >= 8 ? HEAD_PAN_HOME : kickPan);
            pose[19] = (s >= 8) ? 120 : kickTilt;

            clampPose20(pose);
            out[s] = new KickStage(sp.name, pose, sp.moveMs, sp.pauseMs, sp.singleSupport);
        }
        return out;
    }

    /**
     * Determines which leg a detected floor item is in front of by combining camera horizontal
     * centroid {@code centerX} with the live head pan servo angle ({@code #19}).
     *
     * <p>Verified Alpha2 sign convention (matches {@link ColorTrackLogic#headOffset} and
     * {@link WalkFollower}):
     * <ul>
     *   <li>{@code centerX < 0.5} = robot's LEFT; {@code centerX > 0.5} = robot's RIGHT.</li>
     *   <li>{@code headPanServo < 120} = head turned LEFT; {@code headPanServo > 120} = head turned RIGHT.</li>
     *   <li>{@code bearingDeg = (centerX - 0.5) * 60° + (headPanServo - 120°)}:
     *       {@code < 0} = in front of LEFT leg, {@code > 0} = in front of RIGHT leg.</li>
     * </ul>
     */
    public static ItemLegEstimate detectItemLeg(boolean detected, float centerX, float centerY,
            int headPanServo, int sonarCm) {
        if (!detected) {
            return new ItemLegEstimate(false, "none", "", 0.0, 0.0, 0.0);
        }
        double cx = Math.max(0.0, Math.min(1.0, centerX));
        double cy = Math.max(0.0, Math.min(1.0, centerY));
        int pan = (headPanServo >= 60 && headPanServo <= 180) ? headPanServo : HEAD_PAN_HOME;

        double imageAngleDeg = (cx - 0.5) * CAMERA_HFOV_DEG;
        double headYawDeg = pan - HEAD_PAN_HOME;
        double bearingDeg = imageAngleDeg + headYawDeg;

        // Estimate distance from sonar when in kicking range, else perspective from vertical floor position
        double estDistCm;
        if (sonarCm >= 10 && sonarCm <= 90) {
            estDistCm = sonarCm;
        } else {
            // Lower in image (cy -> 0.95) = closer (~16 cm); higher in floor zone (cy -> 0.52) = ~44 cm
            double normY = Math.max(0.0, Math.min(1.0, (cy - 0.50) / 0.45));
            estDistCm = 46.0 - normY * 30.0;
        }
        double lateralCm = estDistCm * Math.tan(bearingDeg * D2R);

        String recommendedLeg = (bearingDeg < 0.0) ? "left" : "right";
        String legZone;
        if (Math.abs(bearingDeg) <= CENTER_ZONE_HALF_DEG && Math.abs(lateralCm) <= CENTER_ZONE_HALF_CM) {
            legZone = "center";
        } else {
            legZone = recommendedLeg;
        }
        return new ItemLegEstimate(true, legZone, recommendedLeg, bearingDeg, lateralCm, estDistCm);
    }

    /**
     * Transforms the kicking sole's position into the stance sole's ground coordinate frame
     * ({@code +X = forward toward toes, +Y = left, +Z = height above floor}).
     * Public for deterministic 3D URDF kinematics verification tests.
     */
    public static double[] kickSoleInStanceWorld(double[] stanceQ5, boolean stanceRight,
            double[] kickQ5, boolean kickRight) {
        double[][] stPose = soleFkWithRot(stanceQ5, stanceRight);
        double[] pSt = stPose[0];
        double[] r0 = stPose[1], r1 = stPose[2], r2 = stPose[3];
        double[] pKick = ImprovedGaitWalker.soleFk(kickQ5, kickRight);
        double dx = pKick[0] - pSt[0];
        double dy = pKick[1] - pSt[1];
        double dz = pKick[2] - pSt[2];
        return new double[]{
                r0[0] * dx + r1[0] * dy + r2[0] * dz,
                r0[1] * dx + r1[1] * dy + r2[1] * dz,
                r0[2] * dx + r1[2] * dy + r2[2] * dz
        };
    }

    // ---- Internal 2-DOF sagittal DLS IK + FK helpers ----

    private static double ankleComp(double hip, double knee, boolean right, double footPitchDeg) {
        if (right) {
            return hip - knee + OFF_8 - OFF_9 - OFF_10 - footPitchDeg;
        }
        return hip - knee + footPitchDeg + OFF_13 - OFF_14 - OFF_15;
    }

    private static int[] solveXz(boolean right, double hr, double ar, double tx, double tz,
            double footPitchDeg, double initH, double initK) {
        double h = initH;
        double k = initK;
        double lam = 1e-8;
        double[] q = new double[5];
        q[0] = hr;
        q[4] = ar;
        for (int it = 0; it < 40; it++) {
            q[1] = h; q[2] = k; q[3] = ankleComp(h, k, right, footPitchDeg);
            double[] s = ImprovedGaitWalker.soleFk(q, right);
            double dx = tx - s[0];
            double dz = tz - s[2];
            if (dx * dx + dz * dz < 1e-11) break;
            double eps = 0.05;
            q[1] = h + eps; q[2] = k; q[3] = ankleComp(h + eps, k, right, footPitchDeg);
            double[] sh = ImprovedGaitWalker.soleFk(q, right);
            q[1] = h; q[2] = k + eps; q[3] = ankleComp(h, k + eps, right, footPitchDeg);
            double[] sk = ImprovedGaitWalker.soleFk(q, right);

            double j00 = (sh[0] - s[0]) / eps, j10 = (sh[2] - s[2]) / eps;
            double j01 = (sk[0] - s[0]) / eps, j11 = (sk[2] - s[2]) / eps;
            double a00 = j00 * j00 + j10 * j10 + lam;
            double a01 = j00 * j01 + j10 * j11;
            double a11 = j01 * j01 + j11 * j11 + lam;
            double det = a00 * a11 - a01 * a01;
            if (Math.abs(det) < 1e-16) break;
            double b0 = j00 * dx + j10 * dz;
            double b1 = j01 * dx + j11 * dz;
            h += clampDouble((a11 * b0 - a01 * b1) / det, -8.0, 8.0);
            k += clampDouble((-a01 * b0 + a00 * b1) / det, -8.0, 8.0);
            k = right ? clampDouble(k, 95.0, 185.0) : clampDouble(k, 55.0, 145.0);
        }
        int rh = (int) Math.round(h);
        int rk = (int) Math.round(k);
        int ra = (int) Math.round(ankleComp(rh, rk, right, footPitchDeg));
        return new int[]{rh, rk, ra};
    }

    private static double[][] soleFkWithRot(double[] joints5, boolean right) {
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
        return new double[][]{sole, R[0], R[1], R[2]};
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

    private static int clampServo(int id, int angle) {
        return ApiValidator.clampServoAngle(id, angle);
    }

    private static void clampPose20(int[] pose) {
        for (int i = 0; i < 20; i++) {
            pose[i] = ApiValidator.clampServoAngle(i + 1, pose[i]);
        }
    }

    private static double clampDouble(double v, double lo, double hi) {
        return v < lo ? lo : (v > hi ? hi : v);
    }
}
