package org.joinmastodon.android.fragments;

import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.TextView;

import org.joinmastodon.android.R;
import org.joinmastodon.android.api.session.AccountLocalPreferences;
import org.joinmastodon.android.api.session.AccountSessionManager;
import org.joinmastodon.android.api.session.FeedRecipeStorage;
import org.joinmastodon.android.model.FeedRecipe;
import org.joinmastodon.android.model.TimelineDefinition;
import org.joinmastodon.android.ui.M3AlertDialogBuilder;
import org.joinmastodon.android.ui.utils.UiUtils;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.List;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import me.grishka.appkit.Nav;

public class FeedChefListFragment extends MastodonRecyclerFragment<FeedRecipe> {
    private String accountID;
    private FeedRecipeStorage storage;
    private RecipesAdapter adapter;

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
             try {
                 accountID = AccountSessionManager.getInstance().getLoggedInAccounts().get(0).getID();
             } catch (Exception e) { accountID = ""; }
        }
    }
    
    @Override
    protected void onShown() {
        super.onShown();
        if (!loaded && !dataLoading) {
            loadData();
        } else if (loaded && !dataLoading) {
            // Reload data when fragment becomes visible again (e.g., after saving a recipe)
            loadData();
        }
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);
        storage = new FeedRecipeStorage(getActivity(), accountID);
        
        // Add FAB programmatically to content_wrap
        View contentWrap = view.findViewById(me.grishka.appkit.R.id.content_wrap);
        if (contentWrap != null && contentWrap instanceof FrameLayout) {
            ImageButton fab = new ImageButton(getActivity());
            fab.setId(R.id.fab_add);
            fab.setImageResource(R.drawable.ic_fluent_add_24_regular);
            fab.setBackgroundResource(R.drawable.bg_fab);
            fab.setContentDescription("Create Recipe");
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
        if (storage == null) {
            storage = new FeedRecipeStorage(getActivity(), accountID);
        }
        List<FeedRecipe> recipes = storage.loadRecipes();
        
        // Remove duplicates by ID (keep the last occurrence)
        java.util.Map<String, FeedRecipe> uniqueRecipes = new java.util.LinkedHashMap<>();
        for (FeedRecipe recipe : recipes) {
            if (recipe != null && recipe.id != null && !recipe.id.isEmpty()) {
                uniqueRecipes.put(recipe.id, recipe);
            }
        }
        recipes = new ArrayList<>(uniqueRecipes.values());
        
        // When offset is 0, onDataLoaded will replace existing data
        // When offset > 0, it will append (for pagination, though we don't support it yet)
        onDataLoaded(recipes, false);
    }

    @Override
    protected RecyclerView.Adapter<?> getAdapter() {
        return adapter = new RecipesAdapter();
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
            }
            if (recipe.pantry != null) {
                String desc = recipe.pantry.scope + " • " + (recipe.pantry.hashtagsInclude != null ? recipe.pantry.hashtagsInclude.size() : 0) + " tags";
                holder.desc.setText(desc);
            }
            
            // Store the recipe ID in the holder's tag to avoid issues with position changes
            holder.itemView.setTag(recipe.id);
            
            holder.editBtn.setOnClickListener(v -> {
                Bundle args = new Bundle();
                args.putString("account", accountID);
                args.putString("recipe_id", recipe.id);
                Nav.go(getActivity(), FeedChefBuilderFragment.class, args);
            });
            
            holder.openBtn.setOnClickListener(v -> {
                Bundle args = new Bundle();
                args.putString("account", accountID);
                args.putString("recipe_id", recipe.id);
                Nav.go(getActivity(), FeedChefTimelineFragment.class, args);
            });
            
            holder.deleteBtn.setOnClickListener(v -> {
                // Get the current position (may have changed since binding)
                int currentPos = holder.getAdapterPosition();
                if (currentPos == RecyclerView.NO_POSITION) {
                    return; // Item no longer exists
                }
                
                FeedRecipe recipeToDelete = data.get(currentPos);
                String recipeId = recipeToDelete.id;
                String recipeName = recipeToDelete.meta != null && recipeToDelete.meta.name != null 
                    ? recipeToDelete.meta.name 
                    : "this recipe";
                new M3AlertDialogBuilder(getActivity())
                    .setTitle(R.string.delete)
                    .setMessage(getString(R.string.sk_delete_list_confirm, recipeName))
                    .setPositiveButton(R.string.delete, (dlg, which) -> {
                        // Delete from storage first
                        storage.deleteRecipe(recipeId);
                        
                        // Find and remove from data list by ID (in case position changed)
                        int posToRemove = -1;
                        for (int i = 0; i < data.size(); i++) {
                            if (recipeId.equals(data.get(i).id)) {
                                posToRemove = i;
                                break;
                            }
                        }
                        
                        if (posToRemove >= 0) {
                            data.remove(posToRemove);
                            adapter.notifyItemRemoved(posToRemove);
                        }
                        
                        // Also remove from timelines if it exists there
                        AccountLocalPreferences prefs = AccountSessionManager.get(accountID).getLocalPreferences();
                        if (prefs.timelines != null) {
                            prefs.timelines.removeIf(tl -> 
                                tl.getType() == TimelineDefinition.TimelineType.FEED_CHEF 
                                && recipeId.equals(tl.getRecipeId())
                            );
                            prefs.save();
                        }
                    })
                    .setNegativeButton(R.string.cancel, null)
                    .show();
            });
            
            holder.addToTimelinesBtn.setOnClickListener(v -> {
                String recipeName = recipe.meta != null && recipe.meta.name != null 
                    ? recipe.meta.name 
                    : "Custom Feed";
                TimelineDefinition timelineDef = TimelineDefinition.ofFeedChef(recipe.id, recipeName);
                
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
        }

        @Override
        public int getItemCount() {
            return data.size();
        }

        class ViewHolder extends RecyclerView.ViewHolder {
            TextView name, desc;
            Button deleteBtn, addToTimelinesBtn, editBtn, openBtn;
            
            ViewHolder(View itemView) {
                super(itemView);
                name = itemView.findViewById(R.id.recipe_name);
                desc = itemView.findViewById(R.id.recipe_desc);
                deleteBtn = itemView.findViewById(R.id.btn_delete);
                addToTimelinesBtn = itemView.findViewById(R.id.btn_add_to_timelines);
                editBtn = itemView.findViewById(R.id.btn_edit);
                openBtn = itemView.findViewById(R.id.btn_open);
            }
        }
    }
}

