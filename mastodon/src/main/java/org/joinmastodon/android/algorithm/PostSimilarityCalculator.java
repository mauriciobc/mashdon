package org.joinmastodon.android.algorithm;

import android.util.Log;

import org.joinmastodon.android.BuildConfig;
import org.joinmastodon.android.model.Hashtag;
import org.joinmastodon.android.model.Status;

import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

public class PostSimilarityCalculator {
    private static final String TAG = "FeedChef_Sim";
    
    /**
     * Minimum similarity score to log in DEBUG mode.
     * Scores below this threshold are not logged to avoid log spam.
     */
    private static final double LOG_THRESHOLD = 0.1;
    
    /**
     * Shared similarity score cache across all calculator instances.
     * This improves performance when the same pair of posts is compared
     * multiple times (e.g., during scroll, re-ranking, clustering).
     */
    private static final SimilarityCache similarityCache = new SimilarityCache();
    
    private final TFIDFCalculator tfidfCalculator;
    
    // Cache for vectors so we don't recalculate them 250,000 times
    // Store SparseVector instead of Map to avoid re-calculating norms
    private final Map<String, TFIDFCalculator.SparseVector> vectorCache = new HashMap<>();
    // Cache for tags to avoid creating HashSets repeatedly
    private final Map<String, Set<String>> tagCache = new HashMap<>();

    // Rebalanced weights: Hashtags are rarely used on Mastodon, so we shift 
    // weight toward enriched text (with synonyms + trigrams) for better matching.
    // Old: Hashtag 0.3, Text 0.5, Author 0.2
    // New: Hashtag 0.1, EnrichedText 0.7, Author 0.2
    private static final double WEIGHT_HASHTAG = 0.1;
    private static final double WEIGHT_TEXT = 0.7;
    private static final double WEIGHT_AUTHOR = 0.2;

    public PostSimilarityCalculator() {
        this.tfidfCalculator = new TFIDFCalculator();
    }

    /**
     * Pre-calculates TF-IDF vectors and Tag Sets for the entire corpus.
     * Call this ONCE before starting clustering.
     */
    public void prepare(List<Status> corpus) {
        vectorCache.clear();
        tagCache.clear();
        
        if (corpus == null || corpus.isEmpty()) return;

        // 1. Build Global IDF (Inverse Document Frequency)
        tfidfCalculator.buildIDFIndex(corpus);

        // 2. Pre-calculate Vectors and Tags for every post
        for (Status post : corpus) {
            if (post.id == null) continue;
            
            // Calculate Vector ONCE
            TFIDFCalculator.SparseVector vec = tfidfCalculator.calculateTFIDFVector(post);
            vectorCache.put(post.id, vec);
            
            // Extract Tags ONCE
            tagCache.put(post.id, extractTags(post));
        }
    }

    public double calculateSimilarity(Status post1, Status post2) {
        // No exceptions in hot paths. Just return 0.
        if (post1 == null || post2 == null || post1.id == null || post2.id == null) {
            return 0.0;
        }

        // Optimization: Identity check
        if (post1 == post2 || post1.id.equals(post2.id)) {
            return 1.0;
        }

        // Check cache first (significant speedup for repeated comparisons)
        Double cached = similarityCache.get(post1.id, post2.id);
        if (cached != null) {
            return cached;
        }

        double textSim = textSimilarity(post1.id, post2.id);
        double hashtagSim = hashtagSimilarity(post1.id, post2.id);
        double authorSim = authorSimilarity(post1, post2);

        // Calculate weighted components for the final score
        double weightedHashtag = hashtagSim * WEIGHT_HASHTAG;
        double weightedText = textSim * WEIGHT_TEXT;
        double weightedAuthor = authorSim * WEIGHT_AUTHOR;
        double finalScore = weightedHashtag + weightedText + weightedAuthor;

        // Cache the result for future lookups
        similarityCache.put(post1.id, post2.id, finalScore);

        // X-Ray Telemetry: Log detailed similarity breakdown in DEBUG mode
        // Only log matches above threshold to avoid spamming the log
        if (BuildConfig.DEBUG && finalScore > LOG_THRESHOLD) {
            Log.d(TAG, String.format(Locale.US,
                "MATCH [%s] vs [%s] | Total: %.3f | Tags(%.2f): %.3f | Text(%.2f): %.3f | Auth: %.1f",
                truncateId(post1.id), truncateId(post2.id), finalScore,
                hashtagSim, weightedHashtag,
                textSim, weightedText,
                authorSim
            ));
        }

        return finalScore;
    }
    
    /**
     * Truncates a post ID to the last 8 characters for readable logs.
     */
    private static String truncateId(String id) {
        if (id == null) return "null";
        return id.length() > 8 ? "..." + id.substring(id.length() - 8) : id;
    }

    private double textSimilarity(String id1, String id2) {
        TFIDFCalculator.SparseVector vec1 = vectorCache.get(id1);
        TFIDFCalculator.SparseVector vec2 = vectorCache.get(id2);
        
        if (vec1 == null || vec2 == null) return 0.0;
        
        return tfidfCalculator.calculateCosineSimilarity(vec1, vec2);
    }

    private double hashtagSimilarity(String id1, String id2) {
        Set<String> tags1 = tagCache.get(id1);
        Set<String> tags2 = tagCache.get(id2);

        if (tags1 == null || tags1.isEmpty() || tags2 == null || tags2.isEmpty()) {
            return 0.0;
        }

        // Optimization: Check the smaller set against the larger set
        // to avoid allocating a massive intersection set
        Set<String> smaller = (tags1.size() < tags2.size()) ? tags1 : tags2;
        Set<String> larger = (tags1.size() < tags2.size()) ? tags2 : tags1;

        int intersectionSize = 0;
        for (String tag : smaller) {
            if (larger.contains(tag)) {
                intersectionSize++;
            }
        }
        
        if (intersectionSize == 0) return 0.0;

        // Union size = Size1 + Size2 - Intersection
        int unionSize = tags1.size() + tags2.size() - intersectionSize;
        
        return (double) intersectionSize / unionSize;
    }

    private Set<String> extractTags(Status status) {
        if (status.tags == null || status.tags.isEmpty()) {
            return Collections.emptySet();
        }
        Set<String> tags = new HashSet<>(status.tags.size());
        for (Hashtag tag : status.tags) {
            if (tag.name != null) tags.add(tag.name.toLowerCase());
        }
        return tags;
    }

    private double authorSimilarity(Status post1, Status post2) {
        if (post1.account == null || post2.account == null) return 0.0;
        return post1.account.id.equals(post2.account.id) ? 1.0 : 0.0;
    }

    /**
     * Returns the cached TF-IDF vector for a post ID.
     * Useful for debug overlays to show "why" a post was ranked.
     * Returns null if the cache was not warmed with prepare().
     */
    public TFIDFCalculator.SparseVector getVectorFromCache(String statusId) {
        return vectorCache.get(statusId);
    }
    
    /**
     * Clears the global similarity cache.
     * Call this when switching accounts or when cache invalidation is needed.
     */
    public static void clearSimilarityCache() {
        similarityCache.clear();
    }
    
    /**
     * Returns telemetry statistics for the similarity cache.
     * Useful for debugging and performance monitoring.
     */
    public static String getSimilarityCacheStats() {
        return similarityCache.getStats();
    }
}
