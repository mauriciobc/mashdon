package org.joinmastodon.android.algorithm;

import org.joinmastodon.android.model.Status;
import org.junit.Test;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class CacheWindowResultTest {

    @Test
    public void constructor_storesAllFields() {
        List<Status> items = new ArrayList<>();
        CacheWindowResult r = new CacheWindowResult(items, true, "hit_cutoff", 2, "id-99", "2024-01-01T00:00:00Z", true);

        assertEquals(items, r.items);
        assertTrue(r.completedByCutoff);
        assertEquals("hit_cutoff", r.stoppedReason);
        assertEquals(2, r.pagesFetched);
        assertEquals("id-99", r.oldestPostId);
        assertEquals("2024-01-01T00:00:00Z", r.oldestPostTimestamp);
        assertTrue(r.fromCache);
    }

    @Test
    public void constructor_maxPagesStoppedReason() {
        CacheWindowResult r = new CacheWindowResult(Collections.emptyList(), false, "max_pages", 10, null, null, true);

        assertFalse(r.completedByCutoff);
        assertEquals("max_pages", r.stoppedReason);
        assertEquals(10, r.pagesFetched);
    }
}
