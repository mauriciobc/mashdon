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
    private static final int PAGE_SIZE = 100; // Be reasonable with memory
    private static final int MAX_PAGES = 10;  // Safety break to prevent infinite loops

    /**
     * Fetches all cached posts from the last week asynchronously.
     *
     * @param accountId The account ID to fetch posts for
     * @param callback Callback to receive the result or error
     */
    public void getAllCachedPosts(String accountId, Callback<List<Status>> callback) {
        // For now, fetch Home Timeline from cache
        // We can try to fetch a large number, e.g., 200-500
        getRecentPosts(accountId, 24 * 7, callback); // Last week
    }

    /**
     * Fetches cached posts from the last N hours, handling pagination automatically.
     */
    public void getRecentPosts(String accountId, int hours, Callback<List<Status>> callback) {
        if (callback == null) return;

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
                    if (status.createdAt == null) continue;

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
}
