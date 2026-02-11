# Correção: Double Decay Penalizando Posts Antigos

## Problema Identificado

O scoring estava quebrado porque **dois decaimentos estavam sendo aplicados simultaneamente**, penalizando posts antigos duas vezes e fazendo com que apenas posts recentes aparecessem no feed.

### Causa Raiz

**Dois Decaimentos Aplicados:**

1. **Decay de 12h hardcoded** (linha 563):
   ```java
   double decayFactor = Math.pow(0.5, ageHours / 12.0);
   double score = rawScore * decayFactor;
   ```

2. **Freshness Modifier** (linha 588-589):
   ```java
   double factor = Math.max(0.0, Math.min(1.0, 1.0 - ((double) ageMinutes / mod.decayMinutes)));
   score *= factor; // Aplica DEPOIS do decayFactor
   ```

**Resultado:**
- Posts antigos eram penalizados **DUAS VEZES**
- Score final = `rawScore * decayFactor * freshnessFactor`
- Posts de 6h tinham penalização total de ~53% (29% + 33%)
- Posts de 10h tinham penalização total de ~78% (45% + 33%)

**Exemplo de Cálculo (Post de 6h):**
```
rawScore = 10.0 (interaction) + 0.71 (timeBonus) = 10.71

Decay 12h hardcoded:
decayFactor = 0.5^(6/12) = 0.5^0.5 = 0.707
score após decay = 10.71 * 0.707 = 7.57

Freshness modifier (18h):
factor = 1.0 - (360/1080) = 0.667
score final = 7.57 * 0.667 = 5.05

Penalização total: (10.71 - 5.05) / 10.71 = 53%
```

## Correção Aplicada

### Solução: Pular Decay Hardcoded Quando Freshness Modifier Está Ativo

**Arquivo:** `KitchenRanker.java` (linha ~555)

**Antes:**
```java
double decayFactor = Math.pow(0.5, ageHours / 12.0);
double score = rawScore * decayFactor;

// ... depois aplica freshness modifier
score *= factor; // Double penalty!
```

**Depois:**
```java
// Verificar se freshness modifier está ativo
boolean hasFreshnessModifier = false;
if (config.modifiers != null) {
    for (FeedRecipe.KitchenConfig.Modifier mod : config.modifiers) {
        if ("freshness".equals(mod.type) && mod.decayMinutes != null && mod.decayMinutes > 0) {
            hasFreshnessModifier = true;
            break;
        }
    }
}

// Aplicar decay hardcoded APENAS se freshness modifier NÃO estiver ativo
double score;
if (hasFreshnessModifier) {
    // No hardcoded decay - freshness modifier will handle it
    score = rawScore;
} else {
    // Apply 12-Hour Half-Life Decay
    double decayFactor = Math.pow(0.5, ageHours / 12.0);
    score = rawScore * decayFactor;
}

// ... depois aplica freshness modifier (se ativo)
if (hasFreshnessModifier) {
    score *= factor; // Apenas freshness, sem double penalty
}
```

## Impacto da Correção

### Antes da Correção (Double Decay)

**Post de 6h:**
- rawScore: 10.71
- decayFactor (12h): 0.707 → score = 7.57
- freshnessFactor (18h): 0.667 → score final = 5.05
- **Penalização: 53%**

**Post de 10h:**
- rawScore: 20.45
- decayFactor (12h): 0.435 → score = 8.90
- freshnessFactor (18h): 0.444 → score final = 3.95
- **Penalização: 81%**

### Depois da Correção (Single Decay)

**Post de 6h:**
- rawScore: 10.71
- decayFactor: 1.0 (skipped) → score = 10.71
- freshnessFactor (18h): 0.667 → score final = 7.14
- **Penalização: 33%** (apenas freshness)

**Post de 10h:**
- rawScore: 20.45
- decayFactor: 1.0 (skipped) → score = 20.45
- freshnessFactor (18h): 0.444 → score final = 9.08
- **Penalização: 56%** (apenas freshness)

**Melhoria:**
- Post de 6h: Score aumentou de 5.05 para 7.14 (+41%)
- Post de 10h: Score aumentou de 3.95 para 9.08 (+130%)

## Comportamento Após Correção

### Com Freshness Modifier Ativo

1. ✅ Decay hardcoded de 12h é **pulado**
2. ✅ Apenas freshness modifier aplica decaimento
3. ✅ Posts antigos têm scores mais competitivos
4. ✅ Janela temporal deve aumentar significativamente

### Sem Freshness Modifier

1. ✅ Decay hardcoded de 12h é aplicado (comportamento original)
2. ✅ Backward compatibility mantida
3. ✅ Recipes sem freshness modifier não são afetados

## Logs Esperados

**Com Freshness Modifier:**
```
KITCHEN: Skipping hardcoded decay (freshness modifier active), rawScore=10.71
KITCHEN freshness: id=... age=360 min, decay=1080 min, factor=0.67
KITCHEN base_score: ... decayFactor=1.000 baseScore=7.14
```

**Sem Freshness Modifier:**
```
KITCHEN: Applied hardcoded decay (no freshness modifier), decayFactor=0.707
KITCHEN base_score: ... decayFactor=0.707 baseScore=7.57
```

## Validação

### Testes Necessários

1. **Com Freshness Modifier:**
   - Verificar logs: "Skipping hardcoded decay"
   - Verificar: Janela temporal aumentou
   - Verificar: Posts antigos aparecem

2. **Sem Freshness Modifier:**
   - Verificar logs: "Applied hardcoded decay"
   - Verificar: Comportamento original mantido

### Métricas de Sucesso

- ✅ Posts antigos têm scores mais altos
- ✅ Janela temporal aumenta para 8-12h
- ✅ Posts de 6-12h aparecem no feed
- ✅ Backward compatibility mantida

## Arquivos Modificados

1. `mastodon/src/main/java/org/joinmastodon/android/algorithm/KitchenRanker.java`
   - Linha ~555: Adicionada verificação de freshness modifier
   - Linha ~573: Decay hardcoded só aplicado se freshness não estiver ativo
   - Linha ~592: Log atualizado para refletir novo comportamento

## Conclusão

A correção remove a penalização dupla, permitindo que posts antigos com engajamento apareçam no feed. O decay hardcoded de 12h agora é aplicado apenas quando o freshness modifier não está ativo, mantendo backward compatibility.
