package org.joinmastodon.android.fragments;

import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import androidx.recyclerview.widget.DiffUtil;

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

    private final TrendAnalyzer analyzer = new TrendAnalyzer();
    private volatile TrendAnalyzer.ServerTrendContext cachedTrendContext;
    private final ExecutorService backgroundExecutor = Executors.newSingleThreadExecutor();

    @Override
    public void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        // Kick off trend fetching immediately, independent of timeline
        refreshTrendsBackground();
    }

    @Override
    public void onDestroy() {
        super.onDestroy();
        // Kill tasks if user leaves to prevent leaks
        backgroundExecutor.shutdownNow();
    }

    private void refreshTrendsBackground() {
        final Set<String> tags = Collections.synchronizedSet(new HashSet<>());
        final Set<String> statuses = Collections.synchronizedSet(new HashSet<>());

        Callback<List<Hashtag>> tagCallback = new Callback<>() {
            @Override
            public void onSuccess(List<Hashtag> result) {
                if (result != null) {
                    for (Hashtag h : result) {
                        if (h.name != null) tags.add(h.name.toLowerCase());
                    }
                }
                updateTrendContext(tags, statuses);
            }
            @Override public void onError(ErrorResponse error) {}
        };

        Callback<List<Status>> statusCallback = new Callback<>() {
            @Override
            public void onSuccess(List<Status> result) {
                if (result != null) {
                    for (Status s : result) {
                        if (s.id != null) statuses.add(s.id);
                    }
                }
                updateTrendContext(tags, statuses);
            }
            @Override public void onError(ErrorResponse error) {}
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

        // Offload sorting to background thread
        backgroundExecutor.execute(() -> {
            List<Status> sortedData = new ArrayList<>(data);
            applyAlgorithm(sortedData);

            new Handler(Looper.getMainLooper()).post(() -> {
                if (!isAdded()) return;
                super.onDataLoaded(sortedData, hasMore);
            });
        });
    }

    @Override
    protected void onNewDataAvailable(List<Status> newItems) {
        // 1. Quick sanity check
        if (newItems == null || newItems.isEmpty()) return;

        // 2. Offload to Executor
        backgroundExecutor.execute(() -> {
            if (!isAdded()) return;

            // A. Prepare new list
            List<Status> currentList = new ArrayList<>(this.data);
            List<Status> combinedList = new ArrayList<>(currentList);
            combinedList.addAll(0, newItems);

            // B. Apply Algorithm (Using CACHED context, no waiting)
            applyAlgorithm(combinedList);

            // C. Calculate Diff (Crucial for performance)
            // Since the adapter uses displayItems, we diff those.
            List<StatusDisplayItem> oldDisplayItems = new ArrayList<>(this.displayItems);
            List<StatusDisplayItem> newDisplayItems = new ArrayList<>();
            for (Status s : combinedList) {
                newDisplayItems.addAll(buildDisplayItems(s));
            }

            DiffUtil.DiffResult diffResult = DiffUtil.calculateDiff(new DisplayItemDiffCallback(oldDisplayItems, newDisplayItems));

            // D. Update UI
            new Handler(Looper.getMainLooper()).post(() -> {
                // Check if fragment is still alive
                if (!isAdded()) return;

                this.data.clear();
                this.data.addAll(combinedList);

                this.displayItems.clear();
                this.displayItems.addAll(newDisplayItems);

                // Dispatch granular updates
                diffResult.dispatchUpdatesTo(adapter);
            });
        });
    }

    private void applyAlgorithm(List<Status> list) {
        TrendAnalyzer.ServerTrendContext context = this.cachedTrendContext;
        if (context == null) context = new TrendAnalyzer.ServerTrendContext(Collections.emptySet(), Collections.emptySet());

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
                if (contentB.createdAt == null) return -1;
                if (contentA.createdAt == null) return 1;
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
