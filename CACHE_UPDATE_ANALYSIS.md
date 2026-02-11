# Análise de Iterações de Cache - FeedChefTimelineFragment

## 📍 Pontos de Atualização do Cache

Baseado na análise do código, `updatePostCache()` é chamado em **6 locais diferentes**:

### 1. **Primeiro Carregamento Inicial** (linha 891)
- **Quando:** Após `onCompleteWithResult` do primeiro `performEngineLoad`
- **Quantidade:** ~20 posts (count padrão)
- **Frequência:** 1 vez por sessão (quando `isFirstLoad = true`)
- **Contexto:** Carregamento inicial da timeline

### 2. **Background Fetch** (linhas 324, 332)
- **Quando:** Após primeiro carregamento completar (`startBackgroundFetch()`)
- **Quantidade:** ~80 posts
- **Frequência:** 1 vez após primeiro carregamento
- **Contexto:** Busca em background para popular cache

### 3. **Refresh (Swipe Down)** (linha 257)
- **Quando:** Durante `rebuildTimelineFromCache` → `combineCachedAndNewPostsForRefresh`
- **Quantidade:** ~40 posts novos (combinados com cache existente)
- **Frequência:** A cada refresh do usuário
- **Contexto:** Reconstrução da timeline usando cache + novos posts

### 4. **Paginação (Scroll Down)** (linha 891)
- **Quando:** Após `onCompleteWithResult` de paginação normal
- **Quantidade:** ~20 posts (count padrão)
- **Frequência:** A cada paginação
- **Contexto:** Carregamento de mais posts ao scrollar

### 5. **Callback Padrão (Fallback)** (linha 358)
- **Quando:** `createStandardCallback` → `onComplete` (método deprecated)
- **Quantidade:** Variável (resultado do `processFeed`)
- **Frequência:** Raro (fallback se `onCompleteWithResult` não for chamado)
- **Contexto:** Compatibilidade retroativa

### 6. **Standard Fetch (Fallback Refresh)** (linha 200)
- **Quando:** `rebuildTimelineFromCache` quando não há cache suficiente
- **Quantidade:** ~20 posts
- **Frequência:** Raro (quando cache < 10 posts)
- **Contexto:** Fallback quando cache está vazio

---

## 🔄 Fluxo Esperado de Iterações

### Cenário 1: Primeira Abertura da Timeline
```
1. Iteração #1: Primeiro carregamento (20 posts) 
   → Cache: 0 -> ~20 posts
   
2. Iteração #2: Background fetch (80 posts)
   → Cache: ~20 -> ~100 posts
```

### Cenário 2: Refresh (Swipe Down)
```
1. Iteração #N: Busca novos posts (40 posts)
   → Cache: ~X -> ~X+40 posts (com deduplicação)
```

### Cenário 3: Paginação (Scroll)
```
1. Iteração #N: Paginação (20 posts)
   → Cache: ~X -> ~X+20 posts (com deduplicação)
```

### Cenário 4: Refresh Rápido Múltiplo (Possível Problema)
```
1. Iteração #N: Refresh 1 (40 posts) - início
2. Iteração #N+1: Refresh 2 (40 posts) - antes do #1 completar? ⚠️
3. Iteração #N+2: Background fetch ainda rodando? ⚠️
```

---

## ⚠️ Possíveis Problemas Detectados

### 1. **Múltiplas Chamadas Simultâneas**
- **Risco:** Se usuário fizer refresh muito rápido, pode haver múltiplas chamadas de `rebuildTimelineFromCache` simultâneas
- **Proteção Atual:** 
  - `debouncedRefresh()` previne refreshes muito próximos (< 1 segundo)
  - `currentRefreshRequestId` ignora resultados stale
  - Mas não previne múltiplas chamadas a `updatePostCache` de diferentes threads

### 2. **Background Fetch + Refresh Simultâneos**
- **Risco:** Background fetch pode ainda estar rodando quando refresh acontece
- **Proteção Atual:**
  - `isEngineShutdown` flag
  - `engine.cancel()` no refresh
  - Mas cache pode ser atualizado por ambos antes do cancelamento

### 3. **Deduplicação Pode Não Ser Suficiente**
- **Risco:** Se posts são adicionados muito rapidamente, deduplicação pode perder alguns
- **Proteção Atual:**
  - `ConcurrentHashMap` é thread-safe
  - Deduplicação por `contentId` e `post.id`
  - Mas lógica de eviction pode remover posts recentes se cache estiver cheio

---

## 📊 Métricas Esperadas

Com o novo logging, você verá logs como:
```
updatePostCache [ITERATION #1]: received 20 posts, added 20 new, removed 0 old, cache: 0 -> 20 total
updatePostCache [ITERATION #2]: received 80 posts, added 75 new, removed 0 old, cache: 20 -> 95 total
updatePostCache [ITERATION #3]: received 40 posts, added 15 new, removed 5 old, cache: 95 -> 105 total
```

### Análise de Padrões Esperados:
- **Iterações normais:** Espaçadas por > 1 segundo
- **Iterações problemáticas:** Múltiplas em < 1 segundo
- **Taxa de adição:** Normalmente 50-100% dos posts recebidos são novos
- **Taxa de remoção:** Apenas quando cache > 500 posts

---

## 🔍 Como Verificar

Execute após interagir com o app:
```bash
./analyze_cache_iterations.sh
```

Ou manualmente:
```bash
adb logcat -d | grep "updatePostCache.*ITERATION"
```

---

## ✅ Validações a Fazer

1. **Número de iterações é razoável?**
   - Primeira carga: ~2 iterações (initial + background)
   - Cada refresh: ~1 iteração
   - Cada paginação: ~1 iteração

2. **Há iterações duplicadas ou muito próximas?**
   - Múltiplas iterações em < 1 segundo = problema

3. **Taxa de posts novos é esperada?**
   - Primeira vez: 100% novos
   - Refresh: 20-50% novos (resto são duplicados)
   - Paginação: 80-100% novos

4. **Cache está crescendo demais?**
   - Deve estabilizar em ~100-300 posts para uso normal
   - Se passar de 500, eviction deve remover posts antigos
