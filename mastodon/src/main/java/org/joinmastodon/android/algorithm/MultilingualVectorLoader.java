package org.joinmastodon.android.algorithm;

import android.content.Context;
import android.util.Log;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.zip.GZIPInputStream;

/**
 * Loads and manages multilingual word vectors from MUSE-aligned FastText files.
 * 
 * Features:
 * - Lazy loading: Only loads languages when first requested
 * - Cross-lingual support: Vectors are aligned in shared space via MUSE
 * - Memory efficient: Keeps only top 50K words per language
 * - Thread-safe: Can be used from multiple threads
 * 
 * Asset format: assets/fasttext/wiki.multi.{lang}.50k.vec.gz
 * Vector format: Each line is "word f1 f2 f3 ... f300"
 */
public class MultilingualVectorLoader {
    private static final String TAG = "MultilingualVectorLoader";
    private static final String ASSET_PREFIX = "fasttext/wiki.multi.";
    private static final String ASSET_SUFFIX = ".50k.vec.gz";
    private static final int VECTOR_DIM = 300; // MUSE-aligned vectors are 300-dimensional

    // Singleton instance
    private static volatile MultilingualVectorLoader instance;
    private static final Object INIT_LOCK = new Object();

    // Loaded vectors per language: lang -> (word -> vector)
    private final Map<String, Map<String, float[]>> languageVectors = new ConcurrentHashMap<>();

    // Loading state tracking
    private final Map<String, AtomicBoolean> loadingState = new ConcurrentHashMap<>();
    private final Set<String> failedLanguages = ConcurrentHashMap.newKeySet();

    // Languages bundled in the APK
    private static final Set<String> BUNDLED_LANGUAGES = Set.of("en", "pt", "es");

    // Languages that could be downloaded (future feature)
    private static final Set<String> DOWNLOADABLE_LANGUAGES = Set.of("de", "fr", "ja", "zh", "ko", "ru");

    // Background executor for loading
    private final ExecutorService loadExecutor = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "VectorLoader");
        t.setPriority(Thread.MIN_PRIORITY);
        return t;
    });

    // Context for asset loading
    private Context appContext;

    private MultilingualVectorLoader() {
    }

    public static MultilingualVectorLoader getInstance() {
        if (instance == null) {
            synchronized (INIT_LOCK) {
                if (instance == null) {
                    instance = new MultilingualVectorLoader();
                }
            }
        }
        return instance;
    }

    /**
     * Initializes the loader with application context.
     * Must be called before using the loader.
     */
    public void init(Context context) {
        if (this.appContext == null) {
            this.appContext = context.getApplicationContext();
        }
    }

    /**
     * Preloads the default language (English) in background.
     * Call this early in app lifecycle.
     */
    public void preloadDefault() {
        preloadLanguage("en");
    }

    /**
     * Preloads a specific language in background.
     */
    public void preloadLanguage(String language) {
        if (appContext == null) {
            Log.w(TAG, "Cannot preload: context not initialized");
            return;
        }

        String lang = normalizeLanguage(language);
        if (languageVectors.containsKey(lang) || failedLanguages.contains(lang)) {
            return; // Already loaded or failed
        }

        AtomicBoolean isLoading = loadingState.computeIfAbsent(lang, k -> new AtomicBoolean(false));
        if (!isLoading.compareAndSet(false, true)) {
            return; // Already loading
        }

        loadExecutor.submit(() -> {
            try {
                loadLanguageBlocking(lang);
            } finally {
                isLoading.set(false);
            }
        });
    }

    /**
     * Gets the vector for a word in a specific language.
     * 
     * @param word     The word to look up
     * @param language The language code (e.g., "en", "pt")
     * @return The word vector, or null if not found
     */
    public float[] getVector(String word, String language) {
        if (word == null || word.isEmpty())
            return null;

        String lang = normalizeLanguage(language);

        // Ensure language is loaded
        ensureLanguageLoaded(lang);

        Map<String, float[]> vectors = languageVectors.get(lang);
        if (vectors == null) {
            // Fallback to English if language failed to load
            if (!"en".equals(lang)) {
                ensureLanguageLoaded("en");
                vectors = languageVectors.get("en");
            }
            if (vectors == null)
                return null;
        }

        return vectors.get(word.toLowerCase());
    }

    /**
     * Checks if any language vectors are loaded and ready.
     */
    public boolean isReady() {
        return !languageVectors.isEmpty();
    }

    /**
     * Checks if a specific language is loaded.
     */
    public boolean isLanguageLoaded(String language) {
        return languageVectors.containsKey(normalizeLanguage(language));
    }

    /**
     * Gets the vector dimension (300 for MUSE).
     */
    public int getVectorDimension() {
        return VECTOR_DIM;
    }

    /**
     * Computes cosine similarity between two vectors.
     * Assumes vectors are from MUSE-aligned space.
     */
    public float cosineSimilarity(float[] v1, float[] v2) {
        if (v1 == null || v2 == null || v1.length != v2.length)
            return 0f;

        float dot = 0f;
        float norm1 = 0f;
        float norm2 = 0f;

        for (int i = 0; i < v1.length; i++) {
            dot += v1[i] * v2[i];
            norm1 += v1[i] * v1[i];
            norm2 += v2[i] * v2[i];
        }

        float denom = (float) (Math.sqrt(norm1) * Math.sqrt(norm2));
        return denom > 0 ? dot / denom : 0f;
    }

    /**
     * Gets statistics about loaded languages.
     */
    public String getStats() {
        StringBuilder sb = new StringBuilder();
        sb.append("Loaded languages: ");
        for (Map.Entry<String, Map<String, float[]>> entry : languageVectors.entrySet()) {
            sb.append(entry.getKey()).append("(").append(entry.getValue().size()).append(" words) ");
        }
        if (languageVectors.isEmpty()) {
            sb.append("none");
        }
        return sb.toString();
    }

    // --- Private methods ---

    private void ensureLanguageLoaded(String lang) {
        if (languageVectors.containsKey(lang) || failedLanguages.contains(lang)) {
            return;
        }

        if (!BUNDLED_LANGUAGES.contains(lang)) {
            // Not bundled, fall back to English
            ensureLanguageLoaded("en");
            return;
        }

        // Try to load synchronously if not already loading
        AtomicBoolean isLoading = loadingState.computeIfAbsent(lang, k -> new AtomicBoolean(false));
        if (isLoading.compareAndSet(false, true)) {
            try {
                loadLanguageBlocking(lang);
            } finally {
                isLoading.set(false);
            }
        } else {
            // Wait briefly for loading to complete
            try {
                Thread.sleep(100);
            } catch (InterruptedException ignored) {
            }
        }
    }

    private void loadLanguageBlocking(String lang) {
        if (appContext == null) {
            Log.e(TAG, "Cannot load language: context not initialized");
            failedLanguages.add(lang);
            return;
        }

        String assetPath = ASSET_PREFIX + lang + ASSET_SUFFIX;
        long startTime = System.currentTimeMillis();

        try {
            Map<String, float[]> vectors = new HashMap<>();

            try (InputStream is = appContext.getAssets().open(assetPath);
                    GZIPInputStream gis = new GZIPInputStream(is);
                    BufferedReader reader = new BufferedReader(new InputStreamReader(gis, "UTF-8"))) {

                String line;
                int lineCount = 0;

                while ((line = reader.readLine()) != null) {
                    lineCount++;

                    // Skip header line if present (first line might be "2000000 300")
                    if (lineCount == 1 && line.split(" ").length == 2) {
                        continue;
                    }

                    // Parse "word f1 f2 f3 ... f300"
                    int firstSpace = line.indexOf(' ');
                    if (firstSpace < 0)
                        continue;

                    String word = line.substring(0, firstSpace).toLowerCase();
                    String[] parts = line.substring(firstSpace + 1).split(" ");

                    if (parts.length != VECTOR_DIM) {
                        // Log.w(TAG, "Skipping line with wrong dimension: " + parts.length);
                        continue;
                    }

                    float[] vec = new float[VECTOR_DIM];
                    try {
                        for (int i = 0; i < VECTOR_DIM; i++) {
                            vec[i] = Float.parseFloat(parts[i]);
                        }
                        vectors.put(word, vec);
                    } catch (NumberFormatException e) {
                        // Skip malformed lines
                    }
                }
            }

            languageVectors.put(lang, vectors);
            long elapsed = System.currentTimeMillis() - startTime;
            Log.i(TAG, String.format("Loaded %s: %d vectors in %dms", lang, vectors.size(), elapsed));

        } catch (Exception e) {
            Log.e(TAG, "Failed to load language vectors: " + lang, e);
            failedLanguages.add(lang);
        }
    }

    private String normalizeLanguage(String lang) {
        if (lang == null)
            return "en";
        lang = lang.toLowerCase().trim();
        if (lang.contains("-")) {
            return lang.split("-")[0];
        }
        if (lang.contains("_")) {
            return lang.split("_")[0];
        }
        return lang;
    }

    /**
     * Clears all loaded vectors (for testing or memory pressure).
     */
    public void clear() {
        languageVectors.clear();
        failedLanguages.clear();
    }
}
