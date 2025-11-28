# Guia de Testes para Análise de Sentimento

Este documento fornece um guia completo para testar as melhorias de análise de sentimento, garantindo compatibilidade multilíngue e validação das funcionalidades implementadas.

## Índice

1. [Estrutura de Testes](#estrutura-de-testes)
2. [Testes Unitários](#testes-unitários)
3. [Testes Multilíngues](#testes-multilíngues)
4. [Testes de Comparação](#testes-de-comparação)
5. [Testes de Benchmark](#testes-de-benchmark)
6. [Scripts de Teste](#scripts-de-teste)
7. [Validação de Resultados](#validação-de-resultados)

---

## 1. Estrutura de Testes

### 1.1 Organização de Arquivos

```
mastodon/src/
├── androidTest/java/org/joinmastodon/android/algorithm/
│   ├── SimpleSentimentAnalyzerTest.java          # Testes básicos
│   ├── SentimentAnalyzerMultilingualTest.java   # Testes multilíngues
│   └── SentimentAnalyzerComparisonTest.java     # Comparação com baseline
└── test/java/org/joinmastodon/android/algorithm/
    └── SentimentAnalyzerUnitTest.java            # Testes unitários (sem Android)
```

### 1.2 Dependências Necessárias

```gradle
// build.gradle (módulo mastodon)
dependencies {
    // Testes Android
    androidTestImplementation 'androidx.test.ext:junit:1.1.5'
    androidTestImplementation 'androidx.test:runner:1.5.2'
    androidTestImplementation 'androidx.test:rules:1.5.2'
    
    // Testes unitários
    testImplementation 'junit:junit:4.13.2'
    testImplementation 'org.mockito:mockito-core:5.1.1'
}
```

---

## 2. Testes Unitários

### 2.1 Teste Básico de Funcionalidade

**Arquivo:** `SimpleSentimentAnalyzerTest.java`

```java
package org.joinmastodon.android.algorithm;

import static org.junit.Assert.*;

import android.content.Context;
import android.content.res.Resources;

import androidx.test.core.app.ApplicationProvider;
import androidx.test.ext.junit.runners.AndroidJUnit4;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

@RunWith(AndroidJUnit4.class)
public class SimpleSentimentAnalyzerTest {
    
    private SimpleSentimentAnalyzer analyzer;
    private Context context;
    
    @Before
    public void setUp() {
        context = ApplicationProvider.getApplicationContext();
        analyzer = new SimpleSentimentAnalyzer();
        analyzer.loadFromResources(context);
    }
    
    @Test
    public void testPositiveSentiment() {
        double score = analyzer.analyzeSentiment("I love this product!", "en");
        assertTrue("Score should be positive", score > 0);
        assertTrue("Score should be in valid range", score <= 1.0);
    }
    
    @Test
    public void testNegativeSentiment() {
        double score = analyzer.analyzeSentiment("I hate this product", "en");
        assertTrue("Score should be negative", score < 0);
        assertTrue("Score should be in valid range", score >= -1.0);
    }
    
    @Test
    public void testNeutralSentiment() {
        double score = analyzer.analyzeSentiment("The weather is nice today", "en");
        // Pode ser próximo de zero ou ligeiramente positivo
        assertTrue("Score should be close to neutral", Math.abs(score) < 0.5);
    }
    
    @Test
    public void testEmptyText() {
        double score = analyzer.analyzeSentiment("", "en");
        assertEquals("Empty text should return 0.0", 0.0, score, 0.001);
    }
    
    @Test
    public void testNullText() {
        double score = analyzer.analyzeSentiment((String) null, "en");
        assertEquals("Null text should return 0.0", 0.0, score, 0.001);
    }
    
    @Test
    public void testScoreRange() {
        // Testa que scores sempre estão no range [-1.0, 1.0]
        String[] texts = {
            "I absolutely love this amazing wonderful fantastic product!!!",
            "I absolutely hate this terrible awful horrible product!!!",
            "This is a test",
            ""
        };
        
        for (String text : texts) {
            double score = analyzer.analyzeSentiment(text, "en");
            assertTrue("Score should be >= -1.0: " + score, score >= -1.0);
            assertTrue("Score should be <= 1.0: " + score, score <= 1.0);
        }
    }
}
```

### 2.2 Testes de Negação (Quando Implementado)

```java
@Test
public void testNegation_Portuguese() {
    // "não é bom" deve ser negativo
    double score1 = analyzer.analyzeSentiment("não é bom", "pt");
    assertTrue("Negated positive should be negative", score1 < 0);
    
    // "é bom" deve ser positivo
    double score2 = analyzer.analyzeSentiment("é bom", "pt");
    assertTrue("Positive should be positive", score2 > 0);
    
    // Score negado deve ser oposto
    assertTrue("Negated score should be opposite sign", 
               Math.signum(score1) != Math.signum(score2));
}

@Test
public void testNegation_English() {
    double score1 = analyzer.analyzeSentiment("not good", "en");
    double score2 = analyzer.analyzeSentiment("good", "en");
    
    assertTrue("Negated positive should be negative", score1 < 0);
    assertTrue("Positive should be positive", score2 > 0);
}

@Test
public void testNegation_German() {
    double score1 = analyzer.analyzeSentiment("nicht gut", "de");
    double score2 = analyzer.analyzeSentiment("gut", "de");
    
    assertTrue("Negated positive should be negative", score1 < 0);
    assertTrue("Positive should be positive", score2 > 0);
}
```

### 2.3 Testes de Intensificadores (Quando Implementado)

```java
@Test
public void testIntensifiers_Portuguese() {
    double score1 = analyzer.analyzeSentiment("bom", "pt");
    double score2 = analyzer.analyzeSentiment("muito bom", "pt");
    double score3 = analyzer.analyzeSentiment("extremamente bom", "pt");
    
    assertTrue("Intensified should be more positive", score2 > score1);
    assertTrue("Very intensified should be most positive", score3 > score2);
}

@Test
public void testIntensifiers_English() {
    double score1 = analyzer.analyzeSentiment("good", "en");
    double score2 = analyzer.analyzeSentiment("very good", "en");
    double score3 = analyzer.analyzeSentiment("extremely good", "en");
    
    assertTrue("Intensified should be more positive", score2 > score1);
    assertTrue("Very intensified should be most positive", score3 > score2);
}

@Test
public void testAttenuators() {
    // Atenuadores devem reduzir intensidade
    double score1 = analyzer.analyzeSentiment("bom", "pt");
    double score2 = analyzer.analyzeSentiment("pouco bom", "pt");
    
    assertTrue("Attenuated should be less positive", score2 < score1);
    assertTrue("But should still be positive", score2 > 0);
}
```

### 2.4 Testes de Pontuação (Quando Implementado)

```java
@Test
public void testPunctuationAmplification() {
    double score1 = analyzer.analyzeSentiment("ótimo", "pt");
    double score2 = analyzer.analyzeSentiment("ótimo!", "pt");
    double score3 = analyzer.analyzeSentiment("ótimo!!!", "pt");
    
    assertTrue("One exclamation should amplify", score2 > score1);
    assertTrue("Multiple exclamations should amplify more", score3 > score2);
}

@Test
public void testPunctuationCap() {
    // Máximo de 4 exclamações deve ser respeitado
    double score1 = analyzer.analyzeSentiment("ótimo!!!!", "pt");
    double score2 = analyzer.analyzeSentiment("ótimo!!!!!!!!", "pt");
    
    // Scores devem ser similares (cap em 4)
    assertTrue("Punctuation should be capped", 
               Math.abs(score1 - score2) < 0.1);
}
```

### 2.5 Testes de Capitalização (Quando Implementado)

```java
@Test
public void testCapitalization() {
    double score1 = analyzer.analyzeSentiment("ótimo", "pt");
    double score2 = analyzer.analyzeSentiment("ÓTIMO", "pt");
    
    assertTrue("Capitalized should be more intense", score2 > score1);
}

@Test
public void testMixedCase() {
    // Apenas palavras totalmente em maiúsculas devem ser amplificadas
    double score1 = analyzer.analyzeSentiment("Ótimo", "pt");
    double score2 = analyzer.analyzeSentiment("ÓTIMO", "pt");
    
    assertTrue("All caps should be more intense", score2 > score1);
}
```

---

## 3. Testes Multilíngues

### 3.1 Teste de Suporte a Múltiplos Idiomas

**Arquivo:** `SentimentAnalyzerMultilingualTest.java`

```java
package org.joinmastodon.android.algorithm;

import static org.junit.Assert.*;

import android.content.Context;

import androidx.test.core.app.ApplicationProvider;
import androidx.test.ext.junit.runners.AndroidJUnit4;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.util.Set;

@RunWith(AndroidJUnit4.class)
public class SentimentAnalyzerMultilingualTest {
    
    private SimpleSentimentAnalyzer analyzer;
    private Context context;
    
    @Before
    public void setUp() {
        context = ApplicationProvider.getApplicationContext();
        analyzer = new SimpleSentimentAnalyzer();
        analyzer.loadFromResources(context);
    }
    
    @Test
    public void testAvailableLanguages() {
        Set<String> languages = analyzer.getAvailableLanguages();
        
        assertTrue("Should support Portuguese", languages.contains("pt"));
        assertTrue("Should support English", languages.contains("en"));
        assertTrue("Should support German", languages.contains("de"));
        assertTrue("Should support Spanish", languages.contains("es"));
        assertTrue("Should support French", languages.contains("fr"));
        
        assertTrue("Should have at least 5 languages", languages.size() >= 5);
    }
    
    @Test
    public void testLanguageNormalization() {
        // pt-BR e pt-PT devem usar mesmo dicionário
        double score1 = analyzer.analyzeSentiment("bom", "pt-BR");
        double score2 = analyzer.analyzeSentiment("bom", "pt-PT");
        
        assertEquals("pt-BR and pt-PT should use same dictionary", 
                     score1, score2, 0.001);
    }
    
    @Test
    public void testFallbackToEnglish() {
        // Idioma não suportado deve usar inglês
        double score1 = analyzer.analyzeSentiment("good", "en");
        double score2 = analyzer.analyzeSentiment("good", "ja"); // Japonês não suportado
        
        assertEquals("Unsupported language should fallback to English", 
                     score1, score2, 0.001);
    }
    
    @Test
    public void testMultilingualPositiveSentiment() {
        // Testa sentimento positivo em cada idioma
        double ptScore = analyzer.analyzeSentiment("ótimo excelente", "pt");
        double enScore = analyzer.analyzeSentiment("great excellent", "en");
        double deScore = analyzer.analyzeSentiment("großartig ausgezeichnet", "de");
        double esScore = analyzer.analyzeSentiment("genial excelente", "es");
        double frScore = analyzer.analyzeSentiment("génial excellent", "fr");
        
        assertTrue("Portuguese should be positive", ptScore > 0);
        assertTrue("English should be positive", enScore > 0);
        assertTrue("German should be positive", deScore > 0);
        assertTrue("Spanish should be positive", esScore > 0);
        assertTrue("French should be positive", frScore > 0);
    }
    
    @Test
    public void testMultilingualNegativeSentiment() {
        // Testa sentimento negativo em cada idioma
        double ptScore = analyzer.analyzeSentiment("ruim terrível", "pt");
        double enScore = analyzer.analyzeSentiment("bad terrible", "en");
        double deScore = analyzer.analyzeSentiment("schlecht schrecklich", "de");
        double esScore = analyzer.analyzeSentiment("malo terrible", "es");
        double frScore = analyzer.analyzeSentiment("mauvais terrible", "fr");
        
        assertTrue("Portuguese should be negative", ptScore < 0);
        assertTrue("English should be negative", enScore < 0);
        assertTrue("German should be negative", deScore < 0);
        assertTrue("Spanish should be negative", esScore < 0);
        assertTrue("French should be negative", frScore < 0);
    }
    
    @Test
    public void testLanguageSpecificWords() {
        // Testa que palavras específicas de cada idioma são reconhecidas
        assertTrue("Portuguese word 'maravilhoso' should be positive",
                   analyzer.analyzeSentiment("maravilhoso", "pt") > 0);
        
        assertTrue("English word 'wonderful' should be positive",
                   analyzer.analyzeSentiment("wonderful", "en") > 0);
        
        assertTrue("German word 'wunderbar' should be positive",
                   analyzer.analyzeSentiment("wunderbar", "de") > 0);
    }
}
```

### 3.2 Testes de Negação Multilíngue (Quando Implementado)

```java
@Test
public void testNegationMultilingual() {
    // Português
    double pt1 = analyzer.analyzeSentiment("não é bom", "pt");
    double pt2 = analyzer.analyzeSentiment("é bom", "pt");
    assertTrue("PT: negated should be negative", pt1 < 0);
    assertTrue("PT: positive should be positive", pt2 > 0);
    
    // Inglês
    double en1 = analyzer.analyzeSentiment("not good", "en");
    double en2 = analyzer.analyzeSentiment("good", "en");
    assertTrue("EN: negated should be negative", en1 < 0);
    assertTrue("EN: positive should be positive", en2 > 0);
    
    // Alemão
    double de1 = analyzer.analyzeSentiment("nicht gut", "de");
    double de2 = analyzer.analyzeSentiment("gut", "de");
    assertTrue("DE: negated should be negative", de1 < 0);
    assertTrue("DE: positive should be positive", de2 > 0);
    
    // Espanhol
    double es1 = analyzer.analyzeSentiment("no es bueno", "es");
    double es2 = analyzer.analyzeSentiment("es bueno", "es");
    assertTrue("ES: negated should be negative", es1 < 0);
    assertTrue("ES: positive should be positive", es2 > 0);
    
    // Francês
    double fr1 = analyzer.analyzeSentiment("pas bon", "fr");
    double fr2 = analyzer.analyzeSentiment("bon", "fr");
    assertTrue("FR: negated should be negative", fr1 < 0);
    assertTrue("FR: positive should be positive", fr2 > 0);
}
```

---

## 4. Testes de Comparação

### 4.1 Comparação com Baseline (Implementação Atual)

**Arquivo:** `SentimentAnalyzerComparisonTest.java`

```java
package org.joinmastodon.android.algorithm;

import static org.junit.Assert.*;

import android.content.Context;

import androidx.test.core.app.ApplicationProvider;
import androidx.test.ext.junit.runners.AndroidJUnit4;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.util.ArrayList;
import java.util.List;

@RunWith(AndroidJUnit4.class)
public class SentimentAnalyzerComparisonTest {
    
    private SimpleSentimentAnalyzer analyzer;
    private Context context;
    
    // Casos de teste: [texto, idioma, esperado_positivo/negativo]
    private static final Object[][] TEST_CASES = {
        // Português
        {"ótimo excelente maravilhoso", "pt", true},
        {"ruim terrível horrível", "pt", false},
        {"não é bom", "pt", false},  // Quando negação implementada
        {"muito bom", "pt", true},    // Quando intensificadores implementados
        
        // Inglês
        {"great excellent wonderful", "en", true},
        {"bad terrible awful", "en", false},
        {"not good", "en", false},
        {"very good", "en", true},
        
        // Alemão
        {"großartig ausgezeichnet", "de", true},
        {"schlecht schrecklich", "de", false},
        {"nicht gut", "de", false},
        {"sehr gut", "de", true},
    };
    
    @Before
    public void setUp() {
        context = ApplicationProvider.getApplicationContext();
        analyzer = new SimpleSentimentAnalyzer();
        analyzer.loadFromResources(context);
    }
    
    @Test
    public void testAllCases() {
        int passed = 0;
        int failed = 0;
        List<String> failures = new ArrayList<>();
        
        for (Object[] testCase : TEST_CASES) {
            String text = (String) testCase[0];
            String language = (String) testCase[1];
            boolean expectedPositive = (Boolean) testCase[2];
            
            double score = analyzer.analyzeSentiment(text, language);
            boolean isPositive = score > 0;
            
            if (isPositive == expectedPositive) {
                passed++;
            } else {
                failed++;
                failures.add(String.format(
                    "FAIL: '%s' (%s) - Expected %s, got score %.3f",
                    text, language, expectedPositive ? "positive" : "negative", score
                ));
            }
        }
        
        System.out.println(String.format(
            "Test Results: %d passed, %d failed out of %d total",
            passed, failed, TEST_CASES.length
        ));
        
        if (!failures.isEmpty()) {
            System.out.println("\nFailures:");
            for (String failure : failures) {
                System.out.println("  " + failure);
            }
        }
        
        // Pelo menos 80% dos testes devem passar
        double passRate = (double) passed / TEST_CASES.length;
        assertTrue(String.format("Pass rate %.1f%% is below 80%%", passRate * 100),
                   passRate >= 0.80);
    }
    
    @Test
    public void testImprovementOverBaseline() {
        // Testa que melhorias aumentam a precisão
        // Este teste deve ser atualizado conforme melhorias são implementadas
        
        // Exemplo: negação deve melhorar precisão
        double scoreWithoutNegation = analyzer.analyzeSentiment("não é bom", "pt");
        // Quando negação implementada, score deve ser negativo
        // assertTrue("Negation should make score negative", scoreWithoutNegation < 0);
    }
}
```

---

## 5. Testes de Benchmark

### 5.1 Teste de Performance

```java
@Test
public void testPerformance() {
    String[] testTexts = {
        "I love this amazing wonderful fantastic product!",
        "I hate this terrible awful horrible product!",
        "This is a neutral text without strong sentiment",
        "ótimo excelente maravilhoso perfeito",
        "ruim terrível horrível péssimo"
    };
    
    int iterations = 1000;
    long startTime = System.nanoTime();
    
    for (int i = 0; i < iterations; i++) {
        for (String text : testTexts) {
            analyzer.analyzeSentiment(text, "en");
        }
    }
    
    long endTime = System.nanoTime();
    long duration = endTime - startTime;
    double avgTimeMs = (duration / 1_000_000.0) / (iterations * testTexts.length);
    
    System.out.println(String.format(
        "Average analysis time: %.3f ms per text", avgTimeMs
    ));
    
    // Deve ser rápido (< 10ms por análise)
    assertTrue("Analysis should be fast", avgTimeMs < 10.0);
}
```

### 5.2 Teste de Consistência

```java
@Test
public void testConsistency() {
    String text = "I love this product!";
    String language = "en";
    
    // Executar múltiplas vezes
    double[] scores = new double[100];
    for (int i = 0; i < 100; i++) {
        scores[i] = analyzer.analyzeSentiment(text, language);
    }
    
    // Todos os scores devem ser iguais (determinístico)
    double firstScore = scores[0];
    for (int i = 1; i < scores.length; i++) {
        assertEquals("Scores should be consistent", 
                     firstScore, scores[i], 0.001);
    }
}
```

---

## 6. Scripts de Teste

### 6.1 Script de Teste Manual (Python)

**Arquivo:** `tools/test_sentiment_analysis.py`

```python
#!/usr/bin/env python3
"""
Script para testar análise de sentimento manualmente.
Útil para validar resultados antes de implementar testes automatizados.
"""

import json
import sys

def test_sentiment(text, language, expected_direction):
    """
    Testa análise de sentimento.
    
    Args:
        text: Texto para analisar
        language: Código do idioma (pt, en, de, es, fr)
        expected_direction: 'positive', 'negative', ou 'neutral'
    """
    # Este script seria usado com uma implementação Python ou
    # chamando o código Java via JNI/JPype
    print(f"Testing: '{text}' ({language})")
    print(f"Expected: {expected_direction}")
    # ... implementação de teste
    print()

def main():
    test_cases = [
        # Português
        ("ótimo excelente", "pt", "positive"),
        ("ruim terrível", "pt", "negative"),
        ("não é bom", "pt", "negative"),  # Quando negação implementada
        ("muito bom", "pt", "positive"),  # Quando intensificadores implementados
        
        # Inglês
        ("great excellent", "en", "positive"),
        ("bad terrible", "en", "negative"),
        ("not good", "en", "negative"),
        ("very good", "en", "positive"),
        
        # Alemão
        ("großartig ausgezeichnet", "de", "positive"),
        ("schlecht schrecklich", "de", "negative"),
        ("nicht gut", "de", "negative"),
        ("sehr gut", "de", "positive"),
    ]
    
    for text, language, expected in test_cases:
        test_sentiment(text, language, expected)

if __name__ == "__main__":
    main()
```

### 6.2 Script de Comparação com VADER

**Arquivo:** `tools/compare_with_vader.py`

```python
#!/usr/bin/env python3
"""
Compara resultados com VADER para validação.
Requer: pip install vaderSentiment
"""

from vaderSentiment.vaderSentiment import SentimentIntensityAnalyzer
import json

def compare_with_vader(text, language='en'):
    """
    Compara análise de sentimento com VADER.
    """
    # VADER (Python)
    vader_analyzer = SentimentIntensityAnalyzer()
    vader_scores = vader_analyzer.polarity_scores(text)
    vader_compound = vader_scores['compound']
    
    # Nossa implementação (precisa ser chamada via JNI/JPype ou reimplementada)
    # our_score = analyze_sentiment_java(text, language)
    
    print(f"Text: '{text}'")
    print(f"VADER compound: {vader_compound:.3f}")
    # print(f"Our score: {our_score:.3f}")
    # print(f"Difference: {abs(vader_compound - our_score):.3f}")
    print()

if __name__ == "__main__":
    test_texts = [
        "I love this product!",
        "I hate this product",
        "This is okay",
        "not good",
        "very good",
        "GREAT!!!"
    ]
    
    for text in test_texts:
        compare_with_vader(text)
```

---

## 7. Validação de Resultados

### 7.1 Checklist de Validação

**Antes de considerar implementação completa:**

- [ ] **Testes Unitários**
  - [ ] Testes básicos passam (positivo, negativo, neutro)
  - [ ] Testes de range de scores passam
  - [ ] Testes de casos extremos passam

- [ ] **Testes Multilíngues**
  - [ ] Todos os idiomas suportados funcionam
  - [ ] Normalização de idioma funciona (pt-BR -> pt)
  - [ ] Fallback para inglês funciona
  - [ ] Palavras específicas de cada idioma são reconhecidas

- [ ] **Testes de Funcionalidades Avançadas** (quando implementadas)
  - [ ] Negação funciona em todos os idiomas
  - [ ] Intensificadores funcionam em todos os idiomas
  - [ ] Pontuação amplifica corretamente
  - [ ] Capitalização amplifica corretamente

- [ ] **Testes de Performance**
  - [ ] Análise é rápida (< 10ms por texto)
  - [ ] Resultados são consistentes (determinísticos)
  - [ ] Não há vazamentos de memória

- [ ] **Testes de Comparação**
  - [ ] Pelo menos 80% dos casos de teste passam
  - [ ] Melhorias aumentam precisão sobre baseline

### 7.2 Métricas de Sucesso

**Métricas Mínimas:**
- **Accuracy:** > 70% em casos de teste conhecidos
- **Performance:** < 10ms por análise
- **Cobertura:** > 80% dos casos de teste passam
- **Multilíngue:** Todos os idiomas suportados funcionam

**Métricas Ideais:**
- **Accuracy:** > 85% em casos de teste conhecidos
- **Performance:** < 5ms por análise
- **Cobertura:** > 95% dos casos de teste passam
- **Multilíngue:** Todos os idiomas com negação e intensificadores funcionando

### 7.3 Como Executar os Testes

#### Via Android Studio

1. Abra o projeto no Android Studio
2. Navegue até `mastodon/src/androidTest/java/org/joinmastodon/android/algorithm/`
3. Clique com botão direito em um arquivo de teste
4. Selecione "Run 'SimpleSentimentAnalyzerTest'"

#### Via Gradle (Linha de Comando)

```bash
# Executar todos os testes Android
./gradlew connectedAndroidTest

# Executar testes específicos
./gradlew connectedAndroidTest --tests "SimpleSentimentAnalyzerTest"

# Executar testes unitários (sem Android)
./gradlew test
```

#### Via ADB (Dispositivo/Emulador)

```bash
# Instalar app de teste
adb install -r mastodon/build/outputs/apk/androidTest/debug/mastodon-debug-androidTest.apk

# Executar testes
adb shell am instrument -w \
  org.joinmastodon.android.test/androidx.test.runner.AndroidJUnitRunner \
  -e class org.joinmastodon.android.algorithm.SimpleSentimentAnalyzerTest
```

---

## 8. Exemplos de Casos de Teste Reais

### 8.1 Casos de Teste para Português

```java
// Casos básicos
{"ótimo", "pt", 0.5},           // Deve ser positivo
{"ruim", "pt", -0.5},            // Deve ser negativo
{"ok", "pt", 0.0},               // Deve ser neutro

// Casos com negação (quando implementado)
{"não é bom", "pt", -0.3},       // Negado deve ser negativo
{"não é ruim", "pt", 0.3},       // Negado negativo = positivo

// Casos com intensificadores (quando implementado)
{"muito bom", "pt", 0.7},        // Intensificado deve ser mais positivo
{"extremamente bom", "pt", 0.9}, // Muito intensificado

// Casos com pontuação (quando implementado)
{"ótimo!", "pt", 0.6},           // Exclamação amplifica
{"ótimo!!!", "pt", 0.8},         // Múltiplas exclamações amplificam mais
```

### 8.2 Casos de Teste para Inglês

```java
{"great", "en", 0.5},
{"bad", "en", -0.5},
{"not good", "en", -0.3},
{"very good", "en", 0.7},
{"GREAT!!!", "en", 0.9},
```

---

## 9. Troubleshooting

### 9.1 Problemas Comuns

**Problema:** Testes falham porque dicionários não estão carregados
```java
// Solução: Garantir que loadFromResources() é chamado no @Before
@Before
public void setUp() {
    context = ApplicationProvider.getApplicationContext();
    analyzer = new SimpleSentimentAnalyzer();
    analyzer.loadFromResources(context); // IMPORTANTE!
}
```

**Problema:** Scores diferentes em execuções diferentes
```java
// Solução: Verificar que análise é determinística
// Não deve usar valores aleatórios ou timestamps
```

**Problema:** Fallback para inglês não funciona
```java
// Solução: Verificar normalização de idioma
String normalized = normalizeLanguageCode("ja"); // Deve retornar "ja"
// Depois verificar se "en" está disponível como fallback
```

---

## 10. Próximos Passos

1. **Implementar testes básicos** primeiro
2. **Validar com casos reais** do Mastodon
3. **Adicionar testes de funcionalidades avançadas** conforme implementadas
4. **Criar benchmark** comparando com VADER/TextBlob
5. **Documentar resultados** e métricas alcançadas

---

## Referências

- [JUnit 4 Documentation](https://junit.org/junit4/)
- [Android Testing Guide](https://developer.android.com/training/testing)
- [VADER Sentiment](https://github.com/cjhutto/vaderSentiment)
- Documentação interna: `SENTIMENT_ANALYSIS_DEEP_DIVE.md`

