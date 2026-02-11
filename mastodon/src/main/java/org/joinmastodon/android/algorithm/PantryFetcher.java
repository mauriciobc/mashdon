package org.joinmastodon.android.algorithm;

import android.util.Log;

import org.joinmastodon.android.BuildConfig;
import org.joinmastodon.android.api.MastodonAPIRequest;
import org.joinmastodon.android.api.MastodonErrorResponse;
import org.joinmastodon.android.api.requests.search.GetSearchResults;
import org.joinmastodon.android.api.requests.statuses.GetStatusByID;
import org.joinmastodon.android.api.requests.timelines.GetHashtagTimeline;
import org.joinmastodon.android.api.requests.timelines.GetHomeTimeline;
import org.joinmastodon.android.api.requests.timelines.GetListTimeline;
import org.joinmastodon.android.api.requests.timelines.GetPublicTimeline;
import org.joinmastodon.android.api.requests.trends.GetTrendingStatuses;
import org.joinmastodon.android.model.FeedRecipe;
import org.joinmastodon.android.model.SearchResults;
import org.joinmastodon.android.model.Status;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import me.grishka.appkit.api.Callback;
import me.grishka.appkit.api.ErrorResponse;

import org.joinmastodon.android.algorithm.PostSimilarityCalculator;

/**
 * Handles fetching posts from various sources (scope, hashtags, extended cache,
 * "More Like This").
 * 
 * This class encapsulates all pantry fetching logic, including:
 * - Scope fetching (home, local, federated, list)
 * - Hashtag timeline fetching
 * - Extended fetch from cache (when fetchHoursBack > 0)
 * - "More Like This" search
 * - Retry logic and error handling
 */
class PantryFetcher {
    private static final String TAG = "FeedChef_Pantry";

    /**
     * Minimum expected number of posts for extended fetch to be considered
     * successful.
     * Used to determine if low temporal coverage is due to insufficient data or
     * natural low activity.
     */
    private static final int MIN_EXPECTED_POSTS = 50;

    /**
     * Result of extended fetch operation with success status and metadata.
     * Used to track failures and provide diagnostics.
     */
    static class ExtendedFetchResult {
        final List<Status> posts;
        final boolean succeeded;
        final String failureReason; // null if succeeded
        final long durationMs;
        final boolean reachedMaxPages; // true if MAX_PAGES limit was hit

        ExtendedFetchResult(List<Status> posts, boolean succeeded, String failureReason,
                long durationMs, boolean reachedMaxPages) {
            this.posts = posts != null ? posts : Collections.emptyList();
            this.succeeded = succeeded;
            this.failureReason = failureReason;
            this.durationMs = durationMs;
            this.reachedMaxPages = reachedMaxPages;
        }

        static ExtendedFetchResult success(List<Status> posts, long durationMs) {
            return new ExtendedFetchResult(posts, true, null, durationMs, false);
        }

        static ExtendedFetchResult success(List<Status> posts, long durationMs, boolean reachedMaxPages) {
            return new ExtendedFetchResult(posts, true, null, durationMs, reachedMaxPages);
        }

        static ExtendedFetchResult failure(String reason, long durationMs) {
            return new ExtendedFetchResult(Collections.emptyList(), false, reason, durationMs, false);
        }
    }

    // Duration to cache "More Like This" search results to prevent rate limiting
    private static final long MORE_LIKE_THIS_CACHE_DURATION_MS = 30 * 1000; // 30 seconds

    private final String accountID;
    private final ScheduledExecutorService scheduledExecutor;
    private final Map<String, CachedSearchResult> moreLikeThisCache;
    private final RateLimitTracker rateLimitTracker;

    // Maximum size for "More Like This" cache to prevent memory leaks
    private static final int MORE_LIKE_THIS_CACHE_MAX_SIZE = 50;

    /**
     * Cached search result with timestamp for TTL checking.
     * Package-private to allow sharing with FeedEngineImpl.
     */
    record CachedSearchResult(
            List<Status> results,
            long timestamp) {
        boolean isExpired(long ttlMs) {
            return (System.currentTimeMillis() - timestamp) > ttlMs;
        }
    }

    /**
     * Creates a new PantryFetcher instance.
     * 
     * @param accountID         The Mastodon account ID
     * @param scheduledExecutor Executor for retry logic
     * @param moreLikeThisCache Cache for "More Like This" search results (shared
     *                          with FeedEngineImpl)
     * @param rateLimitTracker  Rate limit tracker for API calls (shared with
     *                          FeedEngineImpl)
     */
    PantryFetcher(String accountID, ScheduledExecutorService scheduledExecutor,
            Map<String, CachedSearchResult> moreLikeThisCache,
            RateLimitTracker rateLimitTracker) {
        this.accountID = accountID;
        this.scheduledExecutor = scheduledExecutor;
        this.moreLikeThisCache = moreLikeThisCache;
        this.rateLimitTracker = rateLimitTracker;
    }

    /**
     * Waits for rate limit to allow a request for the given endpoint.
     * 
     * @param endpoint Endpoint identifier (e.g., "timeline", "hashtag", "search")
     * @throws InterruptedException if waiting is interrupted
     */
    private void waitForRateLimit(String endpoint) throws InterruptedException {
        if (rateLimitTracker == null) {
            return; // No rate limit tracking available
        }

        while (!rateLimitTracker.canMakeRequest(endpoint)) {
            long waitSeconds = rateLimitTracker.getSecondsUntilAvailable(endpoint);
            if (waitSeconds > 0) {
                Log.d(TAG, "Rate limit reached for " + endpoint + ", waiting " + waitSeconds + "s");
                try {
                    Thread.sleep(waitSeconds * 1000);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw e;
                }
            } else {
                // Should not happen, but break to avoid infinite loop
                break;
            }
        }
    }

    /**
     * Fetches posts from pantry sources (scope, hashtags, extended cache, "More
     * Like This").
     * 
     * This is the main entry point for pantry fetching. It coordinates parallel
     * fetching
     * from multiple sources and merges results with deduplication.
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
    List<Status> fetchPantry(FeedRecipe.PantryConfig config, FeedRecipe.KitchenConfig kitchenConfig,
            String maxId, String minId, int count, FeedDecisionLogger logger,
            AtomicBoolean taskCancelled, boolean ignoreExtendedFetch)
            throws InterruptedException {
        if (BuildConfig.DEBUG) {
            Log.d(TAG, String.format("fetchPantry entry: maxId=%s, minId=%s, count=%d, isRefresh=%s",
                    maxId != null ? maxId : "null", minId != null ? minId : "null", count,
                    maxId == null && minId == null));
        }

        // Use thread-safe lists for concurrent access
        List<Status> scopeResults = new CopyOnWriteArrayList<>();
        List<Status> hashtagResults = new CopyOnWriteArrayList<>();
        List<Status> moreLikeThisResults = new CopyOnWriteArrayList<>();

        // 1. Extended Fetch (from cache or API history)
        // Returns true if extended fetch succeeded and we should skip standard scope
        // fetch
        boolean extendedFetchSucceeded = fetchExtendedIfNeeded(config, kitchenConfig, count, logger, taskCancelled,
                ignoreExtendedFetch, maxId, minId, scopeResults);

        // 2. Fetch Scope and Hashtags (Parallel)
        fetchScopeAndHashtags(config, count, logger, taskCancelled, maxId, minId,
                extendedFetchSucceeded, scopeResults, hashtagResults);

        // 3. "More Like This" Search
        fetchMoreLikeThisIfNeeded(kitchenConfig, maxId, logger, taskCancelled, moreLikeThisResults);

        // Pre-normalize hashtag sets ONCE
        Set<String> excludeSet = normalizeHashtagList(config.hashtagsExclude);
        Set<String> includeSet = normalizeHashtagList(config.hashtagsInclude);

        // Filter scope results specifically (this is where "hashtagFilteredCount" comes
        // from)
        List<Status> filteredScopeResults = filterScopeResults(scopeResults, includeSet, excludeSet);
        int hashtagFilteredCount = scopeResults.size() - filteredScopeResults.size();

        // Merge all sources, apply exclude filter to others, and deduplicate
        List<Status> unique = mergeAndDeduplicate(config, filteredScopeResults, hashtagResults, moreLikeThisResults,
                excludeSet);

        int fetchedCount = scopeResults.size() + hashtagResults.size() + moreLikeThisResults.size();
        int deduplicatedCount = unique.size();

        // Log warning if filtering removed all scope posts
        if (unique.isEmpty() && !scopeResults.isEmpty() && hashtagResults.isEmpty() && filteredScopeResults.isEmpty()) {
            Log.w(TAG, String.format("Hashtag filter removed all %d scope posts. Required hashtags: %s",
                    scopeResults.size(), config.hashtagsInclude));
        }

        if (logger != null) {
            // FIX: Pass actual hashtagFilteredCount instead of unique.size()
            logger.endPantry(fetchedCount, deduplicatedCount, hashtagFilteredCount);
        }
        return unique;
    }

    /**
     * Helper to handle Extended Fetch logic.
     */
    private boolean fetchExtendedIfNeeded(FeedRecipe.PantryConfig config, FeedRecipe.KitchenConfig kitchenConfig,
            int count, FeedDecisionLogger logger, AtomicBoolean taskCancelled,
            boolean ignoreExtendedFetch, String maxId, String minId, List<Status> scopeResults)
            throws InterruptedException {
        // Extended fetch works when:
        // - ignoreExtendedFetch is false (Pass 2 of Extended Mode)
        // - fetchHoursBack > 0 (extended mode is configured)
        // - maxId == null (not pagination, but can be refresh)
        // - minId == null (required for Extended Fetch to work - fetching full window)
        // Extended fetch now works with ANY scope
        if (!ignoreExtendedFetch && config.fetchHoursBack > 0 && maxId == null && minId == null) {
            ExtendedFetchResult extendedResult = fetchPantryExtended(config, kitchenConfig, count, logger,
                    taskCancelled);
            if (extendedResult.succeeded && !extendedResult.posts.isEmpty()) {
                scopeResults.addAll(extendedResult.posts);

                // Check for warnings (MAX_PAGES limit, low coverage)
                checkExtendedFetchWarnings(config, extendedResult, logger);

                return true; // Succeeded
            } else if (!extendedResult.succeeded) {
                // Explicit logging when extended fetch fails
                Log.w(TAG, "Extended fetch failed: " + extendedResult.failureReason +
                        " (duration: " + extendedResult.durationMs + "ms). Falling back to standard fetch.");
                if (logger != null) {
                    logger.logFallback("Extended fetch failed: " + extendedResult.failureReason);
                }
            }
        }
        return false;
    }

    private void checkExtendedFetchWarnings(FeedRecipe.PantryConfig config, ExtendedFetchResult extendedResult,
            FeedDecisionLogger logger) {
        if (extendedResult.reachedMaxPages) {
            Log.w(TAG, String.format("Extended fetch hit MAX_PAGES limit for %dh window, data may be incomplete",
                    config.fetchHoursBack));
            if (logger != null) {
                logger.logFallback("Extended fetch reached MAX_PAGES limit");
            }
        }

        double coverage = calculateTemporalCoverage(extendedResult.posts, config.fetchHoursBack);
        int postCount = extendedResult.posts.size();
        boolean shouldWarn = (coverage < 0.8) &&
                (extendedResult.reachedMaxPages || postCount < MIN_EXPECTED_POSTS);

        if (shouldWarn) {
            if (extendedResult.reachedMaxPages) {
                Log.w(TAG, String.format(
                        "Extended fetch temporal coverage low: %.1f%% (requested %dh) due to PAGE LIMIT reached.",
                        coverage * 100, config.fetchHoursBack));
                if (logger != null) {
                    logger.logFallback(
                            String.format("Extended fetch low temporal coverage: %.1f%% (page limit reached)",
                                    coverage * 100));
                }
            } else if (postCount < MIN_EXPECTED_POSTS) {
                Log.w(TAG, String.format(
                        "Extended fetch returned only %d posts (expected at least %d) for %dh window. Coverage: %.1f%%.",
                        postCount, MIN_EXPECTED_POSTS, config.fetchHoursBack, coverage * 100));
                if (logger != null) {
                    logger.logFallback(String.format(
                            "Extended fetch insufficient posts: %d (expected %d), coverage: %.1f%%",
                            postCount, MIN_EXPECTED_POSTS, coverage * 100));
                }
            }
        } else if (coverage < 0.8) {
            Log.i(TAG, String.format(
                    "Extended fetch temporal coverage: %.1f%% (requested %dh), fetched all available API data (low activity).",
                    coverage * 100, config.fetchHoursBack));
        } else if (BuildConfig.DEBUG) {
            Log.d(TAG, String.format("Extended fetch temporal coverage: %.1f%% (%dh requested)",
                    coverage * 100, config.fetchHoursBack));
        }
    }

    /**
     * Helper to fetch Scope and Hashtags in parallel.
     */
    private void fetchScopeAndHashtags(FeedRecipe.PantryConfig config, int count, FeedDecisionLogger logger,
            AtomicBoolean taskCancelled, String maxId, String minId, boolean extendedFetchSucceeded,
            List<Status> scopeResults, List<Status> hashtagResults) throws InterruptedException {

        List<MastodonAPIRequest<?>> activeRequests = Collections.synchronizedList(new ArrayList<>());
        AtomicBoolean isTimedOut = new AtomicBoolean(false);

        // Determine number of tasks
        int hashtagCount = (config.hashtagsInclude != null) ? Math.min(config.hashtagsInclude.size(), 3) : 0;
        int scopeTasks = extendedFetchSucceeded ? 0 : 1;
        int totalTasks = scopeTasks + hashtagCount;

        CountDownLatch latch = new CountDownLatch(totalTasks);

        // 1. Main Scope Fetch (only if extended fetch didn't already do it)
        if (!extendedFetchSucceeded) {
            fetchScopeWithPagination(config, count, scopeResults, latch, isTimedOut, accountID, scheduledExecutor,
                    maxId, minId);
        }

        // 2. Hashtags Fetch
        // Fetch hashtags on first page (maxId == null).
        if (hashtagCount > 0 && maxId == null) {
            for (int i = 0; i < hashtagCount; i++) {
                MastodonAPIRequest<?> tagReq = fetchHashtag(config.hashtagsInclude.get(i), null, count,
                        hashtagResults, latch, isTimedOut, accountID, scheduledExecutor);
                if (tagReq != null)
                    activeRequests.add(tagReq);
            }
        } else {
            // Skip hashtag fetches
            for (int i = 0; i < hashtagCount; i++) {
                latch.countDown();
            }
        }

        // Wait for tasks
        long timeoutMs = TimeoutConfig.getPantryTimeout(hashtagCount);
        boolean completed = latch.await(timeoutMs, TimeUnit.MILLISECONDS);

        if (!completed || taskCancelled.get() || Thread.currentThread().isInterrupted()) {
            if (!completed)
                isTimedOut.set(true);
            Log.w(TAG, String.format(
                    "Pantry fetch stopped (timeout=%b, cancelled=%b). Tasks: %d/%d. Scope: %d, Tags: %d",
                    isTimedOut.get(), taskCancelled.get(), totalTasks - (int) latch.getCount(), totalTasks,
                    scopeResults.size(), hashtagResults.size()));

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

            if (taskCancelled.get() || Thread.currentThread().isInterrupted()) {
                throw new InterruptedException("Pantry fetch cancelled");
            }
        }
    }

    /**
     * Helper to fetch More Like This results if needed.
     */
    private void fetchMoreLikeThisIfNeeded(FeedRecipe.KitchenConfig kitchenConfig, String maxId,
            FeedDecisionLogger logger, AtomicBoolean taskCancelled, List<Status> moreLikeThisResults) {
        // Only on first page/refresh, not when paginating
        if (maxId == null && kitchenConfig != null) {
            List<String> hashtags = (kitchenConfig.activeFocusHashtags != null) ? kitchenConfig.activeFocusHashtags
                    : Collections.emptyList();
            List<String> keywords = (kitchenConfig.activeFocusKeywords != null) ? kitchenConfig.activeFocusKeywords
                    : Collections.emptyList();
            if (!hashtags.isEmpty() || !keywords.isEmpty()) {
                try {
                    Status sourcePost = null;
                    List<Status> moreLikeThis = fetchMoreLikeThisSearch(kitchenConfig, logger, taskCancelled,
                            sourcePost, accountID, scheduledExecutor, moreLikeThisCache);
                    moreLikeThisResults.addAll(moreLikeThis);
                } catch (InterruptedException e) {
                    // Cancellation is fine
                } catch (Exception e) {
                    // Graceful fallback
                    Log.w(TAG, "More Like This search failed: " + e.getMessage());
                    if (logger != null) {
                        logger.logFallback("More Like This search exception: " + e.toString());
                    }
                }
            }
        }
    }

    /**
     * Filters scope results by include/exclude hashtags.
     */
    private List<Status> filterScopeResults(List<Status> scopeResults, Set<String> includeSet,
            Set<String> excludeSet) {
        List<Status> filtered = new ArrayList<>();
        for (Status s : scopeResults) {
            // 1. Check Exclusion
            if (FeedChefUtils.hasMatchingHashtag(s, excludeSet)) {
                continue; // Skip excluded posts
            }
            // 2. Check Inclusion
            if (!includeSet.isEmpty()) {
                if (FeedChefUtils.hasMatchingHashtag(s, includeSet)) {
                    filtered.add(s);
                }
            } else {
                // No specific includes required
                filtered.add(s);
            }
        }
        return filtered;
    }

    /**
     * Merges results from all sources and deduplicates.
     */
    private List<Status> mergeAndDeduplicate(FeedRecipe.PantryConfig config, List<Status> filteredScopeResults,
            List<Status> hashtagResults, List<Status> moreLikeThisResults, Set<String> excludeSet) {
        LinkedHashSet<String> seenIds = new LinkedHashSet<>();
        List<Status> unique = new ArrayList<>();

        // Add More Like This search results first (most relevant)
        for (Status s : moreLikeThisResults) {
            if (FeedChefUtils.hasMatchingHashtag(s, excludeSet)) {
                continue;
            }
            if (seenIds.add(s.id)) {
                unique.add(s);
            }
        }

        // Server Trends Injection (if enabled in recipe)
        if (config.includeServerTrends) {
            Log.d(TAG, "Pantry: Injecting server trends as requested by recipe");
            List<Status> trends = fetchServerTrends(40);
            for (Status s : trends) {
                // Skip if matches exclude hashtags
                if (FeedChefUtils.hasMatchingHashtag(s, excludeSet)) {
                    continue;
                }
                // Deduplication
                if (seenIds.add(s.id)) {
                    unique.add(s);
                }
            }
        }

        // Add hashtag results
        for (Status s : hashtagResults) {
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

        return unique;
    }

    /**
     * Fetches an extended corpus using cache-first strategy for home, or API
     * pagination for other scopes.
     * Called when PantryConfig.fetchHoursBack > 0 on initial page load.
     * 
     * For scope="home":
     * Uses LocalPostRepository.getHybridPosts() to combine:
     * - Cached posts from the last N hours (fast, no API calls)
     * - Fresh posts from API (if fetchFreshOnTop is enabled)
     * 
     * For other scopes (local, federated, list):
     * Uses API pagination to fetch posts until reaching the time cutoff.
     * 
     * @return ExtendedFetchResult with posts, success status, and metadata
     */
    private ExtendedFetchResult fetchPantryExtended(FeedRecipe.PantryConfig config,
            FeedRecipe.KitchenConfig kitchenConfig, int count,
            FeedDecisionLogger logger, AtomicBoolean taskCancelled)
            throws InterruptedException {
        long startTime = System.currentTimeMillis();

        try {
            ExtendedFetchResult result;
            // For home timeline, use the cached hybrid approach
            if ("home".equals(config.scope)) {
                result = fetchPantryExtendedFromCache(config, count, taskCancelled);
            } else {
                // For other scopes (local, federated, list), fetch via API with time-based
                // pagination
                result = fetchPantryExtendedFromAPI(config, count, taskCancelled);
            }

            // Update duration in result
            long durationMs = System.currentTimeMillis() - startTime;
            if (result.succeeded) {
                return ExtendedFetchResult.success(result.posts, durationMs, result.reachedMaxPages);
            } else {
                return ExtendedFetchResult.failure(result.failureReason, durationMs);
            }
        } catch (InterruptedException e) {
            long durationMs = System.currentTimeMillis() - startTime;
            return ExtendedFetchResult.failure("Cancelled", durationMs);
        } catch (Exception e) {
            long durationMs = System.currentTimeMillis() - startTime;
            String reason = "Exception: " + e.getClass().getSimpleName() + " - " + e.getMessage();
            Log.e(TAG, "Extended fetch exception", e);
            return ExtendedFetchResult.failure(reason, durationMs);
        }
    }

    /**
     * Fetches extended corpus from cache (only works for home timeline).
     */
    private ExtendedFetchResult fetchPantryExtendedFromCache(FeedRecipe.PantryConfig config, int count,
            AtomicBoolean taskCancelled)
            throws InterruptedException {
        LocalPostRepository repo = new LocalPostRepository();
        CountDownLatch latch = new CountDownLatch(1);
        AtomicReference<List<Status>> resultRef = new AtomicReference<>(new ArrayList<>());
        AtomicReference<String> errorReason = new AtomicReference<>(null);

        repo.getHybridPosts(accountID, config.fetchHoursBack, null, count,
                config.fetchFreshOnTop, new me.grishka.appkit.api.Callback<>() {
                    @Override
                    public void onSuccess(LocalPostRepository.HybridFetchResult result) {
                        if (result != null && result.posts != null) {
                            resultRef.set(new ArrayList<>(result.posts));
                        }
                        latch.countDown();
                    }

                    @Override
                    public void onError(me.grishka.appkit.api.ErrorResponse error) {
                        errorReason.set("Cache error: " + error.toString());
                        latch.countDown();
                    }
                });

        // Wait with timeout
        boolean completed = latch.await(TimeoutConfig.HYBRID_FETCH_MS, TimeUnit.MILLISECONDS);

        if (taskCancelled.get() || Thread.interrupted()) {
            throw new InterruptedException("Extended fetch cancelled");
        }

        if (!completed) {
            return ExtendedFetchResult.failure("Timeout after " + (TimeoutConfig.HYBRID_FETCH_MS / 1000) + "s",
                    TimeoutConfig.HYBRID_FETCH_MS);
        }

        String failureReason = errorReason.get();
        if (failureReason != null) {
            return ExtendedFetchResult.failure(failureReason, 0);
        }

        List<Status> result = resultRef.get();
        Log.d(TAG, "Extended fetch (cache) completed: " + result.size() + " posts for " + config.fetchHoursBack + "h");
        return ExtendedFetchResult.success(result, 0);
    }

    /**
     * Calculates pagination limits based on time window and scope density.
     * Public scopes (Federated/Local) require many more pages to cover the same
     * time window.
     * 
     * The actual fetch stops when time cutoff is reached, so maxPages is only a
     * safety limit
     * (emergency brake) to prevent infinite loops. The real limiting factor is the
     * time window.
     * 
     * @param fetchHoursBack Number of hours to look back
     * @param scope          Timeline scope ("home", "local", "federated", "list",
     *                       "public")
     * @return Maximum number of pages to fetch (limited by safety cap)
     */
    int calculateMaxPages(int fetchHoursBack, String scope) {
        // Default fallback if no time window defined
        if (fetchHoursBack <= 0)
            return 5;

        // Density multiplier based on scope type
        // Public scopes have much higher post volume than personal timelines
        int densityMultiplier = 1;

        if ("federated".equals(scope) || "local".equals(scope) || "public".equals(scope)) {
            // Public timelines: 10x multiplier for same time window (reduced from 15x)
            // Example: 12h federated needs ~140 pages vs 14 pages for home
            // 10x is sufficient to cover large time windows while preventing excessive
            // memory usage
            densityMultiplier = 10;
        }

        // Base calculation: (hours + buffer) * multiplier
        // Buffer accounts for pagination overhead and ensures we reach the cutoff
        int estimatedPages = (fetchHoursBack + 2) * densityMultiplier;

        // Safety cap to prevent infinite loops or OOM on extreme windows
        // This is an "emergency brake" - the real limit is the time cutoff.
        // Home/List: 50 pages max (~2000 posts) - conservative for personal timelines
        // Federated/Local: 150 pages max (~6000 posts) - sufficient for most cases
        // 150 pages * 40 posts = 6,000 posts, sufficient for most time windows
        int safetyCap = (densityMultiplier > 1) ? 150 : 50;

        // Final clamp (minimum 3 pages to ensure some data)
        return Math.max(3, Math.min(safetyCap, estimatedPages));
    }

    /**
     * Calculates temporal coverage achieved vs requested.
     * 
     * @param postsFetched   List of posts fetched
     * @param fetchHoursBack Hours requested
     * @return Coverage ratio (0.0 to 1.0+), where 1.0 = full coverage, < 0.8 =
     *         incomplete
     */
    double calculateTemporalCoverage(List<Status> postsFetched, int fetchHoursBack) {
        if (postsFetched == null || postsFetched.isEmpty() || fetchHoursBack <= 0) {
            return 0.0;
        }

        // Find oldest post in the fetched list
        java.time.Instant oldestPostTime = null;
        for (Status status : postsFetched) {
            if (status.createdAt != null) {
                if (oldestPostTime == null || status.createdAt.isBefore(oldestPostTime)) {
                    oldestPostTime = status.createdAt;
                }
            }
        }

        if (oldestPostTime == null) {
            return 0.0;
        }

        // Calculate hours covered
        java.time.Instant now = java.time.Instant.now();
        long hoursCovered = java.time.temporal.ChronoUnit.HOURS.between(oldestPostTime, now);

        // Coverage ratio: hours covered / hours requested
        double coverage = (double) hoursCovered / fetchHoursBack;
        return coverage;
    }

    /**
     * Fetches extended corpus from API with time-based pagination.
     * Used for scopes that don't have cache support (local, federated, list).
     * 
     * The fetch continues until:
     * 1. Time cutoff is reached (found posts older than fetchHoursBack) - PRIMARY
     * STOP CONDITION
     * 2. End of timeline is reached (empty page result)
     * 3. maxPages limit is reached - SAFETY LIMIT ONLY (prevents infinite loops)
     * 4. Timeout is reached (60 seconds)
     * 
     * Note: maxPages is calculated dynamically based on scope density:
     * - Home/List: Lower limit (30 pages max) - conservative for personal timelines
     * - Federated/Local: Higher limit (100 pages max) - needed for high-volume
     * public timelines
     * - The loop naturally stops when cutoff is found, so maxPages is only for edge
     * cases
     */
    ExtendedFetchResult fetchPantryExtendedFromAPI(FeedRecipe.PantryConfig config, int count,
            AtomicBoolean taskCancelled)
            throws InterruptedException {
        final int API_PAGE_SIZE = 40;
        final long TIMEOUT_MS = TimeoutConfig.EXTENDED_FETCH_MS;

        // Calculate dynamically based on time window and timeline type
        final int maxPages = calculateMaxPages(config.fetchHoursBack, config.scope);

        if (BuildConfig.DEBUG) {
            Log.d(TAG, String.format("Extended Fetch: Window %dh (%s). Dynamic limit: %d pages.",
                    config.fetchHoursBack, config.scope, maxPages));
        }

        java.time.Instant cutoff = java.time.Instant.now().minus(config.fetchHoursBack,
                java.time.temporal.ChronoUnit.HOURS);

        List<Status> allPosts = new ArrayList<>();
        String currentMaxId = null;
        int pagesFetched = 0;
        long startTime = System.currentTimeMillis();
        boolean reachedCutoff = false;
        boolean hitMaxPages = false;

        Log.d(TAG, "Extended fetch (API) starting for scope=" + config.scope +
                ", hours=" + config.fetchHoursBack + ", maxPagesLimit=" + maxPages + " (safety), cutoff=" + cutoff);

        try {
            while (!reachedCutoff && pagesFetched < maxPages) {
                // Check cancellation
                if (taskCancelled.get() || Thread.interrupted()) {
                    throw new InterruptedException("Extended fetch cancelled");
                }

                // Check timeout
                if (System.currentTimeMillis() - startTime > TIMEOUT_MS) {
                    String reason = "Timeout after " + (TIMEOUT_MS / 1000) + "s (" + pagesFetched + " pages, "
                            + allPosts.size() + " posts fetched)";
                    Log.w(TAG, "Extended fetch (API) " + reason);
                    return ExtendedFetchResult.failure(reason, TIMEOUT_MS);
                }

                // Fetch one page
                List<Status> pageResult = fetchScopeSync(config.scope, config.listId, currentMaxId, null, API_PAGE_SIZE,
                        accountID);

                if (pageResult == null || pageResult.isEmpty()) {
                    Log.d(TAG, "Extended fetch (API) reached end of timeline at page " + pagesFetched);
                    break;
                }

                pagesFetched++;

                // Memory profiling every 10 pages
                if (pagesFetched % 10 == 0) {
                    Runtime runtime = Runtime.getRuntime();
                    long usedMB = (runtime.totalMemory() - runtime.freeMemory()) / (1024 * 1024);
                    Log.d(TAG, String.format("Extended fetch memory: %dMB used, %d posts fetched",
                            usedMB, allPosts.size()));
                }

                // Process posts and check time cutoff
                // Date policy is configurable via useBoostDate and includeNullDatedPosts
                for (Status status : pageResult) {
                    // Check post limit if defined
                    if (config.maxExtendedPosts > 0 && allPosts.size() >= config.maxExtendedPosts) {
                        Log.i(TAG, "Extended fetch (API) reached post limit: " + config.maxExtendedPosts);
                        reachedCutoff = true; // Use this to break both loops
                        break;
                    }
                    java.time.Instant timelineDate = null;

                    // Determine which date to use based on configuration
                    if (config.useBoostDate) {
                        // Use boost date (when post appeared in timeline)
                        timelineDate = status.createdAt;
                    } else {
                        // Use original post date (when post was created)
                        if (status.reblog != null && status.reblog.createdAt != null) {
                            timelineDate = status.reblog.createdAt;
                        } else if (status.createdAt != null) {
                            timelineDate = status.createdAt;
                        }
                    }

                    // Handle posts without date
                    if (timelineDate == null) {
                        if (config.includeNullDatedPosts) {
                            // Include posts without date (may include very old posts)
                            allPosts.add(status);
                        }
                        // If includeNullDatedPosts=false, skip posts without date
                        continue;
                    }

                    // Check if post is within time window
                    if (timelineDate.isAfter(cutoff)) {
                        allPosts.add(status);
                    } else {
                        // Found a post older than cutoff.
                        // Only trigger cutoff if it's NOT a boost to avoid stopping early
                        // on boosts of old posts (especially when useBoostDate=false)
                        if (status.reblog != null) {
                            continue;
                        }

                        // Found a non-boost post older than cutoff, stop fetching
                        reachedCutoff = true;
                        break;
                    }
                }

                // Get oldest ID for next page
                currentMaxId = FeedChefUtils.findOldestStatusId(pageResult);
                if (currentMaxId == null) {
                    break;
                }

                // Small delay between API calls to be nice to the server
                if (!reachedCutoff && pagesFetched < maxPages) {
                    try {
                        Thread.sleep(100);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        throw new InterruptedException("Extended fetch cancelled during delay");
                    }
                }
            }

            // Check if we hit MAX_PAGES limit
            if (pagesFetched >= maxPages && !reachedCutoff) {
                hitMaxPages = true;
            }

            long durationMs = System.currentTimeMillis() - startTime;
            Log.d(TAG, "Extended fetch (API) completed: " + allPosts.size() + " posts in " + pagesFetched +
                    " pages, scope=" + config.scope + ", hours=" + config.fetchHoursBack +
                    ", reachedCutoff=" + reachedCutoff + ", hitMaxPages=" + hitMaxPages);

            return ExtendedFetchResult.success(allPosts, durationMs, hitMaxPages);
        } catch (InterruptedException e) {
            long durationMs = System.currentTimeMillis() - startTime;
            return ExtendedFetchResult.failure("Cancelled", durationMs);
        } catch (Exception e) {
            long durationMs = System.currentTimeMillis() - startTime;
            String reason = "Exception: " + e.getClass().getSimpleName() + " - " + e.getMessage();
            Log.e(TAG, "Extended fetch (API) exception", e);
            return ExtendedFetchResult.failure(reason, durationMs);
        }
    }

    /**
     * Fetches server-wide trending posts for "spice injection".
     * This ensures viral posts aren't lost in the noise of the main timeline.
     * 
     * @param limit Number of trending posts to fetch (recommended: 20-40)
     * @return List of trending statuses, or empty list on failure
     */
    List<Status> fetchServerTrends(int limit) {
        final int OFFSET = 0;
        CountDownLatch latch = new CountDownLatch(1);
        AtomicReference<List<Status>> resultRef = new AtomicReference<>(new ArrayList<>());

        try {
            new GetTrendingStatuses(OFFSET, limit)
                    .setCallback(new Callback<>() {
                        @Override
                        public void onSuccess(List<Status> result) {
                            if (result != null) {
                                resultRef.set(result);
                                if (BuildConfig.DEBUG) {
                                    Log.d(TAG, "Spice Injection: Fetched " + result.size() + " trending posts");
                                }
                            }
                            latch.countDown();
                        }

                        @Override
                        public void onError(ErrorResponse error) {
                            // Silent failure: don't break the main feed if trends fail
                            Log.w(TAG, "Failed to fetch server trends for spice injection: " + error);
                            latch.countDown();
                        }
                    })
                    .exec(accountID);

            // Wait with a short timeout (3 seconds) - trends are optional enhancement
            boolean completed = latch.await(3, TimeUnit.SECONDS);
            if (!completed) {
                Log.w(TAG, "Server trends fetch timed out");
            }
        } catch (Exception e) {
            Log.w(TAG, "Exception fetching server trends", e);
        }

        return resultRef.get();
    }

    /**
     * Fetches currently trending tags from the server.
     * 
     * @param limit Maximum number of tags to fetch
     * @return List of trending hashtags
     */
    List<org.joinmastodon.android.model.Hashtag> fetchServerTrendingTags(int limit) {
        final CountDownLatch latch = new CountDownLatch(1);
        final AtomicReference<List<org.joinmastodon.android.model.Hashtag>> resultRef = new AtomicReference<>(
                Collections.emptyList());

        try {
            waitForRateLimit("trends");
            // Use Callback pattern as synchronous execute() is not available
            new org.joinmastodon.android.api.requests.trends.GetTrendingHashtags(limit)
                    .setCallback(new Callback<>() {
                        @Override
                        public void onSuccess(List<org.joinmastodon.android.model.Hashtag> result) {
                            if (result != null) {
                                resultRef.set(result);
                            }
                            latch.countDown();
                        }

                        @Override
                        public void onError(ErrorResponse error) {
                            Log.w(TAG, "Failed to fetch server trending tags: " + error);
                            latch.countDown();
                        }
                    })
                    .exec(accountID);

            latch.await(FeedChefConstants.TRENDING_TAGS_TIMEOUT_SECONDS, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            Log.w(TAG, "Trending tags fetch interrupted");
        } catch (Exception e) {
            Log.w(TAG, "Failed to fetch server trending tags: " + e.getMessage());
        }
        return resultRef.get();
    }

    /**
     * Fetches scope with automatic pagination until the requested count is reached.
     * 
     * @throws InterruptedException if fetch is cancelled or times out
     */
    private void fetchScopeWithPagination(FeedRecipe.PantryConfig config, int requestedCount,
            List<Status> result, CountDownLatch latch, AtomicBoolean isTimedOut,
            String accountID, ScheduledExecutorService scheduledExecutor,
            String initialMaxId, String minId) {
        final int API_PAGE_SIZE = 40; // Mastodon API max is 40
        final long PAGINATION_TIMEOUT_MS = TimeoutConfig.PAGINATION_MS;
        final int MAX_PAGES = 5; // Safety limit
        int effectiveRequestedCount = Math.max(requestedCount, 80);

        // Run pagination in a separate thread to not block
        scheduledExecutor.execute(() -> {
            try {
                String currentMaxId = initialMaxId;
                int pagesFetched = 0;
                long startTime = System.currentTimeMillis();

                while (result.size() < effectiveRequestedCount && pagesFetched < MAX_PAGES) {
                    // Check for timeout or cancellation - throw InterruptedException for
                    // consistency
                    if (isTimedOut.get() || Thread.currentThread().isInterrupted()) {
                        throw new InterruptedException("Scope fetch cancelled after timeout");
                    }

                    // Check timeout - throw InterruptedException for consistency
                    if (System.currentTimeMillis() - startTime > PAGINATION_TIMEOUT_MS) {
                        throw new InterruptedException("Scope fetch cancelled after " +
                                (PAGINATION_TIMEOUT_MS / 1000) + "s timeout");
                    }

                    // Only pass minId on the first page of pagination
                    String effectiveMinId = (currentMaxId == null || pagesFetched == 0) ? minId : null;

                    // Make synchronous API call
                    List<Status> pageResult = fetchScopeSync(config.scope, config.listId, currentMaxId, effectiveMinId,
                            API_PAGE_SIZE, accountID);

                    if (pageResult == null || pageResult.isEmpty()) {
                        break;
                    }

                    result.addAll(pageResult);
                    pagesFetched++;

                    // Get the oldest status ID for next page pagination
                    String oldestId = FeedChefUtils.findOldestStatusId(pageResult);
                    if (oldestId == null) {
                        break;
                    }
                    currentMaxId = oldestId;
                }
            } catch (InterruptedException e) {
                // Restore interrupt status as per best practices
                Thread.currentThread().interrupt();
                Log.w(TAG, "Scope fetch pagination interrupted: " + e.getMessage());
                // Don't rethrow - just complete the latch
            } catch (Exception e) {
                Log.e(TAG, "Error during pagination", e);
            } finally {
                latch.countDown();
            }
        });
    }

    /**
     * Synchronous scope fetch for pagination.
     */
    List<Status> fetchScopeSync(String scope, String listId, String maxId, String minId, int count,
            String accountID) {
        try {
            // Check rate limit before making request
            waitForRateLimit("timeline");

            List<Status> result = new ArrayList<>();
            CountDownLatch innerLatch = new CountDownLatch(1);
            AtomicBoolean success = new AtomicBoolean(false);

            Callback<List<Status>> cb = new Callback<>() {
                @Override
                public void onSuccess(List<Status> items) {
                    if (items != null) {
                        result.addAll(items);
                        success.set(true);
                    }
                    // Record successful request
                    if (rateLimitTracker != null) {
                        rateLimitTracker.recordRequest("timeline");
                    }
                    innerLatch.countDown();
                }

                @Override
                public void onError(ErrorResponse error) {
                    Log.w(TAG, "Sync fetch error: " + error);
                    // Record 429 for circuit breaker
                    if (error instanceof MastodonErrorResponse mer && mer.httpStatus == 429) {
                        if (rateLimitTracker != null) {
                            rateLimitTracker.record429Response("timeline");
                        }
                    }
                    innerLatch.countDown();
                }
            };

            MastodonAPIRequest<?> req = switch (scope) {
                case "home" -> new GetHomeTimeline(maxId, minId, count, null, null).setCallback(cb);
                case "local" -> new GetPublicTimeline(true, false, maxId, minId, count, null, null).setCallback(cb);
                case "federated" ->
                    new GetPublicTimeline(false, false, maxId, minId, count, null, null).setCallback(cb);
                case "list" -> {
                    if (listId != null) {
                        yield new GetListTimeline(listId, maxId, minId, count, null, null).setCallback(cb);
                    } else {
                        innerLatch.countDown();
                        yield null;
                    }
                }
                default -> {
                    innerLatch.countDown();
                    yield null;
                }
            };

            if (req != null) {
                req.exec(accountID);
                innerLatch.await(TimeoutConfig.API_SYNC_MS, TimeUnit.MILLISECONDS);
            }

            return success.get() ? result : null;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return null;
        }
    }

    /**
     * Fetches hashtag timeline with retry logic.
     */
    private MastodonAPIRequest<?> fetchHashtag(String tag, String maxId, int count, List<Status> result,
            CountDownLatch latch, AtomicBoolean isTimedOut,
            String accountID, ScheduledExecutorService scheduledExecutor) {
        return fetchHashtagWithRetry(tag, maxId, count, result, latch, isTimedOut, 0, accountID, scheduledExecutor);
    }

    private MastodonAPIRequest<?> fetchHashtagWithRetry(String tag, String maxId, int count, List<Status> result,
            CountDownLatch latch, AtomicBoolean isTimedOut,
            int retryAttempt, String accountID,
            ScheduledExecutorService scheduledExecutor) {
        final int MAX_RETRIES = 2;
        final long[] BACKOFF_MS = { 500, 1000 }; // 500ms, 1000ms

        // Normalize hashtag removing '#' before searching API
        String normalizedTag = FeedChefUtils.normalizeHashtag(tag);
        if (normalizedTag == null || normalizedTag.isEmpty()) {
            Log.w(TAG, "Invalid hashtag: " + tag);
            latch.countDown();
            return null;
        }

        // Check rate limit before making request (only on first attempt, retries
        // already handled)
        if (retryAttempt == 0) {
            try {
                waitForRateLimit("hashtag");
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                latch.countDown();
                return null;
            }
        }

        MastodonAPIRequest<?> req = new GetHashtagTimeline(normalizedTag, maxId, null, count, null, null, null, false,
                null).setCallback(new Callback<>() {
                    @Override
                    public void onSuccess(List<Status> items) {
                        if (!isTimedOut.get() && items != null)
                            result.addAll(items);
                        // Record successful request
                        if (rateLimitTracker != null) {
                            rateLimitTracker.recordRequest("hashtag");
                        }
                        if (retryAttempt > 0) {
                            Log.i(TAG, "fetchHashtag (" + normalizedTag + ") succeeded after " + retryAttempt
                                    + " retries");
                        }
                        latch.countDown();
                    }

                    @Override
                    public void onError(ErrorResponse error) {
                        // Record 429 for circuit breaker
                        if (error instanceof MastodonErrorResponse mer && mer.httpStatus == 429) {
                            if (rateLimitTracker != null) {
                                rateLimitTracker.record429Response("hashtag");
                            }
                        }
                        if (shouldRetry(error, retryAttempt, MAX_RETRIES, "hashtag")) {
                            Log.w(TAG, "Error fetching hashtag " + normalizedTag + " (attempt " + (retryAttempt + 1)
                                    + "/" + (MAX_RETRIES + 1) + "): " + error + ". Retrying...");

                            // Schedule retry with exponential backoff
                            scheduledExecutor.schedule(() -> {
                                if (!isTimedOut.get()) {
                                    try {
                                        fetchHashtagWithRetry(tag, maxId, count, result, latch, isTimedOut,
                                                retryAttempt + 1, accountID, scheduledExecutor);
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
     */
    private List<Status> fetchMoreLikeThisSearch(FeedRecipe.KitchenConfig config, FeedDecisionLogger logger,
            AtomicBoolean taskCancelled, Status sourcePost,
            String accountID, ScheduledExecutorService scheduledExecutor,
            Map<String, CachedSearchResult> moreLikeThisCache)
            throws InterruptedException {
        List<String> hashtags = (config.activeFocusHashtags != null) ? config.activeFocusHashtags
                : Collections.emptyList();
        List<String> keywords = (config.activeFocusKeywords != null) ? config.activeFocusKeywords
                : Collections.emptyList();

        if (hashtags.isEmpty() && keywords.isEmpty()) {
            return Collections.emptyList();
        }

        // Resolve source post for re-ranking (if we have ID but no post object)
        Status resolvedSourcePost = resolveSourcePost(sourcePost, config.activeFocusSourceStatusId, accountID);

        // Generate cache key and check cache
        String cacheKey = generateSearchCacheKey(hashtags, keywords);
        List<Status> cachedResults = checkMoreLikeThisCache(cacheKey, moreLikeThisCache);
        if (cachedResults != null) {
            return cachedResults;
        }

        // Execute searches and wait for results
        List<Status> searchResults = executeMoreLikeThisSearches(hashtags, keywords, taskCancelled, accountID, logger);

        // Deduplicate and re-rank results
        List<Status> uniqueResults = deduplicateSearchResults(searchResults);
        List<Status> rerankedResults = rerankBySimilarity(uniqueResults, resolvedSourcePost);

        // Cache and return results
        updateMoreLikeThisCache(cacheKey, rerankedResults, moreLikeThisCache);
        return rerankedResults;
    }

    /**
     * Resolves source post for re-ranking from ID if needed.
     * 
     * @param sourcePost     Existing source post (may be null)
     * @param sourceStatusId Source status ID to fetch if sourcePost is null
     * @param accountID      Account ID for API call
     * @return Resolved source post, or null if unavailable
     */
    private static Status resolveSourcePost(Status sourcePost, String sourceStatusId, String accountID) {
        if (sourcePost != null) {
            return sourcePost;
        }

        if (sourceStatusId == null || sourceStatusId.isEmpty()) {
            return null;
        }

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
                            Log.w(TAG, "Failed to fetch source post for re-ranking: " + error);
                            sourcePostLatch.countDown();
                        }
                    })
                    .exec(accountID);

            if (sourcePostLatch.await(5, TimeUnit.SECONDS)) {
                return fetchedPost[0];
            }
        } catch (Exception e) {
            Log.w(TAG, "Error fetching source post for re-ranking: " + e.getMessage());
        }

        return null;
    }

    /**
     * Checks cache for "More Like This" search results.
     * 
     * @param cacheKey          Cache key for the search
     * @param moreLikeThisCache Cache map
     * @return Cached results if available and not expired, null otherwise
     */
    private static List<Status> checkMoreLikeThisCache(String cacheKey,
            Map<String, CachedSearchResult> moreLikeThisCache) {
        CachedSearchResult cached = moreLikeThisCache.get(cacheKey);
        if (cached != null && !cached.isExpired(MORE_LIKE_THIS_CACHE_DURATION_MS)) {
            return new ArrayList<>(cached.results); // Return copy to avoid modification
        }
        return null;
    }

    /**
     * Executes hashtag and keyword searches for "More Like This".
     * 
     * @param hashtags      List of hashtags to search
     * @param keywords      List of keywords to search
     * @param taskCancelled Cancellation signal
     * @param accountID     Account ID for API calls
     * @param logger        Decision logger
     * @return List of search results
     * @throws InterruptedException if search is cancelled
     */
    private List<Status> executeMoreLikeThisSearches(List<String> hashtags, List<String> keywords,
            AtomicBoolean taskCancelled, String accountID,
            FeedDecisionLogger logger) throws InterruptedException {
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

        // PRIORITY 1: Search by hashtags
        executeHashtagSearches(hashtags, hashtagSearchCount, searchResults, searchLatch, isTimedOut,
                taskCancelled, activeRequests, accountID, logger);

        // PRIORITY 2: Search by keyword (only if no hashtags)
        executeKeywordSearch(keywords, keywordSearchCount, searchResults, searchLatch, isTimedOut,
                taskCancelled, activeRequests, accountID, logger);

        // Wait for searches to complete
        boolean completed = searchLatch.await(TimeoutConfig.MORE_LIKE_THIS_SEARCH_MS, TimeUnit.MILLISECONDS);

        if (!completed || taskCancelled.get() || Thread.interrupted()) {
            if (!completed) {
                isTimedOut.set(true);
            }

            // Cancel pending requests
            cancelSearchRequests(activeRequests);

            if (taskCancelled.get() || Thread.interrupted()) {
                throw new InterruptedException("More Like This search cancelled");
            }

            return Collections.emptyList();
        }

        return searchResults;
    }

    /**
     * Executes hashtag searches for "More Like This".
     */
    private void executeHashtagSearches(List<String> hashtags, int hashtagSearchCount,
            List<Status> searchResults, CountDownLatch searchLatch,
            AtomicBoolean isTimedOut, AtomicBoolean taskCancelled,
            List<MastodonAPIRequest<?>> activeRequests, String accountID,
            FeedDecisionLogger logger) {
        for (int i = 0; i < hashtagSearchCount; i++) {
            String hashtag = hashtags.get(i);
            String query = hashtag.startsWith("#") ? hashtag : "#" + hashtag;

            // Check rate limit before making request
            try {
                waitForRateLimit("search");
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                searchLatch.countDown();
                continue;
            }

            MastodonAPIRequest<?> req = new GetSearchResults(query, GetSearchResults.Type.STATUSES, false, null, 0, 0)
                    .limit(20)
                    .setCallback(new Callback<SearchResults>() {
                        @Override
                        public void onSuccess(SearchResults results) {
                            if (!isTimedOut.get() && !taskCancelled.get() && results.statuses != null) {
                                searchResults.addAll(results.statuses);
                            }
                            // Record successful request
                            if (rateLimitTracker != null) {
                                rateLimitTracker.recordRequest("search");
                            }
                            searchLatch.countDown();
                        }

                        @Override
                        public void onError(ErrorResponse error) {
                            handleMoreLikeThisSearchError(error, hashtag, logger);
                            searchLatch.countDown();
                        }
                    });

            activeRequests.add(req);
            req.exec(accountID);
        }
    }

    /**
     * Executes keyword search for "More Like This" (only if no hashtags).
     */
    private void executeKeywordSearch(List<String> keywords, int keywordSearchCount,
            List<Status> searchResults, CountDownLatch searchLatch,
            AtomicBoolean isTimedOut, AtomicBoolean taskCancelled,
            List<MastodonAPIRequest<?>> activeRequests, String accountID,
            FeedDecisionLogger logger) {
        if (keywordSearchCount > 0 && !keywords.isEmpty()) {
            String query = buildSafeSearchQuery(Collections.emptyList(), keywords);

            if (query == null) {
                searchLatch.countDown();
            } else {
                // Check rate limit before making request
                try {
                    waitForRateLimit("search");
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    searchLatch.countDown();
                    return;
                }

                MastodonAPIRequest<?> req = new GetSearchResults(query, GetSearchResults.Type.STATUSES, false, null, 0,
                        0)
                        .limit(20)
                        .setCallback(new Callback<SearchResults>() {
                            @Override
                            public void onSuccess(SearchResults results) {
                                if (!isTimedOut.get() && !taskCancelled.get() && results.statuses != null) {
                                    searchResults.addAll(results.statuses);
                                }
                                // Record successful request
                                if (rateLimitTracker != null) {
                                    rateLimitTracker.recordRequest("search");
                                }
                                searchLatch.countDown();
                            }

                            @Override
                            public void onError(ErrorResponse error) {
                                handleMoreLikeThisSearchError(error, query, logger);
                                searchLatch.countDown();
                            }
                        });

                activeRequests.add(req);
                req.exec(accountID);
            }
        }
    }

    /**
     * Handles errors from "More Like This" searches.
     */
    private static void handleMoreLikeThisSearchError(ErrorResponse error, String searchTerm,
            FeedDecisionLogger logger) {
        int statusCode = error instanceof MastodonErrorResponse
                ? ((MastodonErrorResponse) error).httpStatus
                : 0;
        if (statusCode == 429 || statusCode == 503) {
            Log.w(TAG, "More Like This search rate limited (429/503) for '" + searchTerm +
                    "', continuing with feed normal");
        } else {
            Log.w(TAG, "More Like This search failed for '" + searchTerm + "': " + error);
        }
        if (logger != null) {
            logger.logFallback("More Like This search error: " + error.toString());
        }
    }

    /**
     * Cancels pending search requests.
     */
    private static void cancelSearchRequests(List<MastodonAPIRequest<?>> activeRequests) {
        synchronized (activeRequests) {
            for (MastodonAPIRequest<?> req : activeRequests) {
                try {
                    req.cancel();
                } catch (Exception e) {
                    Log.w(TAG, "Error cancelling search request", e);
                }
            }
        }
    }

    /**
     * Deduplicates search results by status ID.
     */
    private static List<Status> deduplicateSearchResults(List<Status> searchResults) {
        LinkedHashSet<String> seenIds = new LinkedHashSet<>();
        List<Status> uniqueResults = new ArrayList<>();
        for (Status s : searchResults) {
            if (seenIds.add(s.id)) {
                uniqueResults.add(s);
            }
        }
        return uniqueResults;
    }

    /**
     * Re-ranks results by semantic similarity to source post.
     */
    private static List<Status> rerankBySimilarity(List<Status> uniqueResults, Status resolvedSourcePost) {
        if (resolvedSourcePost == null || uniqueResults.isEmpty()) {
            return uniqueResults;
        }

        try {
            PostSimilarityCalculator calc = new PostSimilarityCalculator();
            List<Status> corpus = new ArrayList<>(uniqueResults);
            corpus.add(resolvedSourcePost);
            calc.prepare(corpus);

            final Status finalSourcePost = resolvedSourcePost;
            uniqueResults.sort((a, b) -> {
                double simA = calc.calculateSimilarity(finalSourcePost, a);
                double simB = calc.calculateSimilarity(finalSourcePost, b);
                return Double.compare(simB, simA);
            });
        } catch (Exception e) {
            // Graceful fallback: if re-ranking fails, return unsorted results
            Log.w(TAG, "Re-ranking failed, returning unsorted results: " + e.getMessage());
        }

        return uniqueResults;
    }

    /**
     * Updates cache with search results, managing cache size.
     */
    private static void updateMoreLikeThisCache(String cacheKey, List<Status> results,
            Map<String, CachedSearchResult> moreLikeThisCache) {
        // Remove expired entries first to free up space
        synchronized (moreLikeThisCache) {
            moreLikeThisCache.entrySet()
                    .removeIf(entry -> entry.getValue().isExpired(MORE_LIKE_THIS_CACHE_DURATION_MS * 2));

            // Enforce size limit by removing oldest entries if needed
            while (moreLikeThisCache.size() >= MORE_LIKE_THIS_CACHE_MAX_SIZE) {
                var iterator = moreLikeThisCache.entrySet().iterator();
                if (iterator.hasNext()) {
                    iterator.next();
                    iterator.remove();
                } else {
                    break;
                }
            }

            moreLikeThisCache.put(cacheKey, new CachedSearchResult(results, System.currentTimeMillis()));
        }
    }

    /**
     * Generates a cache key from hashtags and keywords for More Like This searches.
     */
    private static String generateSearchCacheKey(List<String> hashtags, List<String> keywords) {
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
     */
    private static String buildSafeSearchQuery(List<String> hashtags, List<String> keywords) {
        // PRIORITY 1: Hashtags
        if (hashtags != null && !hashtags.isEmpty()) {
            String firstTag = hashtags.get(0);
            if (firstTag != null && !firstTag.isBlank()) {
                return firstTag.startsWith("#") ? firstTag : "#" + firstTag;
            }
        }

        // PRIORITY 2: Top keyword if it's valid
        if (keywords != null && !keywords.isEmpty()) {
            String topKeyword = keywords.get(0);
            if (topKeyword != null && isValidSearchKeyword(topKeyword)) {
                return topKeyword;
            }
        }

        return null;
    }

    /**
     * Validates a keyword for use in search.
     */
    private static boolean isValidSearchKeyword(String keyword) {
        if (keyword == null || keyword.isBlank())
            return false;

        // Length check: must be longer than 4 characters
        if (keyword.length() <= 4)
            return false;

        // Common stop-words that might escape the text processor
        String lowerKeyword = keyword.toLowerCase();
        Set<String> SEARCH_STOPWORDS = Set.of(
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
        return !SEARCH_STOPWORDS.contains(lowerKeyword);
    }

    /**
     * Pre-normalizes a list of hashtags into a Set for O(1) lookup.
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

    /**
     * Determines if an error should trigger a retry.
     * Records 429 responses in rate limit tracker for circuit breaker.
     */
    private boolean shouldRetry(ErrorResponse error, int retryAttempt, int maxRetries, String endpoint) {
        if (retryAttempt >= maxRetries) {
            return false;
        }

        if (error instanceof MastodonErrorResponse) {
            MastodonErrorResponse mError = (MastodonErrorResponse) error;
            int httpStatus = mError.httpStatus;

            // Handle 429 (rate limit) with exponential backoff
            if (httpStatus == 429) {
                // Record 429 response in rate limit tracker
                if (rateLimitTracker != null) {
                    rateLimitTracker.record429Response(endpoint);
                }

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

            if (httpStatus >= 500 || httpStatus == 0) {
                return true;
            }
            if (mError.underlyingException != null && mError.underlyingException instanceof java.io.IOException) {
                return true;
            }
        }

        return false;
    }
}
