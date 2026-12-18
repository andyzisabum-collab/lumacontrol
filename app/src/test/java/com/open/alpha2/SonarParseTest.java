package com.open.alpha2;

/**
 * Pure Java unit test for SonarFrameParser (0x8B chest telemetry decoding),
 * executed via scripts/test-apivalidator.py.
 */
public final class SonarParseTest {
    private static int passed = 0;
    private static int failed = 0;

    private SonarParseTest() {}

    private static void eq(int expected, int actual, String name) {
        if (expected == actual) {
            passed++;
        } else {
            failed++;
            System.out.println("FAIL " + name + ": expected=" + expected + " actual=" + actual);
        }
    }

    public static void main(String[] args) {
        // Real hardware trace: f8 8f 0a 00 00 8b ea 04 7d 00 ed -> [0x8B, 0xEA, 0x04, 0x7D] = 1258 mm = 125 cm
        eq(125, SonarFrameParser.parseDistanceCm(new byte[]{(byte) 0x8B, (byte) 0xEA, 0x04, 0x7D}, 4), "v352.125cm");
        // 300 mm = 30 cm
        eq(30, SonarFrameParser.parseDistanceCm(new byte[]{(byte) 0x8B, 0x2C, 0x01, 0x1E}, 4), "v352.30cm");
        // 3-byte frame [0x8B, mmLo, mmHi] = 450 mm -> 45 cm
        eq(45, SonarFrameParser.parseDistanceCm(new byte[]{(byte) 0x8B, (byte) 0xC2, 0x01}, 3), "len3.45cm");
        // 2-byte frame [0x8B, 38] -> 38 cm
        eq(38, SonarFrameParser.parseDistanceCm(new byte[]{(byte) 0x8B, 38}, 2), "len2.38cm");
        // base.3.002 variant [0x8B, 125, mmLo, mmHi]
        eq(125, SonarFrameParser.parseDistanceCm(new byte[]{(byte) 0x8B, 0x7D, (byte) 0xE2, 0x04}, 4), "base3002.125cm");
        // Zero / out of range -> 0
        eq(0, SonarFrameParser.parseDistanceCm(new byte[]{(byte) 0x8B, 0x00, 0x00, 0x00}, 4), "zero.clear");
        eq(0, SonarFrameParser.parseDistanceCm(new byte[]{(byte) 0x8B, (byte) 0xFF, (byte) 0xFF, (byte) 0xFF}, 4), "ffff.clear");
        // Non-0x8B or too short -> -1
        eq(-1, SonarFrameParser.parseDistanceCm(new byte[]{0x04, 0x00}, 2), "non8b");
        eq(-1, SonarFrameParser.parseDistanceCm(new byte[]{(byte) 0x8B}, 1), "short");
        eq(-1, SonarFrameParser.parseDistanceCm(null, 2), "null");

        System.out.println("SonarParseTest: passed=" + passed + " failed=" + failed);
        if (failed > 0) {
            System.exit(1);
        }
    }
}
