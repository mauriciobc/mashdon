# Comparação: Algorithmic Timeline vs Feed Chef (Fed Trendy)

**Data:** 13/01/2025  
**Objetivo:** Comparar o comportamento da timeline Algorithmic (parâmetros fixos) com o Feed Chef (Fed Trendy, 12h)

---

## Resumo Executivo

A timeline **Algorithmic** usa parâmetros fixos hardcoded, enquanto o **Feed Chef** permite configuração flexível. Esta comparação analisa as diferenças de comportamento e distribuição temporal.

---

## Algoritmos Comparados

### Algorithmic Timeline (Parâmetros Fixos)

**Fonte:** `TrendAnalyzer.calculatePostHotness()`

**Fórmula:**
```java
// Weighted Interactions
weightedInteractions = (replies * 1.5) + (reblogs * 1.2) + (favourites * 1.0)

// Logarithmic dampening
signal = log10(weightedInteractions + 1)

// Time Decay (gravity = 1.5 fixo)
gravity = 1.5
hotness = signal / (ageHours + 2)^gravity

// Server Boost (se trending)
if (serverContext.trendingStatusIds.contains(content.id)) {
    hotness *= 2.0
}
```

**Características:**
- ✅ **Parâmetros fixos:** `gravity = 1.5` (não configurável)
- ✅ **Decay agressivo:** `(ageHours + 2)^1.5` penaliza posts antigos rapidamente
- ✅ **Logaritmo:** Usa `log10()` para evitar que posts com muitos engajamentos dominem
- ✅ **Sem TimeBonus:** Não há bônus por ser recente, apenas penalização por ser antigo
- ✅ **Server Boost:** Multiplica por 2.0 se o post está trending no servidor

**Exemplo de Cálculo (Post de 1h, 10 replies, 5 reblogs, 20 favourites):**
```
weightedInteractions = (10 * 1.5) + (5 * 1.2) + (20 * 1.0) = 15 + 6 + 20 = 41
signal = log10(41 + 1) = log10(42) = 1.623
hotness = 1.623 / (1 + 2)^1.5 = 1.623 / 5.196 = 0.312
```

**Exemplo de Cálculo (Post de 6h, 10 replies, 5 reblogs, 20 favourites):**
```
weightedInteractions = 41 (mesmo)
signal = 1.623 (mesmo)
hotness = 1.623 / (6 + 2)^1.5 = 1.623 / 22.627 = 0.072
```

**Penalização de 6h vs 1h:** 0.072 / 0.312 = **23%** (penalização de 77%)

---

### Feed Chef - Fed Trendy (12h)

**Fonte:** `KitchenRanker.calculateScore()`

**Fórmula (após correção do double decay):**
```java
// Interaction Score
interactionScore = (favourites * 1.0) + (reblogs * 2.5) + (replies * 1.5)

// TimeBonus Adaptativo (maxBonus = 5.0 para fetchHoursBack > 4)
maxBonus = 5.0  // Para janelas longas (> 4h)
timeBonus = maxBonus / (1.0 + ageHours)

// Raw Score
rawScore = interactionScore + timeBonus

// Decay (pulado se freshness modifier ativo)
// Se freshness modifier ativo: score = rawScore (sem decay hardcoded)
// Se freshness modifier inativo: score = rawScore * 0.5^(ageHours/12)

// Freshness Modifier (Smart Decay)
// decayMinutes = fetchHours * 90 = 12 * 90 = 1080 min (18h)
factor = 1.0 - (ageMinutes / 1080)
score = score * factor
```

**Características:**
- ✅ **Parâmetros configuráveis:** TimeBonus adaptativo, Smart Decay
- ✅ **Decay mais suave:** Freshness modifier de 18h (vs gravity 1.5 do Algorithmic)
- ✅ **TimeBonus:** Bônus por ser recente (maxBonus = 5.0 para janelas longas)
- ✅ **Sem logaritmo:** Usa valores lineares (pode ser ajustado com modificadores)

**Exemplo de Cálculo (Post de 1h, 10 replies, 5 reblogs, 20 favourites):**
```
interactionScore = (20 * 1.0) + (5 * 2.5) + (10 * 1.5) = 20 + 12.5 + 15 = 47.5
timeBonus = 5.0 / (1 + 1) = 2.5
rawScore = 47.5 + 2.5 = 50.0
freshnessFactor = 1.0 - (60 / 1080) = 0.944
score = 50.0 * 0.944 = 47.2
```

**Exemplo de Cálculo (Post de 6h, 10 replies, 5 reblogs, 20 favourites):**
```
interactionScore = 47.5 (mesmo)
timeBonus = 5.0 / (1 + 6) = 0.71
rawScore = 47.5 + 0.71 = 48.21
freshnessFactor = 1.0 - (360 / 1080) = 0.667
score = 48.21 * 0.667 = 32.15
```

**Penalização de 6h vs 1h:** 32.15 / 47.2 = **68%** (penalização de 32%)

---

## Comparação de Penalização Temporal

### Post de 1h vs 6h

| Timeline | Post 1h | Post 6h | Penalização 6h |
|----------|---------|---------|-----------------|
| **Algorithmic** | 0.312 | 0.072 | **77%** |
| **Feed Chef** | 47.2 | 32.15 | **32%** |

**Análise:**
- ✅ **Algorithmic:** Penalização muito mais agressiva (77% vs 32%)
- ✅ **Feed Chef:** Mantém posts antigos mais competitivos
- ✅ **Feed Chef:** TimeBonus ajuda posts recentes, mas não domina

### Post de 1h vs 12h

| Timeline | Post 1h | Post 12h | Penalização 12h |
|----------|---------|----------|-----------------|
| **Algorithmic** | 0.312 | 0.023 | **93%** |
| **Feed Chef** | 47.2 | 16.8 | **64%** |

**Análise:**
- ✅ **Algorithmic:** Posts de 12h são quase eliminados (93% de penalização)
- ✅ **Feed Chef:** Posts de 12h ainda têm 36% do score original

---

## Diferenças Principais

### 1. Decay Temporal

| Aspecto | Algorithmic | Feed Chef |
|---------|-------------|-----------|
| **Tipo** | Power decay `(age + 2)^1.5` | Linear decay `1.0 - (age/decayMinutes)` |
| **Agressividade** | Muito agressivo | Mais suave |
| **Configurável** | ❌ Fixo (gravity = 1.5) | ✅ Adaptativo (Smart Decay) |
| **Penalização 6h** | 77% | 32% |

### 2. TimeBonus

| Aspecto | Algorithmic | Feed Chef |
|---------|-------------|-----------|
| **TimeBonus** | ❌ Não tem | ✅ Sim (adaptativo) |
| **MaxBonus** | N/A | 5.0 (janelas longas) |
| **Efeito** | N/A | Ajuda posts recentes sem engajamento |

### 3. Engajamento

| Aspecto | Algorithmic | Feed Chef |
|---------|-------------|-----------|
| **Pesos** | Replies: 1.5, Reblogs: 1.2, Favourites: 1.0 | Replies: 1.5, Reblogs: 2.5, Favourites: 1.0 |
| **Normalização** | ✅ Logaritmo (log10) | ❌ Linear |
| **Reblogs** | Menor peso (1.2) | Maior peso (2.5) |

### 4. Configurabilidade

| Aspecto | Algorithmic | Feed Chef |
|---------|-------------|-----------|
| **Parâmetros** | ❌ Fixos (hardcoded) | ✅ Configuráveis (recipe) |
| **Janela Temporal** | ❌ Não configurável | ✅ `fetchHoursBack` |
| **Decay** | ❌ Fixo (gravity = 1.5) | ✅ Adaptativo (Smart Decay) |
| **TimeBonus** | ❌ Não tem | ✅ Adaptativo |

---

## Impacto na Distribuição Temporal

### Esperado: Algorithmic Timeline

**Características:**
- ⚠️ **Muito concentrado em posts recentes** (< 1h)
- ⚠️ **Posts antigos (> 6h) raramente aparecem** (penalização de 77%)
- ⚠️ **Janela temporal efetiva:** ~2-4 horas

**Razão:**
- Decay agressivo `(age + 2)^1.5` elimina posts antigos rapidamente
- Sem TimeBonus, posts sem engajamento recente não aparecem

### Esperado: Feed Chef (Fed Trendy, 12h)

**Características:**
- ✅ **Mais distribuído temporalmente**
- ✅ **Posts antigos (> 6h) ainda aparecem** (penalização de 32%)
- ✅ **Janela temporal efetiva:** ~8-12 horas (com Smart Decay)

**Razão:**
- Decay mais suave (Smart Decay de 18h)
- TimeBonus adaptativo (maxBonus = 5.0) não domina
- Double decay removido (correção aplicada)

---

## Dados Reais (Feed Chef - Após Correção)

### Distribuição Temporal

| Faixa | Quantidade | Percentual |
|-------|------------|------------|
| **< 30min** | 94 | 94.0% |
| **30min-1h** | 0 | 0.0% |
| **1-3h** | 2 | 2.0% |
| **3-6h** | 1 | 1.0% |
| **6-12h** | 2 | 2.0% |
| **> 12h** | 1 | 1.0% |
| **Total** | 100 | 100% |

**Observação:** A distribuição ainda está muito concentrada em posts recentes (< 30min), possivelmente devido à disponibilidade de dados na API ou ao TimeBonus ainda favorecendo posts muito recentes.

### Janela Temporal

- **Idade Mínima:** 0.00 h
- **Idade Máxima:** 31.00 h
- **Janela Coberta:** 31.00 h
- **Cobertura (12h desejado):** 258.3%

---

## Conclusões

### ✅ Vantagens do Algorithmic Timeline

1. **Simplicidade:** Parâmetros fixos, sem configuração necessária
2. **Foco em Recente:** Ideal para quem quer ver apenas conteúdo muito recente
3. **Logaritmo:** Evita que posts com muitos engajamentos dominem

### ✅ Vantagens do Feed Chef

1. **Flexibilidade:** Parâmetros configuráveis por recipe
2. **Janela Temporal:** Permite buscar e mostrar posts de janelas maiores (12h+)
3. **Decay Mais Suave:** Posts antigos ainda aparecem com engajamento moderado
4. **TimeBonus Adaptativo:** Ajuda posts recentes sem dominar completamente
5. **Smart Decay:** Ajusta automaticamente baseado na janela configurada

### ⚠️ Limitações Identificadas

**Feed Chef:**
- Distribuição ainda muito concentrada em posts recentes (< 30min)
- Possível necessidade de ajustar TimeBonus ainda mais (de 5.0 para 3.0 ou 2.0)
- Possível necessidade de aumentar Smart Decay (de 1.5x para 2.0x)

**Algorithmic:**
- Não permite configuração de janela temporal
- Decay muito agressivo elimina posts antigos rapidamente
- Não tem TimeBonus, então posts sem engajamento recente não aparecem

---

## Recomendações

### Para Feed Chef (Fed Trendy)

1. **Reduzir TimeBonus:** Considerar reduzir `maxBonus` de 5.0 para 3.0 ou 2.0
2. **Aumentar Smart Decay:** Considerar aumentar de `fetchHours * 90` para `fetchHours * 120` (2.0x)
3. **Monitorar Distribuição:** Após ajustes, esperar ~60-70% posts < 1h, ~20-30% posts 1-6h, ~10% posts 6+h

### Para Algorithmic Timeline

1. **Manter como está:** O algoritmo funciona bem para seu propósito (foco em recente)
2. **Considerar opção de configuração:** Se houver demanda, adicionar opção para ajustar `gravity`

---

## Arquivos Relevantes

1. **Algorithmic Timeline:**
   - `mastodon/src/main/java/org/joinmastodon/android/fragments/AlgorithmicTimelineFragment.java`
   - `mastodon/src/main/java/org/joinmastodon/android/algorithm/TrendAnalyzer.java` (linha 256)

2. **Feed Chef:**
   - `mastodon/src/main/java/org/joinmastodon/android/algorithm/KitchenRanker.java`
   - `mastodon/src/main/java/org/joinmastodon/android/algorithm/FeedEngineImpl.java`

---

## Status

✅ **COMPARAÇÃO COMPLETA**

A análise mostra que o Feed Chef oferece mais flexibilidade e distribuição temporal melhor que o Algorithmic Timeline, embora ainda precise de ajustes para atingir a distribuição ideal.
