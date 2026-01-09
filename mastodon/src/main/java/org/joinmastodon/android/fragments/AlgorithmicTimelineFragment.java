package org.joinmastodon.android.fragments;

import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import androidx.recyclerview.widget.DiffUtil;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import org.joinmastodon.android.algorithm.FeedEngineImpl;
import org.joinmastodon.android.algorithm.TrendAnalyzer;
import org.joinmastodon.android.api.BackgroundJobCoordinator;
import org.joinmastodon.android.api.requests.trends.GetTrendingHashtags;
import org.joinmastodon.android.api.requests.trends.GetTrendingStatuses;
import org.joinmastodon.android.model.Hashtag;
import org.joinmastodon.android.model.Status;
import org.joinmastodon.android.ui.displayitems.StatusDisplayItem;
import org.joinmastodon.android.utils.TimelineOrderLogger;
import org.joinmastodon.android.workers.TimelineRefreshWorker;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import me.grishka.appkit.api.Callback;
import me.grishka.appkit.api.ErrorResponse;

public class AlgorithmicTimelineFragment extends HomeTimelineFragment {

    private static final String TAG = "AlgoTimeline";
    private static final String REFRESH_JOB_TYPE = "algorithmic_refresh";
    private static final long REFRESH_DEBOUNCE_MS = 1000L;
    private static final int SCORE_CACHE_SIZE = 100;
    private static final int RERANK_WINDOW_SIZE = 50;

    private final TrendAnalyzer analyzer = new TrendAnalyzer();
    private volatile TrendAnalyzer.ServerTrendContext cachedTrendContext;
    private final ExecutorService backgroundExecutor = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "AlgoTimelineSort");
        t.setDaemon(true);
        return t;
    });

    /**
     * Thread-safe cache for cross-page score memory.
     * Uses ConcurrentHashMap for safe concurrent access without explicit synchronization.
     */
    private final ConcurrentHashMap<String, Double> scoreCache = new ConcurrentHashMap<>();

    private double viewportMean = 0.0;
    private double viewportStdDev = 0.0;
    private volatile long lastTrendFetchTime = 0;
    private static final long TREND_CACHE_DURATION_MS = 5 * 60 * 1000;

    // Background job coordination
    private final AtomicInteger refreshRequestCounter = new AtomicInteger(0);
    private final AtomicReference<String> currentRefreshRequestId = new AtomicReference<>();
    private volatile long lastRefreshTime = 0;
    private final AtomicBoolean isSorting = new AtomicBoolean(false);

    @Override
    public void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        // Kick off trend fetching only if cache is stale
        refreshTrendsBackgroundIfNeeded();
    }

    /**
     * Debounced refresh that prevents rapid successive swipes.
     */
    private void debouncedRefresh() {
        long now = System.currentTimeMillis();
        if (now - lastRefreshTime < REFRESH_DEBOUNCE_MS) {
            Log.d(TAG, "Refresh debounced (cooldown active)");
            if (refreshLayout != null) {
                refreshLayout.setRefreshing(false);
            }
            return;
        }
        lastRefreshTime = now;

        // Cancel existing background job
        BackgroundJobCoordinator.getInstance().cancelAllJobsOfType(REFRESH_JOB_TYPE);

        // Cancel any pending sort tasks
        isSorting.set(false);

        // Hide new posts button
        if (parent != null) {
            parent.hideNewPostsButton();
        }

        // Use parent's refresh which will trigger onDataLoaded
        super.onRefresh();
    }

    @Override
    public void onRefresh() {
        Log.d(TAG, "onRefresh triggered!");
        debouncedRefresh();
    }

    @Override
    public void onDestroy() {
        shutdownExecutors();
        super.onDestroy();
    }

    @Override
    public void onDestroyView() {
        shutdownExecutors();
        super.onDestroyView();
    }

    private void shutdownExecutors() {
        if (!backgroundExecutor.isShutdown()) {
            backgroundExecutor.shutdownNow();
        }
        BackgroundJobCoordinator.getInstance().cancelAllJobsOfType(REFRESH_JOB_TYPE);
    }

    @Override
    public void onViewCreated(android.view.View view, Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);

        list.addOnScrollListener(new androidx.recyclerview.widget.RecyclerView.OnScrollListener() {
            @Override
            public void onScrollStateChanged(
                    @androidx.annotation.NonNull androidx.recyclerview.widget.RecyclerView recyclerView, int newState) {
                super.onScrollStateChanged(recyclerView, newState);
                if (newState == androidx.recyclerview.widget.RecyclerView.SCROLL_STATE_IDLE) {
                    updateViewportStatistics();
                }
            }
        });
    }

    /**
     * Computes mean and standard deviation of scores for visible items.
     * Called when scroll settles to update viewport statistics for smart button
     * logic.
     */
    private void updateViewportStatistics() {
        if (list == null || data == null || data.isEmpty())
            return;

        androidx.recyclerview.widget.LinearLayoutManager layoutManager = (androidx.recyclerview.widget.LinearLayoutManager) list
                .getLayoutManager();
        if (layoutManager == null)
            return;

        int firstVisible = layoutManager.findFirstVisibleItemPosition();
        int lastVisible = layoutManager.findLastVisibleItemPosition();

        if (firstVisible < 0 || lastVisible < 0)
            return;

        // Map display item positions back to status IDs
        List<Double> visibleScores = new ArrayList<>();
        Set<String> seenIds = new HashSet<>();

        for (int i = firstVisible; i <= lastVisible && i < displayItems.size(); i++) {
            StatusDisplayItem item = displayItems.get(i);
            if (item.parentID == null || seenIds.contains(item.parentID))
                continue;
            seenIds.add(item.parentID);

            // Thread-safe access using ConcurrentHashMap
            Double score = scoreCache.get(item.parentID);
            if (score != null) {
                visibleScores.add(score);
            }
        }

        if (visibleScores.isEmpty())
            return;

        // Calculate mean
        double sum = 0.0;
        for (Double s : visibleScores) {
            sum += s;
        }
        double mean = sum / visibleScores.size();

        // Calculate standard deviation
        double varianceSum = 0.0;
        for (Double s : visibleScores) {
            varianceSum += (s - mean) * (s - mean);
        }
        double stdDev = Math.sqrt(varianceSum / visibleScores.size());

        // Update fields (used by onNewDataAvailable for smart button logic)
        this.viewportMean = mean;
        this.viewportStdDev = stdDev;
    }

    /**
     * Checks if trend cache is stale and refreshes if needed.
     * Prevents rate limiting by enforcing a minimum cooldown between API calls.
     */
    private void refreshTrendsBackgroundIfNeeded() {
        long now = System.currentTimeMillis();
        if (cachedTrendContext != null && (now - lastTrendFetchTime) < TREND_CACHE_DURATION_MS) {
            // Cache is still valid, skip the API call
            Log.d(TAG, "Trend cache still valid, skipping API call");
            return;
        }
        refreshTrendsBackground();
    }

    private void refreshTrendsBackground() {
        lastTrendFetchTime = System.currentTimeMillis();
        final Set<String> tags = Collections.synchronizedSet(new HashSet<>());
        final Set<String> statuses = Collections.synchronizedSet(new HashSet<>());

        Callback<List<Hashtag>> tagCallback = new Callback<>() {
            @Override
            public void onSuccess(List<Hashtag> result) {
                if (result != null) {
                    for (Hashtag h : result) {
                        if (h.name != null)
                            tags.add(h.name.toLowerCase());
                    }
                }
                updateTrendContext(tags, statuses);
            }

            @Override
            public void onError(ErrorResponse error) {
            }
        };

        Callback<List<Status>> statusCallback = new Callback<>() {
            @Override
            public void onSuccess(List<Status> result) {
                if (result != null) {
                    for (Status s : result) {
                        if (s.id != null)
                            statuses.add(s.id);
                    }
                }
                updateTrendContext(tags, statuses);
            }

            @Override
            public void onError(ErrorResponse error) {
            }
        };

        new GetTrendingHashtags(20).setCallback(tagCallback).exec(accountID);
        new GetTrendingStatuses(0, 20).setCallback(statusCallback).exec(accountID);
    }

    private void updateTrendContext(Set<String> tags, Set<String> statuses) {
        cachedTrendContext = new TrendAnalyzer.ServerTrendContext(new HashSet<>(tags), new HashSet<>(statuses));
    }

    @Override
    protected void onDataLoaded(List<Status> data, boolean hasMore) {
        if (data == null || data.isEmpty()) {
            super.onDataLoaded(data, hasMore);
            return;
        }

        // Generate session ID to group ordered+displayed events
        final String sessionId = TimelineOrderLogger.generateSessionId();

        // Offload sorting to background thread
        backgroundExecutor.execute(() -> {
            List<Status> sortedData = new ArrayList<>(data);
            applyAlgorithmWithCache(sortedData);

            // Build score map for logging
            Map<String, Double> scoreMapForLogging = buildScoreMapFromCache(sortedData);

            // Log ordering event (after algorithm applied)
            TimelineOrderLogger.logTimelineOrder(
                    accountID,
                    TimelineOrderLogger.TIMELINE_ALGORITHMIC,
                    null, // no recipe for algorithmic timeline
                    sortedData,
                    scoreMapForLogging,
                    TimelineOrderLogger.EVENT_ORDERED,
                    sessionId);

            new Handler(Looper.getMainLooper()).post(() -> {
                if (!isAdded())
                    return;
                super.onDataLoaded(sortedData, hasMore);

                // Log display event (after data loaded to UI)
                TimelineOrderLogger.logTimelineOrder(
                        accountID,
                        TimelineOrderLogger.TIMELINE_ALGORITHMIC,
                        null,
                        sortedData,
                        scoreMapForLogging,
                        TimelineOrderLogger.EVENT_DISPLAYED,
                        sessionId);
            });
        });
    }

    @Override
    protected void onNewDataAvailable(List<Status> newItems) {
        // 1. Quick sanity check
        if (newItems == null || newItems.isEmpty())
            return;

        // Generate session ID to group ordered+displayed events
        final String sessionId = TimelineOrderLogger.generateSessionId();

        // Capture state on Main Thread for thread safety
        // Accessing this.data or viewport stats inside the executor is unsafe as they
        // are modified on Main Thread
        final List<Status> currentDataSnapshot = new ArrayList<>(this.data);
        final double snapshotMean = this.viewportMean;
        final double snapshotStdDev = this.viewportStdDev;
        final TrendAnalyzer.ServerTrendContext contextSnapshot = this.cachedTrendContext != null
                ? this.cachedTrendContext
                : new TrendAnalyzer.ServerTrendContext(Collections.emptySet(), Collections.emptySet());

        // 2. Offload to Executor
        backgroundExecutor.execute(() -> {
            if (!isAdded())
                return;

            // A. Calculate scores for new items and merge into cache
            Map<String, Double> newScores = FeedEngineImpl.calculateVelocityScores(newItems, analyzer, contextSnapshot);

            // Merge new scores into thread-safe cache
            scoreCache.putAll(newScores);

            // B. Determine if new content is "best" - compare against viewport stats
            double newMaxScore = 0.0;
            for (Double score : newScores.values()) {
                if (score > newMaxScore)
                    newMaxScore = score;
            }

            // Smart button logic: show only if newMaxScore > (mean + stdDev)
            final boolean shouldShowButton = newMaxScore > (snapshotMean + snapshotStdDev) && snapshotMean > 0;

            // C. Prepare combined list with deduplication
            Set<String> existingIds = new HashSet<>();
            for (Status s : currentDataSnapshot) {
                existingIds.add(s.id);
            }

            List<Status> uniqueNewItems = new ArrayList<>();
            for (Status s : newItems) {
                if (!existingIds.contains(s.id)) {
                    uniqueNewItems.add(s);
                }
            }

            if (uniqueNewItems.isEmpty()) {
                // No new unique items to show
                return;
            }

            // Optimization: Pre-allocate precise size to avoid resizing and copy-shifting
            List<Status> combinedList = new ArrayList<>(uniqueNewItems.size() + currentDataSnapshot.size());
            combinedList.addAll(uniqueNewItems);
            combinedList.addAll(currentDataSnapshot);

            // D. Capped re-ranking: only re-sort the top RERANK_WINDOW_SIZE items
            // Items beyond this position remain "frozen" (invisible optimization)
            if (combinedList.size() > RERANK_WINDOW_SIZE) {
                // Apply algorithm only to the rerank window (in-place sublist sort)
                applyAlgorithmWithCache(combinedList.subList(0, RERANK_WINDOW_SIZE));
            } else {
                applyAlgorithmWithCache(combinedList);
            }

            // Build score map for logging
            Map<String, Double> scoreMapForLogging = buildScoreMapFromCache(combinedList);

            // Log ordering event (after algorithm applied)
            TimelineOrderLogger.logTimelineOrder(
                    accountID,
                    TimelineOrderLogger.TIMELINE_ALGORITHMIC,
                    null,
                    combinedList,
                    scoreMapForLogging,
                    TimelineOrderLogger.EVENT_ORDERED,
                    sessionId);

            // E. Calculate Diff (Crucial for performance)
            // Note: capturing displayItems here is slightly racy if it changes validly on
            // main thread,
            // but DisplayItems are usually only rebuilt here or on full refresh.
            // For strict correctness, we might rely on the diff callback to handle
            // mismatches or
            // accept that minor UI jank is preferable to blocking main thread to copy
            // displayItems.
            // Using what we have but creating a new list for the DiffCallback comparison.
            List<StatusDisplayItem> oldDisplayItems = new ArrayList<>(this.displayItems);
            List<StatusDisplayItem> newDisplayItems = new ArrayList<>();
            for (Status s : combinedList) {
                newDisplayItems.addAll(buildDisplayItems(s));
            }

            DiffUtil.DiffResult diffResult = DiffUtil
                    .calculateDiff(new DisplayItemDiffCallback(oldDisplayItems, newDisplayItems));

            // Capture final list for logging in UI thread
            final List<Status> finalCombinedList = combinedList;
            final Map<String, Double> finalScoreMap = scoreMapForLogging;

            // F. Update UI
            new Handler(Looper.getMainLooper()).post(() -> {
                // Check if fragment is still alive
                if (!isAdded())
                    return;

                this.data.clear();
                this.data.addAll(finalCombinedList);

                this.displayItems.clear();
                this.displayItems.addAll(newDisplayItems);

                // Dispatch granular updates
                diffResult.dispatchUpdatesTo(adapter);

                // Log display event (after UI updated)
                TimelineOrderLogger.logTimelineOrder(
                        accountID,
                        TimelineOrderLogger.TIMELINE_ALGORITHMIC,
                        null,
                        finalCombinedList,
                        finalScoreMap,
                        TimelineOrderLogger.EVENT_DISPLAYED,
                        sessionId);

                // Trigger smart button if needed (parent handles the actual UI)
                if (shouldShowButton && parent != null) {
                    parent.showNewPostsButton();
                }
            });
        });
    }

    /**
     * Builds a score map from the score cache for logging purposes.
     * Thread-safe access using ConcurrentHashMap.
     */
    private Map<String, Double> buildScoreMapFromCache(List<Status> posts) {
        Map<String, Double> scoreMap = new java.util.HashMap<>();
        for (Status s : posts) {
            Status content = s.reblog != null ? s.reblog : s;
            if (content.id != null) {
                Double score = scoreCache.get(content.id);
                if (score != null) {
                    scoreMap.put(content.id, score);
                }
            }
        }
        return scoreMap;
    }

    /**
     * Apply algorithm using cached scores when available, falling back to
     * recalculation. Thread-safe cache access.
     */
    private void applyAlgorithmWithCache(List<Status> list) {
        TrendAnalyzer.ServerTrendContext context = this.cachedTrendContext;
        if (context == null)
            context = new TrendAnalyzer.ServerTrendContext(Collections.emptySet(), Collections.emptySet());

        // Build score map from cache, recalculating missing entries
        Map<String, Double> scoreMap = new java.util.HashMap<>();
        for (Status s : list) {
            Status content = s.reblog != null ? s.reblog : s;
            if (content.id == null)
                continue;

            // Thread-safe read from ConcurrentHashMap
            Double cachedScore = scoreCache.get(content.id);

            if (cachedScore != null) {
                scoreMap.put(content.id, cachedScore);
            } else {
                // Calculate and cache
                double score = analyzer.calculatePostHotness(s, context);
                scoreMap.put(content.id, score);
                scoreCache.put(content.id, score);
            }
        }

        Comparator<Status> sorter = FeedEngineImpl.createScoreComparator(scoreMap, null);

        try {
            Collections.sort(list, sorter);
        } catch (Exception e) {
            Log.e(TAG, "Error sorting timeline", e);
            // Fallback to chronological order on error
            list.sort((a, b) -> {
                Status contentA = a.reblog != null ? a.reblog : a;
                Status contentB = b.reblog != null ? b.reblog : b;
                if (contentB.createdAt == null)
                    return -1;
                if (contentA.createdAt == null)
                    return 1;
                return contentB.createdAt.compareTo(contentA.createdAt);
            });
        }
    }

    private void applyAlgorithm(List<Status> list) {
        TrendAnalyzer.ServerTrendContext context = this.cachedTrendContext;
        if (context == null)
            context = new TrendAnalyzer.ServerTrendContext(Collections.emptySet(), Collections.emptySet());

        Map<String, Double> scoreMap = FeedEngineImpl.calculateVelocityScores(list, analyzer, context);
        Comparator<Status> sorter = FeedEngineImpl.createScoreComparator(scoreMap, null);

        try {
            Collections.sort(list, sorter);
        } catch (Exception e) {
            Log.e("AlgoTimeline", "Error sorting timeline", e);
            // Fallback to chronological order on error
            list.sort((a, b) -> {
                Status contentA = a.reblog != null ? a.reblog : a;
                Status contentB = b.reblog != null ? b.reblog : b;
                if (contentB.createdAt == null)
                    return -1;
                if (contentA.createdAt == null)
                    return 1;
                return contentB.createdAt.compareTo(contentA.createdAt);
            });
        }
    }

    private static class DisplayItemDiffCallback extends DiffUtil.Callback {
        private final List<StatusDisplayItem> oldList;
        private final List<StatusDisplayItem> newList;

        DisplayItemDiffCallback(List<StatusDisplayItem> oldList, List<StatusDisplayItem> newList) {
            this.oldList = oldList;
            this.newList = newList;
        }

        @Override
        public int getOldListSize() {
            return oldList.size();
        }

        @Override
        public int getNewListSize() {
            return newList.size();
        }

        @Override
        public boolean areItemsTheSame(int oldItemPosition, int newItemPosition) {
            StatusDisplayItem oldItem = oldList.get(oldItemPosition);
            StatusDisplayItem newItem = newList.get(newItemPosition);
            // Check if they represent the same content
            if (oldItem.parentID != null && newItem.parentID != null) {
                return oldItem.parentID.equals(newItem.parentID) && oldItem.getClass() == newItem.getClass();
            }
            return oldItem.equals(newItem);
        }

        @Override
        public boolean areContentsTheSame(int oldItemPosition, int newItemPosition) {
            return oldList.get(oldItemPosition).equals(newList.get(newItemPosition));
        }
    }
}
