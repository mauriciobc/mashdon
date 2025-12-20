# 🧪 Optimal Test Recipes for Feed Chef Evaluation

This document describes a comprehensive set of test recipes designed to evaluate the effectiveness of the Feed Chef algorithm implementation.

## 📋 Overview

The test suite consists of **15 carefully crafted recipes**, each targeting specific components of the three-stage pipeline:

| Stage | Components Tested |
|-------|-------------------|
| **PANTRY** | Scope fetching, hashtag inclusion, network reach |
| **DIET** | Hard filters, keyword blocklist, sentiment filter |
| **KITCHEN** | Heat, freshness, clustering, diversity, trending |

## 🎯 Test Recipe Summary

### 1. Baseline & Control Tests

| Recipe | Purpose | Key Settings |
|--------|---------|--------------|
| `test-baseline-001` | Establish baseline | No modifiers, chronological sort |
| `test-extreme-filter-015` | Stress test | Maximum filtering, edge cases |

### 2. Individual Modifier Tests

| Recipe | Modifier | Expected Behavior |
|--------|----------|-------------------|
| `test-heat-only-002` | Heat P50 | ~50% filter rate |
| `test-freshness-only-003` | Freshness 6h | Time-based decay |
| `test-sentiment-boost-004` | Sentiment +20% | Positive content boost |
| `test-similarity-cluster-005` | Clustering | Group similar content |
| `test-diversity-006` | Diversity | Limit posts per author |
| `test-trending-boost-012` | Trending | Boost trending hashtags |

### 3. Pantry/Source Tests

| Recipe | Focus | Key Settings |
|--------|-------|--------------|
| `test-hashtag-focus-007` | Hashtag inclusion | `#tech`, `#programming` |
| `test-network-reach-010` | Social graph | 2-degree connections |

### 4. Diet/Filter Tests

| Recipe | Focus | Key Settings |
|--------|-------|--------------|
| `test-diet-strict-008` | All hard filters | Media, alt-text, length, sentiment |
| `test-keyword-blocklist-009` | Word blocking | spam, crypto, nft |

### 5. Combined/Optimal Tests

| Recipe | Purpose | Key Settings |
|--------|---------|--------------|
| `test-combined-optimal-011` | Best federated settings | Heat 70, freshness, clustering, diversity |
| `test-scope-home-vs-federated-013` | Optimal for home | Heat 40, freshness 8h |
| `test-more-like-this-014` | Focus keywords | Coffee-related terms |

## 🔬 Detailed Test Descriptions

### Test 1: Baseline Control (`test-baseline-001`)
**Goal:** Establish baseline behavior without any algorithm intervention.

```json
{
  "pantry": { "scope": "home" },
  "diet": { "hard_filters": { "all": false } },
  "kitchen": { "base_sort": "chronological", "modifiers": [] }
}
```

**Metrics to capture:**
- Total posts fetched
- Natural engagement distribution
- Post age distribution

---

### Test 2: Heat Threshold (`test-heat-only-002`)
**Goal:** Verify percentile-based filtering works correctly.

```json
{
  "kitchen": {
    "modifiers": [{ "type": "heat", "percentile_threshold": 50 }]
  }
}
```

**Expected outcomes:**
- ~50% of posts should be filtered
- Remaining posts should have above-median engagement
- Formula validation: `if (score < P50_threshold) filter`

---

### Test 3: Freshness Decay (`test-freshness-only-003`)
**Goal:** Verify time-based score decay formula.

```json
{
  "kitchen": {
    "modifiers": [{ "type": "freshness", "decay_minutes": 360 }]
  }
}
```

**Formula being tested:**
```
factor = max(0, 1 - (age_minutes / decay_minutes))
score = base_score * factor
```

| Post Age | Expected Multiplier |
|----------|---------------------|
| 0 min    | 1.0                 |
| 180 min  | 0.5                 |
| 360 min  | 0.0                 |

---

### Test 4: Sentiment Boost (`test-sentiment-boost-004`)
**Goal:** Verify sentiment analysis integration.

```json
{
  "kitchen": {
    "modifiers": [{ "type": "sentiment_boost", "sentiment_boost": 0.2 }]
  }
}
```

**Formula being tested:**
```
if (sentiment > 0):
    boost = 1 + (sentiment * 0.2)
    score *= boost
```

---

### Test 5: Similarity Clustering (`test-similarity-cluster-005`)
**Goal:** Verify TF-IDF clustering groups similar content.

```json
{
  "kitchen": {
    "modifiers": [{
      "type": "similarity_cluster",
      "similarity_threshold": 0.5,
      "max_per_cluster": 2,
      "cluster_strategy": "best_score"
    }]
  }
}
```

**Expected behavior:**
- Posts with cosine similarity > 0.5 are clustered
- Only top 2 posts per cluster are kept
- Best scoring posts selected within cluster

---

### Test 6: Diversity Filter (`test-diversity-006`)
**Goal:** Prevent feed domination by single authors.

```json
{
  "kitchen": {
    "modifiers": [{
      "type": "diversity",
      "diversity_dimensions": ["author"],
      "max_per_cluster": 3
    }]
  }
}
```

---

### Test 7: Hashtag Focus (`test-hashtag-focus-007`)
**Goal:** Verify hashtag fetching and prioritization.

```json
{
  "pantry": {
    "scope": "federated",
    "hashtags_include": ["tech", "programming"],
    "fetch_strategy": "mix"
  }
}
```

**Verification points:**
- Parallel hashtag fetching
- Deduplication with LinkedHashSet
- Hashtag posts prioritized in results

---

### Test 8: Strict Diet (`test-diet-strict-008`)
**Goal:** Test all hard filters simultaneously.

```json
{
  "diet": {
    "hard_filters": {
      "must_have_media": true,
      "must_have_alt_text": true,
      "no_sensitive_media": true,
      "min_content_length": 50,
      "positive_only": true
    }
  }
}
```

**Expected filter rate:** >70%

---

### Test 9: Keyword Blocklist (`test-keyword-blocklist-009`)
**Goal:** Verify word-boundary regex matching.

```json
{
  "diet": {
    "keyword_blocklist": ["spam", "crypto", "nft"]
  }
}
```

**Regex pattern used:** `\bword\b`

---

### Test 10: Network Reach (`test-network-reach-010`)
**Goal:** Test social graph filtering.

```json
{
  "pantry": {
    "network_reach": {
      "enabled": true,
      "max_degrees": 2,
      "include_self": true,
      "include_unknown": false
    }
  }
}
```

---

### Test 11: Combined Optimal (`test-combined-optimal-011`)
**Goal:** Test all modifiers working together.

```json
{
  "kitchen": {
    "modifiers": [
      { "type": "heat", "percentile_threshold": 70 },
      { "type": "freshness", "decay_minutes": 1440 },
      { "type": "similarity_cluster", ... },
      { "type": "diversity", ... }
    ]
  }
}
```

---

### Test 12: Trending Boost (`test-trending-boost-012`)
**Goal:** Verify TrendAnalyzer integration.

```json
{
  "kitchen": {
    "modifiers": [{
      "type": "trending",
      "time_window_hours": 24,
      "growth_threshold": 2.0
    }]
  }
}
```

---

### Test 13: Home Scope Optimal (`test-scope-home-vs-federated-013`)
**Goal:** Compare scope-specific settings.

| Scope | Heat | Freshness | Rationale |
|-------|------|-----------|-----------|
| Home | 40 | 480 min | Lower volume, faster engagement |
| Federated | 70 | 1440 min | High volume, slower engagement |

---

### Test 14: More Like This (`test-more-like-this-014`)
**Goal:** Test focus keyword sorting.

```json
{
  "kitchen": {
    "active_focus_keywords": ["coffee", "espresso", "brewing", "beans", "grinder"],
    "focus_decay": 1.0
  }
}
```

---

### Test 15: Extreme Filter Stress Test (`test-extreme-filter-015`)
**Goal:** Verify graceful handling of edge cases.

```json
{
  "diet": {
    "hard_filters": { "all": true },
    "keyword_blocklist": ["the", "a", "is", "are"]
  },
  "kitchen": {
    "modifiers": [{ "type": "heat", "percentile_threshold": 95 }]
  }
}
```

**Expected:** Very few or zero posts, no crashes.

---

## 📊 Evaluation Matrix

### Metrics to Measure

| Metric | Description |
|--------|-------------|
| `initial_post_count` | Posts from Pantry |
| `after_diet_count` | Posts after Diet filters |
| `after_kitchen_count` | Final post count |
| `diet_filter_rate` | % filtered by Diet |
| `kitchen_filter_rate` | % filtered by Kitchen |
| `score_mean` | Average engagement score |
| `score_p90` | 90th percentile score |
| `execution_time_ms` | Processing time |

### Quality Indicators

| Indicator | Target |
|-----------|--------|
| Engagement improvement | >50% vs baseline |
| Topic diversity | >0.7 (0-1 scale) |
| Author diversity | >0.8 (0-1 scale) |
| Freshness balance | ~60% < 6h old |

### Recommended Comparisons

1. **Baseline vs Optimal:** `test-baseline-001` vs `test-combined-optimal-011`
2. **Heat vs Freshness:** `test-heat-only-002` vs `test-freshness-only-003`
3. **Home vs Federated:** `test-scope-home-vs-federated-013` vs `test-combined-optimal-011`
4. **Strict vs Permissive:** `test-diet-strict-008` vs `test-baseline-001`

---

## 🚀 How to Run

### Single Recipe Evaluation
```bash
# Extract a single recipe and evaluate
jq '.test_recipes[0]' test_recipes_optimal.json > /tmp/test.json
python3 evaluate_recipes.py --recipe-file /tmp/test.json --detailed
```

### Compare All Recipes
```bash
# Create individual files for comparison
for i in $(seq 0 14); do
  jq ".test_recipes[$i]" test_recipes_optimal.json > "recipe_test_$i.json"
done

# Evaluate each
for f in recipe_test_*.json; do
  python3 evaluate_recipes.py --recipe-file "$f" --detailed --output "${f%.json}_metrics.json"
done
```

### With Real API Data
```bash
python3 evaluate_recipes.py --recipe-file test_recipes_optimal.json --use-api --config config.json
```

### Generate HTML Report
```bash
python3 evaluate_recipes.py --recipe-file test_recipes_optimal.json --html --output evaluation_report.html
```

---

## ✅ Success Criteria

A successful implementation should demonstrate:

1. **Baseline Comparison:** Combined optimal recipe shows >50% engagement improvement
2. **Heat Filter:** P50 threshold filters approximately 50% of posts
3. **Freshness Decay:** Score decreases linearly with age
4. **Clustering:** Similar posts are grouped, max_per_cluster respected
5. **Diversity:** No single author dominates the feed
6. **Edge Cases:** System handles empty results gracefully

---

## 📁 File Location

Test recipes JSON: `/home/mauriciobc/Documentos/Code/moshidon/test_recipes_optimal.json`
