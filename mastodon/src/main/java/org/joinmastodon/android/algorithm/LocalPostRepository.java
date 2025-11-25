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
     * Fetches cached posts from the last N hours asynchronously.
     * 
     * @param accountId The account ID to fetch posts for
     * @param hours Number of hours to look back
     * @param callback Callback to receive the result or error
     */
    public void getRecentPosts(String accountId, int hours, Callback<List<Status>> callback) {
        if (callback == null) {
            Log.e(TAG, "Callback cannot be null");
            return;
        }

        try {
            AccountSessionManager sessionManager = AccountSessionManager.getInstance();
            if (sessionManager == null) {
                callback.onError(new MastodonErrorResponse("AccountSessionManager not available", 0, null));
                return;
            }

            var account = sessionManager.getAccount(accountId);
            if (account == null) {
                callback.onError(new MastodonErrorResponse("Account not found: " + accountId, 0, null));
                return;
            }

            CacheController cache = account.getCacheController();
            if (cache == null) {
                callback.onError(new MastodonErrorResponse("CacheController not available for account: " + accountId, 0, null));
                return;
            }

            final Instant cutoff = Instant.now().minus(hours, ChronoUnit.HOURS);
            
            // We want to load from cache only, not network
            // forceReload = false
            // We request a decent amount, e.g. 300 posts
            cache.getHomeTimeline(null, 300, false, new Callback<CacheablePaginatedResponse<List<Status>>>() {
                @Override
                public void onSuccess(CacheablePaginatedResponse<List<Status>> response) {
                    List<Status> result = new ArrayList<>();
                    
                    if (response != null && response.items != null) {
                        for (Status status : response.items) {
                            // Filter by time (hours) and ensure createdAt is not null
                            if (status != null && status.createdAt != null && status.createdAt.isAfter(cutoff)) {
                                result.add(status);
                            }
                        }
                    }
                    
                    callback.onSuccess(result);
                }

                @Override
                public void onError(ErrorResponse error) {
                    Log.e(TAG, "Error fetching cached posts: " + error);
                    callback.onError(error);
                }
            });
        } catch (Exception e) {
            Log.e(TAG, "Exception while fetching cached posts", e);
            callback.onError(new MastodonErrorResponse("Unexpected error: " + e.getMessage(), 0, e));
        }
    }
}

