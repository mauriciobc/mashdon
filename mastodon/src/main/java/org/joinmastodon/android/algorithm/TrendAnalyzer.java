package org.joinmastodon.android.algorithm;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import android.util.Log;

import org.joinmastodon.android.BuildConfig;
import org.joinmastodon.android.model.Hashtag;
import org.joinmastodon.android.model.Status;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Hybrid Signal Processor for Timeline Trends.
 *
 * Philosophy:
 * 1. Local Relevance: Analyzes the user's actual timeline content.
 * 2. Global Authority: Weights trends higher if they match server-side API data (Tags & Statuses).
 * 3. Spam Resistance: Counts unique ACTORS, not just unique POSTS.
 * 4. Continuous Decay: Uses exponential decay (Newton's Law of Cooling) instead of discrete buckets.
 */
public class TrendAnalyzer {

    // The "Half-Life" of a post in hours.
    // After 12 hours, a post's contribution to the trend score is halved.
    private static final double HALF_LIFE_HOURS = 12.0;
    private static final double DECAY_CONSTANT = Math.log(2) / HALF_LIFE_HOURS;

    // Multiplier applied if the tag is also trending on the server (API)
    private static final double SERVER_TAG_BOOST = 1.5;
    
    // Multiplier applied if the status is also trending on the server (API)
    private static final double SERVER_STATUS_BOOST = 2.0;

    /**
     * Immutable container for Server-side trend context.
     * Use this to pass API results into the analyzer.
     */
    public static class ServerTrendContext {
        public final Set<String> trendingHashtags;      // normalized lowercase
        public final Set<String> trendingStatusIds;     // status IDs

        public static final ServerTrendContext EMPTY = new ServerTrendContext(Collections.emptySet(), Collections.emptySet());

        public ServerTrendContext(@NonNull Set<String> trendingHashtags, @NonNull Set<String> trendingStatusIds) {
            this.trendingHashtags = Collections.unmodifiableSet(trendingHashtags);
            this.trendingStatusIds = Collections.unmodifiableSet(trendingStatusIds);
        }
    }

    /**
     * Metrics container for a single hashtag during analysis.
     * Reduces object churn compared to Maps of Maps.
     */
    private static class TagMetrics {
        double heatScore = 0.0;
        final Set<String> uniqueAccountIds = new HashSet<>();
    }

    /**
     * Analyzes the timeline to find what is trending LOCALLY, mixed with Server context.
     *
     * @param localPosts   The list of posts currently in the user's feed.
     * @param serverContext Context containing server-side trending tags and statuses.
     * @return Map of Tag Name -> Score (Higher is hotter).
     */
    public Map<String, Double> analyzeHybridTrends(
            @NonNull List<Status> localPosts,
            @NonNull ServerTrendContext serverContext
    ) {
        Map<String, TagMetrics> metricsMap = new HashMap<>();
        
        // 2. Analyze Local Posts with Time Decay and User Uniqueness
        Instant now = Instant.now();
        
        for (Status post : localPosts) {
            // CRITICAL: In a Federated timeline, the "boost" time matters more than original creation.
            // If I boost a 2-year-old post TODAY, it is trending TODAY.
            Status effectiveContent = post.reblog != null ? post.reblog : post;
            Instant effectiveTime = post.createdAt; // The time it appeared on timeline (reblog time or create time)
            
            // Skip malformed data
            if (effectiveContent.tags == null || effectiveContent.tags.isEmpty() || effectiveTime == null) continue;

            // Calculate Age in Hours
            long ageSeconds = ChronoUnit.SECONDS.between(effectiveTime, now);
            // If clock skew makes it future, treat as 0. Don't penalize fresh content.
            double ageHours = Math.max(0, ageSeconds) / 3600.0;

            // Calculate "Heat" contribution using Exponential Decay.
            // Value = Initial_Intensity * e^(-lambda * time)
            double decayFactor = Math.exp(-DECAY_CONSTANT * ageHours);

            // Stop processing if the post is effectively "cold" (e.g., < 1% remaining heat)
            // Optimization to skip ancient posts in the list.
            if (decayFactor < 0.01) continue;

            String accountId = post.account != null ? post.account.id : "";

            for (Hashtag tag : effectiveContent.tags) {
                if (tag.name == null) continue;
                String normalizedTag = tag.name.toLowerCase();

                TagMetrics metrics = metricsMap.get(normalizedTag);
                if (metrics == null) {
                    metrics = new TagMetrics();
                    metricsMap.put(normalizedTag, metrics);
                }

                // SPAM PROTECTION / ECHO CHAMBER DAMPENING
                // We only add the full heat score if this user hasn't contributed to this trend yet.
                // Or, we can allow diminishing returns (1st post: 100%, 2nd: 10%...)
                // Here we use strict Unique User Counting.
                if (!metrics.uniqueAccountIds.contains(accountId)) {
                    metrics.heatScore += (1.0 * decayFactor);
                    metrics.uniqueAccountIds.add(accountId);
                } else {
                    // Optional: Give a TINY bonus for volume from same user, but cap it.
                    // This prevents a single spammer from creating a trend, but acknowledges high activity.
                    metrics.heatScore += (0.1 * decayFactor);
                }
            }
        }

        // 3. Finalize Scores & Apply Server Boost
        Map<String, Double> finalScores = new HashMap<>(metricsMap.size());
        for (Map.Entry<String, TagMetrics> entry : metricsMap.entrySet()) {
            String tagName = entry.getKey();
            TagMetrics data = entry.getValue();

            // Filter noise: Need at least 2 unique people or very high heat
            // Lowered threshold slightly to allow single-person trending if VERY fresh and hot
            if (data.uniqueAccountIds.size() < 2 && data.heatScore < 1.5) continue;

            double finalScore = data.heatScore;

            // Apply Server Authority
            if (serverContext.trendingHashtags.contains(tagName)) {
                finalScore *= SERVER_TAG_BOOST;
            }

            finalScores.put(tagName, finalScore);
        }

        if (BuildConfig.DEBUG && !finalScores.isEmpty()) {
            try {
                // Log top trends for debugging (max 10)
                StringBuilder sb = new StringBuilder("Hybrid Trend Analysis (Top 10):\n");
                finalScores.entrySet().stream()
                    .sorted((a, b) -> Double.compare(b.getValue(), a.getValue()))
                    .limit(10)
                    .forEach(e -> sb.append(String.format("  #%s: %.2f (Server: %s)\n", 
                        e.getKey(), 
                        e.getValue(), 
                        serverContext.trendingHashtags.contains(e.getKey()) ? "YES" : "NO"
                    )));
                Log.d("TrendAnalyzer", sb.toString());
            } catch (Exception e) {
                // Don't crash on logging
            }
        }

        return finalScores;
    }

    /**
     * Calculates the "Hotness" of a single Status for "Best of" sorting.
     * 
     * Uses Log-Weighted Interactions decayed by time.
     * Formula: Log10(Interactions + 1) / (AgeHours + 2)^Gravity
     * 
     * @param status The status to score.
     * @param serverContext Context to check if status is trending globally.
     */
    public double calculatePostHotness(@NonNull Status status, @NonNull ServerTrendContext serverContext) {
        // Use reblog stats if available, as that's the content being judged
        Status content = status.reblog != null ? status.reblog : status;
        
        // Weighted Interactions
        // Replies indicate conversation (High value)
        // Reblogs indicate viral spread (Medium value)
        // Favourites indicate passive agreement (Low value)
        double weightedInteractions = (content.repliesCount * 1.5) 
                                    + (content.reblogsCount * 1.2) 
                                    + (content.favouritesCount * 1.0);

        if (weightedInteractions <= 0) return 0.0;

        // Logarithmic dampening for superstars.
        // 100 interactions is NOT 100x better than 1. It's maybe 3x better.
        double signal = Math.log10(weightedInteractions + 1);

        // Time Decay
        // Use the time the post entered the user's stream (status.createdAt), 
        // not the original content creation time if it's a reblog.
        // This prioritizes "Fresh to ME" over "Fresh to the World".
        Instant timeRef = status.createdAt != null ? status.createdAt : Instant.now();
        long ageSeconds = ChronoUnit.SECONDS.between(timeRef, Instant.now());
        double ageHours = Math.max(0, ageSeconds) / 3600.0;

        // Gravity: Higher number = faster decay.
        // 1.5 is a standard news decay.
        double gravity = 1.5;
        
        double hotness = signal / Math.pow(ageHours + 2, gravity);
        
        // Apply Server Status Boost
        if (serverContext.trendingStatusIds.contains(content.id)) {
            hotness *= SERVER_STATUS_BOOST;
        }
        
        return hotness;
    }
}
