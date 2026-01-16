package org.joinmastodon.android.algorithm;

import org.joinmastodon.android.model.Account;
import org.joinmastodon.android.model.Status;
import org.junit.Test;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/**
 * Unit tests for KitchenRanker's sorting logic, specifically verifying the
 * tie-breakers.
 */
public class KitchenRankerTieBreakerTest {

    @Test
    public void testSortOrderWithTieBreakers() {
        // Create scores (all identical to test tie-breaker)
        Map<String, Double> scoreMap = new HashMap<>();
        double tiedScore = 10.0;

        // Post 1: Low engagement, Old
        Status s1 = createStatus("1", 1, 0, 0, Instant.now().minusSeconds(3600));
        scoreMap.put("1", tiedScore);

        // Post 2: High engagement, Old
        Status s2 = createStatus("2", 100, 50, 10, Instant.now().minusSeconds(3600));
        scoreMap.put("2", tiedScore);

        // Post 3: Low engagement, New
        Status s3 = createStatus("3", 1, 0, 0, Instant.now());
        scoreMap.put("3", tiedScore);

        // Post 4: High engagement, New
        Status s4 = createStatus("4", 100, 50, 10, Instant.now());
        scoreMap.put("4", tiedScore);

        // List to sort
        List<Status> list = new ArrayList<>();
        list.add(s1);
        list.add(s2);
        list.add(s3);
        list.add(s4);

        // Create comparator using the method we modified
        // We need to access the static method createScoreComparator.
        // Since it's package-private, we can use it directly if we are in the same
        // package.
        // This test is in org.joinmastodon.android.algorithm package.

        Comparator<Status> comparator = KitchenRanker.createScoreComparator(scoreMap, s -> 0.0);
        list.sort(comparator);

        // Expected Order:
        // 1. s4 (High Eng, New) - Engagement check first? No, let's trace logic:
        // - Scores Equal
        // - Engagement: s4 and s2 have High (100+125+15 = 240), s3 and s1 have Low
        // (1+0+0 = 1)
        // - So s4 and s2 come before s3 and s1.
        // - Within {s4, s2}: Engagement equal. Recency: s4 is newer than s2. So s4,
        // then s2.
        // - Within {s3, s1}: Engagement equal. Recency: s3 is newer than s1. So s3,
        // then s1.
        // Final Order: s4, s2, s3, s1

        assertEquals("First should be s4 (High Eng + New)", "4", list.get(0).id);
        assertEquals("Second should be s2 (High Eng + Old)", "2", list.get(1).id);
        assertEquals("Third should be s3 (Low Eng + New)", "3", list.get(2).id);
        assertEquals("Fourth should be s1 (Low Eng + Old)", "1", list.get(3).id);
    }

    @Test
    public void testScoreDominatesEngagement() {
        Map<String, Double> scoreMap = new HashMap<>();

        // Post 1: Low Score, Maximum Engagement
        Status s1 = createStatus("1", 1000, 1000, 1000, Instant.now());
        scoreMap.put("1", 5.0);

        // Post 2: High Score, Zero Engagement
        Status s2 = createStatus("2", 0, 0, 0, Instant.now());
        scoreMap.put("2", 10.0);

        List<Status> list = new ArrayList<>();
        list.add(s1);
        list.add(s2);

        Comparator<Status> comparator = KitchenRanker.createScoreComparator(scoreMap, s -> 0.0);
        list.sort(comparator);

        assertEquals("High score (s2) should beat high engagement (s1)", "2", list.get(0).id);
        assertEquals("Low score (s1) should be second", "1", list.get(1).id);
    }

    @Test
    public void testNullScoresHandled() {
        Map<String, Double> scoreMap = new HashMap<>();
        Status s1 = createStatus("1", 10, 0, 0, Instant.now());
        // s1 not in score map

        Status s2 = createStatus("2", 0, 0, 0, Instant.now());
        scoreMap.put("2", 5.0);

        List<Status> list = new ArrayList<>();
        list.add(s1);
        list.add(s2);

        Comparator<Status> comparator = KitchenRanker.createScoreComparator(scoreMap, s -> 0.0);
        list.sort(comparator);

        // s2 has score 5.0, s1 has fallback score 0.0
        assertEquals("s2 should be first", "2", list.get(0).id);
    }

    private Status createStatus(String id, int favs, int reblogs, int replies, Instant createdAt) {
        Status s = new Status();
        s.id = id;
        s.favouritesCount = favs;
        s.reblogsCount = reblogs;
        s.repliesCount = replies;
        s.createdAt = createdAt;
        s.account = new Account();
        s.account.id = "user_" + id;
        return s;
    }
}
