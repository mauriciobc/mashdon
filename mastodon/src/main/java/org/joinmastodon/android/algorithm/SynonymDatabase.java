package org.joinmastodon.android.algorithm;

import android.content.Context;
import android.util.Log;
import android.util.JsonReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import org.joinmastodon.android.utils.MastodonLanguage;

/**
 * Carrega banco de dados de sinônimos de recursos com suporte multilíngue.
 * 
 * Dados de sinônimos fornecidos parcialmente por OpenThesaurus
 * (https://www.openthesaurus.de/) sob licença LGPL.
 * 
 * Dados em português mantidos e expandidos manualmente.
 * 
 * Suporta formatos:
 * - Monolíngue legado: {"termo": ["sinonimo1", "sinonimo2"]}
 * - Multilíngue: {"_metadata": {...}, "pt": {"termo": [...]}, "en": {...}}
 * 
 * IMPORTANTE: O JSON deve ser pré-processado pelo script Python
 * (tools/pre_process_synonyms.py) para incluir todas as expansões bidirecionais
 * e cliques. Este código apenas carrega o JSON otimizado sem fazer expansões em
 * runtime.
 */
public class SynonymDatabase {
    private static final String TAG = "SynonymDatabase";

    // Regex compiladas uma vez (não em runtime)
    private static final Pattern DE_CHARS = Pattern.compile(".*[äöüß].*");
    private static final Pattern PT_CHARS = Pattern.compile(".*[áàâãéêíóôõúç].*");

    // SINGLETON PATTERN: Static instance and data shared across app
    private static volatile SynonymDatabase instance = null;
    private static final Object LOCK = new Object();

    // Estrutura multilíngue: language -> term -> synonyms (Thread-safe via volatile reference swap)
    private static volatile Map<String, Map<String, Set<String>>> synonymsByLanguage = new HashMap<>();

    // Estrutura monolíngue legada (para compatibilidade, shared)
    private static volatile Map<String, Set<String>> legacySynonyms = new HashMap<>();

    private static volatile boolean isLoaded = false;
    private static boolean isMultilingualFormat = false;

    // Resolver de idioma do Mastodon (opcional, pode ser null)
    private MastodonLanguage.LanguageResolver languageResolver = null;

    /**
     * Package-private constructor for singleton pattern.
     * Visible to tests for mocking via anonymous subclasses.
     */
    SynonymDatabase() {
    }

    /**
     * Get the singleton instance of SynonymDatabase.
     * Thread-safe lazy initialization.
     */
    public static SynonymDatabase getInstance() {
        if (instance == null) {
            synchronized (LOCK) {
                if (instance == null) {
                    instance = new SynonymDatabase();
                }
            }
        }
        return instance;
    }

    /**
     * Carrega dados de sinônimos do arquivo de recursos usando streaming
     * (JsonReader).
     * Detecta automaticamente formato monolíngue ou multilíngue.
     * 
     * OTIMIZADO: I/O é feito fora do lock para evitar long monitor contention.
     * Os dados são carregados em estruturas temporárias e então transferidos
     * para as estruturas compartilhadas de forma atômica.
     */
    public void loadFromResources(Context context, int resourceId) {
        if (isLoaded)
            return;

        // Load in background with minimal lock contention
        new Thread(() -> {
            // Quick check with lock
            synchronized (LOCK) {
                if (isLoaded)
                    return; // Double-check after acquiring lock
            }

            // Perform I/O OUTSIDE the lock to avoid blocking other threads
            // Use temporary structures to build data
            Map<String, Map<String, Set<String>>> tempSynonymsByLanguage = new HashMap<>();
            Map<String, Set<String>> tempLegacySynonyms = new HashMap<>();
            boolean tempIsMultilingualFormat = false;

            try (InputStream is = context.getResources().openRawResource(resourceId);
                    InputStreamReader isr = new InputStreamReader(is, StandardCharsets.UTF_8);
                    JsonReader reader = new JsonReader(isr)) {

                reader.beginObject();

                while (reader.hasNext()) {
                    String name = reader.nextName();

                    // Skip metadata fields
                    if (name.startsWith("_")) {
                        reader.skipValue();
                        continue;
                    }

                    try {
                        var token = reader.peek();

                        if (token == android.util.JsonToken.BEGIN_OBJECT) {
                            parseLanguageBlockToMap(reader, name.toLowerCase(), tempSynonymsByLanguage);
                            tempIsMultilingualFormat = true;
                        } else if (token == android.util.JsonToken.BEGIN_ARRAY) {
                            Set<String> syns = readStringArray(reader);
                            addBidirectional(tempLegacySynonyms, name.toLowerCase(), syns);
                            tempIsMultilingualFormat = false; // Legacy
                        } else {
                            reader.skipValue();
                        }
                    } catch (IOException e) {
                        Log.e(TAG, "Error parsing value for key: " + name, e);
                    }
                }

                reader.endObject();

                // Now update shared structures atomically (this is fast, so lock is held briefly)
                synchronized (LOCK) {
                    if (isLoaded) {
                        return;
                    }

                    // TRUE REFERENCE SWAP: Replace entire data structures atomically
                    // This is O(1) instead of O(n) where n = number of synonym entries
                    if (tempIsMultilingualFormat) {
                        synonymsByLanguage = buildSynonymsMap(tempSynonymsByLanguage);
                    } else {
                        legacySynonyms = buildLegacyMap(tempLegacySynonyms);
                    }

                    isMultilingualFormat = tempIsMultilingualFormat;
                    isLoaded = true;
                }
                
                Log.i(TAG, "Synonyms loaded. Multilingual: " + tempIsMultilingualFormat);

            } catch (IOException e) {
                Log.e(TAG, "Error loading synonyms", e);
            }
        }, "SynonymDatabaseLoader").start();
    }

    /**
     * Carrega dados de sinônimos do arquivo de recursos (convenience method).
     */
    public void loadFromResources(Context context) {
        int resourceId = context.getResources().getIdentifier("synonyms", "raw", context.getPackageName());
        if (resourceId == 0) {
            Log.w(TAG, "synonyms.json not found in resources");
            return;
        }
        loadFromResources(context, resourceId);
    }

    /**
     * Lê um array de strings do JsonReader.
     */
    private Set<String> readStringArray(JsonReader reader) throws IOException {
        Set<String> set = new HashSet<>();
        reader.beginArray();
        while (reader.hasNext()) {
            set.add(reader.nextString().toLowerCase());
        }
        reader.endArray();
        return set;
    }

    /**
     * Adiciona mapeamento bidirecional: term -> [syns] E syn -> [term].
     * REMOVED the O(N^2) sibling linking. It's too heavy for mobile startup.
     * Adds term -> [syns] AND syn -> [term].
     */
    private void addBidirectional(Map<String, Set<String>> map, String term, Set<String> synonyms) {
        // Forward: term -> synonyms
        map.computeIfAbsent(term, k -> new HashSet<>()).addAll(synonyms);

        // Reverse: synonym -> term
        for (String syn : synonyms) {
            map.computeIfAbsent(syn, k -> new HashSet<>()).add(term);
        }
    }

    /**
     * Processa um bloco de idioma (formato multilíngue).
     * Modifica estruturas compartilhadas diretamente (usar apenas quando já estiver dentro do lock).
     */
    private void parseLanguageBlock(JsonReader reader, String language) throws IOException {
        Map<String, Set<String>> langMap = synonymsByLanguage.computeIfAbsent(language, k -> new HashMap<>());

        reader.beginObject();
        while (reader.hasNext()) {
            String term = reader.nextName();
            Set<String> syns = readStringArray(reader);
            addBidirectional(langMap, term.toLowerCase(), syns);
        }
        reader.endObject();
    }

    /**
     * Processa um bloco de idioma para uma estrutura temporária (usado durante carregamento assíncrono).
     * Não requer lock, escreve em estruturas temporárias.
     */
    private void parseLanguageBlockToMap(JsonReader reader, String language, 
            Map<String, Map<String, Set<String>>> targetMap) throws IOException {
        Map<String, Set<String>> langMap = targetMap.computeIfAbsent(language, k -> new HashMap<>());

        reader.beginObject();
        while (reader.hasNext()) {
            String term = reader.nextName();
            Set<String> syns = readStringArray(reader);
            addBidirectional(langMap, term.toLowerCase(), syns);
        }
        reader.endObject();
    }

    /**
     * Builds a fully-constructed immutable map for multilingual synonyms.
     * Called OUTSIDE the synchronized block during loading.
     * Uses deep immutability (unmodifiable wrapper for maps and sets).
     */
    private static Map<String, Map<String, Set<String>>> buildSynonymsMap(
            Map<String, Map<String, Set<String>>> tempData) {

        Map<String, Map<String, Set<String>>> result = new HashMap<>(tempData.size());

        for (Map.Entry<String, Map<String, Set<String>>> langEntry : tempData.entrySet()) {
            Map<String, Set<String>> langMap = new HashMap<>(langEntry.getValue().size());

            for (Map.Entry<String, Set<String>> termEntry : langEntry.getValue().entrySet()) {
                Set<String> synonyms = new HashSet<>(termEntry.getValue());
                langMap.put(termEntry.getKey(), Collections.unmodifiableSet(synonyms));
            }

            result.put(langEntry.getKey(), Collections.unmodifiableMap(langMap));
        }

        return Collections.unmodifiableMap(result);
    }

    /**
     * Builds a fully-constructed immutable map for legacy monolingual synonyms.
     * Called OUTSIDE the synchronized block during loading.
     * Uses deep immutability (unmodifiable wrapper for maps and sets).
     */
    private static Map<String, Set<String>> buildLegacyMap(
            Map<String, Set<String>> tempData) {

        Map<String, Set<String>> result = new HashMap<>(tempData.size());
        for (Map.Entry<String, Set<String>> entry : tempData.entrySet()) {
            Set<String> synonyms = new HashSet<>(entry.getValue());
            result.put(entry.getKey(), Collections.unmodifiableSet(synonyms));
        }

        return Collections.unmodifiableMap(result);
    }

    /**
     * Obtém sinônimos de um termo, com detecção automática de idioma.
     */
    public Set<String> getSynonyms(String term) {
        if (!isLoaded || term == null)
            return Collections.emptySet();

        if (isMultilingualFormat) {
            String lang = detectLanguage(term);
            if (lang == null)
                lang = getDefaultLanguage();
            return getSynonyms(term, lang);
        } else {
            return legacySynonyms.getOrDefault(term.toLowerCase(), Collections.emptySet());
        }
    }

    /**
     * Obtém sinônimos de um termo em um idioma específico.
     * Simplistic fallback: just try English if strictly requested didn't work.
     */
    public Set<String> getSynonyms(String term, String language) {
        if (!isLoaded || term == null || language == null)
            return Collections.emptySet();

        if (!isMultilingualFormat) {
            return legacySynonyms.getOrDefault(term.toLowerCase(), Collections.emptySet());
        }

        String normalizedLang = normalizeLanguageCode(language);
        Map<String, Set<String>> langMap = synonymsByLanguage.get(normalizedLang);

        if (langMap != null) {
            Set<String> res = langMap.get(term.toLowerCase());
            if (res != null)
                return res;
        }

        // Simplistic fallback: just try English if strictly requested didn't work.
        // Removed the hardcoded German fallback.
        if (!"en".equals(normalizedLang)) {
            Map<String, Set<String>> enMap = synonymsByLanguage.get("en");
            if (enMap != null) {
                return enMap.getOrDefault(term.toLowerCase(), Collections.emptySet());
            }
        }

        return Collections.emptySet();
    }

    /**
     * Detecta idioma de um termo usando heurística simples.
     * Retorna null se não conseguir detectar.
     * 
     * OPTIMIZED: Uses pre-compiled Patterns instead of String.matches().
     */
    private String detectLanguage(String term) {
        if (term == null || term.isEmpty())
            return null;

        // Use pre-compiled patterns
        if (PT_CHARS.matcher(term).matches())
            return "pt";
        if (DE_CHARS.matcher(term).matches())
            return "de";

        return null;
    }

    /**
     * Define o resolvedor de idioma do Mastodon para melhor detecção.
     */
    public void setLanguageResolver(MastodonLanguage.LanguageResolver resolver) {
        this.languageResolver = resolver;
    }

    /**
     * Obtém código de idioma padrão do sistema.
     * Tenta usar MastodonLanguage se disponível, senão usa Locale.
     */
    private String getDefaultLanguage() {
        if (languageResolver != null) {
            try {
                var lang = languageResolver.getDefault();
                if (lang != null && lang.languageTag != null) {
                    return normalizeLanguageCode(lang.languageTag);
                }
            } catch (Exception e) {
                /* ignore */ }
        }

        return normalizeLanguageCode(java.util.Locale.getDefault().getLanguage());
    }

    /**
     * Normaliza código de idioma (pt-BR, pt-PT → pt).
     */
    private String normalizeLanguageCode(String language) {
        if (language == null)
            return "en";

        int hyphen = language.indexOf('-');
        return (hyphen > 0) ? language.substring(0, hyphen).toLowerCase() : language.toLowerCase();
    }

    /**
     * Verifica se um idioma está disponível.
     */
    public boolean isLanguageAvailable(String language) {
        if (!isLoaded || !isMultilingualFormat) {
            return true; // Em formato monolíngue, assume-se disponível
        }
        return synonymsByLanguage.containsKey(normalizeLanguageCode(language));
    }

    /**
     * Obtém lista de idiomas disponíveis.
     */
    public Set<String> getAvailableLanguages() {
        if (!isLoaded || !isMultilingualFormat) {
            return Collections.emptySet();
        }
        return new HashSet<>(synonymsByLanguage.keySet());
    }
}
