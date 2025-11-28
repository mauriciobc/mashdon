package org.joinmastodon.android.algorithm;

import org.joinmastodon.android.model.Account;
import org.joinmastodon.android.model.Hashtag;
import org.joinmastodon.android.model.Status;
import org.junit.Test;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class TrendAnalyzerTest {

    @Test
    public void testAnalyzeHybridTrends_DecayAndSpamProtection() {
        TrendAnalyzer analyzer = new TrendAnalyzer();
        List<Status> posts = new ArrayList<>();
        Instant now = Instant.now();

        // User A posts #java twice
        addPost(posts, "java", "userA", now.minusSeconds(3600)); // 1h ago
        addPost(posts, "java", "userA", now.minusSeconds(1800)); // 30m ago

        // User B posts #kotlin once
        addPost(posts, "kotlin", "userB", now.minusSeconds(3600)); // 1h ago

        TrendAnalyzer.ServerTrendContext context = TrendAnalyzer.ServerTrendContext.EMPTY;
        Map<String, Double> trends = analyzer.analyzeHybridTrends(posts, context);

        // #java score:
        // Post 1 (User A): 1.0 * decay(1h)
        // Post 2 (User A): 0.1 * decay(0.5h) -> Diminishing return for same user
        
        // The analyzer filters out tags with < 2 unique users unless heat > 1.5
        // Here:
        // Java: 1 unique user. Score ~1.04. Filtered out.
        // Kotlin: 1 unique user. Score ~0.94. Filtered out.
        
        assertTrue("Should filter out single-user trends", trends.isEmpty());
        
        // Now let's add User C to #java
        addPost(posts, "java", "userC", now.minusSeconds(100));
        trends = analyzer.analyzeHybridTrends(posts, context);
        
        assertTrue("Should include #java now (2 users)", trends.containsKey("java"));
        // Kotlin still excluded (1 user)
        assertTrue("Should exclude #kotlin", !trends.containsKey("kotlin"));
    }

    @Test
    public void testAnalyzeHybridTrends_ServerBoost() {
        TrendAnalyzer analyzer = new TrendAnalyzer();
        List<Status> posts = new ArrayList<>();
        Instant now = Instant.now();

        // 2 users for #java
        addPost(posts, "java", "userA", now);
        addPost(posts, "java", "userB", now);
        
        // 2 users for #python
        addPost(posts, "python", "userC", now);
        addPost(posts, "python", "userD", now);

        // Server says #java is trending
        Set<String> serverTags = new HashSet<>();
        serverTags.add("java");
        TrendAnalyzer.ServerTrendContext context = new TrendAnalyzer.ServerTrendContext(serverTags, Collections.emptySet());
        
        Map<String, Double> trends = analyzer.analyzeHybridTrends(posts, context);
        
        Double javaScore = trends.get("java");
        Double pythonScore = trends.get("python");
        
        assertTrue(javaScore > pythonScore);
        assertEquals(javaScore, pythonScore * 1.5, 0.1);
    }

    @Test
    public void testCalculatePostHotness_ServerStatusBoost() {
        TrendAnalyzer analyzer = new TrendAnalyzer();
        Status s = new Status();
        s.id = "12345";
        s.reblogsCount = 10;
        s.favouritesCount = 10;
        s.repliesCount = 10;
        s.createdAt = Instant.now().minusSeconds(3600); // 1h old

        // Baseline
        double baseScore = analyzer.calculatePostHotness(s, TrendAnalyzer.ServerTrendContext.EMPTY);
        
        // With Server Boost
        Set<String> serverStatuses = new HashSet<>();
        serverStatuses.add("12345");
        TrendAnalyzer.ServerTrendContext context = new TrendAnalyzer.ServerTrendContext(Collections.emptySet(), serverStatuses);
        
        double boostedScore = analyzer.calculatePostHotness(s, context);
        
        assertEquals(boostedScore, baseScore * 2.0, 0.01);
    }

    private void addPost(List<Status> posts, String tag, String userId, Instant time) {
        Status s = new Status();
        s.id = String.valueOf(posts.size());
        s.createdAt = time;
        s.account = new Account();
        s.account.id = userId;
        
        Hashtag h = new Hashtag();
        h.name = tag;
        s.tags = Collections.singletonList(h);
        
        posts.add(s);
    }
}
