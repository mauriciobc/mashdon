#!/bin/bash
# Script específico para capturar logs de validação do Heat Filter = 0

LOG_FILE="heat_filter_zero_validation_$(date +%Y%m%d_%H%M%S).log"

echo "=========================================="
echo "Capturando Logs: Heat Filter = 0"
echo "=========================================="
echo ""
echo "Arquivo de log: $LOG_FILE"
echo ""
echo "Este script captura logs específicos para validar:"
echo "  1. UI mostra 'Off (Reorder Only)' quando slider = 0"
echo "  2. KitchenRanker detecta percentileThreshold = 0"
echo "  3. Todos os posts são mantidos (0 filtrados)"
echo "  4. Logs mostram 'Keeping all X posts'"
echo ""
echo "INSTRUÇÕES:"
echo "  1. Deixe este script rodando"
echo "  2. No app, configure Heat Filter = 0"
echo "  3. Crie/abra um feed com essa configuração"
echo "  4. Pressione Ctrl+C para parar"
echo ""
echo "=========================================="
echo ""

# Limpar logs anteriores
adb logcat -c

# Configurar níveis de log
adb shell setprop log.tag.KitchenRanker DEBUG
adb shell setprop log.tag.FeedEngine DEBUG
adb shell setprop log.tag.FeedChefBuilderFragment DEBUG

# Capturar logs com filtros específicos
adb logcat -v time \
  KitchenRanker:D \
  FeedEngine:D \
  FeedChefBuilderFragment:D \
  FeedChefTimelineFragment:D \
  FeedChefDecisions:D \
  "*:S" \
  | tee "$LOG_FILE" \
  | grep --line-buffered -E "(Heat Filter|percentileThreshold|Off.*Reorder|Keeping all|logHeatFilter|applyHeatFilterForModifier)"

echo ""
echo "=========================================="
echo "Logs salvos em: $LOG_FILE"
echo "=========================================="
