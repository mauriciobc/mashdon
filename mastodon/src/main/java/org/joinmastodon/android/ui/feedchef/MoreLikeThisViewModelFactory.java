package org.joinmastodon.android.ui.feedchef;

/**
 * Creates MoreLikeThisViewModel with accountID from fragment arguments.
 */
public class MoreLikeThisViewModelFactory {

    private final String accountID;

    public MoreLikeThisViewModelFactory(String accountID) {
        this.accountID = accountID;
    }

    public MoreLikeThisViewModel create() {
        return new MoreLikeThisViewModel(accountID);
    }
}
