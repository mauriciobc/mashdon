#!/bin/bash
# Script para extrair dados da receita "Teste recipe" do dispositivo

RECIPE_NAME="Teste recipe"
OUTPUT_FILE="timeline_log.jsonl"

echo "🔍 Tentando baixar algorithmic_timeline_order.log do dispositivo..."
echo ""

# Método 1: run-as direto
echo "Tentativa 1: run-as direto..."
adb shell "run-as org.joinmastodon.android cat files/algorithmic_timeline_order.log 2>/dev/null" > "$OUTPUT_FILE" 2>&1

# Verificar se obteve dados válidos
if [ -s "$OUTPUT_FILE" ] && ! grep -q "Permission denied\|No such file\|FILE_NOT_FOUND" "$OUTPUT_FILE"; then
    echo "✅ Arquivo baixado com sucesso!"
    LINE_COUNT=$(wc -l < "$OUTPUT_FILE")
    echo "   Linhas: $LINE_COUNT"
    
    # Verificar se há dados da receita
    RECIPE_COUNT=$(grep -i "Teste recipe" "$OUTPUT_FILE" | wc -l)
    if [ "$RECIPE_COUNT" -gt 0 ]; then
        echo "   Entradas da receita '$RECIPE_NAME': $RECIPE_COUNT"
    else
        echo "   ⚠️ Nenhuma entrada encontrada para '$RECIPE_NAME'"
        echo "   Listando receitas disponíveis:"
        grep -o '"recipe_id":"[^"]*"' "$OUTPUT_FILE" | sort -u | head -10
    fi
    
    echo ""
    echo "📊 Analisando dados..."
    python3 extract_recipe_data.py "$OUTPUT_FILE" "$RECIPE_NAME"
    
    exit 0
fi

# Método 2: Tentar copiar para storage externo primeiro (se o app tiver permissão)
echo "Tentativa 2: Verificando storage externo..."
adb shell "run-as org.joinmastodon.android sh -c 'cp files/algorithmic_timeline_order.log /sdcard/Download/ 2>/dev/null && echo OK || echo FAIL'" | grep -q "OK"

if [ $? -eq 0 ]; then
    adb pull /sdcard/Download/algorithmic_timeline_order.log "$OUTPUT_FILE" 2>/dev/null
    if [ -s "$OUTPUT_FILE" ]; then
        echo "✅ Arquivo baixado via storage externo!"
        python3 extract_recipe_data.py "$OUTPUT_FILE" "$RECIPE_NAME"
        adb shell "rm /sdcard/Download/algorithmic_timeline_order.log" 2>/dev/null
        exit 0
    fi
fi

# Método 3: Verificar se há dados no logcat
echo "Tentativa 3: Verificando logcat..."
adb logcat -d | grep -i "timeline.*order\|recipe.*teste" | head -20

echo ""
echo "❌ Não foi possível acessar o arquivo diretamente."
echo ""
echo "Possíveis causas:"
echo "  1. O arquivo ainda não foi criado (app precisa ser usado primeiro)"
echo "  2. Permissões insuficientes"
echo "  3. O app não está instalado ou o package name está diferente"
echo ""
echo "Soluções:"
echo "  1. Use o app e navegue pela receita 'Teste recipe'"
echo "  2. Verifique se o app está instalado: adb shell pm list packages | grep mastodon"
echo "  3. Tente manualmente: adb shell 'run-as org.joinmastodon.android ls -la files/'"
