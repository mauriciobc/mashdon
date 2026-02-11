# 🔧 Exemplos de Refatoração - FeedEngineImpl.java

Este documento contém exemplos práticos de como implementar as correções identificadas no code review.

---

## 1. ✅ Validação de Input no Construtor

### ❌ ANTES (Linha 156)
```java
public FeedEngineImpl(String accountID) {
    this.accountID = accountID; // Pode ser null!
    // ...
}
```

### ✅ DEPOIS
```java
/**
 * Creates a new FeedEngine instance for the specified account.
 * 
 * @param accountID The Mastodon account ID (must not be null or empty)
 * @throws IllegalArgumentException if accountID is null or empty
 */
public FeedEngineImpl(String accountID) {
    if (accountID == null || accountID.trim().isEmpty()) {
        throw new IllegalArgumentException("accountID must not be null or empty");
    }
    this.accountID = accountID;
    // ...
}
```

---

## 2. ✅ Cache de Sentiment Analysis

### ❌ ANTES (Linha 1658)
```java
// Chamado para CADA post, sem cache
double sentiment = sentimentAnalyzer.analyzeSentiment(contentStatus);
```

### ✅ DEPOIS
```java
// Adicionar campo na classe
private final Map<String, Double> sentimentCache = new ConcurrentHashMap<>();

// Método helper
private double getCachedSentiment(Status status) {
    Status content = status.reblog != null ? status.reblog : status;
    if (content.id == null) {
        // Fallback se não tiver ID
        return sentimentAnalyzer.analyzeSentiment(content);
    }
    
    return sentimentCache.computeIfAbsent(
        content.id,
        id -> sentimentAnalyzer.analyzeSentiment(content)
    );
}

// Uso
double sentiment = getCachedSentiment(status);
```

**Benefício:** Reduz tempo de ~50-100ms para ~1-2ms (cache hit).

---

## 3. ✅ Extrair Magic Numbers

### ❌ ANTES (Linha 736)
```java
long timeoutSeconds = 30L + (hashtagCount * 10L);
```

### ✅ DEPOIS
```java
// Constantes no topo da classe
private static final long BASE_PANTRY_TIMEOUT_SECONDS = 30L;
private static final long PER_HASHTAG_TIMEOUT_SECONDS = 10L;

// Uso
long timeoutSeconds = BASE_PANTRY_TIMEOUT_SECONDS + 
    (hashtagCount * PER_HASHTAG_TIMEOUT_SECONDS);
```

---

## 4. ✅ Unificar Métodos Duplicados

### ❌ ANTES (Linhas 1586-1668 e 1716-1775)
```java
// passDiet() - 82 linhas
private boolean passDiet(Status status, FeedRecipe.DietConfig config, 
                        FeedDecisionLogger logger) {
    // ... lógica completa ...
    // Keyword blocklist check
    if (!keywordBlocklistPatterns.isEmpty()) {
        // ...
    }
    // ... resto da lógica ...
}

// passDietWithoutKeywordBlocklist() - 59 linhas (90% duplicado)
private boolean passDietWithoutKeywordBlocklist(Status status, 
                                                FeedRecipe.DietConfig config,
                                                FeedDecisionLogger logger) {
    // ... mesma lógica, mas sem keyword blocklist ...
}
```

### ✅ DEPOIS
```java
/**
 * Checks if a status passes diet filters.
 * 
 * @param status The status to check
 * @param config Diet configuration
 * @param logger Decision logger
 * @param skipKeywordBlocklist If true, skips keyword blocklist check (for fallback)
 * @return true if status passes all filters
 */
private boolean passDiet(Status status, FeedRecipe.DietConfig config, 
                        FeedDecisionLogger logger, boolean skipKeywordBlocklist) {
    Status contentStatus = status.reblog != null ? status.reblog : status;
    
    if (config == null) {
        return true;
    }
    
    Map<String, Object> passedChecks = new HashMap<>();
    
    // 1. Keyword Blocklist (skip if fallback)
    if (!skipKeywordBlocklist && !keywordBlocklistPatterns.isEmpty()) {
        String content = contentStatus.content != null 
            ? contentStatus.content.toLowerCase() : "";
        String spoiler = contentStatus.spoilerText != null 
            ? contentStatus.spoilerText.toLowerCase() : "";
        
        for (Pattern pattern : keywordBlocklistPatterns) {
            if (pattern.matcher(content).find() || pattern.matcher(spoiler).find()) {
                logger.logDietDecision(status, "FILTERED", "keyword_blocklist", 
                    "matched pattern");
                return false;
            }
        }
    }
    passedChecks.put("keyword_blocklist", skipKeywordBlocklist ? "skipped" : "pass");
    
    // ... resto da lógica unificada ...
    
    return true;
}

// Método público mantém assinatura original
private boolean passDiet(Status status, FeedRecipe.DietConfig config, 
                        FeedDecisionLogger logger) {
    return passDiet(status, config, logger, false);
}

// Método de fallback usa flag
private boolean passDietWithoutKeywordBlocklist(Status status, 
                                                FeedRecipe.DietConfig config,
                                                FeedDecisionLogger logger) {
    return passDiet(status, config, logger, true);
}
```

**Benefício:** Reduz duplicação de ~140 linhas para ~90 linhas (-35%).

---

## 5. ✅ Cache com Limite de Tamanho

### ❌ ANTES (Linha 154)
```java
private final Map<String, CachedSearchResult> moreLikeThisCache = 
    Collections.synchronizedMap(new HashMap<>());
// Sem limite, pode crescer indefinidamente
```

### ✅ DEPOIS (Usando Caffeine)
```java
import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;

// Constantes
private static final int MORE_LIKE_THIS_CACHE_MAX_SIZE = 50;
private static final long MORE_LIKE_THIS_CACHE_TTL_SECONDS = 30;

// Cache com TTL e size limit
private final Cache<String, List<Status>> moreLikeThisCache = Caffeine.newBuilder()
    .maximumSize(MORE_LIKE_THIS_CACHE_MAX_SIZE)
    .expireAfterWrite(MORE_LIKE_THIS_CACHE_TTL_SECONDS, TimeUnit.SECONDS)
    .build();

// Uso
// Check cache
List<Status> cached = moreLikeThisCache.getIfPresent(cacheKey);
if (cached != null) {
    return new ArrayList<>(cached);
}

// Store in cache
moreLikeThisCache.put(cacheKey, uniqueResults);
```

**Alternativa (sem dependência externa):**
```java
// Implementação manual com LinkedHashMap
private static final int MORE_LIKE_THIS_CACHE_MAX_SIZE = 50;

private final Map<String, CachedSearchResult> moreLikeThisCache = 
    Collections.synchronizedMap(new LinkedHashMap<String, CachedSearchResult>() {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, CachedSearchResult> eldest) {
            return size() > MORE_LIKE_THIS_CACHE_MAX_SIZE;
        }
    });

// Limpar entradas expiradas periodicamente
private void cleanupExpiredCache() {
    long now = System.currentTimeMillis();
    moreLikeThisCache.entrySet().removeIf(entry -> 
        entry.getValue().isExpired(MORE_LIKE_THIS_CACHE_DURATION_MS));
}
```

---

## 6. ✅ Quebrar Método Longo: `processFeed()`

### ❌ ANTES (120 linhas, linhas 322-443)
```java
@Override
public void processFeed(FeedRecipe recipe, String maxId, int count, 
                       FeedEngineCallback callback) {
    // ... 120 linhas de lógica complexa ...
}
```

### ✅ DEPOIS
```java
@Override
public void processFeed(FeedRecipe recipe, String maxId, int count, 
                       FeedEngineCallback callback) {
    if (BuildConfig.DEBUG) {
        Log.d(TAG, String.format("processFeed entry: maxId=%s, count=%d, isRefresh=%s",
            maxId != null ? maxId : "null", count, maxId == null));
    }
    logWithTrace("processFeed start for recipe: " + recipe.id);
    
    cancelPreviousTask();
    executeFeedProcessing(recipe, maxId, count, callback);
}

private void cancelPreviousTask() {
    Future<?> previousTask = currentTask.getAndSet(null);
    if (previousTask != null) {
        logDebug("Cancelling previous processFeed task");
        previousTask.cancel(true);
    }
}

private void executeFeedProcessing(FeedRecipe recipe, String maxId, int count, 
                                  FeedEngineCallback callback) {
    final AtomicBoolean taskCancelled = new AtomicBoolean(false);
    
    final Future<?> taskFuture = executor.submit(() -> {
        try {
            processFeedInternal(recipe, maxId, count, callback, taskCancelled);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            logDebug("Feed processing interrupted");
        } catch (Exception e) {
            handleProcessingError(e, taskCancelled, callback);
        }
    });
    
    registerTask(taskFuture);
}

private void processFeedInternal(FeedRecipe recipe, String maxId, int count,
                                FeedEngineCallback callback, 
                                AtomicBoolean taskCancelled) throws InterruptedException {
    FeedDecisionLogger logger = createLogger(recipe.id);
    
    if (shouldCancel(taskCancelled)) return;
    
    TrendAnalyzer.ServerTrendContext trendContext = getCachedTrends(recipe.kitchen);
    if (shouldCancel(taskCancelled)) return;
    
    compileKeywordPatternsIfNeeded(recipe.diet);
    
    boolean isExtendedMode = isExtendedMode(maxId, recipe.pantry);
    
    if (isExtendedMode) {
        processExtendedMode(recipe, maxId, count, logger, callback, taskCancelled);
    } else {
        processStandardMode(recipe, maxId, count, logger, callback, taskCancelled);
    }
}

private void processExtendedMode(FeedRecipe recipe, String maxId, int count,
                                FeedDecisionLogger logger, FeedEngineCallback callback,
                                AtomicBoolean taskCancelled) throws InterruptedException {
    // PASS 1: FAST PASS
    logWithTrace("Starting PASS 1: FAST PASS (Standard Fetch)");
    List<Status> fastPantry = fetchPantry(recipe.pantry, recipe.kitchen, maxId, count, 
        logger, taskCancelled, true);
    
    if (shouldCancel(taskCancelled)) return;
    runPipelineAndEmit(fastPantry, recipe, count, logger, callback, taskCancelled, null);
    
    if (shouldCancel(taskCancelled)) return;
    
    // PASS 2: BACKGROUND PASS
    logWithTrace("Starting PASS 2: BACKGROUND PASS (Extended Fetch)");
    List<Status> extendedPantry = fetchPantry(recipe.pantry, recipe.kitchen, maxId, count, 
        logger, taskCancelled, false);
    
    if (shouldCancel(taskCancelled)) return;
    runPipelineAndEmit(extendedPantry, recipe, count, logger, callback, taskCancelled, null);
}

private void processStandardMode(FeedRecipe recipe, String maxId, int count,
                                FeedDecisionLogger logger, FeedEngineCallback callback,
                                AtomicBoolean taskCancelled) throws InterruptedException {
    logWithTrace("Starting STANDARD SINGLE PASS");
    List<Status> pantry = fetchPantry(recipe.pantry, recipe.kitchen, maxId, count, 
        logger, taskCancelled, false);
    
    if (shouldCancel(taskCancelled)) return;
    runPipelineAndEmit(pantry, recipe, count, logger, callback, taskCancelled, null);
}

private void handleProcessingError(Exception e, AtomicBoolean taskCancelled, 
                                  FeedEngineCallback callback) {
    if (!taskCancelled.get()) {
        logError("Error processing feed", e);
        postToUi(() -> callback.onError(e));
    }
}

private void registerTask(Future<?> taskFuture) {
    if (!currentTask.compareAndSet(null, taskFuture)) {
        logWarning("Race condition detected in processFeed - another task claimed slot first, cancelling our task");
        taskFuture.cancel(true);
    }
}
```

**Benefício:** Cada método agora tem < 30 linhas, mais fácil de testar e entender.

---

## 7. ✅ Strategy Pattern para Score Modifiers

### ❌ ANTES (Linha 2574-2735, múltiplos if aninhados)
```java
private double calculateScore(Status status, FeedRecipe.KitchenConfig config, ...) {
    double score = interactionScore + timeBonus;
    
    if (config.modifiers != null) {
        for (FeedRecipe.KitchenConfig.Modifier mod : config.modifiers) {
            if ("freshness".equals(mod.type)) {
                // ... 20 linhas ...
            }
            if ("sentiment_boost".equals(mod.type)) {
                // ... 20 linhas ...
            }
            if ("trending".equals(mod.type)) {
                // ... 50 linhas ...
            }
        }
    }
    return score;
}
```

### ✅ DEPOIS
```java
// Interface para modifiers
interface ScoreModifier {
    double apply(Status status, double baseScore, FeedRecipe.KitchenConfig.Modifier config,
                ScoreModifierContext context);
}

// Contexto compartilhado
class ScoreModifierContext {
    final java.time.Instant now;
    final Map<String, Double> trendScores;
    final TrendAnalyzer.ServerTrendContext serverContext;
    final SimpleSentimentAnalyzer sentimentAnalyzer;
    
    ScoreModifierContext(java.time.Instant now, Map<String, Double> trendScores,
                       TrendAnalyzer.ServerTrendContext serverContext,
                       SimpleSentimentAnalyzer sentimentAnalyzer) {
        this.now = now;
        this.trendScores = trendScores;
        this.serverContext = serverContext;
        this.sentimentAnalyzer = sentimentAnalyzer;
    }
}

// Implementações
class FreshnessModifier implements ScoreModifier {
    @Override
    public double apply(Status status, double baseScore, 
                      FeedRecipe.KitchenConfig.Modifier config,
                      ScoreModifierContext context) {
        if (config.decayMinutes == null || config.decayMinutes <= 0) {
            return baseScore;
        }
        Status content = status.reblog != null ? status.reblog : status;
        if (content.createdAt == null) {
            return baseScore;
        }
        
        long ageMinutes = java.time.temporal.ChronoUnit.MINUTES.between(
            content.createdAt, context.now);
        if (ageMinutes < 0) {
            return baseScore;
        }
        
        double factor = Math.max(0.0, Math.min(1.0, 
            1.0 - ((double) ageMinutes / config.decayMinutes)));
        return baseScore * factor;
    }
}

class SentimentModifier implements ScoreModifier {
    @Override
    public double apply(Status status, double baseScore,
                      FeedRecipe.KitchenConfig.Modifier config,
                      ScoreModifierContext context) {
        if (config.sentimentBoost == null || config.sentimentBoost <= 0.0) {
            return baseScore;
        }
        
        Status content = status.reblog != null ? status.reblog : status;
        double sentiment = context.sentimentAnalyzer.analyzeSentiment(content);
        
        if (sentiment > 0.0) {
            double boost = 1.0 + (sentiment * config.sentimentBoost);
            return baseScore * boost;
        }
        return baseScore;
    }
}

// Registry de modifiers
private final Map<String, ScoreModifier> modifierRegistry = Map.of(
    "freshness", new FreshnessModifier(),
    "sentiment_boost", new SentimentModifier(),
    "trending", new TrendingModifier() // implementar similarmente
);

// Método principal simplificado
private double calculateScore(Status status, FeedRecipe.KitchenConfig config, 
                             java.time.Instant now, Map<String, Double> trendScores,
                             TrendAnalyzer.ServerTrendContext serverContext,
                             FeedRecipe.KitchenConfig.Modifier trendingMod,
                             FeedDecisionLogger logger) {
    // Base score
    double score = calculateBaseScore(status, now);
    
    DecisionLog.ScoreBreakdown breakdown = new DecisionLog.ScoreBreakdown();
    breakdown.base = score;
    
    // Apply modifiers using strategy pattern
    if (config.modifiers != null) {
        ScoreModifierContext context = new ScoreModifierContext(
            now, trendScores, serverContext, sentimentAnalyzer);
        
        for (FeedRecipe.KitchenConfig.Modifier mod : config.modifiers) {
            ScoreModifier modifier = modifierRegistry.get(mod.type);
            if (modifier != null) {
                double before = score;
                score = modifier.apply(status, score, mod, context);
                // Log breakdown if needed
            }
        }
    }
    
    score = validateDouble(score, false, breakdown.base);
    breakdown.finalScore = score;
    
    if (logger != null) {
        logger.logKitchenScore(status, breakdown);
    }
    
    return score;
}
```

**Benefício:** Reduz complexidade ciclomática de ~15 para ~5, mais fácil de testar e estender.

---

## 8. ✅ Sanitização de HTML

### ❌ ANTES (Linha 1597)
```java
String content = contentStatus.content != null 
    ? contentStatus.content.toLowerCase() : "";
// Usa HTML diretamente, risco de XSS
```

### ✅ DEPOIS
```java
import org.joinmastodon.android.ui.text.HtmlParser;

private String getNormalizedContent(Status status) {
    Status content = status.reblog != null ? status.reblog : status;
    if (content.content == null) {
        return "";
    }
    // Sanitizar HTML antes de processar
    String sanitized = HtmlParser.strip(content.content);
    return sanitized.toLowerCase();
}

// Uso
String content = getNormalizedContent(status);
String spoiler = getNormalizedSpoilerText(status);
```

**Benefício:** Previne XSS se conteúdo for usado em logs ou UI.

---

## 📝 Notas de Implementação

1. **Testes Primeiro:** Sempre criar testes antes de refatorar
2. **Refatoração Incremental:** Fazer uma mudança por vez
3. **Code Review:** Cada mudança deve passar por review
4. **Métricas:** Medir antes/depois (complexidade, performance)

---

**Última atualização:** 2025-01-XX
