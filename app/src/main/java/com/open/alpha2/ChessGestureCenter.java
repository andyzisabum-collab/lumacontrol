package com.open.alpha2;

import android.content.Context;
import android.util.Log;

import com.ubtechinc.alpha.hardware.DirectChestController;
import com.ubtechinc.alpha.hardware.MotionLock;

import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Silent physical robot reaction engine for the Virtual Chess Arena.
 *
 * <p><b>Strictly SILENT</b>: NEVER plays TTS, sound effects, or MP3 files. All gestures are pure
 * 3D-URDF-verified flat-sole body poses sent via {@link UbxApi#sendPose20(int[], int)}, paired
 * with smooth yellow breathing head LEDs signifying deep thought (slot #5 WiFi LED strictly 0).
 *
 * <p>Supported events: {@code start}, {@code think}, {@code move}, {@code robot_capture}
 * (raises both arms high and cheers silently!), {@code player_capture}, {@code check},
 * {@code robot_checkmate}, {@code player_checkmate}, {@code draw}, {@code reset}.
 */
public final class ChessGestureCenter {
    private static final String TAG = "ChessGestureCenter";

    // 3D-URDF-verified flat-sole balanced leg templates (identical to DeepThinkingEngine)
    private static final int[] LEG_BOOT_R    = {120, 63, 145, 135, 120};
    private static final int[] LEG_BOOT_L    = {120, 177, 95, 105, 120};
    private static final int[] LEG_POISE_R   = {119, 77, 128, 160, 119};
    private static final int[] LEG_POISE_L   = {121, 162, 109, 82, 119};
    private static final int[] LEG_STRETCH_R = {119, 85, 135, 159, 119};
    private static final int[] LEG_STRETCH_L = {121, 155, 105, 81, 119};
    private static final int[] ARM_HOME_R    = {120, 205, 120};
    private static final int[] ARM_HOME_L    = {120, 35, 120};

    private static final String[] VALID_EVENTS = {
            "start", "think", "move", "robot_capture", "player_capture",
            "check", "robot_checkmate", "player_checkmate", "draw", "reset"
    };

    private final Context appContext;
    private final UbxApi ubxApi;
    private final LedCenter ledCenter;
    private final ActionDirect actionDirect;
    private volatile FallRecoveryCenter fallRecoveryCenter;
    private volatile AutonomyCenter autonomyCenter;

    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private final AtomicLong gestureEpoch = new AtomicLong(0L);
    private volatile boolean chessLedActive = false;
    private volatile boolean shutdownRequested = false;
    private volatile String lastEvent = "idle";

    public ChessGestureCenter(Context context, UbxApi ubxApi, LedCenter ledCenter,
            ActionDirect actionDirect) {
        this.appContext = context.getApplicationContext();
        this.ubxApi = ubxApi;
        this.ledCenter = ledCenter;
        this.actionDirect = actionDirect;
    }

    public void setFallRecoveryCenter(FallRecoveryCenter frc) {
        this.fallRecoveryCenter = frc;
    }

    public void setAutonomyCenter(AutonomyCenter ac) {
        this.autonomyCenter = ac;
    }

    public boolean isChessLedActive() {
        return chessLedActive;
    }

    /** Stops any active chess gesture & releases yellow breathing head LEDs immediately. */
    public void stop() {
        gestureEpoch.incrementAndGet();
        setLedInternal(false);
        lastEvent = "idle";
    }

    public void shutdown() {
        shutdownRequested = true;
        stop();
        executor.shutdownNow();
    }

    private void setLedInternal(boolean active) {
        chessLedActive = active;
        if (ledCenter != null) {
            try {
                ledCenter.setChessHeadLed(active);
            } catch (Throwable t) {
                Log.w(TAG, "setChessHeadLed failed: " + t.getMessage());
            }
        }
    }

    /** HTTP handler for {@code games/chess/led?enabled=true|false}. */
    public HttpServer.ApiResponse ledResponse(Map<String, String> query) {
        boolean enabled = ApiValidator.requireBoolean(query, "enabled");
        if (MotionLock.isFull() && enabled) {
            return HttpServer.ApiResponse.ok("{\"ok\":true,\"enabled\":false,\"locked\":true}");
        }
        setLedInternal(enabled);
        return HttpServer.ApiResponse.ok("{\"ok\":true,\"enabled\":" + chessLedActive + "}");
    }

    /**
     * HTTP handler for {@code games/chess/gesture?event=...}.
     * Always executes silently (NO sound effect, NO TTS) and returns immediately.
     */
    public HttpServer.ApiResponse gestureResponse(Map<String, String> query) {
        final String event = ApiValidator.optionalEnum(query, "event", VALID_EVENTS, "think");
        final boolean keepLed = "true".equalsIgnoreCase(query.get("led"))
                || (!"false".equalsIgnoreCase(query.get("led")) && chessLedActive);
        lastEvent = event;

        if ("reset".equals(event)) {
            stop();
            queueSequence(buildBowPose(), gestureEpoch.get());
            return HttpServer.ApiResponse.ok("{\"ok\":true,\"event\":\"reset\",\"silent\":true}");
        }

        if (keepLed && !MotionLock.isFull()) {
            setLedInternal(true);
        }

        if (MotionLock.isLocked()) {
            return HttpServer.ApiResponse.ok("{\"ok\":true,\"event\":\"" + event
                    + "\",\"queued\":false,\"locked\":true,\"silent\":true}");
        }
        if (isFallBusy()) {
            return HttpServer.ApiResponse.ok("{\"ok\":true,\"event\":\"" + event
                    + "\",\"queued\":false,\"recovering\":true,\"silent\":true}");
        }
        if (actionDirect != null && actionDirect.isPlaying()) {
            // Don't interrupt an explicitly playing dance/action
            return HttpServer.ApiResponse.ok("{\"ok\":true,\"event\":\"" + event
                    + "\",\"queued\":false,\"busy\":true,\"silent\":true}");
        }

        final long epoch = gestureEpoch.incrementAndGet();
        if (autonomyCenter != null) {
            try { autonomyCenter.onExternalMotionStarted(); } catch (Throwable ignored) {}
        }
        try { DirectChestController.claimExternalMotion(3_800L); } catch (Throwable ignored) {}

        AutonomousLifeChoreographer.Stage[] stages = buildGestureStages(event);
        queueSequence(stages, epoch);

        return HttpServer.ApiResponse.ok("{\"ok\":true,\"event\":\"" + event
                + "\",\"queued\":true,\"silent\":true,\"led\":" + chessLedActive + "}");
    }

    private void queueSequence(final AutonomousLifeChoreographer.Stage[] stages, final long epoch) {
        if (stages == null || stages.length == 0 || ubxApi == null || shutdownRequested) return;
        try {
            executor.execute(new Runnable() {
                @Override public void run() {
                    runStages(stages, epoch);
                }
            });
        } catch (Throwable t) {
            Log.w(TAG, "queueSequence rejected: " + t.getMessage());
        }
    }

    private void runStages(AutonomousLifeChoreographer.Stage[] stages, long epoch) {
        for (int i = 0; i < stages.length; i++) {
            if (shutdownRequested || MotionLock.isLocked() || isFallBusy()) return;
            if (gestureEpoch.get() != epoch) return;
            if (actionDirect != null && actionDirect.isPlaying()) return;
            AutonomousLifeChoreographer.Stage st = stages[i];
            try {
                ubxApi.sendPose20(st.pose, st.moveMs);
            } catch (Throwable t) {
                Log.w(TAG, "sendPose20 failed: " + t.getMessage());
                return;
            }
            if (!sleepQuiet(st.pauseMs, epoch)) return;
        }
    }

    private boolean sleepQuiet(long ms, long epoch) {
        long end = System.currentTimeMillis() + Math.max(0L, ms);
        while (System.currentTimeMillis() < end) {
            if (shutdownRequested || gestureEpoch.get() != epoch || MotionLock.isLocked() || isFallBusy()) {
                return false;
            }
            try {
                Thread.sleep(Math.min(80L, Math.max(1L, end - System.currentTimeMillis())));
            } catch (InterruptedException ie) {
                return false;
            }
        }
        return true;
    }

    private boolean isFallBusy() {
        FallRecoveryCenter frc = this.fallRecoveryCenter;
        return frc != null && frc.isFallOrRecoveryActive();
    }

    private static AutonomousLifeChoreographer.Stage[] buildBowPose() {
        int[] home = pose(ARM_HOME_R, ARM_HOME_L, LEG_BOOT_R, LEG_BOOT_L, 120, 120, 120, 118);
        return new AutonomousLifeChoreographer.Stage[] {
                new AutonomousLifeChoreographer.Stage(home, 500, 320, "CHESS_RESET_HOME")
        };
    }

    private static AutonomousLifeChoreographer.Stage[] buildGestureStages(String event) {
        int[] home = pose(ARM_HOME_R, ARM_HOME_L, LEG_BOOT_R, LEG_BOOT_L, 120, 120, 120, 118);
        if ("robot_capture".equals(event)) {
            // Silent high-arms cheer! Raise both arms overhead and bounce joyfully (NO sound!)
            int[] armsUp1 = pose(new int[]{22, 168, 128}, new int[]{218, 72, 112},
                    LEG_STRETCH_R, LEG_STRETCH_L, 108, 108, 120, 106);
            int[] armsUp2 = pose(new int[]{14, 184, 120}, new int[]{226, 56, 120},
                    LEG_POISE_R, LEG_POISE_L, 122, 122, 112, 104);
            int[] armsUp3 = pose(new int[]{20, 174, 124}, new int[]{220, 66, 116},
                    LEG_STRETCH_R, LEG_STRETCH_L, 108, 108, 128, 104);
            return new AutonomousLifeChoreographer.Stage[] {
                    new AutonomousLifeChoreographer.Stage(armsUp1, 420, 440, "CHESS_CHEER_UP"),
                    new AutonomousLifeChoreographer.Stage(armsUp2, 280, 360, "CHESS_CHEER_WAVE_L"),
                    new AutonomousLifeChoreographer.Stage(armsUp3, 280, 360, "CHESS_CHEER_WAVE_R"),
                    new AutonomousLifeChoreographer.Stage(home, 520, 420, "CHESS_CHEER_HOME")
            };
        }
        if ("robot_checkmate".equals(event)) {
            // Grand silent victory salute: arms wide high, bow, arms high again
            int[] high = pose(new int[]{16, 186, 120}, new int[]{224, 54, 120},
                    LEG_STRETCH_R, LEG_STRETCH_L, 114, 114, 120, 102);
            int[] swayL = pose(new int[]{26, 170, 130}, new int[]{214, 70, 110},
                    LEG_POISE_R, LEG_POISE_L, 124, 124, 106, 105);
            int[] swayR = pose(new int[]{26, 170, 130}, new int[]{214, 70, 110},
                    LEG_POISE_R, LEG_POISE_L, 116, 116, 134, 105);
            return new AutonomousLifeChoreographer.Stage[] {
                    new AutonomousLifeChoreographer.Stage(high, 460, 520, "CHESS_WIN_HIGH"),
                    new AutonomousLifeChoreographer.Stage(swayL, 320, 400, "CHESS_WIN_SWAY_L"),
                    new AutonomousLifeChoreographer.Stage(swayR, 320, 400, "CHESS_WIN_SWAY_R"),
                    new AutonomousLifeChoreographer.Stage(high, 320, 480, "CHESS_WIN_HIGH2"),
                    new AutonomousLifeChoreographer.Stage(home, 560, 460, "CHESS_WIN_HOME")
            };
        }
        if ("player_capture".equals(event)) {
            // Subtle surprised head shake + slight shoulders dip (silent)
            int[] dipL = pose(new int[]{110, 184, 132}, new int[]{130, 56, 108},
                    LEG_POISE_R, LEG_POISE_L, 118, 118, 102, 126);
            int[] dipR = pose(new int[]{112, 186, 130}, new int[]{128, 54, 110},
                    LEG_POISE_R, LEG_POISE_L, 118, 118, 138, 126);
            return new AutonomousLifeChoreographer.Stage[] {
                    new AutonomousLifeChoreographer.Stage(dipL, 320, 340, "CHESS_OOPS_L"),
                    new AutonomousLifeChoreographer.Stage(dipR, 300, 340, "CHESS_OOPS_R"),
                    new AutonomousLifeChoreographer.Stage(home, 460, 380, "CHESS_OOPS_HOME")
            };
        }
        if ("player_checkmate".equals(event)) {
            // Graceful defeat bow + gentle clapping respect (silent)
            int[] bow = pose(new int[]{104, 178, 138}, new int[]{136, 62, 102},
                    LEG_POISE_R, LEG_POISE_L, 112, 112, 120, 138);
            int[] rise = pose(new int[]{86, 168, 134}, new int[]{154, 72, 106},
                    LEG_STRETCH_R, LEG_STRETCH_L, 118, 118, 120, 114);
            return new AutonomousLifeChoreographer.Stage[] {
                    new AutonomousLifeChoreographer.Stage(bow, 520, 740, "CHESS_LOSE_BOW"),
                    new AutonomousLifeChoreographer.Stage(rise, 480, 520, "CHESS_LOSE_RISE"),
                    new AutonomousLifeChoreographer.Stage(home, 480, 420, "CHESS_LOSE_HOME")
            };
        }
        if ("check".equals(event)) {
            // Confident point forward + crisp head nod (silent)
            int[] alert = pose(new int[]{58, 166, 132}, new int[]{132, 46, 108},
                    LEG_STRETCH_R, LEG_STRETCH_L, 110, 110, 120, 110);
            int[] nod = pose(new int[]{58, 166, 132}, new int[]{132, 46, 108},
                    LEG_STRETCH_R, LEG_STRETCH_L, 110, 110, 120, 124);
            return new AutonomousLifeChoreographer.Stage[] {
                    new AutonomousLifeChoreographer.Stage(alert, 360, 380, "CHESS_CHECK_UP"),
                    new AutonomousLifeChoreographer.Stage(nod, 240, 300, "CHESS_CHECK_NOD"),
                    new AutonomousLifeChoreographer.Stage(home, 460, 360, "CHESS_CHECK_HOME")
            };
        }
        if ("draw".equals(event)) {
            // Friendly double-wave handshake gesture (silent)
            int[] out = pose(new int[]{76, 168, 130}, new int[]{164, 72, 110},
                    LEG_STRETCH_R, LEG_STRETCH_L, 118, 118, 120, 114);
            return new AutonomousLifeChoreographer.Stage[] {
                    new AutonomousLifeChoreographer.Stage(out, 460, 620, "CHESS_DRAW_OPEN"),
                    new AutonomousLifeChoreographer.Stage(home, 500, 400, "CHESS_DRAW_HOME")
            };
        }
        if ("start".equals(event)) {
            // Welcoming game-start salute (silent)
            int[] greet = pose(new int[]{68, 162, 126}, new int[]{172, 78, 114},
                    LEG_STRETCH_R, LEG_STRETCH_L, 116, 116, 120, 112);
            return new AutonomousLifeChoreographer.Stage[] {
                    new AutonomousLifeChoreographer.Stage(greet, 420, 480, "CHESS_START_SALUTE"),
                    new AutonomousLifeChoreographer.Stage(home, 460, 380, "CHESS_START_HOME")
            };
        }
        if ("move".equals(event)) {
            // Crisp head nod + gentle forward arm placement gesture (silent)
            int[] place = pose(new int[]{94, 178, 134}, new int[]{126, 44, 110},
                    LEG_POISE_R, LEG_POISE_L, 116, 116, 114, 126);
            int[] settle = pose(ARM_HOME_R, ARM_HOME_L, LEG_BOOT_R, LEG_BOOT_L, 120, 120, 126, 118);
            return new AutonomousLifeChoreographer.Stage[] {
                    new AutonomousLifeChoreographer.Stage(place, 340, 320, "CHESS_MOVE_PLACE"),
                    new AutonomousLifeChoreographer.Stage(settle, 400, 300, "CHESS_MOVE_SETTLE")
            };
        }
        // Default: "think" — chin ponder tilt looking down at the virtual board
        int[] ponder = pose(new int[]{78, 168, 146}, new int[]{128, 42, 108},
                LEG_POISE_R, LEG_POISE_L, 114, 114, 112, 128);
        return new AutonomousLifeChoreographer.Stage[] {
                new AutonomousLifeChoreographer.Stage(ponder, 480, 760, "CHESS_THINK_PONDER"),
                new AutonomousLifeChoreographer.Stage(home, 480, 380, "CHESS_THINK_HOME")
        };
    }

    private static int[] pose(int[] armR, int[] armL, int[] legR, int[] legL,
            int wR, int wL, int pan, int tilt) {
        return AutonomousLifeChoreographer.composePose(armR, armL, legR, legL, wR, wL, pan, tilt);
    }
}
