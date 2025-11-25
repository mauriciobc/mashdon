package org.joinmastodon.android.algorithm;

import org.joinmastodon.android.model.Status;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.HashSet;

public class TFIDFCalculator {
    private final TextProcessor textProcessor;
    private final Map<String, Double> idfMap = new HashMap<>();

    public TFIDFCalculator() {
        this.textProcessor = new TextProcessor();
    }

    public void buildIDFIndex(List<Status> corpus) {
        idfMap.clear();
        if (corpus == null || corpus.isEmpty()) return;

        Map<String, Integer> docFreq = new HashMap<>();
        int totalDocs = corpus.size();

        for (Status status : corpus) {
            List<String> tokens = textProcessor.extractTokens(status);
            // Count each term only once per document for DF
            HashSet<String> uniqueTokens = new HashSet<>(tokens);
            for (String token : uniqueTokens) {
                docFreq.put(token, docFreq.getOrDefault(token, 0) + 1);
            }
        }

        for (Map.Entry<String, Integer> entry : docFreq.entrySet()) {
            double idf = Math.log((double) totalDocs / (1 + entry.getValue()));
            idfMap.put(entry.getKey(), idf);
        }
    }

    public Map<String, Double> calculateTFIDFVector(Status status) {
        List<String> tokens = textProcessor.extractTokens(status);
        Map<String, Double> vector = new HashMap<>();
        
        if (tokens.isEmpty()) return vector;

        // Calculate TF
        Map<String, Integer> termCounts = new HashMap<>();
        for (String token : tokens) {
            termCounts.put(token, termCounts.getOrDefault(token, 0) + 1);
        }

        double maxFreq = 0;
        for (int count : termCounts.values()) {
            if (count > maxFreq) maxFreq = count;
        }

        // Calculate TF-IDF
        for (Map.Entry<String, Integer> entry : termCounts.entrySet()) {
            String term = entry.getKey();
            // Augmented frequency to prevent bias towards longer documents
            double tf = 0.5 + 0.5 * (entry.getValue() / maxFreq); 
            double idf = idfMap.getOrDefault(term, 0.0);
            vector.put(term, tf * idf);
        }

        return vector;
    }

    public double calculateCosineSimilarity(Map<String, Double> vec1, Map<String, Double> vec2) {
        if (vec1.isEmpty() || vec2.isEmpty()) return 0.0;

        double dotProduct = 0.0;
        double normA = 0.0;
        double normB = 0.0;

        for (String key : vec1.keySet()) {
            double val1 = vec1.get(key);
            normA += val1 * val1;
            if (vec2.containsKey(key)) {
                dotProduct += val1 * vec2.get(key);
            }
        }

        for (double val : vec2.values()) {
            normB += val * val;
        }

        if (normA == 0 || normB == 0) return 0.0;

        return dotProduct / (Math.sqrt(normA) * Math.sqrt(normB));
    }
}

