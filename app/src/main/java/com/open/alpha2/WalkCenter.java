package com.open.alpha2;

import android.content.Context;
import android.util.Log;

import com.ubtechinc.alpha.hardware.HardwareDirectManager;
import com.ubtechinc.alpha.hardware.ubx.GaitProgram;
import com.ubtechinc.alpha.hardware.ubx.GaitWalker;
import com.ubtechinc.alpha.hardware.ubx.UbxPlayer;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.util.Map;

/**
 * 「按住向前行／向後行」：步態來自 assets/gait/walk_fwd.json、walk_back.json（由
 * scripts/ubx_to_gait.py 從 open-1508999860568-8step-smooth6.ubx 生成；後行＝前行步態
 * 時間反轉），引擎見 {@link GaitWalker}。
 *
 * <p>方向：{@link #hold(float)} ＝向前；{@link #hold(float, boolean)} 可選向後。正在行
 * 其中一個方向時要求相反方向，會先硬停（舵機保持末位姿）再由當前姿勢起步（起步第一格
 * 有限速，不會急扯）。</p>
 *
 * <p>語義：按住（{@link #hold}）＝起步後循環行；放手（{@link #release}）＝由當前姿勢
 * 線性收回站定姿勢然後停；{@code stopNow}＝硬停（舵機保持末位姿，與 ubx/stop 一致）。
 * 速度 1.0–2.0 倍（1.0 ＝ .ubx 原速），正在行時即時生效。步態送出間隔有 300ms 實機下限
 * （{@link GaitWalker#WALK_MIN_UPDATE_MS}，快過會不穩），所以 &gt;1.33x 會受下限保護、
 * 不會再加快。</p>
 *
 * <p>安全：網頁／腳本行路由租約守護——超過 {@link #LEASE_MS} 沒有續期（{@link #hold} 再叫）
 * 即自動放手，所以網頁死機／key-up 遺失／藍牙斷線不會一路行落去。本機直連手柄
 * key-up 可靠，用 {@link #holdLocal}（lease=0）避免心跳線程受阻時「行幾步就停」；
 * 藍牙斷線另有 GamepadCenter 的實體輸入 watchdog。普通動作播放經
 * {@code ubxPlayer.stop()} 搶佔，行路亦因此自動被截停。</p>
 */
public final class WalkCenter {
    private static final String TAG = "WalkCenter";
    public static final String ASSET = "gait/walk_fwd.json";
    public static final String ASSET_BACK = "gait/walk_back.json";
    /**
     * 租約：本機按鍵／面板每 ~120–250ms 續期，超過就當放手。
     * 700ms 太貼：手機／WebView 計時器或 HTTP 偶爾遲 >450ms，租約就過期 → 步態線程收步（舵機開始
     * 回 home）→ 遲到的續租再令它「截停重起」（由起步段重行）＝行了幾步忽然彈一下。1500ms 可容
     * 約 5 次續租遺失，頁面死機／斷網仍然約 1.5 秒（約 4 格）內收步。
     */
    public static final long LEASE_MS = 2800;
    public static final float DEFAULT_SPEED = 1.0f;
    /**
     * 放手後這段時間內，與方向的 hold（walk/start）當「放手前已經在途中的過期續租請求」，
     * 不重新起步。網頁每 250ms 送 walk/start、放手送 walk/stop，兩者走不同連線／線程，
     * walk/start 可以在 walk/stop 之後才到，會令已經收步的路被「截停再起」，
     * 變成放手之後還行多一輪租約（~1.5s）再收步。
     */
    public static final long STALE_START_MS = 350;

    private static final String PREFS_NAME = "open_alpha2_walk";
    private static final String KEY_IMPROVED = "improved_walking";
    private static final String KEY_WALK_MODE = "walk_mode";

    /** Slow tall ankle-flick walk (165 ms/frame, 1,980 ms/cycle) with backward-leaning accelerometer stabilization. */
    public static final String WALK_MODE_SLOW = "slow";
    /** Fast tall ankle-flick open-loop walk (105 ms/frame, 1,260 ms/cycle = 630 ms/step, stronger flick, minimal hip sway). */
    public static final String WALK_MODE_FAST = "fast";
    /** Automatically cycles between Fast and Slow Accel during roaming based on SONAR/PIR distance. */
    public static final String WALK_MODE_CYCLE = "cycle";
    /** Proven jitter-free Safe Walk (300 ms floor, zero mid-stroke overlap, dead-steady neck). */
    public static final String WALK_MODE_SAFE = "safe";

    private final Context appContext;
    private final UbxPlayer ubxPlayer;
    private volatile DeviceStatus deviceStatus;

    private volatile GaitProgram program;
    private volatile GaitProgram programBack;
    private volatile String loadError = "";
    private volatile String loadErrorBack = "";
    private volatile float baseSpeed = DEFAULT_SPEED;
    private volatile boolean improvedWalking;
    private volatile String walkMode = WALK_MODE_FAST;
    private volatile boolean cycleFastActive = true;
    private volatile String lastError = "";
    private volatile long releasedAtMs;
    private volatile String releasedName = "";
    private int[] calLo;
    private int[] calHi;

    public WalkCenter(Context context, UbxPlayer ubxPlayer) {
        this.appContext = context.getApplicationContext();
        this.ubxPlayer = ubxPlayer;
        android.content.SharedPreferences sp = this.appContext
                .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        this.improvedWalking = sp.getBoolean(KEY_IMPROVED, true);
        this.walkMode = normalizeWalkMode(sp.getString(KEY_WALK_MODE, WALK_MODE_FAST));
        this.cycleFastActive = WALK_MODE_FAST.equals(this.walkMode);
    }

    public void setDeviceStatus(DeviceStatus ds) {
        this.deviceStatus = ds;
    }

    public static String normalizeWalkMode(String raw) {
        if (raw == null) return WALK_MODE_FAST;
        String m = raw.trim().toLowerCase(java.util.Locale.US);
        if (WALK_MODE_SAFE.equals(m) || WALK_MODE_FAST.equals(m) || WALK_MODE_CYCLE.equals(m) || WALK_MODE_SLOW.equals(m)) {
            return m;
        }
        return WALK_MODE_FAST;
    }

    // -- 步態載入 ------------------------------------------------------------

    private synchronized GaitProgram program() {
        if (program != null) return program;
        try {
            program = parse(new JSONObject(readAsset(ASSET)));
            loadError = "";
        } catch (Exception e) {
            loadError = String.valueOf(e.getMessage());
            Log.w(TAG, "gait load failed", e);
        }
        return program;
    }

    private synchronized GaitProgram programBack() {
        if (programBack != null) return programBack;
        try {
            programBack = parse(new JSONObject(readAsset(ASSET_BACK)));
            loadErrorBack = "";
        } catch (Exception e) {
            loadErrorBack = String.valueOf(e.getMessage());
            Log.w(TAG, "gait(back) load failed", e);
        }
        return programBack;
    }

    private String readAsset(String name) throws Exception {
        InputStream in = appContext.getAssets().open(name);
        ByteArrayOutputStream bo = new ByteArrayOutputStream();
        try {
            byte[] buf = new byte[4096];
            int n;
            while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
        } finally {
            try { in.close(); } catch (Exception ignore) { /* 忽略 */ }
        }
        return new String(bo.toByteArray(), "UTF-8");
    }

    private static GaitProgram parse(JSONObject o) throws Exception {
        JSONObject lead = o.getJSONObject("leadIn");
        JSONObject cyc = o.getJSONObject("cycle");
        JSONObject blend = o.getJSONObject("blend");
        JSONObject lim = o.getJSONObject("limits");
        int[][] lf = frames(lead.getJSONArray("frames"));
        int[][] cf = frames(cyc.getJSONArray("frames"));
        int[] home = pose(o.getJSONArray("home"));
        return new GaitProgram(lf, ints(lead.getJSONArray("ms")), cf, ints(cyc.getJSONArray("ms")),
                home, blend.getInt("msPerUnit"), blend.getInt("minMs"), blend.getInt("maxMs"),
                lim.getInt("entryMsPerUnit"), lim.getInt("minMsPerUnit"));
    }

    private static int[][] frames(JSONArray a) throws Exception {
        int[][] out = new int[a.length()][];
        for (int i = 0; i < out.length; i++) out[i] = pose(a.getJSONArray(i));
        return out;
    }

    /** 20 軸，逐軸 clamp 入校準範圍（防資料檔錯誤扯壞舵機）。 */
    private static int[] pose(JSONArray a) throws Exception {
        int[] p = new int[a.length()];
        for (int i = 0; i < p.length; i++) {
            p[i] = ApiValidator.clampServoAngle(i + 1, a.getInt(i));
        }
        return p;
    }

    private static int[] ints(JSONArray a) throws Exception {
        int[] p = new int[a.length()];
        for (int i = 0; i < p.length; i++) p[i] = a.getInt(i);
        return p;
    }

    // -- 控制 ----------------------------------------------------------------

    public String lastError() { return lastError; }

    public float baseSpeed() { return baseSpeed; }

    /** 預設（未受搖桿調節）速度，1.0–2.0。 */
    public void setBaseSpeed(float s) {
        baseSpeed = GaitWalker.clampSpeed(s);
    }

    public boolean isImprovedWalking() { return improvedWalking; }

    public String getWalkMode() { return walkMode; }

    public boolean isSafeModeEffective() {
        return WALK_MODE_SAFE.equals(walkMode);
    }

    public boolean isFastStaticEffective() {
        String m = walkMode;
        if (WALK_MODE_SAFE.equals(m)) return true;
        if (WALK_MODE_FAST.equals(m)) return true;
        if (WALK_MODE_CYCLE.equals(m)) return cycleFastActive;
        return false;
    }

    public boolean isCycleFastActive() { return cycleFastActive; }

    private final java.util.concurrent.atomic.AtomicBoolean activeWalkAccelHeld =
            new java.util.concurrent.atomic.AtomicBoolean(false);

    private void ensureWalkAccelHeldLocked() {
        DeviceStatus ds = this.deviceStatus;
        if (ds != null && activeWalkAccelHeld.compareAndSet(false, true)) {
            ds.acquireWalkAccelerometer();
        }
    }

    private void releaseWalkAccelIfHeld() {
        DeviceStatus ds = this.deviceStatus;
        if (activeWalkAccelHeld.compareAndSet(true, false) && ds != null) {
            ds.releaseWalkAccelerometer();
        }
    }

    /**
     * Sets user walk mode ("slow", "fast", or "cycle") and applies it seamlessly to any active
     * ImprovedGaitWalker session at the next flat-footed double-support boundary (NO stand-up/restart!).
     */
    public synchronized void setWalkMode(String mode) {
        String clean = normalizeWalkMode(mode);
        this.walkMode = clean;
        if (WALK_MODE_SLOW.equals(clean)) {
            this.cycleFastActive = false;
        } else if (WALK_MODE_FAST.equals(clean) || WALK_MODE_SAFE.equals(clean)) {
            this.cycleFastActive = true;
        }
        appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit().putString(KEY_WALK_MODE, clean).apply();
        // Ensure accelerometer is enabled if switching into slow or cycle while already walking
        if ((WALK_MODE_SLOW.equals(clean) || WALK_MODE_CYCLE.equals(clean))
                && ubxPlayer.isWalking() && ubxPlayer.isWalkImproved()) {
            ensureWalkAccelHeldLocked();
        }
        if (ubxPlayer.isWalking() && ubxPlayer.isWalkImproved()) {
            ubxPlayer.setWalkSafeMode(WALK_MODE_SAFE.equals(clean));
            ubxPlayer.setWalkFastStatic(isFastStaticEffective());
        }
        Log.i(TAG, "walkMode=" + clean + " safe=" + isSafeModeEffective()
                + " fastStaticEffective=" + isFastStaticEffective());
    }

    /**
     * Called by AutonomyCenter Roaming loop in Cycle mode to seamlessly toggle between
     * Fast Static Walk (far from walls) and Slow Accel Walk (approaching wall on SONAR/PIR)
     * without stopping or standing up!
     */
    public void setCycleFastActive(boolean fast) {
        if (!WALK_MODE_CYCLE.equals(walkMode)) return;
        this.cycleFastActive = fast;
        if (ubxPlayer.isWalking() && ubxPlayer.isWalkImproved()) {
            ubxPlayer.setWalkFastStatic(fast);
        }
    }

    public synchronized void setImprovedWalking(boolean on) {
        if (this.improvedWalking == on) return;
        this.improvedWalking = on;
        appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit().putBoolean(KEY_IMPROVED, on).apply();
        if (ubxPlayer.isWalking()) {
            ubxPlayer.releaseWalk();
        }
        Log.i(TAG, "improvedWalking=" + on);
    }

    private com.ubtechinc.alpha.hardware.ubx.ImprovedGaitWalker.AccelProvider buildAccelProvider() {
        final DeviceStatus ds = this.deviceStatus;
        if (ds == null) return null;
        return new com.ubtechinc.alpha.hardware.ubx.ImprovedGaitWalker.AccelProvider() {
            @Override public double[] readAccel() {
                return ds.accelSmoothed(500L);
            }
        };
    }

    private boolean startImprovedWithLifecycle(boolean back, float speed, long leaseMs) {
        boolean safe = isSafeModeEffective();
        boolean needAccel = WALK_MODE_SLOW.equals(walkMode) || WALK_MODE_CYCLE.equals(walkMode);
        return startImprovedWithFastOverride(back, speed, leaseMs, isFastStaticEffective(),
                safe, needAccel);
    }

    private boolean startImprovedWithFastOverride(boolean back, float speed, long leaseMs,
            boolean fastStatic, boolean safeWalk, boolean needAccel) {
        com.ubtechinc.alpha.hardware.DirectChestController.claimExternalMotion(2_000L);
        int[][] bounds = calBounds();
        if (needAccel) {
            ensureWalkAccelHeldLocked();
        }
        Runnable onEnd = new Runnable() {
            @Override public void run() {
                releaseWalkAccelIfHeld();
            }
        };
        boolean ok = ubxPlayer.startImprovedWalk(
                HardwareDirectManager.get(appContext).chest(),
                bounds[0], bounds[1], back, speed, leaseMs,
                fastStatic, safeWalk, buildAccelProvider(), onEnd);
        if (!ok) {
            releaseWalkAccelIfHeld();
        }
        return ok;
    }

    private int[][] calBounds() {
        if (calLo == null || calHi == null) {
            int[] lo = new int[20];
            int[] hi = new int[20];
            for (int i = 0; i < 20; i++) {
                lo[i] = ApiValidator.servoCalMin(i + 1);
                hi[i] = ApiValidator.servoCalMax(i + 1);
            }
            calLo = lo;
            calHi = hi;
        }
        return new int[][] { calLo, calHi };
    }

    /**
     * 按住（向前）：未行就起步，正在行就續租約＋更新速度。
     * @return true＝正在行（或已起步）；false＝起不到（lastError 有原因）
     */
    public boolean hold(float speed) {
        return hold(speed, false);
    }

    /**
     * 按住（本機手柄）：未行就起步，正在行與方向就更新速度＋續租約；正在行相反方向就
     * 先硬停再起步。本機 key-up 可靠，所以用 lease=0（不靠心跳；心跳線程受阻都不會
     * 行幾步就停），亦不受 {@link #STALE_START_MS} 的網頁續租去重影響（本機事件有序，
     * 放開再按同一方向要立即起回步）。
     *
     * @param back true＝向後行；false＝向前行
     * @return true＝正在行（或已起步）；false＝起不到（lastError 有原因）
     */
    public synchronized boolean holdLocal(float speed, boolean back) {
        return holdInternal(speed, back, 0L, true);
    }

    /**
     * Local hold using ImprovedGaitWalker with an explicit {@code fastStaticOverride}, without
     * ever mutating the global Home / Autonomous Life {@code walkMode} preference.
     */
    public synchronized boolean holdLocalWithFastOverride(float speed, boolean back, boolean fastStaticOverride) {
        return holdLocalWithMode(speed, back, fastStaticOverride, isSafeModeEffective());
    }

    public synchronized boolean holdLocalWithMode(float speed, boolean back,
            boolean fastStaticOverride, boolean safeWalkOverride) {
        if (!MainActivity.isBootServoReady()) {
            lastError = "booting";
            return false;
        }
        float sp = GaitWalker.clampSpeed(speed);
        String want = back ? UbxPlayer.WALK_BACK : UbxPlayer.WALK_FWD;
        boolean needAccel = !fastStaticOverride && !safeWalkOverride;
        if (needAccel) {
            ensureWalkAccelHeldLocked();
        }
        if (ubxPlayer.isWalking() && !ubxPlayer.isWalkFinishing()) {
            if (want.equals(ubxPlayer.walkName()) && ubxPlayer.isWalkImproved()) {
                ubxPlayer.setWalkLeaseMs(0L);
                ubxPlayer.setWalkSpeed(sp);
                ubxPlayer.setWalkSafeMode(safeWalkOverride);
                ubxPlayer.setWalkFastStatic(fastStaticOverride);
                ubxPlayer.beatWalk();
                return true;
            }
            ubxPlayer.stop();
        } else if (ubxPlayer.isWalking() && ubxPlayer.isWalkFinishing()
                && ubxPlayer.isWalkImproved() && want.equals(ubxPlayer.walkName())) {
            if (ubxPlayer.tryResumeWalk(0L, sp)) {
                ubxPlayer.setWalkSafeMode(safeWalkOverride);
                ubxPlayer.setWalkFastStatic(fastStaticOverride);
                return true;
            }
        }
        if (ubxPlayer.isPlaying() && !ubxPlayer.isWalking()) ubxPlayer.stop();
        boolean ok = startImprovedWithFastOverride(back, sp, 0L, fastStaticOverride, safeWalkOverride, needAccel);
        lastError = ok ? "" : ubxPlayer.lastError();
        return ok;
    }

    /**
     * 按住：未行就起步，正在行與方向就續租約＋更新速度；正在行相反方向就先硬停再起步。
     * @param back true＝向後行；false＝向前行
     * @return true＝正在行（或已起步）；false＝起不到（lastError 有原因）
     */
    public synchronized boolean hold(float speed, boolean back) {
        return holdInternal(speed, back, LEASE_MS, false);
    }

    /**
     * 觸發一段定時「改進步行」直接舵機 3D IK 行走（供小智 MCP play_action、語音指令、
     * 動作按鈕在開啟「改進步行」時取代原有 .ubx 前進／後退動畫）。到期自動平滑收步回站姿。
     */
    public synchronized boolean startTimedImprovedWalk(boolean back, float speed, long durationMs) {
        if (!MainActivity.isBootServoReady()) {
            lastError = "booting";
            return false;
        }
        float sp = GaitWalker.clampSpeed(speed);
        long dur = Math.max(1600L, Math.min(15000L, durationMs));
        String want = back ? UbxPlayer.WALK_BACK : UbxPlayer.WALK_FWD;
        // If already walking in the SAME direction with ImprovedGaitWalker, extend/resume smoothly
        // instead of hard-stopping mid-air and restarting!
        if (ubxPlayer.isWalking() && ubxPlayer.isWalkImproved() && want.equals(ubxPlayer.walkName())) {
            if (!ubxPlayer.isWalkFinishing()) {
                ubxPlayer.setWalkLeaseMs(dur);
                ubxPlayer.setWalkSpeed(sp);
                ubxPlayer.setWalkFastStatic(isFastStaticEffective());
                ubxPlayer.beatWalk();
                lastError = "";
                return true;
            }
            if (ubxPlayer.tryResumeWalk(dur, sp)) {
                ubxPlayer.setWalkFastStatic(isFastStaticEffective());
                lastError = "";
                return true;
            }
        }
        if (ubxPlayer.isPlaying()) {
            ubxPlayer.stop();
        }
        boolean ok = startImprovedWithLifecycle(back, sp, dur);
        lastError = ok ? "" : ubxPlayer.lastError();
        return ok;
    }

    private boolean holdInternal(float speed, boolean back, long leaseMs, boolean localHold) {
        if (!MainActivity.isBootServoReady()) {
            lastError = "booting";
            return false;
        }
        float sp = GaitWalker.clampSpeed(speed);
        String want = back ? UbxPlayer.WALK_BACK : UbxPlayer.WALK_FWD;
        // 放手後收步線程很快就完（放手即結束，舵機自己行回 home），所以這裡不可以
        // 靠 isWalking()：過期續租在線程完了之後才到，一樣要擋，否則會當新一次按下重新起步。
        // 本機手柄事件有序，沒有「舊 walk/start 遲到」問題，所以 localHold 不經這個閘。
        if (!localHold && want.equals(releasedName)
                && android.os.SystemClock.elapsedRealtime() - releasedAtMs < STALE_START_MS) {
            return true; // 放手前已送出的過期續租：忽略
        }
        boolean useImproved = improvedWalking;
        if (ubxPlayer.isWalking() && !ubxPlayer.isWalkFinishing()) {
            if (want.equals(ubxPlayer.walkName()) && ubxPlayer.isWalkImproved() == useImproved) {
                ubxPlayer.setWalkLeaseMs(leaseMs);
                ubxPlayer.setWalkSpeed(sp);
                if (useImproved) {
                    ubxPlayer.setWalkSafeMode(isSafeModeEffective());
                    ubxPlayer.setWalkFastStatic(isFastStaticEffective());
                }
                ubxPlayer.beatWalk();
                return true;
            }
            // 相反方向或切換步態引擎：硬停（舵機保持末位姿），下面由當前指令姿勢重新起步。
            ubxPlayer.stop();
        } else if (ubxPlayer.isWalking() && ubxPlayer.isWalkFinishing()
                && useImproved && ubxPlayer.isWalkImproved() && want.equals(ubxPlayer.walkName())) {
            // Brief release / lease hiccup before standing began -> seamlessly resume active loop!
            if (ubxPlayer.tryResumeWalk(leaseMs, sp)) {
                ubxPlayer.setWalkSafeMode(isSafeModeEffective());
                ubxPlayer.setWalkFastStatic(isFastStaticEffective());
                return true;
            }
        }
        // 普通動作播放中：搶佔（與 playActionDirect 一致）。
        if (ubxPlayer.isPlaying() && !ubxPlayer.isWalking()) ubxPlayer.stop();
        if (useImproved) {
            boolean ok = startImprovedWithLifecycle(back, sp, leaseMs);
            lastError = ok ? "" : ubxPlayer.lastError();
            return ok;
        }
        GaitProgram prog = back ? programBack() : program();
        if (prog == null) {
            lastError = "gait not loaded: " + (back ? loadErrorBack : loadError);
            return false;
        }
        // 若正收步（已放手）：startWalk 內部會截停再起。
        com.ubtechinc.alpha.hardware.DirectChestController.claimExternalMotion(2_000L);
        boolean ok = ubxPlayer.startWalk(prog, HardwareDirectManager.get(appContext).chest(),
                sp, leaseMs, want);
        lastError = ok ? "" : ubxPlayer.lastError();
        return ok;
    }

    /** 有普通動作／其他播放正在行（不是行路）？連行 tick 見到就不搶回步。 */
    public boolean isOtherPlaying() {
        return ubxPlayer.isPlaying() && !ubxPlayer.isWalking();
    }

    /** 速度續更（正在行時才有效）。 */
    public void setSpeed(float s) {
        if (ubxPlayer.isWalking()) ubxPlayer.setWalkSpeed(GaitWalker.clampSpeed(s));
    }

    /** 租約續期。 */
    public void beat() {
        if (ubxPlayer.isWalking()) ubxPlayer.beatWalk();
    }

    /** 放手：收步回站定（線程自己完結）。 */
    public void release() {
        if (ubxPlayer.isWalking()) {
            if (!ubxPlayer.isWalkFinishing()) {
                releasedName = ubxPlayer.walkName();
                releasedAtMs = android.os.SystemClock.elapsedRealtime();
            }
            ubxPlayer.releaseWalk();
        }
    }

    /** 硬停：立即截停，舵機保持末位姿。 */
    public void stopNow() {
        if (ubxPlayer.isWalking()) ubxPlayer.stop();
    }

    /** Live head gaze offset during ImprovedGaitWalker walking (degrees relative to 120/120). */
    public void setGazeOffset(double panDeg, double tiltDeg) {
        if (ubxPlayer.isWalking() && ubxPlayer.isWalkImproved()) {
            ubxPlayer.setWalkGazeOffset(panDeg, tiltDeg);
        }
    }

    public boolean isWalking() { return ubxPlayer.isWalking(); }

    /** 正在指定方向行（未放手）？back＝true 問向後，false 問向前。 */
    public boolean isWalking(boolean back) {
        return ubxPlayer.isWalking() && !ubxPlayer.isWalkFinishing()
                && (back ? UbxPlayer.WALK_BACK : UbxPlayer.WALK_FWD).equals(ubxPlayer.walkName());
    }

    // -- HTTP ----------------------------------------------------------------

    private static float speedParam(Map<String, String> q, String name, float def) {
        float v = ApiValidator.optionalFloat(q, name, def);
        if (Float.isNaN(v) || v < GaitWalker.MIN_SPEED || v > GaitWalker.MAX_SPEED) {
            throw new IllegalArgumentException("parameter '" + name + "' must be between "
                    + GaitWalker.MIN_SPEED + " and " + GaitWalker.MAX_SPEED + ", got: " + q.get(name));
        }
        return v;
    }

    /**
     * walk/start：起步或續租約（面板按住期間每 ~250ms 再叫一次，同時帶最新 speed）。
     * {@code dir=fwd|back}（預設 fwd）；正在行相反方向會先硬停再起步。
     */
    public HttpServer.ApiResponse startResponse(Map<String, String> query) {
        float sp = speedParam(query, "speed", baseSpeed);
        boolean back = "back".equals(
                ApiValidator.optionalEnum(query, "dir", new String[] {"fwd", "back"}, "fwd"));
        if (!MainActivity.isBootServoReady()) {
            return HttpServer.ApiResponse.ok("{\"ok\":false,\"error\":\"booting\"}");
        }
        if (!hold(sp, back)) {
            return HttpServer.ApiResponse.error("cannot start walk: " + lastError);
        }
        return statusResponse();
    }

    /** walk/stop：預設優雅收步；hard=true 立即硬停。 */
    public HttpServer.ApiResponse stopResponse(Map<String, String> query) {
        if (ApiValidator.optionalBoolean(query, "hard", false)) stopNow();
        else release();
        return statusResponse();
    }

    /** walk/speed：設預設速度（同時即時套用於正在行的路）。 */
    public HttpServer.ApiResponse speedResponse(Map<String, String> query) {
        float sp = speedParam(query, "value", baseSpeed);
        setBaseSpeed(sp);
        setSpeed(sp);
        return statusResponse();
    }

    /** walk/improved：查詢或切換實驗性「改進步行」直接舵機 IK 引擎。 */
    public HttpServer.ApiResponse improvedResponse(Map<String, String> query) {
        Boolean enabled = ApiValidator.optionalBooleanObject(query, "enabled");
        if (enabled == null) enabled = ApiValidator.optionalBooleanObject(query, "on");
        if (enabled != null) {
            setImprovedWalking(enabled.booleanValue());
        }
        return statusResponse();
    }

    /** walk/mode：查詢或設定步行模式（slow=370ms+加速度計防錯 / fast=快速靜態循環 / cycle=漫遊依聲納與PIR自動切換）。 */
    public HttpServer.ApiResponse modeResponse(Map<String, String> query) {
        if (query != null && query.containsKey("mode") && query.get("mode") != null && !query.get("mode").isEmpty()) {
            String m = ApiValidator.requireEnum(query, "mode",
                    new String[] { WALK_MODE_SAFE, WALK_MODE_SLOW, WALK_MODE_FAST, WALK_MODE_CYCLE });
            setWalkMode(m);
        }
        return statusResponse();
    }

    public boolean isAccelActive() { return ubxPlayer.isWalkAccelActive(); }
    public int accelMistakes() { return ubxPlayer.walkAccelMistakes(); }
    public int accelCorrections() { return ubxPlayer.walkAccelCorrections(); }
    public double tiltDeg() { return ubxPlayer.walkTiltDeg(); }

    public HttpServer.ApiResponse statusResponse() {
        String activeStyle = isFastStaticEffective() ? "fast_static" : "slow_accel";
        return HttpServer.ApiResponse.ok("{\"ok\":true," + ubxPlayer.walkStatusJson()
                + ",\"defaultSpeed\":" + baseSpeed
                + ",\"leaseMs\":" + LEASE_MS
                + ",\"improved\":" + improvedWalking
                + ",\"walkMode\":\"" + walkMode + "\""
                + ",\"activeWalkStyle\":\"" + activeStyle + "\""
                + ",\"loaded\":" + (program != null)
                + ",\"loadedBack\":" + (programBack != null)
                + ",\"error\":\"" + JsonUtil.esc(lastError.isEmpty() ? loadError : lastError) + "\"}");
    }
}
