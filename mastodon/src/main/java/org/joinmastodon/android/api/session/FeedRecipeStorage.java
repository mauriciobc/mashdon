package org.joinmastodon.android.api.session;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Log;

import com.google.gson.Gson;
import com.google.gson.reflect.TypeToken;

import org.joinmastodon.android.api.MastodonAPIController;
import org.joinmastodon.android.model.FeedRecipe;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

public class FeedRecipeStorage {
    private static final String TAG = "FeedRecipeStorage";
    private static final String PREFS_SUFFIX = "_feed_recipes";
    private static final String KEY_RECIPES = "recipes";
    private final SharedPreferences prefs;
    private final Gson gson;
    private final Object lock = new Object(); // Lock para sincronização

    public FeedRecipeStorage(Context context, String accountID) {
        this.prefs = context.getSharedPreferences(accountID + PREFS_SUFFIX, Context.MODE_PRIVATE);
        this.gson = MastodonAPIController.gson;
    }

    public void saveRecipe(FeedRecipe recipe) {
        // Validate recipe structure
        if (recipe == null) {
            Log.e(TAG, "Attempted to save null recipe");
            throw new IllegalArgumentException("Recipe cannot be null");
        }
        
        if (recipe.id == null || recipe.id.isEmpty()) {
            Log.e(TAG, "Attempted to save recipe with null/empty ID");
            throw new IllegalArgumentException("Recipe must have a valid ID");
        }
        
        // Validate basic structure (meta is required for display)
        if (recipe.meta == null) {
            Log.w(TAG, "Recipe " + recipe.id + " missing meta, creating default");
            recipe.meta = new FeedRecipe.RecipeMeta();
            recipe.meta.name = "Unnamed Recipe";
        } else if (recipe.meta.name == null || recipe.meta.name.trim().isEmpty()) {
            Log.w(TAG, "Recipe " + recipe.id + " has empty name, setting default");
            recipe.meta.name = "Unnamed Recipe";
        }
        
        synchronized (lock) {
            // Load recipes directly from JSON without auto-saving to avoid interference
            String json = prefs.getString(KEY_RECIPES, "[]");
            List<FeedRecipe> recipes;
            try {
                recipes = gson.fromJson(json, new TypeToken<List<FeedRecipe>>(){}.getType());
                if (recipes == null) {
                    recipes = new ArrayList<>();
                }
            } catch (Exception e) {
                Log.e(TAG, "Error parsing recipes JSON", e);
                recipes = new ArrayList<>();
            }
            
            // Remove duplicados por ID primeiro (mantém apenas o último)
            // Usar LinkedHashMap preserva ordem de inserção
            Map<String, FeedRecipe> uniqueRecipes = new LinkedHashMap<>();
            for (FeedRecipe r : recipes) {
                if (r != null && r.id != null && !r.id.isEmpty()) {
                    uniqueRecipes.put(r.id, r);
                }
            }
            recipes = new ArrayList<>(uniqueRecipes.values());
            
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
                Log.d(TAG, "Updated recipe: " + recipe.id);
            } else {
                // Add new recipe at the end
                recipes.add(recipe);
                Log.d(TAG, "Added new recipe: " + recipe.id);
            }
            
            // Save the final list
            saveAll(recipes);
        }
    }

    public List<FeedRecipe> loadRecipes() {
        synchronized (lock) {
            String json = prefs.getString(KEY_RECIPES, "[]");
            try {
                List<FeedRecipe> recipes = gson.fromJson(json, new TypeToken<List<FeedRecipe>>(){}.getType());
                if (recipes == null) {
                    return new ArrayList<>();
                }
                
                // Remove duplicados e receitas inválidas
                Map<String, FeedRecipe> uniqueRecipes = new LinkedHashMap<>();
                for (FeedRecipe r : recipes) {
                    if (r != null && r.id != null && !r.id.isEmpty()) {
                        uniqueRecipes.put(r.id, r);
                    }
                }
                
                // Se encontramos duplicados, salvar a lista limpa
                // Mas fazer isso de forma assíncrona para evitar interferir com operações em andamento
                if (uniqueRecipes.size() != recipes.size()) {
                    Log.w(TAG, "Found " + (recipes.size() - uniqueRecipes.size()) + " duplicate/invalid recipes, cleaning up");
                    List<FeedRecipe> cleanedRecipes = new ArrayList<>(uniqueRecipes.values());
                    // Salvar em uma nova transação para evitar conflitos
                    try {
                        String cleanedJson = gson.toJson(cleanedRecipes);
                        prefs.edit().putString(KEY_RECIPES, cleanedJson).commit();
                        Log.d(TAG, "Cleaned up duplicates, saved " + cleanedRecipes.size() + " recipes");
                    } catch (Exception e) {
                        Log.e(TAG, "Error saving cleaned recipes", e);
                    }
                    return cleanedRecipes;
                }
                
                return recipes;
            } catch (Exception e) {
                Log.e(TAG, "Error loading recipes", e);
                return new ArrayList<>();
            }
        }
    }

    public void deleteRecipe(String recipeId) {
        if (recipeId == null || recipeId.isEmpty()) {
            Log.w(TAG, "Attempted to delete recipe with null/empty ID");
            return;
        }
        
        synchronized (lock) {
            // Load recipes directly from JSON to avoid nested synchronized calls
            String json = prefs.getString(KEY_RECIPES, "[]");
            List<FeedRecipe> recipes;
            try {
                recipes = gson.fromJson(json, new TypeToken<List<FeedRecipe>>(){}.getType());
                if (recipes == null) {
                    recipes = new ArrayList<>();
                }
            } catch (Exception e) {
                Log.e(TAG, "Error parsing recipes JSON in deleteRecipe", e);
                recipes = new ArrayList<>();
            }
            
            // Remove all occurrences (shouldn't have duplicates, but be safe)
            boolean removed = false;
            int initialSize = recipes.size();
            for (int i = recipes.size() - 1; i >= 0; i--) {
                FeedRecipe r = recipes.get(i);
                if (r != null && r.id != null && r.id.equals(recipeId)) {
                    recipes.remove(i);
                    removed = true;
                    Log.d(TAG, "Found and removed recipe at index " + i + ": " + recipeId);
                }
            }
            
            if (removed) {
                // Save the updated list
                saveAll(recipes);
                Log.d(TAG, "Successfully deleted recipe: " + recipeId + " (was " + initialSize + " recipes, now " + recipes.size() + ")");
                
                // Verify deletion by checking if recipe still exists
                boolean stillExists = recipes.stream().anyMatch(r -> r != null && r.id != null && r.id.equals(recipeId));
                if (stillExists) {
                    Log.e(TAG, "ERROR: Recipe still exists after deletion! This should not happen.");
                } else {
                    Log.d(TAG, "Verified: Recipe successfully removed from storage");
                }
            } else {
                Log.w(TAG, "Recipe not found for deletion: " + recipeId + " (searched in " + recipes.size() + " recipes)");
                // Log all recipe IDs for debugging
                for (int i = 0; i < recipes.size(); i++) {
                    FeedRecipe r = recipes.get(i);
                    Log.d(TAG, "  Recipe[" + i + "]: id=" + (r != null ? r.id : "null"));
                }
            }
        }
    }

    public Optional<FeedRecipe> getRecipeById(String recipeId) {
        if (recipeId == null || recipeId.isEmpty()) {
            return Optional.empty();
        }
        return loadRecipes().stream()
                .filter(r -> r != null && r.id != null && r.id.equals(recipeId))
                .findFirst();
    }

    private void saveAll(List<FeedRecipe> recipes) {
        try {
            String json = gson.toJson(recipes);
            boolean success = prefs.edit().putString(KEY_RECIPES, json).commit();
            if (!success) {
                Log.e(TAG, "Failed to save recipes to SharedPreferences");
                throw new RuntimeException("Failed to save recipes");
            }
            Log.d(TAG, "Saved " + recipes.size() + " recipes");
        } catch (Exception e) {
            Log.e(TAG, "Error saving recipes", e);
            throw new RuntimeException("Error saving recipes", e);
        }
    }
}

