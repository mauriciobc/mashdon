package org.joinmastodon.android.algorithm;

import android.os.Build;
import android.text.Html;
import org.joinmastodon.android.model.Attachment;
import org.joinmastodon.android.model.Status;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class TextProcessor {

    // Matches any unicode letter, sequence of 3+ characters
    private static final Pattern WORD_PATTERN = Pattern.compile("\\p{L}{3,}");

    // Matches emojis (Emoticons, Misc Symbols, Dingbats, Supplemental Symbols)
    // Ranges cover standard emoji blocks commonly used in social media
    // IMPORTANT: Include optional variation selector-16 (U+FE0F). Real-world emoji text often includes it,
    // e.g. "❤️" = U+2764 U+FE0F. If we don't capture it, lookups in sentiment lexicons keyed by the full
    // sequence will fail.
    private static final Pattern EMOJI_PATTERN = Pattern.compile(
            "(?:[\\x{1F300}-\\x{1F9FF}]|[\\x{2600}-\\x{26FF}]|[\\x{2700}-\\x{27BF}])\\x{FE0F}?"
    );

    // Simple regex for stripping HTML in JUnit environment
    private static final Pattern HTML_TAG_PATTERN = Pattern.compile("<[^>]*>");

    private static final Set<String> STOP_WORDS;

    static {
        Set<String> stops = new HashSet<>(Arrays.asList(
                "the", "and", "is", "of", "to", "in", "for", "on", "it", "this", "that", "with",
                "are", "was", "but", "not", "have", "has", "had", "from", "they", "them", "his",
                "her", "she", "him", "you", "your", "http", "https", "www", "com", "net", "org",
                "mastodon", "social", "just", "like", "what"));
        STOP_WORDS = Collections.unmodifiableSet(stops);
    }

    public List<String> extractTokens(Status status) {
        if (status == null) {
            return Collections.emptyList();
        }

        String text = extractTextContent(status);
        if (text == null || text.isEmpty()) {
            return Collections.emptyList();
        }

        String plainText = stripHtml(text);

        // Normalize: lowercase and strip accents (e.g., café -> cafe)
        plainText = stripAccents(plainText.toLowerCase(Locale.getDefault()));

        List<String> tokens = new ArrayList<>();
        Matcher matcher = WORD_PATTERN.matcher(plainText);

        while (matcher.find()) {
            String word = matcher.group();
            if (!STOP_WORDS.contains(word)) {
                tokens.add(word);
            }
        }

        return tokens;
    }

    private String extractTextContent(Status status) {
        StringBuilder sb = new StringBuilder();

        if (status.content != null && !status.content.isEmpty()) {
            sb.append(status.content);
        }

        if (status.spoilerText != null && !status.spoilerText.isEmpty()) {
            if (sb.length() > 0) {
                sb.append(" ");
            }
            sb.append(status.spoilerText);
        }

        // Extract alt-text from media attachments (important semantic signal)
        if (status.mediaAttachments != null) {
            for (Attachment attachment : status.mediaAttachments) {
                if (attachment.description != null && !attachment.description.isEmpty()) {
                    if (sb.length() > 0) {
                        sb.append(" ");
                    }
                    sb.append(attachment.description);
                }
            }
        }

        return sb.length() > 0 ? sb.toString() : null;
    }

    private String stripHtml(String html) {
        if (html == null || html.isEmpty()) {
            return "";
        }

        try {
            // TRY 1: The Android Way (High Quality)
            // This will throw RuntimeException ("Method not mocked") in JUnit
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                return Html.fromHtml(html, Html.FROM_HTML_MODE_LEGACY).toString();
            } else {
                return Html.fromHtml(html).toString();
            }
        } catch (Throwable e) {
            // TRY 2: The JUnit Way (Fallback)
            // If we are in a test environment, just strip tags via Regex
            return HTML_TAG_PATTERN.matcher(html).replaceAll(" ");
        }
    }

    public String normalizeText(String text) {
        if (text == null) {
            return "";
        }
        String plainText = stripHtml(text);
        return plainText.toLowerCase(Locale.getDefault());
    }

    public List<String> removeStopWords(List<String> tokens) {
        if (tokens == null || tokens.isEmpty()) {
            return Collections.emptyList();
        }
        List<String> filtered = new ArrayList<>();
        for (String token : tokens) {
            if (!STOP_WORDS.contains(token)) {
                filtered.add(token);
            }
        }
        return filtered;
    }

    /**
     * Strips diacritical marks (accents) from text.
     * e.g., "Café" -> "cafe", "música" -> "musica"
     * This enables matching between accented and non-accented versions.
     */
    public String stripAccents(String text) {
        if (text == null || text.isEmpty()) {
            return text;
        }
        // NFD decomposes accented characters (é -> e + combining accent)
        // Then we remove the combining marks, leaving just the base letters
        String normalized = Normalizer.normalize(text, Normalizer.Form.NFD);
        // Remove all combining diacritical marks (Unicode category: Mn)
        return normalized.replaceAll("\\p{Mn}", "");
    }

    /**
     * Generates trigrams (3-character chunks) from a word.
     * e.g., "galaxy" -> ["gal", "ala", "lax", "axy"]
     * 
     * Trigrams enable fuzzy matching for:
     * - Cognates across languages ("música" vs "music")
     * - Misspellings ("recieve" vs "receive")
     * - Partial word matches
     * 
     * @param word The word to generate trigrams from (should be pre-normalized)
     * @return List of trigrams, empty if word is too short
     */
    public List<String> generateTrigrams(String word) {
        if (word == null || word.length() < 3) {
            return Collections.emptyList();
        }

        List<String> trigrams = new ArrayList<>(word.length() - 2);
        for (int i = 0; i <= word.length() - 3; i++) {
            trigrams.add(word.substring(i, i + 3));
        }
        return trigrams;
    }

    /**
     * Extracts tokens with optional trigram expansion.
     * 
     * @param status          The status to extract from
     * @param includeTrigrams If true, also includes trigrams for fuzzy matching
     * @return List of tokens, optionally with trigrams appended
     */
    public List<String> extractTokensWithTrigrams(Status status, boolean includeTrigrams) {
        List<String> baseTokens = extractTokens(status);

        if (!includeTrigrams || baseTokens.isEmpty()) {
            return baseTokens;
        }

        List<String> result = new ArrayList<>(baseTokens);
        for (String token : baseTokens) {
            // Only generate trigrams for words > 3 chars to avoid noise
            if (token.length() > 3) {
                result.addAll(generateTrigrams(token));
            }
        }
        return result;
    }

    /**
     * Extracts emojis from text.
     * Useful for sentiment analysis as emojis are strong emotional signals.
     */
    public List<String> extractEmojis(String text) {
        if (text == null || text.isEmpty()) {
            return Collections.emptyList();
        }
        List<String> emojis = new ArrayList<>();
        Matcher matcher = EMOJI_PATTERN.matcher(text);
        while (matcher.find()) {
            emojis.add(matcher.group());
        }
        return emojis;
    }
}
