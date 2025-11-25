package org.joinmastodon.android.algorithm;

import org.joinmastodon.android.model.Status;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;
import java.text.Normalizer;

public class TextProcessor {
    private static final Pattern STRIP_ACCENTS_PATTERN = Pattern.compile("\\p{InCombiningDiacriticalMarks}+");
    private static final Pattern NON_ALPHANUMERIC = Pattern.compile("[^a-zA-Z0-9\\s]");
    
    private static final Set<String> STOP_WORDS = new HashSet<>(Arrays.asList(
        // English
        "the", "be", "to", "of", "and", "a", "in", "that", "have", "i", 
        "it", "for", "not", "on", "with", "he", "as", "you", "do", "at",
        "this", "but", "his", "by", "from", "they", "we", "say", "her", "she",
        "or", "an", "will", "my", "one", "all", "would", "there", "their", "what",
        "so", "up", "out", "if", "about", "who", "get", "which", "go", "me",
        "are", "is", "was", "were", "been", "being",
        
        // Portuguese
        "de", "a", "o", "que", "e", "do", "da", "em", "um", "para",
        "com", "não", "uma", "os", "no", "se", "na", "por", "mais", "as",
        "dos", "como", "mas", "ao", "ele", "das", "à", "seu", "sua", "ou",
        "quando", "muito", "nos", "já", "eu", "também", "só", "pelo", "pela", "até",
        "isso", "ela", "entre", "depois", "sem", "mesmo", "aos", "seus", "quem", "nas",
        "são", "foi", "eram", "ser", "era"
    ));

    public List<String> extractTokens(Status status) {
        String text = status.getStrippedText();
        if (text == null) {
            text = "";
        }
        if (status.spoilerText != null) {
            text += " " + status.spoilerText;
        }
        return tokenize(normalizeText(text));
    }

    public String normalizeText(String text) {
        if (text == null) return "";
        
        // Lowercase
        text = text.toLowerCase();
        
        // Remove accents
        text = Normalizer.normalize(text, Normalizer.Form.NFD);
        text = STRIP_ACCENTS_PATTERN.matcher(text).replaceAll("");
        
        // Remove non-alphanumeric chars (keep spaces)
        text = NON_ALPHANUMERIC.matcher(text).replaceAll("");
        
        return text;
    }
    
    public List<String> removeStopWords(List<String> tokens) {
        // Already done in tokenize, but providing separate method if needed for pre-tokenized lists
        if (tokens == null) {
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
    
    private List<String> tokenize(String text) {
        if (text == null) {
            return Collections.emptyList();
        }
        List<String> tokens = new ArrayList<>();
        if (text.isEmpty()) return tokens;
        
        String[] parts = text.split("\\s+");
        for (String part : parts) {
            if (part.length() > 2 && !STOP_WORDS.contains(part)) {
                tokens.add(part);
            }
        }
        return tokens;
    }
}

