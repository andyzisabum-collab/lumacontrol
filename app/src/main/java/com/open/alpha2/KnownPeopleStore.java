package com.open.alpha2;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

/**
 * Persistent Known People directory for Open Alpha2 camera person recognition.
 *
 * <p>Stores each enrolled person's name, appearance note, compact JPEG thumbnail, and
 * 76-dim visual signature in SharedPreferences so Alpha2 can recognize them both locally
 * and via Xiaozhi AI Vision, and immediately tell Xiaozhi who it sees to greet them.
 */
public final class KnownPeopleStore {
    private static final String PREF_KEY = "autonomy_known_people_v1";
    private static final int MAX_PEOPLE = 24;
    /** Minimum cosine similarity for a confident local face/portrait match. */
    public static final float LOCAL_MATCH_THRESHOLD = 0.68f;

    public static final class PersonProfile {
        public final String id;
        public final String name;
        public final String note;
        public final String thumbBase64;
        public final float[] signature;
        public final long createdAtMs;
        public long lastSeenAtMs;

        public PersonProfile(String id, String name, String note, String thumbBase64,
                float[] signature, long createdAtMs, long lastSeenAtMs) {
            this.id = id;
            this.name = name;
            this.note = note;
            this.thumbBase64 = thumbBase64;
            this.signature = signature;
            this.createdAtMs = createdAtMs;
            this.lastSeenAtMs = lastSeenAtMs;
        }
    }

    public static final class MatchResult {
        public final PersonProfile profile;
        public final float score;

        public MatchResult(PersonProfile profile, float score) {
            this.profile = profile;
            this.score = score;
        }
    }

    private final SharedPreferences prefs;
    private final List<PersonProfile> people = new ArrayList<>();

    public KnownPeopleStore(Context context) {
        this.prefs = context.getApplicationContext()
                .getSharedPreferences(MainActivity.PREFS_NAME, Context.MODE_PRIVATE);
        loadLocked();
    }

    public synchronized List<PersonProfile> list() {
        return new ArrayList<>(people);
    }

    public synchronized int count() {
        return people.size();
    }

    public synchronized PersonProfile upsert(String name, String note, String thumbBase64, float[] signature) {
        String cleanName = name == null ? "" : name.trim();
        if (cleanName.isEmpty()) return null;
        if (cleanName.length() > 40) cleanName = cleanName.substring(0, 40).trim();
        String cleanNote = note == null ? "" : note.trim();
        if (cleanNote.length() > 160) cleanNote = cleanNote.substring(0, 160).trim();
        String cleanThumb = thumbBase64 == null ? "" : thumbBase64;
        long now = System.currentTimeMillis();

        // Update existing person if same name (case-insensitive)
        for (int i = 0; i < people.size(); i++) {
            PersonProfile existing = people.get(i);
            if (existing.name.equalsIgnoreCase(cleanName)) {
                String mergedNote = !cleanNote.isEmpty() ? cleanNote : existing.note;
                String mergedThumb = !cleanThumb.isEmpty() ? cleanThumb : existing.thumbBase64;
                float[] mergedSig = (signature != null && signature.length == CameraPerception.SIGNATURE_DIM)
                        ? signature : existing.signature;
                PersonProfile updated = new PersonProfile(
                        existing.id, cleanName, mergedNote, mergedThumb, mergedSig,
                        existing.createdAtMs, now);
                people.set(i, updated);
                saveLocked();
                return updated;
            }
        }

        if (people.size() >= MAX_PEOPLE) {
            people.remove(people.size() - 1);
        }
        String id = UUID.randomUUID().toString().substring(0, 8);
        PersonProfile created = new PersonProfile(id, cleanName, cleanNote, cleanThumb, signature, now, now);
        people.add(0, created);
        saveLocked();
        return created;
    }

    public synchronized boolean deleteById(String id) {
        if (id == null || id.trim().isEmpty()) return false;
        for (int i = 0; i < people.size(); i++) {
            if (people.get(i).id.equals(id.trim())) {
                people.remove(i);
                saveLocked();
                return true;
            }
        }
        return false;
    }

    public synchronized void markSeen(String name) {
        if (name == null || name.trim().isEmpty()) return;
        for (PersonProfile p : people) {
            if (p.name.equalsIgnoreCase(name.trim())) {
                p.lastSeenAtMs = System.currentTimeMillis();
                saveLocked();
                return;
            }
        }
    }

    private static boolean isWordChar(char c) {
        return (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9') || c == '_';
    }

    private static boolean containsWholeName(String textLower, String nameLower) {
        if (textLower == null || nameLower == null || nameLower.isEmpty()) return false;
        boolean asciiEdgeStart = isWordChar(nameLower.charAt(0));
        boolean asciiEdgeEnd = isWordChar(nameLower.charAt(nameLower.length() - 1));
        int from = 0;
        while (from <= textLower.length() - nameLower.length()) {
            int idx = textLower.indexOf(nameLower, from);
            if (idx < 0) return false;
            boolean okStart = !asciiEdgeStart || idx == 0 || !isWordChar(textLower.charAt(idx - 1));
            int end = idx + nameLower.length();
            boolean okEnd = !asciiEdgeEnd || end >= textLower.length() || !isWordChar(textLower.charAt(end));
            if (okStart && okEnd) return true;
            from = idx + 1;
        }
        return false;
    }

    /** Resolves an AI-returned name against enrolled profiles (case-insensitive / word-boundary safe). */
    public synchronized PersonProfile findByName(String candidate) {
        if (candidate == null || candidate.trim().isEmpty()) return null;
        String low = candidate.trim().toLowerCase(Locale.US);
        for (PersonProfile p : people) {
            if (p.name.toLowerCase(Locale.US).equals(low)) return p;
        }
        for (PersonProfile p : people) {
            String pn = p.name.toLowerCase(Locale.US);
            if (pn.length() >= 2 && containsWholeName(low, pn)) return p;
            if (low.length() >= 2 && containsWholeName(pn, low)) return p;
        }
        return null;
    }

    /** Scans a free-form AI text response for any enrolled person's exact name (word-boundary safe). */
    public synchronized PersonProfile findMentionedInText(String text) {
        if (text == null || text.isEmpty()) return null;
        String low = text.toLowerCase(Locale.US);
        for (PersonProfile p : people) {
            String pn = p.name.toLowerCase(Locale.US);
            if (pn.length() >= 2 && containsWholeName(low, pn)) {
                return p;
            }
        }
        return null;
    }

    /** Finds the closest locally matching enrolled profile by visual face/portrait signature. */
    public synchronized MatchResult matchSignature(float[] querySig) {
        if (querySig == null || querySig.length != CameraPerception.SIGNATURE_DIM) return null;
        PersonProfile best = null;
        float bestScore = 0f;
        for (PersonProfile p : people) {
            if (p.signature == null || p.signature.length != CameraPerception.SIGNATURE_DIM) continue;
            float s = CameraPerception.compareSignatures(querySig, p.signature);
            if (s > bestScore) {
                bestScore = s;
                best = p;
            }
        }
        if (best == null) return null;
        return new MatchResult(best, bestScore);
    }

    /** Formats enrolled people roster for AI Vision prompts so Vision AI knows their names & traits. */
    public synchronized String formatRosterForPrompt() {
        if (people.isEmpty()) return "";
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < people.size(); i++) {
            PersonProfile p = people.get(i);
            if (i > 0) sb.append("; ");
            sb.append(p.name);
            if (p.note != null && !p.note.isEmpty()) {
                sb.append(" (").append(p.note).append(")");
            }
        }
        return sb.toString();
    }

    public synchronized JSONArray toJsonArray() {
        JSONArray arr = new JSONArray();
        for (PersonProfile p : people) {
            try {
                JSONObject o = new JSONObject();
                o.put("id", p.id);
                o.put("name", p.name);
                o.put("note", p.note);
                o.put("thumbBase64", p.thumbBase64);
                o.put("hasSignature", p.signature != null && p.signature.length == CameraPerception.SIGNATURE_DIM);
                o.put("createdAtMs", p.createdAtMs);
                o.put("lastSeenAtMs", p.lastSeenAtMs);
                arr.put(o);
            } catch (Throwable ignored) {}
        }
        return arr;
    }

    private void loadLocked() {
        people.clear();
        String raw = prefs.getString(PREF_KEY, "");
        if (raw == null || raw.isEmpty()) return;
        try {
            JSONArray arr = new JSONArray(raw);
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o == null) continue;
                String id = o.optString("id", "");
                String name = o.optString("name", "");
                if (id.isEmpty() || name.isEmpty()) continue;
                String note = o.optString("note", "");
                String thumb = o.optString("thumbBase64", "");
                long created = o.optLong("createdAtMs", 0L);
                long seen = o.optLong("lastSeenAtMs", 0L);
                float[] sig = null;
                JSONArray sa = o.optJSONArray("sig");
                if (sa != null && sa.length() == CameraPerception.SIGNATURE_DIM) {
                    sig = new float[CameraPerception.SIGNATURE_DIM];
                    for (int j = 0; j < sig.length; j++) {
                        sig[j] = (float) sa.optDouble(j, 0.0);
                    }
                }
                people.add(new PersonProfile(id, name, note, thumb, sig, created, seen));
            }
        } catch (Throwable ignored) {}
    }

    private void saveLocked() {
        try {
            JSONArray arr = new JSONArray();
            for (PersonProfile p : people) {
                JSONObject o = new JSONObject();
                o.put("id", p.id);
                o.put("name", p.name);
                o.put("note", p.note);
                o.put("thumbBase64", p.thumbBase64);
                o.put("createdAtMs", p.createdAtMs);
                o.put("lastSeenAtMs", p.lastSeenAtMs);
                if (p.signature != null && p.signature.length == CameraPerception.SIGNATURE_DIM) {
                    JSONArray sa = new JSONArray();
                    for (float v : p.signature) {
                        sa.put(Math.round(v * 10000.0) / 10000.0);
                    }
                    o.put("sig", sa);
                }
                arr.put(o);
            }
            prefs.edit().putString(PREF_KEY, arr.toString()).apply();
        } catch (Throwable ignored) {}
    }
}
