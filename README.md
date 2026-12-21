# Luma Control 3.2

> Language: English (this file) | [繁體中文](README_zh-Hant.md)

`com.open.alpha2` (`versionName "beta 8.7"`, `versionCode 9`) is an Android app
for the UBTECH Alpha2 robot. On boot it starts an HTTP + WebSocket server on
port `8888`; open `http://<robot-ip>:8888/` from a browser on the same Wi-Fi for
the full control panel. `/blockly.html` is a block-programming page; `/docs` is
Swagger UI for the OpenAPI spec.

## What's New in Luma Control 3 & 3.2

### Luma Control 3.2
- **Dark theme by default** — boots directly into the obsidian liquid-glass dark
  theme (switchable to the light golden-orange liquid-glass theme from the top
  header menu).
- **Redesigned on-robot app screen** — replaces the old light Open Alpha2 screen
  with a dark liquid-glass **Luma Control 3.2** status screen featuring an
  animated orb emblem, `ONLINE` badge, one-tap `Copy URL` card, and live
  **SONAR / PIR / MODE** tiles refreshing every **0.5 s**.
- **20 new Autonomous Life acts** — expanded the repertoire to **40 acts** with
  **13 extra procedural soundscapes** (27 rendered cues total).
- **Xiaozhi vision & self-take-photo fixes** — fixed photo upload so Xiaozhi can
  actually see captured photos (TLS 1.2 + bundled CA verification for HTTPS,
  plain HTTP allowed for LAN endpoints, synced device/client IDs, 12 s shutter
  budget with preview-frame fallback, and removed duplicate thumbnail resizing
  on manual analysis).
- **Faster wall safety & live sensor switching** — sonar and PIR polling/UI
  refresh upgraded to **0.5 s**, live WebSocket updates when switching sensors,
  stale-sonar recovery, and removed redundant PIR-off serial chatter in Sonar
  mode. Wall sensor options match real hardware: **Sonar + Camera**,
  **PIR + Camera**, or **Camera Only** (no robot carries both Sonar and PIR).
- **Emergency backup & slow-walk backup** — sonar readings **`≤ 30 cm`** trigger
  an immediate **≥ 7 s emergency backup** (bypassing the 3 s hold). Slow-walk
  mode now properly performs the **10 s backup** just like Cycle mode (`5 s` on
  Fast walk).
- **Fall Recovery OFF strictly obeyed** — when Fall Recovery is turned off in
  Status, accelerometer sampling, orientation checks, and `BackStand` /
  `FrontStand` get-up actions are ignored across both Autonomous Life and Power
  Back On.
- **Slacken / Power Back On button colors** — the single toggle button now stays
  red for **Slacken Servos** and green for **Power Back On** in both dark and
  light themes.
- **Legacy PIR broadcast sync** — `com.ubtech.securityCamera.pirStatus` updates
  the live PIR state cleanly.
- **Games tab guard** — the **Boxing** ("Coming Soon") dropdown blocks click,
  keyboard, focus, and programmatic/assistive toggling.
- **Choreograph tab & safety priority hierarchy** — added the **Choreograph**
  tab with an interactive 22-servo SVG map and RAM-only runtime muting. Safety
  authority is strictly enforced: **Slacken Servos** (**Home**) is **#1 priority**
  (cuts torque to all 22 servos immediately and blocks all motion/wakes,
  including low-battery crouch, overheat crouch, charger events, and raw frames,
  until **Home > Power Back On**), and **Choreograph** is **#2 priority**
  (greys out while slackened with a lock banner while remembering previously
  muted servos across slacken/reactivation cycles).
- **Virtual Chess Arena** — full in-browser chess inside **Games** with legal
  rules, 3-level alpha-beta AI, custom SVG pieces, W/D/L tracking, and **20**
  strictly silent physical robot reactions plus yellow breathing thinking LEDs.

### Luma Control 3
- **13-tab liquid-glass control panel** — added **Home** (Autonomous Life
  cockpit), **Games** (**Soccer**, **Chess**, and **Boxing** coming soon), and
  **Choreograph**.
- **Top header preferences menu** — Language (`EN` / `中文`) and Theme
  (`Dark` / `Light`) toggles moved out of Status into the header dropdown.
- **Panel token removed** — no password/token lock screen on boot or browser
  load for instant LAN access.
- **Fast Static default gait** (`105 ms` period) alongside **Cycle** mode and
  **Slow** (`165 ms`, currently marked under construction in the UI).
- **Priority Slacken Servos / Power Back On** button with confirmation modal,
  plus **Fall Slacken (>80°)** in Status.
- **Overheat protection fix** — triggers only on real warning frames
  (`level == 1`) instead of telemetry info frames (`level == 2`).

## Requirements

- Robot: `alpha2_10005` 5-mic (Android 5.1.1) or `alpha2_10002` 2-mic
  (Android 4.4.2); `armeabi-v7a` only. The app reads `ro.hardware.version` and
  picks the matching serial/JNI paths. `minSdk 19` / `targetSdk 22`, installed
  with `adb install` (no Play Store).
- Wiring: chest MCU + head MCU over serial at 115200 baud (`ttyS1`/`ttyS3`;
  2-mic: `ttySAC0`/`ttySAC1`), LEDs and head keys via JNI, head +/- pads on
  `/dev/input/event0`.
- Robot and browser on the same Wi-Fi.

## Security

- **Trusted LAN only** — plain HTTP with no login or panel token required.
  Legacy tokens are automatically cleared on startup; only expose port `8888`
  on a trusted local network.
- Downloads (actions pack, Google TTS APK, Vosk models) and HTTPS camera vision
  uploads use strict TLS (`BundledCaSsl`: system CAs + bundled Mozilla CA list,
  refresh with `scripts/update-cacert.py`), restricted redirects, and zip-slip /
  size-limited extraction. Plain HTTP is allowed for self-hosted LAN vision
  endpoints. If an HTTPS download or upload fails with a certificate error,
  check the robot's clock.
- **Known gap**: Xiaozhi OTA + WebSocket connections still skip certificate
  verification (`XiaozhiTrustAllSsl`).

## Build / install

Temurin JDK 17+, Gradle 9.3.1 (wrapper), AGP 9.1.1, Android SDK (`compileSdk 25`),
NDK `21.4.7075529`, CMake `3.10.2.4988404`. Vosk/JNA AARs are vendored in
`app/libs`, so `--offline` builds need no Maven.

```bash
./gradlew assembleDebug --offline
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb shell am start -n com.open.alpha2/.MainActivity
adb forward tcp:8888 tcp:8888          # optional, to reach the panel over USB
```

Signed with the committed debug key `app/debug.keystore` (password `android`);
uninstall first on a signature mismatch. The app auto-starts on boot. Run
`./gradlew clean assembleDebug --offline` before shipping (incremental builds
bloat the APK). CI (`build-apk.yml`) strips web comments, builds the APK and
uploads `open-alpha2-beta8.7.apk`.

## Control panel (`app/src/main/assets/web/`)

English / Traditional Chinese and Dark (default) / Light liquid-glass themes in
the top header menu; **13 tabs**, live updates over WebSocket.

- **Home (Autonomous Life)** — **Slacken Servos / Power Back On** priority
  toggle (red/green with confirmation modal; **#1 absolute priority** — blocks
  all servo motion and wakes including low-battery crouch, overheat crouch, and
  Experiment overrides until **Power Back On**), Autonomous Life roaming (**40**
  acts with procedural soundscapes), thinking mode, auto-kick objects, follow
  me, periodic look-at-world & face recognition greeting, living idle motion,
  always-listening toggle, walk mode (**Fast** static default, **Cycle**, and
  **Slow** marked under construction in the UI), and wall detection sensor
  (**Sonar + Camera**, **PIR + Camera**, or **Camera Only** — **0.5 s** refresh,
  `60 cm` / `> 3 s` backup, and immediate `≤ 30 cm` **≥ 7 s** emergency backup).
- **Games** — collapsible cards for:
  - **Soccer** (multiplayer PvP marked Coming Soon).
  - **Chess (Virtual Chess Arena)** — complete in-browser chess game played
    against the robot, featuring custom ivory/obsidian SVG pieces, full legal
    move rules (castling, en passant, pawn promotion dialog, check/checkmate,
    stalemate, threefold repetition), side selection (**White**, **Black**, or
    **Random**), three alpha-beta AI difficulty levels (**Casual** depth 1 with
    occasional blunders, **Club** depth 2, **Master** depth 3), move undo,
    resign, new game, algebraic (SAN) move log, captured pieces, and persistent
    **W / D / L** stats. Two independent toggles control robot feedback:
    **Physical Robot Reactions** (triggers **20** strictly silent,
    3D-URDF-verified flat-sole gestures via `games/chess/gesture` for events
    such as start, think, move, captures, check, checkmate, draw, castling, en
    passant, promotion, queen capture, fork threat, and reset — never plays TTS
    or sound effects) and **Yellow Breathing Head LEDs** (`games/chess/led`,
    signifying deep thought while keeping Wi-Fi LED slot `#5` strictly off).
  - **Boxing** (locked, Coming Soon).
- **Status** — volume, device info, sonar chart, PIR alert, accelerometer chart
  with tilt → LED, **Fall Recovery** switch (off = accelerometer & get-up actions
  completely ignored), and **Fall Slacken (>80°)**.
- **Actions** — action list by category, play/stop, speed 0.5–2.0x.
- **Servo** — 22 joints with live drag; live angle read-back
  (`servo/back-angle-all`, `servo/angle`, `servo/angle-restore`); servo
  firmware version/hardware info, ID changer, single-servo firmware flash; IK
  pose sliders (squat/lean/split, kick, side lunge, …). Servos switched off (see
  Experiment) have their sliders hidden here.
- **Choreograph** — interactive front-facing **22-servo SVG body diagram** and
  expandable **Servo Descriptions / ID** card list (showing ID, torque class
  `8kg` / `20kg` / extra, and live status) for instant, **RAM-only runtime
  muting** (`servo/runtime-disable`, resets on reboot/power-off):
  - Tap any servo node or card to instantly cut torque and block all TX/RX to
    that joint until you manually re-enable it or click **Re-enable All**.
  - Multi-servo updates automatically switch from atomic **`cmd 3`** (20-axis
    sync) to sequential **`cmd 5`** packets when any core servo `1–20` is muted,
    so disabled joints receive zero traffic.
  - Shows live **Active / Muted** counts, packet mode badge, muted-servo list,
    and **Experiment-disabled** indicators. Syncs immediately via optimistic UI,
    sequenced state protection, and automatic retries.
  - Respects **#1 Slacken Servos priority**: when **Home > Slacken Servos** is
    active, all servo controls grey out with the banner *"Slacken servos button
    was pressed, reactivate in the Home tab to use Choreograph"*, while
    remembering which servos were muted both during slacken and after **Power
    Back On**.
  - Includes a **Sync** button, a hardware-wiring note, and a **Puppet Mode**
    card (locked, Coming Soon).
- **Gamepad** — Bluetooth pad paired to the robot, or pad/keyboard on the
  browser; editable key mapping (servos, IK, music, LEDs, actions, photo,
  tracking, stop-everything); hold-to-walk forward/back.
- **Speech** — conversation UI, Vosk offline ASR, TTS pickers.
- **Music** — local music (drag-and-drop upload), internet radio, 5-band
  equalizer, random-motion and disco-LED options.
- **LED** — head / eye / mouth presets.
- **Camera** — MJPEG stream, snapshot, hi-res photo, mp4 recording, zoom,
  pan-tilt joystick, mic listening, face tracking, colour tracking and object
  tracking (box a target in the preview; with optional walk-follow). Album lists
  robot photos and mp4 videos (in-browser playback); photos open in a
  zoomable/pannable viewer.
- **Xiaozhi** — AI voice-chat bridge: pairing, connect, text chat, TTS output
  choice, custom OTA/server, per-tool MCP enable/disable, and working vision
  photo analysis.
- **Experiment** — boot-voice mode, resource downloads (Vosk models, actions
  pack, Google TTS APK), ONNX policy card, **servo on/off switch** (default
  1–20 on, 21–22 off; off = servo released first, then no TX/RX at all — API,
  actions, IK, gamepad and reads all skip it; saved across restarts), group
  mirror & multi-robot sync dance, 22-axis servo angle tuner with offset
  backup/restore, servo ID changer, servo firmware upgrade, robot ID changer,
  chest firmware upgrade, and WebSocket event log dock.
- **Blockly** (`blockly.html`) — visual programming over the same API.

Experimental (not yet verified on hardware): ONNX policy playback
(`policy/*`, see [docs/onnx-policy.md](docs/onnx-policy.md)), fall
self-recovery (`fall/*`, off by default, needs the `BackStand`/`FrontStand`
actions), and backward walking.

## Voice

- Offline recognition with Vosk (models on the sdcard or downloaded from the
  Experiment tab; needs API 21+).
- Replies via Android system TTS.
- Local intent matching in 10 languages (zh/en/es/fr/ja/de/it/pt/ko/ru): per
  language 86 action intents, 13 function intents (stop, volume, Bluetooth,
  Wi-Fi, photo, music) and 200 chat intents. Unmatched input gets a fallback
  reply with a random motion (toggle it off via the panel switch or
  `speech/semantic_random_move/set?enabled=false`; explicitly requested actions
  are unaffected). Test without a mic: `speech/semantic_simulate`.
- Head pads: +/- change volume; both together stop everything.

## HTTP API

Single source of truth: `openapi/open-alpha2-openapi.yml` (**295 paths**:
284 under `/api/*`, plus `/upload/*`, `/stream/camera`, `/stream/album`,
`/stream/mic`, `/ws`, `/`, and `/blockly.html`).
`/api/system/*`, `/api/direct/*` and `/api/xiaozhi/*` are separate families;
the browser calls the rest under `/api/alpha2/*`.

Served on the robot: `/docs`, `/openapi.yml`, `/asyncapi.yml`,
`/.well-known/openapi.json`, `/apis.yml`, `/llms.txt`.

`assets/web/api-client.js` (285 typed wrappers) and `McpToolsGenerated.java`
(29 MCP tools) are generated — never hand-edit:

```bash
python scripts/generate-api-client.py          # add --check for drift
python scripts/generate-mcp-tools.py           # add --check for drift
python scripts/check-openapi-drift.py          # code ↔ spec
python scripts/check-api-client-routes.py      # wrapper prefix ↔ route
python scripts/check-spec-copies.py --fix      # web mirrors of the spec
```

## Xiaozhi AI bridge + MCP

Connects the robot to a Xiaozhi backend for open-ended voice chat. Over MCP it
exposes 29 tools: `self.robot.*` (actions, servos, LEDs, speak),
`self.sensors.*` (PIR/sonar), `self.camera.*` (photo, image Q&A) and
`self.media.*` (local music, radio, YouTube Music search / play / favorites).

## Tests and scripts

- JVM unit/e2e tests (no Android needed): `scripts/test-apivalidator.py`
  (app tests + `app/src/e2e`), `test-serialcodec.py`, `test-headkeypoller.py`,
  `test-policy.py`, `test-gaitwalker.py`, `test-living-engine.py`,
  `test-ubx-sync.py`, `test-youtube-music.py`.
- `policy_tool.py` packs a policy for `policy/load`; `ubx_*.py` analyse `.ubx`
  action files; `ubx_to_gait.py` builds `assets/gait/walk_*.json`.
- CI `check-openapi.yml` runs the drift checks, YAML validation, all tests above
  and a `versionName` == spec version check.

## On-device data

- Actions: `/sdcard/actions/` (`<id>.ubx` + music + `actionInfo.txt`). The
  optional pack download replaces it (old one kept as `/sdcard/actions-backup`).
- Music: `/mnt/internal_sd/music`. Photos/video: `/sdcard/DCIM/Alpha2/`.
- Chest firmware staging: `/sdcard/AlphaII_CHEST_kernel.bin` (fresh upload
  required for every flash). Vosk models: sdcard top level.

## Layout

```text
app/                         UI server, API, all centers (com.open.alpha2)
  src/main/assets/web/       control panel + Blockly + generated api-client.js
  src/main/assets/semantic/  10 intent libraries
  src/main/cpp/              easyopus (Opus JNI)
sdk-module/hardware-direct/  serial ports, LED/head-key JNI, wire protocol,
                             .ubx player, gait walker, ONNX policy runner
openapi/                     OpenAPI / AsyncAPI / MCP sync specs
scripts/                     generators, checks, test runners, ubx tools
docs/                        onnx-policy.md, AlphaDeus comparison, legacy-beta3
```

## Known limitations

- Plain HTTP, so browser-microphone talk-back is unavailable (listening to the
  robot mic works).
- No reboot/shutdown (no `REBOOT` permission for a sideloaded app).
- No servo current feedback; the Servo tab shows the command pose plus
  on-demand angle reads. Chest `cmd6` reads briefly relax that servo — use
  `servo/angle-restore` to keep it loaded.
- App polling refreshes sonar/PIR every **0.5 s**, though the chest MCU hardware
  itself updates sonar roughly once per second.
- After a chest firmware flash, power-cycle the robot; the power LED goes
  blue → red → green, and steady green means done.

License: GPL-3.0-only.
