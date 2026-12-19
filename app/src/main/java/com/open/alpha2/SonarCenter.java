package com.open.alpha2;

import android.content.Context;

import com.ubtechinc.alpha.hardware.DirectChestController;
import com.ubtechinc.alpha.hardware.HardwareDirectManager;

import java.util.Map;

/**
 * Sonar＋PIR sensors 包：threshold state、讀數 cache、事件入口、紫燈指示、
 * servo/sonar 端點、MCP sensors 4 tool 本體。
 */
public final class SonarCenter {

    private final Context appContext;
    private final LedCenter ledCenter;
    // PIR 事件推送經 isConnected＋sendDetectText——經 setUplink() 後補
    // （volatile 保證 onCreate thread 寫入對 broadcast／HTTP
    // thread 可見）。未補前 null：state 照存，push 跳過。
    private volatile XiaozhiBridge uplink;

    public SonarCenter(Context context, LedCenter ledCenter) {
        this.appContext = context.getApplicationContext();
        this.ledCenter = ledCenter;
        // PIR 預設關：硬件開關胸口讀不回，開機前可能留住上次開的態——主動送一次關
        // （等 chest ready，最多試 10 秒；若已被用戶牆壁偵測設定覆寫則跳過）。
        try {
            new Thread(new Runnable() {
                @Override
                public void run() {
                    for (int i = 0; i < 10; i++) {
                        if (pirExplicitlyConfigured) return;
                        try {
                            if (directChestReady()) {
                                if (pirExplicitlyConfigured) return;
                                if (HardwareDirectManager.get(appContext).chest()
                                        .setPirEnabled(false)) {
                                    pirEnabled = false;
                                    return;
                                }
                            }
                        } catch (Throwable t) {
                            android.util.Log.w("SonarCenter", "boot PIR off failed", t);
                            return;
                        }
                        try {
                            Thread.sleep(1000);
                        } catch (InterruptedException e) {
                            return;
                        }
                    }
                }
            }, "PirDefaultOff").start();
        } catch (Throwable ignored) {
        }
    }

    /** onCreate 接線用：補 PIR 推送 uplink。 */
    public void setUplink(XiaozhiBridge uplink) {
        this.uplink = uplink;
    }

    // directChestReady() 薄 delegate（實現見 DirectProbes）。
    private boolean directChestReady() {
        return DirectProbes.isChestReady(appContext);
    }

    // 胸板測距儀的觸發門檻（公分），為最近一次經由 servo/sonar 設定的值。假
    // 設（尚未在真實硬體上驗證）：chest_configureSonar() 的距離位元組「就是」
    // 直接以公分表示的門檻（0-100 剛好放進單一位元組且綽綽有餘）——保留在這裡，
    // 純粹是讓下方由障礙物觸發的紫色 LED 邏輯知道目前啟用的是哪個門檻，也讓
    // 前端圖表可將它畫成對照即時測距讀數的參考線。
    private volatile int sonarThresholdCm = 0; // 預設 0＝關（面板 toggle 用 threshold＞0）
    private volatile boolean sonarLedActive = false;
    // onSonarDistanceReceived() 之前只是用來判斷 triggered 有沒有改變
    // (驅動 LED), 沒有存下實際讀數本身 - XiaoZhi MCP tool (self.sensors.get_sonar)
    // 要給 LLM 隨時查詢「現在距離多少」, 不只「有沒有觸發」, 所以這裡加一個 cache
    // 著最新讀數的 field。-1 代表「未收過任何讀數」, 和真實距離 (恆為非負) 區分開,
    // 給 MCP tool 可以告訴 LLM 這是「未有數據」而不是「距離 0cm」。
    private volatile int lastSonarDistanceCm = -1;
    // Sub-millimeter filtered sonar state (preserves full 16-bit mm resolution from 0x8B frames)
    private static final int SONAR_WINDOW_SIZE = 5;
    private static final int SONAR_OUTLIER_JUMP_MM = 180;
    private static final int SONAR_TRIGGER_HYST_MM = 15;
    private static final int SONAR_CLOSE_DROPOUT_GUARD_MM = 600;
    private static final long PIR_STALE_CLEAR_MS = 6_000L;
    private final Object sonarFilterLock = new Object();
    private final int[] sonarWindowMm = new int[SONAR_WINDOW_SIZE];
    private int sonarWindowCount = 0;
    private int sonarWindowHead = 0;
    private int sonarPendingJumpCount = 0;
    private int sonarZeroStreak = 0;
    private volatile int lastSonarRawMm = -1;
    private volatile double lastSonarFilteredMm = -1.0;
    private volatile int lastSonarConfidence = 0;
    private volatile long lastSonarUpdatedAtMs = 0L;
    // 和 lastSonarDistanceCm 同一個目的 - PIR 事件之前只是即時
    // publish 去 EventBus (見 RobotEventReceiver 的 "com.ubtechinc.key"/-109 case),
    // 沒存下最新狀態給 MCP tool 隨時查詢。-1 = 未收過任何 PIR 事件, 0 = 上次收到
    // 的是 EXIT (沒人), 1 = 上次收到的是 ENTER (有人) - 用 int 不用 boolean 來
    // 保留「未有數據」這個第三種狀態, 和 lastSonarDistanceCm 用 -1 的原因一樣。
    private volatile int lastPirTriggeredState = -1;
    private volatile boolean pirEnabled = false;
    private volatile boolean pirExplicitlyConfigured = false;
    private volatile boolean sonarExplicitlyConfigured = false;
    private volatile long lastPirTriggerAtMs = 0L;
    private volatile long lastPirClearAtMs = 0L;
    private volatile int pirTriggerCount = 0;

    /** XiaozhiBridge.HostState／static 縫轉交用：讀 threshold。 */
    public int getSonarThreshold() { return sonarThresholdCm; }

    public boolean isExplicitlyConfigured() { return sonarExplicitlyConfigured; }

    /** XiaozhiBridge.HostState／servo/sonar 轉交用：寫 threshold（兼清 stale LED state）。 */
    public void applySonarThreshold(int distanceCm) {
        sonarExplicitlyConfigured = true;
        applyThresholdInternal(distanceCm);
    }

    /** Boot / automatic wall-avoidance default configuration (does not mark user-explicit override). */
    public void applyAutoSonarThreshold(int distanceCm) {
        applyThresholdInternal(distanceCm);
    }

    private void applyThresholdInternal(int distanceCm) {
        sonarThresholdCm = distanceCm;
        sonarLedActive = false; // 門檻已變更——下一幀重新判斷，不要沿用過期的 LED 狀態
        // 上面只是清旗不夠：已經正在著紫燈的時候改大 threshold，下一個 false 幀會
        // 因 triggered==sonarLedActive 提早 return，紫燈永久不關——這裡即關。
        ledCenter.applyObstacleIndicator(false);
        EventBus.get().publish("sonar_obstacle",
                "{\"distanceCm\":" + lastSonarDistanceCm
                        + (lastSonarFilteredMm >= 0.0 ? (",\"distanceMm\":" + (Math.round(lastSonarFilteredMm * 10.0) / 10.0)) : "")
                        + ",\"confidence\":" + lastSonarConfidence
                        + ",\"triggered\":false"
                        + ",\"thresholdCm\":" + distanceCm + "}");
    }

    /** Clears cached sonar distance/filter state and notifies live UI immediately when sonar is shut off. */
    public void resetSonarReading() {
        synchronized (sonarFilterLock) {
            for (int i = 0; i < sonarWindowMm.length; i++) sonarWindowMm[i] = 0;
            sonarWindowCount = 0;
            sonarWindowHead = 0;
            sonarPendingJumpCount = 0;
            sonarZeroStreak = 0;
        }
        lastSonarDistanceCm = -1;
        lastSonarRawMm = -1;
        lastSonarFilteredMm = -1.0;
        lastSonarConfidence = 0;
        lastSonarUpdatedAtMs = 0L;
        sonarLedActive = false;
        EventBus.get().publish("sonar_obstacle",
                "{\"distanceCm\":-1,\"distanceMm\":-1,\"confidence\":0,\"triggered\":false,\"thresholdCm\":" + sonarThresholdCm + "}");
    }

    /** XiaozhiBridge.HostState 轉交用：讀最新 sonar 距離（-1＝未收過讀數）。 */
    public int getSonarDistanceCm() { return lastSonarDistanceCm; }

    /** Sub-millimetre filtered sonar distance in rounded mm (-1 = none, 0 = clear). */
    public int getSonarDistanceMm() {
        double mm = lastSonarFilteredMm;
        if (mm < 0.0) return -1;
        return mm == 0.0 ? 0 : (int) Math.round(mm);
    }

    /** High-precision filtered sonar distance in cm (0.01 cm resolution, -1.0 = none). */
    public double getSonarDistanceCmExact() {
        double mm = lastSonarFilteredMm;
        return mm < 0.0 ? -1.0 : (mm / 10.0);
    }

    /** Estimated reading stability confidence (0..100%). */
    public int getSonarConfidence() { return lastSonarConfidence; }

    /** Timestamp (ms) of the last received hardware 0x8B sonar frame (0 if none yet). */
    public long getLastSonarUpdatedAtMs() { return lastSonarUpdatedAtMs; }

    /** XiaozhiBridge.HostState 轉交用：讀最新 PIR 狀態（-1＝未收過事件；逾時未收到 EXIT 自動清回 0 防卡死）。 */
    public int getPirTriggeredState() {
        int s = lastPirTriggeredState;
        if (s == 1) {
            long trigAt = lastPirTriggerAtMs;
            if (trigAt > 0L && (System.currentTimeMillis() - trigAt) > PIR_STALE_CLEAR_MS) {
                lastPirTriggeredState = 0;
                return 0;
            }
        }
        return s;
    }

    public boolean isPirEnabled() { return pirEnabled; }

    public long getLastPirTriggerAtMs() { return lastPirTriggerAtMs; }

    public long getLastPirClearAtMs() { return lastPirClearAtMs; }

    public int getPirTriggerCount() { return pirTriggerCount; }

    /** Enables or disables the chest PIR sensor (used when user selects PIR wall detection). */
    public boolean setPirEnabled(final boolean enabled) {
        boolean wasEnabled = pirEnabled;
        int prevState = lastPirTriggeredState;
        pirExplicitlyConfigured = true;
        pirEnabled = enabled;
        if (!enabled) {
            lastPirTriggeredState = 0;
            lastPirClearAtMs = System.currentTimeMillis();
            if (wasEnabled || prevState != 0) {
                EventBus.get().publish("alpha2_pir_state", "{\"triggered\":false}");
            }
        }
        try {
            if (directChestReady()) {
                boolean sent = HardwareDirectManager.get(appContext).chest().setPirEnabled(enabled);
                // cmd=72 is write-only on the chest MCU; send one delayed confirmation frame
                // so a busy UART tick cannot silently swallow the mode change.
                if (sent) {
                    new Thread(new Runnable() {
                        @Override
                        public void run() {
                            try { Thread.sleep(180); } catch (InterruptedException e) { return; }
                            if (pirEnabled != enabled) return;
                            try {
                                if (directChestReady()) {
                                    HardwareDirectManager.get(appContext).chest().setPirEnabled(enabled);
                                }
                            } catch (Throwable ignored) {}
                        }
                    }, "PirConfirmSend").start();
                }
                return sent;
            }
        } catch (Throwable ignored) {}
        // Chest may still be initializing right after boot; retry briefly in background.
        try {
            new Thread(new Runnable() {
                @Override
                public void run() {
                    for (int i = 0; i < 8; i++) {
                        if (pirEnabled != enabled) return;
                        try {
                            if (directChestReady()
                                    && HardwareDirectManager.get(appContext).chest().setPirEnabled(enabled)) {
                                return;
                            }
                        } catch (Throwable ignored) {
                            return;
                        }
                        try { Thread.sleep(600); } catch (InterruptedException e) { return; }
                    }
                }
            }, "PirApplyMode").start();
        } catch (Throwable ignored) {}
        return false;
    }

    /** RobotEventReceiver 或串口 0x8B 收到聲納讀數之後的入口, 負責將
     *  distanceCm/triggered 接到 applyObstacleIndicator() (5-mic + mouth LED
     *  雙路徑, 見該方法 javadoc)。只在 triggered 狀態實際改變那一刻才重新驅動 LED,
     *  避免每秒 ~1 幀的重複讀數不斷重送同一個 LED command。 */
    public void onSonarDistanceReceived(int distanceCm, boolean triggered) {
        lastSonarDistanceCm = distanceCm;
        if (triggered == sonarLedActive) {
            return;
        }
        sonarLedActive = triggered;
        ledCenter.applyObstacleIndicator(triggered);
    }

    /** RobotEventReceiver 的 "alpha2_pir_state" publish 之後順手 call 這個, 讓
     *  self.sensors.get_pir MCP tool 可以讀到最新狀態, 不用自己另外訂閱
     *  EventBus。
     *
     *  ⚠️ 這個方法是在 RobotEventReceiver (一個 BroadcastReceiver) 的
     *  onReceive() 裡面直接被 call, 也就是說這個方法本身、和它叫的任何東西, 都
     *  **一定不可以有阻塞式操作** (Thread.sleep、網路 IO、等等) - BroadcastReceiver.
     *  onReceive() 有嚴格時限 (通常十秒內要返回), 密集的 PIR broadcast 一波接一波
     *  的時候, 阻塞邏輯會連環卡住, 輕則觸發 ANR, 重則直接 hold 死整個 system 連 adb 都沒反應。所以這裡只做
     *  最輕的 field 寫入, 任何要送 WebSocket 訊息的耗時邏輯都必須包多一層獨立
     *  thread 才可以做 (見下面 new Thread(...).start())。 */
    public void onPirStateReceived(final boolean triggered) {
        long now = System.currentTimeMillis();
        if (triggered) {
            lastPirTriggerAtMs = now;
            pirTriggerCount++;
        } else {
            lastPirClearAtMs = now;
        }
        int newState = triggered ? 1 : 0;
        if (newState == lastPirTriggeredState) {
            return; // 狀態沒變, 不重複推播 (和 sonar 的 dedup pattern 一致)
        }
        lastPirTriggeredState = newState;
        // Local PIR state tracking only — do not push unsolicited PIR events to Xiaozhi.
    }

    /**
     * Decodes a chest serial {@code 0x8B} ({@code CHES_SONAR_DISTANCE}) payload into centimetres.
     * Supports:
     * <ul>
     *   <li>V352 firmware 4-byte payload: {@code [0x8B, mmLo, mmHi, cmByte]} (e.g. {@code 8B EA 04 7D} = 1258 mm / 125 cm)</li>
     *   <li>3-byte payload: {@code [0x8B, mmLo, mmHi]}</li>
     *   <li>Legacy/Alexa 2- or 4-byte variant: {@code [0x8B, cmByte, ...]}</li>
     * </ul>
     * Returns {@code 0} for out-of-range / clear ({@code 0} or {@code 0xFFFF}), or {@code -1} if invalid.
     */
    public static int parseSonarDistanceCm(byte[] bytes, int len) {
        return SonarFrameParser.parseDistanceCm(bytes, len);
    }

    /** Exact 1 mm hardware decode of chest {@code 0x8B} payload (0=clear, -1=invalid). */
    public static int parseSonarDistanceMm(byte[] bytes, int len) {
        return SonarFrameParser.parseDistanceMm(bytes, len);
    }

    /**
     * Runs a 5-sample median outlier gate + adaptive EMA sub-millimetre filter.
     * Rejects single-frame echo spikes and close-range dropouts without adding lag
     * when a real obstacle approaches (2 consecutive confirmed frames snap through).
     */
    private double filterSonarMm(int rawMm) {
        synchronized (sonarFilterLock) {
            lastSonarRawMm = rawMm;
            lastSonarUpdatedAtMs = System.currentTimeMillis();
            if (rawMm == 0) {
                sonarZeroStreak++;
                // Guard against a single missed ultrasonic echo when an object is close.
                if (lastSonarFilteredMm > 0.0
                        && lastSonarFilteredMm <= SONAR_CLOSE_DROPOUT_GUARD_MM
                        && sonarZeroStreak < 2) {
                    lastSonarConfidence = Math.max(35, lastSonarConfidence - 25);
                    return lastSonarFilteredMm;
                }
                sonarWindowCount = 0;
                sonarWindowHead = 0;
                sonarPendingJumpCount = 0;
                lastSonarFilteredMm = 0.0;
                lastSonarConfidence = 100;
                return 0.0;
            }
            sonarZeroStreak = 0;

            sonarWindowMm[sonarWindowHead] = rawMm;
            sonarWindowHead = (sonarWindowHead + 1) % SONAR_WINDOW_SIZE;
            if (sonarWindowCount < SONAR_WINDOW_SIZE) {
                sonarWindowCount++;
            }

            // Compute median of the current window
            int[] sorted = new int[sonarWindowCount];
            System.arraycopy(sonarWindowMm, 0, sorted, 0, sonarWindowCount);
            java.util.Arrays.sort(sorted);
            int medianMm = sorted[sonarWindowCount / 2];

            // Spread-based confidence estimate (tighter cluster = higher confidence)
            int spreadMm = sorted[sonarWindowCount - 1] - sorted[0];
            int conf = Math.max(25, Math.min(100, 100 - (spreadMm / 4)));

            if (lastSonarFilteredMm <= 0.0) {
                lastSonarFilteredMm = rawMm;
                sonarPendingJumpCount = 0;
                lastSonarConfidence = conf;
                return rawMm;
            }

            double deltaFromPrev = Math.abs(rawMm - lastSonarFilteredMm);
            if (deltaFromPrev > SONAR_OUTLIER_JUMP_MM) {
                sonarPendingJumpCount++;
                if (sonarPendingJumpCount < 2) {
                    // Reject isolated single-frame echo spike; blend only gently toward median
                    lastSonarConfidence = Math.max(20, conf - 25);
                    double softTarget = (Math.abs(medianMm - lastSonarFilteredMm) <= SONAR_OUTLIER_JUMP_MM)
                            ? medianMm : lastSonarFilteredMm;
                    lastSonarFilteredMm = lastSonarFilteredMm * 0.8 + softTarget * 0.2;
                    return lastSonarFilteredMm;
                }
                // Confirmed rapid distance shift (2 consecutive frames): snap immediately
                sonarPendingJumpCount = 0;
                lastSonarFilteredMm = rawMm;
                lastSonarConfidence = Math.max(60, conf);
                return rawMm;
            }

            sonarPendingJumpCount = 0;
            // Adaptive smoothing: tight EMA when steady (sub-mm stability), responsive when moving
            double alpha = (deltaFromPrev <= 35.0) ? 0.28 : 0.65;
            double blendedTarget = (sonarWindowCount >= 3) ? (rawMm * 0.65 + medianMm * 0.35) : rawMm;
            lastSonarFilteredMm = lastSonarFilteredMm * (1.0 - alpha) + blendedTarget * alpha;
            lastSonarConfidence = conf;
            return lastSonarFilteredMm;
        }
    }

    /** 解析原始胸板串口接收幀：
     *  1) CHES_SONAR_DISTANCE（0x8B / byte -117）：胸板 ~1Hz 主動上報實測超聲波距離（pure-direct 模式主路徑）。
     *  2) CHES_SEND_OBSTACLE（0x81 / byte -127）：舊韌體障礙開關幀。 */
    public void handleChestObstacleFrame(byte[] bytes, int len) {
        if (bytes == null || len < 2) {
            return;
        }
        int cmd = bytes[0];
        if (cmd == -117) { // 0x8B CHES_SONAR_DISTANCE
            int rawMm = parseSonarDistanceMm(bytes, len);
            if (rawMm < 0) {
                return;
            }
            double filteredMm = filterSonarMm(rawMm);
            int distanceCm = filteredMm <= 0.0 ? 0 : Math.max(1, (int) Math.round(filteredMm / 10.0));
            int threshold = sonarThresholdCm;
            int thresholdMm = threshold * 10;
            boolean triggered;
            if (threshold <= 0 || filteredMm <= 0.0) {
                triggered = false;
            } else if (sonarLedActive) {
                // +15 mm release hysteresis prevents flicker right on the threshold edge
                triggered = filteredMm <= (thresholdMm + SONAR_TRIGGER_HYST_MM);
            } else {
                triggered = filteredMm <= thresholdMm;
            }
            double roundedMm = Math.round(filteredMm * 10.0) / 10.0;
            EventBus.get().publish("sonar_obstacle",
                    "{\"distanceCm\":" + distanceCm
                            + ",\"distanceMm\":" + roundedMm
                            + ",\"rawMm\":" + rawMm
                            + ",\"confidence\":" + lastSonarConfidence
                            + ",\"thresholdCm\":" + threshold
                            + ",\"triggered\":" + triggered + "}");
            onSonarDistanceReceived(distanceCm, triggered);
            return;
        }
        if (cmd != -127) {
            return;
        }
        boolean triggered = bytes[1] != 0;
        int dist = lastSonarDistanceCm;
        double mm = lastSonarFilteredMm;
        EventBus.get().publish("sonar_obstacle",
                "{\"distanceCm\":" + dist
                        + (mm >= 0.0 ? (",\"distanceMm\":" + (Math.round(mm * 10.0) / 10.0)) : "")
                        + ",\"confidence\":" + lastSonarConfidence
                        + ",\"triggered\":" + triggered
                        + ",\"thresholdCm\":" + sonarThresholdCm + "}");
        if (triggered == sonarLedActive) {
            return; // 避免在每個重複的幀上重送相同的 LED 狀態
        }
        sonarLedActive = triggered;
        ledCenter.applyObstacleIndicator(triggered);
    }

    // -- /api/alpha2/servo/sonar (ApiDispatcher 轉調；threshold state 經上面讀寫) --
    public HttpServer.ApiResponse servoSonarResponse(Map<String, String> query) {
        int distanceCm = ApiValidator.requireIntRange(query, "distance", 0, 100);
        // V352 下限 30cm（1..29 會被 firmware 鉗到 30）：狀態存實際生效值，/servo/sonar/get 同 UI 先唔會同硬件唔一致。
        int effectiveCm = DirectChestController.effectiveSonarCm(distanceCm);
        applySonarThreshold(effectiveCm);
        boolean sent = HardwareDirectManager.get(appContext).chest().configureSonar(effectiveCm);
        return MainActivity.sentReadyResponse(sent, directChestReady());
    }

    /** 面板入頁同步共用：讀聲納門檻（0＝關；開關狀態即 threshold＞0）。 */
    public HttpServer.ApiResponse servoSonarGet() {
        double mm = lastSonarFilteredMm;
        double roundedMm = mm < 0.0 ? -1.0 : (Math.round(mm * 10.0) / 10.0);
        return HttpServer.ApiResponse.ok("{\"ok\":true,\"thresholdCm\":" + getSonarThreshold()
                + ",\"distanceCm\":" + getSonarDistanceCm()
                + ",\"distanceMm\":" + roundedMm
                + ",\"rawMm\":" + lastSonarRawMm
                + ",\"confidence\":" + lastSonarConfidence + "}");
    }

    // 關掉之前記下的開機門檻（toggle 關→開還原用；預設 30，與出廠一致）。
    private volatile int sonarLastOnThresholdCm = 30;

    /** 映射／開關共用：聲納單鍵 toggle（正在開即關（distance=0），正在關即還原上次門檻）。
     *  回 true＝胸口已收指令（taken 照實）。 */
    public synchronized boolean toggleSonar() {
        int cur = sonarThresholdCm;
        int next;
        if (cur > 0) {
            sonarLastOnThresholdCm = cur;
            next = 0;
        } else {
            next = sonarLastOnThresholdCm > 0 ? sonarLastOnThresholdCm : 30;
        }
        applySonarThreshold(next);
        try {
            return HardwareDirectManager.get(appContext).chest().configureSonar(next);
        } catch (Throwable t) {
            return false;
        }
    }

    // -- MCP tools (XiaozhiBridge callTool switch 轉調) --

    /** MCP tool 共用回包：對應 XiaozhiBridge callTool switch 那兩個 local
     *  (isError/resultText)，經下面 mcp*() 帶出去。 */
    public static final class McpResult {
        public final boolean isError;
        public final String resultText;
        McpResult(boolean isError, String resultText) {
            this.isError = isError;
            this.resultText = resultText;
        }
        static McpResult ok(String resultText) { return new McpResult(false, resultText); }
        static McpResult err(String resultText) { return new McpResult(true, resultText); }
        static McpResult missingArg(String name) { return err("missing required argument: " + name); }
    }

    /** self.sensors.get_pir 本體 (XiaozhiBridge 轉調)。純讀，不碰硬件。 */
    public McpResult mcpGetPir() {
        int state = getPirTriggeredState();
        String stateStr = state < 0 ? "unknown" : (state == 1 ? "triggered" : "clear");
        return McpResult.ok("{\"state\":\"" + stateStr + "\"}");
    }

    /** self.sensors.set_pir_enabled 本體 (XiaozhiBridge 轉調)。
     *  pure-direct: 經 /dev/ttyS1 直發 cmd 72。 */
    public McpResult mcpSetPirEnabled(org.json.JSONObject arguments) {
        if (!arguments.has("enabled")) {
            return McpResult.err("enabled is required");
        }
        boolean enabled = arguments.optBoolean("enabled");
        pirExplicitlyConfigured = true;
        pirEnabled = enabled;
        // pure-direct: 經 /dev/ttyS1 直發 cmd 72。
        boolean sent = HardwareDirectManager.get(appContext).chest().setPirEnabled(enabled);
        UbxErrorCode.API_ERROR_CODE code = MainActivity.directCode(sent);
        boolean ready = directChestReady();
        return new McpResult(!MainActivity.isOk(code) || !ready,
                String.valueOf(code) + " (chestReady=" + ready + ")");
    }

    /** self.sensors.get_sonar 本體 (XiaozhiBridge 轉調)。純讀，不碰硬件。 */
    public McpResult mcpGetSonar() {
        return McpResult.ok("{\"distance_cm\":" + getSonarDistanceCm()
                + ",\"threshold_cm\":" + getSonarThreshold() + "}");
    }

    /** self.sensors.set_sonar_threshold 本體 (XiaozhiBridge 轉調)。
     *  pure-direct: 經 /dev/ttyS1 直發 cmd 4。 */
    public McpResult mcpSetSonarThreshold(org.json.JSONObject arguments) {
        if (!arguments.has("distance_cm")) {
            return McpResult.err("distance_cm is required");
        }
        int distanceCm = arguments.optInt("distance_cm");
        // 與 servo/sonar HTTP 一套（0-100），不合即報錯。
        if (distanceCm < 0 || distanceCm > 100) {
            return McpResult.err("distance_cm must be between 0 and 100, got: " + distanceCm);
        }
        int effectiveCm = DirectChestController.effectiveSonarCm(distanceCm);
        applySonarThreshold(effectiveCm);
        // pure-direct: 經 /dev/ttyS1 直發 cmd 4。
        boolean sent = HardwareDirectManager.get(appContext).chest().configureSonar(effectiveCm);
        UbxErrorCode.API_ERROR_CODE code = MainActivity.directCode(sent);
        boolean ready = directChestReady();
        String note = effectiveCm != distanceCm
                ? " (effective threshold " + effectiveCm + "cm; firmware minimum is " + DirectChestController.SONAR_MIN_CM + "cm)"
                : "";
        return new McpResult(!MainActivity.isOk(code) || !ready,
                String.valueOf(code) + " (chestReady=" + ready + ")" + note);
    }
}



