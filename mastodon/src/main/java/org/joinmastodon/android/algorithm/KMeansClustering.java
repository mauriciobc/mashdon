package org.joinmastodon.android.algorithm;

import org.joinmastodon.android.model.Status;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

public class KMeansClustering {
    private static final int MAX_ITERATIONS = 50;

    public List<PostCluster> cluster(List<Status> posts, int k, PostSimilarityCalculator similarityCalc) {
        if (posts == null || posts.isEmpty()) return new ArrayList<>();
        
        // Validate k
        int numPosts = posts.size();
        if (k <= 0) k = Math.min(10, Math.max(1, numPosts / 5));
        if (k > numPosts) k = numPosts;

        // Initialize medoids (random for simplicity)
        List<Status> medoids = initializeMedoids(posts, k);
        List<Status> oldMedoids;
        Map<Integer, List<Status>> clusters = new HashMap<>();
        
        boolean converged = false;
        int iterations = 0;
        
        while (!converged && iterations < MAX_ITERATIONS) {
            // Clear clusters
            clusters.clear();
            for (int i = 0; i < k; i++) {
                clusters.put(i, new ArrayList<>());
            }

            // Assign posts to nearest medoid
            for (Status post : posts) {
                int bestCluster = -1;
                double maxSim = -1.0;
                
                for (int i = 0; i < medoids.size(); i++) {
                    double sim = similarityCalc.calculateSimilarity(post, medoids.get(i));
                    if (sim > maxSim) {
                        maxSim = sim;
                        bestCluster = i;
                    }
                }
                
                if (bestCluster != -1) {
                    clusters.get(bestCluster).add(post);
                }
            }

            // Update medoids
            oldMedoids = new ArrayList<>(medoids);
            medoids = updateMedoids(clusters, medoids, similarityCalc);
            
            // Check convergence (if medoids didn't change)
            converged = checkConvergence(oldMedoids, medoids);
            iterations++;
        }

        // Create result objects
        List<PostCluster> result = new ArrayList<>();
        for (int i = 0; i < k; i++) {
            List<Status> clusterPosts = clusters.get(i);
            if (clusterPosts != null && !clusterPosts.isEmpty()) {
                Status medoid = medoids.get(i);
                double cohesion = calculateClusterCohesion(clusterPosts, medoid, similarityCalc);
                result.add(new PostCluster(i, clusterPosts, medoid, cohesion));
            }
        }
        return result;
    }

    private List<Status> initializeMedoids(List<Status> posts, int k) {
        List<Status> medoids = new ArrayList<>();
        List<Status> copy = new ArrayList<>(posts);
        Collections.shuffle(copy, new Random());
        for (int i = 0; i < k && i < copy.size(); i++) {
            medoids.add(copy.get(i));
        }
        return medoids;
    }

    private List<Status> updateMedoids(Map<Integer, List<Status>> clusters, List<Status> currentMedoids, PostSimilarityCalculator calc) {
        List<Status> newMedoids = new ArrayList<>();
        for (int i = 0; i < currentMedoids.size(); i++) {
            List<Status> clusterPosts = clusters.get(i);
            if (clusterPosts == null || clusterPosts.isEmpty()) {
                newMedoids.add(currentMedoids.get(i)); // Keep old if empty
                continue;
            }
            
            // Find post with max sum of similarities to all others in cluster (Medoid)
            Status bestMedoid = currentMedoids.get(i);
            double maxTotalSim = -1.0;
            
            // Optimization: if cluster is small, O(N^2) is fine. If large, maybe sample?
            // For feed (Usually < 200 items), N^2 within cluster is fine.
            
            for (Status candidate : clusterPosts) {
                double totalSim = 0;
                for (Status peer : clusterPosts) {
                    totalSim += calc.calculateSimilarity(candidate, peer);
                }
                
                if (totalSim > maxTotalSim) {
                    maxTotalSim = totalSim;
                    bestMedoid = candidate;
                }
            }
            newMedoids.add(bestMedoid);
        }
        return newMedoids;
    }

    private boolean checkConvergence(List<Status> oldMedoids, List<Status> newMedoids) {
        if (oldMedoids.size() != newMedoids.size()) return false;
        for (int i = 0; i < oldMedoids.size(); i++) {
            if (!oldMedoids.get(i).id.equals(newMedoids.get(i).id)) {
                return false;
            }
        }
        return true;
    }

    private double calculateClusterCohesion(List<Status> cluster, Status medoid, PostSimilarityCalculator calc) {
        if (cluster.isEmpty()) return 0.0;
        double totalSim = 0;
        for (Status s : cluster) {
            totalSim += calc.calculateSimilarity(s, medoid);
        }
        return totalSim / cluster.size();
    }
}

