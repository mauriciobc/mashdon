package org.joinmastodon.android.algorithm;

import org.joinmastodon.android.algorithm.TFIDFCalculator.SparseVector;
import org.joinmastodon.android.model.Hashtag;
import org.joinmastodon.android.model.Status;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Utility class for Feed Chef algorithm logic.
 * Stateless, allocation-conscious, deterministic.
 */
public class FeedChefUtils {

    /**
     * EXTRACTOR: Saves the "Why".
     * Extracts top N terms from a TF-IDF vector for persistence.
     * Saves user intent without saving the fragile math.
     */
    public static List<String> extractTopKeywords(SparseVector vector, int limit) {
        if (vector == null || vector.vector.isEmpty()) {
            return Collections.emptyList();
        }

        List<Map.Entry<String, Double>> entries = new ArrayList<>(vector.vector.entrySet());

        // Sort Descending: O(N log N).
        // For a post (max ~50 unique words), this is negligible.
        // Don't over-optimize with MinHeaps unless posts get huge.
        Collections.sort(entries, (e1, e2) -> Double.compare(e2.getValue(), e1.getValue()));

        List<String> keywords = new ArrayList<>();
        for (int i = 0; i < Math.min(entries.size(), limit); i++) {
            keywords.add(entries.get(i).getKey());
        }

        return keywords;
    }
    
    /**
     * EXTRACTOR WITH WEIGHTS: Extracts top N terms AND their weights.
     * Returns a pair: [0] = keywords list, [1] = weights list (parallel arrays).
     * 
     * Use this for "More Like This" to preserve importance ranking.
     */
    public static KeywordsWithWeights extractTopKeywordsWithWeights(SparseVector vector, int limit) {
        if (vector == null || vector.vector.isEmpty()) {
            return new KeywordsWithWeights(Collections.emptyList(), Collections.emptyList());
        }

        List<Map.Entry<String, Double>> entries = new ArrayList<>(vector.vector.entrySet());
        Collections.sort(entries, (e1, e2) -> Double.compare(e2.getValue(), e1.getValue()));

        List<String> keywords = new ArrayList<>();
        List<Double> weights = new ArrayList<>();
        
        // Normalize weights to 0.0-1.0 range based on max
        double maxWeight = entries.isEmpty() ? 1.0 : entries.get(0).getValue();
        if (maxWeight <= 0) maxWeight = 1.0;
        
        for (int i = 0; i < Math.min(entries.size(), limit); i++) {
            Map.Entry<String, Double> e = entries.get(i);
            keywords.add(e.getKey());
            weights.add(e.getValue() / maxWeight); // Normalize to 0-1
        }

        return new KeywordsWithWeights(keywords, weights);
    }
    
    /**
     * Holder for keywords and their corresponding weights.
     */
    public static class KeywordsWithWeights {
        public final List<String> keywords;
        public final List<Double> weights;
        
        public KeywordsWithWeights(List<String> keywords, List<Double> weights) {
            this.keywords = keywords;
            this.weights = weights;
        }
    }

    /**
     * RECONSTRUCTOR: Restores the "Why".
     * Creates a standard unit-weight vector for "Cold Start" similarity.
     */
    public static SparseVector createReferenceVectorFromKeywords(List<String> keywords) {
        if (keywords == null || keywords.isEmpty()) {
            return new SparseVector(Collections.emptyMap(), 0.0);
        }

        Map<String, Double> vectorMap = new HashMap<>();
        double sumSquares = 0.0;

        for (String word : keywords) {
            vectorMap.put(word, 1.0);
            sumSquares += 1.0;
        }

        return new SparseVector(vectorMap, Math.sqrt(sumSquares));
    }
    
    /**
     * RECONSTRUCTOR WITH WEIGHTS: Restores the "Why" with original importance.
     * Uses stored weights instead of flat 1.0 for better reconstruction.
     * 
     * @param keywords The saved keywords
     * @param weights The saved weights (parallel to keywords). If null, falls back to 1.0.
     */
    public static SparseVector createReferenceVectorFromKeywords(List<String> keywords, List<Double> weights) {
        if (keywords == null || keywords.isEmpty()) {
            return new SparseVector(Collections.emptyMap(), 0.0);
        }
        
        // Fallback to equal weights if none provided
        if (weights == null || weights.size() != keywords.size()) {
            return createReferenceVectorFromKeywords(keywords);
        }

        Map<String, Double> vectorMap = new HashMap<>();
        double sumSquares = 0.0;

        for (int i = 0; i < keywords.size(); i++) {
            String word = keywords.get(i);
            double weight = weights.get(i);
            if (weight <= 0) weight = 0.1; // Minimum weight to avoid zero
            
            vectorMap.put(word, weight);
            sumSquares += weight * weight;
        }

        return new SparseVector(vectorMap, Math.sqrt(sumSquares));
    }

    /**
     * Normalizes a hashtag: trim, remove #, lowercase.
     * Returns empty string for null input (no allocation of null checks downstream).
     */
    public static String normalizeHashtag(String tag) {
        if (tag == null) return "";
        return tag.trim().replace("#", "").toLowerCase();
    }

    /**
     * CHECKER: Strict deterministic check.
     * Returns TRUE only if the status contains one of the target tags.
     * Returns FALSE if targetTags is null or empty.
     * 
     * @param status The post to check
     * @param targetTags A pre-normalized Set of tags (lowercase, no #). Caller owns normalization.
     */
    public static boolean hasMatchingHashtag(Status status, Set<String> targetTags) {
        // 1. Fast Fail
        if (targetTags == null || targetTags.isEmpty()) return false;

        Status content = status.reblog != null ? status.reblog : status;
        if (content.tags == null || content.tags.isEmpty()) return false;

        // 2. O(N) Scan with O(1) Lookup
        for (Hashtag postTag : content.tags) {
            if (postTag.name == null) continue;

            String normalized = normalizeHashtag(postTag.name);
            if (targetTags.contains(normalized)) {
                return true;
            }
        }
        return false;
    }

    /**
     * CHECKER: List-based overload for backward compatibility.
     * Converts List to Set internally - use Set version if calling in a loop.
     * Returns FALSE if targetTags is null or empty.
     */
    public static boolean hasMatchingHashtag(Status status, List<String> targetTags) {
        if (targetTags == null || targetTags.isEmpty()) return false;
        
        // Convert once, then delegate
        Set<String> normalizedSet = new java.util.HashSet<>();
        for (String tag : targetTags) {
            String normalized = normalizeHashtag(tag);
            if (!normalized.isEmpty()) {
                normalizedSet.add(normalized);
            }
        }
        
        return hasMatchingHashtag(status, normalizedSet);
    }
    
    /**
     * Finds the ID of the chronologically oldest status in the list.
     * This is used for proper pagination - we need the oldest item's ID
     * to request the next page of results from the API.
     * 
     * For boosts (reblogs), uses the boost date (status.createdAt), not the
     * original post date, to ensure proper chronological pagination.
     * 
     * @param statuses List of statuses (may be in any order)
     * @return The ID of the oldest status, or null if the list is empty or all statuses lack dates
     */
    public static String findOldestStatusId(List<Status> statuses) {
        if (statuses == null || statuses.isEmpty()) {
            return null;
        }

        Status oldest = null;
        for (Status s : statuses) {
            Status content = s.reblog != null ? s.reblog : s;
            if (content.createdAt == null)
                continue;

            if (oldest == null) {
                oldest = s;
            } else {
                Status oldestContent = oldest.reblog != null ? oldest.reblog : oldest;
                if (oldestContent.createdAt == null || content.createdAt.isBefore(oldestContent.createdAt)) {
                    oldest = s;
                }
            }
        }

        return oldest != null ? oldest.id : null;
    }
}
