package org.joinmastodon.android.fragments;

import static com.hootsuite.nachos.terminator.ChipTerminatorHandler.BEHAVIOR_CHIPIFY_ALL;

import android.os.Bundle;
import android.text.Editable;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.ImageButton;
import android.widget.ImageView;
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

import org.joinmastodon.android.BuildConfig;
import org.joinmastodon.android.R;
import org.joinmastodon.android.api.MastodonAPIController;
import org.joinmastodon.android.algorithm.FeedEngine;
import org.joinmastodon.android.algorithm.FeedEngineImpl;
import org.joinmastodon.android.model.TimelineDefinition;
import org.joinmastodon.android.ui.M3AlertDialogBuilder;
import org.joinmastodon.android.ui.utils.UiUtils;
import org.joinmastodon.android.ui.views.M3Switch;
import org.joinmastodon.android.api.session.AccountSession;
import org.joinmastodon.android.api.session.AccountSessionManager;
import org.joinmastodon.android.api.session.AccountLocalPreferences;
import org.joinmastodon.android.api.session.FeedRecipeStorage;
import org.joinmastodon.android.model.FeedRecipe;
import org.joinmastodon.android.model.FollowList;
import org.joinmastodon.android.api.requests.lists.GetLists;
import org.joinmastodon.android.ui.sheets.FeedChefPreviewSheet;
import org.joinmastodon.android.ui.views.FloatingHintEditTextLayout;
import org.joinmastodon.android.ui.tabs.TabLayout;
import org.joinmastodon.android.ui.tabs.TabLayoutMediator;
import me.grishka.appkit.api.Callback;
import me.grishka.appkit.api.ErrorResponse;

import com.hootsuite.nachos.NachoTextView;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import android.app.AlertDialog;
import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import androidx.viewpager2.widget.ViewPager2;

import android.os.Handler;
import android.os.Looper;
import org.joinmastodon.android.algorithm.NetworkReachCalculator;

public class FeedChefBuilderFragment extends MastodonToolbarFragment {

    private String accountID;
    private FeedRecipe currentRecipe;
    private FeedEngine engine;
    private FeedRecipeStorage storage;

    private Handler statusHandler = new Handler(Looper.getMainLooper());
    private Runnable statusRunnable;

    private Spinner scopeSpinner;
    private FloatingHintEditTextLayout scopeSpinnerLayout;
    private FloatingHintEditTextLayout listInputLayout;

    private Spinner listSpinner;
    private List<FollowList> userLists = new ArrayList<>();
    private ArrayAdapter<String> listSpinnerAdapter;

    // Extended History
    private SeekBar historySlider;
    private TextView historyValue;
    private M3Switch historyFreshSwitch;
    private LinearLayout historyFreshRow;
    private M3Switch includeTrendsSwitch;
    private LinearLayout includeTrendsRow;
    private SeekBar extendedMultiplierSlider;
    private TextView extendedMultiplierValue;
    private SeekBar maxPostsSlider;
    private TextView maxPostsValue;

    private NachoTextView pantryHashtagsInclude;
    private NachoTextView pantryHashtagsExclude;
    private NachoTextView dietKeywordsBlocklist;

    private LinearLayout networkReachRow;
    private M3Switch networkReachSwitch;
    private LinearLayout networkReachControls;
    private SeekBar networkReachSlider;
    private TextView networkReachValue;
    private TextView networkReachStatus;
    private LinearLayout networkReachIncludeUnknownRow;
    private M3Switch networkReachIncludeUnknownSwitch;

    private EditText nameInput;
    private ImageButton iconButton;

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

    // Cohort Normalization
    private LinearLayout cohortRow;
    private M3Switch cohortSwitch;

    // Trending Topics
    private LinearLayout trendingRow;
    private M3Switch trendingSwitch;
    private LinearLayout trendingControls;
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

            // Add default diversity modifier to prevent author spam
            FeedRecipe.KitchenConfig.Modifier diversityMod = new FeedRecipe.KitchenConfig.Modifier();
            diversityMod.type = "diversity";
            diversityMod.maxPerCluster = 3;
            diversityMod.diversityDimensions = java.util.Arrays.asList("author");
            currentRecipe.kitchen.modifiers.add(diversityMod);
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
        loadUserLists();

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

        // Start polling status
        startStatusPolling();

        return view;
    }

    private void startStatusPolling() {
        statusRunnable = new Runnable() {
            @Override
            public void run() {
                // Added null checks to prevent NPE if fragment is detached
                if (engine != null && engine.getNetworkReachCalculator() != null && networkReachStatus != null
                        && getActivity() != null && isAdded()) {
                    NetworkReachCalculator.CacheStatus status = engine.getNetworkReachCalculator().getCacheStatus();
                    String statusText = getString(R.string.feed_chef_network_reach_status_prefix);
                    if (!status.ready) {
                        statusText += getString(R.string.feed_chef_network_reach_status_loading);
                    } else if (!status.hasData) {
                        statusText += getString(R.string.feed_chef_network_reach_status_error);
                    } else {
                        statusText += getString(R.string.feed_chef_network_reach_status_ready, status.followingCount);
                    }
                    networkReachStatus.setText(statusText);

                    if (status.ready && status.hasData) {
                        networkReachStatus.setTextColor(UiUtils.getThemeColor(getActivity(), R.attr.colorM3Primary));
                    } else if (!status.ready) {
                        networkReachStatus
                                .setTextColor(UiUtils.getThemeColor(getActivity(), R.attr.colorM3OnSurfaceVariant));
                    } else {
                        networkReachStatus.setTextColor(UiUtils.getThemeColor(getActivity(), R.attr.colorM3Error));
                    }

                    networkReachStatus.setVisibility(View.VISIBLE);
                }

                // Only continue polling if handler is still active
                if (statusHandler != null) {
                    statusHandler.postDelayed(this, 1000);
                }
            }
        };
        statusHandler.post(statusRunnable);
    }

    private void stopStatusPolling() {
        if (statusHandler != null && statusRunnable != null) {
            statusHandler.removeCallbacks(statusRunnable);
        }
    }

    @Override
    public void onDestroyView() {
        stopStatusPolling();
        statusHandler = null;
        statusRunnable = null;
        if (pager != null && pageChangeCallback != null) {
            pager.unregisterOnPageChangeCallback(pageChangeCallback);
        }
        super.onDestroyView();
    }

    @Override
    public void onPause() {
        // Sync form to model before pausing to preserve state
        if (currentRecipe != null) {
            syncRecipeFromForm();
        }
        super.onPause();
    }

    private void setupTabs(View rootView) {
        tabLayout = rootView.findViewById(R.id.tabbar);
        pager = rootView.findViewById(R.id.pager);

        // Set tab text colors and size
        tabLayout.setTabTextColors(UiUtils.getThemeColor(getActivity(), R.attr.colorM3OnSurfaceVariant),
                UiUtils.getThemeColor(getActivity(), R.attr.colorM3Primary));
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
                    tab.setText(R.string.feed_chef_tab_pantry);
                    break;
                case 1:
                    tab.setText(R.string.feed_chef_tab_diet);
                    break;
                case 2:
                    tab.setText(R.string.feed_chef_tab_kitchen);
                    break;
            }
        });
        tabLayoutMediator.attach();
    }

    private class RecipeTabsAdapter extends RecyclerView.Adapter<org.joinmastodon.android.ui.SimpleViewHolder> {
        @NonNull
        @Override
        public org.joinmastodon.android.ui.SimpleViewHolder onCreateViewHolder(@NonNull ViewGroup parent,
                int viewType) {
            FrameLayout view = new FrameLayout(parent.getContext());
            view.setLayoutParams(new RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT));
            return new org.joinmastodon.android.ui.SimpleViewHolder(view);
        }

        @Override
        public void onBindViewHolder(@NonNull org.joinmastodon.android.ui.SimpleViewHolder holder, int position) {
            FrameLayout view = tabViews[position];
            if (view.getParent() instanceof ViewGroup parent) {
                parent.removeView(view);
            }
            view.setVisibility(View.VISIBLE);
            ((FrameLayout) holder.itemView).addView(view, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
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
        iconButton = view.findViewById(R.id.recipe_icon_button);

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
                listSpinner = tabView.findViewById(R.id.pantry_list_spinner);

                historySlider = tabView.findViewById(R.id.pantry_history_slider);
                historyValue = tabView.findViewById(R.id.pantry_history_value);
                historyFreshSwitch = tabView.findViewById(R.id.pantry_history_fresh_switch);
                historyFreshRow = tabView.findViewById(R.id.pantry_history_fresh_row);
                includeTrendsSwitch = tabView.findViewById(R.id.pantry_include_trends_switch);
                includeTrendsRow = tabView.findViewById(R.id.pantry_include_trends_row);
                extendedMultiplierSlider = tabView.findViewById(R.id.pantry_extended_multiplier_slider);
                extendedMultiplierValue = tabView.findViewById(R.id.pantry_extended_multiplier_value);
                maxPostsSlider = tabView.findViewById(R.id.pantry_max_posts_slider);
                maxPostsValue = tabView.findViewById(R.id.pantry_max_posts_value);

                pantryHashtagsInclude = tabView.findViewById(R.id.pantry_hashtags_include);
                pantryHashtagsExclude = tabView.findViewById(R.id.pantry_hashtags_exclude);

                networkReachRow = tabView.findViewById(R.id.pantry_network_reach_row);
                networkReachSwitch = tabView.findViewById(R.id.pantry_network_reach_switch);
                networkReachControls = tabView.findViewById(R.id.pantry_network_reach_controls);
                networkReachSlider = tabView.findViewById(R.id.pantry_network_reach_slider);
                networkReachValue = tabView.findViewById(R.id.pantry_network_reach_value);
                networkReachStatus = tabView.findViewById(R.id.pantry_network_reach_status);
                networkReachIncludeUnknownRow = tabView.findViewById(R.id.pantry_network_reach_include_unknown_row);
                networkReachIncludeUnknownSwitch = tabView
                        .findViewById(R.id.pantry_network_reach_include_unknown_switch);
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

                cohortRow = tabView.findViewById(R.id.kitchen_cohort_row);
                cohortSwitch = tabView.findViewById(R.id.kitchen_cohort_switch);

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
        if (getActivity() == null)
            return;

        // Update name input
        if (nameInput != null && currentRecipe != null && currentRecipe.meta != null
                && currentRecipe.meta.name != null) {
            nameInput.setText(currentRecipe.meta.name);
        }

        // Update icon display
        updateIconDisplay();
    }

    private void setupTabInitialState(int tabIndex) {
        if (getActivity() == null)
            return;

        switch (tabIndex) {
            case 0: // Pantry
                if (scopeSpinner != null) {
                    // Setup Scope Spinner
                    String[] scopes = new String[] { "home", "local", "federated", "list" };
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
                        ViewGroup.MarginLayoutParams labelParams = (ViewGroup.MarginLayoutParams) scopeSpinnerLayout
                                .getLabel().getLayoutParams();
                        labelParams.setMarginStart(
                                labelParams.getMarginStart() + (int) (16 * getResources().getDisplayMetrics().density));
                    }
                }

                // Setup List Spinner
                if (listSpinner != null) {
                    setupListSpinner();
                }

                // Setup NachoTextViews
                if (pantryHashtagsInclude != null) {
                    prepareChipTextView(pantryHashtagsInclude);
                }
                if (pantryHashtagsExclude != null) {
                    prepareChipTextView(pantryHashtagsExclude);
                }

                // Setup History Controls
                if (historySlider != null) {
                    int hours = 0;
                    if (currentRecipe.pantry != null) {
                        hours = currentRecipe.pantry.fetchHoursBack;
                    }
                    // Map hours to slider progress
                    // 0->0, 2->1, 4->2, 8->3, 12->4, 24->5
                    int progress = 0;
                    if (hours >= 24)
                        progress = 5;
                    else if (hours >= 12)
                        progress = 4;
                    else if (hours >= 8)
                        progress = 3;
                    else if (hours >= 4)
                        progress = 2;
                    else if (hours >= 2)
                        progress = 1;

                    historySlider.setProgress(progress);
                    updateHistoryValue(progress);

                    if (historyFreshSwitch != null && historyFreshRow != null) {
                        boolean fetchFresh = true; // Default
                        if (currentRecipe.pantry != null) {
                            fetchFresh = currentRecipe.pantry.fetchFreshOnTop;
                        }
                        historyFreshSwitch.setChecked(fetchFresh);
                        historyFreshRow.setVisibility(progress > 0 ? View.VISIBLE : View.GONE);
                    }

                    // Setup Include Trends switch
                    if (includeTrendsSwitch != null && currentRecipe.pantry != null) {
                        includeTrendsSwitch.setChecked(currentRecipe.pantry.includeServerTrends);
                        includeTrendsSwitch.setEnabled(true);
                    }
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
                    String[] strategies = new String[] { "best_score", "most_recent", "centroid" };
                    String[] strategyLabels = new String[] {
                            getString(R.string.feed_chef_cluster_strategy_best_score),
                            getString(R.string.feed_chef_cluster_strategy_most_recent),
                            getString(R.string.feed_chef_cluster_strategy_centroid)
                    };

                    ArrayAdapter<String> strategyAdapter = new ArrayAdapter<>(getActivity(), R.layout.item_spinner,
                            strategyLabels);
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
                public void beforeTextChanged(CharSequence s, int start, int count, int after) {
                }

                @Override
                public void onTextChanged(CharSequence s, int start, int before, int count) {
                    if (currentRecipe.meta == null)
                        currentRecipe.meta = new FeedRecipe.RecipeMeta();
                    currentRecipe.meta.name = s.toString();
                }

                @Override
                public void afterTextChanged(Editable s) {
                }
            });
        }

        // Icon button listener
        if (iconButton != null) {
            iconButton.setOnClickListener(v -> showIconPicker());
        }

        // Buttons
        if (saveButton != null) {
            saveButton.setOnClickListener(v -> {
                if (currentRecipe == null)
                    return;
                if (currentRecipe.id == null || currentRecipe.id.isEmpty())
                    currentRecipe.id = UUID.randomUUID().toString();
                if (currentRecipe.meta == null)
                    currentRecipe.meta = new FeedRecipe.RecipeMeta();
                if (currentRecipe.meta.name == null || currentRecipe.meta.name.trim().isEmpty())
                    currentRecipe.meta.name = "Unnamed Recipe";

                // Save chips
                if (currentRecipe.pantry == null)
                    currentRecipe.pantry = new FeedRecipe.PantryConfig();
                if (pantryHashtagsInclude != null) {
                    pantryHashtagsInclude.chipifyAllUnterminatedTokens();
                    currentRecipe.pantry.hashtagsInclude = pantryHashtagsInclude.getChipValues();
                }
                if (pantryHashtagsExclude != null) {
                    pantryHashtagsExclude.chipifyAllUnterminatedTokens();
                    currentRecipe.pantry.hashtagsExclude = pantryHashtagsExclude.getChipValues();
                }

                if (currentRecipe.diet == null)
                    currentRecipe.diet = new FeedRecipe.DietConfig();
                if (dietKeywordsBlocklist != null) {
                    dietKeywordsBlocklist.chipifyAllUnterminatedTokens();
                    currentRecipe.diet.keywordBlocklist = dietKeywordsBlocklist.getChipValues();
                }

                try {
                    storage.saveRecipe(currentRecipe);

                    // Update timeline definition if it exists
                    AccountLocalPreferences prefs = AccountSessionManager.get(accountID).getLocalPreferences();
                    if (prefs.timelines != null) {
                        boolean updated = false;
                        for (TimelineDefinition tl : prefs.timelines) {
                            if (tl != null &&
                                    tl.getType() == TimelineDefinition.TimelineType.FEED_CHEF &&
                                    tl.getRecipeId() != null &&
                                    tl.getRecipeId().equals(currentRecipe.id)) {

                                // Update recipe name (backing field for default title)
                                if (currentRecipe.meta != null && currentRecipe.meta.name != null) {
                                    tl.setRecipeName(currentRecipe.meta.name);
                                }

                                // Update icon
                                if (currentRecipe.meta != null && currentRecipe.meta.icon != null) {
                                    try {
                                        tl.setIcon(TimelineDefinition.Icon.valueOf(currentRecipe.meta.icon));
                                    } catch (Exception e) {
                                        // ignore
                                    }
                                }
                                updated = true;
                            }
                        }
                        if (updated) {
                            prefs.save();
                        }
                    }

                    Toast.makeText(getActivity(), "Recipe Saved!", Toast.LENGTH_SHORT).show();
                    if (getActivity() != null)
                        getActivity().onBackPressed();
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
                    FeedChefPreviewSheet previewSheet = new FeedChefPreviewSheet(getActivity(), currentRecipe,
                            accountID);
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

    // ... setupTabListeners and other methods ...

    private void showIconPicker() {
        if (getActivity() == null)
            return;

        List<TimelineDefinition.Icon> icons = Arrays.stream(TimelineDefinition.Icon.values())
                .filter(icon -> !icon.hidden)
                .collect(Collectors.toList());

        View view = getLayoutInflater().inflate(R.layout.dialog_recycler, null);
        RecyclerView recycler = view.findViewById(R.id.list);
        recycler.setLayoutManager(new GridLayoutManager(getActivity(), 5));

        AlertDialog dialog = new M3AlertDialogBuilder(getActivity())
                .setTitle(R.string.sk_timeline_icon)
                .setView(view)
                .setNegativeButton(R.string.cancel, null)
                .show();

        recycler.setAdapter(new IconAdapter(icons, icon -> {
            if (currentRecipe.meta == null)
                currentRecipe.meta = new FeedRecipe.RecipeMeta();
            currentRecipe.meta.icon = icon.name();
            updateIconDisplay();
            dialog.dismiss();
        }));
    }

    private void updateIconDisplay() {
        if (iconButton == null)
            return;

        int iconRes = R.drawable.ic_fluent_food_pizza_24_regular; // Default
        if (currentRecipe != null && currentRecipe.meta != null && currentRecipe.meta.icon != null) {
            try {
                TimelineDefinition.Icon icon = TimelineDefinition.Icon.valueOf(currentRecipe.meta.icon);
                iconRes = icon.iconRes;
            } catch (IllegalArgumentException e) {
                // Ignore invalid icon name
            }
        }
        iconButton.setImageResource(iconRes);
    }

    private interface OnIconSelectedListener {
        void onIconSelected(TimelineDefinition.Icon icon);
    }

    private class IconAdapter extends RecyclerView.Adapter<IconAdapter.ViewHolder> {
        private final List<TimelineDefinition.Icon> icons;
        private final OnIconSelectedListener listener;

        public IconAdapter(List<TimelineDefinition.Icon> icons, OnIconSelectedListener listener) {
            this.icons = icons;
            this.listener = listener;
        }

        @NonNull
        @Override
        public ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            View v = getLayoutInflater().inflate(R.layout.item_icon_picker, parent, false);
            return new ViewHolder(v);
        }

        @Override
        public void onBindViewHolder(@NonNull ViewHolder holder, int position) {
            TimelineDefinition.Icon icon = icons.get(position);
            holder.icon.setImageResource(icon.iconRes);
            holder.itemView.setOnClickListener(v -> listener.onIconSelected(icon));
        }

        @Override
        public int getItemCount() {
            return icons.size();
        }

        class ViewHolder extends RecyclerView.ViewHolder {
            ImageView icon;

            ViewHolder(View itemView) {
                super(itemView);
                icon = itemView.findViewById(R.id.icon);
            }
        }
    }

    // ... (Rest of the existing methods) ...

    private void setupTabListeners(View tabView, int tabIndex) {
        if (currentRecipe == null)
            return;

        // Delegate to existing listeners first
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

        // Add listeners for new Extended History controls
        switch (tabIndex) {
            case 0:
                if (historySlider != null) {
                    historySlider.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
                        @Override
                        public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                            updateHistoryValue(progress);

                            if (currentRecipe.pantry == null)
                                currentRecipe.pantry = new FeedRecipe.PantryConfig();

                            // Map progress to hours
                            int hours = 0;
                            switch (progress) {
                                case 1:
                                    hours = 2;
                                    break;
                                case 2:
                                    hours = 4;
                                    break;
                                case 3:
                                    hours = 8;
                                    break;
                                case 4:
                                    hours = 12;
                                    break;
                                case 5:
                                    hours = 24;
                                    break;
                            }
                            currentRecipe.pantry.fetchHoursBack = hours;

                            if (historyFreshRow != null) {
                                historyFreshRow.setVisibility(hours > 0 ? View.VISIBLE : View.GONE);
                            }

                            // Smart Decay: Update freshness modifier if it's already enabled
                            // This ensures the decay adjusts when the time window changes
                            if (freshnessCheck != null && freshnessCheck.isChecked()) {
                                updateFreshnessModifier(true);
                            }
                        }

                        @Override
                        public void onStartTrackingTouch(SeekBar seekBar) {
                        }

                        @Override
                        public void onStopTrackingTouch(SeekBar seekBar) {
                        }
                    });
                }

                if (historyFreshSwitch != null) {
                    historyFreshSwitch.setOnCheckedChangeListener((buttonView, isChecked) -> {
                        if (currentRecipe.pantry == null)
                            currentRecipe.pantry = new FeedRecipe.PantryConfig();
                        currentRecipe.pantry.fetchFreshOnTop = isChecked;
                    });
                }

                if (includeTrendsSwitch != null) {
                    includeTrendsSwitch.setOnCheckedChangeListener((buttonView, isChecked) -> {
                        if (currentRecipe.pantry == null)
                            currentRecipe.pantry = new FeedRecipe.PantryConfig();
                        currentRecipe.pantry.includeServerTrends = isChecked;
                    });
                }

                // Add row listener for better UX
                if (includeTrendsRow != null) {
                    includeTrendsRow.setOnClickListener(v -> {
                        if (includeTrendsSwitch != null) {
                            includeTrendsSwitch.setChecked(!includeTrendsSwitch.isChecked());
                        }
                    });
                }

                if (extendedMultiplierSlider != null) {
                    extendedMultiplierSlider.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
                        @Override
                        public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                            int multiplier = Math.max(1, progress);
                            updateExtendedMultiplierValue(multiplier);
                            if (currentRecipe.pantry == null)
                                currentRecipe.pantry = new FeedRecipe.PantryConfig();
                            currentRecipe.pantry.extendedFetchMultiplier = multiplier;
                        }

                        @Override
                        public void onStartTrackingTouch(SeekBar seekBar) {
                        }

                        @Override
                        public void onStopTrackingTouch(SeekBar seekBar) {
                        }
                    });
                }

                if (maxPostsSlider != null) {
                    maxPostsSlider.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
                        @Override
                        public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                            int limit = mapProgressToMaxPosts(progress);
                            updateMaxPostsValue(limit);
                            if (currentRecipe.pantry == null)
                                currentRecipe.pantry = new FeedRecipe.PantryConfig();
                            currentRecipe.pantry.maxExtendedPosts = limit;
                        }

                        @Override
                        public void onStartTrackingTouch(SeekBar seekBar) {
                        }

                        @Override
                        public void onStopTrackingTouch(SeekBar seekBar) {
                        }
                    });
                }
                break;
        }
    }

    private void updateHistoryValue(int progress) {
        if (historyValue == null || getActivity() == null)
            return;

        if (progress == 0) {
            historyValue.setText(R.string.feed_chef_pantry_history_off);
        } else {
            int hours = 0;
            switch (progress) {
                case 1:
                    hours = 2;
                    break;
                case 2:
                    hours = 4;
                    break;
                case 3:
                    hours = 8;
                    break;
                case 4:
                    hours = 12;
                    break;
                case 5:
                    hours = 24;
                    break;
            }
            historyValue.setText(getResources().getQuantityString(R.plurals.x_hours, hours, hours));
        }
    }

    private void updateExtendedMultiplierValue(int multiplier) {
        if (extendedMultiplierValue != null) {
            extendedMultiplierValue
                    .setText(getString(R.string.feed_chef_pantry_extended_multiplier_format, multiplier));
        }
    }

    private void updateMaxPostsValue(int limit) {
        if (maxPostsValue != null) {
            if (limit <= 0) {
                maxPostsValue.setText(R.string.feed_chef_pantry_max_posts_unlimited);
            } else {
                maxPostsValue.setText(getString(R.string.feed_chef_pantry_max_posts_format, limit));
            }
        }
    }

    private int mapProgressToMaxPosts(int progress) {
        switch (progress) {
            case 1:
                return 100;
            case 2:
                return 200;
            case 3:
                return 500;
            case 4:
                return 1000;
            case 5:
                return 2000;
            case 6:
                return 5000;
            case 7:
                return 10000;
            default:
                return 0;
        }
    }

    private int mapMaxPostsToProgress(int limit) {
        if (limit <= 0)
            return 0;
        if (limit <= 100)
            return 1;
        if (limit <= 200)
            return 2;
        if (limit <= 500)
            return 3;
        if (limit <= 1000)
            return 4;
        if (limit <= 2000)
            return 5;
        if (limit <= 5000)
            return 6;
        return 7;
    }

    private void setupPantryListeners(View view) {
        if (scopeSpinner != null) {
            scopeSpinner.setOnItemSelectedListener(new android.widget.AdapterView.OnItemSelectedListener() {
                @Override
                public void onItemSelected(android.widget.AdapterView<?> parent, View view, int position, long id) {
                    String selected = (String) parent.getItemAtPosition(position);
                    if (currentRecipe.pantry == null)
                        currentRecipe.pantry = new FeedRecipe.PantryConfig();
                    currentRecipe.pantry.scope = selected;
                    if (listInputLayout != null) {
                        listInputLayout.setVisibility("list".equals(selected) ? View.VISIBLE : View.GONE);
                    }
                }

                @Override
                public void onNothingSelected(android.widget.AdapterView<?> parent) {
                }
            });
        }

        if (listSpinner != null) {
            listSpinner.setOnItemSelectedListener(new android.widget.AdapterView.OnItemSelectedListener() {

                @Override
                public void onItemSelected(android.widget.AdapterView<?> parent, View view, int position, long id) {
                    if (currentRecipe.pantry == null)
                        currentRecipe.pantry = new FeedRecipe.PantryConfig();
                    // Position 0 is "None" option
                    if (position == 0) {
                        currentRecipe.pantry.listId = null;
                    } else {
                        // Position - 1 because we added "None" as first item
                        int listIndex = position - 1;
                        if (listIndex >= 0 && listIndex < userLists.size()) {
                            currentRecipe.pantry.listId = userLists.get(listIndex).id;
                        }
                    }
                }

                @Override
                public void onNothingSelected(android.widget.AdapterView<?> parent) {
                }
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
                if (currentRecipe.pantry == null)
                    currentRecipe.pantry = new FeedRecipe.PantryConfig();
                if (currentRecipe.pantry.networkReach == null)
                    currentRecipe.pantry.networkReach = new FeedRecipe.NetworkReachConfig();
                currentRecipe.pantry.networkReach.enabled = isChecked;
                if (networkReachControls != null) {
                    networkReachControls.setVisibility(isChecked ? View.VISIBLE : View.GONE);
                }
                if (networkReachStatus != null) {
                    networkReachStatus.setVisibility(isChecked ? View.VISIBLE : View.GONE);
                }
            });
        }

        if (networkReachSlider != null) {
            networkReachSlider.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
                @Override
                public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                    updateNetworkReachValue(progress);
                    if (currentRecipe.pantry == null)
                        currentRecipe.pantry = new FeedRecipe.PantryConfig();
                    if (currentRecipe.pantry.networkReach == null)
                        currentRecipe.pantry.networkReach = new FeedRecipe.NetworkReachConfig();
                    if (progress == 5) {
                        currentRecipe.pantry.networkReach.maxDegrees = null;
                    } else {
                        currentRecipe.pantry.networkReach.maxDegrees = progress + 1;
                    }
                }

                @Override
                public void onStartTrackingTouch(SeekBar seekBar) {
                }

                @Override
                public void onStopTrackingTouch(SeekBar seekBar) {
                }
            });
        }

        if (networkReachIncludeUnknownRow != null)

        {
            networkReachIncludeUnknownRow.setOnClickListener(l -> {
                if (networkReachIncludeUnknownSwitch != null) {
                    networkReachIncludeUnknownSwitch.setChecked(!networkReachIncludeUnknownSwitch.isChecked());
                }
            });
        }
        if (networkReachIncludeUnknownSwitch != null) {
            networkReachIncludeUnknownSwitch.setOnCheckedChangeListener((buttonView, isChecked) -> {
                if (currentRecipe.pantry == null)
                    currentRecipe.pantry = new FeedRecipe.PantryConfig();
                if (currentRecipe.pantry.networkReach == null)
                    currentRecipe.pantry.networkReach = new FeedRecipe.NetworkReachConfig();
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
                if (currentRecipe.diet == null)
                    currentRecipe.diet = new FeedRecipe.DietConfig();
                if (currentRecipe.diet.hardFilters == null)
                    currentRecipe.diet.hardFilters = new FeedRecipe.DietConfig.HardFilters();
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
                if (currentRecipe.diet == null)
                    currentRecipe.diet = new FeedRecipe.DietConfig();
                if (currentRecipe.diet.hardFilters == null)
                    currentRecipe.diet.hardFilters = new FeedRecipe.DietConfig.HardFilters();
                currentRecipe.diet.hardFilters.noSensitiveMedia = isChecked;
            });
        }

        if (lengthSlider != null) {
            lengthSlider.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
                @Override
                public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                    if (currentRecipe.diet == null)
                        currentRecipe.diet = new FeedRecipe.DietConfig();
                    if (currentRecipe.diet.hardFilters == null)
                        currentRecipe.diet.hardFilters = new FeedRecipe.DietConfig.HardFilters();
                    currentRecipe.diet.hardFilters.minContentLength = progress;
                }

                @Override
                public void onStartTrackingTouch(SeekBar seekBar) {
                }

                @Override
                public void onStopTrackingTouch(SeekBar seekBar) {
                }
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
                if (currentRecipe.diet == null)
                    currentRecipe.diet = new FeedRecipe.DietConfig();
                if (currentRecipe.diet.hardFilters == null)
                    currentRecipe.diet.hardFilters = new FeedRecipe.DietConfig.HardFilters();
                currentRecipe.diet.hardFilters.positiveOnly = isChecked;
            });
        }
    }

    private void setupKitchenListeners(View view) {
        if (sortGroup != null) {
            sortGroup.setOnCheckedChangeListener((group, checkedId) -> {
                if (currentRecipe.kitchen == null)
                    currentRecipe.kitchen = new FeedRecipe.KitchenConfig();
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

                @Override
                public void onStartTrackingTouch(SeekBar seekBar) {
                }

                @Override
                public void onStopTrackingTouch(SeekBar seekBar) {
                }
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

        // Cohort Normalization
        if (cohortRow != null) {
            cohortRow.setOnClickListener(l -> {
                if (cohortSwitch != null) {
                    cohortSwitch.setChecked(!cohortSwitch.isChecked());
                }
            });
        }
        if (cohortSwitch != null) {
            cohortSwitch.setOnCheckedChangeListener((buttonView, isChecked) -> updateCohortModifier(isChecked));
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

            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                if (similaritySwitch != null && similaritySwitch.isChecked())
                    updateSimilarityModifier(true);
            }

            @Override
            public void onStartTrackingTouch(SeekBar seekBar) {
            }

            @Override
            public void onStopTrackingTouch(SeekBar seekBar) {
            }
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
                    if (similaritySwitch != null && similaritySwitch.isChecked())
                        updateSimilarityModifier(true);
                }

                @Override
                public void onNothingSelected(android.widget.AdapterView<?> parent) {
                }
            });
        }

        // Diversity
        if (diversityRow != null)

        {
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
                if (diversitySwitch != null && diversitySwitch.isChecked())
                    updateDiversityModifier(true);
            });
        }

        if (diversityMaxSlider != null) {
            diversityMaxSlider.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
                @Override
                public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                    if (diversitySwitch != null && diversitySwitch.isChecked())
                        updateDiversityModifier(true);
                }

                @Override
                public void onStartTrackingTouch(SeekBar seekBar) {
                }

                @Override
                public void onStopTrackingTouch(SeekBar seekBar) {
                }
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
                        String text = String.format(getString(R.string.feed_chef_sentiment_boost_value),
                                boostValue * 100);
                        sentimentBoostValue.setText(text);
                        sentimentBoostValue
                                .setContentDescription(getString(R.string.feed_chef_sentiment_boost_value_desc, text));
                    }
                    if (sentimentBoostSwitch != null && sentimentBoostSwitch.isChecked()) {
                        updateSentimentBoostModifier(true);
                    }
                }

                @Override
                public void onStartTrackingTouch(SeekBar seekBar) {
                }

                @Override
                public void onStopTrackingTouch(SeekBar seekBar) {
                }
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

                // Initialize sliders with default values if they haven't been set yet
                if (isChecked) {
                    if (trendingGrowthThresholdSlider != null && trendingGrowthThresholdSlider.getProgress() == 0) {
                        trendingGrowthThresholdSlider.setProgress(30); // Default: 30%
                        if (trendingGrowthThresholdValue != null) {
                            String text = String.format("%.0f%%", 30.0);
                            trendingGrowthThresholdValue.setText(text);
                        }
                    }
                }

                updateTrendingModifier(isChecked);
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
                        trendingGrowthThresholdValue.setContentDescription(
                                getString(R.string.feed_chef_trending_growth_threshold_value_desc, text));
                    }
                    if (trendingSwitch != null && trendingSwitch.isChecked()) {
                        updateTrendingModifier(true);
                    }
                }

                @Override
                public void onStartTrackingTouch(SeekBar seekBar) {
                }

                @Override
                public void onStopTrackingTouch(SeekBar seekBar) {
                }
            });
        }
    }

    /**
     * Shares the current recipe as a deep link URL.
     * Encodes the recipe JSON as Base64 and creates a moshidon://feedchef link.
     */
    private void shareRecipe() {
        if (getActivity() == null)
            return;

        try {
            // Convert recipe to JSON
            String json = MastodonAPIController.gson.toJson(currentRecipe);

            // Encode to Base64 URL Safe (no padding)
            String encoded = Base64.encodeToString(
                    json.getBytes(StandardCharsets.UTF_8),
                    Base64.URL_SAFE | Base64.NO_WRAP | Base64.NO_PADDING);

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
                    : getString(R.string.create_recipe);

            String shareText = String.format(
                    getString(R.string.feed_chef_share_text),
                    recipeName,
                    shareUri.toString());

            shareIntent.putExtra(Intent.EXTRA_TEXT, shareText);
            shareIntent.putExtra(Intent.EXTRA_SUBJECT,
                    String.format(getString(R.string.feed_chef_share_subject), recipeName));

            // Start share chooser
            Intent chooser = Intent.createChooser(
                    shareIntent,
                    getString(R.string.share_toot_title) // Reuse existing string or create new one
            );

            if (shareIntent.resolveActivity(getActivity().getPackageManager()) != null) {
                startActivity(chooser);
            } else {
                // Fallback: copy to clipboard
                android.content.ClipboardManager clipboard = (android.content.ClipboardManager) getActivity()
                        .getSystemService(android.content.Context.CLIPBOARD_SERVICE);
                android.content.ClipData clip = android.content.ClipData.newPlainText(
                        "Feed Recipe Link",
                        shareText);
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
        if (currentRecipe.meta == null)
            currentRecipe.meta = new FeedRecipe.RecipeMeta();
        String nameText = nameInput != null ? nameInput.getText().toString() : null;
        if (nameText != null && !nameText.trim().isEmpty()) {
            currentRecipe.meta.name = nameText.trim();
        }

        // Sync pantry chips
        if (currentRecipe.pantry == null)
            currentRecipe.pantry = new FeedRecipe.PantryConfig();
        if (pantryHashtagsInclude != null) {
            pantryHashtagsInclude.chipifyAllUnterminatedTokens();
            currentRecipe.pantry.hashtagsInclude = pantryHashtagsInclude.getChipValues();
        }
        if (pantryHashtagsExclude != null) {
            pantryHashtagsExclude.chipifyAllUnterminatedTokens();
            currentRecipe.pantry.hashtagsExclude = pantryHashtagsExclude.getChipValues();
        }

        // Sync diet chips
        if (currentRecipe.diet == null)
            currentRecipe.diet = new FeedRecipe.DietConfig();
        if (dietKeywordsBlocklist != null) {
            dietKeywordsBlocklist.chipifyAllUnterminatedTokens();
            currentRecipe.diet.keywordBlocklist = dietKeywordsBlocklist.getChipValues();
        }

        // Note: Other fields (scope, switches, sliders, etc.) are already synced
        // in real-time through their listeners in setupListeners()
    }

    private void updateUIFromRecipe() {
        if (currentRecipe == null)
            return;

        if (currentRecipe.meta != null && currentRecipe.meta.name != null && nameInput != null) {
            nameInput.setText(currentRecipe.meta.name);
        }

        // Update icon
        updateIconDisplay();

        // Populate hashtags and keywords (only if views exist)
        if (currentRecipe.pantry != null) {
            if (pantryHashtagsInclude != null) {
                setTagListContent(pantryHashtagsInclude, currentRecipe.pantry.hashtagsInclude);
            }
            if (pantryHashtagsExclude != null) {
                setTagListContent(pantryHashtagsExclude, currentRecipe.pantry.hashtagsExclude);
            }

            // Sincroniza o Spinner de listas se o scope for "list"
            if ("list".equals(currentRecipe.pantry.scope) && listSpinner != null) {
                syncListSpinnerFromRecipe();
            }

            // Sync new extended fetch settings
            if (extendedMultiplierSlider != null) {
                int multiplier = currentRecipe.pantry.extendedFetchMultiplier > 0
                        ? currentRecipe.pantry.extendedFetchMultiplier
                        : 4;
                extendedMultiplierSlider.setProgress(multiplier);
                updateExtendedMultiplierValue(multiplier);
            }
            if (maxPostsSlider != null) {
                int progress = mapMaxPostsToProgress(currentRecipe.pantry.maxExtendedPosts);
                maxPostsSlider.setProgress(progress);
                updateMaxPostsValue(currentRecipe.pantry.maxExtendedPosts);
            }

            // Sync Include Trends switch
            if (includeTrendsSwitch != null) {
                includeTrendsSwitch.setChecked(currentRecipe.pantry.includeServerTrends);
                includeTrendsSwitch.setEnabled(true);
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
                networkReachControls
                        .setVisibility(currentRecipe.pantry.networkReach.enabled ? View.VISIBLE : View.GONE);
            }
            if (networkReachStatus != null) {
                networkReachStatus.setVisibility(currentRecipe.pantry.networkReach.enabled ? View.VISIBLE : View.GONE);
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
                    } else if ("cohort_normalization".equals(mod.type)) {
                        if (cohortSwitch != null) {
                            cohortSwitch.setChecked(true);
                        }
                    } else if ("similarity_cluster".equals(mod.type)) {
                        if (similaritySwitch != null) {
                            similaritySwitch.setChecked(true);
                        }
                        if (similarityControls != null) {
                            similarityControls.setVisibility(View.VISIBLE);
                        }
                        if (similarityThresholdSlider != null && mod.similarityThreshold != null) {
                            similarityThresholdSlider.setProgress((int) (mod.similarityThreshold * 100));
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
                            sentimentBoostSlider.setProgress((int) (mod.sentimentBoost * 100));
                            if (sentimentBoostValue != null) {
                                String text = String.format(getString(R.string.feed_chef_sentiment_boost_value),
                                        mod.sentimentBoost * 100);
                                sentimentBoostValue.setText(text);
                                sentimentBoostValue.setContentDescription(
                                        getString(R.string.feed_chef_sentiment_boost_value_desc, text));
                            }
                        }
                    } else if ("trending".equals(mod.type)) {
                        if (trendingSwitch != null) {
                            trendingSwitch.setChecked(true);
                        }
                        if (trendingControls != null) {
                            trendingControls.setVisibility(View.VISIBLE);
                        }
                        // Note: timeWindowHours is deprecated - new system uses exponential decay with
                        // 12h half-life
                        // We ignore this field for backward compatibility with old recipes
                        if (trendingGrowthThresholdSlider != null && mod.growthThreshold != null) {
                            trendingGrowthThresholdSlider.setProgress((int) (mod.growthThreshold * 100));
                            if (trendingGrowthThresholdValue != null) {
                                String text = String.format("%.0f%%", mod.growthThreshold * 100);
                                trendingGrowthThresholdValue.setText(text);
                                trendingGrowthThresholdValue.setContentDescription(
                                        getString(R.string.feed_chef_trending_growth_threshold_value_desc, text));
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
        if (progress == 0)
            text = getString(R.string.feed_chef_heat_off);
        else if (progress < 25)
            text = getString(R.string.feed_chef_heat_cool);
        else if (progress < 50)
            text = getString(R.string.feed_chef_heat_warm);
        else if (progress < 75)
            text = getString(R.string.feed_chef_heat_hot);
        else
            text = getString(R.string.feed_chef_heat_fire);

        heatLabel.setText(text);
        heatLabel.setContentDescription(getString(R.string.feed_chef_heat_value_desc, text));
    }

    private void updateHeatModifier(int progress) {
        updateModifier("heat", mod -> mod.percentileThreshold = progress);
    }

    private void updateFreshnessModifier(boolean enabled) {
        if (enabled) {
            updateModifier("freshness", mod -> {
                // Smart Decay: Adapt freshness decay to match the time window
                // If user requests 12h window, decay should be at least 12h (or 1.5x for
                // gentler decay)
                // This prevents "killing" the second half of the list before it can compete
                int fetchHours = 0;
                if (currentRecipe.pantry != null) {
                    fetchHours = currentRecipe.pantry.fetchHoursBack;
                }

                // Calculate smart decay: use fetchHours * 60 (convert to minutes)
                // If fetchHours is 0 (default), use 360 minutes (6h) as fallback
                // Using 1.5x multiplier (fetchHours * 90) for gentler decay that preserves
                // older posts
                int smartDecayMinutes = (fetchHours > 0) ? (fetchHours * 90) : 360;

                mod.decayMinutes = smartDecayMinutes;

                if (BuildConfig.DEBUG) {
                    Log.d("FeedChef", String.format(
                            "Smart Decay: Adjusted freshness to %d minutes (%.1f hours) based on window of %d hours",
                            smartDecayMinutes, smartDecayMinutes / 60.0, fetchHours));
                }
            });
        } else {
            removeModifier("freshness");
        }
    }

    private void updateCohortModifier(boolean enabled) {
        if (enabled) {
            updateModifier("cohort_normalization", mod -> {
                mod.cohortNormalization = true;
                // We can add strength parameter here later if needed
                // mod.normalizationStrength = 1.0;
            });
        } else {
            removeModifier("cohort_normalization");
        }
    }

    private void updateSimilarityModifier(boolean enabled) {
        if (enabled) {
            updateModifier("similarity_cluster", mod -> {
                mod.similarityThreshold = similarityThresholdSlider.getProgress() / 100.0;
                mod.maxPerCluster = maxClusterSlider.getProgress();

                int pos = clusterStrategySpinner.getSelectedItemPosition();
                String[] strategies = new String[] { "best_score", "most_recent", "centroid" };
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
                if (diversityAuthorCheck.isChecked())
                    mod.diversityDimensions.add("author");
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
                // Note: timeWindowHours is deprecated - new system uses exponential decay with
                // 12h half-life
                // We don't set it anymore, but keep it null for backward compatibility
                mod.timeWindowHours = null;

                // growthThreshold: 0.0-1.0
                // Use default value (0.3 = 30%) if slider is not initialized or has invalid
                // value
                int thresholdProgress = (trendingGrowthThresholdSlider != null
                        && trendingGrowthThresholdSlider.getProgress() > 0)
                                ? trendingGrowthThresholdSlider.getProgress()
                                : 30; // Default: 30%
                mod.growthThreshold = thresholdProgress / 100.0;
            });
        } else {
            removeModifier("trending");
        }
    }

    private void updateModifier(String type, java.util.function.Consumer<FeedRecipe.KitchenConfig.Modifier> updater) {
        if (currentRecipe.kitchen == null)
            currentRecipe.kitchen = new FeedRecipe.KitchenConfig();
        if (currentRecipe.kitchen.modifiers == null)
            currentRecipe.kitchen.modifiers = new ArrayList<>();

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
        String[] strategies = new String[] { "best_score", "most_recent", "centroid" };
        for (int i = 0; i < strategies.length; i++) {
            if (strategies[i].equals(value)) {
                spinner.setSelection(i);
                return;
            }
        }
    }

    private boolean setTagListContent(NachoTextView editText, @Nullable List<String> tags) {
        if (tags == null || tags.isEmpty())
            return false;
        editText.setText(tags);
        editText.chipifyAllUnterminatedTokens();
        return true;
    }

    private NachoTextView prepareChipTextView(NachoTextView nacho) {
        nacho.setChipTerminators(
                Map.of(
                        ',', BEHAVIOR_CHIPIFY_ALL,
                        '\n', BEHAVIOR_CHIPIFY_ALL,
                        ' ', BEHAVIOR_CHIPIFY_ALL,
                        ';', BEHAVIOR_CHIPIFY_ALL));
        nacho.enableEditChipOnTouch(true, true);
        nacho.setOnFocusChangeListener((v, hasFocus) -> nacho.chipifyAllUnterminatedTokens());
        return nacho;
    }

    /**
     * Carrega as listas do usuário da API
     */
    private void loadUserLists() {
        if (accountID == null || accountID.isEmpty()) {
            Log.w("FeedChef", "Cannot load lists: accountID is null or empty");
            return;
        }

        new GetLists()
                .setCallback(new Callback<>() {
                    @Override
                    public void onSuccess(List<FollowList> lists) {
                        if (getActivity() == null)
                            return;
                        userLists.clear();
                        userLists.addAll(lists);
                        // Atualiza o Spinner se já foi criado
                        if (listSpinner != null) {
                            setupListSpinner();
                        }
                    }

                    @Override
                    public void onError(ErrorResponse error) {
                        Log.e("FeedChef", "Error loading lists: " + error);
                        if (getActivity() != null) {
                            error.showToast(getActivity());
                        }
                    }
                })
                .exec(accountID);
    }

    /**
     * Configura o Spinner de listas com as listas do usuário
     */
    private void setupListSpinner() {
        if (listSpinner == null || getActivity() == null)
            return;

        // Cria lista de nomes de listas, começando com "None" (nenhuma lista)
        List<String> listNames = new ArrayList<>();
        listNames.add(getString(R.string.none)); // Adiciona opção "None" (nenhuma lista)

        for (FollowList list : userLists) {
            listNames.add(list.title);
        }

        // Cria adapter
        listSpinnerAdapter = new ArrayAdapter<>(
                getActivity(),
                R.layout.item_spinner,
                listNames);
        listSpinnerAdapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        listSpinner.setAdapter(listSpinnerAdapter);

        // Configura label do Spinner
        if (listInputLayout != null) {
            listInputLayout.setHint(getString(R.string.list_name));
            ViewGroup.MarginLayoutParams labelParams = (ViewGroup.MarginLayoutParams) listInputLayout.getLabel()
                    .getLayoutParams();
            labelParams.setMarginStart(
                    labelParams.getMarginStart() + (int) (16 * getResources().getDisplayMetrics().density));
        }

        // Sincroniza com receita existente
        syncListSpinnerFromRecipe();
    }

    /**
     * Sincroniza o Spinner de listas com a receita atual
     */
    private void syncListSpinnerFromRecipe() {
        if (listSpinner == null || listSpinnerAdapter == null)
            return;

        String currentListId = null;
        if (currentRecipe != null && currentRecipe.pantry != null) {
            currentListId = currentRecipe.pantry.listId;
        }

        // Se não há listId, seleciona "None" (posição 0)
        if (currentListId == null || currentListId.isEmpty()) {
            listSpinner.setSelection(0);
            return;
        }

        // Procura a lista correspondente
        for (int i = 0; i < userLists.size(); i++) {
            if (userLists.get(i).id.equals(currentListId)) {
                // Posição + 1 porque "None" está na posição 0
                listSpinner.setSelection(i + 1);
                return;
            }
        }

        // Se não encontrou, seleciona "None"
        listSpinner.setSelection(0);
    }
}
