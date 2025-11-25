package org.joinmastodon.android.algorithm;

import org.joinmastodon.android.model.Hashtag;
import org.joinmastodon.android.model.Status;

import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

public class PostSimilarityCalculator {
    private final TFIDFCalculator tfidfCalculator;
    private static final double WEIGHT_HASHTAG = 0.3;
    private static final double WEIGHT_TEXT = 0.5;
    private static final double WEIGHT_AUTHOR = 0.2;

    public PostSimilarityCalculator() {
        this.tfidfCalculator = new TFIDFCalculator();
    }

    public void prepare(List<Status> corpus) {
        tfidfCalculator.buildIDFIndex(corpus);
    }

    public double calculateSimilarity(Status post1, Status post2) {
        if (post1 == null) {
            throw new IllegalArgumentException("post1 cannot be null");
        }
        if (post2 == null) {
            throw new IllegalArgumentException("post2 cannot be null");
        }
        
        double hashtagSim = hashtagSimilarity(post1, post2);
        double textSim = textSimilarity(post1, post2);
        double authorSim = authorSimilarity(post1, post2);

        return (hashtagSim * WEIGHT_HASHTAG) + (textSim * WEIGHT_TEXT) + (authorSim * WEIGHT_AUTHOR);
    }

    public double textSimilarity(Status post1, Status post2) {
        if (post1 == null) {
            throw new IllegalArgumentException("post1 cannot be null");
        }
        if (post2 == null) {
            throw new IllegalArgumentException("post2 cannot be null");
        }
        Map<String, Double> vec1 = tfidfCalculator.calculateTFIDFVector(post1);
        Map<String, Double> vec2 = tfidfCalculator.calculateTFIDFVector(post2);
        return tfidfCalculator.calculateCosineSimilarity(vec1, vec2);
    }
    
    public double textSimilarity(Map<String, Double> vec1, Map<String, Double> vec2) {
        return tfidfCalculator.calculateCosineSimilarity(vec1, vec2);
    }

    private double hashtagSimilarity(Status post1, Status post2) {
        Set<String> tags1 = getTags(post1);
        Set<String> tags2 = getTags(post2);

        if (tags1.isEmpty() && tags2.isEmpty()) return 0.0;

        Set<String> intersection = new HashSet<>(tags1);
        intersection.retainAll(tags2);

        Set<String> union = new HashSet<>(tags1);
        union.addAll(tags2);

        if (union.isEmpty()) return 0.0;
        return (double) intersection.size() / union.size();
    }

    private Set<String> getTags(Status status) {
        Set<String> tags = new HashSet<>();
        if (status.tags != null) {
            for (Hashtag tag : status.tags) {
                if (tag.name != null) tags.add(tag.name.toLowerCase());
            }
        }
        return tags;
    }

    private double authorSimilarity(Status post1, Status post2) {
        if (post1.account == null || post2.account == null) return 0.0;
        return post1.account.id.equals(post2.account.id) ? 1.0 : 0.0;
    }
}

