package com.open.alpha2;

import java.io.ByteArrayOutputStream;
import java.security.cert.CertificateExpiredException;
import java.security.cert.CertificateNotYetValidException;
import javax.net.ssl.SSLHandshakeException;

/**
 * Pure-JVM unit tests for {@link XiaozhiVisionHelper} (zero JUnit dependency).
 * Covers EXIF orientation parsing (LE/BE, APP0+APP1, corrupt inputs),
 * Authorization header normalization, vision JSON extraction & error detection,
 * frame freshness gating, TLS clock-drift hints, and aspect-matched picture sizing.
 */
public final class XiaozhiVisionHelperTest {
    private static int passed = 0;
    private static int failed = 0;

    private XiaozhiVisionHelperTest() {}

    private static void check(boolean ok, String name) {
        if (ok) {
            passed++;
        } else {
            failed++;
            System.out.println("FAIL " + name);
        }
    }

    private static void checkEq(Object actual, Object expected, String name) {
        boolean eq = (expected == null) ? (actual == null) : expected.equals(actual);
        if (!eq) {
            failed++;
            System.out.println("FAIL " + name + " (expected=<" + expected + "> actual=<" + actual + ">)");
        } else {
            passed++;
        }
    }

    private static byte[] buildJpegWithExif(boolean littleEndian, int orientation, boolean prependApp0) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        // SOI
        out.write(0xFF);
        out.write(0xD8);
        if (prependApp0) {
            // APP0 JFIF stub (length = 16)
            out.write(0xFF);
            out.write(0xE0);
            out.write(0x00);
            out.write(0x10);
            byte[] jfif = new byte[]{'J', 'F', 'I', 'F', 0, 1, 1, 0, 0, 1, 0, 1, 0, 0};
            out.write(jfif, 0, jfif.length);
        }
        // Build TIFF payload: 8-byte header + 2-byte count + 12-byte IFD0 entry + 4-byte nextIFD
        byte[] tiff = new byte[26];
        if (littleEndian) {
            tiff[0] = 'I'; tiff[1] = 'I';
            tiff[2] = 0x2A; tiff[3] = 0x00;
            tiff[4] = 0x08; tiff[5] = 0x00; tiff[6] = 0x00; tiff[7] = 0x00;
            // entryCount = 1
            tiff[8] = 0x01; tiff[9] = 0x00;
            // tag = 0x0112 (Orientation)
            tiff[10] = 0x12; tiff[11] = 0x01;
            // type = 3 (SHORT)
            tiff[12] = 0x03; tiff[13] = 0x00;
            // count = 1
            tiff[14] = 0x01; tiff[15] = 0x00; tiff[16] = 0x00; tiff[17] = 0x00;
            // value (SHORT)
            tiff[18] = (byte) (orientation & 0xFF);
            tiff[19] = (byte) ((orientation >> 8) & 0xFF);
        } else {
            tiff[0] = 'M'; tiff[1] = 'M';
            tiff[2] = 0x00; tiff[3] = 0x2A;
            tiff[4] = 0x00; tiff[5] = 0x00; tiff[6] = 0x00; tiff[7] = 0x08;
            // entryCount = 1
            tiff[8] = 0x00; tiff[9] = 0x01;
            // tag = 0x0112
            tiff[10] = 0x01; tiff[11] = 0x12;
            // type = 3
            tiff[12] = 0x00; tiff[13] = 0x03;
            // count = 1
            tiff[14] = 0x00; tiff[15] = 0x00; tiff[16] = 0x00; tiff[17] = 0x01;
            // value (SHORT)
            tiff[18] = (byte) ((orientation >> 8) & 0xFF);
            tiff[19] = (byte) (orientation & 0xFF);
        }
        int segLen = 2 + 6 + tiff.length;
        out.write(0xFF);
        out.write(0xE1);
        out.write((segLen >> 8) & 0xFF);
        out.write(segLen & 0xFF);
        out.write('E'); out.write('x'); out.write('i'); out.write('f'); out.write(0); out.write(0);
        out.write(tiff, 0, tiff.length);
        // SOS + EOI
        out.write(0xFF); out.write(0xDA);
        out.write(0x00); out.write(0x02);
        out.write(0xFF); out.write(0xD9);
        return out.toByteArray();
    }

    private static void testExifOrientation() {
        checkEq(XiaozhiVisionHelper.parseExifOrientation(null), 1, "exif null");
        checkEq(XiaozhiVisionHelper.parseExifOrientation(new byte[]{1, 2, 3, 4}), 1, "exif non-jpeg");
        checkEq(XiaozhiVisionHelper.parseExifOrientation(new byte[]{(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, (byte) 0xD9}), 1, "exif empty jpeg");
        checkEq(XiaozhiVisionHelper.parseExifOrientation(buildJpegWithExif(true, 1, false)), 1, "exif LE 1");
        checkEq(XiaozhiVisionHelper.parseExifOrientation(buildJpegWithExif(true, 3, false)), 3, "exif LE 3");
        checkEq(XiaozhiVisionHelper.parseExifOrientation(buildJpegWithExif(true, 6, true)), 6, "exif LE 6 after APP0");
        checkEq(XiaozhiVisionHelper.parseExifOrientation(buildJpegWithExif(true, 8, true)), 8, "exif LE 8 after APP0");
        for (int o = 1; o <= 8; o++) {
            checkEq(XiaozhiVisionHelper.parseExifOrientation(buildJpegWithExif(false, o, true)), o, "exif BE " + o);
        }
        checkEq(XiaozhiVisionHelper.parseExifOrientation(buildJpegWithExif(true, 99, false)), 1, "exif out of range");

        // Truncated APP1 must safely return 1
        byte[] good = buildJpegWithExif(true, 6, false);
        byte[] trunc = new byte[16];
        System.arraycopy(good, 0, trunc, 0, trunc.length);
        checkEq(XiaozhiVisionHelper.parseExifOrientation(trunc), 1, "exif truncated");

        // Degrees / flip mapping
        checkEq(XiaozhiVisionHelper.exifOrientationDegrees(1), 0, "deg 1");
        checkEq(XiaozhiVisionHelper.exifOrientationDegrees(3), 180, "deg 3");
        checkEq(XiaozhiVisionHelper.exifOrientationDegrees(6), 90, "deg 6");
        checkEq(XiaozhiVisionHelper.exifOrientationDegrees(8), 270, "deg 8");
        check(!XiaozhiVisionHelper.exifOrientationFlipHorizontal(1), "flip 1");
        check(XiaozhiVisionHelper.exifOrientationFlipHorizontal(2), "flip 2");
        check(XiaozhiVisionHelper.exifOrientationFlipHorizontal(4), "flip 4");
        check(XiaozhiVisionHelper.exifOrientationFlipHorizontal(5), "flip 5");
        check(XiaozhiVisionHelper.exifOrientationFlipHorizontal(7), "flip 7");
        check(!XiaozhiVisionHelper.exifOrientationFlipHorizontal(6), "flip 6");
    }

    private static void testAuthNormalization() {
        checkEq(XiaozhiVisionHelper.normalizeAuthorizationHeader(null), null, "auth null");
        checkEq(XiaozhiVisionHelper.normalizeAuthorizationHeader(""), null, "auth empty");
        checkEq(XiaozhiVisionHelper.normalizeAuthorizationHeader("   "), null, "auth spaces");
        checkEq(XiaozhiVisionHelper.normalizeAuthorizationHeader("abc123"), "Bearer abc123", "auth raw");
        checkEq(XiaozhiVisionHelper.normalizeAuthorizationHeader("Bearer abc123"), "Bearer abc123", "auth already Bearer");
        checkEq(XiaozhiVisionHelper.normalizeAuthorizationHeader("bearer   abc123  "), "Bearer abc123", "auth lowercase bearer");
        checkEq(XiaozhiVisionHelper.normalizeAuthorizationHeader("Bearer   "), null, "auth bare bearer");
    }

    private static void testVisionParsing() {
        check(!XiaozhiVisionHelper.isVisionExplicitFailure("{\"success\":true,\"text\":\"A cup\"}"), "fail flag false");
        check(XiaozhiVisionHelper.isVisionExplicitFailure("{\"success\":false,\"error\":\"bad token\"}"), "fail flag true");
        checkEq(XiaozhiVisionHelper.extractVisionError("{\"success\":false,\"error\":\"bad token\"}"), "bad token", "extract err");
        checkEq(XiaozhiVisionHelper.extractVisionText("{\"success\":false,\"error\":\"bad token\"}"), "", "extract text on fail");
        checkEq(XiaozhiVisionHelper.extractVisionText("{\"success\":true,\"text\":\"Red mug\"}"), "Red mug", "extract text");
        checkEq(XiaozhiVisionHelper.extractVisionText("{\"response\":\"Blue chair\"}"), "Blue chair", "extract response");
        checkEq(XiaozhiVisionHelper.extractVisionText("{\"description\":\"Desk lamp\"}"), "Desk lamp", "extract description");
        checkEq(XiaozhiVisionHelper.extractVisionText("{\"result\":{\"text\":\"Nested book\"}}"), "Nested book", "extract nested result");
        checkEq(XiaozhiVisionHelper.extractVisionText("{\"data\":{\"answer\":\"Window\"}}"), "Window", "extract nested data");
        checkEq(XiaozhiVisionHelper.extractVisionText("Plain text scene"), "Plain text scene", "extract plain text");
        checkEq(XiaozhiVisionHelper.normalizeVisionToolOutput("{\"success\":true,\"text\":\"Two people\"}"),
                "Two people", "normalize returns clean text");
        String legacy = XiaozhiVisionHelper.normalizeVisionToolOutput(
                "{\"success\":true,\"message\":\"Please call image_to_text\"}");
        check(!legacy.toLowerCase(java.util.Locale.US).contains("image_to_text"), "normalize strips image_to_text");
        String failNorm = XiaozhiVisionHelper.normalizeVisionToolOutput(
                "{\"success\":false,\"error\":\"unauthorized\"}");
        check(failNorm.contains("false") && failNorm.contains("unauthorized"), "normalize preserves failure");
    }

    private static void testFrameFreshness() {
        check(XiaozhiVisionHelper.isFrameFresh(11, 10, 1000, 90000, 1500), "newer seq always fresh");
        check(XiaozhiVisionHelper.isFrameFresh(10, 10, 9000, 10000, 1500), "same seq fresh timestamp");
        check(!XiaozhiVisionHelper.isFrameFresh(10, 10, 5000, 10000, 1500), "same seq stale timestamp");
        check(!XiaozhiVisionHelper.isFrameFresh(10, 10, 0, 10000, 1500), "same seq zero timestamp");
        check(!XiaozhiVisionHelper.isFrameFresh(9, 10, 12000, 10000, 1500), "future timestamp rejected");
    }

    private static void testUploadErrorFormatting() {
        String expired = XiaozhiVisionHelper.formatVisionUploadError(
                new SSLHandshakeException("handshake failed") {{
                    initCause(new CertificateExpiredException("cert expired"));
                }});
        check(expired.toLowerCase(java.util.Locale.US).contains("clock"), "expired cert hints clock");

        String notYetValid = XiaozhiVisionHelper.formatVisionUploadError(
                new CertificateNotYetValidException("not valid yet"));
        check(notYetValid.toLowerCase(java.util.Locale.US).contains("clock"), "future cert hints clock");

        String normal = XiaozhiVisionHelper.formatVisionUploadError(new RuntimeException("HTTP 500"));
        check(normal.contains("HTTP 500") && !normal.contains("clock"), "normal error no clock hint");
    }

    private static void testPickBestSizeIndex() {
        int[] ws = {640, 800, 854, 1280, 1600};
        int[] hs = {480, 600, 480, 720, 1200};
        // Preview is 4:3 (800x600) — must pick 800x600 (idx 1), not 854x480 (16:9)
        checkEq(XiaozhiVisionHelper.pickBestSizeIndex(ws, hs, 800, 600, 800, 600), 1, "pick exact 4:3");
        // Preview is 16:9 (1280x720), wanting ~800x600 area — should pick 854x480 (idx 2, 16:9)
        checkEq(XiaozhiVisionHelper.pickBestSizeIndex(ws, hs, 800, 600, 1280, 720), 2, "pick aspect-matched 16:9");
        // Preview is 1:1 (no match), fall back to closest area (800x600 idx 1)
        checkEq(XiaozhiVisionHelper.pickBestSizeIndex(ws, hs, 800, 600, 500, 500), 1, "pick fallback closest area");
        checkEq(XiaozhiVisionHelper.pickBestSizeIndex(new int[0], new int[0], 800, 600, 800, 600), -1, "pick empty");
    }

    public static void main(String[] args) {
        testExifOrientation();
        testAuthNormalization();
        testVisionParsing();
        testFrameFreshness();
        testUploadErrorFormatting();
        testPickBestSizeIndex();
        System.out.println("XiaozhiVisionHelperTest: passed=" + passed + " failed=" + failed);
        if (failed != 0) {
            System.exit(1);
        }
    }
}
