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
 * <p>Supported events (20 total, all silent): {@code start}, {@code think}, {@code move},
 * {@code robot_capture}, {@code player_capture}, {@code check}, {@code robot_checkmate},
 * {@code player_checkmate}, {@code draw}, {@code reset}, plus 10 extra reactions:
 * {@code castle}, {@code en_passant}, {@code promotion}, {@code queen_capture}, {@code facepalm},
 * {@code fork_threat}, {@code clap_respect}, {@code stretch_focus}, {@code confident_flex},
 * and {@code curious_peek}.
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
            "check", "robot_checkmate", "player_checkmate", "draw", "reset",
            "castle", "en_passant", "promotion", "queen_capture", "facepalm",
            "fork_threat", "clap_respect", "stretch_focus", "confident_flex", "curious_peek"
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
        if (ledCenter != null) {
            return ledCenter.isChessHeadActive();
        }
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
                chessLedActive = ledCenter.isChessHeadActive();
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
        boolean active = isChessLedActive();
        boolean soccerSuppressed = enabled && !active && ledCenter != null && ledCenter.isSoccerHeadActive();
        return HttpServer.ApiResponse.ok("{\"ok\":true,\"enabled\":" + active
                + ",\"soccerActive\":" + soccerSuppressed + "}");
    }

    /**
     * HTTP handler for {@code games/chess/gesture?event=...}.
     * Always executes silently (NO sound effect, NO TTS) and returns immediately.
     */
    public HttpServer.ApiResponse gestureResponse(Map<String, String> query) {
        final String event = ApiValidator.optionalEnum(query, "event", VALID_EVENTS, "think");
        final boolean keepLed = "true".equalsIgnoreCase(query.get("led"))
                || (!"false".equalsIgnoreCase(query.get("led")) && isChessLedActive());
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
        if (DirectChestController.isGlobalSlackened()) {
            return HttpServer.ApiResponse.ok("{\"ok\":true,\"event\":\"" + event
                    + "\",\"queued\":false,\"slackened\":true,\"silent\":true}");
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
                + "\",\"queued\":true,\"silent\":true,\"led\":" + isChessLedActive() + "}");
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
            if (shutdownRequested || MotionLock.isLocked() || DirectChestController.isGlobalSlackened() || isFallBusy()) return;
            if (gestureEpoch.get() != epoch) return;
            if (actionDirect != null && actionDirect.isPlaying()) return;
            AutonomousLifeChoreographer.Stage st = stages[i];
            try {
                boolean sent = ubxApi.sendPose20(st.pose, st.moveMs);
                if (!sent) {
                    Log.w(TAG, "sendPose20 returned false for stage=" + st.label);
                    return;
                }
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
        if ("castle".equals(event)) {
            // Side-to-side castle shuffle with alternating arm guard (silent king/rook swap)
            int[] shiftL = pose(new int[]{86, 178, 128}, new int[]{118, 48, 112},
                    LEG_POISE_R, LEG_POISE_L, 112, 124, 108, 118);
            int[] shiftR = pose(new int[]{122, 192, 128}, new int[]{154, 62, 112},
                    LEG_POISE_R, LEG_POISE_L, 124, 112, 132, 118);
            return new AutonomousLifeChoreographer.Stage[] {
                    new AutonomousLifeChoreographer.Stage(shiftL, 320, 320, "CHESS_CASTLE_L"),
                    new AutonomousLifeChoreographer.Stage(shiftR, 340, 320, "CHESS_CASTLE_R"),
                    new AutonomousLifeChoreographer.Stage(home, 420, 320, "CHESS_CASTLE_HOME")
            };
        }
        if ("en_passant".equals(event)) {
            // Cheeky sneaky lean + quick look left/right + elbow pump (silent)
            int[] sneakL = pose(new int[]{84, 168, 136}, new int[]{136, 46, 114},
                    LEG_POISE_R, LEG_POISE_L, 116, 120, 102, 122);
            int[] sneakR = pose(new int[]{104, 186, 124}, new int[]{162, 74, 104},
                    LEG_STRETCH_R, LEG_STRETCH_L, 120, 116, 138, 116);
            int[] pump = pose(new int[]{68, 160, 122}, new int[]{172, 80, 118},
                    LEG_STRETCH_R, LEG_STRETCH_L, 118, 118, 120, 112);
            return new AutonomousLifeChoreographer.Stage[] {
                    new AutonomousLifeChoreographer.Stage(sneakL, 280, 260, "CHESS_EP_L"),
                    new AutonomousLifeChoreographer.Stage(sneakR, 280, 260, "CHESS_EP_R"),
                    new AutonomousLifeChoreographer.Stage(pump, 260, 320, "CHESS_EP_PUMP"),
                    new AutonomousLifeChoreographer.Stage(home, 440, 300, "CHESS_EP_HOME")
            };
        }
        if ("promotion".equals(event)) {
            // Regal crown arc overhead + proud slow nod (silent)
            int[] crown = pose(new int[]{28, 152, 134}, new int[]{212, 88, 106},
                    LEG_STRETCH_R, LEG_STRETCH_L, 114, 114, 120, 104);
            int[] nod = pose(new int[]{28, 152, 134}, new int[]{212, 88, 106},
                    LEG_STRETCH_R, LEG_STRETCH_L, 114, 114, 120, 122);
            return new AutonomousLifeChoreographer.Stage[] {
                    new AutonomousLifeChoreographer.Stage(crown, 440, 480, "CHESS_PROMO_CROWN"),
                    new AutonomousLifeChoreographer.Stage(nod, 300, 360, "CHESS_PROMO_NOD"),
                    new AutonomousLifeChoreographer.Stage(home, 500, 360, "CHESS_PROMO_HOME")
            };
        }
        if ("queen_capture".equals(event)) {
            // Dramatic double-arm wide spread + double bounce (silent)
            int[] wide = pose(new int[]{42, 198, 118}, new int[]{198, 42, 122},
                    LEG_STRETCH_R, LEG_STRETCH_L, 112, 112, 120, 104);
            int[] tuck = pose(new int[]{74, 166, 134}, new int[]{166, 74, 106},
                    LEG_POISE_R, LEG_POISE_L, 122, 122, 120, 122);
            return new AutonomousLifeChoreographer.Stage[] {
                    new AutonomousLifeChoreographer.Stage(wide, 340, 420, "CHESS_QUEEN_WIDE"),
                    new AutonomousLifeChoreographer.Stage(tuck, 260, 280, "CHESS_QUEEN_TUCK"),
                    new AutonomousLifeChoreographer.Stage(wide, 300, 420, "CHESS_QUEEN_WIDE2"),
                    new AutonomousLifeChoreographer.Stage(home, 480, 340, "CHESS_QUEEN_HOME")
            };
        }
        if ("facepalm".equals(event)) {
            // One hand gently to forehead + slow head shake (silent)
            int[] palmL = pose(new int[]{52, 148, 150}, ARM_HOME_L,
                    LEG_POISE_R, LEG_POISE_L, 118, 118, 104, 130);
            int[] palmR = pose(new int[]{52, 148, 150}, ARM_HOME_L,
                    LEG_POISE_R, LEG_POISE_L, 118, 118, 134, 130);
            return new AutonomousLifeChoreographer.Stage[] {
                    new AutonomousLifeChoreographer.Stage(palmL, 420, 380, "CHESS_FACEPALM_L"),
                    new AutonomousLifeChoreographer.Stage(palmR, 300, 360, "CHESS_FACEPALM_R"),
                    new AutonomousLifeChoreographer.Stage(home, 480, 340, "CHESS_FACEPALM_HOME")
            };
        }
        if ("fork_threat".equals(event)) {
            // Double-look tactical scan left then right with guarded arms (silent)
            int[] scanL = pose(new int[]{92, 176, 136}, new int[]{148, 64, 104},
                    LEG_POISE_R, LEG_POISE_L, 114, 114, 100, 120);
            int[] scanR = pose(new int[]{92, 176, 136}, new int[]{148, 64, 104},
                    LEG_POISE_R, LEG_POISE_L, 114, 114, 140, 120);
            return new AutonomousLifeChoreographer.Stage[] {
                    new AutonomousLifeChoreographer.Stage(scanL, 260, 280, "CHESS_SCAN_L"),
                    new AutonomousLifeChoreographer.Stage(scanR, 320, 280, "CHESS_SCAN_R"),
                    new AutonomousLifeChoreographer.Stage(home, 400, 300, "CHESS_SCAN_HOME")
            };
        }
        if ("clap_respect".equals(event)) {
            // Gentle rhythmic two-arm silent applause in front of chest (silent)
            int[] open = pose(new int[]{86, 188, 128}, new int[]{154, 52, 112},
                    LEG_STRETCH_R, LEG_STRETCH_L, 118, 118, 120, 114);
            int[] clap = pose(new int[]{86, 162, 146}, new int[]{154, 78, 94},
                    LEG_STRETCH_R, LEG_STRETCH_L, 118, 118, 120, 118);
            return new AutonomousLifeChoreographer.Stage[] {
                    new AutonomousLifeChoreographer.Stage(open, 260, 160, "CHESS_CLAP_O1"),
                    new AutonomousLifeChoreographer.Stage(clap, 200, 180, "CHESS_CLAP_C1"),
                    new AutonomousLifeChoreographer.Stage(open, 220, 160, "CHESS_CLAP_O2"),
                    new AutonomousLifeChoreographer.Stage(clap, 200, 220, "CHESS_CLAP_C2"),
                    new AutonomousLifeChoreographer.Stage(home, 420, 300, "CHESS_CLAP_HOME")
            };
        }
        if ("stretch_focus".equals(event)) {
            // Wide arms stretch + look up slightly then lock back onto board (silent)
            int[] reach = pose(new int[]{36, 196, 120}, new int[]{204, 44, 120},
                    LEG_STRETCH_R, LEG_STRETCH_L, 114, 114, 120, 102);
            int[] settle = pose(new int[]{92, 186, 128}, new int[]{148, 54, 112},
                    LEG_POISE_R, LEG_POISE_L, 120, 120, 120, 128);
            return new AutonomousLifeChoreographer.Stage[] {
                    new AutonomousLifeChoreographer.Stage(reach, 480, 480, "CHESS_STRETCH_UP"),
                    new AutonomousLifeChoreographer.Stage(settle, 440, 380, "CHESS_STRETCH_SETTLE"),
                    new AutonomousLifeChoreographer.Stage(home, 420, 300, "CHESS_STRETCH_HOME")
            };
        }
        if ("confident_flex".equals(event)) {
            // Playful upright double-arm flex pose (silent)
            int[] flex = pose(new int[]{62, 146, 146}, new int[]{178, 94, 94},
                    LEG_STRETCH_R, LEG_STRETCH_L, 112, 112, 120, 108);
            int[] holdTilt = pose(new int[]{62, 146, 146}, new int[]{178, 94, 94},
                    LEG_STRETCH_R, LEG_STRETCH_L, 112, 112, 128, 110);
            return new AutonomousLifeChoreographer.Stage[] {
                    new AutonomousLifeChoreographer.Stage(flex, 380, 460, "CHESS_FLEX_UP"),
                    new AutonomousLifeChoreographer.Stage(holdTilt, 280, 360, "CHESS_FLEX_POSE"),
                    new AutonomousLifeChoreographer.Stage(home, 460, 320, "CHESS_FLEX_HOME")
            };
        }
        if ("curious_peek".equals(event)) {
            // Gentle lean-in with side-to-side head tilt peering at the board (silent)
            int[] peekL = pose(new int[]{106, 192, 128}, new int[]{134, 48, 112},
                    LEG_POISE_R, LEG_POISE_L, 116, 116, 106, 134);
            int[] peekR = pose(new int[]{106, 192, 128}, new int[]{134, 48, 112},
                    LEG_POISE_R, LEG_POISE_L, 116, 116, 134, 132);
            return new AutonomousLifeChoreographer.Stage[] {
                    new AutonomousLifeChoreographer.Stage(peekL, 380, 360, "CHESS_PEEK_L"),
                    new AutonomousLifeChoreographer.Stage(peekR, 380, 360, "CHESS_PEEK_R"),
                    new AutonomousLifeChoreographer.Stage(home, 440, 320, "CHESS_PEEK_HOME")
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
