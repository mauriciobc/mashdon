#!/bin/bash

# Script para ler receitas do Feed Chef do emulador Android
# Uso: ./read_recipes.sh [account_id]

PACKAGE_NAME="org.joinmastodon.android.moshinda.debug"
ACCOUNT_ID="${1:-}"

echo "🔍 Verificando dispositivos conectados..."
DEVICES=$(adb devices | grep -v "List" | grep "device$" | wc -l)

if [ "$DEVICES" -eq 0 ]; then
    echo "❌ Nenhum dispositivo/emulador conectado!"
    echo "   Certifique-se de que o emulador está rodando e o adb está funcionando."
    exit 1
fi

echo "✅ Dispositivo encontrado!"
echo ""

# Se não foi fornecido account_id, tentamos listar todos os arquivos de receitas
if [ -z "$ACCOUNT_ID" ]; then
    echo "📋 Procurando todas as receitas salvas..."
    echo ""
    
    # Lista todos os arquivos de SharedPreferences e filtra os de receitas
    ALL_FILES=$(adb shell "run-as $PACKAGE_NAME ls /data/data/$PACKAGE_NAME/shared_prefs/ 2>/dev/null" | tr -d '\r')
    
    if [ -z "$ALL_FILES" ]; then
        echo "❌ Nenhuma receita encontrada!"
        echo "   Certifique-se de que você já criou pelo menos uma receita no app."
        exit 1
    fi
    
    # Filtra apenas arquivos que terminam com _feed_recipes.xml
    RECIPE_FILES=$(echo "$ALL_FILES" | grep "_feed_recipes.xml$")
    
    if [ -z "$RECIPE_FILES" ]; then
        echo "❌ Nenhuma receita encontrada!"
        echo "   Certifique-se de que você já criou pelo menos uma receita no app."
        exit 1
    fi
    
    echo "📦 Contas com receitas encontradas:"
    for file in $RECIPE_FILES; do
        # Remove a extensão .xml e o sufixo _feed_recipes
        account_id=$(echo "$file" | sed 's/_feed_recipes\.xml$//')
        echo "   - Account ID: $account_id"
    done
    echo ""
    echo "💡 Para ler receitas de uma conta específica, use:"
    echo "   ./read_recipes.sh <account_id>"
    echo ""
    echo "   Exemplo: ./read_recipes.sh ursal.zone_106461974410609533"
    exit 0
fi

# Lê receitas de um account_id específico
PREFS_FILE="${ACCOUNT_ID}_feed_recipes.xml"
PREFS_PATH="/data/data/$PACKAGE_NAME/shared_prefs/$PREFS_FILE"

echo "📖 Lendo receitas para Account ID: $ACCOUNT_ID"
echo "   Arquivo: $PREFS_FILE"
echo ""

# Tenta ler o arquivo SharedPreferences
XML_CONTENT=$(adb shell "run-as $PACKAGE_NAME cat $PREFS_PATH 2>/dev/null" | tr -d '\r')

if [ -z "$XML_CONTENT" ]; then
    echo "❌ Não foi possível ler o arquivo de receitas!"
    echo "   Possíveis causas:"
    echo "   - Account ID incorreto: $ACCOUNT_ID"
    echo "   - Nenhuma receita foi criada ainda"
    echo "   - Problemas de permissão"
    exit 1
fi

# Extrai o JSON do XML (SharedPreferences armazena como string com escape XML)
# Primeiro tenta extrair com grep, depois decodifica entidades XML
JSON_RAW=$(echo "$XML_CONTENT" | grep -oP '(?<=<string name="recipes">).*?(?=</string>)' | head -1)

if [ -z "$JSON_RAW" ]; then
    echo "❌ Não foi possível extrair dados JSON do arquivo!"
    echo "   Conteúdo do arquivo (primeiras 20 linhas):"
    echo "$XML_CONTENT" | head -20
    exit 1
fi

# Decodifica entidades XML usando Python (mais confiável que sed)
if command -v python3 &> /dev/null; then
    JSON_DATA=$(python3 -c "
import sys
import html
import xml.etree.ElementTree as ET

# Lê o XML bruto
xml_raw = sys.stdin.read().strip()

# Tenta parsear como XML primeiro
try:
    root = ET.fromstring('<root>' + xml_raw + '</root>')
    # Se funcionou, extrai o texto
    json_data = root.text if root.text else xml_raw
except:
    json_data = xml_raw

# Decodifica entidades HTML/XML
json_data = html.unescape(json_data)
print(json_data)
" <<< "$JSON_RAW")
else
    # Fallback: decodificação básica com sed
    JSON_DATA=$(echo "$JSON_RAW" | sed 's/&lt;/</g; s/&gt;/>/g; s/&amp;/\&/g; s/&quot;/"/g; s/&#10;/\n/g')
fi

if [ -z "$JSON_DATA" ] || [ "$JSON_DATA" = "[]" ]; then
    echo "⚠️  Nenhuma receita encontrada para esta conta!"
    echo "   Account ID: $ACCOUNT_ID"
    exit 0
fi

# Salva em arquivo JSON para facilitar leitura
OUTPUT_FILE="recipes_${ACCOUNT_ID}.json"
echo "$JSON_DATA" > "$OUTPUT_FILE"
echo "💾 Receitas salvas em: $OUTPUT_FILE"
echo ""

# Formata o JSON se possível (requer jq ou python)
if command -v jq &> /dev/null; then
    echo "✅ Receitas encontradas (formatadas com jq):"
    echo ""
    echo "$JSON_DATA" | jq '.'
    echo ""
    echo "📝 Para ver detalhes de uma receita específica:"
    echo "   jq '.[0]' $OUTPUT_FILE"
    echo "   jq '.[] | select(.meta.name == \"Nome da Receita\")' $OUTPUT_FILE"
elif command -v python3 &> /dev/null; then
    echo "✅ Receitas encontradas (formatadas com python):"
    echo ""
    echo "$JSON_DATA" | python3 -m json.tool
    echo ""
    echo "📝 Para ver detalhes de uma receita específica:"
    echo "   python3 -m json.tool $OUTPUT_FILE | less"
else
    echo "✅ Receitas encontradas (JSON bruto):"
    echo ""
    echo "$JSON_DATA"
    echo ""
    echo "💡 Instale 'jq' para formatação melhor:"
    echo "   sudo pacman -S jq  # Arch Linux"
    echo "   sudo apt install jq  # Debian/Ubuntu"
fi

# Conta quantas receitas existem e mostra nomes
if command -v jq &> /dev/null; then
    RECIPE_COUNT=$(echo "$JSON_DATA" | jq 'length')
    echo ""
    echo "📊 Total de receitas: $RECIPE_COUNT"
    echo ""
    echo "📋 Lista de receitas:"
    echo "$JSON_DATA" | jq -r '.[] | "   - \(.meta.icon // "📝") \(.meta.name // "Sem nome") (ID: \(.id))"'
elif command -v python3 &> /dev/null; then
    RECIPE_COUNT=$(python3 -c "import json, sys; data=json.load(sys.stdin); print(len(data))" <<< "$JSON_DATA")
    echo ""
    echo "📊 Total de receitas: $RECIPE_COUNT"
    echo ""
    echo "📋 Lista de receitas:"
    python3 << EOF
import json
import sys
data = json.loads('''$JSON_DATA''')
for recipe in data:
    icon = recipe.get('meta', {}).get('icon', '📝')
    name = recipe.get('meta', {}).get('name', 'Sem nome')
    recipe_id = recipe.get('id', 'N/A')
    print(f"   - {icon} {name} (ID: {recipe_id})")
EOF
else
    RECIPE_COUNT=$(echo "$JSON_DATA" | grep -o '"id"' | wc -l)
    echo ""
    echo "📊 Total de receitas: $RECIPE_COUNT"
fi

