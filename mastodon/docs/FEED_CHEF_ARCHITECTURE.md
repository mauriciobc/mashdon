# Feed Chef Architecture

This document describes the architecture of the Feed Chef algorithmic feed system, including its main components, data flow, and processing pipeline.

## Overview

Feed Chef is a modular system designed to provide a customizable algorithmic timeline for Mastodon. It separates feed generation into three distinct stages: **Pantry** (Fetching), **Diet** (Filtering), and **Kitchen** (Ranking).

## Core Components

### 1. FeedEngine (`FeedEngineImpl`)
The central orchestrator that coordinates the entire pipeline.
- **Responsibilities:**
  - Manages the lifecycle of feed processing requests.
  - Handles "Extended Mode" (two-pass fetch for better history coverage).
  - Coordinates `PantryFetcher`, `DietFilter`, and `KitchenRanker`.
  - Manages caching via helper services.
- **Key Changes:**
  - Decoupled trending logic into `TrendingService`.
  - Decoupled keyword compilation into `KeywordPatternManager`.
  - Improved sentiment cache lifecycle (only clears on recipe change).

### 2. Pantry (`PantryFetcher`)
Responsible for fetching raw statuses from various sources (API, Database, Search).
- **Responsibilities:**
  - Fetches Timeline (Home, Local, Federated, List).
  - Fetches Extended History (API paging or database).
  - Merges and deduplicates results.
  - Injects "More Like This" and Trending posts if configured.
- **Refactoring:**
  - Logic broken down into helper methods: `fetchExtendedIfNeeded`, `fetchScopeAndHashtags`, `mergeAndDeduplicate`.
  - Fixed logic for `endPantry` reporting.

### 3. Diet (`DietFilter`)
Applies hard filters to remove unwanted content before ranking.
- **Filters:**
  - **Keyword Blocklist:** Regex-based content filtering (managed by `KeywordPatternManager`).
  - **Hard Filters:** Media requirements, sensitive content, reply visibility.
  - **Network Reach:** Filters based on follows/followers graph.
  - **Sentiment:** Filters out negative content if configured.

### 4. Kitchen (`KitchenRanker`)
Scores, ranks, and sorts the filtered statuses.
- **Responsibilities:**
  - **Scoring:** Calculates base score (Interaction + Time Decay) and applies modifiers (Freshness, Trending, Sentiment).
  - **Heat Filter:** dynamic percentile-based cut (P50, P90) to remove low-quality posts.
  - **Clustering:** Groups similar posts (K-Means) to ensure diversity.
  - **Sorting:** Final sort by score or Chronological.
- **Refactoring:**
  - Magic numbers replaced with `FeedChefConstants`.
  - Safety improvements in percentile calculation.
  - Uses `TrendingService` cache for trending boosts.

## Helper Services

### `TrendingService`
Manages background fetching and caching of server-wide trending data (Hashtags and Statuses).
- **Behavior:** Refreshes every 4 minutes (cache valid for 5).
- **Thread Safety:** Uses atomic references for non-blocking read/write.

### `KeywordPatternManager`
Compiles and caches regex patterns for keyword filtering.
- **Optimization:** Avoids recompiling regexes on every feed pass if configuration hasn't changed.

### `FeedChefConstants`
Centralized configuration for algorithm thresholds, cache durations, and default limits.

## Extended Mode Flow

1. **Pass 1 (Fast Pass):**
   - Fetches standard timeline page.
   - Runs full pipeline (Pantry -> Diet -> Kitchen).
   - Emits results immediately to UI.

2. **Pass 2 (Background Pass):**
   - Fetches extended history (e.g., past 12 hours).
   - Runs full pipeline with higher count limit (4x).
   - Merges results into the existing list.
   - **Goal:** Surface high-engagement older posts that would be missed by standard pagination.
