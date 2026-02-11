package org.joinmastodon.android.algorithm;

import android.util.Log;

import org.joinmastodon.android.BuildConfig;
import org.joinmastodon.android.model.FeedRecipe;
import org.joinmastodon.android.model.Hashtag;
import org.joinmastodon.android.model.Status;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;

/**
 * Ranks and sorts statuses based on kitchen configuration.
 * 
 * This class implements the KITCHEN stage of feed processing:
 * - Score calculation with modifiers (freshness, sentiment, trending)
 * - Heat filtering (percentile threshold)
 * - Similarity clustering
 * - Diversity filtering
 * - Relevance-based or chronological sorting
 */
class KitchenRanker {
    private static final String TAG = "FeedChef_Kitchen";

    // Constants moved to FeedChefConstants

    private final TrendAnalyzer trendAnalyzer;
    private final SynonymDatabase synonymDatabase;
    private final SimpleSentimentAnalyzer sentimentAnalyzer;
    private final Map<String, IdfCacheEntry> idfCache;
    private final Function<Status, Double> getCachedSentimentFunction;

    /**
     * Record for IDF cache entries.
     */
    record IdfCacheEntry(Map<String, Double> idfMap, Set<String> postIds) {
    }

    /**
     * Internal class for status with score.
     */
    static class StatusWithScore {
        final Status status;
        final double score;

        StatusWithScore(Status s, double sc) {
            status = s;
            score = sc;
        }
    }

    /**
     * Result wrapper for trend analysis.
     */
    private static class TrendAnalysisResult {
        final Map<String, Double> trendScores;
        final FeedRecipe.KitchenConfig.Modifier trendingMod;
        final TrendAnalyzer.ServerTrendContext serverContext;

        TrendAnalysisResult(Map<String, Double> trendScores, FeedRecipe.KitchenConfig.Modifier trendingMod,
                TrendAnalyzer.ServerTrendContext serverContext) {
            this.trendScores = trendScores;
            this.trendingMod = trendingMod;
            this.serverContext = serverContext;
        }
    }

    /**
     * Result wrapper for Kitchen stage processing.
     */
    static class KitchenResult {
        final List<Status> items;
        final Map<String, Double> scoreMap;
        final Set<String> hotPostIds;

        KitchenResult(List<Status> items, Map<String, Double> scoreMap) {
            this(items, scoreMap, Collections.emptySet());
        }

        KitchenResult(List<Status> items, Map<String, Double> scoreMap, Set<String> hotPostIds) {
            this.items = items;
            this.scoreMap = scoreMap;
            this.hotPostIds = hotPostIds != null ? hotPostIds : Collections.emptySet();
        }
    }

    /**
     * Creates a new KitchenRanker instance.
     * 
     * @param trendAnalyzer              Trend analyzer for trending calculations
     * @param synonymDatabase            Synonym database for fuzzy matching
     * @param sentimentAnalyzer          Sentiment analyzer
     * @param idfCache                   Cache for IDF index
     * @param getCachedSentimentFunction Function to get cached sentiment score
     */
    KitchenRanker(TrendAnalyzer trendAnalyzer, SynonymDatabase synonymDatabase,
            SimpleSentimentAnalyzer sentimentAnalyzer,
            Map<String, IdfCacheEntry> idfCache,
            Function<Status, Double> getCachedSentimentFunction) {
        this.trendAnalyzer = trendAnalyzer;
        this.synonymDatabase = synonymDatabase;
        this.sentimentAnalyzer = sentimentAnalyzer;
        this.idfCache = idfCache;
        this.getCachedSentimentFunction = getCachedSentimentFunction;
    }

    /**
     * Applies kitchen ranking and sorting to a list of statuses.
     * 
     * This method implements the KITCHEN stage of feed processing:
     * 1. Calculates scores for all posts (base score + modifiers)
     * 2. Applies heat filter (percentile threshold) if configured
     * 3. Applies clustering and diversity filters if configured
     * 4. Sorts posts by score or chronologically
     * 
     * @param input         The list of statuses to rank (already filtered by DIET)
     * @param config        The kitchen configuration (modifiers, sort mode)
     * @param pantryConfig  The pantry configuration (needed for "More Like This"
     *                      context)
     * @param logger        Decision logger for tracking scoring decisions
     * @param serverContext Cached trending data from server (hashtags, statuses)
     * @return KitchenResult containing ranked list, score map, and hot post IDs
     */
    KitchenResult rank(List<Status> input, FeedRecipe.KitchenConfig config,
            FeedRecipe.PantryConfig pantryConfig, FeedDecisionLogger logger,
            TrendAnalyzer.ServerTrendContext serverContext) {
        if (config == null)
            return new KitchenResult(input, Collections.emptyMap());

        java.time.Instant now = java.time.Instant.now();

        // Check for cohort normalization modifier
        boolean cohortNormalization = config.modifiers != null &&
                config.modifiers.stream().anyMatch(m -> Boolean.TRUE.equals(m.cohortNormalization));

        Map<Integer, DecisionLog.CohortStats> cohortStatsMap = null;
        if (cohortNormalization) {
            cohortStatsMap = calculateCohortStats(input, now);
            if (logger != null) {
                logger.logCohortStats(new ArrayList<>(cohortStatsMap.values()));
            }
        }

        // Calculate trend scores if needed
        TrendAnalysisResult trendAnalysis = calculateTrendScores(input, config, serverContext);
        Map<String, Double> trendScores = trendAnalysis.trendScores;
        FeedRecipe.KitchenConfig.Modifier trendingMod = trendAnalysis.trendingMod;
        TrendAnalyzer.ServerTrendContext finalServerContext = trendAnalysis.serverContext;

        // Calculate scores for all posts
        List<StatusWithScore> scored = calculateAllScores(input, config, pantryConfig, now, trendScores,
                finalServerContext, trendingMod, logger, cohortStatsMap);

        // Calculate P90 threshold before filtering for hot badge (always calculate,
        // even if heat filter is disabled)
        double p90Threshold = calculatePercentile(scored, 90);

        // Apply heat filter if configured
        applyHeatFilter(scored, config, logger);

        // Build score map from scored list BEFORE clustering (all posts that passed
        // heat filter)
        // This ensures all posts in currentList (after clustering) have scores in
        // scoreMap
        Map<String, Double> scoreMap = new HashMap<>();
        Set<String> hotPostIds = new HashSet<>();
        buildScoreMapAndHotPosts(scored, scoreMap, hotPostIds, p90Threshold);

        // Unwrap scored for clustering steps
        List<Status> currentList = unwrapScoredList(scored);
        Map<String, Double> scoreMapForClustering = buildScoreMapForClustering(scored);

        // Apply clustering and diversity filters
        currentList = applyClusteringAndDiversity(currentList, config, scoreMapForClustering, logger);

        // Ensure scoreMap contains ALL posts from currentList (after clustering may
        // have reordered)
        // Rebuild scoreMap if any posts are missing (fallback to recalculate score)
        for (Status status : currentList) {
            Status content = status.reblog != null ? status.reblog : status;
            if (content.id != null && !scoreMap.containsKey(content.id)) {
                // Post is in currentList but not in scoreMap - recalculate score
                double recalculatedScore = calculateScore(status, config, pantryConfig, now, trendScores,
                        finalServerContext, trendingMod, null, cohortStatsMap);
                scoreMap.put(content.id, recalculatedScore);
            }
        }

        // Sort results
        List<Status> finalList = applySorting(currentList, config, pantryConfig, scoreMap, now, trendScores,
                finalServerContext, trendingMod, logger);

        // Phase 2: Diagnostic Logging
        if (logger != null) {
            logRankingDiagnostics(finalList, scoreMap, logger);
        }

        return new KitchenResult(finalList, scoreMap, hotPostIds);
    }

    /**
     * Calculates trend scores if trending modifier is enabled.
     */
    private TrendAnalysisResult calculateTrendScores(List<Status> input, FeedRecipe.KitchenConfig config,
            TrendAnalyzer.ServerTrendContext serverContext) {
        Map<String, Double> trendScores = null;
        FeedRecipe.KitchenConfig.Modifier trendingMod = null;
        boolean hasTrendingModifier = config.modifiers != null &&
                config.modifiers.stream().anyMatch(m -> "trending".equals(m.type));

        if (hasTrendingModifier) {
            for (FeedRecipe.KitchenConfig.Modifier mod : config.modifiers) {
                if ("trending".equals(mod.type)) {
                    trendingMod = mod;
                    break;
                }
            }
            if (BuildConfig.DEBUG) {
                Log.d(TAG, String.format(
                        "Before analyzeHybridTrends call: inputSize=%d, inputNull=%s, serverContextNull=%s, serverContextHasTags=%d",
                        input != null ? input.size() : 0, input == null, serverContext == null,
                        serverContext != null && serverContext.trendingHashtags != null
                                ? serverContext.trendingHashtags.size()
                                : 0));
            }
            // Hybrid Analysis with Server Context
            trendScores = trendAnalyzer.analyzeHybridTrends(input,
                    serverContext != null ? serverContext : TrendAnalyzer.ServerTrendContext.EMPTY);
            if (BuildConfig.DEBUG) {
                Log.d(TAG, String.format(
                        "After analyzeHybridTrends call: trendScoresNull=%s, trendScoresEmpty=%s, trendScoresSize=%d",
                        trendScores == null, trendScores != null && trendScores.isEmpty(),
                        trendScores != null ? trendScores.size() : 0));
            }
        }

        TrendAnalyzer.ServerTrendContext finalServerContext = serverContext != null ? serverContext
                : TrendAnalyzer.ServerTrendContext.EMPTY;

        return new TrendAnalysisResult(trendScores, trendingMod, finalServerContext);
    }

    /**
     * Calculates scores for all statuses.
     */
    private List<StatusWithScore> calculateAllScores(List<Status> input, FeedRecipe.KitchenConfig config,
            FeedRecipe.PantryConfig pantryConfig, java.time.Instant now,
            Map<String, Double> trendScores,
            TrendAnalyzer.ServerTrendContext serverContext,
            FeedRecipe.KitchenConfig.Modifier trendingMod,
            FeedDecisionLogger logger,
            Map<Integer, DecisionLog.CohortStats> cohortStats) {
        List<StatusWithScore> scored = new ArrayList<>();
        for (Status s : input) {
            double score = calculateScore(s, config, pantryConfig, now, trendScores, serverContext, trendingMod,
                    logger, cohortStats);
            scored.add(new StatusWithScore(s, score));
        }
        return scored;
    }

    /**
     * Unwraps scored list to get status list.
     */
    private List<Status> unwrapScoredList(List<StatusWithScore> scored) {
        List<Status> currentList = new ArrayList<>();
        for (StatusWithScore statusWithScore : scored) {
            currentList.add(statusWithScore.status);
        }
        return currentList;
    }

    /**
     * Builds score map for clustering from scored list.
     */
    private Map<String, Double> buildScoreMapForClustering(List<StatusWithScore> scored) {
        Map<String, Double> scoreMapForClustering = new HashMap<>();
        for (StatusWithScore statusWithScore : scored) {
            Status content = statusWithScore.status.reblog != null ? statusWithScore.status.reblog
                    : statusWithScore.status;
            if (content.id != null) {
                scoreMapForClustering.put(content.id, statusWithScore.score);
            }
        }
        return scoreMapForClustering;
    }

    /**
     * Applies heat filter (percentile threshold) if configured.
     * 
     * Note: If percentileThreshold is null, the modifier is ignored (no heat
     * filter).
     * If percentileThreshold is 0 or negative, applyHeatFilterForModifier will skip
     * filtering
     * and keep all posts (enabling "Feed Reordered" mode).
     */
    private void applyHeatFilter(List<StatusWithScore> scored, FeedRecipe.KitchenConfig config,
            FeedDecisionLogger logger) {
        if (config.modifiers == null) {
            return;
        }

        for (FeedRecipe.KitchenConfig.Modifier mod : config.modifiers) {
            if ("heat".equals(mod.type) && mod.percentileThreshold != null) {
                applyHeatFilterForModifier(scored, mod, logger);
            }
        }
    }

    /**
     * Applies heat filter for a specific modifier configuration.
     * 
     * NOW UPDATED: Responds to "0" (or null/negative) by skipping the cut entirely.
     * This transforms the feed from "Curated" (cuts noise) to "Reordered" (keeps
     * everything, just sorted).
     */
    private void applyHeatFilterForModifier(List<StatusWithScore> scored, FeedRecipe.KitchenConfig.Modifier mod,
            FeedDecisionLogger logger) {
        Integer percentileThreshold = mod.percentileThreshold;

        // ---------------------------------------------------------
        // NEW: The "Maitre d'" Logic (Reorder Only, No Cut)
        // If threshold is 0 (or null/negative), we keep EVERYTHING.
        // This enables "Feed Reordered" mode: all posts from time window, just sorted
        // by score.
        // ---------------------------------------------------------
        if (percentileThreshold == null || percentileThreshold <= 0) {
            if (BuildConfig.DEBUG) {
                Log.d(TAG, String.format(
                        "KITCHEN heat: Heat Filter is set to %d (OFF). Keeping all %d posts, just sorted by score.",
                        percentileThreshold != null ? percentileThreshold : 0, scored.size()));
            }

            // Log the decision for analytics, showing 0 items removed
            if (logger != null) {
                logger.logHeatFilter(0, 0.0, scored.size(), scored.size());
            }

            // CRITICAL: Return immediately so no removal happens!
            // The posts are already sorted by score in the rank() method, so we're done.
            return;
        }

        // Save original list for potential fallback (only needed if filtering is
        // active)
        List<StatusWithScore> originalScored = new ArrayList<>(scored);

        int originalPercentile = percentileThreshold;

        // Validate and normalize percentile to expected values (P50, P75, P90)
        if (originalPercentile != 50 && originalPercentile != 75 && originalPercentile != 90
                && originalPercentile > 0) {
            int rawPercentile = originalPercentile;
            // Map to nearest valid percentile
            if (originalPercentile < 62) { // < 62.5 -> P50
                originalPercentile = 50;
            } else if (originalPercentile < 82) { // < 82.5 -> P75
                originalPercentile = 75;
            } else { // >= 82.5 -> P90
                originalPercentile = 90;
            }
            Log.w(TAG, String.format("KITCHEN heat: Invalid percentile %d normalized to P%d",
                    rawPercentile, originalPercentile));
        }

        int beforeCount = scored.size();
        double threshold = calculatePercentile(scored, originalPercentile);

        // Use <= for threshold comparison to properly filter posts AT the threshold
        final double finalThreshold = threshold;

        // Count how many would be filtered
        long wouldFilter = scored.stream().filter(statusWithScore -> statusWithScore.score <= finalThreshold).count();

        // Safety check: don't filter ALL posts (keep at least 1)
        if (wouldFilter >= beforeCount && beforeCount > 0) {
            Log.w(TAG, String.format(
                    "KITCHEN heat: P%d threshold=%.2f would filter ALL posts, falling back to < comparison",
                    originalPercentile, threshold));
            scored.removeIf(statusWithScore -> statusWithScore.score < finalThreshold);
        } else {
            scored.removeIf(statusWithScore -> statusWithScore.score <= finalThreshold);
        }

        int afterCount = scored.size();
        int filteredCount = beforeCount - afterCount;
        double filterRate = beforeCount > 0 ? (filteredCount * 100.0 / beforeCount) : 0;

        // Fallback cascade if filtering results in < 5 posts
        if (afterCount < 5 && beforeCount >= 5) {
            Log.i(TAG, String.format(
                    "KITCHEN heat: P%d returned only %d posts (< 5), initiating fallback cascade",
                    originalPercentile, afterCount));

            // Determine fallback percentiles based on current percentile
            int[] fallbackPercentiles;
            if (originalPercentile == 90) {
                fallbackPercentiles = new int[] { 75, 50, -1 }; // -1 = disable (return all)
            } else if (originalPercentile == 75) {
                fallbackPercentiles = new int[] { 50, -1 };
            } else {
                fallbackPercentiles = new int[] { -1 }; // P50 is minimum, only disable
            }

            for (int fallbackPercentile : fallbackPercentiles) {
                if (fallbackPercentile == -1) {
                    // Last resort: return all posts (chronological)
                    Log.w(TAG, String.format(
                            "KITCHEN heat: All fallbacks exhausted, disabling heat filter (returning all %d posts)",
                            beforeCount));
                    scored.clear();
                    scored.addAll(originalScored);

                    if (logger != null) {
                        logger.logFallback(String.format(
                                "heat_disabled: Fell back from P%d to no filter (%d -> %d posts)",
                                originalPercentile, afterCount, beforeCount));
                        logger.logHeatFilter(0, 0.0, beforeCount, beforeCount);
                    }
                    break;
                }

                // Restore original list
                scored.clear();
                scored.addAll(originalScored);

                // Re-apply with fallback percentile
                threshold = calculatePercentile(scored, fallbackPercentile);
                final double fallbackThreshold = threshold;

                // Apply filter
                wouldFilter = scored.stream().filter(statusWithScore -> statusWithScore.score <= fallbackThreshold)
                        .count();
                if (wouldFilter >= scored.size() && scored.size() > 0) {
                    scored.removeIf(statusWithScore -> statusWithScore.score < fallbackThreshold);
                } else {
                    scored.removeIf(statusWithScore -> statusWithScore.score <= fallbackThreshold);
                }

                int fallbackAfterCount = scored.size();
                if (fallbackAfterCount >= 5) {
                    // Success: we have at least 5 posts
                    Log.i(TAG, String.format(
                            "KITCHEN heat: Fallback P%d threshold=%.2f, before=%d, after=%d",
                            fallbackPercentile, threshold, beforeCount, fallbackAfterCount));

                    if (logger != null) {
                        logger.logFallback(String.format(
                                "heat_fallback: Fell back from P%d to P%d (%d -> %d posts)",
                                originalPercentile, fallbackPercentile, afterCount, fallbackAfterCount));
                        logger.logHeatFilter(fallbackPercentile, threshold, beforeCount, fallbackAfterCount);
                    }
                    break;
                }
                // Still < 5, continue to next fallback
                Log.v(TAG, String.format(
                        "KITCHEN heat: Fallback P%d still insufficient (%d posts), trying next",
                        fallbackPercentile, fallbackAfterCount));
            }
        } else {
            // Normal behavior: log result
            Log.i(TAG, String.format(
                    "KITCHEN heat: P%d threshold=%.2f, before=%d, after=%d, filtered=%d (%.1f%%)",
                    originalPercentile, threshold, beforeCount, afterCount, filteredCount, filterRate));

            if (logger != null) {
                logger.logHeatFilter(originalPercentile, threshold, beforeCount, afterCount);
            }
        }
    }

    /**
     * Applies clustering and diversity filters if configured.
     */
    private List<Status> applyClusteringAndDiversity(List<Status> currentList, FeedRecipe.KitchenConfig config,
            Map<String, Double> scoreMapForClustering,
            FeedDecisionLogger logger) {
        if (config.modifiers != null) {
            for (FeedRecipe.KitchenConfig.Modifier mod : config.modifiers) {
                if ("similarity_cluster".equals(mod.type)) {
                    currentList = applySimilarityClustering(currentList, mod, scoreMapForClustering);
                } else if ("diversity".equals(mod.type)) {
                    currentList = applyDiversity(currentList, mod, logger);
                }
            }
        }
        return currentList;
    }

    /**
     * Builds final score map and marks hot posts based on P90 threshold.
     */
    private void buildScoreMapAndHotPosts(List<StatusWithScore> scored, Map<String, Double> scoreMap,
            Set<String> hotPostIds, double p90Threshold) {
        final double finalP90Threshold = p90Threshold; // Capture for lambda
        for (StatusWithScore statusWithScore : scored) {
            Status content = statusWithScore.status.reblog != null ? statusWithScore.status.reblog
                    : statusWithScore.status;
            if (content.id != null) {
                scoreMap.put(content.id, statusWithScore.score);
                // Mark as hot if score > P90 threshold
                if (finalP90Threshold > 0 && statusWithScore.score > finalP90Threshold) {
                    hotPostIds.add(content.id);
                }
            }
        }
    }

    /**
     * Applies sorting based on configuration (relevance, chronological, or
     * score-based).
     */
    private List<Status> applySorting(List<Status> currentList, FeedRecipe.KitchenConfig config,
            FeedRecipe.PantryConfig pantryConfig, Map<String, Double> scoreMap, java.time.Instant now,
            Map<String, Double> trendScores, TrendAnalyzer.ServerTrendContext serverContext,
            FeedRecipe.KitchenConfig.Modifier trendingMod, FeedDecisionLogger logger) {
        if (config.activeFocusKeywords != null && !config.activeFocusKeywords.isEmpty()) {
            // User has an active "More Like This" focus - apply relevance-based sorting
            logWithTrace("Active focus keywords detected: " + config.activeFocusKeywords);
            // Pass weights and fuzzy toggle from recipe config
            return applyRelevanceSort(currentList, config.activeFocusKeywords,
                    config.activeFocusWeights, config.enableFuzzyMatching, logger);
        } else if ("chronological".equals(config.baseSort)) {
            Collections.sort(currentList, createChronologicalComparator());
            return currentList;
        } else {
            // Use cached scores when available, otherwise recalculate
            final Map<String, Double> finalTrendScores = trendScores;
            final FeedRecipe.KitchenConfig.Modifier finalTrendingMod = trendingMod;
            final TrendAnalyzer.ServerTrendContext finalServerContext = serverContext;

            Collections.sort(currentList,
                    createScoreComparator(scoreMap, status -> calculateScore(status, config, pantryConfig, now,
                            finalTrendScores, finalServerContext, finalTrendingMod, null, null)));
            return currentList;
        }
    }

    /**
     * Calculates a relevance score for a status based on engagement and modifiers.
     */
    private double calculateScore(Status status, FeedRecipe.KitchenConfig config,
            FeedRecipe.PantryConfig pantryConfig, java.time.Instant now,
            Map<String, Double> trendScores, TrendAnalyzer.ServerTrendContext serverContext,
            FeedRecipe.KitchenConfig.Modifier trendingMod,
            FeedDecisionLogger logger,
            Map<Integer, DecisionLog.CohortStats> cohortStats) {
        Status content = status.reblog != null ? status.reblog : status;

        // Time-Based Floor: Calculate post age in hours (minimum 0.1 to avoid division
        // by zero)
        double ageHours = 0.1; // Default for posts without date
        long ageMinutes = 0;
        if (content.createdAt != null) {
            ageMinutes = java.time.temporal.ChronoUnit.MINUTES.between(content.createdAt, now);
            ageHours = Math.max(0.1, ageMinutes / 60.0);
        }

        // Interaction score: standard formula
        double interactionScore = (content.favouritesCount * 1.0) +
                (content.reblogsCount * 2.5) +
                (content.repliesCount * 1.5);

        double score;
        DecisionLog.ScoreBreakdown breakdown = new DecisionLog.ScoreBreakdown();

        // COHORT NORMALIZATION LOGIC
        if (cohortStats != null) {
            int cohortId = getCohortId(ageMinutes);
            DecisionLog.CohortStats stats = cohortStats.get(cohortId);

            double baseScore = 100.0;
            double zScore = 0.0;

            if (stats != null && stats.stdDev > 0) {
                zScore = (interactionScore - stats.meanScore) / stats.stdDev;
                // Normalize: Mean=100, Std=50. Min floor 10.0
                baseScore = Math.max(10.0, 100.0 + (zScore * 50.0));
            } else if (stats != null) {
                // StdDev is 0 (all posts identical), use raw score or baseline
                baseScore = Math.max(10.0, interactionScore);
            }

            score = baseScore;
            breakdown.base = score;
            breakdown.zScore = zScore;
            breakdown.cohortId = cohortId;

            if (BuildConfig.DEBUG) {
                Log.v(TAG, String.format("KITCHEN cohort: id=%s age=%.1fh cohort=%d z=%.2f base=%.2f",
                        status.id, ageHours, cohortId, zScore, score));
            }
        } else {
            // ORIGINAL LOGIC (Time Bonus + Decay)

            // Time bonus adaptativo: Reduz bônus para janelas longas
            // Para janelas curtas (<=4h): maxBonus = 20.0 (comportamento original)
            // Para janelas longas (>=4h): maxBonus = 0.5 (prioriza engajamento sobre
            // novidade)
            // CORREÇÃO CRÍTICA: maxBonus < 1.0 garante que posts com engajamento mínimo
            // (1.0)
            // vençam posts novos sem engajamento (0.0). Isso resolve o gap de 44.6% na
            // cobertura
            // temporal identificado no TIMEWINDOW_ANALYSIS_REPORT.md
            double maxBonus = 20.0;
            if (pantryConfig != null && pantryConfig.fetchHoursBack >= 4) {
                maxBonus = 0.5; // CORREÇÃO CRÍTICA: Deve ser menor que 1.0 para que 1 Fav (1.0) vença a
                                // novidade pura
                if (BuildConfig.DEBUG) {
                    Log.d(TAG, String.format(
                            "TimeBonus adaptativo: fetchHoursBack=%d, usando maxBonus=%.1f (prioriza engajamento sobre novidade)",
                            pantryConfig.fetchHoursBack, maxBonus));
                }
            }
            double timeBonus = maxBonus / (1.0 + ageHours);

            // Raw score: combines interaction and time bonus
            // This solves the "Cold Start" problem - new posts without engagement don't
            // have zero score
            double rawScore = interactionScore + timeBonus;

            // Check if freshness modifier is active - if so, skip the hardcoded decay
            // The freshness modifier will handle age-based decay, so we don't want to apply
            // it twice
            boolean hasFreshnessModifier = false;
            if (config.modifiers != null) {
                for (FeedRecipe.KitchenConfig.Modifier mod : config.modifiers) {
                    if ("freshness".equals(mod.type) && mod.decayMinutes != null && mod.decayMinutes > 0) {
                        hasFreshnessModifier = true;
                        break;
                    }
                }
            }

            // Apply 12-Hour Half-Life Decay (preserves older hits) ONLY if freshness
            // modifier is NOT active
            // If freshness modifier is active, it will handle the decay, so we skip this to
            // avoid double penalty
            if (hasFreshnessModifier) {
                // No hardcoded decay - freshness modifier will handle it
                score = rawScore;
                if (BuildConfig.DEBUG) {
                    Log.v(TAG,
                            String.format(
                                    "KITCHEN: Skipping hardcoded decay (freshness modifier active), rawScore=%.2f",
                                    rawScore));
                }
            } else {
                // Apply 12-Hour Half-Life Decay (preserves older hits)
                // Instead of linear subtraction, we multiply by decay factor
                // A post with 200 pts (Trendy) becomes 100 pts after 12h, stays relevant longer
                // This matches the slower pace of the Fediverse
                double decayFactor = Math.pow(0.5, ageHours / 12.0);
                score = rawScore * decayFactor;
                if (BuildConfig.DEBUG) {
                    Log.v(TAG,
                            String.format("KITCHEN: Applied hardcoded decay (no freshness modifier), decayFactor=%.3f",
                                    decayFactor));
                }
            }

            breakdown.base = score;
        }

        // Modifiers apply to BOTH methods
        if (config.modifiers != null) {
            for (FeedRecipe.KitchenConfig.Modifier mod : config.modifiers) {
                if ("freshness".equals(mod.type) && mod.decayMinutes != null && mod.decayMinutes > 0
                        && content.createdAt != null) {
                    // ageMinutes is already calculated at function start

                    if (ageMinutes < 0) {
                        breakdown.freshnessFactor = 1.0;
                        if (BuildConfig.DEBUG) {
                            Log.v(TAG, String.format("KITCHEN freshness: id=%s age=%d min (future post), factor=1.0",
                                    status.id, ageMinutes));
                        }
                    } else {
                        double factor = Math.max(0.0, Math.min(1.0, 1.0 - ((double) ageMinutes / mod.decayMinutes)));
                        score *= factor;
                        breakdown.freshnessFactor = factor;
                        if (BuildConfig.DEBUG) {
                            Log.v(TAG, String.format("KITCHEN freshness: id=%s age=%d min, decay=%d min, factor=%.2f",
                                    status.id, ageMinutes, mod.decayMinutes, factor));
                        }
                    }
                }
                if ("sentiment_boost".equals(mod.type) && mod.sentimentBoost != null) {
                    double sentiment = getCachedSentimentFunction.apply(status);
                    sentiment = validateDouble(sentiment, true, 0.0);
                    double validSentimentBoost = mod.sentimentBoost;

                    if (sentiment > 0.0 && validSentimentBoost > 0.0) {
                        double boost = 1.0 + (sentiment * validSentimentBoost);
                        score *= boost;
                        breakdown.sentimentBoost = boost;
                        if (BuildConfig.DEBUG) {
                            Log.v(TAG,
                                    String.format(
                                            "KITCHEN sentiment: id=%s sentiment=%.2f, boost_mult=%.2f, result=%.2f",
                                            status.id, sentiment, validSentimentBoost, boost));
                        }
                    } else {
                        if (BuildConfig.DEBUG) {
                            Log.v(TAG,
                                    String.format(
                                            "KITCHEN sentiment: id=%s sentiment=%.2f (not boosted, <= 0.0 or invalid)",
                                            status.id, sentiment));
                        }
                    }
                }
                if ("trending".equals(mod.type) && trendScores != null && !trendScores.isEmpty()) {
                    // Manual calculation of max tag score
                    double postTrendScore = 0.0;
                    if (content.tags != null) {
                        for (Hashtag tag : content.tags) {
                            if (tag.name != null) {
                                Double val = trendScores.get(tag.name.toLowerCase());
                                if (val != null) {
                                    postTrendScore = Math.max(postTrendScore, val);
                                }
                            }
                        }
                    }

                    // Also check if the STATUS itself is trending globally (Server Context)
                    if (serverContext != null && content.id != null
                            && serverContext.trendingStatusIds.contains(content.id)) {
                        postTrendScore += 5.0;
                        if (BuildConfig.DEBUG) {
                            Log.v(TAG,
                                    "KITCHEN trending: id=" + content.id + " is in GLOBAL TRENDING STATUSES. Boosted.");
                        }
                    }

                    postTrendScore = validateDouble(postTrendScore, false, 0.0);

                    double threshold = (mod.growthThreshold != null && mod.growthThreshold > 0.0) ? mod.growthThreshold
                            : 0.3;

                    if (postTrendScore >= threshold) {
                        // Soft Saturation using Hill Equation
                        double boost = 1.0 + (FeedChefConstants.MAX_ADDED_BOOST
                                * (postTrendScore / (postTrendScore + FeedChefConstants.K_SENSITIVITY)));

                        score *= boost;

                        breakdown.trendBoost = boost;
                        if (BuildConfig.DEBUG) {
                            Log.v(TAG, String.format(
                                    "KITCHEN trending: id=%s trend_score=%.2f, threshold=%.2f, boost=%.2fx (soft saturation)",
                                    status.id, postTrendScore, threshold, boost));
                        }
                    } else {
                        if (BuildConfig.DEBUG) {
                            Log.v(TAG, String.format(
                                    "KITCHEN trending: id=%s trend_score=%.2f, threshold=%.2f (not boosted, below threshold)",
                                    status.id, postTrendScore, threshold));
                        }
                    }
                } else if ("trending".equals(mod.type)) {
                    if (BuildConfig.DEBUG) {
                        Log.v(TAG, String.format("KITCHEN trending: id=%s (not analyzed: trendScores=%s)",
                                status.id, trendScores == null ? "null" : "empty"));
                    }
                }
            }
        }

        score = validateDouble(score, false, breakdown.base);
        breakdown.finalScore = score;

        if (logger != null) {
            logger.logKitchenScore(status, breakdown);
        }

        return score;
    }

    /**
     * Phase 2: Diagnostic Logging for Ranking Issues
     */
    private void logRankingDiagnostics(List<Status> rankedList, Map<String, Double> scoreMap,
            FeedDecisionLogger logger) {
        if (rankedList.isEmpty())
            return;

        int total = rankedList.size();
        int identicalScores = 0;
        int rankingViolations = 0;
        List<Double> scores = new ArrayList<>();

        for (int i = 0; i < total; i++) {
            Status s = rankedList.get(i);
            Status content = s.reblog != null ? s.reblog : s;
            Double score = content.id != null ? scoreMap.get(content.id) : 0.0;
            if (score == null)
                score = 0.0;
            scores.add(score);

            if (i > 0) {
                Status prev = rankedList.get(i - 1);
                Status prevContent = prev.reblog != null ? prev.reblog : prev;
                Double prevScore = prevContent.id != null ? scoreMap.get(prevContent.id) : 0.0;
                if (prevScore == null)
                    prevScore = 0.0;

                // Check for identical scores
                if (Math.abs(prevScore - score) < 0.0001) {
                    identicalScores++;
                }

                // Check for ranking violations (lower score ranked higher)
                // Note: This is expected to be 0 after the tie-breaker fix, but good to verify
                if (score > prevScore + 0.0001) {
                    rankingViolations++;
                    logDebug(String.format("RANKING VIOLATION: rank %d (score %.4f) > rank %d (score %.4f)",
                            i, score, i - 1, prevScore));
                }
            }
        }

        // Calculate stats
        double min = Collections.min(scores);
        double max = Collections.max(scores);
        double avg = scores.stream().mapToDouble(d -> d).average().orElse(0.0);

        // Log diagnostics
        String diagMsg = String.format(
                "RANKING DIAGNOSTICS: total=%d, min=%.4f, max=%.4f, avg=%.4f, identical=%d (%.1f%%), violations=%d",
                total, min, max, avg, identicalScores, (identicalScores * 100.0 / total), rankingViolations);
        logDebug(diagMsg);

        if (logger != null) {
            logger.logRankingDiagnostics(total, min, max, avg, identicalScores, rankingViolations);
        }
    }

    /**
     * Validates a double value, ensuring it's not NaN, Infinity, or negative when
     * not allowed.
     */
    private double validateDouble(double value, boolean allowNegative, double defaultValue) {
        if (Double.isNaN(value) || Double.isInfinite(value)) {
            Log.w(TAG, "Invalid double value detected: " + value + ", using default: " + defaultValue);
            return defaultValue;
        }
        if (!allowNegative && value < 0.0) {
            Log.w(TAG, "Negative value not allowed: " + value + ", using default: " + defaultValue);
            return defaultValue;
        }
        return value;
    }

    /**
     * Calculates percentile threshold from a list of scored items.
     */
    private double calculatePercentile(List<StatusWithScore> items, int percentile) {
        if (items.isEmpty())
            return 0;
        if (percentile <= 0)
            return -1.0; // Cool (show all) -1 ensures score >= 0 passes

        List<Double> scores = new ArrayList<>();
        for (StatusWithScore item : items) {
            scores.add(item.score);
        }

        if (percentile >= 100) {
            return Collections.max(scores);
        }

        Collections.sort(scores);
        int index = (int) Math.ceil(percentile / 100.0 * scores.size()) - 1;
        // Ensure index is within valid bounds
        return scores.get(Math.min(scores.size() - 1, Math.max(0, index)));
    }

    /**
     * Applies similarity clustering to a list of posts.
     */
    private List<Status> applySimilarityClustering(List<Status> posts, FeedRecipe.KitchenConfig.Modifier mod,
            Map<String, Double> scoreMap) {
        // Optimization: Don't cluster if too few posts (need critical mass)
        if (posts.size() < 10)
            return posts;

        List<Status> postsToCluster = posts;
        if (posts.size() > FeedChefConstants.MAX_POSTS_FOR_CLUSTERING) {
            // Sort by score (highest first) and take top N
            postsToCluster = posts.stream()
                    .sorted((s1, s2) -> {
                        Status c1 = s1.reblog != null ? s1.reblog : s1;
                        Status c2 = s2.reblog != null ? s2.reblog : s2;
                        Double score1 = scoreMap.getOrDefault(c1.id, 0.0);
                        Double score2 = scoreMap.getOrDefault(c2.id, 0.0);
                        return Double.compare(score2, score1); // Descending order
                    })
                    .limit(FeedChefConstants.MAX_POSTS_FOR_CLUSTERING)
                    .collect(java.util.stream.Collectors.toList());
            Log.i(TAG, String.format(
                    "Clustering: Limited from %d to top %d posts by score to improve performance",
                    posts.size(), postsToCluster.size()));
        }

        logWithTrace("Starting Similarity Clustering on " + postsToCluster.size() + " posts");

        PostSimilarityCalculator simCalc = new PostSimilarityCalculator();
        simCalc.prepare(postsToCluster);

        KMeansClustering clustering = new KMeansClustering();
        // Optimization: Limit max clusters to 5 to avoid O(N*K) explosion
        int k = Math.min(5, Math.max(1, postsToCluster.size() / 10));

        List<PostCluster> clusters = clustering.cluster(postsToCluster, k, simCalc);

        ClusterSelector selector = new ClusterSelector();
        int maxPerCluster = mod.maxPerCluster != null ? mod.maxPerCluster : 1;
        String strategyStr = mod.clusterStrategy != null ? mod.clusterStrategy : "best_score";

        ClusterSelector.Strategy strategy;
        switch (strategyStr) {
            case "most_recent":
                strategy = ClusterSelector.Strategy.MOST_RECENT;
                break;
            case "centroid":
                strategy = ClusterSelector.Strategy.CENTROID_THEN_SCORE;
                break;
            case "best_score":
            default:
                strategy = ClusterSelector.Strategy.BEST_SCORE;
                break;
        }

        java.util.Comparator<Status> engagementComparator = (s1, s2) -> {
            Status c1 = s1.reblog != null ? s1.reblog : s1;
            Status c2 = s2.reblog != null ? s2.reblog : s2;
            double score1 = (c1.favouritesCount * 1.0) + (c1.reblogsCount * 2.5) + (c1.repliesCount * 1.5);
            double score2 = (c2.favouritesCount * 1.0) + (c2.reblogsCount * 2.5) + (c2.repliesCount * 1.5);
            return Double.compare(score2, score1);
        };

        List<Status> clusteredResult = selector.selectDiversePosts(clusters, maxPerCluster, strategy,
                engagementComparator);

        // Fix for dropped posts: Ensure all original posts are retained
        List<Status> finalResult = new ArrayList<>(clusteredResult);

        // Build a set of IDs currently in the result for fast lookup
        Set<String> includedIds = new HashSet<>();
        for (Status s : finalResult) {
            Status content = s.reblog != null ? s.reblog : s;
            if (content.id != null) {
                includedIds.add(content.id);
            }
        }

        // Collect non-included posts and sort by score (descending) before appending
        List<Status> nonIncludedPosts = new ArrayList<>();
        for (Status s : posts) {
            Status content = s.reblog != null ? s.reblog : s;
            if (content.id != null && !includedIds.contains(content.id)) {
                nonIncludedPosts.add(s);
            }
        }

        // Sort non-included posts by score (descending) using the same scoreMap
        nonIncludedPosts.sort((s1, s2) -> {
            Status c1 = s1.reblog != null ? s1.reblog : s1;
            Status c2 = s2.reblog != null ? s2.reblog : s2;
            Double score1 = scoreMap.getOrDefault(c1.id, 0.0);
            Double score2 = scoreMap.getOrDefault(c2.id, 0.0);
            return Double.compare(score2, score1); // Descending order
        });

        finalResult.addAll(nonIncludedPosts);

        if (posts.size() > FeedChefConstants.MAX_POSTS_FOR_CLUSTERING) {
            Log.i(TAG, String.format(
                    "Clustering: Limited subset of %d posts for performance, but retained all %d original posts",
                    FeedChefConstants.MAX_POSTS_FOR_CLUSTERING, finalResult.size()));
        }

        return finalResult;
    }

    /**
     * Applies diversity filter to a list of posts.
     */
    private List<Status> applyDiversity(List<Status> posts, FeedRecipe.KitchenConfig.Modifier mod,
            FeedDecisionLogger logger) {
        if (posts.isEmpty())
            return posts;

        List<Status> result = new ArrayList<>();
        Map<String, Integer> authorCounts = new HashMap<>();
        Map<String, Integer> instanceCounts = new HashMap<>();

        int maxPerDimension = mod.maxPerCluster != null ? mod.maxPerCluster : 1;

        for (Status s : posts) {
            boolean allow = true;

            if (mod.diversityDimensions == null || mod.diversityDimensions.contains("author")) {
                String authorId = s.account != null ? s.account.id : "unknown";
                int count = authorCounts.getOrDefault(authorId, 0);
                if (count >= maxPerDimension) {
                    allow = false;
                } else {
                    authorCounts.put(authorId, count + 1);
                }
            }

            if (allow) {
                // Track instance counts for logging
                if (s.account != null && s.account.url != null) {
                    try {
                        String host = java.net.URI.create(s.account.url).getHost();
                        if (host != null) {
                            instanceCounts.put(host, instanceCounts.getOrDefault(host, 0) + 1);
                        }
                    } catch (IllegalArgumentException e) {
                        Log.w(TAG, "Malformed account URL in diversity filter: " + s.account.url);
                    }
                }
            }

            if (allow) {
                result.add(s);
            }
        }

        if (logger != null) {
            logger.logDiversityStats(authorCounts, instanceCounts);
        }

        return result;
    }

    /**
     * Applies relevance-based sorting using saved focus keywords.
     */
    private List<Status> applyRelevanceSort(List<Status> posts, List<String> focusKeywords,
            List<Double> focusWeights, boolean enableFuzzy, FeedDecisionLogger logger) {
        if (posts == null || posts.isEmpty() || focusKeywords == null || focusKeywords.isEmpty()) {
            return posts;
        }

        logWithTrace("Applying Relevance Sort with keywords: " + focusKeywords +
                (focusWeights != null ? " weights: " + focusWeights : " (equal weights)"));

        // 1. Build TF-IDF index from current feed (with caching)
        TFIDFCalculator tfidfCalculator = new TFIDFCalculator(synonymDatabase);
        tfidfCalculator.setFuzzyMatchingEnabled(enableFuzzy);

        String corpusHash = getCorpusHash(posts);
        Set<String> currentIds = extractPostIds(posts);
        IdfCacheEntry cachedEntry = idfCache.get(corpusHash);

        // Check if cache is valid (same corpus)
        if (cachedEntry != null && cachedEntry.postIds.equals(currentIds)) {
            // Cache hit: use cached IDF map
            tfidfCalculator.setIdfMap(cachedEntry.idfMap);
            logWithTrace("Using cached IDF index for corpus hash: " + corpusHash);
        } else {
            // Cache miss: rebuild and cache
            tfidfCalculator.buildIDFIndex(posts);
            updateIdfCache(corpusHash, tfidfCalculator.getIdfMap(), currentIds);
        }

        // 2. Recreate reference vector from saved keywords (with weights if available)
        TFIDFCalculator.SparseVector referenceVector = FeedChefUtils.createReferenceVectorFromKeywords(focusKeywords,
                focusWeights);

        // 3. Calculate vectors for all posts
        Map<String, TFIDFCalculator.SparseVector> feedVectors = new HashMap<>();
        for (Status s : posts) {
            if (s.id != null) {
                feedVectors.put(s.id, tfidfCalculator.calculateTFIDFVector(s));
            }
        }

        // 4. Create relevance comparator and sort
        RelevanceComparator comparator = new RelevanceComparator(referenceVector, feedVectors, tfidfCalculator);

        // Apply similarity filter with dynamic inclusion for posts near threshold
        List<Status> filtered = new ArrayList<>();
        int droppedCount = 0;

        for (Status s : posts) {
            if (s.id == null)
                continue;

            double similarity = comparator.getScore(s.id);
            boolean keep = false;

            if (similarity >= FeedChefConstants.RELEVANCE_TARGET_THRESHOLD) {
                keep = true;
            } else if (similarity > FeedChefConstants.RELEVANCE_HARD_FLOOR) {
                // Dynamic Inclusion: Check for at least one strong shared keyword
                TFIDFCalculator.SparseVector candidateVector = feedVectors.get(s.id);
                if (candidateVector != null && hasSignificantSharedTerm(referenceVector, candidateVector)) {
                    keep = true;
                }
            }

            if (keep) {
                filtered.add(s);
            } else {
                droppedCount++;
            }
        }

        logWithTrace(String.format("Relevance Filter: kept %d, dropped %d (threshold=%.2f, floor=%.2f)",
                filtered.size(), droppedCount, FeedChefConstants.RELEVANCE_TARGET_THRESHOLD,
                FeedChefConstants.RELEVANCE_HARD_FLOOR));

        Collections.sort(filtered, comparator);

        // 5. Log top relevance results for debugging
        for (int i = 0; i < Math.min(5, filtered.size()); i++) {
            Status s = filtered.get(i);
            double score = comparator.getScore(s.id);
            logDebug(String.format("RELEVANCE_SORT rank=%d, similarity=%.3f, focus=%s, id=%s",
                    i + 1, score, focusKeywords, s.id));
        }

        return filtered;
    }

    /**
     * Helper for Dynamic Inclusion - checks for strong shared keywords (ignoring
     * fuzzy matches).
     */
    private boolean hasSignificantSharedTerm(TFIDFCalculator.SparseVector v1, TFIDFCalculator.SparseVector v2) {
        for (String term : v1.vector.keySet()) {
            // Ignore weak terms (synonyms/trigrams/low-weight keywords) for this check
            Double weight = v1.vector.get(term);
            if (weight == null || weight < FeedChefConstants.MIN_TERM_WEIGHT_FOR_SHARED_CHECK)
                continue;

            if (v2.vector.containsKey(term)) {
                return true; // Found a strong shared keyword
            }
        }
        return false;
    }

    /**
     * Generates a cache key for IDF index based on corpus IDs.
     */
    private String getCorpusHash(List<Status> posts) {
        if (posts == null || posts.isEmpty()) {
            return "empty";
        }

        Set<String> ids = new HashSet<>();
        for (Status s : posts) {
            Status content = s.reblog != null ? s.reblog : s;
            if (content.id != null) {
                ids.add(content.id);
            }
        }

        // Use size + first 10 sorted IDs for cache key (balance between uniqueness and
        // performance)
        return String.valueOf(ids.size()) + "_" + ids.stream()
                .sorted()
                .limit(10)
                .collect(java.util.stream.Collectors.joining("_"));
    }

    /**
     * Extracts all IDs from a list of posts.
     */
    private Set<String> extractPostIds(List<Status> posts) {
        Set<String> ids = new HashSet<>();
        for (Status s : posts) {
            Status content = s.reblog != null ? s.reblog : s;
            if (content.id != null) {
                ids.add(content.id);
            }
        }
        return ids;
    }

    private void updateIdfCache(String corpusHash, Map<String, Double> idfMap, Set<String> postIds) {
        // Store entry atomically with defensive copies to ensure thread safety
        // Eviction is handled automatically by the synchronized LinkedHashMap in
        // FeedEngineImpl
        idfCache.put(corpusHash, new IdfCacheEntry(
                new HashMap<>(idfMap),
                new HashSet<>(postIds)));
    }

    /**
     * Creates a chronological comparator for sorting statuses.
     */
    static Comparator<Status> createChronologicalComparator() {
        return (a, b) -> {
            Status contentA = a.reblog != null ? a.reblog : a;
            Status contentB = b.reblog != null ? b.reblog : b;
            if (contentB.createdAt == null)
                return -1;
            if (contentA.createdAt == null)
                return 1;
            return contentB.createdAt.compareTo(contentA.createdAt);
        };
    }

    /**
     * Creates a score-based comparator for sorting statuses.
     */
    static Comparator<Status> createScoreComparator(Map<String, Double> scoreMap,
            Function<Status, Double> fallback) {
        return (a, b) -> {
            Status contentA = a.reblog != null ? a.reblog : a;
            Status contentB = b.reblog != null ? b.reblog : b;
            Double scoreA = (contentA.id != null) ? scoreMap.get(contentA.id) : null;
            Double scoreB = (contentB.id != null) ? scoreMap.get(contentB.id) : null;

            if (scoreA == null)
                scoreA = fallback != null ? fallback.apply(a) : 0.0;
            if (scoreB == null)
                scoreB = fallback != null ? fallback.apply(b) : 0.0;

            // Primary sort: by algorithmic score (descending)
            int scoreComparison = Double.compare(scoreB, scoreA);
            if (scoreComparison != 0) {
                return scoreComparison;
            }

            // Tie-breaker 1: engagement (favorites + reblogs * 2.5 + replies * 1.5)
            // This ensures posts with higher engagement appear first when scores are tied
            double engagementA = (contentA.favouritesCount * 1.0) +
                    (contentA.reblogsCount * 2.5) +
                    (contentA.repliesCount * 1.5);
            double engagementB = (contentB.favouritesCount * 1.0) +
                    (contentB.reblogsCount * 2.5) +
                    (contentB.repliesCount * 1.5);

            int engagementComparison = Double.compare(engagementB, engagementA);
            if (engagementComparison != 0) {
                return engagementComparison;
            }

            // Tie-breaker 2: most recent first
            // Final deterministic tie-breaker
            if (contentB.createdAt == null)
                return -1;
            if (contentA.createdAt == null)
                return 1;
            return contentB.createdAt.compareTo(contentA.createdAt);
        };
    }

    /**
     * Logging helper methods.
     */
    private void logWithTrace(String message) {
        Log.d(TAG, "FEED_TRACE: " + message);
    }

    private void logDebug(String message) {
        Log.d(TAG, message);
    }

    /**
     * Calculates cohort statistics for Z-score normalization.
     */
    private Map<Integer, DecisionLog.CohortStats> calculateCohortStats(List<Status> input, java.time.Instant now) {
        Map<Integer, DecisionLog.CohortStats> statsMap = new HashMap<>();
        Map<Integer, List<Double>> cohortScores = new HashMap<>();

        // Define buckets to ensure they exist even if empty
        // 0: 0-2h, 1: 2-6h, 2: 6-12h, 3: 12h+
        for (int i = 0; i < 4; i++) {
            statsMap.put(i, new DecisionLog.CohortStats());
            statsMap.get(i).id = i;
            cohortScores.put(i, new ArrayList<>());
        }

        // Populate buckets
        for (Status s : input) {
            Status content = s.reblog != null ? s.reblog : s;
            long ageMinutes = 0;
            if (content.createdAt != null) {
                ageMinutes = java.time.temporal.ChronoUnit.MINUTES.between(content.createdAt, now);
            }

            // Handle future posts (negative age) by clamping to 0
            if (ageMinutes < 0)
                ageMinutes = 0;

            int cohortId = getCohortId(ageMinutes);

            // Calculate raw interaction score - MUST MATCH calculateScore logic for
            // consistency
            double interactionScore = (content.favouritesCount * 1.0) +
                    (content.reblogsCount * 2.5) +
                    (content.repliesCount * 1.5);

            cohortScores.get(cohortId).add(interactionScore);

            DecisionLog.CohortStats stats = statsMap.get(cohortId);
            stats.count++;

            // Update min/max age range for logging
            if (stats.count == 1) {
                stats.minAgeMinutes = ageMinutes;
                stats.maxAgeMinutes = ageMinutes;
            } else {
                stats.minAgeMinutes = Math.min(stats.minAgeMinutes, ageMinutes);
                stats.maxAgeMinutes = Math.max(stats.maxAgeMinutes, ageMinutes);
            }
        }

        // Compute stats
        for (int i = 0; i < 4; i++) {
            List<Double> scores = cohortScores.get(i);
            DecisionLog.CohortStats stats = statsMap.get(i);

            if (scores.isEmpty()) {
                stats.meanScore = 0.0;
                stats.stdDev = 1.0; // Avoid div by zero
            } else {
                double sum = 0.0;
                for (double val : scores) {
                    sum += val;
                }
                stats.meanScore = sum / scores.size();

                double sumSqDiff = 0.0;
                for (double val : scores) {
                    sumSqDiff += Math.pow(val - stats.meanScore, 2);
                }
                stats.stdDev = Math.sqrt(sumSqDiff / scores.size());

                // Avoid zero stdDev or very small stdDev
                if (stats.stdDev < 1.0) {
                    stats.stdDev = 1.0;
                }
            }
        }

        return statsMap;
    }

    private int getCohortId(long ageMinutes) {
        if (ageMinutes < 120)
            return 0; // 0-2h (Fresh)
        if (ageMinutes < 360)
            return 1; // 2-6h (Recent)
        if (ageMinutes < 720)
            return 2; // 6-12h (Shift)
        return 3; // 12h+ (Daily/Archive)
    }
}
