package com.open.alpha2;

/**
 * Pure Java decoder for chest MCU {@code 0x8B} ({@code CHES_SONAR_DISTANCE}) telemetry payloads.
 */
public final class SonarFrameParser {
    private SonarFrameParser() {}

    /**
     * Decodes a stripped chest telemetry payload (starting at cmd byte) into centimetres.
     * Supports:
     * <ul>
     *   <li>V352 4-byte payload: {@code [0x8B, mmLo, mmHi, cmByte]} (e.g. {@code 8B EA 04 7D} = 1258 mm / 125 cm)</li>
     *   <li>3-byte payload: {@code [0x8B, mmLo, mmHi]}</li>
     *   <li>Legacy 2- or 4-byte payload: {@code [0x8B, cmByte, ...]}</li>
     * </ul>
     * Returns {@code 0} when out-of-range/clear ({@code 0} or {@code 0xFFFF}), or {@code -1} if invalid / not 0x8B.
     */
    public static int parseDistanceCm(byte[] bytes, int len) {
        if (bytes == null || len < 2 || bytes[0] != (byte) 0x8B) {
            return -1;
        }
        if (len == 2) {
            int cm = bytes[1] & 0xFF;
            return cm >= 255 ? 0 : cm;
        }
        int b1 = bytes[1] & 0xFF;
        int b2 = bytes[2] & 0xFF;
        if (len == 3) {
            int mmLe = (b2 << 8) | b1;
            if (mmLe == 0 || mmLe == 0xFFFF) return 0;
            if (mmLe <= 6000) return Math.max(1, mmLe / 10);
            return b1 >= 255 ? 0 : b1;
        }
        int b3 = bytes[3] & 0xFF;
        int mm12 = (b2 << 8) | b1;
        int mm23 = (b3 << 8) | b2;
        if (mm12 == 0xFFFF || (b1 == 0xFF && b2 == 0xFF)) {
            return 0;
        }
        if (mm12 == 0 && b3 == 0) {
            return 0;
        }
        // V352 verified format: [0x8B, mmLo, mmHi, cmByte] where cmByte ≈ mm12 / 10
        if (mm12 > 0 && mm12 <= 6000 && Math.abs((mm12 / 10) - b3) <= 3) {
            return b3 > 0 ? b3 : Math.max(1, mm12 / 10);
        }
        // base.3.002 variant: [0x8B, cmByte, mmLo, mmHi] where b1 ≈ mm23 / 10
        if (mm23 > 0 && mm23 <= 6000 && Math.abs((mm23 / 10) - b1) <= 3) {
            return b1 > 0 ? b1 : Math.max(1, mm23 / 10);
        }
        if (mm12 > 0 && mm12 <= 6000) {
            return Math.max(1, mm12 / 10);
        }
        if (b3 > 0 && b3 <= 250) {
            return b3;
        }
        if (b1 > 0 && b1 <= 250) {
            return b1;
        }
        return 0;
    }

    /**
     * Decodes a stripped chest telemetry payload (starting at {@code 0x8B}) into exact millimetres
     * (1 mm hardware resolution instead of truncating to integer centimetres).
     * Returns {@code 0} when out-of-range/clear ({@code 0} or {@code 0xFFFF}), or {@code -1} if invalid.
     */
    public static int parseDistanceMm(byte[] bytes, int len) {
        if (bytes == null || len < 2 || bytes[0] != (byte) 0x8B) {
            return -1;
        }
        if (len == 2) {
            int cm = bytes[1] & 0xFF;
            return cm >= 255 ? 0 : cm * 10;
        }
        int b1 = bytes[1] & 0xFF;
        int b2 = bytes[2] & 0xFF;
        if (len == 3) {
            int mmLe = (b2 << 8) | b1;
            if (mmLe == 0 || mmLe == 0xFFFF) return 0;
            if (mmLe <= 6000) return mmLe;
            return b1 >= 255 ? 0 : b1 * 10;
        }
        int b3 = bytes[3] & 0xFF;
        int mm12 = (b2 << 8) | b1;
        int mm23 = (b3 << 8) | b2;
        if (mm12 == 0xFFFF || (b1 == 0xFF && b2 == 0xFF)) {
            return 0;
        }
        if (mm12 == 0 && b3 == 0) {
            return 0;
        }
        // V352 verified format: [0x8B, mmLo, mmHi, cmByte] — keep exact 16-bit mm12
        if (mm12 > 0 && mm12 <= 6000 && Math.abs((mm12 / 10) - b3) <= 3) {
            return mm12;
        }
        // base.3.002 variant: [0x8B, cmByte, mmLo, mmHi] — keep exact 16-bit mm23
        if (mm23 > 0 && mm23 <= 6000 && Math.abs((mm23 / 10) - b1) <= 3) {
            return mm23;
        }
        if (mm12 > 0 && mm12 <= 6000) {
            return mm12;
        }
        if (b3 > 0 && b3 <= 250) {
            return b3 * 10;
        }
        if (b1 > 0 && b1 <= 250) {
            return b1 * 10;
        }
        return 0;
    }
}
