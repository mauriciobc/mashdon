package org.joinmastodon.android.algorithm;

import org.joinmastodon.android.model.Status;

import java.util.HashMap;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * Lightweight language detection using script detection and marker words.
 * 
 * Strategy:
 * 1. Trust the post's declared language if present
 * 2. Use Unicode script detection for non-Latin scripts (high precision)
 * 3. Use marker-word detection for Latin-script languages
 * 
 * Supports: en, pt, es, de, fr, ja, zh, ko, ru, ar
 * Falls back to 'en' for unknown languages.
 */
public class LanguageDetector {

    // Script-based detection patterns (cheap, high precision)
    private static final Pattern JAPANESE = Pattern.compile("[\\u3040-\\u30FF\\u4E00-\\u9FFF]");
    private static final Pattern CHINESE_ONLY = Pattern.compile("[\\u4E00-\\u9FFF]");
    private static final Pattern KOREAN = Pattern.compile("[\\uAC00-\\uD7AF\\u1100-\\u11FF]");
    private static final Pattern CYRILLIC = Pattern.compile("[\\u0400-\\u04FF]");
    private static final Pattern ARABIC = Pattern.compile("[\\u0600-\\u06FF]");
    private static final Pattern HIRAGANA_KATAKANA = Pattern.compile("[\\u3040-\\u30FF]");

    // Common words for Latin-script languages (normalized - no accents)
    private static final Map<String, String[]> LANGUAGE_MARKERS = new HashMap<>();
    static {
        // Portuguese markers (accents stripped for matching)
        LANGUAGE_MARKERS.put("pt", new String[] {
                "nao", "voce", "isso", "para", "esta", "sao", "muito", "porque", "entao",
                "tambem", "quando", "ainda", "pode", "fazer", "aqui", "agora", "onde"
        });

        // Spanish markers
        LANGUAGE_MARKERS.put("es", new String[] {
                "que", "esta", "para", "pero", "como", "esto", "muy", "porque", "tambien",
                "ahora", "donde", "cuando", "puede", "hacer", "todo", "solo", "tiene"
        });

        // German markers
        LANGUAGE_MARKERS.put("de", new String[] {
                "und", "ist", "das", "nicht", "ich", "sie", "auf", "mit", "auch", "aber",
                "wenn", "noch", "wird", "kann", "sein", "haben", "werden", "diese"
        });

        // French markers
        LANGUAGE_MARKERS.put("fr", new String[] {
                "que", "est", "pas", "vous", "pour", "dans", "qui", "nous", "mais", "avec",
                "tout", "faire", "comme", "plus", "bien", "cette", "sont", "etre"
        });

        // English markers (last, as fallback)
        LANGUAGE_MARKERS.put("en", new String[] {
                "the", "and", "that", "have", "for", "not", "with", "you", "this", "but",
                "are", "from", "they", "been", "have", "would", "there", "their"
        });
    }

    /**
     * Detects the language of a post.
     * Uses the post's declared language if available, otherwise detects from
     * content.
     * 
     * @param status The post to analyze
     * @return ISO 639-1 language code (e.g., "en", "pt", "ja")
     */
    public String detectLanguage(Status status) {
        if (status == null)
            return "en";

        // 1. Trust the declared language if present and valid
        if (status.language != null && !status.language.isEmpty()) {
            String normalized = normalizeLanguageCode(status.language);
            if (isSupported(normalized)) {
                return normalized;
            }
        }

        // 2. Detect from content
        String text = status.getStrippedText();
        if (text == null || text.length() < 10) {
            return "en"; // Default fallback for very short content
        }

        return detectFromText(text);
    }

    /**
     * Detects language from raw text content.
     * 
     * @param text The text to analyze
     * @return ISO 639-1 language code
     */
    public String detectFromText(String text) {
        if (text == null || text.isEmpty())
            return "en";

        // 1. Script-based detection (highest confidence, cheapest)

        // Check for Japanese (has hiragana/katakana + kanji)
        if (HIRAGANA_KATAKANA.matcher(text).find()) {
            return "ja";
        }

        // Check for Korean (hangul)
        if (KOREAN.matcher(text).find()) {
            return "ko";
        }

        // Check for Chinese (kanji only, no hiragana/katakana)
        if (CHINESE_ONLY.matcher(text).find() && !HIRAGANA_KATAKANA.matcher(text).find()) {
            return "zh";
        }

        // Check for Cyrillic (Russian, Ukrainian, etc.)
        if (CYRILLIC.matcher(text).find()) {
            return "ru";
        }

        // Check for Arabic script
        if (ARABIC.matcher(text).find()) {
            return "ar";
        }

        // 2. Marker-word detection for Latin scripts
        String lowerText = normalizeForMatching(text);

        int bestScore = 0;
        String bestLang = "en";

        for (Map.Entry<String, String[]> entry : LANGUAGE_MARKERS.entrySet()) {
            int score = countMarkerMatches(lowerText, entry.getValue());
            if (score > bestScore) {
                bestScore = score;
                bestLang = entry.getKey();
            }
        }

        // Only trust marker detection if we have at least 2 matches
        if (bestScore >= 2) {
            return bestLang;
        }

        return "en"; // Default fallback
    }

    /**
     * Counts how many marker words appear in the text.
     */
    private int countMarkerMatches(String normalizedText, String[] markers) {
        int count = 0;
        for (String marker : markers) {
            // Word boundary matching to avoid false positives
            if (containsWord(normalizedText, marker)) {
                count++;
            }
        }
        return count;
    }

    /**
     * Checks if text contains a word (with word boundaries).
     */
    private boolean containsWord(String text, String word) {
        int index = text.indexOf(word);
        while (index >= 0) {
            boolean startOk = (index == 0) || !Character.isLetterOrDigit(text.charAt(index - 1));
            boolean endOk = (index + word.length() >= text.length()) ||
                    !Character.isLetterOrDigit(text.charAt(index + word.length()));
            if (startOk && endOk) {
                return true;
            }
            index = text.indexOf(word, index + 1);
        }
        return false;
    }

    /**
     * Normalizes text for marker matching (lowercase, strip accents).
     */
    private String normalizeForMatching(String text) {
        text = text.toLowerCase();
        // Simple accent stripping for common Latin accents
        text = java.text.Normalizer.normalize(text, java.text.Normalizer.Form.NFD);
        text = text.replaceAll("\\p{InCombiningDiacriticalMarks}+", "");
        return text;
    }

    /**
     * Normalizes a language code to base form.
     * "pt-BR" -> "pt", "en-US" -> "en"
     */
    private String normalizeLanguageCode(String code) {
        if (code == null)
            return "en";
        code = code.toLowerCase().trim();
        if (code.contains("-")) {
            return code.split("-")[0];
        }
        if (code.contains("_")) {
            return code.split("_")[0];
        }
        return code;
    }

    /**
     * Checks if a language code is supported.
     */
    private boolean isSupported(String lang) {
        switch (lang) {
            case "en":
            case "pt":
            case "es":
            case "de":
            case "fr":
            case "ja":
            case "zh":
            case "ko":
            case "ru":
            case "ar":
                return true;
            default:
                return false;
        }
    }

    /**
     * Gets the list of supported language codes.
     */
    public static String[] getSupportedLanguages() {
        return new String[] { "en", "pt", "es", "de", "fr", "ja", "zh", "ko", "ru", "ar" };
    }
}
