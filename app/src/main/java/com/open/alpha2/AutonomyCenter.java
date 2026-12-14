package com.open.alpha2;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.media.FaceDetector;
import android.os.Build;
import android.util.Log;

import com.ubtechinc.alpha.hardware.HardwareDirectManager;
import com.ubtechinc.alpha.hardware.MotionLock;

import org.json.JSONObject;

import java.util.HashMap;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Autonomous intelligence coordinator for Open Alpha2:
 * - Thinking Mode: autonomous walk, sonar obstacle avoidance, detailed item inspection + speech + AI photo analysis
 * - Follow Human Mode: head + walk human-following built atop FaceTrackCenter & WalkFollower
 * - Face Recognition (30s): monitors camera for faces and sends a photo to AI every 30s to identify who is there
 * - Auto Photo-to-AI pipeline: forwards captured photos to Xiaozhi AI vision and broadcasts live state
 */
public final class AutonomyCenter {
    private static final String TAG = "AutonomyCenter";
    private static final String PREF_FACE_RECOG_ENABLED = "autonomy_face_recog_enabled";
    public static final long FACE_RECOG_INTERVAL_MS = 30_000L;
    private static final int DEFAULT_AVOID_SONAR_CM = 45;
    private static final long INSPECT_INTERVAL_MS = 16_000L;
    private static final long WALK_TALK_INTERVAL_MS = 12_500L;

    public interface StateListener {
        void onAutonomyStateChanged();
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
    private final ExecutorService photoExecutor = Executors.newSingleThreadExecutor();
    private final Random random = new Random();

    private volatile boolean thinkingEnabled = false;
    private volatile boolean faceRecogEnabled = true;
    private volatile String thinkingPhase = "IDLE";
    private volatile String lastThought = "Autonomous cortex ready. Toggle Thinking Mode to explore.";
    private volatile String lastFaceIdentity = "Watching for faces (captures every 30s on detection)";
    private volatile String lastFaceThumbB64 = "";
    private volatile int lastDetectedFaces = 0;
    private volatile long lastFaceDetectedAtMs = 0L;
    private volatile long lastFaceRecogAtMs = 0L;
    private volatile long lastThinkingPhotoAtMs = 0L;
    private volatile int avoidanceTurns = 0;
    private final AtomicInteger faceScansSent = new AtomicInteger(0);
    private volatile boolean shutdownRequested = false;
    private volatile StateListener stateListener;

    private Thread thinkingThread;
    private Thread faceMonitorThread;
    private final Object modeLock = new Object();

    private FaceDetector passiveDetector;
    private int passiveW = -1;
    private int passiveH = -1;

    private static final String[] CURIOUS_THOUGHTS = {
            "Scanning ahead... looking for interesting objects in this room.",
            "Stepping forward smoothly. Let me check what is near the corner.",
            "Staying curious—listening for voices and watching my surroundings.",
            "Checking floor clearance with my sonar and scanning the horizon.",
            "Exploring carefully so I can learn more about this space."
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
        SharedPreferences prefs = appContext.getSharedPreferences(MainActivity.PREFS_NAME, Context.MODE_PRIVATE);
        this.faceRecogEnabled = prefs.getBoolean(PREF_FACE_RECOG_ENABLED, true);
        if (this.faceRecogEnabled) {
            startFaceMonitorLocked();
        }
    }

    public void setStateListener(StateListener listener) {
        this.stateListener = listener;
    }

    public boolean isThinkingEnabled() { return thinkingEnabled; }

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
                    lastThought = "Low battery motion lock active — cannot enter Thinking Mode.";
                    notifyChanged();
                    return;
                }
                stopHumanFollowInternal();
                if (colorTrackCenter != null && colorTrackCenter.isRunning()) {
                    try { colorTrackCenter.stop(); } catch (Throwable ignored) {}
                }
                if (objectTrackCenter != null && objectTrackCenter.isRunning()) {
                    try { objectTrackCenter.stop(); } catch (Throwable ignored) {}
                }
                thinkingEnabled = true;
                thinkingPhase = "EXPLORING";
                lastThought = "Thinking Mode awakened. Walking, inspecting objects, and talking!";
                startThinkingLoopLocked();
            } else {
                stopThinkingInternal();
            }
        }
        publishAutonomyUpdate();
        notifyChanged();
    }

    public String setFollowHuman(boolean enabled) {
        synchronized (modeLock) {
            if (shutdownRequested) return "shutdown";
            if (enabled) {
                if (MotionLock.isLocked()) return "low battery motion lock";
                if (thinkingEnabled) stopThinkingInternal();
                Map<String, String> q = new HashMap<>();
                q.put("headFollow", "true");
                q.put("walkFollow", "true");
                q.put("fallRecover", "true");
                q.put("headSearch", "true");
                q.put("intervalMs", "450");
                q.put("trackIntervalMs", "120");
                HttpServer.ApiResponse r = cameraApi.faceTrackStart(q);
                if (r != null && r.body != null && r.body.contains("\"ok\":false")) {
                    return r.body;
                }
                try { ledCenter.setHeadEyeLedLong(2, 7); } catch (Throwable ignored) {}
                lastThought = "Follow Human active — locking onto people and following smoothly.";
                xiaozhiBridge.speakAutonomyText("Follow human mode enabled. I am looking for you!");
            } else {
                stopHumanFollowInternal();
                lastThought = "Follow Human paused.";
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
            if (enabled) {
                startFaceMonitorLocked();
            } else {
                stopFaceMonitorLocked();
                lastDetectedFaces = 0;
            }
        }
        publishAutonomyUpdate();
        notifyChanged();
    }

    public void triggerAnalyzeNow(final String mode) {
        photoExecutor.execute(new Runnable() {
            @Override public void run() {
                String m = (mode == null || mode.isEmpty()) ? "general" : mode;
                byte[] jpeg = captureBestEffortJpeg();
                if (jpeg == null) {
                    lastThought = "Camera frame unavailable right now (" + m + ").";
                    publishAutonomyUpdate();
                    notifyChanged();
                    return;
                }
                String prompt = "face".equals(m)
                        ? "Look closely at the face/person in front of the robot. Identify who this person is if recognizable and greet them warmly in 1 sentence."
                        : "Inspect this scene in detail. Tell me what objects or people you see in 1-2 natural spoken sentences.";
                XiaozhiBridge.VisionAnalysisResult res =
                        xiaozhiBridge.analyzePhotoWithAi(jpeg, prompt, "manual_" + m, true);
                if (res.ok && !res.text.isEmpty()) {
                    if ("face".equals(m)) {
                        lastFaceIdentity = res.text;
                        lastFaceThumbB64 = res.thumbBase64;
                        lastFaceRecogAtMs = res.timestampMs;
                        faceScansSent.incrementAndGet();
                    } else {
                        lastThought = res.text;
                    }
                } else if (!res.error.isEmpty()) {
                    lastThought = res.error;
                }
                publishAutonomyUpdate();
                notifyChanged();
            }
        });
    }

    /** Hook called when user saves/captures any camera photo so all photos reach AI. */
    public void onExternalPhotoCaptured(final byte[] jpeg, final String source) {
        if (jpeg == null || jpeg.length == 0) return;
        if (!xiaozhiBridge.getConfig().isAutoAnalyzePhotosEnabled()) return;
        photoExecutor.execute(new Runnable() {
            @Override public void run() {
                xiaozhiBridge.analyzePhotoWithAi(jpeg,
                        "Describe what this robot camera photo shows clearly and concisely.",
                        source, false);
                notifyChanged();
            }
        });
    }

    public void stopAllMotion() {
        synchronized (modeLock) {
            if (thinkingEnabled) stopThinkingInternal();
            stopHumanFollowInternal();
        }
        publishAutonomyUpdate();
        notifyChanged();
    }

    public void shutdown() {
        shutdownRequested = true;
        synchronized (modeLock) {
            stopThinkingInternal();
            stopHumanFollowInternal();
            stopFaceMonitorLocked();
        }
        photoExecutor.shutdownNow();
    }

    private void stopThinkingInternal() {
        thinkingEnabled = false;
        thinkingPhase = "IDLE";
        if (thinkingThread != null) {
            thinkingThread.interrupt();
            thinkingThread = null;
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

    private void runThinkingLoop() {
        ensureObstacleSonarConfigured();
        ensureCameraStartedBestEffort();
        xiaozhiBridge.speakAutonomyText("Thinking mode activated. I am going to walk around and explore!");
        long lastInspectAt = System.currentTimeMillis() - INSPECT_INTERVAL_MS + 3500L;
        long lastTalkAt = System.currentTimeMillis() - 4000L;
        boolean turnLeftNext = true;

        while (thinkingEnabled && !shutdownRequested && !Thread.currentThread().isInterrupted()) {
            if (MotionLock.isLocked()) {
                lastThought = "Low battery motion lock triggered — resting.";
                thinkingEnabled = false;
                thinkingPhase = "IDLE";
                break;
            }
            long now = System.currentTimeMillis();

            // 1. Check wall/obstacle via sonar distance
            int threshold = Math.max(30, sonarCenter.getSonarThreshold());
            int sonarCm = sonarCenter.getSonarDistanceCm();
            if (sonarCm > 0 && sonarCm <= threshold) {
                avoidanceTurns++;
                thinkingPhase = "AVOIDING_WALL";
                lastThought = "Wall detected at " + sonarCm + " cm — turning " + (turnLeftNext ? "left" : "right") + " to avoid.";
                publishAutonomyUpdate();
                notifyChanged();

                try { walkCenter.release(); } catch (Throwable ignored) {}
                try { ledCenter.setHeadEyeLedLong(5, 8); } catch (Throwable ignored) {}
                xiaozhiBridge.speakAutonomyText("I see a wall ahead. Turning around it!");
                String turnAct = turnLeftNext ? WalkFollower.DEFAULT_WALK_LEFT : WalkFollower.DEFAULT_WALK_RIGHT;
                turnLeftNext = !turnLeftNext;
                try { actionDirect.playActionDirect(turnAct); } catch (Throwable ignored) {}
                if (!sleepInterruptibly(2800)) break;
                try { actionDirect.stopActionWithRecovery(); } catch (Throwable ignored) {}
                if (!sleepInterruptibly(700)) break;
                lastInspectAt = System.currentTimeMillis() - INSPECT_INTERVAL_MS + 1200L;
                thinkingPhase = "EXPLORING";
                continue;
            }

            // 2. Periodically stop to inspect items in detail and send photo to AI
            if (now - lastInspectAt >= INSPECT_INTERVAL_MS) {
                lastInspectAt = now;
                performDetailedInspection();
                if (!thinkingEnabled || shutdownRequested) break;
                lastTalkAt = System.currentTimeMillis();
                continue;
            }

            // 3. Walk forward with keepalive lease
            thinkingPhase = "WALKING";
            try { walkCenter.hold(1.05f, false); } catch (Throwable ignored) {}
            try { ledCenter.setHeadEyeLedLong(6, 7); } catch (Throwable ignored) {}

            // 4. Talk naturally while walking around
            if (now - lastTalkAt >= WALK_TALK_INTERVAL_MS) {
                lastTalkAt = now;
                String remark = CURIOUS_THOUGHTS[random.nextInt(CURIOUS_THOUGHTS.length)];
                lastThought = remark;
                xiaozhiBridge.speakAutonomyText(remark);
                publishAutonomyUpdate();
                notifyChanged();
            }

            if (!sleepInterruptibly(500)) break;
        }
        try { walkCenter.release(); } catch (Throwable ignored) {}
    }

    private void performDetailedInspection() {
        thinkingPhase = "INSPECTING_ITEM";
        lastThought = "Stopping to inspect surroundings in detail and sending photo to AI...";
        publishAutonomyUpdate();
        notifyChanged();

        try { walkCenter.release(); } catch (Throwable ignored) {}
        if (!sleepInterruptibly(650)) return;

        // Sweep head servos (19 yaw, 20 pitch) slowly to examine nearby objects
        int[] pans = {98, 142, 120};
        int[] tilts = {126, 114, 120};
        for (int i = 0; i < pans.length && thinkingEnabled && !shutdownRequested; i++) {
            try {
                ubxApi.servoSendOneCode(WalkFollower.PAN_ID, pans[i], 450);
                ubxApi.servoSendOneCode(WalkFollower.TILT_ID, tilts[i], 450);
            } catch (Throwable ignored) {}
            if (!sleepInterruptibly(520)) return;
        }

        byte[] jpeg = captureBestEffortJpeg();
        if (jpeg != null && thinkingEnabled && !shutdownRequested) {
            lastThinkingPhotoAtMs = System.currentTimeMillis();
            String q = "You are Alpha2 in Thinking Mode exploring the room. Inspect what is in front of you in detail and share a curious 1-2 sentence observation.";
            XiaozhiBridge.VisionAnalysisResult res =
                    xiaozhiBridge.analyzePhotoWithAi(jpeg, q, "thinking_mode", true);
            if (res.ok && !res.text.isEmpty()) {
                lastThought = res.text;
            } else if (!res.error.isEmpty()) {
                lastThought = res.error;
            }
        } else {
            xiaozhiBridge.speakAutonomyText("I looked closely around me, continuing my walk.");
        }
        publishAutonomyUpdate();
        notifyChanged();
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
        while (faceRecogEnabled && !shutdownRequested && !Thread.currentThread().isInterrupted()) {
            long now = System.currentTimeMillis();
            int faces = 0;
            if (faceTrackCenter != null && faceTrackCenter.isRunning()) {
                faces = faceTrackCenter.getLastFaces();
            } else {
                if (!cameraController.isStreaming() && hasCameraPermission()
                        && (now - lastCamRetryAt >= 12_000L)) {
                    lastCamRetryAt = now;
                    try { cameraController.start(2500); } catch (Throwable ignored) {}
                }
                CameraController.Frame f = cameraController.getLastFrame();
                if (f != null && f.jpeg != null && f.jpeg.length > 0) {
                    faces = detectPassiveFaces(f.jpeg);
                }
            }
            lastDetectedFaces = faces;
            if (faces > 0) {
                lastFaceDetectedAtMs = now;
                if (now - lastFaceRecogAtMs >= FACE_RECOG_INTERVAL_MS) {
                    lastFaceRecogAtMs = now;
                    byte[] jpeg = captureBestEffortJpeg();
                    if (jpeg != null) {
                        String q = "A face was detected in front of Alpha2. Identify who this person is if recognizable, describe their expression/details briefly, and greet them in 1 warm sentence.";
                        XiaozhiBridge.VisionAnalysisResult res =
                                xiaozhiBridge.analyzePhotoWithAi(jpeg, q, "face_recognition", true);
                        faceScansSent.incrementAndGet();
                        lastFaceThumbB64 = res.thumbBase64;
                        if (res.ok && !res.text.isEmpty()) {
                            lastFaceIdentity = res.text;
                        } else if (!res.error.isEmpty()) {
                            lastFaceIdentity = res.error;
                        }
                        publishFaceRecogEvent(res);
                        publishAutonomyUpdate();
                        notifyChanged();
                    }
                }
            }
            if (!sleepInterruptibly(1300)) break;
        }
    }

    private int detectPassiveFaces(byte[] jpeg) {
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
            if (passiveDetector == null || passiveW != w || passiveH != h) {
                passiveDetector = new FaceDetector(w, h, 3);
                passiveW = w;
                passiveH = h;
            }
            FaceDetector.Face[] out = new FaceDetector.Face[3];
            int count = passiveDetector.findFaces(bmp, out);
            int valid = 0;
            for (int i = 0; i < count; i++) {
                if (out[i] != null && out[i].confidence() >= 0.25f) valid++;
            }
            return valid;
        } catch (Throwable t) {
            return 0;
        } finally {
            if (bmp != null) {
                try { bmp.recycle(); } catch (Throwable ignored) {}
            }
        }
    }

    private void ensureObstacleSonarConfigured() {
        try {
            if (sonarCenter.getSonarThreshold() < DEFAULT_AVOID_SONAR_CM) {
                sonarCenter.applySonarThreshold(DEFAULT_AVOID_SONAR_CM);
                HardwareDirectManager.get(appContext).chest().configureSonar(DEFAULT_AVOID_SONAR_CM);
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
                CameraController.StartResult sr = cameraController.start(3500);
                if (sr.error != null) return null;
            }
            CameraController.Frame f = cameraController.getLastFrame();
            if (f != null && f.jpeg != null && f.jpeg.length > 0) {
                return f.jpeg;
            }
            CameraController.PhotoResult pr = cameraController.takePhoto(480, 360, 4500);
            if (pr != null && pr.jpeg != null && pr.jpeg.length > 0) {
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
        try {
            JSONObject ev = new JSONObject();
            ev.put("ok", res.ok);
            ev.put("faces", lastDetectedFaces);
            ev.put("identity", res.ok ? res.text : res.error);
            ev.put("thumbBase64", res.thumbBase64 != null ? res.thumbBase64 : "");
            ev.put("count", faceScansSent.get());
            ev.put("timestampMs", res.timestampMs);
            EventBus.get().publish("face_recognition", ev.toString());
        } catch (Throwable ignored) {}
    }

    public String statusJsonString() {
        try {
            JSONObject o = new JSONObject();
            o.put("ok", true);
            o.put("thinkingMode", thinkingEnabled);
            o.put("thinkingPhase", thinkingPhase);
            o.put("followHuman", isFollowHumanEnabled());
            o.put("faceRecognition", faceRecogEnabled);
            o.put("faceIntervalMs", FACE_RECOG_INTERVAL_MS);
            o.put("nextFaceScanInMs", getNextFaceScanInMs());
            o.put("detectedFaces", lastDetectedFaces);
            o.put("lastFaceDetectedAtMs", lastFaceDetectedAtMs);
            o.put("lastFaceRecogAtMs", lastFaceRecogAtMs);
            o.put("faceScansSent", faceScansSent.get());
            o.put("lastFaceIdentity", lastFaceIdentity);
            o.put("lastFaceThumbB64", lastFaceThumbB64);
            o.put("lastThought", lastThought);
            o.put("lastThinkingPhotoAtMs", lastThinkingPhotoAtMs);
            o.put("avoidanceTurns", avoidanceTurns);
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
}
