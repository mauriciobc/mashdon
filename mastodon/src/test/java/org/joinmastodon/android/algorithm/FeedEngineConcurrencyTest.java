package org.joinmastodon.android.algorithm;

import org.joinmastodon.android.model.FeedRecipe;
import org.joinmastodon.android.model.Status;
import org.joinmastodon.android.algorithm.FeedEngine.Stage;
import org.junit.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

public class FeedEngineConcurrencyTest {

    @Test
    public void testSequentialProcessFeedCancelsPrevious() throws InterruptedException {
        // This test verifies that calling processFeed twice in a row cancels the first
        // one
        TestableFeedEngine engine = new TestableFeedEngine("test_account");

        FeedRecipe recipe = new FeedRecipe();
        recipe.id = "test_recipe";
        recipe.pantry = new FeedRecipe.PantryConfig();
        recipe.pantry.scope = "home";

        final AtomicBoolean firstTaskCompleted = new AtomicBoolean(false);
        final AtomicBoolean secondTaskCompleted = new AtomicBoolean(false);
        CountDownLatch latch = new CountDownLatch(1);

        // Start first task
        engine.processFeed(recipe, new FeedEngine.FeedEngineCallback() {
            @Override
            public void onStageComplete(FeedEngine.Stage stage, List<Status> intermediate) {
            }

            @Override
            public void onComplete(List<Status> finalFeed) {
                firstTaskCompleted.set(true);
            }

            @Override
            public void onCompleteWithResult(FeedResult result) {
                onComplete(result.items);
            }

            @Override
            public void onError(Exception e) {
            }
        });

        // Immediately start second task
        engine.processFeed(recipe, new FeedEngine.FeedEngineCallback() {
            @Override
            public void onStageComplete(FeedEngine.Stage stage, List<Status> intermediate) {
            }

            @Override
            public void onComplete(List<Status> finalFeed) {
                secondTaskCompleted.set(true);
                latch.countDown();
            }

            @Override
            public void onCompleteWithResult(FeedResult result) {
                onComplete(result.items);
            }

            @Override
            public void onError(Exception e) {
            }
        });

        latch.await(2, TimeUnit.SECONDS);

        assertTrue("Second task should complete", secondTaskCompleted.get());
        assertTrue("First task should NOT have completed (it was cancelled)", !firstTaskCompleted.get());

        engine.shutdown();
    }

    @Test
    public void testConcurrentProcessFeedClaimsSingleSlot() throws InterruptedException {
        TestableFeedEngine engine = new TestableFeedEngine("test_account");
        FeedRecipe recipe = createSimpleRecipe();

        final CountDownLatch startLatch = new CountDownLatch(1);
        final CountDownLatch completeLatch = new CountDownLatch(1);
        final AtomicInteger taskCount = new AtomicInteger(0);

        Runnable concurrentTask = () -> {
            try {
                startLatch.await();
                engine.processFeed(recipe, new FeedEngine.FeedEngineCallback() {
                    @Override
                    public void onStageComplete(Stage stage, List<Status> intermediate) {}

                    @Override
                    public void onComplete(List<Status> finalFeed) {
                        taskCount.incrementAndGet();
                        completeLatch.countDown();
                    }

                    @Override
                    public void onCompleteWithResult(FeedResult result) {
                        onComplete(result.items);
                    }

                    @Override
                    public void onError(Exception e) {}
                });
            } catch (Exception e) {
                fail("Unexpected exception: " + e.getMessage());
            }
        };

        ExecutorService executor = Executors.newFixedThreadPool(5);
        for (int i = 0; i < 5; i++) {
            executor.submit(concurrentTask);
        }

        startLatch.countDown();

        assertTrue("Tasks should complete within 5 seconds", completeLatch.await(5, TimeUnit.SECONDS));
        assertEquals("Exactly ONE task should complete", 1, taskCount.get());

        executor.shutdown();
        engine.shutdown();
    }

    @Test
    public void testRapidSequentialProcessFeedCancelsPrevious() {
        TestableFeedEngine engine = new TestableFeedEngine("test_account");
        FeedRecipe recipe = createSimpleRecipe();

        final AtomicInteger completionCount = new AtomicInteger(0);

        for (int i = 0; i < 10; i++) {
            engine.processFeed(recipe, new FeedEngine.FeedEngineCallback() {
                @Override
                public void onStageComplete(Stage stage, List<Status> intermediate) {}

                @Override
                public void onComplete(List<Status> finalFeed) {
                    completionCount.incrementAndGet();
                }

                @Override
                public void onCompleteWithResult(FeedResult result) {
                    onComplete(result.items);
                }

                @Override
                public void onError(Exception e) {}
            });
        }

        try {
            Thread.sleep(2000);
        } catch (InterruptedException e) {
            fail("Test interrupted");
        }

        assertEquals("Exactly ONE task should complete", 1, completionCount.get());
        engine.shutdown();
    }

    private FeedRecipe createSimpleRecipe() {
        FeedRecipe recipe = new FeedRecipe();
        recipe.id = "test_recipe";
        recipe.pantry = new FeedRecipe.PantryConfig();
        recipe.pantry.scope = "home";
        recipe.diet = new FeedRecipe.DietConfig();
        recipe.kitchen = new FeedRecipe.KitchenConfig();
        return recipe;
    }

    private static class TestableFeedEngine extends FeedEngineImpl {
        public TestableFeedEngine(String accountID) {
            super(accountID);
        }

        @Override
        protected List<Status> fetchPantry(FeedRecipe.PantryConfig config, FeedRecipe.KitchenConfig kitchenConfig, String maxId, int count,
                FeedDecisionLogger logger, AtomicBoolean taskCancelled, boolean ignoreExtendedFetch) throws InterruptedException {
            // Simulate some work
            Thread.sleep(100);
            if (taskCancelled.get()) {
                throw new InterruptedException("Cancelled");
            }
            return new ArrayList<>();
        }

        @Override
        protected Future<TrendAnalyzer.ServerTrendContext> startServerTrendFetch(FeedRecipe.KitchenConfig config) {
            return java.util.concurrent.CompletableFuture.completedFuture(TrendAnalyzer.ServerTrendContext.EMPTY);
        }

        @Override
        protected void postToUi(Runnable runnable) {
            runnable.run();
        }

        @Override
        protected android.os.Handler createUiHandler() {
            return null;
        }

        @Override
        public void initPreload() {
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
            return new NetworkReachCalculator(accountID) {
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
            };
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
        protected SynonymDatabase createSynonymDatabase() {
            return new SynonymDatabase() {
                @Override
                public void loadFromResources(android.content.Context context) {
                }

                @Override
                public void loadFromResources(android.content.Context context, int resourceId) {
                }
            };
        }

        @Override
        protected void logWithTrace(String message) {
        }

        @Override
        protected void logDebug(String message) {
        }

        @Override
        protected void logError(String message, Throwable t) {
        }

        @Override
        protected void logWarning(String message) {
        }
    }
}
