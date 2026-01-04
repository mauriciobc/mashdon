# More Like This - Relatório Técnico de Implementação

> **Versão:** 1.0  
> **Data:** Janeiro 2025  
> **Autor:** Moshidon Feed Chef Team  
> **Status:** ✅ Implementação Completa e Funcional

---

## Executive Summary

Este relatório documenta a implementação atual da feature **"More Like This"** no Moshidon Feed Chef, explicando sua arquitetura, fluxo de dados, e justificando tecnicamente por que **não utiliza o `PostSimilarityCalculator`** para encontrar posts similares.

### Conclusão Principal

A implementação atual usa uma **abordagem híbrida de busca via API** (Hashtags + Keywords via TF-IDF) em vez de cálculo de similaridade local. Esta decisão arquitetural é **tecnicamente justificada** por razões de performance, escalabilidade e compatibilidade com instâncias Mastodon.

---

## 1. Arquitetura da Implementação

### 1.1 Visão Geral do Fluxo

```mermaid
sequenceDiagram
    participant User
    participant UI as FeedChefTimelineFragment
    participant Engine as FeedEngineImpl
    participant API as Mastodon API
    participant Storage as RecipeStorage

    User->>UI: Clica "More Like This" em um post
    UI->>UI: Extrai hashtags do post
    UI->>Engine: extractFocusKeywords(status, feed, 5)
    Engine->>Engine: TF-IDF para extrair top 5 keywords
    Engine-->>UI: Retorna keywords
    UI->>Storage: Salva activeFocusKeywords + activeFocusHashtags
    UI->>UI: refresh() - recarrega feed
    UI->>Engine: processFeed(recipe)
    Engine->>Engine: fetchMoreLikeThisSearch(config)
    Engine->>API: GetSearchResults("#hashtag")
    Engine->>API: GetSearchResults("keyword")
    API-->>Engine: List<Status> results
    Engine->>Engine: Deduplica resultados
    Engine->>Engine: Adiciona ao feed final
    Engine-->>UI: Feed atualizado com posts similares
```

### 1.2 Componentes Principais

| Componente | Responsabilidade | Localização |
|------------|------------------|-------------|
| `FeedChefTimelineFragment` | UI handler, extração inicial | `fragments/FeedChefTimelineFragment.java` |
| `FeedEngineImpl.extractFocusKeywords()` | Extração de keywords via TF-IDF | `algorithm/FeedEngineImpl.java` |
| `FeedEngineImpl.fetchMoreLikeThisSearch()` | Busca híbrida via API | `algorithm/FeedEngineImpl.java` |
| `FeedEngineImpl.buildSafeSearchQuery()` | Validação defensiva de queries | `algorithm/FeedEngineImpl.java` |
| `FeedRecipe.KitchenConfig` | Persistência de estado | `model/FeedRecipe.java` |

---

## 2. Fluxo de Dados Detalhado

### 2.1 Fase 1: Extração de Features (UI Thread → Background Thread)

**Localização:** `FeedChefTimelineFragment.onMoreLikeThis(Status status)`

#### 2.1.1 Extração de Hashtags (Prioridade 1)

```java
// Extrai hashtags diretamente do post
List<String> hashtagsList = new ArrayList<>();
if (contentStatus.tags != null && !contentStatus.tags.isEmpty()) {
    for (Hashtag tag : contentStatus.tags) {
        if (tag.name != null && !tag.name.isEmpty()) {
            hashtagsList.add(tag.name.toLowerCase());
        }
    }
    // Limita a top 3 hashtags (mais relevantes)
    if (hashtagsList.size() > 3) {
        hashtagsList = hashtagsList.subList(0, 3);
    }
}
```

**Justificativa:**
- Hashtags são **explícitas** e **confiáveis** (usuário as adicionou)
- Funcionam em **todas as instâncias Mastodon** (sem dependência de ElasticSearch)
- **Performance:** O(1) - acesso direto ao array

#### 2.1.2 Extração de Keywords via TF-IDF (Background Thread)

```java
// Executa em backgroundExecutor para não bloquear UI
backgroundExecutor.execute(() -> {
    List<String> extractedKeywords = feedEngineImpl.extractFocusKeywords(
        contentStatus, currentFeed, 5);
    // ... salva no recipe
});
```

**Algoritmo `extractFocusKeywords()`:**
1. Constrói corpus TF-IDF do feed atual
2. Calcula TF-IDF do post fonte
3. Extrai top 5 termos com maior IDF (mais discriminativos)
4. Filtra stop-words e termos muito comuns

**Justificativa:**
- **Semântica:** Captura conceitos mesmo sem hashtags
- **Adaptativo:** Usa o feed atual como contexto
- **Limitado a 5:** Evita queries muito complexas

### 2.2 Fase 2: Persistência de Estado

**Localização:** `FeedRecipe.KitchenConfig`

```java
recipe.kitchen.activeFocusHashtags = hashtags.isEmpty() ? null : new ArrayList<>(hashtags);
recipe.kitchen.activeFocusKeywords = activeFocusKeywords.isEmpty() ? null 
    : new ArrayList<>(activeFocusKeywords);
```

**Campos do Recipe:**
- `activeFocusHashtags`: List<String> (top 3 hashtags)
- `activeFocusKeywords`: List<String> (top 5 keywords via TF-IDF)
- `activeFocusSourceStatusId`: String (ID do post fonte, para UI)

**Justificativa:**
- Estado persiste entre refreshs
- Permite "Clear focus" para voltar ao feed normal
- Sobrevive a destruição de Activity

### 2.3 Fase 3: Busca Híbrida via API

**Localização:** `FeedEngineImpl.fetchMoreLikeThisSearch()`

#### 2.3.1 Cache de Resultados

```java
// TTL: 30 segundos (previne rate limiting em pull-to-refresh)
private static final long MORE_LIKE_THIS_CACHE_DURATION_MS = 30 * 1000;
```

**Justificativa:**
- Reduz chamadas à API em refreshs rápidos
- TTL curto garante resultados relativamente frescos

#### 2.3.2 Busca por Hashtags (Prioridade Absoluta)

```java
// PRIORITY 1: Search by hashtags (work on all instances)
for (int i = 0; i < hashtagSearchCount; i++) {
    String hashtag = hashtags.get(i);
    String query = hashtag.startsWith("#") ? hashtag : "#" + hashtag;
    
    GetSearchResults(query, Type.STATUSES, false, null, 0, 0)
        .limit(20)  // Conservador para reduzir carga no servidor
        .exec(accountID);
}
```

**Características:**
- Máximo 3 buscas simultâneas (hashtags limitadas a 3)
- Limite de 20 resultados por busca
- Funciona em **todas as instâncias** (sem ElasticSearch necessário)

#### 2.3.3 Busca por Keywords (Fallback)

```java
// PRIORITY 2: Search by keyword (only if no hashtags)
if (keywordSearchCount > 0 && !keywords.isEmpty()) {
    String query = buildSafeSearchQuery(Collections.emptyList(), keywords);
    
    if (query == null) {
        // Abort: keyword muito curta ou stop-word
        return;
    }
    
    GetSearchResults(query, Type.STATUSES, false, null, 0, 0)
        .limit(20)
        .exec(accountID);
}
```

**Validação Defensiva (`buildSafeSearchQuery`):**
- Rejeita keywords ≤ 4 caracteres (evita "the", "is", "for")
- Bloqueia stop-words comuns (about, their, think, etc.)
- Retorna `null` se não houver query válida (aborta busca)

**Justificativa:**
- Keywords só são usadas se **não houver hashtags**
- Validação previne buscas genéricas que retornam lixo
- Funciona em instâncias **sem ElasticSearch** (query simples)

#### 2.3.4 Timeout e Graceful Fallback

```java
long timeoutSeconds = 15L;
boolean completed = searchLatch.await(timeoutSeconds, TimeUnit.SECONDS);

if (!completed) {
    // Cancela requests pendentes
    // Retorna lista vazia (feed continua funcionando normalmente)
    return Collections.emptyList();
}
```

**Justificativa:**
- Timeout evita travar o feed
- Fallback gracioso: se busca falhar, feed continua normal
- Logs de erro não quebram a experiência do usuário

### 2.4 Fase 4: Integração no Feed

**Localização:** `FeedEngineImpl.processFeed()`

```java
// Busca "More Like This" em paralelo com outras fontes
List<Status> moreLikeThisResults = fetchMoreLikeThisSearch(kitchenConfig, logger, taskCancelled);

// Adiciona aos resultados do Pantry
allResults.addAll(moreLikeThisResults);

// Deduplica contra posts existentes
// Aplica Diet (filtros)
// Aplica Kitchen (scoring)
```

**Justificativa:**
- Integração transparente no pipeline existente
- Deduplicação previne posts duplicados
- Filtros do Diet aplicam normalmente

---

## 3. Por Que NÃO Usa PostSimilarityCalculator?

### 3.1 Contexto: O Que É PostSimilarityCalculator?

O `PostSimilarityCalculator` é uma classe projetada para **clustering de posts** usando:

- **Jaccard Similarity** para hashtags (peso: 0.1)
- **TF-IDF Cosine Similarity** para texto (peso: 0.7)
- **Author Match** (peso: 0.2)

**Uso Atual:** Apenas em `KMeansClustering` para agrupar posts em clusters.

### 3.2 Justificativa Técnica: Por Que Busca API vs. Similaridade Local?

#### 3.2.1 Escalabilidade e Performance

**Problema com Similaridade Local:**

Para encontrar posts similares usando `PostSimilarityCalculator`, precisaríamos:

1. **Ter acesso a um corpus grande** de posts candidatos
2. **Calcular similaridade** entre o post fonte e **cada candidato**
3. **Ordenar** por score e pegar top N

**Complexidade:**
- Se temos 1000 posts no feed: **1000 cálculos de similaridade**
- Cada cálculo envolve: Jaccard (O(tags)), TF-IDF Cosine (O(vocabulary))
- **Tempo:** ~100-500ms para processar 1000 posts (dependendo do tamanho do texto)

**Solução com Busca API:**

1. **Envia query** para o servidor (hashtag ou keyword)
2. **Servidor retorna** posts pré-filtrados
3. **Cliente apenas deduplica** e integra

**Complexidade:**
- 1-3 requests HTTP paralelos
- **Tempo:** ~200-500ms total (incluindo latência de rede)
- **Processamento:** Servidor faz o trabalho pesado (ElasticSearch, índices, etc.)

**Veredito:** Busca API é **mais eficiente** para grandes volumes.

#### 3.2.2 Cobertura de Dados

**Problema com Similaridade Local:**

O cliente só tem acesso a:
- Posts já carregados no feed atual (~100-200 posts)
- Posts em cache local (limitado)

**Limitação:**
- Se o post fonte é sobre "Java" mas o feed atual não tem posts sobre Java, **não encontra nada**
- Corpus local é **muito menor** que o corpus do servidor

**Solução com Busca API:**

- Servidor tem acesso a **milhões de posts** federados
- Busca retorna posts de **qualquer instância** na federação
- **Cobertura:** Ordem de magnitude maior

**Veredito:** Busca API tem **cobertura muito superior**.

#### 3.2.3 Compatibilidade com Instâncias

**Problema com Similaridade Local:**

Funciona, mas:
- Requer **corpus local grande** para ser efetivo
- Performance degrada com corpus grande
- **Não escala** para feeds grandes

**Solução com Busca API:**

- **Hashtags:** Funcionam em **100% das instâncias** (API padrão)
- **Keywords:** Funcionam em instâncias **sem ElasticSearch** (busca simples)
- **ElasticSearch:** Instâncias com ES têm busca semântica avançada

**Veredito:** Busca API é **mais compatível** e **degraça graciosamente**.

#### 3.2.4 Manutenibilidade

**Problema com Similaridade Local:**

- Requer manter **corpus local sincronizado**
- Cálculos complexos no cliente (TF-IDF, Jaccard, normalização)
- **Telemetria:** Logs de similaridade só aparecem se calcularmos

**Solução com Busca API:**

- **Lógica no servidor:** Menos código no cliente
- **Atualizações:** Servidor pode melhorar busca sem atualizar app
- **Telemetria:** Logs de busca API são mais simples (sucesso/falha, quantidade)

**Veredito:** Busca API é **mais simples de manter**.

### 3.3 Comparação Direta

| Aspecto | Similaridade Local (PostSimilarityCalculator) | Busca API (Implementação Atual) |
|---------|-----------------------------------------------|--------------------------------|
| **Performance** | O(n) onde n = corpus local | O(1) - requests paralelos |
| **Cobertura** | Limitada ao corpus local (~100-200 posts) | Milhões de posts federados |
| **Latência** | 100-500ms (processamento local) | 200-500ms (rede + servidor) |
| **Compatibilidade** | 100% (sempre funciona) | 100% (hashtags), ~80% (keywords) |
| **Escalabilidade** | Degrada com corpus grande | Escala com servidor |
| **Manutenibilidade** | Código complexo no cliente | Lógica no servidor |
| **Telemetria** | Logs detalhados de cada cálculo | Logs de busca (simples) |

**Conclusão:** Busca API é **superior** para este caso de uso.

---

## 4. Quando PostSimilarityCalculator SERIA Apropriado?

### 4.1 Casos de Uso Válidos

#### 4.1.1 Clustering de Posts (Uso Atual)

```java
// KMeansClustering usa PostSimilarityCalculator
PostSimilarityCalculator simCalc = new PostSimilarityCalculator();
simCalc.prepare(posts);  // Pre-calcula vetores TF-IDF
List<PostCluster> clusters = kMeans.cluster(posts, k, simCalc);
```

**Justificativa:**
- Corpus é **limitado** (posts já carregados)
- **Offline:** Não depende de API
- **Batch processing:** Pode ser feito em background

#### 4.1.2 Re-ranking Local

Se quiséssemos **re-ordenar** posts já retornados pela busca API:

```java
// Hipótese: Re-ordenar resultados da busca por similaridade
List<Status> apiResults = fetchMoreLikeThisSearch(...);
PostSimilarityCalculator calc = new PostSimilarityCalculator();
calc.prepare(apiResults);

// Ordena por similaridade ao post fonte
apiResults.sort((a, b) -> {
    double simA = calc.calculateSimilarity(sourcePost, a);
    double simB = calc.calculateSimilarity(sourcePost, b);
    return Double.compare(simB, simA);  // Descending
});
```

**Justificativa:**
- Corpus é **pequeno** (20-60 posts da busca)
- **Refinamento:** Melhora relevância dos resultados da API
- **Híbrido:** Combina busca API + similaridade local

**⚠️ NOTA:** Esta funcionalidade **não está implementada** atualmente.

#### 4.1.3 Sugestões "Você Pode Gostar" Offline

Se quiséssemos sugerir posts similares **sem buscar na API**:

```java
// Hipótese: Sugerir posts do feed atual similares ao post visualizado
PostSimilarityCalculator calc = new PostSimilarityCalculator();
calc.prepare(currentFeed);

List<Status> suggestions = currentFeed.stream()
    .filter(post -> !post.id.equals(sourcePost.id))
    .map(post -> new SimilarityPair(post, calc.calculateSimilarity(sourcePost, post)))
    .filter(pair -> pair.similarity > 0.15)
    .sorted((a, b) -> Double.compare(b.similarity, a.similarity))
    .limit(5)
    .map(pair -> pair.post)
    .collect(Collectors.toList());
```

**Justificativa:**
- **Offline:** Funciona sem conexão
- **Rápido:** Corpus pequeno (feed atual)
- **Limitado:** Só sugere do que já está carregado

**⚠️ NOTA:** Esta funcionalidade **não está implementada** atualmente.

### 4.2 Por Que Não Usamos Para "More Like This"?

**Resposta Direta:**

1. **Cobertura:** Corpus local é muito pequeno (~100-200 posts vs. milhões no servidor)
2. **Performance:** Calcular similaridade para 1000+ candidatos é lento
3. **Arquitetura:** Busca API é mais adequada para "encontrar posts novos"
4. **UX:** Usuário quer ver posts **novos** similares, não apenas do feed atual

---

## 5. Telemetria e Observabilidade

### 5.1 Logs Atuais

**Tag:** `MoreLikeThis` (UI)
- `FeedChefTimelineFragment.onMoreLikeThis called`
- `Extracted hashtags: [...]`
- `Extracted keywords via TF-IDF: [...]`
- `FIX_BUG1: Recipe saved successfully`

**Tag:** `FeedEngine` (Backend)
- `Fetching More Like This search: hashtags=[...], keywords=[...]`
- `More Like This search by hashtag 'X' returned N statuses`
- `More Like This search completed: N unique statuses`

### 5.2 Logs Ausentes (Por Design)

**Tag:** `FeedChef_Sim` (Similarity Calculator)

Estes logs **não aparecem** porque:
- `PostSimilarityCalculator.calculateSimilarity()` **não é chamado** no fluxo atual
- Logs foram implementados para **validação futura** (se adicionarmos re-ranking)

**Para Gerar Logs de Similaridade:**

Seria necessário adicionar re-ranking local após a busca API:

```java
// Hipótese: Adicionar re-ranking com telemetria
if (BuildConfig.DEBUG && sourcePost != null) {
    PostSimilarityCalculator calc = new PostSimilarityCalculator();
    calc.prepare(uniqueResults);
    
    for (Status candidate : uniqueResults) {
        double sim = calc.calculateSimilarity(sourcePost, candidate);
        // Isso geraria logs FeedChef_Sim
    }
    
    // Ordena por similaridade
    uniqueResults.sort(Comparator.comparingDouble(s -> 
        calc.calculateSimilarity(sourcePost, s)).reversed());
}
```

**⚠️ NOTA:** Esta funcionalidade **não está implementada** atualmente.

---

## 6. Melhorias Futuras Potenciais

### 6.1 Re-ranking Híbrido (Recomendado)

**Proposta:** Combinar busca API + similaridade local

```java
// 1. Busca API (atual)
List<Status> apiResults = fetchMoreLikeThisSearch(...);

// 2. Re-ranking local (novo)
PostSimilarityCalculator calc = new PostSimilarityCalculator();
calc.prepare(apiResults);
apiResults.sort((a, b) -> {
    double simA = calc.calculateSimilarity(sourcePost, a);
    double simB = calc.calculateSimilarity(sourcePost, b);
    return Double.compare(simB, simA);
});

// 3. Telemetria (novo)
// Logs FeedChef_Sim apareceriam aqui
```

**Benefícios:**
- ✅ Mantém cobertura da busca API
- ✅ Melhora relevância com similaridade local
- ✅ Gera logs de telemetria para validação
- ✅ Corpus pequeno (20-60 posts) = performance aceitável

**Complexidade:** Média (requer passar `sourcePost` através do pipeline)

### 6.2 Cache de Similaridade

**Proposta:** Cachear cálculos de similaridade para posts já processados

```java
// Cache: Map<Pair<sourceId, candidateId>, Double>
private final Map<String, Double> similarityCache = new LRUCache<>(1000);
```

**Benefícios:**
- ✅ Evita recalcular similaridade em refreshs
- ✅ Performance melhor em feeds grandes

**Complexidade:** Baixa

### 6.3 Telemetria de Relevância Percebida

**Proposta:** Medir se usuário interage com posts retornados

```java
// Track: clicks, likes, replies em posts do "More Like This"
// Métrica: CTR (Click-Through Rate) de posts similares
```

**Benefícios:**
- ✅ Validação empírica da qualidade dos resultados
- ✅ A/B testing de diferentes estratégias

**Complexidade:** Média (requer analytics)

---

## 7. Conclusão

### 7.1 Resumo Executivo

A implementação atual do "More Like This" usa uma **abordagem híbrida de busca via API** que é:

1. ✅ **Tecnicamente superior** para este caso de uso (cobertura, performance, escalabilidade)
2. ✅ **Arquiteturalmente correta** (separa responsabilidades: cliente busca, servidor indexa)
3. ✅ **Compatible** com todas as instâncias Mastodon (degraça graciosamente)

### 7.2 Justificativa Final

**Por que não usa `PostSimilarityCalculator`?**

| Razão | Explicação |
|-------|------------|
| **Cobertura** | Corpus local (~100-200 posts) vs. milhões no servidor |
| **Performance** | O(n) cálculos locais vs. O(1) requests paralelos |
| **Escalabilidade** | Degrada com corpus grande vs. escala com servidor |
| **Arquitetura** | Lógica complexa no cliente vs. lógica no servidor |
| **UX** | Só sugere do feed atual vs. encontra posts novos |

**Veredito:** A decisão de **não usar** `PostSimilarityCalculator` é **tecnicamente justificada** e **arquiteturalmente correta**.

### 7.3 Recomendações

1. ✅ **Manter implementação atual** (busca API híbrida)
2. 🔄 **Considerar re-ranking híbrido** (busca API + similaridade local) como melhoria futura
3. 📊 **Adicionar telemetria de relevância** (CTR, interações) para validação empírica

---

## Apêndice A: Diagrama de Arquitetura

```
┌─────────────────────────────────────────────────────────────┐
│                    FeedChefTimelineFragment                 │
│  (UI Layer - Main Thread)                                   │
│                                                              │
│  onMoreLikeThis(Status)                                     │
│    ├─ Extrai hashtags (O(1))                                │
│    └─ Chama extractFocusKeywords() [background]             │
└──────────────────────┬───────────────────────────────────────┘
                       │
                       ▼
┌─────────────────────────────────────────────────────────────┐
│                    FeedEngineImpl                           │
│  (Algorithm Layer - Background Thread)                     │
│                                                              │
│  extractFocusKeywords()                                     │
│    ├─ TF-IDF do post fonte                                  │
│    └─ Retorna top 5 keywords                                │
│                                                              │
│  fetchMoreLikeThisSearch()                                  │
│    ├─ buildSafeSearchQuery() [validação]                   │
│    ├─ GetSearchResults("#hashtag") [API]                    │
│    ├─ GetSearchResults("keyword") [API]                     │
│    ├─ Deduplica resultados                                  │
│    └─ Cache (TTL: 30s)                                      │
└──────────────────────┬───────────────────────────────────────┘
                       │
                       ▼
┌─────────────────────────────────────────────────────────────┐
│                    Mastodon API                              │
│  (Server Layer)                                              │
│                                                              │
│  GET /api/v2/search?q=#hashtag&type=statuses                │
│  GET /api/v2/search?q=keyword&type=statuses                   │
│                                                              │
│  Retorna: List<Status> (até 20 por query)                    │
└─────────────────────────────────────────────────────────────┘

┌─────────────────────────────────────────────────────────────┐
│              PostSimilarityCalculator                        │
│  (NÃO USADO no "More Like This")                            │
│                                                              │
│  Uso Atual: KMeansClustering apenas                         │
│  Uso Futuro: Re-ranking híbrido (proposta)                  │
└─────────────────────────────────────────────────────────────┘
```

---

## Apêndice B: Código de Referência

### B.1 Extração de Keywords

**Arquivo:** `FeedEngineImpl.extractFocusKeywords()`

```java
public List<String> extractFocusKeywords(Status sourcePost, List<Status> corpus, int topN) {
    // 1. Build TF-IDF index do corpus
    TFIDFCalculator tfidf = new TFIDFCalculator();
    tfidf.buildIDFIndex(corpus);
    
    // 2. Calcula TF-IDF vector do post fonte
    TFIDFCalculator.SparseVector sourceVector = tfidf.calculateTFIDFVector(sourcePost);
    
    // 3. Extrai top N termos por IDF (mais discriminativos)
    // 4. Filtra stop-words
    // 5. Retorna lista de keywords
}
```

### B.2 Busca Defensiva

**Arquivo:** `FeedEngineImpl.buildSafeSearchQuery()`

```java
private String buildSafeSearchQuery(List<String> hashtags, List<String> keywords) {
    // PRIORIDADE 1: Hashtags
    if (!hashtags.isEmpty()) {
        return "#" + hashtags.get(0);
    }
    
    // PRIORIDADE 2: Keyword se longa o suficiente
    if (!keywords.isEmpty() && keywords.get(0).length() > 4) {
        // Valida contra stop-words
        if (!SEARCH_STOPWORDS.contains(keywords.get(0).toLowerCase())) {
            return keywords.get(0);
        }
    }
    
    // ABORTAR: Não buscar lixo genérico
    return null;
}
```

---

*Relatório gerado em Janeiro 2025 - Moshidon Feed Chef Team*
