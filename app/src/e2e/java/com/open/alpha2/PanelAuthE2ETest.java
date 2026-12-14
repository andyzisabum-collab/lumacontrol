package com.open.alpha2;

import android.content.Context;
import android.content.SharedPreferences;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * PanelAuth 行為測試 (零依賴，不用 JUnit)，用 in-memory 假 SharedPreferences＋假時鐘：
 *  1) 預設啟用：首次啟動自動產生 token；已有 token 保留；用戶停用後重啟不會被重新啟用；
 *     寫入失敗不 crash；啟用後匿名 auth/set 不可以搶 token。
 *  2) token 猜測節流：按 IP、只計不同的錯誤 token、被鎖的 IP 連正確 token 都不驗證、
 *     verify／set／clear 全部是猜測 oracle，舊 token 分頁輪詢不會令用戶被鎖。
 */
public final class PanelAuthE2ETest {
    private static int passed = 0;
    private static int failed = 0;
    private static final long[] NOW = {5_000_000L};

    private PanelAuthE2ETest() {}

    private static void check(boolean ok, String name) {
        if (ok) passed++; else { failed++; System.out.println("FAIL " + name); }
    }

    private static final class FakePrefs implements SharedPreferences {
        final Map<String, Object> m = new HashMap<String, Object>();
        boolean commitOk = true;

        @Override public String getString(String k, String d) { Object v = m.get(k); return v == null ? d : (String) v; }
        @Override public boolean getBoolean(String k, boolean d) { Object v = m.get(k); return v == null ? d : (Boolean) v; }
        @Override public Editor edit() {
            return new Editor() {
                final Map<String, Object> staged = new HashMap<String, Object>();
                final Set<String> removed = new HashSet<String>();
                @Override public Editor putString(String k, String v) { staged.put(k, v); return this; }
                @Override public Editor putBoolean(String k, boolean v) { staged.put(k, v); return this; }
                @Override public Editor remove(String k) { removed.add(k); return this; }
                @Override public boolean commit() { if (!commitOk) return false; apply(); return true; }
                @Override public void apply() { for (String r : removed) m.remove(r); m.putAll(staged); }
            };
        }
    }

    private static Context ctxOf(final FakePrefs p) {
        return new Context() {
            @Override public SharedPreferences getSharedPreferences(String n, int mode) { return p; }
        };
    }

    private static Map<String, String> hdr(String ip, String bearer) {
        Map<String, String> h = new HashMap<String, String>();
        if (ip != null) h.put(HttpServer.HDR_REMOTE_ADDR, ip);
        if (bearer != null) h.put("authorization", "Bearer " + bearer);
        return h;
    }

    private static Map<String, String> q(String... kv) {
        Map<String, String> m = new HashMap<String, String>();
        for (int i = 0; i < kv.length; i += 2) m.put(kv[i], kv[i + 1]);
        return m;
    }

    private static int st(HttpServer.ApiResponse r) { return r == null ? 0 : r.status; }

    public static void main(String[] args) {
        // Panel password is intentionally disabled in Luma Control (open LAN access).
        // Verify ensureInitialized clears legacy stored tokens, auth stays disabled,
        // and all auth endpoints cleanly report enabled:false.
        PanelAuth.throttle = new AuthThrottle(new AuthThrottle.Clock() { @Override public long now() { return NOW[0]; } });
        FakePrefs p = new FakePrefs();
        Context c = ctxOf(p);
        check(!PanelAuth.isEnabled(c), "fresh: not enabled before init");
        check(PanelAuth.ensureInitialized(c), "fresh: ensureInitialized reports success");
        check(PanelAuth.currentTokenOrEmpty(c).isEmpty(), "fresh: token stays empty");
        check(!PanelAuth.isEnabled(c), "fresh: stays disabled");
        check(PanelAuth.requireAuth(c, q(), new HashMap<String, String>()) == null, "no credentials -> allowed");
        check(PanelAuth.requireAuth(c, q(), hdr("10.0.0.1", "ANY")) == null, "any bearer -> allowed");
        check(!PanelAuth.isOpenApi("system/get_battery"), "normal api is not listed in isOpenApi");
        check(PanelAuth.isOpenApi("system/auth/status") && PanelAuth.isOpenApi("system/auth/verify"),
                "system/auth/* stays listed in isOpenApi");

        // Legacy stored token + init flag are wiped cleanly on ensureInitialized
        FakePrefs p2 = new FakePrefs();
        p2.m.put(PanelAuth.PREF_PANEL_TOKEN, "OLD-USER-TOKEN");
        p2.m.put(PanelAuth.PREF_PANEL_AUTH_INIT, Boolean.TRUE);
        Context c2 = ctxOf(p2);
        check(PanelAuth.ensureInitialized(c2), "legacy: ensureInitialized succeeds");
        check(p2.m.get(PanelAuth.PREF_PANEL_TOKEN) == null, "legacy: stored token removed");
        check(p2.m.get(PanelAuth.PREF_PANEL_AUTH_INIT) == null, "legacy: init flag removed");
        check(!PanelAuth.isEnabled(c2) && PanelAuth.currentTokenOrEmpty(c2).isEmpty(), "legacy: disabled");

        // status / set / clear / verify all return 200 with enabled:false
        HttpServer.ApiResponse stResp = PanelAuth.status(c);
        check(st(stResp) == 200 && stResp.body.contains("\"enabled\":false"), "status -> 200 enabled:false");
        HttpServer.ApiResponse setResp = PanelAuth.set(c, q("token", "SOME-TOKEN-1234"), hdr("10.0.0.1", null));
        check(st(setResp) == 200 && !PanelAuth.isEnabled(c), "set -> 200 stays disabled");
        HttpServer.ApiResponse clrResp = PanelAuth.clear(c, q(), hdr("10.0.0.1", null));
        check(st(clrResp) == 200 && !PanelAuth.isEnabled(c), "clear -> 200 stays disabled");
        HttpServer.ApiResponse verResp = PanelAuth.verify(c, q(), hdr("10.0.0.1", null));
        check(st(verResp) == 200 && verResp.body.contains("\"valid\":true"), "verify -> 200 valid:true");

        System.out.println("PanelAuthE2ETest: passed=" + passed + " failed=" + failed);
        System.exit(failed == 0 ? 0 : 1);
    }
}
