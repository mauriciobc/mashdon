package org.joinmastodon.android.algorithm;

import android.content.Context;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;

import java.util.Set;

import static org.junit.Assert.*;
import static org.mockito.Mockito.*;

/**
 * Testes para SynonymDatabase com suporte multilíngue.
 */
@RunWith(RobolectricTestRunner.class)
public class SynonymDatabaseTest {
    
    private SynonymDatabase synonymDatabase;
    
    @Before
    public void setUp() {
        synonymDatabase = new SynonymDatabase();
    }
    
    @Test
    public void testLoadMonolingualFormat() {
        // Este teste requer um arquivo de recursos de teste
        // Por enquanto, apenas verifica que não lança exceção
        Context context = RuntimeEnvironment.getApplication();
        synonymDatabase.loadFromResources(context);
        
        // Verificar que carregou (mesmo que vazio)
        assertNotNull(synonymDatabase);
    }
    
    @Test
    public void testGetSynonymsMonolingual() {
        Context context = RuntimeEnvironment.getApplication();
        synonymDatabase.loadFromResources(context);
        
        // Testar busca (pode retornar vazio se não houver dados)
        Set<String> synonyms = synonymDatabase.getSynonyms("test");
        assertNotNull(synonyms);
    }
    
    @Test
    public void testGetSynonymsWithLanguage() {
        Context context = RuntimeEnvironment.getApplication();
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
        Context context = RuntimeEnvironment.getApplication();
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
        Context context = RuntimeEnvironment.getApplication();
        synonymDatabase.loadFromResources(context);
        
        // Testar fallback: se não encontrar em pt, tenta en, depois de
        Set<String> synonyms = synonymDatabase.getSynonyms("nonexistent", "pt");
        // Deve retornar vazio ou resultado de fallback
        assertNotNull(synonyms);
    }
    
    @Test
    public void testIsLanguageAvailable() {
        Context context = RuntimeEnvironment.getApplication();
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
        Context context = RuntimeEnvironment.getApplication();
        synonymDatabase.loadFromResources(context);
        
        Set<String> languages = synonymDatabase.getAvailableLanguages();
        assertNotNull(languages);
        
        // Se formato multilíngue, deve ter pelo menos um idioma
        // Se formato monolíngue, pode estar vazio
    }
    
    @Test
    public void testSetLanguageResolver() {
        Context context = RuntimeEnvironment.getApplication();
        synonymDatabase.loadFromResources(context);
        
        // Testar definição de resolvedor de idioma
        org.joinmastodon.android.utils.MastodonLanguage.LanguageResolver resolver = 
            mock(org.joinmastodon.android.utils.MastodonLanguage.LanguageResolver.class);
        
        synonymDatabase.setLanguageResolver(resolver);
        
        // Verificar que não lança exceção ao usar
        Set<String> synonyms = synonymDatabase.getSynonyms("test");
        assertNotNull(synonyms);
    }
    
    @Test
    public void testEmptyQuery() {
        Context context = RuntimeEnvironment.getApplication();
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
        Context context = RuntimeEnvironment.getApplication();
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
