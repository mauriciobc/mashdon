package org.joinmastodon.android.algorithm;

import android.util.Log;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Tracks API rate limits to prevent hitting Mastodon's rate limit (300
 * requests/5min).
 * 
 * Mastodon rate limits:
 * - Authenticated: 300 requests per 5 minutes
 * - Unauthenticated: 300 requests per 5 minutes
 * 
 * This tracker maintains a sliding window of request timestamps per endpoint
 * and provides methods to check if a request can be made safely.
 */
class RateLimitTracker {
    private static final String TAG = "FeedChef_RateLimit";

    /**
     * Mastodon rate limit: 300 requests per 5 minutes (authenticated).
     * Using conservative limit of 290 to leave buffer for other operations.
     */
    private static final int RATE_LIMIT = 290; // requests per window
    private static final long WINDOW_MS = 5 * 60 * 1000; // 5 minutes

    /**
     * Circuit breaker threshold: if 3+ consecutive 429 responses, activate circuit
     * breaker.
     */
    private static final int CIRCUIT_BREAKER_THRESHOLD = 3;
    private static final long CIRCUIT_BREAKER_DURATION_MS = 30 * 1000; // 30 seconds

    /**
     * Per-endpoint request timestamps (sliding window).
     * Key: endpoint identifier (e.g., "timeline", "hashtag", "search")
     * Value: List of request timestamps within the current window
     */
    private final Map<String, List<Long>> requestTimestamps = new ConcurrentHashMap<>();

    /**
     * Circuit breaker state per endpoint.
     * Key: endpoint identifier
     * Value: timestamp when circuit breaker was activated (0 = not active)
     */
    private final Map<String, Long> circuitBreakerState = new ConcurrentHashMap<>();

    /**
     * Consecutive 429 error count per endpoint.
     */
    private final Map<String, Integer> consecutive429Count = new ConcurrentHashMap<>();

    /**
     * Checks if a request can be made for the given endpoint.
     * 
     * @param endpoint Endpoint identifier (e.g., "timeline", "hashtag", "search")
     * @return true if request can be made, false if rate limit would be exceeded
     */
    boolean canMakeRequest(String endpoint) {
        // Check circuit breaker first
        Long circuitBreakerTime = circuitBreakerState.get(endpoint);
        if (circuitBreakerTime != null && circuitBreakerTime > 0) {
            long now = System.currentTimeMillis();
            if (now - circuitBreakerTime < CIRCUIT_BREAKER_DURATION_MS) {
                // Circuit breaker still active
                return false;
            } else {
                // Circuit breaker expired, reset it
                circuitBreakerState.put(endpoint, 0L);
                consecutive429Count.put(endpoint, 0);
            }
        }

        // Clean old timestamps (outside current window)
        List<Long> timestamps = requestTimestamps.computeIfAbsent(endpoint,
                k -> Collections.synchronizedList(new ArrayList<>()));
        long now = System.currentTimeMillis();
        long windowStart = now - WINDOW_MS;

        synchronized (timestamps) {
            timestamps.removeIf(timestamp -> timestamp < windowStart);

            // Check if we're at the limit
            if (timestamps.size() >= RATE_LIMIT) {
                return false;
            }
        }

        return true;
    }

    /**
     * Records a successful request for the given endpoint.
     * 
     * @param endpoint Endpoint identifier
     */
    void recordRequest(String endpoint) {
        List<Long> timestamps = requestTimestamps.computeIfAbsent(endpoint,
                k -> Collections.synchronizedList(new ArrayList<>()));

        synchronized (timestamps) {
            timestamps.add(System.currentTimeMillis());
        }

        // Reset consecutive 429 count on successful request
        consecutive429Count.put(endpoint, 0);
    }

    /**
     * Records a 429 (rate limit) response for the given endpoint.
     * Activates circuit breaker if threshold is reached.
     * 
     * @param endpoint Endpoint identifier
     */
    void record429Response(String endpoint) {
        int count = consecutive429Count.getOrDefault(endpoint, 0) + 1;
        consecutive429Count.put(endpoint, count);

        if (count >= CIRCUIT_BREAKER_THRESHOLD) {
            // Activate circuit breaker
            circuitBreakerState.put(endpoint, System.currentTimeMillis());
            Log.w(TAG, String.format("Rate limit circuit breaker activated for endpoint '%s' " +
                    "after %d consecutive 429 responses. Blocking requests for %d seconds.",
                    endpoint, count, CIRCUIT_BREAKER_DURATION_MS / 1000));
        } else {
            Log.w(TAG, String.format("Rate limit 429 response for endpoint '%s' (%d/%d consecutive). " +
                    "Circuit breaker will activate at %d.",
                    endpoint, count, CIRCUIT_BREAKER_THRESHOLD, CIRCUIT_BREAKER_THRESHOLD));
        }
    }

    /**
     * Gets the number of seconds until a request can be made for the given
     * endpoint.
     * 
     * @param endpoint Endpoint identifier
     * @return Seconds until available, or 0 if available now
     */
    long getSecondsUntilAvailable(String endpoint) {
        // Check circuit breaker
        Long circuitBreakerTime = circuitBreakerState.get(endpoint);
        if (circuitBreakerTime != null && circuitBreakerTime > 0) {
            long now = System.currentTimeMillis();
            long remaining = CIRCUIT_BREAKER_DURATION_MS - (now - circuitBreakerTime);
            if (remaining > 0) {
                return (remaining + 999) / 1000; // Round up to seconds
            }
        }

        // Check rate limit window
        List<Long> timestamps = requestTimestamps.get(endpoint);
        if (timestamps == null || timestamps.isEmpty()) {
            return 0;
        }

        long now = System.currentTimeMillis();
        long windowStart = now - WINDOW_MS;

        synchronized (timestamps) {
            timestamps.removeIf(timestamp -> timestamp < windowStart);

            if (timestamps.size() < RATE_LIMIT) {
                return 0;
            }

            // Find oldest timestamp in window
            long oldestTimestamp = timestamps.stream().mapToLong(Long::longValue).min().orElse(now);
            long oldestExpiresAt = oldestTimestamp + WINDOW_MS;
            long remaining = oldestExpiresAt - now;

            return remaining > 0 ? (remaining + 999) / 1000 : 0; // Round up to seconds
        }
    }

    /**
     * Gets the current request count for the given endpoint in the current window.
     * 
     * @param endpoint Endpoint identifier
     * @return Number of requests in current window
     */
    int getRequestCount(String endpoint) {
        List<Long> timestamps = requestTimestamps.get(endpoint);
        if (timestamps == null) {
            return 0;
        }

        long now = System.currentTimeMillis();
        long windowStart = now - WINDOW_MS;

        synchronized (timestamps) {
            timestamps.removeIf(timestamp -> timestamp < windowStart);
            return timestamps.size();
        }
    }
}
