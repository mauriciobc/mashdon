# X Algorithm Analysis: Structure & Insights for Feed Chef

> **Document Version:** 1.0  
> **Analysis Date:** January 20, 2026  
> **Source Repository:** [xai-org/x-algorithm](https://github.com/xai-org/x-algorithm)  
> **Target Implementation:** Moshidon Feed Chef

---

## Executive Summary

The X "For You" feed algorithm represents a **state-of-the-art recommendation system** combining traditional retrieval with Grok-based transformer models. This document analyzes its architecture and extracts **actionable insights** for enhancing the Moshidon Feed Chef algorithm.

**Key Takeaway:** While X uses massive ML infrastructure (impossible to replicate on-device), many of its architectural patterns and design decisions are **directly applicable** to Feed Chef's on-device ranking approach.

---

## Table of Contents

1. [X Algorithm Architecture Overview](#1-x-algorithm-architecture-overview)
2. [Component Breakdown](#2-component-breakdown)
3. [Pipeline Stages Comparison](#3-pipeline-stages-comparison)
4. [Scoring and Ranking Strategy](#4-scoring-and-ranking-strategy)
5. [Key Design Decisions](#5-key-design-decisions)
6. [Insights for Feed Chef](#6-insights-for-feed-chef)
7. [Recommended Improvements](#7-recommended-improvements)
8. [Summary Matrix](#8-summary-matrix)

---

## 1. X Algorithm Architecture Overview

### High-Level Flow

```
┌─────────────────────────────────────────────────────────────────────────────┐
│                           FOR YOU FEED REQUEST                              │
└─────────────────────────────────────────────────────────────────────────────┘
                                      │
                                      ▼
┌─────────────────────────────────────────────────────────────────────────────┐
│                             HOME MIXER                                       │
│                        (Orchestration Layer)                                 │
├───────────────────────────────────────────────────────────────────────────┬─┤
│  ┌──────────────────┐                                                     │ │
│  │  QUERY HYDRATION │  ← User Action Sequence + User Features             │ │
│  └──────────────────┘                                                     │ │
│           │                                                               │ │
│           ▼                                                               │ │
│  ┌──────────────────────────────────────────────────────────┐             │ │
│  │           CANDIDATE SOURCES                               │             │ │
│  │  ┌─────────────────────┐  ┌─────────────────────────────┐ │             │ │
│  │  │       THUNDER       │  │     PHOENIX RETRIEVAL       │ │             │ │
│  │  │   (In-Network)      │  │    (Out-of-Network)         │ │             │ │
│  │  │   Posts from        │  │    ML-based similarity      │ │             │ │
│  │  │   followed accounts │  │    across global corpus     │ │             │ │
│  │  └─────────────────────┘  └─────────────────────────────┘ │             │ │
│  └──────────────────────────────────────────────────────────┘             │ │
│           │                                                               │ │
│           ▼                                                               │ │
│  ┌──────────────────┐                                                     │ │
│  │    HYDRATION     │  ← Enrich with metadata, author info, media        │ │
│  └──────────────────┘                                                     │ │
│           │                                                               │ │
│           ▼                                                               │ │
│  ┌──────────────────┐                                                     │ │
│  │    FILTERING     │  ← Remove duplicates, old posts, blocked accounts  │ │
│  └──────────────────┘                                                     │ │
│           │                                                               │ │
│           ▼                                                               │ │
│  ┌──────────────────────────────────────────────────────────┐             │ │
│  │                     SCORING                              │             │ │
│  │  ┌───────────────┐  ┌──────────────┐  ┌────────────────┐ │             │ │
│  │  │ Phoenix       │→ │  Weighted    │→ │ Author         │ │             │ │
│  │  │ Scorer (ML)   │  │  Scorer      │  │ Diversity      │ │             │ │
│  │  └───────────────┘  └──────────────┘  └────────────────┘ │             │ │
│  └──────────────────────────────────────────────────────────┘             │ │
│           │                                                               │ │
│           ▼                                                               │ │
│  ┌──────────────────┐                                                     │ │
│  │    SELECTION     │  ← Sort by final score, select top K               │ │
│  └──────────────────┘                                                     │ │
│           │                                                               │ │
│           ▼                                                               │ │
│  ┌──────────────────┐                                                     │ │
│  │ POST-SELECTION   │  ← Visibility filtering (spam, violence, etc.)     │ │
│  │    FILTERING     │                                                     │ │
│  └──────────────────┘                                                     │ │
└───────────────────────────────────────────────────────────────────────────┴─┘
                                      │
                                      ▼
┌─────────────────────────────────────────────────────────────────────────────┐
│                          RANKED FEED RESPONSE                                │
└─────────────────────────────────────────────────────────────────────────────┘
```

### Core Philosophy

1. **Two-Source Mixing:** Combines in-network (followed accounts) with out-of-network (discovery)
2. **ML-First Approach:** Grok-based transformer handles relevance prediction
3. **No Hand-Engineered Features:** The model learns relevance from engagement history
4. **Multi-Action Prediction:** Predicts probabilities for many actions, not just "relevance"
5. **Composable Pipeline:** Modular stages for easy extension and testing

---

## 2. Component Breakdown

### 2.1 Home Mixer (Orchestration Layer)

**Purpose:** Assembles the For You feed by coordinating all pipeline stages.

**Key Characteristics:**
- Exposes gRPC endpoint (`ScoredPostsService`)
- Uses `CandidatePipeline` framework with defined stages
- Handles parallel execution where possible
- Configurable error handling and logging

**Feed Chef Equivalent:** `FeedEngineImpl.java`

### 2.2 Thunder (In-Network Store)

**Purpose:** In-memory post store for followed accounts.

**Key Characteristics:**
- Consumes post create/delete events from Kafka (real-time ingestion)
- Maintains per-user stores for:
  - Original posts
  - Replies/Reposts
  - Video posts
- Sub-millisecond lookups (no external database)
- Automatic trimming of old posts (retention period)

**Feed Chef Equivalent:** `LocalPostRepository.java` + Mastodon API timeline fetching

### 2.3 Phoenix (ML Component)

**Purpose:** Two main functions - Retrieval and Ranking.

#### 2.3.1 Retrieval (Two-Tower Model)

```
┌──────────────────────────────────────────────────────────────────┐
│                    TWO-TOWER RETRIEVAL                            │
│                                                                   │
│    ┌─────────────┐                    ┌─────────────┐             │
│    │ USER TOWER  │                    │ CANDIDATE   │             │
│    │             │                    │ TOWER       │             │
│    │ User        │                    │             │             │
│    │ Features    │───┐        ┌───▶   │ All Posts   │             │
│    │ + History   │   │        │       │ Embeddings  │             │
│    │     ↓       │   │        │       │  [N, D]     │             │
│    │ Transformer │   │        │       │             │             │
│    │     ↓       │   │        │       └──────┬──────┘             │
│    │ User        │   │        │              │                    │
│    │ Embedding   │   │        │              ▼                    │
│    │  [B, D]     │───┼────────┴────▶ Dot Product Similarity       │
│    └─────────────┘   │                       │                    │
│                      │                       ▼                    │
│                      │              Top-K Candidates              │
│                      │               (hundreds)                   │
└──────────────────────┴───────────────────────────────────────────┘
```

**Key Insight:** Millions of candidates → Hundreds using approximate nearest neighbor search.

**Feed Chef Equivalent:** `PostSimilarityCalculator.java` + TF-IDF approach

#### 2.3.2 Ranking (Transformer with Candidate Isolation)

**Critical Design:** Candidates CANNOT attend to each other during inference.

```
                 ATTENTION MASK VISUALIZATION

        Keys (what we attend TO)
        ───────────────────────────────────────────────▶

        │ User │    History (S positions)    │   Candidates (C positions)    │
   ┌────┼──────┼─────────────────────────────┼───────────────────────────────┤
   │ U  │  ✓   │  ✓   ✓   ✓   ✓   ✓   ✓   ✓  │  ✗   ✗   ✗   ✗   ✗   ✗   ✗    │
   ├────┼──────┼─────────────────────────────┼───────────────────────────────┤
Q  │ H  │  ✓   │  ✓   ✓   ✓   ✓   ✓   ✓   ✓  │  ✗   ✗   ✗   ✗   ✗   ✗   ✗    │
u  │ i  │  ✓   │  ✓   ✓   ✓   ✓   ✓   ✓   ✓  │  ✗   ✗   ✗   ✗   ✗   ✗   ✗    │
e  │ s  │  ✓   │  ✓   ✓   ✓   ✓   ✓   ✓   ✓  │  ✗   ✗   ✗   ✗   ✗   ✗   ✗    │
r  │ t  │  ✓   │  ✓   ✓   ✓   ✓   ✓   ✓   ✓  │  ✗   ✗   ✗   ✗   ✗   ✗   ✗    │
i  ├────┼──────┼─────────────────────────────┼───────────────────────────────┤
e  │ C  │  ✓   │  ✓   ✓   ✓   ✓   ✓   ✓   ✓  │  ✓   ✗   ✗   ✗   ✗   ✗   ✗    │
s  │ a  │  ✓   │  ✓   ✓   ✓   ✓   ✓   ✓   ✓  │  ✗   ✓   ✗   ✗   ✗   ✗   ✗    │
   │ n  │  ✓   │  ✓   ✓   ✓   ✓   ✓   ✓   ✓  │  ✗   ✗   ✓   ✗   ✗   ✗   ✗    │
│  │ d  │  ✓   │  ✓   ✓   ✓   ✓   ✓   ✓   ✓  │  ✗   ✗   ✗   ✓   ✗   ✗   ✗    │
▼  │ s  │  ✓   │  ✓   ✓   ✓   ✓   ✓   ✓   ✓  │  ✗   ✗   ✗   ✗   ✗   ✗   ✓    │
   └────┴──────┴─────────────────────────────┴───────────────────────────────┘

   ✓ = Can attend (1)          ✗ = Cannot attend (0)

   Legend:
   ├─ User + History: Full bidirectional attention among themselves
   ├─ Candidates → User/History: Candidates CAN attend to user and history  
   └─ Candidates → Candidates: Candidates CANNOT attend to each other (only self)
```

**Why This Matters:** 
- Score for a post doesn't depend on which other posts are in the batch
- Scores are **consistent and cacheable**
- Enables parallel scoring without batch-dependency

**Feed Chef Equivalent:** Each post is scored independently in `KitchenRanker.java`

---

## 3. Pipeline Stages Comparison

| Stage | X Algorithm | Feed Chef | Gap Analysis |
|-------|-------------|-----------|--------------|
| **Query Hydration** | User engagement history + following list | Account ID + Recipe config | ✅ Similar approach |
| **Candidate Sourcing** | Thunder (in-network) + Phoenix (out-of-network) | Scope fetch + Hashtag timelines + Extended cache | ✅ Multiple sources |
| **Data Enrichment** | Author info, media entities, video duration | Post metadata from API | ✅ API provides this |
| **Pre-Scoring Filters** | Duplicates, age, blocked, muted, seen posts | DietFilter (blocklist, length, media) | ⚠️ Could add "previously seen" |
| **Scoring** | ML predictions → Weighted combination | Modifiers (freshness, trending, engagement) | ⚠️ More signals possible |
| **Author Diversity** | Attenuate repeated author scores | Clustering + Diversity | ✅ Similar concept |
| **Selection** | Top K by score | Heat filter + Final sort | ✅ Similar approach |
| **Post-Selection** | Visibility filtering (spam, violence) | None | ❌ Gap (but server-side handles) |

---

## 4. Scoring and Ranking Strategy

### 4.1 X Algorithm: Multi-Action Prediction

The Phoenix transformer predicts probabilities for **15 engagement types**:

```
Predictions:
├── P(favorite)        ← Positive
├── P(reply)           ← Positive
├── P(repost)          ← Positive
├── P(quote)           ← Positive
├── P(click)           ← Positive
├── P(profile_click)   ← Positive
├── P(video_view)      ← Positive
├── P(photo_expand)    ← Positive
├── P(share)           ← Positive
├── P(dwell)           ← Positive (time spent)
├── P(follow_author)   ← Positive
├── P(not_interested)  ← NEGATIVE
├── P(block_author)    ← NEGATIVE
├── P(mute_author)     ← NEGATIVE
└── P(report)          ← NEGATIVE
```

**Final Score Formula:**
```
Score = Σ (weight_i × P(action_i))
        where positive actions have positive weights
        and negative actions have NEGATIVE weights
```

### 4.2 Feed Chef: Modifier-Based Scoring

Current approach in `KitchenRanker.java`:

```
Score = BaseScore × Modifiers

BaseScore = Engagement-based (reblogs + favorites + replies)

Modifiers (applied sequentially):
├── Freshness (time decay)
├── Trending (growth rate)
├── Sentiment (positive/negative boost)
├── Network Reach (degrees of separation)
└── TF-IDF Similarity (content relevance)
```

### 4.3 Key Insight: Signal Alignment

| X Signal | Feed Chef Equivalent | Notes |
|----------|---------------------|-------|
| P(favorite) | favorites count | ✅ Used in base score |
| P(reply) | replies count | ✅ Used in base score |
| P(repost) | reblogs count | ✅ Used in base score |
| P(click) | - | ❌ No on-device tracking |
| P(dwell) | - | ❌ No on-device tracking |
| P(follow_author) | Network Reach | ⚠️ Indirect (following status) |
| P(not_interested) | - | ❌ No explicit signal |
| P(block_author) | Blocked accounts | ✅ Pre-filtered |
| P(mute_author) | Muted accounts | ✅ Pre-filtered |

---

## 5. Key Design Decisions

### 5.1 No Hand-Engineered Features

**X's Approach:**
> "The system relies entirely on the Grok-based transformer to learn relevance from user engagement sequences. No manual feature engineering for content relevance."

**Insight for Feed Chef:**
While we can't deploy transformers on-device, we should:
- Minimize arbitrary thresholds
- Let data drive weights where possible
- Consider user behavior signals (scroll patterns, time on post)

### 5.2 Candidate Isolation in Ranking

**X's Approach:**
> "Candidates cannot attend to each other—only to the user context. This ensures the score for a post doesn't depend on which other posts are in the batch."

**Insight for Feed Chef:**
✅ **Already implemented** - Each post is scored independently in `KitchenRanker.java`

### 5.3 Hash-Based Embeddings

**X's Approach:**
> "Both retrieval and ranking use multiple hash functions for embedding lookup"

**Insight for Feed Chef:**
- Could use locality-sensitive hashing (LSH) for similarity
- Current TF-IDF approach is computationally similar
- Consider MinHash for fast set similarity

### 5.4 Multi-Action Prediction

**X's Approach:**
> "Rather than predicting a single 'relevance' score, the model predicts probabilities for many actions."

**Insight for Feed Chef:**
- Currently uses multiplicative modifiers (×1.2, ×0.8)
- Could switch to additive weighted signals like X
- Formula: `Score = w1*engagement + w2*freshness + w3*sentiment + ...`

### 5.5 Composable Pipeline Architecture

**X's Approach:**
```
CandidatePipeline traits:
├── Source      (where candidates come from)
├── Hydrator    (enrichment)
├── Filter      (removal)
├── Scorer      (ranking signals)
├── Selector    (top-K selection)
└── SideEffect  (logging, analytics)
```

**Insight for Feed Chef:**
✅ **Already implemented** - Pantry → Diet → Kitchen metaphor
- `PantryFetcher` ≈ Source
- `DietFilter` ≈ Filter
- `KitchenRanker` ≈ Scorer + Selector

---

## 6. Insights for Feed Chef

### 6.1 ✅ Already Aligned

| X Pattern | Feed Chef Implementation |
|-----------|--------------------------|
| Two-source mixing | Scope + Hashtags + Extended fetch |
| Independent scoring | Per-post scoring in KitchenRanker |
| Author diversity | ClusterSelector + Diversity filter |
| Composable pipeline | Pantry → Diet → Kitchen stages |
| Pre-scoring filters | DietFilter with blocklists |

### 6.2 ⚠️ Opportunities for Improvement

#### 6.2.1 Previously Seen Posts Filter

**X Implementation:** `PreviouslySeenPostsFilter`, `PreviouslyServedPostsFilter`

**Current Feed Chef Gap:** No tracking of which posts user has already seen.

**Recommendation:**
```java
// In LocalPostRepository or new SeenPostsTracker
public class SeenPostsTracker {
    // LRU cache of post IDs user has scrolled past
    private final Set<String> seenPostIds = Collections.synchronizedSet(
        new LinkedHashSet<>() {
            @Override
            protected boolean removeEldestEntry(Map.Entry<String, Boolean> eldest) {
                return size() > 10000; // Keep last 10K
            }
        }
    );
    
    public void markSeen(String postId);
    public boolean wasSeen(String postId);
}
```

#### 6.2.2 Negative Signal Weighting

**X Implementation:** P(block), P(mute), P(report) have **negative weights**.

**Current Feed Chef Gap:** Only filters blocked/muted, doesn't downrank "likely to dislike".

**Recommendation:**
```java
// In KitchenRanker score calculation
double negativeSignalPenalty = 0.0;
if (authorHasBeenMutedByOthersInNetwork(status)) {
    negativeSignalPenalty += 0.1;
}
if (postHasHighReportRate(status)) {
    negativeSignalPenalty += 0.2;
}
finalScore *= (1.0 - negativeSignalPenalty);
```

#### 6.2.3 Additive vs Multiplicative Scoring

**X Implementation:** `Score = Σ (weight × signal)`

**Current Feed Chef:** `Score = base × mod1 × mod2 × mod3`

**Problem with multiplicative:** One zero kills everything, order matters, less interpretable.

**Recommendation:** Hybrid approach
```java
// New scoring formula
double score = 0.0;
score += engagementWeight * normalizedEngagement;  // 0-1
score += freshnessWeight * freshnessDecay;         // 0-1
score += trendingWeight * trendingBonus;           // 0-1
score += sentimentWeight * sentimentScore;         // -1 to 1
score += reachWeight * networkReachScore;          // 0-1

// With configurable weights in recipe
```

#### 6.2.4 Out-of-Network Discovery

**X Implementation:** Phoenix Retrieval finds posts from non-followed accounts via similarity.

**Current Feed Chef Gap:** Limited to `federated` scope or hashtags.

**Recommendation:** Enhance "More Like This" into a discovery engine:
```java
// Proactive discovery based on user's interests
// Infer interests from:
// 1. Hashtags they engage with most
// 2. Authors they favorite frequently
// 3. Content similarity to their own posts
```

---

## 7. Recommended Improvements

### Priority 1: Quick Wins (Low Effort, High Impact)

| Improvement | Effort | Impact | Implementation |
|-------------|--------|--------|----------------|
| Previously-seen filter | Medium | High | New `SeenPostsTracker` class |
| Additive scoring option | Low | Medium | New `baseSort = "weighted"` mode |
| Engagement velocity | Low | Medium | (favorites_now - favorites_1h_ago) / 1h |

### Priority 2: Medium-Term (Design Required)

| Improvement | Effort | Impact | Implementation |
|-------------|--------|--------|----------------|
| Interest profile | High | High | Track user hashtag/author engagement |
| Negative signals | Medium | Medium | Downrank based on network reports |
| Score caching | Medium | Medium | Cache scores for unchanged posts |

### Priority 3: Long-Term (Research Required)

| Improvement | Effort | Impact | Implementation |
|-------------|--------|--------|----------------|
| On-device embeddings | Very High | Very High | TensorFlow Lite similarity model |
| User tower | Very High | High | Lightweight user embedding |
| A/B testing framework | High | High | Measure engagement improvements |

---

## 8. Summary Matrix

### X Algorithm → Feed Chef Translation

```
┌─────────────────────────────────────────────────────────────────────────────┐
│                    X ALGORITHM              FEED CHEF                        │
│                    ──────────               ─────────                        │
├─────────────────────────────────────────────────────────────────────────────┤
│  Orchestration:    Home Mixer          →   FeedEngineImpl                   │
│  In-Network:       Thunder             →   LocalPostRepository + API         │
│  Out-of-Network:   Phoenix Retrieval   →   Extended Fetch + Hashtags        │
│  Ranking:          Phoenix Scorer      →   KitchenRanker                    │
│  Filtering:        Multiple Filters    →   DietFilter                       │
│  Diversity:        Author Diversity    →   ClusterSelector                  │
│  Config:           Model Weights       →   FeedRecipe JSON                   │
├─────────────────────────────────────────────────────────────────────────────┤
│  KEY DIFFERENCES:                                                            │
│  ─────────────────                                                           │
│  • X uses server-side ML (transformers, embeddings)                         │
│  • Feed Chef runs on-device (heuristics, TF-IDF)                            │
│  • X tracks engagement history; Feed Chef uses recipe config                │
│  • X has real-time ingestion; Feed Chef batch-fetches                       │
├─────────────────────────────────────────────────────────────────────────────┤
│  VALIDATED PATTERNS:                                                         │
│  ───────────────────                                                         │
│  ✓ Independent candidate scoring                                            │
│  ✓ Multi-source mixing                                                      │
│  ✓ Composable pipeline stages                                               │
│  ✓ Author diversity enforcement                                             │
│  ✓ Pre-scoring filters for obvious removals                                 │
├─────────────────────────────────────────────────────────────────────────────┤
│  TOP 3 ACTIONABLE INSIGHTS:                                                  │
│  ───────────────────────────                                                 │
│  1. Add "previously seen" tracking to avoid stale content                   │
│  2. Switch to additive scoring (easier tuning, more interpretable)          │
│  3. Track user interest profile for personalization                         │
└─────────────────────────────────────────────────────────────────────────────┘
```

---

## Appendix A: X Algorithm Filters Reference

**Pre-Scoring Filters:**
- `DropDuplicatesFilter` - Remove exact duplicates
- `CoreDataHydrationFilter` - Remove posts missing required data
- `AgeFilter` - Remove posts older than threshold
- `SelfpostFilter` - Remove viewer's own posts
- `RepostDeduplicationFilter` - Dedupe reposts of same content
- `IneligibleSubscriptionFilter` - Remove paywalled content user can't access
- `PreviouslySeenPostsFilter` - Remove posts user has already seen
- `PreviouslyServedPostsFilter` - Remove recently served posts
- `MutedKeywordFilter` - Remove posts with muted keywords
- `AuthorSocialgraphFilter` - Remove blocked/muted authors

**Post-Selection Filters:**
- `VFFilter` - Visibility filtering (spam, violence, gore)
- `DedupConversationFilter` - Dedupe multiple posts from same thread

---

## Appendix B: Phoenix Scoring Weights (Conceptual)

X doesn't publish exact weights, but the pattern is:

| Action Type | Typical Weight | Rationale |
|-------------|----------------|-----------|
| P(favorite) | +1.0 | Strong positive signal |
| P(reply) | +1.5 | High engagement signal |
| P(repost) | +2.0 | Viral potential |
| P(quote) | +2.5 | Thoughtful engagement |
| P(share) | +3.0 | External amplification |
| P(follow_author) | +5.0 | Very strong interest |
| P(not_interested) | -3.0 | Clear negative |
| P(block_author) | -10.0 | Strong negative |
| P(mute_author) | -5.0 | Moderate negative |
| P(report) | -15.0 | Severe negative |

---

## Document Changelog

| Version | Date | Changes |
|---------|------|---------|
| 1.0 | 2026-01-20 | Initial analysis |

---

*Generated for the Moshidon Feed Chef project. For questions or updates, refer to the project repository.*
