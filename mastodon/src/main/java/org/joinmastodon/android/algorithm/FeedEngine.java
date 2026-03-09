package org.joinmastodon.android.algorithm;

import org.joinmastodon.android.model.FeedRecipe;
import org.joinmastodon.android.model.Status;

import java.util.List;

public interface FeedEngine {
    enum RequestMode {
        INITIAL_FAST,
        REFRESH_NEWER,
        PAGINATION_OLDER
    }

    void processFeed(FeedRecipe recipe, FeedEngineCallback callback);

    void processFeed(FeedRecipe recipe, String maxId, int count, FeedEngineCallback callback);

    void processFeed(FeedRecipe recipe, RequestMode mode, String maxId, String sinceId, int count, FeedEngineCallback callback);

    void cancel();

    NetworkReachCalculator getNetworkReachCalculator();

    void shutdown();

    interface FeedEngineCallback {
        default void onStageComplete(Stage stage, List<Status> intermediate) {}

        /**
         * Called when processing is complete with the final sorted/filtered feed.
         * 
         * @deprecated Use {@link #onCompleteWithResult(FeedResult)} for proper
         *             pagination support.
         */
        @Deprecated
        default void onComplete(List<Status> finalFeed) {}

        default void onCompleteWithResult(FeedResult result) {
            onComplete(result.items);
        }

        /**
         * Called when the background full-window fetch has completed and the timeline cache
         * is updated. Use this to replace the displayed list with the full ordered result.
         * Only invoked for time-window recipes after the initial fast path (first 20 items).
         */
        default void onTimelineCacheUpdated(FeedResult fullResult) {}

        void onError(Exception e);
    }

    enum Stage {
        PANTRY, DIET, KITCHEN, RENDERING
    }
}
