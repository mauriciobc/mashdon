package org.joinmastodon.android.algorithm;

import org.joinmastodon.android.model.FeedRecipe;
import org.joinmastodon.android.model.Status;

import java.util.List;

public interface FeedEngine {
    void processFeed(FeedRecipe recipe, FeedEngineCallback callback);
    void processFeed(FeedRecipe recipe, String maxID, int count, FeedEngineCallback callback);
    void cancel();

    interface FeedEngineCallback {
        void onStageComplete(Stage stage, List<Status> intermediate);
        void onComplete(List<Status> finalFeed);
        void onError(Exception e);
    }

    enum Stage { PANTRY, DIET, KITCHEN, RENDERING }
}

