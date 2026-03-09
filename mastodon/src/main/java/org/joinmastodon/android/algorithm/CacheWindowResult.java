package org.joinmastodon.android.algorithm;

import org.joinmastodon.android.model.Status;

import java.util.List;

/**
 * Result of a time-windowed cache fetch: items plus metadata for assessing completeness.
 */
public final class CacheWindowResult {
    public final List<Status> items;
    public final boolean completedByCutoff;
    public final String stoppedReason;
    public final int pagesFetched;
    public final String oldestPostId;
    public final String oldestPostTimestamp;
    public final boolean fromCache;

    public CacheWindowResult(List<Status> items, boolean completedByCutoff, String stoppedReason,
            int pagesFetched, String oldestPostId, String oldestPostTimestamp, boolean fromCache) {
        this.items = items;
        this.completedByCutoff = completedByCutoff;
        this.stoppedReason = stoppedReason;
        this.pagesFetched = pagesFetched;
        this.oldestPostId = oldestPostId;
        this.oldestPostTimestamp = oldestPostTimestamp;
        this.fromCache = fromCache;
    }
}
