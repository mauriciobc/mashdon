package org.joinmastodon.android.algorithm;

import org.joinmastodon.android.api.CacheController;
import org.joinmastodon.android.api.session.AccountSessionManager;

import java.util.List;

public class NetworkReachCache {
    private final String accountID;
    private final CacheController cacheController;

    public NetworkReachCache(String accountID) {
        this.accountID = accountID;
        this.cacheController = AccountSessionManager.get(accountID).getCacheController();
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

