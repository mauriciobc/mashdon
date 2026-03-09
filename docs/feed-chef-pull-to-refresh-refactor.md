# Refatorar pull-to-refresh em recipe timelines (merge por score)

## Alinhamento com o skill android-java

A implementação deve seguir o skill **android-java**:

- **Null safety:** Sempre checar `result.scoreMap != null` (e `fullResult.scoreMap != null`) antes de `scoreMapForSorting.putAll(...)`. Evitar NPE ao acessar o mapa.
- **Lifecycle / vazamentos:** Não guardar referência a `Activity` ou `Context` dentro de `scoreMapForSorting` (o mapa só guarda `String` → `Double`). Opcional: em `onDestroyView()`, fazer `scoreMapForSorting.clear()` para ajudar o GC quando o fragment for destruído.
- **UI na main thread:** As atualizações em `data`, `scoreMapForSorting`, `rebuildAllDisplayItems()` e `refreshDone()` já ocorrem no callback do engine, que é disparado na UI thread (`postToUi` no FeedEngineImpl). Não mover trabalho pesado para a UI thread além do necessário (ordenar uma lista de tamanho razoável é aceitável).
- **Código existente:** Manter o estilo e padrões já usados em `FeedChefTimelineFragment` (nomes, indentação, tratamento de `getActivity() == null` e `generation != requestGeneration.get()`).
- **Simplicidade:** Não introduzir ViewModel ou camada extra para este refactor; a mudança fica no fragment, conforme o padrão já usado nesta tela.

---

## Situação atual

- **Onde:** `FeedChefTimelineFragment.java` trata o pull-to-refresh em `doLoadData()`.
- **Fluxo:** Com `refreshing && sinceID != null` o modo é `REFRESH_NEWER`. O engine chama `fetchPantryNewer(sinceId, count)`, aplica Diet/Kitchen e devolve um `FeedResult` com `items` e `scoreMap`.
- **Problema:** O fragment faz `prependItems(itemsToShow, true)`: os novos posts vão sempre para o início da lista, sem considerar o score.

O cache (lista `data`) já **não** é limpo no refresh. A mudança desejada é só a forma de inserção: **merge por score** em vez de prepend.

## Abordagem

1. Manter o cache intacto (não chamar `onDataLoaded()` no refresh).
2. Só acrescentar posts novos (continuar a usar `dedupeAgainstCurrent`).
3. Ordenar por score: manter um mapa de scores no fragment; no refresh, juntar novos à `data`, atualizar o mapa, ordenar `data` por score (descendente) e reconstruir a UI.

## Alterações em `FeedChefTimelineFragment.java`

1. **Campo:** `Map<String, Double> scoreMapForSorting` (ex.: `new HashMap<>()`). Inicializar onde os outros campos do fragment são declarados.
2. **Atualizar scoreMap em todos os resultados:**
   - Em `onCompleteWithResult`: para qualquer modo, se `result.scoreMap != null`, `scoreMapForSorting.putAll(result.scoreMap)`.
   - Em `onTimelineCacheUpdated`: se `fullResult.scoreMap != null`, `scoreMapForSorting.putAll(fullResult.scoreMap)`.
3. **Ramo REFRESH_NEWER:** Em vez de `prependItems(itemsToShow, true)`:
   - Se `!itemsToShow.isEmpty()`: `data.addAll(itemsToShow)`, atualizar `scoreMapForSorting` com `result.scoreMap` (com null check), chamar `sortDataByScore()`, depois `rebuildAllDisplayItems()`.
   - Chamar `refreshDone()` e a lógica do botão “novos posts” como hoje.
4. **Método `sortDataByScore()`:** Ordenar `data` com um `Comparator<Status>`: maior score primeiro; usar `scoreMapForSorting.get(id)`; se não houver score, usar `Double.NEGATIVE_INFINITY` para enviar ao final. Garantir que o comparador não assume `status.id` nulo (checar e tratar).
5. **Opcional (android-java lifecycle):** Em `onDestroyView()`, antes de `super.onDestroyView()`, chamar `scoreMapForSorting.clear()`.

## Engine

Nenhuma alteração no `FeedEngineImpl`; ele já devolve `scoreMap` no `FeedResult` para REFRESH_NEWER.

## Casos especiais

- Lista vazia: `getNewestKnownID()` null → modo INITIAL_FAST, sem mudança.
- Refresh sem novos posts: `itemsToShow` vazio → só `refreshDone()` e botão; não ordenar.
- `onTimelineCacheUpdated`: manter `mergeReplaceWithRebuild`; apenas acrescentar a atualização de `scoreMapForSorting`.
