package com.open.alpha2;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Fast, zero-dependency on-device visual perception for Open Alpha2 (API 19+ safe).
 *
 * <p>Provides:
 * <ul>
 *   <li>Real-time detection of a standing person's legs / lower body (vertical twin-pillar
 *       geometry + vertical/horizontal edge anisotropy + floor-contact continuity) so the
 *       43 cm tall robot tilts its head UP to see the person's face.</li>
 *   <li>Visual wall / flat close-surface obstacle detection fused with ultrasonic sonar.</li>
 *   <li>Compact 76-dim face + portrait appearance signature for fast local person matching
 *       paired with Xiaozhi AI vision identification.</li>
 *   <li>Structured AI Vision tag parsing ([PERSON:Name], [LEGS], [WALL], [OBJECT:...],
 *       [CLEAR], and navigation intents).</li>
 * </ul>
 */
public final class CameraPerception {

    private static final int GRID_W = 80;
    private static final int GRID_H = 60;
    public static final int SIGNATURE_DIM = 76; // 64 (8x8 normalized luma) + 12 (color histogram)
    public static final int SIGNATURE_V2_DIM = 128; // 64 (8x8 box-avg luma) + 32 (4x4 Sobel grads) + 32 (4x4 opp chroma)
    /**
     * Discriminative eye-aligned V3 face descriptor (256 dims, 3 zero-mean L2-normalized blocks):
     *   [0..63]   8x8 signed DoG illumination-normalized face appearance inside oval mask
     *   [64..191] 4x4 x 8-orientation centered HOG gradient descriptor on DoG patch
     *   [192..255] 4x4 x 4-channel cheek-skin-relative contrast (dRG, dYB, dLuma, texture)
     */
    public static final int SIGNATURE_V3_DIM = 256;

    /** Immutable normalized eye-aligned face detection returned per frame (no shared mutable race). */
    public static final class FaceBox {
        public final float midX;      // [0..1] eye midpoint X
        public final float midY;      // [0..1] eye midpoint Y
        public final float eyesDist;  // normalized by image width
        public final float fx;        // [0..1] face box center X
        public final float fy;        // [0..1] face box center Y
        public final float fw;        // [0..1] face box width
        public final float fh;        // [0..1] face box height
        public final float confidence;
        public final float rollDeg;   // in-plane roll angle in degrees (clamped during warp)

        public FaceBox(float midX, float midY, float eyesDist, float fx, float fy,
                float fw, float fh, float confidence, float rollDeg) {
            this.midX = midX;
            this.midY = midY;
            this.eyesDist = eyesDist;
            this.fx = fx;
            this.fy = fy;
            this.fw = fw;
            this.fh = fh;
            this.confidence = confidence;
            this.rollDeg = rollDeg;
        }
    }

    private static final Pattern TAG_PERSON = Pattern.compile("\\[PERSON:([^\\]]+)\\]", Pattern.CASE_INSENSITIVE);
    private static final Pattern TAG_OBJECT = Pattern.compile("\\[OBJECT:([^\\]]+)\\]", Pattern.CASE_INSENSITIVE);
    private static final Pattern ALL_TAGS = Pattern.compile(
            "(?i)\\[(WAVE|STEP_BACK|TURN_LEFT|TURN_RIGHT|FORWARD|LEGS|WALL|CLEAR|NOTHING|PERSON:[^\\]]*|OBJECT:[^\\]]*)\\]");

    private CameraPerception() {}

    public static final class FrameAnalysis {
        public final boolean legsDetected;
        public final float legsConfidence;
        public final float legsCenterX;
        public final boolean wallDetected;
        public final float wallConfidence;
        public final float meanLuma;
        public final float edgeRatio;
        public final String primaryScene; // "person", "legs", "wall", "kickable", "obstacle", "objects", "clear"
        public final boolean kickableItemDetected;
        public final float kickableConfidence;
        public final float kickableCenterX;
        public final float kickableCenterY;
        public final float kickableSizeFrac;

        public FrameAnalysis(boolean legsDetected, float legsConfidence, float legsCenterX,
                boolean wallDetected, float wallConfidence, float meanLuma, float edgeRatio,
                String primaryScene) {
            this(legsDetected, legsConfidence, legsCenterX, wallDetected, wallConfidence,
                    meanLuma, edgeRatio, primaryScene, false, 0f, 0.5f, 0.75f, 0f);
        }

        public FrameAnalysis(boolean legsDetected, float legsConfidence, float legsCenterX,
                boolean wallDetected, float wallConfidence, float meanLuma, float edgeRatio,
                String primaryScene, boolean kickableItemDetected, float kickableConfidence,
                float kickableCenterX, float kickableSizeFrac) {
            this(legsDetected, legsConfidence, legsCenterX, wallDetected, wallConfidence,
                    meanLuma, edgeRatio, primaryScene, kickableItemDetected, kickableConfidence,
                    kickableCenterX, 0.75f, kickableSizeFrac);
        }

        public FrameAnalysis(boolean legsDetected, float legsConfidence, float legsCenterX,
                boolean wallDetected, float wallConfidence, float meanLuma, float edgeRatio,
                String primaryScene, boolean kickableItemDetected, float kickableConfidence,
                float kickableCenterX, float kickableCenterY, float kickableSizeFrac) {
            this.legsDetected = legsDetected;
            this.legsConfidence = legsConfidence;
            this.legsCenterX = legsCenterX;
            this.wallDetected = wallDetected;
            this.wallConfidence = wallConfidence;
            this.meanLuma = meanLuma;
            this.edgeRatio = edgeRatio;
            this.primaryScene = primaryScene;
            this.kickableItemDetected = kickableItemDetected;
            this.kickableConfidence = kickableConfidence;
            this.kickableCenterX = kickableCenterX;
            this.kickableCenterY = kickableCenterY;
            this.kickableSizeFrac = kickableSizeFrac;
        }
    }

    public static final class AiSceneTags {
        public final String personName; // "" if none, "Unknown" if unnamed person, else recognized name
        public final boolean personSeen;
        public final boolean legsSeen;
        public final boolean wallSeen;
        public final List<String> objects;
        public final String navIntent;  // WAVE / STEP_BACK / TURN_LEFT / TURN_RIGHT / FORWARD / ""
        public final String cleanText;

        public AiSceneTags(String personName, boolean personSeen, boolean legsSeen, boolean wallSeen,
                List<String> objects, String navIntent, String cleanText) {
            this.personName = personName;
            this.personSeen = personSeen;
            this.legsSeen = legsSeen;
            this.wallSeen = wallSeen;
            this.objects = objects;
            this.navIntent = navIntent;
            this.cleanText = cleanText;
        }
    }

    /** Decodes JPEG at low resolution and analyzes for legs, walls, and scene structure. */
    public static FrameAnalysis analyzeJpeg(byte[] jpeg, int sonarCm, int sonarThresholdCm, int faceCount) {
        if (jpeg == null || jpeg.length == 0) {
            return new FrameAnalysis(false, 0f, 0.5f, false, 0f, 0f, 0f, "clear");
        }
        Bitmap bmp = null;
        try {
            BitmapFactory.Options opts = new BitmapFactory.Options();
            opts.inPreferredConfig = Bitmap.Config.RGB_565;
            opts.inSampleSize = 4;
            bmp = BitmapFactory.decodeByteArray(jpeg, 0, jpeg.length, opts);
            if (bmp == null) {
                return new FrameAnalysis(false, 0f, 0.5f, false, 0f, 0f, 0f, "clear");
            }
            return analyzeBitmap(bmp, sonarCm, sonarThresholdCm, faceCount);
        } catch (Throwable t) {
            return new FrameAnalysis(false, 0f, 0.5f, false, 0f, 0f, 0f, "clear");
        } finally {
            if (bmp != null) {
                try { bmp.recycle(); } catch (Throwable ignored) {}
            }
        }
    }

    /** Analyzes an already-decoded Bitmap (e.g. inside FaceTrackCenter) in ~2-4 ms. */
    public static FrameAnalysis analyzeBitmap(Bitmap bmp, int sonarCm, int sonarThresholdCm, int faceCount) {
        if (bmp == null || bmp.getWidth() < 16 || bmp.getHeight() < 16) {
            return new FrameAnalysis(false, 0f, 0.5f, false, 0f, 0f, 0f, "clear");
        }
        final int bw = bmp.getWidth();
        final int bh = bmp.getHeight();
        final int gw = GRID_W;
        final int gh = GRID_H;

        final int[] luma = new int[gw * gh];
        final int[] rCh = new int[gw * gh];
        final int[] gCh = new int[gw * gh];
        final int[] bCh = new int[gw * gh];

        double sumLuma = 0.0;
        for (int gy = 0; gy < gh; gy++) {
            int sy = (gy * bh) / gh;
            int rowOff = gy * gw;
            for (int gx = 0; gx < gw; gx++) {
                int sx = (gx * bw) / gw;
                int px = bmp.getPixel(sx, sy);
                int r = (px >> 16) & 0xFF;
                int g = (px >> 8) & 0xFF;
                int b = px & 0xFF;
                int yVal = (r * 77 + g * 150 + b * 29) >> 8;
                luma[rowOff + gx] = yVal;
                rCh[rowOff + gx] = r;
                gCh[rowOff + gx] = g;
                bCh[rowOff + gx] = b;
                sumLuma += yVal;
            }
        }

        final float meanLuma = (float) (sumLuma / (gw * gh));

        // 1) Central-upper region stats for Wall / Flat Surface detection (y: 12%..72%, x: 10%..90%)
        int ux0 = (int) (gw * 0.10f);
        int ux1 = (int) (gw * 0.90f);
        int uy0 = (int) (gh * 0.12f);
        int uy1 = (int) (gh * 0.72f);
        double upperLumaSum = 0.0;
        double upperLumaSqSum = 0.0;
        int upperCount = 0;
        int upperStrongEdges = 0;
        double upperTotalGrad = 0.0;

        for (int y = uy0; y < uy1; y++) {
            int row = y * gw;
            for (int x = ux0; x < ux1; x++) {
                int c = luma[row + x];
                upperLumaSum += c;
                upperLumaSqSum += c * (double) c;
                upperCount++;
                int gxGrad = Math.abs(luma[row + x + 1] - luma[row + x - 1]);
                int gyGrad = Math.abs(luma[(y + 1) * gw + x] - luma[(y - 1) * gw + x]);
                int mag = gxGrad + gyGrad;
                upperTotalGrad += mag;
                if (mag >= 28) upperStrongEdges++;
            }
        }
        double upperMean = upperCount > 0 ? upperLumaSum / upperCount : meanLuma;
        double upperVar = upperCount > 0 ? Math.max(0.0, (upperLumaSqSum / upperCount) - upperMean * upperMean) : 0.0;
        float upperStd = (float) Math.sqrt(upperVar);
        float edgeRatio = upperCount > 0 ? (float) upperStrongEdges / upperCount : 0f;
        float meanGrad = upperCount > 0 ? (float) (upperTotalGrad / upperCount) : 0f;

        int effThreshold = sonarThresholdCm > 0 ? sonarThresholdCm : 45;
        boolean sonarClose = sonarCm > 0 && sonarCm <= effThreshold;
        boolean visualFlatSurface = meanLuma >= 22f && edgeRatio < 0.068f && upperStd < 26f && meanGrad < 11.5f;

        float wallConf = 0f;
        if (sonarClose && visualFlatSurface) {
            wallConf = 0.95f;
        } else if (sonarClose && edgeRatio < 0.14f) {
            wallConf = 0.82f;
        } else if (visualFlatSurface && (sonarCm <= 0 || sonarCm <= 95)) {
            float flatness = Math.max(0f, Math.min(1f, (0.068f - edgeRatio) / 0.055f));
            float lowStd = Math.max(0f, Math.min(1f, (26f - upperStd) / 20f));
            wallConf = 0.56f + 0.34f * (0.6f * flatness + 0.4f * lowStd);
        }
        boolean wallDetected = wallConf >= 0.68f && faceCount == 0;

        // 2) Person's Legs / Lower-Body Detection (runs when no face is currently visible)
        float legsConf = 0f;
        float legsCenterX = 0.5f;

        if (faceCount == 0 && meanLuma >= 18f) {
            // Compute vertical vs horizontal edge energy in lower-middle band (y: 18%..94%, x: 8%..92%)
            int lx0 = (int) (gw * 0.08f);
            int lx1 = (int) (gw * 0.92f);
            int ly0 = (int) (gh * 0.18f);
            int ly1 = (int) (gh * 0.94f);
            int midY = (int) (gh * 0.55f);

            double sumVertEdge = 0.0;
            double sumHorizEdge = 0.0;
            float[] colVertEdge = new float[gw];
            float[] colUpperVert = new float[gw];
            float[] colLowerVert = new float[gw];
            float[] colBottomDarkOrCloth = new float[gw];

            // Estimate outer border background color from top-left and top-right corners
            int bgR = 0, bgG = 0, bgB = 0, bgN = 0;
            for (int y = 2; y < gh / 3; y++) {
                int row = y * gw;
                for (int x = 1; x < 6; x++) {
                    bgR += rCh[row + x] + rCh[row + (gw - 1 - x)];
                    bgG += gCh[row + x] + gCh[row + (gw - 1 - x)];
                    bgB += bCh[row + x] + bCh[row + (gw - 1 - x)];
                    bgN += 2;
                }
            }
            if (bgN > 0) { bgR /= bgN; bgG /= bgN; bgB /= bgN; }

            int totalCells = 0;
            int strongVertCells = 0;
            for (int y = ly0; y < ly1; y++) {
                int row = y * gw;
                for (int x = lx0; x < lx1; x++) {
                    int vEdge = Math.abs(luma[row + x + 1] - luma[row + x - 1]);
                    int hEdge = Math.abs(luma[(y + 1) * gw + x] - luma[(y - 1) * gw + x]);
                    sumVertEdge += vEdge;
                    sumHorizEdge += hEdge;
                    totalCells++;
                    if (vEdge >= 16 && vEdge > hEdge) {
                        strongVertCells++;
                        colVertEdge[x] += vEdge;
                        if (y < midY) colUpperVert[x] += 1f;
                        else colLowerVert[x] += 1f;
                    }
                    if (y >= midY) {
                        int dr = Math.abs(rCh[row + x] - bgR);
                        int dg = Math.abs(gCh[row + x] - bgG);
                        int db = Math.abs(bCh[row + x] - bgB);
                        if (dr + dg + db > 65) {
                            colBottomDarkOrCloth[x] += 1f;
                        }
                    }
                }
            }

            float vToHRatio = (float) ((sumVertEdge + 1.0) / (sumHorizEdge + 1.0));
            float vertDensity = totalCells > 0 ? (float) strongVertCells / totalCells : 0f;

            // Smooth column vertical-edge profile and count distinct continuous vertical boundary pillars
            float[] smoothCol = new float[gw];
            float maxCol = 0f;
            for (int x = lx0 + 1; x < lx1 - 1; x++) {
                float v = (colVertEdge[x - 1] + 2f * colVertEdge[x] + colVertEdge[x + 1]) * 0.25f;
                smoothCol[x] = v;
                if (v > maxCol) maxCol = v;
            }

            List<Integer> pillarEdges = new ArrayList<>();
            float peakThresh = Math.max(140f, maxCol * 0.42f);
            int lastPeak = -10;
            int continuousCols = 0;
            float weightedXSum = 0f;
            float weightSum = 0f;

            for (int x = lx0 + 2; x < lx1 - 2; x++) {
                boolean spansTopAndBottom = colUpperVert[x] >= 3f && colLowerVert[x] >= 3f;
                if (spansTopAndBottom) {
                    continuousCols++;
                    weightedXSum += x * smoothCol[x];
                    weightSum += smoothCol[x];
                }
                if (smoothCol[x] >= peakThresh
                        && smoothCol[x] >= smoothCol[x - 1]
                        && smoothCol[x] >= smoothCol[x + 1]
                        && (x - lastPeak) >= 4
                        && (colUpperVert[x] + colUpperVert[x - 1] + colUpperVert[x + 1]) >= 4f
                        && (colLowerVert[x] + colLowerVert[x - 1] + colLowerVert[x + 1]) >= 4f) {
                    pillarEdges.add(x);
                    lastPeak = x;
                }
            }

            // Compute foreground bottom contact coverage across central columns
            int fgBottomCols = 0;
            int bottomBandRows = Math.max(1, ly1 - midY);
            for (int x = lx0; x < lx1; x++) {
                if (colBottomDarkOrCloth[x] >= bottomBandRows * 0.45f) {
                    fgBottomCols++;
                }
            }
            float fgBottomFrac = (float) fgBottomCols / Math.max(1, (lx1 - lx0));

            int numEdges = pillarEdges.size();
            boolean goodSpan = false;
            if (numEdges >= 2) {
                int span = pillarEdges.get(numEdges - 1) - pillarEdges.get(0);
                float spanFrac = (float) span / gw;
                // Human legs in front of a 43cm robot span ~16%..82% of horizontal FOV
                goodSpan = spanFrac >= 0.16f && spanFrac <= 0.84f;
                if (weightSum > 0f) {
                    legsCenterX = Math.max(0.1f, Math.min(0.9f, (weightedXSum / weightSum) / gw));
                } else {
                    legsCenterX = ((pillarEdges.get(0) + pillarEdges.get(numEdges - 1)) * 0.5f) / gw;
                }
            }

            // Combine vertical-anisotropy, vertical pillar count (2-4 edges = 1-2 legs),
            // floor-to-top continuity, and sonar human-standing proximity (26..170 cm)
            if (!visualFlatSurface && vertDensity >= 0.032f && vToHRatio >= 1.18f && numEdges >= 2 && goodSpan) {
                float score = 0f;
                // Vertical anisotropy score (0..0.32)
                score += Math.min(0.32f, (vToHRatio - 1.10f) * 0.48f);
                // Twin-leg / pillar geometry (2 edges = 1 close leg or silhouette; 3-5 edges = 2 legs!)
                if (numEdges >= 3 && numEdges <= 6) {
                    score += 0.28f;
                } else if (numEdges == 2) {
                    score += 0.17f;
                } else {
                    score += 0.10f; // busy vertical clutter (blinds/bookshelf) penalized
                }
                // Vertical continuity spanning both upper & lower frame (0..0.22)
                score += Math.min(0.22f, (continuousCols / 12f) * 0.22f);
                // Foreground floor-contact fill (not empty background, not solid wall)
                if (fgBottomFrac >= 0.18f && fgBottomFrac <= 0.85f) {
                    score += 0.14f;
                }
                // Sonar proximity boost: person standing 26..170 cm in front of robot
                if (sonarCm >= 26 && sonarCm <= 170) {
                    score += 0.14f;
                } else if (sonarCm > 0 && sonarCm < 22) {
                    score -= 0.18f; // too close to be legs, likely pressed against wall
                }
                legsConf = Math.max(0f, Math.min(1f, score));
            }
        }

        boolean legsDetected = legsConf >= 0.58f && !wallDetected;

        // 3) Good-sized kickable floor-item detection (lower floor zone y: 52%..95%, x: 10%..90%)
        //    Looks for a distinct compact object (ball, bottle, cup, plushie, small box) contrasting
        //    against the surrounding floor—excluding tiny floor specks, huge walls, and human legs.
        //    Runs even when a face is visible in the upper frame so the robot still knows which leg
        //    a floor item is sitting in front of (roaming auto-kick keeps its own face safety check).
        float kickConf = 0f;
        float kickCenterX = 0.5f;
        float kickCenterY = 0.75f;
        float kickSizeFrac = 0f;
        if (!wallDetected && !legsDetected && !visualFlatSurface && meanLuma >= 20f) {
            int ky0 = (int) (gh * 0.52f);
            int ky1 = (int) (gh * 0.95f);
            int kx0 = (int) (gw * 0.10f);
            int kx1 = (int) (gw * 0.90f);

            // Estimate floor background color from outer lower-left and lower-right border strips
            int flR = 0, flG = 0, flB = 0, flN = 0;
            int borderEnd = Math.max(2, Math.min(8, kx0));
            for (int y = ky0; y < ky1; y++) {
                int row = y * gw;
                for (int x = 1; x < borderEnd; x++) {
                    flR += rCh[row + x] + rCh[row + (gw - 1 - x)];
                    flG += gCh[row + x] + gCh[row + (gw - 1 - x)];
                    flB += bCh[row + x] + bCh[row + (gw - 1 - x)];
                    flN += 2;
                }
            }
            if (flN > 0) { flR /= flN; flG /= flN; flB /= flN; }

            int[] colHits = new int[gw];
            int[] rowHits = new int[gh];
            int totalFg = 0;
            float weightedX = 0f;
            float weightedY = 0f;
            int totalColorDiff = 0;
            int strongEdgeHits = 0;

            for (int y = ky0; y < ky1; y++) {
                int row = y * gw;
                for (int x = kx0; x < kx1; x++) {
                    int cDiff = Math.abs(rCh[row + x] - flR)
                            + Math.abs(gCh[row + x] - flG)
                            + Math.abs(bCh[row + x] - flB);
                    int gxGrad = Math.abs(luma[row + x + 1] - luma[row + x - 1]);
                    int gyGrad = Math.abs(luma[(y + 1) * gw + x] - luma[(y - 1) * gw + x]);
                    int grad = gxGrad + gyGrad;
                    if (cDiff >= 56 || grad >= 28) {
                        colHits[x]++;
                        rowHits[y]++;
                        totalFg++;
                        weightedX += x;
                        weightedY += y;
                        totalColorDiff += cDiff;
                        if (grad >= 28) strongEdgeHits++;
                    }
                }
            }

            int bandW = Math.max(1, kx1 - kx0);
            int bandH = Math.max(1, ky1 - ky0);
            int bandArea = bandW * bandH;
            float areaFrac = (float) totalFg / bandArea;

            // Find the largest contiguous horizontal object span in the floor zone
            int colMinHits = Math.max(3, Math.round(bandH * 0.22f));
            int bestStart = -1, bestEnd = -1, bestSpan = 0;
            int curStart = -1;
            for (int x = kx0; x < kx1; x++) {
                if (colHits[x] >= colMinHits) {
                    if (curStart < 0) curStart = x;
                } else if (curStart >= 0) {
                    int span = x - curStart;
                    if (span > bestSpan) { bestSpan = span; bestStart = curStart; bestEnd = x - 1; }
                    curStart = -1;
                }
            }
            if (curStart >= 0) {
                int span = kx1 - curStart;
                if (span > bestSpan) { bestSpan = span; bestStart = curStart; bestEnd = kx1 - 1; }
            }

            int rowMinHits = Math.max(3, Math.round(Math.max(4, bestSpan) * 0.24f));
            int minY = ky1, maxY = ky0 - 1;
            if (bestSpan > 0) {
                for (int y = ky0; y < ky1; y++) {
                    if (rowHits[y] >= rowMinHits) {
                        if (y < minY) minY = y;
                        if (y > maxY) maxY = y;
                    }
                }
            }

            int spanH = (maxY >= minY) ? (maxY - minY + 1) : 0;
            float wFrac = (float) bestSpan / gw;
            float hFrac = (float) spanH / gh;
            kickSizeFrac = wFrac * hFrac;

            // Measure fill density & foreground mass centroid strictly inside the candidate bounding box
            int boxFg = 0;
            float boxSumX = 0f;
            float boxSumY = 0f;
            int boxCells = Math.max(1, bestSpan * spanH);
            if (bestStart >= 0 && spanH > 0) {
                for (int y = minY; y <= maxY; y++) {
                    int row = y * gw;
                    for (int x = bestStart; x <= bestEnd; x++) {
                        int cDiff = Math.abs(rCh[row + x] - flR)
                                + Math.abs(gCh[row + x] - flG)
                                + Math.abs(bCh[row + x] - flB);
                        int grad = Math.abs(luma[row + x + 1] - luma[row + x - 1])
                                + Math.abs(luma[(y + 1) * gw + x] - luma[(y - 1) * gw + x]);
                        if (cDiff >= 56 || grad >= 28) {
                            boxFg++;
                            boxSumX += x + 0.5f;
                            boxSumY += y + 0.5f;
                        }
                    }
                }
            }
            float boxFill = (float) boxFg / boxCells;
            float meanDiff = totalFg > 0 ? (float) totalColorDiff / totalFg : 0f;
            float edgeShare = totalFg > 0 ? (float) strongEdgeHits / totalFg : 0f;

            // Good-sized kickable item bounds:
            //   width: 11%..58% of frame, height: 11%..42% of frame, solid fill >= 30%,
            //   overall floor-zone coverage 4.5%..55% (excludes tiny dust AND huge walls/furniture).
            boolean goodSize = wFrac >= 0.11f && wFrac <= 0.58f
                    && hFrac >= 0.11f && hFrac <= 0.42f
                    && areaFrac >= 0.045f && areaFrac <= 0.55f
                    && boxFill >= 0.30f;
            if (goodSize) {
                float score = 0f;
                // Solid coherent foreground silhouette (0..0.34)
                score += Math.min(0.34f, (boxFill - 0.24f) * 0.65f);
                // Ideal medium-sized item width/height sweet spot (0..0.28)
                float wDist = Math.abs(wFrac - 0.28f);
                float hDist = Math.abs(hFrac - 0.24f);
                score += Math.max(0f, 0.28f - (wDist * 0.45f + hDist * 0.45f));
                // Visual contrast & crisp object edges vs floor (0..0.24)
                score += Math.min(0.16f, Math.max(0f, (meanDiff - 52f) / 140f) * 0.16f);
                score += Math.min(0.08f, edgeShare * 0.18f);
                // Sonar proximity boost when physical object is right in kicking reach (14..58 cm)
                if (sonarCm >= 14 && sonarCm <= 58) {
                    score += 0.18f;
                } else if (sonarCm > 0 && sonarCm < 12) {
                    score -= 0.12f; // pressed flush against surface
                }
                kickConf = Math.max(0f, Math.min(1f, score));
                if (boxFg > 0) {
                    kickCenterX = Math.max(0.08f, Math.min(0.92f, (boxSumX / boxFg) / gw));
                    kickCenterY = Math.max(0.52f, Math.min(0.95f, (boxSumY / boxFg) / gh));
                } else if (bestStart >= 0 && bestEnd >= bestStart) {
                    kickCenterX = Math.max(0.08f, Math.min(0.92f, ((bestStart + bestEnd + 1) * 0.5f) / gw));
                    kickCenterY = Math.max(0.52f, Math.min(0.95f, ((minY + maxY + 1) * 0.5f) / gh));
                } else if (totalFg > 0) {
                    kickCenterX = Math.max(0.08f, Math.min(0.92f, (weightedX / totalFg) / gw));
                    kickCenterY = Math.max(0.52f, Math.min(0.95f, (weightedY / totalFg) / gh));
                }
            }
        }

        boolean kickableDetected = kickConf >= 0.58f && !wallDetected && !legsDetected;

        String scene;
        if (faceCount > 0) {
            scene = "person";
        } else if (legsDetected) {
            scene = "legs";
        } else if (wallDetected) {
            scene = "wall";
        } else if (kickableDetected) {
            scene = "kickable";
        } else if (sonarClose) {
            scene = "obstacle";
        } else if (edgeRatio >= 0.12f) {
            scene = "objects";
        } else {
            scene = "clear";
        }

        return new FrameAnalysis(legsDetected, legsConf, legsCenterX,
                wallDetected, wallConf, meanLuma, edgeRatio, scene,
                kickableDetected, kickConf, kickCenterX, kickCenterY, kickSizeFrac);
    }

    /**
     * Extracts a compact 76-float L2-normalized face/portrait signature (64 normalized grayscale
     * structure values + 12 HSV color histogram bins) for fast on-device known-person matching.
     */
    public static float[] extractFaceSignature(byte[] jpeg, float fx, float fy, float fw, float fh) {
        if (jpeg == null || jpeg.length == 0) return null;
        Bitmap bmp = null;
        try {
            BitmapFactory.Options opts = new BitmapFactory.Options();
            opts.inPreferredConfig = Bitmap.Config.RGB_565;
            opts.inSampleSize = 2;
            bmp = BitmapFactory.decodeByteArray(jpeg, 0, jpeg.length, opts);
            if (bmp == null) return null;
            return extractFaceSignature(bmp, fx, fy, fw, fh);
        } catch (Throwable t) {
            return null;
        } finally {
            if (bmp != null) {
                try { bmp.recycle(); } catch (Throwable ignored) {}
            }
        }
    }

    public static float[] extractFaceSignature(Bitmap bmp, float fx, float fy, float fw, float fh) {
        if (bmp == null || bmp.getWidth() < 16 || bmp.getHeight() < 16) return null;
        int bw = bmp.getWidth();
        int bh = bmp.getHeight();

        int left, top, cropW, cropH;
        if (fx >= 0f && fw > 0.05f && fh > 0.05f) {
            // Expand slightly around face to include hair/glasses/collar context
            float rw = Math.min(1f, fw * 1.35f);
            float rh = Math.min(1f, fh * 1.45f);
            left = Math.max(0, Math.round((fx - rw * 0.5f) * bw));
            top = Math.max(0, Math.round((fy - rh * 0.45f) * bh));
            cropW = Math.min(bw - left, Math.max(12, Math.round(rw * bw)));
            cropH = Math.min(bh - top, Math.max(12, Math.round(rh * bh)));
        } else {
            // Center portrait crop when enrolling without an explicit face box
            left = Math.round(bw * 0.22f);
            top = Math.round(bh * 0.12f);
            cropW = Math.max(12, Math.round(bw * 0.56f));
            cropH = Math.max(12, Math.round(bh * 0.72f));
        }

        float[] sig = new float[SIGNATURE_DIM];

        // 1) 8x8 box-averaged mean-normalized luminance grid (reduces JPEG aliasing noise)
        float[] lumaGrid = new float[64];
        float mean = 0f;
        for (int gy = 0; gy < 8; gy++) {
            int y0 = top + (gy * cropH) / 8;
            int y1 = Math.max(y0 + 1, top + ((gy + 1) * cropH) / 8);
            int stepY = Math.max(1, (y1 - y0) / 3);
            for (int gx = 0; gx < 8; gx++) {
                int x0 = left + (gx * cropW) / 8;
                int x1 = Math.max(x0 + 1, left + ((gx + 1) * cropW) / 8);
                int stepX = Math.max(1, (x1 - x0) / 3);
                float lumSum = 0f;
                int cnt = 0;
                for (int y = y0; y < y1 && y < bh; y += stepY) {
                    for (int x = x0; x < x1 && x < bw; x += stepX) {
                        int px = bmp.getPixel(x, y);
                        int r = (px >> 16) & 0xFF;
                        int g = (px >> 8) & 0xFF;
                        int b = px & 0xFF;
                        lumSum += (r * 0.299f + g * 0.587f + b * 0.114f) / 255f;
                        cnt++;
                    }
                }
                float lum = cnt > 0 ? (lumSum / cnt) : 0f;
                lumaGrid[gy * 8 + gx] = lum;
                mean += lum;
            }
        }
        mean /= 64f;
        float lumaNormSq = 0f;
        for (int i = 0; i < 64; i++) {
            float d = lumaGrid[i] - mean;
            sig[i] = d;
            lumaNormSq += d * d;
        }
        float lumaNorm = (float) Math.sqrt(lumaNormSq);
        if (lumaNorm > 1e-4f) {
            for (int i = 0; i < 64; i++) sig[i] = (sig[i] / lumaNorm) * 0.65f;
        }

        // 2) 12-bin HSV histogram (8 hue bins + 2 sat bins + 2 value bins)
        float[] hsv = new float[3];
        int samples = 0;
        for (int gy = 0; gy < 12; gy++) {
            int y = Math.min(bh - 1, top + (gy * cropH) / 12);
            for (int gx = 0; gx < 12; gx++) {
                int x = Math.min(bw - 1, left + (gx * cropW) / 12);
                int px = bmp.getPixel(x, y);
                Color.colorToHSV(px, hsv);
                int hBin = Math.min(7, Math.max(0, (int) (hsv[0] / 45f)));
                sig[64 + hBin] += (hsv[1] >= 0.15f) ? 1f : 0.25f;
                sig[72 + (hsv[1] >= 0.35f ? 1 : 0)] += 1f;
                sig[74 + (hsv[2] >= 0.50f ? 1 : 0)] += 1f;
                samples++;
            }
        }
        float colorNormSq = 0f;
        if (samples > 0) {
            for (int i = 64; i < SIGNATURE_DIM; i++) {
                sig[i] /= samples;
                colorNormSq += sig[i] * sig[i];
            }
        }
        float colorNorm = (float) Math.sqrt(colorNormSq);
        if (colorNorm > 1e-4f) {
            for (int i = 64; i < SIGNATURE_DIM; i++) sig[i] = (sig[i] / colorNorm) * 0.76f;
        }

        // Final L2 normalization
        float totalSq = 0f;
        for (int i = 0; i < SIGNATURE_DIM; i++) totalSq += sig[i] * sig[i];
        float totalNorm = (float) Math.sqrt(totalSq);
        if (totalNorm > 1e-5f) {
            for (int i = 0; i < SIGNATURE_DIM; i++) sig[i] /= totalNorm;
        }
        return sig;
    }

    /**
     * Extracts a 128-dim L2-normalized V2 face signature combining box-averaged 8x8 Z-score
     * luminance (64), 4x4 horizontal/vertical Sobel gradient magnitudes (32), and 4x4 normalized
     * opponent chrominance (32). Uses a tighter face-core crop to resist shirt/wall bleed.
     */
    public static float[] extractFaceSignatureV2(byte[] jpeg, float fx, float fy, float fw, float fh) {
        if (jpeg == null || jpeg.length == 0) return null;
        Bitmap bmp = null;
        try {
            BitmapFactory.Options opts = new BitmapFactory.Options();
            opts.inPreferredConfig = Bitmap.Config.RGB_565;
            opts.inSampleSize = 2;
            bmp = BitmapFactory.decodeByteArray(jpeg, 0, jpeg.length, opts);
            if (bmp == null) return null;
            return extractFaceSignatureV2(bmp, fx, fy, fw, fh);
        } catch (Throwable t) {
            return null;
        } finally {
            if (bmp != null) {
                try { bmp.recycle(); } catch (Throwable ignored) {}
            }
        }
    }

    /**
     * Extracts center and small horizontal-shift (+/- 8% of face width) V2 probes in a single
     * JPEG decode to tolerate face-detector box jitter during live matching.
     */
    public static float[][] extractFaceSignatureV2Shifts(byte[] jpeg, float fx, float fy, float fw, float fh) {
        if (jpeg == null || jpeg.length == 0) return null;
        Bitmap bmp = null;
        try {
            BitmapFactory.Options opts = new BitmapFactory.Options();
            opts.inPreferredConfig = Bitmap.Config.RGB_565;
            opts.inSampleSize = 2;
            bmp = BitmapFactory.decodeByteArray(jpeg, 0, jpeg.length, opts);
            if (bmp == null) return null;
            float[] center = extractFaceSignatureV2(bmp, fx, fy, fw, fh);
            if (center == null) return null;
            if (fx >= 0f && fw > 0.05f && fh > 0.05f) {
                float dx = fw * 0.08f;
                float[] left = extractFaceSignatureV2(bmp, Math.max(0.01f, fx - dx), fy, fw, fh);
                float[] right = extractFaceSignatureV2(bmp, Math.min(0.99f, fx + dx), fy, fw, fh);
                return new float[][]{center, left, right};
            }
            return new float[][]{center};
        } catch (Throwable t) {
            return null;
        } finally {
            if (bmp != null) {
                try { bmp.recycle(); } catch (Throwable ignored) {}
            }
        }
    }

    public static float[] extractFaceSignatureV2(Bitmap bmp, float fx, float fy, float fw, float fh) {
        if (bmp == null || bmp.getWidth() < 16 || bmp.getHeight() < 16) return null;
        int bw = bmp.getWidth();
        int bh = bmp.getHeight();

        int left, top, cropW, cropH;
        if (fx >= 0f && fw > 0.05f && fh > 0.05f) {
            // Tighter face-core crop to minimize shirt/background bleed
            float rw = Math.min(1f, fw * 1.15f);
            float rh = Math.min(1f, fh * 1.25f);
            left = Math.max(0, Math.round((fx - rw * 0.5f) * bw));
            top = Math.max(0, Math.round((fy - rh * 0.48f) * bh));
            cropW = Math.min(bw - left, Math.max(12, Math.round(rw * bw)));
            cropH = Math.min(bh - top, Math.max(12, Math.round(rh * bh)));
        } else {
            left = Math.round(bw * 0.26f);
            top = Math.round(bh * 0.14f);
            cropW = Math.max(12, Math.round(bw * 0.48f));
            cropH = Math.max(12, Math.round(bh * 0.64f));
        }

        // Sample a 16x16 box-averaged grid for luma + opponent chrominance
        final int G = 16;
        float[] luma16 = new float[G * G];
        float[] rg16 = new float[G * G];
        float[] yb16 = new float[G * G];
        for (int gy = 0; gy < G; gy++) {
            int y0 = top + (gy * cropH) / G;
            int y1 = Math.max(y0 + 1, top + ((gy + 1) * cropH) / G);
            int stepY = Math.max(1, (y1 - y0) / 2);
            for (int gx = 0; gx < G; gx++) {
                int x0 = left + (gx * cropW) / G;
                int x1 = Math.max(x0 + 1, left + ((gx + 1) * cropW) / G);
                int stepX = Math.max(1, (x1 - x0) / 2);
                float lumSum = 0f, rgSum = 0f, ybSum = 0f;
                int cnt = 0;
                for (int y = y0; y < y1 && y < bh; y += stepY) {
                    for (int x = x0; x < x1 && x < bw; x += stepX) {
                        int px = bmp.getPixel(x, y);
                        float r = ((px >> 16) & 0xFF) / 255f;
                        float g = ((px >> 8) & 0xFF) / 255f;
                        float b = (px & 0xFF) / 255f;
                        float lum = r * 0.299f + g * 0.587f + b * 0.114f;
                        lumSum += lum;
                        float denom = lum + 0.12f;
                        rgSum += (r - g) / denom;
                        ybSum += (0.5f * (r + g) - b) / denom;
                        cnt++;
                    }
                }
                int idx = gy * G + gx;
                if (cnt > 0) {
                    luma16[idx] = lumSum / cnt;
                    rg16[idx] = rgSum / cnt;
                    yb16[idx] = ybSum / cnt;
                }
            }
        }

        float[] sig = new float[SIGNATURE_V2_DIM];

        // 1) 8x8 mean/std-normalized luminance grid (indices 0..63, weight 0.58)
        float mean = 0f;
        for (int cy = 0; cy < 8; cy++) {
            for (int cx = 0; cx < 8; cx++) {
                int base = (cy * 2) * G + (cx * 2);
                float v = 0.25f * (luma16[base] + luma16[base + 1]
                        + luma16[base + G] + luma16[base + G + 1]);
                sig[cy * 8 + cx] = v;
                mean += v;
            }
        }
        mean /= 64f;
        float varSq = 0f;
        for (int i = 0; i < 64; i++) {
            float d = sig[i] - mean;
            sig[i] = d;
            varSq += d * d;
        }
        float lumaNorm = (float) Math.sqrt(varSq);
        if (lumaNorm > 1e-4f) {
            for (int i = 0; i < 64; i++) sig[i] = (sig[i] / lumaNorm) * 0.58f;
        }

        // 2) 4x4 grid of Sobel |gx|, |gy| gradient magnitudes (indices 64..95, weight 0.65)
        float gradSq = 0f;
        for (int cy = 0; cy < 4; cy++) {
            for (int cx = 0; cx < 4; cx++) {
                float gxSum = 0f, gySum = 0f;
                for (int dy = 0; dy < 4; dy++) {
                    int y = cy * 4 + dy;
                    int ym = Math.max(0, y - 1);
                    int yp = Math.min(G - 1, y + 1);
                    for (int dx = 0; dx < 4; dx++) {
                        int x = cx * 4 + dx;
                        int xm = Math.max(0, x - 1);
                        int xp = Math.min(G - 1, x + 1);
                        float gx = (luma16[ym * G + xp] + 2f * luma16[y * G + xp] + luma16[yp * G + xp])
                                - (luma16[ym * G + xm] + 2f * luma16[y * G + xm] + luma16[yp * G + xm]);
                        float gy = (luma16[yp * G + xm] + 2f * luma16[yp * G + x] + luma16[yp * G + xp])
                                - (luma16[ym * G + xm] + 2f * luma16[ym * G + x] + luma16[ym * G + xp]);
                        gxSum += Math.abs(gx);
                        gySum += Math.abs(gy);
                    }
                }
                int o = 64 + (cy * 4 + cx) * 2;
                sig[o] = gxSum;
                sig[o + 1] = gySum;
                gradSq += gxSum * gxSum + gySum * gySum;
            }
        }
        float gradNorm = (float) Math.sqrt(gradSq);
        if (gradNorm > 1e-4f) {
            for (int i = 64; i < 96; i++) sig[i] = (sig[i] / gradNorm) * 0.65f;
        }

        // 3) 4x4 grid of illumination-normalized opponent chrominance (indices 96..127, weight 0.49)
        float chromaSq = 0f;
        for (int cy = 0; cy < 4; cy++) {
            for (int cx = 0; cx < 4; cx++) {
                float rgSum = 0f, ybSum = 0f;
                for (int dy = 0; dy < 4; dy++) {
                    int y = cy * 4 + dy;
                    for (int dx = 0; dx < 4; dx++) {
                        int x = cx * 4 + dx;
                        int idx = y * G + x;
                        rgSum += rg16[idx];
                        ybSum += yb16[idx];
                    }
                }
                int o = 96 + (cy * 4 + cx) * 2;
                sig[o] = rgSum / 16f;
                sig[o + 1] = ybSum / 16f;
                chromaSq += sig[o] * sig[o] + sig[o + 1] * sig[o + 1];
            }
        }
        float chromaNorm = (float) Math.sqrt(chromaSq);
        if (chromaNorm > 1e-4f) {
            for (int i = 96; i < 128; i++) sig[i] = (sig[i] / chromaNorm) * 0.49f;
        }

        // Final L2 normalization
        float totalSq = 0f;
        for (int i = 0; i < SIGNATURE_V2_DIM; i++) totalSq += sig[i] * sig[i];
        float totalNorm = (float) Math.sqrt(totalSq);
        if (totalNorm > 1e-5f) {
            for (int i = 0; i < SIGNATURE_V2_DIM; i++) sig[i] /= totalNorm;
        }
        return sig;
    }

    /** Cosine similarity in [0, 1] between two L2-normalized face/portrait signatures. */
    public static float compareSignatures(float[] a, float[] b) {
        if (a == null || b == null || a.length != b.length || a.length == 0) return 0f;
        double dot = 0.0;
        for (int i = 0; i < a.length; i++) dot += a[i] * (double) b[i];
        return (float) Math.max(0.0, Math.min(1.0, dot));
    }

    // ── V3 Eye-Aligned Discriminative Face Descriptor ─────────────────────

    private static final int V3_PATCH = 48;
    private static final float V3_EYE_Y = 17.0f;
    private static final float V3_CANON_EYE_DIST = 18.0f;
    private static final float V3_OVAL_CX = 23.5f;
    private static final float V3_OVAL_CY = 24.5f;
    private static final float V3_OVAL_RX = 19.5f;
    private static final float V3_OVAL_RY = 21.5f;

    /** Decodes JPEG at up to ~maxEdge width for crisp eye-aligned V3 feature extraction. */
    public static Bitmap decodeJpegMaxWidth(byte[] jpeg, int maxWidth) {
        if (jpeg == null || jpeg.length == 0) return null;
        try {
            BitmapFactory.Options bounds = new BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            BitmapFactory.decodeByteArray(jpeg, 0, jpeg.length, bounds);
            int sample = 1;
            int w = bounds.outWidth;
            while (w > 0 && (w / sample) > Math.max(160, maxWidth * 3 / 2)) {
                sample *= 2;
            }
            BitmapFactory.Options opts = new BitmapFactory.Options();
            opts.inPreferredConfig = Bitmap.Config.ARGB_8888;
            opts.inSampleSize = sample;
            return BitmapFactory.decodeByteArray(jpeg, 0, jpeg.length, opts);
        } catch (Throwable t) {
            return null;
        }
    }

    /** Extracts a single V3 eye-aligned signature from a JPEG using an immutable FaceBox. */
    public static float[] extractFaceSignatureV3(byte[] jpeg, FaceBox face) {
        if (jpeg == null || jpeg.length == 0 || face == null) return null;
        Bitmap bmp = decodeJpegMaxWidth(jpeg, 640);
        if (bmp == null) return null;
        try {
            return extractFaceSignatureV3(bmp, face);
        } finally {
            try { bmp.recycle(); } catch (Throwable ignored) {}
        }
    }

    /** Extracts center + tiny translation/scale jitter V3 probes from one JPEG decode. */
    public static float[][] extractFaceSignatureV3Probes(Bitmap bmp, FaceBox face) {
        if (bmp == null || face == null || face.eyesDist < 0.03f) return null;
        int w = bmp.getWidth();
        int h = bmp.getHeight();
        if (w < 32 || h < 32) return null;
        int[] pixels = new int[w * h];
        bmp.getPixels(pixels, 0, w, 0, 0, w, h);
        return extractFaceSignatureV3ProbesFromPixels(pixels, w, h, face);
    }

    /** Extracts a single V3 signature from an Android Bitmap and immutable FaceBox. */
    public static float[] extractFaceSignatureV3(Bitmap bmp, FaceBox face) {
        if (bmp == null || face == null || face.eyesDist < 0.03f) return null;
        int w = bmp.getWidth();
        int h = bmp.getHeight();
        if (w < 32 || h < 32) return null;
        int[] pixels = new int[w * h];
        bmp.getPixels(pixels, 0, w, 0, 0, w, h);
        return extractFaceSignatureV3FromPixels(pixels, w, h, face);
    }

    /**
     * Pure-Java multi-probe extractor (center + slight eye-midpoint & scale jitter) to absorb
     * FaceDetector jitter across live frames without widening cross-person similarity.
     */
    public static float[][] extractFaceSignatureV3ProbesFromPixels(int[] argb, int w, int h, FaceBox face) {
        if (argb == null || face == null || face.eyesDist < 0.03f) return null;
        float[] center = extractFaceSignatureV3FromPixels(argb, w, h, face);
        if (center == null) return null;
        float dx = face.eyesDist * 0.08f;
        float dy = (face.eyesDist * w / (float) h) * 0.06f;
        FaceBox shiftL = new FaceBox(Math.max(0.02f, face.midX - dx), face.midY, face.eyesDist,
                face.fx, face.fy, face.fw, face.fh, face.confidence, face.rollDeg);
        FaceBox shiftR = new FaceBox(Math.min(0.98f, face.midX + dx), face.midY, face.eyesDist,
                face.fx, face.fy, face.fw, face.fh, face.confidence, face.rollDeg);
        FaceBox shiftU = new FaceBox(face.midX, Math.max(0.02f, face.midY - dy), face.eyesDist,
                face.fx, face.fy, face.fw, face.fh, face.confidence, face.rollDeg);
        FaceBox shiftD = new FaceBox(face.midX, Math.min(0.98f, face.midY + dy), face.eyesDist,
                face.fx, face.fy, face.fw, face.fh, face.confidence, face.rollDeg);
        FaceBox scaleUp = new FaceBox(face.midX, face.midY, face.eyesDist * 1.06f,
                face.fx, face.fy, face.fw, face.fh, face.confidence, face.rollDeg);
        float[] p1 = extractFaceSignatureV3FromPixels(argb, w, h, shiftL);
        float[] p2 = extractFaceSignatureV3FromPixels(argb, w, h, shiftR);
        float[] p3 = extractFaceSignatureV3FromPixels(argb, w, h, shiftU);
        float[] p4 = extractFaceSignatureV3FromPixels(argb, w, h, shiftD);
        float[] p5 = extractFaceSignatureV3FromPixels(argb, w, h, scaleUp);
        List<float[]> list = new ArrayList<>(6);
        list.add(center);
        if (p1 != null) list.add(p1);
        if (p2 != null) list.add(p2);
        if (p3 != null) list.add(p3);
        if (p4 != null) list.add(p4);
        if (p5 != null) list.add(p5);
        return list.toArray(new float[list.size()][]);
    }

    /**
     * Pure-Java eye-aligned V3 descriptor extraction from ARGB pixel buffer.
     *
     * <p>1) Bilinear similarity warp placing both eyes at fixed canonical coordinates with
     *       optional roll compensation (clamped +/-22 deg) and an oval face mask.
     * <p>2) Gamma compression + Difference-of-Gaussians (DoG) illumination normalization +
     *       robust contrast equalization inside the oval mask.
     * <p>3) Three orthogonal zero-mean L2-normalized blocks:
     *       8x8 signed DoG appearance (64), 4x4x8 centered HOG (128), and
     *       4x4x4 cheek-skin-relative chrominance/darkness/texture contrast (64).
     */
    public static float[] extractFaceSignatureV3FromPixels(int[] argb, int w, int h, FaceBox face) {
        if (argb == null || face == null || w < 32 || h < 32 || argb.length < w * h) return null;
        float eyeDistPx = face.eyesDist * w;
        if (eyeDistPx < 8f) return null;

        float srcMidX = face.midX * w;
        float srcMidY = face.midY * h;
        float scale = eyeDistPx / V3_CANON_EYE_DIST;
        float clampedRoll = Math.max(-22f, Math.min(22f, Float.isNaN(face.rollDeg) ? 0f : face.rollDeg));
        double rad = Math.toRadians(clampedRoll);
        float cosA = (float) Math.cos(rad);
        float sinA = (float) Math.sin(rad);

        final int N = V3_PATCH * V3_PATCH;
        float[] gammaLuma = new float[N];
        float[] rawLuma = new float[N];
        float[] rg = new float[N];
        float[] yb = new float[N];
        boolean[] mask = new boolean[N];

        // 1) Canonical eye-aligned bilinear warp
        float canonCx = (V3_PATCH - 1) * 0.5f;
        for (int py = 0; py < V3_PATCH; py++) {
            float dy = py - V3_EYE_Y;
            float my = (py - V3_OVAL_CY) / V3_OVAL_RY;
            for (int px = 0; px < V3_PATCH; px++) {
                int idx = py * V3_PATCH + px;
                float mx = (px - V3_OVAL_CX) / V3_OVAL_RX;
                mask[idx] = (mx * mx + my * my) <= 1.0f;

                float dx = px - canonCx;
                float sx = srcMidX + (dx * cosA - dy * sinA) * scale;
                float sy = srcMidY + (dx * sinA + dy * cosA) * scale;
                if (sx < 0f) sx = 0f;
                else if (sx > w - 1.001f) sx = w - 1.001f;
                if (sy < 0f) sy = 0f;
                else if (sy > h - 1.001f) sy = h - 1.001f;

                int x0 = (int) sx;
                int y0 = (int) sy;
                float fx = sx - x0;
                float fy = sy - y0;
                int row0 = y0 * w;
                int row1 = Math.min(h - 1, y0 + 1) * w;
                int x1 = Math.min(w - 1, x0 + 1);

                int c00 = argb[row0 + x0];
                int c10 = argb[row0 + x1];
                int c01 = argb[row1 + x0];
                int c11 = argb[row1 + x1];

                float w00 = (1f - fx) * (1f - fy);
                float w10 = fx * (1f - fy);
                float w01 = (1f - fx) * fy;
                float w11 = fx * fy;

                float r = (w00 * ((c00 >> 16) & 0xFF) + w10 * ((c10 >> 16) & 0xFF)
                        + w01 * ((c01 >> 16) & 0xFF) + w11 * ((c11 >> 16) & 0xFF)) / 255f;
                float g = (w00 * ((c00 >> 8) & 0xFF) + w10 * ((c10 >> 8) & 0xFF)
                        + w01 * ((c01 >> 8) & 0xFF) + w11 * ((c11 >> 8) & 0xFF)) / 255f;
                float b = (w00 * (c00 & 0xFF) + w10 * (c10 & 0xFF)
                        + w01 * (c01 & 0xFF) + w11 * (c11 & 0xFF)) / 255f;

                float lum = r * 0.299f + g * 0.587f + b * 0.114f;
                rawLuma[idx] = lum;
                gammaLuma[idx] = (float) Math.sqrt(Math.sqrt(Math.max(1e-4f, lum)));
                float denom = lum + 0.15f;
                rg[idx] = (r - g) / denom;
                yb[idx] = (0.5f * (r + g) - b) / denom;
            }
        }

        // 2) DoG illumination normalization (fast separable blur σ1≈0.9 minus wide blur σ2≈3.4)
        float[] blurSmall = boxBlurSeparable(gammaLuma, V3_PATCH, V3_PATCH, 1);
        float[] blurWide = boxBlurSeparable(
                boxBlurSeparable(gammaLuma, V3_PATCH, V3_PATCH, 3), V3_PATCH, V3_PATCH, 3);
        float[] dog = new float[N];
        double sumDog = 0.0;
        int maskCount = 0;
        for (int i = 0; i < N; i++) {
            float d = blurSmall[i] - blurWide[i];
            dog[i] = d;
            if (mask[i]) {
                sumDog += d;
                maskCount++;
            }
        }
        if (maskCount < 64) return null;
        float meanDog = (float) (sumDog / maskCount);
        double varDog = 0.0;
        for (int i = 0; i < N; i++) {
            if (!mask[i]) continue;
            float d = dog[i] - meanDog;
            varDog += d * d;
        }
        float stdDog = (float) Math.sqrt(varDog / maskCount);
        if (stdDog < 1e-4f) {
            // Completely flat image (wall / lens cap) — refuse to create a bogus face vector
            return null;
        }
        for (int i = 0; i < N; i++) {
            if (mask[i]) {
                float v = (dog[i] - meanDog) / stdDog;
                dog[i] = Math.max(-3.0f, Math.min(3.0f, v));
            } else {
                dog[i] = 0f;
            }
        }

        float[] sig = new float[SIGNATURE_V3_DIM];

        // ── Block A [0..63]: 8x8 signed DoG appearance inside oval mask (zero-mean L2-norm)
        final int cellA = V3_PATCH / 8; // 6x6
        float meanA = 0f;
        int cntCellsA = 0;
        for (int cy = 0; cy < 8; cy++) {
            for (int cx = 0; cx < 8; cx++) {
                float sum = 0f;
                int cnt = 0;
                for (int dy = 0; dy < cellA; dy++) {
                    int y = cy * cellA + dy;
                    for (int dx = 0; dx < cellA; dx++) {
                        int idx = y * V3_PATCH + (cx * cellA + dx);
                        if (mask[idx]) {
                            sum += dog[idx];
                            cnt++;
                        }
                    }
                }
                int bi = cy * 8 + cx;
                if (cnt > 0) {
                    sig[bi] = sum / cnt;
                    meanA += sig[bi];
                    cntCellsA++;
                }
            }
        }
        if (cntCellsA > 0) {
            meanA /= cntCellsA;
            for (int cy = 0; cy < 8; cy++) {
                for (int cx = 0; cx < 8; cx++) {
                    int bi = cy * 8 + cx;
                    int midIdx = (cy * cellA + cellA / 2) * V3_PATCH + (cx * cellA + cellA / 2);
                    if (mask[midIdx]) sig[bi] -= meanA;
                }
            }
        }
        l2NormalizeSlice(sig, 0, 64);

        // ── Block B [64..191]: 4x4 x 8-orientation signed-angle HOG on DoG patch (per-cell centered)
        final int cellB = V3_PATCH / 4; // 12x12
        float[] gradMag = new float[N];
        for (int py = 1; py < V3_PATCH - 1; py++) {
            for (int px = 1; px < V3_PATCH - 1; px++) {
                int idx = py * V3_PATCH + px;
                if (!mask[idx]) continue;
                float gx = dog[idx + 1] - dog[idx - 1];
                float gy = dog[idx + V3_PATCH] - dog[idx - V3_PATCH];
                float mag = (float) Math.sqrt(gx * gx + gy * gy);
                gradMag[idx] = mag;
                if (mag < 1e-4f) continue;

                // Full signed orientation [0..2*PI) distinguishes dark-over-light vs light-over-dark edges
                double ang = Math.atan2(gy, gx);
                if (ang < 0.0) ang += Math.PI * 2.0;
                float binF = (float) (ang / (Math.PI * 2.0) * 8.0);
                int b0 = ((int) Math.floor(binF)) & 7;
                int b1 = (b0 + 1) & 7;
                float frac = binF - (float) Math.floor(binF);

                int cx = Math.min(3, px / cellB);
                int cy = Math.min(3, py / cellB);
                int base = 64 + (cy * 4 + cx) * 8;
                sig[base + b0] += mag * (1f - frac);
                sig[base + b1] += mag * frac;
            }
        }
        // Per-cell L2 normalize + subtract cell mean so uniform edge density cancels out
        for (int cell = 0; cell < 16; cell++) {
            int base = 64 + cell * 8;
            float cellMean = 0f;
            for (int b = 0; b < 8; b++) cellMean += sig[base + b];
            cellMean /= 8f;
            for (int b = 0; b < 8; b++) sig[base + b] -= cellMean;
            l2NormalizeSlice(sig, base, 8);
        }
        l2NormalizeSlice(sig, 64, 128);

        // ── Block C [192..255]: 4x4 x 4-channel cheek-skin-relative chrominance, darkness & texture
        // Sample cheek anchor boxes on canonical face (left cheek [10..17, 24..30], right cheek [30..37, 24..30])
        float cheekLumSum = 0f, cheekRgSum = 0f, cheekYbSum = 0f;
        int cheekCnt = 0;
        for (int py = 24; py <= 30; py++) {
            for (int px = 10; px <= 37; px++) {
                if (px > 17 && px < 30) continue; // skip nose bridge
                int idx = py * V3_PATCH + px;
                if (!mask[idx]) continue;
                cheekLumSum += rawLuma[idx];
                cheekRgSum += rg[idx];
                cheekYbSum += yb[idx];
                cheekCnt++;
            }
        }
        float cheekLum = cheekCnt > 0 ? cheekLumSum / cheekCnt : 0.5f;
        float cheekRg = cheekCnt > 0 ? cheekRgSum / cheekCnt : 0f;
        float cheekYb = cheekCnt > 0 ? cheekYbSum / cheekCnt : 0f;

        float[] chMean = new float[4];
        int validCellsC = 0;
        for (int cy = 0; cy < 4; cy++) {
            for (int cx = 0; cx < 4; cx++) {
                float dRg = 0f, dYb = 0f, dLum = 0f, tex = 0f;
                int cnt = 0;
                for (int dy = 0; dy < cellB; dy++) {
                    int y = cy * cellB + dy;
                    for (int dx = 0; dx < cellB; dx++) {
                        int idx = y * V3_PATCH + (cx * cellB + dx);
                        if (!mask[idx]) continue;
                        dRg += (rg[idx] - cheekRg);
                        dYb += (yb[idx] - cheekYb);
                        dLum += (rawLuma[idx] - cheekLum);
                        tex += gradMag[idx];
                        cnt++;
                    }
                }
                int base = 192 + (cy * 4 + cx) * 4;
                if (cnt > 0) {
                    sig[base] = dRg / cnt;
                    sig[base + 1] = dYb / cnt;
                    sig[base + 2] = dLum / cnt;
                    sig[base + 3] = tex / cnt;
                    for (int c = 0; c < 4; c++) chMean[c] += sig[base + c];
                    validCellsC++;
                }
            }
        }
        if (validCellsC > 0) {
            for (int c = 0; c < 4; c++) {
                chMean[c] /= validCellsC;
                float chSq = 0f;
                for (int cell = 0; cell < 16; cell++) {
                    int k = 192 + cell * 4 + c;
                    sig[k] -= chMean[c];
                    chSq += sig[k] * sig[k];
                }
                float chNorm = (float) Math.sqrt(chSq);
                if (chNorm > 1e-4f) {
                    for (int cell = 0; cell < 16; cell++) {
                        sig[192 + cell * 4 + c] /= chNorm;
                    }
                }
            }
        }
        l2NormalizeSlice(sig, 192, 64);

        return sig;
    }

    /**
     * Weighted block cosine similarity between two V3 eye-aligned descriptors in [0, 1].
     * Combines DoG structure (0.42), centered signed HOG (0.36), and cheek-relative contrast (0.22).
     */
    public static float compareSignaturesV3(float[] a, float[] b) {
        if (a == null || b == null || a.length != SIGNATURE_V3_DIM || b.length != SIGNATURE_V3_DIM) {
            return 0f;
        }
        double dotA = dotSlice(a, b, 0, 64);
        double dotB = dotSlice(a, b, 64, 128);
        double dotC = dotSlice(a, b, 192, 64);
        double weighted = 0.42 * dotA + 0.36 * dotB + 0.22 * dotC;
        return (float) Math.max(0.0, Math.min(1.0, weighted));
    }

    /** Returns the lowest cosine similarity among the 3 V3 blocks (DoG, HOG, skin-relative contrast). */
    public static float minBlockSimV3(float[] a, float[] b) {
        if (a == null || b == null || a.length != SIGNATURE_V3_DIM || b.length != SIGNATURE_V3_DIM) {
            return 0f;
        }
        double dotA = dotSlice(a, b, 0, 64);
        double dotB = dotSlice(a, b, 64, 128);
        double dotC = dotSlice(a, b, 192, 64);
        return (float) Math.min(dotA, Math.min(dotB, dotC));
    }

    /**
     * Gallery-centered (Eigenface residual) cosine similarity in [-1, 1].
     * Subtracts the average enrolled-face vector so shared human facial layout cancels out
     * and only distinctive individual traits (brows, glasses, beard, nose, mouth, hairline) drive the match.
     */
    public static float compareResidualV3(float[] probe, float[] target, float[] galleryMean) {
        if (probe == null || target == null || galleryMean == null
                || probe.length != SIGNATURE_V3_DIM
                || target.length != SIGNATURE_V3_DIM
                || galleryMean.length != SIGNATURE_V3_DIM) {
            return 0f;
        }
        double dot = 0.0, na = 0.0, nb = 0.0;
        for (int i = 0; i < SIGNATURE_V3_DIM; i++) {
            double ra = probe[i] - galleryMean[i];
            double rb = target[i] - galleryMean[i];
            dot += ra * rb;
            na += ra * ra;
            nb += rb * rb;
        }
        if (na < 1e-8 || nb < 1e-8) return 0f;
        return (float) Math.max(-1.0, Math.min(1.0, dot / Math.sqrt(na * nb)));
    }

    private static double dotSlice(float[] a, float[] b, int offset, int len) {
        double dot = 0.0, na = 0.0, nb = 0.0;
        for (int i = offset; i < offset + len; i++) {
            double va = a[i];
            double vb = b[i];
            dot += va * vb;
            na += va * va;
            nb += vb * vb;
        }
        if (na < 1e-8 || nb < 1e-8) return 0.0;
        return dot / Math.sqrt(na * nb);
    }

    private static void l2NormalizeSlice(float[] arr, int offset, int len) {
        double sq = 0.0;
        for (int i = offset; i < offset + len; i++) {
            sq += arr[i] * (double) arr[i];
        }
        float norm = (float) Math.sqrt(sq);
        if (norm > 1e-5f) {
            for (int i = offset; i < offset + len; i++) {
                arr[i] /= norm;
            }
        }
    }

    private static float[] boxBlurSeparable(float[] src, int w, int h, int radius) {
        float[] tmp = new float[w * h];
        float[] dst = new float[w * h];
        // Horizontal pass
        for (int y = 0; y < h; y++) {
            int row = y * w;
            for (int x = 0; x < w; x++) {
                int x0 = Math.max(0, x - radius);
                int x1 = Math.min(w - 1, x + radius);
                float sum = 0f;
                for (int xi = x0; xi <= x1; xi++) sum += src[row + xi];
                tmp[row + x] = sum / (x1 - x0 + 1);
            }
        }
        // Vertical pass
        for (int y = 0; y < h; y++) {
            int y0 = Math.max(0, y - radius);
            int y1 = Math.min(h - 1, y + radius);
            float inv = 1f / (y1 - y0 + 1);
            for (int x = 0; x < w; x++) {
                float sum = 0f;
                for (int yi = y0; yi <= y1; yi++) sum += tmp[yi * w + x];
                dst[y * w + x] = sum * inv;
            }
        }
        return dst;
    }

    /** Parses structured vision tags ([PERSON:Name], [LEGS], [WALL], [OBJECT:...], nav tags). */
    public static AiSceneTags parseAiSceneTags(String rawText) {
        if (rawText == null || rawText.trim().isEmpty()) {
            return new AiSceneTags("", false, false, false, new ArrayList<String>(), "", "");
        }
        String upper = rawText.toUpperCase(Locale.US);

        String personName = "";
        boolean personSeen = false;
        Matcher pm = TAG_PERSON.matcher(rawText);
        if (pm.find()) {
            String rawName = pm.group(1) != null ? pm.group(1).trim() : "";
            if (!rawName.isEmpty() && !"none".equalsIgnoreCase(rawName) && !"no".equalsIgnoreCase(rawName)) {
                personSeen = true;
                personName = "unknown".equalsIgnoreCase(rawName) ? "Unknown" : rawName;
            }
        }

        boolean legsSeen = upper.contains("[LEGS]")
                || (upper.contains("LEG") && (upper.contains("PANTS") || upper.contains("TROUSER")
                    || upper.contains("JEANS") || upper.contains("SHOES") || upper.contains("ANKLE")
                    || upper.contains("KNEES") || upper.contains("PERSON'S LEGS") || upper.contains("HUMAN LEGS")));

        boolean wallSeen = upper.contains("[WALL]");

        List<String> objects = new ArrayList<>();
        Matcher om = TAG_OBJECT.matcher(rawText);
        while (om.find()) {
            String rawObj = om.group(1) != null ? om.group(1).trim() : "";
            if (!rawObj.isEmpty()) {
                String[] parts = rawObj.split("[,;/]");
                for (String p : parts) {
                    String clean = p.trim();
                    if (!clean.isEmpty() && !"none".equalsIgnoreCase(clean) && objects.size() < 6) {
                        objects.add(clean);
                    }
                }
            }
        }

        String navIntent = "";
        if (upper.contains("[WAVE]")) navIntent = "WAVE";
        else if (upper.contains("[STEP_BACK]")) navIntent = "STEP_BACK";
        else if (upper.contains("[TURN_LEFT]")) navIntent = "TURN_LEFT";
        else if (upper.contains("[TURN_RIGHT]")) navIntent = "TURN_RIGHT";
        else if (upper.contains("[FORWARD]")) navIntent = "FORWARD";

        String clean = ALL_TAGS.matcher(rawText).replaceAll("").replaceAll("\\s+", " ").trim();
        return new AiSceneTags(personName, personSeen, legsSeen, wallSeen, objects, navIntent, clean);
    }
}
