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
  let soccerCardOpen = false;
  let soccerLedActiveSent = null;
  let soccerLedReqSeq = 0;
  let soccerState = {
    running: false,
    phase: "IDLE",
    color: "red",
    colorLabel: "Red",
    colorHex: "#EF4444",
    walkMode: "fast",
    fastStaticEffective: true,
    found: false,
    x0: 0,
    y0: 0,
    x1: 0,
    y1: 0,
    fx: -1,
    fy: -1,
    fw: 0,
    fh: 0,
    bottomY: 0,
    coverage: 0,
    pixels: 0,
    feetFound: false,
    footLeftFound: false,
    footLeftX0: 0,
    footLeftY0: 0,
    footLeftX1: 0,
    footLeftY1: 0,
    footRightFound: false,
    footRightX0: 0,
    footRightY0: 0,
    footRightX1: 0,
    footRightY1: 0,
    toeLineY: -1,
    gapCm: -1,
    kickReady: false,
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
    if (p === "SEARCHING")       return safeT("games_phase_searching", "Searching");
    if (p === "ALIGNING")        return safeT("games_phase_aligning", "Aligning");
    if (p === "CHASING")         return safeT("games_phase_chasing", "Walking to Ball");
    if (p === "BENDING_TO_FIND") return safeT("games_phase_checking_feet", "Checking Feet");
    if (p === "KICKING")         return safeT("games_phase_kicking", "Kicking!");
    if (p === "FALL_RECOVERING") return safeT("games_phase_recovering", "Recovering");
    if (p === "PAUSED")          return safeT("games_phase_paused", "Paused");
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
    if (m === "slow") return safeT("autonomy_wm_fast_short", "Fast · Static");
    if (m === "cycle") {
      return fastEffective
        ? safeT("games_wm_cycle_fast", "Cycle · Fast")
        : safeT("games_wm_cycle_slow", "Cycle · Slow");
    }
    return safeT("autonomy_wm_fast_short", "Fast · Static");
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

  function traceRoundedRect(ctx, x, y, w, h, r) {
    const rad = Math.max(0, Math.min(r, w * 0.5, h * 0.5));
    ctx.beginPath();
    ctx.moveTo(x + rad, y);
    ctx.lineTo(x + w - rad, y);
    ctx.quadraticCurveTo(x + w, y, x + w, y + rad);
    ctx.lineTo(x + w, y + h - rad);
    ctx.quadraticCurveTo(x + w, y + h, x + w - rad, y + h);
    ctx.lineTo(x + rad, y + h);
    ctx.quadraticCurveTo(x, y + h, x, y + h - rad);
    ctx.lineTo(x, y + rad);
    ctx.quadraticCurveTo(x, y, x + rad, y);
    ctx.closePath();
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

    ctx.save();
    ctx.font = "600 10px system-ui, -apple-system, sans-serif";

    const running = !!soccerState.running;
    const hasBall = running && soccerState.found && soccerState.fx >= 0 && soccerState.fy >= 0;
    const hasFeet = running && !!soccerState.feetFound;
    const hasLeftFoot = hasFeet && !!soccerState.footLeftFound && soccerState.footLeftX1 > soccerState.footLeftX0;
    const hasRightFoot = hasFeet && !!soccerState.footRightFound && soccerState.footRightX1 > soccerState.footRightX0;

    // Determine nearest white foot if both ball & feet are visible
    let nearestFootSide = "none";
    let nearestFootToeY = hasFeet && soccerState.toeLineY >= 0 ? soccerState.toeLineY : -1;
    let nearestFootCx = 0.5;
    if (hasBall && (hasLeftFoot || hasRightFoot)) {
      const lcx = (soccerState.footLeftX0 + soccerState.footLeftX1) * 0.5;
      const rcx = (soccerState.footRightX0 + soccerState.footRightX1) * 0.5;
      if (hasLeftFoot && hasRightFoot) {
        if (Math.abs(soccerState.fx - lcx) <= Math.abs(soccerState.fx - rcx)) {
          nearestFootSide = "left";
          nearestFootToeY = soccerState.footLeftY0;
          nearestFootCx = lcx;
        } else {
          nearestFootSide = "right";
          nearestFootToeY = soccerState.footRightY0;
          nearestFootCx = rcx;
        }
      } else if (hasLeftFoot) {
        nearestFootSide = "left";
        nearestFootToeY = soccerState.footLeftY0;
        nearestFootCx = lcx;
      } else {
        nearestFootSide = "right";
        nearestFootToeY = soccerState.footRightY0;
        nearestFootCx = rcx;
      }
    }
    const alignedWithFoot = nearestFootSide !== "none" && Math.abs(soccerState.fx - nearestFootCx) <= 0.16;
    const liveKickReady = !!soccerState.kickReady && alignedWithFoot;

    // Subtle center L/R tick near bottom edge (no misleading mid-frame kick line!)
    const midX = rx + rw * 0.5;
    ctx.strokeStyle = "rgba(148, 163, 184, 0.28)";
    ctx.lineWidth = 1;
    ctx.setLineDash([4, 4]);
    ctx.beginPath();
    ctx.moveTo(midX, ry + rh * 0.80);
    ctx.lineTo(midX, ry + rh - 6);
    ctx.stroke();
    ctx.setLineDash([]);

    // 1) Draw detected WHITE ROUNDED-RECTANGLE FEET & toe-line guide
    if (hasFeet && soccerState.toeLineY >= 0) {
      const toePx = ry + soccerState.toeLineY * rh;
      ctx.strokeStyle = liveKickReady ? "rgba(52, 211, 153, 0.72)" : "rgba(56, 189, 248, 0.60)";
      ctx.lineWidth = 1.25;
      ctx.setLineDash([6, 4]);
      ctx.beginPath();
      ctx.moveTo(rx + 6, toePx);
      ctx.lineTo(rx + rw - 6, toePx);
      ctx.stroke();
      ctx.setLineDash([]);

      const toeTag = "TOES";
      const ttw = ctx.measureText(toeTag).width + 10;
      ctx.fillStyle = "rgba(9, 12, 20, 0.78)";
      ctx.fillRect(rx + rw - ttw - 6, Math.max(ry + 4, toePx - 14), ttw, 13);
      ctx.fillStyle = liveKickReady ? "#6EE7B7" : "#7DD3FC";
      ctx.fillText(toeTag, rx + rw - ttw - 1, Math.max(ry + 14, toePx - 4));
    }

    function drawFootBox(x0, y0, x1, y1, label, isTarget) {
      const fx0 = rx + x0 * rw;
      const fy0 = ry + y0 * rh;
      const fw = Math.max(16, (x1 - x0) * rw);
      const fh = Math.max(14, (y1 - y0) * rh);
      const stroke = isTarget && liveKickReady
        ? "#34D399"
        : (isTarget ? "#38BDF8" : "rgba(226, 232, 240, 0.82)");
      const fill = isTarget && liveKickReady
        ? "rgba(16, 185, 129, 0.22)"
        : "rgba(56, 189, 248, 0.14)";

      traceRoundedRect(ctx, fx0, fy0, fw, fh, Math.min(10, fw * 0.25, fh * 0.25));
      ctx.fillStyle = fill;
      ctx.fill();
      ctx.strokeStyle = stroke;
      ctx.lineWidth = isTarget ? 2.2 : 1.6;
      ctx.stroke();

      const tw = ctx.measureText(label).width + 10;
      const lx = Math.max(rx + 4, Math.min(rx + rw - tw - 4, fx0 + (fw - tw) * 0.5));
      const ly = Math.max(ry + 16, fy0 - 4);
      ctx.fillStyle = "rgba(9, 12, 20, 0.82)";
      ctx.fillRect(lx, ly - 13, tw, 14);
      ctx.fillStyle = stroke;
      ctx.fillText(label, lx + 5, ly - 3);
    }

    if (hasLeftFoot) {
      drawFootBox(
        soccerState.footLeftX0, soccerState.footLeftY0,
        soccerState.footLeftX1, soccerState.footLeftY1,
        nearestFootSide === "left" ? "L FOOT · TARGET" : "L FOOT",
        nearestFootSide === "left"
      );
    }
    if (hasRightFoot) {
      drawFootBox(
        soccerState.footRightX0, soccerState.footRightY0,
        soccerState.footRightX1, soccerState.footRightY1,
        nearestFootSide === "right" ? "R FOOT · TARGET" : "R FOOT",
        nearestFootSide === "right"
      );
    }

    // 2) Draw pixel-exact BALL bounding box, tactical corner brackets, crosshair reticle & cm ruler
    if (hasBall) {
      const hasExactBox = soccerState.x1 > soccerState.x0 && soccerState.y1 > soccerState.y0;
      const bx0 = hasExactBox
        ? rx + soccerState.x0 * rw
        : rx + (soccerState.fx - (soccerState.fw || 0.12) * 0.5) * rw;
      const by0 = hasExactBox
        ? ry + soccerState.y0 * rh
        : ry + (soccerState.fy - (soccerState.fh || 0.12) * 0.5) * rh;
      const bx1 = hasExactBox
        ? rx + soccerState.x1 * rw
        : rx + (soccerState.fx + (soccerState.fw || 0.12) * 0.5) * rw;
      const by1 = hasExactBox
        ? ry + soccerState.y1 * rh
        : ry + (soccerState.fy + (soccerState.fh || 0.12) * 0.5) * rh;

      const clampedX0 = Math.max(rx + 2, bx0);
      const clampedY0 = Math.max(ry + 2, by0);
      const clampedX1 = Math.min(rx + rw - 2, Math.max(clampedX0 + 14, bx1));
      const clampedY1 = Math.min(ry + rh - 2, Math.max(clampedY0 + 14, by1));
      const bw = clampedX1 - clampedX0;
      const bh = clampedY1 - clampedY0;
      const cx = rx + soccerState.fx * rw;
      const cy = ry + soccerState.fy * rh;

      const baseAccent = soccerState.color === "black" ? "#38BDF8" : (soccerState.colorHex || "#38BDF8");
      const boxAccent = liveKickReady ? "#10B981" : baseAccent;

      // Subtle translucent lock fill + crisp fine frame
      ctx.fillStyle = liveKickReady ? "rgba(16, 185, 129, 0.14)" : "rgba(255, 255, 255, 0.06)";
      ctx.fillRect(clampedX0, clampedY0, bw, bh);
      ctx.strokeStyle = boxAccent;
      ctx.lineWidth = 1.25;
      ctx.strokeRect(clampedX0, clampedY0, bw, bh);

      // Tactical corner brackets for razor-sharp visual lock
      const corner = Math.max(6, Math.min(14, Math.min(bw, bh) * 0.34));
      ctx.strokeStyle = boxAccent;
      ctx.lineWidth = 2.8;
      ctx.shadowColor = boxAccent;
      ctx.shadowBlur = 10;
      ctx.beginPath();
      // Top-left
      ctx.moveTo(clampedX0, clampedY0 + corner);
      ctx.lineTo(clampedX0, clampedY0);
      ctx.lineTo(clampedX0 + corner, clampedY0);
      // Top-right
      ctx.moveTo(clampedX1 - corner, clampedY0);
      ctx.lineTo(clampedX1, clampedY0);
      ctx.lineTo(clampedX1, clampedY0 + corner);
      // Bottom-right
      ctx.moveTo(clampedX1, clampedY1 - corner);
      ctx.lineTo(clampedX1, clampedY1);
      ctx.lineTo(clampedX1 - corner, clampedY1);
      // Bottom-left
      ctx.moveTo(clampedX0 + corner, clampedY1);
      ctx.lineTo(clampedX0, clampedY1);
      ctx.lineTo(clampedX0, clampedY1 - corner);
      ctx.stroke();
      ctx.shadowBlur = 0;

      // Circular crosshair reticle on exact centroid (fx, fy)
      const retR = Math.max(5, Math.min(12, Math.min(bw, bh) * 0.24));
      ctx.strokeStyle = "#FFFFFF";
      ctx.lineWidth = 1.5;
      ctx.beginPath();
      ctx.arc(cx, cy, retR, 0, Math.PI * 2);
      ctx.stroke();
      ctx.beginPath();
      ctx.moveTo(cx - retR - 4, cy);
      ctx.lineTo(cx - retR + 2, cy);
      ctx.moveTo(cx + retR - 2, cy);
      ctx.lineTo(cx + retR + 4, cy);
      ctx.moveTo(cx, cy - retR - 4);
      ctx.lineTo(cx, cy - retR + 2);
      ctx.moveTo(cx, cy + retR - 2);
      ctx.lineTo(cx, cy + retR + 4);
      ctx.stroke();
      ctx.fillStyle = boxAccent;
      ctx.beginPath();
      ctx.arc(cx, cy, 2.3, 0, Math.PI * 2);
      ctx.fill();

      // Live vertical distance ruler between ball bottom & nearest white foot toe edge
      if (hasFeet && nearestFootToeY >= 0 && typeof soccerState.gapCm === "number" && soccerState.gapCm >= 0) {
        const ballBottomPx = ry + (soccerState.bottomY > 0 ? soccerState.bottomY : (clampedY1 - ry) / rh) * rh;
        const toeTargetPx = ry + nearestFootToeY * rh;
        if (toeTargetPx > ballBottomPx + 2) {
          const rulerColor = liveKickReady ? "#34D399" : "#FBBF24";
          ctx.strokeStyle = rulerColor;
          ctx.lineWidth = 2;
          ctx.beginPath();
          ctx.moveTo(cx, ballBottomPx);
          ctx.lineTo(cx, toeTargetPx);
          // End caps
          ctx.moveTo(cx - 5, ballBottomPx);
          ctx.lineTo(cx + 5, ballBottomPx);
          ctx.moveTo(cx - 5, toeTargetPx);
          ctx.lineTo(cx + 5, toeTargetPx);
          ctx.stroke();

          const cmLabel = soccerState.gapCm.toFixed(1) + " cm";
          const cmW = ctx.measureText(cmLabel).width + 10;
          const midRulerY = (ballBottomPx + toeTargetPx) * 0.5;
          const cmX = Math.min(rx + rw - cmW - 4, cx + 8);
          ctx.fillStyle = "rgba(9, 12, 20, 0.86)";
          ctx.fillRect(cmX, midRulerY - 8, cmW, 15);
          ctx.fillStyle = rulerColor;
          ctx.fillText(cmLabel, cmX + 5, midRulerY + 3);
        }
      }

      // Status pill above ball box
      const colorTag = (soccerState.colorLabel || soccerState.color || "BALL").toUpperCase();
      let statusSuffix = "WALK TO BALL";
      let badgeColor = "#F8FAFC";
      if (hasFeet && typeof soccerState.gapCm === "number" && soccerState.gapCm >= 0) {
        if (liveKickReady) {
          statusSuffix = soccerState.gapCm.toFixed(1) + " cm · KICK READY!";
          badgeColor = "#6EE7B7";
        } else {
          statusSuffix = soccerState.gapCm.toFixed(1) + " cm · WALK CLOSER";
          badgeColor = "#FCD34D";
        }
      } else if (String(soccerState.phase || "").toUpperCase() === "BENDING_TO_FIND") {
        statusSuffix = "CHECKING FEET";
        badgeColor = "#7DD3FC";
      }
      const tag = colorTag + " · " + statusSuffix;
      const tw = ctx.measureText(tag).width + 12;
      const lx = Math.max(rx + 4, Math.min(rx + rw - tw - 4, clampedX0));
      const ly = clampedY0 > ry + 22 ? clampedY0 - 5 : Math.min(ry + rh - 4, clampedY1 + 18);
      ctx.fillStyle = "rgba(9, 12, 20, 0.86)";
      ctx.fillRect(lx, ly - 15, tw, 17);
      ctx.strokeStyle = liveKickReady ? "#10B981" : boxAccent;
      ctx.lineWidth = 1;
      ctx.strokeRect(lx, ly - 15, tw, 17);
      ctx.fillStyle = badgeColor;
      ctx.fillText(tag, lx + 6, ly - 3);
    }
    ctx.restore();
  }

  function renderSoccerUi() {
    const playBtn = el("soccerPlayBtn");
    const stopBtn = el("soccerStopBtn");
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
    if (statPhase) statPhase.textContent = pText;
    if (statKicks) statKicks.textContent = String(soccerState.kickCount || 0);
    if (statLeg) statLeg.textContent = legLabel(soccerState.lastKickLeg);
    if (statBall) {
      if (!running) {
        statBall.textContent = "—";
      } else if (soccerState.found) {
        if (soccerState.feetFound && typeof soccerState.gapCm === "number" && soccerState.gapCm >= 0) {
          statBall.textContent = soccerState.gapCm.toFixed(1) + " cm"
            + (soccerState.kickReady
              ? (" · " + safeT("games_kick_ready", "Kick Ready"))
              : (" · " + safeT("games_walk_closer", "Walk Closer")));
        } else {
          statBall.textContent = safeT("games_ball_locked", "Locked")
            + " (" + Math.round((soccerState.coverage || 0) * 100) + "%)";
        }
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
    if (!res || !res.ok) return false;
    soccerState = Object.assign({}, soccerState, res);
    renderSoccerUi();
    return true;
  }

  function scheduleNextPoll() {
    if (pollTimer) {
      clearTimeout(pollTimer);
      pollTimer = null;
    }
    if (!gamesTabVisible && !soccerState.running) return;
    const delay = soccerState.running ? 100 : 1800;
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
    let m = String(mode || "fast").toLowerCase();
    // Safe Walk ("slow") is disabled / under construction
    if (m === "slow") m = "fast";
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
    const eventText = el("soccerLiveEvent");
    if (playBtn) playBtn.disabled = true;
    const params = {
      color: soccerState.color || "red",
      walkMode: soccerState.walkMode || "fast",
    };
    const startFn = (typeof Alpha2Api !== "undefined" && typeof Alpha2Api.gamesSoccerStart === "function")
      ? function () { return Alpha2Api.gamesSoccerStart(params); }
      : (typeof api === "function" ? function () { return api("games/soccer/start", params); } : null);
    if (!startFn) {
      if (eventText) eventText.textContent = "Soccer API unavailable.";
      renderSoccerUi();
      return;
    }
    startFn().then(function (res) {
      if (!applyStatusResponse(res)) {
        const msg = (res && res.error) ? String(res.error) : "Could not start Soccer — check robot connection.";
        soccerState.running = false;
        soccerState.lastEvent = msg;
        renderSoccerUi();
        if (eventText) eventText.textContent = msg;
        refreshSoccerStatus();
      } else if (gamesTabVisible && !feedConnected) {
        connectGamesLiveFeed();
      }
      scheduleNextPoll();
    }).catch(function (err) {
      const msg = (err && err.message) ? String(err.message) : "Could not start Soccer.";
      soccerState.lastEvent = msg;
      renderSoccerUi();
      if (eventText) eventText.textContent = msg;
      refreshSoccerStatus().finally(scheduleNextPoll);
    });
  };

  window.gamesSoccerStop = function () {
    const stopBtn = el("soccerStopBtn");
    const eventText = el("soccerLiveEvent");
    if (stopBtn) stopBtn.disabled = true;
    const stopFn = (typeof Alpha2Api !== "undefined" && typeof Alpha2Api.gamesSoccerStop === "function")
      ? function () { return Alpha2Api.gamesSoccerStop(); }
      : (typeof api === "function" ? function () { return api("games/soccer/stop"); } : null);
    if (!stopFn) {
      renderSoccerUi();
      return;
    }
    stopFn().then(function (res) {
      if (!applyStatusResponse(res)) {
        const msg = (res && res.error) ? String(res.error) : "Could not stop Soccer.";
        renderSoccerUi();
        if (eventText) eventText.textContent = msg;
        refreshSoccerStatus();
      }
      scheduleNextPoll();
    }).catch(function () {
      renderSoccerUi();
      refreshSoccerStatus().finally(scheduleNextPoll);
    });
  };

  function isSoccerCardActive() {
    const card = el("soccerGameCard");
    return !!(gamesTabVisible && (card ? card.open : soccerCardOpen));
  }

  function syncSoccerLed(forceOff, forceSend) {
    const shouldBeOn = !forceOff && isSoccerCardActive();
    if (!forceSend && shouldBeOn === soccerLedActiveSent) return;
    const seq = ++soccerLedReqSeq;
    const ledFn = (typeof Alpha2Api !== "undefined" && typeof Alpha2Api.gamesSoccerLed === "function")
      ? function () { return Alpha2Api.gamesSoccerLed({ enabled: shouldBeOn ? "true" : "false" }); }
      : (typeof api === "function" ? function () { return api("games/soccer/led", { enabled: shouldBeOn ? "true" : "false" }); } : null);
    if (!ledFn) {
      soccerLedActiveSent = null;
      return;
    }
    ledFn().then(function (res) {
      if (seq !== soccerLedReqSeq) return;
      if (res && res.ok && !!res.enabled === shouldBeOn) {
        soccerLedActiveSent = shouldBeOn;
      } else {
        soccerLedActiveSent = null;
      }
    }).catch(function () {
      if (seq === soccerLedReqSeq) soccerLedActiveSent = null;
    });
  }

  window.isGamesSoccerRunning = function () {
    return !!soccerState.running;
  };

  window.onSoccerCardToggled = function (open) {
    soccerCardOpen = !!open;
    if (soccerCardOpen) {
      // Collapse Chess card so Soccer's white/off checkerboard cleanly owns the head LEDs.
      const chessCard = el("chessArenaCard");
      if (chessCard && chessCard.open) {
        chessCard.open = false;
      }
      syncSoccerLed(false, true);
    } else {
      syncSoccerLed(true, true);
    }
  };

  window.onGamesTabVisibilityChanged = function (visible) {
    gamesTabVisible = !!visible;
    const sc = el("soccerGameCard");
    soccerCardOpen = !!(sc && sc.open);
    if (gamesTabVisible) {
      soccerLedActiveSent = null;
      syncSoccerLed(false, true);
    } else {
      syncSoccerLed(true, false);
    }
    try {
      if (typeof chessOnGamesVisibilityChanged === "function") {
        chessOnGamesVisibilityChanged(gamesTabVisible);
      }
    } catch (e) {}
    if (gamesTabVisible) {
      ensureCameraAndStream();
      refreshSoccerStatus().finally(scheduleNextPoll);
    } else {
      disconnectGamesLiveFeed();
      if (!soccerState.running && cameraStartedByGames && typeof Alpha2Api !== "undefined" && typeof Alpha2Api.cameraStop === "function") {
        cameraStartedByGames = false;
      }
      scheduleNextPoll();
    }
  };

  window.gamesApplyUiLanguage = function () {
    renderSoccerUi();
  };

  window.addEventListener("resize", function () {
    if (gamesTabVisible) drawSoccerOverlay();
  });

  function initGamesTab() {
    const sc = el("soccerGameCard");
    soccerCardOpen = !!(sc && sc.open);
    if (sc) {
      const sum = sc.querySelector("summary");
      if (sum) {
        sum.addEventListener("click", function () {
          setTimeout(function () {
            const nowOpen = !!sc.open;
            if (nowOpen !== soccerCardOpen) {
              window.onSoccerCardToggled(nowOpen);
            }
          }, 0);
        });
      }
    }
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
