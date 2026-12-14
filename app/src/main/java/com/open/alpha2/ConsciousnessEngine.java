package com.open.alpha2;

import java.util.Locale;
import java.util.Random;

/**
 * Continuous affective state, sensory fusion, attention, and impulse engine for Luma ("99% Alive").
 *
 * <p>Pure Java (zero Android framework dependencies) so it can be deterministically unit-tested
 * on the JVM and ticked safely at 5-10 Hz on Alpha2. Fuses live camera perception (faces, known
 * people, legs, scene novelty), ultrasonic sonar proximity deltas, voice/mic activity, and time
 * into continuous emotional drives ({@code curiosity}, {@code energy}, {@code sociability},
 * {@code valence}, {@code arousal}, {@code boredom}), an {@link AttentionFocus}, a human-readable
 * {@link Mood}, expressive eye-LED hints, and stochastic full-body micro-behavior {@link Impulse}s.</p>
 */
public final class ConsciousnessEngine {

    public enum Mood {
        DELIGHTED("delighted", 2, 7),
        ATTENTIVE("attentive", 6, 7),
        STARTLED("startled", 3, 8),
        PLAYFUL("playful", 4, 7),
        CURIOUS("curious", 6, 5),
        CONTEMPLATIVE("contemplative", 5, 5),
        RESTLESS("restless", 3, 4),
        SLEEPY("sleepy", 1, 2);

        public final String id;
        public final int ledColor;
        public final int ledBrightness;

        Mood(String id, int ledColor, int ledBrightness) {
            this.id = id;
            this.ledColor = ledColor;
            this.ledBrightness = ledBrightness;
        }
    }

    public enum AttentionFocus {
        WANDERING("wandering"),
        TRACKING_FACE("tracking_face"),
        LINGERING_GAZE("lingering_gaze"),
        LOOKING_UP_AT_PERSON("looking_up"),
        REACTING_NEARBY("reacting_nearby"),
        ATTENTIVE_VOICE("listening"),
        RESTING("resting");

        public final String id;

        AttentionFocus(String id) {
            this.id = id;
        }
    }

    public enum Impulse {
        NONE("none", 0L),
        CURIOUS_HEAD_COCK("curious_head_cock", 2600L),
        WEIGHT_SHIFT_LEFT("weight_shift_left", 3600L),
        WEIGHT_SHIFT_RIGHT("weight_shift_right", 3600L),
        HAPPY_PERK("happy_perk", 2200L),
        GENTLE_NOD("gentle_nod", 1600L),
        STRETCH_SETTLE("stretch_settle", 3800L),
        PLAYFUL_BOUNCE("playful_bounce", 2400L),
        DOUBLE_TAKE("double_take", 1900L),
        BORED_SIGH("bored_sigh", 3200L),
        STARTLED_PERK("startled_perk", 1800L);

        public final String id;
        public final long defaultDurationMs;

        Impulse(String id, long defaultDurationMs) {
            this.id = id;
            this.defaultDurationMs = defaultDurationMs;
        }
    }

    /** Immutable snapshot read by LivingIdleController and AutonomyCenter telemetry. */
    public static final class Snapshot {
        public final float curiosity;
        public final float energy;
        public final float sociability;
        public final float valence;
        public final float arousal;
        public final float boredom;
        public final float breathHz;
        public final Mood mood;
        public final AttentionFocus focus;
        public final Impulse activeImpulse;
        public final float impulseProgress; // 0..1 while active
        public final boolean faceLocked;
        public final float faceX;
        public final float faceY;
        public final float faceSize;
        public final String focusedPersonName;
        public final boolean legsPrompt;
        public final float legsX;
        public final String innerThought;

        Snapshot(float curiosity, float energy, float sociability, float valence, float arousal,
                float boredom, float breathHz, Mood mood, AttentionFocus focus,
                Impulse activeImpulse, float impulseProgress,
                boolean faceLocked, float faceX, float faceY, float faceSize,
                String focusedPersonName, boolean legsPrompt, float legsX, String innerThought) {
            this.curiosity = curiosity;
            this.energy = energy;
            this.sociability = sociability;
            this.valence = valence;
            this.arousal = arousal;
            this.boredom = boredom;
            this.breathHz = breathHz;
            this.mood = mood;
            this.focus = focus;
            this.activeImpulse = activeImpulse;
            this.impulseProgress = impulseProgress;
            this.faceLocked = faceLocked;
            this.faceX = faceX;
            this.faceY = faceY;
            this.faceSize = faceSize;
            this.focusedPersonName = focusedPersonName;
            this.legsPrompt = legsPrompt;
            this.legsX = legsX;
            this.innerThought = innerThought;
        }
    }

    private static final long FACE_LOCK_TIMEOUT_MS = 1_350L;
    private static final long FACE_LINGER_TIMEOUT_MS = 3_400L;
    private static final long LEGS_TIMEOUT_MS = 2_400L;
    private static final long NEARBY_STARTLE_HOLD_MS = 2_600L;
    private static final long VOICE_HOLD_MS = 2_200L;
    private static final long MIN_IMPULSE_GAP_MS = 3_600L;
    private static final long MAX_IMPULSE_GAP_MS = 7_800L;

    private final Random random;
    private final Object lock = new Object();

    // Continuous affective drives
    private float curiosity = 0.64f;
    private float energy = 0.78f;
    private float sociability = 0.66f;
    private float valence = 0.36f;
    private float arousal = 0.46f;
    private float boredom = 0.0f;

    // Live sensory state
    private boolean faceCurrentlyVisible = false;
    private float faceX = 0.5f;
    private float faceY = 0.45f;
    private float faceSize = 0.0f;
    private long lastFaceAtMs = 0L;
    private long faceStreakStartMs = 0L;
    private String focusedPersonName = "";

    private float legsX = 0.5f;
    private long lastLegsAtMs = 0L;

    private int lastSonarCm = -1;
    private long lastSonarAtMs = 0L;
    private long lastNearbyStartleAtMs = 0L;

    private boolean voiceActive = false;
    private long lastVoiceAtMs = 0L;

    private boolean resting = false;

    // Active micro-behavior impulse
    private Impulse activeImpulse = Impulse.NONE;
    private long impulseStartMs = 0L;
    private long impulseDurationMs = 0L;
    private long nextImpulseEarliestMs = 0L;
    private Impulse lastNonNoneImpulse = Impulse.NONE;

    private Mood currentMood = Mood.CURIOUS;
    private AttentionFocus currentFocus = AttentionFocus.WANDERING;
    private String innerThought = "Awake and taking in the room around me.";
    private long lastThoughtChangeMs = 0L;

    public ConsciousnessEngine() {
        this(new Random());
    }

    public ConsciousnessEngine(Random random) {
        this.random = random != null ? random : new Random();
    }

    /** Called whenever camera detects a face (cx, cy in [0,1], size ~ width ratio [0,1]). */
    public void onFaceObserved(long nowMs, float cx, float cy, float size, String knownName) {
        synchronized (lock) {
            boolean newlyFound = !faceCurrentlyVisible || (nowMs - lastFaceAtMs > FACE_LINGER_TIMEOUT_MS);
            faceCurrentlyVisible = true;
            faceX = clamp01(cx);
            faceY = clamp01(cy);
            faceSize = clamp01(size);
            lastFaceAtMs = nowMs;
            if (knownName != null && !knownName.trim().isEmpty()) {
                focusedPersonName = knownName.trim();
            }

            // Emotional response to human presence
            boredom = Math.max(0f, boredom - 0.35f);
            sociability = clamp01(sociability + 0.06f);
            curiosity = clamp01(curiosity + 0.04f);
            energy = clamp01(energy + 0.025f);
            valence = clampRange(valence + (focusedPersonName.isEmpty() ? 0.06f : 0.10f), -1f, 1f);
            arousal = clamp01(arousal + 0.05f);

            if (newlyFound) {
                faceStreakStartMs = nowMs;
                triggerImpulseLocked(nowMs, Impulse.HAPPY_PERK, true);
                innerThought = focusedPersonName.isEmpty()
                        ? "Oh! Someone is right here — locking eye contact."
                        : ("I see " + focusedPersonName + "! Feeling bright and attentive.");
                lastThoughtChangeMs = nowMs;
            } else if (nowMs - faceStreakStartMs > 4_000L
                    && activeImpulse == Impulse.NONE
                    && nowMs >= nextImpulseEarliestMs
                    && random.nextFloat() < 0.25f) {
                triggerImpulseLocked(nowMs, Impulse.GENTLE_NOD, false);
            }
        }
    }

    /** Called when camera sees legs (lower body) without a face yet. */
    public void onLegsObserved(long nowMs, float cx, float confidence) {
        synchronized (lock) {
            legsX = clamp01(cx);
            lastLegsAtMs = nowMs;
            boredom = Math.max(0f, boredom - 0.18f);
            curiosity = clamp01(curiosity + 0.08f * clamp01(confidence));
            arousal = clamp01(arousal + 0.06f);
            if (!faceCurrentlyVisible && (nowMs - lastThoughtChangeMs > 2_500L)) {
                innerThought = "Someone is standing right beside me — looking up to find their face.";
                lastThoughtChangeMs = nowMs;
            }
        }
    }

    /** Called with ultrasonic front sonar readings (cm; <=0 means invalid/no reading). */
    public void onSonarReading(long nowMs, int cm) {
        if (cm <= 0 || cm > 350) return;
        synchronized (lock) {
            if (lastSonarCm > 0 && (nowMs - lastSonarAtMs) <= 1_800L) {
                int delta = cm - lastSonarCm;
                // Sudden approach closer than 85 cm -> startled/curious perk-up!
                if (delta <= -14 && cm <= 85 && (nowMs - lastNearbyStartleAtMs) > 6_000L) {
                    lastNearbyStartleAtMs = nowMs;
                    boredom = Math.max(0f, boredom - 0.40f);
                    arousal = clamp01(arousal + 0.28f);
                    curiosity = clamp01(curiosity + 0.20f);
                    triggerImpulseLocked(nowMs, Impulse.STARTLED_PERK, true);
                    innerThought = "Something stepped closer (" + cm + " cm) — perking up to check!";
                    lastThoughtChangeMs = nowMs;
                }
            }
            lastSonarCm = cm;
            lastSonarAtMs = nowMs;
        }
    }

    /** Called when Xiaozhi voice/mic activity changes. */
    public void onVoiceActivity(long nowMs, boolean active) {
        synchronized (lock) {
            boolean becameActive = active && !voiceActive;
            voiceActive = active;
            if (active) {
                lastVoiceAtMs = nowMs;
                boredom = Math.max(0f, boredom - 0.22f);
                arousal = clamp01(arousal + 0.04f);
                sociability = clamp01(sociability + 0.04f);
                if (becameActive) {
                    triggerImpulseLocked(nowMs, Impulse.GENTLE_NOD, false);
                    innerThought = "Listening attentively to your voice.";
                    lastThoughtChangeMs = nowMs;
                }
            }
        }
    }

    /** Called when AI vision or autonomy discovers something interesting or recognizes a name. */
    public void onNovelObservation(long nowMs, String summary, String recognizedPerson) {
        synchronized (lock) {
            boredom = Math.max(0f, boredom - 0.45f);
            curiosity = clamp01(curiosity + 0.16f);
            valence = clampRange(valence + 0.12f, -1f, 1f);
            if (recognizedPerson != null && !recognizedPerson.trim().isEmpty()) {
                focusedPersonName = recognizedPerson.trim();
            }
            if (summary != null && !summary.trim().isEmpty()) {
                String clean = summary.trim();
                if (clean.length() > 78) clean = clean.substring(0, 75).trim() + "...";
                innerThought = clean;
                lastThoughtChangeMs = nowMs;
            }
        }
    }

    /** Called when external motion/interaction wakes or engages the robot. */
    public void onInteractionWake(long nowMs) {
        synchronized (lock) {
            resting = false;
            boredom = Math.max(0f, boredom - 0.50f);
            energy = clamp01(energy + 0.12f);
            arousal = clamp01(arousal + 0.10f);
        }
    }

    /** Called when servos are slackened / resting. */
    public void setResting(boolean rest) {
        synchronized (lock) {
            this.resting = rest;
            if (rest) {
                activeImpulse = Impulse.NONE;
                currentFocus = AttentionFocus.RESTING;
                currentMood = Mood.SLEEPY;
                arousal = Math.min(arousal, 0.18f);
                innerThought = "Resting calmly with all servos relaxed.";
            }
        }
    }

    /**
     * Advances internal affective dynamics, attention focus, mood classification, and spontaneous
     * living impulses by {@code dtSec}, returning an immutable {@link Snapshot}.
     */
    public Snapshot tick(long nowMs, float dtSec, boolean idleStanding, int externalBoredomPct) {
        float dt = Math.max(0.01f, Math.min(1.5f, dtSec));
        synchronized (lock) {
            if (resting) {
                currentFocus = AttentionFocus.RESTING;
                currentMood = Mood.SLEEPY;
                return buildSnapshotLocked(nowMs, false, false);
            }

            boolean faceRecent = lastFaceAtMs > 0L && (nowMs - lastFaceAtMs) <= FACE_LOCK_TIMEOUT_MS;
            boolean faceLinger = !faceRecent && lastFaceAtMs > 0L && (nowMs - lastFaceAtMs) <= FACE_LINGER_TIMEOUT_MS;
            boolean legsRecent = !faceRecent && lastLegsAtMs > 0L && (nowMs - lastLegsAtMs) <= LEGS_TIMEOUT_MS;
            boolean nearbyRecent = lastNearbyStartleAtMs > 0L && (nowMs - lastNearbyStartleAtMs) <= NEARBY_STARTLE_HOLD_MS;
            boolean voiceRecent = voiceActive || (lastVoiceAtMs > 0L && (nowMs - lastVoiceAtMs) <= VOICE_HOLD_MS);

            if (!faceRecent && !faceLinger) {
                faceCurrentlyVisible = false;
                if (lastFaceAtMs > 0L && (nowMs - lastFaceAtMs) > 25_000L) {
                    focusedPersonName = "";
                }
            }

            // 1) Homeostatic drift of continuous emotional drives
            if (faceRecent || voiceRecent) {
                boredom = approach(boredom, 0.0f, dt * 0.18f);
                valence = approach(valence, focusedPersonName.isEmpty() ? 0.62f : 0.85f, dt * 0.08f);
                arousal = approach(arousal, 0.62f, dt * 0.08f);
                energy = approach(energy, 0.84f, dt * 0.03f);
                curiosity = approach(curiosity, 0.72f, dt * 0.05f);
            } else {
                // Gradually sync mild boredom when alone & quiet; keep curiosity alive so it still looks around
                float targetBoredom = Math.max(
                        clamp01(externalBoredomPct / 100f),
                        idleStanding ? Math.min(0.88f, boredom + dt * 0.0055f) : boredom);
                boredom = approach(boredom, targetBoredom, dt * 0.04f);
                float baseArousal = 0.46f - boredom * 0.22f;
                arousal = approach(arousal, clamp01(baseArousal), dt * 0.05f);
                float baseValence = 0.30f - boredom * 0.38f;
                valence = approach(valence, clampRange(baseValence, -0.5f, 0.9f), dt * 0.03f);
                float baseCuriosity = 0.66f - boredom * 0.20f;
                curiosity = approach(curiosity, clamp01(baseCuriosity), dt * 0.03f);
                energy = approach(energy, 0.72f - boredom * 0.25f, dt * 0.02f);
                sociability = approach(sociability, 0.68f + boredom * 0.12f, dt * 0.015f);
            }

            // 2) Attention focus resolution (priority order)
            if (faceRecent) {
                currentFocus = AttentionFocus.TRACKING_FACE;
            } else if (nearbyRecent) {
                currentFocus = AttentionFocus.REACTING_NEARBY;
            } else if (legsRecent) {
                currentFocus = AttentionFocus.LOOKING_UP_AT_PERSON;
            } else if (voiceRecent) {
                currentFocus = AttentionFocus.ATTENTIVE_VOICE;
            } else if (faceLinger) {
                currentFocus = AttentionFocus.LINGERING_GAZE;
            } else {
                currentFocus = AttentionFocus.WANDERING;
            }

            // 3) Mood classification from continuous affective space
            if (nearbyRecent) {
                currentMood = Mood.STARTLED;
            } else if (faceRecent && (valence >= 0.58f || !focusedPersonName.isEmpty())) {
                currentMood = Mood.DELIGHTED;
            } else if (faceRecent || voiceRecent || legsRecent) {
                currentMood = Mood.ATTENTIVE;
            } else if (boredom >= 0.78f) {
                currentMood = Mood.SLEEPY;
            } else if (boredom >= 0.52f) {
                currentMood = Mood.RESTLESS;
            } else if (energy >= 0.74f && curiosity >= 0.62f && valence >= 0.28f) {
                currentMood = Mood.PLAYFUL;
            } else if (curiosity >= 0.52f) {
                currentMood = Mood.CURIOUS;
            } else {
                currentMood = Mood.CONTEMPLATIVE;
            }

            // 4) Advance or schedule stochastic micro-behavior impulses when standing idle
            if (activeImpulse != Impulse.NONE) {
                if (nowMs - impulseStartMs >= impulseDurationMs) {
                    activeImpulse = Impulse.NONE;
                    long gap = MIN_IMPULSE_GAP_MS
                            + (long) (random.nextFloat() * (MAX_IMPULSE_GAP_MS - MIN_IMPULSE_GAP_MS));
                    // Higher arousal/curiosity = livelier frequency; sleepy = slower
                    float tempo = 1.25f - arousal * 0.55f + boredom * 0.25f;
                    nextImpulseEarliestMs = nowMs + (long) (gap * tempo);
                }
            } else if (idleStanding && nowMs >= nextImpulseEarliestMs) {
                Impulse chosen = pickSpontaneousImpulseLocked(faceRecent);
                if (chosen != Impulse.NONE) {
                    triggerImpulseLocked(nowMs, chosen, false);
                } else {
                    nextImpulseEarliestMs = nowMs + 2_200L;
                }
            }

            // 5) Periodic inner thought refresh so the mind feels genuinely alive
            if (nowMs - lastThoughtChangeMs >= 9_500L) {
                innerThought = composeInnerThoughtLocked(faceRecent, faceLinger, legsRecent);
                lastThoughtChangeMs = nowMs;
            }

            return buildSnapshotLocked(nowMs, faceRecent, legsRecent);
        }
    }

    public Snapshot getSnapshot(long nowMs) {
        synchronized (lock) {
            boolean faceRecent = !resting && lastFaceAtMs > 0L && (nowMs - lastFaceAtMs) <= FACE_LOCK_TIMEOUT_MS;
            boolean legsRecent = !resting && !faceRecent && lastLegsAtMs > 0L && (nowMs - lastLegsAtMs) <= LEGS_TIMEOUT_MS;
            return buildSnapshotLocked(nowMs, faceRecent, legsRecent);
        }
    }

    private Snapshot buildSnapshotLocked(long nowMs, boolean faceRecent, boolean legsRecent) {
        float progress = 0f;
        if (activeImpulse != Impulse.NONE && impulseDurationMs > 0L) {
            progress = clamp01((float) (nowMs - impulseStartMs) / (float) impulseDurationMs);
        }
        // Natural breathing frequency: ~0.20 Hz calm/sleepy -> ~0.34 Hz excited/attentive
        float breathHz = 0.20f + arousal * 0.14f;
        return new Snapshot(
                curiosity, energy, sociability, valence, arousal, boredom, breathHz,
                currentMood, currentFocus, activeImpulse, progress,
                faceRecent, faceX, faceY, faceSize, focusedPersonName,
                legsRecent, legsX, innerThought);
    }

    private void triggerImpulseLocked(long nowMs, Impulse imp, boolean override) {
        if (imp == null || imp == Impulse.NONE) return;
        if (!override && activeImpulse != Impulse.NONE) return;
        activeImpulse = imp;
        lastNonNoneImpulse = imp;
        impulseStartMs = nowMs;
        // Slight organic ±15% duration variance so no two motions feel identical
        float jitter = 0.88f + random.nextFloat() * 0.26f;
        impulseDurationMs = Math.max(900L, (long) (imp.defaultDurationMs * jitter));
    }

    private Impulse pickSpontaneousImpulseLocked(boolean faceRecent) {
        Impulse[] pool;
        if (faceRecent) {
            pool = new Impulse[]{
                    Impulse.GENTLE_NOD,
                    Impulse.CURIOUS_HEAD_COCK,
                    Impulse.WEIGHT_SHIFT_LEFT,
                    Impulse.WEIGHT_SHIFT_RIGHT,
                    Impulse.HAPPY_PERK
            };
        } else if (currentMood == Mood.RESTLESS || currentMood == Mood.SLEEPY) {
            pool = new Impulse[]{
                    Impulse.BORED_SIGH,
                    Impulse.WEIGHT_SHIFT_LEFT,
                    Impulse.WEIGHT_SHIFT_RIGHT,
                    Impulse.STRETCH_SETTLE,
                    Impulse.CURIOUS_HEAD_COCK
            };
        } else if (currentMood == Mood.PLAYFUL) {
            pool = new Impulse[]{
                    Impulse.PLAYFUL_BOUNCE,
                    Impulse.WEIGHT_SHIFT_LEFT,
                    Impulse.WEIGHT_SHIFT_RIGHT,
                    Impulse.CURIOUS_HEAD_COCK,
                    Impulse.DOUBLE_TAKE,
                    Impulse.STRETCH_SETTLE
            };
        } else {
            pool = new Impulse[]{
                    Impulse.WEIGHT_SHIFT_LEFT,
                    Impulse.WEIGHT_SHIFT_RIGHT,
                    Impulse.CURIOUS_HEAD_COCK,
                    Impulse.DOUBLE_TAKE,
                    Impulse.STRETCH_SETTLE,
                    Impulse.PLAYFUL_BOUNCE
            };
        }

        // Avoid repeating the exact same impulse twice in a row
        Impulse pick = pool[random.nextInt(pool.length)];
        if (pick == lastNonNoneImpulse && pool.length > 1) {
            pick = pool[(random.nextInt(pool.length - 1) + 1) % pool.length];
            if (pick == lastNonNoneImpulse) {
                for (Impulse cand : pool) {
                    if (cand != lastNonNoneImpulse) {
                        pick = cand;
                        break;
                    }
                }
            }
        }
        return pick;
    }

    private String composeInnerThoughtLocked(boolean faceRecent, boolean faceLinger, boolean legsRecent) {
        if (faceRecent) {
            if (!focusedPersonName.isEmpty()) {
                return String.format(Locale.US, "Keeping eye contact with %s — feeling %s.",
                        focusedPersonName, currentMood.id);
            }
            return "Following your face smoothly — glad you're here.";
        }
        if (faceLinger) {
            return "Looking where you just were... wondering if you'll come right back.";
        }
        if (legsRecent) {
            return "Someone is close by — tilting my head up to catch their eyes.";
        }
        switch (currentMood) {
            case PLAYFUL:
                return "Feeling energetic and curious — shifting my stance and looking around.";
            case RESTLESS:
                return "It's getting quiet... fidgeting slightly and scanning the room for company.";
            case SLEEPY:
                return "Very quiet here — breathing slowly and getting drowsy.";
            case CONTEMPLATIVE:
                return "Quietly taking in my surroundings and thinking.";
            case STARTLED:
                return "Noticed sudden movement nearby — staying alert!";
            default:
                return "Looking around curiously and staying balanced on my feet.";
        }
    }

    private static float approach(float cur, float target, float maxStep) {
        float d = target - cur;
        if (Math.abs(d) <= maxStep) return target;
        return cur + (d > 0f ? maxStep : -maxStep);
    }

    private static float clamp01(float v) {
        return v < 0f ? 0f : (v > 1f ? 1f : v);
    }

    private static float clampRange(float v, float lo, float hi) {
        return v < lo ? lo : (v > hi ? hi : v);
    }
}
