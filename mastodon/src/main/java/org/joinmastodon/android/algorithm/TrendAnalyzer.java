package org.joinmastodon.android.algorithm;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import android.util.Log;

import org.joinmastodon.android.BuildConfig;
import org.joinmastodon.android.model.Hashtag;
import org.joinmastodon.android.model.Status;

import java.io.FileWriter;
import java.io.IOException;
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
        // #region agent log
        Log.v("TrendAnalyzer", String.format("DEBUG: analyzeHybridTrends entry - inputSize=%d, inputNull=%s, serverTags=%d", 
            localPosts != null ? localPosts.size() : 0, localPosts == null, 
            serverContext != null && serverContext.trendingHashtags != null ? serverContext.trendingHashtags.size() : 0));
        try (FileWriter fw = new FileWriter("/home/mauriciobc/Documentos/Code/moshidon/.cursor/debug.log", true)) {
            fw.write("{\"sessionId\":\"debug-session\",\"runId\":\"run1\",\"hypothesisId\":\"A\",\"location\":\"TrendAnalyzer.java:74\",\"message\":\"analyzeHybridTrends entry\",\"data\":{\"inputSize\":" + (localPosts != null ? localPosts.size() : 0) + ",\"inputNull\":" + (localPosts == null) + ",\"serverContextHasTags\":" + (serverContext != null && serverContext.trendingHashtags != null ? serverContext.trendingHashtags.size() : 0) + ",\"serverContextHasStatuses\":" + (serverContext != null && serverContext.trendingStatusIds != null ? serverContext.trendingStatusIds.size() : 0) + "},\"timestamp\":" + System.currentTimeMillis() + "}\n");
        } catch (IOException ignored) {}
        // #endregion
        Map<String, TagMetrics> metricsMap = new HashMap<>();
        
        // 2. Analyze Local Posts with Time Decay and User Uniqueness
        Instant now = Instant.now();
        
        int postsProcessed = 0;
        int postsSkippedNoTags = 0;
        int postsSkippedOld = 0;
        int tagsFound = 0;
        
        for (Status post : localPosts) {
            // CRITICAL: In a Federated timeline, the "boost" time matters more than original creation.
            // If I boost a 2-year-old post TODAY, it is trending TODAY.
            Status effectiveContent = post.reblog != null ? post.reblog : post;
            Instant effectiveTime = post.createdAt; // The time it appeared on timeline (reblog time or create time)
            
            // Skip malformed data
            if (effectiveContent.tags == null || effectiveContent.tags.isEmpty() || effectiveTime == null) {
                // #region agent log
                postsSkippedNoTags++;
                try (FileWriter fw = new FileWriter("/home/mauriciobc/Documentos/Code/moshidon/.cursor/debug.log", true)) {
                    fw.write("{\"sessionId\":\"debug-session\",\"runId\":\"run1\",\"hypothesisId\":\"B\",\"location\":\"TrendAnalyzer.java:90\",\"message\":\"Post skipped: no tags or null time\",\"data\":{\"tagsNull\":" + (effectiveContent.tags == null) + ",\"tagsEmpty\":" + (effectiveContent.tags != null && effectiveContent.tags.isEmpty()) + ",\"timeNull\":" + (effectiveTime == null) + ",\"postId\":\"" + (post.id != null ? post.id : "null") + "\"},\"timestamp\":" + System.currentTimeMillis() + "}\n");
                } catch (IOException ignored) {}
                // #endregion
                continue;
            }

            // Calculate Age in Hours
            long ageSeconds = ChronoUnit.SECONDS.between(effectiveTime, now);
            // If clock skew makes it future, treat as 0. Don't penalize fresh content.
            double ageHours = Math.max(0, ageSeconds) / 3600.0;

            // Calculate "Heat" contribution using Exponential Decay.
            // Value = Initial_Intensity * e^(-lambda * time)
            double decayFactor = Math.exp(-DECAY_CONSTANT * ageHours);

            // Stop processing if the post is effectively "cold" (e.g., < 1% remaining heat)
            // Optimization to skip ancient posts in the list.
            if (decayFactor < 0.01) {
                // #region agent log
                postsSkippedOld++;
                try (FileWriter fw = new FileWriter("/home/mauriciobc/Documentos/Code/moshidon/.cursor/debug.log", true)) {
                    fw.write("{\"sessionId\":\"debug-session\",\"runId\":\"run1\",\"hypothesisId\":\"C\",\"location\":\"TrendAnalyzer.java:103\",\"message\":\"Post skipped: too old\",\"data\":{\"decayFactor\":" + decayFactor + ",\"ageHours\":" + ageHours + ",\"postId\":\"" + (post.id != null ? post.id : "null") + "\"},\"timestamp\":" + System.currentTimeMillis() + "}\n");
                } catch (IOException ignored) {}
                // #endregion
                continue;
            }
            
            postsProcessed++;

            String accountId = post.account != null ? post.account.id : "";

            for (Hashtag tag : effectiveContent.tags) {
                if (tag.name == null) continue;
                tagsFound++;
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

        // #region agent log
        Log.v("TrendAnalyzer", String.format("DEBUG: After processing - processed=%d, skippedNoTags=%d, skippedOld=%d, tagsFound=%d, metricsMapSize=%d", 
            postsProcessed, postsSkippedNoTags, postsSkippedOld, tagsFound, metricsMap.size()));
        try (FileWriter fw = new FileWriter("/home/mauriciobc/Documentos/Code/moshidon/.cursor/debug.log", true)) {
            fw.write("{\"sessionId\":\"debug-session\",\"runId\":\"run1\",\"hypothesisId\":\"A\",\"location\":\"TrendAnalyzer.java:132\",\"message\":\"After processing posts\",\"data\":{\"postsProcessed\":" + postsProcessed + ",\"postsSkippedNoTags\":" + postsSkippedNoTags + ",\"postsSkippedOld\":" + postsSkippedOld + ",\"tagsFound\":" + tagsFound + ",\"metricsMapSize\":" + metricsMap.size() + "},\"timestamp\":" + System.currentTimeMillis() + "}\n");
        } catch (IOException ignored) {}
        // #endregion
        
        // 3. Finalize Scores & Apply Server Boost
        Map<String, Double> finalScores = new HashMap<>(metricsMap.size());
        int tagsFilteredNoise = 0;
        for (Map.Entry<String, TagMetrics> entry : metricsMap.entrySet()) {
            String tagName = entry.getKey();
            TagMetrics data = entry.getValue();

            // Filter noise: Need at least 2 unique people or very high heat
            // Lowered threshold slightly to allow single-person trending if VERY fresh and hot
            // FIX: Reduced threshold from 1.5 to 0.5 to allow more tags through, especially for single-user trends
            // Also check if server context has this tag (server authority can override noise filter)
            boolean isServerTrending = serverContext.trendingHashtags.contains(tagName);
            if (data.uniqueAccountIds.size() < 2 && data.heatScore < 0.5 && !isServerTrending) {
                // #region agent log
                tagsFilteredNoise++;
                Log.v("TrendAnalyzer", String.format("DEBUG: Tag filtered - tag=%s, uniqueAccounts=%d, heatScore=%.2f, isServerTrending=%s", 
                    tagName, data.uniqueAccountIds.size(), data.heatScore, isServerTrending));
                try (FileWriter fw = new FileWriter("/home/mauriciobc/Documentos/Code/moshidon/.cursor/debug.log", true)) {
                    fw.write("{\"sessionId\":\"debug-session\",\"runId\":\"run1\",\"hypothesisId\":\"D\",\"location\":\"TrendAnalyzer.java:140\",\"message\":\"Tag filtered: noise threshold\",\"data\":{\"tagName\":\"" + tagName + "\",\"uniqueAccounts\":" + data.uniqueAccountIds.size() + ",\"heatScore\":" + data.heatScore + ",\"isServerTrending\":" + isServerTrending + "},\"timestamp\":" + System.currentTimeMillis() + "}\n");
                } catch (IOException ignored) {}
                // #endregion
                continue;
            }

            double finalScore = data.heatScore;

            // Apply Server Authority
            if (serverContext.trendingHashtags.contains(tagName)) {
                finalScore *= SERVER_TAG_BOOST;
            }

            finalScores.put(tagName, finalScore);
        }

        // #region agent log
        Log.v("TrendAnalyzer", String.format("DEBUG: Before returning - tagsFilteredNoise=%d, finalScoresSize=%d, finalScoresEmpty=%s, serverTags=%d", 
            tagsFilteredNoise, finalScores.size(), finalScores.isEmpty(),
            serverContext != null && serverContext.trendingHashtags != null ? serverContext.trendingHashtags.size() : 0));
        try (FileWriter fw = new FileWriter("/home/mauriciobc/Documentos/Code/moshidon/.cursor/debug.log", true)) {
            fw.write("{\"sessionId\":\"debug-session\",\"runId\":\"run1\",\"hypothesisId\":\"D\",\"location\":\"TrendAnalyzer.java:150\",\"message\":\"Before returning finalScores\",\"data\":{\"tagsFilteredNoise\":" + tagsFilteredNoise + ",\"finalScoresSize\":" + finalScores.size() + ",\"finalScoresEmpty\":" + finalScores.isEmpty() + ",\"serverTags\":" + (serverContext != null && serverContext.trendingHashtags != null ? serverContext.trendingHashtags.size() : 0) + "},\"timestamp\":" + System.currentTimeMillis() + "}\n");
        } catch (IOException ignored) {}
        // #endregion

        // FIX: If no local trends found but server has trending tags, include them with minimal score
        // This ensures trending modifier works even when local posts don't have tags
        if (finalScores.isEmpty() && serverContext != null && serverContext.trendingHashtags != null && !serverContext.trendingHashtags.isEmpty()) {
            Log.v("TrendAnalyzer", String.format("DEBUG: No local trends, but server has %d trending tags. Adding them with minimal score.", serverContext.trendingHashtags.size()));
            for (String serverTag : serverContext.trendingHashtags) {
                // Add with minimal score (0.3) so they can be boosted by trending modifier
                finalScores.put(serverTag, 0.3);
            }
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
