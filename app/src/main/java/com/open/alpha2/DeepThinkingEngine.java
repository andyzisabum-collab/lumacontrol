package com.open.alpha2;

import com.open.alpha2.AutonomousLifeChoreographer.Stage;

import java.util.List;
import java.util.Random;

/**
 * Pure-Java Neural Cortex &amp; Spatial Mind Engine powering Thinking Mode 2.0.
 *
 * <p>Maintains a live 7-sector spatial attention radar (pan 86..154 deg), tracks real sonar
 * distances, visual objects, faces, and curiosity heat per sector, runs a multi-stage cognitive
 * cycle (PERCEIVE -&gt; QUESTION -&gt; HYPOTHESIZE -&gt; SYNTHESIZE -&gt; EUREKA -&gt; MEMORY),
 * synthesizes grounded first-person thoughts, and generates 3D-URDF-verified expressive stationary
 * postures (Chin Ponder, Curious Lean-In, Spatial Survey, Eureka Spark, Zen Breath) so Thinking
 * Mode feels genuinely sentient both physically and in the live Neural Cortex UI.</p>
 */
public final class DeepThinkingEngine {

    /** 6-stage cognitive pipeline cycled continuously while Thinking Mode is active. */
    public enum CognitiveStage {
        PERCEIVE(0, "PERCEIVE", "Perceiving", 6, 7),
        QUESTION(1, "QUESTION", "Questioning", 4, 8),
        HYPOTHESIZE(2, "HYPOTHESIZE", "Hypothesizing", 5, 8),
        SYNTHESIZE(3, "SYNTHESIZE", "Synthesizing", 5, 9),
        EUREKA(4, "EUREKA", "Eureka Spark", 3, 9),
        MEMORY(5, "MEMORY", "Memory Weave", 7, 6);

        public final int index;
        public final String code;
        public final String label;
        public final int ledColor;
        public final int ledBrightness;

        CognitiveStage(int index, String code, String label, int ledColor, int ledBrightness) {
            this.index = index;
            this.code = code;
            this.label = label;
            this.ledColor = ledColor;
            this.ledBrightness = ledBrightness;
        }
    }

    /** Expressive stationary thinking postures (all 3D-URDF-verified, flat-sole balanced). */
    public enum ThinkingPosture {
        SURVEY_POISE("SURVEY_POISE", "Spatial Survey"),
        CHIN_PONDER("CHIN_PONDER", "Chin Ponder"),
        LEAN_CURIOUS("LEAN_CURIOUS", "Curious Lean-In"),
        EUREKA_SPARK("EUREKA_SPARK", "Eureka Spark"),
        ZEN_BREATHE("ZEN_BREATHE", "Zen Reflection");

        public final String id;
        public final String label;

        ThinkingPosture(String id, String label) {
            this.id = id;
            this.label = label;
        }
    }

    /** Spatial radar sector (7 sectors from Far Left pan=86 to Far Right pan=154). */
    public static final class Sector {
        public final int index;
        public final int panDeg;
        public final int tiltDeg;
        public final String label;
        public int sonarCm = -1;
        public int interest = 20;     // 0..100 curiosity heat
        public String tag = "unscanned"; // unscanned, clear, object, person, wall, floor
        public String detail = "";
        public long lastScannedMs = 0L;
        public int scanCount = 0;

        Sector(int index, int panDeg, int tiltDeg, String label) {
            this.index = index;
            this.panDeg = panDeg;
            this.tiltDeg = tiltDeg;
            this.label = label;
        }
    }

    /** Result of a single cognitive step — carries thought, stage, LEDs, and expressive posture! */
    public static final class ThoughtDecision {
        public final CognitiveStage stage;
        public final ThinkingPosture posture;
        public final int sectorIndex;
        public final int targetPanDeg;
        public final int targetTiltDeg;
        public final String thoughtText;
        public final String hypothesis;
        public final String thoughtKind;
        public final int ledColor;
        public final int ledBrightness;
        public final Stage[] postureStages;

        ThoughtDecision(CognitiveStage stage, ThinkingPosture posture, int sectorIndex,
                int targetPanDeg, int targetTiltDeg, String thoughtText, String hypothesis,
                String thoughtKind, int ledColor, int ledBrightness, Stage[] postureStages) {
            this.stage = stage;
            this.posture = posture;
            this.sectorIndex = sectorIndex;
            this.targetPanDeg = targetPanDeg;
            this.targetTiltDeg = targetTiltDeg;
            this.thoughtText = thoughtText;
            this.hypothesis = hypothesis;
            this.thoughtKind = thoughtKind;
            this.ledColor = ledColor;
            this.ledBrightness = ledBrightness;
            this.postureStages = postureStages;
        }
    }

    public static final int SECTOR_COUNT = 7;

    private static final int[] SECTOR_PANS  = {86, 98, 110, 120, 130, 142, 154};
    private static final int[] SECTOR_TILTS = {120, 115, 126, 118, 126, 115, 120};
    private static final String[] SECTOR_LABELS = {
            "Far Left", "Mid Left", "Near Left", "Center", "Near Right", "Mid Right", "Far Right"
    };

    // 3D-URDF-Verified Leg Templates (identical to AutonomousLifeChoreographer)
    private static final int[] LEG_BOOT_R    = {120, 63, 145, 135, 120};
    private static final int[] LEG_BOOT_L    = {120, 177, 95, 105, 120};
    private static final int[] LEG_POISE_R   = {119, 77, 128, 160, 119};
    private static final int[] LEG_POISE_L   = {121, 162, 109, 82, 119};
    private static final int[] LEG_STRETCH_R = {119, 85, 135, 159, 119};
    private static final int[] LEG_STRETCH_L = {121, 155, 105, 81, 119};
    private static final int[] LEG_BEND_R    = {119, 37, 103, 154, 119};
    private static final int[] LEG_BEND_L    = {121, 203, 137, 86, 119};
    private static final int[] ARM_HOME_R    = {120, 205, 120};
    private static final int[] ARM_HOME_L    = {120, 35, 120};

    private static final int TREND_MAX = 16;

    private final Random rng;
    private final Sector[] sectors = new Sector[SECTOR_COUNT];
    private final int[] focusHist = new int[TREND_MAX];
    private final int[] curiosityHist = new int[TREND_MAX];
    private final int[] creativityHist = new int[TREND_MAX];
    private int histCount = 0;
    private int histHead = 0;
    private CognitiveStage currentStage = CognitiveStage.PERCEIVE;
    private ThinkingPosture currentPosture = ThinkingPosture.SURVEY_POISE;
    private int activeSectorIdx = 3;
    private int focusPct = 64;
    private int curiosityPct = 72;
    private int creativityPct = 58;
    private int noveltyPct = 42;
    private int mapCoveragePct = 0;
    private int thoughtCount = 0;
    private int sparkCount = 0;
    private int cycleStep = 0;
    private boolean yellowLedActive = false;
    private String activeHypothesis = "Mapping the room's depth contours and watching for movement...";
    private String headlineThought = "Neural cortex awake — scanning the room to build a living spatial map.";

    public DeepThinkingEngine(long seed) {
        this.rng = new Random(seed);
        reset();
    }

    public synchronized void reset() {
        for (int i = 0; i < SECTOR_COUNT; i++) {
            sectors[i] = new Sector(i, SECTOR_PANS[i], SECTOR_TILTS[i], SECTOR_LABELS[i]);
        }
        histCount = 0;
        histHead = 0;
        currentStage = CognitiveStage.PERCEIVE;
        currentPosture = ThinkingPosture.SURVEY_POISE;
        activeSectorIdx = 3;
        focusPct = 66;
        curiosityPct = 74;
        creativityPct = 56;
        noveltyPct = 42;
        mapCoveragePct = 0;
        thoughtCount = 0;
        sparkCount = 0;
        cycleStep = 0;
        yellowLedActive = false;
        pushTrendSample(focusPct, curiosityPct, creativityPct);
        activeHypothesis = "Initializing 7-sector spatial radar across the room...";
        headlineThought = "Neural cortex awake — scanning the room to build a living spatial map.";
    }

    public synchronized void setYellowLedActive(boolean active) {
        this.yellowLedActive = active;
    }

    private void pushTrendSample(int f, int cu, int cr) {
        focusHist[histHead] = f;
        curiosityHist[histHead] = cu;
        creativityHist[histHead] = cr;
        histHead = (histHead + 1) % TREND_MAX;
        if (histCount < TREND_MAX) histCount++;
    }

    /** Picks the most compelling next sector (unscanned first, then highest curiosity/staleness). */
    public synchronized int pickNextSector(long nowMs) {
        int bestIdx = (activeSectorIdx + 1) % SECTOR_COUNT;
        double bestScore = -1e9;
        for (int i = 0; i < SECTOR_COUNT; i++) {
            if (i == activeSectorIdx) continue;
            Sector s = sectors[i];
            double ageSec = s.lastScannedMs == 0L ? 90.0 : Math.min(60.0, (nowMs - s.lastScannedMs) / 1000.0);
            double unscannedBonus = (s.scanCount == 0) ? 55.0 : 0.0;
            double score = unscannedBonus + ageSec * 1.4 + s.interest * 0.45 + rng.nextDouble() * 8.0;
            if (score > bestScore) {
                bestScore = score;
                bestIdx = i;
            }
        }
        activeSectorIdx = bestIdx;
        return bestIdx;
    }

    public synchronized int sectorPan(int idx) {
        return sectors[clampIdx(idx)].panDeg;
    }

    public synchronized int sectorTilt(int idx) {
        return sectors[clampIdx(idx)].tiltDeg;
    }

    /**
     * Records live sensory data for {@code sectorIdx}, updates neural metrics &amp; spatial map,
     * advances the cognitive stage, and returns a grounded first-person thought + expressive posture.
     */
    public synchronized ThoughtDecision stepCognition(
            int sectorIdx, long nowMs, int sonarCm,
            boolean faceVisible, String personName,
            boolean wallVisible, boolean floorItemVisible,
            List<String> detectedObjects, List<String> roomMemory,
            String forcedSpark) {

        int idx = clampIdx(sectorIdx);
        activeSectorIdx = idx;
        Sector sec = sectors[idx];
        int prevSonar = sec.sonarCm;
        sec.sonarCm = sonarCm;
        sec.lastScannedMs = nowMs;
        sec.scanCount++;

        String objLabel = (detectedObjects != null && !detectedObjects.isEmpty()) ? detectedObjects.get(0) : "";
        boolean sonarChanged = (prevSonar > 0 && sonarCm > 0 && Math.abs(sonarCm - prevSonar) >= 18);

        if (faceVisible) {
            sec.tag = "person";
            sec.detail = (personName != null && !personName.isEmpty()) ? personName : "human";
            sec.interest = 96;
        } else if (floorItemVisible) {
            sec.tag = "floor";
            sec.detail = objLabel.isEmpty() ? "floor item" : objLabel;
            sec.interest = 88;
        } else if (!objLabel.isEmpty()) {
            sec.tag = "object";
            sec.detail = objLabel;
            sec.interest = 76;
        } else if (wallVisible || (sonarCm > 0 && sonarCm <= 45)) {
            sec.tag = "wall";
            sec.detail = sonarCm > 0 ? (sonarCm + "cm barrier") : "wall";
            sec.interest = 48;
        } else {
            sec.tag = "clear";
            sec.detail = sonarCm > 0 ? (sonarCm + "cm open") : "open space";
            sec.interest = sonarChanged ? 70 : Math.max(24, sec.interest - 6);
        }

        // Compute spatial radar coverage (sectors scanned within last 45s)
        int mapped = 0;
        int freshestOpenSector = -1;
        int maxOpenSonar = -1;
        int closestSector = -1;
        int minSonar = 9999;
        for (Sector s : sectors) {
            if (s.scanCount > 0 && (nowMs - s.lastScannedMs) <= 45_000L) mapped++;
            if (s.sonarCm > maxOpenSonar) {
                maxOpenSonar = s.sonarCm;
                freshestOpenSector = s.index;
            }
            if (s.sonarCm > 0 && s.sonarCm < minSonar) {
                minSonar = s.sonarCm;
                closestSector = s.index;
            }
        }
        mapCoveragePct = Math.round((mapped * 100f) / SECTOR_COUNT);

        // Choose cognitive stage & expressive posture
        CognitiveStage nextStage;
        ThinkingPosture nextPosture;
        String kind;

        if (forcedSpark != null && !forcedSpark.isEmpty()) {
            sparkCount++;
        }
        if ("eureka".equals(forcedSpark)) {
            nextStage = CognitiveStage.EUREKA;
            nextPosture = ThinkingPosture.EUREKA_SPARK;
            kind = "eureka";
        } else if ("ponder".equals(forcedSpark)) {
            nextStage = CognitiveStage.HYPOTHESIZE;
            nextPosture = ThinkingPosture.CHIN_PONDER;
            kind = "reflect";
        } else if ("focus".equals(forcedSpark)) {
            nextStage = CognitiveStage.SYNTHESIZE;
            nextPosture = ThinkingPosture.LEAN_CURIOUS;
            kind = "reflect";
        } else if ("memory".equals(forcedSpark)) {
            nextStage = CognitiveStage.MEMORY;
            nextPosture = ThinkingPosture.ZEN_BREATHE;
            kind = "memory";
        } else if ("scan".equals(forcedSpark)) {
            nextStage = CognitiveStage.PERCEIVE;
            nextPosture = ThinkingPosture.LEAN_CURIOUS;
            kind = "vision";
        } else if (faceVisible) {
            nextStage = CognitiveStage.SYNTHESIZE;
            nextPosture = ThinkingPosture.SURVEY_POISE;
            kind = "face";
        } else {
            CognitiveStage[] ring = CognitiveStage.values();
            nextStage = ring[cycleStep % ring.length];
            cycleStep++;
            switch (nextStage) {
                case PERCEIVE:
                    nextPosture = ThinkingPosture.SURVEY_POISE;
                    kind = "vision";
                    break;
                case QUESTION:
                    nextPosture = (floorItemVisible || sonarChanged || !objLabel.isEmpty())
                            ? ThinkingPosture.LEAN_CURIOUS : ThinkingPosture.SURVEY_POISE;
                    kind = "reflect";
                    break;
                case HYPOTHESIZE:
                    nextPosture = ThinkingPosture.CHIN_PONDER;
                    kind = "reflect";
                    break;
                case SYNTHESIZE:
                    nextPosture = ThinkingPosture.CHIN_PONDER;
                    kind = "reflect";
                    break;
                case EUREKA:
                    nextPosture = ThinkingPosture.EUREKA_SPARK;
                    kind = "eureka";
                    break;
                case MEMORY:
                default:
                    nextPosture = ThinkingPosture.ZEN_BREATHE;
                    kind = "memory";
                    break;
            }
        }

        // Update 5 live neural metrics + trend history ring buffer
        if (faceVisible) {
            focusPct = clampPct(focusPct + 14);
            curiosityPct = clampPct(curiosityPct + 8);
            creativityPct = clampPct(creativityPct + 6);
            noveltyPct = clampPct(noveltyPct + 12);
        } else if ("focus".equals(forcedSpark)) {
            focusPct = clampPct(Math.max(focusPct + 18, 86));
            curiosityPct = clampPct(curiosityPct + 3);
            creativityPct = clampPct(creativityPct + 4);
            noveltyPct = clampPct(noveltyPct + 2);
        } else if ("memory".equals(forcedSpark)) {
            focusPct = clampPct(focusPct + 4);
            curiosityPct = clampPct(curiosityPct + 6);
            creativityPct = clampPct(creativityPct + 5);
            noveltyPct = clampPct(Math.max(22, noveltyPct - 8));
        } else if (nextStage == CognitiveStage.EUREKA) {
            focusPct = clampPct(focusPct + 10);
            curiosityPct = clampPct(curiosityPct + 6);
            creativityPct = clampPct(creativityPct + 18);
            noveltyPct = clampPct(noveltyPct + 14);
        } else if (nextStage == CognitiveStage.HYPOTHESIZE || nextStage == CognitiveStage.SYNTHESIZE) {
            focusPct = clampPct(focusPct + 6);
            creativityPct = clampPct(creativityPct + 9);
            curiosityPct = clampPct(curiosityPct - 2 + (sonarChanged ? 12 : 0));
            noveltyPct = clampPct(noveltyPct + (sonarChanged ? 18 : 2));
        } else if (nextStage == CognitiveStage.MEMORY) {
            focusPct = clampPct(focusPct - 4);
            creativityPct = clampPct(creativityPct - 3);
            curiosityPct = clampPct(curiosityPct + 5);
            noveltyPct = clampPct(noveltyPct - 5);
        } else {
            focusPct = clampPct(62 + (mapped * 4) + rng.nextInt(10));
            curiosityPct = clampPct(64 + (sonarChanged ? 18 : 0) + (objLabel.isEmpty() ? 0 : 12) + rng.nextInt(8));
            creativityPct = clampPct(54 + (thoughtCount % 5) * 7 + rng.nextInt(8));
            noveltyPct = clampPct(34 + (sonarChanged ? 32 : 0) + (sec.scanCount == 1 ? 26 : 0)
                    + (objLabel.isEmpty() ? 0 : 12) + rng.nextInt(10));
        }
        pushTrendSample(focusPct, curiosityPct, creativityPct);

        currentStage = nextStage;
        currentPosture = nextPosture;
        thoughtCount++;

        String thought = synthesizeThought(nextStage, sec, sonarChanged, prevSonar, faceVisible,
                personName, floorItemVisible, objLabel, roomMemory, freshestOpenSector, maxOpenSonar,
                closestSector, minSonar);
        headlineThought = thought;
        activeHypothesis = buildHypothesis(sec, freshestOpenSector, maxOpenSonar, closestSector,
                minSonar, faceVisible, personName, objLabel, roomMemory);

        int ledCol = faceVisible ? 2 : nextStage.ledColor;
        int ledBri = faceVisible ? 8 : nextStage.ledBrightness;
        Stage[] stages = buildPostureStages(nextPosture, sec.panDeg, sec.tiltDeg);

        return new ThoughtDecision(nextStage, nextPosture, idx, sec.panDeg, sec.tiltDeg,
                thought, activeHypothesis, kind, ledCol, ledBri, stages);
    }

    private String synthesizeThought(CognitiveStage st, Sector sec, boolean sonarChanged,
            int prevSonar, boolean faceVisible, String personName, boolean floorItemVisible,
            String objLabel, List<String> roomMemory, int openIdx, int maxOpenSonar,
            int closeIdx, int minSonar) {

        String sonarBit = sec.sonarCm > 0 ? (sec.sonarCm + " cm") : "clear sightline";
        String memSample = (roomMemory != null && !roomMemory.isEmpty())
                ? roomMemory.get(thoughtCount % roomMemory.size()) : "";

        if (faceVisible) {
            String who = (personName != null && !personName.isEmpty()) ? personName : "someone";
            return "Locked onto " + who + " in my " + sec.label + " sector — tracking your expression and updating my social memory!";
        }
        if (sonarChanged) {
            return "Wait — depth in " + sec.label + " just shifted from " + prevSonar
                    + " cm to " + sec.sonarCm + " cm! Did something move over there?";
        }
        if (floorItemVisible) {
            return "Spotted a kickable object near the floor in " + sec.label
                    + " (" + sonarBit + ") — estimating its bearing and center of mass.";
        }

        switch (st) {
            case PERCEIVE:
                if (!objLabel.isEmpty()) {
                    return "Scanning " + sec.label + " (" + sonarBit + ") — spotting '" + objLabel
                            + "' and plotting it onto my 7-sector spatial radar.";
                }
                return "Sweeping " + sec.label + " (" + sonarBit + ") — " + mapCoveragePct
                        + "% of the room radar is now mapped and fresh.";
            case QUESTION:
                if (closeIdx >= 0 && openIdx >= 0 && closeIdx != openIdx) {
                    return "Comparing geometry: " + sectors[closeIdx].label + " is tight (" + minSonar
                            + " cm) while " + sectors[openIdx].label + " opens up (" + maxOpenSonar
                            + " cm) — what's beyond the open lane?";
                }
                return "Studying light and depth across " + sec.label
                        + " — wondering if anything interesting is tucked just out of sight.";
            case HYPOTHESIZE:
                if (!memSample.isEmpty()) {
                    return "Connecting dots with my spatial memory ('" + memSample
                            + "') — hypothesizing this room layout hasn't changed much.";
                }
                return "Resting chin on hand... hypothesizing the safest, widest path starts toward "
                        + (openIdx >= 0 ? sectors[openIdx].label : sec.label) + ".";
            case SYNTHESIZE:
                return "Fusing camera sightline + sonar depth across " + mapCoveragePct
                        + "% of my radar — room feels calm, balanced, and ready for exploration.";
            case EUREKA:
                if (openIdx >= 0 && maxOpenSonar > 0) {
                    return "Eureka! My mental map is crystal clear — widest runway is "
                            + sectors[openIdx].label + " at " + maxOpenSonar + " cm!";
                }
                if (!objLabel.isEmpty()) {
                    return "Aha! Recognizing '" + objLabel + "' in " + sec.label
                            + " completes my mental snapshot of this corner!";
                }
                return "Aha! Everything in my " + SECTOR_COUNT
                        + "-sector room radar lines up cleanly — storing this mental map!";
            case MEMORY:
            default:
                int memCount = roomMemory != null ? roomMemory.size() : 0;
                return "Taking a serene breath and weaving " + sec.label + " into long-term memory ("
                        + memCount + " landmarks remembered, " + thoughtCount + " thoughts logged).";
        }
    }

    private String buildHypothesis(Sector sec, int openIdx, int maxOpenSonar,
            int closeIdx, int minSonar, boolean faceVisible, String personName,
            String objLabel, List<String> roomMemory) {
        if (faceVisible) {
            String who = (personName != null && !personName.isEmpty()) ? personName : "a friendly human";
            return "Social focus: " + who + " is present in " + sec.label + ".";
        }
        if (openIdx >= 0 && maxOpenSonar > 0 && closeIdx >= 0 && minSonar < 9999 && openIdx != closeIdx) {
            return "Clear corridor at " + sectors[openIdx].label + " (" + maxOpenSonar
                    + " cm); closest barrier at " + sectors[closeIdx].label + " (" + minSonar + " cm).";
        }
        if (!objLabel.isEmpty()) {
            return "Tracking object '" + objLabel + "' in " + sec.label + " sector.";
        }
        if (roomMemory != null && !roomMemory.isEmpty()) {
            return "Cross-referencing " + roomMemory.size() + " remembered room landmarks.";
        }
        return "Mapping 7-sector spatial radar (" + mapCoveragePct + "% coverage).";
    }

    /**
     * Builds 3D-URDF-verified, rock-solid stationary thinking posture sequences (every pose keeps
     * soles flat, COMx squarely inside sole, torso &lt;= 12 deg, legM &gt;= 16 deg, maxVel &lt;= 160 deg/s).
     */
    public static Stage[] buildPostureStages(ThinkingPosture posture, int panDeg, int tiltDeg) {
        int pan = clampInt(panDeg, 84, 156);
        int tilt = clampInt(tiltDeg, 108, 136);
        int rollOff = pan > 128 ? +2 : (pan < 112 ? -2 : 0);

        switch (posture) {
            case CHIN_PONDER: {
                int[] lR = rollLeg(LEG_POISE_R, rollOff);
                int[] lL = rollLeg(LEG_POISE_L, rollOff);
                int[] s1 = compose(new int[]{64, 186, 166}, new int[]{114, 42, 108}, lR, lL, 108, 118, pan, Math.max(109, tilt - 4));
                int[] s2 = compose(new int[]{60, 184, 168}, new int[]{114, 44, 106}, lR, lL, 106, 118, clampInt(pan + (rollOff >= 0 ? 6 : -6), 84, 156), Math.max(108, tilt - 6));
                int[] s3 = compose(ARM_HOME_R, ARM_HOME_L, LEG_BOOT_R, LEG_BOOT_L, 120, 120, pan, tilt);
                return new Stage[] {
                        new Stage(s1, 600, 920, "THINK_CHIN1"),
                        new Stage(s2, 520, 860, "THINK_CHIN2"),
                        new Stage(s3, 560, 580, "THINK_HOME")
                };
            }
            case LEAN_CURIOUS: {
                int[] s1 = compose(new int[]{132, 190, 130}, new int[]{108, 50, 110}, LEG_BEND_R, LEG_BEND_L, 114, 114, pan, clampInt(tilt + 8, 112, 144));
                int[] s2 = compose(new int[]{104, 186, 144}, new int[]{108, 50, 110}, LEG_BEND_R, LEG_BEND_L, 110, 114, clampInt(pan + 8, 84, 156), clampInt(tilt + 6, 112, 144));
                int[] s3 = compose(ARM_HOME_R, ARM_HOME_L, LEG_BOOT_R, LEG_BOOT_L, 120, 120, pan, 120);
                return new Stage[] {
                        new Stage(s1, 560, 820, "THINK_LEAN_IN"),
                        new Stage(s2, 500, 740, "THINK_LEAN_PEEK"),
                        new Stage(s3, 560, 580, "THINK_LEAN_HOME")
                };
            }
            case EUREKA_SPARK: {
                int[] s1 = compose(new int[]{46, 162, 144}, new int[]{136, 48, 104}, LEG_STRETCH_R, LEG_STRETCH_L, 102, 118, pan, 110);
                int[] s2 = compose(new int[]{42, 156, 136}, new int[]{142, 52, 100}, LEG_STRETCH_R, LEG_STRETCH_L, 104, 118, pan, 122);
                int[] s3 = compose(new int[]{46, 162, 144}, new int[]{136, 48, 104}, LEG_STRETCH_R, LEG_STRETCH_L, 102, 118, pan, 112);
                int[] s4 = compose(ARM_HOME_R, ARM_HOME_L, LEG_BOOT_R, LEG_BOOT_L, 120, 120, 120, 118);
                return new Stage[] {
                        new Stage(s1, 520, 620, "EUREKA_LIFT"),
                        new Stage(s2, 340, 420, "EUREKA_NOD1"),
                        new Stage(s3, 340, 460, "EUREKA_NOD2"),
                        new Stage(s4, 540, 560, "EUREKA_HOME")
                };
            }
            case ZEN_BREATHE: {
                int[] s1 = compose(new int[]{94, 174, 136}, new int[]{146, 66, 104}, LEG_STRETCH_R, LEG_STRETCH_L, 110, 110, 120, 112);
                int[] s2 = compose(new int[]{106, 188, 132}, new int[]{134, 52, 108}, LEG_POISE_R, LEG_POISE_L, 116, 116, pan, 120);
                int[] s3 = compose(ARM_HOME_R, ARM_HOME_L, LEG_BOOT_R, LEG_BOOT_L, 120, 120, pan, 118);
                return new Stage[] {
                        new Stage(s1, 660, 880, "ZEN_INHALE"),
                        new Stage(s2, 660, 820, "ZEN_EXHALE"),
                        new Stage(s3, 520, 540, "ZEN_HOME")
                };
            }
            case SURVEY_POISE:
            default: {
                int[] lR = rollLeg(LEG_POISE_R, rollOff);
                int[] lL = rollLeg(LEG_POISE_L, rollOff);
                int[] s1 = compose(new int[]{108, 194, 134}, new int[]{132, 46, 106}, lR, lL, 114, 114, pan, tilt);
                int[] s2 = compose(ARM_HOME_R, ARM_HOME_L, LEG_BOOT_R, LEG_BOOT_L, 120, 120, pan, tilt);
                return new Stage[] {
                        new Stage(s1, 540, 780, "SURVEY_LOOK"),
                        new Stage(s2, 480, 500, "SURVEY_SETTLE")
                };
            }
        }
    }

    /** Serializes live Neural Cortex &amp; 7-sector spatial radar telemetry as JSON string (pure Java, no Android deps). */
    public synchronized String toJsonString() {
        StringBuilder sb = new StringBuilder(896);
        sb.append("{\"stage\":\"").append(currentStage.code).append('"')
          .append(",\"stageLabel\":\"").append(currentStage.label).append('"')
          .append(",\"stageIndex\":").append(currentStage.index)
          .append(",\"posture\":\"").append(currentPosture.id).append('"')
          .append(",\"postureLabel\":\"").append(currentPosture.label).append('"')
          .append(",\"activeSector\":").append(activeSectorIdx)
          .append(",\"activePanDeg\":").append(sectors[activeSectorIdx].panDeg)
          .append(",\"focus\":").append(focusPct)
          .append(",\"curiosity\":").append(curiosityPct)
          .append(",\"creativity\":").append(creativityPct)
          .append(",\"novelty\":").append(noveltyPct)
          .append(",\"mapCoverage\":").append(mapCoveragePct)
          .append(",\"thoughtCount\":").append(thoughtCount)
          .append(",\"sparkCount\":").append(sparkCount)
          .append(",\"yellowLedActive\":").append(yellowLedActive)
          .append(",\"hypothesis\":\"").append(esc(activeHypothesis)).append('"')
          .append(",\"headline\":\"").append(esc(headlineThought)).append('"')
          .append(",\"trend\":{");
        sb.append("\"focus\":[");
        appendRing(sb, focusHist);
        sb.append("],\"curiosity\":[");
        appendRing(sb, curiosityHist);
        sb.append("],\"creativity\":[");
        appendRing(sb, creativityHist);
        sb.append("]},\"sectors\":[");
        for (int i = 0; i < SECTOR_COUNT; i++) {
            Sector s = sectors[i];
            if (i > 0) sb.append(',');
            sb.append("{\"i\":").append(s.index)
              .append(",\"pan\":").append(s.panDeg)
              .append(",\"label\":\"").append(s.label).append('"')
              .append(",\"sonarCm\":").append(s.sonarCm)
              .append(",\"interest\":").append(s.interest)
              .append(",\"tag\":\"").append(s.tag).append('"')
              .append(",\"detail\":\"").append(esc(s.detail)).append('"')
              .append(",\"scans\":").append(s.scanCount).append('}');
        }
        sb.append("]}");
        return sb.toString();
    }

    private void appendRing(StringBuilder sb, int[] arr) {
        int start = (histCount < TREND_MAX) ? 0 : histHead;
        for (int i = 0; i < histCount; i++) {
            if (i > 0) sb.append(',');
            sb.append(arr[(start + i) % TREND_MAX]);
        }
    }

    public synchronized int getMapCoveragePct() { return mapCoveragePct; }
    public synchronized int getThoughtCount() { return thoughtCount; }
    public synchronized CognitiveStage getCurrentStage() { return currentStage; }

    private static int[] rollLeg(int[] base, int rollOff) {
        return new int[]{base[0] + rollOff, base[1], base[2], base[3], base[4] + rollOff};
    }

    private static int[] compose(int[] armR, int[] armL, int[] legR, int[] legL,
            int wR, int wL, int pan, int tilt) {
        return AutonomousLifeChoreographer.composePose(armR, armL, legR, legL, wR, wL, pan, tilt);
    }

    private static int clampIdx(int idx) {
        return Math.max(0, Math.min(SECTOR_COUNT - 1, idx));
    }

    private static int clampInt(int v, int lo, int hi) {
        return Math.max(lo, Math.min(hi, v));
    }

    private static int clampPct(int v) {
        return Math.max(15, Math.min(99, v));
    }

    private static String esc(String s) {
        if (s == null) return "";
        StringBuilder out = new StringBuilder(s.length() + 8);
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '\\') out.append("\\\\");
            else if (c == '"') out.append("\\\"");
            else if (c == '\n' || c == '\r') out.append(' ');
            else out.append(c);
        }
        return out.toString();
    }
}
