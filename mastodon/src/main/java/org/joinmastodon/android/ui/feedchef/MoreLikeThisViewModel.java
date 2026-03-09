package org.joinmastodon.android.ui.feedchef;

import android.os.Handler;
import android.os.Looper;

import androidx.annotation.NonNull;
import androidx.lifecycle.ViewModel;

import org.joinmastodon.android.algorithm.FeedEngineFactory;
import org.joinmastodon.android.algorithm.FeedEngineImpl;
import org.joinmastodon.android.model.Status;

import java.util.Collections;
import java.util.List;

/**
 * ViewModel for the "More like this" timeline. Holds loading state and results.
 * Callbacks from FeedEngineImpl run on a background thread; we post to main via Handler.
 */
public class MoreLikeThisViewModel extends ViewModel {

    private final String accountID;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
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
     * Fetches related posts for the given status. Results are delivered on the main thread
     * via LiveData observers; no Activity reference is held.
     */
    public void loadRelatedPosts(@NonNull Status status) {
        if (status == null) {
            loading.setValue(false);
            error.setValue("Missing status");
            return;
        }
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
                results -> mainHandler.post(() -> {
                    relatedPosts.setValue(results != null ? results : Collections.emptyList());
                    loading.setValue(false);
                }),
                e -> mainHandler.post(() -> {
                    error.setValue(e != null ? e.getMessage() : "Unknown error");
                    relatedPosts.setValue(Collections.emptyList());
                    loading.setValue(false);
                }));
    }
}
