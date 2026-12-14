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
      if (p === "AWAKENING") return "喚醒掃描環境";
      if (p === "WALKING" || p === "EXPLORING") return "自主探索行走中";
      if (p === "BACKING_UP") return "近距倒退騰空間";
      if (p === "AVOIDING_WALL") return "聲納／視覺避牆轉向";
      if (p === "LOOKING_UP") return "看到雙腿·抬頭看臉 ↑";
      if (p === "INSPECTING_ITEM") return "多角度細看並交 AI";
      if (p === "GREETING_HUMAN") return "發現人類·通知小智問候";
      if (p === "REFLECTING") return "語音反思與記憶";
      if (p === "FOLLOWING") return "跟隨人類中";
      return "待命";
    }
    if (p === "LOOKING_UP") return "LOOKING UP ↑";
    return p.replace(/_/g, " ");
  }

  function sceneLabel(s) {
    const sc = (s.detectedScene || "clear").toLowerCase();
    const who = s.lastRecognizedPersonName || "";
    if (sc === "person") {
      if (who) return (isEn() ? "SEES: " : "看見: ") + who;
      return isEn() ? "SEES: PERSON" : "看見: 人類";
    }
    if (sc === "legs" || s.legsDetected) {
      return isEn() ? "SEES: LEGS → LOOK UP ↑" : "看見: 雙腿 → 抬頭 ↑";
    }
    if (sc === "wall" || s.wallDetected) {
      return isEn() ? "SEES: WALL" : "看見: 牆壁";
    }
    if (sc === "obstacle") {
      return isEn() ? "SEES: OBSTACLE" : "看見: 障礙物";
    }
    if (sc === "objects") {
      return isEn() ? "SEES: OBJECTS" : "看見: 室內物件";
    }
    return isEn() ? "SCENE: CLEAR" : "場景: 暢通";
  }

  function formatClock(ms) {
    if (!ms) return "--:--";
    const d = new Date(ms);
    const pad = function (n) { return n < 10 ? ("0" + n) : String(n); };
    return pad(d.getHours()) + ":" + pad(d.getMinutes()) + ":" + pad(d.getSeconds());
  }

  function renderAutonomyState(s) {
    if (!s || typeof s !== "object") return;
    autonomyState = s;

    setSwitchUi("autonomyThinkingToggle", !!s.thinkingMode);
    setSwitchUi("autonomyFollowToggle", !!s.followHuman);
    setSwitchUi("autonomyFaceRecogToggle", !!s.faceRecognition);
    setSwitchUi("autonomyLookUpLegsToggle", s.lookUpOnLegs !== false);
    setSwitchUi("autonomyPhotoAiToggle", s.autoPhotoAi !== false);
    setSwitchUi("autonomyAiMicToggle", !!(s.aiConnected || s.aiAutoMode));
    if (typeof s.improvedWalking === "boolean") {
      if (typeof walkImprovedApplyUi === "function") {
        walkImprovedApplyUi(s.improvedWalking);
      } else {
        setSwitchUi("autonomyImprovedWalkToggle", s.improvedWalking);
      }
    }

    const orb = el("autonomyOrb");
    if (orb) {
      orb.classList.toggle("thinking", !!s.thinkingMode);
      orb.classList.toggle("following", !s.thinkingMode && !!s.followHuman);
    }

    const phaseBadge = el("autonomyPhaseBadge");
    if (phaseBadge) {
      phaseBadge.textContent = phaseLabel(s.thinkingPhase);
      const warnPhase = s.thinkingPhase === "AVOIDING_WALL" || s.thinkingPhase === "BACKING_UP";
      const socialPhase = s.thinkingPhase === "GREETING_HUMAN" || s.thinkingPhase === "LOOKING_UP";
      phaseBadge.className = "telemetry-pill " + (s.thinkingMode
        ? (warnPhase ? "pill-warn" : (socialPhase ? "pill-emerald" : "pill-cyan"))
        : (s.followHuman ? "pill-violet" : "pill-muted"));
    }

    const sceneBadge = el("autonomySceneBadge");
    if (sceneBadge) {
      sceneBadge.textContent = sceneLabel(s);
      const sc = (s.detectedScene || "clear").toLowerCase();
      let cls = "pill-muted";
      if (sc === "person") cls = "pill-emerald";
      else if (sc === "legs" || s.legsDetected) cls = "pill-cyan";
      else if (sc === "wall" || s.wallDetected || sc === "obstacle") cls = "pill-rose";
      else if (sc === "objects") cls = "pill-violet";
      sceneBadge.className = "telemetry-pill " + cls;
    }

    const gazeBadge = el("autonomyGazeBadge");
    if (gazeBadge) {
      const deg = typeof s.headTiltDeg === "number" ? s.headTiltDeg : 120;
      if (s.headTiltedUp) {
        gazeBadge.textContent = (isEn() ? "HEAD: LOOKING UP ↑ (" : "頭部: 抬頭中 ↑ (") + deg + "°)";
        gazeBadge.className = "telemetry-pill pill-cyan";
      } else {
        gazeBadge.textContent = (isEn() ? "HEAD: LEVEL (" : "頭部: 平視 (") + deg + "°)";
        gazeBadge.className = "telemetry-pill pill-muted";
      }
    }

    const gaitBadge = el("autonomyGaitBadge");
    if (gaitBadge && typeof s.improvedWalking === "boolean") {
      gaitBadge.textContent = s.improvedWalking
        ? (isEn() ? "GAIT: 3D IK" : "步態: 3D IK")
        : (isEn() ? "GAIT: UBX" : "步態: 預設 UBX");
      gaitBadge.className = "telemetry-pill " + (s.improvedWalking ? "pill-cyan" : "pill-muted");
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
    const inspectedCount = el("autonomyInspectedCount");
    if (inspectedCount) {
      inspectedCount.textContent = String(s.itemsInspected || 0);
    }

    const memBox = el("autonomyMemoryChips");
    if (memBox) {
      const mems = Array.isArray(s.roomMemory) ? s.roomMemory : [];
      memBox.innerHTML = "";
      if (mems.length === 0) {
        const empty = document.createElement("span");
        empty.className = "hint";
        empty.style.margin = "0";
        empty.textContent = isEn() ? "No room memories captured yet." : "尚未記錄空間記憶。";
        memBox.appendChild(empty);
      } else {
        mems.forEach(function (m) {
          const chip = document.createElement("span");
          chip.className = "autonomy-memory-chip";
          chip.textContent = String(m);
          memBox.appendChild(chip);
        });
      }
    }

    const logBox = el("autonomyThoughtLog");
    if (logBox) {
      const entries = Array.isArray(s.thoughtLog) ? s.thoughtLog : [];
      logBox.innerHTML = "";
      if (entries.length === 0) {
        const empty = document.createElement("div");
        empty.className = "hint";
        empty.style.margin = "0";
        empty.textContent = isEn() ? "Toggle Thinking Mode to start the live consciousness stream." : "開啟思維模式後將顯示即時意識紀錄。";
        logBox.appendChild(empty);
      } else {
        entries.slice(0, 8).forEach(function (entry) {
          const row = document.createElement("div");
          row.className = "autonomy-tl-row kind-" + (entry.kind || "action");
          const meta = document.createElement("div");
          meta.className = "autonomy-tl-meta";
          const sonarSuffix = (typeof entry.sonarCm === "number" && entry.sonarCm > 0) ? (" · " + entry.sonarCm + " cm") : "";
          meta.textContent = formatClock(entry.timeMs) + " · " + phaseLabel(entry.phase) + sonarSuffix;
          const body = document.createElement("div");
          body.className = "autonomy-tl-text";
          body.textContent = entry.text || "";
          row.appendChild(meta);
          row.appendChild(body);
          logBox.appendChild(row);
        });
      }
    }

    const faceCountBadge = el("autonomyFaceCountBadge");
    if (faceCountBadge) {
      const n = s.detectedFaces || 0;
      faceCountBadge.textContent = (isEn() ? "Faces: " : "人臉: ") + n;
      faceCountBadge.className = "telemetry-pill " + (n > 0 ? "pill-emerald" : "pill-muted");
    }
    const legsLookUps = el("autonomyLegsLookUps");
    if (legsLookUps) legsLookUps.textContent = String(s.legsLookUpsCount || 0);
    const faceScans = el("autonomyFaceScans");
    if (faceScans) faceScans.textContent = String(s.faceScansSent || 0);

    const greetBanner = el("autonomyXiaozhiGreetBanner");
    if (greetBanner) {
      if (s.lastXiaozhiGreeting) {
        greetBanner.style.display = "block";
        const ts = s.lastXiaozhiGreetingAtMs ? (" (" + formatClock(s.lastXiaozhiGreetingAtMs) + ")") : "";
        greetBanner.textContent = "👋 " + s.lastXiaozhiGreeting + ts;
      } else {
        greetBanner.style.display = "none";
      }
    }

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
        faceCountdown.textContent = isEn() ? "Armed — waiting for face or legs" : "已就緒 — 偵測到人臉或雙腿即反應";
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

    // Known People Roster
    const peopleBox = el("autonomyPeopleList");
    if (peopleBox) {
      const people = Array.isArray(s.knownPeople) ? s.knownPeople : [];
      peopleBox.innerHTML = "";
      if (people.length === 0) {
        const empty = document.createElement("div");
        empty.className = "hint";
        empty.style.margin = "4px 0 0";
        empty.textContent = isEn()
          ? "No people remembered yet. Stand in front of Alpha2, type a name above, and click Remember Person."
          : "尚未記住任何人物。請站在鏡頭前輸入人名並按「記住此人」，之後辨識到就會通知小智指名問候。";
        peopleBox.appendChild(empty);
      } else {
        people.forEach(function (p) {
          const row = document.createElement("div");
          row.className = "autonomy-person-row";
          if (p.thumbBase64) {
            const img = document.createElement("img");
            img.className = "autonomy-person-avatar";
            img.src = "data:image/jpeg;base64," + p.thumbBase64;
            img.alt = p.name || "Person";
            row.appendChild(img);
          } else {
            const av = document.createElement("div");
            av.className = "autonomy-person-avatar autonomy-person-avatar-fallback";
            av.textContent = (p.name || "?").charAt(0).toUpperCase();
            row.appendChild(av);
          }
          const info = document.createElement("div");
          info.className = "autonomy-person-info";
          const nm = document.createElement("div");
          nm.className = "autonomy-person-name";
          nm.textContent = p.name || "Unnamed";
          const nt = document.createElement("div");
          nt.className = "autonomy-person-note";
          nt.textContent = p.note || (p.hasSignature
            ? (isEn() ? "Camera face signature saved" : "已儲存相機特徵")
            : (isEn() ? "Name saved" : "已儲存姓名"));
          info.appendChild(nm);
          info.appendChild(nt);
          row.appendChild(info);

          const actions = document.createElement("div");
          actions.className = "autonomy-person-actions";
          const greetBtn = document.createElement("button");
          greetBtn.type = "button";
          greetBtn.className = "secondary autonomy-person-btn";
          greetBtn.textContent = isEn() ? "👋 Greet" : "👋 問候";
          greetBtn.onclick = function () { autonomyGreetPerson(p.name); };
          const delBtn = document.createElement("button");
          delBtn.type = "button";
          delBtn.className = "secondary autonomy-person-btn autonomy-person-del";
          delBtn.textContent = "✕";
          delBtn.title = isEn() ? "Remove" : "刪除";
          delBtn.onclick = function () { autonomyDeletePerson(p.id); };
          actions.appendChild(greetBtn);
          actions.appendChild(delBtn);
          row.appendChild(actions);
          peopleBox.appendChild(row);
        });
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

    // Detected scene entities & objects chips
    const objBox = el("autonomyDetectedObjects");
    if (objBox) {
      objBox.innerHTML = "";
      const tags = [];
      if (s.lastRecognizedPersonName) tags.push({ text: "👤 " + s.lastRecognizedPersonName, kind: "person" });
      else if (s.detectedFaces > 0) tags.push({ text: isEn() ? "👤 Person" : "👤 人類", kind: "person" });
      if (s.legsDetected) tags.push({ text: isEn() ? "🦵 Person's Legs" : "🦵 人的雙腿", kind: "legs" });
      if (s.wallDetected) tags.push({ text: isEn() ? "🧱 Wall Ahead" : "🧱 前方牆壁", kind: "wall" });
      const objs = Array.isArray(s.detectedObjects) ? s.detectedObjects : [];
      objs.forEach(function (o) {
        tags.push({ text: "📦 " + String(o), kind: "obj" });
      });
      if (tags.length === 0) {
        const empty = document.createElement("span");
        empty.className = "hint";
        empty.style.margin = "0";
        empty.textContent = isEn() ? "Scanning for people, legs, walls & room objects…" : "正在掃描人物、雙腿、牆壁與物件…";
        objBox.appendChild(empty);
      } else {
        tags.forEach(function (tItem) {
          const chip = document.createElement("span");
          chip.className = "autonomy-memory-chip chip-" + tItem.kind;
          chip.textContent = tItem.text;
          objBox.appendChild(chip);
        });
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

  window.autonomyToggleLookUpLegs = function (enabled) {
    Alpha2Api.autonomyLookUpLegsSet({ enabled: String(!!enabled) }).then(function (res) {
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

  window.autonomyEnrollPerson = function () {
    const nameEl = el("autonomyEnrollName");
    const noteEl = el("autonomyEnrollNote");
    const btn = el("autonomyEnrollBtn");
    const name = nameEl ? nameEl.value.trim() : "";
    const note = noteEl ? noteEl.value.trim() : "";
    if (!name) {
      if (nameEl) nameEl.focus();
      return;
    }
    if (btn) btn.disabled = true;
    Alpha2Api.autonomyPeopleEnroll({ name: name, note: note }).then(function (res) {
      if (res && res.ok) {
        if (nameEl) nameEl.value = "";
        if (noteEl) noteEl.value = "";
        renderAutonomyState(res);
      }
    }).finally(function () {
      if (btn) btn.disabled = false;
    });
  };

  window.autonomyDeletePerson = function (id) {
    if (!id) return;
    Alpha2Api.autonomyPeopleDelete({ id: id }).then(function (res) {
      if (res && res.ok) renderAutonomyState(res);
    });
  };

  window.autonomyGreetPerson = function (name) {
    Alpha2Api.autonomyPeopleGreet({ name: name || "" }).then(function () {
      setTimeout(refreshAutonomyStatus, 450);
    });
  };

  window.autonomyHandleEvent = function (type, data) {
    if (!data) return;
    if (type === "autonomy_update") {
      renderAutonomyState(data);
    } else if (type === "ai_vision" || type === "face_recognition" || type === "xiaozhi_person_greet"
        || type === "xiaozhi_state" || type === "xiaozhi_mic_state") {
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
