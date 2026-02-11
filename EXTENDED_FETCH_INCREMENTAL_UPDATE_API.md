# Extended Fetch Incremental Update API Specification

## Overview

When `FeedResult.isIncrementalUpdate == true`, the UI must merge results instead of replacing them completely. This document specifies the complete API contract for implementing incremental updates in the UI layer.

## Use Cases

Incremental updates are used in the following scenarios:

1. **Pass 2 of Extended Mode**: After Pass 1 returns fast results, Pass 2 enriches the feed with older high-engagement posts
2. **Background Refresh**: When feed is refreshed in background while user is viewing it
3. **Feed Enrichment**: When additional posts are fetched to improve feed quality

## Merge Algorithm

### Step 1: Preserve Visible Posts

**Goal**: Keep user's current viewport context intact.

**Implementation**:
```java
// Get current scroll position
int scrollY = recyclerView.computeVerticalScrollOffset();
int viewportHeight = recyclerView.getHeight();

// Calculate visible range
int firstVisible = layoutManager.findFirstVisibleItemPosition();
int lastVisible = layoutManager.findLastVisibleItemPosition();

// Preserve posts within 2 viewport heights above/below
int preserveStart = Math.max(0, firstVisible - (2 * itemsPerViewport));
int preserveEnd = Math.min(currentList.size(), lastVisible + (2 * itemsPerViewport));

List<Status> preservedPosts = new ArrayList<>(
    currentList.subList(preserveStart, preserveEnd)
);
```

**Rationale**: 
- User should not lose context of what they're reading
- 2 viewport heights provides buffer for smooth scrolling
- Prevents disorientation during merge

### Step 2: Add New Posts

**Goal**: Insert new posts while maintaining score-based ordering.

**Implementation**:
```java
// Create set of existing post IDs for deduplication
Set<String> existingIds = currentList.stream()
    .map(Status::getId)
    .collect(Collectors.toSet());

// Filter new posts (remove duplicates)
List<Status> newPosts = feedResult.items.stream()
    .filter(post -> !existingIds.contains(post.getId()))
    .collect(Collectors.toList());

// Merge: new posts at top, then preserved posts
List<Status> mergedList = new ArrayList<>();
mergedList.addAll(newPosts);  // New posts first (score-ordered)
mergedList.addAll(preservedPosts);  // Then preserved context
```

**Rationale**:
- New posts are already score-ordered from FeedResult
- Deduplication prevents duplicate posts in feed
- New posts at top ensures user sees fresh content

### Step 3: Scroll Behavior

**Goal**: Maintain user's scroll position when appropriate.

**Implementation**:
```java
boolean isAtTop = (scrollY == 0);

if (isAtTop) {
    // User is at top: scroll to show new posts
    recyclerView.scrollToPosition(0);
} else {
    // User has scrolled: preserve position
    // Calculate offset adjustment for new posts
    int newPostsCount = newPosts.size();
    int adjustedPosition = firstVisible + newPostsCount;
    recyclerView.scrollToPosition(adjustedPosition);
    
    // Restore exact scroll offset
    View firstView = layoutManager.findViewByPosition(adjustedPosition);
    if (firstView != null) {
        int offset = firstView.getTop() - (scrollY % viewportHeight);
        recyclerView.scrollBy(0, offset);
    }
}
```

**Rationale**:
- At top: User expects to see new content
- Scrolled: User is reading, don't interrupt

### Step 4: Loading Indicator

**Goal**: Provide feedback without blocking UI.

**Implementation**:
```java
// Show subtle indicator
TextView indicator = findViewById(R.id.incremental_update_indicator);
indicator.setText("Enriching feed...");
indicator.setVisibility(View.VISIBLE);

// Animate in
indicator.animate()
    .alpha(1.0f)
    .setDuration(200)
    .start();

// Hide when merge completes
indicator.animate()
    .alpha(0.0f)
    .setDuration(200)
    .setListener(new AnimatorListenerAdapter() {
        @Override
        public void onAnimationEnd(Animator animation) {
            indicator.setVisibility(View.GONE);
        }
    })
    .start();
```

**Rationale**:
- Non-blocking: User can continue scrolling
- Subtle: Doesn't distract from content
- Informative: User knows feed is being enriched

### Step 5: Edge Cases

#### User Scrolls During Merge

**Problem**: User scrolls while merge is in progress.

**Solution**:
```java
private boolean mergeInProgress = false;
private AtomicBoolean mergeCancelled = new AtomicBoolean(false);

// Cancel merge if user scrolls
recyclerView.addOnScrollListener(new RecyclerView.OnScrollListener() {
    @Override
    public void onScrolled(@NonNull RecyclerView recyclerView, int dx, int dy) {
        if (mergeInProgress && dy != 0) {
            mergeCancelled.set(true);
            // Use standard replace instead
            adapter.replaceAll(feedResult.items);
        }
    }
});
```

#### Too Many Posts

**Problem**: Merge would result in >1000 posts (memory concern).

**Solution**:
```java
if (mergedList.size() > MAX_FEED_SIZE) {
    // Trim oldest posts (preserve recent context)
    int trimCount = mergedList.size() - MAX_FEED_SIZE;
    mergedList = mergedList.subList(trimCount, mergedList.size());
    Log.i(TAG, "Trimmed " + trimCount + " oldest posts to prevent memory issues");
}
```

#### Empty FeedResult

**Problem**: FeedResult.items is empty.

**Solution**:
```java
if (feedResult.items.isEmpty()) {
    // Don't clear existing feed, just ignore update
    Log.d(TAG, "Incremental update empty, ignoring");
    return;
}
```

## Performance Considerations

### Efficient Diff Calculation

Use DiffUtil for efficient list updates:

```java
DiffUtil.DiffResult diffResult = DiffUtil.calculateDiff(
    new StatusDiffCallback(currentList, mergedList)
);
diffResult.dispatchUpdatesTo(adapter);
```

### Batch UI Updates

Batch multiple updates to avoid jank:

```java
// Collect all updates
List<Update> updates = new ArrayList<>();
// ... calculate updates ...

// Apply in single batch
adapter.notifyBatchUpdates(updates);
```

### Stable IDs

Use stable IDs for smooth animations:

```java
@Override
public long getItemId(int position) {
    return status.getId().hashCode();  // Stable ID
}
```

## Testing Checklist

- [ ] Merge preserves visible posts when user is scrolled
- [ ] New posts appear at top when user is at top
- [ ] Scroll position maintained when user has scrolled
- [ ] Deduplication works correctly
- [ ] Loading indicator shows/hides appropriately
- [ ] Merge cancels if user scrolls during merge
- [ ] Large feeds (>1000 posts) are trimmed correctly
- [ ] Empty FeedResult doesn't clear existing feed
- [ ] Performance is acceptable (no jank during merge)

## Example Implementation

See `FeedChefBuilderFragment.java` (or equivalent UI component) for reference implementation.

## Related Documentation

- `FeedResult.java` - Javadoc for `isIncrementalUpdate` field
- `FeedEngineImpl.java` - Implementation of two-pass extended mode
- `PantryFetcher.java` - Extended fetch implementation
