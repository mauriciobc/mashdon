package org.joinmastodon.android.algorithm;

import org.joinmastodon.android.model.Status;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

public class CoOccurrenceAnalyzer {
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

        for (Status status : corpus) {
            List<String> tokens = textProcessor.extractTokens(status);
            // Use Set to count co-occurrence only once per document (window = document)
            Set<String> uniqueTokens = new HashSet<>(tokens);
            List<String> tokenList = new ArrayList<>(uniqueTokens);

            for (int i = 0; i < tokenList.size(); i++) {
                String term1 = tokenList.get(i);
                termFrequency.put(term1, termFrequency.getOrDefault(term1, 0) + 1);

                for (int j = i + 1; j < tokenList.size(); j++) {
                    String term2 = tokenList.get(j);
                    addCoOccurrence(term1, term2);
                    totalPairs++;
                }
            }
        }
    }

    private void addCoOccurrence(String term1, String term2) {
        // Ensure consistent ordering for the key
        if (term1.compareTo(term2) > 0) {
            String temp = term1;
            term1 = term2;
            term2 = temp;
        }

        coOccurrenceMatrix.putIfAbsent(term1, new HashMap<>());
        Map<String, Integer> innerMap = coOccurrenceMatrix.get(term1);
        innerMap.put(term2, innerMap.getOrDefault(term2, 0) + 1);
        
        // Symmetric storage for easier lookup
        coOccurrenceMatrix.putIfAbsent(term2, new HashMap<>());
        Map<String, Integer> innerMap2 = coOccurrenceMatrix.get(term2);
        innerMap2.put(term1, innerMap2.getOrDefault(term1, 0) + 1);
    }

    public List<String> getRelatedTerms(String term, int maxTerms) {
        if (!coOccurrenceMatrix.containsKey(term)) {
            return Collections.emptyList();
        }

        Map<String, Integer> related = coOccurrenceMatrix.get(term);
        if (related == null) return Collections.emptyList();

        // Calculate PMI or just raw frequency for simplicity in this version
        // Using raw frequency is faster and often good enough for small corpora
        // Filter for min co-occurrence of 2
        return related.entrySet().stream()
                .filter(e -> e.getValue() >= 2)
                .sorted((e1, e2) -> e2.getValue().compareTo(e1.getValue())) // Descending frequency
                .limit(maxTerms)
                .map(Map.Entry::getKey)
                .collect(Collectors.toList());
    }
}

