package org.joinmastodon.android.fragments;

import android.app.Fragment;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.ImageButton;
import android.widget.Spinner;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.RadioGroup;
import android.widget.RadioButton;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

import org.joinmastodon.android.R;
import org.joinmastodon.android.algorithm.FeedEngine;
import org.joinmastodon.android.algorithm.FeedEngineImpl;
import org.joinmastodon.android.ui.utils.UiUtils;
import org.joinmastodon.android.ui.views.M3Switch;
import org.joinmastodon.android.api.session.AccountSessionManager;
import org.joinmastodon.android.api.session.FeedRecipeStorage;
import org.joinmastodon.android.model.FeedRecipe;
import org.joinmastodon.android.model.Status;
import org.joinmastodon.android.ui.utils.UiUtils;
import org.joinmastodon.android.ui.views.FloatingHintEditTextLayout;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

public class FeedChefBuilderFragment extends Fragment {

    private String accountID;
    private FeedRecipe currentRecipe;
    private FeedEngine engine;
    private FeedRecipeStorage storage;
    
    private Spinner scopeSpinner;
    private FloatingHintEditTextLayout scopeSpinnerLayout;
    private FloatingHintEditTextLayout listInputLayout;
    private EditText listInput;
    private FloatingHintEditTextLayout hashtagInputLayout;
    private EditText hashtagInput;
    private ViewGroup hashtagsGroup;
    
    private FloatingHintEditTextLayout nameInputLayout;
    private EditText nameInput;

    private M3Switch altTextSwitch;
    private M3Switch sensitiveSwitch;
    private SeekBar lengthSlider;
    
    private RadioGroup sortGroup;
    private SeekBar heatSlider;
    private TextView heatLabel;
    private M3Switch freshnessCheck;
    
    private Button saveButton;
    private Button shareButton;
    private Button previewButton;

    @Override
    public void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        if (getArguments() != null) {
            accountID = getArguments().getString("account");
        }
        if (accountID == null) {
            // Fallback
             try {
                 accountID = AccountSessionManager.getInstance().getLoggedInAccounts().get(0).getID();
             } catch (Exception e) {
                 accountID = "";
             }
        }
        
        engine = new FeedEngineImpl(accountID);
        
        // Initialize new recipe or load existing (if ID passed)
        String recipeId = getArguments() != null ? getArguments().getString("recipe_id") : null;
        if (recipeId != null && !recipeId.isEmpty() && getActivity() != null) {
            // Load existing recipe
            FeedRecipeStorage tempStorage = new FeedRecipeStorage(getActivity(), accountID);
            tempStorage.getRecipeById(recipeId).ifPresent(r -> {
                currentRecipe = r;
                // Ensure ID is preserved
                if (currentRecipe.id == null || currentRecipe.id.isEmpty()) {
                    currentRecipe.id = recipeId;
                }
            });
        }
        if (currentRecipe == null) {
            currentRecipe = new FeedRecipe();
            currentRecipe.id = UUID.randomUUID().toString();
            currentRecipe.meta = new FeedRecipe.RecipeMeta();
            currentRecipe.meta.name = "New Recipe";
            currentRecipe.pantry = new FeedRecipe.PantryConfig();
            currentRecipe.pantry.scope = "home";
            currentRecipe.diet = new FeedRecipe.DietConfig();
            currentRecipe.diet.hardFilters = new FeedRecipe.DietConfig.HardFilters();
            currentRecipe.kitchen = new FeedRecipe.KitchenConfig();
        }
    }
    
    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);
        storage = new FeedRecipeStorage(getActivity(), accountID);
    }

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container, @Nullable Bundle savedInstanceState) {
        View view = inflater.inflate(R.layout.fragment_feed_chef_builder, container, false);
        bindViews(view);
        setupListeners();
        setupInitialState();
        return view;
    }
    
    private void bindViews(View view) {
        nameInputLayout = view.findViewById(R.id.recipe_name_input_layout);
        nameInput = view.findViewById(R.id.recipe_name_input);

        scopeSpinnerLayout = view.findViewById(R.id.pantry_scope_spinner_layout);
        scopeSpinner = view.findViewById(R.id.pantry_scope_spinner);
        listInputLayout = view.findViewById(R.id.pantry_list_input_layout);
        listInput = view.findViewById(R.id.pantry_list_input);
        hashtagInputLayout = view.findViewById(R.id.pantry_hashtag_input_layout);
        hashtagInput = view.findViewById(R.id.pantry_hashtag_input);
        hashtagsGroup = view.findViewById(R.id.pantry_hashtags_group);
        
        altTextSwitch = view.findViewById(R.id.diet_alt_text_switch);
        sensitiveSwitch = view.findViewById(R.id.diet_sensitive_switch);
        lengthSlider = view.findViewById(R.id.diet_length_slider);
        
        sortGroup = view.findViewById(R.id.kitchen_sort_group);
        heatSlider = view.findViewById(R.id.kitchen_heat_slider);
        heatLabel = view.findViewById(R.id.kitchen_heat_label);
        freshnessCheck = view.findViewById(R.id.kitchen_freshness_check);
        
        saveButton = view.findViewById(R.id.btn_save_recipe);
        shareButton = view.findViewById(R.id.btn_share_recipe);
        previewButton = view.findViewById(R.id.btn_preview_recipe);
    }
    
    private void setupInitialState() {
        // Setup Spinner
        String[] scopes = new String[]{"home", "local", "federated", "list"};
        ArrayAdapter<String> adapter = new ArrayAdapter<>(getActivity(), R.layout.item_spinner, scopes);
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        scopeSpinner.setAdapter(adapter);
        
        // Set initial selection
        int position = 0;
        for (int i = 0; i < scopes.length; i++) {
            if (scopes[i].equals(currentRecipe.pantry.scope)) {
                position = i;
                break;
            }
        }
        scopeSpinner.setSelection(position);
        
        // Restore UI from recipe defaults
        updateUIFromRecipe();
    }
    
    private void setupListeners() {
        // Name
        nameInput.addTextChangedListener(new android.text.TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
                if (currentRecipe.meta == null) {
                    currentRecipe.meta = new FeedRecipe.RecipeMeta();
                }
                currentRecipe.meta.name = s.toString();
            }
            @Override
            public void afterTextChanged(Editable s) {}
        });

        // Scope
        scopeSpinner.setOnItemSelectedListener(new android.widget.AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(android.widget.AdapterView<?> parent, View view, int position, long id) {
                String selected = (String) parent.getItemAtPosition(position);
                currentRecipe.pantry.scope = selected;
                listInputLayout.setVisibility("list".equals(selected) ? View.VISIBLE : View.GONE);
            }
            
            @Override
            public void onNothingSelected(android.widget.AdapterView<?> parent) {
                // Do nothing
            }
        });
        
        // Hashtags
        hashtagInput.setOnEditorActionListener((v, actionId, event) -> {
            if (actionId == EditorInfo.IME_ACTION_DONE || (event != null && event.getKeyCode() == android.view.KeyEvent.KEYCODE_ENTER && event.getAction() == android.view.KeyEvent.ACTION_DOWN)) {
                addHashtagFromInput();
                return true;
            }
            return false;
        });
        
        // Also handle Enter key press
        hashtagInput.setOnKeyListener((v, keyCode, event) -> {
            if (keyCode == android.view.KeyEvent.KEYCODE_ENTER && event.getAction() == android.view.KeyEvent.ACTION_DOWN) {
                addHashtagFromInput();
                return true;
            }
            return false;
        });
        
        // Diet
        altTextSwitch.setOnCheckedChangeListener((buttonView, isChecked) -> {
            currentRecipe.diet.hardFilters.mustHaveAltText = isChecked;
        });
        sensitiveSwitch.setOnCheckedChangeListener((buttonView, isChecked) -> {
            currentRecipe.diet.hardFilters.noSensitiveMedia = isChecked;
        });
        lengthSlider.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                 currentRecipe.diet.hardFilters.minContentLength = progress;
            }
            @Override public void onStartTrackingTouch(SeekBar seekBar) {}
            @Override public void onStopTrackingTouch(SeekBar seekBar) {}
        });
        
        // Kitchen
        sortGroup.setOnCheckedChangeListener((group, checkedId) -> {
            currentRecipe.kitchen.baseSort = (checkedId == R.id.sort_chrono) ? "chronological" : "score";
        });
        
        heatSlider.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                updateHeatLabel(progress);
                updateHeatModifier(progress);
            }
            @Override public void onStartTrackingTouch(SeekBar seekBar) {}
            @Override public void onStopTrackingTouch(SeekBar seekBar) {}
        });
        
        freshnessCheck.setOnCheckedChangeListener((buttonView, isChecked) -> {
            updateFreshnessModifier(isChecked);
        });
        
        saveButton.setOnClickListener(v -> {
            // Ensure ID is preserved when saving
            if (currentRecipe.id == null || currentRecipe.id.isEmpty()) {
                // This shouldn't happen if recipe was loaded correctly, but add safety check
                String recipeId = getArguments() != null ? getArguments().getString("recipe_id") : null;
                if (recipeId != null && !recipeId.isEmpty()) {
                    currentRecipe.id = recipeId;
                } else {
                    // Only generate new ID if this is truly a new recipe
                    currentRecipe.id = UUID.randomUUID().toString();
                }
            }
            storage.saveRecipe(currentRecipe);
            Toast.makeText(getActivity(), "Recipe Saved!", Toast.LENGTH_SHORT).show();
            getActivity().onBackPressed();
        });

        shareButton.setOnClickListener(v -> {
            try {
                String json = org.joinmastodon.android.api.MastodonAPIController.gson.toJson(currentRecipe);
                String encoded = android.util.Base64.encodeToString(json.getBytes(java.nio.charset.StandardCharsets.UTF_8), android.util.Base64.NO_WRAP | android.util.Base64.URL_SAFE);
                String link = "moshidon://feedchef?recipe=" + encoded;

                android.content.Intent shareIntent = new android.content.Intent(android.content.Intent.ACTION_SEND);
                shareIntent.setType("text/plain");
                shareIntent.putExtra(android.content.Intent.EXTRA_TEXT, "Check out my Feed Chef recipe: " + link);
                startActivity(android.content.Intent.createChooser(shareIntent, "Share Recipe"));
            } catch (Exception e) {
                e.printStackTrace();
            }
        });

        previewButton.setOnClickListener(v -> {
            new org.joinmastodon.android.ui.sheets.FeedChefPreviewSheet(getActivity(), currentRecipe, accountID).show();
        });
    }
    
    private void addHashtagFromInput() {
        Editable text = hashtagInput.getText();
        if (text != null && !TextUtils.isEmpty(text.toString())) {
            String input = text.toString().trim();
            // Remove # if present at the start
            String tag = input.startsWith("#") ? input.substring(1).trim() : input.trim();
            
            if (!tag.isEmpty() && !currentRecipe.pantry.hashtagsInclude.contains(tag)) {
                currentRecipe.pantry.hashtagsInclude.add(tag);
                addChip(tag);
            }
            hashtagInput.setText("");
        }
    }
    
    private void addChip(String tag) {
        // Create a horizontal LinearLayout for the chip
        LinearLayout chipContainer = new LinearLayout(getActivity());
        chipContainer.setOrientation(LinearLayout.HORIZONTAL);
        chipContainer.setGravity(android.view.Gravity.CENTER_VERTICAL);
        chipContainer.setBackgroundResource(R.drawable.bg_role_chip);
        chipContainer.setPadding((int)(12 * getResources().getDisplayMetrics().density), 
                                 (int)(8 * getResources().getDisplayMetrics().density),
                                 (int)(8 * getResources().getDisplayMetrics().density),
                                 (int)(8 * getResources().getDisplayMetrics().density));
        
        // Create TextView for the hashtag text
        TextView chipText = new TextView(getActivity());
        chipText.setText("#" + tag);
        chipText.setTextAppearance(R.style.m3_label_medium);
        chipText.setTextColor(UiUtils.getThemeColor(getActivity(), R.attr.colorM3OnSurfaceVariant));
        chipText.setPadding(0, 0, (int)(8 * getResources().getDisplayMetrics().density), 0);
        chipContainer.addView(chipText);
        
        // Create ImageButton for close icon
        ImageButton closeButton = new ImageButton(getActivity());
        closeButton.setImageResource(R.drawable.ic_fluent_dismiss_24_regular);
        closeButton.setBackground(null);
        closeButton.setPadding((int)(4 * getResources().getDisplayMetrics().density), 0, 0, 0);
        closeButton.setContentDescription("Remove " + tag);
        closeButton.setColorFilter(UiUtils.getThemeColor(getActivity(), R.attr.colorM3OnSurfaceVariant));
        closeButton.setOnClickListener(v -> {
            hashtagsGroup.removeView(chipContainer);
            currentRecipe.pantry.hashtagsInclude.remove(tag);
        });
        chipContainer.addView(closeButton);
        
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        params.setMargins((int)(8 * getResources().getDisplayMetrics().density), 
                          (int)(4 * getResources().getDisplayMetrics().density), 
                          (int)(8 * getResources().getDisplayMetrics().density), 
                          (int)(4 * getResources().getDisplayMetrics().density));
        chipContainer.setLayoutParams(params);
        
        hashtagsGroup.addView(chipContainer);
    }
    
    private void updateUIFromRecipe() {
        // Name
        if (currentRecipe.meta != null && currentRecipe.meta.name != null) {
            nameInput.setText(currentRecipe.meta.name);
        }

        // Scope Spinner
        String[] scopes = new String[]{"home", "local", "federated", "list"};
        int scopePosition = 0;
        for (int i = 0; i < scopes.length; i++) {
            if (scopes[i].equals(currentRecipe.pantry.scope)) {
                scopePosition = i;
                break;
            }
        }
        scopeSpinner.setSelection(scopePosition);
        listInputLayout.setVisibility("list".equals(currentRecipe.pantry.scope) ? View.VISIBLE : View.GONE);
        
        // Chips
        hashtagsGroup.removeAllViews();
        for (String tag : currentRecipe.pantry.hashtagsInclude) {
            addChip(tag);
        }
        
        // Switches
        altTextSwitch.setChecked(currentRecipe.diet.hardFilters.mustHaveAltText);
        sensitiveSwitch.setChecked(currentRecipe.diet.hardFilters.noSensitiveMedia);
        lengthSlider.setProgress(currentRecipe.diet.hardFilters.minContentLength);
        
        // Kitchen
        sortGroup.check("chronological".equals(currentRecipe.kitchen.baseSort) ? R.id.sort_chrono : R.id.sort_algo);
        freshnessCheck.setChecked(hasModifier("freshness"));
        
        // Heat
        // Reverse lookup percentile to slider pos
        int heatVal = 0; // Cool
        // Logic to find heat value from modifiers
        if (currentRecipe.kitchen.modifiers != null) {
             for (FeedRecipe.KitchenConfig.Modifier m : currentRecipe.kitchen.modifiers) {
                 if ("heat".equals(m.type)) {
                     if (m.percentileThreshold >= 90) heatVal = 3;
                     else if (m.percentileThreshold >= 75) heatVal = 2;
                     else if (m.percentileThreshold >= 50) heatVal = 1;
                     break;
                 }
             }
        }
        heatSlider.setProgress(heatVal);
        updateHeatLabel(heatVal);
    }
    
    private boolean hasModifier(String type) {
        if (currentRecipe.kitchen.modifiers == null) return false;
        for (FeedRecipe.KitchenConfig.Modifier m : currentRecipe.kitchen.modifiers) {
            if (type.equals(m.type)) return true;
        }
        return false;
    }
    
    private void updateHeatModifier(int value) {
        // 0=Cool (0%), 1=Warm (50%), 2=Hot (75%), 3=Fire (90%)
        int percentile = 0;
        switch (value) {
            case 1: percentile = 50; break;
            case 2: percentile = 75; break;
            case 3: percentile = 90; break;
        }
        
        // Remove existing heat modifier
        if (currentRecipe.kitchen.modifiers == null) currentRecipe.kitchen.modifiers = new ArrayList<>();
        currentRecipe.kitchen.modifiers.removeIf(m -> "heat".equals(m.type));
        
        if (percentile > 0) {
            FeedRecipe.KitchenConfig.Modifier m = new FeedRecipe.KitchenConfig.Modifier();
            m.type = "heat";
            m.percentileThreshold = percentile;
            currentRecipe.kitchen.modifiers.add(m);
        }
    }
    
    private void updateFreshnessModifier(boolean checked) {
        if (currentRecipe.kitchen.modifiers == null) currentRecipe.kitchen.modifiers = new ArrayList<>();
        currentRecipe.kitchen.modifiers.removeIf(m -> "freshness".equals(m.type));
        
        if (checked) {
            FeedRecipe.KitchenConfig.Modifier m = new FeedRecipe.KitchenConfig.Modifier();
            m.type = "freshness";
            m.decayMinutes = 360;
            currentRecipe.kitchen.modifiers.add(m);
        }
    }
    
    private void updateHeatLabel(int value) {
        String text = "";
        switch (value) {
            case 0: text = "Cool (Show All)"; break;
            case 1: text = "Warm (Top 50%)"; break;
            case 2: text = "Hot (Top 25%)"; break;
            case 3: text = "Fire (Top 10%)"; break;
        }
        heatLabel.setText(text);
    }
}