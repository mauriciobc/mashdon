# 🛠️ Ferramentas de Análise do Feed Chef

Este documento resume todas as ferramentas disponíveis para trabalhar com receitas do Feed Chef.

## 📋 Ferramentas Disponíveis

### 1. `read_recipes.py` - Leitura de Receitas

**Função**: Lê receitas salvas no emulador Android

**Uso**:
```bash
# Lista todas as contas com receitas
python3 read_recipes.py

# Lê receitas de uma conta específica
python3 read_recipes.py ursal.zone_106461974410609533
```

**Saída**: 
- Lista de receitas no terminal
- Arquivo JSON com todas as receitas: `recipes_<account_id>.json`

---

### 2. `read_recipes.sh` - Leitura (Bash)

**Função**: Versão bash do script de leitura

**Uso**:
```bash
./read_recipes.sh
./read_recipes.sh ursal.zone_106461974410609533
```

**Vantagem**: Não requer Python, apenas bash e `jq` (opcional)

---

### 3. `decode_recipe_link.py` - Decodificar Links

**Função**: Decodifica links de compartilhamento de receitas

**Uso**:
```bash
# Decodifica link completo
python3 decode_recipe_link.py "moshidon://feedchef?recipe=eyJkaWV0Ijp7..."

# Ou apenas o base64
python3 decode_recipe_link.py "eyJkaWV0Ijp7..."
```

**Saída**:
- Análise detalhada da receita
- Arquivo JSON: `recipe_<id>.json`

---

### 4. `evaluate_recipes.py` - Avaliação e Métricas ⭐

**Função**: Avalia receitas, gera métricas e compara resultados

**Uso Básico**:
```bash
# Avalia uma receita
python3 evaluate_recipes.py ursal.zone_106461974410609533

# Compara múltiplas receitas
python3 evaluate_recipes.py ursal.zone_106461974410609533 --compare

# Com métricas detalhadas
python3 evaluate_recipes.py ursal.zone_106461974410609533 --compare --detailed

# Salva em arquivo
python3 evaluate_recipes.py ursal.zone_106461974410609533 --output metrics.json
```

**Métricas Geradas**:
- 📦 **Pantry**: Complexidade, cobertura, chamadas API
- 🥗 **Diet**: Severidade de filtros, taxa de filtragem estimada
- 🍳 **Kitchen**: Agressividade do algoritmo, modificadores
- ⭐ **Score Geral**: Score composto (0-1)

---

## 🔄 Fluxo de Trabalho Completo

### Cenário 1: Análise Rápida

```bash
# 1. Ver receitas disponíveis
python3 read_recipes.py

# 2. Avaliar receitas
python3 evaluate_recipes.py ursal.zone_106461974410609533 --compare
```

### Cenário 2: Análise Detalhada

```bash
# 1. Ler e salvar receitas
python3 read_recipes.py ursal.zone_106461974410609533

# 2. Avaliar com métricas detalhadas
python3 evaluate_recipes.py ursal.zone_106461974410609533 \
    --compare \
    --detailed \
    --output full_evaluation.json

# 3. Analisar JSON gerado
jq '.summary' full_evaluation.json
```

### Cenário 3: Decodificar Receita Compartilhada

```bash
# 1. Decodificar link
python3 decode_recipe_link.py "moshidon://feedchef?recipe=..."

# 2. Avaliar receita decodificada
python3 evaluate_recipes.py --recipe-file recipe_<id>.json --detailed
```

### Cenário 4: Monitoramento Contínuo

```bash
# Script para monitorar receitas ao longo do tempo
#!/bin/bash
DATE=$(date +%Y%m%d_%H%M%S)
ACCOUNT_ID="ursal.zone_106461974410609533"

# Ler receitas
python3 read_recipes.py $ACCOUNT_ID

# Avaliar e salvar com timestamp
python3 evaluate_recipes.py $ACCOUNT_ID \
    --compare \
    --output "metrics_${DATE}.json"

echo "Métricas salvas em metrics_${DATE}.json"
```

---

## 📊 Exemplos de Saída

### Leitura de Receitas

```
📦 Contas com receitas encontradas:
   - Account ID: ursal.zone_106461974410609533

💡 Para ler receitas de uma conta específica, use:
   python3 read_recipes.py ursal.zone_106461974410609533
```

### Avaliação de Receita

```
📊 AVALIAÇÃO DA RECEITA: Pets
🆔 ID: eec2c75e-3120-46f1-8037-caee0b2e6001

📦 PANTRY (Fonte de Dados):
   Scope: federated
   Hashtags incluídas: 2
   Complexidade: 1.9/3.0
   Chamadas API estimadas: 3

🥗 DIET (Filtros):
   Severidade dos filtros: 0.0/1.0
   Taxa de filtragem estimada: 0.0%

🍳 KITCHEN (Processamento):
   Ordenação: score
   Agressividade do algoritmo: 0.5/1.0

⭐ SCORE GERAL:
   Score: 0.33/1.0
```

### Comparação

```
📈 RESUMO COMPARATIVO
   Média de complexidade: 1.70
   Média de severidade de filtros: 0.20
   Média de agressividade: 0.40
   Score médio geral: 0.35
```

---

## 🎯 Casos de Uso

### 1. Otimizar Receita Existente

```bash
# Avaliar receita atual
python3 evaluate_recipes.py <account_id> --output before.json

# [Fazer ajustes no app]

# Avaliar novamente
python3 evaluate_recipes.py <account_id> --output after.json

# Comparar
jq '.overall_score.overall' before.json after.json
```

### 2. Comparar Receitas Similares

```bash
# Comparar receitas com objetivos similares
python3 evaluate_recipes.py <account_id> --compare --detailed
```

### 3. Validar Receita Compartilhada

```bash
# Decodificar e avaliar receita recebida
python3 decode_recipe_link.py "moshidon://feedchef?recipe=..."
python3 evaluate_recipes.py --recipe-file recipe_<id>.json
```

### 4. Documentar Configurações

```bash
# Gerar documentação completa
python3 read_recipes.py <account_id>
python3 evaluate_recipes.py <account_id> --compare --output documentation.json
```

---

## 📚 Documentação Adicional

- **README_RECIPES.md**: Guia completo de leitura de receitas
- **README_EVALUATION.md**: Guia detalhado de avaliação e métricas

---

## 🔧 Requisitos

### Todos os Scripts
- Python 3.6+ (para scripts Python)
- ADB instalado e funcionando
- Emulador Android rodando (para leitura)

### Opcional
- `jq`: Para formatação JSON melhor (bash)
- `python3 -m json.tool`: Alternativa nativa do Python

---

## 💡 Dicas

1. **Use aliases**: Crie aliases para comandos frequentes
   ```bash
   alias eval-recipes='python3 evaluate_recipes.py ursal.zone_106461974410609533 --compare'
   ```

2. **Automatize**: Crie scripts shell para workflows comuns

3. **Versionamento**: Salve métricas com timestamps para histórico

4. **Integração**: Use os JSONs gerados em outros scripts ou dashboards

---

## 🐛 Troubleshooting

### "Nenhum dispositivo conectado"
```bash
adb devices  # Verifica conexão
adb kill-server && adb start-server  # Reinicia ADB
```

### "Nenhuma receita encontrada"
- Certifique-se de que criou receitas no app
- Verifique o account ID correto

### "Erro ao decodificar base64"
- Verifique se o link está completo
- Tente apenas a parte base64 após `recipe=`

---

## 📝 Notas

- Todos os scripts são independentes e podem ser usados separadamente
- Os JSONs gerados são compatíveis entre scripts
- Métricas são estimativas baseadas em configurações, não em dados reais (exceto com `--simulate`)


