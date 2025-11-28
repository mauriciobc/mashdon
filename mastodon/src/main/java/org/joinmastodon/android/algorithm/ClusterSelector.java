package org.joinmastodon.android.algorithm;

import org.joinmastodon.android.model.Status;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.PriorityQueue;

public class ClusterSelector {

    public enum Strategy {
        MOST_RECENT,
        BEST_SCORE,
        CENTROID_THEN_SCORE
    }

    /**
     * Selects diverse posts using a round-robin approach.
     * Uses a Scorer interface to avoid hardcoding engagement math.
     */
    public List<Status> selectDiversePosts(List<PostCluster> clusters, 
                                           int maxPerCluster, 
                                           Strategy strategy,
                                           Comparator<Status> scoreComparator) {
        
        List<Status> result = new ArrayList<>();
        if (clusters == null || clusters.isEmpty()) return result;

        // Validating inputs
        if (maxPerCluster <= 0) return result;
        Strategy strat = (strategy == null) ? Strategy.BEST_SCORE : strategy;

        // Prepare queues
        List<List<Status>> queues = new ArrayList<>(clusters.size());

        for (PostCluster cluster : clusters) {
            if (cluster == null || cluster.posts == null || cluster.posts.isEmpty()) continue;

            List<Status> selectedForCluster = new ArrayList<>();
            
            // 1. Handle Centroid First (Avoids O(N) remove later)
            if (strat == Strategy.CENTROID_THEN_SCORE && cluster.centroid != null) {
                // Optimization: We trust the data model. The centroid should be in the posts.
                // Skipping the O(N) contains() check to improve performance on large clusters.
                selectedForCluster.add(cluster.centroid);
            }

            // 2. Sort the rest (excluding centroid if already added)
            List<Status> candidates = new ArrayList<>(cluster.posts.size());
            for (Status s : cluster.posts) {
                // Identity check is faster than .equals() for this specific case
                if (strat == Strategy.CENTROID_THEN_SCORE && s == cluster.centroid) continue; 
                candidates.add(s);
            }

            Comparator<Status> comparator = resolveComparator(strat, scoreComparator);
            
            // Optimization: If candidates.size() >> maxPerCluster, use partial sort (Top-K)
            // We only need maxPerCluster items at most (minus 1 if centroid was added, but keep it simple)
            int k = maxPerCluster;
            
            if (candidates.size() > maxPerCluster * 2) { 
                selectedForCluster.addAll(getTopK(candidates, k, comparator));
            } else {
                candidates.sort(comparator);
                selectedForCluster.addAll(candidates);
            }
            
            queues.add(selectedForCluster);
        }

        // 3. Round Robin Selection
        int round = 0;
        boolean addedAny;
        do {
            addedAny = false;
            for (List<Status> queue : queues) {
                if (round < queue.size()) {
                    result.add(queue.get(round));
                    addedAny = true;
                }
            }
            round++;
        } while (addedAny && round < maxPerCluster);

        return result;
    }

    private Comparator<Status> resolveComparator(Strategy strategy, Comparator<Status> scoreComp) {
        switch (strategy) {
            case MOST_RECENT:
                return FeedEngineImpl.createChronologicalComparator();
            case BEST_SCORE:
            case CENTROID_THEN_SCORE:
            default:
                // Fallback to a default comparator if scoreComp is null to avoid NPE
                return scoreComp != null ? scoreComp : FeedEngineImpl.createChronologicalComparator();
        }
    }

    // Helper to get Top K without sorting the entire massive list
    // Uses a Min-Heap to keep the largest K elements. Complexity: O(N log K) instead of O(N log N)
    private List<Status> getTopK(List<Status> source, int k, Comparator<Status> comparator) {
        if (k >= source.size()) {
            source.sort(comparator);
            return source;
        }

        // PriorityQueue is a Min-Heap by default. We want to keep the "best" items.
        // If the comparator sorts Descending (Best First), the "smallest" item in the heap
        // is actually the "Worst" of the top K. So we eject the worst.
        // We need to reverse the comparator for the PQ to make it a Min-Heap relative to the score.
        PriorityQueue<Status> minHeap = new PriorityQueue<>(k, comparator.reversed());

        for (Status s : source) {
            minHeap.offer(s);
            if (minHeap.size() > k) {
                minHeap.poll(); // Remove the "worst" of the current set
            }
        }

        List<Status> topK = new ArrayList<>(minHeap);
        topK.sort(comparator); // Final sort of the small set
        return topK;
    }
}
