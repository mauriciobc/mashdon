package org.joinmastodon.android.algorithm;

import android.content.Context;
import android.util.JsonReader;
import android.util.Log;

import org.joinmastodon.android.R;
import org.joinmastodon.android.model.Status;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;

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
    private static final Pattern SPLIT_PATTERN = Pattern.compile("\\s+");
    private static final int MIN_WORD_LENGTH = 1;
    
    // Constantes VADER (Seção 6.1 do Deep Dive)
    private static final double ALPHA = 15.0;
    private static final double EXCLAMATION_AMP = 0.292;
    private static final double CAPS_BOOST = 0.733;
    private static final int MAX_PUNCTUATION = 4;
    
    // Classe interna para evitar lookups aninhados em Maps
    private static class LanguageDict {
        final Set<String> positive = new HashSet<>();
        final Set<String> negative = new HashSet<>();
        final Map<String, Double> intensifiers = new HashMap<>();  // palavra -> multiplicador
        final Set<String> negators = new HashSet<>();              // palavras de negação
        final Set<String> contrastWords = new HashSet<>();         // palavras de contraste (mas, but)
    }
    
    // Dicionários por idioma: language -> LanguageDict (Thread-safe)
    private final Map<String, LanguageDict> dictionaries = new ConcurrentHashMap<>();
    private final TextProcessor textProcessor;
    private volatile boolean isLoaded = false;
    
    public SimpleSentimentAnalyzer() {
        this.textProcessor = new TextProcessor();
    }
    
    /**
     * Carrega dicionários de palavras positivas/negativas do arquivo de recursos.
     */
    public synchronized void loadFromResources(Context context) {
        if (isLoaded) return;
        
        try {
            // Usar recurso diretamente em vez de getIdentifier (reflexão)
            // Se R.raw.sentiment_words não for acessível (ex: módulo diferente), reverter ou usar overload
            int resourceId = R.raw.sentiment_words;

            try (InputStream is = context.getResources().openRawResource(resourceId);
                 InputStreamReader isr = new InputStreamReader(is, StandardCharsets.UTF_8);
                 JsonReader reader = new JsonReader(isr)) {

                reader.beginObject();
                while (reader.hasNext()) {
                    String name = reader.nextName();
                    if (name.startsWith("_")) {
                        reader.skipValue(); // Skip metadata
                    } else {
                        parseLanguageObject(reader, name.toLowerCase());
                    }
                }
                reader.endObject();

                isLoaded = true;
                Log.i(TAG, "Loaded sentiment dictionaries for " + dictionaries.size() + " languages");

            }
            
        } catch (Exception e) {
            Log.e(TAG, "Error loading sentiment dictionaries", e);
        }
    }

    private void parseLanguageObject(JsonReader reader, String languageCode) throws IOException {
        LanguageDict dict = new LanguageDict();
        reader.beginObject();
        while (reader.hasNext()) {
            String type = reader.nextName();
            switch (type) {
                case "positive":
                    readStringArray(reader, dict.positive);
                    break;
                case "negative":
                    readStringArray(reader, dict.negative);
                    break;
                case "intensifiers":
                    readIntensifiersMap(reader, dict.intensifiers);
                    break;
                case "negators":
                    readStringArray(reader, dict.negators);
                    break;
                case "contrast":
                    readStringArray(reader, dict.contrastWords);
                    break;
                default:
                    reader.skipValue(); // Retrocompatibilidade
                    break;
            }
        }
        reader.endObject();
        dictionaries.put(languageCode, dict);
        Log.d(TAG, "Loaded " + dict.positive.size() + " positive, " + 
              dict.negative.size() + " negative, " +
              dict.intensifiers.size() + " intensifiers, " +
              dict.negators.size() + " negators for language: " + languageCode);
    }

    private void readStringArray(JsonReader reader, Set<String> destination) throws IOException {
        reader.beginArray();
        while (reader.hasNext()) {
            destination.add(reader.nextString().toLowerCase());
        }
        reader.endArray();
    }
    
    private void readIntensifiersMap(JsonReader reader, Map<String, Double> destination) throws IOException {
        reader.beginObject();
        while (reader.hasNext()) {
            String word = reader.nextName().toLowerCase();
            double value = reader.nextDouble();
            destination.put(word, value);
        }
        reader.endObject();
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
     * 
     * Implementa regras inspiradas no VADER:
     * - Negação multilíngue
     * - Intensificadores multilíngues
     * - Amplificação por pontuação
     * - Fórmula de normalização VADER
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
        LanguageDict dict = dictionaries.get(lang);
        if (dict == null) {
            dict = dictionaries.get("en"); // Fallback to English
        }
        if (dict == null) {
            // If no dictionary available, return neutral
            return 0.0;
        }
        
        // Contar pontuação ANTES de normalizar (perde info)
        int exclamationCount = Math.min(countChar(text, '!'), MAX_PUNCTUATION);
        
        // Normalize and tokenize text
        String normalized = textProcessor.normalizeText(text);
        if (normalized.isEmpty()) return 0.0;
        
        // Use Pattern compilado para split
        String[] tokens = SPLIT_PATTERN.split(normalized);
        
        // Lista de scores para cada palavra de sentimento encontrada
        List<Double> scores = new ArrayList<>();
        
        Set<String> positiveWords = dict.positive;
        Set<String> negativeWords = dict.negative;
        Map<String, Double> intensifiers = dict.intensifiers;
        Set<String> negators = dict.negators;
        
        for (int i = 0; i < tokens.length; i++) {
            String token = tokens[i];
            if (token.length() <= MIN_WORD_LENGTH) continue;
            
            // Score base do léxico
            double score = 0.0;
            if (positiveWords.contains(token)) {
                score = 1.0;
            } else if (negativeWords.contains(token)) {
                score = -1.0;
            } else {
                continue; // Palavra neutra, pular
            }
            
            // Aplicar intensificador (token anterior)
            if (i > 0) {
                String prevToken = tokens[i - 1];
                Double multiplier = intensifiers.get(prevToken);
                if (multiplier != null) {
                    score *= multiplier;
                }
            }
            
            // Aplicar negação (verificar janela de lookback: i-1 e i-2)
            // Ordem: aplicar intensificador primeiro, depois negação se encontrada
            boolean isNegated = false;
            if (i > 0 && negators.contains(tokens[i - 1])) {
                isNegated = true;
            } else if (i > 1 && negators.contains(tokens[i - 2])) {
                isNegated = true;
            }
            
            if (isNegated) {
                score *= -1.0;
            }
            
            scores.add(score);
        }
        
        if (scores.isEmpty()) {
            return 0.0; // Neutral if no sentiment words found
        }
        
        // Somar todos os scores
        double sum = 0.0;
        for (Double s : scores) {
            sum += s;
        }
        
        // Aplicar amplificação de pontuação
        if (exclamationCount > 0 && sum != 0) {
            double amp = exclamationCount * EXCLAMATION_AMP;
            sum += (sum > 0) ? amp : -amp;
        }
        
        // Fórmula VADER: sum / sqrt(sum^2 + ALPHA)
        double sqrtValue = Math.sqrt(sum * sum + ALPHA);
        // Proteger contra divisão por zero (não deve acontecer, mas por segurança)
        if (sqrtValue == 0.0 || Double.isNaN(sqrtValue) || Double.isInfinite(sqrtValue)) {
            Log.w(TAG, "Invalid sqrt value in sentiment calculation: " + sqrtValue + ", returning 0.0");
            return 0.0;
        }
        double compound = sum / sqrtValue;
        
        // Validar compound antes de clamp
        if (Double.isNaN(compound) || Double.isInfinite(compound)) {
            Log.w(TAG, "Invalid compound value in sentiment calculation: " + compound + ", returning 0.0");
            return 0.0;
        }
        
        // Clamp to [-1.0, 1.0]
        return Math.max(-1.0, Math.min(1.0, compound));
    }
    
    /**
     * Conta ocorrências de um caractere no texto.
     */
    private int countChar(String text, char c) {
        int count = 0;
        for (int i = 0; i < text.length(); i++) {
            if (text.charAt(i) == c) count++;
        }
        return count;
    }
    
    /**
     * Normaliza código de idioma (pt-BR, pt-PT -> pt).
     */
    private String normalizeLanguageCode(String language) {
        if (language == null || language.isEmpty()) {
            return "en"; // Default to English
        }
        
        String lower = language.toLowerCase();
        
        // Generic normalization: take first part before hyphen
        int hyphenIndex = lower.indexOf('-');
        return (hyphenIndex > 0) ? lower.substring(0, hyphenIndex) : lower;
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

