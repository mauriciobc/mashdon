package org.joinmastodon.android.algorithm;

import android.os.Handler;
import org.joinmastodon.android.api.MastodonErrorResponse;
import org.joinmastodon.android.model.Account;
import org.joinmastodon.android.model.FeedRecipe;
import org.joinmastodon.android.model.Status;
import org.junit.Before;
import org.junit.Test;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.TimeUnit;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

public class FeedEngineTest {

    private TestableFeedEngine engine;
    private List<Status> mockNetworkData;

    @Before
    public void setup() {
        try {
            mockNetworkData = new ArrayList<>();
            mockNetworkData.add(createStatus("1", "Linux is a kernel. Arch uses pacman.", 50, 20));
            mockNetworkData.add(createStatus("2", "I hate everything. This is the worst app ever.", 0, 0));
            mockNetworkData.add(createStatus("3", "Morning coffee is the best.", 5, 1));
            mockNetworkData.add(createStatus("4", "Just walking the dog.", 2, 0));
            engine = new TestableFeedEngine("test_account", mockNetworkData);
        } catch (Throwable t) {
            t.printStackTrace();
            throw t;
        }
    }

    @Test
    public void testPantryDietKitchenFlow() throws InterruptedException {
        FeedRecipe recipe = new FeedRecipe();
        recipe.id = "test_flow";
        recipe.pantry = new FeedRecipe.PantryConfig();
        recipe.pantry.scope = "home";

        recipe.diet = new FeedRecipe.DietConfig();
        recipe.diet.hardFilters = new FeedRecipe.DietConfig.HardFilters();
        recipe.diet.hardFilters.positiveOnly = true;

        recipe.kitchen = new FeedRecipe.KitchenConfig();
        recipe.kitchen.baseSort = "score";

        List<Status> result = runEngineBlocking(recipe);

        assertEquals("Should have 3 posts (4 input - 1 negative)", 3, result.size());

        boolean hasNegative = result.stream().anyMatch(s -> s.id.equals("2"));
        assertFalse("Negative post #2 should be filtered out by Diet", hasNegative);

        assertEquals("High score post #1 should be first", "1", result.get(0).id);
        assertEquals("Lowest score post #4 should be last", "4", result.get(result.size() - 1).id);
    }

    @Test
    public void testRelevanceSortingOverridesScore() throws InterruptedException {
        FeedRecipe recipe = new FeedRecipe();
        recipe.id = "focus_test";
        recipe.pantry = new FeedRecipe.PantryConfig();

        recipe.kitchen = new FeedRecipe.KitchenConfig();
        recipe.kitchen.baseSort = "score";
        recipe.kitchen.activeFocusKeywords = Arrays.asList("coffee", "morning", "best");

        List<Status> result = runEngineBlocking(recipe);

        assertFalse("Result should not be empty", result.isEmpty());

        Status topPost = result.get(0);
        assertEquals("Coffee post #3 should be first due to Relevance", "3", topPost.id);
    }

    @Test
    public void testTrendingFreshnessFloor_oldViralOutranksRecentLowEngagement() throws InterruptedException {
        // With freshness + trending modifier, old viral posts get a freshness floor (0.2) so they don't rank below a recent low-engagement post
        Instant now = Instant.now();
        Status oldViral = createStatus("viral", "Trending topic.", 100, 50, now.minusSeconds(4 * 3600)); // 4h ago
        Status recentLow = createStatus("recent", "Just posted.", 0, 1, now.minusSeconds(1 * 3600));     // 1h ago
        mockNetworkData.clear();
        mockNetworkData.add(recentLow);
        mockNetworkData.add(oldViral);
        engine = new TestableFeedEngine("test_account", mockNetworkData);

        FeedRecipe recipe = new FeedRecipe();
        recipe.id = "trending_floor_test";
        recipe.pantry = new FeedRecipe.PantryConfig();
        recipe.diet = new FeedRecipe.DietConfig();
        recipe.kitchen = new FeedRecipe.KitchenConfig();
        recipe.kitchen.baseSort = "score";
        FeedRecipe.KitchenConfig.Modifier freshness = new FeedRecipe.KitchenConfig.Modifier();
        freshness.type = "freshness";
        freshness.decayMinutes = 120; // 2h decay: 4h old would get factor 0 without floor
        FeedRecipe.KitchenConfig.Modifier trending = new FeedRecipe.KitchenConfig.Modifier();
        trending.type = "trending";
        recipe.kitchen.modifiers = Arrays.asList(freshness, trending);

        List<Status> result = runEngineBlocking(recipe);

        assertEquals(2, result.size());
        assertEquals("Old viral post should rank first due to freshness floor for trending", "viral", result.get(0).id);
    }

    @Test
    public void testKeywordBlocklist() throws InterruptedException {
        FeedRecipe recipe = new FeedRecipe();
        recipe.id = "block_test";
        recipe.pantry = new FeedRecipe.PantryConfig();

        recipe.diet = new FeedRecipe.DietConfig();
        recipe.diet.keywordBlocklist = Arrays.asList("dog");

        List<Status> result = runEngineBlocking(recipe);

        boolean hasDog = result.stream().anyMatch(s -> s.id.equals("4"));
        assertFalse("Post #4 containing 'dog' should be blocked", hasDog);
    }

    @Test
    public void testFederatedTimeWindowPaginatesUntilCutoff() throws InterruptedException {
        Instant now = Instant.now();
        List<Status> page1 = Arrays.asList(
                createStatus("p1a", "Post 1h ago", 1, 0, now.minusSeconds(3600)),
                createStatus("p1b", "Post 2h ago", 1, 0, now.minusSeconds(7200))
        );
        List<Status> page2 = Arrays.asList(
                createStatus("p2a", "Post 7h ago", 1, 0, now.minusSeconds(7 * 3600)),
                createStatus("p2b", "Post 9h ago", 1, 0, now.minusSeconds(9 * 3600))
        );
        // Fast path consumes index 0 (page1); background consumes 1,2,3 so give page1 again then page2 then empty
        List<List<Status>> mockPages = Arrays.asList(page1, page1, page2, Collections.emptyList());
        java.util.concurrent.atomic.AtomicInteger pageFetchCount = new java.util.concurrent.atomic.AtomicInteger(0);

        FederatedTimeWindowTestEngine testEngine = new FederatedTimeWindowTestEngine(
                "test_account",
                Collections.emptyList(),
                mockPages,
                pageFetchCount
        );

        FeedRecipe recipe = new FeedRecipe();
        recipe.id = "federated_8h";
        recipe.pantry = new FeedRecipe.PantryConfig();
        recipe.pantry.scope = "federated";
        recipe.pantry.timeWindowHours = 8;
        recipe.diet = new FeedRecipe.DietConfig();
        recipe.kitchen = new FeedRecipe.KitchenConfig();
        recipe.kitchen.baseSort = "chronological";

        // Time-window recipe: fast path (1 page) then onTimelineCacheUpdated called per page (accumulated); last update = full window
        CountDownLatch cacheUpdateLatch = new CountDownLatch(1);
        final List<Status> fullResultRef = new ArrayList<>();
        testEngine.processFeed(recipe, null, 80, new FeedEngine.FeedEngineCallback() {
            @Override
            public void onCompleteWithResult(FeedResult result) {
                // First response (fast path): may have 1 page only
            }
            @Override
            public void onTimelineCacheUpdated(FeedResult fullResult) {
                fullResultRef.clear();
                fullResultRef.addAll(fullResult.items);
                if (fullResult.items.size() >= 3) cacheUpdateLatch.countDown();
            }
            @Override
            public void onError(Exception e) {
                cacheUpdateLatch.countDown();
            }
        });
        assertTrue("Should receive cache update (full window)", cacheUpdateLatch.await(5, TimeUnit.SECONDS));
        List<Status> result = fullResultRef;

        assertTrue("Should request multiple pages (fast path + background)", pageFetchCount.get() >= 2);
        assertEquals("Should have 3 posts within 8h (9h post filtered out)", 3, result.size());
        assertTrue("Result should contain page1 and page2 posts within window",
                result.stream().anyMatch(s -> s.id.equals("p1a"))
                        && result.stream().anyMatch(s -> s.id.equals("p2a")));
        assertFalse("Post older than 8h should be filtered out", result.stream().anyMatch(s -> s.id.equals("p2b")));
    }

    /**
     * Verifies that the time-window filter is applied: no post in the final list has content createdAt before the cutoff.
     * Raw fetch may contain out-of-window posts (e.g. API returns non-chronological order); the filter must remove them.
     */
    @Test
    public void testTimeWindowFilterExcludesPostsBeforeCutoff() throws InterruptedException {
        Instant now = Instant.now();
        Instant cutoff = now.minus(5, ChronoUnit.HOURS);
        List<Status> page1 = Arrays.asList(
                createStatus("in1", "Post 1h ago", 1, 0, now.minusSeconds(3600)),
                createStatus("in2", "Post 3h ago", 1, 0, now.minusSeconds(3 * 3600))
        );
        List<Status> page2 = Arrays.asList(
                createStatus("out", "Post 10h ago", 1, 0, now.minusSeconds(10 * 3600)),
                createStatus("in3", "Post 4h ago", 1, 0, now.minusSeconds(4 * 3600))
        );
        List<List<Status>> mockPages = Arrays.asList(page1, page1, page2, Collections.emptyList());
        java.util.concurrent.atomic.AtomicInteger pageFetchCount = new java.util.concurrent.atomic.AtomicInteger(0);
        FederatedTimeWindowTestEngine testEngine = new FederatedTimeWindowTestEngine(
                "test_account", Collections.emptyList(), mockPages, pageFetchCount);

        FeedRecipe recipe = new FeedRecipe();
        recipe.id = "time_filter_test";
        recipe.pantry = new FeedRecipe.PantryConfig();
        recipe.pantry.scope = "federated";
        recipe.pantry.timeWindowHours = 5;
        recipe.diet = new FeedRecipe.DietConfig();
        recipe.kitchen = new FeedRecipe.KitchenConfig();
        recipe.kitchen.baseSort = "chronological";

        CountDownLatch cacheUpdateLatch = new CountDownLatch(1);
        final List<Status> fullResultRef = new ArrayList<>();
        testEngine.processFeed(recipe, null, 80, new FeedEngine.FeedEngineCallback() {
            @Override
            public void onCompleteWithResult(FeedResult result) {}
            @Override
            public void onTimelineCacheUpdated(FeedResult fullResult) {
                fullResultRef.clear();
                fullResultRef.addAll(fullResult.items);
                if (fullResult.items.size() >= 2) cacheUpdateLatch.countDown();
            }
            @Override
            public void onError(Exception e) {
                cacheUpdateLatch.countDown();
            }
        });
        assertTrue("Should receive cache update", cacheUpdateLatch.await(5, TimeUnit.SECONDS));
        List<Status> result = fullResultRef;

        assertFalse("Post older than 5h window must be filtered out", result.stream().anyMatch(s -> s.id.equals("out")));
        for (Status s : result) {
            Status content = s.reblog != null ? s.reblog : s;
            assertTrue("Every post in result must have createdAt >= cutoff: id=" + s.id,
                    content.createdAt != null && !content.createdAt.isBefore(cutoff));
        }
    }

    @Test
    public void testTimeWindowFastPathReturnsFirstPageThenCacheUpdate() throws InterruptedException {
        Instant now = Instant.now();
        List<Status> page1 = Arrays.asList(
                createStatus("a", "Post 1", 1, 0, now.minusSeconds(3600)),
                createStatus("b", "Post 2", 1, 0, now.minusSeconds(7200)),
                createStatus("c", "Post 3", 1, 0, now.minusSeconds(3600))
        );
        List<Status> page2 = Arrays.asList(
                createStatus("d", "Post 4", 1, 0, now.minusSeconds(5 * 3600))
        );
        // Fast path consumes index 0; background consumes 1,2,3 so duplicate page1 then page2 then empty
        List<List<Status>> mockPages = Arrays.asList(page1, page1, page2, Collections.emptyList());
        java.util.concurrent.atomic.AtomicInteger pageFetchCount = new java.util.concurrent.atomic.AtomicInteger(0);
        FederatedTimeWindowTestEngine testEngine = new FederatedTimeWindowTestEngine(
                "test_account", Collections.emptyList(), mockPages, pageFetchCount);

        FeedRecipe recipe = new FeedRecipe();
        recipe.id = "fast_path_test";
        recipe.pantry = new FeedRecipe.PantryConfig();
        recipe.pantry.scope = "federated";
        recipe.pantry.timeWindowHours = 8;
        recipe.diet = new FeedRecipe.DietConfig();
        recipe.kitchen = new FeedRecipe.KitchenConfig();
        recipe.kitchen.baseSort = "chronological";

        CountDownLatch firstLatch = new CountDownLatch(1);
        CountDownLatch cacheLatch = new CountDownLatch(1);
        final FeedResult[] firstResult = new FeedResult[1];
        final List<Status> cacheResult = new ArrayList<>();
        testEngine.processFeed(recipe, null, 20, new FeedEngine.FeedEngineCallback() {
            @Override
            public void onCompleteWithResult(FeedResult result) {
                firstResult[0] = result;
                firstLatch.countDown();
            }
            @Override
            public void onTimelineCacheUpdated(FeedResult fullResult) {
                cacheResult.addAll(fullResult.items);
                cacheLatch.countDown();
            }
            @Override
            public void onError(Exception e) {
                firstLatch.countDown();
                cacheLatch.countDown();
            }
        });
        assertTrue("First response", firstLatch.await(3, TimeUnit.SECONDS));
        assertTrue("Cache update", cacheLatch.await(5, TimeUnit.SECONDS));

        assertTrue("First result should have at most 20 items", firstResult[0].items.size() <= 20);
        assertTrue("First result should have hasMore (background will bring more)", firstResult[0].hasMore);
        assertTrue("Cache update should contain full window", cacheResult.size() >= firstResult[0].items.size());
    }

    @Test
    public void testPaginationContinuesWhenCreatedAtNull() throws InterruptedException {
        Instant now = Instant.now();
        Status withNullDate = createStatus("nullDate", "Post with null date", 1, 0, now.minusSeconds(3600));
        withNullDate.createdAt = null;
        List<Status> page1 = Arrays.asList(
                createStatus("p1a", "Post 1h ago", 1, 0, now.minusSeconds(3600)),
                withNullDate
        );
        List<Status> page2 = Arrays.asList(
                createStatus("p2a", "Post 5h ago", 1, 0, now.minusSeconds(5 * 3600))
        );
        List<List<Status>> mockPages = Arrays.asList(page1, page2);
        java.util.concurrent.atomic.AtomicInteger pageFetchCount = new java.util.concurrent.atomic.AtomicInteger(0);
        FederatedTimeWindowTestEngine testEngine = new FederatedTimeWindowTestEngine(
                "test_account", Collections.emptyList(), mockPages, pageFetchCount);

        FeedRecipe recipe = new FeedRecipe();
        recipe.id = "null_created_at_test";
        recipe.pantry = new FeedRecipe.PantryConfig();
        recipe.pantry.scope = "federated";
        recipe.pantry.timeWindowHours = 8;
        recipe.diet = new FeedRecipe.DietConfig();
        recipe.kitchen = new FeedRecipe.KitchenConfig();
        recipe.kitchen.baseSort = "chronological";

        CountDownLatch cacheLatch = new CountDownLatch(1);
        testEngine.processFeed(recipe, null, 80, new FeedEngine.FeedEngineCallback() {
            @Override
            public void onCompleteWithResult(FeedResult result) {}
            @Override
            public void onTimelineCacheUpdated(FeedResult fullResult) {
                cacheLatch.countDown();
            }
            @Override
            public void onError(Exception e) {
                cacheLatch.countDown();
            }
        });
        assertTrue("Should complete", cacheLatch.await(5, TimeUnit.SECONDS));
        assertTrue("Should fetch next page when last item has null createdAt (no early stop)",
                pageFetchCount.get() >= 2);
    }

    @Test
    public void testOutputIsAlwaysSortedByScore_whenBaseSortIsScore() throws InterruptedException {
        FeedRecipe recipe = new FeedRecipe();
        recipe.id = "sort_score";
        recipe.pantry = new FeedRecipe.PantryConfig();
        recipe.pantry.scope = "home";
        recipe.diet = new FeedRecipe.DietConfig();
        recipe.kitchen = new FeedRecipe.KitchenConfig();
        recipe.kitchen.baseSort = "score";

        FeedResult result = runEngineBlockingWithResult(recipe);
        assertTrue("Result should not be empty", result != null && !result.items.isEmpty());

        List<Status> items = result.items;
        java.util.Map<String, Double> scoreMap = result.scoreMap != null ? result.scoreMap : java.util.Collections.emptyMap();

        for (int i = 0; i < items.size() - 1; i++) {
            Status a = items.get(i);
            Status b = items.get(i + 1);
            String idA = a.reblog != null ? a.reblog.id : a.id;
            String idB = b.reblog != null ? b.reblog.id : b.id;
            double scoreA = scoreMap.containsKey(idA) ? scoreMap.get(idA) : 0.0;
            double scoreB = scoreMap.containsKey(idB) ? scoreMap.get(idB) : 0.0;
            assertTrue(
                    "Output must be sorted by score descending: item at " + i + " (id=" + idA + ", score=" + scoreA + ") must be >= item at " + (i + 1) + " (id=" + idB + ", score=" + scoreB + ")",
                    scoreA >= scoreB);
        }
    }

    @Test
    public void testOutputIsAlwaysSortedChronologically_whenBaseSortIsChronological() throws InterruptedException {
        Instant now = Instant.now();
        mockNetworkData.clear();
        mockNetworkData.add(createStatus("old", "Old post", 1, 0, now.minusSeconds(3600)));
        mockNetworkData.add(createStatus("new", "New post", 1, 0, now.minusSeconds(60)));
        mockNetworkData.add(createStatus("mid", "Mid post", 1, 0, now.minusSeconds(1800)));
        engine = new TestableFeedEngine("test_account", mockNetworkData);

        FeedRecipe recipe = new FeedRecipe();
        recipe.id = "sort_chrono";
        recipe.pantry = new FeedRecipe.PantryConfig();
        recipe.pantry.scope = "home";
        recipe.diet = new FeedRecipe.DietConfig();
        recipe.kitchen = new FeedRecipe.KitchenConfig();
        recipe.kitchen.baseSort = "chronological";

        FeedResult result = runEngineBlockingWithResult(recipe);
        assertTrue("Result should not be empty", result != null && !result.items.isEmpty());

        List<Status> items = result.items;
        for (int i = 0; i < items.size() - 1; i++) {
            Status a = items.get(i);
            Status b = items.get(i + 1);
            java.time.Instant createdAtA = (a.reblog != null ? a.reblog : a).createdAt;
            java.time.Instant createdAtB = (b.reblog != null ? b.reblog : b).createdAt;
            if (createdAtA != null && createdAtB != null) {
                assertTrue(
                        "Output must be sorted chronologically (newest first): item at " + i + " must not be older than item at " + (i + 1),
                        !createdAtA.isBefore(createdAtB));
            }
        }
    }

    @Test
    public void testRefreshNewerModeUsesIncrementalPath() throws InterruptedException {
        RefreshModeTestEngine testEngine = new RefreshModeTestEngine("test_account", mockNetworkData);

        FeedRecipe recipe = new FeedRecipe();
        recipe.id = "refresh_newer_mode";
        recipe.pantry = new FeedRecipe.PantryConfig();
        recipe.pantry.scope = "home";
        recipe.diet = new FeedRecipe.DietConfig();
        recipe.kitchen = new FeedRecipe.KitchenConfig();
        recipe.kitchen.baseSort = "chronological";

        FeedResult result = runEngineBlockingWithResultWithEngineAndRequest(
                recipe,
                testEngine,
                FeedEngine.RequestMode.REFRESH_NEWER,
                null,
                "999",
                20
        );

        assertTrue("refresh newer path should be called", testEngine.fetchPantryNewerCalled.get());
        assertFalse("regular pantry path should not be used for refresh newer", testEngine.fetchPantryCalled.get());
        assertEquals("refresh newer should return incremental mocked result", "newer_1", result.items.get(0).id);
        assertFalse("refresh newer should not expose hasMore pagination semantics", result.hasMore);
    }

    @Test
    public void testTimeWindowFetchRetriesOnRateLimit() throws InterruptedException {
        Instant now = Instant.now();
        List<Status> retryPage = Arrays.asList(
                createStatus("retry_a", "Post 1h ago", 1, 0, now.minusSeconds(3600)),
                createStatus("retry_b", "Post 2h ago", 1, 0, now.minusSeconds(7200))
        );
        RetryFederatedTimeWindowTestEngine testEngine =
                new RetryFederatedTimeWindowTestEngine("test_account", Collections.emptyList(), retryPage);

        FeedRecipe recipe = new FeedRecipe();
        recipe.id = "retry_rate_limit";
        recipe.pantry = new FeedRecipe.PantryConfig();
        recipe.pantry.scope = "federated";
        recipe.pantry.timeWindowHours = 8;
        recipe.diet = new FeedRecipe.DietConfig();
        recipe.kitchen = new FeedRecipe.KitchenConfig();
        recipe.kitchen.baseSort = "chronological";

        CountDownLatch cacheLatch = new CountDownLatch(1);
        final List<Status> fullResult = new ArrayList<>();
        testEngine.processFeed(recipe, null, 20, new FeedEngine.FeedEngineCallback() {
            @Override
            public void onCompleteWithResult(FeedResult result) {}

            @Override
            public void onTimelineCacheUpdated(FeedResult full) {
                fullResult.addAll(full.items);
                cacheLatch.countDown();
            }

            @Override
            public void onError(Exception e) {
                cacheLatch.countDown();
            }
        });

        assertTrue("background full-window should complete", cacheLatch.await(5, TimeUnit.SECONDS));
        assertTrue("should retry at least once after 429", testEngine.rateLimitedAttempts.get() >= 2);
        assertTrue("result should be recovered after retry", fullResult.stream().anyMatch(s -> "retry_a".equals(s.id)));
    }

    private List<Status> runEngineBlocking(FeedRecipe recipe) throws InterruptedException {
        return runEngineBlockingWithEngine(recipe, engine);
    }

    private FeedResult runEngineBlockingWithResult(FeedRecipe recipe) throws InterruptedException {
        return runEngineBlockingWithResultWithEngine(recipe, engine);
    }

    private FeedResult runEngineBlockingWithResultWithEngine(FeedRecipe recipe, FeedEngine engineUnderTest) throws InterruptedException {
        return runEngineBlockingWithResultWithEngineAndRequest(
                recipe,
                engineUnderTest,
                FeedEngine.RequestMode.INITIAL_FAST,
                null,
                null,
                80
        );
    }

    private FeedResult runEngineBlockingWithResultWithEngineAndRequest(FeedRecipe recipe, FeedEngine engineUnderTest,
            FeedEngine.RequestMode mode, String maxId, String sinceId, int count) throws InterruptedException {
        CountDownLatch latch = new CountDownLatch(1);
        final FeedResult[] resultHolder = new FeedResult[1];
        final List<Exception> errorRef = new ArrayList<>();

        engineUnderTest.processFeed(recipe, mode, maxId, sinceId, count, new FeedEngine.FeedEngineCallback() {
            @Override
            public void onStageComplete(FeedEngine.Stage stage, List<Status> intermediate) {}

            @Override
            public void onCompleteWithResult(FeedResult result) {
                resultHolder[0] = result;
                latch.countDown();
            }

            @Override
            public void onError(Exception e) {
                errorRef.add(e);
                latch.countDown();
            }
        });

        boolean completed = latch.await(2, TimeUnit.SECONDS);
        assertTrue("Engine timed out", completed);
        if (!errorRef.isEmpty()) {
            fail("Engine failed with: " + errorRef.get(0).getMessage());
        }
        return resultHolder[0];
    }

    private List<Status> runEngineBlockingWithEngine(FeedRecipe recipe, FeedEngine engineUnderTest) throws InterruptedException {
        CountDownLatch latch = new CountDownLatch(1);
        final List<Status> resultRef = new ArrayList<>();
        final List<Exception> errorRef = new ArrayList<>();

        engineUnderTest.processFeed(recipe, new FeedEngine.FeedEngineCallback() {
            @Override
            public void onStageComplete(FeedEngine.Stage stage, List<Status> intermediate) {}

            @Override
            public void onCompleteWithResult(FeedResult result) {
                resultRef.addAll(result.items);
                latch.countDown();
            }

            @Override
            public void onError(Exception e) {
                errorRef.add(e);
                latch.countDown();
            }
        });

        boolean completed = latch.await(2, TimeUnit.SECONDS);
        assertTrue("Engine timed out", completed);
        if (!errorRef.isEmpty()) {
            fail("Engine failed with: " + errorRef.get(0).getMessage());
        }
        return resultRef;
    }

    private static class TestableFeedEngine extends FeedEngineImpl {
        private final List<Status> mockPantryData;

        public TestableFeedEngine(String accountID, List<Status> mockPantryData) {
            super(accountID);
            this.mockPantryData = mockPantryData;
        }

        @Override
        protected SimpleSentimentAnalyzer createSentimentAnalyzer() {
            return new SimpleSentimentAnalyzer() {
                @Override
                public double analyzeSentiment(Status status) {
                    if (status == null)
                        return 0.0;
                    Status contentStatus = status.reblog != null ? status.reblog : status;
                    String text = contentStatus.getStrippedText();
                    return analyzeSentiment(text, contentStatus.language);
                }

                @Override
                public double analyzeSentiment(String text, String language) {
                    if (text == null || text.isEmpty())
                        return 0.0;
                    String lower = text.toLowerCase();
                    int positive = 0;
                    int negative = 0;

                    if (lower.contains("best"))
                        positive++;
                    if (lower.contains("great"))
                        positive++;
                    if (lower.contains("love"))
                        positive++;
                    if (lower.contains("good"))
                        positive++;
                    if (lower.contains("happy"))
                        positive++;

                    if (lower.contains("hate"))
                        negative++;
                    if (lower.contains("worst"))
                        negative++;
                    if (lower.contains("bad"))
                        negative++;
                    if (lower.contains("terrible"))
                        negative++;
                    if (lower.contains("awful"))
                        negative++;

                    if (positive == 0 && negative == 0)
                        return 0.0;
                    return (double) (positive - negative) / (positive + negative);
                }
            };
        }

        @Override
        protected NetworkReachCalculator createNetworkReachCalculator(String accountID) {
            return new TestableNetworkReachCalculator(accountID);
        }

        @Override
        protected FeedDecisionLogger createLogger(String recipeId) {
            return new TestableFeedDecisionLogger(recipeId);
        }

        @Override
        protected List<Status> fetchPantry(FeedRecipe.PantryConfig config, FeedRecipe.KitchenConfig kitchenConfig, String maxId, int count,
                FeedDecisionLogger logger, AtomicBoolean taskCancelled, Integer timeWindowMaxPages) throws InterruptedException {
            if (maxId == null && config.timeWindowHours != null
                    && ("federated".equals(config.scope) || "local".equals(config.scope))) {
                return super.fetchPantry(config, kitchenConfig, maxId, count, logger, taskCancelled, timeWindowMaxPages);
            }
            return new ArrayList<>(mockPantryData);
        }

        @Override
        protected java.util.concurrent.Future<TrendAnalyzer.ServerTrendContext> startServerTrendFetch(
                FeedRecipe.KitchenConfig config) {
            return java.util.concurrent.CompletableFuture.completedFuture(
                    new TrendAnalyzer.ServerTrendContext(Collections.emptySet(), Collections.emptySet()));
        }

        @Override
        protected void postToUi(Runnable runnable) {
            runnable.run();
        }

        @Override
        protected Handler createUiHandler() {
            return null;
        }

        @Override
        public void initPreload() {}

        @Override
        protected void logWithTrace(String message) {
            System.out.println("FEED_TRACE: " + message);
        }

        @Override
        protected void logDebug(String message) {
            System.out.println("FEED_DEBUG: " + message);
        }

        @Override
        protected void logError(String message, Throwable t) {
            System.err.println("FEED_ERROR: " + message);
            t.printStackTrace();
        }

        @Override
        protected void logWarning(String message) {
            System.out.println("FEED_WARNING: " + message);
        }
    }

    private static class FederatedTimeWindowTestEngine extends TestableFeedEngine {
        private final List<List<Status>> mockPages;
        private final java.util.concurrent.atomic.AtomicInteger pageFetchCount;

        FederatedTimeWindowTestEngine(String accountID, List<Status> mockPantryData,
                List<List<Status>> mockPages, java.util.concurrent.atomic.AtomicInteger pageFetchCount) {
            super(accountID, mockPantryData);
            this.mockPages = mockPages;
            this.pageFetchCount = pageFetchCount;
        }

        @Override
        protected void fetchOnePublicTimelinePage(FeedRecipe.PantryConfig config, String maxId, int pageSize,
                String sinceId, me.grishka.appkit.api.Callback<List<Status>> callback) {
            int idx = pageFetchCount.getAndIncrement();
            if (idx < mockPages.size()) {
                callback.onSuccess(new ArrayList<>(mockPages.get(idx)));
            } else {
                callback.onSuccess(Collections.emptyList());
            }
        }
    }

    private static class RetryFederatedTimeWindowTestEngine extends TestableFeedEngine {
        private final List<Status> pageItems;
        private final java.util.concurrent.atomic.AtomicInteger rateLimitedAttempts = new java.util.concurrent.atomic.AtomicInteger(0);

        RetryFederatedTimeWindowTestEngine(String accountID, List<Status> mockPantryData, List<Status> pageItems) {
            super(accountID, mockPantryData);
            this.pageItems = pageItems;
        }

        @Override
        protected void fetchOnePublicTimelinePage(FeedRecipe.PantryConfig config, String maxId, int pageSize,
                String sinceId, me.grishka.appkit.api.Callback<List<Status>> callback) {
            int attempt = rateLimitedAttempts.incrementAndGet();
            if (attempt == 1) {
                callback.onError(new MastodonErrorResponse("rate limited", 429, null));
                return;
            }
            callback.onSuccess(new ArrayList<>(pageItems));
        }
    }

    private static class RefreshModeTestEngine extends TestableFeedEngine {
        private final AtomicBoolean fetchPantryCalled = new AtomicBoolean(false);
        private final AtomicBoolean fetchPantryNewerCalled = new AtomicBoolean(false);

        RefreshModeTestEngine(String accountID, List<Status> mockPantryData) {
            super(accountID, mockPantryData);
        }

        @Override
        protected List<Status> fetchPantry(FeedRecipe.PantryConfig config, FeedRecipe.KitchenConfig kitchenConfig, String maxId,
                int count, FeedDecisionLogger logger, AtomicBoolean taskCancelled, Integer timeWindowMaxPages)
                throws InterruptedException {
            fetchPantryCalled.set(true);
            return super.fetchPantry(config, kitchenConfig, maxId, count, logger, taskCancelled, timeWindowMaxPages);
        }

        @Override
        protected List<Status> fetchPantryNewer(FeedRecipe.PantryConfig config, String sinceId, int count,
                FeedDecisionLogger logger, AtomicBoolean taskCancelled) {
            fetchPantryNewerCalled.set(true);
            List<Status> newer = new ArrayList<>();
            newer.add(createStaticStatus("newer_1"));
            return newer;
        }

        private Status createStaticStatus(String id) {
            Status s = new TestableStatus();
            s.id = id;
            s.content = "new content";
            s.createdAt = Instant.now();
            s.account = new Account();
            s.account.id = "author_" + id;
            s.account.username = "author_" + id;
            s.mediaAttachments = new ArrayList<>();
            s.tags = new ArrayList<>();
            return s;
        }
    }

    private static class TestableNetworkReachCalculator extends NetworkReachCalculator {
        public TestableNetworkReachCalculator(String accountID) {
            super(accountID);
        }

        @Override
        protected void resolveIdentityAndInitCache() {}

        @Override
        protected NetworkReachCache createCache(String accountID) {
            return null;
        }

        @Override
        public boolean isCacheReady() {
            return true;
        }

        @Override
        public boolean hasCacheData() {
            return true;
        }

        @Override
        public int calculateDegrees(String targetAccountId, int maxDegrees) {
            return 1;
        }

        @Override
        public CacheStatus getCacheStatus() {
            return new CacheStatus(true, true, 100);
        }

        @Override
        public void preloadFirstDegree() {}
    }

    private static class TestableFeedDecisionLogger extends FeedDecisionLogger {
        public TestableFeedDecisionLogger(String recipeId) {
            super(recipeId);
        }

        @Override
        protected void logDebug(String message) {
            System.out.println("LOGGER_DEBUG: " + message);
        }
    }

    private static class TestableStatus extends Status {
        @Override
        public String getStrippedText() {
            return content != null ? content : "";
        }

        @Override
        public boolean hasSpoiler() {
            return spoilerText != null && !spoilerText.isEmpty();
        }
    }

    private Status createStatus(String id, String content, int favs, int reblogs) {
        return createStatus(id, content, favs, reblogs, Instant.now());
    }

    private Status createStatus(String id, String content, int favs, int reblogs, Instant createdAt) {
        Status s = new TestableStatus();
        s.id = id;
        s.content = content;
        s.favouritesCount = favs;
        s.reblogsCount = reblogs;
        s.repliesCount = 0;
        s.createdAt = createdAt;
        s.account = new Account();
        s.account.id = "user_" + id;
        s.account.username = "user_" + id;
        s.mediaAttachments = new ArrayList<>();
        s.tags = new ArrayList<>();
        return s;
    }
}
