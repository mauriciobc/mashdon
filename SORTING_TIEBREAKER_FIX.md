# Correção: Problema de Ordenação na Timeline "Trendy"

## Problema Identificado

Um post com **0 favoritos e 0 boosts** aparecia na **segunda posição** da timeline "Trendy", o que não deveria acontecer.

## Causa Raiz Investigada

O problema pode ter múltiplas causas:

1. **ScoreMap incompleto**: O `scoreMap` era construído apenas dos posts que passaram pelo heat filter (`scored`), mas após o clustering, a lista `currentList` pode ter sido modificada. Se algum post não estivesse no `scoreMap`, o fallback recalcularia o score, possivelmente dando um valor diferente.

2. **Ordem de construção**: O `scoreMap` era construído DEPOIS do clustering, mas a partir da lista `scored` (ANTES do clustering). Embora todos os posts em `currentList` devessem estar em `scored`, garantir isso explicitamente evita problemas.

## Solução Implementada (Correção Final)

**Garantir que o `scoreMap` contenha TODOS os posts de `currentList` após o clustering:**

1. **Construir `scoreMap` ANTES do clustering**: Isso garante que todos os posts que passaram pelo heat filter tenham scores no mapa.

2. **Verificar e preencher scores faltantes APÓS o clustering**: Após o clustering modificar `currentList`, verificar se todos os posts em `currentList` têm scores no `scoreMap`. Se algum post não estiver no mapa, recalcular seu score e adicioná-lo.

### Código Modificado:

```java
// Build score map from scored list BEFORE clustering (all posts that passed heat filter)
Map<String, Double> scoreMap = new HashMap<>();
Set<String> hotPostIds = new HashSet<>();
buildScoreMapAndHotPosts(scored, scoreMap, hotPostIds, p90Threshold);

// Unwrap scored for clustering steps
List<Status> currentList = unwrapScoredList(scored);
Map<String, Double> scoreMapForClustering = buildScoreMapForClustering(scored);

// Apply clustering and diversity filters
currentList = applyClusteringAndDiversity(currentList, config, scoreMapForClustering, logger);

// Ensure scoreMap contains ALL posts from currentList (after clustering may have reordered)
// Rebuild scoreMap if any posts are missing (fallback to recalculate score)
for (Status status : currentList) {
    Status content = status.reblog != null ? status.reblog : status;
    if (content.id != null && !scoreMap.containsKey(content.id)) {
        // Post is in currentList but not in scoreMap - recalculate score
        double recalculatedScore = calculateScore(status, config, now, trendScores,
                finalServerContext, trendingMod, null);
        scoreMap.put(content.id, recalculatedScore);
    }
}
```

## Arquivos Modificados

1. `KitchenRanker.java` - Método `applyKitchen()` (linhas ~162-185)

## Comportamento Esperado

Agora:

1. **Todos os posts em `currentList`** (após clustering) têm scores no `scoreMap`
2. **Não há necessidade de fallback** durante a ordenação (a menos que haja um bug)
3. **Ordenação consistente** usando os scores calculados originalmente

## Validação

- ✅ Compilação bem-sucedida
- ✅ Build concluído com sucesso

## Teste Recomendado

1. Abrir a timeline "Trendy"
2. Verificar que posts na segunda posição têm scores apropriados
3. Monitorar logs para garantir que nenhum post precise usar fallback durante ordenação
