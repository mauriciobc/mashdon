package org.joinmastodon.android.ui.sheets;

import android.content.Context;
import android.graphics.drawable.ColorDrawable;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout;

import org.joinmastodon.android.R;
import org.joinmastodon.android.algorithm.FeedEngine;
import org.joinmastodon.android.algorithm.FeedEngineImpl;
import org.joinmastodon.android.model.FeedRecipe;
import org.joinmastodon.android.model.Status;
import org.joinmastodon.android.ui.utils.UiUtils;

import java.util.ArrayList;
import java.util.List;

import me.grishka.appkit.views.BottomSheet;

public class FeedChefPreviewSheet extends BottomSheet implements SwipeRefreshLayout.OnRefreshListener {

    private final FeedRecipe recipe;
    private final String accountID;
    private final FeedEngine engine;
    private RecyclerView previewRecycler;
    private PreviewAdapter adapter;
    private TextView subtitle;
    private ProgressBar loadingProgress;
    private SwipeRefreshLayout swipeRefreshLayout;

    public FeedChefPreviewSheet(@NonNull Context context, FeedRecipe recipe, String accountID) {
        super(context);
        this.recipe = recipe;
        this.accountID = accountID;
        FeedEngineImpl engineImpl = new FeedEngineImpl(accountID);
        this.engine = engineImpl;
        engineImpl.initPreload();

        View content = context.getSystemService(LayoutInflater.class).inflate(R.layout.sheet_feed_chef_preview, null);
        setContentView(content);
        
        setNavigationBarBackground(new ColorDrawable(UiUtils.alphaBlendColors(UiUtils.getThemeColor(context, R.attr.colorM3Surface),
				UiUtils.getThemeColor(context, R.attr.colorM3Primary), 0.05f)), !UiUtils.isDarkTheme());

        previewRecycler = findViewById(R.id.preview_recycler);
        subtitle = findViewById(R.id.subtitle);
        loadingProgress = findViewById(R.id.loading_progress);
        swipeRefreshLayout = findViewById(R.id.swipe_refresh_layout);
        Button closeButton = findViewById(R.id.close);
        
        if (previewRecycler == null || subtitle == null || loadingProgress == null || swipeRefreshLayout == null || closeButton == null) {
            throw new IllegalStateException("Required views not found in layout");
        }

        closeButton.setOnClickListener(v -> dismiss());
        swipeRefreshLayout.setOnRefreshListener(this);

        setupRecycler();
        showLoading();
        loadPreview();
    }

    private void setupRecycler() {
        previewRecycler.setLayoutManager(new LinearLayoutManager(getContext()));
        adapter = new PreviewAdapter();
        previewRecycler.setAdapter(adapter);
    }

    private void showLoading() {
        if (loadingProgress != null) {
            loadingProgress.setVisibility(View.VISIBLE);
        }
        if (previewRecycler != null) {
            previewRecycler.setVisibility(View.GONE);
        }
    }

    private void hideLoading() {
        if (loadingProgress != null) {
            loadingProgress.setVisibility(View.GONE);
        }
        if (previewRecycler != null) {
            previewRecycler.setVisibility(View.VISIBLE);
        }
    }

    private void loadPreview() {
        subtitle.setText("Cooking your feed... (Pantry -> Diet -> Kitchen)");
        swipeRefreshLayout.setRefreshing(true);
        engine.processFeed(recipe, new FeedEngine.FeedEngineCallback() {
            @Override
            public void onStageComplete(FeedEngine.Stage stage, List<Status> intermediate) {
                if (subtitle != null) {
                    subtitle.post(() -> subtitle.setText("Cooking... Stage: " + stage.name()));
                }
            }

            @Override
            public void onComplete(List<Status> finalFeed) {
                if (subtitle != null && loadingProgress != null && previewRecycler != null) {
                    subtitle.post(() -> {
                        hideLoading();
                        swipeRefreshLayout.setRefreshing(false);
                        if (finalFeed.isEmpty()) {
                            subtitle.setText("No posts found matching your recipe.");
                        } else {
                            subtitle.setText("Found " + finalFeed.size() + " posts served hot!");
                        }
                        adapter.setItems(finalFeed);
                    });
                }
            }

            @Override
            public void onError(Exception e) {
                if (subtitle != null && loadingProgress != null) {
                    subtitle.post(() -> {
                        hideLoading();
                        swipeRefreshLayout.setRefreshing(false);
                        subtitle.setText("Error: " + e.getMessage());
                        Toast.makeText(getContext(), "Error processing feed", Toast.LENGTH_SHORT).show();
                    });
                }
            }
        });
    }
    
    @Override
    public void dismiss() {
        super.dismiss();
        engine.cancel();
    }

    @Override
    public void onRefresh() {
        loadPreview();
    }

    private static class PreviewAdapter extends RecyclerView.Adapter<PreviewAdapter.ViewHolder> {
        private List<Status> items = new ArrayList<>();

        public void setItems(List<Status> items) {
            this.items = items;
            notifyDataSetChanged();
        }

        @NonNull
        @Override
        public ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            View v = LayoutInflater.from(parent.getContext()).inflate(android.R.layout.simple_list_item_2, parent, false);
            return new ViewHolder(v);
        }

        @Override
        public void onBindViewHolder(@NonNull ViewHolder holder, int position) {
            Status s = items.get(position);
            Status content = s.reblog != null ? s.reblog : s;
            String name = (content.account != null) ? content.account.getDisplayName() : "Unknown";
            String username = (content.account != null) ? content.account.username : "";
            
            holder.text1.setText(name + " @" + username);
            String text = content.getStrippedText();
            holder.text2.setText(text != null ? text : "");
        }

        @Override
        public int getItemCount() {
            return items.size();
        }

        static class ViewHolder extends RecyclerView.ViewHolder {
            TextView text1, text2;
            public ViewHolder(View itemView) {
                super(itemView);
                text1 = itemView.findViewById(android.R.id.text1);
                text2 = itemView.findViewById(android.R.id.text2);
                text2.setMaxLines(3);
            }
        }
    }
}
