package org.joinmastodon.android;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.util.Base64;
import android.util.Log;
import android.widget.Toast;

import com.google.gson.Gson;

import org.joinmastodon.android.api.MastodonAPIController;
import org.joinmastodon.android.api.session.AccountSession;
import org.joinmastodon.android.api.session.AccountSessionManager;
import org.joinmastodon.android.api.session.FeedRecipeStorage;
import org.joinmastodon.android.model.FeedRecipe;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;

public class FeedChefImportActivity extends Activity {
    private static final String TAG = "FeedChefImportActivity";

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        
        Intent intent = getIntent();
        Uri data = intent.getData();
        
        if (data != null && "feedchef".equals(data.getHost())) {
            String recipeEncoded = data.getQueryParameter("recipe");
            if (recipeEncoded != null) {
                try {
                    String json = new String(Base64.decode(recipeEncoded, Base64.URL_SAFE), StandardCharsets.UTF_8);
                    Gson gson = MastodonAPIController.gson;
                    FeedRecipe recipe = gson.fromJson(json, FeedRecipe.class);
                    
                    // Validate recipe and meta are non-null before proceeding
                    if (recipe == null) {
                        Log.e(TAG, "Invalid recipe: recipe is null");
                        Toast.makeText(this, "Invalid recipe: recipe is null", Toast.LENGTH_SHORT).show();
                        finish();
                        return;
                    }
                    
                    if (recipe.meta == null) {
                        Log.e(TAG, "Invalid recipe: missing metadata");
                        Toast.makeText(this, "Invalid recipe: missing metadata", Toast.LENGTH_SHORT).show();
                        finish();
                        return;
                    }
                    
                    // Validate and generate ID if missing
                    if (recipe.id == null || recipe.id.isEmpty()) {
                        Log.w(TAG, "Recipe missing ID, generating new one");
                        recipe.id = UUID.randomUUID().toString();
                    }
                    
                    // Use safe values for name and author (with fallback to prevent NPE)
                    String recipeName = recipe.meta.name != null ? recipe.meta.name : "Unnamed Recipe";
                    String recipeAuthor = recipe.meta.author != null ? recipe.meta.author : "Unknown";
                    
                    new AlertDialog.Builder(this)
                        .setTitle("Import Recipe?")
                        .setMessage("Import '" + recipeName + "' by " + recipeAuthor + "?")
                        .setPositiveButton("Import", (dialog, which) -> {
                            importRecipe(recipe);
                        })
                        .setNegativeButton("Cancel", (dialog, which) -> finish())
                        .setOnDismissListener(dialog -> finish())
                        .show();
                        
                } catch (Exception e) {
                    Log.e(TAG, "Error parsing recipe", e);
                    Toast.makeText(this, "Invalid recipe link", Toast.LENGTH_SHORT).show();
                    finish();
                }
            } else {
                finish();
            }
        } else {
            finish();
        }
    }
    
    private void importRecipe(FeedRecipe recipe) {
        AccountSessionManager manager = AccountSessionManager.getInstance();
        
        // Try to get the active/current account first
        AccountSession activeSession = manager.getLastActiveAccount();
        String accountID = null;
        
        if (activeSession != null) {
            accountID = activeSession.getID();
        } else {
            // Fallback: check if there are any logged in accounts
            List<AccountSession> accounts = manager.getLoggedInAccounts();
            if (accounts == null || accounts.isEmpty()) {
                Log.e(TAG, "No account available for import");
                Toast.makeText(this, "No account available. Please log in first.", Toast.LENGTH_LONG).show();
                finish();
                return;
            }
            accountID = accounts.get(0).getID();
        }
        
        // Validate accountID before using it
        if (accountID == null || accountID.isEmpty()) {
            Log.e(TAG, "Unable to determine account for import");
            Toast.makeText(this, "Unable to determine account for import.", Toast.LENGTH_LONG).show();
            finish();
            return;
        }
        
        // Validate recipe has valid ID (should have been set in onCreate, but double-check)
        if (recipe.id == null || recipe.id.isEmpty()) {
            Log.w(TAG, "Recipe still missing ID, generating new one");
            recipe.id = UUID.randomUUID().toString();
        }
        
        // Save recipe to the validated account
        try {
            FeedRecipeStorage storage = new FeedRecipeStorage(this, accountID);
            
            // Check if recipe with this ID already exists
            if (storage.getRecipeById(recipe.id).isPresent()) {
                Log.d(TAG, "Recipe with ID " + recipe.id + " already exists, will update");
                // Storage will update existing recipe automatically
            }
            
            storage.saveRecipe(recipe);
            Log.d(TAG, "Successfully imported recipe: " + recipe.id);
            Toast.makeText(this, "Recipe Imported!", Toast.LENGTH_SHORT).show();
            finish(); // Only close after successful import
        } catch (IllegalArgumentException e) {
            Log.e(TAG, "Invalid recipe data: " + e.getMessage(), e);
            Toast.makeText(this, "Error: " + e.getMessage(), Toast.LENGTH_LONG).show();
            // Don't call finish() here - allows user to try again or cancel manually
        } catch (Exception e) {
            Log.e(TAG, "Error importing recipe", e);
            Toast.makeText(this, "Error importing recipe: " + e.getMessage(), Toast.LENGTH_LONG).show();
            // Don't call finish() here - allows user to try again or cancel manually
        }
    }
}

