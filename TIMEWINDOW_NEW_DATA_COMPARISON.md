# Comparação: Nova Coleta de Dados - Timewindow Analysis
## TimeBonus 0.5 vs TimeBonus 1.5

**Data:** 13/01/2025  
**Objetivo:** Comparar a nova coleta (TimeBonus=0.5) com a coleta anterior (TimeBonus=1.5)

---

## Resumo Executivo

### Mudança Detectada: TimeBonus Reduzido

**Coleta Anterior:**
- TimeBonus: 1.5 (reduzido para janela longa)
- Mensagem: "reduzido para janela longa"

**Nova Coleta:**
- TimeBonus: 0.5 (prioriza engajamento sobre novidade)
- Mensagem: "prioriza engajamento sobre novidade"

---

## Comparação de Métricas

| Métrica | Coleta Anterior (TimeBonus=1.5) | Nova Coleta (TimeBonus=0.5) | Mudança |
|---------|----------------------------------|-------------------------------|---------|
| **Posts Analisados** | 596 posts | 286 posts | -52% |
| **Janela Configurada** | 12 horas | 12 horas | - |
| **Janela Coberta** | 6.65 horas | **1.95 horas** | **-70.7%** ⚠️ |
| **Cobertura** | 55.4% | **16.3%** | **-39.1pp** ❌ |
| **Post Mais Recente** | 0.10 h | 0.10 h | - |
| **Post Mais Antigo** | 6.75 h | **2.05 h** | **-69.6%** ❌ |
| **Média de Idade** | 0.31 h (18.6 min) | **0.17 h (10.2 min)** | **-45.2%** |
| **Mediana** | 0.20 h (12 min) | **0.10 h (6 min)** | **-50%** |

---

## Distribuição de Idade

### Coleta Anterior (TimeBonus=1.5)

| Faixa | Posts | Percentual |
|-------|-------|------------|
| **< 30min** | 530 | 88.9% |
| **30min-1h** | 44 | 7.4% |
| **1-2h** | 16 | 2.7% |
| **2-6h** | 5 | 0.8% |
| **6-12h** | 1 | 0.2% |
| **Total** | 596 | 100% |

### Nova Coleta (TimeBonus=0.5)

| Faixa | Posts | Percentual |
|-------|-------|------------|
| **< 30min** | 270 | **94.4%** ⚠️ |
| **30min-1h** | 9 | 3.1% |
| **1-2h** | 6 | 2.1% |
| **2-6h** | 1 | 0.3% |
| **6-12h** | 0 | **0.0%** ❌ |
| **Total** | 286 | 100% |

### Comparação de Distribuição

| Faixa | Anterior | Nova | Mudança |
|-------|----------|------|---------|
| **< 30min** | 88.9% | **94.4%** | **+5.5pp** ⚠️ |
| **30min-1h** | 7.4% | 3.1% | -4.3pp |
| **1-2h** | 2.7% | 2.1% | -0.6pp |
| **2-6h** | 0.8% | 0.3% | -0.5pp |
| **6-12h** | 0.2% | **0.0%** | **-0.2pp** ❌ |

---

## Extended Fetch

### Coleta Anterior

```
Extended fetch (API) completed: 1338 posts in 34 pages, scope=federated, hours=12, reachedCutoff=true
```

### Nova Coleta

```
Extended fetch (API) completed: 377 posts in 10 pages, scope=federated, hours=12, reachedCutoff=true
```

**Observação:** A nova coleta buscou menos posts (377 vs 1338), o que pode explicar parcialmente a diferença. No entanto, mesmo considerando o volume menor, a janela temporal coberta diminuiu drasticamente.

---

## Análise dos Resultados

### ⚠️ Problemas Identificados na Nova Coleta

1. **Janela Temporal Piorou Significativamente**
   - De 6.65h (55.4%) para 1.95h (16.3%)
   - **Redução de 70.7% na janela coberta**
   - Cobertura caiu de 55.4% para 16.3% (39.1 pontos percentuais)

2. **Distribuição Mais Concentrada**
   - Posts < 30min aumentaram de 88.9% para **94.4%**
   - Nenhum post de 6-12h aparece (antes havia 1 post = 0.2%)

3. **Post Mais Antigo Muito Mais Recente**
   - De 6.75h para **2.05h** (redução de 69.6%)
   - Isso indica que posts mais antigos não estão competindo

4. **Volume de Posts Menor**
   - 286 posts vs 596 posts (redução de 52%)
   - Isso pode ser devido a:
     - Menos atividade na timeline
     - Extended Fetch buscando menos posts (377 vs 1338)
     - Filtros mais restritivos

### 🤔 Possíveis Explicações

1. **TimeBonus Muito Baixo (0.5)**
   - TimeBonus de 0.5 pode ser insuficiente para ajudar posts sem engajamento
   - Posts antigos com engajamento moderado podem não conseguir competir
   - Posts recentes sem engajamento também podem ter scores muito baixos

2. **Volume Menor de Dados**
   - Extended Fetch buscou menos posts (377 vs 1338)
   - Isso limita o pool de posts disponíveis para ranking
   - Menos posts = menos diversidade temporal

3. **Fatores Externos**
   - Menor atividade na timeline no momento da coleta
   - Menos posts disponíveis na API
   - Diferenças na disponibilidade de conteúdo

---

## Conclusões

### ❌ TimeBonus 0.5 Piorou a Janela Temporal

A redução do TimeBonus de 1.5 para 0.5 **não melhorou a janela temporal**. Na verdade, **piorou significativamente**:

- Janela coberta: **-70.7%** (de 6.65h para 1.95h)
- Cobertura: **-39.1pp** (de 55.4% para 16.3%)
- Posts < 30min: **+5.5pp** (de 88.9% para 94.4%)
- Posts 6-12h: **0 posts** (antes havia 1 post)

### ⚠️ TimeBonus Muito Baixo Pode Ser Problemático

TimeBonus de 0.5 pode ser **muito baixo** para o propósito:
- Não ajuda posts recentes sem engajamento suficiente
- Posts antigos com engajamento moderado também não conseguem competir
- Resultado: apenas posts muito recentes com engajamento aparecem

### 📊 Recomendações

1. **Reverter ou Ajustar TimeBonus**
   - TimeBonus 0.5 piorou a situação
   - Considerar voltar para 1.5 ou testar valores intermediários (0.8, 1.0)
   - TimeBonus muito baixo não resolve o problema da janela temporal

2. **Investigar Volume de Posts**
   - Verificar por que Extended Fetch buscou menos posts (377 vs 1338)
   - Isso pode ser um fator importante na redução da janela temporal

3. **Testar Freshness Modifier (Smart Decay)**
   - A solução para melhorar a janela temporal pode não ser reduzir TimeBonus
   - Considerar ativar/ajustar Freshness Modifier (Smart Decay)
   - Isso penaliza posts recentes proporcionalmente, permitindo que posts antigos competam

4. **Coletar Mais Dados**
   - Coletar dados em diferentes horários
   - Comparar com coletas anteriores para verificar consistência
   - Considerar fatores externos (atividade da timeline, disponibilidade de conteúdo)

---

## Dados Técnicos

**Coleta Anterior:**
- Arquivo: `timewindow_complete_analysis.log`
- Posts: 596
- TimeBonus: 1.5
- Data: 13/01/2025, ~10:44-10:53

**Nova Coleta:**
- Arquivo: `timewindow_new_data.log`
- Posts: 286
- TimeBonus: 0.5
- Data: 13/01/2025, ~11:06-11:11

---

## Status

❌ **NOVA COLETA: PIOR PERFORMANCE**

A redução do TimeBonus de 1.5 para 0.5 **não melhorou a janela temporal** e, na verdade, **piorou significativamente** a cobertura temporal dos posts retornados.
