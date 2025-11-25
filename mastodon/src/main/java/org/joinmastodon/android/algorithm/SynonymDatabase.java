package org.joinmastodon.android.algorithm;

import android.content.Context;
import android.util.Log;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.Map;
import java.util.Set;
import java.util.Collections;
import java.util.Locale;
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
 */
public class SynonymDatabase {
    private static final String TAG = "SynonymDatabase";
    
    // Estrutura multilíngue: language -> term -> synonyms
    private final Map<String, Map<String, Set<String>>> synonymsByLanguage = new HashMap<>();
    
    // Estrutura monolíngue legada (para compatibilidade)
    private final Map<String, Set<String>> synonyms = new HashMap<>();
    
    private boolean isLoaded = false;
    private boolean isMultilingualFormat = false;
    private final Set<String> loadedLanguages = new HashSet<>();
    
    // Resolver de idioma do Mastodon (opcional, pode ser null)
    private MastodonLanguage.LanguageResolver languageResolver = null;

    /**
     * Carrega dados de sinônimos do arquivo de recursos.
     * Detecta automaticamente formato monolíngue ou multilíngue.
     */
    public void loadFromResources(Context context) {
        if (isLoaded) return;
        
        try {
            int resourceId = context.getResources().getIdentifier("synonyms", "raw", context.getPackageName());
            if (resourceId == 0) {
                Log.w(TAG, "synonyms.json not found in resources");
                return;
            }

            InputStream is = context.getResources().openRawResource(resourceId);
            BufferedReader reader = new BufferedReader(new InputStreamReader(is));
            StringBuilder sb = new StringBuilder();
            String line;
            while ((line = reader.readLine()) != null) {
                sb.append(line);
            }
            
            JSONObject json = new JSONObject(sb.toString());
            
            // Detectar formato: multilíngue tem chaves de idioma (pt, en, de, etc)
            isMultilingualFormat = detectMultilingualFormat(json);
            
            if (isMultilingualFormat) {
                loadMultilingualFormat(json);
            } else {
                loadMonolingualFormat(json);
            }
            
            isLoaded = true;
            int totalEntries = isMultilingualFormat 
                ? synonymsByLanguage.values().stream().mapToInt(Map::size).sum()
                : synonyms.size();
            Log.i(TAG, "Loaded " + totalEntries + " synonym entries (" + 
                  (isMultilingualFormat ? "multilingual" : "monolingual") + " format)");
            
        } catch (Exception e) {
            Log.e(TAG, "Error loading synonyms", e);
        }
    }
    
    /**
     * Detecta se o JSON está no formato multilíngue.
     * Formato multilíngue tem chaves de idioma (pt, en, de, etc) no nível raiz.
     */
    private boolean detectMultilingualFormat(JSONObject json) {
        Iterator<String> keys = json.keys();
        boolean hasLanguageKeys = false;
        boolean hasDirectTerms = false;
        
        while (keys.hasNext()) {
            String key = keys.next();
            if (key.startsWith("_")) {
                continue; // Metadados
            }
            
            try {
                Object value = json.get(key);
                if (value instanceof JSONObject) {
                    // Se tem objetos JSON no nível raiz, provavelmente é multilíngue
                    hasLanguageKeys = true;
                } else if (value instanceof JSONArray) {
                    // Se tem arrays diretos, provavelmente é monolíngue
                    hasDirectTerms = true;
                }
            } catch (Exception e) {
                // Ignorar erros
            }
        }
        
        // Se tem chaves de idioma e não tem termos diretos, é multilíngue
        return hasLanguageKeys && !hasDirectTerms;
    }
    
    /**
     * Carrega formato monolíngue legado.
     */
    private void loadMonolingualFormat(JSONObject json) {
        Iterator<String> keys = json.keys();
        
        while (keys.hasNext()) {
            String term = keys.next();
            // Skip metadata fields (starting with _)
            if (term.startsWith("_")) {
                continue;
            }
            
            try {
                JSONArray synonymsArray = json.getJSONArray(term);
                Set<String> synonymSet = new HashSet<>();
                for (int i = 0; i < synonymsArray.length(); i++) {
                    synonymSet.add(synonymsArray.getString(i).toLowerCase());
                }
                synonyms.put(term.toLowerCase(), synonymSet);
                
                // Also add reverse mappings
                for (String syn : synonymSet) {
                    if (!synonyms.containsKey(syn)) {
                        synonyms.put(syn, new HashSet<>());
                    }
                    synonyms.get(syn).add(term.toLowerCase());
                    // And link synonyms to each other (basic transitivity)
                    for (String otherSyn : synonymSet) {
                        if (!syn.equals(otherSyn)) {
                            synonyms.get(syn).add(otherSyn);
                        }
                    }
                }
            } catch (Exception e) {
                Log.w(TAG, "Error processing term: " + term, e);
            }
        }
    }
    
    /**
     * Carrega formato multilíngue.
     */
    private void loadMultilingualFormat(JSONObject json) {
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
                
                // Inicializar mapa para este idioma
                Map<String, Set<String>> langSynonyms = new HashMap<>();
                synonymsByLanguage.put(language, langSynonyms);
                loadedLanguages.add(language);
                
                // Processar termos deste idioma
                Iterator<String> termKeys = langData.keys();
                while (termKeys.hasNext()) {
                    String term = termKeys.next();
                    JSONArray synonymsArray = langData.getJSONArray(term);
                    Set<String> synonymSet = new HashSet<>();
                    
                    for (int i = 0; i < synonymsArray.length(); i++) {
                        synonymSet.add(synonymsArray.getString(i).toLowerCase());
                    }
                    
                    langSynonyms.put(term.toLowerCase(), synonymSet);
                    
                    // Also add reverse mappings
                    for (String syn : synonymSet) {
                        if (!langSynonyms.containsKey(syn)) {
                            langSynonyms.put(syn, new HashSet<>());
                        }
                        langSynonyms.get(syn).add(term.toLowerCase());
                        // And link synonyms to each other (basic transitivity)
                        for (String otherSyn : synonymSet) {
                            if (!syn.equals(otherSyn)) {
                                langSynonyms.get(syn).add(otherSyn);
                            }
                        }
                    }
                }
                
                Log.d(TAG, "Loaded " + langSynonyms.size() + " terms for language: " + language);
            } catch (Exception e) {
                Log.w(TAG, "Error processing language: " + key, e);
            }
        }
    }
    
    /**
     * Carrega dados de um idioma específico (lazy loading).
     */
    public void loadLanguage(String language) {
        if (!isLoaded || !isMultilingualFormat) {
            return; // Só funciona em modo multilíngue
        }
        
        language = normalizeLanguageCode(language);
        if (loadedLanguages.contains(language)) {
            return; // Já carregado
        }
        
        // Para lazy loading, precisaríamos recarregar o JSON
        // Por enquanto, apenas marca como carregado se já existe
        if (synonymsByLanguage.containsKey(language)) {
            loadedLanguages.add(language);
        }
    }

    /**
     * Obtém sinônimos de um termo, com detecção automática de idioma.
     * Usa Locale.getDefault() como fallback.
     */
    public Set<String> getSynonyms(String term) {
        if (!isLoaded || term == null) return Collections.emptySet();
        
        if (isMultilingualFormat) {
            // Tentar detectar idioma do termo
            String detectedLang = detectLanguage(term);
            if (detectedLang == null) {
                // Usar idioma padrão do sistema
                detectedLang = getDefaultLanguage();
            }
            return getSynonyms(term, detectedLang);
        } else {
            // Formato monolíngue legado
            return synonyms.getOrDefault(term.toLowerCase(), Collections.emptySet());
        }
    }
    
    /**
     * Obtém sinônimos de um termo em um idioma específico.
     * Implementa fallback: pt → en → de
     */
    public Set<String> getSynonyms(String term, String language) {
        if (!isLoaded || term == null || language == null) {
            return Collections.emptySet();
        }
        
        if (!isMultilingualFormat) {
            // Formato monolíngue: ignorar parâmetro de idioma
            return synonyms.getOrDefault(term.toLowerCase(), Collections.emptySet());
        }
        
        language = normalizeLanguageCode(language);
        term = term.toLowerCase();
        
        // Tentar idioma solicitado
        Map<String, Set<String>> langSynonyms = synonymsByLanguage.get(language);
        if (langSynonyms != null) {
            Set<String> result = langSynonyms.get(term);
            if (result != null && !result.isEmpty()) {
                return result;
            }
        }
        
        // Fallback: pt → en → de
        if (!language.equals("en")) {
            langSynonyms = synonymsByLanguage.get("en");
            if (langSynonyms != null) {
                Set<String> result = langSynonyms.get(term);
                if (result != null && !result.isEmpty()) {
                    return result;
                }
            }
        }
        
        if (!language.equals("de") && !language.equals("en")) {
            langSynonyms = synonymsByLanguage.get("de");
            if (langSynonyms != null) {
                Set<String> result = langSynonyms.get(term);
                if (result != null && !result.isEmpty()) {
                    return result;
                }
            }
        }
        
        return Collections.emptySet();
    }
    
    /**
     * Detecta idioma de um termo usando heurística simples.
     * Retorna null se não conseguir detectar.
     */
    private String detectLanguage(String term) {
        if (term == null || term.isEmpty()) {
            return null;
        }
        
        // Heurística simples baseada em caracteres comuns
        // Português: acentos comuns (á, é, í, ó, ú, ã, õ, ç)
        if (term.matches(".*[áàâãéêíóôõúç].*")) {
            return "pt";
        }
        
        // Alemão: caracteres especiais (ä, ö, ü, ß)
        if (term.matches(".*[äöüß].*")) {
            return "de";
        }
        
        // Inglês: padrão mais comum, mas difícil de detectar
        // Por padrão, assumir inglês se não detectar outros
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
        // Tentar usar MastodonLanguage primeiro
        if (languageResolver != null) {
            try {
                MastodonLanguage mastodonLang = languageResolver.getDefault();
                if (mastodonLang != null && mastodonLang.languageTag != null) {
                    return normalizeLanguageCode(mastodonLang.languageTag);
                }
            } catch (Exception e) {
                Log.w(TAG, "Error getting MastodonLanguage default", e);
            }
        }
        
        // Fallback para Locale padrão
        String lang = Locale.getDefault().getLanguage();
        return normalizeLanguageCode(lang);
    }
    
    /**
     * Normaliza código de idioma (pt-BR, pt-PT → pt).
     */
    private String normalizeLanguageCode(String language) {
        if (language == null) {
            return "en"; // Fallback
        }
        
        language = language.toLowerCase();
        
        // Normalizar variantes de português
        if (language.startsWith("pt")) {
            return "pt";
        }
        
        // Retornar código base (en, de, es, etc)
        if (language.length() > 2 && language.contains("-")) {
            return language.substring(0, 2);
        }
        
        return language;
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

