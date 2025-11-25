#!/bin/bash
# Script para atualizar banco de dados de sinônimos multilíngue

set -e

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
PROJECT_ROOT="$(cd "$SCRIPT_DIR/.." && pwd)"
DATA_DIR="$PROJECT_ROOT/tools/data/openthesaurus"
OUTPUT_FILE="$PROJECT_ROOT/mastodon/src/main/res/raw/synonyms.json"

echo "=== Atualização de Sinônimos Multilíngues ==="
echo ""

# 1. Fazer backup
echo "1. Criando backup..."
if [ -f "$OUTPUT_FILE" ]; then
    BACKUP_FILE="${OUTPUT_FILE}.backup.$(date +%Y%m%d_%H%M%S)"
    cp "$OUTPUT_FILE" "$BACKUP_FILE"
    echo "   Backup criado: $BACKUP_FILE"
else
    echo "   Arquivo não existe, pulando backup"
fi

# 2. Baixar dump do OpenThesaurus (se necessário)
echo ""
echo "2. Verificando dump do OpenThesaurus..."
DUMP_FILE="$DATA_DIR/openthesaurus_dump.sql"

if [ ! -f "$DUMP_FILE" ]; then
    echo "   Dump não encontrado. Baixando..."
    if [ -f "$SCRIPT_DIR/openthesaurus_download.sh" ]; then
        bash "$SCRIPT_DIR/openthesaurus_download.sh"
    else
        echo "   Erro: Script de download não encontrado"
        exit 1
    fi
else
    echo "   Dump encontrado: $DUMP_FILE"
fi

# 3. Converter para formato multilíngue
echo ""
echo "3. Convertendo dados do OpenThesaurus..."
python3 "$SCRIPT_DIR/openthesaurus_converter.py" \
    --input "$DUMP_FILE" \
    --output "$OUTPUT_FILE" \
    --multilingual \
    --max-synonyms 15 \
    --merge-existing

if [ $? -ne 0 ]; then
    echo "   Erro na conversão!"
    exit 1
fi

# 4. Validar arquivo
echo ""
echo "4. Validando arquivo JSON..."
if [ -f "$SCRIPT_DIR/test_converter.py" ]; then
    python3 "$SCRIPT_DIR/test_converter.py" "$OUTPUT_FILE"
    if [ $? -ne 0 ]; then
        echo "   Aviso: Validação encontrou problemas"
    else
        echo "   Validação passou"
    fi
else
    echo "   Script de validação não encontrado, pulando"
fi

# 5. Estatísticas
echo ""
echo "5. Estatísticas do arquivo final:"
FILE_SIZE=$(stat -f%z "$OUTPUT_FILE" 2>/dev/null || stat -c%s "$OUTPUT_FILE" 2>/dev/null)
echo "   Tamanho: $(numfmt --to=iec-i --suffix=B $FILE_SIZE 2>/dev/null || echo "${FILE_SIZE} bytes")"

# Contar idiomas (se formato multilíngue)
if command -v python3 &> /dev/null; then
    LANG_COUNT=$(python3 -c "
import json
try:
    with open('$OUTPUT_FILE', 'r', encoding='utf-8') as f:
        data = json.load(f)
    if '_metadata' in data and 'languages' in data['_metadata']:
        print(len(data['_metadata']['languages']))
    else:
        # Formato monolíngue
        langs = [k for k in data.keys() if not k.startswith('_') and isinstance(data[k], dict)]
        print(len(langs) if langs else '1')
    else:
        print('1')
except:
    print('?')
" 2>/dev/null || echo "?")
    echo "   Idiomas: $LANG_COUNT"
fi

echo ""
echo "=== Atualização concluída ==="
echo ""
echo "Próximos passos:"
echo "1. Revisar $OUTPUT_FILE"
echo "2. Compilar app: ./gradlew assembleDebug"
echo "3. Testar busca semântica no app"

