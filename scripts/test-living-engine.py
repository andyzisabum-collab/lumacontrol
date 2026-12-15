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
import com.open.alpha2.ConsciousnessEngine;
import com.open.alpha2.LivingIdleController;
import com.ubtechinc.alpha.hardware.ubx.GaitWalker;
import com.ubtechinc.alpha.hardware.ubx.ImprovedGaitWalker;
import java.util.Random;

public final class LivingEngineTest {
    private static void check(boolean cond, String msg) {
        if (!cond) throw new AssertionError("FAILED: " + msg);
    }

    public static void main(String[] args) {
        testImprovedGaitWalker();
        testConsciousnessEngine();
        testLivingIdlePoseSynthesizer();
        System.out.println("ALL LIVING ENGINE & BIOMECHANICAL GAIT TESTS PASSED");
    }

    private static void verifyStaticCycle(String label, ImprovedGaitWalker walker, boolean backward,
            int[] lo, int[] hi) {
        int[][] frames = walker.getFastStaticCycle();
        check(frames != null && frames.length == ImprovedGaitWalker.FAST_SAMPLES_PER_CYCLE,
                label + " cycle length must be " + ImprovedGaitWalker.FAST_SAMPLES_PER_CYCLE);
        check(frames.length == 12, label + " must be exact 12-frame 1:1 static cycle");

        double minZR = 999, maxZR = -999, minZL = 999, maxZL = -999;
        double minXR = 999, maxXR = -999, minXL = 999, maxXL = -999;
        double worstComNomX = 999, worstComRearX = 999, worstAbsComY = 0;
        int worstFrameDelta = 0;

        for (int k = 0; k < frames.length; k++) {
            int[] fp = frames[k];
            int[] prev = frames[(k + frames.length - 1) % frames.length];
            check(fp.length == 20, label + " pose length 20");
            for (int i = 0; i < 20; i++) {
                check(fp[i] >= lo[i] && fp[i] <= hi[i],
                        label + " axis " + (i + 1) + " OOB at F" + k + ": " + fp[i]);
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

            // CRITICAL ANTI-BACKWARD-FALL ASSERTION on every single-support frame!
            // Alpha2 foot spans roughly [-25 mm heel, +80 mm toe] x [-28 mm, +28 mm].
            // Check BOTH nominal COM (0, +140 mm) AND worst-case rear-heavy battery COM (-15 mm, +140 mm)!
            double liftDiff = fkR[2] - fkL[2];
            if (Math.abs(liftDiff) > 0.002) {
                boolean stanceRight = (liftDiff < 0.0); // Left lifted -> Right is stance
                double[] stanceJoints = stanceRight ? rJoints : lJoints;
                double[] comNom = ImprovedGaitWalker.soleComInGround(stanceJoints, stanceRight, 0.0, 0.14);
                double[] comRear = ImprovedGaitWalker.soleComInGround(stanceJoints, stanceRight, -0.015, 0.14);
                if (comNom[0] < worstComNomX) worstComNomX = comNom[0];
                if (comRear[0] < worstComRearX) worstComRearX = comRear[0];
                if (Math.abs(comNom[1]) > worstAbsComY) worstAbsComY = Math.abs(comNom[1]);

                check(comNom[0] >= 0.020,
                        label + " F" + k + " BACKWARD TIP RISK! COM_nom_x=" + (comNom[0] * 1000.0) + "mm (< 20mm)");
                check(comRear[0] >= 0.008,
                        label + " F" + k + " REAR-BATTERY TIP RISK! COM_rear_x=" + (comRear[0] * 1000.0) + "mm (< 8mm)");
                check(Math.abs(comNom[1]) <= 0.014,
                        label + " F" + k + " LATERAL TIP RISK! |COM_y|=" + (Math.abs(comNom[1]) * 1000.0) + "mm (> 14mm)");
            }
        }

        // Also check single-support transition poses (firstLiftR, closeLeftLift, closeRightLift)
        int[][] ssTransitions = {
                walker.getFirstLiftRPose(),
                walker.getCloseLeftLiftPose(),
                walker.getCloseRightLiftPose()
        };
        boolean[] ssStanceRight = { false, true, false };
        for (int t = 0; t < ssTransitions.length; t++) {
            int[] tp = ssTransitions[t];
            for (int i = 0; i < 20; i++) {
                check(tp[i] >= lo[i] && tp[i] <= hi[i], label + " transition " + t + " axis " + (i + 1) + " OOB");
            }
            double[] stJ = ssStanceRight[t]
                    ? new double[]{ tp[6], tp[7], tp[8], tp[9], tp[10] }
                    : new double[]{ tp[11], tp[12], tp[13], tp[14], tp[15] };
            double[] comNom = ImprovedGaitWalker.soleComInGround(stJ, ssStanceRight[t], 0.0, 0.14);
            double[] comRear = ImprovedGaitWalker.soleComInGround(stJ, ssStanceRight[t], -0.015, 0.14);
            check(comNom[0] >= 0.020, label + " transition " + t + " COM_nom_x=" + (comNom[0] * 1000.0) + "mm");
            check(comRear[0] >= 0.008, label + " transition " + t + " COM_rear_x=" + (comRear[0] * 1000.0) + "mm");
        }

        // Check seamless wrap F11 -> F00 (no seam jump!)
        int wrapMaxDelta = 0;
        for (int i = 0; i < 20; i++) {
            int d = Math.abs(frames[0][i] - frames[11][i]);
            if (d > wrapMaxDelta) wrapMaxDelta = d;
        }
        check(wrapMaxDelta <= 9, label + " wrap F11->F00 jump too large: " + wrapMaxDelta + " deg");
        check(worstFrameDelta <= 19, label + " per-frame servo delta too large: " + worstFrameDelta + " deg");

        double liftR = maxZR - minZR;
        double liftL = maxZL - minZL;
        double spanR = maxXR - minXR;
        double spanL = maxXL - minXL;
        check(liftR >= 0.015 && liftL >= 0.015,
                label + " lift >= 15mm, got R=" + (liftR * 1000.0) + "mm L=" + (liftL * 1000.0) + "mm");
        check(Math.abs(liftR - liftL) <= 0.002,
                label + " L/R lift symmetry <= 2mm, got R=" + (liftR * 1000.0) + "mm L=" + (liftL * 1000.0) + "mm");
        check(spanR >= 0.026 && spanL >= 0.026,
                label + " stride >= 26mm, got R=" + (spanR * 1000.0) + "mm L=" + (spanL * 1000.0) + "mm");
        check(Math.abs(spanR - spanL) <= 0.0025,
                label + " L/R stride symmetry <= 2.5mm, got R=" + (spanR * 1000.0) + "mm L=" + (spanL * 1000.0) + "mm");

        System.out.println(String.format(
                "  [OK] %s 1:1 static cycle (12f): lift R=%.1fmm L=%.1fmm, stride R=%.1fmm L=%.1fmm, minCOM_nom=+%.1fmm, minCOM_rear=+%.1fmm, max|COM_y|=%.1fmm, wrap=%ddeg",
                label, liftR * 1000.0, liftL * 1000.0, spanR * 1000.0, spanL * 1000.0,
                worstComNomX * 1000.0, worstComRearX * 1000.0, worstAbsComY * 1000.0, wrapMaxDelta));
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
        ImprovedGaitWalker walker = new ImprovedGaitWalker(false, noop, ImprovedGaitWalker.BOOT_POSE, lo, hi, 1.0f, 1500L);
        ImprovedGaitWalker backWalker = new ImprovedGaitWalker(true, noop, ImprovedGaitWalker.BOOT_POSE, lo, hi, 1.0f, 1500L);

        // 1) Verify timing constants
        check(ImprovedGaitWalker.SLOW_PERIOD_MS == 370,
                "SLOW_PERIOD_MS must be 370ms, got " + ImprovedGaitWalker.SLOW_PERIOD_MS);
        check(ImprovedGaitWalker.BASE_PERIOD_MS == 370,
                "BASE_PERIOD_MS must be 370ms, got " + ImprovedGaitWalker.BASE_PERIOD_MS);
        check(ImprovedGaitWalker.FAST_PERIOD_MS == 300,
                "FAST_PERIOD_MS must be 300ms, got " + ImprovedGaitWalker.FAST_PERIOD_MS);
        check(ImprovedGaitWalker.MIN_PERIOD_MS >= GaitWalker.WALK_MIN_UPDATE_MS,
                "MIN_PERIOD_MS must be >= 300ms hardware floor, got " + ImprovedGaitWalker.MIN_PERIOD_MS);

        // 2) Rigorous anti-backward-fall & symmetry verification for BOTH Forward and Backward 12-frame static cycles!
        verifyStaticCycle("Forward", walker, false, lo, hi);
        verifyStaticCycle("Backward", backWalker, true, lo, hi);

        // 3) Verify continuous samplePose interpolation matches static waypoints smoothly with zero seam kink
        int[] minV = new int[20];
        int[] maxV = new int[20];
        for (int i = 0; i < 20; i++) { minV[i] = 999; maxV[i] = -999; }
        int[] prev = null, first = null, second = null;
        int N = 120;
        for (int k = 0; k < N; k++) {
            double phi = (2.0 * Math.PI * k) / N;
            int[] p = walker.samplePose(phi, 1.0, 1.0);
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

        // Verify arm counter-swing & gaze offset
        check((maxV[0] - minV[0]) >= 22, "right shoulder pitch swing >= 22 deg, got " + (maxV[0] - minV[0]));
        check((maxV[3] - minV[3]) >= 22, "left shoulder pitch swing >= 22 deg, got " + (maxV[3] - minV[3]));
        check((maxV[2] - minV[2]) >= 6, "right elbow flexion range >= 6 deg, got " + (maxV[2] - minV[2]));
        check((maxV[5] - minV[5]) >= 6, "left elbow flexion range >= 6 deg, got " + (maxV[5] - minV[5]));
        walker.setGazeOffset(25.0, -14.0);
        int[] pGaze = walker.samplePose(0.0, 1.0, 1.0);
        check(pGaze[18] >= 140, "gaze pan offset should steer head right >= 140, got " + pGaze[18]);
        check(pGaze[19] <= 108, "gaze tilt offset should steer head UP <= 108, got " + pGaze[19]);
        walker.setGazeOffset(0.0, 0.0);

        // 4) Verify accelerometer gravity projection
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

        // 5) Verify live Slow Walk with realistic +10 deg forward lean NEVER falsely triggers stumble/reset!
        final int[] sentCount = { 0 };
        final int[][] lastPose = { null };
        final double rad10 = Math.toRadians(10.0);
        ImprovedGaitWalker.AccelProvider normalLeanAccel = new ImprovedGaitWalker.AccelProvider() {
            @Override public double[] readAccel() {
                return new double[]{ 0.0, 9.81 * Math.sin(rad10), 9.81 * Math.cos(rad10) };
            }
        };
        final ImprovedGaitWalker liveSlow = new ImprovedGaitWalker(false, new GaitWalker.Sender() {
            @Override public boolean send(int[] pose, int durMs) {
                sentCount[0]++;
                lastPose[0] = pose.clone();
                if (sentCount[0] >= 16) {
                    // Release after >1 full loop to verify seamless loop + clean non-jerking landing!
                }
                return true;
            }
        }, ImprovedGaitWalker.BOOT_POSE, lo, hi, 1.0f, 0L, false, normalLeanAccel);
        Thread t = new Thread(liveSlow);
        t.start();
        try {
            long deadline = System.currentTimeMillis() + 9000L;
            while (liveSlow.cycles() < 1 && System.currentTimeMillis() < deadline) {
                Thread.sleep(40L);
            }
            liveSlow.release();
            t.join(6000L);
        } catch (InterruptedException e) {
            throw new AssertionError(e);
        }
        check(liveSlow.cycles() >= 1, "live slow walk should complete >=1 cycle cleanly, got " + liveSlow.cycles());
        check(liveSlow.getAccelMistakesDetected() == 0,
                "normal +10 deg forward lean must NOT trigger accel mistakes, got " + liveSlow.getAccelMistakesDetected());
        check("released".equals(liveSlow.endReason()),
                "live slow walk should end with 'released', got '" + liveSlow.endReason() + "'");
        check(lastPose[0] != null, "live slow walk must send poses");
        for (int i = 0; i < 20; i++) {
            check(lastPose[0][i] == ImprovedGaitWalker.BOOT_POSE[i],
                    "final standing pose must match BOOT_POSE on axis " + (i + 1));
        }
        System.out.println("  [OK] Live Slow Walk (+10 deg accel): cycles=" + liveSlow.cycles()
                + " frames=" + sentCount[0] + " mistakes=0, clean BOOT_POSE landing");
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
            app_pkg / "ApiValidator.java",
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
