Here is the **Product Requirement Document (PRD)** and **Technical Specification** for the "Feed Chef" feature. This document is designed to be handed directly to UI/UX designers and Backend/Mobile engineers.

-----

# 1\. Product Requirement Document (PRD)

**Project:** Mastodon Client - "Feed Chef" (Custom Algorithms)
**Persona:** "Casual Casey" (Non-technical, visual, wants control without code).
**Core Metaphor:** Cooking. We are not "coding logic"; we are "creating a recipe."

## 1.1 User Stories

### Story A: The Builder (Creation)

**As a** Casual Social Media User,
**I want to** create a custom feed by selecting "Ingredients" (Sources) and "Flavors" (Topics) in a natural language interface,
**So that** I can curate a specific vibe (e.g., "Art," "News") without understanding Boolean logic or Regex.

  * **Acceptance Criteria:**
      * **UI Structure:** The interface must be divided into 3 vertical "cards": The Pantry (Source), The Diet (Filters), and The Kitchen (Ranking).
      * **Natural Language:** Options must read like a sentence: *"Show me posts from [My Instance] about [Cats]..."*
      * **Live Preview:** A sample feed below the builder must update in real-time (within 500ms) as rules are changed.
      * **Save:** User can name the feed (e.g., "Morning Coffee") and assign an emoji icon.

### Story B: The "Heat" Slider (Statistical Sorting)

**As a** User seeking quality over quantity,
**I want to** adjust a "Heat Slider" from "Fresh" to "Viral,"
**So that** I can hide low-effort posts and only see high-engagement content when I don't have time to scroll everything.

  * **Acceptance Criteria:**
      * **The Slider:** A 5-step slider: **Off (Reorder Only)** $\rightarrow$ Cool (All) $\rightarrow$ Warm (Noticed) $\rightarrow$ Hot (Trending) $\rightarrow$ Fire (Viral).
      * **Off Mode:** When set to 0, the Heat Filter is disabled. All posts from the time window are kept and sorted by score (best first), but nothing is cut. This enables "Feed Reordered" mode, perfect for discovering viral posts from the past 8 hours without losing any content.
      * **Relative Context:** The definition of "Viral" must adapt to the feed. 100 likes is viral for "Local," but 5 likes might be viral for a niche hashtag.
      * **Visual Feedback:** Posts that meet the "Fire" threshold must display a 🔥 badge.

### Story C: The "Diet" (Hard Filtering)

**As a** User with specific boundaries,
**I want to** set strict "Diet Rules" (e.g., No Politics, Must Have Alt Text),
**So that** I can browse safely without manually muting hundreds of accounts.

  * **Acceptance Criteria:**
      * **Accessibility Gate:** A single toggle "Must have Alt Text" that hides all media posts missing descriptions.
      * **Keyword Chips:** Users can type words to exclude. These appear as Red Chips `( No "Spoilers" )`.
      * **Zero-Result State:** If filters are too strict, show a "Relax Filters" button.

### Story D: Recipe Sharing (Social)

**As a** Community Builder,
**I want to** export my "Feed Recipe" as a link or QR code,
**So that** I can share my curation logic with friends (e.g., "Try my 'Safe Science' feed\!").

  * **Acceptance Criteria:**
      * **Export:** Generates a compressed string or JSON file.
      * **Import:** Clicking a recipe link opens a "Taste Test" modal showing a preview of the feed before saving.
      * **Attribution:** Imported feeds display "Chef: @UserHandle" in the metadata.

-----

# 2\. Technical Specifications

**Architecture:** Client-Side Logic.
**Constraint:** Do not rely on server-side modifications. This engine runs locally on the user's device (iOS/Android/Web).

## 2.1 Data Structure: The "Recipe" Schema

We will store user configurations as JSON objects. This schema is the "Source of Truth."

```json
{
  "$schema": "v1/feed-recipe",
  "id": "uuid-v4-string",
  "meta": {
    "name": "Safe Science News",
    "icon": "🧬",
    "author": "@casey@mastodon.social",
    "version": 1
  },
  "pantry": {
    "scope": "federated", // Options: 'home', 'local', 'federated', 'list'
    "list_id": null,
    "hashtags_include": ["science", "physics", "space"],
    "hashtags_exclude": [],
    "fetch_strategy": "mix" // 'mix' pulls 50% scope timeline / 50% hashtag search
  },
  "diet": {
    "hard_filters": {
      "must_have_media": false,
      "must_have_alt_text": true, // THE ACCESSIBILITY GATE
      "no_sensitive_media": true,
      "min_content_length": 20
    },
    "keyword_blocklist": ["politics", "crypto", "drama"]
  },
  "kitchen": {
    "base_sort": "score", // 'chronological' or 'score'
    "modifiers": [
      { "type": "freshness", "decay_minutes": 360 }, // Posts lose points after 6 hours
      { "type": "connection", "bonus_score": 50 }, // +50 pts if author is a mutual
      { "type": "heat", "percentile_threshold": 90 }, // Only show top 10% (if slider is maxed)
      // { "type": "heat", "percentile_threshold": 0 } // Off: Reorder only, no cut (Feed Reordered mode)
    ]
  }
}
```

## 2.2 The "Feed Engine" Logic Pipeline

The client must process posts in 4 distinct stages. To maintain 60fps, this **must run on a background thread/worker.**

### Stage 1: The Pantry (Fetch & Aggregate)

  * **Logic:** Parallel Fetching.
  * If `scope == 'federated'` AND `hashtags_include == ['science']`:
      * `Thread A`: Fetch `api/v1/timelines/public?remote=true`
      * `Thread B`: Fetch `api/v1/timelines/tag/science`
  * **Deduplication:** Merge arrays and remove duplicate IDs.

### Stage 2: The Diet (Hard Filtering)

  * **Input:** Raw Array of Posts.
  * **Operation:** `filter()` loop.
  * **Pseudo-Code:**
    ```javascript
    function applyDiet(posts, rules) {
      return posts.filter(post => {
        // 1. Keyword Check (Case insensitive)
        if (rules.keyword_blocklist.some(word => post.content.includes(word))) return false;

        // 2. Alt Text Check (Critical for accessibility)
        if (rules.hard_filters.must_have_alt_text) {
           const hasMedia = post.media_attachments.length > 0;
           const missingAlt = post.media_attachments.some(m => !m.description);
           if (hasMedia && missingAlt) return false;
        }

        return true; // Keep post
      });
    }
    ```

### Stage 3: The Kitchen (Scoring & Sorting)

This is where the "Heat Slider" lives. We do **not** filter here; we **score**.

**A. The Heat Formula:**
For every post, calculate a raw `EngagementScore`:
$$Score = (Favorites \times 1) + (Reblogs \times 2.5) + (Replies \times 1.5)$$
*Note: Reblogs are weighted highest as they indicate "Reach Potential."*

**B. The Contextual Threshold (The Percentile Model):**
We cannot use fixed numbers. We must calculate the "Temperature" of the *current batch*.

1.  Extract all scores from the current array of \~100 posts.
2.  Sort scores ascending to find Percentiles: P50 (Median), P75, P90.
3.  **Apply Slider Logic:**
      * **Cool:** Show All.
      * **Warm:** Filter out posts where `Score < P50`.
      * **Hot:** Filter out posts where `Score < P75`.
      * **Fire:** Filter out posts where `Score < P90`.

**C. The Final Sort:**
If the slider is set to "Chronological", sort by `created_at`.
If set to "Algorithmic", sort by `EngagementScore`.

### Stage 4: Rendering

  * Inject the sorted list into the UI Recycler View / Virtual DOM.
  * **Decorator:** If `Score > P90`, inject a `🔥` badge into the post metadata component.

## 2.3 Implementation Roadmap

### Phase 1: The Skeleton

  * **UI:** Implement the 3-card view (Pantry/Diet/Kitchen) with dummy data.
  * **Core:** Build the `FeedRecipe` class and JSON serialization.

### Phase 2: The Engine

  * **Networking:** Implement the "Aggregated Fetch" (Scope + Tags).
  * **Logic:** Implement the `applyDiet` filter function.
  * **Validation:** Unit tests for filtering logic (ensure keywords and alt-text checks work 100%).

### Phase 3: The Heat

  * **Math:** Implement the P50/P90 percentile calculator.
  * **UX:** Wire up the slider to the filter threshold.
  * **Optimization:** Ensure score calculation doesn't drop frames on scroll.

### Phase 4: Sharing

  * **Deep Linking:** Register a custom URL scheme (`mastoclient://recipe/...`).
  * **Parsing:** Logic to safely import JSON (sanitize inputs to prevent injection attacks).

## 2.4 Critical Risk Factors & Mitigations

1.  **Rate Limiting:** Aggressive fetching (e.g., 5 tags at once) will hit Mastodon API limits (usually 300/5min).
      * *Mitigation:* Implement a "Request Queue" with a 1-second delay between hashtag fetches.
2.  **Empty Feeds:** High "Heat" thresholds on small instances will result in 0 posts.
      * *Mitigation:* "Fallback Mode." If `Fire` mode returns \< 5 posts, automatically lower threshold to `Hot` and display a toast: *"Not enough data for Viral view, showing Trending instead."*
3.  **Performance:** Regex filtering on the main thread will freeze the app.
      * *Mitigation:* All text processing must happen in a background Dispatch Queue (iOS) or Coroutine (Android).