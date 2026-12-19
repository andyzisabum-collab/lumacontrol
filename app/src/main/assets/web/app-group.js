// Open Alpha2 — client logic (app-group.js)
// 內容: 群控鏡像——開按鈕自動搜尋與網段機械人，之後這部機做什麼、跟隨名單上的機跟做什麼；關按鈕即停。
// 原理: 每部機都是獨立 HTTP server (:8888，已開 CORS，見 HttpServer.java)，
//       瀏覽器直接 fan-out fetch 去每部機，不經後端轉發，所以不必改 Java／OpenAPI／spec。
// 全部檔案共用 window/global scope (沒有用 ES module), 載入順序由 index.html 的
// <script src="..."> 順序決定 - 詳見 index.html 頭那段 comment。

// ---------------- 跟隨名單 ----------------
// 存在 localStorage "group_ips"，每行一部，格式：IP [token]，例如：
//   192.168.1.101
//   192.168.1.102 12345678        (這部有開面板口令就空格後加 token)
//   http://192.168.1.103:8888
// 無寫 port 預設 8888；token 無寫就用現在這頁記住的 panel_token。
// 名單由開鏡像的時候自動搜尋填入＋手加行補充，平時不必搞。
function groupParseText(raw) {
  const out = [];
  (raw || "").split("\n").forEach(function (line) {
    const t = line.trim();
    if (!t || t.charAt(0) === "#") return;
    const parts = t.split(/[\s,;]+/).filter(function (s) { return !!s; });
    if (parts.length === 0) return;
    let host = parts[0].replace(/\/+$/, "");
    let base;
    if (/^https?:\/\//i.test(host)) {
      base = host;
    } else if (host.indexOf(":") >= 0) {
      base = "http://" + host;
    } else {
      base = "http://" + host + ":8888";
    }
    out.push({ base: base, label: parts[0], token: parts[1] || "" });
  });
  return out;
}

function groupParseList() {
  return groupParseText(groupGetSavedText());
}

function groupGetSavedText() {
  try { return localStorage.getItem("group_ips") || ""; } catch (e) { return ""; }
}

function groupSetSavedText(t) {
  try { localStorage.setItem("group_ips", t || ""); } catch (e) { /* private mode 寫不入就當無記住 */ }
  try { mirrorRefreshLabel(); } catch (e) {}
}

// 手加行（有口令的機掃不到先用）：一行 "IP token"，併入名單即檢測。
function groupManualAdd() {
  const el = document.getElementById("groupManual");
  const line = el ? (el.value || "").trim() : "";
  if (!line) return;
  const cur = groupGetSavedText().replace(/\s+$/, "");
  groupSetSavedText((cur ? cur + "\n" : "") + line + "\n");
  if (el) el.value = "";
  groupCheckOnline();
}

// ---------------- 單機 fetch ----------------
// 與 app-core.js api()/sysApi() 一樣，只是 base 是目標機械人（跨機，靠後端 CORS * 放行）。
// prefix: alpha2（主 API）/ system（音樂/探索）/ direct（底層直調）/ xiaozhi（AI 橋接）。
function groupFetchPrefix(entry, prefix, apiPath, params) {
  const qs = params ? "?" + new URLSearchParams(params).toString() : "";
  const url = entry.base + "/api/" + prefix + "/" + apiPath + qs;
  const headers = {};
  const tok = entry.token || ((typeof panelTokenGet === "function") ? panelTokenGet() : "");
  if (tok) headers["Authorization"] = "Bearer " + tok;
  const ctrl = new AbortController();
  const timer = setTimeout(function () { try { ctrl.abort(); } catch (e) {} }, 6000);
  return fetch(url, { headers: headers, signal: ctrl.signal }).then(function (res) {
    clearTimeout(timer);
    return res.json().catch(function () {
      return { ok: false, error: "invalid response (status " + res.status + ")" };
    }).then(function (json) {
      return { base: entry.base, label: entry.label, ok: !!(json && json.ok), data: json };
    });
  }).catch(function (err) {
    clearTimeout(timer);
    const msg = (err && err.name === "AbortError") ? "timeout (6s)" : String(err);
    return { base: entry.base, label: entry.label, ok: false, data: { ok: false, error: msg } };
  });
}

function groupFetchSystem(entry, sysPath) {
  return groupFetchPrefix(entry, "system", sysPath, null);
}

function groupNeedList() {
  const list = groupParseList();
  if (list.length === 0) {
    showError(t("group_heading"), new Error(t("group_empty_list")));
  }
  return list;
}

// ---------------- 鏡像模式 ----------------
// 開按鈕後，是這部機面板按任何按鈕（動作／舵機／LED／說話／音樂…），名單上其他機都會同步做一次。
// 實現：app-core.js 的 api()/sysApi()/directApi()、app-xiaozhi.js 的 xiaozhiApi()、
// blockly-page.js 的同名 helper，每次呼叫都會順手調 mirrorFanout()（fire-and-forget，
// 回傳照舊只跟本機結果，跟隨失敗靜默略過，絕對不彈 error banner 阻住本機操作）。
// 群控 tab 自己的 fan-out（groupFetchPrefix）不經那幾個 helper，所以不會遞歸。
function mirrorEnabled() {
  try { return localStorage.getItem("mirror_on") === "1"; } catch (e) { return false; }
}

// 這次呼叫應不應該鏡像：只是 101 個「動作類」寫入（播／舵機／燈／聲／跟隨／小智對話…），
// 其餘 98 個一律不跟——查詢輪詢、認證、探索、燒韌體（upgrade）、下載、機械人／舵機 ID 寫入、
// 影相錄影、收藏。規則已對住 api-client.js 全部 199 個 endpoint 逐條驗過
// （101 鏡像／98 跳過）。
function mirrorShouldSend(prefix, path) {
  const full = prefix + "/" + path;
  if (/auth\//.test(full)) return false;                        // 面板認證：永不
  if (/(^|\/)discover$/.test(full)) return false;               // 探索：純讀
  if (/upgrade/.test(full)) return false;                      // 燒韌體（胸板／舵機）：永不，變磚風險
  if (/download/.test(full)) return false;                     // 下載（動作包／APK／Vosk 幾十 MB）：永不
  if (/misc\/set_uuid/.test(full)) return false;               // 機械人 ID：每部必須唯一，跟了會撞 ID
  if (/servo\/modify-id/.test(full)) return false;             // 舵機 ID：逐部手術，不跟
  if (/^alpha2\/chest\//.test(full)) return false;             // 胸板升級機械：永不
  if (/^alpha2\/servo\/(angle|back-angle|read|version|hardware)/.test(full)) return false; // 純讀（cmd6 會令舵機瞬間鬆力）
  if (/snapshot|take_photo/.test(full)) return false;          // 影相（二進制回傳，A 機 UI 會亂）
  if (/camera\/video\//.test(full)) return false;              // 錄影（存儲副作用，用萬能指令逐部開）
  if (/favorites\//.test(full)) return false;                  // 收藏：數據管理，不跟
  if (/\/cur_tts_/.test(full)) return false;                   // TTS 現況查詢
  if (/\/get/.test(full)) return false;                        // /get、/get_xxx、get_default_grammar（純讀；寫入類無一個含 /get，已驗）
  if (/(voices|languages|engines|status|search|sizes|request_uuid)$/.test(full)) return false; // 各類查詢尾
  if (/\/(list|verify|info|catalog|models|supported|fps|spectrum|probe|page)$/.test(full)) return false; // 各類查詢尾
  if (/games\/chess\//.test(full)) return false;               // 棋局本地手勢與燈效不跟隨
  if (/autonomy\/(think|cortex)\//.test(full)) return false;   // 神經皮層單機操作不跟隨
  return true;
}

// 名單裡面那個是否自己（開面板這部）：與 host＋與 port 才算——經 adb forward（localhost）
// 開不會誤殺 LAN IP；掃機的時候重會用 UUID 再剔一次。
function groupIsSelfEntry(entry) {
  try {
    const m = /^https?:\/\/([^\/:]+)(?::(\d+))?/i.exec(entry.base || "");
    if (!m) return false;
    if (m[1].toLowerCase() !== (location.hostname || "").toLowerCase()) return false;
    return (m[2] || "8888") === (location.port || "8888");
  } catch (e) { return false; }
}

function mirrorFanout(prefix, path, params) {
  try {
    if (!mirrorEnabled()) return;
    if (!mirrorShouldSend(prefix, path)) return;
    let saved = "";
    try { saved = localStorage.getItem("group_ips") || ""; } catch (e) {}
    const list = groupParseText(saved).filter(function (e) { return !groupIsSelfEntry(e); });
    if (list.length === 0) return;
    list.forEach(function (e) {
      try { groupFetchPrefix(e, prefix, path, params); } catch (err) {}
    });
  } catch (e) {}
}

function mirrorToggle() {
  const el = document.getElementById("mirrorToggle");
  const on = !!(el && el.checked);
  try { localStorage.setItem("mirror_on", on ? "1" : "0"); } catch (e) {}
  mirrorRefreshLabel();
  // 開按鈕即自動搜尋與網段機械人，掃完名單即用；關按鈕即停（mirrorFanout 每次都看按鈕）。
  if (on) { try { groupScanSubnet(); } catch (e) {} }
}

// 進階卡總開關（與 panelAuthCardToggle 一致寫法）：預設收起，揭開先顯示內容；
// 不記狀態，每次入頁預設關。裡面 Mirror 按鈕本身狀態獨立記在 localStorage。
function groupCardToggle() {
  const enabled = document.getElementById("groupCardEnabled");
  const body = document.getElementById("groupCardBody");
  const hint = document.getElementById("groupCardDisabledHint");
  const on = !!(enabled && enabled.checked);
  if (body) body.style.display = on ? "block" : "none";
  if (hint) hint.style.display = on ? "none" : "block";
  if (on) {
    try { groupRefreshDances(); } catch (e) {}
    try { groupCheckOnlineQuiet(); } catch (e) {}
  }
}

// 語言切換重標（setUiLanguage 經這裡呼叫，與其他卡的 *ApplyUiLanguage 一致）。
function groupApplyUiLanguage() {
  try { mirrorRefreshLabel(); } catch (e) {}
  try { groupUpdateDanceSpeedLabel(); } catch (e) {}
}

function mirrorRefreshLabel() {
  const el = document.getElementById("mirrorToggle");
  const st = document.getElementById("mirrorStatus");
  const on = mirrorEnabled();
  if (el) el.checked = on;
  if (st) {
    let n = 0;
    try { n = groupParseText(groupGetSavedText()).length; } catch (e) {}
    st.textContent = on ? t("group_status_on", { n: n }) : t("group_status_off");
  }
}

// ---------------- 子網自動搜機 ----------------
// 由現在正在開的面板地址估子網（http://192.168.1.50:8888/ → 192.168.1.），
// 逐個 probe :8888/api/system/discover（1.5s timeout，32 並行一批），
// 找到的自動併入名單（保留原有 token，剔走自己），跟住自動跑一次在線檢測。
function groupDefaultSubnet() {
  try {
    const m = /^(\d{1,3}\.\d{1,3}\.\d{1,3})\.\d{1,3}$/.exec(location.hostname || "");
    if (m) return m[1] + ".";
  } catch (e) {}
  return "";
}

function groupProbeOne(prefix, i, selfIp, selfUuid) {
  const ip = prefix + i;
  if (ip === selfIp) return Promise.resolve(null);
  const url = "http://" + ip + ":8888/api/system/discover";
  const doFetch = function (headers) {
    const ctrl = new AbortController();
    const timer = setTimeout(function () { try { ctrl.abort(); } catch (e) {} }, 1500);
    return fetch(url, { headers: headers, signal: ctrl.signal }).then(function (res) {
      clearTimeout(timer);
      return res;
    }).catch(function () { clearTimeout(timer); return null; });
  };
  // First probe WITHOUT leaking host panel token (avoids unnecessary preflight & 401 mismatch).
  // Only retry with host token if the target explicitly replies 401.
  return doFetch({}).then(function (res) {
    if (!res) return null;
    if (res.status === 401) {
      let tok = "";
      try { tok = (typeof panelTokenGet === "function") ? panelTokenGet() : ""; } catch (e) {}
      if (!tok) return null;
      return doFetch({ Authorization: "Bearer " + tok });
    }
    return res;
  }).then(function (res) {
    if (!res || !res.ok) return null;
    return res.json().catch(function () { return null; }).then(function (json) {
      if (!json || !json.ok) return null;
      const uuid = (json.robot && json.robot.chestUuid) || null;
      if (uuid && selfUuid && uuid === selfUuid) return null; // adb forward 時 IP 認不到，用 UUID 認
      return { ip: ip, uuid: uuid };
    });
  }).catch(function () { return null; });
}

function groupScanSubnet() {
  const input = document.getElementById("groupSubnet");
  let prefix = ((input && input.value) || "").trim() || groupDefaultSubnet();
  if (!/^\d{1,3}\.\d{1,3}\.\d{1,3}\.$/.test(prefix)) {
    showError(t("group_heading"), new Error(t("group_scan_invalid")));
    return;
  }
  if (input) input.value = prefix;
  const st = document.getElementById("groupScanStatus");
  const say = function (t2) { if (st) st.textContent = t2; };
  say(t("group_scanning", { subnet: prefix, done: 0, found: 0 }));
  // 先問自己取 IP＋UUID，免將自己加入跟隨名單。
  Alpha2Api.systemDiscover().then(function (self) {
    let selfIp = "";
    let selfUuid = null;
    try { selfIp = location.hostname || ""; } catch (e) {}
    try { selfUuid = (self && self.robot && self.robot.chestUuid) || null; } catch (e) {}
    const found = [];
    let done = 0;
    const batch = function (start) {
      const jobs = [];
      for (let i = start; i < start + 32 && i <= 254; i++) {
        jobs.push(groupProbeOne(prefix, i, selfIp, selfUuid).then(function (r) {
          done++;
          if (r) found.push(r);
          say(t("group_scanning", { subnet: prefix, done: done, found: found.length }));
        }));
      }
      return Promise.all(jobs).then(function () {
        if (start + 32 <= 254) return batch(start + 32);
        return null;
      });
    };
    return batch(1).then(function () { return found; });
  }).then(function (found) {
    if (!found) return;
    // 併入名單：已有 IP 保留原行（含手加 token），新找到的 append 裸 IP。
    const cur = groupGetSavedText();
    const have = {};
    groupParseText(cur).forEach(function (e) { have[e.base] = true; });
    const lines = cur ? cur.split("\n") : [];
    found.forEach(function (f) {
      const base = "http://" + f.ip + ":8888";
      if (!have[base]) { lines.push(f.ip); have[base] = true; }
    });
    groupSetSavedText(lines.join("\n"));
    say(t("group_scan_found", { n: found.length }) + (found.length ? ((uiLang === "en" ? ": " : "：") + found.map(function (f) { return f.ip; }).join(uiLang === "en" ? ", " : "、")) : ""));
    groupCheckOnline();
  }).catch(function (err) {
    say(t("group_scan_failed", { err: String((err && err.message) || err) }));
  });
}

// ---------------- 在線檢測 + 延遲 / 移除 / 清除 ----------------
var groupLastRttByBase = {};
var syncDanceTimer = 0;

function groupRemoveEntry(baseToRemove) {
  const lines = groupGetSavedText().split("\n").filter(function (line) {
    const parsed = groupParseText(line);
    return !(parsed.length > 0 && parsed[0].base === baseToRemove);
  });
  groupSetSavedText(lines.join("\n"));
  groupCheckOnlineQuiet();
}

function groupClearList() {
  groupSetSavedText("");
  groupLastRttByBase = {};
  const out = document.getElementById("groupRobotList");
  if (out) out.textContent = "-";
}

function groupCheckOnlineQuiet() {
  const list = groupParseList();
  const out = document.getElementById("groupRobotList");
  if (list.length === 0) {
    if (out) out.textContent = "-";
    return Promise.resolve([]);
  }
  return groupCheckOnlineInternal(list);
}

function groupCheckOnline() {
  const list = groupNeedList();
  if (list.length === 0) return Promise.resolve([]);
  return groupCheckOnlineInternal(list);
}

function groupCheckOnlineInternal(list) {
  const out = document.getElementById("groupRobotList");
  if (out) out.textContent = t("group_checking");
  return Promise.all(list.map(function (e) {
    const t0 = performance.now();
    return groupFetchSystem(e, "discover").then(function (r) {
      r.rttMs = Math.round(performance.now() - t0);
      if (r.ok) groupLastRttByBase[r.base] = r.rttMs;
      return r;
    });
  })).then(function (results) {
    if (!out) return results;
    out.innerHTML = "";
    results.forEach(function (r) {
      const chip = document.createElement("div");
      chip.className = "chip group-robot-chip";
      let text = (r.ok ? "✓ " : "✗ ") + r.label;
      if (r.ok && r.data && r.data.robot && r.data.robot.chestUuid) {
        text += " (" + String(r.data.robot.chestUuid).slice(-6) + ")";
      }
      if (r.ok && typeof r.rttMs === "number") {
        text += " · " + r.rttMs + "ms";
      }
      if (!r.ok && r.data && r.data.error) text += " — " + r.data.error;
      const span = document.createElement("span");
      span.textContent = text;
      chip.appendChild(span);
      const rm = document.createElement("button");
      rm.type = "button";
      rm.className = "group-chip-rm";
      rm.textContent = "×";
      rm.setAttribute("aria-label", "Remove " + r.label);
      rm.onclick = function (ev) {
        ev.stopPropagation();
        groupRemoveEntry(r.base);
      };
      chip.appendChild(rm);
      chip.style.setProperty("--chip-color", r.ok ? "#16a34a" : "#dc2626");
      out.appendChild(chip);
    });
    return results;
  });
}

// ---------------- 多機同步跳舞 (3-2-1 倒數 + RTT 補償) ----------------
function groupUpdateDanceSpeedLabel() {
  const s = document.getElementById("syncDanceSpeed");
  const v = document.getElementById("syncDanceSpeedVal");
  if (s && v) v.textContent = parseFloat(s.value || "1.0").toFixed(1) + "x";
}

function groupRefreshDances() {
  const sel = document.getElementById("syncDanceSelect");
  const showAll = !!(document.getElementById("syncDanceShowAll") && document.getElementById("syncDanceShowAll").checked);
  if (!sel) return Promise.resolve();
  const prev = sel.value;
  return Alpha2Api.actionList().then(function (res) {
    const actions = (res && res.ok && Array.isArray(res.actions)) ? res.actions : [];
    const list = showAll ? actions : actions.filter(function (a) {
      return String(a.type) === "2" || /dance|舞/i.test((a.nameEn || "") + " " + (a.nameCn || ""));
    });
    sel.innerHTML = "";
    if (list.length === 0) {
      const opt = document.createElement("option");
      opt.value = "";
      opt.textContent = t("sync_dance_empty");
      sel.appendChild(opt);
      return;
    }
    list.forEach(function (a) {
      const opt = document.createElement("option");
      opt.value = a.id;
      const label = (uiLang === "zh")
        ? (a.nameCn || a.nameEn || a.id)
        : (a.nameEn || a.nameCn || a.id);
      opt.textContent = label + " (" + a.id + ")";
      sel.appendChild(opt);
    });
    if (prev && Array.prototype.some.call(sel.options, function (o) { return o.value === prev; })) {
      sel.value = prev;
    }
  }).catch(function () {});
}

function groupStartSyncDance() {
  const sel = document.getElementById("syncDanceSelect");
  const st = document.getElementById("syncDanceStatus");
  const cd = document.getElementById("syncDanceCountdown");
  const speedEl = document.getElementById("syncDanceSpeed");
  const actionId = sel ? sel.value : "";
  if (!actionId) {
    if (st) st.textContent = t("sync_dance_empty");
    return;
  }
  if (syncDanceTimer) {
    clearInterval(syncDanceTimer);
    syncDanceTimer = 0;
  }
  const speed = speedEl ? (Math.round(parseFloat(speedEl.value || "1.0") * 10) / 10) : 1.0;
  const followers = groupParseList().filter(function (e) { return !groupIsSelfEntry(e); });

  // Pre-set playback speed on host + all followers before countdown ends
  try {
    api("ubx/speed", { value: speed }).catch(function () {});
  } catch (e) {}
  followers.forEach(function (f) {
    try { groupFetchPrefix(f, "alpha2", "ubx/speed", { value: speed }); } catch (e) {}
  });

  let count = 3;
  if (cd) { cd.hidden = false; cd.textContent = String(count); }
  if (st) st.textContent = t("sync_dance_counting", { n: count, robots: followers.length + 1 });

  syncDanceTimer = setInterval(function () {
    count--;
    if (count > 0) {
      if (cd) cd.textContent = String(count);
      if (st) st.textContent = t("sync_dance_counting", { n: count, robots: followers.length + 1 });
      return;
    }
    clearInterval(syncDanceTimer);
    syncDanceTimer = 0;
    if (cd) cd.hidden = true;

    // RTT-compensated fire: launch slower-latency robots slightly ahead so everyone starts together
    const hostDelay = 0;
    let maxHalfRtt = hostDelay;
    const followerHalf = followers.map(function (f) {
      const rtt = groupLastRttByBase[f.base] || 20;
      const half = Math.min(250, Math.round(rtt / 2));
      if (half > maxHalfRtt) maxHalfRtt = half;
      return { entry: f, half: half };
    });

    // Fire followers
    followerHalf.forEach(function (item) {
      const waitMs = Math.max(0, maxHalfRtt - item.half);
      setTimeout(function () {
        groupFetchPrefix(item.entry, "alpha2", "action/play", { name: actionId });
      }, waitMs);
    });
    // Fire host (direct fetch without mirrorFanout so we don't double-trigger followers!)
    setTimeout(function () {
      const headers = {};
      try {
        const tok = (typeof panelTokenGet === "function") ? panelTokenGet() : "";
        if (tok) headers["Authorization"] = "Bearer " + tok;
      } catch (e) {}
      fetch("/api/alpha2/action/play?name=" + encodeURIComponent(actionId), { headers: headers })
        .catch(function () {});
    }, Math.max(0, maxHalfRtt - hostDelay));

    if (st) st.textContent = t("sync_dance_launched", { robots: followers.length + 1 });
  }, 850);
}

function groupStopSyncDance() {
  if (syncDanceTimer) {
    clearInterval(syncDanceTimer);
    syncDanceTimer = 0;
  }
  const cd = document.getElementById("syncDanceCountdown");
  if (cd) cd.hidden = true;
  const st = document.getElementById("syncDanceStatus");
  const followers = groupParseList().filter(function (e) { return !groupIsSelfEntry(e); });
  followers.forEach(function (f) {
    try { groupFetchPrefix(f, "alpha2", "action/stop", null); } catch (e) {}
  });
  const headers = {};
  try {
    const tok = (typeof panelTokenGet === "function") ? panelTokenGet() : "";
    if (tok) headers["Authorization"] = "Bearer " + tok;
  } catch (e) {}
  fetch("/api/alpha2/action/stop", { headers: headers }).catch(function () {});
  if (st) st.textContent = t("sync_dance_stopped", { robots: followers.length + 1 });
}

// 入頁：子網預設＋鏡像按鈕狀態；如果上次鏡像開住，立即重掃一次（DHCP 換 IP 都跟得回）。
document.addEventListener("DOMContentLoaded", function () {
  try {
    const s = document.getElementById("groupSubnet");
    if (s && !s.value) s.value = groupDefaultSubnet();
  } catch (e) {}
  try { mirrorRefreshLabel(); } catch (e) {}
  try { groupUpdateDanceSpeedLabel(); } catch (e) {}
  try { if (mirrorEnabled()) groupScanSubnet(); } catch (e) {}
});
