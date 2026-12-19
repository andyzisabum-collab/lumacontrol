package com.open.alpha2;

import static com.open.alpha2.AutonomousActSoundSynth.SAMPLE_RATE_HZ;
import static com.open.alpha2.AutonomousActSoundSynth.addBoxingBell;
import static com.open.alpha2.AutonomousActSoundSynth.addBrassChord;
import static com.open.alpha2.AutonomousActSoundSynth.addClap;
import static com.open.alpha2.AutonomousActSoundSynth.addCrashCymbal;
import static com.open.alpha2.AutonomousActSoundSynth.addFluteNote;
import static com.open.alpha2.AutonomousActSoundSynth.addFunkBass;
import static com.open.alpha2.AutonomousActSoundSynth.addGong;
import static com.open.alpha2.AutonomousActSoundSynth.addHiHat;
import static com.open.alpha2.AutonomousActSoundSynth.addKick;
import static com.open.alpha2.AutonomousActSoundSynth.addMarimba;
import static com.open.alpha2.AutonomousActSoundSynth.addMusicBoxNote;
import static com.open.alpha2.AutonomousActSoundSynth.addRobotBleep;
import static com.open.alpha2.AutonomousActSoundSynth.addRobotSynthStab;
import static com.open.alpha2.AutonomousActSoundSynth.addSnare;
import static com.open.alpha2.AutonomousActSoundSynth.addStickClick;
import static com.open.alpha2.AutonomousActSoundSynth.addStringChord;
import static com.open.alpha2.AutonomousActSoundSynth.addSynthChord;
import static com.open.alpha2.AutonomousActSoundSynth.addTom;
import static com.open.alpha2.AutonomousActSoundSynth.addWhistle;
import static com.open.alpha2.AutonomousActSoundSynth.addWhoosh;

/**
 * Procedural 16 kHz mono PCM renderers for the 13 additional sounding Autonomous Life acts
 * (DJ turntable, piano concerto, violin serenade, salsa fiesta, baseball home run, fencing duel,
 * magician sparkle, western quickdraw, tennis rally, soccer goalie crowd, ninja strike,
 * T-Rex roar, and weightlifting PR).
 */
final class AutonomousActSoundSynthExtra {

    private static final double TWO_PI = 2.0 * Math.PI;

    private AutonomousActSoundSynthExtra() {}

    // 1. DJ TURNTABLE — vinyl scratches, club build riser, explosive bass drop!
    static void renderDjTurntable(float[] buf) {
        double dur = buf.length / (double) SAMPLE_RATE_HZ;
        // Baby vinyl scratches
        double[] scrT = {1.15, 1.55, 1.98, 2.40, 2.95, 3.45, 3.98, 4.50};
        for (int i = 0; i < scrT.length; i++) {
            addWhoosh(buf, scrT[i], 0.24, i % 2 == 0 ? 480 : 1950, i % 2 == 0 ? 1950 : 480, 0.78f);
            addRobotBleep(buf, scrT[i], i % 2 == 0 ? 220 : 520, i % 2 == 0 ? 520 : 210, 0.20, 0.42f);
        }
        // Club riser build-up snare roll + rising pitch sweep
        double rt = 5.4;
        double gap = 0.22;
        while (rt < 8.4 && rt < dur - 2.0) {
            float g = (float) (0.34 + 0.56 * ((rt - 5.4) / 3.0));
            addSnare(buf, rt, g);
            rt += gap;
            gap = Math.max(0.08, gap * 0.90);
        }
        addRobotBleep(buf, 5.5, 180, 1180, 2.9, 0.48f);
        // BASS DROP! Four-on-the-floor electro drop
        addCrashCymbal(buf, 8.6, 1.6, 0.78f);
        double[] dropBass = {65.41, 65.41, 77.78, 87.31, 98.00, 87.31, 77.78, 65.41};
        double t = 8.6;
        int idx = 0;
        while (t < dur - 0.9) {
            addKick(buf, t, 0.98f);
            if (idx % 2 == 1) addClap(buf, t, 0.78f);
            addHiHat(buf, t + 0.22, 0.06, 0.34f);
            addFunkBass(buf, t, dropBass[idx % dropBass.length], 0.34, 0.78f);
            if (idx % 2 == 0) {
                addRobotSynthStab(buf, t, dropBass[idx % dropBass.length] * 4.0, 0.22, 0.46f);
            }
            t += 0.44;
            idx++;
        }
        addCrashCymbal(buf, dur - 1.0, 0.95, 0.60f);
    }

    // 2. PIANO CONCERTO — sparkling arpeggio runs, upward glissando & dramatic final chord
    static void renderPianoConcerto(float[] buf) {
        double[] notes = {
                261.63, 329.63, 392.00, 523.25, 392.00, 329.63,
                293.66, 349.23, 440.00, 587.33, 440.00, 349.23,
                329.63, 392.00, 493.88, 659.25, 783.99, 659.25
        };
        for (int i = 0; i < notes.length; i++) {
            double t = 0.55 + i * 0.34;
            addPianoNote(buf, t, notes[i], 0.72, i % 6 == 0 ? 0.76f : 0.60f);
        }
        // Upward sweeping white-key glissando!
        double[] gliss = {261.63, 293.66, 329.63, 349.23, 392.00, 440.00, 493.88,
                523.25, 587.33, 659.25, 698.46, 783.99, 880.00, 987.77, 1046.50};
        for (int i = 0; i < gliss.length; i++) {
            addPianoNote(buf, 6.85 + i * 0.095, gliss[i], 0.55, 0.52f);
        }
        // Dramatic descending bass chord cadence -> grand triumphant C-major finale!
        double[] finale1 = {220.00, 261.63, 329.63, 440.00};
        double[] finale2 = {196.00, 246.94, 293.66, 392.00};
        double[] finale3 = {130.81, 261.63, 329.63, 392.00, 523.25, 659.25};
        for (double f : finale1) addPianoNote(buf, 8.90, f, 1.15, 0.58f);
        for (double f : finale2) addPianoNote(buf, 10.10, f, 1.15, 0.62f);
        for (double f : finale3) addPianoNote(buf, 11.45, f, 2.80, 0.76f);
    }

    // 3. VIOLIN SERENADE — warm expressive bowed violin phrasing & passionate high flourish
    static void renderViolinSerenade(float[] buf) {
        double[] t1 = {0.45, 2.05, 3.65, 5.15, 6.05, 6.70, 7.35, 8.20, 9.85, 11.40};
        double[] f1 = {392.00, 440.00, 523.25, 587.33, 659.25, 587.33, 523.25, 659.25, 783.99, 1046.50};
        double[] d1 = {1.50, 1.50, 1.40, 0.85, 0.60, 0.60, 0.80, 1.55, 1.50, 2.65};
        for (int i = 0; i < t1.length; i++) {
            addStringChord(buf, t1[i], new double[]{f1[i], f1[i] * 0.5}, d1[i], i >= 8 ? 0.76f : 0.62f);
            addFluteNote(buf, t1[i], f1[i], d1[i] * 0.92, 0.36f);
        }
    }

    // 4. SALSA FIESTA — crisp maraca shaker grooves, bongos/toms, cheerful brass hits & Ole!
    static void renderSalsaFiesta(float[] buf) {
        double dur = buf.length / (double) SAMPLE_RATE_HZ;
        double beat = 0.28;
        int step = 0;
        for (double t = 0.25; t < dur - 1.5; t += beat) {
            addHiHat(buf, t, 0.065, step % 2 == 0 ? 0.56f : 0.34f); // maraca shake!
            if (step % 4 == 0) addTom(buf, t, 155, 0.76f);
            if (step % 4 == 2) addTom(buf, t, 210, 0.70f);
            if (step % 8 == 3 || step % 8 == 6) addStickClick(buf, t, 0.64f); // clave!
            if (step % 8 == 0) {
                double[] ch = (step / 8) % 2 == 0
                        ? new double[]{261.63, 329.63, 392.00, 440.00}
                        : new double[]{293.66, 349.23, 440.00, 523.25};
                addBrassChord(buf, t, ch, 0.38, 0.56f);
            }
            step++;
        }
        // OLE! Final fiesta brass stab!
        addCrashCymbal(buf, dur - 1.75, 1.35, 0.62f);
        addBrassChord(buf, dur - 1.75, new double[]{261.63, 329.63, 392.00, 523.25, 659.25}, 1.50, 0.82f);
    }

    // 5. BASEBALL CRACK — practice swish, tense silence, huge wooden CRACK, crowd roar & fanfare!
    static void renderBaseballCrack(float[] buf) {
        double dur = buf.length / (double) SAMPLE_RATE_HZ;
        // Practice bat whoosh
        addWhoosh(buf, 1.75, 0.26, 480, 1450, 0.68f);
        // Pitch whoosh -> CRACK OF THE BAT!
        addWhoosh(buf, 5.05, 0.22, 620, 1850, 0.72f);
        addStickClick(buf, 5.26, 1.0f);
        addTom(buf, 5.26, 290, 0.92f);
        addClap(buf, 5.26, 0.80f);
        // Ball soaring upward whistle + stadium cheer roar
        addRobotBleep(buf, 5.45, 520, 1180, 1.45, 0.32f);
        addCrowdRoar(buf, 5.65, Math.max(4.5, dur - 7.5), 0.72f);
        // Charge organ/brass home run fanfare!
        double[] chargeT = {10.6, 10.9, 11.2, 11.55, 11.95, 12.40};
        double[] chargeF = {261.63, 329.63, 392.00, 523.25, 392.00, 523.25};
        double[] chargeD = {0.26, 0.26, 0.26, 0.36, 0.30, 1.45};
        for (int i = 0; i < chargeT.length; i++) {
            addBrassChord(buf, chargeT[i], new double[]{chargeF[i], chargeF[i] * 0.5}, chargeD[i], 0.74f);
        }
    }

    // 6. FENCING CLASH — metallic foil rings, quick parry clinks, lunge whoosh & victory chord
    static void renderFencingClash(float[] buf) {
        addBladeClash(buf, 1.95, 0.62f);
        addWhoosh(buf, 3.25, 0.22, 700, 2100, 0.70f);
        addBladeClash(buf, 3.55, 0.82f);
        addWhoosh(buf, 4.95, 0.28, 600, 2200, 0.80f);
        addBladeClash(buf, 5.28, 0.88f);
        addBladeClash(buf, 7.65, 0.78f);
        addBladeClash(buf, 8.20, 0.85f);
        addWhoosh(buf, 9.45, 0.28, 640, 2300, 0.88f);
        addBladeClash(buf, 9.75, 0.96f);
        addBrassChord(buf, 11.65, new double[]{261.63, 329.63, 392.00, 523.25}, 1.95, 0.68f);
    }

    // 7. MAGIC SPARKLE — mysterious swell, wand shimmer arpeggios, hat taps & grand TA-DA!
    static void renderMagicSparkle(float[] buf) {
        addStringChord(buf, 0.40, new double[]{220.00, 261.63, 311.13, 392.00}, 1.85, 0.48f);
        // Swirling magic wand chimes
        double[] sparkle = {523.25, 659.25, 783.99, 987.77, 1174.66, 1318.51, 1567.98};
        for (int i = 0; i < sparkle.length; i++) {
            addMusicBoxNote(buf, 2.00 + i * 0.22, sparkle[i], 0.95, 0.56f);
        }
        // Hat rim taps!
        addStickClick(buf, 5.65, 0.82f);
        addStickClick(buf, 6.75, 0.82f);
        // Pull rabbit rising cascade -> GRAND TA-DA!
        for (int i = 0; i < sparkle.length; i++) {
            addMarimba(buf, 8.65 + i * 0.14, sparkle[i], 0.75, 0.62f);
        }
        addBrassChord(buf, 10.65, new double[]{261.63, 329.63, 392.00, 523.25}, 0.45, 0.74f);
        addBrassChord(buf, 11.20, new double[]{261.63, 329.63, 392.00, 523.25, 659.25}, 2.10, 0.86f);
        addCrashCymbal(buf, 11.20, 1.40, 0.50f);
    }

    // 8. WESTERN DUEL — desert wind whistle, slow standoff bell, sharp dual bang!
    static void renderWesternDuel(float[] buf) {
        // Haunting classic western whistle notes
        addFluteNote(buf, 0.60, 440.00, 0.65, 0.46f);
        addFluteNote(buf, 1.35, 587.33, 0.55, 0.48f);
        addFluteNote(buf, 2.05, 523.25, 0.55, 0.44f);
        addFluteNote(buf, 2.75, 440.00, 0.95, 0.46f);
        addBoxingBell(buf, 4.45, 0.62f); // town clock chime
        // QUICK-DRAW BANG BANG!
        addSnare(buf, 6.55, 1.0f);
        addTom(buf, 6.55, 110, 0.95f);
        addSnare(buf, 7.05, 0.95f);
        addTom(buf, 7.05, 118, 0.90f);
        addSnare(buf, 8.35, 0.85f);
        addSnare(buf, 9.45, 0.85f);
        // Blow smoke gentle whoosh + triumphant western chord
        addWhoosh(buf, 10.65, 0.85, 900, 380, 0.36f);
        addBrassChord(buf, 11.95, new double[]{146.83, 220.00, 293.66, 369.99}, 1.90, 0.66f);
    }

    // 9. TENNIS MATCH — crisp ball pops, athletic swishes, overhead smash & umpire applause
    static void renderTennisMatch(float[] buf) {
        double[] popT = {2.15, 4.25, 6.35, 9.35};
        double[] popF = {520, 490, 540, 680};
        for (int i = 0; i < popT.length; i++) {
            addWhoosh(buf, popT[i] - 0.14, 0.20, 520, 1650, 0.62f);
            addTom(buf, popT[i], popF[i], 0.82f);
            addStickClick(buf, popT[i], 0.72f);
        }
        // Serve toss whistle + applause!
        addRobotBleep(buf, 8.20, 380, 740, 0.55, 0.28f);
        addCrowdRoar(buf, 10.20, 3.30, 0.56f);
    }

    // 10. SOCCER CROWD — referee whistle, diving saves thumps & cheering stadium roar!
    static void renderSoccerCrowd(float[] buf) {
        addWhistle(buf, 0.30, 0.55, 2700, 0.62f);
        addWhoosh(buf, 2.05, 0.28, 420, 1300, 0.78f);
        addTom(buf, 2.25, 115, 0.90f);
        addWhoosh(buf, 4.45, 0.28, 420, 1300, 0.78f);
        addTom(buf, 4.65, 115, 0.90f);
        addWhoosh(buf, 6.75, 0.28, 520, 1600, 0.82f);
        addTom(buf, 6.95, 128, 0.92f);
        addCrowdRoar(buf, 8.40, 4.80, 0.78f);
        addWhistle(buf, 12.10, 0.62, 2650, 0.60f);
    }

    // 11. NINJA STRIKE — bamboo flute vibe, sharp shuriken zips, smoke bomb poof & gong!
    static void renderNinjaStrike(float[] buf) {
        addFluteNote(buf, 0.45, 329.63, 1.35, 0.44f);
        addFluteNote(buf, 1.95, 293.66, 1.25, 0.42f);
        // Triple shuriken throws!
        double[] shT = {4.35, 5.15, 5.95};
        for (double t : shT) {
            addWhoosh(buf, t, 0.18, 950, 2900, 0.88f);
            addBladeClash(buf, t + 0.12, 0.45f);
        }
        // Smoke bomb vanish POOF + bronze gong!
        addWhoosh(buf, 8.55, 0.52, 260, 1100, 0.92f);
        addGong(buf, 8.60, 3.80, 0.72f);
    }

    // 12. DINO ROAR — heavy T-Rex footsteps, snapping chomps & rumbling prehistoric roar!
    static void renderDinoRoar(float[] buf) {
        double[] stepT = {0.45, 1.95, 3.45, 9.55, 11.00};
        for (double t : stepT) {
            addTom(buf, t, 56, 1.0f);
            addKick(buf, t, 0.90f);
        }
        // Chomps!
        addStickClick(buf, 5.05, 0.95f);
        addTom(buf, 5.08, 125, 0.72f);
        addStickClick(buf, 6.05, 0.95f);
        addTom(buf, 6.08, 125, 0.72f);
        // Big rumbling T-Rex roar #1 and #2!
        addDinoRoarBurst(buf, 7.20, 2.00, 0.95f);
        addDinoRoarBurst(buf, 11.70, 1.90, 0.92f);
    }

    // 13. GYM LIFT — chalk claps, heavy barbell clank, straining grunt rise, clang drop & fanfare!
    static void renderGymLift(float[] buf) {
        addClap(buf, 0.65, 0.76f);
        addClap(buf, 1.25, 0.80f);
        // Metallic barbell grip clank
        addBladeClash(buf, 2.85, 0.64f);
        // Rising straining power hum
        addRobotBleep(buf, 4.35, 95, 220, 2.40, 0.50f);
        // PR lockout triumph chord!
        addBrassChord(buf, 7.45, new double[]{196.00, 293.66, 392.00, 493.88, 587.33}, 1.85, 0.82f);
        // Heavy barbell slam bounce!
        addTom(buf, 9.65, 62, 1.0f);
        addBladeClash(buf, 9.66, 0.82f);
        addTom(buf, 10.05, 76, 0.72f);
        // Proud relief applause
        addCrowdRoar(buf, 10.65, 3.10, 0.55f);
    }

    // ---- Extra synthesis helpers ----

    private static void addPianoNote(float[] buf, double startSec, double hz, double durSec, float gain) {
        int s0 = (int) (startSec * SAMPLE_RATE_HZ);
        int len = (int) (durSec * SAMPLE_RATE_HZ);
        for (int i = 0; i < len && s0 + i < buf.length; i++) {
            double t = i / (double) SAMPLE_RATE_HZ;
            double env = Math.min(1.0, t / 0.006) * Math.exp(-t / Math.max(0.18, durSec * 0.45));
            double sig = Math.sin(TWO_PI * hz * t)
                    + 0.46 * Math.sin(TWO_PI * 2.0 * hz * t) * Math.exp(-t * 2.8)
                    + 0.22 * Math.sin(TWO_PI * 3.0 * hz * t) * Math.exp(-t * 5.2);
            buf[s0 + i] += (float) (sig * env * gain * 0.55);
        }
    }

    private static void addBladeClash(float[] buf, double startSec, float gain) {
        int s0 = (int) (startSec * SAMPLE_RATE_HZ);
        int len = (int) (0.55 * SAMPLE_RATE_HZ);
        double[] freqs = {1840.0, 2670.0, 3920.0, 5140.0};
        for (int i = 0; i < len && s0 + i < buf.length; i++) {
            double t = i / (double) SAMPLE_RATE_HZ;
            double sum = 0.0;
            for (int k = 0; k < freqs.length; k++) {
                sum += Math.sin(TWO_PI * freqs[k] * t) * Math.exp(-t * (6.5 + k * 2.8)) / (k + 1.0);
            }
            buf[s0 + i] += (float) (sum * gain * 0.58);
        }
    }

    private static void addCrowdRoar(float[] buf, double startSec, double durSec, float gain) {
        int s0 = (int) (startSec * SAMPLE_RATE_HZ);
        int len = (int) (durSec * SAMPLE_RATE_HZ);
        long seed = 0x33F17AA1L ^ s0;
        double lp = 0.0, bp = 0.0;
        for (int i = 0; i < len && s0 + i < buf.length; i++) {
            double t = i / (double) SAMPLE_RATE_HZ;
            double env = Math.min(1.0, t / 0.45) * Math.min(1.0, (durSec - t) / 0.75);
            seed = seed * 6364136223846793005L + 1442695040888963407L;
            double white = ((seed >>> 33) / (double) (1L << 31)) - 1.0;
            lp += 0.30 * (white - lp);
            bp += 0.08 * (lp - bp);
            buf[s0 + i] += (float) ((lp - bp) * env * gain * 0.90);
        }
    }

    private static void addDinoRoarBurst(float[] buf, double startSec, double durSec, float gain) {
        int s0 = (int) (startSec * SAMPLE_RATE_HZ);
        int len = (int) (durSec * SAMPLE_RATE_HZ);
        long seed = 0xD190BEEFL ^ s0;
        double phase = 0.0, lp = 0.0;
        for (int i = 0; i < len && s0 + i < buf.length; i++) {
            double u = i / (double) Math.max(1, len);
            double env = Math.min(1.0, u / 0.12) * Math.min(1.0, (1.0 - u) / 0.28);
            double f = 148.0 - 62.0 * u + 12.0 * Math.sin(TWO_PI * 19.0 * (i / (double) SAMPLE_RATE_HZ));
            phase += TWO_PI * f / SAMPLE_RATE_HZ;
            seed = seed * 6364136223846793005L + 1L;
            double n = ((seed >>> 33) / (double) (1L << 31)) - 1.0;
            lp += 0.18 * (n - lp);
            double growl = Math.tanh(2.4 * (Math.sin(phase) + 0.65 * Math.sin(1.5 * phase) + lp * 1.4));
            buf[s0 + i] += (float) (growl * env * gain * 0.72);
        }
    }
}
