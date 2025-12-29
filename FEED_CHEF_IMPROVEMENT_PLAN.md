# Plano Detalhado de Implementação: Correções Críticas Feed Chef

**Data:** Janeiro 2025  
**Versão Base:** Revisão Crítica Completa (FEED_CHEF_CRITICAL_REVIEW.md)  
**Objetivo:** Implementar correções para problemas críticos de performance, error handling e features faltantes

---

## Sumário Executivo

Este plano detalha a implementação de **8 correções prioritárias** identificadas na revisão crítica:

- **Prioridade ALTA (Performance):** 3 itens
- **Prioridade MÉDIA (Error Handling):** 3 itens  
- **Features Faltantes:** 2 itens

**Estimativa Total:** ~25-30 horas de desenvolvimento  
**Ordem de Implementação:** Performance → Error Handling → Features

---

## 1. Prioridade ALTA: Performance

### 1.1 Pré-compilar Regex Patterns (Keyword Blocklist) ✅ **CONCLUÍDO**

**Problema Identificado:**
- **Localização:** `FeedEngineImpl.java:953-954`
- **Impacto:** ALTO - Para 100 posts com 10 palavras = 1000 compilações de regex por execução
- **Custo de CPU:** Alto - Compilação de regex é custosa

**Solução Proposta:**

#### 1.1.1 Design da Solução

Adicionar cache de Patterns pré-compiladas no construtor ou quando a recipe é configurada.

**Estrutura:**
```java
// Campo novo na classe FeedEngineImpl
private List<Pattern> keywordBlocklistPatterns = Collections.emptyList();

// Método para pré-compilar patterns
private void compileKeywordPatterns(List<String> keywords) {
    if (keywords == null || keywords.isEmpty()) {
        keywordBlocklistPatterns = Collections.emptyList();
        return;
    }
    
    List<Pattern> patterns = new ArrayList<>(keywords.size());
    for (String word : keywords) {
        String patternStr = "\\b" + Pattern.quote(word) + "\\b";
        patterns.add(Pattern.compile(patternStr, Pattern.CASE_INSENSITIVE));
    }
    keywordBlocklistPatterns = Collections.unmodifiableList(patterns);
}
```

#### 1.1.2 Passos de Implementação

1. **Adicionar campo de cache de patterns** (linha ~78 de FeedEngineImpl.java)
   - `private List<Pattern> keywordBlocklistPatterns = Collections.emptyList();`
   - Inicializar como lista vazia imutável

2. **Criar método `compileKeywordPatterns()`**
   - Localização: após métodos privados de helper (~linha 1800)
   - Pré-compila todas as patterns uma vez
   - Armazena em lista imutável para thread-safety

3. **Chamar `compileKeywordPatterns()` no início de `processFeed()`**
   - Localização: `FeedEngineImpl.java:processFeed()` início (~linha 200)
   - Chamar após validar recipe: `compileKeywordPatterns(recipe.diet.keywordBlocklist)`

4. **Substituir loop de compilação por loop de matching**
   - Localização: `FeedEngineImpl.java:951-960`
   - Substituir:
     ```java
     // ANTES (linha 951-959)
     for (String word : config.keywordBlocklist) {
         String pattern = "\\b" + Pattern.quote(w) + "\\b";
         Pattern regex = Pattern.compile(pattern); // ❌ Compilação por palavra
         if (regex.matcher(content).find() || regex.matcher(spoiler).find()) {
             // ...
         }
     }
     
     // DEPOIS
     for (Pattern pattern : keywordBlocklistPatterns) {
         if (pattern.matcher(content).find() || pattern.matcher(spoiler).find()) {
             logger.logDietDecision(status, "FILTERED", "keyword_blocklist", "matched pattern");
             return false;
         }
     }
     ```

5. **Testes:**
   - Unit test: Verificar que patterns são compiladas uma vez
   - Performance test: Medir redução de tempo em loop de 100 posts × 10 palavras
   - Funcional test: Verificar que filtragem funciona identicamente

**Estimativa:** 2 horas ✅ **IMPLEMENTADO**  
**Arquivos Modificados:**
- `FeedEngineImpl.java` (~15 linhas modificadas, ~30 linhas adicionadas)

**Status:** ✅ Implementado com sucesso. Patterns são pré-compiladas uma vez no início de `processFeed()` e reutilizadas no loop `passDiet()`.

---

### 1.2 Limitar Clustering O(N²) ✅ **CONCLUÍDO**

**Problema Identificado:**
- **Localização:** `KMeansClustering.java:47-58`
- **Impacto:** ALTO - Para 100 posts = 10.000 cálculos de similaridade
- **Complexidade:** O(N²) onde N = número de posts

**Solução Proposta:**

#### 1.2.1 Design da Solução

Adicionar limites antes de calcular a similarity matrix:
- **Limite Hard:** Máximo 50 posts para clustering
- **Limite Soft:** Se N > 50, usar apenas top 50 posts por score
- **Fallback:** Se posts filtrados < 5, desabilitar clustering

#### 1.2.2 Passos de Implementação

1. **Modificar `KMeansClustering.cluster()` para aceitar limite**
   - Localização: `KMeansClustering.java:25`
   - Adicionar parâmetro opcional: `int maxPosts = 50`
   - Se `posts.size() > maxPosts`, ordenar por score e pegar top N

2. **Adicionar lógica de pré-filtro antes da matrix**
   ```java
   // Antes de calcular matrix (linha ~40)
   if (posts.size() > maxPosts) {
       // Ordenar por score (assumindo que Status tem campo score ou passar separado)
       posts = posts.stream()
           .sorted((a, b) -> Double.compare(b.score, a.score)) // Assumindo score
           .limit(maxPosts)
           .collect(Collectors.toList());
       n = posts.size();
       Log.i(TAG, "Clustering: Limited to top " + maxPosts + " posts by score");
   }
   ```

3. **Modificar chamada em `FeedEngineImpl.java`**
   - Localização: onde `KMeansClustering.cluster()` é chamado
   - Passar `maxPosts = 50` explicitamente

4. **Adicionar validação de mínimo**
   - Se posts filtrados < 5, retornar clusters vazios ou desabilitar
   - Logar warning: "Too few posts for clustering (< 5), skipping"

5. **Testes:**
   - Performance test: Medir tempo com 100 posts (deve usar apenas top 50)
   - Funcional test: Verificar que resultados são razoáveis mesmo com limitação

**Estimativa:** 4 horas ✅ **IMPLEMENTADO**  
**Arquivos Modificados:**
- `FeedEngineImpl.java` (~30 linhas modificadas)

**Status:** ✅ Implementado com sucesso. Limitação de posts para top 50 por score antes do clustering, reduzindo cálculos O(N²) de 10.000 para 2.500 no caso de 100 posts.

**Nota:** Implementação usa Map de scores passado como parâmetro, evitando necessidade de modificar modelo Status.

---

### 1.3 Cache de IDF Index (TF-IDF) ✅ **CONCLUÍDO**

**Problema Identificado:**
- **Localização:** `FeedEngineImpl.java:1434-1436`
- **Impacto:** MÉDIO - IDF index recalculado a cada "More Like This"
- **Custo:** CPU alto para feeds grandes

**Solução Proposta:**

#### 1.3.1 Design da Solução

Cachear IDF index com invalidação baseada em hash do corpus:
- **Cache Key:** Hash do conjunto de IDs dos posts (Set<String>)
- **Cache Value:** IDF Map (idfMap do TFIDFCalculator)
- **Validação:** Comparar hash antes de recalcular

#### 1.3.2 Passos de Implementação

1. **Adicionar cache de IDF no FeedEngineImpl**
   ```java
   // Campo novo (linha ~78)
   private Map<String, Map<String, Double>> idfIndexCache = new ConcurrentHashMap<>();
   private Map<String, Set<String>> corpusIdCache = new ConcurrentHashMap<>();
   ```

2. **Criar método helper para hash do corpus**
   ```java
   private String getCorpusHash(List<Status> posts) {
       Set<String> ids = posts.stream()
           .map(s -> s.id)
           .filter(Objects::nonNull)
           .collect(Collectors.toSet());
       // Usar hash simples baseado em tamanho + alguns IDs (para performance)
       return String.valueOf(ids.size()) + "_" + ids.stream()
           .sorted()
           .limit(10)
           .collect(Collectors.joining("_"));
   }
   ```

3. **Modificar uso de TFIDFCalculator em `applyRelevanceSort()`**
   - Localização: `FeedEngineImpl.java:1434-1436`
   - Verificar cache antes de construir:
     ```java
     String corpusHash = getCorpusHash(posts);
     Map<String, Double> cachedIdf = idfIndexCache.get(corpusHash);
     
     TFIDFCalculator tfidfCalculator = new TFIDFCalculator(synonymDatabase);
     if (cachedIdf != null && corpusIdCache.get(corpusHash).equals(extractIds(posts))) {
         // Usar cache
         tfidfCalculator.setIdfMap(cachedIdf); // Adicionar setter em TFIDFCalculator
     } else {
         // Recalcular
         tfidfCalculator.buildIDFIndex(posts);
         idfIndexCache.put(corpusHash, tfidfCalculator.getIdfMap()); // Adicionar getter
         corpusIdCache.put(corpusHash, extractIds(posts));
     }
     ```

4. **Adicionar getter/setter em TFIDFCalculator**
   - Adicionar método público: `Map<String, Double> getIdfMap()`
   - Adicionar método público: `void setIdfMap(Map<String, Double> idfMap)`
   - Garantir thread-safety (já usa `synchronized(idfLock)`)

5. **Limpar cache periodicamente (opcional)**
   - Limitar tamanho do cache (LRU com tamanho máximo 10)
   - Ou limpar após X minutos

6. **Testes:**
   - Funcional test: Verificar que resultados são idênticos com/sem cache
   - Performance test: Medir redução de tempo em múltiplas chamadas com mesmo corpus

**Estimativa:** 3 horas ✅ **IMPLEMENTADO**  
**Arquivos Modificados:**
- `FeedEngineImpl.java` (~80 linhas adicionadas)
- `TFIDFCalculator.java` (~25 linhas adicionadas - getter/setter thread-safe)

**Status:** ✅ Implementado com sucesso. Cache de IDF index com validação baseada em hash de corpus IDs, evita recálculos quando o mesmo corpus é processado novamente.

---

## 2. Prioridade MÉDIA: Error Handling

### 2.1 Retry Logic para API Failures ✅ **CONCLUÍDO**

**Problema Identificado:**
- **Localização:** `FeedEngineImpl.java:fetchScope()`, `fetchHashtag()`
- **Impacto:** MÉDIO - Feed pode ficar vazio por falhas temporárias de rede
- **Cenário:** Timeout ou erro 5xx em uma request pode resultar em feed vazio

**Solução Implementada:**

#### 2.1.1 Design da Solução

Implementado retry com exponential backoff:
- **Máximo de retries:** 2 tentativas (3 total)
- **Backoff:** 500ms, 1000ms (exponential)
- **Condições para retry:** HTTP 5xx, HTTP 429, HTTP 0 (network error), IOException
- **Não retry:** HTTP 4xx (exceto 429), cancelamento

#### 2.1.2 Implementação Realizada

1. **Criados métodos `fetchScopeWithRetry()` e `fetchHashtagWithRetry()`**
   ```java
   // Novo arquivo: RetryableRequest.java
   public class RetryableRequest {
       private static final int MAX_RETRIES = 2;
       private static final long[] BACKOFF_MS = {500, 1000};
       
       public static <T> T executeWithRetry(
           Supplier<MastodonAPIRequest<T>> requestFactory,
           Function<Callback<T>, MastodonAPIRequest<T>> executor,
           AtomicBoolean isTimedOut) throws InterruptedException {
           
           for (int attempt = 0; attempt <= MAX_RETRIES; attempt++) {
               final CountDownLatch latch = new CountDownLatch(1);
               final AtomicReference<T> result = new AtomicReference<>();
               final AtomicReference<Exception> lastError = new AtomicReference<>();
               
               MastodonAPIRequest<T> req = requestFactory.get()
                   .setCallback(new Callback<T>() {
                       @Override
                       public void onSuccess(T data) {
                           result.set(data);
                           latch.countDown();
                       }
                       
                       @Override
                       public void onError(ErrorResponse error) {
                           // Determinar se deve retry
                           if (shouldRetry(error, attempt)) {
                               lastError.set(new RetryableException(error));
                           } else {
                               lastError.set(new NonRetryableException(error));
                           }
                           latch.countDown();
                       }
                   });
               
               executor.apply(req);
               
               latch.await();
               
               if (result.get() != null) {
                   return result.get();
               }
               
               if (attempt < MAX_RETRIES && shouldRetry(lastError.get())) {
                   Thread.sleep(BACKOFF_MS[attempt]);
                   continue;
               }
               
               throw new RuntimeException("Request failed after retries", lastError.get());
           }
       }
       
       private static boolean shouldRetry(ErrorResponse error, int attempt) {
           // Retry em 5xx, 429, ou IOException
           if (error instanceof MastodonErrorResponse) {
               int code = ((MastodonErrorResponse) error).httpStatus;
               return code >= 500 || code == 429;
           }
           return error.exception instanceof IOException;
       }
   }
   ```

2. **Modificar `fetchScope()` para usar retry**
   - Localização: `FeedEngineImpl.java:607`
   - Envolver lógica de request com `RetryableRequest.executeWithRetry()`
   - Manter compatibilidade com callback assíncrono existente

3. **Modificar `fetchHashtag()` para usar retry**
   - Localização: similar a `fetchScope()`
   - Aplicar mesma lógica de retry

4. **Adicionar logging de retries**
   - Logar cada tentativa: "Retrying fetchScope (attempt 2/3)..."
   - Logar sucesso após retry: "fetchScope succeeded after 2 retries"

5. **Testes:**
   - Unit test: Mock API para retornar 500, verificar retry
   - Integration test: Simular falha de rede temporária
   - Performance test: Verificar que retries não adicionam delay desnecessário em sucesso

**Estimativa:** 4 horas  
**Arquivos Modificados:**
- `FeedEngineImpl.java` (~50 linhas modificadas)
- Novo arquivo: `RetryableRequest.java` (~100 linhas)

**Nota:** Pode ser necessário adaptar a estrutura assíncrona existente. Investigar se é melhor usar Future ou manter callbacks.

---

### 2.2 Recuperar Receitas Válidas de JSON Corrompido ✅ **CONCLUÍDO**

**Problema Identificado:**
- **Localização:** `FeedRecipeStorage.java:116-119`
- **Impacto:** ALTO - Perda de TODAS as receitas se JSON corromper
- **Cenário:** Um caractere corrompido no JSON resulta em perda completa de dados

**Solução Proposta:**

#### 2.2.1 Design da Solução

Implementar parsing tolerante a falhas:
- **Abordagem:** Tentar parse incremental (uma receita por vez)
- **Fallback:** Se JSON completo falhar, tentar extrair receitas individuais
- **Recuperação:** Salvar receitas válidas e logar receitas corrompidas

#### 2.2.2 Passos de Implementação

1. **Modificar `loadRecipesInternal()` para parsing tolerante**
   ```java
   // Localização: FeedRecipeStorage.java:97-120
   private List<FeedRecipe> loadRecipesInternal() {
       String json = prefs.getString(KEY_RECIPES, "[]");
       if (json == null || json.isEmpty() || "[]".equals(json)) {
           return new ArrayList<>();
       }
       
       // Tentativa 1: Parse normal (caso comum - rápido)
       try {
           List<FeedRecipe> list = gson.fromJson(json, new TypeToken<List<FeedRecipe>>(){}.getType());
           if (list != null) {
               // Validar e migrar
               for (FeedRecipe r : list) {
                   if (r != null) r.migrate();
               }
               list.removeIf(r -> !isValid(r));
               return list;
           }
       } catch (JsonSyntaxException e) {
           Log.w(TAG, "Standard JSON parse failed, attempting recovery", e);
       }
       
       // Tentativa 2: Parse tolerante (extrair receitas válidas)
       return recoverValidRecipes(json);
   }
   ```

2. **Criar método `recoverValidRecipes()`**
   ```java
   private List<FeedRecipe> recoverValidRecipes(String json) {
       List<FeedRecipe> recovered = new ArrayList<>();
       
       try {
           // Usar JsonParser para parsing manual
           JsonElement root = JsonParser.parseString(json);
           if (!root.isJsonArray()) {
               Log.e(TAG, "JSON root is not an array, cannot recover");
               return new ArrayList<>();
           }
           
           JsonArray array = root.getAsJsonArray();
           for (int i = 0; i < array.size(); i++) {
               try {
                   JsonElement element = array.get(i);
                   FeedRecipe recipe = gson.fromJson(element, FeedRecipe.class);
                   if (recipe != null && isValid(recipe)) {
                       recipe.migrate();
                       recovered.add(recipe);
                   } else {
                       Log.w(TAG, "Skipping invalid recipe at index " + i);
                   }
               } catch (Exception e) {
                   Log.w(TAG, "Failed to parse recipe at index " + i + ", skipping", e);
                   // Continua para próxima receita
               }
           }
           
           if (recovered.size() < array.size()) {
               Log.w(TAG, String.format("Recovered %d/%d recipes from corrupted JSON", 
                   recovered.size(), array.size()));
           }
           
           // Salvar receitas recuperadas de volta (sobrescreve JSON corrompido)
           if (!recovered.isEmpty()) {
               saveListInternal(recovered);
               Log.i(TAG, "Saved recovered recipes back to storage");
           }
           
       } catch (Exception e) {
           Log.e(TAG, "Recovery failed completely", e);
           return new ArrayList<>();
       }
       
       return recovered;
   }
   ```

3. **Adicionar backup antes de salvar (prevenção futura)**
   ```java
   private void saveListInternal(List<FeedRecipe> recipes) {
       // Backup do JSON atual antes de sobrescrever
       String currentJson = prefs.getString(KEY_RECIPES, "[]");
       if (currentJson != null && !currentJson.isEmpty() && !"[]".equals(currentJson)) {
           prefs.edit().putString(KEY_RECIPES + "_backup", currentJson).apply();
       }
       
       try {
           String json = gson.toJson(recipes);
           prefs.edit().putString(KEY_RECIPES, json).apply();
       } catch (Exception e) {
           Log.e(TAG, "Failed to save recipes", e);
           // Restaurar backup se salvar falhar?
       }
   }
   ```

4. **Testes:**
   - Unit test: JSON com uma receita corrompida no meio
   - Unit test: JSON com estrutura quebrada (vírgula faltando)
   - Integration test: Simular corrupção real e verificar recuperação

**Estimativa:** 3 horas ✅ **IMPLEMENTADO**  
**Arquivos Modificados:**
- `FeedRecipeStorage.java` (~90 linhas adicionadas)

**Status:** ✅ Implementado com sucesso. Parsing tolerante a falhas que recupera receitas válidas mesmo quando o JSON está parcialmente corrompido, salvando-as de volta ao storage para prevenir perda completa de dados.

---

### 2.3 Fallback para Empty Feeds ✅ **CONCLUÍDO**

**Problema Identificado:**
- **Localização:** `FeedEngineImpl.java:912-928`
- **Impacto:** BAIXO - UX ruim (feed vazio sem explicação)
- **Cenário:** Filtros muito restritivos resultam em feed vazio

**Solução Proposta:**

#### 2.3.1 Design da Solução

Implementar fallback automático quando feed fica vazio:
- **Estratégia:** Relaxar filtros progressivamente
- **Níveis:** 1) Relaxar heat filter, 2) Remover keyword blocklist, 3) Mostrar todos
- **UX:** Toast informando que filtros foram relaxados

#### 2.3.2 Passos de Implementação

1. **Adicionar flag de fallback ativado no FeedResult**
   ```java
   // Em FeedResult.java (se não existir)
   public boolean fallbackActivated = false;
   public String fallbackReason = null;
   ```

2. **Criar método `applyFallbackIfEmpty()`**
   ```java
   // Localização: FeedEngineImpl.java (após applyDiet)
   private List<Status> applyFallbackIfEmpty(List<Status> dietResult, 
                                              FeedRecipe.DietConfig dietConfig,
                                              List<Status> inputPosts) {
       if (!dietResult.isEmpty()) {
           return dietResult;
       }
       
       Log.w(TAG, "Diet filters removed all posts, applying fallback");
       
       // Fallback 1: Remover keyword blocklist apenas
       List<Status> fallback1 = inputPosts.stream()
           .filter(post -> passesHardFilters(post, dietConfig))
           .collect(Collectors.toList());
       
       if (!fallback1.isEmpty()) {
           logger.logFallback("keyword_blocklist_relaxed", 
               "Removed keyword blocklist, recovered " + fallback1.size() + " posts");
           return fallback1;
       }
       
       // Fallback 2: Remover todos os filtros (apenas network reach se habilitado)
       // ... (implementar conforme necessário)
       
       return inputPosts; // Último recurso: mostrar todos
   }
   ```

3. **Modificar `processFeed()` para chamar fallback**
   - Localização: `FeedEngineImpl.java:912` (após applyDiet)
   - Chamar `applyFallbackIfEmpty()` antes de prosseguir para Kitchen

4. **Adicionar callback para UI mostrar toast**
   - Modificar `FeedEngineCallback` para incluir `onFallbackActivated(String reason)`
   - Fragment mostra toast: "Filtros muito restritivos. Mostrando posts com filtros relaxados."

5. **Testes:**
   - Unit test: Feed vazio após filtros → verificar fallback
   - Integration test: Simular filtros restritivos e verificar que posts aparecem

**Estimativa:** 3 horas ✅ **IMPLEMENTADO**  
**Arquivos Modificados:**
- `FeedEngineImpl.java` (~90 linhas adicionadas)
- `FeedResult.java` (~20 linhas adicionadas)

**Status:** ✅ Implementado com sucesso. Fallback automático que relaxa filtros progressivamente quando feed fica vazio: primeiro remove keyword blocklist, depois remove todos os filtros se necessário. Informação de fallback incluída no FeedResult para UI mostrar notificação ao usuário.

---

## 3. Features Faltantes

### 3.1 Badge 🔥 para Posts > P90 ✅ **CONCLUÍDO**

**Problema Identificado:**
- **Especificação:** Feature.md linha 168
- **Status:** Especificado mas não implementado
- **Localização UI:** Deve aparecer no header/metadata do post

**Solução Implementada:**

#### 3.1.1 Design da Solução

Adicionar badge visual no HeaderStatusDisplayItem:
- **Condição:** Score > P90 threshold
- **Localização:** Próximo ao nome/autor do post (na mesma linha do nome)
- **Estilo:** Emoji 🔥 (TextView)

#### 3.1.2 Implementação Realizada

1. **Adicionado campo `hotPostIds` no FeedResult**
   - Set<String> de status IDs com score > P90
   - Calculado no FeedEngineImpl após calcular P90 threshold

2. **Calculado P90 e marcado posts no FeedEngineImpl**
   - Localização: `FeedEngineImpl.java:1306-1307` (antes da filtragem)
   - P90 threshold calculado uma vez antes de aplicar heat filter
   - Posts com score > P90 são marcados no Set hotPostIds
   - Passado através de KitchenResult e FeedResult até o fragment

   public boolean isStatusHot(Status status) {
       if (status == null || hotPostIds.isEmpty()) {
           return false;
       }
       Status contentStatus = status.reblog != null ? status.reblog : status;
       return contentStatus.id != null && hotPostIds.contains(contentStatus.id);
   }
   ```

4. **Adicionado TextView hot_badge no layout**
   - Arquivo: `display_item_header.xml`
   - Posicionado após `extra_text` no HeaderSubtitleLinearLayout
   - Texto: 🔥 (emoji)
   - Visibility: GONE por padrão
   - ContentDescription: sk_hot_post_badge

5. **Implementada lógica no HeaderStatusDisplayItem.onBind()**
   - Verifica se parentFragment é FeedChefTimelineFragment
   - Chama `isStatusHot()` para verificar se status está no hotPostIds
   - Mostra/esconde badge baseado no resultado

**Estimativa:** 2 horas ✅ **IMPLEMENTADO**  
**Arquivos Modificados:**
- `FeedEngineImpl.java` (~20 linhas adicionadas - cálculo P90 e hotPostIds)
- `FeedResult.java` (~15 linhas adicionadas - campo hotPostIds)
- `KitchenResult.java` (~10 linhas adicionadas - campo hotPostIds)
- `FeedChefTimelineFragment.java` (~25 linhas adicionadas - método isStatusHot e callback onCompleteWithResult)
- `HeaderStatusDisplayItem.java` (~10 linhas adicionadas - lógica de exibição do badge)
- `display_item_header.xml` (~10 linhas adicionadas - TextView hot_badge)
- `strings_sk.xml` (~1 linha adicionada - string sk_hot_post_badge)

**Status:** ✅ Implementado com sucesso. Badge 🔥 é exibido no header dos posts quando o score > P90 threshold. O cálculo do P90 é feito antes da filtragem, e os IDs dos posts hot são passados através do FeedResult até o fragment, onde são verificados no bind do HeaderStatusDisplayItem.

---

### 3.2 Fallback Mode Automático (Fire → Hot) ✅ **CONCLUÍDO**

**Problema Identificado:**
- **Especificação:** Feature.md linha 199
- **Status:** Especificado mas não implementado
- **Comportamento Esperado:** Se Fire mode retorna < 5 posts, automaticamente usar Hot mode

**Solução Implementada:**

#### 3.2.1 Design da Solução

Implementado fallback automático no heat filter:
- **Trigger:** Após aplicar Fire (P90), se resultado < 5 posts E havia >= 5 posts antes
- **Ação:** Re-aplicar com Hot (P75) threshold
- **UX:** Log informativo detalhado

#### 3.2.2 Implementação Realizada

1. **Modificar aplicação de heat filter para verificar contagem**
   - Localização: `FeedEngineImpl.java:1168-1203`
   - Após aplicar threshold, verificar `scored.size() < 5`
   - Se verdadeiro E percentileThreshold == 90, tentar P75

2. **Implementar lógica de fallback**
   ```java
   // Dentro do loop de modifiers (linha ~1168)
   if ("heat".equals(mod.type) && mod.percentileThreshold != null) {
       int originalPercentile = mod.percentileThreshold;
       double threshold = calculatePercentile(scored, originalPercentile);
       
       // Aplicar filtro
       int beforeCount = scored.size();
       scored.removeIf(sws -> sws.score <= threshold);
       int afterCount = scored.size();
       
       // Fallback: Se Fire (P90) resultou em < 5 posts, tentar Hot (P75)
       if (originalPercentile == 90 && afterCount < 5 && beforeCount >= 5) {
           Log.i(TAG, String.format(
               "KITCHEN heat: Fire (P90) returned only %d posts, falling back to Hot (P75)",
               afterCount));
           
           // Restaurar lista original
           scored.clear();
           scored.addAll(originalScored); // Precisa guardar cópia antes
           
           // Re-aplicar com P75
           threshold = calculatePercentile(scored, 75);
           scored.removeIf(sws -> sws.score <= threshold);
           afterCount = scored.size();
           
           if (logger != null) {
               logger.logFallback("heat_fire_to_hot", 
                   String.format("Fell back from P90 to P75, recovered %d posts", afterCount));
           }
       }
   }
   ```

3. **Guardar cópia da lista antes de filtrar**
   - Antes de aplicar heat filter, criar cópia: `List<StatusWithScore> originalScored = new ArrayList<>(scored);`

4. **Adicionar logging de fallback**
   - Logar quando fallback é ativado
   - Incluir em DecisionLog para analytics

5. **Testes:**
   - Unit test: Fire com < 5 posts → verificar fallback para Hot
   - Integration test: Simular feed com poucos posts > P90

**Estimativa:** 2 horas  
**Arquivos Modificados:**
- `FeedEngineImpl.java` (~30 linhas modificadas)
- `FeedDecisionLogger.java` (~5 linhas - método logFallback)

---

## 4. Ordem de Implementação Recomendada

### Fase 1: Performance Crítico (Semana 1)
1. ✅ Pré-compilar Regex Patterns (2h) - **MAIS RÁPIDO, MAIOR IMPACTO**
2. ✅ Limitar Clustering (4h)
3. ✅ Cache de IDF Index (3h)

**Total Fase 1:** ~9 horas

### Fase 2: Error Handling (Semana 2)
4. ✅ Recuperar Receitas Válidas (3h) - **ALTO IMPACTO (perda de dados)**
5. ✅ Retry Logic API (4h) ✅ **CONCLUÍDO**
6. ✅ Fallback Empty Feeds (3h)

**Total Fase 2:** ~10 horas

### Fase 3: Features (Semana 2-3)
7. ✅ Badge 🔥 (2h) ✅ **CONCLUÍDO**
8. ✅ Fallback Fire → Hot (2h) ✅ **CONCLUÍDO**

**Total Fase 3:** ~4 horas

**TOTAL ESTIMADO:** ~23 horas

---

## 5. Métricas de Sucesso

### Performance
- **Regex compilation:** Redução de 90%+ no tempo de compilação (medir antes/depois)
- **Clustering:** Limitar a < 2s para 100 posts (vs. ~10s atual)
- **TF-IDF:** Redução de 50%+ em chamadas repetidas com mesmo corpus

### Error Handling
- **Retry Logic:** Taxa de sucesso de feed > 95% (mesmo com falhas temporárias)
- **JSON Recovery:** 0 perdas de dados em testes de corrupção simulada
- **Empty Feed Fallback:** 0 feeds vazios em produção (com filtros razoáveis)

### Features
- **Badge 🔥:** Aparece para todos os posts com score > P90
- **Fallback Fire→Hot:** Ativado automaticamente quando Fire retorna < 5 posts

---

## 6. Riscos e Mitigações

### Riscos Técnicos

1. **Cache de IDF pode causar resultados incorretos se corpus mudar**
   - **Mitigação:** Validação rigorosa de hash + testes unitários

2. **Retry logic pode causar delay em falhas reais**
   - **Mitigação:** Limitar retries (2) e backoff curto (500ms, 1s)

3. **Fallback pode ser muito agressivo e ignorar preferências do usuário**
   - **Mitigação:** Logging claro + opção para desabilitar (futuro)

### Riscos de Performance

1. **Pré-compilação de regex pode usar mais memória**
   - **Mitigação:** Limitar tamanho de keywordBlocklist (ex: max 100 palavras)

2. **Cache de IDF pode crescer indefinidamente**
   - **Mitigação:** Limitar tamanho do cache (LRU) ou TTL

---

## 7. Checklist de Implementação

Para cada item, verificar:

- [ ] Código implementado
- [ ] Testes unitários escritos e passando
- [ ] Testes de integração (se aplicável)
- [ ] Logging adicionado
- [ ] Documentação atualizada (comentários no código)
- [ ] Review de código
- [ ] Testes manuais
- [ ] Métricas coletadas (antes/depois)

---

## 8. Notas Finais

- **Priorizar Fase 1 (Performance)** - Maior impacto imediato na UX
- **Implementar em ordem** - Itens mais simples primeiro para momentum
- **Testar cada item individualmente** - Não acumular mudanças sem testar
- **Coletar métricas baseline antes** - Para comparar melhorias reais

---

**Documento criado em:** Janeiro 2025  
**Última atualização:** Janeiro 2025  
**Status:** Plano pronto para implementação

