#!/bin/bash
# Script para capturar logs do recipe "Fed Trendy" em tempo real

LOG_FILE="fed_trendy_analysis_$(date +%Y%m%d_%H%M%S).log"

echo "=========================================="
echo "Capturando Logs: Recipe 'Fed Trendy'"
echo "=========================================="
echo ""
echo "Arquivo de log: $LOG_FILE"
echo ""
echo "INSTRUÇÕES:"
echo "  1. Deixe este script rodando"
echo "  2. No app, abra o recipe 'Fed Trendy'"
echo "  3. Aguarde o feed carregar completamente"
echo "  4. Pressione Ctrl+C para parar"
echo ""
echo "Este script captura:"
echo "  - Configuração do recipe"
echo "  - Processamento do Extended Mode (Two-Pass)"
echo "  - Distribuição de idade dos posts (ageHours)"
echo "  - Aplicação de modifiers (freshness, heat, etc)"
echo "  - Limitação de count"
echo ""
echo "=========================================="
echo ""

# Limpar logs anteriores
adb logcat -c

# Configurar níveis de log
adb shell setprop log.tag.FeedEngine DEBUG
adb shell setprop log.tag.KitchenRanker DEBUG
adb shell setprop log.tag.PantryFetcher DEBUG
adb shell setprop log.tag.FeedChefTimeline DEBUG

# Capturar logs
adb logcat -v time \
  FeedEngine:D \
  KitchenRanker:D \
  PantryFetcher:D \
  FeedChefTimeline:D \
  FeedChefDecisions:D \
  "*:S" \
  | tee "$LOG_FILE" \
  | grep --line-buffered -E "(PASS 1|PASS 2|Extended fetch|ageHours|freshness|heat filter|items size|count=|Fed Trendy|4ced2788)"

echo ""
echo "=========================================="
echo "Logs salvos em: $LOG_FILE"
echo ""
echo "Para analisar a distribuição de idade:"
echo "  grep 'ageHours' $LOG_FILE | grep -oP 'ageHours=\K[0-9.]+' | sort -n | uniq -c"
echo "=========================================="
