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
import android.util.Log;

import org.joinmastodon.android.R;
import org.joinmastodon.android.algorithm.FeedEngine;
import org.joinmastodon.android.algorithm.FeedEngineImpl;
import org.joinmastodon.android.ui.utils.UiUtils;
import org.joinmastodon.android.ui.views.M3Switch;
import org.joinmastodon.android.api.session.AccountSession;
import org.joinmastodon.android.api.session.AccountSessionManager;
import org.joinmastodon.android.api.session.FeedRecipeStorage;
import org.joinmastodon.android.model.FeedRecipe;
import org.joinmastodon.android.model.Status;
import org.joinmastodon.android.ui.sheets.FeedChefPreviewSheet;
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
    
    private LinearLayout networkReachRow;
    private M3Switch networkReachSwitch;
    private LinearLayout networkReachControls;
    private SeekBar networkReachSlider;
    private TextView networkReachValue;
    private LinearLayout networkReachIncludeUnknownRow;
    private M3Switch networkReachIncludeUnknownSwitch;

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
            List<AccountSession> accounts = AccountSessionManager.getInstance().getLoggedInAccounts();
            if (accounts != null && !accounts.isEmpty()) {
                accountID = accounts.get(0).getID();
            } else {
                accountID = "";
            }
        }
        
        engine = new FeedEngineImpl(accountID);
        engine.initPreload();
        
        // Initialize new recipe (loading existing recipe will be done in onCreateView after storage is initialized)
        // Don't create recipe here - wait until onCreateView when storage is available
        // This prevents creating recipes with IDs that might conflict
    }
    
    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);
    }

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container, @Nullable Bundle savedInstanceState) {
        View view = inflater.inflate(R.layout.fragment_feed_chef_builder, container, false);
        bindViews(view);
        setupListeners(view);
        
        // Initialize storage once (moved from onViewCreated to ensure it's available before setupInitialState)
        storage = new FeedRecipeStorage(getActivity(), accountID);
        
        // Load existing recipe if ID was passed, or create new one
        String recipeId = getArguments() != null ? getArguments().getString("recipe_id") : null;
        if (recipeId != null && !recipeId.isEmpty()) {
            // Editing existing recipe
            storage.getRecipeById(recipeId).ifPresent(r -> {
                currentRecipe = r;
                // Ensure ID is preserved (should always be present, but be safe)
                if (currentRecipe.id == null || currentRecipe.id.isEmpty()) {
                    currentRecipe.id = recipeId;
                }
            });
        }
        
        // If no recipe loaded (new recipe or recipe not found), create new one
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
        
        // Final validation: ensure ID is always present
        if (currentRecipe.id == null || currentRecipe.id.isEmpty()) {
            currentRecipe.id = UUID.randomUUID().toString();
        }
        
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
        
        networkReachRow = view.findViewById(R.id.pantry_network_reach_row);
        networkReachSwitch = view.findViewById(R.id.pantry_network_reach_switch);
        networkReachControls = view.findViewById(R.id.pantry_network_reach_controls);
        networkReachSlider = view.findViewById(R.id.pantry_network_reach_slider);
        networkReachValue = view.findViewById(R.id.pantry_network_reach_value);
        networkReachIncludeUnknownRow = view.findViewById(R.id.pantry_network_reach_include_unknown_row);
        networkReachIncludeUnknownSwitch = view.findViewById(R.id.pantry_network_reach_include_unknown_switch);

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
        if (getActivity() == null) return;
        
        // Setup Spinner
        String[] scopes = new String[]{"home", "local", "federated", "list"};
        ArrayAdapter<String> adapter = new ArrayAdapter<>(getActivity(), R.layout.item_spinner, scopes);
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        scopeSpinner.setAdapter(adapter);
        
        // Set initial selection
        int position = 0;
        String scope = "home"; // valor padrão seguro
        if (currentRecipe.pantry != null && currentRecipe.pantry.scope != null) {
            scope = currentRecipe.pantry.scope;
        }
        for (int i = 0; i < scopes.length; i++) {
            if (scopes[i].equals(scope)) {
                position = i;
                break;
            }
        }
        scopeSpinner.setSelection(position);
        
        // Restore UI from recipe defaults
        updateUIFromRecipe();
    }

    private void setupListeners(View view) {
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

        scopeSpinner.setOnItemSelectedListener(new android.widget.AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(android.widget.AdapterView<?> parent, View view, int position, long id) {
                String selected = (String) parent.getItemAtPosition(position);
                if (currentRecipe.pantry == null) {
                    currentRecipe.pantry = new FeedRecipe.PantryConfig();
                }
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
        
        // Network Reach
        networkReachRow.setOnClickListener(l -> networkReachSwitch.setChecked(!networkReachSwitch.isChecked()));
        networkReachSwitch.setOnCheckedChangeListener((buttonView, isChecked) -> {
            if (currentRecipe.pantry == null) currentRecipe.pantry = new FeedRecipe.PantryConfig();
            if (currentRecipe.pantry.networkReach == null) currentRecipe.pantry.networkReach = new FeedRecipe.NetworkReachConfig();
            currentRecipe.pantry.networkReach.enabled = isChecked;
            networkReachControls.setVisibility(isChecked ? View.VISIBLE : View.GONE);
        });
        
        networkReachSlider.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                updateNetworkReachValue(progress);
                if (currentRecipe.pantry == null) currentRecipe.pantry = new FeedRecipe.PantryConfig();
                if (currentRecipe.pantry.networkReach == null) currentRecipe.pantry.networkReach = new FeedRecipe.NetworkReachConfig();
                
                // 0=1, 1=2, 2=3, 3=4, 4=5, 5=Unlimited
                if (progress == 5) {
                    currentRecipe.pantry.networkReach.maxDegrees = null;
                } else {
                    currentRecipe.pantry.networkReach.maxDegrees = progress + 1;
                }
            }
            @Override public void onStartTrackingTouch(SeekBar seekBar) {}
            @Override public void onStopTrackingTouch(SeekBar seekBar) {}
        });
        
        // Include Unknown connections option
        networkReachIncludeUnknownRow.setOnClickListener(l -> 
            networkReachIncludeUnknownSwitch.setChecked(!networkReachIncludeUnknownSwitch.isChecked()));
        networkReachIncludeUnknownSwitch.setOnCheckedChangeListener((buttonView, isChecked) -> {
            if (currentRecipe.pantry == null) currentRecipe.pantry = new FeedRecipe.PantryConfig();
            if (currentRecipe.pantry.networkReach == null) currentRecipe.pantry.networkReach = new FeedRecipe.NetworkReachConfig();
            currentRecipe.pantry.networkReach.includeUnknown = isChecked;
        });

        // Diet - Make LinearLayout rows clickable to toggle switches
        View altTextRow = view.findViewById(R.id.diet_alt_text_row);
        altTextRow.setOnClickListener(l -> altTextSwitch.setChecked(!altTextSwitch.isChecked()));
        altTextSwitch.setOnCheckedChangeListener((buttonView, isChecked) -> {
            if (currentRecipe.diet == null) {
                currentRecipe.diet = new FeedRecipe.DietConfig();
            }
            if (currentRecipe.diet.hardFilters == null) {
                currentRecipe.diet.hardFilters = new FeedRecipe.DietConfig.HardFilters();
            }
            currentRecipe.diet.hardFilters.mustHaveAltText = isChecked;
        });
        
        View sensitiveRow = view.findViewById(R.id.diet_sensitive_row);
        sensitiveRow.setOnClickListener(l -> sensitiveSwitch.setChecked(!sensitiveSwitch.isChecked()));
        sensitiveSwitch.setOnCheckedChangeListener((buttonView, isChecked) -> {
            if (currentRecipe.diet == null) {
                currentRecipe.diet = new FeedRecipe.DietConfig();
            }
            if (currentRecipe.diet.hardFilters == null) {
                currentRecipe.diet.hardFilters = new FeedRecipe.DietConfig.HardFilters();
            }
            currentRecipe.diet.hardFilters.noSensitiveMedia = isChecked;
        });
        lengthSlider.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                 if (currentRecipe.diet == null) {
                     currentRecipe.diet = new FeedRecipe.DietConfig();
                 }
                 if (currentRecipe.diet.hardFilters == null) {
                     currentRecipe.diet.hardFilters = new FeedRecipe.DietConfig.HardFilters();
                 }
                 currentRecipe.diet.hardFilters.minContentLength = progress;
            }
            @Override public void onStartTrackingTouch(SeekBar seekBar) {}
            @Override public void onStopTrackingTouch(SeekBar seekBar) {}
        });
        
        sortGroup.setOnCheckedChangeListener((group, checkedId) -> {
            if (currentRecipe.kitchen == null) {
                currentRecipe.kitchen = new FeedRecipe.KitchenConfig();
            }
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
        
        View freshnessRow = view.findViewById(R.id.kitchen_freshness_row);
        freshnessRow.setOnClickListener(l -> freshnessCheck.setChecked(!freshnessCheck.isChecked()));
        freshnessCheck.setOnCheckedChangeListener((buttonView, isChecked) -> {
            updateFreshnessModifier(isChecked);
        });
        
        saveButton.setOnClickListener(v -> {
            // Validate recipe before saving
            if (currentRecipe == null) {
                Toast.makeText(getActivity(), "Error: Recipe is null", Toast.LENGTH_SHORT).show();
                return;
            }
            
            // Ensure ID is always present (should already be set, but be safe)
            if (currentRecipe.id == null || currentRecipe.id.isEmpty()) {
                currentRecipe.id = UUID.randomUUID().toString();
            }
            
            // Validate meta exists
            if (currentRecipe.meta == null) {
                currentRecipe.meta = new FeedRecipe.RecipeMeta();
            }
            
            // Ensure name is not empty
            if (currentRecipe.meta.name == null || currentRecipe.meta.name.trim().isEmpty()) {
                currentRecipe.meta.name = "Unnamed Recipe";
            }
            
            try {
                storage.saveRecipe(currentRecipe);
                Toast.makeText(getActivity(), "Recipe Saved!", Toast.LENGTH_SHORT).show();
                if (getActivity() != null) {
                    getActivity().onBackPressed();
                }
            } catch (Exception e) {
                android.util.Log.e("FeedChefBuilder", "Error saving recipe", e);
                Toast.makeText(getActivity(), "Error saving recipe: " + e.getMessage(), Toast.LENGTH_LONG).show();
            }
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
            if (getActivity() == null) return;
            
            // Ensure recipe is properly initialized before preview
            if (currentRecipe == null) {
                Toast.makeText(getActivity(), "Error: Recipe is null", Toast.LENGTH_SHORT).show();
                return;
            }
            
            // Ensure ID is present
            if (currentRecipe.id == null || currentRecipe.id.isEmpty()) {
                currentRecipe.id = UUID.randomUUID().toString();
            }
            
            // Ensure meta exists
            if (currentRecipe.meta == null) {
                currentRecipe.meta = new FeedRecipe.RecipeMeta();
            }
            
            // Ensure name is not empty
            if (currentRecipe.meta.name == null || currentRecipe.meta.name.trim().isEmpty()) {
                currentRecipe.meta.name = "Unnamed Recipe";
            }
            
            try {
                FeedChefPreviewSheet previewSheet = new FeedChefPreviewSheet(getActivity(), currentRecipe, accountID);
                previewSheet.show();
            } catch (Exception e) {
                android.util.Log.e("FeedChefBuilder", "Error showing preview", e);
                Toast.makeText(getActivity(), "Error showing preview: " + e.getMessage(), Toast.LENGTH_LONG).show();
            }
        });
    }

    private void addHashtagFromInput() {
        Editable text = hashtagInput.getText();
        if (text != null && !TextUtils.isEmpty(text.toString())) {
            String input = text.toString().trim();
            // Remove # if present at the start
            String tag = input.startsWith("#") ? input.substring(1).trim() : input.trim();
            
            if (currentRecipe.pantry == null) {
                currentRecipe.pantry = new FeedRecipe.PantryConfig();
            }
            if (currentRecipe.pantry.hashtagsInclude == null) {
                currentRecipe.pantry.hashtagsInclude = new ArrayList<>();
            }
            if (!tag.isEmpty() && !currentRecipe.pantry.hashtagsInclude.contains(tag)) {
                currentRecipe.pantry.hashtagsInclude.add(tag);
                addChip(tag);
            }
            hashtagInput.setText("");
        }
    }
    
    private void addChip(String tag) {
        if (getActivity() == null) return;
        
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
        closeButton.setContentDescription(getString(R.string.remove_hashtag, tag));
        closeButton.setColorFilter(UiUtils.getThemeColor(getActivity(), R.attr.colorM3OnSurfaceVariant));
        closeButton.setOnClickListener(v -> {
            hashtagsGroup.removeView(chipContainer);
            if (currentRecipe.pantry != null && currentRecipe.pantry.hashtagsInclude != null) {
                currentRecipe.pantry.hashtagsInclude.remove(tag);
            }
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
        if (currentRecipe == null) return;
        
        // Name
        if (currentRecipe.meta != null && currentRecipe.meta.name != null) {
            nameInput.setText(currentRecipe.meta.name);
        }

        // Scope Spinner - verificar pantry
        String[] scopes = new String[]{"home", "local", "federated", "list"};
        int scopePosition = 0;
        String scope = "home"; // valor padrão seguro
        if (currentRecipe.pantry != null && currentRecipe.pantry.scope != null) {
            scope = currentRecipe.pantry.scope;
        }
        for (int i = 0; i < scopes.length; i++) {
            if (scopes[i].equals(scope)) {
                scopePosition = i;
                break;
            }
        }
        scopeSpinner.setSelection(scopePosition);
        listInputLayout.setVisibility("list".equals(scope) ? View.VISIBLE : View.GONE);
        
        // Chips - verificar pantry e hashtagsInclude
        hashtagsGroup.removeAllViews();
        if (currentRecipe.pantry != null && currentRecipe.pantry.hashtagsInclude != null) {
            for (String tag : currentRecipe.pantry.hashtagsInclude) {
                addChip(tag);
            }
        }
        
        // Network Reach
        if (currentRecipe.pantry != null && currentRecipe.pantry.networkReach != null) {
            boolean enabled = currentRecipe.pantry.networkReach.enabled;
            networkReachSwitch.setChecked(enabled);
            networkReachControls.setVisibility(enabled ? View.VISIBLE : View.GONE);
            
            Integer max = currentRecipe.pantry.networkReach.maxDegrees;
            int progress = 5; // Default to unlimited
            if (max != null) {
                if (max >= 1 && max <= 5) {
                    progress = max - 1;
                }
            }
            networkReachSlider.setProgress(progress);
            updateNetworkReachValue(progress);
            
            // Include Unknown option
            networkReachIncludeUnknownSwitch.setChecked(currentRecipe.pantry.networkReach.includeUnknown);
        } else {
            networkReachSwitch.setChecked(false);
            networkReachControls.setVisibility(View.GONE);
            networkReachSlider.setProgress(5); // Default Unlimited if enabled
            updateNetworkReachValue(5);
            networkReachIncludeUnknownSwitch.setChecked(false);
        }

        // Switches - verificar diet e hardFilters
        boolean mustHaveAltText = false; // valor padrão seguro
        boolean noSensitiveMedia = false; // valor padrão seguro
        int minContentLength = 0; // valor padrão seguro
        
        if (currentRecipe.diet != null && currentRecipe.diet.hardFilters != null) {
            mustHaveAltText = currentRecipe.diet.hardFilters.mustHaveAltText;
            noSensitiveMedia = currentRecipe.diet.hardFilters.noSensitiveMedia;
            minContentLength = currentRecipe.diet.hardFilters.minContentLength;
        }
        
        altTextSwitch.setChecked(mustHaveAltText);
        sensitiveSwitch.setChecked(noSensitiveMedia);
        lengthSlider.setProgress(minContentLength);
        
        // Kitchen - verificar kitchen
        if (currentRecipe.kitchen != null && currentRecipe.kitchen.baseSort != null) {
            sortGroup.check("chronological".equals(currentRecipe.kitchen.baseSort) ? R.id.sort_chrono : R.id.sort_algo);
        } else {
            sortGroup.check(R.id.sort_algo); // valor padrão seguro
        }
        freshnessCheck.setChecked(hasModifier("freshness"));
        
        // Heat - verificar kitchen antes de acessar modifiers
        int heatVal = 0; // Cool - valor padrão seguro
        if (currentRecipe.kitchen != null && currentRecipe.kitchen.modifiers != null) {
            for (FeedRecipe.KitchenConfig.Modifier m : currentRecipe.kitchen.modifiers) {
                if ("heat".equals(m.type) && m.percentileThreshold != null) {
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
        if (currentRecipe.kitchen == null || currentRecipe.kitchen.modifiers == null) return false;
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
        
        // Garantir que kitchen existe
        if (currentRecipe.kitchen == null) {
            currentRecipe.kitchen = new FeedRecipe.KitchenConfig();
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
        // Garantir que kitchen existe
        if (currentRecipe.kitchen == null) {
            currentRecipe.kitchen = new FeedRecipe.KitchenConfig();
        }
        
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

    private void updateNetworkReachValue(int progress) {
        // 0=1st, 1=2nd, 2=3rd, 3=4th, 4=5th, 5=Unlimited
        String text;
        if (progress == 5) {
            text = getString(R.string.sk_network_reach_unlimited);
        } else {
            int degrees = progress + 1;
            if (degrees == 1) text = getString(R.string.sk_network_reach_1_degree);
            else if (degrees == 2) text = getString(R.string.sk_network_reach_2_degree);
            else if (degrees == 3) text = getString(R.string.sk_network_reach_3_degree);
            else text = getString(R.string.sk_network_reach_degrees_fmt, degrees);
        }
        networkReachValue.setText(text);
    }
}