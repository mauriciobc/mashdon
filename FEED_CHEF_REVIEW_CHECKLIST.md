# ✅ Checklist de Correções - FeedEngineImpl.java

## 🔴 CRÍTICOS (Fazer Imediatamente)

### Documentação
- [ ] Adicionar JavaDoc completo no construtor `FeedEngineImpl(String accountID)`
- [ ] Adicionar JavaDoc em todos os métodos `protected` (factory methods)
- [ ] Adicionar JavaDoc em `runPipelineAndEmit()` (7 parâmetros!)
- [ ] Adicionar JavaDoc em `applyDiet()`, `applyKitchen()`, `calculateScore()`
- [ ] Remover ou resolver comentário TODO na linha 397-407
- [ ] Traduzir comentário "lixo" para inglês (linha 1517)

### Validação e Segurança
- [ ] Validar `accountID != null` no construtor
- [ ] Validar `keywordCount > 0` em `extractFocusKeywords()`
- [ ] Sanitizar `content` antes de usar em `passDiet()` (usar `HtmlParser.strip()`)
- [ ] Adicionar validação de parâmetros em todos os métodos públicos

### Arquitetura
- [ ] **REFATORAR:** Extrair `PantryFetcher` para classe separada
- [ ] **REFATORAR:** Extrair `DietFilter` para classe separada  
- [ ] **REFATORAR:** Extrair `KitchenRanker` para classe separada
- [ ] Quebrar `processFeed()` em métodos menores (< 30 linhas cada)
- [ ] Quebrar `applyKitchen()` em métodos menores
- [ ] Quebrar `fetchMoreLikeThisSearch()` em métodos menores

---

## 🟠 ALTOS (Próxima Sprint)

### Performance
- [ ] Implementar cache de `analyzeSentiment()` por `status.id`
- [ ] Otimizar alocações em `passDiet()` (pré-processar `toLowerCase()`)
- [ ] Substituir `synchronized` por `ConcurrentHashMap` em `moreLikeThisCache`
- [ ] Adicionar limite de tamanho em `moreLikeThisCache` (usar Caffeine/Guava)
- [ ] Melhorar eviction policy de `idfCache` (usar LRU real)

### Duplicação
- [ ] Unificar `passDiet()` e `passDietWithoutKeywordBlocklist()` com flag
- [ ] Extrair lógica de retry comum de `fetchScopeWithRetry()` e `fetchHashtagWithRetry()`

### Thread Safety
- [ ] Revisar uso de `volatile` em `keywordBlocklistPatterns`
- [ ] Considerar `AtomicReference<List<Pattern>>` se necessário
- [ ] Documentar thread safety guarantees de cada método

---

## 🟡 MÉDIOS (Backlog)

### Manutenibilidade
- [ ] Extrair magic numbers para constantes nomeadas:
  - [ ] `30L + (hashtagCount * 10L)` → `BASE_PANTRY_TIMEOUT_SECONDS` + `PER_HASHTAG_TIMEOUT_SECONDS`
  - [ ] `0.10`, `0.15` → `RELEVANCE_HARD_FLOOR`, `RELEVANCE_TARGET_THRESHOLD`
- [ ] Renomear variáveis confusas:
  - [ ] `sws` → `statusWithScore`
  - [ ] `cb` → `statusCallback`
- [ ] Remover ou migrar método `@Deprecated` `startServerTrendFetch()`
- [ ] Padronizar error handling (definir política clara)

### Complexidade
- [ ] Reduzir complexidade ciclomática de `calculateScore()` usando Strategy Pattern
- [ ] Extrair modifiers para classes separadas:
  - [ ] `FreshnessModifier`
  - [ ] `SentimentModifier`
  - [ ] `TrendingModifier`

---

## 📊 Métricas de Sucesso

### Antes vs Depois

| Métrica | Antes | Meta | Status |
|---------|-------|------|--------|
| Linhas por classe | 3132 | < 500 | ⏳ |
| Complexidade Ciclomática | ~12 | < 10 | ⏳ |
| Métodos > 50 linhas | 8 | 0 | ⏳ |
| Cobertura JavaDoc | ~40% | > 80% | ⏳ |
| Duplicação | ~15% | < 5% | ⏳ |

---

## 🧪 Testes Necessários

Antes de refatorar, criar testes para garantir regressão:

- [ ] Teste unitário para `processFeed()` (mocks de API)
- [ ] Teste unitário para `applyDiet()` (diferentes configurações)
- [ ] Teste unitário para `applyKitchen()` (scoring, filtering, sorting)
- [ ] Teste de integração para pipeline completo
- [ ] Teste de performance (benchmark antes/depois)

---

## 📅 Estimativa de Esforço

| Fase | Esforço | Prioridade |
|------|---------|------------|
| Fase 1: Críticos | 2-3 sprints | 🔴 Alta |
| Fase 2: Altos | 1-2 sprints | 🟠 Média |
| Fase 3: Médios | 1 sprint | 🟡 Baixa |
| **Total** | **4-6 sprints** | |

---

## 🎯 Definição de "Done"

Cada item está "done" quando:
1. ✅ Código implementado
2. ✅ JavaDoc completo (se aplicável)
3. ✅ Testes unitários passando
4. ✅ Code review aprovado
5. ✅ Sem regressões em testes de integração
6. ✅ Métricas melhoradas (verificar antes/depois)

---

**Última atualização:** 2025-01-XX
