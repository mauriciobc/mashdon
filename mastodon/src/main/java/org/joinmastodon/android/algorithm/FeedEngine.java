package org.joinmastodon.android.algorithm;

import org.joinmastodon.android.model.FeedRecipe;
import org.joinmastodon.android.model.Status;

import java.util.List;

public interface FeedEngine {
    void processFeed(FeedRecipe recipe, FeedEngineCallback callback);

    /**
     * Processes a feed recipe with pagination support.
     * 
     * @param recipe   The feed recipe configuration to process
     * @param maxId    The maximum status ID to fetch (exclusive).
     *                 If null, fetches from the beginning (initial page).
     *                 For pagination, pass the ID of the last status from previous
     *                 page.
     * @param count    Maximum number of statuses to return.
     *                 Valid range: 1-80 (API limit).
     *                 Values outside this range may be clamped by the API.
     * @param callback Callback to receive stage updates and final results
     */
    void processFeed(FeedRecipe recipe, String maxId, int count, FeedEngineCallback callback);

    /**
     * Processes a feed recipe with pagination and refresh support.
     *
     * @param recipe   The feed recipe configuration to process
     * @param maxId    The maximum status ID to fetch (exclusive) - for fetching older posts (history).
     * @param minId    The minimum status ID to fetch (exclusive) - for fetching newer posts (refresh).
     * @param count    Maximum number of statuses to return.
     * @param callback Callback to receive stage updates and final results
     */
    void processFeed(FeedRecipe recipe, String maxId, String minId, int count, FeedEngineCallback callback);

    void cancel();

    NetworkReachCalculator getNetworkReachCalculator();

    void shutdown();

    interface FeedEngineCallback {
        void onStageComplete(Stage stage, List<Status> intermediate);

        /**
         * Called when processing is complete with the final sorted/filtered feed.
         * 
         * @deprecated Use {@link #onCompleteWithResult(FeedResult)} for proper
         *             pagination support.
         */
        @Deprecated
        void onComplete(List<Status> finalFeed);

        /**
         * Called when processing is complete with full result including pagination
         * info.
         * Default implementation delegates to {@link #onComplete(List)} for backward
         * compatibility.
         * 
         * @param result The feed result containing sorted items and pagination
         *               information
         */
        default void onCompleteWithResult(FeedResult result) {
            onComplete(result.items);
        }

        void onError(Exception e);
    }

    enum Stage {
        PANTRY, DIET, KITCHEN, RENDERING
    }
}
