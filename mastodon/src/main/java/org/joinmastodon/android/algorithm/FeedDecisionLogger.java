package org.joinmastodon.android.algorithm;

import android.content.Context;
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
        
        if (BuildConfig.DEBUG) {
            Log.d(TAG, String.format("PANTRY: fetched=%d, deduped=%d, filtered=%d, duration=%dms",
                    fetchedCount, deduplicatedCount, hashtagFilteredCount, currentLog.stages.pantry.durationMs));
        }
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
        
        if (BuildConfig.DEBUG && "FILTERED".equals(verdict)) {
            Log.d(TAG, String.format("DIET [%s]: FILTERED id=%s reason=%s (%s)", 
                    decision.author, status.id, reason, details));
        }
    }
    
    public void logDietPassed(Status status, Map<String, Object> checks) {
        String postId = status.id;
        String author = status.account != null ? 
                (status.account.username + "@" + getHost(status.account.url)) : "unknown";
        
        synchronized (currentLog.stages.diet.decisions) {
            // Procurar entrada existente do mesmo post com verdict PASSED
            DecisionLog.DietDecision existing = null;
            for (DecisionLog.DietDecision d : currentLog.stages.diet.decisions) {
                if (d.postId != null && d.postId.equals(postId) && "PASSED".equals(d.verdict)) {
                    existing = d;
                    break;
                }
            }
            
            if (existing != null) {
                // Mesclar checks com entrada existente
                if (existing.checks == null) {
                    existing.checks = new HashMap<>();
                } else if (!(existing.checks instanceof HashMap)) {
                    // Se checks não for HashMap mutável, criar novo
                    existing.checks = new HashMap<>(existing.checks);
                }
                existing.checks.putAll(checks);
                if (BuildConfig.DEBUG) {
                    Log.v(TAG, String.format("DIET [%s]: PASSED id=%s checks updated=%s", 
                            author, postId, checks.toString()));
                }
            } else {
                // Criar nova entrada
                DecisionLog.DietDecision decision = new DecisionLog.DietDecision();
                decision.postId = postId;
                decision.author = author;
                decision.verdict = "PASSED";
                decision.checks = checks instanceof HashMap ? checks : new HashMap<>(checks);
                currentLog.stages.diet.decisions.add(decision);
                if (BuildConfig.DEBUG) {
                    Log.v(TAG, String.format("DIET [%s]: PASSED id=%s checks=%s", 
                            author, postId, checks.toString()));
                }
            }
        }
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
        
        if (BuildConfig.DEBUG) {
            // Format factors: show "N/A" if null, otherwise show actual value
            String freshStr = breakdown.freshnessFactor != null ? String.format("%.2f", breakdown.freshnessFactor) : "N/A";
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

    /**
     * Sanitizes a recipe ID to be safe for use in filenames.
     * Removes path separators and restricts to alphanumerics, dots, dashes, and underscores.
     * Returns a safe fallback (UUID) if the sanitized result is empty.
     * 
     * @param recipeId The original recipe ID to sanitize
     * @return A sanitized string safe for use in filenames
     */
    private String sanitizeRecipeId(String recipeId) {
        if (recipeId == null || recipeId.isEmpty()) {
            return UUID.randomUUID().toString().replace("-", "");
        }
        
        // Remove path separators and replace with underscore
        String sanitized = recipeId.replaceAll("[\\\\/]", "_");
        
        // Keep only alphanumerics, dots, dashes, and underscores
        sanitized = sanitized.replaceAll("[^a-zA-Z0-9._-]", "");
        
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
     * Validates that a file path is within the specified directory to prevent path traversal.
     * 
     * @param file The file to validate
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
        if (MastodonApp.context == null) return;

        // Use MastodonAPIController background thread instead of creating anonymous thread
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
                    filename = "session_" + System.currentTimeMillis() + "_" + UUID.randomUUID().toString().replace("-", "") + ".json";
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

