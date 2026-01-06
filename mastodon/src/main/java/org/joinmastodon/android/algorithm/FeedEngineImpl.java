package org.joinmastodon.android.algorithm;

import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import androidx.annotation.WorkerThread;

import org.joinmastodon.android.MastodonApp;
import org.joinmastodon.android.api.MastodonAPIController;
import org.joinmastodon.android.api.MastodonAPIRequest;
import org.joinmastodon.android.api.MastodonErrorResponse;
import org.joinmastodon.android.api.requests.search.GetSearchResults;
import org.joinmastodon.android.api.requests.timelines.GetHashtagTimeline;
import org.joinmastodon.android.api.requests.timelines.GetHomeTimeline;
import org.joinmastodon.android.api.requests.timelines.GetListTimeline;
import org.joinmastodon.android.api.requests.timelines.GetPublicTimeline;
import org.joinmastodon.android.api.requests.statuses.GetStatusByID;
import org.joinmastodon.android.api.requests.trends.GetTrendingHashtags;
import org.joinmastodon.android.api.requests.trends.GetTrendingStatuses;
import org.joinmastodon.android.model.FeedRecipe;
import org.joinmastodon.android.model.Hashtag;
import org.joinmastodon.android.model.SearchResults;
import org.joinmastodon.android.model.Status;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;
import java.io.FileWriter;
import java.io.IOException;

import me.grishka.appkit.api.Callback;
import me.grishka.appkit.api.ErrorResponse;

public class FeedEngineImpl implements FeedEngine {
    private static final String TAG = "FeedEngine";

    /**
     * Duration to cache server trends to prevent rate limiting.
     * Based on Mastodon API rate limits: 300 requests/5min authenticated.
     * fetchServerTrends makes 2 requests (hashtags + statuses), so 4-minute
     * refresh interval uses ~30 requests/hour, well below the limit.
     */
    private static final long TREND_CACHE_DURATION_MS = 5 * 60 * 1000; // 5 minutes

    /**
     * Interval for background refresh of trending data.
     * Refreshes slightly before cache expires to ensure fresh data is always
     * available.
     * Based on rate limiting: 300 requests/5min authenticated, fetchServerTrends
     * uses 2 requests.
     */
    private static final long TREND_REFRESH_INTERVAL_MS = 4 * 60 * 1000; // 4 minutes

    /**
     * Duration to cache "More Like This" search results to prevent rate limiting
     * from repeated pull-to-refresh.
     */
    private static final long MORE_LIKE_THIS_CACHE_DURATION_MS = 30 * 1000; // 30 seconds

    private final String accountID;
    private final NetworkReachCalculator networkReachCalculator;
    private final SimpleSentimentAnalyzer sentimentAnalyzer;
    private final TrendAnalyzer trendAnalyzer;
    private final SynonymDatabase synonymDatabase;
    private volatile boolean cancelled = false;
    private final Handler uiHandler;
    private final AtomicBoolean preloadInitiated = new AtomicBoolean(false);
    // Use single-threaded executor since we enforce mutual exclusion anyway
    // This prevents thread proliferation and is more resource-efficient
    private final ExecutorService executor;
    private final ScheduledExecutorService scheduledExecutor;
    private final AtomicReference<Future<?>> currentTask = new AtomicReference<>();

    /**
     * Scheduled task for background refresh of trending data.
     */
    private volatile java.util.concurrent.ScheduledFuture<?> trendRefreshTask = null;

    /**
     * Cached server trends to reduce API calls.
     */
    private volatile TrendAnalyzer.ServerTrendContext cachedServerTrends = null;
    private volatile long cachedServerTrendsTimestamp = 0;

    /**
     * Pre-compiled regex patterns for keyword blocklist filtering.
     * Compiled once per processFeed call to avoid recompilation in hot loop.
     */
    private volatile List<Pattern> keywordBlocklistPatterns = Collections.emptyList();

    /**
     * Cache for IDF index to avoid recalculation when corpus hasn't changed.
     * Key: hash of corpus IDs, Value: cached IDF map
     * 
     * Uses ConcurrentHashMap for thread-safe concurrent reads and writes.
     * LRU eviction is handled manually in updateIdfCache() since ConcurrentHashMap
     * doesn't support removeEldestEntry().
     */
    private static final int MAX_IDF_CACHE_SIZE = 10; // Limit cache size

    private record IdfCacheEntry(Map<String, Double> idfMap, Set<String> postIds) {
    }

    private final ConcurrentHashMap<String, IdfCacheEntry> idfCache = new ConcurrentHashMap<>();

    /**
     * Cache for "More Like This" search results to prevent rate limiting.
     * Key: combination of hashtags/keywords used for search
     * Value: cached search results with timestamp
     */
    private record CachedSearchResult(
            List<Status> results,
            long timestamp) {
        boolean isExpired(long ttlMs) {
            return (System.currentTimeMillis() - timestamp) > ttlMs;
        }
    }

    private final Map<String, CachedSearchResult> moreLikeThisCache = Collections.synchronizedMap(new HashMap<>());

    public FeedEngineImpl(String accountID) {
        this.accountID = accountID;
        this.networkReachCalculator = createNetworkReachCalculator(accountID);
        this.sentimentAnalyzer = createSentimentAnalyzer();
        this.trendAnalyzer = new TrendAnalyzer();
        this.synonymDatabase = createSynonymDatabase();
        this.uiHandler = createUiHandler();
        // Initialize executor after accountID is set
        this.executor = new ThreadPoolExecutor(
                1, 1, // Single thread for sequential processing
                0L, TimeUnit.MILLISECONDS,
                new LinkedBlockingQueue<>(),
                r -> {
                    Thread t = new Thread(r, "FeedEngine-" + accountID.hashCode());
                    t.setDaemon(true);
                    return t;
                });
        // Scheduled executor for retry logic (replaces raw thread creation)
        this.scheduledExecutor = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "FeedEngine-Scheduler-" + accountID.hashCode());
            t.setDaemon(true);
            return t;
        });
        // Trigger background loading of resources (singletons will only load once)
        if (MastodonApp.context != null) {
            sentimentAnalyzer.loadFromResources(MastodonApp.context);
            synonymDatabase.loadFromResources(MastodonApp.context);
        }
        // Preload is now triggered asynchronously via initPreload() to avoid blocking
        // the main thread
    }

    // Factory methods kept for testability, but now return singletons in production
    protected SynonymDatabase createSynonymDatabase() {
        return SynonymDatabase.getInstance();
    }

    protected SimpleSentimentAnalyzer createSentimentAnalyzer() {
        return SimpleSentimentAnalyzer.getInstance();
    }

    protected NetworkReachCalculator createNetworkReachCalculator(String accountID) {
        return new NetworkReachCalculator(accountID);
    }

    protected Handler createUiHandler() {
        return new Handler(Looper.getMainLooper());
    }

    /**
     * Initializes preloading of network reach data in a background thread.
     * Also starts background refresh of trending data to keep cache fresh.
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
            // Start background refresh of trending data
            startTrendRefresh();
        }
    }

    /**
     * Starts periodic background refresh of trending data.
     * Uses scheduledExecutor to refresh cache before it expires, ensuring fresh
     * data
     * is always available without blocking user requests.
     * 
     * Rate limiting considerations:
     * - Authenticated: 300 requests/5min (600 requests/hour)
     * - fetchServerTrends makes 2 requests (hashtags + statuses)
     * - Refresh interval: 4 minutes
     * - Usage: ~30 requests/hour, well below limit
     */
    private void startTrendRefresh() {
        // Cancel existing task if any
        if (trendRefreshTask != null) {
            trendRefreshTask.cancel(false);
        }

        // Schedule periodic refresh
        trendRefreshTask = scheduledExecutor.scheduleWithFixedDelay(
                this::refreshTrendsInBackground,
                0, // Initial delay: start immediately
                TREND_REFRESH_INTERVAL_MS,
                TimeUnit.MILLISECONDS);

        Log.d(TAG, "Started background trending data refresh (interval: " +
                (TREND_REFRESH_INTERVAL_MS / 1000) + "s)");
    }

    /**
     * Refreshes trending data in the background without blocking.
     * fetchServerTrends() already updates the cache, so we just call it and log the
     * result.
     * Errors are logged but don't interrupt the refresh schedule.
     */
    private void refreshTrendsInBackground() {
        try {
            Log.d(TAG, "Background refresh of trending data started");
            TrendAnalyzer.ServerTrendContext result = fetchServerTrends();

            // fetchServerTrends() already updates cachedServerTrends and
            // cachedServerTrendsTimestamp
            if (result != null) {
                Log.d(TAG, "Background trending refresh completed: " +
                        result.trendingHashtags.size() + " tags, " +
                        result.trendingStatusIds.size() + " statuses");
            }
        } catch (Exception e) {
            // Log error but don't interrupt refresh schedule
            Log.w(TAG, "Error refreshing trending data in background", e);
        }
    }

    @Override
    public void processFeed(FeedRecipe recipe, FeedEngineCallback callback) {
        processFeed(recipe, null, 80, callback);
    }

    protected void logWithTrace(String message) {
        // Removed costly Throwable creation that was causing OOM and high CPU
        Log.d(TAG, "FEED_TRACE: " + message);
    }

    protected void logError(String message, Throwable t) {
        Log.e(TAG, message, t);
    }

    protected void logWarning(String message) {
        Log.w(TAG, message);
    }

    protected void logDebug(String message) {
        Log.d(TAG, message);
    }

    protected FeedDecisionLogger createLogger(String recipeId) {
        return new FeedDecisionLogger(recipeId);
    }

    /**
     * Helper method to check if the current task should be cancelled.
     * Checks both the task-specific cancellation flag and the thread interrupt
     * status.
     * 
     * @param taskCancelled The task-specific cancellation flag
     * @return true if the task should be cancelled, false otherwise
     */
    private boolean shouldCancel(AtomicBoolean taskCancelled) {
        // Use isInterrupted() instead of interrupted() to avoid clearing the flag,
        // which was causing cancellation signals to be lost on subsequent checks.
        return taskCancelled.get() || Thread.currentThread().isInterrupted();
    }

    protected void postToUi(Runnable runnable) {
        uiHandler.post(runnable);
    }

    @Override
    public void processFeed(FeedRecipe recipe, String maxId, int count, FeedEngineCallback callback) {
        // #region agent log
        try {
            if (org.joinmastodon.android.MastodonApp.context != null) {
                java.io.File logFile = new java.io.File(org.joinmastodon.android.MastodonApp.context.getFilesDir(),
                        "debug.log");
                try (java.io.FileWriter fw = new java.io.FileWriter(logFile, true)) {
                    fw.write(
                            "{\"sessionId\":\"debug-session\",\"runId\":\"run1\",\"hypothesisId\":\"C\",\"location\":\"FeedEngineImpl.java:305\",\"message\":\"processFeed entry\",\"data\":{\"maxId\":\""
                                    + (maxId != null ? maxId : "null") + "\",\"count\":\"" + count
                                    + "\",\"isRefresh\":\"" + (maxId == null) + "\"},\"timestamp\":"
                                    + System.currentTimeMillis() + "}\n");
                }
            }
        } catch (java.io.IOException ignored) {
        }
        // #endregion
        logWithTrace("processFeed start for recipe: " + recipe.id);

        // Cancel any existing task to prevent "multiple connections" and resource
        // overlap
        Future<?> previousTask = currentTask.getAndSet(null);
        if (previousTask != null) {
            logDebug("Cancelling previous processFeed task");
            previousTask.cancel(true);
        }

        // Create a task-specific cancellation signal to avoid interference from other
        // tasks
        final AtomicBoolean taskCancelled = new AtomicBoolean(false);

        // Run on a separate executor to avoid blocking the MastodonAPIController thread
        // which causes a deadlock because API requests are dispatched on that same
        // thread.
        final Future<?> taskFuture = executor.submit(() -> {
            FeedDecisionLogger logger = createLogger(recipe.id);
            try {
                if (shouldCancel(taskCancelled))
                    return;

                // Get trending data from cache (decoupled from timeline processing)
                // Background refresh keeps cache updated, so we just use it directly
                // This ensures timeline processing never blocks on trending API calls
                TrendAnalyzer.ServerTrendContext trendContext = getCachedTrends(recipe.kitchen);

                // Check for cancellation
                if (shouldCancel(taskCancelled))
                    return;

                // Pre-compile keyword blocklist patterns to avoid recompilation in hot loop
                if (recipe.diet != null && recipe.diet.keywordBlocklist != null) {
                    compileKeywordPatterns(recipe.diet.keywordBlocklist);
                } else {
                    keywordBlocklistPatterns = Collections.emptyList();
                }

                // STAGE 1: PANTRY
                logger.startPantry();
                logWithTrace("Starting PANTRY stage");
                List<Status> pantry = fetchPantry(recipe.pantry, recipe.kitchen, maxId, count, logger, taskCancelled);
                logWithTrace("Finished PANTRY stage, items: " + pantry.size());

                if (shouldCancel(taskCancelled))
                    return;

                reportStage(Stage.PANTRY, pantry, callback);

                if (shouldCancel(taskCancelled))
                    return;

                // STAGE 2: DIET
                logger.startDiet();
                logWithTrace("Starting DIET stage");
                logger.setDietInputCount(pantry.size());
                List<Status> diet = applyDiet(pantry, recipe.diet, logger);
                String fallbackReason = null; // Track fallback activation

                // Apply fallback if diet result is empty (relax filters progressively)
                if (!pantry.isEmpty() && diet.isEmpty() && recipe.diet != null) {
                    logWithTrace("Diet filters removed all posts, attempting fallback");
                    List<Status> fallbackResult = applyFallbackIfEmpty(pantry, recipe.diet, logger);
                    if (!fallbackResult.isEmpty()) {
                        diet = fallbackResult;
                        fallbackReason = "keyword_blocklist_relaxed";
                        logger.logFallback("diet_empty_fallback: " + fallbackReason);
                        Log.i(TAG, String.format("Diet fallback activated (%s): recovered %d posts",
                                fallbackReason, diet.size()));
                    }
                }

                // Apply Network Reach Filter
                if (recipe.pantry.networkReach != null && recipe.pantry.networkReach.enabled) {
                    logWithTrace("Applying Network Reach Filter");
                    List<Status> beforeNetworkReach = new ArrayList<>(diet);
                    diet = applyNetworkReachFilter(diet, recipe.pantry.networkReach, logger);
                    // If Network Reach filter also emptied the result, fallback reason stays the
                    // same
                    if (!beforeNetworkReach.isEmpty() && diet.isEmpty() && fallbackReason == null) {
                        fallbackReason = "network_reach_filter_too_restrictive";
                        logger.logFallback("diet_empty_fallback: " + fallbackReason);
                    }
                }
                logger.setDietOutputCount(diet.size());
                logger.endDiet();

                reportStage(Stage.DIET, diet, callback);
                logWithTrace("Finished DIET stage, items: " + diet.size());

                if (shouldCancel(taskCancelled))
                    return;

                // STAGE 3: KITCHEN
                logger.startKitchen();
                logWithTrace("Starting KITCHEN stage");

                // Trending data is already retrieved from cache (decoupled, non-blocking)
                // trendContext was set earlier from cache, never blocks on API calls

                logger.setKitchenInputCount(diet.size());
                KitchenResult kitchenResult = applyKitchen(diet, recipe.kitchen, logger, trendContext);
                List<Status> kitchen = kitchenResult.items;
                Map<String, Double> scoreMap = kitchenResult.scoreMap;
                Set<String> hotPostIds = kitchenResult.hotPostIds;
                logger.setKitchenOutputCount(kitchen.size());
                logger.updateKitchenRanks(kitchen);

                // Store original size before limiting for pagination detection
                int originalKitchenSize = kitchen.size();

                // Limit results to requested count for pagination
                if (count > 0 && kitchen.size() > count) {
                    kitchen = kitchen.subList(0, count);
                }

                // Calculate pagination info from the FINAL kitchen results (after all filtering
                // and sorting)
                // This ensures we use the ID of the last post that was actually shown to the
                // user
                // Find the chronologically oldest status in the final kitchen results to use as
                // maxID for next page
                String nextPageMaxID = findOldestStatusId(kitchen);
                // Determine if there are more items: if pantry returned at least count items,
                // the API likely has more data. Also, if nextPageMaxID is null, we've reached
                // the end.
                boolean hasMoreItems = nextPageMaxID != null && pantry.size() >= count;

                logger.endKitchen();
                reportStage(Stage.KITCHEN, kitchen, callback);

                if (shouldCancel(taskCancelled))
                    return;

                logger.persist();
                final List<Status> finalKitchen = kitchen;
                final String finalNextPageMaxID = nextPageMaxID;
                final boolean finalHasMore = hasMoreItems;
                final Map<String, Double> finalScoreMap = scoreMap;
                final String finalFallbackReason = fallbackReason; // Capture fallback reason from diet stage
                final Set<String> finalHotPostIds = hotPostIds; // Capture hot post IDs

                // Use the new onCompleteWithResult for proper pagination support
                FeedResult result = new FeedResult(finalKitchen, finalNextPageMaxID, finalHasMore, finalScoreMap,
                        finalFallbackReason != null, finalFallbackReason, finalHotPostIds);
                postToUi(() -> callback.onCompleteWithResult(result));

            } catch (InterruptedException e) {
                // Restore interrupt status as per best practices
                Thread.currentThread().interrupt();
                logDebug("Feed processing interrupted");
            } catch (Exception e) {
                if (!taskCancelled.get()) {
                    logError("Error processing feed", e);
                    logger.logError(e.toString());
                    postToUi(() -> callback.onError(e));
                }
            } finally {
                // Task cleanup is handled by the next processFeed call via getAndSet(null)
            }
        });
        // Set currentTask immediately to prevent race condition
        currentTask.set(taskFuture);
    }

    /**
     * Finds the ID of the chronologically oldest status in the list.
     * This is used for proper pagination - we need the oldest item's ID
     * to request the next page of results from the API.
     * 
     * @param statuses List of statuses (may be in any order)
     * @return The ID of the oldest status, or null if the list is empty
     */
    private String findOldestStatusId(List<Status> statuses) {
        if (statuses == null || statuses.isEmpty()) {
            return null;
        }

        Status oldest = null;
        for (Status s : statuses) {
            Status content = s.reblog != null ? s.reblog : s;
            if (content.createdAt == null)
                continue;

            if (oldest == null) {
                oldest = s;
            } else {
                Status oldestContent = oldest.reblog != null ? oldest.reblog : oldest;
                if (oldestContent.createdAt == null || content.createdAt.isBefore(oldestContent.createdAt)) {
                    oldest = s;
                }
            }
        }

        return oldest != null ? oldest.id : null;
    }

    @Override
    public void cancel() {
        Future<?> task = currentTask.getAndSet(null);
        if (task != null) {
            task.cancel(true);
        }
        // Note: No need to cancel trending task - it's decoupled and uses cache only
    }

    @Override
    public void shutdown() {
        cancel();
        // Cancel background refresh task
        if (trendRefreshTask != null) {
            trendRefreshTask.cancel(false);
            trendRefreshTask = null;
        }
        executor.shutdownNow();
        scheduledExecutor.shutdownNow();
    }

    @Override
    public NetworkReachCalculator getNetworkReachCalculator() {
        return networkReachCalculator;
    }

    protected void reportStage(Stage stage, List<Status> data, FeedEngineCallback callback) {
        postToUi(() -> callback.onStageComplete(stage, data));
    }

    /**
     * Pre-normalizes a list of hashtags into a Set for O(1) lookup.
     * Returns empty set for null/empty input.
     */
    private static Set<String> normalizeHashtagList(List<String> tags) {
        if (tags == null || tags.isEmpty()) {
            return Collections.emptySet();
        }
        Set<String> normalized = new HashSet<>();
        for (String tag : tags) {
            String norm = FeedChefUtils.normalizeHashtag(tag);
            if (!norm.isEmpty()) {
                normalized.add(norm);
            }
        }
        return normalized;
    }

    private List<Status> fetchPantry(FeedRecipe.PantryConfig config, FeedDecisionLogger logger,
            AtomicBoolean taskCancelled)
            throws InterruptedException {
        return fetchPantry(config, null, null, 80, logger, taskCancelled);
    }

    protected List<Status> fetchPantry(FeedRecipe.PantryConfig config, FeedRecipe.KitchenConfig kitchenConfig,
            String maxId, int count, FeedDecisionLogger logger, AtomicBoolean taskCancelled)
            throws InterruptedException {
        // #region agent log
        try {
            if (org.joinmastodon.android.MastodonApp.context != null) {
                java.io.File logFile = new java.io.File(org.joinmastodon.android.MastodonApp.context.getFilesDir(),
                        "debug.log");
                try (java.io.FileWriter fw = new java.io.FileWriter(logFile, true)) {
                    fw.write(
                            "{\"sessionId\":\"debug-session\",\"runId\":\"run1\",\"hypothesisId\":\"C\",\"location\":\"FeedEngineImpl.java:552\",\"message\":\"fetchPantry entry\",\"data\":{\"maxId\":\""
                                    + (maxId != null ? maxId : "null") + "\",\"count\":\"" + count
                                    + "\",\"isRefresh\":\"" + (maxId == null) + "\"},\"timestamp\":"
                                    + System.currentTimeMillis() + "}\n");
                }
            }
        } catch (java.io.IOException ignored) {
        }
        // #endregion

        // Check if extended fetch is enabled (only on initial load, not pagination)
        if (config.fetchHoursBack > 0 && maxId == null && "home".equals(config.scope)) {
            logWithTrace("Extended fetch enabled: " + config.fetchHoursBack + " hours back");
            List<Status> extendedResult = fetchPantryExtended(config, kitchenConfig, count, logger, taskCancelled);
            if (!extendedResult.isEmpty()) {
                return extendedResult;
            }
            // Fall through to standard fetch if extended returns empty
            logWithTrace("Extended fetch returned empty, falling back to standard fetch");
        }

        // Use thread-safe lists for concurrent access
        List<Status> scopeResults = new CopyOnWriteArrayList<>();
        List<Status> hashtagResults = new CopyOnWriteArrayList<>();
        List<Status> moreLikeThisResults = new CopyOnWriteArrayList<>();

        // Track active requests to cancel them on timeout or manual cancellation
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

        // 3. More Like This Search (only on first page, not when paginating, and only
        // if focus is active)
        // This runs in parallel with other fetches but has its own graceful error
        // handling
        if (maxId == null && kitchenConfig != null) {
            List<String> hashtags = (kitchenConfig.activeFocusHashtags != null) ? kitchenConfig.activeFocusHashtags
                    : Collections.emptyList();
            List<String> keywords = (kitchenConfig.activeFocusKeywords != null) ? kitchenConfig.activeFocusKeywords
                    : Collections.emptyList();
            // #region agent log
            try {
                if (org.joinmastodon.android.MastodonApp.context != null) {
                    java.io.File logFile = new java.io.File(org.joinmastodon.android.MastodonApp.context.getFilesDir(),
                            "debug.log");
                    try (java.io.FileWriter fw = new java.io.FileWriter(logFile, true)) {
                        fw.write(
                                "{\"sessionId\":\"debug-session\",\"runId\":\"run1\",\"hypothesisId\":\"B\",\"location\":\"FeedEngineImpl.java:595\",\"message\":\"More Like This check\",\"data\":{\"maxId\":\""
                                        + (maxId != null ? maxId : "null") + "\",\"hasHashtags\":\""
                                        + !hashtags.isEmpty() + "\",\"hasKeywords\":\"" + !keywords.isEmpty()
                                        + "\"},\"timestamp\":" + System.currentTimeMillis() + "}\n");
                    }
                }
            } catch (java.io.IOException ignored) {
            }
            // #endregion
            if (!hashtags.isEmpty() || !keywords.isEmpty()) {
                try {
                    // Try to find source post for re-ranking
                    // We'll search for it in the results after they're collected
                    Status sourcePost = null;
                    String sourceStatusId = kitchenConfig.activeFocusSourceStatusId;

                    // Fetch More Like This search (with graceful fallback - errors don't break
                    // feed)
                    List<Status> moreLikeThis = fetchMoreLikeThisSearch(kitchenConfig, logger, taskCancelled,
                            sourcePost);
                    // #region agent log
                    try {
                        if (org.joinmastodon.android.MastodonApp.context != null) {
                            java.io.File logFile = new java.io.File(
                                    org.joinmastodon.android.MastodonApp.context.getFilesDir(), "debug.log");
                            try (java.io.FileWriter fw = new java.io.FileWriter(logFile, true)) {
                                fw.write(
                                        "{\"sessionId\":\"debug-session\",\"runId\":\"run1\",\"hypothesisId\":\"B\",\"location\":\"FeedEngineImpl.java:609\",\"message\":\"More Like This search completed\",\"data\":{\"resultSize\":\""
                                                + moreLikeThis.size() + "\"},\"timestamp\":"
                                                + System.currentTimeMillis() + "}\n");
                            }
                        }
                    } catch (java.io.IOException ignored) {
                    }
                    // #endregion
                    moreLikeThisResults.addAll(moreLikeThis);
                    logWithTrace("More Like This search returned " + moreLikeThis.size() + " statuses");
                } catch (InterruptedException e) {
                    // Cancellation is fine, just continue
                    logWithTrace("More Like This search was cancelled");
                } catch (Exception e) {
                    // Graceful fallback: log error but continue with feed normal
                    logWarning("More Like This search failed (continuing with feed normal): " + e.getMessage());
                    if (logger != null) {
                        logger.logFallback("More Like This search exception: " + e.toString());
                    }
                }
            }
        }

        // Calculate timeout dynamically: base 30s + 10s per hashtag request
        // This gives more time when multiple requests are made in parallel
        long timeoutSeconds = 30L + (hashtagCount * 10L);
        logWithTrace("Waiting for pantry latch. Timeout: " + timeoutSeconds + "s");
        boolean completed = latch.await(timeoutSeconds, TimeUnit.SECONDS);
        logWithTrace("Pantry latch wait completed. Success: " + completed);

        if (!completed || taskCancelled.get() || Thread.interrupted()) {
            if (!completed)
                isTimedOut.set(true);
            Log.w(TAG, String.format(
                    "Pantry fetch stopped (timeout=%b, cancelled=%b). Tasks completed: %d/%d. Fetched scope: %d, tags: %d, moreLikeThis: %d",
                    isTimedOut.get(), taskCancelled.get(), totalTasks - (int) latch.getCount(), totalTasks,
                    scopeResults.size(),
                    hashtagResults.size(), moreLikeThisResults.size()));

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

            if (taskCancelled.get() || Thread.interrupted()) {
                throw new InterruptedException("Pantry fetch cancelled");
            }
        }

        int fetchedCount = scopeResults.size() + hashtagResults.size() + moreLikeThisResults.size();

        // Pre-normalize hashtag sets ONCE (not per-post)
        Set<String> excludeSet = normalizeHashtagList(config.hashtagsExclude);
        Set<String> includeSet = normalizeHashtagList(config.hashtagsInclude);

        // Filter scope results by hashtags (include/exclude)
        List<Status> filteredScopeResults = new ArrayList<>();

        for (Status s : scopeResults) {
            // 1. Check Exclusion
            if (FeedChefUtils.hasMatchingHashtag(s, excludeSet)) {
                continue; // Skip excluded posts
            }

            // 2. Check Inclusion
            if (!includeSet.isEmpty()) {
                if (FeedChefUtils.hasMatchingHashtag(s, includeSet)) {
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

        // Add More Like This search results first (most relevant to user's focus)
        for (Status s : moreLikeThisResults) {
            // Apply exclusion to More Like This results too
            if (FeedChefUtils.hasMatchingHashtag(s, excludeSet)) {
                continue;
            }

            if (seenIds.add(s.id)) {
                unique.add(s);
            }
        }

        // Add hashtag results (likely more relevant if explicitly searched)
        for (Status s : hashtagResults) {
            // Apply exclusion to explicit hashtag fetches too
            if (FeedChefUtils.hasMatchingHashtag(s, excludeSet)) {
                continue;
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

    /**
     * Fetches an extended corpus using cache-first strategy.
     * Called when PantryConfig.fetchHoursBack > 0 on initial page load.
     * 
     * Uses LocalPostRepository.getHybridPosts() to combine:
     * - Cached posts from the last N hours (fast, no API calls)
     * - Fresh posts from API (if fetchFreshOnTop is enabled)
     * 
     * @return List of posts, or empty list if fetch failed (caller should fallback)
     */
    private List<Status> fetchPantryExtended(FeedRecipe.PantryConfig config,
            FeedRecipe.KitchenConfig kitchenConfig, int count,
            FeedDecisionLogger logger, AtomicBoolean taskCancelled)
            throws InterruptedException {

        LocalPostRepository repo = new LocalPostRepository();
        CountDownLatch latch = new CountDownLatch(1);
        AtomicReference<List<Status>> resultRef = new AtomicReference<>(new ArrayList<>());
        AtomicReference<LocalPostRepository.HybridFetchResult> hybridResult = new AtomicReference<>();

        repo.getHybridPosts(accountID, config.fetchHoursBack, null, count,
                config.fetchFreshOnTop, new me.grishka.appkit.api.Callback<>() {
                    @Override
                    public void onSuccess(LocalPostRepository.HybridFetchResult result) {
                        hybridResult.set(result);
                        if (result != null && result.posts != null) {
                            resultRef.set(new ArrayList<>(result.posts));
                        }
                        latch.countDown();
                    }

                    @Override
                    public void onError(me.grishka.appkit.api.ErrorResponse error) {
                        Log.w(TAG, "Extended fetch failed: " + error);
                        latch.countDown();
                    }
                });

        // Wait with timeout
        boolean completed = latch.await(45, TimeUnit.SECONDS);

        if (taskCancelled.get() || Thread.interrupted()) {
            throw new InterruptedException("Extended fetch cancelled");
        }

        if (!completed) {
            Log.w(TAG, "Extended fetch timed out");
            return new ArrayList<>();
        }

        List<Status> extended = resultRef.get();
        LocalPostRepository.HybridFetchResult hr = hybridResult.get();

        if (hr != null) {
            logWithTrace(String.format("Extended fetch complete: %d total posts (%d cache, %d API)",
                    extended.size(), hr.cacheHits, hr.apiFetches));
        }

        return extended;
    }

    private MastodonAPIRequest<?> fetchScope(FeedRecipe.PantryConfig config, List<Status> result, CountDownLatch latch,
            AtomicBoolean isTimedOut) {
        return fetchScope(config, null, 80, result, latch, isTimedOut);
    }

    private MastodonAPIRequest<?> fetchScope(FeedRecipe.PantryConfig config, String maxId, int count,
            List<Status> result, CountDownLatch latch, AtomicBoolean isTimedOut) {
        return fetchScopeWithRetry(config, maxId, count, result, latch, isTimedOut, 0);
    }

    private MastodonAPIRequest<?> fetchScopeWithRetry(FeedRecipe.PantryConfig config, String maxId, int count,
            List<Status> result, CountDownLatch latch, AtomicBoolean isTimedOut, int retryAttempt) {
        final int MAX_RETRIES = 2;
        final long[] BACKOFF_MS = { 500, 1000 }; // 500ms, 1000ms

        Callback<List<Status>> cb = new Callback<>() {
            @Override
            public void onSuccess(List<Status> items) {
                if (!isTimedOut.get() && items != null)
                    result.addAll(items);
                if (retryAttempt > 0) {
                    Log.i(TAG, "fetchScope succeeded after " + retryAttempt + " retries");
                }
                latch.countDown();
            }

            @Override
            public void onError(ErrorResponse error) {
                if (shouldRetry(error, retryAttempt, MAX_RETRIES)) {
                    Log.w(TAG, "Error fetching scope (attempt " + (retryAttempt + 1) + "/" + (MAX_RETRIES + 1)
                            + "): " + error + ". Retrying...");

                    // Schedule retry with exponential backoff using ScheduledExecutorService
                    scheduledExecutor.schedule(() -> {
                        if (!isTimedOut.get()) {
                            try {
                                fetchScopeWithRetry(config, maxId, count, result, latch, isTimedOut,
                                        retryAttempt + 1);
                            } catch (Exception e) {
                                Log.e(TAG, "Error in retry", e);
                                latch.countDown();
                            }
                        } else {
                            latch.countDown();
                        }
                    }, BACKOFF_MS[retryAttempt], TimeUnit.MILLISECONDS);
                } else {
                    Log.w(TAG, "Error fetching scope (non-retryable or max retries reached): " + error);
                    latch.countDown();
                }
            }
        };

        MastodonAPIRequest<?> req = switch (config.scope) {
            case "home" -> new GetHomeTimeline(maxId, null, count, null, null).setCallback(cb);
            case "local" -> new GetPublicTimeline(true, false, maxId, null, count, null, null).setCallback(cb);
            case "federated" -> new GetPublicTimeline(false, false, maxId, null, count, null, null).setCallback(cb);
            case "list" -> {
                if (config.listId != null) {
                    yield new GetListTimeline(config.listId, maxId, null, count, null, null).setCallback(cb);
                } else {
                    latch.countDown();
                    yield null;
                }
            }
            default -> {
                latch.countDown();
                yield null;
            }
        };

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
        return fetchHashtagWithRetry(tag, maxId, count, result, latch, isTimedOut, 0);
    }

    private MastodonAPIRequest<?> fetchHashtagWithRetry(String tag, String maxId, int count, List<Status> result,
            CountDownLatch latch, AtomicBoolean isTimedOut, int retryAttempt) {
        final int MAX_RETRIES = 2;
        final long[] BACKOFF_MS = { 500, 1000 }; // 500ms, 1000ms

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
                        if (retryAttempt > 0) {
                            Log.i(TAG, "fetchHashtag (" + normalizedTag + ") succeeded after " + retryAttempt
                                    + " retries");
                        }
                        latch.countDown();
                    }

                    @Override
                    public void onError(ErrorResponse error) {
                        if (shouldRetry(error, retryAttempt, MAX_RETRIES)) {
                            Log.w(TAG, "Error fetching hashtag " + normalizedTag + " (attempt " + (retryAttempt + 1)
                                    + "/" + (MAX_RETRIES + 1) + "): " + error + ". Retrying...");

                            // Schedule retry with exponential backoff using ScheduledExecutorService
                            scheduledExecutor.schedule(() -> {
                                if (!isTimedOut.get()) {
                                    try {
                                        fetchHashtagWithRetry(tag, maxId, count, result, latch, isTimedOut,
                                                retryAttempt + 1);
                                    } catch (Exception e) {
                                        Log.e(TAG, "Error in hashtag retry", e);
                                        latch.countDown();
                                    }
                                } else {
                                    latch.countDown();
                                }
                            }, BACKOFF_MS[retryAttempt], TimeUnit.MILLISECONDS);
                        } else {
                            Log.w(TAG, "Error fetching hashtag " + normalizedTag
                                    + " (non-retryable or max retries reached): " + error);
                            latch.countDown();
                        }
                    }
                });

        req.exec(accountID);
        return req;
    }

    /**
     * Fetches statuses related to "More Like This" focus using the search API.
     * Implements cache/debounce to prevent rate limiting from repeated
     * pull-to-refresh.
     * 
     * Strategy:
     * 1. Check cache first (TTL 30s)
     * 2. Prioritize hashtags (work on all instances, with or without ElasticSearch)
     * 3. Fallback to keyword search only if no hashtags (simple query, no boolean
     * operators)
     * 4. Graceful fallback: if search fails, return empty list (don't break feed)
     * 
     * @param config        Kitchen config containing activeFocusKeywords and
     *                      activeFocusHashtags
     * @param logger        Optional logger for decision tracking
     * @param taskCancelled Cancellation signal
     * @param sourcePost    Optional source post for re-ranking results by
     *                      similarity
     * @return List of related statuses (may be empty if search fails or no focus
     *         active)
     */
    private List<Status> fetchMoreLikeThisSearch(FeedRecipe.KitchenConfig config, FeedDecisionLogger logger,
            AtomicBoolean taskCancelled, Status sourcePost) throws InterruptedException {
        // #region agent log
        try {
            if (org.joinmastodon.android.MastodonApp.context != null) {
                java.io.File logFile = new java.io.File(org.joinmastodon.android.MastodonApp.context.getFilesDir(),
                        "debug.log");
                try (java.io.FileWriter fw = new java.io.FileWriter(logFile, true)) {
                    fw.write(
                            "{\"sessionId\":\"debug-session\",\"runId\":\"run1\",\"hypothesisId\":\"B,E\",\"location\":\"FeedEngineImpl.java:896\",\"message\":\"fetchMoreLikeThisSearch entry\",\"data\":{\"hasMaxIdParam\":\"false\"},\"timestamp\":"
                                    + System.currentTimeMillis() + "}\n");
                }
            }
        } catch (java.io.IOException ignored) {
        }
        // #endregion
        // Check if "More Like This" is active
        List<String> hashtags = (config.activeFocusHashtags != null) ? config.activeFocusHashtags
                : Collections.emptyList();
        List<String> keywords = (config.activeFocusKeywords != null) ? config.activeFocusKeywords
                : Collections.emptyList();

        if (hashtags.isEmpty() && keywords.isEmpty()) {
            logWithTrace("No active focus keywords/hashtags, skipping More Like This search");
            return Collections.emptyList();
        }

        // Resolve source post for re-ranking (if we have ID but no post object)
        Status resolvedSourcePost = sourcePost;
        String sourceStatusId = config.activeFocusSourceStatusId;
        if (resolvedSourcePost == null && sourceStatusId != null && !sourceStatusId.isEmpty()) {
            // Try to fetch source post synchronously for re-ranking
            try {
                CountDownLatch sourcePostLatch = new CountDownLatch(1);
                final Status[] fetchedPost = new Status[1];

                new GetStatusByID(sourceStatusId)
                        .setCallback(new Callback<Status>() {
                            @Override
                            public void onSuccess(Status result) {
                                fetchedPost[0] = result;
                                sourcePostLatch.countDown();
                            }

                            @Override
                            public void onError(ErrorResponse error) {
                                logWarning("Failed to fetch source post for re-ranking: " + error);
                                sourcePostLatch.countDown();
                            }
                        })
                        .exec(accountID);

                // Wait up to 5 seconds for source post
                if (sourcePostLatch.await(5, TimeUnit.SECONDS)) {
                    resolvedSourcePost = fetchedPost[0];
                    if (resolvedSourcePost != null) {
                        logWithTrace("Fetched source post for re-ranking: " + sourceStatusId);
                    }
                }
            } catch (Exception e) {
                logWarning("Error fetching source post for re-ranking: " + e.getMessage());
                // Continue without re-ranking
            }
        }

        // Generate cache key from hashtags and keywords
        String cacheKey = generateSearchCacheKey(hashtags, keywords);

        // Check cache first (prevent rate limiting from repeated pull-to-refresh)
        synchronized (moreLikeThisCache) {
            CachedSearchResult cached = moreLikeThisCache.get(cacheKey);
            long cacheAge = cached != null ? (System.currentTimeMillis() - cached.timestamp) : -1;
            boolean isExpired = cached != null ? cached.isExpired(MORE_LIKE_THIS_CACHE_DURATION_MS) : true;
            // #region agent log
            try {
                if (org.joinmastodon.android.MastodonApp.context != null) {
                    java.io.File logFile = new java.io.File(org.joinmastodon.android.MastodonApp.context.getFilesDir(),
                            "debug.log");
                    try (java.io.FileWriter fw = new java.io.FileWriter(logFile, true)) {
                        fw.write(
                                "{\"sessionId\":\"debug-session\",\"runId\":\"run1\",\"hypothesisId\":\"E\",\"location\":\"FeedEngineImpl.java:950\",\"message\":\"More Like This cache check\",\"data\":{\"hasCache\":\""
                                        + (cached != null) + "\",\"cacheAge\":\"" + cacheAge + "\",\"isExpired\":\""
                                        + isExpired + "\"},\"timestamp\":" + System.currentTimeMillis() + "}\n");
                    }
                }
            } catch (java.io.IOException ignored) {
            }
            // #endregion
            if (cached != null && !isExpired) {
                logWithTrace("Using cached More Like This search results (age: " +
                        cacheAge + "ms)");
                return new ArrayList<>(cached.results); // Return copy to avoid modification
            }
        }

        logWithTrace("Fetching More Like This search: hashtags=" + hashtags + ", keywords=" + keywords);

        List<Status> searchResults = new CopyOnWriteArrayList<>();
        List<MastodonAPIRequest<?>> activeRequests = Collections.synchronizedList(new ArrayList<>());
        AtomicBoolean isTimedOut = new AtomicBoolean(false);

        // Determine number of search requests
        int hashtagSearchCount = Math.min(hashtags.size(), 3); // Max 3 hashtag searches
        int keywordSearchCount = (hashtags.isEmpty() && !keywords.isEmpty()) ? 1 : 0; // Only if no hashtags
        int totalSearches = hashtagSearchCount + keywordSearchCount;

        if (totalSearches == 0) {
            return Collections.emptyList();
        }

        CountDownLatch searchLatch = new CountDownLatch(totalSearches);

        // PRIORITY 1: Search by hashtags (work on all instances)
        for (int i = 0; i < hashtagSearchCount; i++) {
            String hashtag = hashtags.get(i);
            // Search query format: #hashtag (with # prefix for API)
            String query = hashtag.startsWith("#") ? hashtag : "#" + hashtag;

            MastodonAPIRequest<?> req = new GetSearchResults(query, GetSearchResults.Type.STATUSES, false, null, 0, 0)
                    .limit(20) // Conservative limit to reduce server load
                    .setCallback(new Callback<SearchResults>() {
                        @Override
                        public void onSuccess(SearchResults results) {
                            if (!isTimedOut.get() && !taskCancelled.get() && results.statuses != null) {
                                searchResults.addAll(results.statuses);
                                logWithTrace("More Like This search by hashtag '" + hashtag + "' returned " +
                                        results.statuses.size() + " statuses");
                            }
                            searchLatch.countDown();
                        }

                        @Override
                        public void onError(ErrorResponse error) {
                            // Graceful fallback: log but don't break feed
                            int statusCode = error instanceof org.joinmastodon.android.api.MastodonErrorResponse
                                    ? ((org.joinmastodon.android.api.MastodonErrorResponse) error).httpStatus
                                    : 0;
                            if (statusCode == 429 || statusCode == 503) {
                                logWarning("More Like This search rate limited (429/503) for hashtag '" + hashtag +
                                        "', continuing with feed normal");
                            } else {
                                logWarning("More Like This search failed for hashtag '" + hashtag + "': " + error);
                            }
                            if (logger != null) {
                                logger.logFallback("More Like This search error: " + error.toString());
                            }
                            searchLatch.countDown();
                        }
                    });

            activeRequests.add(req);
            req.exec(accountID);
        }

        // PRIORITY 2: Search by keyword (only if no hashtags, simple query, no boolean
        // operators) with defensive validation
        if (keywordSearchCount > 0 && !keywords.isEmpty()) {
            // Use buildSafeSearchQuery for defensive query building
            // This returns null if no valid keyword can be used (too short or stop-word)
            String query = buildSafeSearchQuery(Collections.emptyList(), keywords);

            // Skip keyword search if no valid query could be built
            if (query == null) {
                logWithTrace("Skipping keyword search: buildSafeSearchQuery returned null");
                searchLatch.countDown(); // Still count down to avoid hanging
            } else {
                String topKeyword = query; // For logging purposes

                MastodonAPIRequest<?> req = new GetSearchResults(query, GetSearchResults.Type.STATUSES, false, null, 0,
                        0)
                        .limit(20) // Conservative limit
                        .setCallback(new Callback<SearchResults>() {
                            @Override
                            public void onSuccess(SearchResults results) {
                                if (!isTimedOut.get() && !taskCancelled.get() && results.statuses != null) {
                                    searchResults.addAll(results.statuses);
                                    logWithTrace("More Like This search by keyword '" + topKeyword + "' returned " +
                                            results.statuses.size() + " statuses");
                                }
                                searchLatch.countDown();
                            }

                            @Override
                            public void onError(ErrorResponse error) {
                                // Graceful fallback: log but don't break feed
                                int statusCode = error instanceof org.joinmastodon.android.api.MastodonErrorResponse
                                        ? ((org.joinmastodon.android.api.MastodonErrorResponse) error).httpStatus
                                        : 0;
                                if (statusCode == 429 || statusCode == 503) {
                                    logWarning(
                                            "More Like This search rate limited (429/503) for keyword '" + topKeyword +
                                                    "', continuing with feed normal");
                                } else {
                                    logWarning(
                                            "More Like This search failed for keyword '" + topKeyword + "': " + error);
                                }
                                if (logger != null) {
                                    logger.logFallback("More Like This search error: " + error.toString());
                                }
                                searchLatch.countDown();
                            }
                        });

                activeRequests.add(req);
                req.exec(accountID);
            }
        }

        // Wait for searches to complete (with timeout)
        long timeoutSeconds = 15L; // Reasonable timeout for search API
        boolean completed = searchLatch.await(timeoutSeconds, TimeUnit.SECONDS);

        if (!completed || taskCancelled.get() || Thread.interrupted()) {
            if (!completed) {
                isTimedOut.set(true);
                logWarning("More Like This search timed out after " + timeoutSeconds + "s");
            }

            // Cancel pending requests
            synchronized (activeRequests) {
                for (MastodonAPIRequest<?> req : activeRequests) {
                    try {
                        req.cancel();
                    } catch (Exception e) {
                        Log.w(TAG, "Error cancelling search request", e);
                    }
                }
            }

            if (taskCancelled.get() || Thread.interrupted()) {
                throw new InterruptedException("More Like This search cancelled");
            }

            // Timeout: return empty list (graceful fallback)
            return Collections.emptyList();
        }

        // Deduplicate results by ID
        LinkedHashSet<String> seenIds = new LinkedHashSet<>();
        List<Status> uniqueResults = new ArrayList<>();
        for (Status s : searchResults) {
            if (seenIds.add(s.id)) {
                uniqueResults.add(s);
            }
        }

        logWithTrace("More Like This search completed: " + uniqueResults.size() + " unique statuses");
        // #region agent log
        try {
            if (org.joinmastodon.android.MastodonApp.context != null) {
                java.io.File logFile = new java.io.File(org.joinmastodon.android.MastodonApp.context.getFilesDir(),
                        "debug.log");
                try (java.io.FileWriter fw = new java.io.FileWriter(logFile, true)) {
                    java.util.List<String> resultIds = new java.util.ArrayList<>();
                    for (Status s : uniqueResults) {
                        if (resultIds.size() < 5)
                            resultIds.add(s.id);
                    }
                    fw.write(
                            "{\"sessionId\":\"debug-session\",\"runId\":\"run1\",\"hypothesisId\":\"B\",\"location\":\"FeedEngineImpl.java:1134\",\"message\":\"More Like This search results\",\"data\":{\"uniqueResultsSize\":\""
                                    + uniqueResults.size() + "\",\"first5Ids\":\"" + resultIds.toString()
                                    + "\"},\"timestamp\":" + System.currentTimeMillis() + "}\n");
                }
            }
        } catch (java.io.IOException ignored) {
        }
        // #endregion

        // HYBRID RE-RANKING: Sort results by semantic similarity to source post
        // This improves relevance beyond simple hashtag/keyword matching
        if (resolvedSourcePost != null && !uniqueResults.isEmpty()) {
            try {
                PostSimilarityCalculator calc = new PostSimilarityCalculator();

                // Build corpus: search results + source post (for TF-IDF context)
                List<Status> corpus = new ArrayList<>(uniqueResults);
                corpus.add(resolvedSourcePost);
                calc.prepare(corpus);

                // Sort by similarity (descending)
                // Capture for lambda (must be effectively final)
                final Status finalSourcePost = resolvedSourcePost;
                uniqueResults.sort((a, b) -> {
                    double simA = calc.calculateSimilarity(finalSourcePost, a);
                    double simB = calc.calculateSimilarity(finalSourcePost, b);
                    return Double.compare(simB, simA);
                });

                logWithTrace("Re-ranked " + uniqueResults.size() + " results by similarity to source post");
            } catch (Exception e) {
                // Graceful fallback: if re-ranking fails, return unsorted results
                logWarning("Re-ranking failed, returning unsorted results: " + e.getMessage());
            }
        }

        // Cache results
        synchronized (moreLikeThisCache) {
            moreLikeThisCache.put(cacheKey, new CachedSearchResult(uniqueResults, System.currentTimeMillis()));
            // Cleanup old cache entries (keep cache size reasonable)
            moreLikeThisCache.entrySet()
                    .removeIf(entry -> entry.getValue().isExpired(MORE_LIKE_THIS_CACHE_DURATION_MS * 2));
        }

        return uniqueResults;
    }

    /**
     * Generates a cache key from hashtags and keywords for More Like This searches.
     */
    private String generateSearchCacheKey(List<String> hashtags, List<String> keywords) {
        StringBuilder key = new StringBuilder();
        key.append("hashtags:");
        for (String tag : hashtags) {
            key.append(tag).append(",");
        }
        key.append("keywords:");
        for (String kw : keywords) {
            key.append(kw).append(",");
        }
        return key.toString();
    }

    /**
     * Builds a safe search query from hashtags and keywords with defensive logic.
     * This prevents searching for generic/short terms that would return irrelevant
     * results.
     * 
     * <p>
     * Priority order:
     * <ol>
     * <li>First valid hashtag (Mastodon search focuses better on single tags)</li>
     * <li>Top keyword if long enough (avoids stop-words and short generic
     * terms)</li>
     * <li>null if no valid query can be built (caller should abort search)</li>
     * </ol>
     * 
     * @param hashtags List of hashtags from the focus post
     * @param keywords List of extracted keywords from the focus post
     * @return A safe search query string, or null if no valid query can be built
     */
    private String buildSafeSearchQuery(List<String> hashtags, List<String> keywords) {
        // PRIORITY 1: Hashtags (work on all instances, most reliable)
        if (hashtags != null && !hashtags.isEmpty()) {
            String firstTag = hashtags.get(0);
            if (firstTag != null && !firstTag.isBlank()) {
                // Return with # prefix for hashtag search
                return firstTag.startsWith("#") ? firstTag : "#" + firstTag;
            }
        }

        // PRIORITY 2: Top keyword if it's valid (long enough and not a stop-word)
        if (keywords != null && !keywords.isEmpty()) {
            String topKeyword = keywords.get(0);
            // Use isValidSearchKeyword() to validate: checks length > 4 and stop-words
            if (topKeyword != null && isValidSearchKeyword(topKeyword)) {
                logWithTrace("buildSafeSearchQuery: Using keyword fallback '" + topKeyword + "'");
                return topKeyword;
            } else if (topKeyword != null) {
                logWithTrace("buildSafeSearchQuery: Rejecting invalid keyword '" + topKeyword +
                        "' (too short or stop-word)");
            }
        }

        // ABORT: Don't search for generic lixo
        logWithTrace("buildSafeSearchQuery: No valid query could be built, aborting search");
        return null;
    }

    /**
     * Validates a keyword for use in search.
     * Rejects common stop-words and overly generic terms.
     */
    private boolean isValidSearchKeyword(String keyword) {
        if (keyword == null || keyword.isBlank())
            return false;

        // Length check: must be longer than 4 characters
        if (keyword.length() <= 4)
            return false;

        // Common stop-words that might escape the text processor
        // (lowercase comparison)
        String lowerKeyword = keyword.toLowerCase();
        return !SEARCH_STOPWORDS.contains(lowerKeyword);
    }

    /**
     * Common stop-words that should not be used as search queries.
     * These are words that are too generic to produce meaningful results.
     */
    private static final Set<String> SEARCH_STOPWORDS = Set.of(
            "about", "after", "again", "being", "could", "every",
            "first", "found", "going", "great", "having", "just",
            "know", "like", "look", "make", "more", "much",
            "need", "only", "other", "over", "people", "really",
            "right", "same", "some", "such", "take", "than",
            "that", "their", "them", "then", "there", "these",
            "they", "thing", "think", "this", "those", "time",
            "very", "want", "well", "were", "what", "when",
            "where", "which", "while", "will", "with", "would",
            "your");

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

        // 1. Keyword Blocklist (Word Boundary Matching)
        // Use pre-compiled patterns to avoid recompilation in hot loop
        if (!keywordBlocklistPatterns.isEmpty()) {
            String content = contentStatus.content != null ? contentStatus.content.toLowerCase() : "";
            String spoiler = contentStatus.spoilerText != null ? contentStatus.spoilerText.toLowerCase() : "";

            for (Pattern pattern : keywordBlocklistPatterns) {
                if (pattern.matcher(content).find() || pattern.matcher(spoiler).find()) {
                    logger.logDietDecision(status, "FILTERED", "keyword_blocklist", "matched pattern");
                    return false;
                }
            }
        }
        passedChecks.put("keyword_blocklist", "pass");

        if (config.hardFilters == null) {
            logger.logDietPassed(status, passedChecks);
            return true;
        }

        // 2. Must Have Media
        if (config.hardFilters.mustHaveMedia) {
            if (contentStatus.mediaAttachments == null || contentStatus.mediaAttachments.isEmpty()) {
                logger.logDietDecision(status, "FILTERED", "must_have_media", "no media attachments");
                return false;
            }
        }
        passedChecks.put("must_have_media", config.hardFilters.mustHaveMedia);

        // 3. Alt Text Gate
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

        // 4. Sensitive Media
        if (config.hardFilters.noSensitiveMedia) {
            if (contentStatus.sensitive) {
                logger.logDietDecision(status, "FILTERED", "no_sensitive_media", "is sensitive");
                return false;
            }
        }
        passedChecks.put("no_sensitive_media", config.hardFilters.noSensitiveMedia);

        // 5. Min Content Length
        if (config.hardFilters.minContentLength > 0) {
            String text = contentStatus.getStrippedText();
            if (text == null || text.length() < config.hardFilters.minContentLength) {
                logger.logDietDecision(status, "FILTERED", "min_content_length",
                        "length " + (text == null ? 0 : text.length()) + " < " + config.hardFilters.minContentLength);
                return false;
            }
        }
        passedChecks.put("min_content_length", config.hardFilters.minContentLength);

        // 6. Positive Only Filter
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

    /**
     * Applies fallback strategy when diet filters remove all posts.
     * Progressively relaxes filters to recover posts:
     * 1. Remove keyword blocklist only
     * 2. Keep hard filters but remove blocklist
     *
     * @param inputPosts Original posts before filtering
     * @param config     Diet configuration
     * @param logger     Decision logger
     * @return Posts after applying relaxed filters, or empty list if no recovery
     *         possible
     */
    private List<Status> applyFallbackIfEmpty(List<Status> inputPosts, FeedRecipe.DietConfig config,
            FeedDecisionLogger logger) {
        if (inputPosts == null || inputPosts.isEmpty() || config == null) {
            return new ArrayList<>();
        }

        // Fallback 1: Remove keyword blocklist only, keep all hard filters
        if (config.keywordBlocklist != null && !config.keywordBlocklist.isEmpty()) {
            List<Status> fallback1 = new ArrayList<>();
            for (Status status : inputPosts) {
                // Create a temporary config without keyword blocklist
                if (passDietWithoutKeywordBlocklist(status, config, logger)) {
                    fallback1.add(status);
                }
            }

            if (!fallback1.isEmpty()) {
                Log.i(TAG, String.format("Diet fallback: Removed keyword blocklist, recovered %d/%d posts",
                        fallback1.size(), inputPosts.size()));
                return fallback1;
            }
        }

        // Fallback 2: Remove all filters (only keep network reach if enabled - that's
        // handled separately)
        // This is the last resort - return all posts
        Log.w(TAG, "Diet fallback: All filters removed, returning all " + inputPosts.size() + " posts");
        return new ArrayList<>(inputPosts);
    }

    /**
     * Checks if a status passes diet filters excluding keyword blocklist.
     * Used for fallback when blocklist is too restrictive.
     */
    private boolean passDietWithoutKeywordBlocklist(Status status, FeedRecipe.DietConfig config,
            FeedDecisionLogger logger) {
        Status contentStatus = status.reblog != null ? status.reblog : status;

        if (config == null)
            return true;

        Map<String, Object> passedChecks = new HashMap<>();

        // Skip keyword blocklist check (this is the fallback)

        if (config.hardFilters == null) {
            logger.logDietPassed(status, passedChecks);
            return true;
        }

        // Apply all hard filters (same as passDiet)
        // 2. Must Have Media
        if (config.hardFilters.mustHaveMedia) {
            if (contentStatus.mediaAttachments == null || contentStatus.mediaAttachments.isEmpty()) {
                return false;
            }
        }

        // 3. Alt Text Gate
        if (config.hardFilters.mustHaveAltText) {
            if (contentStatus.mediaAttachments != null && !contentStatus.mediaAttachments.isEmpty()) {
                for (org.joinmastodon.android.model.Attachment att : contentStatus.mediaAttachments) {
                    if (att.description == null || att.description.trim().isEmpty()) {
                        return false;
                    }
                }
            }
        }

        // 4. Sensitive Media
        if (config.hardFilters.noSensitiveMedia) {
            if (contentStatus.sensitive) {
                return false;
            }
        }

        // 5. Min Content Length
        if (config.hardFilters.minContentLength > 0) {
            String text = contentStatus.getStrippedText();
            if (text == null || text.length() < config.hardFilters.minContentLength) {
                return false;
            }
        }

        // 6. Positive Only Filter
        if (config.hardFilters.positiveOnly) {
            double sentiment = sentimentAnalyzer.analyzeSentiment(contentStatus);
            if (sentiment < 0.0) {
                return false;
            }
        }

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
            logDebug("Network reach cache not ready yet (still loading in background).");
            // Fallback: if not ready and strict mode (includeUnknown=false), we temporarily
            // include unknown
            // to avoid empty feed. The cache will continue loading in background for next
            // time.
            if (!config.includeUnknown) {
                logDebug("Fallback activated: including unknown posts while cache loads in background");
                fallbackActive = true;
            }
        } else if (!hasData) {
            logDebug("Network reach cache ready but has no data (possible error or empty following).");
            // Fallback: if cache is ready but empty (likely due to error) and strict mode,
            // we should also fallback to avoid empty feed.
            if (!config.includeUnknown) {
                logDebug("Fallback activated: including unknown posts temporarily due to empty cache/error");
                fallbackActive = true;
                logger.logFallback("network_reach_empty_cache");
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

        logger.logNetworkReachStats(cacheStatus.ready ? "READY" : "NOT_READY", cacheStatus.followingCount,
                fallbackActive);

        return result;
    }

    private KitchenResult applyKitchen(List<Status> input, FeedRecipe.KitchenConfig config, FeedDecisionLogger logger,
            TrendAnalyzer.ServerTrendContext serverContext) {
        if (config == null)
            return new KitchenResult(input, Collections.emptyMap());

        List<StatusWithScore> scored = new ArrayList<>();
        java.time.Instant now = java.time.Instant.now();

        // 0. Analyze trends if trending modifier is enabled
        Map<String, Double> trendScores = null;
        FeedRecipe.KitchenConfig.Modifier trendingMod = null;
        boolean hasTrendingModifier = config.modifiers != null &&
                config.modifiers.stream().anyMatch(m -> "trending".equals(m.type));

        if (hasTrendingModifier) {
            for (FeedRecipe.KitchenConfig.Modifier mod : config.modifiers) {
                if ("trending".equals(mod.type)) {
                    trendingMod = mod;
                    break;
                }
            }
            // #region agent log
            try (FileWriter fw = new FileWriter("/home/mauriciobc/Documentos/Code/moshidon/.cursor/debug.log", true)) {
                fw.write(
                        "{\"sessionId\":\"debug-session\",\"runId\":\"run1\",\"hypothesisId\":\"A\",\"location\":\"FeedEngineImpl.java:1381\",\"message\":\"Before analyzeHybridTrends call\",\"data\":{\"inputSize\":"
                                + (input != null ? input.size() : 0) + ",\"inputNull\":" + (input == null)
                                + ",\"serverContextNull\":" + (serverContext == null) + ",\"serverContextHasTags\":"
                                + (serverContext != null && serverContext.trendingHashtags != null
                                        ? serverContext.trendingHashtags.size()
                                        : 0)
                                + "},\"timestamp\":" + System.currentTimeMillis() + "}\n");
            } catch (IOException ignored) {
            }
            // #endregion
            // Hybrid Analysis with Server Context
            trendScores = trendAnalyzer.analyzeHybridTrends(input,
                    serverContext != null ? serverContext : TrendAnalyzer.ServerTrendContext.EMPTY);
            // #region agent log
            try (FileWriter fw = new FileWriter("/home/mauriciobc/Documentos/Code/moshidon/.cursor/debug.log", true)) {
                fw.write(
                        "{\"sessionId\":\"debug-session\",\"runId\":\"run1\",\"hypothesisId\":\"A\",\"location\":\"FeedEngineImpl.java:1391\",\"message\":\"After analyzeHybridTrends call\",\"data\":{\"trendScoresNull\":"
                                + (trendScores == null) + ",\"trendScoresEmpty\":"
                                + (trendScores != null && trendScores.isEmpty()) + ",\"trendScoresSize\":"
                                + (trendScores != null ? trendScores.size() : 0) + "},\"timestamp\":"
                                + System.currentTimeMillis() + "}\n");
            } catch (IOException ignored) {
            }
            // #endregion
        }

        final TrendAnalyzer.ServerTrendContext finalServerContext = serverContext != null ? serverContext
                : TrendAnalyzer.ServerTrendContext.EMPTY;

        // 1. Calculate Scores
        for (Status s : input) {
            double score = calculateScore(s, config, now, trendScores, finalServerContext, trendingMod, logger);
            scored.add(new StatusWithScore(s, score));
        }

        // Calculate P90 threshold before filtering for hot badge (always calculate,
        // even if heat filter is disabled)
        double p90Threshold = calculatePercentile(scored, 90);

        // 2. Apply Percentile Threshold (Heat Filter)
        if (config.modifiers != null) {
            for (FeedRecipe.KitchenConfig.Modifier mod : config.modifiers) {
                if ("heat".equals(mod.type) && mod.percentileThreshold != null) {
                    // Save original list for potential fallback
                    List<StatusWithScore> originalScored = new ArrayList<>(scored);

                    int originalPercentile = mod.percentileThreshold;

                    // CORREÇÃO: Validar e normalizar percentil para valores esperados (P50, P75,
                    // P90)
                    // Se vier valor inválido (como 17), mapear para o percentil válido mais próximo
                    if (originalPercentile != 50 && originalPercentile != 75 && originalPercentile != 90
                            && originalPercentile > 0) {
                        int rawPercentile = originalPercentile;
                        // Mapear para o percentil válido mais próximo
                        if (originalPercentile < 62) { // < 62.5 -> P50
                            originalPercentile = 50;
                        } else if (originalPercentile < 82) { // < 82.5 -> P75
                            originalPercentile = 75;
                        } else { // >= 82.5 -> P90
                            originalPercentile = 90;
                        }
                        Log.w(TAG, String.format("KITCHEN heat: Invalid percentile %d normalized to P%d",
                                rawPercentile, originalPercentile));
                    }

                    int beforeCount = scored.size();
                    double threshold = calculatePercentile(scored, originalPercentile);

                    // Use <= for threshold comparison to properly filter posts AT the threshold
                    // This ensures that with P50, approximately 50% of posts are filtered
                    // (those at or below the median score)
                    final double finalThreshold = threshold;

                    // Count how many would be filtered
                    long wouldFilter = scored.stream().filter(sws -> sws.score <= finalThreshold).count();

                    // Safety check: don't filter ALL posts (keep at least 1)
                    if (wouldFilter >= beforeCount && beforeCount > 0) {
                        // Would filter everything - fall back to strict < to keep posts at the
                        // threshold
                        Log.w(TAG, String.format(
                                "KITCHEN heat: P%d threshold=%.2f would filter ALL posts, falling back to < comparison",
                                originalPercentile, threshold));
                        scored.removeIf(sws -> sws.score < finalThreshold);
                    } else {
                        scored.removeIf(sws -> sws.score <= finalThreshold);
                    }

                    int afterCount = scored.size();
                    int filteredCount = beforeCount - afterCount;
                    double filterRate = beforeCount > 0 ? (filteredCount * 100.0 / beforeCount) : 0;

                    // CORREÇÃO: Fallback genérico para qualquer percentil que resulte em < 5 posts
                    // Cascata: P90 -> P75 -> P50 -> desabilitar filtro
                    if (afterCount < 5 && beforeCount >= 5) {
                        Log.i(TAG, String.format(
                                "KITCHEN heat: P%d returned only %d posts (< 5), initiating fallback cascade",
                                originalPercentile, afterCount));

                        // Determinar os percentis de fallback baseado no percentil atual
                        int[] fallbackPercentiles;
                        if (originalPercentile == 90) {
                            fallbackPercentiles = new int[] { 75, 50, -1 }; // -1 = desabilitar (retornar todos)
                        } else if (originalPercentile == 75) {
                            fallbackPercentiles = new int[] { 50, -1 };
                        } else {
                            fallbackPercentiles = new int[] { -1 }; // P50 já é o mínimo, apenas desabilitar
                        }

                        int finalPercentileUsed = originalPercentile;
                        int finalAfterCount = afterCount;

                        for (int fallbackPercentile : fallbackPercentiles) {
                            if (fallbackPercentile == -1) {
                                // Último recurso: retornar todos os posts (cronológico)
                                Log.w(TAG, String.format(
                                        "KITCHEN heat: All fallbacks exhausted, disabling heat filter (returning all %d posts)",
                                        beforeCount));
                                scored.clear();
                                scored.addAll(originalScored);
                                finalAfterCount = beforeCount;

                                if (logger != null) {
                                    logger.logFallback(String.format(
                                            "heat_disabled: Fell back from P%d to no filter (%d -> %d posts)",
                                            originalPercentile, afterCount, beforeCount));
                                    logger.logHeatFilter(0, 0.0, beforeCount, beforeCount);
                                }
                                break;
                            }

                            // Restore original list
                            scored.clear();
                            scored.addAll(originalScored);

                            // Re-apply with fallback percentile
                            threshold = calculatePercentile(scored, fallbackPercentile);
                            final double fallbackThreshold = threshold;

                            // Apply filter
                            wouldFilter = scored.stream().filter(sws -> sws.score <= fallbackThreshold).count();
                            if (wouldFilter >= scored.size() && scored.size() > 0) {
                                scored.removeIf(sws -> sws.score < fallbackThreshold);
                            } else {
                                scored.removeIf(sws -> sws.score <= fallbackThreshold);
                            }

                            int fallbackAfterCount = scored.size();
                            if (fallbackAfterCount >= 5) {
                                // Success: temos pelo menos 5 posts
                                Log.i(TAG, String.format(
                                        "KITCHEN heat: Fallback P%d threshold=%.2f, before=%d, after=%d",
                                        fallbackPercentile, threshold, beforeCount, fallbackAfterCount));

                                if (logger != null) {
                                    logger.logFallback(String.format(
                                            "heat_fallback: Fell back from P%d to P%d (%d -> %d posts)",
                                            originalPercentile, fallbackPercentile, afterCount, fallbackAfterCount));
                                    logger.logHeatFilter(fallbackPercentile, threshold, beforeCount,
                                            fallbackAfterCount);
                                }
                                finalPercentileUsed = fallbackPercentile;
                                finalAfterCount = fallbackAfterCount;
                                break;
                            }
                            // Ainda < 5, continuar para próximo fallback
                            Log.v(TAG, String.format(
                                    "KITCHEN heat: Fallback P%d still insufficient (%d posts), trying next",
                                    fallbackPercentile, fallbackAfterCount));
                        }
                    } else {
                        // Comportamento normal: logar resultado
                        Log.i(TAG, String.format(
                                "KITCHEN heat: P%d threshold=%.2f, before=%d, after=%d, filtered=%d (%.1f%%)",
                                originalPercentile, threshold, beforeCount, afterCount, filteredCount, filterRate));

                        if (logger != null) {
                            logger.logHeatFilter(originalPercentile, threshold, beforeCount, afterCount);
                        }
                    }
                }
            }
        }

        // Unwrap scored for clustering steps
        List<Status> currentList = new ArrayList<>();
        for (StatusWithScore sws : scored) {
            currentList.add(sws.status);
        }

        // Build score map for clustering limitation
        Map<String, Double> scoreMapForClustering = new HashMap<>();
        for (StatusWithScore sws : scored) {
            Status content = sws.status.reblog != null ? sws.status.reblog : sws.status;
            if (content.id != null) {
                scoreMapForClustering.put(content.id, sws.score);
            }
        }

        // NEW: Apply Clustering and Diversity
        if (config.modifiers != null) {
            for (FeedRecipe.KitchenConfig.Modifier mod : config.modifiers) {
                if ("similarity_cluster".equals(mod.type)) {
                    currentList = applySimilarityClustering(currentList, mod, scoreMapForClustering);
                } else if ("diversity".equals(mod.type)) {
                    currentList = applyDiversity(currentList, mod, logger);
                }
            }
        }

        // 3. Sort - Check for active focus keywords first (More Like This)
        // Always build scoreMap for cross-page scoring, regardless of sort mode
        // Also mark posts as hot (score > P90 threshold)
        Map<String, Double> scoreMap = new HashMap<>();
        Set<String> hotPostIds = new HashSet<>(); // Posts with score > P90

        // Mark posts as hot based on P90 threshold (calculated before filtering)
        final double finalP90Threshold = p90Threshold; // Capture for lambda
        for (StatusWithScore sws : scored) {
            Status content = sws.status.reblog != null ? sws.status.reblog : sws.status;
            if (content.id != null) {
                scoreMap.put(content.id, sws.score);
                // Mark as hot if score > P90 threshold
                if (finalP90Threshold > 0 && sws.score > finalP90Threshold) {
                    hotPostIds.add(content.id);
                }
            }
        }

        final List<Status> finalList;
        if (config.activeFocusKeywords != null && !config.activeFocusKeywords.isEmpty()) {
            // User has an active "More Like This" focus - apply relevance-based sorting
            logWithTrace("Active focus keywords detected: " + config.activeFocusKeywords);
            // Pass weights and fuzzy toggle from recipe config
            finalList = applyRelevanceSort(currentList, config.activeFocusKeywords,
                    config.activeFocusWeights, config.enableFuzzyMatching, logger);
        } else if ("chronological".equals(config.baseSort)) {
            finalList = currentList;
            Collections.sort(finalList, createChronologicalComparator());
        } else {
            finalList = currentList;

            // Use cached scores when available, otherwise recalculate
            final Map<String, Double> finalTrendScores = trendScores;
            final FeedRecipe.KitchenConfig.Modifier finalTrendingMod = trendingMod;

            Collections.sort(finalList, createScoreComparator(scoreMap, status -> calculateScore(status, config, now,
                    finalTrendScores, finalServerContext, finalTrendingMod, null)));
        }

        return new KitchenResult(finalList, scoreMap, hotPostIds);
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

    public static Comparator<Status> createScoreComparator(Map<String, Double> scoreMap,
            Function<Status, Double> fallback) {
        return (a, b) -> {
            Status contentA = a.reblog != null ? a.reblog : a;
            Status contentB = b.reblog != null ? b.reblog : b;
            Double scoreA = (contentA.id != null) ? scoreMap.get(contentA.id) : null;
            Double scoreB = (contentB.id != null) ? scoreMap.get(contentB.id) : null;

            if (scoreA == null)
                scoreA = fallback != null ? fallback.apply(a) : 0.0;
            if (scoreB == null)
                scoreB = fallback != null ? fallback.apply(b) : 0.0;

            return Double.compare(scoreB, scoreA);
        };
    }

    public static Map<String, Double> calculateVelocityScores(List<Status> posts, TrendAnalyzer analyzer,
            TrendAnalyzer.ServerTrendContext context) {
        Map<String, Double> scores = new HashMap<>();
        for (Status s : posts) {
            Status content = s.reblog != null ? s.reblog : s;
            if (content.id != null) {
                scores.put(content.id, analyzer.calculatePostHotness(s, context));
            }
        }
        return scores;
    }

    private List<Status> applySimilarityClustering(List<Status> posts, FeedRecipe.KitchenConfig.Modifier mod,
            Map<String, Double> scoreMap) {
        // Optimization: Don't cluster if too few posts (need critical mass)
        if (posts.size() < 10)
            return posts;

        // Performance optimization: Limit posts to top 50 by score to avoid O(N²)
        // explosion
        // For 100 posts, similarity matrix would be 10,000 calculations. Limiting to 50
        // reduces to 2,500.
        final int MAX_POSTS_FOR_CLUSTERING = 50;
        List<Status> postsToCluster = posts;
        if (posts.size() > MAX_POSTS_FOR_CLUSTERING) {
            // Sort by score (highest first) and take top N
            postsToCluster = posts.stream()
                    .sorted((s1, s2) -> {
                        Status c1 = s1.reblog != null ? s1.reblog : s1;
                        Status c2 = s2.reblog != null ? s2.reblog : s2;
                        Double score1 = scoreMap.getOrDefault(c1.id, 0.0);
                        Double score2 = scoreMap.getOrDefault(c2.id, 0.0);
                        return Double.compare(score2, score1); // Descending order
                    })
                    .limit(MAX_POSTS_FOR_CLUSTERING)
                    .collect(java.util.stream.Collectors.toList());
            Log.i(TAG, String.format(
                    "Clustering: Limited from %d to top %d posts by score to improve performance",
                    posts.size(), postsToCluster.size()));
        }

        logWithTrace("Starting Similarity Clustering on " + postsToCluster.size() + " posts");

        PostSimilarityCalculator simCalc = new PostSimilarityCalculator();
        simCalc.prepare(postsToCluster);

        KMeansClustering clustering = new KMeansClustering();
        // Optimization: Limit max clusters to 5 to avoid O(N*K) explosion
        int k = Math.min(5, Math.max(1, postsToCluster.size() / 10));

        List<PostCluster> clusters = clustering.cluster(postsToCluster, k, simCalc);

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

        List<Status> clusteredResult = selector.selectDiversePosts(clusters, maxPerCluster, strategy,
                engagementComparator);

        // Fix for dropped posts: Ensure all original posts are retained.
        // Even if we didn't limit to top 50, clustering only returns a subset of posts.
        // We must append any posts that weren't selected into clusteredResult.

        // Use a mutable list for the final result
        List<Status> finalResult = new ArrayList<>(clusteredResult);

        // Build a set of IDs currently in the result for fast lookup
        Set<String> includedIds = new HashSet<>();
        for (Status s : finalResult) {
            Status content = s.reblog != null ? s.reblog : s;
            if (content.id != null) {
                includedIds.add(content.id);
            }
        }

        // Collect non-included posts and sort by score (descending) before appending
        // This ensures higher-scoring leftovers appear first after the clustered
        // results
        List<Status> nonIncludedPosts = new ArrayList<>();
        for (Status s : posts) {
            Status content = s.reblog != null ? s.reblog : s;
            if (content.id != null && !includedIds.contains(content.id)) {
                nonIncludedPosts.add(s);
            }
        }

        // Sort non-included posts by score (descending) using the same scoreMap
        nonIncludedPosts.sort((s1, s2) -> {
            Status c1 = s1.reblog != null ? s1.reblog : s1;
            Status c2 = s2.reblog != null ? s2.reblog : s2;
            Double score1 = scoreMap.getOrDefault(c1.id, 0.0);
            Double score2 = scoreMap.getOrDefault(c2.id, 0.0);
            return Double.compare(score2, score1); // Descending order
        });

        finalResult.addAll(nonIncludedPosts);

        if (posts.size() > MAX_POSTS_FOR_CLUSTERING) {
            Log.i(TAG, String.format(
                    "Clustering: Limited subset of %d posts for performance, but retained all %d original posts",
                    MAX_POSTS_FOR_CLUSTERING, finalResult.size()));
        }

        return finalResult;
    }

    private List<Status> applyDiversity(List<Status> posts, FeedRecipe.KitchenConfig.Modifier mod,
            FeedDecisionLogger logger) {
        if (posts.isEmpty())
            return posts;

        List<Status> result = new ArrayList<>();
        Map<String, Integer> authorCounts = new HashMap<>();
        Map<String, Integer> instanceCounts = new HashMap<>();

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
                // Track instance counts for logging
                if (s.account != null && s.account.url != null) {
                    String host = java.net.URI.create(s.account.url).getHost();
                    if (host != null) {
                        instanceCounts.put(host, instanceCounts.getOrDefault(host, 0) + 1);
                    }
                }
            }

            if (allow) {
                result.add(s);
            }
        }

        if (logger != null) {
            logger.logDiversityStats(authorCounts, instanceCounts);
        }

        return result;
    }

    /**
     * Applies relevance-based sorting using saved focus keywords.
     * 
     * This is the core of the "More Like This" persistence feature:
     * 1. If the user has saved focus keywords (from clicking "More Like This"),
     * we recreate a pseudo-vector from those keywords
     * 2. We calculate TF-IDF vectors for all posts in the feed
     * 3. We sort posts by cosine similarity to the reference vector
     * 
     * This allows the "More Like This" focus to survive app restarts because
     * we save keywords (human-readable intent) instead of raw vectors (math).
     * 
     * @param posts         The list of posts to sort
     * @param focusKeywords The saved keywords representing user's focus (e.g.,
     *                      ["linux", "code"])
     * @param logger        Optional logger for decision tracking
     * @return Posts sorted by relevance to the focus keywords
     */
    private List<Status> applyRelevanceSort(List<Status> posts, List<String> focusKeywords, FeedDecisionLogger logger) {
        return applyRelevanceSort(posts, focusKeywords, null, true, logger);
    }

    /**
     * Applies relevance-based sorting using saved focus keywords with optional
     * weights.
     * 
     * @param posts         The list of posts to sort
     * @param focusKeywords The saved keywords representing user's focus
     * @param focusWeights  Optional weights for keywords (parallel array). If null,
     *                      uses equal weights.
     * @param enableFuzzy   Whether to enable fuzzy matching (synonyms + trigrams)
     * @param logger        Optional logger for decision tracking
     * @return Posts sorted by relevance to the focus keywords
     */
    private List<Status> applyRelevanceSort(List<Status> posts, List<String> focusKeywords,
            List<Double> focusWeights, boolean enableFuzzy, FeedDecisionLogger logger) {
        if (posts == null || posts.isEmpty() || focusKeywords == null || focusKeywords.isEmpty()) {
            return posts;
        }

        logWithTrace("Applying Relevance Sort with keywords: " + focusKeywords +
                (focusWeights != null ? " weights: " + focusWeights : " (equal weights)"));

        // 1. Build TF-IDF index from current feed (with caching)
        TFIDFCalculator tfidfCalculator = new TFIDFCalculator(synonymDatabase);
        tfidfCalculator.setFuzzyMatchingEnabled(enableFuzzy);

        String corpusHash = getCorpusHash(posts);
        Set<String> currentIds = extractPostIds(posts);
        IdfCacheEntry cachedEntry = idfCache.get(corpusHash);

        // Check if cache is valid (same corpus)
        if (cachedEntry != null && cachedEntry.postIds.equals(currentIds)) {
            // Cache hit: use cached IDF map
            tfidfCalculator.setIdfMap(cachedEntry.idfMap);
            logWithTrace("Using cached IDF index for corpus hash: " + corpusHash);
        } else {
            // Cache miss: rebuild and cache
            tfidfCalculator.buildIDFIndex(posts);
            updateIdfCache(corpusHash, tfidfCalculator.getIdfMap(), currentIds);
        }

        // 2. Recreate reference vector from saved keywords (with weights if available)
        TFIDFCalculator.SparseVector referenceVector = FeedChefUtils.createReferenceVectorFromKeywords(focusKeywords,
                focusWeights);

        // 3. Calculate vectors for all posts
        Map<String, TFIDFCalculator.SparseVector> feedVectors = new HashMap<>();
        for (Status s : posts) {
            if (s.id != null) {
                feedVectors.put(s.id, tfidfCalculator.calculateTFIDFVector(s));
            }
        }

        // 4. Create relevance comparator and sort
        RelevanceComparator comparator = new RelevanceComparator(referenceVector, feedVectors, tfidfCalculator);

        // Apply similarity filter (User request: 0.15 threshold with 0.10 floor +
        // dynamic check)
        final double HARD_FLOOR = 0.10;
        final double TARGET_THRESHOLD = 0.15;

        List<Status> filtered = new ArrayList<>();
        int droppedCount = 0;

        for (Status s : posts) {
            if (s.id == null)
                continue;

            double similarity = comparator.getScore(s.id);
            boolean keep = false;

            if (similarity >= TARGET_THRESHOLD) {
                keep = true;
            } else if (similarity > HARD_FLOOR) {
                // Dynamic Inclusion: Check for at least one strong shared keyword
                TFIDFCalculator.SparseVector candidateVector = feedVectors.get(s.id);
                if (candidateVector != null && hasSignificantSharedTerm(referenceVector, candidateVector)) {
                    keep = true;
                }
            }

            if (keep) {
                filtered.add(s);
            } else {
                droppedCount++;
            }
        }

        logWithTrace(String.format("Relevance Filter: kept %d, dropped %d (threshold=%.2f, floor=%.2f)",
                filtered.size(), droppedCount, TARGET_THRESHOLD, HARD_FLOOR));

        Collections.sort(filtered, comparator);

        // 5. Log top relevance results for debugging
        for (int i = 0; i < Math.min(5, filtered.size()); i++) {
            Status s = filtered.get(i);
            double score = comparator.getScore(s.id);
            logDebug(String.format("RELEVANCE_SORT rank=%d, similarity=%.3f, focus=%s, id=%s",
                    i + 1, score, focusKeywords, s.id));
        }

        return filtered;
    }

    // Helper for Dynamic Inclusion - checks for strong shared keywords (ignoring
    // fuzzy matches)
    private boolean hasSignificantSharedTerm(TFIDFCalculator.SparseVector v1, TFIDFCalculator.SparseVector v2) {
        for (String term : v1.vector.keySet()) {
            // Ignore weak terms (synonyms/trigrams/low-weight keywords) for this check
            // 0.8 filter assumes standard TF-IDF weighting where primary terms are > 1.0
            Double weight = v1.vector.get(term);
            if (weight == null || weight < 0.8)
                continue;

            if (v2.vector.containsKey(term)) {
                return true; // Found a strong shared keyword
            }
        }
        return false;
    }

    /**
     * PUBLIC API: Extracts top keywords from a status for "More Like This" feature.
     * 
     * Call this when user clicks "More Like This" on a post:
     * 1. Build TF-IDF index from current feed (for accurate IDF)
     * 2. Calculate vector for the target post
     * 3. Extract top N keywords
     * 4. Return keywords to be saved in the recipe
     * 
     * WARNING: Heavy calculation. Do not call on Main Thread.
     * 
     * @param targetStatus The status the user wants "more like"
     * @param currentFeed  The current feed (needed for IDF calculation)
     * @param keywordCount Number of keywords to extract (recommended: 5-10)
     * @return List of top keywords representing the post's content
     */
    @WorkerThread
    public List<String> extractFocusKeywords(Status targetStatus, List<Status> currentFeed, int keywordCount) {
        if (targetStatus == null || currentFeed == null || currentFeed.isEmpty()) {
            return Collections.emptyList();
        }

        TFIDFCalculator tfidfCalculator = new TFIDFCalculator(synonymDatabase);
        tfidfCalculator.buildIDFIndex(currentFeed);

        TFIDFCalculator.SparseVector vector = tfidfCalculator.calculateTFIDFVector(targetStatus);
        return FeedChefUtils.extractTopKeywords(vector, keywordCount);
    }

    /**
     * PUBLIC API: Extracts top keywords WITH weights from a status for "More Like
     * This" feature.
     * 
     * This version preserves the TF-IDF importance scores, enabling better
     * reconstruction
     * of the reference vector when the user returns to the feed.
     * 
     * WARNING: Heavy calculation. Do not call on Main Thread.
     * 
     * @param targetStatus The status the user wants "more like"
     * @param currentFeed  The current feed (needed for IDF calculation)
     * @param keywordCount Number of keywords to extract (recommended: 5-10)
     * @return KeywordsWithWeights containing parallel lists of keywords and their
     *         weights
     */
    @WorkerThread
    public FeedChefUtils.KeywordsWithWeights extractFocusKeywordsWithWeights(
            Status targetStatus, List<Status> currentFeed, int keywordCount) {
        if (targetStatus == null || currentFeed == null || currentFeed.isEmpty()) {
            return new FeedChefUtils.KeywordsWithWeights(Collections.emptyList(), Collections.emptyList());
        }

        TFIDFCalculator tfidfCalculator = new TFIDFCalculator(synonymDatabase);
        tfidfCalculator.buildIDFIndex(currentFeed);

        TFIDFCalculator.SparseVector vector = tfidfCalculator.calculateTFIDFVector(targetStatus);
        return FeedChefUtils.extractTopKeywordsWithWeights(vector, keywordCount);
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
            Map<String, Double> trendScores, TrendAnalyzer.ServerTrendContext serverContext,
            FeedRecipe.KitchenConfig.Modifier trendingMod,
            FeedDecisionLogger logger) {
        Status content = status.reblog != null ? status.reblog : status;

        // CORREÇÃO: Implementar Piso Baseado em Tempo (Time-Based Floor)
        // Calcula idade do post em horas (mínimo 0.1 para evitar divisão por zero)
        double ageHours = 0.1; // Default para posts sem data
        if (content.createdAt != null) {
            long ageMinutes = java.time.temporal.ChronoUnit.MINUTES.between(content.createdAt, now);
            ageHours = Math.max(0.1, ageMinutes / 60.0);
        }

        // Time bonus: decai rapidamente (1.0 para post de 1h, 10.0 para post de 6min,
        // 0.1 para post de 10h)
        double timeBonus = 1.0 / ageHours;

        // Interaction score: fórmula padrão
        double interactionScore = (content.favouritesCount * 1.0) +
                (content.reblogsCount * 2.5) +
                (content.repliesCount * 1.5);

        // Final base score: combina ambos (adição, não multiplicação)
        // Isso resolve o problema do "Cold Start" - posts novos sem engajamento não têm
        // score zero
        double score = interactionScore + timeBonus;

        Log.v(TAG,
                String.format(
                        "KITCHEN base_score: id=%s ageHours=%.2f timeBonus=%.2f interactionScore=%.2f baseScore=%.2f",
                        status.id, ageHours, timeBonus, interactionScore, score));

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
                    if (serverContext != null && content.id != null
                            && serverContext.trendingStatusIds.contains(content.id)) {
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
                        // CORREÇÃO: Curva de Saturação Suave (Soft Saturation) usando Hill Equation
                        // Em vez de hard cap, usamos uma função racional que:
                        // 1. Cresce rápido no início (primeiros likes valem muito)
                        // 2. Desacelera suavemente (diminishing returns)
                        // 3. Nunca ultrapassa o limite (assíntota em 3.0x)
                        // 4. Preserva hierarquia (score 1000 > score 500, mesmo próximo do teto)

                        // Configurações da curva:
                        // MAX_ADDED_BOOST = 2.0 → boost máximo será 1.0 + 2.0 = 3.0x
                        // K_SENSITIVITY = 20.0 → score necessário para atingir 2.0x (metade do caminho)
                        // Baseado nos logs onde média era ~23, K=20 é um bom ponto de inflexão
                        final double MAX_ADDED_BOOST = 2.0;
                        final double K_SENSITIVITY = 20.0;

                        // Fórmula: boost = 1.0 + (MAX_ADDED_BOOST * (rawScore / (rawScore + K)))
                        // Comportamento: 0→1.0x, 20→2.0x, 50→2.42x, 100→2.66x, 1000→2.96x
                        double boost = 1.0 + (MAX_ADDED_BOOST * (postTrendScore / (postTrendScore + K_SENSITIVITY)));

                        score *= boost;

                        breakdown.trendBoost = boost;
                        Log.v(TAG, String.format(
                                "KITCHEN trending: id=%s trend_score=%.2f, threshold=%.2f, boost=%.2fx (soft saturation)",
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

    /**
     * Gets cached trending data without blocking or initiating new fetches.
     * This method is decoupled from timeline processing - it only reads from cache.
     * Background refresh maintains the cache, ensuring fresh data is always
     * available.
     * 
     * @param config Kitchen config to check if trending is needed
     * @return Cached trending data, or EMPTY if not needed/not available
     */
    protected TrendAnalyzer.ServerTrendContext getCachedTrends(FeedRecipe.KitchenConfig config) {
        // Only use trends if trending modifier is present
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
            return TrendAnalyzer.ServerTrendContext.EMPTY;
        }

        // Return cached data if available (even if slightly expired)
        // Background refresh keeps it fresh, so we can use it even if a bit old
        if (cachedServerTrends != null) {
            long now = System.currentTimeMillis();
            long cacheAge = now - cachedServerTrendsTimestamp;

            // Use cache if it's less than cache duration old
            if (cacheAge < TREND_CACHE_DURATION_MS) {
                Log.d(TAG, "Using cached server trends (age: " + (cacheAge / 1000) + "s)");
                return cachedServerTrends;
            } else {
                // Cache expired, but still better than nothing - use it anyway
                // Background refresh will update it soon
                Log.d(TAG,
                        "Using expired cached server trends (age: " + (cacheAge / 1000) + "s, will be refreshed soon)");
                return cachedServerTrends;
            }
        }

        // No cache available - return empty (background refresh will populate it)
        Log.d(TAG, "No cached trending data available, using empty (background refresh will populate)");
        return TrendAnalyzer.ServerTrendContext.EMPTY;
    }

    @Deprecated
    protected Future<TrendAnalyzer.ServerTrendContext> startServerTrendFetch(FeedRecipe.KitchenConfig config) {
        // #region agent log
        try (FileWriter fw = new FileWriter("/home/mauriciobc/Documentos/Code/moshidon/.cursor/debug.log", true)) {
            fw.write(
                    "{\"sessionId\":\"debug-session\",\"runId\":\"run1\",\"hypothesisId\":\"A\",\"location\":\"FeedEngineImpl.java:2073\",\"message\":\"startServerTrendFetch entry\",\"data\":{\"configNotNull\":\""
                            + (config != null) + "\",\"thread\":\"" + Thread.currentThread().getName()
                            + "\"},\"timestamp\":" + System.currentTimeMillis() + "}\n");
        } catch (IOException ignored) {
        }
        // #endregion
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
            // #region agent log
            try (FileWriter fw = new FileWriter("/home/mauriciobc/Documentos/Code/moshidon/.cursor/debug.log", true)) {
                fw.write(
                        "{\"sessionId\":\"debug-session\",\"runId\":\"run1\",\"hypothesisId\":\"E\",\"location\":\"FeedEngineImpl.java:2086\",\"message\":\"startServerTrendFetch returning null\",\"data\":{\"needsTrends\":false},\"timestamp\":"
                                + System.currentTimeMillis() + "}\n");
            } catch (IOException ignored) {
            }
            // #endregion
            return null;
        }

        // Check if cache is still valid to prevent rate limiting
        // Don't use cache if it contains empty data (indicates previous fetch failed)
        long now = System.currentTimeMillis();
        if (cachedServerTrends != null && (now - cachedServerTrendsTimestamp) < TREND_CACHE_DURATION_MS) {
            boolean isEmptyCache = cachedServerTrends.trendingHashtags.isEmpty()
                    && cachedServerTrends.trendingStatusIds.isEmpty();
            if (isEmptyCache) {
                // Previous fetch failed, force a new fetch instead of using empty cache
                Log.d(TAG, "Cache contains empty data, forcing new fetch");
                // Clear the empty cache so we retry
                cachedServerTrends = null;
                cachedServerTrendsTimestamp = 0;
            } else {
                Log.d(TAG, "Using cached server trends (age: " + (now - cachedServerTrendsTimestamp) / 1000 + "s)");
                final TrendAnalyzer.ServerTrendContext cached = cachedServerTrends;
                // Use scheduledExecutor for cached future too, for consistency
                Future<TrendAnalyzer.ServerTrendContext> future = scheduledExecutor.submit(() -> cached);
                // #region agent log
                try (FileWriter fw = new FileWriter("/home/mauriciobc/Documentos/Code/moshidon/.cursor/debug.log",
                        true)) {
                    fw.write(
                            "{\"sessionId\":\"debug-session\",\"runId\":\"run1\",\"hypothesisId\":\"A\",\"location\":\"FeedEngineImpl.java:2094\",\"message\":\"startServerTrendFetch returning cached Future\",\"data\":{\"usingCache\":true},\"timestamp\":"
                                    + System.currentTimeMillis() + "}\n");
                } catch (IOException ignored) {
                }
                // #endregion
                return future;
            }
        }

        // Execute fetchServerTrends in a separate thread to avoid deadlock
        // Since processFeed runs on the single-threaded executor and calls
        // trendFuture.get(),
        // we can't submit fetchServerTrends to the same executor (would cause
        // deadlock).
        // fetchServerTrends makes async API calls, so it doesn't need to run on the
        // executor.
        Future<TrendAnalyzer.ServerTrendContext> future = scheduledExecutor.submit(this::fetchServerTrends);
        // #region agent log
        try (FileWriter fw = new FileWriter("/home/mauriciobc/Documentos/Code/moshidon/.cursor/debug.log", true)) {
            fw.write(
                    "{\"sessionId\":\"debug-session\",\"runId\":\"run1\",\"hypothesisId\":\"A\",\"location\":\"FeedEngineImpl.java:2097\",\"message\":\"startServerTrendFetch submitting fetchServerTrends\",\"data\":{\"usingCache\":false,\"thread\":\""
                            + Thread.currentThread().getName() + "\"},\"timestamp\":" + System.currentTimeMillis()
                            + "}\n");
        } catch (IOException ignored) {
        }
        // #endregion
        return future;
    }

    private TrendAnalyzer.ServerTrendContext fetchServerTrends() {
        // #region agent log
        try (FileWriter fw = new FileWriter("/home/mauriciobc/Documentos/Code/moshidon/.cursor/debug.log", true)) {
            fw.write(
                    "{\"sessionId\":\"debug-session\",\"runId\":\"run1\",\"hypothesisId\":\"A\",\"location\":\"FeedEngineImpl.java:2100\",\"message\":\"fetchServerTrends entry\",\"data\":{\"thread\":\""
                            + Thread.currentThread().getName() + "\"},\"timestamp\":" + System.currentTimeMillis()
                            + "}\n");
        } catch (IOException ignored) {
        }
        // #endregion
        Set<String> trendingTags = Collections.synchronizedSet(new HashSet<>());
        Set<String> trendingStatusIds = Collections.synchronizedSet(new HashSet<>());

        CountDownLatch latch = new CountDownLatch(2);
        // #region agent log
        try (FileWriter fw = new FileWriter("/home/mauriciobc/Documentos/Code/moshidon/.cursor/debug.log", true)) {
            fw.write(
                    "{\"sessionId\":\"debug-session\",\"runId\":\"run1\",\"hypothesisId\":\"B\",\"location\":\"FeedEngineImpl.java:2104\",\"message\":\"fetchServerTrends latch created\",\"data\":{\"latchCount\":2},\"timestamp\":"
                            + System.currentTimeMillis() + "}\n");
        } catch (IOException ignored) {
        }
        // #endregion

        // Fetch Tags
        new GetTrendingHashtags(20).setCallback(new Callback<>() {
            @Override
            public void onSuccess(List<Hashtag> result) {
                // #region agent log
                try (FileWriter fw = new FileWriter("/home/mauriciobc/Documentos/Code/moshidon/.cursor/debug.log",
                        true)) {
                    fw.write(
                            "{\"sessionId\":\"debug-session\",\"runId\":\"run1\",\"hypothesisId\":\"B\",\"location\":\"FeedEngineImpl.java:2109\",\"message\":\"GetTrendingHashtags onSuccess\",\"data\":{\"resultSize\":"
                                    + (result != null ? result.size() : 0) + "},\"timestamp\":"
                                    + System.currentTimeMillis() + "}\n");
                } catch (IOException ignored) {
                }
                // #endregion
                if (result != null) {
                    for (Hashtag h : result) {
                        if (h.name != null)
                            trendingTags.add(h.name.toLowerCase());
                    }
                }
                latch.countDown();
                // #region agent log
                try (FileWriter fw = new FileWriter("/home/mauriciobc/Documentos/Code/moshidon/.cursor/debug.log",
                        true)) {
                    fw.write(
                            "{\"sessionId\":\"debug-session\",\"runId\":\"run1\",\"hypothesisId\":\"B\",\"location\":\"FeedEngineImpl.java:2116\",\"message\":\"GetTrendingHashtags latch countDown\",\"data\":{\"remainingCount\":"
                                    + latch.getCount() + "},\"timestamp\":" + System.currentTimeMillis() + "}\n");
                } catch (IOException ignored) {
                }
                // #endregion
            }

            @Override
            public void onError(ErrorResponse error) {
                Log.w(TAG, "Error fetching trending tags: " + error);
                // #region agent log
                try (FileWriter fw = new FileWriter("/home/mauriciobc/Documentos/Code/moshidon/.cursor/debug.log",
                        true)) {
                    fw.write(
                            "{\"sessionId\":\"debug-session\",\"runId\":\"run1\",\"hypothesisId\":\"B\",\"location\":\"FeedEngineImpl.java:2120\",\"message\":\"GetTrendingHashtags onError\",\"data\":{\"error\":\""
                                    + (error != null ? error.toString().replace("\"", "'") : "null")
                                    + "\"},\"timestamp\":" + System.currentTimeMillis() + "}\n");
                } catch (IOException ignored) {
                }
                // #endregion
                latch.countDown();
            }
        }).exec(accountID);
        // #region agent log
        try (FileWriter fw = new FileWriter("/home/mauriciobc/Documentos/Code/moshidon/.cursor/debug.log", true)) {
            fw.write(
                    "{\"sessionId\":\"debug-session\",\"runId\":\"run1\",\"hypothesisId\":\"B\",\"location\":\"FeedEngineImpl.java:2124\",\"message\":\"GetTrendingHashtags exec called\",\"data\":{},\"timestamp\":"
                            + System.currentTimeMillis() + "}\n");
        } catch (IOException ignored) {
        }
        // #endregion

        // Fetch Statuses
        new GetTrendingStatuses(0, 20).setCallback(new Callback<>() {
            @Override
            public void onSuccess(List<Status> result) {
                // #region agent log
                try (FileWriter fw = new FileWriter("/home/mauriciobc/Documentos/Code/moshidon/.cursor/debug.log",
                        true)) {
                    fw.write(
                            "{\"sessionId\":\"debug-session\",\"runId\":\"run1\",\"hypothesisId\":\"B\",\"location\":\"FeedEngineImpl.java:2129\",\"message\":\"GetTrendingStatuses onSuccess\",\"data\":{\"resultSize\":"
                                    + (result != null ? result.size() : 0) + "},\"timestamp\":"
                                    + System.currentTimeMillis() + "}\n");
                } catch (IOException ignored) {
                }
                // #endregion
                if (result != null) {
                    for (Status s : result) {
                        if (s.id != null)
                            trendingStatusIds.add(s.id);
                    }
                }
                latch.countDown();
                // #region agent log
                try (FileWriter fw = new FileWriter("/home/mauriciobc/Documentos/Code/moshidon/.cursor/debug.log",
                        true)) {
                    fw.write(
                            "{\"sessionId\":\"debug-session\",\"runId\":\"run1\",\"hypothesisId\":\"B\",\"location\":\"FeedEngineImpl.java:2136\",\"message\":\"GetTrendingStatuses latch countDown\",\"data\":{\"remainingCount\":"
                                    + latch.getCount() + "},\"timestamp\":" + System.currentTimeMillis() + "}\n");
                } catch (IOException ignored) {
                }
                // #endregion
            }

            @Override
            public void onError(ErrorResponse error) {
                Log.w(TAG, "Error fetching trending statuses: " + error);
                // #region agent log
                try (FileWriter fw = new FileWriter("/home/mauriciobc/Documentos/Code/moshidon/.cursor/debug.log",
                        true)) {
                    fw.write(
                            "{\"sessionId\":\"debug-session\",\"runId\":\"run1\",\"hypothesisId\":\"B\",\"location\":\"FeedEngineImpl.java:2140\",\"message\":\"GetTrendingStatuses onError\",\"data\":{\"error\":\""
                                    + (error != null ? error.toString().replace("\"", "'") : "null")
                                    + "\"},\"timestamp\":" + System.currentTimeMillis() + "}\n");
                } catch (IOException ignored) {
                }
                // #endregion
                latch.countDown();
            }
        }).exec(accountID);
        // #region agent log
        try (FileWriter fw = new FileWriter("/home/mauriciobc/Documentos/Code/moshidon/.cursor/debug.log", true)) {
            fw.write(
                    "{\"sessionId\":\"debug-session\",\"runId\":\"run1\",\"hypothesisId\":\"B\",\"location\":\"FeedEngineImpl.java:2144\",\"message\":\"GetTrendingStatuses exec called\",\"data\":{},\"timestamp\":"
                            + System.currentTimeMillis() + "}\n");
        } catch (IOException ignored) {
        }
        // #endregion

        long awaitStartTime = System.currentTimeMillis();
        boolean latchCompleted = false;
        try {
            // Wait up to 15 seconds. Give API calls more time to complete as per user logs.
            latchCompleted = latch.await(15, TimeUnit.SECONDS);
            // #region agent log
            try (FileWriter fw = new FileWriter("/home/mauriciobc/Documentos/Code/moshidon/.cursor/debug.log", true)) {
                fw.write(
                        "{\"sessionId\":\"debug-session\",\"runId\":\"run1\",\"hypothesisId\":\"C\",\"location\":\"FeedEngineImpl.java:2148\",\"message\":\"latch.await completed\",\"data\":{\"completed\":"
                                + latchCompleted + ",\"waitTimeMs\":" + (System.currentTimeMillis() - awaitStartTime)
                                + ",\"remainingCount\":" + latch.getCount() + "},\"timestamp\":"
                                + System.currentTimeMillis() + "}\n");
            } catch (IOException ignored) {
            }
            // #endregion
        } catch (InterruptedException e) {
            Log.w(TAG, "Interrupted while waiting for server trends");
            // #region agent log
            try (FileWriter fw = new FileWriter("/home/mauriciobc/Documentos/Code/moshidon/.cursor/debug.log", true)) {
                fw.write(
                        "{\"sessionId\":\"debug-session\",\"runId\":\"run1\",\"hypothesisId\":\"C\",\"location\":\"FeedEngineImpl.java:2150\",\"message\":\"latch.await interrupted\",\"data\":{},\"timestamp\":"
                                + System.currentTimeMillis() + "}\n");
            } catch (IOException ignored) {
            }
            // #endregion
        }

        TrendAnalyzer.ServerTrendContext result = new TrendAnalyzer.ServerTrendContext(trendingTags, trendingStatusIds);

        // Cache the result to prevent rate limiting on subsequent calls
        cachedServerTrends = result;
        cachedServerTrendsTimestamp = System.currentTimeMillis();
        Log.d(TAG, "Cached server trends: " + trendingTags.size() + " tags, " + trendingStatusIds.size() + " statuses");
        // #region agent log
        try (FileWriter fw = new FileWriter("/home/mauriciobc/Documentos/Code/moshidon/.cursor/debug.log", true)) {
            fw.write(
                    "{\"sessionId\":\"debug-session\",\"runId\":\"run1\",\"hypothesisId\":\"A\",\"location\":\"FeedEngineImpl.java:2160\",\"message\":\"fetchServerTrends returning\",\"data\":{\"tagsCount\":"
                            + trendingTags.size() + ",\"statusesCount\":" + trendingStatusIds.size()
                            + "},\"timestamp\":" + System.currentTimeMillis() + "}\n");
        } catch (IOException ignored) {
        }
        // #endregion

        return result;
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

    /**
     * Pre-compile regex patterns for keyword blocklist to avoid recompilation
     * in the hot loop (passDiet method).
     * This method compiles all patterns once and stores them in a thread-safe list.
     *
     * @param keywords List of keywords to compile patterns for (can be null or
     *                 empty)
     */
    private void compileKeywordPatterns(List<String> keywords) {
        if (keywords == null || keywords.isEmpty()) {
            keywordBlocklistPatterns = Collections.emptyList();
            return;
        }

        List<Pattern> patterns = new ArrayList<>(keywords.size());
        for (String word : keywords) {
            String w = word.toLowerCase().trim();
            if (w.isEmpty()) {
                continue;
            }

            // Escape regex special chars and add word boundaries
            // This prevents "ass" from matching "class", "grass", etc.
            String patternStr = "\\b" + Pattern.quote(w) + "\\b";
            patterns.add(Pattern.compile(patternStr, Pattern.CASE_INSENSITIVE));
        }
        keywordBlocklistPatterns = Collections.unmodifiableList(patterns);

        Log.d(TAG, "Compiled " + patterns.size() + " keyword blocklist patterns");
    }

    /**
     * Generates a cache key for IDF index based on corpus IDs.
     * Uses size + first few IDs for performance (full hash would be too slow).
     *
     * @param posts List of posts in the corpus
     * @return Cache key string
     */
    private String getCorpusHash(List<Status> posts) {
        if (posts == null || posts.isEmpty()) {
            return "empty";
        }

        Set<String> ids = new HashSet<>();
        for (Status s : posts) {
            Status content = s.reblog != null ? s.reblog : s;
            if (content.id != null) {
                ids.add(content.id);
            }
        }

        // Use size + first 10 sorted IDs for cache key (balance between uniqueness and
        // performance)
        return String.valueOf(ids.size()) + "_" + ids.stream()
                .sorted()
                .limit(10)
                .collect(java.util.stream.Collectors.joining("_"));
    }

    /**
     * Extracts all IDs from a list of posts.
     */
    private Set<String> extractPostIds(List<Status> posts) {
        Set<String> ids = new HashSet<>();
        for (Status s : posts) {
            Status content = s.reblog != null ? s.reblog : s;
            if (content.id != null) {
                ids.add(content.id);
            }
        }
        return ids;
    }

    /**
     * Updates the IDF cache with eviction when cache size exceeds limit.
     * Uses simple eviction strategy: remove an arbitrary entry when at capacity.
     * ConcurrentHashMap doesn't support LRU access-order, so we use FIFO-like
     * eviction
     * by removing the first key returned by the iterator.
     */
    private void updateIdfCache(String corpusHash, Map<String, Double> idfMap, Set<String> postIds) {
        // Evict oldest entry if at capacity (simple eviction, not strictly LRU)
        if (idfCache.size() >= MAX_IDF_CACHE_SIZE) {
            // Remove first available key (approximate FIFO)
            String keyToRemove = idfCache.keySet().iterator().next();
            idfCache.remove(keyToRemove);
        }
        // Store entry atomically with defensive copies to ensure thread safety
        idfCache.put(corpusHash, new IdfCacheEntry(
                new HashMap<>(idfMap),
                new HashSet<>(postIds)));
    }

    private static class StatusWithScore {
        Status status;
        double score;

        StatusWithScore(Status s, double sc) {
            status = s;
            score = sc;
        }
    }

    /**
     * Result wrapper for Kitchen stage processing.
     * Contains both the processed list and the score map for cross-page scoring.
     */
    private static class KitchenResult {
        final List<Status> items;
        final Map<String, Double> scoreMap;
        final Set<String> hotPostIds;

        KitchenResult(List<Status> items, Map<String, Double> scoreMap) {
            this(items, scoreMap, Collections.emptySet());
        }

        KitchenResult(List<Status> items, Map<String, Double> scoreMap, Set<String> hotPostIds) {
            this.items = items;
            this.scoreMap = scoreMap;
            this.hotPostIds = hotPostIds != null ? hotPostIds : Collections.emptySet();
        }
    }

    /**
     * Determines if an error should trigger a retry.
     * 
     * @param error        The error response
     * @param retryAttempt Current retry attempt (0-based)
     * @param maxRetries   Maximum number of retries
     * @return true if request should be retried, false otherwise
     */
    private boolean shouldRetry(ErrorResponse error, int retryAttempt, int maxRetries) {
        if (retryAttempt >= maxRetries) {
            return false; // Max retries reached
        }

        if (error instanceof MastodonErrorResponse) {
            MastodonErrorResponse mError = (MastodonErrorResponse) error;
            int httpStatus = mError.httpStatus;
            // Retry on 5xx server errors, 429 (rate limit), or 0 (network error)
            if (httpStatus >= 500 || httpStatus == 429 || httpStatus == 0) {
                return true;
            }
            // Also retry if underlying exception is IOException (network errors)
            if (mError.underlyingException != null && mError.underlyingException instanceof java.io.IOException) {
                return true;
            }
        }

        return false;
    }
}
