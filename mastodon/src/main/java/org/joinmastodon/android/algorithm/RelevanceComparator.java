package org.joinmastodon.android.algorithm;

import org.joinmastodon.android.model.Status;
import org.joinmastodon.android.algorithm.TFIDFCalculator.SparseVector;

import java.util.Comparator;
import java.util.HashMap;
import java.util.Map;

/**
 * Sorts Status objects based on their similarity to a "Reference Vector" (e.g., a post the user liked).
 * 
 * ARCHITECTURE NOTE:
 * We pre-compute scores in the constructor ("Kitchen" stage) rather than lazily in compare().
 * Sorting algorithms call compare() thousands of times. Math inside compare() = UI Lag.
 * 
 * With N posts and Timsort's O(N log N) comparisons:
 * - 1,000 posts = ~10,000 comparisons
 * - If cosine similarity was calculated in compare(), we'd have 10,000 vector operations.
 * - By pre-calculating, we have N vector operations (once per post) + O(1) lookups during sort.
 */
public class RelevanceComparator implements Comparator<Status> {

    // Map of Post ID -> Similarity Score (0.0 to 1.0)
    private final Map<String, Double> scoreCache;

    /**
     * Creates a new RelevanceComparator that pre-calculates similarity scores.
     * 
     * @param referenceVector The "More Like This" target vector (the post the user wants more of).
     * @param feedVectors     A map of ALL available vectors in the feed (Status ID -> Vector).
     * @param calculator      The TF-IDF calculator for computing cosine similarity.
     */
    public RelevanceComparator(SparseVector referenceVector, 
                               Map<String, SparseVector> feedVectors, 
                               TFIDFCalculator calculator) {
        
        this.scoreCache = new HashMap<>(feedVectors.size());
        
        // PRE-CALCULATION LOOP: O(N)
        // We do the heavy lifting here, once, instead of O(N log N) times during sort.
        for (Map.Entry<String, SparseVector> entry : feedVectors.entrySet()) {
            String statusId = entry.getKey();
            SparseVector candidateVector = entry.getValue();

            // Calculate similarity between Reference and Candidate
            double score = calculator.calculateCosineSimilarity(referenceVector, candidateVector);
            
            this.scoreCache.put(statusId, score);
        }
    }

    @Override
    public int compare(Status s1, Status s2) {
        // FAST LOOKUP: O(1)
        // No math here - just HashMap access, which is what we want during sorting.
        double score1 = scoreCache.getOrDefault(s1.id, 0.0);
        double score2 = scoreCache.getOrDefault(s2.id, 0.0);

        // Sort DESCENDING (Highest score first)
        // We want the most relevant posts at the top
        return Double.compare(score2, score1);
    }
    
    /**
     * Retrieves the pre-calculated similarity score for a post.
     * Useful for UI display (e.g., showing "98% match").
     * 
     * @param statusId The ID of the status to get the score for.
     * @return The similarity score between 0.0 and 1.0, or 0.0 if not found.
     */
    public double getScore(String statusId) {
        return scoreCache.getOrDefault(statusId, 0.0);
    }
    
    /**
     * Returns the number of posts with pre-calculated scores.
     * Useful for debugging/logging.
     * 
     * @return The size of the score cache.
     */
    public int getCachedScoreCount() {
        return scoreCache.size();
    }
}
