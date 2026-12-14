package com.open.alpha2;

import android.util.Log;

import com.ubtechinc.alpha.hardware.MotionLock;

import java.util.Random;

/**
 * "99% Alive" procedural full-body living idle + real-time face-following controller.
 *
 * <p>Whenever Alpha2 is standing idle (not walking, not playing an action, not slackened, not
 * under manual servo tuning), this controller animates all 20 servos at a smooth ~5.2 Hz
 * overlapped cadence so the robot genuinely feels alive and conscious:</p>
 * <ul>
 *   <li><b>Organic Head Saccades &amp; Curiosity Gaze (19/20)</b>: natural saccade-and-fixation
 *       scanning across the room with subtle fixation drift, double-takes, and leg-spotted look-ups.</li>
 *   <li><b>Instant Real-Time Face-Following</b>: the moment a human face enters view, seamlessly
 *       switches from wandering to damped eye-contact tracking across pan &amp; tilt, with warm
 *       postural acknowledgment and brief lingering gaze after they leave.</li>
 *   <li><b>Balanced Full-Body Leg &amp; Posture Life (7-16)</b>: continuous multi-harmonic weight
 *       shifting across hips and ankles, contralateral relaxed knee softening, respiratory knee/hip
 *       breathing, and impulse stances — all using Alpha2's exact level-sole ankle compensation
 *       ({@code ankleComp}) so both soles stay flat and solidly balanced on the floor.</li>
 *   <li><b>Expressive Arms, Elbows &amp; Hands (1-6, 17-18)</b>: coupled respiratory shoulder flow,
 *       natural micro-fidgets, counterbalance arm drape, and mood/impulse gestures (happy perk,
 *       curious head-cock, stretch-and-settle, playful bounce, bored sigh, startled perk).</li>
 *   <li><b>Zero-Conflict Yielding</b>: yields immediately on any walk, action, tracker, policy,
 *       motion lock, slacken command, or manual servo slider drag, and softly re-blends from the
 *       current pose once idle resumes.</li>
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

    public static final int TICK_MS = 190;
    public static final int MOVE_MS = 235; // 1.24x overlap for liquid-smooth continuous motion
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

    private static final int MAX_BODY_SLEW_PER_TICK = 7;
    private static final int MAX_HEAD_SLEW_PER_TICK = 12;

    /**
     * Pure-Java procedural pose synthesizer separated from Android threads/hardware so all
     * kinematics, balance equations, saccade/face-lock tracking, and calibration bounds can
     * be deterministically unit-tested on JVM.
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

        // Smooth blend-in after yielding to walking/actions
        private double blendAlpha = 0.0;
        private int[] lastCmdPose = null;

        public PoseSynthesizer(Random rng) {
            this.rng = rng != null ? rng : new Random();
        }

        public void resetOnYield() {
            blendAlpha = 0.0;
            lastCmdPose = null;
        }

        public void syncFromPose(int[] pose20) {
            if (pose20 != null && pose20.length >= 20) {
                lastCmdPose = new int[20];
                System.arraycopy(pose20, 0, lastCmdPose, 0, 20);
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
         * hardware-safe, ankle-compensated, slew-limited 20-DOF pose.
         */
        public int[] step(long nowMs, double dtSec, ConsciousnessEngine.Snapshot snap, int[] currentPoseFallback) {
            double dt = clampDouble(dtSec, 0.02, 0.5);
            swayTimeSec += dt;
            breathPhase += 2.0 * Math.PI * snap.breathHz * dt;
            if (breathPhase > 1_000_000.0) breathPhase -= 1_000_000.0;

            if (lastCmdPose == null) {
                int[] init = (currentPoseFallback != null && currentPoseFallback.length >= 20)
                        ? currentPoseFallback : IkPose.BOOT_POSE;
                syncFromPose(init);
            }

            // Smooth blend-in ramp (~0.9s) when resuming from walk/action
            blendAlpha = Math.min(1.0, blendAlpha + dt * 1.15);

            // 1) Update conscious head gaze (face-lock vs leg-lookup vs nearby vs organic saccades)
            updateGaze(nowMs, dt, snap);

            // 2) Asymmetric organic human respiration wave in [-1, +1]
            double breath = Math.sin(breathPhase) + 0.16 * Math.sin(2.0 * breathPhase - 0.35);
            double breathAmp = 0.75 + 0.45 * snap.arousal; // deeper/livelier when alert

            // 3) Multi-harmonic organic weight shift (irrational frequencies so it never loops!)
            double moodVitality = vitalityScale(snap.mood);
            double baseSway = 3.2 * Math.sin(swayTimeSec * 0.68)
                    + 1.45 * Math.sin(swayTimeSec * 0.29 + 1.3)
                    + 0.65 * Math.sin(swayTimeSec * 1.17 + 2.4);
            double rollDeg = clampDouble(baseSway * moodVitality, -4.4, 4.4);

            // Subtle torso weight-lean toward a face when tracking off-center
            if (snap.faceLocked) {
                double panOffNorm = (curPan - WalkFollower.PAN_HOME) / 35.0; // -1..+1
                rollDeg = clampDouble(rollDeg * 0.45 - panOffNorm * 2.4, -4.8, 4.8);
            }

            // 4) Baseline knee/hip breathing + mood posture baseline
            double baseKneeBend = 2.2 * breathAmp * (0.5 + 0.5 * breath); // gentle living softness
            if (snap.mood == ConsciousnessEngine.Mood.SLEEPY) {
                baseKneeBend += 4.2;
            } else if (snap.mood == ConsciousnessEngine.Mood.RESTLESS) {
                baseKneeBend += 1.6;
            } else if (snap.mood == ConsciousnessEngine.Mood.DELIGHTED || snap.mood == ConsciousnessEngine.Mood.PLAYFUL) {
                baseKneeBend -= 0.8;
            }

            // Contralateral leg relaxation: when weight shifts left (+rollDeg), right knee softens slightly
            // and vice-versa — natural human standing contrapposto!
            double rContraBend = Math.max(0.0, rollDeg) * 0.95;
            double lContraBend = Math.max(0.0, -rollDeg) * 0.95;

            // 5) Baseline living arm/elbow/wrist breathing & organic micro-fidgets
            double rShPitch = 120.0 - 2.6 * breathAmp * breath + 3.2 * Math.sin(swayTimeSec * 0.51 + 0.4) * moodVitality;
            double lShPitch = 120.0 + 2.6 * breathAmp * breath + 3.2 * Math.sin(swayTimeSec * 0.47 + 2.1) * moodVitality;
            double rShRoll = 202.0 - 2.2 * breathAmp * (0.5 + 0.5 * breath) - Math.max(0.0, rollDeg) * 0.65;
            double lShRoll = 38.0 + 2.2 * breathAmp * (0.5 + 0.5 * breath) + Math.max(0.0, -rollDeg) * 0.65;
            double rElbow = 124.0 + 2.6 * breathAmp * (0.5 + 0.5 * breath) + 3.8 * Math.sin(swayTimeSec * 0.63 + 1.1) * moodVitality;
            double lElbow = 116.0 - 2.6 * breathAmp * (0.5 + 0.5 * breath) - 3.8 * Math.sin(swayTimeSec * 0.58 + 3.2) * moodVitality;

            // Lively organic hand/wrist micro-motion (cal [95..125], home 120 -> keep gentle & expressive!)
            double rWrist = 115.0 + 6.0 * Math.sin(swayTimeSec * 0.85 + 0.7) * moodVitality
                    + 2.5 * Math.sin(swayTimeSec * 1.9 + 0.2);
            double lWrist = 115.0 + 6.0 * Math.sin(swayTimeSec * 0.79 + 2.6) * moodVitality
                    + 2.5 * Math.sin(swayTimeSec * 1.7 + 1.5);

            // Extra attentive posture warmth when tracking a human face
            if (snap.faceLocked) {
                rShPitch -= 5.0; // slight welcoming forward poise
                lShPitch += 5.0;
                rElbow += 5.0;
                lElbow -= 5.0;
                rShRoll -= 2.5;
                lShRoll += 2.5;
            }

            // 6) Layer stochastic conscious micro-behavior impulse!
            double extraRoll = 0.0;
            double extraRKnee = 0.0;
            double extraLKnee = 0.0;
            double headPanAdd = 0.0;
            double headTiltAdd = 0.0;

            double p = snap.impulseProgress;
            double bell = Math.sin(Math.PI * p); // smooth 0 -> 1 -> 0 envelope
            double smoothBell = bell * bell;     // extra-gentle C1 bell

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
                    double bounce = Math.sin(2.0 * Math.PI * p) * Math.sin(Math.PI * p);
                    extraRKnee += 3.2 * Math.max(0.0, bounce);
                    extraLKnee += 3.2 * Math.max(0.0, bounce);
                    rShPitch -= 11.0 * smoothBell;
                    lShPitch += 11.0 * smoothBell;
                    rShRoll -= 6.5 * smoothBell;
                    lShRoll += 6.5 * smoothBell;
                    rElbow += 11.0 * smoothBell;
                    lElbow -= 11.0 * smoothBell;
                    rWrist += 6.5 * Math.sin(4.0 * Math.PI * p) * bell;
                    lWrist -= 6.5 * Math.sin(4.0 * Math.PI * p) * bell;
                    headTiltAdd -= 4.5 * smoothBell;
                    break;
                }
                case CURIOUS_HEAD_COCK:
                    extraRoll += 2.2 * smoothBell;
                    rShPitch -= 8.0 * smoothBell;
                    rElbow += 9.5 * smoothBell;
                    lShPitch -= 2.5 * smoothBell;
                    rWrist -= 6.0 * smoothBell;
                    headPanAdd += 6.0 * smoothBell;
                    headTiltAdd -= 4.0 * smoothBell;
                    break;
                case GENTLE_NOD: {
                    // Warm double affirmative nod
                    double nodWave = Math.sin(3.0 * Math.PI * p) * bell;
                    headTiltAdd += 6.5 * nodWave;
                    rShPitch -= 2.5 * smoothBell;
                    lShPitch += 2.5 * smoothBell;
                    break;
                }
                case STRETCH_SETTLE: {
                    // First 60%: gentle upright stretch & shoulder opening; last 40%: soft relaxed settle
                    if (p < 0.62) {
                        double u = Math.sin(Math.PI * (p / 0.62));
                        extraRKnee -= 2.5 * u;
                        extraLKnee -= 2.5 * u;
                        rShPitch += 8.0 * u;  // shoulders subtly back
                        lShPitch -= 8.0 * u;
                        rShRoll -= 10.0 * u;  // open arms gracefully
                        lShRoll += 10.0 * u;
                        rElbow -= 6.0 * u;
                        lElbow += 6.0 * u;
                        headTiltAdd -= 5.0 * u;
                    } else {
                        double u = Math.sin(Math.PI * ((p - 0.62) / 0.38));
                        extraRKnee += 3.5 * u;
                        extraLKnee += 3.5 * u;
                        headTiltAdd += 3.0 * u;
                    }
                    break;
                }
                case PLAYFUL_BOUNCE: {
                    double b2 = Math.abs(Math.sin(2.0 * Math.PI * p)) * bell;
                    extraRKnee += 4.2 * b2;
                    extraLKnee += 4.2 * b2;
                    double swayArm = Math.sin(2.0 * Math.PI * p) * bell;
                    rShPitch += 9.0 * swayArm;
                    lShPitch += 9.0 * swayArm;
                    rElbow += 6.0 * Math.max(0.0, -swayArm);
                    lElbow -= 6.0 * Math.max(0.0, swayArm);
                    rWrist += 7.0 * swayArm;
                    lWrist -= 7.0 * swayArm;
                    extraRoll += 2.6 * swayArm;
                    break;
                }
                case DOUBLE_TAKE: {
                    // Quick curious glance and crisp look-back
                    double dtWave = Math.sin(2.0 * Math.PI * p) * bell;
                    headPanAdd += 14.0 * dtWave;
                    headTiltAdd -= 3.5 * smoothBell;
                    rShRoll -= 3.5 * smoothBell;
                    lShRoll += 3.5 * smoothBell;
                    break;
                }
                case BORED_SIGH:
                    extraRKnee += 5.5 * smoothBell;
                    extraLKnee += 5.5 * smoothBell;
                    rShPitch += 4.5 * smoothBell;
                    lShPitch -= 4.5 * smoothBell;
                    rShRoll += 2.0 * smoothBell;
                    lShRoll -= 2.0 * smoothBell;
                    headTiltAdd += 8.5 * smoothBell;
                    break;
                case STARTLED_PERK:
                    extraRKnee -= 2.2 * smoothBell;
                    extraLKnee -= 2.2 * smoothBell;
                    rShPitch -= 9.5 * smoothBell;
                    lShPitch += 9.5 * smoothBell;
                    rShRoll -= 8.0 * smoothBell;
                    lShRoll += 8.0 * smoothBell;
                    rElbow += 10.0 * smoothBell;
                    lElbow -= 10.0 * smoothBell;
                    headTiltAdd -= 6.5 * smoothBell;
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

            // Couple hip pitch to 52% of knee bend so the torso stays gracefully upright while pelvis lowers/rises!
            // Right leg: lower angle = flex/crouch; Left leg: higher angle = flex/crouch.
            double rKnee = IkPose.BOOT_POSE[8] - rKneeDelta;
            double rHip = IkPose.BOOT_POSE[7] - rKneeDelta * 0.52;
            double rAnkle = ankleComp(rHip, rKnee, true, FOOT_PITCH_BOOT_DEG);

            double lKnee = IkPose.BOOT_POSE[13] + lKneeDelta;
            double lHip = IkPose.BOOT_POSE[12] + lKneeDelta * 0.52;
            double lAnkle = ankleComp(lHip, lKnee, false, FOOT_PITCH_BOOT_DEG);

            // Synchronized hip-roll & ankle-roll keeps BOTH soles 100% flat on the ground!
            double hrR = 120.0 + finalRoll;
            double arR = 120.0 + finalRoll;
            double hrL = 120.0 + finalRoll;
            double arL = 120.0 + finalRoll;

            double finalPan = clampDouble(curPan + headPanAdd, WalkFollower.PAN_MIN + 2, WalkFollower.PAN_MAX - 2);
            double finalTilt = clampDouble(curTilt + headTiltAdd, WalkFollower.TILT_MIN, WalkFollower.TILT_MAX - 6);

            int[] target = new int[20];
            target[0] = (int) Math.round(rShPitch);
            target[1] = (int) Math.round(rShRoll);
            target[2] = (int) Math.round(rElbow);
            target[3] = (int) Math.round(lShPitch);
            target[4] = (int) Math.round(lShRoll);
            target[5] = (int) Math.round(lElbow);

            target[6] = (int) Math.round(hrR);
            target[7] = (int) Math.round(rHip);
            target[8] = (int) Math.round(rKnee);
            target[9] = (int) Math.round(rAnkle);
            target[10] = (int) Math.round(arR);

            target[11] = (int) Math.round(hrL);
            target[12] = (int) Math.round(lHip);
            target[13] = (int) Math.round(lKnee);
            target[14] = (int) Math.round(lAnkle);
            target[15] = (int) Math.round(arL);

            target[16] = (int) Math.round(rWrist);
            target[17] = (int) Math.round(lWrist);
            target[18] = (int) Math.round(finalPan);
            target[19] = (int) Math.round(finalTilt);

            // Blend from previous pose on resume + apply strict per-axis slew limit + calibration clamp
            int[] out = new int[20];
            for (int i = 0; i < 20; i++) {
                int blended = (int) Math.round(lastCmdPose[i] + (target[i] - lastCmdPose[i]) * blendAlpha);
                int maxStep = (i >= 18) ? MAX_HEAD_SLEW_PER_TICK : MAX_BODY_SLEW_PER_TICK;
                int delta = blended - lastCmdPose[i];
                if (delta > maxStep) delta = maxStep;
                else if (delta < -maxStep) delta = -maxStep;
                int val = ApiValidator.clampServoAngle(i + 1, lastCmdPose[i] + delta);
                out[i] = val;
            }
            lastCmdPose = out;
            return out.clone();
        }

        private void updateGaze(long nowMs, double dt, ConsciousnessEngine.Snapshot snap) {
            if (snap.focus == ConsciousnessEngine.AttentionFocus.TRACKING_FACE && snap.faceLocked) {
                // Real-time damped eye-contact tracking!
                // dx = (fx - 0.5)*2 in [-1,+1]; dy = (fy - 0.5)*2 in [-1,+1]
                // Verified hardware signs (WalkFollower): +dx -> +pan, +dy -> +tilt (105=UP, 155=DOWN)
                double dx = (snap.faceX - 0.5) * 2.0;
                double dy = (snap.faceY - 0.5) * 2.0;
                double deadband = 0.065;
                if (Math.abs(dx) > deadband) {
                    double errX = (Math.abs(dx) - deadband) * Math.signum(dx);
                    targetPan = clampDouble(curPan + errX * 15.0, WalkFollower.PAN_MIN + 4, WalkFollower.PAN_MAX - 4);
                } else {
                    // Subtle living eye-contact micro-drift so stare feels organic, not frozen
                    targetPan = clampDouble(curPan + 0.35 * Math.sin(swayTimeSec * 1.4),
                            WalkFollower.PAN_MIN + 4, WalkFollower.PAN_MAX - 4);
                }
                if (Math.abs(dy) > deadband) {
                    double errY = (Math.abs(dy) - deadband) * Math.signum(dy);
                    targetTilt = clampDouble(curTilt + errY * 12.0, WalkFollower.TILT_MIN, WalkFollower.TILT_MAX - 8);
                } else {
                    targetTilt = clampDouble(curTilt + 0.25 * Math.cos(swayTimeSec * 1.1),
                            WalkFollower.TILT_MIN, WalkFollower.TILT_MAX - 8);
                }
                // Responsive smooth eye-lock easing
                double alpha = clampDouble(dt * 4.4, 0.25, 0.68);
                curPan += (targetPan - curPan) * alpha;
                curTilt += (targetTilt - curTilt) * alpha;
                nextSaccadeAtMs = nowMs + 1_600L;
                return;
            }

            if (snap.focus == ConsciousnessEngine.AttentionFocus.LOOKING_UP_AT_PERSON && snap.legsPrompt) {
                double dx = (snap.legsX - 0.5) * 2.0;
                targetPan = clampDouble(WalkFollower.PAN_HOME + dx * 20.0, 90.0, 150.0);
                targetTilt = WalkFollower.TILT_MIN + 1.0; // 106 deg = looking clearly UP at person's face
                double alpha = clampDouble(dt * 4.2, 0.25, 0.65);
                curPan += (targetPan - curPan) * alpha;
                curTilt += (targetTilt - curTilt) * alpha;
                nextSaccadeAtMs = nowMs + 1_800L;
                return;
            }

            if (snap.focus == ConsciousnessEngine.AttentionFocus.REACTING_NEARBY) {
                targetPan = WalkFollower.PAN_HOME;
                targetTilt = 112.0; // crisp alert look forward-up
                double alpha = clampDouble(dt * 4.8, 0.30, 0.72);
                curPan += (targetPan - curPan) * alpha;
                curTilt += (targetTilt - curTilt) * alpha;
                nextSaccadeAtMs = nowMs + 1_500L;
                return;
            }

            if (snap.focus == ConsciousnessEngine.AttentionFocus.LINGERING_GAZE) {
                // Softly linger near where the person just left with tiny searching drift
                double driftPan = targetPan + 1.2 * Math.sin(swayTimeSec * 1.8);
                curPan += (clampDouble(driftPan, WalkFollower.PAN_MIN + 4, WalkFollower.PAN_MAX - 4) - curPan) * clampDouble(dt * 2.0, 0.12, 0.35);
                curTilt += (targetTilt - curTilt) * clampDouble(dt * 2.0, 0.12, 0.35);
                return;
            }

            if (snap.focus == ConsciousnessEngine.AttentionFocus.ATTENTIVE_VOICE) {
                // Attentive listening gaze: mostly centered slightly up with micro-curiosity glances
                if (nowMs >= nextSaccadeAtMs) {
                    targetPan = WalkFollower.PAN_HOME + (rng.nextDouble() * 2.0 - 1.0) * 12.0;
                    targetTilt = 115.0 + (rng.nextDouble() * 2.0 - 1.0) * 5.0;
                    nextSaccadeAtMs = nowMs + 2_200L + (long) (rng.nextDouble() * 2_000L);
                }
                double alpha = clampDouble(dt * 2.6, 0.16, 0.45);
                curPan += (targetPan - curPan) * alpha;
                curTilt += (targetTilt - curTilt) * alpha;
                return;
            }

            // Organic Wandering Saccade-and-Fixation Controller!
            if (nowMs >= nextSaccadeAtMs) {
                pickNextCuriosityGaze(nowMs, snap);
            }
            // Natural saccade ease: crisp initial turn, gentle fixation settling + micro-drift
            double dist = Math.hypot(targetPan - curPan, targetTilt - curTilt);
            double easeRate = dist > 6.0 ? (2.8 + snap.arousal * 1.6) : 1.6;
            double alpha = clampDouble(dt * easeRate, 0.14, 0.58);
            double microPan = 1.1 * Math.sin(swayTimeSec * 0.95);
            double microTilt = 0.8 * Math.cos(swayTimeSec * 0.77);
            curPan += (clampDouble(targetPan + microPan, WalkFollower.PAN_MIN + 4, WalkFollower.PAN_MAX - 4) - curPan) * alpha;
            curTilt += (clampDouble(targetTilt + microTilt, WalkFollower.TILT_MIN + 2, WalkFollower.TILT_MAX - 8) - curTilt) * alpha;
        }

        private void pickNextCuriosityGaze(long nowMs, ConsciousnessEngine.Snapshot snap) {
            // Mix of wider room scans (65%) and nearby subtle re-fixations (35%) like real eyes/head
            boolean wideScan = rng.nextDouble() < (0.55 + snap.curiosity * 0.25);
            double newPan;
            double newTilt;
            if (wideScan) {
                // Choose across natural comfortable human sweep [84..156]
                newPan = 84.0 + rng.nextDouble() * 72.0;
                // Bias slightly away from current pan so it looks genuinely interested in a new spot
                if (Math.abs(newPan - curPan) < 12.0) {
                    newPan = (curPan > 120.0)
                            ? (86.0 + rng.nextDouble() * 28.0)
                            : (126.0 + rng.nextDouble() * 28.0);
                }
                // Slightly upward/eye-level curiosity bias [108..132] (sleepy drifts a little lower [118..136])
                if (snap.mood == ConsciousnessEngine.Mood.SLEEPY) {
                    newTilt = 118.0 + rng.nextDouble() * 18.0;
                } else {
                    newTilt = 108.0 + rng.nextDouble() * 24.0;
                }
            } else {
                // Subtle micro-saccade near current fixation
                newPan = clampDouble(curPan + (rng.nextDouble() * 2.0 - 1.0) * 14.0, 84.0, 156.0);
                newTilt = clampDouble(curTilt + (rng.nextDouble() * 2.0 - 1.0) * 8.0, 108.0, 134.0);
            }
            targetPan = newPan;
            targetTilt = newTilt;

            // Natural fixation hold duration: 1.5s..4.3s modulated by arousal & curiosity
            double baseHoldMs = 1_550.0 + rng.nextDouble() * 2_550.0;
            double tempo = 1.25 - snap.arousal * 0.45 + snap.boredom * 0.30;
            nextSaccadeAtMs = nowMs + (long) clampDouble(baseHoldMs * tempo, 1_150.0, 5_200.0);
        }

        private static double vitalityScale(ConsciousnessEngine.Mood mood) {
            switch (mood) {
                case DELIGHTED:
                case PLAYFUL:
                    return 1.18;
                case CURIOUS:
                case ATTENTIVE:
                case STARTLED:
                    return 1.05;
                case RESTLESS:
                    return 1.12;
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
            if (on && !shutdownRequested) {
                startLoopLocked();
            } else {
                activelyAnimating = false;
                synth.resetOnYield();
                stopLoopLocked();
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
        activelyAnimating = false;
        synth.resetOnYield();
    }

    public void startIfEnabled() {
        synchronized (threadLock) {
            if (enabled && !shutdownRequested) {
                startLoopLocked();
            }
        }
    }

    public void shutdown() {
        shutdownRequested = true;
        activelyAnimating = false;
        synchronized (threadLock) {
            stopLoopLocked();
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
        while (enabled && !shutdownRequested && !Thread.currentThread().isInterrupted()) {
            long now = System.currentTimeMillis();
            double dtSec = Math.max(0.05, Math.min(0.6, (now - lastTickMs) / 1000.0));
            lastTickMs = now;

            boolean busy = true;
            try {
                busy = !MainActivity.isBootServoReady()
                        || MotionLock.isLocked()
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
                if (activelyAnimating) {
                    activelyAnimating = false;
                    synth.resetOnYield();
                }
                if (!sleepQuiet(320)) break;
                continue;
            }

            try {
                if (!activelyAnimating) {
                    synth.syncFromPose(ubxApi.currentPose20());
                    activelyAnimating = true;
                }
                int[] pose = synth.step(now, dtSec, snap, ubxApi.currentPose20());
                // Double-check busy state right before TX to prevent any race with walk/action start
                if (enabled && !shutdownRequested && !MotionLock.isLocked()
                        && (busyChecker == null || !busyChecker.isServosBusy())) {
                    ubxApi.sendPose20(pose, MOVE_MS);
                    maybeSyncMoodLed(now, snap.mood, voiceOrAlert);
                }
            } catch (Throwable t) {
                Log.w(TAG, "living idle tick error: " + t.getMessage());
            }

            if (!sleepQuiet(TICK_MS)) break;
        }
        activelyAnimating = false;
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
