# Resumo: Análise de Janela Temporal - Recipe "Fed Trendy"

## Descoberta Crítica

**Problema:** Mesmo com Extended fetch buscando 12 horas de dados, apenas **16.7% da janela temporal está sendo coberta** pelos posts retornados.

## Dados Coletados

### Janela Temporal

| Métrica | Valor |
|---------|-------|
| **Janela Configurada** | 12 horas (`fetchHoursBack = 12`) |
| **Janela Coberta** | 2.00 horas |
| **Cobertura** | **16.7%** |
| **Gap** | **10.00 horas (83.3%)** |

### Distribuição dos Posts Retornados (160 posts)

```
< 30 minutos:  147 posts (91.9%)
1h - 2h:       10 posts (6.2%)
2h - 6h:       3 posts (1.9%)
6h - 12h:      0 posts (0.0%)
```

### Estatísticas

- **Post mais recente:** 0.00 horas (recém-publicado)
- **Post mais antigo:** 2.00 horas
- **Média de idade:** 0.10 horas (6 minutos!)
- **Mediana:** 0.00 horas

## Comparação Visual

```
Janela Desejada:  [████████████] 12 horas
Janela Coberta:   [██          ] 2 horas (16.7%)
Gap:              [            ] 10 horas (83.3%)
```

## Análise

### O Que Está Funcionando

1. ✅ **Extended Fetch:** Busca corretamente 12 horas (600 posts)
2. ✅ **Pass 2 Extended Count:** Retorna 160 itens (correção funcionando)
3. ✅ **Processamento:** 331 posts processados após deduplicação

### O Que Não Está Funcionando

1. ❌ **Cobertura Temporal:** Apenas 2h de 12h (16.7%)
2. ❌ **Posts Antigos:** Posts de 2-12h não aparecem
3. ❌ **Distribuição:** 91.9% dos posts têm menos de 30 minutos

### Causa Raiz

**TimeBonus Domina a Ordenação:**

- Posts recentes (0.1h): timeBonus = 18.18 → baseScore ≈ 18.08
- Posts antigos (6h): timeBonus = 2.86 → baseScore ≈ 9.09 (mesmo com engajamento)
- Posts antigos (10h): timeBonus = 1.82 → baseScore ≈ 6.36 (mesmo com 30 pontos de engajamento)

**Resultado:** Posts antigos, mesmo com engajamento alto, ficam fora do top 160 porque posts recentes sem engajamento têm scores similares ou maiores.

## Impacto

### Para o Usuário

- ❌ **Não vê posts virais de 6-12h atrás**
- ❌ **Janela de 12h configurada não é utilizada**
- ❌ **Feed parece "muito recente" mesmo com extended mode**

### Para o Sistema

- ✅ Extended fetch funciona (busca 12h)
- ✅ Pass 2 funciona (retorna 160 itens)
- ❌ **Mas ordenação por score não permite posts antigos competirem**

## Solução: Ativar Freshness Modifier

### Por Que É Crítico

**Sem Freshness:**
- Janela coberta: 2h (16.7%)
- Posts 6-12h: 0% (nunca aparecem)

**Com Freshness (Smart Decay):**
- Janela coberta esperada: 8-12h (67-100%)
- Posts 6-12h: 5-10% (aparecem com engajamento)

### Como Ativar

1. Abrir FeedChefBuilder
2. Selecionar recipe "Fed Trendy"
3. Tab "Kitchen" → Ativar toggle "Considerar Idade"
4. Salvar recipe

**Resultado Esperado:**
- Smart Decay: 1080 minutos (18h) para janela de 12h
- Posts recentes são penalizados proporcionalmente
- Posts antigos mantêm scores mais competitivos
- Janela temporal coberta aumenta para 8-12h

## Métricas de Validação Futura

Após ativar Freshness Modifier:

1. **Janela Temporal Coberta:**
   - Esperado: 8-12 horas
   - Medir: ageHours máximo - ageHours mínimo

2. **Distribuição de Idade:**
   - Esperado: ~60-70% posts < 1h, ~20-30% posts 1-6h, ~10% posts 6+h
   - Medir: Percentual de posts em cada faixa

3. **Posts Antigos Aparecendo:**
   - Esperado: Posts de 6-12h aparecem no resultado
   - Medir: Quantidade de posts com ageHours > 6

## Conclusão

A correção do **Gargalo Artificial no Pass 2** foi bem-sucedida (volume aumentou 4x), mas revelou um problema mais profundo: **a ordenação por score não permite que posts antigos competam**, resultando em apenas 16.7% de cobertura da janela temporal desejada.

**A ativação do Freshness Modifier é crítica e urgente** para resolver este problema e permitir que a janela de 12 horas seja realmente utilizada.
