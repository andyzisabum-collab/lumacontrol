package com.open.alpha2;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.TimeZone;

/**
 * Pure-Java SNTP (RFC 5905) and Android date-format helpers for automatic robot clock sync.
 * Zero Android dependencies so packet encoding, parsing, sanity checks, and formatting are
 * directly unit-testable on the JVM.
 */
public final class ClockSyncHelper {
    public static final int SNTP_PACKET_SIZE = 48;
    public static final int SNTP_PORT = 123;
    public static final long NTP_TO_UNIX_EPOCH_SECONDS = 2208988800L;
    // Reject implausible server timestamps (before 2024-01-01 or after 2100-01-01 UTC).
    public static final long MIN_VALID_UNIX_MS = 1704067200000L;
    public static final long MAX_VALID_UNIX_MS = 4102444800000L;
    public static final long DEFAULT_SYNC_THRESHOLD_MS = 60_000L;

    private ClockSyncHelper() {}

    /** Builds a standard 48-byte SNTP v3 client request packet (LI=0, VN=3, Mode=3). */
    public static byte[] buildSntpRequest(long sendUnixMs) {
        byte[] packet = new byte[SNTP_PACKET_SIZE];
        packet[0] = 0x1B; // LI=0, VN=3, Mode=3 (client)
        writeTimestamp(packet, 40, sendUnixMs);
        return packet;
    }

    /**
     * Parses an SNTP server response and returns the estimated UTC Unix time in milliseconds,
     * adjusted by half the round-trip time. Returns -1 if the response is invalid or implausible.
     */
    public static long parseSntpResponseMillis(byte[] resp, long t1Ms, long t4Ms) {
        if (resp == null || resp.length < SNTP_PACKET_SIZE) return -1L;
        int li = (resp[0] >> 6) & 0x03;
        int mode = resp[0] & 0x07;
        int stratum = resp[1] & 0xFF;
        // Reject unsynchronized (LI=3), kiss-o'-death (stratum=0), reserved strata (>=16), or non-server mode.
        if (li == 3 || stratum == 0 || stratum >= 16) return -1L;
        if (mode != 4 && mode != 5) return -1L;

        long txUnixMs = readTimestampMillis(resp, 40);
        if (txUnixMs < MIN_VALID_UNIX_MS || txUnixMs > MAX_VALID_UNIX_MS) return -1L;

        long rxUnixMs = readTimestampMillis(resp, 32);
        long estimateMs = txUnixMs;
        if (t1Ms > 0L && t4Ms >= t1Ms) {
            long rttMs = t4Ms - t1Ms;
            if (rttMs >= 0L && rttMs < 15_000L) {
                if (rxUnixMs >= MIN_VALID_UNIX_MS && rxUnixMs <= MAX_VALID_UNIX_MS && txUnixMs >= rxUnixMs) {
                    long procMs = txUnixMs - rxUnixMs;
                    long netDelayMs = Math.max(0L, rttMs - procMs);
                    estimateMs = txUnixMs + (netDelayMs / 2L);
                } else {
                    estimateMs = txUnixMs + (rttMs / 2L);
                }
            }
        }
        return (estimateMs >= MIN_VALID_UNIX_MS && estimateMs <= MAX_VALID_UNIX_MS)
                ? estimateMs : -1L;
    }

    /** Returns true if the local clock differs from real UTC time by more than thresholdMs. */
    public static boolean shouldSyncClock(long realUtcMs, long localMs, long thresholdMs) {
        if (realUtcMs < MIN_VALID_UNIX_MS || realUtcMs > MAX_VALID_UNIX_MS) return false;
        long thresh = Math.max(1000L, thresholdMs);
        return Math.abs(realUtcMs - localMs) > thresh;
    }

    /** Formats UTC epoch millis as YYYYMMDD.HHMMSS for legacy Android toolbox {@code date -s}. */
    public static String formatToolboxDateUtc(long epochMs) {
        SimpleDateFormat fmt = new SimpleDateFormat("yyyyMMdd.HHmmss", Locale.US);
        fmt.setTimeZone(TimeZone.getTimeZone("UTC"));
        return fmt.format(new Date(epochMs));
    }

    /** Formats UTC epoch millis as MMDDhhmmYYYY.ss for Android toybox {@code date -u}. */
    public static String formatToyboxDateUtc(long epochMs) {
        SimpleDateFormat fmt = new SimpleDateFormat("MMddHHmmyyyy.ss", Locale.US);
        fmt.setTimeZone(TimeZone.getTimeZone("UTC"));
        return fmt.format(new Date(epochMs));
    }

    /** Formats a short human-readable description of clock skew for logs and diagnostics. */
    public static String formatSkewDescription(long realUtcMs, long localMs) {
        long diffMs = localMs - realUtcMs;
        long absSec = Math.abs(diffMs) / 1000L;
        if (absSec < 2L) return "in sync";
        String dir = diffMs > 0 ? "ahead" : "behind";
        if (absSec < 60L) return dir + " by " + absSec + "s";
        if (absSec < 3600L) return dir + " by " + (absSec / 60L) + "m " + (absSec % 60L) + "s";
        long hours = absSec / 3600L;
        if (hours < 48L) return dir + " by " + hours + "h " + ((absSec % 3600L) / 60L) + "m";
        long days = hours / 24L;
        return dir + " by " + days + "d";
    }

    private static void writeTimestamp(byte[] buf, int offset, long unixMs) {
        if (unixMs <= 0L) {
            for (int i = 0; i < 8; i++) buf[offset + i] = 0;
            return;
        }
        long sec = (unixMs / 1000L) + NTP_TO_UNIX_EPOCH_SECONDS;
        long frac = ((unixMs % 1000L) * 0x100000000L) / 1000L;
        buf[offset] = (byte) ((sec >> 24) & 0xFF);
        buf[offset + 1] = (byte) ((sec >> 16) & 0xFF);
        buf[offset + 2] = (byte) ((sec >> 8) & 0xFF);
        buf[offset + 3] = (byte) (sec & 0xFF);
        buf[offset + 4] = (byte) ((frac >> 24) & 0xFF);
        buf[offset + 5] = (byte) ((frac >> 16) & 0xFF);
        buf[offset + 6] = (byte) ((frac >> 8) & 0xFF);
        buf[offset + 7] = (byte) (frac & 0xFF);
    }

    private static long readTimestampMillis(byte[] buf, int offset) {
        long sec = readU32BE(buf, offset);
        long frac = readU32BE(buf, offset + 4);
        if (sec == 0L && frac == 0L) return -1L;
        long unixSec = sec - NTP_TO_UNIX_EPOCH_SECONDS;
        long ms = (frac * 1000L) >>> 32;
        return unixSec * 1000L + ms;
    }

    private static long readU32BE(byte[] b, int off) {
        return ((b[off] & 0xFFL) << 24)
                | ((b[off + 1] & 0xFFL) << 16)
                | ((b[off + 2] & 0xFFL) << 8)
                | (b[off + 3] & 0xFFL);
    }
}
