package org.joinmastodon.android.algorithm;

import org.joinmastodon.android.model.Status;
import org.junit.Test;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertEquals;

public class FeedEngineSortingTest {

    @Test
    public void testChronologicalSorter() {
        Status s1 = new Status();
        s1.createdAt = Instant.parse("2023-01-01T10:00:00Z");

        Status s2 = new Status();
        s2.createdAt = Instant.parse("2023-01-01T11:00:00Z"); // Newer

        Status s3 = new Status();
        s3.createdAt = null;

        List<Status> list = new ArrayList<>();
        list.add(s1);
        list.add(s3);
        list.add(s2);

        list.sort(FeedEngineImpl.createChronologicalComparator());

        // Expected: s2 (newest), s1 (older), s3 (null last)
        assertEquals(s2, list.get(0));
        assertEquals(s1, list.get(1));
        assertEquals(s3, list.get(2));
    }

    @Test
    public void testVelocitySorter() {
        TrendAnalyzer analyzer = new TrendAnalyzer();

        Status hot = new Status();
        hot.id = "hot";
        hot.favouritesCount = 100;
        hot.reblogsCount = 50;
        hot.repliesCount = 10;
        hot.createdAt = Instant.now(); // Very fresh

        Status cold = new Status();
        cold.id = "cold";
        cold.favouritesCount = 1;
        cold.reblogsCount = 0;
        cold.repliesCount = 0;
        cold.createdAt = Instant.now().minusSeconds(3600); // 1 hour old

        List<Status> list = new ArrayList<>();
        list.add(cold);
        list.add(hot);

        Map<String, Double> scores = FeedEngineImpl.calculateVelocityScores(list, analyzer, TrendAnalyzer.ServerTrendContext.EMPTY);
        Comparator<Status> sorter = FeedEngineImpl.createScoreComparator(scores, null);

        list.sort(sorter);

        // Hot should be first
        assertEquals(hot, list.get(0));
        assertEquals(cold, list.get(1));
    }
}

