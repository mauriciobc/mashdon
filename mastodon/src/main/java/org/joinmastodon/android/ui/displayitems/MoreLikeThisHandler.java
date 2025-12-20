package org.joinmastodon.android.ui.displayitems;

import org.joinmastodon.android.model.Status;

import java.util.List;

/**
 * Interface for fragments that support the "More Like This" feature.
 * Implemented by Feed Chef timeline fragments to enable content-based filtering.
 */
public interface MoreLikeThisHandler {
    
    /**
     * Check if this handler supports the "More Like This" feature.
     * @return true if the handler can process More Like This requests
     */
    boolean canHandleMoreLikeThis();
    
    /**
     * Called when user taps the "More Like This" button on a post.
     * Should extract keywords from the post and update the recipe to focus on similar content.
     * 
     * @param status The status to use as the reference for finding similar posts
     */
    void onMoreLikeThis(Status status);
    
    /**
     * Called when user long-presses to clear the current focus.
     * Should remove active focus keywords from the recipe and refresh the feed.
     */
    void onClearMoreLikeThis();
    
    /**
     * Get the current active focus keywords, if any.
     * @return List of keywords currently being used to filter the feed, or null/empty if none
     */
    List<String> getActiveFocusKeywords();
    
    /**
     * Check if the "More Like This" feature is currently active.
     * @return true if there are active focus keywords
     */
    default boolean isMoreLikeThisActive() {
        List<String> keywords = getActiveFocusKeywords();
        return keywords != null && !keywords.isEmpty();
    }
    
    /**
     * Get the status ID that triggered the current "More Like This" focus.
     * @return The status ID, or null if not active
     */
    default String getMoreLikeThisSourceStatusId() {
        return null;
    }
    
    /**
     * Check if the "More Like This" feature is active for a specific status.
     * @param statusId The status ID to check
     * @return true if this status is the source of the current focus
     */
    default boolean isMoreLikeThisActiveForStatus(String statusId) {
        if (statusId == null) return false;
        String sourceId = getMoreLikeThisSourceStatusId();
        return sourceId != null && sourceId.equals(statusId);
    }
}
