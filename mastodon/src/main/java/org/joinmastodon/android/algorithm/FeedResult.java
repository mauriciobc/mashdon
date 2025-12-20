package org.joinmastodon.android.algorithm;

import org.joinmastodon.android.model.Status;

import java.util.Collections;
import java.util.List;
import java.util.Map;

/**
 * Result wrapper for FeedEngine operations.
 * Contains both the processed feed results and pagination information.
 */
public class FeedResult {
    /**
     * The processed and sorted feed items.
     */
    public final List<Status> items;
    
    /**
     * The maxID to use for fetching the next page.
     * This is the ID of the chronologically oldest item from the raw API response,
     * NOT from the sorted/processed results.
     * 
     * This ensures proper pagination regardless of how the results are sorted or filtered.
     */
    public final String nextPageMaxID;
    
    /**
     * Whether there are more items available beyond this page.
     * True if the API returned at least the requested number of results (indicating more data likely exists).
     * False if fewer items were returned than requested, indicating the end of the feed.
     */
    public final boolean hasMore;
    
    /**
     * Map of status ID to computed score.
     * Used for cross-page score comparison and viewport statistics.
     * This is a sidecar to avoid modifying the immutable Status objects.
     */
    public final Map<String, Double> scoreMap;
    
    public FeedResult(List<Status> items, String nextPageMaxID, boolean hasMore) {
        this(items, nextPageMaxID, hasMore, Collections.emptyMap());
    }
    
    public FeedResult(List<Status> items, String nextPageMaxID, boolean hasMore, Map<String, Double> scoreMap) {
        this.items = items;
        this.nextPageMaxID = nextPageMaxID;
        this.hasMore = hasMore;
        this.scoreMap = scoreMap != null ? scoreMap : Collections.emptyMap();
    }
}
