# Code Review: Miopia Temporal - TimeBonus Dominante

## Resumo do Problema

**Severidade:** 🔴 **CRÍTICA**

**Tipo:** Bug de Lógica / Design Flaw

**Impacto:** Apenas 16.7% da janela temporal configurada está sendo coberta pelos posts retornados, tornando ineficaz o uso de janelas longas (ex: 12 horas).

---

## 1. Entendimento do Problema

### 1.1 Diagnóstico Matemático Confirmado

**Evidência dos Logs:**
- Janela configurada: 12 horas (`fetchHoursBack = 12`)
- Janela coberta: 2.00 horas
- Cobertura: **16.7%** (83.3% da janela não utilizada)

**Distribuição dos Posts Retornados (160 posts):**
- < 30 minutos: 147 posts (91.9%)
- 1h - 2h: 10 posts (6.2%)
- 2h - 6h: 3 posts (1.9%)
- 6h - 12h: 0 posts (0.0%)

### 1.2 Causa Raiz Identificada

**Código Atual (KitchenRanker.java:541):**
```java
double timeBonus = 20.0 / (1.0 + ageHours);
```

**Análise Matemática:**
- Post recente (0.1h): timeBonus = 18.18 pontos
- Post antigo (6h): timeBonus = 2.86 pontos
- Post antigo (10h): timeBonus = 1.82 pontos

**Problema:**
Para um post de 10 horas competir com um post recém-publicado:
- Diferença de timeBonus: 18.18 - 1.82 = **16.36 pontos**
- Equivale a: **~6.5 boosts** ou **~16 favoritos**
- No Fediverso, ter 6+ boosts é desempenho acima da média
- **Conclusão:** Posts "bons" (3-5 boosts) de 10h atrás perdem para posts "vazios" de 1 minuto atrás

---

## 2. Evidências Encontradas

### 2.1 Código Afetado

**Arquivo:** `mastodon/src/main/java/org/joinmastodon/android/algorithm/KitchenRanker.java`

**Linha 541:**
```java
double timeBonus = 20.0 / (1.0 + ageHours);
```

**Contexto:**
- Método: `calculateScore()` (linha 519)
- Parâmetros: Recebe apenas `FeedRecipe.KitchenConfig config`
- **Limitação:** Não tem acesso a `recipe.pantry.fetchHoursBack`

### 2.2 Fluxo de Chamadas

```
FeedEngineImpl.runPipelineAndEmit()
  └─> FeedEngineImpl.processKitchen()
      └─> KitchenRanker.rank(diet, recipe.kitchen, logger, trendContext)
          └─> KitchenRanker.calculateAllScores()
              └─> KitchenRanker.calculateScore(status, config, ...)
                  └─> timeBonus = 20.0 / (1.0 + ageHours)  // ❌ HARDCODED
```

**Observação:** O `recipe` completo está disponível em `FeedEngineImpl`, mas apenas `recipe.kitchen` é passado para `rank()`.

### 2.3 Comentários no Código

**Linhas 537-540:**
```java
// Time bonus with CAP (Small Numbers Calibration)
// Max bonus is 20.0 (equivalent to ~8 boosts) to respect Mastodon's lower interaction scale
// Decays gently: ~19pts (0h) -> 10pts (1h) -> 4pts (4h)
// This prevents empty new posts from dominating posts with moderate engagement
```

**Análise:** O comentário indica intenção de "prevenir posts vazios de dominar", mas o valor de 20.0 é muito alto para janelas longas (12h), criando o efeito oposto.

---

## 3. Avaliação de Impacto

### 3.1 Severidade: **CRÍTICA**

**Razões:**
1. **Funcionalidade Quebrada:** Janelas longas (8h+) não funcionam como esperado
2. **Experiência do Usuário:** Usuários configuram 12h mas veem apenas 2h de conteúdo
3. **Recursos Desperdiçados:** Extended fetch busca 600 posts, mas apenas ~160 aparecem, e destes, 91.9% têm < 30min

### 3.2 Escopo do Impacto

**Afetado:**
- ✅ Recipes com `fetchHoursBack > 4` (janelas longas)
- ✅ Recipes que dependem de posts antigos com engajamento alto
- ✅ "Fed Trendy" recipe (12h) - caso específico testado

**Não Afetado:**
- ✅ Recipes com `fetchHoursBack <= 4` (janelas curtas)
- ✅ Recipes com `baseSort = "chronological"` (não usa score)
- ✅ Recipes com `percentileThreshold > 0` (filtra por engajamento, não tempo)

### 3.3 Riscos de Não Corrigir

1. **Frustração do Usuário:** Configuração de 12h não funciona
2. **Perda de Conteúdo Valioso:** Posts virais antigos nunca aparecem
3. **Ineficiência:** Busca dados que não são utilizados

---

## 4. Avaliação da Solução Proposta

### 4.1 Solução: TimeBonus Adaptativo

**Proposta:**
```java
// Se janela é longa (> 4h), reduzir maxBonus de 20.0 para 5.0
double maxBonus = 20.0;
if (fetchHoursBack > 4) {
    maxBonus = 5.0; 
}
double timeBonus = maxBonus / (1.0 + ageHours);
```

**Impacto Esperado:**
- Post recente (0.1h): timeBonus = 4.55 pontos (antes: 18.18)
- Post antigo (6h): timeBonus = 0.71 pontos (antes: 2.86)
- Diferença: 3.84 pontos (antes: 16.36)
- **Resultado:** Posts antigos com 2-3 boosts conseguem competir

### 4.2 Análise da Solução

**Vantagens:**
- ✅ Resolve o problema de "Miopia Temporal"
- ✅ Mantém comportamento atual para janelas curtas (retrocompatível)
- ✅ Não requer mudanças na UI
- ✅ Implementação simples

**Desvantagens:**
- ⚠️ Requer acesso a `fetchHoursBack` no `calculateScore()`
- ⚠️ Pode afetar outros recipes que dependem do comportamento atual

**Riscos:**
- ⚠️ **Baixo:** Mudança é condicional (só afeta `fetchHoursBack > 4`)
- ⚠️ **Baixo:** Mantém comportamento para janelas curtas

### 4.3 Alternativas Consideradas

**Alternativa 1: Modifier de TimeBonus**
- Adicionar `timeBonusMax` como parâmetro em `KitchenConfig.Modifier`
- **Pro:** Mais flexível, controlável por recipe
- **Contra:** Requer mudanças na UI e schema JSON

**Alternativa 2: Apenas Freshness Modifier**
- Confiar apenas no Smart Decay (freshness modifier)
- **Pro:** Não requer mudanças no código
- **Contra:** Freshness penaliza posts antigos, não resolve o problema do TimeBonus dominante

**Alternativa 3: Reduzir TimeBonus Globalmente**
- Mudar de 20.0 para 5.0 para todos os recipes
- **Pro:** Mais simples
- **Contra:** Quebra retrocompatibilidade, pode afetar recipes existentes

**Recomendação:** **Solução Proposta (TimeBonus Adaptativo)** é a melhor opção.

---

## 5. Implementação Proposta

### 5.1 Mudanças Necessárias

**Opção A: Passar `fetchHoursBack` como Parâmetro**

**1. Modificar assinatura de `rank()`:**
```java
// KitchenRanker.java
KitchenResult rank(List<Status> input, FeedRecipe.KitchenConfig config, 
                  FeedDecisionLogger logger, TrendAnalyzer.ServerTrendContext serverContext,
                  Integer fetchHoursBack) {  // NOVO PARÂMETRO
    // ...
}
```

**2. Modificar assinatura de `calculateScore()`:**
```java
private double calculateScore(Status status, FeedRecipe.KitchenConfig config, 
                              java.time.Instant now, Map<String, Double> trendScores,
                              TrendAnalyzer.ServerTrendContext serverContext,
                              FeedRecipe.KitchenConfig.Modifier trendingMod,
                              FeedDecisionLogger logger,
                              Integer fetchHoursBack) {  // NOVO PARÂMETRO
    // ...
    // Time bonus adaptativo
    double maxBonus = 20.0;
    if (fetchHoursBack != null && fetchHoursBack > 4) {
        maxBonus = 5.0;
        if (BuildConfig.DEBUG) {
            Log.d(TAG, String.format("TimeBonus adaptativo: maxBonus=%.1f para janela de %d horas", 
                    maxBonus, fetchHoursBack));
        }
    }
    double timeBonus = maxBonus / (1.0 + ageHours);
    // ...
}
```

**3. Atualizar chamadas em `FeedEngineImpl`:**
```java
// FeedEngineImpl.java (linha 787)
KitchenRanker.KitchenResult kitchenResult = kitchenRanker.rank(
    diet, recipe.kitchen, logger, trendContext, recipe.pantry.fetchHoursBack);
```

**Opção B: Adicionar `fetchHoursBack` ao `KitchenConfig`**

**1. Modificar `FeedRecipe.KitchenConfig`:**
```java
// FeedRecipe.java
public static class KitchenConfig {
    // ... campos existentes ...
    
    /**
     * Number of hours to look back (copied from PantryConfig for scoring).
     * Used to adapt timeBonus calculation for long time windows.
     */
    @SerializedName("fetch_hours_back")
    public Integer fetchHoursBack;
}
```

**2. Copiar valor ao construir recipe:**
```java
// FeedChefBuilderFragment.java (ao salvar recipe)
recipe.kitchen.fetchHoursBack = recipe.pantry.fetchHoursBack;
```

**3. Usar em `calculateScore()`:**
```java
// KitchenRanker.java
double maxBonus = 20.0;
if (config.fetchHoursBack != null && config.fetchHoursBack > 4) {
    maxBonus = 5.0;
}
double timeBonus = maxBonus / (1.0 + ageHours);
```

**Recomendação:** **Opção A** (parâmetro) é mais limpa e não polui o schema JSON.

### 5.2 Testes Necessários

1. **Teste Unitário:**
   - Verificar que `timeBonus` é 5.0 para `fetchHoursBack = 12`
   - Verificar que `timeBonus` é 20.0 para `fetchHoursBack = 0`
   - Verificar que `timeBonus` é 20.0 para `fetchHoursBack = null`

2. **Teste de Integração:**
   - Recipe "Fed Trendy" (12h): Verificar que janela coberta aumenta para 8-12h
   - Recipe com janela curta (1h): Verificar que comportamento não muda

3. **Teste de Performance:**
   - Verificar que não há impacto significativo no tempo de processamento

---

## 6. Recomendação

### ✅ **CORRIGIR** (Urgente)

**Justificativa:**
1. Problema crítico que quebra funcionalidade principal
2. Solução proposta é segura e retrocompatível
3. Impacto positivo esperado: cobertura de 16.7% → 67-100%

**Plano de Ação:**
1. Implementar **Opção A** (parâmetro `fetchHoursBack`)
2. Adicionar logs de debug para validação
3. Testar com recipe "Fed Trendy" (12h)
4. Validar cobertura temporal após correção

**Prioridade:** **ALTA** (bloqueia funcionalidade de janelas longas)

---

## 7. Questões para Decisão

1. **Valor do `maxBonus` para janelas longas:**
   - Proposta: 5.0
   - Alternativa: 3.0 (mais agressivo) ou 7.0 (mais conservador)
   - **Recomendação:** Começar com 5.0 e ajustar baseado em testes

2. **Threshold para ativar adaptação:**
   - Proposta: `fetchHoursBack > 4`
   - Alternativa: `fetchHoursBack > 6` ou `fetchHoursBack >= 8`
   - **Recomendação:** Manter 4h (cobre casos de 8h e 12h)

3. **Combinar com Freshness Modifier:**
   - A solução proposta resolve o TimeBonus, mas Freshness Modifier ainda é recomendado
   - **Recomendação:** Implementar ambas (TimeBonus adaptativo + ativar Freshness no recipe)

---

## 8. Conclusão

O problema de "Miopia Temporal" é **real, crítico e matematicamente comprovado**. A solução proposta (TimeBonus Adaptativo) é **segura, retrocompatível e resolve o problema** sem quebrar funcionalidades existentes.

**Próximo Passo:** Implementar a correção seguindo a **Opção A** e validar com testes reais.
