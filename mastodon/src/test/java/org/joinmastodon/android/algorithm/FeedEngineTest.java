package org.joinmastodon.android.algorithm;

import android.os.Handler;
import org.joinmastodon.android.model.Account;
import org.joinmastodon.android.model.FeedRecipe;
import org.joinmastodon.android.model.Status;
import org.junit.Before;
import org.junit.Test;

import java.time.Instant;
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
            // 1. Prepare ingredients (Dummy Data)
            mockNetworkData = new ArrayList<>();

            // Post 1: High engagement, "Linux" topic
            mockNetworkData.add(createStatus("1", "Linux is a kernel. Arch uses pacman.", 50, 20));

            // Post 2: Negative sentiment (to test Diet)
            mockNetworkData.add(createStatus("2", "I hate everything. This is the worst app ever.", 0, 0));

            // Post 3: Low engagement, "Coffee" topic
            mockNetworkData.add(createStatus("3", "Morning coffee is the best.", 5, 1));

            // Post 4: Neutral/Noise
            mockNetworkData.add(createStatus("4", "Just walking the dog.", 2, 0));

            // 2. Initialize the Engine Harness
            engine = new TestableFeedEngine("test_account", mockNetworkData);
        } catch (Throwable t) {
            t.printStackTrace();
            throw t;
        }
    }

    /**
     * TEST: Does the Diet stage filter negative posts?
     * TEST: Does the Kitchen stage sort by Score (Base Sort)?
     */
    @Test
    public void testPantryDietKitchenFlow() throws InterruptedException {
        // Setup Recipe
        FeedRecipe recipe = new FeedRecipe();
        recipe.id = "test_flow";
        recipe.pantry = new FeedRecipe.PantryConfig();
        recipe.pantry.scope = "home";

        recipe.diet = new FeedRecipe.DietConfig();
        recipe.diet.hardFilters = new FeedRecipe.DietConfig.HardFilters();
        recipe.diet.hardFilters.positiveOnly = true; // TARGET: Should kill Post #2

        recipe.kitchen = new FeedRecipe.KitchenConfig();
        recipe.kitchen.baseSort = "score"; // TARGET: Post #1 should be first

        // Execute
        List<Status> result = runEngineBlocking(recipe);

        // Assertions
        assertEquals("Should have 3 posts (4 input - 1 negative)", 3, result.size());

        boolean hasNegative = result.stream().anyMatch(s -> s.id.equals("2"));
        assertFalse("Negative post #2 should be filtered out by Diet", hasNegative);

        assertEquals("High score post #1 should be first", "1", result.get(0).id);
        assertEquals("Lowest score post #4 should be last", "4", result.get(result.size() - 1).id);
    }

    /**
     * TEST: Does the "More Like This" feature override the base score?
     */
    @Test
    public void testRelevanceSortingOverridesScore() throws InterruptedException {
        // Setup Recipe
        FeedRecipe recipe = new FeedRecipe();
        recipe.id = "focus_test";
        recipe.pantry = new FeedRecipe.PantryConfig();

        recipe.kitchen = new FeedRecipe.KitchenConfig();
        recipe.kitchen.baseSort = "score"; // Usually #1 would win
        // TARGET: User wants "Coffee" -> Post #3 should win, despite lower score than
        // #1
        recipe.kitchen.activeFocusKeywords = Arrays.asList("coffee", "morning", "best");

        // Execute
        List<Status> result = runEngineBlocking(recipe);

        // Assertions
        assertFalse("Result should not be empty", result.isEmpty());

        Status topPost = result.get(0);
        assertEquals("Coffee post #3 should be first due to Relevance", "3", topPost.id);

        // Debug output to prove it worked
        System.out.println("Top Post ID: " + topPost.id + " Content: " + topPost.content);
    }

    /**
     * TEST: Do Keyword Blocklists work?
     */
    @Test
    public void testKeywordBlocklist() throws InterruptedException {
        FeedRecipe recipe = new FeedRecipe();
        recipe.id = "block_test";
        recipe.pantry = new FeedRecipe.PantryConfig();

        recipe.diet = new FeedRecipe.DietConfig();
        recipe.diet.keywordBlocklist = Arrays.asList("dog"); // TARGET: Should kill Post #4

        // Execute
        List<Status> result = runEngineBlocking(recipe);

        // Assertions
        boolean hasDog = result.stream().anyMatch(s -> s.id.equals("4"));
        assertFalse("Post #4 containing 'dog' should be blocked", hasDog);
    }

    /**
     * TEST: Does clustering preserve posts outside the top 50?
     * TARGET: Create > 50 posts, enable clustering, ensure all are returned.
     */
    @Test
    public void testClusteringPreservesDroppedPosts() throws InterruptedException {
        // Setup Recipe
        FeedRecipe recipe = new FeedRecipe();
        recipe.id = "cluster_test";
        recipe.pantry = new FeedRecipe.PantryConfig();

        recipe.kitchen = new FeedRecipe.KitchenConfig();
        recipe.kitchen.modifiers = new ArrayList<>();
        FeedRecipe.KitchenConfig.Modifier mod = new FeedRecipe.KitchenConfig.Modifier();
        mod.type = "similarity_cluster";
        mod.clusterStrategy = "best_score";
        recipe.kitchen.modifiers.add(mod);

        // Create 60 posts (limit is 50)
        List<Status> manyPosts = new ArrayList<>();
        for (int i = 0; i < 60; i++) {
            // vary scores slightly
            manyPosts.add(createStatus(String.valueOf(i), "Post content " + i, 10 + i, 5));
        }
        mockNetworkData = manyPosts;
        engine = new TestableFeedEngine("test_account", mockNetworkData);

        // Execute
        List<Status> result = runEngineBlocking(recipe);

        // Assertions
        assertEquals("Should have all 60 posts", 60, result.size());

        // Use a set to verify all IDs are present
        java.util.Set<String> resultIds = new java.util.HashSet<>();
        for (Status s : result) {
            resultIds.add(s.id);
        }

        for (int i = 0; i < 60; i++) {
            assertTrue("Result should contain post " + i, resultIds.contains(String.valueOf(i)));
        }
    }

    // ============================================================================================
    // HELPER METHODS & HARNESS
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

        boolean completed = latch.await(2, TimeUnit.SECONDS);
        assertTrue("Engine timed out", completed);
        if (!errorRef.isEmpty()) {
            fail("Engine failed with: " + errorRef.get(0).getMessage());
        }
        return resultRef;
    }

    /**
     * The Test Harness.
     * Overrides the parts of FeedEngineImpl that touch Android or the Network.
     */
    private static class TestableFeedEngine extends FeedEngineImpl {
        private final List<Status> mockPantryData;

        public TestableFeedEngine(String accountID, List<Status> mockPantryData) {
            super(accountID);
            this.mockPantryData = mockPantryData;
        }

        @Override
        protected SimpleSentimentAnalyzer createSentimentAnalyzer() {
            // Return a mock analyzer that handles our test cases
            // Since android.util.JsonReader doesn't work in unit tests,
            // we use a simple mock based on keyword matching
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

                    // Simple keyword-based sentiment for tests
                    int positive = 0;
                    int negative = 0;

                    // Positive words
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

                    // Negative words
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

        // SEAM 1: Bypass Network Fetching
        @Override
        protected List<Status> fetchPantry(FeedRecipe.PantryConfig config, FeedRecipe.KitchenConfig kitchenConfig,
                String maxId, int count,
                FeedDecisionLogger logger, AtomicBoolean taskCancelled, boolean ignoreExtendedFetch) {
            // Return a COPY of the mock data so the engine can mutate the list freely
            return new ArrayList<>(mockPantryData);
        }

        // SEAM 2: Bypass Server Trends (Network)
        @Override
        protected java.util.concurrent.Future<TrendAnalyzer.ServerTrendContext> startServerTrendFetch(
                FeedRecipe.KitchenConfig config) {
            // Return empty trends
            return java.util.concurrent.CompletableFuture.completedFuture(
                    new TrendAnalyzer.ServerTrendContext(Collections.emptySet(), Collections.emptySet()));
        }

        // SEAM 3: Bypass Android UI Handler
        @Override
        protected void postToUi(Runnable runnable) {
            // Run synchronously on the current thread
            runnable.run();
        }

        // SEAM 4: Bypass Handler creation
        @Override
        protected Handler createUiHandler() {
            return null;
        }

        // Prevent Preload from hitting network
        @Override
        public void initPreload() {
            // Do nothing
        }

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

    private static class TestableNetworkReachCalculator extends NetworkReachCalculator {
        public TestableNetworkReachCalculator(String accountID) {
            super(accountID);
        }

        @Override
        protected void resolveIdentityAndInitCache() {
            // Do horizontal identity resolution instead of hitting AccountSessionManager
        }

        @Override
        protected NetworkReachCache createCache(String accountID) {
            return null; // Prevent crash by not creating the cache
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
        public CacheStatus getCacheStatus() {
            return new CacheStatus(true, true, 100);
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
        Status s = new TestableStatus();
        s.id = id;
        s.content = content;
        // FeedEngine uses stripped text for length checks, but TextProcessor handles
        // HTML.
        // For simple tests, raw text works if TextProcessor handles it.
        s.favouritesCount = favs;
        s.reblogsCount = reblogs;
        s.repliesCount = 0;
        s.createdAt = Instant.now();
        s.account = new Account();
        s.account.id = "user_" + id;
        s.account.username = "user_" + id;
        s.mediaAttachments = new ArrayList<>();
        s.tags = new ArrayList<>();
        return s;
    }
}
