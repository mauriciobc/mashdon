package org.joinmastodon.android.algorithm;

import org.joinmastodon.android.api.CacheController;
import org.joinmastodon.android.api.session.AccountSession;
import org.joinmastodon.android.api.session.AccountSessionManager;

import java.util.List;

public class NetworkReachCache {
    private final String accountID;
    private final CacheController cacheController;

    public NetworkReachCache(String accountID) {
        // Validate accountID
        if (accountID == null || accountID.trim().isEmpty()) {
            throw new IllegalArgumentException("accountID cannot be null or empty");
        }
        
        // Get account session with explicit null check
        AccountSession session = AccountSessionManager.getInstance().tryGetAccount(accountID);
        if (session == null) {
            throw new IllegalStateException("Account session not found for accountID: " + accountID);
        }
        
        // Get cache controller with explicit null check (defensive programming)
        CacheController controller = session.getCacheController();
        if (controller == null) {
            throw new IllegalStateException("CacheController is null for accountID: " + accountID);
        }
        
        this.accountID = accountID;
        this.cacheController = controller;
    }

    public void updateFollowing(String followerId, List<String> followingIds) {
        cacheController.updateFollowGraph(followerId, followingIds);
    }

    public List<String> getFollowing(String followerId) {
        return cacheController.getFollowingSync(followerId);
    }

    public int getDegree(String sourceId, String targetId, int maxDegree) {
        return cacheController.getDegreeSync(sourceId, targetId, maxDegree);
    }
}

