package org.joinmastodon.android.algorithm;

import android.util.Log;

import org.joinmastodon.android.BuildConfig;

import java.util.HashSet;
import java.util.Set;

/**
 * Analytics tracker for "More Like This" feature sessions.
 * 
 * <p>Tracks user interactions with posts returned by the MLT feature to measure:
 * - Impressions: How many posts were shown
 * - Clicks: How many posts were opened/tapped
 * - Engagements: How many posts received likes, boosts, replies
 * 
 * <p>Session lifecycle:
 * 1. startSession(sourceStatusId) - Called when user taps "More Like This"
 * 2. trackImpression/trackClick/trackEngagement - Called as user interacts
 * 3. logSessionEnd() - Called when user clears MLT focus or navigates away
 * 
 * <p>All data is logged locally via Logcat for debug builds.
 * Future: Could be extended to send anonymized metrics to analytics service.
 */
public class MoreLikeThisAnalytics {
    private static final String TAG = "MLT_Analytics";
    
    /** Current session's source status ID (the post that triggered "More Like This") */
    private String sourceStatusId;
    
    /** Set of status IDs that were shown to the user in this session */
    private final Set<String> impressedStatusIds = new HashSet<>();
    
    /** Set of status IDs that the user clicked/opened */
    private final Set<String> clickedStatusIds = new HashSet<>();
    
    /** Set of status IDs that the user engaged with (like, boost, reply) */
    private final Set<String> engagedStatusIds = new HashSet<>();
    
    /** Session start timestamp (for duration calculation) */
    private long sessionStartTime = 0;
    
    /**
     * Start a new "More Like This" analytics session.
     * Automatically logs and ends any previous session.
     * 
     * @param sourceStatusId The ID of the post that triggered the MLT search
     */
    public void startSession(String sourceStatusId) {
        // End previous session if any
        logSessionEnd();
        
        // Start new session
        this.sourceStatusId = sourceStatusId;
        this.sessionStartTime = System.currentTimeMillis();
        impressedStatusIds.clear();
        clickedStatusIds.clear();
        engagedStatusIds.clear();
        
        if (BuildConfig.DEBUG) {
            Log.i(TAG, "Session started: source=" + truncateId(sourceStatusId));
        }
    }
    
    /**
     * Track that a post was shown to the user (entered viewport).
     * 
     * @param statusId The ID of the status that was displayed
     */
    public void trackImpression(String statusId) {
        if (sourceStatusId != null && statusId != null) {
            // Don't count the source post itself as an impression
            if (!statusId.equals(sourceStatusId)) {
                impressedStatusIds.add(statusId);
            }
        }
    }
    
    /**
     * Track that a post was clicked/opened by the user.
     * 
     * @param statusId The ID of the status that was clicked
     */
    public void trackClick(String statusId) {
        if (sourceStatusId != null && statusId != null) {
            clickedStatusIds.add(statusId);
        }
    }
    
    /**
     * Track that a post received user engagement (like, boost, reply).
     * 
     * @param statusId The ID of the status that received engagement
     * @param type The type of engagement ("favorite", "reblog", "reply")
     */
    public void trackEngagement(String statusId, String type) {
        if (sourceStatusId != null && statusId != null) {
            engagedStatusIds.add(statusId);
            
            if (BuildConfig.DEBUG) {
                Log.d(TAG, "Engagement: " + type + " on " + truncateId(statusId));
            }
        }
    }
    
    /**
     * Check if a "More Like This" session is currently active.
     */
    public boolean isSessionActive() {
        return sourceStatusId != null;
    }
    
    /**
     * Get the current session's source status ID.
     */
    public String getSourceStatusId() {
        return sourceStatusId;
    }
    
    /**
     * End the current session and log summary metrics.
     * Safe to call even if no session is active.
     */
    public void logSessionEnd() {
        if (sourceStatusId == null || impressedStatusIds.isEmpty()) {
            // No active session or no impressions - nothing to log
            sourceStatusId = null;
            return;
        }
        
        // Calculate metrics
        int impressions = impressedStatusIds.size();
        int clicks = clickedStatusIds.size();
        int engagements = engagedStatusIds.size();
        
        double ctr = impressions > 0 ? (double) clicks / impressions : 0;
        double engagementRate = impressions > 0 ? (double) engagements / impressions : 0;
        
        long sessionDurationMs = System.currentTimeMillis() - sessionStartTime;
        double sessionDurationSec = sessionDurationMs / 1000.0;
        
        // Log summary (always log for analytics, even in release with obfuscated tag)
        Log.i(TAG, String.format(
            "Session ended: source=%s, duration=%.1fs, impressions=%d, clicks=%d (CTR=%.1f%%), engagements=%d (%.1f%%)",
            truncateId(sourceStatusId),
            sessionDurationSec,
            impressions,
            clicks, ctr * 100,
            engagements, engagementRate * 100
        ));
        
        // Log additional details in debug builds
        if (BuildConfig.DEBUG && !clickedStatusIds.isEmpty()) {
            Log.d(TAG, "Clicked posts: " + clickedStatusIds);
        }
        if (BuildConfig.DEBUG && !engagedStatusIds.isEmpty()) {
            Log.d(TAG, "Engaged posts: " + engagedStatusIds);
        }
        
        // Clear session state
        sourceStatusId = null;
        sessionStartTime = 0;
        impressedStatusIds.clear();
        clickedStatusIds.clear();
        engagedStatusIds.clear();
    }
    
    /**
     * Get current session metrics as a formatted string (for debug UI).
     */
    public String getSessionStats() {
        if (sourceStatusId == null) {
            return "No active MLT session";
        }
        
        int impressions = impressedStatusIds.size();
        int clicks = clickedStatusIds.size();
        int engagements = engagedStatusIds.size();
        double ctr = impressions > 0 ? (double) clicks / impressions * 100 : 0;
        
        return String.format(
            "MLT Session: impr=%d, clicks=%d (%.1f%%), eng=%d",
            impressions, clicks, ctr, engagements
        );
    }
    
    /**
     * Truncates a status ID to the last 8 characters for readable logs.
     */
    private static String truncateId(String id) {
        if (id == null) return "null";
        return id.length() > 8 ? "..." + id.substring(id.length() - 8) : id;
    }
}
