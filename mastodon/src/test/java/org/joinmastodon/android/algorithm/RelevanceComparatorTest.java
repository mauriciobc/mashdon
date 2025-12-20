package org.joinmastodon.android.algorithm;

import org.joinmastodon.android.model.Status;
import org.junit.Before;
import org.junit.Test;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class RelevanceComparatorTest {

    private TFIDFCalculator calculator;
    private List<Status> corpus;
    private Map<String, TFIDFCalculator.SparseVector> vectorMap;

    @Before
    public void setUp() {
        calculator = new TFIDFCalculator();
        corpus = new ArrayList<>();
        vectorMap = new HashMap<>();

        // Create test corpus
        // Reference post about "space exploration"
        Status reference = createStatus("ref1", "space exploration rockets stars");
        corpus.add(reference);

        // Similar post (high similarity expected)
        Status similar = createStatus("sim1", "space rockets launch stars");
        corpus.add(similar);

        // Somewhat similar post
        Status moderate = createStatus("mod1", "space telescope stars");
        corpus.add(moderate);

        // Unrelated post (low similarity expected)
        Status unrelated = createStatus("unrel1", "cooking recipe pasta sauce");
        corpus.add(unrelated);

        // Another unrelated post
        Status unrelated2 = createStatus("unrel2", "music concert band guitar");
        corpus.add(unrelated2);

        // Build IDF index
        calculator.buildIDFIndex(corpus);

        // Pre-calculate all vectors
        for (Status s : corpus) {
            vectorMap.put(s.id, calculator.calculateTFIDFVector(s));
        }
    }

    private Status createStatus(String id, String content) {
        Status s = new Status();
        s.id = id;
        s.content = content;
        return s;
    }

    @Test
    public void testSortsBySimilarity() {
        // Get reference vector
        TFIDFCalculator.SparseVector referenceVector = vectorMap.get("ref1");

        // Create comparator
        RelevanceComparator comparator = new RelevanceComparator(
                referenceVector, vectorMap, calculator);

        // Create list to sort (exclude reference)
        List<Status> toSort = new ArrayList<>();
        for (Status s : corpus) {
            if (!s.id.equals("ref1")) {
                toSort.add(s);
            }
        }

        // Sort
        Collections.sort(toSort, comparator);

        // Verify order: most similar first
        // "sim1" should be first (shares space, rockets, stars)
        // "mod1" should be second (shares space, stars)
        // "unrel1" and "unrel2" should be last (no shared terms)
        
        assertEquals("Most similar post should be first", "sim1", toSort.get(0).id);
        assertEquals("Moderately similar post should be second", "mod1", toSort.get(1).id);
        
        // Last two should be the unrelated ones (order between them doesn't matter much)
        assertTrue("Unrelated posts should be at the end",
                toSort.get(2).id.equals("unrel1") || toSort.get(2).id.equals("unrel2"));
    }

    @Test
    public void testGetScore() {
        TFIDFCalculator.SparseVector referenceVector = vectorMap.get("ref1");
        RelevanceComparator comparator = new RelevanceComparator(
                referenceVector, vectorMap, calculator);

        // Self-similarity should be 1.0
        assertEquals(1.0, comparator.getScore("ref1"), 0.001);

        // Similar post should have high score
        double simScore = comparator.getScore("sim1");
        assertTrue("Similar post should have high score", simScore > 0.5);

        // Unrelated post should have low score
        double unrelScore = comparator.getScore("unrel1");
        assertTrue("Unrelated post should have lower score than similar post",
                unrelScore < simScore);
    }

    @Test
    public void testCachedScoreCount() {
        TFIDFCalculator.SparseVector referenceVector = vectorMap.get("ref1");
        RelevanceComparator comparator = new RelevanceComparator(
                referenceVector, vectorMap, calculator);

        assertEquals("Should cache scores for all posts", 
                vectorMap.size(), comparator.getCachedScoreCount());
    }

    @Test
    public void testUnknownStatusIdReturnsZero() {
        TFIDFCalculator.SparseVector referenceVector = vectorMap.get("ref1");
        RelevanceComparator comparator = new RelevanceComparator(
                referenceVector, vectorMap, calculator);

        assertEquals("Unknown status ID should return 0.0", 
                0.0, comparator.getScore("nonexistent"), 0.001);
    }

    @Test
    public void testEmptyVectorMapHandled() {
        TFIDFCalculator.SparseVector referenceVector = vectorMap.get("ref1");
        Map<String, TFIDFCalculator.SparseVector> emptyMap = new HashMap<>();
        
        RelevanceComparator comparator = new RelevanceComparator(
                referenceVector, emptyMap, calculator);

        assertEquals("Empty map should result in 0 cached scores", 
                0, comparator.getCachedScoreCount());
    }
}
