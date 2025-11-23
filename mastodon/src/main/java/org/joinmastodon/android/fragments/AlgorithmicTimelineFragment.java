package org.joinmastodon.android.fragments;

import org.joinmastodon.android.algorithm.EngagementTimelineAlgorithm;
import org.joinmastodon.android.algorithm.TimelineAlgorithm;
import org.joinmastodon.android.model.Status;

import java.util.List;

public class AlgorithmicTimelineFragment extends HomeTimelineFragment {

    private final TimelineAlgorithm algorithm = new EngagementTimelineAlgorithm();

    @Override
    protected void onDataLoaded(List<Status> data, boolean hasMore) {
        if (data != null && !data.isEmpty()) {
            data = algorithm.sort(data);
        }
        super.onDataLoaded(data, hasMore);
    }
    
    // We might need to override other methods where data is added to ensure it's sorted, 
    // but onDataLoaded is the main entry point for the initial load and pagination.
    // For loadNewPosts and onGapClick in HomeTimelineFragment, they also call prependItems or insert items.
    // Ideally HomeTimelineFragment would have a hook for sorting, but since we are extending it,
    // we might need to copy-paste some logic if we want those to be sorted too, 
    // or just accept that "new posts" might not be strictly algorithmically sorted until a full reload.
    // However, the plan said "Override onDataLoaded or doLoadData". 
    // Let's look at HomeTimelineFragment again to see if we can intercept the data before it's added in other places.
    // In HomeTimelineFragment:
    // loadNewPosts calls prependItems(toAdd, true);
    // onGapClick calls adapter.notifyItemRangeInserted...
    
    // For now, overriding onDataLoaded covers the main use case. 
    // If we want to be thorough, we should probably intercept the data in the callbacks in HomeTimelineFragment,
    // but those are anonymous inner classes.
    // A cleaner way would be if HomeTimelineFragment had a method `processData(List<Status> data)` that we could override.
    // But it doesn't.
    
    // Let's stick to onDataLoaded for now as per the plan. 
    // Wait, HomeTimelineFragment.onDataLoaded calls super.onDataLoaded which calls data.addAll(loaded).
    // So modifying the list passed to super.onDataLoaded is correct for the initial load and pagination (if doLoadData calls onDataLoaded).
    // HomeTimelineFragment.doLoadData calls onDataLoaded. Correct.
}
