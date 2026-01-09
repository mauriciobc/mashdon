package org.joinmastodon.android.algorithm;

import org.joinmastodon.android.model.Status;

import java.util.ArrayList;
import java.util.AbstractMap;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;

import java.util.Set;

import org.joinmastodon.android.algorithm.TextProcessor;
import org.joinmastodon.android.algorithm.SynonymDatabase;

public class TFIDFCalculator {

    // Weight constants for vector expansion
    private static final double WEIGHT_ORIGINAL = 1.0;
    private static final double WEIGHT_SYNONYM = 0.5;
    private static final double WEIGHT_TRIGRAM = 0.2;

    // Safety limit: max terms in a vector to prevent memory bloat
    private static final int MAX_VECTOR_SIZE = 100;

    // Minimum word length for synonym/trigram expansion (avoid noise)
    private static final int MIN_WORD_LENGTH_FOR_EXPANSION = 4;
    private final TextProcessor textProcessor;
    // Map Term -> IDF Score
    private final Map<String, Double> idfMap = new HashMap<>();
    private final Object idfLock = new Object();

    // Optional: Synonym database for vector expansion
    private SynonymDatabase synonymDatabase;

    // Flag: enable fuzzy matching (synonyms + trigrams)
    private boolean enableFuzzyMatching = true;

    public TFIDFCalculator() {
        this(new TextProcessor(), null);
    }

    /**
     * Constructor with synonym database for enhanced matching.
     * 
     * @param synonymDatabase The loaded synonym database (can be null)
     */
    public TFIDFCalculator(SynonymDatabase synonymDatabase) {
        this(new TextProcessor(), synonymDatabase);
    }

    /**
     * Constructor with dependency injection.
     */
    public TFIDFCalculator(TextProcessor textProcessor, SynonymDatabase synonymDatabase) {
        this.textProcessor = textProcessor;
        this.synonymDatabase = synonymDatabase;
    }

    /**
     * Sets whether fuzzy matching (synonyms + trigrams) is enabled.
     * Disable on low-end devices to save memory.
     */
    public void setFuzzyMatchingEnabled(boolean enabled) {
        this.enableFuzzyMatching = enabled;
    }

    /**
     * Sets the synonym database for vector expansion.
     */
    public void setSynonymDatabase(SynonymDatabase db) {
        this.synonymDatabase = db;
    }

    public void buildIDFIndex(List<Status> corpus) {
        synchronized (idfLock) {
            idfMap.clear();
            if (corpus == null || corpus.isEmpty())
                return;

            Map<String, Integer> docFreq = new HashMap<>();
            int totalDocs = corpus.size();

            // Reusable set to avoid GC churn
            Set<String> uniqueTokens = new HashSet<>();

            for (Status status : corpus) {
                List<String> tokens = textProcessor.extractTokens(status);
                if (tokens.isEmpty())
                    continue;

                // Optimization: Count distinct terms per document (reuse set)
                uniqueTokens.clear();
                uniqueTokens.addAll(tokens);
                for (String token : uniqueTokens) {
                    // Java 8 merge is cleaner and slightly faster than getOrDefault + put
                    docFreq.merge(token, 1, Integer::sum);
                }
            }

            for (Map.Entry<String, Integer> entry : docFreq.entrySet()) {
                // FIX: Smoothed IDF
                // 1. Add 1 to denominator to avoid division by zero (standard).
                // 2. Add 1.0 to the result.
                // Why? So that even if a term appears in ALL docs (log=0),
                // it still has a base weight of 1.0. The TF (count) will then drive the score.
                // This prevents negative IDF values for very common terms.
                double idf = Math.log((double) totalDocs / (1 + entry.getValue())) + 1.0;
                idfMap.put(entry.getKey(), idf);
            }
        }
    }

    /**
     * Gets a copy of the current IDF map.
     * Thread-safe: returns a defensive copy.
     * 
     * @return A copy of the IDF map, or empty map if not built yet
     */
    public Map<String, Double> getIdfMap() {
        synchronized (idfLock) {
            return new HashMap<>(idfMap);
        }
    }

    /**
     * Sets the IDF map from an external source (e.g., cache).
     * Thread-safe: replaces the current map atomically.
     * 
     * @param idfMap The IDF map to set (can be null, will be treated as empty)
     */
    public void setIdfMap(Map<String, Double> idfMap) {
        synchronized (idfLock) {
            this.idfMap.clear();
            if (idfMap != null && !idfMap.isEmpty()) {
                this.idfMap.putAll(idfMap);
            }
        }
    }

    /**
     * Calculates the TF-IDF vector AND its Euclidean Norm (magnitude).
     * Returns a wrapper object so we don't recalculate norm later.
     */
    public SparseVector calculateTFIDFVector(Status status) {
        List<String> tokens = textProcessor.extractTokens(status);
        Map<String, Double> vectorMap = new HashMap<>();

        if (tokens.isEmpty())
            return new SparseVector(vectorMap, 0.0);

        // 1. Calculate TF for original tokens (optimized to avoid boxing/unboxing)
        Map<String, int[]> termCounts = new HashMap<>();
        int maxFreq = 0;

        for (String token : tokens) {
            int[] countHolder = termCounts.computeIfAbsent(token, k -> new int[1]);
            countHolder[0]++;
            if (countHolder[0] > maxFreq)
                maxFreq = countHolder[0];
        }

        // 2. Calculate TF-IDF for original terms
        synchronized (idfLock) {
            for (Map.Entry<String, int[]> entry : termCounts.entrySet()) {
                String term = entry.getKey();
                double tf = 0.5 + 0.5 * ((double) entry.getValue()[0] / maxFreq);
                double idf = idfMap.getOrDefault(term, 0.0);

                double score = tf * idf * WEIGHT_ORIGINAL;
                if (score > 0) {
                    vectorMap.put(term, score);
                }
            }
        }

        // 3. Expand vector with synonyms and trigrams (if enabled)
        if (enableFuzzyMatching) {
            expandVectorWithSynonyms(vectorMap, termCounts.keySet());
            expandVectorWithTrigrams(vectorMap, termCounts.keySet());
        }

        // 4. Apply size limit with IDF-aware prioritization
        if (vectorMap.size() > MAX_VECTOR_SIZE) {
            synchronized (idfLock) {
                vectorMap = trimVectorToTopTerms(vectorMap, MAX_VECTOR_SIZE, idfMap);
            }
        }

        // 5. Calculate final norm
        double normSq = 0.0;
        for (double score : vectorMap.values()) {
            normSq += score * score;
        }

        return new SparseVector(Collections.unmodifiableMap(vectorMap), Math.sqrt(normSq));
    }

    /**
     * Expands vector with synonyms for each term.
     * Uses lower weight (0.5) to prevent semantic drift.
     */
    private void expandVectorWithSynonyms(Map<String, Double> vector, Set<String> originalTerms) {
        if (synonymDatabase == null)
            return;

        for (String term : originalTerms) {
            // Only expand words with enough characters
            if (term.length() < MIN_WORD_LENGTH_FOR_EXPANSION)
                continue;

            Double originalScore = vector.get(term);
            if (originalScore == null || originalScore <= 0)
                continue;

            // Get top 3 synonyms
            Set<String> synonyms = synonymDatabase.getSynonyms(term);
            int count = 0;
            for (String synonym : synonyms) {
                if (count >= 3)
                    break;
                if (synonym.length() < 3)
                    continue; // Skip very short synonyms
                if (originalTerms.contains(synonym))
                    continue; // Already in vector

                // Synonym gets weighted score: original * WEIGHT_SYNONYM
                double synScore = originalScore * WEIGHT_SYNONYM;
                vector.merge(synonym, synScore, Math::max);
                count++;
            }
        }
    }

    /**
     * Expands vector with trigrams for fuzzy matching.
     * Uses lowest weight (0.2) as safety net for cognates/misspellings.
     */
    private void expandVectorWithTrigrams(Map<String, Double> vector, Set<String> originalTerms) {
        for (String term : originalTerms) {
            // Only generate trigrams for longer words
            if (term.length() < MIN_WORD_LENGTH_FOR_EXPANSION)
                continue;

            Double originalScore = vector.get(term);
            if (originalScore == null || originalScore <= 0)
                continue;

            List<String> termTrigrams = textProcessor.generateTrigrams(term);
            for (String trigram : termTrigrams) {
                if (originalTerms.contains(trigram))
                    continue; // Don't overwrite real words

                double triScore = originalScore * WEIGHT_TRIGRAM;
                // Use max to avoid over-counting shared trigrams
                vector.merge(trigram, triScore, Math::max);
            }
        }
    }

    /**
     * Trims vector to top N terms by IDF-adjusted score.
     * Memory guardrail to prevent bloated vectors on long posts.
     *
     * Uses IDF-adjusted scoring to prioritize discriminative (rare) terms:
     * adjustedScore = rawScore * log(idfValue)
     *
     * This ensures terms with high IDF (rare, more discriminative) are kept
     * over terms with high TF but low IDF (common words).
     */
    private Map<String, Double> trimVectorToTopTerms(Map<String, Double> vector, int limit, Map<String, Double> idfMap) {
        if (vector.size() <= limit)
            return vector;

        // Use a Min-Heap to keep the top K elements by IDF-adjusted score.
        // We want to keep the most discriminative terms, so we remove the least.
        PriorityQueue<Map.Entry<String, Double>> minHeap = new PriorityQueue<>(limit + 1,
                (a, b) -> Double.compare(
                        getIdfAdjustedScore(a.getKey(), a.getValue(), idfMap),
                        getIdfAdjustedScore(b.getKey(), b.getValue(), idfMap)));

        for (Map.Entry<String, Double> entry : vector.entrySet()) {
            double adjustedScore = getIdfAdjustedScore(entry.getKey(), entry.getValue(), idfMap);
            Map.Entry<String, Double> adjustedEntry = new AbstractMap.SimpleEntry<>(entry.getKey(), adjustedScore);
            minHeap.offer(adjustedEntry);
            if (minHeap.size() > limit) {
                minHeap.poll(); // Remove the smallest (least IDF-adjusted score)
            }
        }

        // Rebuild the vector with original scores (not adjusted scores)
        Map<String, Double> trimmed = new HashMap<>(limit);
        for (Map.Entry<String, Double> entry : minHeap) {
            // Retrieve the original raw TF-IDF score from the input vector
            Double originalScore = vector.get(entry.getKey());
            if (originalScore != null) {
                trimmed.put(entry.getKey(), originalScore);
            }
        }
        return trimmed;
    }

    /**
     * Computes IDF-adjusted score for term prioritization during trimming.
     *
     * Formula: adjustedScore = rawScore * log(idfValue + 1)
     *
     * Using log(idf + 1) provides:
     * - Monotonic increase with IDF (higher IDF = higher adjustment)
     * - Conservative scaling (doesn't over-penalize moderately common terms)
     * - Handles edge case where idfValue could be 0 or 1
     */
    private double getIdfAdjustedScore(String term, double rawScore, Map<String, Double> idfMap) {
        double idfValue = idfMap.getOrDefault(term, 1.0);
        double logIdf = Math.log(idfValue + 1.0);
        return rawScore * logIdf;
    }

    // Overload for compatibility if you really need just the map (Warning: Lossy)
    public Map<String, Double> calculateTFIDFVectorMap(Status status) {
        return calculateTFIDFVector(status).vector;
    }

    public double calculateCosineSimilarity(SparseVector v1, SparseVector v2) {
        if (v1.norm == 0 || v2.norm == 0)
            return 0.0;

        // Optimization: Iterate over the smaller vector
        Map<String, Double> smallMap = (v1.vector.size() < v2.vector.size()) ? v1.vector : v2.vector;
        Map<String, Double> largeMap = (v1.vector.size() < v2.vector.size()) ? v2.vector : v1.vector;

        double dotProduct = 0.0;

        for (Map.Entry<String, Double> entry : smallMap.entrySet()) {
            Double val2 = largeMap.get(entry.getKey());
            if (val2 != null) {
                dotProduct += entry.getValue() * val2;
            }
        }

        return dotProduct / (v1.norm * v2.norm);
    }

    /**
     * Immutable Value Object to hold the vector and its pre-calculated norm.
     */
    public static class SparseVector {
        public final Map<String, Double> vector;
        public final double norm;

        public SparseVector(Map<String, Double> vector, double norm) {
            this.vector = vector;
            this.norm = norm;
        }
    }
}
