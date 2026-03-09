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
import org.joinmastodon.android.api.requests.trends.GetTrendingHashtags;
import org.joinmastodon.android.api.requests.trends.GetTrendingStatuses;
import org.joinmastodon.android.model.FeedRecipe;
import org.joinmastodon.android.model.Hashtag;
import org.joinmastodon.android.model.SearchResults;
import org.joinmastodon.android.model.Status;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.function.Function;

import me.grishka.appkit.api.Callback;
import me.grishka.appkit.api.ErrorResponse;

public class FeedEngineImpl implements FeedEngine {
    private static final String TAG = "FeedEngine";

    private static final long TREND_CACHE_DURATION_MS = 5 * 60 * 1000;
    private static final long MORE_LIKE_THIS_CACHE_DURATION_MS = 30 * 1000;
    /** Minimum freshness factor when recipe has trending modifier; avoids old viral posts being zeroed so a recent low-engagement post doesn't rank first. */
    private static final double FRESHNESS_FLOOR_FOR_TRENDING = 0.2;
    /** Weight of freshness in score blend (0–1). Relevance keeps (1 - this) of the score; freshness modulates the rest. Lower = freshness less important. */
    private static final double FRESHNESS_BLEND_WEIGHT = 0.4;
    /** Pages to fetch per hour of time window (ratio); max pages = timeWindowHours * PAGES_PER_HOUR, capped. */
    private static final int PAGES_PER_HOUR = 10;
    /** Upper bound for time-window page count (safety cap). */
    private static final int MAX_PAGES_CAP = 100;
    /** Minimum pages when using time-window ratio (e.g. very short windows). */
    private static final int MIN_PAGES_TIME_WINDOW = 5;

    /** Max pages for full-window fetch from time window hours: ratio-based, capped and floored. */
    private static int maxPagesForTimeWindow(int timeWindowHours) {
        return Math.max(MIN_PAGES_TIME_WINDOW, Math.min(MAX_PAGES_CAP, timeWindowHours * PAGES_PER_HOUR));
    }

    /**
     * Builds a synthetic Snowflake-style ID from a cutoff instant for use as {@code since_id} in the public timeline API.
     * Mastodon uses Snowflake IDs where the high bits encode timestamp (ms); (timestamp << 16) gives a lower-bound ID.
     * Servers may use a different epoch; this is best-effort so the server can filter. Client-side created_at filtering remains authoritative.
     */
    private static String toSnowflakeSinceId(Instant cutoff) {
        if (cutoff == null) return null;
        long ms = cutoff.toEpochMilli();
        if (ms < 0) return null;
        long id = ms << 16;
        return String.valueOf(id);
    }

    /** Page size for each public timeline request when filling time window. */
    private static final int PUBLIC_TIMELINE_PAGE_SIZE = 40;
    /** Mobile-safe retry budget for temporary rate-limit/server busy responses. */
    private static final int MAX_RETRY_ATTEMPTS = 2;
    private static final long RETRY_BASE_DELAY_MS = 400L;
    private static final long RETRY_JITTER_MS = 300L;

    private final String accountID;
    private final NetworkReachCalculator networkReachCalculator;
    private final SimpleSentimentAnalyzer sentimentAnalyzer;
    private final TrendAnalyzer trendAnalyzer;
    private final SynonymDatabase synonymDatabase;
    private volatile boolean cancelled = false;
    private final Handler uiHandler;
    private final AtomicBoolean preloadInitiated = new AtomicBoolean(false);
    private final ExecutorService executor;
    /** Dedicated executor for trend fetch so it runs in parallel with processFeed (which uses the single-threaded executor). */
    private final ExecutorService trendExecutor;
    /** Dedicated executor for "More like this" fetch so it is not blocked by processFeed on the main executor. */
    private final ExecutorService moreLikeThisExecutor;
    private final AtomicReference<Future<?>> currentTask = new AtomicReference<>();
    private final AtomicReference<Future<?>> backgroundFullWindowTask = new AtomicReference<>();
    private final AtomicReference<AtomicBoolean> backgroundCancelledRef = new AtomicReference<>();
    private final AtomicReference<Future<TrendAnalyzer.ServerTrendContext>> currentTrendTask = new AtomicReference<>();

    private volatile TrendAnalyzer.ServerTrendContext cachedServerTrends = null;
    private volatile long cachedServerTrendsTimestamp = 0;

    private static class CachedSearchResult {
        final List<Status> results;
        final long timestamp;
        
        CachedSearchResult(List<Status> results, long timestamp) {
            this.results = results;
            this.timestamp = timestamp;
        }
        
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
        this.executor = new ThreadPoolExecutor(
                1, 1,
                0L, TimeUnit.MILLISECONDS,
                new LinkedBlockingQueue<>(),
                r -> {
                    Thread t = new Thread(r, "FeedEngine-" + accountID.hashCode());
                    t.setDaemon(true);
                    return t;
                });
        this.trendExecutor = Executors.newSingleThreadExecutor(r -> {
            Thread t = new Thread(r, "FeedEngine-trends-" + accountID.hashCode());
            t.setDaemon(true);
            return t;
        });
        this.moreLikeThisExecutor = Executors.newSingleThreadExecutor(r -> {
            Thread t = new Thread(r, "FeedEngine-moreLikeThis-" + accountID.hashCode());
            t.setDaemon(true);
            return t;
        });
        if (MastodonApp.context != null) {
            sentimentAnalyzer.loadFromResources(MastodonApp.context);
            synonymDatabase.loadFromResources(MastodonApp.context);
        }
    }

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
        processFeed(recipe, RequestMode.INITIAL_FAST, null, null, 80, callback);
    }

    protected void logWithTrace(String message) {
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

    private boolean shouldCancel(AtomicBoolean taskCancelled) {
        return taskCancelled.get() || Thread.currentThread().isInterrupted();
    }

    protected void postToUi(Runnable runnable) {
        uiHandler.post(runnable);
    }

    @Override
    public void processFeed(FeedRecipe recipe, String maxId, int count, FeedEngineCallback callback) {
        RequestMode mode = maxId == null ? RequestMode.INITIAL_FAST : RequestMode.PAGINATION_OLDER;
        processFeed(recipe, mode, maxId, null, count, callback);
    }

    @Override
    public void processFeed(FeedRecipe recipe, RequestMode mode, String maxId, String sinceId, int count, FeedEngineCallback callback) {
        if (BuildConfig.DEBUG) {
            Log.d(TAG, "FEED_AUDIT: processFeed called recipe_id=" + recipe.id
                    + " mode=" + mode
                    + " maxId=" + (maxId != null ? maxId : "null")
                    + " sinceId=" + (sinceId != null ? sinceId : "null")
                    + " count=" + count);
        }
        logWithTrace("processFeed start for recipe: " + recipe.id);

        Future<?> previousTask = currentTask.getAndSet(null);
        if (previousTask != null) {
            logDebug("Cancelling previous processFeed task");
            previousTask.cancel(true);
        }
        Future<?> prevBg = backgroundFullWindowTask.getAndSet(null);
        if (prevBg != null) {
            prevBg.cancel(true);
            AtomicBoolean bgCancelled = backgroundCancelledRef.getAndSet(null);
            if (bgCancelled != null) {
                bgCancelled.set(true);
            }
        }

        final AtomicBoolean taskCancelled = new AtomicBoolean(false);

        final Future<?> taskFuture = executor.submit(() -> {
            FeedDecisionLogger logger = createLogger(recipe.id);
            try {
                if (recipe.expectedOutcome != null) {
                    logger.setExpectedOutcome(recipe.expectedOutcome.expectCacheWindowComplete,
                            recipe.expectedOutcome.minPantryItems, recipe.expectedOutcome.minDietOutput,
                            recipe.expectedOutcome.maxDietFilterRate, recipe.expectedOutcome.minFinalItems);
                }
                if (shouldCancel(taskCancelled))
                    return;

                Future<TrendAnalyzer.ServerTrendContext> trendFuture = startServerTrendFetch(recipe.kitchen);
                currentTrendTask.set(trendFuture);

                if (shouldCancel(taskCancelled))
                    return;

                logger.startPantry();
                logWithTrace("Starting PANTRY stage");
                Integer timeWindowMaxPages = null;
                boolean isTimeWindowFastPath = mode == RequestMode.INITIAL_FAST && maxId == null && recipe.pantry.timeWindowHours != null
                        && ("federated".equals(recipe.pantry.scope) || "local".equals(recipe.pantry.scope));
                if (isTimeWindowFastPath) {
                    timeWindowMaxPages = 1;
                }
                List<Status> pantry;
                if (mode == RequestMode.REFRESH_NEWER && sinceId != null && !sinceId.isEmpty()) {
                    pantry = fetchPantryNewer(recipe.pantry, sinceId, count, logger, taskCancelled);
                } else {
                    pantry = fetchPantry(recipe.pantry, recipe.kitchen, maxId, count, logger, taskCancelled, timeWindowMaxPages);
                }
                logWithTrace("Finished PANTRY stage, items: " + pantry.size());

                if (shouldCancel(taskCancelled))
                    return;

                String nextPageMaxID = findOldestStatusId(pantry);
                boolean hasMoreItems = mode == RequestMode.PAGINATION_OLDER
                        ? (pantry.size() >= count)
                        : isTimeWindowFastPath;

                reportStage(Stage.PANTRY, pantry, callback);

                if (shouldCancel(taskCancelled))
                    return;

                logger.startDiet();
                logWithTrace("Starting DIET stage");
                logger.setDietInputCount(pantry.size());
                List<Status> diet = applyDiet(pantry, recipe.diet, logger);

                if (recipe.pantry.networkReach != null && recipe.pantry.networkReach.enabled) {
                    logWithTrace("Applying Network Reach Filter");
                    diet = applyNetworkReachFilter(diet, recipe.pantry.networkReach, logger);
                }
                logger.setDietOutputCount(diet.size());
                logger.endDiet();

                reportStage(Stage.DIET, diet, callback);
                logWithTrace("Finished DIET stage, items: " + diet.size());

                if (shouldCancel(taskCancelled))
                    return;

                logger.startKitchen();
                logWithTrace("Starting KITCHEN stage");

                TrendAnalyzer.ServerTrendContext trendContext = TrendAnalyzer.ServerTrendContext.EMPTY;
                if (trendFuture != null) {
                    try {
                        trendContext = trendFuture.get(2000, TimeUnit.MILLISECONDS);
                    } catch (Exception e) {
                        logWarning("Failed to get server trends: " + e);
                    }
                }

                logger.setKitchenInputCount(diet.size());
                KitchenResult kitchenResult = applyKitchen(diet, recipe.kitchen, logger, trendContext);
                List<Status> kitchen = kitchenResult.items;
                Map<String, Double> scoreMap = kitchenResult.scoreMap;
                logger.setKitchenOutputCount(kitchen.size());
                logger.updateKitchenRanks(kitchen);

                int originalKitchenSize = kitchen.size();

                int trimTo = count;
                if (isTimeWindowFastPath && trimTo > 20) trimTo = 20;
                if (trimTo > 0 && kitchen.size() > trimTo) {
                    kitchen = kitchen.subList(0, trimTo);
                }

                logger.endKitchen();
                reportStage(Stage.KITCHEN, kitchen, callback);

                if (shouldCancel(taskCancelled))
                    return;

                List<Status> dedupedKitchen = new ArrayList<>();
                Set<String> kitchenSeenIds = new LinkedHashSet<>();
                for (Status s : kitchen) {
                    if (s != null && s.id != null && kitchenSeenIds.add(s.id)) {
                        dedupedKitchen.add(s);
                    }
                }

                logger.persist();
                final List<Status> finalKitchen = dedupedKitchen;
                final String finalNextPageMaxID = nextPageMaxID;
                final boolean finalHasMore = hasMoreItems;
                final Map<String, Double> finalScoreMap = scoreMap;

                FeedResult result = new FeedResult(finalKitchen, finalNextPageMaxID, finalHasMore, finalScoreMap);
                if (BuildConfig.DEBUG && isTimeWindowFastPath) {
                    Log.d(TAG, "FEED_AUDIT: fast path: returning first " + finalKitchen.size() + " items, recipe_id=" + recipe.id + ", scope=" + recipe.pantry.scope + ", time_window_hours=" + recipe.pantry.timeWindowHours);
                }
                postToUi(() -> callback.onCompleteWithResult(result));

                if (isTimeWindowFastPath) {
                    scheduleBackgroundFullWindowFetch(recipe, callback, count);
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                logDebug("Feed processing interrupted");
            } catch (Exception e) {
                if (!taskCancelled.get()) {
                    logError("Error processing feed", e);
                    logger.logError(e.toString());
                    postToUi(() -> callback.onError(e));
                }
            } finally {
                try {
                    logger.close();
                } catch (java.io.IOException ignored) {
                }
            }
        });
        currentTask.set(taskFuture);
    }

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

    /**
     * Schedules a background task to fetch the full time window via pagination (page by page,
     * like the algorithmic timeline), stopping when the oldest post in a page is before the
     * window boundary. Uses content (original) createdAt for the boundary, ignoring boost time.
     * Then runs Diet/Kitchen and notifies via onTimelineCacheUpdated. Cancellable via cancel() or new processFeed.
     */
    private void scheduleBackgroundFullWindowFetch(FeedRecipe recipe, FeedEngineCallback callback, int count) {
        AtomicBoolean backgroundCancelled = new AtomicBoolean(false);
        backgroundCancelledRef.set(backgroundCancelled);

        Future<?> future = executor.submit(() -> {
            if (BuildConfig.DEBUG) {
                Log.d(TAG, "FEED_AUDIT: background full-window fetch started for recipe_id=" + recipe.id);
            }
            FeedDecisionLogger bgLogger = createLogger(recipe.id);
            try {
                if (backgroundCancelled.get()) {
                    if (BuildConfig.DEBUG) {
                        Log.d(TAG, "FEED_AUDIT: background full-window fetch cancelled (before pantry)");
                    }
                    return;
                }
                bgLogger.startPantry();
                List<Status> pantry;
                FeedRecipe.PantryConfig config = recipe.pantry;
                boolean isFederatedLocalTimeWindow = config.timeWindowHours != null
                        && ("federated".equals(config.scope) || "local".equals(config.scope));
                if (isFederatedLocalTimeWindow) {
                    // Paginate backwards page by page; after each page append cache to timeline (diet/kitchen + onTimelineCacheUpdated).
                    java.time.Instant cutoff = java.time.Instant.now().minus(config.timeWindowHours, java.time.temporal.ChronoUnit.HOURS);
                    if (BuildConfig.DEBUG) {
                        Log.d(TAG, "FEED_AUDIT: background full-window paginating until window scope=" + config.scope + " windowHours=" + config.timeWindowHours);
                    }
                    Consumer<List<Status>> onAfterEachPage = (accumulator) -> {
                        if (backgroundCancelled.get()) return;
                        List<Status> filtered = new ArrayList<>(accumulator);
                        filtered.removeIf(s -> {
                            Status c = s.reblog != null ? s.reblog : s;
                            return c == null || c.createdAt == null || c.createdAt.isBefore(cutoff);
                        });
                        if (filtered.isEmpty()) return;
                        List<Status> diet = applyDiet(filtered, recipe.diet, bgLogger);
                        if (recipe.pantry.networkReach != null && recipe.pantry.networkReach.enabled) {
                            diet = applyNetworkReachFilter(diet, recipe.pantry.networkReach, bgLogger);
                        }
                        KitchenResult kr = applyKitchen(diet, recipe.kitchen, bgLogger, TrendAnalyzer.ServerTrendContext.EMPTY);
                        List<Status> kitchen = kr.items;
                        List<Status> deduped = new ArrayList<>();
                        Set<String> seen = new LinkedHashSet<>();
                        for (Status s : kitchen) {
                            if (s != null && s.id != null && seen.add(s.id)) deduped.add(s);
                        }
                        FeedResult feedResult = new FeedResult(deduped, findOldestStatusId(deduped), false, kr.scoreMap);
                        if (BuildConfig.DEBUG) {
                            Log.d(TAG, "FEED_AUDIT: background full-window page update, notifying cache items=" + deduped.size());
                        }
                        postToUi(() -> callback.onTimelineCacheUpdated(feedResult));
                    };
                    int maxPages = maxPagesForTimeWindow(config.timeWindowHours);
                    CacheWindowResult timeWindowResult = fetchFederatedOrLocalWithTimeWindow(config, PUBLIC_TIMELINE_PAGE_SIZE, cutoff, backgroundCancelled, maxPages, onAfterEachPage);
                    pantry = timeWindowResult.items;
                    if (backgroundCancelled.get()) {
                        if (BuildConfig.DEBUG) {
                            Log.d(TAG, "FEED_AUDIT: background full-window fetch cancelled (after pantry)");
                        }
                        return;
                    }
                    List<Status> inWindow = new ArrayList<>(timeWindowResult.items);
                    inWindow.removeIf(s -> {
                        Status c = s.reblog != null ? s.reblog : s;
                        return c == null || c.createdAt == null || c.createdAt.isBefore(cutoff);
                    });
                    String[] oldestInWindow = oldestIdAndTimestampFromList(inWindow);
                    String oldestTsForLog = (oldestInWindow != null && oldestInWindow.length > 1 && oldestInWindow[1] != null)
                            ? oldestInWindow[1] : timeWindowResult.oldestPostTimestamp;
                    bgLogger.setPantryCacheWindow(config.timeWindowHours, timeWindowResult.completedByCutoff, timeWindowResult.stoppedReason, timeWindowResult.pagesFetched, oldestTsForLog);
                    if (BuildConfig.DEBUG) {
                        Log.d(TAG, "FEED_AUDIT: background full-window fetch completed, pantry=" + pantry.size() + " (timeline updated per page)");
                    }
                    bgLogger.persist();
                    return;
                } else {
                    pantry = fetchPantry(recipe.pantry, recipe.kitchen, null, count, bgLogger, backgroundCancelled, null);
                }
                if (backgroundCancelled.get()) {
                    if (BuildConfig.DEBUG) {
                        Log.d(TAG, "FEED_AUDIT: background full-window fetch cancelled (after pantry)");
                    }
                    return;
                }
                bgLogger.startDiet();
                bgLogger.setDietInputCount(pantry.size());
                List<Status> diet = applyDiet(pantry, recipe.diet, bgLogger);
                if (recipe.pantry.networkReach != null && recipe.pantry.networkReach.enabled) {
                    diet = applyNetworkReachFilter(diet, recipe.pantry.networkReach, bgLogger);
                }
                bgLogger.setDietOutputCount(diet.size());
                bgLogger.endDiet();
                if (backgroundCancelled.get()) return;
                bgLogger.startKitchen();
                bgLogger.setKitchenInputCount(diet.size());
                KitchenResult kitchenResult = applyKitchen(diet, recipe.kitchen, bgLogger, TrendAnalyzer.ServerTrendContext.EMPTY);
                List<Status> kitchen = kitchenResult.items;
                bgLogger.setKitchenOutputCount(kitchen.size());
                bgLogger.endKitchen();
                bgLogger.persist();

                List<Status> deduped = new ArrayList<>();
                Set<String> seen = new LinkedHashSet<>();
                for (Status s : kitchen) {
                    if (s != null && s.id != null && seen.add(s.id)) {
                        deduped.add(s);
                    }
                }
                String nextMaxId = findOldestStatusId(deduped);
                FeedResult fullResult = new FeedResult(deduped, nextMaxId, false, kitchenResult.scoreMap);

                if (BuildConfig.DEBUG) {
                    Log.d(TAG, "FEED_AUDIT: background full-window fetch completed, pantry=" + pantry.size() + ", kitchen=" + deduped.size() + ", notifying cache updated");
                }
                final FeedResult resultToSend = fullResult;
                postToUi(() -> {
                    if (BuildConfig.DEBUG) {
                        Log.d(TAG, "FEED_AUDIT: invoking onTimelineCacheUpdated, items=" + resultToSend.items.size());
                    }
                    callback.onTimelineCacheUpdated(resultToSend);
                });
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                if (BuildConfig.DEBUG) {
                    Log.d(TAG, "FEED_AUDIT: background full-window fetch cancelled (interrupted)");
                }
            } catch (Exception e) {
                if (!backgroundCancelled.get()) {
                    logError("Background full-window fetch error", e);
                    bgLogger.logError(e.toString());
                    postToUi(() -> callback.onError(e));
                }
            } finally {
                try {
                    bgLogger.close();
                } catch (java.io.IOException ignored) {
                }
                backgroundFullWindowTask.compareAndSet(future, null);
            }
        });
        backgroundFullWindowTask.set(future);
        if (BuildConfig.DEBUG) {
            Log.d(TAG, "FEED_AUDIT: background full-window fetch submitted for recipe_id=" + recipe.id);
        }
    }

    @Override
    public void cancel() {
        Future<?> task = currentTask.getAndSet(null);
        if (task != null) {
            task.cancel(true);
        }
        Future<?> bgTask = backgroundFullWindowTask.getAndSet(null);
        if (bgTask != null) {
            bgTask.cancel(true);
            AtomicBoolean bgCancelled = backgroundCancelledRef.getAndSet(null);
            if (bgCancelled != null) {
                bgCancelled.set(true);
            }
        }
        Future<TrendAnalyzer.ServerTrendContext> trendTask = currentTrendTask.getAndSet(null);
        if (trendTask != null) {
            trendTask.cancel(true);
        }
    }

    @Override
    public void shutdown() {
        cancel();
        trendExecutor.shutdownNow();
        moreLikeThisExecutor.shutdownNow();
        executor.shutdownNow();
    }

    @Override
    public NetworkReachCalculator getNetworkReachCalculator() {
        return networkReachCalculator;
    }

    protected void reportStage(Stage stage, List<Status> data, FeedEngineCallback callback) {
        postToUi(() -> callback.onStageComplete(stage, data));
    }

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

    protected List<Status> fetchPantry(FeedRecipe.PantryConfig config, FeedRecipe.KitchenConfig kitchenConfig,
            String maxId, int count, FeedDecisionLogger logger, AtomicBoolean taskCancelled,
            Integer timeWindowMaxPages) throws InterruptedException {
        boolean useCacheWindow = config.timeWindowHours != null && maxId == null && "home".equals(config.scope);
        if (useCacheWindow) {
            return fetchPantryFromCacheWindow(config, logger, taskCancelled);
        }

        int effectiveCount = count;
        boolean useFederatedLocalTimeWindow = maxId == null && config.timeWindowHours != null
                && ("federated".equals(config.scope) || "local".equals(config.scope));

        List<Status> scopeResults = new CopyOnWriteArrayList<>();
        List<Status> hashtagResults = new CopyOnWriteArrayList<>();
        List<Status> moreLikeThisResults = new CopyOnWriteArrayList<>();

        List<MastodonAPIRequest<?>> activeRequests = Collections.synchronizedList(new ArrayList<>());
        AtomicBoolean isTimedOut = new AtomicBoolean(false);

        int maxParallelHashtags = useFederatedLocalTimeWindow ? 1 : 3;
        int hashtagCount = (config.hashtagsInclude != null) ? Math.min(config.hashtagsInclude.size(), maxParallelHashtags) : 0;
        int totalTasks = 1 + hashtagCount;

        CountDownLatch latch = new CountDownLatch(totalTasks);

        if (BuildConfig.DEBUG) {
            Log.d(TAG, "FEED_AUDIT: parallel pantry started scope=" + config.scope
                    + " totalTasks=" + totalTasks + " (scope=1, hashtags=" + hashtagCount + ")"
                    + " useFederatedLocalTimeWindow=" + useFederatedLocalTimeWindow);
        }

        final CacheWindowResult[] fedTimeWindowHolder = new CacheWindowResult[1];
        if (useFederatedLocalTimeWindow) {
            int maxPages = timeWindowMaxPages != null ? timeWindowMaxPages : maxPagesForTimeWindow(config.timeWindowHours);
            Instant cutoff = Instant.now().minus(config.timeWindowHours, ChronoUnit.HOURS);
            if (BuildConfig.DEBUG) {
                Log.d(TAG, "FEED_AUDIT: parallel pantry submitted federated/local time-window maxPages=" + maxPages + " windowHours=" + config.timeWindowHours);
            }
            trendExecutor.submit(() -> {
                try {
                    CacheWindowResult result = fetchFederatedOrLocalWithTimeWindow(config, PUBLIC_TIMELINE_PAGE_SIZE, cutoff, taskCancelled, maxPages, null);
                    scopeResults.addAll(result.items);
                    fedTimeWindowHolder[0] = result;
                    if (BuildConfig.DEBUG) {
                        Log.d(TAG, "FEED_AUDIT: parallel pantry federated/local task done items=" + result.items.size());
                    }
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    if (BuildConfig.DEBUG) Log.d(TAG, "FEED_AUDIT: parallel pantry federated/local task cancelled");
                } finally {
                    latch.countDown();
                }
            });
        } else {
            MastodonAPIRequest<?> scopeReq = fetchScope(config, maxId, null, effectiveCount, scopeResults, latch, isTimedOut, false, activeRequests);
            if (scopeReq != null)
                activeRequests.add(scopeReq);
        }

        if (hashtagCount > 0 && maxId == null) {
            for (int i = 0; i < hashtagCount; i++) {
                String tag = config.hashtagsInclude.get(i);
                if (BuildConfig.DEBUG) {
                    Log.d(TAG, "FEED_AUDIT: parallel pantry hashtag fetch started tag=" + tag + " index=" + i);
                }
                MastodonAPIRequest<?> tagReq = fetchHashtag(tag, null, count, hashtagResults,
                        latch, isTimedOut);
                if (tagReq != null)
                    activeRequests.add(tagReq);
            }
        } else {
            for (int i = 0; i < hashtagCount; i++) {
                latch.countDown();
            }
        }

        if (maxId == null && kitchenConfig != null) {
            List<String> hashtags = (kitchenConfig.activeFocusHashtags != null) ? kitchenConfig.activeFocusHashtags : Collections.emptyList();
            List<String> keywords = (kitchenConfig.activeFocusKeywords != null) ? kitchenConfig.activeFocusKeywords : Collections.emptyList();
            if (!hashtags.isEmpty() || !keywords.isEmpty()) {
                if (BuildConfig.DEBUG) {
                    Log.d(TAG, "FEED_AUDIT: parallel pantry moreLikeThis search started (sync before latch)");
                }
                try {
                    List<Status> moreLikeThis = fetchMoreLikeThisSearch(kitchenConfig, logger, taskCancelled);
                    moreLikeThisResults.addAll(moreLikeThis);
                    logWithTrace("More Like This search returned " + moreLikeThis.size() + " statuses");
                    if (BuildConfig.DEBUG) {
                        Log.d(TAG, "FEED_AUDIT: parallel pantry moreLikeThis done items=" + moreLikeThis.size());
                    }
                } catch (InterruptedException e) {
                    logWithTrace("More Like This search was cancelled");
                    if (BuildConfig.DEBUG) Log.d(TAG, "FEED_AUDIT: parallel pantry moreLikeThis cancelled");
                } catch (Exception e) {
                    logWarning("More Like This search failed (continuing with feed normal): " + e.getMessage());
                    if (BuildConfig.DEBUG) Log.d(TAG, "FEED_AUDIT: parallel pantry moreLikeThis error: " + e.getMessage());
                    if (logger != null) {
                        logger.logFallback("More Like This search exception: " + e.toString());
                    }
                }
            }
        }

        long timeoutSeconds = 30L + (hashtagCount * 10L);
        logWithTrace("Waiting for pantry latch. Timeout: " + timeoutSeconds + "s");
        if (BuildConfig.DEBUG) {
            Log.d(TAG, "FEED_AUDIT: parallel pantry awaiting latch totalTasks=" + totalTasks + " timeoutSec=" + timeoutSeconds);
        }
        boolean completed = latch.await(timeoutSeconds, TimeUnit.SECONDS);
        logWithTrace("Pantry latch wait completed. Success: " + completed);
        if (BuildConfig.DEBUG) {
            Log.d(TAG, "FEED_AUDIT: parallel pantry done scope=" + scopeResults.size()
                    + " hashtags=" + hashtagResults.size() + " moreLikeThis=" + moreLikeThisResults.size()
                    + " completed=" + completed + " cancelled=" + taskCancelled.get());
        }

        if (!completed || taskCancelled.get() || Thread.currentThread().isInterrupted()) {
            if (!completed)
                isTimedOut.set(true);
            Log.w(TAG, String.format(
                    "Pantry fetch stopped (timeout=%b, cancelled=%b). Tasks completed: %d/%d. Fetched scope: %d, tags: %d, moreLikeThis: %d",
                    isTimedOut.get(), taskCancelled.get(), totalTasks - (int) latch.getCount(), totalTasks,
                    scopeResults.size(),
                    hashtagResults.size(), moreLikeThisResults.size()));

            synchronized (activeRequests) {
                for (MastodonAPIRequest<?> req : activeRequests) {
                    try {
                        req.cancel();
                    } catch (Exception e) {
                        Log.w(TAG, "Error cancelling request", e);
                    }
                }
            }

            if (taskCancelled.get() || Thread.currentThread().isInterrupted()) {
                throw new InterruptedException("Pantry fetch cancelled");
            }
        }

        int fetchedCount = scopeResults.size() + hashtagResults.size() + moreLikeThisResults.size();

        Set<String> excludeSet = normalizeHashtagList(config.hashtagsExclude);
        Set<String> includeSet = normalizeHashtagList(config.hashtagsInclude);

        List<Status> filteredScopeResults = new ArrayList<>();

        for (Status s : scopeResults) {
            if (FeedChefUtils.hasMatchingHashtag(s, excludeSet)) {
                continue;
            }

            if (!includeSet.isEmpty()) {
                if (FeedChefUtils.hasMatchingHashtag(s, includeSet)) {
                    filteredScopeResults.add(s);
                }
            } else {
                filteredScopeResults.add(s);
            }
        }

        LinkedHashSet<String> seenIds = new LinkedHashSet<>();
        List<Status> unique = new ArrayList<>();

        for (Status s : moreLikeThisResults) {
            if (FeedChefUtils.hasMatchingHashtag(s, excludeSet)) {
                continue;
            }

            if (seenIds.add(s.id)) {
                unique.add(s);
            }
        }

        for (Status s : hashtagResults) {
            if (FeedChefUtils.hasMatchingHashtag(s, excludeSet)) {
                continue;
            }

            if (seenIds.add(s.id)) {
                unique.add(s);
            }
        }

        for (Status s : filteredScopeResults) {
            if (seenIds.add(s.id)) {
                unique.add(s);
            }
        }

        if (maxId == null && config.timeWindowHours != null && ("federated".equals(config.scope) || "local".equals(config.scope))) {
            java.time.Instant cutoff = java.time.Instant.now().minus(config.timeWindowHours, java.time.temporal.ChronoUnit.HOURS);
            unique.removeIf(s -> {
                Status content = s.reblog != null ? s.reblog : s;
                return content.createdAt == null || content.createdAt.isBefore(cutoff);
            });
            if (fedTimeWindowHolder[0] != null) {
                CacheWindowResult r = fedTimeWindowHolder[0];
                String[] oldestInWindow = oldestIdAndTimestampFromList(unique);
                String oldestTsForLog = (oldestInWindow != null && oldestInWindow.length > 1 && oldestInWindow[1] != null)
                        ? oldestInWindow[1] : r.oldestPostTimestamp;
                logger.setPantryCacheWindow(config.timeWindowHours, r.completedByCutoff, r.stoppedReason, r.pagesFetched, oldestTsForLog);
            } else {
                logger.setPantryCacheWindow(config.timeWindowHours, null, null, null, null);
            }
            logWithTrace("Pantry time window (federated/local): " + config.timeWindowHours + "h, posts after filter: " + unique.size());
        }

        int deduplicatedCount = unique.size();

        if (unique.isEmpty() && !scopeResults.isEmpty() && hashtagResults.isEmpty()) {
            Log.w(TAG, String.format("Hashtag filter removed all %d scope posts. Required hashtags: %s",
                    scopeResults.size(), config.hashtagsInclude));
        }

        Boolean hasMore = (totalTasks == 1 && effectiveCount > 0 && scopeResults.size() >= effectiveCount) ? Boolean.TRUE : null;
        logger.setPantryLatchFlags(completed, isTimedOut.get(), taskCancelled.get(), hasMore);
        logger.endPantry(fetchedCount, deduplicatedCount, unique.size());
        return unique;
    }

    protected List<Status> fetchPantryNewer(FeedRecipe.PantryConfig config, String sinceId, int count,
            FeedDecisionLogger logger, AtomicBoolean taskCancelled) throws InterruptedException {
        if (BuildConfig.DEBUG) {
            Log.d(TAG, "FEED_AUDIT: pantry newer started scope=" + config.scope + " sinceId=" + sinceId + " count=" + count);
        }
        List<Status> scopeResults = new CopyOnWriteArrayList<>();
        CountDownLatch latch = new CountDownLatch(1);
        AtomicBoolean timedOut = new AtomicBoolean(false);

        fetchScope(config, null, sinceId, count, scopeResults, latch, timedOut, true, null);

        boolean completed = latch.await(30, TimeUnit.SECONDS);
        if (!completed || taskCancelled.get() || Thread.currentThread().isInterrupted()) {
            if (taskCancelled.get() || Thread.currentThread().isInterrupted()) {
                throw new InterruptedException("Pantry newer fetch cancelled");
            }
            return Collections.emptyList();
        }

        // CopyOnWriteArrayList does not support removeIf (iterator is read-only). Use a mutable copy for filtering.
        List<Status> toFilter = new ArrayList<>(scopeResults);

        // Keep window strict: newer fetch still respects recipe's configured time window.
        if (config.timeWindowHours != null) {
            Instant cutoff = Instant.now().minus(config.timeWindowHours, ChronoUnit.HOURS);
            toFilter.removeIf(s -> {
                Status content = s.reblog != null ? s.reblog : s;
                return content.createdAt == null || content.createdAt.isBefore(cutoff);
            });
            logger.setPantryCacheWindow(config.timeWindowHours, null, null, null, null);
        }

        Set<String> excludeSet = normalizeHashtagList(config.hashtagsExclude);
        Set<String> includeSet = normalizeHashtagList(config.hashtagsInclude);
        LinkedHashSet<String> seen = new LinkedHashSet<>();
        List<Status> unique = new ArrayList<>();
        for (Status s : toFilter) {
            if (FeedChefUtils.hasMatchingHashtag(s, excludeSet)) continue;
            if (!includeSet.isEmpty() && !FeedChefUtils.hasMatchingHashtag(s, includeSet)) continue;
            if (s != null && s.id != null && seen.add(s.id)) {
                unique.add(s);
            }
        }
        if (BuildConfig.DEBUG) {
            Log.d(TAG, "FEED_AUDIT: pantry newer done scopeResults=" + toFilter.size() + " unique=" + unique.size());
        }
        return unique;
    }

    private List<Status> fetchPantryFromCacheWindow(FeedRecipe.PantryConfig config, FeedDecisionLogger logger,
            AtomicBoolean taskCancelled) throws InterruptedException {
        CountDownLatch latch = new CountDownLatch(1);
        final CacheWindowResult[] holder = new CacheWindowResult[1];
        final ErrorResponse[] errHolder = new ErrorResponse[1];

        LocalPostRepository repo = new LocalPostRepository();
        repo.getRecentPostsWithMetadata(accountID, config.timeWindowHours, new Callback<CacheWindowResult>() {
            @Override
            public void onSuccess(CacheWindowResult result) {
                holder[0] = result;
                latch.countDown();
            }

            @Override
            public void onError(ErrorResponse error) {
                errHolder[0] = error;
                latch.countDown();
            }
        });

        boolean completed = latch.await(60, TimeUnit.SECONDS);
        if (taskCancelled.get() || Thread.currentThread().isInterrupted()) {
            throw new InterruptedException("Pantry fetch cancelled");
        }

        if (holder[0] == null) {
            logger.setPantryCacheWindow(config.timeWindowHours, false, errHolder[0] != null ? "error" : "empty_page",
                    0, null);
            logger.setPantryLatchFlags(completed, !completed, false, null);
            logger.endPantry(0, 0, 0);
            return Collections.emptyList();
        }

        Set<String> excludeSet = normalizeHashtagList(config.hashtagsExclude);
        Set<String> includeSet = normalizeHashtagList(config.hashtagsInclude);
        List<Status> filtered = new ArrayList<>();
        for (Status s : holder[0].items) {
            if (FeedChefUtils.hasMatchingHashtag(s, excludeSet)) continue;
            if (!includeSet.isEmpty()) {
                if (FeedChefUtils.hasMatchingHashtag(s, includeSet)) filtered.add(s);
            } else {
                filtered.add(s);
            }
        }

        logger.setPantryCacheWindow(config.timeWindowHours, holder[0].completedByCutoff, holder[0].stoppedReason,
                holder[0].pagesFetched, holder[0].oldestPostTimestamp);
        logger.setPantryLatchFlags(true, false, false, null);
        logger.endPantry(holder[0].items.size(), filtered.size(), filtered.size());
        return filtered;
    }

    /**
     * Returns [id, createdAt] of the chronologically oldest status in the list (by content createdAt). Skips nulls.
     */
    private static String[] oldestIdAndTimestampFromList(List<Status> statuses) {
        Status oldest = null;
        for (Status s : statuses) {
            if (s == null) continue;
            Status c = s.reblog != null ? s.reblog : s;
            if (c == null || c.createdAt == null) continue;
            if (oldest == null) {
                oldest = s;
            } else {
                Instant oldTs = (oldest.reblog != null ? oldest.reblog : oldest).createdAt;
                if (c.createdAt.isBefore(oldTs)) oldest = s;
            }
        }
        if (oldest == null) return new String[]{null, null};
        Instant ts = (oldest.reblog != null ? oldest.reblog : oldest).createdAt;
        return new String[]{oldest.id, ts != null ? ts.toString() : null};
    }

    /**
     * Fetches public timeline (federated or local) by paginating backwards page by page.
     * <p>
     * <strong>Primary stop condition (time-based):</strong> Inspect the last item's {@code created_at} in each page.
     * If it is before or equal to the cutoff, stop ({@code hit_cutoff}). No fixed page count is required for
     * correctness — the loop is driven by the time boundary. A high {@code maxPages} is only a safety cap to avoid
     * runaway if the API never returns empty or never crosses the cutoff.
     * <p>
     * Uses the original post's createdAt (content = reblog != null ? reblog : status) for the boundary, ignoring boost time.
     * The public timeline API may return posts in non-strictly chronological order; callers apply a time filter
     * (removeIf before display) and use the oldest timestamp from the filtered list for the decision log.
     *
     * @param maxPages safety cap on iterations; typically from {@link #maxPagesForTimeWindow(int)}. Primary stop is time-based.
     * @param onAfterEachPage if non-null, invoked after each page with the accumulated list so far (caller can append to timeline).
     */
    private CacheWindowResult fetchFederatedOrLocalWithTimeWindow(FeedRecipe.PantryConfig config, int pageSize,
            Instant cutoff, AtomicBoolean taskCancelled, int maxPages, Consumer<List<Status>> onAfterEachPage) throws InterruptedException {
        List<Status> accumulator = new ArrayList<>();
        Set<String> seenIds = new LinkedHashSet<>();
        String pageMaxId = null;
        final long timeoutPerPageSeconds = 30L;
        final int pageLimit = maxPages > 0 ? maxPages : MAX_PAGES_CAP;
        String stoppedReason = "max_pages";
        int pagesFetched = 0;
        final String sinceIdSnowflake = toSnowflakeSinceId(cutoff);

        if (BuildConfig.DEBUG) {
            Log.d(TAG, "FEED_AUDIT: time-window fetch started scope=" + config.scope + " maxPages=" + pageLimit + " pageSize=" + pageSize);
        }

        for (int page = 0; page < pageLimit; page++) {
            if (taskCancelled.get() || Thread.currentThread().isInterrupted()) {
                throw new InterruptedException("Pantry fetch cancelled");
            }

            final int pageIndex = page;
            final List<Status> pageHolder = new ArrayList<>();
            boolean pageFetched = false;

            if (BuildConfig.DEBUG) {
                Log.d(TAG, "FEED_AUDIT: time-window page fetch page=" + pageIndex + " maxId=" + (pageMaxId != null ? pageMaxId : "null"));
            }

            for (int attempt = 0; attempt <= MAX_RETRY_ATTEMPTS && !pageFetched; attempt++) {
                final CountDownLatch latch = new CountDownLatch(1);
                final List<Status> attemptItems = new ArrayList<>();
                final ErrorResponse[] errorHolder = new ErrorResponse[1];

                Callback<List<Status>> cb = new Callback<>() {
                    @Override
                    public void onSuccess(List<Status> items) {
                        if (items != null) {
                            attemptItems.addAll(items);
                        }
                        latch.countDown();
                    }

                    @Override
                    public void onError(ErrorResponse error) {
                        errorHolder[0] = error;
                        Log.w(TAG, "fetchFederatedOrLocalWithTimeWindow page " + pageIndex + " error: " + error);
                        if (BuildConfig.DEBUG) {
                            Log.d(TAG, "FEED_AUDIT: time-window page error page=" + pageIndex + " error=" + error);
                        }
                        latch.countDown();
                    }
                };

                fetchOnePublicTimelinePage(config, pageMaxId, pageSize, sinceIdSnowflake, cb);

                boolean completed = latch.await(timeoutPerPageSeconds, TimeUnit.SECONDS);
                if (!completed) {
                    Log.w(TAG, "fetchFederatedOrLocalWithTimeWindow page " + pageIndex + " timed out");
                    if (BuildConfig.DEBUG) Log.d(TAG, "FEED_AUDIT: time-window page timeout page=" + pageIndex);
                    stoppedReason = "timeout";
                    pagesFetched = page;
                    break;
                }
                if (errorHolder[0] != null) {
                    if (shouldRetryForRateLimit(errorHolder[0]) && attempt < MAX_RETRY_ATTEMPTS) {
                        long delay = computeRetryDelayMs(attempt + 1);
                        Log.w(TAG, "retrying page " + pageIndex + " due to rate limit in " + delay + "ms");
                        if (BuildConfig.DEBUG) {
                            Log.d(TAG, "FEED_AUDIT: time-window page retry page=" + pageIndex + " attempt=" + (attempt + 1) + " delayMs=" + delay);
                        }
                        Thread.sleep(delay);
                        continue;
                    }
                    if (BuildConfig.DEBUG) Log.d(TAG, "FEED_AUDIT: time-window page abort page=" + pageIndex + " (error, no retry)");
                    stoppedReason = "error";
                    pagesFetched = page;
                    break;
                }
                pageHolder.addAll(attemptItems);
                pageFetched = true;
            }

            if (!pageFetched) {
                break;
            }

            if (pageHolder.isEmpty()) {
                if (BuildConfig.DEBUG) Log.d(TAG, "FEED_AUDIT: time-window page empty page=" + pageIndex + " stopping");
                stoppedReason = "empty_page";
                pagesFetched = page + 1;
                break;
            }

            if (BuildConfig.DEBUG) {
                Log.d(TAG, "FEED_AUDIT: time-window page done page=" + pageIndex + " items=" + pageHolder.size());
            }

            for (Status s : pageHolder) {
                if (s != null && s.id != null && seenIds.add(s.id)) {
                    accumulator.add(s);
                }
            }
            if (onAfterEachPage != null) {
                onAfterEachPage.accept(new ArrayList<>(accumulator));
            }
            // Primary stop: time-based. Scan the whole page for the chronologically oldest item (API may return non-strictly chronological order).
            Status oldestInPage = null;
            Instant oldestCreatedAt = null;
            for (Status s : pageHolder) {
                if (s == null) continue;
                Status content = s.reblog != null ? s.reblog : s;
                if (content == null || content.createdAt == null) continue;
                if (oldestInPage == null || content.createdAt.isBefore(oldestCreatedAt)) {
                    oldestInPage = s;
                    oldestCreatedAt = content.createdAt;
                }
            }
            // Only stop when we have a non-null createdAt before cutoff; if all null, continue to next page
            if (oldestCreatedAt != null && !oldestCreatedAt.isAfter(cutoff)) {
                if (BuildConfig.DEBUG) Log.d(TAG, "FEED_AUDIT: time-window reached cutoff page=" + pageIndex + " stopping (oldestInPageTimestamp=" + oldestCreatedAt + ")");
                stoppedReason = "hit_cutoff";
                pagesFetched = page + 1;
                break;
            }
            if (oldestInPage != null) {
                pageMaxId = oldestInPage.id;
            } else {
                // Fallback: all createdAt were null; use last item with non-null id so we advance pagination
                for (int i = pageHolder.size() - 1; i >= 0; i--) {
                    Status s = pageHolder.get(i);
                    if (s != null && s.id != null) {
                        pageMaxId = s.id;
                        break;
                    }
                }
            }
        }

        if (stoppedReason.equals("max_pages")) {
            pagesFetched = pageLimit;
        }
        // Oldest from raw accumulator; callers use oldest from time-filtered list for decision log.
        String[] oldest = oldestIdAndTimestampFromList(accumulator);
        boolean completedByCutoff = "hit_cutoff".equals(stoppedReason);
        if (BuildConfig.DEBUG) {
            Log.d(TAG, "FEED_AUDIT: time-window fetch finished totalItems=" + accumulator.size()
                    + " completedByCutoff=" + completedByCutoff + " stoppedReason=" + stoppedReason
                    + " pagesFetched=" + pagesFetched + " oldestPostTimestamp=" + oldest[1]);
        }
        return new CacheWindowResult(accumulator, completedByCutoff, stoppedReason, pagesFetched,
                oldest[0], oldest[1], false);
    }

    /**
     * Fetches one page of the public timeline (federated or local). Overridable for tests.
     * @param sinceId optional Snowflake-style lower bound (e.g. from {@link #toSnowflakeSinceId}); server may filter to id &gt; sinceId.
     */
    protected void fetchOnePublicTimelinePage(FeedRecipe.PantryConfig config, String maxId, int pageSize,
            String sinceId, Callback<List<Status>> callback) {
        MastodonAPIRequest<?> req;
        if ("local".equals(config.scope)) {
            req = new GetPublicTimeline(true, false, maxId, null, pageSize, sinceId, null).setCallback(callback);
        } else {
            req = new GetPublicTimeline(false, false, maxId, null, pageSize, sinceId, null).setCallback(callback);
        }
        req.exec(accountID);
    }

    /** Overload without sinceId for tests; delegates to the 5-arg version with sinceId=null. */
    protected void fetchOnePublicTimelinePage(FeedRecipe.PantryConfig config, String maxId, int pageSize,
            Callback<List<Status>> callback) {
        fetchOnePublicTimelinePage(config, maxId, pageSize, null, callback);
    }

    private MastodonAPIRequest<?> fetchScope(FeedRecipe.PantryConfig config, String maxId, String sinceId, int count,
            List<Status> result, CountDownLatch latch, AtomicBoolean isTimedOut, boolean allowRateLimitRetry,
            List<MastodonAPIRequest<?>> activeRequests) {
        final String scopeLabel = config.scope + (sinceId != null ? ",sinceId" : "") + (maxId != null ? ",maxId" : "");
        Callback<List<Status>> cb = new Callback<>() {
            private int retries = 0;

            @Override
            public void onSuccess(List<Status> items) {
                int size = (items != null) ? items.size() : 0;
                if (!isTimedOut.get() && items != null)
                    result.addAll(items);
                if (BuildConfig.DEBUG) {
                    Log.d(TAG, "FEED_AUDIT: scope fetch success scope=" + scopeLabel + " items=" + size);
                }
                latch.countDown();
            }

            @Override
            public void onError(ErrorResponse error) {
                if (allowRateLimitRetry && shouldRetryForRateLimit(error) && retries < MAX_RETRY_ATTEMPTS) {
                    retries++;
                    final long delay = computeRetryDelayMs(retries);
                    logWarning("Rate-limited on scope fetch, retry " + retries + " in " + delay + "ms");
                    if (BuildConfig.DEBUG) {
                        Log.d(TAG, "FEED_AUDIT: scope fetch retry scope=" + scopeLabel + " attempt=" + retries + " delayMs=" + delay);
                    }
                    executor.submit(() -> {
                        try {
                            Thread.sleep(delay);
                        } catch (InterruptedException e) {
                            Thread.currentThread().interrupt();
                            latch.countDown();
                            return;
                        }
                        MastodonAPIRequest<?> retryReq = createScopeRequest(config, maxId, sinceId, count, this);
                        if (retryReq != null) {
                            if (activeRequests != null) {
                                activeRequests.add(retryReq);
                            }
                            retryReq.exec(accountID);
                        } else {
                            latch.countDown();
                        }
                    });
                    return;
                }
                Log.w(TAG, "Error fetching scope: " + error);
                if (BuildConfig.DEBUG) {
                    Log.d(TAG, "FEED_AUDIT: scope fetch error scope=" + scopeLabel + " error=" + error);
                }
                latch.countDown();
            }
        };

        MastodonAPIRequest<?> req = createScopeRequest(config, maxId, sinceId, count, cb);
        if (req == null) {
            latch.countDown();
        }

        if (req != null) {
            req.exec(accountID);
        }
        return req;
    }

    private MastodonAPIRequest<?> createScopeRequest(FeedRecipe.PantryConfig config, String maxId, String sinceId, int count,
            Callback<List<Status>> cb) {
        return switch (config.scope) {
            case "home" -> new GetHomeTimeline(maxId, null, count, sinceId, null).setCallback(cb);
            case "local" -> new GetPublicTimeline(true, false, maxId, null, count, sinceId, null).setCallback(cb);
            case "federated" -> new GetPublicTimeline(false, false, maxId, null, count, sinceId, null).setCallback(cb);
            case "list" -> config.listId != null
                    ? new GetListTimeline(config.listId, maxId, null, count, sinceId, null).setCallback(cb)
                    : null;
            default -> null;
        };
    }

    private boolean shouldRetryForRateLimit(ErrorResponse error) {
        if (error instanceof MastodonErrorResponse mastodonError) {
            return mastodonError.httpStatus == 429 || mastodonError.httpStatus == 503;
        }
        return false;
    }

    private long computeRetryDelayMs(int attempt) {
        long exponential = RETRY_BASE_DELAY_MS * (1L << Math.max(0, attempt - 1));
        long jitter = ThreadLocalRandom.current().nextLong(0, RETRY_JITTER_MS + 1L);
        return exponential + jitter;
    }

    private MastodonAPIRequest<?> fetchHashtag(String tag, String maxId, int count, List<Status> result,
            CountDownLatch latch, AtomicBoolean isTimedOut) {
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
                        int size = (items != null) ? items.size() : 0;
                        if (!isTimedOut.get() && items != null)
                            result.addAll(items);
                        if (BuildConfig.DEBUG) {
                            Log.d(TAG, "FEED_AUDIT: hashtag fetch success tag=" + normalizedTag + " items=" + size);
                        }
                        latch.countDown();
                    }

                    @Override
                    public void onError(ErrorResponse error) {
                        Log.w(TAG, "Error fetching hashtag " + normalizedTag + ": " + error);
                        if (BuildConfig.DEBUG) {
                            Log.d(TAG, "FEED_AUDIT: hashtag fetch error tag=" + normalizedTag + " error=" + error);
                        }
                        latch.countDown();
                    }
                });

        req.exec(accountID);
        return req;
    }

    private List<Status> fetchMoreLikeThisSearch(FeedRecipe.KitchenConfig config, FeedDecisionLogger logger,
            AtomicBoolean taskCancelled) throws InterruptedException {
        List<String> hashtags = (config.activeFocusHashtags != null) ? config.activeFocusHashtags : Collections.emptyList();
        List<String> keywords = (config.activeFocusKeywords != null) ? config.activeFocusKeywords : Collections.emptyList();

        if (hashtags.isEmpty() && keywords.isEmpty()) {
            logWithTrace("No active focus keywords/hashtags, skipping More Like This search");
            return Collections.emptyList();
        }

        String cacheKey = generateSearchCacheKey(hashtags, keywords);

        synchronized (moreLikeThisCache) {
            CachedSearchResult cached = moreLikeThisCache.get(cacheKey);
            if (cached != null && !cached.isExpired(MORE_LIKE_THIS_CACHE_DURATION_MS)) {
                logWithTrace("Using cached More Like This search results (age: " +
                        (System.currentTimeMillis() - cached.timestamp) + "ms)");
                return new ArrayList<>(cached.results);
            }
        }

        logWithTrace("Fetching More Like This search: hashtags=" + hashtags + ", keywords=" + keywords);

        List<Status> searchResults = new CopyOnWriteArrayList<>();
        List<MastodonAPIRequest<?>> activeRequests = Collections.synchronizedList(new ArrayList<>());
        AtomicBoolean isTimedOut = new AtomicBoolean(false);

        int hashtagSearchCount = Math.min(hashtags.size(), 3);
        int keywordSearchCount = (hashtags.isEmpty() && !keywords.isEmpty()) ? 1 : 0;
        int totalSearches = hashtagSearchCount + keywordSearchCount;

        if (BuildConfig.DEBUG) {
            Log.d(TAG, "FEED_AUDIT: moreLikeThis parallel search started hashtagSearches=" + hashtagSearchCount + " keywordSearches=" + keywordSearchCount);
        }
        
        if (totalSearches == 0) {
            return Collections.emptyList();
        }
        
        CountDownLatch searchLatch = new CountDownLatch(totalSearches);

        // Stagger search requests to reduce 429 (many instances rate-limit search).
        final int SEARCH_STAGGER_MS = 450;

        for (int i = 0; i < hashtagSearchCount; i++) {
            if (i > 0) {
                Thread.sleep(SEARCH_STAGGER_MS);
            }
            String hashtag = hashtags.get(i);
            String query = hashtag.startsWith("#") ? hashtag : "#" + hashtag;

            MastodonAPIRequest<?> req = new GetSearchResults(query, GetSearchResults.Type.STATUSES, false, null, 0, 0)
                    .limit(20)
                    .setCallback(new Callback<SearchResults>() {
                        @Override
                        public void onSuccess(SearchResults results) {
                            int size = (results != null && results.statuses != null) ? results.statuses.size() : 0;
                            if (!isTimedOut.get() && !taskCancelled.get() && results.statuses != null) {
                                searchResults.addAll(results.statuses);
                                logWithTrace("More Like This search by hashtag '" + hashtag + "' returned " + size + " statuses");
                            }
                            if (BuildConfig.DEBUG) {
                                Log.d(TAG, "FEED_AUDIT: moreLikeThis hashtag done tag=" + hashtag + " items=" + size);
                            }
                            searchLatch.countDown();
                        }
                        
                        @Override
                        public void onError(ErrorResponse error) {
                            int statusCode = error instanceof org.joinmastodon.android.api.MastodonErrorResponse ?
                                    ((org.joinmastodon.android.api.MastodonErrorResponse) error).httpStatus : 0;
                            if (statusCode == 429 || statusCode == 503) {
                                logWarning("More Like This search rate limited (429/503) for hashtag '" + hashtag +
                                        "': " + error + ", continuing with feed normal");
                            } else {
                                logWarning("More Like This search failed for hashtag '" + hashtag + "': " + error);
                            }
                            if (BuildConfig.DEBUG) {
                                Log.d(TAG, "FEED_AUDIT: moreLikeThis hashtag error tag=" + hashtag + " error=" + error);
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

        if (keywordSearchCount > 0 && !keywords.isEmpty()) {
            if (hashtagSearchCount > 0) {
                Thread.sleep(SEARCH_STAGGER_MS);
            }
            String topKeyword = keywords.get(0);
            String query = topKeyword;

            MastodonAPIRequest<?> req = new GetSearchResults(query, GetSearchResults.Type.STATUSES, false, null, 0, 0)
                    .limit(20)
                    .setCallback(new Callback<SearchResults>() {
                        @Override
                        public void onSuccess(SearchResults results) {
                            int size = (results != null && results.statuses != null) ? results.statuses.size() : 0;
                            if (!isTimedOut.get() && !taskCancelled.get() && results.statuses != null) {
                                searchResults.addAll(results.statuses);
                                logWithTrace("More Like This search by keyword '" + topKeyword + "' returned " + size + " statuses");
                            }
                            if (BuildConfig.DEBUG) {
                                Log.d(TAG, "FEED_AUDIT: moreLikeThis keyword done keyword=" + topKeyword + " items=" + size);
                            }
                            searchLatch.countDown();
                        }
                        
                        @Override
                        public void onError(ErrorResponse error) {
                            int statusCode = error instanceof org.joinmastodon.android.api.MastodonErrorResponse ?
                                    ((org.joinmastodon.android.api.MastodonErrorResponse) error).httpStatus : 0;
                            if (statusCode == 429 || statusCode == 503) {
                                logWarning("More Like This search rate limited (429/503) for keyword '" + topKeyword +
                                        "': " + error + ", continuing with feed normal");
                            } else {
                                logWarning("More Like This search failed for keyword '" + topKeyword + "': " + error);
                            }
                            if (BuildConfig.DEBUG) {
                                Log.d(TAG, "FEED_AUDIT: moreLikeThis keyword error keyword=" + topKeyword + " error=" + error);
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

        long timeoutSeconds = 15L;
        if (BuildConfig.DEBUG) {
            Log.d(TAG, "FEED_AUDIT: moreLikeThis parallel await timeoutSec=" + timeoutSeconds);
        }
        boolean completed = searchLatch.await(timeoutSeconds, TimeUnit.SECONDS);

        if (!completed || taskCancelled.get() || Thread.currentThread().isInterrupted()) {
            if (!completed) {
                isTimedOut.set(true);
                logWarning("More Like This search timed out after " + timeoutSeconds + "s");
            }
            if (BuildConfig.DEBUG) {
                Log.d(TAG, "FEED_AUDIT: moreLikeThis parallel done completed=" + completed + " cancelled=" + taskCancelled.get() + " rawResults=" + searchResults.size());
            }

            synchronized (activeRequests) {
                for (MastodonAPIRequest<?> req : activeRequests) {
                    try {
                        req.cancel();
                    } catch (Exception e) {
                        Log.w(TAG, "Error cancelling search request", e);
                    }
                }
            }
            
            if (taskCancelled.get() || Thread.currentThread().isInterrupted()) {
                throw new InterruptedException("More Like This search cancelled");
            }

            return Collections.emptyList();
        }

        LinkedHashSet<String> seenIds = new LinkedHashSet<>();
        List<Status> uniqueResults = new ArrayList<>();
        for (Status s : searchResults) {
            if (seenIds.add(s.id)) {
                uniqueResults.add(s);
            }
        }

        if (BuildConfig.DEBUG) {
            Log.d(TAG, "FEED_AUDIT: moreLikeThis parallel done unique=" + uniqueResults.size() + " raw=" + searchResults.size());
        }
        logWithTrace("More Like This search completed: " + uniqueResults.size() + " unique statuses");

        synchronized (moreLikeThisCache) {
            moreLikeThisCache.put(cacheKey, new CachedSearchResult(uniqueResults, System.currentTimeMillis()));
            moreLikeThisCache.entrySet().removeIf(entry -> entry.getValue().isExpired(MORE_LIKE_THIS_CACHE_DURATION_MS * 2));
        }

        return uniqueResults;
    }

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
     * Fetches related posts for a given status (hashtags + TF-IDF keywords), then invokes
     * onSuccess/onError from the background executor. Caller is responsible for posting to the
     * main thread if needed (e.g. ViewModel uses Handler with main looper).
     */
    public void fetchRelatedPostsForStatus(Status status, List<Status> currentFeed,
            Consumer<List<Status>> onSuccess, Consumer<Exception> onError) {
        if (status == null) {
            if (onError != null) {
                onError.accept(new IllegalArgumentException("status must be non-null"));
            }
            return;
        }
        List<Status> feed = (currentFeed != null) ? currentFeed : Collections.emptyList();
        moreLikeThisExecutor.execute(() -> {
            try {
                Status contentStatus = status.getContentStatus();
                List<String> hashtagsList = new ArrayList<>();
                if (contentStatus.tags != null && !contentStatus.tags.isEmpty()) {
                    for (Hashtag tag : contentStatus.tags) {
                        if (tag.name != null && !tag.name.isEmpty()) {
                            hashtagsList.add(tag.name.toLowerCase());
                        }
                    }
                    if (hashtagsList.size() > 3) {
                        hashtagsList = new ArrayList<>(hashtagsList.subList(0, 3));
                    }
                }
                // When feed is empty (e.g. opened from timeline with no context), use the post itself
                // as a single-document corpus so we still get keywords from its text (TF-IDF with one doc).
                List<Status> corpusForKeywords = feed.isEmpty()
                        ? Collections.singletonList(contentStatus)
                        : feed;
                List<String> keywords = extractFocusKeywords(contentStatus, corpusForKeywords, 5);
                FeedRecipe.KitchenConfig config = new FeedRecipe.KitchenConfig();
                config.activeFocusHashtags = hashtagsList.isEmpty() ? null : hashtagsList;
                config.activeFocusKeywords = keywords.isEmpty() ? null : keywords;
                if ((config.activeFocusHashtags == null || config.activeFocusHashtags.isEmpty())
                        && (config.activeFocusKeywords == null || config.activeFocusKeywords.isEmpty())) {
                    if (onSuccess != null) {
                        onSuccess.accept(Collections.emptyList());
                    }
                    return;
                }
                List<Status> results = fetchMoreLikeThisSearch(config, null, new AtomicBoolean(false));
                if (onSuccess != null) {
                    onSuccess.accept(results != null ? results : Collections.emptyList());
                }
            } catch (Exception e) {
                Log.e(TAG, "fetchRelatedPostsForStatus error", e);
                if (onError != null) {
                    onError.accept(e);
                }
            }
        });
    }

    private List<Status> applyDiet(List<Status> input, FeedRecipe.DietConfig config, FeedDecisionLogger logger) {
        List<Status> result = new ArrayList<>();
        for (Status status : input) {
            if (passDiet(status, config, logger)) {
                result.add(status);
            }
        }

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

        if (config.keywordBlocklist != null && !config.keywordBlocklist.isEmpty()) {
            String content = contentStatus.content != null ? contentStatus.content.toLowerCase() : "";
            String spoiler = contentStatus.spoilerText != null ? contentStatus.spoilerText.toLowerCase() : "";

            for (String word : config.keywordBlocklist) {
                String w = word.toLowerCase().trim();
                if (w.isEmpty())
                    continue;

                String pattern = "\\b" + java.util.regex.Pattern.quote(w) + "\\b";
                java.util.regex.Pattern regex = java.util.regex.Pattern.compile(pattern);

                if (regex.matcher(content).find() || regex.matcher(spoiler).find()) {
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

        if (config.hardFilters.mustHaveMedia) {
            if (contentStatus.mediaAttachments == null || contentStatus.mediaAttachments.isEmpty()) {
                logger.logDietDecision(status, "FILTERED", "must_have_media", "no media attachments");
                return false;
            }
        }
        passedChecks.put("must_have_media", config.hardFilters.mustHaveMedia);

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

        if (config.hardFilters.noSensitiveMedia) {
            if (contentStatus.sensitive) {
                logger.logDietDecision(status, "FILTERED", "no_sensitive_media", "is sensitive");
                return false;
            }
        }
        passedChecks.put("no_sensitive_media", config.hardFilters.noSensitiveMedia);

        if (config.hardFilters.minContentLength > 0) {
            String text = contentStatus.getStrippedText();
            if (text == null || text.length() < config.hardFilters.minContentLength) {
                logger.logDietDecision(status, "FILTERED", "min_content_length",
                        "length " + (text == null ? 0 : text.length()) + " < " + config.hardFilters.minContentLength);
                return false;
            }
        }
        passedChecks.put("min_content_length", config.hardFilters.minContentLength);

        if (config.hardFilters.positiveOnly) {
            double sentiment = sentimentAnalyzer.analyzeSentiment(contentStatus);
            if (sentiment < 0.0) {
                logger.logDietDecision(status, "FILTERED", "positive_only", "sentiment " + sentiment + " < 0");
                return false;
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

        boolean cacheReady = networkReachCalculator.isCacheReady();
        boolean hasData = networkReachCalculator.hasCacheData();

        boolean fallbackActive = false;

        if (!cacheReady) {
            logDebug("Network reach cache not ready yet (still loading in background).");
            if (!config.includeUnknown) {
                logDebug("Fallback activated: including unknown posts while cache loads in background");
                fallbackActive = true;
            }
        } else if (!hasData) {
            logDebug("Network reach cache ready but has no data (possible error or empty following).");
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

        boolean includeUnknownDegrees = config.includeUnknown || fallbackActive;

        for (Status status : input) {
            Status contentStatus = status.reblog != null ? status.reblog : status;
            if (contentStatus.account == null || contentStatus.account.id == null) {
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

        if (BuildConfig.DEBUG) Log.i(TAG, String.format(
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
            trendScores = trendAnalyzer.analyzeHybridTrends(input,
                    serverContext != null ? serverContext : TrendAnalyzer.ServerTrendContext.EMPTY);
        }

        final TrendAnalyzer.ServerTrendContext finalServerContext = serverContext != null ? serverContext
                : TrendAnalyzer.ServerTrendContext.EMPTY;

        for (Status s : input) {
            double score = calculateScore(s, config, now, trendScores, finalServerContext, trendingMod, logger);
            scored.add(new StatusWithScore(s, score));
        }

        List<Status> currentList = new ArrayList<>();
        for (StatusWithScore sws : scored) {
            currentList.add(sws.status);
        }

        if (config.modifiers != null) {
            for (FeedRecipe.KitchenConfig.Modifier mod : config.modifiers) {
                if ("similarity_cluster".equals(mod.type)) {
                    currentList = applySimilarityClustering(currentList, mod);
                } else if ("diversity".equals(mod.type)) {
                    currentList = applyDiversity(currentList, mod, logger);
                }
            }
        }

        if (config.modifiers != null) {
            for (FeedRecipe.KitchenConfig.Modifier mod : config.modifiers) {
                if ("heat".equals(mod.type) && mod.percentileThreshold != null) {
                    Map<String, Double> heatLookup = new HashMap<>();
                    for (StatusWithScore sws : scored) {
                        if (sws.status.id != null) {
                            heatLookup.put(sws.status.id, sws.score);
                        }
                    }

                    List<Double> currentScores = new ArrayList<>();
                    for (Status s : currentList) {
                        Double sc = heatLookup.get(s.id);
                        if (sc != null) currentScores.add(sc);
                    }

                    if (currentScores.isEmpty()) continue;

                    Collections.sort(currentScores);
                    int idx = (int) Math.ceil(mod.percentileThreshold / 100.0 * currentScores.size()) - 1;
                    double threshold = currentScores.get(Math.max(0, idx));
                    final double finalThreshold = threshold;

                    int beforeCount = currentList.size();

                    long wouldFilter = currentList.stream()
                            .filter(s -> {
                                Double sc = heatLookup.get(s.id);
                                return sc != null && sc <= finalThreshold;
                            }).count();

                    if (wouldFilter >= beforeCount && beforeCount > 0) {
                        Log.w(TAG, String.format(
                                "KITCHEN heat: P%d threshold=%.2f would filter ALL posts, falling back to < comparison",
                                mod.percentileThreshold, threshold));
                        currentList.removeIf(s -> {
                            Double sc = heatLookup.get(s.id);
                            return sc != null && sc < finalThreshold;
                        });
                    } else {
                        currentList.removeIf(s -> {
                            Double sc = heatLookup.get(s.id);
                            return sc != null && sc <= finalThreshold;
                        });
                    }

                    int afterCount = currentList.size();
                    int filteredCount = beforeCount - afterCount;
                    double filterRate = beforeCount > 0 ? (filteredCount * 100.0 / beforeCount) : 0;

                    if (BuildConfig.DEBUG) Log.i(TAG, String.format(
                            "KITCHEN heat: P%d threshold=%.2f, before=%d, after=%d, filtered=%d (%.1f%%)",
                            mod.percentileThreshold, threshold, beforeCount, afterCount, filteredCount, filterRate));

                    if (logger != null) {
                        logger.logHeatFilter(mod.percentileThreshold, threshold, beforeCount, afterCount);
                    }
                }
            }
        }

        Map<String, Double> scoreMap = new HashMap<>();
        for (StatusWithScore sws : scored) {
            Status content = sws.status.reblog != null ? sws.status.reblog : sws.status;
            if (content.id != null) {
                scoreMap.put(content.id, sws.score);
            }
        }

        final List<Status> finalList;
        if (config.activeFocusKeywords != null && !config.activeFocusKeywords.isEmpty()) {
            logWithTrace("Active focus keywords detected: " + config.activeFocusKeywords);
            finalList = applyRelevanceSort(currentList, config.activeFocusKeywords,
                    config.activeFocusWeights, config.enableFuzzyMatching, logger);
        } else if ("chronological".equals(config.baseSort)) {
            finalList = currentList;
            Collections.sort(finalList, createChronologicalComparator());
        } else {
            finalList = currentList;

            final Map<String, Double> finalTrendScores = trendScores;
            final FeedRecipe.KitchenConfig.Modifier finalTrendingMod = trendingMod;

            Comparator<Status> scoreComp = createScoreComparator(scoreMap, status -> calculateScore(status, config, now,
                    finalTrendScores, finalServerContext, finalTrendingMod, null));
            Collections.sort(finalList, scoreComp.thenComparing(createChronologicalComparator()));
        }

        return new KitchenResult(finalList, scoreMap);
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

    private List<Status> applySimilarityClustering(List<Status> posts, FeedRecipe.KitchenConfig.Modifier mod) {
        if (posts.size() < 10)
            return posts;

        logWithTrace("Starting Similarity Clustering on " + posts.size() + " posts");

        PostSimilarityCalculator simCalc = new PostSimilarityCalculator();
        simCalc.prepare(posts);

        KMeansClustering clustering = new KMeansClustering();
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

            if (allow && mod.diversityDimensions != null
                    && mod.diversityDimensions.contains("instance")) {
                if (s.account != null && s.account.url != null) {
                    try {
                        String host = java.net.URI.create(s.account.url).getHost();
                        if (host != null) {
                            int instCount = instanceCounts.getOrDefault(host, 0);
                            if (instCount >= maxPerDimension) {
                                allow = false;
                            } else {
                                instanceCounts.put(host, instCount + 1);
                            }
                        }
                    } catch (Exception e) {
                    }
                }
            } else if (allow) {
                if (s.account != null && s.account.url != null) {
                    try {
                        String host = java.net.URI.create(s.account.url).getHost();
                        if (host != null) {
                            instanceCounts.put(host, instanceCounts.getOrDefault(host, 0) + 1);
                        }
                    } catch (Exception e) {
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

    private List<Status> applyRelevanceSort(List<Status> posts, List<String> focusKeywords,
            List<Double> focusWeights, boolean enableFuzzy, FeedDecisionLogger logger) {
        if (posts == null || posts.isEmpty() || focusKeywords == null || focusKeywords.isEmpty()) {
            return posts;
        }

        logWithTrace("Applying Relevance Sort with keywords: " + focusKeywords +
                (focusWeights != null ? " weights: " + focusWeights : " (equal weights)"));

        TFIDFCalculator tfidfCalculator = new TFIDFCalculator(synonymDatabase);
        tfidfCalculator.setFuzzyMatchingEnabled(enableFuzzy);
        tfidfCalculator.buildIDFIndex(posts);

        TFIDFCalculator.SparseVector referenceVector = FeedChefUtils.createReferenceVectorFromKeywords(focusKeywords,
                focusWeights);

        Map<String, TFIDFCalculator.SparseVector> feedVectors = new HashMap<>();
        for (Status s : posts) {
            if (s.id != null) {
                Status content = s.reblog != null ? s.reblog : s;
                feedVectors.put(s.id, tfidfCalculator.calculateTFIDFVector(content));
            }
        }

        RelevanceComparator comparator = new RelevanceComparator(referenceVector, feedVectors, tfidfCalculator);

        List<Status> sorted = new ArrayList<>(posts);
        Collections.sort(sorted, comparator.thenComparing(createChronologicalComparator()));

        for (int i = 0; i < Math.min(5, sorted.size()); i++) {
            Status s = sorted.get(i);
            double score = comparator.getScore(s.id);
            logDebug(String.format("RELEVANCE_SORT rank=%d, similarity=%.3f, focus=%s, id=%s",
                    i + 1, score, focusKeywords, s.id));
        }

        return sorted;
    }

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
        double score = (content.favouritesCount * 1.0) + (content.reblogsCount * 2.5) + (content.repliesCount * 1.5);

        DecisionLog.ScoreBreakdown breakdown = new DecisionLog.ScoreBreakdown();
        breakdown.base = score;

        // For "trending" recipes, avoid zeroing old viral posts so a recent low-engagement post doesn't rank first
        boolean hasTrendingModifier = config.modifiers != null
                && config.modifiers.stream().anyMatch(m -> "trending".equals(m.type));

        if (config.modifiers != null) {
            for (FeedRecipe.KitchenConfig.Modifier mod : config.modifiers) {
                if ("freshness".equals(mod.type) && mod.decayMinutes != null && mod.decayMinutes > 0
                        && content.createdAt != null) {
                    long ageMinutes = java.time.temporal.ChronoUnit.MINUTES.between(content.createdAt, now);
                    if (ageMinutes < 0) {
                        breakdown.freshnessFactor = 1.0;
                        if (BuildConfig.DEBUG) Log.v(TAG, String.format("KITCHEN freshness: id=%s age=%d min (future post), factor=1.0",
                                status.id, ageMinutes));
                    } else {
                        double factor = Math.max(0.0, Math.min(1.0, 1.0 - ((double) ageMinutes / mod.decayMinutes)));
                        if (hasTrendingModifier && factor < FRESHNESS_FLOOR_FOR_TRENDING) {
                            factor = FRESHNESS_FLOOR_FOR_TRENDING;
                        }
                        score *= (1.0 - FRESHNESS_BLEND_WEIGHT) + FRESHNESS_BLEND_WEIGHT * factor;
                        breakdown.freshnessFactor = factor;
                        if (BuildConfig.DEBUG) Log.v(TAG, String.format("KITCHEN freshness: id=%s age=%d min, decay=%d min, factor=%.2f",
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
                        if (BuildConfig.DEBUG) Log.v(TAG,
                                String.format("KITCHEN sentiment: id=%s sentiment=%.2f, boost_mult=%.2f, result=%.2f",
                                        status.id, sentiment, validSentimentBoost, boost));
                    } else {
                        if (BuildConfig.DEBUG) Log.v(TAG,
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
                        if (BuildConfig.DEBUG) Log.v(TAG, "KITCHEN trending: id=" + content.id + " is in GLOBAL TRENDING STATUSES. Boosted.");
                    }

                    postTrendScore = validateDouble(postTrendScore, false, 0.0);

                    double threshold = (mod.growthThreshold != null && mod.growthThreshold > 0.0) ? mod.growthThreshold
                            : 0.3;

                    if (postTrendScore >= threshold) {
                        double boost = 1.0 + postTrendScore;
                        score *= boost;

                        breakdown.trendBoost = boost;
                        if (BuildConfig.DEBUG) Log.v(TAG, String.format("KITCHEN trending: id=%s trend_score=%.2f, threshold=%.2f, boost=%.2f",
                                status.id, postTrendScore, threshold, boost));
                    } else {
                        if (BuildConfig.DEBUG) Log.v(TAG, String.format(
                                "KITCHEN trending: id=%s trend_score=%.2f, threshold=%.2f (not boosted, below threshold)",
                                status.id, postTrendScore, threshold));
                    }
                } else if ("trending".equals(mod.type)) {
                    if (BuildConfig.DEBUG) Log.v(TAG, String.format("KITCHEN trending: id=%s (not analyzed: trendScores=%s)",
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

    protected Future<TrendAnalyzer.ServerTrendContext> startServerTrendFetch(FeedRecipe.KitchenConfig config) {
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

        // Check if cache is still valid to prevent rate limiting
        long now = System.currentTimeMillis();
        if (cachedServerTrends != null && (now - cachedServerTrendsTimestamp) < TREND_CACHE_DURATION_MS) {
            Log.d(TAG, "Using cached server trends (age: " + (now - cachedServerTrendsTimestamp) / 1000 + "s)");
            final TrendAnalyzer.ServerTrendContext cached = cachedServerTrends;
            return trendExecutor.submit(() -> cached);
        }

        return trendExecutor.submit(this::fetchServerTrends);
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
                        if (h.name != null)
                            trendingTags.add(h.name.toLowerCase());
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
                        if (s.id != null)
                            trendingStatusIds.add(s.id);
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

        TrendAnalyzer.ServerTrendContext result = new TrendAnalyzer.ServerTrendContext(trendingTags, trendingStatusIds);

        // Cache the result to prevent rate limiting on subsequent calls
        cachedServerTrends = result;
        cachedServerTrendsTimestamp = System.currentTimeMillis();
        Log.d(TAG, "Cached server trends: " + trendingTags.size() + " tags, " + trendingStatusIds.size() + " statuses");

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

    private static class StatusWithScore {
        Status status;
        double score;

        StatusWithScore(Status s, double sc) {
            status = s;
            score = sc;
        }
    }

    private static class KitchenResult {
        final List<Status> items;
        final Map<String, Double> scoreMap;

        KitchenResult(List<Status> items, Map<String, Double> scoreMap) {
            this.items = items;
            this.scoreMap = scoreMap;
        }
    }
}
