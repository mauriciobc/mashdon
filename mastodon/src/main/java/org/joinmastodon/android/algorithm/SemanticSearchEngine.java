package org.joinmastodon.android.algorithm;

import android.util.Log;

import org.joinmastodon.android.api.ObjectValidationException;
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

        // 1. Normalize query using TextProcessor
        String normalizedQuery = textProcessor.normalizeText(query);
        if (normalizedQuery.isBlank()) {
            return new ArrayList<>();
        }

        // 2. Prepare Corpus & TF-IDF
        tfidfCalc.buildIDFIndex(localPosts);

        // 3. Expand Query
        QueryExpander.ExpandedQuery expandedQuery = queryExpander.expand(query, localPosts);
        List<String> searchTerms = expandedQuery.getAllTerms();
        
        // Extract exact terms from normalized query for boost matching
        Set<String> exactTerms = new HashSet<>();
        String[] queryTokens = normalizedQuery.split("\\s+");
        for (String token : queryTokens) {
            if (token.length() > 2) { // Only meaningful tokens (same as TextProcessor logic)
                exactTerms.add(token);
            }
        }

        List<SearchResultWithScore> scoredResults = new ArrayList<>();

        // 4. Score each post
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
            // Check spoiler text for exact term matches (normalized)
            if (post.spoilerText != null && !post.spoilerText.isEmpty()) {
                String normalizedSpoiler = textProcessor.normalizeText(post.spoilerText);
                for (String term : exactTerms) {
                    if (normalizedSpoiler.contains(term)) {
                        score *= 1.3; // Boost for matches in spoiler text
                        break;
                    }
                }
            }
            
            // Boost for exact query matches in post content (beyond TF-IDF)
            // This helps prioritize posts that contain the exact query terms
            Status contentPost = post.reblog != null ? post.reblog : post;
            String postText = contentPost.getStrippedText();
            if (postText != null && !postText.isEmpty()) {
                String normalizedPostText = textProcessor.normalizeText(postText);
                int exactMatches = 0;
                for (String term : exactTerms) {
                    if (normalizedPostText.contains(term)) {
                        exactMatches++;
                    }
                }
                // Boost proportional to number of exact term matches
                if (exactMatches > 0) {
                    score *= (1.0 + (exactMatches * 0.1)); // 10% boost per exact term match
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

        // 5. Sort by score descending
        Collections.sort(scoredResults, (r1, r2) -> Double.compare(r2.relevanceScore, r1.relevanceScore));

        if (maxResults > 0 && scoredResults.size() > maxResults) {
            return new ArrayList<>(scoredResults.subList(0, maxResults));
        }
        return scoredResults;
    }

    public List<SearchResultWithScore> mergeResults(List<SearchResultWithScore> local, List<SearchResult> api) {
        if (local.isEmpty() && api.isEmpty()) {
            return new ArrayList<>();
        }
        
        // Normalize local scores to [0.5, 5.0] range to allow API results (1.0-3.5) to integrate naturally
        // This ensures both result types compete on the same scale
        if (!local.isEmpty()) {
            double maxLocalScore = local.stream()
                    .mapToDouble(r -> r.relevanceScore)
                    .max()
                    .orElse(1.0);
            double minLocalScore = local.stream()
                    .mapToDouble(r -> r.relevanceScore)
                    .min()
                    .orElse(0.0);
            
            double scoreRange = maxLocalScore - minLocalScore;
            if (scoreRange > 0) {
                // Normalize to [0.5, 5.0] range
                for (SearchResultWithScore localRes : local) {
                    double normalized = 0.5 + ((localRes.relevanceScore - minLocalScore) / scoreRange) * 4.5;
                    localRes.relevanceScore = normalized;
                }
            } else {
                // All scores are the same, set to middle of range
                for (SearchResultWithScore localRes : local) {
                    localRes.relevanceScore = 2.75;
                }
            }
        }
        
        List<SearchResultWithScore> merged = new ArrayList<>(local);
        
        // Use a Set to avoid duplicates based on ID for all result types
        // SearchResult.getID() returns unique IDs: "acc_"+account.id, "tag_"+hashtag.name.hashCode(), or "post_"+status.id
        Set<String> existingIds = local.stream()
                .filter(r -> r != null && r.result != null && r.result.getID() != null)
                .map(r -> r.result.getID())
                .collect(Collectors.toSet());

        for (SearchResult apiRes : api) {
            // Ensure ID is generated (should already be done via constructor/postprocess)
            if (apiRes.getID() == null) {
                // Fallback: generate ID if not already set
                try {
                    apiRes.postprocess();
                } catch (ObjectValidationException e) {
                    Log.e("SemanticSearchEngine", "Error post-processing API result", e);
                    continue;
                }
            }
            
            // Check for duplicates across all result types (STATUS, ACCOUNT, HASHTAG)
            if (!existingIds.contains(apiRes.getID())) {
                SearchResultWithScore res = new SearchResultWithScore();
                res.result = apiRes;
                
                // Assign scores adjusted to compete with normalized local results
                // Scores are calibrated to the [0.5, 5.0] normalized range
                if (apiRes.type == SearchResult.Type.STATUS) {
                    res.relevanceScore = 2.5; // Medium-high in normalized scale
                    res.matchedTerms = Collections.singletonList("API Match");
                } else if (apiRes.type == SearchResult.Type.ACCOUNT) {
                    res.relevanceScore = 3.5; // High - accounts are important for discovery
                    res.matchedTerms = Collections.emptyList();
                } else { // HASHTAG
                    res.relevanceScore = 3.0; // Medium-high - hashtags help discovery
                    res.matchedTerms = Collections.emptyList();
                }
                
                res.isFromLocalCache = false;
                merged.add(res);
            }
        }
        
        // Re-sort with compatible scores - all results now on the same scale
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

