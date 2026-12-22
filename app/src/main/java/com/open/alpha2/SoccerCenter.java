package com.open.alpha2;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.util.Log;

import com.ubtechinc.alpha.hardware.MotionLock;
import com.ubtechinc.alpha.hardware.ubx.UbxPlayer;

import java.util.Locale;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Autonomous Soccer controller for Alpha2's Games tab.
 *
 * <p>Core behavior:</p>
 * <ul>
 *   <li>Keeps the robot's head tilted ALL THE WAY DOWN ({@code 155 deg}) at ALL times — during turns
 *       and forward chases (via {@link UbxPlayer#setForcedHeadTiltDeg}), ready stand, bend-down
 *       checks, and kicks ({@link ForwardKickPlanner}).</li>
 *   <li>When the chosen colored ball is not visible, continuously turns in place and polls live
 *       camera frames every ~70 ms — stopping turning the INSTANT the ball color appears!</li>
 *   <li>Chases the ball using Alpha2's verified {@code ImprovedGaitWalker} walking animations
 *       with Soccer's own independent Slow / Fast / Cycle toggle (defaulting to Fast Static,
 *       NEVER modifying Home / Autonomous Life's global walkMode).</li>
 *   <li>Executes hardware-balanced straight-forward right-leg and left-leg kicks via
 *       {@link ForwardKickPlanner}, then immediately resumes chasing &amp; kicking endlessly
 *       until the user taps Stop.</li>
 * </ul>
 */
public final class SoccerCenter {

    private static final String TAG = "SoccerCenter";
    private static final String PREFS_NAME = "open_alpha2_games";
    private static final String KEY_BALL_COLOR = "soccer_ball_color";
    private static final String KEY_WALK_MODE = "soccer_walk_mode";
    private static final int DETECT_W = 160;
    private static final long SAMPLE_INTERVAL_MS = 45L;
    private static final long BALL_FRESH_MS = 420L;

    private final Context appContext;
    private final CameraController cameraController;
    private final WalkCenter walkCenter;
    private final ActionDirect actionDirect;
    private final UbxApi ubxApi;
    private final UbxPlayer ubxPlayer;
    private final LedCenter ledCenter;
    private final SonarCenter sonarCenter;
    private volatile FallRecoveryCenter fallRecoveryCenter;
    private volatile AutonomyCenter autonomyCenter;
    private volatile Runnable onStartExclusive;

    // Kick mutex + 1 s cooldown so accelerometer/fall checks never abort active kicks
    private final Object kickLock = new Object();
    private static final long KICK_COOLDOWN_MS = 1_000L;
    private volatile boolean kickInProgress = false;

    private final Object stateLock = new Object();
    private volatile boolean running = false;
    private volatile boolean shutdownRequested = false;
    private volatile SoccerBallLogic.BallColor ballColor = SoccerBallLogic.BallColor.RED;
    /** Independent Soccer walk mode ("fast" default, "slow", or "cycle"); NEVER mutates global walkMode! */
    private volatile String soccerWalkMode = "fast";
    private volatile boolean fastStaticEffective = true;
    private volatile String phase = "IDLE";
    private volatile String lastEvent = "Pick a ball color and press Play to start autonomous soccer.";
    private volatile int kickCount = 0;
    private volatile String lastKickLeg = "";
    private volatile long lastKickAtMs = 0L;

    // Pan-only head lock-on & lost-ball search sequence state
    private volatile int currentHeadPan = WalkFollower.PAN_HOME;
    private int lostBallSearchStep = 0;
    private boolean kickRecheckDone = false;

    // Live vision detection state (updated on camera sampling worker)
    private volatile SoccerBallLogic.BallDetection latestDet = SoccerBallLogic.BallDetection.none();
    private volatile SoccerBallLogic.FeetDetection latestFeet = SoccerBallLogic.FeetDetection.fallback(DETECT_W);
    private volatile int lastFrameW = DETECT_W;
    private volatile int lastFrameH = 120;
    private volatile float lastMeasuredGapCm = -1f;
    private volatile boolean pendingCloseVerify = false;
    private volatile int consecutiveCloseVerifySteps = 0;
    /** Always bend down deeply (+48 deg) when the ball color is first spotted or re-acquired! */
    private volatile boolean needsBendOnSight = true;
    /** When a ball was confirmed far ahead (beyond bent-down FOV), walk toward it until this deadline or bottom zone. */
    private volatile long farChaseSuppressBendUntilMs = 0L;
    private volatile long lastBallSeenAtMs = 0L;
    private volatile int consecutiveBallFrames = 0;
    private volatile int consecutiveMissFrames = 0;
    private volatile boolean sawBallWhileChasing = false;
    private volatile long lastChaseSawBallAtMs = 0L;
    private volatile float lastChaseBallFy = 0f;
    private volatile float lastChaseBallBottomY = 0f;
    private volatile boolean lastSeenLeft = false;
    private volatile boolean preferLeftOnCenter = false;
    private volatile long lastSampleAtMs = 0L;
    private final AtomicBoolean decodeInFlight = new AtomicBoolean(false);
    private final Object frameLock = new Object();
    private byte[] pendingJpeg = null;

    // Reusable decode buffers (soccer vision thread only)
    private int[] pxBuf = new int[0];
    private boolean[] maskBuf = new boolean[0];
    private boolean[] feetMaskBuf = new boolean[0];
    private final ColorTrackLogic.Scratch scratch = new ColorTrackLogic.Scratch();

    private Thread visionThread;
    private Thread controlThread;
    private boolean subscribed = false;

    private final CameraController.FrameListener frameListener = new CameraController.FrameListener() {
        @Override public void onFrame(CameraController.Frame frame) {
            if (!running || frame == null || frame.jpeg == null) return;
            long now = System.currentTimeMillis();
            if (now - lastSampleAtMs < SAMPLE_INTERVAL_MS) return;
            lastSampleAtMs = now;
            synchronized (frameLock) {
                pendingJpeg = frame.jpeg;
                frameLock.notifyAll();
            }
        }
    };

    public SoccerCenter(Context context, CameraController cameraController, WalkCenter walkCenter,
            ActionDirect actionDirect, UbxApi ubxApi, UbxPlayer ubxPlayer,
            LedCenter ledCenter, SonarCenter sonarCenter) {
        this.appContext = context.getApplicationContext();
        this.cameraController = cameraController;
        this.walkCenter = walkCenter;
        this.actionDirect = actionDirect;
        this.ubxApi = ubxApi;
        this.ubxPlayer = ubxPlayer;
        this.ledCenter = ledCenter;
        this.sonarCenter = sonarCenter;

        SharedPreferences sp = this.appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        this.ballColor = SoccerBallLogic.BallColor.parse(sp.getString(KEY_BALL_COLOR, "red"));
        this.soccerWalkMode = SoccerBallLogic.normalizeSoccerWalkMode(sp.getString(KEY_WALK_MODE, "fast"));
        this.fastStaticEffective = SoccerBallLogic.resolveFastStatic(this.soccerWalkMode, false, 0f, 0f);
    }

    public void setFallRecoveryCenter(FallRecoveryCenter frc) {
        this.fallRecoveryCenter = frc;
    }

    public void setAutonomyCenter(AutonomyCenter ac) {
        this.autonomyCenter = ac;
    }

    public void setOnStartExclusive(Runnable hook) {
        this.onStartExclusive = hook;
    }

    private boolean isSlackened() {
        AutonomyCenter ac = autonomyCenter;
        return ac != null && ac.isServosSlackened();
    }

    public boolean isRunning() {
        return running;
    }

    public synchronized HttpServer.ApiResponse setConfig(Map<String, String> query) {
        if (query != null) {
            String colorRaw = query.get("color");
            if (colorRaw != null && !colorRaw.trim().isEmpty()) {
                SoccerBallLogic.BallColor nextColor = SoccerBallLogic.BallColor.parse(colorRaw);
                this.ballColor = nextColor;
                this.latestDet = SoccerBallLogic.BallDetection.none();
                this.latestFeet = SoccerBallLogic.FeetDetection.fallback(DETECT_W);
                this.lastMeasuredGapCm = -1f;
                this.pendingCloseVerify = false;
                this.consecutiveCloseVerifySteps = 0;
                this.needsBendOnSight = true;
                this.farChaseSuppressBendUntilMs = 0L;
                this.consecutiveBallFrames = 0;
                this.consecutiveMissFrames = 0;
                this.sawBallWhileChasing = false;
                appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                        .edit().putString(KEY_BALL_COLOR, nextColor.id).apply();
            }
            String modeRaw = query.get("walkMode");
            if (modeRaw != null && !modeRaw.trim().isEmpty()) {
                String nextMode = SoccerBallLogic.normalizeSoccerWalkMode(modeRaw);
                this.soccerWalkMode = nextMode;
                this.fastStaticEffective = SoccerBallLogic.resolveFastStatic(nextMode,
                        latestDet.found, latestDet.fy, latestDet.coverage);
                appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                        .edit().putString(KEY_WALK_MODE, nextMode).apply();
            }
        }
        return HttpServer.ApiResponse.ok(statusJson());
    }

    public synchronized HttpServer.ApiResponse start(Map<String, String> query) {
        if (shutdownRequested) {
            return HttpServer.ApiResponse.ok("{\"ok\":false,\"error\":\"shutdown\"}");
        }
        if (MotionLock.isLocked()) {
            return HttpServer.ApiResponse.ok("{\"ok\":false,\"error\":\"low battery motion lock\"}");
        }
        if (isSlackened()) {
            return HttpServer.ApiResponse.ok("{\"ok\":false,\"error\":\"servos slackened — tap Power Back On first\"}");
        }
        if (query != null && !query.isEmpty()) {
            setConfig(query);
        }
        if (running) {
            return HttpServer.ApiResponse.ok(statusJson());
        }

        // Subscribe BEFORE pausing competing modes so any async cameraController.stopIfIdle()
        // posted by Autonomy/Tracking sees an active listener and does NOT close the live camera.
        synchronized (stateLock) {
            if (!subscribed) {
                cameraController.subscribe(frameListener);
                subscribed = true;
            }
        }

        // Pause competing autonomous/tracking modes so nothing fights over legs, head, or camera
        Runnable excl = onStartExclusive;
        if (excl != null) {
            try { excl.run(); } catch (Throwable ignored) {}
        }
        try { ubxPlayer.stop(); } catch (Throwable ignored) {}

        CameraController.StartResult sr = cameraController.start(8000);
        if (sr.error != null) {
            synchronized (stateLock) {
                if (subscribed) {
                    try { cameraController.unsubscribe(frameListener); } catch (Throwable ignored) {}
                    subscribed = false;
                }
            }
            return HttpServer.ApiResponse.ok("{\"ok\":false,\"error\":\""
                    + JsonUtil.esc(sr.error) + "\"}");
        }

        synchronized (stateLock) {
            running = true;
            phase = "SEARCHING";
            lastEvent = "Looking down for the " + ballColor.label.toLowerCase(Locale.US) + " ball...";
            latestDet = SoccerBallLogic.BallDetection.none();
            latestFeet = SoccerBallLogic.FeetDetection.fallback(DETECT_W);
            lastMeasuredGapCm = -1f;
            pendingCloseVerify = false;
            consecutiveCloseVerifySteps = 0;
            needsBendOnSight = true;
            farChaseSuppressBendUntilMs = 0L;
            consecutiveBallFrames = 0;
            consecutiveMissFrames = 0;
            sawBallWhileChasing = false;
            lastChaseSawBallAtMs = 0L;
            lastBallSeenAtMs = 0L;
            currentHeadPan = WalkFollower.PAN_HOME;
            lostBallSearchStep = 0;
            kickRecheckDone = false;
            visionThread = new Thread(new Runnable() {
                @Override public void run() { runVisionLoop(); }
            }, "Alpha2SoccerVision");
            visionThread.setDaemon(true);
            visionThread.start();

            controlThread = new Thread(new Runnable() {
                @Override public void run() { runControlLoop(); }
            }, "Alpha2SoccerLoop");
            controlThread.setDaemon(true);
            controlThread.start();
        }
        try { ledCenter.setSoccerRunHeadLed(true); } catch (Throwable ignored) {}
        Log.i(TAG, "Soccer started: color=" + ballColor.id + " walkMode=" + soccerWalkMode);
        return HttpServer.ApiResponse.ok(statusJson());
    }

    /** HTTP handler for {@code games/soccer/led?enabled=true|false} when the Soccer card opens/closes. */
    public HttpServer.ApiResponse ledResponse(Map<String, String> query) {
        boolean enabled = ApiValidator.requireBoolean(query, "enabled");
        if (MotionLock.isFull() && enabled) {
            return HttpServer.ApiResponse.ok("{\"ok\":true,\"enabled\":false,\"cardEnabled\":false,\"locked\":true}");
        }
        try {
            if (ledCenter != null) {
                ledCenter.setSoccerCardHeadLed(enabled);
            }
        } catch (Throwable t) {
            Log.w(TAG, "setSoccerCardHeadLed failed: " + t.getMessage());
        }
        boolean active = ledCenter != null && ledCenter.isSoccerHeadActive();
        return HttpServer.ApiResponse.ok("{\"ok\":true,\"enabled\":" + active
                + ",\"cardEnabled\":" + enabled + "}");
    }

    public synchronized HttpServer.ApiResponse stop() {
        stopInternal("Soccer stopped.");
        return HttpServer.ApiResponse.ok(statusJson());
    }

    public void shutdown() {
        shutdownRequested = true;
        try { if (ledCenter != null) ledCenter.setSoccerCardHeadLed(false); } catch (Throwable ignored) {}
        stopInternal("Shutdown");
    }

    public void stopInternal(String reason) {
        stopInternalImpl(reason, true);
    }

    /** #1 priority Slacken Servos stop: halts soccer immediately without sending any stand-up pose. */
    public void stopInternalWithoutStandUp(String reason) {
        stopInternalImpl(reason, false);
    }

    private void stopInternalImpl(String reason, boolean standUpAfter) {
        Thread vThread;
        Thread cThread;
        synchronized (stateLock) {
            boolean wasRunning = running;
            running = false;
            phase = "IDLE";
            if (reason != null && !reason.isEmpty()) {
                lastEvent = reason;
            }
            if (subscribed) {
                try { cameraController.unsubscribe(frameListener); } catch (Throwable ignored) {}
                subscribed = false;
            }
            vThread = visionThread;
            cThread = controlThread;
            visionThread = null;
            controlThread = null;
            if (!wasRunning && vThread == null && cThread == null) {
                return;
            }
        }
        synchronized (frameLock) {
            pendingJpeg = null;
            frameLock.notifyAll();
        }
        if (vThread != null) vThread.interrupt();
        if (cThread != null) cThread.interrupt();
        try { ubxPlayer.setForcedHeadTiltDeg(-1); } catch (Throwable ignored) {}
        try { walkCenter.setGazeOffset(0.0, 0.0); } catch (Throwable ignored) {}
        try { walkCenter.release(); } catch (Throwable ignored) {}
        try { ubxPlayer.stop(); } catch (Throwable ignored) {}
        try { ledCenter.setSoccerRunHeadLed(false); } catch (Throwable ignored) {}
        try {
            if (standUpAfter && actionDirect != null && !isSlackened() && !MotionLock.isLocked()) {
                actionDirect.standUp();
            }
        } catch (Throwable ignored) {}
        try { cameraController.stopIfIdle(); } catch (Throwable ignored) {}
        Log.i(TAG, "Soccer stopped: " + reason);
    }

    public HttpServer.ApiResponse statusResponse() {
        return HttpServer.ApiResponse.ok(statusJson());
    }

    public String statusJson() {
        SoccerBallLogic.BallDetection d = latestDet;
        SoccerBallLogic.FeetDetection f = latestFeet;
        boolean fresh = running && d != null && d.found
                && (System.currentTimeMillis() - lastBallSeenAtMs) <= BALL_FRESH_MS;
        boolean feetOk = running && f != null && f.foundAny;
        float liveGap = lastMeasuredGapCm;
        boolean kickReady = false;
        if (fresh && feetOk) {
            float refToeY = f.toeLineY;
            if (f.foundLeft && f.foundRight) {
                refToeY = (Math.abs(d.fx - f.leftCenterX) <= Math.abs(d.fx - f.rightCenterX))
                        ? f.leftToeY : f.rightToeY;
            } else if (f.foundLeft) {
                refToeY = f.leftToeY;
            } else if (f.foundRight) {
                refToeY = f.rightToeY;
            }
            liveGap = Math.max(0f, ((refToeY - d.bottomY) * lastFrameH) / Math.max(1.0f, f.pixelsPerCm));
            kickReady = (liveGap <= SoccerBallLogic.MAX_KICK_GAP_CM);
        }
        return "{\"ok\":true"
                + ",\"running\":" + running
                + ",\"phase\":\"" + JsonUtil.esc(phase) + "\""
                + ",\"color\":\"" + JsonUtil.esc(ballColor.id) + "\""
                + ",\"colorLabel\":\"" + JsonUtil.esc(ballColor.label) + "\""
                + ",\"colorHex\":\"" + JsonUtil.esc(ballColor.hex) + "\""
                + ",\"walkMode\":\"" + JsonUtil.esc(soccerWalkMode) + "\""
                + ",\"fastStaticEffective\":" + fastStaticEffective
                + ",\"found\":" + fresh
                + ",\"x0\":" + String.format(Locale.US, "%.4f", fresh ? d.x0 : 0f)
                + ",\"y0\":" + String.format(Locale.US, "%.4f", fresh ? d.y0 : 0f)
                + ",\"x1\":" + String.format(Locale.US, "%.4f", fresh ? d.x1 : 0f)
                + ",\"y1\":" + String.format(Locale.US, "%.4f", fresh ? d.y1 : 0f)
                + ",\"fx\":" + String.format(Locale.US, "%.4f", fresh ? d.fx : -1f)
                + ",\"fy\":" + String.format(Locale.US, "%.4f", fresh ? d.fy : -1f)
                + ",\"fw\":" + String.format(Locale.US, "%.4f", fresh ? d.fw : 0f)
                + ",\"fh\":" + String.format(Locale.US, "%.4f", fresh ? d.fh : 0f)
                + ",\"bottomY\":" + String.format(Locale.US, "%.4f", fresh ? d.bottomY : 0f)
                + ",\"coverage\":" + String.format(Locale.US, "%.4f", fresh ? d.coverage : 0f)
                + ",\"pixels\":" + (fresh ? d.pixels : 0)
                + ",\"kickCount\":" + kickCount
                + ",\"lastKickLeg\":\"" + JsonUtil.esc(lastKickLeg) + "\""
                + ",\"feetFound\":" + feetOk
                + ",\"footLeftFound\":" + (feetOk && f.foundLeft)
                + ",\"footLeftX0\":" + String.format(Locale.US, "%.4f", (feetOk && f.foundLeft) ? f.leftX0 : 0f)
                + ",\"footLeftY0\":" + String.format(Locale.US, "%.4f", (feetOk && f.foundLeft) ? f.leftY0 : 0f)
                + ",\"footLeftX1\":" + String.format(Locale.US, "%.4f", (feetOk && f.foundLeft) ? f.leftX1 : 0f)
                + ",\"footLeftY1\":" + String.format(Locale.US, "%.4f", (feetOk && f.foundLeft) ? f.leftY1 : 0f)
                + ",\"footRightFound\":" + (feetOk && f.foundRight)
                + ",\"footRightX0\":" + String.format(Locale.US, "%.4f", (feetOk && f.foundRight) ? f.rightX0 : 0f)
                + ",\"footRightY0\":" + String.format(Locale.US, "%.4f", (feetOk && f.foundRight) ? f.rightY0 : 0f)
                + ",\"footRightX1\":" + String.format(Locale.US, "%.4f", (feetOk && f.foundRight) ? f.rightX1 : 0f)
                + ",\"footRightY1\":" + String.format(Locale.US, "%.4f", (feetOk && f.foundRight) ? f.rightY1 : 0f)
                + ",\"toeLineY\":" + String.format(Locale.US, "%.4f", feetOk ? f.toeLineY : -1f)
                + ",\"gapCm\":" + String.format(Locale.US, "%.1f", liveGap)
                + ",\"kickReady\":" + kickReady
                + ",\"headTiltDeg\":" + SoccerBallLogic.SOCCER_LOOK_DOWN_TILT
                + ",\"lastEvent\":\"" + JsonUtil.esc(lastEvent) + "\""
                + "}";
    }

    // ---- Background Vision Thread (decodes ~12fps downscaled 160x120 HSV ball frames) ----

    private void runVisionLoop() {
        while (running && !shutdownRequested && !Thread.currentThread().isInterrupted()) {
            byte[] jpeg;
            synchronized (frameLock) {
                while (running && !shutdownRequested && pendingJpeg == null) {
                    try {
                        frameLock.wait(250L);
                    } catch (InterruptedException ie) {
                        return;
                    }
                }
                if (!running || shutdownRequested) return;
                jpeg = pendingJpeg;
                pendingJpeg = null;
            }
            if (jpeg == null || !decodeInFlight.compareAndSet(false, true)) continue;
            try {
                processCameraFrame(jpeg);
            } catch (Throwable t) {
                Log.w(TAG, "Vision frame error: " + t.getMessage());
            } finally {
                decodeInFlight.set(false);
            }
        }
    }

    private void processCameraFrame(byte[] jpeg) {
        BitmapFactory.Options bounds = new BitmapFactory.Options();
        bounds.inJustDecodeBounds = true;
        BitmapFactory.decodeByteArray(jpeg, 0, jpeg.length, bounds);
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return;

        int sample = 1;
        while ((bounds.outWidth / (sample * 2)) >= DETECT_W) {
            sample *= 2;
        }
        BitmapFactory.Options opts = new BitmapFactory.Options();
        opts.inSampleSize = sample;
        opts.inPreferredConfig = Bitmap.Config.ARGB_8888;
        Bitmap decoded = BitmapFactory.decodeByteArray(jpeg, 0, jpeg.length, opts);
        if (decoded == null) return;

        Bitmap scaled = decoded;
        try {
            int dw = decoded.getWidth();
            int dh = decoded.getHeight();
            int tw = DETECT_W;
            int th = Math.max(60, Math.round(dh * (tw / (float) Math.max(1, dw))));
            if (dw != tw || dh != th) {
                scaled = Bitmap.createScaledBitmap(decoded, tw, th, false);
            }
            int w = scaled.getWidth();
            int h = scaled.getHeight();
            int n = w * h;
            if (pxBuf.length < n) {
                pxBuf = new int[n];
                maskBuf = new boolean[n];
                feetMaskBuf = new boolean[n];
            }
            lastFrameW = w;
            lastFrameH = h;
            scaled.getPixels(pxBuf, 0, w, 0, 0, w, h);

            SoccerBallLogic.BallDetection prev = latestDet;
            boolean hasPrev = prev != null && prev.found
                    && (System.currentTimeMillis() - lastBallSeenAtMs) <= 650L;
            SoccerBallLogic.BallDetection rawDet = SoccerBallLogic.detectBall(
                    pxBuf, w, h, ballColor,
                    hasPrev ? prev.fx : 0.5f,
                    hasPrev ? prev.fy : 0.5f,
                    hasPrev, maskBuf, scratch);

            // Light EMA smoothing when ball moves < 14% of frame so the reticle locks smoothly with zero jitter,
            // while snapping instantaneously if the ball rolls fast or the robot turns!
            SoccerBallLogic.BallDetection det = rawDet;
            if (rawDet.found && hasPrev) {
                float jump = Math.max(Math.abs(rawDet.fx - prev.fx), Math.abs(rawDet.fy - prev.fy));
                if (jump < 0.14f) {
                    float a = 0.65f;
                    float ia = 1.0f - a;
                    float sx0 = a * rawDet.x0 + ia * prev.x0;
                    float sy0 = a * rawDet.y0 + ia * prev.y0;
                    float sx1 = a * rawDet.x1 + ia * prev.x1;
                    float sy1 = a * rawDet.y1 + ia * prev.y1;
                    float sfx = a * rawDet.fx + ia * prev.fx;
                    float sfy = a * rawDet.fy + ia * prev.fy;
                    det = new SoccerBallLogic.BallDetection(
                            true, sx0, sy0, sx1, sy1, sfx, sfy,
                            Math.max(0.01f, sx1 - sx0), Math.max(0.01f, sy1 - sy0),
                            sy1, rawDet.coverage, rawDet.pixels);
                }
            }

            // Detect Alpha2's two white rounded-rectangle feet on EVERY soccer frame (< 1ms on 160x120)
            // BEFORE publishing latestDet so both the control loop and live reticle overlay stay synchronized!
            latestFeet = SoccerBallLogic.detectWhiteFeet(
                    pxBuf, w, h, maskBuf, feetMaskBuf, scratch);

            latestDet = det;
            if (det.found) {
                lastBallSeenAtMs = System.currentTimeMillis();
                consecutiveBallFrames++;
                consecutiveMissFrames = 0;
                lastSeenLeft = det.fx < 0.50f;
            } else {
                consecutiveBallFrames = 0;
                consecutiveMissFrames++;
            }
        } finally {
            if (scaled != decoded) {
                try { scaled.recycle(); } catch (Throwable ignored) {}
            }
            try { decoded.recycle(); } catch (Throwable ignored) {}
        }
    }

    // ---- Autonomous Soccer Control Loop ----

    private boolean isFallBusy() {
        // Active kicks hold KickLock + posture guard and are never aborted by accelerometer checks
        if (kickInProgress) return false;
        return isSlackened();
    }

    private void lookDownNow(int moveMs) {
        if (ubxApi == null || isSlackened()) return;
        try {
            int pan = SoccerBallLogic.clampSoccerPan(currentHeadPan);
            int tilt = SoccerBallLogic.clampSoccerTilt(SoccerBallLogic.SOCCER_LOOK_DOWN_TILT);
            ubxApi.servoSendOneCode(WalkFollower.PAN_ID, pan, moveMs);
            ubxApi.servoSendOneCode(WalkFollower.TILT_ID, tilt, moveMs);
        } catch (Throwable ignored) {}
    }

    /** Pan-only head lock-on: tracks ball X within safe endstops (100-140) while keeping tilt locked. */
    private void trackHeadPanOnly(SoccerBallLogic.BallDetection det) {
        if (ubxApi == null || det == null || !det.found || isSlackened()) return;
        float dx = det.fx - 0.50f;
        if (Math.abs(dx) <= 0.06f) return;
        int step = Math.round(dx * 16.0f);
        if (step == 0) step = (dx > 0f) ? 1 : -1;
        int nextPan = SoccerBallLogic.clampSoccerPan(currentHeadPan + step);
        if (nextPan == currentHeadPan) return;
        currentHeadPan = nextPan;
        if (walkCenter != null && walkCenter.isWalking() && ubxPlayer != null && ubxPlayer.isWalkImproved()) {
            try {
                walkCenter.setGazeOffset(nextPan - WalkFollower.PAN_HOME,
                        SoccerBallLogic.SOCCER_GAZE_TILT_OFFSET_DEG);
            } catch (Throwable ignored) {}
            return;
        }
        int tilt = SoccerBallLogic.clampSoccerTilt(SoccerBallLogic.SOCCER_LOOK_DOWN_TILT);
        try {
            ubxApi.servoSendOneCode(WalkFollower.PAN_ID, nextPan, 140);
            ubxApi.servoSendOneCode(WalkFollower.TILT_ID, tilt, 140);
        } catch (Throwable ignored) {}
    }

    private boolean isBallFreshAndConfident() {
        SoccerBallLogic.BallDetection d = latestDet;
        if (d == null || !d.found) return false;
        long age = System.currentTimeMillis() - lastBallSeenAtMs;
        if (age > BALL_FRESH_MS) return false;
        return consecutiveBallFrames >= 2 || d.pixels >= 70;
    }

    private boolean waitForWalkStop(long maxWaitMs) {
        long deadline = System.currentTimeMillis() + maxWaitMs;
        while (running && !shutdownRequested && walkCenter.isWalking()
                && System.currentTimeMillis() < deadline) {
            if (!sleepInterruptibly(80)) return false;
        }
        return sleepInterruptibly(140);
    }

    private boolean sleepInterruptibly(long ms) {
        if (ms <= 0) return running && !shutdownRequested;
        long deadline = System.currentTimeMillis() + ms;
        while (running && !shutdownRequested) {
            long rem = deadline - System.currentTimeMillis();
            if (rem <= 0) return true;
            try {
                Thread.sleep(Math.min(rem, 60L));
            } catch (InterruptedException ie) {
                return false;
            }
        }
        return false;
    }

    private void runControlLoop() {
        try {
            // Lock head downward during ALL .ubx turns from the very first millisecond!
            ubxPlayer.setForcedHeadTiltDeg(SoccerBallLogic.SOCCER_LOOK_DOWN_TILT);
            try { ledCenter.setSoccerRunHeadLed(true); } catch (Throwable ignored) {}
            lookDownNow(320);
            if (!sleepInterruptibly(380)) return;

            while (running && !shutdownRequested && !Thread.currentThread().isInterrupted()) {
                if (MotionLock.isLocked()) {
                    stopInternal("Low battery motion lock — paused soccer.");
                    break;
                }
                if (isSlackened()) {
                    stopInternalWithoutStandUp("Servos slackened — stopped soccer.");
                    break;
                }

                // After a proportional close-in walk or turn from a previous bend check,
                // IMMEDIATELY bend down deeply (+48 deg) again to verify ball is <= 2.0 cm from the white toes!
                if (pendingCloseVerify) {
                    pendingCloseVerify = false;
                    if (consecutiveCloseVerifySteps < 12) {
                        executeBendDownBallCheck(null);
                        continue;
                    } else {
                        consecutiveCloseVerifySteps = 0;
                        needsBendOnSight = true;
                    }
                }

                // Read live ball state (tolerate brief 6-frame walk-sway flicker while actively striding!)
                SoccerBallLogic.BallDetection det = latestDet;
                boolean lostWhileWalking = "CHASING".equals(phase) && consecutiveMissFrames >= 7;
                boolean fresh = !lostWhileWalking && isBallFreshAndConfident();
                SoccerBallLogic.BallDetection effectiveDet = fresh ? det : SoccerBallLogic.BallDetection.none();
                int sonarCm = (sonarCenter != null) ? sonarCenter.getSonarDistanceCm() : -1;

                // If we spotted the ball color cleanly and haven't done a bent-down precision lock yet
                // (or our far-ball walk window expired / ball entered lower zone), BEND DOWN RIGHT AWAY!
                long nowMs = System.currentTimeMillis();
                if (fresh) {
                    lostBallSearchStep = 0;
                    trackHeadPanOnly(effectiveDet);
                }
                if (fresh && (needsBendOnSight
                        || (farChaseSuppressBendUntilMs > 0L && nowMs >= farChaseSuppressBendUntilMs)
                        || effectiveDet.fy >= 0.72f || effectiveDet.bottomY >= 0.85f)) {
                    needsBendOnSight = false;
                    farChaseSuppressBendUntilMs = 0L;
                    sawBallWhileChasing = false;
                    executeBendDownBallCheck(effectiveDet);
                    continue;
                }

                // ONLY trigger bend-down on lost-while-chasing if the ball disappeared near the lower edge
                if (!fresh && sawBallWhileChasing
                        && (nowMs - lastChaseSawBallAtMs) <= 2_500L) {
                    sawBallWhileChasing = false;
                    if (lastChaseBallFy >= 0.60f || lastChaseBallBottomY >= 0.76f) {
                        executeBendDownBallCheck(null);
                        continue;
                    }
                }

                SoccerBallLogic.SoccerAction act = SoccerBallLogic.decideAction(
                        effectiveDet, sonarCm, lastSeenLeft, preferLeftOnCenter);

                switch (act) {
                    case BEND_CHECK_FEET: {
                        sawBallWhileChasing = false;
                        executeBendDownBallCheck(effectiveDet);
                        break;
                    }

                    case KICK_LEFT:
                    case KICK_RIGHT: {
                        boolean useLeft = (act == SoccerBallLogic.SoccerAction.KICK_LEFT);
                        preferLeftOnCenter = !useLeft;
                        pendingCloseVerify = false;
                        consecutiveCloseVerifySteps = 0;
                        needsBendOnSight = true;
                        farChaseSuppressBendUntilMs = 0L;
                        executeSoccerKick(useLeft);
                        break;
                    }

                    case CHASE_FORWARD: {
                        phase = "CHASING";
                        sawBallWhileChasing = true;
                        lastChaseSawBallAtMs = System.currentTimeMillis();
                        lastChaseBallFy = effectiveDet.fy;
                        lastChaseBallBottomY = effectiveDet.bottomY;
                        boolean fastNow = SoccerBallLogic.resolveFastStatic(
                                soccerWalkMode, true, effectiveDet.fy, effectiveDet.coverage);
                        fastStaticEffective = fastNow;
                        String styleLabel = fastNow ? "Fast Static" : "Slow Accel";
                        lastEvent = "Walking to " + ballColor.label.toLowerCase(Locale.US)
                                + " ball (" + styleLabel + ") — x=" + Math.round(effectiveDet.fx * 100)
                                + "% y=" + Math.round(effectiveDet.fy * 100) + "%";

                        boolean started = walkCenter.holdLocalWithFastOverride(1.0f, false, fastNow);
                        if (!started) {
                            Log.w(TAG, "holdLocalWithFastOverride returned false, retrying after ubxPlayer.stop()");
                            try { ubxPlayer.stop(); } catch (Throwable ignored) {}
                            walkCenter.holdLocalWithFastOverride(1.0f, false, fastNow);
                        }
                        walkCenter.setGazeOffset(currentHeadPan - WalkFollower.PAN_HOME,
                                SoccerBallLogic.SOCCER_GAZE_TILT_OFFSET_DEG);
                        if (!sleepInterruptibly(100)) break;
                        break;
                    }

                    case STEER_LEFT:
                    case STEER_RIGHT: {
                        boolean turnLeft = (act == SoccerBallLogic.SoccerAction.STEER_LEFT);
                        phase = "ALIGNING";
                        lastEvent = "Aligning " + (turnLeft ? "left" : "right")
                                + " toward the " + ballColor.label.toLowerCase(Locale.US) + " ball...";
                        stopWalkingIfActive();
                        if (!running || shutdownRequested || isFallBusy()) continue;

                        executeResponsiveTurn(turnLeft, true);
                        needsBendOnSight = true;
                        break;
                    }

                    case SEARCH_TURN_LEFT:
                    case SEARCH_TURN_RIGHT:
                    default: {
                        // Exact lost-ball search sequence:
                        //   0: BEND, 1: LEFT, 2: BEND, 3: RIGHT, 4: RIGHT, 5: BEND, then loop (RIGHT, BEND)
                        phase = "SEARCHING";
                        sawBallWhileChasing = false;
                        pendingCloseVerify = false;
                        consecutiveCloseVerifySteps = 0;
                        kickRecheckDone = false;
                        needsBendOnSight = true;
                        farChaseSuppressBendUntilMs = 0L;
                        stopWalkingIfActive();
                        if (!running || shutdownRequested || isFallBusy()) continue;

                        int step = lostBallSearchStep;
                        boolean doBend = (step == 0 || step == 2 || step == 5)
                                || (step > 5 && ((step - 6) % 2 == 1));
                        boolean turnLeft = (step == 1);
                        lostBallSearchStep++;

                        if (doBend) {
                            lastEvent = "Lost ball search — bending down to check feet...";
                            executeBendDownBallCheck(null);
                        } else {
                            lastEvent = "Lost ball search — turning " + (turnLeft ? "left" : "right")
                                    + " (step " + (step + 1) + ")...";
                            executeResponsiveTurn(turnLeft, false);
                        }
                        break;
                    }
                }
            }
        } finally {
            try { ubxPlayer.setForcedHeadTiltDeg(-1); } catch (Throwable ignored) {}
            try { walkCenter.setGazeOffset(0.0, 0.0); } catch (Throwable ignored) {}
            try { walkCenter.release(); } catch (Throwable ignored) {}
            try { ubxPlayer.stop(); } catch (Throwable ignored) {}
            try { ledCenter.setSoccerRunHeadLed(false); } catch (Throwable ignored) {}
        }
    }

    private void stopWalkingIfActive() {
        if (walkCenter.isWalking()) {
            try { walkCenter.setGazeOffset(0.0, SoccerBallLogic.SOCCER_GAZE_TILT_OFFSET_DEG); } catch (Throwable ignored) {}
            try { walkCenter.release(); } catch (Throwable ignored) {}
            waitForWalkStop(2400L);
            lookDownNow(200);
        }
    }

    /**
     * Executes a turn step while keeping head tilted DOWN (140 deg) and polling live camera frames
     * every 70 ms!
     * <ul>
     *   <li>In search mode ({@code aligning == false}): stops turning the INSTANT the ball color
     *       is spotted so the robot immediately chases it without overshooting!</li>
     *   <li>In align mode ({@code aligning == true}): stops turning the INSTANT the ball enters
     *       the forward chase corridor ({@code 0.36..0.64})!</li>
     * </ul>
     */
    private void executeResponsiveTurn(boolean turnLeft, boolean aligning) {
        executeResponsiveTurn(turnLeft, aligning, aligning ? 1400L : 2500L);
    }

    private void executeResponsiveTurn(boolean turnLeft, boolean aligning, long maxTurnMs) {
        ubxPlayer.setForcedHeadTiltDeg(SoccerBallLogic.SOCCER_LOOK_DOWN_TILT);
        lookDownNow(200);
        String turnAct = turnLeft ? WalkFollower.DEFAULT_WALK_LEFT : WalkFollower.DEFAULT_WALK_RIGHT;
        try {
            actionDirect.playActionDirect(turnAct);
        } catch (Throwable ignored) {}

        long deadline = System.currentTimeMillis() + maxTurnMs;
        boolean interruptedEarly = false;

        while (running && !shutdownRequested && !isFallBusy() && System.currentTimeMillis() < deadline) {
            if (!sleepInterruptibly(70)) return;
            if (isBallFreshAndConfident()) {
                SoccerBallLogic.BallDetection d = latestDet;
                if (!aligning) {
                    // Found the ball while searching — STOP TURNING IMMEDIATELY and chase!
                    lastEvent = "Spotted the " + ballColor.label.toLowerCase(Locale.US)
                            + " ball! Stopping turn to chase!";
                    interruptedEarly = true;
                    break;
                } else {
                    // Aligning: stop as soon as ball is centered enough to walk straight at it
                    boolean centered = turnLeft ? (d.fx >= 0.38f) : (d.fx <= 0.62f);
                    if (centered) {
                        interruptedEarly = true;
                        break;
                    }
                }
            }
            if (actionDirect != null && !actionDirect.isPlaying()) {
                break;
            }
        }

        try {
            ubxPlayer.stop();
        } catch (Throwable ignored) {}

        // Immediately plant both feet in balanced upright ready stance while keeping head aimed DOWN!
        // Never use stopActionWithRecovery() here — that plays a slow squat-and-stand UBX animation
        // that would delay chasing and fight ImprovedGaitWalker.
        sendSoccerReadyPose(260);
        // Brief clear-frame settle pause (shorter when ball already spotted so chase starts snappy!)
        sleepInterruptibly(interruptedEarly ? 240L : 280L);
    }

    /**
     * Balanced upright Alpha2 boot stand pose with head centered and tilted DOWN (140 deg)
     * so transitions between turns, chases, and kicks stay rock-solid and never lose sight of the ball.
     */
    private void sendSoccerReadyPose(int moveMs) {
        if (ubxApi == null || MotionLock.isLocked() || isSlackened()) return;
        int[] pose = {
                120, 205, 120, 120, 35, 120, 120, 63, 145, 135,
                120, 120, 177, 95, 105, 120, 120, 120,
                SoccerBallLogic.clampSoccerPan(WalkFollower.PAN_HOME),
                SoccerBallLogic.clampSoccerTilt(SoccerBallLogic.SOCCER_LOOK_DOWN_TILT)
        };
        try {
            ubxApi.sendPose20(pose, moveMs);
        } catch (Throwable ignored) {}
    }

    /**
     * Deeply bends Alpha2 forward (+48 deg torso pitch with full counterweight arms back and 155 deg
     * head tilt — URDF-verified flat-sole COM so it NEVER falls!) every time the ball color is
     * spotted or approached, measuring the exact centimeter distance from Alpha2's two white
     * rounded-rectangle feet to the ball using multi-frame settled median sampling!
     *
     * <ul>
     *   <li>If the ball is confirmed within {@link SoccerBallLogic#MAX_KICK_GAP_CM} ({@code <= 2.0 cm},
     *       tuned for Alpha2's ~2-inch real kick reach!) AND directly in front of the nearest white
     *       foot: stands cleanly up and immediately KICKS!</li>
     *   <li>If the ball is off-axis: performs a normal walking turn
     *       ({@link #executeResponsiveTurn(boolean, boolean)}) and re-checks alignment.</li>
     *   <li>If the ball is straight ahead but {@code > 2.0 cm} away: walks forward for the
     *       6&times; Fast / 12&times; Slow centimeter duration
     *       ({@link SoccerBallLogic#computeCloseInWalkMs(float, boolean)}) with live camera
     *       drift/overshoot guards, stops, and bends down AGAIN to verify {@code <= 2.0 cm}!</li>
     *   <li>If the ball was seen far ahead in the upper upright screen ({@code preBendBall.fy < 0.72})
     *       and sits above the bent-down FOV: stands up and actively walks toward it with live
     *       upright tracking for up to 4.5 s (or until it enters the lower zone), then bends down again!</li>
     * </ul>
     */
    private void executeBendDownBallCheck(SoccerBallLogic.BallDetection preBendBall) {
        stopWalkingIfActive();
        if (!running || shutdownRequested || isFallBusy() || MotionLock.isLocked()) return;

        phase = "BENDING_TO_FIND";
        lastEvent = "Bending down deeply to lock ball & white feet distance...";

        SoccerBallLogic.BallDetection foundDet = null;
        SoccerBallLogic.FeetDetection foundFeet = null;
        int foundPan = 120;

        FallRecoveryCenter frc = fallRecoveryCenter;
        if (frc != null) {
            try { frc.setIntentionalPostureGuard(true); } catch (Throwable ignored) {}
        }
        try {
            // 1) Smooth 2-stage URDF-balanced deep forward bend (+32 deg mid -> +48 deg deep foot gaze)
            if (ubxApi != null) {
                try { ubxApi.sendPose20(AutonomousLifeChoreographer.buildSoccerFootBendPose(0, 120), 480); } catch (Throwable ignored) {}
            }
            if (!sleepInterruptibly(500L) || isFallBusy()) return;

            int[] scanPans = { 120, 100, 140 };
            int[] scanMoveMs = { 660, 360, 440 };
            long[] scanPollMs = { 620L, 420L, 420L };

            for (int idx = 0; idx < scanPans.length && running && !shutdownRequested && !isFallBusy(); idx++) {
                int pan = scanPans[idx];
                if (ubxApi != null) {
                    try {
                        ubxApi.sendPose20(AutonomousLifeChoreographer.buildSoccerFootBendPose(1, pan), scanMoveMs[idx]);
                    } catch (Throwable ignored) {}
                }
                if (!sleepInterruptibly(scanMoveMs[idx] + 120L) || isFallBusy()) break;

                // Require brand-new frames captured AFTER the torso & head settle at +48 deg deep bend!
                latestDet = SoccerBallLogic.BallDetection.none();
                latestFeet = SoccerBallLogic.FeetDetection.fallback(lastFrameW);
                consecutiveBallFrames = 0;
                consecutiveMissFrames = 0;

                // Multi-frame settled sampling (collect up to 3 fresh detections & pick median bottomY)
                SoccerBallLogic.BallDetection[] samples = new SoccerBallLogic.BallDetection[3];
                int sampleCount = 0;
                long lastCapturedBallTs = 0L;
                SoccerBallLogic.FeetDetection bestFeetThisPan = null;
                long deadline = System.currentTimeMillis() + scanPollMs[idx];
                while (running && !shutdownRequested && !isFallBusy() && System.currentTimeMillis() < deadline) {
                    if (!sleepInterruptibly(50L)) break;
                    SoccerBallLogic.FeetDetection curFeet = latestFeet;
                    if (curFeet != null && curFeet.foundAny) {
                        if (bestFeetThisPan == null
                                || ((curFeet.foundLeft && curFeet.foundRight)
                                && !(bestFeetThisPan.foundLeft && bestFeetThisPan.foundRight))) {
                            bestFeetThisPan = curFeet;
                        }
                    }
                    long ts = lastBallSeenAtMs;
                    SoccerBallLogic.BallDetection curBall = latestDet;
                    if (curBall != null && curBall.found && ts > lastCapturedBallTs
                            && (System.currentTimeMillis() - ts) <= BALL_FRESH_MS) {
                        lastCapturedBallTs = ts;
                        samples[sampleCount++] = curBall;
                        if (sampleCount >= 3) break;
                    }
                }
                if (sampleCount > 0) {
                    if (sampleCount == 3) {
                        // Sort 3 samples by bottomY to pick the rock-solid median frame
                        if (samples[0].bottomY > samples[1].bottomY) {
                            SoccerBallLogic.BallDetection tmp = samples[0]; samples[0] = samples[1]; samples[1] = tmp;
                        }
                        if (samples[1].bottomY > samples[2].bottomY) {
                            SoccerBallLogic.BallDetection tmp = samples[1]; samples[1] = samples[2]; samples[2] = tmp;
                        }
                        if (samples[0].bottomY > samples[1].bottomY) {
                            SoccerBallLogic.BallDetection tmp = samples[0]; samples[0] = samples[1]; samples[1] = tmp;
                        }
                        foundDet = samples[1];
                    } else {
                        foundDet = samples[sampleCount - 1];
                    }
                    foundFeet = (bestFeetThisPan != null) ? bestFeetThisPan : latestFeet;
                    foundPan = pan;
                    break;
                }
            }

            // 2) Smoothly stand back up (+48 deg deep -> +32 deg mid -> upright Soccer ready at 155 deg)
            if (running && !shutdownRequested && !isFallBusy() && !MotionLock.isLocked()) {
                if (ubxApi != null) {
                    try { ubxApi.sendPose20(AutonomousLifeChoreographer.buildSoccerFootBendPose(2, 120), 480); } catch (Throwable ignored) {}
                }
                if (!sleepInterruptibly(500L) || isFallBusy()) return;
                sendSoccerReadyPose(440);
                if (!sleepInterruptibly(460L) || isFallBusy()) return;
            } else {
                return;
            }
        } finally {
            if (frc != null) {
                try { frc.setIntentionalPostureGuard(false); } catch (Throwable ignored) {}
            }
        }

        // 3) Measure exact centimeter distance from white feet to ball & decide kick / walk turn / 6x walk!
        SoccerBallLogic.BentDownDecision dec = SoccerBallLogic.decideBentDownAction(
                foundDet, foundFeet, foundPan, lastFrameW, lastFrameH, preferLeftOnCenter);
        lastMeasuredGapCm = dec.gapCm;

        if (dec.action == null) {
            pendingCloseVerify = false;
            consecutiveCloseVerifySteps = 0;
            kickRecheckDone = false;
            // Smart Far-Ball Fallback: if the ball was just spotted in the upper/mid upright frame
            // (so it was beyond the +48 deg bent-down FOV!), walk toward it cleanly instead of spinning away!
            if (preBendBall != null && preBendBall.found && preBendBall.fy < 0.75f) {
                float dx = preBendBall.fx - 0.50f;
                if (Math.abs(dx) > 0.14f) {
                    boolean turnLeft = (dx < 0f);
                    phase = "ALIGNING";
                    lastEvent = "Ball is farther ahead — turning "
                            + (turnLeft ? "left" : "right") + " before walking to it!";
                    executeResponsiveTurn(turnLeft, true);
                }
                farChaseSuppressBendUntilMs = System.currentTimeMillis() + 4500L;
                needsBendOnSight = false;
                sawBallWhileChasing = true;
                lastChaseSawBallAtMs = System.currentTimeMillis();
                lastChaseBallFy = preBendBall.fy;
                lastChaseBallBottomY = preBendBall.bottomY;
                lastEvent = "Ball confirmed farther ahead — walking toward it before next foot check!";
                return;
            }
            needsBendOnSight = true;
            lastEvent = "Ball wasn't near feet — continuing lost-ball search...";
            return;
        }

        String refLabel = dec.usedWhiteFeet ? "white feet" : "toes";
        switch (dec.action) {
            case KICK_LEFT:
            case KICK_RIGHT: {
                // Single-pass bend-down re-check at <= 4.0 cm before firing kick!
                if (!kickRecheckDone) {
                    kickRecheckDone = true;
                    pendingCloseVerify = true;
                    consecutiveCloseVerifySteps++;
                    lastEvent = String.format(Locale.US,
                            "Ball at %.1f cm (<= %.1f cm) — single-pass bend re-check before kicking!",
                            dec.gapCm, SoccerBallLogic.MAX_KICK_GAP_CM);
                    Log.i(TAG, lastEvent);
                    break;
                }
                kickRecheckDone = false;
                boolean useLeft = (dec.action == SoccerBallLogic.SoccerAction.KICK_LEFT);
                preferLeftOnCenter = !useLeft;
                pendingCloseVerify = false;
                consecutiveCloseVerifySteps = 0;
                needsBendOnSight = true;
                farChaseSuppressBendUntilMs = 0L;
                lostBallSearchStep = 0;
                lastEvent = String.format(Locale.US,
                        "Ball confirmed %.1f cm from %s (<= %.1f cm!) — KICKING with %s leg!",
                        dec.gapCm, refLabel, SoccerBallLogic.MAX_KICK_GAP_CM, useLeft ? "left" : "right");
                Log.i(TAG, lastEvent);
                executeSoccerKick(useLeft);
                break;
            }
            case STEER_LEFT:
            case STEER_RIGHT: {
                kickRecheckDone = false;
                boolean turnLeft = (dec.action == SoccerBallLogic.SoccerAction.STEER_LEFT);
                phase = "ALIGNING";
                lastEvent = String.format(Locale.US,
                        "Ball is %.1f cm from %s — turning %s to face ball before re-checking!",
                        dec.gapCm, refLabel, turnLeft ? "left" : "right");
                Log.i(TAG, lastEvent);
                executeResponsiveTurn(turnLeft, true);
                pendingCloseVerify = true;
                consecutiveCloseVerifySteps++;
                break;
            }
            case CHASE_FORWARD: {
                kickRecheckDone = false;
                boolean fastNow = SoccerBallLogic.resolveFastStatic(
                        soccerWalkMode, true, foundDet.fy, foundDet.coverage);
                fastStaticEffective = fastNow;
                long walkMs = SoccerBallLogic.computeCloseInWalkMs(dec.gapCm, fastNow);
                String modeLabel = fastNow ? "Fast" : "Slow 2x";
                phase = "CHASING";
                lastEvent = String.format(Locale.US,
                        "Ball is %.1f cm from %s (> %.1f cm kick reach) — walking closer %.1fs (%s) then re-checking!",
                        dec.gapCm, refLabel, SoccerBallLogic.MAX_KICK_GAP_CM, walkMs / 1000.0f, modeLabel);
                Log.i(TAG, lastEvent);

                long walkStartMs = System.currentTimeMillis();
                long stepDeadline = walkStartMs + walkMs;
                int driftTicks = 0;
                int closeStopTicks = 0;
                while (running && !shutdownRequested && !isFallBusy() && System.currentTimeMillis() < stepDeadline) {
                    boolean started = walkCenter.holdLocalWithFastOverride(1.0f, false, fastNow);
                    if (!started) {
                        try { ubxPlayer.stop(); } catch (Throwable ignored) {}
                        walkCenter.holdLocalWithFastOverride(1.0f, false, fastNow);
                    }
                    walkCenter.setGazeOffset(currentHeadPan - WalkFollower.PAN_HOME,
                            SoccerBallLogic.SOCCER_GAZE_TILT_OFFSET_DEG);
                    if (!sleepInterruptibly(100L)) return;

                    // Live camera guard during long 6x / 12x walks:
                    //   - Stop early to turn if ball clearly drifts off-center while visible
                    //   - Stop early to bend-check if ball reaches right up against the white toes
                    //   - Keep walking full duration once ball drops below upright bottom FOV!
                    long elapsed = System.currentTimeMillis() - walkStartMs;
                    if (elapsed >= 1200L && isBallFreshAndConfident()) {
                        SoccerBallLogic.BallDetection liveD = latestDet;
                        SoccerBallLogic.FeetDetection liveF = latestFeet;
                        if (Math.abs(liveD.fx - 0.50f) > 0.30f) {
                            driftTicks++;
                            if (driftTicks >= 5) {
                                Log.i(TAG, "Live drift guard: ball drifted to fx=" + liveD.fx + " — stopping walk to re-align!");
                                break;
                            }
                        } else {
                            driftTicks = 0;
                        }
                        boolean feetTouch = (liveF != null && liveF.foundAny
                                && ((liveF.toeLineY - liveD.bottomY) * lastFrameH) / Math.max(1.0f, liveF.pixelsPerCm)
                                <= SoccerBallLogic.MAX_KICK_GAP_CM);
                        boolean jammedBottom = (liveD.bottomY >= 0.97f && liveD.fy >= 0.86f);
                        if (feetTouch || jammedBottom) {
                            closeStopTicks++;
                            if (closeStopTicks >= (feetTouch ? 2 : 4)) {
                                Log.i(TAG, "Live proximity guard: ball reached feet during walk — stopping early to bend-verify!");
                                break;
                            }
                        } else {
                            closeStopTicks = 0;
                        }
                    } else {
                        driftTicks = 0;
                        closeStopTicks = 0;
                    }
                }
                // Stop cleanly and IMMEDIATELY bend down again to confirm <= 2.0 cm before kicking!
                stopWalkingIfActive();
                sawBallWhileChasing = true;
                lastChaseSawBallAtMs = System.currentTimeMillis();
                pendingCloseVerify = true;
                consecutiveCloseVerifySteps++;
                break;
            }
            default:
                break;
        }
    }

    /**
     * Executes Alpha2's verified 10-stage straight-forward left or right leg kick
     * ({@link ForwardKickPlanner}) guarded by {@code kickLock} + 1 s cooldown + posture guard
     * so accelerometer checks never abort an active kick!
     */
    private void executeSoccerKick(boolean useLeft) {
        synchronized (kickLock) {
            long sinceLastKick = System.currentTimeMillis() - lastKickAtMs;
            if (lastKickAtMs > 0L && sinceLastKick < KICK_COOLDOWN_MS) {
                Log.i(TAG, "Kick cooldown active (" + sinceLastKick + "ms < " + KICK_COOLDOWN_MS + "ms)");
                return;
            }
            String sideWord = useLeft ? "left" : "right";
            phase = "KICKING";
            lastEvent = "Ball in range — kicking forward with " + sideWord + " leg!";

            // 1) Clean phase-aligned walk stop before shifting onto stance foot
            stopWalkingIfActive();
            if (!running || shutdownRequested || isSlackened() || MotionLock.isLocked()) return;

            kickInProgress = true;
            FallRecoveryCenter frc = fallRecoveryCenter;
            if (frc != null) {
                try { frc.setKickGuardActive(true); } catch (Throwable ignored) {}
                try { frc.setIntentionalPostureGuard(true); } catch (Throwable ignored) {}
            }
            try {
                // 2) Execute all 10 URDF-balanced ForwardKickPlanner stages!
                int safeTilt = SoccerBallLogic.clampSoccerTilt(SoccerBallLogic.SOCCER_LOOK_DOWN_TILT);
                ForwardKickPlanner.KickStage[] stages = ForwardKickPlanner.buildKickSequence(
                        useLeft, SoccerBallLogic.clampSoccerPan(WalkFollower.PAN_HOME), safeTilt);
                for (int i = 0; i < stages.length && running && !shutdownRequested; i++) {
                    if (MotionLock.isLocked() || isSlackened()) return;
                    ForwardKickPlanner.KickStage st = stages[i];
                    int[] pose = st.pose.clone();
                    pose[18] = SoccerBallLogic.clampSoccerPan(pose[18]);
                    pose[19] = SoccerBallLogic.clampSoccerTilt(i == stages.length - 1 ? safeTilt : pose[19]);
                    if (ubxApi != null) {
                        try {
                            ubxApi.sendPose20(pose, st.moveMs);
                        } catch (Throwable ignored) {}
                    }
                    if (!sleepInterruptibly(st.pauseMs)) return;
                }

                kickCount++;
                lastKickLeg = sideWord;
                lastKickAtMs = System.currentTimeMillis();
            } finally {
                kickInProgress = false;
                if (frc != null) {
                    try { frc.setKickGuardActive(false); } catch (Throwable ignored) {}
                    try { frc.setIntentionalPostureGuard(false); } catch (Throwable ignored) {}
                }
            }

            // Clear pre-kick detection so the robot only reacts to brand-new post-kick frames!
            sawBallWhileChasing = false;
            pendingCloseVerify = false;
            consecutiveCloseVerifySteps = 0;
            kickRecheckDone = false;
            lostBallSearchStep = 0;
            lastMeasuredGapCm = -1f;
            latestDet = SoccerBallLogic.BallDetection.none();
            consecutiveBallFrames = 0;
            consecutiveMissFrames = 0;
            currentHeadPan = WalkFollower.PAN_HOME;
            lastEvent = "Kicked with " + sideWord + " leg (#" + kickCount + ")! Chasing the ball again!";
            lookDownNow(200);
            // Short pause so the kicked ball rolls forward and fresh frames decode before resuming chase
            sleepInterruptibly(460L);
        }
    }
}
