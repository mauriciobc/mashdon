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

    public List<Status> selectDiversePosts(List<PostCluster> clusters,
                                           int maxPerCluster,
                                           Strategy strategy,
                                           Comparator<Status> scoreComparator) {
        List<Status> result = new ArrayList<>();
        if (clusters == null || clusters.isEmpty()) return result;

        if (maxPerCluster <= 0) return result;
        Strategy strat = (strategy == null) ? Strategy.BEST_SCORE : strategy;

        List<List<Status>> queues = new ArrayList<>(clusters.size());

        for (PostCluster cluster : clusters) {
            if (cluster == null || cluster.posts == null || cluster.posts.isEmpty()) continue;

            List<Status> selectedForCluster = new ArrayList<>();

            if (strat == Strategy.CENTROID_THEN_SCORE && cluster.centroid != null) {
                selectedForCluster.add(cluster.centroid);
            }

            List<Status> candidates = new ArrayList<>(cluster.posts.size());
            for (Status s : cluster.posts) {
                if (strat == Strategy.CENTROID_THEN_SCORE && s == cluster.centroid) continue;
                candidates.add(s);
            }

            Comparator<Status> comparator = resolveComparator(strat, scoreComparator);
            int k = maxPerCluster;

            if (candidates.size() > maxPerCluster * 2) {
                selectedForCluster.addAll(getTopK(candidates, k, comparator));
            } else {
                candidates.sort(comparator);
                selectedForCluster.addAll(candidates);
            }

            queues.add(selectedForCluster);
        }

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
                return scoreComp != null ? scoreComp : FeedEngineImpl.createChronologicalComparator();
        }
    }

    private List<Status> getTopK(List<Status> source, int k, Comparator<Status> comparator) {
        if (k >= source.size()) {
            source.sort(comparator);
            return source;
        }

        PriorityQueue<Status> minHeap = new PriorityQueue<>(k, comparator.reversed());

        for (Status s : source) {
            minHeap.offer(s);
            if (minHeap.size() > k) {
                minHeap.poll();
            }
        }

        List<Status> topK = new ArrayList<>(minHeap);
        topK.sort(comparator);
        return topK;
    }
}
