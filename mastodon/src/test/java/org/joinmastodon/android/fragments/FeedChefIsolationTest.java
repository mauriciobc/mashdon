package org.joinmastodon.android.fragments;

import org.joinmastodon.android.ui.displayitems.MoreLikeThisHandler;
import org.junit.Test;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * Guardrail test to ensure Feed Chef features do not leak into legacy
 * timelines.
 */
public class FeedChefIsolationTest {

    @Test
    public void testHomeTimelineDoesNotImplementMoreLikeThis() {
        assertFalse("HomeTimelineFragment should NOT implement MoreLikeThisHandler",
                MoreLikeThisHandler.class.isAssignableFrom(HomeTimelineFragment.class));
    }

    @Test
    public void testAlgorithmicTimelineDoesNotImplementMoreLikeThis() {
        assertFalse("AlgorithmicTimelineFragment should NOT implement MoreLikeThisHandler",
                MoreLikeThisHandler.class.isAssignableFrom(AlgorithmicTimelineFragment.class));
    }

    @Test
    public void testFeedChefTimelineImplementsMoreLikeThis() {
        assertTrue("FeedChefTimelineFragment MUST implement MoreLikeThisHandler",
                MoreLikeThisHandler.class.isAssignableFrom(FeedChefTimelineFragment.class));
    }
}
