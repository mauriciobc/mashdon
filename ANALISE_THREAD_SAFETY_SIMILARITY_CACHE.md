# Análise de Thread Safety: SimilarityCache

## 📋 Resumo do Problema

O código de revisão identificou que o `SimilarityCache` não é thread-safe, pois utiliza `LinkedHashMap` (que não é thread-safe) e contadores primitivos `int` para telemetria, que podem sofrer race conditions em ambientes concorrentes.

## 🔍 Evidências Coletadas

### 1. Implementação Atual

**Arquivo:** `mastodon/src/main/java/org/joinmastodon/android/algorithm/SimilarityCache.java`

```40:44:mastodon/src/main/java/org/joinmastodon/android/algorithm/SimilarityCache.java
    private final Map<String, CachedSimilarity> cache;
    
    // Telemetry counters (only in debug builds)
    private int cacheHits = 0;
    private int cacheMisses = 0;
```

**Problemas identificados:**
- `LinkedHashMap` não é thread-safe (linha 40, inicializado na linha 69)
- Contadores `cacheHits` e `cacheMisses` são primitivos `int`, sujeitos a race conditions
- Operações como `cache.get()`, `cache.put()`, `cache.remove()`, `cache.clear()` e `cache.size()` não são sincronizadas

### 2. Uso em Contexto Multi-threaded

**Cache compartilhado globalmente:**
```31:31:mastodon/src/main/java/org/joinmastodon/android/algorithm/PostSimilarityCalculator.java
    private static final SimilarityCache similarityCache = new SimilarityCache();
```

O cache é **estático** e compartilhado entre todas as instâncias de `PostSimilarityCalculator`, o que significa que múltiplas threads podem acessá-lo simultaneamente.

**Contextos de uso identificados:**

1. **FeedEngineImpl** - Executa processamento em `ExecutorService`:
   - Linha 148-156: ThreadPoolExecutor (single-threaded, mas múltiplas instâncias podem existir)
   - Linha 333: Operações de processamento de feed executadas no executor
   - Linha 1189: Criação de `PostSimilarityCalculator` durante operações "More Like This"

2. **FeedChefTimelineFragment** - Executor separado para operações TF-IDF:
   - Linha 90-93: `backgroundExecutor` dedicado para extração de keywords
   - Linha 761: Execução de `extractFocusKeywords` em thread de background

3. **Documentação do código:**
   ```15:15:mastodon/src/main/java/org/joinmastodon/android/algorithm/SimilarityCache.java
    * - Improve performance during scroll and refresh operations
   ```
   Indica uso durante scroll e refresh, operações que tipicamente envolvem múltiplas threads no Android.

### 3. Operações Críticas Não Sincronizadas

**Método `get()` - Múltiplas operações não atômicas:**
```97:116:mastodon/src/main/java/org/joinmastodon/android/algorithm/SimilarityCache.java
    public Double get(String sourceId, String candidateId) {
        String key = makeKey(sourceId, candidateId);
        CachedSimilarity cached = cache.get(key);
        
        if (cached != null) {
            if (cached.isExpired()) {
                // Expired: remove and return null
                cache.remove(key);
                cacheMisses++;
                return null;
            }
            cacheHits++;
            logHitRatePeriodically();
            return cached.score;
        }
        
        cacheMisses++;
        logHitRatePeriodically();
        return null;
    }
```

**Riscos:**
- Race condition entre `cache.get()` e `cache.remove()`
- Incrementos de `cacheHits++` e `cacheMisses++` não são atômicos (read-modify-write)
- `logHitRatePeriodically()` lê `cache.size()` que pode estar desatualizado

**Método `put()` - Inserção não sincronizada:**
```125:128:mastodon/src/main/java/org/joinmastodon/android/algorithm/SimilarityCache.java
    public void put(String sourceId, String candidateId, double score) {
        String key = makeKey(sourceId, candidateId);
        cache.put(key, new CachedSimilarity(score, System.currentTimeMillis()));
    }
```

**Riscos:**
- `LinkedHashMap.put()` não é thread-safe
- O mecanismo LRU (`removeEldestEntry`) pode falhar sob concorrência

**Método `clear()` - Operação não atômica:**
```134:138:mastodon/src/main/java/org/joinmastodon/android/algorithm/SimilarityCache.java
    public void clear() {
        cache.clear();
        cacheHits = 0;
        cacheMisses = 0;
    }
```

**Riscos:**
- Race condition: outra thread pode modificar cache/contadores entre `clear()` e reset dos contadores

**Métodos de leitura:**
```143:154:mastodon/src/main/java/org/joinmastodon/android/algorithm/SimilarityCache.java
    public int size() {
        return cache.size();
    }
    
    /**
     * Get cache hit rate (0.0 to 1.0).
     */
    public double getHitRate() {
        int total = cacheHits + cacheMisses;
        if (total == 0) return 0.0;
        return (double) cacheHits / total;
    }
```

**Riscos:**
- Leitura de `cache.size()` pode retornar valor inconsistente
- `getHitRate()` lê contadores sem sincronização, podendo gerar valores incorretos

### 4. Testes Existentes

Os testes unitários (`SimilarityCacheTest.java`) **não incluem testes de concorrência**, focando apenas em funcionalidade single-threaded.

## 📊 Avaliação de Impacto

### Severidade: **MÉDIA a ALTA**

**Motivos:**
1. ✅ **Problema Real**: LinkedHashMap não é thread-safe conforme documentação Java
2. ✅ **Uso Concorrente**: Cache é compartilhado globalmente e usado em múltiplas threads
3. ⚠️ **Impacto Prático**: 
   - Pode causar `ConcurrentModificationException` durante iterações internas do LinkedHashMap
   - Contadores de telemetria podem estar incorretos (mas não afetam funcionalidade core)
   - Possível perda de dados no cache ou inconsistências temporárias
4. ⚠️ **Probabilidade**: 
   - Dependente da frequência de acesso concorrente
   - Scroll/refresh simultâneos aumentam probabilidade
   - Múltiplas instâncias de FeedEngineImpl aumentam risco

### Áreas Afetadas
- ✅ Single file: `SimilarityCache.java`
- ⚠️ System-wide: Cache é global e afeta todas as operações de similaridade
- ⚠️ Funcionalidade: Pode afetar cache hits/misses, mas cálculo de similaridade em si não é afetado (apenas performance)

### Riscos de Não Corrigir
1. **Crash potencial**: `ConcurrentModificationException` durante operações de cache
2. **Dados corrompidos**: Cache pode retornar valores inconsistentes ou perder entradas
3. **Telemetria incorreta**: Estatísticas de hit rate podem estar erradas (não crítico para produção)

### Riscos de Corrigir
- ⚠️ **Performance**: Sincronização adiciona overhead (mas necessário para correção)
- ✅ **Compatibilidade**: Mudança é interna, não afeta API pública

## 💡 Recomendação

### ✅ **CORRIGIR** (com algumas considerações)

**Justificativa:**
1. O problema é real e tecnicamente correto
2. Embora o impacto prático possa ser baixo (dependendo do padrão de uso), é melhor prevenir
3. A correção é relativamente simples e não quebra a API
4. Alinha com boas práticas de thread safety em Java

### Considerações Importantes

**Abordagem recomendada pela revisão:**
- Usar `Collections.synchronizedMap()` com lock explícito para iterações
- Usar `AtomicInteger` para contadores
- Adicionar sincronização explícita com `synchronized` blocks

**Alternativa (não recomendada para este caso):**
- `ConcurrentHashMap` não preserva ordem de acesso necessária para LRU
- Requeria reimplementação do mecanismo LRU (mais complexo)

### Solução Proposta (Resumo)

```java
// Contadores thread-safe
private final AtomicInteger cacheHits = new AtomicInteger(0);
private final AtomicInteger cacheMisses = new AtomicInteger(0);

// Cache sincronizado
private final Map<String, CachedSimilarity> cache;
private final Object cacheLock = new Object();

// No construtor:
this.cache = Collections.synchronizedMap(
    new LinkedHashMap<String, CachedSimilarity>(MAX_ENTRIES, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, CachedSimilarity> eldest) {
            return size() > MAX_ENTRIES;
        }
    }
);
```

**Operações críticas envolvem:**
- Wrapping de `get()`, `put()`, `remove()` em `synchronized (cacheLock)`
- Usar `cacheHits.incrementAndGet()` e `cacheMisses.incrementAndGet()`
- Sincronizar `clear()` para operação atômica

## 📝 Conclusão

O problema identificado é **válido e deve ser corrigido**. Embora o impacto imediato possa ser baixo em alguns cenários, a correção previne potenciais bugs difíceis de reproduzir e alinha o código com práticas de thread safety. A solução proposta pela revisão é apropriada e mantém a funcionalidade LRU existente.

---

**Próximo passo:** Aguardando decisão do usuário para prosseguir com a correção, ignorar o problema, ou adiar para depois.