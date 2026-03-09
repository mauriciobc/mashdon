package org.joinmastodon.android.fragments;

import android.content.Context;
import android.net.Uri;
import android.os.Bundle;
import android.util.Log;

import androidx.annotation.NonNull;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.recyclerview.widget.RecyclerView;

import org.joinmastodon.android.BuildConfig;
import org.joinmastodon.android.GlobalUserPreferences;
import org.joinmastodon.android.R;
import org.joinmastodon.android.algorithm.FeedEngine;
import org.joinmastodon.android.algorithm.FeedEngineFactory;
import org.joinmastodon.android.algorithm.FeedEngineImpl;
import org.joinmastodon.android.algorithm.FeedResult;
import org.joinmastodon.android.api.session.AccountSessionManager;
import org.joinmastodon.android.api.session.FeedRecipeStorage;
import org.joinmastodon.android.model.FeedRecipe;
import org.joinmastodon.android.model.FilterContext;
import org.joinmastodon.android.model.Status;
import org.joinmastodon.android.ui.displayitems.MoreLikeThisHandler;
import org.parceler.Parcels;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.stream.Collectors;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

import me.grishka.appkit.Nav;
import me.grishka.appkit.utils.MergeRecyclerAdapter;
import me.grishka.appkit.utils.V;
import org.joinmastodon.android.ui.utils.HideableSingleViewRecyclerAdapter;

public class FeedChefTimelineFragment extends StatusListFragment implements MoreLikeThisHandler {
    private static final String TAG = "FeedChefTimeline";

    private HomeTabFragment parent;
    private FeedRecipe recipe;
    private FeedEngine engine;
    private volatile boolean isEngineShutdown = false;
    private String recipeId;
    private String maxID;
    private List<String> activeFocusKeywords = new ArrayList<>();
    private String moreLikeThisSourceStatusId = null;

    private View headerView;
    private LinearLayout focusKeywordsContainer;
    private View moreLikeThisHeader;
    private HideableSingleViewRecyclerAdapter headerAdapter;

    private final Map<String, Double> scoreMapForSorting = new HashMap<>();

    private final ExecutorService backgroundExecutor = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "FeedChefTF-IDF");
        t.setDaemon(true);
        return t;
    });
    private final AtomicInteger requestGeneration = new AtomicInteger(0);

    @Override
    public void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        if (getArguments() != null) {
            recipeId = getArguments().getString("recipe_id");
        }
    }

    @Override
    public void onAttach(Context context) {
        super.onAttach(context);
        if (getParentFragment() instanceof HomeTabFragment home) parent = home;
    }

    @Override
    public void onViewCreated(android.view.View view, Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);

        list.addOnScrollListener(new RecyclerView.OnScrollListener() {
            @Override
            public void onScrolled(@NonNull RecyclerView recyclerView, int dx, int dy) {
                if (parent != null && parent.isNewPostsBtnShown() && list.getChildCount() > 0
                        && list.getChildAdapterPosition(list.getChildAt(0)) <= getMainAdapterOffset()) {
                    parent.hideNewPostsButton();
                }
            }
        });

        if (getActivity() == null || accountID == null || recipeId == null) {
            onDataLoaded(new ArrayList<>(), false);
            return;
        }

        try {
            FeedRecipeStorage storage = new FeedRecipeStorage(getActivity(), accountID);
            recipe = storage.getRecipeById(recipeId).orElse(null);

            if (recipe == null) {
                if (getActivity() != null) {
                    Toast.makeText(getActivity(),
                            getActivity().getString(R.string.error_recipe_not_found),
                            Toast.LENGTH_SHORT).show();
                }
                onDataLoaded(new ArrayList<>(), false);
                return;
            }

            engine = FeedEngineFactory.getOrCreate(accountID);
        } catch (Exception e) {
            if (getActivity() != null) {
                Toast.makeText(getActivity(),
                        getActivity().getString(R.string.error_loading_recipe, e.getMessage()),
                        Toast.LENGTH_SHORT).show();
            }
            onDataLoaded(new ArrayList<>(), false);
        }
    }

    @Override
    public void onDestroyView() {
        isEngineShutdown = true;
        scoreMapForSorting.clear();
        if (!backgroundExecutor.isShutdown()) {
            backgroundExecutor.shutdownNow();
        }
        super.onDestroyView();
    }

    @Override
    protected String getMaxID() {
        if (refreshing)
            return null;
        return maxID;
    }

    private String getNewestKnownID() {
        String newest = null;
        for (Status s : data) {
            if (s == null || s.id == null) {
                continue;
            }
            if (newest == null || compareSnowflakeIds(s.id, newest) > 0) {
                newest = s.id;
            }
        }
        return newest;
    }

    private int compareSnowflakeIds(String left, String right) {
        if (left.length() != right.length()) {
            return Integer.compare(left.length(), right.length());
        }
        return left.compareTo(right);
    }

    private List<Status> dedupeAgainstCurrent(List<Status> incoming) {
        if (incoming == null || incoming.isEmpty()) {
            return Collections.emptyList();
        }
        Set<String> existingIds = data.stream()
                .filter(s -> s != null && s.id != null)
                .map(s -> s.id)
                .collect(Collectors.toCollection(LinkedHashSet::new));
        return incoming.stream()
                .filter(s -> s != null && s.id != null && !existingIds.contains(s.id))
                .collect(Collectors.toList());
    }

    private void mergeReplaceWithRebuild(List<Status> incomingOrdered) {
        LinkedHashSet<String> seen = new LinkedHashSet<>();
        List<Status> merged = new ArrayList<>();
        for (Status s : incomingOrdered) {
            if (s != null && s.id != null && seen.add(s.id)) {
                merged.add(s);
            }
        }
        for (Status s : data) {
            if (s != null && s.id != null && seen.add(s.id)) {
                merged.add(s);
            }
        }
        data.clear();
        data.addAll(merged);
        rebuildAllDisplayItems();
    }

    /**
     * Sorts {@link #data} by score descending (higher score first).
     * Items without a score in {@link #scoreMapForSorting} are ordered at the end.
     */
    private void sortDataByScore() {
        data.sort((a, b) -> {
            double scoreA = (a == null || a.id == null)
                    ? Double.NEGATIVE_INFINITY
                    : scoreMapForSorting.getOrDefault(a.id, Double.NEGATIVE_INFINITY);
            double scoreB = (b == null || b.id == null)
                    ? Double.NEGATIVE_INFINITY
                    : scoreMapForSorting.getOrDefault(b.id, Double.NEGATIVE_INFINITY);
            return Double.compare(scoreB, scoreA);
        });
    }

    @Override
    protected void doLoadData(int offset, int count) {
        if (isEngineShutdown) {
            Log.d(TAG, "Engine is shut down, ignoring load request");
            return;
        }
        if (recipe == null) {
            Log.e(TAG, "Recipe is null, cannot load data");
            onDataLoaded(new ArrayList<>(), false);
            return;
        }

        String paginationMaxID = getMaxID();
        String sinceID = getNewestKnownID();
        int requestCount = (count > 0) ? count : 20;
        final boolean isRefreshRequest = refreshing;
        final int generation = requestGeneration.incrementAndGet();
        final FeedEngine.RequestMode requestMode;
        if (isRefreshRequest && sinceID != null) {
            requestMode = FeedEngine.RequestMode.REFRESH_NEWER;
        } else if (paginationMaxID != null) {
            requestMode = FeedEngine.RequestMode.PAGINATION_OLDER;
        } else {
            requestMode = FeedEngine.RequestMode.INITIAL_FAST;
        }
        if (BuildConfig.DEBUG) {
            Log.d(TAG, "FEED_AUDIT: doLoadData requestMode=" + requestMode
                    + " isRefreshRequest=" + isRefreshRequest
                    + " paginationMaxID=" + (paginationMaxID != null ? paginationMaxID : "null")
                    + " sinceID=" + (sinceID != null ? sinceID : "null")
                    + " data.size=" + data.size());
        }

        engine.processFeed(recipe, requestMode, paginationMaxID,
                requestMode == FeedEngine.RequestMode.REFRESH_NEWER ? sinceID : null,
                requestCount, new FeedEngine.FeedEngineCallback() {
            @Override
            public void onCompleteWithResult(FeedResult result) {
                if (getActivity() == null)
                    return;
                if (generation != requestGeneration.get()) {
                    if (BuildConfig.DEBUG) {
                        Log.d(TAG, "FEED_AUDIT: ignoring stale onCompleteWithResult generation=" + generation);
                    }
                    return;
                }

                maxID = result.nextPageMaxID;

                AccountSessionManager.get(accountID)
                        .filterStatuses(result.items, getFilterContext());

                if (result.scoreMap != null) {
                    scoreMapForSorting.putAll(result.scoreMap);
                }

                if (BuildConfig.DEBUG) {
                    Log.d(TAG, "FEED_AUDIT: onCompleteWithResult mode=" + requestMode + " items=" + result.items.size()
                            + " hasMore=" + result.hasMore);
                }

                List<Status> itemsToShow = dedupeAgainstCurrent(result.items);
                if (requestMode == FeedEngine.RequestMode.REFRESH_NEWER) {
                    if (!itemsToShow.isEmpty()) {
                        for (Status s : itemsToShow) {
                            addAccountToKnown(s);
                        }
                        loadRelationships(itemsToShow.stream()
                                .map(Status::getAccountID)
                                .filter(Objects::nonNull)
                                .collect(Collectors.toSet()));
                        data.addAll(itemsToShow);
                        sortDataByScore();
                        rebuildAllDisplayItems();
                    }
                    refreshDone();
                    if (parent != null && GlobalUserPreferences.showNewPostsButton && !isOnTop()) {
                        parent.showNewPostsButton();
                    }
                    return;
                }
                onDataLoaded(itemsToShow, result.hasMore);
            }

            @Override
            public void onTimelineCacheUpdated(FeedResult fullResult) {
                if (getActivity() == null || !isAdded())
                    return;
                if (generation != requestGeneration.get()) {
                    if (BuildConfig.DEBUG) {
                        Log.d(TAG, "FEED_AUDIT: ignoring stale onTimelineCacheUpdated generation=" + generation);
                    }
                    return;
                }
                AccountSessionManager.get(accountID)
                        .filterStatuses(fullResult.items, getFilterContext());
                if (fullResult.nextPageMaxID != null) {
                    maxID = fullResult.nextPageMaxID;
                }
                if (fullResult.scoreMap != null) {
                    scoreMapForSorting.putAll(fullResult.scoreMap);
                }
                if (BuildConfig.DEBUG) {
                    Log.d(TAG, "FEED_AUDIT: onTimelineCacheUpdated mode=" + requestMode + " MERGE+REORDER: prev data.size="
                            + data.size() + " incoming=" + fullResult.items.size());
                }
                mergeReplaceWithRebuild(fullResult.items);
            }

            @Override
            public void onError(Exception e) {
                if (getActivity() == null)
                    return;
                Toast.makeText(getActivity(), "Error: " + e.getMessage(), Toast.LENGTH_LONG).show();
                onDataLoaded(new ArrayList<>(), false);
            }
        });
    }

    @Override
    protected RecyclerView.Adapter getAdapter() {
        headerView = getActivity().getLayoutInflater().inflate(R.layout.header_feed_chef_timeline, list, false);
        moreLikeThisHeader = headerView.findViewById(R.id.more_like_this_header);
        focusKeywordsContainer = headerView.findViewById(R.id.focus_keywords_container);
        Button clearButton = headerView.findViewById(R.id.btn_clear_focus);

        clearButton.setOnClickListener(v -> onClearMoreLikeThis());

        headerAdapter = new HideableSingleViewRecyclerAdapter(headerView);
        headerAdapter.setVisible(false);

        updateHeader();

        MergeRecyclerAdapter mergeAdapter = new MergeRecyclerAdapter();
        mergeAdapter.addAdapter(headerAdapter);
        mergeAdapter.addAdapter(super.getAdapter());
        return mergeAdapter;
    }

    @Override
    protected int getMainAdapterOffset() {
        return (headerAdapter != null && headerAdapter.isVisible()) ? 1 : 0;
    }

    /** "More like this" now opens a dedicated timeline; header is never shown. */
    private void updateHeader() {
        if (moreLikeThisHeader == null || headerAdapter == null) return;
        moreLikeThisHeader.setVisibility(View.GONE);
        headerAdapter.setVisible(false);
    }

    @Override
    public void onRefresh() {
        if (parent != null) parent.hideNewPostsButton();
        requestGeneration.incrementAndGet();
        if (engine != null) {
            engine.cancel();
        }
        super.onRefresh();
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
    public boolean canHandleMoreLikeThis() {
        return recipe != null && engine instanceof FeedEngineImpl;
    }

    @Override
    public void onMoreLikeThis(Status status) {
        if (!canHandleMoreLikeThis() || status == null || getActivity() == null) {
            return;
        }
        Bundle args = new Bundle();
        args.putString("account", accountID);
        args.putParcelable("status", Parcels.wrap(status));
        Nav.go(getActivity(), MoreLikeThisTimelineFragment.class, args);
    }

    @Override
    public void onClearMoreLikeThis() {
        activeFocusKeywords.clear();
        moreLikeThisSourceStatusId = null;

        if (recipe != null && recipe.kitchen != null) {
            recipe.kitchen.activeFocusKeywords = null;
            recipe.kitchen.activeFocusHashtags = null;

            try {
                FeedRecipeStorage storage = new FeedRecipeStorage(getActivity(), accountID);
                storage.saveRecipe(recipe);
            } catch (Exception e) {
                Log.e(TAG, "Error saving recipe after clear", e);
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
}
