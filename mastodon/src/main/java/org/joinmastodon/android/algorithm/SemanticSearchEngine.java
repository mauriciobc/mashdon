package org.joinmastodon.android.algorithm;

import org.joinmastodon.android.model.SearchResult;
import org.joinmastodon.android.model.Status;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

public class SemanticSearchEngine {
    private static final Pattern SPLIT_PATTERN = Pattern.compile("\\s+");
    
    private final TFIDFCalculator tfidfCalc;
    private final QueryExpander queryExpander;
    private final TextProcessor textProcessor;

    // --- THE INDEX ---
    // Maps Post ID -> Pre-calculated Vector
    // Updated to use SparseVector to match TFIDFCalculator changes
    private final Map<String, TFIDFCalculator.SparseVector> vectorCache = new HashMap<>();
    
    private boolean isIndexed = false;

    public SemanticSearchEngine(QueryExpander queryExpander) {
        this.queryExpander = queryExpander;
        this.tfidfCalc = new TFIDFCalculator();
        this.textProcessor = new TextProcessor();
    }

    /**
     * Call this when the feed loads or updates. 
     * Moves the heavy O(N) lifting out of the search hot-path.
     */
    public synchronized void index(List<Status> corpus) {
        vectorCache.clear();
        if (corpus == null || corpus.isEmpty()) return;

        // 1. Build Global IDF
        tfidfCalc.buildIDFIndex(corpus);

        // 2. Build Vectors
        for (Status post : corpus) {
            if (post.id == null) continue;
            // Calculate once, store forever
            vectorCache.put(post.id, tfidfCalc.calculateTFIDFVector(post));
        }
        isIndexed = true;
    }

    public List<SearchResultWithScore> search(String query, List<Status> localPosts, int maxResults) {
        if (!isIndexed) {
            // Fallback or lazy index
            index(localPosts);
        }

        if (localPosts == null || localPosts.isEmpty() || query == null || query.isBlank()) {
            return new ArrayList<>();
        }

        String normalizedQuery = textProcessor.normalizeText(query);
        if (normalizedQuery.isBlank()) return new ArrayList<>();

        // 1. Expand Query
        QueryExpander.ExpandedQuery expandedQuery = queryExpander.expand(query, localPosts);
        List<String> searchTerms = expandedQuery.getAllTerms();
        
        Set<String> exactTerms = new HashSet<>();
        for (String token : SPLIT_PATTERN.split(normalizedQuery)) {
            if (token.length() > 2) exactTerms.add(token);
        }

        List<SearchResultWithScore> scoredResults = new ArrayList<>();

        // 2. Score using Cache
        for (Status post : localPosts) {
            if (post.id == null) continue;
            
            // Fast Lookup
            TFIDFCalculator.SparseVector sparseVector = vectorCache.get(post.id);
            if (sparseVector == null) continue; // Should not happen if indexed

            Map<String, Double> vector = sparseVector.vector;

            double score = 0.0;
            List<String> matchedTerms = new ArrayList<>();

            for (String term : searchTerms) {
                Double tfidf = vector.get(term);
                if (tfidf != null) {
                    // Apply Boosts
                    if (exactTerms.contains(term)) {
                        tfidf *= 2.0; 
                    } else if (expandedQuery.synonyms.contains(term)) {
                        tfidf *= 0.8;
                    } else if (expandedQuery.relatedTerms.contains(term)) {
                        tfidf *= 0.5;
                    }
                    score += tfidf;
                    matchedTerms.add(term);
                }
            }

            // Quick metadata boosts (No object creation)
            if (score > 0) {
                // Spoiler boost
                if (post.spoilerText != null) {
                    String normSpoiler = textProcessor.normalizeText(post.spoilerText);
                    for (String term : exactTerms) {
                        if (normSpoiler.contains(term)) {
                            score *= 1.3;
                            break;
                        }
                    }
                }
                
                // Result Object Construction
                SearchResultWithScore res = new SearchResultWithScore();
                res.result = new SearchResult(post);
                res.relevanceScore = score;
                res.matchedTerms = matchedTerms;
                res.isFromLocalCache = true;
                scoredResults.add(res);
            }
        }

        // 3. Sort
        Collections.sort(scoredResults, (r1, r2) -> Double.compare(r2.relevanceScore, r1.relevanceScore));

        if (maxResults > 0 && scoredResults.size() > maxResults) {
            return new ArrayList<>(scoredResults.subList(0, maxResults));
        }
        return scoredResults;
    }

    public List<SearchResultWithScore> mergeResults(List<SearchResultWithScore> local, List<SearchResult> api) {
        // Create a new list to avoid modifying 'local' in place
        List<SearchResultWithScore> merged = new ArrayList<>();
        
        // 1. Handle Local Results (Normalize without mutation)
        double maxLocal = 1.0; 
        double minLocal = 0.0;
        
        if (!local.isEmpty()) {
            maxLocal = local.get(0).relevanceScore; // List is already sorted desc
            minLocal = local.get(local.size() - 1).relevanceScore;
            
            for (SearchResultWithScore item : local) {
                // CLONE the object before modifying score to keep function pure
                SearchResultWithScore clone = new SearchResultWithScore();
                clone.result = item.result;
                clone.matchedTerms = item.matchedTerms;
                clone.isFromLocalCache = true;
                
                // Normalize to [1.0, 5.0]
                if (maxLocal > minLocal) {
                    clone.relevanceScore = 1.0 + ((item.relevanceScore - minLocal) / (maxLocal - minLocal)) * 4.0;
                } else {
                    clone.relevanceScore = 3.0;
                }
                merged.add(clone);
            }
        }

        // 2. Handle API Results
        Set<String> existingIds = new HashSet<>();
        for (SearchResultWithScore r : merged) {
            if (r.result.getID() != null) existingIds.add(r.result.getID());
        }

        for (SearchResult apiRes : api) {
            if (apiRes.getID() == null) {
                try { apiRes.postprocess(); } catch (Exception e) { continue; }
            }

            if (!existingIds.contains(apiRes.getID())) {
                SearchResultWithScore res = new SearchResultWithScore();
                res.result = apiRes;
                res.isFromLocalCache = false;

                // Rationalized Scores
                switch (apiRes.type) {
                    case ACCOUNT:
                        // Accounts match exactly usually, high relevance
                        res.relevanceScore = 4.5; 
                        res.matchedTerms = Collections.singletonList("Account");
                        break;
                    case HASHTAG:
                        // Exact hashtag match
                        res.relevanceScore = 4.0;
                        res.matchedTerms = Collections.singletonList("Hashtag");
                        break;
                    case STATUS:
                    default:
                        // API statuses are usually text search matches, give them standard weight
                        res.relevanceScore = 3.0;
                        res.matchedTerms = Collections.singletonList("Remote");
                        break;
                }
                merged.add(res);
            }
        }

        // Final Sort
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
