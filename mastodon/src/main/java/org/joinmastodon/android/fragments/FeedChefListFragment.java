package org.joinmastodon.android.fragments;

import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.TextView;

import org.joinmastodon.android.R;
import org.joinmastodon.android.api.MastodonAPIController;
import org.joinmastodon.android.api.session.AccountLocalPreferences;
import org.joinmastodon.android.api.session.AccountSession;
import org.joinmastodon.android.api.session.AccountSessionManager;
import org.joinmastodon.android.api.session.FeedRecipeStorage;
import org.joinmastodon.android.model.FeedRecipe;
import org.joinmastodon.android.model.TimelineDefinition;
import org.joinmastodon.android.ui.M3AlertDialogBuilder;
import org.joinmastodon.android.ui.utils.UiUtils;
import android.widget.Toast;
import android.util.Log;

import java.util.ArrayList;
import java.util.List;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import me.grishka.appkit.Nav;

public class FeedChefListFragment extends MastodonRecyclerFragment<FeedRecipe> {
    private static final String TAG = "FeedChefListFragment";
    private String accountID;
    private RecipesAdapter adapter;
    private boolean hasBeenShownBefore = false;

    public FeedChefListFragment() {
        super(20);
        setListLayoutId(R.layout.recycler_fragment_no_refresh);
    }

    @Override
    public void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setTitle(R.string.feed_chef);
        setRefreshEnabled(false);
        if (getArguments() != null) {
            accountID = getArguments().getString("account");
        }
        if (accountID == null) {
            List<AccountSession> accounts = AccountSessionManager.getInstance().getLoggedInAccounts();
            if (accounts.isEmpty()) {
                Log.w(TAG, "No logged-in accounts available for FeedChef");
                // Explicitamente deixar accountID como null para que a validação em onViewCreated funcione
                // Show error and finish activity if possible
                if (getActivity() != null) {
                    Toast.makeText(getActivity(), R.string.err_not_logged_in, Toast.LENGTH_SHORT).show();
                    getActivity().finish();
                }
                // accountID permanece null - será validado em onViewCreated
                return;
            }
            accountID = accounts.get(0).getID();
        }
    }
    
    @Override
    protected void onShown() {
        super.onShown();
        // Validação: não tentar carregar dados se accountID não for válido
        if (accountID == null || accountID.isEmpty()) {
            Log.w(TAG, "onShown called but accountID is invalid, skipping data load");
            return;
        }
        // Reload data when fragment becomes visible to ensure UI is in sync
        // This handles cases where recipes were modified in other fragments/activities
        if (!dataLoading && list != null) {
            if (hasBeenShownBefore) {
                // Returning from another fragment (e.g., after editing a recipe)
                // Use reload() to clear existing data first and then load fresh data
                Log.d(TAG, "Fragment shown again, reloading data");
                reload();
            } else {
                // First time showing - just load data normally
                Log.d(TAG, "Fragment shown for first time, loading data");
                hasBeenShownBefore = true;
                if (!loaded) {
                    loadData();
                }
            }
        }
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);
        
        // Validação crítica: garantir accountID válido antes de qualquer uso
        if (accountID == null || accountID.isEmpty()) {
            Log.e(TAG, "accountID is null or empty, cannot initialize FeedChef");
            if (getActivity() != null) {
                Toast.makeText(getActivity(), R.string.err_not_logged_in, Toast.LENGTH_SHORT).show();
                getActivity().finish();
            }
            return; // Fragmento em estado seguro no-op
        }
        
        // Add FAB programmatically to content_wrap
        View contentWrap = view.findViewById(me.grishka.appkit.R.id.content_wrap);
        if (contentWrap != null && contentWrap instanceof FrameLayout) {
            ImageButton fab = new ImageButton(getActivity());
            fab.setId(R.id.fab_add);
            fab.setImageResource(R.drawable.ic_fluent_add_24_regular);
            fab.setBackgroundResource(R.drawable.bg_fab);
            fab.setContentDescription(getString(R.string.create_recipe));
            fab.setScaleType(android.widget.ImageView.ScaleType.CENTER);
            
            FrameLayout.LayoutParams params = new FrameLayout.LayoutParams(
                (int) (56 * getResources().getDisplayMetrics().density),
                (int) (56 * getResources().getDisplayMetrics().density));
            params.gravity = android.view.Gravity.BOTTOM | android.view.Gravity.END;
            int margin = (int) (16 * getResources().getDisplayMetrics().density);
            params.setMargins(margin, margin, margin, margin);
            fab.setLayoutParams(params);
            
            fab.setOnClickListener(v -> {
                Bundle args = new Bundle();
                args.putString("account", accountID);
                Nav.go(getActivity(), FeedChefBuilderFragment.class, args);
            });
            
            ((FrameLayout) contentWrap).addView(fab);
        }
    }

    @Override
    protected void doLoadData(int offset, int count) {
        // Validação adicional: garantir accountID válido antes de carregar dados
        if (accountID == null || accountID.isEmpty()) {
            Log.e(TAG, "accountID is null or empty in doLoadData, cannot load recipes");
            android.app.Activity activity = getActivity();
            if (activity != null) {
                activity.runOnUiThread(() -> {
                    Toast.makeText(activity, R.string.err_not_logged_in, Toast.LENGTH_SHORT).show();
                    activity.finish();
                });
            }
            return;
        }
        
        // Execute loading and deduplication on background thread to avoid blocking UI
        MastodonAPIController.runInBackground(() -> {
            try {
                // Ensure storage is initialized with ApplicationContext (more stable than Activity context)
                android.app.Activity activity = getActivity();
                if (activity == null) {
                    Log.e(TAG, "Cannot load recipes: activity is null");
                    return;
                }
                
                // Always create storage with ApplicationContext to avoid lifecycle issues
                FeedRecipeStorage storageToUse = new FeedRecipeStorage(activity.getApplicationContext(), accountID);
                
                // Load recipes from storage (this may involve I/O operations)
                List<FeedRecipe> recipes = storageToUse.loadRecipes();
                Log.d(TAG, "Raw load returned " + recipes.size() + " recipes from storage");
                
                // Remove duplicates by ID (keep the last occurrence) - storage should handle this, but be safe
                java.util.Map<String, FeedRecipe> uniqueRecipes = new java.util.LinkedHashMap<>();
                for (FeedRecipe recipe : recipes) {
                    if (recipe != null && recipe.id != null && !recipe.id.isEmpty()) {
                        uniqueRecipes.put(recipe.id, recipe);
                    }
                }
                recipes = new ArrayList<>(uniqueRecipes.values());
                
                Log.d(TAG, "Loaded " + recipes.size() + " unique recipes from storage (accountID: " + accountID + ")");
                // Log all recipe IDs for debugging
                for (FeedRecipe r : recipes) {
                    Log.d(TAG, "  Recipe in storage: " + (r != null ? r.id : "null"));
                }
                
                // Post results back to UI thread
                // Reuse activity variable already declared above
                if (activity == null) {
                    Log.w(TAG, "Activity is null, cannot update UI");
                    return;
                }
                
                // Capture recipes list for use in UI thread
                final List<FeedRecipe> finalRecipes = recipes;
                activity.runOnUiThread(() -> {
                    // Always clear data before adding new items to prevent duplicates
                    // This is necessary because:
                    // 1. onDataLoaded() only clears if refreshing==true
                    // 2. reload() clears data but then the Preloader adds items back via data.addAll()
                    // 3. There may be timing issues where data is re-added before being cleared
                    Log.d(TAG, "Updating UI with " + finalRecipes.size() + " recipes, current data size: " + data.size());
                    data.clear();
                    onDataLoaded(finalRecipes, false);
                });
            } catch (Exception e) {
                // Log error on background thread
                Log.e(TAG, "Error loading recipes", e);
                
                // Post error handling to UI thread
                // Get activity for error handling (may be different from the one in try block)
                android.app.Activity errorActivity = getActivity();
                if (errorActivity == null) {
                    Log.w(TAG, "Activity is null, cannot show error toast");
                    return;
                }
                
                errorActivity.runOnUiThread(() -> {
                    Toast.makeText(errorActivity, R.string.error_loading_recipes, Toast.LENGTH_SHORT).show();
                    onDataLoaded(new ArrayList<>(), false);
                });
            }
        });
    }

    @Override
    protected RecyclerView.Adapter<?> getAdapter() {
        return adapter = new RecipesAdapter();
    }

    /**
     * Shows the delete confirmation dialog for a recipe.
     * @param recipe The recipe to delete
     * @param position The position of the recipe in the data list
     */
    private void showDeleteConfirmation(FeedRecipe recipe, int position) {
        String recipeName = recipe.meta != null && recipe.meta.name != null 
            ? recipe.meta.name 
            : "this recipe";
        
        Log.d(TAG, "Showing delete confirmation dialog for recipe: " + recipe.id + " (" + recipeName + ")");
        new M3AlertDialogBuilder(getActivity())
            .setTitle(R.string.delete)
            .setMessage(getString(R.string.sk_delete_list_confirm, recipeName))
            .setPositiveButton(R.string.delete, (dlg, which) -> performDeletion(recipe, position))
            .setNegativeButton(R.string.cancel, null)
            .show();
    }

    /**
     * Orchestrates the deletion of a recipe: validates accountID, removes from UI, and triggers storage deletion.
     * @param recipe The recipe to delete
     * @param position The position of the recipe in the data list
     */
    private void performDeletion(FeedRecipe recipe, int position) {
        Log.d(TAG, "Delete confirmation dialog: User confirmed deletion");
        
        // Validação defensiva: garantir accountID válido
        if (accountID == null || accountID.isEmpty()) {
            Log.e(TAG, "accountID is invalid when deleting recipe");
            Toast.makeText(getActivity(), R.string.err_not_logged_in, Toast.LENGTH_SHORT).show();
            return;
        }
        
        Log.d(TAG, "Deleting recipe: " + recipe.id);
        
        // Remove from UI immediately for better responsiveness
        if (position >= 0 && position < data.size()) {
            data.remove(position);
            // Notify adapter - use list.getAdapter() as fallback
            RecyclerView.Adapter<?> adapterToNotify = adapter != null ? adapter : (list != null ? list.getAdapter() : null);
            if (adapterToNotify != null) {
                adapterToNotify.notifyItemRemoved(position);
                Log.d(TAG, "Notified adapter of removal at position: " + position);
            } else {
                Log.w(TAG, "Adapter not available, UI may not update immediately");
            }
            Log.d(TAG, "Removed recipe from UI at position: " + position);
        } else {
            Log.w(TAG, "Recipe not found in data list for removal: " + recipe.id);
        }
        
        // Execute deletion from storage and preferences on background thread
        // Capture activity and accountID before going to background thread
        android.app.Activity activity = getActivity();
        if (activity == null) {
            Log.e(TAG, "Activity is null, cannot delete recipe");
            return;
        }
        
        // Use application context to avoid issues with activity lifecycle
        android.content.Context appContext = activity.getApplicationContext();
        final String finalAccountID = accountID;
        final String finalRecipeId = recipe.id;
        
        // Call storage deletion on background thread
        deleteRecipeFromStorage(finalRecipeId, appContext, finalAccountID);
    }

    /**
     * Performs the actual storage I/O operations for recipe deletion.
     * Handles storage deletion, preferences/timelines updates, verification, and UI feedback.
     * @param recipeId The ID of the recipe to delete
     * @param appContext The application context (for storage operations)
     * @param accountId The account ID
     */
    private void deleteRecipeFromStorage(String recipeId, android.content.Context appContext, String accountId) {
        // Capture activity before going to background thread
        final android.app.Activity activity = getActivity();
        
        MastodonAPIController.runInBackground(() -> {
            try {
                // Create storage instance with application context (more stable than activity context)
                FeedRecipeStorage storageToUse = new FeedRecipeStorage(appContext, accountId);
                
                Log.d(TAG, "Attempting to delete recipe: " + recipeId);
                
                // Delete from storage (this involves I/O operations with commit())
                storageToUse.deleteRecipe(recipeId);
                
                // Verify deletion by trying to load the recipe
                java.util.Optional<FeedRecipe> verifyRecipe = storageToUse.getRecipeById(recipeId);
                if (verifyRecipe.isPresent()) {
                    Log.e(TAG, "VERIFICATION FAILED: Recipe still exists after deletion: " + recipeId);
                } else {
                    Log.d(TAG, "VERIFICATION SUCCESS: Recipe confirmed deleted from storage: " + recipeId);
                }
                
                // Also remove from timelines if it exists there
                AccountLocalPreferences prefs = AccountSessionManager.get(accountId).getLocalPreferences();
                if (prefs.timelines != null) {
                    int removedCount = 0;
                    for (int i = prefs.timelines.size() - 1; i >= 0; i--) {
                        TimelineDefinition tl = prefs.timelines.get(i);
                        if (tl != null 
                            && tl.getType() == TimelineDefinition.TimelineType.FEED_CHEF 
                            && recipeId.equals(tl.getRecipeId())) {
                            prefs.timelines.remove(i);
                            removedCount++;
                        }
                    }
                    if (removedCount > 0) {
                        prefs.save();
                        Log.d(TAG, "Removed " + removedCount + " timeline(s) for recipe: " + recipeId);
                    }
                }
                
                // Show success toast on UI thread
                if (activity != null) {
                    activity.runOnUiThread(() -> {
                        Toast.makeText(activity, R.string.recipe_deleted, Toast.LENGTH_SHORT).show();
                    });
                }
            } catch (Exception e) {
                // Log error on background thread
                Log.e(TAG, "Failed to delete recipe: " + recipeId, e);
                e.printStackTrace();
                
                // Post error handling to UI thread
                if (activity != null) {
                    activity.runOnUiThread(() -> {
                        Toast.makeText(activity, R.string.error_deleting_recipe, Toast.LENGTH_LONG).show();
                        // Reload data to ensure UI consistency in case of error
                        loadData();
                    });
                }
            }
        });
    }

    private class RecipesAdapter extends RecyclerView.Adapter<RecipesAdapter.ViewHolder> {
        @NonNull
        @Override
        public ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            View v = LayoutInflater.from(parent.getContext()).inflate(R.layout.item_feed_recipe, parent, false);
            return new ViewHolder(v);
        }

        @Override
        public void onBindViewHolder(@NonNull ViewHolder holder, int position) {
            FeedRecipe recipe = data.get(position);
            if (recipe.meta != null) {
                holder.name.setText(recipe.meta.name);
                
                // Bind icon
                if (holder.icon != null) {
                    int iconRes = R.drawable.ic_fluent_food_pizza_24_regular; // default
                    if (recipe.meta.icon != null) {
                        try {
                            TimelineDefinition.Icon icon = TimelineDefinition.Icon.valueOf(recipe.meta.icon);
                            iconRes = icon.iconRes;
                        } catch (IllegalArgumentException e) {
                            // ignore
                        }
                    }
                    holder.icon.setImageResource(iconRes);
                }
            }
            if (recipe.pantry != null) {
                String desc = recipe.pantry.scope + " • " + (recipe.pantry.hashtagsInclude != null ? recipe.pantry.hashtagsInclude.size() : 0) + " tags";
                holder.desc.setText(desc);
            }
            
            // Store the recipe ID in the holder's tag to avoid issues with position changes
            // Using the main tag for recipe ID (most reliable)
            holder.itemView.setTag(recipe.id);
            
            // Configurar listeners apenas se os botões existirem
            if (holder.editBtn != null) {
                holder.editBtn.setOnClickListener(v -> {
                    Bundle args = new Bundle();
                    args.putString("account", accountID);
                    args.putString("recipe_id", recipe.id);
                    Nav.go(getActivity(), FeedChefBuilderFragment.class, args);
                });
            }
            
            if (holder.openBtn != null) {
                holder.openBtn.setOnClickListener(v -> {
                    Bundle args = new Bundle();
                    args.putString("account", accountID);
                    args.putString("recipe_id", recipe.id);
                    Nav.go(getActivity(), FeedChefTimelineFragment.class, args);
                });
            }
            
            if (holder.deleteBtn != null) {
                holder.deleteBtn.setOnClickListener(v -> {
                    Log.d(TAG, "Delete button clicked!");
                    
                    // Get recipe ID from the itemView tag (most reliable method)
                    // This avoids issues with RecyclerView position changes
                    String recipeId = null;
                    Object tag = holder.itemView.getTag();
                    if (tag instanceof String) {
                        recipeId = (String) tag;
                        Log.d(TAG, "Got recipe ID from itemView tag: " + recipeId);
                    } else {
                        // Fallback: try to get from position if tag is not available
                        int currentPos = holder.getBindingAdapterPosition();
                        if (currentPos == RecyclerView.NO_POSITION) {
                            currentPos = holder.getAdapterPosition();
                        }
                        if (currentPos != RecyclerView.NO_POSITION && currentPos >= 0 && currentPos < data.size()) {
                            FeedRecipe recipeFromPos = data.get(currentPos);
                            if (recipeFromPos != null && recipeFromPos.id != null) {
                                recipeId = recipeFromPos.id;
                                Log.d(TAG, "Got recipe ID from position " + currentPos + ": " + recipeId);
                            }
                        }
                    }
                    
                    if (recipeId == null || recipeId.isEmpty()) {
                        Log.e(TAG, "Cannot delete: recipe ID is null or empty");
                        Toast.makeText(getActivity(), "Error: Could not identify recipe to delete", Toast.LENGTH_SHORT).show();
                        return;
                    }
                    
                    // Find the recipe by ID (more reliable than using position)
                    FeedRecipe recipeToDelete = null;
                    int foundPosition = -1;
                    for (int i = 0; i < data.size(); i++) {
                        FeedRecipe r = data.get(i);
                        if (r != null && r.id != null && r.id.equals(recipeId)) {
                            recipeToDelete = r;
                            foundPosition = i;
                            break;
                        }
                    }
                    
                    if (recipeToDelete == null) {
                        Log.e(TAG, "Cannot delete: recipe not found in data list with ID: " + recipeId);
                        Toast.makeText(getActivity(), "Error: Recipe not found", Toast.LENGTH_SHORT).show();
                        return;
                    }
                    
                    // Show confirmation dialog with extracted method
                    showDeleteConfirmation(recipeToDelete, foundPosition);
                });
            } else {
                Log.e(TAG, "Cannot set delete button listener: button is null");
            }
            
            if (holder.addToTimelinesBtn != null) {
                holder.addToTimelinesBtn.setOnClickListener(v -> {
                    // Validação defensiva: garantir accountID válido
                    if (accountID == null || accountID.isEmpty()) {
                        Log.e(TAG, "accountID is invalid when adding timeline");
                        Toast.makeText(getActivity(), R.string.err_not_logged_in, Toast.LENGTH_SHORT).show();
                        return;
                    }
                    
                    String recipeName = recipe.meta != null && recipe.meta.name != null 
                        ? recipe.meta.name 
                        : "Custom Feed";
                    TimelineDefinition timelineDef = TimelineDefinition.ofFeedChef(recipe.id, recipeName);
                    
                    // Set icon if available
                    if (recipe.meta != null && recipe.meta.icon != null) {
                        try {
                            TimelineDefinition.Icon icon = TimelineDefinition.Icon.valueOf(recipe.meta.icon);
                            timelineDef.setIcon(icon);
                        } catch (IllegalArgumentException e) {
                            // ignore invalid icon
                        }
                    }
                    
                    AccountLocalPreferences prefs = AccountSessionManager.get(accountID).getLocalPreferences();
                    
                    // Get current timelines list (create new if null)
                    ArrayList<TimelineDefinition> currentTimelines = prefs.timelines != null 
                        ? new ArrayList<>(prefs.timelines) 
                        : new ArrayList<>();
                    
                    // Check if already added
                    boolean alreadyExists = currentTimelines.stream().anyMatch(tl -> 
                        tl != null 
                        && tl.getType() == TimelineDefinition.TimelineType.FEED_CHEF 
                        && recipe.id.equals(tl.getRecipeId())
                    );
                    
                    if (alreadyExists) {
                        Toast.makeText(getActivity(), "Timeline already added", Toast.LENGTH_SHORT).show();
                    } else {
                        // Add new timeline and save
                        currentTimelines.add(timelineDef);
                        prefs.timelines = currentTimelines;
                        prefs.save();
                        Toast.makeText(getActivity(), "Added to timelines: " + recipeName, Toast.LENGTH_SHORT).show();
                    }
                });
            } else {
                Log.e(TAG, "Cannot set addToTimelines button listener: button is null");
            }
        }

        @Override
        public int getItemCount() {
            return data.size();
        }

        class ViewHolder extends RecyclerView.ViewHolder {
            TextView name, desc;
            ImageView icon;
            Button deleteBtn, addToTimelinesBtn, editBtn, openBtn;
            
            ViewHolder(View itemView) {
                super(itemView);
                name = itemView.findViewById(R.id.recipe_name);
                desc = itemView.findViewById(R.id.recipe_desc);
                icon = itemView.findViewById(R.id.recipe_icon);
                deleteBtn = itemView.findViewById(R.id.btn_delete);
                addToTimelinesBtn = itemView.findViewById(R.id.btn_add_to_timelines);
                editBtn = itemView.findViewById(R.id.btn_edit);
                openBtn = itemView.findViewById(R.id.btn_open);
                
                // Validação defensiva: garantir que todos os botões foram encontrados
                if (deleteBtn == null) {
                    Log.e(TAG, "deleteBtn not found in layout!");
                }
                if (addToTimelinesBtn == null) {
                    Log.e(TAG, "addToTimelinesBtn not found in layout!");
                }
                if (editBtn == null) {
                    Log.e(TAG, "editBtn not found in layout!");
                }
                if (openBtn == null) {
                    Log.e(TAG, "openBtn not found in layout!");
                }
            }
        }
    }
}
