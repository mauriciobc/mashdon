package org.joinmastodon.android.api.session;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Log;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonParser;
import com.google.gson.JsonSyntaxException;
import com.google.gson.reflect.TypeToken;

import org.joinmastodon.android.api.MastodonAPIController;
import org.joinmastodon.android.model.FeedRecipe;

import java.util.ArrayList;
import java.util.Collections;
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
    // Lock for in-memory synchronization (prevents race conditions between threads)
    private final Object lock = new Object(); 

    public FeedRecipeStorage(Context context, String accountID) {
        this.prefs = context.getSharedPreferences(accountID + PREFS_SUFFIX, Context.MODE_PRIVATE);
        // Dependency Injection preferred, but using Singleton access for now to match your arch
        this.gson = MastodonAPIController.gson; 
    }

    /**
     * Saves a recipe.
     * Uses apply() for async disk write to prevent UI blocking.
     */
    public void saveRecipe(FeedRecipe recipe) {
        validateRecipe(recipe);

        synchronized (lock) {
            List<FeedRecipe> currentRecipes = loadRecipesInternal();

            // Use LinkedHashMap to preserve order and handle duplicates by ID
            Map<String, FeedRecipe> map = new LinkedHashMap<>();
            for (FeedRecipe r : currentRecipes) {
                if (isValid(r)) map.put(r.id, r);
            }

            // Put the new/updated recipe (overwrites existing ID if present)
            map.put(recipe.id, recipe);

            saveListInternal(new ArrayList<>(map.values()));
        }
    }

    /**
     * Loads recipes. 
     * PURE READ operation. No side effects. No I/O writing.
     */
    public List<FeedRecipe> loadRecipes() {
        synchronized (lock) {
            return loadRecipesInternal();
        }
    }

    public void deleteRecipe(String recipeId) {
        if (recipeId == null) return;

        synchronized (lock) {
            List<FeedRecipe> currentRecipes = loadRecipesInternal();
            boolean removed = currentRecipes.removeIf(r -> r.id != null && r.id.equals(recipeId));

            if (removed) {
                saveListInternal(currentRecipes);
                Log.d(TAG, "Deleted recipe: " + recipeId);
            }
        }
    }

    public Optional<FeedRecipe> getRecipeById(String recipeId) {
        if (recipeId == null) return Optional.empty();
        
        // Optimization: Don't parse the whole JSON if we can avoid it?
        // Sadly, with SharedPreferences we MUST parse the whole JSON to find one item.
        // This is why File Storage is better for scalability.
        return loadRecipes().stream()
                .filter(r -> r.id != null && r.id.equals(recipeId))
                .findFirst();
    }

    // --- Internals ---

    private List<FeedRecipe> loadRecipesInternal() {
        String json = prefs.getString(KEY_RECIPES, "[]");
        if (json == null || json.isEmpty() || "[]".equals(json)) {
            return new ArrayList<>();
        }

        // Try standard parsing first (fast path for valid JSON)
        try {
            List<FeedRecipe> list = gson.fromJson(json, new TypeToken<List<FeedRecipe>>(){}.getType());
            // Filter out nulls/corrupt data immediately upon read
            if (list == null) return new ArrayList<>();
            
            // Migrate legacy fields
            for (FeedRecipe r : list) {
                if (r != null) r.migrate();
            }

            // Remove nulls from the list in-memory so callers don't crash
            list.removeIf(r -> !isValid(r));
            return list;
        } catch (JsonSyntaxException e) {
            Log.w(TAG, "Standard JSON parse failed, attempting recovery for corrupted JSON", e);
            // Fall through to recovery attempt
        }

        // Recovery: Attempt to parse individual recipes from corrupted JSON
        return recoverValidRecipes(json);
    }

    private void saveListInternal(List<FeedRecipe> recipes) {
        try {
            String json = gson.toJson(recipes);
            // CRITICAL FIX: Use apply() instead of commit()
            // apply() writes to memory immediately (safe for next read) and disk asynchronously (safe for UI)
            prefs.edit().putString(KEY_RECIPES, json).apply();
        } catch (Exception e) {
            Log.e(TAG, "Failed to serialize recipes", e);
        }
    }

    private boolean isValid(FeedRecipe r) {
        return r != null && r.id != null && !r.id.isEmpty();
    }

    private void validateRecipe(FeedRecipe recipe) {
        if (recipe == null) throw new IllegalArgumentException("Recipe cannot be null");
        if (recipe.id == null || recipe.id.isEmpty()) throw new IllegalArgumentException("Recipe ID missing");
        
        if (recipe.meta == null) recipe.meta = new FeedRecipe.RecipeMeta();
        if (recipe.meta.name == null || recipe.meta.name.trim().isEmpty()) {
            recipe.meta.name = "Untitled Recipe";
        }
    }

    /**
     * Attempts to recover valid recipes from corrupted JSON by parsing individual elements.
     * Skips corrupted recipes but preserves valid ones to avoid complete data loss.
     *
     * @param json The potentially corrupted JSON string
     * @return List of valid recipes that could be recovered
     */
    private List<FeedRecipe> recoverValidRecipes(String json) {
        List<FeedRecipe> recovered = new ArrayList<>();

        try {
            // Parse JSON manually to extract individual elements
            JsonElement root = JsonParser.parseString(json);
            if (!root.isJsonArray()) {
                Log.e(TAG, "JSON root is not an array, cannot recover recipes");
                return new ArrayList<>();
            }

            JsonArray array = root.getAsJsonArray();
            int totalRecipes = array.size();
            int recoveredCount = 0;
            int skippedCount = 0;

            for (int i = 0; i < array.size(); i++) {
                try {
                    JsonElement element = array.get(i);
                    if (element == null || element.isJsonNull()) {
                        skippedCount++;
                        continue;
                    }

                    FeedRecipe recipe = gson.fromJson(element, FeedRecipe.class);
                    if (recipe != null && isValid(recipe)) {
                        // Migrate legacy fields
                        recipe.migrate();
                        recovered.add(recipe);
                        recoveredCount++;
                    } else {
                        skippedCount++;
                        Log.d(TAG, "Skipping invalid recipe at index " + i + " (null or missing ID)");
                    }
                } catch (JsonSyntaxException e) {
                    skippedCount++;
                    Log.w(TAG, "Failed to parse recipe at index " + i + ", skipping", e);
                    // Continue to next recipe
                } catch (Exception e) {
                    skippedCount++;
                    Log.w(TAG, "Unexpected error parsing recipe at index " + i + ", skipping", e);
                    // Continue to next recipe
                }
            }

            if (recoveredCount < totalRecipes) {
                Log.w(TAG, String.format("Recovered %d/%d recipes from corrupted JSON (skipped %d)",
                        recoveredCount, totalRecipes, skippedCount));
            }

            // Save recovered recipes back to storage (overwrites corrupted JSON)
            if (!recovered.isEmpty()) {
                saveListInternal(recovered);
                Log.i(TAG, "Saved " + recoveredCount + " recovered recipes back to storage");
            } else {
                Log.w(TAG, "No recipes could be recovered from corrupted JSON");
            }

        } catch (Exception e) {
            Log.e(TAG, "Recovery failed completely, all recipes lost", e);
            return new ArrayList<>();
        }

        return recovered;
    }
}

