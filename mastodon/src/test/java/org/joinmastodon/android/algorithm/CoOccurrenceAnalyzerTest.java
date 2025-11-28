package org.joinmastodon.android.algorithm;

import org.joinmastodon.android.model.Status;
import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class CoOccurrenceAnalyzerTest {

    @Test
    public void testRelatedTerms() {
        CoOccurrenceAnalyzer analyzer = new CoOccurrenceAnalyzer();
        List<Status> corpus = new ArrayList<>();

        // "coffee" and "morning" appear together often
        // "coffee" and "night" appear together rarely

        for (int i = 0; i < 10; i++) {
            Status s = new Status();
            s.content = "coffee morning";
            corpus.add(s);
        }

        Status s2 = new Status();
        s2.content = "coffee night";
        corpus.add(s2);

        // Add noise documents so that "coffee" and "morning" are not statistically
        // independent
        // (i.e., they appear together more often than chance)
        for (int i = 0; i < 10; i++) {
            Status s = new Status();
            s.content = "other stuff";
            corpus.add(s);
        }

        analyzer.analyze(corpus);

        List<String> related = analyzer.getRelatedTerms("coffee", 5);

        // "morning" should be strongly related
        assertTrue(related.contains("morning"));

        // "morning" should be before "night" (higher PMI)
        int idxMorning = related.indexOf("morning");
        int idxNight = related.indexOf("night");

        if (idxNight != -1) {
            assertTrue("Morning should be ranked higher than night", idxMorning < idxNight);
        }
    }
}
