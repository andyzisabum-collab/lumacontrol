package com.ubtechinc.alpha.hardware;

// 2026-09: StaticValue/DeveloperPacketData 已由 ubtechalpha2robot module 搬入
// 本 package (RobotWire/DeveloperPacketData)，不再依賴 SDK。

/**
 * 胸板 MCU 的直驅封裝：舵機、聲納、PIR、固件升級。
 * 協議來自 1.1.7.3.20 的 StaticValue + AIDL_REFERENCE 第5章，
 * 但走 DirectSerialPort 而不是 Alpha2SerialServiceUtil 的 binder。
 * 正常中文注釋：便於後續維護。
 */
public final class DirectChestController {
    private final DirectSerialPort port;

    public DirectChestController(DirectSerialPort port) { this.port = port; }

    /** 0-255 鉗位（防靜默截 byte wrap 猛扯舵機）。 */
    private static int clampAngle(int v) {
        if (v < 0) { android.util.Log.w("DirectChest", "angle clamp 0 (was " + v + ")"); return 0; }
        if (v > 255) { android.util.Log.w("DirectChest", "angle clamp 255 (was " + v + ")"); return 255; }
        return v;
    }

    /** time 20-32767 鉗位（spec 上限，見 servo/one）。 */
    private static short clampTime(int time) {
        if (time < 20) return 20;
        if (time > 32767) return 32767;
        return (short) time;
    }

    /** 0-255 靜默鉗位（聲納／群舵機用，不 log）。 */
    private static int clampByte(int v) {
        if (v < 0) return 0;
        if (v > 255) return 255;
        return v;
    }

    public boolean open() { return port.open(); }
    public void close() { port.close(); }
    public boolean isAvailable() { return port.isAvailable(); }
    /** 高頻控制（policy fast 模式）時關閉每幀 TX log。 */
    public void setQuietTx(boolean quiet) { port.setQuietTx(quiet); }
    public void setFrameListener(DirectSerialPort.OnFrameListener l) { port.addListener(l); }

    // -- 外部動作優先權鎖（防 LivingIdle 同跳舞／行路／單軸／IK 搶舵機） --------
    // 所有非 idle 嘅舵機指令（動作播放、步行、單軸、全組、IK、開機企直、手柄）都經本類落胸板，
    // 一律標記 externalMotionUntilNs；LivingIdle 只走 setAllServosIdle()，唔會延長呢個時限，
    // 亦會喺送出最後一刻原子檢查，確保零衝突；等外部動作做完並企穩後自動交返俾 idle。
    private static final long EXTERNAL_MOTION_SETTLE_MS = 1_100L;
    private static final long MAX_IDLE_SETTLE_REPORT_MS = 900L;
    private static final Object MOTION_CLAIM_LOCK = new Object();
    private static volatile long sExternalMotionUntilNs = 0L;
    private static volatile long sLastIdleMoveEndNs = 0L;

    /** 主動預留外部動作優先權（例如正解析 .ubx 舞步檔／準備起步之前立即叫停 idle）。 */
    public static void claimExternalMotion(long holdMs) {
        if (holdMs <= 0L) return;
        long targetNs = System.nanoTime() + holdMs * 1_000_000L;
        synchronized (MOTION_CLAIM_LOCK) {
            if (targetNs > sExternalMotionUntilNs) {
                sExternalMotionUntilNs = targetNs;
            }
        }
    }

    /** 任何外部動作／跳舞／步行／手動移舵機係咪仲運作緊或未完全企穩。 */
    public static boolean isExternalMotionActive() {
        return System.nanoTime() < sExternalMotionUntilNs;
    }

    /**
     * Remaining milliseconds before the most recent Living Presence idle servo command finishes
     * executing on the chest MCU. UbxPlayer waits out this window before starting dance music
     * so Frame 0 never collides with an in-flight 440–760 ms idle interpolation.
     */
    public static long remainingIdleSettleMs() {
        long remNs = sLastIdleMoveEndNs - System.nanoTime();
        if (remNs <= 0L) return 0L;
        long remMs = (remNs + 999_999L) / 1_000_000L;
        return Math.min(MAX_IDLE_SETTLE_REPORT_MS, remMs);
    }

    /**
     * Global mutex serializing ALL Authority #1 (Slacken Servos / Power Back On) checks,
     * Authority #2 (Choreograph / ServoEnableMask) checks, UART TX writes, and torque-cut frames
     * so no in-flight cmd 3/5/52/0x19/0x40/0x01/0x35 can ever land after a Slacken or Mute press.
     */
    private static final Object SERVO_TX_LOCK = new Object();
    /** Non-zero while Slacken Servos (Authority #1) is claiming priority so loops abort immediately. */
    private static final java.util.concurrent.atomic.AtomicInteger sPendingSlackenPriority =
            new java.util.concurrent.atomic.AtomicInteger(0);
    /** Non-zero while a Choreograph mute (Authority #2) is claiming priority so loops yield immediately. */
    private static final java.util.concurrent.atomic.AtomicInteger sPendingMutePriority =
            new java.util.concurrent.atomic.AtomicInteger(0);
    /** Authority #1 RAM latch: true while Slacken Servos is active until Home > Power Back On is pressed. */
    private static volatile boolean sGlobalSlackened = false;
    /** When true (Autonomous Life active), sendAllServos() uses per-servo cmd 5; when false, ServoEnableMask (Choreograph) still decides. */
    private static volatile boolean sForceCmd5 = false;

    public static void setForceCmd5(boolean force) {
        sForceCmd5 = force;
    }

    public static boolean isForceCmd5() {
        return sForceCmd5;
    }
    /** Shutdown latch: true once chest 0x83 or Power Off begins so Living Presence/motion never fight power-off crouch. */
    private static volatile boolean sShuttingDown = false;
    private static volatile long sLastMaskBlockWarnMs = 0L;
    private static volatile long sLastSlackenBlockWarnMs = 0L;
    private static volatile long sLastShutdownBlockWarnMs = 0L;

    public static boolean isGlobalSlackened() {
        return sGlobalSlackened;
    }

    public static boolean isShuttingDown() {
        return sShuttingDown;
    }

    public static void setShuttingDown(boolean shuttingDown) {
        if (shuttingDown) {
            // Flip immediately BEFORE waiting on SERVO_TX_LOCK so any in-flight LivingIdle
            // or multi-servo loop aborts on its very next instruction.
            sShuttingDown = true;
            synchronized (SERVO_TX_LOCK) {
                sShuttingDown = true;
            }
            android.util.Log.i("DirectChest", "Shutdown servo gate LATCHED — all servo motion/idle/wake blocked");
        } else {
            synchronized (SERVO_TX_LOCK) {
                sShuttingDown = false;
            }
        }
    }

    public static void setGlobalSlackened(boolean slackened) {
        if (slackened) {
            sPendingSlackenPriority.incrementAndGet();
            try {
                // Authority #1: flip latch IMMEDIATELY BEFORE waiting on SERVO_TX_LOCK so any
                // in-progress multi-servo loop aborts on its very next step without delay.
                sGlobalSlackened = true;
                synchronized (SERVO_TX_LOCK) {
                    sGlobalSlackened = true;
                }
            } finally {
                sPendingSlackenPriority.decrementAndGet();
            }
        } else {
            synchronized (SERVO_TX_LOCK) {
                sGlobalSlackened = false;
            }
        }
        android.util.Log.i("DirectChest", "Global slacken gate (#1 priority) -> " + slackened);
    }

    private static void warnBlocked(String msg) {
        long now = System.currentTimeMillis();
        if (now - sLastMaskBlockWarnMs >= 5_000L) {
            sLastMaskBlockWarnMs = now;
            android.util.Log.w("DirectChest", "BLOCKED by Choreograph/ServoEnableMask (#2): " + msg);
        }
    }

    private static void warnSlackenBlocked(String msg) {
        long now = System.currentTimeMillis();
        if (now - sLastSlackenBlockWarnMs >= 5_000L) {
            sLastSlackenBlockWarnMs = now;
            android.util.Log.w("DirectChest", "BLOCKED by Slacken Servos (#1 priority, waiting for Home > Power Back On): " + msg);
        }
    }

    static boolean isBlockedByGlobalSlacken(byte cmd, byte[] param, int off, int len) {
        if (!sGlobalSlackened) return false;
        int c = cmd & 0xFF;
        // Block ALL servo motion, query, config, upgrade, and read commands while slackened.
        if (c == (RobotWire.CHEST_CMD_SENDMOTOR & 0xFF)
                || c == (RobotWire.CHEST_SET_ALL_ANGLE & 0xFF)
                || c == (RobotWire.CHES_CMD_MOTORANGLE & 0xFF)
                || c == 6
                || c == (RobotWire.CHEST_CMD_MODIFY_SERVO_ID & 0xFF)
                || c == (RobotWire.CHEST_CMD_WRITE_TRIM & 0xFF)
                || c == (RobotWire.CHEST_CMD_READ_SERVO & 0xFF)
                || c == (RobotWire.CHEST_CMD_READ_MOTOR_VERSION & 0xFF)
                || c == (RobotWire.CHEST_CMD_UPGRADE_MOTOR_START & 0xFF)
                || c == (RobotWire.CHEST_CMD_UPGRADE_MOTOR_PAGE & 0xFF)
                || c == 23
                || c == (RobotWire.CHEST_CMD_READ_MOTOR_HARDWARE & 0xFF)) {
            warnSlackenBlocked("cmd=" + c);
            return true;
        }
        // Fail-closed: block chest START (0x01) which triggers MCU power/servo initialization.
        if (c == (RobotWire.CHEST_CMD_START & 0xFF)) {
            warnSlackenBlocked("CHEST_CMD_START (0x01)");
            return true;
        }
        // Fail-closed: block charge-play query/enable (0x35 [2] triggers servo scan mode 11; [1] enables charge play).
        // Only explicit 0x35 [0] (off) is permitted while slackened.
        if (c == (RobotWire.CHEST_CMD_CHANGE_PLAY & 0xFF)
                && (param == null || len < 1 || (param[off] & 0xFF) != 0)) {
            warnSlackenBlocked("CHARGE_PLAY (0x35)");
            return true;
        }
        // Fail-closed: only explicit 0x19 [0] (MOTOR_POWER OFF) is allowed while slackened.
        if (c == 0x19 && (param == null || len < 1 || param[off] != 0)) {
            warnSlackenBlocked("MOTOR_POWER ON/UNKNOWN (0x19)");
            return true;
        }
        // Fail-closed: only explicit 0x40 [1,1] (enter power save) is allowed while slackened.
        if (c == (RobotWire.CHEST_POWER_SAVE & 0xFF)
                && (param == null || len < 1 || param[off] == 0)) {
            warnSlackenBlocked("POWER_SAVE EXIT/UNKNOWN (0x40)");
            return true;
        }
        return false;
    }

    private static void warnShutdownBlocked(String msg) {
        long now = System.currentTimeMillis();
        if (now - sLastShutdownBlockWarnMs >= 5_000L) {
            sLastShutdownBlockWarnMs = now;
            android.util.Log.w("DirectChest", "BLOCKED by power-off shutdown latch: " + msg);
        }
    }

    /**
     * Blocks all servo motion, idle poses, config, upgrade, reads (including cmd 6 so nothing cuts
     * torque mid-crouch), and wake/power-save-exit commands once shutdown (0x83 / Power Off) starts.
     * Explicitly allows shutdown handshake 0x02[0], motor power off 0x19[0], power save enter
     * 0x40[1,1], and charge-play off 0x35[0].
     */
    static boolean isBlockedByShutdown(byte cmd, byte[] param, int off, int len) {
        if (!sShuttingDown) return false;
        int c = cmd & 0xFF;
        if (c == (RobotWire.CHEST_CMD_SENDMOTOR & 0xFF)
                || c == (RobotWire.CHEST_SET_ALL_ANGLE & 0xFF)
                || c == (RobotWire.CHES_CMD_MOTORANGLE & 0xFF)
                || c == 6
                || c == (RobotWire.CHEST_CMD_MODIFY_SERVO_ID & 0xFF)
                || c == (RobotWire.CHEST_CMD_WRITE_TRIM & 0xFF)
                || c == (RobotWire.CHEST_CMD_READ_SERVO & 0xFF)
                || c == (RobotWire.CHEST_CMD_READ_MOTOR_VERSION & 0xFF)
                || c == (RobotWire.CHEST_CMD_UPGRADE_MOTOR_START & 0xFF)
                || c == (RobotWire.CHEST_CMD_UPGRADE_MOTOR_PAGE & 0xFF)
                || c == 23
                || c == (RobotWire.CHEST_CMD_READ_MOTOR_HARDWARE & 0xFF)) {
            warnShutdownBlocked("cmd=" + c);
            return true;
        }
        if (c == (RobotWire.CHEST_CMD_START & 0xFF)) {
            warnShutdownBlocked("CHEST_CMD_START (0x01)");
            return true;
        }
        if (c == (RobotWire.CHEST_CMD_CHANGE_PLAY & 0xFF)
                && (param == null || len < 1 || (param[off] & 0xFF) != 0)) {
            warnShutdownBlocked("CHARGE_PLAY (0x35)");
            return true;
        }
        if (c == 0x19 && (param == null || len < 1 || param[off] != 0)) {
            warnShutdownBlocked("MOTOR_POWER ON/UNKNOWN (0x19)");
            return true;
        }
        if (c == (RobotWire.CHEST_POWER_SAVE & 0xFF)
                && (param == null || len < 1 || param[off] == 0)) {
            warnShutdownBlocked("POWER_SAVE EXIT/UNKNOWN (0x40)");
            return true;
        }
        return false;
    }

    /** 單舵機：用本 package 的 DeveloperPacketData 打包，保持與原廠完全一致 */
    public boolean setSingleServo(byte id, int angle, short time) {
        if (id < 1 || id > 22) return false;
        if (sShuttingDown) { warnShutdownBlocked("setSingleServo id=" + id); return false; }
        if (MotionLock.refusesTx()) return false; // 低電量運動鎖
        // 角度單位與 servo/one 一致（0-255；MCP schema 與 spec 上限）：不鉗位直接
        // 截 byte 會 wrap 猛扯。time 照舊下限 20，上限跟 spec 32767。
        angle = clampAngle(angle);
        time = clampTime(time);
        if (sGlobalSlackened || sPendingSlackenPriority.get() > 0) {
            warnSlackenBlocked("setSingleServo id=" + id);
            return false;
        }
        synchronized (SERVO_TX_LOCK) {
            if (sShuttingDown) { warnShutdownBlocked("setSingleServo id=" + id); return false; }
            // Authority #1: Slacken Servos / Home > Power Back On latch
            if (sGlobalSlackened || sPendingSlackenPriority.get() > 0) {
                warnSlackenBlocked("setSingleServo id=" + id);
                return false;
            }
            // Authority #2: Choreograph / ServoEnableMask
            if (!ServoEnableMask.isEnabled(id)) return false;
            claimExternalMotion((long) time + EXTERNAL_MOTION_SETTLE_MS);
            sLastIdleMoveEndNs = 0L;
            DeveloperPacketData p = new DeveloperPacketData(5);
            p.putByte(id);
            p.putByte((byte) ((angle >> 8) & 0xFF));
            p.putByte((byte) (angle & 0xFF));
            p.putShort_(time);
            return port.send(RobotWire.CHES_CMD_MOTORANGLE, p.getBuffer());
        }
    }

    /**
     * 動作播放幀（跳舞/.ubx／步行）：固定 cmd 3，payload [20軸byte + short time]。
     * 官方 1.1.7.3 {@code PlayMotorBlockData} 都是 cmd 3，兩代胸板一致；
     * 5-mic 實機亦證實 cmd 3 會動。
     * 兼容 20 或 22 軸：22 時前 20 走 cmd3，21/22 各補一發 cmd05（與 time）。
     */
    public boolean playAllServos(int[] angles, short time) {
        claimExternalMotion((long) clampTime(time) + EXTERNAL_MOTION_SETTLE_MS);
        sLastIdleMoveEndNs = 0L;
        return sendAllServos(angles, time, RobotWire.CHEST_CMD_SENDMOTOR);
    }

    /**
     * 伺服頁「全組」/ 開機站姿：payload 與動作幀，但 command 按版本分：
     * 5-mic 用 cmd 3（本 repo 5-mic 實測 cmd 52 有 ACK 不動）；
     * 2-mic 用官方 0x34（cmd 52）——官方 Alpha2RobotApi.sendFreeAngle 與
     * AlphaMainSeviceImpl.robotStandup 原文，舊胸板行這個。
     * 單舵機微調一律 cmd 5（setSingleServo）。
     */
    public boolean setAllServos(int[] angles, short time) {
        if (sShuttingDown) { warnShutdownBlocked("setAllServos"); return false; }
        claimExternalMotion((long) clampTime(time) + EXTERNAL_MOTION_SETTLE_MS);
        sLastIdleMoveEndNs = 0L;
        byte cmd = HardwareVersion.is2Mic()
                ? RobotWire.CHEST_SET_ALL_ANGLE      // 2-mic 官方 0x34
                : RobotWire.CHEST_CMD_SENDMOTOR;     // 5-mic 實測會動的 cmd 3
        return sendAllServos(angles, time, cmd);
    }

    /**
     * LivingIdle 專用全組指令：不會觸發外部優先權鎖，並在送出前最後一刻原子檢查
     * {@link #isExternalMotionActive()} 與關機閘門，確保永遠不會打斷任何舞蹈、步行、手動動作
     * 或電源鍵關機下蹲。
     */
    public boolean setAllServosIdle(int[] angles, short time) {
        if (sShuttingDown || sGlobalSlackened) return false;
        short clamped = clampTime(time);
        byte cmd = HardwareVersion.is2Mic()
                ? RobotWire.CHEST_SET_ALL_ANGLE
                : RobotWire.CHEST_CMD_SENDMOTOR;
        synchronized (MOTION_CLAIM_LOCK) {
            if (sShuttingDown || sGlobalSlackened || isExternalMotionActive()) return false;
            boolean sent = sendAllServos(angles, clamped, cmd);
            if (sent) {
                sLastIdleMoveEndNs = System.nanoTime() + (long) clamped * 1_000_000L;
            }
            return sent;
        }
    }

    /**
     * Only upper-body servos (arms/elbows 1..6, wrists 17..18, head 19..20) may be animated by
     * Living Presence. Leg servos (7..16) are strictly excluded so Living Presence can NEVER fight
     * the chest MCU's physical power-button crouch/shutdown sequence or jerk the legs backward.
     */
    public static boolean isUpperBodyIdleServoId(int id) {
        return (id >= 1 && id <= 6) || (id >= 17 && id <= 20);
    }

    /**
     * Living Presence upper-body-only TX: sends per-servo {@code cmd 5} frames strictly for
     * changed arms/wrists/head servos (1..6, 17..20) and NEVER sends {@code cmd 3} or any command
     * to legs (7..16). Never claims external motion priority.
     *
     * @return number of frames written (&gt;= 0), or {@code -1} if preempted/blocked by shutdown,
     *         Slacken Servos, MotionLock, or external motion.
     */
    public int setUpperBodyServosIdle(int[] ids, int[] angles, short time) {
        if (sShuttingDown || sGlobalSlackened || sPendingSlackenPriority.get() > 0 || MotionLock.refusesTx()) {
            return -1;
        }
        if (ids == null || angles == null || ids.length == 0 || ids.length != angles.length) {
            return 0;
        }
        short clamped = clampTime(time);
        int sent = 0;
        for (int i = 0; i < ids.length; i++) {
            int id = ids[i];
            if (!isUpperBodyIdleServoId(id)) continue; // hard guard: NEVER touch legs 7-16 or extras 21-22
            if (sShuttingDown || sGlobalSlackened || sPendingSlackenPriority.get() > 0 || MotionLock.refusesTx()) {
                return -1;
            }
            if (!ServoEnableMask.isEnabled(id)) continue;
            int yields = 0;
            while (sPendingMutePriority.get() > 0 && yields < 64) {
                if (sShuttingDown || sGlobalSlackened || sPendingSlackenPriority.get() > 0) return -1;
                yields++;
                Thread.yield();
            }
            synchronized (MOTION_CLAIM_LOCK) {
                if (sShuttingDown || sGlobalSlackened || sPendingSlackenPriority.get() > 0
                        || isExternalMotionActive() || MotionLock.refusesTx()) {
                    return -1;
                }
                boolean ok;
                synchronized (SERVO_TX_LOCK) {
                    if (sShuttingDown || sGlobalSlackened || sPendingSlackenPriority.get() > 0
                            || MotionLock.refusesTx()) {
                        return -1;
                    }
                    if (!ServoEnableMask.isEnabled(id)) continue;
                    ok = sendSingleServoNoClaim((byte) id, angles[i], clamped);
                }
                if (ok) {
                    sent++;
                    sLastIdleMoveEndNs = System.nanoTime() + (long) clamped * 1_000_000L;
                }
            }
        }
        return sent;
    }

    private boolean sendSingleServoNoClaim(byte id, int angle, short time) {
        if (id < 1 || id > 22) return false;
        if (sShuttingDown || sGlobalSlackened || MotionLock.refusesTx()) return false;
        if (!ServoEnableMask.isEnabled(id)) return false;
        angle = clampAngle(angle);
        time = clampTime(time);
        DeveloperPacketData p = new DeveloperPacketData(5);
        p.putByte(id);
        p.putByte((byte) ((angle >> 8) & 0xFF));
        p.putByte((byte) (angle & 0xFF));
        p.putShort_(time);
        return port.send(RobotWire.CHES_CMD_MOTORANGLE, p.getBuffer());
    }

    private boolean sendAllServos(int[] angles, short time, byte cmd) {
        if (angles == null || (angles.length != 20 && angles.length != 22)) return false;
        if (sShuttingDown) {
            warnShutdownBlocked("sendAllServos cmd=" + (cmd & 0xFF));
            return false;
        }
        if (sGlobalSlackened || sPendingSlackenPriority.get() > 0) {
            warnSlackenBlocked("sendAllServos cmd=" + (cmd & 0xFF));
            return false;
        }
        if (MotionLock.refusesTx()) return false; // 低電量運動鎖
        time = clampTime(time);
        boolean fallbackPerServo = sForceCmd5 || !ServoEnableMask.allCoreEnabled();
        if (!fallbackPerServo) {
            synchronized (SERVO_TX_LOCK) {
                if (sShuttingDown) {
                    warnShutdownBlocked("sendAllServos cmd=" + (cmd & 0xFF));
                    return false;
                }
                if (sGlobalSlackened || sPendingSlackenPriority.get() > 0) {
                    warnSlackenBlocked("sendAllServos cmd=" + (cmd & 0xFF));
                    return false;
                }
                if (sPendingMutePriority.get() > 0 || sForceCmd5 || !ServoEnableMask.allCoreEnabled()) {
                    fallbackPerServo = true;
                } else {
                    int[] first20 = angles.length == 20 ? angles : java.util.Arrays.copyOf(angles, 20);
                    DeveloperPacketData p = new DeveloperPacketData(22);
                    for (int a : first20) {
                        p.putByte((byte) clampByte(a));
                    }
                    p.putShort_(time);
                    boolean ok = port.send(cmd, p.getBuffer());
                    if (angles.length == 22) {
                        // 21/22 各自按啟用狀態發；關了就跳過（不當失敗）。
                        boolean ok21 = !ServoEnableMask.isEnabled(21) || sendSingleServoNoClaim((byte) 21, angles[20], time);
                        boolean ok22 = !ServoEnableMask.isEnabled(22) || sendSingleServoNoClaim((byte) 22, angles[21], time);
                        return ok && ok21 && ok22;
                    }
                    return ok;
                }
            }
        }
        // 1-20 有舵機關了（或靜音優先搶佔剛到）：改逐粒 cmd05 並逐粒取鎖，
        // 令 Slacken Servos (#1) 與 Choreograph 靜音 (#2) 唔使等剩餘 19 粒 flush 即刻插隊切扭力。
        boolean any = false, ok = true;
        for (int i = 0; i < angles.length; i++) {
            int id = i + 1;
            if (sShuttingDown || sGlobalSlackened || sPendingSlackenPriority.get() > 0) return false;
            if (!ServoEnableMask.isEnabled(id)) continue;
            int yields = 0;
            while (sPendingMutePriority.get() > 0 && yields < 64) {
                if (sShuttingDown || sGlobalSlackened || sPendingSlackenPriority.get() > 0) return false;
                yields++;
                Thread.yield();
            }
            if (sShuttingDown || sGlobalSlackened || sPendingSlackenPriority.get() > 0 || MotionLock.refusesTx()) return false;
            if (!ServoEnableMask.isEnabled(id)) continue;
            synchronized (SERVO_TX_LOCK) {
                if (sShuttingDown) {
                    warnShutdownBlocked("sendAllServos cmd=" + (cmd & 0xFF));
                    return false;
                }
                if (sGlobalSlackened || sPendingSlackenPriority.get() > 0) {
                    warnSlackenBlocked("sendAllServos cmd=" + (cmd & 0xFF));
                    return false;
                }
                if (!ServoEnableMask.isEnabled(id)) continue;
                any = true;
                ok &= sendSingleServoNoClaim((byte) id, angles[i], time);
            }
        }
        return any && ok;
    }

    /**
     * Authority #1 ABSOLUTE SLACKEN: flips {@code sGlobalSlackened = true} IMMEDIATELY before
     * waiting on {@link #SERVO_TX_LOCK}, preempts every active multi-servo loop, then immediately
     * transmits raw cmd 6 torque-cut frames to ALL 22 servos (bypassing {@link ServoEnableMask}
     * and {@link MotionLock}) without modifying Choreograph's remembered mute mask.
     * Also schedules aggressive follow-up re-cuts to kill any frame already buffered in the MCU.
     */
    public int slackenAllServosImmediate() {
        sPendingSlackenPriority.incrementAndGet();
        int sent = 0;
        try {
            sGlobalSlackened = true;
            synchronized (SERVO_TX_LOCK) {
                sGlobalSlackened = true;
                if (port.isAvailable()) {
                    for (int id = 1; id <= ServoEnableMask.COUNT; id++) {
                        if (sendRawTorqueCutLocked(id)) {
                            sent++;
                        }
                    }
                }
            }
        } finally {
            sPendingSlackenPriority.decrementAndGet();
        }
        if (port.isAvailable()) {
            scheduleFollowUpSlackenReCut();
        }
        return sent;
    }

    /**
     * Authority #2 instant mute (Choreograph): flips {@code runtimeDisabledMask} IMMEDIATELY before
     * waiting on {@link #SERVO_TX_LOCK} (so any running per-servo loop skips {@code id} at once),
     * signals {@link #sPendingMutePriority} to preempt active multi-servo loops, then re-asserts
     * the mute bit and transmits a raw cmd 6 torque-cut frame atomically under {@link #SERVO_TX_LOCK}.
     */
    public boolean muteServoAndCutTorque(int id) {
        if (id < 1 || id > ServoEnableMask.COUNT) return false;
        sPendingMutePriority.incrementAndGet();
        try {
            // Flip mask BEFORE acquiring lock so in-flight loops skip this servo immediately.
            ServoEnableMask.setRuntimeDisabled(id, true);
            synchronized (SERVO_TX_LOCK) {
                ServoEnableMask.setRuntimeDisabled(id, true);
                return sendRawTorqueCutLocked(id);
            }
        } finally {
            sPendingMutePriority.decrementAndGet();
        }
    }

    /**
     * Schedules bounded follow-up cmd 6 torque-cut passes on a daemon thread so any frame already
     * buffered inside the chest MCU UART FIFO when mute was pressed cannot leave torque energized.
     * Stops immediately for {@code id} if the user manually unmutes it.
     */
    public void scheduleFollowUpTorqueCut(final int id, final Runnable onBeforeEachCut) {
        if (id < 1 || id > ServoEnableMask.COUNT) return;
        Thread t = new Thread(new Runnable() {
            @Override public void run() {
                long[] gaps = new long[]{40L, 120L, 220L, 420L};
                for (long g : gaps) {
                    try { Thread.sleep(g); } catch (InterruptedException e) { Thread.currentThread().interrupt(); return; }
                    if (sShuttingDown || !ServoEnableMask.isRuntimeDisabled(id)) return;
                    if (onBeforeEachCut != null) {
                        try { onBeforeEachCut.run(); } catch (Throwable ignored) {}
                    }
                    if (!cutTorqueIfRuntimeDisabled(id)) {
                        if (sShuttingDown || !ServoEnableMask.isRuntimeDisabled(id)) return;
                    }
                }
            }
        }, "ChoreoCut-" + id);
        t.setDaemon(true);
        t.start();
    }

    /** Sends a follow-up raw cmd 6 torque-cut frame ONLY while {@code id} is runtime-disabled. */
    public boolean cutTorqueIfRuntimeDisabled(int id) {
        if (sShuttingDown || id < 1 || id > ServoEnableMask.COUNT) return false;
        synchronized (SERVO_TX_LOCK) {
            if (sShuttingDown || !ServoEnableMask.isRuntimeDisabled(id)) return false;
            return sendRawTorqueCutLocked(id);
        }
    }

    private boolean sendRawTorqueCutLocked(int id) {
        if (!port.isAvailable()) return false;
        int sum = (8 + 6 + id) & 0xFF;
        byte[] frame = new byte[]{(byte) 0xF8, (byte) 0x8F, 0x08, 0x00, 0x00,
                0x06, (byte) id, (byte) sum, (byte) 0xED};
        return port.sendRaw(frame);
    }

    private boolean reCutRuntimeDisabledLocked() {
        if (sShuttingDown) return false;
        int maskNow = ServoEnableMask.getRuntimeDisabledMask();
        if (maskNow == 0) return false;
        boolean any = false;
        for (int id = 1; id <= ServoEnableMask.COUNT; id++) {
            if ((maskNow & (1 << (id - 1))) != 0) {
                any |= sendRawTorqueCutLocked(id);
            }
        }
        return any;
    }

    private void scheduleFollowUpRuntimeReCut() {
        if (sShuttingDown || ServoEnableMask.getRuntimeDisabledMask() == 0) return;
        Thread t = new Thread(new Runnable() {
            @Override public void run() {
                long[] gaps = new long[]{50L, 150L, 300L, 450L};
                for (long g : gaps) {
                    try { Thread.sleep(g); } catch (InterruptedException e) { Thread.currentThread().interrupt(); return; }
                    if (sShuttingDown || ServoEnableMask.getRuntimeDisabledMask() == 0) return;
                    synchronized (SERVO_TX_LOCK) {
                        reCutRuntimeDisabledLocked();
                    }
                }
            }
        }, "ChoreoReCut");
        t.setDaemon(true);
        t.start();
    }

    /**
     * After chest-level wake/handshake commands (START 0x01, charge-play query 0x35[2],
     * power-save exit 0x40[0,0], or motor power on 0x19[1]), immediately re-cut torque on every
     * Choreograph-muted servo in case the chest MCU firmware attempts to re-energize servos.
     */
    private void reCutRuntimeDisabledServos(boolean scheduleFollowUp) {
        if (sShuttingDown || ServoEnableMask.getRuntimeDisabledMask() == 0) return;
        synchronized (SERVO_TX_LOCK) {
            reCutRuntimeDisabledLocked();
        }
        if (scheduleFollowUp) {
            scheduleFollowUpRuntimeReCut();
        }
    }

    /**
     * Public hook for external chest events (e.g. DC charger plug-in 0x8A / 0x80) to re-cut
     * torque on every Choreograph-muted servo if the chest MCU firmware resets servo state.
     */
    public void reCutRuntimeDisabledOnExternalEvent() {
        if (sShuttingDown) return;
        reCutRuntimeDisabledServos(true);
    }

    private boolean reCutAllIfGlobalSlackenedLocked() {
        if (sShuttingDown || !sGlobalSlackened || !port.isAvailable()) return false;
        boolean any = false;
        for (int id = 1; id <= ServoEnableMask.COUNT; id++) {
            any |= sendRawTorqueCutLocked(id);
        }
        return any;
    }

    private void scheduleFollowUpSlackenReCut() {
        if (sShuttingDown || !sGlobalSlackened) return;
        Thread t = new Thread(new Runnable() {
            @Override public void run() {
                long[] delays = new long[]{40L, 120L, 260L, 500L, 900L};
                for (long d : delays) {
                    try { Thread.sleep(d); } catch (InterruptedException e) { Thread.currentThread().interrupt(); return; }
                    if (sShuttingDown || !sGlobalSlackened) return;
                    synchronized (SERVO_TX_LOCK) {
                        reCutAllIfGlobalSlackenedLocked();
                    }
                }
            }
        }, "SlackenReCut");
        t.setDaemon(true);
        t.start();
    }

    /**
     * While Slacken Servos (Authority #1) is latched, immediately re-cuts torque (cmd 6) on all
     * servos (1..COUNT) in case the chest MCU firmware wakes servos on DC plug-in or handshake.
     */
    public boolean reCutAllIfGlobalSlackened(boolean scheduleFollowUp) {
        if (!sGlobalSlackened || !port.isAvailable()) return false;
        boolean any;
        synchronized (SERVO_TX_LOCK) {
            any = reCutAllIfGlobalSlackenedLocked();
        }
        if (scheduleFollowUp) {
            scheduleFollowUpSlackenReCut();
        }
        return any;
    }

    static boolean isWakeOrHandshakeCmd(byte cmd, byte[] param, int off, int len) {
        int c = cmd & 0xFF;
        if (c == (RobotWire.CHEST_CMD_START & 0xFF)) return true; // 0x01
        if (c == (RobotWire.CHEST_CMD_CHANGE_PLAY & 0xFF)) return param != null && len >= 1 && (param[off] & 0xFF) == 2; // 0x35 [2]
        if (c == (RobotWire.CHEST_POWER_SAVE & 0xFF)) return param != null && len >= 1 && param[off] == 0; // 0x40 [0,0]
        if (c == 0x19) return param != null && len >= 1 && param[off] != 0; // MOTOR_POWER ON
        return false;
    }

    static boolean isBlockedByServoMask(byte cmd, byte[] param, int off, int len) {
        int c = cmd & 0xFF;
        if (c == (RobotWire.CHEST_CMD_SENDMOTOR & 0xFF) || c == (RobotWire.CHEST_SET_ALL_ANGLE & 0xFF)) {
            if (!ServoEnableMask.allCoreEnabled()) {
                warnBlocked("bulk cmd=" + c);
                return true;
            }
            return false;
        }
        if (c == (RobotWire.CHEST_CMD_MODIFY_SERVO_ID & 0xFF)) {
            if (param == null || len < 2) {
                if (!ServoEnableMask.allEnabled()) {
                    warnBlocked("modifyId short payload");
                    return true;
                }
                return false;
            }
            int oldId = param[off] & 0xFF;
            int newId = param[off + 1] & 0xFF;
            if (!ServoEnableMask.isEnabled(oldId) || !ServoEnableMask.isEnabled(newId)) {
                warnBlocked("modifyId " + oldId + "->" + newId);
                return true;
            }
            return false;
        }
        // Single-servo commands (5 move, 6 abs/relax, 12 trim, 13 read, 14 ver, 16/17 fw, 23 back, 33 hw)
        if (c == (RobotWire.CHES_CMD_MOTORANGLE & 0xFF)
                || c == 6
                || c == (RobotWire.CHEST_CMD_WRITE_TRIM & 0xFF)
                || c == (RobotWire.CHEST_CMD_READ_SERVO & 0xFF)
                || c == (RobotWire.CHEST_CMD_READ_MOTOR_VERSION & 0xFF)
                || c == (RobotWire.CHEST_CMD_UPGRADE_MOTOR_START & 0xFF)
                || c == (RobotWire.CHEST_CMD_UPGRADE_MOTOR_PAGE & 0xFF)
                || c == 23
                || c == (RobotWire.CHEST_CMD_READ_MOTOR_HARDWARE & 0xFF)) {
            if (param == null || len < 1) {
                if (!ServoEnableMask.allEnabled()) {
                    warnBlocked("cmd=" + c + " missing id");
                    return true;
                }
                return false;
            }
            int id = param[off] & 0xFF;
            if (id < 1 || id > ServoEnableMask.COUNT) {
                // Broadcast / unknown target (e.g. cmd 6 id=0x00/0xFE/0xFF)
                if (!ServoEnableMask.allEnabled()) {
                    warnBlocked("cmd=" + c + " broadcast id=" + id);
                    return true;
                }
                return false;
            }
            if (!ServoEnableMask.isEnabled(id)) {
                warnBlocked("cmd=" + c + " id=" + id);
                return true;
            }
            return false;
        }
        return false;
    }

    private static boolean isValidLongFrameChecksum(byte[] raw, int start, int total) {
        int sum = 0;
        for (int k = start + 2; k < start + total - 2; k++) {
            sum += (raw[k] & 0xFF);
        }
        return (sum & 0xFF) == (raw[start + total - 2] & 0xFF);
    }

    static boolean isRawFrameBlockedByServoMask(byte[] rawFrame, boolean[] outHasWake) {
        if (rawFrame == null) return false;
        int n = rawFrame.length;
        int i = 0;
        while (i + 1 < n) {
            if ((rawFrame[i] & 0xFF) == 0xF8 && (rawFrame[i + 1] & 0xFF) == 0x8F) {
                if (i + 4 >= n) break;
                int len = rawFrame[i + 2] & 0xFF;
                int src = rawFrame[i + 3] & 0xFF;
                int dst = rawFrame[i + 4] & 0xFF;
                boolean isKnownLongHeader = (dst == 0 && (src == 0x05 || src == 0x00)) || src == 0x01;
                int longTotal = len + 1;
                int shortTotal = 2 + 1 + len + 1 + 1;
                boolean matchesCompleteShort = len >= 1 && len <= 250 && i + shortTotal <= n
                        && (rawFrame[i + shortTotal - 1] & 0xFF) == 0xED;
                // Recognize ANY valid long-form frame regardless of src/dst so custom headers cannot bypass Authority #1/#2.
                boolean matchesCompleteLong = longTotal >= 8 && i + longTotal <= n
                        && (rawFrame[i + longTotal - 1] & 0xFF) == 0xED
                        && (isKnownLongHeader || isValidLongFrameChecksum(rawFrame, i, longTotal) || !matchesCompleteShort);
                if (matchesCompleteLong) {
                    byte cmd = rawFrame[i + 5];
                    int plen = Math.max(0, longTotal - 8);
                    if (isBlockedByShutdown(cmd, rawFrame, i + 6, plen)) return true;
                    if (isBlockedByServoMask(cmd, rawFrame, i + 6, plen)) return true;
                    if (isBlockedByGlobalSlacken(cmd, rawFrame, i + 6, plen)) return true;
                    if (outHasWake != null && isWakeOrHandshakeCmd(cmd, rawFrame, i + 6, plen)) {
                        outHasWake[0] = true;
                    }
                    i += longTotal;
                    continue;
                }
                if (matchesCompleteShort) {
                    byte cmd = rawFrame[i + 3];
                    int plen = Math.max(0, len - 1);
                    if (isBlockedByShutdown(cmd, rawFrame, i + 4, plen)) return true;
                    if (isBlockedByServoMask(cmd, rawFrame, i + 4, plen)) return true;
                    if (isBlockedByGlobalSlacken(cmd, rawFrame, i + 4, plen)) return true;
                    if (outHasWake != null && isWakeOrHandshakeCmd(cmd, rawFrame, i + 4, plen)) {
                        outHasWake[0] = true;
                    }
                    i += shortTotal;
                    continue;
                }
                // Fallback: truncated long-form header starting with F8 8F LEN SRC DST CMD
                if (isKnownLongHeader && i + 5 < n) {
                    byte cmd = rawFrame[i + 5];
                    int plen = Math.max(0, n - (i + 6));
                    if (isBlockedByShutdown(cmd, rawFrame, i + 6, plen)) return true;
                    if (isBlockedByServoMask(cmd, rawFrame, i + 6, plen)) return true;
                    if (isBlockedByGlobalSlacken(cmd, rawFrame, i + 6, plen)) return true;
                    if (outHasWake != null && isWakeOrHandshakeCmd(cmd, rawFrame, i + 6, plen)) {
                        outHasWake[0] = true;
                    }
                }
            }
            i++;
        }
        return false;
    }

    /** 官方開機 START（cmd 0x01，無 payload）：狀態查詢＋電源初始化。官方
     *  ChestStartThread 在胸板串口連上後第一條發它（回覆 0x01 ACK 與 0x8A DC
     *  狀態；實機只見 0x8D 單 byte 週期過熱 telemetry。V352 反組譯顯示 START handler 旗標成立時
     *  亦可能發 3 byte 0x8D [01][hi][lo]，意義未知，所以唔好假設 0x8D 一定同 START 無關）。 */
    public boolean sendStart() {
        boolean ok;
        synchronized (SERVO_TX_LOCK) {
            if (sShuttingDown) {
                warnShutdownBlocked("sendStart");
                return false;
            }
            if (sGlobalSlackened) {
                warnSlackenBlocked("sendStart");
                return false;
            }
            ok = port.send(RobotWire.CHEST_CMD_START, null);
            if (ok) {
                reCutRuntimeDisabledLocked();
                reCutAllIfGlobalSlackenedLocked();
            }
        }
        if (ok) {
            scheduleFollowUpRuntimeReCut();
            scheduleFollowUpSlackenReCut();
        }
        return ok;
    }

    /** 官方開機查「充電時播放」（cmd 0x35 [2]，官方 queryChargePlay() 原文）；
     *  MCU 側會順帶觸發 servo 掃描（模式 11）。 */
    public boolean queryChargePlay() {
        boolean ok;
        synchronized (SERVO_TX_LOCK) {
            if (sShuttingDown) {
                warnShutdownBlocked("queryChargePlay");
                return false;
            }
            if (sGlobalSlackened) {
                warnSlackenBlocked("queryChargePlay");
                return false;
            }
            ok = port.send(RobotWire.CHEST_CMD_CHANGE_PLAY, new byte[]{2});
            if (ok) {
                reCutRuntimeDisabledLocked();
                reCutAllIfGlobalSlackenedLocked();
            }
        }
        if (ok) {
            scheduleFollowUpRuntimeReCut();
            scheduleFollowUpSlackenReCut();
        }
        return ok;
    }

    /** V352 firmware 聲納最小有效門檻（cm）：payload[1] 1..29 會被鉗到 30，只有 0 係關。 */
    public static final int SONAR_MIN_CM = 30;

    /** 聲納實際生效嘅門檻（cm）：<=0 → 0（關）；1..29 → 30（V352 下限）；上限 255（byte）。
     *  呼叫方用嚟同步狀態／UI，避免顯示值同 firmware 實際值唔一致。 */
    public static int effectiveSonarCm(int distanceCm) {
        if (distanceCm <= 0) return 0;
        return Math.max(SONAR_MIN_CM, Math.min(255, distanceCm));
    }

    /** 聲納配置：1.1.7.3 正確值為 subCmd=10, 距離 cm（byte 範圍）。
     *  V352 反組譯：payload[1] 1..29 會被 firmware 鉗到 30，所以呢度先鉗，送出值＝實際生效值。 */
    public boolean configureSonar(int distanceCm) {
        return port.send(RobotWire.CHEST_CMD_SETTING, new byte[]{10, (byte) effectiveSonarCm(distanceCm)});
    }

    /** PIR 使能：cmd=72，實測 1.1.7.3 固件有效 */
    public boolean setPirEnabled(boolean enabled) {
        return port.send((byte) 72, new byte[]{(byte) (enabled ? 1 : 0)});
    }

    /** 省電模式：cmd 0x40（RobotWire.CHEST_POWER_SAVE）。payload 跟原廠 1.1.7.3
     *  robotTakeARest()：2 byte，進入 [1,1]、離開 [0,0]（原廠兩 byte 永遠同值）。 */
    public boolean sendPowerSave(boolean on) {
        byte v = (byte) (on ? 1 : 0);
        boolean ok;
        synchronized (SERVO_TX_LOCK) {
            if (!on && sShuttingDown) {
                warnShutdownBlocked("sendPowerSave(false)");
                return false;
            }
            if (!on && sGlobalSlackened) {
                warnSlackenBlocked("sendPowerSave(false)");
                return false;
            }
            ok = port.send(RobotWire.CHEST_POWER_SAVE, new byte[]{v, v});
            if (ok && !on) {
                reCutRuntimeDisabledLocked();
                reCutAllIfGlobalSlackenedLocked();
            }
        }
        if (ok && !on) {
            scheduleFollowUpRuntimeReCut();
            scheduleFollowUpSlackenReCut();
        }
        return ok;
    }

    /** 設定「充電時播放」：cmd 0x35 [1]／[0]（原廠 ALPHA_SET_CHARGE_PLAY；離開省電時
     *  若充電播放已開，原廠會先重發 [1] 再送 0x40 [0,0]）。 */
    public boolean setChargePlay(boolean open) {
        synchronized (SERVO_TX_LOCK) {
            if (open && sShuttingDown) {
                warnShutdownBlocked("setChargePlay(true)");
                return false;
            }
            if (open && sGlobalSlackened) {
                warnSlackenBlocked("setChargePlay(true)");
                return false;
            }
            return port.send(RobotWire.CHEST_CMD_CHANGE_PLAY, new byte[]{(byte) (open ? 1 : 0)});
        }
    }

    /** 直接送一條胸板命令（LAP 幀，SRC=05 DST=00；power_off 試驗用）。 */
    public boolean send(byte cmd, byte[] param) {
        int c = cmd & 0xFF;
        int plen = param == null ? 0 : param.length;
        if (MotionLock.refusesTx() && (c == (RobotWire.CHEST_CMD_SENDMOTOR & 0xFF)
                || c == (RobotWire.CHES_CMD_MOTORANGLE & 0xFF)
                || c == (RobotWire.CHEST_SET_ALL_ANGLE & 0xFF))) {
            return false;
        }
        boolean wake = isWakeOrHandshakeCmd(cmd, param, 0, plen);
        boolean ok;
        synchronized (SERVO_TX_LOCK) {
            if (isBlockedByShutdown(cmd, param, 0, plen)) return false;
            if (isBlockedByServoMask(cmd, param, 0, plen)) return false;
            if (isBlockedByGlobalSlacken(cmd, param, 0, plen)) return false;
            ok = port.send(cmd, param);
            if (ok && wake) {
                reCutRuntimeDisabledLocked();
                reCutAllIfGlobalSlackenedLocked();
            }
        }
        if (ok && wake) {
            scheduleFollowUpRuntimeReCut();
            scheduleFollowUpSlackenReCut();
        }
        return ok;
    }

    /** 讀舵機角度 (cmd 13) - 回幀走 OnFrameListener 解析 */
    public boolean readServo(byte servoId) {
        if (servoId < 1 || servoId > 22) return false;
        synchronized (SERVO_TX_LOCK) {
            if (sShuttingDown) { warnShutdownBlocked("readServo id=" + servoId); return false; }
            if (sGlobalSlackened) { warnSlackenBlocked("readServo id=" + servoId); return false; }
            if (!ServoEnableMask.isEnabled(servoId)) return false;
            return port.send(RobotWire.CHEST_CMD_READ_SERVO, new byte[]{servoId});
        }
    }

    /**
     * 寫舵機 trim/偏差 (cmd 12, param [id][BE16 signed])。2026-09-06 官方 PC
     * tuner 實測還原：editor 約每分鐘自動全組寫一次，值≈3×(命令角度−home)；
     * 回覆 {@code 09 05 00 0c 00 <id>} = OK，{@code 01 <id>} = 該軸無回授。
     * 寫入掉電保持（官方寫入值橫跨多次重啟照讀回，見 2026-09-06 分析），即
     * chest EEPROM——亂寫會改出廠校準，調用方須經用戶明確寫入動作先好 call。
     */
    public boolean writeServoTrim(byte servoId, int trim) {
        if (servoId < 1 || servoId > 22) return false;
        if (trim < -32768) trim = -32768;
        if (trim > 32767) trim = 32767;
        byte[] p = new byte[]{servoId, (byte) ((trim >> 8) & 0xFF), (byte) (trim & 0xFF)};
        synchronized (SERVO_TX_LOCK) {
            if (sShuttingDown) { warnShutdownBlocked("writeServoTrim id=" + servoId); return false; }
            if (sGlobalSlackened) { warnSlackenBlocked("writeServoTrim id=" + servoId); return false; }
            if (!ServoEnableMask.isEnabled(servoId)) return false;
            return port.send(RobotWire.CHEST_CMD_WRITE_TRIM, p);
        }
    }

    /**
     * 修改舵機 ID (cmd 10, payload [舊id][新id]，胸板再經 servo 碼 205 轉發落 bus)。
     * 寫入舵機 EEPROM 掉電保持——調用方須經用戶明確寫入動作先好 call。
     * 注意：同一 bus 上不可以有兩個與 ID，改之前確保目標新 ID 無被佔用。
     */
    public boolean modifyServoId(byte oldId, byte newId) {
        if (oldId < 1 || oldId > 22) return false;
        if (newId < 1 || newId > 22) return false;
        synchronized (SERVO_TX_LOCK) {
            if (sShuttingDown) { warnShutdownBlocked("modifyServoId " + oldId + "->" + newId); return false; }
            if (sGlobalSlackened) { warnSlackenBlocked("modifyServoId " + oldId + "->" + newId); return false; }
            if (!ServoEnableMask.isEnabled(oldId) || !ServoEnableMask.isEnabled(newId)) return false;
            return port.send(RobotWire.CHEST_CMD_MODIFY_SERVO_ID, new byte[]{oldId, newId});
        }
    }

    /**
     * 讀舵機韌體版本 (cmd 14, payload [id])。胸板經 FC CF 頭轉發 servo 碼 1 落 bus，
     * 回覆經 OnFrameListener 以 cmd=14 幀送回，由 ChestQuery 認領／解析。
     * 純讀，不寫任何 EEPROM。
     */
    public boolean readMotorVersion(byte servoId) {
        if (servoId < 1 || servoId > 22) return false;
        synchronized (SERVO_TX_LOCK) {
            if (sShuttingDown) { warnShutdownBlocked("readMotorVersion id=" + servoId); return false; }
            if (sGlobalSlackened) { warnSlackenBlocked("readMotorVersion id=" + servoId); return false; }
            if (!ServoEnableMask.isEnabled(servoId)) return false;
            return port.send(RobotWire.CHEST_CMD_READ_MOTOR_VERSION, new byte[]{servoId});
        }
    }

    /**
     * 讀舵機硬件資訊 (cmd 33, payload [id]，servo 碼 18)。
     * 回覆經 OnFrameListener 以 cmd=33 幀送回，由 ChestQuery 認領／解析。
     * 純讀，不寫任何 EEPROM。
     */
    public boolean readMotorHardware(byte servoId) {
        if (servoId < 1 || servoId > 22) return false;
        synchronized (SERVO_TX_LOCK) {
            if (sShuttingDown) { warnShutdownBlocked("readMotorHardware id=" + servoId); return false; }
            if (sGlobalSlackened) { warnSlackenBlocked("readMotorHardware id=" + servoId); return false; }
            if (!ServoEnableMask.isEnabled(servoId)) return false;
            return port.send(RobotWire.CHEST_CMD_READ_MOTOR_HARDWARE, new byte[]{servoId});
        }
    }

    /**
     * 開始舵機韌體升級 (cmd 16, payload [id][len BE32])。payload 格式是推斷
     * （見 ServoUpgrade：胸板 cmd48 同款 [len BE32]＋全部舵機命令 id 行頭），
     * 官方 upgrade APK 無舵機升級實現，真機未驗證。
     * 注意：START 之後 chest／servo 可能已入升級態，調用方須整個流程跟到底。
     */
    public boolean startMotorUpdate(byte servoId, int fileLen) {
        if (servoId < 1 || servoId > 22) return false;
        if (fileLen <= 0) return false;
        byte[] p = new byte[5];
        p[0] = servoId;
        p[1] = (byte) ((fileLen >> 24) & 0xFF);
        p[2] = (byte) ((fileLen >> 16) & 0xFF);
        p[3] = (byte) ((fileLen >> 8) & 0xFF);
        p[4] = (byte) (fileLen & 0xFF);
        synchronized (SERVO_TX_LOCK) {
            if (sShuttingDown) { warnShutdownBlocked("startMotorUpdate id=" + servoId); return false; }
            if (!ServoEnableMask.isEnabled(servoId)) return false;
            if (sGlobalSlackened) { warnSlackenBlocked("startMotorUpdate id=" + servoId); return false; }
            return port.send(RobotWire.CHEST_CMD_UPGRADE_MOTOR_START, p);
        }
    }

    /**
     * 舵機韌體升級資料頁 (cmd 17, payload [id][0x01][seqHi][seqLo][64B])。
     * 64B 頁對應舵機 bootloader 的 64-byte flash 頁（112 頁＝7168B app 區，
     * 白牌 mega8 反彙編實證）；bank 1＝寫頁（2 保留，見 ServoUpgrade）。
     * data 不足 64B 時調用方先補零（doc 話補零至 68 byte）。
     */
    public boolean updateMotorPage(byte servoId, int seq, byte[] data64) {
        if (servoId < 1 || servoId > 22) return false;
        if (data64 == null || data64.length > 64 || seq < 0 || seq > 0xFFFF) return false;
        byte[] p = new byte[68];
        p[0] = servoId;
        p[1] = 0x01;
        p[2] = (byte) ((seq >> 8) & 0xFF);
        p[3] = (byte) (seq & 0xFF);
        System.arraycopy(data64, 0, p, 4, data64.length);
        synchronized (SERVO_TX_LOCK) {
            if (sShuttingDown) { warnShutdownBlocked("updateMotorPage id=" + servoId); return false; }
            if (!ServoEnableMask.isEnabled(servoId)) return false;
            if (sGlobalSlackened) { warnSlackenBlocked("updateMotorPage id=" + servoId); return false; }
            return port.send(RobotWire.CHEST_CMD_UPGRADE_MOTOR_PAGE, p);
        }
    }

    /** 讀胸板固件版本 cmd 51 */
    public boolean readVersion() {
        return port.send(RobotWire.CHEST_READ_VERSION, null);
    }

    /** 讀電池固件版本 (cmd 57 POWER_INFO，payload [3])。
     *  官方 Alpha2Services VersionCollector 同款（iz 命令：cmd 57 [3]）。 */
    public boolean readBatteryVersion() {
        return port.send(RobotWire.CHEST_POWER_INFO, new byte[]{3});
    }

    /** 讀機器人 SN/UUID (chest EEPROM, cmd 55 CHEST_READ_SID_EEPROM)。
     *  pure-direct 下取代經 alpha2services broadcast 查詢 (機身已無此 APK,
     *  robot.requestRobotUUID() 發出的 broadcast 永遠無人回覆, 見 misc/request_uuid)。
     *  payload [0x20]＝讀 32 byte（V352 firmware 將 payload[0] 當讀取長度並鉗 ≤0x20，
     *  原廠 base.3.002 同樣送 [0x20]；舊版無 payload 靠 checksum 位 >32 巧合鉗成 32）。回覆經 OnFrameListener
     *  以 cmd=55 (0x37) 幀送回, 由 MainActivity.queryChestRobotUuid() 等待/解析。 */
    public boolean readSidEeprom() {
        return port.send(RobotWire.CHEST_READ_SID_EEPROM, new byte[]{0x20});
    }

    /** 官方升級請求 ID（upgrade APK Alpha2SerialProtocol 請求一律 ID=1；
     *  05 是 LAP 頭，升級誤用會令 MCU 回 NAK——之前假 success 即這樣來）。 */
    public static final byte UPGRADE_ID = 1;

    /** 開始升級 chest：cmd 48 + 4B fileLen 大端（fileLen 必須 >0，負數編出來
     *  MCU 會當巨文件，有變磚風險，直接拒）。index 須 1..127（官方 getUnusedIndex
     *  從不用 0，ChestUpgrade 滾動分配）。 */
    public boolean startUpdate(int fileLen, int index) {
        if (fileLen <= 0) return false;
        byte[] p = new byte[4];
        p[0] = (byte) ((fileLen >> 24) & 0xFF);
        p[1] = (byte) ((fileLen >> 16) & 0xFF);
        p[2] = (byte) ((fileLen >> 8) & 0xFF);
        p[3] = (byte) (fileLen & 0xFF);
        return port.sendUpgrade(UPGRADE_ID, (byte) index, RobotWire.CHES_CMD_START_UPDATE, p);
    }

    public boolean updatePage(byte[] pageData, int pageLen, int index) {
        // pageLen 無檢查會 NegativeArraySize/OOM/arraycopy 越界，壞包直落 MCU。
        if (pageData == null || pageLen < 0 || pageLen > pageData.length) return false;
        if (pageLen == 0) return false;
        byte[] p = new byte[pageLen + 2];
        p[0] = (byte) ((pageLen >> 8) & 0xFF);
        p[1] = (byte) (pageLen & 0xFF);
        System.arraycopy(pageData, 0, p, 2, pageLen);
        return port.sendUpgrade(UPGRADE_ID, (byte) index, RobotWire.CHES_CMD_UPDATE_PAGE, p);
    }

    public boolean endUpdate(byte[] md5_16, int index) {
        if (md5_16 == null || md5_16.length != 16) return false;
        return port.sendUpgrade(UPGRADE_ID, (byte) index, RobotWire.CHES_CMD_UPDATE_END, md5_16);
    }

    /** 原始幀透傳（debug/serial/send、set_uuid、version fallback 用）。pure-direct 下取代 robot.chest_sendRawData。 */
    public boolean sendRaw(byte[] rawFrame) {
        if (rawFrame == null || rawFrame.length == 0) return false;
        // 低電量運動鎖：只擋運動幀（F8 8F LEN ID INDEX CMD；cmd = 3 / 5 / 52），LED／查詢照發。
        if (rawFrame.length > 5 && rawFrame[5] == (byte) 68 && MotionLock.isFull()) {
            return false; // 胸口 mute 燈（cmd 68）：極低電量鎖
        }
        if (rawFrame.length > 5 && MotionLock.refusesTx()) {
            byte cmd = rawFrame[5];
            if (cmd == RobotWire.CHEST_CMD_SENDMOTOR || cmd == RobotWire.CHES_CMD_MOTORANGLE
                    || cmd == RobotWire.CHEST_SET_ALL_ANGLE) {
                return false;
            }
        }
        boolean[] hasWake = new boolean[1];
        boolean ok;
        synchronized (SERVO_TX_LOCK) {
            if (isRawFrameBlockedByServoMask(rawFrame, hasWake)) return false;
            ok = port.sendRaw(rawFrame);
            if (ok && hasWake[0]) {
                reCutRuntimeDisabledLocked();
                reCutAllIfGlobalSlackenedLocked();
            }
        }
        if (ok && hasWake[0]) {
            scheduleFollowUpRuntimeReCut();
            scheduleFollowUpSlackenReCut();
        }
        return ok;
    }
}
