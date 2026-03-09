package org.joinmastodon.android.algorithm;

import android.content.Context;
import android.net.Uri;
import android.util.Log;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;

import org.joinmastodon.android.BuildConfig;
import org.joinmastodon.android.MastodonApp;
import org.joinmastodon.android.model.Status;

import java.io.Closeable;
import java.io.File;
import java.io.FileWriter;
import java.io.IOException;
import java.security.MessageDigest;
import java.time.Instant;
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
public class FeedDecisionLogger implements Closeable {
    private static final String TAG = "FeedChefDecisions";
    private static final String LOG_DIR = "feed_chef_logs";
    private static final int MAX_LOG_FILES = 50;

    private static final Pattern UNSAFE_CHARS = Pattern.compile("[^a-zA-Z0-9._-]");
    private static final Pattern PATH_SEPARATORS = Pattern.compile("[\\\\/]");

    private final DecisionLog currentLog;
    private final Gson gson;

    private final Map<String, DecisionLog.DietDecision> dietLookup = new ConcurrentHashMap<>();

    private long pantryStartTime;
    private long dietStartTime;
    private long kitchenStartTime;

    public FeedDecisionLogger(String recipeId) {
        this.currentLog = new DecisionLog();
        this.currentLog.sessionId = UUID.randomUUID().toString();
        this.currentLog.recipeId = recipeId;
        this.currentLog.timestamp = Instant.now().toString();
        if (BuildConfig.DEBUG) {
            this.gson = new GsonBuilder().setPrettyPrinting().create();
        } else {
            this.gson = new Gson();
        }
    }

    /** For unit tests: returns the current log snapshot. */
    DecisionLog getCurrentLog() {
        return currentLog;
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

    public void setPantryLatchFlags(boolean latchCompleted, boolean timedOut, boolean cancelled, Boolean hasMore) {
        currentLog.stages.pantry.pantryLatchCompleted = latchCompleted;
        currentLog.stages.pantry.pantryTimedOut = timedOut;
        currentLog.stages.pantry.pantryCancelled = cancelled;
        currentLog.stages.pantry.pantryHasMore = hasMore;
    }

    public void setPantryCacheWindow(Integer timeWindowHours, Boolean complete, String stoppedReason,
            Integer pagesFetched, String oldestPostTimestamp) {
        currentLog.stages.pantry.timeWindowHours = timeWindowHours;
        currentLog.stages.pantry.cacheWindowComplete = complete;
        currentLog.stages.pantry.cacheWindowStoppedReason = stoppedReason;
        currentLog.stages.pantry.cacheWindowPagesFetched = pagesFetched;
        currentLog.stages.pantry.cacheWindowOldestPostTimestamp = oldestPostTimestamp;
    }

    public void setExpectedOutcome(Boolean cacheWindowExpectedComplete, Integer expectedMinPantryItems,
            Integer expectedMinDietOutput, Double expectedMaxDietFilterRate, Integer expectedMinFinalItems) {
        DecisionLog.ExpectedOutcome e = new DecisionLog.ExpectedOutcome();
        e.cacheWindowExpectedComplete = cacheWindowExpectedComplete;
        e.expectedMinPantryItems = expectedMinPantryItems;
        e.expectedMinDietOutput = expectedMinDietOutput;
        e.expectedMaxDietFilterRate = expectedMaxDietFilterRate;
        e.expectedMinFinalItems = expectedMinFinalItems;
        currentLog.expectedOutcome = e;
    }

    public void computeAndSetActualVsExpected() {
        DecisionLog.ExpectedOutcome expected = currentLog.expectedOutcome;
        if (expected == null) {
            return;
        }
        DecisionLog.Stages stages = currentLog.stages;
        DecisionLog.PantryStats pantry = stages != null ? stages.pantry : null;
        DecisionLog.DietStats diet = stages != null ? stages.diet : null;
        DecisionLog.KitchenStats kitchen = stages != null ? stages.kitchen : null;

        DecisionLog.ActualVsExpected actual = new DecisionLog.ActualVsExpected();
        if (expected.cacheWindowExpectedComplete != null && pantry != null && pantry.cacheWindowComplete != null) {
            actual.cacheWindowCompleteOk = expected.cacheWindowExpectedComplete.equals(pantry.cacheWindowComplete);
        }
        if (expected.expectedMinPantryItems != null && pantry != null) {
            actual.pantryCountOk = pantry.deduplicatedCount >= expected.expectedMinPantryItems;
        }
        if (expected.expectedMinDietOutput != null && diet != null) {
            actual.dietOutputOk = diet.outputCount >= expected.expectedMinDietOutput;
        }
        if (expected.expectedMaxDietFilterRate != null && diet != null && diet.inputCount > 0) {
            double filterRate = (diet.inputCount - diet.outputCount) / (double) diet.inputCount;
            actual.dietFilterRateOk = filterRate <= expected.expectedMaxDietFilterRate;
        }
        if (expected.expectedMinFinalItems != null && kitchen != null) {
            actual.finalCountOk = kitchen.outputCount >= expected.expectedMinFinalItems;
        }
        currentLog.actualVsExpected = actual;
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

        dietLookup.compute(postId, (id, existing) -> {
            if (existing == null) {
                DecisionLog.DietDecision d = new DecisionLog.DietDecision();
                d.postId = postId;
                d.author = getHostEfficiently(status);
                d.verdict = "PASSED";
                d.checks = new HashMap<>(checks);
                return d;
            } else {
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
        stats.authorCounts = (authorCounts != null) ? new HashMap<>(authorCounts) : new HashMap<>();
        stats.instanceCounts = (instanceCounts != null) ? new HashMap<>(instanceCounts) : new HashMap<>();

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

        synchronized (currentLog.stages.kitchen.decisions) {
            currentLog.stages.kitchen.decisions.add(decision);
        }

        if (BuildConfig.DEBUG) {
            String freshStr = breakdown.freshnessFactor != null ? String.format("%.2f", breakdown.freshnessFactor)
                    : "N/A";
            String sentStr = breakdown.sentimentBoost != null ? String.format("%.2f", breakdown.sentimentBoost) : "N/A";
            String trendStr = breakdown.trendBoost != null ? String.format("%.2f", breakdown.trendBoost) : "N/A";

            Log.d(TAG, String.format("KITCHEN id=%s score=%.2f (base=%.2f, fresh=%s, sent=%s, trend=%s)",
                    status.id, breakdown.finalScore, breakdown.base, freshStr, sentStr, trendStr));
        }
    }

    public void updateKitchenRanks(java.util.List<Status> finalFeed) {
        Map<String, Integer> rankMap = new HashMap<>();
        for (int i = 0; i < finalFeed.size(); i++) {
            rankMap.put(finalFeed.get(i).id, i + 1);
        }

        synchronized (currentLog.stages.kitchen.decisions) {
            for (DecisionLog.KitchenDecision d : currentLog.stages.kitchen.decisions) {
                if (rankMap.containsKey(d.postId)) {
                    d.rank = rankMap.get(d.postId);
                } else {
                    d.rank = -1;
                }
            }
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

    private String sanitizeRecipeId(String recipeId) {
        if (recipeId == null || recipeId.isEmpty()) {
            return UUID.randomUUID().toString().replace("-", "");
        }
        String sanitized = PATH_SEPARATORS.matcher(recipeId).replaceAll("_");
        sanitized = UNSAFE_CHARS.matcher(sanitized).replaceAll("");

        if (sanitized.isEmpty() || sanitized.length() > 255) {
            try {
                MessageDigest md = MessageDigest.getInstance("SHA-256");
                byte[] hash = md.digest(recipeId.getBytes("UTF-8"));
                StringBuilder hex = new StringBuilder();
                for (byte b : hash) {
                    hex.append(String.format("%02x", b));
                }
                return hex.substring(0, Math.min(32, hex.length()));
            } catch (Exception e) {
                return UUID.randomUUID().toString().replace("-", "");
            }
        }

        return sanitized;
    }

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

        computeAndSetActualVsExpected();

        if (!dietLookup.isEmpty()) {
            synchronized (currentLog.stages.diet.decisions) {
                currentLog.stages.diet.decisions.addAll(dietLookup.values());
            }
            dietLookup.clear();
        }

        org.joinmastodon.android.api.MastodonAPIController.runInBackground(() -> {
            try {
                writeLogToDisk();
            } catch (IOException e) {
                Log.e(TAG, "Error saving decision log", e);
            }
        });
    }

    /** Synchronous flush: runs the same I/O on the current thread. Used by close() so data is written before return. */
    private void writeLogToDisk() throws IOException {
        if (MastodonApp.context == null)
            return;

        File logDir = new File(MastodonApp.context.getFilesDir(), LOG_DIR);
        if (!logDir.exists()) {
            if (!logDir.mkdirs()) {
                Log.e(TAG, "Failed to create log directory");
                throw new IOException("Failed to create log directory");
            }
        }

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

        String safeRecipeId = sanitizeRecipeId(currentLog.recipeId);
        String filename = "session_" + System.currentTimeMillis() + "_" + safeRecipeId + ".json";
        File logFile = new File(logDir, filename);

        if (!isPathSafe(logFile, logDir)) {
            Log.e(TAG, "Path traversal detected, using fallback filename");
            filename = "session_" + System.currentTimeMillis() + "_"
                    + UUID.randomUUID().toString().replace("-", "") + ".json";
            logFile = new File(logDir, filename);
        }

        try (FileWriter writer = new FileWriter(logFile)) {
            gson.toJson(currentLog, writer);
            Log.i(TAG, "Decisions log saved to: " + logFile.getAbsolutePath());
        }
    }

    /** Blocking persist for use by close(); ensures file I/O completes before returning. */
    private void persistSync() throws IOException {
        if (MastodonApp.context == null)
            return;

        computeAndSetActualVsExpected();

        if (!dietLookup.isEmpty()) {
            synchronized (currentLog.stages.diet.decisions) {
                currentLog.stages.diet.decisions.addAll(dietLookup.values());
            }
            dietLookup.clear();
        }

        writeLogToDisk();
    }

    @Override
    public void close() throws IOException {
        persistSync();
    }

    private String getHostEfficiently(Status status) {
        if (status.account == null || status.account.url == null)
            return "unknown";
        try {
            String host = Uri.parse(status.account.url).getHost();
            return status.account.username + "@" + (host != null ? host : "");
        } catch (Exception e) {
            return status.account.username + "@unknown";
        }
    }
}
