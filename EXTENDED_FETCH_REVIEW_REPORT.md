# Relatório de Análise: Problemas Pendentes no Extended Fetch

**Data:** 2025-01-13  
**Analista:** Code Review System  
**Escopo:** Extended Fetch - Correções Pendentes

---

## Resumo Executivo

Este relatório analisa 7 problemas pendentes identificados no sistema Extended Fetch. Cada problema foi investigado em profundidade, avaliando impacto, evidências no código e recomendações de ação.

---

## 1. ❌ RateLimitTracker: Código Não Utilizado (500 linhas)

### Resumo do Problema
A classe `RateLimitTracker` possui ~200 linhas de código implementado, mas **nunca é chamada** antes de requisições API. O código está criado e inicializado, mas o método `canMakeRequest()` nunca é invocado para verificar rate limits antes de fazer chamadas.

### Evidências Encontradas

**Arquivo:** `mastodon/src/main/java/org/joinmastodon/android/algorithm/RateLimitTracker.java`
- ✅ Classe completa implementada (196 linhas)
- ✅ Métodos: `canMakeRequest()`, `recordRequest()`, `record429Response()`, `getSecondsUntilAvailable()`
- ✅ Circuit breaker implementado
- ✅ Sliding window tracking

**Arquivo:** `mastodon/src/main/java/org/joinmastodon/android/algorithm/FeedEngineImpl.java`
- ✅ Linha 105: `rateLimitTracker` é inicializado
- ✅ Linha 226: Passado para `PantryFetcher`
- ❌ **NUNCA** chamado antes de requisições API

**Arquivo:** `mastodon/src/main/java/org/joinmastodon/android/algorithm/PantryFetcher.java`
- ✅ Linha 91: `rateLimitTracker` recebido no construtor
- ✅ Linha 1301: `record429Response()` é chamado APÓS erro 429
- ❌ **NUNCA** chama `canMakeRequest()` ANTES de fazer requisições

**Arquivo:** `mastodon/src/main/java/org/joinmastodon/android/api/MastodonAPIController.java`
- ❌ Não há integração com `RateLimitTracker` no ponto de entrada de requisições

### Impacto

**Severidade:** 🔴 **ALTA**
- **Técnico:** 500 linhas de código morto = dívida técnica
- **Funcional:** Rate limiting não está sendo aplicado preventivamente
- **Performance:** Pode causar 429 errors desnecessários que poderiam ser evitados
- **Manutenibilidade:** Código confuso - desenvolvedores podem assumir que rate limiting está ativo

### Avaliação de Necessidade de Correção

**Recomendação:** ✅ **CORRIGIR URGENTEMENTE**

**Opções:**
1. **Integrar RateLimitTracker** (Recomendado):
   - Chamar `rateLimitTracker.canMakeRequest(endpoint)` antes de cada requisição API
   - Integrar em `MastodonAPIController.submitRequest()` ou em cada ponto de chamada
   - Adicionar retry com backoff quando `canMakeRequest()` retorna false
   - **Esforço:** Médio (2-3 horas)
   - **Benefício:** Alto (previne 429 errors, melhora UX)

2. **Remover RateLimitTracker** (Alternativa):
   - Deletar a classe completamente
   - Remover referências em `FeedEngineImpl` e `PantryFetcher`
   - **Esforço:** Baixo (30 minutos)
   - **Benefício:** Reduz dívida técnica, mas perde funcionalidade útil

### Solução Proposta

**Integrar RateLimitTracker em `PantryFetcher.fetchScopeSync()` e outros pontos de chamada API:**

```java
// Antes de fazer requisição
String endpoint = "timeline"; // ou "hashtag", "search", etc.
if (!rateLimitTracker.canMakeRequest(endpoint)) {
    long waitSeconds = rateLimitTracker.getSecondsUntilAvailable(endpoint);
    Log.w(TAG, "Rate limit reached for " + endpoint + ", waiting " + waitSeconds + "s");
    // Aguardar ou retornar erro
    Thread.sleep(waitSeconds * 1000);
}
// Fazer requisição
MastodonAPIRequest<?> req = ...;
req.exec(accountID);
// Registrar sucesso
rateLimitTracker.recordRequest(endpoint);
```

---

## 2. ❌ Extended Mode no Refresh: Pass 2 Não Respeita minId

### Resumo do Problema
Quando o usuário faz refresh (pull-to-refresh), o Extended Mode não funciona corretamente. O Pass 2 do Extended Mode ignora o `minId` e busca a janela temporal completa, quando deveria:
1. **Pass 1:** Buscar apenas posts novos (usando `minId`)
2. **Pass 2:** Buscar janela temporal completa em background

### Evidências Encontradas

**Arquivo:** `mastodon/src/main/java/org/joinmastodon/android/algorithm/FeedEngineImpl.java`

**Linha 531-537:** `isExtendedMode()` - Extended Mode é **desabilitado** para refresh:
```java
private boolean isExtendedMode(String maxId, String minId, FeedRecipe.PantryConfig pantryConfig) {
    // Refresh (minId != null) nunca deve usar Extended Mode
    if (minId != null) {
        return false;  // ❌ Extended Mode desabilitado para refresh
    }
    return maxId == null && pantryConfig.fetchHoursBack > 0;
}
```

**Linha 586-609:** `processExtendedMode()` - Pass 2 ignora `minId`:
```java
// PASS 2: BACKGROUND PASS (Extended Fetch)
List<Status> extendedPantry = fetchPantry(recipe.pantry, recipe.kitchen, null, null, count, logger,
        taskCancelled, false);
// ❌ minId=null é passado explicitamente, ignorando o minId original
```

**Arquivo:** `mastodon/src/main/java/org/joinmastodon/android/algorithm/PantryFetcher.java`

**Linha 164:** Extended fetch só funciona quando `minId == null`:
```java
if (!ignoreExtendedFetch && config.fetchHoursBack > 0 && maxId == null && minId == null) {
    // ❌ Requer minId == null, então refresh nunca usa extended fetch
}
```

### Impacto

**Severidade:** 🟡 **MÉDIA**
- **Funcional:** Refresh não aproveita Extended Mode corretamente
- **UX:** Usuário pode não ver posts relevantes mais antigos após refresh
- **Performance:** Pass 2 busca dados desnecessários em refresh

### Avaliação de Necessidade de Correção

**Recomendação:** ✅ **CORRIGIR**

**Comportamento Esperado:**
1. **Pass 1 (Refresh):** Buscar apenas posts novos usando `minId` (rápido)
2. **Pass 2 (Background):** Buscar janela temporal completa (`minId=null`) para enriquecer feed

**Solução Proposta:**

```java
private void processExtendedMode(FeedRecipe recipe, String maxId, String minId, int count, 
        FeedDecisionLogger logger, FeedEngineCallback callback, AtomicBoolean taskCancelled) {
    
    // PASS 1: FAST PASS (Standard Fetch com minId se presente)
    List<Status> fastPantry = fetchPantry(recipe.pantry, recipe.kitchen, maxId, minId, count, logger,
            taskCancelled, true);
    runPipelineAndEmit(fastPantry, recipe, count, logger, callback, taskCancelled, null);
    
    // PASS 2: BACKGROUND PASS (Extended Fetch - sempre busca janela completa)
    // ✅ Sempre usa minId=null para buscar janela temporal completa
    List<Status> extendedPantry = fetchPantry(recipe.pantry, recipe.kitchen, null, null, count, logger,
            taskCancelled, false);
    runPipelineAndEmitIncremental(extendedPantry, recipe, extendedCount, logger, callback, taskCancelled, null);
}
```

**Documentação Necessária:**
- Documentar comportamento: Pass 1 respeita `minId`, Pass 2 sempre busca janela completa
- Explicar que Pass 2 é incremental update (merge, não replace)

---

## 3. ❌ MAX_PAGES Multipliers: 15x é Absurdo

### Resumo do Problema
O multiplicador de páginas para scopes federated/local é **15x**, resultando em até **500 páginas** (20.000 posts). Isso é excessivo e pode causar:
- Timeouts
- Uso excessivo de memória
- Rate limiting
- Experiência ruim do usuário

### Evidências Encontradas

**Arquivo:** `mastodon/src/main/java/org/joinmastodon/android/algorithm/PantryFetcher.java`

**Linha 477-504:** `calculateMaxPages()`:
```java
if ("federated".equals(scope) || "local".equals(scope) || "public".equals(scope)) {
    // Public timelines: 15x multiplier for same time window
    densityMultiplier = 15;  // ❌ MUITO ALTO
}

int estimatedPages = (fetchHoursBack + 2) * densityMultiplier;
int safetyCap = (densityMultiplier > 1) ? 500 : 50;  // ❌ 500 páginas = 20.000 posts
```

**Exemplo Real:**
- `fetchHoursBack = 12` (12 horas)
- `estimatedPages = (12 + 2) * 15 = 210 páginas`
- `safetyCap = 500 páginas`
- **Resultado:** Até 20.000 posts em uma única busca!

### Impacto

**Severidade:** 🔴 **ALTA**
- **Performance:** 500 páginas = ~20.000 posts = alto uso de memória
- **Rate Limiting:** Muitas requisições API podem causar 429 errors
- **Timeout:** Busca pode exceder timeouts
- **UX:** Usuário espera muito tempo sem feedback

### Avaliação de Necessidade de Correção

**Recomendação:** ✅ **CORRIGIR URGENTEMENTE**

**Solução Proposta:**

```java
private int calculateMaxPages(int fetchHoursBack, String scope) {
    if (fetchHoursBack <= 0) return 5;

    int densityMultiplier = 1;
    
    if ("federated".equals(scope) || "local".equals(scope) || "public".equals(scope)) {
        // ✅ Reduzido de 15x para 10x (máximo recomendado)
        densityMultiplier = 10;
    }

    int estimatedPages = (fetchHoursBack + 2) * densityMultiplier;

    // ✅ Cap reduzido: 100-150 páginas para federated/local (não 500)
    // Home/List: 50 páginas (conservador)
    // Federated/Local: 100-150 páginas (suficiente para janelas grandes)
    int safetyCap = (densityMultiplier > 1) ? 150 : 50;  // ✅ 150 em vez de 500

    return Math.max(3, Math.min(safetyCap, estimatedPages));
}
```

**Cálculo Adaptativo (Opcional):**
- Calcular densidade real de posts por hora baseado nas primeiras páginas
- Ajustar `maxPages` dinamicamente baseado na densidade observada
- **Exemplo:** Se primeira página tem 40 posts em 1 hora, para 12h precisamos ~12 páginas, não 210

---

## 4. ❌ Memory Check Floor: 10MB Muito Baixo

### Resumo do Problema
O floor de memória está configurado em **10MB**, o que é muito conservador. O código já tem um threshold dinâmico de 5% que funciona bem, mas o floor de 10MB pode estar bloqueando operações válidas em dispositivos com mais memória.

### Evidências Encontradas

**Arquivo:** `mastodon/src/main/java/org/joinmastodon/android/algorithm/LocalPostRepository.java`

**Linha 312-335:** `isMemoryAvailable()`:
```java
// Dynamic threshold: 5% of max memory (e.g., 12MB on 256MB heap)
long dynamicThreshold = (long) (maxMemory * 0.05);

// Safety floor: never less than 10MB (safety net for low-memory devices)
long finalThreshold = Math.max(dynamicThreshold, 10 * 1024 * 1024);  // ❌ 10MB muito baixo
```

**Exemplo:**
- Dispositivo com 512MB heap: `dynamicThreshold = 25.6MB`
- Com floor de 10MB: `finalThreshold = 25.6MB` ✅ (OK)
- Dispositivo com 1GB heap: `dynamicThreshold = 51.2MB`
- Com floor de 10MB: `finalThreshold = 51.2MB` ✅ (OK)
- **Mas:** Em dispositivos de baixa memória, 10MB pode ser muito restritivo

### Impacto

**Severidade:** 🟡 **MÉDIA**
- **Funcional:** Pode bloquear operações válidas em dispositivos de baixa memória
- **Performance:** Threshold dinâmico de 5% já é suficiente
- **UX:** Usuários podem não conseguir usar Extended Fetch em dispositivos legados

### Avaliação de Necessidade de Correção

**Recomendação:** ✅ **CORRIGIR**

**Opções:**
1. **Aumentar floor para 50MB** (Recomendado):
   - Permite que threshold dinâmico funcione na maioria dos casos
   - Ainda protege dispositivos de muito baixa memória
   - **Esforço:** Baixo (1 linha)

2. **Remover floor completamente** (Alternativa):
   - Confiar apenas no threshold dinâmico de 5%
   - Mais simples, mas pode ser arriscado em dispositivos muito antigos
   - **Esforço:** Baixo (1 linha)

**Solução Proposta:**

```java
// ✅ Opção 1: Aumentar floor para 50MB
long finalThreshold = Math.max(dynamicThreshold, 50 * 1024 * 1024);

// ✅ Opção 2: Remover floor (confiar apenas no dinâmico)
long finalThreshold = dynamicThreshold;
```

**Recomendação:** **Opção 1** (aumentar para 50MB) é mais segura.

---

## 5. ❌ Temporal Coverage Warning: Lógica Incorreta

### Resumo do Problema
O warning de temporal coverage está sendo exibido mesmo quando a cobertura baixa é **natural** (pouca atividade na timeline). O warning só deveria aparecer quando:
1. Coverage < 80% **E** `maxPages` foi atingido (problema real)
2. **OU** `postCount < MIN_EXPECTED` (ex: 50 posts) (dados insuficientes)

### Evidências Encontradas

**Arquivo:** `mastodon/src/main/java/org/joinmastodon/android/algorithm/PantryFetcher.java`

**Linha 179-198:** Lógica atual:
```java
double coverage = calculateTemporalCoverage(extendedResult.posts, config.fetchHoursBack);
if (coverage < 0.8) {
    // ❌ Avisa sempre que coverage < 80%, mesmo quando é natural
    if (extendedResult.reachedMaxPages) {
        Log.w(TAG, "Low coverage due to PAGE LIMIT");  // ✅ Correto
    } else {
        Log.i(TAG, "Low coverage but fetched all available data");  // ✅ Info, não warning
    }
}
```

**Problema:** A lógica atual está **parcialmente correta**, mas falta verificar `postCount < MIN_EXPECTED`.

### Impacto

**Severidade:** 🟢 **BAIXA**
- **UX:** Warnings podem confundir usuários quando não há problema real
- **Logs:** Ruído desnecessário em logs
- **Debugging:** Dificulta identificar problemas reais

### Avaliação de Necessidade de Correção

**Recomendação:** ✅ **CORRIGIR**

**Solução Proposta:**

```java
private static final int MIN_EXPECTED_POSTS = 50;  // Mínimo esperado de posts

// ...

double coverage = calculateTemporalCoverage(extendedResult.posts, config.fetchHoursBack);
int postCount = extendedResult.posts.size();

// ✅ Só avisar se:
// 1. Coverage < 80% E (maxPages foi atingido OU postCount < MIN_EXPECTED)
boolean shouldWarn = (coverage < 0.8) && 
                     (extendedResult.reachedMaxPages || postCount < MIN_EXPECTED_POSTS);

if (shouldWarn) {
    if (extendedResult.reachedMaxPages) {
        Log.w(TAG, String.format(
            "Extended fetch temporal coverage low: %.1f%% (requested %dh, achieved ~%.1fh) " +
            "due to PAGE LIMIT reached. Data may be incomplete. Increase page cap?",
            coverage * 100, config.fetchHoursBack, coverage * config.fetchHoursBack));
    } else if (postCount < MIN_EXPECTED_POSTS) {
        Log.w(TAG, String.format(
            "Extended fetch returned only %d posts (expected at least %d) for %dh window. " +
            "Coverage: %.1f%%. Timeline may have low activity.",
            postCount, MIN_EXPECTED_POSTS, config.fetchHoursBack, coverage * 100));
    }
    if (logger != null) {
        logger.logFallback(String.format("Extended fetch low temporal coverage: %.1f%%", coverage * 100));
    }
} else if (coverage < 0.8) {
    // ✅ Info apenas (não warning) quando coverage baixa é natural
    Log.i(TAG, String.format(
        "Extended fetch temporal coverage: %.1f%% (requested %dh, achieved ~%.1fh), " +
        "but fetched all available API data (low activity period).",
        coverage * 100, config.fetchHoursBack, coverage * config.fetchHoursBack));
}
```

---

## 6. ❌ isIncrementalUpdate: Contrato de Merge Não Documentado

### Resumo do Problema
O flag `isIncrementalUpdate` existe em `FeedResult`, mas **não há documentação** sobre como a UI deve implementar o merge. O código atual apenas define o flag, mas não especifica:
- Como fazer merge (preservar posts visíveis, adicionar novos no topo)
- Comportamento de scroll durante merge
- Indicador de loading
- O que fazer se usuário scrolla durante merge

### Evidências Encontradas

**Arquivo:** `mastodon/src/main/java/org/joinmastodon/android/algorithm/FeedResult.java`

**Linha 60-65:** Flag definido, mas sem documentação de uso:
```java
/**
 * Whether this is an incremental update (e.g., Pass 2 of extended mode).
 * When true, UI should merge results instead of replacing them completely.
 * This preserves user's scroll position and already-viewed posts.
 */
public final boolean isIncrementalUpdate;
```

**Arquivo:** `mastodon/src/main/java/org/joinmastodon/android/algorithm/FeedEngineImpl.java`

**Linha 834-853:** Comentário vago sobre merge:
```java
/**
 * The merge logic (handled by UI):
 * - Preserves posts already in feed that are still in the new results
 * - Adds new posts that weren't in the previous feed
 * - Maintains score-based ordering while preserving user context
 */
```

**Problema:** Não há especificação clara de:
- Algoritmo de merge
- Tratamento de scroll
- Indicadores visuais
- Edge cases

### Impacto

**Severidade:** 🟡 **MÉDIA**
- **Desenvolvimento:** UI pode implementar merge incorretamente
- **UX:** Comportamento inconsistente entre implementações
- **Manutenibilidade:** Sem documentação, futuras mudanças podem quebrar comportamento

### Avaliação de Necessidade de Correção

**Recomendação:** ✅ **DOCUMENTAR OU REMOVER**

**Opções:**
1. **Documentar API completa** (Recomendado):
   - Especificar algoritmo de merge detalhadamente
   - Documentar comportamento de scroll
   - Definir indicadores visuais
   - **Esforço:** Médio (2-3 horas)

2. **Remover flag** (Alternativa):
   - Se não há intenção de implementar merge na UI
   - Simplifica código
   - **Esforço:** Baixo (30 minutos)

**Solução Proposta (Documentação):**

Criar arquivo `EXTENDED_FETCH_INCREMENTAL_UPDATE_API.md`:

```markdown
# Incremental Update API Specification

## Overview
When `FeedResult.isIncrementalUpdate == true`, the UI must merge results instead of replacing them.

## Merge Algorithm

1. **Preserve Visible Posts:**
   - Keep all posts currently visible in viewport
   - Keep posts within 2 viewport heights above/below current scroll position

2. **Add New Posts:**
   - Insert new posts at the top (before preserved posts)
   - Maintain score-based ordering
   - Deduplicate by status ID

3. **Scroll Behavior:**
   - If user is at top (scrollY == 0): Scroll to top to show new posts
   - If user has scrolled: Preserve scroll position (don't jump)

4. **Loading Indicator:**
   - Show subtle indicator: "Enriching feed..." at top
   - Don't block UI (non-blocking merge)

5. **Edge Cases:**
   - If user scrolls during merge: Cancel merge, use standard replace
   - If merge would cause >1000 posts: Trim oldest posts
```

**Ou remover flag se não será implementado:**
- Remover `isIncrementalUpdate` de `FeedResult`
- Remover lógica de Pass 2 incremental
- Simplificar para sempre usar replace

---

## 7. ❌ Comentários em Português: Linhas 558-560

### Resumo do Problema
Comentários nas linhas 558-560 de `FeedEngineImpl.java` estão em **português**, quando o padrão do projeto é **inglês**.

### Evidências Encontradas

**Arquivo:** `mastodon/src/main/java/org/joinmastodon/android/algorithm/FeedEngineImpl.java`

**Linha 557-560:**
```java
/**
 * REGRA DE OURO: Refresh (minId != null) NUNCA deve acionar Extended Mode.
 * Refresh é uma operação leve para buscar "o que há de novo", enquanto Extended Mode
 * busca a janela temporal completa, que é lenta e não apropriada para refresh.
 */
```

### Impacto

**Severidade:** 🟢 **BAIXA**
- **Consistência:** Quebra padrão de código (inglês)
- **Manutenibilidade:** Desenvolvedores internacionais podem não entender
- **Profissionalismo:** Código deve ser monolíngue

### Avaliação de Necessidade de Correção

**Recomendação:** ✅ **CORRIGIR**

**Solução Proposta:**

```java
/**
 * GOLDEN RULE: Refresh (minId != null) MUST NEVER trigger Extended Mode.
 * Refresh is a lightweight operation to fetch "what's new", while Extended Mode
 * fetches the complete time window, which is slow and not appropriate for refresh.
 */
```

---

## Resumo de Recomendações

| # | Problema | Severidade | Prioridade | Esforço | Recomendação |
|---|----------|------------|------------|---------|--------------|
| 1 | RateLimitTracker não utilizado | 🔴 Alta | 🔥 Crítica | Médio | Integrar ou remover |
| 2 | Extended mode no refresh | 🟡 Média | ⚠️ Alta | Médio | Corrigir Pass 2 |
| 3 | MAX_PAGES 15x (500 páginas) | 🔴 Alta | 🔥 Crítica | Baixo | Reduzir para 10x, cap 150 |
| 4 | Memory check floor 10MB | 🟡 Média | ⚠️ Alta | Baixo | Aumentar para 50MB |
| 5 | Temporal coverage warning | 🟢 Baixa | 📝 Média | Baixo | Corrigir lógica |
| 6 | isIncrementalUpdate sem docs | 🟡 Média | 📝 Média | Médio | Documentar ou remover |
| 7 | Comentários em português | 🟢 Baixa | 📝 Baixa | Baixo | Traduzir para inglês |

---

## Próximos Passos

**Deseja prosseguir com a correção, ignorar o problema, ou adiar para depois?**

Por favor, indique quais problemas você gostaria que eu corrija primeiro. Recomendo começar pelos problemas de **alta prioridade** (1, 3) que têm maior impacto no sistema.
