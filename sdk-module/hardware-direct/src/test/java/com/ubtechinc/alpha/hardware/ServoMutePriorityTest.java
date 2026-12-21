package com.ubtechinc.alpha.hardware;

/**
 * Pure-Java unit checks for Authority #1 (Slacken Servos) and Authority #2 (Choreograph runtime
 * servo mute) enforcement across {@link MotionLock}, {@link ServoEnableMask}, and
 * {@link DirectChestController}'s command/raw-frame gates.
 *
 * Follows the same zero-dependency main() runner convention as {@link SerialFrameCodecTest}
 * because this repo builds offline without JUnit on the Gradle cache.
 */
public final class ServoMutePriorityTest {
    private static int passed = 0;
    private static int failed = 0;

    private ServoMutePriorityTest() {}

    private static void check(boolean cond, String name) {
        if (cond) {
            passed++;
        } else {
            failed++;
            System.out.println("FAIL " + name);
        }
    }

    private static byte[] longFrame(int src, int dst, int cmd, byte... param) {
        int plen = param == null ? 0 : param.length;
        int len = 7 + plen; // LEN SRC DST CMD PARAM... SUM
        byte[] f = new byte[len + 1]; // + ED
        f[0] = (byte) 0xF8;
        f[1] = (byte) 0x8F;
        f[2] = (byte) len;
        f[3] = (byte) src;
        f[4] = (byte) dst;
        f[5] = (byte) cmd;
        if (plen > 0) System.arraycopy(param, 0, f, 6, plen);
        int sum = 0;
        for (int i = 2; i < f.length - 2; i++) sum += (f[i] & 0xFF);
        f[f.length - 2] = (byte) (sum & 0xFF);
        f[f.length - 1] = (byte) 0xED;
        return f;
    }

    private static byte[] shortFrame(int cmd, byte... param) {
        int plen = param == null ? 0 : param.length;
        int len = 1 + plen; // CMD + PARAM
        byte[] f = new byte[5 + len];
        f[0] = (byte) 0xF8;
        f[1] = (byte) 0x8F;
        f[2] = (byte) len;
        f[3] = (byte) cmd;
        if (plen > 0) System.arraycopy(param, 0, f, 4, plen);
        int sum = 0;
        for (int i = 2; i < f.length - 2; i++) sum += (f[i] & 0xFF);
        f[f.length - 2] = (byte) (sum & 0xFF);
        f[f.length - 1] = (byte) 0xED;
        return f;
    }

    private static void reset() {
        DirectChestController.setShuttingDown(false);
        DirectChestController.setGlobalSlackened(false);
        ServoEnableMask.clearRuntimeDisabled();
        ServoEnableMask.setMask(ServoEnableMask.DEFAULT_MASK);
    }

    public static void main(String[] args) {
        reset();

        // 1. Default mask state
        check(ServoEnableMask.allCoreEnabled(), "default allCoreEnabled");
        check(!ServoEnableMask.allEnabled(), "default allEnabled false (21/22 off)");
        check(ServoEnableMask.isEnabled(5), "default servo 5 enabled");
        check(!ServoEnableMask.isEnabled(21), "default servo 21 disabled");

        // 2. Runtime mute overrides persistent mask (Experiment ON cannot resurrect)
        ServoEnableMask.setRuntimeDisabled(5, true);
        check(!ServoEnableMask.isEnabled(5), "mute disables servo 5");
        check(ServoEnableMask.isRuntimeDisabled(5), "isRuntimeDisabled(5) true");
        check(!ServoEnableMask.allCoreEnabled(), "mute core disables allCoreEnabled");

        ServoEnableMask.setMask((1 << ServoEnableMask.COUNT) - 1);
        check(!ServoEnableMask.isEnabled(5), "setMask(all) cannot resurrect muted servo 5");
        check(ServoEnableMask.isRuntimeDisabled(5), "setMask(all) keeps runtimeDisabled(5)");
        check(ServoEnableMask.isEnabled(21), "setMask(all) enables unmuted servo 21");

        // 3. Global slacken release (Power Back On) cannot resurrect muted servo
        DirectChestController.setGlobalSlackened(true);
        check(!ServoEnableMask.isEnabled(5), "slacken on keeps muted servo 5 disabled");
        DirectChestController.setGlobalSlackened(false);
        check(!ServoEnableMask.isEnabled(5), "slacken off cannot resurrect muted servo 5");

        // 4. Bulk commands blocked while any core servo (1..20) is muted
        check(DirectChestController.isBlockedByServoMask(RobotWire.CHEST_CMD_SENDMOTOR, new byte[22], 0, 22),
                "cmd 3 blocked when core servo 5 muted");
        check(DirectChestController.isBlockedByServoMask(RobotWire.CHEST_SET_ALL_ANGLE, new byte[22], 0, 22),
                "cmd 52 blocked when core servo 5 muted");

        // 5. All single-servo commands blocked for muted servo 5, allowed for unmuted servo 6
        int[] singleCmds = {5, 6, 12, 13, 14, 16, 17, 23, 33};
        for (int cmd : singleCmds) {
            check(DirectChestController.isBlockedByServoMask((byte) cmd, new byte[]{5, 0, 90, 0, 50}, 0, 5),
                    "cmd " + cmd + " blocked for muted servo 5");
            check(!DirectChestController.isBlockedByServoMask((byte) cmd, new byte[]{6, 0, 90, 0, 50}, 0, 5),
                    "cmd " + cmd + " allowed for unmuted servo 6");
            check(DirectChestController.isBlockedByServoMask((byte) cmd, new byte[0], 0, 0),
                    "cmd " + cmd + " missing id blocked when servo muted");
        }

        // 6. Broadcast cmd 6 IDs blocked when any servo muted
        check(DirectChestController.isBlockedByServoMask((byte) 6, new byte[]{0}, 0, 1), "cmd 6 id=0x00 blocked");
        check(DirectChestController.isBlockedByServoMask((byte) 6, new byte[]{(byte) 0xFE}, 0, 1), "cmd 6 id=0xFE blocked");
        check(DirectChestController.isBlockedByServoMask((byte) 6, new byte[]{(byte) 0xFF}, 0, 1), "cmd 6 id=0xFF blocked");

        // 7. modifyServoId blocked if either oldId or newId is muted or truncated
        check(DirectChestController.isBlockedByServoMask(RobotWire.CHEST_CMD_MODIFY_SERVO_ID, new byte[]{5, 6}, 0, 2),
                "cmd 10 blocked when oldId muted");
        check(DirectChestController.isBlockedByServoMask(RobotWire.CHEST_CMD_MODIFY_SERVO_ID, new byte[]{6, 5}, 0, 2),
                "cmd 10 blocked when newId muted");
        check(DirectChestController.isBlockedByServoMask(RobotWire.CHEST_CMD_MODIFY_SERVO_ID, new byte[]{6}, 0, 1),
                "cmd 10 truncated blocked when servo muted");
        check(!DirectChestController.isBlockedByServoMask(RobotWire.CHEST_CMD_MODIFY_SERVO_ID, new byte[]{6, 7}, 0, 2),
                "cmd 10 allowed for unmuted pair 6->7");

        // 8. Raw frames: standard, non-standard src/dst, short-form, truncated
        check(DirectChestController.isRawFrameBlockedByServoMask(
                longFrame(0x05, 0x00, 5, (byte) 5, (byte) 0, (byte) 100, (byte) 0, (byte) 50), null),
                "raw standard long cmd 5 muted blocked");
        check(DirectChestController.isRawFrameBlockedByServoMask(
                longFrame(0x09, 0x02, 5, (byte) 5, (byte) 0, (byte) 100, (byte) 0, (byte) 50), null),
                "raw non-standard src/dst long cmd 5 muted blocked");
        check(DirectChestController.isRawFrameBlockedByServoMask(
                longFrame(0x09, 0x02, 3, new byte[22]), null),
                "raw non-standard src/dst long cmd 3 muted blocked");
        check(!DirectChestController.isRawFrameBlockedByServoMask(
                longFrame(0x05, 0x00, 5, (byte) 6, (byte) 0, (byte) 100, (byte) 0, (byte) 50), null),
                "raw standard long cmd 5 unmuted allowed");
        check(DirectChestController.isRawFrameBlockedByServoMask(
                shortFrame(5, (byte) 5, (byte) 0, (byte) 100, (byte) 0, (byte) 50), null),
                "raw short cmd 5 muted blocked");
        check(DirectChestController.isRawFrameBlockedByServoMask(
                new byte[]{(byte) 0xF8, (byte) 0x8F, 0x0C, 0x05, 0x00, 0x05, 0x05}, null),
                "raw truncated long cmd 5 muted blocked");

        // 9. Wake detection across standard & non-standard src/dst raw frames
        boolean[] wake = new boolean[1];
        DirectChestController.isRawFrameBlockedByServoMask(longFrame(0x05, 0x00, 0x01), wake);
        check(wake[0], "wake detected for cmd 0x01");
        wake[0] = false;
        DirectChestController.isRawFrameBlockedByServoMask(longFrame(0x09, 0x02, 0x35, (byte) 2), wake);
        check(wake[0], "wake detected for non-standard 0x35[2]");
        wake[0] = false;
        DirectChestController.isRawFrameBlockedByServoMask(longFrame(0x09, 0x02, 0x40, (byte) 0, (byte) 0), wake);
        check(wake[0], "wake detected for non-standard 0x40[0,0]");
        wake[0] = false;
        DirectChestController.isRawFrameBlockedByServoMask(longFrame(0x09, 0x02, 0x19, (byte) 1), wake);
        check(wake[0], "wake detected for non-standard 0x19[1]");

        // 10. Authority #1 Slacken Servos blocks ALL servo & wake/power-on frames (even non-standard src/dst)
        reset();
        DirectChestController.setGlobalSlackened(true);
        check(DirectChestController.isRawFrameBlockedByServoMask(
                longFrame(0x09, 0x02, 5, (byte) 6, (byte) 0, (byte) 100, (byte) 0, (byte) 50), null),
                "raw non-standard long cmd 5 blocked by global slacken");
        check(DirectChestController.isRawFrameBlockedByServoMask(
                longFrame(0x09, 0x02, 0x19, (byte) 1), null),
                "raw non-standard long 0x19[1] blocked by global slacken");
        check(DirectChestController.isRawFrameBlockedByServoMask(
                longFrame(0x09, 0x02, 0x01), null),
                "raw non-standard long 0x01 START blocked by global slacken");
        check(DirectChestController.isRawFrameBlockedByServoMask(
                longFrame(0x09, 0x02, 0x35, (byte) 2), null),
                "raw non-standard long 0x35[2] charge-play query blocked by global slacken");
        check(DirectChestController.isRawFrameBlockedByServoMask(
                longFrame(0x09, 0x02, 0x40, (byte) 0, (byte) 0), null),
                "raw non-standard long 0x40[0,0] wake blocked by global slacken");
        check(DirectChestController.isRawFrameBlockedByServoMask(
                longFrame(0x09, 0x02, 6, (byte) 6), null),
                "raw non-standard long cmd 6 blocked by global slacken");
        check(DirectChestController.isRawFrameBlockedByServoMask(
                longFrame(0x09, 0x02, 3, new byte[22]), null),
                "raw non-standard long cmd 3 blocked by global slacken");

        // Fail-closed matrix for isBlockedByGlobalSlacken
        int[] slackenBlockedCmds = {3, 5, 6, 10, 12, 13, 14, 16, 17, 23, 33, 52};
        for (int cmd : slackenBlockedCmds) {
            check(DirectChestController.isBlockedByGlobalSlacken((byte) cmd, new byte[]{6, 0, 90, 0, 50}, 0, 5),
                    "global slacken blocks cmd " + cmd);
        }
        check(DirectChestController.isBlockedByGlobalSlacken((byte) 0x01, null, 0, 0),
                "global slacken blocks 0x01 START");
        check(DirectChestController.isBlockedByGlobalSlacken((byte) 0x35, new byte[]{2}, 0, 1),
                "global slacken blocks 0x35[2]");
        check(DirectChestController.isBlockedByGlobalSlacken((byte) 0x35, new byte[]{1}, 0, 1),
                "global slacken blocks 0x35[1]");
        check(DirectChestController.isBlockedByGlobalSlacken((byte) 0x35, new byte[0], 0, 0),
                "global slacken blocks 0x35 empty (fail-closed)");
        check(DirectChestController.isBlockedByGlobalSlacken((byte) 0x19, new byte[]{1}, 0, 1),
                "global slacken blocks 0x19[1]");
        check(DirectChestController.isBlockedByGlobalSlacken((byte) 0x19, new byte[0], 0, 0),
                "global slacken blocks 0x19 empty (fail-closed)");
        check(DirectChestController.isBlockedByGlobalSlacken((byte) 0x40, new byte[]{0, 0}, 0, 2),
                "global slacken blocks 0x40[0,0]");
        check(DirectChestController.isBlockedByGlobalSlacken((byte) 0x40, new byte[0], 0, 0),
                "global slacken blocks 0x40 empty (fail-closed)");
        // Safe OFF/power-save/shutdown commands remain allowed while slackened
        check(!DirectChestController.isBlockedByGlobalSlacken((byte) 0x19, new byte[]{0}, 0, 1),
                "global slacken allows 0x19[0] motor power off");
        check(!DirectChestController.isBlockedByGlobalSlacken((byte) 0x40, new byte[]{1, 1}, 0, 2),
                "global slacken allows 0x40[1,1] enter power save");
        check(!DirectChestController.isBlockedByGlobalSlacken((byte) 0x35, new byte[]{0}, 0, 1),
                "global slacken allows 0x35[0] charge play off");
        check(!DirectChestController.isBlockedByGlobalSlacken((byte) 0x02, new byte[]{0}, 0, 1),
                "global slacken allows 0x02[0] shutdown");

        // 10b. Authority #1 Slacken Servos overrides MotionLock INCLUDING low-battery squat!
        final String lowBattSquat = "1514366181328";
        MotionLock.unlock();
        DirectChestController.setGlobalSlackened(false);
        MotionLock.lock(lowBattSquat);
        check(!MotionLock.refusesPlay(lowBattSquat), "low-batt squat allowed by MotionLock when NOT slackened");
        MotionLock.enterPlay(lowBattSquat);
        check(!MotionLock.refusesTx(), "low-batt squat TX allowed when NOT slackened");
        // Now user presses Slacken Servos (#1 PRIORITY) during low-battery squat!
        DirectChestController.setGlobalSlackened(true);
        check(MotionLock.refusesPlay(lowBattSquat), "Slacken Servos blocks LOW_BATT_SQUAT_ACTION_ID play");
        check(MotionLock.refusesTx(), "Slacken Servos blocks LOW_BATT_SQUAT_ACTION_ID TX even inside enterPlay");
        MotionLock.leavePlay();
        MotionLock.unlock();

        // 10c. Choreograph mute memory survives Slacken -> Power Back On cycle
        reset();
        ServoEnableMask.setRuntimeDisabled(5, true);
        ServoEnableMask.setRuntimeDisabled(14, true);
        DirectChestController.setGlobalSlackened(true);
        check(!ServoEnableMask.isEnabled(5) && !ServoEnableMask.isEnabled(14),
                "muted servos stay disabled during slacken");
        check(DirectChestController.isBlockedByGlobalSlacken((byte) 5, new byte[]{6, 0, 90, 0, 50}, 0, 5),
                "unmuted servo 6 blocked during slacken");
        DirectChestController.setGlobalSlackened(false);
        check(!ServoEnableMask.isEnabled(5) && ServoEnableMask.isRuntimeDisabled(5),
                "servo 5 mute remembered after Power Back On");
        check(!ServoEnableMask.isEnabled(14) && ServoEnableMask.isRuntimeDisabled(14),
                "servo 14 mute remembered after Power Back On");
        check(ServoEnableMask.isEnabled(6),
                "unmuted servo 6 works again after Power Back On");
        check(DirectChestController.isBlockedByServoMask((byte) 5, new byte[]{5, 0, 90, 0, 50}, 0, 5),
                "muted servo 5 still blocked by Authority #2 after Power Back On");
        check(!DirectChestController.isBlockedByServoMask((byte) 5, new byte[]{6, 0, 90, 0, 50}, 0, 5),
                "unmuted servo 6 allowed after Power Back On");

        // 11. Extra servo 21 mute does not break allCoreEnabled, still blocks servo 21
        reset();
        ServoEnableMask.setMask((1 << ServoEnableMask.COUNT) - 1);
        ServoEnableMask.setRuntimeDisabled(21, true);
        check(ServoEnableMask.allCoreEnabled(), "muting extra 21 keeps allCoreEnabled true");
        check(!DirectChestController.isBlockedByServoMask(RobotWire.CHEST_CMD_SENDMOTOR, new byte[22], 0, 22),
                "cmd 3 allowed when only extra 21 muted");
        check(DirectChestController.isBlockedByServoMask((byte) 5, new byte[]{21, 0, 90, 0, 50}, 0, 5),
                "cmd 5 blocked for muted extra servo 21");

        // 12. Only explicit unmute or clearRuntimeDisabled restores servo
        ServoEnableMask.setRuntimeDisabled(21, false);
        check(ServoEnableMask.isEnabled(21), "explicit unmute restores servo 21");
        ServoEnableMask.setRuntimeDisabled(3, true);
        ServoEnableMask.setRuntimeDisabled(12, true);
        ServoEnableMask.clearRuntimeDisabled();
        check(ServoEnableMask.isEnabled(3) && ServoEnableMask.isEnabled(12), "clearRuntimeDisabled restores muted servos");

        // 13. Shutdown latch (0x83 / power-button hold): blocks ALL servo motion, idle, reads (incl. cmd 6),
        //     and wakes while allowing 0x02[0] shutdown handshake, 0x19[0] motor power off, 0x40[1,1], 0x35[0].
        reset();
        DirectChestController.setShuttingDown(true);
        check(MotionLock.refusesPlay("anything"), "shutdown blocks MotionLock play");
        check(MotionLock.refusesTx(), "shutdown blocks MotionLock TX");
        int[] shutdownBlockedCmds = {3, 5, 6, 10, 12, 13, 14, 16, 17, 23, 33, 52};
        for (int cmd : shutdownBlockedCmds) {
            check(DirectChestController.isBlockedByShutdown((byte) cmd, new byte[]{6, 0, 90, 0, 50}, 0, 5),
                    "shutdown blocks cmd " + cmd);
        }
        check(DirectChestController.isBlockedByShutdown((byte) 0x01, null, 0, 0),
                "shutdown blocks 0x01 START");
        check(DirectChestController.isBlockedByShutdown((byte) 0x35, new byte[]{2}, 0, 1),
                "shutdown blocks 0x35[2]");
        check(DirectChestController.isBlockedByShutdown((byte) 0x35, new byte[]{1}, 0, 1),
                "shutdown blocks 0x35[1]");
        check(DirectChestController.isBlockedByShutdown((byte) 0x19, new byte[]{1}, 0, 1),
                "shutdown blocks 0x19[1]");
        check(DirectChestController.isBlockedByShutdown((byte) 0x40, new byte[]{0, 0}, 0, 2),
                "shutdown blocks 0x40[0,0]");
        check(DirectChestController.isRawFrameBlockedByServoMask(
                longFrame(0x05, 0x00, 3, new byte[22]), null),
                "shutdown blocks raw cmd 3 idle/standup frame");
        check(DirectChestController.isRawFrameBlockedByServoMask(
                longFrame(0x09, 0x02, 5, (byte) 6, (byte) 0, (byte) 100, (byte) 0, (byte) 50), null),
                "shutdown blocks non-standard raw cmd 5 frame");
        // Allowed safe shutdown commands
        check(!DirectChestController.isBlockedByShutdown((byte) 0x02, new byte[]{0}, 0, 1),
                "shutdown allows 0x02[0] CHEST_CMD_STOP handshake");
        check(!DirectChestController.isBlockedByShutdown((byte) 0x19, new byte[]{0}, 0, 1),
                "shutdown allows 0x19[0] motor power off");
        check(!DirectChestController.isBlockedByShutdown((byte) 0x40, new byte[]{1, 1}, 0, 2),
                "shutdown allows 0x40[1,1] enter power save");
        check(!DirectChestController.isBlockedByShutdown((byte) 0x35, new byte[]{0}, 0, 1),
                "shutdown allows 0x35[0] charge play off");
        DirectChestController.setShuttingDown(false);
        check(!MotionLock.refusesTx(), "MotionLock TX works again when not shutting down");

        // 14. Persisted Choreograph mask bulk restore
        reset();
        int savedMask = (1 << (5 - 1)) | (1 << (19 - 1));
        ServoEnableMask.setRuntimeDisabledMask(savedMask);
        check(ServoEnableMask.getRuntimeDisabledMask() == savedMask, "setRuntimeDisabledMask stores exact bits");
        check(!ServoEnableMask.isEnabled(5) && !ServoEnableMask.isEnabled(19), "restored Choreograph mutes block 5 & 19");
        check(ServoEnableMask.isEnabled(6), "unmuted servo 6 remains enabled after Choreograph restore");
        check(!ServoEnableMask.allCoreEnabled(), "restored core mute forces cmd 5 sequential fallback");

        // 15. Living Presence upper-body-only hard guard (legs 7-16 can NEVER be driven by idle)
        reset();
        for (int id = 1; id <= 6; id++) {
            check(DirectChestController.isUpperBodyIdleServoId(id), "idle allows arm servo " + id);
        }
        for (int id = 7; id <= 16; id++) {
            check(!DirectChestController.isUpperBodyIdleServoId(id), "idle FORBIDS leg servo " + id);
        }
        for (int id = 17; id <= 20; id++) {
            check(DirectChestController.isUpperBodyIdleServoId(id), "idle allows wrist/head servo " + id);
        }
        for (int id = 21; id <= 22; id++) {
            check(!DirectChestController.isUpperBodyIdleServoId(id), "idle FORBIDS extra servo " + id);
        }
        DirectSerialPort mockPort = new DirectSerialPort("/dev/null", "/dev/null", 115200);
        DirectChestController chestCtrl = new DirectChestController(mockPort);
        // Only leg IDs -> 0 sent (even when port is closed/available, legs are filtered out before TX)
        check(chestCtrl.setUpperBodyServosIdle(new int[]{7, 8, 9, 10, 11, 12, 13, 14, 15, 16, 21, 22},
                new int[]{120, 63, 145, 135, 120, 120, 177, 95, 105, 120, 120, 120}, (short) 440) == 0,
                "setUpperBodyServosIdle sends 0 frames for leg/extra servos");
        DirectChestController.setShuttingDown(true);
        check(chestCtrl.setUpperBodyServosIdle(new int[]{1, 19}, new int[]{120, 120}, (short) 440) == -1,
                "setUpperBodyServosIdle returns -1 during shutdown");
        DirectChestController.setShuttingDown(false);
        DirectChestController.setGlobalSlackened(true);
        check(chestCtrl.setUpperBodyServosIdle(new int[]{1, 19}, new int[]{120, 120}, (short) 440) == -1,
                "setUpperBodyServosIdle returns -1 during global slacken");
        DirectChestController.setGlobalSlackened(false);

        System.out.println("ServoMutePriorityTest: passed=" + passed + " failed=" + failed);
        if (failed > 0) {
            System.exit(1);
        }
    }
}
