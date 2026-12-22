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
 * <p>Stores each enrolled person's name, appearance note, compact JPEG face thumbnail,
 * up to {@link #MAX_SAMPLES_V3} eye-aligned V3 discriminative face signatures, and optional
 * legacy V1/V2 signatures in SharedPreferences.
 *
 * <p>Matching combines multi-sample raw V3 block similarity, a per-block minimum agreement guard,
 * and gallery-centered (Eigenface residual) cosine similarity whenever 2+ V3 profiles are enrolled.
 * This cancels out the shared "generic human face" bias, prevents newly enrolled index-0 profiles
 * from hijacking all faces, and rejects unknown strangers cleanly instead of guessing.
 */
public final class KnownPeopleStore {
    private static final String PREF_KEY = "autonomy_known_people_v1";
    private static final int MAX_PEOPLE = 24;

    // ── Legacy V1 / V2 tightened thresholds (used ONLY when zero V3 profiles exist) ──
    public static final float LOCAL_MATCH_THRESHOLD = 0.80f;
    public static final float LOCAL_V2_MATCH_THRESHOLD = 0.82f;
    public static final float LOCAL_V2_HIGH_CONF_THRESHOLD = 0.90f;
    public static final float LOCAL_V1_HIGH_CONF_THRESHOLD = 0.88f;
    public static final float MIN_AMBIGUITY_MARGIN = 0.06f;
    public static final float AMBIGUITY_BYPASS_SCORE = 0.94f;
    public static final int MAX_SAMPLES_V2 = 3;

    // ── Eye-aligned V3 thresholds (calibrated on JVM synthetic gallery tests) ──
    /** Minimum raw V3 score when only 1 V3 person is enrolled (higher because no gallery mean exists). */
    public static final float LOCAL_V3_SINGLE_THRESHOLD = 0.87f;
    /** Minimum single-block score (DoG / HOG / contrast) for a 1-person V3 match. */
    public static final float LOCAL_V3_SINGLE_MIN_BLOCK = 0.72f;
    /** Minimum raw V3 score when 2+ V3 people are enrolled (paired with residual check). */
    public static final float LOCAL_V3_MULTI_THRESHOLD = 0.80f;
    /** Minimum single-block score (DoG / HOG / contrast) when 2+ V3 people are enrolled. */
    public static final float LOCAL_V3_MULTI_MIN_BLOCK = 0.72f;
    /** Minimum gallery-centered (residual) cosine similarity in [-1, 1] for 3+ V3 profiles. */
    public static final float LOCAL_V3_MIN_RESIDUAL = 0.38f;
    /** Minimum gallery-centered (residual) cosine similarity for 2-person V3 gallery. */
    public static final float LOCAL_V3_MIN_RESIDUAL_PAIR = 0.25f;
    /** Minimum lead over the runner-up in gallery-centered residual cosine. */
    public static final float LOCAL_V3_MIN_RESIDUAL_MARGIN = 0.16f;
    /** Minimum lead over the runner-up in raw V3 similarity. */
    public static final float LOCAL_V3_MIN_RAW_MARGIN = 0.025f;
    /** Single-frame high-confidence threshold (still requires clear margin when 2+ people). */
    public static final float LOCAL_V3_HIGH_CONF_THRESHOLD = 0.91f;
    /** High-confidence residual threshold to commit immediately on 1 frame. */
    public static final float LOCAL_V3_HIGH_CONF_RESIDUAL = 0.62f;
    /** Maximum diverse eye-aligned V3 face samples retained per person. */
    public static final int MAX_SAMPLES_V3 = 5;

    public static final class PersonProfile {
        public final String id;
        public final String name;
        public final String note;
        public final String thumbBase64;
        public final float[] signature;
        public final float[] signatureV2;
        public final List<float[]> samplesV2;
        public final List<float[]> samplesV3;
        public final long createdAtMs;
        public long lastSeenAtMs;

        public PersonProfile(String id, String name, String note, String thumbBase64,
                float[] signature, long createdAtMs, long lastSeenAtMs) {
            this(id, name, note, thumbBase64, signature, null, null, null, createdAtMs, lastSeenAtMs);
        }

        public PersonProfile(String id, String name, String note, String thumbBase64,
                float[] signature, float[] signatureV2, List<float[]> samplesV2,
                long createdAtMs, long lastSeenAtMs) {
            this(id, name, note, thumbBase64, signature, signatureV2, samplesV2, null, createdAtMs, lastSeenAtMs);
        }

        public PersonProfile(String id, String name, String note, String thumbBase64,
                float[] signature, float[] signatureV2, List<float[]> samplesV2,
                List<float[]> samplesV3, long createdAtMs, long lastSeenAtMs) {
            this.id = id;
            this.name = name;
            this.note = note;
            this.thumbBase64 = thumbBase64;
            this.signature = signature;
            this.signatureV2 = signatureV2;
            List<float[]> listV2 = new ArrayList<>();
            if (samplesV2 != null) {
                for (float[] s : samplesV2) {
                    if (s != null && s.length == CameraPerception.SIGNATURE_V2_DIM && listV2.size() < MAX_SAMPLES_V2) {
                        listV2.add(s);
                    }
                }
            }
            if (listV2.isEmpty() && signatureV2 != null && signatureV2.length == CameraPerception.SIGNATURE_V2_DIM) {
                listV2.add(signatureV2);
            }
            this.samplesV2 = listV2;

            List<float[]> listV3 = new ArrayList<>();
            if (samplesV3 != null) {
                for (float[] s : samplesV3) {
                    if (s != null && s.length == CameraPerception.SIGNATURE_V3_DIM && listV3.size() < MAX_SAMPLES_V3) {
                        listV3.add(s);
                    }
                }
            }
            this.samplesV3 = listV3;
            this.createdAtMs = createdAtMs;
            this.lastSeenAtMs = lastSeenAtMs;
        }

        public boolean hasV3() {
            return !samplesV3.isEmpty();
        }
    }

    public static final class MatchResult {
        public final PersonProfile profile;
        public final float score;
        public final float secondScore;
        public final float margin;
        public final float residualScore;
        public final float residualMargin;
        public final float minBlockScore;
        public final String runnerUpName;
        public final boolean isV2;
        public final int matchVersion; // 3, 2, or 1
        public final boolean accepted;
        public final boolean ambiguous;

        public MatchResult(PersonProfile profile, float score) {
            this(profile, score, 0f, 1f, 0f, 1f, score, "", false, 1, true, false);
        }

        public MatchResult(PersonProfile profile, float score, float margin, boolean isV2) {
            this(profile, score, 0f, margin, 0f, 1f, score, "", isV2, isV2 ? 2 : 1, true, false);
        }

        public MatchResult(PersonProfile profile, float score, float secondScore, float margin,
                float residualScore, float residualMargin, float minBlockScore,
                String runnerUpName, boolean isV2, int matchVersion,
                boolean accepted, boolean ambiguous) {
            this.profile = profile;
            this.score = score;
            this.secondScore = secondScore;
            this.margin = margin;
            this.residualScore = residualScore;
            this.residualMargin = residualMargin;
            this.minBlockScore = minBlockScore;
            this.runnerUpName = runnerUpName != null ? runnerUpName : "";
            this.isV2 = isV2;
            this.matchVersion = matchVersion;
            this.accepted = accepted;
            this.ambiguous = ambiguous;
        }
    }

    private final SharedPreferences prefs;
    private final List<PersonProfile> people = new ArrayList<>();

    public KnownPeopleStore(Context context) {
        this.prefs = context.getApplicationContext()
                .getSharedPreferences(MainActivity.PREFS_NAME, Context.MODE_PRIVATE);
        loadLocked();
    }

    /** Package/test constructor for pure-JVM verification without Android Context. */
    KnownPeopleStore() {
        this.prefs = null;
    }

    public synchronized List<PersonProfile> list() {
        return new ArrayList<>(people);
    }

    public synchronized int count() {
        return people.size();
    }

    public synchronized int countV3Profiles() {
        int n = 0;
        for (PersonProfile p : people) {
            if (p.hasV3()) n++;
        }
        return n;
    }

    public synchronized PersonProfile upsert(String name, String note, String thumbBase64, float[] signature) {
        return upsertWithV3(name, note, thumbBase64, signature, null, null);
    }

    public synchronized PersonProfile upsert(String name, String note, String thumbBase64,
            float[] signature, float[] signatureV2) {
        return upsertWithV3(name, note, thumbBase64, signature, signatureV2, null);
    }

    /**
     * Inserts or updates a person with 1 or more eye-aligned V3 face samples captured during
     * explicit enrollment/re-enrollment. Keeps legacy V1/V2 signatures optional for migration.
     */
    public synchronized PersonProfile upsertWithV3(String name, String note, String thumbBase64,
            float[] signature, float[] signatureV2, List<float[]> newV3Samples) {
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
                List<float[]> mergedV2Samples = new ArrayList<>(existing.samplesV2);
                if (validV2) {
                    addDiverseV2SampleLocked(mergedV2Samples, signatureV2, true);
                }
                List<float[]> mergedV3Samples = new ArrayList<>(existing.samplesV3);
                if (newV3Samples != null) {
                    for (float[] s3 : newV3Samples) {
                        addDiverseV3SampleLocked(mergedV3Samples, s3, true);
                    }
                }
                PersonProfile updated = new PersonProfile(
                        existing.id, cleanName, mergedNote, mergedThumb, mergedSig,
                        mergedV2, mergedV2Samples, mergedV3Samples, existing.createdAtMs, now);
                people.set(i, updated);
                saveLocked();
                return updated;
            }
        }

        if (people.size() >= MAX_PEOPLE) {
            people.remove(people.size() - 1);
        }
        String id = UUID.randomUUID().toString().substring(0, 8);
        List<float[]> initialV2 = new ArrayList<>();
        if (validV2) initialV2.add(signatureV2);
        List<float[]> initialV3 = new ArrayList<>();
        if (newV3Samples != null) {
            for (float[] s3 : newV3Samples) {
                addDiverseV3SampleLocked(initialV3, s3, true);
            }
        }
        PersonProfile created = new PersonProfile(
                id, cleanName, cleanNote, cleanThumb, signature,
                validV2 ? signatureV2 : null, initialV2, initialV3, now, now);
        people.add(0, created);
        saveLocked();
        return created;
    }

    /**
     * Updates ONLY the appearance note of an existing person (used by background AI Vision
     * enrichment). Never resurrects a deleted person and never overwrites newer face samples.
     */
    public synchronized boolean updateNoteOnly(String name, String note) {
        if (name == null || name.trim().isEmpty() || note == null || note.trim().isEmpty()) {
            return false;
        }
        String cleanName = name.trim();
        String cleanNote = note.trim();
        if (cleanNote.length() > 160) cleanNote = cleanNote.substring(0, 160).trim();
        for (int i = 0; i < people.size(); i++) {
            PersonProfile existing = people.get(i);
            if (!existing.name.equalsIgnoreCase(cleanName)) continue;
            PersonProfile updated = new PersonProfile(
                    existing.id, existing.name, cleanNote, existing.thumbBase64,
                    existing.signature, existing.signatureV2, existing.samplesV2,
                    existing.samplesV3, existing.createdAtMs, existing.lastSeenAtMs);
            people.set(i, updated);
            saveLocked();
            return true;
        }
        return false;
    }

    /**
     * Legacy V2 sample updater (kept for backwards compatibility; no longer called from
     * unverified local self-matches to prevent cross-person gallery poisoning).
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
            boolean changed = addDiverseV2SampleLocked(merged, sigV2, force);
            if (!changed && existing.signatureV2 != null) return false;
            float[] primaryV2 = existing.signatureV2 != null ? existing.signatureV2 : sigV2;
            PersonProfile updated = new PersonProfile(
                    existing.id, existing.name, existing.note, existing.thumbBase64,
                    existing.signature, primaryV2, merged, existing.samplesV3,
                    existing.createdAtMs, existing.lastSeenAtMs);
            people.set(i, updated);
            saveLocked();
            return true;
        }
        return false;
    }

    private static boolean addDiverseV3SampleLocked(List<float[]> samples, float[] candidate, boolean force) {
        if (candidate == null || candidate.length != CameraPerception.SIGNATURE_V3_DIM) return false;
        if (samples.isEmpty()) {
            samples.add(candidate);
            return true;
        }
        float maxSim = 0f;
        for (float[] s : samples) {
            float sim = CameraPerception.compareSignaturesV3(candidate, s);
            if (sim > maxSim) maxSim = sim;
        }
        // Skip near-identical burst frames so all 5 slots capture real lighting/angle diversity
        if (maxSim >= 0.965f) return false;
        if (!force && maxSim < 0.78f) return false;
        if (samples.size() < MAX_SAMPLES_V3) {
            samples.add(candidate);
        } else {
            // Keep index 0 (original enrollment anchor) and rotate oldest adaptation slot
            samples.remove(1);
            samples.add(candidate);
        }
        return true;
    }

    private static boolean addDiverseV2SampleLocked(List<float[]> samples, float[] candidate, boolean force) {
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
        if (maxSim >= 0.95f) return false;
        if (!force && maxSim < 0.80f) return false;
        if (samples.size() < MAX_SAMPLES_V2) {
            samples.add(candidate);
        } else {
            samples.set(1, samples.get(2));
            samples.set(2, candidate);
        }
        return true;
    }

    public synchronized boolean deleteById(String id) {
        return deleteByIdAndReturnName(id) != null;
    }

    public synchronized String deleteByIdAndReturnName(String id) {
        if (id == null || id.trim().isEmpty()) return null;
        for (int i = 0; i < people.size(); i++) {
            if (people.get(i).id.equals(id.trim())) {
                String removedName = people.remove(i).name;
                saveLocked();
                return removedName;
            }
        }
        return null;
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

    /**
     * Primary V3 eye-aligned matcher using multi-sample centroid blending, per-block minimum
     * agreement, and gallery-centered (residual) cosine similarity when 2+ V3 people are enrolled.
     *
     * <p>Returns a {@link MatchResult} with {@code accepted == true} ONLY when the winning person
     * passes both absolute and distinctiveness guards (so ties/strangers are cleanly rejected and
     * never bias toward index 0). If rejected, returns a diagnostic {@code MatchResult} with
     * {@code accepted == false} carrying the closest score and runner-up info for UI feedback.
     */
    public synchronized MatchResult matchFaceV3(float[][] queryV3Probes,
            float[] querySigV1, float[][] queryV2Probes) {
        if (people.isEmpty()) return null;

        List<PersonProfile> v3People = new ArrayList<>();
        for (PersonProfile p : people) {
            if (p.hasV3()) v3People.add(p);
        }

        if (!v3People.isEmpty() && queryV3Probes != null && queryV3Probes.length > 0) {
            int n = v3People.size();
            float[][] centroids = new float[n][CameraPerception.SIGNATURE_V3_DIM];
            for (int i = 0; i < n; i++) {
                centroids[i] = computeMeanVector(v3People.get(i).samplesV3);
            }

            // Select ONE shared best-aligned probe frame across the whole gallery so every
            // enrolled person is scored fairly on the exact same crop (no per-person jitter cheating).
            float[] sharedProbe = null;
            float bestProbeAlign = -1f;
            for (float[] probe : queryV3Probes) {
                if (probe == null || probe.length != CameraPerception.SIGNATURE_V3_DIM) continue;
                float align = 0f;
                for (int i = 0; i < n; i++) {
                    float s = CameraPerception.compareSignaturesV3(probe, centroids[i]);
                    if (s > align) align = s;
                }
                if (align > bestProbeAlign) {
                    bestProbeAlign = align;
                    sharedProbe = probe;
                }
            }

            if (sharedProbe != null) {
                float[] galleryMean = (n >= 2) ? computeMeanOfArrays(centroids) : null;

                float[] personRaw = new float[n];
                float[] personMinBlock = new float[n];
                float[] personResidual = new float[n];

                for (int i = 0; i < n; i++) {
                    List<float[]> samples = v3People.get(i).samplesV3;
                    float bestSample = 0f;
                    float sumSample = 0f;
                    int cnt = 0;
                    float bestMinBlk = 0f;
                    for (float[] sample : samples) {
                        float s = CameraPerception.compareSignaturesV3(sharedProbe, sample);
                        if (s > bestSample) {
                            bestSample = s;
                            bestMinBlk = CameraPerception.minBlockSimV3(sharedProbe, sample);
                        }
                        sumSample += s;
                        cnt++;
                    }
                    float meanSample = cnt > 0 ? (sumSample / cnt) : 0f;
                    personRaw[i] = (cnt >= 2) ? (0.65f * bestSample + 0.35f * meanSample) : bestSample;
                    personMinBlock[i] = bestMinBlk;
                    if (galleryMean != null) {
                        personResidual[i] = CameraPerception.compareResidualV3(
                                sharedProbe, centroids[i], galleryMean);
                    } else {
                        personResidual[i] = 0f;
                    }
                }

                // Rank by residual (when 2+ V3 profiles) or raw (when 1 V3 profile)
                int bestIdx = -1;
                int secondIdx = -1;
                float bestRankKey = -99f;
                float secondRankKey = -99f;
                float bestRawScore = -1f;
                for (int i = 0; i < n; i++) {
                    float key = (n >= 2) ? personResidual[i] : personRaw[i];
                    if (key > bestRankKey) {
                        secondRankKey = bestRankKey;
                        secondIdx = bestIdx;
                        bestRankKey = key;
                        bestIdx = i;
                    } else if (key > secondRankKey) {
                        secondRankKey = key;
                        secondIdx = i;
                    }
                    if (personRaw[i] > bestRawScore) {
                        bestRawScore = personRaw[i];
                    }
                }

                if (bestIdx >= 0) {
                    PersonProfile winner = v3People.get(bestIdx);
                    PersonProfile runner = secondIdx >= 0 ? v3People.get(secondIdx) : null;
                    float winRaw = personRaw[bestIdx];
                    float winMinBlk = personMinBlock[bestIdx];
                    float winRes = personResidual[bestIdx];
                    float rawRunner = 0f;
                    if (n >= 2) {
                        for (int i = 0; i < n; i++) {
                            if (i != bestIdx && personRaw[i] > rawRunner) rawRunner = personRaw[i];
                        }
                    }
                    float rawMargin = (n >= 2) ? (winRaw - rawRunner) : 1f;
                    float resMargin = (n >= 2) ? (winRes - secondRankKey) : 1f;

                    boolean accepted;
                    boolean ambiguous = false;
                    if (n == 1) {
                        accepted = winRaw >= LOCAL_V3_SINGLE_THRESHOLD
                                && winMinBlk >= LOCAL_V3_SINGLE_MIN_BLOCK;
                    } else {
                        float minRes = (n == 2) ? LOCAL_V3_MIN_RESIDUAL_PAIR : LOCAL_V3_MIN_RESIDUAL;
                        boolean rawOk = winRaw >= LOCAL_V3_MULTI_THRESHOLD
                                && winMinBlk >= LOCAL_V3_MULTI_MIN_BLOCK;
                        boolean resOk = winRes >= minRes;
                        boolean marginOk = resMargin >= LOCAL_V3_MIN_RESIDUAL_MARGIN
                                && rawMargin >= LOCAL_V3_MIN_RAW_MARGIN;
                        boolean rawWinnerAgrees = (winRaw >= bestRawScore - 1e-4f);
                        accepted = rawOk && resOk && marginOk && rawWinnerAgrees;
                        ambiguous = rawOk && (!marginOk || !rawWinnerAgrees);
                    }
                    return new MatchResult(
                            winner, winRaw, rawRunner, rawMargin,
                            winRes, resMargin, winMinBlk,
                            runner != null ? runner.name : "",
                            false, 3, accepted, ambiguous);
                }
            }
        }

        // Only fall back to tightened legacy V1/V2 when NO V3 profiles exist at all.
        // Once any V3 profile is enrolled, legacy profiles must be re-remembered (flagged in UI)
        // so weak V1/V2 scores can never hijack recognition.
        if (v3People.isEmpty()) {
            return matchFace(querySigV1, queryV2Probes);
        }
        return null;
    }

    /** Finds the closest locally matching enrolled profile using legacy V1 signature. */
    public synchronized MatchResult matchSignature(float[] querySig) {
        if (querySig == null || querySig.length != CameraPerception.SIGNATURE_DIM) return null;
        PersonProfile best = null;
        PersonProfile runner = null;
        float bestScore = 0f;
        float secondScore = 0f;
        for (PersonProfile p : people) {
            if (p.signature == null || p.signature.length != CameraPerception.SIGNATURE_DIM) continue;
            float s = CameraPerception.compareSignatures(querySig, p.signature);
            if (s > bestScore) {
                secondScore = bestScore;
                runner = best;
                bestScore = s;
                best = p;
            } else if (s > secondScore) {
                secondScore = s;
                runner = p;
            }
        }
        if (best == null) return null;
        float margin = people.size() > 1 ? (bestScore - secondScore) : 1f;
        boolean clear = bestScore >= AMBIGUITY_BYPASS_SCORE || margin >= MIN_AMBIGUITY_MARGIN;
        boolean accepted = bestScore >= LOCAL_MATCH_THRESHOLD && clear;
        boolean ambiguous = bestScore >= LOCAL_MATCH_THRESHOLD && !clear;
        return new MatchResult(best, bestScore, secondScore, margin, 0f, 1f, bestScore,
                runner != null ? runner.name : "", false, 1, accepted, ambiguous);
    }

    /** Legacy V1/V2 matcher with tightened thresholds (zero V3 profiles fallback). */
    public synchronized MatchResult matchFace(float[] querySigV1, float[] querySigV2) {
        if (querySigV2 != null && querySigV2.length == CameraPerception.SIGNATURE_V2_DIM) {
            return matchFace(querySigV1, new float[][]{querySigV2});
        }
        return matchFace(querySigV1, (float[][]) null);
    }

    public synchronized MatchResult matchFace(float[] querySigV1, float[][] queryV2Probes) {
        int v2ProfileCount = 0;
        PersonProfile bestV2 = null;
        PersonProfile runnerV2 = null;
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
                    runnerV2 = bestV2;
                    bestV2Score = personBest;
                    bestV2 = p;
                } else if (personBest > secondV2Score) {
                    secondV2Score = personBest;
                    runnerV2 = p;
                }
            }
        }

        if (bestV2 != null) {
            float margin = v2ProfileCount > 1 ? (bestV2Score - secondV2Score) : 1f;
            boolean clearWinner = bestV2Score >= AMBIGUITY_BYPASS_SCORE || margin >= MIN_AMBIGUITY_MARGIN;
            boolean accepted = bestV2Score >= LOCAL_V2_MATCH_THRESHOLD && clearWinner;
            boolean ambiguous = bestV2Score >= LOCAL_V2_MATCH_THRESHOLD && !clearWinner;
            if (accepted || v2ProfileCount >= people.size()) {
                return new MatchResult(bestV2, bestV2Score, secondV2Score, margin, 0f, 1f, bestV2Score,
                        runnerV2 != null ? runnerV2.name : "", true, 2, accepted, ambiguous);
            }
        }

        return matchSignature(querySigV1);
    }

    private static float[] computeMeanVector(List<float[]> vectors) {
        float[] mean = new float[CameraPerception.SIGNATURE_V3_DIM];
        if (vectors == null || vectors.isEmpty()) return mean;
        int cnt = 0;
        for (float[] v : vectors) {
            if (v == null || v.length != CameraPerception.SIGNATURE_V3_DIM) continue;
            for (int i = 0; i < mean.length; i++) mean[i] += v[i];
            cnt++;
        }
        if (cnt > 0) {
            for (int i = 0; i < mean.length; i++) mean[i] /= cnt;
        }
        return mean;
    }

    private static float[] computeMeanOfArrays(float[][] vectors) {
        float[] mean = new float[CameraPerception.SIGNATURE_V3_DIM];
        if (vectors == null || vectors.length == 0) return mean;
        for (float[] v : vectors) {
            for (int i = 0; i < mean.length; i++) mean[i] += v[i];
        }
        float inv = 1f / vectors.length;
        for (int i = 0; i < mean.length; i++) mean[i] *= inv;
        return mean;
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
                o.put("hasSignature", p.hasV3()
                        || (p.signature != null && p.signature.length == CameraPerception.SIGNATURE_DIM)
                        || !p.samplesV2.isEmpty());
                o.put("hasV3Signature", p.hasV3());
                o.put("samplesV3Count", p.samplesV3.size());
                o.put("samplesV2Count", p.samplesV2.size());
                o.put("createdAtMs", p.createdAtMs);
                o.put("lastSeenAtMs", p.lastSeenAtMs);
                arr.put(o);
            } catch (Throwable ignored) {}
        }
        return arr;
    }

    private static JSONArray encodeVector(float[] v, double scale) throws org.json.JSONException {
        JSONArray sa = new JSONArray();
        for (float val : v) {
            sa.put(Math.round(val * scale) / scale);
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
        if (prefs == null) return;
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
                List<float[]> samplesV3 = new ArrayList<>();
                JSONArray samplesV3Arr = o.optJSONArray("samplesV3");
                if (samplesV3Arr != null) {
                    for (int k = 0; k < samplesV3Arr.length() && samplesV3.size() < MAX_SAMPLES_V3; k++) {
                        float[] s = decodeVector(samplesV3Arr.optJSONArray(k), CameraPerception.SIGNATURE_V3_DIM);
                        if (s != null) samplesV3.add(s);
                    }
                }
                people.add(new PersonProfile(id, name, note, thumb, sig, sigV2, samplesV2, samplesV3, created, seen));
            }
        } catch (Throwable ignored) {}
    }

    private void saveLocked() {
        if (prefs == null) return;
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
                    o.put("sig", encodeVector(p.signature, 10000.0));
                }
                if (p.signatureV2 != null && p.signatureV2.length == CameraPerception.SIGNATURE_V2_DIM) {
                    o.put("sigV2", encodeVector(p.signatureV2, 10000.0));
                }
                if (!p.samplesV2.isEmpty()) {
                    JSONArray samplesArr = new JSONArray();
                    for (float[] s : p.samplesV2) {
                        if (s != null && s.length == CameraPerception.SIGNATURE_V2_DIM) {
                            samplesArr.put(encodeVector(s, 10000.0));
                        }
                    }
                    o.put("samplesV2", samplesArr);
                }
                if (!p.samplesV3.isEmpty()) {
                    JSONArray samplesV3Arr = new JSONArray();
                    for (float[] s : p.samplesV3) {
                        if (s != null && s.length == CameraPerception.SIGNATURE_V3_DIM) {
                            samplesV3Arr.put(encodeVector(s, 1000.0));
                        }
                    }
                    o.put("samplesV3", samplesV3Arr);
                }
                arr.put(o);
            }
            prefs.edit().putString(PREF_KEY, arr.toString()).apply();
        } catch (Throwable ignored) {}
    }
}
