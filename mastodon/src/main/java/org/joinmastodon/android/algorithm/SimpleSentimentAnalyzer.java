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
import java.util.HashMap;
import java.util.HashSet;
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
 * Implementa algoritmo inspirado no VADER com suporte multilíngue.
 * Suporta múltiplos idiomas: pt, en, de, es, fr
 * 
 * Otimizações:
 * - Acumulador primitivo (zero allocation)
 * - Lookups diretos em vez de listas intermediárias
 * - Validações robustas contra NaN/Infinite
 */
public class SimpleSentimentAnalyzer {
    private static final String TAG = "SimpleSentimentAnalyzer";
    private static final Pattern SPLIT_PATTERN = Pattern.compile("\\s+");
    private static final int MIN_WORD_LENGTH = 1;
    
    // Constantes VADER (Seção 6.1 do Deep Dive)
    private static final double ALPHA = 15.0;
    private static final double EXCLAMATION_AMP = 0.292;
    private static final int MAX_PUNCTUATION = 4;
    
    // Multiplicador de negação VADER: inverte e atenua o sentimento
    // "good" (1.0) -> "not good" (-0.5), "bad" (-1.0) -> "not bad" (0.5)
    private static final double NEGATION_MULTIPLIER = -0.5;
    
    // Classe interna para evitar lookups aninhados em Maps
    private static class LanguageDict {
        final Set<String> positive = new HashSet<>();
        final Set<String> negative = new HashSet<>();
        final Map<String, Double> intensifiers = new HashMap<>();  // palavra -> multiplicador
        final Set<String> negators = new HashSet<>();              // palavras de negação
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
     * Método principal para uso em produção Android.
     */
    public synchronized void loadFromResources(Context context) {
        if (isLoaded) return;
        
        try {
            int resourceId = R.raw.sentiment_words;
            try (InputStream is = context.getResources().openRawResource(resourceId)) {
                loadFromStream(is);
            }
        } catch (Exception e) {
            Log.e(TAG, "Error loading sentiment dictionaries from resources", e);
        }
    }
    
    /**
     * Carrega dicionários de um InputStream.
     * Método alternativo para testes e modularização (desacoplado de Android Context).
     */
    public synchronized void loadFromStream(InputStream inputStream) {
        if (isLoaded) return;
        
        try (JsonReader reader = new JsonReader(new InputStreamReader(inputStream, StandardCharsets.UTF_8))) {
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
        } catch (IOException e) {
            Log.e(TAG, "Error loading sentiment dictionaries from stream", e);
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
                    // Retrocompatibilidade: ignorar palavras de contraste se presentes
                    reader.skipValue();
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
        
        // Otimização: evitar concatenação desnecessária
        if (contentStatus.spoilerText != null && !contentStatus.spoilerText.isEmpty()) {
            text = text.isEmpty() ? contentStatus.spoilerText : text + " " + contentStatus.spoilerText;
        }
        
        return analyzeSentiment(text, contentStatus.language);
    }
    
    /**
     * Analisa sentimento de um texto.
     * Retorna score de -1.0 (negativo) a +1.0 (positivo).
     * 
     * Implementa regras inspiradas no VADER:
     * - Negação multilíngue com atenuação (não apenas inversão)
     * - Intensificadores multilíngues
     * - Amplificação por pontuação
     * - Fórmula de normalização VADER
     * 
     * Otimizações:
     * - Acumulador primitivo (zero allocation, sem List<Double>)
     * - Lookups diretos em estruturas de dados
     * - Validações robustas contra NaN/Infinite
     */
    public double analyzeSentiment(String text, String language) {
        if (text == null || text.isEmpty() || !isLoaded) {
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
            return 0.0; // No dictionary available
        }
        
        // Contar pontuação ANTES de normalizar (normalização remove pontuação)
        int exclamationCount = Math.min(countChar(text, '!'), MAX_PUNCTUATION);
        
        // Normalize and tokenize text
        String normalized = textProcessor.normalizeText(text);
        if (normalized.isEmpty()) return 0.0;
        
        // Use Pattern compilado para split
        String[] tokens = SPLIT_PATTERN.split(normalized);
        
        // ACUMULADOR PRIMITIVO (Zero Allocation)
        // Evita criar List<Double> e fazer boxing/unboxing
        double sum = 0.0;
        
        // Cache de referências para evitar lookups repetidos
        Set<String> positiveWords = dict.positive;
        Set<String> negativeWords = dict.negative;
        Map<String, Double> intensifiers = dict.intensifiers;
        Set<String> negators = dict.negators;
        
        for (int i = 0; i < tokens.length; i++) {
            String token = tokens[i];
            if (token.length() <= MIN_WORD_LENGTH) continue;
            
            // Score base do léxico
            double wordScore = 0.0;
            if (positiveWords.contains(token)) {
                wordScore = 1.0;
            } else if (negativeWords.contains(token)) {
                wordScore = -1.0;
            } else {
                continue; // Palavra neutra, pular (otimização)
            }
            
            // Aplicar intensificador (lookback 1: token anterior)
            if (i > 0) {
                String prevToken = tokens[i - 1];
                Double multiplier = intensifiers.get(prevToken);
                if (multiplier != null) {
                    // Intensificador funciona corretamente para ambos os casos:
                    // Positivo: 1.0 * 1.5 = 1.5 (mais positivo)
                    // Negativo: -1.0 * 1.5 = -1.5 (mais negativo)
                    wordScore *= multiplier;
                }
            }
            
            // Aplicar negação (lookback window 2: i-1 e i-2)
            // Ordem: aplicar intensificador primeiro, depois negação
            boolean isNegated = false;
            if (i > 0 && negators.contains(tokens[i - 1])) {
                isNegated = true;
            } else if (i > 1 && negators.contains(tokens[i - 2])) {
                isNegated = true;
            }
            
            if (isNegated) {
                // Lógica VADER: negação não apenas inverte, mas também atenua
                // "good" (1.0) -> "not good" (-0.5)
                // "bad" (-1.0) -> "not bad" (0.5)
                // Isso captura melhor nuances como "não é ruim" (menos negativo)
                wordScore *= NEGATION_MULTIPLIER;
            }
            
            // Acumular diretamente (zero allocation)
            sum += wordScore;
        }
        
        // Se nenhuma palavra de sentimento foi encontrada, retornar neutro
        if (sum == 0.0) {
            return 0.0;
        }
        
        // Aplicar amplificação de pontuação
        if (exclamationCount > 0) {
            double amp = exclamationCount * EXCLAMATION_AMP;
            sum += (sum > 0) ? amp : -amp;
        }
        
        // Fórmula VADER: sum / sqrt(sum^2 + ALPHA)
        double sqrtValue = Math.sqrt(sum * sum + ALPHA);
        
        // Proteger contra divisão por zero e valores inválidos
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

