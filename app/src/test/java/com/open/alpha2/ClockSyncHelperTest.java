package com.open.alpha2;

/**
 * Pure-JVM unit tests for {@link ClockSyncHelper} (zero JUnit dependency).
 */
public final class ClockSyncHelperTest {
    private static int passed = 0;
    private static int failed = 0;

    private ClockSyncHelperTest() {}

    private static void check(boolean ok, String name) {
        if (ok) {
            passed++;
        } else {
            failed++;
            System.out.println("FAIL " + name);
        }
    }

    private static void checkEq(Object actual, Object expected, String name) {
        boolean eq = (expected == null) ? (actual == null) : expected.equals(actual);
        if (!eq) {
            failed++;
            System.out.println("FAIL " + name + " (expected=<" + expected + "> actual=<" + actual + ">)");
        } else {
            passed++;
        }
    }

    private static void writeU32BE(byte[] buf, int off, long val) {
        buf[off] = (byte) ((val >> 24) & 0xFF);
        buf[off + 1] = (byte) ((val >> 16) & 0xFF);
        buf[off + 2] = (byte) ((val >> 8) & 0xFF);
        buf[off + 3] = (byte) (val & 0xFF);
    }

    private static byte[] buildServerResponse(int li, int mode, int stratum, long rxMs, long txMs) {
        byte[] pkt = new byte[48];
        pkt[0] = (byte) (((li & 0x03) << 6) | (3 << 3) | (mode & 0x07));
        pkt[1] = (byte) stratum;
        long rxSec = (rxMs / 1000L) + ClockSyncHelper.NTP_TO_UNIX_EPOCH_SECONDS;
        long rxFrac = ((rxMs % 1000L) * 0x100000000L) / 1000L;
        writeU32BE(pkt, 32, rxSec);
        writeU32BE(pkt, 36, rxFrac);
        long txSec = (txMs / 1000L) + ClockSyncHelper.NTP_TO_UNIX_EPOCH_SECONDS;
        long txFrac = ((txMs % 1000L) * 0x100000000L) / 1000L;
        writeU32BE(pkt, 40, txSec);
        writeU32BE(pkt, 44, txFrac);
        return pkt;
    }

    public static void main(String[] args) {
        // Request format
        byte[] req = ClockSyncHelper.buildSntpRequest(1766320000000L);
        checkEq(req.length, 48, "sntp req len");
        checkEq(req[0] & 0xFF, 0x1B, "sntp req flags");

        // Valid response with 100ms RTT and 10ms server processing -> +45ms offset
        long serverBaseMs = 1766328520000L; // 2025-12-21T14:48:40Z
        byte[] okResp = buildServerResponse(0, 4, 2, serverBaseMs, serverBaseMs + 10L);
        long parsed = ClockSyncHelper.parseSntpResponseMillis(okResp, 1000L, 1100L);
        check(Math.abs(parsed - (serverBaseMs + 55L)) <= 2L, "sntp rtt adjusted parse (" + parsed + ")");

        // Invalid responses rejected
        checkEq(ClockSyncHelper.parseSntpResponseMillis(null, 0, 0), -1L, "reject null");
        checkEq(ClockSyncHelper.parseSntpResponseMillis(new byte[20], 0, 0), -1L, "reject short");
        checkEq(ClockSyncHelper.parseSntpResponseMillis(
                buildServerResponse(3, 4, 2, serverBaseMs, serverBaseMs), 0, 0), -1L, "reject LI=3");
        checkEq(ClockSyncHelper.parseSntpResponseMillis(
                buildServerResponse(0, 4, 0, serverBaseMs, serverBaseMs), 0, 0), -1L, "reject stratum 0");
        checkEq(ClockSyncHelper.parseSntpResponseMillis(
                buildServerResponse(0, 3, 2, serverBaseMs, serverBaseMs), 0, 0), -1L, "reject client mode");
        checkEq(ClockSyncHelper.parseSntpResponseMillis(
                buildServerResponse(0, 4, 2, 1000000000000L, 1000000000000L), 0, 0), -1L, "reject pre-2024");

        // Drift threshold check
        check(ClockSyncHelper.shouldSyncClock(serverBaseMs, 0L, 60_000L), "sync when epoch 0");
        check(ClockSyncHelper.shouldSyncClock(serverBaseMs, serverBaseMs - 120_000L, 60_000L), "sync when 2m behind");
        check(!ClockSyncHelper.shouldSyncClock(serverBaseMs, serverBaseMs - 15_000L, 60_000L), "skip when 15s behind");
        check(!ClockSyncHelper.shouldSyncClock(1000L, 0L, 60_000L), "reject implausible real time");

        // Exact UTC formatting (2025-12-21T14:48:40Z -> epoch 1766328520000)
        long exactUtc = 1766328520000L;
        checkEq(ClockSyncHelper.formatToolboxDateUtc(exactUtc), "20251221.144840", "toolbox format");
        checkEq(ClockSyncHelper.formatToyboxDateUtc(exactUtc), "122114482025.40", "toybox format");

        // Friendly skew descriptions
        checkEq(ClockSyncHelper.formatSkewDescription(serverBaseMs, serverBaseMs + 500L), "in sync", "skew in sync");
        checkEq(ClockSyncHelper.formatSkewDescription(serverBaseMs, serverBaseMs - 45_000L), "behind by 45s", "skew seconds");
        checkEq(ClockSyncHelper.formatSkewDescription(serverBaseMs, serverBaseMs + 130_000L), "ahead by 2m 10s", "skew minutes");
        checkEq(ClockSyncHelper.formatSkewDescription(serverBaseMs, serverBaseMs - 3L * 86_400_000L), "behind by 3d", "skew days");

        System.out.println("ClockSyncHelperTest: passed=" + passed + " failed=" + failed);
        if (failed != 0) {
            System.exit(1);
        }
    }
}
