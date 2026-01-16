package org.joinmastodon.android.algorithm;

import android.util.Log;

import org.joinmastodon.android.api.CacheController;
import org.joinmastodon.android.api.MastodonErrorResponse;
import org.joinmastodon.android.api.session.AccountSessionManager;
import org.joinmastodon.android.model.CacheablePaginatedResponse;
import org.joinmastodon.android.model.Status;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;

import me.grishka.appkit.api.Callback;
import me.grishka.appkit.api.ErrorResponse;

public class LocalPostRepository {
    private static final String TAG = "LocalPostRepository";
    private static final int PAGE_SIZE = 40; // Match API limit to avoid cache misses
    private static final int MAX_PAGES = 60; // Allow deeper history (up to 2400 posts)
    private static final int CHUNK_SIZE = 200; // Process in chunks to avoid OOM

    /**
     * Fetches all cached posts from the last week asynchronously.
     *
     * @param accountId The account ID to fetch posts for
     * @param callback  Callback to receive the result or error
     */
    public void getAllCachedPosts(String accountId, Callback<List<Status>> callback) {
        // For now, fetch Home Timeline from cache
        // We can try to fetch a large number, e.g., 200-500
        getRecentPosts(accountId, 24 * 7, callback); // Last week
    }

    /**
     * Fetches cached posts from the last N hours, handling pagination
     * automatically.
     */
    public void getRecentPosts(String accountId, int hours, Callback<List<Status>> callback) {
        if (callback == null)
            return;

        // 1. Resolve Dependencies (Ideally, inject these)
        AccountSessionManager sessionManager = AccountSessionManager.getInstance();
        if (sessionManager == null) {
            callback.onError(new MastodonErrorResponse("SessionManager unavailable", 0, null));
            return;
        }

        var account = sessionManager.getAccount(accountId);
        if (account == null) {
            callback.onError(new MastodonErrorResponse("Account not found", 0, null));
            return;
        }

        CacheController cache = account.getCacheController();
        if (cache == null) {
            callback.onError(new MastodonErrorResponse("Cache unavailable", 0, null));
            return;
        }

        // 2. Define Time Window
        final Instant cutoff = Instant.now().minus(hours, ChronoUnit.HOURS);

        // 3. Start Recursive Fetch
        List<Status> accumulator = new ArrayList<>();
        fetchRecursive(cache, null, cutoff, accumulator, 0, callback);
    }

    private void fetchRecursive(CacheController cache,
            String maxId,
            Instant cutoff,
            List<Status> accumulator,
            int pageCount,
            Callback<List<Status>> finalCallback) {

        // Safety Break: Don't scan forever
        if (pageCount >= MAX_PAGES) {
            Log.w(TAG, "Hit max page limit (" + MAX_PAGES + ") while fetching history. Returning partial results.");
            finalCallback.onSuccess(accumulator);
            return;
        }

        cache.getHomeTimeline(maxId, PAGE_SIZE, false, new Callback<>() {
            @Override
            public void onSuccess(CacheablePaginatedResponse<List<Status>> response) {
                if (response == null || response.items == null || response.items.isEmpty()) {
                    // End of cache
                    finalCallback.onSuccess(accumulator);
                    return;
                }

                boolean hitCutoff = false;
                String nextMaxId = null;

                for (Status status : response.items) {
                    if (status.createdAt == null)
                        continue;

                    if (status.createdAt.isAfter(cutoff)) {
                        accumulator.add(status);
                        nextMaxId = status.id; // Keep tracking the ID for pagination
                    } else {
                        // We found a post older than the cutoff. We can stop.
                        hitCutoff = true;
                        // Don't break immediately if you want to be exhaustive about
                        // out-of-order posts, but for cache, breaking here is usually safe.
                        break;
                    }
                }

                if (!hitCutoff && response.maxID != null && !response.maxID.equals(maxId)) {
                    // We haven't hit the time limit, and there are more pages.
                    // Recurse.
                    fetchRecursive(cache, response.maxID, cutoff, accumulator, pageCount + 1, finalCallback);
                } else {
                    // We are done.
                    finalCallback.onSuccess(accumulator);
                }
            }

            @Override
            public void onError(ErrorResponse error) {
                Log.e(TAG, "Error fetching page " + pageCount + ": " + error);
                // Fail gracefully: return what we have so far instead of crashing the feature
                if (!accumulator.isEmpty()) {
                    finalCallback.onSuccess(accumulator);
                } else {
                    finalCallback.onError(error);
                }
            }
        });
    }

    /**
     * Result of hybrid fetch containing both posts and metadata.
     */
    public static class HybridFetchResult {
        public final List<Status> posts;
        public final String nextMaxId; // For pagination
        public final boolean hasMore; // More pages available
        public final int cacheHits; // Posts from cache
        public final int apiFetches; // Posts from API

        public HybridFetchResult(List<Status> posts, String nextMaxId, boolean hasMore,
                int cacheHits, int apiFetches) {
            this.posts = posts;
            this.nextMaxId = nextMaxId;
            this.hasMore = hasMore;
            this.cacheHits = cacheHits;
            this.apiFetches = apiFetches;
        }
    }

    /**
     * Fetches posts using a hybrid strategy: cache for historical data + fresh API
     * call.
     * This is the recommended method for algorithmic timelines that need a large
     * corpus.
     *
     * Strategy:
     * 1. First, fetch from cache for older posts within the time window
     * 2. Then, if fetchFresh is true, fetch from API to get fresh posts
     * 3. Deduplicate by status ID
     *
     * @param accountId  Account to fetch for
     * @param hours      How many hours back to include from cache (e.g., 8)
     * @param maxId      For pagination: fetch posts older than this ID. Null for
     *                   initial load.
     * @param apiCount   How many posts to request from API (20-80)
     * @param fetchFresh Whether to call the API for fresh data (true) or cache-only
     *                   (false)
     * @param callback   Result callback with merged posts (newest first)
     */
    public void getHybridPosts(String accountId, int hours, String maxId, int apiCount,
            boolean fetchFresh, Callback<HybridFetchResult> callback) {
        if (callback == null)
            return;

        // Resolve dependencies
        AccountSessionManager sessionManager = AccountSessionManager.getInstance();
        if (sessionManager == null) {
            callback.onError(new MastodonErrorResponse("SessionManager unavailable", 0, null));
            return;
        }

        var account = sessionManager.getAccount(accountId);
        if (account == null) {
            callback.onError(new MastodonErrorResponse("Account not found", 0, null));
            return;
        }

        CacheController cache = account.getCacheController();
        if (cache == null) {
            callback.onError(new MastodonErrorResponse("Cache unavailable", 0, null));
            return;
        }

        // Define time window for cache fetch
        final Instant cutoff = Instant.now().minus(hours, ChronoUnit.HOURS);

        // Use LinkedHashSet to deduplicate while preserving order
        final java.util.LinkedHashSet<String> seenIds = new java.util.LinkedHashSet<>();
        final List<Status> mergedPosts = new ArrayList<>();
        final int[] stats = new int[2]; // [0] = cacheHits, [1] = apiFetches

        // Step 1: Fetch from cache first (this is the primary source for extended
        // fetch)
        List<Status> cacheAccumulator = new ArrayList<>();
        fetchRecursiveForHybrid(cache, maxId, cutoff, cacheAccumulator, 0, new Callback<>() {
            @Override
            public void onSuccess(List<Status> cachedPosts) {
                stats[0] = cachedPosts.size();
                Log.d(TAG, "Hybrid fetch: got " + cachedPosts.size() + " posts from cache");

                // Add cached posts to merged result (deduplicate)
                for (Status s : cachedPosts) {
                    if (seenIds.add(s.id)) {
                        mergedPosts.add(s);
                    }
                }

                // Step 2: Optionally fetch fresh posts from API
                if (fetchFresh && maxId == null) {
                    // Only fetch fresh when not paginating
                    cache.getHomeTimeline(null, apiCount, true, new Callback<>() {
                        @Override
                        public void onSuccess(CacheablePaginatedResponse<List<Status>> response) {
                            if (response != null && response.items != null) {
                                stats[1] = response.items.size();
                                Log.d(TAG, "Hybrid fetch: got " + response.items.size() + " fresh posts from API");

                                // Add fresh posts at the beginning (they're newer)
                                List<Status> freshPosts = new ArrayList<>();
                                for (Status s : response.items) {
                                    if (seenIds.add(s.id)) {
                                        freshPosts.add(s);
                                    }
                                }

                                // Prepend fresh posts
                                freshPosts.addAll(mergedPosts);
                                mergedPosts.clear();
                                mergedPosts.addAll(freshPosts);
                            }

                            // Find oldest post for pagination
                            String nextPage = findOldestId(mergedPosts);
                            boolean hasMore = !mergedPosts.isEmpty();

                            callback.onSuccess(new HybridFetchResult(
                                    mergedPosts, nextPage, hasMore, stats[0], stats[1]));
                        }

                        @Override
                        public void onError(ErrorResponse error) {
                            // API failed but we have cache data - still return success
                            Log.w(TAG, "Hybrid fetch: API call failed, using cache only: " + error);
                            String nextPage = findOldestId(mergedPosts);
                            boolean hasMore = !mergedPosts.isEmpty();

                            callback.onSuccess(new HybridFetchResult(
                                    mergedPosts, nextPage, hasMore, stats[0], 0));
                        }
                    });
                } else {
                    // Cache-only mode or pagination
                    String nextPage = findOldestId(mergedPosts);
                    boolean hasMore = !mergedPosts.isEmpty();

                    callback.onSuccess(new HybridFetchResult(
                            mergedPosts, nextPage, hasMore, stats[0], 0));
                }
            }

            @Override
            public void onError(ErrorResponse error) {
                Log.e(TAG, "Hybrid fetch: cache fetch failed: " + error);
                callback.onError(error);
            }
        });
    }

    /**
     * Helper to find the oldest status ID in a list (for pagination).
     */
    private String findOldestId(List<Status> posts) {
        if (posts == null || posts.isEmpty())
            return null;

        Status oldest = null;
        for (Status s : posts) {
            if (s.createdAt == null)
                continue;
            if (oldest == null || s.createdAt.isBefore(oldest.createdAt)) {
                oldest = s;
            }
        }
        return oldest != null ? oldest.id : null;
    }

    /**
     * Checks if enough memory is available to continue fetching.
     * Returns false if memory usage would exceed dynamic safety limit.
     * 
     * Uses a dynamic threshold (5% of max memory) instead of a fixed limit to
     * allow larger fetches on devices with more available memory, while still
     * maintaining a safety net for low-memory devices.
     */
    private boolean isMemoryAvailable() {
        Runtime runtime = Runtime.getRuntime();
        long usedMemory = runtime.totalMemory() - runtime.freeMemory();
        long maxMemory = runtime.maxMemory();
        long availableMemory = maxMemory - usedMemory;
        
        // Dynamic threshold: 5% of max memory (e.g., 12MB on 256MB heap)
        // In a 4GB RAM device (app heap ~256MB+), this reserves ~12MB of buffer
        // Android kills the app if it exceeds the heap, but a fixed 50MB was too conservative
        long dynamicThreshold = (long) (maxMemory * 0.05);
        
        // Safety floor: never less than 50MB (allows dynamic threshold to work on most devices)
        // Still protects very low-memory devices while being less restrictive than 10MB
        long finalThreshold = Math.max(dynamicThreshold, 50 * 1024 * 1024);
        
        boolean available = availableMemory > finalThreshold;
        if (!available) {
            Log.w(TAG, String.format("Memory check failed: available=%dMB, threshold=%dMB, used=%dMB, max=%dMB",
                    availableMemory / (1024 * 1024),
                    finalThreshold / (1024 * 1024),
                    usedMemory / (1024 * 1024),
                    maxMemory / (1024 * 1024)));
        }
        return available;
    }

    /**
     * Recursive cache fetch for hybrid mode with memory-aware chunking.
     * Processes posts in chunks and checks memory availability to prevent OOM.
     */
    private void fetchRecursiveForHybrid(CacheController cache,
            String maxId,
            Instant cutoff,
            List<Status> accumulator,
            int pageCount,
            Callback<List<Status>> finalCallback) {
        // Safety Break: Max pages limit
        if (pageCount >= MAX_PAGES) {
            Log.w(TAG, "Hybrid fetch: hit max page limit (" + MAX_PAGES + ")");
            finalCallback.onSuccess(accumulator);
            return;
        }
        
        // Memory check: Stop if we're running low on memory
        // Check every chunk (every 5 pages = ~200 posts)
        if (pageCount > 0 && pageCount % 5 == 0) {
            if (!isMemoryAvailable()) {
                Log.w(TAG, "Hybrid fetch: stopping due to low memory after " + pageCount + 
                        " pages, " + accumulator.size() + " posts");
                finalCallback.onSuccess(accumulator);
                return;
            }
        }

        cache.getHomeTimeline(maxId, PAGE_SIZE, false, new Callback<>() {
            @Override
            public void onSuccess(CacheablePaginatedResponse<List<Status>> response) {
                if (response == null || response.items == null || response.items.isEmpty()) {
                    finalCallback.onSuccess(accumulator);
                    return;
                }

                boolean hitCutoff = false;

                for (Status status : response.items) {
                    if (status.createdAt == null)
                        continue;

                    if (status.createdAt.isAfter(cutoff)) {
                        accumulator.add(status);
                        
                        // Check memory after each chunk of posts
                        if (accumulator.size() % CHUNK_SIZE == 0) {
                            if (!isMemoryAvailable()) {
                                Log.w(TAG, "Hybrid fetch: stopping due to low memory after " + 
                                        accumulator.size() + " posts");
                                finalCallback.onSuccess(accumulator);
                                return;
                            }
                        }
                    } else {
                        hitCutoff = true;
                        break;
                    }
                }

                if (!hitCutoff && response.maxID != null && !response.maxID.equals(maxId)) {
                    fetchRecursiveForHybrid(cache, response.maxID, cutoff, accumulator,
                            pageCount + 1, finalCallback);
                } else {
                    finalCallback.onSuccess(accumulator);
                }
            }

            @Override
            public void onError(ErrorResponse error) {
                Log.e(TAG, "Hybrid fetch page " + pageCount + " error: " + error);
                if (!accumulator.isEmpty()) {
                    finalCallback.onSuccess(accumulator);
                } else {
                    finalCallback.onError(error);
                }
            }
        });
    }
}
