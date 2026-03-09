package org.joinmastodon.android.fragments;

import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.util.LruCache;

import androidx.recyclerview.widget.DiffUtil;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import org.joinmastodon.android.algorithm.FeedEngineImpl;
import org.joinmastodon.android.algorithm.TrendAnalyzer;
import org.joinmastodon.android.api.requests.trends.GetTrendingHashtags;
import org.joinmastodon.android.api.requests.trends.GetTrendingStatuses;
import org.joinmastodon.android.model.Hashtag;
import org.joinmastodon.android.model.Status;
import org.joinmastodon.android.ui.displayitems.StatusDisplayItem;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import me.grishka.appkit.api.Callback;
import me.grishka.appkit.api.ErrorResponse;

public class AlgorithmicTimelineFragment extends HomeTimelineFragment {

    private static final String TAG = "AlgoTimeline";

    private static final int SCORE_CACHE_SIZE = 100;
    private static final int RERANK_WINDOW_SIZE = 50;

    private final TrendAnalyzer analyzer = new TrendAnalyzer();
    private volatile TrendAnalyzer.ServerTrendContext cachedTrendContext;
    private final ExecutorService backgroundExecutor = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "AlgoTimeline-bg");
        t.setDaemon(true);
        return t;
    });

    private final LruCache<String, Double> scoreCache = new LruCache<>(SCORE_CACHE_SIZE);
    private volatile double viewportMean = 0.0;
    private volatile double viewportStdDev = 0.0;
    private volatile long lastTrendFetchTime = 0;
    private static final long TREND_CACHE_DURATION_MS = 5 * 60 * 1000;

    @Override
    public void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        refreshTrendsBackgroundIfNeeded();
    }

    @Override
    public void onDestroy() {
        super.onDestroy();
        backgroundExecutor.shutdownNow();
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

        List<Double> visibleScores = new ArrayList<>();
        Set<String> seenIds = new HashSet<>();

        for (int i = firstVisible; i <= lastVisible && i < displayItems.size(); i++) {
            StatusDisplayItem item = displayItems.get(i);
            if (item.parentID == null || seenIds.contains(item.parentID))
                continue;
            seenIds.add(item.parentID);

            Double score;
            synchronized (scoreCache) {
                score = scoreCache.get(item.parentID);
            }
            if (score != null) {
                visibleScores.add(score);
            }
        }

        if (visibleScores.isEmpty())
            return;

        double sum = 0.0;
        for (Double s : visibleScores) {
            sum += s;
        }
        double mean = sum / visibleScores.size();

        double varianceSum = 0.0;
        for (Double s : visibleScores) {
            varianceSum += (s - mean) * (s - mean);
        }
        double stdDev = Math.sqrt(varianceSum / visibleScores.size());

        this.viewportMean = mean;
        this.viewportStdDev = stdDev;
    }

    private void refreshTrendsBackgroundIfNeeded() {
        long now = System.currentTimeMillis();
        if (cachedTrendContext != null && (now - lastTrendFetchTime) < TREND_CACHE_DURATION_MS) {
            Log.d(TAG, "Trend cache still valid, skipping API call");
            return;
        }
        refreshTrendsBackground();
    }

    private void refreshTrendsBackground() {
        lastTrendFetchTime = System.currentTimeMillis();
        final Set<String> tags = Collections.synchronizedSet(new HashSet<>());
        final Set<String> statuses = Collections.synchronizedSet(new HashSet<>());
        final java.util.concurrent.CountDownLatch latch = new java.util.concurrent.CountDownLatch(2);

        Callback<List<Hashtag>> tagCallback = new Callback<>() {
            @Override
            public void onSuccess(List<Hashtag> result) {
                if (result != null) {
                    for (Hashtag h : result) {
                        if (h.name != null)
                            tags.add(h.name.toLowerCase());
                    }
                }
                latch.countDown();
            }

            @Override
            public void onError(ErrorResponse error) {
                latch.countDown();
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
                latch.countDown();
            }

            @Override
            public void onError(ErrorResponse error) {
                latch.countDown();
            }
        };

        new GetTrendingHashtags(20).setCallback(tagCallback).exec(accountID);
        new GetTrendingStatuses(0, 20).setCallback(statusCallback).exec(accountID);

        backgroundExecutor.execute(() -> {
            try {
                latch.await(5, java.util.concurrent.TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            cachedTrendContext = new TrendAnalyzer.ServerTrendContext(
                    new HashSet<>(tags), new HashSet<>(statuses));
        });
    }

    @Override
    protected void onDataLoaded(List<Status> data, boolean hasMore) {
        if (data == null || data.isEmpty()) {
            super.onDataLoaded(data, hasMore);
            return;
        }

        backgroundExecutor.execute(() -> {
            List<Status> sortedData = new ArrayList<>(data);
            applyAlgorithmWithCache(sortedData);

            new Handler(Looper.getMainLooper()).post(() -> {
                if (!isAdded())
                    return;
                super.onDataLoaded(sortedData, hasMore);
            });
        });
    }

    @Override
    protected void onNewDataAvailable(List<Status> newItems) {
        if (newItems == null || newItems.isEmpty())
            return;

        final List<Status> currentDataSnapshot = new ArrayList<>(this.data);
        final double snapshotMean = this.viewportMean;
        final double snapshotStdDev = this.viewportStdDev;
        final TrendAnalyzer.ServerTrendContext contextSnapshot = this.cachedTrendContext != null
                ? this.cachedTrendContext
                : new TrendAnalyzer.ServerTrendContext(Collections.emptySet(), Collections.emptySet());

        backgroundExecutor.execute(() -> {
            if (!isAdded())
                return;

            Map<String, Double> newScores = FeedEngineImpl.calculateVelocityScores(newItems, analyzer, contextSnapshot);

            synchronized (scoreCache) {
                for (Map.Entry<String, Double> entry : newScores.entrySet()) {
                    scoreCache.put(entry.getKey(), entry.getValue());
                }
            }

            double newMaxScore = 0.0;
            for (Double score : newScores.values()) {
                if (score > newMaxScore)
                    newMaxScore = score;
            }

            final boolean shouldShowButton = newMaxScore > (snapshotMean + snapshotStdDev) && snapshotMean > 0;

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
                return;
            }

            List<Status> combinedList = new ArrayList<>(uniqueNewItems.size() + currentDataSnapshot.size());
            combinedList.addAll(uniqueNewItems);
            combinedList.addAll(currentDataSnapshot);

            if (combinedList.size() > RERANK_WINDOW_SIZE) {
                List<Status> rerankWindow = new ArrayList<>(combinedList.subList(0, RERANK_WINDOW_SIZE));
                List<Status> frozenTail = combinedList.subList(RERANK_WINDOW_SIZE, combinedList.size());

                applyAlgorithmWithCache(rerankWindow);

                combinedList.clear();
                combinedList.addAll(rerankWindow);
                combinedList.addAll(frozenTail);
            } else {
                applyAlgorithmWithCache(combinedList);
            }

            List<StatusDisplayItem> oldDisplayItems = new ArrayList<>(this.displayItems);
            List<StatusDisplayItem> newDisplayItems = new ArrayList<>();
            for (Status s : combinedList) {
                newDisplayItems.addAll(buildDisplayItems(s));
            }

            DiffUtil.DiffResult diffResult = DiffUtil
                    .calculateDiff(new DisplayItemDiffCallback(oldDisplayItems, newDisplayItems));

            new Handler(Looper.getMainLooper()).post(() -> {
                if (!isAdded())
                    return;

                this.data.clear();
                this.data.addAll(combinedList);

                this.displayItems.clear();
                this.displayItems.addAll(newDisplayItems);

                diffResult.dispatchUpdatesTo(adapter);

                if (shouldShowButton && parent != null) {
                    parent.showNewPostsButton();
                }
            });
        });
    }

    private void applyAlgorithmWithCache(List<Status> list) {
        TrendAnalyzer.ServerTrendContext context = this.cachedTrendContext;
        if (context == null)
            context = new TrendAnalyzer.ServerTrendContext(Collections.emptySet(), Collections.emptySet());

        Map<String, Double> scoreMap = new java.util.HashMap<>();
        for (Status s : list) {
            Status content = s.reblog != null ? s.reblog : s;
            if (content.id == null)
                continue;

            Double cachedScore;
            synchronized (scoreCache) {
                cachedScore = scoreCache.get(content.id);
            }

            if (cachedScore != null) {
                scoreMap.put(content.id, cachedScore);
            } else {
                double score = analyzer.calculatePostHotness(s, context);
                scoreMap.put(content.id, score);
                synchronized (scoreCache) {
                    scoreCache.put(content.id, score);
                }
            }
        }

        Comparator<Status> sorter = FeedEngineImpl.createScoreComparator(scoreMap, null);

        try {
            Collections.sort(list, sorter);
        } catch (Exception e) {
            Log.e(TAG, "Error sorting timeline", e);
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
