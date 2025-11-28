package org.joinmastodon.android.algorithm;

import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import org.joinmastodon.android.MastodonApp;
import org.joinmastodon.android.api.MastodonAPIController;
import org.joinmastodon.android.api.MastodonAPIRequest;
import org.joinmastodon.android.api.requests.timelines.GetHashtagTimeline;
import org.joinmastodon.android.api.requests.timelines.GetHomeTimeline;
import org.joinmastodon.android.api.requests.timelines.GetListTimeline;
import org.joinmastodon.android.api.requests.timelines.GetPublicTimeline;
import org.joinmastodon.android.api.requests.trends.GetTrendingHashtags;
import org.joinmastodon.android.api.requests.trends.GetTrendingStatuses;
import org.joinmastodon.android.model.FeedRecipe;
import org.joinmastodon.android.model.Hashtag;
import org.joinmastodon.android.model.Status;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Function;

import me.grishka.appkit.api.Callback;
import me.grishka.appkit.api.ErrorResponse;

public class FeedEngineImpl implements FeedEngine {
    private static final String TAG = "FeedEngine";
    private final String accountID;
    private final NetworkReachCalculator networkReachCalculator;
    private final SimpleSentimentAnalyzer sentimentAnalyzer;
    private final TrendAnalyzer trendAnalyzer;
    private volatile boolean cancelled = false;
    private final Handler uiHandler = new Handler(Looper.getMainLooper());
    private final AtomicBoolean preloadInitiated = new AtomicBoolean(false);
    private final java.util.concurrent.ExecutorService executor = java.util.concurrent.Executors.newCachedThreadPool();

    public FeedEngineImpl(String accountID) {
        this.accountID = accountID;
        this.networkReachCalculator = new NetworkReachCalculator(accountID);
        this.sentimentAnalyzer = new SimpleSentimentAnalyzer();
        this.trendAnalyzer = new TrendAnalyzer();
        // Load sentiment dictionaries if context is available
        if (MastodonApp.context != null) {
            sentimentAnalyzer.loadFromResources(MastodonApp.context);
        }
        // Preload is now triggered asynchronously via initPreload() to avoid blocking
        // the main thread
    }

    /**
     * Initializes preloading of network reach data in a background thread.
     * This method is safe to call multiple times; preload will only run once.
     * Should be called after construction to prepare the network reach calculator.
     */
    public void initPreload() {
        if (preloadInitiated.compareAndSet(false, true)) {
            executor.submit(() -> {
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
        processFeed(recipe, null, 80, callback);
    }

    private void logWithTrace(String message) {
        Log.d(TAG, "FEED_TRACE: " + message, new Throwable("Stack trace for: " + message));
    }

    @Override
    public void processFeed(FeedRecipe recipe, String maxId, int count, FeedEngineCallback callback) {
        logWithTrace("processFeed start for recipe: " + recipe.id);
        cancelled = false;

        // Run on a separate executor to avoid blocking the MastodonAPIController thread
        // which causes a deadlock because API requests are dispatched on that same
        // thread.
        executor.submit(() -> {
            FeedDecisionLogger logger = new FeedDecisionLogger(recipe.id);
            try {
                if (cancelled)
                    return;

                // TRIGGER ASYNC TREND FETCH (if needed by Kitchen)
                Future<TrendAnalyzer.ServerTrendContext> trendFuture = startServerTrendFetch(recipe.kitchen);

                // STAGE 1: PANTRY
                logger.startPantry();
                logWithTrace("Starting PANTRY stage");
                List<Status> pantry = fetchPantry(recipe.pantry, maxId, count, logger);
                logWithTrace("Finished PANTRY stage, items: " + pantry.size());
                reportStage(Stage.PANTRY, pantry, callback);

                if (cancelled)
                    return;

                // STAGE 2: DIET
                logWithTrace("Starting DIET stage");
                logger.setDietInputCount(pantry.size());
                List<Status> diet = applyDiet(pantry, recipe.diet, logger);

                // Apply Network Reach Filter
                if (recipe.pantry.networkReach != null && recipe.pantry.networkReach.enabled) {
                    logWithTrace("Applying Network Reach Filter");
                    diet = applyNetworkReachFilter(diet, recipe.pantry.networkReach, logger);
                }
                logger.setDietOutputCount(diet.size());

                reportStage(Stage.DIET, diet, callback);
                logWithTrace("Finished DIET stage, items: " + diet.size());

                if (cancelled)
                    return;

                // STAGE 3: KITCHEN
                logWithTrace("Starting KITCHEN stage");
                
                // Resolve Trends
                TrendAnalyzer.ServerTrendContext trendContext = TrendAnalyzer.ServerTrendContext.EMPTY;
                if (trendFuture != null) {
                     try {
                         // We already waited during pantry/diet stages, so this should be instant or fast
                         trendContext = trendFuture.get(500, TimeUnit.MILLISECONDS); 
                     } catch (Exception e) {
                         Log.w(TAG, "Failed to get server trends: " + e);
                     }
                }

                logger.setKitchenInputCount(diet.size());
                List<Status> kitchen = applyKitchen(diet, recipe.kitchen, logger, trendContext);
                logger.setKitchenOutputCount(kitchen.size());
                logger.updateKitchenRanks(kitchen);

                // Store original size before limiting for pagination detection
                int originalKitchenSize = kitchen.size();

                // Limit results to requested count for pagination
                if (count > 0 && kitchen.size() > count) {
                    kitchen = kitchen.subList(0, count);
                }

                reportStage(Stage.KITCHEN, kitchen, callback);

                if (cancelled)
                    return;

                logger.persist();
                final List<Status> finalKitchen = kitchen;
                uiHandler.post(() -> callback.onComplete(finalKitchen));

            } catch (Exception e) {
                Log.e(TAG, "Error processing feed", e);
                uiHandler.post(() -> callback.onError(e));
            }
        });
    }

    @Override
    public void cancel() {
        cancelled = true;
    }

    @Override
    public NetworkReachCalculator getNetworkReachCalculator() {
        return networkReachCalculator;
    }

    private void reportStage(Stage stage, List<Status> data, FeedEngineCallback callback) {
        uiHandler.post(() -> callback.onStageComplete(stage, data));
    }

    private List<Status> fetchPantry(FeedRecipe.PantryConfig config, FeedDecisionLogger logger)
            throws InterruptedException {
        return fetchPantry(config, null, 80, logger);
    }

    private List<Status> fetchPantry(FeedRecipe.PantryConfig config, String maxId, int count, FeedDecisionLogger logger)
            throws InterruptedException {
        // Use thread-safe lists for concurrent access
        List<Status> scopeResults = new CopyOnWriteArrayList<>();
        List<Status> hashtagResults = new CopyOnWriteArrayList<>();

        // Track active requests to cancel them on timeout
        List<MastodonAPIRequest<?>> activeRequests = Collections.synchronizedList(new ArrayList<>());
        AtomicBoolean isTimedOut = new AtomicBoolean(false);

        // Determine number of tasks
        int hashtagCount = (config.hashtagsInclude != null) ? Math.min(config.hashtagsInclude.size(), 3) : 0;
        int totalTasks = 1 + hashtagCount; // 1 for scope + hashtags

        CountDownLatch latch = new CountDownLatch(totalTasks);

        // 1. Main Scope Fetch
        MastodonAPIRequest<?> scopeReq = fetchScope(config, maxId, count, scopeResults, latch, isTimedOut);
        if (scopeReq != null)
            activeRequests.add(scopeReq);

        // 2. Hashtags Fetch (only on first page, not when paginating)
        if (hashtagCount > 0 && maxId == null) {
            for (int i = 0; i < hashtagCount; i++) {
                MastodonAPIRequest<?> tagReq = fetchHashtag(config.hashtagsInclude.get(i), null, count, hashtagResults,
                        latch, isTimedOut);
                if (tagReq != null)
                    activeRequests.add(tagReq);
                // Thread.sleep(1000) removed to improve performance
            }
        } else {
            // When paginating, skip hashtag fetches and just count down
            for (int i = 0; i < hashtagCount; i++) {
                latch.countDown();
            }
        }

        // Calculate timeout dynamically: base 30s + 10s per hashtag request
        // This gives more time when multiple requests are made in parallel
        long timeoutSeconds = 30L + (hashtagCount * 10L);
        logWithTrace("Waiting for pantry latch. Timeout: " + timeoutSeconds + "s");
        boolean completed = latch.await(timeoutSeconds, TimeUnit.SECONDS);
        logWithTrace("Pantry latch wait completed. Success: " + completed);

        if (!completed) {
            isTimedOut.set(true);
            Log.w(TAG, String.format(
                    "Pantry fetch timeout after %d seconds. Tasks completed: %d/%d. Fetched scope: %d, tags: %d",
                    timeoutSeconds, totalTasks - (int) latch.getCount(), totalTasks, scopeResults.size(),
                    hashtagResults.size()));

            // Cancel pending requests
            synchronized (activeRequests) {
                for (MastodonAPIRequest<?> req : activeRequests) {
                    try {
                        req.cancel();
                    } catch (Exception e) {
                        Log.w(TAG, "Error cancelling request", e);
                    }
                }
            }
        }

        int fetchedCount = scopeResults.size() + hashtagResults.size();

        // Filter scope results by hashtags if specified
        // Only scope results need filtering, hashtag results are already targeted
        // Filter scope results by hashtags (include/exclude)
        List<Status> filteredScopeResults = new ArrayList<>();

        for (Status s : scopeResults) {
            // 1. Check Exclusion
            if (config.hashtagsExclude != null && !config.hashtagsExclude.isEmpty()) {
                if (FeedChefUtils.hasMatchingHashtag(s, config.hashtagsExclude)) {
                    continue; // Skip excluded posts
                }
            }

            // 2. Check Inclusion
            if (config.hashtagsInclude != null && !config.hashtagsInclude.isEmpty()) {
                if (FeedChefUtils.hasMatchingHashtag(s, config.hashtagsInclude)) {
                    filteredScopeResults.add(s);
                }
            } else {
                // No specific includes required
                filteredScopeResults.add(s);
            }
        }

        // Merge unique posts
        LinkedHashSet<String> seenIds = new LinkedHashSet<>();
        List<Status> unique = new ArrayList<>();

        // Add hashtag results first (likely more relevant if explicitly searched)
        for (Status s : hashtagResults) {
            // Apply exclusion to explicit hashtag fetches too (e.g. searched for #java but
            // post also has #spoiler)
            if (config.hashtagsExclude != null && !config.hashtagsExclude.isEmpty()) {
                if (FeedChefUtils.hasMatchingHashtag(s, config.hashtagsExclude)) {
                    continue;
                }
            }

            if (seenIds.add(s.id)) {
                unique.add(s);
            }
        }

        // Add filtered scope results
        for (Status s : filteredScopeResults) {
            if (seenIds.add(s.id)) {
                unique.add(s);
            }
        }

        int deduplicatedCount = unique.size();

        // Log warning if filtering removed all scope posts (and we had no hashtag
        // posts)
        if (unique.isEmpty() && !scopeResults.isEmpty() && hashtagResults.isEmpty()) {
            Log.w(TAG, String.format("Hashtag filter removed all %d scope posts. Required hashtags: %s",
                    scopeResults.size(), config.hashtagsInclude));
        }

        logger.endPantry(fetchedCount, deduplicatedCount, unique.size());
        return unique;
    }

    private MastodonAPIRequest<?> fetchScope(FeedRecipe.PantryConfig config, List<Status> result, CountDownLatch latch,
            AtomicBoolean isTimedOut) {
        return fetchScope(config, null, 80, result, latch, isTimedOut);
    }

    private MastodonAPIRequest<?> fetchScope(FeedRecipe.PantryConfig config, String maxId, int count,
            List<Status> result, CountDownLatch latch, AtomicBoolean isTimedOut) {
        Callback<List<Status>> cb = new Callback<>() {
            @Override
            public void onSuccess(List<Status> items) {
                if (!isTimedOut.get() && items != null)
                    result.addAll(items);
                latch.countDown();
            }

            @Override
            public void onError(ErrorResponse error) {
                Log.w(TAG, "Error fetching scope: " + error);
                latch.countDown();
            }
        };

        MastodonAPIRequest<?> req = null;

        switch (config.scope) {
            case "home":
                req = new GetHomeTimeline(maxId, null, count, null, null).setCallback(cb);
                break;
            case "local":
                req = new GetPublicTimeline(true, false, maxId, null, count, null, null).setCallback(cb);
                break;
            case "federated":
                req = new GetPublicTimeline(false, false, maxId, null, count, null, null).setCallback(cb);
                break;
            case "list":
                if (config.listId != null)
                    req = new GetListTimeline(config.listId, maxId, null, count, null, null).setCallback(cb);
                else
                    latch.countDown();
                break;
            default:
                latch.countDown();
        }

        if (req != null) {
            req.exec(accountID);
        }
        return req;
    }

    private MastodonAPIRequest<?> fetchHashtag(String tag, List<Status> result, CountDownLatch latch,
            AtomicBoolean isTimedOut) {
        return fetchHashtag(tag, null, 80, result, latch, isTimedOut);
    }

    private MastodonAPIRequest<?> fetchHashtag(String tag, String maxId, int count, List<Status> result,
            CountDownLatch latch, AtomicBoolean isTimedOut) {
        // Normalizar hashtag removendo '#' antes de buscar na API
        String normalizedTag = FeedChefUtils.normalizeHashtag(tag);
        if (normalizedTag == null || normalizedTag.isEmpty()) {
            Log.w(TAG, "Invalid hashtag: " + tag);
            latch.countDown();
            return null;
        }

        MastodonAPIRequest<?> req = new GetHashtagTimeline(normalizedTag, maxId, null, count, null, null, null, false,
                null).setCallback(new Callback<>() {
                    @Override
                    public void onSuccess(List<Status> items) {
                        if (!isTimedOut.get() && items != null)
                            result.addAll(items);
                        latch.countDown();
                    }

                    @Override
                    public void onError(ErrorResponse error) {
                        Log.w(TAG, "Error fetching hashtag " + normalizedTag + ": " + error);
                        latch.countDown();
                    }
                });

        req.exec(accountID);
        return req;
    }

    private List<Status> applyDiet(List<Status> input, FeedRecipe.DietConfig config, FeedDecisionLogger logger) {
        List<Status> result = new ArrayList<>();
        for (Status status : input) {
            if (passDiet(status, config, logger)) {
                result.add(status);
            }
        }

        // Log warning if filters are too restrictive
        if (!input.isEmpty() && result.isEmpty()) {
            Log.w(TAG, String.format(
                    "Diet filters removed all %d posts. This may indicate filters are too restrictive.", input.size()));
            if (config.hardFilters != null) {
                Log.w(TAG, String.format(
                        "Active filters: positiveOnly=%s, mustHaveAltText=%s, noSensitiveMedia=%s, minContentLength=%d, keywordBlocklist=%d items",
                        config.hardFilters.positiveOnly, config.hardFilters.mustHaveAltText,
                        config.hardFilters.noSensitiveMedia, config.hardFilters.minContentLength,
                        config.keywordBlocklist != null ? config.keywordBlocklist.size() : 0));
            }
        } else if (!input.isEmpty() && result.size() < input.size() * 0.1) {
            // Warn if less than 10% of posts passed filters
            Log.w(TAG,
                    String.format(
                            "Diet filters removed %d/%d posts (%.1f%% pass rate). Filters may be too restrictive.",
                            input.size() - result.size(), input.size(), (result.size() * 100.0 / input.size())));
        }

        return result;
    }

    private boolean passDiet(Status status, FeedRecipe.DietConfig config, FeedDecisionLogger logger) {
        Status contentStatus = status.reblog != null ? status.reblog : status;

        if (config == null)
            return true;

        Map<String, Object> passedChecks = new HashMap<>();

        // 1. Keyword Blocklist
        if (config.keywordBlocklist != null && !config.keywordBlocklist.isEmpty()) {
            String content = contentStatus.content != null ? contentStatus.content.toLowerCase() : "";
            String spoiler = contentStatus.spoilerText != null ? contentStatus.spoilerText.toLowerCase() : "";
            for (String word : config.keywordBlocklist) {
                String w = word.toLowerCase();
                if (content.contains(w) || spoiler.contains(w)) {
                    logger.logDietDecision(status, "FILTERED", "keyword_blocklist", "matched: '" + word + "'");
                    return false;
                }
            }
        }
        passedChecks.put("keyword_blocklist", "pass");

        if (config.hardFilters == null) {
            logger.logDietPassed(status, passedChecks);
            return true;
        }

        // 2. Alt Text Gate
        if (config.hardFilters.mustHaveAltText) {
            if (contentStatus.mediaAttachments != null && !contentStatus.mediaAttachments.isEmpty()) {
                for (org.joinmastodon.android.model.Attachment att : contentStatus.mediaAttachments) {
                    if (att.description == null || att.description.trim().isEmpty()) {
                        logger.logDietDecision(status, "FILTERED", "must_have_alt_text", "missing alt text");
                        return false;
                    }
                }
            }
        }
        passedChecks.put("must_have_alt_text", config.hardFilters.mustHaveAltText);

        // 3. Sensitive Media
        if (config.hardFilters.noSensitiveMedia) {
            if (contentStatus.sensitive) {
                logger.logDietDecision(status, "FILTERED", "no_sensitive_media", "is sensitive");
                return false;
            }
        }
        passedChecks.put("no_sensitive_media", config.hardFilters.noSensitiveMedia);

        // 4. Min Content Length
        if (config.hardFilters.minContentLength > 0) {
            String text = contentStatus.getStrippedText();
            if (text == null || text.length() < config.hardFilters.minContentLength) {
                logger.logDietDecision(status, "FILTERED", "min_content_length",
                        "length " + (text == null ? 0 : text.length()) + " < " + config.hardFilters.minContentLength);
                return false;
            }
        }
        passedChecks.put("min_content_length", config.hardFilters.minContentLength);

        // 5. Positive Only Filter
        if (config.hardFilters.positiveOnly) {
            double sentiment = sentimentAnalyzer.analyzeSentiment(contentStatus);
            if (sentiment < 0.0) {
                logger.logDietDecision(status, "FILTERED", "positive_only", "sentiment " + sentiment + " < 0");
                return false; // Filter out negative posts
            }
            passedChecks.put("sentiment", sentiment);
        }

        logger.logDietPassed(status, passedChecks);
        return true;
    }

    private List<Status> applyNetworkReachFilter(List<Status> input, FeedRecipe.NetworkReachConfig config,
            FeedDecisionLogger logger) {
        if (!config.enabled || config.maxDegrees == null)
            return input;

        // Check cache status non-blockingly to avoid freezing the loader
        // Don't wait for cache - use whatever state it's in right now
        boolean cacheReady = networkReachCalculator.isCacheReady();
        boolean hasData = networkReachCalculator.hasCacheData();

        boolean fallbackActive = false;

        if (!cacheReady) {
            Log.d(TAG, "Network reach cache not ready yet (still loading in background).");
            // Fallback: if not ready and strict mode (includeUnknown=false), we temporarily
            // include unknown
            // to avoid empty feed. The cache will continue loading in background for next
            // time.
            if (!config.includeUnknown) {
                Log.d(TAG, "Fallback activated: including unknown posts while cache loads in background");
                fallbackActive = true;
            }
        } else if (!hasData) {
            Log.d(TAG, "Network reach cache ready but has no data (possible error or empty following).");
            // Fallback: if cache is ready but empty (likely due to error) and strict mode,
            // we should also fallback to avoid empty feed.
            if (!config.includeUnknown) {
                Log.d(TAG, "Fallback activated: including unknown posts temporarily due to empty cache/error");
                fallbackActive = true;
            }
        }

        List<Status> result = new ArrayList<>();
        int maxDegrees = config.maxDegrees;
        int includedCount = 0;
        int excludedCount = 0;
        int unknownCount = 0;
        int unknownIncluded = 0;
        int unknownExcluded = 0;

        // Determine behavior for unknown degrees based on config and fallback
        // If cache is NOT ready and includeUnknown is false, we normally exclude
        // unknowns (strict mode)
        // But if fallbackActive is true, we include them.
        boolean includeUnknownDegrees = config.includeUnknown || fallbackActive;

        for (Status status : input) {
            Status contentStatus = status.reblog != null ? status.reblog : status;
            if (contentStatus.account == null || contentStatus.account.id == null) {
                // Skip posts with invalid account info
                excludedCount++;
                logger.logDietDecision(status, "FILTERED", "network_reach", "invalid account");
                continue;
            }

            String authorId = contentStatus.account.id;

            if (config.includeSelf && authorId.equals(accountID)) {
                result.add(status);
                includedCount++;
                logger.logDietPassed(status, Map.of("network_reach", "self"));
                continue;
            }

            int degrees = networkReachCalculator.calculateDegrees(authorId, maxDegrees);

            if (degrees == -1) {
                // Unknown degree - use configured behavior
                unknownCount++;
                if (includeUnknownDegrees) {
                    result.add(status);
                    unknownIncluded++;
                    if (fallbackActive) {
                        logger.logDietPassed(status, Map.of("network_reach", "unknown (fallback included)"));
                    } else {
                        logger.logDietPassed(status, Map.of("network_reach", "unknown (included)"));
                    }
                } else {
                    unknownExcluded++;
                    logger.logDietDecision(status, "FILTERED", "network_reach", "unknown degree (excluded)");
                }
            } else if (degrees <= maxDegrees) {
                result.add(status);
                includedCount++;
                logger.logDietPassed(status, Map.of("network_reach", degrees));
            } else {
                excludedCount++;
                logger.logDietDecision(status, "FILTERED", "network_reach", "degree " + degrees + " > " + maxDegrees);
            }
        }

        NetworkReachCalculator.CacheStatus cacheStatus = networkReachCalculator.getCacheStatus();

        Log.i(TAG, String.format(
                "Network reach filter: cache=%s, fallback=%s. Stats: %d included, %d excluded, %d unknown (%d included, %d excluded). Config includeUnknown=%s",
                cacheStatus, fallbackActive,
                includedCount, excludedCount, unknownCount, unknownIncluded, unknownExcluded, config.includeUnknown));

        return result;
    }

    private List<Status> applyKitchen(List<Status> input, FeedRecipe.KitchenConfig config, FeedDecisionLogger logger, TrendAnalyzer.ServerTrendContext serverContext) {
        if (config == null)
            return input;

        List<StatusWithScore> scored = new ArrayList<>();
        java.time.Instant now = java.time.Instant.now();

        // 0. Analyze trends if trending modifier is enabled
        Map<String, Double> trendScores = null;
        FeedRecipe.KitchenConfig.Modifier trendingMod = null;
        if (config.modifiers != null) {
            for (FeedRecipe.KitchenConfig.Modifier mod : config.modifiers) {
                if ("trending".equals(mod.type)) {
                    trendingMod = mod;
                    // Hybrid Analysis with Server Context
                    trendScores = trendAnalyzer.analyzeHybridTrends(input, serverContext != null ? serverContext : TrendAnalyzer.ServerTrendContext.EMPTY);
                    break;
                }
            }
        }
        
        final TrendAnalyzer.ServerTrendContext finalServerContext = serverContext != null ? serverContext : TrendAnalyzer.ServerTrendContext.EMPTY;

        // 1. Calculate Scores
        for (Status s : input) {
            double score = calculateScore(s, config, now, trendScores, finalServerContext, trendingMod, logger);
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

        // Unwrap scored for clustering steps
        List<Status> currentList = new ArrayList<>();
        for (StatusWithScore sws : scored) {
            currentList.add(sws.status);
        }

        // NEW: Apply Clustering and Diversity
        if (config.modifiers != null) {
            for (FeedRecipe.KitchenConfig.Modifier mod : config.modifiers) {
                if ("similarity_cluster".equals(mod.type)) {
                    currentList = applySimilarityClustering(currentList, mod);
                } else if ("diversity".equals(mod.type)) {
                    currentList = applyDiversity(currentList, mod);
                }
            }
        }

        // 3. Sort
        final List<Status> finalList = currentList;
        if ("chronological".equals(config.baseSort)) {
            Collections.sort(finalList, createChronologicalComparator());
        } else {
            // Default to score - create a map for quick score lookup
            Map<String, Double> scoreMap = new HashMap<>();
            for (StatusWithScore sws : scored) {
                Status content = sws.status.reblog != null ? sws.status.reblog : sws.status;
                if (content.id != null) {
                    scoreMap.put(content.id, sws.score);
                }
            }

            // Use cached scores when available, otherwise recalculate
            final Map<String, Double> finalTrendScores = trendScores;
            final FeedRecipe.KitchenConfig.Modifier finalTrendingMod = trendingMod;
            
            Collections.sort(finalList, createScoreComparator(scoreMap, status -> 
                calculateScore(status, config, now, finalTrendScores, finalServerContext, finalTrendingMod, null)
            ));
        }

        return finalList;
    }

    public static Comparator<Status> createChronologicalComparator() {
        return (a, b) -> {
            Status contentA = a.reblog != null ? a.reblog : a;
            Status contentB = b.reblog != null ? b.reblog : b;
            if (contentB.createdAt == null)
                return -1;
            if (contentA.createdAt == null)
                return 1;
            return contentB.createdAt.compareTo(contentA.createdAt);
        };
    }

    public static Comparator<Status> createScoreComparator(Map<String, Double> scoreMap, Function<Status, Double> fallback) {
        return (a, b) -> {
            Status contentA = a.reblog != null ? a.reblog : a;
            Status contentB = b.reblog != null ? b.reblog : b;
            Double scoreA = (contentA.id != null) ? scoreMap.get(contentA.id) : null;
            Double scoreB = (contentB.id != null) ? scoreMap.get(contentB.id) : null;

            if (scoreA == null) scoreA = fallback != null ? fallback.apply(a) : 0.0;
            if (scoreB == null) scoreB = fallback != null ? fallback.apply(b) : 0.0;

            return Double.compare(scoreB, scoreA);
        };
    }

    public static Map<String, Double> calculateVelocityScores(List<Status> posts, TrendAnalyzer analyzer, TrendAnalyzer.ServerTrendContext context) {
        Map<String, Double> scores = new HashMap<>();
        for (Status s : posts) {
            Status content = s.reblog != null ? s.reblog : s;
            if (content.id != null) {
                scores.put(content.id, analyzer.calculatePostHotness(s, context));
            }
        }
        return scores;
    }

    private List<Status> applySimilarityClustering(List<Status> posts, FeedRecipe.KitchenConfig.Modifier mod) {
        // Optimization: Don't cluster if too few posts
        if (posts.size() < 20)
            return posts;

        logWithTrace("Starting Similarity Clustering on " + posts.size() + " posts");

        PostSimilarityCalculator simCalc = new PostSimilarityCalculator();
        simCalc.prepare(posts);

        KMeansClustering clustering = new KMeansClustering();
        // Optimization: Limit max clusters to 5 to avoid O(N*K) explosion
        int k = Math.min(5, Math.max(1, posts.size() / 10));

        List<PostCluster> clusters = clustering.cluster(posts, k, simCalc);

        ClusterSelector selector = new ClusterSelector();
        int maxPerCluster = mod.maxPerCluster != null ? mod.maxPerCluster : 1;
        String strategyStr = mod.clusterStrategy != null ? mod.clusterStrategy : "best_score";

        ClusterSelector.Strategy strategy;
        switch (strategyStr) {
            case "most_recent":
                strategy = ClusterSelector.Strategy.MOST_RECENT;
                break;
            case "centroid":
                strategy = ClusterSelector.Strategy.CENTROID_THEN_SCORE;
                break;
            case "best_score":
            default:
                strategy = ClusterSelector.Strategy.BEST_SCORE;
                break;
        }

        java.util.Comparator<Status> engagementComparator = (s1, s2) -> {
            Status c1 = s1.reblog != null ? s1.reblog : s1;
            Status c2 = s2.reblog != null ? s2.reblog : s2;
            double score1 = (c1.favouritesCount * 1.0) + (c1.reblogsCount * 2.5) + (c1.repliesCount * 1.5);
            double score2 = (c2.favouritesCount * 1.0) + (c2.reblogsCount * 2.5) + (c2.repliesCount * 1.5);
            return Double.compare(score2, score1);
        };

        return selector.selectDiversePosts(clusters, maxPerCluster, strategy, engagementComparator);
    }

    private List<Status> applyDiversity(List<Status> posts, FeedRecipe.KitchenConfig.Modifier mod) {
        if (posts.isEmpty())
            return posts;

        List<Status> result = new ArrayList<>();
        Map<String, Integer> authorCounts = new HashMap<>();

        int maxPerDimension = mod.maxPerCluster != null ? mod.maxPerCluster : 1;

        for (Status s : posts) {
            boolean allow = true;

            if (mod.diversityDimensions == null || mod.diversityDimensions.contains("author")) {
                String authorId = s.account != null ? s.account.id : "unknown";
                int count = authorCounts.getOrDefault(authorId, 0);
                if (count >= maxPerDimension) {
                    allow = false;
                } else {
                    authorCounts.put(authorId, count + 1);
                }
            }

            if (allow) {
                result.add(s);
            }
        }
        return result;
    }

    /**
     * Valida um valor double, garantindo que não seja NaN, Infinity ou negativo
     * quando não permitido.
     * 
     * @param value         Valor a validar
     * @param allowNegative Se true, permite valores negativos (mas ainda valida
     *                      NaN/Infinity)
     * @param defaultValue  Valor padrão a retornar se o valor for inválido
     * @return Valor validado ou defaultValue se inválido
     */
    private double validateDouble(double value, boolean allowNegative, double defaultValue) {
        if (Double.isNaN(value) || Double.isInfinite(value)) {
            Log.w(TAG, "Invalid double value detected: " + value + ", using default: " + defaultValue);
            return defaultValue;
        }
        if (!allowNegative && value < 0.0) {
            Log.w(TAG, "Negative value not allowed: " + value + ", using default: " + defaultValue);
            return defaultValue;
        }
        return value;
    }

    private double calculateScore(Status status, FeedRecipe.KitchenConfig config, java.time.Instant now,
            Map<String, Double> trendScores, TrendAnalyzer.ServerTrendContext serverContext, FeedRecipe.KitchenConfig.Modifier trendingMod,
            FeedDecisionLogger logger) {
        Status content = status.reblog != null ? status.reblog : status;
        double score = (content.favouritesCount * 1.0) + (content.reblogsCount * 2.5) + (content.repliesCount * 1.5);

        // Validar score base
        // score = validateDouble(score, false, 0.0);

        DecisionLog.ScoreBreakdown breakdown = new DecisionLog.ScoreBreakdown();
        breakdown.base = score;

        if (config.modifiers != null) {
            for (FeedRecipe.KitchenConfig.Modifier mod : config.modifiers) {
                if ("freshness".equals(mod.type) && mod.decayMinutes != null && mod.decayMinutes > 0
                        && content.createdAt != null) {
                    long ageMinutes = java.time.temporal.ChronoUnit.MINUTES.between(content.createdAt, now);
                    if (ageMinutes < 0) {
                        breakdown.freshnessFactor = 1.0;
                        Log.v(TAG, String.format("KITCHEN freshness: id=%s age=%d min (future post), factor=1.0",
                                status.id, ageMinutes));
                    } else {
                        double factor = Math.max(0.0, Math.min(1.0, 1.0 - ((double) ageMinutes / mod.decayMinutes)));
                        score *= factor;
                        breakdown.freshnessFactor = factor;
                        Log.v(TAG, String.format("KITCHEN freshness: id=%s age=%d min, decay=%d min, factor=%.2f",
                                status.id, ageMinutes, mod.decayMinutes, factor));
                    }
                }
                if ("sentiment_boost".equals(mod.type) && mod.sentimentBoost != null) {
                    double sentiment = sentimentAnalyzer.analyzeSentiment(content);
                    sentiment = validateDouble(sentiment, true, 0.0);
                    double validSentimentBoost = mod.sentimentBoost;

                    if (sentiment > 0.0 && validSentimentBoost > 0.0) {
                        double boost = 1.0 + (sentiment * validSentimentBoost);
                        score *= boost;
                        breakdown.sentimentBoost = boost;
                        Log.v(TAG,
                                String.format("KITCHEN sentiment: id=%s sentiment=%.2f, boost_mult=%.2f, result=%.2f",
                                        status.id, sentiment, validSentimentBoost, boost));
                    } else {
                        Log.v(TAG,
                                String.format(
                                        "KITCHEN sentiment: id=%s sentiment=%.2f (not boosted, <= 0.0 or invalid)",
                                        status.id, sentiment));
                    }
                }
                if ("trending".equals(mod.type) && trendScores != null && !trendScores.isEmpty()) {
                    // Manual calculation of max tag score since getPostTrendScore was removed
                    double postTrendScore = 0.0;
                    if (content.tags != null) {
                        for (Hashtag tag : content.tags) {
                            if (tag.name != null) {
                                Double val = trendScores.get(tag.name.toLowerCase());
                                if (val != null) {
                                    postTrendScore = Math.max(postTrendScore, val);
                                }
                            }
                        }
                    }
                    
                    // Also check if the STATUS itself is trending globally (Server Context)
                    if (serverContext != null && content.id != null && serverContext.trendingStatusIds.contains(content.id)) {
                         // Apply a massive additive bonus or multiplier?
                         // For "trending" modifier, it usually expects a score. 
                         // Let's add a big fixed score to make sure it passes thresholds.
                         postTrendScore += 5.0; 
                         Log.v(TAG, "KITCHEN trending: id=" + content.id + " is in GLOBAL TRENDING STATUSES. Boosted.");
                    }

                    postTrendScore = validateDouble(postTrendScore, false, 0.0);

                    double threshold = (mod.growthThreshold != null && mod.growthThreshold > 0.0) ? mod.growthThreshold
                            : 0.3;

                    if (postTrendScore >= threshold) {
                        double boost = 1.0 + postTrendScore;
                        score *= boost;

                        breakdown.trendBoost = boost;
                        Log.v(TAG, String.format("KITCHEN trending: id=%s trend_score=%.2f, threshold=%.2f, boost=%.2f",
                                status.id, postTrendScore, threshold, boost));
                    } else {
                        Log.v(TAG, String.format(
                                "KITCHEN trending: id=%s trend_score=%.2f, threshold=%.2f (not boosted, below threshold)",
                                status.id, postTrendScore, threshold));
                    }
                } else if ("trending".equals(mod.type)) {
                    Log.v(TAG, String.format("KITCHEN trending: id=%s (not analyzed: trendScores=%s)",
                            status.id, trendScores == null ? "null" : "empty"));
                }
            }
        }

        score = validateDouble(score, false, breakdown.base);
        breakdown.finalScore = score;

        if (logger != null) {
            logger.logKitchenScore(status, breakdown);
        }

        return score;
    }

    private Future<TrendAnalyzer.ServerTrendContext> startServerTrendFetch(FeedRecipe.KitchenConfig config) {
        // Only fetch if trending modifier is present
        boolean needsTrends = false;
        if (config != null && config.modifiers != null) {
            for (FeedRecipe.KitchenConfig.Modifier mod : config.modifiers) {
                if ("trending".equals(mod.type)) {
                    needsTrends = true;
                    break;
                }
            }
        }

        if (!needsTrends) {
            return null;
        }

        return executor.submit(this::fetchServerTrends);
    }

    private TrendAnalyzer.ServerTrendContext fetchServerTrends() {
        Set<String> trendingTags = Collections.synchronizedSet(new HashSet<>());
        Set<String> trendingStatusIds = Collections.synchronizedSet(new HashSet<>());

        CountDownLatch latch = new CountDownLatch(2);

        // Fetch Tags
        new GetTrendingHashtags(20).setCallback(new Callback<>() {
            @Override
            public void onSuccess(List<Hashtag> result) {
                if (result != null) {
                    for (Hashtag h : result) {
                        if (h.name != null) trendingTags.add(h.name.toLowerCase());
                    }
                }
                latch.countDown();
            }

            @Override
            public void onError(ErrorResponse error) {
                Log.w(TAG, "Error fetching trending tags: " + error);
                latch.countDown();
            }
        }).exec(accountID);

        // Fetch Statuses
        new GetTrendingStatuses(0, 20).setCallback(new Callback<>() {
            @Override
            public void onSuccess(List<Status> result) {
                if (result != null) {
                    for (Status s : result) {
                        if (s.id != null) trendingStatusIds.add(s.id);
                    }
                }
                latch.countDown();
            }

            @Override
            public void onError(ErrorResponse error) {
                Log.w(TAG, "Error fetching trending statuses: " + error);
                latch.countDown();
            }
        }).exec(accountID);

        try {
            // Wait up to 5 seconds. Don't block the feed too long for trends.
            latch.await(5, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Log.w(TAG, "Interrupted while waiting for server trends");
        }

        return new TrendAnalyzer.ServerTrendContext(trendingTags, trendingStatusIds);
    }

    private double calculatePercentile(List<StatusWithScore> items, int percentile) {
        if (items.isEmpty())
            return 0;
        if (percentile <= 0)
            return -1.0; // Cool (show all) -1 ensures score >= 0 passes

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

        StatusWithScore(Status s, double sc) {
            status = s;
            score = sc;
        }
    }
}
