package com.open.alpha2;

import java.util.Locale;

/**
 * Pure-Java autonomous soccer ball &amp; white-feet vision + state-machine engine for Alpha2.
 *
 * <p>Key robotics design verified on real Alpha2 geometry &amp; photos:</p>
 * <ul>
 *   <li>Supports all 7 user-selectable ball colors ({@code red}, {@code yellow}, {@code blue},
 *       {@code green}, {@code pink}, {@code orange}, {@code black}), with {@code pink} widened to
 *       {@code 290..350 deg} to capture bright neon/hot-pink balls reliably under indoor lighting.</li>
 *   <li>Standing upright even at maximum downward head tilt ({@code 155 deg}), Alpha2's forehead
 *       camera cannot see the 0..30 cm toe zone — so upright mode <b>never blindly kicks</b>; once
 *       the ball enters close approach or drops out of view, the robot stops and executes a deep
 *       {@code +40 deg} URDF-balanced forward bend ({@link AutonomousLifeChoreographer#buildSoccerFootBendPose}).</li>
 *   <li>While bent down looking straight at its feet, {@link #detectWhiteFeet} recognizes Alpha2's
 *       own two white rounded-rectangle feet (6.5 cm wide, 8.8 cm spacing) as a live metric ruler,
 *       measuring the exact gap in centimeters from the front toe edge to the ball.</li>
 *   <li>{@link #decideBentDownAction} ONLY triggers a left/right forward kick when the ball is
 *       confirmed within {@link #MAX_KICK_GAP_CM} ({@code <= 7.5 cm}, just a few centimeters in
 *       front of the toes!); otherwise it computes the exact proportional close-in walk duration
 *       and bends down again to verify before kicking.</li>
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
    /** Minimum connected pixels on 160x120 frame (~0.2% area) to spot a ball across the room. */
    public static final int DEFAULT_MIN_PIXELS = 40;
    /** Maximum blob coverage before rejecting as giant background wall/floor. */
    public static final float MAX_BALL_COVERAGE = 0.55f;

    /** Real physical Alpha2 white foot dimensions (meters -> cm) used as live metric ruler. */
    public static final float ALPHA2_FOOT_WIDTH_CM = 6.5f;
    public static final float ALPHA2_FEET_SPACING_CM = 8.8f;
    /** Maximum gap (cm) from front of white toes to ball edge to allow a kick (ForwardKickPlanner reaches +10.4 cm). */
    public static final float MAX_KICK_GAP_CM = 7.5f;
    /** Fallback toe-line Y (normalized 0..1) if robot stands on pure white floor where feet blend in. */
    public static final float FALLBACK_BENT_TOE_LINE_Y = 0.88f;
    /** Fallback pixel-per-cm scale at 160px width during +40 deg deep bend (~35 cm camera height). */
    public static final float FALLBACK_BENT_PX_PER_CM_160 = 3.8f;

    /** Supported soccer ball colors with calibrated indoor HSV ranges. */
    public enum BallColor {
        RED("red", "Red", "#ef4444",       342f,  14f, 0.42f, 1.00f, 0.22f, 1.00f),
        YELLOW("yellow", "Yellow", "#eab308", 40f, 72f, 0.42f, 1.00f, 0.35f, 1.00f),
        BLUE("blue", "Blue", "#3b82f6",    190f, 258f, 0.38f, 1.00f, 0.20f, 1.00f),
        GREEN("green", "Green", "#22c55e",  78f, 165f, 0.32f, 1.00f, 0.20f, 1.00f),
        PINK("pink", "Pink", "#ec4899",    290f, 350f, 0.28f, 1.00f, 0.32f, 1.00f),
        ORANGE("orange", "Orange", "#f97316", 15f, 38f, 0.50f, 1.00f, 0.30f, 1.00f),
        BLACK("black", "Black", "#1e293b",   0f, 360f, 0.00f, 0.45f, 0.00f, 0.20f);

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

    /** Normalized soccer ball detection result for one camera frame. */
    public static final class BallDetection {
        public final boolean found;
        public final float fx;       // 0..1 centroid X (left -> right)
        public final float fy;       // 0..1 centroid Y (top -> bottom)
        public final float fw;       // 0..1 bbox width
        public final float fh;       // 0..1 bbox height
        public final float bottomY;  // 0..1 bottom edge Y (closest edge to robot's toes!)
        public final float coverage; // 0..1 blob pixels / frame pixels
        public final int pixels;

        public BallDetection(boolean found, float fx, float fy, float fw, float fh,
                float bottomY, float coverage, int pixels) {
            this.found = found;
            this.fx = fx;
            this.fy = fy;
            this.fw = fw;
            this.fh = fh;
            this.bottomY = bottomY;
            this.coverage = coverage;
            this.pixels = pixels;
        }

        public static BallDetection none() {
            return new BallDetection(false, -1f, -1f, 0f, 0f, 0f, 0f, 0);
        }
    }

    /** Detection of Alpha2's own two white rounded-rectangle feet at the bottom of a bent-down frame. */
    public static final class FeetDetection {
        public final boolean foundLeft;
        public final boolean foundRight;
        public final boolean foundAny;
        public final float leftCenterX;   // 0..1
        public final float leftToeY;      // 0..1 topmost (front) toe edge of left white foot
        public final float leftWidth;     // 0..1
        public final float rightCenterX;  // 0..1
        public final float rightToeY;     // 0..1 topmost (front) toe edge of right white foot
        public final float rightWidth;    // 0..1
        public final float toeLineY;      // 0..1 combined front toe line across detected foot/feet
        public final float pixelsPerCm;   // calibrated live metric scale (pixels per cm on floor)

        public FeetDetection(boolean foundLeft, boolean foundRight,
                float leftCenterX, float leftToeY, float leftWidth,
                float rightCenterX, float rightToeY, float rightWidth,
                float toeLineY, float pixelsPerCm) {
            this.foundLeft = foundLeft;
            this.foundRight = foundRight;
            this.foundAny = foundLeft || foundRight;
            this.leftCenterX = leftCenterX;
            this.leftToeY = leftToeY;
            this.leftWidth = leftWidth;
            this.rightCenterX = rightCenterX;
            this.rightToeY = rightToeY;
            this.rightWidth = rightWidth;
            this.toeLineY = toeLineY;
            this.pixelsPerCm = pixelsPerCm;
        }

        public static FeetDetection fallback(int frameW) {
            float scale = Math.max(0.5f, frameW / 160.0f);
            return new FeetDetection(false, false,
                    0.34f, FALLBACK_BENT_TOE_LINE_Y, 0.16f,
                    0.66f, FALLBACK_BENT_TOE_LINE_Y, 0.16f,
                    FALLBACK_BENT_TOE_LINE_Y, FALLBACK_BENT_PX_PER_CM_160 * scale);
        }
    }

    /** High-level autonomous soccer decision for one control step. */
    public enum SoccerAction {
        SEARCH_TURN_LEFT,
        SEARCH_TURN_RIGHT,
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

    /** Normalizes Soccer's independent walk mode ("fast" default, "slow", or "cycle"). */
    public static String normalizeSoccerWalkMode(String raw) {
        if (raw == null) return "fast";
        String m = raw.trim().toLowerCase(Locale.US);
        if ("slow".equals(m) || "fast".equals(m) || "cycle".equals(m)) return m;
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
        return !(ballFound && (fy >= 0.56f || coverage >= 0.045f));
    }

    /**
     * Computes how many milliseconds Alpha2 should walk forward after bending down and seeing the
     * ball {@code gapCm} cm away from its white toes (leaving ~2.5 cm buffer so it stops right in
     * front of the ball instead of stepping over it!).
     */
    public static long computeCloseInWalkMs(float gapCm) {
        if (gapCm <= 0f) return 550L;
        float travelCm = Math.max(3.0f, gapCm - 2.5f);
        long ms = Math.round(travelCm * 145.0f);
        if (ms < 550L) return 550L;
        if (ms > 1850L) return 1850L;
        return ms;
    }

    /**
     * Detects the chosen colored soccer ball in an ARGB pixel buffer using HSV matching +
     * 4-connected flood-fill blob extraction with ball-like compactness &amp; background rejection.
     */
    public static BallDetection detectBall(int[] px, int w, int h, BallColor color,
            float prevFx, float prevFy, boolean hasPrev,
            boolean[] maskBuf, ColorTrackLogic.Scratch scratch) {
        if (px == null || color == null || w <= 0 || h <= 0) return BallDetection.none();
        int total = w * h;
        if (px.length < total) return BallDetection.none();
        boolean[] mask = (maskBuf != null && maskBuf.length >= total) ? maskBuf : new boolean[total];
        ColorTrackLogic.Scratch sc = (scratch != null) ? scratch : new ColorTrackLogic.Scratch();

        int matches = ColorTrackLogic.matchMask(px, total, mask,
                color.hMin, color.hMax, color.sMin, color.sMax, color.vMin, color.vMax);
        int minPx = Math.max(24, (int) Math.round(DEFAULT_MIN_PIXELS * (total / (160.0 * 120.0))));
        if (matches < minPx) return BallDetection.none();

        ColorTrackLogic.Blob best = ColorTrackLogic.pickBlob(mask, w, h, minPx, sc, prevFx, prevFy, hasPrev);
        if (best == null) return BallDetection.none();

        float coverage = best.count / (float) total;
        if (coverage > MAX_BALL_COVERAGE) {
            return BallDetection.none();
        }
        int bw = (best.x1 - best.x0) + 1;
        int bh = (best.y1 - best.y0) + 1;
        float aspect = bw / (float) Math.max(1, bh);
        boolean clippedBottom = best.y1 >= h - 3;
        // Reject extreme thin stripes/shadows unless the ball is partially clipped at the bottom edge by the feet
        if (!clippedBottom && (aspect > 3.6f || aspect < 0.28f)) {
            return BallDetection.none();
        }
        // For black balls specifically, require decent solidity so sparse dark floor noise doesn't fool it
        if (color == BallColor.BLACK) {
            float fillRatio = best.count / (float) Math.max(1, bw * bh);
            if (fillRatio < 0.32f) {
                return BallDetection.none();
            }
        }

        float fx = (best.sumX / (float) best.count) / (float) w;
        float fy = (best.sumY / (float) best.count) / (float) h;
        float fw = bw / (float) w;
        float fh = bh / (float) h;
        float bottomY = (best.y1 + 1) / (float) h;
        return new BallDetection(true, fx, fy, fw, fh, bottomY, coverage, best.count);
    }

    /**
     * Detects Alpha2's own two white rounded-rectangle feet at the bottom of a bent-down camera frame.
     *
     * <p>Empirically calibrated against Alpha2's real white matte plastic feet under warm indoor
     * lighting (tile, wood, cardboard, carpet): estimates background floor brightness &amp; saturation
     * from the upper-mid floor band, segments low-saturation bright white foot regions in the lower
     * half (excluding {@code ballMask}), and extracts compact rounded-rectangle left &amp; right foot
     * blobs touching/near the bottom edge to build a real-time centimeter ruler.</p>
     */
    public static FeetDetection detectWhiteFeet(int[] px, int w, int h,
            boolean[] ballMask, boolean[] workMask, ColorTrackLogic.Scratch scratch) {
        if (px == null || w <= 8 || h <= 8 || px.length < w * h) {
            return FeetDetection.fallback(Math.max(160, w));
        }
        int total = w * h;
        boolean[] footMask = (workMask != null && workMask.length >= total) ? workMask : new boolean[total];
        java.util.Arrays.fill(footMask, false);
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

        // 2) Segment bright white rounded-rectangle feet in lower half (y >= 44%)
        // On colored floors (cardboard, wood, colored rug: floorS > 0.28), white feet pop by LOW saturation!
        // On gray/beige tile (floorS <= 0.28), white feet pop by HIGHER brightness (V >= floorV + 0.08)!
        boolean coloredFloor = floorS > 0.28f;
        float maxFootS = coloredFloor ? Math.min(0.32f, Math.max(0.22f, floorS - 0.10f)) : 0.30f;
        float minFootV = coloredFloor ? 0.52f : Math.max(0.54f, floorV + 0.08f);

        int yStart = (int) (h * 0.44f);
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

        // 3) Extract compact rounded-rectangle foot blobs in left half and right half separately
        int minFootPx = Math.max(40, (int) Math.round(total * 0.010));
        int bottomReqY = (int) (h * 0.68f);
        int midX = w / 2;

        FootCandidate left = findBestFootInZone(footMask, w, h, 0, midX + Math.max(2, w / 20),
                yStart, bottomReqY, minFootPx, sc);
        FootCandidate right = findBestFootInZone(footMask, w, h, midX - Math.max(2, w / 20), w,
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
                    left.cx, left.toeY, left.fw,
                    right.cx, right.toeY, right.fw,
                    toeLineY, pxPerCm);
        } else if (left != null) {
            float pxPerCm = clamp((left.fw * w) / ALPHA2_FOOT_WIDTH_CM, minPxPerCm, maxPxPerCm);
            return new FeetDetection(true, false,
                    left.cx, left.toeY, left.fw,
                    0.66f, left.toeY, left.fw,
                    left.toeY, pxPerCm);
        } else if (right != null) {
            float pxPerCm = clamp((right.fw * w) / ALPHA2_FOOT_WIDTH_CM, minPxPerCm, maxPxPerCm);
            return new FeetDetection(false, true,
                    0.34f, right.toeY, right.fw,
                    right.cx, right.toeY, right.fw,
                    right.toeY, pxPerCm);
        }
        return FeetDetection.fallback(w);
    }

    private static final class FootCandidate {
        final float cx;
        final float toeY;
        final float fw;
        final int count;

        FootCandidate(float cx, float toeY, float fw, int count) {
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
                if (fw < 0.08f || fw > 0.48f || fh < 0.06f || fh > 0.56f) continue;
                float fillRatio = count / (float) Math.max(1, bw * bh);
                if (fillRatio < 0.45f) continue;
                float aspect = bw / (float) Math.max(1, bh);
                if (aspect < 0.35f || aspect > 3.2f) continue;

                // Prefer compact, solid rounded rectangles anchored closest to the bottom edge
                float bottomBonus = (by1 >= h - 4) ? 1.35f : 1.0f;
                float score = count * fillRatio * bottomBonus;
                if (score > bestScore) {
                    bestScore = score;
                    float fcx = (sumX / (float) count) / (float) w;
                    float fToeY = by0 / (float) h;
                    best = new FootCandidate(fcx, fToeY, fw, count);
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
     * Decides the next upright soccer action given live ball detection, sonar distance (or -1),
     * and last-seen side memory.
     *
     * <p><b>CRITICAL:</b> Standing upright even at 155 deg head tilt, Alpha2's camera cannot see
     * the 0..30 cm zone in front of its toes! Therefore upright mode <b>NEVER blindly kicks</b> —
     * as soon as the ball enters close range near the bottom of the frame, it returns
     * {@link SoccerAction#BEND_CHECK_FEET} so the robot bends down deeply (+40 deg), detects its
     * two white feet, measures the exact centimeter gap, and ONLY kicks when within a few cm!</p>
     */
    public static SoccerAction decideAction(BallDetection det, int sonarCm,
            boolean lastSeenLeft, boolean preferLeftOnCenter) {
        if (det == null || !det.found) {
            return lastSeenLeft ? SoccerAction.SEARCH_TURN_LEFT : SoccerAction.SEARCH_TURN_RIGHT;
        }

        float dx = det.fx - 0.50f;
        float absDx = Math.abs(dx);

        // Ball is entering the close approach zone at the bottom of the upright 155-deg camera
        // -> bend down deeply (+40 deg) to inspect white feet and exact cm distance!
        boolean enterCloseVerify = det.fy >= 0.72f
                || det.bottomY >= 0.88f
                || (sonarCm > 0 && sonarCm <= 26 && det.fy >= 0.52f);

        if (enterCloseVerify) {
            if (absDx > 0.26f) {
                return dx < 0f ? SoccerAction.STEER_LEFT : SoccerAction.STEER_RIGHT;
            }
            return SoccerAction.BEND_CHECK_FEET;
        }

        // Far/mid-range approach: align then walk smoothly toward the ball
        if (dx < -0.20f) {
            return SoccerAction.STEER_LEFT;
        }
        if (dx > 0.20f) {
            return SoccerAction.STEER_RIGHT;
        }

        return SoccerAction.CHASE_FORWARD;
    }

    /**
     * Decides the next action while bent down deeply (+40 deg torso + 155 deg head tilt), using
     * Alpha2's detected two white rounded-rectangle feet to measure the exact centimeter gap from
     * the front of the toes to the ball!
     *
     * <ul>
     *   <li>If {@code gapCm <= MAX_KICK_GAP_CM (7.5 cm)} and lined up in front of left/right foot:
     *       returns {@link SoccerAction#KICK_LEFT} or {@link SoccerAction#KICK_RIGHT}!</li>
     *   <li>If {@code gapCm > 7.5 cm} (still too far, e.g. 15 cm away!): returns
     *       {@link SoccerAction#CHASE_FORWARD} (or {@code STEER_LEFT}/{@code STEER_RIGHT}) with
     *       the measured {@code gapCm} so the robot walks closer and bends down again to confirm!</li>
     * </ul>
     */
    public static BentDownDecision decideBentDownAction(BallDetection ball, FeetDetection feet,
            int headPanDeg, int frameW, int frameH, boolean preferLeftOnCenter) {
        if (ball == null || !ball.found) {
            return new BentDownDecision(null, -1f, feet != null && feet.foundAny);
        }
        FeetDetection effFeet = (feet != null) ? feet : FeetDetection.fallback(Math.max(160, frameW));
        int fh = Math.max(60, frameH);

        // Pick the front toe line of the foot closest laterally to the ball (or combined toe line)
        float refToeY = effFeet.toeLineY;
        if (effFeet.foundLeft && effFeet.foundRight) {
            refToeY = (Math.abs(ball.fx - effFeet.leftCenterX) <= Math.abs(ball.fx - effFeet.rightCenterX))
                    ? effFeet.leftToeY : effFeet.rightToeY;
        } else if (effFeet.foundLeft) {
            refToeY = effFeet.leftToeY;
        } else if (effFeet.foundRight) {
            refToeY = effFeet.rightToeY;
        }

        // Exact centimeter distance from the front of the white toes to the closest edge of the ball
        float gapPx = (refToeY - ball.bottomY) * fh;
        float gapCm = Math.max(0f, gapPx / Math.max(1.0f, effFeet.pixelsPerCm));

        ForwardKickPlanner.ItemLegEstimate est = ForwardKickPlanner.detectItemLeg(
                true, ball.fx, ball.fy, headPanDeg, -1);

        if (gapCm <= MAX_KICK_GAP_CM) {
            // Ball is confirmed within just a few centimeters of the white toes!
            if (Math.abs(est.bearingDeg) <= 26.0) {
                boolean useLeft;
                if (effFeet.foundLeft && effFeet.foundRight && headPanDeg == ForwardKickPlanner.HEAD_PAN_HOME) {
                    float dLeft = Math.abs(ball.fx - effFeet.leftCenterX);
                    float dRight = Math.abs(ball.fx - effFeet.rightCenterX);
                    if (Math.abs(dLeft - dRight) < 0.05f) {
                        useLeft = preferLeftOnCenter;
                    } else {
                        useLeft = (dLeft < dRight);
                    }
                } else if ("center".equals(est.legZone)) {
                    useLeft = preferLeftOnCenter;
                } else if ("left".equals(est.recommendedLeg)) {
                    useLeft = true;
                } else {
                    useLeft = false;
                }
                return new BentDownDecision(
                        useLeft ? SoccerAction.KICK_LEFT : SoccerAction.KICK_RIGHT,
                        gapCm, effFeet.foundAny);
            }
            // Right beside the feet, off to the side -> pivot cleanly to put a foot behind it!
            return new BentDownDecision(
                    est.bearingDeg < 0.0 ? SoccerAction.STEER_LEFT : SoccerAction.STEER_RIGHT,
                    gapCm, effFeet.foundAny);
        }

        // Ball is STILL too far from the toes (> 7.5 cm) -> NEVER kick empty air! Align or step closer!
        if (est.bearingDeg < -14.0) {
            return new BentDownDecision(SoccerAction.STEER_LEFT, gapCm, effFeet.foundAny);
        }
        if (est.bearingDeg > 14.0) {
            return new BentDownDecision(SoccerAction.STEER_RIGHT, gapCm, effFeet.foundAny);
        }
        return new BentDownDecision(SoccerAction.CHASE_FORWARD, gapCm, effFeet.foundAny);
    }

    /** Backwards-compatible overload using fallback foot geometry. */
    public static SoccerAction decideBentDownAction(BallDetection det, int headPanDeg,
            boolean preferLeftOnCenter) {
        return decideBentDownAction(det, FeetDetection.fallback(160), headPanDeg, 160, 120,
                preferLeftOnCenter).action;
    }
}
