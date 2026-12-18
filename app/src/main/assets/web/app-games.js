// Luma Control — Games Tab (Autonomous Soccer + Coming Soon PvP Soccer / Boxing / Chess)
// All soccer color detection, downward head lock, responsive turning, isolated Slow/Fast/Cycle
// walking, and left/right leg kicking run natively on Android inside SoccerCenter.java.
// This script drives the Games tab controls, live robot MJPEG feed + ball-tracking overlay,
// and status polling.

(function () {
  "use strict";

  const BALL_COLORS = [
    { id: "red",    hex: "#EF4444" },
    { id: "yellow", hex: "#FACC15" },
    { id: "blue",   hex: "#3B82F6" },
    { id: "green",  hex: "#22C55E" },
    { id: "pink",   hex: "#EC4899" },
    { id: "orange", hex: "#F97316" },
    { id: "black",  hex: "#18181B" },
  ];

  let gamesTabVisible = false;
  let soccerState = {
    running: false,
    phase: "IDLE",
    color: "red",
    colorLabel: "Red",
    colorHex: "#EF4444",
    walkMode: "fast",
    fastStaticEffective: true,
    found: false,
    fx: -1,
    fy: -1,
    fw: 0,
    fh: 0,
    coverage: 0,
    kickCount: 0,
    lastKickLeg: "none",
    lastEvent: "",
  };

  let pollTimer = null;
  let feedRetryTimer = null;
  let feedConnected = false;
  let cameraStartedByGames = false;

  function el(id) {
    return document.getElementById(id);
  }

  function safeT(key, fallback) {
    try {
      if (typeof t === "function") {
        const v = t(key);
        if (v && v !== key) return v;
      }
    } catch (ign) {}
    return fallback;
  }

  function phaseLabel(phase) {
    const p = String(phase || "IDLE").toUpperCase();
    if (p === "SEARCHING") return safeT("games_phase_searching", "Searching");
    if (p === "ALIGNING")  return safeT("games_phase_aligning", "Aligning");
    if (p === "CHASING")   return safeT("games_phase_chasing", "Chasing");
    if (p === "KICKING")   return safeT("games_phase_kicking", "Kicking!");
    if (p === "PAUSED")    return safeT("games_phase_paused", "Paused");
    return safeT("games_phase_idle", "Idle");
  }

  function legLabel(leg) {
    const l = String(leg || "none").toLowerCase();
    if (l === "left")  return safeT("games_leg_left", "Left Leg");
    if (l === "right") return safeT("games_leg_right", "Right Leg");
    return safeT("games_leg_none", "—");
  }

  function walkModeReadout(mode, fastEffective) {
    const m = String(mode || "fast").toLowerCase();
    if (m === "slow") return "Slow · Accel";
    if (m === "cycle") return fastEffective ? "Cycle · Fast" : "Cycle · Slow";
    return "Fast · Static";
  }

  function buildCameraStreamUrl() {
    let url = "/stream/camera?t=" + Date.now();
    try {
      if (typeof panelTokenGet === "function") {
        const pt = panelTokenGet();
        if (pt) url += "&panel_token=" + encodeURIComponent(pt);
      }
    } catch (ign) {}
    return url;
  }

  function connectGamesLiveFeed() {
    const img = el("soccerLiveFeed");
    const empty = el("soccerFeedEmpty");
    if (!img) return;
    if (feedRetryTimer) {
      clearTimeout(feedRetryTimer);
      feedRetryTimer = null;
    }

    img.oncontextmenu = function () { return false; };
    img.draggable = false;
    img.onload = function () {
      feedConnected = true;
      img.style.display = "block";
      if (empty) empty.style.display = "none";
      drawSoccerOverlay();
    };
    img.onerror = function () {
      feedConnected = false;
      if (!gamesTabVisible) return;
      if (empty) empty.style.display = "flex";
      feedRetryTimer = setTimeout(function () {
        if (gamesTabVisible) ensureCameraAndStream();
      }, 2200);
    };
    img.src = buildCameraStreamUrl();
  }

  function ensureCameraAndStream() {
    if (!gamesTabVisible) return;
    // Start robot camera if not already running so the live view appears immediately on Games tab.
    if (typeof Alpha2Api !== "undefined" && typeof Alpha2Api.cameraStart === "function") {
      Alpha2Api.cameraStart().then(function () {
        cameraStartedByGames = true;
        if (gamesTabVisible) connectGamesLiveFeed();
      }).catch(function () {
        if (gamesTabVisible) connectGamesLiveFeed();
      });
    } else {
      connectGamesLiveFeed();
    }
  }

  function disconnectGamesLiveFeed() {
    if (feedRetryTimer) {
      clearTimeout(feedRetryTimer);
      feedRetryTimer = null;
    }
    feedConnected = false;
    const img = el("soccerLiveFeed");
    if (img) {
      img.onload = null;
      img.onerror = null;
      img.removeAttribute("src");
      img.style.display = "none";
    }
    const empty = el("soccerFeedEmpty");
    if (empty) empty.style.display = "flex";
    clearSoccerOverlay();
  }

  function clearSoccerOverlay() {
    const canvas = el("soccerOverlayCanvas");
    if (!canvas) return;
    const ctx = canvas.getContext("2d");
    if (ctx) ctx.clearRect(0, 0, canvas.width, canvas.height);
  }

  function drawSoccerOverlay() {
    const canvas = el("soccerOverlayCanvas");
    const shell = el("soccerFeedShell");
    const img = el("soccerLiveFeed");
    if (!canvas || !shell) return;

    const w = shell.clientWidth || 0;
    const h = shell.clientHeight || 0;
    if (w < 10 || h < 10) return;

    const dpr = Math.min(window.devicePixelRatio || 1, 2);
    const cw = Math.round(w * dpr);
    const ch = Math.round(h * dpr);
    if (canvas.width !== cw || canvas.height !== ch) {
      canvas.width = cw;
      canvas.height = ch;
    }
    const ctx = canvas.getContext("2d");
    if (!ctx) return;
    ctx.setTransform(dpr, 0, 0, dpr, 0, 0);
    ctx.clearRect(0, 0, w, h);

    // Compute exact rendered image rect inside object-fit:contain shell
    let rx = 0, ry = 0, rw = w, rh = h;
    if (img && img.naturalWidth > 0 && img.naturalHeight > 0) {
      const imgAspect = img.naturalWidth / img.naturalHeight;
      const boxAspect = w / h;
      if (imgAspect > boxAspect) {
        rw = w;
        rh = w / imgAspect;
        rx = 0;
        ry = (h - rh) * 0.5;
      } else {
        rh = h;
        rw = h * imgAspect;
        rx = (w - rw) * 0.5;
        ry = 0;
      }
    }

    // Draw subtle kick-zone threshold guide (y = 0.62 matches SoccerBallLogic.KICK_TRIGGER_FY)
    const kickY = ry + rh * 0.62;
    ctx.save();
    ctx.strokeStyle = "rgba(148, 163, 184, 0.34)";
    ctx.lineWidth = 1;
    ctx.setLineDash([5, 5]);
    ctx.beginPath();
    ctx.moveTo(rx + 8, kickY);
    ctx.lineTo(rx + rw - 8, kickY);
    ctx.stroke();

    // Subtle center L/R divider in kick zone
    const midX = rx + rw * 0.5;
    ctx.beginPath();
    ctx.moveTo(midX, kickY);
    ctx.lineTo(midX, ry + rh - 6);
    ctx.stroke();
    ctx.setLineDash([]);

    ctx.font = "600 10px system-ui, -apple-system, sans-serif";
    ctx.fillStyle = "rgba(226, 232, 240, 0.55)";
    ctx.fillText("L KICK", rx + 12, ry + rh - 10);
    ctx.textAlign = "right";
    ctx.fillText("R KICK", rx + rw - 12, ry + rh - 10);
    ctx.textAlign = "left";

    // Draw detected ball bounding box & reticle if ball is locked
    if (soccerState.running && soccerState.found && soccerState.fx >= 0 && soccerState.fy >= 0) {
      const cx = rx + soccerState.fx * rw;
      const cy = ry + soccerState.fy * rh;
      const bw = Math.max(22, (soccerState.fw || 0.14) * rw);
      const bh = Math.max(22, (soccerState.fh || 0.14) * rh);
      const bx = Math.max(rx + 2, cx - bw * 0.5);
      const by = Math.max(ry + 2, cy - bh * 0.5);

      const accent = soccerState.color === "black" ? "#38BDF8" : (soccerState.colorHex || "#38BDF8");

      // Outer glow box
      ctx.strokeStyle = accent;
      ctx.lineWidth = 2.5;
      ctx.shadowColor = accent;
      ctx.shadowBlur = 12;
      ctx.strokeRect(bx, by, Math.min(bw, rx + rw - bx - 2), Math.min(bh, ry + rh - by - 2));
      ctx.shadowBlur = 0;

      // Center target dot
      ctx.fillStyle = "#FFFFFF";
      ctx.beginPath();
      ctx.arc(cx, cy, 3.5, 0, Math.PI * 2);
      ctx.fill();

      // Label pill above box
      const tag = (soccerState.colorLabel || soccerState.color || "Ball").toUpperCase()
        + " " + Math.round((soccerState.coverage || 0) * 100) + "%";
      const tw = ctx.measureText(tag).width + 12;
      const ly = Math.max(ry + 18, by - 6);
      ctx.fillStyle = "rgba(9, 12, 20, 0.82)";
      ctx.fillRect(bx, ly - 15, tw, 17);
      ctx.fillStyle = "#F8FAFC";
      ctx.fillText(tag, bx + 6, ly - 3);
    }
    ctx.restore();
  }

  function renderSoccerUi() {
    const playBtn = el("soccerPlayBtn");
    const stopBtn = el("soccerStopBtn");
    const badge = el("soccerPhaseBadge");
    const eventText = el("soccerLiveEvent");
    const statPhase = el("soccerStatPhase");
    const statKicks = el("soccerStatKicks");
    const statLeg = el("soccerStatLeg");
    const statBall = el("soccerStatBall");
    const walkReadout = el("soccerWalkModeReadout");
    const card = el("soccerGameCard");

    const running = !!soccerState.running;
    if (card) card.classList.toggle("is-running", running);

    if (playBtn) {
      playBtn.disabled = running;
      playBtn.classList.toggle("is-active", running);
    }
    if (stopBtn) {
      stopBtn.disabled = !running;
    }

    const pText = phaseLabel(soccerState.phase);
    if (badge) {
      badge.textContent = pText;
      badge.setAttribute("data-phase", String(soccerState.phase || "IDLE").toLowerCase());
    }
    if (statPhase) statPhase.textContent = pText;
    if (statKicks) statKicks.textContent = String(soccerState.kickCount || 0);
    if (statLeg) statLeg.textContent = legLabel(soccerState.lastKickLeg);
    if (statBall) {
      if (!running) {
        statBall.textContent = "—";
      } else if (soccerState.found) {
        statBall.textContent = safeT("games_ball_locked", "Locked")
          + " (" + Math.round((soccerState.coverage || 0) * 100) + "%)";
      } else {
        statBall.textContent = safeT("games_ball_scanning", "Scanning");
      }
    }

    if (eventText) {
      eventText.textContent = soccerState.lastEvent || (running ? pText : safeT("games_soccer_sub", ""));
    }

    if (walkReadout) {
      walkReadout.textContent = walkModeReadout(soccerState.walkMode, soccerState.fastStaticEffective);
    }

    // Highlight active ball color chip
    const curColor = String(soccerState.color || "red").toLowerCase();
    document.querySelectorAll("[data-soccer-color]").forEach(function (btn) {
      const active = btn.getAttribute("data-soccer-color") === curColor;
      btn.classList.toggle("is-selected", active);
      btn.setAttribute("aria-pressed", active ? "true" : "false");
    });

    // Highlight active soccer walk mode pill
    const curWalk = String(soccerState.walkMode || "fast").toLowerCase();
    document.querySelectorAll("[data-soccer-walk-mode]").forEach(function (btn) {
      const active = btn.getAttribute("data-soccer-walk-mode") === curWalk;
      btn.classList.toggle("is-active", active);
      btn.setAttribute("aria-pressed", active ? "true" : "false");
    });

    drawSoccerOverlay();
  }

  function applyStatusResponse(res) {
    if (!res || !res.ok) return;
    soccerState = Object.assign({}, soccerState, res);
    renderSoccerUi();
  }

  function scheduleNextPoll() {
    if (pollTimer) {
      clearTimeout(pollTimer);
      pollTimer = null;
    }
    if (!gamesTabVisible && !soccerState.running) return;
    const delay = soccerState.running ? 320 : 1800;
    pollTimer = setTimeout(function () {
      refreshSoccerStatus().finally(scheduleNextPoll);
    }, delay);
  }

  function refreshSoccerStatus() {
    if (typeof Alpha2Api === "undefined" || typeof Alpha2Api.gamesSoccerStatus !== "function") {
      return Promise.resolve();
    }
    return Alpha2Api.gamesSoccerStatus().then(function (res) {
      applyStatusResponse(res);
    }).catch(function () {});
  }

  window.gamesSoccerSelectColor = function (colorId) {
    const id = String(colorId || "red").toLowerCase();
    const meta = BALL_COLORS.find(function (c) { return c.id === id; }) || BALL_COLORS[0];
    soccerState.color = meta.id;
    soccerState.colorHex = meta.hex;
    renderSoccerUi();

    if (typeof Alpha2Api !== "undefined" && typeof Alpha2Api.gamesSoccerConfig === "function") {
      Alpha2Api.gamesSoccerConfig({ color: meta.id }).then(function (res) {
        applyStatusResponse(res);
      }).catch(function () {});
    }
  };

  window.gamesSoccerSetWalkMode = function (mode) {
    const m = String(mode || "fast").toLowerCase();
    soccerState.walkMode = m;
    soccerState.fastStaticEffective = (m !== "slow");
    renderSoccerUi();

    if (typeof Alpha2Api !== "undefined" && typeof Alpha2Api.gamesSoccerConfig === "function") {
      Alpha2Api.gamesSoccerConfig({ walkMode: m }).then(function (res) {
        applyStatusResponse(res);
      }).catch(function () {});
    }
  };

  window.gamesSoccerPlay = function () {
    const playBtn = el("soccerPlayBtn");
    if (playBtn) playBtn.disabled = true;
    const params = {
      color: soccerState.color || "red",
      walkMode: soccerState.walkMode || "fast",
    };
    Alpha2Api.gamesSoccerStart(params).then(function (res) {
      applyStatusResponse(res);
      if (gamesTabVisible && !feedConnected) {
        connectGamesLiveFeed();
      }
      scheduleNextPoll();
    }).catch(function () {
      refreshSoccerStatus();
    });
  };

  window.gamesSoccerStop = function () {
    const stopBtn = el("soccerStopBtn");
    if (stopBtn) stopBtn.disabled = true;
    Alpha2Api.gamesSoccerStop().then(function (res) {
      applyStatusResponse(res);
      scheduleNextPoll();
    }).catch(function () {
      refreshSoccerStatus();
    });
  };

  window.onGamesTabVisibilityChanged = function (visible) {
    gamesTabVisible = !!visible;
    if (gamesTabVisible) {
      ensureCameraAndStream();
      refreshSoccerStatus().finally(scheduleNextPoll);
    } else {
      disconnectGamesLiveFeed();
      if (!soccerState.running && cameraStartedByGames && typeof Alpha2Api !== "undefined" && typeof Alpha2Api.cameraStop === "function") {
        // Leave camera running only if Camera tab took over; otherwise do not disrupt active camera tab.
        cameraStartedByGames = false;
      }
      scheduleNextPoll();
    }
  };

  window.addEventListener("resize", function () {
    if (gamesTabVisible) drawSoccerOverlay();
  });

  function initGamesTab() {
    renderSoccerUi();
    // Sync initial server state (color, walkMode, whether soccer is already running)
    refreshSoccerStatus();
  }

  if (document.readyState === "loading") {
    document.addEventListener("DOMContentLoaded", initGamesTab);
  } else {
    initGamesTab();
  }
})();
