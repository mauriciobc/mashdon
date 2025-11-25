package org.joinmastodon.android.algorithm;

import org.joinmastodon.android.model.Status;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;

public class ClusterSelector {
    public List<Status> selectDiversePosts(List<PostCluster> clusters, int maxPerCluster, String strategy) {
        List<Status> result = new ArrayList<>();
        
        if (clusters == null || clusters.isEmpty()) return result;
        
        // Create defensive copies of posts for each cluster to avoid mutating originals
        List<List<Status>> sortedPostsLists = new ArrayList<>();
        for (PostCluster cluster : clusters) {
            if (cluster == null || cluster.posts == null) {
                continue; // Skip invalid clusters
            }
            List<Status> postsCopy = new ArrayList<>(cluster.posts);
            sortClusterPosts(postsCopy, cluster, strategy);
            sortedPostsLists.add(postsCopy);
        }
        
        // Round-robin selection to ensure diversity
        boolean itemsRemaining = true;
        int round = 0;
        
        while (itemsRemaining && round < maxPerCluster) {
            itemsRemaining = false;
            for (List<Status> sortedPosts : sortedPostsLists) {
                if (round < sortedPosts.size()) {
                    result.add(sortedPosts.get(round));
                    itemsRemaining = true;
                }
            }
            round++;
        }
        
        return result;
    }
    
    private void sortClusterPosts(List<Status> posts, PostCluster cluster, String strategy) {
        Comparator<Status> comparator;
        
        switch (strategy != null ? strategy : "best_score") {
            case "most_recent":
                comparator = (s1, s2) -> {
                    if (s1.createdAt == null && s2.createdAt == null) return 0;
                    if (s1.createdAt == null) return 1;
                    if (s2.createdAt == null) return -1;
                    return s2.createdAt.compareTo(s1.createdAt); // Descending
                };
                break;
            case "centroid":
                // Fallback to best score but prioritize centroid later
                comparator = (s1, s2) -> Double.compare(getScore(s2), getScore(s1));
                break;
            case "best_score":
            default:
                comparator = (s1, s2) -> Double.compare(getScore(s2), getScore(s1)); // Descending
                break;
        }
        
        Collections.sort(posts, comparator);
        
        // If strategy is centroid, move centroid to top
        if ("centroid".equals(strategy) && cluster.centroid != null) {
            if (posts.remove(cluster.centroid)) {
                posts.add(0, cluster.centroid);
            }
        }
    }
    
    private double getScore(Status status) {
        Status content = status.reblog != null ? status.reblog : status;
        return (content.favouritesCount * 1.0) + (content.reblogsCount * 2.5) + (content.repliesCount * 1.5);
    }
}

