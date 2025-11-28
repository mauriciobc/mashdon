package org.joinmastodon.android.algorithm;

import org.joinmastodon.android.model.Status;
import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;

public class KMeansClusteringTest {

    @Test
    public void testClustering() {
        // Use deterministic random to ensure we pick one medoid from each group
        // Group A: 0-4, Group B: 5-9
        // We want indices 0 and 5.
        java.util.Random mockRandom = new java.util.Random() {
            private int callCount = 0;

            @Override
            public int nextInt(int bound) {
                if (callCount++ == 0)
                    return 0;
                return 5;
            }
        };

        KMeansClustering kmeans = new KMeansClustering(mockRandom);

        // Create 2 distinct groups of posts
        // Group A: "apple"
        // Group B: "orange"

        List<Status> posts = new ArrayList<>();
        for (int i = 0; i < 5; i++) {
            Status s = new Status();
            s.id = "a" + i;
            s.content = "apple";
            posts.add(s);
        }
        for (int i = 0; i < 5; i++) {
            Status s = new Status();
            s.id = "b" + i;
            s.content = "orange";
            posts.add(s);
        }

        // Mock similarity calculator
        PostSimilarityCalculator simCalc = new PostSimilarityCalculator() {
            @Override
            public double calculateSimilarity(Status p1, Status p2) {
                if (p1.content.equals(p2.content))
                    return 1.0;
                return 0.0;
            }
        };

        // We expect 2 clusters
        List<PostCluster> clusters = kmeans.cluster(posts, 2, simCalc);

        // Ideally we get 2 clusters
        // But K-Means is random, so it might fail to find global optimum in 1 run if
        // unlucky,
        // but with such clear separation it should be fine.

        // Filter out empty clusters (KMeans implementation might return fewer than K if
        // some are empty?
        // Looking at code: it returns result of size K, but checks !members.isEmpty())

        assertEquals(2, clusters.size());

        PostCluster c1 = clusters.get(0);
        PostCluster c2 = clusters.get(1);

        assertFalse(c1.posts.isEmpty());
        assertFalse(c2.posts.isEmpty());

        // Verify purity: all posts in c1 should have same content
        String content1 = c1.posts.get(0).content;
        for (Status s : c1.posts) {
            assertEquals(content1, s.content);
        }

        String content2 = c2.posts.get(0).content;
        for (Status s : c2.posts) {
            assertEquals(content2, s.content);
        }
    }
}
