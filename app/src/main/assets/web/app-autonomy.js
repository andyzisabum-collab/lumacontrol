// Open Alpha2 — Autonomous Cortex & AI Vision UI (app-autonomy.js)
// Coordinates Thinking Mode, Follow Human, 30s Face Recognition -> AI,
// Photo-to-AI routing, and Boot AI+Mic telemetry.

(function () {
  let autonomyState = null;
  let autonomyPollTimer = null;

  function el(id) {
    return document.getElementById(id);
  }

  function isEn() {
    return typeof uiLang !== "undefined" && uiLang === "en";
  }

  function formatRelSec(ms) {
    if (!ms || ms <= 0) return isEn() ? "Ready" : "就緒";
    const s = Math.ceil(ms / 1000);
    return isEn() ? (s + "s") : (s + " 秒");
  }

  function setSwitchUi(id, checked) {
    const sw = el(id);
    if (!sw) return;
    sw.checked = !!checked;
    const card = sw.closest(".autonomy-switch-card");
    if (card) card.classList.toggle("is-on", !!checked);
  }

  function phaseLabel(phase) {
    const p = phase || "IDLE";
    if (!isEn()) {
      if (p === "WALKING" || p === "EXPLORING") return "自主探索行走中";
      if (p === "AVOIDING_WALL") return "聲納避障轉向";
      if (p === "INSPECTING_ITEM") return "細看環境物品並分析";
      return "待命";
    }
    return p.replace(/_/g, " ");
  }

  function renderAutonomyState(s) {
    if (!s || typeof s !== "object") return;
    autonomyState = s;

    setSwitchUi("autonomyThinkingToggle", !!s.thinkingMode);
    setSwitchUi("autonomyFollowToggle", !!s.followHuman);
    setSwitchUi("autonomyFaceRecogToggle", !!s.faceRecognition);
    setSwitchUi("autonomyPhotoAiToggle", s.autoPhotoAi !== false);
    setSwitchUi("autonomyAiMicToggle", !!(s.aiConnected || s.aiAutoMode));

    const orb = el("autonomyOrb");
    if (orb) {
      orb.classList.toggle("thinking", !!s.thinkingMode);
      orb.classList.toggle("following", !s.thinkingMode && !!s.followHuman);
    }

    const phaseBadge = el("autonomyPhaseBadge");
    if (phaseBadge) {
      phaseBadge.textContent = phaseLabel(s.thinkingPhase);
      phaseBadge.className = "telemetry-pill " + (s.thinkingMode
        ? (s.thinkingPhase === "AVOIDING_WALL" ? "pill-warn" : "pill-cyan")
        : (s.followHuman ? "pill-violet" : "pill-muted"));
    }

    const aiBadge = el("autonomyAiBadge");
    if (aiBadge) {
      if (s.aiConnected) {
        aiBadge.textContent = isEn() ? "AI: ONLINE" : "AI: 已連線";
        aiBadge.className = "telemetry-pill pill-emerald";
      } else if (s.aiPairingCode) {
        aiBadge.textContent = (isEn() ? "PAIR CODE: " : "配對碼: ") + s.aiPairingCode;
        aiBadge.className = "telemetry-pill pill-warn";
      } else {
        aiBadge.textContent = isEn() ? "AI: STANDBY / CONNECTING" : "AI: 待命／連線中";
        aiBadge.className = "telemetry-pill pill-muted";
      }
    }

    const micBadge = el("autonomyMicBadge");
    if (micBadge) {
      micBadge.textContent = s.aiMicActive
        ? (isEn() ? "MIC: LIVE" : "麥克風: 開啟")
        : (s.aiAutoMode ? (isEn() ? "MIC: ARMED" : "麥克風: 常駐待機") : (isEn() ? "MIC: OFF" : "麥克風: 關閉"));
      micBadge.className = "telemetry-pill " + (s.aiMicActive ? "pill-cyan" : (s.aiAutoMode ? "pill-emerald" : "pill-muted"));
    }

    const sonarBadge = el("autonomySonarBadge");
    if (sonarBadge) {
      const cm = typeof s.sonarCm === "number" ? s.sonarCm : -1;
      const th = typeof s.sonarThresholdCm === "number" ? s.sonarThresholdCm : 45;
      sonarBadge.textContent = cm >= 0
        ? ((isEn() ? "SONAR: " : "聲納: ") + cm + " cm")
        : (isEn() ? "SONAR: CLEAR" : "聲納: 暢通");
      sonarBadge.className = "telemetry-pill " + (cm >= 0 && cm <= th ? "pill-rose" : "pill-muted");
    }

    const pairBanner = el("autonomyPairingBanner");
    const pairCodeOut = el("autonomyPairingCodeOut");
    if (pairBanner && pairCodeOut) {
      if (!s.aiConnected && s.aiPairingCode) {
        pairBanner.style.display = "flex";
        pairCodeOut.textContent = s.aiPairingCode;
      } else {
        pairBanner.style.display = "none";
      }
    }

    const thoughtText = el("autonomyThoughtText");
    if (thoughtText) {
      thoughtText.textContent = s.lastThought || (isEn() ? "Autonomous cortex ready." : "自主神經系統已就緒。");
    }
    const avoidCount = el("autonomyAvoidTurns");
    if (avoidCount) {
      avoidCount.textContent = String(s.avoidanceTurns || 0);
    }

    const faceCountBadge = el("autonomyFaceCountBadge");
    if (faceCountBadge) {
      const n = s.detectedFaces || 0;
      faceCountBadge.textContent = (isEn() ? "Faces: " : "人臉: ") + n;
      faceCountBadge.className = "telemetry-pill " + (n > 0 ? "pill-emerald" : "pill-muted");
    }
    const faceScans = el("autonomyFaceScans");
    if (faceScans) faceScans.textContent = String(s.faceScansSent || 0);

    const intervalMs = s.faceIntervalMs || 30000;
    const nextMs = s.nextFaceScanInMs || 0;
    const faceCountdown = el("autonomyFaceCountdown");
    const faceBar = el("autonomyFaceProgressFill");
    if (faceCountdown) {
      if (!s.faceRecognition) {
        faceCountdown.textContent = isEn() ? "Paused" : "已暫停";
      } else if (nextMs > 0) {
        faceCountdown.textContent = (isEn() ? "Next 30s AI check in " : "下次 30 秒 AI 辨識倒數：") + formatRelSec(nextMs);
      } else {
        faceCountdown.textContent = isEn() ? "Armed — waiting for face" : "已就緒 — 偵測到人臉即拍攝";
      }
    }
    if (faceBar) {
      const pct = !s.faceRecognition ? 0 : (nextMs > 0 ? Math.max(0, Math.min(100, ((intervalMs - nextMs) / intervalMs) * 100)) : 100);
      faceBar.style.width = pct.toFixed(1) + "%";
    }

    const faceIdentity = el("autonomyFaceIdentity");
    if (faceIdentity) {
      faceIdentity.textContent = s.lastFaceIdentity || (isEn() ? "Watching for faces..." : "等待偵測人臉…");
    }
    const faceThumb = el("autonomyFaceThumb");
    const faceEmpty = el("autonomyFaceThumbEmpty");
    if (faceThumb && faceEmpty) {
      if (s.lastFaceThumbB64) {
        faceThumb.src = "data:image/jpeg;base64," + s.lastFaceThumbB64;
        faceThumb.style.display = "block";
        faceEmpty.style.display = "none";
      } else {
        faceThumb.style.display = "none";
        faceEmpty.style.display = "flex";
      }
    }

    const visionCount = el("autonomyVisionCount");
    if (visionCount) visionCount.textContent = String(s.totalAiPhotos || 0);

    const visionSource = el("autonomyVisionSource");
    if (visionSource) {
      visionSource.textContent = s.lastAiSource ? s.lastAiSource : (isEn() ? "standby" : "待命");
    }
    const visionText = el("autonomyVisionText");
    if (visionText) {
      if (s.lastAiError) {
        visionText.textContent = s.lastAiError;
        visionText.classList.add("is-warn");
      } else if (s.lastAiText) {
        visionText.textContent = s.lastAiText;
        visionText.classList.remove("is-warn");
      } else {
        visionText.textContent = isEn()
          ? "Every captured photo (Thinking Mode, Face ID, or Camera tab) is forwarded to AI here."
          : "所有拍攝相片（思維模式、人臉識別或相機拍照）都會即時送交 AI 分析並顯示於此。";
        visionText.classList.remove("is-warn");
      }
    }
    const visionThumb = el("autonomyVisionThumb");
    const visionEmpty = el("autonomyVisionThumbEmpty");
    if (visionThumb && visionEmpty) {
      if (s.lastAiThumbB64) {
        visionThumb.src = "data:image/jpeg;base64," + s.lastAiThumbB64;
        visionThumb.style.display = "block";
        visionEmpty.style.display = "none";
      } else {
        visionThumb.style.display = "none";
        visionEmpty.style.display = "flex";
      }
    }
  }

  function refreshAutonomyStatus() {
    if (typeof Alpha2Api === "undefined" || !Alpha2Api.autonomyStatus) return;
    Alpha2Api.autonomyStatus().then(function (res) {
      if (res && res.ok) renderAutonomyState(res);
    }).catch(function () {});
  }

  window.autonomyToggleThinking = function (enabled) {
    Alpha2Api.autonomyThinkingSet({ enabled: String(!!enabled) }).then(function (res) {
      if (res && res.ok) renderAutonomyState(res);
    });
  };

  window.autonomyToggleFollow = function (enabled) {
    Alpha2Api.autonomyFollowSet({ enabled: String(!!enabled) }).then(function (res) {
      if (res && res.ok) renderAutonomyState(res);
    }).catch(function () {
      refreshAutonomyStatus();
    });
  };

  window.autonomyToggleFaceRecog = function (enabled) {
    Alpha2Api.autonomyFaceRecogSet({ enabled: String(!!enabled) }).then(function (res) {
      if (res && res.ok) renderAutonomyState(res);
    });
  };

  window.autonomyTogglePhotoAi = function (enabled) {
    Alpha2Api.autonomyPhotoAiSet({ enabled: String(!!enabled) }).then(function (res) {
      if (res && res.ok) renderAutonomyState(res);
    });
  };

  window.autonomyToggleAiBootMic = function (enabled) {
    const p = enabled
      ? Alpha2Api.xiaozhiAutoMode({ enabled: "true" })
      : Alpha2Api.xiaozhiDisconnect();
    p.then(function () {
      setTimeout(refreshAutonomyStatus, 300);
      if (typeof xiaozhiRefreshStatus === "function") xiaozhiRefreshStatus();
    });
  };

  window.autonomyAnalyzeNow = function (mode) {
    Alpha2Api.autonomyAnalyzeNow({ mode: mode || "general" }).then(function () {
      setTimeout(refreshAutonomyStatus, 500);
    });
  };

  window.autonomyHandleEvent = function (type, data) {
    if (!data) return;
    if (type === "autonomy_update") {
      renderAutonomyState(data);
    } else if (type === "ai_vision" || type === "face_recognition" || type === "xiaozhi_state" || type === "xiaozhi_mic_state") {
      refreshAutonomyStatus();
    }
  };

  window.autonomyApplyUiLanguage = function () {
    if (autonomyState) renderAutonomyState(autonomyState);
  };

  window.autonomyInit = function () {
    refreshAutonomyStatus();
    if (!autonomyPollTimer) {
      autonomyPollTimer = setInterval(function () {
        if (!document.hidden) refreshAutonomyStatus();
      }, 1500);
    }
  };
})();
