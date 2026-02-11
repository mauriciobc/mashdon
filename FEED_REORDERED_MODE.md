# Feed Reordenado: Modo "Reorder Only"

## Conceito

O **Feed Reordenado** é uma filosofia diferente do **Feed Curado** tradicional:

- **Feed Curado (Curated Feed):** Remove posts com baixo score, mostrando apenas o "melhor conteúdo"
- **Feed Reordenado (Reordered Feed):** Mantém **todos** os posts, apenas os ordena por qualidade (melhor primeiro)

## Quando Usar Cada Modo?

### Use Feed Curado (percentileThreshold = 50/75/90) quando:
- Você tem pouco tempo e quer ver apenas o melhor conteúdo
- O feed está muito cheio e você quer reduzir o ruído
- Você quer focar apenas em posts virais/trending

### Use Feed Reordenado (percentileThreshold = 0) quando:
- Você quer descobrir posts virais de várias horas atrás sem perder conteúdo
- Você quer ver tudo, mas com os melhores posts primeiro
- Você está explorando um tópico e não quer perder nenhum post relevante
- Você combina com `fetchHoursBack = 8` para ver posts virais das últimas 8 horas

## Como Ativar

### Na UI (Feed Chef Builder)

1. Abra o Feed Chef Builder
2. Vá para a aba "Kitchen"
3. Ajuste o slider "Heat" para **0** (extremo esquerdo)
4. O label mostrará: **"Off (Reorder Only)"** ou **"Desligado (Apenas Reordenar)"**

### No JSON do Recipe

```json
{
  "kitchen": {
    "base_sort": "score",
    "modifiers": [
      { "type": "heat", "percentile_threshold": 0 }
    ]
  }
}
```

## Exemplo Completo: Feed Reordenado com 8 Horas

```json
{
  "$schema": "v1/feed-recipe",
  "id": "reordered-8h-feed",
  "meta": {
    "name": "Viral Discovery (8h)",
    "icon": "🔥",
    "author": "@user@instance.social",
    "version": 1
  },
  "pantry": {
    "scope": "federated",
    "hashtags_include": [],
    "fetch_hours_back": 8
  },
  "diet": {
    "hard_filters": {
      "must_have_media": false,
      "must_have_alt_text": false
    },
    "keyword_blocklist": []
  },
  "kitchen": {
    "base_sort": "score",
    "modifiers": [
      { "type": "heat", "percentile_threshold": 0 }
    ]
  }
}
```

## Comportamento Técnico

### Two-Pass Loading

Quando `fetchHoursBack > 0` e `percentileThreshold = 0`:

1. **Pass 1 (Rápido):**
   - Busca os 20 posts mais recentes
   - Calcula scores e ordena
   - **Mantém todos** (heat filter = 0)
   - Exibe imediatamente na UI

2. **Pass 2 (Background):**
   - Busca todos os posts das últimas 8 horas
   - Calcula scores e ordena
   - **Mantém todos** (heat filter = 0)
   - Substitui resultados com `DiffUtil` (animação suave)

### Ordenação

Os posts são ordenados por **score descendente**:
- Posts virais (alto engajamento) aparecem primeiro
- Posts com baixo engajamento aparecem no final
- **Nada é cortado** - todos os posts permanecem visíveis

### Cálculo de Score

O score é calculado usando a fórmula padrão:
```
Score = (Favorites × 1) + (Reblogs × 2.5) + (Replies × 1.5) + Time Bonus
```

Com modificadores aplicados (freshness, trending, etc.) se configurados.

## FAQ

### Q: Qual a diferença entre "Off" e "Cool"?

**A:** 
- **Off (0):** Desabilita completamente o filtro. Todos os posts são mantidos, apenas ordenados.
- **Cool (1-24):** Ainda aplica um filtro suave (P50), removendo ~50% dos posts com menor score.

### Q: Posso combinar "Off" com outros modificadores?

**A:** Sim! Você pode usar:
- `freshness` - para dar boost a posts recentes
- `trending` - para dar boost a posts trending
- `sentiment_boost` - para priorizar posts positivos

O Heat Filter = 0 apenas desabilita o **corte**, mas a ordenação por score ainda funciona.

### Q: O que acontece se eu usar "Off" sem `fetchHoursBack`?

**A:** Funciona normalmente! Você verá todos os posts da busca padrão (geralmente ~20-40 posts), ordenados por score. O `fetchHoursBack` apenas expande a janela de tempo para 8 horas.

### Q: "Off" é mais lento que os outros modos?

**A:** Não! Na verdade, é **mais rápido** porque não precisa calcular percentis nem filtrar posts. Apenas ordena e exibe.

### Q: Posso ver quantos posts foram "cortados" quando uso "Off"?

**A:** Não, porque nenhum post é cortado! Todos são mantidos. O log mostrará `logHeatFilter(0, 0.0, totalCount, totalCount)` indicando que 0 posts foram removidos.

## Casos de Uso Reais

### 1. Descobrir Posts Virais Antigos

**Cenário:** Você quer ver posts que ficaram virais nas últimas 8 horas, mas não quer perder nenhum conteúdo.

**Solução:** `percentileThreshold = 0` + `fetchHoursBack = 8`

### 2. Explorar Tópico Completo

**Cenário:** Você está pesquisando sobre um tópico e quer ver todos os posts relacionados, mas com os melhores primeiro.

**Solução:** `percentileThreshold = 0` + `hashtags_include = ["topic"]`

### 3. Feed "Completo mas Organizado"

**Cenário:** Você quer ver tudo do seu feed, mas organizado por qualidade, não cronologicamente.

**Solução:** `percentileThreshold = 0` + `base_sort = "score"`

## Comparação Visual

### Feed Curado (P90)
```
Post A (Score: 95) 🔥
Post B (Score: 92) 🔥
Post C (Score: 88) 🔥
[Posts com score < 88 foram removidos]
```

### Feed Reordenado (Off)
```
Post A (Score: 95) 🔥
Post B (Score: 92) 🔥
Post C (Score: 88) 🔥
Post D (Score: 45)
Post E (Score: 12)
Post F (Score: 3)
[Todos os posts são mantidos, apenas ordenados]
```

## Notas Técnicas

- O Heat Filter = 0 é tratado como um **early return** no `applyHeatFilterForModifier()`
- Não calcula percentis nem itera sobre a lista para remover posts
- Performance: O(1) para verificação + O(n log n) para ordenação (mesmo que outros modos)
- Compatível com todos os outros modificadores do Kitchen

## Referências

- [Feature.md](Feature.md) - Especificação completa do Feed Chef
- [FEED_CHEF_STATE_MACHINE.md](FEED_CHEF_STATE_MACHINE.md) - Máquina de estados do Feed Chef
- [REVIEW_HEAT_FILTER_ZERO_ANALYSIS.md](REVIEW_HEAT_FILTER_ZERO_ANALYSIS.md) - Análise técnica da implementação
