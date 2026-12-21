package com.open.alpha2;

import org.json.JSONException;
import org.json.JSONObject;

import java.security.cert.CertificateExpiredException;
import java.security.cert.CertificateNotYetValidException;
import java.util.Locale;

/**
 * Pure-Java helpers for Xiaozhi camera vision: EXIF orientation parsing,
 * auth-header normalization, vision response extraction, and frame-freshness checks.
 * Zero Android dependencies so every edge case is directly unit-testable on the JVM.
 */
public final class XiaozhiVisionHelper {

    public static final int EXIF_NORMAL = 1;
    public static final int EXIF_FLIP_HORIZONTAL = 2;
    public static final int EXIF_ROTATE_180 = 3;
    public static final int EXIF_FLIP_VERTICAL = 4;
    public static final int EXIF_TRANSPOSE = 5;
    public static final int EXIF_ROTATE_90 = 6;
    public static final int EXIF_TRANSVERSE = 7;
    public static final int EXIF_ROTATE_270 = 8;

    public static final String DEFAULT_VISION_QUESTION =
            "Describe accurately and specifically what is directly in front of the robot camera right now, "
                    + "including main objects, people, readable text, colors, and rough positions. "
                    + "If the image is dark, blurry, upside down, or blocked, say so plainly.";

    private XiaozhiVisionHelper() {}

    /**
     * Parses the EXIF Orientation tag (0x0112) directly from a JPEG byte array.
     * Works identically across API 19+, API 22, and pure JVM tests without disk I/O.
     * Returns {@link #EXIF_NORMAL} (1) if no valid EXIF orientation tag is present.
     */
    public static int parseExifOrientation(byte[] jpeg) {
        if (jpeg == null || jpeg.length < 4) return EXIF_NORMAL;
        if ((jpeg[0] & 0xFF) != 0xFF || (jpeg[1] & 0xFF) != 0xD8) return EXIF_NORMAL;

        int pos = 2;
        while (pos + 4 <= jpeg.length) {
            if ((jpeg[pos] & 0xFF) != 0xFF) return EXIF_NORMAL;
            int marker = jpeg[pos + 1] & 0xFF;
            pos += 2;
            // Skip fill bytes (0xFF)
            while (marker == 0xFF && pos < jpeg.length) {
                marker = jpeg[pos++] & 0xFF;
            }
            if (marker == 0xDA || marker == 0xD9) {
                // Start of Scan or End of Image — no APP1 EXIF before image data.
                return EXIF_NORMAL;
            }
            if (marker == 0xD8 || marker == 0x01 || (marker >= 0xD0 && marker <= 0xD7)) {
                continue;
            }
            if (pos + 2 > jpeg.length) return EXIF_NORMAL;
            int segmentLen = readU16BE(jpeg, pos);
            if (segmentLen < 2 || pos + segmentLen > jpeg.length) return EXIF_NORMAL;

            if (marker == 0xE1 && segmentLen >= 14) {
                int payload = pos + 2;
                int payloadEnd = pos + segmentLen;
                if (jpeg[payload] == 'E' && jpeg[payload + 1] == 'x'
                        && jpeg[payload + 2] == 'i' && jpeg[payload + 3] == 'f'
                        && jpeg[payload + 4] == 0 && jpeg[payload + 5] == 0) {
                    int parsed = parseTiffOrientation(jpeg, payload + 6, payloadEnd);
                    if (parsed >= 1 && parsed <= 8) return parsed;
                    return EXIF_NORMAL;
                }
            }
            pos += segmentLen;
        }
        return EXIF_NORMAL;
    }

    private static int parseTiffOrientation(byte[] data, int tiffStart, int end) {
        if (tiffStart + 8 > end) return EXIF_NORMAL;
        boolean littleEndian;
        if (data[tiffStart] == 'I' && data[tiffStart + 1] == 'I') {
            littleEndian = true;
        } else if (data[tiffStart] == 'M' && data[tiffStart + 1] == 'M') {
            littleEndian = false;
        } else {
            return EXIF_NORMAL;
        }
        int magic = readU16(data, tiffStart + 2, littleEndian);
        if (magic != 0x002A) return EXIF_NORMAL;
        long ifd0Offset = readU32(data, tiffStart + 4, littleEndian);
        if (ifd0Offset < 8 || tiffStart + ifd0Offset + 2 > end) return EXIF_NORMAL;

        int ifdPos = (int) (tiffStart + ifd0Offset);
        int entryCount = readU16(data, ifdPos, littleEndian);
        ifdPos += 2;
        for (int i = 0; i < entryCount; i++) {
            int entry = ifdPos + i * 12;
            if (entry + 12 > end) break;
            int tag = readU16(data, entry, littleEndian);
            if (tag == 0x0112) {
                int type = readU16(data, entry + 2, littleEndian);
                long count = readU32(data, entry + 4, littleEndian);
                if (type == 3 && count >= 1) {
                    int val = readU16(data, entry + 8, littleEndian);
                    return (val >= 1 && val <= 8) ? val : EXIF_NORMAL;
                }
                return EXIF_NORMAL;
            }
        }
        return EXIF_NORMAL;
    }

    private static int readU16BE(byte[] b, int off) {
        return ((b[off] & 0xFF) << 8) | (b[off + 1] & 0xFF);
    }

    private static int readU16(byte[] b, int off, boolean le) {
        if (le) {
            return (b[off] & 0xFF) | ((b[off + 1] & 0xFF) << 8);
        }
        return readU16BE(b, off);
    }

    private static long readU32(byte[] b, int off, boolean le) {
        if (le) {
            return (b[off] & 0xFFL)
                    | ((b[off + 1] & 0xFFL) << 8)
                    | ((b[off + 2] & 0xFFL) << 16)
                    | ((b[off + 3] & 0xFFL) << 24);
        }
        return ((b[off] & 0xFFL) << 24)
                | ((b[off + 1] & 0xFFL) << 16)
                | ((b[off + 2] & 0xFFL) << 8)
                | (b[off + 3] & 0xFFL);
    }

    /** Clockwise rotation degrees required to display an EXIF-tagged bitmap upright. */
    public static int exifOrientationDegrees(int orientation) {
        switch (orientation) {
            case EXIF_ROTATE_180:
            case EXIF_FLIP_VERTICAL:
                return 180;
            case EXIF_TRANSPOSE:
            case EXIF_ROTATE_90:
                return 90;
            case EXIF_TRANSVERSE:
            case EXIF_ROTATE_270:
                return 270;
            default:
                return 0;
        }
    }

    /** Whether a horizontal flip must be applied before rotation for the EXIF orientation. */
    public static boolean exifOrientationFlipHorizontal(int orientation) {
        return orientation == EXIF_FLIP_HORIZONTAL
                || orientation == EXIF_FLIP_VERTICAL
                || orientation == EXIF_TRANSPOSE
                || orientation == EXIF_TRANSVERSE;
    }

    /**
     * Normalizes an Authorization token so servers returning either raw tokens or
     * "Bearer <token>" never end up with a broken "Bearer Bearer <token>" header.
     */
    public static String normalizeAuthorizationHeader(String token) {
        if (token == null) return null;
        String trimmed = token.trim();
        if (trimmed.isEmpty() || trimmed.equalsIgnoreCase("bearer")) return null;
        if (trimmed.length() >= 7 && trimmed.substring(0, 7).equalsIgnoreCase("bearer ")) {
            String stripped = trimmed.substring(7).trim();
            return stripped.isEmpty() ? null : ("Bearer " + stripped);
        }
        return "Bearer " + trimmed;
    }

    /** Returns true if the vision server explicitly returned {"success":false,...}. */
    public static boolean isVisionExplicitFailure(String rawResp) {
        if (rawResp == null || rawResp.trim().isEmpty()) return false;
        try {
            JSONObject obj = new JSONObject(rawResp);
            return obj.has("success") && !obj.optBoolean("success", true);
        } catch (JSONException ignored) {
            return false;
        }
    }

    /** Extracts a human-readable error message from a {"success":false,...} JSON body. */
    public static String extractVisionError(String rawResp) {
        if (rawResp == null || rawResp.trim().isEmpty()) return "empty vision response";
        try {
            JSONObject obj = new JSONObject(rawResp);
            String err = nonEmptyString(obj, "error");
            if (err.isEmpty()) err = nonEmptyString(obj, "message");
            if (err.isEmpty()) err = nonEmptyString(obj, "detail");
            if (!err.isEmpty()) return err;
        } catch (JSONException ignored) {
        }
        return "vision returned success=false";
    }

    /**
     * Extracts the actual visual description text from official Xiaozhi and self-hosted
     * vision server JSON payloads (text, response, description, result, content, data.*, message).
     * Returns "" when the payload explicitly reports failure.
     */
    public static String extractVisionText(String rawResp) {
        if (rawResp == null) return "";
        String trimmed = rawResp.trim();
        if (trimmed.isEmpty()) return "";
        try {
            JSONObject obj = new JSONObject(trimmed);
            if (obj.has("success") && !obj.optBoolean("success", true)) {
                return "";
            }
            String found = extractDescriptionFromObject(obj);
            if (!found.isEmpty()) return found;
            // Nested "result" or "data" object (common on self-hosted gateways)
            JSONObject nestedResult = obj.optJSONObject("result");
            if (nestedResult != null) {
                found = extractDescriptionFromObject(nestedResult);
                if (!found.isEmpty()) return found;
            }
            JSONObject nestedData = obj.optJSONObject("data");
            if (nestedData != null) {
                found = extractDescriptionFromObject(nestedData);
                if (!found.isEmpty()) return found;
            }
            return "";
        } catch (JSONException ignored) {
            // Plain text response from a self-hosted vision server is valid.
            return trimmed;
        }
    }

    private static String extractDescriptionFromObject(JSONObject obj) {
        String[] keys = {"text", "response", "description", "answer", "content", "result", "message"};
        for (String key : keys) {
            String val = nonEmptyString(obj, key);
            if (!val.isEmpty()) return val;
        }
        return "";
    }

    private static String nonEmptyString(JSONObject obj, String key) {
        Object raw = obj.opt(key);
        if (!(raw instanceof String)) return "";
        String s = ((String) raw).trim();
        return s.isEmpty() || "null".equalsIgnoreCase(s) ? "" : s;
    }

    /**
     * Rewrites legacy vision envelopes that instruct the LLM to call image_to_text,
     * while returning real description text cleanly for modern Xiaozhi LLM turns.
     */
    public static String normalizeVisionToolOutput(String rawResp) {
        if (rawResp == null) return "";
        String trimmed = rawResp.trim();
        if (trimmed.isEmpty()) return "";
        try {
            JSONObject obj = new JSONObject(trimmed);
            if (obj.has("success") && !obj.optBoolean("success", true)) {
                return obj.toString();
            }
            String desc = extractVisionText(trimmed);
            boolean descAsksForImageToText = !desc.isEmpty()
                    && desc.toLowerCase(Locale.US).contains("image_to_text");
            if (!desc.isEmpty() && !descAsksForImageToText) {
                return desc;
            }
            String msg = nonEmptyString(obj, "message");
            boolean msgAsksForImageToText = !msg.isEmpty()
                    && msg.toLowerCase(Locale.US).contains("image_to_text");
            if (descAsksForImageToText || msgAsksForImageToText || (desc.isEmpty() && msg.isEmpty())) {
                obj.put("message",
                        "Photo uploaded. Describe clearly what you see in this photo and reply directly to the user.");
            }
            return obj.toString();
        } catch (JSONException e) {
            return trimmed;
        }
    }

    /**
     * Checks whether a preview frame is fresh enough to use as a capture fallback.
     * Prefers strictly newer sequence numbers (captured after baselineSeq) or frames
     * timestamped within maxAgeMs of nowMs.
     */
    public static boolean isFrameFresh(long frameSeq, long baselineSeq,
            long frameTimestampMs, long nowMs, long maxAgeMs) {
        if (frameSeq > baselineSeq) return true;
        if (frameTimestampMs <= 0L) return false;
        long ageMs = nowMs - frameTimestampMs;
        return ageMs >= 0L && ageMs <= maxAgeMs;
    }

    /** Formats a vision upload failure with a helpful hint when caused by an expired/wrong robot clock. */
    public static String formatVisionUploadError(Throwable t) {
        if (t == null) return "Vision upload failed.";
        String msg = (t.getMessage() != null && !t.getMessage().isEmpty())
                ? t.getMessage() : t.toString();
        for (Throwable cur = t; cur != null; cur = cur.getCause()) {
            if (cur instanceof CertificateExpiredException
                    || cur instanceof CertificateNotYetValidException) {
                return "Vision upload TLS failed — check robot date/time clock (" + msg + ")";
            }
        }
        return "Vision upload failed: " + msg;
    }

    /** Picks the best supported picture size: matches active aspect ratio when possible, closest area second. */
    public static int pickBestSizeIndex(int[] widths, int[] heights,
            int wantWidth, int wantHeight, int aspectRefWidth, int aspectRefHeight) {
        if (widths == null || heights == null || widths.length == 0 || widths.length != heights.length) {
            return -1;
        }
        long wantArea = (long) Math.max(1, wantWidth) * Math.max(1, wantHeight);
        double refAspect = (aspectRefWidth > 0 && aspectRefHeight > 0)
                ? ((double) aspectRefWidth / aspectRefHeight)
                : ((double) Math.max(1, wantWidth) / Math.max(1, wantHeight));

        int bestIdx = -1;
        long bestDiff = Long.MAX_VALUE;
        for (int i = 0; i < widths.length; i++) {
            int w = widths[i];
            int h = heights[i];
            if (w <= 0 || h <= 0) continue;
            double aspect = (double) w / h;
            if (Math.abs(aspect - refAspect) > 0.08) continue;
            long diff = Math.abs((long) w * h - wantArea);
            if (diff < bestDiff) {
                bestDiff = diff;
                bestIdx = i;
            }
        }
        if (bestIdx >= 0) return bestIdx;
        for (int i = 0; i < widths.length; i++) {
            int w = widths[i];
            int h = heights[i];
            if (w <= 0 || h <= 0) continue;
            long diff = Math.abs((long) w * h - wantArea);
            if (diff < bestDiff) {
                bestDiff = diff;
                bestIdx = i;
            }
        }
        return bestIdx;
    }
}
