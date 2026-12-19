package com.open.alpha2;

import com.open.alpha2.AutonomousLifeChoreographer.Stage;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Random;

/**
 * Repertoire of 40 rich, unmistakable, ~15-second full-body behaviors for Alpha2's
 * <b>Autonomous Life</b> mode, paired with optional natural sound cues only where sound is
 * presumed (e.g., drums, guitar, orchestra, DJ, piano, violin, fiesta, boxing, karate, cheerleader,
 * ballet, applause, sports, magic, ninja, T-Rex, weightlifting).
 *
 * <p>Every single behavior uses 3D-URDF-verified flat-sole leg stances (static COM squarely inside
 * the sole polygon, torso pitch &lt;= 15 deg so it never interferes with FallRecoveryDetector's
 * 55 deg threshold, leg calibration margin &gt;= 14 deg, and smooth servo velocities &lt;= 175 deg/s)
 * and finishes cleanly in {@code BOOT_POSE}.</p>
 */
public final class AutonomousLifeRepertoire {

    private AutonomousLifeRepertoire() {}

    /**
     * Sound profile paired with a {@link LivelyAct}. {@link #NONE} is used for quiet/silent acts
     * where sound is NOT naturally presumed (e.g., Tai Chi, scouting, admiring hands, shrugging,
     * flexing, eavesdropping, juggling, chef flips, zombie shuffle, photography, swimming, spacewalk, statues).
     */
    public enum SoundCue {
        NONE,
        ORCHESTRA_SYMPHONY,
        BOXING_COMBO,
        KARATE_KATA,
        FUNK_GROOVE,
        HERO_FANFARE,
        PEEKABOO_CHIMES,
        THEATER_APPLAUSE,
        ROCK_DRUM_SOLO,
        ZEN_SINGING_BOWL,
        ROBOT_ELECTRO,
        BALLET_WALTZ,
        CHEER_STADIUM,
        ROCK_GUITAR_RIFF,
        ROYAL_BUGLE,
        DJ_TURNTABLE,
        PIANO_CONCERTO,
        VIOLIN_SERENADE,
        SALSA_FIESTA,
        BASEBALL_CRACK,
        FENCING_CLASH,
        MAGIC_SPARKLE,
        WESTERN_DUEL,
        TENNIS_MATCH,
        SOCCER_CROWD,
        NINJA_STRIKE,
        DINO_ROAR,
        GYM_LIFT
    }

    /** 40 distinct lively personality acts scheduled via a non-repeating {@link ShuffleBag}. */
    public enum LivelyAct {
        CONDUCT_SYMPHONY("Conducting a Symphony", "ACT_CONDUCT", 5, 8, SoundCue.ORCHESTRA_SYMPHONY,
                "Raising my baton — conducting a full three-part orchestral symphony!"),
        TAI_CHI_FLOW("Tai Chi Cloud Hands", "ACT_TAICHI", 6, 7, SoundCue.NONE,
                "Finding my center — flowing smoothly through a quiet Tai Chi cloud-hands form."),
        SHADOW_BOXING("Shadow Boxing Combo", "ACT_BOXING", 1, 8, SoundCue.BOXING_COMBO,
                "Ding-ding! Gloves up — throwing jab-cross, hook, uppercut, and speed combos!"),
        KARATE_KATA("Karate Kata Form", "ACT_KARATE", 3, 8, SoundCue.KARATE_KATA,
                "Hai-yah! Performing a full karate rising-block, strike, and kiai kata form."),
        HAPPY_GROOVE("Happy Mini Groove", "ACT_GROOVE", 2, 9, SoundCue.FUNK_GROOVE,
                "Catching a funky rhythm — doing a full shoulder-bounce and disco-point groove!"),
        SUPERHERO_POSE("Superhero Power Pose", "ACT_HERO", 4, 9, SoundCue.HERO_FANFARE,
                "Heroic landing, hands on hips, skyward fist — striking the full superhero routine!"),
        TELESCOPE_SCOUT("Explorer Horizon Scout", "ACT_SCOUT", 6, 8, SoundCue.NONE,
                "Shielding my eyes and raising an imaginary spyglass to scout the horizon!"),
        SHY_PEEKABOO("Playful Peekaboo", "ACT_PEEKABOO", 5, 8, SoundCue.PEEKABOO_CHIMES,
                "Peekaboo! Hiding behind my hands, peeking sideways, and popping out to surprise you!"),
        DRAMATIC_BOW("Broadway Curtain Bow", "ACT_BOW", 5, 7, SoundCue.THEATER_APPLAUSE,
                "Thank you, thank you — taking a grand Broadway curtain call and encore bow!"),
        AIR_DRUMMER("Air Drum Solo", "ACT_DRUMS", 3, 9, SoundCue.ROCK_DRUM_SOLO,
                "1-2-3-4! Rocking a full air drum solo — hi-hat, snare, tom fills, and cymbal crash!"),
        DEEP_BREATH_ZEN("Sun Salutation Breath", "ACT_ZEN_BREATH", 7, 6, SoundCue.ZEN_SINGING_BOWL,
                "Breathing in calm — flowing through two peaceful sun-salutation breath cycles."),
        ROBOT_POP_LOCK("Classic Robot Pop-Lock", "ACT_POP_LOCK", 6, 9, SoundCue.ROBOT_ELECTRO,
                "Going full retro — ticking through crisp mechanical pop-and-lock robot isolations!"),
        CHECK_MY_HANDS("Admiring My Hands", "ACT_HANDS", 7, 7, SoundCue.NONE,
                "Wait... look at these hands! Quietly inspecting my right and left wrists curiously."),
        PLAYFUL_SHRUG("Curious Human Shrug", "ACT_SHRUG", 4, 7, SoundCue.NONE,
                "Looking left, looking right, tapping my chin... hmm, what adventure comes next?"),
        VICTORY_DOUBLE_FLEX("Double-Bicep Flex", "ACT_FLEX", 2, 9, SoundCue.NONE,
                "Champion showcase — flexing both biceps and admiring my servo strength!"),
        BALLET_GRACE("Ballet Plie & Grace", "ACT_BALLET", 5, 7, SoundCue.BALLET_WALTZ,
                "Gliding through a graceful ballet plie, fifth-position crown, and port de bras!"),
        CHEERLEADER_HYPE("Cheerleader Hype", "ACT_CHEER", 2, 9, SoundCue.CHEER_STADIUM,
                "Let's go! High-V, Low-V, L-motions, and stadium cheer pumps to hype up the room!"),
        CURIOUS_EAVESDROP("Curious Eavesdrop", "ACT_EAVESDROP", 4, 7, SoundCue.NONE,
                "Shhh... did I hear something? Cupping my ear left, right, and forward to listen."),
        AIR_GUITAR_RIFF("Air Guitar Rock Riff", "ACT_GUITAR", 1, 9, SoundCue.ROCK_GUITAR_RIFF,
                "Strapping on my air guitar — strumming riffs, shredding a solo, and windmill smash!"),
        ROYAL_SALUTE("Ceremonial Salute", "ACT_SALUTE", 3, 8, SoundCue.ROYAL_BUGLE,
                "Standing at attention for a crisp ceremonial royal salute and open-arms welcome!"),
        DJ_SCRATCH_DROP("DJ Turntable Drop", "ACT_DJ_DROP", 5, 9, SoundCue.DJ_TURNTABLE,
                "Headphones on — baby-scratching the decks, building the riser, and dropping the bass!"),
        PIANO_VIRTUOSO("Grand Piano Virtuoso", "ACT_PIANO", 7, 8, SoundCue.PIANO_CONCERTO,
                "Fingers flying across invisible keys — arpeggios, glissando, and a crashing final chord!"),
        VIOLIN_SOLO("Passionate Violin Solo", "ACT_VIOLIN", 2, 8, SoundCue.VIOLIN_SERENADE,
                "Tucking my violin under my chin — drawing sweeping bow arcs for a heartfelt solo!"),
        MARACAS_FIESTA("Salsa Maracas Fiesta", "ACT_FIESTA", 1, 9, SoundCue.SALSA_FIESTA,
                "Grabbing my maracas — shaking high and low to a fiery salsa beat! Ole!"),
        BASEBALL_HOMERUN("Grand Slam Home Run", "ACT_HOMERUN", 3, 9, SoundCue.BASEBALL_CRACK,
                "Stepping up to the plate — loading up, cracking a home run, and watching it fly!"),
        FENCING_DUEL("Fencing En Garde Duel", "ACT_FENCING", 6, 9, SoundCue.FENCING_CLASH,
                "En garde! Crisp parries, swift ripostes, and a lightning lunge — touche!"),
        MAGICIAN_TRICK("Magician Top-Hat Trick", "ACT_MAGIC", 5, 9, SoundCue.MAGIC_SPARKLE,
                "Abracadabra! Swirling my wand, tapping the hat, and pulling out a rabbit — ta-da!"),
        COWBOY_QUICKDRAW("Wild West Quick-Draw", "ACT_COWBOY", 2, 9, SoundCue.WESTERN_DUEL,
                "High noon standoff — dual quick-draw finger-guns, blowing off the smoke, and a hat tip!"),
        TENNIS_RALLY("Center-Court Tennis", "ACT_TENNIS", 3, 8, SoundCue.TENNIS_MATCH,
                "Serving up an ace — snappy forehand, backhand, high toss, and overhead smash!"),
        GOALIE_SAVES("Champion Goalie Saves", "ACT_GOALIE", 6, 9, SoundCue.SOCCER_CROWD,
                "Defending the net! Diving block right, diving block left, and a crossbar tip save!"),
        NINJA_STEALTH("Ninja Shadow Strike", "ACT_NINJA", 4, 7, SoundCue.NINJA_STRIKE,
                "Silent as a shadow — creeping low, tossing triple shurikens, and vanishing in smoke!"),
        T_REX_ROAR("Tiny-Arm T-Rex Roar", "ACT_TREX", 3, 9, SoundCue.DINO_ROAR,
                "Stomp, stomp, chomp! Tucked tiny dino arms and a mighty skyward T-Rex roar!"),
        WEIGHTLIFT_PR("World-Record Weightlift", "ACT_LIFTER", 1, 9, SoundCue.GYM_LIFT,
                "Chalking up for a new personal record — clean pull, shaky press, overhead lockout!"),
        JUGGLING_SHOW("Three-Ball Juggle Show", "ACT_JUGGLE", 4, 8, SoundCue.NONE,
                "Watch closely — juggling three imaginary balls with eye tracking and a clean catch!"),
        CHEF_FLIP_SHOW("Master Chef Pan Flip", "ACT_CHEF", 2, 8, SoundCue.NONE,
                "Tossing a pancake sky-high, sprinkling salt with flair, and a proud chef's kiss!"),
        ZOMBIE_SHUFFLE("Spooky Zombie Shuffle", "ACT_ZOMBIE", 3, 6, SoundCue.NONE,
                "Lurching around like a goofy zombie... BOO! Haha, gotcha!"),
        PHOTOGRAPHER_SNAP("Street Photographer", "ACT_PHOTO", 7, 9, SoundCue.NONE,
                "Hold that pose! Framing my imaginary camera, taking the artsy angle — click, click!"),
        SWIMMER_RACE("Gold-Medal Swimmer", "ACT_SWIM", 6, 8, SoundCue.NONE,
                "Adjusting my goggles — freestyle sprint, breaststroke sweep, and gold-medal wave!"),
        SPACEWALK_FLOAT("Zero-G Spacewalk", "ACT_SPACE", 4, 7, SoundCue.NONE,
                "Drifting weightlessly in orbit — tapping my visor, reaching for stars, waving at Earth!"),
        STATUE_FREEZE("Museum Statue Freeze", "ACT_STATUE", 5, 8, SoundCue.NONE,
                "Freeze-dance! Switching rapidly through The Thinker, Airplane, Liberty, Disco, and Crane!");

        public final String displayName;
        public final String phaseCode;
        public final int ledColor;       // 1..7 (ApiValidator LED_COLOR_MIN..MAX)
        public final int ledBrightness;  // 1..9
        public final SoundCue soundCue;
        public final String thoughtText;

        LivelyAct(String displayName, String phaseCode, int ledColor, int ledBrightness,
                SoundCue soundCue, String thoughtText) {
            this.displayName = displayName;
            this.phaseCode = phaseCode;
            this.ledColor = ledColor;
            this.ledBrightness = ledBrightness;
            this.soundCue = soundCue;
            this.thoughtText = thoughtText;
        }

        public boolean hasSound() {
            return soundCue != SoundCue.NONE;
        }

        /**
         * True ONLY for genuinely musical/rhythm Autonomous Life performances (guitar, drums,
         * funk groove, electro pop-lock, orchestra, ballet, DJ, piano, violin, salsa fiesta) that
         * should drive rainbow music-synced head lights. Non-musical SFX &amp; silent acts return false.
         */
        public boolean isMusicalRainbowAct() {
            return this == AIR_GUITAR_RIFF
                    || this == AIR_DRUMMER
                    || this == HAPPY_GROOVE
                    || this == ROBOT_POP_LOCK
                    || this == CONDUCT_SYMPHONY
                    || this == BALLET_GRACE
                    || this == DJ_SCRATCH_DROP
                    || this == PIANO_VIRTUOSO
                    || this == VIOLIN_SOLO
                    || this == MARACAS_FIESTA;
        }
    }

    /**
     * Non-repeating shuffled deck over all 40 {@link LivelyAct} values so the robot never gets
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
    static final int[] LEG_BOOT_R    = {120, 63, 145, 135, 120};
    static final int[] LEG_BOOT_L    = {120, 177, 95, 105, 120};

    static final int[] LEG_READY_R   = {119, 52, 102, 164, 119}; // athletic knee bounce
    static final int[] LEG_READY_L   = {121, 188, 138, 76, 119};

    static final int[] LEG_STRETCH_R = {119, 85, 135, 159, 119}; // proud tall chest
    static final int[] LEG_STRETCH_L = {121, 155, 105, 81, 119};

    static final int[] LEG_POISE_R   = {119, 77, 128, 160, 119}; // relaxed athletic stance
    static final int[] LEG_POISE_L   = {121, 162, 109, 82, 119};

    static final int[] LEG_BOW_PRE_R = {119, 37, 103, 154, 119}; // gentle forward lean
    static final int[] LEG_BOW_PRE_L = {121, 203, 137, 86, 119};

    static final int[] LEG_BOW_LOW_R = {119, 34, 110, 148, 119}; // grand theatrical bow
    static final int[] LEG_BOW_LOW_L = {121, 206, 130, 92, 119};

    private static final int[] ARM_HOME_R    = {120, 205, 120};
    private static final int[] ARM_HOME_L    = {120, 35, 120};

    static int[] rollLeg(int[] base, int rollOff) {
        return new int[]{base[0] + rollOff, base[1], base[2], base[3], base[4] + rollOff};
    }

    static int[] pose(int[] armR, int[] armL, int[] legR, int[] legL,
            int wR, int wL, int pan, int tilt) {
        return AutonomousLifeChoreographer.composePose(armR, armL, legR, legL, wR, wL, pan, tilt);
    }

    static Stage homeStage(int moveMs, int pauseMs, String label) {
        return new Stage(pose(ARM_HOME_R, ARM_HOME_L, LEG_BOOT_R, LEG_BOOT_L, 120, 120, 120, 120),
                moveMs, pauseMs, label);
    }

    private static final int TARGET_ACT_DURATION_MS = 15_000;

    static Stage[] toArray(List<Stage> list) {
        int raw = 0;
        for (Stage st : list) raw += st.pauseMs;
        if (raw <= 0 || (raw >= 14_700 && raw <= 15_400)) {
            return list.toArray(new Stage[0]);
        }
        double scale = TARGET_ACT_DURATION_MS / (double) raw;
        Stage[] out = new Stage[list.size()];
        for (int i = 0; i < list.size(); i++) {
            Stage st = list.get(i);
            // Scale durations gently to ~15s; never shorten moveMs below original so servo velocity stays safe
            int pauseMs = Math.max(st.pauseMs, (int) Math.round(st.pauseMs * scale));
            int moveMs = Math.max(st.moveMs, Math.min(pauseMs, (int) Math.round(st.moveMs * Math.min(scale, 1.15))));
            out[i] = new Stage(st.pose, moveMs, pauseMs, st.label);
        }
        return out;
    }

    /** Returns the total wall-clock duration in ms of a stage sequence (sum of pauseMs). */
    public static int totalDurationMs(Stage[] stages) {
        if (stages == null) return 0;
        int sum = 0;
        for (Stage s : stages) {
            if (s != null) sum += s.pauseMs;
        }
        return sum;
    }

    /** Builds the timed, 3D-URDF-balanced ~15-second {@link Stage} sequence for any of the 40 acts. */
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
            case DJ_SCRATCH_DROP:     return AutonomousLifeRepertoireExtra.buildDjScratchDrop();
            case PIANO_VIRTUOSO:      return AutonomousLifeRepertoireExtra.buildPianoVirtuoso();
            case VIOLIN_SOLO:         return AutonomousLifeRepertoireExtra.buildViolinSolo();
            case MARACAS_FIESTA:      return AutonomousLifeRepertoireExtra.buildMaracasFiesta();
            case BASEBALL_HOMERUN:    return AutonomousLifeRepertoireExtra.buildBaseballHomerun();
            case FENCING_DUEL:        return AutonomousLifeRepertoireExtra.buildFencingDuel();
            case MAGICIAN_TRICK:      return AutonomousLifeRepertoireExtra.buildMagicianTrick();
            case COWBOY_QUICKDRAW:    return AutonomousLifeRepertoireExtra.buildCowboyQuickdraw();
            case TENNIS_RALLY:        return AutonomousLifeRepertoireExtra.buildTennisRally();
            case GOALIE_SAVES:        return AutonomousLifeRepertoireExtra.buildGoalieSaves();
            case NINJA_STEALTH:       return AutonomousLifeRepertoireExtra.buildNinjaStealth();
            case T_REX_ROAR:          return AutonomousLifeRepertoireExtra.buildTRexRoar();
            case WEIGHTLIFT_PR:       return AutonomousLifeRepertoireExtra.buildWeightliftPr();
            case JUGGLING_SHOW:       return AutonomousLifeRepertoireExtra.buildJugglingShow();
            case CHEF_FLIP_SHOW:      return AutonomousLifeRepertoireExtra.buildChefFlipShow();
            case ZOMBIE_SHUFFLE:      return AutonomousLifeRepertoireExtra.buildZombieShuffle();
            case PHOTOGRAPHER_SNAP:   return AutonomousLifeRepertoireExtra.buildPhotographerSnap();
            case SWIMMER_RACE:        return AutonomousLifeRepertoireExtra.buildSwimmerRace();
            case SPACEWALK_FLOAT:     return AutonomousLifeRepertoireExtra.buildSpacewalkFloat();
            case STATUE_FREEZE:       return AutonomousLifeRepertoireExtra.buildStatueFreeze();
            default:                  return buildHappyGroove();
        }
    }

    /** Returns all 40 acts in declaration order. */
    public static LivelyAct[] allActs() {
        return Arrays.copyOf(LivelyAct.values(), LivelyAct.values().length);
    }

    // =========================================================================================
    // 1. CONDUCT_SYMPHONY (~15.2s) — Maestro baton in 3/4 waltz, section cues, grand crescendo
    // =========================================================================================
    private static Stage[] buildConductSymphony() {
        List<Stage> s = new ArrayList<>();
        // Baton raised poised at podium
        int[] poise   = pose(new int[]{68, 178, 144}, new int[]{172, 62, 96},  LEG_STRETCH_R, LEG_STRETCH_L, 114, 114, 120, 114);
        // 3/4 triangle beats: 1=downbeat center, 2=out right, 3=upbeat lift
        int[] beat1   = pose(new int[]{94, 186, 134}, new int[]{152, 54, 108}, LEG_POISE_R, LEG_POISE_L, 120, 118, 120, 117);
        int[] beat2   = pose(new int[]{70, 152, 130}, new int[]{164, 72, 98},  rollLeg(LEG_STRETCH_R, +2), rollLeg(LEG_STRETCH_L, +2), 104, 112, 132, 113);
        int[] beat3   = pose(new int[]{44, 168, 126}, new int[]{188, 66, 104}, LEG_STRETCH_R, LEG_STRETCH_L, 106, 108, 118, 110);
        // Cue left strings gently (left hand palm-up swell)
        int[] cueL1   = pose(new int[]{74, 182, 142}, new int[]{176, 86, 98},  rollLeg(LEG_POISE_R, -2), rollLeg(LEG_POISE_L, -2), 116, 102, 144, 114);
        int[] cueL2   = pose(new int[]{52, 172, 132}, new int[]{194, 94, 112}, rollLeg(LEG_STRETCH_R, -2), rollLeg(LEG_STRETCH_L, -2), 112, 100, 148, 110);
        // Cue right brass dramatically
        int[] cueR1   = pose(new int[]{64, 148, 132}, new int[]{160, 56, 102}, rollLeg(LEG_POISE_R, +2), rollLeg(LEG_POISE_L, +2), 102, 116, 94, 114);
        int[] cueR2   = pose(new int[]{42, 144, 122}, new int[]{178, 66, 96},  rollLeg(LEG_STRETCH_R, +2), rollLeg(LEG_STRETCH_L, +2), 100, 112, 92, 110);
        // Grand crescendo sweeps & fortissimo finale
        int[] sweepLo = pose(new int[]{92, 174, 140}, new int[]{148, 66, 100}, LEG_POISE_R, LEG_POISE_L, 118, 118, 120, 117);
        int[] sweepHi = pose(new int[]{40, 146, 120}, new int[]{200, 94, 120}, LEG_STRETCH_R, LEG_STRETCH_L, 100, 100, 120, 108);
        int[] cutoff  = pose(new int[]{88, 186, 148}, new int[]{152, 54, 92},  LEG_BOOT_R, LEG_BOOT_L, 120, 120, 120, 122);

        s.add(new Stage(poise,   600, 900, "COND_POISE"));
        // Bar 1 (3/4 waltz)
        s.add(new Stage(beat1,   540, 620, "COND_B1_1"));
        s.add(new Stage(beat2,   540, 620, "COND_B1_2"));
        s.add(new Stage(beat3,   540, 620, "COND_B1_3"));
        // Bar 2 (3/4 waltz)
        s.add(new Stage(beat1,   520, 600, "COND_B2_1"));
        s.add(new Stage(beat2,   520, 600, "COND_B2_2"));
        s.add(new Stage(beat3,   520, 620, "COND_B2_3"));
        // Cue strings left
        s.add(new Stage(cueL1,   600, 740, "COND_CUE_L1"));
        s.add(new Stage(cueL2,   580, 860, "COND_CUE_L2"));
        // Cue brass right
        s.add(new Stage(cueR1,   640, 740, "COND_CUE_R1"));
        s.add(new Stage(cueR2,   580, 860, "COND_CUE_R2"));
        // Crescendo build (2 waves)
        s.add(new Stage(sweepLo, 620, 680, "COND_CRES_LO1"));
        s.add(new Stage(sweepHi, 620, 840, "COND_CRES_HI1"));
        s.add(new Stage(sweepLo, 600, 660, "COND_CRES_LO2"));
        s.add(new Stage(sweepHi, 640, 1280, "COND_FINALE_HOLD"));
        // Crisp cutoff + return home
        s.add(new Stage(cutoff,  580, 1080, "COND_CUTOFF"));
        s.add(homeStage(680, 780, "COND_HOME"));
        return toArray(s);
    }

    // =========================================================================================
    // 2. TAI_CHI_FLOW (~15.4s, SILENT) — Slow-motion Tai Chi ball, cloud hands & mountain push
    // =========================================================================================
    private static Stage[] buildTaiChiFlow() {
        List<Stage> s = new ArrayList<>();
        int[] sink    = pose(new int[]{88, 186, 146}, new int[]{152, 54, 94},  LEG_READY_R, LEG_READY_L, 114, 114, 120, 118);
        int[] ballR   = pose(new int[]{72, 180, 152}, new int[]{140, 56, 104}, rollLeg(LEG_READY_R, +2), rollLeg(LEG_READY_L, +2), 110, 118, 104, 118);
        int[] cloudL1 = pose(new int[]{84, 174, 148}, new int[]{162, 72, 92},  rollLeg(LEG_READY_R, -1), rollLeg(LEG_READY_L, -1), 116, 108, 126, 116);
        int[] ballL   = pose(new int[]{98, 184, 136}, new int[]{168, 60, 88},  rollLeg(LEG_READY_R, -2), rollLeg(LEG_READY_L, -2), 118, 110, 136, 118);
        int[] cloudR1 = pose(new int[]{78, 168, 148}, new int[]{156, 66, 92},  rollLeg(LEG_READY_R, +1), rollLeg(LEG_READY_L, +1), 108, 116, 114, 116);
        int[] maneL   = pose(new int[]{104, 190, 132}, new int[]{178, 80, 104}, rollLeg(LEG_POISE_R, -2), rollLeg(LEG_POISE_L, -2), 118, 104, 140, 114);
        int[] drawIn  = pose(new int[]{82, 186, 162}, new int[]{158, 54, 78},  LEG_READY_R, LEG_READY_L, 112, 112, 120, 118);
        int[] pushOut = pose(new int[]{68, 186, 126}, new int[]{172, 54, 114}, LEG_STRETCH_R, LEG_STRETCH_L, 102, 102, 120, 114);
        int[] gather  = pose(new int[]{92, 188, 144}, new int[]{148, 52, 96},  LEG_POISE_R, LEG_POISE_L, 116, 116, 120, 120);

        s.add(new Stage(sink,    920, 1120, "TC_SINK"));
        s.add(new Stage(ballR,   960, 1220, "TC_BALL_R"));
        s.add(new Stage(cloudL1, 980, 1160, "TC_CLOUD_L"));
        s.add(new Stage(ballL,   960, 1240, "TC_BALL_L"));
        s.add(new Stage(cloudR1, 980, 1160, "TC_CLOUD_R"));
        s.add(new Stage(ballR,   940, 1180, "TC_BALL_R2"));
        s.add(new Stage(maneL,   980, 1320, "TC_WILD_HORSE"));
        s.add(new Stage(drawIn,  920, 1180, "TC_DRAW_CHI"));
        s.add(new Stage(pushOut, 980, 1380, "TC_PUSH_MTN"));
        s.add(new Stage(drawIn,  880, 1040, "TC_PULL_BACK"));
        s.add(new Stage(gather,  900, 1260, "TC_GATHER"));
        s.add(homeStage(960, 1140, "TC_HOME"));
        return toArray(s);
    }

    // =========================================================================================
    // 3. SHADOW_BOXING (~15.0s) — High guard, bob/weave, jab-jab-cross, hook, uppercut, flurry
    // =========================================================================================
    private static Stage[] buildShadowBoxing() {
        List<Stage> s = new ArrayList<>();
        // High boxing guard: elbows tucked, fists up protecting cheeks
        int[] guardC  = pose(new int[]{74, 186, 168}, new int[]{166, 54, 72},  LEG_READY_R, LEG_READY_L, 118, 118, 120, 118);
        int[] slipL   = pose(new int[]{78, 184, 168}, new int[]{162, 56, 72},  rollLeg(LEG_READY_R, -3), rollLeg(LEG_READY_L, -3), 118, 118, 128, 120);
        int[] slipR   = pose(new int[]{78, 184, 168}, new int[]{162, 56, 72},  rollLeg(LEG_READY_R, +3), rollLeg(LEG_READY_L, +3), 118, 118, 112, 120);
        // Left Jab (L arm straight out forward, R stays on guard!)
        int[] jabL    = pose(new int[]{74, 188, 170}, new int[]{176, 48, 118}, rollLeg(LEG_POISE_R, +2), rollLeg(LEG_POISE_L, +2), 118, 106, 116, 116);
        // Right Power Cross (R arm straight out forward, L stays on guard!)
        int[] crossR  = pose(new int[]{64, 192, 122}, new int[]{166, 52, 70},  rollLeg(LEG_POISE_R, -2), rollLeg(LEG_POISE_L, -2), 106, 118, 124, 116);
        // Left Hook (L abducted & curled across)
        int[] hookL   = pose(new int[]{76, 188, 168}, new int[]{172, 82, 82},  rollLeg(LEG_READY_R, +3), rollLeg(LEG_READY_L, +3), 118, 104, 110, 116);
        // Right Uppercut (R drives upward from low guard)
        int[] upperLo = pose(new int[]{104, 186, 158}, new int[]{164, 56, 72}, rollLeg(LEG_READY_R, +2), rollLeg(LEG_READY_L, +2), 116, 118, 116, 120);
        int[] upperHi = pose(new int[]{50, 182, 152}, new int[]{166, 54, 72},  rollLeg(LEG_STRETCH_R, -2), rollLeg(LEG_STRETCH_L, -2), 104, 118, 124, 112);
        // Victory glove raise
        int[] win     = pose(new int[]{44, 168, 146}, new int[]{196, 72, 94},  LEG_STRETCH_R, LEG_STRETCH_L, 108, 108, 120, 111);

        s.add(new Stage(guardC,  520, 680, "BOX_GUARD"));
        // Warmup bob & weave
        s.add(new Stage(slipL,   380, 440, "BOX_SLIP_L"));
        s.add(new Stage(slipR,   420, 480, "BOX_SLIP_R"));
        s.add(new Stage(guardC,  360, 420, "BOX_RESET1"));
        // Combo 1: Jab - Jab - Cross!
        s.add(new Stage(jabL,    360, 420, "BOX_JAB1"));
        s.add(new Stage(guardC,  340, 380, "BOX_REC1"));
        s.add(new Stage(jabL,    360, 420, "BOX_JAB2"));
        s.add(new Stage(guardC,  340, 380, "BOX_REC2"));
        s.add(new Stage(crossR,  400, 560, "BOX_CROSS1"));
        // Slip & weave defense
        s.add(new Stage(slipL,   420, 500, "BOX_WEAVE_L"));
        s.add(new Stage(slipR,   440, 520, "BOX_WEAVE_R"));
        // Combo 2: Left Hook + Right Uppercut!
        s.add(new Stage(hookL,   440, 540, "BOX_HOOK_L"));
        s.add(new Stage(upperLo, 420, 460, "BOX_UPPER_LOAD"));
        s.add(new Stage(upperHi, 440, 620, "BOX_UPPER_R"));
        s.add(new Stage(guardC,  420, 480, "BOX_RESET3"));
        // Speed flurry! L - R - L - R
        s.add(new Stage(jabL,    360, 400, "BOX_FLURRY_1"));
        s.add(new Stage(crossR,  420, 460, "BOX_FLURRY_2"));
        s.add(new Stage(jabL,    420, 460, "BOX_FLURRY_3"));
        s.add(new Stage(crossR,  420, 560, "BOX_FLURRY_4"));
        s.add(new Stage(hookL,   440, 580, "BOX_FLURRY_HOOK"));
        // Guard & champ victory fists!
        s.add(new Stage(guardC,  440, 560, "BOX_GUARD_END"));
        s.add(new Stage(win,     560, 1180, "BOX_CHAMPS"));
        s.add(homeStage(640, 740, "BOX_HOME"));
        return toArray(s);
    }

    // =========================================================================================
    // 4. KARATE_KATA (~15.2s) — Bow, chamber, rising blocks, reverse punches, shuto chops, KIAI!
    // =========================================================================================
    private static Stage[] buildKarateKata() {
        List<Stage> s = new ArrayList<>();
        int[] bow     = pose(new int[]{116, 198, 126}, new int[]{124, 42, 114}, LEG_BOW_PRE_R, LEG_BOW_PRE_L, 120, 120, 120, 134);
        // Chambered fists tight at hips
        int[] chamber = pose(new int[]{118, 192, 168}, new int[]{122, 48, 72},  LEG_READY_R, LEG_READY_L, 118, 118, 120, 118);
        // Sequence 1: Right Rising Block -> Left Reverse Punch
        int[] blkR    = pose(new int[]{46, 174, 152}, new int[]{120, 46, 72},   rollLeg(LEG_READY_R, +2), rollLeg(LEG_READY_L, +2), 110, 118, 112, 114);
        int[] punL    = pose(new int[]{118, 194, 168}, new int[]{174, 46, 118}, rollLeg(LEG_POISE_R, -2), rollLeg(LEG_POISE_L, -2), 118, 106, 120, 116);
        // Sequence 2: Left Rising Block -> Right Reverse Punch
        int[] blkL    = pose(new int[]{120, 194, 168}, new int[]{194, 66, 88},  rollLeg(LEG_READY_R, -2), rollLeg(LEG_READY_L, -2), 118, 110, 128, 114);
        int[] punR    = pose(new int[]{66, 194, 122}, new int[]{122, 46, 72},   rollLeg(LEG_POISE_R, +2), rollLeg(LEG_POISE_L, +2), 106, 118, 120, 116);
        // Sequence 3: Shuto knife-hand chops (side-angle flat palms)
        int[] chopR   = pose(new int[]{72, 150, 128}, new int[]{142, 56, 84},   rollLeg(LEG_READY_R, +2), rollLeg(LEG_READY_L, +2), 100, 116, 100, 116);
        int[] chopL   = pose(new int[]{98, 184, 156}, new int[]{168, 90, 112},  rollLeg(LEG_READY_R, -2), rollLeg(LEG_READY_L, -2), 116, 100, 140, 116);
        // Twin overhead X-block & double-fist KIAI thrust!
        int[] xBlock  = pose(new int[]{48, 176, 156}, new int[]{192, 64, 84},   LEG_READY_R, LEG_READY_L, 112, 112, 120, 112);
        int[] kiai    = pose(new int[]{64, 184, 122}, new int[]{176, 56, 118},  LEG_STRETCH_R, LEG_STRETCH_L, 102, 102, 120, 113);

        s.add(new Stage(bow,     620, 960, "KAR_BOW_OPEN"));
        s.add(new Stage(chamber, 560, 740, "KAR_CHAMBER1"));
        s.add(new Stage(blkR,    520, 780, "KAR_BLOCK_R"));
        s.add(new Stage(punL,    540, 900, "KAR_PUNCH_L"));
        s.add(new Stage(chamber, 480, 620, "KAR_CHAMBER2"));
        s.add(new Stage(blkL,    520, 780, "KAR_BLOCK_L"));
        s.add(new Stage(punR,    540, 900, "KAR_PUNCH_R"));
        s.add(new Stage(chamber, 480, 620, "KAR_CHAMBER3"));
        s.add(new Stage(chopR,   500, 820, "KAR_CHOP_R"));
        s.add(new Stage(chopL,   560, 860, "KAR_CHOP_L"));
        s.add(new Stage(chamber, 500, 660, "KAR_CHAMBER4"));
        s.add(new Stage(xBlock,  520, 840, "KAR_XBLOCK"));
        s.add(new Stage(chamber, 480, 620, "KAR_LOAD_KIAI"));
        s.add(new Stage(kiai,    480, 1240, "KAR_KIAI"));
        s.add(new Stage(chamber, 520, 720, "KAR_RECHAMBER"));
        s.add(new Stage(bow,     600, 980, "KAR_BOW_CLOSE"));
        s.add(homeStage(660, 800, "KAR_HOME"));
        return toArray(s);
    }

    // =========================================================================================
    // 5. HAPPY_GROOVE (~15.0s) — Bouncy shoulder-pop, disco sky points, arm-roll & roof raises
    // =========================================================================================
    private static Stage[] buildHappyGroove() {
        List<Stage> s = new ArrayList<>();
        int[] dip     = pose(new int[]{94, 182, 148}, new int[]{146, 58, 92},  LEG_READY_R, LEG_READY_L, 116, 116, 120, 118);
        int[] shL     = pose(new int[]{74, 168, 152}, new int[]{134, 52, 98},  rollLeg(LEG_POISE_R, -3), rollLeg(LEG_POISE_L, -3), 108, 118, 134, 114);
        int[] shR     = pose(new int[]{106, 188, 142}, new int[]{166, 72, 88}, rollLeg(LEG_POISE_R, +3), rollLeg(LEG_POISE_L, +3), 118, 108, 106, 114);
        // Classic Saturday Night Fever disco points
        int[] discoR  = pose(new int[]{42, 156, 122}, new int[]{134, 48, 88},  rollLeg(LEG_STRETCH_R, -2), rollLeg(LEG_STRETCH_L, -2), 102, 116, 102, 111);
        int[] discoL  = pose(new int[]{106, 192, 152}, new int[]{198, 84, 118}, rollLeg(LEG_STRETCH_R, +2), rollLeg(LEG_STRETCH_L, +2), 116, 102, 138, 111);
        // Funky rolling arms
        int[] rollA   = pose(new int[]{68, 172, 156}, new int[]{148, 60, 82},  rollLeg(LEG_READY_R, +2), rollLeg(LEG_READY_L, +2), 104, 120, 114, 116);
        int[] rollB   = pose(new int[]{92, 180, 158}, new int[]{172, 68, 84},  rollLeg(LEG_READY_R, -2), rollLeg(LEG_READY_L, -2), 120, 104, 126, 116);
        // Raise-the-roof pumps!
        int[] roofLo  = pose(new int[]{66, 162, 148}, new int[]{174, 78, 92},  LEG_READY_R, LEG_READY_L, 104, 104, 120, 114);
        int[] roofHi  = pose(new int[]{40, 156, 124}, new int[]{200, 84, 116}, LEG_STRETCH_R, LEG_STRETCH_L, 100, 100, 120, 109);

        s.add(new Stage(dip,    480, 560, "GRV_DIP"));
        // 4 bouncy shoulder grooves
        s.add(new Stage(shL,    460, 560, "GRV_SH_L1"));
        s.add(new Stage(shR,    480, 560, "GRV_SH_R1"));
        s.add(new Stage(shL,    480, 560, "GRV_SH_L2"));
        s.add(new Stage(shR,    480, 560, "GRV_SH_R2"));
        // Disco points!
        s.add(new Stage(dip,    440, 500, "GRV_PRE_DISCO"));
        s.add(new Stage(discoR, 520, 740, "GRV_DISCO_R"));
        s.add(new Stage(dip,    480, 520, "GRV_MID_DIP"));
        s.add(new Stage(discoL, 520, 740, "GRV_DISCO_L"));
        s.add(new Stage(dip,    480, 500, "GRV_DIP2"));
        s.add(new Stage(discoR, 520, 680, "GRV_DISCO_R2"));
        // Funky rolling groove
        s.add(new Stage(rollA,  480, 560, "GRV_ROLL_A1"));
        s.add(new Stage(rollB,  460, 560, "GRV_ROLL_B1"));
        s.add(new Stage(rollA,  460, 560, "GRV_ROLL_A2"));
        s.add(new Stage(rollB,  460, 560, "GRV_ROLL_B2"));
        // Raise the roof x3!
        s.add(new Stage(roofLo, 460, 540, "GRV_ROOF_LO1"));
        s.add(new Stage(roofHi, 460, 640, "GRV_ROOF_HI1"));
        s.add(new Stage(roofLo, 440, 500, "GRV_ROOF_LO2"));
        s.add(new Stage(roofHi, 460, 660, "GRV_ROOF_HI2"));
        s.add(new Stage(roofLo, 440, 500, "GRV_ROOF_LO3"));
        s.add(new Stage(roofHi, 480, 960, "GRV_FINALE"));
        s.add(homeStage(680, 780, "GRV_HOME"));
        return toArray(s);
    }

    // =========================================================================================
    // 6. SUPERHERO_POSE (~15.0s) — Hero crouch landing, power rise, hands-on-hips, cape sweep, sky fist!
    // =========================================================================================
    private static Stage[] buildSuperheroPose() {
        List<Stage> s = new ArrayList<>();
        // Heroic landing crouch (R fist braced low, L arm balanced out)
        int[] land    = pose(new int[]{82, 186, 134}, new int[]{142, 74, 100}, LEG_READY_R, LEG_READY_L, 118, 114, 120, 126);
        // Classic Hands-on-Hips proud chest
        int[] hipsC   = pose(new int[]{108, 152, 166}, new int[]{132, 88, 74}, LEG_STRETCH_R, LEG_STRETCH_L, 114, 114, 120, 112);
        int[] hipsL   = pose(new int[]{108, 152, 166}, new int[]{132, 88, 74}, rollLeg(LEG_STRETCH_R, -2), rollLeg(LEG_STRETCH_L, -2), 114, 114, 146, 111);
        int[] hipsR   = pose(new int[]{108, 152, 166}, new int[]{132, 88, 74}, rollLeg(LEG_STRETCH_R, +2), rollLeg(LEG_STRETCH_L, +2), 114, 114, 94, 111);
        // Cape sweep back & wide proud chest
        int[] cape    = pose(new int[]{126, 146, 124}, new int[]{114, 94, 116}, LEG_STRETCH_R, LEG_STRETCH_L, 108, 108, 120, 109);
        // Up, up and away! Skyward fist Right, then Left
        int[] flyR    = pose(new int[]{40, 178, 122}, new int[]{132, 88, 74},  rollLeg(LEG_STRETCH_R, -2), rollLeg(LEG_STRETCH_L, -2), 104, 114, 110, 108);
        int[] flyL    = pose(new int[]{108, 152, 166}, new int[]{200, 62, 118}, rollLeg(LEG_STRETCH_R, +2), rollLeg(LEG_STRETCH_L, +2), 114, 104, 130, 108);

        s.add(new Stage(land,  640, 1180, "HERO_LAND"));
        s.add(new Stage(hipsC, 720, 1140, "HERO_RISE_HIPS"));
        s.add(new Stage(hipsL, 620, 1060, "HERO_SCAN_L"));
        s.add(new Stage(hipsR, 700, 1060, "HERO_SCAN_R"));
        s.add(new Stage(hipsC, 540, 740,  "HERO_SCAN_C"));
        s.add(new Stage(cape,  660, 1360, "HERO_CAPE_SWEEP"));
        s.add(new Stage(hipsC, 560, 760,  "HERO_HIPS_MID"));
        s.add(new Stage(flyR,  620, 1460, "HERO_SKY_FIST_R"));
        s.add(new Stage(hipsC, 580, 680,  "HERO_SWAP"));
        s.add(new Stage(flyL,  620, 1460, "HERO_SKY_FIST_L"));
        s.add(new Stage(hipsC, 620, 1440, "HERO_FINAL_PROUD"));
        s.add(homeStage(680, 860, "HERO_HOME"));
        return toArray(s);
    }

    // =========================================================================================
    // 7. TELESCOPE_SCOUT (~15.2s, SILENT) — Sun-visor scout both sides, spyglass peer, "Land ahoy!"
    // =========================================================================================
    private static Stage[] buildTelescopeScout() {
        List<Stage> s = new ArrayList<>();
        // Right hand flat visor at brow, left hand on hip
        int[] visRC   = pose(new int[]{56, 174, 170}, new int[]{126, 62, 86},  LEG_POISE_R, LEG_POISE_L, 102, 118, 120, 113);
        int[] visRL   = pose(new int[]{56, 174, 170}, new int[]{126, 62, 86},  rollLeg(LEG_POISE_R, -2), rollLeg(LEG_POISE_L, -2), 102, 118, 152, 112);
        int[] visRR   = pose(new int[]{56, 174, 170}, new int[]{126, 62, 86},  rollLeg(LEG_POISE_R, +2), rollLeg(LEG_POISE_L, +2), 102, 118, 88, 112);
        // Switch to Left hand visor looking up high
        int[] visLL   = pose(new int[]{114, 178, 154}, new int[]{184, 66, 70}, rollLeg(LEG_STRETCH_R, -2), rollLeg(LEG_STRETCH_L, -2), 118, 102, 142, 108);
        int[] visLR   = pose(new int[]{114, 178, 154}, new int[]{184, 66, 70}, rollLeg(LEG_STRETCH_R, +2), rollLeg(LEG_STRETCH_L, +2), 118, 102, 98, 108);
        // Imaginary spyglass held in front of face (R near eye, L extended forward along barrel)
        int[] spyC    = pose(new int[]{62, 186, 168}, new int[]{172, 48, 108}, LEG_POISE_R, LEG_POISE_L, 112, 110, 120, 115);
        int[] spyL    = pose(new int[]{62, 186, 168}, new int[]{172, 56, 108}, rollLeg(LEG_POISE_R, -2), rollLeg(LEG_POISE_L, -2), 112, 110, 144, 116);
        int[] spyR    = pose(new int[]{62, 186, 168}, new int[]{172, 44, 108}, rollLeg(LEG_POISE_R, +2), rollLeg(LEG_POISE_L, +2), 112, 110, 96, 116);
        // Land Ahoy! Excited forward point
        int[] ahoy    = pose(new int[]{52, 184, 122}, new int[]{132, 68, 92},  LEG_STRETCH_R, LEG_STRETCH_L, 104, 116, 112, 111);

        s.add(new Stage(visRC, 640, 880,  "SCT_VISOR_R"));
        s.add(new Stage(visRL, 680, 1180, "SCT_LOOK_L"));
        s.add(new Stage(visRR, 780, 1220, "SCT_LOOK_R"));
        s.add(new Stage(visLL, 760, 1140, "SCT_VISOR_L_UP"));
        s.add(new Stage(visLR, 700, 1140, "SCT_VISOR_L_R"));
        s.add(new Stage(spyC,  680, 1060, "SCT_SPYGLASS_C"));
        s.add(new Stage(spyL,  640, 1240, "SCT_SPYGLASS_L"));
        s.add(new Stage(spyR,  720, 1240, "SCT_SPYGLASS_R"));
        s.add(new Stage(spyC,  580, 920,  "SCT_SPOT_IT"));
        s.add(new Stage(ahoy,  620, 1620, "SCT_LAND_AHOY"));
        s.add(homeStage(720, 960, "SCT_HOME"));
        return toArray(s);
    }

    // =========================================================================================
    // 8. SHY_PEEKABOO (~15.0s) — 3 rounds: double cover, one-eye cheeky peeks, HUGE surprise pop!
    // =========================================================================================
    private static Stage[] buildShyPeekaboo() {
        List<Stage> s = new ArrayList<>();
        // Both hands covering face snugly
        int[] hideC   = pose(new int[]{56, 184, 176}, new int[]{184, 56, 64},  LEG_READY_R, LEG_READY_L, 118, 118, 120, 124);
        int[] hideWigL = pose(new int[]{56, 184, 176}, new int[]{184, 56, 64}, rollLeg(LEG_READY_R, -2), rollLeg(LEG_READY_L, -2), 118, 118, 130, 124);
        int[] hideWigR = pose(new int[]{56, 184, 176}, new int[]{184, 56, 64}, rollLeg(LEG_READY_R, +2), rollLeg(LEG_READY_L, +2), 118, 118, 110, 124);
        // Round 1 open peekaboo!
        int[] boo1    = pose(new int[]{58, 146, 128}, new int[]{182, 94, 112}, LEG_STRETCH_R, LEG_STRETCH_L, 104, 104, 120, 112);
        // Sneaky 1-hand peek Right (R drops slightly, L still hides)
        int[] peekR   = pose(new int[]{94, 174, 144}, new int[]{184, 56, 64},  rollLeg(LEG_POISE_R, +2), rollLeg(LEG_POISE_L, +2), 110, 118, 104, 116);
        // Sneaky 1-hand peek Left (L drops slightly, R still hides)
        int[] peekL   = pose(new int[]{56, 184, 176}, new int[]{146, 66, 96},  rollLeg(LEG_POISE_R, -2), rollLeg(LEG_POISE_L, -2), 118, 110, 136, 116);
        // Round 3 HUGE surprise!
        int[] booBig  = pose(new int[]{40, 144, 122}, new int[]{200, 96, 118}, LEG_STRETCH_R, LEG_STRETCH_L, 100, 100, 120, 109);
        int[] giggle  = pose(new int[]{74, 172, 152}, new int[]{166, 68, 88},  LEG_POISE_R, LEG_POISE_L, 112, 112, 128, 116);

        // Round 1
        s.add(new Stage(hideC,    640, 980,  "PEEK_HIDE1"));
        s.add(new Stage(hideWigL, 420, 560,  "PEEK_SHY_L"));
        s.add(new Stage(hideWigR, 440, 620,  "PEEK_SHY_R"));
        s.add(new Stage(boo1,     460, 1360, "PEEK_BOO1"));
        // Round 2: cheeky single-hand peeks
        s.add(new Stage(hideC,    540, 860,  "PEEK_HIDE2"));
        s.add(new Stage(peekR,    500, 1120, "PEEK_ONE_R"));
        s.add(new Stage(hideC,    460, 760,  "PEEK_HIDE3"));
        s.add(new Stage(peekL,    500, 1120, "PEEK_ONE_L"));
        // Round 3: dramatic hide & HUGE surprise pop!
        s.add(new Stage(hideC,    480, 900,  "PEEK_HIDE4"));
        s.add(new Stage(hideWigL, 440, 660,  "PEEK_WAIT_L"));
        s.add(new Stage(hideWigR, 440, 720,  "PEEK_WAIT_R"));
        s.add(new Stage(booBig,   480, 1560, "PEEK_BIG_BOO"));
        s.add(new Stage(giggle,   520, 920,  "PEEK_GIGGLE"));
        s.add(homeStage(680, 900, "PEEK_HOME"));
        return toArray(s);
    }

    // =========================================================================================
    // 9. DRAMATIC_BOW (~15.2s) — Grand Broadway bow, thank left/right audience, balcony wave, encore bow
    // =========================================================================================
    private static Stage[] buildDramaticBow() {
        List<Stage> s = new ArrayList<>();
        // Theatrical presentation: R across belly, L swept gracefully out
        int[] presentR = pose(new int[]{88, 184, 166}, new int[]{156, 86, 108}, LEG_STRETCH_R, LEG_STRETCH_L, 116, 104, 120, 113);
        int[] bowPre1  = pose(new int[]{86, 184, 166}, new int[]{152, 86, 108}, LEG_BOW_PRE_R, LEG_BOW_PRE_L, 116, 104, 120, 128);
        int[] bowLow1  = pose(new int[]{84, 184, 166}, new int[]{148, 88, 106}, LEG_BOW_LOW_R, LEG_BOW_LOW_L, 116, 104, 120, 138);
        // Thank left audience, then right audience
        int[] thankL   = pose(new int[]{94, 184, 148}, new int[]{172, 92, 114}, rollLeg(LEG_STRETCH_R, -2), rollLeg(LEG_STRETCH_L, -2), 116, 102, 148, 112);
        int[] thankR   = pose(new int[]{68, 148, 126}, new int[]{146, 56, 92},  rollLeg(LEG_STRETCH_R, +2), rollLeg(LEG_STRETCH_L, +2), 102, 116, 92, 112);
        // High theatrical wave to the balcony!
        int[] balcony  = pose(new int[]{42, 158, 128}, new int[]{198, 82, 112}, LEG_STRETCH_R, LEG_STRETCH_L, 102, 102, 120, 108);
        // Encore bow mirrored (L across chest, R swept wide)
        int[] presentL = pose(new int[]{84, 154, 132}, new int[]{152, 56, 74},  LEG_STRETCH_R, LEG_STRETCH_L, 104, 116, 120, 113);
        int[] bowLow2  = pose(new int[]{92, 152, 134}, new int[]{156, 56, 74},  LEG_BOW_LOW_R, LEG_BOW_LOW_L, 104, 116, 120, 138);

        s.add(new Stage(presentR, 660, 980,  "BOW_PRESENT1"));
        s.add(new Stage(bowPre1,  620, 740,  "BOW_PRE1"));
        s.add(new Stage(bowLow1,  660, 1620, "BOW_LOW1"));
        s.add(new Stage(bowPre1,  600, 680,  "BOW_RISE1"));
        s.add(new Stage(thankL,   680, 1360, "BOW_THANK_L"));
        s.add(new Stage(thankR,   760, 1360, "BOW_THANK_R"));
        s.add(new Stage(balcony,  660, 1520, "BOW_BALCONY"));
        s.add(new Stage(presentL, 660, 960,  "BOW_ENCORE_PRE"));
        s.add(new Stage(bowLow2,  760, 1740, "BOW_ENCORE_LOW"));
        s.add(new Stage(presentL, 700, 1040, "BOW_ENCORE_RISE"));
        s.add(homeStage(720, 1020, "BOW_HOME"));
        return toArray(s);
    }

    // =========================================================================================
    // 10. AIR_DRUMMER (~15.2s) — Count-in clicks, snare/hi-hat groove, tom fills, roll, CRASH!
    // =========================================================================================
    private static Stage[] buildAirDrummer() {
        List<Stage> s = new ArrayList<>();
        // Count-in: drumsticks raised overhead clicking together!
        int[] clkOpen = pose(new int[]{52, 172, 148}, new int[]{188, 68, 92},  LEG_POISE_R, LEG_POISE_L, 108, 108, 120, 112);
        int[] clkHit  = pose(new int[]{58, 184, 162}, new int[]{182, 56, 78},  LEG_POISE_R, LEG_POISE_L, 116, 116, 120, 114);
        // Drum kit stance: R hits right/hi-hat, L hits snare center
        int[] hitR    = pose(new int[]{94, 176, 136}, new int[]{182, 58, 86},  rollLeg(LEG_READY_R, +2), rollLeg(LEG_READY_L, +2), 120, 106, 114, 121);
        int[] hitL    = pose(new int[]{58, 182, 154}, new int[]{146, 64, 104}, rollLeg(LEG_READY_R, -2), rollLeg(LEG_READY_L, -2), 106, 120, 126, 121);
        // Rack-tom / Floor-tom descending fill (left -> center -> right)
        int[] tomL    = pose(new int[]{76, 182, 148}, new int[]{154, 78, 98},  rollLeg(LEG_READY_R, -3), rollLeg(LEG_READY_L, -3), 112, 120, 138, 120);
        int[] tomMid  = pose(new int[]{88, 184, 142}, new int[]{152, 56, 98},  LEG_READY_R, LEG_READY_L, 118, 118, 120, 122);
        int[] tomFlr  = pose(new int[]{98, 160, 132}, new int[]{162, 54, 90},  rollLeg(LEG_READY_R, +3), rollLeg(LEG_READY_L, +3), 120, 110, 100, 122);
        // Fast snare roll alternating tight
        int[] rollR   = pose(new int[]{90, 184, 144}, new int[]{162, 56, 90},  LEG_READY_R, LEG_READY_L, 120, 108, 120, 122);
        int[] rollL   = pose(new int[]{78, 184, 150}, new int[]{150, 56, 96},  LEG_READY_R, LEG_READY_L, 108, 120, 120, 122);
        // Huge overhead CRASH cymbal smash!
        int[] crashUp = pose(new int[]{42, 152, 124}, new int[]{198, 88, 116}, LEG_STRETCH_R, LEG_STRETCH_L, 102, 102, 120, 109);
        int[] crashDn = pose(new int[]{80, 154, 128}, new int[]{160, 86, 112}, LEG_READY_R, LEG_READY_L, 120, 120, 120, 116);

        // Count-in: 1 - 2 - 3 - 4!
        s.add(new Stage(clkOpen, 520, 560, "DRM_CNT1"));
        s.add(new Stage(clkHit,  340, 420, "DRM_CNT2"));
        s.add(new Stage(clkOpen, 340, 420, "DRM_CNT3"));
        s.add(new Stage(clkHit,  340, 460, "DRM_CNT4"));
        // Main rock beat groove (8 hits!)
        s.add(new Stage(hitR,    420, 460, "DRM_BEAT1"));
        s.add(new Stage(hitL,    420, 460, "DRM_BEAT2"));
        s.add(new Stage(hitR,    420, 460, "DRM_BEAT3"));
        s.add(new Stage(hitL,    420, 460, "DRM_BEAT4"));
        s.add(new Stage(hitR,    400, 440, "DRM_BEAT5"));
        s.add(new Stage(hitL,    400, 440, "DRM_BEAT6"));
        // Crash #1
        s.add(new Stage(crashUp, 440, 500, "DRM_CRASH1_UP"));
        s.add(new Stage(crashDn, 400, 560, "DRM_CRASH1_HIT"));
        // Tom-tom fill left -> mid -> floor!
        s.add(new Stage(tomL,    440, 480, "DRM_TOM_L"));
        s.add(new Stage(tomMid,  400, 440, "DRM_TOM_MID"));
        s.add(new Stage(tomFlr,  420, 480, "DRM_TOM_FLR"));
        s.add(new Stage(tomMid,  400, 440, "DRM_TOM_MID2"));
        // Snare roll crescendo!
        s.add(new Stage(rollR,   340, 380, "DRM_ROLL1"));
        s.add(new Stage(rollL,   340, 380, "DRM_ROLL2"));
        s.add(new Stage(rollR,   320, 360, "DRM_ROLL3"));
        s.add(new Stage(rollL,   320, 360, "DRM_ROLL4"));
        s.add(new Stage(rollR,   320, 360, "DRM_ROLL5"));
        s.add(new Stage(rollL,   320, 360, "DRM_ROLL6"));
        // Tom cascade -> GIANT DOUBLE CRASH FINALE!
        s.add(new Stage(tomL,    400, 440, "DRM_END_TOM1"));
        s.add(new Stage(tomFlr,  440, 480, "DRM_END_TOM2"));
        s.add(new Stage(crashUp, 480, 620, "DRM_FINALE_UP"));
        s.add(new Stage(crashDn, 420, 620, "DRM_FINALE_CRASH"));
        s.add(new Stage(crashUp, 480, 960, "DRM_STICKS_HIGH"));
        s.add(homeStage(720, 820, "DRM_HOME"));
        return toArray(s);
    }

    // =========================================================================================
    // 11. DEEP_BREATH_ZEN (~15.4s) — Two complete yoga Sun Salutation inhale/exhale breath cycles
    // =========================================================================================
    private static Stage[] buildDeepBreathZen() {
        List<Stage> s = new ArrayList<>();
        // Prayer palms at heart
        int[] prayer  = pose(new int[]{82, 186, 168}, new int[]{158, 54, 72},  LEG_POISE_R, LEG_POISE_L, 114, 114, 120, 120);
        // Wide rising inhale
        int[] wideIn  = pose(new int[]{76, 146, 126}, new int[]{164, 94, 114}, LEG_STRETCH_R, LEG_STRETCH_L, 108, 108, 120, 114);
        // Full crown overhead inhale
        int[] crown   = pose(new int[]{40, 166, 126}, new int[]{200, 74, 114}, LEG_STRETCH_R, LEG_STRETCH_L, 104, 104, 120, 108);
        // Peaceful floating exhale with soft knee sink
        int[] exhale  = pose(new int[]{94, 182, 142}, new int[]{146, 58, 98},  LEG_READY_R, LEG_READY_L, 118, 118, 120, 124);
        // Heart-opening arms wide & chin lifted
        int[] openHrt = pose(new int[]{90, 142, 122}, new int[]{150, 98, 118}, LEG_STRETCH_R, LEG_STRETCH_L, 104, 104, 120, 110);
        // Gentle namaste bow
        int[] namaste = pose(new int[]{82, 186, 168}, new int[]{158, 54, 72},  LEG_BOW_PRE_R, LEG_BOW_PRE_L, 114, 114, 120, 132);

        // Cycle 1
        s.add(new Stage(prayer,  780, 1140, "ZEN_PRAYER1"));
        s.add(new Stage(wideIn,  920, 1160, "ZEN_INHALE1_WIDE"));
        s.add(new Stage(crown,   920, 1520, "ZEN_INHALE1_TOP"));
        s.add(new Stage(exhale,  980, 1420, "ZEN_EXHALE1"));
        // Cycle 2
        s.add(new Stage(prayer,  820, 1040, "ZEN_CENTER"));
        s.add(new Stage(openHrt, 920, 1420, "ZEN_OPEN_HEART"));
        s.add(new Stage(crown,   920, 1520, "ZEN_INHALE2_TOP"));
        s.add(new Stage(exhale,  980, 1380, "ZEN_EXHALE2"));
        s.add(new Stage(prayer,  800, 1060, "ZEN_PRAYER2"));
        s.add(new Stage(namaste, 820, 1520, "ZEN_NAMASTE"));
        s.add(homeStage(880, 1160, "ZEN_HOME"));
        return toArray(s);
    }

    // =========================================================================================
    // 12. ROBOT_POP_LOCK (~15.0s) — Rigid 90° mechanical ticks, head locks, pistons, power-glitch!
    // =========================================================================================
    private static Stage[] buildRobotPopLock() {
        List<Stage> s = new ArrayList<>();
        // Rigid 90-degree robot frame!
        int[] frame   = pose(new int[]{88, 162, 158}, new int[]{152, 78, 82},  LEG_POISE_R, LEG_POISE_L, 120, 120, 120, 118);
        int[] hdTickR = pose(new int[]{88, 162, 158}, new int[]{152, 78, 82},  LEG_POISE_R, LEG_POISE_L, 120, 120, 92, 118);
        int[] hdTickL = pose(new int[]{88, 162, 158}, new int[]{152, 78, 82},  LEG_POISE_R, LEG_POISE_L, 120, 120, 148, 118);
        // Right forearm snap up (isolated!), then Left forearm snap up!
        int[] isoR    = pose(new int[]{54, 162, 158}, new int[]{152, 78, 82},  LEG_POISE_R, LEG_POISE_L, 102, 120, 104, 116);
        int[] isoBoth = pose(new int[]{54, 162, 158}, new int[]{186, 78, 82},  LEG_STRETCH_R, LEG_STRETCH_L, 102, 102, 120, 114);
        // Piston offset locks!
        int[] pist1   = pose(new int[]{52, 184, 158}, new int[]{122, 56, 82},  rollLeg(LEG_READY_R, -3), rollLeg(LEG_READY_L, -3), 102, 120, 144, 118);
        int[] pist2   = pose(new int[]{118, 184, 158}, new int[]{188, 56, 82}, rollLeg(LEG_READY_R, +3), rollLeg(LEG_READY_L, +3), 120, 102, 96, 118);
        // T-bar mechanical extension
        int[] tBar    = pose(new int[]{88, 142, 122}, new int[]{152, 98, 118}, LEG_STRETCH_R, LEG_STRETCH_L, 104, 104, 120, 114);
        // Power-down glitch ticks (stutter drop -> sudden boot snap!)
        int[] gltch1  = pose(new int[]{104, 168, 142}, new int[]{136, 72, 98}, LEG_READY_R, LEG_READY_L, 116, 116, 110, 128);
        int[] gltch2  = pose(new int[]{118, 188, 130}, new int[]{122, 52, 110}, LEG_READY_R, LEG_READY_L, 120, 120, 128, 136);

        // Mechanical ticks (fast crisp moveMs, deliberate robotic freeze pauseMs!)
        s.add(new Stage(frame,   420, 740, "POP_FRAME"));
        s.add(new Stage(hdTickR, 300, 620, "POP_HEAD_R"));
        s.add(new Stage(hdTickL, 420, 620, "POP_HEAD_L"));
        s.add(new Stage(frame,   300, 560, "POP_HEAD_C"));
        s.add(new Stage(isoR,    340, 680, "POP_ISO_R"));
        s.add(new Stage(isoBoth, 340, 740, "POP_ISO_BOTH"));
        s.add(new Stage(tBar,    380, 780, "POP_TBAR"));
        s.add(new Stage(pist1,   460, 780, "POP_PIST1"));
        s.add(new Stage(pist2,   500, 780, "POP_PIST2"));
        s.add(new Stage(pist1,   500, 740, "POP_PIST3"));
        s.add(new Stage(pist2,   500, 740, "POP_PIST4"));
        s.add(new Stage(isoBoth, 460, 740, "POP_LOCK_HI"));
        // Power-down stutter glitch
        s.add(new Stage(gltch1,  360, 700, "POP_GLITCH1"));
        s.add(new Stage(gltch2,  340, 880, "POP_GLITCH2"));
        // Instant power-up snap!
        s.add(new Stage(tBar,    480, 960, "POP_REBOOT_SNAP"));
        s.add(new Stage(frame,   360, 720, "POP_FRAME_END"));
        s.add(homeStage(560, 760, "POP_HOME"));
        return toArray(s);
    }

    // =========================================================================================
    // 13. CHECK_MY_HANDS (~15.0s, SILENT) — Curious self-discovery inspecting right, left & both hands
    // =========================================================================================
    private static Stage[] buildCheckMyHands() {
        List<Stage> s = new ArrayList<>();
        int[] rUpA    = pose(new int[]{66, 184, 160}, new int[]{120, 38, 120}, LEG_POISE_R, LEG_POISE_L, 102, 120, 106, 122);
        int[] rUpB    = pose(new int[]{66, 184, 160}, new int[]{120, 38, 120}, LEG_POISE_R, LEG_POISE_L, 122, 120, 104, 120);
        int[] rReach  = pose(new int[]{62, 178, 126}, new int[]{120, 38, 120}, rollLeg(LEG_POISE_R, +2), rollLeg(LEG_POISE_L, +2), 108, 120, 108, 116);
        int[] lUpA    = pose(new int[]{120, 202, 120}, new int[]{174, 56, 80}, LEG_POISE_R, LEG_POISE_L, 120, 102, 134, 122);
        int[] lUpB    = pose(new int[]{120, 202, 120}, new int[]{174, 56, 80}, LEG_POISE_R, LEG_POISE_L, 120, 122, 136, 120);
        int[] lReach  = pose(new int[]{120, 202, 120}, new int[]{178, 62, 114}, rollLeg(LEG_POISE_R, -2), rollLeg(LEG_POISE_L, -2), 120, 108, 132, 116);
        int[] bothA   = pose(new int[]{68, 182, 158}, new int[]{172, 58, 82},  LEG_POISE_R, LEG_POISE_L, 102, 122, 116, 121);
        int[] bothB   = pose(new int[]{68, 182, 158}, new int[]{172, 58, 82},  LEG_POISE_R, LEG_POISE_L, 122, 102, 124, 121);
        int[] delight = pose(new int[]{56, 164, 138}, new int[]{184, 76, 102}, LEG_STRETCH_R, LEG_STRETCH_L, 108, 108, 120, 112);

        s.add(new Stage(rUpA,    660, 1120, "HND_R_LOOK"));
        s.add(new Stage(rUpB,    420, 880,  "HND_R_TURN1"));
        s.add(new Stage(rUpA,    420, 840,  "HND_R_TURN2"));
        s.add(new Stage(rReach,  560, 1120, "HND_R_REACH"));
        s.add(new Stage(lUpA,    740, 1140, "HND_L_LOOK"));
        s.add(new Stage(lUpB,    420, 880,  "HND_L_TURN1"));
        s.add(new Stage(lUpA,    420, 840,  "HND_L_TURN2"));
        s.add(new Stage(lReach,  560, 1120, "HND_L_REACH"));
        s.add(new Stage(bothA,   640, 1120, "HND_BOTH_A"));
        s.add(new Stage(bothB,   460, 960,  "HND_BOTH_B"));
        s.add(new Stage(bothA,   460, 960,  "HND_BOTH_A2"));
        s.add(new Stage(delight, 620, 1440, "HND_DELIGHT"));
        s.add(homeStage(720, 1080, "HND_HOME"));
        return toArray(s);
    }

    // =========================================================================================
    // 14. PLAYFUL_SHRUG (~15.0s, SILENT) — Look around, shrug #1, tap chin "hmm", bigger shrug #2!
    // =========================================================================================
    private static Stage[] buildPlayfulShrug() {
        List<Stage> s = new ArrayList<>();
        int[] lookL   = pose(new int[]{114, 198, 128}, new int[]{126, 42, 112}, rollLeg(LEG_POISE_R, -2), rollLeg(LEG_POISE_L, -2), 118, 118, 148, 116);
        int[] lookR   = pose(new int[]{114, 198, 128}, new int[]{126, 42, 112}, rollLeg(LEG_POISE_R, +2), rollLeg(LEG_POISE_L, +2), 118, 118, 92, 116);
        int[] shrug1  = pose(new int[]{90, 152, 148}, new int[]{150, 88, 92},   rollLeg(LEG_POISE_R, -2), rollLeg(LEG_POISE_L, -2), 102, 102, 134, 113);
        // Hand to chin "hmm..."
        int[] chin    = pose(new int[]{64, 184, 174}, new int[]{126, 56, 84},   LEG_POISE_R, LEG_POISE_L, 114, 118, 114, 112);
        int[] chinDn  = pose(new int[]{68, 184, 172}, new int[]{126, 56, 84},   LEG_POISE_R, LEG_POISE_L, 114, 118, 128, 126);
        // Bigger exaggerated shrug #2 with knee dip!
        int[] shrug2  = pose(new int[]{82, 144, 146}, new int[]{158, 96, 94},   rollLeg(LEG_READY_R, +2), rollLeg(LEG_READY_L, +2), 100, 100, 106, 112);
        // Playful "oh well!" relaxed wave-off
        int[] ohWell  = pose(new int[]{94, 166, 134}, new int[]{146, 74, 106},  LEG_STRETCH_R, LEG_STRETCH_L, 116, 116, 120, 115);

        s.add(new Stage(lookL,  640, 1180, "SHRG_LOOK_L"));
        s.add(new Stage(lookR,  720, 1180, "SHRG_LOOK_R"));
        s.add(new Stage(shrug1, 620, 1560, "SHRG_ONE"));
        s.add(new Stage(chin,   660, 1520, "SHRG_CHIN_UP"));
        s.add(new Stage(chinDn, 600, 1380, "SHRG_CHIN_DN"));
        s.add(new Stage(lookL,  640, 1040, "SHRG_CHECK_L"));
        s.add(new Stage(shrug2, 620, 1760, "SHRG_BIG"));
        s.add(new Stage(ohWell, 600, 1360, "SHRG_OHWELL"));
        s.add(new Stage(shrug1, 560, 1220, "SHRG_AGAIN"));
        s.add(homeStage(720, 1100, "SHRG_HOME"));
        return toArray(s);
    }

    // =========================================================================================
    // 15. VICTORY_DOUBLE_FLEX (~15.0s, SILENT) — Champion bodybuilder showcase & double-bicep flex!
    // =========================================================================================
    private static Stage[] buildVictoryDoubleFlex() {
        List<Stage> s = new ArrayList<>();
        // Front Double-Bicep: upper arms abducted out horizontally, elbows tightly curled in!
        int[] dblFlex = pose(new int[]{78, 146, 174}, new int[]{162, 94, 66},  LEG_STRETCH_R, LEG_STRETCH_L, 112, 112, 120, 111);
        int[] admR    = pose(new int[]{74, 144, 176}, new int[]{154, 86, 74},  rollLeg(LEG_STRETCH_R, +2), rollLeg(LEG_STRETCH_L, +2), 114, 112, 94, 113);
        int[] admL    = pose(new int[]{86, 154, 166}, new int[]{166, 96, 64},  rollLeg(LEG_STRETCH_R, -2), rollLeg(LEG_STRETCH_L, -2), 112, 114, 146, 113);
        // Classic archer/Arnold pose (R flexing, L extended heroically)
        int[] arnoldR = pose(new int[]{72, 146, 176}, new int[]{192, 86, 116}, rollLeg(LEG_POISE_R, +2), rollLeg(LEG_POISE_L, +2), 114, 104, 102, 110);
        int[] arnoldL = pose(new int[]{48, 154, 124}, new int[]{168, 94, 64},  rollLeg(LEG_POISE_R, -2), rollLeg(LEG_POISE_L, -2), 104, 114, 138, 110);
        // Most-muscular crunch -> explosive victory double-bicep!
        int[] crunch  = pose(new int[]{86, 176, 168}, new int[]{154, 64, 72},  LEG_READY_R, LEG_READY_L, 118, 118, 120, 122);
        int[] champ   = pose(new int[]{68, 142, 176}, new int[]{172, 98, 64},  LEG_STRETCH_R, LEG_STRETCH_L, 112, 112, 120, 109);

        s.add(new Stage(dblFlex, 660, 1420, "FLX_DOUBLE1"));
        s.add(new Stage(admR,    560, 1520, "FLX_ADMIRE_R"));
        s.add(new Stage(admL,    680, 1520, "FLX_ADMIRE_L"));
        s.add(new Stage(arnoldR, 640, 1480, "FLX_ARNOLD_R"));
        s.add(new Stage(arnoldL, 720, 1480, "FLX_ARNOLD_L"));
        s.add(new Stage(crunch,  620, 1320, "FLX_CRUNCH"));
        s.add(new Stage(champ,   600, 1860, "FLX_VICTORY"));
        s.add(new Stage(crunch,  540, 960,  "FLX_PUMP2"));
        s.add(new Stage(champ,   560, 1420, "FLX_FINAL"));
        s.add(homeStage(720, 1020, "FLX_HOME"));
        return toArray(s);
    }

    // =========================================================================================
    // 16. BALLET_GRACE (~15.2s) — First position, demi-plie, 5th crown, port de bras L/R, reverie
    // =========================================================================================
    private static Stage[] buildBalletGrace() {
        List<Stage> s = new ArrayList<>();
        // First position (soft rounded arms low in front)
        int[] first   = pose(new int[]{94, 178, 146}, new int[]{146, 62, 94},  LEG_POISE_R, LEG_POISE_L, 112, 112, 120, 115);
        // Demi-plie with graceful open second-position arms
        int[] plie    = pose(new int[]{82, 146, 136}, new int[]{158, 94, 104}, LEG_READY_R, LEG_READY_L, 104, 104, 120, 116);
        // Tall fifth-position crown (rounded arms high overhead)
        int[] crown   = pose(new int[]{42, 168, 144}, new int[]{198, 72, 96},  LEG_STRETCH_R, LEG_STRETCH_L, 106, 106, 120, 110);
        // Port de bras Left (L curved high, R gracefully extended side, gentle sway)
        int[] portL   = pose(new int[]{84, 144, 132}, new int[]{196, 74, 96},  rollLeg(LEG_STRETCH_R, -2), rollLeg(LEG_STRETCH_L, -2), 104, 106, 102, 112);
        // Port de bras Right (mirror)
        int[] portR   = pose(new int[]{44, 166, 144}, new int[]{156, 96, 108}, rollLeg(LEG_STRETCH_R, +2), rollLeg(LEG_STRETCH_L, +2), 106, 104, 138, 112);
        // Graceful reverie bow curtsy
        int[] curtsy  = pose(new int[]{96, 152, 134}, new int[]{144, 88, 106}, LEG_BOW_PRE_R, LEG_BOW_PRE_L, 106, 106, 120, 128);

        s.add(new Stage(first,  780, 1120, "BAL_FIRST"));
        s.add(new Stage(plie,   860, 1320, "BAL_PLIE1"));
        s.add(new Stage(crown,  880, 1460, "BAL_CROWN1"));
        s.add(new Stage(portL,  860, 1540, "BAL_PORT_L"));
        s.add(new Stage(crown,  800, 1160, "BAL_CROWN_MID"));
        s.add(new Stage(portR,  860, 1540, "BAL_PORT_R"));
        s.add(new Stage(plie,   880, 1360, "BAL_PLIE2"));
        s.add(new Stage(crown,  860, 1460, "BAL_CROWN2"));
        s.add(new Stage(first,  760, 1040, "BAL_CLOSE"));
        s.add(new Stage(curtsy, 800, 1460, "BAL_CURTSY"));
        s.add(homeStage(820, 1060, "BAL_HOME"));
        return toArray(s);
    }

    // =========================================================================================
    // 17. CHEERLEADER_HYPE (~15.0s) — High-V, Low-V, L-motions, clap-punch combo, pom-pom hype!
    // =========================================================================================
    private static Stage[] buildCheerleaderHype() {
        List<Stage> s = new ArrayList<>();
        int[] highV   = pose(new int[]{42, 150, 120}, new int[]{198, 90, 120}, LEG_STRETCH_R, LEG_STRETCH_L, 104, 104, 120, 109);
        int[] lowV    = pose(new int[]{108, 154, 122}, new int[]{132, 86, 118}, LEG_READY_R, LEG_READY_L, 114, 114, 120, 117);
        int[] diagL   = pose(new int[]{108, 156, 124}, new int[]{198, 72, 118}, rollLeg(LEG_STRETCH_R, -2), rollLeg(LEG_STRETCH_L, -2), 114, 102, 136, 111);
        int[] diagR   = pose(new int[]{42, 168, 122}, new int[]{132, 84, 116}, rollLeg(LEG_STRETCH_R, +2), rollLeg(LEG_STRETCH_L, +2), 102, 114, 104, 111);
        // Front clap!
        int[] clap    = pose(new int[]{80, 186, 160}, new int[]{160, 54, 80},  LEG_READY_R, LEG_READY_L, 116, 116, 120, 116);
        // Pom-pom shakes overhead
        int[] pomA    = pose(new int[]{42, 156, 132}, new int[]{198, 84, 108}, rollLeg(LEG_STRETCH_R, +2), rollLeg(LEG_STRETCH_L, +2), 100, 116, 112, 110);
        int[] pomB    = pose(new int[]{42, 156, 132}, new int[]{198, 84, 108}, rollLeg(LEG_STRETCH_R, -2), rollLeg(LEG_STRETCH_L, -2), 116, 100, 128, 110);
        // T-motion wide
        int[] tCheer  = pose(new int[]{84, 142, 120}, new int[]{156, 98, 120}, LEG_POISE_R, LEG_POISE_L, 104, 104, 120, 113);

        s.add(new Stage(highV,  560, 820,  "CHR_HIGH_V1"));
        s.add(new Stage(lowV,   520, 720,  "CHR_LOW_V1"));
        s.add(new Stage(diagL,  560, 780,  "CHR_DIAG_L"));
        s.add(new Stage(diagR,  620, 780,  "CHR_DIAG_R"));
        s.add(new Stage(tCheer, 520, 740,  "CHR_T_MOTION"));
        // Clap -> Punch R -> Clap -> Punch L -> Clap -> High-V!
        s.add(new Stage(clap,   460, 560,  "CHR_CLAP1"));
        s.add(new Stage(diagR,  480, 680,  "CHR_PUNCH_R"));
        s.add(new Stage(clap,   460, 560,  "CHR_CLAP2"));
        s.add(new Stage(diagL,  480, 680,  "CHR_PUNCH_L"));
        s.add(new Stage(clap,   460, 560,  "CHR_CLAP3"));
        s.add(new Stage(highV,  500, 760,  "CHR_HIGH_V2"));
        // Pom-pom hype shakes!
        s.add(new Stage(pomA,   360, 460,  "CHR_POM1"));
        s.add(new Stage(pomB,   360, 460,  "CHR_POM2"));
        s.add(new Stage(pomA,   360, 460,  "CHR_POM3"));
        s.add(new Stage(pomB,   360, 460,  "CHR_POM4"));
        // Big finale: Low-V -> High-V hold!
        s.add(new Stage(lowV,   520, 640,  "CHR_FINALE_LO"));
        s.add(new Stage(highV,  520, 1340, "CHR_FINALE_HI"));
        s.add(homeStage(680, 820, "CHR_HOME"));
        return toArray(s);
    }

    // =========================================================================================
    // 18. CURIOUS_EAVESDROP (~15.0s, SILENT) — Alert freeze, cup R ear, cup L ear, lean in, glance!
    // =========================================================================================
    private static Stage[] buildCuriousEavesdrop() {
        List<Stage> s = new ArrayList<>();
        int[] alert   = pose(new int[]{108, 194, 134}, new int[]{132, 46, 106}, LEG_POISE_R, LEG_POISE_L, 118, 118, 120, 114);
        int[] cupR    = pose(new int[]{56, 166, 174}, new int[]{126, 46, 108},  rollLeg(LEG_POISE_R, +2), rollLeg(LEG_POISE_L, +2), 104, 118, 94, 117);
        int[] cupL    = pose(new int[]{114, 194, 132}, new int[]{184, 74, 66},  rollLeg(LEG_POISE_R, -2), rollLeg(LEG_POISE_L, -2), 118, 104, 146, 117);
        // Lean forward cupping BOTH ears intently
        int[] bothEar = pose(new int[]{58, 168, 174}, new int[]{182, 72, 66},   LEG_BOW_PRE_R, LEG_BOW_PRE_L, 104, 104, 120, 124);
        int[] bothL   = pose(new int[]{58, 168, 174}, new int[]{182, 72, 66},   LEG_BOW_PRE_R, LEG_BOW_PRE_L, 104, 104, 138, 124);
        int[] bothR   = pose(new int[]{58, 168, 174}, new int[]{182, 72, 66},   LEG_BOW_PRE_R, LEG_BOW_PRE_L, 104, 104, 102, 124);
        int[] glanceL = pose(new int[]{108, 192, 136}, new int[]{132, 48, 104}, LEG_POISE_R, LEG_POISE_L, 118, 118, 150, 115);
        int[] glanceR = pose(new int[]{108, 192, 136}, new int[]{132, 48, 104}, LEG_POISE_R, LEG_POISE_L, 118, 118, 90, 115);

        s.add(new Stage(alert,   560, 960,  "EAV_ALERT"));
        s.add(new Stage(cupR,    640, 1680, "EAV_CUP_R"));
        s.add(new Stage(alert,   580, 860,  "EAV_WAIT"));
        s.add(new Stage(cupL,    640, 1680, "EAV_CUP_L"));
        s.add(new Stage(bothEar, 660, 1380, "EAV_LEAN_BOTH"));
        s.add(new Stage(bothL,   520, 1140, "EAV_BOTH_L"));
        s.add(new Stage(bothR,   620, 1140, "EAV_BOTH_R"));
        s.add(new Stage(glanceL, 680, 1220, "EAV_GLANCE_L"));
        s.add(new Stage(glanceR, 720, 1220, "EAV_GLANCE_R"));
        s.add(new Stage(alert,   560, 1080, "EAV_NOTHING"));
        s.add(homeStage(680, 1040, "EAV_HOME"));
        return toArray(s);
    }

    // =========================================================================================
    // 19. AIR_GUITAR_RIFF (~15.2s) — Held fret neck, rhythmic strums, high solo shred, windmill smash!
    // =========================================================================================
    private static Stage[] buildAirGuitarRiff() {
        List<Stage> s = new ArrayList<>();
        // Left hand grips neck forward-left; Right hand strums across belly!
        int[] strUp   = pose(new int[]{74, 180, 158}, new int[]{154, 62, 104}, rollLeg(LEG_READY_R, -2), rollLeg(LEG_READY_L, -2), 104, 114, 132, 117);
        int[] strDn   = pose(new int[]{106, 174, 142}, new int[]{154, 62, 104}, rollLeg(LEG_READY_R, +2), rollLeg(LEG_READY_L, +2), 120, 114, 122, 122);
        // Fret slide mid-neck + power chug
        int[] fretMidU = pose(new int[]{78, 180, 156}, new int[]{168, 72, 98},  rollLeg(LEG_READY_R, -2), rollLeg(LEG_READY_L, -2), 104, 110, 136, 115);
        int[] fretMidD = pose(new int[]{104, 174, 144}, new int[]{168, 72, 98}, rollLeg(LEG_READY_R, +2), rollLeg(LEG_READY_L, +2), 120, 110, 126, 121);
        // High-fret rock solo! Left neck raised high, head tilted back rocking out!
        int[] soloU   = pose(new int[]{72, 176, 156}, new int[]{184, 82, 96},   rollLeg(LEG_STRETCH_R, -2), rollLeg(LEG_STRETCH_L, -2), 104, 106, 140, 110);
        int[] soloD   = pose(new int[]{102, 172, 142}, new int[]{184, 82, 96},  rollLeg(LEG_POISE_R, +2), rollLeg(LEG_POISE_L, +2), 120, 106, 130, 114);
        // Pete Townshend dramatic right-arm windmill -> BIG power-chord smash!
        int[] windHi  = pose(new int[]{40, 156, 122}, new int[]{172, 74, 100},  LEG_STRETCH_R, LEG_STRETCH_L, 102, 110, 112, 109);
        int[] smashDn = pose(new int[]{114, 164, 134}, new int[]{164, 70, 104}, LEG_READY_R, LEG_READY_L, 120, 112, 124, 122);

        // Intro strap-on & opening power chord
        s.add(new Stage(strUp,    560, 640,  "GTR_STRAP"));
        s.add(new Stage(strDn,    380, 520,  "GTR_CHORD1"));
        // Main riff (rhythmic strumming!)
        s.add(new Stage(strUp,    360, 420,  "GTR_RIFF_U1"));
        s.add(new Stage(strDn,    360, 440,  "GTR_RIFF_D1"));
        s.add(new Stage(strUp,    360, 420,  "GTR_RIFF_U2"));
        s.add(new Stage(strDn,    360, 480,  "GTR_RIFF_D2"));
        // Fret shift up-neck chugs
        s.add(new Stage(fretMidU, 380, 440,  "GTR_MID_U1"));
        s.add(new Stage(fretMidD, 360, 460,  "GTR_MID_D1"));
        s.add(new Stage(fretMidU, 360, 440,  "GTR_MID_U2"));
        s.add(new Stage(fretMidD, 360, 500,  "GTR_MID_D2"));
        // High-fret rock shred solo!
        s.add(new Stage(soloU,    440, 520,  "GTR_SOLO_U1"));
        s.add(new Stage(soloD,    360, 440,  "GTR_SOLO_D1"));
        s.add(new Stage(soloU,    360, 440,  "GTR_SOLO_U2"));
        s.add(new Stage(soloD,    360, 440,  "GTR_SOLO_D2"));
        s.add(new Stage(soloU,    380, 680,  "GTR_BEND_HOLD"));
        // Windmill #1 -> Smash!
        s.add(new Stage(windHi,   480, 560,  "GTR_WIND1"));
        s.add(new Stage(smashDn,  520, 680,  "GTR_SMASH1"));
        // Return riff beat
        s.add(new Stage(fretMidU, 420, 480,  "GTR_OUT_U"));
        s.add(new Stage(fretMidD, 380, 480,  "GTR_OUT_D"));
        // Windmill #2 -> GRAND POWER-CHORD FINALE!
        s.add(new Stage(windHi,   500, 680,  "GTR_WIND2"));
        s.add(new Stage(smashDn,  540, 1280, "GTR_FINALE_HOLD"));
        s.add(homeStage(720, 860, "GTR_HOME"));
        return toArray(s);
    }

    // =========================================================================================
    // 20. ROYAL_SALUTE (~15.0s) — Rigid attention, crisp salute scan, hand-on-heart, grand welcome
    // =========================================================================================
    private static Stage[] buildRoyalSalute() {
        List<Stage> s = new ArrayList<>();
        int[] atten   = pose(new int[]{118, 200, 122}, new int[]{122, 40, 118}, LEG_STRETCH_R, LEG_STRETCH_L, 120, 120, 120, 113);
        // Crisp right-hand salute to brow
        int[] salC    = pose(new int[]{54, 166, 172}, new int[]{122, 40, 118},  LEG_STRETCH_R, LEG_STRETCH_L, 102, 120, 120, 112);
        int[] salL    = pose(new int[]{54, 166, 172}, new int[]{122, 40, 118},  LEG_STRETCH_R, LEG_STRETCH_L, 102, 120, 142, 112);
        int[] salR    = pose(new int[]{54, 166, 172}, new int[]{122, 40, 118},  LEG_STRETCH_R, LEG_STRETCH_L, 102, 120, 98, 112);
        // Ceremonial hand over heart
        int[] heart   = pose(new int[]{82, 186, 172}, new int[]{122, 40, 118},  LEG_POISE_R, LEG_POISE_L, 114, 120, 120, 115);
        // Grand royal open-arms welcome!
        int[] welcome = pose(new int[]{74, 144, 124}, new int[]{166, 96, 116},  LEG_STRETCH_R, LEG_STRETCH_L, 104, 104, 120, 112);
        // Dignified slight bow of respect
        int[] respect = pose(new int[]{94, 174, 138}, new int[]{146, 66, 102},  LEG_BOW_PRE_R, LEG_BOW_PRE_L, 114, 114, 120, 128);

        s.add(new Stage(atten,   600, 1120, "SAL_ATTENTION"));
        s.add(new Stage(salC,    580, 1420, "SAL_HOLD_C"));
        s.add(new Stage(salL,    620, 1180, "SAL_SCAN_L"));
        s.add(new Stage(salR,    720, 1180, "SAL_SCAN_R"));
        s.add(new Stage(salC,    560, 1060, "SAL_RETURN_C"));
        s.add(new Stage(atten,   580, 1040, "SAL_DROP_ATTN"));
        s.add(new Stage(heart,   620, 1860, "SAL_HEART"));
        s.add(new Stage(welcome, 680, 2120, "SAL_WELCOME"));
        s.add(new Stage(respect, 720, 1520, "SAL_RESPECT_BOW"));
        s.add(new Stage(atten,   620, 940,  "SAL_FINAL_ATTN"));
        s.add(homeStage(680, 920, "SAL_HOME"));
        return toArray(s);
    }
}
