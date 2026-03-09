# Moshidon Feed Chef Algorithm System - Technical Documentation

> **Version:** 2.1  
> **Last Updated:** January 2025  
> **Target Audience:** Tech Lead, Senior Engineers  
> **Document Length:** ~2000 lines

## Table of Contents
1. [High-Level Architecture](#1-high-level-architecture)
   - 1.1 System Overview
   - 1.2 Data Flow
   - 1.3 MoreLikeThisHandler Interface
   - 1.4 Sequence Diagrams
2. [The Three-Stage Pipeline](#2-the-three-stage-pipeline)
   - 2.1 Stage 1: PANTRY (Fetching)
   - 2.2 Stage 2: DIET (Filtering)
   - 2.3 Stage 3: KITCHEN (Ranking & Sorting)
3. [Algorithm Components](#3-algorithm-components)
   - 3.1 TFIDFCalculator
   - 3.2 SimpleSentimentAnalyzer
   - 3.3 TrendAnalyzer
   - 3.4 NetworkReachCalculator
   - 3.5 Clustering Components
   - 3.6 Supporting Components
4. [Recipe Configuration Model](#4-recipe-configuration-model)
   - 4.1 Class Hierarchy
   - 4.2 Complete Field Reference
   - 4.3 Complete JSON Example
   - 4.4 Default Recipe Factory
5. [Persistence Layer](#5-persistence-layer)
   - 5.1 Architecture
   - 5.2 Storage Keys
   - 5.3 Thread Safety
   - 5.4 Persistence Strategy
   - 5.5 Validation
   - 5.6 Scalability Note
6. [UI Integration](#6-ui-integration)
   - 6.1 Fragment Architecture
   - 6.2 MoreLikeThisHandler Interface
   - 6.3 HeaderStatusDisplayItem Integration
   - 6.4 FeedChefTimelineFragment Implementation
   - 6.5 FeedChefBuilderFragment
7. [Scoring Formulas Reference](#7-scoring-formulas-reference)
   - 7.1-7.7 Mathematical Models
8. [Performance Optimizations](#8-performance-optimizations)
   - 8.1 Parallel Processing
   - 8.2 Memory Optimizations
   - 8.3 Caching Strategy
9. [Observability & Debugging](#9-observability--debugging)
   - 9.1 FeedDecisionLogger
   - 9.2 Log File Management
   - 9.3 Security Considerations
   - 9.4 Debug vs Release
10. [Component Reference Table](#10-component-reference-table)
11. [Appendix: Key Imports](#11-appendix-key-imports)
12. [Cross-Page Scoring & Smart Button](#12-cross-page-scoring--smart-button)
    - 12.1 Score Persistence (LruCache)
    - 12.2 Score Sidecar (FeedResult)
    - 12.3 Smart "New Posts" Button
    - 12.4 Capped Re-ranking
    - 12.5 Rate Limiting & Trend Caching
    - 12.6 Configuration Summary

---

## 1. High-Level Architecture

The **Feed Chef** system is a sophisticated algorithmic feed processing pipeline implemented in Moshidon. It allows users to create customizable "recipes" to filter, rank, and personalize their social media feeds. The architecture follows a **three-stage culinary metaphor**:

| Stage | Culinary Metaphor | Technical Role |
|-------|-------------------|----------------|
| **Pantry** | Gathering ingredients | Fetch posts from API (scope + hashtags) |
| **Diet** | Dietary restrictions | Boolean filters (media, sentiment, keywords) |
| **Kitchen** | Cooking & plating | Score, cluster, diversify, sort |

### 1.1 System Overview (Class Diagram)

```mermaid
classDiagram
    class FeedRecipe {
        +String id
        +RecipeMeta meta
        +PantryConfig pantry
        +DietConfig diet
        +KitchenConfig kitchen
    }
    
    class FeedEngine {
        <<interface>>
        +processFeed(recipe, callback)
        +processFeed(recipe, maxId, count, callback)
        +cancel()
        +getNetworkReachCalculator()
    }
    
    class FeedEngineImpl {
        -String accountID
        -NetworkReachCalculator networkReachCalculator
        -SimpleSentimentAnalyzer sentimentAnalyzer
        -TrendAnalyzer trendAnalyzer
        -ExecutorService executor
        +processFeed()
        +extractFocusKeywords()
        +initPreload()
    }
    
    class FeedRecipeStorage {
        -SharedPreferences prefs
        -Gson gson
        -Object lock
        +saveRecipe(recipe)
        +loadRecipes()
        +deleteRecipe(id)
        +getRecipeById(id)
    }
    
    class MoreLikeThisHandler {
        <<interface>>
        +canHandleMoreLikeThis()
        +onMoreLikeThis(status)
        +onClearMoreLikeThis()
        +getActiveFocusKeywords()
        +isMoreLikeThisActive()
    }
    
    FeedEngine <|.. FeedEngineImpl
    FeedEngineImpl ..> FeedRecipe : processes
    FeedEngineImpl ..> NetworkReachCalculator : uses
    FeedEngineImpl ..> SimpleSentimentAnalyzer : uses
    FeedEngineImpl ..> TrendAnalyzer : uses
    FeedRecipeStorage ..> FeedRecipe : persists
    MoreLikeThisHandler <|.. FeedChefTimelineFragment
```

### 1.2 Data Flow Diagram (Current Implementation)

The following diagram illustrates the explicit flow of data from the user trigger to the final UI update.

```mermaid
flowchart TD
    User[User Triggers Refresh] --> Fragment[FeedChefTimelineFragment]
    Fragment --> Engine[FeedEngineImpl.processFeed]
    
    subgraph PANTRY [Stage 1: PANTRY]
        Engine --> FetchScope[Fetch Scope Timeline]
        Engine --> FetchTags[Fetch Hashtags - Parallel]
        FetchScope --> Dedup[Deduplication & Merge]
        FetchTags --> Dedup
    end
    
    Dedup --> RawPosts[List&lt;Status&gt; Raw]
    
    subgraph DIET [Stage 2: DIET]
        RawPosts --> HardFilters[Apply Hard Filters]
        HardFilters --> KeywordBlock[Keyword Blocklist]
        KeywordBlock --> NetworkReach[Network Reach Filter]
    end
    
    NetworkReach --> FilteredPosts[List&lt;Status&gt; Filtered]
    
    subgraph KITCHEN [Stage 3: KITCHEN]
        FilteredPosts --> Trends[Analyze Trends]
        Trends --> Scoring[Calculate Base Score]
        Scoring --> Modifiers[Apply Modifiers]
        Modifiers --> Clustering[Similarity Clustering]
        Clustering --> Diversity[Diversity Filter]
        Diversity --> FocusCheck{Focus Keywords?}
        FocusCheck -->|Yes| RelevanceSort[Relevance Sort]
        FocusCheck -->|No| BaseSort[Base Sort]
        RelevanceSort --> FinalFeed
        BaseSort --> FinalFeed
    end
    
    FinalFeed[List&lt;Status&gt; Final] --> UI[Update RecyclerView]
```

### 1.3 Feature Deep Dive: "More Like This"

The "More Like This" feature allows users to pivot their feed based on a specific post they find interesting. This is implemented via the `MoreLikeThisHandler` interface.

#### Interface Definition

```java
public interface MoreLikeThisHandler {
    boolean canHandleMoreLikeThis();
    void onMoreLikeThis(Status status);
    void onClearMoreLikeThis();
    List<String> getActiveFocusKeywords();
    
    default boolean isMoreLikeThisActive() {
        List<String> keywords = getActiveFocusKeywords();
        return keywords != null && !keywords.isEmpty();
    }
}
```

#### Sequence Diagram

```mermaid
sequenceDiagram
    participant User
    participant Header as HeaderStatusDisplayItem
    participant Fragment as FeedChefTimelineFragment
    participant Engine as FeedEngineImpl
    participant Storage as FeedRecipeStorage
    participant Recipe as FeedRecipe

    User->>Header: Clicks "More Like This" button
    Header->>Fragment: onMoreLikeThis(status)
    Fragment->>Fragment: backgroundExecutor.execute()
    
    activate Fragment
    Fragment->>Engine: extractFocusKeywords(status, data, 5)
    activate Engine
    Engine->>Engine: Build TF-IDF Index from CurrentFeed
    Engine->>Engine: Calculate Vector for Target Post
    Engine->>Engine: Extract Top N Keywords
    Engine-->>Fragment: Return ["coffee", "beans", "brew"]
    deactivate Engine
    
    Fragment->>Recipe: kitchen.activeFocusKeywords = keywords
    Fragment->>Storage: saveRecipe(recipe)
    Storage->>Storage: Serialize to JSON
    Storage->>Storage: prefs.edit().apply()
    Fragment->>Fragment: onRefresh()
    deactivate Fragment
    
    Fragment->>Engine: processFeed(recipe)
    activate Engine
    Engine->>Engine: PANTRY & DIET stages...
    Engine->>Engine: Detect activeFocusKeywords != null
    Engine->>Engine: Apply RelevanceComparator
    Engine-->>Fragment: Return Sorted Feed
    deactivate Engine
    
    Fragment->>User: Display Feed (Most similar first)
    
    Note over User,Fragment: Long-press to clear
    User->>Header: Long-press "More Like This"
    Header->>Fragment: onClearMoreLikeThis()
    Fragment->>Recipe: kitchen.activeFocusKeywords = null
    Fragment->>Storage: saveRecipe(recipe)
    Fragment->>Fragment: onRefresh()
```

#### UI Integration (HeaderStatusDisplayItem)

The "More Like This" button is rendered in `HeaderStatusDisplayItem.Holder.bindMoreLikeThis()`:
- **Visibility:** Only shown when parent fragment implements `MoreLikeThisHandler`
- **State Indication:** Button appearance changes when focus is active
- **Keyword Chips:** Active keywords are displayed as compact chips in a horizontal scroll view

### 1.4 Feature Deep Dive: Recipe Creation & Preview

The Recipe Builder (`FeedChefBuilderFragment`) provides a live preview of how changes affect the feed.

```mermaid
sequenceDiagram
    participant User
    participant Builder as FeedChefBuilderFragment
    participant Engine as FeedEngineImpl
    participant Preview as FeedChefPreviewSheet
    participant Storage as FeedRecipeStorage

    User->>Builder: Opens Recipe Builder
    Builder->>Builder: Load or Create Recipe
    Builder->>Engine: new FeedEngineImpl(accountID)
    Builder->>Engine: initPreload()
    
    User->>Builder: Modifies Filter (e.g., "Positive Only")
    Builder->>Builder: Update currentRecipe.diet.hardFilters.positiveOnly
    
    User->>Builder: Clicks "Preview"
    Builder->>Builder: syncRecipeFromForm()
    Builder->>Preview: Show(currentRecipe)
    
    Preview->>Engine: processFeed(currentRecipe)
    activate Engine
    Engine-->>Preview: Return Processed Feed
    deactivate Engine
    
    Preview->>User: Display Sample Feed
    
    User->>Builder: Clicks "Save"
    Builder->>Builder: syncRecipeFromForm()
    Builder->>Storage: saveRecipe(currentRecipe)
    Storage-->>Builder: Success
    Builder->>User: Toast "Recipe Saved"
```

---

## 2. The Three-Stage Pipeline

The core logic resides in `FeedEngineImpl.java` (~1200 lines).

### 2.1 Stage 1: PANTRY (Fetching)

**Responsibility:** Fetch raw posts from the Mastodon API based on the recipe's scope and include hashtags.

#### Configuration (`PantryConfig`)

| Field | Type | Default | Description |
|-------|------|---------|-------------|
| `scope` | String | `"home"` | Source timeline: `home`, `local`, `federated`, `list` |
| `listId` | String | `null` | Required when scope = `list` |
| `hashtagsInclude` | List<String> | `[]` | Hashtags to fetch and prioritize |
| `hashtagsExclude` | List<String> | `[]` | Hashtags to filter out |
| `fetchStrategy` | String | `"mix"` | `mix` = 50% scope / 50% hashtags |
| `networkReach` | NetworkReachConfig | disabled | Social graph filter settings |

#### Key Logic

1. **Parallel Execution:** Uses `CountDownLatch` to wait for multiple API calls (Scope + up to 3 Hashtags).
2. **Scopes:** Maps to Mastodon API endpoints:
   - `home` → `GetHomeTimeline`
   - `local` → `GetPublicTimeline(local=true)`
   - `federated` → `GetPublicTimeline(local=false)`
   - `list` → `GetListTimeline(listId)`
3. **Deduplication:** Uses `LinkedHashSet` to merge results, prioritizing hashtag results (explicit user interest) over general scope results.
4. **Timeout:** Dynamic timeout (base 30s + 10s per hashtag).

```java
// Parallel Fetching Implementation (FeedEngineImpl.java)
int totalTasks = 1 + hashtagCount; // 1 for scope + hashtags
CountDownLatch latch = new CountDownLatch(totalTasks);

// 1. Fetch Scope (async)
MastodonAPIRequest<?> scopeReq = fetchScope(config, maxId, count, scopeResults, latch, isTimedOut);

// 2. Fetch Hashtags (parallel, only on first page)
if (hashtagCount > 0 && maxId == null) {
    for (int i = 0; i < hashtagCount; i++) {
        fetchHashtag(config.hashtagsInclude.get(i), null, count, hashtagResults, latch, isTimedOut);
    }
}

// Wait with dynamic timeout
long timeoutSeconds = 30L + (hashtagCount * 10L);
boolean completed = latch.await(timeoutSeconds, TimeUnit.SECONDS);

// Merge: Hashtag results first (higher relevance)
LinkedHashSet<String> seenIds = new LinkedHashSet<>();
for (Status s : hashtagResults) { if (seenIds.add(s.id)) unique.add(s); }
for (Status s : filteredScopeResults) { if (seenIds.add(s.id)) unique.add(s); }
```

### 2.2 Stage 2: DIET (Filtering)

**Responsibility:** Apply boolean filters to remove unwanted content.

#### Configuration (`DietConfig`)

| Field | Type | Description |
|-------|------|-------------|
| `hardFilters.mustHaveMedia` | boolean | Require `mediaAttachments` not empty |
| `hardFilters.mustHaveAltText` | boolean | Require `description` on all attachments |
| `hardFilters.noSensitiveMedia` | boolean | Filter posts with `sensitive=true` |
| `hardFilters.minContentLength` | int | Minimum stripped text length |
| `hardFilters.positiveOnly` | boolean | Filter posts with sentiment < 0 |
| `keywordBlocklist` | List<String> | Words to filter (word-boundary regex) |

#### Key Logic

Filters are applied in order. First failure = post rejected.

```java
// Diet Filter Logic (FeedEngineImpl.java)
private boolean passDiet(Status status, FeedRecipe.DietConfig config, FeedDecisionLogger logger) {
    Status contentStatus = status.reblog != null ? status.reblog : status;
    
    // 1. Keyword Blocklist (Word Boundary Matching)
    for (String word : config.keywordBlocklist) {
        String pattern = "\\b" + Pattern.quote(word) + "\\b";
        if (regex.matcher(content).find()) {
            logger.logDietDecision(status, "FILTERED", "keyword_blocklist", "matched: '" + word + "'");
            return false;
        }
    }
    
    // 2. Must Have Media
    if (config.hardFilters.mustHaveMedia) {
        if (contentStatus.mediaAttachments == null || contentStatus.mediaAttachments.isEmpty()) {
            return false;
        }
    }
    
    // 3. Alt Text Gate
    if (config.hardFilters.mustHaveAltText) {
        for (Attachment att : contentStatus.mediaAttachments) {
            if (att.description == null || att.description.trim().isEmpty()) {
                return false;
            }
        }
    }
    
    // 4. Sensitive Media
    if (config.hardFilters.noSensitiveMedia && contentStatus.sensitive) {
        return false;
    }
    
    // 5. Min Content Length
    if (config.hardFilters.minContentLength > 0) {
        String text = contentStatus.getStrippedText();
        if (text == null || text.length() < config.hardFilters.minContentLength) {
            return false;
        }
    }
    
    // 6. Positive Only (Sentiment Filter)
    if (config.hardFilters.positiveOnly) {
        double sentiment = sentimentAnalyzer.analyzeSentiment(contentStatus);
        if (sentiment < 0.0) {
            return false; // Filter out negative posts
        }
    }
    
    return true;
}
```

#### Network Reach Filter

The Network Reach filter is applied after hard filters. It uses social graph distance.

```java
// Network Reach Configuration
public static class NetworkReachConfig {
    public boolean enabled = false;        // Enable filter
    public Integer maxDegrees;             // null=unlimited, 1-5=specific
    public boolean includeSelf = true;     // Always include own posts
    public boolean includeUnknown = false; // Fallback for uncached users
}

// Filter Logic
int degrees = networkReachCalculator.calculateDegrees(authorId, maxDegrees);
if (degrees == -1) {
    // Unknown degree - use configured behavior
    if (includeUnknownDegrees) result.add(status);
} else if (degrees <= maxDegrees) {
    result.add(status);
}
```

### 2.3 Stage 3: KITCHEN (Ranking & Sorting)

**Responsibility:** Score, rank, and organize the filtered posts.

#### Configuration (`KitchenConfig`)

| Field | Type | Default | Description |
|-------|------|---------|-------------|
| `baseSort` | String | `"score"` | `chronological` or `score`. Use `"score"` for engagement/trendy feeds; `chronological` shows newest first regardless of boosts. |
| `modifiers` | List<Modifier> | `[]` | Score adjustment modifiers |
| `activeFocusKeywords` | List<String> | `null` | "More Like This" keywords |
| `focusDecay` | float | `1.0` | Decay factor per refresh (0.0-1.0) |

#### Modifier Types

| Type | Parameters | Effect |
|------|------------|--------|
| `freshness` | `decayMinutes` | Time-based score decay |
| `sentiment_boost` | `sentimentBoost` | Multiply score for positive posts |
| `trending` | `growthThreshold`, `timeWindowHours` | Boost trending hashtags/statuses |
| `heat` | `percentileThreshold` | Filter to top N percentile |
| `similarity_cluster` | `maxPerCluster`, `clusterStrategy` | K-Medoids grouping |
| `diversity` | `diversityDimensions`, `maxPerCluster` | Limit posts per author |

#### Key Logic

```java
// Scoring Logic (FeedEngineImpl.java)
private double calculateScore(Status status, KitchenConfig config, ...) {
    Status content = status.reblog != null ? status.reblog : status;
    
    // Base Score: Weighted engagement
    double score = (content.favouritesCount * 1.0) 
                 + (content.reblogsCount * 2.5) 
                 + (content.repliesCount * 1.5);
    
    for (Modifier mod : config.modifiers) {
        // Freshness Modifier
        if ("freshness".equals(mod.type) && mod.decayMinutes != null) {
            long ageMinutes = ChronoUnit.MINUTES.between(content.createdAt, now);
            double factor = Math.max(0.0, 1.0 - ((double) ageMinutes / mod.decayMinutes));
            score *= factor;
        }
        
        // Sentiment Boost
        if ("sentiment_boost".equals(mod.type) && mod.sentimentBoost != null) {
            double sentiment = sentimentAnalyzer.analyzeSentiment(content);
            if (sentiment > 0.0) {
                double boost = 1.0 + (sentiment * mod.sentimentBoost);
                score *= boost;
            }
        }
        
        // Trending Boost
        if ("trending".equals(mod.type) && trendScores != null) {
            double postTrendScore = getMaxTagScore(content, trendScores);
            if (serverContext.trendingStatusIds.contains(content.id)) {
                postTrendScore += 5.0; // Massive boost for globally trending
            }
            if (postTrendScore >= threshold) {
                score *= (1.0 + postTrendScore);
            }
        }
    }
    
    return score;
}
```

#### Relevance Sort (More Like This)

When `activeFocusKeywords` is set, posts are sorted by TF-IDF similarity instead of score.

```java
// Relevance Sort Logic
if (config.activeFocusKeywords != null && !config.activeFocusKeywords.isEmpty()) {
    // 1. Build TF-IDF index from current feed
    TFIDFCalculator tfidfCalculator = new TFIDFCalculator();
    tfidfCalculator.buildIDFIndex(posts);
    
    // 2. Recreate reference vector from saved keywords
    SparseVector referenceVector = FeedChefUtils.createReferenceVectorFromKeywords(focusKeywords);
    
    // 3. Calculate vectors for all posts
    Map<String, SparseVector> feedVectors = new HashMap<>();
    for (Status s : posts) {
        feedVectors.put(s.id, tfidfCalculator.calculateTFIDFVector(s));
    }
    
    // 4. Sort by cosine similarity
    RelevanceComparator comparator = new RelevanceComparator(referenceVector, feedVectors, tfidfCalculator);
    Collections.sort(posts, comparator);
}

---

## 3. Algorithm Components

This section details each algorithm class in the `/algorithm/` package.

### 3.1 TFIDFCalculator

**File:** `TFIDFCalculator.java`  
**Purpose:** Calculates Term Frequency-Inverse Document Frequency vectors for text similarity.

#### Key Features
- **Smoothed IDF:** Prevents division by zero and negative weights
- **Sparse Vectors:** Memory-efficient `Map<String, Double>` storage
- **Pre-calculated Norms:** `SparseVector` class stores Euclidean norm for fast cosine similarity

#### Mathematical Formulas

$$IDF(term) = \log\left(\frac{N}{1 + df(term)}\right) + 1.0$$

$$TF(term) = 0.5 + 0.5 \times \frac{count(term)}{maxFreq}$$

$$CosineSimilarity(v_1, v_2) = \frac{v_1 \cdot v_2}{\|v_1\| \times \|v_2\|}$$

```java
// TFIDFCalculator.java - Core Methods
public class TFIDFCalculator {
    private final Map<String, Double> idfMap = new HashMap<>();
    
    public void buildIDFIndex(List<Status> corpus) {
        // Count document frequency for each term
        for (Status status : corpus) {
            Set<String> uniqueTokens = new HashSet<>(textProcessor.extractTokens(status));
            for (String token : uniqueTokens) {
                docFreq.merge(token, 1, Integer::sum);
            }
        }
        // Calculate smoothed IDF
        for (Entry<String, Integer> entry : docFreq.entrySet()) {
            double idf = Math.log((double) totalDocs / (1 + entry.getValue())) + 1.0;
            idfMap.put(entry.getKey(), idf);
        }
    }
    
    public SparseVector calculateTFIDFVector(Status status) {
        // Augmented TF: 0.5 + 0.5 * (count / maxFreq)
        double tf = 0.5 + 0.5 * ((double) entry.getValue() / maxFreq);
        double score = tf * idf;
        // Store with pre-calculated norm
        return new SparseVector(vectorMap, Math.sqrt(normSq));
    }
    
    public double calculateCosineSimilarity(SparseVector v1, SparseVector v2) {
        if (v1.norm == 0 || v2.norm == 0) return 0.0;
        // Iterate over smaller vector for efficiency
        double dotProduct = 0.0;
        for (Entry<String, Double> entry : smallerVector.entrySet()) {
            Double val2 = largerVector.get(entry.getKey());
            if (val2 != null) dotProduct += entry.getValue() * val2;
        }
        return dotProduct / (v1.norm * v2.norm);
    }
}
```

### 3.2 SimpleSentimentAnalyzer

**File:** `SimpleSentimentAnalyzer.java` (~356 lines)  
**Purpose:** VADER-inspired lexicon-based sentiment analysis.

#### Key Features
- **Multilingual:** Supports PT, EN, DE, ES, FR via JSON dictionaries
- **Zero-Allocation:** Uses primitive accumulators (no `List<Double>` boxing)
- **Nuance:** Handles negation, intensifiers, and exclamation amplification

#### Constants (VADER Algorithm)

| Constant | Value | Purpose |
|----------|-------|---------|
| `ALPHA` | 15.0 | Normalization constant |
| `EXCLAMATION_AMP` | 0.292 | Punctuation boost per `!` |
| `MAX_PUNCTUATION` | 4 | Cap exclamation amplification |
| `NEGATION_MULTIPLIER` | -0.5 | Inverts and attenuates |

#### Mathematical Formula

$$compound = \frac{sum}{\sqrt{sum^2 + \alpha}}$$

```java
// SimpleSentimentAnalyzer.java - Core Logic
public double analyzeSentiment(String text, String language) {
    double sum = 0.0;
    
    for (int i = 0; i < tokens.length; i++) {
        String token = tokens[i];
        
        // Base score from lexicon
        double wordScore = 0.0;
        if (positiveWords.contains(token)) wordScore = 1.0;
        else if (negativeWords.contains(token)) wordScore = -1.0;
        else continue;
        
        // Apply intensifier (lookback 1)
        if (i > 0) {
            Double multiplier = intensifiers.get(tokens[i - 1]);
            if (multiplier != null) wordScore *= multiplier;
        }
        
        // Apply negation (lookback 2)
        if ((i > 0 && negators.contains(tokens[i - 1])) ||
            (i > 1 && negators.contains(tokens[i - 2]))) {
            wordScore *= NEGATION_MULTIPLIER; // -0.5
        }
        
        sum += wordScore;
    }
    
    // Exclamation amplification
    if (exclamationCount > 0) {
        double amp = exclamationCount * EXCLAMATION_AMP;
        sum += (sum > 0) ? amp : -amp;
    }
    
    // VADER normalization
    double compound = sum / Math.sqrt(sum * sum + ALPHA);
    return Math.max(-1.0, Math.min(1.0, compound));
}
```

### 3.3 TrendAnalyzer

**File:** `TrendAnalyzer.java` (~222 lines)  
**Purpose:** Hybrid trend detection using local timeline data and server-side API signals.

#### Key Features
- **Exponential Decay:** Half-life of 12 hours (Newton's Law of Cooling)
- **Spam Resistance:** Counts unique *actors*, not just posts
- **Server Boost:** 1.5x for trending tags, 2.0x for trending statuses

#### Constants

| Constant | Value | Purpose |
|----------|-------|---------|
| `HALF_LIFE_HOURS` | 12.0 | Time for 50% decay |
| `DECAY_CONSTANT` | ln(2)/12 | Lambda for decay formula |
| `SERVER_TAG_BOOST` | 1.5 | Multiplier for server trending tags |
| `SERVER_STATUS_BOOST` | 2.0 | Multiplier for server trending statuses |

#### Mathematical Formula

$$heat = e^{-\lambda \times ageHours}$$

where $\lambda = \frac{\ln(2)}{12} \approx 0.0578$

```java
// TrendAnalyzer.java - Hybrid Trend Analysis
public Map<String, Double> analyzeHybridTrends(List<Status> localPosts, ServerTrendContext serverContext) {
    Map<String, TagMetrics> metricsMap = new HashMap<>();
    
    for (Status post : localPosts) {
        Instant effectiveTime = post.createdAt;
        double ageHours = Math.max(0, ageSeconds) / 3600.0;
        
        // Exponential decay
        double decayFactor = Math.exp(-DECAY_CONSTANT * ageHours);
        if (decayFactor < 0.01) continue; // Skip cold posts
        
        for (Hashtag tag : content.tags) {
            TagMetrics metrics = metricsMap.computeIfAbsent(tag.name, k -> new TagMetrics());
            
            // Spam protection: unique user counting
            if (!metrics.uniqueAccountIds.contains(accountId)) {
                metrics.heatScore += (1.0 * decayFactor);
                metrics.uniqueAccountIds.add(accountId);
            } else {
                metrics.heatScore += (0.1 * decayFactor); // Diminishing returns
            }
        }
    }
    
    // Apply server authority boost
    for (Entry<String, TagMetrics> entry : metricsMap.entrySet()) {
        if (serverContext.trendingHashtags.contains(entry.getKey())) {
            finalScore *= SERVER_TAG_BOOST; // 1.5x
        }
    }
    
    return finalScores;
}
```

### 3.4 NetworkReachCalculator

**File:** `NetworkReachCalculator.java` (~359 lines)  
**Purpose:** Calculates degrees of separation between the user and a post author.

#### Key Features
- **Async Preloading:** Fetches following list in background on init
- **Retry Logic:** Exponential backoff for rate limits/errors
- **Fallback Mode:** Configurable behavior when cache not ready

#### States

| State | Description |
|-------|-------------|
| `IDLE` | Not started |
| `LOADING` | Fetching following list |
| `READY` | Cache populated |
| `ERROR` | Failed to load |

```java
// NetworkReachCalculator.java - Core Methods
public class NetworkReachCalculator {
    private final Map<String, Integer> degreesCache = new ConcurrentHashMap<>();
    private final CountDownLatch cacheReadyLatch = new CountDownLatch(1);
    
    public void preloadFirstDegree() {
        // Fetch all pages of user's following list
        // Store as degree=1 in cache
        for (Account account : following) {
            degreesCache.put(account.id, 1);
        }
        currentState = State.READY;
        cacheReadyLatch.countDown();
    }
    
    public int calculateDegrees(String authorId, int maxDegrees) {
        if (authorId.equals(myAccountID)) return 0; // Self
        
        Integer cached = degreesCache.get(authorId);
        if (cached != null) return cached;
        
        return -1; // Unknown
    }
    
    public boolean awaitCacheReady(long timeoutMs) {
        return cacheReadyLatch.await(timeoutMs, TimeUnit.MILLISECONDS);
    }
}
```

### 3.5 Clustering Components

#### PostSimilarityCalculator

**File:** `PostSimilarityCalculator.java` (~140 lines)

```java
// Similarity Weights
private static final double WEIGHT_HASHTAG = 0.3;
private static final double WEIGHT_TEXT    = 0.5;
private static final double WEIGHT_AUTHOR  = 0.2;

public double calculateSimilarity(Status post1, Status post2) {
    double textSim = textSimilarity(post1.id, post2.id);     // TF-IDF cosine
    double hashtagSim = hashtagSimilarity(post1.id, post2.id); // Jaccard index
    double authorSim = authorSimilarity(post1, post2);       // 1.0 if same author
    
    return (hashtagSim * 0.3) + (textSim * 0.5) + (authorSim * 0.2);
}
```

#### KMeansClustering

**File:** `KMeansClustering.java` (~198 lines)  
**Algorithm:** K-Medoids (PAM-like) with pre-computed similarity matrix.

```java
public List<PostCluster> cluster(List<Status> posts, int k, PostSimilarityCalculator simCalc) {
    // 1. Pre-compute O(N²) similarity matrix (parallel)
    float[][] matrix = new float[n][n];
    IntStream.range(0, n).parallel().forEach(i -> {
        for (int j = i; j < n; j++) {
            float sim = simCalc.calculateSimilarity(posts.get(i), posts.get(j));
            matrix[i][j] = matrix[j][i] = sim;
        }
    });
    
    // 2. K-Medoids iterations (max 20)
    while (!converged && iterations < MAX_ITERATIONS) {
        // Assignment step: assign each point to closest medoid
        // Update step: find new medoid (point with max total similarity to cluster)
    }
    
    return buildResult(posts, assignments, medoidIndices, k, matrix);
}
```

#### ClusterSelector

**File:** `ClusterSelector.java` (~129 lines)

| Strategy | Description |
|----------|-------------|
| `MOST_RECENT` | Chronological within cluster |
| `BEST_SCORE` | Highest engagement first |
| `CENTROID_THEN_SCORE` | Medoid first, then by score |

```java
public List<Status> selectDiversePosts(List<PostCluster> clusters, int maxPerCluster, Strategy strategy) {
    // Round-robin selection from clusters
    int round = 0;
    do {
        for (List<Status> queue : queues) {
            if (round < queue.size()) result.add(queue.get(round));
        }
        round++;
    } while (round < maxPerCluster);
    
    return result;
}
```

### 3.6 Supporting Components

| Class | Lines | Purpose |
|-------|-------|---------|
| `TextProcessor.java` | ~136 | HTML stripping, tokenization, stop word removal |
| `FeedChefUtils.java` | ~121 | Stateless utilities (keyword extraction, hashtag normalization) |
| `RelevanceComparator.java` | ~80 | Pre-calculated similarity comparator for sorting |
| `LanguageDetector.java` | ~239 | Script-based language detection |
| `SynonymDatabase.java` | ~285 | Multilingual synonym lookup (OpenThesaurus) |
| `QueryExpander.java` | ~212 | Query expansion with synonyms and co-occurrence |
| `SemanticSearchEngine.java` | ~220 | Local TF-IDF search with query expansion |
| `CoOccurrenceAnalyzer.java` | - | Term co-occurrence for related terms |

---

## 4. Recipe Configuration Model

**File:** `org.joinmastodon.android.model.FeedRecipe.java`  
**Purpose:** Complete configuration for a Feed Chef recipe, serialized to JSON.

### 4.1 Class Hierarchy

```
FeedRecipe (BaseModel)
├── id: String (UUID)
├── meta: RecipeMeta
├── pantry: PantryConfig
│   └── networkReach: NetworkReachConfig
├── diet: DietConfig
│   └── hardFilters: HardFilters
└── kitchen: KitchenConfig
    └── modifiers: List<Modifier>
```

### 4.2 Complete Field Reference

#### RecipeMeta

| Field | JSON Key | Type | Default | Description |
|-------|----------|------|---------|-------------|
| `name` | `name` | String | `"Untitled Recipe"` | Display name in recipe list |
| `icon` | `icon` | String | `null` | Emoji or icon identifier |
| `author` | `author` | String | `null` | Creator's account ID |
| `version` | `version` | int | `0` | Schema version for migrations |

#### PantryConfig

| Field | JSON Key | Type | Default | Description |
|-------|----------|------|---------|-------------|
| `scope` | `scope` | String | `"home"` | Timeline source: `home`, `local`, `federated`, `list` |
| `listId` | `list_id` | String | `null` | Required when `scope="list"` |
| `hashtagsInclude` | `hashtags_include` | List<String> | `[]` | Hashtags to fetch and prioritize |
| `hashtagsExclude` | `hashtags_exclude` | List<String> | `[]` | Hashtags to exclude from results |
| `fetchStrategy` | `fetch_strategy` | String | `"mix"` | `mix` = 50% scope / 50% hashtags |
| `networkReach` | `network_reach` | NetworkReachConfig | disabled | Social graph filter settings |

#### NetworkReachConfig

| Field | JSON Key | Type | Default | Description |
|-------|----------|------|---------|-------------|
| `enabled` | `enabled` | boolean | `false` | Enable social graph filtering |
| `maxDegrees` | `max_degrees` | Integer | `null` | `null`=unlimited, `1-5`=specific |
| `includeSelf` | `include_self` | boolean | `true` | Always include user's own posts |
| `includeUnknown` | `include_unknown` | boolean | `false` | When cache not ready: include? |

#### DietConfig

| Field | JSON Key | Type | Default | Description |
|-------|----------|------|---------|-------------|
| `hardFilters` | `hard_filters` | HardFilters | (empty) | Boolean content filters |
| `keywordBlocklist` | `keyword_blocklist` | List<String> | `[]` | Words to filter (word-boundary regex) |

#### HardFilters

| Field | JSON Key | Type | Default | Description |
|-------|----------|------|---------|-------------|
| `mustHaveMedia` | `must_have_media` | boolean | `false` | Require media attachments |
| `mustHaveAltText` | `must_have_alt_text` | boolean | `false` | Require description on all attachments |
| `noSensitiveMedia` | `no_sensitive_media` | boolean | `false` | Filter `sensitive=true` posts |
| `minContentLength` | `min_content_length` | int | `0` | Minimum stripped text length |
| `positiveOnly` | `positive_only` | boolean | `false` | Filter posts with sentiment < 0 |

#### KitchenConfig

| Field | JSON Key | Type | Default | Description |
|-------|----------|------|---------|-------------|
| `baseSort` | `base_sort` | String | `"score"` | `chronological` or `score` |
| `modifiers` | `modifiers` | List<Modifier> | `[]` | Score adjustment modifiers |
| `activeFocusKeywords` | `active_focus_keywords` | List<String> | `null` | "More Like This" TF-IDF keywords |
| `focusDecay` | `focus_decay` | float | `1.0` | Decay factor per refresh (0.0-1.0) |

#### Modifier

| Field | JSON Key | Type | Applies To | Description |
|-------|----------|------|------------|-------------|
| `type` | `type` | String | - | Modifier type identifier |
| `decayMinutes` | `decay_minutes` | Integer | `freshness` | Time-based score decay window |
| `bonusScore` | `bonus_score` | Integer | `connection` | Flat bonus for 1st degree follows |
| `percentileThreshold` | `percentile_threshold` | Integer | `heat` | Keep top N percentile |
| `similarityThreshold` | `similarity_threshold` | Double | `similarity_cluster` | Min similarity for grouping |
| `maxPerCluster` | `max_per_cluster` | Integer | `similarity_cluster`, `diversity` | Max posts per group |
| `clusterStrategy` | `cluster_strategy` | String | `similarity_cluster` | `MOST_RECENT`, `BEST_SCORE`, `CENTROID_THEN_SCORE` |
| `diversityDimensions` | `diversity_dimensions` | List<String> | `diversity` | `["author"]`, `["author","instance"]` |
| `sentimentBoost` | `sentiment_boost` | Double | `sentiment_boost` | Multiplier for positive sentiment |
| `timeWindowHours` | `time_window_hours` | Integer | `trending` | Trend analysis window |
| `growthThreshold` | `growth_threshold` | Double | `trending` | Minimum heat score to boost |

### 4.3 Complete JSON Example

```json
{
  "id": "c71283f1-4d32-4547-9e03-4abb4de1752d",
  "meta": {
    "name": "Coffee Enthusiasts",
    "icon": "☕",
    "author": "106461974410609533",
    "version": 1
  },
  "pantry": {
    "scope": "federated",
    "list_id": null,
    "hashtags_include": ["coffee", "espresso", "barista"],
    "hashtags_exclude": ["ad", "sponsored"],
    "fetch_strategy": "mix",
    "network_reach": {
      "enabled": true,
      "max_degrees": 2,
      "include_self": true,
      "include_unknown": false
    }
  },
  "diet": {
    "hard_filters": {
      "must_have_media": true,
      "must_have_alt_text": false,
      "no_sensitive_media": true,
      "min_content_length": 20,
      "positive_only": false
    },
    "keyword_blocklist": ["sale", "discount", "promo"]
  },
  "kitchen": {
    "base_sort": "score",
    "modifiers": [
      {
        "type": "freshness",
        "decay_minutes": 240
      },
      {
        "type": "sentiment_boost",
        "sentiment_boost": 0.3
      },
      {
        "type": "trending",
        "time_window_hours": 24,
        "growth_threshold": 1.5
      },
      {
        "type": "diversity",
        "diversity_dimensions": ["author"],
        "max_per_cluster": 2
      }
    ],
    "active_focus_keywords": null,
    "focus_decay": 0.9
  }
}
```

### 4.4 Default Recipe Factory

```java
// Creating a minimal valid recipe programmatically
public static FeedRecipe createDefault(String accountId) {
    FeedRecipe recipe = new FeedRecipe();
    recipe.id = UUID.randomUUID().toString();
    
    recipe.meta = new RecipeMeta();
    recipe.meta.name = "My Feed";
    recipe.meta.author = accountId;
    recipe.meta.version = 1;
    
    recipe.pantry = new PantryConfig();
    recipe.pantry.scope = "home";
    recipe.pantry.networkReach = new NetworkReachConfig();
    
    recipe.diet = new DietConfig();
    recipe.diet.hardFilters = new DietConfig.HardFilters();
    recipe.diet.keywordBlocklist = new ArrayList<>();
    
    recipe.kitchen = new KitchenConfig();
    recipe.kitchen.baseSort = "score";
    recipe.kitchen.modifiers = new ArrayList<>();
    
    return recipe;
}
```

---

## 5. Persistence Layer

**File:** `org.joinmastodon.android.api.session.FeedRecipeStorage.java`  
**Purpose:** Per-account recipe storage using Android SharedPreferences.

### 5.1 Architecture

```mermaid
classDiagram
    class FeedRecipeStorage {
        -SharedPreferences prefs
        -Gson gson
        -Object lock
        +saveRecipe(FeedRecipe) void
        +loadRecipes() List~FeedRecipe~
        +deleteRecipe(String) void
        +getRecipeById(String) Optional~FeedRecipe~
        -loadRecipesInternal() List~FeedRecipe~
        -saveListInternal(List) void
        -validateRecipe(FeedRecipe) void
        -isValid(FeedRecipe) boolean
    }
    
    class SharedPreferences {
        <<Android SDK>>
        +getString(key, default) String
        +edit() Editor
    }
    
    FeedRecipeStorage --> SharedPreferences : uses
    FeedRecipeStorage --> Gson : serializes with
```

### 5.2 Storage Keys

| Key | Pattern | Description |
|-----|---------|-------------|
| Preferences Name | `{accountID}_feed_recipes` | Per-account isolation |
| Recipes Key | `"recipes"` | JSON array of FeedRecipe |

### 5.3 Thread Safety

The storage uses a synchronized `Object lock` for all read/write operations:

```java
private final Object lock = new Object(); // Prevents race conditions

public void saveRecipe(FeedRecipe recipe) {
    validateRecipe(recipe);
    
    synchronized (lock) {
        List<FeedRecipe> currentRecipes = loadRecipesInternal();
        
        // Use LinkedHashMap to preserve order and handle duplicates by ID
        Map<String, FeedRecipe> map = new LinkedHashMap<>();
        for (FeedRecipe r : currentRecipes) {
            if (isValid(r)) map.put(r.id, r);
        }
        
        // Put the new/updated recipe (overwrites existing ID if present)
        map.put(recipe.id, recipe);
        
        saveListInternal(new ArrayList<>(map.values()));
    }
}

public List<FeedRecipe> loadRecipes() {
    synchronized (lock) {
        return loadRecipesInternal();
    }
}
```

### 5.4 Persistence Strategy

| Aspect | Implementation | Rationale |
|--------|----------------|-----------|
| Write Mode | `apply()` | Async disk write prevents UI blocking |
| Read Mode | Synchronous | Data needed immediately |
| Corruption Handling | `JsonSyntaxException` → empty list | Graceful degradation |
| Null Filtering | `removeIf(!isValid)` on load | Prevents NPEs downstream |

```java
private void saveListInternal(List<FeedRecipe> recipes) {
    try {
        String json = gson.toJson(recipes);
        // CRITICAL: Use apply() instead of commit()
        // apply() writes to memory immediately (safe for next read) 
        // and disk asynchronously (safe for UI)
        prefs.edit().putString(KEY_RECIPES, json).apply();
    } catch (Exception e) {
        Log.e(TAG, "Failed to serialize recipes", e);
    }
}

private List<FeedRecipe> loadRecipesInternal() {
    String json = prefs.getString(KEY_RECIPES, "[]");
    if (json == null || json.isEmpty() || "[]".equals(json)) {
        return new ArrayList<>();
    }
    
    try {
        List<FeedRecipe> list = gson.fromJson(json, 
            new TypeToken<List<FeedRecipe>>(){}.getType());
        
        // Filter out nulls/corrupt data immediately upon read
        if (list == null) return new ArrayList<>();
        list.removeIf(r -> !isValid(r));
        return list;
    } catch (JsonSyntaxException e) {
        Log.e(TAG, "Corrupt recipe JSON detected. Resetting to empty.", e);
        return new ArrayList<>();
    }
}
```

### 5.5 Validation

```java
private void validateRecipe(FeedRecipe recipe) {
    // Hard failures (throw)
    if (recipe == null) 
        throw new IllegalArgumentException("Recipe cannot be null");
    if (recipe.id == null || recipe.id.isEmpty()) 
        throw new IllegalArgumentException("Recipe ID missing");
    
    // Soft fixes (auto-correct)
    if (recipe.meta == null) 
        recipe.meta = new FeedRecipe.RecipeMeta();
    if (recipe.meta.name == null || recipe.meta.name.trim().isEmpty()) {
        recipe.meta.name = "Untitled Recipe";
    }
}

private boolean isValid(FeedRecipe r) {
    return r != null && r.id != null && !r.id.isEmpty();
}
```

### 5.6 Scalability Note

> **WARNING:** SharedPreferences loads the entire JSON array into memory for every read. 
> For users with many recipes (>50), consider migrating to:
> - Room Database with FeedRecipe entity
> - Individual JSON files per recipe
> 
> Current implementation prioritizes simplicity over scalability.

---

## 6. UI Integration

### 6.1 Fragment Architecture

```mermaid
graph TB
    subgraph "UI Layer"
        Builder[FeedChefBuilderFragment]
        Timeline[FeedChefTimelineFragment]
        List[FeedChefListFragment]
    end
    
    subgraph "Engine Layer"
        Engine[FeedEngine / FeedEngineImpl]
    end
    
    subgraph "Storage Layer"
        Storage[FeedRecipeStorage]
    end
    
    Builder -->|Preview Mode| Engine
    Builder -->|Save/Load| Storage
    Timeline -->|Execute Recipe| Engine
    Timeline -->|Load| Storage
    List -->|Manage| Storage
```

### 6.2 MoreLikeThisHandler Interface

**File:** `org.joinmastodon.android.ui.displayitems.MoreLikeThisHandler.java`  
**Purpose:** Callback interface for "More Like This" feature initiated from timeline items.

```java
/**
 * Interface for handling "More Like This" events from timeline display items.
 * Implementers should extract focus keywords from the selected post and update the recipe.
 */
public interface MoreLikeThisHandler {
    /**
     * Called when user requests similar posts.
     * @param status The reference post
     */
    void onMoreLikeThisRequested(Status status);
    
    /**
     * @return true if currently showing similar posts
     */
    boolean isFocusModeActive();
    
    /**
     * Clears focus mode and returns to normal feed
     */
    void clearFocusMode();
    
    /**
     * @return Current focus keywords or empty list
     */
    List<String> getCurrentFocusKeywords();
    
    /**
     * @return Current recipe ID or null
     */
    String getCurrentRecipeId();
}
```

### 6.3 HeaderStatusDisplayItem Integration

**File:** `org.joinmastodon.android.ui.displayitems.HeaderStatusDisplayItem.java`  
**Purpose:** Displays post header with author info and "More Like This" button.

#### Binding Logic

```java
// HeaderStatusDisplayItem.java - Menu Setup
public void bindMoreLikeThis(MoreLikeThisHandler handler) {
    if (handler == null) {
        moreLikeThisButton.setVisibility(View.GONE);
        return;
    }
    
    moreLikeThisButton.setVisibility(View.VISIBLE);
    moreLikeThisButton.setOnClickListener(v -> {
        if (handler.isFocusModeActive()) {
            // Already in focus mode - show clear option
            showFocusModeMenu(handler);
        } else {
            // Trigger "More Like This"
            handler.onMoreLikeThisRequested(item.status);
        }
    });
    
    // Update button appearance based on focus state
    updateMoreLikeThisButtonState(handler.isFocusModeActive());
}
```

### 6.4 FeedChefTimelineFragment Implementation

**File:** `FeedChefTimelineFragment.java` (implements `MoreLikeThisHandler`)

#### Complete Flow

```mermaid
sequenceDiagram
    participant User
    participant Header as HeaderStatusDisplayItem
    participant Fragment as FeedChefTimelineFragment
    participant Engine as FeedEngineImpl
    participant Storage as FeedRecipeStorage
    
    User->>Header: Click "More Like This"
    Header->>Fragment: onMoreLikeThisRequested(status)
    
    Fragment->>Fragment: Show loading indicator
    Fragment->>Engine: extractFocusKeywords(status)
    
    Engine->>Engine: textProcessor.extractTokens()
    Engine->>Engine: tfidfCalculator.calculateTFIDFVector()
    Engine->>Engine: Sort by TF-IDF weight, take top 5
    Engine-->>Fragment: ["espresso", "grinder", "beans", "roast", "brewing"]
    
    Fragment->>Fragment: Update currentRecipe.kitchen.activeFocusKeywords
    Fragment->>Storage: saveRecipe(currentRecipe)
    
    Fragment->>Fragment: refreshFeed()
    Note over Fragment,Engine: Feed now sorted by similarity to keywords
    
    Fragment->>User: Show focus mode indicator
    Fragment->>User: Show "Clear Focus" button
```

#### Implementation Details

```java
// FeedChefTimelineFragment.java - MoreLikeThisHandler Implementation
@Override
public void onMoreLikeThisRequested(Status status) {
    if (currentRecipe == null) return;
    
    // Show loading state
    showLoadingOverlay("Finding similar posts...");
    
    // Extract keywords in background
    MastodonAPIController.runInBackground(() -> {
        try {
            List<String> keywords = feedEngine.extractFocusKeywords(status, 5);
            
            runOnUiThread(() -> {
                // Update recipe
                if (currentRecipe.kitchen == null) {
                    currentRecipe.kitchen = new FeedRecipe.KitchenConfig();
                }
                currentRecipe.kitchen.activeFocusKeywords = keywords;
                
                // Persist
                storage.saveRecipe(currentRecipe);
                
                // Refresh with new focus
                hideLoadingOverlay();
                refreshFeed();
                
                // Show feedback
                showFocusModeIndicator(keywords);
                Toast.makeText(getContext(), 
                    "Showing similar posts", Toast.LENGTH_SHORT).show();
            });
        } catch (Exception e) {
            Log.e(TAG, "Failed to extract keywords", e);
            runOnUiThread(() -> {
                hideLoadingOverlay();
                Toast.makeText(getContext(), 
                    "Failed to find similar posts", Toast.LENGTH_SHORT).show();
            });
        }
    });
}

@Override
public boolean isFocusModeActive() {
    return currentRecipe != null 
        && currentRecipe.kitchen != null 
        && currentRecipe.kitchen.activeFocusKeywords != null 
        && !currentRecipe.kitchen.activeFocusKeywords.isEmpty();
}

@Override
public void clearFocusMode() {
    if (currentRecipe != null && currentRecipe.kitchen != null) {
        currentRecipe.kitchen.activeFocusKeywords = null;
        storage.saveRecipe(currentRecipe);
        refreshFeed();
        hideFocusModeIndicator();
    }
}

@Override
public List<String> getCurrentFocusKeywords() {
    if (isFocusModeActive()) {
        return currentRecipe.kitchen.activeFocusKeywords;
    }
    return Collections.emptyList();
}

@Override
public String getCurrentRecipeId() {
    return currentRecipe != null ? currentRecipe.id : null;
}
```

### 6.5 FeedChefBuilderFragment

**Purpose:** Recipe creation and editing UI with live preview.

#### Preview Mode

```java
// Live preview when editing recipe
private void onRecipeFieldChanged() {
    // Debounce rapid changes
    previewHandler.removeCallbacks(previewRunnable);
    previewHandler.postDelayed(previewRunnable, 500);
}

private final Runnable previewRunnable = () -> {
    FeedRecipe previewRecipe = syncRecipeFromForm();
    
    // Execute with preview mode (limited results)
    feedEngine.execute(previewRecipe, null, 10, new FeedEngine.Callback() {
        @Override
        public void onSuccess(List<Status> results) {
            previewAdapter.setItems(results);
            previewCount.setText(results.size() + " posts match");
        }
        
        @Override
        public void onError(Throwable error) {
            previewAdapter.setItems(Collections.emptyList());
            previewCount.setText("Preview error");
        }
    });
};
```

---

## 7. Scoring Formulas Reference

### 7.1 Base Engagement Score

$$Score_{base} = (Favorites \times 1.0) + (Reblogs \times 2.5) + (Replies \times 1.5)$$

**Rationale:**
- **Reblogs (2.5x):** Highest weight - indicates content worth sharing
- **Replies (1.5x):** Medium weight - indicates discussion-worthy content  
- **Favorites (1.0x):** Baseline - passive appreciation

### 7.2 Freshness Modifier

$$Factor_{freshness} = \max\left(0, 1 - \frac{Age_{minutes}}{Decay_{minutes}}\right)$$

$$Score_{final} = Score_{base} \times Factor_{freshness}$$

**Example:** With `decay_minutes=240` (4 hours):
- 0 min old → Factor = 1.0 (full score)
- 120 min old → Factor = 0.5 (half score)
- 240 min old → Factor = 0.0 (zero score)
- 300 min old → Factor = 0.0 (clamped)

**Trending recipes:** When the recipe has a `trending` modifier, a **freshness floor** (e.g. 0.2) is applied so that posts older than the decay window are not zeroed. This avoids a recent low-engagement post (e.g. 3h old, 1 boost) outranking older viral posts (e.g. 6h old, 50 boosts) that would otherwise get factor 0.

### 7.3 Sentiment Boost

$$Boost_{sentiment} = 1 + (SentimentScore \times Multiplier)$$

$$Score_{final} = Score_{base} \times Boost_{sentiment} \quad \text{(only if Sentiment > 0)}$$

**Example:** With `sentiment_boost=0.5` and sentiment score of 0.8:
- Boost = 1 + (0.8 × 0.5) = 1.4
- Score multiplied by 1.4

### 7.4 VADER Sentiment Normalization

$$compound = \frac{sum}{\sqrt{sum^2 + \alpha}}$$

where $\alpha = 15.0$ (normalization constant)

**Range:** $[-1.0, +1.0]$

### 7.5 Trend Heat Score (Exponential Decay)

$$Heat_{tag} = \sum_{posts} e^{-\lambda \times Age_{hours}}$$

where $\lambda = \frac{\ln(2)}{HalfLife_{hours}} \approx 0.0578$ for 12-hour half-life

**Spam Resistance:** Each unique author contributes 1.0 to heat; repeat posts from same author contribute 0.1.

### 7.6 TF-IDF Formulas

**Smoothed IDF:**
$$IDF(term) = \log\left(\frac{N}{1 + df(term)}\right) + 1.0$$

**Augmented TF (prevents length bias):**
$$TF(term) = 0.5 + 0.5 \times \frac{count(term)}{maxFreq}$$

**Cosine Similarity:**
$$CosineSimilarity(\vec{v_1}, \vec{v_2}) = \frac{\vec{v_1} \cdot \vec{v_2}}{\|\vec{v_1}\| \times \|\vec{v_2}\|}$$

### 7.7 Post Similarity (Hybrid)

$$Similarity = (0.3 \times Jaccard_{hashtags}) + (0.5 \times Cosine_{text}) + (0.2 \times Same_{author})$$

where:
- $Jaccard_{hashtags} = \frac{|H_1 \cap H_2|}{|H_1 \cup H_2|}$
- $Cosine_{text}$ = TF-IDF cosine similarity
- $Same_{author}$ = 1.0 if same author, 0.0 otherwise

---

## 8. Performance Optimizations

### 8.1 Parallel Processing

| Operation | Strategy | Implementation |
|-----------|----------|----------------|
| API Fetching | CountDownLatch | Scope + Hashtags fetched in parallel |
| Similarity Matrix | IntStream.parallel() | O(N²) calculations parallelized |
| TF-IDF Vectors | Pre-computation | Vectors cached per-session |

```java
// KMeansClustering.java - Parallel Matrix Computation
IntStream.range(0, n).parallel().forEach(i -> {
    for (int j = i; j < n; j++) {
        float sim = simCalc.calculateSimilarity(posts.get(i), posts.get(j));
        matrix[i][j] = matrix[j][i] = sim; // Symmetric
    }
});
```

### 8.2 Memory Optimizations

| Component | Optimization | Benefit |
|-----------|--------------|---------|
| SparseVector | `Map<String, Double>` | Only non-zero terms stored |
| Sentiment | Primitive accumulators | No boxing/unboxing overhead |
| Dictionaries | Lazy loading | Only load language when needed |
| Pattern Matching | Pre-compiled `Pattern` | Avoid recompilation per-match |

```java
// SimpleSentimentAnalyzer.java - Zero-Allocation Hot Path
double sum = 0.0;      // Primitive
int exclamationCount = 0;  // Primitive
// No List<Double> boxing in inner loop
```

### 8.3 Caching Strategy

| Cache | Scope | Eviction |
|-------|-------|----------|
| NetworkReach degrees | Instance lifetime | Never (preloaded once) |
| TF-IDF vectors | Per-refresh | Cleared on new corpus |
| Sentiment lexicons | App lifetime | Memory pressure |
| Trend scores | Per-refresh | Rebuilt each time |

---

## 9. Observability & Debugging

### 9.1 FeedDecisionLogger

**File:** `org.joinmastodon.android.algorithm.FeedDecisionLogger.java`  
**Output:** JSON files in `{app_files}/feed_chef_logs/`

#### Log Structure (DecisionLog.java)

```java
public class DecisionLog {
    String sessionId;      // UUID per execution
    String recipeId;       // Recipe being executed
    String timestamp;      // ISO-8601
    ReliabilityStats reliability;  // Errors and fallbacks
    Stages stages;         // Pantry, Diet, Kitchen stats
}
```

#### Stage Metrics

**Pantry Stats:**
```json
{
  "fetched_count": 150,
  "deduplicated_count": 142,
  "hashtag_filtered_count": 8,
  "duration_ms": 2341
}
```

**Diet Stats:**
```json
{
  "input_count": 142,
  "output_count": 98,
  "duration_ms": 156,
  "network_reach_stats": {
    "cache_status": "READY",
    "cache_size": 847,
    "fallback_active": false
  },
  "decisions": [
    {
      "post_id": "112345678901234567",
      "author": "user@instance.social",
      "verdict": "FILTERED",
      "reason": "keyword_blocklist",
      "details": "matched: 'sponsored'"
    },
    {
      "post_id": "112345678901234568",
      "author": "other@mastodon.online",
      "verdict": "PASSED",
      "checks": {
        "media": true,
        "alt_text": true,
        "sentiment": 0.42
      }
    }
  ]
}
```

**Kitchen Stats:**
```json
{
  "input_count": 98,
  "output_count": 50,
  "duration_ms": 89,
  "diversity_stats": {
    "author_counts": {"alice@social.example": 3, "bob@mastodon.online": 2},
    "instance_counts": {"social.example": 12, "mastodon.online": 8}
  },
  "decisions": [
    {
      "post_id": "112345678901234568",
      "rank": 1,
      "score_breakdown": {
        "base": 47.5,
        "freshness_factor": 0.85,
        "sentiment_boost": 1.15,
        "trend_boost": null,
        "final_score": 46.42
      }
    }
  ]
}
```

### 9.2 Log File Management

```java
// FeedDecisionLogger.java - Rotation
private static final int MAX_LOG_FILES = 50;

File[] files = logDir.listFiles();
if (files != null && files.length >= MAX_LOG_FILES) {
    // Sort by modification time, delete oldest
    Arrays.sort(files, Comparator.comparingLong(File::lastModified));
    int toDelete = files.length - MAX_LOG_FILES + 1;
    for (int i = 0; i < toDelete; i++) {
        files[i].delete();
    }
}
```

### 9.3 Security Considerations

```java
// Recipe ID sanitization for filename safety
private String sanitizeRecipeId(String recipeId) {
    if (recipeId == null || recipeId.isEmpty()) {
        return UUID.randomUUID().toString().replace("-", "");
    }
    // Remove path separators and unsafe characters
    String sanitized = PATH_SEPARATORS.matcher(recipeId).replaceAll("_");
    sanitized = UNSAFE_CHARS.matcher(sanitized).replaceAll("");
    
    // Fallback to SHA-256 hash if result is empty/too long
    if (sanitized.isEmpty() || sanitized.length() > 255) {
        MessageDigest md = MessageDigest.getInstance("SHA-256");
        byte[] hash = md.digest(recipeId.getBytes("UTF-8"));
        return bytesToHex(hash).substring(0, 32);
    }
    return sanitized;
}

// Path traversal protection
private boolean isPathSafe(File file, File baseDir) {
    String filePath = file.getCanonicalPath();
    String basePath = baseDir.getCanonicalPath();
    return filePath.startsWith(basePath + File.separator);
}
```

### 9.4 Debug vs Release

```java
// Conditional logging for performance
if (BuildConfig.DEBUG) {
    this.gson = new GsonBuilder().setPrettyPrinting().create();
} else {
    this.gson = new Gson(); // Minified
}
```

---

## 10. Component Reference Table

| Component | File | Lines | Dependencies | Thread Safety |
|-----------|------|-------|--------------|---------------|
| **FeedEngine** | `FeedEngine.java` | ~50 | - | Interface |
| **FeedEngineImpl** | `FeedEngineImpl.java` | ~1203 | All algorithm classes | Background thread |
| **TFIDFCalculator** | `TFIDFCalculator.java` | ~197 | TextProcessor | Not thread-safe |
| **SimpleSentimentAnalyzer** | `SimpleSentimentAnalyzer.java` | ~356 | LanguageDetector | Thread-safe (immutable) |
| **TrendAnalyzer** | `TrendAnalyzer.java` | ~222 | - | Thread-safe |
| **NetworkReachCalculator** | `NetworkReachCalculator.java` | ~359 | MastodonAPIController | Thread-safe (ConcurrentHashMap) |
| **PostSimilarityCalculator** | `PostSimilarityCalculator.java` | ~140 | TFIDFCalculator | Not thread-safe |
| **KMeansClustering** | `KMeansClustering.java` | ~198 | PostSimilarityCalculator | Thread-safe (parallel) |
| **ClusterSelector** | `ClusterSelector.java` | ~129 | - | Thread-safe |
| **TextProcessor** | `TextProcessor.java` | ~136 | - | Thread-safe (stateless) |
| **FeedChefUtils** | `FeedChefUtils.java` | ~121 | TextProcessor | Thread-safe (stateless) |
| **FeedRecipeStorage** | `FeedRecipeStorage.java` | ~134 | SharedPreferences, Gson | Synchronized |
| **FeedDecisionLogger** | `FeedDecisionLogger.java` | ~403 | DecisionLog | ConcurrentHashMap |
| **DecisionLog** | `DecisionLog.java` | ~166 | - | Data class |
| **FeedRecipe** | `FeedRecipe.java` | ~140 | BaseModel | Data class |
| **RelevanceComparator** | `RelevanceComparator.java` | ~80 | TFIDFCalculator | Thread-safe |
| **LanguageDetector** | `LanguageDetector.java` | ~239 | - | Thread-safe |
| **SynonymDatabase** | `SynonymDatabase.java` | ~285 | OpenThesaurus API | Thread-safe (lazy) |
| **QueryExpander** | `QueryExpander.java` | ~212 | SynonymDatabase, CoOccurrence | Thread-safe |
| **SemanticSearchEngine** | `SemanticSearchEngine.java` | ~220 | TFIDFCalculator, QueryExpander | Not thread-safe |
| **CoOccurrenceAnalyzer** | `CoOccurrenceAnalyzer.java` | - | TextProcessor | Thread-safe |

---

## 11. Appendix: Key Imports

```java
// Core Engine
import org.joinmastodon.android.feedchef.FeedEngine;
import org.joinmastodon.android.feedchef.FeedEngineImpl;

// Models
import org.joinmastodon.android.model.FeedRecipe;
import org.joinmastodon.android.model.Status;

// Storage
import org.joinmastodon.android.api.session.FeedRecipeStorage;

// Algorithm Components
import org.joinmastodon.android.algorithm.TFIDFCalculator;
import org.joinmastodon.android.algorithm.SimpleSentimentAnalyzer;
import org.joinmastodon.android.algorithm.TrendAnalyzer;
import org.joinmastodon.android.algorithm.NetworkReachCalculator;
import org.joinmastodon.android.algorithm.KMeansClustering;
import org.joinmastodon.android.algorithm.PostSimilarityCalculator;
import org.joinmastodon.android.algorithm.ClusterSelector;
import org.joinmastodon.android.algorithm.TextProcessor;
import org.joinmastodon.android.algorithm.FeedChefUtils;
import org.joinmastodon.android.algorithm.RelevanceComparator;
import org.joinmastodon.android.algorithm.FeedDecisionLogger;
import org.joinmastodon.android.algorithm.DecisionLog;

// UI
import org.joinmastodon.android.ui.displayitems.MoreLikeThisHandler;
import org.joinmastodon.android.ui.displayitems.HeaderStatusDisplayItem;
import org.joinmastodon.android.fragments.FeedChefTimelineFragment;
import org.joinmastodon.android.fragments.FeedChefBuilderFragment;
```

---

## 12. Cross-Page Scoring & Smart Button

> **Added:** January 2025  
> **Files:** `AlgorithmicTimelineFragment.java`, `FeedEngineImpl.java`

The Cross-Page Scoring system enables Twitter/X-style "scroll to top for best new content" behavior. Scores persist across pagination and refreshes using an in-memory LRU cache, enabling smart decisions about whether new content is worth interrupting the user.

### 12.1 Score Persistence (LruCache)

Scores are stored in an in-memory `LruCache` scoped to the fragment instance:

```java
// AlgorithmicTimelineFragment.java
private static final int SCORE_CACHE_SIZE = 100;
private LruCache<String, Double> scoreCache = new LruCache<>(SCORE_CACHE_SIZE);

// After each feed refresh, scores are cached
private void onFeedResult(FeedResult result) {
    if (result.scoreMap != null) {
        for (Map.Entry<String, Double> entry : result.scoreMap.entrySet()) {
            scoreCache.put(entry.getKey(), entry.getValue());
        }
    }
}
```

**Why LruCache over SQLite:**
- **Performance:** No I/O overhead on every scroll
- **Simplicity:** No schema migrations or database management
- **Scope:** Scores only need to persist for the session
- **Size:** 100 items is sufficient for cross-page decisions

### 12.2 Score Sidecar (FeedResult)

The `FeedResult` class was extended to carry scores alongside items:

```java
// FeedResult.java
public class FeedResult {
    public final List<Status> items;
    public final String nextPageMaxID;
    public final boolean hasMore;
    public final Map<String, Double> scoreMap;  // NEW: post_id -> score

    public FeedResult(List<Status> items, String nextPageMaxID, 
                      boolean hasMore, Map<String, Double> scoreMap) {
        this.items = items;
        this.nextPageMaxID = nextPageMaxID;
        this.hasMore = hasMore;
        this.scoreMap = scoreMap;
    }
}
```

Scores are computed in `FeedEngineImpl.applyKitchen()` and returned via `KitchenResult`:

```java
// FeedEngineImpl.java - KitchenResult inner class
private static class KitchenResult {
    final List<Status> items;
    final Map<String, Double> scoreMap;
    
    KitchenResult(List<Status> items, Map<String, Double> scoreMap) {
        this.items = items;
        this.scoreMap = scoreMap;
    }
}
```

### 12.3 Smart "New Posts" Button

The button only appears when new content is **significantly better** than what's currently visible. This prevents constant interruptions for marginal improvements.

#### Viewport Statistics Tracking

```java
// Track mean and standard deviation of visible posts
private double viewportMean = 0.0;
private double viewportStdDev = 0.0;

private void updateViewportStatistics() {
    List<Double> visibleScores = new ArrayList<>();
    
    // Get scores for currently visible items in RecyclerView
    LinearLayoutManager lm = (LinearLayoutManager) list.getLayoutManager();
    int first = lm.findFirstVisibleItemPosition();
    int last = lm.findLastVisibleItemPosition();
    
    for (int i = first; i <= last && i < displayItems.size(); i++) {
        DisplayItem item = displayItems.get(i);
        Double score = scoreCache.get(item.parentID);
        if (score != null) visibleScores.add(score);
    }
    
    if (visibleScores.isEmpty()) return;
    
    // Calculate mean
    double sum = 0;
    for (Double s : visibleScores) sum += s;
    viewportMean = sum / visibleScores.size();
    
    // Calculate standard deviation
    double variance = 0;
    for (Double s : visibleScores) {
        variance += Math.pow(s - viewportMean, 2);
    }
    viewportStdDev = Math.sqrt(variance / visibleScores.size());
}
```

#### Button Show Logic

```java
// Show button only if best new post exceeds mean + 1 standard deviation
private boolean shouldShowNewPostsButton(List<Status> newPosts) {
    updateViewportStatistics();
    
    double threshold = viewportMean + viewportStdDev;
    
    for (Status post : newPosts) {
        Double score = scoreCache.get(post.id);
        if (score != null && score > threshold) {
            return true;  // Worth interrupting
        }
    }
    return false;  // Not significantly better
}
```

**Threshold Rationale:**
- **Mean only:** Too aggressive, button appears constantly
- **Mean + 2×StdDev:** Too conservative, misses good content
- **Mean + 1×StdDev:** Balanced—top ~16% of content triggers button

### 12.4 Capped Re-ranking

When inserting new posts, only the top portion of the list is re-ranked to maintain O(n log n) performance:

```java
private static final int RERANK_WINDOW_SIZE = 50;

private void insertNewPostsWithRerank(List<Status> newPosts) {
    // 1. Merge new posts with existing
    List<Status> merged = new ArrayList<>(newPosts);
    merged.addAll(data);
    
    // 2. Only re-rank top RERANK_WINDOW_SIZE items
    int rerankEnd = Math.min(RERANK_WINDOW_SIZE, merged.size());
    List<Status> toRerank = merged.subList(0, rerankEnd);
    
    // 3. Sort by cached score (descending)
    toRerank.sort((a, b) -> {
        Double scoreA = scoreCache.get(a.id);
        Double scoreB = scoreCache.get(b.id);
        return Double.compare(
            scoreB != null ? scoreB : 0.0,
            scoreA != null ? scoreA : 0.0
        );
    });
    
    // 4. Apply with DiffUtil for efficient RecyclerView update
    DiffUtil.DiffResult diff = DiffUtil.calculateDiff(new StatusDiffCallback(data, merged));
    data.clear();
    data.addAll(merged);
    diff.dispatchUpdatesTo(adapter);
}
```

**Performance Impact:**
| List Size | Without Cap | With Cap (50) |
|-----------|-------------|---------------|
| 100 items | O(100 log 100) | O(50 log 50) |
| 500 items | O(500 log 500) | O(50 log 50) |
| 1000 items | O(1000 log 1000) | O(50 log 50) |

### 12.5 Rate Limiting & Trend Caching

To prevent "too many requests" errors from excessive API calls, trend data is cached with a 5-minute cooldown:

```java
// FeedEngineImpl.java - Trend Caching
private static final long TREND_CACHE_DURATION_MS = 5 * 60 * 1000L; // 5 minutes

private List<Hashtag> cachedServerTrends = null;
private long trendsCachedAt = 0;

private void startServerTrendFetch() {
    long now = System.currentTimeMillis();
    
    // Return cached trends if still valid
    if (cachedServerTrends != null && 
        (now - trendsCachedAt) < TREND_CACHE_DURATION_MS) {
        trendAnalyzer.addServerTrends(cachedServerTrends);
        serverTrendLatch.countDown();
        return;
    }
    
    // Fetch fresh trends
    new GetTrendingHashtags(20)
        .setCallback(new Callback<>() {
            @Override
            public void onSuccess(List<Hashtag> result) {
                cachedServerTrends = result;
                trendsCachedAt = System.currentTimeMillis();
                trendAnalyzer.addServerTrends(result);
                serverTrendLatch.countDown();
            }
            // ... error handling
        })
        .exec(accountID);
}
```

**AlgorithmicTimelineFragment** also has its own cache for the home timeline:

```java
// AlgorithmicTimelineFragment.java - Trend Caching
private static final long TREND_CACHE_DURATION_MS = 5 * 60 * 1000L;

private List<Hashtag> cachedTrends = null;
private long trendsCachedAt = 0;

private void fetchTrendsWithCache(Consumer<List<Hashtag>> callback) {
    long now = System.currentTimeMillis();
    
    if (cachedTrends != null && (now - trendsCachedAt) < TREND_CACHE_DURATION_MS) {
        callback.accept(cachedTrends);
        return;
    }
    
    new GetTrendingHashtags(20)
        .setCallback(new Callback<>() {
            @Override
            public void onSuccess(List<Hashtag> result) {
                cachedTrends = result;
                trendsCachedAt = System.currentTimeMillis();
                callback.accept(result);
            }
            // ... error handling
        })
        .exec(accountID);
}
```

### 12.6 Configuration Summary

| Parameter | Value | Location | Rationale |
|-----------|-------|----------|-----------|
| `SCORE_CACHE_SIZE` | 100 | AlgorithmicTimelineFragment | ~3-4 pages of posts |
| `RERANK_WINDOW_SIZE` | 50 | AlgorithmicTimelineFragment | Top ~2 pages |
| `TREND_CACHE_DURATION_MS` | 300,000 (5 min) | Both files | Respects API rate limits |
| Smart Button Threshold | Mean + StdDev | AlgorithmicTimelineFragment | Top ~16% quality |
| Diversity `maxPerCluster` | 3 | FeedChefBuilderFragment (default recipe) | Configurable per-recipe |

---

*Document Version: 2.1*  
*Last Updated: January 2025*  
*Total Algorithm Files: 24*  
*Total Documentation Lines: ~2000*
