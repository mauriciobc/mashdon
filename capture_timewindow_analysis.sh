#!/bin/bash
# Script para capturar logs de timewindow para análise
# Focado em Extended Fetch do Feed Chef 'Fed Trendy' e Algorithmic timeline

LOG_FILE="timewindow_analysis_$(date +%Y%m%d_%H%M%S).log"

echo "=========================================="
echo "Captura de Logs: Análise de Timewindow"
echo "=========================================="
echo ""
echo "Arquivo de log: $LOG_FILE"
echo ""
echo "INSTRUÇÕES:"
echo "  1. Deixe este script rodando"
echo "  2. No app, abra a timeline Algorithmic"
echo "  3. Faça pull-to-refresh e aguarde carregar"
echo "  4. Depois, abra o recipe 'Fed Trendy' (Feed Chef)"
echo "  5. Faça pull-to-refresh e aguarde carregar"
echo "  6. Pressione Ctrl+C para parar"
echo ""
echo "Este script captura:"
echo "  - Logs do Extended Fetch (Feed Chef)"
echo "  - Logs do Algorithmic Timeline"
echo "  - Distribuição de idade dos posts (ageHours)"
echo "  - Janela temporal coberta pelos posts"
echo ""
echo "NOTA: Logs NÃO serão limpos antes da captura"
echo "=========================================="
echo ""

# NÃO limpar logs (conforme solicitado pelo usuário)
# adb logcat -c  <-- REMOVIDO

# Configurar níveis de log
adb shell setprop log.tag.FeedEngine DEBUG 2>/dev/null
adb shell setprop log.tag.KitchenRanker VERBOSE 2>/dev/null
adb shell setprop log.tag.PantryFetcher DEBUG 2>/dev/null
adb shell setprop log.tag.AlgoTimeline DEBUG 2>/dev/null
adb shell setprop log.tag.TrendAnalyzer DEBUG 2>/dev/null

# Capturar logs (VERBOSE para KitchenRanker para pegar base_score logs)
# Primeiro, capturar logs VERBOSE do buffer atual
echo "Capturando logs VERBOSE do buffer atual..."
adb logcat -d -v time KitchenRanker:V "*:S" | grep "KITCHEN base_score" >> "$LOG_FILE" 2>/dev/null || true

# Agora capturar logs em tempo real
echo "Capturando logs em tempo real..."
adb logcat -v time \
  FeedEngine:D \
  KitchenRanker:V \
  PantryFetcher:D \
  AlgoTimeline:D \
  TrendAnalyzer:D \
  FeedChefTimeline:D \
  "*:S" \
  | tee -a "$LOG_FILE" \
  | grep --line-buffered -E "(PASS 1|PASS 2|Extended fetch|Extended Mode|ageHours|KITCHEN base_score|AlgoTimeline|TrendAnalyzer|FEED_TRACE|fetchHoursBack|Smart Decay|TimeBonus|Fed Trendy)"

echo ""
echo "=========================================="
echo "Logs salvos em: $LOG_FILE"
echo ""
echo "Para analisar:"
echo "  ./analyze_timewindow_analysis.sh $LOG_FILE"
echo "=========================================="
