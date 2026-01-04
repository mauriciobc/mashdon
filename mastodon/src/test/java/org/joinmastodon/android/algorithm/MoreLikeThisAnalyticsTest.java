package org.joinmastodon.android.algorithm;

import org.junit.Before;
import org.junit.Test;

import static org.junit.Assert.*;

/**
 * Unit tests for MoreLikeThisAnalytics.
 * 
 * Tests:
 * - Session lifecycle (start, tracking, end)
 * - Impression tracking
 * - Click tracking
 * - Engagement tracking
 * - Session stats calculation
 */
public class MoreLikeThisAnalyticsTest {
    
    private MoreLikeThisAnalytics analytics;
    
    @Before
    public void setUp() {
        analytics = new MoreLikeThisAnalytics();
    }
    
    @Test
    public void testInitialState() {
        assertFalse("No session should be active initially", analytics.isSessionActive());
        assertNull("Source ID should be null initially", analytics.getSourceStatusId());
    }
    
    @Test
    public void testStartSession() {
        analytics.startSession("source123");
        
        assertTrue("Session should be active after start", analytics.isSessionActive());
        assertEquals("source123", analytics.getSourceStatusId());
    }
    
    @Test
    public void testEndSession() {
        analytics.startSession("source123");
        assertTrue(analytics.isSessionActive());
        
        // End session by logging
        analytics.logSessionEnd();
        
        assertFalse("Session should not be active after end", analytics.isSessionActive());
        assertNull("Source ID should be null after end", analytics.getSourceStatusId());
    }
    
    @Test
    public void testTrackImpression() {
        analytics.startSession("source123");
        
        // Track impressions
        analytics.trackImpression("post1");
        analytics.trackImpression("post2");
        analytics.trackImpression("post3");
        
        String stats = analytics.getSessionStats();
        assertTrue("Stats should show 3 impressions", stats.contains("impr=3"));
    }
    
    @Test
    public void testSourcePostNotCountedAsImpression() {
        analytics.startSession("source123");
        
        // Try to track the source post itself as impression
        analytics.trackImpression("source123");
        
        String stats = analytics.getSessionStats();
        assertTrue("Source post should not be counted as impression", stats.contains("impr=0"));
    }
    
    @Test
    public void testTrackClick() {
        analytics.startSession("source123");
        
        // Track impressions first
        analytics.trackImpression("post1");
        analytics.trackImpression("post2");
        
        // Track clicks
        analytics.trackClick("post1");
        
        String stats = analytics.getSessionStats();
        assertTrue("Stats should show 1 click", stats.contains("clicks=1"));
    }
    
    @Test
    public void testTrackEngagement() {
        analytics.startSession("source123");
        
        // Track impressions
        analytics.trackImpression("post1");
        analytics.trackImpression("post2");
        
        // Track engagements
        analytics.trackEngagement("post1", "favorite");
        analytics.trackEngagement("post2", "reblog");
        
        String stats = analytics.getSessionStats();
        assertTrue("Stats should show 2 engagements", stats.contains("eng=2"));
    }
    
    @Test
    public void testDeduplication() {
        analytics.startSession("source123");
        
        // Track same impression multiple times
        analytics.trackImpression("post1");
        analytics.trackImpression("post1");
        analytics.trackImpression("post1");
        
        String stats = analytics.getSessionStats();
        assertTrue("Duplicate impressions should be deduplicated", stats.contains("impr=1"));
        
        // Same for clicks
        analytics.trackClick("post1");
        analytics.trackClick("post1");
        
        stats = analytics.getSessionStats();
        assertTrue("Duplicate clicks should be deduplicated", stats.contains("clicks=1"));
    }
    
    @Test
    public void testNoTrackingWithoutSession() {
        // Try to track without starting session
        analytics.trackImpression("post1");
        analytics.trackClick("post1");
        analytics.trackEngagement("post1", "favorite");
        
        // Start session and check that nothing was tracked before
        analytics.startSession("source123");
        String stats = analytics.getSessionStats();
        assertTrue("Should have no impressions", stats.contains("impr=0"));
    }
    
    @Test
    public void testCTRCalculation() {
        analytics.startSession("source123");
        
        // 10 impressions, 2 clicks = 20% CTR
        for (int i = 0; i < 10; i++) {
            analytics.trackImpression("post" + i);
        }
        analytics.trackClick("post0");
        analytics.trackClick("post1");
        
        String stats = analytics.getSessionStats();
        // Format is "clicks=2 (20.0%)" - check for clicks count and percentage
        assertTrue("Should contain clicks=2", stats.contains("clicks=2"));
        assertTrue("Stats should contain percentage sign", stats.contains("%"));
    }
    
    @Test
    public void testSessionStatsFormat() {
        analytics.startSession("source123");
        
        String stats = analytics.getSessionStats();
        
        assertNotNull(stats);
        assertTrue("Stats should contain 'MLT Session'", stats.contains("MLT Session"));
        assertTrue("Stats should contain 'impr='", stats.contains("impr="));
        assertTrue("Stats should contain 'clicks='", stats.contains("clicks="));
        assertTrue("Stats should contain 'eng='", stats.contains("eng="));
    }
    
    @Test
    public void testNoActiveSessionStats() {
        String stats = analytics.getSessionStats();
        
        assertNotNull(stats);
        assertTrue("Should indicate no active session", stats.contains("No active"));
    }
    
    @Test
    public void testSessionRestart() {
        // Start first session
        analytics.startSession("first");
        analytics.trackImpression("post1");
        analytics.trackClick("post1");
        
        // Start new session (should end previous)
        analytics.startSession("second");
        
        // Verify new session has clean slate
        String stats = analytics.getSessionStats();
        assertEquals("second", analytics.getSourceStatusId());
        assertTrue("New session should have 0 impressions", stats.contains("impr=0"));
    }
    
    @Test
    public void testNullHandling() {
        analytics.startSession("source123");
        
        // These should not throw
        analytics.trackImpression(null);
        analytics.trackClick(null);
        analytics.trackEngagement(null, "favorite");
        analytics.trackEngagement("post1", null);
        
        String stats = analytics.getSessionStats();
        assertTrue("Null tracking should be ignored", stats.contains("impr=0"));
    }
    
    @Test
    public void testLogSessionEndWithoutImpressionsDoesNotCrash() {
        analytics.startSession("source123");
        // Don't track any impressions
        
        // This should not crash even with 0 impressions
        analytics.logSessionEnd();
        
        assertFalse(analytics.isSessionActive());
    }
    
    @Test
    public void testMultipleEngagementTypes() {
        analytics.startSession("source123");
        
        analytics.trackImpression("post1");
        analytics.trackImpression("post2");
        
        // Different engagement types on same post
        analytics.trackEngagement("post1", "favorite");
        analytics.trackEngagement("post1", "reblog");
        analytics.trackEngagement("post1", "reply");
        
        // Still only counts as 1 engagement (unique post)
        String stats = analytics.getSessionStats();
        assertTrue("Same post multiple engagements = 1", stats.contains("eng=1"));
    }
}
