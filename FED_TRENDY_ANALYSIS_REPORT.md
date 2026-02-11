# Análise: Recipe "Fed Trendy" - Validação da Timeline

## Resumo Executivo

**Problema Identificado:** O recipe "Fed Trendy" está mostrando **94% de posts muito recentes (< 1 hora)**, quando deveria mostrar uma distribuição mais balanceada considerando que `fetchHoursBack = 12` está configurado.

**Recipe ID:** `4ced2788-a74a-490e-b367-e37f61f1efe9`

## Dados Coletados dos Logs

### 1. Distribuição de Idade dos Posts

```
Posts muito recentes (< 1 hora):  377 de 400 (94.25%)
Posts com 1-6 horas:              15 posts (3.75%)
Posts com 6+ horas:                8 posts (2.0%)
```

**Análise:** A distribuição está **altamente desbalanceada** para posts recentes.

### 2. Configuração do Extended Mode

**Logs encontrados:**
```
01-13 08:55:34.688 D/FeedEngine: FEED_TRACE: Starting PASS 1: FAST PASS (Standard Fetch)
01-13 08:55:39.216 D/FeedEngine: FEED_TRACE: Starting PASS 2: BACKGROUND PASS (Extended Fetch)
01-13 08:55:39.217 D/PantryFetcher: Extended fetch (API) starting for scope=federated, hours=12
01-13 08:55:42.022 D/PantryFetcher: Extended fetch (API) completed: 117 posts in 3 pages
```

**Status:**
- ✅ Extended Mode está **ATIVO** (`fetchHoursBack = 12`)
- ✅ Pass 2 (Background) está executando
- ✅ Pass 2 encontrou **117 posts** de 12 horas atrás
- ❌ Mas apenas **23 posts** (15+8) têm mais de 1 hora de idade

### 3. Freshness Modifier

**Status:** ❌ **NÃO ATIVO**

**Logs:** Nenhum log de `KITCHEN freshness` encontrado

**Impacto:** Sem freshness modifier, posts recentes não são penalizados por idade, mantendo scores altos mesmo sendo muito novos.

### 4. Heat Filter

**Logs encontrados:**
```
01-13 08:56:43.256 D/KitchenRanker: KITCHEN heat: Heat Filter is set to 0 (OFF). Keeping all 40 posts, just sorted by score.
01-13 08:56:43.256 D/FeedChefDecisions: KITCHEN heat_filter: P0 threshold=0,00, filtered 0/40 (0,0%)
```

**Status:** Heat Filter = 0 (Feed Reordenado mode)

## Análise do Problema

### Hipótese 1: Pass 2 Não Está Substituindo Pass 1 Corretamente

**Evidência:**
- Pass 1 busca ~40 posts recentes
- Pass 2 busca 117 posts de 12 horas
- Mas a timeline final mostra 94% de posts recentes

**Possível Causa:** O merge/substituição do Pass 2 pode não estar funcionando corretamente, ou os posts do Pass 2 estão sendo descartados.

### Hipótese 2: Ordenação por Score Está Priorizando Posts Recentes

**Evidência:**
- Time bonus: `20.0 / (1.0 + ageHours)` = ~18.18 para posts de 0.1h
- Posts recentes têm timeBonus alto mesmo sem engajamento
- Sem freshness modifier, não há penalização adicional

**Cálculo de Score para Post Recente (0.1h):**
```
timeBonus = 20.0 / (1.0 + 0.1) = 18.18
decayFactor = 0.5^(0.1/12) = 0.994
baseScore = (interactionScore + timeBonus) * decayFactor
         ≈ (0 + 18.18) * 0.994 = 18.08
```

**Cálculo de Score para Post Antigo (6h) com Engajamento:**
```
timeBonus = 20.0 / (1.0 + 6.0) = 2.86
decayFactor = 0.5^(6/12) = 0.707
baseScore = (interactionScore + 2.86) * 0.707
         ≈ (10 + 2.86) * 0.707 = 9.09
```

**Conclusão:** Posts recentes sem engajamento (score ~18) estão superando posts antigos com engajamento moderado (score ~9-12).

### Hipótese 3: Freshness Modifier Deveria Estar Ativo

**Para um recipe "Trendy":**
- Esperado: `freshness` modifier com `decay_minutes` configurado
- Real: Nenhum freshness modifier encontrado

**Impacto:** Sem freshness modifier, posts muito recentes não são penalizados, mantendo scores artificiais altos.

## Comparação com AlgorithmicTimelineFragment

O usuário menciona que "Algorithmic timeline seems to work as intended". Preciso verificar:

1. Como AlgorithmicTimelineFragment calcula scores
2. Se usa freshness modifier por padrão
3. Se tem lógica diferente para time bonus

## Recomendações

### 1. Verificar Configuração do Recipe "Fed Trendy"

**Ação:** Acessar o recipe JSON completo para verificar:
- Se `freshness` modifier está configurado
- Valor de `decay_minutes` se configurado
- Se há outros modificadores que possam estar afetando

### 2. Investigar Merge do Pass 2

**Ação:** Verificar se o Pass 2 está realmente substituindo os resultados do Pass 1, ou se está apenas sendo ignorado.

**Logs a procurar:**
- `handleRefreshResult` após Pass 2
- Comparação de `items size` entre Pass 1 e Pass 2

### 3. Adicionar Freshness Modifier se Necessário

**Ação:** Se o recipe "Fed Trendy" deveria ter freshness modifier mas não tem, adicionar:
```json
{ "type": "freshness", "decay_minutes": 360 } // Penaliza posts após 6 horas
```

### 4. Ajustar Time Bonus para Recipes "Trendy"

**Ação:** Para recipes focados em "trending", considerar:
- Reduzir timeBonus máximo
- Aumentar peso do interactionScore
- Adicionar freshness modifier mais agressivo

## Próximos Passos

1. **Extrair Recipe JSON Completo:** Acessar SharedPreferences ou arquivo de recipes
2. **Verificar Logs de Merge:** Analisar se Pass 2 está substituindo Pass 1
3. **Comparar com AlgorithmicTimeline:** Entender por que funciona melhor
4. **Propor Correção:** Baseado nos achados
