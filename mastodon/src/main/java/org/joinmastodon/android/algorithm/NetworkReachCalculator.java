package org.joinmastodon.android.algorithm;

import android.util.Log;

import org.joinmastodon.android.api.requests.accounts.GetAccountFollowing;
import org.joinmastodon.android.model.Account;
import org.joinmastodon.android.model.FeedRecipe;
import org.joinmastodon.android.model.HeaderPaginationList;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import me.grishka.appkit.api.Callback;
import me.grishka.appkit.api.ErrorResponse;

public class NetworkReachCalculator {
    private static final String TAG = "NetworkReachCalc";
    private final String myAccountID;
    private final NetworkReachCache cache;
    private final Map<String, Integer> degreesCache = new ConcurrentHashMap<>();

    public NetworkReachCalculator(String accountID) {
        this.myAccountID = accountID;
        this.cache = new NetworkReachCache(accountID);
        degreesCache.put(myAccountID, 0);
    }

    public int calculateDegrees(String targetAccountID, int maxSearchDepth) {
        if (targetAccountID == null) return -1;
        if (targetAccountID.equals(myAccountID)) return 0;
        if (degreesCache.containsKey(targetAccountID)) {
            return degreesCache.get(targetAccountID);
        }

        int degree = cache.getDegree(myAccountID, targetAccountID, maxSearchDepth);
        
        if (degree != -1) {
            degreesCache.put(targetAccountID, degree);
        }
        
        return degree;
    }

    public void preloadFirstDegree() {
        // Check if we have any following data
        List<String> following = cache.getFollowing(myAccountID);
        if (following.isEmpty()) {
            Log.d(TAG, "Cache empty, fetching first degree connections...");
            fetchFollowing(null, 0);
        } else {
             Log.d(TAG, "Cache hit for first degree connections (" + following.size() + ")");
        }
    }
    
    private void fetchFollowing(String maxId, int pageCount) {
        if (pageCount > 20) { // Safety limit: ~1600 accounts
            Log.w(TAG, "Reached page limit for fetching following");
            return;
        }
        
        new GetAccountFollowing(myAccountID, maxId, 80).setCallback(new Callback<HeaderPaginationList<Account>>() {
            @Override
            public void onSuccess(HeaderPaginationList<Account> result) {
                if (result == null || result.isEmpty()) return;
                
                List<String> ids = new ArrayList<>();
                for (Account a : result) {
                    ids.add(a.id);
                }
                // Update DB
                cache.updateFollowing(myAccountID, ids);
                Log.d(TAG, "Fetched and cached " + ids.size() + " following accounts");
                
                // Fetch next page
                String nextMaxId = result.getNextPageMaxID();
                if (nextMaxId != null) {
                    fetchFollowing(nextMaxId, pageCount + 1);
                }
            }

            @Override
            public void onError(ErrorResponse error) {
                Log.e(TAG, "Error fetching following: " + error);
            }
        }).exec(myAccountID);
    }
}

