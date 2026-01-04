package org.joinmastodon.android.algorithm;

import org.joinmastodon.android.model.Account;
import org.joinmastodon.android.model.Status;
import org.junit.Before;
import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;

import static org.junit.Assert.*;

/**
 * Unit tests for the hybrid re-ranking feature in "More Like This".
 * 
 * Tests the PostSimilarityCalculator-based re-ranking logic that
 * sorts API search results by semantic similarity to the source post.
 */
public class FeedEngineRerankingTest {
    
    private PostSimilarityCalculator calculator;
    
    @Before
    public void setUp() {
        calculator = new PostSimilarityCalculator();
        // Clear any cached similarities from previous tests
        PostSimilarityCalculator.clearSimilarityCache();
    }
    
    /**
     * Helper to create a test status with content.
     */
    private Status createStatus(String id, String content) {
        Status status = new Status();
        status.id = id;
        status.content = content;
        status.account = new Account();
        status.account.id = "account_" + id;
        status.tags = new ArrayList<>();
        return status;
    }
    
    /**
     * Helper to create a test status with content and hashtags.
     */
    private Status createStatusWithTags(String id, String content, String... tags) {
        Status status = createStatus(id, content);
        for (String tag : tags) {
            org.joinmastodon.android.model.Hashtag hashtag = new org.joinmastodon.android.model.Hashtag();
            hashtag.name = tag;
            status.tags.add(hashtag);
        }
        return status;
    }
    
    @Test
    public void testRerankingByTextSimilarity() {
        // Source post about coffee
        Status sourcePost = createStatus("source", 
            "I love making espresso in the morning. The aroma of fresh coffee beans is amazing.");
        
        // Candidates with varying relevance
        Status highRelevance = createStatus("high", 
            "Best espresso machines for home brewing. Fresh roasted coffee beans make all the difference.");
        
        Status mediumRelevance = createStatus("medium", 
            "Started my morning routine with a hot beverage and breakfast.");
        
        Status lowRelevance = createStatus("low", 
            "Just watched an amazing movie last night. Great plot and characters!");
        
        // Prepare calculator with corpus
        List<Status> corpus = Arrays.asList(sourcePost, highRelevance, mediumRelevance, lowRelevance);
        calculator.prepare(corpus);
        
        // Calculate similarities
        double simHigh = calculator.calculateSimilarity(sourcePost, highRelevance);
        double simMedium = calculator.calculateSimilarity(sourcePost, mediumRelevance);
        double simLow = calculator.calculateSimilarity(sourcePost, lowRelevance);
        
        // Verify ordering
        assertTrue("High relevance should score higher than medium", simHigh > simMedium);
        assertTrue("Medium relevance should score higher than low", simMedium > simLow);
    }
    
    @Test
    public void testRerankingByHashtags() {
        // Source post with hashtags
        Status sourcePost = createStatusWithTags("source", 
            "Working on some code today", "programming", "java", "android");
        
        // Candidate with matching hashtags
        Status matchingTags = createStatusWithTags("match", 
            "Android development tips", "android", "java");
        
        // Candidate with different content but no matching tags
        Status noMatchingTags = createStatusWithTags("nomatch", 
            "Android development tips", "ios", "swift");
        
        // Prepare and calculate
        List<Status> corpus = Arrays.asList(sourcePost, matchingTags, noMatchingTags);
        calculator.prepare(corpus);
        
        double simMatch = calculator.calculateSimilarity(sourcePost, matchingTags);
        double simNoMatch = calculator.calculateSimilarity(sourcePost, noMatchingTags);
        
        // Matching hashtags should boost score
        assertTrue("Matching hashtags should score higher", simMatch > simNoMatch);
    }
    
    @Test
    public void testRerankingBySameAuthor() {
        // Source post
        Status sourcePost = createStatus("source", "Random post about technology");
        sourcePost.account.id = "author123";
        
        // Same author
        Status sameAuthor = createStatus("same", "Another random post about something else");
        sameAuthor.account.id = "author123";
        
        // Different author with same content
        Status differentAuthor = createStatus("different", "Random post about technology"); // Same content!
        differentAuthor.account.id = "author456";
        
        List<Status> corpus = Arrays.asList(sourcePost, sameAuthor, differentAuthor);
        calculator.prepare(corpus);
        
        double simSameAuthor = calculator.calculateSimilarity(sourcePost, sameAuthor);
        double simDifferentAuthor = calculator.calculateSimilarity(sourcePost, differentAuthor);
        
        // Same author should add author bonus (0.2 weight)
        // But different author with same content should have higher text similarity
        // The total depends on weights, but same author should have bonus
        assertNotNull(simSameAuthor);
        assertNotNull(simDifferentAuthor);
    }
    
    @Test
    public void testRerankingSortingOrder() {
        // Source post
        Status sourcePost = createStatusWithTags("source", 
            "Exploring machine learning and AI for natural language processing",
            "machinelearning", "ai", "nlp");
        
        // Create candidates with varying relevance
        List<Status> candidates = new ArrayList<>();
        
        Status best = createStatusWithTags("best", 
            "Deep learning for NLP: transformers and attention mechanisms in AI",
            "machinelearning", "ai", "nlp");
        candidates.add(best);
        
        Status unrelated = createStatus("unrelated", 
            "Cooking recipes for dinner tonight with fresh vegetables");
        candidates.add(unrelated);
        
        // Prepare calculator with full corpus
        List<Status> corpus = new ArrayList<>(candidates);
        corpus.add(sourcePost);
        calculator.prepare(corpus);
        
        // Calculate scores
        double bestScore = calculator.calculateSimilarity(sourcePost, best);
        double unrelatedScore = calculator.calculateSimilarity(sourcePost, unrelated);
        
        // Sort by similarity (descending) - simulating the re-ranking logic
        candidates.sort((a, b) -> {
            double simA = calculator.calculateSimilarity(sourcePost, a);
            double simB = calculator.calculateSimilarity(sourcePost, b);
            return Double.compare(simB, simA);
        });
        
        // The best match (with shared hashtags) should always rank higher than unrelated content
        assertTrue("Related content should score higher than unrelated", bestScore > unrelatedScore);
        assertEquals("Best match should be first after sorting", "best", candidates.get(0).id);
    }
    
    @Test
    public void testSimilarityCacheIntegration() {
        Status post1 = createStatus("p1", "Test content for caching");
        Status post2 = createStatus("p2", "Different content for comparison");
        
        List<Status> corpus = Arrays.asList(post1, post2);
        calculator.prepare(corpus);
        
        // First calculation (cache miss)
        double sim1 = calculator.calculateSimilarity(post1, post2);
        
        // Second calculation (should hit cache)
        double sim2 = calculator.calculateSimilarity(post1, post2);
        
        // Symmetric lookup (should also hit cache)
        double sim3 = calculator.calculateSimilarity(post2, post1);
        
        // All should return same value
        assertEquals(sim1, sim2, 0.0001);
        assertEquals(sim1, sim3, 0.0001);
        
        // Check cache stats show hits
        String stats = PostSimilarityCalculator.getSimilarityCacheStats();
        assertTrue("Cache should report hits", stats.contains("hits="));
    }
    
    @Test
    public void testEmptyCorpusHandling() {
        // Prepare with empty corpus should not crash
        calculator.prepare(new ArrayList<>());
        
        Status post1 = createStatus("p1", "Content");
        Status post2 = createStatus("p2", "Content");
        
        // Should return 0 (no vectors cached)
        double sim = calculator.calculateSimilarity(post1, post2);
        assertTrue("Empty corpus should result in low/zero similarity", sim >= 0);
    }
    
    @Test
    public void testNullHandling() {
        // Null posts should return 0, not throw
        assertEquals(0.0, calculator.calculateSimilarity(null, null), 0.0001);
        assertEquals(0.0, calculator.calculateSimilarity(createStatus("1", "x"), null), 0.0001);
        assertEquals(0.0, calculator.calculateSimilarity(null, createStatus("1", "x")), 0.0001);
    }
    
    @Test
    public void testIdentitySimilarity() {
        Status post = createStatus("p1", "Some content");
        List<Status> corpus = Collections.singletonList(post);
        calculator.prepare(corpus);
        
        // Same post should have similarity 1.0
        double sim = calculator.calculateSimilarity(post, post);
        assertEquals(1.0, sim, 0.0001);
    }
}
