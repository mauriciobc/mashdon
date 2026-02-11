# Fix Plan: Race Condition in FeedEngine Task Tracking

**Document Version:** 1.0
**Date:** January 9, 2026
**Component:** FeedEngineImpl.java
**Priority:** HIGH
**Estimated Effort:** 2-3 hours

---

## 1. Problem Statement

### 1.1 Issue Summary

Race condition in `currentTask` management allows multiple concurrent `processFeed()` calls to interfere with each other, potentially leading to:
- Duplicate tasks running simultaneously
- Tasks not being properly cancelled
- Callbacks from cancelled tasks still executing
- Resource leaks (executor threads not being released)

### 1.2 Location

**File:** `FeedEngineImpl.java`
**Lines Affected:**
- Line 331: `Future<?> previousTask = currentTask.getAndSet(null);`
- Line 334: `previousTask.cancel(true);`
- Line 435: `currentTask.set(taskFuture);`
- Line 472: `Future<?> task = currentTask.getAndSet(null);`
- Line 474: `task.cancel(true);`

### 1.3 Current Behavior

```java
// Line 331-335 (processFeed method)
Future<?> previousTask = currentTask.getAndSet(null);
if (previousTask != null) {
    logDebug("Cancelling previous processFeed task");
    previousTask.cancel(true);
}

// ... task submission ...

// Line 435 (after executor.submit())
// Set currentTask immediately to prevent race condition
currentTask.set(taskFuture);

// Line 472-475 (cancel method)
Future<?> task = currentTask.getAndSet(null);
if (task != null) {
    task.cancel(true);
}
```

### 1.4 Race Condition Window

The operations `getAndSet(null)` and `set(taskFuture)` are **not atomic** together.

**Timeline of Race Condition:**

```
Thread A                            Thread B
─────────────────────────────────────────────────────────────────────
Line 331: currentTask.getAndSet(null)
  (currentTask becomes null, previousTask = Task1)

                                    Line 331: currentTask.getAndSet(null)
                                      (gets null, previousTask = null)
                                    Line 334: if (previousTask != null) // FALSE
                                    No task cancelled!

Line 435: currentTask.set(Task1_Future)
  (currentTask = Task1_Future)

                                    Line 435: currentTask.set(Task2_Future)
                                      (currentTask = Task2_Future)

Result: Both Task1 and Task2 are running!
```

**Impact Scenarios:**

1. **User swipes refresh quickly** (common):
   - First refresh starts processing
   - User swipes again before first completes
   - Both tasks run, potentially showing inconsistent results

2. **Fragment lifecycle changes**:
   - Fragment starts feed processing
   - Fragment is destroyed (e.g., screen rotation)
   - Fragment recreated, starts new task
   - Old task continues and may crash when accessing destroyed views

3. **Automatic refresh triggers**:
   - Auto-refresh timer fires
   - User manually refreshes simultaneously
   - Both tasks compete for resources

---

## 2. Root Cause Analysis

### 2.1 Why AtomicReference Alone is Not Sufficient

`AtomicReference.getAndSet()` is atomic **only for read+write operation**. However, pattern used is:

```java
// NOT ATOMIC
currentTask.getAndSet(null);  // Operation 1: Clear and read old
// ... (potentially multiple threads here) ...
currentTask.set(taskFuture);    // Operation 2: Set new
```

Between operations 1 and 2, another thread can:
1. Call `getAndSet(null)` and get null (thinking there's no task)
2. Submit its own task
3. Set its task in `currentTask`

### 2.2 Why Current Code Has This Issue

The comment on line 434 says: "Set currentTask immediately to prevent race condition"

This is incorrect because:
- Setting `currentTask` after task submission doesn't prevent concurrent submissions
- The window between clearing and setting is vulnerable
- Two threads can both think they're the only one running

### 2.3 Existing Test Coverage

`FeedEngineConcurrencyTest.java:20-83` tests sequential calls:

```java
// Start first task
engine.processFeed(recipe, callback1);

// Immediately start second task
engine.processFeed(recipe, callback2);
```

**Test expects:**
- ✅ First task is cancelled
- ✅ Second task completes

**Reality with race condition:**
- If timing is right, both tasks run
- Test passes because it waits 2 seconds, giving first task time to complete normally
- Test doesn't verify first task was actually cancelled

---

## 3. Fix Design

### 3.1 Solution: Use compareAndSet Pattern

Replace two-step pattern with atomic compare-and-set:

```java
// ATOMIC: Try to claim ownership
Future<?> previousTask = null;
while (true) {
    Future<?> current = currentTask.get();
    if (current == null) {
        // No task running, try to set ours
        if (currentTask.compareAndSet(null, taskFuture)) {
            break;  // Success!
        }
        // CAS failed, loop and retry
    } else {
        // Task running, try to cancel it and claim slot
        if (currentTask.compareAndSet(current, taskFuture)) {
            previousTask = current;
            break;  // Success!
        }
        // CAS failed, loop and retry
    }
}

// Cancel previous task (if any) AFTER claiming slot
if (previousTask != null) {
    logDebug("Cancelling previous processFeed task");
    previousTask.cancel(true);
}
```

**Key Principles:**
1. **Claim slot first:** Use CAS to atomically transition state
2. **Cancel second:** Cancel old task AFTER claiming new slot
3. **Retry on failure:** CAS can fail, retry until success

### 3.2 Why This Works

**Correct Timeline:**

```
Thread A                            Thread B
─────────────────────────────────────────────────────────────────────
currentTask.compareAndSet(null, Task1)
  (Success! currentTask = Task1_Future)

                                    currentTask.compareAndSet(null, Task2)
                                      (Fails! currentTask != null)
                                    Retry...
                                    currentTask.compareAndSet(Task1, Task2)
                                      (Success! currentTask = Task2_Future,
                                        returns Task1_Future)
                                    Cancel Task1_Future

Thread A's task is now cancelled!
```

### 3.3 Alternative Considered: Synchronized Block

```java
synchronized (currentTask) {
    Future<?> previousTask = currentTask.get();
    if (previousTask != null) {
        previousTask.cancel(true);
    }
    currentTask.set(taskFuture);
}
```

**Rejected because:**
- Requires `synchronized` block wrapping entire method
- Blocks multiple readers unnecessarily (no contention on reads)
- Less flexible than CAS pattern
- CAS is already used successfully elsewhere in codebase (line 199: `preloadInitiated.compareAndSet`)

### 3.4 Chosen Approach

**CompareAndSet Loop** is the best choice because:
- ✅ Lock-free (no blocking on contention)
- ✅ Composable with existing AtomicReference
- ✅ Matches pattern already used in codebase
- ✅ Handles high contention gracefully
- ✅ No risk of deadlocks

---

## 4. Implementation Plan

### 4.1 Phase 1: Fix processFeed Method (Lines 310-436)

#### Step 1.1: Add CAS-based task claiming

**Location:** Replace line 435 in processFeed method

**Before:**
```java
// Set currentTask immediately to prevent race condition
currentTask.set(taskFuture);
```

**After:**
```java
// Atomically set our task using compare-and-set to prevent race condition
// If CAS fails, another task claimed the slot first, so cancel ours
if (!currentTask.compareAndSet(null, taskFuture)) {
    // Race condition detected: another task claimed slot first
    logWarning("Race condition detected in processFeed - another task claimed slot first, cancelling our task");
    taskFuture.cancel(true);
    return;  // Don't run this task
}
```

**Why this works:**
- We already cancelled any previous task on line 331-335
- We submit our task to executor (line 344)
- We use CAS to atomically claim the slot
- If CAS fails, we know another task won the race
- We cancel our task to avoid duplicate processing
- The winner task is guaranteed to be only one in currentTask

**Note:** Line 331's `getAndSet(null)` is fine - it cancels previous task and clears the slot. The race condition only occurs between multiple concurrent calls, which the CAS on line 435 handles.

### 4.2 Phase 2: cancel Method (Lines 470-477)

**No changes needed** - the current implementation is correct:

```java
// Line 472-475
Future<?> task = currentTask.getAndSet(null);
if (task != null) {
    task.cancel(true);
}
```

**Justification:**
- `cancel()` is called to intentionally clear the task
- No concurrent calls expected (usually from UI thread)
- Even if called concurrently, both will try to cancel the same task
- Setting to null twice is harmless

### 4.3 Phase 3: Add Logging for Race Detection

The CAS operation includes logging when race condition is detected:

```java
if (!currentTask.compareAndSet(null, taskFuture)) {
    logWarning("Race condition detected in processFeed - another task claimed slot first, cancelling our task");
    taskFuture.cancel(true);
    return;
}
```

This provides observability to track how often race conditions occur in production.

### 4.4 Final Code Changes Summary

**File:** `FeedEngineImpl.java`

**Change 1: Line 435** - Replace simple `set()` with CAS pattern
- Keep line 331-335 as is (previous task cancellation)
- Add CAS-based slot claiming
- Add early return and task cancellation on CAS failure

**Total Lines Changed:** ~5 lines
**Estimated Time:** 30 minutes

---

## 5. Test Plan

### 5.1 Unit Tests

#### Test 5.1.1: Concurrent processFeed Calls

**File:** `FeedEngineConcurrencyTest.java`

```java
@Test
public void testConcurrentProcessFeedClaimsSingleSlot() throws InterruptedException {
    TestableFeedEngine engine = new TestableFeedEngine("test_account");
    FeedRecipe recipe = createSimpleRecipe();

    final CountDownLatch startLatch = new CountDownLatch(1);
    final CountDownLatch completeLatch = new CountDownLatch(1);
    final AtomicInteger taskCount = new AtomicInteger(0);

    // Create a latch to make tasks start simultaneously
    Runnable concurrentTask = () -> {
        try {
            startLatch.await();  // Wait for signal
            engine.processFeed(recipe, new FeedEngine.FeedEngineCallback() {
                @Override
                public void onStageComplete(Stage stage, List<Status> intermediate) {}

                @Override
                public void onComplete(List<Status> finalFeed) {
                    taskCount.incrementAndGet();
                    completeLatch.countDown();
                }

                @Override
                public void onCompleteWithResult(FeedResult result) {
                    onComplete(result.items);
                }

                @Override
                public void onError(Exception e) {}
            });
        } catch (Exception e) {
            fail("Unexpected exception: " + e.getMessage());
        }
    };

    // Submit 5 tasks concurrently
    ExecutorService executor = Executors.newFixedThreadPool(5);
    for (int i = 0; i < 5; i++) {
        executor.submit(concurrentTask);
    }

    // Release all tasks at once
    startLatch.countDown();

    // Wait for completion
    assertTrue("Tasks should complete within 5 seconds", completeLatch.await(5, TimeUnit.SECONDS));
    assertEquals("Exactly ONE task should complete", 1, taskCount.get());

    executor.shutdown();
    engine.shutdown();
}
```

**Expected Result:**
- ✅ Only 1 task completes (the winner of the CAS race)
- ✅ Other 4 tasks are cancelled
- ✅ Race condition log appears (optional but good to verify)

#### Test 5.1.2: Rapid Sequential processFeed Calls

```java
@Test
public void testRapidSequentialProcessFeedCancelsPrevious() {
    TestableFeedEngine engine = new TestableFeedEngine("test_account");
    FeedRecipe recipe = createSimpleRecipe();

    final AtomicInteger completionCount = new AtomicInteger(0);

    // Submit 10 tasks rapidly in a loop
    for (int i = 0; i < 10; i++) {
        engine.processFeed(recipe, new FeedEngine.FeedEngineCallback() {
            @Override
            public void onStageComplete(Stage stage, List<Status> intermediate) {}

            @Override
            public void onComplete(List<Status> finalFeed) {
                completionCount.incrementAndGet();
            }

            @Override
            public void onCompleteWithResult(FeedResult result) {
                onComplete(result.items);
            }

            @Override
            public void onError(Exception e) {}
        });
    }

    // Wait for last task to complete
    Thread.sleep(2000);

    assertEquals("Exactly ONE task should complete", 1, completionCount.get());

    engine.shutdown();
}
```

**Expected Result:**
- ✅ Only last task completes
- ✅ First 9 tasks are cancelled

### 5.2 Integration Tests

#### Test 5.2.1: Fragment Lifecycle with Race

**File:** Create new test file or add to FeedChefIsolationTest.java

```java
@Test
public void testFragmentRecreationDoesNotRunMultipleTasks() {
    // Simulate: Fragment destroyed while task running
    // Fragment recreated, new task started
    // Old task should be cancelled
}
```

### 5.3 Manual Testing

**Scenario 1: Rapid Swipe Refresh**
1. Open Feed Chef timeline
2. Swipe down to refresh 3 times rapidly
3. Observe only 1 refresh completes
4. Check logs for "Race condition detected"

**Scenario 2: Fragment Rotation**
1. Open Feed Chef timeline
2. Rotate device while feed is loading
3. Verify no duplicate tasks run
4. Verify no crashes

**Scenario 3: Auto-refresh + Manual Refresh**
1. Wait for auto-refresh timer (4 min)
2. Manually swipe refresh at same time
3. Verify only one task completes

---

## 6. Rollback Strategy

### 6.1 Pre-Deployment Checklist

- [ ] All unit tests pass
- [ ] All integration tests pass
- [ ] Manual testing scenarios pass
- [ ] No regression in existing tests
- [ ] Code review approved
- [ ] Performance impact measured (should be < 1% overhead)

### 6.2 Rollback Criteria

Rollback to previous version if:
- Any test fails in production monitoring
- Error rate increases > 10% for feed operations
- Users report duplicate feeds or crashes
- Performance degradation > 20%

### 6.3 Rollback Steps

1. Revert commit with fix
2. Deploy to 10% of users
3. Monitor error rate and performance
4. If stable, roll out to 100%

### 6.4 Monitoring Additions

Add metrics to track:
- Number of CAS failures (race conditions detected)
- Number of tasks cancelled
- Time between processFeed calls
- Concurrent processFeed attempts

```java
// In processFeed method (after CAS failure)
if (!currentTask.compareAndSet(null, taskFuture)) {
    logWarning("Race condition detected in processFeed");
    FeedMetrics.incrementRaceConditionCount();
    taskFuture.cancel(true);
    return;
}
```

---

## 7. Implementation Checklist

### Phase 1: Code Changes
- [ ] Replace line 435 with CAS pattern
- [ ] Add race condition logging
- [ ] Update comments to reflect fix

### Phase 2: Testing
- [ ] Write concurrent processFeed test
- [ ] Write rapid sequential test
- [ ] Run all existing concurrency tests
- [ ] Run full test suite

### Phase 3: Code Review
- [ ] Self-review changes
- [ ] Request peer review
- [ ] Address review feedback
- [ ] Final approval

### Phase 4: Deployment
- [ ] Merge to main branch
- [ ] Deploy to staging
- [ ] Run integration tests
- [ ] Deploy to production (10% canary)
- [ ] Monitor for 24 hours
- [ ] Full rollout

### Phase 5: Verification
- [ ] Check logs for race condition warnings
- [ ] Verify metrics show expected behavior
- [ ] Confirm user reports no issues
- [ ] Document lessons learned

---

## 8. Risk Assessment

### 8.1 Technical Risks

| Risk | Probability | Impact | Mitigation |
|-------|-------------|---------|------------|
| CAS loop never succeeds (livelock) | LOW | HIGH | Add retry limit with fallback |
| Race condition still possible in edge case | LOW | MEDIUM | Thorough testing |
| Performance degradation from CAS retries | LOW | LOW | Minimal overhead (CAS is cheap) |
| Cancelled task still calls callback | MEDIUM | HIGH | Check taskCancelled flag in callback |

### 8.2 Operational Risks

| Risk | Probability | Impact | Mitigation |
|-------|-------------|---------|------------|
| Regression in existing functionality | LOW | HIGH | Comprehensive test suite |
| User experience degradation | LOW | MEDIUM | Canary deployment |
| Increased error logs | MEDIUM | LOW | Log rate limiting |

### 8.3 Overall Risk Level: MEDIUM

**Justification:**
- Fix is localized to small section of code
- Existing test coverage is good
- Fix uses well-understood CAS pattern
- Rollback plan is clear

---

## 9. Success Criteria

### 9.1 Functional Criteria

- ✅ No two tasks run simultaneously
- ✅ Calling `processFeed()` multiple times cancels previous task
- ✅ Callbacks from cancelled tasks don't execute
- ✅ No crashes related to task cancellation

### 9.2 Performance Criteria

- ✅ No measurable performance degradation (< 1% overhead)
- ✅ Task cancellation completes within 10ms
- ✅ No livelock scenarios

### 9.3 Observability Criteria

- ✅ Race conditions are logged when detected
- ✅ Metrics track CAS failures
- ✅ Debug logs help troubleshoot issues

---

## 10. Timeline

| Phase | Duration | Start Date | End Date | Owner |
|-------|-----------|------------|-----------|-------|
| Phase 1: Code Changes | 0.5 hours | TBD | TBD |
| Phase 2: Testing | 1.5 hours | TBD | TBD |
| Phase 3: Code Review | 1 day | TBD | TBD |
| Phase 4: Deployment | 2 days | TBD | TBD |
| Phase 5: Verification | 1 day | TBD | TBD |
| **Total** | **2-3 days** | **TBD** | **TBD** |

---

## 11. References

- **Code:** `FeedEngineImpl.java:310-436`
- **Tests:** `FeedEngineConcurrencyTest.java:20-83`
- **Review:** `FEED_CHEF_CRITICAL_REVIEW.md:116-137`
- **Plan:** `FEED_CHEF_IMPROVEMENT_PLAN.md:22-103`

---

## 12. Appendix: Alternative Approaches Considered

### A.1 Using ReentrantLock

```java
private final ReentrantLock taskLock = new ReentrantLock();

public void processFeed(...) {
    taskLock.lock();
    try {
        Future<?> previousTask = currentTask.get();
        if (previousTask != null) {
            previousTask.cancel(true);
        }
        Future<?> taskFuture = executor.submit(...);
        currentTask.set(taskFuture);
    } finally {
        taskLock.unlock();
    }
}
```

**Pros:**
- Simple to implement
- Guarantees mutual exclusion

**Cons:**
- Blocks threads unnecessarily
- Can cause deadlocks if not careful
- Less performant than CAS

**Decision:** Rejected - CAS pattern is lock-free and more performant.

### A.2 Using Volatile boolean Flag

```java
private volatile boolean isProcessing = false;

public void processFeed(...) {
    if (isProcessing) {
        return;  // Don't start if already processing
    }
    isProcessing = true;
    // ... submit task ...
    Future<?> taskFuture = executor.submit(() -> {
        try {
            // ... process ...
        } finally {
            isProcessing = false;
        }
    });
}
```

**Pros:**
- Very simple

**Cons:**
- Doesn't cancel previous task
- Race condition in check-then-set pattern
- Can't distinguish between multiple callers

**Decision:** Rejected - doesn't solve cancellation requirement.

### A.3 Task Queue with Single Thread Executor

```java
private final ExecutorService singleTaskExecutor = Executors.newSingleThreadExecutor();

public void processFeed(...) {
    // Submit to queue - only one runs at a time by design
    singleTaskExecutor.submit(() -> {
        // ... process feed ...
    });
}
```

**Pros:**
- Simple solution
- No race conditions

**Cons:**
- Previous tasks aren't cancelled, they just queue
- Changes task scheduling semantics
- Doesn't match expected behavior

**Decision:** Rejected - changes semantics significantly.

---

**Document End**
