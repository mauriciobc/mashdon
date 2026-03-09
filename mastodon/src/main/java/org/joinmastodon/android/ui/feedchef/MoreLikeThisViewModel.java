package org.joinmastodon.android.ui.feedchef;

import android.app.Activity;

import androidx.annotation.NonNull;

import org.joinmastodon.android.algorithm.FeedEngineFactory;
import org.joinmastodon.android.algorithm.FeedEngineImpl;
import org.joinmastodon.android.model.Status;

import java.util.Collections;
import java.util.List;

/**
 * ViewModel for the "More like this" timeline. Holds loading state and results;
 * callbacks from FeedEngineImpl run on main thread, so setValue is safe.
 */
public class MoreLikeThisViewModel {

    private final String accountID;
    private final SimpleLiveData<List<Status>> relatedPosts = new SimpleLiveData<>();
    private final SimpleLiveData<Boolean> loading = new SimpleLiveData<>(false);
    private final SimpleLiveData<String> error = new SimpleLiveData<>();

    public MoreLikeThisViewModel(String accountID) {
        this.accountID = accountID;
    }

    public SimpleLiveData<List<Status>> getRelatedPosts() {
        return relatedPosts;
    }

    public SimpleLiveData<Boolean> getLoading() {
        return loading;
    }

    public SimpleLiveData<String> getError() {
        return error;
    }

    /**
     * Fetches related posts for the given status. Activity is used only to post
     * callbacks on the main thread; do not hold a reference to it.
     */
    public void loadRelatedPosts(@NonNull Status status, Activity activity) {
        if (activity == null) return;
        loading.setValue(true);
        error.setValue(null);

        var engine = FeedEngineFactory.getOrCreate(accountID);
        if (!(engine instanceof FeedEngineImpl)) {
            loading.setValue(false);
            error.setValue("Unsupported feed engine");
            return;
        }

        ((FeedEngineImpl) engine).fetchRelatedPostsForStatus(
                status,
                Collections.emptyList(),
                activity,
                results -> {
                    relatedPosts.setValue(results != null ? results : Collections.emptyList());
                    loading.setValue(false);
                },
                e -> {
                    error.setValue(e != null ? e.getMessage() : "Unknown error");
                    relatedPosts.setValue(Collections.emptyList());
                    loading.setValue(false);
                });
    }
}
