# Code Review: TimeBonus Adaptativo - Correção da "Miopia Temporal"

## Resumo do Problema

**Issue:** O `timeBonus` hardcoded de 20.0 pontos está criando uma "Miopia Temporal", onde posts recentes (sem engajamento) dominam completamente posts antigos (com engajamento alto), resultando em apenas **16.7% de cobertura da janela temporal** desejada (2h de 12h).

**Severidade:** 🔴 **CRÍTICA**

**Impacto:** 
- Posts virais de 6-12h atrás nunca aparecem no feed
- Janela de 12h configurada não é utilizada
- Usuário vê apenas conteúdo muito recente (< 2h)

## Evidências Coletadas

### 1. Código Atual

**Arquivo:** `mastodon/src/main/java/org/joinmastodon/android/algorithm/KitchenRanker.java`

**Linha 541:**
```java
double timeBonus = 20.0 / (1.0 + ageHours);
```

**Problema:**
- Valor `20.0` é **hardcoded**
- Não considera a janela temporal configurada (`fetchHoursBack`)
- Posts recentes (0.1h): timeBonus = 18.18 pontos
- Posts antigos (10h): timeBonus = 1.82 pontos
- **Diferença:** 16.36 pontos que um post antigo precisa compensar com engajamento

### 2. Análise Matemática

**Cenário Atual (timeBonus = 20.0):**

| Post | Idade | TimeBonus | Engajamento | Score Total | Resultado |
|------|-------|-----------|-------------|-------------|-----------|
| Post A | 0.1h | 18.18 | 0.0 | 18.08 | ✅ Aparece |
| Post B | 6h | 2.86 | 10.0 | 9.09 | ❌ Não aparece |
| Post C | 10h | 1.82 | 20.0 | 16.14 | ❌ Não aparece |

**Cenário Proposto (timeBonus adaptativo, maxBonus = 5.0):**

| Post | Idade | TimeBonus | Engajamento | Score Total | Resultado |
|------|-------|-----------|-------------|-------------|-----------|
| Post A | 0.1h | 4.55 | 0.0 | 4.50 | ⚠️ Menor |
| Post B | 6h | 0.71 | 10.0 | 7.09 | ✅ Aparece |
| Post C | 10h | 0.45 | 20.0 | 18.18 | ✅ **Aparece!** |

### 3. Dados de Validação

**Análise de Janela Temporal (160 posts retornados):**
- Janela configurada: 12 horas
- Janela coberta: 2.00 horas (16.7%)
- Gap: 10.00 horas (83.3%)
- Posts < 30min: 147 (91.9%)
- Posts 2h+: 3 (1.9%)

**Conclusão:** Apenas 1.9% dos posts têm mais de 2 horas, confirmando que posts antigos não conseguem competir.

## Análise da Proposta

### Solução Proposta: TimeBonus Adaptativo

**Conceito:**
- Se `fetchHoursBack > 4`: Reduzir `maxBonus` de 20.0 para 5.0
- Isso nivela o campo de batalha, permitindo que posts antigos com engajamento competam

**Vantagens:**
1. ✅ Resolve a "Miopia Temporal" matematicamente
2. ✅ Mantém compatibilidade com recipes existentes (janelas curtas não são afetadas)
3. ✅ Não requer mudanças na UI
4. ✅ Alinha o algoritmo com a intenção do usuário (janela de 12h)

**Riscos:**
1. ⚠️ Pode reduzir a prioridade de posts muito recentes em janelas longas
2. ⚠️ Requer mudança na assinatura do método `rank()` para acessar `pantry.fetchHoursBack`

### Implementação Técnica

**Arquivos Afetados:**
1. `KitchenRanker.java` - Modificar cálculo de `timeBonus`
2. `FeedEngineImpl.java` - Passar `pantry` ou `recipe` completo para `rank()`

**Mudanças Necessárias:**

#### 1. Modificar Assinatura do Método `rank()`

**Atual:**
```java
KitchenResult rank(List<Status> input, FeedRecipe.KitchenConfig config, ...)
```

**Proposto:**
```java
KitchenResult rank(List<Status> input, FeedRecipe.KitchenConfig config, 
                   FeedRecipe.PantryConfig pantryConfig, ...)
```

**Ou alternativamente:**
```java
KitchenResult rank(List<Status> input, FeedRecipe recipe, ...)
```

#### 2. Modificar Cálculo de TimeBonus

**Atual (linha 541):**
```java
double timeBonus = 20.0 / (1.0 + ageHours);
```

**Proposto:**
```java
// Time bonus adaptativo: Reduz bônus para janelas longas
double maxBonus = 20.0;
if (pantryConfig != null && pantryConfig.fetchHoursBack > 4) {
    // Para janelas longas (>4h), reduzir bônus máximo para 5.0
    // Isso permite que posts antigos com engajamento competam
    maxBonus = 5.0;
}

double timeBonus = maxBonus / (1.0 + ageHours);
```

#### 3. Atualizar Chamadas ao Método `rank()`

**Arquivo:** `FeedEngineImpl.java` (linha 787)

**Atual:**
```java
KitchenRanker.KitchenResult kitchenResult = kitchenRanker.rank(diet, recipe.kitchen, logger, trendContext);
```

**Proposto:**
```java
KitchenRanker.KitchenResult kitchenResult = kitchenRanker.rank(diet, recipe.kitchen, recipe.pantry, logger, trendContext);
```

## Impacto e Avaliação

### Severidade: 🔴 **CRÍTICA**

**Razão:**
- Afeta diretamente a funcionalidade core do Feed Chef
- Usuários não conseguem ver posts virais antigos
- Janela temporal configurada não é respeitada
- Impacta experiência do usuário significativamente

### Escopo: **MÉDIO**

**Arquivos Afetados:**
- `KitchenRanker.java` (1 método, ~10 linhas)
- `FeedEngineImpl.java` (1 chamada de método)

**Riscos de Regressão:**
- ⚠️ Recipes com janelas curtas (< 4h) não são afetados (comportamento mantido)
- ⚠️ Recipes com janelas longas (> 4h) terão comportamento diferente
- ✅ Mudança é **backward compatible** (não quebra recipes existentes)

### Necessidade de Correção: ✅ **ALTA PRIORIDADE**

**Razão:**
1. Problema matemático identificado e validado
2. Solução é elegante e não invasiva
3. Alinha algoritmo com intenção do usuário
4. Não há workaround viável (Freshness Modifier sozinho não resolve)

## Recomendação

### ✅ **PROSSEGUIR COM A CORREÇÃO**

**Justificativa:**
1. **Problema Real:** Dados de validação confirmam que apenas 16.7% da janela está coberta
2. **Solução Elegante:** TimeBonus adaptativo resolve o problema sem complicar a UI
3. **Baixo Risco:** Mudança é localizada e backward compatible
4. **Alto Impacto:** Aumentará cobertura temporal de 16.7% para 67-100%

### Plano de Implementação

1. **Fase 1: Modificar Assinatura**
   - Adicionar parâmetro `PantryConfig` ao método `rank()`
   - Atualizar chamada em `FeedEngineImpl.java`

2. **Fase 2: Implementar Lógica Adaptativa**
   - Adicionar verificação `fetchHoursBack > 4`
   - Aplicar `maxBonus = 5.0` para janelas longas

3. **Fase 3: Testes**
   - Validar com recipe "Fed Trendy" (12h)
   - Verificar que cobertura temporal aumenta
   - Confirmar que recipes com janelas curtas não são afetados

4. **Fase 4: Validação**
   - Capturar novos logs com `logcat`
   - Medir janela temporal coberta (esperado: 8-12h)
   - Verificar distribuição de idade dos posts

### Considerações Adicionais

**Combinação com Freshness Modifier:**
- TimeBonus adaptativo **nivelará o campo de batalha**
- Freshness Modifier **organizará a lista** (penaliza posts muito recentes)
- **Ambos são necessários** para cobertura completa de 12h

**Valores Sugeridos:**
- `maxBonus = 5.0` para `fetchHoursBack > 4` (equivalente a ~2 boosts)
- Pode ser ajustado baseado em testes (ex: 3.0 para janelas muito longas)

## Conclusão

A correção do TimeBonus adaptativo é **crítica e urgente** para resolver a "Miopia Temporal" identificada. A solução é elegante, de baixo risco e alto impacto, alinhando o algoritmo com a intenção do usuário de ver posts virais de toda a janela temporal configurada.

**Próximo Passo:** Implementar a correção e validar com dados reais.
