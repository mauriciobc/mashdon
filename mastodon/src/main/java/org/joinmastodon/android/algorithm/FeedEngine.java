package org.joinmastodon.android.algorithm;

import org.joinmastodon.android.model.FeedRecipe;
import org.joinmastodon.android.model.Status;

import java.util.List;

public interface FeedEngine {
    void processFeed(FeedRecipe recipe, FeedEngineCallback callback);
    
    /**
     * Processes a feed recipe with pagination support.
     * 
     * @param recipe The feed recipe configuration to process
     * @param maxId The maximum status ID to fetch (exclusive). 
     *              If null, fetches from the beginning (initial page).
     *              For pagination, pass the ID of the last status from previous page.
     * @param count Maximum number of statuses to return. 
     *              Valid range: 1-80 (API limit). 
     *              Values outside this range may be clamped by the API.
     * @param callback Callback to receive stage updates and final results
     */
    void processFeed(FeedRecipe recipe, String maxId, int count, FeedEngineCallback callback);
    void cancel();

    NetworkReachCalculator getNetworkReachCalculator();

    interface FeedEngineCallback {
        void onStageComplete(Stage stage, List<Status> intermediate);
        void onComplete(List<Status> finalFeed);
        void onError(Exception e);
    }

    enum Stage { PANTRY, DIET, KITCHEN, RENDERING }
}

