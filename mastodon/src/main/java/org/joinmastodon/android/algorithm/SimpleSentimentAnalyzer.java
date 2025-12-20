package org.joinmastodon.android.algorithm;

import android.content.Context;
import android.util.Log;

import com.google.gson.stream.JsonReader;
import org.joinmastodon.android.R;
import org.joinmastodon.android.model.Status;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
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
 * - Acumulador primitivo (reduz alocações em loop)
 * - Lookups diretos em vez de listas intermediárias
 * - Validações robustas contra NaN/Infinite
 */
public class SimpleSentimentAnalyzer {
    private static final String TAG = "SimpleSentimentAnalyzer";

    // Robust logging wrapper for JUnit/Android compatibility
    private static class Logger {
        static void i(String tag, String msg) {
            try {
                Log.i(tag, msg);
            } catch (Throwable e) {
                System.out.println("[" + tag + "] INFO: " + msg);
            }
        }

        static void d(String tag, String msg) {
            try {
                Log.d(tag, msg);
            } catch (Throwable e) {
                System.out.println("[" + tag + "] DEBUG: " + msg);
            }
        }

        static void w(String tag, String msg) {
            try {
                Log.w(tag, msg);
            } catch (Throwable e) {
                System.out.println("[" + tag + "] WARN: " + msg);
            }
        }

        static void e(String tag, String msg) {
            try {
                Log.e(tag, msg);
            } catch (Throwable e) {
                System.err.println("[" + tag + "] ERROR: " + msg);
            }
        }

        static void e(String tag, String msg, Throwable tr) {
            try {
                Log.e(tag, msg, tr);
            } catch (Throwable e) {
                System.err.println("[" + tag + "] ERROR: " + msg + " - " + tr.getMessage());
                tr.printStackTrace();
            }
        }
    }

    private static final Pattern SPLIT_PATTERN = Pattern.compile("\\s+");
    private static final int MIN_WORD_LENGTH = 1;

    // Constantes VADER (Seção 6.1 do Deep Dive)
    private static final double ALPHA = 15.0;
    private static final double EXCLAMATION_AMP = 0.292;
    private static final int MAX_PUNCTUATION = 4;
    private static final double ALL_CAPS_BOOST = 0.733;
    private static final double DEFAULT_NEGATION_FACTOR = 0.74;

    // Multiplicador de negação VADER: inverte e atenua o sentimento
    // "good" (1.0) -> "not good" (-0.5), "bad" (-1.0) -> "not bad" (0.5)
    private static final double NEGATION_MULTIPLIER = -0.5;

    // Classe interna para evitar lookups aninhados em Maps
    // Imutável após construção para garantir thread-safety
    private static class LanguageDict {
        final Map<String, Double> lexicon; // palavras -> peso (-4 a +4)
        final Map<String, Double> emojis; // emojis -> peso
        final Map<String, Double> boosters; // intensificadores (aditivo VADER)
        final Map<String, Double> negators; // negadores com fator (default 0.74)
        final Set<String> contrast; // tokens de contraste

        LanguageDict(Map<String, Double> lexicon,
                Map<String, Double> emojis,
                Map<String, Double> boosters,
                Map<String, Double> negators,
                Set<String> contrast) {
            this.lexicon = Collections.unmodifiableMap(lexicon);
            this.emojis = Collections.unmodifiableMap(emojis);
            this.boosters = Collections.unmodifiableMap(boosters);
            this.negators = Collections.unmodifiableMap(negators);
            this.contrast = Collections.unmodifiableSet(contrast);
        }
        
        // Construtor legado para compatibilidade durante refatoração se necessário, 
        // mas idealmente vamos migrar tudo para o novo formato.
        // Vou remover o construtor antigo pois vamos alterar o parsing.
    }

    // SINGLETON PATTERN: Static instance and dictionaries shared across app
    private static volatile SimpleSentimentAnalyzer instance = null;
    private static final Object LOCK = new Object();

    // Dicionários por idioma: language -> LanguageDict (Thread-safe, shared)
    private final Map<String, LanguageDict> dictionaries;
    private volatile boolean isLoaded = false;
    private final ExecutorService loadExecutor;
    private final TextProcessor textProcessor;

    /**
     * Constructor for dependency injection.
     */
    public SimpleSentimentAnalyzer(TextProcessor textProcessor, ExecutorService loadExecutor) {
        this.textProcessor = textProcessor;
        this.loadExecutor = loadExecutor;
        this.dictionaries = new ConcurrentHashMap<>();
    }

    /**
     * Package-private constructor for singleton pattern and testing.
     * Use common fixed-size pool for shared instances.
     */
    SimpleSentimentAnalyzer(TextProcessor textProcessor) {
        this(textProcessor, SharedExecutors.getLoaderExecutor());
    }

    /**
     * Default constructor for singleton instance.
     */
    public SimpleSentimentAnalyzer() {
        this(new TextProcessor());
    }

    /**
     * Shared executors to avoid thread proliferation in singleton usage.
     */
    private static class SharedExecutors {
        private static volatile ExecutorService loaderExecutor;

        static ExecutorService getLoaderExecutor() {
            if (loaderExecutor == null) {
                synchronized (SharedExecutors.class) {
                    if (loaderExecutor == null) {
                        loaderExecutor = Executors.newSingleThreadExecutor(r -> {
                            Thread t = new Thread(r, "SentimentAnalyzerLoader");
                            t.setPriority(Thread.MIN_PRIORITY);
                            return t;
                        });
                    }
                }
            }
            return loaderExecutor;
        }
    }

    /**
     * Get the singleton instance of SimpleSentimentAnalyzer.
     * Thread-safe lazy initialization.
     */
    public static SimpleSentimentAnalyzer getInstance() {
        if (instance == null) {
            synchronized (LOCK) {
                if (instance == null) {
                    instance = new SimpleSentimentAnalyzer();
                }
            }
        }
        return instance;
    }

    /**
     * Carrega dicionários de palavras positivas/negativas do arquivo de recursos.
     * Método principal para uso em produção Android.
     */
    public void loadFromResources(Context context) {
        if (isLoaded)
            return;

        // Load in background to avoid blocking UI thread
        loadExecutor.submit(() -> {
            if (isLoaded)
                return;

            synchronized (this) {
                if (isLoaded)
                    return; // Double-check after acquiring lock

                try {
                    int resourceId = R.raw.sentiment_words;
                    try (InputStream is = context.getResources().openRawResource(resourceId)) {
                        loadFromStream(is);
                    }
                } catch (Exception e) {
                    Log.e(TAG, "Error loading sentiment dictionaries from resources", e);
                }
            }
        });
    }

    /**
     * Carrega dicionários de um InputStream.
     * Método alternativo para testes e modularização (desacoplado de Android
     * Context).
     * Package-private for test access.
     */
    public synchronized void loadFromStream(InputStream inputStream) {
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

            isLoaded = !dictionaries.isEmpty();
            if (isLoaded) {
                Logger.i(TAG, "Loaded sentiment dictionaries for " + dictionaries.size() + " languages");
            } else {
                Logger.e(TAG, "FAILED to load sentiment dictionaries - dictionaries map is empty");
            }
        } catch (Throwable e) {
            Logger.e(TAG, "Error loading sentiment dictionaries from stream", e);
        }
    }

    private void parseLanguageObject(JsonReader reader, String languageCode) throws IOException {
        Map<String, Double> lexicon = new HashMap<>();
        Map<String, Double> emojis = new HashMap<>();
        Map<String, Double> boosters = new HashMap<>();
        Map<String, Double> negators = new HashMap<>();
        Set<String> contrast = new HashSet<>();

        reader.beginObject();
        while (reader.hasNext()) {
            String key = reader.nextName();
            switch (key) {
                // NOVO: Schema v2
                case "lexicon":
                    readWeightedMap(reader, lexicon);
                    break;
                case "emojis":
                    readWeightedMap(reader, emojis);
                    break;
                case "boosters":
                    readWeightedMap(reader, boosters);
                    break;

                // RETROCOMPAT: Schema v1
                case "positive":
                    readBinaryArrayAsLexicon(reader, lexicon, 1.0);
                    break;
                case "negative":
                    readBinaryArrayAsLexicon(reader, lexicon, -1.0);
                    break;
                case "intensifiers":
                    // Converter multiplicadores v1 para boosters aditivos v2
                    readIntensifiersAsBooters(reader, boosters);
                    break;

                // COMUM: Ambos schemas
                case "negators":
                    try {
                        if (reader.peek() == com.google.gson.stream.JsonToken.BEGIN_ARRAY) {
                            readStringArrayAsNegators(reader, negators, DEFAULT_NEGATION_FACTOR);
                        } else {
                            readWeightedMap(reader, negators);
                        }
                    } catch (IOException e) {
                         // Fallback se peek falhar ou estrutura inesperada
                         reader.skipValue();
                    }
                    break;
                case "contrast":
                    readStringArray(reader, contrast);
                    break;
                default:
                    reader.skipValue();
            }
        }
        reader.endObject();

        LanguageDict dict = new LanguageDict(lexicon, emojis, boosters, negators, contrast);
        dictionaries.put(languageCode, dict);
        Logger.d(TAG, "Loaded " + dict.lexicon.size() + " lexicon entries, " +
                dict.emojis.size() + " emojis, " +
                dict.boosters.size() + " boosters, " +
                dict.negators.size() + " negators, " +
                dict.contrast.size() + " contrast tokens for language: " + languageCode);
    }

    private void readWeightedMap(JsonReader reader, Map<String, Double> destination) throws IOException {
        reader.beginObject();
        while (reader.hasNext()) {
            String word = reader.nextName().toLowerCase();
            double value = reader.nextDouble();
            destination.put(word, value);
        }
        reader.endObject();
    }

    private void readBinaryArrayAsLexicon(JsonReader reader, Map<String, Double> destination, double weight) throws IOException {
        reader.beginArray();
        while (reader.hasNext()) {
            destination.put(reader.nextString().toLowerCase(), weight);
        }
        reader.endArray();
    }

    private void readIntensifiersAsBooters(JsonReader reader, Map<String, Double> destination) throws IOException {
        reader.beginObject();
        while (reader.hasNext()) {
            String word = reader.nextName().toLowerCase();
            double multiplier = reader.nextDouble();
            // VADER heuristic conversion: multiplier > 1 means boost (+0.293), < 1 means dampen (-0.293)
            // Just an approximation for retrocompatibility
            double boost = (multiplier > 1.0) ? 0.293 : -0.293;
            destination.put(word, boost);
        }
        reader.endObject();
    }

    private void readStringArrayAsNegators(JsonReader reader, Map<String, Double> destination, double factor) throws IOException {
        reader.beginArray();
        while (reader.hasNext()) {
            destination.put(reader.nextString().toLowerCase(), factor);
        }
        reader.endArray();
    }

    private void readStringArray(JsonReader reader, Set<String> destination) throws IOException {
        reader.beginArray();
        while (reader.hasNext()) {
            destination.add(reader.nextString().toLowerCase());
        }
        reader.endArray();
    }

    /**
     * Analisa sentimento de um Status.
     * Retorna score de -1.0 (negativo) a +1.0 (positivo).
     */
    public double analyzeSentiment(Status status) {
        if (status == null)
            return 0.0;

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
            Log.d(TAG, "No dictionary for " + lang + ", falling back to 'en'");
            dict = dictionaries.get("en"); // Fallback to English
        }
        if (dict == null) {
            Log.w(TAG, "No dictionary found for language: " + lang + " and no 'en' fallback available. Available: "
                    + dictionaries.keySet());
            return 0.0; // No dictionary available
        }

        // 1. Capturar sinais ANTES de normalizar
        boolean hasAllCaps = detectAllCapsWord(text);
        int exclamationCount = Math.min(countChar(text, '!'), MAX_PUNCTUATION);

        // 2. Extrair emojis ANTES de normalizar
        List<String> extractedEmojis = textProcessor.extractEmojis(text);

        // Normalize and tokenize text
        String normalized = textProcessor.normalizeText(text);
        if (normalized.isEmpty() && extractedEmojis.isEmpty())
            return 0.0;

        // Use Pattern compilado para split
        String[] tokens = SPLIT_PATTERN.split(normalized);

        double sum = 0.0;
        double contrastMultiplier = 1.0;

        // 3. Somar scores de emojis
        for (String emoji : extractedEmojis) {
            Double emojiScore = dict.emojis.get(emoji);
            if (emojiScore == null && emoji != null && !emoji.isEmpty()) {
                // Normalize variation selector mismatch:
                // - If text gives "❤" but lexicon stores "❤️", try appending FE0F
                // - If text gives "❤️" but lexicon stores "❤", try stripping FE0F
                if (emoji.indexOf('\uFE0F') < 0) {
                    emojiScore = dict.emojis.get(emoji + "\uFE0F");
                } else {
                    emojiScore = dict.emojis.get(emoji.replace("\uFE0F", ""));
                }
            }
            if (emojiScore != null) {
                sum += emojiScore;
            }
        }

        // 4. Loop principal com logica de contraste
        for (int i = 0; i < tokens.length; i++) {
            String token = tokens[i];
            if (token.length() <= MIN_WORD_LENGTH)
                continue;

            // Detectar contraste
            if (dict.contrast.contains(token)) {
                sum *= 0.5; // Atenuar o que veio antes
                contrastMultiplier = 1.5; // Amplificar o que vem depois
                continue;
            }

            // Obter score do lexicon
            Double wordScore = dict.lexicon.get(token);
            if (wordScore == null)
                continue;

            // Aplicar booster (aditivo VADER)
            if (i > 0) {
                Double boost = dict.boosters.get(tokens[i - 1]);
                if (boost != null) {
                    wordScore += (wordScore > 0) ? boost : -boost;
                }
            }

            // Aplicar negação (lookback window 2)
            Double negFactor = null;
            if (i > 0)
                negFactor = dict.negators.get(tokens[i - 1]);
            if (negFactor == null && i > 1)
                negFactor = dict.negators.get(tokens[i - 2]);

            if (negFactor != null) {
                // Lógica VADER: negação inverte e atenua
                wordScore *= -negFactor;
            }

            // Aplicar multiplicador de contraste
            wordScore *= contrastMultiplier;

            sum += wordScore;
        }

        // 5. Aplicar ALL CAPS boost
        if (hasAllCaps && Math.abs(sum) > 0.0) {
            sum += (sum > 0) ? ALL_CAPS_BOOST : -ALL_CAPS_BOOST;
        }

        // 6. Aplicar amplificação de pontuação
        if (exclamationCount > 0) {
            double amp = exclamationCount * EXCLAMATION_AMP;
            sum += (sum > 0) ? amp : -amp;
        }

        // 7. Fórmula VADER: sum / sqrt(sum^2 + ALPHA)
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

    private boolean detectAllCapsWord(String text) {
        if (text == null)
            return false;
        // Basic heuristic: find at least one token that is all caps and length > 1
        String[] tokens = SPLIT_PATTERN.split(text);
        for (String token : tokens) {
            if (token.length() > 1 && isAllCaps(token)) {
                return true;
            }
        }
        return false;
    }

    private boolean isAllCaps(String token) {
        boolean hasLetter = false;
        for (int i = 0; i < token.length(); i++) {
            char c = token.charAt(i);
            if (Character.isLetter(c)) {
                if (!Character.isUpperCase(c)) {
                    return false;
                }
                hasLetter = true;
            }
        }
        return hasLetter;
    }

    /**
     * Conta ocorrências de um caractere no texto.
     */
    private int countChar(String text, char c) {
        int count = 0;
        for (int i = 0; i < text.length(); i++) {
            if (text.charAt(i) == c)
                count++;
        }
        return count;
    }

    /**
     * Normaliza código de idioma (pt-BR, pt-PT -> pt).
     * Usa Locale API para parsing robusto com fallback manual.
     */
    private String normalizeLanguageCode(String language) {
        if (language == null || language.isEmpty()) {
            return "en"; // Default to English
        }

        try {
            // Use Locale API for proper language tag parsing
            String normalized = Locale.forLanguageTag(language).getLanguage();
            if (normalized != null && !normalized.isEmpty()) {
                return normalized;
            }
        } catch (Exception e) {
            // Fallback to manual parsing if Locale fails
            Log.d(TAG, "Locale parsing failed for: " + language + ", using fallback");
        }

        // Manual fallback for robustness
        String lower = language.toLowerCase();
        int hyphenIndex = lower.indexOf('-');
        return (hyphenIndex > 0) ? lower.substring(0, hyphenIndex) : lower;
    }

    /**
     * Verifica se um idioma está disponível.
     */
    public boolean isLanguageAvailable(String language) {
        if (!isLoaded)
            return false;
        return dictionaries.containsKey(normalizeLanguageCode(language));
    }

    /**
     * Obtém lista de idiomas disponíveis.
     */
    public Set<String> getAvailableLanguages() {
        return new HashSet<>(dictionaries.keySet());
    }
}
