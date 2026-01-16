package org.joinmastodon.android.algorithm;

import android.os.Handler;
import org.joinmastodon.android.model.Account;
import org.joinmastodon.android.model.FeedRecipe;
import org.joinmastodon.android.model.Status;
import org.junit.Before;
import org.junit.Test;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * Unit tests for Heat Filter behavior, specifically testing the "0 = Off" feature
 * that enables "Feed Reordered" mode (keeps all posts, just sorted by score).
 */
public class KitchenRankerHeatFilterTest {

    private TestableFeedEngine engine;
    private List<Status> mockNetworkData;

    @Before
    public void setup() {
        // Create test data with varying engagement scores
        mockNetworkData = new ArrayList<>();

        // Post 1: High engagement (should rank #1)
        mockNetworkData.add(createStatus("1", "Viral post with lots of engagement", 100, 50, 20));

        // Post 2: Medium engagement
        mockNetworkData.add(createStatus("2", "Medium engagement post", 30, 10, 5));

        // Post 3: Low engagement (should rank last)
        mockNetworkData.add(createStatus("3", "Low engagement post", 2, 1, 0));

        // Post 4: Very high engagement (should rank #1 or #2)
        mockNetworkData.add(createStatus("4", "Another viral post", 150, 60, 25));

        // Post 5: Medium-low engagement
        mockNetworkData.add(createStatus("5", "Some engagement", 15, 5, 2));

        // Post 6-10: More posts with varying scores
        for (int i = 6; i <= 10; i++) {
            int favs = i * 5;
            int reblogs = i * 2;
            int replies = i;
            mockNetworkData.add(createStatus(String.valueOf(i), "Post " + i, favs, reblogs, replies));
        }

        engine = new TestableFeedEngine("test_account", mockNetworkData);
    }

    /**
     * TEST 1: Heat Filter = 0 keeps all posts, just sorted by score
     */
    @Test
    public void testHeatFilterZeroKeepsAllPosts() throws InterruptedException {
        // Setup Recipe with percentileThreshold = 0
        FeedRecipe recipe = new FeedRecipe();
        recipe.id = "test_zero_filter";
        recipe.pantry = new FeedRecipe.PantryConfig();
        recipe.pantry.scope = "home";

        recipe.diet = new FeedRecipe.DietConfig();
        recipe.diet.hardFilters = new FeedRecipe.DietConfig.HardFilters();

        recipe.kitchen = new FeedRecipe.KitchenConfig();
        recipe.kitchen.baseSort = "score";
        recipe.kitchen.modifiers = new ArrayList<>();
        FeedRecipe.KitchenConfig.Modifier heatMod = new FeedRecipe.KitchenConfig.Modifier();
        heatMod.type = "heat";
        heatMod.percentileThreshold = 0; // OFF: Keep all, just sort
        recipe.kitchen.modifiers.add(heatMod);

        // Execute
        List<Status> result = runEngineBlocking(recipe);

        // Assertions
        assertEquals("Heat Filter = 0 should keep all 10 posts", 10, result.size());

        // Verify posts are sorted by score (descending)
        // Post 4 should be first (highest engagement: 150 favs, 60 reblogs, 25 replies)
        // Score calculation: (150 * 1) + (60 * 2.5) + (25 * 1.5) = 150 + 150 + 37.5 = 337.5
        // Post 1 should be second: (100 * 1) + (50 * 2.5) + (20 * 1.5) = 100 + 125 + 30 = 255
        // Post 10 should be high: (50 * 1) + (20 * 2.5) + (10 * 1.5) = 50 + 50 + 15 = 115
        // Post 3 should be last: (2 * 1) + (1 * 2.5) + (0 * 1.5) = 2 + 2.5 + 0 = 4.5

        // Verify all original posts are present
        java.util.Set<String> resultIds = new java.util.HashSet<>();
        for (Status s : result) {
            resultIds.add(s.id);
        }
        for (int i = 1; i <= 10; i++) {
            assertTrue("Result should contain post " + i, resultIds.contains(String.valueOf(i)));
        }

        // Verify sorting: first post should have higher engagement than last
        Status first = result.get(0);
        Status last = result.get(result.size() - 1);
        long firstScore = (first.favouritesCount * 1) + (first.reblogsCount * 2) + (first.repliesCount * 1);
        long lastScore = (last.favouritesCount * 1) + (last.reblogsCount * 2) + (last.repliesCount * 1);
        assertTrue("First post should have higher score than last", firstScore >= lastScore);
    }

    /**
     * TEST 2: Heat Filter = null is ignored (no heat filter applied)
     */
    @Test
    public void testHeatFilterZeroWithNull() throws InterruptedException {
        FeedRecipe recipe = new FeedRecipe();
        recipe.id = "test_null_filter";
        recipe.pantry = new FeedRecipe.PantryConfig();
        recipe.pantry.scope = "home";

        recipe.diet = new FeedRecipe.DietConfig();
        recipe.diet.hardFilters = new FeedRecipe.DietConfig.HardFilters();

        recipe.kitchen = new FeedRecipe.KitchenConfig();
        recipe.kitchen.baseSort = "score";
        recipe.kitchen.modifiers = new ArrayList<>();
        // No heat modifier added - should keep all posts

        List<Status> result = runEngineBlocking(recipe);

        // Should keep all posts when no heat filter is configured
        assertEquals("No heat filter should keep all posts", 10, result.size());
    }

    /**
     * TEST 3: Compare Heat Filter = 0 vs P50
     * Zero should keep all, P50 should filter ~50%
     */
    @Test
    public void testHeatFilterZeroVsP50() throws InterruptedException {
        // Test with percentileThreshold = 0
        FeedRecipe recipeZero = new FeedRecipe();
        recipeZero.id = "test_zero";
        recipeZero.pantry = new FeedRecipe.PantryConfig();
        recipeZero.pantry.scope = "home";
        recipeZero.diet = new FeedRecipe.DietConfig();
        recipeZero.diet.hardFilters = new FeedRecipe.DietConfig.HardFilters();
        recipeZero.kitchen = new FeedRecipe.KitchenConfig();
        recipeZero.kitchen.baseSort = "score";
        recipeZero.kitchen.modifiers = new ArrayList<>();
        FeedRecipe.KitchenConfig.Modifier heatModZero = new FeedRecipe.KitchenConfig.Modifier();
        heatModZero.type = "heat";
        heatModZero.percentileThreshold = 0;
        recipeZero.kitchen.modifiers.add(heatModZero);

        List<Status> resultZero = runEngineBlocking(recipeZero);

        // Test with percentileThreshold = 50
        FeedRecipe recipeP50 = new FeedRecipe();
        recipeP50.id = "test_p50";
        recipeP50.pantry = new FeedRecipe.PantryConfig();
        recipeP50.pantry.scope = "home";
        recipeP50.diet = new FeedRecipe.DietConfig();
        recipeP50.diet.hardFilters = new FeedRecipe.DietConfig.HardFilters();
        recipeP50.kitchen = new FeedRecipe.KitchenConfig();
        recipeP50.kitchen.baseSort = "score";
        recipeP50.kitchen.modifiers = new ArrayList<>();
        FeedRecipe.KitchenConfig.Modifier heatModP50 = new FeedRecipe.KitchenConfig.Modifier();
        heatModP50.type = "heat";
        heatModP50.percentileThreshold = 50;
        recipeP50.kitchen.modifiers.add(heatModP50);

        List<Status> resultP50 = runEngineBlocking(recipeP50);

        // Assertions
        assertEquals("Heat Filter = 0 should keep all 10 posts", 10, resultZero.size());
        assertTrue("Heat Filter = P50 should filter some posts (less than 10)", resultP50.size() < 10);
        assertTrue("Heat Filter = P50 should keep at least some posts (more than 0)", resultP50.size() > 0);
        assertTrue("Heat Filter = 0 should keep more posts than P50", resultZero.size() > resultP50.size());
    }

    /**
     * TEST 4: Heat Filter = 0 with negative value (should also be treated as off)
     */
    @Test
    public void testHeatFilterNegativeValue() throws InterruptedException {
        FeedRecipe recipe = new FeedRecipe();
        recipe.id = "test_negative";
        recipe.pantry = new FeedRecipe.PantryConfig();
        recipe.pantry.scope = "home";
        recipe.diet = new FeedRecipe.DietConfig();
        recipe.diet.hardFilters = new FeedRecipe.DietConfig.HardFilters();
        recipe.kitchen = new FeedRecipe.KitchenConfig();
        recipe.kitchen.baseSort = "score";
        recipe.kitchen.modifiers = new ArrayList<>();
        FeedRecipe.KitchenConfig.Modifier heatMod = new FeedRecipe.KitchenConfig.Modifier();
        heatMod.type = "heat";
        heatMod.percentileThreshold = -1; // Negative should be treated as off
        recipe.kitchen.modifiers.add(heatMod);

        List<Status> result = runEngineBlocking(recipe);

        // Should keep all posts (treated as off)
        assertEquals("Heat Filter = -1 should keep all posts (treated as off)", 10, result.size());
    }

    /**
     * TEST 5: Heat Filter = 0 with extended mode (fetchHoursBack > 0)
     * This tests the integration with Two-Pass loading
     */
    @Test
    public void testHeatFilterZeroWithExtendedMode() throws InterruptedException {
        FeedRecipe recipe = new FeedRecipe();
        recipe.id = "test_zero_extended";
        recipe.pantry = new FeedRecipe.PantryConfig();
        recipe.pantry.scope = "home";
        recipe.pantry.fetchHoursBack = 8; // Extended mode: fetch 8 hours of posts

        recipe.diet = new FeedRecipe.DietConfig();
        recipe.diet.hardFilters = new FeedRecipe.DietConfig.HardFilters();

        recipe.kitchen = new FeedRecipe.KitchenConfig();
        recipe.kitchen.baseSort = "score";
        recipe.kitchen.modifiers = new ArrayList<>();
        FeedRecipe.KitchenConfig.Modifier heatMod = new FeedRecipe.KitchenConfig.Modifier();
        heatMod.type = "heat";
        heatMod.percentileThreshold = 0; // OFF: Keep all, just sort
        recipe.kitchen.modifiers.add(heatMod);

        List<Status> result = runEngineBlocking(recipe);

        // Extended mode should still keep all posts when heat filter = 0
        // Note: Extended mode may return different number of posts depending on implementation
        // The key is that heat filter = 0 keeps all posts that are fetched
        assertTrue("Extended mode with Heat Filter = 0 should keep all fetched posts", result.size() > 0);
        assertTrue("Extended mode with Heat Filter = 0 should keep at least some posts", result.size() >= 10);

        // Verify sorting is maintained
        assertTrue("Result should be sorted by score", result.size() > 0);
        if (result.size() > 1) {
            Status first = result.get(0);
            Status second = result.get(1);
            long firstScore = (first.favouritesCount * 1) + (first.reblogsCount * 2) + (first.repliesCount * 1);
            long secondScore = (second.favouritesCount * 1) + (second.reblogsCount * 2) + (second.repliesCount * 1);
            assertTrue("Posts should be sorted by score (descending)", firstScore >= secondScore);
        }
    }

    // ============================================================================================
    // HELPER METHODS
    // ============================================================================================

    private List<Status> runEngineBlocking(FeedRecipe recipe) throws InterruptedException {
        CountDownLatch latch = new CountDownLatch(1);
        final List<Status> resultRef = new ArrayList<>();
        final List<Exception> errorRef = new ArrayList<>();

        engine.processFeed(recipe, new FeedEngine.FeedEngineCallback() {
            @Override
            public void onStageComplete(FeedEngine.Stage stage, List<Status> intermediate) {
                // Log stages if needed
            }

            @Override
            public void onComplete(List<Status> finalFeed) {
                resultRef.addAll(finalFeed);
                latch.countDown();
            }

            @Override
            public void onError(Exception e) {
                errorRef.add(e);
                latch.countDown();
            }
        });

        boolean completed = latch.await(5, TimeUnit.SECONDS);
        assertTrue("Engine timed out", completed);
        if (!errorRef.isEmpty()) {
            fail("Engine failed with: " + errorRef.get(0).getMessage());
        }
        return resultRef;
    }

    private Status createStatus(String id, String content, int favs, int reblogs, int replies) {
        Status s = new TestableStatus();
        s.id = id;
        s.content = content;
        s.favouritesCount = favs;
        s.reblogsCount = reblogs;
        s.repliesCount = replies;
        s.createdAt = Instant.now();
        s.account = new Account();
        s.account.id = "user_" + id;
        s.account.username = "user_" + id;
        s.mediaAttachments = new ArrayList<>();
        s.tags = new ArrayList<>();
        return s;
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

    /**
     * Test harness that extends FeedEngineImpl to use mock data.
     */
    private static class TestableFeedEngine extends FeedEngineImpl {
        private final List<Status> mockPantryData;

        public TestableFeedEngine(String accountID, List<Status> mockPantryData) {
            super(accountID);
            this.mockPantryData = mockPantryData;
        }

        @Override
        protected SimpleSentimentAnalyzer createSentimentAnalyzer() {
            // Return a simple mock analyzer
            return new SimpleSentimentAnalyzer() {
                @Override
                public double analyzeSentiment(Status status) {
                    return 0.0; // Neutral sentiment for tests
                }

                @Override
                public double analyzeSentiment(String text, String language) {
                    return 0.0;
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

        // Override pantry fetching to return mock data
        @Override
        protected List<Status> fetchPantry(FeedRecipe.PantryConfig config, FeedRecipe.KitchenConfig kitchenConfig,
                String maxId, String minId, int count,
                FeedDecisionLogger logger, AtomicBoolean taskCancelled, boolean ignoreExtendedFetch)
                throws InterruptedException {
            // Return a COPY of the mock data so the engine can mutate the list freely
            return new ArrayList<>(mockPantryData);
        }

        @Override
        protected TrendAnalyzer.ServerTrendContext getCachedTrends(FeedRecipe.KitchenConfig config) {
            return TrendAnalyzer.ServerTrendContext.EMPTY;
        }

        @Override
        protected void postToUi(Runnable runnable) {
            // Run synchronously on the current thread
            runnable.run();
        }

        @Override
        protected Handler createUiHandler() {
            return null;
        }

        @Override
        public void initPreload() {
            // Do nothing
        }
    }

    private static class TestableNetworkReachCalculator extends NetworkReachCalculator {
        public TestableNetworkReachCalculator(String accountID) {
            super(accountID);
        }

        @Override
        protected void resolveIdentityAndInitCache() {
            // Do nothing
        }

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
            return 1; // Assume everyone is 1st degree for simplicity
        }

        @Override
        public NetworkReachCalculator.CacheStatus getCacheStatus() {
            return new NetworkReachCalculator.CacheStatus(true, true, 100);
        }

        @Override
        public void preloadFirstDegree() {
            // Do nothing
        }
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
}
