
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
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import me.grishka.appkit.api.SimpleCallback;

public class FeedChefTimelineFragment extends StatusListFragment implements MoreLikeThisHandler {
    private static final String TAG = "FeedChef_UI";
    private static final long REFRESH_DEBOUNCE_MS = 1000L;

    private FeedRecipe recipe;
    private FeedEngine engine;
    private volatile boolean isEngineShutdown = false;
    private String recipeId;
    private List<String> activeFocusKeywords = new ArrayList<>();
    private String moreLikeThisSourceStatusId = null;
    private final Set<String> hotPostIds = ConcurrentHashMap.newKeySet();

    private final Set<String> allSeenPostIds = Collections.synchronizedSet(new LinkedHashSet<>());
    private static final int MAX_SEEN_POSTS_CACHE = 200;

    private final MoreLikeThisAnalytics mltAnalytics = new MoreLikeThisAnalytics();
    private final Map<String, Double> accumulatedScores = new ConcurrentHashMap<>();
    private boolean headerAddedInCurrentBuild = false;

    // Flag para controlar se é o primeiro carregamento
    private boolean isFirstLoad = true;

    private final ExecutorService backgroundExecutor = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "FeedChefTF-IDF");
        t.setDaemon(true);
        return t;
    });

    // Background job coordination
    private final AtomicInteger refreshRequestCounter = new AtomicInteger(0);
    private final AtomicReference<String> currentRefreshRequestId = new AtomicReference<>();
    private volatile long lastRefreshTime = 0;

    // Coordination flags to prevent duplicate operations
    private volatile boolean refreshInProgress = false;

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
     * Debounced refresh that prevents rapid successive swipes from overwhelming the
     * system.
     */
    private void debouncedRefresh() {
        long now = System.currentTimeMillis();
        if (refreshInProgress || dataLoading) {
            Log.d(TAG, "Refresh debounced (already in progress)");
            if (refreshLayout != null) {
                refreshLayout.setRefreshing(false);
            }
            return;
        }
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
        if (refreshInProgress) {
            Log.d(TAG, "Refresh already in progress, ignoring");
            if (refreshLayout != null) {
                refreshLayout.setRefreshing(false);
            }
            return;
        }
        refreshInProgress = true;

        try {
            String requestId = "refresh_" + refreshRequestCounter.incrementAndGet();
            currentRefreshRequestId.getAndSet(requestId);

            // Cancel any existing background job
            // BackgroundJobCoordinator.getInstance().cancelAllJobsOfType(REFRESH_JOB_TYPE);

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
        } catch (Exception e) {
            refreshInProgress = false;
            refreshDone();
            Log.e(TAG, "Error in performRefresh", e);
            throw e;
        }
    }

    /**
     * Performs the actual background refresh work.
     * No refresh (swipe), uses FeedEngine directly.
     */
    private void performBackgroundRefresh(String requestId) {
        if (isEngineShutdown) {
            Log.d(TAG, "Engine is shut down, ignoring refresh request");
            refreshInProgress = false;
            refreshDone();
            if (refreshLayout != null) {
                refreshLayout.setRefreshing(false);
            }
            return;
        }

        if (recipe == null) {
            Log.e(TAG, "Recipe is null, cannot refresh");
            refreshInProgress = false;
            refreshDone();
            if (refreshLayout != null) {
                refreshLayout.setRefreshing(false);
            }
            return;
        }

        String minId = null;
        if (!data.isEmpty()) {
            // For Mastodon IDs, lexically larger means newer.
            // Usually the top item is the newest.
            // We can pass the ID of the first item as minId (since_id).
            // However, `data` might contain pinned items not strictly in ID order?
            // Assuming first item is a good proxy for "newest we have"
            minId = data.get(0).id;
            if (data.get(0).reblog != null) {
                // If it's a reblog, use the reblog id itself for pagination logic if needed,
                // but usually status IDs are what matters.
                // Mastodon API typically expects status IDs.
            }
        }

        Log.d(TAG, "Refreshing timeline: fetching new posts since " + minId);

        // Call engine directly. No manual thread/job coordination needed as FeedEngine
        // handles it.
        // We pass '40' to fetch enough items.
        engine.processFeed(recipe, null, minId, 40, createStandardCallback(requestId));
    }

    /**
     * Cria um callback padrão para processamento normal.
     */
    private FeedEngine.FeedEngineCallback createStandardCallback(String requestId) {
        return new FeedEngine.FeedEngineCallback() {
            @Override
            public void onStageComplete(FeedEngine.Stage stage, List<Status> intermediate) {
            }

            @Override
            public void onComplete(List<Status> finalFeed) {
                if (getActivity() == null)
                    return;
                finalFeed = deduplicateFeed(finalFeed);
                boolean more = applyMaxID(finalFeed);
                AccountSessionManager.get(accountID).filterStatuses(finalFeed, getFilterContext());
                onDataLoaded(finalFeed, more);
                refreshDone();
            }

            @Override
            public void onCompleteWithResult(FeedResult result) {
                handleRefreshResult(result, requestId);
            }

            @Override
            public void onError(Exception e) {
                if (getActivity() == null) {
                    refreshInProgress = false;
                    return;
                }
                Log.e(TAG, "onError", e);
                Toast.makeText(getActivity(), R.string.load_error_generic, Toast.LENGTH_LONG).show();
                onDataLoaded(new ArrayList<>(), false);
                refreshDone();
                if (refreshLayout != null) {
                    refreshLayout.setRefreshing(false);
                    refreshLayout.setEnabled(true);
                }
            }
        };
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

        if (getActivity() == null) {
            refreshInProgress = false;
            return;
        }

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
            // Deduplicar dados existentes por contentId usando método helper
            List<Status> deduplicatedExisting = deduplicateByContentId(existingData);
            mergedFeed.addAll(deduplicatedExisting);
        }

        if (result.items != null && !result.items.isEmpty()) {
            List<Status> newItems = deduplicateFeed(result.items);
            // Deduplicar por contentId usando método helper
            List<Status> finalNewItems = deduplicateByContentId(newItems);
            mergedFeed.addAll(finalNewItems);
        }

        // Global Sort by Score then ID usando método helper
        sortPostsByScore(mergedFeed, new java.util.HashMap<>());

        TimelineOrderLogger.logTimelineOrder(accountID, TimelineOrderLogger.TIMELINE_FEED_CHEF,
                recipeId, mergedFeed, new java.util.HashMap<>(accumulatedScores), TimelineOrderLogger.EVENT_ORDERED,
                sessionId);

        // Final Deduplication usando método helper
        List<Status> finalDeduplicatedFeed = deduplicateByContentId(mergedFeed);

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
        if (result.isIncrementalUpdate) {
            handleIncrementalMerge(finalDeduplicatedFeed, result, sessionId);
        } else if (currentPaginationMaxID == null) {
            Log.d(TAG, "UI Update: initial load, finalFeed size=" + finalDeduplicatedFeed.size());
            onDataLoaded(finalDeduplicatedFeed, result.hasMore);
            isFirstLoad = false; // Mark as loaded after first successful Pass 1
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
                recipeId, finalDeduplicatedFeed, new java.util.HashMap<>(accumulatedScores),
                TimelineOrderLogger.EVENT_DISPLAYED, sessionId);

        // Reset refresh flag after processing is complete
        refreshInProgress = false;
    }

    @Override
    public void refreshDone() {
        super.refreshDone();
        refreshInProgress = false;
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

    /**
     * Handles Pass 2 incremental update by merging new posts without disrupting
     * scroll.
     */
    private void handleIncrementalMerge(List<Status> newFeed, FeedResult result, String sessionId) {
        if (getActivity() == null)
            return;

        Log.d(TAG, "handleIncrementalMerge: merging " + newFeed.size() + " posts");

        // FeedResult already comes with the merged and sorted list from the engine in
        // Pass 2
        // because FeedEngineImpl.processExtendedMode passes the extended pantry through
        // the pipeline.
        // So we just need to use DiffUtil to update the UI smoothly.

        handlePagination(newFeed, result, sessionId);

        // Ensure refresh layout is stopped
        if (refreshLayout != null) {
            refreshLayout.setRefreshing(false);
            refreshLayout.setEnabled(true);
        }

        refreshInProgress = false;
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
        // Reset coordination flags
        refreshInProgress = false;
        // Shutdown background executor to prevent memory leaks
        if (!backgroundExecutor.isShutdown()) {
            backgroundExecutor.shutdownNow();
        }
        // Cancel all background jobs
        // No longer using BackgroundJobCoordinator for feed refresh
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
        Log.d(TAG, "onCreate called");
    }

    @Override
    public void onAttach(android.app.Activity activity) {
        super.onAttach(activity);
        Bundle args = getArguments();
        if (args != null) {
            Log.d(TAG, "onAttach: recipeId=" + args.getString("recipe_id"));
            recipeId = args.getString("recipe_id");
            accountID = args.getString("account");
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
        Log.d(TAG, "onViewCreated: root view=" + view);
        Log.d(TAG, "onViewCreated: refreshLayout=" + refreshLayout);
        if (refreshLayout != null) {
            Log.d(TAG, "onViewCreated: forcing refreshLayout VISIBLE and enabled");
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
                        Log.d(TAG, "Post-Layout: refreshLayout=" + refreshLayout);
                        if (refreshLayout != null) {
                            Log.d(TAG, "Post-Layout: enabled=" + refreshLayout.isEnabled()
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
        boolean isInitialLoad = offset == 0 && !refreshing && isFirstLoad;

        Log.d(TAG,
                "doLoadData: offset=" + offset + ", refreshing=" + refreshing + ", paginationMaxID=" + paginationMaxID
                        + ", isInitialLoad=" + isFirstLoad);

        // Primeiro carregamento: busca comum inicial + background fetch
        if (isInitialLoad) {
            performInitialLoadWithBackgroundFetch(count > 0 ? count : 20);
        } else {
            // Paginação normal ou refresh
            performEngineLoad(paginationMaxID, count > 0 ? count : 20);
        }
    }

    /**
     * Realiza o primeiro carregamento: busca comum inicial + busca em background
     * para mais posts.
     */
    private void performInitialLoadWithBackgroundFetch(int requestCount) {
        Log.d(TAG, "performInitialLoadWithBackgroundFetch: starting initial load");

        // 1. Primeiro carregamento: usar busca comum (como HomeTimelineFragment)
        // Para receitas, vamos usar o processFeed normalmente
        // O background fetch será iniciado após o primeiro carregamento completar (via
        // callback em onCompleteWithResult)
        performEngineLoad(null, requestCount);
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

        engine.processFeed(recipe, paginationMaxID, requestCount, createStandardCallback(null));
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
                        !recipe.kitchen.activeFocusHashtags.isEmpty())
                +
                ", hashtags="
                + (recipe != null && recipe.kitchen != null ? recipe.kitchen.activeFocusHashtags : "null"));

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
     * This triggers a rebuild of display items which will include/exclude the
     * header.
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
        Log.d(TAG, "onShown: refreshLayout=" + refreshLayout);
        if (refreshLayout != null) {
            Log.d(TAG,
                    "onShown: visibility=" + refreshLayout.getVisibility() + ", enabled=" + refreshLayout.isEnabled());
        }
        if (!loaded && !dataLoading) {
            loadData();
        }
    }

    @Override
    protected void onHidden() {
        super.onHidden();
        Log.d(TAG, "onHidden");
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

                    // Atualizar estado e persistir em background
                    List<String> extractedCopy = new ArrayList<>(extractedKeywords);
                    List<String> hashtagsCopy = new ArrayList<>(hashtags);

                    recipe.kitchen.activeFocusHashtags = hashtagsCopy.isEmpty() ? null : new ArrayList<>(hashtagsCopy);
                    recipe.kitchen.activeFocusKeywords = extractedCopy.isEmpty() ? null
                            : new ArrayList<>(extractedCopy);
                    recipe.kitchen.activeFocusSourceStatusId = moreLikeThisSourceStatusId;

                    android.util.Log.d("MoreLikeThis", "Extracted keywords via TF-IDF: " + extractedCopy);
                    android.util.Log.d("MoreLikeThis", "Extracted hashtags: " + hashtagsCopy);

                    try {
                        android.app.Activity activity = getActivity();
                        if (activity != null) {
                            FeedRecipeStorage storage = new FeedRecipeStorage(activity, accountID);
                            storage.saveRecipe(recipe);
                            android.util.Log.d("MoreLikeThis", "Recipe saved asynchronously inside worker thread");
                        }
                    } catch (Exception e) {
                        android.util.Log.e("MoreLikeThis", "Error saving recipe async", e);
                    }

                    // Post result back to UI thread apenas para atualizar UI/refresh
                    android.app.Activity activity = getActivity();
                    if (activity != null) {
                        activity.runOnUiThread(() -> {
                            activeFocusKeywords.clear();
                            activeFocusKeywords.addAll(extractedCopy);

                            boolean hasData = !activeFocusKeywords.isEmpty()
                                    || (recipe.kitchen.activeFocusHashtags != null
                                            && !recipe.kitchen.activeFocusHashtags.isEmpty());
                            if (hasData) {
                                updateHeader();
                                refresh();
                            }
                        });
                    }
                } catch (Exception e) {
                    android.util.Log.e("MoreLikeThis", "Error extracting keywords via TF-IDF", e);
                    // Fallback: use hashtags only if TF-IDF fails
                    if (!hashtags.isEmpty()) {
                        recipe.kitchen.activeFocusHashtags = new ArrayList<>(hashtags);
                        recipe.kitchen.activeFocusKeywords = null;
                        recipe.kitchen.activeFocusSourceStatusId = moreLikeThisSourceStatusId;

                        try {
                            android.app.Activity activity = getActivity();
                            if (activity != null) {
                                FeedRecipeStorage storage = new FeedRecipeStorage(activity, accountID);
                                storage.saveRecipe(recipe);
                            }
                        } catch (Exception saveError) {
                            android.util.Log.e("MoreLikeThis", "Error saving recipe", saveError);
                        }
                    }

                    android.app.Activity activity = getActivity();
                    if (activity != null) {
                        activity.runOnUiThread(() -> {
                            if (!hashtags.isEmpty()) {
                                activeFocusKeywords.clear();
                            }

                            updateHeader();
                            boolean hasData = !hashtags.isEmpty();
                            // FIX BUG2: Already consistent - only refresh if we have data
                            android.util.Log.d("MoreLikeThis", "FIX_BUG2: Error path - hasHashtags="
                                    + !hashtags.isEmpty() + ", willRefresh=" + hasData);
                            if (hasData) {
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

            backgroundExecutor.execute(() -> {
                try {
                    android.app.Activity activity = getActivity();
                    if (activity != null) {
                        FeedRecipeStorage storage = new FeedRecipeStorage(activity, accountID);
                        storage.saveRecipe(recipe);
                    }
                } catch (Exception e) {
                    android.util.Log.e("MoreLikeThis", "Error saving recipe", e);
                }
            });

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
     * Obtém o ID do conteúdo de um status (reblog.id se existir, senão id).
     * Helper method para evitar duplicação de lógica.
     */
    private static String getContentId(Status status) {
        if (status == null)
            return null;
        return status.getContentStatusID();
    }

    /**
     * Deduplica uma lista de posts por contentId (reblog.id ou id).
     * Reutilizável para evitar duplicação de lógica.
     * 
     * @param posts Lista de posts para deduplicar
     * @return Lista deduplicada
     */
    private List<Status> deduplicateByContentId(List<Status> posts) {
        if (posts == null || posts.isEmpty()) {
            return posts != null ? posts : new ArrayList<>();
        }

        Set<String> seenContentIds = new HashSet<>();
        List<Status> deduplicated = new ArrayList<>();

        for (Status post : posts) {
            String contentId = getContentId(post);
            if (contentId != null && seenContentIds.add(contentId)) {
                deduplicated.add(post);
            }
        }

        return deduplicated;
    }

    /**
     * Ordena posts por score usando scores acumulados e novos scores.
     * Reutilizável para evitar duplicação de lógica de ordenação.
     * 
     * @param posts     Lista de posts para ordenar
     * @param newScores Novos scores (podem ser vazios)
     * @return Lista ordenada (modifica a lista original)
     */
    private void sortPostsByScore(List<Status> posts, Map<String, Double> newScores) {
        if (posts == null || posts.isEmpty())
            return;

        posts.sort((s1, s2) -> {
            Double score1 = newScores.getOrDefault(s1.id, accumulatedScores.getOrDefault(s1.id, 0.0));
            Double score2 = newScores.getOrDefault(s2.id, accumulatedScores.getOrDefault(s2.id, 0.0));
            int compare = Double.compare(score2, score1);
            if (compare != 0)
                return compare;
            // Tie-breaker: ID (mais recente primeiro)
            return s2.id.compareTo(s1.id);
        });
    }

    /**
     * Cria um FeedResult ordenado a partir de posts do cache.
     * Reutilizável para evitar duplicação de lógica.
     * 
     * @param cachedPosts Posts do cache
     * @return FeedResult ordenado pelos scores acumulados
     */
    private FeedResult createOrderedFeedResultFromCache(List<Status> cachedPosts) {
        List<Status> sorted = new ArrayList<>(cachedPosts);
        sortPostsByScore(sorted, new java.util.HashMap<>());
        return new FeedResult(sorted, null, false, new java.util.HashMap<>(accumulatedScores), false, null,
                new java.util.HashSet<>(hotPostIds));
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
            String contentId = getContentId(s);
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
