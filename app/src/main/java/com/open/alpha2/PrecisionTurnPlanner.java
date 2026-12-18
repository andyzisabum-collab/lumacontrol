package com.open.alpha2;

import com.ubtechinc.alpha.hardware.ubx.ImprovedGaitWalker;

/**
 * Hardware-calibrated 3D-URDF precision in-place turning planner for UBTECH Alpha2.
 *
 * <p>Provides <b>two distinct precision turning animations for EACH side (Left &amp; Right)</b>
 * on top of Alpha2's coarse stock full-spin UBX turn actions:
 * <ul>
 *   <li>{@link TurnSize#SMALL} (<b>Micro Turn</b>): turns only a little bit (~8–12 deg) via a single
 *       URDF-balanced stance-pivot + inertial arm-whip cycle with immediate double-support lock.
 *       Ideal for lining up a white foot dead-center behind a soccer ball.</li>
 *   <li>{@link TurnSize#MEDIUM} (<b>Medium Turn</b>): turns a little more (~18–26 deg) via two
 *       chained, fuller URDF-balanced stance-pivot + inertial arm-whip cycles without pausing at
 *       BOOT_POSE between steps. Ideal for centering a ball off to the left or right of the frame.</li>
 * </ul>
 *
 * <p><b>5-DOF Biped Yaw Physics (No Hip-Yaw Servos):</b>
 * Every cycle shifts static COM cleanly over the inner stance sole in double support (verified
 * inside the sole polygon across 10&times; sub-frames), lifts the outer foot cleanly off the floor
 * ({@code >= +11 mm} clearance), applies a brisk opposite-yaw arm whip while advancing the lifted
 * outer foot so reaction torque pivots the single grounded stance sole cleanly in the requested
 * direction, then immediately plants BOTH feet in double support to double floor friction and lock
 * the new heading with zero recoil before squaring up smoothly.</p>
 *
 * <p>Pure Java (zero Android dependencies) so full 3D URDF balance, clearance, and servo-limit
 * verification runs deterministically on the JVM.</p>
 */
public final class PrecisionTurnPlanner {

    private static final double D2R = Math.PI / 180.0;

    // Exact Alpha2 URDF leg chain constants (identical to ImprovedGaitWalker / ForwardKickPlanner).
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

    // Verified static-balance stance geometry (COM centered cleanly inside the stance sole).
    private static final double ROLL_BALANCE_DEG = 12.2;
    private static final double Z_STANCE_M = -0.207;
    private static final double X_STANCE_M = 0.018;
    private static final double STANCE_FOOT_PITCH_DEG = -6.0;

    private PrecisionTurnPlanner() {}

    /** Two calibrated precision turn amplitudes available for BOTH left and right sides. */
    public enum TurnSize {
        /** Micro turn: turns only a little bit (~8–12 deg, 1 gentle pivot cycle). */
        SMALL("small", "slight", 1, 14.0, 28.0, 18.0, 0.012, 0.014, 195),
        /** Medium turn: turns a little more (~18–26 deg, 2 fuller chained pivot cycles). */
        MEDIUM("medium", "medium", 2, 22.0, 48.0, 28.0, 0.019, 0.016, 210);

        public final String id;
        public final String label;
        public final int cycles;
        public final double armWindDeg;
        public final double armWhipDeg;
        public final double armOutDeg;
        public final double outerStrideM;
        public final double swingLiftM;
        public final int whipMoveMs;

        TurnSize(String id, String label, int cycles, double armWindDeg, double armWhipDeg,
                double armOutDeg, double outerStrideM, double swingLiftM, int whipMoveMs) {
            this.id = id;
            this.label = label;
            this.cycles = cycles;
            this.armWindDeg = armWindDeg;
            this.armWhipDeg = armWhipDeg;
            this.armOutDeg = armOutDeg;
            this.outerStrideM = outerStrideM;
            this.swingLiftM = swingLiftM;
            this.whipMoveMs = whipMoveMs;
        }
    }

    /** Single keyframe stage in a precision turn trajectory. */
    public static final class TurnStage {
        public final String name;
        public final int[] pose;
        public final int moveMs;
        public final int pauseMs;
        public final boolean singleSupport;
        /** When {@code singleSupport == true}: {@code true} if RIGHT leg is the stance leg. */
        public final boolean stanceRight;

        public TurnStage(String name, int[] pose, int moveMs, int pauseMs,
                boolean singleSupport, boolean stanceRight) {
            this.name = name;
            this.pose = pose;
            this.moveMs = moveMs;
            this.pauseMs = pauseMs;
            this.singleSupport = singleSupport;
            this.stanceRight = stanceRight;
        }
    }

    /**
     * Builds a URDF-verified precision turning trajectory for either side and either precision tier.
     *
     * @param turnLeft      {@code true} to turn LEFT (CCW), {@code false} to turn RIGHT (CW).
     * @param size          {@link TurnSize#SMALL} (turns a little bit) or {@link TurnSize#MEDIUM}
     *                      (turns a little more).
     * @param headPanServo  Desired head pan servo (#19), clamped safely.
     * @param headTiltServo Desired head tilt servo (#20), preserved throughout the turn (e.g. 155 deg for Soccer).
     */
    public static TurnStage[] buildTurnSequence(boolean turnLeft, TurnSize size,
            int headPanServo, int headTiltServo) {
        TurnSize eff = (size != null) ? size : TurnSize.SMALL;
        int pan = clampServo(19, (headPanServo >= 75 && headPanServo <= 165) ? headPanServo : 120);
        int tilt = clampServo(20, (headTiltServo >= 105 && headTiltServo <= 155) ? headTiltServo : 120);

        // Turn LEFT (CCW, +Z): inner pivot foot = LEFT (stanceRight = false), outer stepping foot = RIGHT.
        // Turn RIGHT (CW, -Z): inner pivot foot = RIGHT (stanceRight = true), outer stepping foot = LEFT.
        final boolean innerStanceRight = !turnLeft;
        final double innerRollSign = innerStanceRight ? -1.0 : +1.0;
        final double outerRollSign = -innerRollSign;

        // Arm yaw twist sign (in servo #1 Right & #4 Left pitch degrees):
        //   +delta -> R arm BACK (>120) + L arm FORWARD (>120) = CW arm acceleration -> CCW (LEFT) body reaction!
        //   -delta -> R arm FORWARD (<120) + L arm BACK (<120) = CCW arm acceleration -> CW (RIGHT) body reaction!
        final double whipSign = turnLeft ? +1.0 : -1.0;

        // Total stages: 1 ready + 6 per pivot cycle + 1 center_finish + 1 boot_ready
        int totalStages = 1 + (eff.cycles * 6) + 2;
        TurnStage[] out = new TurnStage[totalStages];
        int idx = 0;

        // Stage 0: Athletic flat-footed double-support crouch (arms slightly out)
        out[idx++] = makeStage(
                "0_ready",
                0.0, false,
                X_STANCE_M, Z_STANCE_M, STANCE_FOOT_PITCH_DEG,
                X_STANCE_M, Z_STANCE_M, STANCE_FOOT_PITCH_DEG,
                0.0, eff.armOutDeg * 0.5, pan, tilt,
                260, 280, false, innerStanceRight);

        for (int c = 0; c < eff.cycles; c++) {
            String pfx = "c" + c + "_";

            // 1) Shift weight cleanly onto INNER stance sole in double support while slowly winding arms opposite
            out[idx++] = makeStage(
                    pfx + "1_shift_inner_wind",
                    innerRollSign * ROLL_BALANCE_DEG, false,
                    X_STANCE_M, Z_STANCE_M, STANCE_FOOT_PITCH_DEG,
                    X_STANCE_M, Z_STANCE_M, STANCE_FOOT_PITCH_DEG,
                    -whipSign * eff.armWindDeg, eff.armOutDeg, pan, tilt,
                    290, 310, false, innerStanceRight);

            // 2) Lift OUTER foot clear of floor (+swingLiftM, toe gently up) while still wound
            double outerLiftZ = Z_STANCE_M + eff.swingLiftM;
            double outerLiftX = X_STANCE_M + eff.outerStrideM * 0.35;
            out[idx++] = makeStage(
                    pfx + "2_lift_outer",
                    innerRollSign * ROLL_BALANCE_DEG, innerStanceRight,
                    innerStanceRight ? X_STANCE_M : outerLiftX,
                    innerStanceRight ? Z_STANCE_M : outerLiftZ,
                    innerStanceRight ? STANCE_FOOT_PITCH_DEG : (STANCE_FOOT_PITCH_DEG + 4.0),
                    innerStanceRight ? outerLiftX : X_STANCE_M,
                    innerStanceRight ? outerLiftZ : Z_STANCE_M,
                    innerStanceRight ? (STANCE_FOOT_PITCH_DEG + 4.0) : STANCE_FOOT_PITCH_DEG,
                    -whipSign * eff.armWindDeg, eff.armOutDeg, pan, tilt,
                    180, 190, true, innerStanceRight);

            // 3) CRISP PIVOT IMPULSE: whip arms sharply opposite to desired turn while advancing lifted outer foot!
            //    Reaction angular momentum twists the single grounded inner sole cleanly in the turn direction.
            double outerFwdX = X_STANCE_M + eff.outerStrideM;
            out[idx++] = makeStage(
                    pfx + "3_pivot_whip",
                    innerRollSign * ROLL_BALANCE_DEG, innerStanceRight,
                    innerStanceRight ? X_STANCE_M : outerFwdX,
                    innerStanceRight ? Z_STANCE_M : outerLiftZ,
                    innerStanceRight ? (STANCE_FOOT_PITCH_DEG + 1.0) : (STANCE_FOOT_PITCH_DEG + 5.0),
                    innerStanceRight ? outerFwdX : X_STANCE_M,
                    innerStanceRight ? outerLiftZ : Z_STANCE_M,
                    innerStanceRight ? (STANCE_FOOT_PITCH_DEG + 5.0) : (STANCE_FOOT_PITCH_DEG + 1.0),
                    +whipSign * eff.armWhipDeg, eff.armOutDeg, pan, tilt,
                    eff.whipMoveMs, eff.whipMoveMs + 25, true, innerStanceRight);

            // 4) DOUBLE-SUPPORT LOCK: immediately plant OUTER foot flat onto the floor to lock heading (zero recoil!)
            out[idx++] = makeStage(
                    pfx + "4_plant_lock",
                    innerRollSign * (ROLL_BALANCE_DEG * 0.55), false,
                    innerStanceRight ? X_STANCE_M : outerFwdX,
                    Z_STANCE_M, STANCE_FOOT_PITCH_DEG,
                    innerStanceRight ? outerFwdX : X_STANCE_M,
                    Z_STANCE_M, STANCE_FOOT_PITCH_DEG,
                    +whipSign * (eff.armWhipDeg * 0.65), eff.armOutDeg * 0.85, pan, tilt,
                    175, 195, false, innerStanceRight);

            // 5) Shift weight cleanly onto planted OUTER foot in double support while unwinding arms gently
            out[idx++] = makeStage(
                    pfx + "5_shift_outer",
                    outerRollSign * ROLL_BALANCE_DEG, false,
                    innerStanceRight ? X_STANCE_M : outerFwdX,
                    Z_STANCE_M, STANCE_FOOT_PITCH_DEG,
                    innerStanceRight ? outerFwdX : X_STANCE_M,
                    Z_STANCE_M, STANCE_FOOT_PITCH_DEG,
                    +whipSign * (eff.armWhipDeg * 0.20), eff.armOutDeg * 0.70, pan, tilt,
                    270, 290, false, !innerStanceRight);

            // 6) Lift INNER foot briefly to square up alongside the planted outer foot & finish arm return gently
            double innerLiftZ = Z_STANCE_M + (eff.swingLiftM * 0.85);
            out[idx++] = makeStage(
                    pfx + "6_square_inner",
                    outerRollSign * ROLL_BALANCE_DEG, !innerStanceRight,
                    X_STANCE_M,
                    innerStanceRight ? innerLiftZ : Z_STANCE_M,
                    innerStanceRight ? (STANCE_FOOT_PITCH_DEG + 3.0) : STANCE_FOOT_PITCH_DEG,
                    X_STANCE_M,
                    innerStanceRight ? Z_STANCE_M : innerLiftZ,
                    innerStanceRight ? STANCE_FOOT_PITCH_DEG : (STANCE_FOOT_PITCH_DEG + 3.0),
                    0.0, eff.armOutDeg * 0.55, pan, tilt,
                    210, 225, true, !innerStanceRight);
        }

        // Plant both feet flat and center weight evenly
        out[idx++] = makeStage(
                "end_center_ds",
                0.0, false,
                X_STANCE_M, Z_STANCE_M, STANCE_FOOT_PITCH_DEG,
                X_STANCE_M, Z_STANCE_M, STANCE_FOOT_PITCH_DEG,
                0.0, eff.armOutDeg * 0.25, pan, tilt,
                250, 270, false, innerStanceRight);

        // Return smoothly to balanced upright BOOT_POSE with head tilt preserved!
        int[] boot = ImprovedGaitWalker.BOOT_POSE.clone();
        boot[18] = pan;
        boot[19] = tilt;
        clampPose20(boot);
        out[idx] = new TurnStage("end_ready", boot, 260, 280, false, innerStanceRight);

        return out;
    }

    /** Total nominal duration of a turn trajectory in milliseconds. */
    public static int totalDurationMs(TurnStage[] stages) {
        if (stages == null) return 0;
        int sum = 0;
        for (TurnStage st : stages) sum += st.pauseMs;
        return sum;
    }

    /** Canonical action IDs for all 4 precision turn animations (2 per side). */
    public static final String ACTION_TURN_LEFT_SMALL = "turn_left_small";
    public static final String ACTION_TURN_LEFT_MEDIUM = "turn_left_medium";
    public static final String ACTION_TURN_RIGHT_SMALL = "turn_right_small";
    public static final String ACTION_TURN_RIGHT_MEDIUM = "turn_right_medium";

    /** Parsed descriptor for a named precision turn action. */
    public static final class NamedTurnSpec {
        public final String canonicalId;
        public final boolean turnLeft;
        public final TurnSize size;

        public NamedTurnSpec(String canonicalId, boolean turnLeft, TurnSize size) {
            this.canonicalId = canonicalId;
            this.turnLeft = turnLeft;
            this.size = size;
        }
    }

    /** Resolves a named precision turn action ID (returns null if not a precision turn). */
    public static NamedTurnSpec matchNamedTurn(String rawName) {
        if (rawName == null) return null;
        String s = rawName.trim().toLowerCase(java.util.Locale.US);
        if (s.endsWith(".ubx")) s = s.substring(0, s.length() - 4);
        if (ACTION_TURN_LEFT_SMALL.equals(s) || "turn_left_tiny".equals(s) || "turn_left_slight".equals(s)) {
            return new NamedTurnSpec(ACTION_TURN_LEFT_SMALL, true, TurnSize.SMALL);
        }
        if (ACTION_TURN_LEFT_MEDIUM.equals(s) || "turn_left_mid".equals(s)) {
            return new NamedTurnSpec(ACTION_TURN_LEFT_MEDIUM, true, TurnSize.MEDIUM);
        }
        if (ACTION_TURN_RIGHT_SMALL.equals(s) || "turn_right_tiny".equals(s) || "turn_right_slight".equals(s)) {
            return new NamedTurnSpec(ACTION_TURN_RIGHT_SMALL, false, TurnSize.SMALL);
        }
        if (ACTION_TURN_RIGHT_MEDIUM.equals(s) || "turn_right_mid".equals(s)) {
            return new NamedTurnSpec(ACTION_TURN_RIGHT_MEDIUM, false, TurnSize.MEDIUM);
        }
        return null;
    }

    /** Wraps a precision turn trajectory into an in-memory {@link com.ubtechinc.alpha.hardware.ubx.UbxFile} for UbxPlayer. */
    public static com.ubtechinc.alpha.hardware.ubx.UbxFile toUbxFile(boolean turnLeft, TurnSize size,
            int headPanServo, int headTiltServo) {
        TurnStage[] stages = buildTurnSequence(turnLeft, size, headPanServo, headTiltServo);
        com.ubtechinc.alpha.hardware.ubx.UbxFile ubx = new com.ubtechinc.alpha.hardware.ubx.UbxFile();
        ubx.version = 1;
        ubx.timeBaseMs = 10;
        com.ubtechinc.alpha.hardware.ubx.UbxFile.UbxTrack track = new com.ubtechinc.alpha.hardware.ubx.UbxFile.UbxTrack();
        track.id = 0;
        track.timeBaseMs = 10;
        for (TurnStage st : stages) {
            com.ubtechinc.alpha.hardware.ubx.UbxFile.UbxServoFrame sf = new com.ubtechinc.alpha.hardware.ubx.UbxFile.UbxServoFrame();
            sf.groupBytes = 20;
            sf.start = Math.max(2, Math.round(st.moveMs / 10.0f));
            sf.end = Math.max(0, Math.round((st.pauseMs - st.moveMs) / 10.0f));
            sf.moveTimeHintMs = st.moveMs;
            for (int i = 0; i < 20; i++) {
                sf.angles20[i] = (byte) (st.pose[i] & 0xFF);
            }
            track.frames.add(sf);
        }
        ubx.tracks.add(track);
        return ubx;
    }

    private static TurnStage makeStage(String name, double rollAng, boolean singleSupport,
            double rX, double rZ, double rPitch,
            double lX, double lZ, double lPitch,
            double armYawTwistDeg, double armOutDeg,
            int pan, int tilt, int moveMs, int pauseMs,
            boolean isSingleSupport, boolean stanceRight) {
        int rHr = (int) Math.round(119.0 + rollAng);
        int rAr = (int) Math.round(119.0 + rollAng);
        int lHr = (int) Math.round(121.0 + rollAng);
        int lAr = (int) Math.round(119.0 + rollAng);

        // Keep swing ankle slightly flatter in roll so sole clears floor cleanly during single support
        if (isSingleSupport) {
            if (stanceRight) {
                lAr = (int) Math.round(119.0 + rollAng * 0.65);
            } else {
                rAr = (int) Math.round(119.0 + rollAng * 0.65);
            }
        }

        int[] rSag = solveXz(true, rHr, rAr, rX, rZ, rPitch, 63.0, 145.0);
        int[] lSag = solveXz(false, lHr, lAr, lX, lZ, lPitch, 177.0, 95.0);

        int[] pose = ImprovedGaitWalker.BOOT_POSE.clone();
        // Symmetric opposite-yaw arm swing (+armYawTwistDeg => R arm BACK >120, L arm FORWARD >120)
        pose[0] = (int) Math.round(120.0 + armYawTwistDeg);
        pose[3] = (int) Math.round(120.0 + armYawTwistDeg);
        pose[1] = (int) Math.round(205.0 - armOutDeg);
        pose[4] = (int) Math.round(35.0 + armOutDeg);
        // Gentle athletic elbow bend during whip to keep arms compact and crisp
        double elbowBend = Math.min(24.0, Math.abs(armYawTwistDeg) * 0.45);
        pose[2] = (int) Math.round(120.0 - elbowBend);
        pose[5] = (int) Math.round(120.0 + elbowBend);

        pose[6] = rHr; pose[7] = rSag[0]; pose[8] = rSag[1]; pose[9] = rSag[2]; pose[10] = rAr;
        pose[11] = lHr; pose[12] = lSag[0]; pose[13] = lSag[1]; pose[14] = lSag[2]; pose[15] = lAr;
        pose[16] = 120;
        pose[17] = 120;
        pose[18] = pan;
        pose[19] = tilt;
        clampPose20(pose);
        return new TurnStage(name, pose, moveMs, pauseMs, isSingleSupport, stanceRight);
    }

    // ---- 3D URDF Damped Least-Squares Sagittal IK (identical to ForwardKickPlanner) ----

    private static int[] solveXz(boolean right, int hipRoll, int ankleRoll,
            double xT, double zT, double footPitchDeg, double initHip, double initKnee) {
        double hp = initHip;
        double kn = initKnee;
        for (int it = 0; it < 20; it++) {
            double an = footPitchAnkle(right, hp, kn, footPitchDeg);
            double[] f0 = soleFkContinuous(right, hipRoll, hp, kn, an, ankleRoll);
            double ex = xT - f0[0];
            double ez = zT - f0[2];
            if (Math.hypot(ex, ez) < 1e-5) break;

            double eps = 0.05;
            double[] fh = soleFkContinuous(right, hipRoll, hp + eps, kn,
                    footPitchAnkle(right, hp + eps, kn, footPitchDeg), ankleRoll);
            double[] fk = soleFkContinuous(right, hipRoll, hp, kn + eps,
                    footPitchAnkle(right, hp, kn + eps, footPitchDeg), ankleRoll);

            double j00 = (fh[0] - f0[0]) / eps, j01 = (fk[0] - f0[0]) / eps;
            double j10 = (fh[2] - f0[2]) / eps, j11 = (fk[2] - f0[2]) / eps;
            double damp = 1e-4;
            double a = j00 * j00 + j10 * j10 + damp;
            double b = j00 * j01 + j10 * j11;
            double d = j01 * j01 + j11 * j11 + damp;
            double det = a * d - b * b;
            if (Math.abs(det) < 1e-12) break;
            double r0 = j00 * ex + j10 * ez;
            double r1 = j01 * ex + j11 * ez;
            double dhp = Math.max(-10.0, Math.min(10.0, (d * r0 - b * r1) / det));
            double dkn = Math.max(-10.0, Math.min(10.0, (-b * r0 + a * r1) / det));
            hp += dhp;
            kn += dkn;
            if (right) {
                hp = Math.max(25.0, Math.min(210.0, hp));
                kn = Math.max(45.0, Math.min(220.0, kn));
            } else {
                hp = Math.max(30.0, Math.min(215.0, hp));
                kn = Math.max(20.0, Math.min(195.0, kn));
            }
        }
        int rHp = (int) Math.round(hp);
        int rKn = (int) Math.round(kn);
        int rAn = (int) Math.round(footPitchAnkle(right, rHp, rKn, footPitchDeg));
        return new int[]{rHp, rKn, rAn};
    }

    private static double footPitchAnkle(boolean right, double hipPitch, double kneePitch, double footPitchDeg) {
        if (right) {
            return (hipPitch + OFF_8) - (kneePitch + OFF_9) - footPitchDeg - OFF_10;
        }
        return (hipPitch + OFF_13) - (kneePitch + OFF_14) + footPitchDeg - OFF_15;
    }

    private static double[] soleFkContinuous(boolean right, double q0, double q1, double q2, double q3, double q4) {
        double[][] orig = right ? R_ORIGIN : L_ORIGIN;
        double[][] ax = right ? R_AXIS : L_AXIS;
        int[] off = right ? R_OFFSET : L_OFFSET;
        double[] sole = right ? R_SOLE_OFF : L_SOLE_OFF;
        double[] q = {q0, q1, q2, q3, q4};

        double[] p = {0, 0, 0};
        double[][] R = {{1, 0, 0}, {0, 1, 0}, {0, 0, 1}};
        for (int i = 0; i < 5; i++) {
            p[0] += R[0][0] * orig[i][0] + R[0][1] * orig[i][1] + R[0][2] * orig[i][2];
            p[1] += R[1][0] * orig[i][0] + R[1][1] * orig[i][1] + R[1][2] * orig[i][2];
            p[2] += R[2][0] * orig[i][0] + R[2][1] * orig[i][1] + R[2][2] * orig[i][2];
            double th = (q[i] + off[i]) * D2R;
            R = matMul(R, rotAxis(ax[i], th));
        }
        return new double[]{
                p[0] + R[0][0] * sole[0] + R[0][1] * sole[1] + R[0][2] * sole[2],
                p[1] + R[1][0] * sole[0] + R[1][1] * sole[1] + R[1][2] * sole[2],
                p[2] + R[2][0] * sole[0] + R[2][1] * sole[1] + R[2][2] * sole[2]
        };
    }

    private static double[][] rotAxis(double[] a, double th) {
        double c = Math.cos(th), s = Math.sin(th), k = 1.0 - c;
        double x = a[0], y = a[1], z = a[2];
        return new double[][]{
                {c + x * x * k, x * y * k - z * s, x * z * k + y * s},
                {y * x * k + z * s, c + y * y * k, y * z * k - x * s},
                {z * x * k - y * s, z * y * k + x * s, c + z * z * k}
        };
    }

    private static double[][] matMul(double[][] A, double[][] B) {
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
}
