package org.joinmastodon.android.algorithm;

import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import androidx.annotation.WorkerThread;

import org.joinmastodon.android.BuildConfig;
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
import java.util.LinkedHashMap;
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
import java.io.IOException;

import me.grishka.appkit.api.Callback;
import me.grishka.appkit.api.ErrorResponse;
import org.joinmastodon.android.ui.text.HtmlParser;

public class FeedEngineImpl implements FeedEngine {
    private static final String TAG = "FeedChef_Engine";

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

    /**
     * Relevance similarity thresholds for "More Like This" feature.
     * HARD_FLOOR: Minimum similarity to consider (posts below this are always
     * filtered)
     * TARGET_THRESHOLD: Preferred similarity threshold (posts above this are always
     * included)
     */
    private static final double RELEVANCE_HARD_FLOOR = 0.10;
    private static final double RELEVANCE_TARGET_THRESHOLD = 0.15;

    /**
     * Minimum term weight for shared keyword check in relevance filtering.
     * Used to identify "strong" keywords vs synonyms/trigrams.
     */
    private static final double MIN_TERM_WEIGHT_FOR_SHARED_CHECK = 0.8;

    private final String accountID;
    private final NetworkReachCalculator networkReachCalculator;
    private final SimpleSentimentAnalyzer sentimentAnalyzer;
    private final TrendAnalyzer trendAnalyzer;
    private final SynonymDatabase synonymDatabase;
    private final PantryFetcher pantryFetcher;
    private final DietFilter dietFilter;
    private final KitchenRanker kitchenRanker;
    private final RateLimitTracker rateLimitTracker;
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
     * Wrapper class for cached server trends and timestamp.
     * Ensures atomic read/write of both fields together.
     */
    private static class TrendCache {
        final TrendAnalyzer.ServerTrendContext trends;
        final long timestamp;

        TrendCache(TrendAnalyzer.ServerTrendContext trends, long timestamp) {
            this.trends = trends;
            this.timestamp = timestamp;
        }
    }

    /**
     * Cached server trends to reduce API calls.
     * Wrapped in TrendCache for atomic read/write of both trends and timestamp
     * together.
     */
    private final AtomicReference<TrendCache> cachedServerTrendsRef = new AtomicReference<>(new TrendCache(null, 0));

    /**
     * Pre-compiled regex patterns for keyword blocklist filtering.
     * Compiled once per processFeed call to avoid recompilation in hot loop.
     * 
     * Uses AtomicReference for compatibility with DietFilter, which expects
     * AtomicReference<List<Pattern>> in its constructor. DietFilter only performs
     * get() operations, so this could theoretically be simplified to volatile,
     * but AtomicReference is maintained for API compatibility.
     */
    private final AtomicReference<List<Pattern>> keywordBlocklistPatternsRef = new AtomicReference<>(
            Collections.emptyList());

    /**
     * Cache for IDF index to avoid recalculation when corpus hasn't changed.
     * Key: hash of corpus IDs, Value: cached IDF map
     * 
     * Uses ConcurrentHashMap for thread-safe concurrent reads and writes.
     * LRU eviction is handled manually in updateIdfCache() since ConcurrentHashMap
     * doesn't support removeEldestEntry().
     */
    private static final int MAX_IDF_CACHE_SIZE = 10; // Limit cache size

    private final ConcurrentHashMap<String, KitchenRanker.IdfCacheEntry> idfCache = new ConcurrentHashMap<>();

    /**
     * Maximum size for "More Like This" cache to prevent memory leaks.
     */
    private static final int MORE_LIKE_THIS_CACHE_MAX_SIZE = 50;

    /**
     * Cache for "More Like This" search results to prevent rate limiting.
     * Uses LinkedHashMap with access-order (true) for LRU eviction.
     * Thread-safe via Collections.synchronizedMap() wrapper.
     * Shared with PantryFetcher to prevent rate limiting.
     */
    private final Map<String, PantryFetcher.CachedSearchResult> moreLikeThisCache = Collections
            .synchronizedMap(new LinkedHashMap<String, PantryFetcher.CachedSearchResult>(16, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<String, PantryFetcher.CachedSearchResult> eldest) {
                    // Remove eldest entry if cache exceeds max size
                    return size() > MORE_LIKE_THIS_CACHE_MAX_SIZE;
                }
            });

    /**
     * Cache for sentiment analysis results to avoid recomputation.
     * Key: status ID, Value: sentiment score
     * Cleared at the start of each processFeed call to avoid stale data.
     */
    private final Map<String, Double> sentimentCache = new ConcurrentHashMap<>();

    /**
     * Creates a new FeedEngine instance for the specified account.
     * 
     * @param accountID The Mastodon account ID (must not be null or empty)
     * @throws IllegalArgumentException if accountID is null or empty
     */
    public FeedEngineImpl(String accountID) {
        if (accountID == null || accountID.trim().isEmpty()) {
            throw new IllegalArgumentException("accountID must not be null or empty");
        }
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
        // Initialize rate limit tracker (shared across all API calls)
        this.rateLimitTracker = new RateLimitTracker();
        // Initialize pantry fetcher with shared cache and rate limit tracker
        this.pantryFetcher = new PantryFetcher(accountID, scheduledExecutor, moreLikeThisCache, rateLimitTracker);
        // Initialize diet filter with shared dependencies
        this.dietFilter = new DietFilter(accountID, networkReachCalculator, sentimentAnalyzer,
                keywordBlocklistPatternsRef, sentimentCache);
        // Initialize kitchen ranker with shared dependencies
        this.kitchenRanker = new KitchenRanker(trendAnalyzer, synonymDatabase, sentimentAnalyzer,
                sentimentCache, idfCache, this::getCachedSentiment);
        // Trigger background loading of resources (singletons will only load once)
        if (MastodonApp.context != null) {
            sentimentAnalyzer.loadFromResources(MastodonApp.context);
            synonymDatabase.loadFromResources(MastodonApp.context);
        }
        // Preload is now triggered asynchronously via initPreload() to avoid blocking
        // the main thread
    }

    // Factory methods kept for testability, but now return singletons in production

    /**
     * Creates a SynonymDatabase instance for text processing.
     * Returns a singleton in production, but can be overridden for testing.
     * 
     * @return SynonymDatabase instance (singleton)
     */
    protected SynonymDatabase createSynonymDatabase() {
        return SynonymDatabase.getInstance();
    }

    /**
     * Creates a SimpleSentimentAnalyzer instance for sentiment analysis.
     * Returns a singleton in production, but can be overridden for testing.
     * 
     * @return SimpleSentimentAnalyzer instance (singleton)
     */
    protected SimpleSentimentAnalyzer createSentimentAnalyzer() {
        return SimpleSentimentAnalyzer.getInstance();
    }

    /**
     * Creates a NetworkReachCalculator instance for network reach calculations.
     * Creates a new instance per account, but can be overridden for testing.
     * 
     * @param accountID The account ID for network reach calculations
     * @return NetworkReachCalculator instance
     */
    protected NetworkReachCalculator createNetworkReachCalculator(String accountID) {
        return new NetworkReachCalculator(accountID);
    }

    /**
     * Creates a Handler for posting callbacks to the UI thread.
     * 
     * @return Handler associated with the main looper
     */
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

    /**
     * Processes a feed recipe and generates a customized timeline.
     * 
     * This is the main entry point for feed processing. It orchestrates the
     * complete
     * pipeline (PANTRY → DIET → KITCHEN) and emits results via callbacks.
     * 
     * The method supports two modes:
     * - Standard mode: Single pass with standard or extended fetch
     * - Extended mode: Two-pass approach (fast pass + background enhancement)
     * - Pass 1: Fast pass with standard fetch (emits immediately)
     * - Pass 2: Background pass with extended fetch (replaces results)
     * 
     * Results are emitted via callbacks:
     * - onStageComplete(): Called for each stage (PANTRY, DIET, KITCHEN)
     * - onCompleteWithResult(): Called with final ranked results
     * - onError(): Called if processing fails
     * 
     * Processing runs on a background thread to avoid blocking the UI.
     * Previous tasks are automatically cancelled when a new one starts.
     * 
     * @param recipe   The feed recipe configuration (pantry, diet, kitchen)
     * @param maxId    Pagination token for fetching next page (null = initial load)
     * @param count    Maximum number of posts to return (0 = use default)
     * @param callback Callback for stage completion and final results
     * @throws IllegalArgumentException if recipe or callback is null
     */
    @Override
    public void processFeed(FeedRecipe recipe, String maxId, int count, FeedEngineCallback callback) {
        processFeed(recipe, maxId, null, count, callback);
    }

    @Override
    public void processFeed(FeedRecipe recipe, String maxId, String minId, int count, FeedEngineCallback callback) {
        if (recipe == null) {
            throw new IllegalArgumentException("recipe must not be null");
        }
        if (callback == null) {
            throw new IllegalArgumentException("callback must not be null");
        }
        if (BuildConfig.DEBUG) {
            Log.d(TAG, String.format("processFeed entry: maxId=%s, minId=%s, count=%d, isRefresh=%s",
                    maxId != null ? maxId : "null", minId != null ? minId : "null", count,
                    maxId == null && minId == null));
        }
        logWithTrace("processFeed start for recipe: " + recipe.id);

        // Clear sentiment cache at the start of each feed processing to avoid stale
        // data
        sentimentCache.clear();

        cancelPreviousTask();
        executeFeedProcessing(recipe, maxId, minId, count, callback);
    }

    /**
     * Cancels any existing feed processing task to prevent resource overlap.
     */
    private void cancelPreviousTask() {
        Future<?> previousTask = currentTask.getAndSet(null);
        if (previousTask != null) {
            logDebug("Cancelling previous processFeed task");
            previousTask.cancel(true);
        }
    }

    /**
     * Executes feed processing on a background thread.
     * 
     * @param recipe   The feed recipe configuration
     * @param maxId    Pagination token for fetching next page (null = initial load)
     * @param minId    Pagination token for fetching newer posts (refresh)
     * @param count    Maximum number of posts to return
     * @param callback Callback for stage completion and final results
     */
    private void executeFeedProcessing(FeedRecipe recipe, String maxId, String minId, int count,
            FeedEngineCallback callback) {
        final AtomicBoolean taskCancelled = new AtomicBoolean(false);

        // Run on a separate executor to avoid blocking the MastodonAPIController thread
        // which causes a deadlock because API requests are dispatched on that same
        // thread.
        final Future<?> taskFuture = executor.submit(() -> {
            FeedDecisionLogger logger = createLogger(recipe.id);
            try {
                processFeedInternal(recipe, maxId, minId, count, logger, callback, taskCancelled);
            } catch (InterruptedException e) {
                // Restore interrupt status as per best practices
                Thread.currentThread().interrupt();
                logDebug("Feed processing interrupted");
            } catch (Exception e) {
                handleProcessingError(e, taskCancelled, callback, logger);
            } finally {
                // Task cleanup is handled by the next processFeed call via getAndSet(null)
            }
        });

        registerTask(taskFuture);
    }

    /**
     * Internal feed processing logic.
     * 
     * @param recipe        The feed recipe configuration
     * @param maxId         Pagination token for fetching next page (null = initial
     *                      load)
     * @param minId         Pagination token for fetching newer posts (null =
     *                      standard load)
     * @param count         Maximum number of posts to return
     * @param logger        Decision logger for tracking decisions
     * @param callback      Callback for stage completion and final results
     * @param taskCancelled Cancellation signal
     * @throws InterruptedException if processing is interrupted
     */
    private void processFeedInternal(FeedRecipe recipe, String maxId, String minId, int count,
            FeedDecisionLogger logger,
            FeedEngineCallback callback, AtomicBoolean taskCancelled) throws InterruptedException {
        if (shouldCancel(taskCancelled))
            return;

        // Get trending data from cache (decoupled from timeline processing)
        // Background refresh keeps cache updated, so we just use it directly
        // This ensures timeline processing never blocks on trending API calls
        TrendAnalyzer.ServerTrendContext trendContext = getCachedTrends(recipe.kitchen);

        if (shouldCancel(taskCancelled))
            return;

        // Pre-compile keyword blocklist patterns to avoid recompilation in hot loop
        compileKeywordPatternsIfNeeded(recipe.diet);

        // Check for "Extended Mode" (initial load or refresh with fetchHoursBack > 0)
        // Extended mode works for:
        // - Initial load (maxId == null && minId == null)
        // - Refresh (maxId == null && minId != null) - Pass 1 uses minId, Pass 2
        // enriches feed
        // Extended mode does NOT work for:
        // - Pagination (maxId != null) - pagination uses standard mode
        boolean isExtendedMode = isExtendedMode(maxId, minId, recipe.pantry);

        if (isExtendedMode) {
            processExtendedMode(recipe, maxId, minId, count, logger, callback, taskCancelled);
        } else {
            processStandardMode(recipe, maxId, minId, count, logger, callback, taskCancelled);
        }
    }

    /**
     * Compiles keyword blocklist patterns if needed.
     * 
     * @param dietConfig Diet configuration containing keyword blocklist
     */
    private void compileKeywordPatternsIfNeeded(FeedRecipe.DietConfig dietConfig) {
        if (dietConfig != null && dietConfig.keywordBlocklist != null) {
            compileKeywordPatterns(dietConfig.keywordBlocklist);
        } else {
            keywordBlocklistPatternsRef.set(Collections.emptyList());
        }
    }

    /**
     * Checks if extended mode should be used (initial load or refresh with
     * fetchHoursBack > 0).
     * Extended mode now works with ANY scope (home, local, federated, list).
     * 
     * GOLDEN RULE: Extended Mode can be used for both initial load and refresh.
     * When used for refresh (minId != null):
     * - Pass 1: Fast pass using minId to fetch only new posts (quick refresh)
     * - Pass 2: Background pass fetching complete time window (enriches feed)
     * 
     * @param maxId        Pagination token (null = initial load/refresh)
     * @param minId        Refresh token (null = initial load, non-null = refresh)
     * @param pantryConfig Pantry configuration
     * @return true if extended mode should be used
     */
    private boolean isExtendedMode(String maxId, String minId, FeedRecipe.PantryConfig pantryConfig) {
        // Extended Mode works for initial load (maxId == null) when fetchHoursBack > 0
        // It also works for refresh (minId != null, maxId == null) to enable two-pass
        // refresh
        return maxId == null && pantryConfig.fetchHoursBack > 0;
    }

    /**
     * Processes feed in extended mode (two-pass approach).
     * 
     * @param recipe        The feed recipe configuration
     * @param maxId         Pagination token (should be null for extended mode)
     * @param minId         Refresh token (null = initial load, non-null = refresh)
     * @param count         Maximum number of posts to return
     * @param logger        Decision logger
     * @param callback      Callback for results
     * @param taskCancelled Cancellation signal
     * @throws InterruptedException if processing is interrupted
     */
    private void processExtendedMode(FeedRecipe recipe, String maxId, String minId, int count,
            FeedDecisionLogger logger,
            FeedEngineCallback callback, AtomicBoolean taskCancelled) throws InterruptedException {
        // PASS 1: FAST PASS (Standard Fetch)
        // For refresh (minId != null): Fetch only new posts using minId (fast refresh)
        // For initial load (minId == null): Fetch standard count (ignore extended
        // fetch)
        logWithTrace("Starting PASS 1: FAST PASS (Standard Fetch)" + (minId != null ? " with minId for refresh" : ""));
        List<Status> fastPantry = fetchPantry(recipe.pantry, recipe.kitchen, maxId, minId, count, logger,
                taskCancelled, true);

        if (shouldCancel(taskCancelled))
            return;

        // Run pipeline and emit immediately
        runPipelineAndEmit(fastPantry, recipe, count, logger, callback, taskCancelled, null, false);

        if (shouldCancel(taskCancelled))
            return;

        // PASS 2: BACKGROUND PASS (Extended Fetch)
        logWithTrace("Starting PASS 2: BACKGROUND PASS (Extended Fetch)");
        // Always fetch full extended history (minId=null) to enrich feed with older
        // posts
        // This allows high-engagement older posts to appear even after refresh
        List<Status> extendedPantry = fetchPantry(recipe.pantry, recipe.kitchen, null, null, count, logger,
                taskCancelled, false);

        if (shouldCancel(taskCancelled))
            return;

        /**
         * Calculates extended count for Pass 2 of extended mode.
         * 
         * Rationale:
         * - Pass 2 fetches extended history (e.g., 12 hours), which may contain
         * many posts with engagement that were filtered out in Pass 1 due to
         * count limit.
         * - 4x multiplier allows more posts to pass through ranking, ensuring
         * high-engagement older posts can appear in the feed.
         * - Min 100 ensures we have enough posts for meaningful ranking even
         * with small count values (e.g., count=25 -> extendedCount=100).
         * - Max 200 prevents excessive memory usage and processing time while
         * still allowing significant expansion of the result set.
         * 
         * Example:
         * - count=40 -> extendedCount=160 (4x, within min/max)
         * - count=25 -> extendedCount=100 (4x would be 100, but min is 100)
         * - count=60 -> extendedCount=200 (4x would be 240, but max is 200)
         * - count=0 -> extendedCount=0 (unlimited in both passes)
         */
        int extendedCount;
        if (count == 0) {
            extendedCount = 0; // No limit
        } else {
            // Calculate extended count: use multiplier from recipe, minimum 100, maximum
            // 200
            int multiplier = recipe.pantry.extendedFetchMultiplier > 0 ? recipe.pantry.extendedFetchMultiplier : 4;
            extendedCount = Math.min(Math.max(count * multiplier, 100), 200);
        }

        if (BuildConfig.DEBUG) {
            Log.d(TAG, String.format(
                    "Pass 2: Extended count = %d (Pass 1 used count = %d, fetched %d posts)",
                    extendedCount, count, extendedPantry.size()));
        }

        // Run pipeline and emit with incremental update flag
        // Pass 2 uses the extended fetch results with increased count limit
        // This allows older posts with engagement to appear in the feed
        // Flag isIncrementalUpdate=true tells UI to merge instead of replace
        runPipelineAndEmit(extendedPantry, recipe, extendedCount, logger, callback, taskCancelled, null, true);
    }

    /**
     * Processes feed in standard mode (single pass).
     * 
     * @param recipe        The feed recipe configuration
     * @param maxId         Pagination token for fetching next page (null = initial
     *                      load)
     * @param minId         Pagination token for fetching newer posts (null =
     *                      standard load)
     * @param count         Maximum number of posts to return
     * @param logger        Decision logger
     * @param callback      Callback for results
     * @param taskCancelled Cancellation signal
     * @throws InterruptedException if processing is interrupted
     */
    private void processStandardMode(FeedRecipe recipe, String maxId, String minId, int count,
            FeedDecisionLogger logger,
            FeedEngineCallback callback, AtomicBoolean taskCancelled) throws InterruptedException {
        logWithTrace("Starting STANDARD SINGLE PASS");
        List<Status> pantry = fetchPantry(recipe.pantry, recipe.kitchen, maxId, minId, count, logger,
                taskCancelled, false);

        if (shouldCancel(taskCancelled))
            return;

        runPipelineAndEmit(pantry, recipe, count, logger, callback, taskCancelled, null, false);
    }

    /**
     * Handles errors during feed processing.
     * 
     * @param e             The exception that occurred
     * @param taskCancelled Cancellation signal
     * @param callback      Callback for error reporting
     * @param logger        Decision logger (may be null)
     */
    private void handleProcessingError(Exception e, AtomicBoolean taskCancelled, FeedEngineCallback callback,
            FeedDecisionLogger logger) {
        if (!taskCancelled.get()) {
            logError("Error processing feed", e);
            if (logger != null) {
                logger.logError(e.toString());
            }
            postToUi(() -> callback.onError(e));
        }
    }

    /**
     * Registers a task and handles race conditions.
     * 
     * @param taskFuture The future representing the task
     */
    private void registerTask(Future<?> taskFuture) {
        // Atomically set our task using compare-and-set to prevent race condition
        // If CAS fails, another task claimed slot first, so cancel ours
        if (!currentTask.compareAndSet(null, taskFuture)) {
            // Race condition detected: another task claimed slot first
            logWarning("Race condition detected in processFeed - another task claimed slot first, cancelling our task");
            taskFuture.cancel(true);
        }
    }

    @Override
    public void cancel() {
        Future<?> task = currentTask.getAndSet(null);
        if (task != null) {
            task.cancel(true);
        }
        // Note: No need to cancel trending task - it's decoupled and uses cache only
    }

    /**
     * Executes the complete feed processing pipeline (PANTRY → DIET → KITCHEN) and
     * emits results.
     * 
     * This method orchestrates all three stages of feed processing:
     * 1. PANTRY: Reports fetched posts
     * 2. DIET: Applies filters (keyword blocklist, hard filters, network reach)
     * 3. KITCHEN: Scores, ranks, and sorts posts
     * 
     * Results are emitted via callbacks at each stage completion.
     * 
     * @param pantry         The initial list of fetched posts (PANTRY stage output)
     * @param recipe         The feed recipe configuration (Diet and Kitchen
     *                       configs)
     * @param count          Maximum number of posts to return (0 = no limit)
     * @param logger         Decision logger for tracking filter decisions
     * @param callback       Callback for stage completion and final results
     * @param taskCancelled  Cancellation signal (checked between stages)
     * @param fallbackReason Optional reason for fallback (e.g.,
     *                       "keyword_blocklist_relaxed")
     */
    private void runPipelineAndEmit(List<Status> pantry, FeedRecipe recipe, int count, FeedDecisionLogger logger,
            FeedEngineCallback callback, AtomicBoolean taskCancelled, String fallbackReason, boolean isIncremental) {

        String logSuffix = isIncremental ? " (incremental)" : "";

        // Report Pantry Stage
        reportStage(Stage.PANTRY, pantry, callback);
        logWithTrace("Finished PANTRY stage" + logSuffix + ", items: " + pantry.size());

        if (shouldCancel(taskCancelled))
            return;

        // STAGE 2: DIET
        logger.startDiet();
        logWithTrace("Starting DIET stage" + logSuffix);
        logger.setDietInputCount(pantry.size());
        List<Status> diet = dietFilter.applyDiet(pantry, recipe.diet, logger);

        // Apply fallback if diet result is empty (relax filters progressively)
        if (!pantry.isEmpty() && diet.isEmpty() && recipe.diet != null) {
            logWithTrace("Diet filters removed all posts, attempting fallback");
            List<Status> fallbackResult = dietFilter.applyFallbackIfEmpty(pantry, recipe.diet, logger);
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
            diet = dietFilter.applyNetworkReachFilter(diet, recipe.pantry.networkReach, logger);
            if (!beforeNetworkReach.isEmpty() && diet.isEmpty() && fallbackReason == null) {
                fallbackReason = "network_reach_filter_too_restrictive";
                logger.logFallback("diet_empty_fallback: " + fallbackReason);
            }
        }
        logger.setDietOutputCount(diet.size());
        logger.endDiet();

        reportStage(Stage.DIET, diet, callback);
        logWithTrace("Finished DIET stage" + logSuffix + ", items: " + diet.size());

        if (shouldCancel(taskCancelled))
            return;

        // STAGE 3: KITCHEN
        logger.startKitchen();
        logWithTrace("Starting KITCHEN stage" + logSuffix);

        // Use cached trends (thread-safe)
        TrendAnalyzer.ServerTrendContext trendContext = getCachedTrends(recipe.kitchen);

        logger.setKitchenInputCount(diet.size());
        KitchenRanker.KitchenResult kitchenResult = kitchenRanker.rank(diet, recipe.kitchen, recipe.pantry, logger,
                trendContext);
        List<Status> kitchen = kitchenResult.items;
        Map<String, Double> scoreMap = kitchenResult.scoreMap;
        Set<String> hotPostIds = kitchenResult.hotPostIds;
        logger.setKitchenOutputCount(kitchen.size());
        logger.updateKitchenRanks(kitchen);

        // Limit results
        if (count > 0 && kitchen.size() > count) {
            kitchen = kitchen.subList(0, count);
        }

        // Pagination info
        String nextPageMaxID = FeedChefUtils.findOldestStatusId(kitchen);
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
        final String finalFallbackReason = fallbackReason;
        final Set<String> finalHotPostIds = hotPostIds;

        // Emit with appropriate isIncrementalUpdate flag
        FeedResult result = new FeedResult(finalKitchen, finalNextPageMaxID, finalHasMore, finalScoreMap,
                finalFallbackReason != null, finalFallbackReason, finalHotPostIds, isIncremental);

        if (isIncremental) {
            logWithTrace("Emitting incremental update with " + finalKitchen.size() + " items");
        }
        postToUi(() -> callback.onCompleteWithResult(result));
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

    private List<Status> fetchPantry(FeedRecipe.PantryConfig config, FeedDecisionLogger logger,
            AtomicBoolean taskCancelled)
            throws InterruptedException {
        return fetchPantry(config, null, null, null, 80, logger, taskCancelled, false);
    }

    /**
     * Fetches posts from pantry sources (scope, hashtags, extended cache, "More
     * Like This").
     * 
     * Delegates to PantryFetcher for actual fetching logic.
     * 
     * @param config              Pantry configuration (scope, hashtags, extended
     *                            fetch settings)
     * @param kitchenConfig       Kitchen configuration (for "More Like This"
     *                            search)
     * @param maxId               Pagination token (null = initial load)
     * @param minId               Refresh token (null = standard load)
     * @param count               Maximum number of posts to fetch
     * @param logger              Decision logger for tracking fetch decisions
     * @param taskCancelled       Cancellation signal
     * @param ignoreExtendedFetch If true, skips extended fetch even if configured
     * @return List of fetched and deduplicated posts
     * @throws InterruptedException if fetch is cancelled
     */
    protected List<Status> fetchPantry(FeedRecipe.PantryConfig config, FeedRecipe.KitchenConfig kitchenConfig,
            String maxId, String minId, int count, FeedDecisionLogger logger, AtomicBoolean taskCancelled,
            boolean ignoreExtendedFetch)
            throws InterruptedException {
        return pantryFetcher.fetchPantry(config, kitchenConfig, maxId, minId, count, logger, taskCancelled,
                ignoreExtendedFetch);
    }

    /**
     * Applies diet filters to a list of statuses.
     * 
     * This method filters posts based on the DietConfig:
     * - Keyword blocklist: Removes posts containing blocked keywords
     * - Hard filters: Media requirements, alt text, sensitive content, content
     * length
     * - Sentiment filter: Filters out negative posts if positiveOnly is enabled
     * 
     * Logs warnings if filters are too restrictive (removes >90% of posts).
     * 
     * @param input  The list of statuses to filter
     * @param config The diet configuration (filters to apply)
     * @param logger Decision logger for tracking filter decisions
     * @return Filtered list of statuses that pass all diet filters
     */

    /**
     * Applies kitchen ranking and sorting to a list of statuses.
     * Delegates to KitchenRanker for actual processing.
     * 
     * @param input         The list of statuses to rank (already filtered by DIET)
     * @param config        The kitchen configuration (modifiers, sort mode)
     * @param logger        Decision logger for tracking scoring decisions
     * @param serverContext Cached trending data from server (hashtags, statuses)
     * @return KitchenRanker.KitchenResult containing ranked list, score map, and
     *         hot post IDs
     */
    private KitchenRanker.KitchenResult applyKitchen(List<Status> input, FeedRecipe.KitchenConfig config,
            FeedRecipe.PantryConfig pantryConfig, FeedDecisionLogger logger,
            TrendAnalyzer.ServerTrendContext serverContext) {
        return kitchenRanker.rank(input, config, pantryConfig, logger, serverContext);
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

    /**
     * Creates a score-based comparator for sorting statuses.
     * When scores are equal, uses engagement (favorites, boosts, replies) as
     * tie-breaker
     * to ensure posts with higher engagement appear first, even if their
     * algorithmic score
     * was zeroed by modifiers (e.g., freshness filter).
     */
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

            // Primary sort: by algorithmic score (descending)
            int scoreComparison = Double.compare(scoreB, scoreA);
            if (scoreComparison != 0) {
                return scoreComparison;
            }

            // Tie-breaker: when scores are equal, use engagement-based ordering
            // This ensures posts with higher engagement (favorites, boosts, replies) appear
            // first
            // even if their score was zeroed by modifiers (e.g., freshness filter
            // multiplying by 0.0)
            double engagementA = (contentA.favouritesCount * 1.0) +
                    (contentA.reblogsCount * 2.5) +
                    (contentA.repliesCount * 1.5);
            double engagementB = (contentB.favouritesCount * 1.0) +
                    (contentB.reblogsCount * 2.5) +
                    (contentB.repliesCount * 1.5);

            int engagementComparison = Double.compare(engagementB, engagementA);
            if (engagementComparison != 0) {
                return engagementComparison;
            }

            // Secondary tie-breaker: most recent first when engagement is also equal
            if (contentB.createdAt == null)
                return -1;
            if (contentA.createdAt == null)
                return 1;
            return contentB.createdAt.compareTo(contentA.createdAt);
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
        if (targetStatus == null) {
            throw new IllegalArgumentException("targetStatus must not be null");
        }
        if (currentFeed == null) {
            throw new IllegalArgumentException("currentFeed must not be null");
        }
        if (keywordCount <= 0) {
            throw new IllegalArgumentException("keywordCount must be greater than 0");
        }
        if (currentFeed.isEmpty()) {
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
        if (targetStatus == null) {
            throw new IllegalArgumentException("targetStatus must not be null");
        }
        if (currentFeed == null) {
            throw new IllegalArgumentException("currentFeed must not be null");
        }
        if (keywordCount <= 0) {
            throw new IllegalArgumentException("keywordCount must be greater than 0");
        }
        if (currentFeed.isEmpty()) {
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
        TrendCache cache = cachedServerTrendsRef.get();
        if (cache.trends != null) {
            long now = System.currentTimeMillis();
            long cacheAge = now - cache.timestamp;

            // Use cache if it's less than cache duration old
            if (cacheAge < TREND_CACHE_DURATION_MS) {
                Log.d(TAG, "Using cached server trends (age: " + (cacheAge / 1000) + "s)");
                return cache.trends;
            } else {
                // Cache expired, but still better than nothing - use it anyway
                // Background refresh will update it soon
                Log.d(TAG,
                        "Using expired cached server trends (age: " + (cacheAge / 1000) + "s, will be refreshed soon)");
                return cache.trends;
            }
        }

        // No cache available - return empty (background refresh will populate it)
        Log.d(TAG, "No cached trending data available, using empty (background refresh will populate)");
        return TrendAnalyzer.ServerTrendContext.EMPTY;
    }

    private TrendAnalyzer.ServerTrendContext fetchServerTrends() {
        if (BuildConfig.DEBUG) {
            Log.d(TAG, String.format("fetchServerTrends entry: thread=%s", Thread.currentThread().getName()));
        }
        Set<String> trendingTags = Collections.synchronizedSet(new HashSet<>());
        Set<String> trendingStatusIds = Collections.synchronizedSet(new HashSet<>());

        CountDownLatch latch = new CountDownLatch(2);
        if (BuildConfig.DEBUG) {
            Log.d(TAG, "fetchServerTrends latch created: latchCount=2");
        }

        // Fetch Tags
        new GetTrendingHashtags(20).setCallback(new Callback<>() {
            @Override
            public void onSuccess(List<Hashtag> result) {
                if (BuildConfig.DEBUG) {
                    Log.d(TAG, String.format("GetTrendingHashtags onSuccess: resultSize=%d",
                            result != null ? result.size() : 0));
                }
                if (result != null) {
                    for (Hashtag h : result) {
                        if (h.name != null)
                            trendingTags.add(h.name.toLowerCase());
                    }
                }
                latch.countDown();
                if (BuildConfig.DEBUG) {
                    Log.d(TAG,
                            String.format("GetTrendingHashtags latch countDown: remainingCount=%d", latch.getCount()));
                }
            }

            @Override
            public void onError(ErrorResponse error) {
                Log.w(TAG, "Error fetching trending tags: " + error);
                if (BuildConfig.DEBUG) {
                    Log.d(TAG, String.format("GetTrendingHashtags onError: error=%s",
                            error != null ? error.toString() : "null"));
                }
                latch.countDown();
            }
        }).exec(accountID);
        if (BuildConfig.DEBUG) {
            Log.d(TAG, "GetTrendingHashtags exec called");
        }

        // Fetch Statuses
        new GetTrendingStatuses(0, 20).setCallback(new Callback<>() {
            @Override
            public void onSuccess(List<Status> result) {
                if (BuildConfig.DEBUG) {
                    Log.d(TAG, String.format("GetTrendingStatuses onSuccess: resultSize=%d",
                            result != null ? result.size() : 0));
                }
                if (result != null) {
                    for (Status s : result) {
                        if (s.id != null)
                            trendingStatusIds.add(s.id);
                    }
                }
                latch.countDown();
                if (BuildConfig.DEBUG) {
                    Log.d(TAG,
                            String.format("GetTrendingStatuses latch countDown: remainingCount=%d", latch.getCount()));
                }
            }

            @Override
            public void onError(ErrorResponse error) {
                Log.w(TAG, "Error fetching trending statuses: " + error);
                if (BuildConfig.DEBUG) {
                    Log.d(TAG, String.format("GetTrendingStatuses onError: error=%s",
                            error != null ? error.toString() : "null"));
                }
                latch.countDown();
            }
        }).exec(accountID);
        if (BuildConfig.DEBUG) {
            Log.d(TAG, "GetTrendingStatuses exec called");
        }

        long awaitStartTime = System.currentTimeMillis();
        boolean latchCompleted = false;
        try {
            // Wait up to configured timeout. Give API calls more time to complete as per
            // user logs.
            latchCompleted = latch.await(TimeoutConfig.TREND_FETCH_MS, TimeUnit.MILLISECONDS);
            if (BuildConfig.DEBUG) {
                Log.d(TAG, String.format("latch.await completed: completed=%s, waitTimeMs=%d, remainingCount=%d",
                        latchCompleted, System.currentTimeMillis() - awaitStartTime, latch.getCount()));
            }
        } catch (InterruptedException e) {
            Log.w(TAG, "Interrupted while waiting for server trends");
            if (BuildConfig.DEBUG) {
                Log.d(TAG, "latch.await interrupted");
            }
        }

        TrendAnalyzer.ServerTrendContext result = new TrendAnalyzer.ServerTrendContext(trendingTags, trendingStatusIds);

        // Cache the result to prevent rate limiting on subsequent calls
        // Wrap both trends and timestamp in TrendCache for atomic read/write
        cachedServerTrendsRef.set(new TrendCache(result, System.currentTimeMillis()));
        Log.d(TAG, "Cached server trends: " + trendingTags.size() + " tags, " + trendingStatusIds.size() + " statuses");
        if (BuildConfig.DEBUG) {
            Log.d(TAG, String.format("fetchServerTrends returning: tagsCount=%d, statusesCount=%d",
                    trendingTags.size(), trendingStatusIds.size()));
        }

        return result;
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
            keywordBlocklistPatternsRef.set(Collections.emptyList());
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
        keywordBlocklistPatternsRef.set(Collections.unmodifiableList(patterns));

        Log.d(TAG, "Compiled " + patterns.size() + " keyword blocklist patterns");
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

            // Handle 429 (rate limit) with exponential backoff
            if (httpStatus == 429) {
                // Record 429 response in rate limit tracker
                rateLimitTracker.record429Response("api");

                // Exponential backoff: 1s, 2s, 4s, 8s
                long backoffMs = (long) Math.pow(2, retryAttempt) * 1000;
                try {
                    Thread.sleep(backoffMs);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return false;
                }
                return true;
            }

            // Retry on 5xx server errors or 0 (network error)
            if (httpStatus >= 500 || httpStatus == 0) {
                return true;
            }
            // Also retry if underlying exception is IOException (network errors)
            if (mError.underlyingException != null && mError.underlyingException instanceof java.io.IOException) {
                return true;
            }
        }

        return false;
    }

    /**
     * Gets cached sentiment score for a status, computing if not cached.
     * 
     * @param status The status to analyze
     * @return Sentiment score (-1.0 to 1.0)
     */
    private double getCachedSentiment(Status status) {
        Status content = status.reblog != null ? status.reblog : status;
        if (content.id == null) {
            return sentimentAnalyzer.analyzeSentiment(content);
        }
        return sentimentCache.computeIfAbsent(
                content.id,
                id -> sentimentAnalyzer.analyzeSentiment(content));
    }
}
