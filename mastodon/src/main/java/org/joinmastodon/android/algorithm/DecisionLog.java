package org.joinmastodon.android.algorithm;

import com.google.gson.annotations.SerializedName;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Model for structured logging of Feed Chef algorithmic decisions.
 * Serialized to JSON for debugging and analysis.
 */
public class DecisionLog {
    @SerializedName("session_id")
    public String sessionId;
    
    @SerializedName("recipe_id")
    public String recipeId;
    
    @SerializedName("timestamp")
    public String timestamp;
    
    @SerializedName("stages")
    public Stages stages = new Stages();

    public static class Stages {
        @SerializedName("pantry")
        public PantryStats pantry = new PantryStats();
        
        @SerializedName("diet")
        public DietStats diet = new DietStats();
        
        @SerializedName("kitchen")
        public KitchenStats kitchen = new KitchenStats();
    }

    public static class PantryStats {
        @SerializedName("fetched_count")
        public int fetchedCount;
        
        @SerializedName("deduplicated_count")
        public int deduplicatedCount;
        
        @SerializedName("hashtag_filtered_count")
        public int hashtagFilteredCount;
        
        @SerializedName("duration_ms")
        public long durationMs;
    }

    public static class DietStats {
        @SerializedName("input_count")
        public int inputCount;
        
        @SerializedName("output_count")
        public int outputCount;
        
        @SerializedName("decisions")
        public List<DietDecision> decisions = new ArrayList<>();
    }

    public static class DietDecision {
        @SerializedName("post_id")
        public String postId;
        
        @SerializedName("author")
        public String author;
        
        @SerializedName("verdict")
        public String verdict; // "FILTERED" or "PASSED"
        
        @SerializedName("reason")
        public String reason; // e.g., "keyword_blocklist"
        
        @SerializedName("details")
        public String details;
        
        @SerializedName("checks")
        public Map<String, Object> checks;
    }

    public static class KitchenStats {
        @SerializedName("input_count")
        public int inputCount;
        
        @SerializedName("output_count")
        public int outputCount;
        
        @SerializedName("decisions")
        public List<KitchenDecision> decisions = new ArrayList<>();
    }

    public static class KitchenDecision {
        @SerializedName("post_id")
        public String postId;
        
        @SerializedName("score_breakdown")
        public ScoreBreakdown scoreBreakdown;
        
        @SerializedName("rank")
        public int rank;
        
        @SerializedName("cluster_id")
        public Integer clusterId;
    }

    public static class ScoreBreakdown {
        @SerializedName("base")
        public double base;
        
        @SerializedName("freshness_factor")
        public Double freshnessFactor;
        
        @SerializedName("sentiment_boost")
        public Double sentimentBoost;
        
        @SerializedName("trend_boost")
        public Double trendBoost;
        
        @SerializedName("final_score")
        public double finalScore;
    }
}

