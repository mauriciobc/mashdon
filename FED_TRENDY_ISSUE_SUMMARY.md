# Resumo: Problema no Recipe "Fed Trendy"

## Problema

O recipe "Fed Trendy" está mostrando **94% de posts muito recentes (< 1 hora)**, quando deveria mostrar uma distribuição mais balanceada.

## Root Cause Identificado

### Problema Principal: Limitação de Count no Pass 2

**Localização:** `FeedEngineImpl.java:774-776`

```java
// Limit results
if (count > 0 && kitchen.size() > count) {
    kitchen = kitchen.subList(0, count);
}
```

**O que acontece:**
1. ✅ Pass 2 busca **117 posts** de 12 horas (Extended fetch)
2. ✅ Processa todos os 117 posts (calcula scores, ordena)
3. ❌ **Mas limita a apenas os top 40** (mesmo `count` do Pass 1)
4. ❌ Posts recentes têm `timeBonus` alto (~18.18), dominando o top 40
5. ❌ Posts antigos com engajamento ficam fora do top 40

### Problema Secundário: Falta de Freshness Modifier

**Status:** ❌ Freshness modifier **NÃO está ativo**

**Impacto:** Posts muito recentes não são penalizados, mantendo scores artificiais altos mesmo sem engajamento.

## Evidências dos Logs

### Extended Mode Funciona
```
Extended fetch (API) completed: 117 posts in 3 pages, scope=federated, hours=12
```

### Mas Apenas 40 Items São Retornados
```
handleRefreshResult: items size=40
```

### Distribuição de Idade
```
Posts < 1 hora:  377 de 400 (94.25%)
Posts 1-6 horas: 15 posts (3.75%)
Posts 6+ horas:  8 posts (2.0%)
```

## Solução Recomendada

### Opção 1: Aumentar Count do Pass 2 (Mais Simples)

Modificar `processExtendedMode` para usar count maior no Pass 2:

```java
// Pass 2: Use larger count to allow older posts with engagement
int pass2Count = count > 0 ? Math.max(count * 2, 100) : 0;
runPipelineAndEmit(extendedPantry, recipe, pass2Count, logger, callback, taskCancelled, null);
```

### Opção 2: Adicionar Freshness Modifier ao Recipe

Configurar o recipe "Fed Trendy" com freshness modifier:

```json
{
  "kitchen": {
    "modifiers": [
      { "type": "freshness", "decay_minutes": 360 }
    ]
  }
}
```

### Opção 3: Combinar Ambas (Recomendado)

1. Aumentar count do Pass 2
2. Adicionar freshness modifier ao recipe

## Comparação com AlgorithmicTimelineFragment

O `AlgorithmicTimelineFragment` funciona melhor porque:
- Usa `calculateVelocityScores` que pode ter lógica diferente de time bonus
- Não limita por count da mesma forma
- Pode ter freshness implícito ou diferente

## Próximos Passos

1. **Confirmar configuração do recipe:** Verificar se freshness modifier está configurado
2. **Implementar correção:** Ajustar `processExtendedMode` para usar count maior no Pass 2
3. **Validar:** Testar e verificar distribuição de idade após correção
