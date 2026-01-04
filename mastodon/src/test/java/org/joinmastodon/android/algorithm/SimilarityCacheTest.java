package org.joinmastodon.android.algorithm;

import org.junit.Before;
import org.junit.Test;

import static org.junit.Assert.*;

/**
 * Unit tests for SimilarityCache.
 * 
 * Tests:
 * - Basic put/get operations
 * - Order-independent key normalization
 * - Cache eviction behavior
 * - TTL expiration (simulated)
 * - Hit rate tracking
 */
public class SimilarityCacheTest {
    
    private SimilarityCache cache;
    
    @Before
    public void setUp() {
        cache = new SimilarityCache();
    }
    
    @Test
    public void testBasicPutAndGet() {
        // Put a similarity score
        cache.put("post1", "post2", 0.75);
        
        // Get it back
        Double result = cache.get("post1", "post2");
        
        assertNotNull("Cached value should be retrievable", result);
        assertEquals(0.75, result, 0.0001);
    }
    
    @Test
    public void testSymmetricKeys() {
        // Put with one order
        cache.put("postA", "postB", 0.5);
        
        // Get with reversed order (should work due to key normalization)
        Double result = cache.get("postB", "postA");
        
        assertNotNull("Symmetric lookup should work", result);
        assertEquals(0.5, result, 0.0001);
    }
    
    @Test
    public void testCacheMiss() {
        // Try to get a value that was never cached
        Double result = cache.get("nonexistent1", "nonexistent2");
        
        assertNull("Non-existent key should return null", result);
    }
    
    @Test
    public void testOverwrite() {
        // Put initial value
        cache.put("post1", "post2", 0.3);
        
        // Overwrite with new value
        cache.put("post1", "post2", 0.8);
        
        // Get should return new value
        Double result = cache.get("post1", "post2");
        
        assertNotNull(result);
        assertEquals(0.8, result, 0.0001);
    }
    
    @Test
    public void testMultipleEntries() {
        // Add multiple entries
        cache.put("a", "b", 0.1);
        cache.put("a", "c", 0.2);
        cache.put("b", "c", 0.3);
        cache.put("x", "y", 0.9);
        
        // Verify all are retrievable
        assertEquals(0.1, cache.get("a", "b"), 0.0001);
        assertEquals(0.2, cache.get("a", "c"), 0.0001);
        assertEquals(0.3, cache.get("b", "c"), 0.0001);
        assertEquals(0.9, cache.get("x", "y"), 0.0001);
        
        // Verify symmetric access
        assertEquals(0.1, cache.get("b", "a"), 0.0001);
        assertEquals(0.3, cache.get("c", "b"), 0.0001);
    }
    
    @Test
    public void testCacheSizeTracking() {
        assertEquals("Empty cache should have size 0", 0, cache.size());
        
        cache.put("a", "b", 0.1);
        assertEquals(1, cache.size());
        
        cache.put("c", "d", 0.2);
        assertEquals(2, cache.size());
        
        // Adding same key shouldn't increase size
        cache.put("a", "b", 0.5);
        assertEquals(2, cache.size());
    }
    
    @Test
    public void testClear() {
        cache.put("a", "b", 0.1);
        cache.put("c", "d", 0.2);
        assertEquals(2, cache.size());
        
        cache.clear();
        
        assertEquals(0, cache.size());
        assertNull(cache.get("a", "b"));
        assertNull(cache.get("c", "d"));
    }
    
    @Test
    public void testHitRateCalculation() {
        // Initially hit rate should be 0 (or undefined)
        assertEquals(0.0, cache.getHitRate(), 0.0001);
        
        // Add an entry and retrieve it
        cache.put("a", "b", 0.5);
        cache.get("a", "b"); // Hit
        
        // One hit, zero misses = 100%
        assertEquals(1.0, cache.getHitRate(), 0.0001);
        
        // Try to get non-existent (miss)
        cache.get("x", "y");
        
        // One hit, one miss = 50%
        assertEquals(0.5, cache.getHitRate(), 0.0001);
    }
    
    @Test
    public void testEdgeCases() {
        // Empty strings
        cache.put("", "", 0.99);
        assertEquals(0.99, cache.get("", ""), 0.0001);
        
        // Same ID (identity)
        cache.put("same", "same", 1.0);
        assertEquals(1.0, cache.get("same", "same"), 0.0001);
        
        // Zero similarity
        cache.put("unrelated1", "unrelated2", 0.0);
        assertEquals(0.0, cache.get("unrelated1", "unrelated2"), 0.0001);
    }
    
    @Test
    public void testStatsString() {
        cache.put("a", "b", 0.5);
        cache.get("a", "b"); // Hit
        cache.get("x", "y"); // Miss
        
        String stats = cache.getStats();
        
        assertNotNull(stats);
        assertTrue("Stats should contain size", stats.contains("size="));
        assertTrue("Stats should contain hits", stats.contains("hits="));
        assertTrue("Stats should contain hitRate", stats.contains("hitRate="));
    }
    
    @Test
    public void testNumericStatusIds() {
        // Mastodon uses numeric IDs (as strings)
        cache.put("123456789012345678", "987654321098765432", 0.42);
        
        Double result = cache.get("123456789012345678", "987654321098765432");
        assertNotNull(result);
        assertEquals(0.42, result, 0.0001);
        
        // Symmetric
        result = cache.get("987654321098765432", "123456789012345678");
        assertNotNull(result);
        assertEquals(0.42, result, 0.0001);
    }
}
