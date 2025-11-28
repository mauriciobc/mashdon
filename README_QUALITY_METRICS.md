# 📊 Métricas de Qualidade dos Toots

Este documento explica como o sistema avalia a qualidade dos toots em relação aos critérios estabelecidos na receita do Feed Chef.

## 🎯 Objetivo

Avaliar se cada toot retornado pela receita atende aos critérios definidos e calcular métricas agregadas que indicam a qualidade geral do feed gerado.

## 🔍 Como Funciona

### 1. Validação Individual de Toots

Para cada toot, o sistema verifica:

#### **Pantry Criteria (Critérios de Fonte)**
- ✅ **Hashtags Incluídas**: Toot deve conter pelo menos uma das hashtags especificadas
- ✅ **Hashtags Excluídas**: Toot não deve conter nenhuma hashtag excluída
- ✅ **Scope**: Toot deve vir da fonte correta (home/local/federated/list)

#### **Diet Criteria (Critérios de Filtros)**
- ✅ **Keyword Blocklist**: Toot não deve conter palavras bloqueadas
- ✅ **Alt Text**: Se `must_have_alt_text` está ativo, mídia deve ter descrição
- ✅ **Sensitive Media**: Se `no_sensitive_media` está ativo, toot não deve ser sensível
- ✅ **Min Content Length**: Toot deve ter tamanho mínimo de conteúdo

#### **Quality Score (Score de Qualidade)**
Calcula o score de engajamento usando a mesma fórmula do Kitchen:
```
Score = (Favorites × 1.0) + (Reblogs × 2.5) + (Replies × 1.5)
```

Com modificadores de freshness aplicados se configurados.

### 2. Score de Validação

Cada toot recebe um `validation_score` (0-1):
- **1.0**: Atende todos os critérios do Pantry e Diet
- **0.5**: Falha em critérios do Pantry (mas pode ser relevante)
- **0.0**: Falha em critérios do Diet (deve ser filtrado)

### 3. Score de Relevância

Combina validação e qualidade:
```
relevance_score = (validation_score × 0.4) + (normalized_quality_score × 0.6)
```

### 4. Métricas Agregadas

Para todos os toots processados, calcula:

#### **Validade**
- `valid_toots`: Número de toots que passam em todos os critérios
- `invalid_toots`: Número de toots que falham em algum critério
- `validity_rate`: Percentual de toots válidos (0-100%)

#### **Qualidade**
- `avg_quality_score`: Score médio de engajamento
- `median_quality_score`: Score mediano
- `avg_relevance_score`: Score médio de relevância (0-1)

#### **Distribuição**
- `quality_percentiles`: P25, P50, P75, P90, P95
- `quality_distribution`: Categorias (Baixa, Média, Alta, Muito Alta)

#### **Rejeições**
- `rejection_reasons`: Razões pelas quais toots foram rejeitados

### 5. Score de Qualidade da Receita

Score geral (0-1) que combina:
- **Validade** (40%): Percentual de toots válidos
- **Qualidade** (35%): Score médio de engajamento normalizado
- **Relevância** (25%): Score médio de relevância

## 📈 Interpretação das Métricas

### Score de Qualidade da Receita

- **0.8-1.0**: Excelente - Receita retorna toots de alta qualidade
- **0.6-0.8**: Bom - Maioria dos toots são relevantes
- **0.4-0.6**: Moderado - Alguns toots podem não ser ideais
- **0.0-0.4**: Baixo - Receita precisa de ajustes

### Taxa de Validade

- **> 95%**: Filtros estão funcionando bem
- **80-95%**: Filtros moderados
- **< 80%**: Muitos toots inválidos - revisar critérios

### Distribuição de Qualidade

- **Muito Alta > 20%**: Receita está encontrando conteúdo viral
- **Alta + Muito Alta > 50%**: Boa seleção de conteúdo
- **Baixa > 70%**: Receita pode estar muito permissiva

## 🔧 Uso

### No evaluate_recipes.py

```bash
# Com dados reais da API
python3 evaluate_recipes.py --recipe-file recipes.json --use-api --detailed
```

As métricas de qualidade aparecem automaticamente quando `--use-api` é usado.

### Exemplo de Saída

```
📊 MÉTRICAS DE QUALIDADE DOS TOOTS
================================================================================

⭐ Score de Qualidade da Receita: 0.573/1.0

📈 Estatísticas dos Toots Finais:
   Total de toots: 45
   Toots válidos: 45 (100.0%)
   Toots inválidos: 0

📊 Scores de Qualidade:
   Média: 14.68
   Mediana: 11.00
   Score de Relevância Média: 0.488/1.0

📈 Percentis de Qualidade:
   P25: 5.50
   P50: 11.00
   P75: 15.50
   P90: 26.00

📊 Distribuição de Qualidade:
   Baixa: 40 toots
   Média: 3 toots
   Alta: 1 toots
   Muito Alta: 1 toots
```

## 💡 Casos de Uso

### 1. Otimizar Receita

Se `validity_rate < 80%`:
- Revisar filtros do Diet
- Verificar se keywords estão muito restritivas
- Ajustar critérios do Pantry

### 2. Melhorar Qualidade

Se `avg_quality_score` está baixo:
- Aumentar heat threshold
- Adicionar freshness decay
- Considerar scope mais específico

### 3. Comparar Receitas

Compare `recipe_quality_score` entre receitas:
- Qual receita retorna melhor conteúdo?
- Qual tem melhor taxa de validade?
- Qual tem melhor distribuição de qualidade?

## 🔬 Detalhes Técnicos

### Cálculo de Validação

```python
# Pantry: verifica hashtags e scope
pantry_check = check_pantry_criteria(toot)

# Diet: verifica filtros rígidos
diet_check = check_diet_criteria(toot)

# Score de validação
if not pantry_check['passes']:
    validation_score = 0.5  # Parcialmente válido
elif not diet_check['passes']:
    validation_score = 0.0  # Inválido
else:
    validation_score = 1.0  # Totalmente válido
```

### Cálculo de Relevância

```python
# Normaliza quality_score (assume máximo de 100)
normalized_quality = min(quality_score / 100.0, 1.0)

# Combina validação e qualidade
relevance_score = (validation_score * 0.4) + (normalized_quality * 0.6)
```

### Score da Receita

```python
validity_component = validity_rate / 100.0
quality_component = min(avg_quality_score / 100.0, 1.0)
relevance_component = avg_relevance_score

recipe_score = (
    validity_component * 0.4 +
    quality_component * 0.35 +
    relevance_component * 0.25
)
```

## 📊 Métricas por Estágio

O sistema calcula métricas para cada estágio do processamento:

- **Pantry**: Qualidade dos toots brutos coletados
- **Diet**: Qualidade após filtros rígidos
- **Kitchen**: Qualidade final dos toots processados

Isso permite identificar em qual estágio a qualidade está sendo perdida.

## 🎯 Recomendações Baseadas em Métricas

O sistema de recomendações usa essas métricas para sugerir melhorias:

- Se `validity_rate < 70%`: Sugerir relaxar filtros
- Se `avg_quality_score` baixo: Sugerir aumentar heat threshold
- Se distribuição muito concentrada em "Baixa": Sugerir ajustes no algoritmo

