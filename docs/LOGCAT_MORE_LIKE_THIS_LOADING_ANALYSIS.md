# Logcat analysis: "More like this" stuck in loading

## Collection

- **Script**: `docs/collect_more_like_this_logcat.sh`
- **Usage**: `./docs/collect_more_like_this_logcat.sh` (dump buffer) or `./docs/collect_more_like_this_logcat.sh 45` (capture 45s)
- **Sample file**: `docs/logcat_more_like_this_20260309_182059.txt` (filtered; raw kept as `logcat_raw_more_like_this_*.txt`)

## Findings

1. **No "fetchRelatedPostsForStatus" or "moreLikeThis parallel" in log**  
   The filtered log did not show lines from the "More like this" fetch path. That can mean the capture was from before/after the tap, or the app never reached the search (see cause below).

2. **Root cause: same executor as main feed**  
   `fetchRelatedPostsForStatus` was queuing work on the same single-thread **executor** used by `processFeed`. When the user opened "More like this" while the Feed Chef timeline was still loading:
   - The main executor was busy running `processFeed` (pantry/diet/kitchen and possibly background full-window fetch).
   - The runnable for `fetchRelatedPostsForStatus` was queued and waited.
   - So the "More like this" screen stayed in loading until the main feed finished, or appeared stuck.

3. **No app crashes in filtered log**  
   Exceptions in the capture were from system (BluetoothPowerStatsCollector, WindowManager DeadObjectException on exit). No FATAL or app-level NullPointer from our code.

## Fixes applied

### 1. Executor (stuck when Feed Chef was loading)

- **FeedEngineImpl**: Added a dedicated **moreLikeThisExecutor** (single-thread) and use it in `fetchRelatedPostsForStatus` instead of the main `executor`.
- **shutdown()**: Call `moreLikeThisExecutor.shutdownNow()` so the engine shuts down cleanly.

### 2. loadData() never called (stuck loading forever)

- **Cause**: Other list fragments (e.g. `ListTimelineFragment`, `HashtagTimelineFragment`) call `loadData()` from `onShown()` when `!loaded && !dataLoading`. `MoreLikeThisTimelineFragment` did not override `onShown()` and never called `loadData()`, so `doLoadData()` (and thus the ViewModel fetch) was never triggered and the screen stayed in the base fragment’s loading state.
- **MoreLikeThisTimelineFragment**:
  - In `onViewCreated()`, after setting up the observer, call `loadData()` when `!loaded && !dataLoading`.
  - Override `onShown()` and call `loadData()` when `!loaded && !dataLoading` (same pattern as other list fragments).

With both fixes, opening "More like this" starts the fetch and the screen leaves loading when the search completes (or on error).

## How to reproduce and re-check

1. Open Feed Chef timeline (recipe that loads from network).
2. While the feed is still loading, tap "More like this" on a post.
3. Confirm the "More like this" screen leaves loading (shows results or empty/error) instead of staying stuck.
4. Optional: run `./docs/collect_more_like_this_logcat.sh 30` during the flow and inspect for `FeedEngine` / `moreLikeThis` / `FEED_AUDIT` lines.
