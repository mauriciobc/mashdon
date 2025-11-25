package org.joinmastodon.android.algorithm;

import org.joinmastodon.android.model.Status;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

public class QueryExpander {
    private final SynonymDatabase synonymDatabase;
    private final CoOccurrenceAnalyzer coOccurrenceAnalyzer;
    private final TextProcessor textProcessor;

    public QueryExpander(SynonymDatabase synonymDatabase) {
        this.synonymDatabase = synonymDatabase;
        this.coOccurrenceAnalyzer = new CoOccurrenceAnalyzer();
        this.textProcessor = new TextProcessor();
    }

    /**
     * Expande query com sinônimos no mesmo idioma (padrão).
     */
    public ExpandedQuery expand(String originalQuery, List<Status> corpus) {
        return expand(originalQuery, corpus, false);
    }

    /**
     * Expande query com sinônimos.
     * 
     * @param originalQuery Query original
     * @param corpus Corpus de posts para análise de co-ocorrência (opcional)
     * @param crossLanguage Se true, inclui sinônimos de outros idiomas também
     */
    public ExpandedQuery expand(String originalQuery, List<Status> corpus, boolean crossLanguage) {
        ExpandedQuery result = new ExpandedQuery();
        result.originalQuery = originalQuery;
        
        // 1. Detectar idioma da query
        String detectedLanguage = detectQueryLanguage(originalQuery);
        
        // 2. Analyze corpus for co-occurrence if provided
        if (corpus != null && !corpus.isEmpty()) {
            coOccurrenceAnalyzer.analyze(corpus);
        }

        // 3. Process query terms
        String[] terms = originalQuery.toLowerCase().split("\\s+");
        
        for (String term : terms) {
            // Clean term
            String cleanTerm = term.replaceAll("[^a-zA-Z0-9áàâãéêíóôõúçñäöüß]", "");
            if (cleanTerm.isEmpty()) continue;

            // 4. Get Synonyms no idioma detectado
            Set<String> syns = synonymDatabase.getSynonyms(cleanTerm, detectedLanguage);
            if (syns != null && !syns.isEmpty()) {
                result.synonyms.addAll(syns);
            }

            // 5. Cross-language expansion (se habilitado)
            if (crossLanguage && detectedLanguage != null) {
                // Tentar outros idiomas como fallback
                String[] fallbackLanguages = getFallbackLanguages(detectedLanguage);
                for (String lang : fallbackLanguages) {
                    Set<String> crossSyns = synonymDatabase.getSynonyms(cleanTerm, lang);
                    if (crossSyns != null && !crossSyns.isEmpty()) {
                        result.synonyms.addAll(crossSyns);
                    }
                }
            }

            // 6. Get Related Terms (Co-occurrence)
            if (corpus != null) {
                Set<String> related = coOccurrenceAnalyzer.getRelatedTerms(cleanTerm, 5);
                if (related != null) {
                    result.relatedTerms.addAll(related);
                }
            }
        }

        return result;
    }

    /**
     * Detecta idioma da query usando heurística.
     */
    private String detectQueryLanguage(String query) {
        if (query == null || query.isEmpty()) {
            return null;
        }

        // Contar caracteres específicos de cada idioma
        int portugueseChars = countMatches(query, "[áàâãéêíóôõúçñ]");
        int germanChars = countMatches(query, "[äöüß]");
        
        // Contar palavras comuns
        int portugueseWords = countMatches(query.toLowerCase(), 
            "\\b(gato|cachorro|feliz|triste|comida|livro|música|arte|jogo|notícias|tecnologia|código)\\b");
        int englishWords = countMatches(query.toLowerCase(),
            "\\b(cat|dog|happy|sad|food|book|music|art|game|news|tech|code)\\b");
        int germanWords = countMatches(query.toLowerCase(),
            "\\b(der|die|das|und|oder|ist|sind|katze|hund)\\b");

        // Decidir baseado em scores
        int ptScore = portugueseChars * 2 + portugueseWords;
        int deScore = germanChars * 2 + germanWords;
        int enScore = englishWords;

        if (ptScore > deScore && ptScore > enScore && ptScore > 0) {
            return "pt";
        } else if (deScore > enScore && deScore > 0) {
            return "de";
        } else if (enScore > 0) {
            return "en";
        }

        // Se não detectar, retornar null (usará detecção automática do SynonymDatabase)
        return null;
    }

    /**
     * Conta ocorrências de um padrão regex em uma string.
     */
    private int countMatches(String text, String pattern) {
        if (text == null || pattern == null) {
            return 0;
        }
        return text.split(pattern, -1).length - 1;
    }

    /**
     * Obtém lista de idiomas de fallback para cross-language expansion.
     */
    private String[] getFallbackLanguages(String primaryLanguage) {
        if (primaryLanguage == null) {
            return new String[]{"en", "de", "pt"};
        }
        
        switch (primaryLanguage) {
            case "pt":
                return new String[]{"en", "de"};
            case "en":
                return new String[]{"pt", "de"};
            case "de":
                return new String[]{"en", "pt"};
            default:
                return new String[]{"en", "pt", "de"};
        }
    }

    public static class ExpandedQuery {
        public String originalQuery;
        public Set<String> synonyms = new HashSet<>();
        public Set<String> relatedTerms = new HashSet<>();
        public Set<String> relatedHashtags = new HashSet<>();

        public List<String> getAllTerms() {
            Set<String> all = new HashSet<>();
            all.add(originalQuery);
            all.addAll(synonyms);
            all.addAll(relatedTerms);
            all.addAll(relatedHashtags);
            return new ArrayList<>(all);
        }
    }
}

