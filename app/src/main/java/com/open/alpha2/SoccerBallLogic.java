package com.open.alpha2;

import java.util.Locale;

/**
 * Pure-Java autonomous soccer ball vision &amp; state-machine decision engine for Alpha2.
 *
 * <p>Supports all 7 user-selectable ball colors ({@code red}, {@code yellow}, {@code blue},
 * {@code green}, {@code pink}, {@code orange}, {@code black}), filters out floor/wall background
 * artifacts via compactness &amp; size bounds, selects right vs. left leg kicks via
 * {@link ForwardKickPlanner}, and keeps Soccer's own Slow/Fast/Cycle walking mode strictly
 * isolated from global Home/Autonomous walking.</p>
 *
 * <p>Zero Android framework imports so this entire engine is directly JVM unit-testable.</p>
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

    /** Supported soccer ball colors with calibrated indoor HSV ranges. */
    public enum BallColor {
        RED("red", "Red", "#ef4444",       340f,  14f, 0.42f, 1.00f, 0.22f, 1.00f),
        YELLOW("yellow", "Yellow", "#eab308", 40f, 72f, 0.42f, 1.00f, 0.35f, 1.00f),
        BLUE("blue", "Blue", "#3b82f6",    190f, 258f, 0.38f, 1.00f, 0.20f, 1.00f),
        GREEN("green", "Green", "#22c55e",  78f, 165f, 0.32f, 1.00f, 0.20f, 1.00f),
        PINK("pink", "Pink", "#ec4899",    290f, 338f, 0.28f, 1.00f, 0.32f, 1.00f),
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
        public final float bottomY;  // 0..1 bottom edge Y (close to 1.0 = right at robot's feet!)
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

    /** High-level autonomous soccer decision for one control step. */
    public enum SoccerAction {
        SEARCH_TURN_LEFT,
        SEARCH_TURN_RIGHT,
        STEER_LEFT,
        STEER_RIGHT,
        CHASE_FORWARD,
        KICK_LEFT,
        KICK_RIGHT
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
     * Decides the next soccer action given live ball detection, sonar distance (or -1),
     * last-seen side memory, and alternating leg toggle for dead-center balls.
     */
    public static SoccerAction decideAction(BallDetection det, int sonarCm,
            boolean lastSeenLeft, boolean preferLeftOnCenter) {
        if (det == null || !det.found) {
            return lastSeenLeft ? SoccerAction.SEARCH_TURN_LEFT : SoccerAction.SEARCH_TURN_RIGHT;
        }

        float dx = det.fx - 0.50f;
        float absDx = Math.abs(dx);

        // Looking all the way down at 155 deg, the ball is ONLY within actual foot-strike reach
        // (~0..12 cm in front of toes) when it hits the very bottom edge of the camera frame —
        // NOT when it is still a foot (~30 cm) away!
        boolean inKickDistance = (det.bottomY >= 0.94f && det.fy >= 0.78f)
                || (det.fy >= 0.86f && det.bottomY >= 0.90f)
                || (sonarCm > 0 && sonarCm <= 13 && det.fy >= 0.76f && det.bottomY >= 0.88f);

        if (inKickDistance && absDx <= 0.28f) {
            ForwardKickPlanner.ItemLegEstimate est = ForwardKickPlanner.detectItemLeg(
                    true, det.fx, det.fy, ForwardKickPlanner.HEAD_PAN_HOME, sonarCm);
            boolean useLeft;
            if ("center".equals(est.legZone)) {
                useLeft = preferLeftOnCenter;
            } else if ("left".equals(est.recommendedLeg)) {
                useLeft = true;
            } else {
                useLeft = false;
            }
            return useLeft ? SoccerAction.KICK_LEFT : SoccerAction.KICK_RIGHT;
        }

        // If ball is close but slightly outside kick corridor, steer sharply to align a foot!
        float steerThresh = inKickDistance ? 0.14f : 0.20f;
        if (dx < -steerThresh) {
            return SoccerAction.STEER_LEFT;
        }
        if (dx > steerThresh) {
            return SoccerAction.STEER_RIGHT;
        }

        return SoccerAction.CHASE_FORWARD;
    }

    /**
     * Decides the next action after bending forward to look straight down at the robot's feet
     * (triggered when the ball was being chased and dropped below the upright camera's FOV).
     *
     * @return {@code KICK_LEFT}/{@code KICK_RIGHT} if the ball is right at the toes,
     *         {@code STEER_LEFT}/{@code STEER_RIGHT} if off to the side,
     *         {@code CHASE_FORWARD} if still slightly out ahead, or {@code null} if not seen.
     */
    public static SoccerAction decideBentDownAction(BallDetection det, int headPanDeg,
            boolean preferLeftOnCenter) {
        if (det == null || !det.found) {
            return null;
        }
        ForwardKickPlanner.ItemLegEstimate est = ForwardKickPlanner.detectItemLeg(
                true, det.fx, det.fy, headPanDeg, -1);

        // While bent forward (+19 deg torso + 155 deg head = ~54 deg straight down at the toes),
        // the 0..14 cm strike zone right in front of the feet occupies the lower half of the image.
        boolean atFeetKickZone = det.fy >= 0.44f || det.bottomY >= 0.62f;
        if (atFeetKickZone) {
            if (Math.abs(est.bearingDeg) <= 28.0) {
                boolean useLeft;
                if ("center".equals(est.legZone)) {
                    useLeft = preferLeftOnCenter;
                } else if ("left".equals(est.recommendedLeg)) {
                    useLeft = true;
                } else {
                    useLeft = false;
                }
                return useLeft ? SoccerAction.KICK_LEFT : SoccerAction.KICK_RIGHT;
            }
            return est.bearingDeg < 0.0 ? SoccerAction.STEER_LEFT : SoccerAction.STEER_RIGHT;
        }

        // Ball is visible on the floor while bent down, but still slightly ahead of toe reach
        if (est.bearingDeg < -16.0) return SoccerAction.STEER_LEFT;
        if (est.bearingDeg > 16.0) return SoccerAction.STEER_RIGHT;
        return SoccerAction.CHASE_FORWARD;
    }
}
