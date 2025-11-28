package org.joinmastodon.android.algorithm;

import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import org.joinmastodon.android.api.MastodonErrorResponse;
import org.joinmastodon.android.api.requests.accounts.GetAccountFollowing;
import org.joinmastodon.android.model.Account;
import org.joinmastodon.android.model.HeaderPaginationList;

import org.joinmastodon.android.api.session.AccountSession;
import org.joinmastodon.android.api.session.AccountSessionManager;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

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

    // Optimization (Future): If this ever causes OOMs, switch Map<String, Integer> to sparse arrays
    // (e.g., two parallel arrays int[] hashCodes and int[] values) or a specialized Trove/HPPC map.
    // But for now, ConcurrentHashMap is acceptable.
    private final Map<String, Integer> degreesCache = new ConcurrentHashMap<>();
    
    private enum State { IDLE, LOADING, READY, ERROR }
    private volatile State currentState = State.IDLE;
    private volatile boolean hasData = false;
    
    private final CountDownLatch cacheReadyLatch = new CountDownLatch(1);
    
    private final ExecutorService executor;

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

    private static class FetchResult {
        final List<String> ids;
        final String nextMaxId;
        final boolean isError;
        final boolean canRetry;
        final ErrorResponse error;

        private FetchResult(List<String> ids, String nextMaxId) {
            this.ids = ids;
            this.nextMaxId = nextMaxId;
            this.isError = false;
            this.canRetry = false;
            this.error = null;
        }

        private FetchResult(ErrorResponse error, boolean canRetry) {
            this.ids = null;
            this.nextMaxId = null;
            this.isError = true;
            this.canRetry = canRetry;
            this.error = error;
        }

        static FetchResult success(HeaderPaginationList<Account> result) {
            List<String> ids = new ArrayList<>();
            if (result != null) {
                for (Account a : result) {
                    if (a != null && a.id != null) ids.add(a.id);
                }
            }
            String next = result != null ? result.getNextPageMaxID() : null;
            return new FetchResult(ids, next);
        }

        static FetchResult error(ErrorResponse e) {
            boolean retryable = isRetryable(e);
            return new FetchResult(e, retryable);
        }
        
        private static boolean isRetryable(ErrorResponse error) {
            if (error instanceof MastodonErrorResponse) {
                int status = ((MastodonErrorResponse) error).httpStatus;
                if (status >= 500 && status < 600) return true; // Server errors
                if (status == 429) return true; // Rate limit
                if (status >= 400 && status < 500) return false; // All client errors (4xx)
            }
            
            // Check underlying exception
            Throwable cause = null;
            if (error instanceof MastodonErrorResponse) {
                cause = ((MastodonErrorResponse) error).underlyingException;
            }
            
            if (cause instanceof IOException) {
                return true; // Network errors (SocketTimeoutException extends IOException)
            }
            
            return false; // Unknown -> assume not retryable or handle as fatal to be safe, or true to be resilient? 
            // Original logic returned UNKNOWN. Let's default to false to avoid infinite retries on unknown errors, 
            // or true if we want to be aggressive. 
            // The original logic had UNKNOWN. 
            // Let's stick to: if we don't know it's safe to retry, we probably shouldn't, or maybe we should?
            // Typically unknown network errors might be retryable.
            // But let's stick to the specific checks.
        }
        
        static FetchResult timeout() {
            return new FetchResult(null, true);
        }

        static FetchResult interrupted() {
            return new FetchResult(null, false);
        }
    }

    public NetworkReachCalculator(String accountID) {
        this.myAccountID = accountID;
        this.cache = new NetworkReachCache(accountID);
        degreesCache.put(myAccountID, 0);
        
        this.executor = Executors.newSingleThreadExecutor(r -> {
            Thread t = new Thread(r, "NetworkReach-" + myAccountID.hashCode());
            t.setDaemon(true);
            return t;
        });
    }

    /**
     * Returns whether the first-degree cache has been populated.
     * This can be used to decide how to handle unknown degrees.
     */
    public boolean isCacheReady() {
        return currentState == State.READY;
    }
    
    public boolean hasCacheData() {
        if (hasData) return true;
        // Check DB directly if flag is false (maybe preloaded from previous session)
        boolean dbHasData = !cache.getFollowing(myAccountID).isEmpty();
        if (dbHasData) hasData = true;
        return dbHasData;
    }

    public CacheStatus getCacheStatus() {
        boolean ready = (currentState == State.READY);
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
        if (currentState == State.READY) return true;
        try {
            return cacheReadyLatch.await(timeoutMs, TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Log.w(TAG, "Interrupted while waiting for cache", e);
            Thread.currentThread().interrupt();
            return currentState == State.READY;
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
        if (currentState == State.READY || currentState == State.LOADING) return;
        
        // Check cache first
        List<String> following = cache.getFollowing(myAccountID);
        if (!following.isEmpty()) {
            hasData = true;
            currentState = State.READY;
            cacheReadyLatch.countDown();
            Log.d(TAG, "Cache hit for first degree connections (" + following.size() + ")");
            return;
        }
        
        synchronized (this) {
            if (currentState == State.IDLE || currentState == State.ERROR) {
                currentState = State.LOADING;
                Log.i(TAG, "Cache empty, fetching first degree connections...");
                executor.execute(this::executeFetchLoop);
            }
        }
    }

    private void executeFetchLoop() {
        try {
            // 1. Resolve Identity ONCE
            String realAccountId = resolveAccountId();
            String maxId = null;
            int page = 0;
            
            // 2. The Loop
            while (page < 20) {
                FetchResult result = fetchPageBlocking(realAccountId, maxId);
                
                if (result.isError) {
                    if (result.canRetry) {
                        result = retryWithBackoff(realAccountId, maxId, page);
                    }
                    if (result.isError) {
                        throw new IOException("Failed after retries on page " + page);
                    }
                }
                
                cache.updateFollowing(myAccountID, result.ids);
                hasData = true;
                
                if (page == 0) {
                    currentState = State.READY;
                    cacheReadyLatch.countDown();
                    Log.d(TAG, "Fetched and cached " + result.ids.size() + " accounts (first page)");
                } else {
                    Log.v(TAG, "Fetched and cached " + result.ids.size() + " accounts (page " + page + ")");
                }
                
                if (result.nextMaxId == null) break; // Done
                maxId = result.nextMaxId;
                page++;
            }
            
            currentState = State.READY;
            Log.i(TAG, "Network reach calculation completed successfully");
            
        } catch (Exception e) {
            Log.e(TAG, "Reach calculation failed", e);
            if (!hasData) {
                currentState = State.ERROR; 
            }
            // If we have partial data, we stay in whatever state we were (likely READY if page > 0)
        }
    }

    private String resolveAccountId() {
        try {
            AccountSession session = AccountSessionManager.getInstance().getAccount(myAccountID);
            if (session != null && session.self != null && session.self.id != null) {
                Log.d(TAG, "Resolved session ID " + myAccountID + " to account ID " + session.self.id);
                return session.self.id;
            }
        } catch (Exception e) {
            Log.w(TAG, "Error resolving account ID", e);
        }
        Log.w(TAG, "Could not resolve session ID " + myAccountID + " to account ID, using as is");
        return myAccountID;
    }

    private FetchResult fetchPageBlocking(String accountId, String maxId) {
        CountDownLatch latch = new CountDownLatch(1);
        AtomicReference<FetchResult> ref = new AtomicReference<>();
        
        new GetAccountFollowing(accountId, maxId, 80)
            .setCallback(new Callback<>() {
                @Override
                public void onSuccess(HeaderPaginationList<Account> r) {
                    ref.set(FetchResult.success(r));
                    latch.countDown();
                }
                @Override
                public void onError(ErrorResponse e) {
                    ref.set(FetchResult.error(e));
                    latch.countDown();
                }
            }).exec(myAccountID);
        
        try {
            if (!latch.await(15, TimeUnit.SECONDS)) {
                return FetchResult.timeout();
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return FetchResult.interrupted();
        }
        
        return ref.get();
    }
    
    private FetchResult retryWithBackoff(String accountId, String maxId, int page) {
        for (int attempt = 1; attempt <= MAX_RETRY_ATTEMPTS; attempt++) {
            long delay = (long) (INITIAL_RETRY_DELAY_MS * Math.pow(BACKOFF_MULTIPLIER, attempt - 1));
            delay = Math.min(delay, MAX_RETRY_DELAY_MS);
            
            Log.i(TAG, String.format("Retrying fetch following page %d in %dms (attempt %d/%d)", 
                page, delay, attempt, MAX_RETRY_ATTEMPTS));
                
            try {
                Thread.sleep(delay);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return FetchResult.interrupted();
            }
            
            FetchResult result = fetchPageBlocking(accountId, maxId);
            if (!result.isError) return result;
            if (!result.canRetry) return result; // Fatal error
        }
        return new FetchResult(null, true); // Failed after retries
    }
}
