package org.joinmastodon.android.fragments;

import android.net.Uri;
import android.os.Bundle;
import android.util.Log;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.recyclerview.widget.RecyclerView;

import org.joinmastodon.android.R;
import org.joinmastodon.android.algorithm.FeedEngine;
import org.joinmastodon.android.algorithm.FeedEngineImpl;
import org.joinmastodon.android.algorithm.FeedResult;
import org.joinmastodon.android.api.session.AccountSessionManager;
import org.joinmastodon.android.api.session.FeedRecipeStorage;
import org.joinmastodon.android.model.FeedRecipe;
import org.joinmastodon.android.model.FilterContext;
import org.joinmastodon.android.model.Status;
import org.joinmastodon.android.ui.displayitems.MoreLikeThisHandler;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import me.grishka.appkit.utils.MergeRecyclerAdapter;
import me.grishka.appkit.utils.SingleViewRecyclerAdapter;
import me.grishka.appkit.utils.V;

public class FeedChefTimelineFragment extends StatusListFragment implements MoreLikeThisHandler {
    private static final String TAG = "FeedChefTimeline";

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

    // Executor for background TF-IDF extraction (CPU-bound operation)
    private final ExecutorService backgroundExecutor = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "FeedChefTF-IDF");
        t.setDaemon(true);
        return t;
    });

    @Override
    public void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        if (getArguments() != null) {
            recipeId = getArguments().getString("recipe_id");
        }
    }

    @Override
    public void onViewCreated(android.view.View view, Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);

        // Early return if prerequisites are missing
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

            FeedEngineImpl engineImpl = new FeedEngineImpl(accountID);
            engine = engineImpl;
            engineImpl.initPreload();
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
        if (engine != null) {
            isEngineShutdown = true;
            engine.shutdown();
        }
        if (!backgroundExecutor.isShutdown()) {
            backgroundExecutor.shutdownNow();
        }
        super.onDestroyView();
    }

    @Override
    protected String getMaxID() {
        return maxID;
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
        int requestCount = (count > 0) ? count : 20;

        engine.processFeed(recipe, paginationMaxID, requestCount, new FeedEngine.FeedEngineCallback() {
            @Override
            public void onCompleteWithResult(FeedResult result) {
                if (getActivity() == null)
                    return;

                // Use pagination info from FeedResult (based on raw chronological order,
                // not the last displayed item after sorting)
                maxID = result.nextPageMaxID;

                AccountSessionManager.get(accountID)
                        .filterStatuses(result.items, getFilterContext());

                onDataLoaded(result.items, result.hasMore);
            }

            @Override
            public void onComplete(List<Status> finalFeed) {
                // Unused - onCompleteWithResult handles pagination properly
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

        updateHeader();

        MergeRecyclerAdapter mergeAdapter = new MergeRecyclerAdapter();
        mergeAdapter.addAdapter(new SingleViewRecyclerAdapter(headerView));
        mergeAdapter.addAdapter(super.getAdapter());
        return mergeAdapter;
    }

    @Override
    protected int getMainAdapterOffset() {
        return 1;
    }

    private void updateHeader() {
        if (headerView == null || focusKeywordsContainer == null || moreLikeThisHeader == null)
            return;

        if (activeFocusKeywords.isEmpty()) {
            moreLikeThisHeader.setVisibility(View.GONE);
        } else {
            moreLikeThisHeader.setVisibility(View.VISIBLE);
            focusKeywordsContainer.removeAllViews();

            for (String keyword : activeFocusKeywords) {
                TextView chip = new TextView(getContext());
                chip.setText(keyword);
                chip.setBackgroundResource(R.drawable.bg_filter_chip);
                chip.setPadding(V.dp(12), V.dp(6), V.dp(12), V.dp(6));
                chip.setTextAppearance(R.style.m3_body_medium);

                LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT);
                params.setMarginEnd(V.dp(8));
                chip.setLayoutParams(params);

                focusKeywordsContainer.addView(chip);
            }
        }
    }

    @Override
    public void onRefresh() {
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

    // ==================== MoreLikeThisHandler Implementation ====================

    @Override
    public boolean canHandleMoreLikeThis() {
        return recipe != null && engine instanceof FeedEngineImpl;
    }

    @Override
    public void onMoreLikeThis(Status status) {
        Log.d(TAG, "onMoreLikeThis called");
        if (!canHandleMoreLikeThis() || status == null || recipe == null) {
            Log.w(TAG, "Cannot handle More Like This: prerequisites not met");
            return;
        }

        moreLikeThisSourceStatusId = status.id;

        // Extract hashtags from status tags (priority 1 - works on all instances)
        List<String> hashtagsList = new ArrayList<>();
        Status contentStatus = status.getContentStatus();
        if (contentStatus.tags != null && !contentStatus.tags.isEmpty()) {
            for (org.joinmastodon.android.model.Hashtag tag : contentStatus.tags) {
                if (tag.name != null && !tag.name.isEmpty()) {
                    hashtagsList.add(tag.name.toLowerCase());
                }
            }
            if (hashtagsList.size() > 3) {
                hashtagsList = hashtagsList.subList(0, 3);
            }
        }
        final List<String> hashtags = new ArrayList<>(hashtagsList);

        List<Status> currentFeed = new ArrayList<>(getData());

        if (recipe.kitchen == null) {
            recipe.kitchen = new FeedRecipe.KitchenConfig();
        }

        // Extract keywords using TF-IDF in background thread (CPU-bound operation)
        if (engine instanceof FeedEngineImpl feedEngineImpl) {
            backgroundExecutor.execute(() -> {
                try {
                    List<String> extractedKeywords = feedEngineImpl.extractFocusKeywords(
                            contentStatus, currentFeed, 5);

                    if (getActivity() != null) {
                        getActivity().runOnUiThread(() -> {
                            activeFocusKeywords.clear();
                            activeFocusKeywords.addAll(extractedKeywords);

                            recipe.kitchen.activeFocusHashtags = hashtags.isEmpty() ? null : new ArrayList<>(hashtags);
                            recipe.kitchen.activeFocusKeywords = activeFocusKeywords.isEmpty() ? null : new ArrayList<>(activeFocusKeywords);

                            Log.d(TAG, "Extracted keywords via TF-IDF: " + activeFocusKeywords);

                            // Save recipe immediately after updating state
                            try {
                                FeedRecipeStorage storage = new FeedRecipeStorage(getActivity(), accountID);
                                storage.saveRecipe(recipe);
                            } catch (Exception e) {
                                Log.e(TAG, "Error saving recipe", e);
                            }

                            updateHeader();
                            boolean hasData = !activeFocusKeywords.isEmpty()
                                    || (recipe.kitchen.activeFocusHashtags != null
                                        && !recipe.kitchen.activeFocusHashtags.isEmpty());
                            if (hasData) {
                                refresh();
                            }
                        });
                    }
                } catch (Exception e) {
                    Log.e(TAG, "Error extracting keywords via TF-IDF", e);
                    // Fallback: use hashtags only if TF-IDF fails
                    if (getActivity() != null) {
                        getActivity().runOnUiThread(() -> {
                            if (!hashtags.isEmpty()) {
                                activeFocusKeywords.clear();
                                recipe.kitchen.activeFocusHashtags = new ArrayList<>(hashtags);
                                recipe.kitchen.activeFocusKeywords = null;

                                try {
                                    FeedRecipeStorage storage = new FeedRecipeStorage(getActivity(), accountID);
                                    storage.saveRecipe(recipe);
                                } catch (Exception saveError) {
                                    Log.e(TAG, "Error saving recipe", saveError);
                                }
                            }

                            updateHeader();
                            if (!hashtags.isEmpty()) {
                                refresh();
                            }
                        });
                    }
                }
            });
        } else {
            // Fallback if engine is not FeedEngineImpl
            Log.w(TAG, "Engine is not FeedEngineImpl, using hashtags only");
            activeFocusKeywords.clear();
            recipe.kitchen.activeFocusHashtags = hashtags.isEmpty() ? null : new ArrayList<>(hashtags);
            recipe.kitchen.activeFocusKeywords = null;

            try {
                FeedRecipeStorage storage = new FeedRecipeStorage(getActivity(), accountID);
                storage.saveRecipe(recipe);
            } catch (Exception e) {
                Log.e(TAG, "Error saving recipe", e);
            }

            updateHeader();
            if (!hashtags.isEmpty()) {
                refresh();
            }
        }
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
