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
        }
    }
}
