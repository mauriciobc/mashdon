package org.joinmastodon.android.fragments;

import static com.hootsuite.nachos.terminator.ChipTerminatorHandler.BEHAVIOR_CHIPIFY_ALL;

import android.os.Bundle;
import android.text.Editable;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.Spinner;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.RadioGroup;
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
import org.joinmastodon.android.ui.sheets.FeedChefPreviewSheet;
import org.joinmastodon.android.ui.views.FloatingHintEditTextLayout;
import org.joinmastodon.android.ui.tabs.TabLayout;
import org.joinmastodon.android.ui.tabs.TabLayoutMediator;

import com.hootsuite.nachos.NachoTextView;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.recyclerview.widget.RecyclerView;
import androidx.viewpager2.widget.ViewPager2;

public class FeedChefBuilderFragment extends MastodonToolbarFragment {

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
    
    private TabLayout tabLayout;
    private ViewPager2 pager;
    private ViewPager2.OnPageChangeCallback pageChangeCallback;
    private TabLayoutMediator tabLayoutMediator;
    private FrameLayout[] tabViews;

    public FeedChefBuilderFragment() {
        super();
    }

    @Override
    public void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        if (getArguments() != null) {
            accountID = getArguments().getString("account");
        }
        if (accountID == null) {
            // Fallback: Use last active account if available
            accountID = AccountSessionManager.getInstance().getLastActiveAccountID();
            
            // If still null, try getting first logged in account
            if (accountID == null) {
                List<AccountSession> accounts = AccountSessionManager.getInstance().getLoggedInAccounts();
                if (accounts != null && !accounts.isEmpty()) {
                    accountID = accounts.get(0).getID();
                } else {
                    accountID = "";
                }
            }
        }
        
        FeedEngineImpl engineImpl = new FeedEngineImpl(accountID);
        engine = engineImpl;
        engineImpl.initPreload();
        
        // Set title
        setTitle(R.string.feed_chef_builder_title);
        
        // Load or Create Recipe
        String recipeId = getArguments() != null ? getArguments().getString("recipe_id") : null;
        if (recipeId != null && !recipeId.isEmpty()) {
            FeedRecipeStorage tempStorage = new FeedRecipeStorage(getActivity(), accountID);
            tempStorage.getRecipeById(recipeId).ifPresent(r -> {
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
    }
    
    @Override
    public View onCreateContentView(LayoutInflater inflater, ViewGroup container, Bundle savedInstanceState) {
        View view = inflater.inflate(R.layout.fragment_feed_chef_builder_content, container, false);
        
        // Initialize storage
        storage = new FeedRecipeStorage(getActivity(), accountID);
        
        bindViews(view);
        setupTabs(view);
        setupInitialState();
        setupListeners(view);
        
        // Update UI from recipe after tabs are set up
        // This will be called when each tab is created
        pageChangeCallback = new androidx.viewpager2.widget.ViewPager2.OnPageChangeCallback() {
            @Override
            public void onPageSelected(int position) {
                super.onPageSelected(position);
                // Update UI when tab is selected
                updateUIFromRecipe();
            }
        };
        pager.registerOnPageChangeCallback(pageChangeCallback);
        
        return view;
    }
    
    private void setupTabs(View rootView) {
        tabLayout = rootView.findViewById(R.id.tabbar);
        pager = rootView.findViewById(R.id.pager);
        
        // Set tab text colors and size
        tabLayout.setTabTextColors(UiUtils.getThemeColor(getActivity(), R.attr.colorM3OnSurfaceVariant), UiUtils.getThemeColor(getActivity(), R.attr.colorM3Primary));
        tabLayout.setTabTextSize(me.grishka.appkit.utils.V.dp(14));
        
        // Create FrameLayouts for each tab
        tabViews = new FrameLayout[3];
        for (int i = 0; i < tabViews.length; i++) {
            FrameLayout tabView = new FrameLayout(getActivity());
            tabView.setId(i + 1000); // Use generated IDs
            tabView.setVisibility(View.GONE);
            // Inflate the layout for this tab
            LayoutInflater inflater = LayoutInflater.from(getActivity());
            View tabContent = null;
            switch (i) {
                case 0:
                    tabContent = inflater.inflate(R.layout.fragment_feed_chef_pantry_tab, tabView, false);
                    break;
                case 1:
                    tabContent = inflater.inflate(R.layout.fragment_feed_chef_diet_tab, tabView, false);
                    break;
                case 2:
                    tabContent = inflater.inflate(R.layout.fragment_feed_chef_kitchen_tab, tabView, false);
                    break;
            }
            if (tabContent != null) {
                tabView.addView(tabContent);
                // Bind views immediately
                bindTabViews(tabContent, i);
            }
            tabViews[i] = tabView;
        }
        
        pager.setAdapter(new RecipeTabsAdapter());
        tabLayoutMediator = new TabLayoutMediator(tabLayout, pager, (tab, position) -> {
            switch (position) {
                case 0:
                    tab.setText("Pantry");
                    break;
                case 1:
                    tab.setText("Diet");
                    break;
                case 2:
                    tab.setText("Kitchen");
                    break;
            }
        });
        tabLayoutMediator.attach();
    }
    
    private class RecipeTabsAdapter extends RecyclerView.Adapter<org.joinmastodon.android.ui.SimpleViewHolder> {
        @NonNull
        @Override
        public org.joinmastodon.android.ui.SimpleViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            FrameLayout view = new FrameLayout(parent.getContext());
            view.setLayoutParams(new RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            return new org.joinmastodon.android.ui.SimpleViewHolder(view);
        }

        @Override
        public void onBindViewHolder(@NonNull org.joinmastodon.android.ui.SimpleViewHolder holder, int position) {
            FrameLayout view = tabViews[position];
            if (view.getParent() instanceof ViewGroup parent) {
                parent.removeView(view);
            }
            view.setVisibility(View.VISIBLE);
            ((FrameLayout) holder.itemView).addView(view, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        }

        @Override
        public int getItemCount() {
            return tabViews.length;
        }

        @Override
        public int getItemViewType(int position) {
            return position;
        }
    }
    
    private void bindViews(View view) {
        nameInput = view.findViewById(R.id.recipe_name_input);
        
        saveButton = view.findViewById(R.id.btn_save_recipe);
        shareButton = view.findViewById(R.id.btn_share_recipe);
        previewButton = view.findViewById(R.id.btn_preview_recipe);
    }
    
    private void bindTabViews(View tabView, int tabIndex) {
        switch (tabIndex) {
            case 0: // Pantry
                scopeSpinnerLayout = tabView.findViewById(R.id.pantry_scope_spinner_layout);
                scopeSpinner = tabView.findViewById(R.id.pantry_scope_spinner);
                listInputLayout = tabView.findViewById(R.id.pantry_list_input_layout);
                listInput = tabView.findViewById(R.id.pantry_list_input);
                
                pantryHashtagsInclude = tabView.findViewById(R.id.pantry_hashtags_include);
                pantryHashtagsExclude = tabView.findViewById(R.id.pantry_hashtags_exclude);
                
                networkReachRow = tabView.findViewById(R.id.pantry_network_reach_row);
                networkReachSwitch = tabView.findViewById(R.id.pantry_network_reach_switch);
                networkReachControls = tabView.findViewById(R.id.pantry_network_reach_controls);
                networkReachSlider = tabView.findViewById(R.id.pantry_network_reach_slider);
                networkReachValue = tabView.findViewById(R.id.pantry_network_reach_value);
                networkReachIncludeUnknownRow = tabView.findViewById(R.id.pantry_network_reach_include_unknown_row);
                networkReachIncludeUnknownSwitch = tabView.findViewById(R.id.pantry_network_reach_include_unknown_switch);
                break;
            case 1: // Diet
                dietKeywordsBlocklist = tabView.findViewById(R.id.diet_keywords_blocklist);
                
                altTextSwitch = tabView.findViewById(R.id.diet_alt_text_switch);
                sensitiveSwitch = tabView.findViewById(R.id.diet_sensitive_switch);
                positiveOnlyRow = tabView.findViewById(R.id.diet_positive_only_row);
                positiveOnlySwitch = tabView.findViewById(R.id.diet_positive_only_switch);
                lengthSlider = tabView.findViewById(R.id.diet_length_slider);
                break;
            case 2: // Kitchen
                sortGroup = tabView.findViewById(R.id.kitchen_sort_group);
                heatSlider = tabView.findViewById(R.id.kitchen_heat_slider);
                heatLabel = tabView.findViewById(R.id.kitchen_heat_label);
                freshnessCheck = tabView.findViewById(R.id.kitchen_freshness_check);
                
                similarityRow = tabView.findViewById(R.id.kitchen_similarity_row);
                similaritySwitch = tabView.findViewById(R.id.kitchen_similarity_switch);
                similarityControls = tabView.findViewById(R.id.kitchen_similarity_controls);
                similarityThresholdSlider = tabView.findViewById(R.id.kitchen_similarity_threshold_slider);
                maxClusterSlider = tabView.findViewById(R.id.kitchen_max_cluster_slider);
                clusterStrategySpinner = tabView.findViewById(R.id.kitchen_cluster_strategy_spinner);

                diversityRow = tabView.findViewById(R.id.kitchen_diversity_row);
                diversitySwitch = tabView.findViewById(R.id.kitchen_diversity_switch);
                diversityControls = tabView.findViewById(R.id.kitchen_diversity_controls);
                diversityAuthorCheck = tabView.findViewById(R.id.kitchen_diversity_author_check);
                diversityMaxSlider = tabView.findViewById(R.id.kitchen_diversity_slider);
                
                sentimentBoostRow = tabView.findViewById(R.id.kitchen_sentiment_boost_row);
                sentimentBoostSwitch = tabView.findViewById(R.id.kitchen_sentiment_boost_switch);
                sentimentBoostControls = tabView.findViewById(R.id.kitchen_sentiment_boost_controls);
                sentimentBoostSlider = tabView.findViewById(R.id.kitchen_sentiment_boost_slider);
                sentimentBoostValue = tabView.findViewById(R.id.kitchen_sentiment_boost_value);
                
                trendingRow = tabView.findViewById(R.id.kitchen_trending_row);
                trendingSwitch = tabView.findViewById(R.id.kitchen_trending_switch);
                trendingControls = tabView.findViewById(R.id.kitchen_trending_controls);
                trendingTimeWindowSlider = tabView.findViewById(R.id.kitchen_trending_time_window_slider);
                trendingTimeWindowValue = tabView.findViewById(R.id.kitchen_trending_time_window_value);
                trendingGrowthThresholdSlider = tabView.findViewById(R.id.kitchen_trending_growth_threshold_slider);
                trendingGrowthThresholdValue = tabView.findViewById(R.id.kitchen_trending_growth_threshold_value);
                break;
        }
        
        // Setup initial state for this tab
        setupTabInitialState(tabIndex);
        
        // Setup listeners for this tab after binding
        setupTabListeners(tabView, tabIndex);
    }
    
    private void setupInitialState() {
        if (getActivity() == null) return;
        
        // Update name input
        if (nameInput != null && currentRecipe != null && currentRecipe.meta != null && currentRecipe.meta.name != null) {
            nameInput.setText(currentRecipe.meta.name);
        }
        
        // Setup will be done when tabs are created
        // This method is called before tabs are initialized, so we'll set up in bindTabViews
    }
    
    private void setupTabInitialState(int tabIndex) {
        if (getActivity() == null) return;
        
        switch (tabIndex) {
            case 0: // Pantry
                if (scopeSpinner != null) {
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
                    
                    // Configure label for Spinner
                    if (scopeSpinnerLayout != null) {
                        scopeSpinnerLayout.setHint("Scope");
                        ViewGroup.MarginLayoutParams labelParams = (ViewGroup.MarginLayoutParams) scopeSpinnerLayout.getLabel().getLayoutParams();
                        labelParams.setMarginStart(labelParams.getMarginStart() + (int) (16 * getResources().getDisplayMetrics().density));
                    }
                }
                
                // Setup NachoTextViews
                if (pantryHashtagsInclude != null) {
                    prepareChipTextView(pantryHashtagsInclude);
                }
                if (pantryHashtagsExclude != null) {
                    prepareChipTextView(pantryHashtagsExclude);
                }
                break;
            case 1: // Diet
                // Setup NachoTextView
                if (dietKeywordsBlocklist != null) {
                    prepareChipTextView(dietKeywordsBlocklist);
                }
                break;
            case 2: // Kitchen
                // Setup Cluster Strategy Spinner
                if (clusterStrategySpinner != null) {
                    String[] strategies = new String[]{"best_score", "most_recent", "centroid"};
                    String[] strategyLabels = new String[]{
                        getString(R.string.feed_chef_cluster_strategy_best_score),
                        getString(R.string.feed_chef_cluster_strategy_most_recent),
                        getString(R.string.feed_chef_cluster_strategy_centroid)
                    };
                    
                    ArrayAdapter<String> strategyAdapter = new ArrayAdapter<>(getActivity(), R.layout.item_spinner, strategyLabels);
                    strategyAdapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
                    clusterStrategySpinner.setAdapter(strategyAdapter);
                }
                break;
        }
        
        // Update UI from recipe for this tab
        updateUIFromRecipe();
    }

    private void setupListeners(View view) {
        // Name input listener
        if (nameInput != null) {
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
        }
        
        // Buttons
        if (saveButton != null) {
            saveButton.setOnClickListener(v -> {
                if (currentRecipe == null) return;
                if (currentRecipe.id == null || currentRecipe.id.isEmpty()) currentRecipe.id = UUID.randomUUID().toString();
                if (currentRecipe.meta == null) currentRecipe.meta = new FeedRecipe.RecipeMeta();
                if (currentRecipe.meta.name == null || currentRecipe.meta.name.trim().isEmpty()) currentRecipe.meta.name = "Unnamed Recipe";
                
                // Save chips
                if (currentRecipe.pantry == null) currentRecipe.pantry = new FeedRecipe.PantryConfig();
                if (pantryHashtagsInclude != null) {
                    pantryHashtagsInclude.chipifyAllUnterminatedTokens();
                    currentRecipe.pantry.hashtagsInclude = pantryHashtagsInclude.getChipValues();
                }
                if (pantryHashtagsExclude != null) {
                    pantryHashtagsExclude.chipifyAllUnterminatedTokens();
                    currentRecipe.pantry.hashtagsExclude = pantryHashtagsExclude.getChipValues();
                }
                
                if (currentRecipe.diet == null) currentRecipe.diet = new FeedRecipe.DietConfig();
                if (dietKeywordsBlocklist != null) {
                    dietKeywordsBlocklist.chipifyAllUnterminatedTokens();
                    currentRecipe.diet.keywordBlocklist = dietKeywordsBlocklist.getChipValues();
                }
                
                try {
                    storage.saveRecipe(currentRecipe);
                    Toast.makeText(getActivity(), "Recipe Saved!", Toast.LENGTH_SHORT).show();
                    if (getActivity() != null) getActivity().onBackPressed();
                } catch (Exception e) {
                    Log.e("FeedChef", "Error saving", e);
                    Toast.makeText(getActivity(), "Error saving: " + e.getMessage(), Toast.LENGTH_SHORT).show();
                }
            });
        }
        
        if (previewButton != null) {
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
        }
        
        if (shareButton != null) {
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
    }
    
    private void setupTabListeners(View tabView, int tabIndex) {
        switch (tabIndex) {
            case 0: // Pantry
                setupPantryListeners(tabView);
                break;
            case 1: // Diet
                setupDietListeners(tabView);
                break;
            case 2: // Kitchen
                setupKitchenListeners(tabView);
                break;
        }
    }
    
    private void setupPantryListeners(View view) {
        if (scopeSpinner != null) {
            scopeSpinner.setOnItemSelectedListener(new android.widget.AdapterView.OnItemSelectedListener() {
                @Override
                public void onItemSelected(android.widget.AdapterView<?> parent, View view, int position, long id) {
                    String selected = (String) parent.getItemAtPosition(position);
                    if (currentRecipe.pantry == null) currentRecipe.pantry = new FeedRecipe.PantryConfig();
                    currentRecipe.pantry.scope = selected;
                    if (listInputLayout != null) {
                        listInputLayout.setVisibility("list".equals(selected) ? View.VISIBLE : View.GONE);
                    }
                }
                @Override public void onNothingSelected(android.widget.AdapterView<?> parent) {}
            });
        }
        
        // Network Reach
        if (networkReachRow != null) {
            networkReachRow.setOnClickListener(l -> {
                if (networkReachSwitch != null) {
                    networkReachSwitch.setChecked(!networkReachSwitch.isChecked());
                }
            });
        }
        if (networkReachSwitch != null) {
            networkReachSwitch.setOnCheckedChangeListener((buttonView, isChecked) -> {
                if (currentRecipe.pantry == null) currentRecipe.pantry = new FeedRecipe.PantryConfig();
                if (currentRecipe.pantry.networkReach == null) currentRecipe.pantry.networkReach = new FeedRecipe.NetworkReachConfig();
                currentRecipe.pantry.networkReach.enabled = isChecked;
                if (networkReachControls != null) {
                    networkReachControls.setVisibility(isChecked ? View.VISIBLE : View.GONE);
                }
            });
        }
        
        if (networkReachSlider != null) {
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
        }
        
        if (networkReachIncludeUnknownRow != null) {
            networkReachIncludeUnknownRow.setOnClickListener(l -> {
                if (networkReachIncludeUnknownSwitch != null) {
                    networkReachIncludeUnknownSwitch.setChecked(!networkReachIncludeUnknownSwitch.isChecked());
                }
            });
        }
        if (networkReachIncludeUnknownSwitch != null) {
            networkReachIncludeUnknownSwitch.setOnCheckedChangeListener((buttonView, isChecked) -> {
                if (currentRecipe.pantry == null) currentRecipe.pantry = new FeedRecipe.PantryConfig();
                if (currentRecipe.pantry.networkReach == null) currentRecipe.pantry.networkReach = new FeedRecipe.NetworkReachConfig();
                currentRecipe.pantry.networkReach.includeUnknown = isChecked;
            });
        }
    }
    
    private void setupDietListeners(View view) {
        View altTextRow = view.findViewById(R.id.diet_alt_text_row);
        if (altTextRow != null) {
            altTextRow.setOnClickListener(l -> {
                if (altTextSwitch != null) {
                    altTextSwitch.setChecked(!altTextSwitch.isChecked());
                }
            });
        }
        if (altTextSwitch != null) {
            altTextSwitch.setOnCheckedChangeListener((buttonView, isChecked) -> {
                if (currentRecipe.diet == null) currentRecipe.diet = new FeedRecipe.DietConfig();
                if (currentRecipe.diet.hardFilters == null) currentRecipe.diet.hardFilters = new FeedRecipe.DietConfig.HardFilters();
                currentRecipe.diet.hardFilters.mustHaveAltText = isChecked;
            });
        }
        
        View sensitiveRow = view.findViewById(R.id.diet_sensitive_row);
        if (sensitiveRow != null) {
            sensitiveRow.setOnClickListener(l -> {
                if (sensitiveSwitch != null) {
                    sensitiveSwitch.setChecked(!sensitiveSwitch.isChecked());
                }
            });
        }
        if (sensitiveSwitch != null) {
            sensitiveSwitch.setOnCheckedChangeListener((buttonView, isChecked) -> {
                if (currentRecipe.diet == null) currentRecipe.diet = new FeedRecipe.DietConfig();
                if (currentRecipe.diet.hardFilters == null) currentRecipe.diet.hardFilters = new FeedRecipe.DietConfig.HardFilters();
                currentRecipe.diet.hardFilters.noSensitiveMedia = isChecked;
            });
        }
        
        if (lengthSlider != null) {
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
        }
        
        if (positiveOnlyRow != null) {
            positiveOnlyRow.setOnClickListener(l -> {
                if (positiveOnlySwitch != null) {
                    positiveOnlySwitch.setChecked(!positiveOnlySwitch.isChecked());
                }
            });
        }
        if (positiveOnlySwitch != null) {
            positiveOnlySwitch.setOnCheckedChangeListener((buttonView, isChecked) -> {
                if (currentRecipe.diet == null) currentRecipe.diet = new FeedRecipe.DietConfig();
                if (currentRecipe.diet.hardFilters == null) currentRecipe.diet.hardFilters = new FeedRecipe.DietConfig.HardFilters();
                currentRecipe.diet.hardFilters.positiveOnly = isChecked;
            });
        }
    }
    
    private void setupKitchenListeners(View view) {
        if (sortGroup != null) {
            sortGroup.setOnCheckedChangeListener((group, checkedId) -> {
                if (currentRecipe.kitchen == null) currentRecipe.kitchen = new FeedRecipe.KitchenConfig();
                currentRecipe.kitchen.baseSort = (checkedId == R.id.sort_chrono) ? "chronological" : "score";
            });
        }
        
        if (heatSlider != null) {
            heatSlider.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
                @Override
                public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                    updateHeatLabel(progress);
                    updateHeatModifier(progress);
                }
                @Override public void onStartTrackingTouch(SeekBar seekBar) {}
                @Override public void onStopTrackingTouch(SeekBar seekBar) {}
            });
        }
        
        View freshnessRow = view.findViewById(R.id.kitchen_freshness_row);
        if (freshnessRow != null) {
            freshnessRow.setOnClickListener(l -> {
                if (freshnessCheck != null) {
                    freshnessCheck.setChecked(!freshnessCheck.isChecked());
                }
            });
        }
        if (freshnessCheck != null) {
            freshnessCheck.setOnCheckedChangeListener((buttonView, isChecked) -> updateFreshnessModifier(isChecked));
        }
        
        // Similarity
        if (similarityRow != null) {
            similarityRow.setOnClickListener(l -> {
                if (similaritySwitch != null) {
                    similaritySwitch.setChecked(!similaritySwitch.isChecked());
                }
            });
        }
        if (similaritySwitch != null) {
            similaritySwitch.setOnCheckedChangeListener((buttonView, isChecked) -> {
                if (similarityControls != null) {
                    similarityControls.setVisibility(isChecked ? View.VISIBLE : View.GONE);
                }
                updateSimilarityModifier(isChecked);
            });
        }
        
        SeekBar.OnSeekBarChangeListener similarityListener = new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                if (similaritySwitch != null && similaritySwitch.isChecked()) updateSimilarityModifier(true);
            }
            @Override public void onStartTrackingTouch(SeekBar seekBar) {}
            @Override public void onStopTrackingTouch(SeekBar seekBar) {}
        };
        if (similarityThresholdSlider != null) {
            similarityThresholdSlider.setOnSeekBarChangeListener(similarityListener);
        }
        if (maxClusterSlider != null) {
            maxClusterSlider.setOnSeekBarChangeListener(similarityListener);
        }
        
        if (clusterStrategySpinner != null) {
            clusterStrategySpinner.setOnItemSelectedListener(new android.widget.AdapterView.OnItemSelectedListener() {
                @Override
                public void onItemSelected(android.widget.AdapterView<?> parent, View view, int position, long id) {
                    if (similaritySwitch != null && similaritySwitch.isChecked()) updateSimilarityModifier(true);
                }
                @Override public void onNothingSelected(android.widget.AdapterView<?> parent) {}
            });
        }
        
        // Diversity
        if (diversityRow != null) {
            diversityRow.setOnClickListener(l -> {
                if (diversitySwitch != null) {
                    diversitySwitch.setChecked(!diversitySwitch.isChecked());
                }
            });
        }
        if (diversitySwitch != null) {
            diversitySwitch.setOnCheckedChangeListener((buttonView, isChecked) -> {
                if (diversityControls != null) {
                    diversityControls.setVisibility(isChecked ? View.VISIBLE : View.GONE);
                }
                updateDiversityModifier(isChecked);
            });
        }
        
        if (diversityAuthorCheck != null) {
            diversityAuthorCheck.setOnCheckedChangeListener((buttonView, isChecked) -> {
                if (diversitySwitch != null && diversitySwitch.isChecked()) updateDiversityModifier(true);
            });
        }
        
        if (diversityMaxSlider != null) {
            diversityMaxSlider.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
                @Override public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                    if (diversitySwitch != null && diversitySwitch.isChecked()) updateDiversityModifier(true);
                }
                @Override public void onStartTrackingTouch(SeekBar seekBar) {}
                @Override public void onStopTrackingTouch(SeekBar seekBar) {}
            });
        }
        
        // Sentiment Boost
        if (sentimentBoostRow != null) {
            sentimentBoostRow.setOnClickListener(l -> {
                if (sentimentBoostSwitch != null) {
                    sentimentBoostSwitch.setChecked(!sentimentBoostSwitch.isChecked());
                }
            });
        }
        if (sentimentBoostSwitch != null) {
            sentimentBoostSwitch.setOnCheckedChangeListener((buttonView, isChecked) -> {
                if (sentimentBoostControls != null) {
                    sentimentBoostControls.setVisibility(isChecked ? View.VISIBLE : View.GONE);
                }
                updateSentimentBoostModifier(isChecked);
            });
        }
        
        if (sentimentBoostSlider != null) {
            sentimentBoostSlider.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
                @Override
                public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                    // progress is 0-100, convert to 0.0-1.0 for sentimentBoost
                    double boostValue = progress / 100.0;
                    if (sentimentBoostValue != null) {
                        String text = String.format(getString(R.string.feed_chef_sentiment_boost_value), boostValue * 100);
                        sentimentBoostValue.setText(text);
                        sentimentBoostValue.setContentDescription(getString(R.string.feed_chef_sentiment_boost_value_desc, text));
                    }
                    if (sentimentBoostSwitch != null && sentimentBoostSwitch.isChecked()) {
                        updateSentimentBoostModifier(true);
                    }
                }
                @Override public void onStartTrackingTouch(SeekBar seekBar) {}
                @Override public void onStopTrackingTouch(SeekBar seekBar) {}
            });
        }
        
        // Trending Topics
        if (trendingRow != null) {
            trendingRow.setOnClickListener(l -> {
                if (trendingSwitch != null) {
                    trendingSwitch.setChecked(!trendingSwitch.isChecked());
                }
            });
        }
        if (trendingSwitch != null) {
            trendingSwitch.setOnCheckedChangeListener((buttonView, isChecked) -> {
                if (trendingControls != null) {
                    trendingControls.setVisibility(isChecked ? View.VISIBLE : View.GONE);
                }
                updateTrendingModifier(isChecked);
            });
        }
        
        if (trendingTimeWindowSlider != null) {
            trendingTimeWindowSlider.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
                @Override
                public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                    // progress is 0-168 (0 to 168 hours = 7 days)
                    // Ensure minimum of 1 hour
                    int hours = Math.max(1, progress);
                    if (trendingTimeWindowValue != null) {
                        String text = getResources().getQuantityString(R.plurals.x_hours, hours, hours);
                        trendingTimeWindowValue.setText(text);
                        trendingTimeWindowValue.setContentDescription(getString(R.string.feed_chef_trending_time_window_value_desc, text));
                    }
                    if (trendingSwitch != null && trendingSwitch.isChecked()) {
                        updateTrendingModifier(true);
                    }
                }
                @Override public void onStartTrackingTouch(SeekBar seekBar) {}
                @Override public void onStopTrackingTouch(SeekBar seekBar) {}
            });
        }
        
        if (trendingGrowthThresholdSlider != null) {
            trendingGrowthThresholdSlider.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
                @Override
                public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                    // progress is 0-100, convert to 0.0-1.0 for growthThreshold
                    double threshold = progress / 100.0;
                    if (trendingGrowthThresholdValue != null) {
                        String text = String.format("%.0f%%", threshold * 100);
                        trendingGrowthThresholdValue.setText(text);
                        trendingGrowthThresholdValue.setContentDescription(getString(R.string.feed_chef_trending_growth_threshold_value_desc, text));
                    }
                    if (trendingSwitch != null && trendingSwitch.isChecked()) {
                        updateTrendingModifier(true);
                    }
                }
                @Override public void onStartTrackingTouch(SeekBar seekBar) {}
                @Override public void onStopTrackingTouch(SeekBar seekBar) {}
            });
        }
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
        
        if (currentRecipe.meta != null && currentRecipe.meta.name != null && nameInput != null) {
            nameInput.setText(currentRecipe.meta.name);
        }
        
        // Populate hashtags and keywords (only if views exist)
        if (currentRecipe.pantry != null) {
            if (pantryHashtagsInclude != null) {
                setTagListContent(pantryHashtagsInclude, currentRecipe.pantry.hashtagsInclude);
            }
            if (pantryHashtagsExclude != null) {
                setTagListContent(pantryHashtagsExclude, currentRecipe.pantry.hashtagsExclude);
            }
        }
        if (currentRecipe.diet != null && dietKeywordsBlocklist != null) {
            setTagListContent(dietKeywordsBlocklist, currentRecipe.diet.keywordBlocklist);
        }
        
        // Pantry - Network Reach
        if (currentRecipe.pantry != null && currentRecipe.pantry.networkReach != null) {
            if (networkReachSwitch != null) {
                networkReachSwitch.setChecked(currentRecipe.pantry.networkReach.enabled);
            }
            if (networkReachControls != null) {
                networkReachControls.setVisibility(currentRecipe.pantry.networkReach.enabled ? View.VISIBLE : View.GONE);
            }
            
            if (networkReachSlider != null) {
                if (currentRecipe.pantry.networkReach.maxDegrees == null) {
                    networkReachSlider.setProgress(5);
                } else {
                    networkReachSlider.setProgress(Math.max(0, currentRecipe.pantry.networkReach.maxDegrees - 1));
                }
                updateNetworkReachValue(networkReachSlider.getProgress());
            }
            
            if (networkReachIncludeUnknownSwitch != null) {
                networkReachIncludeUnknownSwitch.setChecked(currentRecipe.pantry.networkReach.includeUnknown);
            }
        }
        
        // Diet - Hard Filters
        if (currentRecipe.diet != null && currentRecipe.diet.hardFilters != null) {
            if (altTextSwitch != null) {
                altTextSwitch.setChecked(currentRecipe.diet.hardFilters.mustHaveAltText);
            }
            if (sensitiveSwitch != null) {
                sensitiveSwitch.setChecked(currentRecipe.diet.hardFilters.noSensitiveMedia);
            }
            if (positiveOnlySwitch != null) {
                positiveOnlySwitch.setChecked(currentRecipe.diet.hardFilters.positiveOnly);
            }
            if (lengthSlider != null) {
                lengthSlider.setProgress(currentRecipe.diet.hardFilters.minContentLength);
            }
        }
        
        // Kitchen
        if (currentRecipe.kitchen != null) {
            if (sortGroup != null) {
                if ("chronological".equals(currentRecipe.kitchen.baseSort)) {
                    sortGroup.check(R.id.sort_chrono);
                } else {
                    sortGroup.check(R.id.sort_algo);
                }
            }
            
            if (currentRecipe.kitchen.modifiers != null) {
                for (FeedRecipe.KitchenConfig.Modifier mod : currentRecipe.kitchen.modifiers) {
                    if ("heat".equals(mod.type)) {
                        if (heatSlider != null && mod.percentileThreshold != null) {
                            heatSlider.setProgress(mod.percentileThreshold);
                            updateHeatLabel(mod.percentileThreshold);
                        }
                    } else if ("freshness".equals(mod.type)) {
                        if (freshnessCheck != null) {
                            freshnessCheck.setChecked(true);
                        }
                    } else if ("similarity_cluster".equals(mod.type)) {
                        if (similaritySwitch != null) {
                            similaritySwitch.setChecked(true);
                        }
                        if (similarityControls != null) {
                            similarityControls.setVisibility(View.VISIBLE);
                        }
                        if (similarityThresholdSlider != null && mod.similarityThreshold != null) {
                            similarityThresholdSlider.setProgress((int)(mod.similarityThreshold * 100));
                        }
                        if (maxClusterSlider != null && mod.maxPerCluster != null) {
                            maxClusterSlider.setProgress(mod.maxPerCluster);
                        }
                        if (clusterStrategySpinner != null && mod.clusterStrategy != null) {
                            setSpinnerSelection(clusterStrategySpinner, mod.clusterStrategy);
                        }
                    } else if ("diversity".equals(mod.type)) {
                        if (diversitySwitch != null) {
                            diversitySwitch.setChecked(true);
                        }
                        if (diversityControls != null) {
                            diversityControls.setVisibility(View.VISIBLE);
                        }
                        if (diversityMaxSlider != null && mod.maxPerCluster != null) {
                            diversityMaxSlider.setProgress(mod.maxPerCluster);
                        }
                        if (diversityAuthorCheck != null && mod.diversityDimensions != null) {
                            diversityAuthorCheck.setChecked(mod.diversityDimensions.contains("author"));
                        }
                    } else if ("sentiment_boost".equals(mod.type)) {
                        if (sentimentBoostSwitch != null) {
                            sentimentBoostSwitch.setChecked(true);
                        }
                        if (sentimentBoostControls != null) {
                            sentimentBoostControls.setVisibility(View.VISIBLE);
                        }
                        if (sentimentBoostSlider != null && mod.sentimentBoost != null) {
                            // Convert 0.0-1.0 to 0-100 for slider
                            sentimentBoostSlider.setProgress((int)(mod.sentimentBoost * 100));
                            if (sentimentBoostValue != null) {
                                String text = String.format(getString(R.string.feed_chef_sentiment_boost_value), mod.sentimentBoost * 100);
                                sentimentBoostValue.setText(text);
                                sentimentBoostValue.setContentDescription(getString(R.string.feed_chef_sentiment_boost_value_desc, text));
                            }
                        }
                    } else if ("trending".equals(mod.type)) {
                        if (trendingSwitch != null) {
                            trendingSwitch.setChecked(true);
                        }
                        if (trendingControls != null) {
                            trendingControls.setVisibility(View.VISIBLE);
                        }
                        if (trendingTimeWindowSlider != null && mod.timeWindowHours != null) {
                            // Ensure minimum of 1 hour
                            int hours = Math.max(1, mod.timeWindowHours);
                            trendingTimeWindowSlider.setProgress(hours);
                            if (trendingTimeWindowValue != null) {
                                String text = getResources().getQuantityString(R.plurals.x_hours, hours, hours);
                                trendingTimeWindowValue.setText(text);
                                trendingTimeWindowValue.setContentDescription(getString(R.string.feed_chef_trending_time_window_value_desc, text));
                            }
                        }
                        if (trendingGrowthThresholdSlider != null && mod.growthThreshold != null) {
                            trendingGrowthThresholdSlider.setProgress((int)(mod.growthThreshold * 100));
                            if (trendingGrowthThresholdValue != null) {
                                String text = String.format("%.0f%%", mod.growthThreshold * 100);
                                trendingGrowthThresholdValue.setText(text);
                                trendingGrowthThresholdValue.setContentDescription(getString(R.string.feed_chef_trending_growth_threshold_value_desc, text));
                            }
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
        String text;
        if (progress < 25) text = getString(R.string.feed_chef_heat_cool);
        else if (progress < 50) text = getString(R.string.feed_chef_heat_warm);
        else if (progress < 75) text = getString(R.string.feed_chef_heat_hot);
        else text = getString(R.string.feed_chef_heat_fire);

        heatLabel.setText(text);
        heatLabel.setContentDescription(getString(R.string.feed_chef_heat_value_desc, text));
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
    
    @Override
    public void onDestroyView() {
        if (pager != null && pageChangeCallback != null) {
            pager.unregisterOnPageChangeCallback(pageChangeCallback);
        }
        super.onDestroyView();
    }
}
