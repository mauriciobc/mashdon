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

    public static List<String> extractTopKeywords(SparseVector vector, int limit) {
        if (vector == null || vector.vector.isEmpty()) {
            return Collections.emptyList();
        }

        List<Map.Entry<String, Double>> entries = new ArrayList<>(vector.vector.entrySet());
        Collections.sort(entries, (e1, e2) -> Double.compare(e2.getValue(), e1.getValue()));

        List<String> keywords = new ArrayList<>();
        for (int i = 0; i < Math.min(entries.size(), limit); i++) {
            keywords.add(entries.get(i).getKey());
        }

        return keywords;
    }
    
    public static KeywordsWithWeights extractTopKeywordsWithWeights(SparseVector vector, int limit) {
        if (vector == null || vector.vector.isEmpty()) {
            return new KeywordsWithWeights(Collections.emptyList(), Collections.emptyList());
        }

        List<Map.Entry<String, Double>> entries = new ArrayList<>(vector.vector.entrySet());
        Collections.sort(entries, (e1, e2) -> Double.compare(e2.getValue(), e1.getValue()));

        List<String> keywords = new ArrayList<>();
        List<Double> weights = new ArrayList<>();
        double maxWeight = entries.isEmpty() ? 1.0 : entries.get(0).getValue();
        if (maxWeight <= 0) maxWeight = 1.0;

        for (int i = 0; i < Math.min(entries.size(), limit); i++) {
            Map.Entry<String, Double> e = entries.get(i);
            keywords.add(e.getKey());
            weights.add(e.getValue() / maxWeight);
        }

        return new KeywordsWithWeights(keywords, weights);
    }
    
    public static class KeywordsWithWeights {
        public final List<String> keywords;
        public final List<Double> weights;
        
        public KeywordsWithWeights(List<String> keywords, List<Double> weights) {
            this.keywords = keywords;
            this.weights = weights;
        }
    }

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
    
    public static SparseVector createReferenceVectorFromKeywords(List<String> keywords, List<Double> weights) {
        if (keywords == null || keywords.isEmpty()) {
            return new SparseVector(Collections.emptyMap(), 0.0);
        }

        if (weights == null || weights.size() != keywords.size()) {
            return createReferenceVectorFromKeywords(keywords);
        }

        Map<String, Double> vectorMap = new HashMap<>();
        double sumSquares = 0.0;

        for (int i = 0; i < keywords.size(); i++) {
            String word = keywords.get(i);
            double weight = weights.get(i);
            if (weight <= 0) weight = 0.1;
            
            vectorMap.put(word, weight);
            sumSquares += weight * weight;
        }

        return new SparseVector(vectorMap, Math.sqrt(sumSquares));
    }

    public static String normalizeHashtag(String tag) {
        if (tag == null) return "";
        return tag.trim().replace("#", "").toLowerCase();
    }

    public static boolean hasMatchingHashtag(Status status, Set<String> targetTags) {
        if (targetTags == null || targetTags.isEmpty()) return false;

        Status content = status.reblog != null ? status.reblog : status;
        if (content.tags == null || content.tags.isEmpty()) return false;

        for (Hashtag postTag : content.tags) {
            if (postTag.name == null) continue;

            String normalized = normalizeHashtag(postTag.name);
            if (targetTags.contains(normalized)) {
                return true;
            }
        }
        return false;
    }

    public static boolean hasMatchingHashtag(Status status, List<String> targetTags) {
        if (targetTags == null || targetTags.isEmpty()) return false;

        Set<String> normalizedSet = new java.util.HashSet<>();
        for (String tag : targetTags) {
            String normalized = normalizeHashtag(tag);
            if (!normalized.isEmpty()) {
                normalizedSet.add(normalized);
            }
        }
        
        return hasMatchingHashtag(status, normalizedSet);
    }
}
