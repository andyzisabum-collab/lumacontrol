package com.open.alpha2;

/**
 * Pure-Java head status LED pattern definitions and audio-reactive rainbow beat-sync engine
 * for UBTECH Alpha2 (5-mic head LED strips).
 *
 * <p>Hardware bit map verified on Alpha2 ({@link LedCenter}):
 * <ul>
 *   <li><b>Left strip ({@code P4})</b>: slot #1 = 1, slot #2 = 2, slot #3 = 4, slot #4 = 8.
 *       Slot #5 (bit 16) is the dedicated WiFi status LED (normally blue) and is ALWAYS left 0!</li>
 *   <li><b>Right strip ({@code P3}, reversed)</b>: slot #1 = 16, slot #2 = 8, slot #3 = 4,
 *       slot #4 = 2. Slot #5 (bit 1) is the dedicated WiFi status LED and is ALWAYS left 0!</li>
 *   <li><b>Colors</b>: 1=Red, 2=Green, 3=Blue, 4=Yellow, 5=Purple, 6=Cyan, 7=White.</li>
 * </ul>
 *
 * <p>Zero Android framework imports so all bitmasks, checkerboard geometry, loading frames,
 * PCM energy filters, and rainbow beat-sync logic are 100% JVM unit-testable.</p>
 */
public final class HeadLedPatterns {

    private HeadLedPatterns() {}

    // Safe controllable masks (slots #1..#4 only; slot #5 WiFi blue LED bit is ALWAYS 0!)
    public static final int LEFT_SAFE_MASK_ALL  = 15; // P4 bits 1|2|4|8   (bit 16 = 0!)
    public static final int RIGHT_SAFE_MASK_ALL = 30; // P3 bits 16|8|4|2  (bit 1 = 0!)
    public static final int LEFT_WIFI_BIT       = 16;
    public static final int RIGHT_WIFI_BIT      = 1;

    // Color codes on Alpha2 5-mic head strip
    public static final int COLOR_RED    = 1;
    public static final int COLOR_GREEN  = 2;
    public static final int COLOR_BLUE   = 3;
    public static final int COLOR_YELLOW = 4;
    public static final int COLOR_PURPLE = 5;
    public static final int COLOR_CYAN   = 6;
    public static final int COLOR_WHITE  = 7;

    /**
     * Soccer white-and-off ("black") staggered checkerboard pattern across slots #1..#4:
     * <pre>
     *   Slot #5: [WiFi default]   [WiFi default]   (untouched: bit=0 on both strips)
     *   Slot #4: OFF (Left #4)    ON  (Right #4)   -> P4 bit 8 = 0,  P3 bit 2 = 2
     *   Slot #3: ON  (Left #3)    OFF (Right #3)   -> P4 bit 4 = 4,  P3 bit 4 = 0
     *   Slot #2: OFF (Left #2)    ON  (Right #2)   -> P4 bit 2 = 0,  P3 bit 8 = 8
     *   Slot #1: ON  (Left #1)    OFF (Right #1)   -> P4 bit 1 = 1,  P3 bit 16 = 0
     * </pre>
     * Never even side-by-side: every horizontal &amp; vertical neighbor alternates ON / OFF!
     */
    public static final int SOCCER_CHECKERBOARD_COLOR      = COLOR_WHITE;
    public static final int SOCCER_CHECKERBOARD_BRIGHTNESS = 9;
    public static final int SOCCER_CHECKERBOARD_P4         = 1 | 4;   // 5  (Left #1, #3 ON)
    public static final int SOCCER_CHECKERBOARD_P3         = 8 | 2;   // 10 (Right #2, #4 ON)

    /** VU bar bitmasks for 0..4 lit LEDs on Left (P4) and Right (P3), slot #5 always 0. */
    public static final int[] VU_LEFT_P4  = { 0, 1, 3, 7, 15 };
    public static final int[] VU_RIGHT_P3 = { 0, 16, 24, 28, 30 };

    /** Full rainbow color order for songs, dances, and musical autonomous acts. */
    public static final int[] RAINBOW_COLORS = {
            COLOR_RED, COLOR_YELLOW, COLOR_GREEN, COLOR_CYAN, COLOR_BLUE, COLOR_PURPLE
    };

    /**
     * 8-step orbiting "loading spinner" around the 2x4 controllable head LEDs for Thinking Mode:
     * {@code L1 -> L2 -> L3 -> L4 -> R4 -> R3 -> R2 -> R1 -> repeat} with a 2-LED glowing comet tail.
     * Slot #5 (WiFi blue LED) bit is strictly 0 in every single frame!
     */
    public static final int THINKING_FRAME_COUNT = 8;
    // Columns: { p3 (Right), p4 (Left) }
    private static final int[][] THINKING_RING_P3_P4 = {
            { 16,     1 },   // Step 0: L1 head + R1 tail
            {  0, 1 | 2 },   // Step 1: L2 head + L1 tail
            {  0, 2 | 4 },   // Step 2: L3 head + L2 tail
            {  0, 4 | 8 },   // Step 3: L4 head + L3 tail
            {  2,     8 },   // Step 4: R4 head + L4 tail
            { 4 | 2,  0 },   // Step 5: R3 head + R4 tail
            { 8 | 4,  0 },   // Step 6: R2 head + R3 tail
            { 16 | 8, 0 },   // Step 7: R1 head + R2 tail
    };

    /** Smooth thinking palette cycling subtly per revolution (Cyan -> Blue -> Purple -> Cyan). */
    private static final int[] THINKING_COLORS = { COLOR_CYAN, COLOR_BLUE, COLOR_PURPLE };

    /** Immutable single frame to push to Alpha2's 5-mic head LED strip. */
    public static final class HeadFrame {
        public final int color;
        public final int brightness;
        public final int p3;
        public final int p4;

        public HeadFrame(int color, int brightness, int p3, int p4) {
            this.color = color;
            this.brightness = brightness;
            // Enforce hardware safety invariant: NEVER touch slot #5 WiFi bits!
            this.p3 = p3 & RIGHT_SAFE_MASK_ALL;
            this.p4 = p4 & LEFT_SAFE_MASK_ALL;
        }
    }

    /** Returns the Soccer staggered white/off checkerboard frame (slot #5 untouched). */
    public static HeadFrame soccerCheckerboardFrame() {
        return new HeadFrame(
                SOCCER_CHECKERBOARD_COLOR,
                SOCCER_CHECKERBOARD_BRIGHTNESS,
                SOCCER_CHECKERBOARD_P3,
                SOCCER_CHECKERBOARD_P4);
    }

    /** Smooth 16-step yellow breathing brightness wave (2..9) for Chess & Thinking Mode. */
    private static final int[] YELLOW_BREATHE_LEVELS = {
            2, 3, 4, 5, 7, 8, 9, 9, 9, 8, 7, 5, 4, 3, 2, 2
    };

    /**
     * Returns a smooth yellow breathing frame across slots #1..#4 (slot #5 WiFi blue LED untouched).
     * Used while playing Chess and occasionally during Thinking Mode to signify deep thought.
     */
    public static HeadFrame yellowBreatheFrame(int stepIndex) {
        int s = ((stepIndex % YELLOW_BREATHE_LEVELS.length) + YELLOW_BREATHE_LEVELS.length)
                % YELLOW_BREATHE_LEVELS.length;
        return new HeadFrame(COLOR_YELLOW, YELLOW_BREATHE_LEVELS[s],
                RIGHT_SAFE_MASK_ALL, LEFT_SAFE_MASK_ALL);
    }

    /**
     * Returns the Thinking Mode loading spinner frame for {@code stepIndex} (0, 1, 2, ...).
     * When {@code eurekaFlash} is true, pulses bright gold/yellow across all 2x4 controllable LEDs.
     */
    public static HeadFrame thinkingLoadingFrame(int stepIndex, boolean eurekaFlash) {
        if (eurekaFlash) {
            int col = (stepIndex % 2 == 0) ? COLOR_YELLOW : COLOR_WHITE;
            return new HeadFrame(col, 9, RIGHT_SAFE_MASK_ALL, LEFT_SAFE_MASK_ALL);
        }
        int s = ((stepIndex % THINKING_FRAME_COUNT) + THINKING_FRAME_COUNT) % THINKING_FRAME_COUNT;
        int rev = Math.abs(stepIndex / THINKING_FRAME_COUNT);
        int color = THINKING_COLORS[rev % THINKING_COLORS.length];
        int[] masks = THINKING_RING_P3_P4[s];
        return new HeadFrame(color, 8, masks[0], masks[1]);
    }

    /**
     * Stateful real-time rainbow music-sync processor shared by:
     * <ul>
     *   <li>Songs (Music tab / Radio / YouTube FFT)</li>
     *   <li>Dances ({@code UbxPlayer} dance audio FFT)</li>
     *   <li>Musical Autonomous Life acts (Air Guitar, Air Drums, Funk Groove, Robot Pop-Lock,
     *       Conducting Symphony, Ballet Waltz — raw 16-bit PCM energy split)</li>
     * </ul>
     * Never used for speech/TTS/talking!
     */
    public static final class RainbowBeatSync {
        private static final double PEAK_HALFLIFE_MS = 550.0;
        private static final double SILENCE_FLOOR = 6.0;
        private static final double SILENCE_RATIO = 0.10;
        private static final long BEAT_MIN_HOLD_MS = 180L;
        private static final long RAINBOW_AUTO_STEP_MS = 460L;

        private double bassRecent = 0.0;
        private double highRecent = 0.0;
        private double prevEnergy = 0.0;
        private long lastSampleMs = 0L;
        private long lastColorStepMs = 0L;
        private int colorIdx = 0;

        public synchronized void reset() {
            bassRecent = 0.0;
            highRecent = 0.0;
            prevEnergy = 0.0;
            lastSampleMs = 0L;
            lastColorStepMs = 0L;
            colorIdx = 0;
        }

        /**
         * Updates the rainbow beat tracker with current {@code bass} and {@code high} energies
         * (any positive scale, auto-normalized via adaptive decaying peak envelope) and returns
         * the head LED frame to display.
         */
        public synchronized HeadFrame update(double bass, double high, long nowMs) {
            if (bass < 0.0) bass = 0.0;
            if (high < 0.0) high = 0.0;

            double decay = 1.0;
            if (lastSampleMs > 0L && nowMs > lastSampleMs) {
                long dt = nowMs - lastSampleMs;
                if (dt > 0L && dt < 10_000L) {
                    decay = Math.pow(0.5, dt / PEAK_HALFLIFE_MS);
                }
            }
            lastSampleMs = nowMs;

            bassRecent = Math.max(bass, bassRecent * decay);
            highRecent = Math.max(high, highRecent * decay);

            int left = mapVu(bass, bassRecent);
            int right = mapVu(high, highRecent);

            double energy = bass + high;
            double recentEnergy = bassRecent + highRecent;
            boolean audible = (left > 0 || right > 0);

            if (audible) {
                boolean onset = (energy - prevEnergy) >= Math.max(4.0, recentEnergy * 0.14);
                long sinceColor = (lastColorStepMs == 0L) ? Long.MAX_VALUE : (nowMs - lastColorStepMs);
                if ((onset && sinceColor >= BEAT_MIN_HOLD_MS) || sinceColor >= RAINBOW_AUTO_STEP_MS) {
                    colorIdx = (colorIdx + 1) % RAINBOW_COLORS.length;
                    lastColorStepMs = nowMs;
                }
            }
            prevEnergy = energy;

            int color = RAINBOW_COLORS[colorIdx];
            int p4 = VU_LEFT_P4[left];
            int p3 = VU_RIGHT_P3[right];
            int brightness = (left >= 3 || right >= 3) ? 9 : 8;
            return new HeadFrame(color, brightness, p3, p4);
        }

        private static int mapVu(double level, double recent) {
            if (recent <= 0.0 || level < Math.max(SILENCE_FLOOR, recent * SILENCE_RATIO)) {
                return 0;
            }
            int bars = (int) Math.round((level * 4.0) / recent);
            if (bars < 1) bars = 1;
            if (bars > 4) bars = 4;
            return bars;
        }
    }

    /**
     * Splits a 16-bit little-endian mono PCM chunk (e.g., 16 kHz from {@link AutonomousActAudioPlayer})
     * into {@code {bassEnergy, highEnergy}} scaled to match the FFT range (~0..120) so rainbow
     * head lights pulse tightly in sync with guitar strums, drum kicks, cymbals, and synths.
     */
    public static double[] analyzePcm16BassHigh(byte[] pcm, int offset, int length) {
        if (pcm == null || length < 4 || offset < 0 || offset + length > pcm.length) {
            return new double[] { 0.0, 0.0 };
        }
        int samples = length / 2;
        if (samples <= 0) return new double[] { 0.0, 0.0 };

        // 1-pole low-pass filter at ~300 Hz (alpha ~ 0.11 at 16 kHz) separates bass/kick from hi-hat/strum
        double lp = 0.0;
        double bassSq = 0.0;
        double highSq = 0.0;
        final double alpha = 0.11;

        for (int i = 0; i < samples; i++) {
            int bi = offset + (i << 1);
            int lo = pcm[bi] & 0xFF;
            int hi = pcm[bi + 1];
            double s = ((hi << 8) | lo) / 32768.0;
            lp += alpha * (s - lp);
            double hp = s - lp;
            bassSq += lp * lp;
            highSq += hp * hp;
        }
        double bassRms = Math.sqrt(bassSq / samples);
        double highRms = Math.sqrt(highSq / samples);
        // Scale 0..1 RMS into ~0..120 energy domain matching RainbowBeatSync thresholds
        return new double[] { bassRms * 220.0, highRms * 240.0 };
    }
}
