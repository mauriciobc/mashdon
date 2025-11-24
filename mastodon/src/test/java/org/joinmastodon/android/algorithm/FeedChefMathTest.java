package org.joinmastodon.android.algorithm;

import org.junit.Test;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.ArrayList;
import static org.junit.Assert.*;

public class FeedChefMathTest {
    @Test
    public void testPercentile() {
        List<Double> scores = new ArrayList<>(Arrays.asList(1.0, 2.0, 3.0, 4.0, 5.0, 6.0, 7.0, 8.0, 9.0, 10.0));
        
        // P50 (Median)
        // ceil(50/100 * 10) - 1 = 5 - 1 = 4. Index 4 is 5.0.
        assertEquals(5.0, calculatePercentile(scores, 50), 0.001);
        
        // P90
        // ceil(90/100 * 10) - 1 = 9 - 1 = 8. Index 8 is 9.0.
        assertEquals(9.0, calculatePercentile(scores, 90), 0.001);
        
        // P100 should return the maximum value from the list
        assertEquals(10.0, calculatePercentile(scores, 100), 0.001);
    }

    private double calculatePercentile(List<Double> scores, int percentile) {
        if (scores.isEmpty()) return 0;
        if (percentile <= 0) return 0;
        if (percentile >= 100) return Collections.max(scores);
        
        List<Double> sortedScores = new ArrayList<>(scores);
        Collections.sort(sortedScores);
        int index = (int) Math.ceil(percentile / 100.0 * sortedScores.size()) - 1;
        return sortedScores.get(Math.max(0, index));
    }
}

