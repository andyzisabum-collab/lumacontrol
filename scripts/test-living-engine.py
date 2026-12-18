#!/usr/bin/env python3
"""
Deterministic JVM physics, kinematics, consciousness & face-tracking verifier for:
  1) ImprovedGaitWalker (lifelike biomechanical 3D IK walking)
  2) ConsciousnessEngine (affective drives, sensory fusion, attention & impulses)
  3) LivingIdleController.PoseSynthesizer (99%-alive full-body idle + face following)

Zero external dependencies (only javac/java). Usage: python3 scripts/test-living-engine.py
"""
import pathlib
import shutil
import subprocess
import sys
import tempfile

ROOT = pathlib.Path(__file__).resolve().parents[1]

TEST_JAVA = r"""
import com.open.alpha2.ApiValidator;
import com.open.alpha2.AutonomousActSoundSynth;
import com.open.alpha2.AutonomousLifeChoreographer;
import com.open.alpha2.AutonomousLifeRepertoire;
import com.open.alpha2.ColorTrackLogic;
import com.open.alpha2.ConsciousnessEngine;
import com.open.alpha2.DeepThinkingEngine;
import com.open.alpha2.ForwardKickPlanner;
import com.open.alpha2.HeadLedPatterns;
import com.open.alpha2.LivingIdleController;
import com.open.alpha2.PrecisionTurnPlanner;
import com.open.alpha2.SoccerBallLogic;
import com.ubtechinc.alpha.hardware.ubx.GaitWalker;
import com.ubtechinc.alpha.hardware.ubx.ImprovedGaitWalker;
import com.ubtechinc.alpha.hardware.ubx.UbxFile;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Random;
import java.util.Set;

public final class LivingEngineTest {
    private static void check(boolean cond, String msg) {
        if (!cond) throw new AssertionError("FAILED: " + msg);
    }

    public static void main(String[] args) {
        testImprovedGaitWalker();
        testForwardKickPlanner();
        testAutonomousLifeChoreographer();
        testDeepThinkingEngine();
        testConsciousnessEngine();
        testLivingIdlePoseSynthesizer();
        testPrecisionTurnPlanner();
        testSoccerBallLogic();
        testHeadLedPatterns();
        System.out.println("ALL LIVING ENGINE, AUTONOMOUS LIFE, DEEP THINKING, FORWARD KICK, PRECISION TURN, SOCCER, HEAD LED & BIOMECHANICAL GAIT TESTS PASSED");
    }

    private static void verifyCycle(String label, int[][] frames, boolean isSlow, int periodMs,
            ImprovedGaitWalker walker, int[] lo, int[] hi) {
        check(frames != null && frames.length == ImprovedGaitWalker.SAMPLES_PER_CYCLE,
                label + " cycle length must be " + ImprovedGaitWalker.SAMPLES_PER_CYCLE);
        check(frames.length == 12, label + " must be exact 12-frame tall ankle-flick cycle");

        double minZR = 999, maxZR = -999, minZL = 999, maxZL = -999;
        double minXR = 999, maxXR = -999, minXL = 999, maxXL = -999;
        double worstComNomX = 999, maxComNomX = -999, worstAbsComY = 0;
        double minSubCornerMm = 999, maxSubToeMm = -999, maxToeUpDeg = -999;
        double minTorsoFwd = 999, maxTorsoFwd = -999;
        double maxDsSlipMm = 0;
        int worstFrameDelta = 0;
        int minLegCalMargin = 999;
        int minHipRollR = 999, maxHipRollR = -999;

        for (int k = 0; k < frames.length; k++) {
            int[] fp = frames[k];
            int[] next = frames[(k + 1) % frames.length];
            int[] prev = frames[(k + frames.length - 1) % frames.length];
            check(fp.length == 20, label + " pose length 20");
            if (fp[6] < minHipRollR) minHipRollR = fp[6];
            if (fp[6] > maxHipRollR) maxHipRollR = fp[6];
            for (int i = 0; i < 20; i++) {
                check(fp[i] >= lo[i] && fp[i] <= hi[i],
                        label + " axis " + (i + 1) + " OOB at F" + k + ": " + fp[i]);
                if (i >= 6 && i <= 15) {
                    int margin = Math.min(fp[i] - lo[i], hi[i] - fp[i]);
                    if (margin < minLegCalMargin) minLegCalMargin = margin;
                }
                int d = Math.abs(fp[i] - prev[i]);
                if (d > worstFrameDelta) worstFrameDelta = d;
            }

            double[] rJoints = { fp[6], fp[7], fp[8], fp[9], fp[10] };
            double[] lJoints = { fp[11], fp[12], fp[13], fp[14], fp[15] };
            double[] fkR = ImprovedGaitWalker.soleFk(rJoints, true);
            double[] fkL = ImprovedGaitWalker.soleFk(lJoints, false);

            if (fkR[2] < minZR) minZR = fkR[2];
            if (fkR[2] > maxZR) maxZR = fkR[2];
            if (fkL[2] < minZL) minZL = fkL[2];
            if (fkL[2] > maxZL) maxZL = fkL[2];
            if (fkR[0] < minXR) minXR = fkR[0];
            if (fkR[0] > maxXR) maxXR = fkR[0];
            if (fkL[0] < minXL) minXL = fkL[0];
            if (fkL[0] > maxXL) maxXL = fkL[0];

            double[] nextR = { next[6], next[7], next[8], next[9], next[10] };
            double[] nextL = { next[11], next[12], next[13], next[14], next[15] };
            double[] nextFkR = ImprovedGaitWalker.soleFk(nextR, true);
            double[] nextFkL = ImprovedGaitWalker.soleFk(nextL, false);

            // DS zero-slip verification (F4->F5, F5->F6, F10->F11, F11->F0)
            if (k == 4 || k == 5 || k == 10 || k == 11) {
                double dx0 = fkR[0] - fkL[0];
                double dx1 = nextFkR[0] - nextFkL[0];
                double slipMm = Math.abs(dx1 - dx0) * 1000.0;
                if (slipMm > maxDsSlipMm) maxDsSlipMm = slipMm;
            }

            // 10x SUB-FRAME LINEAR INTERPOLATION CHECK across single-support swing (F1->F2, F2->F3, F7->F8, F8->F9)
            if (k == 1 || k == 2 || k == 7 || k == 8) {
                boolean stR = (k >= 7);
                for (int s = 0; s <= 10; s++) {
                    double a = s / 10.0;
                    double[] rSub = new double[5];
                    double[] lSub = new double[5];
                    for (int j = 0; j < 5; j++) {
                        rSub[j] = rJoints[j] * (1.0 - a) + nextR[j] * a;
                        lSub[j] = lJoints[j] * (1.0 - a) + nextL[j] * a;
                    }
                    double[] stJ = stR ? rSub : lSub;
                    double[] cNom = ImprovedGaitWalker.soleComInGround(stJ, stR, 0.0, 0.14);
                    if (cNom[0] < worstComNomX) worstComNomX = cNom[0];
                    if (cNom[0] > maxComNomX) maxComNomX = cNom[0];
                    if (Math.abs(cNom[1]) > worstAbsComY) worstAbsComY = Math.abs(cNom[1]);

                    double tf = ImprovedGaitWalker.torsoForwardPitchDeg(stJ, stR);
                    if (tf < minTorsoFwd) minTorsoFwd = tf;
                    if (tf > maxTorsoFwd) maxTorsoFwd = tf;

                    double[] swm = ImprovedGaitWalker.swingFootMetrics(rSub, lSub, stR);
                    if (swm[2] < minSubCornerMm) minSubCornerMm = swm[2];
                    if (swm[1] > maxSubToeMm) maxSubToeMm = swm[1];
                    if (swm[3] > maxToeUpDeg) maxToeUpDeg = swm[3];
                }
            }
        }

        // 1) Really tall stance (near BOOT_POSE -213.9mm, well above old crouched -194mm)
        check(minZR <= -0.204 && minZL <= -0.204,
                label + " must stand really tall (Z <= -204mm), got R=" + (minZR * 1000.0) + "mm L=" + (minZL * 1000.0) + "mm");

        // 2) Minimal hip sway (half of old 21 deg span; |COM_y| well inside +-37mm sole width)
        int hipRollSpan = maxHipRollR - minHipRollR;
        check(hipRollSpan <= 13,
                label + " hip sway too large! hipRollSpan=" + hipRollSpan + " deg (> 13 deg)");
        check(worstAbsComY <= 0.018,
                label + " lateral COM too far out! max|COM_y|=" + (worstAbsComY * 1000.0) + "mm (> 18mm)");

        // 3) Upright / backward torso pitch (NEVER hunched forward!) & dead-center foot CoM
        if (isSlow) {
            check(maxTorsoFwd <= -0.5,
                    label + " slow walk torso must lean slightly BACKWARD (<= -0.5 deg), got " + maxTorsoFwd + " deg");
        } else {
            check(maxTorsoFwd <= 1.0 && minTorsoFwd >= -1.0,
                    label + " fast walk torso must be vertical (-1..+1 deg), got " + minTorsoFwd + ".." + maxTorsoFwd + " deg");
        }
        check(worstComNomX >= 0.005 && maxComNomX <= 0.025,
                label + " COM_x must stay centered over sole (+5..+25mm), got "
                        + (worstComNomX * 1000.0) + ".." + (maxComNomX * 1000.0) + "mm");

        // 4) Visible ankle-piece flick-out + 4-corner positive ground clearance across all 10x sub-frames
        double minExpectedToeDeg = isSlow ? 10.0 : 13.0;
        double minExpectedToeMm = isSlow ? 24.0 : 28.0;
        check(maxToeUpDeg >= minExpectedToeDeg,
                label + " ankle flick toe-up too small: " + maxToeUpDeg + " deg (< " + minExpectedToeDeg + ")");
        check(maxSubToeMm >= minExpectedToeMm,
                label + " toe clearance too small: " + maxSubToeMm + "mm (< " + minExpectedToeMm + "mm)");
        check(minSubCornerMm >= 4.5,
                label + " swing foot 4-corner clearance too low: " + minSubCornerMm + "mm (< 4.5mm)");

        // 5) Servo hardware safety: generous >=10 deg leg calibration margin & safe angular velocity!
        check(minLegCalMargin >= 10,
                label + " leg calibration margin too tight: " + minLegCalMargin + " deg (< 10 deg)");
        double maxVelDegPerSec = (worstFrameDelta * 1000.0) / periodMs;
        check(maxVelDegPerSec <= 215.0,
                label + " servo velocity too high: " + maxVelDegPerSec + " deg/s (delta=" + worstFrameDelta + " deg)");
        check(maxDsSlipMm <= 3.2,
                label + " double-support slip too large: " + maxDsSlipMm + "mm");

        // 6) Seamless wrap F11 -> F0
        int wrapMaxDelta = 0;
        for (int i = 0; i < 20; i++) {
            int d = Math.abs(frames[0][i] - frames[11][i]);
            if (d > wrapMaxDelta) wrapMaxDelta = d;
        }
        check(wrapMaxDelta <= 12, label + " wrap F11->F0 jump too large: " + wrapMaxDelta + " deg");

        // 7) L/R symmetry
        double liftR = maxZR - minZR;
        double liftL = maxZL - minZL;
        double spanR = maxXR - minXR;
        double spanL = maxXL - minXL;
        check(liftR >= 0.011 && liftL >= 0.011,
                label + " lift >= 11mm, got R=" + (liftR * 1000.0) + "mm L=" + (liftL * 1000.0) + "mm");
        check(Math.abs(liftR - liftL) <= 0.002,
                label + " L/R lift symmetry <= 2mm, got R=" + (liftR * 1000.0) + "mm L=" + (liftL * 1000.0) + "mm");
        check(spanR >= 0.024 && spanL >= 0.024,
                label + " stride >= 24mm, got R=" + (spanR * 1000.0) + "mm L=" + (spanL * 1000.0) + "mm");
        check(Math.abs(spanR - spanL) <= 0.0025,
                label + " L/R stride symmetry <= 2.5mm, got R=" + (spanR * 1000.0) + "mm L=" + (spanL * 1000.0) + "mm");

        // 8) Transition poses within calibration margins
        int[][] transitions = {
                walker.getReadyPose(),
                walker.getFirstLiftRPose(),
                walker.getCloseLeftLiftPose(),
                walker.getCloseRightLiftPose()
        };
        for (int t = 0; t < transitions.length; t++) {
            int[] tp = transitions[t];
            for (int i = 0; i < 20; i++) {
                check(tp[i] >= lo[i] && tp[i] <= hi[i], label + " transition " + t + " axis " + (i + 1) + " OOB");
                if (i >= 6 && i <= 15) {
                    int m = Math.min(tp[i] - lo[i], hi[i] - tp[i]);
                    check(m >= 10, label + " transition " + t + " leg axis " + (i + 1) + " margin=" + m + " (< 10)");
                }
            }
        }

        System.out.println(String.format(
                "  [OK] %s (12f x %dms): Z=%.1fmm, hipSpan=%ddeg, torso=%.1f..%.1fdeg, COMx=+%.1f..+%.1fmm, |COMy|<=%.1fmm, corner>=+%.1fmm, toe=+%.1fmm(+%.1fdeg), legCalM>=%ddeg, maxVel=%.0fdeg/s",
                label, periodMs, minZR * 1000.0, hipRollSpan, minTorsoFwd, maxTorsoFwd,
                worstComNomX * 1000.0, maxComNomX * 1000.0, worstAbsComY * 1000.0,
                minSubCornerMm, maxSubToeMm, maxToeUpDeg, minLegCalMargin, maxVelDegPerSec));
    }

    private static void testImprovedGaitWalker() {
        int[] lo = new int[20];
        int[] hi = new int[20];
        for (int i = 0; i < 20; i++) {
            lo[i] = ApiValidator.servoCalMin(i + 1);
            hi[i] = ApiValidator.servoCalMax(i + 1);
        }
        GaitWalker.Sender noop = new GaitWalker.Sender() {
            @Override public boolean send(int[] pose, int durMs) { return true; }
        };
        ImprovedGaitWalker fastFwdWalker = new ImprovedGaitWalker(false, noop, ImprovedGaitWalker.BOOT_POSE, lo, hi, 1.0f, 1500L, true, null);
        ImprovedGaitWalker fastBackWalker = new ImprovedGaitWalker(true, noop, ImprovedGaitWalker.BOOT_POSE, lo, hi, 1.0f, 1500L, true, null);
        ImprovedGaitWalker slowFwdWalker = new ImprovedGaitWalker(false, noop, ImprovedGaitWalker.BOOT_POSE, lo, hi, 1.0f, 1500L, false, null);
        ImprovedGaitWalker slowBackWalker = new ImprovedGaitWalker(true, noop, ImprovedGaitWalker.BOOT_POSE, lo, hi, 1.0f, 1500L, false, null);

        // 1) Verify 12-frame tall ankle-flick timing constants
        check(ImprovedGaitWalker.SAMPLES_PER_CYCLE == 12,
                "SAMPLES_PER_CYCLE must be 12, got " + ImprovedGaitWalker.SAMPLES_PER_CYCLE);
        check(ImprovedGaitWalker.FAST_SAMPLES_PER_CYCLE == 12,
                "FAST_SAMPLES_PER_CYCLE must be 12, got " + ImprovedGaitWalker.FAST_SAMPLES_PER_CYCLE);
        check(ImprovedGaitWalker.FAST_PERIOD_MS == 105,
                "FAST_PERIOD_MS must be 105ms (1260ms cycle = 630ms/step), got " + ImprovedGaitWalker.FAST_PERIOD_MS);
        check(ImprovedGaitWalker.SLOW_PERIOD_MS == 165,
                "SLOW_PERIOD_MS must be 165ms (1980ms cycle), got " + ImprovedGaitWalker.SLOW_PERIOD_MS);
        check(ImprovedGaitWalker.BASE_PERIOD_MS == 165,
                "BASE_PERIOD_MS must be 165ms, got " + ImprovedGaitWalker.BASE_PERIOD_MS);
        check(ImprovedGaitWalker.MIN_PERIOD_MS == 85,
                "MIN_PERIOD_MS must be 85ms, got " + ImprovedGaitWalker.MIN_PERIOD_MS);

        // 2) Full 3D URDF 10x sub-frame verification for Fast & Slow, Forward & Backward!
        verifyCycle("Fast-Fwd", fastFwdWalker.getFastStaticCycle(), false, ImprovedGaitWalker.FAST_PERIOD_MS, fastFwdWalker, lo, hi);
        verifyCycle("Fast-Back", fastBackWalker.getFastStaticCycle(), false, ImprovedGaitWalker.FAST_PERIOD_MS, fastBackWalker, lo, hi);
        verifyCycle("Slow-Fwd", slowFwdWalker.getSlowStaticCycle(), true, ImprovedGaitWalker.SLOW_PERIOD_MS, slowFwdWalker, lo, hi);
        verifyCycle("Slow-Back", slowBackWalker.getSlowStaticCycle(), true, ImprovedGaitWalker.SLOW_PERIOD_MS, slowBackWalker, lo, hi);

        // 3) CRITICAL ACCELEROMETER BACKWARD-LEAN SIGN REGRESSION TESTS:
        //    Forward lean (+pitchDeg) MUST produce POSITIVE trim -> MORE NEGATIVE torsoForwardPitchDeg (lean BACKWARD!),
        //    and extreme negative trim MUST be hard-clamped so the torso NEVER leans forward!
        double trimAtUpright = ImprovedGaitWalker.computeSlowPitchTrimTarget(0.0, 0.0);
        double trimAtFwdTip = ImprovedGaitWalker.computeSlowPitchTrimTarget(+10.0, 0.0);
        double trimAtHardBack = ImprovedGaitWalker.computeSlowPitchTrimTarget(-15.0, 0.0);
        check(Math.abs(trimAtUpright) < 1e-6, "upright accel must produce 0 trim, got " + trimAtUpright);
        check(trimAtFwdTip >= 3.0 && trimAtFwdTip <= 4.5,
                "forward tip (+10 deg) MUST produce positive backward-lean trim (3..4.5 deg), got " + trimAtFwdTip);
        check(trimAtHardBack >= -1.5 && trimAtHardBack <= 0.0,
                "backward lean relaxation must clamp at >= -1.5 deg, got " + trimAtHardBack);

        int[] slowBaseF2 = slowFwdWalker.solveSlowFrameWithTrim(2, 0.0, 0.0);
        int[] slowBackLeanF2 = slowFwdWalker.solveSlowFrameWithTrim(2, +3.5, 0.0);
        int[] slowClampedF2 = slowFwdWalker.solveSlowFrameWithTrim(2, -10.0, 0.0);
        double[] lBase = { slowBaseF2[11], slowBaseF2[12], slowBaseF2[13], slowBaseF2[14], slowBaseF2[15] };
        double[] lBack = { slowBackLeanF2[11], slowBackLeanF2[12], slowBackLeanF2[13], slowBackLeanF2[14], slowBackLeanF2[15] };
        double[] lClamp = { slowClampedF2[11], slowClampedF2[12], slowClampedF2[13], slowClampedF2[14], slowClampedF2[15] };
        double tfBase = ImprovedGaitWalker.torsoForwardPitchDeg(lBase, false);
        double tfBack = ImprovedGaitWalker.torsoForwardPitchDeg(lBack, false);
        double tfClamp = ImprovedGaitWalker.torsoForwardPitchDeg(lClamp, false);
        double[] comBack = ImprovedGaitWalker.soleComInGround(lBack, false, 0.0, 0.14);
        check(tfBack < tfBase - 2.5,
                "positive pitchTrim MUST lean torso MORE BACKWARD! base=" + tfBase + " trim+3.5=" + tfBack);
        check(tfClamp <= 0.5,
                "hard floor MUST prevent accelerometer from ever leaning torso forward! got " + tfClamp);
        check(comBack[0] >= -0.012,
                "backward-lean trim must keep static COM well inside heel (>= -12mm), got " + (comBack[0] * 1000.0) + "mm");
        System.out.println(String.format(
                "  [OK] Accel Backward-Lean Sign Verified: baseTorso=%.1fdeg -> fwdTip(+3.5 trim)=%.1fdeg (COMx=%+.1fmm), clampFloor=%.1fdeg (NEVER forward!)",
                tfBase, tfBack, comBack[0] * 1000.0, tfClamp));

        // 4) Continuous samplePose interpolation smoothness & gaze offset
        int[] minV = new int[20];
        int[] maxV = new int[20];
        for (int i = 0; i < 20; i++) { minV[i] = 999; maxV[i] = -999; }
        int[] prev = null, first = null, second = null;
        int N = 120;
        for (int k = 0; k < N; k++) {
            double phi = (2.0 * Math.PI * k) / N;
            int[] p = fastFwdWalker.samplePose(phi, 1.0, 1.0);
            check(p.length == 20, "pose length 20");
            for (int i = 0; i < 20; i++) {
                check(p[i] >= lo[i] && p[i] <= hi[i], "samplePose axis " + (i + 1) + " OOB: " + p[i]);
                if (p[i] < minV[i]) minV[i] = p[i];
                if (p[i] > maxV[i]) maxV[i] = p[i];
                if (prev != null) {
                    check(Math.abs(p[i] - prev[i]) <= 6,
                            "samplePose discontinuity axis " + (i + 1) + " at k=" + k + ": " + prev[i] + "->" + p[i]);
                }
            }
            if (first == null) first = p;
            else if (second == null) second = p;
            prev = p;
        }
        for (int i = 0; i < 20; i++) {
            int wrapVel = first[i] - prev[i];
            int nextVel = second[i] - first[i];
            check(Math.abs(wrapVel) <= 4, "samplePose wrap jump axis " + (i + 1) + ": " + prev[i] + "->" + first[i]);
            check(Math.abs(nextVel - wrapVel) <= 2,
                    "samplePose wrap kink axis " + (i + 1) + ": prev=" + prev[i] + " first=" + first[i] + " second=" + second[i]);
        }
        check((maxV[0] - minV[0]) >= 28, "right shoulder pitch swing >= 28 deg, got " + (maxV[0] - minV[0]));
        check((maxV[3] - minV[3]) >= 28, "left shoulder pitch swing >= 28 deg, got " + (maxV[3] - minV[3]));
        fastFwdWalker.setGazeOffset(25.0, -14.0);
        int[] pGaze = fastFwdWalker.samplePose(0.0, 1.0, 1.0);
        check(pGaze[18] >= 140, "gaze pan offset should steer head right >= 140, got " + pGaze[18]);
        check(pGaze[19] <= 108, "gaze tilt offset should steer head UP <= 108, got " + pGaze[19]);
        fastFwdWalker.setGazeOffset(0.0, 0.0);

        // 5) Accelerometer gravity projection sign verification
        double[] gUp = ImprovedGaitWalker.computeGravityBase(new double[]{ 0.0, 0.0, 9.81 }, 120, 135);
        check(gUp != null && Math.abs(gUp[0]) < 0.02 && Math.abs(gUp[1]) < 0.02 && gUp[2] < -0.99,
                "upright gravity should be (0,0,-1)");
        double rad20 = Math.toRadians(20.0);
        double[] gFwd = ImprovedGaitWalker.computeGravityBase(
                new double[]{ 0.0, 9.81 * Math.sin(rad20), 9.81 * Math.cos(rad20) }, 120, 135);
        double pitchFwdDeg = Math.toDegrees(Math.atan2(gFwd[0], -gFwd[2]));
        check(Math.abs(pitchFwdDeg - 20.0) < 1.0, "20 deg forward tilt should read ~20 deg, got " + pitchFwdDeg);
        double rad15 = Math.toRadians(15.0);
        double[] gRoll = ImprovedGaitWalker.computeGravityBase(
                new double[]{ -9.81 * Math.sin(rad15), 0.0, 9.81 * Math.cos(rad15) }, 120, 135);
        double rollDeg = Math.toDegrees(Math.atan2(gRoll[1], -gRoll[2]));
        check(Math.abs(rollDeg - 15.0) < 1.0, "15 deg roll tilt should read ~15 deg, got " + rollDeg);

        // 6) LIVE Fast multi-cycle cadence (~1,260 ms/cycle), seamless tryResumeHold(), clean BOOT_POSE landing
        final int[] fastSent = { 0 };
        final int[][] fastLast = { null };
        final long[] cycle1Time = { 0 };
        final long[] cycle3Time = { 0 };
        final ImprovedGaitWalker[] fastRef = { null };
        final ImprovedGaitWalker liveFast = new ImprovedGaitWalker(false, new GaitWalker.Sender() {
            @Override public boolean send(int[] pose, int durMs) {
                fastSent[0]++;
                fastLast[0] = pose.clone();
                if (fastRef[0] != null) {
                    int c = fastRef[0].cycles();
                    if (c == 1 && cycle1Time[0] == 0) cycle1Time[0] = System.nanoTime() / 1000000L;
                    if (c == 3 && cycle3Time[0] == 0) cycle3Time[0] = System.nanoTime() / 1000000L;
                }
                return true;
            }
        }, ImprovedGaitWalker.BOOT_POSE, lo, hi, 1.0f, 0L, true, null);
        fastRef[0] = liveFast;
        Thread tf = new Thread(liveFast);
        tf.start();
        try {
            long deadline = System.currentTimeMillis() + 7000L;
            while (liveFast.cycles() < 1 && System.currentTimeMillis() < deadline) {
                Thread.sleep(20L);
            }
            Thread.sleep(200L);
            liveFast.release();
            Thread.sleep(40L);
            boolean resumed = liveFast.tryResumeHold(0L, 1.0f);
            check(resumed, "tryResumeHold() must seamlessly resume active loop before DS close!");
            while (liveFast.cycles() < 3 && System.currentTimeMillis() < deadline) {
                Thread.sleep(20L);
            }
            liveFast.release();
            tf.join(4000L);
        } catch (InterruptedException e) {
            throw new AssertionError(e);
        }
        check(liveFast.cycles() >= 3, "live fast walk should complete >=3 seamless cycles, got " + liveFast.cycles());
        long twoCycleMs = cycle3Time[0] - cycle1Time[0];
        check(twoCycleMs >= 2300L && twoCycleMs <= 2850L,
                "2 full 12-frame Fast cycles must take ~2520ms (1260ms/cycle), got " + twoCycleMs + "ms");
        check("released".equals(liveFast.endReason()),
                "live fast walk should end with 'released', got '" + liveFast.endReason() + "'");
        for (int i = 0; i < 20; i++) {
            check(fastLast[0][i] == ImprovedGaitWalker.BOOT_POSE[i],
                    "fast walk final standing pose must match BOOT_POSE on axis " + (i + 1));
        }
        System.out.println("  [OK] Live Fast Tall Ankle-Flick Loop: cycles=" + liveFast.cycles()
                + " 2-cycle=" + twoCycleMs + "ms (~" + (twoCycleMs / 2) + "ms/cycle), tryResumeHold=SEAMLESS, clean BOOT_POSE landing");

        // 7) LIVE Slow Walk with forward tipping (+12 deg after upright lead-in):
        //    MUST drive positive pitchTrimDeg (leaning torso BACKWARD) without false fall abort!
        final int[] slowSent = { 0 };
        final int[][] slowLast = { null };
        final double[] maxObservedPitchTrim = { 0.0 };
        final ImprovedGaitWalker[] slowRef = { null };
        // At headTilt=120, qPitch=-15 deg: upright torso produces head accel (-15 deg), +12 deg forward tip produces head accel (-3 deg)
        final double radUprightHead = Math.toRadians(-15.0);
        final double radFwdTipHead = Math.toRadians(-3.0); // => +12 deg forward torso tilt in base frame!
        ImprovedGaitWalker.AccelProvider forwardTipAccel = new ImprovedGaitWalker.AccelProvider() {
            @Override public double[] readAccel() {
                boolean walking = slowRef[0] != null && slowRef[0].phase() == GaitWalker.PHASE_WALKING;
                double rad = walking ? radFwdTipHead : radUprightHead;
                return new double[]{ 0.0, 9.81 * Math.sin(rad), 9.81 * Math.cos(rad) };
            }
        };
        final ImprovedGaitWalker liveSlow = new ImprovedGaitWalker(false, new GaitWalker.Sender() {
            @Override public boolean send(int[] pose, int durMs) {
                slowSent[0]++;
                slowLast[0] = pose.clone();
                if (slowRef[0] != null && slowRef[0].getLastPitchTrimDeg() > maxObservedPitchTrim[0]) {
                    maxObservedPitchTrim[0] = slowRef[0].getLastPitchTrimDeg();
                }
                return true;
            }
        }, ImprovedGaitWalker.BOOT_POSE, lo, hi, 1.0f, 0L, false, forwardTipAccel);
        slowRef[0] = liveSlow;
        Thread ts = new Thread(liveSlow);
        ts.start();
        try {
            long deadline = System.currentTimeMillis() + 8000L;
            while (liveSlow.cycles() < 1 && System.currentTimeMillis() < deadline) {
                Thread.sleep(30L);
            }
            liveSlow.release();
            ts.join(5000L);
        } catch (InterruptedException e) {
            throw new AssertionError(e);
        }
        check(liveSlow.cycles() >= 1, "live slow walk should complete >=1 cycle cleanly, got " + liveSlow.cycles());
        check(liveSlow.getAccelMistakesDetected() == 0,
                "12 deg forward tip must be stabilized (not fall-aborted), got mistakes=" + liveSlow.getAccelMistakesDetected());
        check(maxObservedPitchTrim[0] >= 2.5,
                "live slow walk under +12 deg forward tip MUST apply positive backward-lean trim (>= +2.5 deg), got " + maxObservedPitchTrim[0]);
        check("released".equals(liveSlow.endReason()),
                "live slow walk should end with 'released', got '" + liveSlow.endReason() + "'");
        for (int i = 0; i < 20; i++) {
            check(slowLast[0][i] == ImprovedGaitWalker.BOOT_POSE[i],
                    "slow walk final standing pose must match BOOT_POSE on axis " + (i + 1));
        }
        System.out.println(String.format(
                "  [OK] Live Slow Walk (+12 deg forward tip): cycles=%d, frames=%d, maxBackLeanTrim=+%.2fdeg, mistakes=0, clean BOOT_POSE landing",
                liveSlow.cycles(), slowSent[0], maxObservedPitchTrim[0]));

        // 8) LIVE Slow Walk fall-abort check (>= 40 deg tilt aborts with accel-fall)
        final double radFall = Math.toRadians(50.0);
        ImprovedGaitWalker.AccelProvider fallAccel = new ImprovedGaitWalker.AccelProvider() {
            @Override public double[] readAccel() {
                return new double[]{ 0.0, 9.81 * Math.sin(radFall), 9.81 * Math.cos(radFall) };
            }
        };
        final ImprovedGaitWalker liveFall = new ImprovedGaitWalker(false, noop,
                ImprovedGaitWalker.BOOT_POSE, lo, hi, 1.0f, 0L, false, fallAccel);
        Thread tfall = new Thread(liveFall);
        tfall.start();
        try {
            tfall.join(4000L);
        } catch (InterruptedException e) {
            throw new AssertionError(e);
        }
        check("accel-fall".equals(liveFall.endReason()),
                "50 deg fall tilt must abort with 'accel-fall', got '" + liveFall.endReason() + "'");
        check(liveFall.getAccelMistakesDetected() >= 1, "fall abort must increment accelMistakesDetected");
        System.out.println("  [OK] Live Slow Walk Fall Abort: endReason=" + liveFall.endReason()
                + ", mistakes=" + liveFall.getAccelMistakesDetected());
    }

    private static void testConsciousnessEngine() {
        ConsciousnessEngine ce = new ConsciousnessEngine(new Random(42L));
        long t = 10_000L;

        // 1) Face observed -> locks on, happy perk, delighted/attentive mood
        ce.onFaceObserved(t, 0.72f, 0.35f, 0.22f, "Alex");
        ConsciousnessEngine.Snapshot s1 = ce.tick(t + 200L, 0.2f, true, 0);
        check(s1.faceLocked, "faceLocked should be true");
        check(s1.focus == ConsciousnessEngine.AttentionFocus.TRACKING_FACE, "focus should be TRACKING_FACE");
        check(s1.mood == ConsciousnessEngine.Mood.DELIGHTED, "known person should elicit DELIGHTED mood");
        check(s1.activeImpulse == ConsciousnessEngine.Impulse.HAPPY_PERK, "new face should trigger HAPPY_PERK");

        // 2) Face leaves -> lingering gaze -> wandering
        ConsciousnessEngine.Snapshot s2 = ce.tick(t + 2_000L, 0.2f, true, 0);
        check(s2.focus == ConsciousnessEngine.AttentionFocus.LINGERING_GAZE, "should linger after face leaves");
        ConsciousnessEngine.Snapshot s3 = ce.tick(t + 5_000L, 0.2f, true, 0);
        check(s3.focus == ConsciousnessEngine.AttentionFocus.WANDERING, "should resume WANDERING");

        // 3) Legs observed -> looking up
        ce.onLegsObserved(t + 5_500L, 0.65f, 0.85f);
        ConsciousnessEngine.Snapshot sLegs = ce.tick(t + 5_700L, 0.2f, true, 0);
        check(sLegs.focus == ConsciousnessEngine.AttentionFocus.LOOKING_UP_AT_PERSON, "legs -> LOOKING_UP_AT_PERSON");

        // 4) Sudden sonar approach -> startled perk
        ce.onSonarReading(t + 9_000L, 82);
        ce.onSonarReading(t + 9_500L, 48);
        ConsciousnessEngine.Snapshot sNear = ce.tick(t + 9_700L, 0.2f, true, 0);
        check(sNear.focus == ConsciousnessEngine.AttentionFocus.REACTING_NEARBY, "sonar drop -> REACTING_NEARBY");
        check(sNear.mood == ConsciousnessEngine.Mood.STARTLED, "sonar drop -> STARTLED");
        check(sNear.activeImpulse == ConsciousnessEngine.Impulse.STARTLED_PERK, "sonar drop -> STARTLED_PERK");

        // 5) Resting mode
        ce.setResting(true);
        ConsciousnessEngine.Snapshot sRest = ce.tick(t + 12_000L, 0.2f, false, 100);
        check(sRest.focus == ConsciousnessEngine.AttentionFocus.RESTING, "rest -> RESTING");
        check(sRest.mood == ConsciousnessEngine.Mood.SLEEPY, "rest -> SLEEPY");
        System.out.println("  [OK] ConsciousnessEngine sensory fusion, mood transitions & impulses");
    }

    private static void testLivingIdlePoseSynthesizer() {
        check(LivingIdleController.TICK_MS >= GaitWalker.WALK_MIN_UPDATE_MS,
                "LivingIdleController.TICK_MS must be >= 300ms hardware floor, got " + LivingIdleController.TICK_MS);
        check(LivingIdleController.MOVE_MS > LivingIdleController.TICK_MS,
                "MOVE_MS must overlap TICK_MS cleanly");
        check(LivingIdleController.RESUME_MOVE_MS >= 650,
                "RESUME_MOVE_MS should gently glide back into idle >= 650ms");

        ConsciousnessEngine ce = new ConsciousnessEngine(new Random(7L));
        LivingIdleController.PoseSynthesizer synth = new LivingIdleController.PoseSynthesizer(new Random(99L));

        int[] minV = new int[20];
        int[] maxV = new int[20];
        for (int i = 0; i < 20; i++) { minV[i] = 999; maxV[i] = -999; }

        long t = 20_000L;
        long tickMs = LivingIdleController.TICK_MS;
        double dtSec = tickMs / 1000.0;
        int[] prev = null;
        int[] prevPrev = null;
        int impulsesSeen = 0;
        int chatterReversals = 0;

        // Phase A: 85 ticks (~32s) of organic wandering idle at real 380ms hardware cadence
        for (int k = 0; k < 85; k++) {
            t += tickMs;
            ConsciousnessEngine.Snapshot snap = ce.tick(t, (float) dtSec, true, 0);
            if (snap.activeImpulse != ConsciousnessEngine.Impulse.NONE) impulsesSeen++;
            int[] pose = synth.step(t, dtSec, snap, ImprovedGaitWalker.BOOT_POSE);
            verifyLivingPose(pose, prev, k);
            for (int i = 0; i < 20; i++) {
                if (pose[i] < minV[i]) minV[i] = pose[i];
                if (pose[i] > maxV[i]) maxV[i] = pose[i];
                if (prev != null && prevPrev != null) {
                    int d1 = prev[i] - prevPrev[i];
                    int d2 = pose[i] - prev[i];
                    if (d1 != 0 && d2 == -d1 && Math.abs(d2) == 1) {
                        chatterReversals++;
                    }
                }
            }
            prevPrev = prev;
            prev = pose;
        }
        check(impulsesSeen > 0, "at least one spontaneous impulse should fire in 30s");
        check(chatterReversals == 0,
                "anti-jitter hysteresis should eliminate +-1 deg consecutive reversals, got " + chatterReversals);
        // Verify head, arms, hands, and legs ALL have genuine living movement!
        check((maxV[18] - minV[18]) >= 20, "head pan should wander organically >= 20 deg, got " + (maxV[18] - minV[18]));
        check((maxV[19] - minV[19]) >= 8, "head tilt should wander organically >= 8 deg, got " + (maxV[19] - minV[19]));
        check((maxV[6] - minV[6]) >= 5, "hip roll should shift weight >= 5 deg, got " + (maxV[6] - minV[6]));
        check((maxV[8] - minV[8]) >= 5, "right knee should flex organically >= 5 deg, got " + (maxV[8] - minV[8]));
        check((maxV[13] - minV[13]) >= 5, "left knee should flex organically >= 5 deg, got " + (maxV[13] - minV[13]));
        check((maxV[0] - minV[0]) >= 6, "right arm should breathe/gesture >= 6 deg, got " + (maxV[0] - minV[0]));
        check((maxV[16] - minV[16]) >= 6, "right wrist should move >= 6 deg, got " + (maxV[16] - minV[16]));

        // Phase B: Face appears on the RIGHT & HIGH (fx=0.86, fy=0.18) -> head must follow RIGHT (>128) and UP (<=114)!
        int[] lastRight = null;
        for (int k = 0; k < 14; k++) {
            t += tickMs;
            ce.onFaceObserved(t, 0.86f, 0.18f, 0.25f, "");
            ConsciousnessEngine.Snapshot snap = ce.tick(t, (float) dtSec, true, 0);
            int[] pose = synth.step(t, dtSec, snap, ImprovedGaitWalker.BOOT_POSE);
            verifyLivingPose(pose, prev, 1000 + k);
            prev = pose;
            lastRight = pose;
        }
        check(lastRight[18] > 128, "face on right should steer pan > 128, got " + lastRight[18]);
        check(lastRight[19] <= 114, "face high in frame should steer tilt UP <= 114, got " + lastRight[19]);

        // Phase C: Face moves to the LEFT (fx=0.14, fy=0.52) -> head must smoothly follow LEFT (<112)!
        int[] lastLeft = null;
        for (int k = 0; k < 18; k++) {
            t += tickMs;
            ce.onFaceObserved(t, 0.14f, 0.52f, 0.25f, "");
            ConsciousnessEngine.Snapshot snap = ce.tick(t, (float) dtSec, true, 0);
            int[] pose = synth.step(t, dtSec, snap, ImprovedGaitWalker.BOOT_POSE);
            verifyLivingPose(pose, prev, 2000 + k);
            prev = pose;
            lastLeft = pose;
        }
        check(lastLeft[18] < 112, "face on left should steer pan < 112, got " + lastLeft[18]);
        System.out.println("  [OK] LivingIdleController smooth 380ms cadence, zero +-1 deg jitter, dead-flat soles & face-lock tracking");
    }

    private static void verifyLivingPose(int[] pose, int[] prev, int stepIdx) {
        check(pose.length == 20, "pose len 20");
        for (int i = 0; i < 20; i++) {
            int lo = ApiValidator.servoCalMin(i + 1);
            int hi = ApiValidator.servoCalMax(i + 1);
            check(pose[i] >= lo && pose[i] <= hi,
                    "step " + stepIdx + " axis " + (i + 1) + " OOB: " + pose[i] + " not in [" + lo + "," + hi + "]");
            if (prev != null) {
                int maxStep = (i >= 18) ? 8 : 4;
                check(Math.abs(pose[i] - prev[i]) <= maxStep,
                        "step " + stepIdx + " axis " + (i + 1) + " exceeded slew " + maxStep + ": " + prev[i] + "->" + pose[i]);
            }
        }
        // Soles must stay dead-flat: ankle roll matches hip roll identically (0 deg twist)!
        check(pose[6] == pose[10], "right sole roll mismatch: hip=" + pose[6] + " ank=" + pose[10]);
        check(pose[11] == pose[15], "left sole roll mismatch: hip=" + pose[11] + " ank=" + pose[15]);
        // Soles must stay level in pitch: exact ankleComp within integer rounding (<= 1.2 deg)!
        double expRAnk = LivingIdleController.PoseSynthesizer.ankleComp(pose[7], pose[8], true, -7.0);
        double expLAnk = LivingIdleController.PoseSynthesizer.ankleComp(pose[12], pose[13], false, -7.0);
        check(Math.abs(pose[9] - expRAnk) <= 1.2, "right ankle pitch off-level: got=" + pose[9] + " exp=" + expRAnk);
        check(Math.abs(pose[14] - expLAnk) <= 1.2, "left ankle pitch off-level: got=" + pose[14] + " exp=" + expLAnk);
    }

    private static void testForwardKickPlanner() {
        // 1) Verify BOTH Right-Leg Forward Kick and Left-Leg Forward Kick in 3D URDF FK + 10x sub-frames
        double[] reachByLeg = new double[2];
        for (int legIdx = 0; legIdx < 2; legIdx++) {
            boolean kickLeft = (legIdx == 1);
            boolean stanceRight = kickLeft;
            String label = kickLeft ? "Left-Leg Forward Kick" : "Right-Leg Forward Kick";
            ForwardKickPlanner.KickStage[] seq = ForwardKickPlanner.buildKickSequence(kickLeft, 120, 120);
            check(seq.length == 10, label + " must have 10 stages");

            double worstComNom = 999.0, worstComRear = 999.0, worstComY = 0.0;
            double swingMinClear = 999.0, maxVel = 0.0;
            double minKickX = 999.0, maxKickX = -999.0;
            double minStrikeY = 999.0, maxStrikeY = -999.0;

            for (int i = 0; i < seq.length; i++) {
                ForwardKickPlanner.KickStage st = seq[i];
                check(st.pose.length == 20, label + " stage " + st.name + " pose len 20");
                for (int a = 0; a < 20; a++) {
                    int lo = ApiValidator.servoCalMin(a + 1);
                    int hi = ApiValidator.servoCalMax(a + 1);
                    check(st.pose[a] >= lo && st.pose[a] <= hi,
                            label + " stage " + st.name + " axis #" + (a + 1) + " OOB: " + st.pose[a]);
                }
                // Verify NO yoga sideways hip roll (old side-kick was ±43 deg!)
                check(Math.abs(st.pose[6] - 120) <= 16 && Math.abs(st.pose[11] - 120) <= 16,
                        label + " stage " + st.name + " sideways hip roll too large! R=" + st.pose[6] + " L=" + st.pose[11]);

                double[] stQ = stanceRight
                        ? new double[]{st.pose[6], st.pose[7], st.pose[8], st.pose[9], st.pose[10]}
                        : new double[]{st.pose[11], st.pose[12], st.pose[13], st.pose[14], st.pose[15]};
                double[] kQ = stanceRight
                        ? new double[]{st.pose[11], st.pose[12], st.pose[13], st.pose[14], st.pose[15]}
                        : new double[]{st.pose[6], st.pose[7], st.pose[8], st.pose[9], st.pose[10]};
                double[] wk = ForwardKickPlanner.kickSoleInStanceWorld(stQ, stanceRight, kQ, !stanceRight);
                double kxMm = wk[0] * 1000.0;
                double kyMm = wk[1] * 1000.0;
                if (kxMm < minKickX) minKickX = kxMm;
                if (kxMm > maxKickX) maxKickX = kxMm;
                if ("2_lift_back".equals(st.name) || "3_mid_swing".equals(st.name) || "4_kick_fwd".equals(st.name)) {
                    if (kyMm < minStrikeY) minStrikeY = kyMm;
                    if (kyMm > maxStrikeY) maxStrikeY = kyMm;
                }

                if (i > 0) {
                    ForwardKickPlanner.KickStage prev = seq[i - 1];
                    int md = 0;
                    for (int a = 0; a < 20; a++) {
                        int d = Math.abs(st.pose[a] - prev.pose[a]);
                        if (d > md) md = d;
                    }
                    double vel = (md * 1000.0) / st.moveMs;
                    if (vel > maxVel) maxVel = vel;

                    // 10x sub-frame verification (exact chest MCU trajectory)
                    for (int sub = 0; sub <= 10; sub++) {
                        double t = sub / 10.0;
                        double[] sp = new double[20];
                        for (int a = 0; a < 20; a++) {
                            sp[a] = prev.pose[a] * (1.0 - t) + st.pose[a] * t;
                        }
                        double[] sst = stanceRight
                                ? new double[]{sp[6], sp[7], sp[8], sp[9], sp[10]}
                                : new double[]{sp[11], sp[12], sp[13], sp[14], sp[15]};
                        double[] sk = stanceRight
                                ? new double[]{sp[11], sp[12], sp[13], sp[14], sp[15]}
                                : new double[]{sp[6], sp[7], sp[8], sp[9], sp[10]};
                        if (st.singleSupport || prev.singleSupport) {
                            double[] cn = ImprovedGaitWalker.soleComInGround(sst, stanceRight, 0.0, 0.14);
                            double[] cr = ImprovedGaitWalker.soleComInGround(sst, stanceRight, -0.015, 0.14);
                            if (cn[0] * 1000.0 < worstComNom) worstComNom = cn[0] * 1000.0;
                            if (cr[0] * 1000.0 < worstComRear) worstComRear = cr[0] * 1000.0;
                            if (Math.abs(cn[1] * 1000.0) > worstComY) worstComY = Math.abs(cn[1] * 1000.0);
                        }
                        if (st.singleSupport && prev.singleSupport) {
                            double[] swk = ForwardKickPlanner.kickSoleInStanceWorld(sst, stanceRight, sk, !stanceRight);
                            if (swk[2] * 1000.0 < swingMinClear) swingMinClear = swk[2] * 1000.0;
                        }
                    }
                }
            }

            // Verify final frame returns exactly to BOOT_POSE
            int[] last = seq[seq.length - 1].pose;
            for (int a = 0; a < 20; a++) {
                check(last[a] == ImprovedGaitWalker.BOOT_POSE[a],
                        label + " final stage axis #" + (a + 1) + " must equal BOOT_POSE");
            }

            double ySpread = maxStrikeY - minStrikeY;
            reachByLeg[legIdx] = maxKickX;
            check(maxKickX >= 95.0, label + " must kick straight FORWARD >= +95mm, got " + maxKickX + "mm");
            check(minKickX <= -55.0, label + " wind-up must pull back <= -55mm, got " + minKickX + "mm");
            check(ySpread <= 6.0, label + " must stay strictly straight (Y spread <= 6mm), got " + ySpread + "mm");
            check(swingMinClear >= 10.0, label + " swing clearance >= +10mm across all 10x sub-frames, got " + swingMinClear + "mm");
            check(worstComNom >= 28.0 && worstComNom <= 42.0, label + " subSS COM_nom out of sweet spot: " + worstComNom + "mm");
            check(worstComRear >= 14.0, label + " subSS COM_rear tip risk: " + worstComRear + "mm");
            check(worstComY <= 4.0, label + " subSS lateral COM tip risk: " + worstComY + "mm");
            check(maxVel <= 250.0, label + " servo velocity too high: " + maxVel + " deg/s");

            System.out.println(String.format(
                    "  [OK] %s (10 stages): kickX=%+.1f..%+.1fmm (stroke=%.1fmm), strikeYSpread=%.1fmm, swingMinClear=%+.1fmm, subSS COM_nom=%+.1fmm, COM_rear=%+.1fmm, max|COM_y|=%.1fmm, maxVel=%.0fdeg/s",
                    label, minKickX, maxKickX, maxKickX - minKickX, ySpread, swingMinClear,
                    worstComNom, worstComRear, worstComY, maxVel));
        }
        check(Math.abs(reachByLeg[0] - reachByLeg[1]) <= 1.0,
                "L/R forward kick reach symmetry <= 1mm: R=" + reachByLeg[0] + " L=" + reachByLeg[1]);

        // 2) Verify head-pan-compensated item-to-leg detection
        ForwardKickPlanner.ItemLegEstimate none = ForwardKickPlanner.detectItemLeg(false, 0.3f, 0.8f, 120, 30);
        check(!none.detected && "none".equals(none.legZone) && "".equals(none.recommendedLeg), "no item must return none");

        // Straight head (pan=120): left side (cx=0.28) -> left leg; right side (cx=0.72) -> right leg; center (cx=0.50) -> center
        ForwardKickPlanner.ItemLegEstimate leftStraight = ForwardKickPlanner.detectItemLeg(true, 0.28f, 0.80f, 120, 28);
        check("left".equals(leftStraight.legZone) && "left".equals(leftStraight.recommendedLeg) && leftStraight.bearingDeg < -10.0,
                "straight head left item must map to LEFT leg, got " + leftStraight.legZone + " (" + leftStraight.bearingDeg + ")");

        ForwardKickPlanner.ItemLegEstimate rightStraight = ForwardKickPlanner.detectItemLeg(true, 0.72f, 0.80f, 120, 28);
        check("right".equals(rightStraight.legZone) && "right".equals(rightStraight.recommendedLeg) && rightStraight.bearingDeg > 10.0,
                "straight head right item must map to RIGHT leg, got " + rightStraight.legZone + " (" + rightStraight.bearingDeg + ")");

        ForwardKickPlanner.ItemLegEstimate centerStraight = ForwardKickPlanner.detectItemLeg(true, 0.50f, 0.80f, 120, 28);
        check("center".equals(centerStraight.legZone) && !centerStraight.recommendedLeg.isEmpty(),
                "straight head centered item must map to center, got " + centerStraight.legZone);

        // Head turned RIGHT (pan=145, +25 deg) looking directly at item (cx=0.50) -> item is in front of RIGHT leg!
        ForwardKickPlanner.ItemLegEstimate headRightCenter = ForwardKickPlanner.detectItemLeg(true, 0.50f, 0.80f, 145, 28);
        check("right".equals(headRightCenter.legZone) && "right".equals(headRightCenter.recommendedLeg) && headRightCenter.bearingDeg > 20.0,
                "head turned right looking at item must map to RIGHT leg, got " + headRightCenter.legZone);

        // Head turned LEFT (pan=95, -25 deg) looking directly at item (cx=0.50) -> item is in front of LEFT leg!
        ForwardKickPlanner.ItemLegEstimate headLeftCenter = ForwardKickPlanner.detectItemLeg(true, 0.50f, 0.80f, 95, 28);
        check("left".equals(headLeftCenter.legZone) && "left".equals(headLeftCenter.recommendedLeg) && headLeftCenter.bearingDeg < -20.0,
                "head turned left looking at item must map to LEFT leg, got " + headLeftCenter.legZone);

        // Head turned LEFT (pan=100, -20 deg) with item at right of camera (cx=0.80 -> +18 deg) -> net -2 deg -> center (nearest left)
        ForwardKickPlanner.ItemLegEstimate compensated = ForwardKickPlanner.detectItemLeg(true, 0.80f, 0.80f, 100, 28);
        check("center".equals(compensated.legZone) && "left".equals(compensated.recommendedLeg),
                "head-pan compensated item must map to center/left, got " + compensated.legZone + "/" + compensated.recommendedLeg);

        System.out.println("  [OK] ForwardKickPlanner item-to-leg detection (straight + head-pan-compensated L/R/center)");
    }

    private static void verifyLifeSequence(String name, int[] startPose,
            AutonomousLifeChoreographer.Stage[] stages, boolean requireBootEnd,
            double maxAllowedTorsoDeg, int minRequiredLegMargin) {
        check(stages != null && stages.length > 0, name + " must have stages");
        int[] prev = startPose.clone();
        int minLegM = 999;
        double minComX = 999, maxComX = -999, maxAbsComY = 0;
        double maxAbsTorso = 0;
        double maxVel = 0;
        double minZ = 999;

        for (int idx = 0; idx < stages.length; idx++) {
            AutonomousLifeChoreographer.Stage st = stages[idx];
            int[] p = st.pose;
            check(p != null && p.length == 20, name + " stage " + st.label + " length 20");
            check(st.moveMs >= 250 && st.pauseMs >= st.moveMs, name + " stage " + st.label + " timing");

            for (int i = 0; i < 20; i++) {
                int lo = ApiValidator.servoCalMin(i + 1);
                int hi = ApiValidator.servoCalMax(i + 1);
                check(p[i] >= lo && p[i] <= hi,
                        name + " " + st.label + " axis " + (i + 1) + " OOB: " + p[i]);
                if (i >= 6 && i <= 15) {
                    int m = Math.min(p[i] - lo, hi - p[i]);
                    if (m < minLegM) minLegM = m;
                }
                double vel = (Math.abs(p[i] - prev[i]) * 1000.0) / st.moveMs;
                if (vel > maxVel) maxVel = vel;
            }

            // 10x sub-frame URDF balance & torso tilt check across every transition!
            for (int sub = 0; sub <= 10; sub++) {
                double a = sub / 10.0;
                double[] rJ = new double[5];
                double[] lJ = new double[5];
                for (int j = 0; j < 5; j++) {
                    rJ[j] = prev[6 + j] * (1.0 - a) + p[6 + j] * a;
                    lJ[j] = prev[11 + j] * (1.0 - a) + p[11 + j] * a;
                }
                double[] fkR = ImprovedGaitWalker.soleFk(rJ, true);
                double[] fkL = ImprovedGaitWalker.soleFk(lJ, false);
                if (fkR[2] < minZ) minZ = fkR[2];
                check(Math.abs(fkR[2] - fkL[2]) <= 0.008,
                        name + " " + st.label + " L/R sole height mismatch: " + Math.abs(fkR[2] - fkL[2]));

                double[] cR = ImprovedGaitWalker.soleComInGround(rJ, true, 0.0, 0.14);
                double[] cL = ImprovedGaitWalker.soleComInGround(lJ, false, 0.0, 0.14);
                double comX = 0.5 * (cR[0] + cL[0]) * 1000.0;
                double comY = 0.5 * (cR[1] + cL[1]) * 1000.0;
                if (comX < minComX) minComX = comX;
                if (comX > maxComX) maxComX = comX;
                if (Math.abs(comY) > maxAbsComY) maxAbsComY = Math.abs(comY);

                double tf = ImprovedGaitWalker.torsoForwardPitchDeg(rJ, true);
                if (Math.abs(tf) > maxAbsTorso) maxAbsTorso = Math.abs(tf);
            }
            prev = p;
        }

        // Strict hardware safety assertions:
        check(minLegM >= minRequiredLegMargin,
                name + " leg calibration margin too tight: " + minLegM + " (< " + minRequiredLegMargin + ")");
        check(minComX >= 4.0 && maxComX <= 36.0,
                name + " static COMx out of safe sole center (+4..+36mm): " + minComX + ".." + maxComX);
        check(maxAbsComY <= 18.0,
                name + " lateral COMy too large: " + maxAbsComY + "mm");
        // CRITICAL: Torso tilt MUST stay well below FallRecoveryDetector's 55 deg threshold!
        check(maxAbsTorso <= maxAllowedTorsoDeg && maxAbsTorso <= 22.0,
                name + " torso tilt too large (risks FallRecovery interference): " + maxAbsTorso + " deg");
        check(maxVel <= 180.0,
                name + " servo angular velocity too fast: " + maxVel + " deg/s");

        if (requireBootEnd) {
            int[] last = stages[stages.length - 1].pose;
            for (int i = 6; i <= 15; i++) {
                check(last[i] == ImprovedGaitWalker.BOOT_POSE[i],
                        name + " must return legs cleanly to BOOT_POSE at axis " + (i + 1));
            }
        }
        System.out.println(String.format(
                "  [OK] Life %-14s (%d stages): legM>=%ddeg, COMx=+%.1f..+%.1fmm, |COMy|<=%.1fmm, |torso|<=%.1fdeg, maxVel=%.0fdeg/s",
                name, stages.length, minLegM, minComX, maxComX, maxAbsComY, maxAbsTorso, maxVel));
    }

    private static void testAutonomousLifeChoreographer() {
        int[] boot = ImprovedGaitWalker.BOOT_POSE;
        // 1) Verify Sit Down -> Seated Life (25s with face-following & seated wave) -> Stand Up!
        AutonomousLifeChoreographer.Stage[] sitDown = AutonomousLifeChoreographer.buildSitDownStages(120, 114);
        verifyLifeSequence("SitDown", boot, sitDown, false, 10.0, 12);
        int[] seatedStart = sitDown[sitDown.length - 1].pose;

        // Verify SeatedLifeSynthesizer over 65 frames (~25s): breathing, glancing, face-lock, seated wave!
        AutonomousLifeChoreographer.SeatedLifeSynthesizer synth =
                new AutonomousLifeChoreographer.SeatedLifeSynthesizer(42L);
        synth.reset(120, 114);
        int[] prevSeated = seatedStart.clone();
        int minSeatedLegM = 999;
        double maxSeatedTorso = 0;
        int minSeatedPan = 999, maxSeatedPan = -999;
        int maxSeatedWaveArmDelta = 0;
        long tMs = 10_000L;
        for (int step = 0; step < 65; step++) {
            tMs += 380L;
            boolean faceOn = (step >= 20 && step <= 38);
            if (step == 22) synth.triggerSeatedWave();
            float fx = faceOn ? (0.30f + 0.02f * (step - 20)) : -1f;
            float fy = faceOn ? 0.36f : -1f;
            int[] sp = synth.nextPose(tMs, 0.38, faceOn, fx, fy);
            for (int i = 0; i < 20; i++) {
                int lo = ApiValidator.servoCalMin(i + 1);
                int hi = ApiValidator.servoCalMax(i + 1);
                check(sp[i] >= lo && sp[i] <= hi, "SeatedLife OOB axis " + (i + 1));
                if (i >= 6 && i <= 15) {
                    int m = Math.min(sp[i] - lo, hi - sp[i]);
                    if (m < minSeatedLegM) minSeatedLegM = m;
                }
                if (i >= 6 && i <= 15) {
                    check(Math.abs(sp[i] - prevSeated[i]) <= 6, "SeatedLife leg slew too fast");
                }
            }
            if (sp[18] < minSeatedPan) minSeatedPan = sp[18];
            if (sp[18] > maxSeatedPan) maxSeatedPan = sp[18];
            int armLift = Math.abs(sp[0] - seatedStart[0]);
            if (armLift > maxSeatedWaveArmDelta) maxSeatedWaveArmDelta = armLift;
            double[] rJ = {sp[6], sp[7], sp[8], sp[9], sp[10]};
            double[] lJ = {sp[11], sp[12], sp[13], sp[14], sp[15]};
            double[] cR = ImprovedGaitWalker.soleComInGround(rJ, true, 0.0, 0.14);
            double[] cL = ImprovedGaitWalker.soleComInGround(lJ, false, 0.0, 0.14);
            double comX = 0.5 * (cR[0] + cL[0]) * 1000.0;
            check(comX >= 10.0 && comX <= 34.0, "SeatedLife COMx out of balance: " + comX);
            double tf = Math.abs(ImprovedGaitWalker.torsoForwardPitchDeg(rJ, true));
            if (tf > maxSeatedTorso) maxSeatedTorso = tf;
            prevSeated = sp;
        }
        check(minSeatedLegM >= 10, "SeatedLife leg margin >= 10, got " + minSeatedLegM);
        check(maxSeatedTorso <= 10.0, "SeatedLife torso tilt must stay <= 10 deg, got " + maxSeatedTorso);
        check(maxSeatedPan - minSeatedPan >= 12, "SeatedLife must actively look around & track face");
        check(maxSeatedWaveArmDelta >= 25, "SeatedLife seated wave must clearly raise right arm");
        System.out.println(String.format(
                "  [OK] Life SeatedSynth   (65 ticks): legM>=%ddeg, |torso|<=%.1fdeg, pan=%d..%d, waveLift=%ddeg",
                minSeatedLegM, maxSeatedTorso, minSeatedPan, maxSeatedPan, maxSeatedWaveArmDelta));

        AutonomousLifeChoreographer.Stage[] standUp =
                AutonomousLifeChoreographer.buildStandUpFromSitStages(synth.currentPan(), synth.currentTilt());
        verifyLifeSequence("StandUp", prevSeated, standUp, true, 10.0, 12);

        // 2) Verify Bend Down to Examine, Morning Stretch, Thoughtful Ponder, Delight Bounce & Warm Wave!
        verifyLifeSequence("BendExamine", boot, AutonomousLifeChoreographer.buildBendExamineStages(126), true, 16.0, 12);
        verifyLifeSequence("Stretch", boot, AutonomousLifeChoreographer.buildStretchStages(), true, 10.0, 14);
        verifyLifeSequence("PonderL", boot, AutonomousLifeChoreographer.buildPonderStages(true), true, 10.0, 14);
        verifyLifeSequence("PonderR", boot, AutonomousLifeChoreographer.buildPonderStages(false), true, 10.0, 14);
        verifyLifeSequence("DelightBounce", boot, AutonomousLifeChoreographer.buildDelightBounceStages(118), true, 10.0, 14);
        verifyLifeSequence("WarmWave", boot, AutonomousLifeChoreographer.buildWarmWaveStages(132, 112), true, 10.0, 14);

        // 3) Verify LifeDecisionEngine human priorities (face > legs > examine/kick > wall > sit/scan/stretch/ponder)
        AutonomousLifeChoreographer.SensoryInput in = new AutonomousLifeChoreographer.SensoryInput();
        in.faceVisible = true;
        in.timeSinceLastGreetMs = 15_000L;
        check(AutonomousLifeChoreographer.LifeDecisionEngine.choose(in)
                == AutonomousLifeChoreographer.LifeAction.TRACK_AND_GREET_FACE,
                "Visible face must trigger TRACK_AND_GREET_FACE");

        in.faceVisible = false;
        in.kickableItemVisible = true;
        in.kickObjectsEnabled = true;
        in.timeSinceLastExamineMs = 20_000L;
        check(AutonomousLifeChoreographer.LifeDecisionEngine.choose(in)
                == AutonomousLifeChoreographer.LifeAction.EXAMINE_THEN_KICK_ITEM,
                "Floor item should trigger EXAMINE_THEN_KICK_ITEM first");

        in.kickableItemVisible = false;
        in.walkBurstMs = 16_000L;
        in.timeSinceLastSitMs = 50_000L;
        in.energy = 0.40f;
        check(AutonomousLifeChoreographer.LifeDecisionEngine.choose(in)
                == AutonomousLifeChoreographer.LifeAction.SIT_DOWN_TO_REST,
                "Low energy after walk burst must trigger SIT_DOWN_TO_REST");

        in.isSeated = true;
        in.seatedDurationMs = 4_000L;
        in.knownPersonVisible = false;
        check(AutonomousLifeChoreographer.LifeDecisionEngine.choose(in)
                == AutonomousLifeChoreographer.LifeAction.SEATED_STAY_ALIVE,
                "Freshly seated robot should stay alive seated");

        in.seatedDurationMs = 6_000L;
        in.knownPersonVisible = true;
        check(AutonomousLifeChoreographer.LifeDecisionEngine.choose(in)
                == AutonomousLifeChoreographer.LifeAction.STAND_UP_FROM_SIT,
                "Known person spotted while seated should prompt STAND_UP_FROM_SIT");

        // Verify PERFORM_LIVELY_ACT triggers after a walk burst when cooldown elapsed
        AutonomousLifeChoreographer.SensoryInput actIn = new AutonomousLifeChoreographer.SensoryInput();
        actIn.walkBurstMs = 9_500L;
        actIn.timeSinceLastLivelyActMs = 24_000L;
        actIn.timeSinceLastBackupTurnMs = 15_000L;
        actIn.energy = 0.85f;
        actIn.randomPercent = 20;
        check(AutonomousLifeChoreographer.LifeDecisionEngine.choose(actIn)
                == AutonomousLifeChoreographer.LifeAction.PERFORM_LIVELY_ACT,
                "Walk burst + elapsed lively cooldown must trigger PERFORM_LIVELY_ACT");

        // Verify RANDOM_BACKUP_TURN: blocked before 45s, blocked when wallBlocked=true, fires naturally >= 45s when open!
        AutonomousLifeChoreographer.SensoryInput earlyTurn = new AutonomousLifeChoreographer.SensoryInput();
        earlyTurn.walkBurstMs = 6_000L;
        earlyTurn.timeSinceLastBackupTurnMs = 30_000L;
        earlyTurn.wallBlocked = false;
        earlyTurn.randomPercent = 5;
        check(AutonomousLifeChoreographer.LifeDecisionEngine.choose(earlyTurn)
                != AutonomousLifeChoreographer.LifeAction.RANDOM_BACKUP_TURN,
                "RANDOM_BACKUP_TURN must NOT trigger before 45s minimum cooldown");

        AutonomousLifeChoreographer.SensoryInput wallTurn = new AutonomousLifeChoreographer.SensoryInput();
        wallTurn.walkBurstMs = 6_000L;
        wallTurn.timeSinceLastBackupTurnMs = 60_000L;
        wallTurn.wallBlocked = true;
        wallTurn.randomPercent = 5;
        check(AutonomousLifeChoreographer.LifeDecisionEngine.choose(wallTurn)
                == AutonomousLifeChoreographer.LifeAction.AVOID_WALL,
                "When wallBlocked is true, must choose AVOID_WALL instead of RANDOM_BACKUP_TURN");

        AutonomousLifeChoreographer.SensoryInput openTurn = new AutonomousLifeChoreographer.SensoryInput();
        openTurn.walkBurstMs = 6_000L;
        openTurn.timeSinceLastBackupTurnMs = 46_000L;
        openTurn.wallBlocked = false;
        openTurn.randomPercent = 25;
        check(AutonomousLifeChoreographer.LifeDecisionEngine.choose(openTurn)
                == AutonomousLifeChoreographer.LifeAction.RANDOM_BACKUP_TURN,
                "After >=45s in open space with no wall, RANDOM_BACKUP_TURN must trigger naturally");

        // 4) 3D-URDF-verify ALL 20 ~15s AutonomousLifeRepertoire behaviors + sound synthesis + ShuffleBag!
        AutonomousLifeRepertoire.LivelyAct[] acts = AutonomousLifeRepertoire.allActs();
        check(acts.length == 20, "AutonomousLifeRepertoire must contain exactly 20 lively acts, got " + acts.length);
        int soundActsCount = 0;
        int silentActsCount = 0;
        for (AutonomousLifeRepertoire.LivelyAct act : acts) {
            check(act.ledColor >= ApiValidator.LED_COLOR_MIN && act.ledColor <= ApiValidator.LED_COLOR_MAX,
                    act.name() + " invalid LED color: " + act.ledColor);
            check(act.ledBrightness >= ApiValidator.LED_BRIGHTNESS_MIN && act.ledBrightness <= ApiValidator.LED_BRIGHTNESS_MAX,
                    act.name() + " invalid LED brightness: " + act.ledBrightness);
            check(act.thoughtText != null && !act.thoughtText.isEmpty(), act.name() + " thoughtText missing");
            AutonomousLifeChoreographer.Stage[] actStages = AutonomousLifeRepertoire.buildStages(act);
            int totalMs = AutonomousLifeRepertoire.totalDurationMs(actStages);
            check(totalMs >= 13_500 && totalMs <= 17_000,
                    act.name() + " duration must be ~15s (13500..17000ms), got " + totalMs + "ms");
            double maxTorso = (act == AutonomousLifeRepertoire.LivelyAct.DRAMATIC_BOW
                    || act == AutonomousLifeRepertoire.LivelyAct.CURIOUS_EAVESDROP
                    || act == AutonomousLifeRepertoire.LivelyAct.KARATE_KATA
                    || act == AutonomousLifeRepertoire.LivelyAct.BALLET_GRACE
                    || act == AutonomousLifeRepertoire.LivelyAct.DEEP_BREATH_ZEN
                    || act == AutonomousLifeRepertoire.LivelyAct.ROYAL_SALUTE) ? 16.0 : 12.0;
            verifyLifeSequence("Act:" + act.name() + "(" + totalMs + "ms)", boot, actStages, true, maxTorso, 14);

            // Verify synthesized sound ONLY for acts where sound is presumed, and null for silent acts!
            byte[] pcm = AutonomousActSoundSynth.synthesize(act, totalMs);
            if (act.hasSound()) {
                soundActsCount++;
                check(pcm != null && pcm.length >= 2 * AutonomousActSoundSynth.SAMPLE_RATE_HZ * 10,
                        act.name() + " expected ~15s PCM audio, got " + (pcm == null ? "null" : pcm.length));
                double sumSq = 0.0;
                int samples = pcm.length / 2;
                for (int si = 0; si < samples; si++) {
                    int lo = pcm[si * 2] & 0xFF;
                    int hi = pcm[si * 2 + 1];
                    short sample = (short) ((hi << 8) | lo);
                    sumSq += (double) sample * sample;
                }
                double rms = Math.sqrt(sumSq / samples);
                check(rms >= 800.0, act.name() + " synthesized audio too quiet (RMS=" + rms + ")");
            } else {
                silentActsCount++;
                check(pcm == null, act.name() + " is a silent act and must return null PCM");
            }
        }
        check(soundActsCount == 14 && silentActsCount == 6,
                "Expected 14 sound acts and 6 silent acts, got sound=" + soundActsCount + ", silent=" + silentActsCount);
        check(AutonomousLifeRepertoire.LivelyAct.AIR_DRUMMER.hasSound()
                && AutonomousLifeRepertoire.LivelyAct.AIR_GUITAR_RIFF.hasSound()
                && !AutonomousLifeRepertoire.LivelyAct.CURIOUS_EAVESDROP.hasSound()
                && !AutonomousLifeRepertoire.LivelyAct.CHECK_MY_HANDS.hasSound(),
                "Drums & guitar must have sound; eavesdrop & check hands must be silent");
        AutonomousLifeRepertoire.ShuffleBag bag = new AutonomousLifeRepertoire.ShuffleBag(new Random(1337L));
        Set<AutonomousLifeRepertoire.LivelyAct> firstDeck = new HashSet<AutonomousLifeRepertoire.LivelyAct>();
        AutonomousLifeRepertoire.LivelyAct prevAct = null;
        for (int k = 0; k < 60; k++) {
            AutonomousLifeRepertoire.LivelyAct cur = bag.next();
            check(cur != prevAct, "ShuffleBag must never repeat the same act back-to-back at draw " + k);
            if (k < 20) firstDeck.add(cur);
            prevAct = cur;
        }
        check(firstDeck.size() == 20, "ShuffleBag must cover all 20 distinct acts in the first 20 draws, got " + firstDeck.size());
        // 5) Verify 90-second Safe Ground-Look Floor Foot Sweep (URDF flat soles, torso <= 20 deg,
        //    camera aimed straight down at floor, wide L/R sweep around feet, guaranteed safe rise!)
        AutonomousLifeChoreographer.Stage[] floorSweep = AutonomousLifeChoreographer.buildFloorFootSweepStages();
        verifyLifeSequence("FloorFootSweep", boot, floorSweep, true, 20.0, 12);
        int minSweepPan = 999, maxSweepPan = -999, maxSweepTilt = 0;
        for (AutonomousLifeChoreographer.Stage st : floorSweep) {
            if (st.pose[18] < minSweepPan) minSweepPan = st.pose[18];
            if (st.pose[18] > maxSweepPan) maxSweepPan = st.pose[18];
            if (st.pose[19] > maxSweepTilt) maxSweepTilt = st.pose[19];
        }
        check(maxSweepTilt >= 152, "FloorFootSweep must tilt head steeply downward (>=152), got " + maxSweepTilt);
        check(maxSweepPan - minSweepPan >= 48, "FloorFootSweep must sweep left-to-right across both feet (>=48 deg), got " + (maxSweepPan - minSweepPan));

        // Verify 90s floor sweep scheduling in LifeDecisionEngine
        AutonomousLifeChoreographer.SensoryInput sweepEarly = new AutonomousLifeChoreographer.SensoryInput();
        sweepEarly.walkBurstMs = 4_000L;
        sweepEarly.timeSinceLastFloorSweepMs = 60_000L;
        sweepEarly.energy = 0.85f;
        check(AutonomousLifeChoreographer.LifeDecisionEngine.choose(sweepEarly)
                != AutonomousLifeChoreographer.LifeAction.FLOOR_SWEEP_FEET,
                "FLOOR_SWEEP_FEET must NOT trigger before 90s cooldown");

        AutonomousLifeChoreographer.SensoryInput sweepDue = new AutonomousLifeChoreographer.SensoryInput();
        sweepDue.walkBurstMs = 4_000L;
        sweepDue.timeSinceLastFloorSweepMs = 91_000L;
        sweepDue.energy = 0.85f;
        check(AutonomousLifeChoreographer.LifeDecisionEngine.choose(sweepDue)
                == AutonomousLifeChoreographer.LifeAction.FLOOR_SWEEP_FEET,
                "FLOOR_SWEEP_FEET must trigger every ~90s during roaming");

        System.out.println("  [OK] AutonomousLifeRepertoire: all 20 lively acts URDF-verified + non-repeating ShuffleBag");
        System.out.println("  [OK] FloorFootSweep (90s schedule + URDF safe ground bend, tilt=" + maxSweepTilt + ", panSpan=" + (maxSweepPan - minSweepPan) + "deg)");
        System.out.println("  [OK] LifeDecisionEngine priority transitions (face, examine->kick, 90s floor sweep, sit->rest->stand, lively acts)");
    }

    private static void testDeepThinkingEngine() {
        int[] boot = ImprovedGaitWalker.BOOT_POSE;
        // 1) 3D-URDF-verify ALL 5 expressive ThinkingPostures at multiple head angles
        int[] samplePans = { 86, 120, 154 };
        for (DeepThinkingEngine.ThinkingPosture posture : DeepThinkingEngine.ThinkingPosture.values()) {
            for (int pan : samplePans) {
                AutonomousLifeChoreographer.Stage[] stages = DeepThinkingEngine.buildPostureStages(posture, pan, 118);
                verifyLifeSequence("Think:" + posture.id + "@" + pan, boot, stages, true, 12.0, 14);
            }
        }

        // 2) Verify 7-sector curiosity radar, 6-stage cognitive progression, forced sparks & JSON telemetry
        DeepThinkingEngine engine = new DeepThinkingEngine(99L);
        Set<DeepThinkingEngine.CognitiveStage> seenStages = new HashSet<DeepThinkingEngine.CognitiveStage>();
        long now = 50_000L;
        for (int step = 0; step < 7; step++) {
            now += 1_800L;
            int idx = engine.pickNextSector(now);
            int sonar = (step == 2) ? 34 : (90 + step * 14);
            java.util.List<String> objs = (step == 1)
                    ? Arrays.asList("coffee mug")
                    : java.util.Collections.<String>emptyList();
            DeepThinkingEngine.ThoughtDecision d = engine.stepCognition(
                    idx, now, sonar, false, "", (step == 2), (step == 4),
                    objs, Arrays.asList("desk", "chair"), null);
            seenStages.add(d.stage);
            check(d.postureStages != null && d.postureStages.length >= 2, "Thinking step must emit posture stages");
            check(d.thoughtText != null && d.thoughtText.length() > 12, "Thinking step must synthesize meaningful thought");
            check(d.ledColor >= ApiValidator.LED_COLOR_MIN && d.ledColor <= ApiValidator.LED_COLOR_MAX,
                    "Thinking LED color out of range: " + d.ledColor);
        }
        check(seenStages.size() == 6, "7 thinking cycles must traverse all 6 cognitive stages, got " + seenStages.size());
        check(engine.getMapCoveragePct() == 100, "7 curiosity-driven scans must achieve 100% radar coverage, got " + engine.getMapCoveragePct());

        // Forced sparks: eureka, ponder, scan
        DeepThinkingEngine.ThoughtDecision eureka = engine.stepCognition(
                3, now + 2000L, 125, false, "", false, false,
                java.util.Collections.<String>emptyList(), Arrays.asList("lamp"), "eureka");
        check(eureka.stage == DeepThinkingEngine.CognitiveStage.EUREKA
                && eureka.posture == DeepThinkingEngine.ThinkingPosture.EUREKA_SPARK,
                "Forced eureka spark must produce EUREKA + EUREKA_SPARK");

        DeepThinkingEngine.ThoughtDecision ponder = engine.stepCognition(
                1, now + 3500L, 80, false, "", false, false,
                java.util.Collections.<String>emptyList(), Arrays.asList("lamp"), "ponder");
        check(ponder.posture == DeepThinkingEngine.ThinkingPosture.CHIN_PONDER,
                "Forced ponder spark must produce CHIN_PONDER");

        String json = engine.toJsonString();
        check(json.contains("\"sectors\":[") && json.contains("\"mapCoverage\":100")
                && json.contains("\"stage\":\"") && json.contains("\"postureLabel\":\""),
                "DeepThinkingEngine.toJsonString() missing expected fields: " + json);

        System.out.println("  [OK] DeepThinkingEngine: all 5 postures URDF-verified, 6-stage pipeline, 100% 7-sector radar, sparks & JSON");
    }

    private static void testPrecisionTurnPlanner() {
        // Verify named precision turn resolution (2 turns per side: small + medium)
        String[] ids = {
                PrecisionTurnPlanner.ACTION_TURN_LEFT_SMALL,
                PrecisionTurnPlanner.ACTION_TURN_LEFT_MEDIUM,
                PrecisionTurnPlanner.ACTION_TURN_RIGHT_SMALL,
                PrecisionTurnPlanner.ACTION_TURN_RIGHT_MEDIUM
        };
        for (String id : ids) {
            PrecisionTurnPlanner.NamedTurnSpec spec = PrecisionTurnPlanner.matchNamedTurn(id);
            check(spec != null && id.equals(spec.canonicalId), "Must resolve precision turn id: " + id);
        }
        check(PrecisionTurnPlanner.matchNamedTurn("random_other") == null, "Unknown action must return null");

        for (boolean turnLeft : new boolean[]{true, false}) {
            PrecisionTurnPlanner.TurnStage[] smallSeq = PrecisionTurnPlanner.buildTurnSequence(
                    turnLeft, PrecisionTurnPlanner.TurnSize.SMALL, 120, 155);
            PrecisionTurnPlanner.TurnStage[] medSeq = PrecisionTurnPlanner.buildTurnSequence(
                    turnLeft, PrecisionTurnPlanner.TurnSize.MEDIUM, 120, 155);
            check(medSeq.length > smallSeq.length,
                    "Medium precision turn must chain more cycles than Small turn");
            check(PrecisionTurnPlanner.totalDurationMs(medSeq) > PrecisionTurnPlanner.totalDurationMs(smallSeq),
                    "Medium precision turn duration must exceed Small turn duration");

            for (PrecisionTurnPlanner.TurnSize sz : PrecisionTurnPlanner.TurnSize.values()) {
                PrecisionTurnPlanner.TurnStage[] seq = (sz == PrecisionTurnPlanner.TurnSize.SMALL) ? smallSeq : medSeq;
                double minClearMm = 999.0;
                double minComX = 999.0, maxComX = -999.0, maxAbsComY = 0.0;
                double maxLegVel = 0.0, maxArmVel = 0.0;

                for (int i = 0; i < seq.length; i++) {
                    PrecisionTurnPlanner.TurnStage st = seq[i];
                    check(st.pose.length == 20, "Turn pose must be 20 axes");
                    check(st.pose[19] == 155, "Turn stage " + st.name + " must preserve head tilt=155");
                    for (int a = 0; a < 20; a++) {
                        check(st.pose[a] >= ApiValidator.servoCalMin(a + 1)
                                && st.pose[a] <= ApiValidator.servoCalMax(a + 1),
                                "Turn " + sz.id + " stage " + st.name + " axis #" + (a + 1) + " OOB: " + st.pose[a]);
                    }
                    if (st.singleSupport) {
                        int stOff = st.stanceRight ? 6 : 11;
                        int swOff = st.stanceRight ? 11 : 6;
                        int[] stQ = Arrays.copyOfRange(st.pose, stOff, stOff + 5);
                        int[] swQ = Arrays.copyOfRange(st.pose, swOff, swOff + 5);
                        double[] com = ImprovedGaitWalker.soleComInGround(stQ, st.stanceRight, 0.0, 0.0);
                        double[] sw = ForwardKickPlanner.kickSoleInStanceWorld(stQ, st.stanceRight, swQ, !st.stanceRight);
                        minComX = Math.min(minComX, com[0] * 1000.0);
                        maxComX = Math.max(maxComX, com[0] * 1000.0);
                        maxAbsComY = Math.max(maxAbsComY, Math.abs(com[1]) * 1000.0);
                        minClearMm = Math.min(minClearMm, sw[2] * 1000.0);
                    }
                    if (i > 0) {
                        PrecisionTurnPlanner.TurnStage prev = seq[i - 1];
                        double dt = Math.max(0.05, st.moveMs / 1000.0);
                        for (int a = 0; a < 6; a++) {
                            maxArmVel = Math.max(maxArmVel, Math.abs(st.pose[a] - prev.pose[a]) / dt);
                        }
                        for (int a = 6; a < 16; a++) {
                            maxLegVel = Math.max(maxLegVel, Math.abs(st.pose[a] - prev.pose[a]) / dt);
                        }
                        // 10x sub-frame check during single support transitions
                        if (prev.singleSupport && st.singleSupport && prev.stanceRight == st.stanceRight) {
                            for (int sub = 1; sub < 10; sub++) {
                                double alpha = sub / 10.0;
                                int[] interp = new int[20];
                                for (int a = 0; a < 20; a++) {
                                    interp[a] = (int) Math.round(prev.pose[a] + (st.pose[a] - prev.pose[a]) * alpha);
                                }
                                int stOff = st.stanceRight ? 6 : 11;
                                int swOff = st.stanceRight ? 11 : 6;
                                int[] stQ = Arrays.copyOfRange(interp, stOff, stOff + 5);
                                int[] swQ = Arrays.copyOfRange(interp, swOff, swOff + 5);
                                double[] com = ImprovedGaitWalker.soleComInGround(stQ, st.stanceRight, 0.0, 0.0);
                                double[] sw = ForwardKickPlanner.kickSoleInStanceWorld(stQ, st.stanceRight, swQ, !st.stanceRight);
                                minComX = Math.min(minComX, com[0] * 1000.0);
                                maxComX = Math.max(maxComX, com[0] * 1000.0);
                                maxAbsComY = Math.max(maxAbsComY, Math.abs(com[1]) * 1000.0);
                                minClearMm = Math.min(minClearMm, sw[2] * 1000.0);
                            }
                        }
                    }
                }
                check(minClearMm >= 6.0, "Turn " + (turnLeft ? "L_" : "R_") + sz.id + " swing clearance too low: " + minClearMm);
                check(minComX >= 5.0 && maxComX <= 50.0, "Turn COM_x out of safe sole band: " + minComX + ".." + maxComX);
                check(maxAbsComY <= 12.0, "Turn |COM_y| too high: " + maxAbsComY);
                check(maxLegVel <= 220.0, "Turn leg velocity too high: " + maxLegVel);
                check(maxArmVel <= 360.0, "Turn arm whip velocity too high: " + maxArmVel);

                UbxFile ubx = PrecisionTurnPlanner.toUbxFile(turnLeft, sz, 120, 155);
                check(ubx.tracks.size() == 1 && ubx.tracks.get(0).frames.size() == seq.length,
                        "toUbxFile must emit exact stage frames for UbxPlayer");
                System.out.printf("  [OK] PrecisionTurn %s_%s (%d stages, %dms): clear>=+%.1fmm, COMx=+%.1f..+%.1fmm, |COMy|<=%.1fmm, legVel<=%.0fdeg/s%n",
                        turnLeft ? "LEFT" : "RIGHT", sz.id.toUpperCase(), seq.length,
                        PrecisionTurnPlanner.totalDurationMs(seq), minClearMm, minComX, maxComX, maxAbsComY, maxLegVel);
            }
        }
    }

    private static void testSoccerBallLogic() {
        final int w = 160, h = 120;
        final int bg = 0xFFD8D5CE; // neutral indoor light-gray floor
        int[][] samples = {
                { 0xFFE52525, 0 }, // RED
                { 0xFFF2D01B, 1 }, // YELLOW
                { 0xFF2266EE, 2 }, // BLUE
                { 0xFF28B848, 3 }, // GREEN
                { 0xFFEC5AA4, 4 }, // PINK
                { 0xFFF27816, 5 }, // ORANGE
                { 0xFF141517, 6 }, // BLACK
        };
        SoccerBallLogic.BallColor[] colors = SoccerBallLogic.BallColor.values();
        check(colors.length == 7, "Must support all 7 ball colors (red, yellow, blue, green, pink, orange, black)");

        boolean[] mask = new boolean[w * h];
        ColorTrackLogic.Scratch scratch = new ColorTrackLogic.Scratch();

        // 1) All 7 colors accurately detected at target coordinates and distinguished from other colors
        for (int ci = 0; ci < colors.length; ci++) {
            SoccerBallLogic.BallColor col = colors[ci];
            check(SoccerBallLogic.BallColor.parse(col.id) == col, "BallColor.parse must resolve " + col.id);
            int[] px = new int[w * h];
            Arrays.fill(px, bg);
            int cx = 104, cy = 82, rad = 14;
            int ballRgb = samples[ci][0];
            for (int y = 0; y < h; y++) {
                for (int x = 0; x < w; x++) {
                    int dx = x - cx, dy = y - cy;
                    if (dx * dx + dy * dy <= rad * rad) {
                        px[y * w + x] = ballRgb;
                    }
                }
            }
            SoccerBallLogic.BallDetection det = SoccerBallLogic.detectBall(
                    px, w, h, col, -1f, -1f, false, mask, scratch);
            check(det.found, "Must detect " + col.id + " ball");
            check(Math.abs(det.fx - (cx / (float) w)) < 0.03f,
                    col.id + " fx mismatch: " + det.fx);
            check(Math.abs(det.fy - (cy / (float) h)) < 0.03f,
                    col.id + " fy mismatch: " + det.fy);

            SoccerBallLogic.BallColor other = colors[(ci + 3) % colors.length];
            SoccerBallLogic.BallDetection wrong = SoccerBallLogic.detectBall(
                    px, w, h, other, -1f, -1f, false, mask, scratch);
            check(!wrong.found, col.id + " ball must not falsely trigger " + other.id);
        }

        // 1b) Neon/hot pink ball matching user's real photo (H~340 deg, S~0.86, V~1.0) MUST be detected!
        {
            int[] neonPx = new int[w * h];
            Arrays.fill(neonPx, 0xFF665D51);
            for (int y = 0; y < h; y++) {
                for (int x = 0; x < w; x++) {
                    int dx = x - 80, dy = y - 62;
                    if (dx * dx + dy * dy <= 10 * 10) neonPx[y * w + x] = 0xFFFF246E;
                }
            }
            SoccerBallLogic.BallDetection neonDet = SoccerBallLogic.detectBall(
                    neonPx, w, h, SoccerBallLogic.BallColor.PINK, -1f, -1f, false, mask, scratch);
            check(neonDet.found && neonDet.pixels >= 250,
                    "Must reliably detect bright neon-pink ball (H~340 deg), got found=" + neonDet.found + " px=" + neonDet.pixels);
            check(neonDet.x0 > 0.40f && neonDet.x1 < 0.60f && neonDet.y0 > 0.40f && neonDet.y1 < 0.65f,
                    "Must return tight exact normalized bbox (x0,y0,x1,y1) around ball!");
        }

        // 1c) Circular ball vs larger irregular pink background clutter -> MUST lock onto the circular ball!
        {
            int[] clutterPx = new int[w * h];
            Arrays.fill(clutterPx, 0xFF665D51);
            for (int y = 12; y < 78; y++) {
                for (int x = 8; x < 18; x++) clutterPx[y * w + x] = 0xFFEC5AA4;
            }
            for (int y = 68; y < 78; y++) {
                for (int x = 8; x < 54; x++) clutterPx[y * w + x] = 0xFFEC5AA4;
            }
            for (int y = 0; y < h; y++) {
                for (int x = 0; x < w; x++) {
                    int dx = x - 114, dy = y - 72;
                    if (dx * dx + dy * dy <= 11 * 11) clutterPx[y * w + x] = 0xFFFF246E;
                }
            }
            SoccerBallLogic.BallDetection clDet = SoccerBallLogic.detectBall(
                    clutterPx, w, h, SoccerBallLogic.BallColor.PINK, -1f, -1f, false, mask, scratch);
            check(clDet.found && Math.abs(clDet.fx - (114f / w)) < 0.04f && Math.abs(clDet.fy - (72f / h)) < 0.04f,
                    "Tracker must prefer circular ball over larger irregular background patch, got fx=" + clDet.fx + " fy=" + clDet.fy);
        }

        // 2) Reject giant wall/floor blob (>55% area) and thin horizontal line artifact
        int[] giantBlue = new int[w * h];
        Arrays.fill(giantBlue, 0xFF2266EE);
        check(!SoccerBallLogic.detectBall(giantBlue, w, h, SoccerBallLogic.BallColor.BLUE,
                -1f, -1f, false, mask, scratch).found, "Giant full-frame wall must be rejected");

        int[] thinStripe = new int[w * h];
        Arrays.fill(thinStripe, bg);
        for (int y = 40; y < 44; y++) {
            for (int x = 10; x < 140; x++) thinStripe[y * w + x] = 0xFFE52525;
        }
        check(!SoccerBallLogic.detectBall(thinStripe, w, h, SoccerBallLogic.BallColor.RED,
                -1f, -1f, false, mask, scratch).found, "Thin non-ball stripe must be rejected");

        // 3) Upright state machine: precision SMALL/MEDIUM/FULL steer + strict WALK-FIRST across top/mid/upper-bottom!
        check(SoccerBallLogic.decideAction(SoccerBallLogic.BallDetection.none(), 90, true, true)
                == SoccerBallLogic.SoccerAction.SEARCH_TURN_LEFT, "Unseen ball + lastSeenLeft -> SEARCH_TURN_LEFT");
        check(SoccerBallLogic.decideAction(SoccerBallLogic.BallDetection.none(), 90, false, true)
                == SoccerBallLogic.SoccerAction.SEARCH_TURN_RIGHT, "Unseen ball + !lastSeenLeft -> SEARCH_TURN_RIGHT");

        SoccerBallLogic.BallDetection slightLeft = new SoccerBallLogic.BallDetection(true, 0.31f, 0.42f, 0.12f, 0.12f, 0.48f, 0.014f, 260);
        check(SoccerBallLogic.decideAction(slightLeft, 95, false, true)
                == SoccerBallLogic.SoccerAction.STEER_LEFT_SMALL, "Slightly left ball -> STEER_LEFT_SMALL");

        SoccerBallLogic.BallDetection medLeft = new SoccerBallLogic.BallDetection(true, 0.19f, 0.42f, 0.12f, 0.12f, 0.48f, 0.014f, 260);
        check(SoccerBallLogic.decideAction(medLeft, 95, false, true)
                == SoccerBallLogic.SoccerAction.STEER_LEFT_MEDIUM, "Moderately left ball -> STEER_LEFT_MEDIUM");

        SoccerBallLogic.BallDetection farRight = new SoccerBallLogic.BallDetection(true, 0.88f, 0.42f, 0.12f, 0.12f, 0.48f, 0.014f, 260);
        check(SoccerBallLogic.decideAction(farRight, 95, true, true)
                == SoccerBallLogic.SoccerAction.STEER_RIGHT, "Far right edge ball -> STEER_RIGHT");

        SoccerBallLogic.BallDetection topAhead = new SoccerBallLogic.BallDetection(true, 0.50f, 0.20f, 0.10f, 0.10f, 0.25f, 0.010f, 190);
        check(SoccerBallLogic.decideAction(topAhead, 95, true, true)
                == SoccerBallLogic.SoccerAction.CHASE_FORWARD, "Ball in TOP of screen MUST CHASE_FORWARD");

        SoccerBallLogic.BallDetection midAhead = new SoccerBallLogic.BallDetection(true, 0.50f, 0.50f, 0.14f, 0.14f, 0.57f, 0.025f, 480);
        check(SoccerBallLogic.decideAction(midAhead, 45, true, true)
                == SoccerBallLogic.SoccerAction.CHASE_FORWARD, "Ball in MIDDLE of screen MUST CHASE_FORWARD");

        SoccerBallLogic.BallDetection upperBottom = new SoccerBallLogic.BallDetection(true, 0.50f, 0.78f, 0.18f, 0.20f, 0.88f, 0.055f, 1050);
        check(SoccerBallLogic.decideAction(upperBottom, 20, true, true)
                == SoccerBallLogic.SoccerAction.CHASE_FORWARD,
                "Ball in UPPER-BOTTOM (fy=0.78, bottomY=0.88, noisy sonar=20) MUST STILL CHASE_FORWARD!");

        check(SoccerBallLogic.SOCCER_LOOK_DOWN_TILT == 155,
                "Soccer must lock head tilt ALL THE WAY DOWN (155 deg), got " + SoccerBallLogic.SOCCER_LOOK_DOWN_TILT);
        check(SoccerBallLogic.MAX_KICK_GAP_CM <= 2.1f,
                "MAX_KICK_GAP_CM must be <= 2.0 cm for 2-inch real kick reach, got " + SoccerBallLogic.MAX_KICK_GAP_CM);

        // Verify exact 6x Fast / 2x Slow (12x) centimeter walk duration scaling (18 cm -> ~12s Fast, ~24s Slow!)
        long fast18 = SoccerBallLogic.computeCloseInWalkMs(18.0f, true);
        long slow18 = SoccerBallLogic.computeCloseInWalkMs(18.0f, false);
        check(fast18 >= 11500L && fast18 <= 12600L,
                "18 cm Fast walk duration must be ~12.0s (6x old ~2s), got " + fast18);
        check(slow18 >= 23000L && slow18 <= 25200L,
                "18 cm Slow walk duration must be ~24.0s (2x Fast), got " + slow18);

        SoccerBallLogic.BallDetection closeApproach = new SoccerBallLogic.BallDetection(true, 0.48f, 0.85f, 0.20f, 0.22f, 0.96f, 0.09f, 1720);
        check(SoccerBallLogic.decideAction(closeApproach, 14, true, false)
                == SoccerBallLogic.SoccerAction.BEND_CHECK_FEET,
                "Upright ball at very bottom edge MUST bend down deeply to verify white feet distance!");

        // 4) White rounded-rectangle feet detector + strict <= 2.0 cm kick-range gating (2-inch real kick reach!)
        boolean[] feetMask = new boolean[w * h];
        int[][] floorPresets = {
                { 0xFF665D51, 0xFFB5A996 }, // Photo 1 beige tile floor + warm white feet
                { 0xFFB08454, 0xFFDFD5C5 }, // Photo 2 cardboard floor + warm white feet
        };
        for (int fi = 0; fi < floorPresets.length; fi++) {
            int floorRgb = floorPresets[fi][0];
            int footRgb = floorPresets[fi][1];

            // Scenario A: Pink ball 15 cm ahead of white toes -> MUST NOT KICK, MUST CHASE_FORWARD (~10s Fast / ~20s Slow)!
            int[] frame15cm = new int[w * h];
            Arrays.fill(frame15cm, floorRgb);
            for (int y = 92; y < h; y++) {
                for (int x = 36; x < 62; x++) frame15cm[y * w + x] = footRgb;
                for (int x = 98; x < 124; x++) frame15cm[y * w + x] = footRgb;
            }
            for (int y = 0; y < h; y++) {
                for (int x = 0; x < w; x++) {
                    int dx = x - 80, dy = y - 19;
                    if (dx * dx + dy * dy <= 8 * 8) frame15cm[y * w + x] = 0xFFFF246E;
                }
            }
            SoccerBallLogic.BallDetection det15 = SoccerBallLogic.detectBall(
                    frame15cm, w, h, SoccerBallLogic.BallColor.PINK, -1f, -1f, false, mask, scratch);
            SoccerBallLogic.FeetDetection feet15 = SoccerBallLogic.detectWhiteFeet(
                    frame15cm, w, h, mask, feetMask, scratch);
            check(det15.found, "Floor " + fi + " must detect pink ball at 15 cm");
            check(feet15.foundLeft && feet15.foundRight,
                    "Floor " + fi + " must detect BOTH white rounded-rectangle feet!");
            check(feet15.leftX1 > feet15.leftX0 && feet15.leftY1 > feet15.leftY0
                    && feet15.rightX1 > feet15.rightX0 && feet15.rightY1 > feet15.rightY0,
                    "Floor " + fi + " must populate exact normalized white-foot bounding boxes!");

            SoccerBallLogic.BentDownDecision dec15 = SoccerBallLogic.decideBentDownAction(
                    det15, feet15, 120, w, h, true);
            check(dec15.action == SoccerBallLogic.SoccerAction.CHASE_FORWARD,
                    "Ball 15 cm from white feet MUST NOT kick! Got " + dec15.action + " gap=" + dec15.gapCm);
            long walkMs15Fast = SoccerBallLogic.computeCloseInWalkMs(dec15.gapCm, true);
            long walkMs15Slow = SoccerBallLogic.computeCloseInWalkMs(dec15.gapCm, false);
            check(walkMs15Fast >= 8000L && walkMs15Fast <= 13500L,
                    "6x Fast walk duration for ~15 cm should be 8..13.5 s, got " + walkMs15Fast);
            check(walkMs15Slow >= walkMs15Fast * 2L - 10L,
                    "Slow walk duration must be ~2x Fast, got slow=" + walkMs15Slow + " fast=" + walkMs15Fast);

            // Scenario A2: Pink ball ~3.5 cm ahead of white toes (OUTSIDE strict 2.0 cm kick zone!) -> MUST WALK CLOSER!
            int[] frame35cm = new int[w * h];
            Arrays.fill(frame35cm, floorRgb);
            for (int y = 92; y < h; y++) {
                for (int x = 36; x < 62; x++) frame35cm[y * w + x] = footRgb;
                for (int x = 98; x < 124; x++) frame35cm[y * w + x] = footRgb;
            }
            // Ball bottom at y=75 (~17 px ~ 3.9 cm ahead of toes at y=92)
            for (int y = 0; y < h; y++) {
                for (int x = 0; x < w; x++) {
                    int dx = x - 80, dy = y - 65;
                    if (dx * dx + dy * dy <= 10 * 10) frame35cm[y * w + x] = 0xFFFF246E;
                }
            }
            SoccerBallLogic.BallDetection det35 = SoccerBallLogic.detectBall(
                    frame35cm, w, h, SoccerBallLogic.BallColor.PINK, -1f, -1f, false, mask, scratch);
            SoccerBallLogic.FeetDetection feet35 = SoccerBallLogic.detectWhiteFeet(
                    frame35cm, w, h, mask, feetMask, scratch);
            SoccerBallLogic.BentDownDecision dec35 = SoccerBallLogic.decideBentDownAction(
                    det35, feet35, 120, w, h, true);
            check(dec35.action == SoccerBallLogic.SoccerAction.CHASE_FORWARD,
                    "Ball ~3.9 cm from white feet MUST walk closer (strict <= 2.0 cm for 2-inch kick)! Got " + dec35.action + " gap=" + dec35.gapCm);

            // Scenario B: Pink ball ~1.2 cm right against LEFT white foot -> MUST KICK_LEFT!
            int[] frame1cmL = new int[w * h];
            Arrays.fill(frame1cmL, floorRgb);
            for (int y = 92; y < h; y++) {
                for (int x = 36; x < 62; x++) frame1cmL[y * w + x] = footRgb;
                for (int x = 98; x < 124; x++) frame1cmL[y * w + x] = footRgb;
            }
            // Ball bottom at y=86 (~6 px ~ 1.3 cm in front of left toes at y=92), x=50 (dead-on left foot!)
            for (int y = 0; y < h; y++) {
                for (int x = 0; x < w; x++) {
                    int dx = x - 50, dy = y - 76;
                    if (dx * dx + dy * dy <= 10 * 10) frame1cmL[y * w + x] = 0xFFFF246E;
                }
            }
            SoccerBallLogic.BallDetection det1L = SoccerBallLogic.detectBall(
                    frame1cmL, w, h, SoccerBallLogic.BallColor.PINK, -1f, -1f, false, mask, scratch);
            SoccerBallLogic.FeetDetection feet1L = SoccerBallLogic.detectWhiteFeet(
                    frame1cmL, w, h, mask, feetMask, scratch);
            SoccerBallLogic.BentDownDecision dec1L = SoccerBallLogic.decideBentDownAction(
                    det1L, feet1L, 120, w, h, false);
            check(dec1L.action == SoccerBallLogic.SoccerAction.KICK_LEFT,
                    "Ball ~1.3 cm directly in front of LEFT white foot MUST KICK_LEFT! Got " + dec1L.action + " gap=" + dec1L.gapCm);
            check(dec1L.usedWhiteFeet && dec1L.gapCm <= SoccerBallLogic.MAX_KICK_GAP_CM,
                    "1.3 cm ball must satisfy gapCm <= MAX_KICK_GAP_CM (2.0), got " + dec1L.gapCm);

            // Scenario C: Pink ball ~1.2 cm right against RIGHT white foot -> MUST KICK_RIGHT!
            int[] frame1cmR = new int[w * h];
            Arrays.fill(frame1cmR, floorRgb);
            for (int y = 92; y < h; y++) {
                for (int x = 36; x < 62; x++) frame1cmR[y * w + x] = footRgb;
                for (int x = 98; x < 124; x++) frame1cmR[y * w + x] = footRgb;
            }
            for (int y = 0; y < h; y++) {
                for (int x = 0; x < w; x++) {
                    int dx = x - 110, dy = y - 76;
                    if (dx * dx + dy * dy <= 10 * 10) frame1cmR[y * w + x] = 0xFFFF246E;
                }
            }
            SoccerBallLogic.BallDetection det1R = SoccerBallLogic.detectBall(
                    frame1cmR, w, h, SoccerBallLogic.BallColor.PINK, -1f, -1f, false, mask, scratch);
            SoccerBallLogic.FeetDetection feet1R = SoccerBallLogic.detectWhiteFeet(
                    frame1cmR, w, h, mask, feetMask, scratch);
            SoccerBallLogic.BentDownDecision dec1R = SoccerBallLogic.decideBentDownAction(
                    det1R, feet1R, 120, w, h, true);
            check(dec1R.action == SoccerBallLogic.SoccerAction.KICK_RIGHT,
                    "Ball ~1.3 cm directly in front of RIGHT white foot MUST KICK_RIGHT! Got " + dec1R.action + " gap=" + dec1R.gapCm);
        }

        // Fallback bent-down checks (when white feet NOT visible: NEVER kick at bottomY=0.76 — MUST walk closer!)
        check(SoccerBallLogic.decideBentDownAction(SoccerBallLogic.BallDetection.none(), 120, true) == null,
                "Bent-down miss must return null");
        SoccerBallLogic.BallDetection bentNoFeetMidBottom = new SoccerBallLogic.BallDetection(true, 0.45f, 0.65f, 0.22f, 0.22f, 0.76f, 0.08f, 1500);
        check(SoccerBallLogic.decideBentDownAction(bentNoFeetMidBottom, 120, false) == SoccerBallLogic.SoccerAction.CHASE_FORWARD,
                "When white feet NOT visible, ball at bottomY=0.76 MUST NOT kick empty air — MUST CHASE_FORWARD!");
        SoccerBallLogic.BallDetection bentJammedLeft = new SoccerBallLogic.BallDetection(true, 0.40f, 0.88f, 0.22f, 0.20f, 0.98f, 0.09f, 1650);
        check(SoccerBallLogic.decideBentDownAction(bentJammedLeft, 120, false) == SoccerBallLogic.SoccerAction.KICK_LEFT,
                "Fallback bent-down ball pressed against bottom row (left) -> KICK_LEFT");
        SoccerBallLogic.BallDetection bentJammedRight = new SoccerBallLogic.BallDetection(true, 0.60f, 0.88f, 0.22f, 0.20f, 0.98f, 0.09f, 1650);
        check(SoccerBallLogic.decideBentDownAction(bentJammedRight, 120, true) == SoccerBallLogic.SoccerAction.KICK_RIGHT,
                "Fallback bent-down ball pressed against bottom row (right) -> KICK_RIGHT");
        SoccerBallLogic.BallDetection bentAhead = new SoccerBallLogic.BallDetection(true, 0.50f, 0.28f, 0.14f, 0.14f, 0.38f, 0.03f, 560);
        check(SoccerBallLogic.decideBentDownAction(bentAhead, 120, true) == SoccerBallLogic.SoccerAction.CHASE_FORWARD,
                "Fallback bent-down ball >15cm ahead -> CHASE_FORWARD");
        SoccerBallLogic.BallDetection bentFarSide = new SoccerBallLogic.BallDetection(true, 0.15f, 0.86f, 0.18f, 0.18f, 0.95f, 0.05f, 950);
        check(SoccerBallLogic.decideBentDownAction(bentFarSide, 100, true) == SoccerBallLogic.SoccerAction.STEER_LEFT,
                "Fallback bent-down ball far left of feet -> STEER_LEFT");

        // Verify deep +48 deg Soccer bend-down poses stay within calibration limits, hold tilt=155, & use deep bend!
        for (int s = 0; s <= 2; s++) {
            int[] bp = AutonomousLifeChoreographer.buildSoccerFootBendPose(s, s == 1 ? 100 : 120);
            check(bp.length == 20 && bp[19] == 155, "Soccer bend pose " + s + " must hold tilt=155");
            for (int a = 0; a < 20; a++) {
                check(bp[a] >= ApiValidator.servoCalMin(a + 1) && bp[a] <= ApiValidator.servoCalMax(a + 1),
                        "Soccer bend pose " + s + " axis #" + (a + 1) + " OOB: " + bp[a]);
            }
            if (s == 1) {
                check(bp[7] == 20 && bp[8] == 190 && bp[9] == 88,
                        "Deep soccer bend stage 1 must use URDF-verified +48 deg right leg (20,190,88)");
                check(bp[12] == 220 && bp[13] == 50 && bp[14] == 152,
                        "Deep soccer bend stage 1 must use URDF-verified +48 deg left leg (220,50,152)");
                check(bp[0] >= 225 && bp[3] <= 15,
                        "Deep soccer bend stage 1 must pull both arms fully back as counterweight!");
            }
        }

        // 5) Isolated Soccer walk mode defaults to Fast Static & honors Slow / Fast / Cycle
        check("fast".equals(SoccerBallLogic.normalizeSoccerWalkMode(null)), "Null soccer walk mode defaults to fast");
        check("fast".equals(SoccerBallLogic.normalizeSoccerWalkMode("unknown")), "Invalid soccer walk mode defaults to fast");
        check(SoccerBallLogic.resolveFastStatic("fast", true, 0.80f, 0.10f), "Fast soccer walk mode always uses fast static");
        check(!SoccerBallLogic.resolveFastStatic("slow", true, 0.30f, 0.01f), "Slow soccer walk mode always uses slow accel");
        check(SoccerBallLogic.resolveFastStatic("cycle", true, 0.35f, 0.015f), "Cycle uses fast static when ball is far");
        check(!SoccerBallLogic.resolveFastStatic("cycle", true, 0.70f, 0.060f), "Cycle switches to slow accel when closing in on ball");

        System.out.println("  [OK] SoccerBallLogic: circular ball lock, deep +48deg bend, <=2.0cm kick reach, 6x/12x walk, precision turns & zero blind kicks");
    }

    private static void testHeadLedPatterns() {
        // 1) Soccer staggered White / Off ("black") checkerboard, slot #5 (WiFi blue LED) untouched!
        HeadLedPatterns.HeadFrame soc = HeadLedPatterns.soccerCheckerboardFrame();
        check(soc.color == HeadLedPatterns.COLOR_WHITE, "Soccer checkerboard color must be White (7), got " + soc.color);
        check(soc.brightness == 9, "Soccer checkerboard brightness must be 9, got " + soc.brightness);
        check(soc.p4 == 5 && soc.p3 == 10,
                "Soccer checkerboard masks must be P4=5 (L#1,#3) & P3=10 (R#2,#4), got P4=" + soc.p4 + " P3=" + soc.p3);
        check((soc.p4 & HeadLedPatterns.LEFT_WIFI_BIT) == 0 && (soc.p3 & HeadLedPatterns.RIGHT_WIFI_BIT) == 0,
                "Soccer checkerboard MUST leave slot #5 WiFi blue LED untouched!");
        int[] leftBits  = { 1, 2, 4, 8 };   // slots #1..#4 on Left strip (P4)
        int[] rightBits = { 16, 8, 4, 2 };  // slots #1..#4 on Right strip (P3, reversed)
        boolean prevLeft = false;
        for (int row = 0; row < 4; row++) {
            boolean lOn = (soc.p4 & leftBits[row]) != 0;
            boolean rOn = (soc.p3 & rightBits[row]) != 0;
            check(lOn != rOn, "Soccer checkerboard row " + (row + 1) + " must alternate ON/OFF across L/R");
            if (row > 0) {
                check(lOn != prevLeft, "Soccer checkerboard row " + (row + 1) + " must alternate vertically!");
            }
            prevLeft = lOn;
        }

        // 2) Thinking Mode orbiting loading spinner + Eureka flash (slot #5 always 0)
        int seenLeft = 0, seenRight = 0;
        Set<Integer> thinkingColors = new HashSet<>();
        for (int step = 0; step < 24; step++) {
            HeadLedPatterns.HeadFrame f = HeadLedPatterns.thinkingLoadingFrame(step, false);
            check((f.p4 & HeadLedPatterns.LEFT_WIFI_BIT) == 0 && (f.p3 & HeadLedPatterns.RIGHT_WIFI_BIT) == 0,
                    "Thinking frame " + step + " must NOT touch slot #5 WiFi LED");
            check((f.p4 | f.p3) != 0, "Thinking frame " + step + " must light LEDs");
            seenLeft |= f.p4;
            seenRight |= f.p3;
            thinkingColors.add(f.color);
        }
        check(seenLeft == HeadLedPatterns.LEFT_SAFE_MASK_ALL && seenRight == HeadLedPatterns.RIGHT_SAFE_MASK_ALL,
                "Thinking spinner must orbit all 2x4 controllable LEDs! got L=" + seenLeft + " R=" + seenRight);
        check(thinkingColors.size() == 3, "Thinking spinner should smoothly cycle 3 cool colors, got " + thinkingColors.size());
        HeadLedPatterns.HeadFrame eureka = HeadLedPatterns.thinkingLoadingFrame(0, true);
        check(eureka.p4 == 15 && eureka.p3 == 30, "Eureka flash must light all 2x4 safe LEDs without slot #5");

        // 3) RainbowBeatSync for songs, dances, and musical autonomous acts
        HeadLedPatterns.RainbowBeatSync sync = new HeadLedPatterns.RainbowBeatSync();
        HeadLedPatterns.HeadFrame silent = sync.update(0.0, 0.0, 1000L);
        check(silent.p3 == 0 && silent.p4 == 0, "Silence must produce 0/0 LEDs");
        Set<Integer> seenRainbow = new HashSet<>();
        long now = 1500L;
        for (int k = 0; k < 20; k++) {
            double bass = (k % 2 == 0) ? 140.0 : 22.0;
            double high = (k % 2 == 1) ? 135.0 : 25.0;
            HeadLedPatterns.HeadFrame f = sync.update(bass, high, now);
            check((f.p4 & HeadLedPatterns.LEFT_WIFI_BIT) == 0 && (f.p3 & HeadLedPatterns.RIGHT_WIFI_BIT) == 0,
                    "RainbowBeatSync must NEVER touch slot #5 WiFi LED");
            check(f.p4 > 0 || f.p3 > 0, "Audible beat must light VU bars");
            seenRainbow.add(f.color);
            now += 250L;
        }
        for (int rc : HeadLedPatterns.RAINBOW_COLORS) {
            check(seenRainbow.contains(rc), "RainbowBeatSync must cycle through rainbow color " + rc);
        }
        // Quiet tail returns cleanly to 0/0
        HeadLedPatterns.HeadFrame quietTail = sync.update(0.5, 0.5, now + 300L);
        check(quietTail.p3 == 0 && quietTail.p4 == 0, "Quiet audio must drop VU bars to 0/0");

        // 4) PCM16 bass/treble split analyzer
        int nSamples = 800; // 50 ms at 16 kHz
        byte[] silencePcm = new byte[nSamples * 2];
        double[] eSil = HeadLedPatterns.analyzePcm16BassHigh(silencePcm, 0, silencePcm.length);
        check(eSil[0] == 0.0 && eSil[1] == 0.0, "Silent PCM must yield 0/0 energy");

        byte[] bassPcm = new byte[nSamples * 2];
        byte[] treblePcm = new byte[nSamples * 2];
        for (int i = 0; i < nSamples; i++) {
            double t = i / 16000.0;
            short sb = (short) (Math.sin(2.0 * Math.PI * 100.0 * t) * 24000.0);
            short st = (short) (Math.sin(2.0 * Math.PI * 2600.0 * t) * 24000.0);
            bassPcm[2 * i] = (byte) (sb & 0xFF);
            bassPcm[2 * i + 1] = (byte) ((sb >> 8) & 0xFF);
            treblePcm[2 * i] = (byte) (st & 0xFF);
            treblePcm[2 * i + 1] = (byte) ((st >> 8) & 0xFF);
        }
        double[] eBass = HeadLedPatterns.analyzePcm16BassHigh(bassPcm, 0, bassPcm.length);
        double[] eTreb = HeadLedPatterns.analyzePcm16BassHigh(treblePcm, 0, treblePcm.length);
        check(eBass[0] > eBass[1] * 2.0 && eBass[0] > 40.0,
                "100Hz sine must register strongly as bass: bass=" + eBass[0] + " high=" + eBass[1]);
        check(eTreb[1] > eTreb[0] * 2.0 && eTreb[1] > 40.0,
                "2600Hz sine must register strongly as treble: bass=" + eTreb[0] + " high=" + eTreb[1]);

        // 5) Musical Autonomous Life acts filter (ONLY musical acts get rainbow head lights!)
        check(AutonomousLifeRepertoire.LivelyAct.AIR_GUITAR_RIFF.isMusicalRainbowAct(), "Air Guitar must get rainbow sync");
        check(AutonomousLifeRepertoire.LivelyAct.AIR_DRUMMER.isMusicalRainbowAct(), "Air Drums must get rainbow sync");
        check(AutonomousLifeRepertoire.LivelyAct.HAPPY_GROOVE.isMusicalRainbowAct(), "Funk Groove must get rainbow sync");
        check(AutonomousLifeRepertoire.LivelyAct.ROBOT_POP_LOCK.isMusicalRainbowAct(), "Robot Pop-Lock must get rainbow sync");
        check(AutonomousLifeRepertoire.LivelyAct.CONDUCT_SYMPHONY.isMusicalRainbowAct(), "Conduct Symphony must get rainbow sync");
        check(AutonomousLifeRepertoire.LivelyAct.BALLET_GRACE.isMusicalRainbowAct(), "Ballet Waltz must get rainbow sync");
        check(!AutonomousLifeRepertoire.LivelyAct.TAI_CHI_FLOW.isMusicalRainbowAct(), "Tai Chi must NOT get rainbow sync");
        check(!AutonomousLifeRepertoire.LivelyAct.TELESCOPE_SCOUT.isMusicalRainbowAct(), "Scout must NOT get rainbow sync");
        check(!AutonomousLifeRepertoire.LivelyAct.SHADOW_BOXING.isMusicalRainbowAct(), "Shadow Boxing must NOT get rainbow sync");
        check(!AutonomousLifeRepertoire.LivelyAct.DRAMATIC_BOW.isMusicalRainbowAct(), "Dramatic Bow must NOT get rainbow sync");
        check(!AutonomousLifeRepertoire.LivelyAct.CHECK_MY_HANDS.isMusicalRainbowAct(), "Check Hands must NOT get rainbow sync");
        int musicalCount = 0;
        for (AutonomousLifeRepertoire.LivelyAct a : AutonomousLifeRepertoire.LivelyAct.values()) {
            if (a.isMusicalRainbowAct()) musicalCount++;
        }
        check(musicalCount == 6, "Exactly 6 musical autonomous acts should get rainbow sync, got " + musicalCount);

        System.out.println("  [OK] HeadLedPatterns: Soccer checkerboard (P4=5/P3=10, slot #5 untouched), Thinking spinner, RainbowBeatSync, PCM analyzer & musical act filter");
    }
}
"""

STUBS = {
    "android/util/Log.java": """
package android.util;
public final class Log {
    public static int w(String t, String m) { return 0; }
    public static int i(String t, String m) { return 0; }
    public static int d(String t, String m) { return 0; }
}
""",
    "com/ubtechinc/alpha/hardware/DirectChestController.java": """
package com.ubtechinc.alpha.hardware;
public final class DirectChestController {
    public static boolean isExternalMotionActive() { return false; }
    public static void claimExternalMotion(long holdMs) {}
}
""",
    "com/open/alpha2/IkPose.java": """
package com.open.alpha2;
public final class IkPose {
    public static final int[] BOOT_POSE = {
        120, 205, 120, 120, 35, 120,
        120, 63, 145, 135, 120,
        120, 177, 95, 105, 120,
        120, 120, 120, 120
    };
}
""",
    "com/open/alpha2/WalkFollower.java": """
package com.open.alpha2;
public final class WalkFollower {
    public static final int PAN_MIN = 75;
    public static final int PAN_MAX = 165;
    public static final int PAN_HOME = 120;
    public static final int TILT_MIN = 105;
    public static final int TILT_MAX = 155;
    public static final int TILT_HOME = 120;
}
""",
    "com/open/alpha2/MainActivity.java": """
package com.open.alpha2;
public final class MainActivity {
    public static boolean isBootServoReady() { return true; }
}
""",
    "com/open/alpha2/UbxApi.java": """
package com.open.alpha2;
public final class UbxApi {
    public int[] currentPose20() { return IkPose.BOOT_POSE.clone(); }
    public boolean sendPose20(int[] p, int ms) { return true; }
    public boolean sendIdlePose20(int[] p, int ms) { return true; }
}
""",
    "com/open/alpha2/LedCenter.java": """
package com.open.alpha2;
public final class LedCenter {
    public void setHeadEyeLedLong(int c, int b) {}
}
""",
    "com/open/alpha2/HttpServer.java": """
package com.open.alpha2;
public final class HttpServer {
    public static final class ApiResponse {
        public static ApiResponse ok(String b) { return new ApiResponse(); }
        public static ApiResponse okTrue() { return new ApiResponse(); }
        public static ApiResponse error(String m) { return new ApiResponse(); }
    }
}
""",
}


def main() -> int:
    javac = shutil.which("javac")
    java = shutil.which("java")
    if not javac or not java:
        raise SystemExit("javac/java not found in PATH")

    tmp = pathlib.Path(tempfile.mkdtemp(prefix="living-engine-test-"))
    try:
        stub_dir = tmp / "stubs"
        stub_files = []
        for rel, content in STUBS.items():
            p = stub_dir / rel
            p.parent.mkdir(parents=True, exist_ok=True)
            p.write_text(content, encoding="utf-8")
            stub_files.append(p)

        test_src = tmp / "LivingEngineTest.java"
        test_src.write_text(TEST_JAVA, encoding="utf-8")

        sdk_hw = ROOT / "sdk-module" / "hardware-direct" / "src" / "main" / "java" / "com" / "ubtechinc" / "alpha" / "hardware"
        app_pkg = ROOT / "app" / "src" / "main" / "java" / "com" / "open" / "alpha2"
        real_files = [
            sdk_hw / "MotionLock.java",
            sdk_hw / "ubx" / "WalkSession.java",
            sdk_hw / "ubx" / "GaitProgram.java",
            sdk_hw / "ubx" / "GaitWalker.java",
            sdk_hw / "ubx" / "ImprovedGaitWalker.java",
            sdk_hw / "ubx" / "UbxFile.java",
            app_pkg / "ApiValidator.java",
            app_pkg / "ColorTrackLogic.java",
            app_pkg / "ForwardKickPlanner.java",
            app_pkg / "PrecisionTurnPlanner.java",
            app_pkg / "HeadLedPatterns.java",
            app_pkg / "SoccerBallLogic.java",
            app_pkg / "AutonomousLifeChoreographer.java",
            app_pkg / "AutonomousLifeRepertoire.java",
            app_pkg / "AutonomousActSoundSynth.java",
            app_pkg / "DeepThinkingEngine.java",
            app_pkg / "ConsciousnessEngine.java",
            app_pkg / "LivingIdleController.java",
        ]
        for f in real_files:
            assert f.exists(), f"Missing file: {f}"

        out_dir = tmp / "classes"
        out_dir.mkdir(parents=True, exist_ok=True)
        cmd = [javac, "-encoding", "UTF-8", "-nowarn", "-d", str(out_dir)] + [
            str(f) for f in (stub_files + real_files + [test_src])
        ]
        r = subprocess.run(cmd, capture_output=True, text=True)
        if r.returncode != 0:
            print(r.stdout)
            print(r.stderr, file=sys.stderr)
            return 1

        run = subprocess.run([java, "-cp", str(out_dir), "LivingEngineTest"], capture_output=True, text=True)
        print(run.stdout, end="")
        if run.stderr:
            print(run.stderr, end="", file=sys.stderr)
        return run.returncode
    finally:
        shutil.rmtree(tmp, ignore_errors=True)


if __name__ == "__main__":
    sys.exit(main())
