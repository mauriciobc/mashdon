package org.joinmastodon.android.algorithm;

import org.joinmastodon.android.model.Status;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

public class TFIDFCalculator {
    private final TextProcessor textProcessor;
    // Map Term -> IDF Score
    private final Map<String, Double> idfMap = new HashMap<>();

    public TFIDFCalculator() {
        this.textProcessor = new TextProcessor();
    }

    public void buildIDFIndex(List<Status> corpus) {
        idfMap.clear();
        if (corpus == null || corpus.isEmpty()) return;

        Map<String, Integer> docFreq = new HashMap<>();
        int totalDocs = corpus.size();

        // Reusable set to avoid allocation inside loop if possible, 
        // but clearing a large set is O(N), so allocation might actually be cheaper for small docs.
        // Let's stick to allocation but size it correctly.
        
        for (Status status : corpus) {
            List<String> tokens = textProcessor.extractTokens(status);
            if (tokens.isEmpty()) continue;

            // Optimization: Use a Set to count DF only once per doc
            Set<String> uniqueTokens = new HashSet<>(tokens.size());
            
            for (String token : tokens) {
                if (uniqueTokens.add(token)) {
                    // Only increment if we haven't seen this token in this doc yet
                    // Using merge() is slightly cleaner in Java 8+
                    docFreq.merge(token, 1, Integer::sum);
                }
            }
        }

        for (Map.Entry<String, Integer> entry : docFreq.entrySet()) {
            // Standard IDF: log(N / (1 + df))
            // The +1 prevents division by zero if we search for terms not in corpus (though this loop only has terms in corpus)
            double idf = Math.log((double) totalDocs / (1 + entry.getValue()));
            idfMap.put(entry.getKey(), idf);
        }
    }

    /**
     * Calculates the TF-IDF vector AND its Euclidean Norm (magnitude).
     * Returns a wrapper object so we don't recalculate norm later.
     */
    public SparseVector calculateTFIDFVector(Status status) {
        List<String> tokens = textProcessor.extractTokens(status);
        Map<String, Double> vectorMap = new HashMap<>();
        
        if (tokens.isEmpty()) return new SparseVector(vectorMap, 0.0);

        // 1. Calculate TF
        Map<String, Integer> termCounts = new HashMap<>();
        int maxFreq = 0;
        
        for (String token : tokens) {
            int count = termCounts.getOrDefault(token, 0) + 1;
            termCounts.put(token, count);
            if (count > maxFreq) maxFreq = count;
        }

        // 2. Calculate TF-IDF & Norm squared
        double normSq = 0.0;
        
        for (Map.Entry<String, Integer> entry : termCounts.entrySet()) {
            String term = entry.getKey();
            double tf = 0.5 + 0.5 * ((double) entry.getValue() / maxFreq);
            double idf = idfMap.getOrDefault(term, 0.0);
            
            double score = tf * idf;
            if (score > 0) {
                vectorMap.put(term, score);
                normSq += score * score;
            }
        }

        return new SparseVector(vectorMap, Math.sqrt(normSq));
    }

    // Overload for compatibility if you really need just the map (Warning: Lossy)
    public Map<String, Double> calculateTFIDFVectorMap(Status status) {
        return calculateTFIDFVector(status).vector;
    }

    public double calculateCosineSimilarity(SparseVector v1, SparseVector v2) {
        if (v1.norm == 0 || v2.norm == 0) return 0.0;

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
    
    // Legacy support for your Map<String, Double> calls, but inefficient
    public double calculateCosineSimilarity(Map<String, Double> vec1, Map<String, Double> vec2) {
        // We have to calculate norms on the fly here, which is what we wanted to avoid.
        // If you hit this method, you are doing it wrong. Refactor callers to use SparseVector.
        double norm1 = calculateNorm(vec1);
        double norm2 = calculateNorm(vec2);
        
        if (norm1 == 0 || norm2 == 0) return 0.0;
        
        Map<String, Double> small = (vec1.size() < vec2.size()) ? vec1 : vec2;
        Map<String, Double> large = (vec1.size() < vec2.size()) ? vec2 : vec1;
        
        double dot = 0.0;
        for (Map.Entry<String, Double> e : small.entrySet()) {
            Double v2 = large.get(e.getKey());
            if (v2 != null) dot += e.getValue() * v2;
        }
        
        return dot / (norm1 * norm2);
    }

    private double calculateNorm(Map<String, Double> vec) {
        double sum = 0;
        for (double v : vec.values()) sum += v * v;
        return Math.sqrt(sum);
    }

    /**
     * Value object to hold the vector and its pre-calculated norm.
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
