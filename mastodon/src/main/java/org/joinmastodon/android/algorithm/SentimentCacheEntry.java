package org.joinmastodon.android.algorithm;

public class SentimentCacheEntry {
    public final double score;
    public final long timestamp;

    public SentimentCacheEntry(double score, long timestamp) {
        this.score = score;
        this.timestamp = timestamp;
    }
}
