# Feed Chef - Especificação de Dashboard de KPIs

**Data:** Janeiro 2025  
**Objetivo:** Definir dashboard de KPIs para monitoramento contínuo do sistema Feed Chef e Algorithmic Timeline

---

## 1. Visão Geral

O dashboard de KPIs deve permitir monitoramento em tempo real e histórico de:
- Performance do sistema
- Qualidade dos resultados
- Experiência do usuário
- Confiabilidade e erros

---

## 2. Métricas a Exibir

### 2.1 Métricas de Performance (Tempo)

| Métrica | Fonte | Cálculo | Unidade | Baseline | Alerta |
|---------|-------|---------|---------|----------|--------|
| **Tempo Total** | DecisionLog | `stages.kitchen.durationMs + stages.diet.durationMs + stages.pantry.durationMs` | ms | < 2000ms | > 3000ms |
| **Tempo PANTRY** | DecisionLog | `stages.pantry.durationMs` | ms | < 1500ms | > 2000ms |
| **Tempo DIET** | DecisionLog | `stages.diet.durationMs` | ms | < 200ms | > 300ms |
| **Tempo KITCHEN** | DecisionLog | `stages.kitchen.durationMs` | ms | < 500ms (sem clustering)<br>< 2000ms (com clustering) | > 1000ms (sem clustering)<br>> 3000ms (com clustering) |
| **Tempo Preview** | Custom | Tempo desde clique "Preview" até exibição | ms | < 500ms | > 800ms |
| **Tempo Carregamento Inicial** | Custom | Tempo desde `doLoadData` até `onDataLoaded` | ms | < 1000ms | > 1500ms |

**Visualização:**
- Gráfico de linha temporal (últimas 24h, 7 dias, 30 dias)
- Percentis: P50, P75, P95
- Histograma de distribuição

### 2.2 Métricas de Throughput

| Métrica | Fonte | Cálculo | Unidade | Baseline | Alerta |
|---------|-------|---------|---------|----------|--------|
| **Throughput DIET** | DecisionLog | `diet.inputCount / (diet.durationMs / 1000.0)` | posts/s | > 40 | < 30 |
| **Throughput KITCHEN** | DecisionLog | `kitchen.inputCount / (kitchen.durationMs / 1000.0)` | posts/s | > 20 | < 15 |
| **Posts Processados/minuto** | DecisionLog | Contagem de `processFeed` chamadas × posts médios | posts/min | - | - |

**Visualização:**
- Gráfico de barras (última hora)
- Média móvel (últimas 24h)

### 2.3 Métricas de Qualidade

| Métrica | Fonte | Cálculo | Unidade | Baseline | Alerta |
|---------|-------|---------|---------|----------|--------|
| **Taxa de Filtragem (Diet)** | DecisionLog | `(diet.inputCount - diet.outputCount) / diet.inputCount × 100` | % | 20-40% | < 10% ou > 60% |
| **Taxa de Diversidade** | DecisionLog | Unique authors nos top 20 posts | count | > 5 | < 3 |
| **Precisão "More Like This"** | Custom | Similaridade média dos top 10 vs. original | % | > 70% | < 60% |
| **Cache Hit Rate (Network Reach)** | DecisionLog | `cacheHits / (cacheHits + cacheMisses) × 100` | % | > 80% | < 70% |

**Visualização:**
- Gráfico de pizza ou gauge para taxas
- Gráfico de linha para tendências
- Heatmap para padrões temporais

### 2.4 Métricas de Confiabilidade

| Métrica | Fonte | Cálculo | Unidade | Baseline | Alerta |
|---------|-------|---------|---------|----------|--------|
| **Taxa de Erro** | DecisionLog | `reliability.errors.size() / totalRequests × 100` | % | < 1% | > 2% |
| **Taxa de Fallback** | DecisionLog | `reliability.fallbacks.size() / totalRequests × 100` | % | < 5% | > 10% |
| **Taxa de API Failures** | Custom | Requests falhadas / total requests | % | < 2% | > 5% |
| **Taxa de Empty Feeds** | DecisionLog | Feeds vazios / total feeds | % | < 5% | > 10% |

**Visualização:**
- Gráfico de barras (últimas 24h)
- Lista de erros recentes (top 10)
- Tendência de erro por tipo

### 2.5 Métricas de UX

| Métrica | Fonte | Cálculo | Unidade | Baseline | Alerta |
|---------|-------|---------|---------|----------|--------|
| **Taxa de Abandono Preview** | Custom | Previews iniciados mas não salvos / total previews | % | < 20% | > 30% |
| **Tempo Médio de Edição** | Custom | Tempo desde abertura até salvar recipe | s | - | - |
| **Taxa de Uso de Features** | Custom | Recipes usando feature X / total recipes | % | - | - |

**Visualização:**
- Gráfico de barras (features mais usadas)
- Funnel de conversão (Criar → Preview → Salvar)

---

## 3. Estrutura do Dashboard

### 3.1 Layout Principal

```
┌─────────────────────────────────────────────────────────────┐
│  Feed Chef KPI Dashboard                                    │
├─────────────────────────────────────────────────────────────┤
│                                                              │
│  ┌──────────────┐  ┌──────────────┐  ┌──────────────┐     │
│  │ Tempo Total  │  │  Throughput  │  │  Taxa Erro   │     │
│  │   P95: 2.1s  │  │   DIET: 45/s │  │    0.5%      │     │
│  │   [Gráfico]  │  │   [Gráfico]  │  │   [Gráfico]  │     │
│  └──────────────┘  └──────────────┘  └──────────────┘     │
│                                                              │
│  ┌─────────────────────────────────────────────────────┐   │
│  │  Performance Timeline (Últimas 24h)                 │   │
│  │  [Gráfico de linha: PANTRY, DIET, KITCHEN]          │   │
│  └─────────────────────────────────────────────────────┘   │
│                                                              │
│  ┌──────────────────┐  ┌──────────────────┐               │
│  │ Taxa Filtragem   │  │ Diversidade      │               │
│  │   [Gauge]        │  │   [Bar Chart]    │               │
│  └──────────────────┘  └──────────────────┘               │
│                                                              │
│  ┌─────────────────────────────────────────────────────┐   │
│  │  Erros Recentes (Top 10)                            │   │
│  │  [Tabela]                                           │   │
│  └─────────────────────────────────────────────────────┘   │
│                                                              │
└─────────────────────────────────────────────────────────────┘
```

### 3.2 Filtros e Seletores

- **Período:** Última hora, 24h, 7 dias, 30 dias, Custom
- **Recipe ID:** Filtrar por receita específica (opcional)
- **Account ID:** Filtrar por conta (opcional)
- **Tipo de Feed:** Feed Chef vs. Algorithmic Timeline

### 3.3 Drill-Down

Ao clicar em uma métrica:
- Detalhes históricos
- Breakdown por recipe
- Timeline de eventos
- Logs relacionados

---

## 4. Fonte de Dados

### 4.1 DecisionLog (Fonte Primária)

**Localização:** `{app_files}/feed_chef_logs/`

**Estrutura:**
```json
{
  "session_id": "uuid",
  "recipe_id": "uuid",
  "timestamp": "ISO-8601",
  "reliability": {
    "errors": ["error1", "error2"],
    "fallbacks": ["fallback1"]
  },
  "stages": {
    "pantry": {
      "fetched_count": 150,
      "deduplicated_count": 142,
      "duration_ms": 2341
    },
    "diet": {
      "input_count": 142,
      "output_count": 98,
      "duration_ms": 156
    },
    "kitchen": {
      "input_count": 98,
      "output_count": 50,
      "duration_ms": 89
    }
  }
}
```

### 4.2 Métricas Custom (A Serem Adicionadas)

Algumas métricas requerem instrumentação adicional:

1. **Tempo Preview** - Adicionar timestamp no `FeedChefPreviewSheet`
2. **Tempo Carregamento Inicial** - Adicionar timestamp no `doLoadData` e `onDataLoaded`
3. **Taxa de Abandono Preview** - Rastrear eventos de preview iniciado vs. salvo
4. **Tempo Médio de Edição** - Rastrear tempo de sessão no builder
5. **Taxa de Uso de Features** - Analisar recipes salvos para contar uso de modifiers

### 4.3 Agregação de Dados

**Estratégia:**
1. Ler logs JSON do diretório `feed_chef_logs/`
2. Agregar por período (hora, dia)
3. Calcular percentis, médias, totais
4. Cachear resultados para performance

**Período de Retenção:**
- Logs brutos: 30 dias
- Agregações: 90 dias
- Métricas históricas: 1 ano

---

## 5. Alertas e Notificações

### 5.1 Alertas Críticos (Ação Imediata)

| Condição | Ação |
|----------|------|
| Taxa de Erro > 5% | Notificar time, investigar logs |
| Tempo Total P95 > 5s | Investigar gargalo |
| Taxa de Empty Feeds > 20% | Verificar filtros muito restritivos |

### 5.2 Alertas de Atenção (Monitorar)

| Condição | Ação |
|----------|------|
| Taxa de Erro > 2% | Revisar logs recentes |
| Tempo Total P95 > 3s | Verificar se é consistente |
| Taxa de Fallback > 10% | Investigar causa dos fallbacks |

### 5.3 Alertas Informativos

| Condição | Ação |
|----------|------|
| Nova feature usada > 50% recipes | Documentar tendência |
| Throughput abaixo do baseline | Monitorar tendência |

---

## 6. Implementação Técnica

### 6.1 Componentes Necessários

1. **Log Parser**
   - Ler arquivos JSON do diretório de logs
   - Parsear DecisionLog objects
   - Agregar por período

2. **Metrics Calculator**
   - Calcular métricas derivadas
   - Calcular percentis
   - Calcular tendências

3. **Dashboard UI**
   - Componentes de visualização (gráficos, tabelas)
   - Filtros e seletores
   - Drill-down

4. **Alerting System**
   - Monitorar métricas em tempo real
   - Enviar notificações quando thresholds são excedidos

### 6.2 Tecnologias Sugeridas

**Opção 1: Dashboard Interno (Android)**
- RecyclerView para listas
- MPAndroidChart para gráficos
- SharedPreferences/Room para cache

**Opção 2: Dashboard Web (Recomendado)**
- Backend: Python/Node.js para parsing de logs
- Frontend: React/Vue com Chart.js/D3.js
- API REST para servir dados agregados

**Opção 3: Integração com Ferramentas Existentes**
- Exportar logs para formato compatível com Grafana/Prometheus
- Usar ferramentas existentes de monitoring

### 6.3 Estrutura de Dados para Dashboard

```json
{
  "period": "24h",
  "timestamp": "2025-01-XX",
  "metrics": {
    "performance": {
      "total_time_ms": {
        "p50": 1500,
        "p75": 2100,
        "p95": 2800,
        "mean": 1650,
        "count": 1234
      },
      "pantry_time_ms": { ... },
      "diet_time_ms": { ... },
      "kitchen_time_ms": { ... }
    },
    "quality": {
      "filter_rate_percent": {
        "mean": 32.5,
        "min": 15.2,
        "max": 58.7
      },
      "diversity_count": {
        "mean": 6.3,
        "min": 2,
        "max": 12
      }
    },
    "reliability": {
      "error_rate_percent": 0.5,
      "fallback_rate_percent": 3.2,
      "empty_feed_rate_percent": 4.1
    }
  },
  "breakdown_by_recipe": [
    {
      "recipe_id": "uuid",
      "recipe_name": "Coffee Enthusiasts",
      "metrics": { ... }
    }
  ]
}
```

---

## 7. Métricas de Baseline (Para Medição Futura)

### 7.1 Como Medir Baseline

1. **Ambiente de Teste:**
   - Usar dataset realista de posts
   - Executar 100+ iterações de `processFeed`
   - Variar configurações de recipe

2. **Instrumentação:**
   - Adicionar timestamps precisos (System.nanoTime())
   - Registrar métricas customizadas
   - Exportar para análise

3. **Análise:**
   - Calcular percentis (P50, P75, P95)
   - Identificar outliers
   - Estabelecer thresholds conservadores

### 7.2 Valores Baseline Estimados

**NOTA:** Estes valores são estimativas baseadas na análise de código. Devem ser medidos em ambiente real.

| Métrica | Baseline Estimado | Threshold de Alerta |
|---------|-------------------|---------------------|
| Tempo Total | ~1.5s | > 3s |
| Tempo PANTRY | ~1s | > 2s |
| Tempo DIET | ~150ms | > 300ms |
| Tempo KITCHEN (sem clustering) | ~300ms | > 1s |
| Tempo KITCHEN (com clustering) | ~1.5s | > 3s |
| Throughput DIET | ~45 posts/s | < 30 posts/s |
| Throughput KITCHEN | ~25 posts/s | < 15 posts/s |
| Taxa de Filtragem | ~30% | < 10% ou > 60% |
| Taxa de Diversidade | ~6 autores | < 3 autores |
| Cache Hit Rate | ~85% | < 70% |
| Taxa de Erro | ~0.5% | > 2% |

---

## 8. Roadmap de Implementação

### Fase 1: Instrumentação Básica (Sprint 1)
- [ ] Adicionar timestamps para métricas customizadas
- [ ] Exportar DecisionLogs para formato acessível
- [ ] Criar parser básico de logs

### Fase 2: Dashboard Mínimo (Sprint 2)
- [ ] Criar UI básica com gráficos principais
- [ ] Implementar agregação de dados
- [ ] Exibir métricas principais

### Fase 3: Alertas e Drill-Down (Sprint 3)
- [ ] Implementar sistema de alertas
- [ ] Adicionar drill-down para detalhes
- [ ] Implementar filtros avançados

### Fase 4: Otimização e Refinamento (Backlog)
- [ ] Cache de agregações
- [ ] Exportação de relatórios
- [ ] Comparação de versões (antes/depois de mudanças)

---

**Documento criado em:** Janeiro 2025  
**Status:** Especificação Completa  
**Próximo passo:** Implementar Fase 1 (Instrumentação Básica)

