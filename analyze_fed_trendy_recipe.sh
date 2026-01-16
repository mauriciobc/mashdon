#!/bin/bash
# Script para analisar o recipe "Fed Trendy" e validar a timeline

echo "=========================================="
echo "Análise: Recipe 'Fed Trendy'"
echo "=========================================="
echo ""

# 1. Tentar extrair recipes do SharedPreferences
echo "1. Tentando extrair recipes do dispositivo..."
RECIPE_JSON=$(adb shell "run-as org.joinmastodon.android.moshidon.debug cat /data/data/org.joinmastodon.android.moshidon.debug/shared_prefs/*_feed_recipes.xml 2>/dev/null" | grep -oP '(?<=string name="recipes">).*?(?=</string>)' | head -1)

if [ -z "$RECIPE_JSON" ]; then
    echo "   Não foi possível acessar recipes via SharedPreferences"
    echo "   Tentando via logcat..."
    
    # 2. Procurar nos logs por informações do recipe
    echo ""
    echo "2. Analisando logs do recipe ID: 4ced2788-a74a-490e-b367-e37f61f1efe9"
    echo ""
    
    # Verificar se é o "Fed Trendy"
    echo "   Verificando se este é o 'Fed Trendy'..."
    adb logcat -d -v time | grep -i "fed.*trendy\|trendy.*fed" | head -5
else
    echo "   Recipes encontrados!"
    echo "$RECIPE_JSON" | python3 -m json.tool 2>/dev/null | grep -A 20 -i "fed.*trendy\|trendy.*fed" || echo "   'Fed Trendy' não encontrado no JSON"
fi

echo ""
echo "=========================================="
echo "3. Análise de Idade dos Posts"
echo "=========================================="
echo ""

# Analisar distribuição de idade dos posts
echo "Distribuição de idade dos posts (ageHours):"
adb logcat -d -v time | grep "KITCHEN base_score" | grep -oP 'ageHours=\K[0-9.]+' | sort -n | uniq -c | head -20

echo ""
echo "Posts muito recentes (< 1 hora):"
RECENT_COUNT=$(adb logcat -d -v time | grep "KITCHEN base_score" | grep -oP 'ageHours=\K[0-9.]+' | awk '$1 < 1.0' | wc -l)
TOTAL_COUNT=$(adb logcat -d -v time | grep "KITCHEN base_score" | wc -l)
echo "   $RECENT_COUNT de $TOTAL_COUNT posts (< 1 hora)"

echo ""
echo "Posts com 1-6 horas:"
MEDIUM_COUNT=$(adb logcat -d -v time | grep "KITCHEN base_score" | grep -oP 'ageHours=\K[0-9.]+' | awk '$1 >= 1.0 && $1 < 6.0' | wc -l)
echo "   $MEDIUM_COUNT posts"

echo ""
echo "Posts com 6+ horas:"
OLD_COUNT=$(adb logcat -d -v time | grep "KITCHEN base_score" | grep -oP 'ageHours=\K[0-9.]+' | awk '$1 >= 6.0' | wc -l)
echo "   $OLD_COUNT posts"

echo ""
echo "=========================================="
echo "4. Configuração do Recipe (do log mais recente)"
echo "=========================================="
echo ""

# Extrair informações do log de decisões mais recente
LATEST_LOG=$(adb shell "run-as org.joinmastodon.android.moshidon.debug ls -t /data/data/org.joinmastodon.android.moshidon.debug/files/feed_chef_logs/*.json 2>/dev/null" | head -1)

if [ ! -z "$LATEST_LOG" ]; then
    echo "Log mais recente: $(basename $LATEST_LOG)"
    echo ""
    echo "Kitchen modifiers encontrados:"
    adb shell "run-as org.joinmastodon.android.moshidon.debug cat $LATEST_LOG 2>/dev/null" | python3 -c "
import json, sys
try:
    data = json.load(sys.stdin)
    kitchen = data.get('stages', {}).get('kitchen', {})
    if 'modifiers' in kitchen:
        print('Modifiers aplicados:')
        for mod in kitchen.get('modifiers', []):
            print(f\"  - {mod.get('type', 'unknown')}: {mod}\")
    else:
        print('Nenhum modifier encontrado no log')
except:
    print('Erro ao parsear JSON')
" 2>/dev/null || echo "Não foi possível extrair modifiers do log"
else
    echo "Nenhum log de decisões encontrado"
fi

echo ""
echo "=========================================="
echo "5. Verificação de Freshness Modifier"
echo "=========================================="
echo ""

FRESHNESS_LOGS=$(adb logcat -d -v time | grep -i "freshness" | wc -l)
if [ "$FRESHNESS_LOGS" -gt 0 ]; then
    echo "✅ Freshness modifier está ativo"
    echo "   Logs encontrados: $FRESHNESS_LOGS"
    echo ""
    echo "   Exemplos de aplicação:"
    adb logcat -d -v time | grep -i "freshness" | tail -5
else
    echo "❌ Freshness modifier NÃO está ativo"
    echo "   Isso pode explicar por que há muitos posts recentes"
fi

echo ""
echo "=========================================="
echo "6. Verificação de fetchHoursBack"
echo "=========================================="
echo ""

EXTENDED_LOGS=$(adb logcat -d -v time | grep -iE "(extended|fetchHoursBack|fetch_hours_back)" | wc -l)
if [ "$EXTENDED_LOGS" -gt 0 ]; then
    echo "✅ Extended mode (fetchHoursBack) está ativo"
    adb logcat -d -v time | grep -iE "(extended|fetchHoursBack)" | tail -3
else
    echo "❌ Extended mode NÃO está ativo"
    echo "   Sem fetchHoursBack, apenas posts recentes são buscados"
fi

echo ""
echo "=========================================="
echo "Análise Completa"
echo "=========================================="
