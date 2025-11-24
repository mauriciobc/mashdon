package org.joinmastodon.android.algorithm;

import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import org.joinmastodon.android.api.MastodonAPIController;
import org.joinmastodon.android.api.requests.timelines.GetHashtagTimeline;
import org.joinmastodon.android.api.requests.timelines.GetHomeTimeline;
import org.joinmastodon.android.api.requests.timelines.GetListTimeline;
import org.joinmastodon.android.api.requests.timelines.GetPublicTimeline;
import org.joinmastodon.android.model.FeedRecipe;
import org.joinmastodon.android.model.Status;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import me.grishka.appkit.api.Callback;
import me.grishka.appkit.api.ErrorResponse;

public class FeedEngineImpl implements FeedEngine {
    private static final String TAG = "FeedEngine";
    private final String accountID;
    private final NetworkReachCalculator networkReachCalculator;
    private volatile boolean cancelled = false;
    private final Handler uiHandler = new Handler(Looper.getMainLooper());
    private final AtomicBoolean preloadInitiated = new AtomicBoolean(false);

    public FeedEngineImpl(String accountID) {
        this.accountID = accountID;
        this.networkReachCalculator = new NetworkReachCalculator(accountID);
        // Preload is now triggered asynchronously via initPreload() to avoid blocking the main thread
    }

    /**
     * Initializes preloading of network reach data in a background thread.
     * This method is safe to call multiple times; preload will only run once.
     * Should be called after construction to prepare the network reach calculator.
     */
    public void initPreload() {
        if (preloadInitiated.compareAndSet(false, true)) {
            MastodonAPIController.runInBackground(() -> {
                try {
                    networkReachCalculator.preloadFirstDegree();
                } catch (Exception e) {
                    Log.e(TAG, "Error preloading network reach data", e);
                }
            });
        }
    }

    @Override
    public void processFeed(FeedRecipe recipe, FeedEngineCallback callback) {
        cancelled = false;
        // Run on a separate thread to allow blocking waits for API calls
        new Thread(() -> {
            try {
                if (cancelled) return;

                // STAGE 1: PANTRY
                List<Status> pantry = fetchPantry(recipe.pantry);
                reportStage(Stage.PANTRY, pantry, callback);

                if (cancelled) return;

                // STAGE 2: DIET
                List<Status> diet = applyDiet(pantry, recipe.diet);
                
                // Apply Network Reach Filter
                if (recipe.pantry.networkReach != null && recipe.pantry.networkReach.enabled) {
                    diet = applyNetworkReachFilter(diet, recipe.pantry.networkReach);
                }
                
                reportStage(Stage.DIET, diet, callback);

                if (cancelled) return;

                // STAGE 3: KITCHEN
                List<Status> kitchen = applyKitchen(diet, recipe.kitchen);
                reportStage(Stage.KITCHEN, kitchen, callback);

                if (cancelled) return;

                uiHandler.post(() -> callback.onComplete(kitchen));

            } catch (Exception e) {
                Log.e(TAG, "Error processing feed", e);
                uiHandler.post(() -> callback.onError(e));
            }
        }).start();
    }

    @Override
    public void cancel() {
        cancelled = true;
    }

    private void reportStage(Stage stage, List<Status> data, FeedEngineCallback callback) {
        uiHandler.post(() -> callback.onStageComplete(stage, data));
    }

    private List<Status> fetchPantry(FeedRecipe.PantryConfig config) throws InterruptedException {
        List<Status> aggregated = Collections.synchronizedList(new ArrayList<>());
        
        // Determine number of tasks
        int hashtagCount = (config.hashtagsInclude != null) ? Math.min(config.hashtagsInclude.size(), 3) : 0;
        int totalTasks = 1 + hashtagCount; // 1 for scope + hashtags
        
        CountDownLatch latch = new CountDownLatch(totalTasks);

        // 1. Main Scope Fetch
        fetchScope(config, aggregated, latch);

        // 2. Hashtags Fetch
        if (hashtagCount > 0) {
            for (int i = 0; i < hashtagCount; i++) {
                fetchHashtag(config.hashtagsInclude.get(i), aggregated, latch);
                // Small delay to respect rate limits if needed
                if (i < hashtagCount - 1) Thread.sleep(1000);
            }
        }
        
        // Wait for all API calls
        latch.await(30, TimeUnit.SECONDS);

        // Deduplicate
        LinkedHashSet<String> seenIds = new LinkedHashSet<>();
        List<Status> unique = new ArrayList<>();
        
        synchronized (aggregated) {
            for (Status s : aggregated) {
                if (seenIds.add(s.id)) {
                    unique.add(s);
                }
            }
        }

        // Filter by hashtags if specified
        if (config.hashtagsInclude != null && !config.hashtagsInclude.isEmpty()) {
            List<Status> filtered = new ArrayList<>();
            for (Status s : unique) {
                if (hasMatchingHashtag(s, config.hashtagsInclude)) {
                    filtered.add(s);
                }
            }
            return filtered;
        }

        return unique;
    }

    private void fetchScope(FeedRecipe.PantryConfig config, List<Status> result, CountDownLatch latch) {
        Callback<List<Status>> cb = new Callback<>() {
             @Override
             public void onSuccess(List<Status> items) {
                 if (items != null) result.addAll(items);
                 latch.countDown();
             }
             @Override
             public void onError(ErrorResponse error) {
                 Log.w(TAG, "Error fetching scope: " + error);
                 latch.countDown();
             }
        };
        
        switch (config.scope) {
            case "home":
                new GetHomeTimeline(null, null, 40, null, null).setCallback(cb).exec(accountID);
                break;
            case "local":
                new GetPublicTimeline(true, false, null, null, 40, null, null).setCallback(cb).exec(accountID);
                break;
            case "federated":
                new GetPublicTimeline(false, false, null, null, 40, null, null).setCallback(cb).exec(accountID);
                break;
            case "list":
                if (config.listId != null)
                    new GetListTimeline(config.listId, null, null, 40, null, null).setCallback(cb).exec(accountID);
                else 
                    latch.countDown();
                break;
            default:
                latch.countDown();
        }
    }

    private void fetchHashtag(String tag, List<Status> result, CountDownLatch latch) {
        new GetHashtagTimeline(tag, null, null, 40, null, null, null, false, null).setCallback(new Callback<>() {
             @Override
             public void onSuccess(List<Status> items) {
                 if (items != null) result.addAll(items);
                 latch.countDown();
             }
             @Override
             public void onError(ErrorResponse error) {
                 Log.w(TAG, "Error fetching hashtag " + tag + ": " + error);
                 latch.countDown();
             }
        }).exec(accountID);
    }

    private boolean hasMatchingHashtag(Status status, List<String> requiredHashtags) {
        if (requiredHashtags == null || requiredHashtags.isEmpty()) {
            return true; // Se não há hashtags requeridas, aceita qualquer post
        }

        Status contentStatus = status.reblog != null ? status.reblog : status;

        if (contentStatus.tags == null || contentStatus.tags.isEmpty()) {
            return false; // Post sem tags não pode ter hashtags requeridas
        }

        // Normalizar hashtags requeridas para lowercase
        List<String> normalizedRequired = new ArrayList<>();
        for (String tag : requiredHashtags) {
            if (tag != null && !tag.trim().isEmpty()) {
                normalizedRequired.add(tag.trim().toLowerCase());
            }
        }

        if (normalizedRequired.isEmpty()) {
            return true; // Lista vazia após normalização = aceita tudo
        }

        // Verificar se alguma tag do post corresponde às requeridas
        for (org.joinmastodon.android.model.Hashtag postTag : contentStatus.tags) {
            if (postTag.name != null) {
                String normalizedPostTag = postTag.name.toLowerCase();
                if (normalizedRequired.contains(normalizedPostTag)) {
                    return true; // Encontrou match
                }
            }
        }

        return false; // Nenhuma hashtag correspondeu
    }

    private List<Status> applyDiet(List<Status> input, FeedRecipe.DietConfig config) {
        List<Status> result = new ArrayList<>();
        for (Status status : input) {
            if (passDiet(status, config)) {
                result.add(status);
            }
        }
        return result;
    }

    private boolean passDiet(Status status, FeedRecipe.DietConfig config) {
        Status contentStatus = status.reblog != null ? status.reblog : status;

        if (config == null) return true;

        // 1. Keyword Blocklist
        if (config.keywordBlocklist != null && !config.keywordBlocklist.isEmpty()) {
            String content = contentStatus.content != null ? contentStatus.content.toLowerCase() : "";
            String spoiler = contentStatus.spoilerText != null ? contentStatus.spoilerText.toLowerCase() : "";
            for (String word : config.keywordBlocklist) {
                String w = word.toLowerCase();
                if (content.contains(w) || spoiler.contains(w)) return false;
            }
        }

        if (config.hardFilters == null) return true;

        // 2. Alt Text Gate
        if (config.hardFilters.mustHaveAltText) {
            if (contentStatus.mediaAttachments != null && !contentStatus.mediaAttachments.isEmpty()) {
                for (org.joinmastodon.android.model.Attachment att : contentStatus.mediaAttachments) {
                    if (att.description == null || att.description.trim().isEmpty()) {
                        return false;
                    }
                }
            }
        }

        // 3. Sensitive Media
        if (config.hardFilters.noSensitiveMedia) {
            if (contentStatus.sensitive) return false;
        }

        // 4. Min Content Length
        if (config.hardFilters.minContentLength > 0) {
            String text = contentStatus.getStrippedText();
            if (text == null || text.length() < config.hardFilters.minContentLength) {
                return false;
            }
        }

        return true;
    }

    private List<Status> applyNetworkReachFilter(List<Status> input, FeedRecipe.NetworkReachConfig config) {
        if (!config.enabled || config.maxDegrees == null) return input;

        // Wait for cache to be ready (with timeout)
        boolean cacheReady = networkReachCalculator.awaitCacheReady();
        if (!cacheReady) {
            Log.w(TAG, "Network reach cache not ready after timeout, using fallback behavior");
        }

        List<Status> result = new ArrayList<>();
        int maxDegrees = config.maxDegrees;
        int includedCount = 0;
        int excludedCount = 0;
        int unknownCount = 0;
        int unknownIncluded = 0;
        int unknownExcluded = 0;

        // Determine behavior for unknown degrees based on config
        // If cache is ready, we should have very few unknowns
        // If cache is NOT ready and includeUnknown is false, we exclude unknowns (strict mode)
        boolean includeUnknownDegrees = config.includeUnknown;

        for (Status status : input) {
            Status contentStatus = status.reblog != null ? status.reblog : status;
            if (contentStatus.account == null || contentStatus.account.id == null) {
                // Skip posts with invalid account info
                excludedCount++;
                continue;
            }
            
            String authorId = contentStatus.account.id;

            if (config.includeSelf && authorId.equals(accountID)) {
                result.add(status);
                includedCount++;
                continue;
            }

            int degrees = networkReachCalculator.calculateDegrees(authorId, maxDegrees);

            if (degrees == -1) {
                // Unknown degree - use configured behavior
                unknownCount++;
                if (includeUnknownDegrees) {
                    result.add(status);
                    unknownIncluded++;
                } else {
                    unknownExcluded++;
                }
            } else if (degrees <= maxDegrees) {
                result.add(status);
                includedCount++;
            } else {
                excludedCount++;
            }
        }
        
        Log.d(TAG, String.format(
            "Network reach filter (cache %s): %d included, %d excluded, %d unknown (%d included, %d excluded, includeUnknown=%s)", 
            cacheReady ? "ready" : "NOT ready",
            includedCount, excludedCount, unknownCount, unknownIncluded, unknownExcluded, includeUnknownDegrees));
        
        return result;
    }

    private List<Status> applyKitchen(List<Status> input, FeedRecipe.KitchenConfig config) {
        if (config == null) return input;

        List<StatusWithScore> scored = new ArrayList<>();
        java.time.Instant now = java.time.Instant.now();

        // 1. Calculate Scores
        for (Status s : input) {
            double score = calculateScore(s, config, now);
            scored.add(new StatusWithScore(s, score));
        }

        // 2. Apply Percentile Threshold
        if (config.modifiers != null) {
            for (FeedRecipe.KitchenConfig.Modifier mod : config.modifiers) {
                if ("heat".equals(mod.type) && mod.percentileThreshold != null) {
                    double threshold = calculatePercentile(scored, mod.percentileThreshold);
                    scored.removeIf(sws -> sws.score < threshold);
                }
            }
        }

        // 3. Sort
        if ("chronological".equals(config.baseSort)) {
            Collections.sort(scored, (a, b) -> {
                if (b.status.createdAt == null) return -1;
                if (a.status.createdAt == null) return 1;
                return b.status.createdAt.compareTo(a.status.createdAt);
            });
        } else {
            // Default to score
            Collections.sort(scored, (a, b) -> Double.compare(b.score, a.score));
        }

        // 4. Unwrap
        List<Status> result = new ArrayList<>();
        for (StatusWithScore sws : scored) {
            result.add(sws.status);
        }
        return result;
    }

    private double calculateScore(Status status, FeedRecipe.KitchenConfig config, java.time.Instant now) {
        Status content = status.reblog != null ? status.reblog : status;
        double score = (content.favouritesCount * 1.0) + (content.reblogsCount * 2.5) + (content.repliesCount * 1.5);

        if (config.modifiers != null) {
            for (FeedRecipe.KitchenConfig.Modifier mod : config.modifiers) {
                if ("freshness".equals(mod.type) && mod.decayMinutes != null && mod.decayMinutes > 0 && content.createdAt != null) {
                    long ageMinutes = java.time.temporal.ChronoUnit.MINUTES.between(content.createdAt, now);
                    // Linear decay: Factor decreases from 1.0 to 0.0 over decayMinutes
                    double factor = Math.max(0, 1.0 - ((double)ageMinutes / mod.decayMinutes));
                    score *= factor;
                }
                // connection bonus not implemented yet
            }
        }
        return score;
    }

    private double calculatePercentile(List<StatusWithScore> items, int percentile) {
        if (items.isEmpty()) return 0;
        if (percentile <= 0) return -1.0; // Cool (show all) -1 ensures score >= 0 passes

        List<Double> scores = new ArrayList<>();
        for (StatusWithScore item : items) {
            scores.add(item.score);
        }
        
        if (percentile >= 100) {
            return Collections.max(scores);
        }
        
        Collections.sort(scores);
        int index = (int) Math.ceil(percentile / 100.0 * scores.size()) - 1;
        return scores.get(Math.max(0, index));
    }

    private static class StatusWithScore {
        Status status;
        double score;
        StatusWithScore(Status s, double sc) { status = s; score = sc; }
    }
}
