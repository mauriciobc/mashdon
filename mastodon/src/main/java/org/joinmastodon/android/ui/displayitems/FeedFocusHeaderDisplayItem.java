package org.joinmastodon.android.ui.displayitems;

import android.app.Activity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import org.joinmastodon.android.R;
import org.joinmastodon.android.fragments.BaseStatusListFragment;
import org.joinmastodon.android.ui.utils.UiUtils;

import java.util.List;

import me.grishka.appkit.utils.V;

/**
 * Display item for the "More Like This" focus header.
 * Shows active keywords/hashtags and allows clearing the focus.
 * This is now a scrollable item in the RecyclerView instead of a fixed header.
 */
public class FeedFocusHeaderDisplayItem extends StatusDisplayItem {

    public final List<String> chips;

    public FeedFocusHeaderDisplayItem(BaseStatusListFragment<?> parentFragment, List<String> chips) {
        super("feed_focus_header", parentFragment);
        this.chips = chips;
    }

    @Override
    public Type getType() {
        return Type.FEED_FOCUS_HEADER;
    }

    public static class Holder extends StatusDisplayItem.Holder<FeedFocusHeaderDisplayItem> {
        private final TextView focusLabel;
        private final LinearLayout focusKeywordsContainer;
        private final ImageView clearButton;

        public Holder(Activity activity, ViewGroup parent) {
            super(activity, R.layout.item_feed_focus_header, parent);
            focusLabel = findViewById(R.id.focus_label);
            focusKeywordsContainer = findViewById(R.id.focus_keywords_container);
            clearButton = findViewById(R.id.clear_focus_btn);
        }

        @Override
        public void onBind(FeedFocusHeaderDisplayItem item) {
            focusLabel.setText(R.string.feed_chef_more_like_this_active);

            clearButton.setOnClickListener(v -> {
                if (item.parentFragment instanceof MoreLikeThisHandler handler) {
                    handler.onClearMoreLikeThis();
                    Toast.makeText(item.parentFragment.getContext(), R.string.feed_chef_clear_focus,
                            Toast.LENGTH_SHORT).show();
                }
            });

            bindKeywords();
        }

        private void bindKeywords() {
            focusKeywordsContainer.removeAllViews();

            if (item.chips != null && !item.chips.isEmpty()) {
                for (String keyword : item.chips) {
                    TextView chip = createKeywordChip(keyword);
                    focusKeywordsContainer.addView(chip);
                }
            }
        }

        private TextView createKeywordChip(String keyword) {
            TextView chip = new TextView(item.parentFragment.getContext());
            chip.setText(keyword);
            chip.setTextSize(12);
            // Use primary color for text
            chip.setTextColor(
                    UiUtils.getThemeColor(item.parentFragment.getContext(), R.attr.colorM3OnSecondaryContainer));
            // Use secondary container for background
            chip.setBackgroundResource(R.drawable.bg_filter_chip);
            chip.getBackground()
                    .setTint(UiUtils.getThemeColor(item.parentFragment.getContext(), R.attr.colorM3SecondaryContainer));

            chip.setPadding(V.dp(12), V.dp(6), V.dp(12), V.dp(6));
            chip.setSingleLine(true);

            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT);
            lp.setMarginEnd(V.dp(8));
            chip.setLayoutParams(lp);

            return chip;
        }
    }
}
