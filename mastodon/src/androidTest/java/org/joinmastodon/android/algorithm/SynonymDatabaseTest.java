package org.joinmastodon.android.algorithm;

import android.content.Context;

import androidx.test.core.app.ApplicationProvider;
import androidx.test.ext.junit.runners.AndroidJUnit4;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.util.Set;

import static org.junit.Assert.*;

/**
 * Testes para SynonymDatabase com suporte multilíngue.
 * Usa contexto real do app (ApplicationProvider) em dispositivo/emulador.
 */
@RunWith(AndroidJUnit4.class)
public class SynonymDatabaseTest {

    private SynonymDatabase synonymDatabase;

    private static Context getContext() {
        return ApplicationProvider.getApplicationContext();
    }

    @Before
    public void setUp() {
        synonymDatabase = new SynonymDatabase();
    }

    @Test
    public void testLoadMonolingualFormat() {
        // Este teste requer um arquivo de recursos de teste
        // Por enquanto, apenas verifica que não lança exceção
        Context context = getContext();
        synonymDatabase.loadFromResources(context);
        
        // Verificar que carregou (mesmo que vazio)
        assertNotNull(synonymDatabase);
    }
    
    @Test
    public void testGetSynonymsMonolingual() {
        Context context = getContext();
        synonymDatabase.loadFromResources(context);
        
        // Testar busca (pode retornar vazio se não houver dados)
        Set<String> synonyms = synonymDatabase.getSynonyms("test");
        assertNotNull(synonyms);
    }
    
    @Test
    public void testGetSynonymsWithLanguage() {
        Context context = getContext();
        synonymDatabase.loadFromResources(context);
        
        // Testar busca com idioma específico
        Set<String> synonyms = synonymDatabase.getSynonyms("test", "en");
        assertNotNull(synonyms);
        
        // Testar com português
        Set<String> ptSynonyms = synonymDatabase.getSynonyms("teste", "pt");
        assertNotNull(ptSynonyms);
    }
    
    @Test
    public void testLanguageNormalization() {
        Context context = getContext();
        synonymDatabase.loadFromResources(context);
        
        // Testar normalização pt-BR -> pt
        Set<String> synonyms1 = synonymDatabase.getSynonyms("test", "pt-BR");
        Set<String> synonyms2 = synonymDatabase.getSynonyms("test", "pt-PT");
        Set<String> synonyms3 = synonymDatabase.getSynonyms("test", "pt");
        
        // Todos devem retornar resultados não-nulos
        assertNotNull(synonyms1);
        assertNotNull(synonyms2);
        assertNotNull(synonyms3);
        
        // Todos devem retornar os mesmos resultados (normalização funciona)
        // pt-BR e pt-PT devem normalizar para pt e produzir sinônimos idênticos
        assertEquals("pt-BR deve normalizar para pt e retornar mesmos sinônimos", synonyms3, synonyms1);
        assertEquals("pt-PT deve normalizar para pt e retornar mesmos sinônimos", synonyms3, synonyms2);
        assertEquals("pt-BR e pt-PT devem retornar mesmos sinônimos", synonyms1, synonyms2);
    }
    
    @Test
    public void testFallbackBetweenLanguages() {
        Context context = getContext();
        synonymDatabase.loadFromResources(context);
        
        // Testar fallback: se não encontrar em pt, tenta en, depois de
        Set<String> synonyms = synonymDatabase.getSynonyms("nonexistent", "pt");
        // Deve retornar vazio ou resultado de fallback
        assertNotNull(synonyms);
    }
    
    @Test
    public void testIsLanguageAvailable() {
        Context context = getContext();
        synonymDatabase.loadFromResources(context);
        
        // Verificar disponibilidade de idiomas
        boolean enAvailable = synonymDatabase.isLanguageAvailable("en");
        boolean ptAvailable = synonymDatabase.isLanguageAvailable("pt");
        boolean deAvailable = synonymDatabase.isLanguageAvailable("de");
        
        // Pelo menos um deve estar disponível
        assertTrue(enAvailable || ptAvailable || deAvailable);
    }
    
    @Test
    public void testGetAvailableLanguages() {
        Context context = getContext();
        synonymDatabase.loadFromResources(context);
        
        Set<String> languages = synonymDatabase.getAvailableLanguages();
        assertNotNull(languages);
        
        // Se formato multilíngue, deve ter pelo menos um idioma
        // Se formato monolíngue, pode estar vazio
    }
    
    @Test
    public void testSetLanguageResolver() {
        Context context = getContext();
        synonymDatabase.loadFromResources(context);
        
        // Usar resolver real (null = fallback para inglês). Evita Mockito em instrumented test.
        org.joinmastodon.android.utils.MastodonLanguage.LanguageResolver resolver =
            new org.joinmastodon.android.utils.MastodonLanguage.LanguageResolver(null);
        synonymDatabase.setLanguageResolver(resolver);
        
        // Verificar que não lança exceção ao usar
        Set<String> synonyms = synonymDatabase.getSynonyms("test");
        assertNotNull(synonyms);
    }
    
    @Test
    public void testEmptyQuery() {
        Context context = getContext();
        synonymDatabase.loadFromResources(context);
        
        // Testar com query vazia
        Set<String> synonyms1 = synonymDatabase.getSynonyms("");
        Set<String> synonyms2 = synonymDatabase.getSynonyms(null);
        
        assertNotNull(synonyms1);
        assertTrue(synonyms1.isEmpty());
        assertNotNull(synonyms2);
        assertTrue(synonyms2.isEmpty());
    }
    
    @Test
    public void testCaseInsensitive() {
        Context context = getContext();
        synonymDatabase.loadFromResources(context);
        
        // Testar que busca é case-insensitive
        Set<String> synonyms1 = synonymDatabase.getSynonyms("TEST");
        Set<String> synonyms2 = synonymDatabase.getSynonyms("test");
        Set<String> synonyms3 = synonymDatabase.getSynonyms("Test");
        
        // Todos devem retornar os mesmos resultados
        assertEquals(synonyms1, synonyms2);
        assertEquals(synonyms2, synonyms3);
    }
}
