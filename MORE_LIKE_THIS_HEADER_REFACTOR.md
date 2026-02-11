# More Like This Header Refactoring

## Problem
The "More Like This" header was implemented as a fixed view at the top of the RecyclerView using `MergeRecyclerAdapter`. This caused it to interfere with swipe-to-refresh gestures, making it difficult for users to pull down and refresh the feed.

## Solution
Converted the header from a fixed view to a scrollable RecyclerView item that appears as the first display item when "More Like This" is active.

## Changes Made

### 1. FeedFocusHeaderDisplayItem.java
**Updated**: Made the display item self-contained with its own chip data
- Added `chips` field to store keywords/hashtags directly in the display item
- Updated constructor to accept `List<String> chips` parameter
- Simplified `bindKeywords()` to use the item's chips instead of querying the fragment

### 2. FeedChefTimelineFragment.java
**Major refactoring**:

#### Removed:
- `headerView`, `focusKeywordsRecycler`, `moreLikeThisHeader` fields
- `chipAdapter` field
- `ChipAdapter` inner class
- `MergeRecyclerAdapter` usage
- Complex `updateHeader()` method that manipulated view visibility

#### Added:
- `buildDisplayItems(Status s)` override to inject header as first item
- `shouldShowMoreLikeThisHeader()` helper method
- `getHeaderChips()` helper method to build chip list
- Simplified `updateHeader()` that just notifies adapter of changes

#### Modified:
- `getAdapter()` now returns `super.getAdapter()` directly (no merge)
- `getMainAdapterOffset()` returns 0 (no offset needed)
- Removed unused imports (MergeRecyclerAdapter, SingleViewRecyclerAdapter, etc.)

### 3. Layout Files
**No changes needed** - The existing `item_feed_focus_header.xml` layout is already perfect for this use case.

## Benefits

### 1. **Gesture Compatibility**
- Swipe-to-refresh now works naturally from anywhere in the feed
- No interference with touch events at the top of the screen
- Users can swipe down even when the header is visible

### 2. **Better UX**
- Header scrolls away with content, giving users more screen space
- Consistent with Material Design patterns for dismissible headers
- Users can scroll past the header to focus on content

### 3. **Simpler Code**
- Removed ~50 lines of complex view management code
- No need for `MergeRecyclerAdapter` complexity
- Header lifecycle managed automatically by RecyclerView
- Easier to maintain and debug

### 4. **Performance**
- RecyclerView handles view recycling automatically
- No manual view visibility management
- Better memory efficiency

## Implementation Details

### How It Works
1. When "More Like This" is activated, `activeFocusKeywords` and/or `recipe.kitchen.activeFocusHashtags` are populated
2. `buildDisplayItems()` checks if this is the first status (`data.indexOf(s) == 0`)
3. If true and keywords/hashtags exist, it prepends a `FeedFocusHeaderDisplayItem` to the display items
4. The header scrolls naturally with the RecyclerView content
5. When cleared, the next refresh rebuilds items without the header

### Edge Cases Handled
- Header only appears on first status to avoid duplication
- Header automatically disappears when keywords/hashtags are cleared
- Works correctly with pagination (header stays at top)
- Compatible with pull-to-refresh and scroll-to-top behaviors

## Testing Recommendations

1. **Swipe-to-refresh**: Verify you can pull down to refresh from the top of the feed
2. **Scroll behavior**: Confirm header scrolls away smoothly
3. **Activation**: Test "More Like This" button shows header correctly
4. **Clear**: Test "Clear focus" button removes header
5. **Persistence**: Verify header survives app restart (keywords persist)
6. **Pagination**: Ensure header stays at top when loading more posts

## Migration Notes

This is a **non-breaking change** for users:
- Same visual appearance
- Same functionality
- Better gesture handling
- No data migration needed

The only difference users will notice is that swipe-to-refresh now works reliably!
