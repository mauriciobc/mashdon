package org.joinmastodon.android.model;

import com.google.gson.annotations.SerializedName;
import org.joinmastodon.android.api.RequiredField;
import java.util.ArrayList;
import java.util.List;

public class FeedRecipe extends BaseModel {
    @RequiredField
    public String id;

    @RequiredField
    public RecipeMeta meta;

    @RequiredField
    public PantryConfig pantry;

    @RequiredField
    public DietConfig diet;

    @RequiredField
    public KitchenConfig kitchen;

    public static class RecipeMeta {
        @SerializedName("name")
        public String name;
        @SerializedName("icon")
        public String icon;
        @SerializedName("author")
        public String author;
        @SerializedName("version")
        public int version;
    }

    public static class PantryConfig {
        @SerializedName("scope")
        public String scope; // 'home', 'local', 'federated', 'list'
        @SerializedName("list_id")
        public String listId;
        @SerializedName("hashtags_include")
        public List<String> hashtagsInclude = new ArrayList<>();
        @SerializedName("hashtags_exclude")
        public List<String> hashtagsExclude = new ArrayList<>();
        @SerializedName("fetch_strategy")
        public String fetchStrategy = "mix"; // 'mix' pulls 50% scope timeline / 50% hashtag search
        @SerializedName("network_reach")
        public NetworkReachConfig networkReach = new NetworkReachConfig();

        /**
         * Number of hours to look back when fetching posts for algorithmic scoring.
         * Default is 0 (use standard API fetch only).
         * 
         * Recommended values:
         * - 0: Standard fetch (fastest, ~20-80 posts)
         * - 4: Look back 4 hours (~200-400 posts, uses cache)
         * - 8: Look back 8 hours (~400-800 posts, uses cache)
         * 
         * The cache-first strategy minimizes API calls.
         */
        @SerializedName("fetch_hours_back")
        public int fetchHoursBack = 0;

        /**
         * Whether to fetch newer posts from API when using extended fetch.
         * If true (default): Fetches cache + fresh API data (hybrid)
         * If false: Only uses cached posts (fully offline, instant)
         */
        @SerializedName("fetch_fresh_on_top")
        public boolean fetchFreshOnTop = true;

        /**
         * Whether to use boost date (when post was boosted) or original post date for
         * time filtering.
         * If true (default): Uses boost date - posts appear in timeline when they were
         * boosted
         * If false: Uses original post date - only shows posts created within time
         * window
         * 
         * Example: If you boosted a 1-year-old post 2 minutes ago:
         * - useBoostDate=true: Post appears (boost is recent)
         * - useBoostDate=false: Post filtered out (original post is old)
         */
        @SerializedName("use_boost_date")
        public boolean useBoostDate = true;

        /**
         * Whether to include posts with null createdAt date in extended fetch.
         * If false (default): Posts without date are filtered out
         * If true: Posts without date are included (may include very old posts)
         */
        @SerializedName("include_null_dated_posts")
        public boolean includeNullDatedPosts = false;

        /**
         * Maximum posts to fetch in extended mode.
         * Default 0 = no limit (rely on time cutoff only).
         * Set to 500-1000 for memory-constrained devices.
         */
        @SerializedName("max_extended_posts")
        public int maxExtendedPosts = 0;

        /**
         * Multiplier for extended fetch count limit.
         * Pass 2 will fetch up to (count * multiplier) posts.
         * Default 4 (e.g., count=40 -> extendedCount=160).
         */
        @SerializedName("extended_fetch_multiplier")
        public int extendedFetchMultiplier = 4;

        /**
         * Whether to mix server trending posts into the feed.
         * When enabled, trending posts are fetched and merged with
         * the main timeline, ensuring viral content isn't missed.
         * Duplicates are automatically removed during merge.
         * Default is false.
         */
        @SerializedName("include_server_trends")
        public boolean includeServerTrends = false;
    }

    public static class NetworkReachConfig {
        @SerializedName("enabled")
        public boolean enabled = false;

        @SerializedName("max_degrees")
        public Integer maxDegrees; // null = unlimited, 1-5 = specific degrees

        @SerializedName("include_self")
        public boolean includeSelf = true; // Always include user's own posts

        @SerializedName("include_unknown")
        public boolean includeUnknown = false; // When cache not ready: false = exclude, true = include
    }

    public static class DietConfig {
        @SerializedName("hard_filters")
        public HardFilters hardFilters = new HardFilters();
        @SerializedName("keyword_blocklist")
        public List<String> keywordBlocklist = new ArrayList<>();

        @SerializedName("min_content_length")
        public Integer legacyMinContentLength;

        public static class HardFilters {
            @SerializedName("must_have_media")
            public boolean mustHaveMedia;
            @SerializedName("must_have_alt_text")
            public boolean mustHaveAltText;
            @SerializedName("no_sensitive_media")
            public boolean noSensitiveMedia;
            @SerializedName("min_content_length")
            public int minContentLength;
            @SerializedName("positive_only")
            public boolean positiveOnly;
        }
    }

    public static class KitchenConfig {
        @SerializedName("base_sort")
        public String baseSort = "score"; // 'chronological' or 'score'
        @SerializedName("modifiers")
        public List<Modifier> modifiers = new ArrayList<>();

        /**
         * Active focus keywords for "More Like This" feature.
         * When the user clicks "More Like This" on a post, we extract the top TF-IDF
         * terms
         * and save them here. This allows the focus to survive app restarts.
         * 
         * Example: ["espresso", "coffee", "beans", "grinder", "brewing"]
         * 
         * On feed refresh, these keywords are used to recreate a reference vector
         * and sort posts by similarity.
         */
        @SerializedName("active_focus_keywords")
        public List<String> activeFocusKeywords;

        /**
         * Stored weights for focus keywords (parallel to activeFocusKeywords).
         * Preserves the TF-IDF importance from the original extraction.
         * 
         * Example: If activeFocusKeywords = ["espresso", "coffee", "beans"]
         * then activeFocusWeights might be [0.85, 0.72, 0.65]
         * 
         * If null, all keywords are treated with equal weight (1.0).
         */
        @SerializedName("active_focus_weights")
        public List<Double> activeFocusWeights;

        /**
         * Decay factor for focus keywords (0.0 to 1.0).
         * Applied each time the feed is refreshed to gradually fade the focus.
         * 
         * - 1.0 = No decay (focus persists indefinitely)
         * - 0.9 = 10% decay per refresh (focus fades slowly)
         * - 0.0 = Instant decay (focus is cleared on refresh)
         * 
         * Default is 1.0 (no automatic decay - user must explicitly clear focus).
         */
        @SerializedName("focus_decay")
        public float focusDecay = 1.0f;

        /**
         * Enable fuzzy matching for "More Like This" feature.
         * When true, uses synonym expansion and trigrams for better cross-language
         * matching.
         * 
         * Disable on low-end devices to save memory and CPU.
         * Default is true.
         */
        @SerializedName("enable_fuzzy_matching")
        public boolean enableFuzzyMatching = true;

        /**
         * Active focus hashtags for "More Like This" feature.
         * Extracted from the source status's tags when user clicks "More Like This".
         * Hashtags are prioritized over keywords for API searches because they work
         * on all Mastodon instances (with or without ElasticSearch).
         * 
         * Example: ["linux", "opensource", "coding"]
         * 
         * Note: This field may be null in older recipes (backwards compatibility).
         * Always use null-safe checks: List<String> hashtags = (activeFocusHashtags !=
         * null) ? activeFocusHashtags : Collections.emptyList();
         */
        @SerializedName("active_focus_hashtags")
        public List<String> activeFocusHashtags;

        /**
         * The ID of the source post that triggered the "More Like This" focus.
         * Used for:
         * 1. Re-ranking search results by similarity to the source post
         * 2. UI highlighting of the source post
         * 3. Analytics tracking (which posts led to "More Like This" usage)
         * 
         * This field is transient-ish: it's saved to allow re-ranking on refresh,
         * but is cleared when the user clears the focus.
         */
        @SerializedName("active_focus_source_status_id")
        public String activeFocusSourceStatusId;

        public static class Modifier {
            @SerializedName("type")
            public String type; // 'freshness', 'connection', 'heat'
            @SerializedName("decay_minutes")
            public Integer decayMinutes;
            @SerializedName("bonus_score")
            public Integer bonusScore;
            @SerializedName("percentile_threshold")
            public Integer percentileThreshold;
            @SerializedName("similarity_threshold")
            public Double similarityThreshold;
            @SerializedName("max_per_cluster")
            public Integer maxPerCluster;
            @SerializedName("cluster_strategy")
            public String clusterStrategy;
            @SerializedName("diversity_dimensions")
            public List<String> diversityDimensions;
            @SerializedName("sentiment_boost")
            public Double sentimentBoost;
            @SerializedName("time_window_hours")
            public Integer timeWindowHours;
            @SerializedName("growth_threshold")
            public Double growthThreshold;
            @SerializedName("cohort_normalization")
            public Boolean cohortNormalization;
            @SerializedName("normalization_strength")
            public Double normalizationStrength;
        }
    }

    /**
     * Migrates legacy recipe fields to the current schema and validates
     * configuration.
     * 
     * Handles:
     * - Legacy diet.min_content_length -> diet.hardFilters.minContentLength
     * - Ensures diet.hardFilters is never null when diet exists
     * - Validates fetchHoursBack is within reasonable limits (0-168 hours = 1 week)
     */
    public void migrate() {
        // Ensure hardFilters is never null when diet exists
        if (diet != null && diet.hardFilters == null) {
            diet.hardFilters = new DietConfig.HardFilters();
        }

        // Migrate legacy min_content_length from diet root to hardFilters
        if (diet != null && diet.legacyMinContentLength != null) {
            // Only migrate if hardFilters.minContentLength hasn't been explicitly set
            // (primitive int defaults to 0, so we check if it's still at default)
            if (diet.hardFilters.minContentLength == 0) {
                diet.hardFilters.minContentLength = diet.legacyMinContentLength;
            }
            // Clear legacy field after migration
            diet.legacyMinContentLength = null;
        }

        // Validate fetchHoursBack: clamp to reasonable range (0-168 hours = 1 week)
        if (pantry != null) {
            final int MAX_FETCH_HOURS_BACK = 168; // 1 week
            if (pantry.fetchHoursBack < 0) {
                android.util.Log.w("FeedRecipe", String.format(
                        "fetchHoursBack is negative (%d), clamping to 0", pantry.fetchHoursBack));
                pantry.fetchHoursBack = 0;
            } else if (pantry.fetchHoursBack > MAX_FETCH_HOURS_BACK) {
                android.util.Log.w("FeedRecipe", String.format(
                        "fetchHoursBack exceeds maximum (%d > %d), clamping to %d",
                        pantry.fetchHoursBack, MAX_FETCH_HOURS_BACK, MAX_FETCH_HOURS_BACK));
                pantry.fetchHoursBack = MAX_FETCH_HOURS_BACK;
            }
        }
    }
}
