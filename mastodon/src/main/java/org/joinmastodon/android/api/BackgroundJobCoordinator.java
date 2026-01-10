package org.joinmastodon.android.api;

import android.util.Log;

import java.util.Collections;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

public class BackgroundJobCoordinator {
    private static final String TAG = "BackgroundJobCoordinator";

    private static BackgroundJobCoordinator instance;
    private final ExecutorService backgroundExecutor;
    private final Map<String, Future<?>> activeJobs;
    private final Set<String> pendingJobIds;
    private final AtomicInteger jobCounter;
    private volatile boolean isShutdown = false;

    private BackgroundJobCoordinator() {
        backgroundExecutor = Executors.newFixedThreadPool(2, r -> {
            Thread t = new Thread(r, "BackgroundJobCoordinator");
            t.setDaemon(true);
            t.setPriority(Thread.MIN_PRIORITY);
            return t;
        });
        activeJobs = new ConcurrentHashMap<>();
        pendingJobIds = Collections.synchronizedSet(new HashSet<>());
        jobCounter = new AtomicInteger(0);
    }

    public static synchronized BackgroundJobCoordinator getInstance() {
        if (instance == null) {
            instance = new BackgroundJobCoordinator();
        }
        return instance;
    }

    public String submitBackgroundJob(Runnable job, String jobType) {
        if (isShutdown) {
            Log.w(TAG, "Cannot submit job - coordinator is shutdown");
            return null;
        }

        String jobId = jobType + "_" + jobCounter.incrementAndGet();
        pendingJobIds.add(jobId);

        Runnable wrappedJob = () -> {
            if (isShutdown || Thread.currentThread().isInterrupted()) {
                Log.d(TAG, "Job " + jobId + " skipped due to shutdown/interrupt");
                pendingJobIds.remove(jobId);
                return;
            }

            if (!pendingJobIds.contains(jobId)) {
                Log.d(TAG, "Job " + jobId + " was cancelled before execution");
                return;
            }

            try {
                job.run();
                Log.d(TAG, "Job " + jobId + " completed successfully");
            } catch (Exception e) {
                Log.e(TAG, "Job " + jobId + " failed", e);
            } finally {
                pendingJobIds.remove(jobId);
                activeJobs.remove(jobId);
            }
        };

        FutureTask<?> task = new FutureTask<>(wrappedJob, null);
        activeJobs.put(jobId, task);

        try {
            backgroundExecutor.execute(task);
            Log.d(TAG, "Submitted job " + jobId + " of type " + jobType);
        } catch (Exception e) {
            Log.e(TAG, "Failed to submit job " + jobId, e);
            pendingJobIds.remove(jobId);
            activeJobs.remove(jobId);
            return null;
        }

        return jobId;
    }

    public boolean cancelJob(String jobId) {
        Future<?> future = activeJobs.remove(jobId);
        pendingJobIds.remove(jobId);

        if (future != null && !future.isDone()) {
            boolean cancelled = future.cancel(true);
            Log.d(TAG, "Cancel job " + jobId + ": " + cancelled);
            return cancelled;
        }
        return false;
    }

    public void cancelAllJobsOfType(String jobType) {
        Set<String> jobsToCancel = new HashSet<>();
        for (String jobId : activeJobs.keySet()) {
            if (jobId.startsWith(jobType + "_")) {
                jobsToCancel.add(jobId);
            }
        }

        for (String jobId : jobsToCancel) {
            cancelJob(jobId);
        }

        Log.d(TAG, "Cancelled " + jobsToCancel.size() + " jobs of type " + jobType);
    }

    public boolean isJobRunning(String jobId) {
        Future<?> future = activeJobs.get(jobId);
        return future != null && !future.isDone();
    }

    public boolean hasPendingJobs() {
        return !activeJobs.isEmpty() || !pendingJobIds.isEmpty();
    }

    public int getActiveJobCount() {
        return activeJobs.size();
    }

    public void shutdown() {
        if (isShutdown) {
            return;
        }

        isShutdown = true;
        Log.d(TAG, "Shutting down BackgroundJobCoordinator");

        // Cancel all active jobs
        cancelAllJobsOfType("");

        // Shutdown executor
        backgroundExecutor.shutdown();
        try {
            if (!backgroundExecutor.awaitTermination(5, TimeUnit.SECONDS)) {
                backgroundExecutor.shutdownNow();
            }
        } catch (InterruptedException e) {
            backgroundExecutor.shutdownNow();
            Thread.currentThread().interrupt();
        }

        activeJobs.clear();
        pendingJobIds.clear();
        Log.d(TAG, "BackgroundJobCoordinator shutdown complete");

        synchronized (BackgroundJobCoordinator.class) {
            instance = null;
        }
    }

    public void cleanupCompletedJobs() {
        activeJobs.entrySet().removeIf(entry -> entry.getValue().isDone());
    }
}
