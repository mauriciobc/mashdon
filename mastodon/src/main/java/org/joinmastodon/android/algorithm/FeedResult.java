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
    
    /**
     * Whether fallback mode was activated due to empty feed.
     * True if filters were relaxed to recover posts from an empty result.
     */
    public final boolean fallbackActivated;
    
    /**
     * Reason why fallback was activated (e.g., "keyword_blocklist_relaxed").
     * Null if fallback was not activated.
     */
    public final String fallbackReason;
    
    /**
     * Set of status IDs that have score > P90 threshold (hot posts).
     * Used to display 🔥 badge in UI.
     */
    public final java.util.Set<String> hotPostIds;
    
    public FeedResult(List<Status> items, String nextPageMaxID, boolean hasMore) {
        this(items, nextPageMaxID, hasMore, Collections.emptyMap(), false, null, Collections.emptySet());
    }
    
    public FeedResult(List<Status> items, String nextPageMaxID, boolean hasMore, Map<String, Double> scoreMap) {
        this(items, nextPageMaxID, hasMore, scoreMap, false, null, Collections.emptySet());
    }
    
    public FeedResult(List<Status> items, String nextPageMaxID, boolean hasMore, Map<String, Double> scoreMap,
                     boolean fallbackActivated, String fallbackReason) {
        this(items, nextPageMaxID, hasMore, scoreMap, fallbackActivated, fallbackReason, Collections.emptySet());
    }
    
    public FeedResult(List<Status> items, String nextPageMaxID, boolean hasMore, Map<String, Double> scoreMap,
                     boolean fallbackActivated, String fallbackReason, java.util.Set<String> hotPostIds) {
        this.items = items;
        this.nextPageMaxID = nextPageMaxID;
        this.hasMore = hasMore;
        this.scoreMap = scoreMap != null ? scoreMap : Collections.emptyMap();
        this.fallbackActivated = fallbackActivated;
        this.fallbackReason = fallbackReason;
        this.hotPostIds = hotPostIds != null ? hotPostIds : Collections.emptySet();
    }
}
