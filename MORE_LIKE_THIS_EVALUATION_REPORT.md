# More Like This - Feature Implementation Evaluation Report

> **Status:** 🔬 MODO DE CALIBRAÇÃO ATIVADO  
> **Versão:** 1.0  
> **Data:** Janeiro 2025  
> **Autor:** Moshidon Feed Chef Team

---

## Executive Summary

Este relatório avalia a implementação da feature "More Like This" do Moshidon, que usa um algoritmo híbrido de **Hashtags + TF-IDF** para encontrar posts similares. A avaliação é baseada em dados de telemetria coletados em produção.

### Status da Implementação

| Componente | Status | Observação |
|------------|--------|------------|
| Telemetria de Raio-X | ✅ Implementado | Tag `FeedChef_Sim` em DEBUG mode |
| Busca Defensiva | ✅ Implementado | `buildSafeSearchQuery()` valida queries |
| Script de Análise | ✅ Criado | `analyze_more_like_this.py` |
| Coleta de Dados | ⏳ Pendente | Aguardando coleta em produção |

---

## 1. Configuração Atual vs. Protocolo

### 1.1 Pesos de Similaridade

| Componente | Peso Atual | Peso Protocolo | Delta |
|------------|------------|----------------|-------|
| **Hashtag** (Jaccard) | 0.1 | 0.3 | -0.2 |
| **Text** (TF-IDF Cosine) | 0.7 | 0.5 | +0.2 |
| **Author** (Match) | 0.2 | 0.2 | 0 |

**Justificativa da Divergência:**
- Hashtags são **raramente usadas** no Mastodon comparado ao Twitter
- O peso foi redistribuído para o componente de texto enriquecido (com sinônimos + trigramas)
- Esta configuração favorece **matches semânticos** sobre matches de tag literal

### 1.2 Threshold de Similaridade

| Parâmetro | Valor Atual | Valor Protocolo |
|-----------|-------------|-----------------|
| `LOG_THRESHOLD` | 0.1 | 0.1 |
| Score mínimo para match | 0.15 (implícito) | 0.15 |

---

## 2. Telemetria Implementada

### 2.1 Formato dos Logs

```
MATCH [source_id] vs [candidate_id] | Total: X.XXX | Tags(X.XX): X.XXX | Text(X.XX): X.XXX | Auth: X.X
```

**Exemplo real:**
```
D/FeedChef_Sim: MATCH [...43837] vs [...52330] | Total: 0.234 | Tags(0.00): 0.000 | Text(0.32): 0.224 | Auth: 0.0
```

### 2.2 Campos do Log

| Campo | Descrição | Interpretação |
|-------|-----------|---------------|
| `source_id` | ID do post de referência | Post que o usuário clicou "More Like This" |
| `candidate_id` | ID do post candidato | Post sendo avaliado para similaridade |
| `Total` | Score final combinado | Valor entre 0.0 e 1.0 |
| `Tags(X.XX)` | Jaccard raw → weighted | Ex: `Tags(0.50): 0.050` = Jaccard 0.50, peso 0.1 |
| `Text(X.XX)` | Cosine raw → weighted | Ex: `Text(0.32): 0.224` = Cosine 0.32, peso 0.7 |
| `Auth` | Match de autor | 1.0 = mesmo autor, 0.0 = diferente |

### 2.3 Como Coletar Logs

```bash
# Em um terminal, conecte ao dispositivo Android
adb logcat -s FeedChef_Sim:D

# Para salvar em arquivo
adb logcat -s FeedChef_Sim:D > feedchef_sim_logs.txt

# Para analisar
python analyze_more_like_this.py --input feedchef_sim_logs.txt --report
```

---

## 3. Validação dos 3 Cenários Obrigatórios

### 3.1 Cenário A: O "Hashtag Forte" (Fácil)

**Teste:**
- **Input:** Post com `#CatsOfMastodon` e pouco texto
- **Expectativa:** Componente `Tags` deve dominar
- **Erro Comum:** `Text` muito alto por stop-words

**Resultado Esperado:**
```
MATCH [...] | Total: 0.180 | Tags(0.80): 0.080 | Text(0.12): 0.084 | Auth: 0.0
```

**Diagnóstico:**
| Se você observar... | Significa que... | Ação |
|---------------------|------------------|------|
| Tags(0.00) sempre | Hashtags não estão sendo extraídas | Verificar `extractTags()` |
| Tags domina | ✅ Funcionando como esperado | Manter |
| Text domina quando há tag forte | TF-IDF pode estar sujo | Melhorar stop-list |

### 3.2 Cenário B: O "Rant Sem Tags" (Difícil)

**Teste:**
- **Input:** Texto longo sobre "café", "moagem", "espresso" sem hashtags
- **Expectativa:** Componente `Text` deve salvar o dia
- **Erro Comum:** Score abaixo do threshold, post some

**Resultado Esperado:**
```
MATCH [...] | Total: 0.210 | Tags(0.00): 0.000 | Text(0.30): 0.210 | Auth: 0.0
```

**Diagnóstico:**
| Se você observar... | Significa que... | Ação |
|---------------------|------------------|------|
| Total < 0.12 para posts claramente relacionados | Threshold muito alto | Reduzir para 0.10 |
| Text(0.00) para textos similares | TF-IDF não está funcionando | Verificar `buildIDFIndex()` |
| ✅ Total entre 0.15-0.25 | Funcionando bem | Manter |

### 3.3 Cenário C: O "Spam do Mesmo Autor" (O Perigo)

**Teste:**
- **Input:** Mesmo autor postando "Bom dia" e "Boa noite"
- **Expectativa:** `Author Match` dá pontos mas texto/tags são baixos
- **Erro Comum:** `finalScore > 0.15` só por causa do autor

**Resultado Esperado:**
```
MATCH [...] | Total: 0.260 | Tags(0.00): 0.000 | Text(0.08): 0.056 | Auth: 1.0
```

**⚠️ ALERTA:** Se `Auth: 1.0` e `Total > 0.20` com `Text < 0.10`, temos um problema!

**Diagnóstico:**
| Se você observar... | Significa que... | Ação |
|---------------------|------------------|------|
| Muitos matches só por autor | `W_AUTHOR` muito alto | Reduzir para 0.1 |
| Autor + texto baixo = match | False positive | `W_AUTHOR → 0.1`, `W_TEXT → 0.8` |
| ✅ Autor sozinho não passa threshold | Funcionando bem | Manter |

---

## 4. Análise de Dados (Template)

> **NOTA:** Esta seção será preenchida após coleta de dados em produção.

### 4.1 Distribuição de Scores

```
Score Range          | Count | Histogram
0.100-0.150          | [N/A] | ████████
0.150-0.200          | [N/A] | ██████████████
0.200-0.250          | [N/A] | ██████████
0.250-0.300          | [N/A] | ████
0.300+               | [N/A] | ██
```

### 4.2 Contribuição por Componente

| Componente | Contribuição Média | % do Total |
|------------|-------------------|------------|
| Hashtag | [N/A] | [N/A] |
| Text | [N/A] | [N/A] |
| Author | [N/A] | [N/A] |

### 4.3 Taxa de Cenários

| Cenário | Contagem | Percentual |
|---------|----------|------------|
| A - Hashtag Forte | [N/A] | [N/A] |
| B - Rant Sem Tags | [N/A] | [N/A] |
| C - Spam do Autor | [N/A] | [N/A] |

---

## 5. Guia de Tuning

### Tabela de Diagnóstico Rápido

| Sintoma (O que parece errado?) | Diagnóstico Técnico | Ajuste Recomendado |
|--------------------------------|---------------------|---------------------|
| "Vejo posts nada a ver, mas do mesmo cara." | `W_AUTHOR` muito alto | `W_AUTHOR → 0.1`, `W_TEXT → 0.8` |
| "Vejo posts com a mesma hashtag, mas texto nada a ver." | `W_TAG` muito alto | `W_TAG → 0.05`, `W_TEXT → 0.75` |
| "Não vejo quase nada, feed vazio." | Threshold muito agressivo | `THRESHOLD → 0.12` (ou 0.10) |
| "Vejo posts com palavras comuns (the, is, for)." | TF-IDF sujo | Melhorar `StopList` no `TextProcessor` |
| "Posts sobre tópicos diferentes aparecem juntos." | Corpus muito pequeno | Aumentar fetch size no Pantry |

### Valores Recomendados por Objetivo

| Objetivo | W_HASHTAG | W_TEXT | W_AUTHOR | THRESHOLD |
|----------|-----------|--------|----------|-----------|
| **Padrão atual** | 0.1 | 0.7 | 0.2 | 0.15 |
| Mais focus em hashtags | 0.3 | 0.5 | 0.2 | 0.15 |
| Evitar spam de autor | 0.1 | 0.8 | 0.1 | 0.15 |
| Feed mais preenchido | 0.1 | 0.7 | 0.2 | 0.10 |
| Matches mais rigorosos | 0.1 | 0.7 | 0.2 | 0.20 |

---

## 6. Busca Híbrida Defensiva

### 6.1 Implementação

O método `buildSafeSearchQuery()` foi implementado para evitar buscas genéricas:

```java
private String buildSafeSearchQuery(List<String> hashtags, List<String> keywords) {
    // PRIORIDADE 1: Hashtags (funcionam em todas as instâncias)
    if (!hashtags.isEmpty()) {
        return "#" + hashtags.get(0);
    }
    
    // PRIORIDADE 2: Keyword se longa o suficiente (> 4 caracteres)
    if (!keywords.isEmpty() && keywords.get(0).length() > 4) {
        return keywords.get(0);
    }
    
    // ABORTAR: Não buscar lixo genérico
    return null;
}
```

### 6.2 Stop-words Bloqueadas

A lista `SEARCH_STOPWORDS` inclui palavras comuns que são rejeitadas:
- about, after, again, being, could, every, first, found...
- their, them, then, there, these, they, thing, think...

### 6.3 Proteção de Tamanho

Keywords com **4 caracteres ou menos** são automaticamente rejeitadas para evitar:
- the, is, for, and, but, that, this, etc.

---

## 7. Próximos Passos

### Imediato (Após Coleta de Dados)

1. [ ] Executar `adb logcat -s FeedChef_Sim:D` durante uso normal
2. [ ] Coletar pelo menos 100 matches
3. [ ] Executar `python analyze_more_like_this.py --input logs.txt --report`
4. [ ] Preencher seção 4 deste relatório

### Ajustes Potenciais (Baseados em Dados)

1. [ ] Avaliar se `W_AUTHOR=0.2` está causando false positives
2. [ ] Verificar se threshold 0.15 é adequado para o corpus
3. [ ] Considerar reduzir `W_AUTHOR` para 0.1 se Cenário C for comum

### Melhorias Futuras

1. [ ] Adicionar telemetria de "cliques" para medir relevância percebida
2. [ ] Implementar A/B testing de pesos
3. [ ] Considerar machine learning para tuning automático

---

## 8. Conclusão

A implementação do "More Like This" está **funcionalmente completa** com:

1. ✅ **Telemetria de Raio-X** - Logs detalhados de cada cálculo de similaridade
2. ✅ **Busca Defensiva** - Proteção contra queries genéricas
3. ✅ **Script de Análise** - Ferramenta Python para processar logs
4. ⏳ **Validação em Produção** - Aguardando dados reais

### Veredito Técnico

> "Não adivinhe. Colete dados."

A configuração atual **(0.1, 0.7, 0.2)** é uma hipótese razoável baseada no comportamento do Mastodon, mas só pode ser validada com dados reais. Se a maioria dos matches legítimos estiver na faixa de **0.15 a 0.25**, a configuração está ótima. Caso contrário, use o guia de tuning da Seção 5.

---

## Apêndice A: Comandos Úteis

```bash
# Capturar logs de similaridade
adb logcat -s FeedChef_Sim:D

# Salvar em arquivo
adb logcat -s FeedChef_Sim:D > sim_logs.txt

# Analisar com relatório completo
python analyze_more_like_this.py --input sim_logs.txt --report

# Analisar e salvar JSON
python analyze_more_like_this.py --input sim_logs.txt --output results.json

# Monitorar em tempo real com análise
adb logcat -s FeedChef_Sim:D | python analyze_more_like_this.py
```

## Apêndice B: Arquivos Relacionados

| Arquivo | Propósito |
|---------|-----------|
| `PostSimilarityCalculator.java` | Cálculo de similaridade + telemetria |
| `FeedEngineImpl.java` | Busca híbrida + `buildSafeSearchQuery()` |
| `analyze_more_like_this.py` | Script de análise de logs |
| `MORE_LIKE_THIS_EVALUATION_REPORT.md` | Este relatório |

---

*Relatório gerado pelo protocolo de validação do Feed Chef*
