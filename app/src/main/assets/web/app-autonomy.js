// Open Alpha2 — Autonomous Cortex & AI Vision UI (app-autonomy.js)
// Coordinates Roaming, Thinking Mode, Follow Human, 5s Vision & Face Recognition -> AI,
// Photo-to-AI routing, Walk Mode (Slow Accel / Fast Static / Cycle), and Boot AI+Mic telemetry.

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

  function phaseLabel(phase, state) {
    const p = phase || "IDLE";
    const en = isEn();
    if (p === "AWAKENING") return en ? "Waking up and looking around" : "剛醒來，正在看看四周";
    if (p === "AUTONOMOUS_LIFE" || p === "ROAMING" || p === "WALKING" || p === "EXPLORING") {
      return en ? "Autonomous Life — exploring & glancing around" : "自主生命 — 自然漫步並環顧四周";
    }
    if (p === "SITTING_DOWN") return en ? "Lowering smoothly into a balanced sit" : "正平穩地坐下休息";
    if (p === "SEATED_LIFE") return en ? "Seated — breathing & watching the room" : "正坐著輕輕呼吸並觀察四周";
    if (p === "SEATED_WATCHING") return en ? "Seated — tracking your face & waving!" : "正坐著注視你的臉龐並揮手打招呼！";
    if (p === "STANDING_UP") return en ? "Rising smoothly back to standing" : "正平穩地站起身來";
    if (p === "EXAMINING_OBJECT") return en ? "Bending down to examine an object closely" : "正彎腰仔細檢視地面的物品";
    if (p === "SEARCHING_ROOM") return en ? "Looking around for familiar people & objects" : "正流暢環顧四周尋找熟人與物體";
    if (p === "TRACKING_FACE") {
      const who = activeRecognizedName(state);
      if (who) return en ? ("Keeping eye contact with " + who) : ("正專注注視並跟隨 " + who);
      return en ? "Keeping eye contact & following your face" : "正保持眼神接觸並流暢跟隨你的臉";
    }
    if (p === "STRETCHING") return en ? "Taking a smooth stretch!" : "正在舒服地伸懶腰！";
    if (p === "PONDERING") return en ? "Pausing thoughtfully to ponder" : "正托腮若有所思中";
    if (p === "DELIGHTED") return en ? "Happy bounce!" : "開心地輕輕彈跳！";
    if (p === "SWEEPING_FEET") return en ? "Bending low — sweeping eyes across floor & feet for objects!" : "正安全彎腰俯視雙腳周圍，搜尋地面可踢物品！";
    if (p === "EUREKA") return en ? "Eureka! Breakthrough insight!" : "靈光一閃！想通了！";
    if (p.indexOf("ACT_") === 0) {
      const pretty = p.slice(4).toLowerCase().replace(/_/g, " ");
      return en ? ("Autonomous Life · " + pretty) : ("自主生命 · " + pretty);
    }
    if (p === "FALL_RECOVERING") return en ? "Yielding to Fall Recovery..." : "配合防摔起身中...";
    if (p === "THINKING") return en ? "Neural Cortex active — mapping & reasoning in place" : "神經中樞深度思考中 — 即時掃描與推理環境";
    if (p === "KICKING") return en ? "Kicking a floor item straight forward!" : "正在平衡向前踢開地面物品！";
    if (p === "BACKING_UP") return en ? "Stepping back gently" : "輕輕後退騰出空間";
    if (p === "AVOIDING_WALL") return en ? "Stepping around an obstacle" : "繞開前方的障礙物";
    if (p === "LOOKING_UP") return en ? "Looking up to see you" : "抬頭看看你是誰";
    if (p === "INSPECTING_ITEM") return en ? "Inspecting surroundings closely" : "正仔細觀察眼前的事物";
    if (p === "GREETING_HUMAN") return en ? "Waving hello warmly" : "正在親切揮手打招呼";
    if (p === "REFLECTING") return en ? "Reflecting on the room" : "正在整理剛才的觀察想法";
    if (p === "FOLLOWING") return en ? "Following along with you" : "正在跟在你的身邊";
    if (p === "BORED_RESTING") return en ? "Feeling bored — crouching down to rest" : "有點無聊了，正慢慢蹲下放鬆";
    if (p === "RESTING") return en ? "Crouched & resting — servos loosened" : "已蹲下休息，所有舵機已放鬆";
    if (p === "SLACKENED") return en ? "Servos slackened — power cut" : "已切斷舵機電源，全部舵機放鬆中";
    if (state && state.servosSlackened) return en ? "Servos slackened — resting quietly" : "舵機已放鬆，正安靜休息中";
    if (state && state.faceLocked) {
      const who = activeRecognizedName(state);
      if (who) return en ? ("Following " + who + "'s face") : ("正專注跟隨 " + who + " 的臉龐");
      return en ? "Locked on — following your face" : "已鎖定視線，正自然跟隨你的臉龐";
    }
    if (state && state.headTiltedUp) return en ? "Looking up to see you" : "正抬頭看著你";
    if (state && state.followHuman) return en ? "Following along with you" : "正在跟在你的身邊";
    if (state && state.roamingMode) return en ? "Autonomous Life — exploring & glancing around" : "自主生命 — 自然漫步並環顧四周";
    if (state && state.thinkingMode) return en ? "Inspecting environment in place" : "原地仔細觀察周圍環境中";
    if (state && state.livingIdleActive) {
      return state.consciousnessThought
        ? (en ? state.consciousnessThought : "正自然呼吸、環顧四周並保持活潑律動")
        : (en ? "Alive — looking around curiously" : "正自然呼吸、環顧四周並保持活潑律動");
    }
    return en ? "Ready whenever you are" : "隨時準備好陪伴你";
  }

  function moodLabel(mood) {
    const m = (mood || "curious").toLowerCase();
    const en = isEn();
    if (m === "delighted") return en ? "Delighted" : "開心愉悅";
    if (m === "attentive") return en ? "Attentive" : "專注凝視";
    if (m === "startled") return en ? "Alert" : "機警留意";
    if (m === "playful") return en ? "Playful" : "活潑俏皮";
    if (m === "contemplative") return en ? "Thoughtful" : "靜思觀察";
    if (m === "restless") return en ? "Restless" : "有點坐不住";
    if (m === "sleepy") return en ? "Sleepy" : "慵懶想睡";
    return en ? "Curious" : "充滿好奇";
  }

  function activeRecognizedName(s) {
    return (s && s.recognizedPersonActive && s.lastRecognizedPersonName) ? s.lastRecognizedPersonName : "";
  }

  function sceneLabel(s) {
    const sc = (s.detectedScene || "clear").toLowerCase();
    const who = activeRecognizedName(s);
    if (sc === "person") {
      if (who) return (isEn() ? "Sees " : "看見 ") + who;
      return isEn() ? "Sees someone" : "看見有人在前面";
    }
    if (sc === "legs" || s.legsDetected || s.headTiltedUp) {
      return isEn() ? "Looking up" : "抬頭看人中";
    }
    if (sc === "wall" || s.wallDetected) {
      return isEn() ? "Wall nearby" : "附近有牆壁";
    }
    if (sc === "kickable" || s.kickableItemDetected) {
      const leg = (s.kickableItemLeg || "").toLowerCase();
      if (leg === "left") return isEn() ? "Item in front of left leg!" : "物品在左腳前方！";
      if (leg === "right") return isEn() ? "Item in front of right leg!" : "物品在右腳前方！";
      if (leg === "center") return isEn() ? "Item centered ahead!" : "物品在正前方！";
      return isEn() ? "Kickable item!" : "發現可踢物品！";
    }
    if (sc === "obstacle") {
      return isEn() ? "Something ahead" : "前方有物品";
    }
    if (sc === "objects") {
      return isEn() ? "Spotted something" : "留意到周圍物件";
    }
    return isEn() ? "Watching room" : "觀察環境中";
  }

  function formatClock(ms) {
    if (!ms) return "--:--";
    const d = new Date(ms);
    const pad = function (n) { return n < 10 ? ("0" + n) : String(n); };
    return pad(d.getHours()) + ":" + pad(d.getMinutes());
  }

  function renderAutonomyState(s) {
    if (!s || typeof s !== "object") return;
    autonomyState = s;

    setSwitchUi("autonomyRoamingToggle", !!s.roamingMode);
    setSwitchUi("autonomyThinkingToggle", !!s.thinkingMode);
    setSwitchUi("autonomyKickObjectsToggle", s.kickObjects !== false);
    setSwitchUi("autonomyFollowToggle", !!s.followHuman);
    setSwitchUi("autonomyFaceRecogToggle", !!s.faceRecognition);
    setSwitchUi("autonomyLookUpLegsToggle", s.lookUpOnLegs !== false);
    setSwitchUi("autonomyLivingIdleToggle", s.livingIdle !== false);
    setSwitchUi("autonomyAiMicToggle", !!(s.aiConnected || s.aiAutoMode));
    if (typeof s.improvedWalking === "boolean") {
      if (typeof walkImprovedApplyUi === "function") {
        walkImprovedApplyUi(s.improvedWalking);
      } else {
        setSwitchUi("autonomyImprovedWalkToggle", s.improvedWalking);
      }
    }

    renderWallSensorUi(s);

    const wMode = (s.walkMode || "fast").toLowerCase();
    const activeStyle = (s.activeWalkStyle || (wMode === "fast" ? "fast" : "slow")).toLowerCase();
    document.querySelectorAll("[data-walk-mode]").forEach(function (btn) {
      btn.classList.toggle("is-active", btn.getAttribute("data-walk-mode") === wMode);
    });
    const wmReadout = el("autonomyWalkModeReadout");
    if (wmReadout) {
      const en = isEn();
      const tilt = (typeof s.walkTiltDeg === "number") ? s.walkTiltDeg.toFixed(1) + "°" : "";
      if (wMode === "cycle") {
        if (activeStyle === "fast") {
          wmReadout.textContent = en ? "Cycle → Fast Static (open)" : "自動 → 快速靜態（空曠）";
        } else {
          const suffix = s.walkAccelActive && tilt ? (" · " + tilt) : "";
          wmReadout.textContent = (en ? "Cycle → Slow Accel" : "自動 → 慢速加速度計") + suffix;
        }
      } else if (wMode === "slow") {
        const suffix = s.walkAccelActive && tilt ? (" · " + tilt) : "";
        wmReadout.textContent = (en ? "Slow · Accel" : "慢速 · 加速度計") + suffix;
      } else {
        wmReadout.textContent = en ? "Fast · Static Loop (no accel)" : "快速 · 純靜態循環";
      }
    }

    const restingActive = !!s.servosSlackened
      || s.thinkingPhase === "RESTING"
      || s.thinkingPhase === "SLACKENED"
      || s.thinkingPhase === "BORED_RESTING";
    const recognizedActive = !!(s.recognizedPersonActive && s.lastRecognizedPersonName);
    const socialActive = !restingActive && (s.thinkingPhase === "GREETING_HUMAN"
      || s.thinkingPhase === "LOOKING_UP"
      || !!s.faceLocked
      || !!s.headTiltedUp
      || recognizedActive);

    const orb = el("autonomyOrb");
    if (orb) {
      orb.classList.toggle("resting", restingActive);
      orb.classList.toggle("social", socialActive);
      orb.classList.toggle("thinking", !restingActive && !socialActive && (!!s.thinkingMode || !!s.roamingMode));
      orb.classList.toggle("following", !restingActive && !socialActive && !s.thinkingMode && !s.roamingMode && !!s.followHuman);
    }

    updateSlackenButtons(!!s.servosSlackened, !!s.powerOnInProgress);
    if (typeof window.onChoreoGlobalSlackenChanged === "function") {
      window.onChoreoGlobalSlackenChanged(!!s.servosSlackened);
    }

    const phaseBadge = el("autonomyPhaseBadge");
    if (phaseBadge) {
      if (recognizedActive && !s.servosSlackened) {
        phaseBadge.textContent = isEn()
          ? ("I see " + s.lastRecognizedPersonName + "!")
          : ("我看到 " + s.lastRecognizedPersonName + "！");
      } else {
        phaseBadge.textContent = phaseLabel(s.thinkingPhase, s);
      }
    }

    const moodBadge = el("autonomyMoodBadge");
    if (moodBadge) {
      const m = (s.consciousnessMood || "curious").toLowerCase();
      moodBadge.textContent = moodLabel(m);
      let mCls = "pill-cyan";
      if (m === "delighted" || m === "attentive") mCls = "pill-emerald";
      else if (m === "playful" || m === "contemplative") mCls = "pill-violet";
      else if (m === "startled" || m === "restless") mCls = "pill-warn";
      else if (m === "sleepy") mCls = "pill-muted";
      moodBadge.className = "telemetry-pill " + mCls;
    }

    const sceneBadge = el("autonomySceneBadge");
    if (sceneBadge) {
      sceneBadge.textContent = sceneLabel(s);
      const sc = (s.detectedScene || "clear").toLowerCase();
      let cls = "pill-muted";
      if (sc === "person") cls = "pill-emerald";
      else if (sc === "legs" || s.legsDetected || s.headTiltedUp) cls = "pill-cyan";
      else if (sc === "kickable" || s.kickableItemDetected) cls = "pill-warn";
      else if (sc === "wall" || s.wallDetected || sc === "obstacle") cls = "pill-rose";
      else if (sc === "objects") cls = "pill-violet";
      sceneBadge.className = "telemetry-pill " + cls;
    }

    const gaitBadge = el("autonomyGaitBadge");
    if (gaitBadge && typeof s.improvedWalking === "boolean") {
      if (!s.improvedWalking) {
        gaitBadge.textContent = isEn() ? "Standard walk" : "標準步行";
        gaitBadge.className = "telemetry-pill pill-muted";
      } else if (wMode === "fast") {
        gaitBadge.textContent = isEn() ? "Fast static" : "快速靜態";
        gaitBadge.className = "telemetry-pill pill-violet";
      } else if (wMode === "cycle") {
        gaitBadge.textContent = activeStyle === "fast"
          ? (isEn() ? "Cycle · Fast" : "自動 · 快速")
          : (isEn() ? "Cycle · Slow" : "自動 · 慢速");
        gaitBadge.className = "telemetry-pill pill-emerald";
      } else {
        gaitBadge.textContent = isEn() ? "Slow · Accel" : "慢速 · 加速度計";
        gaitBadge.className = "telemetry-pill pill-cyan";
      }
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
      const idleThought = (!s.thinkingMode && s.livingIdleActive && s.consciousnessThought)
        ? s.consciousnessThought : "";
      thoughtText.textContent = idleThought || s.lastThought || (isEn() ? "Quietly waiting to explore." : "隨時準備開始探索。");
    }

    const memBox = el("autonomyMemoryChips");
    if (memBox) {
      const mems = Array.isArray(s.roomMemory) ? s.roomMemory : [];
      memBox.innerHTML = "";
      if (mems.length === 0) {
        const empty = document.createElement("span");
        empty.className = "hint";
        empty.style.margin = "0";
        empty.textContent = isEn() ? "Nothing remembered yet." : "暫時還沒有記住的物品。";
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
        empty.textContent = isEn() ? "Turn on Thinking Mode to see your robot's moments here." : "開啟思維模式後，這裡會記下機械人的片刻。";
        logBox.appendChild(empty);
      } else {
        entries.slice(0, 8).forEach(function (entry) {
          const row = document.createElement("div");
          row.className = "autonomy-tl-row kind-" + (entry.kind || "action");
          const meta = document.createElement("div");
          meta.className = "autonomy-tl-meta";
          meta.textContent = formatClock(entry.timeMs) + " · " + phaseLabel(entry.phase);
          const body = document.createElement("div");
          body.className = "autonomy-tl-text";
          body.textContent = entry.text || "";
          row.appendChild(meta);
          row.appendChild(body);
          logBox.appendChild(row);
        });
      }
    }

    const greetBanner = el("autonomyXiaozhiGreetBanner");
    if (greetBanner) {
      if (s.lastXiaozhiGreeting) {
        greetBanner.style.display = "block";
        const ts = s.lastXiaozhiGreetingAtMs ? (" · " + formatClock(s.lastXiaozhiGreetingAtMs)) : "";
        greetBanner.textContent = s.lastXiaozhiGreeting + ts;
      } else {
        greetBanner.style.display = "none";
      }
    }

    const intervalMs = s.faceIntervalMs || 5000;
    const nextMs = s.nextFaceScanInMs || 0;
    const faceCountdown = el("autonomyFaceCountdown");
    const faceBar = el("autonomyFaceProgressFill");
    if (faceCountdown) {
      if (!s.faceRecognition) {
        faceCountdown.textContent = isEn() ? "Paused" : "已暫停";
      } else if (nextMs > 0) {
        faceCountdown.textContent = (isEn() ? "Next photo in " : "下次拍照：") + formatRelSec(nextMs);
      } else {
        faceCountdown.textContent = isEn() ? "Taking photo…" : "準備拍照…";
      }
    }
    if (faceBar) {
      const pct = !s.faceRecognition ? 0 : (nextMs > 0 ? Math.max(0, Math.min(100, ((intervalMs - nextMs) / intervalMs) * 100)) : 100);
      faceBar.style.width = pct.toFixed(1) + "%";
    }

    const faceIdentity = el("autonomyFaceIdentity");
    if (faceIdentity) {
      faceIdentity.textContent = s.lastFaceIdentity || (isEn() ? "Looking out for familiar faces…" : "正在留意有沒有認識的人…");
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
          ? "Stand in front of the robot's camera, enter a name above, and tap Remember."
          : "站在機械人的鏡頭前輸入名字並按「記住」。";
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
          const v3Count = typeof p.samplesV3Count === "number" ? p.samplesV3Count : 0;
          const v3Label = p.hasV3Signature
            ? (isEn()
              ? (v3Count + (v3Count === 1 ? " face sample" : " face samples"))
              : (v3Count + " 筆臉部樣本"))
            : (isEn()
              ? "Tap Update to upgrade face recognition"
              : "請按「補拍」升級人臉辨識");
          nt.textContent = p.note ? (p.note + " · " + v3Label) : v3Label;
          info.appendChild(nm);
          info.appendChild(nt);
          row.appendChild(info);

          const actions = document.createElement("div");
          actions.className = "autonomy-person-actions";
          const sampleBtn = document.createElement("button");
          sampleBtn.type = "button";
          sampleBtn.className = "secondary autonomy-person-btn";
          sampleBtn.textContent = p.hasV3Signature
            ? (isEn() ? "+ Sample" : "+ 補拍")
            : (isEn() ? "Update" : "升級");
          sampleBtn.title = isEn() ? "Capture another face angle/lighting sample" : "再拍一張不同光線或角度的臉部樣本";
          sampleBtn.onclick = function () { autonomyAddFaceSample(p.name, p.note || "", sampleBtn); };
          const greetBtn = document.createElement("button");
          greetBtn.type = "button";
          greetBtn.className = "secondary autonomy-person-btn";
          greetBtn.textContent = isEn() ? "Say hi" : "打招呼";
          greetBtn.onclick = function () { autonomyGreetPerson(p.name); };
          const delBtn = document.createElement("button");
          delBtn.type = "button";
          delBtn.className = "secondary autonomy-person-btn autonomy-person-del";
          delBtn.textContent = "✕";
          delBtn.title = isEn() ? "Remove" : "刪除";
          delBtn.onclick = function () { autonomyDeletePerson(p.id); };
          actions.appendChild(sampleBtn);
          actions.appendChild(greetBtn);
          actions.appendChild(delBtn);
          row.appendChild(actions);
          peopleBox.appendChild(row);
        });
      }
    }

    const visionCount = el("autonomyVisionCount");
    if (visionCount) {
      const n = s.totalAiPhotos || 0;
      visionCount.textContent = n > 0
        ? (isEn() ? (n + (n === 1 ? " photo" : " photos")) : ("已看 " + n + " 張"))
        : "";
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
          ? "Photos your robot takes will appear here with what it notices."
          : "機械人拍下的畫面與所見所感會靜靜顯示在這裡。";
        visionText.classList.remove("is-warn");
      }
    }

    // Live item-to-leg alignment banner & left/right kick button highlights
    const legBanner = el("autonomyKickLegReadout");
    const leftBtn = el("autonomyKickLeftBtn");
    const rightBtn = el("autonomyKickRightBtn");
    const itemDetected = !!s.kickableItemDetected;
    const itemLeg = (s.kickableItemLeg || "none").toLowerCase();
    const recLeg = (s.kickableRecommendedLeg || "").toLowerCase();
    const bearingDeg = (typeof s.kickableBearingDeg === "number") ? s.kickableBearingDeg : 0;
    const bearingTxt = (bearingDeg >= 0 ? "+" : "") + bearingDeg.toFixed(0) + "°";

    if (legBanner) {
      const en = isEn();
      legBanner.classList.remove("is-left", "is-right", "is-center");
      if (itemDetected && itemLeg === "left") {
        legBanner.classList.add("is-left");
        legBanner.textContent = en
          ? ("Item in front of LEFT leg (" + bearingTxt + ") — ready to kick forward with left leg")
          : ("物品在左腳前方（" + bearingTxt + "）— 建議用左腳向前踢");
      } else if (itemDetected && itemLeg === "right") {
        legBanner.classList.add("is-right");
        legBanner.textContent = en
          ? ("Item in front of RIGHT leg (" + bearingTxt + ") — ready to kick forward with right leg")
          : ("物品在右腳前方（" + bearingTxt + "）— 建議用右腳向前踢");
      } else if (itemDetected && itemLeg === "center") {
        legBanner.classList.add("is-center");
        const nearEn = recLeg === "left" ? "left" : "right";
        const nearZh = recLeg === "left" ? "左腳" : "右腳";
        legBanner.textContent = en
          ? ("Item centered between legs (" + bearingTxt + " · nearest: " + nearEn + " leg)")
          : ("物品在雙腳正前方（" + bearingTxt + " · 較近" + nearZh + "）");
      } else {
        legBanner.textContent = en
          ? "No floor item detected in front of either leg"
          : "雙腳前方暫無物品";
      }
    }
    if (leftBtn) {
      leftBtn.classList.toggle("is-leg-target", itemDetected && (itemLeg === "left" || (itemLeg === "center" && recLeg === "left")));
      leftBtn.disabled = !!s.kickInProgress;
    }
    if (rightBtn) {
      rightBtn.classList.toggle("is-leg-target", itemDetected && (itemLeg === "right" || (itemLeg === "center" && recLeg === "right")));
      rightBtn.disabled = !!s.kickInProgress;
    }

    // Detected scene entities & objects chips
    const objBox = el("autonomyDetectedObjects");
    if (objBox) {
      objBox.innerHTML = "";
      const tags = [];
      const activeWho = activeRecognizedName(s);
      if (activeWho) tags.push({ text: activeWho, kind: "person" });
      else if (s.detectedFaces > 0) tags.push({ text: isEn() ? "Unknown person" : "未辨識的人", kind: "person" });
      if (s.legsDetected) tags.push({ text: isEn() ? "Someone standing nearby" : "有人站在身旁", kind: "legs" });
      if (itemDetected) {
        let kLabel;
        if (itemLeg === "left") kLabel = isEn() ? "Floor item · Left leg" : "地面物品 · 左腳前";
        else if (itemLeg === "right") kLabel = isEn() ? "Floor item · Right leg" : "地面物品 · 右腳前";
        else if (itemLeg === "center") kLabel = isEn() ? "Floor item · Center" : "地面物品 · 正前方";
        else kLabel = isEn() ? "Kickable floor item" : "可踢地面物品";
        tags.push({ text: kLabel, kind: "obj" });
      }
      if (s.wallDetected) tags.push({ text: isEn() ? "Wall ahead" : "前方有牆", kind: "wall" });
      const objs = Array.isArray(s.detectedObjects) ? s.detectedObjects : [];
      objs.forEach(function (o) {
        tags.push({ text: String(o), kind: "obj" });
      });
      tags.forEach(function (tItem) {
        const chip = document.createElement("span");
        chip.className = "autonomy-memory-chip chip-" + tItem.kind;
        chip.textContent = tItem.text;
        objBox.appendChild(chip);
      });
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

    renderThinkingCortex(s);
  }

  // ── Neural Cortex · Live Mind Radar + Brainwave Renderer ──────────────
  const cortexAnim = {
    rafId: 0,
    displayPan: 120,
    targetPan: 120,
    activeSector: 3,
    thinking: false,
    sweeping: false,
    focus: 65,
    curiosity: 72,
    creativity: 58,
    novelty: 42,
    trend: null,
    selectedSector: -1,
    filter: "all",
    sectors: [
      { i: 0, pan: 86, label: "Far Left", sonarCm: -1, interest: 50, tag: "unscanned", scans: 0 },
      { i: 1, pan: 98, label: "Left", sonarCm: -1, interest: 55, tag: "unscanned", scans: 0 },
      { i: 2, pan: 109, label: "Front-Left", sonarCm: -1, interest: 60, tag: "unscanned", scans: 0 },
      { i: 3, pan: 120, label: "Center", sonarCm: -1, interest: 65, tag: "unscanned", scans: 0 },
      { i: 4, pan: 131, label: "Front-Right", sonarCm: -1, interest: 60, tag: "unscanned", scans: 0 },
      { i: 5, pan: 142, label: "Right", sonarCm: -1, interest: 55, tag: "unscanned", scans: 0 },
      { i: 6, pan: 154, label: "Far Right", sonarCm: -1, interest: 50, tag: "unscanned", scans: 0 }
    ],
    lastHeadline: "",
    typeTimer: 0
  };

  function localSectorLabel(label) {
    if (isEn()) return label || "";
    const map = {
      "Far Left": "最左",
      "Mid Left": "中左",
      "Left": "左方",
      "Near Left": "近左",
      "Front-Left": "左前",
      "Center": "中央",
      "Near Right": "近右",
      "Front-Right": "右前",
      "Mid Right": "中右",
      "Right": "右方",
      "Far Right": "最右"
    };
    return map[label] || label || "";
  }

  function localPostureLabel(id, fallback) {
    if (isEn()) return fallback || "Survey Poise";
    const map = {
      "SURVEY_POISE": "空間環視",
      "CHIN_PONDER": "托腮沉思",
      "LEAN_CURIOUS": "好奇前傾",
      "EUREKA_SPARK": "頓悟靈光",
      "ZEN_BREATHE": "靜心冥想"
    };
    return map[String(id || "").toUpperCase()] || fallback || "空間環視";
  }

  function localTagLabel(tag) {
    if (isEn()) return tag || "unscanned";
    const map = {
      "unscanned": "未掃描",
      "clear": "空曠",
      "object": "物件",
      "person": "人物",
      "wall": "牆壁",
      "floor": "地面物品"
    };
    return map[tag] || tag || "未掃描";
  }

  function drawCortexTrendChart(trend) {
    const canvas = el("cortexTrendCanvas");
    if (!canvas || !canvas.getContext) return;
    const ctx = canvas.getContext("2d");
    const w = canvas.width;
    const h = canvas.height;
    ctx.clearRect(0, 0, w, h);

    // Subtle grid lines
    ctx.strokeStyle = "rgba(148, 163, 184, 0.14)";
    ctx.lineWidth = 1;
    [0.25, 0.5, 0.75].forEach(function (f) {
      const y = Math.round(h * f) + 0.5;
      ctx.beginPath();
      ctx.moveTo(0, y);
      ctx.lineTo(w, y);
      ctx.stroke();
    });

    if (!trend) return;
    const drawSeries = function (arr, color) {
      if (!Array.isArray(arr) || arr.length < 2) return;
      ctx.beginPath();
      arr.forEach(function (v, idx) {
        const x = (idx / Math.max(1, arr.length - 1)) * (w - 8) + 4;
        const y = h - 6 - (Math.max(0, Math.min(100, v)) / 100) * (h - 12);
        if (idx === 0) ctx.moveTo(x, y);
        else ctx.lineTo(x, y);
      });
      ctx.strokeStyle = color;
      ctx.lineWidth = 2;
      ctx.lineJoin = "round";
      ctx.lineCap = "round";
      ctx.stroke();
    };
    drawSeries(trend.focus, "#22d3ee");
    drawSeries(trend.curiosity, "#fbbf24");
    drawSeries(trend.creativity, "#a78bfa");
  }

  function renderSectorInspector() {
    const box = el("cortexSectorInspector");
    if (!box) return;
    const idx = cortexAnim.selectedSector;
    if (idx < 0 || !cortexAnim.sectors || !cortexAnim.sectors[idx]) {
      box.textContent = isEn()
        ? "Tap any wedge on the radar to inspect distance, scans & curiosity heat"
        : "點擊雷達上的任意扇區以檢視距離、掃描次數與興趣熱度";
      return;
    }
    const sec = cortexAnim.sectors[idx];
    const lbl = localSectorLabel(sec.label);
    const tag = localTagLabel(sec.tag);
    const dist = sec.sonarCm > 0 ? (sec.sonarCm + " cm") : (isEn() ? "Open" : "空曠");
    box.textContent = isEn()
      ? (lbl + " (" + sec.pan + "°) · " + tag + " · " + dist + " · Heat " + sec.interest + "% · Scans " + (sec.scans || 0))
      : (lbl + "（" + sec.pan + "°）· " + tag + " · " + dist + " · 熱度 " + sec.interest + "% · 掃描 " + (sec.scans || 0) + " 次");
  }

  function typewriteHeadline(node, text) {
    if (!node) return;
    if (cortexAnim.lastHeadline === text) return;
    cortexAnim.lastHeadline = text;
    if (cortexAnim.typeTimer) {
      clearInterval(cortexAnim.typeTimer);
      cortexAnim.typeTimer = 0;
    }
    if (!text) {
      node.textContent = "";
      return;
    }
    let idx = 0;
    const step = Math.max(1, Math.ceil(text.length / 32));
    node.textContent = "";
    cortexAnim.typeTimer = setInterval(function () {
      idx += step;
      if (idx >= text.length) {
        node.textContent = text;
        clearInterval(cortexAnim.typeTimer);
        cortexAnim.typeTimer = 0;
      } else {
        node.textContent = text.slice(0, idx);
      }
    }, 22);
  }

  function sectorTagColor(tag, alpha) {
    const a = alpha == null ? 1 : alpha;
    if (tag === "person") return "rgba(52, 211, 153, " + a + ")";
    if (tag === "floor") return "rgba(251, 191, 36, " + a + ")";
    if (tag === "object") return "rgba(167, 139, 250, " + a + ")";
    if (tag === "wall") return "rgba(251, 113, 133, " + a + ")";
    if (tag === "clear") return "rgba(56, 189, 248, " + a + ")";
    return "rgba(148, 163, 184, " + (a * 0.45) + ")";
  }

  function drawCortexRadar(nowMs) {
    const canvas = el("thinkingRadarCanvas");
    if (!canvas) {
      cortexAnim.rafId = 0;
      return;
    }
    const ctx = canvas.getContext("2d");
    if (!ctx) return;

    const w = canvas.width;
    const h = canvas.height;
    ctx.clearRect(0, 0, w, h);

    const cx = w * 0.5;
    const cy = h * 0.67;
    const maxR = Math.min(w * 0.44, h * 0.57);
    const t = nowMs * 0.001;

    // Smoothly lerp live beam toward real headPanDeg
    const panDiff = cortexAnim.targetPan - cortexAnim.displayPan;
    cortexAnim.displayPan += panDiff * 0.14;
    const idleWobble = cortexAnim.thinking ? Math.sin(t * 2.2) * 1.4 : Math.sin(t * 0.9) * 0.6;
    const beamPan = cortexAnim.displayPan + idleWobble;

    // Map panDeg [80..160] -> polar angle [-PI/2 - 58deg .. -PI/2 + 58deg]
    function panToAngle(pan) {
      const norm = (pan - 120) / 40; // -1..+1
      return -Math.PI * 0.5 + norm * (Math.PI * 0.36);
    }

    // Concentric range rings (40cm, 100cm, 180cm)
    ctx.save();
    for (let rIdx = 1; rIdx <= 3; rIdx++) {
      const rr = (maxR * rIdx) / 3;
      ctx.beginPath();
      ctx.arc(cx, cy, rr, panToAngle(79), panToAngle(161));
      ctx.strokeStyle = rIdx === 3 ? "rgba(56, 189, 248, 0.24)" : "rgba(148, 163, 184, 0.14)";
      ctx.lineWidth = rIdx === 3 ? 1.2 : 1;
      ctx.stroke();
    }

    // 7 spatial radar wedges
    const sectors = cortexAnim.sectors || [];
    const halfSpan = (Math.PI * 0.36 * 2) / (Math.max(1, sectors.length) * 2);
    for (let i = 0; i < sectors.length; i++) {
      const sec = sectors[i];
      const ang = panToAngle(sec.pan);
      const a0 = ang - halfSpan * 0.92;
      const a1 = ang + halfSpan * 0.92;
      const isAct = (i === cortexAnim.activeSector);

      const distNorm = (sec.sonarCm > 0)
        ? Math.max(0.24, Math.min(1.0, sec.sonarCm / 180))
        : (sec.scans > 0 ? 0.82 : 0.44);
      const wedgeR = maxR * distNorm;

      // Sector fill
      ctx.beginPath();
      ctx.moveTo(cx, cy);
      ctx.arc(cx, cy, wedgeR, a0, a1);
      ctx.closePath();
      ctx.fillStyle = sectorTagColor(sec.tag, isAct ? 0.34 : (sec.scans > 0 ? 0.19 : 0.08));
      ctx.fill();

      // Outer arc highlight
      ctx.beginPath();
      ctx.arc(cx, cy, wedgeR, a0, a1);
      ctx.strokeStyle = sectorTagColor(sec.tag, isAct ? 0.95 : 0.55);
      ctx.lineWidth = isAct ? 2.6 : 1.5;
      ctx.stroke();

      // Target blip ping when person/floor/object detected
      if (sec.tag === "person" || sec.tag === "floor" || sec.tag === "object") {
        const bx = cx + Math.cos(ang) * (wedgeR * 0.82);
        const by = cy + Math.sin(ang) * (wedgeR * 0.82);
        const pulse = 3.2 + Math.sin(t * 4.5 + i) * 1.4;
        ctx.beginPath();
        ctx.arc(bx, by, pulse + 3, 0, Math.PI * 2);
        ctx.strokeStyle = sectorTagColor(sec.tag, 0.38);
        ctx.lineWidth = 1.2;
        ctx.stroke();
        ctx.beginPath();
        ctx.arc(bx, by, 3.2, 0, Math.PI * 2);
        ctx.fillStyle = sectorTagColor(sec.tag, 0.98);
        ctx.fill();
      }
    }

    // Live glowing head-pan gaze beam
    const beamAng = panToAngle(beamPan);
    const beamGrad = ctx.createRadialGradient(cx, cy, 4, cx, cy, maxR);
    if (cortexAnim.sweeping) {
      beamGrad.addColorStop(0, "rgba(251, 191, 36, 0.58)");
      beamGrad.addColorStop(1, "rgba(251, 191, 36, 0.02)");
    } else if (cortexAnim.thinking) {
      beamGrad.addColorStop(0, "rgba(167, 139, 250, 0.52)");
      beamGrad.addColorStop(1, "rgba(56, 189, 248, 0.03)");
    } else {
      beamGrad.addColorStop(0, "rgba(56, 189, 248, 0.34)");
      beamGrad.addColorStop(1, "rgba(56, 189, 248, 0.02)");
    }
    ctx.beginPath();
    ctx.moveTo(cx, cy);
    ctx.arc(cx, cy, maxR * 1.02, beamAng - 0.14, beamAng + 0.14);
    ctx.closePath();
    ctx.fillStyle = beamGrad;
    ctx.fill();

    ctx.beginPath();
    ctx.moveTo(cx, cy);
    ctx.lineTo(cx + Math.cos(beamAng) * maxR, cy + Math.sin(beamAng) * maxR);
    ctx.strokeStyle = cortexAnim.sweeping ? "#fbbf24" : (cortexAnim.thinking ? "#c4b5fd" : "#38bdf8");
    ctx.lineWidth = 2;
    ctx.stroke();

    // Robot origin node
    ctx.beginPath();
    ctx.arc(cx, cy, 6, 0, Math.PI * 2);
    ctx.fillStyle = cortexAnim.sweeping ? "#fbbf24" : (cortexAnim.thinking ? "#a78bfa" : "#38bdf8");
    ctx.fill();
    ctx.beginPath();
    ctx.arc(cx, cy, 10 + Math.sin(t * 3.4) * 2.5, 0, Math.PI * 2);
    ctx.strokeStyle = cortexAnim.sweeping ? "rgba(251,191,36,0.45)" : "rgba(167,139,250,0.42)";
    ctx.lineWidth = 1.2;
    ctx.stroke();

    // Bottom Neural Brainwave Oscilloscope driven by Focus / Curiosity / Creativity
    const waveY = h * 0.86;
    const amp = (cortexAnim.thinking ? 13 : 6.5) * (0.5 + (cortexAnim.creativity / 200));
    const freq = 0.022 + (cortexAnim.focus / 4500);
    const speed = cortexAnim.thinking ? 4.2 : 1.6;

    // Subtle baseline
    ctx.beginPath();
    ctx.moveTo(14, waveY);
    ctx.lineTo(w - 14, waveY);
    ctx.strokeStyle = "rgba(148, 163, 184, 0.14)";
    ctx.lineWidth = 1;
    ctx.stroke();

    // Primary cyan/violet neural wave
    ctx.beginPath();
    for (let x = 14; x <= w - 14; x += 3) {
      const env = Math.sin(((x - 14) / (w - 28)) * Math.PI);
      const y = waveY
        + Math.sin(x * freq + t * speed) * amp * env
        + Math.sin(x * freq * 2.1 - t * speed * 1.45) * (amp * 0.42) * env;
      if (x === 14) ctx.moveTo(x, y);
      else ctx.lineTo(x, y);
    }
    const waveGrad = ctx.createLinearGradient(14, 0, w - 14, 0);
    waveGrad.addColorStop(0, "rgba(56, 189, 248, 0.78)");
    waveGrad.addColorStop(0.5, "rgba(167, 139, 250, 0.95)");
    waveGrad.addColorStop(1, "rgba(52, 211, 153, 0.78)");
    ctx.strokeStyle = waveGrad;
    ctx.lineWidth = 2;
    ctx.stroke();

    // Secondary amber curiosity harmonic
    ctx.beginPath();
    const curAmp = amp * (0.28 + cortexAnim.curiosity / 260);
    for (let x = 14; x <= w - 14; x += 4) {
      const env = Math.sin(((x - 14) / (w - 28)) * Math.PI);
      const y = waveY + Math.cos(x * freq * 1.65 - t * speed * 1.15) * curAmp * env;
      if (x === 14) ctx.moveTo(x, y);
      else ctx.lineTo(x, y);
    }
    ctx.strokeStyle = "rgba(251, 191, 36, 0.42)";
    ctx.lineWidth = 1.2;
    ctx.stroke();
    ctx.restore();

    if (!document.hidden) {
      cortexAnim.rafId = requestAnimationFrame(drawCortexRadar);
    } else {
      cortexAnim.rafId = 0;
    }
  }

  function ensureCortexAnimation() {
    if (cortexAnim.thinking && !cortexAnim.rafId && el("thinkingRadarCanvas") && !document.hidden) {
      cortexAnim.rafId = requestAnimationFrame(drawCortexRadar);
    }
  }

  document.addEventListener("visibilitychange", function () {
    if (!document.hidden) ensureCortexAnimation();
  });

  function renderThinkingCortex(s) {
    const card = el("thinkingCortexCard");
    if (!card) return;
    const cortex = (s && s.thinkingCortex && typeof s.thinkingCortex === "object") ? s.thinkingCortex : null;
    const isThinking = !!(s && s.thinkingMode);
    const isSweeping = s && s.thinkingPhase === "SWEEPING_FEET";
    cortexAnim.thinking = isThinking;
    cortexAnim.sweeping = isSweeping;

    card.classList.toggle("is-visible", isThinking);
    card.hidden = !isThinking;
    if (!isThinking) {
      card.classList.remove("is-thinking", "is-sweeping");
      if (cortexAnim.rafId) {
        cancelAnimationFrame(cortexAnim.rafId);
        cortexAnim.rafId = 0;
      }
      return;
    }

    card.classList.toggle("is-thinking", isThinking);
    card.classList.toggle("is-sweeping", isSweeping);

    if (typeof s.headPanDeg === "number") {
      cortexAnim.targetPan = s.headPanDeg;
    } else if (cortex && typeof cortex.activePanDeg === "number") {
      cortexAnim.targetPan = cortex.activePanDeg;
    }

    const yellowBadge = el("cortexYellowLedBadge");
    const yellowOn = !!(s.yellowLedThinking || (cortex && cortex.yellowLedActive));
    if (yellowBadge) {
      yellowBadge.classList.toggle("is-breathing", yellowOn);
      yellowBadge.textContent = yellowOn
        ? (isEn() ? "Yellow LED · Pondering" : "黃燈呼吸 · 沉思中")
        : (isEn() ? "LED: Orbit" : "燈光：脈動");
    }

    const sweepsBadge = el("cortexFloorSweepsBadge");
    if (sweepsBadge) {
      const fc = s.floorSweepsCount || 0;
      sweepsBadge.textContent = isEn()
        ? ("Floor sweeps: " + fc)
        : ("地面巡檢：" + fc + " 次");
    }

    if (cortex) {
      if (Array.isArray(cortex.sectors) && cortex.sectors.length > 0) {
        cortexAnim.sectors = cortex.sectors;
      }
      if (typeof cortex.activeSector === "number") {
        cortexAnim.activeSector = cortex.activeSector;
      }
      cortexAnim.focus = typeof cortex.focus === "number" ? cortex.focus : 65;
      cortexAnim.curiosity = typeof cortex.curiosity === "number" ? cortex.curiosity : 72;
      cortexAnim.creativity = typeof cortex.creativity === "number" ? cortex.creativity : 58;
      cortexAnim.novelty = typeof cortex.novelty === "number" ? cortex.novelty : 42;
      cortexAnim.trend = cortex.trend || null;
      const mapCov = typeof cortex.mapCoverage === "number" ? cortex.mapCoverage : 0;

      const postureBadge = el("cortexPostureBadge");
      if (postureBadge) {
        postureBadge.textContent = isSweeping
          ? (isEn() ? "Ground Floor Sweep" : "低頭地面巡檢")
          : localPostureLabel(cortex.posture, cortex.postureLabel);
      }

      const countBadge = el("cortexThoughtCount");
      if (countBadge) {
        const tc = cortex.thoughtCount || 0;
        countBadge.textContent = isEn() ? (tc + " thoughts") : (tc + " 條思緒");
      }

      const stageIdx = typeof cortex.stageIndex === "number" ? cortex.stageIndex : 0;
      const stageCode = cortex.stage || "PERCEIVE";
      const stagePills = card.querySelectorAll("[data-cortex-stage]");
      stagePills.forEach(function (pill, idx) {
        const code = pill.getAttribute("data-cortex-stage");
        pill.classList.toggle("is-active", code === stageCode);
        pill.classList.toggle("is-done", idx < stageIdx);
      });

      const sectorReadout = el("cortexSectorReadout");
      if (sectorReadout) {
        const sec = cortexAnim.sectors[cortexAnim.activeSector];
        const panShow = Math.round(cortexAnim.targetPan);
        if (sec) {
          const sonarBit = sec.sonarCm > 0 ? (" · " + sec.sonarCm + " cm") : "";
          sectorReadout.textContent = localSectorLabel(sec.label) + " · " + panShow + "°" + sonarBit
            + (sec.detail ? (" · " + sec.detail) : "");
        } else {
          sectorReadout.textContent = panShow + "°";
        }
      }

      const headlineText = isSweeping
        ? (s.lastThought || (isEn()
          ? "Bending down smoothly to sweep left and right around my feet for kickable objects!"
          : "平緩低頭讓相機朝向地面，左右巡檢雙腳周圍是否有可踢物品！"))
        : (cortex.headline || s.lastThought || "");
      typewriteHeadline(el("cortexHeadline"), headlineText);

      const hypEl = el("cortexHypothesis");
      if (hypEl && cortex.hypothesis) {
        hypEl.textContent = cortex.hypothesis;
      }

      const setBar = function (valId, barId, pct) {
        const vEl = el(valId);
        const bEl = el(barId);
        const clamped = Math.max(0, Math.min(100, Math.round(pct)));
        if (vEl) vEl.textContent = clamped + "%";
        if (bEl) bEl.style.width = clamped + "%";
      };
      setBar("cortexFocusVal", "cortexFocusBar", cortexAnim.focus);
      setBar("cortexCuriosityVal", "cortexCuriosityBar", cortexAnim.curiosity);
      setBar("cortexCreativityVal", "cortexCreativityBar", cortexAnim.creativity);
      setBar("cortexNoveltyVal", "cortexNoveltyBar", cortexAnim.novelty);
      setBar("cortexMapVal", "cortexMapBar", mapCov);
      drawCortexTrendChart(cortexAnim.trend);
      renderSectorInspector();
    }

    // Live scrolling Mind Stream feed with filter chips
    const feed = el("cortexLiveFeed");
    if (feed) {
      const allEntries = Array.isArray(s.thoughtLog) ? s.thoughtLog : [];
      const flt = cortexAnim.filter || "all";
      const entries = (flt === "all") ? allEntries : allEntries.filter(function (e) {
        return String(e.kind || "").toLowerCase() === flt;
      });
      feed.innerHTML = "";
      if (entries.length === 0) {
        const empty = document.createElement("div");
        empty.className = "cortex-feed-empty";
        empty.textContent = (allEntries.length > 0 && flt !== "all")
          ? (isEn() ? "No thoughts match this filter yet." : "此分類暫無思緒紀錄。")
          : (isEn()
            ? "Turn on Thinking Mode or tap a Neural Spark above to ignite the live Mind Stream."
            : "開啟思維模式或點擊上方神經火花按鈕，即時觀看機械人的思考串流。");
        feed.appendChild(empty);
      } else {
        entries.slice(0, 8).forEach(function (entry) {
          const row = document.createElement("div");
          row.className = "cortex-feed-row kind-" + (entry.kind || "action");
          const tm = document.createElement("span");
          tm.className = "cortex-feed-time";
          tm.textContent = formatClock(entry.timeMs);
          const tag = document.createElement("span");
          tag.className = "cortex-feed-tag";
          tag.textContent = (entry.kind || "mind");
          const txt = document.createElement("span");
          txt.className = "cortex-feed-text";
          txt.textContent = entry.text || "";
          row.appendChild(tm);
          row.appendChild(tag);
          row.appendChild(txt);
          feed.appendChild(row);
        });
      }
    }

    ensureCortexAnimation();
  }

  function refreshAutonomyStatus() {
    if (typeof Alpha2Api === "undefined" || !Alpha2Api.autonomyStatus) return;
    Alpha2Api.autonomyStatus().then(function (res) {
      if (res && res.ok) renderAutonomyState(res);
    }).catch(function () {});
  }

  window.autonomyToggleRoaming = function (enabled) {
    Alpha2Api.autonomyRoamingSet({ enabled: String(!!enabled) }).then(function (res) {
      if (res && res.ok) renderAutonomyState(res);
    });
  };

  window.autonomyToggleThinking = function (enabled) {
    const on = !!enabled;
    const card = el("thinkingCortexCard");
    cortexAnim.thinking = on;
    if (card) {
      card.classList.toggle("is-visible", on);
      card.hidden = !on;
      card.classList.toggle("is-thinking", on);
      if (!on && cortexAnim.rafId) {
        cancelAnimationFrame(cortexAnim.rafId);
        cortexAnim.rafId = 0;
      } else if (on) {
        ensureCortexAnimation();
      }
    }
    Alpha2Api.autonomyThinkingSet({ enabled: String(on) }).then(function (res) {
      if (res && res.ok) renderAutonomyState(res);
    });
  };

  window.autonomyThinkSpark = function (spark) {
    const type = String(spark || "scan");
    const btn = document.querySelector('.cortex-spark-btn[data-spark="' + type + '"]');
    if (btn) {
      btn.classList.add("is-firing");
      setTimeout(function () { btn.classList.remove("is-firing"); }, 650);
    }
    if (typeof api === "function") {
      api("autonomy/think/spark", { spark: type }).then(function (res) {
        if (res && res.ok) renderAutonomyState(res);
        setTimeout(refreshAutonomyStatus, 450);
        setTimeout(refreshAutonomyStatus, 1400);
      }).catch(function () {
        refreshAutonomyStatus();
      });
    }
  };

  window.autonomySetCortexFilter = function (filter) {
    cortexAnim.filter = String(filter || "all").toLowerCase();
    document.querySelectorAll("[data-cortex-filter]").forEach(function (btn) {
      btn.classList.toggle("is-active", btn.getAttribute("data-cortex-filter") === cortexAnim.filter);
    });
    if (autonomyState) renderThinkingCortex(autonomyState);
  };

  window.autonomyClearCortexMemory = function () {
    if (typeof api === "function") {
      api("autonomy/cortex/clear_memory").then(function (res) {
        cortexAnim.selectedSector = -1;
        if (res && res.ok) renderAutonomyState(res);
      }).catch(function () {
        refreshAutonomyStatus();
      });
    }
  };

  window.autonomyExportCortexSnapshot = function () {
    try {
      const snap = {
        exportedAt: new Date().toISOString(),
        cortex: autonomyState && autonomyState.thinkingCortex ? autonomyState.thinkingCortex : null,
        roomMemory: autonomyState && autonomyState.roomMemory ? autonomyState.roomMemory : [],
        thoughtLog: autonomyState && autonomyState.thoughtLog ? autonomyState.thoughtLog : []
      };
      const blob = new Blob([JSON.stringify(snap, null, 2)], { type: "application/json" });
      const url = URL.createObjectURL(blob);
      const a = document.createElement("a");
      a.href = url;
      a.download = "luma-cortex-snapshot.json";
      document.body.appendChild(a);
      a.click();
      document.body.removeChild(a);
      setTimeout(function () { URL.revokeObjectURL(url); }, 1000);
    } catch (e) {}
  };

  function bindRadarInspectorClick() {
    const canvas = el("thinkingRadarCanvas");
    if (!canvas || canvas.dataset.inspectorBound === "1") return;
    canvas.dataset.inspectorBound = "1";
    canvas.style.cursor = "pointer";
    canvas.addEventListener("click", function (ev) {
      const rect = canvas.getBoundingClientRect();
      const x = ((ev.clientX - rect.left) / rect.width) * canvas.width;
      const y = ((ev.clientY - rect.top) / rect.height) * canvas.height;
      const cx = canvas.width * 0.5;
      const cy = canvas.height * 0.72;
      const dx = x - cx;
      const dy = y - cy;
      if (dy > 10) return;
      const ang = Math.atan2(dy, dx);
      const norm = (ang + Math.PI * 0.5) / (Math.PI * 0.36);
      const panEst = 120 + norm * 40;
      let bestIdx = 0;
      let bestDiff = 9999;
      (cortexAnim.sectors || []).forEach(function (s, idx) {
        const d = Math.abs((s.pan || 120) - panEst);
        if (d < bestDiff) { bestDiff = d; bestIdx = idx; }
      });
      cortexAnim.selectedSector = bestIdx;
      renderSectorInspector();
    });
  }

  window.autonomyToggleKickObjects = function (enabled) {
    Alpha2Api.autonomyKickObjectsSet({ enabled: String(!!enabled) }).then(function (res) {
      if (res && res.ok) renderAutonomyState(res);
    });
  };

  window.autonomyKickNow = function (side) {
    Alpha2Api.autonomyKickNow({ side: side || "auto" }).then(function () {
      setTimeout(refreshAutonomyStatus, 450);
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

  window.autonomyToggleLivingIdle = function (enabled) {
    Alpha2Api.autonomyLivingIdleSet({ enabled: String(!!enabled) }).then(function (res) {
      if (res && res.ok) renderAutonomyState(res);
    });
  };

  function renderWallSensorUi(s) {
    if (!s) return;
    let wsMode = (s.wallSensorMode || "sonar").toLowerCase();
    if (wsMode === "both") wsMode = "sonar";
    document.querySelectorAll("[data-wall-sensor]").forEach(function (btn) {
      btn.classList.toggle("is-active", btn.getAttribute("data-wall-sensor") === wsMode);
    });
    const wsReadout = el("autonomyWallSensorReadout");
    if (wsReadout) {
      const en = isEn();
      const sonarText = (typeof s.sonarCm === "number" && s.sonarCm > 0)
        ? (s.sonarCm + " cm") : (en ? "no reading" : "無讀數");
      const pirText = s.pirState === 1
        ? (en ? "triggered" : "觸發")
        : (s.pirState === 0 ? (en ? "clear" : "正常") : (en ? "standby" : "待命"));
      if (wsMode === "pir") {
        wsReadout.textContent = "PIR: " + pirText + " · " + (en ? "Cam" : "相機");
      } else if (wsMode === "camera") {
        wsReadout.textContent = en ? "Camera vision only (Sonar & PIR off)" : "僅相機視覺（聲納與 PIR 已關閉）";
      } else {
        wsReadout.textContent = "Sonar: " + sonarText + " · " + (en ? "Cam" : "相機");
      }
    }
  }

  window.autonomySetWallSensor = function (mode) {
    const clean = String(mode || "sonar").toLowerCase();
    if (!autonomyState) autonomyState = {};
    autonomyState.wallSensorMode = clean;
    if (clean !== "sonar") autonomyState.sonarCm = -1;
    renderWallSensorUi(autonomyState);
    Alpha2Api.autonomyWallSensorSet({ mode: clean }).then(function (res) {
      if (res && res.ok) renderAutonomyState(res);
      else refreshAutonomyStatus();
    }).catch(function () {
      refreshAutonomyStatus();
    });
  };

  window.autonomySetWalkMode = function (mode) {
    let m = String(mode || "fast").toLowerCase();
    // Safe Walk ("slow") is disabled / under construction
    if (m === "slow") return;
    Alpha2Api.walkMode({ mode: m }).then(function () {
      refreshAutonomyStatus();
    }).catch(function () {
      refreshAutonomyStatus();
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

  function setEnrollStatus(msg, isError) {
    const statusEl = el("autonomyEnrollStatus");
    if (!statusEl) return;
    statusEl.textContent = msg || "";
    statusEl.style.color = isError ? "#e05a4f" : "";
    statusEl.style.display = msg ? "block" : "none";
  }

  window.autonomyEnrollPerson = function () {
    const nameEl = el("autonomyEnrollName");
    const noteEl = el("autonomyEnrollNote");
    const btn = el("autonomyEnrollBtn");
    const name = nameEl ? nameEl.value.trim() : "";
    const note = noteEl ? noteEl.value.trim() : "";
    if (!name) {
      if (nameEl) nameEl.focus();
      setEnrollStatus(isEn() ? "Please enter a name first." : "請先輸入名字。", true);
      return;
    }
    if (btn) btn.disabled = true;
    setEnrollStatus(isEn() ? "Capturing face samples…" : "正在擷取臉部樣本…", false);
    Alpha2Api.autonomyPeopleEnroll({ name: name, note: note }).then(function (res) {
      if (res && res.ok) {
        if (nameEl) nameEl.value = "";
        if (noteEl) noteEl.value = "";
        setEnrollStatus(isEn() ? ("Remembered " + name + "!") : ("已記住 " + name + "！"), false);
        renderAutonomyState(res);
      } else {
        const err = (res && res.error) ? res.error
          : (isEn() ? "No face detected — look straight at the camera and try again." : "偵測不到人臉 — 請正對機械人鏡頭再試一次。");
        setEnrollStatus(err, true);
      }
    }).catch(function (e) {
      const err = (e && e.message) ? e.message
        : (isEn() ? "Could not save face sample." : "儲存臉部樣本失敗。");
      setEnrollStatus(err, true);
    }).finally(function () {
      if (btn) btn.disabled = false;
    });
  };

  window.autonomyAddFaceSample = function (name, note, btn) {
    if (!name) return;
    if (btn) btn.disabled = true;
    setEnrollStatus(isEn()
      ? ("Adding face sample for " + name + "… look straight at the camera.")
      : ("正在為 " + name + " 補拍臉部樣本…請正對鏡頭。"), false);
    Alpha2Api.autonomyPeopleEnroll({ name: name, note: note || "" }).then(function (res) {
      if (res && res.ok) {
        setEnrollStatus(isEn() ? ("Updated face samples for " + name + "!") : ("已更新 " + name + " 的臉部樣本！"), false);
        renderAutonomyState(res);
      } else {
        const err = (res && res.error) ? res.error
          : (isEn() ? "No face detected — look straight at the camera and try again." : "偵測不到人臉 — 請正對鏡頭再試一次。");
        setEnrollStatus(err, true);
      }
    }).catch(function (e) {
      const err = (e && e.message) ? e.message
        : (isEn() ? "Could not capture face sample." : "無法擷取臉部樣本。");
      setEnrollStatus(err, true);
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

  function updateSlackenButtons(isSlackened, isPoweringOn) {
    const btns = document.querySelectorAll(".slacken-btn");
    const key = isPoweringOn
      ? "powering_on_btn"
      : (isSlackened ? "power_back_on_btn" : "slacken_servos_btn");
    const fallback = isPoweringOn
      ? (isEn() ? "Checking & Powering On…" : "偵測姿態並起身中…")
      : (isSlackened
        ? (isEn() ? "Power Back On" : "重新上電起身")
        : (isEn() ? "Slacken Servos" : "放鬆所有舵機"));
    const labelText = (typeof t === "function") ? t(key) : fallback;
    btns.forEach(function (btn) {
      btn.classList.toggle("is-power-on", !!(isSlackened || isPoweringOn));
      btn.classList.toggle("is-powering", !!isPoweringOn);
      btn.classList.toggle("is-slackened", false);
      btn.disabled = !!isPoweringOn;
      const span = btn.querySelector(".slacken-label") || btn.querySelector("span");
      if (span) {
        span.setAttribute("data-i18n", key);
        span.textContent = labelText;
      }
    });
  }

  window.onSlackenOrPowerBtnClick = function () {
    if (autonomyState && autonomyState.powerOnInProgress) return;
    if (autonomyState && autonomyState.servosSlackened) {
      window.powerBackOnServos();
    } else {
      window.openSlackenConfirm();
    }
  };

  window.powerBackOnServos = function () {
    updateSlackenButtons(true, true);
    Alpha2Api.servoPowerOn().then(function () {
      setTimeout(refreshAutonomyStatus, 250);
      setTimeout(refreshAutonomyStatus, 1000);
    }).catch(function () {
      refreshAutonomyStatus();
    });
  };

  window.openSlackenConfirm = function () {
    const modal = el("slackenConfirmModal");
    if (!modal) return;
    modal.classList.add("is-open");
    const denyBtn = el("slackenConfirmDenyBtn");
    if (denyBtn) {
      setTimeout(function () { denyBtn.focus(); }, 40);
    }
  };

  window.closeSlackenConfirm = function () {
    const modal = el("slackenConfirmModal");
    if (!modal) return;
    modal.classList.remove("is-open");
  };

  window.confirmSlackenServos = function () {
    const okBtn = el("slackenConfirmOkBtn");
    const denyBtn = el("slackenConfirmDenyBtn");
    if (okBtn) okBtn.disabled = true;
    if (denyBtn) denyBtn.disabled = true;
    Alpha2Api.servoSlacken().then(function () {
      window.closeSlackenConfirm();
      if (autonomyState) autonomyState.servosSlackened = true;
      updateSlackenButtons(true, false);
      if (typeof window.onChoreoGlobalSlackenChanged === "function") {
        window.onChoreoGlobalSlackenChanged(true);
      }
      setTimeout(refreshAutonomyStatus, 250);
    }).catch(function () {
      window.closeSlackenConfirm();
      refreshAutonomyStatus();
    }).finally(function () {
      if (okBtn) okBtn.disabled = false;
      if (denyBtn) denyBtn.disabled = false;
    });
  };

  document.addEventListener("keydown", function (ev) {
    if (ev.key === "Escape") {
      const modal = el("slackenConfirmModal");
      if (modal && modal.classList.contains("is-open")) {
        window.closeSlackenConfirm();
      }
    }
  });

  window.autonomyHandleEvent = function (type, data) {
    if (!data) return;
    if (type === "autonomy_update") {
      renderAutonomyState(data);
    } else if (type === "sonar_obstacle") {
      if (!autonomyState) autonomyState = {};
      if (typeof data.distanceCm === "number") {
        autonomyState.sonarCm = data.distanceCm;
      }
      renderWallSensorUi(autonomyState);
    } else if (type === "alpha2_pir_state") {
      if (!autonomyState) autonomyState = {};
      autonomyState.pirState = data.triggered ? 1 : 0;
      renderWallSensorUi(autonomyState);
    } else if (type === "servo_slackened") {
      if (typeof data.globalSlackened === "boolean" && typeof window.onChoreoGlobalSlackenChanged === "function") {
        window.onChoreoGlobalSlackenChanged(data.globalSlackened);
      }
      refreshAutonomyStatus();
    } else if (type === "ai_vision" || type === "face_recognition"
        || type === "xiaozhi_person_greet" || type === "xiaozhi_state" || type === "xiaozhi_mic_state") {
      refreshAutonomyStatus();
    }
  };

  window.autonomyApplyUiLanguage = function () {
    if (autonomyState) renderAutonomyState(autonomyState);
  };

  window.autonomyInit = function () {
    bindRadarInspectorClick();
    refreshAutonomyStatus();
    if (!autonomyPollTimer) {
      autonomyPollTimer = setInterval(function () {
        if (!document.hidden) refreshAutonomyStatus();
      }, 500);
    }
  };
})();
