package org.joinmastodon.android;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.util.Base64;
import android.widget.Toast;

import com.google.gson.Gson;

import org.joinmastodon.android.api.MastodonAPIController;
import org.joinmastodon.android.api.session.AccountSessionManager;
import org.joinmastodon.android.api.session.FeedRecipeStorage;
import org.joinmastodon.android.model.FeedRecipe;

import java.nio.charset.StandardCharsets;

public class FeedChefImportActivity extends Activity {

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        
        Intent intent = getIntent();
        Uri data = intent.getData();
        
        if (data != null && "feedchef".equals(data.getHost())) {
            String recipeEncoded = data.getQueryParameter("recipe");
            if (recipeEncoded != null) {
                try {
                    String json = new String(Base64.decode(recipeEncoded, Base64.DEFAULT), StandardCharsets.UTF_8);
                    Gson gson = MastodonAPIController.gson;
                    FeedRecipe recipe = gson.fromJson(json, FeedRecipe.class);
                    
                    new AlertDialog.Builder(this)
                        .setTitle("Import Recipe?")
                        .setMessage("Import '" + recipe.meta.name + "' by " + recipe.meta.author + "?")
                        .setPositiveButton("Import", (dialog, which) -> {
                            importRecipe(recipe);
                        })
                        .setNegativeButton("Cancel", (dialog, which) -> finish())
                        .setOnDismissListener(dialog -> finish())
                        .show();
                        
                } catch (Exception e) {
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
        // Save to current account
        try {
            String accountID = AccountSessionManager.getInstance().getLoggedInAccounts().get(0).getID();
            FeedRecipeStorage storage = new FeedRecipeStorage(this, accountID);
            storage.saveRecipe(recipe);
            Toast.makeText(this, "Recipe Imported!", Toast.LENGTH_SHORT).show();
        } catch (Exception e) {
            Toast.makeText(this, "Error importing: " + e.getMessage(), Toast.LENGTH_SHORT).show();
        }
        finish();
    }
}

