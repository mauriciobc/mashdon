package org.joinmastodon.android.ui.feedchef;



import org.joinmastodon.android.api.requests.lists.GetLists;
import org.joinmastodon.android.api.session.FeedRecipeStorage;
import org.joinmastodon.android.model.FeedRecipe;
import org.joinmastodon.android.model.FollowList;

import java.util.List;
import java.util.UUID;
import java.util.Optional;

import me.grishka.appkit.api.Callback;
import me.grishka.appkit.api.ErrorResponse;

public class FeedChefViewModel {

    private final SimpleLiveData<FeedRecipe> recipe = new SimpleLiveData<>();
    private final SimpleLiveData<List<FollowList>> lists = new SimpleLiveData<>();
    private final SimpleLiveData<Boolean> loading = new SimpleLiveData<>(false);
    private final SimpleLiveData<String> error = new SimpleLiveData<>();

    public SimpleLiveData<FeedRecipe> getRecipe() { return recipe; }
    public SimpleLiveData<List<FollowList>> getLists() { return lists; }
    public SimpleLiveData<Boolean> isLoading() { return loading; }
    public SimpleLiveData<String> getError() { return error; }

    /** Loads an existing recipe by ID from storage, or creates a new blank one. */
    public void loadOrCreateRecipe(FeedRecipeStorage storage, String recipeId) {
        if (recipeId != null) {
            Optional<FeedRecipe> optionalRecipe = storage.getRecipeById(recipeId);
            optionalRecipe.ifPresent(r -> {
                if (r.id == null || r.id.isEmpty()) r.id = recipeId;
                recipe.setValue(r);
            });
            if (optionalRecipe.isPresent()) {
                return;
            }
        }
        if (recipe.getValue() == null) {
            FeedRecipe r = new FeedRecipe();
            r.id = UUID.randomUUID().toString();
            r.meta = new FeedRecipe.RecipeMeta();
            r.meta.name = "New Recipe";
            r.pantry = new FeedRecipe.PantryConfig();
            r.pantry.scope = "home";
            r.diet = new FeedRecipe.DietConfig();
            r.diet.hardFilters = new FeedRecipe.DietConfig.HardFilters();
            r.kitchen = new FeedRecipe.KitchenConfig();

            FeedRecipe.KitchenConfig.Modifier diversityMod = new FeedRecipe.KitchenConfig.Modifier();
            diversityMod.type = "diversity";
            diversityMod.maxPerCluster = 3;
            diversityMod.diversityDimensions = java.util.Arrays.asList("author");
            r.kitchen.modifiers.add(diversityMod);
            recipe.setValue(r);
        }
    }

    /** Fetches follow lists for the given account. Posts result to `lists` LiveData. */
    public void loadLists(String accountID) {
        loading.setValue(true);
        new GetLists().setCallback(new Callback<List<FollowList>>() {
            @Override
            public void onSuccess(List<FollowList> result) {
                lists.postValue(result);
                loading.postValue(false);
            }
            @Override
            public void onError(ErrorResponse err) {
                error.postValue(err.toString());
                loading.postValue(false);
            }
        }).exec(accountID);
    }

    /** Persists the current recipe to storage. */
    public void saveRecipe(FeedRecipeStorage storage) {
        FeedRecipe r = recipe.getValue();
        if (r != null) storage.saveRecipe(r);
    }
}
