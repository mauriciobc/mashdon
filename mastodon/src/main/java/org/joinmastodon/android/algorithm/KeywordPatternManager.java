package org.joinmastodon.android.algorithm;

import java.util.Collections;
import java.util.List;
import java.util.ArrayList;
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

import android.util.Log;

import org.joinmastodon.android.model.FeedRecipe;

/**
 * Manages compilation and caching of keyword blocklist patterns.
 * Optimized to avoid recompilation in hot loops.
 */
public class KeywordPatternManager {
    private static final String TAG = "FeedChef_Keywords";

    /**
     * Pre-compiled regex patterns for keyword blocklist filtering.
     * Uses AtomicReference for thread-safe updates and compatibility with
     * DietFilter.
     */
    private final AtomicReference<List<Pattern>> keywordBlocklistPatternsRef = new AtomicReference<>(
            Collections.emptyList());

    /**
     * Returns the reference to the current list of patterns.
     * Useful for passing to consumers like DietFilter.
     */
    public AtomicReference<List<Pattern>> getPatternsRef() {
        return keywordBlocklistPatternsRef;
    }

    /**
     * Compiles keyword blocklist patterns if the configuration has changed.
     * 
     * @param dietConfig Diet configuration containing keyword blocklist
     */
    public void compileKeywordPatternsIfNeeded(FeedRecipe.DietConfig dietConfig) {
        if (dietConfig != null && dietConfig.keywordBlocklist != null) {
            compileKeywordPatterns(dietConfig.keywordBlocklist);
        } else {
            keywordBlocklistPatternsRef.set(Collections.emptyList());
        }
    }

    /**
     * Compiles a list of regex strings into Patterns.
     */
    private void compileKeywordPatterns(List<String> regexStrings) {
        if (regexStrings == null || regexStrings.isEmpty()) {
            keywordBlocklistPatternsRef.set(Collections.emptyList());
            return;
        }

        List<Pattern> patterns = new ArrayList<>(regexStrings.size());
        for (String regex : regexStrings) {
            if (regex == null || regex.isEmpty())
                continue;
            try {
                // Case-insensitive matching for keywords
                patterns.add(Pattern.compile(regex, Pattern.CASE_INSENSITIVE));
            } catch (PatternSyntaxException e) {
                Log.w(TAG, "Invalid keyword blocklist regex '" + regex + "': " + e.getMessage());
            }
        }
        keywordBlocklistPatternsRef.set(patterns);
    }
}
