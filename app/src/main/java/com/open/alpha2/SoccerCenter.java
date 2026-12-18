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
    private static final long SAMPLE_INTERVAL_MS = 85L;
    private static final long BALL_FRESH_MS = 900L;

    private final Context appContext;
    private final CameraController cameraController;
    private final WalkCenter walkCenter;
    private final ActionDirect actionDirect;
    private final UbxApi ubxApi;
    private final UbxPlayer ubxPlayer;
    private final LedCenter ledCenter;
    private final SonarCenter sonarCenter;
    private volatile FallRecoveryCenter fallRecoveryCenter;
    private volatile Runnable onStartExclusive;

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

    // Live vision detection state (updated on camera sampling worker)
    private volatile SoccerBallLogic.BallDetection latestDet = SoccerBallLogic.BallDetection.none();
    private volatile long lastBallSeenAtMs = 0L;
    private volatile int consecutiveBallFrames = 0;
    private volatile int consecutiveMissFrames = 0;
    private volatile boolean sawBallWhileChasing = false;
    private volatile long lastChaseSawBallAtMs = 0L;
    private volatile boolean lastSeenLeft = false;
    private volatile boolean preferLeftOnCenter = false;
    private volatile long lastSampleAtMs = 0L;
    private final AtomicBoolean decodeInFlight = new AtomicBoolean(false);
    private final Object frameLock = new Object();
    private byte[] pendingJpeg = null;

    // Reusable decode buffers (soccer vision thread only)
    private int[] pxBuf = new int[0];
    private boolean[] maskBuf = new boolean[0];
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

    public void setOnStartExclusive(Runnable hook) {
        this.onStartExclusive = hook;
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
        if (query != null && !query.isEmpty()) {
            setConfig(query);
        }
        if (running) {
            return HttpServer.ApiResponse.ok(statusJson());
        }

        // Pause competing autonomous/tracking modes so nothing fights over legs, head, or camera
        Runnable excl = onStartExclusive;
        if (excl != null) {
            try { excl.run(); } catch (Throwable ignored) {}
        }

        CameraController.StartResult sr = cameraController.start(8000);
        if (sr.error != null) {
            return HttpServer.ApiResponse.ok("{\"ok\":false,\"error\":\""
                    + JsonUtil.esc(sr.error) + "\"}");
        }

        synchronized (stateLock) {
            running = true;
            phase = "SEARCHING";
            lastEvent = "Looking down for the " + ballColor.label.toLowerCase(Locale.US) + " ball...";
            latestDet = SoccerBallLogic.BallDetection.none();
            consecutiveBallFrames = 0;
            consecutiveMissFrames = 0;
            sawBallWhileChasing = false;
            lastChaseSawBallAtMs = 0L;
            lastBallSeenAtMs = 0L;
            if (!subscribed) {
                cameraController.subscribe(frameListener);
                subscribed = true;
            }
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
        try { ledCenter.setSoccerHeadLed(true); } catch (Throwable ignored) {}
        Log.i(TAG, "Soccer started: color=" + ballColor.id + " walkMode=" + soccerWalkMode);
        return HttpServer.ApiResponse.ok(statusJson());
    }

    public synchronized HttpServer.ApiResponse stop() {
        stopInternal("Soccer stopped.");
        return HttpServer.ApiResponse.ok(statusJson());
    }

    public void shutdown() {
        shutdownRequested = true;
        stopInternal("Shutdown");
    }

    public void stopInternal(String reason) {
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
        try { ledCenter.setSoccerHeadLed(false); } catch (Throwable ignored) {}
        try {
            if (actionDirect != null && !isFallBusy() && !MotionLock.isLocked()) {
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
        boolean fresh = running && d != null && d.found
                && (System.currentTimeMillis() - lastBallSeenAtMs) <= BALL_FRESH_MS;
        return "{\"ok\":true"
                + ",\"running\":" + running
                + ",\"phase\":\"" + JsonUtil.esc(phase) + "\""
                + ",\"color\":\"" + JsonUtil.esc(ballColor.id) + "\""
                + ",\"colorLabel\":\"" + JsonUtil.esc(ballColor.label) + "\""
                + ",\"colorHex\":\"" + JsonUtil.esc(ballColor.hex) + "\""
                + ",\"walkMode\":\"" + JsonUtil.esc(soccerWalkMode) + "\""
                + ",\"fastStaticEffective\":" + fastStaticEffective
                + ",\"found\":" + fresh
                + ",\"fx\":" + String.format(Locale.US, "%.4f", fresh ? d.fx : -1f)
                + ",\"fy\":" + String.format(Locale.US, "%.4f", fresh ? d.fy : -1f)
                + ",\"fw\":" + String.format(Locale.US, "%.4f", fresh ? d.fw : 0f)
                + ",\"fh\":" + String.format(Locale.US, "%.4f", fresh ? d.fh : 0f)
                + ",\"bottomY\":" + String.format(Locale.US, "%.4f", fresh ? d.bottomY : 0f)
                + ",\"coverage\":" + String.format(Locale.US, "%.4f", fresh ? d.coverage : 0f)
                + ",\"pixels\":" + (fresh ? d.pixels : 0)
                + ",\"kickCount\":" + kickCount
                + ",\"lastKickLeg\":\"" + JsonUtil.esc(lastKickLeg) + "\""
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
            }
            scaled.getPixels(pxBuf, 0, w, 0, 0, w, h);

            SoccerBallLogic.BallDetection prev = latestDet;
            boolean hasPrev = prev != null && prev.found
                    && (System.currentTimeMillis() - lastBallSeenAtMs) <= 1_200L;
            SoccerBallLogic.BallDetection det = SoccerBallLogic.detectBall(
                    pxBuf, w, h, ballColor,
                    hasPrev ? prev.fx : 0.5f,
                    hasPrev ? prev.fy : 0.5f,
                    hasPrev, maskBuf, scratch);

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
        FallRecoveryCenter frc = fallRecoveryCenter;
        return frc != null && frc.isFallOrRecoveryActive();
    }

    private void lookDownNow(int moveMs) {
        if (ubxApi == null) return;
        try {
            ubxApi.servoSendOneCode(WalkFollower.PAN_ID, WalkFollower.PAN_HOME, moveMs);
            ubxApi.servoSendOneCode(WalkFollower.TILT_ID, SoccerBallLogic.SOCCER_LOOK_DOWN_TILT, moveMs);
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
            try { ledCenter.setSoccerHeadLed(true); } catch (Throwable ignored) {}
            lookDownNow(320);
            if (!sleepInterruptibly(380)) return;

            while (running && !shutdownRequested && !Thread.currentThread().isInterrupted()) {
                if (MotionLock.isLocked()) {
                    stopInternal("Low battery motion lock — paused soccer.");
                    break;
                }

                // Yield cleanly to FallRecovery if the robot tips over, then resume soccer!
                if (isFallBusy()) {
                    phase = "FALL_RECOVERING";
                    lastEvent = "Recovering balance before returning to soccer...";
                    ubxPlayer.setForcedHeadTiltDeg(-1);
                    try { walkCenter.setGazeOffset(0.0, 0.0); } catch (Throwable ignored) {}
                    try { walkCenter.release(); } catch (Throwable ignored) {}
                    while (running && !shutdownRequested && isFallBusy()) {
                        if (!sleepInterruptibly(200)) break;
                    }
                    if (!running || shutdownRequested) break;
                    ubxPlayer.setForcedHeadTiltDeg(SoccerBallLogic.SOCCER_LOOK_DOWN_TILT);
                    lookDownNow(320);
                    if (!sleepInterruptibly(450)) break;
                    continue;
                }

                // Read live ball state & chest sonar
                SoccerBallLogic.BallDetection det = latestDet;
                boolean lostWhileWalking = "CHASING".equals(phase) && consecutiveMissFrames >= 4;
                boolean fresh = !lostWhileWalking && isBallFreshAndConfident();
                SoccerBallLogic.BallDetection effectiveDet = fresh ? det : SoccerBallLogic.BallDetection.none();
                int sonarCm = (sonarCenter != null) ? sonarCenter.getSonarDistanceCm() : -1;

                // If we were just walking toward the ball and it dropped out of camera view (right near feet),
                // STOP and BEND DOWN so the robot sees exactly where the ball is in front of its feet!
                if (!fresh && sawBallWhileChasing
                        && (System.currentTimeMillis() - lastChaseSawBallAtMs) <= 2_500L) {
                    sawBallWhileChasing = false;
                    executeBendDownBallCheck();
                    continue;
                }

                SoccerBallLogic.SoccerAction act = SoccerBallLogic.decideAction(
                        effectiveDet, sonarCm, lastSeenLeft, preferLeftOnCenter);

                switch (act) {
                    case KICK_LEFT:
                    case KICK_RIGHT: {
                        boolean useLeft = (act == SoccerBallLogic.SoccerAction.KICK_LEFT);
                        preferLeftOnCenter = !useLeft;
                        executeSoccerKick(useLeft);
                        break;
                    }

                    case CHASE_FORWARD: {
                        phase = "CHASING";
                        sawBallWhileChasing = true;
                        lastChaseSawBallAtMs = System.currentTimeMillis();
                        boolean fastNow = SoccerBallLogic.resolveFastStatic(
                                soccerWalkMode, true, effectiveDet.fy, effectiveDet.coverage);
                        fastStaticEffective = fastNow;
                        String styleLabel = fastNow ? "Fast Static" : "Slow Accel";
                        lastEvent = "Chasing " + ballColor.label.toLowerCase(Locale.US)
                                + " ball (" + styleLabel + ") — x=" + Math.round(effectiveDet.fx * 100)
                                + "% y=" + Math.round(effectiveDet.fy * 100) + "%";

                        walkCenter.holdLocalWithFastOverride(1.0f, false, fastNow);
                        walkCenter.setGazeOffset(0.0, SoccerBallLogic.SOCCER_GAZE_TILT_OFFSET_DEG);
                        if (!sleepInterruptibly(110)) break;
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
                        break;
                    }

                    case SEARCH_TURN_LEFT:
                    case SEARCH_TURN_RIGHT:
                    default: {
                        boolean turnLeft = (act == SoccerBallLogic.SoccerAction.SEARCH_TURN_LEFT);
                        phase = "SEARCHING";
                        sawBallWhileChasing = false;
                        lastEvent = "Turning " + (turnLeft ? "left" : "right")
                                + " looking down for the " + ballColor.label.toLowerCase(Locale.US) + " ball...";
                        stopWalkingIfActive();
                        if (!running || shutdownRequested || isFallBusy()) continue;

                        executeResponsiveTurn(turnLeft, false);
                        break;
                    }
                }
            }
        } finally {
            try { ubxPlayer.setForcedHeadTiltDeg(-1); } catch (Throwable ignored) {}
            try { walkCenter.setGazeOffset(0.0, 0.0); } catch (Throwable ignored) {}
            try { walkCenter.release(); } catch (Throwable ignored) {}
            try { ubxPlayer.stop(); } catch (Throwable ignored) {}
            try { ledCenter.setSoccerHeadLed(false); } catch (Throwable ignored) {}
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
        ubxPlayer.setForcedHeadTiltDeg(SoccerBallLogic.SOCCER_LOOK_DOWN_TILT);
        lookDownNow(200);
        String turnAct = turnLeft ? WalkFollower.DEFAULT_WALK_LEFT : WalkFollower.DEFAULT_WALK_RIGHT;
        try {
            actionDirect.playActionDirect(turnAct);
        } catch (Throwable ignored) {}

        long maxTurnMs = aligning ? 1400L : 2500L;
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
        if (ubxApi == null || MotionLock.isLocked() || isFallBusy()) return;
        int[] pose = {
                120, 205, 120, 120, 35, 120, 120, 63, 145, 135,
                120, 120, 177, 95, 105, 120, 120, 120,
                WalkFollower.PAN_HOME, SoccerBallLogic.SOCCER_LOOK_DOWN_TILT
        };
        try {
            ubxApi.sendPose20(pose, moveMs);
        } catch (Throwable ignored) {}
    }

    /**
     * Triggered when the robot was chasing the ball and the ball dropped out of the upright camera's
     * field of view right near its feet. Smoothly bends forward using the URDF-verified flat-sole
     * {@code FLOOR_DEEP} stance (never falls!) with head tilted all the way down (155 deg) to inspect
     * directly in front of its toes, stands cleanly back up, and immediately kicks, steers, or steps closer.
     */
    private void executeBendDownBallCheck() {
        stopWalkingIfActive();
        if (!running || shutdownRequested || isFallBusy() || MotionLock.isLocked()) return;

        phase = "BENDING_TO_FIND";
        lastEvent = "Ball went out of view — bending down to check right in front of feet...";

        // 1) Smooth URDF-balanced bend down (prep -> deep ground gaze at 155 deg)
        if (ubxApi != null) {
            try { ubxApi.sendPose20(AutonomousLifeChoreographer.buildSoccerFootBendPose(0, 120), 460); } catch (Throwable ignored) {}
        }
        if (!sleepInterruptibly(480L) || isFallBusy()) return;

        int[] scanPans = { 120, 100, 140 };
        int[] scanMoveMs = { 540, 360, 440 };
        long[] scanPollMs = { 520L, 420L, 420L };
        SoccerBallLogic.BallDetection foundDet = null;
        int foundPan = 120;

        for (int idx = 0; idx < scanPans.length && running && !shutdownRequested && !isFallBusy(); idx++) {
            int pan = scanPans[idx];
            if (ubxApi != null) {
                try {
                    ubxApi.sendPose20(AutonomousLifeChoreographer.buildSoccerFootBendPose(1, pan), scanMoveMs[idx]);
                } catch (Throwable ignored) {}
            }
            if (!sleepInterruptibly(scanMoveMs[idx] + 60L) || isFallBusy()) break;

            // Require fresh frames captured AFTER head settles at this bent-down pose
            latestDet = SoccerBallLogic.BallDetection.none();
            consecutiveBallFrames = 0;
            consecutiveMissFrames = 0;

            long deadline = System.currentTimeMillis() + scanPollMs[idx];
            while (running && !shutdownRequested && !isFallBusy() && System.currentTimeMillis() < deadline) {
                if (!sleepInterruptibly(65L)) break;
                if (isBallFreshAndConfident()) {
                    foundDet = latestDet;
                    foundPan = pan;
                    break;
                }
            }
            if (foundDet != null) break;
        }

        // 2) Smoothly stand back up to Soccer ready pose (keeping head tilted ALL THE WAY DOWN at 155 deg)
        if (running && !shutdownRequested && !isFallBusy() && !MotionLock.isLocked()) {
            if (ubxApi != null) {
                try { ubxApi.sendPose20(AutonomousLifeChoreographer.buildSoccerFootBendPose(2, 120), 460); } catch (Throwable ignored) {}
            }
            if (!sleepInterruptibly(480L) || isFallBusy()) return;
            sendSoccerReadyPose(440);
            if (!sleepInterruptibly(460L) || isFallBusy()) return;
        } else {
            return;
        }

        // 3) Act on what we saw while bent down!
        SoccerBallLogic.SoccerAction nextAct = SoccerBallLogic.decideBentDownAction(
                foundDet, foundPan, preferLeftOnCenter);
        if (nextAct == null) {
            lastEvent = "Ball wasn't at feet — turning to search...";
            return;
        }

        switch (nextAct) {
            case KICK_LEFT:
            case KICK_RIGHT: {
                boolean useLeft = (nextAct == SoccerBallLogic.SoccerAction.KICK_LEFT);
                preferLeftOnCenter = !useLeft;
                lastEvent = "Found " + ballColor.label.toLowerCase(Locale.US)
                        + " ball right at feet — kicking with " + (useLeft ? "left" : "right") + " leg!";
                executeSoccerKick(useLeft);
                break;
            }
            case STEER_LEFT:
            case STEER_RIGHT: {
                boolean turnLeft = (nextAct == SoccerBallLogic.SoccerAction.STEER_LEFT);
                lastEvent = "Found ball to the " + (turnLeft ? "left" : "right") + " of feet — aligning!";
                executeResponsiveTurn(turnLeft, true);
                break;
            }
            case CHASE_FORWARD: {
                phase = "CHASING";
                lastEvent = "Found ball just ahead of feet — stepping closer!";
                boolean fastNow = SoccerBallLogic.resolveFastStatic(
                        soccerWalkMode, true, foundDet.fy, foundDet.coverage);
                fastStaticEffective = fastNow;
                long stepDeadline = System.currentTimeMillis() + 950L;
                while (running && !shutdownRequested && !isFallBusy() && System.currentTimeMillis() < stepDeadline) {
                    walkCenter.holdLocalWithFastOverride(1.0f, false, fastNow);
                    walkCenter.setGazeOffset(0.0, SoccerBallLogic.SOCCER_GAZE_TILT_OFFSET_DEG);
                    if (!sleepInterruptibly(100L)) return;
                }
                sawBallWhileChasing = true;
                lastChaseSawBallAtMs = System.currentTimeMillis();
                break;
            }
            default:
                break;
        }
    }

    /**
     * Executes Alpha2's verified 10-stage straight-forward left or right leg kick
     * ({@link ForwardKickPlanner}), keeping head tilted ALL THE WAY DOWN (155 deg) and resuming soccer immediately after!
     */
    private void executeSoccerKick(boolean useLeft) {
        String sideWord = useLeft ? "left" : "right";
        phase = "KICKING";
        lastEvent = "Ball in range — kicking forward with " + sideWord + " leg!";

        // 1) Clean phase-aligned walk stop before shifting onto stance foot
        stopWalkingIfActive();
        if (!running || shutdownRequested || isFallBusy()) return;

        // 2) Execute all 10 URDF-balanced ForwardKickPlanner stages!
        ForwardKickPlanner.KickStage[] stages = ForwardKickPlanner.buildKickSequence(
                useLeft, WalkFollower.PAN_HOME, SoccerBallLogic.SOCCER_LOOK_DOWN_TILT);
        for (int i = 0; i < stages.length && running && !shutdownRequested; i++) {
            if (MotionLock.isLocked() || isFallBusy()) return;
            ForwardKickPlanner.KickStage st = stages[i];
            int[] pose = st.pose.clone();
            // Keep head aimed ALL THE WAY DOWN toward the ball on the final boot landing too!
            if (i == stages.length - 1) {
                pose[19] = SoccerBallLogic.SOCCER_LOOK_DOWN_TILT;
            }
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
        // Clear pre-kick detection so the robot only reacts to brand-new post-kick frames!
        sawBallWhileChasing = false;
        latestDet = SoccerBallLogic.BallDetection.none();
        consecutiveBallFrames = 0;
        consecutiveMissFrames = 0;
        lastEvent = "Kicked with " + sideWord + " leg (#" + kickCount + ")! Chasing the ball again!";
        lookDownNow(200);
        // Short pause so the kicked ball rolls forward and fresh frames decode before resuming chase
        sleepInterruptibly(460L);
    }
}
