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

    @SerializedName("reliability")
    public ReliabilityStats reliability = new ReliabilityStats();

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

    public static class ReliabilityStats {
        @SerializedName("errors")
        public List<String> errors = new ArrayList<>();

        @SerializedName("fallbacks")
        public List<String> fallbacks = new ArrayList<>();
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

        @SerializedName("duration_ms")
        public long durationMs;

        @SerializedName("network_reach_stats")
        public NetworkReachStats networkReachStats;

        @SerializedName("decisions")
        public List<DietDecision> decisions = new ArrayList<>();
    }

    public static class NetworkReachStats {
        @SerializedName("cache_status")
        public String cacheStatus;

        @SerializedName("cache_size")
        public int cacheSize;

        @SerializedName("fallback_active")
        public boolean fallbackActive;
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

        @SerializedName("duration_ms")
        public long durationMs;

        @SerializedName("heat_filter")
        public HeatFilterStats heatFilter;

        @SerializedName("diversity_stats")
        public DiversityStats diversityStats;

        @SerializedName("ranking_diagnostics")
        public Map<String, Object> rankingDiagnostics;

        @SerializedName("cohort_stats")
        public List<CohortStats> cohortStats;

        @SerializedName("decisions")
        public List<KitchenDecision> decisions = new ArrayList<>();
    }

    public static class DiversityStats {
        @SerializedName("author_counts")
        public Map<String, Integer> authorCounts;

        @SerializedName("instance_counts")
        public Map<String, Integer> instanceCounts;
    }

    public static class HeatFilterStats {
        @SerializedName("percentile")
        public int percentile;

        @SerializedName("threshold_score")
        public double thresholdScore;

        @SerializedName("before_count")
        public int beforeCount;

        @SerializedName("after_count")
        public int afterCount;

        @SerializedName("filtered_count")
        public int filteredCount;

        @SerializedName("filter_rate_percent")
        public double filterRatePercent;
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

        @SerializedName("z_score")
        public Double zScore;

        @SerializedName("cohort_id")
        public Integer cohortId;
    }

    public static class CohortStats {
        @SerializedName("id")
        public int id;
        @SerializedName("min_age_minutes")
        public long minAgeMinutes;
        @SerializedName("max_age_minutes")
        public long maxAgeMinutes;
        @SerializedName("count")
        public int count;
        @SerializedName("mean_score")
        public double meanScore;
        @SerializedName("std_dev")
        public double stdDev;
    }
}
