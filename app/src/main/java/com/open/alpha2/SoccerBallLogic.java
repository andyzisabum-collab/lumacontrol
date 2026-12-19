package com.open.alpha2;

import java.util.Locale;

/**
 * Pure-Java autonomous soccer ball &amp; white-feet vision + state-machine engine for Alpha2.
 *
 * <p>Core robotics guarantees:</p>
 * <ul>
 *   <li><b>High-accuracy ball tracking</b>: 3x3 morphological despeckle + multi-candidate circularity,
 *       solidity, chroma saturation, and temporal-lock scoring returning exact normalized bounding
 *       boxes {@code (x0, y0, x1, y1)} for razor-sharp tracking.</li>
 *   <li><b>Walk-first upright chasing</b>: whenever the ball is in the top, middle, or upper-bottom
 *       of the upright screen ({@code fy < 0.84 && bottomY < 0.95}), Alpha2 aligns and WALKS TO IT —
 *       never kicking blindly upright and never letting noisy floor sonar abort the walk early.</li>
 *   <li><b>White rounded-rectangle feet detector</b>: recognizes Alpha2's own two white rounded-rectangle
 *       feet (6.5 cm wide, 8.8 cm spacing) with exact bounding boxes {@code (leftX0..Y1, rightX0..Y1)}
 *       as a live centimeter ruler.</li>
 *   <li><b>Strict few-centimeter kick gate</b>: ONLY triggers {@code KICK_LEFT}/{@code KICK_RIGHT}
 *       (with whichever white foot is nearest) when the ball is confirmed {@code <= 5.5 cm} directly
 *       in front of the white toes. Otherwise it stands up, walks proportionally closer, and bends
 *       down again to verify — NEVER kicking a foot away!</li>
 * </ul>
 *
 * <p>Zero Android framework imports so the entire engine is directly JVM unit-testable.</p>
 */
public final class SoccerBallLogic {

    private SoccerBallLogic() {}

    /** Head tilt servo (#20) locked ALL THE WAY DOWN during Soccer (hardware max = 155 deg). */
    public static final int SOCCER_LOOK_DOWN_TILT = 155;
    /** Gaze tilt offset passed to ImprovedGaitWalker (+20 deg max; UbxPlayer forcedHeadTiltDeg holds 155 deg). */
    public static final double SOCCER_GAZE_TILT_OFFSET_DEG = 20.0;
    /** Minimum connected pixels on 160x120 frame to spot a ball across the room. */
    public static final int DEFAULT_MIN_PIXELS = 32;
    /** Maximum blob coverage before rejecting as giant background wall/floor. */
    public static final float MAX_BALL_COVERAGE = 0.50f;

    /** Real physical Alpha2 white foot dimensions (cm) used as live metric ruler. */
    public static final float ALPHA2_FOOT_WIDTH_CM = 6.5f;
    public static final float ALPHA2_FEET_SPACING_CM = 8.8f;
    /**
     * Strict maximum gap (cm) from front of white toes to ball edge to allow a kick.
     * Alpha2's real forward kick reaches ~2 inches (~5 cm) total, so the ball MUST be right up
     * against the white toes ({@code <= 2.0 cm}, ~0.8 in) for solid impact — zero whiffing!
     */
    public static final float MAX_KICK_GAP_CM = 2.0f;
    /** Fallback toe-line Y (normalized 0..1) if robot stands on pure white floor where feet blend in. */
    public static final float FALLBACK_BENT_TOE_LINE_Y = 0.98f;
    /** Fallback pixel-per-cm scale at 160px width during +48 deg deep bend. */
    public static final float FALLBACK_BENT_PX_PER_CM_160 = 4.2f;

    /** Supported soccer ball colors with crisp calibrated indoor HSV ranges (rejects dull background/skin). */
    public enum BallColor {
        RED("red", "Red", "#ef4444",          344f,  13f, 0.50f, 1.00f, 0.25f, 1.00f),
        YELLOW("yellow", "Yellow", "#eab308",  42f,  70f, 0.48f, 1.00f, 0.42f, 1.00f),
        BLUE("blue", "Blue", "#3b82f6",       194f, 255f, 0.44f, 1.00f, 0.22f, 1.00f),
        GREEN("green", "Green", "#22c55e",     82f, 162f, 0.38f, 1.00f, 0.24f, 1.00f),
        PINK("pink", "Pink", "#ec4899",       294f, 350f, 0.42f, 1.00f, 0.42f, 1.00f),
        ORANGE("orange", "Orange", "#f97316",  14f,  36f, 0.56f, 1.00f, 0.36f, 1.00f),
        BLACK("black", "Black", "#1e293b",      0f, 360f, 0.00f, 0.40f, 0.00f, 0.18f);

        public final String id;
        public final String label;
        public final String hex;
        public final float hMin;
        public final float hMax;
        public final float sMin;
        public final float sMax;
        public final float vMin;
        public final float vMax;

        BallColor(String id, String label, String hex,
                float hMin, float hMax, float sMin, float sMax, float vMin, float vMax) {
            this.id = id;
            this.label = label;
            this.hex = hex;
            this.hMin = hMin;
            this.hMax = hMax;
            this.sMin = sMin;
            this.sMax = sMax;
            this.vMin = vMin;
            this.vMax = vMax;
        }

        public static BallColor parse(String raw) {
            if (raw == null) return RED;
            String clean = raw.trim().toLowerCase(Locale.US);
            for (BallColor c : values()) {
                if (c.id.equals(clean)) return c;
            }
            return RED;
        }
    }

    /** Normalized soccer ball detection result with exact bounding box for one camera frame. */
    public static final class BallDetection {
        public final boolean found;
        public final float x0;       // 0..1 exact left edge
        public final float y0;       // 0..1 exact top edge
        public final float x1;       // 0..1 exact right edge
        public final float y1;       // 0..1 exact bottom edge (= bottomY)
        public final float fx;       // 0..1 centroid X (left -> right)
        public final float fy;       // 0..1 centroid Y (top -> bottom)
        public final float fw;       // 0..1 bbox width
        public final float fh;       // 0..1 bbox height
        public final float bottomY;  // 0..1 bottom edge Y (closest edge to robot's toes!)
        public final float coverage; // 0..1 blob pixels / frame pixels
        public final int pixels;

        public BallDetection(boolean found, float x0, float y0, float x1, float y1,
                float fx, float fy, float fw, float fh,
                float bottomY, float coverage, int pixels) {
            this.found = found;
            this.x0 = x0;
            this.y0 = y0;
            this.x1 = x1;
            this.y1 = y1;
            this.fx = fx;
            this.fy = fy;
            this.fw = fw;
            this.fh = fh;
            this.bottomY = bottomY;
            this.coverage = coverage;
            this.pixels = pixels;
        }

        /** Backwards-compatible 8-arg constructor computing x0..y1 from center/width/height. */
        public BallDetection(boolean found, float fx, float fy, float fw, float fh,
                float bottomY, float coverage, int pixels) {
            this(found,
                    found ? clamp(fx - fw * 0.5f, 0f, 1f) : 0f,
                    found ? clamp(bottomY - fh, 0f, 1f) : 0f,
                    found ? clamp(fx + fw * 0.5f, 0f, 1f) : 0f,
                    found ? clamp(bottomY, 0f, 1f) : 0f,
                    fx, fy, fw, fh, bottomY, coverage, pixels);
        }

        public static BallDetection none() {
            return new BallDetection(false, 0f, 0f, 0f, 0f, -1f, -1f, 0f, 0f, 0f, 0f, 0);
        }
    }

    /** Detection of Alpha2's own two white rounded-rectangle feet at the bottom of a camera frame. */
    public static final class FeetDetection {
        public final boolean foundLeft;
        public final boolean foundRight;
        public final boolean foundAny;
        public final float leftX0, leftY0, leftX1, leftY1;
        public final float leftCenterX;   // 0..1
        public final float leftToeY;      // 0..1 topmost (front) toe edge of left white foot
        public final float leftWidth;     // 0..1
        public final float rightX0, rightY0, rightX1, rightY1;
        public final float rightCenterX;  // 0..1
        public final float rightToeY;     // 0..1 topmost (front) toe edge of right white foot
        public final float rightWidth;    // 0..1
        public final float toeLineY;      // 0..1 combined front toe line across detected foot/feet
        public final float pixelsPerCm;   // calibrated live metric scale (pixels per cm on floor)

        public FeetDetection(boolean foundLeft, boolean foundRight,
                float leftX0, float leftY0, float leftX1, float leftY1,
                float leftCenterX, float leftToeY, float leftWidth,
                float rightX0, float rightY0, float rightX1, float rightY1,
                float rightCenterX, float rightToeY, float rightWidth,
                float toeLineY, float pixelsPerCm) {
            this.foundLeft = foundLeft;
            this.foundRight = foundRight;
            this.foundAny = foundLeft || foundRight;
            this.leftX0 = leftX0;
            this.leftY0 = leftY0;
            this.leftX1 = leftX1;
            this.leftY1 = leftY1;
            this.leftCenterX = leftCenterX;
            this.leftToeY = leftToeY;
            this.leftWidth = leftWidth;
            this.rightX0 = rightX0;
            this.rightY0 = rightY0;
            this.rightX1 = rightX1;
            this.rightY1 = rightY1;
            this.rightCenterX = rightCenterX;
            this.rightToeY = rightToeY;
            this.rightWidth = rightWidth;
            this.toeLineY = toeLineY;
            this.pixelsPerCm = pixelsPerCm;
        }

        public static FeetDetection fallback(int frameW) {
            float scale = Math.max(0.5f, frameW / 160.0f);
            return new FeetDetection(false, false,
                    0f, 0f, 0f, 0f, 0.34f, FALLBACK_BENT_TOE_LINE_Y, 0.16f,
                    0f, 0f, 0f, 0f, 0.66f, FALLBACK_BENT_TOE_LINE_Y, 0.16f,
                    FALLBACK_BENT_TOE_LINE_Y, FALLBACK_BENT_PX_PER_CM_160 * scale);
        }
    }

    /** High-level autonomous soccer decision for one control step. */
    public enum SoccerAction {
        SEARCH_TURN_LEFT,
        SEARCH_TURN_RIGHT,
        /** Precision micro turn: turns only a little bit (~8-12 deg). */
        STEER_LEFT_SMALL,
        STEER_RIGHT_SMALL,
        /** Precision medium turn: turns a little more (~18-26 deg). */
        STEER_LEFT_MEDIUM,
        STEER_RIGHT_MEDIUM,
        /** Larger alignment turn when ball is near the outer frame edge. */
        STEER_LEFT,
        STEER_RIGHT,
        CHASE_FORWARD,
        BEND_CHECK_FEET,
        KICK_LEFT,
        KICK_RIGHT
    }

    /** Result of a bent-down foot-to-ball distance check (includes measured gap in cm!). */
    public static final class BentDownDecision {
        public final SoccerAction action; // null if ball was not seen while bent down
        public final float gapCm;         // measured distance from front of white toes to ball (-1 if unknown)
        public final boolean usedWhiteFeet;

        public BentDownDecision(SoccerAction action, float gapCm, boolean usedWhiteFeet) {
            this.action = action;
            this.gapCm = gapCm;
            this.usedWhiteFeet = usedWhiteFeet;
        }
    }

    /** Normalizes Soccer's independent walk mode ("fast" default or "cycle"; "slow" under construction -> "fast"). */
    public static String normalizeSoccerWalkMode(String raw) {
        if (raw == null) return "fast";
        String m = raw.trim().toLowerCase(Locale.US);
        if ("slow".equals(m)) return "fast";
        if ("fast".equals(m) || "cycle".equals(m)) return m;
        return "fast";
    }

    /**
     * Resolves whether Soccer should use Fast Static ({@code true}) or Slow Accel ({@code false})
     * right now based strictly on Soccer's own independent walk mode.
     */
    public static boolean resolveFastStatic(String soccerWalkMode, boolean ballFound, float fy, float coverage) {
        String mode = normalizeSoccerWalkMode(soccerWalkMode);
        if ("fast".equals(mode)) return true;
        if ("slow".equals(mode)) return false;
        // Cycle mode: fast sprint while ball is far, smooth slow accel as we close in for a clean kick!
        return !(ballFound && (fy >= 0.62f || coverage >= 0.055f));
    }

    /**
     * Computes how many milliseconds Alpha2 should walk forward after measuring the ball
     * {@code gapCm} cm away from its white toes:
     * <ul>
     *   <li><b>Fast walk mode ({@code fastStatic == true})</b>: <b>6&times;</b> the old duration
     *       (e.g., {@code 18 cm -> ~12.0 s}, {@code 10 cm -> ~6.4 s}, {@code 4 cm -> ~2.2 s}) so
     *       Alpha2's real physical walking speed actually closes the full distance right up to its
     *       white toes!</li>
     *   <li><b>Slow walk mode ({@code fastStatic == false})</b>: <b>2&times;</b> the Fast duration
     *       (e.g., {@code 18 cm -> ~24.0 s}) to match slow gait ground speed.</li>
     * </ul>
     */
    public static long computeCloseInWalkMs(float gapCm, boolean fastStatic) {
        float travelCm = Math.max(1.5f, gapCm - 0.8f);
        long fastMs = Math.round(travelCm * 700.0f);
        if (fastMs < 1800L) fastMs = 1800L;
        if (fastMs > 28000L) fastMs = 28000L;
        if (fastStatic) {
            return fastMs;
        }
        long slowMs = fastMs * 2L;
        if (slowMs < 3600L) slowMs = 3600L;
        if (slowMs > 54000L) slowMs = 54000L;
        return slowMs;
    }

    /** Convenience overload defaulting to Fast Static walk duration. */
    public static long computeCloseInWalkMs(float gapCm) {
        return computeCloseInWalkMs(gapCm, true);
    }

    /** Picks SMALL (tiny), MEDIUM (moderate), or FULL steer action from horizontal offset {@code dx = fx - 0.5}. */
    public static SoccerAction pickSteerActionFromDx(float dx) {
        float absDx = Math.abs(dx);
        boolean left = (dx < 0f);
        if (absDx <= 0.24f) {
            return left ? SoccerAction.STEER_LEFT_SMALL : SoccerAction.STEER_RIGHT_SMALL;
        }
        if (absDx <= 0.35f) {
            return left ? SoccerAction.STEER_LEFT_MEDIUM : SoccerAction.STEER_RIGHT_MEDIUM;
        }
        return left ? SoccerAction.STEER_LEFT : SoccerAction.STEER_RIGHT;
    }

    /** Picks SMALL, MEDIUM, or FULL steer action from torso-relative bearing (degrees; <0 left, >0 right). */
    public static SoccerAction pickSteerActionFromBearing(double bearingDeg) {
        double absB = Math.abs(bearingDeg);
        boolean left = (bearingDeg < 0.0);
        if (absB <= 13.0) {
            return left ? SoccerAction.STEER_LEFT_SMALL : SoccerAction.STEER_RIGHT_SMALL;
        }
        if (absB <= 24.0) {
            return left ? SoccerAction.STEER_LEFT_MEDIUM : SoccerAction.STEER_RIGHT_MEDIUM;
        }
        return left ? SoccerAction.STEER_LEFT : SoccerAction.STEER_RIGHT;
    }

    /**
     * High-accuracy circular ball detector:
     * <ol>
     *   <li>HSV color match into {@code maskBuf}</li>
     *   <li>3x3 morphological majority despeckle (nukes single-pixel noise &amp; fills specular pinholes)</li>
     *   <li>Multi-candidate 4-connected flood-fill scored by <b>roundness (aspect ~1.0)</b>,
     *       <b>circular solidity (fill ratio)</b>, <b>mean saturation</b>, <b>size</b>, and
     *       <b>temporal continuity</b> to previous lock — returning exact normalized {@code (x0, y0, x1, y1)}!</li>
     * </ol>
     */
    public static BallDetection detectBall(int[] px, int w, int h, BallColor color,
            float prevFx, float prevFy, boolean hasPrev,
            boolean[] maskBuf, ColorTrackLogic.Scratch scratch) {
        if (px == null || color == null || w <= 4 || h <= 4) return BallDetection.none();
        int total = w * h;
        if (px.length < total) return BallDetection.none();
        boolean[] mask = (maskBuf != null && maskBuf.length >= total) ? maskBuf : new boolean[total];
        ColorTrackLogic.Scratch sc = (scratch != null) ? scratch : new ColorTrackLogic.Scratch();

        int rawMatches = ColorTrackLogic.matchMask(px, total, mask,
                color.hMin, color.hMax, color.sMin, color.sMax, color.vMin, color.vMax);
        int minPx = Math.max(20, (int) Math.round(DEFAULT_MIN_PIXELS * (total / (160.0 * 120.0))));
        if (rawMatches < minPx) return BallDetection.none();

        // 3x3 morphological majority despeckle using sc.visited as temporary clean buffer:
        // - removes isolated 1-2px sensor noise specks
        // - closes 1-pixel white specular highlight dots inside a glossy ball!
        sc.ensure(total);
        boolean[] clean = sc.visited;
        System.arraycopy(mask, 0, clean, 0, total);
        for (int y = 1; y < h - 1; y++) {
            int row = y * w;
            for (int x = 1; x < w - 1; x++) {
                int idx = row + x;
                int nb = (mask[idx - w - 1] ? 1 : 0) + (mask[idx - w] ? 1 : 0) + (mask[idx - w + 1] ? 1 : 0)
                        + (mask[idx - 1] ? 1 : 0) + (mask[idx + 1] ? 1 : 0)
                        + (mask[idx + w - 1] ? 1 : 0) + (mask[idx + w] ? 1 : 0) + (mask[idx + w + 1] ? 1 : 0);
                if (mask[idx]) {
                    clean[idx] = (nb >= 2);
                } else {
                    clean[idx] = (nb >= 5);
                }
            }
        }
        System.arraycopy(clean, 0, mask, 0, total);

        // Multi-candidate flood fill scored by circular ball-likeness + chroma + temporal continuity!
        boolean[] vis = sc.visited;
        int[] st = sc.stack;
        java.util.Arrays.fill(vis, 0, total, false);

        float bestScore = -1f;
        int bestCount = 0;
        int bestX0 = 0, bestY0 = 0, bestX1 = 0, bestY1 = 0;
        float bestFx = -1f, bestFy = -1f;

        for (int i = 0; i < total; i++) {
            if (!mask[i] || vis[i]) continue;
            int sp = 0;
            st[sp++] = i;
            vis[i] = true;
            int count = 0;
            long sumX = 0, sumY = 0;
            float sumSat = 0f;
            int bx0 = w, by0 = h, bx1 = -1, by1 = -1;

            while (sp > 0) {
                int cur = st[--sp];
                int cy = cur / w;
                int cx = cur - cy * w;
                count++;
                sumX += cx;
                sumY += cy;
                if (cx < bx0) bx0 = cx;
                if (cx > bx1) bx1 = cx;
                if (cy < by0) by0 = cy;
                if (cy > by1) by1 = cy;

                if (color != BallColor.BLACK) {
                    int rgb = px[cur];
                    int r = (rgb >> 16) & 0xFF;
                    int g = (rgb >> 8) & 0xFF;
                    int b = rgb & 0xFF;
                    int mx = Math.max(r, Math.max(g, b));
                    int mn = Math.min(r, Math.min(g, b));
                    if (mx > 0) sumSat += (mx - mn) / (float) mx;
                }

                if (cx > 0) {
                    int nb = cur - 1;
                    if (mask[nb] && !vis[nb]) { vis[nb] = true; st[sp++] = nb; }
                }
                if (cx + 1 < w) {
                    int nb = cur + 1;
                    if (mask[nb] && !vis[nb]) { vis[nb] = true; st[sp++] = nb; }
                }
                if (cy > 0) {
                    int nb = cur - w;
                    if (mask[nb] && !vis[nb]) { vis[nb] = true; st[sp++] = nb; }
                }
                if (cy + 1 < h) {
                    int nb = cur + w;
                    if (mask[nb] && !vis[nb]) { vis[nb] = true; st[sp++] = nb; }
                }
            }

            if (count < minPx) continue;
            float coverage = count / (float) total;
            if (coverage > MAX_BALL_COVERAGE) continue;

            int bw = (bx1 - bx0) + 1;
            int bh = (by1 - by0) + 1;
            float aspect = bw / (float) Math.max(1, bh);
            float fillRatio = count / (float) Math.max(1, bw * bh);
            boolean clippedEdge = (bx0 <= 1 || bx1 >= w - 2 || by0 <= 1 || by1 >= h - 2);

            // Strict ball-shape rejection: reject stripes, shelves, skinny reflections, sparse scattered noise
            if (!clippedEdge) {
                if (aspect > 2.35f || aspect < 0.42f) continue;
                if (fillRatio < 0.38f) continue;
            } else {
                if (aspect > 3.2f || aspect < 0.30f) continue;
                if (fillRatio < 0.30f) continue;
            }
            if (color == BallColor.BLACK && fillRatio < 0.42f) continue;

            float fx = ((sumX / (float) count) + 0.5f) / (float) w;
            float fy = ((sumY / (float) count) + 0.5f) / (float) h;

            // Ball-likeness score: roundness (~1.0 aspect) * circular solidity (~0.785) * vivid chroma * area^0.65
            float roundness = 1.0f / (1.0f + 1.5f * Math.abs(aspect - 1.0f));
            float solidity = clamp(fillRatio / 0.72f, 0.35f, 1.15f);
            float avgSat = (color == BallColor.BLACK) ? 0.75f : (sumSat / (float) count);
            float chromaWeight = 0.55f + avgSat;
            float sizeWeight = (float) Math.pow(count, 0.65);

            float temporalBoost = 1.0f;
            if (hasPrev && prevFx >= 0f && prevFy >= 0f) {
                float dx = fx - prevFx;
                float dy = fy - prevFy;
                float d2 = dx * dx + dy * dy;
                temporalBoost = 1.0f + 1.35f * (float) Math.exp(-d2 / 0.035);
            }

            float score = sizeWeight * roundness * solidity * chromaWeight * temporalBoost;
            if (score > bestScore) {
                bestScore = score;
                bestCount = count;
                bestX0 = bx0;
                bestY0 = by0;
                bestX1 = bx1;
                bestY1 = by1;
                bestFx = fx;
                bestFy = fy;
            }
        }

        if (bestScore < 0f) return BallDetection.none();

        float nx0 = bestX0 / (float) w;
        float ny0 = bestY0 / (float) h;
        float nx1 = (bestX1 + 1) / (float) w;
        float ny1 = (bestY1 + 1) / (float) h;
        float fw = nx1 - nx0;
        float fh = ny1 - ny0;
        float coverage = bestCount / (float) total;
        return new BallDetection(true, nx0, ny0, nx1, ny1, bestFx, bestFy, fw, fh, ny1, coverage, bestCount);
    }

    /**
     * Detects Alpha2's own two white rounded-rectangle feet at the bottom of a camera frame.
     *
     * <p>Empirically calibrated against Alpha2's real white matte plastic feet under warm indoor
     * lighting (beige tile, cardboard, wood, carpet): estimates background floor brightness &amp;
     * saturation from the upper-mid floor band, segments low-saturation bright white foot regions
     * in the lower half (excluding {@code ballMask}), bridges Alpha2's thin blue toe trim stripe
     * via 3x3 closing, and extracts compact rounded-rectangle left &amp; right foot bounding boxes
     * to build a live centimeter ruler.</p>
     */
    public static FeetDetection detectWhiteFeet(int[] px, int w, int h,
            boolean[] ballMask, boolean[] workMask, ColorTrackLogic.Scratch scratch) {
        if (px == null || w <= 8 || h <= 8 || px.length < w * h) {
            return FeetDetection.fallback(Math.max(160, w));
        }
        int total = w * h;
        boolean[] footMask = (workMask != null && workMask.length >= total) ? workMask : new boolean[total];
        java.util.Arrays.fill(footMask, 0, total, false);
        ColorTrackLogic.Scratch sc = (scratch != null) ? scratch : new ColorTrackLogic.Scratch();

        // 1) Estimate median floor brightness & saturation from upper-mid floor band (y in 12%..42%)
        int[] vHist = new int[64];
        int[] sHist = new int[64];
        int floorCount = 0;
        int fy0 = (int) (h * 0.12f);
        int fy1 = (int) (h * 0.42f);
        for (int y = fy0; y < fy1; y++) {
            int row = y * w;
            for (int x = 0; x < w; x++) {
                int idx = row + x;
                if (ballMask != null && idx < ballMask.length && ballMask[idx]) continue;
                int rgb = px[idx];
                int r = (rgb >> 16) & 0xFF;
                int g = (rgb >> 8) & 0xFF;
                int b = rgb & 0xFF;
                int mx = Math.max(r, Math.max(g, b));
                int mn = Math.min(r, Math.min(g, b));
                float v = mx / 255f;
                float s = (mx == 0) ? 0f : ((mx - mn) / (float) mx);
                int vb = Math.min(63, Math.max(0, (int) (v * 63f)));
                int sb = Math.min(63, Math.max(0, (int) (s * 63f)));
                vHist[vb]++;
                sHist[sb]++;
                floorCount++;
            }
        }
        float floorV = histogramMedian(vHist, floorCount) / 63f;
        float floorS = histogramMedian(sHist, floorCount) / 63f;

        // 2) Segment bright white rounded-rectangle feet in lower half (y >= 46%)
        boolean coloredFloor = floorS > 0.28f;
        float maxFootS = coloredFloor ? Math.min(0.32f, Math.max(0.22f, floorS - 0.10f)) : 0.30f;
        float minFootV = coloredFloor ? 0.50f : Math.max(0.52f, floorV + 0.07f);

        int yStart = (int) (h * 0.46f);
        for (int y = yStart; y < h; y++) {
            int row = y * w;
            for (int x = 0; x < w; x++) {
                int idx = row + x;
                if (ballMask != null && idx < ballMask.length && ballMask[idx]) continue;
                int rgb = px[idx];
                int r = (rgb >> 16) & 0xFF;
                int g = (rgb >> 8) & 0xFF;
                int b = rgb & 0xFF;
                int mx = Math.max(r, Math.max(g, b));
                int mn = Math.min(r, Math.min(g, b));
                float v = mx / 255f;
                if (v < minFootV) continue;
                float s = (mx == 0) ? 0f : ((mx - mn) / (float) mx);
                if (s <= maxFootS) {
                    footMask[idx] = true;
                }
            }
        }

        // Light 3x3 closing in lower half to bridge Alpha2's thin blue trim stripe on each white toe
        sc.ensure(total);
        boolean[] tmp = sc.visited;
        System.arraycopy(footMask, 0, tmp, 0, total);
        for (int y = Math.max(1, yStart); y < h - 1; y++) {
            int row = y * w;
            for (int x = 1; x < w - 1; x++) {
                int idx = row + x;
                if (!footMask[idx] && (ballMask == null || idx >= ballMask.length || !ballMask[idx])) {
                    if ((footMask[idx - w] && footMask[idx + w]) || (footMask[idx - 1] && footMask[idx + 1])) {
                        tmp[idx] = true;
                    }
                }
            }
        }
        System.arraycopy(tmp, 0, footMask, 0, total);

        // 3) Extract compact white rounded-rectangle foot blobs in left half and right half separately
        int minFootPx = Math.max(40, (int) Math.round(total * 0.010));
        int bottomReqY = (int) (h * 0.72f);
        int midX = w / 2;

        FootCandidate left = findBestFootInZone(footMask, w, h, 0, midX + Math.max(2, w / 22),
                yStart, bottomReqY, minFootPx, sc);
        FootCandidate right = findBestFootInZone(footMask, w, h, midX - Math.max(2, w / 22), w,
                yStart, bottomReqY, minFootPx, sc);

        // Guard against one giant merged bright blob being counted as BOTH left and right feet
        if (left != null && right != null && Math.abs(left.cx - right.cx) < 0.14f) {
            if (left.count >= right.count) right = null; else left = null;
        }

        float scale160 = Math.max(0.5f, w / 160.0f);
        float minPxPerCm = 2.0f * scale160;
        float maxPxPerCm = 7.5f * scale160;

        if (left != null && right != null) {
            float spacingPx = Math.abs(right.cx - left.cx) * w;
            float avgWidthPx = ((left.fw + right.fw) * 0.5f) * w;
            float pxPerCm = 0.55f * (spacingPx / ALPHA2_FEET_SPACING_CM)
                    + 0.45f * (avgWidthPx / ALPHA2_FOOT_WIDTH_CM);
            pxPerCm = clamp(pxPerCm, minPxPerCm, maxPxPerCm);
            float toeLineY = (left.toeY + right.toeY) * 0.5f;
            return new FeetDetection(true, true,
                    left.x0, left.y0, left.x1, left.y1, left.cx, left.toeY, left.fw,
                    right.x0, right.y0, right.x1, right.y1, right.cx, right.toeY, right.fw,
                    toeLineY, pxPerCm);
        } else if (left != null) {
            float pxPerCm = clamp((left.fw * w) / ALPHA2_FOOT_WIDTH_CM, minPxPerCm, maxPxPerCm);
            return new FeetDetection(true, false,
                    left.x0, left.y0, left.x1, left.y1, left.cx, left.toeY, left.fw,
                    0f, 0f, 0f, 0f, 0.66f, left.toeY, left.fw,
                    left.toeY, pxPerCm);
        } else if (right != null) {
            float pxPerCm = clamp((right.fw * w) / ALPHA2_FOOT_WIDTH_CM, minPxPerCm, maxPxPerCm);
            return new FeetDetection(false, true,
                    0f, 0f, 0f, 0f, 0.34f, right.toeY, right.fw,
                    right.x0, right.y0, right.x1, right.y1, right.cx, right.toeY, right.fw,
                    right.toeY, pxPerCm);
        }
        return FeetDetection.fallback(w);
    }

    private static final class FootCandidate {
        final float x0, y0, x1, y1;
        final float cx;
        final float toeY;
        final float fw;
        final int count;

        FootCandidate(float x0, float y0, float x1, float y1, float cx, float toeY, float fw, int count) {
            this.x0 = x0;
            this.y0 = y0;
            this.x1 = x1;
            this.y1 = y1;
            this.cx = cx;
            this.toeY = toeY;
            this.fw = fw;
            this.count = count;
        }
    }

    private static FootCandidate findBestFootInZone(boolean[] mask, int w, int h,
            int xMin, int xMax, int yStart, int bottomReqY, int minPx, ColorTrackLogic.Scratch sc) {
        int total = w * h;
        sc.ensure(total);
        boolean[] vis = sc.visited;
        int[] q = sc.stack;
        java.util.Arrays.fill(vis, 0, total, false);

        int xLo = Math.max(0, xMin);
        int xHi = Math.min(w, xMax);
        FootCandidate best = null;
        float bestScore = -1f;

        for (int y = yStart; y < h; y++) {
            int row = y * w;
            for (int x = xLo; x < xHi; x++) {
                int start = row + x;
                if (!mask[start] || vis[start]) continue;
                int head = 0, tail = 0;
                vis[start] = true;
                q[tail++] = start;
                int bx0 = x, bx1 = x, by0 = y, by1 = y;
                long sumX = 0;
                int count = 0;
                while (head < tail) {
                    int idx = q[head++];
                    int cy = idx / w;
                    int cx = idx - cy * w;
                    count++;
                    sumX += cx;
                    if (cx < bx0) bx0 = cx;
                    if (cx > bx1) bx1 = cx;
                    if (cy < by0) by0 = cy;
                    if (cy > by1) by1 = cy;
                    if (cx > xLo && mask[idx - 1] && !vis[idx - 1]) { vis[idx - 1] = true; q[tail++] = idx - 1; }
                    if (cx + 1 < xHi && mask[idx + 1] && !vis[idx + 1]) { vis[idx + 1] = true; q[tail++] = idx + 1; }
                    if (cy > yStart && mask[idx - w] && !vis[idx - w]) { vis[idx - w] = true; q[tail++] = idx - w; }
                    if (cy + 1 < h && mask[idx + w] && !vis[idx + w]) { vis[idx + w] = true; q[tail++] = idx + w; }
                }
                if (count < minPx) continue;
                // Feet sit near the bottom edge of the bent-down frame!
                if (by1 < bottomReqY) continue;
                int bw = (bx1 - bx0) + 1;
                int bh = (by1 - by0) + 1;
                float fw = bw / (float) w;
                float fh = bh / (float) h;
                // Rounded rectangle geometry: compact, solid, not full-width floor and not tiny glare
                if (fw < 0.08f || fw > 0.46f || fh < 0.06f || fh > 0.52f) continue;
                float fillRatio = count / (float) Math.max(1, bw * bh);
                if (fillRatio < 0.46f) continue;
                float aspect = bw / (float) Math.max(1, bh);
                if (aspect < 0.38f || aspect > 3.0f) continue;

                // Prefer compact, solid rounded rectangles anchored closest to the bottom edge
                float bottomBonus = (by1 >= h - 4) ? 1.40f : 1.0f;
                float score = count * fillRatio * bottomBonus;
                if (score > bestScore) {
                    bestScore = score;
                    float fcx = ((sumX / (float) count) + 0.5f) / (float) w;
                    float nx0 = bx0 / (float) w;
                    float ny0 = by0 / (float) h;
                    float nx1 = (bx1 + 1) / (float) w;
                    float ny1 = (by1 + 1) / (float) h;
                    best = new FootCandidate(nx0, ny0, nx1, ny1, fcx, ny0, fw, count);
                }
            }
        }
        return best;
    }

    private static int histogramMedian(int[] hist, int total) {
        if (total <= 0) return 32;
        int half = total / 2;
        int acc = 0;
        for (int i = 0; i < hist.length; i++) {
            acc += hist[i];
            if (acc >= half) return i;
        }
        return hist.length - 1;
    }

    private static float clamp(float v, float lo, float hi) {
        return Math.max(lo, Math.min(hi, v));
    }

    /**
     * Decides the next upright soccer action given live ball detection and last-seen side memory.
     *
     * <p><b>STRICT WALK-FIRST LAW:</b> Whenever the ball is in the <b>top, middle, or upper-bottom</b>
     * of the upright camera ({@code fy < 0.84 && bottomY < 0.95}), Alpha2 aligns and <b>WALKS TO IT</b>
     * ({@link SoccerAction#CHASE_FORWARD})! No noisy floor sonar early-bend hijacks, and NEVER blind
     * upright kicking. Only once the ball reaches the very bottom edge of the upright camera does
     * Alpha2 stop and execute {@link SoccerAction#BEND_CHECK_FEET} (+48 deg deep bend) to inspect
     * its two white rounded-rectangle feet!</p>
     */
    public static SoccerAction decideAction(BallDetection det, int sonarCm,
            boolean lastSeenLeft, boolean preferLeftOnCenter) {
        if (det == null || !det.found) {
            return lastSeenLeft ? SoccerAction.SEARCH_TURN_LEFT : SoccerAction.SEARCH_TURN_RIGHT;
        }

        float dx = det.fx - 0.50f;
        float absDx = Math.abs(dx);

        // ONLY bend down to inspect white feet once the ball reaches the VERY BOTTOM EDGE of the
        // upright 155-deg camera! Top, middle, and upper-bottom MUST walk forward to the ball!
        boolean atVeryBottomEdge = det.fy >= 0.84f || det.bottomY >= 0.95f;

        if (atVeryBottomEdge) {
            if (absDx > 0.24f) {
                return pickSteerActionFromDx(dx);
            }
            return SoccerAction.BEND_CHECK_FEET;
        }

        // Top, middle, or upper-bottom of screen -> precision steer if off-center, otherwise WALK TO THE BALL!
        if (absDx > 0.14f) {
            return pickSteerActionFromDx(dx);
        }

        return SoccerAction.CHASE_FORWARD;
    }

    /**
     * Decides the next action while bent down deeply (+48 deg torso + 155 deg head tilt), using
     * Alpha2's detected two white rounded-rectangle feet to measure the exact centimeter gap from
     * the front of the white toes to the ball!
     *
     * <p><b>IRONCLAD 2-INCH KICK-REACH LAW:</b></p>
     * <ul>
     *   <li>When white feet ARE detected ({@code feet.foundAny == true}): ONLY kicks with whichever
     *       white foot is nearest when {@code gapCm <= MAX_KICK_GAP_CM (2.0 cm)} AND the ball is
     *       laterally DIRECTLY in front of that white foot! If {@code gapCm > 2.0 cm}, uses
     *       precision {@code STEER_*_SMALL/MEDIUM} if off-axis or {@code CHASE_FORWARD} so the
     *       robot walks ALL THE WAY right up to the ball!</li>
     *   <li>When white feet are NOT detected ({@code feet.foundAny == false}): NEVER kicks a foot
     *       away! Only kicks if the ball is literally touching the absolute bottom pixel row
     *       ({@code ball.bottomY >= 0.97 && ball.fy >= 0.85}) and dead-centered; otherwise returns
     *       {@code CHASE_FORWARD} (or precision steer) so the robot WALKS CLOSER!</li>
     * </ul>
     */
    public static BentDownDecision decideBentDownAction(BallDetection ball, FeetDetection feet,
            int headPanDeg, int frameW, int frameH, boolean preferLeftOnCenter) {
        if (ball == null || !ball.found) {
            return new BentDownDecision(null, -1f, feet != null && feet.foundAny);
        }
        FeetDetection effFeet = (feet != null) ? feet : FeetDetection.fallback(Math.max(160, frameW));
        int fh = Math.max(60, frameH);

        ForwardKickPlanner.ItemLegEstimate est = ForwardKickPlanner.detectItemLeg(
                true, ball.fx, ball.fy, headPanDeg, -1);

        // --- Case 1: White rounded-rectangle feet ARE recognized in the bent-down frame! ---
        if (effFeet.foundAny) {
            // Choose whichever white foot is nearest laterally to the ball
            boolean nearestLeft;
            float refToeY;
            float refFootCenterX;
            float refFootHalfW;

            if (effFeet.foundLeft && effFeet.foundRight) {
                float dLeft = Math.abs(ball.fx - effFeet.leftCenterX);
                float dRight = Math.abs(ball.fx - effFeet.rightCenterX);
                if (Math.abs(dLeft - dRight) < 0.04f) {
                    nearestLeft = preferLeftOnCenter;
                } else {
                    nearestLeft = (dLeft < dRight);
                }
                refToeY = nearestLeft ? effFeet.leftToeY : effFeet.rightToeY;
                refFootCenterX = nearestLeft ? effFeet.leftCenterX : effFeet.rightCenterX;
                refFootHalfW = (nearestLeft ? effFeet.leftWidth : effFeet.rightWidth) * 0.5f;
            } else if (effFeet.foundLeft) {
                nearestLeft = true;
                refToeY = effFeet.leftToeY;
                refFootCenterX = effFeet.leftCenterX;
                refFootHalfW = effFeet.leftWidth * 0.5f;
            } else {
                nearestLeft = false;
                refToeY = effFeet.rightToeY;
                refFootCenterX = effFeet.rightCenterX;
                refFootHalfW = effFeet.rightWidth * 0.5f;
            }

            // Exact centimeter distance from the front white toes to the closest edge of the ball
            float gapPx = (refToeY - ball.bottomY) * fh;
            float gapCm = Math.max(0f, gapPx / Math.max(1.0f, effFeet.pixelsPerCm));

            if (gapCm <= MAX_KICK_GAP_CM) {
                // Verify the ball is DIRECTLY in front of the nearest white foot (tight window for 2-inch kick!)
                boolean laterallyInFront = (headPanDeg == ForwardKickPlanner.HEAD_PAN_HOME)
                        ? (Math.abs(ball.fx - refFootCenterX) <= Math.max(0.10f, refFootHalfW + 0.05f))
                        : (Math.abs(est.bearingDeg) <= 14.0);
                if (laterallyInFront) {
                    return new BentDownDecision(
                            nearestLeft ? SoccerAction.KICK_LEFT : SoccerAction.KICK_RIGHT,
                            gapCm, true);
                }
                // Close in Y, but slightly off to the side of the foot -> precision tiny/medium turn!
                double steerBearing = (headPanDeg == ForwardKickPlanner.HEAD_PAN_HOME)
                        ? ((ball.fx - refFootCenterX) * ForwardKickPlanner.CAMERA_HFOV_DEG)
                        : est.bearingDeg;
                return new BentDownDecision(pickSteerActionFromBearing(steerBearing), gapCm, true);
            }

            // Ball is STILL > 2.0 cm from the white toes -> DO NOT KICK! Precision-align or WALK CLOSER!
            if (Math.abs(est.bearingDeg) > 8.0) {
                return new BentDownDecision(pickSteerActionFromBearing(est.bearingDeg), gapCm, true);
            }
            return new BentDownDecision(SoccerAction.CHASE_FORWARD, gapCm, true);
        }

        // --- Case 2: White feet NOT visible (e.g. pure white floor or feet clipped off bottom) ---
        // NEVER kick a foot away! Only allow kick if ball is literally pressed against the absolute
        // bottom pixel row (bottomY >= 0.97 && fy >= 0.85) AND dead-centered! Otherwise WALK CLOSER!
        float fallbackGapPx = (FALLBACK_BENT_TOE_LINE_Y - ball.bottomY) * fh;
        float estGapCm = Math.max(0f, fallbackGapPx / Math.max(1.0f, effFeet.pixelsPerCm));

        if (ball.bottomY >= 0.97f && ball.fy >= 0.85f && Math.abs(est.bearingDeg) <= 13.0) {
            boolean useLeft;
            if ("center".equals(est.legZone)) {
                useLeft = preferLeftOnCenter;
            } else {
                useLeft = "left".equals(est.recommendedLeg);
            }
            return new BentDownDecision(
                    useLeft ? SoccerAction.KICK_LEFT : SoccerAction.KICK_RIGHT,
                    Math.min(estGapCm, 1.8f), false);
        }

        // Not directly against the bottom edge -> precision-align or force WALK CLOSER!
        float walkGapCm = Math.max(6.0f, estGapCm + 4.0f);
        if (Math.abs(est.bearingDeg) > 8.5) {
            return new BentDownDecision(pickSteerActionFromBearing(est.bearingDeg), walkGapCm, false);
        }
        return new BentDownDecision(SoccerAction.CHASE_FORWARD, walkGapCm, false);
    }

    /** Backwards-compatible overload using fallback foot geometry. */
    public static SoccerAction decideBentDownAction(BallDetection det, int headPanDeg,
            boolean preferLeftOnCenter) {
        return decideBentDownAction(det, FeetDetection.fallback(160), headPanDeg, 160, 120,
                preferLeftOnCenter).action;
    }
}
