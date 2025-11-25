package org.joinmastodon.android.algorithm;

import org.joinmastodon.android.model.SearchResult;
import org.joinmastodon.android.model.Status;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

public class SemanticSearchEngine {
    private final TFIDFCalculator tfidfCalc;
    private final QueryExpander queryExpander;
    private final TextProcessor textProcessor;

    public SemanticSearchEngine(QueryExpander queryExpander) {
        this.queryExpander = queryExpander;
        this.tfidfCalc = new TFIDFCalculator();
        this.textProcessor = new TextProcessor();
    }

    public List<SearchResultWithScore> search(String query, List<Status> localPosts, int maxResults) {
        if (localPosts == null || localPosts.isEmpty() || query == null || query.isBlank()) {
            return new ArrayList<>();
        }

        // 1. Prepare Corpus & TF-IDF
        tfidfCalc.buildIDFIndex(localPosts);

        // 2. Expand Query
        QueryExpander.ExpandedQuery expandedQuery = queryExpander.expand(query, localPosts);
        List<String> searchTerms = expandedQuery.getAllTerms();
        Set<String> exactTerms = new HashSet<>();
        for (String t : query.toLowerCase().split("\\s+")) {
            exactTerms.add(t.replaceAll("[^a-zA-Z0-9]", ""));
        }

        List<SearchResultWithScore> scoredResults = new ArrayList<>();

        // 3. Score each post
        for (Status post : localPosts) {
            double score = 0.0;
            List<String> matchedTerms = new ArrayList<>();
            
            // Calculate TF-IDF sum for all search terms
            Map<String, Double> vector = tfidfCalc.calculateTFIDFVector(post);
            
            for (String term : searchTerms) {
                if (vector.containsKey(term)) {
                    double tfidf = vector.get(term);
                    
                    // Apply Boosts
                    if (exactTerms.contains(term)) {
                        tfidf *= 2.0; // Exact match boost
                    } else if (expandedQuery.synonyms.contains(term)) {
                        tfidf *= 0.8; // Synonym penalty/lower weight
                    } else if (expandedQuery.relatedTerms.contains(term)) {
                        tfidf *= 0.5; // Related term lower weight
                    }

                    score += tfidf;
                    matchedTerms.add(term);
                }
            }
            
            // Additional metadata boosts
            if (post.spoilerText != null && !post.spoilerText.isEmpty()) {
                 for (String term : exactTerms) {
                     if (post.spoilerText.toLowerCase().contains(term)) {
                         score *= 1.3;
                         break;
                     }
                 }
            }

            if (score > 0) {
                SearchResultWithScore res = new SearchResultWithScore();
                res.result = new SearchResult(post);
                res.relevanceScore = score;
                res.matchedTerms = matchedTerms;
                res.isFromLocalCache = true;
                scoredResults.add(res);
            }
        }

        // 4. Sort by score descending
        Collections.sort(scoredResults, (r1, r2) -> Double.compare(r2.relevanceScore, r1.relevanceScore));

        if (maxResults > 0 && scoredResults.size() > maxResults) {
            return scoredResults.subList(0, maxResults);
        }
        return scoredResults;
    }

    public List<SearchResultWithScore> mergeResults(List<SearchResultWithScore> local, List<SearchResult> api) {
        List<SearchResultWithScore> merged = new ArrayList<>(local);
        
        // Convert API results to scored results (default score if not present in local)
        // Use a Set to avoid duplicates based on ID
        Set<String> existingIds = local.stream()
                .filter(r -> r.result.type == SearchResult.Type.STATUS)
                .map(r -> r.result.status.id)
                .collect(Collectors.toSet());

        for (SearchResult apiRes : api) {
             if (apiRes.type == SearchResult.Type.STATUS) {
                 if (!existingIds.contains(apiRes.status.id)) {
                     SearchResultWithScore res = new SearchResultWithScore();
                     res.result = apiRes;
                     res.relevanceScore = 1.0; // Baseline score for direct API matches
                     res.isFromLocalCache = false;
                     res.matchedTerms = Collections.singletonList("API Match");
                     merged.add(res);
                 }
             } else {
                 // For accounts/hashtags, just add them at the top or mix in? 
                 // For now, append them
                 SearchResultWithScore res = new SearchResultWithScore();
                 res.result = apiRes;
                 res.relevanceScore = 2.0; // Prioritize accounts/hashtags slightly
                 res.isFromLocalCache = false;
                 merged.add(res);
             }
        }
        
        // Re-sort might be needed if we want API results mixed in by score
        // But API results don't have calculated scores here easily without processing text
        // We'll keep simple merge: Local High Score > API > Local Low Score? 
        // Or just append API?
        // Let's sort again to be safe, assuming API results have some relevance
        Collections.sort(merged, (r1, r2) -> Double.compare(r2.relevanceScore, r1.relevanceScore));
        
        return merged;
    }

    public static class SearchResultWithScore {
        public SearchResult result;
        public double relevanceScore;
        public List<String> matchedTerms;
        public boolean isFromLocalCache;
    }
}

