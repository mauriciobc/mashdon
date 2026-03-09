package org.joinmastodon.android.ui.feedchef;

import org.joinmastodon.android.api.session.FeedRecipeStorage;
import org.joinmastodon.android.model.FeedRecipe;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.mockito.Mock;
import org.mockito.MockitoAnnotations;
import org.mockito.junit.MockitoJUnitRunner;

import java.util.Optional;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@RunWith(MockitoJUnitRunner.class)
public class FeedChefViewModelTest {

    @Mock
    private FeedRecipeStorage mockStorage;

    @Mock
    private SimpleLiveData.Observer<FeedRecipe> recipeObserver;

    private FeedChefViewModel viewModel;

    @Before
    public void setup() {
        MockitoAnnotations.openMocks(this);
        viewModel = new FeedChefViewModelFactory().create();
        viewModel.getRecipe().observe(recipeObserver);
    }

    @Test
    public void testLoadOrCreateRecipe_WithValidId_LoadsExisting() {
        String testId = "existing_recipe_id";
        FeedRecipe existingRecipe = new FeedRecipe();
        existingRecipe.id = testId;
        existingRecipe.meta = new FeedRecipe.RecipeMeta();
        existingRecipe.meta.name = "Existing Recipe";

        when(mockStorage.getRecipeById(testId)).thenReturn(Optional.of(existingRecipe));

        viewModel.loadOrCreateRecipe(mockStorage, testId);

        verify(mockStorage).getRecipeById(testId);
        assertNotNull(viewModel.getRecipe().getValue());
        assertEquals("Existing Recipe", viewModel.getRecipe().getValue().meta.name);
        assertEquals(testId, viewModel.getRecipe().getValue().id);
    }

    @Test
    public void testLoadOrCreateRecipe_WithNullId_CreatesNew() {
        viewModel.loadOrCreateRecipe(mockStorage, null);

        assertNotNull(viewModel.getRecipe().getValue());
        assertNotNull(viewModel.getRecipe().getValue().id);
        assertEquals("New Recipe", viewModel.getRecipe().getValue().meta.name);
        assertEquals("home", viewModel.getRecipe().getValue().pantry.scope);
    }

    @Test
    public void testSaveRecipe_CallsStorageSave() {
        viewModel.loadOrCreateRecipe(mockStorage, null);
        FeedRecipe createdRecipe = viewModel.getRecipe().getValue();
        assertNotNull(createdRecipe);

        viewModel.saveRecipe(mockStorage);

        verify(mockStorage).saveRecipe(createdRecipe);
    }
}
