package org.joinmastodon.android.algorithm;

import org.joinmastodon.android.model.Status;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Random;

/**
 * Implements K-Medoids (PAM-like) clustering optimized for small datasets (N <
 * 1000).
 * Uses a pre-calculated similarity matrix to avoid repeated expensive string
 * comparisons.
 */
public class KMeansClustering {
    private static final int MAX_ITERATIONS = 20; // 50 is overkill for a feed
    private final Random random;

    public KMeansClustering() {
        this(new Random());
    }

    public KMeansClustering(Random random) {
        this.random = random;
    }

    public List<PostCluster> cluster(List<Status> posts, int k, PostSimilarityCalculator similarityCalc) {
        if (posts == null || posts.isEmpty())
            return new ArrayList<>();

        int n = posts.size();

        // 1. Sanitize K
        if (k <= 0)
            k = Math.min(10, Math.max(1, n / 5));
        if (k > n)
            k = n;

        // 2. Pre-calculate Similarity Matrix (The Performance Saver)
        // Memory: 500 items * 500 items * 4 bytes = ~1MB. acceptable.
        float[][] matrix = new float[n][n];

        // Parallelize matrix filling to speed up O(N^2) operations
        // PostSimilarityCalculator and dependencies are thread-safe for read-only
        // operations
        java.util.stream.IntStream.range(0, n).parallel().forEach(i -> {
            for (int j = i; j < n; j++) {
                if (i == j) {
                    matrix[i][j] = 1.0f;
                } else {
                    // Calculate once, store forever
                    float sim = (float) similarityCalc.calculateSimilarity(posts.get(i), posts.get(j));
                    matrix[i][j] = sim;
                    matrix[j][i] = sim; // Symmetric
                }
            }
        });

        // 3. Initialize Medoids (Indices only)
        int[] medoidIndices = pickRandomIndices(n, k);
        int[] assignments = new int[n]; // Post Index -> Cluster Index

        boolean converged = false;
        int iterations = 0;

        while (!converged && iterations < MAX_ITERATIONS) {
            boolean changed = false;

            // --- ASSIGNMENT STEP ---
            // Assign every point to the closest medoid
            for (int i = 0; i < n; i++) {
                int bestCluster = -1;
                float maxSim = -1.0f;

                for (int clusterIdx = 0; clusterIdx < k; clusterIdx++) {
                    int medoidIdx = medoidIndices[clusterIdx];
                    float sim = matrix[i][medoidIdx];
                    if (sim > maxSim) {
                        maxSim = sim;
                        bestCluster = clusterIdx;
                    }
                }

                if (assignments[i] != bestCluster) {
                    assignments[i] = bestCluster;
                    changed = true;
                }
            }

            if (!changed) {
                converged = true;
                break;
            }

            // --- UPDATE STEP ---
            // Find the new best medoid for each cluster
            // The medoid is the point that maximizes the sum of similarities to all other
            // points in the cluster

            int[] newMedoidIndices = new int[k];

            for (int c = 0; c < k; c++) {
                // Find the best candidate for this cluster
                int bestCandidate = medoidIndices[c];
                double maxTotalSim = -1.0;

                // Identify members of this cluster and find the one with highest total
                // similarity to others
                for (int candidate = 0; candidate < n; candidate++) {
                    if (assignments[candidate] != c)
                        continue;

                    double currentTotalSim = 0;
                    for (int peer = 0; peer < n; peer++) {
                        if (assignments[peer] == c) {
                            currentTotalSim += matrix[candidate][peer];
                        }
                    }

                    if (currentTotalSim > maxTotalSim) {
                        maxTotalSim = currentTotalSim;
                        bestCandidate = candidate;
                    }
                }
                newMedoidIndices[c] = bestCandidate;
            }

            // Check if medoids actually moved
            if (Arrays.equals(medoidIndices, newMedoidIndices)) {
                converged = true;
            }
            medoidIndices = newMedoidIndices;
            iterations++;
        }

        // 4. Construct Result
        return buildResult(posts, assignments, medoidIndices, k, matrix);
    }

    private int[] pickRandomIndices(int n, int k) {
        int[] indices = new int[k];
        boolean[] used = new boolean[n];
        int count = 0;
        while (count < k) {
            int r = random.nextInt(n);
            if (!used[r]) {
                used[r] = true;
                indices[count++] = r;
            }
        }
        return indices;
    }

    private List<PostCluster> buildResult(List<Status> posts, int[] assignments, int[] medoidIndices, int k,
            float[][] matrix) {
        List<PostCluster> result = new ArrayList<>(k);

        // Prepare lists
        List<List<Status>> clusterLists = new ArrayList<>(k);
        for (int i = 0; i < k; i++)
            clusterLists.add(new ArrayList<>());

        // Fill lists
        for (int i = 0; i < posts.size(); i++) {
            int clusterIdx = assignments[i];
            if (clusterIdx >= 0 && clusterIdx < k) {
                clusterLists.get(clusterIdx).add(posts.get(i));
            }
        }

        // Create objects
        for (int i = 0; i < k; i++) {
            List<Status> members = clusterLists.get(i);
            if (!members.isEmpty()) {
                Status medoid = posts.get(medoidIndices[i]);

                // Calculate cohesion using matrix
                double sumSim = 0;
                int medoidIdx = medoidIndices[i];
                int clusterSize = members.size();

                // Iterate through assignments to find members and sum similarity to medoid
                for (int p = 0; p < assignments.length; p++) {
                    if (assignments[p] == i) {
                        sumSim += matrix[p][medoidIdx];
                    }
                }

                double cohesion = clusterSize > 0 ? sumSim / clusterSize : 0.0;

                result.add(new PostCluster(i, members, medoid, cohesion));
            }
        }
        return result;
    }
}
