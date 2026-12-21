// Open Alpha2 — Choreograph tab (app-choreograph.js)
// Interactive servo map & runtime-only servo mute controls (RAM only, resets on reboot).

(function () {
  const SERVO_8KG = new Set([2, 3, 5, 6, 17, 18, 19, 20]);
  const SERVO_20KG = new Set([1, 4, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16]);

  // Anatomical front-facing coordinates inside SVG viewBox="0 0 340 468".
  // Viewer-left = robot Right arm/leg; viewer-right = robot Left arm/leg.
  // arrow: { x, y, dir: "ud" | "lr" } places a crisp double-headed arrow showing movement axis.
  const NODE_POS = {
    19: { x: 170, y: 80,  r: 16, arrow: { x: 199, y: 80,  dir: "lr" } },
    20: { x: 170, y: 42,  r: 16, arrow: { x: 197, y: 42,  dir: "ud" } },

    1:  { x: 112, y: 126, r: 16, arrow: { x: 112, y: 98,  dir: "ud" } },
    2:  { x: 74,  y: 138, r: 15, arrow: { x: 74,  y: 113, dir: "lr" } },
    3:  { x: 64,  y: 194, r: 15, arrow: { x: 38,  y: 194, dir: "ud" } },
    17: { x: 58,  y: 250, r: 15 },

    4:  { x: 228, y: 126, r: 16, arrow: { x: 228, y: 98,  dir: "ud" } },
    5:  { x: 266, y: 138, r: 15, arrow: { x: 266, y: 113, dir: "lr" } },
    6:  { x: 276, y: 194, r: 15, arrow: { x: 302, y: 194, dir: "ud" } },
    18: { x: 282, y: 250, r: 15 },

    7:  { x: 134, y: 254, r: 15, arrow: { x: 106, y: 254, dir: "lr" } },
    8:  { x: 128, y: 292, r: 15, arrow: { x: 103, y: 292, dir: "ud" } },
    9:  { x: 128, y: 344, r: 15, arrow: { x: 103, y: 344, dir: "ud" } },
    10: { x: 128, y: 396, r: 15, arrow: { x: 103, y: 396, dir: "ud" } },
    11: { x: 114, y: 432, r: 14, arrow: { x: 114, y: 455, dir: "lr" } },

    12: { x: 206, y: 254, r: 15, arrow: { x: 234, y: 254, dir: "lr" } },
    13: { x: 212, y: 292, r: 15, arrow: { x: 237, y: 292, dir: "ud" } },
    14: { x: 212, y: 344, r: 15, arrow: { x: 237, y: 344, dir: "ud" } },
    15: { x: 212, y: 396, r: 15, arrow: { x: 237, y: 396, dir: "ud" } },
    16: { x: 226, y: 432, r: 14, arrow: { x: 226, y: 455, dir: "lr" } },

    21: { x: 142, y: 190, r: 13 },
    22: { x: 198, y: 190, r: 13 },
  };

  let state = {
    effective: new Set(),
    saved: new Set(),
    runtimeDisabled: new Set(),
    synced: false,
    busy: new Set(),
    hoveredId: null,
    seq: 0,
    desiredSeq: {},
    pendingDesired: new Map(), // id -> { disabled: boolean, seq: number, failed: boolean }
    clearInFlight: false,
    globalSlackened: false,
  };

  // Seed default state (1-20 active, 21-22 disabled) until backend responds.
  for (let i = 1; i <= 20; i++) {
    state.effective.add(i);
    state.saved.add(i);
  }

  function torqueClassOf(id) {
    if (SERVO_8KG.has(id)) return "8kg";
    if (SERVO_20KG.has(id)) return "20kg";
    return "extra";
  }

  function servoStateOf(id) {
    if (state.runtimeDisabled.has(id)) return "muted";
    if (!state.saved.has(id)) return "saved-off";
    return "active";
  }

  function setStatus(msg, tone) {
    const el = document.getElementById("choreoStatusMsg");
    if (!el) return;
    el.textContent = msg || "";
    el.className = "choreo-status-msg" + (tone ? " is-" + tone : "");
  }

  function slackenLockText() {
    const txt = typeof t === "function" ? t("choreo_slacken_locked") : "";
    return txt || "Slacken servos button was pressed, reactivate in the Home tab to use Choreograph";
  }

  function applySlackenUiLock() {
    const tab = document.getElementById("tab-choreograph");
    if (tab) {
      tab.classList.toggle("is-slacken-locked", !!state.globalSlackened);
    }
    const banner = document.getElementById("choreoSlackenBanner");
    if (banner) {
      banner.hidden = !state.globalSlackened;
      banner.textContent = slackenLockText();
    }
  }

  function adoptResponse(json, meta) {
    if (!json) return false;
    const hasSlackenFlag = typeof json.globalSlackened === "boolean";
    if (hasSlackenFlag) {
      state.globalSlackened = json.globalSlackened;
    }
    const hasMaskLists = Array.isArray(json.enabled) || Array.isArray(json.runtimeDisabled);
    if (!json.ok && !(hasSlackenFlag && hasMaskLists)) {
      if (hasSlackenFlag) {
        renderChoreograph();
      }
      return false;
    }
    const reqSeq = meta && typeof meta.seq === "number" ? meta.seq : state.seq;
    const eff = new Set(Array.isArray(json.enabled) ? json.enabled.map(Number) : Array.from(state.effective));
    const saved = new Set(Array.isArray(json.savedEnabled) ? json.savedEnabled.map(Number) : Array.from(eff));
    const rt = new Set(Array.isArray(json.runtimeDisabled) ? json.runtimeDisabled.map(Number) : Array.from(state.runtimeDisabled));

    // Authority #2 UI guard (always bows to Authority #1 Slacken Servos):
    // stale sync/clear/older responses must NEVER resurrect a locally muted servo.
    if (!state.globalSlackened) {
      state.pendingDesired.forEach(function (pending, id) {
        if (pending.disabled) {
          rt.add(id);
          eff.delete(id);
        } else if (reqSeq < pending.seq) {
          rt.delete(id);
          if (saved.has(id)) eff.add(id);
        }
      });
      if (meta && (meta.isSync || meta.isClear)) {
        const needReassert = [];
        state.runtimeDisabled.forEach(function (id) {
          const dSeq = state.desiredSeq[id] || 0;
          if (dSeq > reqSeq) {
            const missingOnServer = !rt.has(id);
            rt.add(id);
            eff.delete(id);
            if (meta.isClear && missingOnServer && !state.pendingDesired.has(id)) {
              needReassert.push({ id: id, seq: dSeq });
            }
          }
        });
        needReassert.forEach(function (item) {
          state.pendingDesired.set(item.id, { disabled: true, seq: item.seq, failed: false });
          state.busy.add(item.id);
          sendMuteWithRetry(item.id, item.seq, 0);
        });
      }
    }

    state.effective = eff;
    state.saved = saved;
    state.runtimeDisabled = rt;
    state.synced = true;

    // Keep Servo & Experiment tabs in sync with the safe merged effective mask.
    try {
      if (typeof servoEnableAdopt === "function") {
        const merged = Object.assign({}, json, {
          ok: true,
          enabled: Array.from(eff).sort(function (a, b) { return a - b; }),
          runtimeDisabled: Array.from(rt).sort(function (a, b) { return a - b; }),
        });
        servoEnableAdopt(merged);
      }
    } catch (e) {}

    renderChoreograph();
    if (state.globalSlackened) {
      setStatus(slackenLockText(), "warn");
    }
    return !!json.ok;
  }

  function sendMuteWithRetry(id, reqSeq, attempt) {
    if (state.globalSlackened) {
      state.busy.delete(id);
      state.pendingDesired.delete(id);
      renderChoreograph();
      setStatus(slackenLockText(), "warn");
      return Promise.resolve(null);
    }
    const retryDelays = [250, 700, 1500];
    return Alpha2Api.servoRuntimeDisable({ id: id, disabled: true }).then(function (json) {
      if (state.desiredSeq[id] !== reqSeq) return json;
      if (json && json.globalSlackened === true) {
        state.busy.delete(id);
        state.pendingDesired.delete(id);
        adoptResponse(json, { seq: reqSeq });
        return json;
      }
      if (!json || !json.ok) {
        throw new Error((json && json.error) || "request failed");
      }
      state.busy.delete(id);
      state.pendingDesired.delete(id);
      adoptResponse(json, { seq: reqSeq });
      const slackNote = json.slackened ? t("choreo_slack_ok") : t("choreo_slack_blind");
      setStatus(t("choreo_muted_done", { id: id, name: servoNameOf(id), slack: slackNote }), "muted");
      return json;
    }).catch(function (err) {
      if (state.desiredSeq[id] !== reqSeq) return null;
      if (state.globalSlackened) {
        state.busy.delete(id);
        state.pendingDesired.delete(id);
        renderChoreograph();
        setStatus(slackenLockText(), "warn");
        return null;
      }
      if (attempt < retryDelays.length) {
        setStatus(t("choreo_muting", { id: id, name: servoNameOf(id) }), "warn");
        return new Promise(function (resolve) {
          setTimeout(function () {
            if (state.desiredSeq[id] !== reqSeq || state.globalSlackened) {
              resolve(null);
              return;
            }
            resolve(sendMuteWithRetry(id, reqSeq, attempt + 1));
          }, retryDelays[attempt]);
        });
      }
      // Keep locally muted (fail-safe Authority #2) even if robot is temporarily unreachable.
      state.busy.delete(id);
      state.pendingDesired.set(id, { disabled: true, seq: reqSeq, failed: true });
      state.runtimeDisabled.add(id);
      state.effective.delete(id);
      renderChoreograph();
      setStatus(t("choreo_action_failed", { msg: (err && err.message) || err }), "warn");
      return null;
    });
  }

  function syncState(silent) {
    if (!window.Alpha2Api || typeof Alpha2Api.servoRuntimeDisableGet !== "function") return Promise.resolve(null);
    // Re-push any unconfirmed mute before syncing ONLY when Slacken Servos is NOT active.
    if (!state.globalSlackened) {
      state.pendingDesired.forEach(function (pending, id) {
        if (pending.disabled && pending.failed && !state.busy.has(id)) {
          pending.failed = false;
          state.busy.add(id);
          sendMuteWithRetry(id, pending.seq, 0);
        }
      });
    }
    const syncSeq = state.seq;
    return Alpha2Api.servoRuntimeDisableGet({}).then(function (json) {
      if (!adoptResponse(json, { seq: syncSeq, isSync: true }) && !silent && !(json && json.globalSlackened)) {
        setStatus(t("choreo_sync_failed"), "warn");
      }
      return json;
    }).catch(function (err) {
      if (!silent) {
        setStatus(t("choreo_sync_failed") + " (" + (err && err.message ? err.message : err) + ")", "warn");
      }
      return null;
    });
  }

  function toggleServo(id) {
    if (state.globalSlackened) {
      setStatus(slackenLockText(), "warn");
      return;
    }
    const st = servoStateOf(id);
    if (st === "saved-off") {
      setStatus(t("choreo_saved_off_notice", { id: id, name: servoNameOf(id) }), "warn");
      return;
    }
    const disableNow = st !== "muted";
    const reqSeq = ++state.seq;
    state.desiredSeq[id] = reqSeq;
    state.pendingDesired.set(id, { disabled: disableNow, seq: reqSeq, failed: false });
    state.busy.add(id);

    if (disableNow) {
      // Optimistic instant mute: update visual state BEFORE firing HTTP.
      state.runtimeDisabled.add(id);
      state.effective.delete(id);
      renderChoreograph();
      setStatus(t("choreo_muting", { id: id, name: servoNameOf(id) }), "muted");
      sendMuteWithRetry(id, reqSeq, 0);
      return;
    }

    renderChoreograph();
    setStatus(t("choreo_enabling", { id: id, name: servoNameOf(id) }), "info");
    Alpha2Api.servoRuntimeDisable({ id: id, disabled: false }).then(function (json) {
      if (state.desiredSeq[id] !== reqSeq) return;
      state.busy.delete(id);
      state.pendingDesired.delete(id);
      if (json && json.globalSlackened === true) {
        // Keep remembered mute state and lock UI under Authority #1 Slacken Servos.
        adoptResponse(json, { seq: reqSeq });
        return;
      }
      if (!adoptResponse(json, { seq: reqSeq })) {
        // Fail-safe: revert to muted if unmute was rejected.
        state.runtimeDisabled.add(id);
        state.effective.delete(id);
        renderChoreograph();
        setStatus(t("choreo_action_failed", { msg: (json && json.error) || "?" }), "warn");
        return;
      }
      setStatus(t("choreo_enabled_done", { id: id, name: servoNameOf(id) }), "ok");
    }).catch(function (err) {
      if (state.desiredSeq[id] !== reqSeq) return;
      state.busy.delete(id);
      state.pendingDesired.delete(id);
      // Fail-safe: keep muted if unmute failed.
      state.runtimeDisabled.add(id);
      state.effective.delete(id);
      renderChoreograph();
      setStatus(t("choreo_action_failed", { msg: (err && err.message) || err }), "warn");
    });
  }

  function clearAllRuntimeDisables() {
    if (state.globalSlackened) {
      setStatus(slackenLockText(), "warn");
      return;
    }
    if (state.runtimeDisabled.size === 0 || state.clearInFlight) return;
    const reqSeq = ++state.seq;
    state.clearInFlight = true;
    // Clear pending flags for older decisions and bump desiredSeq so old retries abort cleanly;
    // concurrent/later mutes remain protected.
    Array.from(state.pendingDesired.keys()).forEach(function (id) {
      const p = state.pendingDesired.get(id);
      if (p && p.seq < reqSeq) {
        state.desiredSeq[id] = reqSeq;
        state.pendingDesired.delete(id);
        state.busy.delete(id);
      }
    });
    const btn = document.getElementById("choreoReenableAllBtn");
    if (btn) btn.disabled = true;
    setStatus(t("choreo_clearing"), "info");
    Alpha2Api.servoRuntimeDisable({ clear: true }).then(function (json) {
      state.clearInFlight = false;
      if (!adoptResponse(json, { seq: reqSeq, isClear: true })) {
        renderSummary();
        setStatus(t("choreo_action_failed", { msg: (json && json.error) || "?" }), "warn");
        return;
      }
      setStatus(t("choreo_cleared_done"), "ok");
    }).catch(function (err) {
      state.clearInFlight = false;
      renderSummary();
      setStatus(t("choreo_action_failed", { msg: (err && err.message) || err }), "warn");
    });
  }

  function setHovered(id) {
    if (state.hoveredId === id) return;
    state.hoveredId = id;
    document.querySelectorAll(".choreo-node[data-choreo-id]").forEach(function (el) {
      const nid = parseInt(el.getAttribute("data-choreo-id"), 10);
      el.classList.toggle("is-hover", id != null && nid === id);
    });
    document.querySelectorAll(".choreo-servo-card[data-choreo-id]").forEach(function (el) {
      const nid = parseInt(el.getAttribute("data-choreo-id"), 10);
      el.classList.toggle("is-hover", id != null && nid === id);
    });
  }

  function coreAllEnabled() {
    for (let i = 1; i <= 20; i++) {
      if (!state.effective.has(i)) return false;
    }
    return true;
  }

  function buildBodySvg() {
    const svgWrap = document.getElementById("choreoSvgWrap");
    if (!svgWrap) return;

    const svgNS = "http://www.w3.org/2000/svg";
    function mk(tag, attrs, parent) {
      const el = document.createElementNS(svgNS, tag);
      if (attrs) {
        Object.keys(attrs).forEach(function (k) { el.setAttribute(k, String(attrs[k])); });
      }
      if (parent) parent.appendChild(el);
      return el;
    }

    svgWrap.innerHTML = "";
    const svg = mk("svg", {
      viewBox: "0 0 340 468",
      class: "choreo-body-svg",
      role: "img",
      "aria-label": t("choreo_diagram_label"),
    }, svgWrap);

    // Side labels (viewer-left is Robot Right; viewer-right is Robot Left)
    const lblR = mk("text", { x: 42, y: 24, class: "choreo-side-lbl", "text-anchor": "start" }, svg);
    lblR.textContent = t("choreo_side_right");
    const lblL = mk("text", { x: 298, y: 24, class: "choreo-side-lbl", "text-anchor": "end" }, svg);
    lblL.textContent = t("choreo_side_left");

    // Soft silhouette torso, head, limbs
    const skel = mk("g", { class: "choreo-skel" }, svg);
    // Head & neck
    mk("rect", { x: 132, y: 18, width: 76, height: 68, rx: 32, class: "choreo-part" }, skel);
    mk("rect", { x: 158, y: 84, width: 24, height: 20, rx: 8, class: "choreo-part" }, skel);
    // Visor hint
    mk("rect", { x: 146, y: 40, width: 48, height: 14, rx: 7, class: "choreo-visor" }, skel);
    // Torso
    mk("path", {
      d: "M110,114 Q110,102 126,102 L214,102 Q230,102 230,114 L222,232 Q220,248 202,248 L138,248 Q120,248 118,232 Z",
      class: "choreo-part"
    }, skel);
    // Chest core decorative ring
    mk("circle", { cx: 170, cy: 156, r: 16, class: "choreo-chest-ring" }, skel);
    // Connecting bones
    const bones = [
      // Arms
      [112, 126, 74, 138], [74, 138, 64, 194], [64, 194, 58, 250],
      [228, 126, 266, 138], [266, 138, 276, 194], [276, 194, 282, 250],
      // Shoulders across
      [112, 126, 170, 120], [228, 126, 170, 120], [170, 80, 170, 120],
      // Pelvis & legs
      [134, 254, 206, 254],
      [134, 254, 128, 292], [128, 292, 128, 344], [128, 344, 128, 396], [128, 396, 114, 432],
      [206, 254, 212, 292], [212, 292, 212, 344], [212, 344, 212, 396], [212, 396, 226, 432],
    ];
    bones.forEach(function (b) {
      mk("line", { x1: b[0], y1: b[1], x2: b[2], y2: b[3], class: "choreo-bone" }, skel);
    });
    // Feet bases
    mk("rect", { x: 86, y: 422, width: 58, height: 22, rx: 10, class: "choreo-part" }, skel);
    mk("rect", { x: 196, y: 422, width: 58, height: 22, rx: 10, class: "choreo-part" }, skel);
    // Extra port dashed box label
    const extraLbl = mk("text", { x: 170, y: 218, class: "choreo-extra-lbl", "text-anchor": "middle" }, skel);
    extraLbl.textContent = t("choreo_extra_tag");

    // Interactive servo nodes
    Object.keys(NODE_POS).forEach(function (k) {
      const id = Number(k);
      const pos = NODE_POS[id];
      const st = servoStateOf(id);
      const isBusy = state.busy.has(id);
      const g = mk("g", {
        class: "choreo-node is-" + st + (isBusy ? " is-busy" : "") + (state.hoveredId === id ? " is-hover" : ""),
        "data-choreo-id": id,
        role: "button",
        tabindex: state.globalSlackened ? "-1" : "0",
        "aria-disabled": state.globalSlackened ? "true" : "false",
        "aria-pressed": st === "muted" ? "true" : "false",
        "aria-label": "#" + id + " " + servoNameOf(id),
      }, svg);

      const titleEl = mk("title", null, g);
      titleEl.textContent = "#" + id + " " + servoNameOf(id) + " (" + torqueClassOf(id) + ") — "
        + (state.globalSlackened ? slackenLockText() + " · " + statusTextOf(st) : statusTextOf(st));

      mk("circle", { cx: pos.x, cy: pos.y, r: pos.r + 3, class: "choreo-node-halo" }, g);
      mk("circle", { cx: pos.x, cy: pos.y, r: pos.r, class: "choreo-node-bg" }, g);

      const txt = mk("text", {
        x: pos.x,
        y: pos.y + 4.5,
        class: "choreo-node-id",
        "text-anchor": "middle",
      }, g);
      txt.textContent = String(id);

      if (pos.arrow) {
        const ax = pos.arrow.x;
        const ay = pos.arrow.y;
        const ag = mk("g", { class: "choreo-arrow", "aria-hidden": "true" }, g);
        if (pos.arrow.dir === "ud") {
          mk("line", { x1: ax, y1: ay - 8, x2: ax, y2: ay + 8 }, ag);
          mk("polyline", { points: (ax - 3.5) + "," + (ay - 4.5) + " " + ax + "," + (ay - 8.5) + " " + (ax + 3.5) + "," + (ay - 4.5) }, ag);
          mk("polyline", { points: (ax - 3.5) + "," + (ay + 4.5) + " " + ax + "," + (ay + 8.5) + " " + (ax + 3.5) + "," + (ay + 4.5) }, ag);
        } else {
          mk("line", { x1: ax - 8, y1: ay, x2: ax + 8, y2: ay }, ag);
          mk("polyline", { points: (ax - 4.5) + "," + (ay - 3.5) + " " + (ax - 8.5) + "," + ay + " " + (ax - 4.5) + "," + (ay + 3.5) }, ag);
          mk("polyline", { points: (ax + 4.5) + "," + (ay - 3.5) + " " + (ax + 8.5) + "," + ay + " " + (ax + 4.5) + "," + (ay + 3.5) }, ag);
        }
      }

      if (st === "muted") {
        // Subtle diagonal mute slash inside node ring
        const d = pos.r * 0.72;
        mk("line", {
          x1: pos.x - d, y1: pos.y + d,
          x2: pos.x + d, y2: pos.y - d,
          class: "choreo-node-slash",
        }, g);
      }

      g.addEventListener("click", function () { toggleServo(id); });
      g.addEventListener("keydown", function (ev) {
        if (ev.key === "Enter" || ev.key === " ") {
          ev.preventDefault();
          toggleServo(id);
        }
      });
      g.addEventListener("mouseenter", function () { setHovered(id); });
      g.addEventListener("mouseleave", function () { setHovered(null); });
    });
  }

  function statusTextOf(st) {
    if (st === "muted") return t("choreo_state_muted");
    if (st === "saved-off") return t("choreo_state_saved_off");
    return t("choreo_state_active");
  }

  function renderSummary() {
    const activeCountEl = document.getElementById("choreoActiveCount");
    const mutedCountEl = document.getElementById("choreoMutedCount");
    const pktBadge = document.getElementById("choreoPacketBadge");
    const mutedListEl = document.getElementById("choreoMutedList");
    const clearBtn = document.getElementById("choreoReenableAllBtn");

    if (activeCountEl) {
      activeCountEl.textContent = state.effective.size + " / 22";
    }
    if (mutedCountEl) {
      mutedCountEl.textContent = String(state.runtimeDisabled.size);
    }
    if (clearBtn) {
      clearBtn.disabled = state.globalSlackened || state.runtimeDisabled.size === 0;
    }

    const atomic = coreAllEnabled();
    if (pktBadge) {
      pktBadge.textContent = atomic ? t("choreo_pkt_cmd3") : t("choreo_pkt_cmd5");
      pktBadge.className = "choreo-pill " + (atomic ? "is-atomic" : "is-fallback");
    }

    if (mutedListEl) {
      const sorted = Array.from(state.runtimeDisabled).sort(function (a, b) { return a - b; });
      if (sorted.length === 0) {
        mutedListEl.textContent = t("choreo_none_muted");
      } else {
        mutedListEl.textContent = t("choreo_muted_list_prefix") + sorted.map(function (id) {
          return "#" + id + " " + servoNameOf(id);
        }).join(", ");
      }
    }
  }

  function renderCards() {
    const wrap = document.getElementById("choreoGroups");
    if (!wrap || typeof SERVO_GROUPS === "undefined") return;
    wrap.innerHTML = "";

    SERVO_GROUPS.forEach(function (group) {
      const section = document.createElement("div");
      section.className = "choreo-group";

      const hdr = document.createElement("div");
      hdr.className = "choreo-group-head";
      const gLabel = uiLang === "en" ? group.labelEn : group.label;
      hdr.innerHTML = "<span class=\"choreo-group-title\">" + group.icon + " " + gLabel + "</span>" +
        "<span class=\"choreo-group-count\">" + group.ids.length + "</span>";
      section.appendChild(hdr);

      const grid = document.createElement("div");
      grid.className = "choreo-card-grid";

      group.ids.forEach(function (id) {
        const st = servoStateOf(id);
        const cls = torqueClassOf(id);
        const isBusy = state.busy.has(id);

        const btn = document.createElement("button");
        btn.type = "button";
        btn.disabled = !!state.globalSlackened;
        btn.className = "choreo-servo-card is-" + st + (isBusy ? " is-busy" : "") + (state.hoveredId === id ? " is-hover" : "");
        btn.setAttribute("data-choreo-id", String(id));
        btn.setAttribute("aria-disabled", state.globalSlackened ? "true" : "false");
        btn.setAttribute("aria-pressed", st === "muted" ? "true" : "false");

        const top = document.createElement("div");
        top.className = "choreo-card-top";
        const idSpan = document.createElement("span");
        idSpan.className = "choreo-card-id";
        idSpan.textContent = "#" + id;
        const torqueSpan = document.createElement("span");
        torqueSpan.className = "choreo-card-torque is-" + cls;
        torqueSpan.textContent = cls === "extra" ? t("choreo_torque_extra") : cls;
        top.appendChild(idSpan);
        top.appendChild(torqueSpan);

        const nameEl = document.createElement("div");
        nameEl.className = "choreo-card-name";
        nameEl.textContent = servoNameOf(id);

        const badge = document.createElement("div");
        badge.className = "choreo-card-state is-" + st;
        badge.textContent = statusTextOf(st) + (isBusy ? " …" : "");

        btn.appendChild(top);
        btn.appendChild(nameEl);
        btn.appendChild(badge);

        btn.addEventListener("click", function () { toggleServo(id); });
        btn.addEventListener("mouseenter", function () { setHovered(id); });
        btn.addEventListener("mouseleave", function () { setHovered(null); });

        grid.appendChild(btn);
      });

      section.appendChild(grid);
      wrap.appendChild(section);
    });
  }

  function renderChoreograph() {
    if (!document.getElementById("tab-choreograph")) return;
    applySlackenUiLock();
    renderSummary();
    buildBodySvg();
    renderCards();
  }

  window.onChoreoGlobalSlackenChanged = function (isSlackened) {
    const next = !!isSlackened;
    const prev = !!state.globalSlackened;
    if (next === prev) {
      applySlackenUiLock();
      return;
    }
    state.globalSlackened = next;
    if (next) {
      // Abort pending HTTP retries/busy spinners without clearing remembered mutes.
      state.busy.clear();
      state.clearInFlight = false;
      state.seq++;
      state.pendingDesired.clear();
      renderChoreograph();
      setStatus(slackenLockText(), "warn");
    } else {
      renderChoreograph();
      setStatus("", "");
      syncState(true);
    }
  };

  window.choreoReenableAll = clearAllRuntimeDisables;
  window.choreoRefresh = function () {
    setStatus(t("choreo_syncing"), "info");
    syncState(false).then(function (json) {
      if (json && json.globalSlackened === true) {
        setStatus(slackenLockText(), "warn");
      } else if (json && json.ok) {
        setStatus(t("choreo_synced_ok"), "ok");
      }
    });
  };
  window.refreshChoreographUi = renderChoreograph;
  window.onChoreographTabVisibilityChanged = function (visible) {
    renderChoreograph();
    if (visible) {
      syncState(true);
    }
  };

  if (document.readyState === "loading") {
    document.addEventListener("DOMContentLoaded", function () {
      renderChoreograph();
      syncState(true);
    });
  } else {
    renderChoreograph();
    syncState(true);
  }
})();
