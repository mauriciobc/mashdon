package org.joinmastodon.android.api;

import static org.junit.Assert.*;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

public class BackgroundJobCoordinatorTest {

    private BackgroundJobCoordinator coordinator;

    @Before
    public void setUp() {
        coordinator = BackgroundJobCoordinator.getInstance();
    }

    @After
    public void tearDown() {
        coordinator.shutdown();
    }

    @Test
    public void testJobSubmissionAndExecution() throws InterruptedException {
        AtomicBoolean executed = new AtomicBoolean(false);
        CountDownLatch latch = new CountDownLatch(1);

        String jobId = coordinator.submitBackgroundJob(() -> {
            executed.set(true);
            latch.countDown();
        }, "test");

        assertNotNull("Job ID should not be null", jobId);
        assertTrue("Job should be submitted", coordinator.hasPendingJobs());

        boolean completed = latch.await(5, TimeUnit.SECONDS);
        assertTrue("Job should complete within timeout", completed);
        assertTrue("Job should have been executed", executed.get());
    }

    @Test
    public void testJobCancellation() throws InterruptedException {
        AtomicBoolean executed = new AtomicBoolean(false);
        CountDownLatch startedLatch = new CountDownLatch(1);
        CountDownLatch finishedLatch = new CountDownLatch(1);

        // Submit a long-running job
        String jobId = coordinator.submitBackgroundJob(() -> {
            startedLatch.countDown();
            try {
                Thread.sleep(10000); // Long sleep
                executed.set(true);
            } catch (InterruptedException e) {
                // Expected when cancelled
                Thread.currentThread().interrupt();
            } finally {
                finishedLatch.countDown();
            }
        }, "test");

        // Wait for job to actually start
        assertTrue("Job should start", startedLatch.await(5, TimeUnit.SECONDS));

        // Cancel the job immediately
        boolean cancelled = coordinator.cancelJob(jobId);
        assertTrue("Job should be cancelled", cancelled);

        // Wait for job to finish cleanup
        boolean completed = finishedLatch.await(5, TimeUnit.SECONDS);
        assertTrue("Job should terminate quickly after cancellation", completed);
        assertFalse("Job should not have been executed", executed.get());
    }

    @Test
    public void testCancelAllJobsOfType() throws InterruptedException {
        AtomicInteger executionCount = new AtomicInteger(0);
        CountDownLatch startedLatch = new CountDownLatch(4);
        CountDownLatch finishedLatch = new CountDownLatch(4);

        // Submit multiple jobs of the same type
        for (int i = 0; i < 3; i++) {
            coordinator.submitBackgroundJob(() -> {
                startedLatch.countDown();
                try {
                    Thread.sleep(10000);
                    executionCount.incrementAndGet();
                } catch (InterruptedException e) {
                    // Job cancelled
                } finally {
                    finishedLatch.countDown();
                }
            }, "same_type");
        }

        // Submit a job of different type
        coordinator.submitBackgroundJob(() -> {
            startedLatch.countDown();
            try {
                // This one should stay running even after cancelAllJobsOfType("same_type")
                Thread.sleep(500);
                executionCount.incrementAndGet();
            } catch (InterruptedException e) {
                // Should not happen
            } finally {
                finishedLatch.countDown();
            }
        }, "different_type");

        // Wait for all jobs to start so they are in their try blocks
        assertTrue("All jobs should start", startedLatch.await(5, TimeUnit.SECONDS));

        // Cancel all jobs of "same_type"
        coordinator.cancelAllJobsOfType("same_type");

        // Wait for all jobs to finish (either by completion or cancellation)
        boolean completed = finishedLatch.await(10, TimeUnit.SECONDS);
        assertTrue("All jobs should finish or be cancelled", completed);

        // Only the different_type job should execute
        assertEquals("Only different_type job should execute", 1, executionCount.get());
    }

    @Test
    public void testMultipleJobsSameType() throws InterruptedException {
        AtomicInteger executionCount = new AtomicInteger(0);
        CountDownLatch latch = new CountDownLatch(3);

        // Submit multiple jobs of different types
        coordinator.submitBackgroundJob(() -> {
            executionCount.incrementAndGet();
            latch.countDown();
        }, "type_a");

        coordinator.submitBackgroundJob(() -> {
            executionCount.incrementAndGet();
            latch.countDown();
        }, "type_a");

        coordinator.submitBackgroundJob(() -> {
            executionCount.incrementAndGet();
            latch.countDown();
        }, "type_b");

        boolean completed = latch.await(5, TimeUnit.SECONDS);
        assertTrue("All jobs should complete", completed);
        assertEquals("All jobs should have executed", 3, executionCount.get());
    }

    @Test
    public void testJobIdFormat() {
        String jobId = coordinator.submitBackgroundJob(() -> {
        }, "test_type");
        assertTrue("Job ID should start with type prefix", jobId.startsWith("test_type_"));
        assertTrue("Job ID should contain timestamp", jobId.contains("_"));
    }

    @Test
    public void testIsJobRunning() throws InterruptedException {
        AtomicBoolean started = new AtomicBoolean(false);
        CountDownLatch startedLatch = new CountDownLatch(1);

        String jobId = coordinator.submitBackgroundJob(() -> {
            started.set(true);
            startedLatch.countDown();
            try {
                Thread.sleep(1000); // Keep running briefly
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }, "test");

        // Wait for job to start
        startedLatch.await(5, TimeUnit.SECONDS);
        assertTrue("Job should be running", coordinator.isJobRunning(jobId));

        // Cancel and verify
        coordinator.cancelJob(jobId);
        assertFalse("Job should not be running after cancel", coordinator.isJobRunning(jobId));
    }

    @Test
    public void testActiveJobCount() throws InterruptedException {
        assertEquals("No jobs should be active initially", 0, coordinator.getActiveJobCount());

        CountDownLatch latch1 = new CountDownLatch(1);
        coordinator.submitBackgroundJob(() -> {
            latch1.countDown();
            try {
                Thread.sleep(1000);
            } catch (InterruptedException e) {
                // Ignore
            }
        }, "type_1");

        // Wait until Job 1 has started to ensure it's registered as active before
        // checking count
        assertTrue("Job 1 should start", latch1.await(5, TimeUnit.SECONDS));
        assertEquals("One job should be active", 1, coordinator.getActiveJobCount());

        CountDownLatch latch2 = new CountDownLatch(1);
        coordinator.submitBackgroundJob(() -> {
            latch2.countDown();
            try {
                Thread.sleep(1000);
            } catch (InterruptedException e) {
                // Ignore
            }
        }, "type_2");

        // Wait until Job 2 has started to ensure it's registered as active before
        // checking count
        assertTrue("Job 2 should start", latch2.await(5, TimeUnit.SECONDS));
        assertEquals("Two jobs should be active", 2, coordinator.getActiveJobCount());
    }

    @Test
    public void testStaleResultIgnored() throws InterruptedException {
        AtomicInteger executionCount = new AtomicInteger(0);
        CountDownLatch startedLatch = new CountDownLatch(2);
        CountDownLatch finishedLatch = new CountDownLatch(2);

        String jobId1 = coordinator.submitBackgroundJob(() -> {
            startedLatch.countDown();
            try {
                Thread.sleep(10000);
                executionCount.incrementAndGet();
            } catch (InterruptedException e) {
                // Cancelled
            } finally {
                finishedLatch.countDown();
            }
        }, "test");

        String jobId2 = coordinator.submitBackgroundJob(() -> {
            startedLatch.countDown();
            try {
                Thread.sleep(500);
                executionCount.incrementAndGet();
            } catch (InterruptedException e) {
                // Should not happen
            } finally {
                finishedLatch.countDown();
            }
        }, "test");

        // Ensure both started
        assertTrue("Both jobs should start", startedLatch.await(5, TimeUnit.SECONDS));

        // Cancel the first job
        coordinator.cancelJob(jobId1);

        // Wait for execution of both jobs (one completes, one is cancelled)
        boolean completed = finishedLatch.await(10, TimeUnit.SECONDS);
        assertTrue("Jobs should finish or be cancelled", completed);

        // Only the second job should have executed
        assertEquals("Only one job should execute", 1, executionCount.get());
    }

    @Test
    public void testShutdown() {
        // Submit some jobs
        coordinator.submitBackgroundJob(() -> {
        }, "test");
        coordinator.submitBackgroundJob(() -> {
        }, "test");

        assertTrue("Should have pending jobs", coordinator.hasPendingJobs());

        coordinator.shutdown();

        assertFalse("Should not have pending jobs after shutdown", coordinator.hasPendingJobs());
        assertEquals("Should have no active jobs after shutdown", 0, coordinator.getActiveJobCount());
    }

    @Test
    public void testExceptionInJobDoesNotCrashCoordinator() throws InterruptedException {
        CountDownLatch latch1 = new CountDownLatch(2);

        // Submit a job that throws exception
        coordinator.submitBackgroundJob(() -> {
            try {
                throw new RuntimeException("Test exception");
            } finally {
                latch1.countDown();
            }
        }, "error_test");

        // Submit a normal job
        coordinator.submitBackgroundJob(() -> latch1.countDown(), "normal_test");

        assertTrue("First batch of jobs should complete", latch1.await(5, TimeUnit.SECONDS));

        // Coordinator should still be functional
        CountDownLatch latch2 = new CountDownLatch(1);
        String jobId = coordinator.submitBackgroundJob(() -> latch2.countDown(), "after_error");
        assertNotNull("Coordinator should still accept jobs after exception", jobId);
        assertTrue("Job after exception should execute", latch2.await(5, TimeUnit.SECONDS));
    }
}
