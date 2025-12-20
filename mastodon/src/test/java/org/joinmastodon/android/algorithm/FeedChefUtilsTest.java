package org.joinmastodon.android.algorithm;

import org.joinmastodon.android.algorithm.TFIDFCalculator.SparseVector;
import org.joinmastodon.android.model.Hashtag;
import org.joinmastodon.android.model.Status;
import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

/**
 * Unit tests for FeedChefUtils.
 * Tests keyword extraction, vector creation, and hashtag matching.
 */
public class FeedChefUtilsTest {

    // ============ extractTopKeywords Tests ============

    @Test
    public void testExtractTopKeywords_BasicExtraction() {
        Map<String, Double> vectorMap = new HashMap<>();
        vectorMap.put("linux", 0.9);
        vectorMap.put("programming", 0.8);
        vectorMap.put("coffee", 0.7);
        vectorMap.put("java", 0.6);
        vectorMap.put("the", 0.1);

        double norm = Math.sqrt(0.9*0.9 + 0.8*0.8 + 0.7*0.7 + 0.6*0.6 + 0.1*0.1);
        SparseVector vector = new SparseVector(vectorMap, norm);

        List<String> keywords = FeedChefUtils.extractTopKeywords(vector, 3);

        assertEquals(3, keywords.size());
        assertEquals("linux", keywords.get(0));
        assertEquals("programming", keywords.get(1));
        assertEquals("coffee", keywords.get(2));
    }

    @Test
    public void testExtractTopKeywords_LimitExceedsVectorSize() {
        Map<String, Double> vectorMap = new HashMap<>();
        vectorMap.put("espresso", 0.9);
        vectorMap.put("beans", 0.5);

        SparseVector vector = new SparseVector(vectorMap, Math.sqrt(0.9*0.9 + 0.5*0.5));

        List<String> keywords = FeedChefUtils.extractTopKeywords(vector, 10);

        assertEquals(2, keywords.size());
    }

    @Test
    public void testExtractTopKeywords_EmptyVector() {
        SparseVector emptyVector = new SparseVector(Collections.emptyMap(), 0.0);
        List<String> keywords = FeedChefUtils.extractTopKeywords(emptyVector, 5);
        assertNotNull(keywords);
        assertTrue(keywords.isEmpty());
    }

    @Test
    public void testExtractTopKeywords_NullVector() {
        List<String> keywords = FeedChefUtils.extractTopKeywords(null, 5);
        assertNotNull(keywords);
        assertTrue(keywords.isEmpty());
    }

    // ============ createReferenceVectorFromKeywords Tests ============

    @Test
    public void testCreateReferenceVectorFromKeywords_BasicCreation() {
        List<String> keywords = Arrays.asList("linux", "coding", "coffee");

        SparseVector vector = FeedChefUtils.createReferenceVectorFromKeywords(keywords);

        assertNotNull(vector);
        assertEquals(3, vector.vector.size());
        assertEquals(1.0, vector.vector.get("linux"), 0.001);
        assertEquals(1.0, vector.vector.get("coding"), 0.001);
        assertEquals(1.0, vector.vector.get("coffee"), 0.001);
        assertEquals(Math.sqrt(3), vector.norm, 0.001);
    }

    @Test
    public void testCreateReferenceVectorFromKeywords_EmptyList() {
        SparseVector vector = FeedChefUtils.createReferenceVectorFromKeywords(Collections.emptyList());
        assertNotNull(vector);
        assertTrue(vector.vector.isEmpty());
        assertEquals(0.0, vector.norm, 0.001);
    }

    @Test
    public void testCreateReferenceVectorFromKeywords_NullList() {
        SparseVector vector = FeedChefUtils.createReferenceVectorFromKeywords(null);
        assertNotNull(vector);
        assertTrue(vector.vector.isEmpty());
    }

    // ============ normalizeHashtag Tests ============

    @Test
    public void testNormalizeHashtag_RemovesHashAndLowercases() {
        assertEquals("java", FeedChefUtils.normalizeHashtag("#Java"));
        assertEquals("java", FeedChefUtils.normalizeHashtag("Java"));
        assertEquals("java", FeedChefUtils.normalizeHashtag("#JAVA"));
        assertEquals("java", FeedChefUtils.normalizeHashtag("  #java  "));
    }

    @Test
    public void testNormalizeHashtag_NullReturnsEmpty() {
        assertEquals("", FeedChefUtils.normalizeHashtag(null));
    }

    // ============ hasMatchingHashtag Tests ============

    @Test
    public void testHasMatchingHashtag_EmptyTargetReturnsFalse() {
        Status status = createStatusWithTags("java", "programming");
        
        // Empty set = deterministic FALSE (not "accept all")
        assertFalse(FeedChefUtils.hasMatchingHashtag(status, Collections.emptySet()));
        assertFalse(FeedChefUtils.hasMatchingHashtag(status, (Set<String>) null));
    }

    @Test
    public void testHasMatchingHashtag_MatchFound() {
        Status status = createStatusWithTags("java", "programming", "coffee");
        Set<String> targets = new HashSet<>(Arrays.asList("java", "python"));
        
        assertTrue(FeedChefUtils.hasMatchingHashtag(status, targets));
    }

    @Test
    public void testHasMatchingHashtag_NoMatchFound() {
        Status status = createStatusWithTags("java", "programming");
        Set<String> targets = new HashSet<>(Arrays.asList("python", "rust"));
        
        assertFalse(FeedChefUtils.hasMatchingHashtag(status, targets));
    }

    @Test
    public void testHasMatchingHashtag_StatusWithNoTags() {
        Status status = new Status();
        status.id = "1";
        status.tags = null;
        
        Set<String> targets = new HashSet<>(Arrays.asList("java"));
        assertFalse(FeedChefUtils.hasMatchingHashtag(status, targets));
    }

    @Test
    public void testHasMatchingHashtag_ChecksReblogContent() {
        // Main status has no tags, but reblogged content does
        Status reblog = createStatusWithTags("java", "programming");
        
        Status status = new Status();
        status.id = "1";
        status.tags = null;
        status.reblog = reblog;
        
        Set<String> targets = new HashSet<>(Arrays.asList("java"));
        assertTrue(FeedChefUtils.hasMatchingHashtag(status, targets));
    }

    @Test
    public void testHasMatchingHashtag_ListOverload() {
        Status status = createStatusWithTags("java", "programming");
        List<String> targets = Arrays.asList("#Java", "PYTHON");
        
        // List overload normalizes internally
        assertTrue(FeedChefUtils.hasMatchingHashtag(status, targets));
    }

    // ============ Round-trip Tests ============

    @Test
    public void testRoundTrip_ExtractThenRecreate() {
        Map<String, Double> originalMap = new HashMap<>();
        originalMap.put("espresso", 0.85);
        originalMap.put("machine", 0.72);
        originalMap.put("coffee", 0.68);
        originalMap.put("brewing", 0.55);
        originalMap.put("grind", 0.42);
        originalMap.put("the", 0.05);

        double norm = 0;
        for (double v : originalMap.values()) norm += v * v;
        SparseVector original = new SparseVector(originalMap, Math.sqrt(norm));

        List<String> keywords = FeedChefUtils.extractTopKeywords(original, 5);

        assertEquals(5, keywords.size());
        assertTrue(keywords.contains("espresso"));
        assertFalse(keywords.contains("the")); // Too low weight

        SparseVector recreated = FeedChefUtils.createReferenceVectorFromKeywords(keywords);
        assertEquals(5, recreated.vector.size());
        assertEquals(1.0, recreated.vector.get("espresso"), 0.001);
    }

    @Test
    public void testCosineSimilarity_WithRecreatedVector() {
        TFIDFCalculator calculator = new TFIDFCalculator();

        List<String> focusKeywords = Arrays.asList("java", "programming", "code");
        SparseVector focusVector = FeedChefUtils.createReferenceVectorFromKeywords(focusKeywords);

        // High match candidate
        Map<String, Double> candidate1Map = new HashMap<>();
        candidate1Map.put("java", 0.8);
        candidate1Map.put("programming", 0.7);
        candidate1Map.put("code", 0.6);
        double norm1 = Math.sqrt(0.8*0.8 + 0.7*0.7 + 0.6*0.6);
        SparseVector candidate1 = new SparseVector(candidate1Map, norm1);

        // No match candidate
        Map<String, Double> candidate2Map = new HashMap<>();
        candidate2Map.put("cooking", 0.8);
        candidate2Map.put("recipe", 0.7);
        double norm2 = Math.sqrt(0.8*0.8 + 0.7*0.7);
        SparseVector candidate2 = new SparseVector(candidate2Map, norm2);

        double sim1 = calculator.calculateCosineSimilarity(focusVector, candidate1);
        double sim2 = calculator.calculateCosineSimilarity(focusVector, candidate2);

        assertTrue("Java post should be more similar", sim1 > sim2);
        assertTrue("Java post should have high similarity", sim1 > 0.5);
        assertEquals("Cooking post should have zero similarity", 0.0, sim2, 0.001);
    }

    // ============ Helpers ============

    private Status createStatusWithTags(String... tagNames) {
        Status status = new Status();
        status.id = "test-" + System.nanoTime();
        status.tags = new java.util.ArrayList<>();
        for (String name : tagNames) {
            Hashtag tag = new Hashtag();
            tag.name = name;
            status.tags.add(tag);
        }
        return status;
    }
}
