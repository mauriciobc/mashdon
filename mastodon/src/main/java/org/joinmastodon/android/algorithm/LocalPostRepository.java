package org.joinmastodon.android.algorithm;

import android.util.Log;

import org.joinmastodon.android.api.CacheController;
import org.joinmastodon.android.api.session.AccountSessionManager;
import org.joinmastodon.android.model.CacheablePaginatedResponse;
import org.joinmastodon.android.model.Status;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import me.grishka.appkit.api.Callback;
import me.grishka.appkit.api.ErrorResponse;

public class LocalPostRepository {
    private static final String TAG = "LocalPostRepository";

    public List<Status> getAllCachedPosts(String accountId) {
        // For now, fetch Home Timeline from cache
        // We can try to fetch a large number, e.g., 200-500
        return getRecentPosts(accountId, 24 * 7); // Last week? Or just count based
    }

    public List<Status> getRecentPosts(String accountId, int hours) {
        final List<Status> result = new ArrayList<>();
        final CountDownLatch latch = new CountDownLatch(1);

        CacheController cache = AccountSessionManager.getInstance().getAccount(accountId).getCacheController();
        
        // We want to load from cache only, not network
        // forceReload = false
        // We request a decent amount, e.g. 300 posts
        cache.getHomeTimeline(null, 300, false, new Callback<CacheablePaginatedResponse<List<Status>>>() {
            @Override
            public void onSuccess(CacheablePaginatedResponse<List<Status>> response) {
                if (response.items != null) {
                    result.addAll(response.items);
                }
                latch.countDown();
            }

            @Override
            public void onError(ErrorResponse error) {
                Log.e(TAG, "Error fetching cached posts: " + error);
                latch.countDown();
            }
        });

        try {
            latch.await(5, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Log.e(TAG, "Interrupted waiting for cached posts", e);
        }

        return result;
    }
}

