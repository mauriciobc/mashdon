package org.joinmastodon.android.algorithm;

import android.util.Log;

import org.joinmastodon.android.model.FeedRecipe;
import org.joinmastodon.android.model.Status;
import org.joinmastodon.android.ui.text.HtmlParser;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.Pattern;

/**
 * Filters statuses based on diet configuration (hard filters and keyword
 * blocklist).
 * 
 * This class implements the DIET stage of feed processing:
 * - Keyword blocklist filtering
 * - Hard filters (media requirements, alt text, sensitive content, content
 * length, sentiment)
 * - Network reach filtering
 * - Fallback strategies when filters are too restrictive
 */
class DietFilter {
    private static final String TAG = "FeedChef_Diet";

    private final String accountID;
    private final NetworkReachCalculator networkReachCalculator;
    private final SimpleSentimentAnalyzer sentimentAnalyzer;
    private final AtomicReference<List<Pattern>> keywordBlocklistPatternsRef;
    private final Map<String, SentimentCacheEntry> sentimentCache;

    /**
     * Creates a new DietFilter instance.
     * 
     * @param accountID                   Account ID for network reach calculations
     * @param networkReachCalculator      Network reach calculator
     * @param sentimentAnalyzer           Sentiment analyzer
     * @param keywordBlocklistPatternsRef Thread-safe reference to keyword blocklist
     *                                    patterns
     * @param sentimentCache              Cache for sentiment analysis results
     */
    DietFilter(String accountID, NetworkReachCalculator networkReachCalculator,
            SimpleSentimentAnalyzer sentimentAnalyzer,
            AtomicReference<List<Pattern>> keywordBlocklistPatternsRef,
            Map<String, SentimentCacheEntry> sentimentCache) {
        this.accountID = accountID;
        this.networkReachCalculator = networkReachCalculator;
        this.sentimentAnalyzer = sentimentAnalyzer;
        this.keywordBlocklistPatternsRef = keywordBlocklistPatternsRef;
        this.sentimentCache = sentimentCache;
    }

    /**
     * Applies diet filters to a list of statuses.
     * 
     * @param input  List of statuses to filter
     * @param config Diet configuration (filters to apply)
     * @param logger Decision logger for tracking filter decisions
     * @return Filtered list of statuses
     */
    List<Status> applyDiet(List<Status> input, FeedRecipe.DietConfig config, FeedDecisionLogger logger) {
        List<Status> result = new ArrayList<>();
        for (Status status : input) {
            if (passDiet(status, config, logger, false)) {
                result.add(status);
            }
        }

        // Log warning if filters are too restrictive
        if (!input.isEmpty() && result.isEmpty()) {
            Log.w(TAG, String.format(
                    "Diet filters removed all %d posts. This may indicate filters are too restrictive.", input.size()));
            if (config != null && config.hardFilters != null) {
                Log.w(TAG, String.format(
                        "Active filters: positiveOnly=%s, mustHaveAltText=%s, noSensitiveMedia=%s, minContentLength=%d, keywordBlocklist=%d items",
                        config.hardFilters.positiveOnly, config.hardFilters.mustHaveAltText,
                        config.hardFilters.noSensitiveMedia, config.hardFilters.minContentLength,
                        config.keywordBlocklist != null ? config.keywordBlocklist.size() : 0));
            }
        } else if (!input.isEmpty() && result.size() < input.size() * 0.1) {
            // Warn if less than 10% of posts passed filters
            Log.w(TAG,
                    String.format(
                            "Diet filters removed %d/%d posts (%.1f%% pass rate). Filters may be too restrictive.",
                            input.size() - result.size(), input.size(), (result.size() * 100.0 / input.size())));
        }

        return result;
    }

    /**
     * Checks if a status passes diet filters.
     * 
     * @param status               The status to check
     * @param config               Diet configuration
     * @param logger               Decision logger
     * @param skipKeywordBlocklist If true, skips keyword blocklist check (for
     *                             fallback)
     * @return true if status passes all filters
     */
    private boolean passDiet(Status status, FeedRecipe.DietConfig config, FeedDecisionLogger logger,
            boolean skipKeywordBlocklist) {
        Status contentStatus = status.reblog != null ? status.reblog : status;

        if (config == null)
            return true;

        Map<String, Object> passedChecks = new HashMap<>();

        // 1. Keyword Blocklist (Word Boundary Matching)
        // Use pre-compiled patterns to avoid recompilation in hot loop
        // Skip if fallback mode is active
        List<Pattern> keywordBlocklistPatterns = keywordBlocklistPatternsRef.get();
        if (!skipKeywordBlocklist && !keywordBlocklistPatterns.isEmpty()) {
            // Sanitize HTML before processing to prevent XSS if content is used in logs/UI
            String content = contentStatus.content != null
                    ? HtmlParser.strip(contentStatus.content).toLowerCase()
                    : "";
            String spoiler = contentStatus.spoilerText != null
                    ? HtmlParser.strip(contentStatus.spoilerText).toLowerCase()
                    : "";

            for (Pattern pattern : keywordBlocklistPatterns) {
                if (pattern.matcher(content).find() || pattern.matcher(spoiler).find()) {
                    logger.logDietDecision(status, "FILTERED", "keyword_blocklist", "matched pattern");
                    return false;
                }
            }
        }
        passedChecks.put("keyword_blocklist", skipKeywordBlocklist ? "skipped" : "pass");

        if (config.hardFilters == null) {
            logger.logDietPassed(status, passedChecks);
            return true;
        }

        // 2. Must Have Media
        if (config.hardFilters.mustHaveMedia) {
            if (contentStatus.mediaAttachments == null || contentStatus.mediaAttachments.isEmpty()) {
                logger.logDietDecision(status, "FILTERED", "must_have_media", "no media attachments");
                return false;
            }
        }
        passedChecks.put("must_have_media", config.hardFilters.mustHaveMedia);

        // 3. Alt Text Gate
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

        // 4. Sensitive Media
        if (config.hardFilters.noSensitiveMedia) {
            if (contentStatus.sensitive) {
                logger.logDietDecision(status, "FILTERED", "no_sensitive_media", "is sensitive");
                return false;
            }
        }
        passedChecks.put("no_sensitive_media", config.hardFilters.noSensitiveMedia);

        // 5. Min Content Length
        if (config.hardFilters.minContentLength > 0) {
            String text = contentStatus.getStrippedText();
            if (text == null || text.length() < config.hardFilters.minContentLength) {
                logger.logDietDecision(status, "FILTERED", "min_content_length",
                        "length " + (text == null ? 0 : text.length()) + " < " + config.hardFilters.minContentLength);
                return false;
            }
        }
        passedChecks.put("min_content_length", config.hardFilters.minContentLength);

        // 6. Positive Only Filter
        if (config.hardFilters.positiveOnly) {
            double sentiment = getCachedSentiment(status);
            if (sentiment < 0.0) {
                logger.logDietDecision(status, "FILTERED", "positive_only", "sentiment " + sentiment + " < 0");
                return false; // Filter out negative posts
            }
            passedChecks.put("sentiment", sentiment);
        }

        logger.logDietPassed(status, passedChecks);
        return true;
    }

    /**
     * Checks if a status passes diet filters (public API with default
     * skipKeywordBlocklist=false).
     * 
     * @param status The status to check
     * @param config Diet configuration
     * @param logger Decision logger
     * @return true if status passes all filters
     */
    private boolean passDiet(Status status, FeedRecipe.DietConfig config, FeedDecisionLogger logger) {
        return passDiet(status, config, logger, false);
    }

    /**
     * Checks if a status passes diet filters excluding keyword blocklist.
     * Used for fallback when blocklist is too restrictive.
     * 
     * @param status The status to check
     * @param config Diet configuration
     * @param logger Decision logger
     * @return true if status passes all filters (except keyword blocklist)
     */
    private boolean passDietWithoutKeywordBlocklist(Status status, FeedRecipe.DietConfig config,
            FeedDecisionLogger logger) {
        return passDiet(status, config, logger, true);
    }

    /**
     * Applies fallback strategy when diet filters remove all posts.
     * Progressively relaxes filters to recover posts:
     * 1. Remove keyword blocklist only
     * 2. Keep hard filters but remove blocklist
     *
     * @param inputPosts Original posts before filtering
     * @param config     Diet configuration
     * @param logger     Decision logger
     * @return Posts after applying relaxed filters, or empty list if no recovery
     *         possible
     */
    List<Status> applyFallbackIfEmpty(List<Status> inputPosts, FeedRecipe.DietConfig config,
            FeedDecisionLogger logger) {
        if (inputPosts == null || inputPosts.isEmpty() || config == null) {
            return new ArrayList<>();
        }

        // Fallback 1: Remove keyword blocklist only, keep all hard filters
        if (config.keywordBlocklist != null && !config.keywordBlocklist.isEmpty()) {
            List<Status> fallback1 = new ArrayList<>();
            for (Status status : inputPosts) {
                // Create a temporary config without keyword blocklist
                if (passDietWithoutKeywordBlocklist(status, config, logger)) {
                    fallback1.add(status);
                }
            }

            if (!fallback1.isEmpty()) {
                Log.i(TAG, String.format("Diet fallback: Removed keyword blocklist, recovered %d/%d posts",
                        fallback1.size(), inputPosts.size()));
                return fallback1;
            }
        }

        // Fallback 2: Remove all filters (only keep network reach if enabled - that's
        // handled separately)
        // This is the last resort - return all posts
        Log.w(TAG, "Diet fallback: All filters removed, returning all " + inputPosts.size() + " posts");
        return new ArrayList<>(inputPosts);
    }

    /**
     * Applies network reach filter to a list of statuses.
     * Filters posts based on degrees of separation from the user's network.
     * 
     * @param input  List of statuses to filter
     * @param config Network reach configuration
     * @param logger Decision logger
     * @return Filtered list of statuses
     */
    List<Status> applyNetworkReachFilter(List<Status> input, FeedRecipe.NetworkReachConfig config,
            FeedDecisionLogger logger) {
        if (!config.enabled || config.maxDegrees == null)
            return input;

        // Check cache status non-blockingly to avoid freezing the loader
        // Don't wait for cache - use whatever state it's in right now
        boolean cacheReady = networkReachCalculator.isCacheReady();
        boolean hasData = networkReachCalculator.hasCacheData();

        boolean fallbackActive = false;

        if (!cacheReady) {
            // Fallback: if not ready and strict mode (includeUnknown=false), we temporarily
            // include unknown to avoid empty feed. The cache will continue loading in
            // background for next
            // time.
            if (!config.includeUnknown) {
                fallbackActive = true;
            }
        } else if (!hasData) {
            // Fallback: if cache is ready but empty (likely due to error) and strict mode,
            // we should also fallback to avoid empty feed.
            if (!config.includeUnknown) {
                fallbackActive = true;
                logger.logFallback("network_reach_empty_cache");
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
        // If cache is NOT ready and includeUnknown is false, we normally exclude
        // unknowns (strict mode)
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

        logger.logNetworkReachStats(cacheStatus.ready ? "READY" : "NOT_READY", cacheStatus.followingCount,
                fallbackActive);

        return result;
    }

    /**
     * Gets cached sentiment score for a status, computing if not cached.
     * 
     * @param status The status to analyze
     * @return Sentiment score (-1.0 to 1.0)
     */
    private double getCachedSentiment(Status status) {
        Status content = status.reblog != null ? status.reblog : status;
        if (content.id == null) {
            return sentimentAnalyzer.analyzeSentiment(content);
        }
        SentimentCacheEntry entry = sentimentCache.get(content.id);
        if (entry != null) {
            // No expiration check here? DietFilter should probably respect expiration or
            // assume maintained by FeedEngine.
            // But FeedEngine maintains it.
            // Just return score.
            return entry.score;
        }
        // If not in cache, compute but DO NOT CACHE locally?
        // Original code computed if absent.
        // If we change it to computeIfAbsent here, we need to create new
        // SentimentCacheEntry.
        // But DietFilter shouldn't create entries with timestamps ideally, or it can.
        // FeedEngineImpl shares the map.
        // Let's replicate FeedEngine logic or just compute.
        // "computed if not cached"
        double score = sentimentAnalyzer.analyzeSentiment(content);
        sentimentCache.put(content.id, new SentimentCacheEntry(score, System.currentTimeMillis()));
        return score;
    }
}
