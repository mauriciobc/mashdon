package org.joinmastodon.android.api.session;

import android.content.Context;
import android.content.SharedPreferences;

import com.google.gson.Gson;
import com.google.gson.reflect.TypeToken;

import org.joinmastodon.android.api.MastodonAPIController;
import org.joinmastodon.android.model.FeedRecipe;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

public class FeedRecipeStorage {
    private static final String PREFS_SUFFIX = "_feed_recipes";
    private static final String KEY_RECIPES = "recipes";
    private final SharedPreferences prefs;
    private final Gson gson;

    public FeedRecipeStorage(Context context, String accountID) {
        this.prefs = context.getSharedPreferences(accountID + PREFS_SUFFIX, Context.MODE_PRIVATE);
        this.gson = MastodonAPIController.gson;
    }

    public void saveRecipe(FeedRecipe recipe) {
        if (recipe == null || recipe.id == null || recipe.id.isEmpty()) {
            throw new IllegalArgumentException("Recipe must have a valid ID");
        }
        List<FeedRecipe> recipes = loadRecipes();
        // Find and update existing recipe with the same ID, or add new one
        int existingIndex = -1;
        for (int i = 0; i < recipes.size(); i++) {
            FeedRecipe r = recipes.get(i);
            if (r != null && r.id != null && r.id.equals(recipe.id)) {
                existingIndex = i;
                break;
            }
        }
        
        if (existingIndex >= 0) {
            // Update existing recipe in place to maintain position
            recipes.set(existingIndex, recipe);
        } else {
            // Add new recipe at the end
            recipes.add(recipe);
        }
        saveAll(recipes);
    }

    public List<FeedRecipe> loadRecipes() {
        String json = prefs.getString(KEY_RECIPES, "[]");
        try {
            List<FeedRecipe> recipes = gson.fromJson(json, new TypeToken<List<FeedRecipe>>(){}.getType());
            return recipes != null ? recipes : new ArrayList<>();
        } catch (Exception e) {
            return new ArrayList<>();
        }
    }

    public void deleteRecipe(String recipeId) {
        if (recipeId == null || recipeId.isEmpty()) {
            return;
        }
        List<FeedRecipe> recipes = loadRecipes();
        boolean removed = false;
        // Remove all occurrences (shouldn't happen, but safety check)
        for (int i = recipes.size() - 1; i >= 0; i--) {
            FeedRecipe r = recipes.get(i);
            if (r != null && r.id != null && r.id.equals(recipeId)) {
                recipes.remove(i);
                removed = true;
                // Only remove the first occurrence to be safe
                break;
            }
        }
        if (removed) {
            saveAll(recipes);
        }
    }

    public Optional<FeedRecipe> getRecipeById(String recipeId) {
        return loadRecipes().stream()
                .filter(r -> r.id.equals(recipeId))
                .findFirst();
    }

    private void saveAll(List<FeedRecipe> recipes) {
        prefs.edit().putString(KEY_RECIPES, gson.toJson(recipes)).apply();
    }
}

