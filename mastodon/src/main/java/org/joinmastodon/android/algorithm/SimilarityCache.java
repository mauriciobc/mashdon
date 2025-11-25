package org.joinmastodon.android.algorithm;

import android.util.LruCache;

public class SimilarityCache {
    private final LruCache<String, Double> cache;

    public SimilarityCache(int maxSize) {
        this.cache = new LruCache<>(maxSize);
    }

    public void put(String id1, String id2, double similarity) {
        if (id1 == null || id2 == null) {
            throw new IllegalArgumentException("id1 and id2 must not be null");
        }
        String key = generateKey(id1, id2);
        cache.put(key, similarity);
    }

    public Double get(String id1, String id2) {
        if (id1 == null || id2 == null) {
            throw new IllegalArgumentException("id1 and id2 must not be null");
        }
        String key = generateKey(id1, id2);
        return cache.get(key);
    }
    
    public void clear() {
        cache.evictAll();
    }

    private String generateKey(String id1, String id2) {
        if (id1.compareTo(id2) < 0) {
            return id1 + "|" + id2;
        } else {
            return id2 + "|" + id1;
        }
    }
}

