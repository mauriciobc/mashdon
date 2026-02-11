package org.joinmastodon.android.workers;

import android.util.Log;

import org.joinmastodon.android.algorithm.FeedEngine;
import org.joinmastodon.android.algorithm.FeedEngineImpl;
import org.joinmastodon.android.algorithm.FeedResult;
import org.joinmastodon.android.api.BackgroundJobCoordinator;
import org.joinmastodon.android.api.MastodonAPIController;
import org.joinmastodon.android.api.session.AccountSessionManager;
import org.joinmastodon.android.api.session.FeedRecipeStorage;
import org.joinmastodon.android.model.FeedRecipe;
import org.joinmastodon.android.model.Status;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import me.grishka.appkit.api.Callback;
import me.grishka.appkit.api.ErrorResponse;

public class TimelineRefreshWorker {
    private static final String TAG = "TimelineRefreshWorker";

    private final String accountID;
    private final String recipeId;
    private final boolean isAlgorithmic;

    private TimelineRefreshWorker(String accountId, String recipeId) {
        this.accountID = accountId;
        this.recipeId = recipeId;
        this.isAlgorithmic = recipeId == null || recipeId.isEmpty();
    }

    public void execute() {
        Log.d(TAG, "Starting background refresh for account: " + accountID + ", recipe: " + recipeId);

        if (isAlgorithmic) {
            refreshAlgorithmicTimeline();
        } else {
            refreshRecipeTimeline();
        }
    }

    private void refreshAlgorithmicTimeline() {
        // For algorithmic timeline, just trigger a refresh via the existing mechanism
        // The actual work is done by the existing HomeTimelineFragment logic
        Log.d(TAG, "Algorithmic timeline refresh delegated to existing fragment logic");
        // We don't actually execute the refresh here - the fragment handles it
    }

    private void refreshRecipeTimeline() {
        if (recipeId == null || recipeId.isEmpty()) {
            Log.e(TAG, "Recipe ID is null or empty");
            return;
        }

        try {
            FeedRecipeStorage storage = new FeedRecipeStorage(
                    org.joinmastodon.android.MastodonApp.context, accountID);
            FeedRecipe recipe = storage.getRecipeById(recipeId).orElse(null);

            if (recipe == null) {
                Log.e(TAG, "Recipe not found: " + recipeId);
                return;
            }

            Log.d(TAG, "Starting recipe timeline refresh for recipe: " + recipeId);

            FeedEngineImpl engine = new FeedEngineImpl(accountID);
            CountDownLatch latch = new CountDownLatch(1);
            final AtomicReference<List<Status>> result = new AtomicReference<>();
            final AtomicReference<String> error = new AtomicReference<>();

            engine.processFeed(recipe, null, 20, new FeedEngine.FeedEngineCallback() {
                @Override
                public void onStageComplete(FeedEngine.Stage stage, List<Status> intermediate) {
                    Log.d(TAG, "Recipe refresh stage: " + stage + ", items: " + intermediate.size());
                }

                @Override
                public void onComplete(List<Status> statuses) {
                    result.set(statuses);
                    latch.countDown();
                }

                @Override
                public void onCompleteWithResult(FeedResult feedResult) {
                    Log.d(TAG, "Recipe refresh completed with " +
                            (feedResult.items != null ? feedResult.items.size() : 0) + " items");
                    result.set(feedResult.items != null ? feedResult.items : new ArrayList<>());
                    latch.countDown();
                }

                @Override
                public void onError(Exception e) {
                    error.set(e.getMessage());
                    Log.e(TAG, "Recipe refresh error: " + e.getMessage(), e);
                    latch.countDown();
                }
            });

            boolean completed = latch.await(45, TimeUnit.SECONDS);

            if (!completed) {
                Log.w(TAG, "Recipe refresh timed out");
                return;
            }

            if (error.get() != null) {
                Log.e(TAG, "Recipe refresh failed: " + error.get());
                return;
            }

            // Cache results
            List<Status> statuses = result.get();
            if (statuses != null && !statuses.isEmpty()) {
                AccountSessionManager.get(accountID)
                        .getCacheController()
                        .putHomeTimeline(statuses, true);
                Log.d(TAG, "Cached " + statuses.size() + " statuses from recipe refresh");
            }

            Log.d(TAG, "Recipe refresh completed successfully");

        } catch (Exception e) {
            Log.e(TAG, "Error during recipe timeline refresh", e);
        }
    }

    public static void enqueueRefresh(String accountId, String recipeId) {
        if (accountId == null) {
            Log.e(TAG, "Cannot enqueue refresh - null accountId");
            return;
        }

        if (recipeId == null || recipeId.isEmpty()) {
            Log.w(TAG,
                    "Ignoring enqueueRefresh for null/empty recipeId (algorithmic timeline refresh not supported via worker)");
            return;
        }

        // Use BackgroundJobCoordinator for background execution
        String jobType = "timeline_refresh_" + accountId + (recipeId != null ? "_" + recipeId : "");

        BackgroundJobCoordinator.getInstance().submitBackgroundJob(() -> {
            TimelineRefreshWorker worker = new TimelineRefreshWorker(accountId, recipeId);
            worker.execute();
        }, jobType);

        Log.d(TAG, "Enqueued background refresh work: " + jobType);
    }

    public static void cancelRefresh(String accountId, String recipeId) {
        if (accountId == null) {
            return;
        }

        String jobType = "timeline_refresh_" + accountId + (recipeId != null ? "_" + recipeId : "");
        BackgroundJobCoordinator.getInstance().cancelAllJobsOfType(jobType);
        Log.d(TAG, "Cancelled background refresh work: " + jobType);
    }

    public static void cancelAllRefreshes() {
        BackgroundJobCoordinator.getInstance().cancelAllJobsOfType("timeline_refresh");
        Log.d(TAG, "Cancelled all timeline refresh work");
    }
}
