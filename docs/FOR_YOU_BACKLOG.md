# Feed Chef "For You" Improvement Backlog

> **Document Version:** 1.0  
> **Created:** January 20, 2026  
> **Based On:** [X Algorithm Analysis](./X_ALGORITHM_ANALYSIS.md)  
> **Status:** 📋 Planning

---

## Executive Summary

This backlog contains prioritized improvements for the Moshidon Feed Chef algorithm, inspired by the X "For You" algorithm analysis. Items are organized into **Epics** with detailed user stories, acceptance criteria, and implementation notes.

**Guiding Principles:**
1. **Privacy-First:** All improvements run on-device; no user data sent externally
2. **Performance-Conscious:** Mobile-optimized; avoid expensive computations
3. **User Control:** Maintain recipe-based configurability
4. **Incremental Delivery:** Small, testable changes over big-bang rewrites

---

## Backlog Overview

| Epic | Priority | Effort | Impact | Status |
|------|----------|--------|--------|--------|
| [E1: Previously Seen Tracking](#epic-1-previously-seen-tracking) | 🔴 P0 | Medium | High | 📋 Planned |
| [E2: Additive Scoring Model](#epic-2-additive-scoring-model) | 🔴 P0 | Low | High | 📋 Planned |
| [E3: User Interest Profile](#epic-3-user-interest-profile) | 🟡 P1 | High | Very High | 📋 Planned |
| [E4: Enhanced Engagement Signals](#epic-4-enhanced-engagement-signals) | 🟡 P1 | Medium | Medium | 📋 Planned |
| [E5: Score Caching](#epic-5-score-caching) | 🟢 P2 | Medium | Medium | 📋 Planned |
| [E6: Discovery Engine](#epic-6-discovery-engine) | 🟢 P2 | High | High | 📋 Planned |
| [E7: Negative Signal Weighting](#epic-7-negative-signal-weighting) | 🟢 P2 | Medium | Medium | 📋 Planned |
| [E8: A/B Testing Framework](#epic-8-ab-testing-framework) | 🔵 P3 | High | High | 📋 Planned |
| [E9: On-Device Embeddings](#epic-9-on-device-embeddings) | 🔵 P3 | Very High | Very High | 📋 Research |

---

## Epic 1: Previously Seen Tracking

**Priority:** 🔴 P0 (Critical)  
**Effort:** Medium (3-5 days)  
**Impact:** High  
**Inspired By:** X's `PreviouslySeenPostsFilter`, `PreviouslyServedPostsFilter`

### Problem Statement

Users report seeing the same posts repeatedly when using algorithmic timelines, especially with extended fetch enabled. Unlike X which tracks viewed posts server-side, Feed Chef has no memory of what the user has already seen.

### User Stories

#### FY-001: Track Viewed Posts
**As a** Feed Chef user  
**I want** the algorithm to remember which posts I've already seen  
**So that** I don't see the same content repeatedly when I refresh

**Acceptance Criteria:**
- [ ] Posts scrolled past are tracked in a local LRU cache
- [ ] Cache persists across app restarts (SharedPreferences or SQLite)
- [ ] Cache has configurable size limit (default: 10,000 posts)
- [ ] Cache auto-expires entries older than 7 days

#### FY-002: Filter Previously Seen Posts
**As a** Feed Chef user  
**I want** previously seen posts to be de-prioritized or hidden  
**So that** my feed always shows fresh content first

**Acceptance Criteria:**
- [ ] New recipe option: `hide_seen_posts` (boolean, default: false)
- [ ] New recipe option: `demote_seen_posts` (boolean, default: true)
- [ ] When demoting, seen posts receive a scoring penalty (configurable)
- [ ] UI toggle in Feed Chef Builder for "Prioritize unseen content"

#### FY-003: Clear Seen History
**As a** Feed Chef user  
**I want** to be able to clear my "seen posts" history  
**So that** I can start fresh if I want to review old content

**Acceptance Criteria:**
- [ ] New option in Settings: "Clear seen posts history"
- [ ] Confirmation dialog before clearing
- [ ] Toast notification on successful clear

### Technical Design

```java
// New file: SeenPostsTracker.java
package org.joinmastodon.android.algorithm;

public class SeenPostsTracker {
    private static final String PREFS_NAME = "seen_posts_prefs";
    private static final String KEY_SEEN_IDS = "seen_post_ids";
    private static final int DEFAULT_CACHE_SIZE = 10000;
    private static final long EXPIRY_MS = 7 * 24 * 60 * 60 * 1000L; // 7 days
    
    private final Map<String, Long> seenPostsWithTimestamp;
    private final String accountId;
    
    public void markSeen(String postId);
    public void markSeenBatch(List<String> postIds);
    public boolean wasSeen(String postId);
    public long getSeenTimestamp(String postId);
    public void clearHistory();
    public void evictExpired();
    
    // Called from RecyclerView scroll listener
    public static void onPostBecameVisible(String postId);
}
```

**Integration Points:**
- `FeedChefTimelineFragment`: Track posts as they scroll into view
- `DietFilter` or new `SeenPostsFilter`: Apply filtering/demotion
- `FeedRecipe.DietConfig`: Add configuration options

### Files to Modify

| File | Changes |
|------|---------|
| `SeenPostsTracker.java` | **NEW** - Core tracking logic |
| `FeedRecipe.java` | Add `hideSeenPosts`, `demoteSeenPosts`, `seenDemotionFactor` fields |
| `DietFilter.java` | Integrate seen-post filtering |
| `KitchenRanker.java` | Apply demotion penalty to seen posts |
| `FeedChefTimelineFragment.java` | Track visible posts on scroll |
| `FeedChefBuilderFragment.java` | Add UI toggle for seen-post handling |
| `fragment_feed_chef_diet_tab.xml` | Add switch for "Hide seen posts" |

### Risks & Mitigations

| Risk | Mitigation |
|------|------------|
| Memory bloat from large cache | Use LRU with bounded size; persist only IDs + timestamps |
| Performance impact on scroll | Batch tracking, debounce, use background thread |
| False positives (posts changed since seen) | Optional: compare post edit timestamp |

---

## Epic 2: Additive Scoring Model

**Priority:** 🔴 P0 (Critical)  
**Effort:** Low (2-3 days)  
**Impact:** High  
**Inspired By:** X's weighted combination scoring

### Problem Statement

Current Feed Chef scoring uses multiplicative modifiers (`score = base × mod1 × mod2`), which has several issues:
- One zero modifier kills the entire score
- Order of operations affects results
- Hard to tune individual signal weights
- Less interpretable for debugging

X uses additive weighted scoring: `score = Σ (weight × signal)`, which is more predictable and tunable.

### User Stories

#### FY-010: Additive Scoring Mode
**As a** Feed Chef power user  
**I want** an alternative scoring mode using weighted signals  
**So that** I can fine-tune how different factors contribute to post ranking

**Acceptance Criteria:**
- [ ] New `baseSort` option: `"weighted"` (alongside existing `"score"`, `"chronological"`)
- [ ] Each modifier type has a configurable weight (0.0 to 10.0)
- [ ] Signals are normalized to 0-1 range before weighting
- [ ] Default weights produce similar behavior to current multiplicative approach

#### FY-011: Signal Weight Configuration
**As a** Feed Chef recipe creator  
**I want** to configure the weight of each scoring signal  
**So that** I can create recipes that prioritize freshness over engagement, or vice versa

**Acceptance Criteria:**
- [ ] Recipe JSON supports per-signal weights in `kitchen.signal_weights` object
- [ ] Supported signals: `engagement`, `freshness`, `trending`, `sentiment`, `network_reach`, `similarity`
- [ ] UI sliders in Kitchen tab for adjusting weights
- [ ] Weights saved to recipe JSON

### Technical Design

```java
// In FeedRecipe.java - KitchenConfig
@SerializedName("signal_weights")
public SignalWeights signalWeights = new SignalWeights();

public static class SignalWeights {
    @SerializedName("engagement")
    public double engagement = 1.0;
    
    @SerializedName("freshness")
    public double freshness = 1.0;
    
    @SerializedName("trending")
    public double trending = 0.5;
    
    @SerializedName("sentiment")
    public double sentiment = 0.3;
    
    @SerializedName("network_reach")
    public double networkReach = 0.5;
    
    @SerializedName("similarity")
    public double similarity = 0.5;
}
```

```java
// In KitchenRanker.java - new method
private double calculateAdditiveScore(Status status, SignalWeights weights) {
    double score = 0.0;
    
    // Normalize each signal to 0-1, then apply weight
    score += weights.engagement * normalizeEngagement(status);
    score += weights.freshness * calculateFreshnessDecay(status);
    score += weights.trending * getTrendingBonus(status);
    score += weights.sentiment * normalizeSentiment(getSentimentScore(status));
    score += weights.networkReach * getNetworkReachScore(status);
    score += weights.similarity * getSimilarityScore(status);
    
    return score;
}

private double normalizeEngagement(Status status) {
    // Log-normalize to prevent outliers from dominating
    long total = status.favouritesCount + status.reblogsCount + status.repliesCount;
    return Math.log1p(total) / Math.log1p(1000); // Cap at ~1.0 for 1000 engagements
}
```

### Files to Modify

| File | Changes |
|------|---------|
| `FeedRecipe.java` | Add `SignalWeights` class and field |
| `KitchenRanker.java` | Implement `calculateAdditiveScore()`, branch on `baseSort` |
| `FeedChefBuilderFragment.java` | Add signal weight sliders to Kitchen tab |
| `fragment_feed_chef_kitchen_tab.xml` | Layout for weight sliders |

### Migration Strategy

1. Default to multiplicative scoring (current behavior)
2. New recipes can opt-in to additive with `baseSort: "weighted"`
3. Add "Use advanced scoring" toggle in builder that switches to additive
4. Future: Consider deprecating multiplicative approach

---

## Epic 3: User Interest Profile

**Priority:** 🟡 P1 (High)  
**Effort:** High (1-2 weeks)  
**Impact:** Very High  
**Inspired By:** X's user engagement history in Phoenix

### Problem Statement

Feed Chef currently relies on static recipe configuration. It doesn't learn from user behavior. X's algorithm learns user interests from engagement history (likes, replies, follows). We can build a lightweight on-device version.

### User Stories

#### FY-020: Track User Interests
**As a** Feed Chef user  
**I want** the algorithm to learn my interests from my activity  
**So that** my feed becomes more personalized over time

**Acceptance Criteria:**
- [ ] Track hashtags from posts user favorites
- [ ] Track authors user frequently engages with
- [ ] Track topics/keywords from engaged posts
- [ ] Store in local SQLite database per account
- [ ] Privacy: all data stays on device

#### FY-021: Apply Interest Boost
**As a** Feed Chef user  
**I want** posts matching my interests to be boosted  
**So that** I see more of what I actually care about

**Acceptance Criteria:**
- [ ] New modifier type: `interest_boost`
- [ ] Posts matching learned hashtags get boosted
- [ ] Posts from frequently-engaged authors get boosted
- [ ] Boost strength is configurable in recipe

#### FY-022: View and Edit Interest Profile
**As a** Feed Chef user  
**I want** to view and edit my learned interests  
**So that** I can correct mistakes or remove interests I no longer have

**Acceptance Criteria:**
- [ ] New screen: "My Interests" (accessible from Feed Chef settings)
- [ ] Shows top hashtags, authors, keywords
- [ ] Ability to remove individual interests
- [ ] Ability to manually add interests
- [ ] Ability to reset entire profile

### Technical Design

```java
// New file: UserInterestProfile.java
public class UserInterestProfile {
    private final String accountId;
    private final SQLiteDatabase db;
    
    // Interest types
    public static final int TYPE_HASHTAG = 1;
    public static final int TYPE_AUTHOR = 2;
    public static final int TYPE_KEYWORD = 3;
    
    // Record an engagement (favorite, reblog, reply)
    public void recordEngagement(Status status, EngagementType type);
    
    // Get top interests
    public List<Interest> getTopHashtags(int limit);
    public List<Interest> getTopAuthors(int limit);
    public List<Interest> getTopKeywords(int limit);
    
    // Calculate interest score for a post
    public double calculateInterestScore(Status status);
    
    // Management
    public void removeInterest(String value, int type);
    public void addManualInterest(String value, int type);
    public void reset();
    
    // Decay old interests (run periodically)
    public void decayOldInterests();
}

public class Interest {
    public String value;      // hashtag, author URL, or keyword
    public int type;          // TYPE_HASHTAG, TYPE_AUTHOR, TYPE_KEYWORD
    public double score;      // Accumulated engagement score
    public long lastEngaged;  // Timestamp
}
```

**Database Schema:**
```sql
CREATE TABLE user_interests (
    id INTEGER PRIMARY KEY,
    account_id TEXT NOT NULL,
    interest_type INTEGER NOT NULL,
    interest_value TEXT NOT NULL,
    score REAL DEFAULT 1.0,
    engagement_count INTEGER DEFAULT 1,
    last_engaged_at INTEGER,
    created_at INTEGER,
    UNIQUE(account_id, interest_type, interest_value)
);

CREATE INDEX idx_interests_account ON user_interests(account_id);
CREATE INDEX idx_interests_score ON user_interests(account_id, score DESC);
```

### Files to Create/Modify

| File | Changes |
|------|---------|
| `UserInterestProfile.java` | **NEW** - Core interest tracking |
| `InterestsDatabaseHelper.java` | **NEW** - SQLite helper |
| `UserInterestsFragment.java` | **NEW** - UI to view/edit interests |
| `KitchenRanker.java` | Integrate interest boost modifier |
| `FeedRecipe.java` | Add `interestBoost` modifier configuration |
| `StatusViewHolder.java` | Hook engagement actions to record interests |

### Privacy Considerations

- All data stored locally only
- User can view, edit, delete at any time
- Clear data on logout
- No sync to server or third parties
- Add privacy notice in interests screen

---

## Epic 4: Enhanced Engagement Signals

**Priority:** 🟡 P1 (High)  
**Effort:** Medium (3-5 days)  
**Impact:** Medium  
**Inspired By:** X's multi-action prediction (15 engagement types)

### Problem Statement

Feed Chef currently uses static engagement counts (favorites, reblogs, replies). X uses engagement **velocity** (rate of change) and **type weighting** (replies worth more than likes). We can add similar signals.

### User Stories

#### FY-030: Engagement Velocity Signal
**As a** Feed Chef user  
**I want** posts gaining traction quickly to be boosted  
**So that** I discover trending content in my network early

**Acceptance Criteria:**
- [ ] Calculate engagement velocity: (current - cached) / time_delta
- [ ] Requires caching previous engagement counts
- [ ] New modifier type: `velocity` with `threshold` and `bonus`
- [ ] Configurable lookback window (default: 1 hour)

#### FY-031: Weighted Engagement Types
**As a** Feed Chef user  
**I want** different engagement types weighted differently  
**So that** replies (higher effort) count more than likes

**Acceptance Criteria:**
- [ ] Recipe supports `engagementWeights` configuration
- [ ] Default weights: favorites=1.0, reblogs=2.0, replies=1.5
- [ ] Base engagement score = Σ(count × weight)
- [ ] UI to adjust weights in builder (advanced section)

#### FY-032: Reply Thread Depth Signal
**As a** Feed Chef user  
**I want** posts with deep conversation threads to be boosted  
**So that** I discover engaging discussions

**Acceptance Criteria:**
- [ ] Track reply chain depth when available
- [ ] New modifier: `conversationDepth` with `bonusPerLevel`
- [ ] Cap at configurable max depth (default: 5)

### Technical Design

```java
// In FeedRecipe.KitchenConfig
public static class EngagementWeights {
    @SerializedName("favorites")
    public double favorites = 1.0;
    
    @SerializedName("reblogs") 
    public double reblogs = 2.0;
    
    @SerializedName("replies")
    public double replies = 1.5;
}

@SerializedName("engagement_weights")
public EngagementWeights engagementWeights = new EngagementWeights();
```

```java
// Velocity calculation (requires engagement cache)
public class EngagementVelocityCalculator {
    private final Map<String, CachedEngagement> cache;
    
    public double calculateVelocity(Status status) {
        CachedEngagement previous = cache.get(status.id);
        if (previous == null) {
            cache.put(status.id, new CachedEngagement(status));
            return 0.0;
        }
        
        long deltaMs = System.currentTimeMillis() - previous.timestamp;
        if (deltaMs < MIN_DELTA_MS) return 0.0;
        
        long deltaEngagement = getTotalEngagement(status) - previous.totalEngagement;
        double hoursElapsed = deltaMs / (1000.0 * 60 * 60);
        
        return deltaEngagement / hoursElapsed; // engagements per hour
    }
}
```

### Files to Modify

| File | Changes |
|------|---------|
| `FeedRecipe.java` | Add `EngagementWeights`, `velocityModifier` |
| `KitchenRanker.java` | Weighted engagement calculation, velocity signal |
| `EngagementVelocityCalculator.java` | **NEW** - Velocity tracking |
| `FeedChefBuilderFragment.java` | UI for engagement weights |

---

## Epic 5: Score Caching

**Priority:** 🟢 P2 (Medium)  
**Effort:** Medium (3-4 days)  
**Impact:** Medium  
**Inspired By:** X's cacheable isolated candidate scores

### Problem Statement

Currently, Feed Chef recalculates scores for every post on every refresh. Since X uses candidate isolation (posts scored independently), their scores are cacheable. We can do the same.

### User Stories

#### FY-040: Cache Calculated Scores
**As a** Feed Chef user  
**I want** post scores to be cached  
**So that** feed refreshes are faster

**Acceptance Criteria:**
- [ ] Cache score for each post ID with recipe version hash
- [ ] Invalidate cache on recipe change
- [ ] Invalidate single post on significant engagement change (>10%)
- [ ] TTL: 5 minutes for recent posts, 1 hour for older posts
- [ ] Measure and log cache hit rate

#### FY-041: Incremental Re-scoring
**As a** Feed Chef user  
**I want** only new or changed posts to be re-scored  
**So that** pagination and refreshes are faster

**Acceptance Criteria:**
- [ ] Track which posts have valid cached scores
- [ ] Only calculate scores for new/changed posts
- [ ] Merge cached scores with new scores on display
- [ ] Background re-scoring for expired cache entries

### Technical Design

```java
// New: ScoreCache.java
public class ScoreCache {
    private static final long SHORT_TTL_MS = 5 * 60 * 1000;    // 5 min for recent
    private static final long LONG_TTL_MS = 60 * 60 * 1000;    // 1 hour for older
    
    private final Map<String, CachedScore> cache = new ConcurrentHashMap<>();
    
    public record CachedScore(
        double score,
        long calculatedAt,
        String recipeHash,
        long totalEngagement
    ) {}
    
    public Double getCachedScore(String postId, String recipeHash);
    public void cacheScore(String postId, double score, String recipeHash, Status status);
    public boolean isStale(String postId, Status currentStatus);
    public void invalidateForRecipe(String recipeHash);
    public void evictExpired();
    
    // Metrics
    public double getHitRate();
    public void resetMetrics();
}
```

---

## Epic 6: Discovery Engine

**Priority:** 🟢 P2 (Medium)  
**Effort:** High (1-2 weeks)  
**Impact:** High  
**Inspired By:** X's Phoenix out-of-network retrieval

### Problem Statement

Feed Chef is limited to in-network content (followed accounts) plus federated/local timelines. X's Phoenix component actively discovers relevant out-of-network content via similarity search. We can build a lighter version using "More Like This" as a discovery engine.

### User Stories

#### FY-050: Automatic Discovery Mode
**As a** Feed Chef user  
**I want** the option to automatically discover new content  
**So that** my feed includes interesting posts from accounts I don't follow

**Acceptance Criteria:**
- [ ] New pantry option: `enableDiscovery` (boolean)
- [ ] When enabled, automatically inject discovery candidates
- [ ] Discovery based on user interest profile (Epic 3)
- [ ] Configurable discovery percentage (default: 10% of feed)
- [ ] Label discovered posts as "Suggested" or similar

#### FY-051: Interest-Based Search
**As a** Feed Chef user  
**I want** discovery to find posts matching my interests  
**So that** suggestions are actually relevant

**Acceptance Criteria:**
- [ ] Use top hashtags from interest profile for discovery searches
- [ ] Use top keywords for semantic search queries
- [ ] Mix results from multiple interest categories
- [ ] Deduplicate against already-fetched posts

#### FY-052: Discovery Feedback Loop
**As a** Feed Chef user  
**I want** to provide feedback on discovered posts  
**So that** future suggestions improve

**Acceptance Criteria:**
- [ ] "Show less like this" option on discovered posts
- [ ] Engaging with discovered posts boosts similar content
- [ ] Track discovery performance metrics

### Technical Design

```java
// In PantryFetcher.java - new method
public List<Status> fetchDiscoveryCandidates(
    UserInterestProfile interests,
    int targetCount,
    Set<String> existingIds
) {
    List<Status> candidates = new ArrayList<>();
    
    // Strategy 1: Search by top hashtags
    for (Interest hashtag : interests.getTopHashtags(3)) {
        List<Status> results = searchHashtag(hashtag.value, 20);
        candidates.addAll(filterNewPosts(results, existingIds));
    }
    
    // Strategy 2: Search by keywords
    for (Interest keyword : interests.getTopKeywords(3)) {
        List<Status> results = searchPosts(keyword.value, 10);
        candidates.addAll(filterNewPosts(results, existingIds));
    }
    
    // Dedupe and rank by interest match
    return dedupeAndRank(candidates, interests, targetCount);
}
```

---

## Epic 7: Negative Signal Weighting

**Priority:** 🟢 P2 (Medium)  
**Effort:** Medium (3-4 days)  
**Impact:** Medium  
**Inspired By:** X's negative action predictions (block, mute, report penalties)

### Problem Statement

Feed Chef only filters blocked/muted content but doesn't downrank "borderline" content that users are likely to dislike. X uses negative signal predictions (P(block), P(mute), P(report)) with negative weights to push down such content.

### User Stories

#### FY-060: Controversial Content Demotion
**As a** Feed Chef user  
**I want** posts with high reply-to-favorite ratios demoted  
**So that** potential "rage bait" ranks lower

**Acceptance Criteria:**
- [ ] Calculate controversy ratio: replies / (favorites + 1)
- [ ] High ratio (> 5) triggers demotion
- [ ] Configurable demotion factor
- [ ] New modifier: `controversyPenalty`

#### FY-061: Author Reputation Signal
**As a** Feed Chef user  
**I want** posts from authors I've previously hidden/muted to rank lower  
**So that** similar content is deprioritized

**Acceptance Criteria:**
- [ ] Track "soft mutes" (hide without muting account)
- [ ] Authors with multiple hidden posts get reputation penalty
- [ ] Penalty applied in scoring, not hard filtering
- [ ] Users can reset author reputation

### Technical Design

```java
// Controversy modifier
public class ControversyModifier implements ScoringModifier {
    @Override
    public double modify(double baseScore, Status status, ModifierConfig config) {
        double controversyRatio = (double) status.repliesCount / 
                                  (status.favouritesCount + 1);
        
        if (controversyRatio > config.controversyThreshold) {
            double penalty = Math.min(0.5, (controversyRatio - config.controversyThreshold) * 0.1);
            return baseScore * (1.0 - penalty);
        }
        return baseScore;
    }
}
```

---

## Epic 8: A/B Testing Framework

**Priority:** 🔵 P3 (Low)  
**Effort:** High (1-2 weeks)  
**Impact:** High  
**Inspired By:** Industry standard for algorithm improvement

### Problem Statement

Without A/B testing, we can't measure if algorithm changes actually improve user experience. X runs extensive experiments to validate changes. We need a lightweight local testing framework.

### User Stories

#### FY-070: Local A/B Testing
**As a** Feed Chef developer  
**I want** to compare two recipe configurations  
**So that** I can measure which performs better

**Acceptance Criteria:**
- [ ] Ability to run two recipes side-by-side
- [ ] Track engagement metrics for each variant
- [ ] Report comparison after N sessions
- [ ] Store results locally for analysis

#### FY-071: Algorithm Metrics Dashboard
**As a** Feed Chef user  
**I want** to see how my feed is performing  
**So that** I can tune my recipe for better results

**Acceptance Criteria:**
- [ ] Track: scroll depth, engagement rate, time-to-first-engagement
- [ ] Show daily/weekly summaries
- [ ] Compare current vs previous recipe versions
- [ ] Export data for external analysis

---

## Epic 9: On-Device Embeddings

**Priority:** 🔵 P3 (Research)  
**Effort:** Very High (1+ months)  
**Impact:** Very High  
**Inspired By:** X's Phoenix two-tower embedding model

### Problem Statement

Feed Chef uses TF-IDF for content similarity, which is fast but limited. Modern recommendation systems use dense embeddings for better semantic understanding. TensorFlow Lite could enable on-device embeddings.

### Research Questions

1. What's the smallest useful embedding model for mobile?
2. Can we pre-compute embeddings for posts server-side?
3. What's the battery/memory impact of on-device inference?
4. Could we use a Mastodon server extension for embeddings?

### Proof of Concept Scope

1. Evaluate MobileBERT or DistilBERT for sentence embeddings
2. Measure inference time and battery impact
3. Compare similarity quality vs TF-IDF
4. Prototype user interest embedding

**Status:** 📋 Research phase - not scheduled

---

## Epic 10: Cross-batch Score Normalization

**Priority:** 🟡 P1 (High)
**Effort:** Medium-High (3-5 days)
**Impact:** High
**Inspired By:** Statistical normalization techniques

### Problem Statement

When fetching posts across extended time windows (e.g., 12h, 24h), different "temporal cohorts" have vastly different engagement baselines. A viral post from 12 hours ago might have 500 likes, while a potentially viral post from 10 minutes ago has 5. Standard percentile filtering on the aggregate list unfairly biases against the newer cohort.

### User Stories

#### FY-080: Cohort-Based Z-Score Normalization
**As a** Feed Chef user
**I want** posts to be ranked relative to other posts from the same time period
**So that** new, rapidly growing posts aren't buried by older viral hits

**Acceptance Criteria:**
- [ ] Posts grouped into age buckets (0-2h, 2-6h, 6-12h, 12h+)
- [ ] Calculate Mean and StdDev for each cohort
- [ ] Compute Z-score for each post: `(Score - Mean) / StdDev`
- [ ] Use Z-score for ranking when enabled

#### FY-081: Smart Age Normalization Toggle
**As a** Feed Chef user
**I want** to toggle "Smart Age Normalization" in my recipe
**So that** I can choose between raw engagement sorting and time-normalized sorting

**Acceptance Criteria:**
- [ ] New recipe option: `cohort_normalization`
- [ ] UI toggle in Builder: "Smart Age Normalization"

### Technical Design

```java
// Cohort Statistics Logic
private static class CohortStats {
    double mean;
    double stdDev;
    // ... calculation logic ...
}

// Z-Score Calculation
double zScore = (rawScore - cohortStats.mean) / Math.max(cohortStats.stdDev, 1.0);
```

### Files to Modify

| File | Changes |
|------|---------|
| `KitchenRanker.java` | Implement CohortStats and Z-score logic |
| `FeedRecipe.java` | Add configuration fields |
| `FeedChefBuilderFragment.java` | Add UI toggle |

---

## Appendix A: Priority Definitions

| Priority | Meaning | Timeline |
|----------|---------|----------|
| 🔴 P0 | Critical - Do first | Next sprint |
| 🟡 P1 | High - Do soon | Next 2-3 sprints |
| 🟢 P2 | Medium - Do when able | Next quarter |
| 🔵 P3 | Low - Nice to have | Future / Research |

## Appendix B: Effort Estimates

| Effort | Meaning |
|--------|---------|
| Low | 1-3 days |
| Medium | 3-7 days |
| High | 1-2 weeks |
| Very High | 2+ weeks |

## Appendix C: Story ID Reference

| Prefix | Epic |
|--------|------|
| FY-00x | Previously Seen Tracking |
| FY-01x | Additive Scoring Model |
| FY-02x | User Interest Profile |
| FY-03x | Enhanced Engagement Signals |
| FY-04x | Score Caching |
| FY-05x | Discovery Engine |
| FY-06x | Negative Signal Weighting |
| FY-07x | A/B Testing Framework |
| FY-08x | On-Device Embeddings |

---

## Changelog

| Date | Version | Changes |
|------|---------|---------|
| 2026-01-20 | 1.0 | Initial backlog creation based on X Algorithm Analysis |

---

*This backlog is a living document. Update status and priorities as development progresses.*
