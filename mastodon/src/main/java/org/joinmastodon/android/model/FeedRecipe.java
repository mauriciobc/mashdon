package org.joinmastodon.android.model;

import com.google.gson.annotations.SerializedName;
import org.joinmastodon.android.api.RequiredField;
import java.io.Serializable;
import java.util.ArrayList;
import java.util.List;

public class FeedRecipe extends BaseModel implements Serializable {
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

    public static class RecipeMeta implements Serializable {
        @SerializedName("name")
        public String name;
        @SerializedName("icon")
        public String icon;
        @SerializedName("author")
        public String author;
        @SerializedName("version")
        public int version;
    }

    public static class PantryConfig implements Serializable {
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
    }

    public static class DietConfig implements Serializable {
        @SerializedName("hard_filters")
        public HardFilters hardFilters;
        @SerializedName("keyword_blocklist")
        public List<String> keywordBlocklist = new ArrayList<>();

        public static class HardFilters implements Serializable {
            @SerializedName("must_have_media")
            public boolean mustHaveMedia;
            @SerializedName("must_have_alt_text")
            public boolean mustHaveAltText;
            @SerializedName("no_sensitive_media")
            public boolean noSensitiveMedia;
            @SerializedName("min_content_length")
            public int minContentLength;
        }
    }

    public static class KitchenConfig implements Serializable {
        @SerializedName("base_sort")
        public String baseSort = "score"; // 'chronological' or 'score'
        @SerializedName("modifiers")
        public List<Modifier> modifiers = new ArrayList<>();

        public static class Modifier implements Serializable {
            @SerializedName("type")
            public String type; // 'freshness', 'connection', 'heat'
            @SerializedName("decay_minutes")
            public Integer decayMinutes;
            @SerializedName("bonus_score")
            public Integer bonusScore;
            @SerializedName("percentile_threshold")
            public Integer percentileThreshold;
        }
    }
}

