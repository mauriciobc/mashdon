package org.joinmastodon.android.algorithm;

import android.os.Handler;
import org.joinmastodon.android.model.Account;
import org.joinmastodon.android.model.FeedRecipe;
import org.joinmastodon.android.model.Status;
import org.junit.Before;
import org.junit.Test;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * Unit tests for Cohort Normalization behavior.
 */
public class KitchenRankerCohortTest {

    private TestableFeedEngine engine;
    private List<Status> mockNetworkData;

    @Before
    public void setup() {
        mockNetworkData = new ArrayList<>();
        engine = new TestableFeedEngine("test_account", mockNetworkData);
    }

    /**
     * TEST 1: Cohort Normalization DISABLED
     * Verify standard behavior where older posts with high engagement dominate new
     * posts with low engagement.
     */
    @Test
    public void testCohortNormalizationDisabled() throws InterruptedException {
        mockNetworkData.clear();
        Instant now = Instant.now();

        // Old viral post (12h ago, 1000 favs)
        mockNetworkData.add(createStatus("old_viral", "Old Viral", 1000, 500, 100, now.minus(12, ChronoUnit.HOURS)));

        // New promising post (1h ago, 10 favs)
        // With standard scoring, 1000 favs usually beats 10 favs even with time decay
        mockNetworkData.add(createStatus("new_promising", "New Promising", 10, 5, 2, now.minus(1, ChronoUnit.HOURS)));

        FeedRecipe recipe = new FeedRecipe();
        recipe.id = "test_disabled";
        recipe.pantry = new FeedRecipe.PantryConfig();
        recipe.pantry.scope = "home";
        recipe.diet = new FeedRecipe.DietConfig();
        recipe.diet.hardFilters = new FeedRecipe.DietConfig.HardFilters();
        recipe.kitchen = new FeedRecipe.KitchenConfig();
        recipe.kitchen.baseSort = "score";
        recipe.kitchen.modifiers = new ArrayList<>();
        // No cohort modifier

        List<Status> result = runEngineBlocking(recipe);

        // Expect Old Viral to be first because 1000 interaction is huge compared to 10
        assertEquals("old_viral", result.get(0).id);
    }

    /**
     * TEST 2: Cohort Normalization ENABLED
     * Verify that a "good for its age" new post can compete with a "good for its
     * age" old post.
     */
    @Test
    public void testCohortNormalizationEnabled() throws InterruptedException {
        mockNetworkData.clear();
        Instant now = Instant.now();

        // Cohort 3 (12h+):
        // Create a background noise of posts to establish mean/stdDev for this cohort
        // Mean ~50, StdDev small
        for (int i = 0; i < 10; i++) {
            mockNetworkData.add(createStatus("noise_old_" + i, "Noise", 50, 0, 0, now.minus(13, ChronoUnit.HOURS)));
        }
        // Old Viral: 100 favs (Z-score ~ +2 sigmas if stdDev is small? No, if all are
        // 50, stdDev is ~0->1. So 100 is +50 sigma!)
        // Let's make it more realistic.
        // Old post with 100 favs.
        // Background is 50. So Z = (100-50)/1 = 50.
        mockNetworkData.add(createStatus("old_good", "Old Good", 100, 0, 0, now.minus(13, ChronoUnit.HOURS)));

        // Cohort 0 (0-2h):
        // Background noise: 0 favs (typical for new posts)
        for (int i = 0; i < 10; i++) {
            mockNetworkData.add(createStatus("noise_new_" + i, "Noise", 0, 0, 0, now.minus(30, ChronoUnit.MINUTES)));
        }
        // New Promising: 5 favs.
        // Background is 0. StdDev ~ 0->1.
        // Z = (5-0)/1 = 5.

        // Wait, if Z=50 (Old) vs Z=5 (New), Old still wins.
        // I need to adjust the values so New wins or is competitive.
        // Let's make Old just "Average" for its cohort.
        // Cohort 3: Mean=100. Status=100. Z=0.

        mockNetworkData.clear();
        // Cohort 3 (12h+): High engagement baseline
        for (int i = 0; i < 5; i++)
            mockNetworkData.add(createStatus("c3_noise_" + i, "", 1000, 0, 0, now.minus(13, ChronoUnit.HOURS)));
        // Target Old: 1000 favs (Average for this cohort). Z=0.
        mockNetworkData.add(createStatus("target_old", "Old Average", 1000, 0, 0, now.minus(13, ChronoUnit.HOURS)));

        // Cohort 0 (0-2h): Low engagement baseline
        for (int i = 0; i < 5; i++)
            mockNetworkData.add(createStatus("c0_noise_" + i, "", 0, 0, 0, now.minus(1, ChronoUnit.HOURS)));
        // Target New: 10 favs (Above average for this cohort). Z > 0 (roughly 10).
        mockNetworkData.add(createStatus("target_new", "New Star", 10, 0, 0, now.minus(1, ChronoUnit.HOURS)));

        FeedRecipe recipe = new FeedRecipe();
        recipe.id = "test_enabled";
        recipe.pantry = new FeedRecipe.PantryConfig();
        recipe.kitchen = new FeedRecipe.KitchenConfig();
        recipe.kitchen.baseSort = "score";
        recipe.kitchen.modifiers = new ArrayList<>();

        FeedRecipe.KitchenConfig.Modifier cohortMod = new FeedRecipe.KitchenConfig.Modifier();
        cohortMod.type = "cohort_normalization"; // or whatever type we settled on. Logic checks field.
        cohortMod.cohortNormalization = true;
        recipe.kitchen.modifiers.add(cohortMod);

        List<Status> result = runEngineBlocking(recipe);

        // With Z-score:
        // Old: Z ~ 0.
        // New: Z ~ (10 - 0)/1 = 10.
        // New should beat Old.

        assertTrue("Result should not be empty", !result.isEmpty());
        // Find ranks
        int rankNew = -1;
        int rankOld = -1;
        for (int i = 0; i < result.size(); i++) {
            if (result.get(i).id.equals("target_new"))
                rankNew = i;
            if (result.get(i).id.equals("target_old"))
                rankOld = i;
        }

        // Verify New ranked higher (lower index) than Old
        assertTrue("New post (Z>0) should rank higher than Old post (Z=0) despite fewer raw favs. New=" + rankNew
                + ", Old=" + rankOld, rankNew < rankOld);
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

    private Status createStatus(String id, String content, int favs, int reblogs, int replies, Instant createdAt) {
        Status s = new TestableStatus();
        s.id = id;
        s.content = content;
        s.favouritesCount = favs;
        s.reblogsCount = reblogs;
        s.repliesCount = replies;
        s.createdAt = createdAt;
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
                    return 0.0;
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
            return new FeedDecisionLogger(recipeId) {
                @Override
                protected void logDebug(String message) {
                }
            };
        }

        @Override
        protected List<Status> fetchPantry(FeedRecipe.PantryConfig config, FeedRecipe.KitchenConfig kitchenConfig,
                String maxId, String minId, int count,
                FeedDecisionLogger logger, AtomicBoolean taskCancelled, boolean ignoreExtendedFetch)
                throws InterruptedException {
            return new ArrayList<>(mockPantryData);
        }

        @Override
        protected TrendAnalyzer.ServerTrendContext getCachedTrends(FeedRecipe.KitchenConfig config) {
            return TrendAnalyzer.ServerTrendContext.EMPTY;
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
        public void initPreload() {
        }
    }

    private static class TestableNetworkReachCalculator extends NetworkReachCalculator {
        public TestableNetworkReachCalculator(String accountID) {
            super(accountID);
        }

        @Override
        protected void resolveIdentityAndInitCache() {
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
            return 1;
        }

        @Override
        public NetworkReachCalculator.CacheStatus getCacheStatus() {
            return new NetworkReachCalculator.CacheStatus(true, true, 100);
        }

        @Override
        public void preloadFirstDegree() {
        }
    }
}
