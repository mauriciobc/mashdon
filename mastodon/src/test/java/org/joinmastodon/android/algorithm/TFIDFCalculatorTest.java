package org.joinmastodon.android.algorithm;

import org.joinmastodon.android.model.Status;
import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

public class TFIDFCalculatorTest {

    @Test
    public void testTFIDF_SmoothedIDF() {
        TFIDFCalculator calculator = new TFIDFCalculator();
        List<Status> corpus = new ArrayList<>();

        // Doc 1: "apple banana"
        Status s1 = new Status();
        s1.content = "apple banana";
        corpus.add(s1);

        // Doc 2: "apple orange"
        Status s2 = new Status();
        s2.content = "apple orange";
        corpus.add(s2);

        // Doc 3: "banana"
        Status s3 = new Status();
        s3.content = "banana";
        corpus.add(s3);

        // Doc 4: "apple" appears in 3/4 docs now
        Status s4 = new Status();
        s4.content = "noise apple";
        corpus.add(s4);

        calculator.buildIDFIndex(corpus);

        // With SMOOTHED IDF: log(N / (1 + df)) + 1.0
        // "apple" appears in 3/4 docs: log(4/4) + 1.0 = 0 + 1.0 = 1.0
        // "banana" appears in 2/4 docs: log(4/3) + 1.0 ≈ 0.29 + 1.0 = 1.29
        // "orange" appears in 1/4 docs: log(4/2) + 1.0 ≈ 0.69 + 1.0 = 1.69

        TFIDFCalculator.SparseVector vec2 = calculator.calculateTFIDFVector(s2);

        Double appleScore = vec2.vector.get("apple");
        Double orangeScore = vec2.vector.get("orange");

        // With smoothed IDF, even common words get a positive score (base 1.0)
        assertNotNull("Apple should have a score with smoothed IDF", appleScore);
        assertTrue("Apple score should be positive", appleScore > 0.0);
        
        assertNotNull("Orange should have a score", orangeScore);
        assertTrue("Orange score should be positive", orangeScore > 0.0);
        
        // Orange is rarer, so it should have a higher score
        assertTrue("Orange (rarer) should have higher score than apple (common)", 
                   orangeScore > appleScore);
    }



    @Test
    public void testCosineSimilarity_RealWords() {
        TFIDFCalculator calculator = new TFIDFCalculator();

        List<Status> corpus = new ArrayList<>();
        Status s1 = new Status();
        s1.content = "apple banana";
        corpus.add(s1);
        Status s2 = new Status();
        s2.content = "cherry date";
        corpus.add(s2);
        Status s3 = new Status();
        s3.content = "apple cherry";
        corpus.add(s3);

        // Add dummy doc
        Status s4 = new Status();
        s4.content = "noise";
        corpus.add(s4);

        calculator.buildIDFIndex(corpus);

        TFIDFCalculator.SparseVector v1 = calculator.calculateTFIDFVector(s1);
        TFIDFCalculator.SparseVector v2 = calculator.calculateTFIDFVector(s2);
        TFIDFCalculator.SparseVector v3 = calculator.calculateTFIDFVector(s3);

        // v1 and v2 share no terms -> sim 0
        assertEquals(0.0, calculator.calculateCosineSimilarity(v1, v2), 0.001);

        // v1 and v3 share "apple" -> sim > 0
        assertTrue(calculator.calculateCosineSimilarity(v1, v3) > 0.0);

        // v1 and v1 -> sim 1.0
        assertEquals(1.0, calculator.calculateCosineSimilarity(v1, v1), 0.001);
    }
    
    @Test
    public void testSmoothedIDF_NoNegativeValues() {
        // This test verifies the fix: terms appearing in ALL documents
        // should NOT have negative IDF values.
        TFIDFCalculator calculator = new TFIDFCalculator();
        List<Status> corpus = new ArrayList<>();

        // "cats" appears in EVERY document (viral scenario)
        Status s1 = new Status();
        s1.content = "cats are cute";
        corpus.add(s1);
        
        Status s2 = new Status();
        s2.content = "cats are fluffy";
        corpus.add(s2);
        
        Status s3 = new Status();
        s3.content = "cats are adorable";
        corpus.add(s3);

        calculator.buildIDFIndex(corpus);

        // Calculate vector for a cat post
        TFIDFCalculator.SparseVector vec = calculator.calculateTFIDFVector(s1);

        // "cats" should have a POSITIVE score, not negative or zero
        Double catsScore = vec.vector.get("cats");
        assertNotNull("Cats should have a score even when appearing in all docs", catsScore);
        assertTrue("Cats score should be positive (smoothed IDF)", catsScore > 0.0);

        // The similarity between cat posts should still be positive
        TFIDFCalculator.SparseVector vec2 = calculator.calculateTFIDFVector(s2);
        double similarity = calculator.calculateCosineSimilarity(vec, vec2);
        assertTrue("Cat posts should have positive similarity", similarity > 0.0);
    }
}
