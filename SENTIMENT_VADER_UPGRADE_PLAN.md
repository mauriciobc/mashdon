# 🎯 Plano de Upgrade: VADER-Ready Sentiment Analyzer

> **Objetivo**: Transformar o `SimpleSentimentAnalyzer` de um sistema binário básico em um analisador de sentimento com eficácia estatística comparável ao VADER original (correlação r = 0.88 com avaliadores humanos).

---

## 📊 Estado Atual vs. Benchmark VADER

### Métricas Comparativas

| Aspecto | Estado Atual | VADER Original | Meta Recomendada |
|---------|--------------|----------------|------------------|
| **Tamanho do Léxico** | ~130 palavras/idioma | 7,517 features | 3,000-5,000/idioma |
| **Sistema de Pesos** | Binário (1.0/-1.0) | Float (-4.0 a +4.0) | Float (-4.0 a +4.0) |
| **Emojis** | ❌ Não suportado | ✅ ~200 emojis | ✅ Top 100 emojis |
| **Gírias/Slang** | ❌ Básico | ✅ Extensivo | ✅ Essenciais |
| **Lógica de Contraste** | ❌ Ignorado | ✅ "But-logic" | ✅ Implementar |
| **ALL CAPS** | ❌ Não detectado | ✅ +0.733 boost | ✅ Implementar |
| **Negação** | -0.5 fixo | 74% + inversão | ✅ Ajustar |
| **Pontuação (!!!)** | ✅ 0.292/! | ✅ 0.292/! | ✅ Mantido |

### Análise Estatística da Cobertura

Baseado na **Lei de Zipf**:
- Os **top 1,000 termos emotivos** capturam ~80% do sentimento
- Os próximos 5,000 termos adicionam apenas ~5-10% de precisão
- Acima de 10,000 palavras: ruído semântico (polissemia)

**Cobertura Atual Estimada**: ~40-50% (léxico muito pequeno)  
**Cobertura Meta (3,000 palavras)**: ~90%+

---

## 🏗️ Arquitetura de Melhorias (4 Fases)

### FASE 1: Léxico Ponderado (Alta Prioridade)
> Transição de listas binárias para pesos de valência

**Mudança no JSON Schema**:
```json
{
  "pt": {
    "lexicon": {
      "excelente": 3.1,
      "bom": 1.9,
      "aceitável": 0.7,
      "ruim": -1.5,
      "horrível": -3.4,
      "péssimo": -3.9
    },
    "boosters": {
      "muito": 0.293,
      "extremamente": 0.355,
      "pouco": -0.293
    },
    "negators": {
      "não": 0.74,
      "nunca": 0.74,
      "jamais": 0.74
    },
    "contrast": {
      "mas": { "before": 0.5, "after": 1.5 },
      "porém": { "before": 0.5, "after": 1.5 }
    }
  }
}
```

**Mudança no Java**:
- `LanguageDict.positive/negative` (Set<String>) → `lexicon` (Map<String, Double>)
- Score base vem do mapa, não de 1.0/-1.0 hardcoded

**Impacto**: 
- "excelente" (3.1) terá mais peso que "bom" (1.9)
- Nuances de intensidade preservadas

### FASE 2: Lógica de Contraste ("But-Logic")
> Implementar a heurística mais poderosa do VADER

**Comportamento Esperado**:
- "O app é ótimo, **mas** a UI é lenta" → primariamente negativo
- Sentimento ANTES do "mas": multiplicado por 0.5x
- Sentimento DEPOIS do "mas": multiplicado por 1.5x

**Implementação Proposta**:
```java
// Dentro de analyzeSentiment()
double contrastMultiplier = 1.0;
for (int i = 0; i < tokens.length; i++) {
    String token = tokens[i];
    
    // Detectar token de contraste
    if (dict.contrast.contains(token)) {
        // Reduzir peso do que veio antes, amplificar o que vem depois
        sum *= 0.5; 
        contrastMultiplier = 1.5;
        continue;
    }
    
    // Aplicar multiplicador de contraste ao score
    double wordScore = dict.lexicon.getOrDefault(token, 0.0);
    wordScore *= contrastMultiplier;
    sum += wordScore;
}
```

**Impacto**: Captura corretamente a nuance de frases com ressalvas

### FASE 3: Suporte a Emojis e ALL CAPS
> Sinais de sentimento mais fortes em redes sociais

**Emojis (Top 50 por polaridade)**:
```json
"emojis": {
  "❤️": 3.2, "😍": 3.5, "😊": 2.8, "🔥": 2.5, "👍": 2.0,
  "💔": -3.0, "😢": -2.8, "😡": -3.5, "💩": -2.5, "👎": -2.0
}
```

**ALL CAPS Detection**:
```java
// Constante VADER
private static final double ALL_CAPS_BOOST = 0.733;

// Na análise
if (token.toUpperCase().equals(token) && token.length() > 1) {
    wordScore += (wordScore > 0) ? ALL_CAPS_BOOST : -ALL_CAPS_BOOST;
}
```

**Impacto**: "INCRÍVEL" > "incrível" em intensidade percebida

### FASE 4: Expansão Morfológica
> Cobrir variações de palavras sem inflar o léxico

**Estratégia para Português** (idioma flexional):
- Base: "feliz" (2.5)
- Automaticamente cobrir: "felizes", "felicíssimo", "felicidade"

**Abordagem Leve (sem Stemmer pesado)**:
1. Incluir as 3-5 variações mais comuns de cada raiz
2. Usar sufixos frequentes: -mente, -íssimo, -ção, -dade

**Exemplo Expandido**:
```json
"lexicon": {
  "feliz": 2.5,
  "felizes": 2.5,
  "felicíssimo": 3.8,
  "felicidade": 2.5,
  "infeliz": -2.5,
  "infelizmente": -2.3
}
```

---

## 📈 Escala de Pesos Recomendada

### Mapeamento de Intensidade Emocional

| Valência | Faixa | Exemplos PT | Exemplos EN |
|----------|-------|-------------|-------------|
| **Muito Positivo** | +3.0 a +4.0 | excelente, maravilhoso, amo | excellent, amazing, love |
| **Positivo** | +1.5 a +2.9 | bom, legal, feliz | good, nice, happy |
| **Levemente Positivo** | +0.5 a +1.4 | ok, aceitável | okay, acceptable |
| **Neutro** | -0.5 a +0.4 | normal, comum | normal, common |
| **Levemente Negativo** | -0.6 a -1.4 | chato, tedioso | boring, tedious |
| **Negativo** | -1.5 a -2.9 | ruim, triste | bad, sad |
| **Muito Negativo** | -3.0 a -4.0 | horrível, péssimo, odeio | horrible, awful, hate |

---

## 🔧 Mudanças Técnicas Detalhadas

### 1. Nova Estrutura `LanguageDict`

```java
private static class LanguageDict {
    // MUDANÇA: Map com pesos em vez de Sets binários
    final Map<String, Double> lexicon;
    
    // MANTIDO: Boosters já usam multiplicadores
    final Map<String, Double> boosters;
    
    // MUDANÇA: Negadores com fator de atenuação individual
    final Map<String, Double> negators;
    
    // NOVO: Tokens de contraste com lógica before/after
    final Set<String> contrast;
    
    // NOVO: Emojis com pesos
    final Map<String, Double> emojis;
    
    LanguageDict(Map<String, Double> lexicon,
                 Map<String, Double> boosters,
                 Map<String, Double> negators,
                 Set<String> contrast,
                 Map<String, Double> emojis) {
        this.lexicon = Collections.unmodifiableMap(lexicon);
        this.boosters = Collections.unmodifiableMap(boosters);
        this.negators = Collections.unmodifiableMap(negators);
        this.contrast = Collections.unmodifiableSet(contrast);
        this.emojis = Collections.unmodifiableMap(emojis);
    }
}
```

### 2. Novo Método de Parsing

```java
private void parseLanguageObject(JsonReader reader, String lang) throws IOException {
    Map<String, Double> lexicon = new HashMap<>();
    Map<String, Double> boosters = new HashMap<>();
    Map<String, Double> negators = new HashMap<>();
    Set<String> contrast = new HashSet<>();
    Map<String, Double> emojis = new HashMap<>();
    
    reader.beginObject();
    while (reader.hasNext()) {
        String key = reader.nextName();
        switch (key) {
            case "lexicon":
                readWeightedMap(reader, lexicon);
                break;
            case "boosters":
                readWeightedMap(reader, boosters);
                break;
            case "negators":
                // Suporta array (legado) ou objeto com pesos
                if (reader.peek() == JsonToken.BEGIN_ARRAY) {
                    readStringArrayAsNegators(reader, negators, 0.74);
                } else {
                    readWeightedMap(reader, negators);
                }
                break;
            case "contrast":
                readStringArray(reader, contrast);
                break;
            case "emojis":
                readWeightedMap(reader, emojis);
                break;
            // RETROCOMPATIBILIDADE: Suportar formato antigo
            case "positive":
                readBinaryArrayAsLexicon(reader, lexicon, 1.0);
                break;
            case "negative":
                readBinaryArrayAsLexicon(reader, lexicon, -1.0);
                break;
            default:
                reader.skipValue();
        }
    }
    reader.endObject();
    
    dictionaries.put(lang, new LanguageDict(lexicon, boosters, negators, contrast, emojis));
}
```

### 3. Novo Loop de Análise

```java
public double analyzeSentiment(String text, String language) {
    // ... validações iniciais ...
    
    // Detectar ALL CAPS antes de normalizar
    boolean hasAllCaps = hasAllCapsWord(text);
    int exclamationCount = countChar(text, '!');
    
    String normalized = textProcessor.normalizeText(text);
    String[] tokens = SPLIT_PATTERN.split(normalized);
    
    double sum = 0.0;
    double contrastMultiplier = 1.0;
    
    for (int i = 0; i < tokens.length; i++) {
        String token = tokens[i];
        
        // 1. Verificar token de contraste
        if (dict.contrast.contains(token)) {
            sum *= 0.5;  // Atenuar o que veio antes
            contrastMultiplier = 1.5;  // Amplificar o que vem depois
            continue;
        }
        
        // 2. Obter score base (léxico ou emoji)
        Double wordScore = dict.lexicon.get(token);
        if (wordScore == null) {
            wordScore = dict.emojis.get(token);
        }
        if (wordScore == null) continue;
        
        // 3. Aplicar booster (lookback 1)
        if (i > 0) {
            Double boost = dict.boosters.get(tokens[i - 1]);
            if (boost != null) {
                // VADER: boost é aditivo, não multiplicativo
                wordScore += (wordScore > 0) ? boost : -boost;
            }
        }
        
        // 4. Aplicar negação (lookback window 2)
        if (i > 0 && dict.negators.containsKey(tokens[i - 1])) {
            double negFactor = dict.negators.get(tokens[i - 1]);
            wordScore *= -negFactor;  // Inverte e atenua para 74%
        } else if (i > 1 && dict.negators.containsKey(tokens[i - 2])) {
            double negFactor = dict.negators.get(tokens[i - 2]);
            wordScore *= -negFactor;
        }
        
        // 5. Aplicar multiplicador de contraste
        wordScore *= contrastMultiplier;
        
        sum += wordScore;
    }
    
    // 6. Aplicar amplificação de ALL CAPS
    if (hasAllCaps) {
        sum += (sum > 0) ? ALL_CAPS_BOOST : -ALL_CAPS_BOOST;
    }
    
    // 7. Aplicar amplificação de pontuação
    if (exclamationCount > 0) {
        double amp = Math.min(exclamationCount, MAX_PUNCTUATION) * EXCLAMATION_AMP;
        sum += (sum > 0) ? amp : -amp;
    }
    
    // 8. Normalização VADER
    double compound = sum / Math.sqrt(sum * sum + ALPHA);
    return Math.max(-1.0, Math.min(1.0, compound));
}
```

---

## 📝 Estrutura do Novo JSON Proposto

```json
{
  "_metadata": {
    "version": "2.0.0",
    "schema": "VADER-ready weighted lexicon",
    "score_range": "-4.0 to +4.0",
    "languages": ["pt", "en", "de", "es", "fr"],
    "target_size_per_language": 3000,
    "last_updated": "2025-XX-XX"
  },
  "pt": {
    "lexicon": {
      "excelente": 3.1,
      "maravilhoso": 3.5,
      "bom": 1.9,
      "legal": 1.8,
      "ruim": -1.5,
      "horrível": -3.4,
      "péssimo": -3.9
    },
    "boosters": {
      "muito": 0.293,
      "extremamente": 0.355,
      "super": 0.293,
      "pouco": -0.293
    },
    "negators": {
      "não": 0.74,
      "nunca": 0.74,
      "jamais": 0.74,
      "nem": 0.74
    },
    "contrast": ["mas", "porém", "contudo", "todavia", "entretanto"],
    "emojis": {
      "❤️": 3.2,
      "😍": 3.5,
      "😊": 2.8,
      "🔥": 2.5,
      "👍": 2.0,
      "💔": -3.0,
      "😢": -2.8,
      "😡": -3.5,
      "😤": -2.5,
      "👎": -2.0
    }
  }
}
```

---

## ⚖️ Considerações de Performance

### Impacto em Memória

| Cenário | Palavras/Idioma | Idiomas | Strings em RAM | Footprint |
|---------|-----------------|---------|----------------|-----------|
| Atual | ~130 | 5 | ~650 | ~26 KB |
| Meta (3k) | 3,000 | 5 | ~15,000 | ~600 KB |
| Max (5k) | 5,000 | 5 | ~25,000 | ~1 MB |

**Conclusão**: Headroom confortável mesmo em dispositivos low-end (2GB RAM)

### Tamanho do APK

| Cenário | Estimativa JSON |
|---------|-----------------|
| Atual | ~8 KB |
| Meta (3k/idioma) | ~150-200 KB |
| Com Emojis (+500) | +10 KB |

**Conclusão**: Impacto negligenciável no tamanho do APK

---

## 🎯 Roadmap de Implementação

### Sprint 1: Fundação (1-2 dias)
- [ ] Criar novo schema JSON com retrocompatibilidade
- [ ] Atualizar `parseLanguageObject()` para suportar ambos formatos
- [ ] Adicionar constantes VADER faltantes (ALL_CAPS_BOOST)

### Sprint 2: Lógica de Contraste (1 dia)
- [ ] Implementar detecção de tokens de contraste
- [ ] Aplicar multiplicadores 0.5x/1.5x
- [ ] Testes unitários com frases de contraste

### Sprint 3: Léxico Ponderado (2-3 dias)
- [ ] Converter léxico para formato ponderado
- [ ] Atualizar loop de análise para usar pesos
- [ ] Calibrar constante ALPHA se necessário
- [ ] Validar com corpus de teste

### Sprint 4: Emojis e ALL CAPS (1 dia)
- [ ] Preservar emojis no `TextProcessor`
- [ ] Implementar detecção de ALL CAPS
- [ ] Adicionar emojis ao léxico

### Sprint 5: Expansão do Léxico (3-5 dias)
- [ ] Mapear VADER EN → outros idiomas
- [ ] Adicionar variações morfológicas
- [ ] Incluir gírias de redes sociais
- [ ] Normalizar pesos cross-language

---

## ✅ Critérios de Sucesso

1. **Cobertura**: Reconhecer ≥90% das palavras emotivas em posts típicos
2. **Precisão**: Concordância ≥85% com labels manuais em dataset de teste
3. **Performance**: Tempo de análise <1ms por post
4. **Memória**: Footprint ≤1MB para todos os idiomas
5. **Retrocompatibilidade**: JSON legado continua funcionando

---

## 📚 Referências

- [VADER Paper](https://ojs.aaai.org/index.php/ICWSM/article/view/14550) - Hutto & Gilbert, 2014
- [AFINN Lexicon](https://github.com/fnielsen/afinn)
- [Lei de Zipf](https://en.wikipedia.org/wiki/Zipf%27s_law)
- [SentiWordNet](https://sentiwordnet.isti.cnr.it/)

