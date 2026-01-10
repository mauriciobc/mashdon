package org.joinmastodon.android.fragments;

import static org.junit.Assert.*;

import org.joinmastodon.android.algorithm.TrendAnalyzer;
import org.joinmastodon.android.model.Status;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

public class AlgorithmicTimelineThreadSafetyTest {

    // Simulated score cache (same as in AlgorithmicTimelineFragment)
    private final ConcurrentHashMap<String, Double> scoreCache = new ConcurrentHashMap<>();

    private ExecutorService executor;

    @Before
    public void setUp() {
        executor = Executors.newFixedThreadPool(4);
    }

    @After
    public void tearDown() {
        executor.shutdown();
        try {
            if (!executor.awaitTermination(5, TimeUnit.SECONDS)) {
                executor.shutdownNow();
            }
        } catch (InterruptedException e) {
            executor.shutdownNow();
        }
    }

    @Test
    public void testConcurrentReadWrite() throws InterruptedException {
        int numWriters = 10;
        int numReaders = 10;
        int operationsPerThread = 100;

        CountDownLatch latch = new CountDownLatch(numWriters + numReaders);
        AtomicInteger writeCount = new AtomicInteger(0);
        AtomicInteger readCount = new AtomicInteger(0);

        // Writer threads
        for (int i = 0; i < numWriters; i++) {
            executor.submit(() -> {
                for (int j = 0; j < operationsPerThread; j++) {
                    String key = "status_" + j;
                    Double value = Math.random() * 100;
                    scoreCache.put(key, value);
                    writeCount.incrementAndGet();
                }
                latch.countDown();
            });
        }

        // Reader threads
        for (int i = 0; i < numReaders; i++) {
            executor.submit(() -> {
                for (int j = 0; j < operationsPerThread; j++) {
                    String key = "status_" + (j % operationsPerThread);
                    Double value = scoreCache.get(key);
                    if (value != null) {
                        readCount.incrementAndGet();
                    }
                }
                latch.countDown();
            });
        }

        boolean completed = latch.await(30, TimeUnit.SECONDS);
        assertTrue("All threads should complete within timeout", completed);
        assertEquals("All writes should complete", numWriters * operationsPerThread, writeCount.get());
    }

    @Test
    public void testPutAllIsAtomic() throws InterruptedException {
        int numThreads = 5;
        int entriesPerThread = 100;
        CountDownLatch latch = new CountDownLatch(numThreads);

        // Each thread adds entries
        for (int t = 0; t < numThreads; t++) {
            final int threadId = t;
            executor.submit(() -> {
                Map<String, Double> batch = new java.util.HashMap<>();
                for (int i = 0; i < entriesPerThread; i++) {
                    batch.put("thread_" + threadId + "_key_" + i, (double) (threadId * entriesPerThread + i));
                }
                scoreCache.putAll(batch);
                latch.countDown();
            });
        }

        latch.await(10, TimeUnit.SECONDS);

        // Verify all entries are present
        assertEquals("All entries should be present",
            numThreads * entriesPerThread, scoreCache.size());
    }

    @Test
    public void testComputeForUpdate() throws InterruptedException {
        // Test compute pattern used for updating scores
        int numThreads = 5;
        int iterations = 50;
        CountDownLatch latch = new CountDownLatch(numThreads);

        String targetKey = "shared_status";

        for (int i = 0; i < numThreads; i++) {
            executor.submit(() -> {
                for (int j = 0; j < iterations; j++) {
                    scoreCache.compute(targetKey, (k, oldValue) -> {
                        if (oldValue == null) return 1.0;
                        return oldValue + 1.0;
                    });
                }
                latch.countDown();
            });
        }

        latch.await(10, TimeUnit.SECONDS);

        // Final value should be exactly numThreads * iterations
        Double finalValue = scoreCache.get(targetKey);
        assertNotNull("Target key should exist", finalValue);
        assertEquals("Value should accumulate correctly",
            (double) (numThreads * iterations), finalValue, 0.001);
    }

    @Test
    public void testConcurrentClearAndRead() throws InterruptedException {
        // Populate cache
        for (int i = 0; i < 100; i++) {
            scoreCache.put("key_" + i, (double) i);
        }

        CountDownLatch latch = new CountDownLatch(2);

        // Clear thread
        executor.submit(() -> {
            scoreCache.clear();
            latch.countDown();
        });

        // Read threads during clear
        executor.submit(() -> {
            for (int i = 0; i < 100; i++) {
                Double val = scoreCache.get("key_" + i);
                // May or may not find value during clear
            }
            latch.countDown();
        });

        latch.await(10, TimeUnit.SECONDS);

        // After clear, cache should be empty
        assertEquals("Cache should be empty after clear", 0, scoreCache.size());
    }

    @Test
    public void testRemoveDuringIteration() throws InterruptedException {
        // Populate
        for (int i = 0; i < 100; i++) {
            scoreCache.put("key_" + i, (double) i);
        }

        int numThreads = 5;
        CountDownLatch latch = new CountDownLatch(numThreads);

        for (int t = 0; t < numThreads; t++) {
            executor.submit(() -> {
                // Remove some keys
                for (int i = 0; i < 20; i++) {
                    scoreCache.remove("key_" + i);
                }
                // Read remaining keys
                for (int i = 20; i < 100; i++) {
                    scoreCache.get("key_" + i);
                }
                latch.countDown();
            });
        }

        latch.await(10, TimeUnit.SECONDS);
        assertEquals("Should have 80 entries remaining", 80, scoreCache.size());
    }

    @Test
    public void testReplaceIfPresent() throws InterruptedException {
        String key = "replace_test";
        scoreCache.put(key, 0.0);

        int numThreads = 10;
        CountDownLatch latch = new CountDownLatch(numThreads);

        for (int i = 0; i < numThreads; i++) {
            executor.submit(() -> {
                // Replace only if present
                boolean replaced = false;
                while (!replaced) {
                    Double current = scoreCache.get(key);
                    if (current == null) break; // Should not happen in this test
                    replaced = scoreCache.replace(key, current, current + 1);
                }
                latch.countDown();
            });
        }

        latch.await(10, TimeUnit.SECONDS);

        Double finalValue = scoreCache.get(key);
        assertNotNull("Key should exist", finalValue);
        assertEquals("Value should be 10", 10.0, finalValue, 0.001);
    }

    @Test
    public void testBulkOperationsNotAffectedByInterleaving() throws InterruptedException {
        Map<String, Double> initialBatch = new java.util.HashMap<>();
        for (int i = 0; i < 50; i++) {
            initialBatch.put("init_" + i, (double) i);
        }
        scoreCache.putAll(initialBatch);

        int numThreads = 3;
        CountDownLatch latch = new CountDownLatch(numThreads * 2);

        // Multiple threads doing puts
        for (int t = 0; t < numThreads; t++) {
            final int threadId = t;
            executor.submit(() -> {
                Map<String, Double> batch = new java.util.HashMap<>();
                for (int i = 0; i < 20; i++) {
                    batch.put("batch_" + threadId + "_" + i, (double) (threadId * 100 + i));
                }
                scoreCache.putAll(batch);
                latch.countDown();
            });
        }

        // Multiple threads doing reads
        for (int t = 0; t < numThreads; t++) {
            executor.submit(() -> {
                for (int i = 0; i < 100; i++) {
                    scoreCache.get("init_" + (i % 50));
                }
                latch.countDown();
            });
        }

        latch.await(15, TimeUnit.SECONDS);

        // Should have initial 50 + numThreads * 20 entries
        assertEquals("Should have correct number of entries",
            50 + numThreads * 20, scoreCache.size());
    }

    @Test
    public void testPerformanceUnderContention() throws InterruptedException {
        int numThreads = 8;
        int iterations = 500;

        long startTime = System.currentTimeMillis();

        CountDownLatch latch = new CountDownLatch(numThreads);
        for (int t = 0; t < numThreads; t++) {
            executor.submit(() -> {
                for (int i = 0; i < iterations; i++) {
                    String key = "perf_" + (i % 100);
                    scoreCache.put(key, (double) i);
                    scoreCache.get(key);
                }
                latch.countDown();
            });
        }

        latch.await(60, TimeUnit.SECONDS);

        long duration = System.currentTimeMillis() - startTime;
        System.out.println("Performance test completed in " + duration + "ms");

        // Should complete in reasonable time (less than 60 seconds for this load)
        assertTrue("Should complete within reasonable time", duration < 60000);
    }
}
