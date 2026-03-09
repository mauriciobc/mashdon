# Feed Chef Timeline: Refresh vs Append — Evidence & Root Cause

**Post-correction verification:** The behavior described below (full replace on refresh) was later corrected. Log analysis confirming **merge+reorder**, **REFRESH_NEWER** (sinceId), and **incremental background** is in **`docs/FEED_CHEF_CORRECTION_VERIFICATION.md`**.

---

## Objective

Determine whether Feed Chef **overwrites** the timeline on refresh instead of **fetching new posts, appending to cache, re-sorting, and keeping most relevant on top** (like the Algorithmic timeline). Collect log evidence and compare implementations.

---

## 1. Collected evidence (device run)

**Source:** `docs/logcat_feed_chef_evidence.txt` (19 FEED_AUDIT lines from a single session: first load → cache update → pull-to-refresh → pagination).

### First load (08:36:31–08:36:32)

| Time     | Event |
|----------|--------|
| 08:36:31 | `doLoadData isRefreshRequest=false paginationMaxID=null data.size=0` — initial load (empty list). |
| 08:36:31 | `processFeed recipe_id=... maxId=null count=40` — full path (no pagination). |
| 08:36:32 | `fast path: returning first 20 items` → `background full-window fetch submitted/started`. |
| 08:36:32 | `onCompleteWithResult items=20 hasMore=true (wasRefreshRequest=false → will append)` — UI gets 20 items. |
| 08:36:38 | `background full-window fetch completed, pantry=398, kitchen=315` → `invoking onTimelineCacheUpdated, items=315`. |
| 08:36:38 | **`onTimelineCacheUpdated REPLACING list: prev data.size=20 → new items=315 (full overwrite, no merge)`** — list goes from 20 to 315; full replace, no merge. |

### Pull-to-refresh (08:37:13–08:37:15)

| Time     | Event |
|----------|--------|
| 08:37:13 | `doLoadData isRefreshRequest=true paginationMaxID=null data.size=335` — **refresh with 335 items already on screen**. |
| 08:37:13 | `processFeed maxId=null count=40` — **same as first load**: full refetch, not “new posts only”. |
| 08:37:14 | `fast path: returning first 20 items` → background full-window submitted/started. |
| 08:37:14 | `onCompleteWithResult items=20 hasMore=true (wasRefreshRequest=true → will replace then background overwrites)` — UI **replaced** with 20 items (base clears on refresh). |
| 08:37:14 | `doLoadData isRefreshRequest=false paginationMaxID=116199006390093181 data.size=15` — **preloader triggered pagination** (user scrolled). |
| 08:37:14 | `processFeed maxId=116199006390093181` — pagination request; **previous processFeed cancelled** → **`background full-window fetch cancelled (interrupted)`**. |
| 08:37:15 | `onCompleteWithResult items=38 hasMore=true (wasRefreshRequest=false → will append)` — 38 items **appended** (pagination). |

### Findings from this run

1. **Refresh = full replace path:** On refresh, `paginationMaxID=null` and `maxId=null` → engine does full time-window path (fast 20 + background full window). No “new posts only” request.
2. **Replace is explicit in logs:** `onTimelineCacheUpdated REPLACING list: prev data.size=20 → new items=315 (full overwrite, no merge)`.
3. **Refresh then scroll:** Refresh delivered 20 items and started background full-window; scroll triggered pagination, which **cancelled** the background task. So after refresh the user saw 20 items, then +38 from pagination (58 total), and never got the full-window replace (315) for that refresh.
4. **Pagination works as append:** When `maxId` is non-null, `onCompleteWithResult` reports “will append” and items are added; no `onTimelineCacheUpdated` on pagination.

---

## 2. How to collect logs (re-run)

```bash
adb logcat -c
# use app: open recipe, optional pull-to-refresh / scroll
adb logcat -d -v time 2>&1 | grep FEED_AUDIT > docs/logcat_feed_chef_evidence.txt
```

### Expected log sequence on **refresh**

1. `doLoadData isRefreshRequest=true paginationMaxID=null data.size=N`
2. `processFeed ... maxId=null count=... (null maxId = refresh/first load, non-null = pagination)`
3. `fast path: returning first 20 items ...` → `background full-window fetch submitted/started`
4. `onCompleteWithResult items=20 hasMore=true (wasRefreshRequest=true → will replace then background overwrites)`
5. `background full-window fetch completed` → `onTimelineCacheUpdated REPLACING list: prev data.size=... → new items=M (full overwrite, no merge)`

On **pagination** (scroll): `doLoadData isRefreshRequest=false paginationMaxID=<id>`, `processFeed maxId=<id>`, `onCompleteWithResult (wasRefreshRequest=false → will append)`; no `onTimelineCacheUpdated`.

---

## 3. Feed Chef timeline — current behavior

### Refresh flow (pull-to-refresh or first load)

| Step | What happens |
|------|----------------|
| 1 | `onRefresh()` → `refreshing = true`, `loadData()` → `doLoadData(0, count)`. |
| 2 | `getMaxID()` returns **null** when `refreshing` (see `FeedChefTimelineFragment.getMaxID()`). |
| 3 | `engine.processFeed(recipe, null, requestCount, ...)` → **same as first load**: time-window fast path. |
| 4 | Engine: fetch 1 page pantry, Diet, Kitchen → return first 20 items; schedule **background full-window** fetch. |
| 5 | `onCompleteWithResult(result)` → fragment calls `onDataLoaded(result.items, result.hasMore)` → UI shows 20 items (and clears/replaces if base treats this as refresh). |
| 6 | Background finishes full window → `onTimelineCacheUpdated(fullResult)` → fragment merges with current list (MERGE+REORDER). |

**Background full-window (recent):** The full window is now fetched via **pagination** (page by page, like the algorithmic timeline). The background task for federated/local time-window recipes calls `fetchFederatedOrLocalWithTimeWindow` directly: it fetches one page, checks the oldest post’s **content** (original) `createdAt` for the window boundary (ignoring boost time), then continues or stops. So we “go backwards page to page UNTIL we hit the window” using post datetime and ignoring boosts.

So on every refresh:

- We **do not** fetch “only new posts since top”.
- We **re-fetch the full time window** (same as initial load).
- We **replace** the whole list when the background full-window completes (`onTimelineCacheUpdated`), i.e. **overwrite**, not append + merge.

### Pagination flow (scroll)

- `getMaxID()` returns `maxID` (non-null).
- `processFeed(recipe, maxID, count, ...)` fetches next page.
- `onCompleteWithResult` dedupes against `data` and calls `onDataLoaded(itemsToShow, hasMore)` with only **new** items → **append** is correct.

So: **refresh = full refetch + full replace; pagination = append**. There is no “refresh = fetch new only + merge + re-sort” path.

---

## 4. Algorithmic timeline — comparison

- **Extends** `HomeTimelineFragment`, which uses `CacheController.getHomeTimeline()` and has a **loadNewPosts()** path (since_id from top of list).
- **Base** `onNewDataAvailable(List<Status> newItems)`: just **prependItems(newItems, true)**.
- **AlgorithmicTimelineFragment** **overrides** `onNewDataAvailable` to:
  1. Dedupe: `uniqueNewItems = new items not in current data`.
  2. Combine: `combinedList = uniqueNewItems + currentDataSnapshot` (new on top).
  3. Re-rank: `applyAlgorithmWithCache(combinedList)` (or a window) so “most relevant” stay on top.
  4. Update: replace `data` and `displayItems` with `combinedList` and use **DiffUtil** for smooth UI updates.

So Algorithmic:

- Gets **new** posts (from home timeline / loadNewPosts).
- **Merges** with existing cache (new + existing).
- **Re-sorts** by score (algorithm).
- Shows **most relevant on top** while keeping existing content.

Feed Chef has no equivalent of `onNewDataAvailable` and no “fetch only new + merge + re-sort” path; refresh is “full refetch + replace”.

---

## 5. Root cause hypotheses

### Hypothesis A (primary): Refresh is implemented as “full refetch + replace”, not “new only + merge + re-sort”

- **Evidence (see §1 and `logcat_feed_chef_evidence.txt`):**  
  - On refresh, `getMaxID()` returns null → `processFeed(recipe, null, ...)` → time-window **full** path (fast 20 + background full window). Logs: `doLoadData isRefreshRequest=true paginationMaxID=null data.size=335`, `processFeed maxId=null`.  
  - No API or engine path that means “give me only posts newer than current top”.  
  - `onTimelineCacheUpdated` always does `onClearItems()` + `onDataLoaded(fullResult.items, false)` → full overwrite. Log: `onTimelineCacheUpdated REPLACING list: prev data.size=20 → new items=315 (full overwrite, no merge)`.
- **Conclusion:** By design, refresh **overwrites** the list with a brand-new full-window result; it does **not** append new posts to the existing cache and re-sort.

### Hypothesis B: No “new posts only” API for Feed Chef

- Home timeline has `loadNewPosts()` (since_id) and `onNewDataAvailable`.
- Feed Chef engine has no “since_id” or “only newer than X” for time-window recipes; it only has “first page (fast path)” and “full window (background)”. So we **cannot** today “fetch only new posts” on refresh without adding such a concept (e.g. since_id / top post id) and a dedicated path.

### Hypothesis C: Cache is not “accumulated”; it is “last full window”

- Engine does not maintain an in-memory “cache” that grows with each refresh (old + new).  
- “Cache” here means “last full-window result” used in `onTimelineCacheUpdated`.  
- So “append to cache and re-sort” would require a different design: e.g. persist or hold a merged list (existing + new), then re-run Kitchen sort on that merged list and update UI (similar to Algorithmic’s merge + applyAlgorithmWithCache).

---

## 6. Summary table

| Aspect | Algorithmic timeline | Feed Chef timeline (current) |
|--------|----------------------|------------------------------|
| New posts on refresh | Yes (loadNewPosts / since_id) | No; full window refetch |
| Merge with existing | Yes (uniqueNewItems + currentData) | No; full replace |
| Re-sort after merge | Yes (applyAlgorithmWithCache) | N/A (no merge) |
| UI update | DiffUtil (smooth) | onClearItems + onDataLoaded (full replace) |
| “Most relevant on top” on refresh | Yes (re-rank combined list) | Only by re-fetching full window and replacing |

---

## 7. Recommendations (for a future “refresh = append + re-sort” behavior)

1. **Define “new posts” for Feed Chef**  
   For time-window recipes, e.g. “posts newer than current top item’s createdAt” (or id), and add an engine path that fetches only that (or a first page from “now” and merges).

2. **Merge + re-sort in UI**  
   On refresh, fetch only new posts; in the fragment, merge with current `data`, run Kitchen (or equivalent) sort on the merged list, then update UI (e.g. replace `data`/`displayItems` with merged+sorted list, optionally with DiffUtil).

3. **Optional: in-memory cache**  
   Keep a “full window” or “merged” list in the engine or fragment and refresh it by merging new posts and re-sorting, instead of always replacing with a single new full-window result.

The audit logs added in code (FEED_AUDIT) allow verifying the above flow on device and matching this document’s description.

---

## 8. Implemented fix behavior (refresh incremental + mobile-safe background)

The refresh/timeline flow now follows this contract:

1. **Initial load (`INITIAL_FAST`)**  
   Engine returns fast top items for time-window recipes and still schedules background full-window fetch.

2. **Pull-to-refresh (`REFRESH_NEWER`)**  
   Fragment sends `sinceId` (newest known status id in memory) and engine fetches only newer posts for the configured scope.
   The result is filtered by the recipe window (`timeWindowHours`) and merged into current timeline with dedupe.

3. **Pagination (`PAGINATION_OLDER`)**  
   Older posts continue to load using `maxId` and append semantics.

4. **Background cache update merge**  
   `onTimelineCacheUpdated` no longer performs `clear + replace`; it now merges ordered background results into current data with dedupe and rebuilds display items.

5. **Concurrency guard**  
   Fragment keeps a `requestGeneration` token and ignores stale callbacks from cancelled/older requests.

6. **Rate-limit and mobile budget protections**  
   - time-window scope fetch now retries `429/503` with exponential backoff + jitter (bounded attempts);
   - time-window hashtag parallelism is reduced (`max 1`) to lower network/CPU pressure;
   - foreground refresh/pagination cancels obsolete background work.

### Expected FEED_AUDIT sequence after fix

- `doLoadData requestMode=INITIAL_FAST ...` on first load
- `onCompleteWithResult mode=INITIAL_FAST ...`
- `onTimelineCacheUpdated mode=INITIAL_FAST MERGE+REORDER ...`
- pull-to-refresh: `doLoadData requestMode=REFRESH_NEWER ... sinceID=<id>`
- `processFeed ... mode=REFRESH_NEWER ... sinceId=<id>`
- `onCompleteWithResult mode=REFRESH_NEWER ...` (no full replace)
- pagination: `doLoadData requestMode=PAGINATION_OLDER ...`

### FEED_AUDIT logs for parallel fetches

Use these to verify parallel pantry and time-window behaviour (filter logcat by `FEED_AUDIT`):

- **Pantry (parallel tasks):**
  - `FEED_AUDIT: parallel pantry started scope=... totalTasks=...` — start of parallel work (scope + N hashtags).
  - `FEED_AUDIT: parallel pantry submitted federated/local time-window maxPages=...` — when using time-window path.
  - `FEED_AUDIT: parallel pantry federated/local task done items=...` — time-window task finished.
  - `FEED_AUDIT: parallel pantry hashtag fetch started tag=...` — each hashtag request started.
  - `FEED_AUDIT: scope fetch success scope=... items=...` / `FEED_AUDIT: scope fetch error scope=...` — scope request result.
  - `FEED_AUDIT: scope fetch retry scope=... attempt=... delayMs=...` — scope retry after 429/503.
  - `FEED_AUDIT: hashtag fetch success tag=... items=...` / `FEED_AUDIT: hashtag fetch error tag=...` — hashtag result.
  - `FEED_AUDIT: parallel pantry moreLikeThis ...` — More Like This start/done/cancelled/error.
  - `FEED_AUDIT: parallel pantry awaiting latch ...` — before waiting on all tasks.
  - `FEED_AUDIT: parallel pantry done scope=... hashtags=... moreLikeThis=... completed=...` — pantry summary.

- **Time-window (paginated public timeline):**
  - `FEED_AUDIT: time-window fetch started scope=... maxPages=...`
  - `FEED_AUDIT: time-window page fetch page=... maxId=...` — each page start.
  - `FEED_AUDIT: time-window page done page=... items=...` — page success.
  - `FEED_AUDIT: time-window page retry page=... attempt=... delayMs=...` — retry after rate limit.
  - `FEED_AUDIT: time-window fetch finished totalItems=...`

- **Refresh newer (incremental):**
  - `FEED_AUDIT: pantry newer started scope=... sinceId=... count=...`
  - `FEED_AUDIT: pantry newer done scopeResults=... unique=...`

- **More Like This (parallel searches):**
  - `FEED_AUDIT: moreLikeThis parallel search started hashtagSearches=... keywordSearches=...`
  - `FEED_AUDIT: moreLikeThis hashtag done tag=... items=...` / `FEED_AUDIT: moreLikeThis keyword done ...`
  - `FEED_AUDIT: moreLikeThis parallel done unique=... raw=...`

This confirms the timeline keeps relevant ordering while new posts are merged incrementally and older cache loading remains background-safe for mobile.
