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
 * Handles fetching posts from various sources (scope, hashtags, extended cache, "More Like This").
 * 
 * This class encapsulates all pantry fetching logic, including:
 * - Scope fetching (home, local, federated, list)
 * - Hashtag timeline fetching
 * - Extended fetch from cache (when fetchHoursBack > 0)
 * - "More Like This" search
 * - Retry logic and error handling
 */
class PantryFetcher {
    private static final String TAG = "PantryFetcher";
    
    // Duration to cache "More Like This" search results to prevent rate limiting
    private static final long MORE_LIKE_THIS_CACHE_DURATION_MS = 30 * 1000; // 30 seconds
    
    private final String accountID;
    private final ScheduledExecutorService scheduledExecutor;
    private final ConcurrentHashMap<String, CachedSearchResult> moreLikeThisCache;
    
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
     * @param accountID The Mastodon account ID
     * @param scheduledExecutor Executor for retry logic
     * @param moreLikeThisCache Cache for "More Like This" search results (shared with FeedEngineImpl)
     */
    PantryFetcher(String accountID, ScheduledExecutorService scheduledExecutor,
                 ConcurrentHashMap<String, CachedSearchResult> moreLikeThisCache) {
        this.accountID = accountID;
        this.scheduledExecutor = scheduledExecutor;
        this.moreLikeThisCache = moreLikeThisCache;
    }
    
    /**
     * Fetches posts from pantry sources (scope, hashtags, extended cache, "More Like This").
     * 
     * This is the main entry point for pantry fetching. It coordinates parallel fetching
     * from multiple sources and merges results with deduplication.
     * 
     * @param config Pantry configuration (scope, hashtags, extended fetch settings)
     * @param kitchenConfig Kitchen configuration (for "More Like This" search)
     * @param maxId Pagination token (null = initial load)
     * @param minId Refresh token (null = standard load)
     * @param count Maximum number of posts to fetch
     * @param logger Decision logger for tracking fetch decisions
     * @param taskCancelled Cancellation signal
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
                    maxId != null ? maxId : "null", minId != null ? minId : "null", count, maxId == null && minId == null));
        }
        
        // Use thread-safe lists for concurrent access
        List<Status> scopeResults = new CopyOnWriteArrayList<>();
        List<Status> hashtagResults = new CopyOnWriteArrayList<>();
        List<Status> moreLikeThisResults = new CopyOnWriteArrayList<>();
        
        // Check if extended fetch is enabled (only on initial load, not pagination or refresh)
        // Extended fetch now works with ANY scope (home, local, federated, list)
        boolean extendedFetchSucceeded = false;
        if (!ignoreExtendedFetch && config.fetchHoursBack > 0 && maxId == null && minId == null) {
            List<Status> extendedResult = fetchPantryExtended(config, kitchenConfig, count, logger, taskCancelled);
            if (!extendedResult.isEmpty()) {
                scopeResults.addAll(extendedResult);
                extendedFetchSucceeded = true;
            }
        }
        
        // Track active requests to cancel them on timeout or manual cancellation
        List<MastodonAPIRequest<?>> activeRequests = Collections.synchronizedList(new ArrayList<>());
        AtomicBoolean isTimedOut = new AtomicBoolean(false);
        
        // Determine number of tasks
        int hashtagCount = (config.hashtagsInclude != null) ? Math.min(config.hashtagsInclude.size(), 3) : 0;
        int scopeTasks = extendedFetchSucceeded ? 0 : 1;
        int totalTasks = scopeTasks + hashtagCount;
        
        CountDownLatch latch = new CountDownLatch(totalTasks);
        
        // 1. Main Scope Fetch with pagination (only if extended fetch didn't already do it)
        if (!extendedFetchSucceeded) {
            fetchScopeWithPagination(config, count, scopeResults, latch, isTimedOut, accountID, scheduledExecutor, maxId, minId);
        }
        
        // 2. Hashtags Fetch (only on first page, not when paginating/refreshing history with maxId)
        // Note: For refresh (minId), we might want to refresh hashtags too, but for now logic is kept to fetch on first page.
        // Actually if minId is present (refresh), we probably want fresh hashtag results too.
        // But the original logic was: "if (hashtagCount > 0 && maxId == null)".
        // If we are refreshing (minId != null, maxId == null), we SHOULD fetch hashtags.
        if (hashtagCount > 0 && maxId == null) {
            for (int i = 0; i < hashtagCount; i++) {
                // Hashtag API supports min_id/max_id too but fetchHashtag helper signature uses maxId.
                // We should probably update fetchHashtag too if we want true refresh on invalidation.
                // For now, let's keep basic hashtag fetch or update it if needed.
                // Passing minId to hashtag fetch if we updated it.
                // Assuming we just fetch latest (maxId=null) for hashtags on refresh for now.
                MastodonAPIRequest<?> tagReq = fetchHashtag(config.hashtagsInclude.get(i), null, count, hashtagResults,
                        latch, isTimedOut, accountID, scheduledExecutor);
                if (tagReq != null)
                    activeRequests.add(tagReq);
            }
        } else {
            // When paginating (maxId != null), skip hashtag fetches and just count down
            for (int i = 0; i < hashtagCount; i++) {
                latch.countDown();
            }
        }
        
        // 3. More Like This Search (only on first page/refresh, not when paginating)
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
                    // Cancellation is fine, just continue
                } catch (Exception e) {
                    // Graceful fallback: log error but continue with feed normal
                    Log.w(TAG, "More Like This search failed (continuing with feed normal): " + e.getMessage());
                    if (logger != null) {
                        logger.logFallback("More Like This search exception: " + e.toString());
                    }
                }
            }
        }
        
        // Calculate timeout dynamically: base 30s + 10s per hashtag request
        long timeoutSeconds = 30L + (hashtagCount * 10L);
        boolean completed = latch.await(timeoutSeconds, TimeUnit.SECONDS);
        
        if (!completed || taskCancelled.get() || Thread.interrupted()) {
            if (!completed)
                isTimedOut.set(true);
            Log.w(TAG, String.format(
                    "Pantry fetch stopped (timeout=%b, cancelled=%b). Tasks completed: %d/%d. Fetched scope: %d, tags: %d, moreLikeThis: %d",
                    isTimedOut.get(), taskCancelled.get(), totalTasks - (int) latch.getCount(), totalTasks,
                    scopeResults.size(), hashtagResults.size(), moreLikeThisResults.size()));
            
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
            if (FeedChefUtils.hasMatchingHashtag(s, excludeSet)) {
                continue;
            }
            if (seenIds.add(s.id)) {
                unique.add(s);
            }
        }
        
        // Add hashtag results (likely more relevant if explicitly searched)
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
        
        int deduplicatedCount = unique.size();
        
        // Log warning if filtering removed all scope posts
        if (unique.isEmpty() && !scopeResults.isEmpty() && hashtagResults.isEmpty()) {
            Log.w(TAG, String.format("Hashtag filter removed all %d scope posts. Required hashtags: %s",
                    scopeResults.size(), config.hashtagsInclude));
        }
        
        logger.endPantry(fetchedCount, deduplicatedCount, unique.size());
        return unique;
    }
    
    /**
     * Fetches an extended corpus using cache-first strategy for home, or API pagination for other scopes.
     * Called when PantryConfig.fetchHoursBack > 0 on initial page load.
     * 
     * For scope="home":
     *   Uses LocalPostRepository.getHybridPosts() to combine:
     *   - Cached posts from the last N hours (fast, no API calls)
     *   - Fresh posts from API (if fetchFreshOnTop is enabled)
     * 
     * For other scopes (local, federated, list):
     *   Uses API pagination to fetch posts until reaching the time cutoff.
     * 
     * @return List of posts, or empty list if fetch failed (caller should fallback)
     */
    private List<Status> fetchPantryExtended(FeedRecipe.PantryConfig config,
                                            FeedRecipe.KitchenConfig kitchenConfig, int count,
                                            FeedDecisionLogger logger, AtomicBoolean taskCancelled)
            throws InterruptedException {
        
        // For home timeline, use the cached hybrid approach
        if ("home".equals(config.scope)) {
            return fetchPantryExtendedFromCache(config, count, taskCancelled);
        }
        
        // For other scopes (local, federated, list), fetch via API with time-based pagination
        return fetchPantryExtendedFromAPI(config, count, taskCancelled);
    }
    
    /**
     * Fetches extended corpus from cache (only works for home timeline).
     */
    private List<Status> fetchPantryExtendedFromCache(FeedRecipe.PantryConfig config, int count,
                                                      AtomicBoolean taskCancelled)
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
                        Log.w(TAG, "Extended fetch (cache) failed: " + error);
                        latch.countDown();
                    }
                });
        
        // Wait with timeout
        boolean completed = latch.await(45, TimeUnit.SECONDS);
        
        if (taskCancelled.get() || Thread.interrupted()) {
            throw new InterruptedException("Extended fetch cancelled");
        }
        
        if (!completed) {
            Log.w(TAG, "Extended fetch (cache) timed out");
            return new ArrayList<>();
        }
        
        List<Status> result = resultRef.get();
        Log.d(TAG, "Extended fetch (cache) completed: " + result.size() + " posts for " + config.fetchHoursBack + "h");
        return result;
    }
    
    /**
     * Fetches extended corpus from API with time-based pagination.
     * Used for scopes that don't have cache support (local, federated, list).
     */
    private List<Status> fetchPantryExtendedFromAPI(FeedRecipe.PantryConfig config, int count,
                                                    AtomicBoolean taskCancelled)
            throws InterruptedException {
        final int API_PAGE_SIZE = 40;
        final int MAX_PAGES = 15; // Allow up to 600 posts for extended fetch
        final long TIMEOUT_MS = 60000; // 60 seconds total timeout
        
        java.time.Instant cutoff = java.time.Instant.now().minus(config.fetchHoursBack, java.time.temporal.ChronoUnit.HOURS);
        
        List<Status> allPosts = new ArrayList<>();
        String currentMaxId = null;
        int pagesFetched = 0;
        long startTime = System.currentTimeMillis();
        boolean reachedCutoff = false;
        
        Log.d(TAG, "Extended fetch (API) starting for scope=" + config.scope + 
              ", hours=" + config.fetchHoursBack + ", cutoff=" + cutoff);
        
        while (!reachedCutoff && pagesFetched < MAX_PAGES) {
            // Check cancellation
            if (taskCancelled.get() || Thread.interrupted()) {
                throw new InterruptedException("Extended fetch cancelled");
            }
            
            // Check timeout
            if (System.currentTimeMillis() - startTime > TIMEOUT_MS) {
                Log.w(TAG, "Extended fetch (API) timeout after " + pagesFetched + " pages, " + allPosts.size() + " posts");
                break;
            }
            
            // Fetch one page
            List<Status> pageResult = fetchScopeSync(config.scope, config.listId, currentMaxId, null, API_PAGE_SIZE, accountID);
            
            if (pageResult == null || pageResult.isEmpty()) {
                Log.d(TAG, "Extended fetch (API) reached end of timeline at page " + pagesFetched);
                break;
            }
            
            pagesFetched++;
            
            // Process posts and check time cutoff
            // For boosts: use the BOOST date (status.createdAt), not the original post date
            // A boost made 1 hour ago should be included even if the original post is old
            for (Status status : pageResult) {
                // Use the status createdAt (for boosts, this is when it was boosted)
                // This is the correct behavior because we want posts that APPEARED in the
                // timeline within the time window, not necessarily posts that were CREATED
                java.time.Instant timelineDate = status.createdAt;
                if (timelineDate == null) {
                    allPosts.add(status);
                    continue;
                }
                
                if (timelineDate.isAfter(cutoff)) {
                    allPosts.add(status);
                } else {
                    // Found a post older than cutoff, stop fetching
                    reachedCutoff = true;
                    break;
                }
            }
            
            // Get oldest ID for next page
            currentMaxId = findOldestStatusId(pageResult);
            if (currentMaxId == null) {
                break;
            }
            
            // Small delay between API calls to be nice to the server
            if (!reachedCutoff && pagesFetched < MAX_PAGES) {
                Thread.sleep(100);
            }
        }
        
        Log.d(TAG, "Extended fetch (API) completed: " + allPosts.size() + " posts in " + pagesFetched + 
              " pages, scope=" + config.scope + ", hours=" + config.fetchHoursBack +
              ", reachedCutoff=" + reachedCutoff);
        
        return allPosts;
    }
    
    /**
     * Fetches scope with automatic pagination until the requested count is reached.
     */
    private static void fetchScopeWithPagination(FeedRecipe.PantryConfig config, int requestedCount,
                                                List<Status> result, CountDownLatch latch, AtomicBoolean isTimedOut,
                                                String accountID, ScheduledExecutorService scheduledExecutor,
                                                String initialMaxId, String minId) {
        final int API_PAGE_SIZE = 40; // Mastodon API max is 40
        final long PAGINATION_TIMEOUT_MS = 20000; // 20 seconds max for pagination
        final int MAX_PAGES = 5; // Safety limit
        int effectiveRequestedCount = Math.max(requestedCount, 80);
        
        // Run pagination in a separate thread to not block
        scheduledExecutor.execute(() -> {
            try {
                String currentMaxId = initialMaxId;
                int pagesFetched = 0;
                long startTime = System.currentTimeMillis();
                
                while (result.size() < effectiveRequestedCount && pagesFetched < MAX_PAGES) {
                    // Check for timeout or cancellation
                    if (isTimedOut.get() || Thread.currentThread().isInterrupted()) {
                        break;
                    }
                    
                    // Check timeout
                    if (System.currentTimeMillis() - startTime > PAGINATION_TIMEOUT_MS) {
                        break;
                    }
                    
                    // Make synchronous API call
                    List<Status> pageResult = fetchScopeSync(config.scope, config.listId, currentMaxId, minId, API_PAGE_SIZE, accountID);
                    
                    if (pageResult == null || pageResult.isEmpty()) {
                        break;
                    }
                    
                    result.addAll(pageResult);
                    pagesFetched++;
                    
                    // Get the oldest status ID for next page pagination
                    String oldestId = findOldestStatusId(pageResult);
                    if (oldestId == null) {
                        break;
                    }
                    currentMaxId = oldestId;
                }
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
    private static List<Status> fetchScopeSync(String scope, String listId, String maxId, String minId, int count, String accountID) {
        try {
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
                    innerLatch.countDown();
                }
                
                @Override
                public void onError(ErrorResponse error) {
                    Log.w(TAG, "Sync fetch error: " + error);
                    innerLatch.countDown();
                }
            };
            
            MastodonAPIRequest<?> req = switch (scope) {
                case "home" -> new GetHomeTimeline(maxId, minId, count, null, null).setCallback(cb);
                case "local" -> new GetPublicTimeline(true, false, maxId, minId, count, null, null).setCallback(cb);
                case "federated" -> new GetPublicTimeline(false, false, maxId, minId, count, null, null).setCallback(cb);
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
                innerLatch.await(15, TimeUnit.SECONDS);
            }
            
            return success.get() ? result : null;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return null;
        }
    }
    
    /**
     * Finds the ID of the chronologically oldest status in the list.
     */
    private static String findOldestStatusId(List<Status> statuses) {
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
     * Fetches hashtag timeline with retry logic.
     */
    private static MastodonAPIRequest<?> fetchHashtag(String tag, String maxId, int count, List<Status> result,
                                                     CountDownLatch latch, AtomicBoolean isTimedOut,
                                                     String accountID, ScheduledExecutorService scheduledExecutor) {
        return fetchHashtagWithRetry(tag, maxId, count, result, latch, isTimedOut, 0, accountID, scheduledExecutor);
    }
    
    private static MastodonAPIRequest<?> fetchHashtagWithRetry(String tag, String maxId, int count, List<Status> result,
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
    private static List<Status> fetchMoreLikeThisSearch(FeedRecipe.KitchenConfig config, FeedDecisionLogger logger,
                                                        AtomicBoolean taskCancelled, Status sourcePost,
                                                        String accountID, ScheduledExecutorService scheduledExecutor,
                                                        ConcurrentHashMap<String, CachedSearchResult> moreLikeThisCache)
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
     * @param sourcePost Existing source post (may be null)
     * @param sourceStatusId Source status ID to fetch if sourcePost is null
     * @param accountID Account ID for API call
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
     * @param cacheKey Cache key for the search
     * @param moreLikeThisCache Cache map
     * @return Cached results if available and not expired, null otherwise
     */
    private static List<Status> checkMoreLikeThisCache(String cacheKey,
                                                       ConcurrentHashMap<String, CachedSearchResult> moreLikeThisCache) {
        CachedSearchResult cached = moreLikeThisCache.get(cacheKey);
        if (cached != null && !cached.isExpired(MORE_LIKE_THIS_CACHE_DURATION_MS)) {
            return new ArrayList<>(cached.results); // Return copy to avoid modification
        }
        return null;
    }
    
    /**
     * Executes hashtag and keyword searches for "More Like This".
     * 
     * @param hashtags List of hashtags to search
     * @param keywords List of keywords to search
     * @param taskCancelled Cancellation signal
     * @param accountID Account ID for API calls
     * @param logger Decision logger
     * @return List of search results
     * @throws InterruptedException if search is cancelled
     */
    private static List<Status> executeMoreLikeThisSearches(List<String> hashtags, List<String> keywords,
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
        long timeoutSeconds = 15L;
        boolean completed = searchLatch.await(timeoutSeconds, TimeUnit.SECONDS);
        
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
    private static void executeHashtagSearches(List<String> hashtags, int hashtagSearchCount,
                                              List<Status> searchResults, CountDownLatch searchLatch,
                                              AtomicBoolean isTimedOut, AtomicBoolean taskCancelled,
                                              List<MastodonAPIRequest<?>> activeRequests, String accountID,
                                              FeedDecisionLogger logger) {
        for (int i = 0; i < hashtagSearchCount; i++) {
            String hashtag = hashtags.get(i);
            String query = hashtag.startsWith("#") ? hashtag : "#" + hashtag;
            
            MastodonAPIRequest<?> req = new GetSearchResults(query, GetSearchResults.Type.STATUSES, false, null, 0, 0)
                    .limit(20)
                    .setCallback(new Callback<SearchResults>() {
                        @Override
                        public void onSuccess(SearchResults results) {
                            if (!isTimedOut.get() && !taskCancelled.get() && results.statuses != null) {
                                searchResults.addAll(results.statuses);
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
    private static void executeKeywordSearch(List<String> keywords, int keywordSearchCount,
                                           List<Status> searchResults, CountDownLatch searchLatch,
                                           AtomicBoolean isTimedOut, AtomicBoolean taskCancelled,
                                           List<MastodonAPIRequest<?>> activeRequests, String accountID,
                                           FeedDecisionLogger logger) {
        if (keywordSearchCount > 0 && !keywords.isEmpty()) {
            String query = buildSafeSearchQuery(Collections.emptyList(), keywords);
            
            if (query == null) {
                searchLatch.countDown();
            } else {
                MastodonAPIRequest<?> req = new GetSearchResults(query, GetSearchResults.Type.STATUSES, false, null, 0,
                        0)
                        .limit(20)
                        .setCallback(new Callback<SearchResults>() {
                            @Override
                            public void onSuccess(SearchResults results) {
                                if (!isTimedOut.get() && !taskCancelled.get() && results.statuses != null) {
                                    searchResults.addAll(results.statuses);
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
    private static void handleMoreLikeThisSearchError(ErrorResponse error, String searchTerm, FeedDecisionLogger logger) {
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
                                               ConcurrentHashMap<String, CachedSearchResult> moreLikeThisCache) {
        // Limit cache size before adding new entry
        if (moreLikeThisCache.size() >= MORE_LIKE_THIS_CACHE_MAX_SIZE) {
            // Remove oldest expired entries first
            moreLikeThisCache.entrySet()
                    .removeIf(entry -> entry.getValue().isExpired(MORE_LIKE_THIS_CACHE_DURATION_MS * 2));
            
            // If still at capacity, remove arbitrary entry (simple eviction)
            if (moreLikeThisCache.size() >= MORE_LIKE_THIS_CACHE_MAX_SIZE) {
                String keyToRemove = moreLikeThisCache.keySet().iterator().next();
                moreLikeThisCache.remove(keyToRemove);
            }
        }
        
        moreLikeThisCache.put(cacheKey, new CachedSearchResult(results, System.currentTimeMillis()));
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
     */
    private static boolean shouldRetry(ErrorResponse error, int retryAttempt, int maxRetries) {
        if (retryAttempt >= maxRetries) {
            return false;
        }
        
        if (error instanceof MastodonErrorResponse) {
            MastodonErrorResponse mError = (MastodonErrorResponse) error;
            int httpStatus = mError.httpStatus;
            if (httpStatus >= 500 || httpStatus == 429 || httpStatus == 0) {
                return true;
            }
            if (mError.underlyingException != null && mError.underlyingException instanceof java.io.IOException) {
                return true;
            }
        }
        
        return false;
    }
}
