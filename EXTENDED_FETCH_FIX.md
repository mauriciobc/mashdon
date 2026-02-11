# Correção: Extended Fetch não Executava no Refresh

## Problema Identificado

O **Extended Mode** (dois passes com Extended Fetch) não estava sendo executado quando o usuário fazia **pull-to-refresh** na timeline.

### Causa Raiz

**Condição Original:**
```java
boolean isExtendedMode = isExtendedMode(maxId, recipe.pantry) && minId == null;
```

**Problema:**
- Quando o usuário faz pull-to-refresh, `FeedChefTimelineFragment` passa `minId` (ID do primeiro post)
- A condição `minId == null` bloqueava o Extended Mode no refresh
- Extended Mode só funcionava no carregamento inicial

**Logs Observados:**
```
FEED_TRACE: Starting STANDARD SINGLE PASS  // ❌ Extended Mode não executado
```

**Resultado:**
- Apenas 40 posts eram processados (Pass 1 apenas)
- Extended Fetch não era executado
- Janela temporal não era coberta completamente

## Correção Aplicada

### 1. Remover Restrição de `minId == null` para Extended Mode

**Arquivo:** `FeedEngineImpl.java` (linha ~514)

**Antes:**
```java
// Extended mode is only for initial load (maxId == null) and not relevant for "new posts" refresh (minId != null)
boolean isExtendedMode = isExtendedMode(maxId, recipe.pantry) && minId == null;
```

**Depois:**
```java
// Check for "Extended Mode" (Refresh + fetchHoursBack > 0)
// Extended mode works for:
// 1. Initial load (maxId == null && minId == null)
// 2. Full refresh (maxId == null && minId != null) - user wants to see full time window again
// Extended mode does NOT work for pagination (maxId != null)
// 
// CORREÇÃO: Permitir Extended Mode no refresh completo (pull-to-refresh)
// Quando o usuário faz pull-to-refresh, ele quer ver posts de toda a janela temporal,
// não apenas posts novos. Por isso, Extended Mode deve funcionar mesmo com minId != null.
boolean isExtendedMode = isExtendedMode(maxId, recipe.pantry);
```

**Impacto:**
- Extended Mode agora funciona no refresh completo
- Usuário vê posts de toda a janela temporal ao fazer pull-to-refresh

### 2. Garantir que Pass 2 Use `minId=null` para Extended Fetch

**Arquivo:** `FeedEngineImpl.java` (linha ~579)

**Antes:**
```java
List<Status> extendedPantry = fetchPantry(recipe.pantry, recipe.kitchen, maxId, null, count, logger,
        taskCancelled, false);
```

**Depois:**
```java
// IMPORTANTE: Passar minId=null para permitir Extended Fetch funcionar
// O Extended Fetch precisa de minId=null para buscar toda a janela temporal
List<Status> extendedPantry = fetchPantry(recipe.pantry, recipe.kitchen, null, null, count, logger,
        taskCancelled, false);
```

**Impacto:**
- Pass 2 sempre busca a janela temporal completa (não apenas posts novos)
- Extended Fetch funciona corretamente no Pass 2

### 3. Atualizar Comentário em PantryFetcher

**Arquivo:** `PantryFetcher.java` (linha ~119)

**Antes:**
```java
// Check if extended fetch is enabled (only on initial load, not pagination or refresh)
```

**Depois:**
```java
// Check if extended fetch is enabled
// Extended fetch works when:
// - ignoreExtendedFetch is false (Pass 2 of Extended Mode)
// - fetchHoursBack > 0 (extended mode is configured)
// - maxId == null (not pagination, but can be refresh)
// - minId == null (required for Extended Fetch to work - it needs to fetch full time window)
```

## Comportamento Após Correção

### Carregamento Inicial
1. ✅ Extended Mode executado
2. ✅ Pass 1: Fast pass (40 posts)
3. ✅ Pass 2: Extended fetch (até 600 posts de 12h)
4. ✅ Janela temporal completa coberta

### Pull-to-Refresh
1. ✅ Extended Mode executado (CORRIGIDO)
2. ✅ Pass 1: Fast pass (40 posts recentes)
3. ✅ Pass 2: Extended fetch (até 600 posts de 12h) (CORRIGIDO)
4. ✅ Janela temporal completa coberta (CORRIGIDO)

### Paginação (Scroll)
1. ✅ Standard Mode (não usa Extended Fetch)
2. ✅ Comportamento normal de paginação

## Logs Esperados Após Correção

**No Refresh:**
```
FEED_TRACE: Starting PASS 1: FAST PASS (Standard Fetch)
FEED_TRACE: Finished PANTRY stage, items: 40
FEED_TRACE: Starting PASS 2: BACKGROUND PASS (Extended Fetch)
Extended fetch (API) starting for scope=federated, hours=12
Extended fetch (API) completed: 600 posts in 15 pages, scope=federated, hours=12
FEED_TRACE: Finished PANTRY stage, items: 600
Pass 2: Extended count = 160 (Pass 1 used count = 40, fetched 600 posts)
```

## Validação

### Testes Necessários

1. **Carregamento Inicial:**
   - Abrir timeline "Fed Trendy"
   - Verificar logs: "Starting PASS 1" e "Starting PASS 2"
   - Verificar: "Extended fetch (API) completed"

2. **Pull-to-Refresh:**
   - Fazer pull-to-refresh na timeline
   - Verificar logs: "Starting PASS 1" e "Starting PASS 2"
   - Verificar: "Extended fetch (API) completed"
   - Verificar: Janela temporal de 8-12h coberta

3. **Pagination:**
   - Scroll até o final da timeline
   - Verificar: Standard Mode (sem Extended Fetch)
   - Verificar: Comportamento normal

### Métricas de Sucesso

- ✅ Extended Mode executado no refresh
- ✅ Pass 2 retorna 160 posts (vs 40 antes)
- ✅ Janela temporal coberta: 8-12h (67-100%)
- ✅ Posts de 6-12h aparecem no feed

## Impacto

### Antes da Correção
- ❌ Extended Mode não executava no refresh
- ❌ Apenas 40 posts processados
- ❌ Janela temporal: 4h (33.3%)
- ❌ Posts de 6-12h não apareciam

### Depois da Correção
- ✅ Extended Mode executa no refresh
- ✅ 160 posts processados (Pass 2)
- ✅ Janela temporal esperada: 8-12h (67-100%)
- ✅ Posts de 6-12h aparecem com engajamento

## Arquivos Modificados

1. `mastodon/src/main/java/org/joinmastodon/android/algorithm/FeedEngineImpl.java`
   - Linha ~514: Removida restrição `minId == null` para Extended Mode
   - Linha ~579: Pass 2 sempre usa `maxId=null, minId=null` para Extended Fetch

2. `mastodon/src/main/java/org/joinmastodon/android/algorithm/PantryFetcher.java`
   - Linha ~119: Comentário atualizado para refletir novo comportamento

## Conclusão

A correção permite que o Extended Mode funcione tanto no carregamento inicial quanto no refresh completo, garantindo que a janela temporal de 12 horas seja coberta em ambos os casos. Isso é essencial para que o TimeBonus adaptativo e o Smart Decay funcionem corretamente.
