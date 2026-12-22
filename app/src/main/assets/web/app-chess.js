// Open Alpha2 / Luma Control 3.2 — Virtual Chess Arena (app-chess.js)
// Complete legal chess engine + alpha-beta AI + custom SVG pieces + silent robot gestures
// + yellow breathing head LEDs signifying deep thought (NO sound effects!).
(function () {
  "use strict";

  const STORAGE_STATS = "luma_chess_stats_v1";
  const STORAGE_SIDE = "luma_chess_side_v1";
  const STORAGE_DIFF = "luma_chess_diff_v1";
  const STORAGE_GESTURES = "luma_chess_gestures_v1";
  const STORAGE_LED = "luma_chess_led_v1";

  const PIECE_VALUES = { p: 100, n: 320, b: 330, r: 500, q: 900, k: 20000 };
  const FILES = ["a", "b", "c", "d", "e", "f", "g", "h"];

  // Piece-square tables (white perspective, row 0 = rank 8, row 7 = rank 1)
  const PST = {
    p: [
      [0,0,0,0,0,0,0,0],
      [50,50,50,50,50,50,50,50],
      [10,10,20,30,30,20,10,10],
      [5,5,10,27,27,10,5,5],
      [0,0,0,22,22,0,0,0],
      [5,-5,-10,0,0,-10,-5,5],
      [5,10,10,-20,-20,10,10,5],
      [0,0,0,0,0,0,0,0]
    ],
    n: [
      [-50,-40,-30,-30,-30,-30,-40,-50],
      [-40,-20,0,0,0,0,-20,-40],
      [-30,0,10,15,15,10,0,-30],
      [-30,5,15,20,20,15,5,-30],
      [-30,0,15,20,20,15,0,-30],
      [-30,5,10,15,15,10,5,-30],
      [-40,-20,0,5,5,0,-20,-40],
      [-50,-40,-30,-30,-30,-30,-40,-50]
    ],
    b: [
      [-20,-10,-10,-10,-10,-10,-10,-20],
      [-10,0,0,0,0,0,0,-10],
      [-10,0,5,10,10,5,0,-10],
      [-10,5,5,10,10,5,5,-10],
      [-10,0,10,10,10,10,0,-10],
      [-10,10,10,10,10,10,10,-10],
      [-10,5,0,0,0,0,5,-10],
      [-20,-10,-10,-10,-10,-10,-10,-20]
    ],
    r: [
      [0,0,0,0,0,0,0,0],
      [5,10,10,10,10,10,10,5],
      [-5,0,0,0,0,0,0,-5],
      [-5,0,0,0,0,0,0,-5],
      [-5,0,0,0,0,0,0,-5],
      [-5,0,0,0,0,0,0,-5],
      [-5,0,0,0,0,0,0,-5],
      [0,0,0,5,5,0,0,0]
    ],
    q: [
      [-20,-10,-10,-5,-5,-10,-10,-20],
      [-10,0,0,0,0,0,0,-10],
      [-10,0,5,5,5,5,0,-10],
      [-5,0,5,5,5,5,0,-5],
      [0,0,5,5,5,5,0,-5],
      [-10,5,5,5,5,5,0,-10],
      [-10,0,5,0,0,0,0,-10],
      [-20,-10,-10,-5,-5,-10,-10,-20]
    ],
    k: [
      [-30,-40,-40,-50,-50,-40,-40,-30],
      [-30,-40,-40,-50,-50,-40,-40,-30],
      [-30,-40,-40,-50,-50,-40,-40,-30],
      [-30,-40,-40,-50,-50,-40,-40,-30],
      [-20,-30,-30,-40,-40,-30,-30,-20],
      [-10,-20,-20,-20,-20,-20,-20,-10],
      [20,20,0,0,0,0,20,20],
      [20,30,10,0,0,10,30,20]
    ]
  };

  // Crisp custom inline SVG chess pieces (ivory white & obsidian slate with subtle accent stroke)
  function pieceSvg(code) {
    if (!code) return "";
    const isW = code[0] === "w";
    const fill = isW ? "#f8fafc" : "#1e293b";
    const fill2 = isW ? "#e2e8f0" : "#0f172a";
    const stroke = isW ? "#334155" : "#93c5fd";
    const accent = isW ? "#f59e0b" : "#818cf8";
    const t = code[1];
    let body = "";
    if (t === "p") {
      body = '<circle cx="22.5" cy="13.5" r="5.2" fill="' + fill + '" stroke="' + stroke + '" stroke-width="2"/>' +
        '<path d="M16 24c0-3.2 2.9-5.6 6.5-5.6s6.5 2.4 6.5 5.6c0 1.8-.9 3.3-2.3 4.3l2.1 7.2H16.2l2.1-7.2C16.9 27.3 16 25.8 16 24z" fill="' + fill + '" stroke="' + stroke + '" stroke-width="2" stroke-linejoin="round"/>' +
        '<rect x="11.5" y="35.5" width="22" height="4.2" rx="2.1" fill="' + fill2 + '" stroke="' + stroke + '" stroke-width="1.8"/>';
    } else if (t === "r") {
      body = '<path d="M11 10h5v4h4v-4h5v4h4v-4h5v7l-3.5 3.5v11.5l3.5 3.5v4.2H11v-4.2l3.5-3.5V20.5L11 17V10z" fill="' + fill + '" stroke="' + stroke + '" stroke-width="2" stroke-linejoin="round"/>' +
        '<line x1="14" y1="20.5" x2="31" y2="20.5" stroke="' + accent + '" stroke-width="1.5" stroke-opacity="0.7"/>' +
        '<line x1="14" y1="32" x2="31" y2="32" stroke="' + stroke + '" stroke-width="1.6"/>';
    } else if (t === "n") {
      body = '<path d="M12.5 39.7v-4c1.6-2.5 4.2-4.6 4.8-8.8.4-2.8-.6-4.7-1.6-6.2l-3.6 1.8c-1.8.8-3.4-.6-3-2.4l2.1-7.1c1-2.8 4.4-5.2 8.8-5.2h1.2l1.2-3 4.4 3.4c5.1 2.2 7.8 7.9 7.8 15.8v11.7l1.8 4H12.5z" fill="' + fill + '" stroke="' + stroke + '" stroke-width="2" stroke-linejoin="round"/>' +
        '<circle cx="19.5" cy="14.5" r="1.4" fill="' + stroke + '"/>' +
        '<path d="M24 14c3.4 2.3 5.2 6.8 5.2 12.2" fill="none" stroke="' + accent + '" stroke-width="1.5" stroke-linecap="round"/>';
    } else if (t === "b") {
      body = '<circle cx="22.5" cy="8.2" r="2.6" fill="' + accent + '" stroke="' + stroke + '" stroke-width="1.5"/>' +
        '<path d="M22.5 11.2c4.4 3.6 7.5 8.1 7.5 12.7 0 3.7-2.2 6.4-4.7 7.9l2.7 4.2H17l2.7-4.2c-2.5-1.5-4.7-4.2-4.7-7.9 0-4.6 3.1-9.1 7.5-12.7z" fill="' + fill + '" stroke="' + stroke + '" stroke-width="2" stroke-linejoin="round"/>' +
        '<path d="M20 21h5M22.5 18.5v5" stroke="' + stroke + '" stroke-width="1.8" stroke-linecap="round"/>' +
        '<rect x="11" y="35.8" width="23" height="4" rx="2" fill="' + fill2 + '" stroke="' + stroke + '" stroke-width="1.8"/>';
    } else if (t === "q") {
      body = '<path d="M8.5 16l5.5 15h17l5.5-15-8.5 7-5.5-11-5.5 11-8.5-7z" fill="' + fill + '" stroke="' + stroke + '" stroke-width="2" stroke-linejoin="round"/>' +
        '<circle cx="8.5" cy="13.5" r="2.3" fill="' + accent + '" stroke="' + stroke + '" stroke-width="1.4"/>' +
        '<circle cx="22.5" cy="9.5" r="2.6" fill="' + accent + '" stroke="' + stroke + '" stroke-width="1.4"/>' +
        '<circle cx="36.5" cy="13.5" r="2.3" fill="' + accent + '" stroke="' + stroke + '" stroke-width="1.4"/>' +
        '<path d="M13 31h19l2 4.8H11L13 31z" fill="' + fill2 + '" stroke="' + stroke + '" stroke-width="1.8" stroke-linejoin="round"/>' +
        '<rect x="10" y="35.8" width="25" height="4" rx="2" fill="' + fill + '" stroke="' + stroke + '" stroke-width="1.8"/>';
    } else if (t === "k") {
      body = '<path d="M22.5 6.5v7M18.8 9.8h7.4" stroke="' + accent + '" stroke-width="2.4" stroke-linecap="round"/>' +
        '<path d="M14.5 31c-4.2-3.4-6.2-7.5-4.7-11.2 1.3-3.1 4.9-4.5 8.1-2.5 1.8 1.1 3.3 2.7 4.6 4.9 1.3-2.2 2.8-3.8 4.6-4.9 3.2-2 6.8-.6 8.1 2.5 1.5 3.7-.5 7.8-4.7 11.2H14.5z" fill="' + fill + '" stroke="' + stroke + '" stroke-width="2" stroke-linejoin="round"/>' +
        '<path d="M13 31h19l1.8 4.8H11.2L13 31z" fill="' + fill2 + '" stroke="' + stroke + '" stroke-width="1.8" stroke-linejoin="round"/>' +
        '<rect x="10" y="35.8" width="25" height="4" rx="2" fill="' + fill + '" stroke="' + stroke + '" stroke-width="1.8"/>';
    }
    return '<svg class="chess-piece-svg" viewBox="0 0 45 45" aria-hidden="true">' + body + '</svg>';
  }

  function safeT(key, fallback, vars) {
    try {
      if (typeof t === "function") {
        const v = t(key, vars);
        if (v && v !== key) return v;
      }
    } catch (e) {}
    let out = fallback;
    if (vars) {
      Object.keys(vars).forEach(function (k) {
        out = out.replace("{" + k + "}", String(vars[k]));
      });
    }
    return out;
  }

  function el(id) { return document.getElementById(id); }

  function loadJson(key, fallback) {
    try {
      const raw = localStorage.getItem(key);
      return raw ? JSON.parse(raw) : fallback;
    } catch (e) { return fallback; }
  }
  function saveJson(key, val) {
    try { localStorage.setItem(key, JSON.stringify(val)); } catch (e) {}
  }

  // ---- Game State ----
  let state = null;
  let historyStack = [];
  let moveLog = [];
  let selectedSq = null;
  let legalForSelected = [];
  let lastMove = null;
  let pendingPromotion = null;
  let aiThinking = false;
  let aiTimer = 0;
  let sidePref = "w"; // "w", "b", "r"
  let playerColor = "w"; // resolved "w" or "b"
  let difficulty = "club"; // "casual", "club", "master"
  let gesturesEnabled = true;
  let ledEnabled = true;
  let gamesVisible = false;
  let chessCardOpen = false;
  let ledActiveSent = null;
  let ledReqSeq = 0;
  let lastReactionKey = "chess_react_ready";
  let stats = { w: 0, d: 0, l: 0 };
  let gameOver = false;
  let resultReason = "";
  let posCounts = {};

  try {
    sidePref = localStorage.getItem(STORAGE_SIDE) || "w";
    if (sidePref !== "w" && sidePref !== "b" && sidePref !== "r") sidePref = "w";
    difficulty = localStorage.getItem(STORAGE_DIFF) || "club";
    if (difficulty !== "casual" && difficulty !== "club" && difficulty !== "master") difficulty = "club";
    const g = localStorage.getItem(STORAGE_GESTURES);
    gesturesEnabled = g === null ? true : g === "1";
    const l = localStorage.getItem(STORAGE_LED);
    ledEnabled = l === null ? true : l === "1";
    const st = loadJson(STORAGE_STATS, null);
    if (st && typeof st.w === "number") stats = { w: st.w, d: st.d || 0, l: st.l || 0 };
  } catch (e) {}

  function createInitialState() {
    const board = [
      ["br","bn","bb","bq","bk","bb","bn","br"],
      ["bp","bp","bp","bp","bp","bp","bp","bp"],
      [null,null,null,null,null,null,null,null],
      [null,null,null,null,null,null,null,null],
      [null,null,null,null,null,null,null,null],
      [null,null,null,null,null,null,null,null],
      ["wp","wp","wp","wp","wp","wp","wp","wp"],
      ["wr","wn","wb","wq","wk","wb","wn","wr"]
    ];
    return {
      board: board,
      turn: "w",
      castling: { wk: true, wq: true, bk: true, bq: true },
      enPassant: null, // {r, c}
      halfmove: 0,
      fullmove: 1
    };
  }

  function cloneState(s) {
    return {
      board: s.board.map(function (row) { return row.slice(); }),
      turn: s.turn,
      castling: { wk: s.castling.wk, wq: s.castling.wq, bk: s.castling.bk, bq: s.castling.bq },
      enPassant: s.enPassant ? { r: s.enPassant.r, c: s.enPassant.c } : null,
      halfmove: s.halfmove,
      fullmove: s.fullmove
    };
  }

  function stateKey(s) {
    let k = s.turn + "|";
    for (let r = 0; r < 8; r++) {
      for (let c = 0; c < 8; c++) {
        k += s.board[r][c] || ".";
      }
    }
    k += "|" + (s.castling.wk ? "K" : "") + (s.castling.wq ? "Q" : "")
      + (s.castling.bk ? "k" : "") + (s.castling.bq ? "q" : "");
    k += "|" + (s.enPassant ? (s.enPassant.r + "," + s.enPassant.c) : "-");
    return k;
  }

  function inBounds(r, c) { return r >= 0 && r < 8 && c >= 0 && c < 8; }
  function enemy(col) { return col === "w" ? "b" : "w"; }

  function findKing(board, col) {
    const target = col + "k";
    for (let r = 0; r < 8; r++) {
      for (let c = 0; c < 8; c++) {
        if (board[r][c] === target) return { r: r, c: c };
      }
    }
    return null;
  }

  function isSquareAttacked(board, r, c, byColor) {
    // Pawns
    const pDir = byColor === "w" ? 1 : -1;
    const pr = r + pDir;
    if (inBounds(pr, c - 1) && board[pr][c - 1] === byColor + "p") return true;
    if (inBounds(pr, c + 1) && board[pr][c + 1] === byColor + "p") return true;
    // Knights
    const nOff = [[-2,-1],[-2,1],[-1,-2],[-1,2],[1,-2],[1,2],[2,-1],[2,1]];
    for (let i = 0; i < nOff.length; i++) {
      const nr = r + nOff[i][0], nc = c + nOff[i][1];
      if (inBounds(nr, nc) && board[nr][nc] === byColor + "n") return true;
    }
    // King
    for (let dr = -1; dr <= 1; dr++) {
      for (let dc = -1; dc <= 1; dc++) {
        if (dr === 0 && dc === 0) continue;
        const kr = r + dr, kc = c + dc;
        if (inBounds(kr, kc) && board[kr][kc] === byColor + "k") return true;
      }
    }
    // Orthogonal (R / Q)
    const orth = [[-1,0],[1,0],[0,-1],[0,1]];
    for (let i = 0; i < orth.length; i++) {
      let nr = r + orth[i][0], nc = c + orth[i][1];
      while (inBounds(nr, nc)) {
        const pc = board[nr][nc];
        if (pc) {
          if (pc === byColor + "r" || pc === byColor + "q") return true;
          break;
        }
        nr += orth[i][0]; nc += orth[i][1];
      }
    }
    // Diagonal (B / Q)
    const diag = [[-1,-1],[-1,1],[1,-1],[1,1]];
    for (let i = 0; i < diag.length; i++) {
      let nr = r + diag[i][0], nc = c + diag[i][1];
      while (inBounds(nr, nc)) {
        const pc = board[nr][nc];
        if (pc) {
          if (pc === byColor + "b" || pc === byColor + "q") return true;
          break;
        }
        nr += diag[i][0]; nc += diag[i][1];
      }
    }
    return false;
  }

  function isInCheck(s, col) {
    const k = findKing(s.board, col);
    if (!k) return false;
    return isSquareAttacked(s.board, k.r, k.c, enemy(col));
  }

  function applyMoveRaw(s, m) {
    const ns = cloneState(s);
    const b = ns.board;
    const piece = b[m.fr][m.fc];
    const col = piece[0];
    const type = piece[1];
    const captured = m.ep ? b[m.fr][m.tc] : b[m.tr][m.tc];

    b[m.fr][m.fc] = null;
    if (m.ep) b[m.fr][m.tc] = null;
    b[m.tr][m.tc] = m.promo ? (col + m.promo) : piece;

    // Castling rook move
    if (m.castle === "K") {
      b[m.tr][5] = b[m.tr][7];
      b[m.tr][7] = null;
    } else if (m.castle === "Q") {
      b[m.tr][3] = b[m.tr][0];
      b[m.tr][0] = null;
    }

    // Update castling rights
    if (piece === "wk") { ns.castling.wk = false; ns.castling.wq = false; }
    if (piece === "bk") { ns.castling.bk = false; ns.castling.bq = false; }
    if ((m.fr === 7 && m.fc === 7) || (m.tr === 7 && m.tc === 7)) ns.castling.wk = false;
    if ((m.fr === 7 && m.fc === 0) || (m.tr === 7 && m.tc === 0)) ns.castling.wq = false;
    if ((m.fr === 0 && m.fc === 7) || (m.tr === 0 && m.tc === 7)) ns.castling.bk = false;
    if ((m.fr === 0 && m.fc === 0) || (m.tr === 0 && m.tc === 0)) ns.castling.bq = false;

    // En passant square
    if (type === "p" && Math.abs(m.tr - m.fr) === 2) {
      ns.enPassant = { r: (m.fr + m.tr) / 2, c: m.fc };
    } else {
      ns.enPassant = null;
    }

    ns.halfmove = (type === "p" || captured) ? 0 : (s.halfmove + 1);
    if (col === "b") ns.fullmove = s.fullmove + 1;
    ns.turn = enemy(col);
    return { state: ns, captured: captured, piece: piece };
  }

  function genPseudoMoves(s, col) {
    const b = s.board;
    const moves = [];
    const opp = enemy(col);
    const pDir = col === "w" ? -1 : 1;
    const startRow = col === "w" ? 6 : 1;
    const promoRow = col === "w" ? 0 : 7;

    for (let r = 0; r < 8; r++) {
      for (let c = 0; c < 8; c++) {
        const pc = b[r][c];
        if (!pc || pc[0] !== col) continue;
        const type = pc[1];

        if (type === "p") {
          const r1 = r + pDir;
          if (inBounds(r1, c) && !b[r1][c]) {
            if (r1 === promoRow) {
              ["q","r","b","n"].forEach(function (pr) {
                moves.push({ fr: r, fc: c, tr: r1, tc: c, promo: pr });
              });
            } else {
              moves.push({ fr: r, fc: c, tr: r1, tc: c });
              const r2 = r + pDir * 2;
              if (r === startRow && !b[r2][c]) {
                moves.push({ fr: r, fc: c, tr: r2, tc: c });
              }
            }
          }
          [-1, 1].forEach(function (dc) {
            const nc = c + dc;
            if (!inBounds(r1, nc)) return;
            const target = b[r1][nc];
            if (target && target[0] === opp) {
              if (r1 === promoRow) {
                ["q","r","b","n"].forEach(function (pr) {
                  moves.push({ fr: r, fc: c, tr: r1, tc: nc, promo: pr, capture: true });
                });
              } else {
                moves.push({ fr: r, fc: c, tr: r1, tc: nc, capture: true });
              }
            } else if (s.enPassant && s.enPassant.r === r1 && s.enPassant.c === nc) {
              moves.push({ fr: r, fc: c, tr: r1, tc: nc, ep: true, capture: true });
            }
          });
        } else if (type === "n") {
          const nOff = [[-2,-1],[-2,1],[-1,-2],[-1,2],[1,-2],[1,2],[2,-1],[2,1]];
          for (let i = 0; i < nOff.length; i++) {
            const nr = r + nOff[i][0], nc = c + nOff[i][1];
            if (!inBounds(nr, nc)) continue;
            const target = b[nr][nc];
            if (!target || target[0] === opp) {
              moves.push({ fr: r, fc: c, tr: nr, tc: nc, capture: !!target });
            }
          }
        } else if (type === "b" || type === "r" || type === "q") {
          const dirs = [];
          if (type === "b" || type === "q") dirs.push([-1,-1],[-1,1],[1,-1],[1,1]);
          if (type === "r" || type === "q") dirs.push([-1,0],[1,0],[0,-1],[0,1]);
          for (let i = 0; i < dirs.length; i++) {
            let nr = r + dirs[i][0], nc = c + dirs[i][1];
            while (inBounds(nr, nc)) {
              const target = b[nr][nc];
              if (!target) {
                moves.push({ fr: r, fc: c, tr: nr, tc: nc });
              } else {
                if (target[0] === opp) {
                  moves.push({ fr: r, fc: c, tr: nr, tc: nc, capture: true });
                }
                break;
              }
              nr += dirs[i][0]; nc += dirs[i][1];
            }
          }
        } else if (type === "k") {
          for (let dr = -1; dr <= 1; dr++) {
            for (let dc = -1; dc <= 1; dc++) {
              if (dr === 0 && dc === 0) continue;
              const nr = r + dr, nc = c + dc;
              if (!inBounds(nr, nc)) continue;
              const target = b[nr][nc];
              if (!target || target[0] === opp) {
                moves.push({ fr: r, fc: c, tr: nr, tc: nc, capture: !!target });
              }
            }
          }
          // Castling
          const homeR = col === "w" ? 7 : 0;
          if (r === homeR && c === 4 && !isSquareAttacked(b, homeR, 4, opp)) {
            if ((col === "w" ? s.castling.wk : s.castling.bk)
              && !b[homeR][5] && !b[homeR][6]
              && b[homeR][7] === col + "r"
              && !isSquareAttacked(b, homeR, 5, opp)
              && !isSquareAttacked(b, homeR, 6, opp)) {
              moves.push({ fr: homeR, fc: 4, tr: homeR, tc: 6, castle: "K" });
            }
            if ((col === "w" ? s.castling.wq : s.castling.bq)
              && !b[homeR][3] && !b[homeR][2] && !b[homeR][1]
              && b[homeR][0] === col + "r"
              && !isSquareAttacked(b, homeR, 3, opp)
              && !isSquareAttacked(b, homeR, 2, opp)) {
              moves.push({ fr: homeR, fc: 4, tr: homeR, tc: 2, castle: "Q" });
            }
          }
        }
      }
    }
    return moves;
  }

  function genLegalMoves(s, col) {
    const pseudo = genPseudoMoves(s, col || s.turn);
    const legal = [];
    const c = col || s.turn;
    for (let i = 0; i < pseudo.length; i++) {
      const res = applyMoveRaw(s, pseudo[i]);
      if (!isInCheck(res.state, c)) legal.push(pseudo[i]);
    }
    return legal;
  }

  function toSan(sBefore, m, sAfter, captured) {
    if (m.castle === "K") return "O-O" + sanSuffix(sAfter);
    if (m.castle === "Q") return "O-O-O" + sanSuffix(sAfter);
    const piece = sBefore.board[m.fr][m.fc];
    const type = piece[1].toUpperCase();
    let san = "";
    if (type === "P") {
      if (captured) san += FILES[m.fc] + "x";
    } else {
      san += type;
      // Basic disambiguation
      const others = genLegalMoves(sBefore, piece[0]).filter(function (o) {
        return o.tr === m.tr && o.tc === m.tc && (o.fr !== m.fr || o.fc !== m.fc)
          && sBefore.board[o.fr][o.fc] === piece;
      });
      if (others.length > 0) {
        const sameFile = others.some(function (o) { return o.fc === m.fc; });
        if (!sameFile) san += FILES[m.fc];
        else san += (8 - m.fr);
      }
      if (captured) san += "x";
    }
    san += FILES[m.tc] + (8 - m.tr);
    if (m.promo) san += "=" + m.promo.toUpperCase();
    san += sanSuffix(sAfter);
    return san;
  }

  function sanSuffix(sAfter) {
    if (!isInCheck(sAfter, sAfter.turn)) return "";
    return genLegalMoves(sAfter, sAfter.turn).length === 0 ? "#" : "+";
  }

  // ---- AI Evaluation & Alpha-Beta Search ----
  function evalBoard(s) {
    let score = 0;
    const b = s.board;
    for (let r = 0; r < 8; r++) {
      for (let c = 0; c < 8; c++) {
        const pc = b[r][c];
        if (!pc) continue;
        const col = pc[0];
        const t = pc[1];
        const pstRow = col === "w" ? r : (7 - r);
        const val = PIECE_VALUES[t] + PST[t][pstRow][c];
        score += col === "w" ? val : -val;
      }
    }
    return score;
  }

  function scoreMoveOrder(s, m) {
    let sc = 0;
    if (m.capture) {
      const victim = m.ep ? s.board[m.fr][m.tc] : s.board[m.tr][m.tc];
      const attacker = s.board[m.fr][m.fc];
      sc += 1000 + (victim ? PIECE_VALUES[victim[1]] : 0) - (attacker ? PIECE_VALUES[attacker[1]] / 10 : 0);
    }
    if (m.promo) sc += 900 + PIECE_VALUES[m.promo];
    if (m.castle) sc += 80;
    return sc;
  }

  function alphabeta(s, depth, alpha, beta, maximizing) {
    const moves = genLegalMoves(s, s.turn);
    if (moves.length === 0) {
      if (isInCheck(s, s.turn)) {
        return maximizing ? (-99000 - depth * 10) : (99000 + depth * 10);
      }
      return 0; // stalemate
    }
    if (depth === 0) return evalBoard(s);

    moves.sort(function (a, b) { return scoreMoveOrder(s, b) - scoreMoveOrder(s, a); });

    if (maximizing) {
      let best = -1e9;
      for (let i = 0; i < moves.length; i++) {
        const ns = applyMoveRaw(s, moves[i]).state;
        const v = alphabeta(ns, depth - 1, alpha, beta, false);
        if (v > best) best = v;
        if (v > alpha) alpha = v;
        if (beta <= alpha) break;
      }
      return best;
    } else {
      let best = 1e9;
      for (let i = 0; i < moves.length; i++) {
        const ns = applyMoveRaw(s, moves[i]).state;
        const v = alphabeta(ns, depth - 1, alpha, beta, true);
        if (v < best) best = v;
        if (v < beta) beta = v;
        if (beta <= alpha) break;
      }
      return best;
    }
  }

  function pickAiMove(s) {
    const moves = genLegalMoves(s, s.turn);
    if (moves.length === 0) return null;
    if (difficulty === "casual" && Math.random() < 0.28) {
      return moves[Math.floor(Math.random() * moves.length)];
    }
    const depth = difficulty === "master" ? 3 : (difficulty === "club" ? 2 : 1);
    const maximizing = s.turn === "w";
    moves.sort(function (a, b) { return scoreMoveOrder(s, b) - scoreMoveOrder(s, a); });

    let bestScore = maximizing ? -1e9 : 1e9;
    let bestMoves = [];
    for (let i = 0; i < moves.length; i++) {
      const ns = applyMoveRaw(s, moves[i]).state;
      const v = alphabeta(ns, depth - 1, -1e9, 1e9, !maximizing) + (Math.random() * 6 - 3);
      if (maximizing ? (v > bestScore) : (v < bestScore)) {
        bestScore = v;
        bestMoves = [moves[i]];
      } else if (Math.abs(v - bestScore) <= 4) {
        bestMoves.push(moves[i]);
      }
    }
    return bestMoves[Math.floor(Math.random() * bestMoves.length)] || moves[0];
  }

  // ---- Robot Silent Gesture & Yellow Breathing Head LED Helpers ----
  function isChessCardActive() {
    const card = el("chessArenaCard");
    return !!(gamesVisible && (card ? card.open : chessCardOpen));
  }

  function syncChessLed(wantOn, forceSend) {
    const shouldBeOn = !!(wantOn && isChessCardActive() && ledEnabled && !gameOver);
    if (!forceSend && shouldBeOn === ledActiveSent) return;
    const seq = ++ledReqSeq;
    const ledFn = (typeof Alpha2Api !== "undefined" && typeof Alpha2Api.gamesChessLed === "function")
      ? function () { return Alpha2Api.gamesChessLed({ enabled: shouldBeOn ? "true" : "false" }); }
      : (typeof api === "function" ? function () { return api("games/chess/led", { enabled: shouldBeOn ? "true" : "false" }); } : null);
    if (!ledFn) {
      ledActiveSent = null;
      return;
    }
    ledFn().then(function (res) {
      if (seq !== ledReqSeq) return;
      if (res && res.ok && !!res.enabled === shouldBeOn) {
        ledActiveSent = shouldBeOn;
      } else {
        ledActiveSent = null;
      }
    }).catch(function () {
      if (seq === ledReqSeq) ledActiveSent = null;
    });
  }

  function showReactionNotice(text) {
    const node = el("chessRobotReaction");
    if (node) node.textContent = safeT("chess_reaction_prefix", "Your Robot's Reaction: ") + text;
  }

  function sendRobotGesture(eventName) {
    if (!gesturesEnabled) return;
    const params = {
      event: eventName,
      led: (ledEnabled && isChessCardActive() && !gameOver) ? "true" : "false"
    };
    const gestureFn = (typeof Alpha2Api !== "undefined" && typeof Alpha2Api.gamesChessGesture === "function")
      ? function () { return Alpha2Api.gamesChessGesture(params); }
      : (typeof api === "function" ? function () { return api("games/chess/gesture", params); } : null);
    if (!gestureFn) return;
    gestureFn().then(function (res) {
      if (!res || !res.ok) return;
      if (res.queued === false) {
        if (res.slackened) {
          showReactionNotice("Servos are slackened — tap Power Back On for gestures.");
        } else if (res.locked) {
          showReactionNotice("Low battery motion lock — gestures paused.");
        } else if (res.busy) {
          showReactionNotice("Robot is busy finishing another action.");
        } else if (res.recovering) {
          showReactionNotice("Robot is recovering balance — gestures paused.");
        }
      }
    }).catch(function () {});
  }

  function formatReactionText(key) {
    const prefix = safeT("chess_reaction_prefix", "Your Robot's Reaction: ");
    const desc = safeT(key, "");
    return prefix + desc;
  }

  function setReaction(key) {
    lastReactionKey = key;
    const node = el("chessRobotReaction");
    if (node) node.textContent = formatReactionText(key);
  }

  // ---- Captured Pieces & Material ----
  function computeCaptures() {
    const start = { p: 8, n: 2, b: 2, r: 2, q: 1 };
    const counts = { w: { p:0,n:0,b:0,r:0,q:0 }, b: { p:0,n:0,b:0,r:0,q:0 } };
    for (let r = 0; r < 8; r++) {
      for (let c = 0; c < 8; c++) {
        const pc = state.board[r][c];
        if (!pc || pc[1] === "k") continue;
        counts[pc[0]][pc[1]]++;
      }
    }
    const wLost = [], bLost = [];
    let wMat = 0, bMat = 0;
    ["q","r","b","n","p"].forEach(function (t) {
      wMat += counts.w[t] * PIECE_VALUES[t];
      bMat += counts.b[t] * PIECE_VALUES[t];
      for (let i = 0; i < Math.max(0, start[t] - counts.w[t]); i++) wLost.push("w" + t);
      for (let i = 0; i < Math.max(0, start[t] - counts.b[t]); i++) bLost.push("b" + t);
    });
    return { wLost: wLost, bLost: bLost, adv: Math.round((wMat - bMat) / 100) };
  }

  // ---- Rendering ----
  function renderBoard() {
    const grid = el("chessBoard");
    if (!grid || !state) return;
    grid.innerHTML = "";
    const flipped = playerColor === "b";
    const inChkCol = isInCheck(state, state.turn) ? state.turn : null;
    const legalTargets = {};
    legalForSelected.forEach(function (m) {
      legalTargets[m.tr + "," + m.tc] = m;
    });

    for (let vr = 0; vr < 8; vr++) {
      for (let vc = 0; vc < 8; vc++) {
        const r = flipped ? (7 - vr) : vr;
        const c = flipped ? (7 - vc) : vc;
        const sq = document.createElement("button");
        sq.type = "button";
        const isLight = (r + c) % 2 === 0;
        sq.className = "chess-sq " + (isLight ? "is-light" : "is-dark");
        sq.setAttribute("data-r", r);
        sq.setAttribute("data-c", c);
        sq.setAttribute("aria-label", FILES[c] + (8 - r));

        if (selectedSq && selectedSq.r === r && selectedSq.c === c) {
          sq.classList.add("is-selected");
        }
        if (lastMove && ((lastMove.fr === r && lastMove.fc === c) || (lastMove.tr === r && lastMove.tc === c))) {
          sq.classList.add("is-last");
        }
        const pc = state.board[r][c];
        if (pc && inChkCol && pc === inChkCol + "k") {
          sq.classList.add("is-check");
        }
        const lm = legalTargets[r + "," + c];
        if (lm) {
          sq.classList.add(pc || lm.ep ? "is-capture" : "is-legal");
        }

        // Edge coordinates
        if (vc === 0) {
          const rankLbl = document.createElement("span");
          rankLbl.className = "chess-coord chess-coord-rank";
          rankLbl.textContent = String(8 - r);
          sq.appendChild(rankLbl);
        }
        if (vr === 7) {
          const fileLbl = document.createElement("span");
          fileLbl.className = "chess-coord chess-coord-file";
          fileLbl.textContent = FILES[c];
          sq.appendChild(fileLbl);
        }

        if (pc) {
          const wrap = document.createElement("span");
          wrap.className = "chess-piece-wrap";
          wrap.innerHTML = pieceSvg(pc);
          sq.appendChild(wrap);
        }

        sq.onclick = function () { onSquareClick(r, c); };
        grid.appendChild(sq);
      }
    }
  }

  function renderHud() {
    if (!state) return;
    const statusEl = el("chessStatusText");
    const robotCol = enemy(playerColor);
    const inChk = isInCheck(state, state.turn);

    if (statusEl) {
      if (gameOver) {
        statusEl.textContent = resultReason;
      } else if (aiThinking) {
        statusEl.textContent = safeT("chess_status_thinking", "Robot's turn — Thinking…");
      } else if (state.turn === playerColor) {
        statusEl.textContent = inChk
          ? safeT("chess_status_your_check", "Your turn — Check!")
          : safeT("chess_status_your_turn", "Your turn");
      } else {
        statusEl.textContent = inChk
          ? safeT("chess_status_robot_check", "Robot's turn — Check!")
          : safeT("chess_status_robot_turn", "Robot's turn");
      }
    }

    // Active buttons
    document.querySelectorAll("[data-chess-side]").forEach(function (b) {
      b.classList.toggle("is-active", b.getAttribute("data-chess-side") === sidePref);
    });
    document.querySelectorAll("[data-chess-diff]").forEach(function (b) {
      b.classList.toggle("is-active", b.getAttribute("data-chess-diff") === difficulty);
    });

    const gChk = el("chessGesturesToggle");
    if (gChk) gChk.checked = gesturesEnabled;
    const lChk = el("chessLedToggle");
    if (lChk) lChk.checked = ledEnabled;

    const undoBtn = el("chessUndoBtn");
    if (undoBtn) undoBtn.disabled = historyStack.length === 0 || aiThinking;
    const resignBtn = el("chessResignBtn");
    if (resignBtn) resignBtn.disabled = gameOver;

    // Captures
    const cap = computeCaptures();
    const topCap = el("chessCapturesTop");
    const botCap = el("chessCapturesBottom");
    const topPieces = robotCol === "w" ? cap.bLost : cap.wLost;
    const botPieces = playerColor === "w" ? cap.bLost : cap.wLost;
    if (topCap) {
      topCap.innerHTML = topPieces.map(pieceSvg).join("");
      const advRobot = robotCol === "w" ? cap.adv : -cap.adv;
      if (advRobot > 0) topCap.insertAdjacentHTML("beforeend", '<span class="chess-mat-adv">+' + advRobot + '</span>');
    }
    if (botCap) {
      botCap.innerHTML = botPieces.map(pieceSvg).join("");
      const advPlayer = playerColor === "w" ? cap.adv : -cap.adv;
      if (advPlayer > 0) botCap.insertAdjacentHTML("beforeend", '<span class="chess-mat-adv">+' + advPlayer + '</span>');
    }

    // Stats
    const stEl = el("chessStatsLine");
    if (stEl) {
      stEl.textContent = safeT("chess_stats_fmt", "W {w} · D {d} · L {l}", stats);
    }

    // Move log
    const logEl = el("chessMoveLog");
    if (logEl) {
      if (moveLog.length === 0) {
        logEl.innerHTML = '<div class="chess-log-empty">' + safeT("chess_log_empty", "Make a move to begin.") + '</div>';
      } else {
        let html = "";
        for (let i = 0; i < moveLog.length; i += 2) {
          const num = (i / 2) + 1;
          html += '<div class="chess-log-row"><span class="chess-log-num">' + num + '.</span>'
            + '<span class="chess-log-san">' + moveLog[i] + '</span>'
            + '<span class="chess-log-san">' + (moveLog[i + 1] || "") + '</span></div>';
        }
        logEl.innerHTML = html;
        logEl.scrollTop = logEl.scrollHeight;
      }
    }

    const rEl = el("chessRobotReaction");
    if (rEl) rEl.textContent = formatReactionText(lastReactionKey);
  }

  function renderAll() {
    renderBoard();
    renderHud();
  }

  // ---- Move Execution & Outcomes ----
  function checkGameEnd() {
    const legal = genLegalMoves(state, state.turn);
    const inChk = isInCheck(state, state.turn);
    const key = stateKey(state);
    if (legal.length === 0) {
      gameOver = true;
      if (inChk) {
        const winner = enemy(state.turn);
        if (winner === playerColor) {
          resultReason = safeT("chess_result_win", "Checkmate — You win!");
          stats.w++;
          setReaction("chess_react_player_win");
          sendRobotGesture("player_checkmate");
        } else {
          resultReason = safeT("chess_result_lose", "Checkmate — Robot wins!");
          stats.l++;
          setReaction("chess_react_robot_win");
          sendRobotGesture("robot_checkmate");
        }
      } else {
        resultReason = safeT("chess_result_stalemate", "Draw by stalemate.");
        stats.d++;
        setReaction("chess_react_draw");
        sendRobotGesture("draw");
      }
      saveJson(STORAGE_STATS, stats);
      syncChessLed(false);
      return true;
    }
    if (state.halfmove >= 100 || (posCounts[key] || 0) >= 3) {
      gameOver = true;
      resultReason = state.halfmove >= 100
        ? safeT("chess_result_50", "Draw (50-move rule).")
        : safeT("chess_result_rep", "Draw (threefold repetition).");
      stats.d++;
      saveJson(STORAGE_STATS, stats);
      setReaction("chess_react_draw");
      sendRobotGesture("draw");
      syncChessLed(false);
      return true;
    }
    return false;
  }

  function commitMove(m, byRobot) {
    historyStack.push({
      state: cloneState(state),
      lastMove: lastMove,
      moveLogLen: moveLog.length,
      posCounts: Object.assign({}, posCounts)
    });
    const before = state;
    const res = applyMoveRaw(before, m);
    const san = toSan(before, m, res.state, res.captured);
    state = res.state;
    lastMove = { fr: m.fr, fc: m.fc, tr: m.tr, tc: m.tc };
    moveLog.push(san);
    const k = stateKey(state);
    posCounts[k] = (posCounts[k] || 0) + 1;
    selectedSq = null;
    legalForSelected = [];

    const ended = checkGameEnd();
    if (!ended) {
      const nowCheck = isInCheck(state, state.turn);
      const capType = res.captured ? res.captured[1] : "";
      const capInfo = computeCaptures();
      const robotCol = enemy(playerColor);
      const robotAdv = robotCol === "w" ? capInfo.adv : -capInfo.adv;
      const ply = moveLog.length;

      if (m.castle) {
        setReaction("chess_react_castle");
        sendRobotGesture("castle");
      } else if (m.ep) {
        setReaction("chess_react_en_passant");
        sendRobotGesture("en_passant");
      } else if (m.promo) {
        setReaction("chess_react_promotion");
        sendRobotGesture("promotion");
      } else if (capType === "q") {
        setReaction("chess_react_queen_capture");
        sendRobotGesture("queen_capture");
      } else if (byRobot) {
        if (res.captured) {
          if (robotAdv >= 3) {
            setReaction("chess_react_confident_flex");
            sendRobotGesture("confident_flex");
          } else {
            setReaction("chess_react_robot_capture");
            sendRobotGesture("robot_capture");
          }
        } else if (nowCheck) {
          setReaction("chess_react_check");
          sendRobotGesture("check");
        } else if (ply % 8 === 0) {
          setReaction("chess_react_stretch_focus");
          sendRobotGesture("stretch_focus");
        } else {
          setReaction("chess_react_robot_move");
          sendRobotGesture("move");
        }
      } else {
        if (res.captured) {
          if (capType === "r" || capType === "b" || capType === "n") {
            if (robotAdv <= -2) {
              setReaction("chess_react_facepalm");
              sendRobotGesture("facepalm");
            } else {
              setReaction("chess_react_clap_respect");
              sendRobotGesture("clap_respect");
            }
          } else {
            setReaction("chess_react_player_capture");
            sendRobotGesture("player_capture");
          }
        } else if (nowCheck) {
          setReaction("chess_react_fork_threat");
          sendRobotGesture("fork_threat");
        } else if (ply <= 4 || ply % 6 === 0) {
          setReaction("chess_react_curious_peek");
          sendRobotGesture("curious_peek");
        } else {
          setReaction("chess_react_thinking");
          sendRobotGesture("think");
        }
      }
    }
    renderAll();

    if (!ended && state.turn !== playerColor) {
      scheduleAiMove();
    }
  }

  function scheduleAiMove() {
    if (aiTimer) clearTimeout(aiTimer);
    aiThinking = true;
    renderHud();
    const delayMs = gesturesEnabled ? 1200 : 520;
    aiTimer = setTimeout(function () {
      aiTimer = 0;
      if (gameOver || !state || state.turn === playerColor) {
        aiThinking = false;
        renderHud();
        return;
      }
      const mv = pickAiMove(state);
      aiThinking = false;
      if (mv) commitMove(mv, true);
      else { checkGameEnd(); renderAll(); }
    }, delayMs);
  }

  function onSquareClick(r, c) {
    if (gameOver || aiThinking || pendingPromotion) return;
    if (!state || state.turn !== playerColor) return;

    // Check if clicking a legal destination
    const candidates = legalForSelected.filter(function (m) { return m.tr === r && m.tc === c; });
    if (candidates.length > 0) {
      if (candidates.some(function (m) { return !!m.promo; })) {
        openPromotionModal(candidates);
        return;
      }
      commitMove(candidates[0], false);
      return;
    }

    const pc = state.board[r][c];
    if (pc && pc[0] === playerColor) {
      selectedSq = { r: r, c: c };
      legalForSelected = genLegalMoves(state, playerColor).filter(function (m) {
        return m.fr === r && m.fc === c;
      });
    } else {
      selectedSq = null;
      legalForSelected = [];
    }
    renderBoard();
  }

  function openPromotionModal(candidates) {
    pendingPromotion = candidates;
    const modal = el("chessPromoModal");
    const box = el("chessPromoChoices");
    if (!modal || !box) {
      commitMove(candidates[0], false);
      pendingPromotion = null;
      return;
    }
    box.innerHTML = "";
    ["q", "r", "b", "n"].forEach(function (pr) {
      const mv = candidates.find(function (m) { return m.promo === pr; });
      if (!mv) return;
      const btn = document.createElement("button");
      btn.type = "button";
      btn.className = "chess-promo-btn";
      btn.innerHTML = pieceSvg(playerColor + pr);
      btn.onclick = function () {
        modal.hidden = true;
        pendingPromotion = null;
        commitMove(mv, false);
      };
      box.appendChild(btn);
    });
    modal.hidden = false;
  }

  // ---- Public Controls ----
  window.chessSelectSide = function (side) {
    if (side !== "w" && side !== "b" && side !== "r") return;
    sidePref = side;
    try { localStorage.setItem(STORAGE_SIDE, side); } catch (e) {}
    window.chessNewGame();
  };

  window.chessSelectDifficulty = function (diff) {
    if (diff !== "casual" && diff !== "club" && diff !== "master") return;
    difficulty = diff;
    try { localStorage.setItem(STORAGE_DIFF, diff); } catch (e) {}
    renderHud();
  };

  window.chessToggleGestures = function (on) {
    gesturesEnabled = !!on;
    try { localStorage.setItem(STORAGE_GESTURES, gesturesEnabled ? "1" : "0"); } catch (e) {}
    if (gesturesEnabled && isChessCardActive() && !gameOver) {
      sendRobotGesture("curious_peek");
    }
  };

  window.chessToggleLed = function (on) {
    ledEnabled = !!on;
    try { localStorage.setItem(STORAGE_LED, ledEnabled ? "1" : "0"); } catch (e) {}
    syncChessLed(ledEnabled, true);
    renderHud();
  };

  window.chessUndoMove = function () {
    if (aiThinking || historyStack.length === 0) return;
    // Pop AI reply + player move when possible
    let steps = (state.turn === playerColor && historyStack.length >= 2) ? 2 : 1;
    let snap = null;
    while (steps > 0 && historyStack.length > 0) {
      snap = historyStack.pop();
      steps--;
    }
    if (!snap) return;
    state = snap.state;
    lastMove = snap.lastMove;
    moveLog = moveLog.slice(0, snap.moveLogLen);
    posCounts = snap.posCounts;
    selectedSq = null;
    legalForSelected = [];
    gameOver = false;
    resultReason = "";
    setReaction("chess_react_ready");
    syncChessLed(true);
    renderAll();
  };

  window.chessResign = function () {
    if (gameOver) return;
    if (aiTimer) { clearTimeout(aiTimer); aiTimer = 0; }
    aiThinking = false;
    gameOver = true;
    resultReason = safeT("chess_result_resign", "You resigned — Robot wins.");
    stats.l++;
    saveJson(STORAGE_STATS, stats);
    setReaction("chess_react_robot_win");
    sendRobotGesture("robot_checkmate");
    syncChessLed(false);
    renderAll();
  };

  window.chessNewGame = function () {
    if (aiTimer) { clearTimeout(aiTimer); aiTimer = 0; }
    aiThinking = false;
    pendingPromotion = null;
    const modal = el("chessPromoModal");
    if (modal) modal.hidden = true;
    playerColor = sidePref === "r" ? (Math.random() < 0.5 ? "w" : "b") : sidePref;
    state = createInitialState();
    historyStack = [];
    moveLog = [];
    selectedSq = null;
    legalForSelected = [];
    lastMove = null;
    gameOver = false;
    resultReason = "";
    posCounts = {};
    posCounts[stateKey(state)] = 1;
    setReaction("chess_react_start");
    syncChessLed(true);
    if (isChessCardActive()) sendRobotGesture("start");
    renderAll();
    if (playerColor === "b") {
      scheduleAiMove();
    }
  };

  window.onChessCardToggled = function (open) {
    chessCardOpen = !!open;
    if (chessCardOpen) {
      // Collapse Soccer card when idle so the head LEDs cleanly hand over to Chess breathing.
      try {
        const soccerCard = el("soccerGameCard");
        const soccerRunning = typeof window.isGamesSoccerRunning === "function" && window.isGamesSoccerRunning();
        if (soccerCard && soccerCard.open && !soccerRunning) {
          soccerCard.open = false;
        }
      } catch (ign) {}
      syncChessLed(true, true);
      if (!state) {
        window.chessNewGame();
      } else {
        if (!gameOver && isChessCardActive()) sendRobotGesture("start");
        renderAll();
      }
    } else {
      syncChessLed(false, true);
    }
  };

  window.chessOnGamesVisibilityChanged = function (visible) {
    gamesVisible = !!visible;
    const card = el("chessArenaCard");
    chessCardOpen = !!(card && card.open);
    if (gamesVisible) {
      ledActiveSent = null;
      syncChessLed(isChessCardActive() && !gameOver, true);
    } else {
      syncChessLed(false, false);
    }
    if (gamesVisible && !state) {
      window.chessNewGame();
    } else if (gamesVisible) {
      renderAll();
    }
  };

  window.chessApplyUiLanguage = function () {
    if (state) renderAll();
  };

  function initChess() {
    playerColor = sidePref === "r" ? "w" : sidePref;
    const card = el("chessArenaCard");
    chessCardOpen = !!(card && card.open);
    if (card) {
      const sum = card.querySelector("summary");
      if (sum) {
        sum.addEventListener("click", function () {
          setTimeout(function () {
            const nowOpen = !!card.open;
            if (nowOpen !== chessCardOpen) {
              window.onChessCardToggled(nowOpen);
            }
          }, 0);
        });
      }
    }
    state = createInitialState();
    posCounts = {};
    posCounts[stateKey(state)] = 1;
    renderAll();
  }

  if (document.readyState === "loading") {
    document.addEventListener("DOMContentLoaded", initChess);
  } else {
    initChess();
  }
})();
