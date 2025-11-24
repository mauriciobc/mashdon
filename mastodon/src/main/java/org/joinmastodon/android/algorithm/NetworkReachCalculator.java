package org.joinmastodon.android.algorithm;

import android.util.Log;

import org.joinmastodon.android.api.requests.accounts.GetAccountFollowing;
import org.joinmastodon.android.model.Account;
import org.joinmastodon.android.model.FeedRecipe;
import org.joinmastodon.android.model.HeaderPaginationList;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import me.grishka.appkit.api.Callback;
import me.grishka.appkit.api.ErrorResponse;

public class NetworkReachCalculator {
    private static final String TAG = "NetworkReachCalc";
    private static final long DEFAULT_CACHE_TIMEOUT_MS = 3000; // 3 seconds default timeout
    
    private final String myAccountID;
    private final NetworkReachCache cache;
    private final Map<String, Integer> degreesCache = new ConcurrentHashMap<>();
    private final AtomicBoolean cacheReady = new AtomicBoolean(false);
    private final CountDownLatch cacheReadyLatch = new CountDownLatch(1);
    private final AtomicBoolean isPreloadingFirstDegree = new AtomicBoolean(false);

    public NetworkReachCalculator(String accountID) {
        this.myAccountID = accountID;
        this.cache = new NetworkReachCache(accountID);
        degreesCache.put(myAccountID, 0);
    }

    /**
     * Returns whether the first-degree cache has been populated.
     * This can be used to decide how to handle unknown degrees.
     */
    public boolean isCacheReady() {
        return cacheReady.get();
    }

    /**
     * Blocks until the cache is ready or the timeout expires.
     * @param timeoutMs Maximum time to wait in milliseconds
     * @return true if cache became ready, false if timeout expired
     */
    public boolean awaitCacheReady(long timeoutMs) {
        if (cacheReady.get()) return true;
        try {
            return cacheReadyLatch.await(timeoutMs, TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Log.w(TAG, "Interrupted while waiting for cache", e);
            Thread.currentThread().interrupt();
            return cacheReady.get();
        }
    }

    /**
     * Blocks until the cache is ready or the default timeout (3s) expires.
     * @return true if cache became ready, false if timeout expired
     */
    public boolean awaitCacheReady() {
        return awaitCacheReady(DEFAULT_CACHE_TIMEOUT_MS);
    }

    public int calculateDegrees(String targetAccountID, int maxSearchDepth) {
        if (targetAccountID == null) return -1;
        if (targetAccountID.equals(myAccountID)) return 0;
        if (degreesCache.containsKey(targetAccountID)) {
            return degreesCache.get(targetAccountID);
        }

        int degree = cache.getDegree(myAccountID, targetAccountID, maxSearchDepth);
        
        if (degree != -1) {
            degreesCache.put(targetAccountID, degree);
        }
        
        return degree;
    }

    public void preloadFirstDegree() {
        // Check if cache is already ready
        if (cacheReady.get()) {
            Log.d(TAG, "Cache already ready, skipping preload");
            return;
        }
        
        // Check if we have any following data
        List<String> following = cache.getFollowing(myAccountID);
        if (!following.isEmpty()) {
            Log.d(TAG, "Cache hit for first degree connections (" + following.size() + ")");
            markCacheReady();
            return;
        }
        
        // Atomic check-and-set: only the first caller starts the fetch
        if (isPreloadingFirstDegree.compareAndSet(false, true)) {
            Log.d(TAG, "Cache empty, fetching first degree connections...");
            fetchFollowing(null, 0);
        } else {
            Log.d(TAG, "Preload already in progress, skipping duplicate fetch");
        }
    }

    private void markCacheReady() {
        if (cacheReady.compareAndSet(false, true)) {
            cacheReadyLatch.countDown();
            Log.d(TAG, "Network reach cache marked as ready");
        }
    }
    
    private void fetchFollowing(String maxId, int pageCount) {
        if (pageCount > 20) { // Safety limit: ~1600 accounts
            Log.w(TAG, "Reached page limit for fetching following");
            markCacheReady(); // Mark as ready even if we hit the limit
            // Clear the preloading flag to allow retry if needed
            isPreloadingFirstDegree.set(false);
            return;
        }
        
        new GetAccountFollowing(myAccountID, maxId, 80).setCallback(new Callback<HeaderPaginationList<Account>>() {
            @Override
            public void onSuccess(HeaderPaginationList<Account> result) {
                try {
                    if (result == null || result.isEmpty()) {
                        markCacheReady(); // No more results, cache is complete
                        // Clear the preloading flag when fetch completes
                        isPreloadingFirstDegree.set(false);
                        return;
                    }
                    
                    List<String> ids = new ArrayList<>();
                    for (Account a : result) {
                        if (a == null || a.id == null) {
                            // Skip accounts with invalid data
                            continue;
                        }
                        ids.add(a.id);
                    }
                    // Update DB
                    cache.updateFollowing(myAccountID, ids);
                    Log.d(TAG, "Fetched and cached " + ids.size() + " following accounts (page " + pageCount + ")");
                    
                    // Mark cache as ready after first page - this allows filtering to proceed
                    // while remaining pages continue to load in background
                    if (pageCount == 0) {
                        markCacheReady();
                    }
                    
                    // Fetch next page
                    String nextMaxId = result.getNextPageMaxID();
                    if (nextMaxId != null) {
                        fetchFollowing(nextMaxId, pageCount + 1);
                    } else {
                        // All pages fetched, clear the preloading flag
                        isPreloadingFirstDegree.set(false);
                    }
                } catch (Exception e) {
                    Log.e(TAG, "Unexpected error in fetchFollowing success handler", e);
                    // Clear flag on unexpected errors
                    isPreloadingFirstDegree.set(false);
                }
            }

            @Override
            public void onError(ErrorResponse error) {
                Log.e(TAG, "Error fetching following: " + error);
                // Mark as ready even on error so we don't block forever
                markCacheReady();
                // Clear the preloading flag to allow retry if needed
                isPreloadingFirstDegree.set(false);
            }
        }).exec(myAccountID);
    }
}

