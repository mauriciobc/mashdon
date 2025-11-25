package org.joinmastodon.android.algorithm;

import android.content.Context;
import android.util.Log;
import org.json.JSONArray;
import org.json.JSONObject;
import org.joinmastodon.android.model.Status;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Analisador de sentimento simples baseado em léxico (dicionário de palavras).
 * 
 * Retorna score de -1.0 (negativo) a +1.0 (positivo) baseado na contagem de
 * palavras positivas e negativas no texto.
 * 
 * Suporta múltiplos idiomas: pt, en, de, es, fr
 */
public class SimpleSentimentAnalyzer {
    private static final String TAG = "SimpleSentimentAnalyzer";
    
    // Dicionários por idioma: language -> (positive/negative -> Set<String>)
    private final Map<String, Map<String, Set<String>>> dictionaries = new HashMap<>();
    private final TextProcessor textProcessor;
    private boolean isLoaded = false;
    
    public SimpleSentimentAnalyzer() {
        this.textProcessor = new TextProcessor();
    }
    
    /**
     * Carrega dicionários de palavras positivas/negativas do arquivo de recursos.
     */
    public void loadFromResources(Context context) {
        if (isLoaded) return;
        
        try {
            int resourceId = context.getResources().getIdentifier("sentiment_words", "raw", context.getPackageName());
            if (resourceId == 0) {
                Log.w(TAG, "sentiment_words.json not found in resources");
                return;
            }

            InputStream is = context.getResources().openRawResource(resourceId);
            BufferedReader reader = new BufferedReader(new InputStreamReader(is, "UTF-8"));
            StringBuilder sb = new StringBuilder();
            String line;
            while ((line = reader.readLine()) != null) {
                sb.append(line);
            }
            
            JSONObject json = new JSONObject(sb.toString());
            Iterator<String> keys = json.keys();
            
            while (keys.hasNext()) {
                String key = keys.next();
                // Skip metadata fields
                if (key.startsWith("_")) {
                    continue;
                }
                
                try {
                    JSONObject langData = json.getJSONObject(key);
                    String language = key.toLowerCase();
                    
                    Map<String, Set<String>> langDict = new HashMap<>();
                    langDict.put("positive", new HashSet<>());
                    langDict.put("negative", new HashSet<>());
                    
                    // Load positive words
                    if (langData.has("positive")) {
                        JSONArray positiveArray = langData.getJSONArray("positive");
                        for (int i = 0; i < positiveArray.length(); i++) {
                            String word = positiveArray.getString(i).toLowerCase();
                            langDict.get("positive").add(word);
                        }
                    }
                    
                    // Load negative words
                    if (langData.has("negative")) {
                        JSONArray negativeArray = langData.getJSONArray("negative");
                        for (int i = 0; i < negativeArray.length(); i++) {
                            String word = negativeArray.getString(i).toLowerCase();
                            langDict.get("negative").add(word);
                        }
                    }
                    
                    dictionaries.put(language, langDict);
                    Log.d(TAG, "Loaded " + langDict.get("positive").size() + " positive and " + 
                          langDict.get("negative").size() + " negative words for language: " + language);
                } catch (Exception e) {
                    Log.w(TAG, "Error processing language: " + key, e);
                }
            }
            
            isLoaded = true;
            Log.i(TAG, "Loaded sentiment dictionaries for " + dictionaries.size() + " languages");
            
        } catch (Exception e) {
            Log.e(TAG, "Error loading sentiment dictionaries", e);
        }
    }
    
    /**
     * Analisa sentimento de um Status.
     * Retorna score de -1.0 (negativo) a +1.0 (positivo).
     */
    public double analyzeSentiment(Status status) {
        if (status == null) return 0.0;
        
        Status contentStatus = status.reblog != null ? status.reblog : status;
        String text = contentStatus.getStrippedText();
        if (text == null) {
            text = "";
        }
        if (contentStatus.spoilerText != null && !contentStatus.spoilerText.isEmpty()) {
            text += " " + contentStatus.spoilerText;
        }
        
        return analyzeSentiment(text, contentStatus.language);
    }
    
    /**
     * Analisa sentimento de um texto.
     * Retorna score de -1.0 (negativo) a +1.0 (positivo).
     */
    public double analyzeSentiment(String text, String language) {
        if (text == null || text.isEmpty()) {
            return 0.0;
        }
        
        if (!isLoaded) {
            Log.w(TAG, "Dictionaries not loaded, returning neutral sentiment");
            return 0.0;
        }
        
        // Normalize language code (pt-BR -> pt)
        String lang = normalizeLanguageCode(language);
        
        // Try to get dictionary for detected language, fallback to English
        Map<String, Set<String>> langDict = dictionaries.get(lang);
        if (langDict == null) {
            langDict = dictionaries.get("en"); // Fallback to English
        }
        if (langDict == null) {
            // If no dictionary available, return neutral
            return 0.0;
        }
        
        // Normalize and tokenize text
        String normalized = textProcessor.normalizeText(text);
        // Tokenize manually (TextProcessor.tokenize is private)
        List<String> tokens = new ArrayList<>();
        if (!normalized.isEmpty()) {
            String[] parts = normalized.split("\\s+");
            for (String part : parts) {
                if (part.length() > 2) {
                    tokens.add(part);
                }
            }
        }
        
        // Count positive and negative words
        int positiveCount = 0;
        int negativeCount = 0;
        
        Set<String> positiveWords = langDict.get("positive");
        Set<String> negativeWords = langDict.get("negative");
        
        for (String token : tokens) {
            if (positiveWords != null && positiveWords.contains(token)) {
                positiveCount++;
            }
            if (negativeWords != null && negativeWords.contains(token)) {
                negativeCount++;
            }
        }
        
        // Calculate sentiment score
        // Formula: (positive - negative) / (positive + negative + 1)
        // The +1 prevents division by zero and normalizes the result
        int total = positiveCount + negativeCount;
        if (total == 0) {
            return 0.0; // Neutral if no sentiment words found
        }
        
        double score = (double)(positiveCount - negativeCount) / (total + 1);
        
        // Clamp to [-1.0, 1.0]
        return Math.max(-1.0, Math.min(1.0, score));
    }
    
    /**
     * Normaliza código de idioma (pt-BR, pt-PT -> pt).
     */
    private String normalizeLanguageCode(String language) {
        if (language == null || language.isEmpty()) {
            return "en"; // Default to English
        }
        
        language = language.toLowerCase();
        
        // Normalize Portuguese variants
        if (language.startsWith("pt")) {
            return "pt";
        }
        
        // Return base code (en, de, es, fr, etc)
        if (language.length() > 2 && language.contains("-")) {
            return language.substring(0, 2);
        }
        
        return language;
    }
    
    /**
     * Verifica se um idioma está disponível.
     */
    public boolean isLanguageAvailable(String language) {
        if (!isLoaded) return false;
        return dictionaries.containsKey(normalizeLanguageCode(language));
    }
    
    /**
     * Obtém lista de idiomas disponíveis.
     */
    public Set<String> getAvailableLanguages() {
        return new HashSet<>(dictionaries.keySet());
    }
}

