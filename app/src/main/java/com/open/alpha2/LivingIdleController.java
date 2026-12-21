package com.open.alpha2;

import android.util.Log;

import com.ubtechinc.alpha.hardware.DirectChestController;
import com.ubtechinc.alpha.hardware.MotionLock;

import java.util.Arrays;
import java.util.Random;

/**
 * "99% Alive" procedural full-body living idle + real-time face-following controller.
 *
 * <p>Whenever Alpha2 is standing idle (not walking, not playing an action, not slackened, not
 * under manual servo tuning), this controller animates all 20 servos at a silky, hardware-safe
 * 380 ms cadence (above Alpha2's 300 ms chest-MCU interpolation floor) with continuous low-pass
 * filtering and quantization hysteresis so the robot feels genuinely alive without servo jitter:</p>
 * <ul>
 *   <li><b>Organic Head Saccades &amp; Curiosity Gaze (19/20)</b>: smooth saccade-and-fixation
 *       scanning across the room that settles cleanly without micro-buzz, plus leg-spotted look-ups.</li>
 *   <li><b>Instant Real-Time Face-Following</b>: the moment a human face enters view, seamlessly
 *       switches from wandering to damped eye-contact tracking across pan &amp; tilt, with warm
 *       postural acknowledgment and brief lingering gaze after they leave.</li>
 *   <li><b>Balanced Full-Body Leg &amp; Posture Life (7-16)</b>: gentle low-frequency weight
 *       shifting across hips and ankles, contralateral relaxed knee softening, respiratory knee/hip
 *       breathing, and impulse stances — all using Alpha2's exact level-sole ankle compensation
 *       ({@code ankleComp}) computed from quantized hip/knee targets so both soles stay dead-flat.</li>
 *   <li><b>Expressive Arms, Elbows &amp; Hands (1-6, 17-18)</b>: smooth respiratory shoulder flow,
 *       gentle wrist sway, counterbalance arm drape, and mood/impulse gestures.</li>
 *   <li><b>Strict Hardware-Level Yielding &amp; Smooth Take-Over</b>: yields atomically via
 *       {@link DirectChestController#isExternalMotionActive()} and {@link UbxApi#sendIdlePose20}
 *       whenever any dance, walk, manual servo/IK command, or tracker runs, then glides smoothly
 *       back into idle once the action finishes and settles.</li>
 * </ul>
 */
public final class LivingIdleController {
    private static final String TAG = "LivingIdleController";

    public interface BusyChecker {
        /** Returns true if any other system owns servos (walk, action, track, thinking, slacken, boot). */
        boolean isServosBusy();
        /** Returns current external boredom percentage (0..100). */
        int getExternalBoredomPct();
        /** Returns true if Xiaozhi voice/mic or obstacle indicator is currently active. */
        boolean isVoiceOrAlertActive();
    }

    /** Hardware-safe cadence (>= 300 ms chest-MCU floor) so servos interpolate smoothly without judder. */
    public static final int TICK_MS = 380;
    /** Gentle ~16% frame overlap for silky continuous interpolation without servo braking or thrashing. */
    public static final int MOVE_MS = 440;
    /** Extra-gentle first frame duration when taking back over after a dance, walk, or manual move. */
    public static final int RESUME_MOVE_MS = 760;
    private static final long MANUAL_GRACE_MS = 3_500L;
    private static final long LED_MIN_UPDATE_GAP_MS = 3_000L;

    // Exact Alpha2 verified level-sole ankle compensation offsets (matches IkPose & ImprovedGaitWalker)
    private static final double OFF_8 = -100.0;
    private static final double OFF_9 = -190.0;
    private static final double OFF_10 = -120.0;
    private static final double OFF_13 = -140.0;
    private static final double OFF_14 = -50.0;
    private static final double OFF_15 = -120.0;
    private static final double FOOT_PITCH_BOOT_DEG = -7.0; // BOOT_POSE exact: 63-145+210-(-7)=135, 177-95+30+(-7)=105

    private static final int MAX_BODY_SLEW_PER_TICK = 4;
    private static final int MAX_HEAD_SLEW_PER_TICK = 8;
    /** Quantization deadband (deg) preventing +-1 deg integer boundary chatter on real servos. */
    private static final double QUANT_HYSTERESIS_DEG = 0.72;

    /**
     * Pure-Java procedural pose synthesizer separated from Android threads/hardware so all
     * kinematics, balance equations, anti-jitter smoothing, saccade/face-lock tracking, and
     * calibration bounds can be deterministically unit-tested on JVM.
     */
    public static final class PoseSynthesizer {
        private final Random rng;

        // Smooth gaze state (degrees)
        private double curPan = WalkFollower.PAN_HOME;
        private double curTilt = WalkFollower.TILT_HOME;
        private double targetPan = WalkFollower.PAN_HOME;
        private double targetTilt = 117.0;
        private long nextSaccadeAtMs = 0L;

        // Continuous phase integrators (so breath speed changes smoothly without phase jumps!)
        private double breathPhase = 0.0;
        private double swayTimeSec = 0.0;

        // Smooth blend-in after yielding to walking/actions + continuous low-pass filter state
        private double blendAlpha = 0.0;
        private int[] lastCmdPose = null;
        private double[] smoothPose = null;
        private int[] lastStepSign = null;

        public PoseSynthesizer(Random rng) {
            this.rng = rng != null ? rng : new Random();
        }

        public void resetOnYield() {
            blendAlpha = 0.0;
            lastCmdPose = null;
            smoothPose = null;
            lastStepSign = null;
        }

        public void syncFromPose(int[] pose20) {
            if (pose20 != null && pose20.length >= 20) {
                lastCmdPose = new int[20];
                smoothPose = new double[20];
                lastStepSign = new int[20];
                for (int i = 0; i < 20; i++) {
                    lastCmdPose[i] = pose20[i];
                    smoothPose[i] = pose20[i];
                }
                curPan = clampDouble(pose20[18], WalkFollower.PAN_MIN, WalkFollower.PAN_MAX);
                curTilt = clampDouble(pose20[19], WalkFollower.TILT_MIN, WalkFollower.TILT_MAX);
                targetPan = curPan;
                targetTilt = curTilt;
            }
            blendAlpha = 0.0;
        }

        public int getCurrentPanDeg() { return (int) Math.round(curPan); }
        public int getCurrentTiltDeg() { return (int) Math.round(curTilt); }

        /**
         * Advances procedural living animation by {@code dtSec} and computes the next
         * hardware-safe, anti-jitter smoothed, ankle-compensated, slew-limited 20-DOF pose.
         */
        public int[] step(long nowMs, double dtSec, ConsciousnessEngine.Snapshot snap, int[] currentPoseFallback) {
            double dt = clampDouble(dtSec, 0.05, 0.6);
            swayTimeSec += dt;
            breathPhase += 2.0 * Math.PI * snap.breathHz * dt;
            if (breathPhase > 1_000_000.0) breathPhase -= 1_000_000.0;

            if (lastCmdPose == null || smoothPose == null || lastStepSign == null) {
                int[] init = (currentPoseFallback != null && currentPoseFallback.length >= 20)
                        ? currentPoseFallback : IkPose.BOOT_POSE;
                syncFromPose(init);
            }

            // Gentle ~1.5s blend-in ramp when smoothly taking back over after a dance/walk/action
            blendAlpha = Math.min(1.0, blendAlpha + dt * 0.65);

            // 1) Update conscious head gaze (face-lock vs leg-lookup vs nearby vs organic saccades)
            updateGaze(nowMs, dt, snap);

            // 2) Asymmetric organic human respiration wave in [-1, +1]
            double breath = Math.sin(breathPhase) + 0.14 * Math.sin(2.0 * breathPhase - 0.35);
            double breathAmp = 0.75 + 0.40 * snap.arousal;

            // 3) Calm low-frequency organic weight shift (irrational frequencies, zero high-freq buzz)
            double moodVitality = vitalityScale(snap.mood);
            double baseSway = 2.8 * Math.sin(swayTimeSec * 0.45)
                    + 1.3 * Math.sin(swayTimeSec * 0.21 + 1.3);
            double rollDeg = clampDouble(baseSway * moodVitality, -4.4, 4.4);

            // Subtle torso weight-lean toward a face when tracking off-center
            if (snap.faceLocked) {
                double panOffNorm = (curPan - WalkFollower.PAN_HOME) / 35.0; // -1..+1
                rollDeg = clampDouble(rollDeg * 0.45 - panOffNorm * 2.4, -4.8, 4.8);
            }

            // 4) Baseline knee/hip breathing + mood posture baseline
            double baseKneeBend = 2.2 * breathAmp * (0.5 + 0.5 * breath);
            if (snap.mood == ConsciousnessEngine.Mood.SLEEPY) {
                baseKneeBend += 4.2;
            } else if (snap.mood == ConsciousnessEngine.Mood.RESTLESS) {
                baseKneeBend += 1.6;
            } else if (snap.mood == ConsciousnessEngine.Mood.DELIGHTED || snap.mood == ConsciousnessEngine.Mood.PLAYFUL) {
                baseKneeBend -= 0.8;
            }

            // Contralateral leg relaxation: natural standing contrapposto
            double rContraBend = Math.max(0.0, rollDeg) * 0.95;
            double lContraBend = Math.max(0.0, -rollDeg) * 0.95;

            // 5) Smooth living arm/elbow/wrist breathing (calm low frequencies -> zero servo buzz)
            double rShPitch = 120.0 - 2.6 * breathAmp * breath + 3.2 * Math.sin(swayTimeSec * 0.42 + 0.4) * moodVitality;
            double lShPitch = 120.0 + 2.6 * breathAmp * breath + 3.2 * Math.sin(swayTimeSec * 0.39 + 2.1) * moodVitality;
            double rShRoll = 202.0 - 2.2 * breathAmp * (0.5 + 0.5 * breath) - Math.max(0.0, rollDeg) * 0.65;
            double lShRoll = 38.0 + 2.2 * breathAmp * (0.5 + 0.5 * breath) + Math.max(0.0, -rollDeg) * 0.65;
            double rElbow = 124.0 + 2.6 * breathAmp * (0.5 + 0.5 * breath) + 3.6 * Math.sin(swayTimeSec * 0.48 + 1.1) * moodVitality;
            double lElbow = 116.0 - 2.6 * breathAmp * (0.5 + 0.5 * breath) - 3.6 * Math.sin(swayTimeSec * 0.44 + 3.2) * moodVitality;

            // Smooth expressive hand/wrist sway (cal [95..125], no high-freq flutter)
            double rWrist = 114.0 + 6.5 * Math.sin(swayTimeSec * 0.52 + 0.7) * moodVitality;
            double lWrist = 114.0 + 6.5 * Math.sin(swayTimeSec * 0.48 + 2.6) * moodVitality;

            // Extra attentive posture warmth when tracking a human face
            if (snap.faceLocked) {
                rShPitch -= 5.0;
                lShPitch += 5.0;
                rElbow += 5.0;
                lElbow -= 5.0;
                rShRoll -= 2.5;
                lShRoll += 2.5;
            }

            // 6) Layer stochastic conscious micro-behavior impulse (all C1-smooth envelopes, zero sharp cusps!)
            double extraRoll = 0.0;
            double extraRKnee = 0.0;
            double extraLKnee = 0.0;
            double headPanAdd = 0.0;
            double headTiltAdd = 0.0;

            double p = snap.impulseProgress;
            double bell = Math.sin(Math.PI * p); // smooth 0 -> 1 -> 0 envelope
            double smoothBell = bell * bell;     // C1-smooth zero-derivative endpoints

            switch (snap.activeImpulse) {
                case WEIGHT_SHIFT_LEFT:
                    extraRoll += 3.8 * smoothBell;
                    extraRKnee += 4.5 * smoothBell;
                    rShRoll -= 3.5 * smoothBell;
                    rElbow += 4.5 * smoothBell;
                    lShPitch -= 3.0 * smoothBell;
                    break;
                case WEIGHT_SHIFT_RIGHT:
                    extraRoll -= 3.8 * smoothBell;
                    extraLKnee += 4.5 * smoothBell;
                    lShRoll += 3.5 * smoothBell;
                    lElbow -= 4.5 * smoothBell;
                    rShPitch += 3.0 * smoothBell;
                    break;
                case HAPPY_PERK: {
                    double perkDip = 0.5 * (1.0 - Math.cos(2.0 * Math.PI * p)) * smoothBell;
                    extraRKnee += 3.0 * perkDip;
                    extraLKnee += 3.0 * perkDip;
                    rShPitch -= 10.0 * smoothBell;
                    lShPitch += 10.0 * smoothBell;
                    rShRoll -= 6.0 * smoothBell;
                    lShRoll += 6.0 * smoothBell;
                    rElbow += 10.0 * smoothBell;
                    lElbow -= 10.0 * smoothBell;
                    double wristWave = Math.sin(2.0 * Math.PI * p) * smoothBell;
                    rWrist += 5.5 * wristWave;
                    lWrist -= 5.5 * wristWave;
                    headTiltAdd -= 4.5 * smoothBell;
                    break;
                }
                case CURIOUS_HEAD_COCK:
                    extraRoll += 2.2 * smoothBell;
                    rShPitch -= 8.0 * smoothBell;
                    rElbow += 9.5 * smoothBell;
                    lShPitch -= 2.5 * smoothBell;
                    rWrist -= 5.5 * smoothBell;
                    headPanAdd += 6.0 * smoothBell;
                    headTiltAdd -= 4.0 * smoothBell;
                    break;
                case GENTLE_NOD: {
                    double nodWave = Math.sin(2.0 * Math.PI * p) * smoothBell;
                    headTiltAdd += 6.0 * nodWave;
                    rShPitch -= 2.5 * smoothBell;
                    lShPitch += 2.5 * smoothBell;
                    break;
                }
                case STRETCH_SETTLE: {
                    if (p < 0.62) {
                        double u = Math.sin(Math.PI * (p / 0.62));
                        double u2 = u * u;
                        extraRKnee -= 2.4 * u2;
                        extraLKnee -= 2.4 * u2;
                        rShPitch += 7.5 * u2;
                        lShPitch -= 7.5 * u2;
                        rShRoll -= 9.5 * u2;
                        lShRoll += 9.5 * u2;
                        rElbow -= 5.5 * u2;
                        lElbow += 5.5 * u2;
                        headTiltAdd -= 5.0 * u2;
                    } else {
                        double u = Math.sin(Math.PI * ((p - 0.62) / 0.38));
                        double u2 = u * u;
                        extraRKnee += 3.4 * u2;
                        extraLKnee += 3.4 * u2;
                        headTiltAdd += 3.0 * u2;
                    }
                    break;
                }
                case PLAYFUL_BOUNCE: {
                    // C2-smooth raised cosine bounce (no sharp Math.abs cusp!)
                    double b2 = 0.5 * (1.0 - Math.cos(2.0 * Math.PI * p)) * smoothBell;
                    extraRKnee += 4.2 * b2;
                    extraLKnee += 4.2 * b2;
                    double swayArm = Math.sin(2.0 * Math.PI * p) * smoothBell;
                    rShPitch += 8.5 * swayArm;
                    lShPitch += 8.5 * swayArm;
                    rElbow += 5.5 * Math.max(0.0, -swayArm);
                    lElbow -= 5.5 * Math.max(0.0, swayArm);
                    rWrist += 6.0 * swayArm;
                    lWrist -= 6.0 * swayArm;
                    extraRoll += 2.4 * swayArm;
                    break;
                }
                case DOUBLE_TAKE: {
                    double dtWave = Math.sin(2.0 * Math.PI * p) * smoothBell;
                    headPanAdd += 13.0 * dtWave;
                    headTiltAdd -= 3.5 * smoothBell;
                    rShRoll -= 3.5 * smoothBell;
                    lShRoll += 3.5 * smoothBell;
                    break;
                }
                case BORED_SIGH:
                    extraRKnee += 5.2 * smoothBell;
                    extraLKnee += 5.2 * smoothBell;
                    rShPitch += 4.5 * smoothBell;
                    lShPitch -= 4.5 * smoothBell;
                    rShRoll += 2.0 * smoothBell;
                    lShRoll -= 2.0 * smoothBell;
                    headTiltAdd += 8.0 * smoothBell;
                    break;
                case STARTLED_PERK:
                    extraRKnee -= 2.2 * smoothBell;
                    extraLKnee -= 2.2 * smoothBell;
                    rShPitch -= 9.0 * smoothBell;
                    lShPitch += 9.0 * smoothBell;
                    rShRoll -= 7.5 * smoothBell;
                    lShRoll += 7.5 * smoothBell;
                    rElbow += 9.5 * smoothBell;
                    lElbow -= 9.5 * smoothBell;
                    headTiltAdd -= 6.0 * smoothBell;
                    break;
                case NONE:
                default:
                    break;
            }

            // Combine roll safely within guaranteed tabletop ZMP envelope (±5.6 deg)
            double finalRoll = clampDouble(rollDeg + extraRoll, -5.6, 5.6);

            // Combine symmetric/contralateral knee bend safely (never over-straighten past BOOT_POSE + 2.5 deg)
            double rKneeDelta = clampDouble(baseKneeBend + rContraBend + extraRKnee, -2.5, 11.0);
            double lKneeDelta = clampDouble(baseKneeBend + lContraBend + extraLKnee, -2.5, 11.0);

            // Couple hip pitch to 52% of knee bend so torso stays upright while pelvis lowers/rises
            double rKnee = IkPose.BOOT_POSE[8] - rKneeDelta;
            double rHip = IkPose.BOOT_POSE[7] - rKneeDelta * 0.52;
            double rAnkle = ankleComp(rHip, rKnee, true, FOOT_PITCH_BOOT_DEG);

            double lKnee = IkPose.BOOT_POSE[13] + lKneeDelta;
            double lHip = IkPose.BOOT_POSE[12] + lKneeDelta * 0.52;
            double lAnkle = ankleComp(lHip, lKnee, false, FOOT_PITCH_BOOT_DEG);

            double rollAngle = 120.0 + finalRoll;
            double finalPan = clampDouble(curPan + headPanAdd, WalkFollower.PAN_MIN + 2, WalkFollower.PAN_MAX - 2);
            double finalTilt = clampDouble(curTilt + headTiltAdd, WalkFollower.TILT_MIN, WalkFollower.TILT_MAX - 6);

            double[] targetDouble = new double[20];
            targetDouble[0] = rShPitch;
            targetDouble[1] = rShRoll;
            targetDouble[2] = rElbow;
            targetDouble[3] = lShPitch;
            targetDouble[4] = lShRoll;
            targetDouble[5] = lElbow;

            targetDouble[6] = rollAngle;
            targetDouble[7] = rHip;
            targetDouble[8] = rKnee;
            targetDouble[9] = rAnkle;
            targetDouble[10] = rollAngle;

            targetDouble[11] = rollAngle;
            targetDouble[12] = lHip;
            targetDouble[13] = lKnee;
            targetDouble[14] = lAnkle;
            targetDouble[15] = rollAngle;

            targetDouble[16] = rWrist;
            targetDouble[17] = lWrist;
            targetDouble[18] = finalPan;
            targetDouble[19] = finalTilt;

            // Continuous low-pass filter -> smooth resume blend -> quantization hysteresis -> slew limit
            double bodyAlpha = clampDouble(dt * 2.4, 0.25, 0.58);
            double headAlpha = clampDouble(dt * 3.4, 0.35, 0.72);
            int[] out = new int[20];
            for (int i = 0; i < 20; i++) {
                double lpAlpha = (i >= 18) ? headAlpha : bodyAlpha;
                smoothPose[i] += (targetDouble[i] - smoothPose[i]) * lpAlpha;
                double desired = lastCmdPose[i] + (smoothPose[i] - lastCmdPose[i]) * blendAlpha;
                int quant;
                if (Math.abs(desired - lastCmdPose[i]) < QUANT_HYSTERESIS_DEG) {
                    quant = lastCmdPose[i];
                } else {
                    quant = (int) Math.round(desired);
                }
                int maxStep = (i >= 18) ? MAX_HEAD_SLEW_PER_TICK : MAX_BODY_SLEW_PER_TICK;
                int delta = quant - lastCmdPose[i];
                if (delta > maxStep) delta = maxStep;
                else if (delta < -maxStep) delta = -maxStep;
                // 1-tick apex dwell: never micro-twitch +1 -> -1 on consecutive ticks
                if (Math.abs(delta) == 1 && delta == -lastStepSign[i]) {
                    delta = 0;
                }
                out[i] = ApiValidator.clampServoAngle(i + 1, lastCmdPose[i] + delta);
            }

            // Lock quantized sole roll & leg pitch monotonically to exact level-sole equations:
            // deriving hip = half(kneeDelta) and ankle = ankleComp(hip, knee) eliminates +-1 deg
            // ankle oscillation when hip and knee cross rounding boundaries on different ticks!
            int syncedRoll = out[6];
            out[10] = clampStep(lastCmdPose[10], syncedRoll, MAX_BODY_SLEW_PER_TICK, 11);
            out[11] = clampStep(lastCmdPose[11], syncedRoll, MAX_BODY_SLEW_PER_TICK, 12);
            out[15] = clampStep(lastCmdPose[15], syncedRoll, MAX_BODY_SLEW_PER_TICK, 16);

            int rKneeDeltaInt = IkPose.BOOT_POSE[8] - out[8];
            int exactRHip = IkPose.BOOT_POSE[7] - (rKneeDeltaInt >> 1);
            out[7] = clampStep(lastCmdPose[7], exactRHip, MAX_BODY_SLEW_PER_TICK, 8);
            int exactRAnkle = (int) Math.round(ankleComp(out[7], out[8], true, FOOT_PITCH_BOOT_DEG));
            out[9] = clampStep(lastCmdPose[9], exactRAnkle, MAX_BODY_SLEW_PER_TICK, 10);

            int lKneeDeltaInt = out[13] - IkPose.BOOT_POSE[13];
            int exactLHip = IkPose.BOOT_POSE[12] + (lKneeDeltaInt >> 1);
            out[12] = clampStep(lastCmdPose[12], exactLHip, MAX_BODY_SLEW_PER_TICK, 13);
            int exactLAnkle = (int) Math.round(ankleComp(out[12], out[13], false, FOOT_PITCH_BOOT_DEG));
            out[14] = clampStep(lastCmdPose[14], exactLAnkle, MAX_BODY_SLEW_PER_TICK, 15);

            for (int i = 0; i < 20; i++) {
                lastStepSign[i] = Integer.compare(out[i], lastCmdPose[i]);
            }
            lastCmdPose = out;
            return out.clone();
        }

        private static int clampStep(int prev, int target, int maxStep, int servoId) {
            int d = target - prev;
            if (d > maxStep) d = maxStep;
            else if (d < -maxStep) d = -maxStep;
            return ApiValidator.clampServoAngle(servoId, prev + d);
        }

        private void updateGaze(long nowMs, double dt, ConsciousnessEngine.Snapshot snap) {
            if (snap.focus == ConsciousnessEngine.AttentionFocus.TRACKING_FACE && snap.faceLocked) {
                // Real-time damped eye-contact tracking (verified hardware signs: +dx -> +pan, +dy -> +tilt)
                double dx = (snap.faceX - 0.5) * 2.0;
                double dy = (snap.faceY - 0.5) * 2.0;
                double deadband = 0.075;
                if (Math.abs(dx) > deadband) {
                    double errX = (Math.abs(dx) - deadband) * Math.signum(dx);
                    targetPan = clampDouble(curPan + errX * 16.0, WalkFollower.PAN_MIN + 4, WalkFollower.PAN_MAX - 4);
                }
                if (Math.abs(dy) > deadband) {
                    double errY = (Math.abs(dy) - deadband) * Math.signum(dy);
                    targetTilt = clampDouble(curTilt + errY * 13.0, WalkFollower.TILT_MIN, WalkFollower.TILT_MAX - 8);
                }
                double alpha = clampDouble(dt * 3.8, 0.30, 0.70);
                curPan += (targetPan - curPan) * alpha;
                curTilt += (targetTilt - curTilt) * alpha;
                nextSaccadeAtMs = nowMs + 1_800L;
                return;
            }

            if (snap.focus == ConsciousnessEngine.AttentionFocus.LOOKING_UP_AT_PERSON && snap.legsPrompt) {
                double dx = (snap.legsX - 0.5) * 2.0;
                targetPan = clampDouble(WalkFollower.PAN_HOME + dx * 20.0, 90.0, 150.0);
                targetTilt = WalkFollower.TILT_MIN + 1.0; // 106 deg = looking clearly UP at person's face
                double alpha = clampDouble(dt * 3.6, 0.28, 0.65);
                curPan += (targetPan - curPan) * alpha;
                curTilt += (targetTilt - curTilt) * alpha;
                nextSaccadeAtMs = nowMs + 2_000L;
                return;
            }

            if (snap.focus == ConsciousnessEngine.AttentionFocus.REACTING_NEARBY) {
                targetPan = WalkFollower.PAN_HOME;
                targetTilt = 112.0;
                double alpha = clampDouble(dt * 4.0, 0.32, 0.70);
                curPan += (targetPan - curPan) * alpha;
                curTilt += (targetTilt - curTilt) * alpha;
                nextSaccadeAtMs = nowMs + 1_800L;
                return;
            }

            if (snap.focus == ConsciousnessEngine.AttentionFocus.LINGERING_GAZE) {
                // Softly settle where the person just left (no rapid oscillation buzz)
                double alpha = clampDouble(dt * 1.8, 0.16, 0.40);
                curPan += (clampDouble(targetPan, WalkFollower.PAN_MIN + 4, WalkFollower.PAN_MAX - 4) - curPan) * alpha;
                curTilt += (targetTilt - curTilt) * alpha;
                return;
            }

            if (snap.focus == ConsciousnessEngine.AttentionFocus.ATTENTIVE_VOICE) {
                if (nowMs >= nextSaccadeAtMs) {
                    targetPan = WalkFollower.PAN_HOME + (rng.nextDouble() * 2.0 - 1.0) * 12.0;
                    targetTilt = 115.0 + (rng.nextDouble() * 2.0 - 1.0) * 5.0;
                    nextSaccadeAtMs = nowMs + 2_600L + (long) (rng.nextDouble() * 2_200L);
                }
                double alpha = clampDouble(dt * 2.2, 0.20, 0.48);
                curPan += (targetPan - curPan) * alpha;
                curTilt += (targetTilt - curTilt) * alpha;
                return;
            }

            // Organic Wandering Saccade-and-Fixation Controller (settles cleanly without buzz!)
            if (nowMs >= nextSaccadeAtMs) {
                pickNextCuriosityGaze(nowMs, snap);
            }
            double dist = Math.hypot(targetPan - curPan, targetTilt - curTilt);
            double easeRate = dist > 6.0 ? (2.2 + snap.arousal * 1.1) : 1.5;
            double alpha = clampDouble(dt * easeRate, 0.18, 0.56);
            curPan += (clampDouble(targetPan, WalkFollower.PAN_MIN + 4, WalkFollower.PAN_MAX - 4) - curPan) * alpha;
            curTilt += (clampDouble(targetTilt, WalkFollower.TILT_MIN + 2, WalkFollower.TILT_MAX - 8) - curTilt) * alpha;
        }

        private void pickNextCuriosityGaze(long nowMs, ConsciousnessEngine.Snapshot snap) {
            boolean wideScan = rng.nextDouble() < (0.55 + snap.curiosity * 0.25);
            double newPan;
            double newTilt;
            if (wideScan) {
                newPan = 84.0 + rng.nextDouble() * 72.0;
                if (Math.abs(newPan - curPan) < 12.0) {
                    newPan = (curPan > 120.0)
                            ? (86.0 + rng.nextDouble() * 28.0)
                            : (126.0 + rng.nextDouble() * 28.0);
                }
                if (snap.mood == ConsciousnessEngine.Mood.SLEEPY) {
                    newTilt = 118.0 + rng.nextDouble() * 18.0;
                } else {
                    newTilt = 108.0 + rng.nextDouble() * 24.0;
                }
            } else {
                newPan = clampDouble(curPan + (rng.nextDouble() * 2.0 - 1.0) * 14.0, 84.0, 156.0);
                newTilt = clampDouble(curTilt + (rng.nextDouble() * 2.0 - 1.0) * 8.0, 108.0, 134.0);
            }
            targetPan = newPan;
            targetTilt = newTilt;

            // Calm natural fixation hold duration: 2.0s..4.8s modulated by arousal & curiosity
            double baseHoldMs = 2_000.0 + rng.nextDouble() * 2_600.0;
            double tempo = 1.25 - snap.arousal * 0.42 + snap.boredom * 0.28;
            nextSaccadeAtMs = nowMs + (long) clampDouble(baseHoldMs * tempo, 1_500.0, 5_600.0);
        }

        private static double vitalityScale(ConsciousnessEngine.Mood mood) {
            switch (mood) {
                case DELIGHTED:
                case PLAYFUL:
                    return 1.15;
                case CURIOUS:
                case ATTENTIVE:
                case STARTLED:
                    return 1.02;
                case RESTLESS:
                    return 1.08;
                case CONTEMPLATIVE:
                    return 0.85;
                case SLEEPY:
                default:
                    return 0.62;
            }
        }

        public static double ankleComp(double hip, double knee, boolean right, double footPitchDeg) {
            if (right) {
                return hip - knee + OFF_8 - OFF_9 - OFF_10 - footPitchDeg;
            }
            return hip - knee + footPitchDeg + OFF_13 - OFF_14 - OFF_15;
        }
    }

    private final ConsciousnessEngine consciousness;
    private final UbxApi ubxApi;
    private final LedCenter ledCenter;
    private final BusyChecker busyChecker;
    private final PoseSynthesizer synth = new PoseSynthesizer(new Random());

    private volatile boolean enabled = true;
    private volatile boolean shutdownRequested = false;
    private volatile boolean powerSavePaused = false;
    private volatile boolean activelyAnimating = false;
    private volatile long manualPauseUntilMs = 0L;
    private volatile long lastLedUpdateMs = 0L;
    private volatile ConsciousnessEngine.Mood lastLedMood = null;

    private Thread loopThread;
    private final Object threadLock = new Object();

    public LivingIdleController(ConsciousnessEngine consciousness, UbxApi ubxApi,
            LedCenter ledCenter, BusyChecker busyChecker) {
        this.consciousness = consciousness;
        this.ubxApi = ubxApi;
        this.ledCenter = ledCenter;
        this.busyChecker = busyChecker;
    }

    public boolean isEnabled() { return enabled; }
    public boolean isActivelyAnimating() { return activelyAnimating; }
    public int getCurrentPanDeg() { return synth.getCurrentPanDeg(); }
    public int getCurrentTiltDeg() { return synth.getCurrentTiltDeg(); }

    public void setEnabled(boolean on) {
        synchronized (threadLock) {
            this.enabled = on;
            if (on && !shutdownRequested && !powerSavePaused && !DirectChestController.isShuttingDown()) {
                startLoopLocked();
            } else {
                activelyAnimating = false;
                synth.resetOnYield();
                stopLoopLocked();
            }
        }
    }

    /** Pauses Living Presence cleanly while entering/holding power-save crouch. */
    public void setPowerSavePaused(boolean paused) {
        synchronized (threadLock) {
            this.powerSavePaused = paused;
            if (paused) {
                activelyAnimating = false;
                synth.resetOnYield();
                stopLoopLocked();
            } else if (enabled && !shutdownRequested && !DirectChestController.isShuttingDown()) {
                startLoopLocked();
            }
        }
    }

    /** Called when user manually drags servo sliders/calibration so living idle politely pauses briefly. */
    public void notifyManualServoActivity() {
        manualPauseUntilMs = System.currentTimeMillis() + MANUAL_GRACE_MS;
        activelyAnimating = false;
        synth.resetOnYield();
    }

    /** Called when walk/action/track starts so living idle yields cleanly without fighting. */
    public void notifyExternalMotionYield() {
        DirectChestController.claimExternalMotion(2_500L);
        long pauseTarget = System.currentTimeMillis() + 2_500L;
        if (pauseTarget > manualPauseUntilMs) {
            manualPauseUntilMs = pauseTarget;
        }
        activelyAnimating = false;
        synth.resetOnYield();
    }

    public void startIfEnabled() {
        synchronized (threadLock) {
            if (enabled && !shutdownRequested && !powerSavePaused && !DirectChestController.isShuttingDown()) {
                startLoopLocked();
            }
        }
    }

    /** Clears external-motion pause grace and immediately resumes Living Presence if enabled. */
    public void resumeImmediatelyIfEnabled() {
        manualPauseUntilMs = 0L;
        synchronized (threadLock) {
            if (enabled && !shutdownRequested && !powerSavePaused && !DirectChestController.isShuttingDown()) {
                startLoopLocked();
            }
        }
    }

    public void shutdown() {
        killAndJoin(150L);
    }

    /** Immediately disables Living Presence in RAM and waits briefly for its loop thread to exit. */
    public void killAndJoin(long timeoutMs) {
        shutdownRequested = true;
        enabled = false;
        powerSavePaused = true;
        activelyAnimating = false;
        synth.resetOnYield();
        Thread t;
        synchronized (threadLock) {
            t = loopThread;
            loopThread = null;
            if (t != null) t.interrupt();
        }
        if (t != null && t != Thread.currentThread() && timeoutMs > 0L) {
            try {
                t.join(timeoutMs);
            } catch (InterruptedException ie) {
                Thread.currentThread().interrupt();
            }
        }
    }

    private void startLoopLocked() {
        if (loopThread != null && loopThread.isAlive()) return;
        loopThread = new Thread(new Runnable() {
            @Override public void run() {
                runLivingLoop();
            }
        }, "LumaLivingIdle");
        loopThread.setPriority(Thread.NORM_PRIORITY - 1);
        loopThread.start();
    }

    private void stopLoopLocked() {
        if (loopThread != null) {
            loopThread.interrupt();
            loopThread = null;
        }
    }

    private void runLivingLoop() {
        long lastTickMs = System.currentTimeMillis();
        int[] lastSentPose = null;
        boolean firstResumeFrame = true;

        while (enabled && !shutdownRequested && !powerSavePaused
                && !DirectChestController.isShuttingDown()
                && !Thread.currentThread().isInterrupted()) {
            long now = System.currentTimeMillis();
            double dtSec = Math.max(0.05, Math.min(0.6, (now - lastTickMs) / 1000.0));
            lastTickMs = now;

            boolean busy = true;
            try {
                busy = !MainActivity.isBootServoReady()
                        || DirectChestController.isShuttingDown()
                        || powerSavePaused
                        || MotionLock.isLocked()
                        || DirectChestController.isExternalMotionActive()
                        || now < manualPauseUntilMs
                        || (busyChecker != null && busyChecker.isServosBusy());
            } catch (Throwable ignored) {}

            int extBoredom = 0;
            boolean voiceOrAlert = false;
            try {
                if (busyChecker != null) {
                    extBoredom = busyChecker.getExternalBoredomPct();
                    voiceOrAlert = busyChecker.isVoiceOrAlertActive();
                }
            } catch (Throwable ignored) {}

            ConsciousnessEngine.Snapshot snap = consciousness.tick(now, (float) dtSec, !busy, extBoredom);

            if (busy || ubxApi == null) {
                if (activelyAnimating || lastSentPose != null) {
                    activelyAnimating = false;
                    lastSentPose = null;
                    firstResumeFrame = true;
                    synth.resetOnYield();
                }
                if (!sleepQuiet(320)) break;
                continue;
            }

            try {
                if (!activelyAnimating) {
                    synth.syncFromPose(ubxApi.currentPose20());
                    activelyAnimating = true;
                    lastSentPose = null;
                    firstResumeFrame = true;
                }
                int[] pose = synth.step(now, dtSec, snap, ubxApi.currentPose20());
                // Skip redundant UART TX if no upper-body servo angle changed.
                // Leg servos (7-16) are NEVER commanded by Living Presence so they cannot fight
                // or jerk backward during the chest MCU's physical power-button shutdown sequence.
                if (lastSentPose != null && upperBodyEqual(pose, lastSentPose)) {
                    maybeSyncMoodLed(now, snap.mood, voiceOrAlert);
                } else if (enabled && !shutdownRequested && !powerSavePaused
                        && !DirectChestController.isShuttingDown()
                        && !MotionLock.isLocked()
                        && !DirectChestController.isExternalMotionActive()
                        && (busyChecker == null || !busyChecker.isServosBusy())) {
                    int durMs = firstResumeFrame ? RESUME_MOVE_MS : MOVE_MS;
                    int sentCount = ubxApi.sendIdleUpperBodyPose(pose, lastSentPose, durMs);
                    if (sentCount >= 0) {
                        lastSentPose = pose;
                        firstResumeFrame = false;
                        maybeSyncMoodLed(now, snap.mood, voiceOrAlert);
                    } else {
                        // External action/walk/slacken/shutdown claimed hardware priority right before TX -> yield immediately!
                        activelyAnimating = false;
                        lastSentPose = null;
                        firstResumeFrame = true;
                        synth.resetOnYield();
                    }
                }
            } catch (Throwable t) {
                Log.w(TAG, "living idle tick error: " + t.getMessage());
            }

            if (!sleepQuiet(TICK_MS)) break;
        }
        activelyAnimating = false;
    }

    private static final int[] UPPER_BODY_INDICES = {0, 1, 2, 3, 4, 5, 16, 17, 18, 19};

    private static boolean upperBodyEqual(int[] a, int[] b) {
        if (a == null || b == null || a.length < 20 || b.length < 20) return false;
        for (int idx : UPPER_BODY_INDICES) {
            if (a[idx] != b[idx]) return false;
        }
        return true;
    }

    private void maybeSyncMoodLed(long now, ConsciousnessEngine.Mood mood, boolean voiceOrAlertActive) {
        if (ledCenter == null || mood == null || voiceOrAlertActive) return;
        if (mood == lastLedMood && (now - lastLedUpdateMs) < 25_000L) return;
        if (now - lastLedUpdateMs < LED_MIN_UPDATE_GAP_MS) return;
        lastLedMood = mood;
        lastLedUpdateMs = now;
        try {
            ledCenter.setHeadEyeLedLong(mood.ledColor, mood.ledBrightness);
        } catch (Throwable ignored) {}
    }

    private static boolean sleepQuiet(long ms) {
        try {
            Thread.sleep(ms);
            return true;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    private static double clampDouble(double v, double lo, double hi) {
        return v < lo ? lo : (v > hi ? hi : v);
    }
}
