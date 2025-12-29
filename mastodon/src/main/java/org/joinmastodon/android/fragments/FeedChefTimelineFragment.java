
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
import org.joinmastodon.android.api.session.FeedRecipeStorage;
import org.joinmastodon.android.model.FeedRecipe;
import org.joinmastodon.android.model.FilterContext;
import org.joinmastodon.android.model.Status;
import org.joinmastodon.android.ui.displayitems.MoreLikeThisHandler;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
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
    private Set<String> hotPostIds = new HashSet<>(); // Posts with score > P90 for 🔥 badge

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

            // Restore active focus state from recipe
            if (recipe.kitchen != null) {
                if (recipe.kitchen.activeFocusKeywords != null) {
                    activeFocusKeywords.clear();
                    activeFocusKeywords.addAll(recipe.kitchen.activeFocusKeywords);
                }
                // No need to copy hashtags as they are stored in the recipe directly
            }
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
                // Deprecated: use onCompleteWithResult instead
                // This method is kept for backward compatibility but won't have hotPostIds
                if (getActivity() == null)
                    return;

                boolean more = applyMaxID(finalFeed);
                org.joinmastodon.android.api.session.AccountSessionManager.get(accountID)
                        .filterStatuses(finalFeed, getFilterContext());
                onDataLoaded(finalFeed, more);
            }

            @Override
            public void onCompleteWithResult(FeedResult result) {
                if (getActivity() == null)
                    return;

                // Store hot post IDs for badge display
                if (result.hotPostIds != null) {
                    hotPostIds = new HashSet<>(result.hotPostIds);
                } else {
                    hotPostIds.clear();
                }

                List<Status> finalFeed = result.items;

                // Follow exact pattern from other timelines:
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

        boolean hasKeywords = !activeFocusKeywords.isEmpty();
        boolean hasHashtags = recipe != null && recipe.kitchen != null
                && recipe.kitchen.activeFocusHashtags != null
                && !recipe.kitchen.activeFocusHashtags.isEmpty();

        if (!hasKeywords && !hasHashtags) {
            moreLikeThisHeader.setVisibility(View.GONE);
            // Ensure no height is taken when hidden
            ViewGroup.LayoutParams lp = moreLikeThisHeader.getLayoutParams();
            if (lp != null) {
                lp.height = 0;
                moreLikeThisHeader.setLayoutParams(lp);
            }
        } else {
            moreLikeThisHeader.setVisibility(View.VISIBLE);
            // Restore wrap_content height
            ViewGroup.LayoutParams lp = moreLikeThisHeader.getLayoutParams();
            if (lp != null) {
                lp.height = ViewGroup.LayoutParams.WRAP_CONTENT;
                moreLikeThisHeader.setLayoutParams(lp);
            }

            focusKeywordsContainer.removeAllViews();

            // Add hashtags first (with # prefix)
            if (hasHashtags) {
                for (String hashtag : recipe.kitchen.activeFocusHashtags) {
                    addKeywordChip("#" + hashtag);
                }
            }

            // Add keywords
            for (String keyword : activeFocusKeywords) {
                addKeywordChip(keyword);
            }
        }
    }

    private void addKeywordChip(String text) {
        TextView chip = new TextView(getContext());
        chip.setText(text);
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
            // FIX BUG1: Don't clear keywords/hashtags until after successful save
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
