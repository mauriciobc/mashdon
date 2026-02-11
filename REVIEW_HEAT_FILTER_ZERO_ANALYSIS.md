# Análise de Revisão: Heat Filter "0 = Off" e Feed Reordenado

## 📋 Resumo do Problema

A proposta sugere uma mudança fundamental na filosofia do Feed Chef:
- **De:** "Feed Curado" (corta posts com baixo score)
- **Para:** "Feed Reordenado" (mantém tudo, apenas ordena por qualidade)

O objetivo é permitir que usuários vejam **todos os posts de 8 horas**, apenas ordenados por score, sem descartar conteúdo.

### Desafio Principal: O "Pagination Paradox"

Quando você quer ordenar por score em uma janela de 8 horas, não pode usar paginação padrão porque:
- Um post viral pode estar na página 15 (7 horas atrás)
- Se você só busca a página 1, perde o post viral
- É necessário buscar **todos os posts** da janela antes de ordenar

## 🔍 Evidências Encontradas

### 1. Implementação Atual do HeatFilter

**Arquivo:** `mastodon/src/main/java/org/joinmastodon/android/algorithm/KitchenRanker.java`

**Linhas 277-419:** Método `applyHeatFilter()` e `applyHeatFilterForModifier()`

**Comportamento Atual:**
- ✅ Valida percentis: 50, 75, 90
- ✅ Normaliza percentis inválidos (> 0) para o mais próximo válido
- ❌ **NÃO trata `percentileThreshold = 0` como "desabilitado"**
- ❌ **NÃO trata `percentileThreshold = null` explicitamente como "off"**

**Código Relevante:**
```java
// Linha 284: Verifica se percentileThreshold não é null
if ("heat".equals(mod.type) && mod.percentileThreshold != null) {
    applyHeatFilterForModifier(scored, mod, logger);
}

// Linhas 300-314: Normaliza percentis inválidos, mas não trata 0
if (originalPercentile != 50 && originalPercentile != 75 && originalPercentile != 90
        && originalPercentile > 0) {
    // Normaliza para P50/P75/P90
}
```

**Problema Identificado:**
- Se `percentileThreshold = 0`, o código atual **não entra** no bloco de normalização (porque `0 > 0` é falso)
- Mas também **não verifica explicitamente** se `percentileThreshold <= 0` para pular o filtro
- O método `calculatePercentile()` (linha 661) retorna `-1.0` quando `percentile <= 0`, o que pode causar comportamento inesperado

### 2. Extended Mode (Two-Pass) Já Existe

**Arquivo:** `mastodon/src/main/java/org/joinmastodon/android/algorithm/FeedEngineImpl.java`

**Linhas 512-589:** Método `processExtendedMode()`

**Comportamento Atual:**
- ✅ **Já implementa a estratégia Two-Pass proposta!**
- ✅ Pass 1: Busca rápida (standard fetch), emite imediatamente
- ✅ Pass 2: Busca estendida (extended fetch), substitui resultados
- ✅ Ativado quando `fetchHoursBack > 0` e `maxId == null`

**Código Relevante:**
```java
// Linha 544-546: Verifica se deve usar Extended Mode
private boolean isExtendedMode(String maxId, FeedRecipe.PantryConfig pantryConfig) {
    return maxId == null && pantryConfig.fetchHoursBack > 0;
}

// Linhas 559-589: Implementa Two-Pass
private void processExtendedMode(...) {
    // PASS 1: FAST PASS
    List<Status> fastPantry = fetchPantry(..., true); // ignoreExtendedFetch = true
    runPipelineAndEmit(fastPantry, ...); // Emite imediatamente
    
    // PASS 2: BACKGROUND PASS
    List<Status> extendedPantry = fetchPantry(..., false); // ignoreExtendedFetch = false
    runPipelineAndEmit(extendedPantry, ...); // Substitui resultados
}
```

**Conclusão:** A infraestrutura para "Bucket Fetch" e "Two-Pass Loading" **já existe** e funciona!

### 3. PantryFetcher com Time-Based Pagination

**Arquivo:** `mastodon/src/main/java/org/joinmastodon/android/algorithm/PantryFetcher.java`

**Linhas 364-447:** Método `fetchPantryExtendedFromAPI()`

**Comportamento Atual:**
- ✅ Busca posts via API até atingir o cutoff de tempo (`fetchHoursBack`)
- ✅ Usa paginação baseada em tempo, não em contagem
- ✅ Limite de segurança: 15 páginas (600 posts) ou 60 segundos

**Código Relevante:**
```java
// Linha 375: Calcula cutoff baseado em horas
java.time.Instant cutoff = java.time.Instant.now()
    .minus(config.fetchHoursBack, java.time.temporal.ChronoUnit.HOURS);

// Linhas 386-440: Loop de paginação até atingir cutoff
while (!reachedCutoff && pagesFetched < MAX_PAGES) {
    List<Status> pageResult = fetchScopeSync(...);
    for (Status status : pageResult) {
        if (timelineDate.isAfter(cutoff)) {
            allPosts.add(status);
        } else {
            reachedCutoff = true;
            break;
        }
    }
}
```

**Conclusão:** A lógica de "Bucket Fetch" por janela de tempo **já está implementada**!

### 4. Schema do Recipe

**Arquivo:** `mastodon/src/main/java/org/joinmastodon/android/model/FeedRecipe.java`

**Linha 201:** Campo `percentileThreshold` é `Integer` (pode ser null)

**Linha 61:** Campo `fetchHoursBack` é `int` (padrão 0)

**Conclusão:** O schema já suporta ambos os parâmetros necessários!

## 📊 Avaliação de Impacto

### Severidade: **MÉDIA**

**Razão:**
- A funcionalidade proposta é uma **extensão lógica** do sistema existente
- A infraestrutura principal (Extended Mode, Two-Pass) já está implementada
- A mudança é **localizada** em um único método (`applyHeatFilterForModifier`)
- Não quebra compatibilidade (percentis 50/75/90 continuam funcionando)

### Escopo: **LOCALIZADO**

**Arquivos Afetados:**
1. `KitchenRanker.java` - Modificar lógica do HeatFilter
2. `FeedChefBuilderFragment.java` - Permitir valor 0 no slider (se necessário)
3. Documentação - Atualizar descrição do comportamento

**Áreas Não Afetadas:**
- ✅ FeedEngineImpl (já suporta Extended Mode)
- ✅ PantryFetcher (já suporta time-based pagination)
- ✅ FeedChefTimelineFragment (já usa Two-Pass quando `fetchHoursBack > 0`)
- ✅ Schema do Recipe (já suporta ambos parâmetros)

### Riscos Identificados

1. **Risco Baixo:** Comportamento inesperado se `percentileThreshold = 0` for passado acidentalmente
   - **Mitigação:** Adicionar verificação explícita no início do método

2. **Risco Baixo:** Confusão do usuário sobre quando usar `percentileThreshold = 0` vs `fetchHoursBack = 0`
   - **Mitigação:** Documentar claramente que:
     - `percentileThreshold = 0`: Desabilita filtro (mantém tudo, apenas ordena)
     - `fetchHoursBack = 8`: Busca posts de 8 horas atrás
     - Ambos juntos = "Feed Reordenado" (tudo de 8h, ordenado por score)

3. **Risco Médio:** Performance ao processar 400-800 posts de uma vez
   - **Mitigação:** Já existe (Two-Pass loading mostra resultados imediatos)

## ✅ Recomendação: **IMPLEMENTAR**

### Justificativa

1. **Alinhamento com Filosofia:** A proposta alinha perfeitamente com a filosofia "Feed Chef" (maître d' organizando, não gatekeeper cortando)

2. **Infraestrutura Pronta:** 90% da funcionalidade já existe:
   - ✅ Extended Mode (Two-Pass)
   - ✅ Time-based pagination
   - ✅ Bucket Fetch
   - ❌ Apenas falta: Tratar `percentileThreshold = 0` como "off"

3. **Simplicidade:** A mudança é **mínima** e **segura**:
   - Adicionar verificação no início de `applyHeatFilterForModifier()`
   - Se `percentileThreshold <= 0`, retornar sem filtrar
   - Log informativo para debug

4. **Flexibilidade:** Dá ao usuário controle total:
   - `percentileThreshold = 50/75/90`: Feed Curado (corta ruído)
   - `percentileThreshold = 0`: Feed Reordenado (mantém tudo, ordena)

5. **Transparência:** "0 = Off" é uma convenção universal e intuitiva

## 🔧 Solução Proposta

### Mudança 1: Modificar `applyHeatFilterForModifier()`

**Arquivo:** `KitchenRanker.java`  
**Método:** `applyHeatFilterForModifier()` (linha 293)

**Mudança:**
```java
private void applyHeatFilterForModifier(List<StatusWithScore> scored, FeedRecipe.KitchenConfig.Modifier mod,
                                       FeedDecisionLogger logger) {
    int originalPercentile = mod.percentileThreshold;
    
    // NOVA VERIFICAÇÃO: Se percentileThreshold é 0 ou negativo, desabilita o filtro
    if (originalPercentile == null || originalPercentile <= 0) {
        // USER EMPOWERMENT: "0" significa "Não cortar nada"
        // Mantemos a lista completa, apenas ordenada pelo score calculado acima
        if (BuildConfig.DEBUG) {
            Log.d(TAG, String.format(
                "KITCHEN heat: Heat Filter is set to %d (OFF). Keeping all %d posts, just sorted by score.",
                originalPercentile != null ? originalPercentile : 0, scored.size()));
        }
        if (logger != null) {
            logger.logHeatFilter(0, 0.0, scored.size(), scored.size());
        }
        return; // Pula toda a lógica de filtragem
    }
    
    // Resto do código permanece igual (validação, normalização, filtragem)
    // ...
}
```

### Mudança 2: Atualizar `applyHeatFilter()` (Opcional)

**Arquivo:** `KitchenRanker.java`  
**Método:** `applyHeatFilter()` (linha 277)

**Mudança:** Nenhuma necessária, mas pode adicionar log informativo:
```java
private void applyHeatFilter(List<StatusWithScore> scored, FeedRecipe.KitchenConfig config,
                             FeedDecisionLogger logger) {
    if (config.modifiers == null) {
        return;
    }

    for (FeedRecipe.KitchenConfig.Modifier mod : config.modifiers) {
        if ("heat".equals(mod.type) && mod.percentileThreshold != null) {
            // Verificação adicional: se for 0, já sabemos que será desabilitado
            if (mod.percentileThreshold <= 0) {
                if (BuildConfig.DEBUG) {
                    Log.d(TAG, "KITCHEN heat: Heat Filter disabled (percentileThreshold <= 0)");
                }
            }
            applyHeatFilterForModifier(scored, mod, logger);
        }
    }
}
```

### Mudança 3: Atualizar UI (Opcional)

**Arquivo:** `FeedChefBuilderFragment.java`

**Verificar:** Se o slider permite valor 0
- Se não permitir, adicionar opção "Off" ou permitir 0
- Atualizar label quando valor = 0: "Heat Filter: Off (Show All)"

## 🧪 Testes Necessários

1. **Teste Unitário:** `percentileThreshold = 0` não filtra posts
2. **Teste Unitário:** `percentileThreshold = null` não filtra posts
3. **Teste Integração:** `percentileThreshold = 0` + `fetchHoursBack = 8` = Feed Reordenado
4. **Teste Regressão:** Percentis 50/75/90 continuam funcionando
5. **Teste UX:** Two-Pass loading funciona corretamente (Pass 1 rápido, Pass 2 background)

## 📝 Observações Finais

### O Que Já Funciona

1. ✅ **Extended Mode (Two-Pass):** Já implementado e funcional
2. ✅ **Time-Based Pagination:** Já busca posts até cutoff de tempo
3. ✅ **Bucket Fetch:** Já coleta todos os posts antes de ordenar
4. ✅ **Schema:** Já suporta ambos parâmetros

### O Que Precisa Ser Feito

1. ❌ **Tratar `percentileThreshold = 0` como "off"** (mudança mínima)
2. ⚠️ **Documentar comportamento** (quando usar 0 vs 50/75/90)
3. ⚠️ **Atualizar UI** (se necessário, permitir valor 0 no slider)

### Conclusão

A proposta é **bem fundamentada** e **tecnicamente viável**. A infraestrutura principal já existe, restando apenas uma mudança pequena e segura no `KitchenRanker` para tratar `percentileThreshold = 0` como "desabilitado".

A implementação é **baixo risco** e **alto valor**, pois:
- Dá controle total ao usuário
- Alinha com a filosofia "Feed Chef"
- Usa infraestrutura existente
- Mudança mínima e localizada

---

**Data da Análise:** 2024-12-19  
**Analista:** AI Code Reviewer  
**Status:** ✅ **APROVADO PARA IMPLEMENTAÇÃO**
