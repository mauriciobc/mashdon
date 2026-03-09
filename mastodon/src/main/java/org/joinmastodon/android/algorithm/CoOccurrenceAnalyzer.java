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

        List<String> tokenBuffer = new ArrayList<>();

        for (Status status : corpus) {
            List<String> tokens = textProcessor.extractTokens(status);
            if (tokens.isEmpty()) continue;

            Set<String> uniqueTokens = new HashSet<>(tokens);
            tokenBuffer.clear();
            tokenBuffer.addAll(uniqueTokens);

            int size = tokenBuffer.size();
            for (int i = 0; i < size; i++) {
                String term1 = tokenBuffer.get(i);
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

        List<TermScore> scores = new ArrayList<>();
        int countTerm = termFrequency.get(term);

        Map<String, Integer> forward = coOccurrenceMatrix.get(term);
        if (forward != null) {
            for (Map.Entry<String, Integer> entry : forward.entrySet()) {
                scores.add(new TermScore(entry.getKey(), calculatePMI(countTerm, termFrequency.get(entry.getKey()), entry.getValue())));
            }
        }

        for (Map.Entry<String, Map<String, Integer>> entry : coOccurrenceMatrix.entrySet()) {
            String otherTerm = entry.getKey();
            Map<String, Integer> subMap = entry.getValue();
            if (subMap.containsKey(term)) {
                scores.add(new TermScore(otherTerm, calculatePMI(countTerm, termFrequency.get(otherTerm), subMap.get(term))));
            }
        }

        Collections.sort(scores, (a, b) -> Double.compare(b.score, a.score));

        List<String> result = new ArrayList<>();
        for (int i = 0; i < Math.min(scores.size(), maxTerms); i++) {
            result.add(scores.get(i).term);
        }
        return result;
    }

    private double calculatePMI(int countX, int countY, int countXY) {
        if (countXY < 2) return 0.0;
        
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
