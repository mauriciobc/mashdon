
package org.joinmastodon.android.fragments;

import android.content.Context;
import android.net.Uri;
import android.os.Bundle;
import android.util.Log;
import android.view.View;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.DiffUtil;
import androidx.recyclerview.widget.RecyclerView;

import org.joinmastodon.android.R;
import org.joinmastodon.android.algorithm.FeedEngine;
import org.joinmastodon.android.algorithm.FeedEngineImpl;
import org.joinmastodon.android.algorithm.FeedResult;
import org.joinmastodon.android.algorithm.MoreLikeThisAnalytics;
import org.joinmastodon.android.api.BackgroundJobCoordinator;
import org.joinmastodon.android.api.session.AccountSessionManager;
import org.joinmastodon.android.api.session.FeedRecipeStorage;
import org.joinmastodon.android.model.FeedRecipe;
import org.joinmastodon.android.model.FilterContext;
import org.joinmastodon.android.model.Status;
import org.joinmastodon.android.ui.displayitems.FeedFocusHeaderDisplayItem;
import org.joinmastodon.android.ui.displayitems.MoreLikeThisHandler;
import org.joinmastodon.android.ui.displayitems.StatusDisplayItem;
import org.joinmastodon.android.utils.TimelineOrderLogger;
import org.joinmastodon.android.workers.TimelineRefreshWorker;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import me.grishka.appkit.api.SimpleCallback;

public class FeedChefTimelineFragment extends StatusListFragment implements MoreLikeThisHandler {
    private static final String TAG = "FeedChefTimeline";
    private static final String REFRESH_JOB_TYPE = "feedchef_refresh";
    private static final long REFRESH_DEBOUNCE_MS = 1000L;

    private FeedRecipe recipe;
    private FeedEngine engine;
    private volatile boolean isEngineShutdown = false;
    private String recipeId;
    private List<String> activeFocusKeywords = new ArrayList<>();
    private String moreLikeThisSourceStatusId = null;
    private Set<String> hotPostIds = new HashSet<>();

    private final Set<String> allSeenPostIds = Collections.synchronizedSet(new LinkedHashSet<>());
    private static final int MAX_SEEN_POSTS_CACHE = 200;

    private final MoreLikeThisAnalytics mltAnalytics = new MoreLikeThisAnalytics();
    private Map<String, Double> accumulatedScores = new java.util.HashMap<>();
    private boolean headerAddedInCurrentBuild = false;

    private final ExecutorService backgroundExecutor = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "FeedChefTF-IDF");
        t.setDaemon(true);
        return t;
    });

    // Background job coordination
    private final AtomicInteger refreshRequestCounter = new AtomicInteger(0);
    private final AtomicReference<String> currentRefreshRequestId = new AtomicReference<>();
    private volatile long lastRefreshTime = 0;

    // Parent reference for hiding new posts button
    private HomeTabFragment parent;

    /**
     * Check if a status is hot (score > P90 threshold).
     * Used by HeaderStatusDisplayItem to show 🔥 badge.
     */
    public boolean isStatusHot(Status status) {
        if (status == null || hotPostIds.isEmpty()) {
            return false;
        }
        Status contentStatus = status.reblog != null ? status.reblog : status;
        return contentStatus.id != null && hotPostIds.contains(contentStatus.id);
    }

    /**
     * Debounced refresh that prevents rapid successive swipes from overwhelming the system.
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
        performRefresh();
    }

    /**
     * Performs the actual refresh with proper request deduplication.
     */
    private void performRefresh() {
        String requestId = "refresh_" + refreshRequestCounter.incrementAndGet();
        String previousRequestId = currentRefreshRequestId.getAndSet(requestId);

        // Cancel any existing background job
        BackgroundJobCoordinator.getInstance().cancelAllJobsOfType(REFRESH_JOB_TYPE);

        // Cancel any pending engine work
        if (engine != null) {
            engine.cancel();
        }

        // Cancel any pending API requests
        if (currentRequest != null) {
            currentRequest.cancel();
            currentRequest = null;
        }
        dataLoading = false;

        // Hide new posts button if visible
        if (parent != null) {
            parent.hideNewPostsButton();
        }

        // Submit background job
        performBackgroundRefresh(requestId);
    }

    /**
     * Performs the actual background refresh work.
     */
    private void performBackgroundRefresh(String requestId) {
        if (isEngineShutdown) {
            Log.d(TAG, "Engine is shut down, ignoring refresh request");
            refreshDone();
            if (refreshLayout != null) {
                refreshLayout.setRefreshing(false);
            }
            return;
        }

        if (recipe == null) {
            Log.e(TAG, "Recipe is null, cannot refresh");
            refreshDone();
            if (refreshLayout != null) {
                refreshLayout.setRefreshing(false);
            }
            return;
        }

        BackgroundJobCoordinator.getInstance().submitBackgroundJob(() -> {
            engine.processFeed(recipe, null, 20, new FeedEngine.FeedEngineCallback() {
                @Override
                public void onStageComplete(FeedEngine.Stage stage, List<Status> intermediate) {
                    // Optional: show progress
                }

                @Override
                public void onComplete(List<Status> finalFeed) {
                    if (getActivity() == null) return;
                    Log.d(TAG, "onComplete: finalFeed size=" + finalFeed.size());
                    finalFeed = deduplicateFeed(finalFeed);
                    boolean more = applyMaxID(finalFeed);
                    AccountSessionManager.get(accountID).filterStatuses(finalFeed, getFilterContext());
                    onDataLoaded(finalFeed, more);
                    refreshDone();
                }

                @Override
                public void onCompleteWithResult(FeedResult result) {
                    // Handle with full result processing
                    handleRefreshResult(result, requestId);
                }

                @Override
                public void onError(Exception e) {
                    if (getActivity() == null) return;
                    Log.d(TAG, "onError: " + e.getMessage());
                    Toast.makeText(getActivity(), "Error: " + e.getMessage(), Toast.LENGTH_LONG).show();
                    onDataLoaded(new ArrayList<>(), false);
                    refreshDone();
                    if (refreshLayout != null) {
                        refreshLayout.setRefreshing(false);
                        refreshLayout.setEnabled(true);
                    }
                }
            });
        }, REFRESH_JOB_TYPE);
    }

    /**
     * Handles the refresh result from the engine.
     */
    private void handleRefreshResult(FeedResult result, String requestId) {
        // Check if this result is still relevant (not superseded by a newer request)
        String currentRequest = currentRefreshRequestId.get();
        if (currentRequest != null && !currentRequest.equals(requestId)) {
            Log.d(TAG, "Stale result ignored (request " + requestId + " vs current " + currentRequest + ")");
            return;
        }

        if (getActivity() == null) return;

        Log.d(TAG, "handleRefreshResult: items size=" + (result.items != null ? result.items.size() : "null"));

        final String sessionId = TimelineOrderLogger.generateSessionId();
        String currentPaginationMaxID = getMaxID();

        // Clear accumulated scores on refresh
        if (currentPaginationMaxID == null) {
            accumulatedScores.clear();
        }

        if (result.scoreMap != null) {
            accumulatedScores.putAll(result.scoreMap);
        }

        // Clear hot post IDs on refresh
        if (currentPaginationMaxID == null) {
            hotPostIds.clear();
        }
        if (result.hotPostIds != null) {
            hotPostIds.addAll(result.hotPostIds);
        }

        // Merge & Deduplicate
        List<Status> mergedFeed = new ArrayList<>();
        List<Status> existingData = getData();

        if (currentPaginationMaxID != null) {
            Set<String> seenContentIds = new HashSet<>();
            List<Status> deduplicatedExisting = new ArrayList<>();
            for (Status s : existingData) {
                String contentId = s.reblog != null ? s.reblog.id : s.id;
                if (seenContentIds.add(contentId)) {
                    deduplicatedExisting.add(s);
                }
            }
            mergedFeed.addAll(deduplicatedExisting);
        }

        if (result.items != null && !result.items.isEmpty()) {
            List<Status> newItems = deduplicateFeed(result.items);
            Set<String> seenContentIds = new HashSet<>();
            List<Status> finalNewItems = new ArrayList<>();
            for (Status s : newItems) {
                String contentId = s.reblog != null ? s.reblog.id : s.id;
                if (seenContentIds.add(contentId)) {
                    finalNewItems.add(s);
                }
            }
            mergedFeed.addAll(finalNewItems);
        }

        // Global Sort by Score then ID
        Collections.sort(mergedFeed, (s1, s2) -> {
            Double score1 = accumulatedScores.getOrDefault(s1.id, 0.0);
            Double score2 = accumulatedScores.getOrDefault(s2.id, 0.0);
            int scoreCompare = Double.compare(score2, score1);
            if (scoreCompare != 0) return scoreCompare;
            return s2.id.compareTo(s1.id);
        });

        TimelineOrderLogger.logTimelineOrder(accountID, TimelineOrderLogger.TIMELINE_FEED_CHEF,
                recipeId, mergedFeed, accumulatedScores, TimelineOrderLogger.EVENT_ORDERED, sessionId);

        // Final Deduplication
        Set<String> seenContentIds = new HashSet<>();
        List<Status> finalDeduplicatedFeed = new ArrayList<>();
        for (Status s : mergedFeed) {
            String uniqueContentId = s.reblog != null ? s.reblog.id : s.id;
            if (seenContentIds.add(uniqueContentId)) {
                finalDeduplicatedFeed.add(s);
            }
        }

        // Update pagination
        super.maxID = result.nextPageMaxID;

        // Update persistent cache
        synchronized (allSeenPostIds) {
            for (Status s : finalDeduplicatedFeed) {
                allSeenPostIds.add(s.id);
                if (s.reblog != null) {
                    allSeenPostIds.add(s.reblog.id);
                }
            }
            if (allSeenPostIds.size() > MAX_SEEN_POSTS_CACHE) {
                java.util.Iterator<String> it = allSeenPostIds.iterator();
                while (allSeenPostIds.size() > MAX_SEEN_POSTS_CACHE && it.hasNext()) {
                    it.next();
                    it.remove();
                }
            }
        }

        // UI Update
        if (currentPaginationMaxID == null) {
            Log.d(TAG, "UI Update: initial load, finalFeed size=" + finalDeduplicatedFeed.size());
            onDataLoaded(finalDeduplicatedFeed, result.hasMore);
            refreshDone();
        } else {
            // Pagination handling
            handlePagination(finalDeduplicatedFeed, result, sessionId);
        }

        if (refreshLayout != null) {
            refreshLayout.setRefreshing(false);
            refreshLayout.setEnabled(true);
        }

        TimelineOrderLogger.logTimelineOrder(accountID, TimelineOrderLogger.TIMELINE_FEED_CHEF,
                recipeId, finalDeduplicatedFeed, accumulatedScores, TimelineOrderLogger.EVENT_DISPLAYED, sessionId);
    }

    /**
     * Handles pagination updates with DiffUtil for smooth UI transitions.
     */
    private void handlePagination(List<Status> finalDeduplicatedFeed, FeedResult result, String sessionId) {
        List<StatusDisplayItem> oldDisplayItems = new ArrayList<>(displayItems);
        List<Status> newData = new ArrayList<>(finalDeduplicatedFeed);
        List<StatusDisplayItem> newDisplayItems = new ArrayList<>();
        for (Status s : newData) {
            newDisplayItems.addAll(buildDisplayItems(s));
        }

        DiffUtil.DiffResult diffResult = DiffUtil.calculateDiff(
                new DisplayItemDiffCallback(oldDisplayItems, newDisplayItems));

        data.clear();
        data.addAll(newData);
        displayItems.clear();
        displayItems.addAll(newDisplayItems);

        final int offset = getMainAdapterOffset();
        diffResult.dispatchUpdatesTo(new androidx.recyclerview.widget.ListUpdateCallback() {
            @Override
            public void onInserted(int position, int count) {
                adapter.notifyItemRangeInserted(position + offset, count);
            }

            @Override
            public void onRemoved(int position, int count) {
                adapter.notifyItemRangeRemoved(position + offset, count);
            }

            @Override
            public void onMoved(int fromPosition, int toPosition) {
                adapter.notifyItemMoved(fromPosition + offset, toPosition + offset);
            }

            @Override
            public void onChanged(int position, int count, Object payload) {
                adapter.notifyItemRangeChanged(position + offset, count, payload);
            }
        });

        onDataLoaded(new ArrayList<>(), result.hasMore);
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
        // Set engine shutdown flag first
        if (engine != null) {
            isEngineShutdown = true;
            engine.shutdown();
        }
        // Shutdown background executor to prevent memory leaks
        if (!backgroundExecutor.isShutdown()) {
            backgroundExecutor.shutdownNow();
        }
        // Cancel all background jobs
        BackgroundJobCoordinator.getInstance().cancelAllJobsOfType(REFRESH_JOB_TYPE);
    }

    public FeedChefTimelineFragment() {
        super();
    }

    @Override
    protected boolean wantsComposeButton() {
        return false; // Use simpler recycler_fragment.xml
    }

    @Override
    public void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setRefreshEnabled(true);
        Log.d("FeedChefTimeline_DIAG", "onCreate called");
    }

    @Override
    public void onAttach(android.app.Activity activity) {
        super.onAttach(activity);
        Log.d("FeedChefTimeline_DIAG", "onAttach: recipeId=" + getArguments().getString("recipe_id"));
        if (getArguments() != null) {
            recipeId = getArguments().getString("recipe_id");
            accountID = getArguments().getString("account");
        }
        // Initialize parent reference
        if (getParentFragment() instanceof HomeTabFragment home) {
            parent = home;
        }
        ensureEngineInitialized(activity);
        loadData();
    }

    /** Ensure recipe and engine are ready for loading */
    private void ensureEngineInitialized(android.content.Context context) {
        if (recipe != null && engine != null)
            return;
        if (accountID != null && recipeId != null) {
            try {
                FeedRecipeStorage storage = new FeedRecipeStorage(context, accountID);
                recipe = storage.getRecipeById(recipeId).orElse(null);

                if (recipe != null && engine == null) {
                    FeedEngineImpl engineImpl = new FeedEngineImpl(accountID);
                    engine = engineImpl;
                    engineImpl.initPreload();

                    if (recipe.kitchen != null && recipe.kitchen.activeFocusKeywords != null) {
                        activeFocusKeywords.clear();
                        activeFocusKeywords.addAll(recipe.kitchen.activeFocusKeywords);
                    }
                }
            } catch (Exception e) {
                Log.e("FeedChefTimeline", "Error initializing engine", e);
            }
        }
    }

    @Override
    public void onViewCreated(android.view.View view, Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);
        Log.d("FeedChefTimeline_DIAG", "onViewCreated: root view=" + view);
        Log.d("FeedChefTimeline_DIAG", "onViewCreated: refreshLayout=" + refreshLayout);
        if (refreshLayout != null) {
            Log.d("FeedChefTimeline_DIAG", "onViewCreated: forcing refreshLayout VISIBLE and enabled");
            refreshLayout.setVisibility(View.VISIBLE);
            refreshLayout.setEnabled(true);
            refreshLayout.setOnRefreshListener(this);
            setRefreshLayoutColors(refreshLayout);
        }

        // Add a one-shot listener to check state after layout pass
        view.getViewTreeObserver()
                .addOnGlobalLayoutListener(new android.view.ViewTreeObserver.OnGlobalLayoutListener() {
                    @Override
                    public void onGlobalLayout() {
                        view.getViewTreeObserver().removeOnGlobalLayoutListener(this);
                        Log.d("FeedChefTimeline_DIAG", "Post-Layout: refreshLayout=" + refreshLayout);
                        if (refreshLayout != null) {
                            Log.d("FeedChefTimeline_DIAG", "Post-Layout: enabled=" + refreshLayout.isEnabled()
                                    + ", refreshing=" + refreshing + ", dataLoading=" + dataLoading);
                        }
                    }
                });

        if (fab != null) {
            fab.setVisibility(View.GONE);
        }

        if (recipe == null && accountID != null && recipeId != null) {
            if (getActivity() != null) {
                Toast.makeText(getActivity(), R.string.error_recipe_not_found, Toast.LENGTH_SHORT).show();
            }
            onDataLoaded(new ArrayList<>(), false);
            if (refreshLayout != null) {
                refreshLayout.setRefreshing(false);
            }
        }
    }

    @Override
    protected void doLoadData(int offset, int count) {
        // Reset the header flag at the start of each load cycle
        headerAddedInCurrentBuild = false;
        
        // refreshing field is set by BaseRecyclerFragment.loadData(boolean)
        String paginationMaxID = refreshing ? null : super.maxID;
        Log.d("FeedChefTimeline_DIAG",
                "doLoadData: offset=" + offset + ", refreshing=" + refreshing + ", paginationMaxID=" + paginationMaxID);
        performEngineLoad(paginationMaxID, count > 0 ? count : 20);
    }

    /**
     * Helper to perform the actual engine call.
     */
    private void performEngineLoad(String paginationMaxID, int requestCount) {
        if (isEngineShutdown) {
            Log.d("FeedChefTimeline", "Engine is shut down, ignoring load request");
            onDataLoaded(new ArrayList<>(), false);
            refreshDone();
            return;
        }
        if (recipe == null) {
            Log.e("FeedChefTimeline", "Recipe is null, cannot load data");
            onDataLoaded(new ArrayList<>(), false);
            refreshDone();
            return;
        }

        engine.processFeed(recipe, paginationMaxID, requestCount, new FeedEngine.FeedEngineCallback() {
            @Override
            public void onStageComplete(FeedEngine.Stage stage, List<Status> intermediate) {
                // Optional: show progress
            }

            @Override
            public void onComplete(List<Status> finalFeed) {
                // Deprecated: use onCompleteWithResult instead
                // This method is kept for backward compatibility but won\'t have hotPostIds
                if (getActivity() == null)
                    return;

                Log.d("FeedChefTimeline_DIAG", "onComplete: finalFeed size=" + finalFeed.size());
                // Deduplicate against existing data to prevent duplicates during pagination
                finalFeed = deduplicateFeed(finalFeed);

                boolean more = applyMaxID(finalFeed);
                org.joinmastodon.android.api.session.AccountSessionManager.get(accountID)
                        .filterStatuses(finalFeed, getFilterContext());
                onDataLoaded(finalFeed, more);
                refreshDone();
            }

            @Override
            public void onCompleteWithResult(FeedResult result) {
                Log.d("FeedChefTimeline_DIAG",
                        "onCompleteWithResult: items size=" + (result.items != null ? result.items.size() : "null"));
                // Generate session ID to group ordered+displayed events
                final String sessionId = TimelineOrderLogger.generateSessionId();

                String currentPaginationMaxID = getMaxID(); // Get the maxID that was used for this specific request

                // 1. Manage Score Accumulation
                // If this is a refresh (paginationMaxID is null), clear previous scores
                if (currentPaginationMaxID == null) { // Check against the maxID used for this load
                    accumulatedScores.clear();
                }

                // Add new scores (if available)
                if (result.scoreMap != null) {
                    accumulatedScores.putAll(result.scoreMap);
                }

                // 2. Manage Hot Post IDs (Badge)
                // If refresh, clear old hot posts, then add new ones
                if (currentPaginationMaxID == null) { // Check against the maxID used for this load
                    hotPostIds.clear();
                }
                if (result.hotPostIds != null) {
                    hotPostIds.addAll(result.hotPostIds);
                }

                // 3. Merge & Deduplicate
                List<Status> mergedFeed = new ArrayList<>();

                List<Status> existingData = getData();

                // If paginating, start with existing data
                // CRITICAL: Deduplicate getData() by content ID to prevent duplicates from
                // previous calls
                if (currentPaginationMaxID != null) { // If this was a pagination request
                    // Deduplicate existing data by content ID before adding to mergedFeed
                    Set<String> seenContentIds = new HashSet<>();
                    List<Status> deduplicatedExisting = new ArrayList<>();
                    for (Status s : existingData) {
                        String contentId = s.reblog != null ? s.reblog.id : s.id;
                        if (seenContentIds.add(contentId)) {
                            deduplicatedExisting.add(s);
                        }
                    }
                    mergedFeed.addAll(deduplicatedExisting);
                }

                // Append new items
                if (result.items != null && !result.items.isEmpty()) {
                    // Deduplicate new items against existing data AND against themselves (by
                    // content ID)
                    List<Status> newItems = deduplicateFeed(result.items);

                    // Additional deduplication: Remove duplicates within newItems by content ID
                    Set<String> seenContentIds = new HashSet<>();
                    List<Status> finalNewItems = new ArrayList<>();
                    for (Status s : newItems) {
                        String contentId = s.reblog != null ? s.reblog.id : s.id;
                        if (seenContentIds.add(contentId)) {
                            finalNewItems.add(s);
                        }
                    }

                    mergedFeed.addAll(finalNewItems);
                }

                // 4. Global Sort by Score then ID (Deterministic Fallback)
                Collections.sort(mergedFeed, (s1, s2) -> {
                    // Check logic: High score first (descending)
                    Double score1 = accumulatedScores.getOrDefault(s1.id, 0.0);
                    Double score2 = accumulatedScores.getOrDefault(s2.id, 0.0);

                    int scoreCompare = Double.compare(score2, score1);
                    if (scoreCompare != 0) {
                        return scoreCompare;
                    }
                    // Fallback to ID (Newer first for stability within same score)
                    return s2.id.compareTo(s1.id);
                });

                // Log ordering event (after sorting)
                TimelineOrderLogger.logTimelineOrder(
                        accountID,
                        TimelineOrderLogger.TIMELINE_FEED_CHEF,
                        recipeId,
                        mergedFeed,
                        accumulatedScores,
                        TimelineOrderLogger.EVENT_ORDERED,
                        sessionId);

                // 4.5. Final Deduplication: Remove any duplicates from mergedFeed before
                // passing to UI
                // IMPORTANT: Deduplicate by CONTENT ID (reblog.id if exists)
                Set<String> seenContentIds = new HashSet<>();
                List<Status> finalDeduplicatedFeed = new ArrayList<>();

                for (Status s : mergedFeed) {
                    // Determine the unique content ID (use reblog ID if it exists)
                    String uniqueContentId = s.reblog != null ? s.reblog.id : s.id;

                    // Check if we\'ve already added this CONTENT (not just this status ID)
                    if (seenContentIds.add(uniqueContentId)) {
                        finalDeduplicatedFeed.add(s);
                    }
                }

                // 5. Update next page cursor
                FeedChefTimelineFragment.super.maxID = result.nextPageMaxID;

                // Update persistent cache
                synchronized (allSeenPostIds) {
                    for (Status s : finalDeduplicatedFeed) {
                        allSeenPostIds.add(s.id);
                        if (s.reblog != null) {
                            allSeenPostIds.add(s.reblog.id);
                        }
                    }

                    // Limit cache size to prevent memory issues
                    if (allSeenPostIds.size() > MAX_SEEN_POSTS_CACHE) {
                        java.util.Iterator<String> it = allSeenPostIds.iterator();
                        while (allSeenPostIds.size() > MAX_SEEN_POSTS_CACHE && it.hasNext()) {
                            it.next();
                            it.remove();
                        }
                    }
                }

                // 6. UI Update
                if (currentPaginationMaxID == null) { // If this was an initial load/refresh
                    Log.d("FeedChefTimeline_DIAG",
                            "UI Update: initial load, finalFeed size=" + finalDeduplicatedFeed.size());
                    onDataLoaded(finalDeduplicatedFeed, result.hasMore);
                    refreshDone();
                } else {
                    // Pagination: Use DiffUtil for granular updates
                    // Capture old state
                    List<StatusDisplayItem> oldDisplayItems = new ArrayList<>(displayItems);

                    // Build new data and display items
                    List<Status> newData = new ArrayList<>(finalDeduplicatedFeed);
                    List<StatusDisplayItem> newDisplayItems = new ArrayList<>();
                    for (Status s : newData) {
                        newDisplayItems.addAll(buildDisplayItems(s));
                    }

                    DiffUtil.DiffResult diffResult = DiffUtil
                            .calculateDiff(new DisplayItemDiffCallback(oldDisplayItems, newDisplayItems));

                    // Apply changes to local lists
                    data.clear();
                    data.addAll(newData);

                    displayItems.clear();
                    displayItems.addAll(newDisplayItems);

                    // Dispatch granular updates to the adapter
                    // Note: we need to account for the header offset (1) if dispatching directly to
                    // the list
                    final int offset = getMainAdapterOffset();
                    diffResult.dispatchUpdatesTo(new androidx.recyclerview.widget.ListUpdateCallback() {
                        @Override
                        public void onInserted(int position, int count) {
                            adapter.notifyItemRangeInserted(position + offset, count);
                        }

                        @Override
                        public void onRemoved(int position, int count) {
                            adapter.notifyItemRangeRemoved(position + offset, count);
                        }

                        @Override
                        public void onMoved(int fromPosition, int toPosition) {
                            adapter.notifyItemMoved(fromPosition + offset, toPosition + offset);
                        }

                        @Override
                        public void onChanged(int position, int count, Object payload) {
                            adapter.notifyItemRangeChanged(position + offset, count, payload);
                        }
                    });

                    // Manually satisfy the loading state and notify base class
                    // This ensures that the base class knows loading is done and updates hasMore
                    // state
                    onDataLoaded(new ArrayList<>(), result.hasMore);
                }

                if (refreshLayout != null) {
                    Log.d("FeedChefTimeline_DIAG",
                            "UI Update complete: refreshLayout enabled=" + refreshLayout.isEnabled() + ", refreshing="
                                    + refreshing + ", visibility=" + refreshLayout.getVisibility());
                    refreshLayout.setRefreshing(false);
                    refreshLayout.setEnabled(true);
                    // Force visibility if it stayed GONE
                    if (refreshLayout.getVisibility() != View.VISIBLE) {
                        Log.d("FeedChefTimeline_DIAG", "UI Update: forcing refreshLayout VISIBLE");
                        refreshLayout.setVisibility(View.VISIBLE);
                    }
                }

                // Log display event (after UI updated)
                TimelineOrderLogger.logTimelineOrder(
                        accountID,
                        TimelineOrderLogger.TIMELINE_FEED_CHEF,
                        recipeId,
                        finalDeduplicatedFeed,
                        accumulatedScores,
                        TimelineOrderLogger.EVENT_DISPLAYED,
                        sessionId);
            }

            @Override
            public void onError(Exception e) {
                if (getActivity() == null)
                    return;
                Log.d("FeedChefTimeline_DIAG", "onError: " + e.getMessage());
                Toast.makeText(getActivity(), "Error: " + e.getMessage(), Toast.LENGTH_LONG).show();
                onDataLoaded(new ArrayList<>(), false);
                refreshDone();
                if (refreshLayout != null) {
                    Log.d("FeedChefTimeline_DIAG", "onError: enabling refreshLayout");
                    refreshLayout.setRefreshing(false);
                    refreshLayout.setEnabled(true);
                }
            }
        });
    }

    @Override
    protected List<StatusDisplayItem> buildDisplayItems(Status s) {
        List<StatusDisplayItem> items = super.buildDisplayItems(s);
        
        // Add the "More Like This" header as the first item if active
        // Use a flag to ensure we only add it once per build cycle
        boolean shouldShow = shouldShowMoreLikeThisHeader();
        
        Log.d("MoreLikeThis", "buildDisplayItems: shouldShow=" + shouldShow + 
              ", headerAlreadyAdded=" + headerAddedInCurrentBuild +
              ", hasKeywords=" + !activeFocusKeywords.isEmpty() +
              ", keywords=" + activeFocusKeywords +
              ", hasHashtags=" + (recipe != null && recipe.kitchen != null && 
                                  recipe.kitchen.activeFocusHashtags != null &&
                                  !recipe.kitchen.activeFocusHashtags.isEmpty()) +
              ", hashtags=" + (recipe != null && recipe.kitchen != null ? 
                              recipe.kitchen.activeFocusHashtags : "null"));
        
        if (shouldShow && !headerAddedInCurrentBuild) {
            List<String> chips = getHeaderChips();
            Log.d("MoreLikeThis", "Adding header with chips: " + chips);
            items.add(0, new FeedFocusHeaderDisplayItem(this, chips));
            headerAddedInCurrentBuild = true;
        }
        
        return items;
    }

    @Override
    protected RecyclerView.Adapter getAdapter() {
        // No longer using a fixed header - it will be added as a display item instead
        return super.getAdapter();
    }

    @Override
    protected int getMainAdapterOffset() {
        // No offset needed since we're not using MergeRecyclerAdapter
        return 0;
    }

    /**
     * Update the header display by refreshing the first item.
     * This triggers a rebuild of display items which will include/exclude the header.
     */
    private void updateHeader() {
        // Trigger a refresh of the first item to update the header
        if (!data.isEmpty() && adapter != null) {
            adapter.notifyItemChanged(0);
        }
    }

    /**
     * Check if the "More Like This" header should be shown.
     * Header is now a display item that scrolls with content.
     */
    private boolean shouldShowMoreLikeThisHeader() {
        boolean hasKeywords = !activeFocusKeywords.isEmpty();
        boolean hasHashtags = recipe != null && recipe.kitchen != null
                && recipe.kitchen.activeFocusHashtags != null
                && !recipe.kitchen.activeFocusHashtags.isEmpty();
        return hasKeywords || hasHashtags;
    }

    /**
     * Get the chips to display in the header (hashtags + keywords).
     */
    private List<String> getHeaderChips() {
        List<String> chips = new ArrayList<>();
        
        // Add hashtags first (with # prefix)
        if (recipe != null && recipe.kitchen != null && recipe.kitchen.activeFocusHashtags != null) {
            for (String hashtag : recipe.kitchen.activeFocusHashtags) {
                chips.add("#" + hashtag);
            }
        }
        
        // Add keywords
        chips.addAll(activeFocusKeywords);
        
        return chips;
    }

    @Override
    protected void onShown() {
        super.onShown();
        Log.d("FeedChefTimeline_DIAG", "onShown: refreshLayout=" + refreshLayout);
        if (refreshLayout != null) {
            Log.d("FeedChefTimeline_DIAG",
                    "onShown: visibility=" + refreshLayout.getVisibility() + ", enabled=" + refreshLayout.isEnabled());
        }
        if (!loaded && !dataLoading) {
            loadData();
        }
    }

    @Override
    protected void onHidden() {
        super.onHidden();
        Log.d("FeedChefTimeline_DIAG", "onHidden");
    }

    @Override
    public void onRefresh() {
        Log.d(TAG, "onRefresh triggered!");
        // Use debounced refresh to prevent rapid successive swipes
        debouncedRefresh();
    }

    @Override
    protected FilterContext getFilterContext() {
        return FilterContext.HOME;
    }

    @Override
    public Uri getWebUri(Uri.Builder base) {
        return null;
    }

    @Override
    protected void onStatusCreated(Status status) {
        // Track reply engagement for "More Like This" analytics when a reply is
        // successfully posted
        if (status != null && status.inReplyToId != null && isMoreLikeThisActive()) {
            // Only track if the replied-to status is in the current feed
            Status repliedToStatus = getStatusByID(status.inReplyToId);
            if (repliedToStatus != null) {
                mltAnalytics.trackEngagement(status.inReplyToId, "reply");
            }
        }
        // Call super to maintain default behavior (currently empty, but good practice)
        super.onStatusCreated(status);
    }

    // ==================== MoreLikeThisHandler Implementation ====================

    @Override
    public boolean canHandleMoreLikeThis() {
        return recipe != null && engine instanceof FeedEngineImpl;
    }

    @Override
    public void onMoreLikeThis(Status status) {
        android.util.Log.d("MoreLikeThis", "FeedChefTimelineFragment.onMoreLikeThis called");
        if (!canHandleMoreLikeThis() || status == null || recipe == null) {
            android.util.Log.w("MoreLikeThis", "Cannot handle or status/recipe is null");
            return;
        }

        // Store the source status ID
        moreLikeThisSourceStatusId = status.id;

        // Start analytics session for tracking user interactions
        mltAnalytics.startSession(status.id);

        // Extract hashtags from status.tags (priority 1 - works on all instances)
        List<String> hashtagsList = new ArrayList<>();
        Status contentStatus = status.getContentStatus();
        if (contentStatus.tags != null && !contentStatus.tags.isEmpty()) {
            for (org.joinmastodon.android.model.Hashtag tag : contentStatus.tags) {
                if (tag.name != null && !tag.name.isEmpty()) {
                    hashtagsList.add(tag.name.toLowerCase());
                }
            }
            // Limit to top 3 hashtags (most relevant)
            if (hashtagsList.size() > 3) {
                hashtagsList = hashtagsList.subList(0, 3);
            }
            android.util.Log.d("MoreLikeThis", "Extracted hashtags: " + hashtagsList);
        }
        // Make final for lambda
        final List<String> hashtags = new ArrayList<>(hashtagsList);

        // Get current feed for TF-IDF calculation
        List<Status> currentFeed = new ArrayList<>(getData());
        // Note: preloadedData is not directly accessible, but getData() should include
        // it
        // If feed is empty, TF-IDF will still work (just with empty corpus)

        // Ensure recipe.kitchen exists
        if (recipe.kitchen == null) {
            recipe.kitchen = new FeedRecipe.KitchenConfig();
        }

        // Extract keywords using TF-IDF in background thread (CPU-bound operation)
        if (engine instanceof FeedEngineImpl feedEngineImpl) {
            // FIX BUG1: Don\'t clear keywords/hashtags until after successful save
            // This preserves state if activity is destroyed during extraction

            // Extract keywords in background to avoid blocking UI
            backgroundExecutor.execute(() -> {
                try {
                    // Use TF-IDF extraction (proper implementation, not split!)
                    List<String> extractedKeywords = feedEngineImpl.extractFocusKeywords(
                            contentStatus, currentFeed, 5);

                    // Post result back to UI thread
                    if (getActivity() != null) {
                        getActivity().runOnUiThread(() -> {
                            // FIX BUG1: Update local state and recipe together, then save atomically
                            activeFocusKeywords.clear();
                            activeFocusKeywords.addAll(extractedKeywords);

                            // Save hashtags (priority), keywords, and source status ID to recipe
                            recipe.kitchen.activeFocusHashtags = hashtags.isEmpty() ? null : new ArrayList<>(hashtags);
                            recipe.kitchen.activeFocusKeywords = activeFocusKeywords.isEmpty() ? null
                                    : new ArrayList<>(activeFocusKeywords);
                            recipe.kitchen.activeFocusSourceStatusId = moreLikeThisSourceStatusId;

                            android.util.Log.d("MoreLikeThis", "Extracted keywords via TF-IDF: " + activeFocusKeywords);
                            android.util.Log.d("MoreLikeThis", "Extracted hashtags: " + hashtags);

                            // FIX BUG1: Save recipe immediately after updating state (before UI update)
                            android.util.Log.d("MoreLikeThis",
                                    "FIX_BUG1: About to save recipe (hasKeywords=" + !activeFocusKeywords.isEmpty()
                                            + ", hasHashtags=" + (recipe.kitchen.activeFocusHashtags != null
                                                    && !recipe.kitchen.activeFocusHashtags.isEmpty())
                                            + ")");
                            // This ensures state is persisted even if activity is destroyed during UI
                            // update
                            try {
                                FeedRecipeStorage storage = new FeedRecipeStorage(getActivity(), accountID);
                                storage.saveRecipe(recipe);
                                android.util.Log.d("MoreLikeThis", "FIX_BUG1: Recipe saved successfully");
                            } catch (Exception e) {
                                android.util.Log.e("MoreLikeThis", "FIX_BUG1: Error saving recipe", e);
                            }

                            // Update UI and refresh feed
                            boolean hasData = !activeFocusKeywords.isEmpty()
                                    || (recipe.kitchen.activeFocusHashtags != null
                                            && !recipe.kitchen.activeFocusHashtags.isEmpty());
                            // FIX BUG2: Only refresh if we have data (keywords or hashtags)
                            // This makes success path consistent with error path
                            android.util.Log.d("MoreLikeThis",
                                    "FIX_BUG2: Success path - hasData=" + hasData + ", willRefresh=" + hasData);
                            if (hasData) {
                                refresh();
                            }
                        });
                    } else {
                    }
                } catch (Exception e) {
                    android.util.Log.e("MoreLikeThis", "Error extracting keywords via TF-IDF", e);
                    // Fallback: use hashtags only if TF-IDF fails
                    if (getActivity() != null) {
                        getActivity().runOnUiThread(() -> {
                            // FIX BUG1: Only update state if we have hashtags to save
                            // If no hashtags, preserve previous state (don\'t clear)
                            if (!hashtags.isEmpty()) {
                                activeFocusKeywords.clear();
                                recipe.kitchen.activeFocusHashtags = new ArrayList<>(hashtags);
                                recipe.kitchen.activeFocusKeywords = null;
                                recipe.kitchen.activeFocusSourceStatusId = moreLikeThisSourceStatusId;

                                try {
                                    FeedRecipeStorage storage = new FeedRecipeStorage(getActivity(), accountID);
                                    storage.saveRecipe(recipe);
                                } catch (Exception saveError) {
                                    android.util.Log.e("MoreLikeThis", "Error saving recipe", saveError);
                                }
                            }

                            updateHeader();
                            boolean hasData = !hashtags.isEmpty();
                            // FIX BUG2: Already consistent - only refresh if we have data
                            android.util.Log.d("MoreLikeThis", "FIX_BUG2: Error path - hasHashtags="
                                    + !hashtags.isEmpty() + ", willRefresh=" + hasData);
                            if (!hashtags.isEmpty()) {
                                refresh();
                            }
                        });
                    }
                }
            });
        } else {
            // Fallback if engine is not FeedEngineImpl
            android.util.Log.w("MoreLikeThis", "Engine is not FeedEngineImpl, using hashtags only");
            activeFocusKeywords.clear();
            recipe.kitchen.activeFocusHashtags = hashtags.isEmpty() ? null : new ArrayList<>(hashtags);
            recipe.kitchen.activeFocusKeywords = null;
            recipe.kitchen.activeFocusSourceStatusId = moreLikeThisSourceStatusId;

            try {
                FeedRecipeStorage storage = new FeedRecipeStorage(getActivity(), accountID);
                storage.saveRecipe(recipe);
            } catch (Exception e) {
                android.util.Log.e("MoreLikeThis", "Error saving recipe", e);
            }

            updateHeader();
            if (!hashtags.isEmpty()) {
                refresh();
            }
        }
    }

    @Override
    public void onClearMoreLikeThis() {
        // End analytics session and log metrics before clearing state
        mltAnalytics.logSessionEnd();

        activeFocusKeywords.clear();
        moreLikeThisSourceStatusId = null;

        // Clear keywords and hashtags from the recipe as well
        if (recipe != null && recipe.kitchen != null) {
            recipe.kitchen.activeFocusKeywords = null;
            recipe.kitchen.activeFocusHashtags = null;
            recipe.kitchen.activeFocusSourceStatusId = null;
            android.util.Log.d("MoreLikeThis", "Cleared focus keywords, hashtags and source status ID from recipe");

            // Save recipe to persist the clear
            try {
                FeedRecipeStorage storage = new FeedRecipeStorage(getActivity(), accountID);
                storage.saveRecipe(recipe);
            } catch (Exception e) {
                android.util.Log.e("MoreLikeThis", "Error saving recipe after clear", e);
            }
        }

        updateHeader();
        refresh();
    }

    @Override
    public List<String> getActiveFocusKeywords() {
        return activeFocusKeywords;
    }

    @Override
    public String getMoreLikeThisSourceStatusId() {
        return moreLikeThisSourceStatusId;
    }

    /**
     * Deduplicates a feed against existing data to prevent duplicate posts
     * when paginating or using "More Like This" feature.
     * 
     * @param incomingFeed The newly fetched feed items
     * @return A filtered list with duplicates removed
     */
    private List<Status> deduplicateFeed(List<Status> incomingFeed) {
        if (incomingFeed == null || incomingFeed.isEmpty()) {
            return incomingFeed != null ? incomingFeed : new ArrayList<>();
        }

        // Build set of existing status IDs (including reblogged statuses) from current
        // session
        List<Status> existingData = getData();
        Set<String> existingIds = new HashSet<>();
        for (Status s : existingData) {
            existingIds.add(s.id);
            if (s.reblog != null) {
                existingIds.add(s.reblog.id);
            }
        }

        // Also check against persistent cache of all seen posts (across all refreshs)
        // This is the key fix: even if getData() is empty in a refresh, we still filter
        // against posts that were shown in previous refreshs
        // Thread-safe: Synchronize snapshot of allSeenPostIds to prevent concurrent
        // modification
        Set<String> allIdsToCheck;
        synchronized (allSeenPostIds) {
            allIdsToCheck = new HashSet<>(existingIds);
            allIdsToCheck.addAll(allSeenPostIds);
        }

        // Filter out duplicates
        List<Status> deduplicated = new ArrayList<>();
        for (Status s : incomingFeed) {
            String contentId = s.reblog != null ? s.reblog.id : s.id;
            // Check against both current session data AND persistent cache
            if (!allIdsToCheck.contains(s.id) && !allIdsToCheck.contains(contentId)) {
                deduplicated.add(s);
            }
        }

        return deduplicated;
    }

    /**
     * Check if "More Like This" focus is currently active.
     * Used by FooterStatusDisplayItem to track engagements.
     */
    public boolean isMoreLikeThisActive() {
        return moreLikeThisSourceStatusId != null && mltAnalytics.isSessionActive();
    }

    /**
     * Get the analytics tracker for "More Like This" feature.
     * Used by FooterStatusDisplayItem to track engagements.
     */
    public MoreLikeThisAnalytics getMoreLikeThisAnalytics() {
        return mltAnalytics;
    }

    /**
     * Track that a post was displayed during an active "More Like This" session.
     * Called by scroll listener or when binding status items.
     */
    public void trackMoreLikeThisImpression(String statusId) {
        if (isMoreLikeThisActive() && statusId != null) {
            mltAnalytics.trackImpression(statusId);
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
            // This is a shallow equal check for DisplayItem properties
            return oldList.get(oldItemPosition).equals(newList.get(newItemPosition));
        }
    }
}
