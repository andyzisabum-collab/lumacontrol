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
