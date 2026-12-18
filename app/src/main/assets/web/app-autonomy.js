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
      const who = state && state.lastRecognizedPersonName ? state.lastRecognizedPersonName : "";
      if (who) return en ? ("Keeping eye contact with " + who) : ("正專注注視並跟隨 " + who);
      return en ? "Keeping eye contact & following your face" : "正保持眼神接觸並流暢跟隨你的臉";
    }
    if (p === "STRETCHING") return en ? "Taking a smooth stretch!" : "正在舒服地伸懶腰！";
    if (p === "PONDERING") return en ? "Pausing thoughtfully to ponder" : "正托腮若有所思中";
    if (p === "DELIGHTED") return en ? "Happy bounce!" : "開心地輕輕彈跳！";
    if (p === "FALL_RECOVERING") return en ? "Yielding to Fall Recovery..." : "配合防摔起身中...";
    if (p === "THINKING") return en ? "Inspecting environment in place" : "原地仔細觀察周圍環境中";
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
      const who = state.lastRecognizedPersonName || "";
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

  function sceneLabel(s) {
    const sc = (s.detectedScene || "clear").toLowerCase();
    const who = s.lastRecognizedPersonName || "";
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
    setSwitchUi("autonomyPhotoAiToggle", s.autoPhotoAi !== false);
    setSwitchUi("autonomyAiMicToggle", !!(s.aiConnected || s.aiAutoMode));
    if (typeof s.improvedWalking === "boolean") {
      if (typeof walkImprovedApplyUi === "function") {
        walkImprovedApplyUi(s.improvedWalking);
      } else {
        setSwitchUi("autonomyImprovedWalkToggle", s.improvedWalking);
      }
    }

    const wsMode = (s.wallSensorMode || "sonar").toLowerCase();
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
      } else if (wsMode === "both") {
        wsReadout.textContent = "Sonar: " + sonarText + " · PIR: " + pirText;
      } else if (wsMode === "camera") {
        wsReadout.textContent = en ? "Camera vision only" : "僅相機視覺";
      } else {
        wsReadout.textContent = "Sonar: " + sonarText + " · " + (en ? "Cam" : "相機");
      }
    }

    const wMode = (s.walkMode || "fast").toLowerCase();
    const activeStyle = (s.activeWalkStyle || (wMode === "fast" ? "fast" : "slow")).toLowerCase();
    document.querySelectorAll("[data-walk-mode]").forEach(function (btn) {
      btn.classList.toggle("is-active", btn.getAttribute("data-walk-mode") === wMode);
    });
    const wmReadout = el("autonomyWalkModeReadout");
    if (wmReadout) {
      const en = isEn();
      const tilt = (typeof s.walkTiltDeg === "number") ? s.walkTiltDeg.toFixed(1) + "°" : "";
      const mistakes = s.walkAccelMistakes || 0;
      if (wMode === "fast") {
        wmReadout.textContent = en ? "Fast · Static Loop (no accel)" : "快速 · 純靜態循環";
      } else if (wMode === "cycle") {
        if (activeStyle === "fast") {
          wmReadout.textContent = en ? "Cycle → Fast Static (open)" : "自動 → 快速靜態（空曠）";
        } else {
          const suffix = s.walkAccelActive && tilt ? (" · " + tilt) : "";
          wmReadout.textContent = (en ? "Cycle → Slow Accel" : "自動 → 慢速加速度計") + suffix;
        }
      } else {
        if (s.walkAccelActive) {
          const mTxt = mistakes > 0 ? (en ? (" · " + mistakes + " err") : (" · 偵錯 " + mistakes)) : "";
          wmReadout.textContent = (en ? "Slow · Accel ON" : "慢速 · 加速度計運作中") + (tilt ? (" (" + tilt + ")") : "") + mTxt;
        } else {
          wmReadout.textContent = en ? "Slow · 165ms + Accel ready" : "慢速 · 165ms＋加速度計就緒";
        }
      }
    }

    const restingActive = !!s.servosSlackened
      || s.thinkingPhase === "RESTING"
      || s.thinkingPhase === "SLACKENED"
      || s.thinkingPhase === "BORED_RESTING";
    const socialActive = !restingActive && (s.thinkingPhase === "GREETING_HUMAN"
      || s.thinkingPhase === "LOOKING_UP"
      || !!s.faceLocked
      || !!s.headTiltedUp
      || !!s.lastRecognizedPersonName);

    const orb = el("autonomyOrb");
    if (orb) {
      orb.classList.toggle("resting", restingActive);
      orb.classList.toggle("social", socialActive);
      orb.classList.toggle("thinking", !restingActive && !socialActive && (!!s.thinkingMode || !!s.roamingMode));
      orb.classList.toggle("following", !restingActive && !socialActive && !s.thinkingMode && !s.roamingMode && !!s.followHuman);
    }

    updateSlackenButtons(!!s.servosSlackened, !!s.powerOnInProgress);

    const phaseBadge = el("autonomyPhaseBadge");
    if (phaseBadge) {
      phaseBadge.textContent = phaseLabel(s.thinkingPhase, s);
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
        empty.textContent = isEn() ? "Turn on Thinking Mode to see Luma's moments here." : "開啟思維模式後，這裡會記下 Luma 的片刻。";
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
          ? "Stand in front of Luma, enter a name above, and tap Remember."
          : "站在鏡頭前輸入名字並按「記住」，Luma 下次見到就會請小智打招呼。";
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
            ? (isEn() ? "Face remembered" : "已記住樣貌")
            : (isEn() ? "Saved" : "已儲存"));
          info.appendChild(nm);
          info.appendChild(nt);
          row.appendChild(info);

          const actions = document.createElement("div");
          actions.className = "autonomy-person-actions";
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
      if (s.lastRecognizedPersonName) tags.push({ text: s.lastRecognizedPersonName, kind: "person" });
      else if (s.detectedFaces > 0) tags.push({ text: isEn() ? "Person" : "人類", kind: "person" });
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
    Alpha2Api.autonomyThinkingSet({ enabled: String(!!enabled) }).then(function (res) {
      if (res && res.ok) renderAutonomyState(res);
    });
  };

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

  window.autonomySetWallSensor = function (mode) {
    Alpha2Api.autonomyWallSensorSet({ mode: String(mode || "sonar") }).then(function (res) {
      if (res && res.ok) renderAutonomyState(res);
    }).catch(function () {
      refreshAutonomyStatus();
    });
  };

  window.autonomySetWalkMode = function (mode) {
    Alpha2Api.walkMode({ mode: String(mode || "slow") }).then(function () {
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
    } else if (type === "servo_slackened" || type === "ai_vision" || type === "face_recognition"
        || type === "xiaozhi_person_greet" || type === "xiaozhi_state" || type === "xiaozhi_mic_state") {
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
