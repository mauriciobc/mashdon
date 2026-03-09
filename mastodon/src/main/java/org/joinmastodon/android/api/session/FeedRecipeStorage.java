package org.joinmastodon.android.api.session;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Log;

import com.google.gson.Gson;
import com.google.gson.JsonSyntaxException;
import com.google.gson.reflect.TypeToken;

import org.joinmastodon.android.api.MastodonAPIController;
import org.joinmastodon.android.model.FeedRecipe;

import java.lang.ref.WeakReference;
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

    private static final java.util.concurrent.ConcurrentHashMap<String, WeakReference<Object>> LOCK_MAP
            = new java.util.concurrent.ConcurrentHashMap<>();

    private final SharedPreferences prefs;
    private final Gson gson;
    private final Object lock;

    public FeedRecipeStorage(Context context, String accountID) {
        this.prefs = context.getSharedPreferences(accountID + PREFS_SUFFIX, Context.MODE_PRIVATE);
        this.gson = MastodonAPIController.gson;
        this.lock = getOrCreateLock(accountID);
    }

    private static Object getOrCreateLock(String accountID) {
        WeakReference<Object> ref = LOCK_MAP.compute(accountID, (k, existing) -> {
            if (existing != null) {
                Object o = existing.get();
                if (o != null) return existing;
            }
            return new WeakReference<>(new Object());
        });
        return ref.get();
    }

    /**
     * Removes the per-account lock entry. Call on account logout/removal so the lock can be GC'd.
     */
    public static void clearLock(String accountID) {
        LOCK_MAP.remove(accountID);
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
            Log.e(TAG, "Corrupt recipe JSON detected. Resetting to empty.", e);
            return new ArrayList<>();
        }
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
}

