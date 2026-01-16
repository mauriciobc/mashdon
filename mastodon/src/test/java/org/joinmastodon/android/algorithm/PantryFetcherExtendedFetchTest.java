package org.joinmastodon.android.algorithm;

import org.joinmastodon.android.model.Status;
import org.junit.Before;
import org.junit.Test;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.Assert.*;

public class PantryFetcherExtendedFetchTest {

    private PantryFetcher fetcher;

    @Before
    public void setup() {
        fetcher = new PantryFetcher("test_account", null, new java.util.HashMap<>(), new RateLimitTracker());
    }

    @Test
    public void testCalculateMaxPages_HomeTimeline() {
        // (4 + 2) * 1 = 6
        assertEquals(6, fetcher.calculateMaxPages(4, "home"));
        // (8 + 2) * 1 = 10
        assertEquals(10, fetcher.calculateMaxPages(8, "home"));
        // (24 + 2) * 1 = 26
        assertEquals(26, fetcher.calculateMaxPages(24, "home"));
        // Safety cap = 50
        assertEquals(50, fetcher.calculateMaxPages(168, "home"));
    }

    @Test
    public void testCalculateMaxPages_FederatedTimeline() {
        // (4 + 2) * 10 = 60
        assertEquals(60, fetcher.calculateMaxPages(4, "federated"));
        // (12 + 2) * 10 = 140
        assertEquals(140, fetcher.calculateMaxPages(12, "federated"));
        // Safety cap = 150
        assertEquals(150, fetcher.calculateMaxPages(24, "federated"));
    }

    @Test
    public void testCalculateMaxPages_HashtagTimeline() {
        // Hashtag densityMultiplier is 1 (formula: !federated && !local && !public)
        // (4 + 2) * 1 = 6
        assertEquals(6, fetcher.calculateMaxPages(4, "hashtag"));
        // Safety cap = 50
        assertEquals(50, fetcher.calculateMaxPages(168, "hashtag"));
    }

    @Test
    public void testCalculateTemporalCoverage_Full() {
        Instant now = Instant.now();
        List<Status> posts = new ArrayList<>();

        // Oldest post is 5 hours ago
        Status s = new Status();
        s.createdAt = now.minus(5, ChronoUnit.HOURS);
        posts.add(s);

        // Requesting 4 hours
        double coverage = fetcher.calculateTemporalCoverage(posts, 4);
        assertTrue("Coverage should be >= 1.0", coverage >= 1.0);
    }

    @Test
    public void testCalculateTemporalCoverage_Partial() {
        Instant now = Instant.now();
        List<Status> posts = new ArrayList<>();

        // Oldest post is 2 hours ago
        Status s = new Status();
        s.createdAt = now.minus(2, ChronoUnit.HOURS);
        posts.add(s);

        // Requesting 4 hours
        double coverage = fetcher.calculateTemporalCoverage(posts, 4);
        assertEquals(0.5, coverage, 0.01);
    }

    @Test
    public void testCalculateTemporalCoverage_Empty() {
        assertEquals(0.0, fetcher.calculateTemporalCoverage(new ArrayList<>(), 4), 0.0);
        assertEquals(0.0, fetcher.calculateTemporalCoverage(null, 4), 0.0);
    }

    @Test
    public void testFetchPantryExtendedFromAPI_IgnoreBoostsForCutoff() throws InterruptedException {
        // Setup config: 1 hour window, use original date (implied false default)
        org.joinmastodon.android.model.FeedRecipe.PantryConfig config = new org.joinmastodon.android.model.FeedRecipe.PantryConfig();
        config.scope = "home";
        config.fetchHoursBack = 1;
        config.useBoostDate = false; // Critical: use content date, not boost date

        // Mock timestamps
        Instant now = Instant.now();
        Instant tenMinsAgo = now.minus(10, ChronoUnit.MINUTES);
        Instant oneYearAgo = now.minus(365, ChronoUnit.DAYS);
        Instant thirtyMinsAgo = now.minus(30, ChronoUnit.MINUTES);
        Instant twoHoursAgo = now.minus(2, ChronoUnit.HOURS);

        // Create posts
        Status postA = new Status();
        postA.id = "A";
        postA.createdAt = tenMinsAgo;

        Status postB = new Status(); // Boost of old post
        postB.id = "B";
        postB.createdAt = now.minus(20, ChronoUnit.MINUTES); // Boosted recently
        postB.reblog = new Status();
        postB.reblog.id = "C";
        postB.reblog.createdAt = oneYearAgo; // Content is old

        Status postD = new Status();
        postD.id = "D";
        postD.createdAt = thirtyMinsAgo;

        Status postE = new Status();
        postE.id = "E";
        postE.createdAt = twoHoursAgo; // Trigger cutoff

        // Mock Fetcher
        final List<Status> page1 = Arrays.asList(postA, postB, postD, postE);

        PantryFetcher mockFetcher = new PantryFetcher("test", null, null, null) {
            @Override
            int calculateMaxPages(int fetchHoursBack, String scope) {
                return 5;
            }

            @Override
            List<Status> fetchScopeSync(String scope, String listId, String maxId, String minId, int count,
                    String accountID) {
                if (maxId == null)
                    return page1;
                return new ArrayList<>();
            }
        };

        // Execute
        java.util.concurrent.atomic.AtomicBoolean cancelled = new java.util.concurrent.atomic.AtomicBoolean(false);
        PantryFetcher.ExtendedFetchResult result = mockFetcher.fetchPantryExtendedFromAPI(config, 100, cancelled);

        // Verify
        assertTrue(result.succeeded);

        // Post A (10m) -> Included
        // Post B (1yr old content) -> Excluded (older than 1h), but didn't stop fetch
        // Post D (30m) -> Included
        // Post E (2h) -> Triggered stop

        assertEquals("Should have fetched 2 posts (A and D)", 2, result.posts.size());
        assertEquals("Post A should be first", "A", result.posts.get(0).id);
        assertEquals("Post D should be second", "D", result.posts.get(1).id);

        // Ensure cutoff was effectively reached (Post E triggered it)
        // Wait, ExtendedFetchResult doesn't expose reachedCutoff directly in all
        // versions, let's check class definition
        // It has 'reachedMaxPages' but not 'reachedCutoff' exposed?
        // Checking PantryFetcher line 86: success calls new ExtendedFetchResult(...,
        // reachedMaxPages)
        // And line 784: ExtendedFetchResult.success(allPosts, durationMs, hitMaxPages);
        // It seems 'reachedCutoff' is internal to the loop logic and used to stop.
        // We verify correct behavior by checking that Post D was included!
        // If Post B had triggered cutoff, Post D would be missing.
    }
}
