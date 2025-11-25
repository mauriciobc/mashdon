package org.joinmastodon.android.fragments;

import static com.hootsuite.nachos.terminator.ChipTerminatorHandler.BEHAVIOR_CHIPIFY_ALL;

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
import android.widget.CheckBox;
import android.util.Log;
import android.content.Intent;
import android.net.Uri;
import android.util.Base64;
import java.nio.charset.StandardCharsets;

import org.joinmastodon.android.R;
import org.joinmastodon.android.api.MastodonAPIController;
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

import com.hootsuite.nachos.NachoTextView;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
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
    
    private NachoTextView pantryHashtagsInclude;
    private NachoTextView pantryHashtagsExclude;
    private NachoTextView dietKeywordsBlocklist;
    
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
    private LinearLayout positiveOnlyRow;
    private M3Switch positiveOnlySwitch;
    private SeekBar lengthSlider;
    
    private RadioGroup sortGroup;
    private SeekBar heatSlider;
    private TextView heatLabel;
    private M3Switch freshnessCheck;
    
    // Similarity & Clustering
    private LinearLayout similarityRow;
    private M3Switch similaritySwitch;
    private LinearLayout similarityControls;
    private SeekBar similarityThresholdSlider;
    private SeekBar maxClusterSlider;
    private Spinner clusterStrategySpinner;

    // Diversity
    private LinearLayout diversityRow;
    private M3Switch diversitySwitch;
    private LinearLayout diversityControls;
    private CheckBox diversityAuthorCheck;
    private SeekBar diversityMaxSlider;
    
    // Sentiment Boost
    private LinearLayout sentimentBoostRow;
    private M3Switch sentimentBoostSwitch;
    private LinearLayout sentimentBoostControls;
    private SeekBar sentimentBoostSlider;
    private TextView sentimentBoostValue;
    
    // Trending Topics
    private LinearLayout trendingRow;
    private M3Switch trendingSwitch;
    private LinearLayout trendingControls;
    private SeekBar trendingTimeWindowSlider;
    private TextView trendingTimeWindowValue;
    private SeekBar trendingGrowthThresholdSlider;
    private TextView trendingGrowthThresholdValue;
    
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
        
        FeedEngineImpl engineImpl = new FeedEngineImpl(accountID);
        engine = engineImpl;
        engineImpl.initPreload();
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
        
        // Initialize storage
        storage = new FeedRecipeStorage(getActivity(), accountID);
        
        // Load or Create Recipe
        String recipeId = getArguments() != null ? getArguments().getString("recipe_id") : null;
        if (recipeId != null && !recipeId.isEmpty()) {
            storage.getRecipeById(recipeId).ifPresent(r -> {
                currentRecipe = r;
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
        
        if (currentRecipe.id == null || currentRecipe.id.isEmpty()) {
            currentRecipe.id = UUID.randomUUID().toString();
        }
        
        setupInitialState();
        setupListeners(view);
        return view;
    }
    
    private void bindViews(View view) {
        nameInputLayout = view.findViewById(R.id.recipe_name_input_layout);
        nameInput = view.findViewById(R.id.recipe_name_input);

        scopeSpinnerLayout = view.findViewById(R.id.pantry_scope_spinner_layout);
        scopeSpinner = view.findViewById(R.id.pantry_scope_spinner);
        listInputLayout = view.findViewById(R.id.pantry_list_input_layout);
        listInput = view.findViewById(R.id.pantry_list_input);
        
        pantryHashtagsInclude = view.findViewById(R.id.pantry_hashtags_include);
        pantryHashtagsExclude = view.findViewById(R.id.pantry_hashtags_exclude);
        dietKeywordsBlocklist = view.findViewById(R.id.diet_keywords_blocklist);
        
        networkReachRow = view.findViewById(R.id.pantry_network_reach_row);
        networkReachSwitch = view.findViewById(R.id.pantry_network_reach_switch);
        networkReachControls = view.findViewById(R.id.pantry_network_reach_controls);
        networkReachSlider = view.findViewById(R.id.pantry_network_reach_slider);
        networkReachValue = view.findViewById(R.id.pantry_network_reach_value);
        networkReachIncludeUnknownRow = view.findViewById(R.id.pantry_network_reach_include_unknown_row);
        networkReachIncludeUnknownSwitch = view.findViewById(R.id.pantry_network_reach_include_unknown_switch);

        altTextSwitch = view.findViewById(R.id.diet_alt_text_switch);
        sensitiveSwitch = view.findViewById(R.id.diet_sensitive_switch);
        positiveOnlyRow = view.findViewById(R.id.diet_positive_only_row);
        positiveOnlySwitch = view.findViewById(R.id.diet_positive_only_switch);
        lengthSlider = view.findViewById(R.id.diet_length_slider);
        
        sortGroup = view.findViewById(R.id.kitchen_sort_group);
        heatSlider = view.findViewById(R.id.kitchen_heat_slider);
        heatLabel = view.findViewById(R.id.kitchen_heat_label);
        freshnessCheck = view.findViewById(R.id.kitchen_freshness_check);
        
        similarityRow = view.findViewById(R.id.kitchen_similarity_row);
        similaritySwitch = view.findViewById(R.id.kitchen_similarity_switch);
        similarityControls = view.findViewById(R.id.kitchen_similarity_controls);
        similarityThresholdSlider = view.findViewById(R.id.kitchen_similarity_threshold_slider);
        maxClusterSlider = view.findViewById(R.id.kitchen_max_cluster_slider);
        clusterStrategySpinner = view.findViewById(R.id.kitchen_cluster_strategy_spinner);

        diversityRow = view.findViewById(R.id.kitchen_diversity_row);
        diversitySwitch = view.findViewById(R.id.kitchen_diversity_switch);
        diversityControls = view.findViewById(R.id.kitchen_diversity_controls);
        diversityAuthorCheck = view.findViewById(R.id.kitchen_diversity_author_check);
        diversityMaxSlider = view.findViewById(R.id.kitchen_diversity_slider);
        
        sentimentBoostRow = view.findViewById(R.id.kitchen_sentiment_boost_row);
        sentimentBoostSwitch = view.findViewById(R.id.kitchen_sentiment_boost_switch);
        sentimentBoostControls = view.findViewById(R.id.kitchen_sentiment_boost_controls);
        sentimentBoostSlider = view.findViewById(R.id.kitchen_sentiment_boost_slider);
        sentimentBoostValue = view.findViewById(R.id.kitchen_sentiment_boost_value);
        
        trendingRow = view.findViewById(R.id.kitchen_trending_row);
        trendingSwitch = view.findViewById(R.id.kitchen_trending_switch);
        trendingControls = view.findViewById(R.id.kitchen_trending_controls);
        trendingTimeWindowSlider = view.findViewById(R.id.kitchen_trending_time_window_slider);
        trendingTimeWindowValue = view.findViewById(R.id.kitchen_trending_time_window_value);
        trendingGrowthThresholdSlider = view.findViewById(R.id.kitchen_trending_growth_threshold_slider);
        trendingGrowthThresholdValue = view.findViewById(R.id.kitchen_trending_growth_threshold_value);
        
        saveButton = view.findViewById(R.id.btn_save_recipe);
        shareButton = view.findViewById(R.id.btn_share_recipe);
        previewButton = view.findViewById(R.id.btn_preview_recipe);
    }
    
    private void setupInitialState() {
        if (getActivity() == null) return;
        
        // Setup Scope Spinner
        String[] scopes = new String[]{"home", "local", "federated", "list"};
        ArrayAdapter<String> adapter = new ArrayAdapter<>(getActivity(), R.layout.item_spinner, scopes);
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        scopeSpinner.setAdapter(adapter);
        
        int position = 0;
        String scope = "home";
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
        
        // Configure label for Spinner (needed because FloatingHintEditTextLayout expects EditText)
        // When child is Spinner, edit is null, so we need to set hint explicitly
        scopeSpinnerLayout.setHint("Scope");
        // Adjust label margin to match Spinner margin (16dp)
        ViewGroup.MarginLayoutParams labelParams = (ViewGroup.MarginLayoutParams) scopeSpinnerLayout.getLabel().getLayoutParams();
        labelParams.setMarginStart(labelParams.getMarginStart() + (int) (16 * getResources().getDisplayMetrics().density));
        
        // Setup Cluster Strategy Spinner
        String[] strategies = new String[]{"best_score", "most_recent", "centroid"};
        String[] strategyLabels = new String[]{
            getString(R.string.feed_chef_cluster_strategy_best_score),
            getString(R.string.feed_chef_cluster_strategy_most_recent),
            getString(R.string.feed_chef_cluster_strategy_centroid)
        };
        
        ArrayAdapter<String> strategyAdapter = new ArrayAdapter<>(getActivity(), R.layout.item_spinner, strategyLabels);
        strategyAdapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        clusterStrategySpinner.setAdapter(strategyAdapter);
        
        // Setup NachoTextViews
        prepareChipTextView(pantryHashtagsInclude);
        prepareChipTextView(pantryHashtagsExclude);
        prepareChipTextView(dietKeywordsBlocklist);
        
        updateUIFromRecipe();
    }

    private void setupListeners(View view) {
        nameInput.addTextChangedListener(new android.text.TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
                if (currentRecipe.meta == null) currentRecipe.meta = new FeedRecipe.RecipeMeta();
                currentRecipe.meta.name = s.toString();
            }
            @Override
            public void afterTextChanged(Editable s) {}
        });

        scopeSpinner.setOnItemSelectedListener(new android.widget.AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(android.widget.AdapterView<?> parent, View view, int position, long id) {
                String selected = (String) parent.getItemAtPosition(position);
                if (currentRecipe.pantry == null) currentRecipe.pantry = new FeedRecipe.PantryConfig();
                currentRecipe.pantry.scope = selected;
                listInputLayout.setVisibility("list".equals(selected) ? View.VISIBLE : View.GONE);
            }
            @Override public void onNothingSelected(android.widget.AdapterView<?> parent) {}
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
                if (progress == 5) {
                    currentRecipe.pantry.networkReach.maxDegrees = null;
                } else {
                    currentRecipe.pantry.networkReach.maxDegrees = progress + 1;
                }
            }
            @Override public void onStartTrackingTouch(SeekBar seekBar) {}
            @Override public void onStopTrackingTouch(SeekBar seekBar) {}
        });
        
        networkReachIncludeUnknownRow.setOnClickListener(l -> 
            networkReachIncludeUnknownSwitch.setChecked(!networkReachIncludeUnknownSwitch.isChecked()));
        networkReachIncludeUnknownSwitch.setOnCheckedChangeListener((buttonView, isChecked) -> {
            if (currentRecipe.pantry == null) currentRecipe.pantry = new FeedRecipe.PantryConfig();
            if (currentRecipe.pantry.networkReach == null) currentRecipe.pantry.networkReach = new FeedRecipe.NetworkReachConfig();
            currentRecipe.pantry.networkReach.includeUnknown = isChecked;
        });

        // Diet
        View altTextRow = view.findViewById(R.id.diet_alt_text_row);
        altTextRow.setOnClickListener(l -> altTextSwitch.setChecked(!altTextSwitch.isChecked()));
        altTextSwitch.setOnCheckedChangeListener((buttonView, isChecked) -> {
            if (currentRecipe.diet == null) currentRecipe.diet = new FeedRecipe.DietConfig();
            if (currentRecipe.diet.hardFilters == null) currentRecipe.diet.hardFilters = new FeedRecipe.DietConfig.HardFilters();
            currentRecipe.diet.hardFilters.mustHaveAltText = isChecked;
        });
        
        View sensitiveRow = view.findViewById(R.id.diet_sensitive_row);
        sensitiveRow.setOnClickListener(l -> sensitiveSwitch.setChecked(!sensitiveSwitch.isChecked()));
        sensitiveSwitch.setOnCheckedChangeListener((buttonView, isChecked) -> {
            if (currentRecipe.diet == null) currentRecipe.diet = new FeedRecipe.DietConfig();
            if (currentRecipe.diet.hardFilters == null) currentRecipe.diet.hardFilters = new FeedRecipe.DietConfig.HardFilters();
            currentRecipe.diet.hardFilters.noSensitiveMedia = isChecked;
        });
        
        lengthSlider.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                 if (currentRecipe.diet == null) currentRecipe.diet = new FeedRecipe.DietConfig();
                 if (currentRecipe.diet.hardFilters == null) currentRecipe.diet.hardFilters = new FeedRecipe.DietConfig.HardFilters();
                 currentRecipe.diet.hardFilters.minContentLength = progress;
            }
            @Override public void onStartTrackingTouch(SeekBar seekBar) {}
            @Override public void onStopTrackingTouch(SeekBar seekBar) {}
        });
        
        positiveOnlyRow.setOnClickListener(l -> positiveOnlySwitch.setChecked(!positiveOnlySwitch.isChecked()));
        positiveOnlySwitch.setOnCheckedChangeListener((buttonView, isChecked) -> {
            if (currentRecipe.diet == null) currentRecipe.diet = new FeedRecipe.DietConfig();
            if (currentRecipe.diet.hardFilters == null) currentRecipe.diet.hardFilters = new FeedRecipe.DietConfig.HardFilters();
            currentRecipe.diet.hardFilters.positiveOnly = isChecked;
        });
        
        // Kitchen
        sortGroup.setOnCheckedChangeListener((group, checkedId) -> {
            if (currentRecipe.kitchen == null) currentRecipe.kitchen = new FeedRecipe.KitchenConfig();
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
        freshnessCheck.setOnCheckedChangeListener((buttonView, isChecked) -> updateFreshnessModifier(isChecked));
        
        // Similarity
        similarityRow.setOnClickListener(l -> similaritySwitch.setChecked(!similaritySwitch.isChecked()));
        similaritySwitch.setOnCheckedChangeListener((buttonView, isChecked) -> {
            similarityControls.setVisibility(isChecked ? View.VISIBLE : View.GONE);
            updateSimilarityModifier(isChecked);
        });
        
        SeekBar.OnSeekBarChangeListener similarityListener = new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                if (similaritySwitch.isChecked()) updateSimilarityModifier(true);
            }
            @Override public void onStartTrackingTouch(SeekBar seekBar) {}
            @Override public void onStopTrackingTouch(SeekBar seekBar) {}
        };
        similarityThresholdSlider.setOnSeekBarChangeListener(similarityListener);
        maxClusterSlider.setOnSeekBarChangeListener(similarityListener);
        
        clusterStrategySpinner.setOnItemSelectedListener(new android.widget.AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(android.widget.AdapterView<?> parent, View view, int position, long id) {
                if (similaritySwitch.isChecked()) updateSimilarityModifier(true);
            }
            @Override public void onNothingSelected(android.widget.AdapterView<?> parent) {}
        });
        
        // Diversity
        diversityRow.setOnClickListener(l -> diversitySwitch.setChecked(!diversitySwitch.isChecked()));
        diversitySwitch.setOnCheckedChangeListener((buttonView, isChecked) -> {
            diversityControls.setVisibility(isChecked ? View.VISIBLE : View.GONE);
            updateDiversityModifier(isChecked);
        });
        
        diversityAuthorCheck.setOnCheckedChangeListener((buttonView, isChecked) -> {
            if (diversitySwitch.isChecked()) updateDiversityModifier(true);
        });
        
        diversityMaxSlider.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                if (diversitySwitch.isChecked()) updateDiversityModifier(true);
            }
            @Override public void onStartTrackingTouch(SeekBar seekBar) {}
            @Override public void onStopTrackingTouch(SeekBar seekBar) {}
        });
        
        // Sentiment Boost
        sentimentBoostRow.setOnClickListener(l -> sentimentBoostSwitch.setChecked(!sentimentBoostSwitch.isChecked()));
        sentimentBoostSwitch.setOnCheckedChangeListener((buttonView, isChecked) -> {
            sentimentBoostControls.setVisibility(isChecked ? View.VISIBLE : View.GONE);
            updateSentimentBoostModifier(isChecked);
        });
        
        sentimentBoostSlider.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                // progress is 0-100, convert to 0.0-1.0 for sentimentBoost
                double boostValue = progress / 100.0;
                sentimentBoostValue.setText(String.format(getString(R.string.feed_chef_sentiment_boost_value), boostValue * 100));
                if (sentimentBoostSwitch.isChecked()) {
                    updateSentimentBoostModifier(true);
                }
            }
            @Override public void onStartTrackingTouch(SeekBar seekBar) {}
            @Override public void onStopTrackingTouch(SeekBar seekBar) {}
        });
        
        // Trending Topics
        trendingRow.setOnClickListener(l -> trendingSwitch.setChecked(!trendingSwitch.isChecked()));
        trendingSwitch.setOnCheckedChangeListener((buttonView, isChecked) -> {
            trendingControls.setVisibility(isChecked ? View.VISIBLE : View.GONE);
            updateTrendingModifier(isChecked);
        });
        
        trendingTimeWindowSlider.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                // progress is 0-168 (0 to 168 hours = 7 days)
                // Ensure minimum of 1 hour
                int hours = Math.max(1, progress);
                trendingTimeWindowValue.setText(hours + " hours");
                if (trendingSwitch.isChecked()) {
                    updateTrendingModifier(true);
                }
            }
            @Override public void onStartTrackingTouch(SeekBar seekBar) {}
            @Override public void onStopTrackingTouch(SeekBar seekBar) {}
        });
        
        trendingGrowthThresholdSlider.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                // progress is 0-100, convert to 0.0-1.0 for growthThreshold
                double threshold = progress / 100.0;
                trendingGrowthThresholdValue.setText(String.format("%.0f%%", threshold * 100));
                if (trendingSwitch.isChecked()) {
                    updateTrendingModifier(true);
                }
            }
            @Override public void onStartTrackingTouch(SeekBar seekBar) {}
            @Override public void onStopTrackingTouch(SeekBar seekBar) {}
        });
        
        // Buttons
        saveButton.setOnClickListener(v -> {
            if (currentRecipe == null) return;
            if (currentRecipe.id == null || currentRecipe.id.isEmpty()) currentRecipe.id = UUID.randomUUID().toString();
            if (currentRecipe.meta == null) currentRecipe.meta = new FeedRecipe.RecipeMeta();
            if (currentRecipe.meta.name == null || currentRecipe.meta.name.trim().isEmpty()) currentRecipe.meta.name = "Unnamed Recipe";
            
            // Save chips
            if (currentRecipe.pantry == null) currentRecipe.pantry = new FeedRecipe.PantryConfig();
            pantryHashtagsInclude.chipifyAllUnterminatedTokens();
            currentRecipe.pantry.hashtagsInclude = pantryHashtagsInclude.getChipValues();
            
            pantryHashtagsExclude.chipifyAllUnterminatedTokens();
            currentRecipe.pantry.hashtagsExclude = pantryHashtagsExclude.getChipValues();
            
            if (currentRecipe.diet == null) currentRecipe.diet = new FeedRecipe.DietConfig();
            dietKeywordsBlocklist.chipifyAllUnterminatedTokens();
            currentRecipe.diet.keywordBlocklist = dietKeywordsBlocklist.getChipValues();
            
            try {
                storage.saveRecipe(currentRecipe);
                Toast.makeText(getActivity(), "Recipe Saved!", Toast.LENGTH_SHORT).show();
                if (getActivity() != null) getActivity().onBackPressed();
            } catch (Exception e) {
                Log.e("FeedChef", "Error saving", e);
                Toast.makeText(getActivity(), "Error saving: " + e.getMessage(), Toast.LENGTH_SHORT).show();
            }
        });
        
        previewButton.setOnClickListener(v -> {
            if (currentRecipe == null) {
                Toast.makeText(getActivity(), "Recipe not initialized", Toast.LENGTH_SHORT).show();
                return;
            }
            
            // Sync current form data to recipe before preview
            syncRecipeFromForm();
            
            // Show preview sheet
            if (getActivity() != null) {
                FeedChefPreviewSheet previewSheet = new FeedChefPreviewSheet(getActivity(), currentRecipe, accountID);
                previewSheet.show();
            }
        });
        
        shareButton.setOnClickListener(v -> {
            if (currentRecipe == null) {
                Toast.makeText(getActivity(), "Recipe not initialized", Toast.LENGTH_SHORT).show();
                return;
            }
            
            // Sync current form data to recipe before sharing
            syncRecipeFromForm();
            
            // Share recipe
            shareRecipe();
        });
    }
    
    /**
     * Shares the current recipe as a deep link URL.
     * Encodes the recipe JSON as Base64 and creates a moshidon://feedchef link.
     */
    private void shareRecipe() {
        if (getActivity() == null) return;
        
        try {
            // Convert recipe to JSON
            String json = MastodonAPIController.gson.toJson(currentRecipe);
            
            // Encode to Base64 URL Safe (no padding)
            String encoded = Base64.encodeToString(
                json.getBytes(StandardCharsets.UTF_8),
                Base64.URL_SAFE | Base64.NO_WRAP | Base64.NO_PADDING
            );
            
            // Create deep link URL
            Uri shareUri = Uri.parse("moshidon://feedchef")
                .buildUpon()
                .appendQueryParameter("recipe", encoded)
                .build();
            
            // Create share intent
            Intent shareIntent = new Intent(Intent.ACTION_SEND);
            shareIntent.setType("text/plain");
            
            // Prepare share text
            String recipeName = (currentRecipe.meta != null && currentRecipe.meta.name != null) 
                ? currentRecipe.meta.name 
                : "Feed Recipe";
            
            String shareText = String.format(
                "Check out my Feed Chef recipe: %s\n\n%s",
                recipeName,
                shareUri.toString()
            );
            
            shareIntent.putExtra(Intent.EXTRA_TEXT, shareText);
            shareIntent.putExtra(Intent.EXTRA_SUBJECT, "Feed Chef Recipe: " + recipeName);
            
            // Start share chooser
            Intent chooser = Intent.createChooser(
                shareIntent,
                getString(R.string.share_toot_title) // Reuse existing string or create new one
            );
            
            if (shareIntent.resolveActivity(getActivity().getPackageManager()) != null) {
                startActivity(chooser);
            } else {
                // Fallback: copy to clipboard
                android.content.ClipboardManager clipboard = (android.content.ClipboardManager) 
                    getActivity().getSystemService(android.content.Context.CLIPBOARD_SERVICE);
                android.content.ClipData clip = android.content.ClipData.newPlainText(
                    "Feed Recipe Link",
                    shareText
                );
                clipboard.setPrimaryClip(clip);
                Toast.makeText(getActivity(), "Recipe link copied to clipboard", Toast.LENGTH_SHORT).show();
            }
        } catch (Exception e) {
            Log.e("FeedChef", "Error sharing recipe", e);
            Toast.makeText(getActivity(), "Error sharing recipe: " + e.getMessage(), Toast.LENGTH_SHORT).show();
        }
    }
    
    /**
     * Synchronizes the current form state to the currentRecipe object.
     * This ensures the preview uses the latest user input.
     */
    private void syncRecipeFromForm() {
        if (currentRecipe == null) {
            currentRecipe = new FeedRecipe();
            currentRecipe.id = UUID.randomUUID().toString();
        }
        
        // Sync name
        if (currentRecipe.meta == null) currentRecipe.meta = new FeedRecipe.RecipeMeta();
        String nameText = nameInput != null ? nameInput.getText().toString() : null;
        if (nameText != null && !nameText.trim().isEmpty()) {
            currentRecipe.meta.name = nameText.trim();
        }
        
        // Sync pantry chips
        if (currentRecipe.pantry == null) currentRecipe.pantry = new FeedRecipe.PantryConfig();
        if (pantryHashtagsInclude != null) {
            pantryHashtagsInclude.chipifyAllUnterminatedTokens();
            currentRecipe.pantry.hashtagsInclude = pantryHashtagsInclude.getChipValues();
        }
        if (pantryHashtagsExclude != null) {
            pantryHashtagsExclude.chipifyAllUnterminatedTokens();
            currentRecipe.pantry.hashtagsExclude = pantryHashtagsExclude.getChipValues();
        }
        
        // Sync diet chips
        if (currentRecipe.diet == null) currentRecipe.diet = new FeedRecipe.DietConfig();
        if (dietKeywordsBlocklist != null) {
            dietKeywordsBlocklist.chipifyAllUnterminatedTokens();
            currentRecipe.diet.keywordBlocklist = dietKeywordsBlocklist.getChipValues();
        }
        
        // Note: Other fields (scope, switches, sliders, etc.) are already synced
        // in real-time through their listeners in setupListeners()
    }
    
    private void updateUIFromRecipe() {
        if (currentRecipe == null) return;
        
        if (currentRecipe.meta != null && currentRecipe.meta.name != null) {
            nameInput.setText(currentRecipe.meta.name);
        }
        
        // Populate hashtags and keywords
        if (currentRecipe.pantry != null) {
            setTagListContent(pantryHashtagsInclude, currentRecipe.pantry.hashtagsInclude);
            setTagListContent(pantryHashtagsExclude, currentRecipe.pantry.hashtagsExclude);
        }
        if (currentRecipe.diet != null) {
            setTagListContent(dietKeywordsBlocklist, currentRecipe.diet.keywordBlocklist);
        }
        
        if (currentRecipe.pantry != null && currentRecipe.pantry.networkReach != null) {
            networkReachSwitch.setChecked(currentRecipe.pantry.networkReach.enabled);
            networkReachControls.setVisibility(currentRecipe.pantry.networkReach.enabled ? View.VISIBLE : View.GONE);
            
            if (currentRecipe.pantry.networkReach.maxDegrees == null) {
                networkReachSlider.setProgress(5);
            } else {
                networkReachSlider.setProgress(Math.max(0, currentRecipe.pantry.networkReach.maxDegrees - 1));
            }
            updateNetworkReachValue(networkReachSlider.getProgress());
            
            networkReachIncludeUnknownSwitch.setChecked(currentRecipe.pantry.networkReach.includeUnknown);
        }
        
        if (currentRecipe.diet != null && currentRecipe.diet.hardFilters != null) {
            altTextSwitch.setChecked(currentRecipe.diet.hardFilters.mustHaveAltText);
            sensitiveSwitch.setChecked(currentRecipe.diet.hardFilters.noSensitiveMedia);
            positiveOnlySwitch.setChecked(currentRecipe.diet.hardFilters.positiveOnly);
            lengthSlider.setProgress(currentRecipe.diet.hardFilters.minContentLength);
        }
        
        if (currentRecipe.kitchen != null) {
            if ("chronological".equals(currentRecipe.kitchen.baseSort)) {
                sortGroup.check(R.id.sort_chrono);
            } else {
                sortGroup.check(R.id.sort_algo);
            }
            
            if (currentRecipe.kitchen.modifiers != null) {
                for (FeedRecipe.KitchenConfig.Modifier mod : currentRecipe.kitchen.modifiers) {
                    if ("heat".equals(mod.type)) {
                        if (mod.percentileThreshold != null) {
                            heatSlider.setProgress(mod.percentileThreshold);
                            updateHeatLabel(mod.percentileThreshold);
                        }
                    } else if ("freshness".equals(mod.type)) {
                        freshnessCheck.setChecked(true);
                    } else if ("similarity_cluster".equals(mod.type)) {
                        similaritySwitch.setChecked(true);
                        similarityControls.setVisibility(View.VISIBLE);
                        if (mod.similarityThreshold != null) {
                            similarityThresholdSlider.setProgress((int)(mod.similarityThreshold * 100));
                        }
                        if (mod.maxPerCluster != null) {
                            maxClusterSlider.setProgress(mod.maxPerCluster);
                        }
                        if (mod.clusterStrategy != null) {
                            setSpinnerSelection(clusterStrategySpinner, mod.clusterStrategy);
                        }
                    } else if ("diversity".equals(mod.type)) {
                        diversitySwitch.setChecked(true);
                        diversityControls.setVisibility(View.VISIBLE);
                        if (mod.maxPerCluster != null) {
                            diversityMaxSlider.setProgress(mod.maxPerCluster);
                        }
                        if (mod.diversityDimensions != null) {
                            diversityAuthorCheck.setChecked(mod.diversityDimensions.contains("author"));
                        }
                    } else if ("sentiment_boost".equals(mod.type)) {
                        sentimentBoostSwitch.setChecked(true);
                        sentimentBoostControls.setVisibility(View.VISIBLE);
                        if (mod.sentimentBoost != null) {
                            // Convert 0.0-1.0 to 0-100 for slider
                            sentimentBoostSlider.setProgress((int)(mod.sentimentBoost * 100));
                            sentimentBoostValue.setText(String.format(getString(R.string.feed_chef_sentiment_boost_value), mod.sentimentBoost * 100));
                        }
                    } else if ("trending".equals(mod.type)) {
                        trendingSwitch.setChecked(true);
                        trendingControls.setVisibility(View.VISIBLE);
                        if (mod.timeWindowHours != null) {
                            // Ensure minimum of 1 hour
                            int hours = Math.max(1, mod.timeWindowHours);
                            trendingTimeWindowSlider.setProgress(hours);
                            trendingTimeWindowValue.setText(hours + " hours");
                        }
                        if (mod.growthThreshold != null) {
                            trendingGrowthThresholdSlider.setProgress((int)(mod.growthThreshold * 100));
                            trendingGrowthThresholdValue.setText(String.format("%.0f%%", mod.growthThreshold * 100));
                        }
                    }
                }
            }
        }
    }
    
    private void updateNetworkReachValue(int progress) {
        if (progress == 5) {
            networkReachValue.setText(R.string.sk_network_reach_unlimited);
        } else {
            networkReachValue.setText(getString(R.string.sk_network_reach_degrees_fmt, progress + 1));
        }
    }
    
    private void updateHeatLabel(int progress) {
        if (progress < 25) heatLabel.setText("Cool (Show All)");
        else if (progress < 50) heatLabel.setText("Warm (Filtered)");
        else if (progress < 75) heatLabel.setText("Hot (Trending)");
        else heatLabel.setText("Fire (Viral Only)");
    }
    
    private void updateHeatModifier(int progress) {
        updateModifier("heat", mod -> mod.percentileThreshold = progress);
    }
    
    private void updateFreshnessModifier(boolean enabled) {
        if (enabled) {
            updateModifier("freshness", mod -> mod.decayMinutes = 360);
        } else {
            removeModifier("freshness");
        }
    }
    
    private void updateSimilarityModifier(boolean enabled) {
        if (enabled) {
            updateModifier("similarity_cluster", mod -> {
                mod.similarityThreshold = similarityThresholdSlider.getProgress() / 100.0;
                mod.maxPerCluster = maxClusterSlider.getProgress();
                
                int pos = clusterStrategySpinner.getSelectedItemPosition();
                String[] strategies = new String[]{"best_score", "most_recent", "centroid"};
                if (pos >= 0 && pos < strategies.length) {
                    mod.clusterStrategy = strategies[pos];
                } else {
                    mod.clusterStrategy = "best_score";
                }
            });
        } else {
            removeModifier("similarity_cluster");
        }
    }
    
    private void updateDiversityModifier(boolean enabled) {
        if (enabled) {
            updateModifier("diversity", mod -> {
                mod.maxPerCluster = diversityMaxSlider.getProgress();
                mod.diversityDimensions = new ArrayList<>();
                if (diversityAuthorCheck.isChecked()) mod.diversityDimensions.add("author");
            });
        } else {
            removeModifier("diversity");
        }
    }
    
    private void updateSentimentBoostModifier(boolean enabled) {
        if (enabled) {
            updateModifier("sentiment_boost", mod -> {
                // progress is 0-100, convert to 0.0-1.0 for sentimentBoost
                mod.sentimentBoost = sentimentBoostSlider.getProgress() / 100.0;
            });
        } else {
            removeModifier("sentiment_boost");
        }
    }
    
    private void updateTrendingModifier(boolean enabled) {
        if (enabled) {
            updateModifier("trending", mod -> {
                // timeWindowHours: 1-168 (1 hour to 7 days), ensure minimum of 1
                int progress = trendingTimeWindowSlider.getProgress();
                mod.timeWindowHours = Math.max(1, progress);
                // growthThreshold: 0.0-1.0
                mod.growthThreshold = trendingGrowthThresholdSlider.getProgress() / 100.0;
            });
        } else {
            removeModifier("trending");
        }
    }
    
    private void updateModifier(String type, java.util.function.Consumer<FeedRecipe.KitchenConfig.Modifier> updater) {
        if (currentRecipe.kitchen == null) currentRecipe.kitchen = new FeedRecipe.KitchenConfig();
        if (currentRecipe.kitchen.modifiers == null) currentRecipe.kitchen.modifiers = new ArrayList<>();
        
        FeedRecipe.KitchenConfig.Modifier mod = null;
        for (FeedRecipe.KitchenConfig.Modifier m : currentRecipe.kitchen.modifiers) {
            if (type.equals(m.type)) {
                mod = m;
                break;
            }
        }
        
        if (mod == null) {
            mod = new FeedRecipe.KitchenConfig.Modifier();
            mod.type = type;
            currentRecipe.kitchen.modifiers.add(mod);
        }
        
        updater.accept(mod);
    }
    
    private void removeModifier(String type) {
        if (currentRecipe.kitchen != null && currentRecipe.kitchen.modifiers != null) {
            currentRecipe.kitchen.modifiers.removeIf(m -> type.equals(m.type));
        }
    }
    
    private void setSpinnerSelection(Spinner spinner, String value) {
        String[] strategies = new String[]{"best_score", "most_recent", "centroid"};
        for (int i = 0; i < strategies.length; i++) {
            if (strategies[i].equals(value)) {
                spinner.setSelection(i);
                return;
            }
        }
    }

    private boolean setTagListContent(NachoTextView editText, @Nullable List<String> tags){
        if(tags==null || tags.isEmpty()) return false;
        editText.setText(tags);
        editText.chipifyAllUnterminatedTokens();
        return true;
    }

    private NachoTextView prepareChipTextView(NachoTextView nacho){
        nacho.setChipTerminators(
                Map.of(
                        ',', BEHAVIOR_CHIPIFY_ALL,
                        '\n', BEHAVIOR_CHIPIFY_ALL,
                        ' ', BEHAVIOR_CHIPIFY_ALL,
                        ';', BEHAVIOR_CHIPIFY_ALL
                )
        );
        nacho.enableEditChipOnTouch(true, true);
        nacho.setOnFocusChangeListener((v, hasFocus)->nacho.chipifyAllUnterminatedTokens());
        return nacho;
    }
}
