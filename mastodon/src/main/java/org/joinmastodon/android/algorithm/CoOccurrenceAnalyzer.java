package org.joinmastodon.android.algorithm;

import org.joinmastodon.android.model.Status;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

public class CoOccurrenceAnalyzer {
    // A -> B -> Count
    // Stores co-occurrence counts. Only stores (A, B) where A < B to save memory (half size of symmetric matrix).
    private final Map<String, Map<String, Integer>> coOccurrenceMatrix = new HashMap<>();
    private final Map<String, Integer> termFrequency = new HashMap<>();
    private int totalPairs = 0;
    
    private final TextProcessor textProcessor;

    public CoOccurrenceAnalyzer() {
        this.textProcessor = new TextProcessor();
    }

    public void analyze(List<Status> corpus) {
        coOccurrenceMatrix.clear();
        termFrequency.clear();
        totalPairs = 0;

        if (corpus == null || corpus.isEmpty()) return;

        // Reusable list to avoid allocating ArrayList in the loop
        List<String> tokenBuffer = new ArrayList<>();

        for (Status status : corpus) {
            // Optimization: TextProcessor should ideally return a set or we filter here
            // Assuming extractTokens returns raw list including duplicates
            List<String> tokens = textProcessor.extractTokens(status);
            if (tokens.isEmpty()) continue;

            // Deduplicate per document (Boolean Window)
            // We use a Set for uniqueness, but we need an ordered list for the double loop
            Set<String> uniqueTokens = new HashSet<>(tokens);
            
            // Re-use buffer
            tokenBuffer.clear();
            tokenBuffer.addAll(uniqueTokens);

            int size = tokenBuffer.size();
            for (int i = 0; i < size; i++) {
                String term1 = tokenBuffer.get(i);
                
                // 1. Count Global Term Frequency (TF)
                termFrequency.merge(term1, 1, Integer::sum);

                for (int j = i + 1; j < size; j++) {
                    String term2 = tokenBuffer.get(j);
                    addCoOccurrence(term1, term2);
                    totalPairs++;
                }
            }
        }
    }

    private void addCoOccurrence(String term1, String term2) {
        // Enforce ordering to avoid duplicating data in memory (A < B)
        // We only store ONE direction. 
        String key1, key2;
        if (term1.compareTo(term2) < 0) {
            key1 = term1;
            key2 = term2;
        } else {
            key1 = term2;
            key2 = term1;
        }

        Map<String, Integer> inner = coOccurrenceMatrix.computeIfAbsent(key1, k -> new HashMap<>());
        inner.merge(key2, 1, Integer::sum);
    }

    public List<String> getRelatedTerms(String term, int maxTerms) {
        if (term == null || !termFrequency.containsKey(term)) {
            return Collections.emptyList();
        }

        // Retrieval logic for Memory Optimized (Asymmetric) Storage.
        // Since we only store A < B, we must search:
        // 1. term -> X (Forward)
        // 2. X -> term (Backward)
        
        List<TermScore> scores = new ArrayList<>();
        int countTerm = termFrequency.get(term);

        // 1. Look for Forward pairs (term -> X)
        Map<String, Integer> forward = coOccurrenceMatrix.get(term);
        if (forward != null) {
            for (Map.Entry<String, Integer> entry : forward.entrySet()) {
                scores.add(new TermScore(entry.getKey(), calculatePMI(countTerm, termFrequency.get(entry.getKey()), entry.getValue())));
            }
        }

        // 2. Look for Backward pairs (X -> term)
        // This scan is O(UniqueWords), which is acceptable for local feeds (< 2000 words) to save 50% memory.
        for (Map.Entry<String, Map<String, Integer>> entry : coOccurrenceMatrix.entrySet()) {
            String otherTerm = entry.getKey();
            Map<String, Integer> subMap = entry.getValue();
            if (subMap.containsKey(term)) {
                scores.add(new TermScore(otherTerm, calculatePMI(countTerm, termFrequency.get(otherTerm), subMap.get(term))));
            }
        }

        // 3. Sort by PMI (Descending)
        Collections.sort(scores, (a, b) -> Double.compare(b.score, a.score));

        // 4. Extract Top N
        List<String> result = new ArrayList<>();
        for (int i = 0; i < Math.min(scores.size(), maxTerms); i++) {
            result.add(scores.get(i).term);
        }
        return result;
    }

    /**
     * Calculates Pointwise Mutual Information.
     * PMI = log( P(x,y) / (P(x) * P(y)) )
     * Simplified: log( (Count(x,y) * TotalPairs) / (Count(x) * Count(y)) )
     */
    private double calculatePMI(int countX, int countY, int countXY) {
        if (countXY < 2) return 0.0; // Filter noise (pairs appearing only once)
        
        double numerator = (double) countXY * totalPairs;
        double denominator = (double) countX * countY;
        
        if (denominator == 0) return 0.0;
        
        return Math.log(numerator / denominator);
    }

    private static class TermScore {
        String term;
        double score;
        TermScore(String t, double s) { term = t; score = s; }
    }
}
