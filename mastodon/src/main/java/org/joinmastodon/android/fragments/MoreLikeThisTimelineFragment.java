package org.joinmastodon.android.fragments;

import android.app.Activity;
import android.net.Uri;
import android.os.Bundle;
import android.view.View;
import android.widget.Toast;

import org.joinmastodon.android.R;
import org.joinmastodon.android.api.session.AccountSessionManager;
import org.joinmastodon.android.model.FilterContext;
import org.joinmastodon.android.model.Status;
import org.joinmastodon.android.ui.feedchef.MoreLikeThisViewModel;
import org.joinmastodon.android.ui.feedchef.MoreLikeThisViewModelFactory;
import org.joinmastodon.android.ui.feedchef.SimpleLiveData;
import org.parceler.Parcels;

import java.util.Collections;

/**
 * Timeline that shows only posts related to a given status ("More like this").
 * Uses ViewModel to load related posts; does not implement MoreLikeThisHandler
 * (no "More like this" button on items in this timeline).
 */
public class MoreLikeThisTimelineFragment extends StatusListFragment {

    private MoreLikeThisViewModel viewModel;
    private Status sourceStatus;

    @Override
    public void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        if (getArguments() != null && getArguments().containsKey("status")) {
            sourceStatus = Parcels.unwrap(getArguments().getParcelable("status"));
        }
    }

    @Override
    public void onAttach(Activity activity) {
        super.onAttach(activity);
        String accountID = getArguments() != null ? getArguments().getString("account") : null;
        if (accountID != null) {
            viewModel = new MoreLikeThisViewModelFactory(accountID).create();
            setTitle(getString(R.string.feed_chef_more_like_this));
        }
    }

    @Override
    public void onViewCreated(View view, Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);
        if (viewModel == null) {
            onDataLoaded(Collections.emptyList(), false);
            return;
        }

        viewModel.getRelatedPosts().observe(list -> {
            if (list == null) return;
            if (getContext() == null || !isAdded()) return;
            AccountSessionManager.get(accountID).filterStatuses(list, getFilterContext());
            onDataLoaded(list, false);
            String err = viewModel.getError().getValue();
            if (err != null && list.isEmpty() && getContext() != null && isAdded()) {
                Toast.makeText(getContext(), err, Toast.LENGTH_SHORT).show();
            }
        });

        if (!loaded && !dataLoading) {
            loadData();
        }
    }

    @Override
    protected void onShown() {
        super.onShown();
        if (!loaded && !dataLoading) {
            loadData();
        }
    }

    @Override
    protected void doLoadData(int offset, int count) {
        if (viewModel == null || sourceStatus == null) {
            onDataLoaded(Collections.emptyList(), false);
            return;
        }
        Activity activity = getActivity();
        if (activity == null) {
            onDataLoaded(Collections.emptyList(), false);
            return;
        }
        viewModel.loadRelatedPosts(sourceStatus, activity);
    }

    @Override
    protected FilterContext getFilterContext() {
        return FilterContext.HOME;
    }

    @Override
    public Uri getWebUri(Uri.Builder base) {
        return null;
    }
}
