package com.open.alpha2;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.media.FaceDetector;
import android.os.Build;
import android.util.Log;

import com.ubtechinc.alpha.hardware.DirectChestController;
import com.ubtechinc.alpha.hardware.HardwareDirectManager;
import com.ubtechinc.alpha.hardware.MotionLock;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.HashMap;
import java.util.LinkedList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Autonomous intelligence coordinator for Open Alpha2:
 * - Deep Thinking Mode: cognitive state machine (AWAKENING -> WALKING -> INSPECTING_ITEM ->
 *   AVOIDING_WALL / BACKING_UP -> GREETING_HUMAN -> REFLECTING), short-term room memory,
 *   multi-angle curiosity head scans, AI-steered navigation decisions, and direct-servo 3D IK
 *   walking whenever Improved Walking is toggled ON.
 * - Follow Human Mode: head + walk human-following built atop FaceTrackCenter & WalkFollower.
 * - Face Recognition (30s): monitors camera for faces and sends a photo to AI every 30s.
 * - Auto Photo-to-AI pipeline: forwards captured photos to Xiaozhi AI vision and broadcasts live state.
 */
public final class AutonomyCenter {
    private static final String TAG = "AutonomyCenter";
    private static final String PREF_FACE_RECOG_ENABLED = "autonomy_face_recog_enabled";
    private static final String PREF_LOOK_UP_LEGS_ENABLED = "autonomy_look_up_legs_enabled";
    private static final String PREF_LIVING_IDLE_ENABLED = "autonomy_living_idle_enabled";
    private static final String PREF_WALL_SENSOR_MODE = "autonomy_wall_sensor_mode";
    private static final String PREF_KICK_OBJECTS_ENABLED = "autonomy_kick_objects_enabled";
    public static final String WALL_SENSOR_SONAR = "sonar";
    public static final String WALL_SENSOR_PIR = "pir";
    public static final String WALL_SENSOR_BOTH = "both";
    public static final String WALL_SENSOR_CAMERA = "camera";
    public static final long FACE_RECOG_INTERVAL_MS = 5_000L;
    private static final long LOCAL_FACE_MATCH_INTERVAL_MS = 2_500L;
    private static final long PIR_WALL_HOLD_MS = 2_200L;
    private static final int DEFAULT_AVOID_SONAR_CM = 60;
    private static final int CLOSE_BACKUP_SONAR_CM = 30;
    private static final long SONAR_WALL_HOLD_MS = 3_000L;
    private static final int CYCLE_SLOW_ENTER_CM = 82;
    private static final int CYCLE_FAST_EXIT_CM = 98;
    private static final long CYCLE_MIN_SWITCH_GAP_MS = 2_400L;
    private static final long CYCLE_CAMERA_ONLY_PERIOD_MS = 9_000L;
    private static final int TILT_LOOK_UP_DEG = WalkFollower.TILT_MIN; // 105 = verified UP on Alpha2 servo 20
    private static final long INSPECT_INTERVAL_MS = 12_000L;
    private static final long WALK_TALK_INTERVAL_MS = 13_000L;
    private static final long FACE_GREET_COOLDOWN_MS = 25_000L;
    private static final long LEG_LOOKUP_COOLDOWN_MS = 7_500L;
    private static final long LEG_LOOKUP_HOLD_MS = 5_000L;
    private static final long KICK_COOLDOWN_MS = 8_000L;
    private static final long BACKUP_DURATION_FAST_MS = 5_000L;  // ~5s backup on Fast walk
    private static final long BACKUP_DURATION_SLOW_MS = 10_000L; // ~10s backup on Slow walk
    private static final long EMERGENCY_BACKUP_MIN_MS = 7_000L;  // >=7s emergency backup at <=30 cm
    private static final long CORNER_WINDOW_MS = 14_000L;
    private static final long BOREDOM_REST_MS = 75_000L;
    private static final int MAX_THOUGHT_LOG = 14;
    private static final int MAX_ROOM_MEMORY = 6;
    private static final int MAX_DETECTED_OBJECTS = 8;
    private static final String WAVE_RIGHT_ACTION_ID = "1464835936017";

    public interface StateListener {
        void onAutonomyStateChanged();
    }

    private static final class ThoughtEntry {
        final long timeMs;
        final String phase;
        final String kind;
        final String text;
        final int sonarCm;

        ThoughtEntry(long timeMs, String phase, String kind, String text, int sonarCm) {
            this.timeMs = timeMs;
            this.phase = phase;
            this.kind = kind;
            this.text = text;
            this.sonarCm = sonarCm;
        }
    }

    private final Context appContext;
    private final CameraController cameraController;
    private final CameraApi cameraApi;
    private final WalkCenter walkCenter;
    private final FaceTrackCenter faceTrackCenter;
    private final ColorTrackCenter colorTrackCenter;
    private final ObjectTrackCenter objectTrackCenter;
    private final SonarCenter sonarCenter;
    private final ActionDirect actionDirect;
    private final UbxApi ubxApi;
    private final LedCenter ledCenter;
    private final XiaozhiBridge xiaozhiBridge;
    private final KnownPeopleStore knownPeopleStore;
    private final ConsciousnessEngine consciousnessEngine = new ConsciousnessEngine();
    private final DeepThinkingEngine deepThinking = new DeepThinkingEngine(System.currentTimeMillis());
    private final AutonomousActAudioPlayer actAudioPlayer = new AutonomousActAudioPlayer();
    private final LivingIdleController livingIdle;
    private volatile PolicyCenter policyCenter;
    private volatile FallRecoveryCenter fallRecoveryCenter;
    private volatile SoccerCenter soccerCenter;
    private volatile Thread wallSensorPollThread;
    private final ExecutorService photoExecutor = Executors.newSingleThreadExecutor();
    private final Random random = new Random();

    private volatile boolean thinkingEnabled = false;
    private volatile boolean roamingEnabled = false;
    private volatile boolean kickObjectsEnabled = true;
    private volatile boolean faceRecogEnabled = true;
    private volatile boolean lookUpOnLegsEnabled = true;
    private volatile boolean livingIdleEnabled = true;
    private volatile String wallSensorMode = WALL_SENSOR_SONAR;
    private volatile String thinkingPhase = "IDLE";
    private volatile boolean yellowLedThinking = false;
    private int yellowLedStepCounter = 0;
    private volatile String pendingThinkSpark = "";
    private volatile int floorSweepsCount = 0;
    private volatile String lastThought = "Autonomous cortex ready. Toggle Autonomous Life or Thinking Mode to start.";
    private volatile String lastFaceIdentity = "Watching for faces (local recognition + 5s camera check)";
    private static final long RECOGNIZED_PERSON_VISIBLE_MS = 8_000L;
    private static final long FACE_DEPART_CLEAR_MS = 2_500L;
    private static final float FACE_RECOG_MIN_CONFIDENCE = 0.30f;
    private static final float FACE_RECOG_MIN_EYES_DIST = 0.045f;
    private volatile String lastRecognizedPersonName = "";
    private volatile long lastRecognizedPersonAtMs = 0L;
    private volatile boolean lastPublishedRecognizedActive = false;
    private volatile String pendingLocalMatchName = "";
    private volatile int pendingLocalMatchHits = 0;
    private volatile int pendingUnknownFaceHits = 0;
    private volatile String lastFaceThumbB64 = "";
    private volatile int lastDetectedFaces = 0;
    private volatile int consecutiveFaceFrames = 0;
    private volatile float lastFaceBoxX = -1f;
    private volatile float lastFaceBoxY = -1f;
    private volatile float lastFaceBoxW = 0f;
    private volatile float lastFaceBoxH = 0f;
    private volatile long lastFaceDetectedAtMs = 0L;
    private volatile long lastFaceRecogAtMs = 0L;
    private volatile long lastThinkingPhotoAtMs = 0L;
    private volatile long lastSonarKickAtMs = 0L;
    private volatile int avoidanceTurns = 0;
    private volatile int itemsInspected = 0;
    private volatile int explorationCycles = 0;
    private volatile int kickCount = 0;
    private final AtomicInteger faceScansSent = new AtomicInteger(0);
    private final java.util.concurrent.atomic.AtomicBoolean periodicPhotoInFlight =
            new java.util.concurrent.atomic.AtomicBoolean(false);
    private final java.util.concurrent.atomic.AtomicLong externalMotionEpoch =
            new java.util.concurrent.atomic.AtomicLong(0L);
    private volatile long externalActionYieldUntilMs = 0L;
    private volatile boolean shutdownRequested = false;
    private volatile StateListener stateListener;

    // Live camera scene perception (people, legs, walls, kickable floor items, head gaze)
    private volatile String detectedScene = "clear";
    private volatile boolean legsDetected = false;
    private volatile float legsConfidence = 0f;
    private volatile float legsCenterX = 0.5f;
    private volatile long lastLegsDetectedAtMs = 0L;
    private volatile long lastLegLookUpAtMs = 0L;
    private volatile long headLookUpUntilMs = 0L;
    private volatile boolean headTiltedUp = false;
    private volatile int currentHeadPanDeg = WalkFollower.PAN_HOME;
    private volatile int currentHeadTiltDeg = WalkFollower.TILT_HOME;
    private volatile int legsLookUpsCount = 0;
    private volatile boolean wallDetected = false;
    private volatile float wallConfidence = 0f;
    private volatile int consecutiveVisualWallFrames = 0;
    private volatile int consecutiveLegsFrames = 0;
    private volatile boolean kickableItemDetected = false;
    private volatile float kickableConfidence = 0f;
    private volatile float kickableCenterX = 0.5f;
    private volatile float kickableCenterY = 0.75f;
    private volatile String kickableItemLeg = "none";       // "left", "right", "center", "none"
    private volatile String kickableRecommendedLeg = "";    // "left", "right", ""
    private volatile double kickableBearingDeg = 0.0;
    private volatile double kickableLateralCm = 0.0;
    private volatile int consecutiveKickableFrames = 0;
    private volatile long lastKickAtMs = 0L;
    private final java.util.concurrent.atomic.AtomicBoolean kickInProgress =
            new java.util.concurrent.atomic.AtomicBoolean(false);

    // Autonomous Life posture & rich behavioral counters
    private volatile boolean lifeSeated = false;
    private volatile String lifePosture = "standing"; // standing, seated, examining, stretching, pondering
    private volatile int sitsCount = 0;
    private volatile int examinesCount = 0;
    private volatile int lifeGreetingsCount = 0;

    // Boredom & servo power-cut resting state (at 5s camera cadence: 18 checks = 90s bored, 30 checks = 150s rest)
    private volatile boolean servosSlackened = false;
    private volatile boolean needStandUpOnWake = false;
    private volatile long slackenGeneration = 0L;
    private final java.util.concurrent.atomic.AtomicBoolean crouchInProgress =
            new java.util.concurrent.atomic.AtomicBoolean(false);
    private final java.util.concurrent.atomic.AtomicBoolean powerOnInProgress =
            new java.util.concurrent.atomic.AtomicBoolean(false);
    private volatile int boredomLevel = 0;
    private volatile long lastInterestingAtMs = System.currentTimeMillis();
    private volatile int boringInspectStreak = 0;
    private volatile int quietPhotoStreak = 0;
    private volatile String lastPeriodicSceneSummary = "";
    private static final int BORED_QUIET_PHOTOS_THRESHOLD = 18;
    private static final int CROUCH_QUIET_PHOTOS_THRESHOLD = 30;

    private Thread thinkingThread;
    private Thread roamingThread;
    private Thread faceMonitorThread;
    private final Object modeLock = new Object();
    private final Object memoryLock = new Object();
    private final LinkedList<ThoughtEntry> thoughtLog = new LinkedList<>();
    private final LinkedList<String> roomMemory = new LinkedList<>();
    private final LinkedList<String> detectedObjects = new LinkedList<>();
    private final Map<String, Long> lastGreetedByName = new HashMap<>();

    private FaceDetector passiveDetector;
    private int passiveW = -1;
    private int passiveH = -1;

    private static final String[] CURIOUS_THOUGHTS = {
            "Scanning ahead... looking for people, walls, and interesting objects in this room.",
            "Stepping forward smoothly. Watching camera clearance and nearby details.",
            "Listening for voices while mapping out open floor space around me.",
            "Exploring carefully—ready to look up if I spot someone nearby.",
            "Curious about what is around the next angle. Continuing my patrol."
    };

    public AutonomyCenter(Context context, CameraController cameraController, CameraApi cameraApi,
            WalkCenter walkCenter, FaceTrackCenter faceTrackCenter, ColorTrackCenter colorTrackCenter,
            ObjectTrackCenter objectTrackCenter, SonarCenter sonarCenter, ActionDirect actionDirect,
            UbxApi ubxApi, LedCenter ledCenter, XiaozhiBridge xiaozhiBridge) {
        this.appContext = context.getApplicationContext();
        this.cameraController = cameraController;
        this.cameraApi = cameraApi;
        this.walkCenter = walkCenter;
        this.faceTrackCenter = faceTrackCenter;
        this.colorTrackCenter = colorTrackCenter;
        this.objectTrackCenter = objectTrackCenter;
        this.sonarCenter = sonarCenter;
        this.actionDirect = actionDirect;
        this.ubxApi = ubxApi;
        this.ledCenter = ledCenter;
        this.xiaozhiBridge = xiaozhiBridge;
        this.knownPeopleStore = new KnownPeopleStore(this.appContext);
        SharedPreferences prefs = appContext.getSharedPreferences(MainActivity.PREFS_NAME, Context.MODE_PRIVATE);
        this.faceRecogEnabled = prefs.getBoolean(PREF_FACE_RECOG_ENABLED, true);
        this.lookUpOnLegsEnabled = prefs.getBoolean(PREF_LOOK_UP_LEGS_ENABLED, true);
        this.livingIdleEnabled = prefs.getBoolean(PREF_LIVING_IDLE_ENABLED, true);
        this.kickObjectsEnabled = prefs.getBoolean(PREF_KICK_OBJECTS_ENABLED, true);
        this.wallSensorMode = normalizeWallSensorMode(prefs.getString(PREF_WALL_SENSOR_MODE, WALL_SENSOR_SONAR));
        applyWallSensorHardwareLocked();
        if (this.faceTrackCenter != null) {
            this.faceTrackCenter.setLookUpOnLegs(this.lookUpOnLegsEnabled);
        }
        this.livingIdle = new LivingIdleController(
                this.consciousnessEngine,
                this.ubxApi,
                this.ledCenter,
                new LivingIdleController.BusyChecker() {
                    @Override public boolean isServosBusy() {
                        return isServosBusyForLivingIdle();
                    }
                    @Override public int getExternalBoredomPct() {
                        return boredomLevel;
                    }
                    @Override public boolean isVoiceOrAlertActive() {
                        boolean mic = xiaozhiBridge != null && xiaozhiBridge.isMicActive();
                        boolean sonarAlert = false;
                        if (usesSonarForWalls() && sonarCenter != null) {
                            int cm = sonarCenter.getSonarDistanceCm();
                            int th = sonarCenter.getSonarThreshold();
                            sonarAlert = cm > 0 && th > 0 && cm <= th;
                        }
                        boolean pirAlert = isPirWallTriggered(System.currentTimeMillis());
                        return mic || sonarAlert || pirAlert;
                    }
                });
        this.livingIdle.setEnabled(this.livingIdleEnabled);
        if (this.faceRecogEnabled || this.livingIdleEnabled) {
            startFaceMonitorLocked();
        }
        syncWallSensorPollThread();
    }

    private static String normalizeWallSensorMode(String raw) {
        if (raw == null) return WALL_SENSOR_SONAR;
        String m = raw.trim().toLowerCase(Locale.US);
        if (WALL_SENSOR_BOTH.equals(m)) return WALL_SENSOR_SONAR;
        if (WALL_SENSOR_PIR.equals(m) || WALL_SENSOR_CAMERA.equals(m) || WALL_SENSOR_SONAR.equals(m)) {
            return m;
        }
        return WALL_SENSOR_SONAR;
    }

    private boolean usesSonarForWalls() {
        return WALL_SENSOR_SONAR.equals(wallSensorMode);
    }

    private boolean usesPirForWalls() {
        return WALL_SENSOR_PIR.equals(wallSensorMode);
    }

    private void shutOffSonarBestEffort() {
        try {
            if (sonarCenter != null) {
                sonarCenter.applyAutoSonarThreshold(0);
                sonarCenter.resetSonarReading();
            }
            if (DirectProbes.isChestReady(appContext)) {
                HardwareDirectManager.get(appContext).chest().configureSonar(0);
            }
        } catch (Throwable ignored) {}
    }

    private void applyWallSensorHardwareLocked() {
        if (sonarCenter == null) return;
        if (usesPirForWalls()) {
            shutOffSonarBestEffort();
            sonarCenter.setPirEnabled(true);
        } else if (usesSonarForWalls()) {
            sonarCenter.setPirEnabled(false);
            ensureObstacleSonarConfigured(false, true);
        } else {
            // Camera-only mode: explicitly shut BOTH sonar and PIR off
            shutOffSonarBestEffort();
            sonarCenter.setPirEnabled(false);
        }
    }

    /** Polls the currently selected wall sensor (sonar or PIR) every 500 ms; stops completely in camera-only mode. */
    private synchronized void syncWallSensorPollThread() {
        boolean needPoll = !shutdownRequested && (usesSonarForWalls() || usesPirForWalls());
        if (!needPoll) {
            Thread t = wallSensorPollThread;
            wallSensorPollThread = null;
            if (t != null) t.interrupt();
            return;
        }
        if (wallSensorPollThread != null && wallSensorPollThread.isAlive()) {
            return;
        }
        Thread t = new Thread(new Runnable() {
            @Override public void run() {
                while (!shutdownRequested && !Thread.currentThread().isInterrupted()) {
                    String m = wallSensorMode;
                    if (WALL_SENSOR_CAMERA.equals(m)) {
                        break;
                    }
                    try {
                        if (WALL_SENSOR_SONAR.equals(m)) {
                            ensureObstacleSonarConfigured(false);
                        } else if (WALL_SENSOR_PIR.equals(m) && sonarCenter != null) {
                            if (!sonarCenter.isPirEnabled()) {
                                sonarCenter.setPirEnabled(true);
                            }
                        }
                    } catch (Throwable ignored) {}
                    try {
                        Thread.sleep(500L);
                    } catch (InterruptedException ie) {
                        break;
                    }
                }
            }
        }, "WallSensorPoll500ms");
        t.setDaemon(true);
        wallSensorPollThread = t;
        t.start();
    }

    private boolean isPirWallTriggered(long nowMs) {
        if (!usesPirForWalls() || sonarCenter == null) return false;
        int pir = sonarCenter.getPirTriggeredState();
        long lastTrig = sonarCenter.getLastPirTriggerAtMs();
        return pir == 1 || (lastTrig > 0L && (nowMs - lastTrig) <= PIR_WALL_HOLD_MS);
    }

    public String getWallSensorMode() {
        return wallSensorMode;
    }

    public void setWallSensorMode(String mode) {
        String clean = normalizeWallSensorMode(mode);
        synchronized (modeLock) {
            if (shutdownRequested) return;
            wallSensorMode = clean;
            appContext.getSharedPreferences(MainActivity.PREFS_NAME, Context.MODE_PRIVATE)
                    .edit().putString(PREF_WALL_SENSOR_MODE, clean).apply();
            applyWallSensorHardwareLocked();
            String label = WALL_SENSOR_PIR.equals(clean) ? "PIR + Camera"
                    : (WALL_SENSOR_CAMERA.equals(clean) ? "Camera Only (Sonar & PIR off)" : "Sonar + Camera");
            recordThought(thinkingPhase, "action", "Wall detection sensor set to " + label + ".");
        }
        syncWallSensorPollThread();
        publishAutonomyUpdate();
        notifyChanged();
    }

    public void setPolicyCenter(PolicyCenter policyCenter) {
        this.policyCenter = policyCenter;
    }

    public void setFallRecoveryCenter(FallRecoveryCenter fallRecoveryCenter) {
        this.fallRecoveryCenter = fallRecoveryCenter;
    }

    public void setSoccerCenter(SoccerCenter soccerCenter) {
        this.soccerCenter = soccerCenter;
    }

    public boolean isServosSlackened() {
        return servosSlackened;
    }

    private boolean isServosBusyForLivingIdle() {
        if (shutdownRequested || servosSlackened || crouchInProgress.get() || kickInProgress.get()
                || powerOnInProgress.get()
                || com.ubtechinc.alpha.hardware.DirectChestController.isShuttingDown()
                || thinkingEnabled || roamingEnabled || isFollowHumanEnabled() || isRobotBusyWithMotion()
                || PowerControl.isInSavePower()
                || com.ubtechinc.alpha.hardware.DirectChestController.isExternalMotionActive()
                || System.currentTimeMillis() < headLookUpUntilMs) {
            return true;
        }
        if (faceTrackCenter != null && faceTrackCenter.isRunning()) return true;
        if (colorTrackCenter != null && colorTrackCenter.isRunning()) return true;
        if (objectTrackCenter != null && objectTrackCenter.isRunning()) return true;
        PolicyCenter pc = this.policyCenter;
        if (pc != null && pc.policyRunning()) return true;
        return false;
    }

    public void setStateListener(StateListener listener) {
        this.stateListener = listener;
    }

    public boolean isThinkingEnabled() { return thinkingEnabled; }
    public boolean isRoamingEnabled() { return roamingEnabled; }
    public boolean isKickObjectsEnabled() { return kickObjectsEnabled; }

    public boolean isFollowHumanEnabled() {
        return faceTrackCenter != null && faceTrackCenter.isRunning() && faceTrackCenter.isWalkFollowEnabled();
    }

    public boolean isFaceRecogEnabled() { return faceRecogEnabled; }
    public String getThinkingPhase() { return thinkingPhase; }
    public String getLastThought() { return lastThought; }
    public String getLastFaceIdentity() { return lastFaceIdentity; }
    public int getLastDetectedFaces() { return lastDetectedFaces; }
    public int getFaceScansSent() { return faceScansSent.get(); }
    public int getAvoidanceTurns() { return avoidanceTurns; }

    public long getNextFaceScanInMs() {
        if (!faceRecogEnabled || lastFaceRecogAtMs <= 0L) return 0L;
        long elapsed = System.currentTimeMillis() - lastFaceRecogAtMs;
        return Math.max(0L, FACE_RECOG_INTERVAL_MS - elapsed);
    }

    public void setThinkingMode(boolean enabled) {
        synchronized (modeLock) {
            if (shutdownRequested) return;
            if (enabled == thinkingEnabled) return;
            if (enabled) {
                if (MotionLock.isLocked()) {
                    recordThought("IDLE", "warn", "Low battery motion lock active — cannot enter Thinking Mode.");
                    return;
                }
                if (roamingEnabled) stopRoamingInternal();
                stopHumanFollowInternal();
                if (colorTrackCenter != null && colorTrackCenter.isRunning()) {
                    try { colorTrackCenter.stop(); } catch (Throwable ignored) {}
                }
                if (objectTrackCenter != null && objectTrackCenter.isRunning()) {
                    try { objectTrackCenter.stop(); } catch (Throwable ignored) {}
                }
                if (servosSlackened || DirectChestController.isGlobalSlackened()) {
                    recordThought("SLACKENED", "warn",
                            "Servos are slackened — press Power Back On before starting Thinking Mode.");
                    return;
                }
                livingIdle.notifyExternalMotionYield();
                consciousnessEngine.onInteractionWake(System.currentTimeMillis());
                markInteresting();
                thinkingEnabled = true;
                thinkingPhase = "THINKING";
                try { ledCenter.setThinkingHeadLed(true); } catch (Throwable ignored) {}
                recordThought("THINKING", "action",
                        "Thinking Mode active — staying in place to inspect the environment, recognize people, and build room memory.");
                startFaceMonitorLocked();
                startThinkingLoopLocked();
            } else {
                stopThinkingInternal();
                recordThought("IDLE", "action", "Thinking Mode paused.");
            }
        }
        publishAutonomyUpdate();
        notifyChanged();
    }

    public void setRoamingMode(boolean enabled) {
        synchronized (modeLock) {
            if (shutdownRequested) return;
            if (enabled == roamingEnabled) return;
            if (enabled) {
                if (MotionLock.isLocked()) {
                    recordThought("IDLE", "warn", "Low battery motion lock active — cannot enter Autonomous Life.");
                    return;
                }
                if (thinkingEnabled) stopThinkingInternal();
                stopHumanFollowInternal();
                if (colorTrackCenter != null && colorTrackCenter.isRunning()) {
                    try { colorTrackCenter.stop(); } catch (Throwable ignored) {}
                }
                if (objectTrackCenter != null && objectTrackCenter.isRunning()) {
                    try { objectTrackCenter.stop(); } catch (Throwable ignored) {}
                }
                if (servosSlackened || DirectChestController.isGlobalSlackened()) {
                    recordThought("SLACKENED", "warn",
                            "Servos are slackened — press Power Back On before starting Autonomous Life.");
                    return;
                }
                livingIdle.notifyExternalMotionYield();
                consciousnessEngine.onInteractionWake(System.currentTimeMillis());
                markInteresting();
                roamingEnabled = true;
                DirectChestController.setForceCmd5(true);
                thinkingPhase = "AUTONOMOUS_LIFE";
                String gaitTag = isImprovedWalkActive() ? "Improved 3D IK gait" : "standard gait";
                recordThought("AUTONOMOUS_LIFE", "action",
                        "Autonomous Life awake (" + gaitTag + ") — walking, sitting, examining objects, following faces, recognizing familiar things & staying truly alive!");
                startFaceMonitorLocked();
                startRoamingLoopLocked();
            } else {
                stopRoamingInternal();
                recordThought("IDLE", "action", "Autonomous Life paused — returning smoothly to upright standby.");
            }
        }
        publishAutonomyUpdate();
        notifyChanged();
    }

    public void setKickObjectsEnabled(boolean enabled) {
        synchronized (modeLock) {
            if (shutdownRequested) return;
            kickObjectsEnabled = enabled;
            appContext.getSharedPreferences(MainActivity.PREFS_NAME, Context.MODE_PRIVATE)
                    .edit().putBoolean(PREF_KICK_OBJECTS_ENABLED, enabled).apply();
            recordThought(thinkingPhase, "action",
                    enabled ? "Auto-Kick Objects enabled — will kick good-sized floor items."
                            : "Auto-Kick Objects disabled.");
        }
        publishAutonomyUpdate();
        notifyChanged();
    }

    public void triggerKickNow(final String side) {
        if (shutdownRequested || MotionLock.isLocked()) return;
        markInteresting();
        photoExecutor.execute(new Runnable() {
            @Override public void run() {
                boolean useLeft;
                if ("left".equalsIgnoreCase(side)) {
                    useLeft = true;
                } else if ("right".equalsIgnoreCase(side)) {
                    useLeft = false;
                } else if (kickableItemDetected && !kickableRecommendedLeg.isEmpty()) {
                    useLeft = "left".equals(kickableRecommendedLeg);
                } else {
                    useLeft = (kickCount % 2 == 1);
                }
                performBalancedKick(useLeft, "manual");
            }
        });
    }

    public String setFollowHuman(boolean enabled) {
        synchronized (modeLock) {
            if (shutdownRequested) return "shutdown";
            if (enabled) {
                if (MotionLock.isLocked()) return "low battery motion lock";
                if (thinkingEnabled) stopThinkingInternal();
                if (roamingEnabled) stopRoamingInternal();
                if (servosSlackened || DirectChestController.isGlobalSlackened()) {
                    return "servos slackened — press Power Back On first";
                }
                livingIdle.notifyExternalMotionYield();
                consciousnessEngine.onInteractionWake(System.currentTimeMillis());
                markInteresting();
                Map<String, String> q = new HashMap<>();
                q.put("headFollow", "true");
                q.put("walkFollow", "true");
                // Do not block walking on FALL_NOT_READY when fall watchdog is off/unarmed.
                q.put("fallRecover", "false");
                q.put("headSearch", "true");
                q.put("intervalMs", "260");
                q.put("trackIntervalMs", "120");
                q.put("stepDeg", "10");
                q.put("deadband", "0.14");
                q.put("closeCoverage", "0.14");
                q.put("turnDb", "0.38");
                q.put("sideDb", "0");
                q.put("searchSteps", "2");
                HttpServer.ApiResponse r = cameraApi.faceTrackStart(q);
                if (r != null && r.body != null && r.body.contains("\"ok\":false")) {
                    return r.body;
                }
                if (faceTrackCenter != null) {
                    try { faceTrackCenter.setInitialLookUpGaze(); } catch (Throwable ignored) {}
                }
                try { ledCenter.setHeadEyeLedLong(2, 7); } catch (Throwable ignored) {}
                String gaitTag = isImprovedWalkActive() ? "3D IK gait" : "standard gait";
                recordThought("FOLLOWING", "action",
                        "Follow Human active (" + gaitTag + ") — looking up for faces and following smoothly.");
            } else {
                stopHumanFollowInternal();
                recordThought("IDLE", "action", "Follow Human paused.");
            }
        }
        publishAutonomyUpdate();
        notifyChanged();
        return null;
    }

    public void setFaceRecognition(boolean enabled) {
        synchronized (modeLock) {
            if (shutdownRequested) return;
            faceRecogEnabled = enabled;
            appContext.getSharedPreferences(MainActivity.PREFS_NAME, Context.MODE_PRIVATE)
                    .edit().putBoolean(PREF_FACE_RECOG_ENABLED, enabled).apply();
            if (enabled || livingIdleEnabled) {
                startFaceMonitorLocked();
            } else {
                stopFaceMonitorLocked();
                lastDetectedFaces = 0;
            }
        }
        publishAutonomyUpdate();
        notifyChanged();
    }

    public void setLivingIdle(boolean enabled) {
        synchronized (modeLock) {
            if (shutdownRequested || DirectChestController.isShuttingDown()) return;
            livingIdleEnabled = enabled;
            persistLivingIdlePrefSync(enabled);
            livingIdle.setEnabled(enabled);
            if (enabled) {
                consciousnessEngine.onInteractionWake(System.currentTimeMillis());
                startFaceMonitorLocked();
            } else if (!faceRecogEnabled) {
                stopFaceMonitorLocked();
            }
        }
        publishAutonomyUpdate();
        notifyChanged();
    }

    private void persistLivingIdlePrefSync(boolean enabled) {
        try {
            appContext.getSharedPreferences(MainActivity.PREFS_NAME, Context.MODE_PRIVATE)
                    .edit().putBoolean(PREF_LIVING_IDLE_ENABLED, enabled).commit();
        } catch (Throwable t) {
            Log.w(TAG, "persist living idle pref failed", t);
        }
    }

    public boolean isLivingIdleEnabled() {
        return livingIdleEnabled;
    }

    public void setLookUpOnLegs(boolean enabled) {
        synchronized (modeLock) {
            if (shutdownRequested) return;
            lookUpOnLegsEnabled = enabled;
            appContext.getSharedPreferences(MainActivity.PREFS_NAME, Context.MODE_PRIVATE)
                    .edit().putBoolean(PREF_LOOK_UP_LEGS_ENABLED, enabled).apply();
            if (faceTrackCenter != null) {
                faceTrackCenter.setLookUpOnLegs(enabled);
            }
            if (!enabled && headTiltedUp) {
                headTiltedUp = false;
                headLookUpUntilMs = 0L;
                moveHeadSmooth(WalkFollower.PAN_HOME, WalkFollower.TILT_HOME, 360);
            }
        }
        publishAutonomyUpdate();
        notifyChanged();
    }

    public boolean isLookUpOnLegsEnabled() {
        return lookUpOnLegsEnabled;
    }

    public void triggerAnalyzeNow(final String mode) {
        markInteresting();
        photoExecutor.execute(new Runnable() {
            @Override public void run() {
                String m = (mode == null || mode.isEmpty()) ? "general" : mode;
                byte[] jpeg = captureBestEffortJpeg();
                if (jpeg == null) {
                    recordThought(thinkingPhase, "warn", "Camera frame unavailable right now (" + m + ").");
                    publishAutonomyUpdate();
                    notifyChanged();
                    return;
                }
                if ("face".equals(m)) {
                    identifyAndGreetPerson(jpeg, "manual_face", true, true);
                } else {
                    inspectSceneWithPerception(jpeg, "manual_" + m, true, false);
                }
                publishAutonomyUpdate();
                notifyChanged();
            }
        });
    }

    /** Called when external servo/walk/action commands re-energize servos so slackened/resting state stays accurate. */
    public void onExternalMotionStarted() {
        boolean changed = false;
        externalMotionEpoch.incrementAndGet();
        externalActionYieldUntilMs = System.currentTimeMillis() + 2_500L;
        livingIdle.notifyExternalMotionYield();
        consciousnessEngine.onInteractionWake(System.currentTimeMillis());
        if (lifeSeated) {
            lifeSeated = false;
            lifePosture = "standing";
            setFallPostureGuard(false);
            changed = true;
        }
        try {
            if (walkCenter != null) walkCenter.setGazeOffset(0.0, 0.0);
        } catch (Throwable ignored) {}
        synchronized (modeLock) {
            if (!servosSlackened && !DirectChestController.isGlobalSlackened()) {
                if (needStandUpOnWake || "RESTING".equals(thinkingPhase)) {
                    needStandUpOnWake = false;
                    if ("RESTING".equals(thinkingPhase)) {
                        thinkingPhase = "IDLE";
                    }
                    changed = true;
                }
            }
            markInteresting();
        }
        if (changed) {
            publishAutonomyUpdate();
            notifyChanged();
        }
    }

    /** True while an external user-triggered dance/action/walk should hold exclusive servo ownership. */
    private boolean isExternalActionYielding(long knownEpoch) {
        if (externalMotionEpoch.get() != knownEpoch) return true;
        if (System.currentTimeMillis() < externalActionYieldUntilMs) return true;
        return actionDirect != null && actionDirect.isPlaying()
                && (walkCenter == null || !walkCenter.isWalking());
    }

    /** Called on direct manual servo tuning/calibration so Living Idle politely pauses for a few seconds. */
    public void onManualServoActivity() {
        livingIdle.notifyManualServoActivity();
        onExternalMotionStarted();
    }

    /** Hook called when user saves/captures any camera photo so all photos reach AI. */
    public void onExternalPhotoCaptured(final byte[] jpeg, final String source) {
        if (jpeg == null || jpeg.length == 0) return;
        if (!xiaozhiBridge.getConfig().isAutoAnalyzePhotosEnabled()) return;
        photoExecutor.execute(new Runnable() {
            @Override public void run() {
                XiaozhiBridge.VisionAnalysisResult res = xiaozhiBridge.analyzePhotoWithAi(jpeg,
                        "Describe what this robot camera photo shows clearly and concisely.",
                        source, false);
                if (res != null && res.ok && !res.text.isEmpty()) {
                    rememberObservation(res.text);
                }
                notifyChanged();
            }
        });
    }

    public void pauseForPowerSave(boolean paused) {
        if (paused) {
            livingIdle.setPowerSavePaused(true);
            stopAllMotion();
        } else if (!shutdownRequested && !DirectChestController.isShuttingDown() && !servosSlackened) {
            livingIdle.setPowerSavePaused(false);
        }
    }

    public void stopAllMotion() {
        livingIdle.notifyExternalMotionYield();
        synchronized (modeLock) {
            if (thinkingEnabled) stopThinkingInternal();
            if (roamingEnabled) stopRoamingInternal();
            stopHumanFollowInternal();
        }
        publishAutonomyUpdate();
        notifyChanged();
    }

    public void shutdown() {
        boolean firstShutdown = !shutdownRequested;
        shutdownRequested = true;
        if (firstShutdown) {
            // Remember user's Living Presence setting synchronously for the next run BEFORE
            // disabling it in RAM and killing the loop thread for this power-off.
            persistLivingIdlePrefSync(livingIdleEnabled);
        }
        livingIdleEnabled = false;
        livingIdle.killAndJoin(150L);
        Thread pollT = wallSensorPollThread;
        wallSensorPollThread = null;
        if (pollT != null) pollT.interrupt();
        actAudioPlayer.stop();
        synchronized (modeLock) {
            stopThinkingInternal();
            stopRoamingInternal();
            stopHumanFollowInternal();
            stopFaceMonitorLocked();
        }
        photoExecutor.shutdownNow();
    }

    private boolean isImprovedWalkActive() {
        return walkCenter != null && walkCenter.isImprovedWalking();
    }

    private void recordThought(String phase, String kind, String text) {
        if (text == null) return;
        String clean = text.trim();
        if (clean.isEmpty()) return;
        lastThought = clean;
        int cm = sonarCenter != null ? sonarCenter.getSonarDistanceCm() : -1;
        synchronized (memoryLock) {
            thoughtLog.addFirst(new ThoughtEntry(System.currentTimeMillis(), phase, kind, clean, cm));
            while (thoughtLog.size() > MAX_THOUGHT_LOG) {
                thoughtLog.removeLast();
            }
        }
        publishAutonomyUpdate();
        notifyChanged();
    }

    private void markInteresting() {
        lastInterestingAtMs = System.currentTimeMillis();
        boringInspectStreak = 0;
        quietPhotoStreak = 0;
        boredomLevel = 0;
    }

    private boolean rememberObservation(String raw) {
        if (raw == null) return false;
        String s = raw.replaceAll("\\s+", " ").trim();
        if (s.isEmpty()) return false;
        if (s.length() > 96) s = s.substring(0, 93).trim() + "...";
        synchronized (memoryLock) {
            for (String existing : roomMemory) {
                if (existing.equalsIgnoreCase(s)) return false;
            }
            roomMemory.addFirst(s);
            while (roomMemory.size() > MAX_ROOM_MEMORY) {
                roomMemory.removeLast();
            }
            return true;
        }
    }

    private String formatMemoryContext() {
        synchronized (memoryLock) {
            if (roomMemory.isEmpty()) return "";
            StringBuilder sb = new StringBuilder();
            int count = 0;
            for (String m : roomMemory) {
                if (count++ >= 4) break;
                if (sb.length() > 0) sb.append(" | ");
                sb.append(m);
            }
            return sb.toString();
        }
    }

    private int rememberDetectedObjects(List<String> objs) {
        if (objs == null || objs.isEmpty()) return 0;
        int added = 0;
        synchronized (memoryLock) {
            for (String o : objs) {
                String clean = o == null ? "" : o.trim();
                if (clean.isEmpty()) continue;
                boolean exists = false;
                for (String ex : detectedObjects) {
                    if (ex.equalsIgnoreCase(clean)) { exists = true; break; }
                }
                if (!exists) {
                    detectedObjects.addFirst(clean);
                    added++;
                    while (detectedObjects.size() > MAX_DETECTED_OBJECTS) {
                        detectedObjects.removeLast();
                    }
                }
            }
        }
        return added;
    }

    private String pickMemorySnippet() {
        synchronized (memoryLock) {
            if (roomMemory.isEmpty()) return null;
            return roomMemory.get(random.nextInt(roomMemory.size()));
        }
    }

    private boolean canGreetNow(String key, long now, boolean force) {
        if (force) return true;
        String k = (key == null || key.trim().isEmpty()) ? "__unknown__" : key.trim().toLowerCase(Locale.US);
        synchronized (memoryLock) {
            Long prev = lastGreetedByName.get(k);
            if (prev != null && (now - prev) < FACE_GREET_COOLDOWN_MS) {
                return false;
            }
            lastGreetedByName.put(k, now);
            return true;
        }
    }

    private void stopThinkingInternal() {
        thinkingEnabled = false;
        yellowLedThinking = false;
        deepThinking.setYellowLedActive(false);
        try {
            ledCenter.setThinkingYellowBreathe(false);
            ledCenter.setThinkingHeadLed(false);
        } catch (Throwable ignored) {}
        if (!roamingEnabled) thinkingPhase = "IDLE";
        if (thinkingThread != null) {
            thinkingThread.interrupt();
            thinkingThread = null;
        }
        try { cameraController.stopIfIdle(); } catch (Throwable ignored) {}
    }

    private void stopRoamingInternal() {
        roamingEnabled = false;
        DirectChestController.setForceCmd5(false);
        actAudioPlayer.stop();
        if (!thinkingEnabled) {
            thinkingPhase = "IDLE";
            try { ledCenter.clearHeadStatusLed(); } catch (Throwable ignored) {}
        }
        if (roamingThread != null) {
            roamingThread.interrupt();
            roamingThread = null;
        }
        try { walkCenter.release(); } catch (Throwable ignored) {}
        try { cameraController.stopIfIdle(); } catch (Throwable ignored) {}
    }

    private void stopHumanFollowInternal() {
        if (faceTrackCenter != null && faceTrackCenter.isRunning()) {
            try { cameraApi.faceTrackStop(); } catch (Throwable ignored) {}
        }
        try { walkCenter.release(); } catch (Throwable ignored) {}
    }

    private void startThinkingLoopLocked() {
        if (thinkingThread != null && thinkingThread.isAlive()) return;
        thinkingThread = new Thread(new Runnable() {
            @Override public void run() {
                runThinkingLoop();
            }
        }, "Alpha2ThinkingLoop");
        thinkingThread.start();
    }

    private void startRoamingLoopLocked() {
        if (roamingThread != null && roamingThread.isAlive()) return;
        roamingThread = new Thread(new Runnable() {
            @Override public void run() {
                runRoamingLoop();
            }
        }, "Alpha2RoamingLoop");
        roamingThread.start();
    }

    /**
     * Thinking Mode 2.0 (Immersive Neural Cortex &amp; Expressive Stationary Mind):
     * stays rock-solid in place while actively mapping a 7-sector spatial radar (camera + sonar),
     * expressing real 3D-URDF-verified body language (Chin Ponder, Curious Lean-In, Eureka Spark,
     * Spatial Survey, Zen Breath), locking onto faces in real time, and streaming live cognitive
     * stages (Perceive -> Question -> Hypothesize -> Synthesize -> Eureka -> Memory) to the HUD!
     */
    private void runThinkingLoop() {
        ensureObstacleSonarConfigured(true);
        ensureCameraStartedBestEffort();
        try { walkCenter.release(); } catch (Throwable ignored) {}
        try { ledCenter.setHeadEyeLedLong(6, 7); } catch (Throwable ignored) {}
        markInteresting();
        deepThinking.reset();
        pendingThinkSpark = "";

        final AutonomousLifeChoreographer.FaceFollowTracker faceFollower =
                new AutonomousLifeChoreographer.FaceFollowTracker();

        if (needStandUpOnWake) {
            needStandUpOnWake = false;
            thinkingPhase = "AWAKENING";
            publishAutonomyUpdate();
            performOrientationCheckedStandUp("Waking up for Neural Cortex Thinking Mode");
            if (shutdownRequested || !thinkingEnabled || Thread.currentThread().isInterrupted()) return;
        }

        thinkingPhase = "THINKING";
        recordThought("THINKING", "reflect",
                "Neural Cortex online — initializing 7-sector spatial radar and expressive mind stream.");
        publishAutonomyUpdate();

        long lastFaceGreetAt = 0L;
        long lastCognitionAt = 0L;
        long lastDetailedInspectAt = System.currentTimeMillis();
        long loopExternalEpoch = externalMotionEpoch.get();

        while (thinkingEnabled && !shutdownRequested && !Thread.currentThread().isInterrupted()) {
            if (MotionLock.isLocked()) {
                thinkingEnabled = false;
                thinkingPhase = "IDLE";
                recordThought("IDLE", "warn", "Low battery motion lock triggered — resting.");
                break;
            }
            if (isFallRecoveryBusy()) {
                setFallPostureGuard(false);
                thinkingPhase = "FALL_RECOVERING";
                publishAutonomyUpdate();
                while (thinkingEnabled && !shutdownRequested && isFallRecoveryBusy()) {
                    if (!sleepInterruptibly(220)) break;
                }
                if (!thinkingEnabled || shutdownRequested) break;
                if (!sleepInterruptibly(1200)) break;
                thinkingPhase = "THINKING";
                continue;
            }
            if (isExternalActionYielding(loopExternalEpoch)) {
                while (thinkingEnabled && !shutdownRequested
                        && (System.currentTimeMillis() < externalActionYieldUntilMs
                            || (actionDirect != null && actionDirect.isPlaying())
                            || com.ubtechinc.alpha.hardware.DirectChestController.isExternalMotionActive())) {
                    if (!sleepInterruptibly(250)) break;
                }
                if (!thinkingEnabled || shutdownRequested) break;
                if (!sleepInterruptibly(900)) break;
                loopExternalEpoch = externalMotionEpoch.get();
                lastCognitionAt = 0L;
                continue;
            }
            long now = System.currentTimeMillis();

            // 0. Instant interactive spark from the Neural Cortex HUD ("scan", "ponder", "eureka", "floor")!
            String spark = pendingThinkSpark;
            if (spark != null && !spark.isEmpty()) {
                pendingThinkSpark = "";
                markInteresting();
                if ("floor".equals(spark)) {
                    performFloorFootSweep(false);
                    if (!thinkingEnabled || shutdownRequested) break;
                    lastCognitionAt = System.currentTimeMillis();
                    continue;
                }
                int secIdx = deepThinking.pickNextSector(now);
                moveHeadSmooth(deepThinking.sectorPan(secIdx), deepThinking.sectorTilt(secIdx), 460);
                if (!sleepInterruptibly(520)) break;
                if (!thinkingEnabled || shutdownRequested) break;
                runThinkingCognitionStep(secIdx, spark);
                lastCognitionAt = System.currentTimeMillis();
                continue;
            }

            // 1. Legs detected while thinking -> tilt head UP smoothly to see the person's face!
            if (lookUpOnLegsEnabled && legsDetected && lastDetectedFaces == 0
                    && (now - lastLegsDetectedAtMs) <= 3000L
                    && (now - lastLegLookUpAtMs) >= LEG_LOOKUP_COOLDOWN_MS) {
                performLegLookUpAndGreet();
                if (!thinkingEnabled || shutdownRequested) break;
                lastCognitionAt = System.currentTimeMillis();
                continue;
            }

            // 2. Face spotted -> smooth real-time eye-contact lock & warm expressive greeting!
            if (lastDetectedFaces > 0
                    && (now - lastFaceDetectedAtMs) <= 2500L
                    && (now - lastFaceGreetAt) >= 14_000L) {
                lastFaceGreetAt = now;
                markInteresting();
                thinkingPhase = "TRACKING_FACE";
                try { ledCenter.setHeadEyeLedLong(2, 8); } catch (Throwable ignored) {}
                String known = getActiveRecognizedPersonName(now);
                recordThought("TRACKING_FACE", "face", known.isEmpty()
                        ? "Spotted you while thinking — pausing my radar to keep eye contact and say hi!"
                        : ("Hey " + known + "! Locking eye contact and updating my social memory."));
                publishAutonomyUpdate();
                faceFollower.reset(currentHeadPanDeg, Math.min(118, currentHeadTiltDeg));
                long trackEnd = System.currentTimeMillis() + 1_600L;
                while (thinkingEnabled && !shutdownRequested && !isFallRecoveryBusy()
                        && System.currentTimeMillis() < trackEnd) {
                    if ((System.currentTimeMillis() - lastFaceDetectedAtMs) <= 1_100L
                            && lastFaceBoxX >= 0f && lastFaceBoxY >= 0f) {
                        int[] pt = faceFollower.update(lastFaceBoxX, lastFaceBoxY, false);
                        moveHeadSmooth(pt[0], pt[1], 220);
                    }
                    if (!sleepInterruptibly(220)) break;
                }
                if (!thinkingEnabled || shutdownRequested || isFallRecoveryBusy()) continue;
                thinkingPhase = "GREETING_HUMAN";
                publishAutonomyUpdate();
                executeThinkingStages(AutonomousLifeChoreographer.buildWarmWaveStages(
                        faceFollower.pan(), faceFollower.tilt()), true);
                thinkingPhase = "THINKING";
                publishAutonomyUpdate();
                lastCognitionAt = System.currentTimeMillis();
                continue;
            }

            // 3. Periodic deep visual perception snapshot so roomMemory & detectedObjects stay rich
            if (now - lastDetailedInspectAt >= INSPECT_INTERVAL_MS) {
                lastDetailedInspectAt = now;
                byte[] snap = captureBestEffortJpeg();
                if (snap != null && thinkingEnabled && !shutdownRequested) {
                    inspectSceneWithPerception(snap, "thinking_cortex", false, false);
                }
            }

            // 4. Primary Neural Cortex Cycle (~every 3.4s): pick curiosity-driven sector, glide gaze,
            //    fuse sonar + vision + memory, perform expressive URDF posture & stream live thoughts!
            if (lastCognitionAt == 0L || (now - lastCognitionAt) >= 3_400L) {
                int secIdx = deepThinking.pickNextSector(now);
                int tPan = deepThinking.sectorPan(secIdx);
                int tTilt = deepThinking.sectorTilt(secIdx);
                moveHeadSmooth(tPan, tTilt, 520);
                if (!sleepInterruptibly(560)) break;
                if (!thinkingEnabled || shutdownRequested || isFallRecoveryBusy()) continue;
                runThinkingCognitionStep(secIdx, "");
                lastCognitionAt = System.currentTimeMillis();
                continue;
            }

            // 5. Boredom tracker (gently rises only when completely idle/empty)
            long quietMs = Math.max(0L, now - lastInterestingAtMs);
            int timePct = (int) Math.min(100L, (quietMs * 100L) / BOREDOM_REST_MS);
            int streakBoost = boringInspectStreak >= 2 ? (boringInspectStreak - 1) * 18 : 0;
            boredomLevel = Math.min(100, timePct + streakBoost);
            boolean personRecently = (now - lastFaceDetectedAtMs) <= 8_000L
                    || (now - lastLegsDetectedAtMs) <= 8_000L;
            if (boredomLevel >= 100 && !personRecently) {
                performBoredCrouchAndSlacken();
                break;
            }

            if (!sleepInterruptibly(260)) break;
        }
        setFallPostureGuard(false);
        moveHeadSmooth(WalkFollower.PAN_HOME, WalkFollower.TILT_HOME, 360);
    }

    /** Executes one cognitive step on {@code sectorIdx} with synchronized LEDs, thought log & expressive posture. */
    private void runThinkingCognitionStep(int sectorIdx, String forcedSpark) {
        long now = System.currentTimeMillis();
        int sonarCm = usesSonarForWalls() && sonarCenter != null ? sonarCenter.getSonarDistanceCm() : -1;
        boolean faceFresh = lastDetectedFaces > 0 && (now - lastFaceDetectedAtMs) <= 2_500L;
        String person = getActiveRecognizedPersonName(now);
        boolean wallNow = wallDetected || (sonarCm > 0 && sonarCm <= Math.max(35, sonarCenter.getSonarThreshold()));
        boolean floorNow = kickableItemDetected && kickableConfidence >= 0.48f;

        List<String> objsSnapshot;
        List<String> memSnapshot;
        synchronized (memoryLock) {
            objsSnapshot = new java.util.ArrayList<String>(detectedObjects);
            memSnapshot = new java.util.ArrayList<String>(roomMemory);
        }

        DeepThinkingEngine.ThoughtDecision dec = deepThinking.stepCognition(
                sectorIdx, now, sonarCm, faceFresh, person, wallNow, floorNow,
                objsSnapshot, memSnapshot, forcedSpark);

        thinkingPhase = dec.stage == DeepThinkingEngine.CognitiveStage.EUREKA
                ? "EUREKA"
                : (dec.stage == DeepThinkingEngine.CognitiveStage.HYPOTHESIZE
                        || dec.stage == DeepThinkingEngine.CognitiveStage.SYNTHESIZE
                        ? "PONDERING" : "THINKING");
        lifePosture = dec.posture.id.toLowerCase();
        // Occasionally breathe yellow head LEDs during deep thinking steps to signify pondering
        yellowLedStepCounter++;
        boolean isDeepStage = (dec.stage == DeepThinkingEngine.CognitiveStage.QUESTION
                || dec.stage == DeepThinkingEngine.CognitiveStage.HYPOTHESIZE
                || dec.stage == DeepThinkingEngine.CognitiveStage.SYNTHESIZE);
        boolean breatheYellow = "ponder".equals(forcedSpark)
                || "focus".equals(forcedSpark)
                || (isDeepStage && (yellowLedStepCounter % 2 == 0));
        yellowLedThinking = breatheYellow;
        deepThinking.setYellowLedActive(breatheYellow);
        try { ledCenter.setThinkingYellowBreathe(breatheYellow); } catch (Throwable ignored) {}
        if (dec.stage == DeepThinkingEngine.CognitiveStage.EUREKA) {
            try { ledCenter.triggerThinkingEurekaFlash(); } catch (Throwable ignored) {}
        }
        recordThought(thinkingPhase, dec.thoughtKind, dec.thoughtText);
        publishAutonomyUpdate();

        boolean guardLean = (dec.posture == DeepThinkingEngine.ThinkingPosture.LEAN_CURIOUS);
        if (guardLean) setFallPostureGuard(true);
        try {
            executeThinkingStages(dec.postureStages, true);
        } finally {
            if (guardLean) setFallPostureGuard(false);
        }
        lifePosture = "standing";
        if (thinkingEnabled && !shutdownRequested) {
            thinkingPhase = "THINKING";
            publishAutonomyUpdate();
        }
    }

    /** True whenever FallRecoveryCenter is actively handling a fall or self stand-up. */
    private boolean isFallRecoveryBusy() {
        FallRecoveryCenter frc = this.fallRecoveryCenter;
        return frc != null && frc.isFallOrRecoveryActive();
    }

    private void setFallPostureGuard(boolean active) {
        FallRecoveryCenter frc = this.fallRecoveryCenter;
        if (frc != null) {
            try { frc.setIntentionalPostureGuard(active); } catch (Throwable ignored) {}
        }
    }

    /**
     * Executes a 3D-URDF-verified Autonomous Life stage sequence smoothly while yielding
     * instantaneously to MotionLock, FallRecovery, or user pause.
     */
    private boolean executeLifeStages(AutonomousLifeChoreographer.Stage[] stages,
            boolean keepInterruptible, boolean yieldOnFall) {
        if (stages == null || stages.length == 0) return true;
        final long startEpoch = externalMotionEpoch.get();
        livingIdle.notifyExternalMotionYield();
        for (int i = 0; i < stages.length; i++) {
            if (shutdownRequested || MotionLock.isLocked()) return false;
            if (externalMotionEpoch.get() != startEpoch) return false;
            if (actionDirect != null && actionDirect.isPlaying()) return false;
            if (yieldOnFall && isFallRecoveryBusy()) return false;
            if (keepInterruptible && (!roamingEnabled || Thread.currentThread().isInterrupted())) {
                return false;
            }
            AutonomousLifeChoreographer.Stage st = stages[i];
            if (ubxApi != null) {
                try {
                    ubxApi.sendPose20(st.pose, st.moveMs);
                    currentHeadPanDeg = st.pose[18];
                    currentHeadTiltDeg = st.pose[19];
                    headTiltedUp = currentHeadTiltDeg <= (WalkFollower.TILT_HOME - 8);
                } catch (Throwable ignored) {}
            }
            if (keepInterruptible) {
                if (!sleepInterruptibly(st.pauseMs)) return false;
            } else {
                try {
                    Thread.sleep(st.pauseMs);
                } catch (InterruptedException ie) {
                    return false;
                }
            }
            if (externalMotionEpoch.get() != startEpoch) return false;
        }
        return true;
    }

    /** Executes an expressive Thinking Mode posture sequence while yielding cleanly on stop/fall/external action. */
    private boolean executeThinkingStages(AutonomousLifeChoreographer.Stage[] stages, boolean yieldOnFall) {
        if (stages == null || stages.length == 0) return true;
        final long startEpoch = externalMotionEpoch.get();
        livingIdle.notifyExternalMotionYield();
        for (int i = 0; i < stages.length; i++) {
            if (shutdownRequested || MotionLock.isLocked() || !thinkingEnabled
                    || Thread.currentThread().isInterrupted()) return false;
            if (externalMotionEpoch.get() != startEpoch) return false;
            if (actionDirect != null && actionDirect.isPlaying()) return false;
            if (yieldOnFall && isFallRecoveryBusy()) return false;
            AutonomousLifeChoreographer.Stage st = stages[i];
            if (ubxApi != null) {
                try {
                    ubxApi.sendPose20(st.pose, st.moveMs);
                    currentHeadPanDeg = st.pose[18];
                    currentHeadTiltDeg = st.pose[19];
                    headTiltedUp = currentHeadTiltDeg <= (WalkFollower.TILT_HOME - 8);
                } catch (Throwable ignored) {}
            }
            if (!sleepInterruptibly(st.pauseMs)) return false;
            if (externalMotionEpoch.get() != startEpoch) return false;
        }
        return true;
    }

    /**
     * Ultra-safe 3D-URDF-verified deep ground-look foot sweep (runs every ~90 seconds in Autonomous
     * Life or on-demand from the Thinking HUD): bends smoothly forward so the camera faces straight
     * at the ground around both feet, sweeps the head left &amp; right scanning for kickable items,
     * rises safely back to {@code BOOT_POSE}, and immediately kicks any spotted floor item forward!
     */
    private void performFloorFootSweep(boolean inRoamingMode) {
        if (isFallRecoveryBusy() || MotionLock.isLocked()) return;
        thinkingPhase = "SWEEPING_FEET";
        lifePosture = "floor_sweep";
        floorSweepsCount++;
        try { ledCenter.setHeadEyeLedLong(6, 8); } catch (Throwable ignored) {}
        recordThought("SWEEPING_FEET", "vision",
                "Bending down safely to point my camera at the ground and check around my feet for objects to kick!");
        publishAutonomyUpdate();
        notifyChanged();

        AutonomousLifeChoreographer.Stage[] stages = AutonomousLifeChoreographer.buildFloorFootSweepStages();
        boolean foundItem = false;
        boolean foundUseLeft = false;
        int foundPan = WalkFollower.PAN_HOME;
        float bestConf = 0f;
        String foundLegLabel = "";

        setFallPostureGuard(true);
        boolean completedRise = true;
        try {
            for (int si = 0; si < stages.length; si++) {
                AutonomousLifeChoreographer.Stage[] one = new AutonomousLifeChoreographer.Stage[]{stages[si]};
                boolean ok = inRoamingMode
                        ? executeLifeStages(one, true, true)
                        : executeThinkingStages(one, true);
                if (!ok) {
                    completedRise = false;
                    // Safety guarantee: if interrupted mid-bend (except fall recovery or user action),
                    // rise cleanly back to upright so the robot is never left bent over!
                    if (!isFallRecoveryBusy() && !MotionLock.isLocked()
                            && (actionDirect == null || !actionDirect.isPlaying())) {
                        AutonomousLifeChoreographer.Stage[] recovery = new AutonomousLifeChoreographer.Stage[]{
                                stages[stages.length - 2], stages[stages.length - 1]
                        };
                        executeLifeStages(recovery, false, true);
                    }
                    break;
                }
                // Ground-facing sweep fixations (stages 1..5: center, left foot, inner left, right foot, inner right)
                if (si >= 1 && si <= 5 && !isFallRecoveryBusy()) {
                    int stagePan = stages[si].pose[18];
                    boolean sawKickable = kickableItemDetected && kickableConfidence >= 0.42f;
                    if (sawKickable && kickableConfidence >= bestConf) {
                        bestConf = kickableConfidence;
                        foundItem = true;
                        foundPan = stagePan;
                        int sonarCm = usesSonarForWalls() && sonarCenter != null
                                ? sonarCenter.getSonarDistanceCm() : -1;
                        ForwardKickPlanner.ItemLegEstimate est = ForwardKickPlanner.detectItemLeg(
                                true, kickableCenterX, kickableCenterY, stagePan, sonarCm);
                        if ("left".equals(est.recommendedLeg)) {
                            foundUseLeft = true;
                            foundLegLabel = "left";
                        } else if ("right".equals(est.recommendedLeg)) {
                            foundUseLeft = false;
                            foundLegLabel = "right";
                        } else {
                            foundUseLeft = stagePan < WalkFollower.PAN_HOME;
                            foundLegLabel = foundUseLeft ? "left" : "right";
                        }
                    }
                }
            }
        } finally {
            setFallPostureGuard(false);
            lifePosture = "standing";
        }

        if (!completedRise || shutdownRequested || isFallRecoveryBusy()) return;

        if (foundItem && kickObjectsEnabled) {
            recordThought("SWEEPING_FEET", "action",
                    "Aha! Spotted a kickable object right near my " + foundLegLabel
                            + " foot during my ground sweep — lining up a balanced forward kick!");
            publishAutonomyUpdate();
            consecutiveKickableFrames = 0;
            performBalancedKick(foundUseLeft, "life_foot_sweep_kick");
            if (!shutdownRequested && !isFallRecoveryBusy()
                    && ((inRoamingMode && roamingEnabled) || (!inRoamingMode && thinkingEnabled))) {
                thinkingPhase = "DELIGHTED";
                recordThought("DELIGHTED", "action", "Boop! Found it by my feet and kicked it clean forward!");
                publishAutonomyUpdate();
                if (inRoamingMode) {
                    executeLifeStages(AutonomousLifeChoreographer.buildDelightBounceStages(foundPan), true, true);
                } else {
                    executeThinkingStages(AutonomousLifeChoreographer.buildDelightBounceStages(foundPan), true);
                }
            }
        } else if (foundItem) {
            recordThought("SWEEPING_FEET", "vision",
                    "Spotted an item near my " + foundLegLabel + " foot (auto-kick is toggled off, so leaving it be).");
        } else {
            recordThought("SWEEPING_FEET", "vision",
                    "Checked all around both feet — ground is clear! Standing tall again.");
        }
        thinkingPhase = inRoamingMode ? "AUTONOMOUS_LIFE" : "THINKING";
        publishAutonomyUpdate();
    }

    /**
     * Autonomous Life Mode (replaces basic Roaming Mode):
     * gives Alpha2 genuine, smooth, human-like agency — walking smoothly with curious glances,
     * following your face in real time and waving warmly, looking up at people's legs, bending
     * down to examine floor items closely (with AI recognition) before kicking them forward and
     * celebrating, sitting down into a 3D-URDF-balanced Perch Sit to rest/breathe/people-watch/wave
     * while seated and standing smoothly back up, stretching, pondering, and searching the room
     * for recognized people &amp; objects — all without EVER interfering with Fall Recovery!
     */
    private void runRoamingLoop() {
        ensureObstacleSonarConfigured();
        ensureCameraStartedBestEffort();
        try { ledCenter.setHeadEyeLedLong(4, 7); } catch (Throwable ignored) {}
        markInteresting();

        final AutonomousLifeChoreographer.SeatedLifeSynthesizer seatedSynth =
                new AutonomousLifeChoreographer.SeatedLifeSynthesizer(System.currentTimeMillis());
        final AutonomousLifeChoreographer.FaceFollowTracker faceFollower =
                new AutonomousLifeChoreographer.FaceFollowTracker();

        try {
            if (needStandUpOnWake) {
                needStandUpOnWake = false;
                thinkingPhase = "AWAKENING";
                publishAutonomyUpdate();
                performOrientationCheckedStandUp("Waking up for Autonomous Life");
                if (shutdownRequested || !roamingEnabled || Thread.currentThread().isInterrupted()) return;
            }

            long loopStartMs = System.currentTimeMillis();
            long lastWallAt = 0L;
            long lastTalkAt = loopStartMs;
            long walkStartedAtMs = 0L;
            long walkBurstStartedAtMs = 0L;
            long lastCycleSwitchAt = 0L;
            long seatedStartedAtMs = 0L;
            long lastSitEndedAtMs = loopStartMs - 15_000L; // allow first natural sit after ~27s+ of living
            long lastExamineAtMs = 0L;
            long lastStretchAtMs = loopStartMs - 20_000L;
            long lastPonderAtMs = loopStartMs - 15_000L;
            long lastRoomScanAtMs = loopStartMs - 8_000L;
            long lastLivelyActAtMs = loopStartMs - 14_000L; // first ~15s act appears naturally after initial walk
            long lastFloorSweepAtMs = loopStartMs;         // deep ground-look foot sweep every ~90s (~1.5 min)
            long lastBackupTurnAtMs = loopStartMs;         // natural random backup+turn waits >= 45s minimum
            long lastFaceEngageAtMs = 0L;
            long lastSeatedWaveAtMs = 0L;
            long lastSeatedTickAtMs = 0L;
            final AutonomousLifeRepertoire.ShuffleBag livelyBag =
                    new AutonomousLifeRepertoire.ShuffleBag(random);
            int consecutiveWallHits = 0;
            int consecutiveSonarWallReadings = 0;
            long sonarWallSinceMs = 0L;
            boolean turnLeftNext = true;
            boolean scanStartLeft = true;
            boolean ponderLeft = true;
            boolean ledWalkSet = false;
            boolean cycleFastState = false;
            boolean justStoodFromSit = false;
            long loopExternalEpoch = externalMotionEpoch.get();

            while (roamingEnabled && !shutdownRequested && !Thread.currentThread().isInterrupted()) {
                if (MotionLock.isLocked()) {
                    roamingEnabled = false;
                    DirectChestController.setForceCmd5(false);
                    actAudioPlayer.stop();
                    thinkingPhase = "IDLE";
                    recordThought("IDLE", "warn", "Low battery motion lock triggered — pausing Autonomous Life.");
                    break;
                }

                // 0. NON-INTERFERING FALL RECOVERY YIELD: if a real fall or self stand-up starts,
                //    immediately yield 100% control until FallRecoveryCenter finishes standing up!
                if (isFallRecoveryBusy()) {
                    actAudioPlayer.stop();
                    setFallPostureGuard(false);
                    try { walkCenter.setGazeOffset(0.0, 0.0); } catch (Throwable ignored) {}
                    try { walkCenter.release(); } catch (Throwable ignored) {}
                    lifeSeated = false;
                    lifePosture = "standing";
                    ledWalkSet = false;
                    walkStartedAtMs = 0L;
                    walkBurstStartedAtMs = 0L;
                    consecutiveSonarWallReadings = 0;
                    sonarWallSinceMs = 0L;
                    thinkingPhase = "FALL_RECOVERING";
                    recordThought("FALL_RECOVERING", "warn",
                            "Yielding to Fall Recovery — waiting cleanly until back upright.");
                    publishAutonomyUpdate();
                    notifyChanged();
                    while (roamingEnabled && !shutdownRequested && isFallRecoveryBusy()) {
                        if (!sleepInterruptibly(220)) break;
                    }
                    if (!roamingEnabled || shutdownRequested) break;
                    if (!sleepInterruptibly(1500)) break;
                    thinkingPhase = "AUTONOMOUS_LIFE";
                    recordThought("AUTONOMOUS_LIFE", "action",
                            "Caught my balance and back on my feet — resuming Autonomous Life!");
                    publishAutonomyUpdate();
                    continue;
                }

                // 0b. USER ACTION / DANCE YIELD: never fight or preempt a user-started action or dance!
                if (isExternalActionYielding(loopExternalEpoch)) {
                    setFallPostureGuard(false);
                    try { walkCenter.setGazeOffset(0.0, 0.0); } catch (Throwable ignored) {}
                    try { walkCenter.release(); } catch (Throwable ignored) {}
                    lifeSeated = false;
                    lifePosture = "standing";
                    ledWalkSet = false;
                    walkStartedAtMs = 0L;
                    walkBurstStartedAtMs = 0L;
                    consecutiveSonarWallReadings = 0;
                    sonarWallSinceMs = 0L;
                    while (roamingEnabled && !shutdownRequested
                            && (System.currentTimeMillis() < externalActionYieldUntilMs
                                || (actionDirect != null && actionDirect.isPlaying())
                                || com.ubtechinc.alpha.hardware.DirectChestController.isExternalMotionActive())) {
                        if (!sleepInterruptibly(250)) break;
                    }
                    if (!roamingEnabled || shutdownRequested) break;
                    if (!sleepInterruptibly(1200)) break;
                    loopExternalEpoch = externalMotionEpoch.get();
                    continue;
                }

                long now = System.currentTimeMillis();
                boolean currentlyWalking = walkCenter != null && walkCenter.isWalking(false);
                boolean pastWalkLeadIn = !currentlyWalking || (walkStartedAtMs > 0L && (now - walkStartedAtMs) >= 1_200L);

                // Read sensors cleanly once per tick
                boolean useSonar = usesSonarForWalls();
                boolean usePir = usesPirForWalls();
                int threshold = Math.max(30, sonarCenter.getSonarThreshold());
                int rawSonarCm = sonarCenter != null ? sonarCenter.getSonarDistanceCm() : -1;
                int sonarCm = useSonar ? rawSonarCm : -1;
                boolean pirTriggeredNow = isPirWallTriggered(now);

                // Cycle walk mode: seamlessly shift Fast Static <-> Slow Accel without stopping!
                if (!lifeSeated && walkCenter != null && WalkCenter.WALK_MODE_CYCLE.equals(walkCenter.getWalkMode())) {
                    boolean wantFast = cycleFastState;
                    boolean pirNear = usePir && pirTriggeredNow;
                    if (useSonar || usePir) {
                        if (pirNear || (useSonar && rawSonarCm > 0 && rawSonarCm <= CYCLE_SLOW_ENTER_CM)) {
                            wantFast = false;
                        } else if ((!useSonar || rawSonarCm <= 0 || rawSonarCm >= CYCLE_FAST_EXIT_CM) && !pirNear) {
                            wantFast = true;
                        }
                    } else if (now - lastCycleSwitchAt >= CYCLE_CAMERA_ONLY_PERIOD_MS) {
                        wantFast = !cycleFastState;
                    }
                    if (wantFast != cycleFastState && (lastCycleSwitchAt == 0L || (now - lastCycleSwitchAt) >= CYCLE_MIN_SWITCH_GAP_MS)) {
                        cycleFastState = wantFast;
                        lastCycleSwitchAt = now;
                        walkCenter.setCycleFastActive(wantFast);
                        recordThought("AUTONOMOUS_LIFE", "action", wantFast
                                ? ("Open space ahead" + (rawSonarCm > 0 ? " (" + rawSonarCm + " cm)" : "") + " — gliding into Fast walk.")
                                : ("Something ahead" + (rawSonarCm > 0 ? " (" + rawSonarCm + " cm)" : " on PIR") + " — easing into Slow accel walk."));
                    }
                }

                // Debounce sonar & visual wall readings (sonar must stay <= ~60 cm for > 3 seconds before backing up)
                int sonarWallThresholdCm = Math.max(DEFAULT_AVOID_SONAR_CM, threshold);
                if (useSonar && sonarCm > 0 && sonarCm <= sonarWallThresholdCm) {
                    consecutiveSonarWallReadings++;
                    if (sonarWallSinceMs == 0L) {
                        sonarWallSinceMs = now;
                    }
                } else {
                    consecutiveSonarWallReadings = 0;
                    sonarWallSinceMs = 0L;
                }
                long sonarWallHeldMs = (sonarWallSinceMs > 0L) ? Math.max(0L, now - sonarWallSinceMs) : 0L;
                boolean sonarEmergency = useSonar && sonarCm > 0 && sonarCm <= CLOSE_BACKUP_SONAR_CM;
                boolean sonarWall = useSonar && sonarCm > 0
                        && (sonarEmergency || (sonarCm <= sonarWallThresholdCm && sonarWallHeldMs > SONAR_WALL_HOLD_MS));
                boolean pirWall = usePir && pirTriggeredNow && consecutiveFaceFrames < 2 && consecutiveLegsFrames < 2;
                boolean sonarConfirmsOpen = useSonar && sonarCm > (sonarWallThresholdCm + 25);
                boolean visualWall = pastWalkLeadIn && !sonarConfirmsOpen
                        && wallDetected && consecutiveVisualWallFrames >= 4 && wallConfidence >= 0.56f
                        && consecutiveFaceFrames == 0 && consecutiveLegsFrames == 0;

                boolean faceFresh = consecutiveFaceFrames >= 2 && (now - lastFaceDetectedAtMs) <= 1_800L;
                String activeKnownName = getActiveRecognizedPersonName(now);
                boolean knownFaceFresh = faceFresh && !activeKnownName.isEmpty();
                boolean legsFresh = lookUpOnLegsEnabled && consecutiveLegsFrames >= 2
                        && (now - lastLegsDetectedAtMs) <= 1_800L && !faceFresh;
                boolean itemReady = pastWalkLeadIn && kickableItemDetected
                        && (consecutiveKickableFrames >= 3 || kickableConfidence >= 0.78f
                            || (sonarWall && sonarCm >= 14 && consecutiveKickableFrames >= 2))
                        && consecutiveFaceFrames == 0 && consecutiveLegsFrames == 0 && !visualWall;

                // Build deterministic sensory + affective snapshot for LifeDecisionEngine
                ConsciousnessEngine.Snapshot cs = consciousnessEngine.getSnapshot(now);
                AutonomousLifeChoreographer.SensoryInput in = new AutonomousLifeChoreographer.SensoryInput();
                in.isSeated = lifeSeated;
                in.seatedDurationMs = lifeSeated ? Math.max(0L, now - seatedStartedAtMs) : 0L;
                in.walkBurstMs = (!lifeSeated && walkBurstStartedAtMs > 0L) ? Math.max(0L, now - walkBurstStartedAtMs) : 0L;
                in.timeSinceLastSitMs = Math.max(0L, now - lastSitEndedAtMs);
                in.timeSinceLastExamineMs = Math.max(0L, now - lastExamineAtMs);
                in.timeSinceLastKickMs = Math.max(0L, now - lastKickAtMs);
                in.timeSinceLastStretchMs = Math.max(0L, now - lastStretchAtMs);
                in.timeSinceLastPonderMs = Math.max(0L, now - lastPonderAtMs);
                in.timeSinceLastScanMs = Math.max(0L, now - lastRoomScanAtMs);
                in.timeSinceLastGreetMs = Math.max(0L, now - lastFaceEngageAtMs);
                in.timeSinceLastLivelyActMs = Math.max(0L, now - lastLivelyActAtMs);
                in.timeSinceLastFloorSweepMs = Math.max(0L, now - lastFloorSweepAtMs);
                in.timeSinceLastBackupTurnMs = Math.max(0L, now - lastBackupTurnAtMs);

                in.wallBlocked = (sonarWall || pirWall || visualWall) && !itemReady;
                in.faceVisible = faceFresh;
                in.knownPersonVisible = knownFaceFresh;
                in.legsVisible = legsFresh;
                in.kickableItemVisible = itemReady;
                in.kickObjectsEnabled = kickObjectsEnabled;
                in.lookUpOnLegsEnabled = lookUpOnLegsEnabled;
                in.energy = cs.energy;
                in.curiosity = cs.curiosity;
                in.sociability = cs.sociability;
                in.sonarCm = sonarCm;
                in.randomPercent = random.nextInt(100);

                AutonomousLifeChoreographer.LifeAction action =
                        AutonomousLifeChoreographer.LifeDecisionEngine.choose(in);

                // If we just stood back up from sitting, do a natural stretch 55% of the time!
                if (justStoodFromSit && action == AutonomousLifeChoreographer.LifeAction.WALK_EXPLORE) {
                    justStoodFromSit = false;
                    if (random.nextInt(100) < 55 && (now - lastStretchAtMs) >= 25_000L) {
                        action = AutonomousLifeChoreographer.LifeAction.STRETCH;
                    }
                }

                switch (action) {
                    case SEATED_STAY_ALIVE: {
                        // Refresh posture guard lease so gentle seated breathing never trips early-freefall
                        setFallPostureGuard(true);
                        long dtMs = lastSeatedTickAtMs > 0L ? Math.max(180L, Math.min(600L, now - lastSeatedTickAtMs)) : 380L;
                        lastSeatedTickAtMs = now;
                        boolean trackingFaceNow = (now - lastFaceDetectedAtMs) <= 1_400L && lastFaceBoxX >= 0f;
                        if (trackingFaceNow) {
                            if (!"SEATED_WATCHING".equals(thinkingPhase)) {
                                thinkingPhase = "SEATED_WATCHING";
                                try { ledCenter.setHeadEyeLedLong(2, 8); } catch (Throwable ignored) {}
                                publishAutonomyUpdate();
                            }
                            if ((now - lastSeatedWaveAtMs) >= 10_000L) {
                                lastSeatedWaveAtMs = now;
                                lifeGreetingsCount++;
                                seatedSynth.triggerSeatedWave();
                                String who = !activeKnownName.isEmpty() ? activeKnownName : "you";
                                recordThought("SEATED_WATCHING", "face",
                                        "Spotted " + who + " while sitting — keeping eye contact and waving hello!");
                                byte[] snap = captureBestEffortJpeg();
                                if (snap != null) {
                                    final byte[] jpegCopy = snap;
                                    if (periodicPhotoInFlight.compareAndSet(false, true)) {
                                        photoExecutor.execute(new Runnable() {
                                            @Override public void run() {
                                                try { identifyAndGreetPerson(jpegCopy, "autonomous_life_seated", true, false); }
                                                finally { periodicPhotoInFlight.set(false); }
                                            }
                                        });
                                    }
                                }
                            }
                        } else if (!"SEATED_LIFE".equals(thinkingPhase)) {
                            thinkingPhase = "SEATED_LIFE";
                            try { ledCenter.setHeadEyeLedLong(4, 6); } catch (Throwable ignored) {}
                            publishAutonomyUpdate();
                        }

                        int[] seatedPose = seatedSynth.nextPose(now, dtMs / 1000.0,
                                trackingFaceNow, lastFaceBoxX, lastFaceBoxY);
                        if (ubxApi != null && !isFallRecoveryBusy()) {
                            try {
                                ubxApi.sendPose20(seatedPose, 380);
                                currentHeadTiltDeg = seatedPose[19];
                                headTiltedUp = currentHeadTiltDeg <= (WalkFollower.TILT_HOME - 8);
                            } catch (Throwable ignored) {}
                        }
                        if (!sleepInterruptibly(380)) break;
                        continue;
                    }

                    case STAND_UP_FROM_SIT: {
                        thinkingPhase = "STANDING_UP";
                        lifePosture = "standing";
                        String reason = knownFaceFresh
                                ? ("Spotted " + activeKnownName + " — standing up smoothly to say hi!")
                                : "Feeling refreshed after sitting — rising smoothly back to my feet.";
                        recordThought("STANDING_UP", "action", reason);
                        try { ledCenter.setHeadEyeLedLong(4, 7); } catch (Throwable ignored) {}
                        publishAutonomyUpdate();
                        notifyChanged();

                        setFallPostureGuard(true);
                        boolean stood = executeLifeStages(
                                AutonomousLifeChoreographer.buildStandUpFromSitStages(
                                        seatedSynth.currentPan(), seatedSynth.currentTilt()),
                                true, true);
                        setFallPostureGuard(false);
                        lifeSeated = false;
                        lastSitEndedAtMs = System.currentTimeMillis();
                        consciousnessEngine.setResting(false);
                        consciousnessEngine.onInteractionWake(lastSitEndedAtMs);
                        walkBurstStartedAtMs = 0L;
                        justStoodFromSit = stood && !knownFaceFresh;
                        if (stood) {
                            thinkingPhase = "AUTONOMOUS_LIFE";
                            publishAutonomyUpdate();
                            notifyChanged();
                        }
                        continue;
                    }

                    case SIT_DOWN_TO_REST: {
                        ledWalkSet = false;
                        try { walkCenter.setGazeOffset(0.0, 0.0); } catch (Throwable ignored) {}
                        try { walkCenter.release(); } catch (Throwable ignored) {}
                        if (!waitForWalkStop(2600L)) break;
                        if (isFallRecoveryBusy()) continue;

                        thinkingPhase = "SITTING_DOWN";
                        lifePosture = "seated";
                        recordThought("SITTING_DOWN", "action",
                                "Taking a cozy breather — lowering smoothly into a balanced Perch Sit to watch the room.");
                        try { ledCenter.setHeadEyeLedLong(4, 6); } catch (Throwable ignored) {}
                        publishAutonomyUpdate();
                        notifyChanged();

                        setFallPostureGuard(true);
                        int curPan = currentHeadPanServo();
                        boolean sat = executeLifeStages(
                                AutonomousLifeChoreographer.buildSitDownStages(curPan, 114),
                                true, true);
                        if (!sat) {
                            setFallPostureGuard(false);
                            lifeSeated = false;
                            lifePosture = "standing";
                            continue;
                        }
                        lifeSeated = true;
                        sitsCount++;
                        seatedStartedAtMs = System.currentTimeMillis();
                        lastSeatedTickAtMs = seatedStartedAtMs;
                        walkBurstStartedAtMs = 0L;
                        walkStartedAtMs = 0L;
                        seatedSynth.reset(curPan, 114);
                        consciousnessEngine.setResting(true);
                        thinkingPhase = "SEATED_LIFE";
                        recordThought("SEATED_LIFE", "action",
                                "Seated comfortably (#" + sitsCount + ") — breathing softly, looking around, and watching for faces.");
                        publishAutonomyUpdate();
                        notifyChanged();
                        continue;
                    }

                    case TRACK_AND_GREET_FACE: {
                        ledWalkSet = false;
                        lastFaceEngageAtMs = now;
                        try { walkCenter.setGazeOffset(0.0, 0.0); } catch (Throwable ignored) {}
                        try { walkCenter.release(); } catch (Throwable ignored) {}
                        if (!waitForWalkStop(2600L)) break;
                        if (isFallRecoveryBusy()) continue;

                        thinkingPhase = "TRACKING_FACE";
                        lifeGreetingsCount++;
                        try { ledCenter.setHeadEyeLedLong(2, 8); } catch (Throwable ignored) {}
                        String known = getActiveRecognizedPersonName(System.currentTimeMillis());
                        recordThought("TRACKING_FACE", "face", known.isEmpty()
                                ? "Found a person! Stopping to follow your face smoothly and say hello."
                                : ("Hey " + known + "! Stopping to keep eye contact and greet you!"));
                        publishAutonomyUpdate();
                        notifyChanged();

                        // Trigger face recognition & Xiaozhi greeting asynchronously while keeping silky eye contact
                        final byte[] greetJpeg = captureBestEffortJpeg();
                        if (greetJpeg != null && periodicPhotoInFlight.compareAndSet(false, true)) {
                            photoExecutor.execute(new Runnable() {
                                @Override public void run() {
                                    try { identifyAndGreetPerson(greetJpeg, "autonomous_life_face", true, false); }
                                    finally { periodicPhotoInFlight.set(false); }
                                }
                            });
                        }

                        // Real-time smooth face-following for ~1.6s before waving, then continue tracking ~2.8s!
                        faceFollower.reset(currentHeadPanServo(), Math.min(118, currentHeadTiltDeg));
                        long trackPhase1End = System.currentTimeMillis() + 1_600L;
                        while (roamingEnabled && !shutdownRequested && !isFallRecoveryBusy()
                                && System.currentTimeMillis() < trackPhase1End) {
                            if ((System.currentTimeMillis() - lastFaceDetectedAtMs) <= 1_200L
                                    && lastFaceBoxX >= 0f && lastFaceBoxY >= 0f) {
                                int[] pt = faceFollower.update(lastFaceBoxX, lastFaceBoxY, false);
                                moveHeadSmooth(pt[0], pt[1], 220);
                            }
                            if (!sleepInterruptibly(220)) break;
                        }
                        if (!roamingEnabled || shutdownRequested || isFallRecoveryBusy()) continue;

                        // Warm procedural face-locked wave (or delight bounce for recognized friend!)
                        thinkingPhase = "GREETING_HUMAN";
                        publishAutonomyUpdate();
                        boolean recognizedFriend = !getActiveRecognizedPersonName(System.currentTimeMillis()).isEmpty();
                        if (recognizedFriend && random.nextInt(100) < 40) {
                            executeLifeStages(AutonomousLifeChoreographer.buildDelightBounceStages(faceFollower.pan()), true, true);
                        } else {
                            executeLifeStages(AutonomousLifeChoreographer.buildWarmWaveStages(
                                    faceFollower.pan(), faceFollower.tilt()), true, true);
                        }

                        // Keep following their face smoothly for another ~3.2s while they're still right here!
                        thinkingPhase = "TRACKING_FACE";
                        long trackPhase2End = System.currentTimeMillis() + 3_200L;
                        long lastSeenInside = System.currentTimeMillis();
                        while (roamingEnabled && !shutdownRequested && !isFallRecoveryBusy()
                                && System.currentTimeMillis() < trackPhase2End) {
                            long tNow = System.currentTimeMillis();
                            if ((tNow - lastFaceDetectedAtMs) <= 1_000L && lastFaceBoxX >= 0f && lastFaceBoxY >= 0f) {
                                lastSeenInside = tNow;
                                int[] pt = faceFollower.update(lastFaceBoxX, lastFaceBoxY, false);
                                moveHeadSmooth(pt[0], pt[1], 240);
                            } else if (tNow - lastSeenInside >= 1_400L) {
                                break;
                            }
                            if (!sleepInterruptibly(240)) break;
                        }

                        // Politely turn gently to continue exploring if person is still blocking directly ahead
                        if (roamingEnabled && !shutdownRequested && !isFallRecoveryBusy()
                                && (System.currentTimeMillis() - lastFaceDetectedAtMs) <= 1_400L) {
                            String turnAct = turnLeftNext ? WalkFollower.DEFAULT_WALK_LEFT : WalkFollower.DEFAULT_WALK_RIGHT;
                            turnLeftNext = !turnLeftNext;
                            recordThought("AUTONOMOUS_LIFE", "action",
                                    "Nice seeing you! Turning smoothly to explore another corner of the room.");
                            long turnEpoch = externalMotionEpoch.get();
                            playFullTurnAction(turnAct, null, 7_500L, turnEpoch, true);
                        }
                        moveHeadSmooth(WalkFollower.PAN_HOME, WalkFollower.TILT_HOME, 360);
                        lastFaceEngageAtMs = System.currentTimeMillis();
                        consecutiveFaceFrames = 0;
                        walkStartedAtMs = 0L;
                        walkBurstStartedAtMs = 0L;
                        thinkingPhase = "AUTONOMOUS_LIFE";
                        publishAutonomyUpdate();
                        continue;
                    }

                    case LOOK_UP_AT_LEGS: {
                        ledWalkSet = false;
                        lastFaceEngageAtMs = now;
                        try { walkCenter.setGazeOffset(0.0, 0.0); } catch (Throwable ignored) {}
                        try { walkCenter.release(); } catch (Throwable ignored) {}
                        if (!waitForWalkStop(2600L)) break;
                        if (isFallRecoveryBusy()) continue;

                        performLegLookUpAndGreet();
                        consecutiveLegsFrames = 0;
                        walkStartedAtMs = 0L;
                        thinkingPhase = "AUTONOMOUS_LIFE";
                        publishAutonomyUpdate();
                        continue;
                    }

                    case EXAMINE_THEN_KICK_ITEM: {
                        ledWalkSet = false;
                        lastExamineAtMs = now;
                        boolean useLeft = "left".equals(kickableRecommendedLeg)
                                || (kickableRecommendedLeg.isEmpty() && kickableCenterX < 0.50f);
                        int itemPan = computePanForCenterX(kickableCenterX);
                        String legNote = (!"none".equals(kickableItemLeg) && !kickableItemLeg.isEmpty())
                                ? (" in front of my " + kickableItemLeg + " leg") : "";

                        try { walkCenter.setGazeOffset(0.0, 0.0); } catch (Throwable ignored) {}
                        try { walkCenter.release(); } catch (Throwable ignored) {}
                        if (!waitForWalkStop(2600L)) break;
                        if (isFallRecoveryBusy()) continue;

                        thinkingPhase = "EXAMINING_OBJECT";
                        lifePosture = "examining";
                        examinesCount++;
                        try { ledCenter.setHeadEyeLedLong(6, 8); } catch (Throwable ignored) {}
                        recordThought("EXAMINING_OBJECT", "vision",
                                "Ooh, spotted something on the floor" + legNote + " — bending down smoothly to examine it!");
                        publishAutonomyUpdate();
                        notifyChanged();

                        setFallPostureGuard(true);
                        AutonomousLifeChoreographer.Stage[] bendStages =
                                AutonomousLifeChoreographer.buildBendExamineStages(itemPan);
                        boolean bentOk = true;
                        for (int si = 0; si < bendStages.length; si++) {
                            if (!executeLifeStages(new AutonomousLifeChoreographer.Stage[]{bendStages[si]}, true, true)) {
                                bentOk = false;
                                break;
                            }
                            // At the deepest focus pose (stage 1), snap a close-up photo for AI object recognition!
                            if (si == 1 && !isFallRecoveryBusy()) {
                                byte[] closeJpeg = captureBestEffortJpeg();
                                if (closeJpeg != null) {
                                    inspectSceneWithPerception(closeJpeg, "autonomous_life_examine", true, false);
                                }
                            }
                        }
                        setFallPostureGuard(false);
                        lifePosture = "standing";

                        if (!bentOk || !roamingEnabled || shutdownRequested || isFallRecoveryBusy()) continue;

                        // Playfully kick the examined floor item forward with the matching leg, then celebrate!
                        if (kickObjectsEnabled && (System.currentTimeMillis() - lastKickAtMs) >= KICK_COOLDOWN_MS) {
                            consecutiveKickableFrames = 0;
                            consecutiveSonarWallReadings = 0;
                            sonarWallSinceMs = 0L;
                            performBalancedKick(useLeft, "life_examined_kick");
                            if (!roamingEnabled || shutdownRequested || isFallRecoveryBusy()) continue;
                            // Watch where it went & do a happy little bounce!
                            thinkingPhase = "DELIGHTED";
                            recordThought("DELIGHTED", "action", "Boop! Kicked it forward — watching it roll!");
                            publishAutonomyUpdate();
                            executeLifeStages(AutonomousLifeChoreographer.buildDelightBounceStages(itemPan), true, true);
                        }
                        consecutiveKickableFrames = 0;
                        walkStartedAtMs = 0L;
                        walkBurstStartedAtMs = 0L;
                        thinkingPhase = "AUTONOMOUS_LIFE";
                        publishAutonomyUpdate();
                        continue;
                    }

                    case KICK_ITEM: {
                        boolean useLeft = "left".equals(kickableRecommendedLeg)
                                || (kickableRecommendedLeg.isEmpty() && kickableCenterX < 0.50f);
                        int itemPan = computePanForCenterX(kickableCenterX);
                        consecutiveKickableFrames = 0;
                        consecutiveSonarWallReadings = 0;
                        sonarWallSinceMs = 0L;
                        ledWalkSet = false;
                        performBalancedKick(useLeft, "life_auto");
                        if (!roamingEnabled || shutdownRequested || isFallRecoveryBusy()) continue;
                        thinkingPhase = "DELIGHTED";
                        publishAutonomyUpdate();
                        executeLifeStages(AutonomousLifeChoreographer.buildDelightBounceStages(itemPan), true, true);
                        thinkingPhase = "AUTONOMOUS_LIFE";
                        walkStartedAtMs = 0L;
                        continue;
                    }

                    case AVOID_WALL: {
                        avoidanceTurns++;
                        if (now - lastWallAt <= CORNER_WINDOW_MS) {
                            consecutiveWallHits++;
                        } else {
                            consecutiveWallHits = 1;
                        }
                        lastWallAt = now;
                        consecutiveVisualWallFrames = 0;
                        consecutiveSonarWallReadings = 0;
                        sonarWallSinceMs = 0L;
                        ledWalkSet = false;

                        boolean bigTurn = consecutiveWallHits >= 2;

                        try { walkCenter.setGazeOffset(0.0, 0.0); } catch (Throwable ignored) {}
                        try { walkCenter.release(); } catch (Throwable ignored) {}
                        try { ledCenter.setHeadEyeLedLong(5, 8); } catch (Throwable ignored) {}
                        if (!waitForWalkStop(2600L)) break;
                        if (isFallRecoveryBusy()) continue;

                        String wallSource;
                        if (sonarWall && visualWall) {
                            wallSource = "Sonar (" + sonarCm + " cm) + Camera wall";
                        } else if (sonarWall) {
                            wallSource = "Sonar wall at " + sonarCm + " cm";
                        } else if (pirWall && visualWall) {
                            wallSource = "PIR + Camera wall";
                        } else if (pirWall) {
                            wallSource = "PIR obstacle ahead";
                        } else {
                            wallSource = "Camera wall ahead (" + Math.round(wallConfidence * 100f) + "%)";
                        }

                        // Step 1: ALWAYS back up FIRST (~5s on Fast walk, ~10s on Slow walk, >=7s emergency at <=30 cm)
                        long backupMs = resolveBackupDurationMs();
                        if (sonarEmergency) {
                            backupMs = Math.max(EMERGENCY_BACKUP_MIN_MS, backupMs);
                        }
                        thinkingPhase = "BACKING_UP";
                        String backMsg;
                        if (sonarEmergency) {
                            backMsg = "Emergency obstacle at " + sonarCm + " cm — backing up immediately for "
                                    + (backupMs / 1000L) + "s!";
                        } else if (bigTurn) {
                            backMsg = "Corner detected (" + wallSource + ") — backing up for " + (backupMs / 1000L) + "s before turning.";
                        } else {
                            backMsg = "Obstacle ahead (" + wallSource + ") — backing up for " + (backupMs / 1000L) + "s before turning.";
                        }
                        recordThought("BACKING_UP", "avoid", backMsg);
                        publishAutonomyUpdate();
                        if (!walkTimedStep(true, 1.0f, backupMs)) break;
                        if (isFallRecoveryBusy()) continue;

                        // Step 2: ONLY AFTER backup completes cleanly, glance left/right and turn!
                        thinkingPhase = "AVOIDING_WALL";
                        moveHeadSmooth(150, 118, 420);
                        if (!sleepInterruptibly(460)) break;
                        int leftSonar = useSonar ? sonarCenter.getSonarDistanceCm() : -1;
                        moveHeadSmooth(90, 118, 460);
                        if (!sleepInterruptibly(500)) break;
                        int rightSonar = useSonar ? sonarCenter.getSonarDistanceCm() : -1;
                        moveHeadSmooth(WalkFollower.PAN_HOME, WalkFollower.TILT_HOME + 2, 360);
                        if (!sleepInterruptibly(380)) break;
                        if (isFallRecoveryBusy()) continue;

                        boolean goLeft;
                        if (useSonar && leftSonar > 0 && rightSonar > 0 && Math.abs(leftSonar - rightSonar) >= 10) {
                            goLeft = leftSonar > rightSonar;
                        } else {
                            goLeft = turnLeftNext;
                            turnLeftNext = !turnLeftNext;
                        }

                        String dirWord = goLeft ? "left" : "right";
                        String lrNote = useSonar
                                ? (" (L:" + (leftSonar > 0 ? leftSonar + "cm" : "clear")
                                + " / R:" + (rightSonar > 0 ? rightSonar + "cm" : "clear") + ")")
                                : "";
                        recordThought("AVOIDING_WALL", "avoid",
                                wallSource + " — finished backing up, now turning " + (bigTurn ? "wide " : "") + dirWord + lrNote + ".");

                        String turnAct = goLeft ? WalkFollower.DEFAULT_WALK_LEFT_BIG : WalkFollower.DEFAULT_WALK_RIGHT_BIG;
                        String fallbackTurnAct = goLeft ? WalkFollower.DEFAULT_WALK_LEFT : WalkFollower.DEFAULT_WALK_RIGHT;
                        long turnEpoch = externalMotionEpoch.get();
                        if (!playFullTurnAction(turnAct, fallbackTurnAct, 9_000L, turnEpoch, true)) {
                            if (shutdownRequested || !roamingEnabled) break;
                            continue;
                        }

                        lastBackupTurnAtMs = System.currentTimeMillis();
                        thinkingPhase = "AUTONOMOUS_LIFE";
                        walkStartedAtMs = 0L;
                        walkBurstStartedAtMs = 0L;
                        continue;
                    }

                    case RANDOM_BACKUP_TURN: {
                        // Only allowed when no wall is detected — natural exploratory direction change!
                        if (in.wallBlocked) continue;
                        ledWalkSet = false;
                        try { walkCenter.setGazeOffset(0.0, 0.0); } catch (Throwable ignored) {}
                        try { walkCenter.release(); } catch (Throwable ignored) {}
                        try { ledCenter.setHeadEyeLedLong(6, 7); } catch (Throwable ignored) {}
                        if (!waitForWalkStop(2600L)) break;
                        if (isFallRecoveryBusy()) continue;

                        // Step 1: Back up FIRST (~5s on Fast walk, ~10s on Slow walk)
                        long backupMs = resolveBackupDurationMs();
                        thinkingPhase = "BACKING_UP";
                        recordThought("BACKING_UP", "action",
                                "Open space ahead — stepping back for " + (backupMs / 1000L) + "s before picking a fresh direction to explore.");
                        publishAutonomyUpdate();
                        if (!walkTimedStep(true, 1.0f, backupMs)) break;
                        if (isFallRecoveryBusy()) continue;

                        // Step 2: ONLY AFTER backup completes, turn in a random direction!
                        boolean goLeft = random.nextBoolean();
                        turnLeftNext = !goLeft;
                        String dirWord = goLeft ? "left" : "right";
                        thinkingPhase = "TURNING_RANDOM";
                        moveHeadSmooth(goLeft ? 148 : 92, 118, 380);
                        if (!sleepInterruptibly(420)) break;
                        moveHeadSmooth(WalkFollower.PAN_HOME, WalkFollower.TILT_HOME + 2, 340);
                        if (!sleepInterruptibly(360)) break;
                        if (isFallRecoveryBusy()) continue;

                        recordThought("TURNING_RANDOM", "action",
                                "Backed up smoothly — turning " + dirWord + " to explore a new part of the room.");
                        publishAutonomyUpdate();

                        String turnAct = goLeft ? WalkFollower.DEFAULT_WALK_LEFT_BIG : WalkFollower.DEFAULT_WALK_RIGHT_BIG;
                        String fallbackTurnAct = goLeft ? WalkFollower.DEFAULT_WALK_LEFT : WalkFollower.DEFAULT_WALK_RIGHT;
                        long turnEpoch = externalMotionEpoch.get();
                        if (!playFullTurnAction(turnAct, fallbackTurnAct, 9_000L, turnEpoch, true)) {
                            if (shutdownRequested || !roamingEnabled) break;
                            continue;
                        }

                        lastBackupTurnAtMs = System.currentTimeMillis();
                        thinkingPhase = "AUTONOMOUS_LIFE";
                        walkStartedAtMs = 0L;
                        walkBurstStartedAtMs = 0L;
                        continue;
                    }

                    case SEARCH_ROOM_SCAN: {
                        ledWalkSet = false;
                        lastRoomScanAtMs = now;
                        try { walkCenter.setGazeOffset(0.0, 0.0); } catch (Throwable ignored) {}
                        try { walkCenter.release(); } catch (Throwable ignored) {}
                        if (!waitForWalkStop(2600L)) break;
                        if (isFallRecoveryBusy()) continue;

                        thinkingPhase = "SEARCHING_ROOM";
                        try { ledCenter.setHeadEyeLedLong(6, 7); } catch (Throwable ignored) {}
                        recordThought("SEARCHING_ROOM", "vision",
                                "Pausing to look around smoothly — searching for familiar people and recognizable objects...");
                        publishAutonomyUpdate();

                        int[][] wps = AutonomousLifeChoreographer.buildCuriousScanWaypoints(scanStartLeft);
                        scanStartLeft = !scanStartLeft;
                        boolean faceFoundDuringScan = false;
                        for (int wi = 0; wi < wps.length && roamingEnabled && !shutdownRequested && !isFallRecoveryBusy(); wi++) {
                            moveHeadSmooth(wps[wi][0], wps[wi][1], wps[wi][2]);
                            if (!sleepInterruptibly(wps[wi][3])) break;
                            // Immediately lock on if a face appears during our room scan!
                            if (consecutiveFaceFrames >= 2 && (System.currentTimeMillis() - lastFaceDetectedAtMs) <= 1_000L) {
                                faceFoundDuringScan = true;
                                lastFaceEngageAtMs = 0L; // let next loop tick engage & greet immediately!
                                break;
                            }
                            // Run AI scene & object recognition on the curious high/wide gaze fixations!
                            if (wi == 1 || wi == 3) {
                                byte[] scanJpeg = captureBestEffortJpeg();
                                if (scanJpeg != null) {
                                    inspectSceneWithPerception(scanJpeg, "autonomous_life_scan", wi == 1, false);
                                }
                            }
                        }
                        if (!faceFoundDuringScan) {
                            moveHeadSmooth(WalkFollower.PAN_HOME, WalkFollower.TILT_HOME, 380);
                            sleepInterruptibly(400);
                        }
                        walkStartedAtMs = 0L;
                        walkBurstStartedAtMs = 0L;
                        thinkingPhase = "AUTONOMOUS_LIFE";
                        publishAutonomyUpdate();
                        continue;
                    }

                    case STRETCH: {
                        ledWalkSet = false;
                        lastStretchAtMs = now;
                        try { walkCenter.setGazeOffset(0.0, 0.0); } catch (Throwable ignored) {}
                        try { walkCenter.release(); } catch (Throwable ignored) {}
                        if (!waitForWalkStop(2600L)) break;
                        if (isFallRecoveryBusy()) continue;

                        thinkingPhase = "STRETCHING";
                        lifePosture = "stretching";
                        try { ledCenter.setHeadEyeLedLong(2, 7); } catch (Throwable ignored) {}
                        recordThought("STRETCHING", "action",
                                "Ahhh — taking a smooth human stretch before continuing my exploration!");
                        publishAutonomyUpdate();
                        executeLifeStages(AutonomousLifeChoreographer.buildStretchStages(), true, true);
                        lifePosture = "standing";
                        walkStartedAtMs = 0L;
                        walkBurstStartedAtMs = 0L;
                        thinkingPhase = "AUTONOMOUS_LIFE";
                        publishAutonomyUpdate();
                        continue;
                    }

                    case PONDER: {
                        ledWalkSet = false;
                        lastPonderAtMs = now;
                        try { walkCenter.setGazeOffset(0.0, 0.0); } catch (Throwable ignored) {}
                        try { walkCenter.release(); } catch (Throwable ignored) {}
                        if (!waitForWalkStop(2600L)) break;
                        if (isFallRecoveryBusy()) continue;

                        thinkingPhase = "PONDERING";
                        lifePosture = "pondering";
                        String mem = pickMemorySnippet();
                        String thinkLine = mem != null
                                ? ("Pausing to ponder... still thinking about: " + mem)
                                : "Pausing thoughtfully to take in the room around me...";
                        recordThought("PONDERING", "thinking", thinkLine);
                        try { ledCenter.setHeadEyeLedLong(6, 6); } catch (Throwable ignored) {}
                        publishAutonomyUpdate();
                        executeLifeStages(AutonomousLifeChoreographer.buildPonderStages(ponderLeft), true, true);
                        ponderLeft = !ponderLeft;
                        lifePosture = "standing";
                        walkStartedAtMs = 0L;
                        walkBurstStartedAtMs = 0L;
                        thinkingPhase = "AUTONOMOUS_LIFE";
                        publishAutonomyUpdate();
                        continue;
                    }

                    case PERFORM_LIVELY_ACT: {
                        ledWalkSet = false;
                        lastLivelyActAtMs = now;
                        try { walkCenter.setGazeOffset(0.0, 0.0); } catch (Throwable ignored) {}
                        try { walkCenter.release(); } catch (Throwable ignored) {}
                        if (!waitForWalkStop(2600L)) break;
                        if (isFallRecoveryBusy()) continue;

                        AutonomousLifeRepertoire.LivelyAct act = livelyBag.next();
                        thinkingPhase = act.phaseCode;
                        lifePosture = "performing";
                        if (!act.isMusicalRainbowAct()) {
                            try { ledCenter.setHeadEyeLedLong(act.ledColor, act.ledBrightness); } catch (Throwable ignored) {}
                        }
                        recordThought(act.phaseCode, "action", act.thoughtText);
                        publishAutonomyUpdate();
                        notifyChanged();

                        boolean guardBow = (act == AutonomousLifeRepertoire.LivelyAct.DRAMATIC_BOW
                                || act == AutonomousLifeRepertoire.LivelyAct.CURIOUS_EAVESDROP
                                || act == AutonomousLifeRepertoire.LivelyAct.KARATE_KATA
                                || act == AutonomousLifeRepertoire.LivelyAct.BALLET_GRACE
                                || act == AutonomousLifeRepertoire.LivelyAct.DEEP_BREATH_ZEN
                                || act == AutonomousLifeRepertoire.LivelyAct.ROYAL_SALUTE
                                || act == AutonomousLifeRepertoire.LivelyAct.FENCING_DUEL
                                || act == AutonomousLifeRepertoire.LivelyAct.MAGICIAN_TRICK
                                || act == AutonomousLifeRepertoire.LivelyAct.GOALIE_SAVES
                                || act == AutonomousLifeRepertoire.LivelyAct.NINJA_STEALTH
                                || act == AutonomousLifeRepertoire.LivelyAct.T_REX_ROAR
                                || act == AutonomousLifeRepertoire.LivelyAct.WEIGHTLIFT_PR
                                || act == AutonomousLifeRepertoire.LivelyAct.CHEF_FLIP_SHOW
                                || act == AutonomousLifeRepertoire.LivelyAct.ZOMBIE_SHUFFLE
                                || act == AutonomousLifeRepertoire.LivelyAct.STATUE_FREEZE);
                        AutonomousLifeChoreographer.Stage[] actStages = AutonomousLifeRepertoire.buildStages(act);
                        int actDurMs = AutonomousLifeRepertoire.totalDurationMs(actStages);
                        if (guardBow) setFallPostureGuard(true);
                        try {
                            if (act.hasSound()) {
                                actAudioPlayer.startAsync(act, actDurMs, ledCenter);
                            }
                            executeLifeStages(actStages, true, true);
                        } finally {
                            actAudioPlayer.stop();
                            if (guardBow) setFallPostureGuard(false);
                        }
                        lifePosture = "standing";
                        lastLivelyActAtMs = System.currentTimeMillis();
                        walkStartedAtMs = 0L;
                        walkBurstStartedAtMs = 0L;
                        thinkingPhase = "AUTONOMOUS_LIFE";
                        publishAutonomyUpdate();
                        continue;
                    }

                    case FLOOR_SWEEP_FEET: {
                        ledWalkSet = false;
                        lastFloorSweepAtMs = now;
                        try { walkCenter.setGazeOffset(0.0, 0.0); } catch (Throwable ignored) {}
                        try { walkCenter.release(); } catch (Throwable ignored) {}
                        if (!waitForWalkStop(2600L)) break;
                        if (isFallRecoveryBusy()) continue;

                        performFloorFootSweep(true);
                        lastFloorSweepAtMs = System.currentTimeMillis();
                        walkStartedAtMs = 0L;
                        walkBurstStartedAtMs = 0L;
                        continue;
                    }

                    case WALK_EXPLORE:
                    default: {
                        // Continuous tall ankle-flick walking + smooth organic head glances!
                        if (!"AUTONOMOUS_LIFE".equals(thinkingPhase)) {
                            thinkingPhase = "AUTONOMOUS_LIFE";
                            lifePosture = "standing";
                            publishAutonomyUpdate();
                            notifyChanged();
                        }
                        if (!ledWalkSet) {
                            ledWalkSet = true;
                            try { ledCenter.setHeadEyeLedLong(4, 7); } catch (Throwable ignored) {}
                        }
                        explorationCycles++;
                        if (walkCenter != null && !walkCenter.isWalking(false)) {
                            if (!walkCenter.isWalking()) {
                                float walkSpd = walkCenter.baseSpeed();
                                if (walkCenter.holdLocal(Math.max(1.0f, walkSpd), false)) {
                                    walkStartedAtMs = System.currentTimeMillis();
                                    if (walkBurstStartedAtMs == 0L) {
                                        walkBurstStartedAtMs = walkStartedAtMs;
                                    }
                                }
                            }
                        }
                        // Organic curious head glances while walking (applied via gait gaze offset — zero servo fighting!)
                        if (walkCenter != null && walkCenter.isWalking(false)) {
                            double[] gaze = AutonomousLifeChoreographer.computeWalkingGazeOffset(now - loopStartMs);
                            try { walkCenter.setGazeOffset(gaze[0], gaze[1]); } catch (Throwable ignored) {}
                        }

                        if (now - lastTalkAt >= WALK_TALK_INTERVAL_MS) {
                            lastTalkAt = now;
                            String styleTag = (walkCenter != null && walkCenter.isFastStaticEffective())
                                    ? "Fast walk" : "Slow accel walk";
                            String remark = sonarCm > 0
                                    ? ("Exploring (" + styleTag + ") — looking around smoothly. Clearance: " + sonarCm + " cm.")
                                    : ("Exploring (" + styleTag + ") — glancing around for people and interesting objects.");
                            recordThought("AUTONOMOUS_LIFE", "action", remark);
                        }

                        if (!sleepInterruptibly(280)) break;
                        break;
                    }
                }
            }
        } finally {
            if (walkCenter != null) {
                try { walkCenter.setGazeOffset(0.0, 0.0); } catch (Throwable ignored) {}
                try { walkCenter.release(); } catch (Throwable ignored) {}
            }
            boolean canMove = !shutdownRequested
                    && !servosSlackened
                    && !DirectChestController.isGlobalSlackened()
                    && !MotionLock.isLocked()
                    && !MotionLock.refusesTx()
                    && !isFallRecoveryBusy();
            // If user paused Autonomous Life while robot was seated, smoothly rise back to upright BOOT_POSE!
            if (lifeSeated && canMove) {
                Thread.interrupted(); // clear interrupt flag briefly so graceful stand-up completes cleanly
                thinkingPhase = "STANDING_UP";
                setFallPostureGuard(true);
                executeLifeStages(
                        AutonomousLifeChoreographer.buildStandUpFromSitStages(
                                seatedSynth.currentPan(), seatedSynth.currentTilt()),
                        false, true);
            } else if (!roamingEnabled && !thinkingEnabled && canMove) {
                // Fairly quick smooth recovery back to stock BOOT_POSE when toggling off Autonomous Mode.
                Thread.interrupted();
                recoverQuicklyToBootPose();
            }
            setFallPostureGuard(false);
            lifeSeated = false;
            lifePosture = "standing";
            consciousnessEngine.setResting(false);
            if (!thinkingEnabled && !roamingEnabled) {
                thinkingPhase = "IDLE";
                if (livingIdleEnabled && canMove) {
                    livingIdle.resumeImmediatelyIfEnabled();
                }
            }
            publishAutonomyUpdate();
        }
    }

    /** Sends a fairly quick (500 ms) smooth move back to BOOT_POSE with safe head limits. */
    private void recoverQuicklyToBootPose() {
        if (shutdownRequested || servosSlackened || DirectChestController.isGlobalSlackened()
                || MotionLock.isLocked() || MotionLock.refusesTx()) {
            return;
        }
        try {
            if (walkCenter != null && walkCenter.isWalking()) {
                waitForWalkStop(400L);
            }
        } catch (Throwable ignored) {}
        if (shutdownRequested || servosSlackened || DirectChestController.isGlobalSlackened()
                || MotionLock.isLocked() || MotionLock.refusesTx() || ubxApi == null) {
            return;
        }
        try {
            int[] boot = IkPose.BOOT_POSE.clone();
            // Keep head pan/tilt inside safe Alpha2 limits.
            boot[18] = Math.max(100, Math.min(140, boot[18]));
            boot[19] = Math.max(108, Math.min(142, boot[19]));
            ubxApi.sendPose20(boot, 500);
            try { Thread.sleep(520L); } catch (InterruptedException ignored) {}
        } catch (Throwable ignored) {}
    }

    /** Waits cleanly for an active walk session to finish its phase-aligned stop before starting a turn/kick. */
    private boolean waitForWalkStop(long maxWaitMs) {
        long deadline = System.currentTimeMillis() + maxWaitMs;
        while (walkCenter != null && walkCenter.isWalking() && System.currentTimeMillis() < deadline) {
            if (!sleepInterruptibly(100)) return false;
        }
        return sleepInterruptibly(180);
    }

    /**
     * Plays a full turning {@code .ubx} animation to completion without cutting it off early with
     * {@code stopActionWithRecovery()} (which previously aborted turns mid-motion and played the
     * crouch-and-stand recovery action instead).
     *
     * @return {@code true} if the turn completed normally and the loop may continue;
     *         {@code false} if interrupted, preempted by external motion, or fall-recovering.
     */
    private boolean playFullTurnAction(String preferredTurnAct, String fallbackTurnAct,
            long maxWaitMs, long turnEpoch, boolean requireRoaming) {
        if (actionDirect == null || shutdownRequested || isFallRecoveryBusy()) return false;
        if (requireRoaming && !roamingEnabled) return false;
        if (walkCenter != null && walkCenter.isWalking()) {
            try { walkCenter.release(); } catch (Throwable ignored) {}
            long walkDeadline = System.currentTimeMillis() + 1_200L;
            while (walkCenter.isWalking() && System.currentTimeMillis() < walkDeadline) {
                if (!sleepInterruptibly(80)) return false;
            }
        }
        String chosen = preferredTurnAct;
        UbxErrorCode.API_ERROR_CODE code = UbxErrorCode.API_ERROR_CODE.API_ERROR_FAILED;
        try {
            code = actionDirect.playActionDirect(chosen);
        } catch (Throwable t) {
            Log.w(TAG, "playFullTurnAction failed for " + chosen + ": " + t.getMessage());
        }
        if (code != UbxErrorCode.API_ERROR_CODE.API_ERROR_SUCCEED
                && fallbackTurnAct != null && !fallbackTurnAct.equals(chosen)) {
            Log.w(TAG, "playFullTurnAction: " + chosen + " failed (" + code + "), falling back to " + fallbackTurnAct);
            chosen = fallbackTurnAct;
            try {
                code = actionDirect.playActionDirect(chosen);
            } catch (Throwable t) {
                Log.w(TAG, "playFullTurnAction fallback failed for " + chosen + ": " + t.getMessage());
            }
        }
        if (code != UbxErrorCode.API_ERROR_CODE.API_ERROR_SUCCEED) {
            Log.w(TAG, "playFullTurnAction could not start turn animation: " + chosen);
            return false;
        }
        // Give UbxPlayer a brief window to enter playing state (and wait out any idle settle gap)
        if (!sleepInterruptibly(260)) return false;
        long deadline = System.currentTimeMillis() + Math.max(1_500L, maxWaitMs);
        while (System.currentTimeMillis() < deadline) {
            if (shutdownRequested || isFallRecoveryBusy() || externalMotionEpoch.get() != turnEpoch) {
                return false;
            }
            if (requireRoaming && !roamingEnabled) {
                try { actionDirect.stopIfPlayingWithoutRecovery(600L); } catch (Throwable ignored) {}
                return false;
            }
            if (!actionDirect.isPlaying()) {
                break;
            }
            if (!sleepInterruptibly(80)) return false;
        }
        if (actionDirect.isPlaying()) {
            Log.w(TAG, "playFullTurnAction timed out after " + maxWaitMs + "ms for " + chosen + ", stopping without recovery");
            try { actionDirect.stopIfPlayingWithoutRecovery(600L); } catch (Throwable ignored) {}
        }
        return sleepInterruptibly(320);
    }

    /** Reads live head pan servo (#19) from UbxApi (fallback PAN_HOME = 120). */
    private int currentHeadPanServo() {
        try {
            if (ubxApi != null) {
                int[] cur = ubxApi.currentPose20();
                if (cur != null && cur.length >= 19 && cur[18] >= 60 && cur[18] <= 180) {
                    return cur[18];
                }
            }
        } catch (Throwable ignored) {}
        return WalkFollower.PAN_HOME;
    }

    /** Updates floor-item perception fields and head-pan-compensated leg alignment state. */
    private void updateKickableItemLegState(boolean detected, float conf, float cx, float cy, int sonarCm) {
        kickableItemDetected = detected;
        kickableConfidence = conf;
        kickableCenterX = cx;
        kickableCenterY = cy;
        ForwardKickPlanner.ItemLegEstimate est = ForwardKickPlanner.detectItemLeg(
                detected, cx, cy, currentHeadPanServo(), sonarCm);
        kickableItemLeg = est.legZone;
        kickableRecommendedLeg = est.recommendedLeg;
        kickableBearingDeg = est.bearingDeg;
        kickableLateralCm = est.lateralCm;
    }

    /**
     * Executes a hardware-balanced STRAIGHT-FORWARD single-leg kick using {@link ForwardKickPlanner}
     * (verified 3D URDF FK across all 10 stages + 10× interpolated sub-frames):
     * settles to flat crouch -> shifts COM squarely over stance sole in double support ->
     * winds kicking leg back -> drives knee &amp; foot straight FORWARD (+102 mm reach, zero sideways
     * roll) -> retracts above floor -> plants flat -> re-centers -> returns cleanly to BOOT_POSE.
     */
    private void performBalancedKick(boolean useLeft, String source) {
        if (shutdownRequested || MotionLock.isLocked() || !kickInProgress.compareAndSet(false, true)) {
            return;
        }
        String prevPhase = thinkingPhase;
        try {
            lastKickAtMs = System.currentTimeMillis();
            markInteresting();
            livingIdle.notifyExternalMotionYield();

            // 1) Stop walking cleanly and let legs finish phase-aligned landing before balancing on one foot
            boolean wasWalking = walkCenter != null && walkCenter.isWalking();
            try { walkCenter.release(); } catch (Throwable ignored) {}
            if (wasWalking && !sleepInterruptibly(1400)) return;

            thinkingPhase = "KICKING";
            String sideWord = useLeft ? "left" : "right";
            int confPct = Math.round(kickableConfidence * 100f);
            String legNote = (!"none".equals(kickableItemLeg) && !kickableItemLeg.isEmpty())
                    ? (" (item in front of " + kickableItemLeg + " leg)") : "";
            recordThought("KICKING", "action",
                    "manual".equals(source)
                            ? ("Executing forward " + sideWord + "-leg kick" + legNote + "!")
                            : ("Detected floor item (" + confPct + "%" + legNote + ") — kicking forward with " + sideWord + " leg!"));
            try { ledCenter.setHeadEyeLedLong(3, 8); } catch (Throwable ignored) {}
            publishAutonomyUpdate();

            int curPan = currentHeadPanServo();
            int curTilt = currentHeadTiltDeg;
            ForwardKickPlanner.KickStage[] stages = ForwardKickPlanner.buildKickSequence(useLeft, curPan, curTilt);

            // 2) Execute each verified straight-forward kick stage smoothly
            for (int i = 0; i < stages.length && !shutdownRequested; i++) {
                if (MotionLock.isLocked()) return;
                ForwardKickPlanner.KickStage st = stages[i];
                if (ubxApi != null) {
                    ubxApi.sendPose20(st.pose, st.moveMs);
                }
                if (!sleepInterruptibly(st.pauseMs)) return;
            }
            kickCount++;
            recordThought("KICKING", "action",
                    "Forward " + sideWord + "-leg kick complete (#" + kickCount + ") — steady on both feet.");
        } finally {
            kickInProgress.set(false);
            if (!roamingEnabled && !thinkingEnabled) {
                thinkingPhase = "IDLE";
            } else {
                thinkingPhase = prevPhase;
            }
            publishAutonomyUpdate();
            notifyChanged();
        }
    }

    private String buildThinkingReflection(int sonarCm) {
        String mem = pickMemorySnippet();
        if (mem != null && random.nextInt(100) < 70) {
            return "Inspecting the room carefully. Earlier I noticed: " + mem;
        }
        if (kickableItemDetected) {
            return "Spotted a medium-sized item on the floor ahead (" + Math.round(kickableConfidence * 100f) + "%).";
        }
        if (sonarCm > 0) {
            return "Studying my surroundings in place. Nearest surface ahead is " + sonarCm + " cm away.";
        }
        return "Scanning the room thoughtfully — observing objects, lighting, and anyone nearby.";
    }

    private long resolveBackupDurationMs() {
        if (walkCenter == null) return BACKUP_DURATION_FAST_MS;
        if (WalkCenter.WALK_MODE_SLOW.equals(walkCenter.getWalkMode())) {
            return BACKUP_DURATION_SLOW_MS;
        }
        return walkCenter.isFastStaticEffective() ? BACKUP_DURATION_FAST_MS : BACKUP_DURATION_SLOW_MS;
    }

    private boolean walkTimedStep(boolean back, float speed, long durationMs) {
        if (walkCenter != null) {
            try { walkCenter.holdLocal(speed, back); } catch (Throwable ignored) {}
        }
        long deadline = System.currentTimeMillis() + durationMs;
        while ((roamingEnabled || thinkingEnabled) && !shutdownRequested && System.currentTimeMillis() < deadline) {
            if (!sleepInterruptibly(220)) {
                try { walkCenter.release(); } catch (Throwable ignored) {}
                return false;
            }
        }
        try { walkCenter.release(); } catch (Throwable ignored) {}
        return waitForWalkStop(2600L);
    }

    private void moveHeadSmooth(int pan, int tilt, int timeMs) {
        if (actionDirect != null && actionDirect.isPlaying()) return;
        int clampedPan = Math.max(WalkFollower.PAN_MIN, Math.min(WalkFollower.PAN_MAX, pan));
        int clampedTilt = Math.max(WalkFollower.TILT_MIN, Math.min(WalkFollower.TILT_MAX, tilt));
        currentHeadPanDeg = clampedPan;
        currentHeadTiltDeg = clampedTilt;
        headTiltedUp = clampedTilt <= (WalkFollower.TILT_HOME - 8);
        try {
            ubxApi.servoSendOneCode(WalkFollower.PAN_ID, clampedPan, timeMs);
            ubxApi.servoSendOneCode(WalkFollower.TILT_ID, clampedTilt, timeMs);
        } catch (Throwable ignored) {}
    }

    private int computePanForCenterX(float centerX) {
        float dx = (centerX - 0.5f) * 2f;
        int offset = Math.round(dx * 18f);
        return Math.max(92, Math.min(148, WalkFollower.PAN_HOME + offset));
    }

    /**
     * Triggered in Thinking Mode when camera sees a person's legs:
     * pauses walking (so gait frames don't pull head down), tilts head UP to TILT_MIN (105),
     * scans upward for the person's face, recognizes them, and tells Xiaozhi to greet them.
     */
    private void performLegLookUpAndGreet() {
        long now = System.currentTimeMillis();
        markInteresting();
        lastLegLookUpAtMs = now;
        legsLookUpsCount++;
        thinkingPhase = "LOOKING_UP";
        int targetPan = computePanForCenterX(legsCenterX);
        recordThought("LOOKING_UP", "face",
                "Detected person's legs — pausing walk and tilting head UP (" + TILT_LOOK_UP_DEG + "°) to see their face!");
        try { walkCenter.release(); } catch (Throwable ignored) {}
        try { ledCenter.setHeadEyeLedLong(2, 7); } catch (Throwable ignored) {}
        if (!sleepInterruptibly(450)) return;

        moveHeadSmooth(targetPan, TILT_LOOK_UP_DEG, 360);
        headLookUpUntilMs = System.currentTimeMillis() + LEG_LOOKUP_HOLD_MS;
        publishAutonomyUpdate();
        if (!sleepInterruptibly(620)) return;

        // Scan up to 3 quick frames while looking up to lock onto the person's face
        byte[] bestJpeg = null;
        boolean sawFace = false;
        for (int attempt = 0; attempt < 3 && thinkingEnabled && !shutdownRequested; attempt++) {
            byte[] frame = captureBestEffortJpeg();
            if (frame != null) {
                bestJpeg = frame;
                int f = detectPassiveFacesAndBox(frame);
                if (f > 0) {
                    sawFace = true;
                    lastDetectedFaces = f;
                    lastFaceDetectedAtMs = System.currentTimeMillis();
                    break;
                }
            }
            if (!sleepInterruptibly(450)) return;
        }

        if (bestJpeg != null && thinkingEnabled && !shutdownRequested) {
            if (sawFace) {
                thinkingPhase = "GREETING_HUMAN";
                try { actionDirect.playActionDirect(WAVE_RIGHT_ACTION_ID); } catch (Throwable ignored) {}
            }
            identifyAndGreetPerson(bestJpeg, "leg_lookup", true, false);
            sleepInterruptibly(1400);
        }
        moveHeadSmooth(WalkFollower.PAN_HOME, WalkFollower.TILT_HOME, 380);
        headLookUpUntilMs = 0L;
        publishAutonomyUpdate();
        notifyChanged();
    }

    private String buildLiveReflection(int sonarCm) {
        String mem = pickMemorySnippet();
        if (mem != null && random.nextInt(100) < 65) {
            if (sonarCm > 0) {
                return "Still exploring—path is clear for " + sonarCm + " centimeters. Earlier I noticed " + mem;
            }
            return "Thinking about what I saw earlier: " + mem;
        }
        if (sonarCm > 0 && random.nextBoolean()) {
            String gaitDesc = isImprovedWalkActive() ? "with my improved balance walk" : "steadily";
            return "Walking " + gaitDesc + ". Front clearance reads " + sonarCm + " centimeters.";
        }
        return CURIOUS_THOUGHTS[random.nextInt(CURIOUS_THOUGHTS.length)];
    }

    private void performSocialGreeting() {
        markInteresting();
        thinkingPhase = "GREETING_HUMAN";
        recordThought("GREETING_HUMAN", "face", "Person spotted ahead — stopping to look up, recognize & tell Xiaozhi to greet!");
        try { walkCenter.release(); } catch (Throwable ignored) {}
        try { ledCenter.setHeadEyeLedLong(2, 8); } catch (Throwable ignored) {}
        if (!sleepInterruptibly(520)) return;

        // Slight upward tilt so the standing person's full face is framed clearly
        moveHeadSmooth(WalkFollower.PAN_HOME, Math.min(WalkFollower.TILT_HOME, 110), 320);
        if (!sleepInterruptibly(360)) return;

        try { actionDirect.playActionDirect(WAVE_RIGHT_ACTION_ID); } catch (Throwable ignored) {}
        byte[] jpeg = captureBestEffortJpeg();
        if (jpeg != null && thinkingEnabled && !shutdownRequested) {
            identifyAndGreetPerson(jpeg, "thinking_social", true, false);
        } else {
            xiaozhiBridge.notifyPersonSeenAndGreet(
                    getActiveRecognizedPersonName(System.currentTimeMillis()), "", "Hello there! Nice to see you!");
        }
        sleepInterruptibly(1800);
        moveHeadSmooth(WalkFollower.PAN_HOME, WalkFollower.TILT_HOME, 340);
    }

    /**
     * Recognizes a person in the photo using both on-device face-signature matching against
     * KnownPeopleStore AND Xiaozhi AI Vision with the full known-people roster, then directly
     * tells Xiaozhi who it sees and asks Xiaozhi to greet them.
     *
     * <p>If AI reports [LEGS] (lower body visible instead of face), automatically tilts head
     * UP and takes a follow-up upward frame to catch the person's face.
     */
    private void identifyAndGreetPerson(byte[] jpeg, String sourceTag, boolean triggerGreet, boolean forceGreet) {
        if (jpeg == null || jpeg.length == 0) return;

        // 0) Always detect faces on THIS frame into an immutable FaceBox (no shared mutable race!)
        CameraPerception.FaceBox faceBox = detectBestFace(jpeg, FACE_RECOG_MIN_CONFIDENCE);
        int facesInFrame = faceBox != null ? 1 : 0;
        boolean tiltedForManualScan = false;
        if ("manual_face".equals(sourceTag) && faceBox == null
                && !headTiltedUp && !servosSlackened && !isRobotBusyWithMotion()) {
            // Alpha2 is 43 cm tall — tilt head UP to check for a standing human's face!
            tiltedForManualScan = true;
            moveHeadSmooth(WalkFollower.PAN_HOME, TILT_LOOK_UP_DEG, 320);
            if (sleepInterruptibly(560)) {
                byte[] upJpeg = captureBestEffortJpeg();
                if (upJpeg != null && upJpeg.length > 0) {
                    CameraPerception.FaceBox upBox = detectBestFace(upJpeg, FACE_RECOG_MIN_CONFIDENCE);
                    if (upBox != null) {
                        jpeg = upJpeg;
                        faceBox = upBox;
                        facesInFrame = 1;
                    }
                }
            }
        }
        if (faceBox != null) {
            lastDetectedFaces = facesInFrame;
            lastFaceDetectedAtMs = System.currentTimeMillis();
            lastFaceBoxX = faceBox.fx;
            lastFaceBoxY = faceBox.fy;
            lastFaceBoxW = faceBox.fw;
            lastFaceBoxH = faceBox.fh;
            detectedScene = "person";
            markInteresting();
        }

        // Update thumbnail locally (cropped to face when detected) so preview works offline
        String localThumbB64 = buildFaceThumbnailB64(jpeg, faceBox, 200, 68);
        if (!localThumbB64.isEmpty()) {
            lastFaceThumbB64 = localThumbB64;
        }

        // 1) Strict eye-aligned V3 on-device signature match against KnownPeopleStore
        KnownPeopleStore.MatchResult localMatch = null;
        if (faceBox != null && faceBox.eyesDist >= FACE_RECOG_MIN_EYES_DIST) {
            localMatch = evaluateLocalMatch(jpeg, faceBox);
        }
        String localCandidate = (localMatch != null && localMatch.accepted)
                ? localMatch.profile.name : "";
        int localMatchPct = localMatch != null ? Math.round(localMatch.score * 100f) : 0;

        // 2) Build roster-aware AI Vision prompt WITHOUT leaking localCandidate
        //    (avoids anchoring/biasing Vision AI toward a wrong local guess).
        String roster = knownPeopleStore.formatRosterForPrompt();
        StringBuilder q = new StringBuilder();
        q.append("Look carefully at the camera image from Alpha2 robot. ");
        if (!roster.isEmpty()) {
            q.append("Known people you can recognize: ").append(roster).append(". ");
        }
        q.append("Identify who this person is (use their exact known name ONLY if clearly matching, otherwise say Unknown), ");
        q.append("or note if you only see a person's legs/lower body, a wall, or objects. ");
        q.append("Respond in 1 short friendly sentence, then append tags: ")
                .append("[PERSON:<ExactNameOrUnknown>] if a person is visible, ")
                .append("[LEGS] if only legs/pants/lower body are visible, ")
                .append("[WALL] if facing a wall, [OBJECT:<items>] for notable objects.");

        XiaozhiBridge.VisionAnalysisResult res =
                xiaozhiBridge.analyzePhotoWithAi(jpeg, q.toString(), sourceTag, false);
        faceScansSent.incrementAndGet();
        lastFaceRecogAtMs = res.timestampMs;
        if (localThumbB64.isEmpty() && res.thumbBase64 != null && !res.thumbBase64.isEmpty()) {
            lastFaceThumbB64 = res.thumbBase64;
        }

        String resolvedName = "";
        String cleanDesc = "";
        boolean aiSawLegs = false;
        boolean aiSawPerson = false;
        boolean aiExplicitlyUnknown = false;

        if (res.ok && !res.text.isEmpty()) {
            CameraPerception.AiSceneTags tags = CameraPerception.parseAiSceneTags(res.text);
            cleanDesc = tags.cleanText;
            aiSawLegs = tags.legsSeen;
            aiSawPerson = tags.personSeen;
            if (!tags.objects.isEmpty()) rememberDetectedObjects(tags.objects);
            if (tags.wallSeen) {
                wallDetected = true;
                detectedScene = "wall";
            }

            if (!tags.personName.isEmpty()) {
                if ("Unknown".equalsIgnoreCase(tags.personName)) {
                    aiExplicitlyUnknown = true;
                } else {
                    KnownPeopleStore.PersonProfile matched = knownPeopleStore.findByName(tags.personName);
                    if (matched != null) resolvedName = matched.name;
                }
            }
            if (resolvedName.isEmpty() && !aiExplicitlyUnknown) {
                KnownPeopleStore.PersonProfile mentioned = knownPeopleStore.findMentionedInText(cleanDesc);
                if (mentioned != null) resolvedName = mentioned.name;
            }
        }

        // Fall back to strict on-device V3 match ONLY if AI Vision didn't explicitly mark Unknown
        if (resolvedName.isEmpty() && !aiExplicitlyUnknown && !localCandidate.isEmpty()
                && (facesInFrame > 0 || aiSawPerson || "manual_face".equals(sourceTag))) {
            resolvedName = localCandidate;
            aiSawPerson = true;
        }

        // If AI Vision saw only legs (not face yet), tilt head UP and grab one follow-up frame!
        if (aiSawLegs && !aiSawPerson && facesInFrame == 0 && lookUpOnLegsEnabled && !headTiltedUp
                && !"leg_lookup_retry".equals(sourceTag)) {
            legsDetected = true;
            detectedScene = "legs";
            legsLookUpsCount++;
            recordThought(thinkingPhase, "face",
                    "AI Vision spotted a person's legs — moving head UP (" + TILT_LOOK_UP_DEG + "°) to look at their face!");
            moveHeadSmooth(WalkFollower.PAN_HOME, TILT_LOOK_UP_DEG, 340);
            headLookUpUntilMs = System.currentTimeMillis() + LEG_LOOKUP_HOLD_MS;
            if (sleepInterruptibly(650)) {
                byte[] upJpeg = captureBestEffortJpeg();
                if (upJpeg != null) {
                    identifyAndGreetPerson(upJpeg, "leg_lookup_retry", triggerGreet, forceGreet);
                    return;
                }
            }
        }

        if (!resolvedName.isEmpty()) {
            long seenNow = System.currentTimeMillis();
            lastRecognizedPersonName = resolvedName;
            lastRecognizedPersonAtMs = seenNow;
            lastPublishedRecognizedActive = true;
            pendingUnknownFaceHits = 0;
            knownPeopleStore.markSeen(resolvedName);
            detectedScene = "person";
            consciousnessEngine.onNovelObservation(seenNow, cleanDesc, resolvedName);
            String identityLine = cleanDesc.isEmpty()
                    ? ("Recognized " + resolvedName + " (local V" + (localMatch != null ? localMatch.matchVersion : 3)
                        + " · " + localMatchPct + "%)")
                    : (resolvedName + " — " + cleanDesc);
            lastFaceIdentity = identityLine;
            rememberObservation("Saw " + resolvedName);
            if (triggerGreet && canGreetNow(resolvedName, seenNow, forceGreet)) {
                boolean sentLive = xiaozhiBridge.notifyPersonSeenAndGreet(resolvedName, cleanDesc, cleanDesc);
                recordThought(thinkingPhase, "face", sentLive
                        ? ("Saw " + resolvedName + " -> notified Xiaozhi!")
                        : ("Recognized " + resolvedName + " (on-device)."));
            } else {
                recordThought(thinkingPhase, "face", "Recognized: " + identityLine);
            }
        } else if (aiSawPerson || facesInFrame > 0) {
            // Explicitly clear any stale previous identity when an unrecognized face is present!
            clearRecognizedPerson();
            String identityLine;
            if (!cleanDesc.isEmpty()) {
                identityLine = cleanDesc;
            } else if (localMatch != null && localMatch.ambiguous && !localMatch.runnerUpName.isEmpty()) {
                identityLine = "Uncertain match (" + localMatch.profile.name + " vs "
                        + localMatch.runnerUpName + " · " + localMatchPct + "%) — add another sample";
            } else {
                identityLine = "Unknown person detected — tap Remember to save name";
            }
            lastFaceIdentity = identityLine;
            detectedScene = "person";
            rememberObservation("Person: " + identityLine);
            if (triggerGreet && canGreetNow("__visitor__", System.currentTimeMillis(), forceGreet)) {
                boolean sentLive = xiaozhiBridge.notifyPersonSeenAndGreet("", cleanDesc, cleanDesc);
                recordThought(thinkingPhase, "face", sentLive
                        ? "Saw a person -> notified Xiaozhi!"
                        : ("Unknown person detected (" + Math.max(1, facesInFrame) + " face on-device)."));
            } else {
                recordThought(thinkingPhase, "face", "Face ID: " + identityLine);
            }
        } else {
            clearRecognizedPerson();
            if (!cleanDesc.isEmpty()) {
                lastFaceIdentity = cleanDesc;
                recordThought(thinkingPhase, "face", "Scan: " + cleanDesc);
            } else {
                lastFaceIdentity = knownPeopleStore.count() > 0
                        ? "No person in view (checked on-device)"
                        : "No face in view — face camera and tap Remember to enroll";
                recordThought(thinkingPhase, "face", lastFaceIdentity);
            }
        }

        if (tiltedForManualScan && !thinkingEnabled && !isFollowHumanEnabled()) {
            moveHeadSmooth(WalkFollower.PAN_HOME, WalkFollower.TILT_HOME, 360);
            headLookUpUntilMs = 0L;
        }

        publishFaceRecogEvent(res, lastFaceIdentity, !localThumbB64.isEmpty() ? localThumbB64 : res.thumbBase64);
        publishAutonomyUpdate();
        notifyChanged();
    }

    private void inspectSceneWithPerception(byte[] jpeg, String sourceTag, boolean speakNow, boolean executeNav) {
        int sonarCm = sonarCenter != null ? sonarCenter.getSonarDistanceCm() : -1;
        String memoryCtx = formatMemoryContext();
        String roster = knownPeopleStore.formatRosterForPrompt();
        StringBuilder q = new StringBuilder();
        q.append("You are Alpha2, an autonomous humanoid robot using your camera to understand the room. ");
        if (sonarCm > 0) {
            q.append("Front sonar reads ").append(sonarCm).append(" cm. ");
        }
        if (!roster.isEmpty()) {
            q.append("Known people: ").append(roster).append(". ");
        }
        if (!memoryCtx.isEmpty()) {
            q.append("Earlier in this room you saw: ").append(memoryCtx).append(". ");
        }
        q.append("Recognize people (by known name if matched), a person's legs, walls, furniture, or objects in front of you in 1-2 natural spoken sentences. ");
        q.append("At the very end, append scene tags from [PERSON:<NameOrUnknown>], [LEGS], [WALL], [OBJECT:<comma list>], [CLEAR]");
        if (executeNav) {
            q.append(" AND one navigation tag from [FORWARD], [TURN_LEFT], [TURN_RIGHT], [STEP_BACK], or [WAVE] "
                    + "(use [WAVE] if you see a person, [STEP_BACK] if blocked very closely, "
                    + "[TURN_LEFT]/[TURN_RIGHT] if a wall/edge blocks forward travel, otherwise [FORWARD]).");
        } else {
            q.append(".");
        }

        XiaozhiBridge.VisionAnalysisResult res =
                xiaozhiBridge.analyzePhotoWithAi(jpeg, q.toString(), sourceTag, false);
        itemsInspected++;
        if (res.ok && !res.text.isEmpty()) {
            CameraPerception.AiSceneTags tags = CameraPerception.parseAiSceneTags(res.text);
            String spoken = tags.cleanText;
            int newObjectsCount = !tags.objects.isEmpty() ? rememberDetectedObjects(tags.objects) : 0;
            if (tags.wallSeen) {
                wallDetected = true;
                detectedScene = "wall";
            } else if (tags.legsSeen) {
                legsDetected = true;
                detectedScene = "legs";
            } else if (tags.personSeen) {
                detectedScene = "person";
            } else if (!tags.objects.isEmpty()) {
                detectedScene = "objects";
            }

            // Check if a known or unknown person was recognized during room inspection!
            String recognized = "";
            if (!tags.personName.isEmpty() && !"Unknown".equalsIgnoreCase(tags.personName)) {
                KnownPeopleStore.PersonProfile matched = knownPeopleStore.findByName(tags.personName);
                recognized = matched != null ? matched.name : tags.personName;
            }
            if (recognized.isEmpty()) {
                KnownPeopleStore.PersonProfile mentioned = knownPeopleStore.findMentionedInText(spoken);
                if (mentioned != null) recognized = mentioned.name;
            }

            boolean novelObservation = rememberObservation(spoken);
            if (!recognized.isEmpty() || tags.personSeen || tags.legsSeen || newObjectsCount > 0) {
                markInteresting();
            } else if (novelObservation && !tags.wallSeen) {
                boringInspectStreak = Math.max(0, boringInspectStreak - 1);
            } else {
                boringInspectStreak++;
            }
            recordThought(thinkingPhase, "vision",
                    spoken + (tags.navIntent.isEmpty() ? "" : (" -> AI chose " + tags.navIntent)));

            if (!recognized.isEmpty() || tags.personSeen) {
                if (!recognized.isEmpty()) {
                    lastRecognizedPersonName = recognized;
                    lastRecognizedPersonAtMs = System.currentTimeMillis();
                    lastPublishedRecognizedActive = true;
                    knownPeopleStore.markSeen(recognized);
                    lastFaceIdentity = recognized + " — " + spoken;
                }
                if (canGreetNow(recognized, System.currentTimeMillis(), false)) {
                    xiaozhiBridge.notifyPersonSeenAndGreet(recognized, spoken, spoken);
                }
            } else if (tags.legsSeen && lookUpOnLegsEnabled) {
                // Camera saw a person's legs during inspection -> tilt head UP to see face!
                legsLookUpsCount++;
                recordThought("LOOKING_UP", "face",
                        "Camera recognized a person's legs — tilting head UP (" + TILT_LOOK_UP_DEG + "°) to look at their face!");
                moveHeadSmooth(WalkFollower.PAN_HOME, TILT_LOOK_UP_DEG, 350);
                headLookUpUntilMs = System.currentTimeMillis() + LEG_LOOKUP_HOLD_MS;
                if (sleepInterruptibly(650)) {
                    byte[] upJpeg = captureBestEffortJpeg();
                    if (upJpeg != null) {
                        identifyAndGreetPerson(upJpeg, "inspect_leg_lookup", true, false);
                    }
                }
            }

            if (executeNav) {
                executeAiIntent(tags.navIntent);
            }
        } else {
            boringInspectStreak++;
            String err = (res != null && !res.error.isEmpty()) ? res.error : "AI vision unavailable";
            recordThought(thinkingPhase, "warn", err);
        }
    }

    /**
     * Triggered automatically when your robot becomes bored after exploring quietly without seeing
     * people or discovering anything new: pauses walking, smoothly crouches down in 3 stages,
     * settles, and cuts torque / loosens ALL servos into a calm resting state.
     */
    private void performBoredCrouchAndSlacken() {
        if (servosSlackened || DirectChestController.isGlobalSlackened()
                || shutdownRequested || !crouchInProgress.compareAndSet(false, true)) {
            return;
        }
        try {
            try { walkCenter.release(); } catch (Throwable ignored) {}
            thinkingPhase = "BORED_RESTING";
            recordThought("BORED_RESTING", "action",
                    "Getting bored with nothing new around — crouching down smoothly and loosening all servos to rest.");
            try { ledCenter.setHeadEyeLedLong(1, 2); } catch (Throwable ignored) {}
            if (!sleepInterruptibly(560) || servosSlackened || DirectChestController.isGlobalSlackened()) return;

            // Smooth 3-stage crouch from current posture down to balanced IK squat pose
            int[] basePose = ubxApi != null ? ubxApi.currentPose20() : IkPose.BOOT_POSE;
            int[] stages = {35, 72, 100};
            int[] timesMs = {520, 540, 580};
            for (int i = 0; i < stages.length && !shutdownRequested && !servosSlackened
                    && !DirectChestController.isGlobalSlackened(); i++) {
                int[] pose = IkPose.compute("squat", stages[i], IkPose.BOOT_POSE, basePose);
                if (ubxApi != null) {
                    ubxApi.sendPose20(pose, timesMs[i]);
                }
                if (!sleepInterruptibly(timesMs[i] + 50L)) return;
            }
            if (servosSlackened || DirectChestController.isGlobalSlackened() || shutdownRequested) return;
            // Brief settle at full crouch before cutting servo power so weight rests cleanly
            if (!sleepInterruptibly(420) || servosSlackened || DirectChestController.isGlobalSlackened()) return;

            StringBuilder failed = new StringBuilder();
            livingIdle.notifyExternalMotionYield();
            servosSlackened = true;
            DirectChestController.setGlobalSlackened(true);
            int slackened = ubxApi != null ? ubxApi.slackenAllServos(failed) : 0;
            needStandUpOnWake = true;
            thinkingEnabled = false;
            roamingEnabled = false;
            DirectChestController.setForceCmd5(false);
            headTiltedUp = false;
            headLookUpUntilMs = 0L;
            thinkingPhase = "RESTING";
            consciousnessEngine.setResting(true);
            recordThought("RESTING", "action",
                    "Crouched down and loosened all servos (" + slackened + " servos resting). Press Power Back On to stand back up.");
            publishAutonomyUpdate();
            notifyChanged();
        } finally {
            crouchInProgress.set(false);
        }
    }

    private void performDetailedInspection(boolean initialScan) {
        thinkingPhase = "INSPECTING_ITEM";
        recordThought("INSPECTING_ITEM", "action",
                initialScan
                        ? "Inspecting the room in place — scanning for people, walls & objects..."
                        : "Running multi-angle stationary environment inspection & AI scene analysis...");

        try { ledCenter.setHeadEyeLedLong(4, 7); } catch (Throwable ignored) {}
        if (!sleepInterruptibly(340)) return;

        // Multi-angle curiosity scan (left-mid -> right-up -> center-focus)
        int[] pans = {144, 96, WalkFollower.PAN_HOME};
        int[] tilts = {124, 112, 118};
        for (int i = 0; i < pans.length && thinkingEnabled && !shutdownRequested; i++) {
            moveHeadSmooth(pans[i], tilts[i], 440);
            if (!sleepInterruptibly(520)) return;
        }

        byte[] jpeg = captureBestEffortJpeg();
        if (jpeg != null && thinkingEnabled && !shutdownRequested) {
            lastThinkingPhotoAtMs = System.currentTimeMillis();
            // Stationary Thinking Mode: inspect environment & people without walking off!
            inspectSceneWithPerception(jpeg, "thinking_mode", true, false);
        } else {
            recordThought("INSPECTING_ITEM", "warn", "Camera frame unavailable during inspection.");
        }
        if (!headTiltedUp || System.currentTimeMillis() >= headLookUpUntilMs) {
            moveHeadSmooth(WalkFollower.PAN_HOME, WalkFollower.TILT_HOME, 360);
        }
        publishAutonomyUpdate();
        notifyChanged();
    }

    private void executeAiIntent(String intent) {
        if (!thinkingEnabled || shutdownRequested || intent == null || intent.isEmpty()) return;
        if ("WAVE".equals(intent)) {
            thinkingPhase = "GREETING_HUMAN";
            try { ledCenter.setHeadEyeLedLong(2, 8); } catch (Throwable ignored) {}
            try { actionDirect.playActionDirect(WAVE_RIGHT_ACTION_ID); } catch (Throwable ignored) {}
            sleepInterruptibly(2200);
        } else if ("STEP_BACK".equals(intent)) {
            thinkingPhase = "BACKING_UP";
            try { ledCenter.setHeadEyeLedLong(5, 8); } catch (Throwable ignored) {}
            walkTimedStep(true, 1.0f, 1650L);
        } else if ("TURN_LEFT".equals(intent) || "TURN_RIGHT".equals(intent)) {
            thinkingPhase = "AVOIDING_WALL";
            avoidanceTurns++;
            try { ledCenter.setHeadEyeLedLong(5, 7); } catch (Throwable ignored) {}
            String turnAct = "TURN_LEFT".equals(intent)
                    ? WalkFollower.DEFAULT_WALK_LEFT_BIG : WalkFollower.DEFAULT_WALK_RIGHT_BIG;
            String fallbackTurnAct = "TURN_LEFT".equals(intent)
                    ? WalkFollower.DEFAULT_WALK_LEFT : WalkFollower.DEFAULT_WALK_RIGHT;
            long turnEpoch = externalMotionEpoch.get();
            playFullTurnAction(turnAct, fallbackTurnAct, 9_000L, turnEpoch, false);
        }
    }

    private void startFaceMonitorLocked() {
        if (faceMonitorThread != null && faceMonitorThread.isAlive()) return;
        faceMonitorThread = new Thread(new Runnable() {
            @Override public void run() {
                runFaceRecognitionLoop();
            }
        }, "Alpha2FaceRecogLoop");
        faceMonitorThread.start();
    }

    private void stopFaceMonitorLocked() {
        if (faceMonitorThread != null) {
            faceMonitorThread.interrupt();
            faceMonitorThread = null;
        }
    }

    private void runFaceRecognitionLoop() {
        long lastCamRetryAt = 0L;
        long lastLocalMatchAt = 0L;
        boolean pendingFaceAfterLegLookUp = false;
        if (lastFaceRecogAtMs <= 0L) {
            // Take first periodic snapshot ~3s after startup, then strictly every 5 seconds
            lastFaceRecogAtMs = System.currentTimeMillis() - FACE_RECOG_INTERVAL_MS + 3_000L;
        }
        while ((faceRecogEnabled || livingIdleEnabled || roamingEnabled || thinkingEnabled)
                && !shutdownRequested && !Thread.currentThread().isInterrupted()) {
            long now = System.currentTimeMillis();
            int faces = 0;
            byte[] latestJpeg = null;
            int rawSonarCm = sonarCenter != null ? sonarCenter.getSonarDistanceCm() : -1;
            int sonarCm = usesSonarForWalls() ? rawSonarCm : -1;
            int sonarTh = sonarCenter != null ? sonarCenter.getSonarThreshold() : DEFAULT_AVOID_SONAR_CM;

            if (usesSonarForWalls() && sonarCenter != null && !sonarCenter.isExplicitlyConfigured()
                    && (sonarTh < DEFAULT_AVOID_SONAR_CM || rawSonarCm < 0)) {
                ensureObstacleSonarConfigured(false);
            }

            // Feed real-time sonar & voice sensory streams into ConsciousnessEngine
            if (sonarCm > 0) {
                consciousnessEngine.onSonarReading(now, sonarCm);
            }
            consciousnessEngine.onVoiceActivity(now, xiaozhiBridge != null && xiaozhiBridge.isMicActive());

            if (faceTrackCenter != null && faceTrackCenter.isRunning()) {
                faces = faceTrackCenter.getLastFaces();
                if (faces > 0) {
                    lastFaceBoxX = faceTrackCenter.getLastFx();
                    lastFaceBoxY = faceTrackCenter.getLastFy();
                    lastFaceBoxW = faceTrackCenter.getLastFw();
                    lastFaceBoxH = faceTrackCenter.getLastFh();
                }
                legsDetected = faceTrackCenter.isLastLegsDetected();
                wallDetected = faceTrackCenter.isLastWallDetected();
                detectedScene = faceTrackCenter.getLastSceneLabel();
                updateKickableItemLegState(
                        faceTrackCenter.isLastKickableItemDetected(),
                        faceTrackCenter.getLastKickableConfidence(),
                        faceTrackCenter.getLastKickableCenterX(),
                        faceTrackCenter.getLastKickableCenterY(),
                        sonarCm);
                if (legsDetected) lastLegsDetectedAtMs = now;
                CameraController.Frame f = cameraController.getLastFrame();
                if (f != null && f.jpeg != null && f.jpeg.length > 0) {
                    latestJpeg = f.jpeg;
                }
            } else {
                if (!cameraController.isStreaming() && hasCameraPermission()
                        && (now - lastCamRetryAt >= 3_000L)) {
                    lastCamRetryAt = now;
                    try { cameraController.start(2500); } catch (Throwable ignored) {}
                }
                CameraController.Frame f = cameraController.getLastFrame();
                if (f != null && f.jpeg != null && f.jpeg.length > 0) {
                    latestJpeg = f.jpeg;
                    faces = analyzePassiveFrame(f.jpeg, sonarCm, sonarTh, now);
                }
            }

            lastDetectedFaces = faces;
            if (faces > 0) {
                consecutiveFaceFrames++;
            } else {
                consecutiveFaceFrames = 0;
                pendingLocalMatchName = "";
                pendingLocalMatchHits = 0;
                pendingUnknownFaceHits = 0;
                if (lastFaceDetectedAtMs > 0L && (now - lastFaceDetectedAtMs) >= FACE_DEPART_CLEAR_MS
                        && !lastRecognizedPersonName.isEmpty()) {
                    clearRecognizedPerson();
                    lastFaceIdentity = "Watching for faces (local recognition + 5s camera check)";
                    publishAutonomyUpdate();
                    notifyChanged();
                }
            }
            boolean recognizedActiveNow = isRecognizedPersonActive(now);
            if (!recognizedActiveNow && !lastRecognizedPersonName.isEmpty()) {
                clearRecognizedPerson();
                publishAutonomyUpdate();
                notifyChanged();
            } else if (lastPublishedRecognizedActive && !recognizedActiveNow) {
                lastPublishedRecognizedActive = false;
                publishAutonomyUpdate();
                notifyChanged();
            }
            boolean due5s = faceRecogEnabled && (now - lastFaceRecogAtMs >= FACE_RECOG_INTERVAL_MS);
            boolean livingOwnsHead = livingIdleEnabled && livingIdle.isActivelyAnimating();

            if (livingOwnsHead) {
                currentHeadTiltDeg = livingIdle.getCurrentTiltDeg();
                headTiltedUp = currentHeadTiltDeg <= (WalkFollower.TILT_HOME - 8);
            }

            if (faces > 0) {
                lastFaceDetectedAtMs = now;
                markInteresting();
                detectedScene = "person";
                // Instant on-device recognition against KnownPeopleStore (no cloud wait required!)
                if (faceRecogEnabled && latestJpeg != null && (now - lastLocalMatchAt >= LOCAL_FACE_MATCH_INTERVAL_MS)) {
                    lastLocalMatchAt = now;
                    runFastLocalFaceMatch(latestJpeg);
                }
                if (lastFaceBoxX >= 0f && lastFaceBoxY >= 0f) {
                    consciousnessEngine.onFaceObserved(now, lastFaceBoxX, lastFaceBoxY,
                            lastFaceBoxW, getActiveRecognizedPersonName(now));
                }
                if (faceRecogEnabled && (due5s || pendingFaceAfterLegLookUp)) {
                    pendingFaceAfterLegLookUp = false;
                    lastFaceRecogAtMs = now;
                    final byte[] jpeg = latestJpeg != null ? latestJpeg : captureBestEffortJpeg();
                    if (jpeg != null && periodicPhotoInFlight.compareAndSet(false, true)) {
                        photoExecutor.execute(new Runnable() {
                            @Override public void run() {
                                try {
                                    identifyAndGreetPerson(jpeg, "face_recognition", true, false);
                                } finally {
                                    periodicPhotoInFlight.set(false);
                                }
                            }
                        });
                    }
                }
            } else if (lookUpOnLegsEnabled && legsDetected
                    && !servosSlackened
                    && !thinkingEnabled && !roamingEnabled && !isFollowHumanEnabled()
                    && (consecutiveLegsFrames >= 2 || legsConfidence >= 0.72f)
                    && !isRobotBusyWithMotion()) {
                // Feed legs perception to consciousness so Living Idle tilts head UP smoothly toward them
                consciousnessEngine.onLegsObserved(now, legsCenterX, legsConfidence);
                if (now - lastLegLookUpAtMs >= LEG_LOOKUP_COOLDOWN_MS) {
                    markInteresting();
                    lastLegLookUpAtMs = now;
                    legsLookUpsCount++;
                    pendingFaceAfterLegLookUp = true;
                    headLookUpUntilMs = now + LEG_LOOKUP_HOLD_MS;
                    if (!livingOwnsHead) {
                        int targetPan = computePanForCenterX(legsCenterX);
                        moveHeadSmooth(targetPan, TILT_LOOK_UP_DEG, 340);
                    }
                    recordThought(thinkingPhase, "face",
                            "Person's legs detected (" + Math.round(legsConfidence * 100f)
                                    + "%) — moving head UP (" + TILT_LOOK_UP_DEG + "°) to look at their face!");
                }
            } else if (due5s && xiaozhiBridge.getConfig().isAutoAnalyzePhotosEnabled()) {
                // Non-blocking 5-second camera snapshot to Xiaozhi AI Vision (runs async on photoExecutor
                // so obstacle/wall/floor-item detection never stalls even while roaming!).
                pendingFaceAfterLegLookUp = false;
                lastFaceRecogAtMs = now;
                final byte[] jpeg = latestJpeg != null ? latestJpeg : captureBestEffortJpeg();
                if (jpeg != null && periodicPhotoInFlight.compareAndSet(false, true)) {
                    photoExecutor.execute(new Runnable() {
                        @Override public void run() {
                            try {
                                performPeriodic5sPhotoToXiaozhi(jpeg);
                            } finally {
                                periodicPhotoInFlight.set(false);
                            }
                        }
                    });
                } else {
                    publishAutonomyUpdate();
                }
            } else if (headTiltedUp && !livingOwnsHead && !thinkingEnabled && !roamingEnabled && !isFollowHumanEnabled()
                    && headLookUpUntilMs > 0L && now >= headLookUpUntilMs) {
                // Hold window elapsed with no face remaining -> gently return head to level
                pendingFaceAfterLegLookUp = false;
                headLookUpUntilMs = 0L;
                if (!servosSlackened && !shutdownRequested && !DirectChestController.isShuttingDown()
                        && !isRobotBusyWithMotion()) {
                    moveHeadSmooth(WalkFollower.PAN_HOME, WalkFollower.TILT_HOME, 420);
                } else {
                    headTiltedUp = false;
                }
                publishAutonomyUpdate();
            }

            // Adaptive passive perception cadence: crisp ~4 Hz while roaming (wall + floor item detection)
            // or tracking a face/legs, ~2 Hz in Living Idle, and relaxed ~1 Hz when resting.
            long loopSleepMs;
            boolean faceFresh = faces > 0 || (lastFaceDetectedAtMs > 0L && (now - lastFaceDetectedAtMs) <= 2_600L);
            if (roamingEnabled) {
                loopSleepMs = 260L;
            } else if (livingIdleEnabled && !servosSlackened && !thinkingEnabled && !isFollowHumanEnabled()) {
                loopSleepMs = (faceFresh || legsDetected) ? 240L : 520L;
            } else {
                loopSleepMs = 950L;
            }
            if (!sleepInterruptibly(loopSleepMs)) break;
        }
    }

    private boolean isRecognizedPersonActive(long nowMs) {
        return lastRecognizedPersonName != null && !lastRecognizedPersonName.isEmpty()
                && lastRecognizedPersonAtMs > 0L
                && (nowMs - lastRecognizedPersonAtMs) <= RECOGNIZED_PERSON_VISIBLE_MS;
    }

    private String getActiveRecognizedPersonName(long nowMs) {
        return isRecognizedPersonActive(nowMs) ? lastRecognizedPersonName : "";
    }

    private void clearRecognizedPerson() {
        lastRecognizedPersonName = "";
        lastRecognizedPersonAtMs = 0L;
        lastPublishedRecognizedActive = false;
        pendingLocalMatchName = "";
        pendingLocalMatchHits = 0;
        pendingUnknownFaceHits = 0;
    }

    /** Evaluates one JPEG frame against KnownPeopleStore using immutable eye-aligned V3 probes. */
    private KnownPeopleStore.MatchResult evaluateLocalMatch(byte[] jpeg, CameraPerception.FaceBox faceBox) {
        if (jpeg == null || jpeg.length == 0 || faceBox == null) return null;
        if (knownPeopleStore.count() == 0) return null;
        Bitmap bmp = CameraPerception.decodeJpegMaxWidth(jpeg, 640);
        if (bmp == null) return null;
        try {
            float[][] sigV3Probes = CameraPerception.extractFaceSignatureV3Probes(bmp, faceBox);
            float[] sigV1 = null;
            float[][] sigV2Probes = null;
            // Only extract legacy V1/V2 if no V3 profile is enrolled yet
            if (knownPeopleStore.countV3Profiles() == 0) {
                sigV1 = CameraPerception.extractFaceSignature(
                        bmp, faceBox.fx, faceBox.fy, faceBox.fw, faceBox.fh);
                float[] v2Center = CameraPerception.extractFaceSignatureV2(
                        bmp, faceBox.fx, faceBox.fy, faceBox.fw, faceBox.fh);
                if (v2Center != null) sigV2Probes = new float[][]{v2Center};
            }
            return knownPeopleStore.matchFaceV3(sigV3Probes, sigV1, sigV2Probes);
        } finally {
            try { bmp.recycle(); } catch (Throwable ignored) {}
        }
    }

    /** Builds a clean JPEG face thumbnail (cropped tightly around the detected eye-aligned face). */
    private String buildFaceThumbnailB64(byte[] jpeg, CameraPerception.FaceBox faceBox, int maxEdge, int quality) {
        if (jpeg == null || jpeg.length == 0) return "";
        Bitmap bmp = null;
        Bitmap cropped = null;
        try {
            if (faceBox != null && faceBox.fw > 0.05f && faceBox.fh > 0.05f) {
                bmp = CameraPerception.decodeJpegMaxWidth(jpeg, 480);
                if (bmp != null) {
                    int bw = bmp.getWidth();
                    int bh = bmp.getHeight();
                    float rw = Math.min(1f, faceBox.fw * 1.55f);
                    float rh = Math.min(1f, faceBox.fh * 1.65f);
                    int x = Math.max(0, Math.round((faceBox.fx - rw * 0.5f) * bw));
                    int y = Math.max(0, Math.round((faceBox.fy - rh * 0.45f) * bh));
                    int cw = Math.min(bw - x, Math.max(32, Math.round(rw * bw)));
                    int ch = Math.min(bh - y, Math.max(32, Math.round(rh * bh)));
                    cropped = Bitmap.createBitmap(bmp, x, y, cw, ch);
                    int side = Math.max(cw, ch);
                    Bitmap out = cropped;
                    if (side > maxEdge) {
                        float s = maxEdge / (float) side;
                        Bitmap scaled = Bitmap.createScaledBitmap(cropped,
                                Math.max(16, Math.round(cw * s)), Math.max(16, Math.round(ch * s)), true);
                        if (scaled != cropped) {
                            cropped.recycle();
                            cropped = scaled;
                            out = scaled;
                        }
                    }
                    java.io.ByteArrayOutputStream baos = new java.io.ByteArrayOutputStream();
                    out.compress(Bitmap.CompressFormat.JPEG, quality, baos);
                    return android.util.Base64.encodeToString(baos.toByteArray(), android.util.Base64.NO_WRAP);
                }
            }
            byte[] thumbJpeg = XiaozhiBridge.resizeJpegMaxEdge(jpeg, maxEdge, quality);
            if (thumbJpeg != null && thumbJpeg.length > 0) {
                return android.util.Base64.encodeToString(thumbJpeg, android.util.Base64.NO_WRAP);
            }
        } catch (Throwable ignored) {
        } finally {
            if (cropped != null && cropped != bmp) {
                try { cropped.recycle(); } catch (Throwable ignored) {}
            }
            if (bmp != null) {
                try { bmp.recycle(); } catch (Throwable ignored) {}
            }
        }
        return "";
    }

    /** Fast local on-device face recognition against enrolled KnownPeopleStore (no cloud latency). */
    private void runFastLocalFaceMatch(byte[] jpeg) {
        try {
            if (knownPeopleStore.count() == 0) {
                clearRecognizedPerson();
                String unknownMsg = "Human detected — enter a name and tap Remember";
                if (!unknownMsg.equals(lastFaceIdentity)) {
                    lastFaceIdentity = unknownMsg;
                    String th = buildFaceThumbnailB64(jpeg, null, 180, 66);
                    if (!th.isEmpty()) lastFaceThumbB64 = th;
                    publishAutonomyUpdate();
                    notifyChanged();
                }
                return;
            }

            CameraPerception.FaceBox faceBox = detectBestFace(jpeg, FACE_RECOG_MIN_CONFIDENCE);
            if (faceBox == null || faceBox.eyesDist < FACE_RECOG_MIN_EYES_DIST) {
                return;
            }
            KnownPeopleStore.MatchResult match = evaluateLocalMatch(jpeg, faceBox);
            if (match != null && match.accepted) {
                pendingUnknownFaceHits = 0;
                String name = match.profile.name;
                int pct = Math.round(match.score * 100f);
                if (name.equalsIgnoreCase(pendingLocalMatchName)) {
                    pendingLocalMatchHits++;
                } else {
                    pendingLocalMatchName = name;
                    pendingLocalMatchHits = 1;
                }
                boolean singleFrameInstant;
                if (match.matchVersion == 3) {
                    boolean hasGallery = knownPeopleStore.countV3Profiles() >= 2;
                    singleFrameInstant = match.score >= KnownPeopleStore.LOCAL_V3_HIGH_CONF_THRESHOLD
                            && (!hasGallery || match.residualScore >= KnownPeopleStore.LOCAL_V3_HIGH_CONF_RESIDUAL);
                } else if (match.matchVersion == 2) {
                    singleFrameInstant = match.score >= KnownPeopleStore.LOCAL_V2_HIGH_CONF_THRESHOLD;
                } else {
                    singleFrameInstant = match.score >= KnownPeopleStore.LOCAL_V1_HIGH_CONF_THRESHOLD;
                }
                boolean committed = singleFrameInstant || pendingLocalMatchHits >= 2;
                if (!committed) {
                    return;
                }
                long now = System.currentTimeMillis();
                boolean wasActive = isRecognizedPersonActive(now);
                boolean newlyRecognized = !wasActive || !name.equalsIgnoreCase(lastRecognizedPersonName);
                lastRecognizedPersonName = name;
                lastRecognizedPersonAtMs = now;
                lastPublishedRecognizedActive = true;
                knownPeopleStore.markSeen(name);
                lastFaceIdentity = "Recognized " + name + " (local V" + match.matchVersion + " · " + pct + "%)";
                String th = buildFaceThumbnailB64(jpeg, faceBox, 180, 66);
                if (!th.isEmpty()) lastFaceThumbB64 = th;
                if (newlyRecognized) {
                    recordThought(thinkingPhase, "face", lastFaceIdentity);
                }
                publishAutonomyUpdate();
                notifyChanged();
            } else {
                pendingLocalMatchName = "";
                pendingLocalMatchHits = 0;
                pendingUnknownFaceHits++;
                long now = System.currentTimeMillis();
                boolean wasActive = isRecognizedPersonActive(now);
                // Clear stale recognized name quickly when an unknown or ambiguous face is seen
                if (wasActive && pendingUnknownFaceHits < 2) {
                    return;
                }
                boolean hadActive = !lastRecognizedPersonName.isEmpty();
                if (hadActive) {
                    clearRecognizedPerson();
                }
                String msg;
                if (match != null && match.ambiguous && !match.runnerUpName.isEmpty()) {
                    msg = "Uncertain match (" + match.profile.name + " vs " + match.runnerUpName
                            + " · " + Math.round(match.score * 100f) + "%) — add another sample";
                } else if (knownPeopleStore.countV3Profiles() == 0 && knownPeopleStore.count() > 0) {
                    msg = "Unknown person — tap Update on saved profiles to upgrade face recognition";
                } else {
                    msg = "Unknown person — tap Remember to save name";
                }
                if (hadActive || !msg.equals(lastFaceIdentity)) {
                    lastFaceIdentity = msg;
                    String th = buildFaceThumbnailB64(jpeg, faceBox, 180, 66);
                    if (!th.isEmpty()) lastFaceThumbB64 = th;
                    publishAutonomyUpdate();
                    notifyChanged();
                }
            }
        } catch (Throwable ignored) {}
    }

    /**
     * Captures and sends the periodic 5-second camera snapshot to Xiaozhi AI Vision.
     * Runs asynchronously on {@code photoExecutor} so obstacle detection and walking never stall.
     */
    private void performPeriodic5sPhotoToXiaozhi(byte[] jpeg) {
        if (jpeg == null || jpeg.length == 0) return;
        String roster = knownPeopleStore.formatRosterForPrompt();
        StringBuilder q = new StringBuilder();
        q.append("Look at this 5-second camera check from your robot. ");
        if (!roster.isEmpty()) {
            q.append("Known people you can recognize: ").append(roster).append(". ");
        }
        q.append("In 1 short natural sentence, describe what is in front of the robot right now ");
        q.append("(mention any person by known name, legs, interesting objects, or say if it is just an empty quiet room/wall). ");
        q.append("Append tags at the end: [PERSON:<ExactNameOrUnknown>], [LEGS], [WALL], [OBJECT:<items>], or [NOTHING] if empty/unchanged.");

        XiaozhiBridge.VisionAnalysisResult res =
                xiaozhiBridge.analyzePhotoWithAi(jpeg, q.toString(), "periodic_5s", false);
        faceScansSent.incrementAndGet();
        lastFaceRecogAtMs = res.timestampMs;
        if (res.thumbBase64 != null && !res.thumbBase64.isEmpty()) {
            lastFaceThumbB64 = res.thumbBase64;
        }

        if (res.ok && !res.text.isEmpty()) {
            CameraPerception.AiSceneTags tags = CameraPerception.parseAiSceneTags(res.text);
            String cleanDesc = tags.cleanText;
            int newObjs = !tags.objects.isEmpty() ? rememberDetectedObjects(tags.objects) : 0;

            String recognized = "";
            if (!tags.personName.isEmpty() && !"Unknown".equalsIgnoreCase(tags.personName)) {
                KnownPeopleStore.PersonProfile matched = knownPeopleStore.findByName(tags.personName);
                recognized = matched != null ? matched.name : tags.personName;
            }
            if (recognized.isEmpty()) {
                KnownPeopleStore.PersonProfile mentioned = knownPeopleStore.findMentionedInText(cleanDesc);
                if (mentioned != null) recognized = mentioned.name;
            }

            if (!recognized.isEmpty() || tags.personSeen) {
                markInteresting();
                detectedScene = "person";
                if (!recognized.isEmpty()) {
                    lastRecognizedPersonName = recognized;
                    lastRecognizedPersonAtMs = System.currentTimeMillis();
                    lastPublishedRecognizedActive = true;
                    knownPeopleStore.markSeen(recognized);
                    lastFaceIdentity = recognized + " — " + cleanDesc;
                } else {
                    clearRecognizedPerson();
                    lastFaceIdentity = cleanDesc;
                }
                lastPeriodicSceneSummary = cleanDesc;
                rememberObservation(cleanDesc);
                boolean sentLive = xiaozhiBridge.notifyPersonSeenAndGreet(recognized, cleanDesc, cleanDesc);
                recordThought(thinkingPhase, "face", sentLive
                        ? ("5s check spotted " + (recognized.isEmpty() ? "someone" : recognized) + " — Xiaozhi is responding!")
                        : ("5s check spotted " + (recognized.isEmpty() ? "someone" : recognized) + "."));
                publishFaceRecogEvent(res);
                publishAutonomyUpdate();
                notifyChanged();
                return;
            }

            if (tags.legsSeen && lookUpOnLegsEnabled && !servosSlackened && !roamingEnabled && !isRobotBusyWithMotion()) {
                markInteresting();
                legsDetected = true;
                detectedScene = "legs";
                legsLookUpsCount++;
                moveHeadSmooth(WalkFollower.PAN_HOME, TILT_LOOK_UP_DEG, 340);
                headLookUpUntilMs = System.currentTimeMillis() + LEG_LOOKUP_HOLD_MS;
                recordThought(thinkingPhase, "face", "5s check spotted someone's legs — tilting head UP to greet them!");
                if (sleepInterruptibly(620)) {
                    byte[] upJpeg = captureBestEffortJpeg();
                    if (upJpeg != null) {
                        identifyAndGreetPerson(upJpeg, "periodic_leg_lookup", true, false);
                        return;
                    }
                }
            }

            if (tags.wallSeen) {
                wallDetected = true;
                detectedScene = "wall";
            } else if (!tags.objects.isEmpty()) {
                detectedScene = "objects";
            } else {
                detectedScene = "clear";
            }

            boolean nothingTag = res.text.toUpperCase(Locale.US).contains("[NOTHING]");
            boolean looksQuiet = nothingTag || tags.wallSeen || isQuietSceneDescription(cleanDesc);
            boolean sameAsBefore = !lastPeriodicSceneSummary.isEmpty()
                    && isSimilarSceneText(cleanDesc, lastPeriodicSceneSummary);
            boolean firstCheckEver = lastPeriodicSceneSummary.isEmpty();

            if (!looksQuiet && (newObjs > 0 || !sameAsBefore)) {
                markInteresting();
                lastPeriodicSceneSummary = cleanDesc;
                lastFaceIdentity = cleanDesc;
                rememberObservation(cleanDesc);
                consciousnessEngine.onNovelObservation(System.currentTimeMillis(), cleanDesc, "");
                boolean sent = xiaozhiBridge.respondToPeriodicPhoto(cleanDesc, false, 0);
                recordThought(thinkingPhase, "vision", sent
                        ? ("5s photo sent to Xiaozhi: " + cleanDesc)
                        : ("5s photo: " + cleanDesc));
            } else {
                quietPhotoStreak++;
                boredomLevel = Math.min(100, (quietPhotoStreak * 100) / CROUCH_QUIET_PHOTOS_THRESHOLD);
                if (!cleanDesc.isEmpty()) {
                    lastPeriodicSceneSummary = cleanDesc;
                    lastFaceIdentity = cleanDesc;
                }
                if (firstCheckEver && !cleanDesc.isEmpty() && quietPhotoStreak == 1) {
                    xiaozhiBridge.respondToPeriodicPhoto(cleanDesc, false, 0);
                    recordThought(thinkingPhase, "vision", "5s photo sent to Xiaozhi: " + cleanDesc);
                } else if (quietPhotoStreak >= BORED_QUIET_PHOTOS_THRESHOLD) {
                    boolean shouldSpeakBored = (quietPhotoStreak == BORED_QUIET_PHOTOS_THRESHOLD)
                            || (quietPhotoStreak >= CROUCH_QUIET_PHOTOS_THRESHOLD
                            && (quietPhotoStreak - CROUCH_QUIET_PHOTOS_THRESHOLD) % 12 == 0);
                    if (shouldSpeakBored) {
                        xiaozhiBridge.respondToPeriodicPhoto(cleanDesc, true, quietPhotoStreak);
                        recordThought(thinkingPhase, "reflect",
                                "Nothing happening for " + (quietPhotoStreak * 5) + "s — Xiaozhi is acting bored.");
                    }
                    if (quietPhotoStreak >= CROUCH_QUIET_PHOTOS_THRESHOLD
                            && !thinkingEnabled && !roamingEnabled && !isFollowHumanEnabled()
                            && !servosSlackened && !isRobotBusyWithMotion()) {
                        performBoredCrouchAndSlacken();
                    }
                }
            }
        } else {
            quietPhotoStreak++;
            boredomLevel = Math.min(100, (quietPhotoStreak * 100) / CROUCH_QUIET_PHOTOS_THRESHOLD);
            if (quietPhotoStreak == BORED_QUIET_PHOTOS_THRESHOLD
                    || (quietPhotoStreak >= CROUCH_QUIET_PHOTOS_THRESHOLD
                    && (quietPhotoStreak - CROUCH_QUIET_PHOTOS_THRESHOLD) % 12 == 0)) {
                xiaozhiBridge.respondToPeriodicPhoto("", true, quietPhotoStreak);
                recordThought(thinkingPhase, "reflect",
                        "Quiet for " + (quietPhotoStreak * 5) + "s — Xiaozhi is acting bored.");
            }
            if (quietPhotoStreak >= CROUCH_QUIET_PHOTOS_THRESHOLD
                    && !thinkingEnabled && !roamingEnabled && !isFollowHumanEnabled()
                    && !servosSlackened && !isRobotBusyWithMotion()) {
                performBoredCrouchAndSlacken();
            }
        }

        publishFaceRecogEvent(res);
        publishAutonomyUpdate();
        notifyChanged();
    }

    private static boolean isQuietSceneDescription(String text) {
        if (text == null || text.trim().isEmpty()) return true;
        String lower = text.toLowerCase(Locale.US);
        return lower.contains("empty") || lower.contains("nothing") || lower.contains("no one")
                || lower.contains("nobody") || lower.contains("blank wall") || lower.contains("quiet room")
                || lower.contains("no people") || lower.contains("just a wall") || lower.contains("unchanged")
                || lower.contains("空蕩") || lower.contains("沒有人") || lower.contains("沒人")
                || lower.contains("只有牆") || lower.contains("什麼都沒有");
    }

    private static boolean isSimilarSceneText(String a, String b) {
        if (a == null || b == null) return false;
        String na = a.toLowerCase(Locale.US).replaceAll("[^a-z0-9\\u4e00-\\u9fff]+", " ").trim();
        String nb = b.toLowerCase(Locale.US).replaceAll("[^a-z0-9\\u4e00-\\u9fff]+", " ").trim();
        if (na.equals(nb)) return true;
        if (na.isEmpty() || nb.isEmpty()) return false;
        String[] wa = na.split("\\s+");
        String[] wb = nb.split("\\s+");
        if (wa.length < 2 || wb.length < 2) return false;
        int overlap = 0;
        for (String w : wa) {
            if (w.length() <= 2) continue;
            for (String w2 : wb) {
                if (w.equals(w2)) { overlap++; break; }
            }
        }
        int denom = Math.max(1, Math.min(wa.length, wb.length));
        return ((float) overlap / (float) denom) >= 0.55f;
    }

    private boolean isRobotBusyWithMotion() {
        try {
            if (actionDirect != null && actionDirect.isPlaying()) return true;
        } catch (Throwable ignored) {}
        try {
            if (walkCenter != null && walkCenter.isWalking()) return true;
        } catch (Throwable ignored) {}
        return false;
    }

    /** Single decode pass: runs FaceDetector (with box) + CameraPerception (legs, walls, scene). */
    private int analyzePassiveFrame(byte[] jpeg, int sonarCm, int sonarTh, long now) {
        Bitmap bmp = null;
        try {
            BitmapFactory.Options opts = new BitmapFactory.Options();
            opts.inPreferredConfig = Bitmap.Config.RGB_565;
            opts.inSampleSize = 2;
            bmp = BitmapFactory.decodeByteArray(jpeg, 0, jpeg.length, opts);
            if (bmp == null) return 0;
            int w = 320;
            int h = 240;
            if (bmp.getConfig() != Bitmap.Config.RGB_565 || bmp.getWidth() != w || bmp.getHeight() != h) {
                Bitmap scaled = Bitmap.createScaledBitmap(bmp, w, h, true);
                if (scaled != bmp) {
                    bmp.recycle();
                    bmp = scaled;
                }
                if (bmp.getConfig() != Bitmap.Config.RGB_565) {
                    Bitmap conv = bmp.copy(Bitmap.Config.RGB_565, false);
                    bmp.recycle();
                    bmp = conv;
                }
            }
            if (bmp == null) return 0;
            int validFaces = runFaceDetectorOnBitmap(bmp, w, h);

            CameraPerception.FrameAnalysis pa = CameraPerception.analyzeBitmap(bmp, sonarCm, sonarTh, validFaces);
            legsDetected = pa.legsDetected;
            legsConfidence = pa.legsConfidence;
            legsCenterX = pa.legsCenterX;
            wallDetected = pa.wallDetected;
            wallConfidence = pa.wallConfidence;
            updateKickableItemLegState(pa.kickableItemDetected, pa.kickableConfidence,
                    pa.kickableCenterX, pa.kickableCenterY, sonarCm);
            detectedScene = pa.primaryScene;

            if (pa.legsDetected) {
                lastLegsDetectedAtMs = now;
                consecutiveLegsFrames++;
            } else {
                consecutiveLegsFrames = 0;
            }
            if (pa.wallDetected) {
                consecutiveVisualWallFrames++;
            } else {
                consecutiveVisualWallFrames = 0;
            }
            if (pa.kickableItemDetected) {
                consecutiveKickableFrames++;
            } else {
                consecutiveKickableFrames = 0;
            }
            return validFaces;
        } catch (Throwable t) {
            return 0;
        } finally {
            if (bmp != null) {
                try { bmp.recycle(); } catch (Throwable ignored) {}
            }
        }
    }

    /** Returns an immutable eye-aligned FaceBox for THIS frame (thread-safe, no shared mutable race). */
    private CameraPerception.FaceBox detectBestFace(byte[] jpeg, float minConfidence) {
        if (jpeg == null || jpeg.length == 0) return null;
        Bitmap bmp = null;
        try {
            BitmapFactory.Options opts = new BitmapFactory.Options();
            opts.inPreferredConfig = Bitmap.Config.RGB_565;
            opts.inSampleSize = 2;
            bmp = BitmapFactory.decodeByteArray(jpeg, 0, jpeg.length, opts);
            if (bmp == null) return null;
            int w = 320;
            int h = 240;
            if (bmp.getConfig() != Bitmap.Config.RGB_565 || bmp.getWidth() != w || bmp.getHeight() != h) {
                Bitmap scaled = Bitmap.createScaledBitmap(bmp, w, h, true);
                if (scaled != bmp) {
                    bmp.recycle();
                    bmp = scaled;
                }
                if (bmp.getConfig() != Bitmap.Config.RGB_565) {
                    Bitmap conv = bmp.copy(Bitmap.Config.RGB_565, false);
                    bmp.recycle();
                    bmp = conv;
                }
            }
            if (bmp == null) return null;
            return detectBestFaceOnBitmap(bmp, w, h, minConfidence);
        } catch (Throwable t) {
            return null;
        } finally {
            if (bmp != null) {
                try { bmp.recycle(); } catch (Throwable ignored) {}
            }
        }
    }

    private final Object faceDetectorLock = new Object();

    private CameraPerception.FaceBox detectBestFaceOnBitmap(Bitmap bmp, int w, int h, float minConfidence) {
        FaceDetector.Face best = null;
        synchronized (faceDetectorLock) {
            if (passiveDetector == null || passiveW != w || passiveH != h) {
                passiveDetector = new FaceDetector(w, h, 3);
                passiveW = w;
                passiveH = h;
            }
            FaceDetector.Face[] out = new FaceDetector.Face[3];
            int count = passiveDetector.findFaces(bmp, out);
            float bestScore = -1f;
            for (int i = 0; i < count; i++) {
                FaceDetector.Face f = out[i];
                if (f != null && f.confidence() >= minConfidence) {
                    float sc = f.eyesDistance() * (0.5f + f.confidence());
                    if (sc > bestScore) {
                        bestScore = sc;
                        best = f;
                    }
                }
            }
        }
        if (best == null) return null;
        android.graphics.PointF mid = new android.graphics.PointF();
        best.getMidPoint(mid);
        float eyesDistNorm = best.eyesDistance() / w;
        float fw = Math.min(1f, (best.eyesDistance() * 2.2f) / w);
        float fh = Math.min(1f, fw * w / h * 1.25f);
        float rollDeg = 0f;
        try {
            rollDeg = best.pose(FaceDetector.Face.EULER_Z);
            if (Float.isNaN(rollDeg) || Float.isInfinite(rollDeg)) rollDeg = 0f;
        } catch (Throwable ignored) {}
        return new CameraPerception.FaceBox(
                mid.x / w, mid.y / h, eyesDistNorm,
                mid.x / w, mid.y / h, fw, fh,
                best.confidence(), rollDeg);
    }

    private int detectPassiveFacesAndBox(byte[] jpeg) {
        CameraPerception.FaceBox box = detectBestFace(jpeg, 0.22f);
        if (box != null) {
            lastFaceBoxX = box.fx;
            lastFaceBoxY = box.fy;
            lastFaceBoxW = box.fw;
            lastFaceBoxH = box.fh;
            return 1;
        }
        lastFaceBoxX = -1f;
        lastFaceBoxY = -1f;
        lastFaceBoxW = 0f;
        lastFaceBoxH = 0f;
        return 0;
    }

    private int runFaceDetectorOnBitmap(Bitmap bmp, int w, int h) {
        CameraPerception.FaceBox box = detectBestFaceOnBitmap(bmp, w, h, 0.22f);
        if (box != null) {
            lastFaceBoxX = box.fx;
            lastFaceBoxY = box.fy;
            lastFaceBoxW = box.fw;
            lastFaceBoxH = box.fh;
            return 1;
        }
        lastFaceBoxX = -1f;
        lastFaceBoxY = -1f;
        lastFaceBoxW = 0f;
        lastFaceBoxH = 0f;
        return 0;
    }

    private void ensureObstacleSonarConfigured() {
        ensureObstacleSonarConfigured(true, false);
    }

    private void ensureObstacleSonarConfigured(boolean markExplicit) {
        ensureObstacleSonarConfigured(markExplicit, false);
    }

    private void ensureObstacleSonarConfigured(boolean markExplicit, boolean forceKick) {
        try {
            if (sonarCenter == null) return;
            // Hardware robots carry EITHER sonar OR PIR (never both). Do NOT spam cmd=72 [0] every 500 ms here;
            // applyWallSensorHardwareLocked() already configures the selected sensor cleanly on mode change.
            if (!usesSonarForWalls()) return;
            int curTh = sonarCenter.getSonarThreshold();
            int target = Math.max(curTh, DEFAULT_AVOID_SONAR_CM);
            long now = System.currentTimeMillis();
            boolean needsThreshold = curTh < DEFAULT_AVOID_SONAR_CM;
            long lastSonarAt = sonarCenter.getLastSonarUpdatedAtMs();
            boolean sonarMissing = sonarCenter.getSonarDistanceCm() < 0;
            boolean sonarStale = lastSonarAt > 0L && (now - lastSonarAt) >= 3_000L;
            boolean needsPingKick = forceKick
                    || (sonarMissing && (now - lastSonarKickAtMs) >= 1_500L)
                    || (sonarStale && (now - lastSonarKickAtMs) >= 2_000L);
            if (!needsThreshold && !needsPingKick) {
                return;
            }
            if (!DirectProbes.isChestReady(appContext)) {
                return;
            }
            if (HardwareDirectManager.get(appContext).chest().configureSonar(target)) {
                lastSonarKickAtMs = now;
                if (curTh != target || forceKick) {
                    if (markExplicit) {
                        sonarCenter.applySonarThreshold(target);
                    } else {
                        sonarCenter.applyAutoSonarThreshold(target);
                    }
                }
            }
        } catch (Throwable ignored) {}
    }

    private void ensureCameraStartedBestEffort() {
        if (!hasCameraPermission()) return;
        try { cameraController.start(3000); } catch (Throwable ignored) {}
    }

    private boolean hasCameraPermission() {
        if (Build.VERSION.SDK_INT < 23) return true;
        return appContext.checkSelfPermission(android.Manifest.permission.CAMERA)
                == PackageManager.PERMISSION_GRANTED;
    }

    private byte[] captureBestEffortJpeg() {
        if (!hasCameraPermission()) return null;
        try {
            if (!cameraController.isStreaming()) {
                CameraController.StartResult sr = cameraController.start(5000);
                if (sr.error != null) return null;
            }
            long baselineSeq = cameraController.getFrameSeq();
            long waitDeadline = System.currentTimeMillis() + 1200;
            while (System.currentTimeMillis() < waitDeadline) {
                CameraController.Frame f = cameraController.getLastFrame();
                if (f != null && f.jpeg != null && f.jpeg.length >= 100
                        && (f.jpeg[0] & 0xFF) == 0xFF && (f.jpeg[1] & 0xFF) == 0xD8
                        && XiaozhiVisionHelper.isFrameFresh(
                                f.seq, baselineSeq, f.timestampMs, System.currentTimeMillis(), 2500L)) {
                    return f.jpeg;
                }
                if (!sleepInterruptibly(100)) return null;
            }
            CameraController.PhotoResult pr = cameraController.takePhoto(800, 600, 8000);
            if (pr != null && pr.jpeg != null && pr.jpeg.length >= 100
                    && (pr.jpeg[0] & 0xFF) == 0xFF && (pr.jpeg[1] & 0xFF) == 0xD8) {
                return pr.jpeg;
            }
        } catch (Throwable t) {
            Log.w(TAG, "captureBestEffortJpeg failed: " + t.getMessage());
        }
        return null;
    }

    private static boolean sleepInterruptibly(long ms) {
        try {
            Thread.sleep(ms);
            return true;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    private void notifyChanged() {
        StateListener l = stateListener;
        if (l != null) {
            try { l.onAutonomyStateChanged(); } catch (Throwable ignored) {}
        }
    }

    private void publishFaceRecogEvent(XiaozhiBridge.VisionAnalysisResult res) {
        publishFaceRecogEvent(res, res != null ? (res.ok ? res.text : res.error) : lastFaceIdentity,
                res != null ? res.thumbBase64 : lastFaceThumbB64);
    }

    private void publishFaceRecogEvent(XiaozhiBridge.VisionAnalysisResult res, String identityText, String thumbB64) {
        try {
            JSONObject ev = new JSONObject();
            boolean activeNow = isRecognizedPersonActive(System.currentTimeMillis());
            ev.put("ok", (res != null && res.ok) || lastDetectedFaces > 0 || activeNow);
            ev.put("faces", lastDetectedFaces);
            ev.put("identity", identityText != null ? identityText : "");
            ev.put("thumbBase64", thumbB64 != null ? thumbB64 : "");
            ev.put("count", faceScansSent.get());
            ev.put("timestampMs", res != null ? res.timestampMs : System.currentTimeMillis());
            EventBus.get().publish("face_recognition", ev.toString());
        } catch (Throwable ignored) {}
    }

    public String statusJsonString() {
        try {
            JSONObject o = new JSONObject();
            boolean improved = isImprovedWalkActive();
            o.put("ok", true);
            o.put("thinkingMode", thinkingEnabled);
            o.put("roamingMode", roamingEnabled);
            o.put("autonomousLife", roamingEnabled);
            o.put("lifeSeated", lifeSeated);
            o.put("lifePosture", lifePosture);
            o.put("sitsCount", sitsCount);
            o.put("examinesCount", examinesCount);
            o.put("lifeGreetingsCount", lifeGreetingsCount);
            o.put("kickObjects", kickObjectsEnabled);
            o.put("kickCount", kickCount);
            o.put("kickInProgress", kickInProgress.get());
            o.put("kickableItemDetected", kickableItemDetected);
            o.put("kickableConfidence", Math.round(kickableConfidence * 100f) / 100.0);
            o.put("kickableCenterX", Math.round(kickableCenterX * 100f) / 100.0);
            o.put("kickableCenterY", Math.round(kickableCenterY * 100f) / 100.0);
            o.put("kickableItemLeg", kickableItemLeg);
            o.put("kickableRecommendedLeg", kickableRecommendedLeg);
            o.put("kickableBearingDeg", Math.round(kickableBearingDeg * 10.0) / 10.0);
            o.put("kickableLateralCm", Math.round(kickableLateralCm * 10.0) / 10.0);
            o.put("thinkingPhase", thinkingPhase);
            o.put("followHuman", isFollowHumanEnabled());
            o.put("faceRecognition", faceRecogEnabled);
            o.put("lookUpOnLegs", lookUpOnLegsEnabled);
            o.put("improvedWalking", improved);
            o.put("gaitEngine", improved ? "improved_ik" : "ubx");
            String wMode = walkCenter != null ? walkCenter.getWalkMode() : WalkCenter.WALK_MODE_FAST;
            String wStyle = (walkCenter != null && walkCenter.isFastStaticEffective()) ? "fast_static" : "slow_accel";
            o.put("walkMode", wMode);
            o.put("activeWalkStyle", wStyle);
            o.put("walkAccelActive", walkCenter != null && walkCenter.isAccelActive());
            o.put("walkAccelMistakes", walkCenter != null ? walkCenter.accelMistakes() : 0);
            o.put("walkAccelCorrections", walkCenter != null ? walkCenter.accelCorrections() : 0);
            o.put("walkTiltDeg", walkCenter != null ? Math.round(walkCenter.tiltDeg() * 10.0) / 10.0 : 0.0);
            o.put("faceIntervalMs", FACE_RECOG_INTERVAL_MS);
            o.put("nextFaceScanInMs", getNextFaceScanInMs());
            o.put("detectedFaces", lastDetectedFaces);
            o.put("lastFaceDetectedAtMs", lastFaceDetectedAtMs);
            o.put("lastFaceRecogAtMs", lastFaceRecogAtMs);
            o.put("faceScansSent", faceScansSent.get());
            o.put("lastFaceIdentity", lastFaceIdentity);
            long statusNow = System.currentTimeMillis();
            boolean recognizedActive = isRecognizedPersonActive(statusNow);
            o.put("lastRecognizedPersonName", recognizedActive ? lastRecognizedPersonName : "");
            o.put("lastRecognizedPersonAtMs", recognizedActive ? lastRecognizedPersonAtMs : 0L);
            o.put("recognizedPersonActive", recognizedActive);
            o.put("lastFaceThumbB64", lastFaceThumbB64);
            o.put("lastXiaozhiGreeting", xiaozhiBridge.getLastXiaozhiGreeting());
            o.put("lastXiaozhiGreetingAtMs", xiaozhiBridge.getLastXiaozhiGreetingAtMs());
            o.put("detectedScene", detectedScene);
            o.put("legsDetected", legsDetected);
            o.put("legsConfidence", Math.round(legsConfidence * 100f) / 100.0);
            o.put("legsLookUpsCount", legsLookUpsCount);
            o.put("wallDetected", wallDetected);
            o.put("wallConfidence", Math.round(wallConfidence * 100f) / 100.0);
            o.put("headTiltedUp", headTiltedUp);
            o.put("headPanDeg", currentHeadPanDeg);
            o.put("headTiltDeg", currentHeadTiltDeg);
            o.put("floorSweepsCount", floorSweepsCount);
            o.put("yellowLedThinking", yellowLedThinking);
            o.put("thinkingCortex", new JSONObject(deepThinking.toJsonString()));
            o.put("knownPeople", knownPeopleStore.toJsonArray());
            o.put("knownPeopleCount", knownPeopleStore.count());
            o.put("lastThought", lastThought);
            o.put("lastThinkingPhotoAtMs", lastThinkingPhotoAtMs);
            o.put("avoidanceTurns", avoidanceTurns);
            o.put("itemsInspected", itemsInspected);
            o.put("explorationCycles", explorationCycles);
            o.put("servosSlackened", servosSlackened);
            o.put("powerOnInProgress", powerOnInProgress.get());
            o.put("boredomLevel", boredomLevel);
            o.put("livingIdle", livingIdleEnabled);
            o.put("livingIdleActive", livingIdle.isActivelyAnimating());
            ConsciousnessEngine.Snapshot cs = consciousnessEngine.getSnapshot(System.currentTimeMillis());
            o.put("consciousnessMood", cs.mood.id);
            o.put("consciousnessFocus", cs.focus.id);
            o.put("consciousnessImpulse", cs.activeImpulse.id);
            o.put("consciousnessThought", cs.innerThought);
            o.put("curiosity", Math.round(cs.curiosity * 100f));
            o.put("energy", Math.round(cs.energy * 100f));
            o.put("valence", Math.round((cs.valence + 1f) * 50f));
            o.put("faceLocked", cs.faceLocked);

            JSONArray memArr = new JSONArray();
            JSONArray logArr = new JSONArray();
            JSONArray objArr = new JSONArray();
            synchronized (memoryLock) {
                for (String m : roomMemory) {
                    memArr.put(m);
                }
                for (String obj : detectedObjects) {
                    objArr.put(obj);
                }
                for (ThoughtEntry te : thoughtLog) {
                    JSONObject item = new JSONObject();
                    item.put("timeMs", te.timeMs);
                    item.put("phase", te.phase);
                    item.put("kind", te.kind);
                    item.put("text", te.text);
                    item.put("sonarCm", te.sonarCm);
                    logArr.put(item);
                }
            }
            o.put("roomMemory", memArr);
            o.put("detectedObjects", objArr);
            o.put("thoughtLog", logArr);

            o.put("autoPhotoAi", xiaozhiBridge.getConfig().isAutoAnalyzePhotosEnabled());
            o.put("aiConnected", xiaozhiBridge.isConnected());
            o.put("aiAutoMode", xiaozhiBridge.isAutoMode());
            o.put("aiMicActive", xiaozhiBridge.isMicActive());
            XiaozhiActivationStatus act = xiaozhiBridge.getActivationStatusSnapshot();
            o.put("aiStage", act != null ? act.stageJson() : "idle");
            o.put("aiPairingCode", act != null && act.activationCode != null ? act.activationCode : "");
            o.put("bootVoiceMode", xiaozhiBridge.getConfig().getBootVoiceMode());
            o.put("totalAiPhotos", xiaozhiBridge.getTotalAiPhotosAnalyzed());
            o.put("lastAiText", xiaozhiBridge.getLastAiVisionText());
            o.put("lastAiError", xiaozhiBridge.getLastAiVisionError());
            o.put("lastAiSource", xiaozhiBridge.getLastAiVisionSource());
            o.put("lastAiThumbB64", xiaozhiBridge.getLastAiVisionThumbB64());
            o.put("lastAiAtMs", xiaozhiBridge.getLastAiVisionAtMs());
            o.put("sonarCm", sonarCenter.getSonarDistanceCm());
            o.put("sonarThresholdCm", sonarCenter.getSonarThreshold());
            o.put("wallSensorMode", wallSensorMode);
            o.put("pirState", sonarCenter.getPirTriggeredState());
            o.put("pirEnabled", sonarCenter.isPirEnabled());
            return o.toString();
        } catch (Exception e) {
            return "{\"ok\":false,\"error\":\"" + JsonUtil.esc(e.getMessage()) + "\"}";
        }
    }

    public void publishAutonomyUpdate() {
        try { EventBus.get().publish("autonomy_update", statusJsonString()); } catch (Throwable ignored) {}
    }

    // -- HTTP Endpoint Handlers (ApiDispatcher delegates) --

    public HttpServer.ApiResponse statusResponse() {
        return HttpServer.ApiResponse.ok(statusJsonString());
    }

    public HttpServer.ApiResponse thinkingSetResponse(Map<String, String> query) {
        boolean enabled = ApiValidator.requireBoolean(query, "enabled");
        setThinkingMode(enabled);
        return statusResponse();
    }

    /** Instant interactive Neural Cortex trigger ("scan", "ponder", "eureka", "floor", "focus", "memory"). */
    public HttpServer.ApiResponse thinkSparkResponse(Map<String, String> query) {
        final String spark = ApiValidator.optionalEnum(query, "spark",
                new String[]{"scan", "ponder", "eureka", "floor", "focus", "memory"}, "eureka");
        if (thinkingEnabled) {
            pendingThinkSpark = spark;
            return HttpServer.ApiResponse.ok("{\"ok\":true,\"queued\":true,\"spark\":\"" + spark + "\"}");
        }
        // Even if Thinking Mode isn't toggled on yet, let "floor" run a safe one-shot ground foot sweep,
        // or auto-activate Thinking Mode for mind sparks!
        if ("floor".equals(spark)) {
            photoExecutor.execute(new Runnable() {
                @Override public void run() {
                    try { walkCenter.release(); } catch (Throwable ignored) {}
                    waitForWalkStop(2000L);
                    if (!isFallRecoveryBusy() && !MotionLock.isLocked()) {
                        AutonomousLifeChoreographer.Stage[] stages = AutonomousLifeChoreographer.buildFloorFootSweepStages();
                        setFallPostureGuard(true);
                        try {
                            executeLifeStages(stages, false, true);
                        } finally {
                            setFallPostureGuard(false);
                        }
                    }
                }
            });
            return HttpServer.ApiResponse.ok("{\"ok\":true,\"queued\":true,\"spark\":\"floor\"}");
        }
        setThinkingMode(true);
        pendingThinkSpark = spark;
        return statusResponse();
    }

    /** Clears Neural Cortex radar/thought metrics and spatial room memory on user request. */
    public HttpServer.ApiResponse clearCortexMemoryResponse() {
        synchronized (memoryLock) {
            roomMemory.clear();
            detectedObjects.clear();
        }
        yellowLedThinking = false;
        deepThinking.reset();
        try { ledCenter.setThinkingYellowBreathe(false); } catch (Throwable ignored) {}
        recordThought(thinkingPhase, "memory", "Spatial room memory and Neural Cortex radar cleared — ready for a fresh map.");
        publishAutonomyUpdate();
        return statusResponse();
    }

    public HttpServer.ApiResponse roamingSetResponse(Map<String, String> query) {
        boolean enabled = ApiValidator.requireBoolean(query, "enabled");
        setRoamingMode(enabled);
        return statusResponse();
    }

    public HttpServer.ApiResponse kickObjectsSetResponse(Map<String, String> query) {
        boolean enabled = ApiValidator.requireBoolean(query, "enabled");
        setKickObjectsEnabled(enabled);
        return statusResponse();
    }

    public HttpServer.ApiResponse kickNowResponse(Map<String, String> query) {
        String side = ApiValidator.optionalEnum(query, "side",
                new String[]{"auto", "left", "right"}, "auto");
        triggerKickNow(side);
        return HttpServer.ApiResponse.ok("{\"ok\":true,\"queued\":true,\"side\":\"" + side + "\"}");
    }

    public HttpServer.ApiResponse followSetResponse(Map<String, String> query) {
        boolean enabled = ApiValidator.requireBoolean(query, "enabled");
        String err = setFollowHuman(enabled);
        if (err != null) return HttpServer.ApiResponse.error(err);
        return statusResponse();
    }

    public HttpServer.ApiResponse faceRecogSetResponse(Map<String, String> query) {
        boolean enabled = ApiValidator.requireBoolean(query, "enabled");
        setFaceRecognition(enabled);
        return statusResponse();
    }

    public HttpServer.ApiResponse lookUpLegsSetResponse(Map<String, String> query) {
        boolean enabled = ApiValidator.requireBoolean(query, "enabled");
        setLookUpOnLegs(enabled);
        return statusResponse();
    }

    public HttpServer.ApiResponse livingIdleSetResponse(Map<String, String> query) {
        boolean enabled = ApiValidator.requireBoolean(query, "enabled");
        setLivingIdle(enabled);
        return statusResponse();
    }

    public HttpServer.ApiResponse wallSensorSetResponse(Map<String, String> query) {
        String mode = ApiValidator.requireEnum(query, "mode",
                new String[]{WALL_SENSOR_SONAR, WALL_SENSOR_PIR, WALL_SENSOR_BOTH, WALL_SENSOR_CAMERA});
        setWallSensorMode(mode);
        return statusResponse();
    }

    public HttpServer.ApiResponse photoAiSetResponse(Map<String, String> query) {
        boolean enabled = ApiValidator.requireBoolean(query, "enabled");
        xiaozhiBridge.getConfig().setAutoAnalyzePhotosEnabled(enabled);
        publishAutonomyUpdate();
        notifyChanged();
        return statusResponse();
    }

    public HttpServer.ApiResponse analyzeNowResponse(Map<String, String> query) {
        String mode = ApiValidator.optionalEnum(query, "mode",
                new String[]{"general", "thinking", "face"}, "general");
        triggerAnalyzeNow(mode);
        return HttpServer.ApiResponse.ok("{\"ok\":true,\"queued\":true,\"mode\":\"" + mode + "\"}");
    }

    public HttpServer.ApiResponse peopleListResponse() {
        try {
            JSONObject o = new JSONObject();
            o.put("ok", true);
            o.put("people", knownPeopleStore.toJsonArray());
            o.put("count", knownPeopleStore.count());
            return HttpServer.ApiResponse.ok(o.toString());
        } catch (Exception e) {
            return HttpServer.ApiResponse.error(e.getMessage());
        }
    }

    public HttpServer.ApiResponse peopleEnrollResponse(Map<String, String> query) {
        String name = query != null ? query.get("name") : null;
        if (name == null || name.trim().isEmpty()) {
            return HttpServer.ApiResponse.error("missing name");
        }
        String cleanName = name.trim();
        String note = query != null && query.get("note") != null ? query.get("note").trim() : "";

        // Capture a real face frame (tilting head UP once if a standing person isn't framed yet)
        byte[] bestJpeg = captureBestEffortJpeg();
        CameraPerception.FaceBox bestFace = (bestJpeg != null && bestJpeg.length > 0)
                ? detectBestFace(bestJpeg, FACE_RECOG_MIN_CONFIDENCE) : null;
        boolean tiltedForEnroll = false;
        if (bestFace == null && !servosSlackened && !isRobotBusyWithMotion()) {
            tiltedForEnroll = true;
            moveHeadSmooth(WalkFollower.PAN_HOME, TILT_LOOK_UP_DEG, 320);
            headLookUpUntilMs = System.currentTimeMillis() + LEG_LOOKUP_HOLD_MS;
            if (sleepInterruptibly(560)) {
                byte[] upJpeg = captureBestEffortJpeg();
                if (upJpeg != null && upJpeg.length > 0) {
                    CameraPerception.FaceBox upFace = detectBestFace(upJpeg, FACE_RECOG_MIN_CONFIDENCE);
                    if (upFace != null) {
                        bestJpeg = upJpeg;
                        bestFace = upFace;
                    }
                }
            }
        }

        if (bestFace == null || bestFace.eyesDist < FACE_RECOG_MIN_EYES_DIST) {
            if (tiltedForEnroll && !thinkingEnabled && !isFollowHumanEnabled()) {
                moveHeadSmooth(WalkFollower.PAN_HOME, WalkFollower.TILT_HOME, 360);
                headLookUpUntilMs = 0L;
            }
            return HttpServer.ApiResponse.error(
                    "No face detected — please look straight at the robot camera in good lighting and try again.");
        }

        // Capture up to 3 quick burst frames to build a multi-sample eye-aligned V3 profile
        java.util.List<float[]> v3Samples = new java.util.ArrayList<>();
        String thumbB64 = buildFaceThumbnailB64(bestJpeg, bestFace, 140, 68);
        float[] sigV1 = null;
        float[] sigV2 = null;
        Bitmap firstBmp = CameraPerception.decodeJpegMaxWidth(bestJpeg, 640);
        if (firstBmp != null) {
            try {
                float[] s3 = CameraPerception.extractFaceSignatureV3(firstBmp, bestFace);
                if (s3 != null) v3Samples.add(s3);
                sigV1 = CameraPerception.extractFaceSignature(
                        firstBmp, bestFace.fx, bestFace.fy, bestFace.fw, bestFace.fh);
                sigV2 = CameraPerception.extractFaceSignatureV2(
                        firstBmp, bestFace.fx, bestFace.fy, bestFace.fw, bestFace.fh);
            } finally {
                try { firstBmp.recycle(); } catch (Throwable ignored) {}
            }
        }

        for (int burst = 0; burst < 2; burst++) {
            if (!sleepInterruptibly(180)) break;
            byte[] bJpeg = captureBestEffortJpeg();
            if (bJpeg == null || bJpeg.length == 0) continue;
            CameraPerception.FaceBox bFace = detectBestFace(bJpeg, FACE_RECOG_MIN_CONFIDENCE);
            if (bFace == null || bFace.eyesDist < FACE_RECOG_MIN_EYES_DIST) continue;
            float[] s3 = CameraPerception.extractFaceSignatureV3(bJpeg, bFace);
            if (s3 != null) v3Samples.add(s3);
        }

        if (tiltedForEnroll && !thinkingEnabled && !isFollowHumanEnabled()) {
            moveHeadSmooth(WalkFollower.PAN_HOME, WalkFollower.TILT_HOME, 360);
            headLookUpUntilMs = 0L;
        }

        if (v3Samples.isEmpty()) {
            return HttpServer.ApiResponse.error(
                    "Could not extract clear facial features — move slightly closer to the camera and try again.");
        }

        if (!thumbB64.isEmpty()) lastFaceThumbB64 = thumbB64;
        markInteresting();

        KnownPeopleStore.PersonProfile saved = knownPeopleStore.upsertWithV3(
                cleanName, note, thumbB64, sigV1, sigV2, v3Samples);
        if (saved == null) {
            return HttpServer.ApiResponse.error("failed to save person");
        }
        lastRecognizedPersonName = saved.name;
        lastRecognizedPersonAtMs = System.currentTimeMillis();
        lastPublishedRecognizedActive = true;
        pendingUnknownFaceHits = 0;
        lastFaceIdentity = "Remembered " + saved.name + " (" + saved.samplesV3.size()
                + (saved.samplesV3.size() == 1 ? " face sample)" : " face samples)");
        recordThought(thinkingPhase, "face", "Remembered person: " + saved.name
                + " [" + saved.samplesV3.size() + " V3 samples]"
                + (saved.note.isEmpty() ? "" : (" (" + saved.note + ")")));

        // If note was empty, ask AI Vision in background to enrich ONLY the text note
        // (never overwrites newer face samples or resurrects a deleted person!).
        if (note.isEmpty() && bestJpeg != null && bestJpeg.length > 0) {
            final byte[] snap = bestJpeg;
            final String pName = saved.name;
            photoExecutor.execute(new Runnable() {
                @Override public void run() {
                    String q = "Briefly describe key visual appearance traits of " + pName
                            + " in this photo (e.g., hair, glasses, shirt color) in <= 12 words so the robot recognizes them later.";
                    XiaozhiBridge.VisionAnalysisResult r =
                            xiaozhiBridge.analyzePhotoWithAi(snap, q, "enroll_" + pName, false);
                    if (r.ok && !r.text.isEmpty()) {
                        String cleanTraits = CameraPerception.parseAiSceneTags(r.text).cleanText;
                        if (!cleanTraits.isEmpty() && knownPeopleStore.updateNoteOnly(pName, cleanTraits)) {
                            publishAutonomyUpdate();
                            notifyChanged();
                        }
                    }
                }
            });
        }

        publishAutonomyUpdate();
        notifyChanged();
        return statusResponse();
    }

    public HttpServer.ApiResponse peopleDeleteResponse(Map<String, String> query) {
        String id = query != null ? query.get("id") : null;
        if (id == null || id.trim().isEmpty()) {
            return HttpServer.ApiResponse.error("missing id");
        }
        String removedName = knownPeopleStore.deleteByIdAndReturnName(id.trim());
        if (removedName != null && removedName.equalsIgnoreCase(lastRecognizedPersonName)) {
            clearRecognizedPerson();
            lastFaceIdentity = "Removed " + removedName + " — watching for faces";
        }
        publishAutonomyUpdate();
        notifyChanged();
        return statusResponse();
    }

    public HttpServer.ApiResponse peopleGreetResponse(Map<String, String> query) {
        markInteresting();
        String rawName = query != null ? query.get("name") : null;
        final String personName = (rawName != null && !rawName.trim().isEmpty())
                ? rawName.trim() : getActiveRecognizedPersonName(System.currentTimeMillis());
        photoExecutor.execute(new Runnable() {
            @Override public void run() {
                boolean sentLive = xiaozhiBridge.notifyPersonSeenAndGreet(personName, "", "");
                String label = (personName == null || personName.isEmpty()) ? "" : personName;
                recordThought(thinkingPhase, "face", sentLive
                        ? (label.isEmpty() ? "Told Xiaozhi: say hello" : ("Told Xiaozhi: say hello to " + label))
                        : ("Noted " + (label.isEmpty() ? "person" : label) + " (Xiaozhi offline; local TTS disabled)."));
                publishAutonomyUpdate();
                notifyChanged();
            }
        });
        return HttpServer.ApiResponse.ok("{\"ok\":true,\"queued\":true}");
    }

    /**
     * Immediately halts all active motion/autonomy (without standup recovery) and cuts power
     * to ALL servos (1..COUNT, including legs, arms, and head). Invoked after user confirms
     * the "Slacken Servos" warning modal.
     */
    public HttpServer.ApiResponse slackenServosNowResponse() {
        // Authority #1 ABSOLUTE latch (above Choreograph #2 and above low-battery squat):
        // flip latch AND blast cmd 6 to all 22 servos FIRST with zero delay before stopping other centers.
        slackenGeneration++;
        servosSlackened = true;
        DirectChestController.setGlobalSlackened(true);
        StringBuilder failed = new StringBuilder();
        int slackened = ubxApi != null ? ubxApi.slackenAllServos(failed) : 0;
        needStandUpOnWake = true;
        thinkingPhase = "SLACKENED";
        FallRecoveryCenter frc = this.fallRecoveryCenter;
        if (frc != null) {
            try { frc.cancelForManualSlacken(); } catch (Throwable ignored) {}
        }
        SoccerCenter sc = this.soccerCenter;
        if (sc != null) {
            try { sc.stopInternalWithoutStandUp("Slacken Servos"); } catch (Throwable ignored) {}
        }
        synchronized (modeLock) {
            thinkingEnabled = false;
            try { ledCenter.setThinkingHeadLed(false); } catch (Throwable ignored) {}
            if (thinkingThread != null) {
                thinkingThread.interrupt();
                thinkingThread = null;
            }
            roamingEnabled = false;
            DirectChestController.setForceCmd5(false);
            if (roamingThread != null) {
                roamingThread.interrupt();
                roamingThread = null;
            }
            if (faceTrackCenter != null && faceTrackCenter.isRunning()) {
                try { cameraApi.faceTrackStop(); } catch (Throwable ignored) {}
            }
            if (colorTrackCenter != null && colorTrackCenter.isRunning()) {
                try { colorTrackCenter.stop(); } catch (Throwable ignored) {}
            }
            if (objectTrackCenter != null && objectTrackCenter.isRunning()) {
                try { objectTrackCenter.stop(); } catch (Throwable ignored) {}
            }
            // Hard-stop walking without any recovery standup frame
            if (walkCenter != null) {
                try { walkCenter.stopNow(); } catch (Throwable ignored) {}
            }
            headTiltedUp = false;
            headLookUpUntilMs = 0L;
            boredomLevel = 0;
        }

        livingIdle.notifyExternalMotionYield();
        consciousnessEngine.setResting(true);
        try { ledCenter.setHeadEyeLedLong(1, 2); } catch (Throwable ignored) {}
        recordThought("SLACKENED", "warn",
                "Slacken Servos (#1 priority) — power cut to all " + slackened + " servos until Home > Power Back On.");
        publishAutonomyUpdate();
        notifyChanged();

        StringBuilder sb = new StringBuilder("{\"ok\":true,\"allServos\":true,\"servosSlackened\":true,\"globalSlackened\":true");
        sb.append(",\"slackened\":").append(slackened);
        sb.append(",\"failed\":[").append(failed).append("]}");
        return HttpServer.ApiResponse.ok(sb.toString());
    }

    /**
     * Checks accelerometer posture (briefly turning accelerometer on if needed) and stands up
     * using either {@code ActionDirect.standUp()} (if upright) or the existing self stand-up
     * animations ({@code BackStand} / {@code FrontStand}) via {@link FallRecoveryCenter}.
     */
    private void performOrientationCheckedStandUp(String prefix) {
        FallRecoveryCenter frc = this.fallRecoveryCenter;
        if (frc != null && frc.isEnabled()) {
            recordThought("AWAKENING", "action",
                    prefix + " — checking orientation with accelerometer...");
            publishAutonomyUpdate();
            FallRecoveryCenter.PowerOnResult res = frc.powerBackOnWithOrientationCheck();
            String tiltText = Double.isNaN(res.initialTiltDeg)
                    ? ""
                    : String.format(Locale.US, " (%.0f°)", res.initialTiltDeg);
            if ("back".equals(res.posture) || "front".equals(res.posture)) {
                recordThought("AWAKENING", "action",
                        prefix + ": detected lying on " + res.posture + tiltText
                                + " — ran " + res.action + " to get back up.");
            } else if ("upright".equals(res.posture)) {
                recordThought("AWAKENING", "action",
                        prefix + ": robot is upright" + tiltText + " — servos powered back on.");
            } else {
                recordThought("AWAKENING", "action",
                        prefix + ": powered servos back on into standing pose.");
            }
        } else if (frc != null) {
            recordThought("AWAKENING", "action",
                    prefix + " — Fall Recovery is off, powering servos back on (no accelerometer / get-up actions).");
            publishAutonomyUpdate();
            frc.powerBackOnWithOrientationCheck();
        } else {
            recordThought("AWAKENING", "action", prefix + " — powering servos back on...");
            publishAutonomyUpdate();
            try { actionDirect.standUp(); } catch (Throwable ignored) {}
            sleepInterruptibly(2150);
        }
    }

    /**
     * Powers servos back on after slackening: quickly turns on the accelerometer to check if
     * the robot is upright, and if not upright automatically uses the existing self stand-up
     * animations ({@code BackStand} / {@code FrontStand}) to get up cleanly.
     */
    public HttpServer.ApiResponse powerBackOnNowResponse() {
        if (shutdownRequested || DirectChestController.isShuttingDown()) {
            return HttpServer.ApiResponse.badRequest("autonomy center shutting down");
        }
        if (MotionLock.isLocked()) {
            return HttpServer.ApiResponse.ok(
                    "{\"ok\":false,\"error\":\"Low battery motion lock active\"}");
        }
        if (!powerOnInProgress.compareAndSet(false, true)) {
            return HttpServer.ApiResponse.ok(
                    "{\"ok\":true,\"alreadyInProgress\":true,\"powerOnInProgress\":true}");
        }

        final long genAtStart = slackenGeneration;
        thinkingPhase = "AWAKENING";
        livingIdle.notifyExternalMotionYield();
        FallRecoveryCenter frcCheck = this.fallRecoveryCenter;
        boolean fallRecoveryOn = frcCheck != null && frcCheck.isEnabled();
        recordThought("AWAKENING", "action",
                fallRecoveryOn
                        ? "Powering back on — checking orientation with accelerometer..."
                        : "Powering back on — Fall Recovery is off, standing smoothly without accelerometer.");
        publishAutonomyUpdate();
        notifyChanged();

        Thread t = new Thread(new Runnable() {
            @Override public void run() {
                try {
                    if (shutdownRequested || DirectChestController.isShuttingDown()
                            || slackenGeneration != genAtStart || MotionLock.isLocked()) return;
                    // Release Authority #1 (global slacken) ONLY for this explicit Home > Power Back On action.
                    // Authority #2 (Choreograph / ServoEnableMask) remains strictly preserved and enforced.
                    DirectChestController.setGlobalSlackened(false);
                    try {
                        EventBus.get().publish("servo_slackened",
                                "{\"slackened\":0,\"allServos\":false,\"globalSlackened\":false}");
                    } catch (Throwable ignored) {}
                    publishAutonomyUpdate();
                    performOrientationCheckedStandUp("Power Back On");
                } catch (Throwable e) {
                    Log.w(TAG, "powerBackOn failed", e);
                    if (!shutdownRequested && !DirectChestController.isShuttingDown()
                            && slackenGeneration == genAtStart && !DirectChestController.isGlobalSlackened()) {
                        try { actionDirect.standUp(); } catch (Throwable ignored) {}
                    }
                } finally {
                    powerOnInProgress.set(false);
                    // Only clear slackened state if user did not re-slacken while standing up
                    if (!shutdownRequested && slackenGeneration == genAtStart && !DirectChestController.isGlobalSlackened()) {
                        servosSlackened = false;
                        needStandUpOnWake = false;
                        consciousnessEngine.setResting(false);
                        try { ledCenter.setHeadEyeLedLong(6, 7); } catch (Throwable ignored) {}
                        if ("AWAKENING".equals(thinkingPhase)) {
                            thinkingPhase = "IDLE";
                        }
                    }
                    publishAutonomyUpdate();
                    notifyChanged();
                }
            }
        }, "PowerBackOn");
        t.setDaemon(true);
        t.start();

        return HttpServer.ApiResponse.ok(
                "{\"ok\":true,\"queued\":true,\"powerOnInProgress\":true}");
    }
}
