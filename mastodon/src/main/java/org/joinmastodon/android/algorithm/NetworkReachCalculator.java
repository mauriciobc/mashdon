package org.joinmastodon.android.algorithm;

import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import org.joinmastodon.android.api.MastodonErrorResponse;
import org.joinmastodon.android.api.requests.accounts.GetAccountFollowing;
import org.joinmastodon.android.model.Account;
import org.joinmastodon.android.model.HeaderPaginationList;

import java.io.IOException;
import java.net.SocketTimeoutException;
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

    // Retry configuration
    private static final int MAX_RETRY_ATTEMPTS = 3;
    private static final long INITIAL_RETRY_DELAY_MS = 1000;
    private static final long MAX_RETRY_DELAY_MS = 10000;
    private static final double BACKOFF_MULTIPLIER = 2.0;

    private final String myAccountID;
    private final NetworkReachCache cache;
    private final Map<String, Integer> degreesCache = new ConcurrentHashMap<>();
    private final AtomicBoolean cacheReady = new AtomicBoolean(false);
    private final AtomicBoolean hasData = new AtomicBoolean(false);
    private final CountDownLatch cacheReadyLatch = new CountDownLatch(1);
    private final AtomicBoolean isPreloadingFirstDegree = new AtomicBoolean(false);
    private final Handler retryHandler = new Handler(Looper.getMainLooper());

    private enum ErrorType {
        RETRYABLE,
        NON_RETRYABLE,
        UNKNOWN
    }

    public static class CacheStatus {
        public final boolean ready;
        public final boolean hasData;
        public final int followingCount;

        public CacheStatus(boolean ready, boolean hasData, int followingCount) {
            this.ready = ready;
            this.hasData = hasData;
            this.followingCount = followingCount;
        }
        
        @Override
        public String toString() {
            return "CacheStatus{ready=" + ready + ", hasData=" + hasData + ", followingCount=" + followingCount + "}";
        }
    }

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
    
    public boolean hasCacheData() {
        if (hasData.get()) return true;
        // Check DB directly if flag is false (maybe preloaded from previous session)
        boolean dbHasData = !cache.getFollowing(myAccountID).isEmpty();
        if (dbHasData) hasData.set(true);
        return dbHasData;
    }

    public CacheStatus getCacheStatus() {
        boolean ready = cacheReady.get();
        boolean data = hasCacheData();
        int count = cache.getFollowing(myAccountID).size();
        return new CacheStatus(ready, data, count);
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
            markCacheReady(true);
            return;
        }
        
        // Atomic check-and-set: only the first caller starts the fetch
        if (isPreloadingFirstDegree.compareAndSet(false, true)) {
            Log.i(TAG, "Cache empty, fetching first degree connections...");
            fetchFollowing(null, 0, 1, null);
        } else {
            Log.d(TAG, "Preload already in progress, skipping duplicate fetch");
        }
    }

    private void markCacheReady(boolean withData) {
        if (withData) hasData.set(true);
        if (cacheReady.compareAndSet(false, true)) {
            cacheReadyLatch.countDown();
            Log.i(TAG, "Network reach cache marked as ready (hasData=" + withData + ")");
        }
    }
    
    private void fetchFollowing(String maxId, int pageCount, int retryAttempt, ErrorResponse lastError) {
        if (pageCount > 20) { // Safety limit: ~1600 accounts
            Log.w(TAG, "Reached page limit for fetching following");
            markCacheReady(true); // Mark as ready (we have data from previous pages)
            isPreloadingFirstDegree.set(false);
            return;
        }
        
        if (retryAttempt > 1) {
            Log.d(TAG, "Fetching page " + pageCount + ", retry attempt " + retryAttempt + "/" + MAX_RETRY_ATTEMPTS);
        }
        
        // Resolve actual Account ID from Session ID
        String targetAccountId = myAccountID;
        try {
            org.joinmastodon.android.api.session.AccountSession session = org.joinmastodon.android.api.session.AccountSessionManager.getInstance().getAccount(myAccountID);
            if (session != null && session.self != null && session.self.id != null) {
                targetAccountId = session.self.id;
                Log.d(TAG, "Resolved session ID " + myAccountID + " to account ID " + targetAccountId);
            } else {
                Log.w(TAG, "Could not resolve session ID " + myAccountID + " to account ID, using as is");
            }
        } catch (Exception e) {
            Log.w(TAG, "Error resolving account ID for session " + myAccountID + ": " + e.getMessage());
        }
        
        Log.d(TAG, "Requesting following for accountID: " + targetAccountId + " (maxId: " + maxId + ")");
        
        // Use the resolved targetAccountId for the API call, but keep using myAccountID (session ID) for executing the request context
        final String finalTargetAccountId = targetAccountId;
        
        new GetAccountFollowing(finalTargetAccountId, maxId, 80).setCallback(new Callback<HeaderPaginationList<Account>>() {
            @Override
            public void onSuccess(HeaderPaginationList<Account> result) {
                try {
                    if (result == null || result.isEmpty()) {
                        // No more results, cache is complete
                        boolean hadData = pageCount > 0; // If we fetched at least one page, we have data
                        markCacheReady(hadData); 
                        isPreloadingFirstDegree.set(false);
                        return;
                    }
                    
                    List<String> ids = new ArrayList<>();
                    for (Account a : result) {
                        if (a == null || a.id == null) continue;
                        ids.add(a.id);
                    }
                    // Update DB
                    cache.updateFollowing(myAccountID, ids);
                    if (pageCount == 0) {
                        Log.d(TAG, "Fetched and cached " + ids.size() + " accounts (first page)");
                    } else {
                        Log.v(TAG, "Fetched and cached " + ids.size() + " accounts (page " + pageCount + ")");
                    }
                    
                    // Mark cache as ready and having data after first page 
                    if (pageCount == 0) {
                        markCacheReady(true);
                    }
                    
                    // Fetch next page
                    String nextMaxId = result.getNextPageMaxID();
                    if (nextMaxId != null) {
                        fetchFollowing(nextMaxId, pageCount + 1, 1, null);
                    } else {
                        isPreloadingFirstDegree.set(false);
                    }
                } catch (Exception e) {
                    Log.e(TAG, "Unexpected error in fetchFollowing success handler", e);
                    isPreloadingFirstDegree.set(false);
                }
            }

            @Override
            public void onError(ErrorResponse error) {
                handleError(error, maxId, pageCount, retryAttempt);
            }
        }).exec(myAccountID);
    }

    private void handleError(ErrorResponse error, String maxId, int pageCount, int currentAttempt) {
        ErrorType errorType = classifyError(error);
        logErrorDetails(error, errorType, currentAttempt);

        if (errorType == ErrorType.RETRYABLE && currentAttempt < MAX_RETRY_ATTEMPTS) {
            long delay = (long) (INITIAL_RETRY_DELAY_MS * Math.pow(BACKOFF_MULTIPLIER, currentAttempt - 1));
            delay = Math.min(delay, MAX_RETRY_DELAY_MS);
            
            Log.i(TAG, String.format("Retrying fetch following in %dms (attempt %d/%d)", 
                delay, currentAttempt + 1, MAX_RETRY_ATTEMPTS));
                
            retryHandler.postDelayed(() -> 
                fetchFollowing(maxId, pageCount, currentAttempt + 1, error), delay);
        } else {
            Log.e(TAG, "Giving up on fetch following after " + currentAttempt + " attempts. Error type: " + errorType);
            
            // If we already have some data (pageCount > 0), we are partially successful
            // If we have no data (pageCount == 0), we failed completely
            boolean partialSuccess = pageCount > 0;
            
            markCacheReady(partialSuccess);
            isPreloadingFirstDegree.set(false);
        }
    }

    private ErrorType classifyError(ErrorResponse error) {
        if (error instanceof MastodonErrorResponse) {
            int status = ((MastodonErrorResponse) error).httpStatus;
            if (status >= 500 && status < 600) return ErrorType.RETRYABLE; // Server errors
            if (status == 429) return ErrorType.RETRYABLE; // Rate limit
            if (status == 401 || status == 403 || status == 404) return ErrorType.NON_RETRYABLE; // Auth/Client errors
            // 400 and others
        }
        
        // Check underlying exception
        Throwable cause = null;
        if (error instanceof MastodonErrorResponse) {
            cause = ((MastodonErrorResponse) error).underlyingException;
        }
        
        if (cause instanceof IOException || cause instanceof SocketTimeoutException) {
            return ErrorType.RETRYABLE; // Network errors
        }
        
        return ErrorType.UNKNOWN;
    }

    private void logErrorDetails(ErrorResponse error, ErrorType type, int attempt) {
        String message = "Fetch following error (attempt " + attempt + "): ";
        if (error instanceof MastodonErrorResponse) {
            MastodonErrorResponse mer = (MastodonErrorResponse) error;
            message += String.format("HTTP %d - %s", mer.httpStatus, mer.error);
            if (mer.underlyingException != null) {
                message += "\nCause: " + mer.underlyingException.getMessage();
            }
        } else {
            message += error.toString();
        }
        message += " [Type: " + type + "]";
        
        if (type == ErrorType.RETRYABLE) {
            Log.w(TAG, message);
        } else {
            Log.e(TAG, message);
        }
    }
}
