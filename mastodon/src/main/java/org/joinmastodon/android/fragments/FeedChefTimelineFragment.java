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

        engine.processFeed(recipe, new FeedEngine.FeedEngineCallback() {
            @Override
            public void onStageComplete(FeedEngine.Stage stage, List<Status> intermediate) {
                // Optional: show progress
            }

            @Override
            public void onComplete(List<Status> finalFeed) {
                if (getActivity() == null) return;
                // Pagination not supported by FeedEngine yet, so hasMore=false
                onDataLoaded(finalFeed, false);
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
    protected FilterContext getFilterContext() {
        return FilterContext.HOME;
    }

    @Override
    public Uri getWebUri(Uri.Builder base) {
        return null;
    }
}

