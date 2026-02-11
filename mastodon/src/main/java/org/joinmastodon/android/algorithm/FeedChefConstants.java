package org.joinmastodon.android.algorithm;

/**
 * Centralized constants for Feed Chef algorithm configuration and defaults.
 * Reduces magic numbers and duplication between components.
 */
public class FeedChefConstants {
    private FeedChefConstants() {
        /* No instantiation */ }

    // Relevance similarity thresholds for "More Like This"
    public static final double RELEVANCE_HARD_FLOOR = 0.10;
    public static final double RELEVANCE_TARGET_THRESHOLD = 0.15;

    // Minimum term weight for shared keyword check in relevance filtering
    public static final double MIN_TERM_WEIGHT_FOR_SHARED_CHECK = 0.8;

    // Cache Durations
    public static final long TREND_CACHE_DURATION_MS = 5 * 60 * 1000; // 5 minutes
    public static final long MORE_LIKE_THIS_CACHE_DURATION_MS = 30 * 1000; // 30 seconds
    public static final int MORE_LIKE_THIS_CACHE_MAX_SIZE = 50;
    public static final long SENTIMENT_CACHE_EXPIRATION_MS = 30 * 60 * 1000; // 30 minutes
    public static final int MAX_IDF_CACHE_SIZE = 100;
    public static final int MAX_SENTIMENT_CACHE_SIZE = 500;
    public static final int MIN_IDF_TERMS = 10;
    public static final int TRENDING_TAGS_TIMEOUT_SECONDS = 5;

    // Pantry Fetcher Defaults
    public static final int MIN_EXPECTED_POSTS = 15;
    public static final int MAX_HASHTAG_SEARCHES = 3;
    public static final int PANTRY_PAGE_DELAY_MS = 100;

    // Kitchen Ranker Scoring
    public static final double MAX_ADDED_BOOST = 2.0;
    public static final double K_SENSITIVITY = 20.0;
    public static final int MAX_POSTS_FOR_CLUSTERING = 50;

    // Trending Defaults
    public static final int DEFAULT_TREND_FETCH_LIMIT = 40;
    public static final long TREND_REFRESH_INTERVAL_MS = 4 * 60 * 1000; // 4 minutes

    // Extended Mode Defaults
    public static final int MIN_EXTENDED_COUNT = 100;
    public static final int MAX_EXTENDED_COUNT = 200;
    public static final int DEFAULT_EXTENDED_MULTIPLIER = 4;
}
