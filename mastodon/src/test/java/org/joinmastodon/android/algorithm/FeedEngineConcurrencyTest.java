package org.joinmastodon.android.algorithm;

import org.joinmastodon.android.model.FeedRecipe;
import org.joinmastodon.android.model.Status;
import org.junit.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.Assert.assertTrue;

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

    private static class TestableFeedEngine extends FeedEngineImpl {
        public TestableFeedEngine(String accountID) {
            super(accountID);
        }

        @Override
        protected List<Status> fetchPantry(FeedRecipe.PantryConfig config, FeedRecipe.KitchenConfig kitchenConfig, String maxId, int count,
                FeedDecisionLogger logger, AtomicBoolean taskCancelled) throws InterruptedException {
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
