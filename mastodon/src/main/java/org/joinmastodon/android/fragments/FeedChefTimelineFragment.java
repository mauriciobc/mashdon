package org.joinmastodon.android.fragments;

import android.net.Uri;
import android.os.Bundle;
import android.widget.Toast;

import org.joinmastodon.android.R;
import org.joinmastodon.android.algorithm.FeedEngine;
import org.joinmastodon.android.algorithm.FeedEngineImpl;
import org.joinmastodon.android.api.session.FeedRecipeStorage;
import org.joinmastodon.android.model.FeedRecipe;
import org.joinmastodon.android.model.FilterContext;
import org.joinmastodon.android.model.Status;

import java.util.ArrayList;
import java.util.List;

public class FeedChefTimelineFragment extends StatusListFragment {
    private FeedRecipe recipe;
    private FeedEngine engine;
    private String recipeId;
    private String maxID;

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
    protected void doLoadData(int offset, int count) {
        if (recipe == null || engine == null) {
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
                if (getActivity() == null) return;
                
                // Follow exact pattern from other timelines (FederatedTimelineFragment, LocalTimelineFragment, HashtagTimelineFragment):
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
                if (getActivity() == null) return;
                Toast.makeText(getActivity(), "Error: " + e.getMessage(), Toast.LENGTH_LONG).show();
                onDataLoaded(new ArrayList<>(), false);
            }
        });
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
}

