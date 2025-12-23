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
import org.joinmastodon.android.api.session.FeedRecipeStorage;
import org.joinmastodon.android.model.FeedRecipe;
import org.joinmastodon.android.model.FilterContext;
import org.joinmastodon.android.model.Status;
import org.joinmastodon.android.ui.displayitems.MoreLikeThisHandler;

import java.io.FileWriter;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import me.grishka.appkit.utils.MergeRecyclerAdapter;
import me.grishka.appkit.utils.SingleViewRecyclerAdapter;
import me.grishka.appkit.utils.V;

public class FeedChefTimelineFragment extends StatusListFragment implements MoreLikeThisHandler {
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
                // Recipe not found - show error and return empty data
                if (getActivity() != null) {
                    Toast.makeText(getActivity(),
                            getActivity().getString(R.string.error_recipe_not_found),
                            Toast.LENGTH_SHORT).show();
                }
                onDataLoaded(new ArrayList<>(), false);
                return;
            }

            // Only create engine if recipe is valid
            FeedEngineImpl engineImpl = new FeedEngineImpl(accountID);
            engine = engineImpl;
            engineImpl.initPreload();
        } catch (Exception e) {
            // Handle any unexpected errors during recipe loading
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
        // Shutdown background executor to prevent memory leaks
        if (!backgroundExecutor.isShutdown()) {
            backgroundExecutor.shutdownNow();
        }
        super.onDestroyView();
    }

    @Override
    protected void doLoadData(int offset, int count) {
        if (isEngineShutdown) {
            Log.d("FeedChefTimeline", "Engine is shut down, ignoring load request");
            return;
        }
        if (recipe == null) {
            Log.e("FeedChefTimeline", "Recipe is null, cannot load data");
            onDataLoaded(new ArrayList<>(), false);
            return;
        }

        // Get maxID for pagination using base class method (returns null if refreshing)
        String paginationMaxID = getMaxID();

        // Use default count if not specified
        int requestCount = (count > 0) ? count : 20;

        engine.processFeed(recipe, paginationMaxID, requestCount, new FeedEngine.FeedEngineCallback() {
            @Override
            public void onStageComplete(FeedEngine.Stage stage, List<Status> intermediate) {
                // Optional: show progress
            }

            @Override
            public void onComplete(List<Status> finalFeed) {
                if (getActivity() == null)
                    return;

                // Follow exact pattern from other timelines (FederatedTimelineFragment,
                // LocalTimelineFragment, HashtagTimelineFragment):
                // 1. applyMaxID first (updates maxID and returns !empty)
                boolean more = applyMaxID(finalFeed);

                // 2. Apply filters after applyMaxID
                org.joinmastodon.android.api.session.AccountSessionManager.get(accountID)
                        .filterStatuses(finalFeed, getFilterContext());

                // 3. Use the return value from applyMaxID for hasMore (same as other timelines)
                onDataLoaded(finalFeed, more);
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
        // Cancel any ongoing feed processing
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
        android.util.Log.d("MoreLikeThis", "FeedChefTimelineFragment.onMoreLikeThis called");
        if (!canHandleMoreLikeThis() || status == null || recipe == null) {
            android.util.Log.w("MoreLikeThis", "Cannot handle or status/recipe is null");
            return;
        }

        // Store the source status ID
        moreLikeThisSourceStatusId = status.id;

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
            // #region agent log
            try {
                FileWriter fw = new FileWriter("/home/mauriciobc/Documentos/Code/moshidon/.cursor/debug.log", true);
                fw.write(String.format(
                        "{\"timestamp\":%d,\"location\":\"FeedChefTimelineFragment.java:285\",\"message\":\"FIX_BUG1: NOT clearing keywords before extraction (preserve state)\",\"data\":{\"hasKeywordsBefore\":%b,\"hasHashtagsBefore\":%b},\"sessionId\":\"debug-session\",\"runId\":\"post-fix\",\"hypothesisId\":\"FIX1\"}\n",
                        System.currentTimeMillis(), !activeFocusKeywords.isEmpty(),
                        hashtags != null && !hashtags.isEmpty()));
                fw.close();
            } catch (IOException ignored) {
            }
            // #endregion
            // FIX BUG1: Don't clear keywords/hashtags until after successful save
            // This preserves state if activity is destroyed during extraction

            // Extract keywords in background to avoid blocking UI
            backgroundExecutor.execute(() -> {
                try {
                    // Use TF-IDF extraction (proper implementation, not split!)
                    List<String> extractedKeywords = feedEngineImpl.extractFocusKeywords(
                            contentStatus, currentFeed, 5);

                    // Post result back to UI thread
                    // #region agent log
                    try {
                        FileWriter fw = new FileWriter("/home/mauriciobc/Documentos/Code/moshidon/.cursor/debug.log",
                                true);
                        fw.write(String.format(
                                "{\"timestamp\":%d,\"location\":\"FeedChefTimelineFragment.java:296\",\"message\":\"BUG1_H1.1_H1.2: Checking activity before UI callback\",\"data\":{\"activityIsNull\":%b,\"keywordCount\":%d,\"hashtagCount\":%d},\"sessionId\":\"debug-session\",\"runId\":\"run1\",\"hypothesisId\":\"H1.1,H1.2\"}\n",
                                System.currentTimeMillis(), getActivity() == null, extractedKeywords.size(),
                                hashtags.size()));
                        fw.close();
                    } catch (IOException ignored) {
                    }
                    // #endregion
                    if (getActivity() != null) {
                        getActivity().runOnUiThread(() -> {
                            // #region agent log
                            try {
                                FileWriter fw = new FileWriter(
                                        "/home/mauriciobc/Documentos/Code/moshidon/.cursor/debug.log", true);
                                fw.write(String.format(
                                        "{\"timestamp\":%d,\"location\":\"FeedChefTimelineFragment.java:298\",\"message\":\"BUG1_H1.2: UI callback executing\",\"data\":{\"activityIsNull\":%b},\"sessionId\":\"debug-session\",\"runId\":\"run1\",\"hypothesisId\":\"H1.2\"}\n",
                                        System.currentTimeMillis(), getActivity() == null));
                                fw.close();
                            } catch (IOException ignored) {
                            }
                            // #endregion
                            // FIX BUG1: Update local state and recipe together, then save atomically
                            activeFocusKeywords.clear();
                            activeFocusKeywords.addAll(extractedKeywords);

                            // Save hashtags (priority) and keywords to recipe
                            recipe.kitchen.activeFocusHashtags = hashtags.isEmpty() ? null : new ArrayList<>(hashtags);
                            recipe.kitchen.activeFocusKeywords = activeFocusKeywords.isEmpty() ? null
                                    : new ArrayList<>(activeFocusKeywords);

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
                            // #region agent log
                            try {
                                FileWriter fw = new FileWriter(
                                        "/home/mauriciobc/Documentos/Code/moshidon/.cursor/debug.log", true);
                                fw.write(String.format(
                                        "{\"timestamp\":%d,\"location\":\"FeedChefTimelineFragment.java:309\",\"message\":\"BUG1_H1.2: About to save recipe\",\"data\":{\"hasKeywords\":%b,\"hasHashtags\":%b,\"keywordCount\":%d,\"hashtagCount\":%d},\"sessionId\":\"debug-session\",\"runId\":\"run1\",\"hypothesisId\":\"H1.2\"}\n",
                                        System.currentTimeMillis(), !activeFocusKeywords.isEmpty(),
                                        recipe.kitchen.activeFocusHashtags != null
                                                && !recipe.kitchen.activeFocusHashtags.isEmpty(),
                                        activeFocusKeywords.size(), hashtags.size()));
                                fw.close();
                            } catch (IOException ignored) {
                            }
                            // #endregion
                            try {
                                FeedRecipeStorage storage = new FeedRecipeStorage(getActivity(), accountID);
                                storage.saveRecipe(recipe);
                                android.util.Log.d("MoreLikeThis", "FIX_BUG1: Recipe saved successfully");
                                // #region agent log
                                try {
                                    FileWriter fw = new FileWriter(
                                            "/home/mauriciobc/Documentos/Code/moshidon/.cursor/debug.log", true);
                                    fw.write(String.format(
                                            "{\"timestamp\":%d,\"location\":\"FeedChefTimelineFragment.java:312\",\"message\":\"BUG1_H1.2: Recipe saved successfully\",\"data\":{},\"sessionId\":\"debug-session\",\"runId\":\"run1\",\"hypothesisId\":\"H1.2\"}\n",
                                            System.currentTimeMillis()));
                                    fw.close();
                                } catch (IOException ignored) {
                                }
                                // #endregion
                            } catch (Exception e) {
                                android.util.Log.e("MoreLikeThis", "FIX_BUG1: Error saving recipe", e);
                                // #region agent log
                                try {
                                    FileWriter fw = new FileWriter(
                                            "/home/mauriciobc/Documentos/Code/moshidon/.cursor/debug.log", true);
                                    fw.write(String.format(
                                            "{\"timestamp\":%d,\"location\":\"FeedChefTimelineFragment.java:314\",\"message\":\"BUG1_H1.2: Recipe save failed\",\"data\":{\"error\":\"%s\"},\"sessionId\":\"debug-session\",\"runId\":\"run1\",\"hypothesisId\":\"H1.2\"}\n",
                                            System.currentTimeMillis(), e.getMessage()));
                                    fw.close();
                                } catch (IOException ignored) {
                                }
                                // #endregion
                            }

                            // Update UI and refresh feed
                            // #region agent log
                            boolean hasData = !activeFocusKeywords.isEmpty()
                                    || (recipe.kitchen.activeFocusHashtags != null
                                            && !recipe.kitchen.activeFocusHashtags.isEmpty());
                            try {
                                FileWriter fw = new FileWriter(
                                        "/home/mauriciobc/Documentos/Code/moshidon/.cursor/debug.log", true);
                                fw.write(String.format(
                                        "{\"timestamp\":%d,\"location\":\"FeedChefTimelineFragment.java:370\",\"message\":\"FIX_BUG2: Checking if refresh needed (success path)\",\"data\":{\"hasKeywords\":%b,\"hasHashtags\":%b,\"hasData\":%b,\"willRefresh\":%b},\"sessionId\":\"debug-session\",\"runId\":\"post-fix\",\"hypothesisId\":\"FIX2\"}\n",
                                        System.currentTimeMillis(), !activeFocusKeywords.isEmpty(),
                                        recipe.kitchen.activeFocusHashtags != null
                                                && !recipe.kitchen.activeFocusHashtags.isEmpty(),
                                        hasData, hasData));
                                fw.close();
                            } catch (IOException ignored) {
                            }
                            // #endregion
                            updateHeader();
                            // FIX BUG2: Only refresh if we have data (keywords or hashtags)
                            // This makes success path consistent with error path
                            android.util.Log.d("MoreLikeThis",
                                    "FIX_BUG2: Success path - hasData=" + hasData + ", willRefresh=" + hasData);
                            if (hasData) {
                                refresh();
                            }
                        });
                    } else {
                        // #region agent log
                        try {
                            FileWriter fw = new FileWriter(
                                    "/home/mauriciobc/Documentos/Code/moshidon/.cursor/debug.log", true);
                            fw.write(String.format(
                                    "{\"timestamp\":%d,\"location\":\"FeedChefTimelineFragment.java:320\",\"message\":\"BUG1_H1.1: Activity is null, callback will not execute\",\"data\":{\"keywordCount\":%d,\"hashtagCount\":%d},\"sessionId\":\"debug-session\",\"runId\":\"run1\",\"hypothesisId\":\"H1.1\"}\n",
                                    System.currentTimeMillis(), extractedKeywords.size(), hashtags.size()));
                            fw.close();
                        } catch (IOException ignored) {
                        }
                        // #endregion
                    }
                } catch (Exception e) {
                    android.util.Log.e("MoreLikeThis", "Error extracting keywords via TF-IDF", e);
                    // Fallback: use hashtags only if TF-IDF fails
                    if (getActivity() != null) {
                        getActivity().runOnUiThread(() -> {
                            // FIX BUG1: Only update state if we have hashtags to save
                            // If no hashtags, preserve previous state (don't clear)
                            if (!hashtags.isEmpty()) {
                                activeFocusKeywords.clear();
                                recipe.kitchen.activeFocusHashtags = new ArrayList<>(hashtags);
                                recipe.kitchen.activeFocusKeywords = null;

                                try {
                                    FeedRecipeStorage storage = new FeedRecipeStorage(getActivity(), accountID);
                                    storage.saveRecipe(recipe);
                                } catch (Exception saveError) {
                                    android.util.Log.e("MoreLikeThis", "Error saving recipe", saveError);
                                }
                            }

                            updateHeader();
                            // #region agent log
                            boolean hasData = !hashtags.isEmpty();
                            try {
                                FileWriter fw = new FileWriter(
                                        "/home/mauriciobc/Documentos/Code/moshidon/.cursor/debug.log", true);
                                fw.write(String.format(
                                        "{\"timestamp\":%d,\"location\":\"FeedChefTimelineFragment.java:390\",\"message\":\"FIX_BUG2: Checking if refresh needed (error path)\",\"data\":{\"hasHashtags\":%b,\"hashtagCount\":%d,\"willRefresh\":%b},\"sessionId\":\"debug-session\",\"runId\":\"post-fix\",\"hypothesisId\":\"FIX2\"}\n",
                                        System.currentTimeMillis(), !hashtags.isEmpty(), hashtags.size(), hasData));
                                fw.close();
                            } catch (IOException ignored) {
                            }
                            // #endregion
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
        activeFocusKeywords.clear();
        moreLikeThisSourceStatusId = null;

        // Clear keywords and hashtags from the recipe as well
        if (recipe != null && recipe.kitchen != null) {
            recipe.kitchen.activeFocusKeywords = null;
            recipe.kitchen.activeFocusHashtags = null;
            android.util.Log.d("MoreLikeThis", "Cleared focus keywords and hashtags from recipe");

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
}
