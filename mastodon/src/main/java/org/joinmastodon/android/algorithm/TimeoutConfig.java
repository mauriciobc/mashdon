package org.joinmastodon.android.algorithm;

/**
 * Centralized timeout configuration for feed fetching operations.
 * 
 * All timeouts are defined here to ensure consistency and easy adjustment
 * for different network conditions.
 */
class TimeoutConfig {
    /**
     * Base timeout for pantry fetch operations (scope + hashtags).
     */
    static final long PANTRY_BASE_MS = 30_000; // 30 seconds
    
    /**
     * Additional timeout per hashtag request.
     * With 3 hashtags, total timeout = 30s + (3 * 10s) = 60s
     */
    static final long PANTRY_PER_HASHTAG_MS = 10_000; // 10 seconds per hashtag
    
    /**
     * Timeout for hybrid cache fetch (LocalPostRepository.getHybridPosts).
     */
    static final long HYBRID_FETCH_MS = 45_000; // 45 seconds
    
    /**
     * Timeout for extended fetch from API (time-based pagination).
     */
    static final long EXTENDED_FETCH_MS = 60_000; // 60 seconds
    
    /**
     * Timeout for synchronous API calls (fetchScopeSync).
     */
    static final long API_SYNC_MS = 15_000; // 15 seconds
    
    /**
     * Timeout for trending data fetch (hashtags + statuses).
     */
    static final long TREND_FETCH_MS = 15_000; // 15 seconds
    
    /**
     * Timeout for pagination operations (fetchScopeWithPagination).
     */
    static final long PAGINATION_MS = 20_000; // 20 seconds
    
    /**
     * Timeout for "More Like This" search operations.
     */
    static final long MORE_LIKE_THIS_SEARCH_MS = 15_000; // 15 seconds
    
    /**
     * Calculates pantry fetch timeout based on number of hashtag requests.
     * 
     * @param hashtagCount Number of hashtag requests (0-3)
     * @return Total timeout in milliseconds
     */
    static long getPantryTimeout(int hashtagCount) {
        return PANTRY_BASE_MS + (hashtagCount * PANTRY_PER_HASHTAG_MS);
    }
    
    private TimeoutConfig() {
        // Utility class, prevent instantiation
    }
}
