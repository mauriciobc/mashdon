package org.joinmastodon.android.algorithm;

import android.content.Context;
import android.util.Log;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;

import org.joinmastodon.android.MastodonApp;
import org.joinmastodon.android.model.Status;

import java.io.File;
import java.io.FileWriter;
import java.io.IOException;
import java.time.Instant;
import java.time.format.DateTimeFormatter;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Handles collection and persistence of Feed Chef decision logs.
 */
public class FeedDecisionLogger {
    private static final String TAG = "FeedChefDecisions";
    private static final String LOG_DIR = "feed_chef_logs";
    private static final int MAX_LOG_FILES = 50;
    
    private final DecisionLog currentLog;
    private final Gson gson;
    private long pantryStartTime;
    
    public FeedDecisionLogger(String recipeId) {
        this.currentLog = new DecisionLog();
        this.currentLog.sessionId = UUID.randomUUID().toString();
        this.currentLog.recipeId = recipeId;
        this.currentLog.timestamp = Instant.now().toString();
        this.gson = new GsonBuilder().setPrettyPrinting().create();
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
        
        Log.d(TAG, String.format("PANTRY: fetched=%d, deduped=%d, filtered=%d, duration=%dms",
                fetchedCount, deduplicatedCount, hashtagFilteredCount, currentLog.stages.pantry.durationMs));
    }
    
    // --- Diet Stage ---
    
    public void setDietInputCount(int count) {
        currentLog.stages.diet.inputCount = count;
    }
    
    public void setDietOutputCount(int count) {
        currentLog.stages.diet.outputCount = count;
    }
    
    public void logDietDecision(Status status, String verdict, String reason, String details) {
        DecisionLog.DietDecision decision = new DecisionLog.DietDecision();
        decision.postId = status.id;
        decision.author = status.account != null ? 
                (status.account.username + "@" + getHost(status.account.url)) : "unknown";
        decision.verdict = verdict;
        decision.reason = reason;
        decision.details = details;
        
        synchronized (currentLog.stages.diet.decisions) {
            currentLog.stages.diet.decisions.add(decision);
        }
        
        if ("FILTERED".equals(verdict)) {
            Log.d(TAG, String.format("DIET [%s]: FILTERED id=%s reason=%s (%s)", 
                    decision.author, status.id, reason, details));
        }
    }
    
    public void logDietPassed(Status status, Map<String, Object> checks) {
        DecisionLog.DietDecision decision = new DecisionLog.DietDecision();
        decision.postId = status.id;
        decision.author = status.account != null ? 
                (status.account.username + "@" + getHost(status.account.url)) : "unknown";
        decision.verdict = "PASSED";
        decision.checks = checks;
        
        synchronized (currentLog.stages.diet.decisions) {
            currentLog.stages.diet.decisions.add(decision);
        }
        
        Log.v(TAG, String.format("DIET [%s]: PASSED id=%s checks=%s", 
                decision.author, status.id, checks.toString()));
    }

    // --- Kitchen Stage ---

    public void setKitchenInputCount(int count) {
        currentLog.stages.kitchen.inputCount = count;
    }

    public void setKitchenOutputCount(int count) {
        currentLog.stages.kitchen.outputCount = count;
    }
    
    public void logKitchenScore(Status status, DecisionLog.ScoreBreakdown breakdown) {
        DecisionLog.KitchenDecision decision = new DecisionLog.KitchenDecision();
        decision.postId = status.id;
        decision.scoreBreakdown = breakdown;
        // Rank will be filled later or inferred from order
        
        synchronized (currentLog.stages.kitchen.decisions) {
            currentLog.stages.kitchen.decisions.add(decision);
        }
        
        Log.d(TAG, String.format("KITCHEN id=%s score=%.2f (base=%.2f, fresh=%.2f, sent=%.2f, trend=%.2f)",
                status.id, breakdown.finalScore, breakdown.base, 
                breakdown.freshnessFactor != null ? breakdown.freshnessFactor : 1.0,
                breakdown.sentimentBoost != null ? breakdown.sentimentBoost : 1.0,
                breakdown.trendBoost != null ? breakdown.trendBoost : 1.0));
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
                    d.rank = -1; // Filtered out in Kitchen (e.g. percentile or diversity)
                }
            }
            // Sort decisions by rank for easier reading
            currentLog.stages.kitchen.decisions.sort((a, b) -> {
                if (a.rank == -1 && b.rank == -1) return 0;
                if (a.rank == -1) return 1;
                if (b.rank == -1) return -1;
                return Integer.compare(a.rank, b.rank);
            });
        }
    }

    // --- Persistence ---

    public void persist() {
        if (MastodonApp.context == null) return;

        new Thread(() -> {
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

                // Write current log
                String filename = "session_" + System.currentTimeMillis() + "_" + currentLog.recipeId + ".json";
                File logFile = new File(logDir, filename);
                
                try (FileWriter writer = new FileWriter(logFile)) {
                    gson.toJson(currentLog, writer);
                    Log.i(TAG, "Decisions log saved to: " + logFile.getAbsolutePath());
                }
                
            } catch (IOException e) {
                Log.e(TAG, "Error saving decision log", e);
            }
        }).start();
    }

    private String getHost(String url) {
        if (url == null) return "";
        try {
            java.net.URI uri = new java.net.URI(url);
            return uri.getHost();
        } catch (Exception e) {
            return "";
        }
    }
}

