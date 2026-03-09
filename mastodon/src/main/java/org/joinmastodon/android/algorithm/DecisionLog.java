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

    @SerializedName("expected_outcome")
    public ExpectedOutcome expectedOutcome;

    @SerializedName("actual_vs_expected")
    public ActualVsExpected actualVsExpected;

    public static class ExpectedOutcome {
        @SerializedName("cache_window_expected_complete")
        public Boolean cacheWindowExpectedComplete;

        @SerializedName("expected_min_pantry_items")
        public Integer expectedMinPantryItems;

        @SerializedName("expected_min_diet_output")
        public Integer expectedMinDietOutput;

        @SerializedName("expected_max_diet_filter_rate")
        public Double expectedMaxDietFilterRate;

        @SerializedName("expected_min_final_items")
        public Integer expectedMinFinalItems;
    }

    public static class ActualVsExpected {
        @SerializedName("cache_window_complete_ok")
        public Boolean cacheWindowCompleteOk;

        @SerializedName("pantry_count_ok")
        public Boolean pantryCountOk;

        @SerializedName("diet_output_ok")
        public Boolean dietOutputOk;

        @SerializedName("diet_filter_rate_ok")
        public Boolean dietFilterRateOk;

        @SerializedName("final_count_ok")
        public Boolean finalCountOk;
    }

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

        @SerializedName("time_window_hours")
        public Integer timeWindowHours;

        @SerializedName("cache_window_complete")
        public Boolean cacheWindowComplete;

        @SerializedName("cache_window_stopped_reason")
        public String cacheWindowStoppedReason;

        @SerializedName("cache_window_pages_fetched")
        public Integer cacheWindowPagesFetched;

        @SerializedName("cache_window_oldest_post_timestamp")
        public String cacheWindowOldestPostTimestamp;

        @SerializedName("pantry_latch_completed")
        public Boolean pantryLatchCompleted;

        @SerializedName("pantry_timed_out")
        public Boolean pantryTimedOut;

        @SerializedName("pantry_cancelled")
        public Boolean pantryCancelled;

        @SerializedName("pantry_has_more")
        public Boolean pantryHasMore;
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
        public String verdict;

        @SerializedName("reason")
        public String reason;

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
    }
}
