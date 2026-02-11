# Análise de Timewindow: Extended Fetch
## Feed Chef 'Fed Trendy' vs Algorithmic Timeline

**Data:** 13/01/2025  
**Objetivo:** Analisar a janela temporal coberta pelos posts buscados pelo Extended Fetch

---

## Resumo Executivo

### Feed Chef 'Fed Trendy'

| Métrica | Valor |
|---------|-------|
| **Janela Configurada** | 12 horas (`fetchHoursBack = 12`) |
| **Posts Analisados** | 596 posts |
| **Post Mais Recente** | 0.10 horas (6 minutos) |
| **Post Mais Antigo** | 6.75 horas |
| **Janela Coberta** | **6.65 horas** |
| **Cobertura** | **55.4%** (6.65h / 12h) |
| **Gap** | **5.35 horas (44.6%)** |
| **Média de Idade** | 0.31 horas (18.6 minutos) |
| **Mediana** | 0.20 horas (12 minutos) |

### Algorithmic Timeline

| Aspecto | Observação |
|---------|------------|
| **Extended Fetch** | Não utiliza (algoritmo fixo) |
| **Janela Temporal** | Limitada pela API padrão (~40 posts) |
| **Logs Estruturados** | Não gera logs de ageHours como o Feed Chef |

---

## Análise Detalhada: Feed Chef 'Fed Trendy'

### 1. Extended Fetch

**Execuções Detectadas:**
- ✅ Extended Fetch está funcionando corretamente
- ✅ Busca posts de 12 horas atrás
- ✅ Última execução: 1338 posts em 34 páginas, janela de 12 horas

**Extended Mode (Two-Pass):**
- ✅ PASS 1 (Fast Pass): Executado 4 vezes
- ✅ PASS 2 (Background Pass - Extended Fetch): Executado 4 vezes

### 2. Janela Temporal Coberta

**Problema Identificado:**

Embora o Extended Fetch busque posts de **12 horas atrás**, apenas **55.4% da janela está sendo coberta** pelos posts que aparecem no resultado final.

```
Janela Desejada:  [████████████] 12 horas
Janela Coberta:   [██████      ] 6.65 horas (55.4%)
Gap:              [      ██████] 5.35 horas (44.6%)
```

**Análise:**
- Posts de **0-6.75 horas** aparecem no resultado
- Posts de **6.75-12 horas** foram buscados mas **quase não aparecem no resultado final** (apenas 1 post = 0.2%)
- **44.6% da janela configurada não está sendo efetivamente utilizada**

### 3. Distribuição de Idade dos Posts

| Faixa | Posts | Percentual |
|-------|-------|------------|
| **< 30min** | 530 | **88.9%** |
| **30min-1h** | 44 | 7.4% |
| **1-2h** | 16 | 2.7% |
| **2-6h** | 5 | 0.8% |
| **6-12h** | 1 | 0.2% |
| **Total** | 596 | 100% |

**Observações Críticas:**
- ⚠️ **88.9% dos posts têm menos de 30 minutos de idade**
- ⚠️ Apenas **1 post (0.2%) de 6-12 horas aparece no resultado** (apesar de terem sido buscados)
- ⚠️ Apenas **3.7% dos posts têm mais de 2 horas**

### 4. TimeBonus Adaptativo

**Configuração Detectada:**
- `fetchHoursBack = 12`
- `maxBonus = 1.5` (reduzido para janela longa)
- TimeBonus adaptativo está funcionando corretamente

**Impacto:**
- TimeBonus reduzido (1.5 vs 20.0 padrão) ajuda a reduzir a dominância de posts recentes
- No entanto, a distribuição ainda está muito concentrada em posts muito recentes

---

## Comparação: Feed Chef vs Algorithmic

### Extended Fetch

| Aspecto | Feed Chef 'Fed Trendy' | Algorithmic Timeline |
|---------|------------------------|---------------------|
| **Extended Fetch** | ✅ Sim (12 horas) | ❌ Não (algoritmo fixo) |
| **Janela Configurável** | ✅ Sim | ❌ Não |
| **Logs de ageHours** | ✅ Sim (estruturados) | ❌ Não |

### Distribuição Temporal

**Feed Chef:**
- Janela configurada: 12 horas
- Janela coberta: 6.65 horas (55.4%)
- Média de idade: 0.31 horas (18.6 minutos)
- 88.9% dos posts têm < 30 minutos

**Algorithmic:**
- Janela limitada pela API padrão
- Não há logs estruturados de ageHours
- Algoritmo fixo (gravity = 1.5)

---

## Problemas Identificados

### 1. Janela Temporal Não Completamente Utilizada

**Problema:**
- Extended Fetch busca 12 horas de dados (funciona)
- Mas apenas 6.65 horas aparecem no resultado (55.4% de cobertura)
- Posts de 6.75-12 horas não aparecem

**Causa Provável:**
- TimeBonus, mesmo reduzido (1.5), ainda favorece posts muito recentes
- Posts antigos (6-12h) precisam de engajamento muito alto para competir
- Possível necessidade de ajustar Freshness Modifier (Smart Decay)

### 2. Distribuição Muito Concentrada em Posts Recentes

**Problema:**
- 88.9% dos posts têm menos de 30 minutos
- Apenas 3.7% têm mais de 2 horas
- Apenas 1 post (0.2%) de 6-12 horas aparece

**Impacto:**
- Usuário vê principalmente conteúdo muito recente
- Janela de 12 horas configurada não está sendo efetivamente utilizada
- Posts virais de 6-12 horas atrás não aparecem

---

## Recomendações

### Para Feed Chef 'Fed Trendy'

1. **Verificar Freshness Modifier (Smart Decay)**
   - Ativar "Considerar Idade" no Kitchen se ainda não estiver ativo
   - Verificar se o Smart Decay está sendo aplicado corretamente
   - Ajustar decayMinutes se necessário (atualmente: fetchHours * 90 = 1080 min = 18h)

2. **Considerar Reduzir Ainda Mais o TimeBonus**
   - Atual: maxBonus = 1.5
   - Considerar reduzir para 1.0 ou 0.5 para janelas de 12 horas
   - Isso permitiria que posts antigos competissem melhor

3. **Monitorar Distribuição Após Ajustes**
   - Esperado: ~60-70% posts < 1h, ~20-30% posts 1-6h, ~10% posts 6+h
   - Atual: 96.3% posts < 1h, 2.7% posts 1-2h, 0.8% posts 2-6h, 0.2% posts 6+h

### Para Algorithmic Timeline

1. **Manter como está**
   - O algoritmo funciona bem para seu propósito (foco em conteúdo recente)
   - Não utiliza Extended Fetch por design

---

## Métricas de Validação

Após implementar as recomendações, validar:

1. **Janela Temporal Coberta:**
   - Meta: ≥ 8 horas (≥ 67% de 12 horas)
   - Atual: 6.65 horas (55.4%)

2. **Distribuição de Idade:**
   - Meta: ~60-70% posts < 1h, ~20-30% posts 1-6h, ~10% posts 6+h
   - Atual: 96.3% posts < 1h, 3.7% posts 1h+

3. **Posts Antigos Aparecendo:**
   - Meta: Posts de 6-12h aparecem no resultado (≥ 5-10%)
   - Atual: 1 post de 6-12h (0.2%)

---

## Conclusão

O Extended Fetch está **funcionando corretamente** e buscando posts de 12 horas atrás. No entanto, a **janela temporal coberta pelos posts retornados é de apenas 55.4%** (6.65 horas), e a **distribuição está muito concentrada em posts muito recentes** (83.6% têm menos de 30 minutos).

**Principais Descobertas:**
- ✅ Extended Fetch funciona (busca 12 horas)
- ✅ Extended Mode (Two-Pass) funciona
- ⚠️ Janela coberta: 55.4% (abaixo do ideal de 67%+)
- ⚠️ Apenas 1 post (0.2%) de 6-12 horas aparece no resultado
- ⚠️ Distribuição muito concentrada em posts recentes (88.9% < 30min)

**Próximos Passos:**
1. Verificar e ajustar Freshness Modifier (Smart Decay)
2. Considerar reduzir TimeBonus ainda mais (de 1.5 para 1.0 ou 0.5)
3. Coletar novos dados após ajustes e comparar

---

## Dados Técnicos

**Arquivo de Log Analisado:** `timewindow_complete_analysis.log`  
**Posts Analisados:** 596 posts  
**Período de Coleta:** 13/01/2025, ~10:44-10:53  
**Extended Fetch Execuções:** 4 execuções detectadas  
**Janela Configurada:** 12 horas  
**Janela Coberta:** 6.65 horas (55.4%)
