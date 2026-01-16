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
    
    /**
     * Whether this is an incremental update (e.g., Pass 2 of extended mode).
     * 
     * When true, UI should merge results instead of replacing them completely.
     * This preserves user's scroll position and already-viewed posts.
     * 
     * <h3>Merge Algorithm Specification</h3>
     * 
     * When {@code isIncrementalUpdate == true}, the UI must implement the following merge behavior:
     * 
     * <h4>1. Preserve Visible Posts</h4>
     * - Keep all posts currently visible in the viewport
     * - Keep posts within 2 viewport heights above/below current scroll position
     * - This ensures user doesn't lose context while scrolling
     * 
     * <h4>2. Add New Posts</h4>
     * - Insert new posts at the top (before preserved posts)
     * - Maintain score-based ordering from the FeedResult
     * - Deduplicate by status ID (don't add posts that already exist)
     * 
     * <h4>3. Scroll Behavior</h4>
     * - If user is at top (scrollY == 0): Scroll to top to show new posts
     * - If user has scrolled: Preserve scroll position (don't jump)
     * - This prevents disorienting the user during merge
     * 
     * <h4>4. Loading Indicator</h4>
     * - Show subtle indicator: "Enriching feed..." at top
     * - Don't block UI (non-blocking merge)
     * - Hide indicator when merge completes
     * 
     * <h4>5. Edge Cases</h4>
     * - If user scrolls during merge: Cancel merge, use standard replace
     * - If merge would cause >1000 posts: Trim oldest posts to prevent memory issues
     * - If FeedResult is empty: Don't clear existing feed, just ignore update
     * 
     * <h4>6. Implementation Notes</h4>
     * - Use DiffUtil or similar to efficiently calculate differences
     * - Batch UI updates to avoid jank
     * - Consider using RecyclerView's stable IDs for smooth animations
     * 
     * @see <a href="EXTENDED_FETCH_INCREMENTAL_UPDATE_API.md">Extended Fetch Incremental Update API</a>
     *      for detailed specification and examples
     */
    public final boolean isIncrementalUpdate;
    
    public FeedResult(List<Status> items, String nextPageMaxID, boolean hasMore) {
        this(items, nextPageMaxID, hasMore, Collections.emptyMap(), false, null, Collections.emptySet(), false);
    }
    
    public FeedResult(List<Status> items, String nextPageMaxID, boolean hasMore, Map<String, Double> scoreMap) {
        this(items, nextPageMaxID, hasMore, scoreMap, false, null, Collections.emptySet(), false);
    }
    
    public FeedResult(List<Status> items, String nextPageMaxID, boolean hasMore, Map<String, Double> scoreMap,
                     boolean fallbackActivated, String fallbackReason) {
        this(items, nextPageMaxID, hasMore, scoreMap, fallbackActivated, fallbackReason, Collections.emptySet(), false);
    }
    
    public FeedResult(List<Status> items, String nextPageMaxID, boolean hasMore, Map<String, Double> scoreMap,
                     boolean fallbackActivated, String fallbackReason, java.util.Set<String> hotPostIds) {
        this(items, nextPageMaxID, hasMore, scoreMap, fallbackActivated, fallbackReason, hotPostIds, false);
    }
    
    public FeedResult(List<Status> items, String nextPageMaxID, boolean hasMore, Map<String, Double> scoreMap,
                     boolean fallbackActivated, String fallbackReason, java.util.Set<String> hotPostIds,
                     boolean isIncrementalUpdate) {
        this.items = items;
        this.nextPageMaxID = nextPageMaxID;
        this.hasMore = hasMore;
        this.scoreMap = scoreMap != null ? scoreMap : Collections.emptyMap();
        this.fallbackActivated = fallbackActivated;
        this.fallbackReason = fallbackReason;
        this.hotPostIds = hotPostIds != null ? hotPostIds : Collections.emptySet();
        this.isIncrementalUpdate = isIncrementalUpdate;
    }
}
