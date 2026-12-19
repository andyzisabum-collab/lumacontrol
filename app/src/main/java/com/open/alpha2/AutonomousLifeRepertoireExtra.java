package com.open.alpha2;

import com.open.alpha2.AutonomousLifeChoreographer.Stage;
import static com.open.alpha2.AutonomousLifeRepertoire.LEG_BOW_LOW_L;
import static com.open.alpha2.AutonomousLifeRepertoire.LEG_BOW_LOW_R;
import static com.open.alpha2.AutonomousLifeRepertoire.LEG_BOW_PRE_L;
import static com.open.alpha2.AutonomousLifeRepertoire.LEG_BOW_PRE_R;
import static com.open.alpha2.AutonomousLifeRepertoire.LEG_POISE_L;
import static com.open.alpha2.AutonomousLifeRepertoire.LEG_POISE_R;
import static com.open.alpha2.AutonomousLifeRepertoire.LEG_READY_L;
import static com.open.alpha2.AutonomousLifeRepertoire.LEG_READY_R;
import static com.open.alpha2.AutonomousLifeRepertoire.LEG_STRETCH_L;
import static com.open.alpha2.AutonomousLifeRepertoire.LEG_STRETCH_R;
import static com.open.alpha2.AutonomousLifeRepertoire.homeStage;
import static com.open.alpha2.AutonomousLifeRepertoire.pose;
import static com.open.alpha2.AutonomousLifeRepertoire.rollLeg;
import static com.open.alpha2.AutonomousLifeRepertoire.toArray;

import java.util.ArrayList;
import java.util.List;

/**
 * Acts 21..40 of Alpha2's Autonomous Life repertoire — 20 creative, physically distinct,
 * entertaining ~15-second performances using the same 3D-URDF-verified flat-sole leg templates
 * and safe servo velocity envelopes as {@link AutonomousLifeRepertoire}.
 */
final class AutonomousLifeRepertoireExtra {

    private AutonomousLifeRepertoireExtra() {}

    // 21. DJ_SCRATCH_DROP — Headphone cue, vinyl baby-scratches, fader build, bass drop hype!
    static Stage[] buildDjScratchDrop() {
        List<Stage> s = new ArrayList<>();
        // Left hand holds headphone cup to ear; Right hand hovers over turntable platter
        int[] cueA   = pose(new int[]{96, 178, 148}, new int[]{182, 74, 68},  rollLeg(LEG_READY_R, -2), rollLeg(LEG_READY_L, -2), 116, 106, 124, 118);
        int[] scrFwd = pose(new int[]{76, 176, 162}, new int[]{182, 74, 68},  rollLeg(LEG_READY_R, -2), rollLeg(LEG_READY_L, -2), 108, 106, 118, 120);
        int[] scrBak = pose(new int[]{108, 178, 138}, new int[]{182, 74, 68}, rollLeg(LEG_READY_R, +2), rollLeg(LEG_READY_L, +2), 120, 106, 128, 122);
        // Both hands scratching alternating decks
        int[] dualA  = pose(new int[]{78, 176, 158}, new int[]{142, 62, 102}, rollLeg(LEG_READY_R, -2), rollLeg(LEG_READY_L, -2), 108, 118, 110, 120);
        int[] dualB  = pose(new int[]{104, 178, 140}, new int[]{168, 66, 82}, rollLeg(LEG_READY_R, +2), rollLeg(LEG_READY_L, +2), 118, 108, 130, 120);
        // One-hand mixer filter sweep build-up!
        int[] build  = pose(new int[]{46, 162, 128}, new int[]{144, 62, 98},  LEG_STRETCH_R, LEG_STRETCH_L, 102, 116, 116, 110);
        // BASS DROP hands-up roof bounce!
        int[] dropHi = pose(new int[]{42, 150, 122}, new int[]{198, 90, 118}, rollLeg(LEG_STRETCH_R, +2), rollLeg(LEG_STRETCH_L, +2), 104, 104, 120, 109);
        int[] dropLo = pose(new int[]{68, 160, 136}, new int[]{172, 80, 104}, rollLeg(LEG_READY_R, -2), rollLeg(LEG_READY_L, -2), 112, 112, 120, 118);

        s.add(new Stage(cueA,   620, 860,  "DJ_CUE"));
        s.add(new Stage(scrFwd, 380, 440,  "DJ_SCR1"));
        s.add(new Stage(scrBak, 380, 440,  "DJ_SCR2"));
        s.add(new Stage(scrFwd, 380, 440,  "DJ_SCR3"));
        s.add(new Stage(scrBak, 380, 480,  "DJ_SCR4"));
        s.add(new Stage(dualA,  440, 500,  "DJ_DUAL1"));
        s.add(new Stage(dualB,  420, 500,  "DJ_DUAL2"));
        s.add(new Stage(dualA,  420, 500,  "DJ_DUAL3"));
        s.add(new Stage(dualB,  420, 560,  "DJ_DUAL4"));
        s.add(new Stage(build,  640, 1260, "DJ_BUILDUP"));
        s.add(new Stage(dropHi, 460, 620,  "DJ_DROP1"));
        s.add(new Stage(dropLo, 420, 520,  "DJ_DROP2"));
        s.add(new Stage(dropHi, 420, 620,  "DJ_DROP3"));
        s.add(new Stage(dropLo, 420, 520,  "DJ_DROP4"));
        s.add(new Stage(dropHi, 460, 1080, "DJ_DROP_HOLD"));
        s.add(homeStage(680, 920, "DJ_HOME"));
        return toArray(s);
    }

    // 22. PIANO_VIRTUOSO — Expressive keyboard arpeggios, sweeping glissando & grand final chord
    static Stage[] buildPianoVirtuoso() {
        List<Stage> s = new ArrayList<>();
        // Hands poised symmetrically over invisible grand piano keys
        int[] poise   = pose(new int[]{88, 178, 146}, new int[]{152, 62, 94},  LEG_POISE_R, LEG_POISE_L, 114, 114, 120, 122);
        int[] runLo   = pose(new int[]{94, 184, 142}, new int[]{148, 86, 104}, rollLeg(LEG_POISE_R, -2), rollLeg(LEG_POISE_L, -2), 116, 104, 138, 122);
        int[] runMid  = pose(new int[]{84, 174, 152}, new int[]{156, 66, 88},  LEG_READY_R, LEG_READY_L, 112, 112, 120, 120);
        int[] runHi   = pose(new int[]{92, 154, 136}, new int[]{146, 56, 98},  rollLeg(LEG_POISE_R, +2), rollLeg(LEG_POISE_L, +2), 104, 116, 102, 122);
        // Sweeping passionate glissando up the keys!
        int[] glissL  = pose(new int[]{92, 184, 142}, new int[]{152, 88, 102}, rollLeg(LEG_READY_R, -2), rollLeg(LEG_READY_L, -2), 118, 102, 144, 120);
        int[] glissR  = pose(new int[]{84, 148, 128}, new int[]{158, 56, 84},  rollLeg(LEG_STRETCH_R, +2), rollLeg(LEG_STRETCH_L, +2), 102, 116, 98, 116);
        // Dramatic flourish lift & final crashing chord!
        int[] liftHi  = pose(new int[]{56, 168, 142}, new int[]{184, 72, 98},  LEG_STRETCH_R, LEG_STRETCH_L, 106, 106, 120, 112);
        int[] chord   = pose(new int[]{102, 164, 136}, new int[]{138, 76, 104}, LEG_READY_R, LEG_READY_L, 116, 116, 120, 124);

        s.add(new Stage(poise,  680, 1040, "PNO_POISE"));
        s.add(new Stage(runLo,  520, 740,  "PNO_RUN_LO"));
        s.add(new Stage(runMid, 480, 680,  "PNO_RUN_MID"));
        s.add(new Stage(runHi,  520, 740,  "PNO_RUN_HI"));
        s.add(new Stage(runMid, 480, 680,  "PNO_RUN_RET"));
        s.add(new Stage(glissL, 580, 820,  "PNO_GLISS_L"));
        s.add(new Stage(glissR, 760, 1020, "PNO_GLISS_R"));
        s.add(new Stage(runLo,  640, 760,  "PNO_ARP_LO"));
        s.add(new Stage(runHi,  640, 780,  "PNO_ARP_HI"));
        s.add(new Stage(liftHi, 580, 1040, "PNO_CLIMAX_LIFT"));
        s.add(new Stage(chord,  460, 1420, "PNO_FINAL_CHORD"));
        s.add(new Stage(liftHi, 680, 1020, "PNO_BOW_RISE"));
        s.add(homeStage(720, 960, "PNO_HOME"));
        return toArray(s);
    }

    // 23. VIOLIN_SOLO — Chin tucked, sweeping passionate bow strokes & romantic vibrato hold
    static Stage[] buildViolinSolo() {
        List<Stage> s = new ArrayList<>();
        // Left arm raised cradling violin neck toward chin; Right arm draws bow across strings
        int[] bowFrog = pose(new int[]{70, 178, 166}, new int[]{162, 68, 86},  rollLeg(LEG_STRETCH_R, -2), rollLeg(LEG_STRETCH_L, -2), 114, 106, 134, 118);
        int[] bowTip  = pose(new int[]{82, 144, 128}, new int[]{162, 68, 86},  rollLeg(LEG_POISE_R, +2), rollLeg(LEG_POISE_L, +2), 102, 106, 126, 115);
        int[] bowHiF  = pose(new int[]{60, 172, 164}, new int[]{172, 74, 82},  rollLeg(LEG_STRETCH_R, -2), rollLeg(LEG_STRETCH_L, -2), 110, 104, 136, 112);
        int[] bowHiT  = pose(new int[]{72, 142, 124}, new int[]{172, 74, 82},  rollLeg(LEG_STRETCH_R, +2), rollLeg(LEG_STRETCH_L, +2), 100, 104, 122, 110);
        // Quick lively bow bounces
        int[] bowMid  = pose(new int[]{74, 158, 144}, new int[]{166, 70, 84},  LEG_POISE_R, LEG_POISE_L, 108, 106, 130, 116);
        // Grand soaring finale stroke!
        int[] soar    = pose(new int[]{46, 146, 122}, new int[]{176, 76, 84},  LEG_STRETCH_R, LEG_STRETCH_L, 100, 104, 126, 109);

        s.add(new Stage(bowFrog, 760, 1060, "VLN_READY"));
        s.add(new Stage(bowTip,  760, 1160, "VLN_DRAW1"));
        s.add(new Stage(bowFrog, 720, 1120, "VLN_PUSH1"));
        s.add(new Stage(bowTip,  740, 1160, "VLN_DRAW2"));
        s.add(new Stage(bowMid,  460, 620,  "VLN_SPIC1"));
        s.add(new Stage(bowFrog, 460, 620,  "VLN_SPIC2"));
        s.add(new Stage(bowMid,  460, 620,  "VLN_SPIC3"));
        s.add(new Stage(bowHiF,  660, 1060, "VLN_HIGH_F"));
        s.add(new Stage(bowHiT,  780, 1220, "VLN_HIGH_T"));
        s.add(new Stage(bowHiF,  680, 960,  "VLN_HIGH_F2"));
        s.add(new Stage(soar,    740, 1780, "VLN_FINALE"));
        s.add(homeStage(780, 1040, "VLN_HOME"));
        return toArray(s);
    }

    // 24. MARACAS_FIESTA — Shaking salsa maracas high, low & side-to-side, finishing with OLE!
    static Stage[] buildMaracasFiesta() {
        List<Stage> s = new ArrayList<>();
        int[] shR1 = pose(new int[]{68, 158, 156}, new int[]{152, 72, 92},  rollLeg(LEG_READY_R, +3), rollLeg(LEG_READY_L, +3), 106, 114, 108, 114);
        int[] shL1 = pose(new int[]{88, 168, 148}, new int[]{172, 82, 84},  rollLeg(LEG_READY_R, -3), rollLeg(LEG_READY_L, -3), 114, 106, 132, 114);
        int[] hiA  = pose(new int[]{46, 154, 142}, new int[]{194, 86, 98},  rollLeg(LEG_STRETCH_R, +2), rollLeg(LEG_STRETCH_L, +2), 102, 102, 114, 110);
        int[] hiB  = pose(new int[]{64, 164, 158}, new int[]{176, 76, 82},  rollLeg(LEG_STRETCH_R, -2), rollLeg(LEG_STRETCH_L, -2), 108, 108, 126, 112);
        int[] loR  = pose(new int[]{104, 166, 146}, new int[]{136, 72, 96}, rollLeg(LEG_READY_R, +3), rollLeg(LEG_READY_L, +3), 116, 112, 102, 120);
        int[] loL  = pose(new int[]{104, 168, 144}, new int[]{142, 74, 92}, rollLeg(LEG_READY_R, -3), rollLeg(LEG_READY_L, -3), 112, 116, 138, 120);
        int[] ole  = pose(new int[]{40, 148, 122}, new int[]{200, 92, 118}, LEG_STRETCH_R, LEG_STRETCH_L, 100, 100, 120, 108);

        s.add(new Stage(shR1, 480, 560, "MRC_R1"));
        s.add(new Stage(shL1, 460, 560, "MRC_L1"));
        s.add(new Stage(shR1, 440, 540, "MRC_R2"));
        s.add(new Stage(shL1, 440, 540, "MRC_L2"));
        s.add(new Stage(hiA,  500, 580, "MRC_HI_A1"));
        s.add(new Stage(hiB,  420, 520, "MRC_HI_B1"));
        s.add(new Stage(hiA,  420, 520, "MRC_HI_A2"));
        s.add(new Stage(hiB,  420, 520, "MRC_HI_B2"));
        s.add(new Stage(loR,  540, 620, "MRC_LO_R"));
        s.add(new Stage(loL,  500, 620, "MRC_LO_L"));
        s.add(new Stage(shR1, 480, 560, "MRC_SW_R"));
        s.add(new Stage(shL1, 460, 560, "MRC_SW_L"));
        s.add(new Stage(hiA,  480, 600, "MRC_CLIMB"));
        s.add(new Stage(ole,  520, 1520, "MRC_OLE"));
        s.add(homeStage(700, 900, "MRC_HOME"));
        return toArray(s);
    }

    // 25. BASEBALL_HOMERUN — Batting stance, loaded swing, grand-slam crack & sky watch!
    static Stage[] buildBaseballHomerun() {
        List<Stage> s = new ArrayList<>();
        // Both hands gripping bat up over right shoulder; eyes locked on pitcher
        int[] stance  = pose(new int[]{64, 162, 168}, new int[]{162, 54, 88},  rollLeg(LEG_READY_R, +2), rollLeg(LEG_READY_L, +2), 108, 118, 106, 115);
        int[] pract   = pose(new int[]{88, 180, 140}, new int[]{152, 62, 92},  rollLeg(LEG_READY_R, -1), rollLeg(LEG_READY_L, -1), 116, 112, 120, 116);
        // Deep loaded coil back right
        int[] load    = pose(new int[]{56, 154, 168}, new int[]{166, 52, 82},  rollLeg(LEG_POISE_R, +3), rollLeg(LEG_POISE_L, +3), 104, 120, 100, 115);
        // Huge follow-through swinging across to the left!
        int[] follow  = pose(new int[]{82, 186, 134}, new int[]{190, 88, 108}, rollLeg(LEG_STRETCH_R, -3), rollLeg(LEG_STRETCH_L, -3), 118, 102, 144, 110);
        // Watching the ball soar out of the park!
        int[] watch   = pose(new int[]{94, 178, 142}, new int[]{196, 86, 116}, LEG_STRETCH_R, LEG_STRETCH_L, 116, 102, 146, 108);
        // Championship fist-pump & trot
        int[] pump1   = pose(new int[]{46, 158, 166}, new int[]{132, 62, 86},  rollLeg(LEG_STRETCH_R, +2), rollLeg(LEG_STRETCH_L, +2), 102, 116, 120, 110);
        int[] pump2   = pose(new int[]{42, 148, 124}, new int[]{198, 92, 116}, LEG_STRETCH_R, LEG_STRETCH_L, 102, 102, 120, 109);

        s.add(new Stage(stance, 680, 1280, "BB_STANCE"));
        s.add(new Stage(pract,  480, 740,  "BB_PRACT_SW"));
        s.add(new Stage(stance, 560, 1160, "BB_WAIT_PITCH"));
        s.add(new Stage(load,   620, 1280, "BB_LOAD"));
        s.add(new Stage(follow, 440, 1380, "BB_CRACK_SWING"));
        s.add(new Stage(watch,  680, 2240, "BB_SKY_WATCH"));
        s.add(new Stage(pump1,  560, 1140, "BB_FIST_PUMP"));
        s.add(new Stage(pump2,  560, 1480, "BB_GRAND_SLAM"));
        s.add(homeStage(720, 1080, "BB_HOME"));
        return toArray(s);
    }

    // 26. FENCING_DUEL — En garde, swift parry-riposte, athletic lunge & blade salute!
    static Stage[] buildFencingDuel() {
        List<Stage> s = new ArrayList<>();
        // Classic fencing salute: foil raised vertical before nose
        int[] salute = pose(new int[]{56, 174, 162}, new int[]{132, 66, 86},  LEG_STRETCH_R, LEG_STRETCH_L, 104, 116, 120, 112);
        // En garde: right foil forward, left hand gracefully curved high behind
        int[] garde  = pose(new int[]{76, 174, 152}, new int[]{182, 86, 78},  rollLeg(LEG_READY_R, -2), rollLeg(LEG_READY_L, -2), 112, 104, 114, 116);
        // Parry high-outside & low-inside
        int[] parry1 = pose(new int[]{54, 148, 136}, new int[]{186, 88, 76},  rollLeg(LEG_READY_R, +2), rollLeg(LEG_READY_L, +2), 102, 104, 106, 114);
        int[] parry2 = pose(new int[]{94, 178, 154}, new int[]{180, 86, 78},  rollLeg(LEG_READY_R, -2), rollLeg(LEG_READY_L, -2), 116, 104, 128, 118);
        // Full athletic lunge forward!
        int[] lunge  = pose(new int[]{68, 182, 122}, new int[]{154, 96, 118}, LEG_BOW_PRE_R, LEG_BOW_PRE_L, 108, 102, 112, 124);
        // Touche victory!
        int[] touche = pose(new int[]{44, 156, 126}, new int[]{142, 64, 86},  LEG_STRETCH_R, LEG_STRETCH_L, 102, 112, 120, 110);

        s.add(new Stage(salute, 640, 1240, "FNC_SALUTE"));
        s.add(new Stage(garde,  620, 1220, "FNC_ENGARDE1"));
        s.add(new Stage(parry1, 460, 740,  "FNC_PARRY_HI"));
        s.add(new Stage(lunge,  520, 1040, "FNC_LUNGE1"));
        s.add(new Stage(garde,  560, 880,  "FNC_RECOVER1"));
        s.add(new Stage(parry2, 460, 740,  "FNC_PARRY_LO"));
        s.add(new Stage(parry1, 440, 680,  "FNC_RIPOSTE"));
        s.add(new Stage(lunge,  520, 1220, "FNC_LUNGE2"));
        s.add(new Stage(salute, 620, 1120, "FNC_SALUTE2"));
        s.add(new Stage(touche, 580, 1480, "FNC_TOUCHE"));
        s.add(homeStage(720, 1020, "FNC_HOME"));
        return toArray(s);
    }

    // 27. MAGICIAN_TRICK — Abracadabra swirls, invisible hat pull, surprise rabbit & TA-DA!
    static Stage[] buildMagicianTrick() {
        List<Stage> s = new ArrayList<>();
        // Mysterious flourish greeting
        int[] myst   = pose(new int[]{74, 156, 134}, new int[]{166, 84, 106}, LEG_STRETCH_R, LEG_STRETCH_L, 104, 104, 120, 113);
        // Holding invisible top hat in L hand, swirling wand in R hand above it
        int[] swirlA = pose(new int[]{56, 164, 142}, new int[]{152, 62, 92},  rollLeg(LEG_POISE_R, -2), rollLeg(LEG_POISE_L, -2), 104, 116, 128, 120);
        int[] swirlB = pose(new int[]{68, 184, 152}, new int[]{152, 62, 92},  rollLeg(LEG_POISE_R, +2), rollLeg(LEG_POISE_L, +2), 116, 116, 112, 122);
        // Tap-tap-tap on the hat rim!
        int[] tap    = pose(new int[]{94, 182, 154}, new int[]{152, 62, 92},  LEG_BOW_PRE_R, LEG_BOW_PRE_L, 118, 116, 120, 128);
        // Reaching down deep into the hat
        int[] reach  = pose(new int[]{98, 184, 138}, new int[]{150, 62, 92},  LEG_BOW_PRE_R, LEG_BOW_PRE_L, 120, 116, 120, 132);
        // Pulling invisible rabbit sky-high!
        int[] pullHi = pose(new int[]{42, 156, 124}, new int[]{148, 60, 96},  LEG_STRETCH_R, LEG_STRETCH_L, 102, 114, 114, 109);
        // Grand magician TA-DA!
        int[] tada   = pose(new int[]{44, 144, 122}, new int[]{196, 96, 118}, LEG_STRETCH_R, LEG_STRETCH_L, 100, 100, 120, 110);
        int[] bow    = pose(new int[]{88, 184, 166}, new int[]{152, 84, 106}, LEG_BOW_PRE_R, LEG_BOW_PRE_L, 114, 104, 120, 128);

        s.add(new Stage(myst,   680, 1120, "MAG_INTRO"));
        s.add(new Stage(swirlA, 560, 760,  "MAG_SWIRL1"));
        s.add(new Stage(swirlB, 480, 760,  "MAG_SWIRL2"));
        s.add(new Stage(swirlA, 480, 760,  "MAG_SWIRL3"));
        s.add(new Stage(tap,    500, 760,  "MAG_TAP1"));
        s.add(new Stage(swirlB, 420, 620,  "MAG_TAP_UP"));
        s.add(new Stage(tap,    420, 720,  "MAG_TAP2"));
        s.add(new Stage(reach,  560, 1180, "MAG_REACH_IN"));
        s.add(new Stage(pullHi, 580, 1460, "MAG_RABBIT"));
        s.add(new Stage(tada,   560, 1660, "MAG_TADA"));
        s.add(new Stage(bow,    680, 1340, "MAG_BOW"));
        s.add(homeStage(720, 1020, "MAG_HOME"));
        return toArray(s);
    }

    // 28. COWBOY_QUICKDRAW — Tense showdown stare, lightning dual draw, smoke blow & holster!
    static Stage[] buildCowboyQuickdraw() {
        List<Stage> s = new ArrayList<>();
        // Hands hovering tense right beside holsters
        int[] hover  = pose(new int[]{108, 178, 148}, new int[]{132, 62, 92},  LEG_READY_R, LEG_READY_L, 118, 118, 120, 119);
        int[] glareL = pose(new int[]{108, 178, 148}, new int[]{132, 62, 92},  rollLeg(LEG_READY_R, -2), rollLeg(LEG_READY_L, -2), 118, 118, 142, 119);
        int[] glareR = pose(new int[]{108, 178, 148}, new int[]{132, 62, 92},  rollLeg(LEG_READY_R, +2), rollLeg(LEG_READY_L, +2), 118, 118, 98, 119);
        // Lightning dual finger-guns fired forward!
        int[] draw   = pose(new int[]{70, 186, 122}, new int[]{170, 54, 118},  LEG_STRETCH_R, LEG_STRETCH_L, 110, 110, 120, 113);
        // Recoil snap up!
        int[] recoil = pose(new int[]{56, 182, 130}, new int[]{184, 58, 110},  LEG_POISE_R, LEG_POISE_L, 108, 108, 120, 112);
        // Cross aim right then left
        int[] aimR   = pose(new int[]{72, 152, 122}, new int[]{142, 62, 94},   rollLeg(LEG_POISE_R, +2), rollLeg(LEG_POISE_L, +2), 104, 116, 98, 114);
        int[] aimL   = pose(new int[]{98, 178, 146}, new int[]{168, 88, 118},  rollLeg(LEG_POISE_R, -2), rollLeg(LEG_POISE_L, -2), 116, 104, 142, 114);
        // Blow imaginary smoke off right barrel!
        int[] blow   = pose(new int[]{62, 186, 168}, new int[]{132, 62, 92},   LEG_STRETCH_R, LEG_STRETCH_L, 110, 118, 112, 118);
        // Tip imaginary cowboy hat!
        int[] hatTip = pose(new int[]{52, 168, 168}, new int[]{132, 62, 92},   LEG_STRETCH_R, LEG_STRETCH_L, 104, 118, 120, 112);

        s.add(new Stage(hover,  620, 1280, "CWY_STANDOFF"));
        s.add(new Stage(glareL, 660, 1160, "CWY_GLARE_L"));
        s.add(new Stage(glareR, 740, 1160, "CWY_GLARE_R"));
        s.add(new Stage(hover,  560, 1260, "CWY_TENSE"));
        s.add(new Stage(draw,   360, 720,  "CWY_DRAW_BOOM"));
        s.add(new Stage(recoil, 360, 680,  "CWY_RECOIL"));
        s.add(new Stage(aimR,   460, 920,  "CWY_AIM_R"));
        s.add(new Stage(aimL,   560, 920,  "CWY_AIM_L"));
        s.add(new Stage(blow,   580, 1520, "CWY_BLOW_SMOKE"));
        s.add(new Stage(hatTip, 560, 1420, "CWY_HAT_TIP"));
        s.add(homeStage(720, 1060, "CWY_HOME"));
        return toArray(s);
    }

    // 29. TENNIS_RALLY — Ready bounce, forehand, backhand, high serve toss & overhead smash!
    static Stage[] buildTennisRally() {
        List<Stage> s = new ArrayList<>();
        int[] ready   = pose(new int[]{88, 180, 154}, new int[]{152, 60, 86},  LEG_READY_R, LEG_READY_L, 114, 114, 120, 118);
        int[] fhCoil  = pose(new int[]{94, 146, 134}, new int[]{148, 62, 92},  rollLeg(LEG_READY_R, +2), rollLeg(LEG_READY_L, +2), 104, 116, 100, 116);
        int[] fhHit   = pose(new int[]{68, 184, 138}, new int[]{156, 62, 90},  rollLeg(LEG_POISE_R, -2), rollLeg(LEG_POISE_L, -2), 118, 114, 132, 113);
        int[] bhCoil  = pose(new int[]{92, 186, 156}, new int[]{148, 86, 102}, rollLeg(LEG_READY_R, -2), rollLeg(LEG_READY_L, -2), 118, 104, 140, 116);
        int[] bhHit   = pose(new int[]{74, 144, 124}, new int[]{162, 58, 92},  rollLeg(LEG_POISE_R, +2), rollLeg(LEG_POISE_L, +2), 102, 114, 108, 113);
        // Serve toss left hand sky-high, right racket coiled back!
        int[] toss    = pose(new int[]{54, 146, 168}, new int[]{198, 72, 116}, LEG_STRETCH_R, LEG_STRETCH_L, 102, 102, 118, 109);
        int[] smash   = pose(new int[]{104, 182, 132}, new int[]{140, 62, 96}, LEG_READY_R, LEG_READY_L, 118, 114, 126, 122);
        int[] ace     = pose(new int[]{46, 158, 166}, new int[]{192, 86, 112}, LEG_STRETCH_R, LEG_STRETCH_L, 102, 102, 120, 110);

        s.add(new Stage(ready,  580, 920,  "TNS_READY1"));
        s.add(new Stage(fhCoil, 520, 740,  "TNS_FH_COIL"));
        s.add(new Stage(fhHit,  440, 860,  "TNS_FOREHAND"));
        s.add(new Stage(ready,  500, 760,  "TNS_READY2"));
        s.add(new Stage(bhCoil, 520, 740,  "TNS_BH_COIL"));
        s.add(new Stage(bhHit,  440, 860,  "TNS_BACKHAND"));
        s.add(new Stage(fhCoil, 560, 700,  "TNS_FH_COIL2"));
        s.add(new Stage(fhHit,  440, 860,  "TNS_FOREHAND2"));
        s.add(new Stage(toss,   640, 1160, "TNS_SERVE_TOSS"));
        s.add(new Stage(smash,  440, 1040, "TNS_SMASH"));
        s.add(new Stage(ace,    580, 1620, "TNS_ACE"));
        s.add(homeStage(720, 1020, "TNS_HOME"));
        return toArray(s);
    }

    // 30. GOALIE_SAVES — Crouch ready, diving save R, diving save L, crossbar punch & fist pump!
    static Stage[] buildGoalieSaves() {
        List<Stage> s = new ArrayList<>();
        // Low athletic goalkeeper crouch with wide gloves ready!
        int[] crouch = pose(new int[]{94, 158, 146}, new int[]{146, 82, 94},  LEG_BOW_PRE_R, LEG_BOW_PRE_L, 108, 108, 120, 120);
        // Lunging block Right
        int[] saveR  = pose(new int[]{68, 142, 122}, new int[]{162, 66, 94},  rollLeg(LEG_READY_R, +3), rollLeg(LEG_READY_L, +3), 100, 112, 94, 115);
        // Lunging block Left
        int[] saveL  = pose(new int[]{78, 174, 146}, new int[]{172, 98, 118}, rollLeg(LEG_READY_R, -3), rollLeg(LEG_READY_L, -3), 112, 100, 146, 115);
        // Dramatic high crossbar tip-over punch!
        int[] highR  = pose(new int[]{40, 152, 120}, new int[]{166, 72, 96},  LEG_STRETCH_R, LEG_STRETCH_L, 100, 108, 106, 109);
        int[] highL  = pose(new int[]{74, 168, 144}, new int[]{200, 88, 120}, LEG_STRETCH_R, LEG_STRETCH_L, 108, 100, 134, 109);
        // Huge double save celebration!
        int[] pump   = pose(new int[]{64, 146, 172}, new int[]{176, 94, 68},  LEG_STRETCH_R, LEG_STRETCH_L, 112, 112, 120, 110);

        s.add(new Stage(crouch, 640, 1180, "GLK_READY1"));
        s.add(new Stage(saveR,  460, 1180, "GLK_SAVE_R"));
        s.add(new Stage(crouch, 540, 960,  "GLK_READY2"));
        s.add(new Stage(saveL,  460, 1180, "GLK_SAVE_L"));
        s.add(new Stage(crouch, 540, 920,  "GLK_READY3"));
        s.add(new Stage(highR,  480, 1140, "GLK_HIGH_R"));
        s.add(new Stage(highL,  560, 1140, "GLK_HIGH_L"));
        s.add(new Stage(pump,   560, 1520, "GLK_CELEB1"));
        s.add(new Stage(crouch, 580, 920,  "GLK_BRING_IT"));
        s.add(new Stage(pump,   540, 1380, "GLK_CELEB2"));
        s.add(homeStage(720, 1020, "GLK_HOME"));
        return toArray(s);
    }

    // 31. NINJA_STEALTH — Shadow crouch, lookout creep, triple shuriken throws & smoke vanish!
    static Stage[] buildNinjaStealth() {
        List<Stage> s = new ArrayList<>();
        // Low stealthy crouch, palms flat down
        int[] sneak  = pose(new int[]{106, 174, 148}, new int[]{134, 66, 92},  LEG_BOW_PRE_R, LEG_BOW_PRE_L, 114, 114, 120, 126);
        int[] peekL  = pose(new int[]{106, 174, 148}, new int[]{134, 66, 92},  rollLeg(LEG_BOW_PRE_R, -2), rollLeg(LEG_BOW_PRE_L, -2), 114, 114, 148, 124);
        int[] peekR  = pose(new int[]{106, 174, 148}, new int[]{134, 66, 92},  rollLeg(LEG_BOW_PRE_R, +2), rollLeg(LEG_BOW_PRE_L, +2), 114, 114, 92, 124);
        // Ninja shuriken throws R, L, R!
        int[] thrR1  = pose(new int[]{74, 144, 122}, new int[]{152, 62, 90},   rollLeg(LEG_READY_R, +2), rollLeg(LEG_READY_L, +2), 102, 116, 108, 115);
        int[] thrL1  = pose(new int[]{88, 178, 150}, new int[]{166, 96, 118},  rollLeg(LEG_READY_R, -2), rollLeg(LEG_READY_L, -2), 116, 102, 132, 115);
        int[] thrR2  = pose(new int[]{62, 184, 124}, new int[]{142, 64, 92},   LEG_POISE_R, LEG_POISE_L, 110, 116, 120, 114);
        // Shadow cross-arm vanish pose!
        int[] vanish = pose(new int[]{72, 186, 172}, new int[]{168, 54, 68},   LEG_BOW_LOW_R, LEG_BOW_LOW_L, 116, 116, 120, 134);
        int[] popEnd = pose(new int[]{56, 156, 142}, new int[]{184, 84, 98},   LEG_STRETCH_R, LEG_STRETCH_L, 104, 104, 120, 110);

        s.add(new Stage(sneak,  720, 1220, "NNJ_SNEAK"));
        s.add(new Stage(peekL,  640, 1180, "NNJ_PEEK_L"));
        s.add(new Stage(peekR,  720, 1180, "NNJ_PEEK_R"));
        s.add(new Stage(thrR1,  440, 760,  "NNJ_SHUR1"));
        s.add(new Stage(thrL1,  460, 760,  "NNJ_SHUR2"));
        s.add(new Stage(thrR2,  440, 880,  "NNJ_SHUR3"));
        s.add(new Stage(sneak,  620, 1040, "NNJ_DROP"));
        s.add(new Stage(vanish, 560, 1780, "NNJ_VANISH"));
        s.add(new Stage(popEnd, 540, 1280, "NNJ_APPEAR"));
        s.add(homeStage(720, 1040, "NNJ_HOME"));
        return toArray(s);
    }

    // 32. T_REX_ROAR — Tiny tucked dino arms, heavy stomping sways, chomps & skyward ROAR!
    static Stage[] buildTRexRoar() {
        List<Stage> s = new ArrayList<>();
        // Adorable tiny T-Rex arms tucked tightly up near chest!
        int[] stompL = pose(new int[]{86, 184, 178}, new int[]{154, 56, 62},  rollLeg(LEG_READY_R, -3), rollLeg(LEG_READY_L, -3), 118, 118, 134, 120);
        int[] stompR = pose(new int[]{86, 184, 178}, new int[]{154, 56, 62},  rollLeg(LEG_READY_R, +3), rollLeg(LEG_READY_L, +3), 118, 118, 106, 120);
        // Lean forward snapping head chomp!
        int[] chompL = pose(new int[]{84, 186, 178}, new int[]{156, 54, 62},  rollLeg(LEG_BOW_PRE_R, -2), rollLeg(LEG_BOW_PRE_L, -2), 118, 118, 144, 128);
        int[] chompR = pose(new int[]{84, 186, 178}, new int[]{156, 54, 62},  rollLeg(LEG_BOW_PRE_R, +2), rollLeg(LEG_BOW_PRE_L, +2), 118, 118, 96, 128);
        // Tiny ferocious claws wiggle
        int[] claw1  = pose(new int[]{74, 184, 176}, new int[]{166, 56, 64},  LEG_STRETCH_R, LEG_STRETCH_L, 116, 116, 120, 114);
        // HUGE skyward T-Rex ROAR!
        int[] roar   = pose(new int[]{68, 178, 174}, new int[]{172, 62, 66},  LEG_STRETCH_R, LEG_STRETCH_L, 112, 112, 120, 108);

        s.add(new Stage(stompL, 680, 1160, "TRX_STOMP1"));
        s.add(new Stage(stompR, 680, 1160, "TRX_STOMP2"));
        s.add(new Stage(stompL, 640, 1040, "TRX_STOMP3"));
        s.add(new Stage(chompL, 520, 920,  "TRX_CHOMP_L"));
        s.add(new Stage(chompR, 580, 920,  "TRX_CHOMP_R"));
        s.add(new Stage(claw1,  520, 940,  "TRX_CLAW_UP"));
        s.add(new Stage(roar,   560, 2120, "TRX_ROAR1"));
        s.add(new Stage(stompL, 600, 980,  "TRX_STOMP4"));
        s.add(new Stage(stompR, 600, 980,  "TRX_STOMP5"));
        s.add(new Stage(roar,   540, 1680, "TRX_ROAR2"));
        s.add(homeStage(720, 1020, "TRX_HOME"));
        return toArray(s);
    }

    // 33. WEIGHTLIFT_PR — Chalk hands, grip bar, clean to chest, shaky overhead PR, bar drop!
    static Stage[] buildWeightliftPr() {
        List<Stage> s = new ArrayList<>();
        // Rubbing chalk on both palms
        int[] chalkA = pose(new int[]{84, 186, 162}, new int[]{156, 54, 78},  LEG_POISE_R, LEG_POISE_L, 116, 116, 120, 122);
        int[] chalkB = pose(new int[]{76, 182, 158}, new int[]{164, 58, 82},  LEG_POISE_R, LEG_POISE_L, 112, 112, 120, 122);
        // Reach down gripping heavy invisible barbell
        int[] grip   = pose(new int[]{106, 178, 126}, new int[]{134, 62, 114}, LEG_BOW_LOW_R, LEG_BOW_LOW_L, 118, 118, 120, 134);
        // Explosive clean pull to shoulders!
        int[] clean  = pose(new int[]{76, 156, 172}, new int[]{164, 84, 68},  LEG_READY_R, LEG_READY_L, 110, 110, 120, 118);
        // Straining wobble mid-press
        int[] wobL   = pose(new int[]{56, 148, 144}, new int[]{184, 92, 96},  rollLeg(LEG_READY_R, -2), rollLeg(LEG_READY_L, -2), 106, 106, 128, 113);
        int[] wobR   = pose(new int[]{56, 148, 144}, new int[]{184, 92, 96},  rollLeg(LEG_READY_R, +2), rollLeg(LEG_READY_L, +2), 106, 106, 112, 113);
        // FULL OVERHEAD PR LOCKOUT!
        int[] lock   = pose(new int[]{40, 150, 122}, new int[]{200, 90, 118}, LEG_STRETCH_R, LEG_STRETCH_L, 102, 102, 120, 108);
        // Drop bar & wipe brow proud!
        int[] relief = pose(new int[]{58, 172, 168}, new int[]{126, 48, 108}, LEG_POISE_R, LEG_POISE_L, 106, 118, 124, 114);

        s.add(new Stage(chalkA, 620, 820,  "WLF_CHALK1"));
        s.add(new Stage(chalkB, 420, 740,  "WLF_CHALK2"));
        s.add(new Stage(grip,   760, 1480, "WLF_GRIP"));
        s.add(new Stage(clean,  540, 1180, "WLF_CLEAN"));
        s.add(new Stage(wobL,   620, 880,  "WLF_STRAIN_L"));
        s.add(new Stage(wobR,   560, 880,  "WLF_STRAIN_R"));
        s.add(new Stage(lock,   620, 2120, "WLF_PR_LOCK"));
        s.add(new Stage(grip,   620, 980,  "WLF_DROP_BAR"));
        s.add(new Stage(relief, 680, 1620, "WLF_RELIEF"));
        s.add(homeStage(720, 1080, "WLF_HOME"));
        return toArray(s);
    }

    // 34. JUGGLING_SHOW (SILENT) — Imaginary 3-ball cascade with eye tracking & big catch!
    static Stage[] buildJugglingShow() {
        List<Stage> s = new ArrayList<>();
        // Alternating scoop-toss right & left while head arcs upward watching each ball!
        int[] tossR = pose(new int[]{68, 176, 146}, new int[]{132, 62, 86},  rollLeg(LEG_POISE_R, +2), rollLeg(LEG_POISE_L, +2), 110, 116, 112, 111);
        int[] tossL = pose(new int[]{108, 178, 154}, new int[]{172, 64, 94}, rollLeg(LEG_POISE_R, -2), rollLeg(LEG_POISE_L, -2), 116, 110, 128, 111);
        int[] arcR  = pose(new int[]{82, 166, 158}, new int[]{152, 64, 86},  rollLeg(LEG_READY_R, +1), rollLeg(LEG_READY_L, +1), 114, 114, 108, 109);
        int[] arcL  = pose(new int[]{88, 176, 154}, new int[]{158, 74, 82},  rollLeg(LEG_READY_R, -1), rollLeg(LEG_READY_L, -1), 114, 114, 132, 109);
        // High trick throw!
        int[] hiThr = pose(new int[]{46, 162, 128}, new int[]{152, 62, 88},  LEG_STRETCH_R, LEG_STRETCH_L, 104, 114, 116, 108);
        // Clean double catch & show-off grin!
        int[] ctch  = pose(new int[]{96, 176, 152}, new int[]{144, 64, 88},  LEG_READY_R, LEG_READY_L, 116, 116, 120, 118);
        int[] show  = pose(new int[]{74, 146, 128}, new int[]{166, 94, 112}, LEG_STRETCH_R, LEG_STRETCH_L, 104, 104, 120, 112);

        s.add(new Stage(tossR, 460, 620,  "JGL_R1"));
        s.add(new Stage(tossL, 480, 620,  "JGL_L1"));
        s.add(new Stage(arcR,  420, 560,  "JGL_R2"));
        s.add(new Stage(arcL,  420, 560,  "JGL_L2"));
        s.add(new Stage(tossR, 420, 560,  "JGL_R3"));
        s.add(new Stage(tossL, 420, 560,  "JGL_L3"));
        s.add(new Stage(arcR,  400, 540,  "JGL_FAST1"));
        s.add(new Stage(arcL,  400, 540,  "JGL_FAST2"));
        s.add(new Stage(hiThr, 520, 1040, "JGL_HIGH_THROW"));
        s.add(new Stage(ctch,  460, 960,  "JGL_CATCH"));
        s.add(new Stage(show,  580, 1680, "JGL_SHOWOFF"));
        s.add(homeStage(720, 1020, "JGL_HOME"));
        return toArray(s);
    }

    // 35. CHEF_FLIP_SHOW (SILENT) — Pan sizzle, high pancake flip, Salt-Bae sprinkle & chef's kiss!
    static Stage[] buildChefFlipShow() {
        List<Stage> s = new ArrayList<>();
        // Holding pan handle in R hand, stirring gently
        int[] panLo   = pose(new int[]{102, 182, 148}, new int[]{132, 62, 92},  LEG_POISE_R, LEG_POISE_L, 118, 118, 116, 122);
        int[] flipUp  = pose(new int[]{56, 178, 134}, new int[]{132, 62, 92},   LEG_STRETCH_R, LEG_STRETCH_L, 108, 118, 116, 108);
        int[] catchP  = pose(new int[]{96, 180, 152}, new int[]{132, 62, 92},   LEG_READY_R, LEG_READY_L, 116, 118, 116, 120);
        // Dramatic Salt-Bae high bent-elbow sprinkle over pan!
        int[] saltHi  = pose(new int[]{58, 146, 168}, new int[]{148, 62, 90},   rollLeg(LEG_STRETCH_R, +2), rollLeg(LEG_STRETCH_L, +2), 102, 116, 106, 113);
        int[] saltDn  = pose(new int[]{70, 152, 162}, new int[]{148, 62, 90},   rollLeg(LEG_STRETCH_R, +2), rollLeg(LEG_STRETCH_L, +2), 106, 116, 106, 116);
        // Taste sniff check
        int[] sniff   = pose(new int[]{80, 182, 166}, new int[]{152, 60, 82},   LEG_BOW_PRE_R, LEG_BOW_PRE_L, 114, 116, 120, 124);
        // Classic Italian Chef's Kiss!
        int[] kissIn  = pose(new int[]{62, 186, 176}, new int[]{132, 62, 92},   LEG_STRETCH_R, LEG_STRETCH_L, 112, 118, 120, 116);
        int[] kissOut = pose(new int[]{54, 146, 122}, new int[]{132, 62, 92},   LEG_STRETCH_R, LEG_STRETCH_L, 102, 118, 120, 110);

        s.add(new Stage(panLo,   660, 1140, "CHF_SIZZLE"));
        s.add(new Stage(flipUp,  440, 1060, "CHF_FLIP1"));
        s.add(new Stage(catchP,  480, 920,  "CHF_CATCH1"));
        s.add(new Stage(flipUp,  440, 1080, "CHF_FLIP2"));
        s.add(new Stage(catchP,  480, 920,  "CHF_CATCH2"));
        s.add(new Stage(saltHi,  620, 940,  "CHF_SALT1"));
        s.add(new Stage(saltDn,  420, 680,  "CHF_SALT2"));
        s.add(new Stage(saltHi,  420, 740,  "CHF_SALT3"));
        s.add(new Stage(sniff,   620, 1240, "CHF_SNIFF"));
        s.add(new Stage(kissIn,  560, 1080, "CHF_KISS_IN"));
        s.add(new Stage(kissOut, 500, 1680, "CHF_MAGNIFIQUE"));
        s.add(homeStage(720, 1040, "CHF_HOME"));
        return toArray(s);
    }

    // 36. ZOMBIE_SHUFFLE (SILENT) — Crooked outstretched zombie lurch, sudden BOO! & giggle shrug!
    static Stage[] buildZombieShuffle() {
        List<Stage> s = new ArrayList<>();
        // Crooked asymmetric outstretched arms lumbering left & right
        int[] lurchL = pose(new int[]{74, 186, 132}, new int[]{164, 58, 114}, rollLeg(LEG_BOW_PRE_R, -3), rollLeg(LEG_BOW_PRE_L, -3), 116, 110, 136, 128);
        int[] lurchR = pose(new int[]{82, 182, 124}, new int[]{156, 54, 104}, rollLeg(LEG_BOW_PRE_R, +3), rollLeg(LEG_BOW_PRE_L, +3), 110, 116, 104, 128);
        int[] reach  = pose(new int[]{68, 184, 126}, new int[]{172, 56, 114}, LEG_BOW_PRE_R, LEG_BOW_PRE_L, 114, 114, 120, 124);
        // Sudden jump-scare BOO!!
        int[] boo    = pose(new int[]{42, 148, 140}, new int[]{198, 92, 100}, LEG_STRETCH_R, LEG_STRETCH_L, 102, 102, 120, 109);
        // Haha gotcha shrug!
        int[] gotcha = pose(new int[]{88, 152, 148}, new int[]{152, 88, 92},  LEG_POISE_R, LEG_POISE_L, 104, 104, 126, 114);

        s.add(new Stage(lurchL, 840, 1480, "ZMB_LURCH_L1"));
        s.add(new Stage(lurchR, 880, 1480, "ZMB_LURCH_R1"));
        s.add(new Stage(lurchL, 840, 1420, "ZMB_LURCH_L2"));
        s.add(new Stage(reach,  760, 1540, "ZMB_CREEP"));
        s.add(new Stage(boo,    420, 1620, "ZMB_BOO_SCARE"));
        s.add(new Stage(gotcha, 640, 1480, "ZMB_GOTCHA"));
        s.add(new Stage(lurchR, 760, 1180, "ZMB_TEASE"));
        s.add(new Stage(boo,    440, 1140, "ZMB_BOO2"));
        s.add(homeStage(740, 1060, "ZMB_HOME"));
        return toArray(s);
    }

    // 37. PHOTOGRAPHER_SNAP (SILENT) — Invisible camera viewfinder, zooms, rapid snaps & thumbs up!
    static Stage[] buildPhotographerSnap() {
        List<Stage> s = new ArrayList<>();
        // Both hands framing an invisible camera right at eye level!
        int[] camC   = pose(new int[]{62, 178, 168}, new int[]{178, 62, 72},  LEG_POISE_R, LEG_POISE_L, 110, 110, 120, 116);
        int[] camL   = pose(new int[]{62, 178, 168}, new int[]{178, 62, 72},  rollLeg(LEG_POISE_R, -2), rollLeg(LEG_POISE_L, -2), 110, 110, 144, 115);
        int[] camR   = pose(new int[]{62, 178, 168}, new int[]{178, 62, 72},  rollLeg(LEG_POISE_R, +2), rollLeg(LEG_POISE_L, +2), 110, 110, 96, 115);
        // Artsy slight crouch angle!
        int[] angle  = pose(new int[]{64, 174, 168}, new int[]{176, 66, 72},  rollLeg(LEG_READY_R, +3), rollLeg(LEG_READY_L, +3), 108, 112, 114, 112);
        // Shutter press twitch
        int[] snap   = pose(new int[]{66, 178, 172}, new int[]{178, 62, 72},  LEG_READY_R, LEG_READY_L, 112, 110, 114, 114);
        // Check LCD screen preview
        int[] review = pose(new int[]{84, 182, 152}, new int[]{156, 58, 88},  LEG_POISE_R, LEG_POISE_L, 114, 114, 120, 124);
        // Happy thumbs-up nailed it!
        int[] thumb  = pose(new int[]{74, 182, 158}, new int[]{128, 56, 94},  LEG_STRETCH_R, LEG_STRETCH_L, 110, 118, 120, 112);

        s.add(new Stage(camC,   660, 1180, "PHT_FRAME_C"));
        s.add(new Stage(camL,   620, 1180, "PHT_FRAME_L"));
        s.add(new Stage(camR,   700, 1180, "PHT_FRAME_R"));
        s.add(new Stage(camC,   560, 880,  "PHT_SNAP1"));
        s.add(new Stage(angle,  620, 1120, "PHT_ANGLE"));
        s.add(new Stage(snap,   360, 620,  "PHT_SNAP2"));
        s.add(new Stage(angle,  360, 620,  "PHT_SNAP3"));
        s.add(new Stage(snap,   360, 740,  "PHT_SNAP4"));
        s.add(new Stage(review, 620, 1560, "PHT_REVIEW"));
        s.add(new Stage(thumb,  580, 1680, "PHT_PERFECT"));
        s.add(homeStage(720, 1020, "PHT_HOME"));
        return toArray(s);
    }

    // 38. SWIMMER_RACE (SILENT) — Adjust goggles, alternating freestyle strokes, breaststroke & wave!
    static Stage[] buildSwimmerRace() {
        List<Stage> s = new ArrayList<>();
        // Adjust goggles at eyes
        int[] gogg   = pose(new int[]{60, 182, 174}, new int[]{180, 58, 66},  LEG_STRETCH_R, LEG_STRETCH_L, 112, 112, 120, 116);
        // Alternating freestyle strokes
        int[] frR    = pose(new int[]{44, 176, 126}, new int[]{134, 62, 104}, rollLeg(LEG_POISE_R, +2), rollLeg(LEG_POISE_L, +2), 104, 116, 110, 116);
        int[] frL    = pose(new int[]{106, 178, 136}, new int[]{196, 64, 114}, rollLeg(LEG_POISE_R, -2), rollLeg(LEG_POISE_L, -2), 116, 104, 130, 116);
        // Big sweeping breaststroke pull
        int[] brIn   = pose(new int[]{76, 186, 146}, new int[]{164, 54, 94},  LEG_READY_R, LEG_READY_L, 116, 116, 120, 120);
        int[] brOut  = pose(new int[]{84, 142, 122}, new int[]{156, 98, 118}, LEG_STRETCH_R, LEG_STRETCH_L, 102, 102, 120, 112);
        // Gold medal splash wave!
        int[] wave   = pose(new int[]{42, 148, 126}, new int[]{134, 62, 92},  LEG_STRETCH_R, LEG_STRETCH_L, 102, 116, 120, 110);

        s.add(new Stage(gogg,  640, 1220, "SWM_GOGGLES"));
        s.add(new Stage(frR,   560, 780,  "SWM_FR_R1"));
        s.add(new Stage(frL,   620, 780,  "SWM_FR_L1"));
        s.add(new Stage(frR,   580, 760,  "SWM_FR_R2"));
        s.add(new Stage(frL,   580, 760,  "SWM_FR_L2"));
        s.add(new Stage(brIn,  560, 860,  "SWM_BR_IN1"));
        s.add(new Stage(brOut, 620, 1060, "SWM_BR_OUT1"));
        s.add(new Stage(brIn,  580, 840,  "SWM_BR_IN2"));
        s.add(new Stage(brOut, 620, 1060, "SWM_BR_OUT2"));
        s.add(new Stage(wave,  580, 1520, "SWM_GOLD_WAVE"));
        s.add(homeStage(720, 1040, "SWM_HOME"));
        return toArray(s);
    }

    // 39. SPACEWALK_FLOAT (SILENT) — Slow zero-G drift, helmet visor tap, reach for stars & wave!
    static Stage[] buildSpacewalkFloat() {
        List<Stage> s = new ArrayList<>();
        int[] driftL = pose(new int[]{76, 146, 126}, new int[]{182, 90, 108}, rollLeg(LEG_STRETCH_R, -3), rollLeg(LEG_STRETCH_L, -3), 106, 104, 134, 110);
        int[] driftR = pose(new int[]{58, 150, 132}, new int[]{164, 94, 114}, rollLeg(LEG_STRETCH_R, +3), rollLeg(LEG_STRETCH_L, +3), 104, 106, 106, 110);
        // Tap helmet comms visor gently
        int[] visor  = pose(new int[]{56, 174, 170}, new int[]{166, 84, 104}, LEG_POISE_R, LEG_POISE_L, 106, 106, 120, 114);
        // Reaching softly toward twinkling stars overhead
        int[] stars  = pose(new int[]{42, 166, 124}, new int[]{198, 74, 116}, LEG_STRETCH_R, LEG_STRETCH_L, 104, 104, 126, 108);
        // Peaceful wave back at planet Earth!
        int[] waveA  = pose(new int[]{46, 146, 128}, new int[]{162, 86, 108}, rollLeg(LEG_STRETCH_R, +2), rollLeg(LEG_STRETCH_L, +2), 102, 106, 114, 112);
        int[] waveB  = pose(new int[]{46, 162, 152}, new int[]{162, 86, 108}, rollLeg(LEG_STRETCH_R, -2), rollLeg(LEG_STRETCH_L, -2), 108, 106, 124, 112);

        s.add(new Stage(driftL, 920, 1820, "SPC_DRIFT_L"));
        s.add(new Stage(driftR, 940, 1820, "SPC_DRIFT_R"));
        s.add(new Stage(visor,  820, 1640, "SPC_VISOR"));
        s.add(new Stage(stars,  920, 2120, "SPC_STARS"));
        s.add(new Stage(driftL, 860, 1620, "SPC_DRIFT2"));
        s.add(new Stage(waveA,  760, 1120, "SPC_WAVE1"));
        s.add(new Stage(waveB,  640, 1120, "SPC_WAVE2"));
        s.add(homeStage(900, 1340, "SPC_HOME"));
        return toArray(s);
    }

    // 40. STATUE_FREEZE (SILENT) — Rapid comedic freeze-dance museum statues!
    static Stage[] buildStatueFreeze() {
        List<Stage> s = new ArrayList<>();
        // Statue 1: The Thinker
        int[] thinker = pose(new int[]{68, 184, 174}, new int[]{142, 62, 86},  LEG_BOW_PRE_R, LEG_BOW_PRE_L, 114, 116, 122, 128);
        // Statue 2: Airplane Wings
        int[] plane   = pose(new int[]{84, 142, 120}, new int[]{156, 98, 120}, rollLeg(LEG_STRETCH_R, +2), rollLeg(LEG_STRETCH_L, +2), 102, 102, 104, 112);
        // Statue 3: Liberty Torch
        int[] liberty = pose(new int[]{40, 158, 122}, new int[]{146, 60, 88},  LEG_STRETCH_R, LEG_STRETCH_L, 102, 114, 120, 109);
        // Statue 4: Disco Point Freeze!
        int[] disco   = pose(new int[]{46, 150, 126}, new int[]{126, 62, 92},  rollLeg(LEG_POISE_R, -3), rollLeg(LEG_POISE_L, -3), 102, 118, 138, 110);
        // Statue 5: Shy Cherub Angel
        int[] angel   = pose(new int[]{78, 152, 134}, new int[]{162, 88, 106}, LEG_POISE_R, LEG_POISE_L, 104, 104, 130, 116);
        // Statue 6: Karate Crane Freeze!
        int[] crane   = pose(new int[]{48, 144, 142}, new int[]{192, 96, 98},  LEG_READY_R, LEG_READY_L, 104, 104, 106, 112);

        s.add(new Stage(thinker, 560, 1840, "STT_THINKER"));
        s.add(new Stage(plane,   520, 1780, "STT_PLANE"));
        s.add(new Stage(liberty, 520, 1840, "STT_LIBERTY"));
        s.add(new Stage(disco,   520, 1760, "STT_DISCO"));
        s.add(new Stage(angel,   520, 1780, "STT_ANGEL"));
        s.add(new Stage(crane,   520, 1860, "STT_CRANE"));
        s.add(homeStage(720, 1120, "STT_HOME"));
        return toArray(s);
    }
}
