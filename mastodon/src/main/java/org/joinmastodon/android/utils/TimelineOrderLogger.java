package org.joinmastodon.android.utils;

import android.util.Log;

import org.joinmastodon.android.MastodonApp;
import org.joinmastodon.android.model.Status;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Utility class for logging timeline post ordering and display events.
 * Logs are written in JSONL format (one JSON object per line) to facilitate analysis.
 * 
 * Thread-safe: Uses a dedicated executor for I/O operations to avoid blocking.
 */
public final class TimelineOrderLogger {
    
    private static final String TAG = "TimelineOrderLogger";
    private static final String LOG_FILE_NAME = "algorithmic_timeline_order.log";
    
    /**
     * Event types for timeline logging.
     */
    public static final String EVENT_ORDERED = "ordered";
    public static final String EVENT_DISPLAYED = "displayed";
    
    /**
     * Timeline types.
     */
    public static final String TIMELINE_ALGORITHMIC = "algorithmic";
    public static final String TIMELINE_FEED_CHEF = "feed_chef";
    
    /**
     * Dedicated executor for async I/O operations.
     * Single-threaded to ensure log entries are written in order.
     */
    private static final ExecutorService ioExecutor = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "TimelineOrderLogger-IO");
        t.setDaemon(true);
        return t;
    });
    
    private TimelineOrderLogger() {
        // Prevent instantiation
    }
    
    /**
     * Generates a unique session ID for grouping related ordered/displayed events.
     * 
     * @return A UUID string to identify a single ordering+display cycle
     */
    public static String generateSessionId() {
        return UUID.randomUUID().toString();
    }
    
    /**
     * Logs the timeline order/display event asynchronously.
     * 
     * @param accountId   The account ID viewing the timeline
     * @param timelineType Type of timeline (use TIMELINE_ALGORITHMIC or TIMELINE_FEED_CHEF)
     * @param recipeId    Recipe ID for FeedChef timelines (null for algorithmic)
     * @param posts       List of Status objects in their current order
     * @param scores      Map of post ID to score (can be null)
     * @param eventType   Type of event (use EVENT_ORDERED or EVENT_DISPLAYED)
     * @param sessionId   Session ID to group related events
     */
    public static void logTimelineOrder(
            String accountId,
            String timelineType,
            String recipeId,
            List<Status> posts,
            Map<String, Double> scores,
            String eventType,
            String sessionId) {
        
        if (posts == null || posts.isEmpty()) {
            return;
        }
        
        // Build JSON asynchronously to avoid blocking caller
        ioExecutor.execute(() -> {
            try {
                String jsonLine = buildJsonLogEntry(
                        accountId, timelineType, recipeId, posts, scores, eventType, sessionId);
                writeToLogFile(jsonLine);
            } catch (Exception e) {
                // Silent failure - logging should never crash the app
                Log.e(TAG, "Error logging timeline order", e);
            }
        });
    }
    
    /**
     * Builds a JSON log entry as a single line (no newlines within).
     */
    private static String buildJsonLogEntry(
            String accountId,
            String timelineType,
            String recipeId,
            List<Status> posts,
            Map<String, Double> scores,
            String eventType,
            String sessionId) {
        
        StringBuilder sb = new StringBuilder();
        sb.append("{");
        
        // Timestamp
        sb.append("\"timestamp\":").append(System.currentTimeMillis()).append(",");
        
        // Event type
        sb.append("\"event_type\":\"").append(escapeJson(eventType)).append("\",");
        
        // Timeline type
        sb.append("\"timeline_type\":\"").append(escapeJson(timelineType)).append("\",");
        
        // Account ID
        sb.append("\"account_id\":\"").append(escapeJson(accountId != null ? accountId : "unknown")).append("\",");
        
        // Recipe ID (nullable)
        if (recipeId != null) {
            sb.append("\"recipe_id\":\"").append(escapeJson(recipeId)).append("\",");
        } else {
            sb.append("\"recipe_id\":null,");
        }
        
        // Session ID
        sb.append("\"session_id\":\"").append(escapeJson(sessionId != null ? sessionId : "unknown")).append("\",");
        
        // Posts array
        sb.append("\"posts\":[");
        boolean first = true;
        for (int i = 0; i < posts.size(); i++) {
            Status status = posts.get(i);
            if (status == null) continue;
            
            Status contentStatus = status.reblog != null ? status.reblog : status;
            String postId = contentStatus.id;
            
            if (!first) sb.append(",");
            first = false;
            sb.append("{");
            sb.append("\"post_id\":\"").append(escapeJson(postId != null ? postId : "null")).append("\",");
            sb.append("\"position\":").append(i);
            
            // Add score if available
            if (scores != null && postId != null) {
                Double score = scores.get(postId);
                if (score != null) {
                    sb.append(",\"score\":").append(score);
                }
            }
            
            sb.append("}");
        }
        sb.append("]");
        
        sb.append("}");
        
        return sb.toString();
    }
    
    /**
     * Escapes special characters for JSON string values.
     */
    private static String escapeJson(String value) {
        if (value == null) return "";
        
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            switch (c) {
                case '"':
                    sb.append("\\\"");
                    break;
                case '\\':
                    sb.append("\\\\");
                    break;
                case '\n':
                    sb.append("\\n");
                    break;
                case '\r':
                    sb.append("\\r");
                    break;
                case '\t':
                    sb.append("\\t");
                    break;
                default:
                    if (c < 32) {
                        // Control characters
                        sb.append(String.format("\\u%04x", (int) c));
                    } else {
                        sb.append(c);
                    }
            }
        }
        return sb.toString();
    }
    
    /**
     * Writes a JSON line to the log file (synchronized for thread safety).
     */
    private static synchronized void writeToLogFile(String jsonLine) {
        if (MastodonApp.context == null) {
            Log.w(TAG, "Cannot write log - MastodonApp.context is null");
            return;
        }
        
        File logFile = new File(MastodonApp.context.getFilesDir(), LOG_FILE_NAME);
        
        try (FileOutputStream fos = new FileOutputStream(logFile, true)) {
            fos.write(jsonLine.getBytes(StandardCharsets.UTF_8));
            fos.write('\n');
        } catch (IOException e) {
            Log.e(TAG, "Error writing to log file", e);
        }
    }
    
    /**
     * Returns the path to the log file for external access (e.g., for analysis tools).
     * 
     * @return The absolute path to the log file, or null if context is unavailable
     */
    public static String getLogFilePath() {
        if (MastodonApp.context == null) {
            return null;
        }
        return new File(MastodonApp.context.getFilesDir(), LOG_FILE_NAME).getAbsolutePath();
    }
    
    /**
     * Clears the log file. Useful for testing or when starting fresh analysis.
     */
    public static void clearLog() {
        ioExecutor.execute(() -> {
            if (MastodonApp.context == null) return;
            
            File logFile = new File(MastodonApp.context.getFilesDir(), LOG_FILE_NAME);
            if (logFile.exists()) {
                if (!logFile.delete()) {
                    Log.w(TAG, "Failed to delete log file");
                }
            }
        });
    }
}
