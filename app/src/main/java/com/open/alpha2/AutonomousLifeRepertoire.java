package com.open.alpha2;

import com.open.alpha2.AutonomousLifeChoreographer.Stage;

import java.util.Arrays;
import java.util.Random;

/**
 * Repertoire of 20 creative, lively, expressive full-body behaviors for Alpha2's
 * <b>Autonomous Life</b> mode.
 *
 * <p>Every single behavior uses 3D-URDF-verified flat-sole leg stances (static COM squarely inside
 * the sole polygon, torso pitch &lt;= 15 deg so it never interferes with FallRecoveryDetector's
 * 55 deg threshold, leg calibration margin &gt;= 14 deg, and smooth servo velocities &lt;= 175 deg/s)
 * and finishes cleanly in {@code BOOT_POSE}.</p>
 */
public final class AutonomousLifeRepertoire {

    private AutonomousLifeRepertoire() {}

    /** 20 distinct lively personality acts scheduled via a non-repeating {@link ShuffleBag}. */
    public enum LivelyAct {
        CONDUCT_SYMPHONY("Conducting a Symphony", "ACT_CONDUCT", 5, 8,
                "Feeling inspired — conducting an imaginary orchestra across the room!"),
        TAI_CHI_FLOW("Tai Chi Cloud Hands", "ACT_TAICHI", 6, 7,
                "Finding my zen — flowing smoothly through slow Tai Chi cloud hands."),
        SHADOW_BOXING("Shadow Boxing Combo", "ACT_BOXING", 1, 8,
                "Staying sharp — throwing a playful jab-cross-weave shadow boxing combo!"),
        KARATE_KATA("Karate Kata Form", "ACT_KARATE", 3, 8,
                "Hai-yah! Practicing a crisp karate block-and-strike kata form."),
        HAPPY_GROOVE("Happy Mini Groove", "ACT_GROOVE", 2, 9,
                "Got a happy rhythm in my circuits — doing a bouncy little shoulder groove!"),
        SUPERHERO_POSE("Superhero Power Pose", "ACT_HERO", 4, 9,
                "Hands on hips, chest proud — striking a heroic superhero stance!"),
        TELESCOPE_SCOUT("Explorer Horizon Scout", "ACT_SCOUT", 6, 8,
                "Shielding my eyes like an explorer — scouting the distant horizon!"),
        SHY_PEEKABOO("Playful Peekaboo", "ACT_PEEKABOO", 5, 8,
                "Peekaboo! Hiding behind my hands and peeking out to see who's watching!"),
        DRAMATIC_BOW("Broadway Curtain Bow", "ACT_BOW", 5, 7,
                "Thank you, thank you — taking a grand theatrical Broadway bow!"),
        AIR_DRUMMER("Air Drum Solo", "ACT_DRUMS", 3, 9,
                "Rocking out on an invisible drum kit — snare, toms, and cymbal crash!"),
        DEEP_BREATH_ZEN("Sun Salutation Breath", "ACT_ZEN_BREATH", 7, 6,
                "Taking a calming yoga sun-salutation breath — arms up, peaceful exhale."),
        ROBOT_POP_LOCK("Classic Robot Pop-Lock", "ACT_POP_LOCK", 6, 9,
                "Going retro — busting out crisp mechanical pop-and-lock robot moves!"),
        CHECK_MY_HANDS("Admiring My Hands", "ACT_HANDS", 7, 7,
                "Hmm, look at these hands — inspecting my right and left wrists curiously."),
        PLAYFUL_SHRUG("Curious Human Shrug", "ACT_SHRUG", 4, 7,
                "Giving a playful human shrug — hmm, what adventure should I pick next?"),
        VICTORY_DOUBLE_FLEX("Double-Bicep Flex", "ACT_FLEX", 2, 9,
                "Showing off my servo muscles with a proud double-bicep victory flex!"),
        BALLET_GRACE("Ballet Plie & Grace", "ACT_BALLET", 5, 7,
                "Feeling graceful — gliding through an elegant ballet plie pose."),
        CHEERLEADER_HYPE("Cheerleader Hype", "ACT_CHEER", 2, 9,
                "Let's go! Doing an upbeat cheerleader routine to hype up the room!"),
        CURIOUS_EAVESDROP("Curious Eavesdrop", "ACT_EAVESDROP", 4, 7,
                "Wait... did I hear something? Cupping my ear to listen left and right!"),
        AIR_GUITAR_RIFF("Air Guitar Rock Riff", "ACT_GUITAR", 1, 9,
                "Shredding an epic air-guitar riff with a dramatic finish chord!"),
        ROYAL_SALUTE("Ceremonial Salute", "ACT_SALUTE", 3, 8,
                "Standing tall for a crisp ceremonial salute and a warm open-arms welcome!");

        public final String displayName;
        public final String phaseCode;
        public final int ledColor;       // 1..7 (ApiValidator LED_COLOR_MIN..MAX)
        public final int ledBrightness;  // 1..9
        public final String thoughtText;

        LivelyAct(String displayName, String phaseCode, int ledColor, int ledBrightness, String thoughtText) {
            this.displayName = displayName;
            this.phaseCode = phaseCode;
            this.ledColor = ledColor;
            this.ledBrightness = ledBrightness;
            this.thoughtText = thoughtText;
        }
    }

    /**
     * Non-repeating shuffled deck over all 20 {@link LivelyAct} values so the robot never gets
     * repetitive and cycles through every single behavior before repeating any act.
     */
    public static final class ShuffleBag {
        private final Random rng;
        private final LivelyAct[] deck;
        private int cursor;
        private LivelyAct lastPicked;

        public ShuffleBag(Random rng) {
            this.rng = rng != null ? rng : new Random();
            this.deck = LivelyAct.values().clone();
            this.cursor = deck.length;
        }

        public synchronized LivelyAct next() {
            if (cursor >= deck.length) {
                reshuffle();
            }
            LivelyAct pick = deck[cursor++];
            lastPicked = pick;
            return pick;
        }

        private void reshuffle() {
            for (int i = deck.length - 1; i > 0; i--) {
                int j = rng.nextInt(i + 1);
                LivelyAct tmp = deck[i];
                deck[i] = deck[j];
                deck[j] = tmp;
            }
            // Prevent back-to-back repeat across deck boundary
            if (lastPicked != null && deck.length > 1 && deck[0] == lastPicked) {
                int swap = 1 + rng.nextInt(deck.length - 1);
                LivelyAct tmp = deck[0];
                deck[0] = deck[swap];
                deck[swap] = tmp;
            }
            cursor = 0;
        }
    }

    // ---- 3D-URDF-Verified Leg Templates (indices 6..10 = Right leg, 11..15 = Left leg) ----
    private static final int[] LEG_BOOT_R    = {120, 63, 145, 135, 120};
    private static final int[] LEG_BOOT_L    = {120, 177, 95, 105, 120};

    private static final int[] LEG_READY_R   = {119, 52, 102, 164, 119}; // athletic knee bounce
    private static final int[] LEG_READY_L   = {121, 188, 138, 76, 119};

    private static final int[] LEG_STRETCH_R = {119, 85, 135, 159, 119}; // proud tall chest
    private static final int[] LEG_STRETCH_L = {121, 155, 105, 81, 119};

    private static final int[] LEG_POISE_R   = {119, 77, 128, 160, 119}; // relaxed athletic stance
    private static final int[] LEG_POISE_L   = {121, 162, 109, 82, 119};

    private static final int[] LEG_BOW_PRE_R = {119, 37, 103, 154, 119}; // gentle forward lean
    private static final int[] LEG_BOW_PRE_L = {121, 203, 137, 86, 119};

    private static final int[] LEG_BOW_LOW_R = {119, 34, 110, 148, 119}; // grand theatrical bow
    private static final int[] LEG_BOW_LOW_L = {121, 206, 130, 92, 119};

    private static final int[] ARM_HOME_R    = {120, 205, 120};
    private static final int[] ARM_HOME_L    = {120, 35, 120};

    private static int[] rollLeg(int[] base, int rollOff) {
        return new int[]{base[0] + rollOff, base[1], base[2], base[3], base[4] + rollOff};
    }

    private static int[] pose(int[] armR, int[] armL, int[] legR, int[] legL,
            int wR, int wL, int pan, int tilt) {
        return AutonomousLifeChoreographer.composePose(armR, armL, legR, legL, wR, wL, pan, tilt);
    }

    private static Stage homeStage(int moveMs, int pauseMs, String label) {
        return new Stage(pose(ARM_HOME_R, ARM_HOME_L, LEG_BOOT_R, LEG_BOOT_L, 120, 120, 120, 120),
                moveMs, pauseMs, label);
    }

    /** Builds the timed, 3D-URDF-balanced {@link Stage} sequence for any of the 20 lively acts. */
    public static Stage[] buildStages(LivelyAct act) {
        if (act == null) act = LivelyAct.HAPPY_GROOVE;
        switch (act) {
            case CONDUCT_SYMPHONY:    return buildConductSymphony();
            case TAI_CHI_FLOW:        return buildTaiChiFlow();
            case SHADOW_BOXING:       return buildShadowBoxing();
            case KARATE_KATA:         return buildKarateKata();
            case HAPPY_GROOVE:        return buildHappyGroove();
            case SUPERHERO_POSE:      return buildSuperheroPose();
            case TELESCOPE_SCOUT:     return buildTelescopeScout();
            case SHY_PEEKABOO:        return buildShyPeekaboo();
            case DRAMATIC_BOW:        return buildDramaticBow();
            case AIR_DRUMMER:         return buildAirDrummer();
            case DEEP_BREATH_ZEN:     return buildDeepBreathZen();
            case ROBOT_POP_LOCK:      return buildRobotPopLock();
            case CHECK_MY_HANDS:      return buildCheckMyHands();
            case PLAYFUL_SHRUG:       return buildPlayfulShrug();
            case VICTORY_DOUBLE_FLEX: return buildVictoryDoubleFlex();
            case BALLET_GRACE:        return buildBalletGrace();
            case CHEERLEADER_HYPE:    return buildCheerleaderHype();
            case CURIOUS_EAVESDROP:   return buildCuriousEavesdrop();
            case AIR_GUITAR_RIFF:     return buildAirGuitarRiff();
            case ROYAL_SALUTE:        return buildRoyalSalute();
            default:                  return buildHappyGroove();
        }
    }

    /** Returns all 20 acts in declaration order. */
    public static LivelyAct[] allActs() {
        return Arrays.copyOf(LivelyAct.values(), LivelyAct.values().length);
    }

    // 1. CONDUCT_SYMPHONY: Sweeping maestro conducting in 3/4 time with proud upright chest
    private static Stage[] buildConductSymphony() {
        int[] s1 = pose(new int[]{68, 178, 140}, new int[]{172, 62, 100}, LEG_STRETCH_R, LEG_STRETCH_L, 114, 114, 120, 114);
        int[] s2 = pose(new int[]{42, 160, 122}, new int[]{188, 72, 108}, rollLeg(LEG_STRETCH_R, +2), rollLeg(LEG_STRETCH_L, +2), 104, 118, 134, 111);
        int[] s3 = pose(new int[]{86, 186, 148}, new int[]{152, 86, 92},  rollLeg(LEG_POISE_R, -2),   rollLeg(LEG_POISE_L, -2),   120, 104, 106, 116);
        int[] s4 = pose(new int[]{38, 152, 118}, new int[]{202, 88, 122}, LEG_STRETCH_R, LEG_STRETCH_L, 102, 102, 120, 109);
        int[] s5 = pose(new int[]{88, 188, 134}, new int[]{152, 52, 106}, LEG_BOOT_R, LEG_BOOT_L, 118, 118, 120, 122);
        return new Stage[] {
                new Stage(s1, 480, 520, "COND_RAISE"),
                new Stage(s2, 460, 500, "COND_BEAT1"),
                new Stage(s3, 460, 500, "COND_BEAT2"),
                new Stage(s4, 520, 740, "COND_CRESCENDO"),
                new Stage(s5, 520, 560, "COND_CUTOFF"),
                homeStage(460, 480, "COND_HOME")
        };
    }

    // 2. TAI_CHI_FLOW: Silky slow-motion Zen cloud hands with matched weight shift & gaze
    private static Stage[] buildTaiChiFlow() {
        int[] s1 = pose(new int[]{74, 184, 150}, new int[]{142, 54, 104}, LEG_READY_R, LEG_READY_L, 110, 118, 120, 118);
        int[] s2 = pose(new int[]{66, 164, 142}, new int[]{156, 68, 92},  rollLeg(LEG_READY_R, +3), rollLeg(LEG_READY_L, +3), 104, 116, 140, 116);
        int[] s3 = pose(new int[]{94, 186, 134}, new int[]{174, 78, 96},  rollLeg(LEG_READY_R, -3), rollLeg(LEG_READY_L, -3), 118, 104, 100, 116);
        int[] s4 = pose(new int[]{68, 168, 144}, new int[]{162, 66, 98},  rollLeg(LEG_POISE_R, +2), rollLeg(LEG_POISE_L, +2), 106, 116, 134, 114);
        int[] s5 = pose(new int[]{98, 192, 132}, new int[]{142, 48, 108}, LEG_POISE_R, LEG_POISE_L, 118, 118, 120, 120);
        return new Stage[] {
                new Stage(s1, 640, 680, "TAICHI_SINK"),
                new Stage(s2, 740, 820, "TAICHI_CLOUD_R"),
                new Stage(s3, 780, 860, "TAICHI_CLOUD_L"),
                new Stage(s4, 740, 800, "TAICHI_SWEEP"),
                new Stage(s5, 620, 660, "TAICHI_CENTER"),
                homeStage(560, 580, "TAICHI_HOME")
        };
    }

    // 3. SHADOW_BOXING: Guard up, left jab, right cross, weave dodge, victory guard!
    private static Stage[] buildShadowBoxing() {
        int[] guardR = {74, 192, 168};
        int[] guardL = {166, 48, 72};
        int[] s1 = pose(guardR, guardL, LEG_READY_R, LEG_READY_L, 110, 110, 120, 118);
        int[] s2 = pose(guardR, new int[]{196, 42, 114}, rollLeg(LEG_READY_R, +2), rollLeg(LEG_READY_L, +2), 112, 102, 112, 116);
        int[] s3 = pose(new int[]{46, 198, 124}, guardL, rollLeg(LEG_READY_R, -2), rollLeg(LEG_READY_L, -2), 102, 112, 128, 116);
        int[] s4 = pose(new int[]{82, 184, 164}, new int[]{158, 56, 76}, rollLeg(LEG_BOW_PRE_R, +3), rollLeg(LEG_BOW_PRE_L, +3), 114, 114, 134, 122);
        int[] s5 = pose(new int[]{52, 188, 148}, guardL, LEG_POISE_R, LEG_POISE_L, 104, 112, 120, 112);
        return new Stage[] {
                new Stage(s1, 460, 480, "BOX_GUARD"),
                new Stage(s2, 340, 360, "BOX_JAB_L"),
                new Stage(s3, 380, 400, "BOX_CROSS_R"),
                new Stage(s4, 400, 440, "BOX_WEAVE"),
                new Stage(s5, 380, 480, "BOX_UPPERCUT"),
                homeStage(520, 540, "BOX_HOME")
        };
    }

    // 4. KARATE_KATA: Sharp double-block -> palm strike -> knife chop -> respectful bow
    private static Stage[] buildKarateKata() {
        int[] s1 = pose(new int[]{58, 174, 162}, new int[]{182, 66, 78},  LEG_READY_R, LEG_READY_L, 106, 106, 120, 116);
        int[] s2 = pose(new int[]{46, 196, 122}, new int[]{114, 48, 86},  rollLeg(LEG_READY_R, -2), rollLeg(LEG_READY_L, -2), 100, 118, 126, 116);
        int[] s3 = pose(new int[]{126, 192, 154}, new int[]{194, 44, 118}, rollLeg(LEG_READY_R, +2), rollLeg(LEG_READY_L, +2), 118, 100, 114, 116);
        int[] s4 = pose(new int[]{68, 164, 152}, new int[]{172, 76, 88},  LEG_POISE_R, LEG_POISE_L, 106, 106, 120, 114);
        int[] s5 = pose(new int[]{114, 198, 130}, new int[]{126, 42, 110}, LEG_BOW_PRE_R, LEG_BOW_PRE_L, 118, 118, 120, 132);
        return new Stage[] {
                new Stage(s1, 460, 520, "KATA_BLOCK"),
                new Stage(s2, 420, 500, "KATA_STRIKE_R"),
                new Stage(s3, 520, 580, "KATA_CHOP_L"),
                new Stage(s4, 480, 540, "KATA_FOCUS"),
                new Stage(s5, 520, 620, "KATA_BOW"),
                homeStage(480, 500, "KATA_HOME")
        };
    }

    // 5. HAPPY_GROOVE: Bouncy shoulder-pop & hip-sway disco mini groove
    private static Stage[] buildHappyGroove() {
        int[] s1 = pose(new int[]{62, 166, 152}, new int[]{142, 54, 100}, rollLeg(LEG_READY_R, +3), rollLeg(LEG_READY_L, +3), 104, 118, 132, 114);
        int[] s2 = pose(new int[]{98, 186, 140}, new int[]{178, 74, 88},  rollLeg(LEG_BOOT_R, -3),  rollLeg(LEG_BOOT_L, -3),  118, 104, 108, 114);
        int[] s3 = pose(new int[]{56, 158, 146}, new int[]{148, 58, 96},  rollLeg(LEG_READY_R, +3), rollLeg(LEG_READY_L, +3), 102, 118, 134, 112);
        int[] s4 = pose(new int[]{92, 182, 144}, new int[]{184, 82, 92},  rollLeg(LEG_BOOT_R, -3),  rollLeg(LEG_BOOT_L, -3),  118, 102, 106, 112);
        int[] s5 = pose(new int[]{58, 160, 138}, new int[]{182, 80, 102}, LEG_STRETCH_R, LEG_STRETCH_L, 106, 106, 120, 110);
        return new Stage[] {
                new Stage(s1, 440, 460, "GROOVE_R1"),
                new Stage(s2, 420, 440, "GROOVE_L1"),
                new Stage(s3, 420, 440, "GROOVE_R2"),
                new Stage(s4, 420, 440, "GROOVE_L2"),
                new Stage(s5, 440, 560, "GROOVE_POSE"),
                homeStage(500, 520, "GROOVE_HOME")
        };
    }

    // 6. SUPERHERO_POSE: Hands on hips, chest proud, heroically surveying the room left & right
    private static Stage[] buildSuperheroPose() {
        int[] hipR = {126, 168, 164};
        int[] hipL = {114, 72, 76};
        int[] s1 = pose(hipR, hipL, LEG_STRETCH_R, LEG_STRETCH_L, 112, 112, 120, 112);
        int[] s2 = pose(hipR, hipL, rollLeg(LEG_STRETCH_R, +2), rollLeg(LEG_STRETCH_L, +2), 112, 112, 144, 110);
        int[] s3 = pose(hipR, hipL, rollLeg(LEG_STRETCH_R, -2), rollLeg(LEG_STRETCH_L, -2), 112, 112, 96,  110);
        int[] s4 = pose(new int[]{48, 164, 132}, hipL, LEG_STRETCH_R, LEG_STRETCH_L, 104, 112, 120, 109);
        return new Stage[] {
                new Stage(s1, 520, 640, "HERO_STANCE"),
                new Stage(s2, 500, 680, "HERO_SCAN_R"),
                new Stage(s3, 600, 680, "HERO_SCAN_L"),
                new Stage(s4, 540, 680, "HERO_FIST_UP"),
                homeStage(540, 560, "HERO_HOME")
        };
    }

    // 7. TELESCOPE_SCOUT: Hand-to-brow explorer salute scanning the horizon, then excited point!
    private static Stage[] buildTelescopeScout() {
        int[] visorR = {50, 178, 174};
        int[] hipL   = {118, 54, 96};
        int[] s1 = pose(visorR, hipL, LEG_STRETCH_R, LEG_STRETCH_L, 102, 118, 120, 113);
        int[] s2 = pose(visorR, hipL, rollLeg(LEG_STRETCH_R, +2), rollLeg(LEG_STRETCH_L, +2), 102, 118, 148, 111);
        int[] s3 = pose(visorR, hipL, rollLeg(LEG_STRETCH_R, -2), rollLeg(LEG_STRETCH_L, -2), 102, 118, 92,  112);
        int[] s4 = pose(new int[]{56, 186, 122}, hipL, LEG_POISE_R, LEG_POISE_L, 106, 118, 104, 114);
        return new Stage[] {
                new Stage(s1, 540, 600, "SCOUT_VISOR"),
                new Stage(s2, 540, 700, "SCOUT_RIGHT"),
                new Stage(s3, 660, 700, "SCOUT_LEFT"),
                new Stage(s4, 460, 640, "SCOUT_POINT"),
                homeStage(520, 540, "SCOUT_HOME")
        };
    }

    // 8. SHY_PEEKABOO: Cover eyes with both hands, peek left, peek right, burst open ta-da!
    private static Stage[] buildShyPeekaboo() {
        int[] hideR = {56, 194, 176};
        int[] hideL = {184, 46, 64};
        int[] s1 = pose(hideR, hideL, LEG_READY_R, LEG_READY_L, 104, 104, 120, 124);
        int[] s2 = pose(new int[]{62, 168, 152}, hideL, rollLeg(LEG_READY_R, +2), rollLeg(LEG_READY_L, +2), 112, 104, 134, 118);
        int[] s3 = pose(hideR, hideL, LEG_READY_R, LEG_READY_L, 104, 104, 120, 124);
        int[] s4 = pose(hideR, new int[]{178, 72, 88}, rollLeg(LEG_READY_R, -2), rollLeg(LEG_READY_L, -2), 104, 112, 106, 118);
        int[] s5 = pose(new int[]{58, 146, 118}, new int[]{182, 94, 122}, LEG_STRETCH_R, LEG_STRETCH_L, 102, 102, 120, 110);
        return new Stage[] {
                new Stage(s1, 540, 680, "PEEK_HIDE1"),
                new Stage(s2, 420, 540, "PEEK_OUT_R"),
                new Stage(s3, 420, 520, "PEEK_HIDE2"),
                new Stage(s4, 420, 540, "PEEK_OUT_L"),
                new Stage(s5, 480, 740, "PEEK_TADA"),
                homeStage(540, 560, "PEEK_HOME")
        };
    }

    // 9. DRAMATIC_BOW: Theatrical Broadway curtain bow with sweeping arm flourish!
    private static Stage[] buildDramaticBow() {
        int[] s1 = pose(new int[]{74, 154, 124}, new int[]{142, 68, 106}, LEG_POISE_R, LEG_POISE_L, 106, 114, 128, 114);
        int[] s2 = pose(new int[]{94, 198, 162}, new int[]{132, 60, 110}, LEG_BOW_PRE_R, LEG_BOW_PRE_L, 108, 116, 120, 128);
        int[] s3 = pose(new int[]{98, 200, 166}, new int[]{138, 66, 112}, LEG_BOW_LOW_R, LEG_BOW_LOW_L, 108, 116, 120, 142);
        int[] s4 = pose(new int[]{80, 166, 134}, new int[]{140, 58, 106}, LEG_BOW_PRE_R, LEG_BOW_PRE_L, 114, 116, 120, 122);
        int[] s5 = pose(new int[]{68, 156, 126}, new int[]{172, 84, 114}, LEG_STRETCH_R, LEG_STRETCH_L, 108, 108, 120, 112);
        return new Stage[] {
                new Stage(s1, 500, 540, "BOW_FLOURISH"),
                new Stage(s2, 520, 560, "BOW_PRE"),
                new Stage(s3, 560, 880, "BOW_DEEP"),
                new Stage(s4, 520, 560, "BOW_RISE"),
                new Stage(s5, 500, 620, "BOW_ENCORE"),
                homeStage(520, 540, "BOW_HOME")
        };
    }

    // 10. AIR_DRUMMER: Energetic rock air-drumming solo + overhead cymbal crash!
    private static Stage[] buildAirDrummer() {
        int[] s1 = pose(new int[]{74, 184, 152}, new int[]{166, 56, 88},  LEG_READY_R, LEG_READY_L, 104, 104, 120, 122);
        int[] s2 = pose(new int[]{96, 186, 136}, new int[]{178, 60, 78},  rollLeg(LEG_READY_R, +2), rollLeg(LEG_READY_L, +2), 120, 100, 128, 124);
        int[] s3 = pose(new int[]{64, 180, 160}, new int[]{144, 54, 104}, rollLeg(LEG_READY_R, -2), rollLeg(LEG_READY_L, -2), 100, 120, 112, 124);
        int[] s4 = pose(new int[]{96, 186, 134}, new int[]{178, 60, 76},  rollLeg(LEG_READY_R, +2), rollLeg(LEG_READY_L, +2), 120, 100, 126, 122);
        int[] s5 = pose(new int[]{44, 154, 122}, new int[]{196, 86, 118}, LEG_STRETCH_R, LEG_STRETCH_L, 102, 102, 120, 110);
        int[] s6 = pose(new int[]{86, 180, 146}, new int[]{154, 60, 94},  LEG_READY_R, LEG_READY_L, 118, 118, 120, 124);
        return new Stage[] {
                new Stage(s1, 420, 440, "DRUM_READY"),
                new Stage(s2, 300, 320, "DRUM_HIT1"),
                new Stage(s3, 300, 320, "DRUM_HIT2"),
                new Stage(s4, 300, 320, "DRUM_HIT3"),
                new Stage(s5, 440, 540, "DRUM_CRASH_UP"),
                new Stage(s6, 380, 460, "DRUM_CRASH_HIT"),
                homeStage(480, 500, "DRUM_HOME")
        };
    }

    // 11. DEEP_BREATH_ZEN: Calming yoga sun-salutation inhale & serene palms-center exhale
    private static Stage[] buildDeepBreathZen() {
        int[] s1 = pose(new int[]{94, 162, 124}, new int[]{146, 78, 116}, LEG_POISE_R, LEG_POISE_L, 112, 112, 120, 118);
        int[] s2 = pose(new int[]{42, 146, 114}, new int[]{198, 94, 126}, LEG_STRETCH_R, LEG_STRETCH_L, 104, 104, 120, 108);
        int[] s3 = pose(new int[]{74, 190, 156}, new int[]{166, 50, 84},  LEG_POISE_R, LEG_POISE_L, 112, 112, 120, 122);
        int[] s4 = pose(new int[]{106, 198, 134}, new int[]{134, 42, 106}, LEG_BOOT_R, LEG_BOOT_L, 118, 118, 120, 124);
        return new Stage[] {
                new Stage(s1, 640, 680, "ZEN_OPEN"),
                new Stage(s2, 720, 1080, "ZEN_INHALE_PEAK"),
                new Stage(s3, 700, 820, "ZEN_PRAYER_EXHALE"),
                new Stage(s4, 580, 620, "ZEN_SETTLE"),
                homeStage(500, 520, "ZEN_HOME")
        };
    }

    // 12. ROBOT_POP_LOCK: Crisp mechanical 90-degree pop-and-lock poses with sharp head snaps
    private static Stage[] buildRobotPopLock() {
        int[] s1 = pose(new int[]{68, 168, 168}, new int[]{120, 38, 120}, LEG_POISE_R, LEG_POISE_L, 100, 120, 142, 120);
        int[] s2 = pose(new int[]{68, 168, 168}, new int[]{172, 72, 72},  LEG_POISE_R, LEG_POISE_L, 100, 100, 98,  120);
        int[] s3 = pose(new int[]{108, 152, 168}, new int[]{132, 88, 72}, LEG_READY_R, LEG_READY_L, 120, 100, 120, 112);
        int[] s4 = pose(new int[]{64, 194, 154}, new int[]{176, 46, 86},  LEG_BOOT_R, LEG_BOOT_L, 104, 104, 146, 126);
        int[] s5 = pose(new int[]{120, 160, 120}, new int[]{120, 80, 120}, LEG_BOOT_R, LEG_BOOT_L, 116, 116, 120, 120);
        return new Stage[] {
                new Stage(s1, 440, 620, "POP_LOCK1"),
                new Stage(s2, 440, 620, "POP_LOCK2"),
                new Stage(s3, 400, 580, "POP_LOCK3"),
                new Stage(s4, 440, 620, "POP_LOCK4"),
                new Stage(s5, 420, 520, "POP_RESET"),
                homeStage(440, 460, "POP_HOME")
        };
    }

    // 13. CHECK_MY_HANDS: Lifelike self-awareness inspecting right hand, wrist twist, then left hand!
    private static Stage[] buildCheckMyHands() {
        int[] s1 = pose(new int[]{66, 186, 166}, ARM_HOME_L, LEG_POISE_R, LEG_POISE_L, 100, 120, 134, 126);
        int[] s2 = pose(new int[]{64, 178, 160}, ARM_HOME_L, LEG_POISE_R, LEG_POISE_L, 122, 120, 130, 122);
        int[] s3 = pose(ARM_HOME_R, new int[]{174, 54, 74},  LEG_POISE_R, LEG_POISE_L, 120, 100, 106, 126);
        int[] s4 = pose(new int[]{74, 184, 158}, new int[]{166, 56, 82}, LEG_BOOT_R, LEG_BOOT_L, 110, 122, 120, 122);
        int[] s5 = pose(new int[]{88, 192, 142}, new int[]{152, 48, 98}, LEG_BOOT_R, LEG_BOOT_L, 118, 118, 120, 116);
        return new Stage[] {
                new Stage(s1, 520, 680, "HANDS_LOOK_R"),
                new Stage(s2, 440, 600, "HANDS_TWIST_R"),
                new Stage(s3, 560, 720, "HANDS_LOOK_L"),
                new Stage(s4, 520, 640, "HANDS_BOTH"),
                new Stage(s5, 440, 480, "HANDS_NOD"),
                homeStage(460, 480, "HANDS_HOME")
        };
    }

    // 14. PLAYFUL_SHRUG: Expressive human "hmm, what next?" double-arm shrug & curious glances
    private static Stage[] buildPlayfulShrug() {
        int[] shrugR = {92, 166, 156};
        int[] shrugL = {148, 74, 84};
        int[] s1 = pose(shrugR, shrugL, LEG_READY_R, LEG_READY_L, 104, 104, 120, 116);
        int[] s2 = pose(new int[]{86, 156, 152}, new int[]{154, 84, 88}, rollLeg(LEG_POISE_R, +2), rollLeg(LEG_POISE_L, +2), 100, 100, 138, 114);
        int[] s3 = pose(new int[]{86, 156, 152}, new int[]{154, 84, 88}, rollLeg(LEG_POISE_R, -2), rollLeg(LEG_POISE_L, -2), 100, 100, 102, 114);
        int[] s4 = pose(new int[]{106, 186, 136}, new int[]{134, 54, 104}, LEG_BOOT_R, LEG_BOOT_L, 116, 116, 120, 122);
        return new Stage[] {
                new Stage(s1, 460, 580, "SHRUG_UP"),
                new Stage(s2, 460, 620, "SHRUG_LOOK_R"),
                new Stage(s3, 540, 620, "SHRUG_LOOK_L"),
                new Stage(s4, 460, 500, "SHRUG_DROP"),
                homeStage(460, 480, "SHRUG_HOME")
        };
    }

    // 15. VICTORY_DOUBLE_FLEX: Proud strongman double-bicep flex & celebratory double pump!
    private static Stage[] buildVictoryDoubleFlex() {
        int[] s1 = pose(new int[]{86, 146, 126}, new int[]{154, 94, 114}, LEG_POISE_R, LEG_POISE_L, 112, 112, 120, 115);
        int[] s2 = pose(new int[]{82, 140, 174}, new int[]{158, 100, 66}, LEG_STRETCH_R, LEG_STRETCH_L, 100, 100, 120, 110);
        int[] s3 = pose(new int[]{74, 148, 166}, new int[]{166, 92, 74},  rollLeg(LEG_STRETCH_R, +2), rollLeg(LEG_STRETCH_L, +2), 104, 104, 134, 111);
        int[] s4 = pose(new int[]{82, 140, 176}, new int[]{158, 100, 64}, rollLeg(LEG_STRETCH_R, -2), rollLeg(LEG_STRETCH_L, -2), 100, 100, 106, 110);
        int[] s5 = pose(new int[]{46, 152, 130}, new int[]{194, 88, 110}, LEG_STRETCH_R, LEG_STRETCH_L, 104, 104, 120, 109);
        return new Stage[] {
                new Stage(s1, 480, 520, "FLEX_WIDE"),
                new Stage(s2, 480, 740, "FLEX_CURL1"),
                new Stage(s3, 440, 560, "FLEX_SHOW_R"),
                new Stage(s4, 480, 620, "FLEX_SHOW_L"),
                new Stage(s5, 500, 620, "FLEX_VICTORY"),
                homeStage(540, 560, "FLEX_HOME")
        };
    }

    // 16. BALLET_GRACE: Elegant knee plie with curved overhead arm & graceful opposite mirror
    private static Stage[] buildBalletGrace() {
        int[] s1 = pose(new int[]{44, 158, 156}, new int[]{126, 86, 114}, LEG_READY_R, LEG_READY_L, 106, 118, 104, 114);
        int[] s2 = pose(new int[]{40, 152, 160}, new int[]{120, 96, 118}, rollLeg(LEG_POISE_R, -2), rollLeg(LEG_POISE_L, -2), 104, 120, 100, 111);
        int[] s3 = pose(new int[]{114, 154, 126}, new int[]{196, 82, 84}, LEG_READY_R, LEG_READY_L, 118, 106, 136, 114);
        int[] s4 = pose(new int[]{120, 144, 122}, new int[]{200, 88, 80}, rollLeg(LEG_POISE_R, +2), rollLeg(LEG_POISE_L, +2), 120, 104, 140, 111);
        int[] s5 = pose(new int[]{82, 166, 138}, new int[]{158, 74, 102}, LEG_STRETCH_R, LEG_STRETCH_L, 112, 112, 120, 114);
        return new Stage[] {
                new Stage(s1, 600, 720, "BALLET_PLIE_R"),
                new Stage(s2, 540, 680, "BALLET_RISE_R"),
                new Stage(s3, 680, 720, "BALLET_PLIE_L"),
                new Stage(s4, 540, 680, "BALLET_RISE_L"),
                new Stage(s5, 560, 600, "BALLET_FINISH"),
                homeStage(520, 540, "BALLET_HOME")
        };
    }

    // 17. CHEERLEADER_HYPE: Upbeat alternating high-V / low-V pom-pom pumps & knee dips!
    private static Stage[] buildCheerleaderHype() {
        int[] s1 = pose(new int[]{42, 152, 122}, new int[]{198, 88, 118}, LEG_STRETCH_R, LEG_STRETCH_L, 102, 102, 120, 110);
        int[] s2 = pose(new int[]{94, 178, 144}, new int[]{146, 62, 96},  LEG_READY_R, LEG_READY_L, 118, 118, 120, 122);
        int[] s3 = pose(new int[]{42, 156, 124}, new int[]{134, 62, 106}, rollLeg(LEG_BOOT_R, +2), rollLeg(LEG_BOOT_L, +2), 102, 118, 134, 112);
        int[] s4 = pose(new int[]{106, 178, 134}, new int[]{198, 84, 116}, rollLeg(LEG_BOOT_R, -2), rollLeg(LEG_BOOT_L, -2), 118, 102, 106, 112);
        int[] s5 = pose(new int[]{40, 148, 120}, new int[]{200, 92, 120}, LEG_STRETCH_R, LEG_STRETCH_L, 102, 102, 120, 109);
        return new Stage[] {
                new Stage(s1, 500, 540, "CHEER_HIGH_V"),
                new Stage(s2, 420, 440, "CHEER_DIP"),
                new Stage(s3, 440, 480, "CHEER_PUMP_R"),
                new Stage(s4, 480, 520, "CHEER_PUMP_L"),
                new Stage(s5, 480, 620, "CHEER_FINALE"),
                homeStage(540, 560, "CHEER_HOME")
        };
    }

    // 18. CURIOUS_EAVESDROP: Comical "wait, did I hear something?" cupped-ear listen left & right
    private static Stage[] buildCuriousEavesdrop() {
        int[] s1 = pose(new int[]{52, 178, 174}, new int[]{126, 44, 112}, rollLeg(LEG_BOW_PRE_R, -2), rollLeg(LEG_BOW_PRE_L, -2), 104, 118, 96, 118);
        int[] s2 = pose(new int[]{50, 176, 176}, new int[]{126, 44, 112}, rollLeg(LEG_BOW_PRE_R, -3), rollLeg(LEG_BOW_PRE_L, -3), 102, 118, 90, 116);
        int[] s3 = pose(new int[]{114, 196, 128}, new int[]{188, 62, 66}, rollLeg(LEG_BOW_PRE_R, +2), rollLeg(LEG_BOW_PRE_L, +2), 118, 104, 144, 118);
        int[] s4 = pose(new int[]{114, 196, 128}, new int[]{190, 64, 64}, rollLeg(LEG_BOW_PRE_R, +3), rollLeg(LEG_BOW_PRE_L, +3), 118, 102, 150, 116);
        int[] s5 = pose(new int[]{98, 190, 138}, new int[]{142, 50, 102}, LEG_BOOT_R, LEG_BOOT_L, 116, 116, 120, 118);
        return new Stage[] {
                new Stage(s1, 560, 680, "EAR_LISTEN_L1"),
                new Stage(s2, 420, 680, "EAR_LISTEN_L2"),
                new Stage(s3, 660, 680, "EAR_LISTEN_R1"),
                new Stage(s4, 420, 680, "EAR_LISTEN_R2"),
                new Stage(s5, 520, 540, "EAR_RELIEF"),
                homeStage(460, 480, "EAR_HOME")
        };
    }

    // 19. AIR_GUITAR_RIFF: Rock-star angled air-guitar strumming solo + power chord finish!
    private static Stage[] buildAirGuitarRiff() {
        int[] fretL = {174, 72, 92};
        int[] s1 = pose(new int[]{84, 190, 156}, fretL, LEG_READY_R, LEG_READY_L, 104, 106, 106, 120);
        int[] s2 = pose(new int[]{108, 196, 136}, fretL, rollLeg(LEG_READY_R, +2), rollLeg(LEG_READY_L, +2), 120, 106, 114, 126);
        int[] s3 = pose(new int[]{78, 188, 160}, new int[]{180, 76, 86}, rollLeg(LEG_READY_R, -2), rollLeg(LEG_READY_L, -2), 102, 102, 102, 116);
        int[] s4 = pose(new int[]{108, 196, 136}, fretL, rollLeg(LEG_READY_R, +2), rollLeg(LEG_READY_L, +2), 120, 106, 116, 126);
        int[] s5 = pose(new int[]{46, 154, 124}, new int[]{188, 82, 96}, LEG_STRETCH_R, LEG_STRETCH_L, 102, 102, 120, 109);
        return new Stage[] {
                new Stage(s1, 500, 520, "GTR_HOLD"),
                new Stage(s2, 320, 340, "GTR_STRUM1"),
                new Stage(s3, 320, 340, "GTR_STRUM2"),
                new Stage(s4, 320, 340, "GTR_STRUM3"),
                new Stage(s5, 480, 680, "GTR_POWER_CHORD"),
                homeStage(540, 560, "GTR_HOME")
        };
    }

    // 20. ROYAL_SALUTE: Crisp ceremonial salute at tall attention + warm welcoming open arms!
    private static Stage[] buildRoyalSalute() {
        int[] s1 = pose(new int[]{48, 174, 174}, ARM_HOME_L, LEG_STRETCH_R, LEG_STRETCH_L, 104, 120, 120, 114);
        int[] s2 = pose(new int[]{48, 174, 174}, ARM_HOME_L, LEG_STRETCH_R, LEG_STRETCH_L, 104, 120, 120, 122);
        int[] s3 = pose(new int[]{48, 174, 174}, ARM_HOME_L, LEG_STRETCH_R, LEG_STRETCH_L, 104, 120, 120, 114);
        int[] s4 = pose(new int[]{74, 154, 116}, new int[]{166, 86, 124}, LEG_POISE_R, LEG_POISE_L, 108, 108, 120, 116);
        return new Stage[] {
                new Stage(s1, 540, 680, "SALUTE_UP"),
                new Stage(s2, 360, 440, "SALUTE_NOD"),
                new Stage(s3, 360, 480, "SALUTE_HOLD"),
                new Stage(s4, 540, 740, "SALUTE_WELCOME"),
                homeStage(500, 520, "SALUTE_HOME")
        };
    }
}
