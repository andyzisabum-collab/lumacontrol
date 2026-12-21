package com.open.alpha2;

import android.app.AlarmManager;
import android.content.Context;
import android.os.Build;
import android.provider.Settings;
import android.util.Log;

import java.io.DataOutputStream;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Best-effort automatic clock sync over SNTP (UDP port 123).
 * Uses plain UDP NTP so it works even when the robot's RTC clock is stuck in 1970/2015
 * (where HTTPS certificate checks fail).
 *
 * When drift exceeds 60s, attempts in order:
 *   1. {@link AlarmManager#setTime(long)} (works if app has system SET_TIME permission).
 *   2. {@code Settings.Global.AUTO_TIME = 1} (works if permitted).
 *   3. Root {@code su} UTC date update (works on rooted UBTECH Alpha 2 units).
 * Never weakens TLS verification if the OS denies clock changes.
 */
public final class ClockSyncManager {
    private static final String TAG = "ClockSync";
    private static final String[] NTP_SERVERS = {
            "time.google.com",
            "time.cloudflare.com",
            "pool.ntp.org"
    };
    private static final int NTP_TIMEOUT_MS = 3000;
    private static final long MIN_RETRY_INTERVAL_MS = 5 * 60 * 1000L;

    private static final AtomicBoolean inFlight = new AtomicBoolean(false);
    private static volatile long lastAttemptAtMs = 0L;
    private static volatile long lastOffsetMs = 0L;
    private static volatile long lastSyncedUtcMs = 0L;
    private static volatile String lastStatus = "idle";

    private ClockSyncManager() {}

    public static long getLastOffsetMs() { return lastOffsetMs; }
    public static long getLastSyncedUtcMs() { return lastSyncedUtcMs; }
    public static String getLastStatus() { return lastStatus; }

    /** Triggers a non-blocking background SNTP check/sync if not already running or recently attempted. */
    public static void syncAsync(final Context context, final String reason) {
        if (context == null) return;
        long now = System.currentTimeMillis();
        if (lastAttemptAtMs > 0L && Math.abs(now - lastAttemptAtMs) < MIN_RETRY_INTERVAL_MS
                && ("ok".equals(lastStatus) || "synced_alarm".equals(lastStatus) || "synced_su".equals(lastStatus))) {
            return;
        }
        if (!inFlight.compareAndSet(false, true)) return;
        lastAttemptAtMs = now;
        final Context appCtx = context.getApplicationContext();
        Thread t = new Thread(new Runnable() {
            @Override public void run() {
                try {
                    runSync(appCtx, reason);
                } finally {
                    inFlight.set(false);
                }
            }
        }, "ClockSync");
        t.setDaemon(true);
        t.setPriority(Thread.MIN_PRIORITY);
        t.start();
    }

    private static void runSync(Context ctx, String reason) {
        long ntpUtcMs = queryAnyNtpServer();
        if (ntpUtcMs <= 0L) {
            lastStatus = "unreachable";
            Log.w(TAG, "NTP sync (" + reason + "): no NTP server reachable");
            return;
        }
        long localMs = System.currentTimeMillis();
        long offsetMs = ntpUtcMs - localMs;
        lastOffsetMs = offsetMs;
        lastSyncedUtcMs = ntpUtcMs;

        // Always try to enable Android's built-in auto time if permitted.
        tryEnableAutoTime(ctx);

        String skew = ClockSyncHelper.formatSkewDescription(ntpUtcMs, localMs);
        if (!ClockSyncHelper.shouldSyncClock(ntpUtcMs, localMs, ClockSyncHelper.DEFAULT_SYNC_THRESHOLD_MS)) {
            lastStatus = "ok";
            Log.i(TAG, "NTP sync (" + reason + "): clock " + skew + " (no change needed)");
            return;
        }

        Log.w(TAG, "NTP sync (" + reason + "): clock is " + skew
                + " — attempting automatic update to UTC " + ClockSyncHelper.formatToolboxDateUtc(ntpUtcMs));

        // 1) System SET_TIME path (succeeds only on system-signed builds).
        if (tryAlarmManagerSetTime(ctx, ntpUtcMs)) {
            lastStatus = "synced_alarm";
            lastOffsetMs = 0L;
            Log.i(TAG, "System clock updated via AlarmManager.setTime()");
            return;
        }

        // 2) Root su path (works on rooted UBTECH Alpha 2 / OpenAlpha2 units).
        if (tryRootSetTime(ntpUtcMs)) {
            lastStatus = "synced_su";
            lastOffsetMs = 0L;
            Log.i(TAG, "System clock updated via su (UTC "
                    + ClockSyncHelper.formatToolboxDateUtc(ntpUtcMs) + ")");
            return;
        }

        lastStatus = "skew_unprivileged";
        Log.w(TAG, "Unable to modify system clock automatically (app lacks SET_TIME and root su failed). "
                + "Clock remains " + skew + "; set date/time in Android Settings if HTTPS vision fails.");
    }

    private static long queryAnyNtpServer() {
        for (String host : NTP_SERVERS) {
            long t = queryNtpHost(host);
            if (t > 0L) return t;
        }
        return -1L;
    }

    private static long queryNtpHost(String host) {
        DatagramSocket socket = null;
        try {
            InetAddress addr = InetAddress.getByName(host);
            socket = new DatagramSocket();
            socket.setSoTimeout(NTP_TIMEOUT_MS);
            long t1 = System.currentTimeMillis();
            byte[] req = ClockSyncHelper.buildSntpRequest(t1);
            DatagramPacket out = new DatagramPacket(req, req.length, addr, ClockSyncHelper.SNTP_PORT);
            socket.send(out);

            byte[] resp = new byte[ClockSyncHelper.SNTP_PACKET_SIZE];
            DatagramPacket in = new DatagramPacket(resp, resp.length);
            socket.receive(in);
            long t4 = System.currentTimeMillis();
            return ClockSyncHelper.parseSntpResponseMillis(resp, t1, t4);
        } catch (Throwable t) {
            Log.d(TAG, "NTP query failed for " + host + ": " + t.getMessage());
            return -1L;
        } finally {
            if (socket != null) {
                try { socket.close(); } catch (Throwable ignored) {}
            }
        }
    }

    private static void tryEnableAutoTime(Context ctx) {
        try {
            Settings.Global.putInt(ctx.getContentResolver(), Settings.Global.AUTO_TIME, 1);
            Log.i(TAG, "Enabled Settings.Global.AUTO_TIME=1");
        } catch (Throwable ignored) {
            // Normal non-system apps cannot write Settings.Global without WRITE_SECURE_SETTINGS.
        }
    }

    private static boolean tryAlarmManagerSetTime(Context ctx, long utcMs) {
        try {
            AlarmManager am = (AlarmManager) ctx.getSystemService(Context.ALARM_SERVICE);
            if (am == null) return false;
            am.setTime(utcMs);
            return Math.abs(System.currentTimeMillis() - utcMs) < 10_000L;
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static boolean tryRootSetTime(long utcMs) {
        // Strict digits-and-dot formats from ClockSyncHelper — zero shell injection risk.
        String toolboxUtc = ClockSyncHelper.formatToolboxDateUtc(utcMs);
        String toyboxUtc = ClockSyncHelper.formatToyboxDateUtc(utcMs);
        String cmd;
        if (Build.VERSION.SDK_INT >= 23) {
            cmd = "settings put global auto_time 1 2>/dev/null; date -u " + toyboxUtc
                    + " || date -s " + toolboxUtc + "\n";
        } else {
            // Android 4.4 / 5.1 toolbox `date -s YYYYMMDD.HHMMSS` expects local time,
            // so pass TZ=UTC0 and fall back to toybox format if present.
            cmd = "settings put global auto_time 1 2>/dev/null; TZ=UTC0 date -s " + toolboxUtc
                    + " || date -u " + toyboxUtc + "\n";
        }
        Process p = null;
        try {
            p = Runtime.getRuntime().exec(new String[]{"su"});
            DataOutputStream os = new DataOutputStream(p.getOutputStream());
            os.writeBytes(cmd);
            os.writeBytes("exit\n");
            os.flush();
            os.close();
            long deadline = System.currentTimeMillis() + 4000L;
            boolean exited = false;
            while (System.currentTimeMillis() < deadline) {
                try {
                    p.exitValue();
                    exited = true;
                    break;
                } catch (IllegalThreadStateException running) {
                    try { Thread.sleep(100); } catch (InterruptedException ie) {
                        Thread.currentThread().interrupt();
                        p.destroy();
                        return false;
                    }
                }
            }
            if (!exited) {
                p.destroy();
                return false;
            }
            return Math.abs(System.currentTimeMillis() - utcMs) < 15_000L;
        } catch (Throwable t) {
            Log.d(TAG, "su clock sync unavailable: " + t.getMessage());
            return false;
        } finally {
            if (p != null) {
                try { p.destroy(); } catch (Throwable ignored) {}
            }
        }
    }
}
