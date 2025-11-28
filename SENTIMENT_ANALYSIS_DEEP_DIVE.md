# Deep Dive: Análise Técnica de Ferramentas de Sentimento Open Source

## Visão Geral

Este documento apresenta uma análise técnica profunda de como funcionam internamente as principais ferramentas open source de análise de sentimento, com foco em permitir implementação similar em Java/Android.

---

## 1. VADER (Valence Aware Dictionary and sEntiment Reasoner)

### 1.1 Arquitetura Geral

VADER é uma ferramenta **lexicon-based + rule-based** que combina:
- Um léxico de palavras com scores de valência (-4 a +4)
- Regras heurísticas para modificar scores baseado em contexto
- Normalização final para score composto (-1 a +1)

### 1.2 Componentes Principais

#### A. Léxico de Sentimentos

**Estrutura:**
- Mais de 7.500 palavras/expressões
- Cada palavra tem um score de valência: -4 (extremamente negativo) a +4 (extremamente positivo)
- Inclui: palavras comuns, gírias, acrônimos, emojis

**Exemplo de Entradas:**
```
"excellent": 3.1
"good": 1.9
"ok": 0.4
"bad": -1.9
"terrible": -2.5
"❤️": 2.0
"😢": -2.0
```

#### B. Processamento de Texto

**Passo 1: Tokenização**
```python
# Pseudocódigo
tokens = text.split()  # Divide por espaços
# Também considera pontuação como tokens separados
```

**Passo 2: Busca no Léxico**
- Para cada token, busca score no léxico
- Se não encontrado, score = 0 (neutro)

#### C. Regras Heurísticas (Core do VADER)

##### 1. **Intensificadores (Boosters)**

**Conceito:** Palavras que aumentam ou diminuem a intensidade do sentimento.

**Lista de Intensificadores:**
- **Aumentam intensidade:** "extremely", "absolutely", "completely", "totally", "very", "really", "super", "muito", "extremamente"
- **Diminuem intensidade:** "slightly", "somewhat", "kind of", "sort of", "pouco", "ligeiramente"

**Regra de Aplicação:**
```python
# Pseudocódigo
if token anterior é intensificador:
    if intensificador aumenta:
        score_atual *= 1.5  # ou valor específico por intensificador
    else:
        score_atual *= 0.5
```

**Valores Específicos (do código VADER):**
```python
BOOSTER_DICT = {
    "extremely": 1.5,
    "absolutely": 1.5,
    "completely": 1.5,
    "totally": 1.5,
    "very": 1.25,
    "really": 1.25,
    "super": 1.25,
    "muito": 1.25,
    "extremamente": 1.5,
    "slightly": 0.5,
    "somewhat": 0.5,
    "pouco": 0.5
}
```

**Janela de Aplicação:** Intensificador afeta palavras dentro de 2-3 tokens de distância.

##### 2. **Negação**

**Conceito:** Palavras que invertem o sentimento.

**Lista de Negadores:**
- "not", "no", "never", "n't", "não", "nunca", "jamais", "nem"

**Regra de Aplicação:**
```python
# Pseudocódigo
if token anterior é negador:
    score_atual *= -1.0  # Inverte completamente
    # Ou: score_atual *= -0.5 para inversão parcial
```

**Janela de Aplicação:** Negador afeta palavras dentro de 2-3 tokens seguintes.

**Exemplo:**
- "good" → score: +1.9
- "not good" → score: -1.9

##### 3. **Pontuação Amplificadora**

**Conceito:** Pontuação repetida aumenta intensidade.

**Regra:**
```python
# Pseudocódigo
exclamation_count = count("!")
question_count = count("?")

if exclamation_count > 0:
    # Amplifica sentimento positivo
    amplification = min(exclamation_count, 4) * 0.292  # Cap em 4
    score += amplification

if question_count > 0:
    # Aumenta subjetividade/incerteza
    # Não afeta diretamente o score, mas pode indicar sarcasmo
```

**Fórmula Específica:**
```python
# Para exclamações
amp = min(exclamation_count, 4) * 0.292
# Para interrogações (menos impacto)
amp = min(question_count, 4) * 0.18
```

##### 4. **Capitalização**

**Conceito:** Palavras em maiúsculas indicam maior intensidade.

**Regra:**
```python
# Pseudocódigo
if palavra está toda em MAIÚSCULAS:
    if score > 0:
        score += 0.733  # Aumenta positivo
    else:
        score -= 0.733  # Aumenta negativo
```

**Exemplo:**
- "good" → score: +1.9
- "GOOD" → score: +1.9 + 0.733 = +2.633

##### 5. **Conjunções (But/Contrast)**

**Conceito:** Palavras como "but", "however", "mas", "porém" enfatizam a segunda parte da frase.

**Regra:**
```python
# Pseudocódigo
if "but" ou "mas" encontrado:
    # Reduz peso da primeira parte
    # Aumenta peso da segunda parte
    # Simplificado: score = score_antes_but * 0.5 + score_depois_but * 1.5
```

**Implementação Simplificada:**
- Divide frase em duas partes no "but"
- Calcula score para cada parte
- Combina: `final_score = (part1 * 0.5) + (part2 * 1.5)`

### 1.3 Cálculo do Score Composto

**Fórmula Principal:**
```python
# Pseudocódigo
# 1. Soma todos os scores modificados
sum_scores = sum(todos_os_scores_modificados)

# 2. Normalização usando função de normalização
compound_score = sum_scores / sqrt((sum_scores^2) + alpha)

# Onde alpha é uma constante de normalização (padrão: 15)
```

**Fórmula Matemática Exata:**
```
compound = sum_scores / sqrt(sum_scores^2 + alpha)
```

**Constante Alpha:**
- Valor padrão: `15.0`
- Ajusta a sensibilidade da normalização
- Valores maiores = normalização mais conservadora
- Valores menores = normalização mais agressiva

**Exemplo de Cálculo:**
```
Scores encontrados: [2.0, 1.5, -1.0, 3.0]
Sum = 2.0 + 1.5 - 1.0 + 3.0 = 5.5
Sum^2 = 30.25
compound = 5.5 / sqrt(30.25 + 15) = 5.5 / sqrt(45.25) = 5.5 / 6.73 = 0.817
```

### 1.4 Output Final

VADER retorna um dicionário com 4 scores:

```python
{
    'neg': 0.0,      # Proporção de sentimento negativo (0-1)
    'neu': 0.254,    # Proporção de sentimento neutro (0-1)
    'pos': 0.746,    # Proporção de sentimento positivo (0-1)
    'compound': 0.8316  # Score composto normalizado (-1 a +1)
}
```

**Cálculo das Proporções:**
```python
# Pseudocódigo
total_score = sum(abs(scores))

if total_score == 0:
    neg = neu = pos = 0.0
    neu = 1.0
else:
    pos = sum(positive_scores) / total_score
    neg = sum(negative_scores) / total_score
    neu = 1.0 - pos - neg
```

### 1.5 Pseudocódigo Completo do Algoritmo VADER

```python
def analyze_sentiment_vader(text):
    # 1. Tokenizar
    tokens = tokenize(text)
    
    # 2. Inicializar
    scores = []
    i = 0
    
    # 3. Processar cada token
    while i < len(tokens):
        token = tokens[i]
        score = lexicon.get(token, 0.0)  # Busca no léxico
        
        # 4. Verificar intensificadores anteriores
        if i > 0 and tokens[i-1] in BOOSTER_DICT:
            booster = BOOSTER_DICT[tokens[i-1]]
            score *= booster
        
        # 5. Verificar negadores anteriores
        if i > 0 and tokens[i-1] in NEGATORS:
            score *= -1.0
        
        # 6. Verificar capitalização
        if token.isupper() and len(token) > 2:
            if score > 0:
                score += 0.733
            else:
                score -= 0.733
        
        scores.append(score)
        i += 1
    
    # 7. Aplicar amplificação de pontuação
    exclamation_count = count_exclamations(text)
    question_count = count_questions(text)
    
    if exclamation_count > 0:
        amp = min(exclamation_count, 4) * 0.292
        # Aplicar apenas se sentimento geral é positivo
        if sum(scores) > 0:
            scores = [s + amp/len(scores) for s in scores]
    
    # 8. Calcular score composto
    sum_scores = sum(scores)
    compound = sum_scores / sqrt(sum_scores**2 + 15.0)
    
    # 9. Calcular proporções
    total_abs = sum(abs(s) for s in scores)
    if total_abs == 0:
        pos = neg = 0.0
        neu = 1.0
    else:
        pos = sum(s for s in scores if s > 0) / total_abs
        neg = sum(abs(s) for s in scores if s < 0) / total_abs
        neu = 1.0 - pos - neg
    
    return {
        'pos': pos,
        'neg': neg,
        'neu': neu,
        'compound': compound
    }
```

---

## 2. TextBlob

### 2.1 Arquitetura Geral

TextBlob oferece **dois analisadores diferentes**:

1. **PatternAnalyzer** (padrão): Baseado em léxico
2. **NaiveBayesAnalyzer**: Baseado em machine learning

### 2.2 PatternAnalyzer

#### A. Funcionamento

**Base:** Biblioteca Pattern (padrão de NLP para Python)

**Processo:**
1. Tokeniza o texto
2. Busca cada palavra em um léxico de polaridade
3. Calcula média das polaridades encontradas
4. Calcula subjetividade baseado em palavras subjetivas

#### B. Léxico de Polaridade

**Estrutura:**
- Palavras associadas a scores de polaridade (-1 a +1)
- Similar ao VADER, mas valores diferentes

**Exemplo:**
```
"excellent": 0.8
"good": 0.5
"ok": 0.0
"bad": -0.5
"terrible": -0.8
```

#### C. Cálculo de Polaridade

```python
# Pseudocódigo
def calculate_polarity(text):
    tokens = tokenize(text)
    polarities = []
    
    for token in tokens:
        if token in lexicon:
            polarities.append(lexicon[token])
    
    if len(polarities) == 0:
        return 0.0
    
    # Média simples
    return sum(polarities) / len(polarities)
```

**Limitações:**
- Não considera intensificadores
- Não considera negação
- Não considera pontuação
- Apenas média simples

#### D. Cálculo de Subjetividade

```python
# Pseudocódigo
def calculate_subjectivity(text):
    tokens = tokenize(text)
    subjective_count = 0
    
    for token in tokens:
        if token in subjective_words:
            subjective_count += 1
    
    return subjective_count / len(tokens) if len(tokens) > 0 else 0.0
```

**Palavras Subjetivas:**
- Adjetivos opinativos: "amazing", "terrible", "beautiful"
- Verbos de opinião: "think", "believe", "feel"
- Advérbios de intensidade: "very", "extremely"

### 2.3 NaiveBayesAnalyzer

#### A. Funcionamento

**Base:** Classificador Naive Bayes treinado em corpus de reviews de filmes

**Processo:**
1. Tokeniza e extrai features (palavras)
2. Aplica modelo Naive Bayes treinado
3. Retorna classificação (pos/neg) e probabilidades

#### B. Modelo Naive Bayes

**Treinamento:**
- Corpus: Movie Reviews (NLTK)
- Features: Frequência de palavras
- Algoritmo: Multinomial Naive Bayes

**Fórmula:**
```
P(sentiment | words) = P(words | sentiment) * P(sentiment) / P(words)
```

**Classificação:**
```python
# Pseudocódigo
def classify(text):
    tokens = tokenize(text)
    
    # Calcular probabilidade para cada classe
    prob_pos = calculate_probability(tokens, "positive")
    prob_neg = calculate_probability(tokens, "negative")
    
    if prob_pos > prob_neg:
        return "pos", prob_pos, prob_neg
    else:
        return "neg", prob_pos, prob_neg
```

#### C. Limitações

- Requer treinamento prévio
- Dependente do corpus de treinamento
- Menos interpretável que lexicon-based
- Mais lento que PatternAnalyzer

---

## 3. SAEval Benchmark

### 3.1 Estrutura

SAEval é um **framework de avaliação**, não uma ferramenta de análise.

### 3.2 Componentes

#### A. Datasets

- Conjuntos de dados padronizados
- Textos com labels de sentimento (positivo/negativo/neutro)
- Diferentes domínios: reviews, tweets, notícias

#### B. Métricas

**Métricas Padrão:**
- **Accuracy:** (TP + TN) / (TP + TN + FP + FN)
- **Precision:** TP / (TP + FP)
- **Recall:** TP / (TP + FN)
- **F1-Score:** 2 * (Precision * Recall) / (Precision + Recall)

**Métricas Específicas:**
- **Macro F1:** Média de F1 para cada classe
- **Weighted F1:** F1 ponderado por frequência de classes

#### C. Estrutura de Avaliação

```python
# Pseudocódigo
def evaluate_model(model, dataset):
    predictions = []
    true_labels = []
    
    for text, label in dataset:
        pred = model.predict(text)
        predictions.append(pred)
        true_labels.append(label)
    
    # Calcular métricas
    accuracy = calculate_accuracy(predictions, true_labels)
    precision = calculate_precision(predictions, true_labels)
    recall = calculate_recall(predictions, true_labels)
    f1 = calculate_f1(precision, recall)
    
    return {
        'accuracy': accuracy,
        'precision': precision,
        'recall': recall,
        'f1': f1
    }
```

---

## 4. Comparação com Implementação Atual

### 4.1 SimpleSentimentAnalyzer Atual

**Características:**
- ✅ Lexicon-based (similar a VADER/TextBlob)
- ✅ **Multi-idioma completo** (pt, en, de, es, fr com fallback)
- ✅ **Normalização de idioma** (pt-BR -> pt)
- ✅ **Thread-safe** (ConcurrentHashMap)
- ✅ **Compatível com TextProcessor** (normalização de texto)
- ❌ Sem intensificadores
- ❌ Sem negação
- ❌ Sem pontuação
- ❌ Sem capitalização
- ❌ Fórmula simples: `(pos - neg) / (total + 1)`

**Estrutura Multilíngue Atual:**
- JSON com seções por idioma
- Parser que ignora campos desconhecidos (retrocompatível)
- Fallback automático para inglês
- Normalização de códigos de idioma (pt-BR, pt-PT -> pt)

### 4.2 Oportunidades de Melhoria - Compatível com Multilíngue

#### Prioridade Alta:
1. **Negação Multilíngue** - Maior impacto na precisão
   - Implementar para todos os idiomas suportados (pt, en, de, es, fr)
   - Usar lista de negadores específica por idioma
   - Manter fallback quando negador não encontrado no idioma

2. **Intensificadores Multilíngues** - Melhora significativa
   - Definir intensificadores para cada idioma
   - Valores podem variar por idioma (ex: "muito" em pt vs "very" em en)
   - Fallback para valores padrão se não definido

3. **Pontuação** - Importante para redes sociais
   - **Universal** - funciona igual em todos os idiomas
   - Não requer configuração por idioma

#### Prioridade Média:
4. **Capitalização** - Melhora moderada
   - **Universal** - funciona igual em todos os idiomas
   - Considerar variações de maiúsculas por idioma (ex: alemão com ß)

5. **Conjunções Multilíngues** - Melhora contextual
   - Implementar palavras de contraste por idioma
   - "mas" (pt), "but" (en), "aber" (de), "pero" (es), "mais" (fr)

#### Prioridade Baixa:
6. **Fórmula de normalização** - Refinamento fino
   - **Universal** - mesma fórmula para todos os idiomas
   - Pode ser ajustada baseado em testes multilíngues

**Considerações Multilíngues:**
- ✅ Todas as melhorias mantêm compatibilidade com estrutura JSON atual
- ✅ Campos novos são opcionais (não quebram parser existente)
- ✅ Fallback para inglês quando recursos não disponíveis no idioma
- ✅ Normalização de texto já suporta múltiplos idiomas (TextProcessor)
- ✅ Regras universais (pontuação, capitalização) funcionam em todos os idiomas

---

## 5. Guia de Implementação Passo a Passo

### 5.1 Estrutura de Dados - Multilíngue

```java
/**
 * Configuração de sentimento para um idioma específico.
 * Suporta fallback e extensibilidade.
 */
public class LanguageConfig {
    // Palavras de sentimento (compatível com estrutura atual)
    private final Set<String> positiveWords;
    private final Set<String> negativeWords;
    
    // Novos campos (opcionais, para regras avançadas)
    private final Map<String, Double> intensifiers;  // palavra -> multiplicador
    private final Set<String> negators;               // palavras de negação
    private final Set<String> contrastWords;         // palavras de contraste
    
    // Idioma deste config
    private final String languageCode;
    
    public LanguageConfig(String languageCode) {
        this.languageCode = languageCode;
        this.positiveWords = new HashSet<>();
        this.negativeWords = new HashSet<>();
        this.intensifiers = new HashMap<>();
        this.negators = new HashSet<>();
        this.contrastWords = new HashSet<>();
    }
    
    public boolean isIntensifier(String word) {
        return intensifiers.containsKey(word.toLowerCase());
    }
    
    public double getBoosterValue(String word) {
        return intensifiers.getOrDefault(word.toLowerCase(), 1.0);
    }
    
    public boolean isNegator(String word) {
        return negators.contains(word.toLowerCase());
    }
    
    public boolean isContrastWord(String word) {
        return contrastWords.contains(word.toLowerCase());
    }
}

/**
 * Gerenciador de configurações multilíngues.
 * Mantém compatibilidade com estrutura atual e adiciona novas funcionalidades.
 */
public class MultilingualSentimentConfig {
    // Configurações por idioma: language -> LanguageConfig
    private final Map<String, LanguageConfig> configs = new ConcurrentHashMap<>();
    
    /**
     * Obtém configuração para um idioma, com fallback para inglês.
     */
    public LanguageConfig getConfig(String language) {
        String normalized = normalizeLanguageCode(language);
        LanguageConfig config = configs.get(normalized);
        if (config == null) {
            config = configs.get("en"); // Fallback
        }
        return config;
    }
    
    private String normalizeLanguageCode(String language) {
        if (language == null || language.isEmpty()) {
            return "en";
        }
        String lower = language.toLowerCase();
        int hyphenIndex = lower.indexOf('-');
        return (hyphenIndex > 0) ? lower.substring(0, hyphenIndex) : lower;
    }
}
```

### 5.2 Algoritmo de Análise - Multilíngue

```java
public class EnhancedSentimentAnalyzer {
    
    /**
     * Analisa sentimento com suporte multilíngue completo.
     * Usa normalização de idioma (pt-BR -> pt) e fallback para inglês.
     */
    public SentimentResult analyze(String text, String language) {
        // 1. Normalizar código de idioma (pt-BR -> pt)
        String normalizedLang = normalizeLanguageCode(language);
        
        // 2. Obter configuração do idioma (com fallback para inglês)
        LanguageConfig config = getLanguageConfig(normalizedLang);
        if (config == null) {
            config = getLanguageConfig("en"); // Fallback
        }
        if (config == null) {
            return new SentimentResult(0.0, 0.0, 1.0, 0.0); // Neutro se nenhum idioma disponível
        }
        
        // 3. Normalizar texto (remove acentos, lowercase, etc.)
        String normalized = textProcessor.normalizeText(text);
        if (normalized.isEmpty()) {
            return new SentimentResult(0.0, 0.0, 1.0, 0.0);
        }
        
        // 4. Tokenizar
        List<Token> tokens = tokenize(normalized);
        
        // 5. Processar cada token com regras multilíngues
        List<Double> scores = new ArrayList<>();
        for (int i = 0; i < tokens.size(); i++) {
            Token token = tokens.get(i);
            double score = getLexiconScore(token.word, config);
            
            // 6. Aplicar intensificadores (multilíngue)
            if (i > 0 && config.isIntensifier(tokens.get(i-1).word)) {
                score *= config.getBoosterValue(tokens.get(i-1).word);
            }
            
            // 7. Aplicar negação (multilíngue)
            if (i > 0 && config.isNegator(tokens.get(i-1).word)) {
                score *= -1.0;
            }
            
            // 8. Aplicar capitalização (universal, funciona em todos os idiomas)
            if (isAllCaps(token.originalWord)) {
                if (score > 0) score += 0.733;
                else score -= 0.733;
            }
            
            scores.add(score);
        }
        
        // 6. Aplicar pontuação
        int exclamationCount = countExclamations(text);
        if (exclamationCount > 0 && sum(scores) > 0) {
            double amp = Math.min(exclamationCount, 4) * 0.292;
            // Distribuir amplificação
            for (int i = 0; i < scores.size(); i++) {
                if (scores.get(i) > 0) {
                    scores.set(i, scores.get(i) + amp / scores.size());
                }
            }
        }
        
        // 7. Calcular score composto (fórmula VADER)
        double sumScores = scores.stream().mapToDouble(Double::doubleValue).sum();
        double compound = sumScores / Math.sqrt(sumScores * sumScores + 15.0);
        
        // 8. Calcular proporções
        double totalAbs = scores.stream().mapToDouble(Math::abs).sum();
        double pos = totalAbs > 0 ? 
            scores.stream().filter(s -> s > 0).mapToDouble(Double::doubleValue).sum() / totalAbs : 0.0;
        double neg = totalAbs > 0 ?
            scores.stream().filter(s -> s < 0).mapToDouble(Math::abs).sum() / totalAbs : 0.0;
        double neu = 1.0 - pos - neg;
        
        return new SentimentResult(pos, neg, neu, compound);
    }
}
```

### 5.3 Estrutura de Recursos (JSON) - Compatível com Setup Multilíngue

**IMPORTANTE:** Esta estrutura é **retrocompatível** com o formato atual. Novos campos são opcionais e não quebram o parser existente.

```json
{
  "_metadata": {
    "languages": ["pt", "en", "de", "es", "fr"],
    "source": "Manual curation + VADER-inspired rules",
    "last_updated": "2025-01-25"
  },
  "pt": {
    "positive": ["bom", "ótimo", "excelente", "maravilhoso", ...],
    "negative": ["ruim", "terrível", "horrível", "péssimo", ...],
    "intensifiers": {
      "muito": 1.25,
      "extremamente": 1.5,
      "super": 1.25,
      "totalmente": 1.5,
      "completamente": 1.5,
      "absolutamente": 1.5,
      "realmente": 1.25,
      "pouco": 0.5,
      "ligeiramente": 0.5,
      "um pouco": 0.5,
      "mais ou menos": 0.75
    },
    "negators": ["não", "nunca", "jamais", "nem", "nenhum", "nenhuma"],
    "contrast": ["mas", "porém", "contudo", "todavia", "entretanto", "no entanto"]
  },
  "en": {
    "positive": ["good", "excellent", "amazing", "wonderful", ...],
    "negative": ["bad", "terrible", "awful", "horrible", ...],
    "intensifiers": {
      "very": 1.25,
      "extremely": 1.5,
      "absolutely": 1.5,
      "completely": 1.5,
      "totally": 1.5,
      "really": 1.25,
      "super": 1.25,
      "slightly": 0.5,
      "somewhat": 0.5,
      "kind of": 0.75,
      "sort of": 0.75
    },
    "negators": ["not", "no", "never", "n't", "neither", "nor"],
    "contrast": ["but", "however", "although", "though", "yet", "nevertheless"]
  },
  "de": {
    "positive": ["gut", "großartig", "ausgezeichnet", "wunderbar", ...],
    "negative": ["schlecht", "schrecklich", "furchtbar", "schlimm", ...],
    "intensifiers": {
      "sehr": 1.25,
      "extrem": 1.5,
      "absolut": 1.5,
      "völlig": 1.5,
      "total": 1.5,
      "wirklich": 1.25,
      "super": 1.25,
      "etwas": 0.5,
      "ein wenig": 0.5,
      "ziemlich": 0.75
    },
    "negators": ["nicht", "nie", "niemals", "kein", "keine", "keines"],
    "contrast": ["aber", "jedoch", "trotzdem", "dennoch", "allerdings"]
  },
  "es": {
    "positive": ["bueno", "excelente", "increíble", "maravilloso", ...],
    "negative": ["malo", "terrible", "horrible", "pésimo", ...],
    "intensifiers": {
      "muy": 1.25,
      "extremadamente": 1.5,
      "absolutamente": 1.5,
      "completamente": 1.5,
      "totalmente": 1.5,
      "realmente": 1.25,
      "super": 1.25,
      "poco": 0.5,
      "ligeramente": 0.5,
      "un poco": 0.5,
      "más o menos": 0.75
    },
    "negators": ["no", "nunca", "jamás", "ni", "ningún", "ninguna"],
    "contrast": ["pero", "sin embargo", "aunque", "no obstante", "empero"]
  },
  "fr": {
    "positive": ["bon", "excellent", "incroyable", "merveilleux", ...],
    "negative": ["mauvais", "terrible", "affreux", "horrible", ...],
    "intensifiers": {
      "très": 1.25,
      "extrêmement": 1.5,
      "absolument": 1.5,
      "complètement": 1.5,
      "totalement": 1.5,
      "vraiment": 1.25,
      "super": 1.25,
      "légèrement": 0.5,
      "un peu": 0.5,
      "assez": 0.75
    },
    "negators": ["ne", "pas", "jamais", "ni", "aucun", "aucune", "rien"],
    "contrast": ["mais", "cependant", "pourtant", "néanmoins", "toutefois"]
  }
}
```

**Notas de Compatibilidade:**
- Campos `intensifiers`, `negators`, e `contrast` são **opcionais**
- O parser atual ignora campos desconhecidos (linha 94: `reader.skipValue()`)
- Idiomas sem esses campos funcionam normalmente (sem regras avançadas)
- Fallback para inglês mantido quando idioma não disponível

### 5.4 Valores de Score no Léxico

**Recomendação:** Usar escala similar ao VADER (-4 a +4) ou simplificada (-2 a +2)

**Exemplo:**
```json
{
  "word_scores": {
    "pt": {
      "excelente": 3.1,
      "ótimo": 2.5,
      "bom": 1.9,
      "ok": 0.4,
      "ruim": -1.9,
      "terrível": -2.5,
      "péssimo": -3.0
    }
  }
}
```

---

## 6. Constantes e Parâmetros Críticos

### 6.1 VADER Constants

```java
public class VADERConstants {
    // Normalização
    public static final double ALPHA = 15.0;
    
    // Amplificação de pontuação
    public static final double EXCLAMATION_AMP = 0.292;
    public static final double QUESTION_AMP = 0.18;
    public static final int MAX_PUNCTUATION = 4;
    
    // Capitalização
    public static final double CAPS_BOOST = 0.733;
    
    // Janela de contexto
    public static final int INTENSIFIER_WINDOW = 2;
    public static final int NEGATOR_WINDOW = 3;
}
```

### 6.2 Valores de Intensificadores - Multilíngue

**IMPORTANTE:** Estes valores devem ser carregados do JSON por idioma, não hardcoded.

**Valores Recomendados por Idioma:**

```java
// Português (pt)
"muito": 1.25, "extremamente": 1.5, "super": 1.25, "totalmente": 1.5,
"completamente": 1.5, "absolutamente": 1.5, "realmente": 1.25,
"pouco": 0.5, "ligeiramente": 0.5, "um pouco": 0.5, "mais ou menos": 0.75

// Inglês (en)
"very": 1.25, "extremely": 1.5, "absolutely": 1.5, "completely": 1.5,
"totally": 1.5, "really": 1.25, "super": 1.25,
"slightly": 0.5, "somewhat": 0.5, "kind of": 0.75, "sort of": 0.75

// Alemão (de)
"sehr": 1.25, "extrem": 1.5, "absolut": 1.5, "völlig": 1.5,
"total": 1.5, "wirklich": 1.25, "super": 1.25,
"etwas": 0.5, "ein wenig": 0.5, "ziemlich": 0.75

// Espanhol (es)
"muy": 1.25, "extremadamente": 1.5, "absolutamente": 1.5,
"completamente": 1.5, "totalmente": 1.5, "realmente": 1.25, "super": 1.25,
"poco": 0.5, "ligeramente": 0.5, "un poco": 0.5, "más o menos": 0.75

// Francês (fr)
"très": 1.25, "extrêmement": 1.5, "absolument": 1.5,
"complètement": 1.5, "totalement": 1.5, "vraiment": 1.25, "super": 1.25,
"légèrement": 0.5, "un peu": 0.5, "assez": 0.75
```

**Implementação:**
```java
// Carregar do JSON, não hardcode
private Map<String, Double> loadIntensifiers(JsonReader reader, String language) {
    Map<String, Double> intensifiers = new HashMap<>();
    // Ler do JSON por idioma
    return intensifiers;
}
```

---

## 7. Testes e Validação

### 7.1 Casos de Teste Críticos - Multilíngue

```java
@Test
public void testNegationMultilingual() {
    // Português
    double score1 = analyzer.analyze("não é bom", "pt");
    double score2 = analyzer.analyze("é bom", "pt");
    assertTrue(score1 < 0);
    assertTrue(score2 > 0);
    
    // Inglês
    double score3 = analyzer.analyze("not good", "en");
    double score4 = analyzer.analyze("good", "en");
    assertTrue(score3 < 0);
    assertTrue(score4 > 0);
    
    // Alemão
    double score5 = analyzer.analyze("nicht gut", "de");
    double score6 = analyzer.analyze("gut", "de");
    assertTrue(score5 < 0);
    assertTrue(score6 > 0);
    
    // Espanhol
    double score7 = analyzer.analyze("no es bueno", "es");
    double score8 = analyzer.analyze("es bueno", "es");
    assertTrue(score7 < 0);
    assertTrue(score8 > 0);
    
    // Francês
    double score9 = analyzer.analyze("pas bon", "fr");
    double score10 = analyzer.analyze("bon", "fr");
    assertTrue(score9 < 0);
    assertTrue(score10 > 0);
}

@Test
public void testIntensifiersMultilingual() {
    // Português
    double score1 = analyzer.analyze("bom", "pt");
    double score2 = analyzer.analyze("muito bom", "pt");
    assertTrue(score2 > score1);
    
    // Inglês
    double score3 = analyzer.analyze("good", "en");
    double score4 = analyzer.analyze("very good", "en");
    assertTrue(score4 > score3);
    
    // Alemão
    double score5 = analyzer.analyze("gut", "de");
    double score6 = analyzer.analyze("sehr gut", "de");
    assertTrue(score6 > score5);
}

@Test
public void testLanguageNormalization() {
    // pt-BR e pt-PT devem usar mesmo dicionário
    double score1 = analyzer.analyze("bom", "pt-BR");
    double score2 = analyzer.analyze("bom", "pt-PT");
    assertEquals(score1, score2, 0.001);
}

@Test
public void testFallbackToEnglish() {
    // Idioma não suportado deve usar inglês
    double score = analyzer.analyze("good", "ja"); // Japonês não suportado
    assertTrue(score > 0); // Deve funcionar com fallback para inglês
}

@Test
public void testPunctuationUniversal() {
    // Pontuação funciona em todos os idiomas
    double score1 = analyzer.analyze("ótimo", "pt");
    double score2 = analyzer.analyze("ótimo!!!", "pt");
    assertTrue(score2 > score1);
    
    double score3 = analyzer.analyze("great", "en");
    double score4 = analyzer.analyze("great!!!", "en");
    assertTrue(score4 > score3);
}

@Test
public void testCapitalizationUniversal() {
    // Capitalização funciona em todos os idiomas
    double score1 = analyzer.analyze("ótimo", "pt");
    double score2 = analyzer.analyze("ÓTIMO", "pt");
    assertTrue(score2 > score1);
    
    double score3 = analyzer.analyze("great", "en");
    double score4 = analyzer.analyze("GREAT", "en");
    assertTrue(score4 > score3);
}
```

### 7.2 Benchmark com SAEval

1. Preparar datasets de teste
2. Executar análise em cada texto
3. Comparar com labels verdadeiros
4. Calcular métricas (accuracy, F1, etc.)
5. Comparar com VADER/TextBlob

---

## 8. Conclusão

### 8.1 Resumo das Diferenças

| Característica | VADER | TextBlob Pattern | TextBlob NaiveBayes | Implementação Atual |
|----------------|-------|------------------|---------------------|---------------------|
| **Base** | Lexicon + Rules | Lexicon | ML (Naive Bayes) | Lexicon |
| **Intensificadores** | ✅ Sim | ❌ Não | ❌ Não | ❌ Não |
| **Negação** | ✅ Sim | ❌ Não | ⚠️ Parcial | ❌ Não |
| **Pontuação** | ✅ Sim | ❌ Não | ❌ Não | ❌ Não |
| **Capitalização** | ✅ Sim | ❌ Não | ❌ Não | ❌ Não |
| **Normalização** | Fórmula complexa | Média simples | Probabilidades | Fórmula simples |
| **Multi-idioma** | ❌ Principalmente EN | ⚠️ Limitado | ⚠️ Limitado | ✅ Sim |

### 8.2 Recomendações Finais - Multilíngue

1. **Implementar regras do VADER mantendo multi-idioma completo**
   - ✅ Preservar estrutura JSON atual (retrocompatível)
   - ✅ Adicionar campos opcionais (intensifiers, negators, contrast)
   - ✅ Manter fallback para inglês
   - ✅ Manter normalização de idioma (pt-BR -> pt)

2. **Começar com negação e intensificadores multilíngues** (maior impacto)
   - Definir listas completas para pt, en, de, es, fr
   - Testar cada idioma separadamente
   - Validar fallback quando recursos não disponíveis

3. **Adicionar pontuação e capitalização** (universal, funciona em todos os idiomas)
   - Não requer configuração por idioma
   - Implementar uma vez, funciona para todos

4. **Usar fórmula de normalização do VADER** (universal)
   - Mesma fórmula para todos os idiomas
   - Pode ajustar constantes baseado em testes multilíngues

5. **Criar testes de benchmark multilíngues**
   - Testar cada idioma suportado
   - Validar fallback
   - Comparar com VADER/TextBlob por idioma

**Checklist de Compatibilidade Multilíngue:**
- ✅ Estrutura JSON retrocompatível
- ✅ Parser ignora campos desconhecidos
- ✅ Fallback para inglês implementado
- ✅ Normalização de idioma (pt-BR -> pt)
- ✅ TextProcessor já suporta múltiplos idiomas
- ✅ Regras universais (pontuação, capitalização)
- ✅ Regras específicas por idioma (negação, intensificadores)

### 8.3 Próximos Passos

1. ✅ Documentação técnica completa (este documento)
2. ⏳ Implementar negação
3. ⏳ Implementar intensificadores
4. ⏳ Implementar processamento de pontuação
5. ⏳ Implementar capitalização
6. ⏳ Atualizar fórmula de normalização
7. ⏳ Criar testes de benchmark
8. ⏳ Comparar resultados antes/depois

---

## Referências

- [VADER GitHub](https://github.com/cjhutto/vaderSentiment)
- [VADER Paper](https://ojs.aaai.org/index.php/ICWSM/article/view/14550)
- [TextBlob Documentation](https://textblob.readthedocs.io/)
- [SAEval Benchmark](https://github.com/lizaijing/SAEval-Benchmark)

