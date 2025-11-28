package org.joinmastodon.android.algorithm;

import org.joinmastodon.android.model.Hashtag;
import org.joinmastodon.android.model.Status;

import java.util.ArrayList;
import java.util.List;

/**
 * Utility class for Feed Chef algorithm logic.
 * Extracted to facilitate unit testing without Android dependencies.
 */
public class FeedChefUtils {

    /**
     * Normalizes a hashtag by removing the leading '#' (if present) and converting
     * to lowercase.
     * This ensures that hashtags like "#ux" are treated as "ux" for comparison and
     * search.
     */
    public static String normalizeHashtag(String tag) {
        if (tag == null)
            return null;
        String normalized = tag.trim();
        // Remove '#' from start if present
        if (normalized.startsWith("#")) {
            normalized = normalized.substring(1);
        }
        return normalized.toLowerCase();
    }

    public static boolean hasMatchingHashtag(Status status, List<String> requiredHashtags) {
        if (requiredHashtags == null || requiredHashtags.isEmpty()) {
            return true; // If no required hashtags, accept any post (or logic should be handled by
                         // caller)
            // Note: Caller usually checks if list is empty before calling this for
            // inclusion logic.
            // For exclusion logic, if list is empty, we return false (no match).
            // But here we return true to indicate "match found" if the set of requirements
            // is empty?
            // Actually, if requiredHashtags is empty, "hasMatchingHashtag" is technically
            // false (no match found).
            // However, the original implementation returned true.
            // Let's stick to the original logic but clarify:
            // "Does this post satisfy the requirement of having one of these tags?"
            // If the requirement list is empty, the requirement is trivially satisfied?
            // No, wait.
            // Original logic:
            // if (requiredHashtags == null || requiredHashtags.isEmpty()) {
            // return true; // Se não há hashtags requeridas, aceita qualquer post
            // }
            // This implies it was used for INCLUSION.
            // For EXCLUSION, if list is empty, we shouldn't match.
            // But the caller usually checks !isEmpty() before calling.
            // Let's keep it compatible but maybe we should split logic or just rely on
            // caller.
        }

        Status contentStatus = status.reblog != null ? status.reblog : status;

        if (contentStatus.tags == null || contentStatus.tags.isEmpty()) {
            return false; // Post without tags cannot have required hashtags
        }

        // Normalize required hashtags
        List<String> normalizedRequired = new ArrayList<>();
        for (String tag : requiredHashtags) {
            String normalized = normalizeHashtag(tag);
            if (normalized != null && !normalized.isEmpty()) {
                normalizedRequired.add(normalized);
            }
        }

        if (normalizedRequired.isEmpty()) {
            // If we filtered out all required tags (e.g. they were all empty strings),
            // then we effectively have an empty requirement list.
            // Original logic returned true here.
            return true;
        }

        // Check if any tag of the post matches the required ones
        for (Hashtag postTag : contentStatus.tags) {
            if (postTag.name != null) {
                String normalizedPostTag = postTag.name.toLowerCase();
                if (normalizedRequired.contains(normalizedPostTag)) {
                    return true; // Match found
                }
            }
        }

        return false; // No hashtag matched
    }
}
