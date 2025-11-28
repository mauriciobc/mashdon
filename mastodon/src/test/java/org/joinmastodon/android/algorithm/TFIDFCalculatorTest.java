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
    public void testTFIDF() {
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

        // Add dummy docs to ensure IDF > 0 for terms appearing in 2/3 docs
        // With 3 docs, if term is in 2, IDF = log(3/3) = 0.
        // With 4 docs, if term is in 2, IDF = log(4/3) > 0.
        Status s4 = new Status();
        s4.content = "noise apple";
        corpus.add(s4);

        calculator.buildIDFIndex(corpus);

        // "apple" appears in 2/3 docs. IDF = log(3 / (1+2)) = log(1) = 0.
        // "banana" appears in 2/3 docs. IDF = 0.
        // "orange" appears in 1/3 docs. IDF = log(3 / (1+1)) = log(1.5) > 0.

        // Let's verify vector for s2 ("apple orange")
        TFIDFCalculator.SparseVector vec2 = calculator.calculateTFIDFVector(s2);

        // apple should have 0 score because IDF is 0
        // orange should have positive score

        Double appleScore = vec2.vector.get("apple");
        Double orangeScore = vec2.vector.get("orange");

        // Note: The implementation uses Math.log. log(1) is 0.
        // So common words get 0 weight.

        assertTrue(appleScore == null || appleScore == 0.0);
        assertNotNull(orangeScore);
        assertTrue(orangeScore > 0.0);
    }

    @Test
    public void testCosineSimilarity() {
        TFIDFCalculator calculator = new TFIDFCalculator();

        // Manually construct vectors to test math independently of text processing
        // Since SparseVector constructor is public

        // V1 = {a: 1, b: 0}
        // V2 = {a: 0, b: 1}
        // Sim = 0

        // We need to use the calculator to create them or mock the map
        // But calculateCosineSimilarity takes SparseVector

        // Let's use the text flow to be safe
        List<Status> corpus = new ArrayList<>();
        Status s1 = new Status();
        s1.content = "unique1";
        corpus.add(s1);
        Status s2 = new Status();
        s2.content = "unique2";
        corpus.add(s2);
        Status s3 = new Status();
        s3.content = "unique1 unique2";
        corpus.add(s3);

        // Add dummy docs to ensure IDF > 0
        Status s4 = new Status();
        s4.content = "noise";
        corpus.add(s4);

        calculator.buildIDFIndex(corpus);

        TFIDFCalculator.SparseVector v1 = calculator.calculateTFIDFVector(s1);
        TFIDFCalculator.SparseVector v2 = calculator.calculateTFIDFVector(s2);
        TFIDFCalculator.SparseVector v3 = calculator.calculateTFIDFVector(s3);

        // v1 and v2 share no terms -> sim 0
        assertEquals(0.0, calculator.calculateCosineSimilarity(v1, v2), 0.001);

        // v1 and v3 share "unique1" -> sim > 0
        assertTrue(calculator.calculateCosineSimilarity(v1, v3) > 0.0);

        // v1 and v1 -> sim 1.0
        assertEquals(1.0, calculator.calculateCosineSimilarity(v1, v1), 0.001);
    }
}
