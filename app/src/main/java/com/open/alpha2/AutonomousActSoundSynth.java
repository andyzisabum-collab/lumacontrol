package com.open.alpha2;

import com.open.alpha2.AutonomousLifeRepertoire.LivelyAct;
import com.open.alpha2.AutonomousLifeRepertoire.SoundCue;

/**
 * Pure-Java procedural 16 kHz 16-bit mono PCM synthesizer for Alpha2's Autonomous Life acts.
 *
 * <p>Generates unmistakable, musical/foley soundscapes ONLY for acts where sound is naturally
 * presumed (drums, electric guitar, orchestra, boxing bell/whooshes, karate taiko/gong,
 * cheerleader whistle/claps, ballet music box, Broadway applause, royal bugle, funk groove,
 * robot electro-pop, superhero fanfare, singing bowl, peekaboo chimes). Returns {@code null}
 * for quiet/silent acts ({@link SoundCue#NONE}).</p>
 *
 * <p>Zero Android framework imports so this class is directly unit-testable on standard JVM.</p>
 */
public final class AutonomousActSoundSynth {

    /** Matches Alpha2 hardware-verified AudioTrack STREAM_MUSIC sample rate (AudioPlaybackController). */
    public static final int SAMPLE_RATE_HZ = 16000;

    private static final double TWO_PI = 2.0 * Math.PI;

    private AutonomousActSoundSynth() {}

    /**
     * Synthesizes a 16-bit signed little-endian mono PCM soundtrack for {@code act},
     * or returns {@code null} if {@code act} is silent ({@link SoundCue#NONE}).
     */
    public static byte[] synthesize(LivelyAct act, int durationMs) {
        if (act == null || !act.hasSound()) return null;
        return synthesizeCue(act.soundCue, durationMs);
    }

    /**
     * Synthesizes PCM for a specific {@link SoundCue} over {@code durationMs}.
     */
    public static byte[] synthesizeCue(SoundCue cue, int durationMs) {
        if (cue == null || cue == SoundCue.NONE) return null;
        int clampedMs = Math.max(2000, Math.min(20000, durationMs));
        int totalSamples = (int) ((long) SAMPLE_RATE_HZ * clampedMs / 1000L);
        float[] buf = new float[totalSamples];

        switch (cue) {
            case ROCK_DRUM_SOLO:      renderRockDrumSolo(buf); break;
            case ROCK_GUITAR_RIFF:    renderRockGuitarRiff(buf); break;
            case ORCHESTRA_SYMPHONY:  renderOrchestraSymphony(buf); break;
            case BOXING_COMBO:        renderBoxingCombo(buf); break;
            case KARATE_KATA:         renderKarateKata(buf); break;
            case FUNK_GROOVE:         renderFunkGroove(buf); break;
            case HERO_FANFARE:        renderHeroFanfare(buf); break;
            case PEEKABOO_CHIMES:     renderPeekabooChimes(buf); break;
            case THEATER_APPLAUSE:    renderTheaterApplause(buf); break;
            case ZEN_SINGING_BOWL:    renderZenSingingBowl(buf); break;
            case ROBOT_ELECTRO:       renderRobotElectro(buf); break;
            case BALLET_WALTZ:        renderBalletWaltz(buf); break;
            case CHEER_STADIUM:       renderCheerStadium(buf); break;
            case ROYAL_BUGLE:         renderRoyalBugle(buf); break;
            case DJ_TURNTABLE:        AutonomousActSoundSynthExtra.renderDjTurntable(buf); break;
            case PIANO_CONCERTO:      AutonomousActSoundSynthExtra.renderPianoConcerto(buf); break;
            case VIOLIN_SERENADE:     AutonomousActSoundSynthExtra.renderViolinSerenade(buf); break;
            case SALSA_FIESTA:        AutonomousActSoundSynthExtra.renderSalsaFiesta(buf); break;
            case BASEBALL_CRACK:      AutonomousActSoundSynthExtra.renderBaseballCrack(buf); break;
            case FENCING_CLASH:       AutonomousActSoundSynthExtra.renderFencingClash(buf); break;
            case MAGIC_SPARKLE:       AutonomousActSoundSynthExtra.renderMagicSparkle(buf); break;
            case WESTERN_DUEL:        AutonomousActSoundSynthExtra.renderWesternDuel(buf); break;
            case TENNIS_MATCH:        AutonomousActSoundSynthExtra.renderTennisMatch(buf); break;
            case SOCCER_CROWD:        AutonomousActSoundSynthExtra.renderSoccerCrowd(buf); break;
            case NINJA_STRIKE:        AutonomousActSoundSynthExtra.renderNinjaStrike(buf); break;
            case DINO_ROAR:           AutonomousActSoundSynthExtra.renderDinoRoar(buf); break;
            case GYM_LIFT:            AutonomousActSoundSynthExtra.renderGymLift(buf); break;
            case NONE:
            default:
                return null;
        }

        return finalizeToPcm16(buf);
    }

    // =========================================================================================
    // 1. ROCK DRUM SOLO (count-in clicks, rock groove, crash, tom fill, snare roll, big crash!)
    // =========================================================================================
    private static void renderRockDrumSolo(float[] buf) {
        double dur = buf.length / (double) SAMPLE_RATE_HZ;
        // Count-in drumstick clicks: 1 - 2 - 3 - 4!
        addStickClick(buf, 0.25, 0.70f);
        addStickClick(buf, 0.70, 0.75f);
        addStickClick(buf, 1.15, 0.78f);
        addStickClick(buf, 1.60, 0.85f);

        // Main driving rock beat groove (1.9s .. 5.2s)
        double t = 1.90;
        int step = 0;
        while (t < 5.05 && t < dur - 0.3) {
            if (step % 2 == 0) {
                addKick(buf, t, 0.95f);
                addHiHat(buf, t, 0.06, 0.35f);
            } else {
                addSnare(buf, t, 0.88f);
                addHiHat(buf, t, 0.08, 0.38f);
            }
            addHiHat(buf, t + 0.22, 0.05, 0.24f);
            t += 0.44;
            step++;
        }

        // Overhead Crash #1 (~5.15s)
        addKick(buf, 5.15, 0.95f);
        addCrashCymbal(buf, 5.15, 1.25, 0.75f);

        // Descending rack-tom -> mid-tom -> floor-tom fill (6.0s .. 8.0s)
        double[] tomTimes = {6.05, 6.32, 6.58, 6.86, 7.14, 7.42, 7.72};
        double[] tomFreqs = {210, 195, 168, 156, 128, 118, 96};
        for (int i = 0; i < tomTimes.length; i++) {
            addTom(buf, tomTimes[i], tomFreqs[i], 0.85f);
        }

        // Accelerating snare roll crescendo (8.15s .. 10.65s)
        double rt = 8.15;
        double gap = 0.16;
        int rollIdx = 0;
        while (rt < 10.65 && rt < dur - 1.0) {
            float gain = (float) (0.35 + 0.55 * ((rt - 8.15) / 2.5));
            addSnare(buf, rt, gain * (rollIdx % 2 == 0 ? 1.0f : 0.86f));
            rt += gap;
            gap = Math.max(0.075, gap * 0.94);
            rollIdx++;
        }

        // Final explosive tom cascade -> GIANT DOUBLE CRASH FINALE!
        addTom(buf, 10.85, 195, 0.90f);
        addTom(buf, 11.15, 150, 0.92f);
        addTom(buf, 11.45, 108, 0.95f);
        addKick(buf, 11.80, 1.0f);
        addSnare(buf, 11.80, 0.85f);
        addCrashCymbal(buf, 11.80, 1.60, 0.85f);

        addKick(buf, 12.60, 1.0f);
        addCrashCymbal(buf, 12.60, 2.10, 0.95f);
    }

    // =========================================================================================
    // 2. ROCK GUITAR RIFF (crunchy power chords, pentatonic riff, high solo, windmill smash!)
    // =========================================================================================
    private static void renderRockGuitarRiff(float[] buf) {
        // Opening power chord smash (E2 + B2 + E3)
        addPowerChord(buf, 0.45, 82.41, 0.85, 0.78f);

        // Classic pentatonic rock riff (E - G - A - E - G - Bb - A!)
        double[] riffT = {1.35, 1.78, 2.20, 2.66, 3.08, 3.50, 3.85, 4.30};
        double[] riffF = {82.41, 98.00, 110.00, 82.41, 98.00, 116.54, 110.00, 82.41};
        double[] riffD = {0.38, 0.36, 0.40, 0.38, 0.36, 0.30, 0.40, 0.55};
        for (int i = 0; i < riffT.length; i++) {
            addPowerChord(buf, riffT[i], riffF[i], riffD[i], 0.76f);
        }

        // Mid-neck driving chugs (A -> B -> C -> B)
        double[] chugT = {5.00, 5.42, 5.84, 6.26, 6.68, 7.10};
        double[] chugF = {110.00, 110.00, 123.47, 130.81, 123.47, 110.00};
        for (int i = 0; i < chugT.length; i++) {
            addPowerChord(buf, chugT[i], chugF[i], 0.38, 0.78f);
        }

        // High-fret rock shred solo with expressive vibrato & pitch bend!
        double[] soloT = {7.65, 8.02, 8.38, 8.74, 9.10, 9.48, 9.90};
        double[] soloF = {329.63, 392.00, 440.00, 493.88, 587.33, 659.25, 659.25};
        double[] soloD = {0.34, 0.34, 0.34, 0.34, 0.36, 0.38, 0.95};
        for (int i = 0; i < soloT.length; i++) {
            addLeadGuitarNote(buf, soloT[i], soloF[i], soloD[i], i == soloT.length - 1, 0.72f);
        }

        // Windmill #1 power chord smash
        addPowerChord(buf, 11.05, 110.00, 0.85, 0.85f);
        // Outro riff
        addPowerChord(buf, 11.98, 98.00, 0.36, 0.78f);
        addPowerChord(buf, 12.38, 110.00, 0.36, 0.82f);
        // GRAND FINALE WINDMILL POWER CHORD!
        addPowerChord(buf, 12.82, 82.41, 2.05, 0.95f);
        addLeadGuitarNote(buf, 12.85, 329.63, 1.95, true, 0.42f);
    }

    // =========================================================================================
    // 3. ORCHESTRA SYMPHONY (3/4 strings waltz, flute left cue, brass right cue, grand crescendo!)
    // =========================================================================================
    private static void renderOrchestraSymphony(float[] buf) {
        // Opening poised chord
        addStringChord(buf, 0.20, new double[]{261.63, 329.63, 392.00}, 0.95, 0.42f);

        // Two bars of graceful 3/4 waltz (C major -> G7 -> C major)
        double[] waltzBass = {130.81, 196.00, 196.00, 146.83, 196.00, 196.00};
        double[] waltzMel  = {523.25, 392.00, 440.00, 493.88, 392.00, 523.25};
        for (int i = 0; i < 6; i++) {
            double t = 1.20 + i * 0.60;
            addStringChord(buf, t, new double[]{waltzBass[i], waltzBass[i] * 2.0, waltzMel[i]}, 0.56,
                    i % 3 == 0 ? 0.52f : 0.36f);
        }

        // Left Cue: Gentle woodwind/flute soaring phrase (4.9s .. 6.9s)
        double[] flT = {4.95, 5.45, 5.95, 6.40};
        double[] flF = {523.25, 587.33, 659.25, 783.99};
        for (int i = 0; i < flT.length; i++) {
            addFluteNote(buf, flT[i], flF[i], 0.55, 0.45f);
        }
        addStringChord(buf, 4.95, new double[]{220.00, 261.63, 329.63}, 1.95, 0.35f);

        // Right Cue: Majestic brass horn answer (7.0s .. 9.2s)
        addBrassChord(buf, 7.05, new double[]{174.61, 261.63, 349.23, 440.00}, 0.95, 0.62f);
        addBrassChord(buf, 8.05, new double[]{196.00, 293.66, 392.00, 493.88}, 1.05, 0.68f);

        // Grand crescendo build + timpani + triumphant C-major finale!
        addTom(buf, 9.30, 98.0, 0.62f);
        addStringChord(buf, 9.30, new double[]{174.61, 220.00, 261.63, 349.23}, 1.35, 0.58f);
        addTom(buf, 10.65, 110.0, 0.72f);
        addBrassChord(buf, 10.65, new double[]{196.00, 246.94, 293.66, 392.00}, 1.30, 0.72f);
        // Fortissimo climax hold + crisp cutoff!
        addTom(buf, 12.00, 130.8, 0.85f);
        addBrassChord(buf, 12.00, new double[]{130.81, 261.63, 329.63, 392.00, 523.25}, 2.10, 0.82f);
        addStringChord(buf, 12.00, new double[]{523.25, 659.25, 783.99}, 2.10, 0.50f);
    }

    // =========================================================================================
    // 4. BOXING COMBO (ring bell ding-ding, crisp punch whooshes synced to combos, victory bell!)
    // =========================================================================================
    private static void renderBoxingCombo(float[] buf) {
        // Opening ring bell: DING-DING!
        addBoxingBell(buf, 0.15, 0.78f);
        addBoxingBell(buf, 0.52, 0.74f);

        // Combo 1: Jab - Jab - Power Cross!
        addWhoosh(buf, 2.35, 0.22, 620, 1550, 0.72f);
        addWhoosh(buf, 3.12, 0.22, 640, 1650, 0.75f);
        addWhoosh(buf, 3.92, 0.30, 420, 1250, 0.92f);

        // Slip/weave subtle breath whooshes
        addWhoosh(buf, 4.90, 0.24, 340, 720, 0.35f);
        addWhoosh(buf, 5.45, 0.24, 340, 720, 0.35f);

        // Combo 2: Left Hook + Right Uppercut!
        addWhoosh(buf, 6.08, 0.28, 450, 1400, 0.88f);
        addWhoosh(buf, 7.12, 0.34, 360, 1750, 0.96f);

        // Rapid speed flurry! L - R - L - R - Hook!
        addWhoosh(buf, 8.20, 0.20, 680, 1700, 0.78f);
        addWhoosh(buf, 8.62, 0.20, 600, 1550, 0.82f);
        addWhoosh(buf, 9.08, 0.20, 680, 1700, 0.82f);
        addWhoosh(buf, 9.56, 0.24, 520, 1450, 0.90f);
        addWhoosh(buf, 10.18, 0.30, 420, 1650, 0.95f);

        // Victory triple bell! DING-DING-DING!
        addBoxingBell(buf, 11.75, 0.80f);
        addBoxingBell(buf, 12.15, 0.82f);
        addBoxingBell(buf, 12.55, 0.88f);
    }

    // =========================================================================================
    // 5. KARATE KATA (taiko strikes, martial arts whooshes on blocks/punches/chops, KIAI gong!)
    // =========================================================================================
    private static void renderKarateKata(float[] buf) {
        // Opening respectful woodblock + taiko
        addStickClick(buf, 0.35, 0.65f);
        addTom(buf, 1.35, 115, 0.82f);

        // Sequence 1: Rising Block R -> Reverse Punch L
        addWhoosh(buf, 2.05, 0.26, 480, 1600, 0.78f);
        addTom(buf, 2.08, 130, 0.65f);
        addWhoosh(buf, 2.90, 0.26, 520, 1850, 0.90f);
        addTom(buf, 2.92, 95, 0.85f);

        // Sequence 2: Rising Block L -> Reverse Punch R
        addWhoosh(buf, 4.45, 0.26, 480, 1600, 0.78f);
        addTom(buf, 4.48, 130, 0.65f);
        addWhoosh(buf, 5.30, 0.26, 520, 1850, 0.90f);
        addTom(buf, 5.32, 95, 0.85f);

        // Sequence 3: Shuto knife-hand chops R & L!
        addWhoosh(buf, 6.85, 0.24, 720, 2100, 0.85f);
        addStickClick(buf, 6.90, 0.72f);
        addWhoosh(buf, 7.70, 0.24, 720, 2100, 0.85f);
        addStickClick(buf, 7.75, 0.72f);

        // Overhead X-Block + KIAI Double Thrust + Ceremonial Bronze Gong!
        addTom(buf, 9.20, 110, 0.88f);
        addWhoosh(buf, 9.22, 0.28, 420, 1450, 0.80f);

        addWhoosh(buf, 10.65, 0.32, 380, 1950, 0.96f);
        addTom(buf, 10.68, 86, 0.98f);
        addGong(buf, 10.70, 3.20, 0.78f);
    }

    // =========================================================================================
    // 6. FUNK GROOVE (upbeat disco/funk synth bass, claps, bright funky chords!)
    // =========================================================================================
    private static void renderFunkGroove(float[] buf) {
        double dur = buf.length / (double) SAMPLE_RATE_HZ;
        // 116 BPM upbeat funk groove (~0.517s per beat)
        double beat = 0.52;
        double[] bassLine = {110.00, 110.00, 130.81, 146.83, 164.81, 146.83, 130.81, 98.00};
        double[][] chords = {
                {220.00, 261.63, 329.63, 392.00},
                {261.63, 329.63, 392.00, 493.88},
                {293.66, 349.23, 440.00, 523.25},
                {196.00, 246.94, 293.66, 392.00}
        };
        int idx = 0;
        for (double t = 0.25; t < dur - 1.1; t += beat) {
            if (idx % 2 == 0) {
                addKick(buf, t, 0.82f);
            } else {
                addClap(buf, t, 0.72f);
            }
            addHiHat(buf, t + beat * 0.5, 0.05, 0.26f);
            addFunkBass(buf, t, bassLine[idx % bassLine.length], beat * 0.72, 0.62f);
            if (idx % 2 == 1) {
                addSynthChord(buf, t, chords[(idx / 2) % chords.length], 0.26, 0.42f);
            }
            idx++;
        }
        // Bright funky final chord + clap!
        addSynthChord(buf, dur - 1.25, new double[]{220.00, 277.18, 329.63, 440.00, 554.37}, 1.05, 0.65f);
        addCrashCymbal(buf, dur - 1.25, 0.95, 0.45f);
    }

    // =========================================================================================
    // 7. HERO FANFARE (triumphant superhero brass theme + snare swells!)
    // =========================================================================================
    private static void renderHeroFanfare(float[] buf) {
        // Heroic landing thump
        addTom(buf, 0.35, 78, 0.95f);
        addBrassChord(buf, 0.40, new double[]{130.81, 196.00, 261.63}, 1.15, 0.58f);

        // Rising superhero motif: C - G - C - D - E!
        double[] t1 = {1.80, 2.25, 2.75, 3.60, 4.10};
        double[] f1 = {261.63, 392.00, 523.25, 587.33, 659.25};
        double[] d1 = {0.40, 0.42, 0.78, 0.44, 1.30};
        for (int i = 0; i < t1.length; i++) {
            addBrassChord(buf, t1[i], new double[]{f1[i] * 0.5, f1[i]}, d1[i], 0.68f);
        }

        // Cape sweep grand swell (5.7s .. 7.4s)
        addBrassChord(buf, 5.75, new double[]{174.61, 261.63, 349.23, 523.25}, 1.55, 0.68f);

        // Skyward fist #1 & #2 heroic fifth leaps!
        addSnare(buf, 7.60, 0.55f);
        addSnare(buf, 7.82, 0.65f);
        addBrassChord(buf, 8.05, new double[]{196.00, 293.66, 392.00, 587.33}, 1.45, 0.74f);
        addBrassChord(buf, 9.85, new double[]{220.00, 329.63, 440.00, 659.25}, 1.45, 0.76f);

        // Grand victorious finale chord!
        addTom(buf, 11.60, 92, 0.82f);
        addCrashCymbal(buf, 11.62, 1.85, 0.52f);
        addBrassChord(buf, 11.62, new double[]{130.81, 261.63, 329.63, 392.00, 523.25}, 2.45, 0.85f);
    }

    // =========================================================================================
    // 8. PEEKABOO CHIMES (playful tiptoe notes while hiding + bright marimba "Peek-a-BOO!")
    // =========================================================================================
    private static void renderPeekabooChimes(float[] buf) {
        // Round 1: sneaky tiptoes -> POP "Peek-a-boo!"
        addMarimba(buf, 0.65, 392.00, 0.25, 0.45f);
        addMarimba(buf, 1.15, 440.00, 0.25, 0.45f);
        addMarimba(buf, 1.65, 493.88, 0.25, 0.48f);
        // Peek-a-BOO! (ascending sparkle)
        addMarimba(buf, 2.25, 523.25, 0.35, 0.72f);
        addMarimba(buf, 2.45, 659.25, 0.35, 0.76f);
        addMarimba(buf, 2.66, 783.99, 0.55, 0.82f);
        addMarimba(buf, 2.86, 1046.50, 0.70, 0.76f);

        // Round 2: hide -> single-eye Right peek -> hide -> single-eye Left peek!
        addMarimba(buf, 4.10, 392.00, 0.25, 0.44f);
        addMarimba(buf, 4.65, 587.33, 0.35, 0.68f);
        addMarimba(buf, 4.88, 783.99, 0.50, 0.72f);

        addMarimba(buf, 6.00, 440.00, 0.25, 0.44f);
        addMarimba(buf, 6.55, 659.25, 0.35, 0.68f);
        addMarimba(buf, 6.78, 880.00, 0.50, 0.72f);

        // Round 3: suspenseful tiptoes -> HUGE joyful surprise cascade!
        addMarimba(buf, 8.15, 392.00, 0.24, 0.45f);
        addMarimba(buf, 8.65, 440.00, 0.24, 0.48f);
        addMarimba(buf, 9.15, 493.88, 0.24, 0.52f);
        addMarimba(buf, 9.65, 523.25, 0.24, 0.55f);

        // HUGE PEEKABOO TA-DA!
        double[] tada = {523.25, 659.25, 783.99, 1046.50, 1318.51};
        for (int i = 0; i < tada.length; i++) {
            addMarimba(buf, 10.25 + i * 0.14, tada[i], 0.85, 0.82f);
        }
        // Happy giggle bounce chimes
        addMarimba(buf, 12.10, 783.99, 0.35, 0.62f);
        addMarimba(buf, 12.38, 659.25, 0.35, 0.58f);
        addMarimba(buf, 12.66, 1046.50, 0.75, 0.68f);
    }

    // =========================================================================================
    // 9. THEATER APPLAUSE (warm Broadway audience applause + curtain-call grand chord!)
    // =========================================================================================
    private static void renderTheaterApplause(float[] buf) {
        double dur = buf.length / (double) SAMPLE_RATE_HZ;
        // Grand opening Broadway curtain chord
        addBrassChord(buf, 0.25, new double[]{261.63, 329.63, 392.00, 523.25}, 1.35, 0.58f);

        // Warm theater crowd applause throughout both curtain bows!
        long seed = 0x5A17BEEFL;
        int n = buf.length;
        double lp = 0.0, bp = 0.0;
        for (int i = 0; i < n; i++) {
            double t = i / (double) SAMPLE_RATE_HZ;
            // Swell up on bow #1, sustain through audience thank-yous, swell BIG on encore bow!
            double env = 0.0;
            if (t > 1.0 && t < dur - 0.9) {
                double fadeIn = Math.min(1.0, (t - 1.0) / 1.2);
                double fadeOut = Math.min(1.0, (dur - 0.9 - t) / 1.5);
                double wave = 0.75 + 0.25 * Math.sin(TWO_PI * 0.22 * t);
                env = fadeIn * fadeOut * wave;
            }
            seed = seed * 6364136223846793005L + 1442695040888963407L;
            double white = ((seed >>> 33) / (double) (1L << 31)) - 1.0;
            // Bandpass 700..2600 Hz for natural hand-clap crowd texture
            lp += 0.38 * (white - lp);
            bp += 0.14 * (lp - bp);
            double clapTex = (lp - bp);
            // Random individual close claps popping out of the crowd
            double micro = 0.65 + 0.35 * Math.sin(TWO_PI * 9.5 * t) * Math.sin(TWO_PI * 14.3 * t);
            buf[i] += (float) (clapTex * env * micro * 0.82);
        }

        // Individual bright crowd clap accents + Encore finale Broadway chord!
        for (double ct = 1.8; ct < dur - 1.8; ct += 0.31) {
            addClap(buf, ct, 0.26f);
        }
        addStringChord(buf, 10.60, new double[]{196.00, 293.66, 392.00, 493.88}, 1.35, 0.50f);
        addBrassChord(buf, 11.95, new double[]{130.81, 261.63, 329.63, 392.00, 523.25}, 1.95, 0.64f);
    }

    // =========================================================================================
    // 10. ZEN SINGING BOWL (pure serene Tibetan bowl harmonics + gentle wind-chime shimmer!)
    // =========================================================================================
    private static void renderZenSingingBowl(float[] buf) {
        // Cycle 1 singing bowl strike (resonant 216 Hz + golden overtones)
        addSingingBowl(buf, 0.40, 216.0, 6.20, 0.72f);
        addMarimba(buf, 2.60, 864.0, 1.20, 0.24f);
        addMarimba(buf, 3.10, 1080.0, 1.20, 0.20f);

        // Cycle 2 singing bowl strike (harmonious 256 Hz + overtones)
        addSingingBowl(buf, 6.80, 256.0, 6.50, 0.76f);
        addMarimba(buf, 9.10, 1024.0, 1.30, 0.24f);
        addMarimba(buf, 9.65, 1280.0, 1.30, 0.20f);

        // Final gentle namaste harmonic chime
        addSingingBowl(buf, 12.20, 324.0, 2.80, 0.48f);
    }

    // =========================================================================================
    // 11. ROBOT ELECTRO (retro pop-lock ticks, electro synth stabs, power-down glitch & reboot!)
    // =========================================================================================
    private static void renderRobotElectro(float[] buf) {
        // Mechanical boot & head tick bleeps
        addRobotBleep(buf, 0.30, 440, 660, 0.18, 0.60f);
        addRobotBleep(buf, 1.15, 587, 587, 0.14, 0.56f);
        addRobotBleep(buf, 1.80, 440, 440, 0.14, 0.56f);
        addRobotBleep(buf, 2.45, 523, 523, 0.14, 0.58f);

        // Isolation & T-Bar electro-pop beats!
        double[] beatT = {3.10, 3.80, 4.55, 5.35, 6.15, 6.95, 7.75, 8.55, 9.35};
        double[] noteF = {220, 261.63, 329.63, 220, 196, 220, 261.63, 329.63, 440};
        for (int i = 0; i < beatT.length; i++) {
            addKick(buf, beatT[i], 0.72f);
            addSnare(buf, beatT[i] + 0.36, 0.48f);
            addRobotSynthStab(buf, beatT[i], noteF[i], 0.28, 0.62f);
            addStickClick(buf, beatT[i] + 0.18, 0.36f);
        }

        // Power-down glitch descending pitch sweeps!
        addRobotBleep(buf, 10.25, 460, 210, 0.42, 0.70f);
        addRobotBleep(buf, 10.95, 220, 92, 0.55, 0.72f);

        // Instant REBOOT power-up rising synth sweep + lock chord!
        addRobotBleep(buf, 11.95, 160, 880, 0.46, 0.78f);
        addRobotSynthStab(buf, 12.45, 440, 0.65, 0.72f);
        addRobotBleep(buf, 13.40, 660, 880, 0.25, 0.60f);
    }

    // =========================================================================================
    // 12. BALLET WALTZ (delicate classical 3/4 celesta / music-box waltz!)
    // =========================================================================================
    private static void renderBalletWaltz(float[] buf) {
        // Gentle 3/4 classical waltz in C major / A minor (beat = 0.48s)
        double beat = 0.48;
        // 30 beats (~14.4s)
        double[] melody = {
                523.25, 659.25, 783.99,  1046.50, 987.77, 880.00,
                783.99, 659.25, 587.33,   523.25, 587.33, 659.25,
                698.46, 880.00, 1046.50,  987.77, 783.99, 659.25,
                587.33, 659.25, 783.99,   659.25, 587.33, 523.25,
                659.25, 783.99, 1046.50,  783.99, 659.25, 523.25
        };
        double[] bass = {
                261.63, 329.63, 392.00,  220.00, 329.63, 392.00,
                196.00, 293.66, 392.00,  261.63, 329.63, 392.00,
                174.61, 261.63, 349.23,  196.00, 293.66, 392.00,
                220.00, 261.63, 329.63,  196.00, 293.66, 392.00,
                261.63, 329.63, 392.00,  261.63, 329.63, 261.63
        };
        for (int i = 0; i < melody.length; i++) {
            double t = 0.30 + i * beat;
            if (t > (buf.length / (double) SAMPLE_RATE_HZ) - 0.6) break;
            addMusicBoxNote(buf, t, melody[i], 0.95, i % 3 == 0 ? 0.64f : 0.48f);
            addMusicBoxNote(buf, t, bass[i], 0.70, i % 3 == 0 ? 0.40f : 0.25f);
        }
    }

    // =========================================================================================
    // 13. CHEER STADIUM (coach whistle, stomp-stomp-CLAP rhythm, pep-band brass cheer!)
    // =========================================================================================
    private static void renderCheerStadium(float[] buf) {
        // Opening stadium coach whistle!
        addWhistle(buf, 0.20, 0.62, 2650, 0.62f);

        // Upbeat pep-band cheer fanfare #1 (High-V, Low-V, Diagonals!)
        addBrassChord(buf, 1.00, new double[]{261.63, 329.63, 392.00}, 0.45, 0.62f);
        addBrassChord(buf, 1.65, new double[]{329.63, 392.00, 523.25}, 0.45, 0.66f);
        addBrassChord(buf, 2.35, new double[]{349.23, 440.00, 523.25}, 0.55, 0.68f);
        addBrassChord(buf, 3.10, new double[]{392.00, 493.88, 587.33}, 0.65, 0.70f);

        // Iconic STOMP-STOMP-CLAP! stadium cheer pattern (4.1s .. 11.4s)
        double t = 4.10;
        for (int bar = 0; bar < 5; bar++) {
            addKick(buf, t, 0.92f);
            addKick(buf, t + 0.34, 0.92f);
            addClap(buf, t + 0.70, 0.90f);
            addSnare(buf, t + 0.70, 0.45f);
            if (bar % 2 == 1) {
                addBrassChord(buf, t + 0.70, new double[]{261.63, 392.00, 523.25}, 0.42, 0.55f);
            }
            t += 1.40;
        }

        // Pom-pom whistle & grand victorious cheer fanfare!
        addWhistle(buf, 11.20, 0.48, 2800, 0.60f);
        addKick(buf, 11.95, 0.95f);
        addClap(buf, 11.95, 0.85f);
        addBrassChord(buf, 12.10, new double[]{261.63, 329.63, 392.00, 523.25}, 0.48, 0.74f);
        addBrassChord(buf, 12.68, new double[]{261.63, 329.63, 392.00, 523.25, 659.25}, 1.55, 0.82f);
    }

    // =========================================================================================
    // 14. ROYAL BUGLE (crisp ceremonial bugle salute + formal snare drum cadence!)
    // =========================================================================================
    private static void renderRoyalBugle(float[] buf) {
        // Ceremonial snare roll to attention
        for (int i = 0; i < 8; i++) {
            addSnare(buf, 0.25 + i * 0.11, 0.42f + i * 0.04f);
        }

        // Authentic harmonic-series Royal Bugle Salute call (C4 - E4 - G4 - C5!)
        double[] bugT = {1.30, 1.65, 2.00, 2.40, 3.45, 3.85, 4.25, 4.70, 5.85, 6.25, 6.65, 7.15};
        double[] bugF = {261.63, 329.63, 392.00, 523.25, 392.00, 523.25, 392.00, 329.63, 261.63, 392.00, 523.25, 659.25};
        double[] bugD = {0.30, 0.30, 0.34, 0.92, 0.34, 0.34, 0.38, 0.95, 0.34, 0.34, 0.42, 1.35};
        for (int i = 0; i < bugT.length; i++) {
            addBrassChord(buf, bugT[i], new double[]{bugF[i]}, bugD[i], 0.76f);
        }

        // Warm royal welcome chord & dignified finish
        addBrassChord(buf, 9.00, new double[]{196.00, 293.66, 392.00, 493.88}, 1.55, 0.65f);
        addBrassChord(buf, 10.65, new double[]{130.81, 261.63, 329.63, 392.00, 523.25}, 2.40, 0.78f);
        addTom(buf, 10.65, 110, 0.72f);
        addSnare(buf, 13.20, 0.65f);
    }

    // =========================================================================================
    // Synthesis Primitives (all pure math, fast & zero heap churn)
    // =========================================================================================

    static void addKick(float[] buf, double startSec, float gain) {
        int s0 = (int) (startSec * SAMPLE_RATE_HZ);
        int len = (int) (0.22 * SAMPLE_RATE_HZ);
        double phase = 0.0;
        for (int i = 0; i < len && s0 + i < buf.length; i++) {
            double t = i / (double) SAMPLE_RATE_HZ;
            double freq = 46.0 + 130.0 * Math.exp(-t * 32.0);
            phase += TWO_PI * freq / SAMPLE_RATE_HZ;
            double env = Math.exp(-t * 16.0);
            buf[s0 + i] += (float) (Math.sin(phase) * env * gain);
        }
    }

    static void addSnare(float[] buf, double startSec, float gain) {
        int s0 = (int) (startSec * SAMPLE_RATE_HZ);
        int len = (int) (0.19 * SAMPLE_RATE_HZ);
        long rng = 0x123456789L ^ (s0 * 2654435761L);
        double phase = 0.0;
        double prev = 0.0;
        for (int i = 0; i < len && s0 + i < buf.length; i++) {
            double t = i / (double) SAMPLE_RATE_HZ;
            phase += TWO_PI * (185.0 - 55.0 * Math.min(1.0, t * 25.0)) / SAMPLE_RATE_HZ;
            rng = rng * 6364136223846793005L + 1L;
            double n = ((rng >>> 33) / (double) (1L << 31)) - 1.0;
            double hp = n - 0.6 * prev;
            prev = n;
            double body = Math.sin(phase) * Math.exp(-t * 28.0) * 0.55;
            double wire = hp * Math.exp(-t * 22.0) * 0.78;
            buf[s0 + i] += (float) ((body + wire) * gain);
        }
    }

    static void addHiHat(float[] buf, double startSec, double durSec, float gain) {
        int s0 = (int) (startSec * SAMPLE_RATE_HZ);
        int len = (int) (durSec * SAMPLE_RATE_HZ);
        long rng = 0xCAFEBABEL ^ (s0 * 1103515245L);
        double prev = 0.0;
        for (int i = 0; i < len && s0 + i < buf.length; i++) {
            double t = i / (double) SAMPLE_RATE_HZ;
            rng = rng * 6364136223846793005L + 1L;
            double n = ((rng >>> 33) / (double) (1L << 31)) - 1.0;
            double hp = n - prev;
            prev = n;
            double env = Math.exp(-t / Math.max(0.015, durSec * 0.35));
            buf[s0 + i] += (float) (hp * env * gain * 0.65);
        }
    }

    static void addCrashCymbal(float[] buf, double startSec, double durSec, float gain) {
        int s0 = (int) (startSec * SAMPLE_RATE_HZ);
        int len = (int) (durSec * SAMPLE_RATE_HZ);
        long rng = 0xDEADBEEFL ^ (s0 * 997L);
        double prev = 0.0;
        for (int i = 0; i < len && s0 + i < buf.length; i++) {
            double t = i / (double) SAMPLE_RATE_HZ;
            rng = rng * 6364136223846793005L + 1L;
            double n = ((rng >>> 33) / (double) (1L << 31)) - 1.0;
            double hp = n - 0.85 * prev;
            prev = n;
            // Metallic shimmer partials
            double metal = 0.22 * (Math.sin(TWO_PI * 3180 * t) + Math.sin(TWO_PI * 4290 * t)
                    + Math.sin(TWO_PI * 5620 * t));
            double env = Math.min(1.0, t / 0.008) * Math.exp(-t / (durSec * 0.42));
            buf[s0 + i] += (float) ((hp * 0.72 + metal) * env * gain);
        }
    }

    static void addTom(float[] buf, double startSec, double baseHz, float gain) {
        int s0 = (int) (startSec * SAMPLE_RATE_HZ);
        int len = (int) (0.34 * SAMPLE_RATE_HZ);
        double phase = 0.0;
        for (int i = 0; i < len && s0 + i < buf.length; i++) {
            double t = i / (double) SAMPLE_RATE_HZ;
            double freq = baseHz * (1.0 + 0.45 * Math.exp(-t * 22.0));
            phase += TWO_PI * freq / SAMPLE_RATE_HZ;
            double env = Math.exp(-t * 10.5);
            double sig = Math.sin(phase) + 0.25 * Math.sin(phase * 1.52);
            buf[s0 + i] += (float) (sig * env * gain * 0.85);
        }
    }

    static void addStickClick(float[] buf, double startSec, float gain) {
        int s0 = (int) (startSec * SAMPLE_RATE_HZ);
        int len = (int) (0.045 * SAMPLE_RATE_HZ);
        for (int i = 0; i < len && s0 + i < buf.length; i++) {
            double t = i / (double) SAMPLE_RATE_HZ;
            double env = Math.exp(-t * 140.0);
            double sig = Math.sin(TWO_PI * 1950 * t) + 0.6 * Math.sin(TWO_PI * 3120 * t);
            buf[s0 + i] += (float) (sig * env * gain * 0.55);
        }
    }

    static void addClap(float[] buf, double startSec, float gain) {
        // Multi-burst hand clap (3 micro-hits + resonant tail)
        double[] offsets = {0.0, 0.011, 0.022};
        for (double off : offsets) {
            int s0 = (int) ((startSec + off) * SAMPLE_RATE_HZ);
            int len = (int) (0.14 * SAMPLE_RATE_HZ);
            long rng = 0x7777777L ^ (s0 * 31337L);
            double lp = 0.0, bp = 0.0;
            for (int i = 0; i < len && s0 + i < buf.length; i++) {
                double t = i / (double) SAMPLE_RATE_HZ;
                rng = rng * 6364136223846793005L + 1L;
                double n = ((rng >>> 33) / (double) (1L << 31)) - 1.0;
                lp += 0.45 * (n - lp);
                bp += 0.16 * (lp - bp);
                double env = Math.exp(-t * 28.0);
                buf[s0 + i] += (float) ((lp - bp) * env * gain * 0.65);
            }
        }
    }

    private static void addPowerChord(float[] buf, double startSec, double rootHz, double durSec, float gain) {
        int s0 = (int) (startSec * SAMPLE_RATE_HZ);
        int len = (int) (durSec * SAMPLE_RATE_HZ);
        double f1 = rootHz;
        double f2 = rootHz * 1.4983; // perfect fifth
        double f3 = rootHz * 2.0;    // octave
        for (int i = 0; i < len && s0 + i < buf.length; i++) {
            double t = i / (double) SAMPLE_RATE_HZ;
            double env = Math.min(1.0, t / 0.010) * Math.exp(-t / Math.max(0.22, durSec * 0.65));
            if (t > durSec - 0.03) env *= Math.max(0.0, (durSec - t) / 0.03);
            // Rich guitar harmonic stack + warm tube overdrive (tanh)
            double raw = 0.55 * sawHarmonic(f1, t) + 0.45 * sawHarmonic(f2, t) + 0.35 * sawHarmonic(f3, t);
            double driven = Math.tanh(raw * 2.8) * 0.72;
            buf[s0 + i] += (float) (driven * env * gain);
        }
    }

    private static void addLeadGuitarNote(float[] buf, double startSec, double hz, double durSec,
            boolean bendUp, float gain) {
        int s0 = (int) (startSec * SAMPLE_RATE_HZ);
        int len = (int) (durSec * SAMPLE_RATE_HZ);
        double phase = 0.0;
        for (int i = 0; i < len && s0 + i < buf.length; i++) {
            double t = i / (double) SAMPLE_RATE_HZ;
            double bend = bendUp ? (1.0 + 0.12 * Math.min(1.0, t / 0.22)) : 1.0;
            double vib = 1.0 + 0.012 * Math.sin(TWO_PI * 5.8 * t) * Math.min(1.0, t / 0.15);
            phase += TWO_PI * hz * bend * vib / SAMPLE_RATE_HZ;
            double env = Math.min(1.0, t / 0.012) * Math.exp(-t / Math.max(0.25, durSec * 0.80));
            if (t > durSec - 0.03) env *= Math.max(0.0, (durSec - t) / 0.03);
            double raw = Math.sin(phase) + 0.52 * Math.sin(2.0 * phase) + 0.30 * Math.sin(3.0 * phase);
            buf[s0 + i] += (float) (Math.tanh(raw * 2.3) * 0.62 * env * gain);
        }
    }

    private static double sawHarmonic(double hz, double t) {
        return Math.sin(TWO_PI * hz * t)
                + 0.50 * Math.sin(TWO_PI * 2.0 * hz * t)
                + 0.30 * Math.sin(TWO_PI * 3.0 * hz * t)
                + 0.18 * Math.sin(TWO_PI * 4.0 * hz * t);
    }

    static void addStringChord(float[] buf, double startSec, double[] freqs, double durSec, float gain) {
        int s0 = (int) (startSec * SAMPLE_RATE_HZ);
        int len = (int) (durSec * SAMPLE_RATE_HZ);
        double scale = 1.0 / Math.max(1, freqs.length);
        for (int i = 0; i < len && s0 + i < buf.length; i++) {
            double t = i / (double) SAMPLE_RATE_HZ;
            double att = Math.min(1.0, t / 0.12);
            double rel = (t > durSec - 0.14) ? Math.max(0.0, (durSec - t) / 0.14) : 1.0;
            double vib = 1.0 + 0.005 * Math.sin(TWO_PI * 5.2 * t);
            double sum = 0.0;
            for (double f : freqs) {
                double ff = f * vib;
                sum += Math.sin(TWO_PI * ff * t)
                        + 0.38 * Math.sin(TWO_PI * 2.0 * ff * t)
                        + 0.18 * Math.sin(TWO_PI * 3.0 * ff * t);
            }
            buf[s0 + i] += (float) (sum * scale * att * rel * gain * 0.65);
        }
    }

    static void addBrassChord(float[] buf, double startSec, double[] freqs, double durSec, float gain) {
        int s0 = (int) (startSec * SAMPLE_RATE_HZ);
        int len = (int) (durSec * SAMPLE_RATE_HZ);
        double scale = 1.0 / Math.max(1, freqs.length);
        for (int i = 0; i < len && s0 + i < buf.length; i++) {
            double t = i / (double) SAMPLE_RATE_HZ;
            double att = Math.min(1.0, t / 0.045);
            double rel = (t > durSec - 0.09) ? Math.max(0.0, (durSec - t) / 0.09) : 1.0;
            double bright = 0.5 + 0.5 * Math.min(1.0, t / 0.10);
            double sum = 0.0;
            for (double f : freqs) {
                sum += Math.sin(TWO_PI * f * t)
                        + 0.62 * bright * Math.sin(TWO_PI * 2.0 * f * t)
                        + 0.38 * bright * Math.sin(TWO_PI * 3.0 * f * t)
                        + 0.22 * bright * Math.sin(TWO_PI * 4.0 * f * t);
            }
            buf[s0 + i] += (float) (sum * scale * att * rel * gain * 0.58);
        }
    }

    static void addFluteNote(float[] buf, double startSec, double hz, double durSec, float gain) {
        int s0 = (int) (startSec * SAMPLE_RATE_HZ);
        int len = (int) (durSec * SAMPLE_RATE_HZ);
        for (int i = 0; i < len && s0 + i < buf.length; i++) {
            double t = i / (double) SAMPLE_RATE_HZ;
            double att = Math.min(1.0, t / 0.06);
            double rel = (t > durSec - 0.08) ? Math.max(0.0, (durSec - t) / 0.08) : 1.0;
            double vib = 1.0 + 0.008 * Math.sin(TWO_PI * 5.5 * t);
            double sig = Math.sin(TWO_PI * hz * vib * t) + 0.16 * Math.sin(TWO_PI * 2.0 * hz * vib * t);
            buf[s0 + i] += (float) (sig * att * rel * gain * 0.72);
        }
    }

    static void addBoxingBell(float[] buf, double startSec, float gain) {
        int s0 = (int) (startSec * SAMPLE_RATE_HZ);
        int len = (int) (1.25 * SAMPLE_RATE_HZ);
        double[] partials = {1046.0, 2092.0, 2790.0, 4120.0};
        double[] amps     = {1.00,   0.65,   0.45,   0.25};
        double[] decays   = {3.2,    4.8,    6.5,    9.0};
        for (int i = 0; i < len && s0 + i < buf.length; i++) {
            double t = i / (double) SAMPLE_RATE_HZ;
            double sum = 0.0;
            for (int p = 0; p < partials.length; p++) {
                sum += amps[p] * Math.sin(TWO_PI * partials[p] * t) * Math.exp(-t * decays[p]);
            }
            buf[s0 + i] += (float) (sum * 0.42 * gain);
        }
    }

    static void addWhoosh(float[] buf, double startSec, double durSec,
            double fStart, double fEnd, float gain) {
        int s0 = (int) (startSec * SAMPLE_RATE_HZ);
        int len = (int) (durSec * SAMPLE_RATE_HZ);
        long rng = 0xABCDEF12L ^ (s0 * 48271L);
        double y1 = 0.0, y2 = 0.0;
        for (int i = 0; i < len && s0 + i < buf.length; i++) {
            double u = i / (double) Math.max(1, len);
            double env = Math.sin(Math.PI * u);
            env = env * env;
            double fc = fStart + (fEnd - fStart) * u;
            double a = Math.min(0.85, TWO_PI * fc / SAMPLE_RATE_HZ);
            rng = rng * 6364136223846793005L + 1L;
            double n = ((rng >>> 33) / (double) (1L << 31)) - 1.0;
            y1 += a * (n - y1);
            y2 += (a * 0.45) * (y1 - y2);
            double bp = (y1 - y2);
            buf[s0 + i] += (float) (bp * env * gain * 1.45);
        }
    }

    static void addGong(float[] buf, double startSec, double durSec, float gain) {
        int s0 = (int) (startSec * SAMPLE_RATE_HZ);
        int len = (int) (durSec * SAMPLE_RATE_HZ);
        double[] freqs = {148.0, 224.0, 312.0, 442.0, 618.0, 892.0};
        double[] amps  = {0.90,  0.65,  0.50,  0.38,  0.26,  0.18};
        for (int i = 0; i < len && s0 + i < buf.length; i++) {
            double t = i / (double) SAMPLE_RATE_HZ;
            double swell = Math.min(1.0, t / 0.04) * Math.exp(-t / (durSec * 0.45));
            double shimmer = 1.0 + 0.16 * Math.sin(TWO_PI * 3.1 * t);
            double sum = 0.0;
            for (int k = 0; k < freqs.length; k++) {
                sum += amps[k] * Math.sin(TWO_PI * freqs[k] * t) * Math.exp(-t * (0.4 + k * 0.35));
            }
            buf[s0 + i] += (float) (sum * swell * shimmer * gain * 0.42);
        }
    }

    static void addFunkBass(float[] buf, double startSec, double hz, double durSec, float gain) {
        int s0 = (int) (startSec * SAMPLE_RATE_HZ);
        int len = (int) (durSec * SAMPLE_RATE_HZ);
        for (int i = 0; i < len && s0 + i < buf.length; i++) {
            double t = i / (double) SAMPLE_RATE_HZ;
            double env = Math.min(1.0, t / 0.008) * Math.exp(-t * 5.8);
            double bright = Math.exp(-t * 14.0);
            double sig = Math.sin(TWO_PI * hz * t)
                    + (0.55 + 0.55 * bright) * Math.sin(TWO_PI * 2.0 * hz * t)
                    + 0.35 * bright * Math.sin(TWO_PI * 3.0 * hz * t);
            buf[s0 + i] += (float) (sig * env * gain * 0.58);
        }
    }

    static void addSynthChord(float[] buf, double startSec, double[] freqs, double durSec, float gain) {
        int s0 = (int) (startSec * SAMPLE_RATE_HZ);
        int len = (int) (durSec * SAMPLE_RATE_HZ);
        double scale = 1.0 / Math.max(1, freqs.length);
        for (int i = 0; i < len && s0 + i < buf.length; i++) {
            double t = i / (double) SAMPLE_RATE_HZ;
            double env = Math.min(1.0, t / 0.010) * Math.exp(-t / Math.max(0.08, durSec * 0.45));
            double sum = 0.0;
            for (double f : freqs) {
                sum += Math.sin(TWO_PI * f * t) + 0.32 * Math.sin(TWO_PI * 2.0 * f * t);
            }
            buf[s0 + i] += (float) (sum * scale * env * gain * 0.72);
        }
    }

    static void addMarimba(float[] buf, double startSec, double hz, double durSec, float gain) {
        int s0 = (int) (startSec * SAMPLE_RATE_HZ);
        int len = (int) (durSec * SAMPLE_RATE_HZ);
        for (int i = 0; i < len && s0 + i < buf.length; i++) {
            double t = i / (double) SAMPLE_RATE_HZ;
            double env1 = Math.min(1.0, t / 0.004) * Math.exp(-t * 7.5);
            double env2 = Math.exp(-t * 28.0);
            double sig = Math.sin(TWO_PI * hz * t) * env1 + 0.32 * Math.sin(TWO_PI * 4.0 * hz * t) * env2;
            buf[s0 + i] += (float) (sig * gain * 0.72);
        }
    }

    static void addMusicBoxNote(float[] buf, double startSec, double hz, double durSec, float gain) {
        int s0 = (int) (startSec * SAMPLE_RATE_HZ);
        int len = (int) (durSec * SAMPLE_RATE_HZ);
        for (int i = 0; i < len && s0 + i < buf.length; i++) {
            double t = i / (double) SAMPLE_RATE_HZ;
            double env = Math.min(1.0, t / 0.004) * Math.exp(-t * 3.8);
            double sig = Math.sin(TWO_PI * hz * t)
                    + 0.24 * Math.sin(TWO_PI * 2.0 * hz * t) * Math.exp(-t * 6.0)
                    + 0.14 * Math.sin(TWO_PI * 3.0 * hz * t) * Math.exp(-t * 10.0);
            buf[s0 + i] += (float) (sig * env * gain * 0.65);
        }
    }

    private static void addSingingBowl(float[] buf, double startSec, double baseHz, double durSec, float gain) {
        int s0 = (int) (startSec * SAMPLE_RATE_HZ);
        int len = (int) (durSec * SAMPLE_RATE_HZ);
        for (int i = 0; i < len && s0 + i < buf.length; i++) {
            double t = i / (double) SAMPLE_RATE_HZ;
            double att = Math.min(1.0, t / 0.08);
            double dec = Math.exp(-t / (durSec * 0.44));
            double beat = 0.85 + 0.15 * Math.sin(TWO_PI * 1.8 * t);
            double sig = Math.sin(TWO_PI * baseHz * t)
                    + 0.42 * Math.sin(TWO_PI * (baseHz * 2.756) * t) * Math.exp(-t * 0.35)
                    + 0.18 * Math.sin(TWO_PI * (baseHz * 5.404) * t) * Math.exp(-t * 0.75);
            buf[s0 + i] += (float) (sig * att * dec * beat * gain * 0.56);
        }
    }

    static void addRobotBleep(float[] buf, double startSec, double f0, double f1,
            double durSec, float gain) {
        int s0 = (int) (startSec * SAMPLE_RATE_HZ);
        int len = (int) (durSec * SAMPLE_RATE_HZ);
        double phase = 0.0;
        for (int i = 0; i < len && s0 + i < buf.length; i++) {
            double u = i / (double) Math.max(1, len);
            double hz = f0 + (f1 - f0) * u;
            phase += TWO_PI * hz / SAMPLE_RATE_HZ;
            double env = Math.min(1.0, u / 0.06) * Math.min(1.0, (1.0 - u) / 0.12);
            // Crisp retro square-ish synth wave
            double sq = Math.tanh(2.5 * Math.sin(phase));
            buf[s0 + i] += (float) (sq * env * gain * 0.58);
        }
    }

    static void addRobotSynthStab(float[] buf, double startSec, double hz, double durSec, float gain) {
        int s0 = (int) (startSec * SAMPLE_RATE_HZ);
        int len = (int) (durSec * SAMPLE_RATE_HZ);
        for (int i = 0; i < len && s0 + i < buf.length; i++) {
            double t = i / (double) SAMPLE_RATE_HZ;
            double env = Math.min(1.0, t / 0.008) * Math.exp(-t / Math.max(0.08, durSec * 0.55));
            double sq1 = Math.tanh(2.2 * Math.sin(TWO_PI * hz * t));
            double sq2 = Math.tanh(2.2 * Math.sin(TWO_PI * hz * 1.5 * t));
            buf[s0 + i] += (float) ((sq1 * 0.65 + sq2 * 0.45) * env * gain * 0.58);
        }
    }

    static void addWhistle(float[] buf, double startSec, double durSec, double hz, float gain) {
        int s0 = (int) (startSec * SAMPLE_RATE_HZ);
        int len = (int) (durSec * SAMPLE_RATE_HZ);
        double phase = 0.0;
        for (int i = 0; i < len && s0 + i < buf.length; i++) {
            double t = i / (double) SAMPLE_RATE_HZ;
            // Classic referee pea-whistle 32 Hz FM trill!
            double trill = hz * (1.0 + 0.032 * Math.sin(TWO_PI * 32.0 * t));
            phase += TWO_PI * trill / SAMPLE_RATE_HZ;
            double env = Math.min(1.0, t / 0.025) * Math.min(1.0, (durSec - t) / 0.045);
            double am = 0.78 + 0.22 * Math.sin(TWO_PI * 32.0 * t);
            buf[s0 + i] += (float) (Math.sin(phase) * env * am * gain * 0.55);
        }
    }

    /** Soft-limits, peak-normalizes to clean 78% headroom, applies clickless fades, encodes PCM16 LE. */
    private static byte[] finalizeToPcm16(float[] buf) {
        int n = buf.length;
        // Soft limiter first so transients never clip harshly
        float peak = 0.0001f;
        for (int i = 0; i < n; i++) {
            float v = (float) Math.tanh(buf[i] * 0.85);
            buf[i] = v;
            float a = Math.abs(v);
            if (a > peak) peak = a;
        }
        float norm = 0.78f / peak;

        int fadeIn = Math.min(n / 8, SAMPLE_RATE_HZ * 30 / 1000);
        int fadeOut = Math.min(n / 4, SAMPLE_RATE_HZ * 160 / 1000);
        byte[] out = new byte[n * 2];
        for (int i = 0; i < n; i++) {
            float gain = norm;
            if (i < fadeIn) gain *= (i / (float) fadeIn);
            int rem = n - 1 - i;
            if (rem < fadeOut) gain *= (rem / (float) fadeOut);
            int sample = Math.round(buf[i] * gain * 32767.0f);
            if (sample > 32767) sample = 32767;
            else if (sample < -32768) sample = -32768;
            out[i * 2]     = (byte) (sample & 0xFF);
            out[i * 2 + 1] = (byte) ((sample >> 8) & 0xFF);
        }
        return out;
    }
}
