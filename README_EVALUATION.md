# 📊 Avaliação de Receitas do Feed Chef

Este guia explica como usar o script `evaluate_recipes.py` para avaliar, comparar e gerar métricas das receitas do Feed Chef.

## 🎯 O que o script faz?

O script analisa receitas do Feed Chef e gera métricas detalhadas sobre:

1. **📦 Pantry (Fonte de Dados)**
   - Complexidade da busca
   - Número de chamadas API estimadas
   - Cobertura (local, global, hashtags)

2. **🥗 Diet (Filtros)**
   - Severidade dos filtros
   - Taxa de filtragem estimada
   - Foco em acessibilidade

3. **🍳 Kitchen (Processamento)**
   - Agressividade do algoritmo
   - Tipo de ordenação
   - Modificadores aplicados (heat, freshness, connection)

4. **⭐ Score Geral**
   - Score composto (0-1)
   - Componentes individuais
   - Comparação entre receitas

## 🚀 Como Usar

### Avaliar uma receita do emulador

```bash
# Avalia todas as receitas de uma conta
python3 evaluate_recipes.py <account_id>

# Exemplo
python3 evaluate_recipes.py ursal.zone_106461974410609533
```

### Comparar múltiplas receitas

```bash
# Compara todas as receitas de uma conta
python3 evaluate_recipes.py <account_id> --compare

# Com métricas detalhadas
python3 evaluate_recipes.py <account_id> --compare --detailed
```

### Avaliar receita de arquivo JSON

```bash
# De um arquivo JSON
python3 evaluate_recipes.py --recipe-file recipes_ursal.zone_106461974410609533.json

# Comparar múltiplas receitas de um arquivo
python3 evaluate_recipes.py --recipe-file recipes.json --compare
```

### Salvar métricas em arquivo

```bash
# Salva métricas em JSON
python3 evaluate_recipes.py <account_id> --output metrics.json

# Salva comparação
python3 evaluate_recipes.py <account_id> --compare --output comparison.json
```

## 📊 Entendendo as Métricas

### Pantry (Complexidade)

- **Score 0-1**: Quão complexa é a busca de dados
- **Fatores que aumentam**:
  - Scope federated (+0.5)
  - Múltiplas hashtags (+0.2 cada)
  - Hashtags excluídas (+0.1 cada)

**Interpretação:**
- `< 0.5`: Busca simples (home/local)
- `0.5-1.5`: Busca moderada (federated ou algumas hashtags)
- `> 1.5`: Busca complexa (múltiplas fontes)

### Diet (Severidade de Filtros)

- **Score 0-1**: Quão restritivos são os filtros
- **Fatores que aumentam**:
  - Alt text obrigatório (+0.4)
  - Mídia obrigatória (+0.3)
  - Sem mídia sensível (+0.2)
  - Tamanho mínimo de conteúdo (+0.1)
  - Palavras bloqueadas (+0.05 cada, máximo 0.3)

**Interpretação:**
- `0.0-0.2`: Filtros leves
- `0.2-0.5`: Filtros moderados
- `> 0.5`: Filtros muito restritivos

### Kitchen (Agressividade do Algoritmo)

- **Score 0-1**: Quão agressivo é o algoritmo de ordenação
- **Fatores que aumentam**:
  - Ordenação por score (+0.3)
  - Heat threshold alto (+0.4 proporcional)
  - Freshness decay baixo (+0.3 proporcional)

**Interpretação:**
- `0.0-0.3`: Algoritmo conservador (cronológico ou score baixo)
- `0.3-0.7`: Algoritmo moderado
- `> 0.7`: Algoritmo muito agressivo (só posts virais)

### Score Geral

Score composto que combina os três aspectos:
- **Complexidade**: 20%
- **Filtragem**: 40%
- **Algoritmo**: 40%

**Interpretação:**
- `0.0-0.3`: Receita simples/aberta
- `0.3-0.6`: Receita moderada
- `0.6-1.0`: Receita complexa/restritiva

## 📈 Exemplos de Uso

### Exemplo 1: Comparar duas receitas

```bash
python3 evaluate_recipes.py ursal.zone_106461974410609533 --compare
```

**Saída:**
```
📊 COMPARAÇÃO DE RECEITAS
...
RECEITA 1/2: Pets
   Score: 0.33/1.0
   - Complexidade: 0.63
   - Filtragem: 0.00
   - Algoritmo: 0.50

RECEITA 2/2: 🔥HOT!
   Score: 0.38/1.0
   - Complexidade: 0.50
   - Filtragem: 0.40
   - Algoritmo: 0.30

📈 RESUMO COMPARATIVO
   Média de complexidade: 1.70
   Média de severidade de filtros: 0.20
   Média de agressividade: 0.40
   Score médio geral: 0.35
```

### Exemplo 2: Gerar relatório completo

```bash
# Gera métricas detalhadas e salva
python3 evaluate_recipes.py ursal.zone_106461974410609533 \
    --compare \
    --detailed \
    --output full_report.json
```

### Exemplo 3: Analisar receita específica

```bash
# Lê receitas do emulador
python3 read_recipes.py ursal.zone_106461974410609533

# Avalia receita específica do arquivo
python3 evaluate_recipes.py \
    --recipe-file recipe_240c57a7-bd25-4461-956b-e11e7807f418.json \
    --detailed
```

## 🔍 Análise dos Resultados

### Receita "Pets"
- **Score: 0.33** (moderada)
- **Características**:
  - Busca complexa (federated + 2 hashtags)
  - Sem filtros (aberta)
  - Algoritmo moderado (heat 50%)
- **Uso ideal**: Descobrir conteúdo sobre pets sem restrições

### Receita "🔥HOT!"
- **Score: 0.38** (moderada-alta)
- **Características**:
  - Busca simples (federated)
  - Filtros moderados (alt text obrigatório)
  - Algoritmo conservador (freshness decay)
- **Uso ideal**: Conteúdo acessível e recente

## 💡 Dicas

1. **Compare receitas similares**: Use `--compare` para entender diferenças entre receitas com objetivos similares

2. **Ajuste baseado em métricas**:
   - Se `estimated_filter_rate` é muito alto (>70%), considere relaxar filtros
   - Se `algorithm_aggressiveness` é muito baixo, pode estar mostrando conteúdo irrelevante

3. **Monitore ao longo do tempo**: Salve métricas regularmente para ver evolução:
   ```bash
   python3 evaluate_recipes.py <account_id> --output metrics_$(date +%Y%m%d).json
   ```

4. **Combine com dados reais**: Se você tiver acesso a posts reais, use `--simulate` para ver taxa de filtragem real

## 🛠️ Integração com Outros Scripts

```bash
# Pipeline completo: ler → avaliar → comparar
python3 read_recipes.py ursal.zone_106461974410609533
python3 evaluate_recipes.py ursal.zone_106461974410609533 --compare --output evaluation.json
jq '.summary' evaluation.json  # Ver apenas resumo
```

## 📚 Estrutura do JSON de Saída

```json
{
  "recipe_id": "...",
  "recipe_name": "...",
  "evaluation_date": "2025-11-24T12:22:29.910323",
  "stages": {
    "pantry": { ... },
    "diet": { ... },
    "kitchen": { ... }
  },
  "overall_score": {
    "overall": 0.33,
    "components": { ... },
    "raw_scores": { ... }
  }
}
```

## ⚠️ Limitações

- **Estimativas**: As taxas de filtragem são estimativas baseadas em dados empíricos
- **Sem dados reais**: Por padrão, não processa posts reais (use `--simulate` com dados de exemplo)
- **API calls**: Estimativa de chamadas API pode variar com rate limiting

## 🔮 Próximos Passos

- [ ] Integração com API do Mastodon para análise com dados reais
- [ ] Geração de relatórios HTML/PDF
- [ ] Dashboard interativo
- [ ] Recomendações automáticas de ajustes


