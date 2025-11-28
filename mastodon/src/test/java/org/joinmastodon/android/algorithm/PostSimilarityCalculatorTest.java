package org.joinmastodon.android.algorithm;

import org.joinmastodon.android.model.Account;
import org.joinmastodon.android.model.Hashtag;
import org.joinmastodon.android.model.Status;
import org.junit.Test;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class PostSimilarityCalculatorTest {

    @Test
    public void testCalculateSimilarity() {
        PostSimilarityCalculator calculator = new PostSimilarityCalculator();
        List<Status> corpus = new ArrayList<>();

        Status s1 = createStatus("1", "hello world", "tag1", "user1");
        Status s2 = createStatus("2", "hello world", "tag1", "user1"); // Identical content/author
        Status s3 = createStatus("3", "different content", "tag2", "user2"); // Completely different

        corpus.add(s1);
        corpus.add(s2);
        corpus.add(s2);
        corpus.add(s3);

        // Add dummy docs to ensure IDF > 0
        corpus.add(createStatus("4", "noise", "tag3", "user3"));

        calculator.prepare(corpus);

        // s1 and s2 should be very similar (1.0 ideally)
        double sim12 = calculator.calculateSimilarity(s1, s2);
        assertEquals(1.0, sim12, 0.001);

        // s1 and s3 should be 0
        double sim13 = calculator.calculateSimilarity(s1, s3);
        assertEquals(0.0, sim13, 0.001);
    }

    private Status createStatus(String id, String content, String tag, String userId) {
        Status s = new Status();
        s.id = id;
        s.content = content;

        Hashtag h = new Hashtag();
        h.name = tag;
        s.tags = Collections.singletonList(h);

        Account a = new Account();
        a.id = userId;
        s.account = a;

        return s;
    }
}
