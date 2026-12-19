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
    /** Minimum cosine similarity for a confident legacy V1 local face/portrait match. */
    public static final float LOCAL_MATCH_THRESHOLD = 0.68f;
    /** Minimum cosine similarity for a confident V2 gradient/chrominance local face match. */
    public static final float LOCAL_V2_MATCH_THRESHOLD = 0.72f;
    /** High-confidence V2 score that commits immediately without waiting for a second frame. */
    public static final float LOCAL_V2_HIGH_CONF_THRESHOLD = 0.80f;
    /** High-confidence legacy V1 score that commits immediately without waiting for a second frame. */
    public static final float LOCAL_V1_HIGH_CONF_THRESHOLD = 0.78f;
    /** Required margin over the runner-up person to prevent misidentifying similar faces. */
    public static final float MIN_AMBIGUITY_MARGIN = 0.04f;
    /** Absolute match score high enough to bypass runner-up margin rejection. */
    public static final float AMBIGUITY_BYPASS_SCORE = 0.84f;
    /** Maximum diverse V2 samples retained per person. */
    public static final int MAX_SAMPLES_V2 = 3;

    public static final class PersonProfile {
        public final String id;
        public final String name;
        public final String note;
        public final String thumbBase64;
        public final float[] signature;
        public final float[] signatureV2;
        public final List<float[]> samplesV2;
        public final long createdAtMs;
        public long lastSeenAtMs;

        public PersonProfile(String id, String name, String note, String thumbBase64,
                float[] signature, long createdAtMs, long lastSeenAtMs) {
            this(id, name, note, thumbBase64, signature, null, null, createdAtMs, lastSeenAtMs);
        }

        public PersonProfile(String id, String name, String note, String thumbBase64,
                float[] signature, float[] signatureV2, List<float[]> samplesV2,
                long createdAtMs, long lastSeenAtMs) {
            this.id = id;
            this.name = name;
            this.note = note;
            this.thumbBase64 = thumbBase64;
            this.signature = signature;
            this.signatureV2 = signatureV2;
            List<float[]> list = new ArrayList<>();
            if (samplesV2 != null) {
                for (float[] s : samplesV2) {
                    if (s != null && s.length == CameraPerception.SIGNATURE_V2_DIM && list.size() < MAX_SAMPLES_V2) {
                        list.add(s);
                    }
                }
            }
            if (list.isEmpty() && signatureV2 != null && signatureV2.length == CameraPerception.SIGNATURE_V2_DIM) {
                list.add(signatureV2);
            }
            this.samplesV2 = list;
            this.createdAtMs = createdAtMs;
            this.lastSeenAtMs = lastSeenAtMs;
        }
    }

    public static final class MatchResult {
        public final PersonProfile profile;
        public final float score;
        public final float margin;
        public final boolean isV2;

        public MatchResult(PersonProfile profile, float score) {
            this(profile, score, 1f, false);
        }

        public MatchResult(PersonProfile profile, float score, float margin, boolean isV2) {
            this.profile = profile;
            this.score = score;
            this.margin = margin;
            this.isV2 = isV2;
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
        return upsert(name, note, thumbBase64, signature, null);
    }

    public synchronized PersonProfile upsert(String name, String note, String thumbBase64,
            float[] signature, float[] signatureV2) {
        String cleanName = name == null ? "" : name.trim();
        if (cleanName.isEmpty()) return null;
        if (cleanName.length() > 40) cleanName = cleanName.substring(0, 40).trim();
        String cleanNote = note == null ? "" : note.trim();
        if (cleanNote.length() > 160) cleanNote = cleanNote.substring(0, 160).trim();
        String cleanThumb = thumbBase64 == null ? "" : thumbBase64;
        long now = System.currentTimeMillis();
        boolean validV2 = signatureV2 != null && signatureV2.length == CameraPerception.SIGNATURE_V2_DIM;

        // Update existing person if same name (case-insensitive)
        for (int i = 0; i < people.size(); i++) {
            PersonProfile existing = people.get(i);
            if (existing.name.equalsIgnoreCase(cleanName)) {
                String mergedNote = !cleanNote.isEmpty() ? cleanNote : existing.note;
                String mergedThumb = !cleanThumb.isEmpty() ? cleanThumb : existing.thumbBase64;
                float[] mergedSig = (signature != null && signature.length == CameraPerception.SIGNATURE_DIM)
                        ? signature : existing.signature;
                float[] mergedV2 = validV2 ? signatureV2 : existing.signatureV2;
                List<float[]> mergedSamples = new ArrayList<>(existing.samplesV2);
                if (validV2) {
                    addDiverseSampleLocked(mergedSamples, signatureV2, true);
                }
                PersonProfile updated = new PersonProfile(
                        existing.id, cleanName, mergedNote, mergedThumb, mergedSig,
                        mergedV2, mergedSamples, existing.createdAtMs, now);
                people.set(i, updated);
                saveLocked();
                return updated;
            }
        }

        if (people.size() >= MAX_PEOPLE) {
            people.remove(people.size() - 1);
        }
        String id = UUID.randomUUID().toString().substring(0, 8);
        List<float[]> initialSamples = new ArrayList<>();
        if (validV2) initialSamples.add(signatureV2);
        PersonProfile created = new PersonProfile(
                id, cleanName, cleanNote, cleanThumb, signature,
                validV2 ? signatureV2 : null, initialSamples, now, now);
        people.add(0, created);
        saveLocked();
        return created;
    }

    /**
     * Stores an initial V2 face signature or adds a diverse sample (up to {@link #MAX_SAMPLES_V2})
     * so recognition adapts cleanly across lighting and head angles.
     */
    public synchronized boolean updateV2Sample(String name, float[] sigV2, boolean force) {
        if (name == null || name.trim().isEmpty()
                || sigV2 == null || sigV2.length != CameraPerception.SIGNATURE_V2_DIM) {
            return false;
        }
        String cleanName = name.trim();
        for (int i = 0; i < people.size(); i++) {
            PersonProfile existing = people.get(i);
            if (!existing.name.equalsIgnoreCase(cleanName)) continue;
            List<float[]> merged = new ArrayList<>(existing.samplesV2);
            boolean changed = addDiverseSampleLocked(merged, sigV2, force);
            if (!changed && existing.signatureV2 != null) return false;
            float[] primaryV2 = existing.signatureV2 != null ? existing.signatureV2 : sigV2;
            PersonProfile updated = new PersonProfile(
                    existing.id, existing.name, existing.note, existing.thumbBase64,
                    existing.signature, primaryV2, merged, existing.createdAtMs, existing.lastSeenAtMs);
            people.set(i, updated);
            saveLocked();
            return true;
        }
        return false;
    }

    private static boolean addDiverseSampleLocked(List<float[]> samples, float[] candidate, boolean force) {
        if (candidate == null || candidate.length != CameraPerception.SIGNATURE_V2_DIM) return false;
        if (samples.isEmpty()) {
            samples.add(candidate);
            return true;
        }
        float maxSim = 0f;
        for (float[] s : samples) {
            float sim = CameraPerception.compareSignatures(candidate, s);
            if (sim > maxSim) maxSim = sim;
        }
        // Reject near-duplicates so slots cover distinct lighting/angles, and reject outliers unless forced
        if (maxSim >= 0.94f) return false;
        if (!force && maxSim < 0.76f) return false;
        if (samples.size() < MAX_SAMPLES_V2) {
            samples.add(candidate);
        } else {
            // Keep index 0 (original enrollment anchor) and rotate newer adaptation slots
            samples.set(1, samples.get(2));
            samples.set(2, candidate);
        }
        return true;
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

    /** Finds the closest locally matching enrolled profile using legacy V1 signature. */
    public synchronized MatchResult matchSignature(float[] querySig) {
        if (querySig == null || querySig.length != CameraPerception.SIGNATURE_DIM) return null;
        PersonProfile best = null;
        float bestScore = 0f;
        float secondScore = 0f;
        for (PersonProfile p : people) {
            if (p.signature == null || p.signature.length != CameraPerception.SIGNATURE_DIM) continue;
            float s = CameraPerception.compareSignatures(querySig, p.signature);
            if (s > bestScore) {
                secondScore = bestScore;
                bestScore = s;
                best = p;
            } else if (s > secondScore) {
                secondScore = s;
            }
        }
        if (best == null) return null;
        float margin = people.size() > 1 ? (bestScore - secondScore) : 1f;
        return new MatchResult(best, bestScore, margin, false);
    }

    /** Prefers multi-sample V2 matching with ambiguity margin guard; falls back to V1 for legacy profiles. */
    public synchronized MatchResult matchFace(float[] querySigV1, float[] querySigV2) {
        if (querySigV2 != null && querySigV2.length == CameraPerception.SIGNATURE_V2_DIM) {
            return matchFace(querySigV1, new float[][]{querySigV2});
        }
        return matchFace(querySigV1, (float[][]) null);
    }

    /**
     * Matches shifted V2 probes against all enrolled V2 multi-sample profiles, enforcing a
     * runner-up margin guard to prevent false IDs between similar people. Falls back to V1
     * when no V2 profile is available or only legacy profiles are enrolled.
     */
    public synchronized MatchResult matchFace(float[] querySigV1, float[][] queryV2Probes) {
        int v2ProfileCount = 0;
        PersonProfile bestV2 = null;
        float bestV2Score = 0f;
        float secondV2Score = 0f;

        if (queryV2Probes != null && queryV2Probes.length > 0) {
            for (PersonProfile p : people) {
                if (p.samplesV2.isEmpty()) continue;
                v2ProfileCount++;
                float personBest = 0f;
                for (float[] probe : queryV2Probes) {
                    if (probe == null || probe.length != CameraPerception.SIGNATURE_V2_DIM) continue;
                    for (float[] sample : p.samplesV2) {
                        float s = CameraPerception.compareSignatures(probe, sample);
                        if (s > personBest) personBest = s;
                    }
                }
                if (personBest > bestV2Score) {
                    secondV2Score = bestV2Score;
                    bestV2Score = personBest;
                    bestV2 = p;
                } else if (personBest > secondV2Score) {
                    secondV2Score = personBest;
                }
            }
        }

        if (bestV2 != null) {
            float margin = v2ProfileCount > 1 ? (bestV2Score - secondV2Score) : 1f;
            boolean clearWinner = bestV2Score >= AMBIGUITY_BYPASS_SCORE || margin >= MIN_AMBIGUITY_MARGIN;
            if (bestV2Score >= LOCAL_V2_MATCH_THRESHOLD && clearWinner) {
                return new MatchResult(bestV2, bestV2Score, margin, true);
            }
            // If all profiles have V2 samples, don't let weaker V1 override a rejected/ambiguous V2 check
            if (v2ProfileCount >= people.size()) {
                return clearWinner ? new MatchResult(bestV2, bestV2Score, margin, true) : null;
            }
        }

        // Fallback to upgraded V1 signature for legacy profiles without V2 vectors yet
        MatchResult v1 = matchSignature(querySigV1);
        if (v1 == null) return null;
        boolean clearV1 = v1.score >= AMBIGUITY_BYPASS_SCORE || v1.margin >= MIN_AMBIGUITY_MARGIN;
        return clearV1 ? v1 : null;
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
                o.put("hasSignature", (p.signature != null && p.signature.length == CameraPerception.SIGNATURE_DIM)
                        || !p.samplesV2.isEmpty());
                o.put("samplesV2Count", p.samplesV2.size());
                o.put("createdAtMs", p.createdAtMs);
                o.put("lastSeenAtMs", p.lastSeenAtMs);
                arr.put(o);
            } catch (Throwable ignored) {}
        }
        return arr;
    }

    private static JSONArray encodeVector(float[] v) throws org.json.JSONException {
        JSONArray sa = new JSONArray();
        for (float val : v) {
            sa.put(Math.round(val * 10000.0) / 10000.0);
        }
        return sa;
    }

    private static float[] decodeVector(JSONArray sa, int expectedLen) {
        if (sa == null || sa.length() != expectedLen) return null;
        float[] v = new float[expectedLen];
        for (int j = 0; j < expectedLen; j++) {
            v[j] = (float) sa.optDouble(j, 0.0);
        }
        return v;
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
                float[] sig = decodeVector(o.optJSONArray("sig"), CameraPerception.SIGNATURE_DIM);
                float[] sigV2 = decodeVector(o.optJSONArray("sigV2"), CameraPerception.SIGNATURE_V2_DIM);
                List<float[]> samplesV2 = new ArrayList<>();
                JSONArray samplesArr = o.optJSONArray("samplesV2");
                if (samplesArr != null) {
                    for (int k = 0; k < samplesArr.length() && samplesV2.size() < MAX_SAMPLES_V2; k++) {
                        float[] s = decodeVector(samplesArr.optJSONArray(k), CameraPerception.SIGNATURE_V2_DIM);
                        if (s != null) samplesV2.add(s);
                    }
                }
                people.add(new PersonProfile(id, name, note, thumb, sig, sigV2, samplesV2, created, seen));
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
                    o.put("sig", encodeVector(p.signature));
                }
                if (p.signatureV2 != null && p.signatureV2.length == CameraPerception.SIGNATURE_V2_DIM) {
                    o.put("sigV2", encodeVector(p.signatureV2));
                }
                if (!p.samplesV2.isEmpty()) {
                    JSONArray samplesArr = new JSONArray();
                    for (float[] s : p.samplesV2) {
                        if (s != null && s.length == CameraPerception.SIGNATURE_V2_DIM) {
                            samplesArr.put(encodeVector(s));
                        }
                    }
                    o.put("samplesV2", samplesArr);
                }
                arr.put(o);
            }
            prefs.edit().putString(PREF_KEY, arr.toString()).apply();
        } catch (Throwable ignored) {}
    }
}
