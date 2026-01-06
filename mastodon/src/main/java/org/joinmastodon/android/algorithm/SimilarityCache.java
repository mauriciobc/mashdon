package org.joinmastodon.android.algorithm;

import android.util.Log;

import org.joinmastodon.android.BuildConfig;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * LRU cache for post similarity scores with TTL expiration.
 * 
 * <p>Purpose:
 * - Avoid recalculating similarity between the same pair of posts
 * - Improve performance during scroll and refresh operations
 * - Automatically expire old entries to prevent stale data
 * 
 * <p>Cache key format: "sourceId:candidateId" (order-independent)
 * - We normalize key order so (a,b) and (b,a) share the same entry
 * 
 * <p>Performance characteristics:
 * - O(1) lookup and insertion (backed by LinkedHashMap with access order)
 * - Memory bounded: MAX_ENTRIES limit prevents OOM
 * - TTL: Entries expire after 5 minutes of inactivity
 */
public class SimilarityCache {
    private static final String TAG = "FeedChef_Cache";
    
    /** Maximum number of cached similarity scores */
    private static final int MAX_ENTRIES = 2000;
    
    /** Time-to-live for cached entries (5 minutes) */
    private static final long TTL_MS = 5 * 60 * 1000;
    
    /** 
     * LRU cache backed by LinkedHashMap with access-order.
     * Using LinkedHashMap directly instead of android.util.LruCache
     * for better testability (works in pure JUnit tests without Android framework).
     * Wrapped with Collections.synchronizedMap() for thread safety.
     */
    private final Map<String, CachedSimilarity> cache;
    
    /**
     * Lock object for synchronizing cache operations.
     * Required because synchronizedMap() doesn't protect compound operations
     * and iteration must be explicitly synchronized.
     */
    private final Object cacheLock = new Object();
    
    // Telemetry counters (only in debug builds)
    // Using AtomicInteger for thread-safe counter operations
    private final AtomicInteger cacheHits = new AtomicInteger(0);
    private final AtomicInteger cacheMisses = new AtomicInteger(0);
    
    /**
     * Cached similarity score with timestamp for TTL.
     */
    public static class CachedSimilarity {
        public final double score;
        public final long timestamp;
        
        public CachedSimilarity(double score, long timestamp) {
            this.score = score;
            this.timestamp = timestamp;
        }
        
        /**
         * Check if this entry has expired based on TTL.
         * @return true if entry should be evicted
         */
        public boolean isExpired() {
            return System.currentTimeMillis() - timestamp > TTL_MS;
        }
    }
    
    public SimilarityCache() {
        // LinkedHashMap with access-order and automatic eviction when size exceeds MAX_ENTRIES
        // Wrapped with Collections.synchronizedMap() for thread safety
        LinkedHashMap<String, CachedSimilarity> map = new LinkedHashMap<String, CachedSimilarity>(MAX_ENTRIES, 0.75f, true) {
            @Override
            protected boolean removeEldestEntry(Map.Entry<String, CachedSimilarity> eldest) {
                return size() > MAX_ENTRIES;
            }
        };
        this.cache = Collections.synchronizedMap(map);
    }
    
    /**
     * Generate a normalized cache key for a pair of status IDs.
     * Order-independent: (a,b) and (b,a) produce the same key.
     */
    private String makeKey(String sourceId, String candidateId) {
        // Normalize key order for symmetric lookups
        if (sourceId.compareTo(candidateId) <= 0) {
            return sourceId + ":" + candidateId;
        } else {
            return candidateId + ":" + sourceId;
        }
    }
    
    /**
     * Get a cached similarity score.
     * 
     * @param sourceId ID of the source post
     * @param candidateId ID of the candidate post
     * @return Cached similarity score, or null if not found or expired
     */
    public Double get(String sourceId, String candidateId) {
        String key = makeKey(sourceId, candidateId);
        CachedSimilarity cached;
        
        synchronized (cacheLock) {
            cached = cache.get(key);
        }
        
        if (cached != null) {
            if (cached.isExpired()) {
                // Expired: remove and return null
                synchronized (cacheLock) {
                    cache.remove(key);
                }
                cacheMisses.incrementAndGet();
                return null;
            }
            cacheHits.incrementAndGet();
            logHitRatePeriodically();
            return cached.score;
        }
        
        cacheMisses.incrementAndGet();
        logHitRatePeriodically();
        return null;
    }
    
    /**
     * Store a similarity score in the cache.
     * 
     * @param sourceId ID of the source post
     * @param candidateId ID of the candidate post
     * @param score Calculated similarity score (0.0 to 1.0)
     */
    public void put(String sourceId, String candidateId, double score) {
        String key = makeKey(sourceId, candidateId);
        synchronized (cacheLock) {
            cache.put(key, new CachedSimilarity(score, System.currentTimeMillis()));
        }
    }
    
    /**
     * Clear all cached entries.
     * Call this when switching accounts or after major feed changes.
     */
    public void clear() {
        synchronized (cacheLock) {
            cache.clear();
        }
        cacheHits.set(0);
        cacheMisses.set(0);
    }
    
    /**
     * Get current cache size.
     */
    public int size() {
        synchronized (cacheLock) {
            return cache.size();
        }
    }
    
    /**
     * Get cache hit rate (0.0 to 1.0).
     */
    public double getHitRate() {
        int hits = cacheHits.get();
        int misses = cacheMisses.get();
        int total = hits + misses;
        if (total == 0) return 0.0;
        return (double) hits / total;
    }
    
    /**
     * Log cache hit rate periodically (every 100 operations) for telemetry.
     */
    private void logHitRatePeriodically() {
        if (BuildConfig.DEBUG) {
            int hits = cacheHits.get();
            int misses = cacheMisses.get();
            int total = hits + misses;
            if (total > 0 && total % 100 == 0) {
                double hitRate = getHitRate();
                int cacheSize;
                synchronized (cacheLock) {
                    cacheSize = cache.size();
                }
                Log.d(TAG, String.format(
                    "Cache hit rate: %.1f%% (%d/%d), size: %d",
                    hitRate * 100, hits, total, cacheSize
                ));
            }
        }
    }
    
    /**
     * Get telemetry stats as a formatted string.
     */
    public String getStats() {
        int hits = cacheHits.get();
        int misses = cacheMisses.get();
        int cacheSize;
        synchronized (cacheLock) {
            cacheSize = cache.size();
        }
        return String.format(
            "SimilarityCache: size=%d, hits=%d, misses=%d, hitRate=%.1f%%",
            cacheSize, hits, misses, getHitRate() * 100
        );
    }
}
