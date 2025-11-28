# Relatório de Análise: Problemas nos Rankings de Freshness, Sentiment e Trend

**Data da Análise:** 2025-01-26  
**Sessão Analisada:** `0b64566d-1948-462a-9a69-b98888ca1174`  
**Receita:** `9b7a9b4b-4666-4965-bd98-1260251af07e`

---

## 🔴 Problemas Críticos Identificados

### 1. Modificadores Não Aplicados

**Status:** ❌ **CRÍTICO**

Nenhum dos três modificadores de ranking está sendo aplicado:

- **Freshness Factor:** 0% dos posts (0 de 40)
- **Sentiment Boost:** 0% dos posts (0 de 40)  
- **Trend Boost:** 0% dos posts (0 de 40)

**Causa Raiz:**
A receita analisada (`recipe_4cdf3eef-544d-4a23-9cc1-35f06d38b950.json`) não possui os modificadores configurados. A receita atual contém apenas:
- `heat` (percentile_threshold: 73)
- `similarity_cluster` (max_per_cluster: 3)

**Impacto:**
- Todos os posts têm `final_score = base_score`
- Não há diferenciação temporal (freshness)
- Não há boost por sentimento positivo
- Não há boost por trending topics
- Ranking baseado apenas em engagement bruto (favorites + reblogs + replies)

---

### 2. Problemas de Ranking por Scores Idênticos

**Status:** ⚠️ **MÉDIO**

Foram identificados **27 casos** de posts com scores idênticos em ranks diferentes:

#### Agrupamento de Scores Idênticos:

| Score | Quantidade | Ranks Afetados |
|-------|------------|----------------|
| 2.50 | 10 posts | Ranks 11-20 |
| 0.00 | 17 posts | Ranks 22-40 |
| 5.00 | 2 posts | Ranks 8-9 |

**Problemas Específicos:**

1. **Rank 8-9:** Dois posts com score idêntico (5.00)
2. **Rank 11-20:** Dez posts consecutivos com score idêntico (2.50)
3. **Rank 22-40:** Dezessete posts consecutivos com score zero (0.00)

**Causa:**
- Sem modificadores aplicados, posts com mesmo engagement recebem o mesmo score
- Não há critérios de desempate (freshness, sentiment, trend)
- 42.5% dos posts (17/40) têm score zero, indicando baixo engagement

---

### 3. Distribuição de Scores

**Estatísticas:**

```
Base Score:
  Min: 0.00
  Max: 68.50
  Média: 5.97
  Mediana: 2.50

Final Score:
  Min: 0.00
  Max: 68.50
  Média: 5.97
  Mediana: 2.50
```

**Observações:**
- Base Score = Final Score (confirmando que modificadores não foram aplicados)
- 42.5% dos posts têm score zero
- Apenas 3 posts (7.5%) têm score acima de 10.0
- Grande concentração em scores baixos (2.50)

---

## 📊 Análise Detalhada

### Top 10 Posts (Ranking Atual)

| Rank | Post ID | Base Score | Final Score | Freshness | Sentiment | Trend |
|------|---------|------------|-------------|-----------|-----------|-------|
| 1 | 115616563912186548 | 68.50 | 68.50 | N/A | N/A | N/A |
| 2 | 115613724554398190 | 61.00 | 61.00 | N/A | N/A | N/A |
| 3 | 115616933307187504 | 26.50 | 26.50 | N/A | N/A | N/A |
| 4 | 115615570499989806 | 15.50 | 15.50 | N/A | N/A | N/A |
| 5 | 115617020347029734 | 11.00 | 11.00 | N/A | N/A | N/A |
| 6 | 115615846163915696 | 8.50 | 8.50 | N/A | N/A | N/A |
| 7 | 115615447230184346 | 8.00 | 8.00 | N/A | N/A | N/A |
| 8 | 115615742694507686 | 5.00 | 5.00 | N/A | N/A | N/A |
| 9 | 115613707532039446 | 5.00 | 5.00 | N/A | N/A | N/A |
| 10 | 115617081843855662 | 3.50 | 3.50 | N/A | N/A | N/A |

**Nota:** Todos os valores de Freshness, Sentiment e Trend estão como "N/A" porque não foram aplicados.

---

## 🔧 Recomendações

### 1. Habilitar Modificadores na Receita

**Ação Imediata:** Adicionar os modificadores à receita:

```json
{
  "kitchen": {
    "base_sort": "score",
    "modifiers": [
      {
        "type": "freshness",
        "decay_minutes": 360
      },
      {
        "type": "sentiment_boost",
        "sentiment_boost": 0.2
      },
      {
        "type": "trending",
        "time_window_hours": 24,
        "growth_threshold": 0.3
      },
      {
        "type": "heat",
        "percentile_threshold": 73
      }
    ]
  }
}
```

**Benefícios Esperados:**
- Posts recentes receberão boost (freshness)
- Posts com sentimento positivo terão boost adicional
- Posts em trending topics serão priorizados
- Melhor diferenciação entre posts com mesmo engagement

### 2. Implementar Critério de Desempate

**Problema:** Posts com scores idênticos mantêm ordem arbitrária.

**Solução:** Adicionar critério de desempate secundário:
1. Se scores iguais, usar `created_at` (mais recente primeiro)
2. Se ainda empatar, usar `post_id` (ordem determinística)

### 3. Investigar Posts com Score Zero

**Problema:** 42.5% dos posts têm score zero.

**Ações:**
- Verificar se posts com zero engagement devem aparecer no feed
- Considerar aplicar filtro mínimo de engagement (ex: score >= 1.0)
- Ou aplicar freshness boost mesmo para posts com baixo engagement

### 4. Melhorar Logging

**Problema:** Campos `freshness_factor`, `sentiment_boost` e `trend_boost` não aparecem no JSON quando são `null`.

**Solução:** 
- Verificar se Gson está omitindo campos null (comportamento padrão)
- Considerar incluir campos mesmo quando null para debugging
- Ou usar `@SerializedName` com valores padrão

---

## 🐛 Possíveis Bugs no Código

### 1. Serialização de Campos Null

**Localização:** `DecisionLog.ScoreBreakdown`

**Problema:** Campos `Double` podem ser `null`, mas Gson por padrão omite campos null no JSON.

**Verificação Necessária:**
- Confirmar se valores estão sendo calculados mas não serializados
- Verificar logs do Android (Log.v) para ver se cálculos estão ocorrendo

### 2. Verificação de Modificadores

**Localização:** `FeedEngineImpl.calculateScore()`

**Código Relevante:**
```java
if ("freshness".equals(mod.type) && mod.decayMinutes != null && mod.decayMinutes > 0 && content.createdAt != null) {
    // Aplica freshness
}
```

**Verificação Necessária:**
- Confirmar se `mod.decayMinutes` está sendo lido corretamente da receita
- Verificar se `content.createdAt` não é null para todos os posts

### 3. Condições de Aplicação

**Sentiment Boost:**
```java
if (sentiment > 0.0 && validSentimentBoost > 0.0) {
    // Aplica boost
}
```

**Problema Potencial:** Se `sentiment <= 0.0`, o boost não é aplicado e o campo fica null.

**Trend Boost:**
```java
if (postTrendScore >= threshold) {
    // Aplica boost
}
```

**Problema Potencial:** Se `postTrendScore < threshold`, o boost não é aplicado e o campo fica null.

---

## 📝 Próximos Passos

1. ✅ **Análise Completa** - Concluída
2. ⏳ **Verificar Receita Ativa** - Confirmar se receita usada tem modificadores
3. ⏳ **Testar com Modificadores Habilitados** - Executar feed com modificadores e comparar
4. ⏳ **Verificar Logs Android** - Confirmar se cálculos estão ocorrendo mas não sendo serializados
5. ⏳ **Implementar Correções** - Aplicar fixes baseados nos achados

---

## 📈 Métricas de Sucesso

Após implementar as correções, esperamos:

- ✅ **Freshness aplicado:** > 80% dos posts
- ✅ **Sentiment aplicado:** > 50% dos posts (apenas posts positivos)
- ✅ **Trend aplicado:** > 10% dos posts (apenas trending)
- ✅ **Scores idênticos:** < 5% dos casos
- ✅ **Diferenciação:** `final_score != base_score` para > 70% dos posts

---

**Gerado por:** `analyze_ranking_issues.py`  
**Versão:** 1.0

