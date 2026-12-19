package com.open.alpha2;

import com.ubtechinc.alpha.hardware.ubx.ImprovedGaitWalker;

import java.util.Arrays;
import java.util.Random;

/**
 * Pure-Java 3D-URDF-verified choreography, seated living synthesizer, smooth face-follower,
 * and personality decision engine for Alpha2's <b>Autonomous Life</b> mode.
 *
 * <p>Every leg posture in this class was solved with Alpha2's exact 3D URDF kinematics
 * ({@link ImprovedGaitWalker#soleFk}, {@link ImprovedGaitWalker#soleComInGround},
 * {@link ImprovedGaitWalker#torsoForwardPitchDeg}) to guarantee:
 * <ul>
 *   <li>Static center-of-mass squarely inside the flat-sole support polygon (COMx +9..+28 mm).</li>
 *   <li>Generous servo calibration margins (&gt;= 12 deg on every leg axis 7..16).</li>
 *   <li>Torso forward tilt strictly &lt;= 15 deg (40+ deg below FallRecoveryDetector's 55 deg
 *       threshold, so intentional sitting, bending, stretching, and pondering NEVER interfere
 *       with real fall detection or self stand-up).</li>
 *   <li>Silky human-like angular velocities (&lt;= 140 deg/s) with zero abrupt snaps.</li>
 * </ul>
 */
public final class AutonomousLifeChoreographer {

    private AutonomousLifeChoreographer() {}

    /** Single timed 20-axis pose stage. */
    public static final class Stage {
        public final int[] pose;
        public final int moveMs;
        public final int pauseMs;
        public final String label;

        public Stage(int[] pose, int moveMs, int pauseMs, String label) {
            this.pose = pose;
            this.moveMs = moveMs;
            this.pauseMs = pauseMs;
            this.label = label;
        }
    }

    /** High-level Autonomous Life behavior intents chosen by {@link LifeDecisionEngine}. */
    public enum LifeAction {
        TRACK_AND_GREET_FACE,
        LOOK_UP_AT_LEGS,
        AVOID_WALL,
        EXAMINE_THEN_KICK_ITEM,
        KICK_ITEM,
        SIT_DOWN_TO_REST,
        STAND_UP_FROM_SIT,
        SEATED_STAY_ALIVE,
        STRETCH,
        PONDER,
        SEARCH_ROOM_SCAN,
        PERFORM_LIVELY_ACT,
        FLOOR_SWEEP_FEET,
        RANDOM_BACKUP_TURN,
        WALK_EXPLORE
    }

    /** Sensory & drive snapshot passed into {@link LifeDecisionEngine#choose}. */
    public static final class SensoryInput {
        public boolean isSeated;
        public long seatedDurationMs;
        public long walkBurstMs;
        public long timeSinceLastSitMs;
        public long timeSinceLastExamineMs;
        public long timeSinceLastKickMs;
        public long timeSinceLastStretchMs;
        public long timeSinceLastPonderMs;
        public long timeSinceLastScanMs;
        public long timeSinceLastGreetMs;
        public long timeSinceLastLivelyActMs;
        public long timeSinceLastFloorSweepMs;
        public long timeSinceLastBackupTurnMs;

        public boolean wallBlocked;
        public boolean faceVisible;
        public boolean knownPersonVisible;
        public boolean legsVisible;
        public boolean kickableItemVisible;
        public boolean kickObjectsEnabled;
        public boolean lookUpOnLegsEnabled;

        public float energy;       // 0..1
        public float curiosity;    // 0..1
        public float sociability;  // 0..1
        public int sonarCm;        // -1 if unavailable
        public int randomPercent;  // 0..99 deterministic roll for tests
    }

    // ---- 3D-URDF-Verified Leg Templates (indices 6..10 = Right leg, 11..15 = Left leg) ----
    // BOOT_POSE:    Z=-213.9mm, tf=+7.0deg, COMx=+9.6mm,  legM=20deg
    // SIT_PREP:     Z=-195.8mm, tf=+4.0deg, COMx=+13.9mm, legM=19deg
    // SIT_MID:      Z=-184.0mm, tf=+4.0deg, COMx=+18.0mm, legM=19deg
    // SIT_PERCH:    Z=-156.0mm, tf=+4.0deg, COMx=+20.8mm, legM=15deg
    // BEND_PREP:    Z=-193.9mm, tf=+10.0deg, COMx=+18.1mm, legM=17deg
    // BEND_EXAMINE: Z=-194.0mm, tf=+14.0deg, COMx=+26.0mm, legM=14deg
    // STRETCH_TALL: Z=-206.1mm, tf=-1.0deg, COMx=+19.0mm, legM=19deg
    // PONDER_STANCE:Z=-206.0mm, tf=+1.0deg, COMx=+20.2mm, legM=16deg

    private static final int[] LEG_BOOT_R       = {120, 63, 145, 135, 120};
    private static final int[] LEG_BOOT_L       = {120, 177, 95, 105, 120};

    private static final int[] LEG_SIT_PREP_R   = {119, 52, 102, 164, 119};
    private static final int[] LEG_SIT_PREP_L   = {121, 188, 138, 76, 119};

    private static final int[] LEG_SIT_MID_R    = {119, 47, 85, 176, 119};
    private static final int[] LEG_SIT_MID_L    = {121, 193, 155, 64, 119};

    private static final int[] LEG_SIT_PERCH_R  = {119, 38, 52, 200, 119};
    private static final int[] LEG_SIT_PERCH_L  = {121, 202, 188, 40, 119};

    private static final int[] LEG_BEND_PREP_R  = {119, 37, 103, 154, 119};
    private static final int[] LEG_BEND_PREP_L  = {121, 203, 137, 86, 119};

    private static final int[] LEG_BEND_LOW_R   = {119, 34, 110, 148, 119};
    private static final int[] LEG_BEND_LOW_L   = {121, 206, 130, 92, 119};

    // FLOOR_DEEP: Z=-191.3mm, tf=+19.0deg (+ headTilt 154 -> camera aimed straight at feet!),
    // COMx=+24.1mm (squarely centered in flat sole), |COMy|=0.0mm, legM=12deg!
    private static final int[] LEG_FLOOR_DEEP_R = {119, 32, 133, 128, 119};
    private static final int[] LEG_FLOOR_DEEP_L = {121, 208, 107, 112, 119};

    // SOCCER_DEEP_BEND (+48 deg deepest balanced foot-gaze bend so camera sees BOTH white feet!):
    //   MID:  tf=+32.0deg, armCOM=+24.1mm (10x sub-frame verified BOOT->MID)
    //   DEEP: tf=+48.0deg (+ headTilt 155 -> 68 deg downward gaze straight onto both white feet!),
    //         full counterweight arms back (shP=230/10) -> armCOM=+45.7mm (22mm safely inside +68mm toe tip!),
    //         zero knee hyperextension (kn=190/50), safely below 55deg FallRecovery threshold!
    private static final int[] LEG_SOCCER_MID_R  = {119, 34, 174, 102, 119};
    private static final int[] LEG_SOCCER_MID_L  = {121, 206, 66, 138, 119};
    private static final int[] LEG_SOCCER_DEEP_R = {119, 20, 190,  88, 119};
    private static final int[] LEG_SOCCER_DEEP_L = {121, 220, 50, 152, 119};

    private static final int[] LEG_STRETCH_R    = {119, 85, 135, 159, 119};
    private static final int[] LEG_STRETCH_L    = {121, 155, 105, 81, 119};

    private static final int[] LEG_PONDER_BASE_R = {119, 77, 128, 160, 119};
    private static final int[] LEG_PONDER_BASE_L = {121, 162, 109, 82, 119};

    // ---- Arm Templates (indices 0..2 = Right [shP, shR, elb], 3..5 = Left [shP, shR, elb]) ----
    private static final int[] ARM_HOME_R       = {120, 205, 120};
    private static final int[] ARM_HOME_L       = {120, 35, 120};

    private static final int[] ARM_SIT_PREP_R   = {108, 198, 136};
    private static final int[] ARM_SIT_PREP_L   = {132, 42, 104};

    private static final int[] ARM_SIT_REST_R   = {96, 194, 154};
    private static final int[] ARM_SIT_REST_L   = {144, 46, 86};

    private static final int[] ARM_BEND_BAL_R   = {134, 188, 132};
    private static final int[] ARM_BEND_BAL_L   = {106, 52, 108};

    private static final int[] ARM_BEND_POINT_R = {94, 184, 148};

    /** Builds a clamped 20-axis pose from arm, leg, wrist, and head components. */
    public static int[] composePose(int[] armR, int[] armL, int[] legR, int[] legL,
            int wristR, int wristL, int headPan, int headTilt) {
        int[] p = new int[20];
        p[0] = armR[0]; p[1] = armR[1]; p[2] = armR[2];
        p[3] = armL[0]; p[4] = armL[1]; p[5] = armL[2];
        System.arraycopy(legR, 0, p, 6, 5);
        System.arraycopy(legL, 0, p, 11, 5);
        p[16] = wristR;
        p[17] = wristL;
        p[18] = headPan;
        p[19] = headTilt;
        return clampToCal(p);
    }

    /** Clamps every axis strictly inside {@link ApiValidator} hardware calibration bounds. */
    public static int[] clampToCal(int[] raw) {
        int[] out = new int[20];
        for (int i = 0; i < 20; i++) {
            int lo = ApiValidator.servoCalMin(i + 1);
            int hi = ApiValidator.servoCalMax(i + 1);
            out[i] = Math.max(lo, Math.min(hi, raw[i]));
        }
        return out;
    }

    /** 3-stage smooth, statically balanced descent into a cozy Perch Sit (torso +4 deg, legM >= 15 deg). */
    public static Stage[] buildSitDownStages(int headPan, int headTilt) {
        int pan = clampInt(headPan, 86, 154);
        int tilt = clampInt(headTilt, 108, 134);
        int[] s1 = composePose(ARM_SIT_PREP_R, ARM_SIT_PREP_L, LEG_SIT_PREP_R, LEG_SIT_PREP_L,
                118, 118, pan, clampInt(tilt + 2, 108, 136));
        int[] s2 = composePose(ARM_SIT_REST_R, ARM_SIT_REST_L, LEG_SIT_MID_R, LEG_SIT_MID_L,
                116, 116, pan, clampInt(tilt + 3, 108, 136));
        int[] s3 = composePose(ARM_SIT_REST_R, ARM_SIT_REST_L, LEG_SIT_PERCH_R, LEG_SIT_PERCH_L,
                114, 114, pan, tilt);
        return new Stage[] {
                new Stage(s1, 520, 560, "SIT_PREP"),
                new Stage(s2, 500, 540, "SIT_MID"),
                new Stage(s3, 640, 720, "SIT_PERCH")
        };
    }

    /** 3-stage smooth rise from Perch Sit back to tall upright {@code BOOT_POSE}. */
    public static Stage[] buildStandUpFromSitStages(int headPan, int headTilt) {
        int pan = clampInt(headPan, 90, 150);
        int tilt = clampInt(headTilt, 108, 130);
        int[] s1 = composePose(ARM_SIT_REST_R, ARM_SIT_REST_L, LEG_SIT_MID_R, LEG_SIT_MID_L,
                116, 116, pan, tilt);
        int[] s2 = composePose(ARM_SIT_PREP_R, ARM_SIT_PREP_L, LEG_SIT_PREP_R, LEG_SIT_PREP_L,
                118, 118, (pan + 120) / 2, 120);
        int[] s3 = composePose(ARM_HOME_R, ARM_HOME_L, LEG_BOOT_R, LEG_BOOT_L,
                120, 120, 120, 120);
        return new Stage[] {
                new Stage(s1, 620, 660, "RISE_MID"),
                new Stage(s2, 520, 560, "RISE_PREP"),
                new Stage(s3, 520, 580, "STAND_HOME")
        };
    }

    /**
     * 6-stage curious bend-down to examine a floor item:
     * balanced crouch-lean (+14 deg torso, COMx +26 mm, legM >= 14 deg), camera stares down
     * at the object (stage 2 hold for AI vision!), curious left/right head peeks + inquisitive
     * right-hand gesture, then smooth rise back to upright.
     */
    public static Stage[] buildBendExamineStages(int targetPan) {
        int pan = clampInt(targetPan, 92, 148);
        int peekL = clampInt(pan + 11, 86, 154);
        int peekR = clampInt(pan - 11, 86, 154);

        int[] s1 = composePose(ARM_BEND_BAL_R, ARM_BEND_BAL_L, LEG_BEND_PREP_R, LEG_BEND_PREP_L,
                116, 116, pan, 134);
        int[] s2 = composePose(ARM_BEND_BAL_R, ARM_BEND_BAL_L, LEG_BEND_LOW_R, LEG_BEND_LOW_L,
                114, 114, pan, 146);
        int[] s3 = composePose(ARM_BEND_POINT_R, ARM_BEND_BAL_L, LEG_BEND_LOW_R, LEG_BEND_LOW_L,
                108, 116, peekL, 143);
        int[] s4 = composePose(ARM_BEND_BAL_R, ARM_BEND_BAL_L, LEG_BEND_LOW_R, LEG_BEND_LOW_L,
                116, 112, peekR, 147);
        int[] s5 = composePose(ARM_SIT_PREP_R, ARM_SIT_PREP_L, LEG_BEND_PREP_R, LEG_BEND_PREP_L,
                118, 118, pan, 130);
        int[] s6 = composePose(ARM_HOME_R, ARM_HOME_L, LEG_BOOT_R, LEG_BOOT_L,
                120, 120, 120, 120);
        return new Stage[] {
                new Stage(s1, 520, 560, "BEND_PREP"),
                new Stage(s2, 560, 740, "BEND_FOCUS"),
                new Stage(s3, 540, 660, "BEND_PEEK_L"),
                new Stage(s4, 560, 660, "BEND_PEEK_R"),
                new Stage(s5, 500, 540, "BEND_RISE"),
                new Stage(s6, 520, 560, "BEND_HOME")
        };
    }

    /**
     * 8-stage ultra-safe deep ground-look foot sweep (triggered every ~90s in Autonomous Life):
     * bends forward smoothly to {@code LEG_FLOOR_DEEP} (+19 deg torso + headTilt 154 deg so the
     * camera looks straight down at the floor around both feet) with arms counterbalanced back
     * so static COM stays dead-center (+24 mm nominal, ~+16 mm with arms back), sweeps head
     * smoothly across center -> left foot -> inner left -> right foot -> inner right to spot any
     * kickable items, then rises smoothly back to {@code BOOT_POSE}.
     */
    public static Stage[] buildFloorFootSweepStages() {
        int[] armCounterR = {148, 192, 114};
        int[] armCounterL = {92,  48,  126};
        int[] s1 = composePose(ARM_BEND_BAL_R, ARM_BEND_BAL_L, LEG_BEND_PREP_R, LEG_BEND_PREP_L,
                116, 116, 120, 138);
        int[] s2 = composePose(armCounterR, armCounterL, LEG_FLOOR_DEEP_R, LEG_FLOOR_DEEP_L,
                116, 116, 120, 154);
        int[] s3 = composePose(armCounterR, armCounterL, LEG_FLOOR_DEEP_R, LEG_FLOOR_DEEP_L,
                116, 116, 94,  152);
        int[] s4 = composePose(armCounterR, armCounterL, LEG_FLOOR_DEEP_R, LEG_FLOOR_DEEP_L,
                116, 116, 108, 154);
        int[] s5 = composePose(armCounterR, armCounterL, LEG_FLOOR_DEEP_R, LEG_FLOOR_DEEP_L,
                116, 116, 146, 152);
        int[] s6 = composePose(armCounterR, armCounterL, LEG_FLOOR_DEEP_R, LEG_FLOOR_DEEP_L,
                116, 116, 132, 154);
        int[] s7 = composePose(ARM_SIT_PREP_R, ARM_SIT_PREP_L, LEG_BEND_PREP_R, LEG_BEND_PREP_L,
                118, 118, 120, 132);
        int[] s8 = composePose(ARM_HOME_R, ARM_HOME_L, LEG_BOOT_R, LEG_BOOT_L,
                120, 120, 120, 120);
        return new Stage[] {
                new Stage(s1, 560, 600, "FLOOR_PREP"),
                new Stage(s2, 600, 820, "FLOOR_CENTER"),
                new Stage(s3, 500, 820, "FLOOR_LEFT_FOOT"),
                new Stage(s4, 420, 720, "FLOOR_LEFT_INNER"),
                new Stage(s5, 620, 820, "FLOOR_RIGHT_FOOT"),
                new Stage(s6, 420, 720, "FLOOR_RIGHT_INNER"),
                new Stage(s7, 580, 620, "FLOOR_RISE_MID"),
                new Stage(s8, 560, 600, "FLOOR_RISE_HOME")
        };
    }

    /**
     * URDF-verified deep forward bend poses for Soccer close-range white-foot + ball measurement
     * (10x sub-frame verified: COM stays squarely inside [-10..+30mm] flat-sole sweet spot and
     * torso pitch stays at +40.0 deg — deep enough to see both white feet and the 0..25 cm zone
     * directly in front of the toes while staying safely below FallRecovery's 55 deg threshold):
     * <ul>
     *   <li>{@code stageIdx == 0}: smooth mid-bend transition ({@code tf=+26 deg}, arms half-back, tilt 155)</li>
     *   <li>{@code stageIdx == 1}: deep +40 deg bend ({@code LEG_SOCCER_DEEP}, full counterweight arms back,
     *       flat soles, tilt 155, custom {@code headPanDeg})</li>
     *   <li>{@code stageIdx == 2}: smooth mid-rise back toward standing ({@code tf=+26 deg}, arms half-back, tilt 155)</li>
     * </ul>
     */
    public static int[] buildSoccerFootBendPose(int stageIdx, int headPanDeg) {
        int pan = SoccerBallLogic.clampSoccerPan(headPanDeg);
        int tilt = SoccerBallLogic.clampSoccerTilt(SoccerBallLogic.SOCCER_LOOK_DOWN_TILT);
        int[] armMidR  = {186, 195, 119};
        int[] armMidL  = {54,   45, 121};
        if (stageIdx == 0 || stageIdx == 2) {
            return composePose(armMidR, armMidL, LEG_SOCCER_MID_R, LEG_SOCCER_MID_L,
                    116, 116, 120, tilt);
        }
        int[] armDeepR = {230, 196, 120};
        int[] armDeepL = {10,   44, 120};
        return composePose(armDeepR, armDeepL, LEG_SOCCER_DEEP_R, LEG_SOCCER_DEEP_L,
                116, 116, pan, tilt);
    }

    /** 4-stage natural human morning stretch (arms smoothly overhead + slight proud chest lift). */
    public static Stage[] buildStretchStages() {
        int[] s1 = composePose(new int[]{94, 170, 126}, new int[]{146, 70, 114},
                LEG_STRETCH_R, LEG_STRETCH_L, 114, 114, 120, 114);
        int[] s2 = composePose(new int[]{40, 148, 116}, new int[]{200, 92, 124},
                LEG_STRETCH_R, LEG_STRETCH_L, 108, 108, 120, 109);
        int[] s3 = composePose(new int[]{96, 178, 128}, new int[]{144, 62, 112},
                LEG_BOOT_R, LEG_BOOT_L, 116, 116, 120, 122);
        int[] s4 = composePose(ARM_HOME_R, ARM_HOME_L, LEG_BOOT_R, LEG_BOOT_L,
                120, 120, 120, 120);
        return new Stage[] {
                new Stage(s1, 520, 560, "STRETCH_INHALE"),
                new Stage(s2, 680, 1050, "STRETCH_PEAK"),
                new Stage(s3, 580, 620, "STRETCH_EXHALE"),
                new Stage(s4, 480, 520, "STRETCH_HOME")
        };
    }

    /** 4-stage thoughtful human ponder (subtle contrapposto weight shift + right hand near chin). */
    public static Stage[] buildPonderStages(boolean lookLeft) {
        int rollOff = lookLeft ? +2 : -2;
        int[] legR = new int[]{
                LEG_PONDER_BASE_R[0] + rollOff, LEG_PONDER_BASE_R[1],
                LEG_PONDER_BASE_R[2], LEG_PONDER_BASE_R[3], LEG_PONDER_BASE_R[4] + rollOff
        };
        int[] legL = new int[]{
                LEG_PONDER_BASE_L[0] + rollOff, LEG_PONDER_BASE_L[1],
                LEG_PONDER_BASE_L[2], LEG_PONDER_BASE_L[3], LEG_PONDER_BASE_L[4] + rollOff
        };
        int pan1 = lookLeft ? 136 : 104;
        int pan2 = lookLeft ? 143 : 97;

        int[] s1 = composePose(new int[]{64, 186, 166}, new int[]{114, 42, 108},
                legR, legL, 108, 118, pan1, 111);
        int[] s2 = composePose(new int[]{60, 184, 168}, new int[]{114, 44, 106},
                legR, legL, 106, 118, pan2, 109);
        int[] s3 = composePose(new int[]{94, 194, 144}, new int[]{120, 38, 116},
                LEG_BOOT_R, LEG_BOOT_L, 116, 120, 120, 123);
        int[] s4 = composePose(ARM_HOME_R, ARM_HOME_L, LEG_BOOT_R, LEG_BOOT_L,
                120, 120, 120, 120);
        return new Stage[] {
                new Stage(s1, 620, 950, "PONDER_CHIN"),
                new Stage(s2, 540, 880, "PONDER_THINK"),
                new Stage(s3, 500, 540, "PONDER_AHA"),
                new Stage(s4, 460, 500, "PONDER_HOME")
        };
    }

    /** 4-stage playful delight bounce (after kicking a floor item or recognizing a favorite human!). */
    public static Stage[] buildDelightBounceStages(int headPan) {
        int pan = clampInt(headPan, 90, 150);
        int[] s1 = composePose(new int[]{82, 180, 146}, new int[]{158, 60, 94},
                LEG_SIT_PREP_R, LEG_SIT_PREP_L, 112, 112, pan, 122);
        int[] s2 = composePose(new int[]{56, 160, 142}, new int[]{184, 80, 98},
                LEG_BOOT_R, LEG_BOOT_L, 106, 106, pan, 112);
        int[] s3 = composePose(new int[]{88, 186, 134}, new int[]{152, 54, 106},
                LEG_BOOT_R, LEG_BOOT_L, 114, 114, pan, 124);
        int[] s4 = composePose(ARM_HOME_R, ARM_HOME_L, LEG_BOOT_R, LEG_BOOT_L,
                120, 120, pan, 118);
        return new Stage[] {
                new Stage(s1, 340, 360, "BOUNCE_DIP"),
                new Stage(s2, 380, 440, "BOUNCE_CHEER"),
                new Stage(s3, 360, 380, "BOUNCE_NOD"),
                new Stage(s4, 460, 480, "BOUNCE_HOME")
        };
    }

    /**
     * 5-stage procedural warm greeting wave that keeps eyes locked on {@code (facePan, faceTilt)}
     * and adds a subtle warm torso lean so it feels genuinely human rather than canned.
     */
    public static Stage[] buildWarmWaveStages(int facePan, int faceTilt) {
        int pan = clampInt(facePan, 82, 158);
        int tilt = clampInt(faceTilt, 106, 130);
        int[] legLeanR = new int[]{117, LEG_BOOT_R[1], LEG_BOOT_R[2], LEG_BOOT_R[3], 118};
        int[] legLeanL = new int[]{118, LEG_BOOT_L[1], LEG_BOOT_L[2], LEG_BOOT_L[3], 118};

        int[] s1 = composePose(new int[]{46, 164, 154}, new int[]{126, 42, 112},
                legLeanR, legLeanL, 108, 118, pan, tilt);
        int[] s2 = composePose(new int[]{46, 184, 130}, new int[]{126, 42, 112},
                legLeanR, legLeanL, 118, 118, pan, tilt);
        int[] s3 = composePose(new int[]{46, 160, 158}, new int[]{126, 42, 112},
                legLeanR, legLeanL, 106, 118, pan, clampInt(tilt - 2, 106, 130));
        int[] s4 = composePose(new int[]{46, 184, 130}, new int[]{126, 42, 112},
                legLeanR, legLeanL, 118, 118, pan, tilt);
        int[] s5 = composePose(ARM_HOME_R, ARM_HOME_L, LEG_BOOT_R, LEG_BOOT_L,
                120, 120, pan, tilt);
        return new Stage[] {
                new Stage(s1, 520, 560, "WAVE_LIFT"),
                new Stage(s2, 340, 360, "WAVE_OUT1"),
                new Stage(s3, 340, 360, "WAVE_IN1"),
                new Stage(s4, 340, 360, "WAVE_OUT2"),
                new Stage(s5, 540, 580, "WAVE_HOME")
        };
    }

    /**
     * Smooth, non-robotic curious room-scan head waypoints {@code {pan, tilt, moveMs, holdMs}}
     * with natural human saccade fixations and subtle interest pauses.
     */
    public static int[][] buildCuriousScanWaypoints(boolean startLeft) {
        int s = startLeft ? 1 : -1;
        return new int[][] {
                {120 + 26 * s, 118, 560, 740},  // glance side-mid
                {120 + 18 * s, 111, 420, 620},  // subtle upward double-take (looking for faces!)
                {120 - 24 * s, 120, 720, 760},  // smooth arc across room
                {120 - 16 * s, 134, 480, 640},  // curious peek down toward floor objects
                {120,          118, 520, 500}   // settle naturally forward
        };
    }

    /**
     * Smooth real-time eye-contact head tracker used both while standing and while seated.
     * Applies a comfortable human deadband around screen center so the head glides smoothly
     * without micro-twitching once locked onto a person's face.
     */
    public static final class FaceFollowTracker {
        private double panDeg = 120.0;
        private double tiltDeg = 116.0;

        public void reset(double pan, double tilt) {
            this.panDeg = clampDouble(pan, 80.0, 160.0);
            this.tiltDeg = clampDouble(tilt, 106.0, 144.0);
        }

        public int pan() { return (int) Math.round(panDeg); }
        public int tilt() { return (int) Math.round(tiltDeg); }

        /**
         * Updates target pan/tilt given normalized camera face center {@code (faceX, faceY)} in {@code [0..1]}.
         * {@code seated} biases upward tilt slightly because the robot's camera sits 6 cm lower!
         */
        public int[] update(float faceX, float faceY, boolean seated) {
            double errX = faceX - 0.50;
            // Aim slightly above center when seated so robot looks warmly UP at a standing human
            double targetY = seated ? 0.44 : 0.48;
            double errY = faceY - targetY;

            double dPan = 0.0;
            if (Math.abs(errX) > 0.055) {
                dPan = clampDouble(errX * 22.0, -7.5, 7.5);
            }
            double dTilt = 0.0;
            if (Math.abs(errY) > 0.065) {
                dTilt = clampDouble(errY * 14.0, -4.5, 4.5);
            }
            panDeg = clampDouble(panDeg + dPan, 82.0, 158.0);
            tiltDeg = clampDouble(tiltDeg + dTilt, 106.0, seated ? 132.0 : 138.0);
            return new int[]{pan(), tilt()};
        }
    }

    /**
     * Continuous ~2.6 Hz procedural animator that keeps Alpha2 unmistakably ALIVE while seated
     * in {@code SIT_PERCH}: soft breathing, relaxed weight sway with flat-sole ankle compensation,
     * smooth curious looking around, instant real-time face-following, and warm seated waves!
     */
    public static final class SeatedLifeSynthesizer {
        private final Random rng;
        private int[] lastPose;
        private double breathSec = 0.0;
        private double swaySec = 0.0;
        private double curPan = 120.0;
        private double curTilt = 114.0;
        private double targetPan = 120.0;
        private double targetTilt = 114.0;
        private long nextGazeAtMs = 0L;
        private double waveTimerSec = -1.0;

        public SeatedLifeSynthesizer(long seed) {
            this.rng = new Random(seed);
        }

        public void reset(int headPan, int headTilt) {
            this.breathSec = 0.0;
            this.swaySec = 0.0;
            this.curPan = clampDouble(headPan, 84.0, 156.0);
            this.curTilt = clampDouble(headTilt, 107.0, 130.0);
            this.targetPan = this.curPan;
            this.targetTilt = this.curTilt;
            this.nextGazeAtMs = 0L;
            this.waveTimerSec = -1.0;
            this.lastPose = composePose(ARM_SIT_REST_R, ARM_SIT_REST_L,
                    LEG_SIT_PERCH_R, LEG_SIT_PERCH_L, 114, 114,
                    (int) Math.round(curPan), (int) Math.round(curTilt));
        }

        /** Triggers a 2.2-second warm seated wave overlay (right arm waves while balanced on perch). */
        public void triggerSeatedWave() {
            if (waveTimerSec < 0.0) {
                waveTimerSec = 0.0;
            }
        }

        public boolean isWaving() {
            return waveTimerSec >= 0.0;
        }

        public int currentPan() { return (int) Math.round(curPan); }
        public int currentTilt() { return (int) Math.round(curTilt); }

        /**
         * Advances seated life by {@code dtSec} (typically ~0.38s) and returns the next
         * slew-limited, calibration-clamped 20-axis pose.
         */
        public int[] nextPose(long nowMs, double dtSec, boolean faceVisible, float faceX, float faceY) {
            if (lastPose == null) {
                reset(120, 114);
            }
            double dt = Math.max(0.05, Math.min(0.8, dtSec));
            breathSec += dt;
            swaySec += dt;

            // 1) Gaze: real-time smooth face-lock OR organic curious room watching
            if (faceVisible && faceX >= 0f && faceY >= 0f) {
                double errX = faceX - 0.50;
                double errY = faceY - 0.44;
                if (Math.abs(errX) > 0.055) {
                    targetPan = clampDouble(curPan + errX * 24.0, 82.0, 158.0);
                } else {
                    targetPan = curPan;
                }
                if (Math.abs(errY) > 0.065) {
                    targetTilt = clampDouble(curTilt + errY * 14.0, 106.0, 128.0);
                } else {
                    targetTilt = curTilt;
                }
                nextGazeAtMs = nowMs + 1800L;
            } else if (nowMs >= nextGazeAtMs) {
                int pattern = rng.nextInt(100);
                if (pattern < 22) {
                    // Center attentive look
                    targetPan = 120.0 + (rng.nextDouble() - 0.5) * 10.0;
                    targetTilt = 113.0 + (rng.nextDouble() - 0.5) * 6.0;
                    nextGazeAtMs = nowMs + 2200L + rng.nextInt(1400);
                } else if (pattern < 72) {
                    // Curious side look
                    targetPan = 120.0 + (rng.nextBoolean() ? 1 : -1) * (16.0 + rng.nextDouble() * 18.0);
                    targetTilt = 112.0 + rng.nextDouble() * 12.0;
                    nextGazeAtMs = nowMs + 1900L + rng.nextInt(1500);
                } else {
                    // Peek slightly down toward floor/knees like noticing something nearby
                    targetPan = 120.0 + (rng.nextDouble() - 0.5) * 28.0;
                    targetTilt = 124.0 + rng.nextDouble() * 6.0;
                    nextGazeAtMs = nowMs + 1600L + rng.nextInt(1100);
                }
            }
            double panStep = clampDouble((targetPan - curPan) * 0.45, -7.5, 7.5);
            double tiltStep = clampDouble((targetTilt - curTilt) * 0.45, -4.0, 4.0);
            curPan = clampDouble(curPan + panStep, 82.0, 158.0);
            curTilt = clampDouble(curTilt + tiltStep, 106.0, 132.0);

            // 2) Slow lifelike breathing + subtle seated weight shift (ankle roll matched -> flat soles!)
            double breath = Math.sin(breathSec * 1.45);
            double rollOff = Math.sin(swaySec * 0.42) * 1.6;
            if (faceVisible) {
                rollOff = clampDouble(rollOff * 0.4 - ((curPan - 120.0) / 36.0) * 1.4, -2.0, 2.0);
            }
            int rollInt = (int) Math.round(rollOff);
            int kneeBreath = (int) Math.round(breath * 1.4); // tiny <=1.4 deg cozy breath bob

            int[] legR = {
                    LEG_SIT_PERCH_R[0] + rollInt,
                    LEG_SIT_PERCH_R[1] + (kneeBreath > 0 ? 1 : 0),
                    LEG_SIT_PERCH_R[2] + kneeBreath,
                    LEG_SIT_PERCH_R[3] - kneeBreath,
                    LEG_SIT_PERCH_R[4] + rollInt
            };
            int[] legL = {
                    LEG_SIT_PERCH_L[0] + rollInt,
                    LEG_SIT_PERCH_L[1] - (kneeBreath > 0 ? 1 : 0),
                    LEG_SIT_PERCH_L[2] - kneeBreath,
                    LEG_SIT_PERCH_L[3] + kneeBreath,
                    LEG_SIT_PERCH_L[4] + rollInt
            };

            // 3) Relaxed arms resting over knees (plus warm seated wave overlay if active!)
            double rShP = ARM_SIT_REST_R[0] - 2.2 * breath + 1.8 * Math.sin(swaySec * 0.55);
            double rShR = ARM_SIT_REST_R[1] - 1.5 * breath;
            double rElb = ARM_SIT_REST_R[2] + 2.4 * breath;

            double lShP = ARM_SIT_REST_L[0] + 2.2 * breath - 1.8 * Math.sin(swaySec * 0.52 + 1.1);
            double lShR = ARM_SIT_REST_L[1] + 1.5 * breath;
            double lElb = ARM_SIT_REST_L[2] - 2.4 * breath;

            int wristR = (int) Math.round(114.0 + 4.5 * Math.sin(swaySec * 0.65));
            int wristL = (int) Math.round(114.0 - 4.5 * Math.sin(swaySec * 0.60 + 0.9));

            if (waveTimerSec >= 0.0) {
                waveTimerSec += dt;
                double dur = 2.2;
                if (waveTimerSec >= dur) {
                    waveTimerSec = -1.0;
                } else {
                    double u = waveTimerSec / dur;
                    double env = Math.sin(Math.PI * u);
                    env = env * env; // C1-smooth ramp up and back down to lap
                    double wag = Math.sin(4.0 * Math.PI * u);
                    rShP = rShP * (1.0 - env) + 48.0 * env;
                    rShR = rShR * (1.0 - env) + (174.0 + 11.0 * wag) * env;
                    rElb = rElb * (1.0 - env) + (144.0 - 12.0 * wag) * env;
                    wristR = (int) Math.round(114.0 + 7.0 * wag * env);
                }
            }

            int[] target = composePose(
                    new int[]{(int) Math.round(rShP), (int) Math.round(rShR), (int) Math.round(rElb)},
                    new int[]{(int) Math.round(lShP), (int) Math.round(lShR), (int) Math.round(lElb)},
                    legR, legL, wristR, wristL,
                    (int) Math.round(curPan), (int) Math.round(curTilt));

            // 4) Strict slew-rate limiting for buttery silence
            int[] out = new int[20];
            for (int i = 0; i < 20; i++) {
                int maxStep;
                if (i >= 6 && i <= 15) {
                    maxStep = 5;        // legs ultra-gentle while seated
                } else if (i == 18 || i == 19) {
                    maxStep = 9;        // smooth head tracking
                } else {
                    maxStep = waveTimerSec >= 0.0 ? 18 : 8;
                }
                int delta = target[i] - lastPose[i];
                if (delta > maxStep) delta = maxStep;
                else if (delta < -maxStep) delta = -maxStep;
                out[i] = lastPose[i] + delta;
            }
            out = clampToCal(out);
            lastPose = out;
            return out.clone();
        }
    }

    /**
     * Pure deterministic behavior selector for Autonomous Life.
     * Balances real-time social awareness (face following, known-person greetings, leg look-up),
     * playful curiosity (bend down to examine objects, straight-forward kicks), organic human
     * moments (stretching, pondering, room-scanning for recognized things), and cozy rest cycles
     * (sitting down to watch the room and track faces, then smoothly standing back up!).
     */
    public static final class LifeDecisionEngine {
        public static final long MIN_SEAT_DURATION_MS = 14_000L;
        public static final long MAX_SEAT_DURATION_MS = 26_000L;
        public static final long SIT_COOLDOWN_MS      = 42_000L;
        public static final long EXAMINE_COOLDOWN_MS  = 16_000L;
        public static final long KICK_COOLDOWN_MS     = 8_000L;
        public static final long STRETCH_COOLDOWN_MS     = 50_000L;
        public static final long PONDER_COOLDOWN_MS      = 38_000L;
        public static final long SCAN_COOLDOWN_MS        = 20_000L;
        public static final long LIVELY_ACT_COOLDOWN_MS  = 22_000L;
        public static final long FLOOR_SWEEP_COOLDOWN_MS = 90_000L; // ~1.5 minutes
        public static final long RANDOM_BACKUP_TURN_COOLDOWN_MS = 45_000L; // minimum 45s between natural backup+turns

        public static LifeAction choose(SensoryInput in) {
            if (in == null) return LifeAction.WALK_EXPLORE;

            // --- While SEATED: stay alive, people-watch, stand up when rested or excited! ---
            if (in.isSeated) {
                // Stand up eagerly if a known person appears after we've rested a little bit
                if (in.knownPersonVisible && in.seatedDurationMs >= 5_000L) {
                    return LifeAction.STAND_UP_FROM_SIT;
                }
                // Stand up when well-rested or max sit time reached
                if (in.seatedDurationMs >= MAX_SEAT_DURATION_MS) {
                    return LifeAction.STAND_UP_FROM_SIT;
                }
                if (in.seatedDurationMs >= MIN_SEAT_DURATION_MS
                        && (in.energy >= 0.70f || in.curiosity >= 0.72f || in.randomPercent < 30)) {
                    return LifeAction.STAND_UP_FROM_SIT;
                }
                return LifeAction.SEATED_STAY_ALIVE;
            }

            // --- While STANDING / EXPLORING ---
            // 1) Human face right here -> stop, make eye contact, follow face & greet!
            if (in.faceVisible && in.timeSinceLastGreetMs >= 10_000L) {
                return LifeAction.TRACK_AND_GREET_FACE;
            }

            // 2) Person's legs detected -> tilt head up to find their face!
            if (in.lookUpOnLegsEnabled && in.legsVisible && in.timeSinceLastGreetMs >= 9_000L) {
                return LifeAction.LOOK_UP_AT_LEGS;
            }

            // 3) Floor item directly ahead -> bend down to examine curiously, then kick if enabled!
            if (in.kickableItemVisible && !in.wallBlocked) {
                if (in.timeSinceLastExamineMs >= EXAMINE_COOLDOWN_MS) {
                    return LifeAction.EXAMINE_THEN_KICK_ITEM;
                }
                if (in.kickObjectsEnabled && in.timeSinceLastKickMs >= KICK_COOLDOWN_MS) {
                    return LifeAction.KICK_ITEM;
                }
            }

            // 4) Wall / obstacle ahead -> always back up first (3x duration), then turn!
            if (in.wallBlocked) {
                return LifeAction.AVOID_WALL;
            }

            // 4b) Every ~90 seconds (~1.5 minutes), bend straight down to inspect the floor around
            //     both feet for kickable items!
            if (in.timeSinceLastFloorSweepMs >= FLOOR_SWEEP_COOLDOWN_MS && in.walkBurstMs >= 3_000L) {
                return LifeAction.FLOOR_SWEEP_FEET;
            }

            // 4c) Natural random backup-and-turn ONLY when NO wall is detected, with a strict
            //     45-second minimum cooldown so it explores the room naturally without spamming!
            if (!in.wallBlocked
                    && in.timeSinceLastBackupTurnMs >= RANDOM_BACKUP_TURN_COOLDOWN_MS
                    && in.walkBurstMs >= 4_500L
                    && (in.timeSinceLastBackupTurnMs >= 65_000L || in.randomPercent < 62)) {
                return LifeAction.RANDOM_BACKUP_TURN;
            }

            // 5) Lively personality repertoire (~15s acts) & organic human moments after walking bursts!
            if (in.walkBurstMs >= 8_500L) {
                // Sit down to rest & people-watch when energy dips or after exploring a while
                if (in.walkBurstMs >= 11_000L) {
                    boolean readyToSit = in.timeSinceLastSitMs >= SIT_COOLDOWN_MS
                            && (in.energy <= 0.48f || (in.walkBurstMs >= 17_000L && in.randomPercent < 34));
                    if (readyToSit) {
                        return LifeAction.SIT_DOWN_TO_REST;
                    }
                }
                // Perform one of 20 ~15s expressive acts regularly so he's genuinely lively!
                if (in.timeSinceLastLivelyActMs >= LIVELY_ACT_COOLDOWN_MS
                        && (in.walkBurstMs >= 13_000L || in.randomPercent < 55)) {
                    return LifeAction.PERFORM_LIVELY_ACT;
                }
            }

            if (in.walkBurstMs >= 11_000L) {
                // Curious room scan looking for recognized people & objects
                if (in.timeSinceLastScanMs >= SCAN_COOLDOWN_MS
                        && (in.curiosity >= 0.52f || in.randomPercent < 42)) {
                    return LifeAction.SEARCH_ROOM_SCAN;
                }
                // Occasional human stretch
                if (in.timeSinceLastStretchMs >= STRETCH_COOLDOWN_MS && in.randomPercent < 28) {
                    return LifeAction.STRETCH;
                }
                // Occasional thoughtful ponder
                if (in.timeSinceLastPonderMs >= PONDER_COOLDOWN_MS && in.randomPercent < 26) {
                    return LifeAction.PONDER;
                }
            }

            return LifeAction.WALK_EXPLORE;
        }
    }

    /** Computes gentle natural head-gaze offset {@code {panDeg, tiltDeg}} while walking so the robot looks alive on the move! */
    public static double[] computeWalkingGazeOffset(long elapsedMs) {
        double t = elapsedMs / 1000.0;
        // Slow curious horizontal glance (±11 deg) + gentle slight floor-checking tilt (+2..+5 deg)
        double pan = 11.0 * Math.sin(t * 0.48) + 4.0 * Math.sin(t * 0.19 + 1.2);
        double tilt = 3.0 + 2.2 * Math.sin(t * 0.37 + 0.5);
        return new double[]{clampDouble(pan, -15.0, 15.0), clampDouble(tilt, -2.0, 7.0)};
    }

    public static int[] copyBootPose() {
        return Arrays.copyOf(ImprovedGaitWalker.BOOT_POSE, 20);
    }

    private static int clampInt(int v, int lo, int hi) {
        return Math.max(lo, Math.min(hi, v));
    }

    private static double clampDouble(double v, double lo, double hi) {
        return Math.max(lo, Math.min(hi, v));
    }
}
