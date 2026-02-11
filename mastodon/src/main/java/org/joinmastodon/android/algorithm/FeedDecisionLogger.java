package org.joinmastodon.android.algorithm;

import android.content.Context;
import android.net.Uri;
import android.util.Log;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;

import org.joinmastodon.android.BuildConfig;
import org.joinmastodon.android.MastodonApp;
import org.joinmastodon.android.model.Status;

import java.io.File;
import java.io.FileWriter;
import java.io.IOException;
import java.security.MessageDigest;
import java.time.Instant;
import java.time.format.DateTimeFormatter;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;

/**
 * Handles collection and persistence of Feed Chef decision logs.
 */
public class FeedDecisionLogger {
    private static final String TAG = "FeedChefDecisions";
    private static final String LOG_DIR = "feed_chef_logs";
    private static final int MAX_LOG_FILES = 50;

    // PERF: Compile patterns once.
    private static final Pattern UNSAFE_CHARS = Pattern.compile("[^a-zA-Z0-9._-]");
    private static final Pattern PATH_SEPARATORS = Pattern.compile("[\\\\/]");

    private final DecisionLog currentLog;
    private final Gson gson;

    // PERF: Use Maps for O(1) lookups during processing.
    private final Map<String, DecisionLog.DietDecision> dietLookup = new ConcurrentHashMap<>();

    private long pantryStartTime;
    private long dietStartTime;
    private long kitchenStartTime;

    public FeedDecisionLogger(String recipeId) {
        this.currentLog = new DecisionLog();
        this.currentLog.sessionId = UUID.randomUUID().toString();
        this.currentLog.recipeId = recipeId;
        this.currentLog.timestamp = Instant.now().toString();
        // STORAGE: Minify in release to save space.
        if (BuildConfig.DEBUG) {
            this.gson = new GsonBuilder().setPrettyPrinting().create();
        } else {
            this.gson = new Gson();
        }
    }

    // --- Pantry Stage ---

    public void startPantry() {
        pantryStartTime = System.currentTimeMillis();
    }

    public void endPantry(int fetchedCount, int deduplicatedCount, int hashtagFilteredCount) {
        currentLog.stages.pantry.fetchedCount = fetchedCount;
        currentLog.stages.pantry.deduplicatedCount = deduplicatedCount;
        currentLog.stages.pantry.hashtagFilteredCount = hashtagFilteredCount;
        currentLog.stages.pantry.durationMs = System.currentTimeMillis() - pantryStartTime;

        if (BuildConfig.DEBUG) {
            logDebug(String.format("PANTRY: fetched=%d, deduped=%d, filtered=%d, duration=%dms",
                    fetchedCount, deduplicatedCount, hashtagFilteredCount, currentLog.stages.pantry.durationMs));
        }
    }

    protected void logDebug(String message) {
        Log.d(TAG, message);
    }

    // --- Diet Stage ---

    public void startDiet() {
        dietStartTime = System.currentTimeMillis();
    }

    public void endDiet() {
        currentLog.stages.diet.durationMs = System.currentTimeMillis() - dietStartTime;
    }

    public void logNetworkReachStats(String status, int size, boolean fallback) {
        DecisionLog.NetworkReachStats stats = new DecisionLog.NetworkReachStats();
        stats.cacheStatus = status;
        stats.cacheSize = size;
        stats.fallbackActive = fallback;
        currentLog.stages.diet.networkReachStats = stats;
    }

    public void setDietInputCount(int count) {
        currentLog.stages.diet.inputCount = count;
    }

    public void setDietOutputCount(int count) {
        currentLog.stages.diet.outputCount = count;
    }

    public void logDietDecision(Status status, String verdict, String reason, String details) {
        DecisionLog.DietDecision decision = new DecisionLog.DietDecision();
        decision.postId = status.id;
        decision.author = getHostEfficiently(status);
        decision.verdict = verdict;
        decision.reason = reason;
        decision.details = details;

        synchronized (currentLog.stages.diet.decisions) {
            currentLog.stages.diet.decisions.add(decision);
        }

        if (BuildConfig.DEBUG && "FILTERED".equals(verdict)) {
            Log.d(TAG, String.format("DIET [%s]: FILTERED id=%s reason=%s (%s)",
                    decision.author, status.id, reason, details));
        }
    }

    public void logDietPassed(Status status, Map<String, Object> checks) {
        String postId = status.id;

        // PERF: O(1) Lookup instead of O(N) iteration
        dietLookup.compute(postId, (id, existing) -> {
            if (existing == null) {
                // Create new
                DecisionLog.DietDecision d = new DecisionLog.DietDecision();
                d.postId = postId;
                d.author = getHostEfficiently(status);
                d.verdict = "PASSED";
                d.checks = new HashMap<>(checks);
                return d;
            } else {
                // Update existing
                if (existing.checks == null)
                    existing.checks = new HashMap<>();
                existing.checks.putAll(checks);
                return existing;
            }
        });
    }

    // --- Kitchen Stage ---

    public void startKitchen() {
        kitchenStartTime = System.currentTimeMillis();
    }

    public void endKitchen() {
        currentLog.stages.kitchen.durationMs = System.currentTimeMillis() - kitchenStartTime;
    }

    public void logDiversityStats(Map<String, Integer> authorCounts, Map<String, Integer> instanceCounts) {
        // 1. DIAGNOSTICS: Check if we are receiving ghost data
        boolean authorsEmpty = (authorCounts == null || authorCounts.isEmpty());
        boolean instancesEmpty = (instanceCounts == null || instanceCounts.isEmpty());

        if (BuildConfig.DEBUG) {
            if (authorsEmpty || instancesEmpty) {
                Log.w(TAG, "WARNING: logDiversityStats called with EMPTY data. " +
                        "Authors: " + (authorCounts == null ? "null" : authorCounts.size()) + ", " +
                        "Instances: " + (instanceCounts == null ? "null" : instanceCounts.size()));
            } else {
                Log.d(TAG, "Logging Diversity: " + authorCounts.size() + " authors, " + instanceCounts.size()
                        + " instances.");
            }
        }

        DecisionLog.DiversityStats stats = new DecisionLog.DiversityStats();

        // 2. SAFETY: Initialize to empty maps instead of null to force empty array
        // output "[]" or "{}"
        // depending on your POJO, rather than missing fields.
        stats.authorCounts = (authorCounts != null) ? new HashMap<>(authorCounts) : new HashMap<>();
        stats.instanceCounts = (instanceCounts != null) ? new HashMap<>(instanceCounts) : new HashMap<>();

        // 3. CONCURRENCY: Ensure we aren't overwriting this while persist() is trying
        // to read it.
        synchronized (currentLog) {
            if (currentLog.stages.kitchen == null) {
                Log.e(TAG, "CRITICAL: Kitchen stage is null when logging diversity!");
                return;
            }
            currentLog.stages.kitchen.diversityStats = stats;
        }
    }

    public void setKitchenInputCount(int count) {
        currentLog.stages.kitchen.inputCount = count;
    }

    public void setKitchenOutputCount(int count) {
        currentLog.stages.kitchen.outputCount = count;
    }

    public void logHeatFilter(int percentile, double thresholdScore, int beforeCount, int afterCount) {
        DecisionLog.HeatFilterStats stats = new DecisionLog.HeatFilterStats();
        stats.percentile = percentile;
        stats.thresholdScore = thresholdScore;
        stats.beforeCount = beforeCount;
        stats.afterCount = afterCount;
        stats.filteredCount = beforeCount - afterCount;
        stats.filterRatePercent = beforeCount > 0 ? (stats.filteredCount * 100.0 / beforeCount) : 0;

        synchronized (currentLog) {
            currentLog.stages.kitchen.heatFilter = stats;
        }

        if (BuildConfig.DEBUG) {
            Log.d(TAG, String.format("KITCHEN heat_filter: P%d threshold=%.2f, filtered %d/%d (%.1f%%)",
                    percentile, thresholdScore, stats.filteredCount, beforeCount, stats.filterRatePercent));
        }
    }

    public void logKitchenScore(Status status, DecisionLog.ScoreBreakdown breakdown) {
        DecisionLog.KitchenDecision decision = new DecisionLog.KitchenDecision();
        decision.postId = status.id;
        decision.scoreBreakdown = breakdown;
        // Rank will be filled later or inferred from order

        synchronized (currentLog.stages.kitchen.decisions) {
            currentLog.stages.kitchen.decisions.add(decision);
        }

        if (BuildConfig.DEBUG) {
            // Format factors: show "N/A" if null, otherwise show actual value
            String freshStr = breakdown.freshnessFactor != null ? String.format("%.2f", breakdown.freshnessFactor)
                    : "N/A";
            String sentStr = breakdown.sentimentBoost != null ? String.format("%.2f", breakdown.sentimentBoost) : "N/A";
            String trendStr = breakdown.trendBoost != null ? String.format("%.2f", breakdown.trendBoost) : "N/A";

            Log.d(TAG, String.format("KITCHEN id=%s score=%.2f (base=%.2f, fresh=%s, sent=%s, trend=%s)",
                    status.id, breakdown.finalScore, breakdown.base, freshStr, sentStr, trendStr));
        }
    }

    public void logCohortStats(java.util.List<DecisionLog.CohortStats> stats) {
        if (currentLog != null && currentLog.stages != null && currentLog.stages.kitchen != null) {
            currentLog.stages.kitchen.cohortStats = stats;
        }
    }

    public void updateKitchenRanks(java.util.List<Status> finalFeed) {
        if (currentLog == null || currentLog.stages == null || currentLog.stages.kitchen == null)
            return;

        Map<String, Integer> rankMap = new HashMap<>();
        for (int i = 0; i < finalFeed.size(); i++) {
            Status s = finalFeed.get(i);
            Status content = s.reblog != null ? s.reblog : s;
            if (content.id != null) {
                rankMap.put(content.id, i + 1);
            }
        }

        if (currentLog.stages.kitchen.decisions != null) {
            synchronized (currentLog.stages.kitchen.decisions) {
                for (DecisionLog.KitchenDecision d : currentLog.stages.kitchen.decisions) {
                    if (d.postId != null) {
                        d.rank = rankMap.getOrDefault(d.postId, -1);
                    }
                }
                // Sort decisions by rank for easier reading
                currentLog.stages.kitchen.decisions.sort((a, b) -> {
                    if (a.rank == -1 && b.rank == -1)
                        return 0;
                    if (a.rank == -1)
                        return 1;
                    if (b.rank == -1)
                        return -1;
                    return Integer.compare(a.rank, b.rank);
                });
            }
        }
    }

    public void logRankingDiagnostics(int total, double min, double max, double avg, int identicalScores,
            int rankingViolations) {
        if (currentLog == null || currentLog.stages == null || currentLog.stages.kitchen == null)
            return;

        Map<String, Object> diagnostics = new HashMap<>();
        diagnostics.put("total_posts", total);
        diagnostics.put("score_min", min);
        diagnostics.put("score_max", max);
        diagnostics.put("score_avg", avg);
        diagnostics.put("identical_scores_count", identicalScores);
        diagnostics.put("identical_scores_pct", (total > 0) ? (identicalScores * 100.0 / total) : 0.0);
        diagnostics.put("ranking_violations", rankingViolations);

        synchronized (currentLog) {
            currentLog.stages.kitchen.rankingDiagnostics = diagnostics;
        }
    }

    // --- Reliability ---

    public void logError(String error) {
        synchronized (currentLog.reliability.errors) {
            currentLog.reliability.errors.add(error);
        }
    }

    public void logFallback(String fallback) {
        synchronized (currentLog.reliability.fallbacks) {
            currentLog.reliability.fallbacks.add(fallback);
        }
    }

    // --- Persistence ---

    /**
     * Sanitizes a recipe ID to be safe for use in filenames.
     * Removes path separators and restricts to alphanumerics, dots, dashes, and
     * underscores.
     * Returns a safe fallback (UUID) if the sanitized result is empty.
     * 
     * @param recipeId The original recipe ID to sanitize
     * @return A sanitized string safe for use in filenames
     */
    // PERF: Optimized Sanitization
    private String sanitizeRecipeId(String recipeId) {
        if (recipeId == null || recipeId.isEmpty()) {
            return UUID.randomUUID().toString().replace("-", "");
        }
        // Use the pre-compiled patterns
        String sanitized = PATH_SEPARATORS.matcher(recipeId).replaceAll("_");
        sanitized = UNSAFE_CHARS.matcher(sanitized).replaceAll("");

        // If result is empty or too long (prevent filesystem issues), use fallback
        if (sanitized.isEmpty() || sanitized.length() > 255) {
            // Generate a deterministic hash-based fallback for consistency
            try {
                MessageDigest md = MessageDigest.getInstance("SHA-256");
                byte[] hash = md.digest(recipeId.getBytes("UTF-8"));
                StringBuilder hex = new StringBuilder();
                for (byte b : hash) {
                    hex.append(String.format("%02x", b));
                }
                return hex.substring(0, Math.min(32, hex.length())); // Use first 32 chars
            } catch (Exception e) {
                // Fallback to UUID if hashing fails
                return UUID.randomUUID().toString().replace("-", "");
            }
        }

        return sanitized;
    }

    /**
     * Validates that a file path is within the specified directory to prevent path
     * traversal.
     * 
     * @param file    The file to validate
     * @param baseDir The base directory that the file must be within
     * @return true if the file path is safe and within baseDir, false otherwise
     */
    private boolean isPathSafe(File file, File baseDir) {
        try {
            String filePath = file.getCanonicalPath();
            String basePath = baseDir.getCanonicalPath();
            return filePath.startsWith(basePath + File.separator) || filePath.equals(basePath);
        } catch (IOException e) {
            Log.e(TAG, "Error validating file path", e);
            return false;
        }
    }

    public void persist() {
        if (MastodonApp.context == null)
            return;

        // FINALIZATION: Move the Map data into the List for JSON export
        if (!dietLookup.isEmpty()) {
            synchronized (currentLog.stages.diet.decisions) {
                currentLog.stages.diet.decisions.addAll(dietLookup.values());
            }
            dietLookup.clear(); // Clear to prevent double writing if persisted twice
        }

        // Use MastodonAPIController background thread instead of creating anonymous
        // thread
        // This prevents thread leaks when persist() is called multiple times
        org.joinmastodon.android.api.MastodonAPIController.runInBackground(() -> {
            try {
                File logDir = new File(MastodonApp.context.getFilesDir(), LOG_DIR);
                if (!logDir.exists()) {
                    if (!logDir.mkdirs()) {
                        Log.e(TAG, "Failed to create log directory");
                        return;
                    }
                }

                // Rotation: Delete oldest files if limit exceeded
                File[] files = logDir.listFiles();
                if (files != null && files.length >= MAX_LOG_FILES) {
                    Arrays.sort(files, Comparator.comparingLong(File::lastModified));
                    int toDelete = files.length - MAX_LOG_FILES + 1;
                    for (int i = 0; i < toDelete; i++) {
                        if (files[i].delete()) {
                            Log.d(TAG, "Deleted old log file: " + files[i].getName());
                        }
                    }
                }

                // Sanitize recipeId before using in filename
                String safeRecipeId = sanitizeRecipeId(currentLog.recipeId);
                String filename = "session_" + System.currentTimeMillis() + "_" + safeRecipeId + ".json";
                File logFile = new File(logDir, filename);

                // Validate that the final path is within logDir to prevent path traversal
                if (!isPathSafe(logFile, logDir)) {
                    Log.e(TAG, "Path traversal detected, using fallback filename");
                    // Use a completely safe filename as last resort
                    filename = "session_" + System.currentTimeMillis() + "_"
                            + UUID.randomUUID().toString().replace("-", "") + ".json";
                    logFile = new File(logDir, filename);
                }

                try (FileWriter writer = new FileWriter(logFile)) {
                    gson.toJson(currentLog, writer);
                    Log.i(TAG, "Decisions log saved to: " + logFile.getAbsolutePath());
                }

            } catch (IOException e) {
                Log.e(TAG, "Error saving decision log", e);
            }
        });
    }

    // PERF: Android optimized URI parsing
    private String getHostEfficiently(Status status) {
        if (status.account == null || status.account.url == null)
            return "unknown";
        try {
            // Android Uri is much faster and doesn't throw checked exceptions for every
            // little thing
            String host = Uri.parse(status.account.url).getHost();
            return status.account.username + "@" + (host != null ? host : "");
        } catch (Exception e) {
            return status.account.username + "@unknown";
        }
    }
}
