package org.joinmastodon.android.algorithm;

import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import org.joinmastodon.android.MastodonApp;
import org.joinmastodon.android.api.MastodonAPIController;
import org.joinmastodon.android.api.requests.timelines.GetHashtagTimeline;
import org.joinmastodon.android.api.requests.timelines.GetHomeTimeline;
import org.joinmastodon.android.api.requests.timelines.GetListTimeline;
import org.joinmastodon.android.api.requests.timelines.GetPublicTimeline;
import org.joinmastodon.android.model.FeedRecipe;
import org.joinmastodon.android.model.Status;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import me.grishka.appkit.api.Callback;
import me.grishka.appkit.api.ErrorResponse;

public class FeedEngineImpl implements FeedEngine {
    private static final String TAG = "FeedEngine";
    private final String accountID;
    private final NetworkReachCalculator networkReachCalculator;
    private final SimpleSentimentAnalyzer sentimentAnalyzer;
    private final TrendAnalyzer trendAnalyzer;
    private volatile boolean cancelled = false;
    private final Handler uiHandler = new Handler(Looper.getMainLooper());
    private final AtomicBoolean preloadInitiated = new AtomicBoolean(false);

    public FeedEngineImpl(String accountID) {
        this.accountID = accountID;
        this.networkReachCalculator = new NetworkReachCalculator(accountID);
        this.sentimentAnalyzer = new SimpleSentimentAnalyzer();
        this.trendAnalyzer = new TrendAnalyzer();
        // Load sentiment dictionaries if context is available
        if (MastodonApp.context != null) {
            sentimentAnalyzer.loadFromResources(MastodonApp.context);
        }
        // Preload is now triggered asynchronously via initPreload() to avoid blocking the main thread
    }

    /**
     * Initializes preloading of network reach data in a background thread.
     * This method is safe to call multiple times; preload will only run once.
     * Should be called after construction to prepare the network reach calculator.
     */
    public void initPreload() {
        if (preloadInitiated.compareAndSet(false, true)) {
            MastodonAPIController.runInBackground(() -> {
                try {
                    networkReachCalculator.preloadFirstDegree();
                } catch (Exception e) {
                    Log.e(TAG, "Error preloading network reach data", e);
                }
            });
        }
    }

    @Override
    public void processFeed(FeedRecipe recipe, FeedEngineCallback callback) {
        processFeed(recipe, null, 80, callback);
    }

    @Override
    public void processFeed(FeedRecipe recipe, String maxID, int count, FeedEngineCallback callback) {
        cancelled = false;
        // Run on a separate thread to allow blocking waits for API calls
        new Thread(() -> {
            FeedDecisionLogger logger = new FeedDecisionLogger(recipe.id);
            try {
                if (cancelled) return;

                // STAGE 1: PANTRY
                logger.startPantry();
                List<Status> pantry = fetchPantry(recipe.pantry, maxID, count, logger);
                reportStage(Stage.PANTRY, pantry, callback);

                if (cancelled) return;

                // STAGE 2: DIET
                logger.setDietInputCount(pantry.size());
                List<Status> diet = applyDiet(pantry, recipe.diet, logger);
                
                // Apply Network Reach Filter
                if (recipe.pantry.networkReach != null && recipe.pantry.networkReach.enabled) {
                    diet = applyNetworkReachFilter(diet, recipe.pantry.networkReach, logger);
                }
                logger.setDietOutputCount(diet.size());
                
                reportStage(Stage.DIET, diet, callback);

                if (cancelled) return;

                // STAGE 3: KITCHEN
                logger.setKitchenInputCount(diet.size());
                List<Status> kitchen = applyKitchen(diet, recipe.kitchen, logger);
                logger.setKitchenOutputCount(kitchen.size());
                logger.updateKitchenRanks(kitchen);
                
                // Store original size before limiting for pagination detection
                int originalKitchenSize = kitchen.size();
                
                // Limit results to requested count for pagination
                if (count > 0 && kitchen.size() > count) {
                    kitchen = kitchen.subList(0, count);
                }
                
                reportStage(Stage.KITCHEN, kitchen, callback);

                if (cancelled) return;
                
                logger.persist();
                final List<Status> finalKitchen = kitchen;
                uiHandler.post(() -> callback.onComplete(finalKitchen));

            } catch (Exception e) {
                Log.e(TAG, "Error processing feed", e);
                uiHandler.post(() -> callback.onError(e));
            }
        }).start();
    }

    @Override
    public void cancel() {
        cancelled = true;
    }

    private void reportStage(Stage stage, List<Status> data, FeedEngineCallback callback) {
        uiHandler.post(() -> callback.onStageComplete(stage, data));
    }

    private List<Status> fetchPantry(FeedRecipe.PantryConfig config, FeedDecisionLogger logger) throws InterruptedException {
        return fetchPantry(config, null, 80, logger);
    }

    private List<Status> fetchPantry(FeedRecipe.PantryConfig config, String maxID, int count, FeedDecisionLogger logger) throws InterruptedException {
        List<Status> aggregated = Collections.synchronizedList(new ArrayList<>());
        
        // Determine number of tasks
        int hashtagCount = (config.hashtagsInclude != null) ? Math.min(config.hashtagsInclude.size(), 3) : 0;
        int totalTasks = 1 + hashtagCount; // 1 for scope + hashtags
        
        CountDownLatch latch = new CountDownLatch(totalTasks);

        // 1. Main Scope Fetch
        fetchScope(config, maxID, count, aggregated, latch);

        // 2. Hashtags Fetch (only on first page, not when paginating)
        if (hashtagCount > 0 && maxID == null) {
            for (int i = 0; i < hashtagCount; i++) {
                fetchHashtag(config.hashtagsInclude.get(i), null, count, aggregated, latch);
                // Small delay to respect rate limits if needed
                if (i < hashtagCount - 1) Thread.sleep(1000);
            }
        } else {
            // When paginating, skip hashtag fetches and just count down
            for (int i = 0; i < hashtagCount; i++) {
                latch.countDown();
            }
        }
        
        // Wait for all API calls
        latch.await(30, TimeUnit.SECONDS);

        int fetchedCount = aggregated.size();

        // Deduplicate
        LinkedHashSet<String> seenIds = new LinkedHashSet<>();
        List<Status> unique = new ArrayList<>();
        
        synchronized (aggregated) {
            for (Status s : aggregated) {
                if (seenIds.add(s.id)) {
                    unique.add(s);
                }
            }
        }

        int deduplicatedCount = unique.size();

        // Filter by hashtags if specified
        if (config.hashtagsInclude != null && !config.hashtagsInclude.isEmpty()) {
            List<Status> filtered = new ArrayList<>();
            for (Status s : unique) {
                if (hasMatchingHashtag(s, config.hashtagsInclude)) {
                    filtered.add(s);
                }
            }
            logger.endPantry(fetchedCount, deduplicatedCount, filtered.size());
            return filtered;
        }

        logger.endPantry(fetchedCount, deduplicatedCount, unique.size());
        return unique;
    }

    private void fetchScope(FeedRecipe.PantryConfig config, List<Status> result, CountDownLatch latch) {
        fetchScope(config, null, 80, result, latch);
    }

    private void fetchScope(FeedRecipe.PantryConfig config, String maxID, int count, List<Status> result, CountDownLatch latch) {
        Callback<List<Status>> cb = new Callback<>() {
             @Override
             public void onSuccess(List<Status> items) {
                 if (items != null) result.addAll(items);
                 latch.countDown();
             }
             @Override
             public void onError(ErrorResponse error) {
                 Log.w(TAG, "Error fetching scope: " + error);
                 latch.countDown();
             }
        };
        
        switch (config.scope) {
            case "home":
                new GetHomeTimeline(maxID, null, count, null, null).setCallback(cb).exec(accountID);
                break;
            case "local":
                new GetPublicTimeline(true, false, maxID, null, count, null, null).setCallback(cb).exec(accountID);
                break;
            case "federated":
                new GetPublicTimeline(false, false, maxID, null, count, null, null).setCallback(cb).exec(accountID);
                break;
            case "list":
                if (config.listId != null)
                    new GetListTimeline(config.listId, maxID, null, count, null, null).setCallback(cb).exec(accountID);
                else 
                    latch.countDown();
                break;
            default:
                latch.countDown();
        }
    }

    /**
     * Normaliza uma hashtag removendo o '#' do início (se presente) e convertendo para lowercase.
     * Isso garante que hashtags como "#ux" sejam tratadas como "ux" para comparação e busca.
     */
    private String normalizeHashtag(String tag) {
        if (tag == null) return null;
        String normalized = tag.trim();
        // Remove '#' do início se presente
        if (normalized.startsWith("#")) {
            normalized = normalized.substring(1);
        }
        return normalized.toLowerCase();
    }

    private void fetchHashtag(String tag, List<Status> result, CountDownLatch latch) {
        fetchHashtag(tag, null, 80, result, latch);
    }

    private void fetchHashtag(String tag, String maxID, int count, List<Status> result, CountDownLatch latch) {
        // Normalizar hashtag removendo '#' antes de buscar na API
        String normalizedTag = normalizeHashtag(tag);
        if (normalizedTag == null || normalizedTag.isEmpty()) {
            Log.w(TAG, "Invalid hashtag: " + tag);
            latch.countDown();
            return;
        }
        
        new GetHashtagTimeline(normalizedTag, maxID, null, count, null, null, null, false, null).setCallback(new Callback<>() {
             @Override
             public void onSuccess(List<Status> items) {
                 if (items != null) result.addAll(items);
                 latch.countDown();
             }
             @Override
             public void onError(ErrorResponse error) {
                 Log.w(TAG, "Error fetching hashtag " + normalizedTag + ": " + error);
                 latch.countDown();
             }
        }).exec(accountID);
    }

    private boolean hasMatchingHashtag(Status status, List<String> requiredHashtags) {
        if (requiredHashtags == null || requiredHashtags.isEmpty()) {
            return true; // Se não há hashtags requeridas, aceita qualquer post
        }

        Status contentStatus = status.reblog != null ? status.reblog : status;

        if (contentStatus.tags == null || contentStatus.tags.isEmpty()) {
            return false; // Post sem tags não pode ter hashtags requeridas
        }

        // Normalizar hashtags requeridas removendo '#' e convertendo para lowercase
        List<String> normalizedRequired = new ArrayList<>();
        for (String tag : requiredHashtags) {
            String normalized = normalizeHashtag(tag);
            if (normalized != null && !normalized.isEmpty()) {
                normalizedRequired.add(normalized);
            }
        }

        if (normalizedRequired.isEmpty()) {
            return true; // Lista vazia após normalização = aceita tudo
        }

        // Verificar se alguma tag do post corresponde às requeridas
        for (org.joinmastodon.android.model.Hashtag postTag : contentStatus.tags) {
            if (postTag.name != null) {
                String normalizedPostTag = postTag.name.toLowerCase();
                if (normalizedRequired.contains(normalizedPostTag)) {
                    return true; // Encontrou match
                }
            }
        }

        return false; // Nenhuma hashtag correspondeu
    }

    private List<Status> applyDiet(List<Status> input, FeedRecipe.DietConfig config, FeedDecisionLogger logger) {
        List<Status> result = new ArrayList<>();
        for (Status status : input) {
            if (passDiet(status, config, logger)) {
                result.add(status);
            }
        }
        return result;
    }

    private boolean passDiet(Status status, FeedRecipe.DietConfig config, FeedDecisionLogger logger) {
        Status contentStatus = status.reblog != null ? status.reblog : status;

        if (config == null) return true;
        
        Map<String, Object> passedChecks = new HashMap<>();

        // 1. Keyword Blocklist
        if (config.keywordBlocklist != null && !config.keywordBlocklist.isEmpty()) {
            String content = contentStatus.content != null ? contentStatus.content.toLowerCase() : "";
            String spoiler = contentStatus.spoilerText != null ? contentStatus.spoilerText.toLowerCase() : "";
            for (String word : config.keywordBlocklist) {
                String w = word.toLowerCase();
                if (content.contains(w) || spoiler.contains(w)) {
                    logger.logDietDecision(status, "FILTERED", "keyword_blocklist", "matched: '" + word + "'");
                    return false;
                }
            }
        }
        passedChecks.put("keyword_blocklist", "pass");

        if (config.hardFilters == null) {
            logger.logDietPassed(status, passedChecks);
            return true;
        }

        // 2. Alt Text Gate
        if (config.hardFilters.mustHaveAltText) {
            if (contentStatus.mediaAttachments != null && !contentStatus.mediaAttachments.isEmpty()) {
                for (org.joinmastodon.android.model.Attachment att : contentStatus.mediaAttachments) {
                    if (att.description == null || att.description.trim().isEmpty()) {
                        logger.logDietDecision(status, "FILTERED", "must_have_alt_text", "missing alt text");
                        return false;
                    }
                }
            }
        }
        passedChecks.put("must_have_alt_text", config.hardFilters.mustHaveAltText);

        // 3. Sensitive Media
        if (config.hardFilters.noSensitiveMedia) {
            if (contentStatus.sensitive) {
                logger.logDietDecision(status, "FILTERED", "no_sensitive_media", "is sensitive");
                return false;
            }
        }
        passedChecks.put("no_sensitive_media", config.hardFilters.noSensitiveMedia);

        // 4. Min Content Length
        if (config.hardFilters.minContentLength > 0) {
            String text = contentStatus.getStrippedText();
            if (text == null || text.length() < config.hardFilters.minContentLength) {
                logger.logDietDecision(status, "FILTERED", "min_content_length", 
                    "length " + (text == null ? 0 : text.length()) + " < " + config.hardFilters.minContentLength);
                return false;
            }
        }
        passedChecks.put("min_content_length", config.hardFilters.minContentLength);

        // 5. Positive Only Filter
        if (config.hardFilters.positiveOnly) {
            double sentiment = sentimentAnalyzer.analyzeSentiment(contentStatus);
            if (sentiment < 0.0) {
                logger.logDietDecision(status, "FILTERED", "positive_only", "sentiment " + sentiment + " < 0");
                return false; // Filter out negative posts
            }
            passedChecks.put("sentiment", sentiment);
        }

        logger.logDietPassed(status, passedChecks);
        return true;
    }

    private List<Status> applyNetworkReachFilter(List<Status> input, FeedRecipe.NetworkReachConfig config, FeedDecisionLogger logger) {
        if (!config.enabled || config.maxDegrees == null) return input;

        // Wait for cache to be ready (with timeout)
        boolean cacheReady = networkReachCalculator.awaitCacheReady();
        boolean hasData = networkReachCalculator.hasCacheData();
        
        boolean fallbackActive = false;
        
        if (!cacheReady) {
            Log.w(TAG, "Network reach cache not ready after timeout.");
            // Fallback: if not ready and strict mode (includeUnknown=false), we temporarily include unknown
            // to avoid empty feed due to timeout.
            if (!config.includeUnknown) {
                Log.w(TAG, "Fallback activated: including unknown posts temporarily due to cache timeout");
                fallbackActive = true;
            }
        } else if (!hasData) {
            Log.w(TAG, "Network reach cache ready but has no data (possible error or empty following).");
            // Fallback: if cache is ready but empty (likely due to error) and strict mode, 
            // we should also fallback to avoid empty feed.
            if (!config.includeUnknown) {
                Log.w(TAG, "Fallback activated: including unknown posts temporarily due to empty cache/error");
                fallbackActive = true;
            }
        }

        List<Status> result = new ArrayList<>();
        int maxDegrees = config.maxDegrees;
        int includedCount = 0;
        int excludedCount = 0;
        int unknownCount = 0;
        int unknownIncluded = 0;
        int unknownExcluded = 0;

        // Determine behavior for unknown degrees based on config and fallback
        // If cache is NOT ready and includeUnknown is false, we normally exclude unknowns (strict mode)
        // But if fallbackActive is true, we include them.
        boolean includeUnknownDegrees = config.includeUnknown || fallbackActive;

        for (Status status : input) {
            Status contentStatus = status.reblog != null ? status.reblog : status;
            if (contentStatus.account == null || contentStatus.account.id == null) {
                // Skip posts with invalid account info
                excludedCount++;
                logger.logDietDecision(status, "FILTERED", "network_reach", "invalid account");
                continue;
            }
            
            String authorId = contentStatus.account.id;

            if (config.includeSelf && authorId.equals(accountID)) {
                result.add(status);
                includedCount++;
                logger.logDietPassed(status, Map.of("network_reach", "self"));
                continue;
            }

            int degrees = networkReachCalculator.calculateDegrees(authorId, maxDegrees);

            if (degrees == -1) {
                // Unknown degree - use configured behavior
                unknownCount++;
                if (includeUnknownDegrees) {
                    result.add(status);
                    unknownIncluded++;
                    if (fallbackActive) {
                         logger.logDietPassed(status, Map.of("network_reach", "unknown (fallback included)"));
                    } else {
                         logger.logDietPassed(status, Map.of("network_reach", "unknown (included)"));
                    }
                } else {
                    unknownExcluded++;
                    logger.logDietDecision(status, "FILTERED", "network_reach", "unknown degree (excluded)");
                }
            } else if (degrees <= maxDegrees) {
                result.add(status);
                includedCount++;
                logger.logDietPassed(status, Map.of("network_reach", degrees));
            } else {
                excludedCount++;
                logger.logDietDecision(status, "FILTERED", "network_reach", "degree " + degrees + " > " + maxDegrees);
            }
        }
        
        NetworkReachCalculator.CacheStatus cacheStatus = networkReachCalculator.getCacheStatus();
        
        Log.i(TAG, String.format(
            "Network reach filter: cache=%s, fallback=%s. Stats: %d included, %d excluded, %d unknown (%d included, %d excluded). Config includeUnknown=%s", 
            cacheStatus, fallbackActive,
            includedCount, excludedCount, unknownCount, unknownIncluded, unknownExcluded, config.includeUnknown));
        
        return result;
    }

    private List<Status> applyKitchen(List<Status> input, FeedRecipe.KitchenConfig config, FeedDecisionLogger logger) {
        if (config == null) return input;

        List<StatusWithScore> scored = new ArrayList<>();
        java.time.Instant now = java.time.Instant.now();

        // 0. Analyze trends if trending modifier is enabled
        Map<String, Double> trendScores = null;
        FeedRecipe.KitchenConfig.Modifier trendingMod = null;
        if (config.modifiers != null) {
            for (FeedRecipe.KitchenConfig.Modifier mod : config.modifiers) {
                if ("trending".equals(mod.type)) {
                    trendingMod = mod;
                    int timeWindow = (mod.timeWindowHours != null && mod.timeWindowHours > 0) ? mod.timeWindowHours : 24;
                    trendScores = trendAnalyzer.analyzeTrends(input, timeWindow);
                    break;
                }
            }
        }

        // 1. Calculate Scores
        for (Status s : input) {
            double score = calculateScore(s, config, now, trendScores, trendingMod, logger);
            scored.add(new StatusWithScore(s, score));
        }

        // 2. Apply Percentile Threshold
        if (config.modifiers != null) {
            for (FeedRecipe.KitchenConfig.Modifier mod : config.modifiers) {
                if ("heat".equals(mod.type) && mod.percentileThreshold != null) {
                    double threshold = calculatePercentile(scored, mod.percentileThreshold);
                    scored.removeIf(sws -> sws.score < threshold);
                }
            }
        }
        
        // Unwrap scored for clustering steps
        List<Status> currentList = new ArrayList<>();
        for (StatusWithScore sws : scored) {
            currentList.add(sws.status);
        }
        
        // NEW: Apply Clustering and Diversity
        if (config.modifiers != null) {
            for (FeedRecipe.KitchenConfig.Modifier mod : config.modifiers) {
                if ("similarity_cluster".equals(mod.type)) {
                    currentList = applySimilarityClustering(currentList, mod);
                } else if ("diversity".equals(mod.type)) {
                    currentList = applyDiversity(currentList, mod);
                }
            }
        }

        // 3. Sort
        final List<Status> finalList = currentList;
        if ("chronological".equals(config.baseSort)) {
            Collections.sort(finalList, (a, b) -> {
                Status contentA = a.reblog != null ? a.reblog : a;
                Status contentB = b.reblog != null ? b.reblog : b;
                if (contentB.createdAt == null) return -1;
                if (contentA.createdAt == null) return 1;
                return contentB.createdAt.compareTo(contentA.createdAt);
            });
        } else {
            // Default to score - create a map for quick score lookup
            Map<String, Double> scoreMap = new HashMap<>();
            for (StatusWithScore sws : scored) {
                Status content = sws.status.reblog != null ? sws.status.reblog : sws.status;
                if (content.id != null) {
                    scoreMap.put(content.id, sws.score);
                }
            }
            
            // Use cached scores when available, otherwise recalculate
            final Map<String, Double> finalTrendScores = trendScores;
            final FeedRecipe.KitchenConfig.Modifier finalTrendingMod = trendingMod;
            Collections.sort(finalList, (a, b) -> {
                Status contentA = a.reblog != null ? a.reblog : a;
                Status contentB = b.reblog != null ? b.reblog : b;
                Double scoreA = (contentA.id != null) ? scoreMap.get(contentA.id) : null;
                Double scoreB = (contentB.id != null) ? scoreMap.get(contentB.id) : null;
                
                // If scores not in cache (e.g., from clustering/diversity), recalculate without logging
                if (scoreA == null) scoreA = calculateScore(a, config, now, finalTrendScores, finalTrendingMod, null);
                if (scoreB == null) scoreB = calculateScore(b, config, now, finalTrendScores, finalTrendingMod, null);
                
                return Double.compare(scoreB, scoreA);
            });
        }

        return finalList;
    }
    
    private List<Status> applySimilarityClustering(List<Status> posts, FeedRecipe.KitchenConfig.Modifier mod) {
        if (posts.size() < 5) return posts;
        
        PostSimilarityCalculator simCalc = new PostSimilarityCalculator();
        simCalc.prepare(posts);
        
        KMeansClustering clustering = new KMeansClustering();
        int k = Math.max(1, posts.size() / 5); 
        
        List<PostCluster> clusters = clustering.cluster(posts, k, simCalc);
        
        ClusterSelector selector = new ClusterSelector();
        int maxPerCluster = mod.maxPerCluster != null ? mod.maxPerCluster : 1;
        String strategy = mod.clusterStrategy != null ? mod.clusterStrategy : "best_score";
        
        return selector.selectDiversePosts(clusters, maxPerCluster, strategy);
    }
    
    private List<Status> applyDiversity(List<Status> posts, FeedRecipe.KitchenConfig.Modifier mod) {
        if (posts.isEmpty()) return posts;
        
        List<Status> result = new ArrayList<>();
        Map<String, Integer> authorCounts = new HashMap<>();
        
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
                 result.add(s);
             }
        }
        return result;
    }

    /**
     * Valida um valor double, garantindo que não seja NaN, Infinity ou negativo quando não permitido.
     * 
     * @param value Valor a validar
     * @param allowNegative Se true, permite valores negativos (mas ainda valida NaN/Infinity)
     * @param defaultValue Valor padrão a retornar se o valor for inválido
     * @return Valor validado ou defaultValue se inválido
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

    private double calculateScore(Status status, FeedRecipe.KitchenConfig config, java.time.Instant now, 
                                  Map<String, Double> trendScores, FeedRecipe.KitchenConfig.Modifier trendingMod,
                                  FeedDecisionLogger logger) {
        Status content = status.reblog != null ? status.reblog : status;
        double score = (content.favouritesCount * 1.0) + (content.reblogsCount * 2.5) + (content.repliesCount * 1.5);
        
        // Validar score base
        score = validateDouble(score, false, 0.0);
        
        DecisionLog.ScoreBreakdown breakdown = new DecisionLog.ScoreBreakdown();
        breakdown.base = score;

        if (config.modifiers != null) {
            for (FeedRecipe.KitchenConfig.Modifier mod : config.modifiers) {
                if ("freshness".equals(mod.type) && mod.decayMinutes != null && mod.decayMinutes > 0 && content.createdAt != null) {
                    long ageMinutes = java.time.temporal.ChronoUnit.MINUTES.between(content.createdAt, now);
                    // Linear decay: Factor decreases from 1.0 to 0.0 over decayMinutes
                    // Proteger contra divisão por zero e valores negativos de ageMinutes
                    if (ageMinutes < 0) {
                        // Post do futuro - tratar como muito recente (factor = 1.0)
                        breakdown.freshnessFactor = 1.0;
                        Log.v(TAG, String.format("KITCHEN freshness: id=%s age=%d min (future post), factor=1.0",
                                status.id, ageMinutes));
                    } else {
                        double factor = Math.max(0.0, Math.min(1.0, 1.0 - ((double)ageMinutes / mod.decayMinutes)));
                        // Validar factor antes de usar
                        factor = validateDouble(factor, false, 1.0);
                        score *= factor;
                        // Validar score após multiplicação
                        score = validateDouble(score, false, breakdown.base);
                        breakdown.freshnessFactor = factor;
                        Log.v(TAG, String.format("KITCHEN freshness: id=%s age=%d min, decay=%d min, factor=%.2f",
                                status.id, ageMinutes, mod.decayMinutes, factor));
                    }
                }
                if ("sentiment_boost".equals(mod.type) && mod.sentimentBoost != null) {
                    double sentiment = sentimentAnalyzer.analyzeSentiment(content);
                    // Validar sentiment antes de usar
                    sentiment = validateDouble(sentiment, true, 0.0);
                    
                    // Validar mod.sentimentBoost
                    double validSentimentBoost = validateDouble(mod.sentimentBoost, false, 0.0);
                    
                    if (sentiment > 0.0 && validSentimentBoost > 0.0) {
                        // Boost proportional to sentiment: score *= (1.0 + sentiment * boost)
                        // Example: sentiment=0.5, boost=0.2 -> score *= 1.1 (10% boost)
                        double boost = 1.0 + (sentiment * validSentimentBoost);
                        // Validar boost antes de usar
                        boost = validateDouble(boost, false, 1.0);
                        score *= boost;
                        // Validar score após multiplicação
                        score = validateDouble(score, false, breakdown.base);
                        breakdown.sentimentBoost = boost;
                        Log.v(TAG, String.format("KITCHEN sentiment: id=%s sentiment=%.2f, boost_mult=%.2f, result=%.2f",
                                status.id, sentiment, validSentimentBoost, boost));
                    } else {
                        Log.v(TAG, String.format("KITCHEN sentiment: id=%s sentiment=%.2f (not boosted, <= 0.0 or invalid)",
                                status.id, sentiment));
                    }
                }
                if ("trending".equals(mod.type) && trendScores != null && !trendScores.isEmpty()) {
                    double postTrendScore = trendAnalyzer.getPostTrendScore(status, trendScores);
                    // Validar postTrendScore antes de usar
                    postTrendScore = validateDouble(postTrendScore, false, 0.0);
                    
                    double threshold = (mod.growthThreshold != null && mod.growthThreshold > 0.0) ? mod.growthThreshold : 0.3;
                    // Validar threshold
                    threshold = validateDouble(threshold, false, 0.3);
                    
                    if (postTrendScore >= threshold) {
                        // Apply boost proportional to trend score
                        // Example: trendScore=0.8 -> boost of 80% (score *= 1.8)
                        double boost = 1.0 + postTrendScore;
                        // Validar boost antes de usar
                        boost = validateDouble(boost, false, 1.0);
                        score *= boost;
                        // Validar score após multiplicação
                        score = validateDouble(score, false, breakdown.base);
                        breakdown.trendBoost = boost;
                        Log.v(TAG, String.format("KITCHEN trending: id=%s trend_score=%.2f, threshold=%.2f, boost=%.2f",
                                status.id, postTrendScore, threshold, boost));
                    } else {
                        Log.v(TAG, String.format("KITCHEN trending: id=%s trend_score=%.2f, threshold=%.2f (not boosted, below threshold)",
                                status.id, postTrendScore, threshold));
                    }
                } else if ("trending".equals(mod.type)) {
                    Log.v(TAG, String.format("KITCHEN trending: id=%s (not analyzed: trendScores=%s)",
                            status.id, trendScores == null ? "null" : "empty"));
                }
                // connection bonus not implemented yet
            }
        }
        
        // Validar score final antes de atribuir
        score = validateDouble(score, false, breakdown.base);
        breakdown.finalScore = score;
        
        if (logger != null) {
            logger.logKitchenScore(status, breakdown);
        }
        
        return score;
    }

    private double calculatePercentile(List<StatusWithScore> items, int percentile) {
        if (items.isEmpty()) return 0;
        if (percentile <= 0) return -1.0; // Cool (show all) -1 ensures score >= 0 passes

        List<Double> scores = new ArrayList<>();
        for (StatusWithScore item : items) {
            scores.add(item.score);
        }
        
        if (percentile >= 100) {
            return Collections.max(scores);
        }
        
        Collections.sort(scores);
        int index = (int) Math.ceil(percentile / 100.0 * scores.size()) - 1;
        return scores.get(Math.max(0, index));
    }

    private static class StatusWithScore {
        Status status;
        double score;
        StatusWithScore(Status s, double sc) { status = s; score = sc; }
    }
}
