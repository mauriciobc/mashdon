# Análise: Janela Temporal Coberta vs. Janela Desejada

## Resumo Executivo

**Janela Configurada:** 12 horas (`fetchHoursBack = 12`)  
**Janela Coberta pelos Posts Retornados:** **Apenas ~2 horas** (maioria dos posts)  
**Gap:** **~10 horas não cobertas** (83% da janela desejada está ausente)

**Problema Crítico:** Mesmo buscando 12 horas de dados (600 posts), apenas posts de 0-2h aparecem no resultado final. Posts de 2-12h foram processados mas não conseguem competir devido ao TimeBonus dominante.

## Análise Detalhada

### 1. Janela Temporal dos Posts Retornados

**Dados Coletados (160 posts retornados):**

```
Post mais recente: 0.00 horas (recém-publicado)
Post mais antigo:  2.00 horas
Janela coberta:    2.00 horas
```

**Estatísticas:**
- Mínimo: 0.00 horas
- Máximo: 2.00 horas
- Média: 0.10 horas (6 minutos!)
- Mediana: 0.00 horas

**Percentis:**
- P0 (min): 0.00 horas
- P25: 0.00 horas
- P50 (mediana): 0.00 horas
- P75: 0.00 horas
- P100 (max): 2.00 horas

### 2. Comparação: Desejado vs. Real

| Métrica | Desejado | Real | Gap |
|---------|----------|------|-----|
| **Janela Temporal** | 12 horas | 2 horas | **-10 horas (-83%)** |
| **Posts Buscados** | 12 horas | 12 horas | ✅ OK |
| **Posts Retornados** | Esperado: posts de 0-12h | Real: posts de 0-2h | ❌ **Falha** |

### 3. Extended Fetch vs. Resultado Final

**Extended Fetch:**
```
Extended fetch (API) completed: 600 posts in 15 pages, scope=federated, hours=12
```

**Análise:**
- ✅ Extended fetch **funcionou corretamente**
- ✅ Buscou posts de **12 horas atrás**
- ✅ Encontrou **600 posts** (máximo configurado)
- ✅ Processou **331 posts** após deduplicação

**Resultado Final:**
- ❌ Apenas posts de **0-2 horas** aparecem no resultado
- ❌ Posts de **2-12 horas** foram processados mas não aparecem
- ❌ **83% da janela temporal está ausente**

### 4. Por Que Isso Acontece?

**Causa Raiz:** TimeBonus domina a ordenação

**Cálculo de Score:**

**Post Recente (0.1h) sem Engajamento:**
```
timeBonus = 20.0 / (1.0 + 0.1) = 18.18
baseScore ≈ 18.08
```

**Post Antigo (6h) com Engajamento Moderado:**
```
timeBonus = 20.0 / (1.0 + 6.0) = 2.86
baseScore ≈ 9.09
```

**Post Antigo (10h) com Engajamento Alto:**
```
timeBonus = 20.0 / (1.0 + 10.0) = 1.82
baseScore ≈ 6.36 (mesmo com 20 pontos de engajamento)
```

**Resultado:** Posts de 2-12h, mesmo com engajamento alto, têm scores muito baixos e ficam fora do top 160.

### 5. Distribuição Detalhada

**Últimos 160 posts retornados:**

```
< 30 minutos:  147 posts (91.9%)
30min - 1h:    0 posts (0.0%)
1h - 2h:       10 posts (6.2%)
2h+:           3 posts (1.9%)
```

**Conclusão:** 
- A esmagadora maioria dos posts (91.9%) tem menos de 30 minutos de idade
- Apenas 3 posts (1.9%) têm mais de 2 horas
- A janela de 12 horas está praticamente não utilizada

## Impacto

### Problema Crítico Identificado

**Mesmo com as correções implementadas:**
1. ✅ Extended fetch busca 12 horas (funciona)
2. ✅ Pass 2 retorna 160 itens (funciona)
3. ❌ **Mas apenas posts de 0-2h aparecem** (problema)

**Isso significa:**
- Posts virais de 6-12h atrás **nunca aparecem**
- A janela de 12h configurada **não está sendo utilizada**
- O usuário vê apenas conteúdo muito recente

### Por Que Freshness Modifier É Crítico

Sem freshness modifier:
- Posts recentes têm timeBonus alto (~18)
- Posts antigos têm timeBonus baixo (~2-3)
- Mesmo com engajamento alto, posts antigos não competem

Com freshness modifier (Smart Decay):
- Posts recentes são penalizados proporcionalmente
- Posts antigos mantêm scores mais competitivos
- Janela temporal de 12h pode ser coberta

## Recomendação Urgente

### Ação Imediata: Ativar Freshness Modifier

**Por que é crítico:**
- Sem freshness: janela coberta = 2h (17% do desejado)
- Com freshness: janela coberta esperada = 8-12h (67-100% do desejado)

**Passos:**
1. Abrir FeedChefBuilder
2. Selecionar recipe "Fed Trendy"
3. Tab "Kitchen" → Ativar "Considerar Idade"
4. Salvar

**Resultado Esperado:**
- Smart Decay: 1080 minutos (18h) para janela de 12h
- Posts de 2-12h terão scores mais competitivos
- Janela temporal coberta deve aumentar para 8-12h

## Métricas de Validação Futura

Após ativar Freshness Modifier:

1. **Janela Temporal Coberta:**
   - Esperado: 8-12 horas
   - Medir: ageHours máximo - ageHours mínimo

2. **Distribuição de Idade:**
   - Esperado: ~60-70% posts < 1h, ~20-30% posts 1-6h, ~10% posts 6+h
   - Medir: percentual de posts em cada faixa

3. **Posts Antigos Aparecendo:**
   - Esperado: Posts de 6-12h aparecem no resultado
   - Medir: Quantidade de posts com ageHours > 6
