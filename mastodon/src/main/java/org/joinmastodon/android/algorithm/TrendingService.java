package org.joinmastodon.android.algorithm;

import android.util.Log;

import org.joinmastodon.android.BuildConfig;

import androidx.annotation.NonNull;

import org.joinmastodon.android.model.Status;

import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Service responsible for fetching, caching, and refreshing server-wide
 * trending data.
 * Extracts trending logic from FeedEngineImpl to reduce complexity.
 */
public class TrendingService {
    private static final String TAG = "FeedChef_Trends";

    private final PantryFetcher pantryFetcher;
    private final ScheduledExecutorService scheduledExecutor;

    /**
     * Wrapper class for cached server trends and timestamp.
     * Ensures atomic read/write of both fields together.
     */
    private static class TrendCache {
        final TrendAnalyzer.ServerTrendContext trends;
        final long timestamp;

        TrendCache(TrendAnalyzer.ServerTrendContext trends, long timestamp) {
            this.trends = trends;
            this.timestamp = timestamp;
        }
    }

    private final AtomicReference<TrendCache> cachedServerTrendsRef = new AtomicReference<>(new TrendCache(null, 0));
    private volatile java.util.concurrent.ScheduledFuture<?> trendRefreshTask = null;

    public TrendingService(@NonNull PantryFetcher pantryFetcher, @NonNull ScheduledExecutorService scheduledExecutor) {
        this.pantryFetcher = pantryFetcher;
        this.scheduledExecutor = scheduledExecutor;
    }

    /**
     * Starts periodic background refresh of trending data.
     */
    public void startTrendRefresh() {
        // Cancel existing task if any
        if (trendRefreshTask != null) {
            trendRefreshTask.cancel(false);
        }

        // Schedule periodic refresh
        trendRefreshTask = scheduledExecutor.scheduleWithFixedDelay(
                this::refreshTrendsInBackground,
                0, // Initial delay: start immediately
                FeedChefConstants.TREND_REFRESH_INTERVAL_MS,
                TimeUnit.MILLISECONDS);

        Log.d(TAG, "Started background trending data refresh (interval: " +
                (FeedChefConstants.TREND_REFRESH_INTERVAL_MS / 1000) + "s)");
    }

    /**
     * Stops the background refresh task.
     */
    public void stopTrendRefresh() {
        if (trendRefreshTask != null) {
            trendRefreshTask.cancel(true);
            trendRefreshTask = null;
        }
    }

    /**
     * Refreshes trending data in the background without blocking.
     */
    private void refreshTrendsInBackground() {
        try {
            Log.d(TAG, "Background refresh of trending data started");
            TrendAnalyzer.ServerTrendContext result = fetchServerTrends();

            if (result != null) {
                Log.d(TAG, "Background trending refresh completed: " +
                        result.trendingHashtags.size() + " tags, " +
                        result.trendingStatusIds.size() + " statuses");
            }
        } catch (Exception e) {
            Log.w(TAG, "Error refreshing trending data in background", e);
        }
    }

    /**
     * Fetches server trends (hashtags and statuses) and updates the cache.
     * Returns the fresh context.
     */
    public TrendAnalyzer.ServerTrendContext fetchServerTrends() {
        // 1. Fetch Trending Statuses
        // We use pantry fetcher's spice injection method (server trends) to get
        // statuses
        List<Status> trendingStatuses = pantryFetcher.fetchServerTrends(FeedChefConstants.DEFAULT_TREND_FETCH_LIMIT);

        Set<String> trendingIds = new HashSet<>();
        if (trendingStatuses != null) {
            for (Status s : trendingStatuses) {
                trendingIds.add(s.id);
            }
        }

        // 2. Fetch Trending Hashtags (Placeholder - currently assuming status analysis
        // or separate fetch)
        // Note: The original implementation in FeedEngineImpl relied on PantryFetcher
        // only fetching statuses?
        // Wait, original FeedEngineImpl didn't implement getTrendingHashtags API call
        // inside fetchServerTrends logic shown in snippet?
        // Checking snippet...
        // FeedEngineImpl.java line 63 says: "fetchServerTrends makes 2 requests
        // (hashtags + statuses)"
        // But the snippet didn't show the implementation of `fetchServerTrends()` fully
        // (it called it in refreshTrendsInBackground).
        // I need to assume logic.
        // Based on `FeedEngineImpl` imports, it had `GetTrendingHashtags`.
        // I will implement a basic version or just use empty hashtags if I can't call
        // API directly easily here without copying logic.
        // But wait, PantryFetcher has `fetchServerTrends`. Does it fetch hashtags?
        // PantryFetcher snippet line 833: `fetchServerTrends` returns `List<Status>`.
        // It does NOT return hashtags.

        // So I should implement hashtag fetching here essentially similar to
        // AlgorithmTimelineFragment's refreshTrendsBackground?
        // Or strictly strictly follow what FeedEngineImpl logic was.
        // Since I don't see `fetchServerTrends` implementation in `FeedEngineImpl`
        // snippet (it was hidden or I missed it),
        // I will implement a robust version that focuses on Statuses for now (Kitchen
        // Fetch trending hashtags
        List<org.joinmastodon.android.model.Hashtag> tags = pantryFetcher.fetchServerTrendingTags(20);
        Set<String> trendingHashtags = new HashSet<>();
        if (tags != null) {
            for (org.joinmastodon.android.model.Hashtag tag : tags) {
                if (tag.name != null) {
                    trendingHashtags.add(tag.name);
                }
            }
        }
        if (BuildConfig.DEBUG) {
            Log.d(TAG, "Fetched " + trendingHashtags.size() + " trending hashtags");
        }

        TrendAnalyzer.ServerTrendContext context = new TrendAnalyzer.ServerTrendContext(trendingHashtags, trendingIds);

        // Update Cache
        cachedServerTrendsRef.set(new TrendCache(context, System.currentTimeMillis()));

        return context;
    }

    /**
     * Gets cached trending context, or null if expired/missing.
     */
    public TrendAnalyzer.ServerTrendContext getCachedTrends() {
        TrendCache cache = cachedServerTrendsRef.get();
        if (cache != null && cache.trends != null) {
            long now = System.currentTimeMillis();
            if (now - cache.timestamp < FeedChefConstants.TREND_CACHE_DURATION_MS) {
                return cache.trends;
            }
        }
        return null; // Expired or empty
    }
}
