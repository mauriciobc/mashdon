#!/bin/bash
# Script para coletar logs relacionados ao Heat Filter = 0
# Uso: ./collect_heat_filter_logs.sh

echo "=========================================="
echo "Coletando logs do Heat Filter = 0"
echo "=========================================="
echo ""
echo "Este script irá capturar logs relacionados a:"
echo "  - KitchenRanker (Heat Filter)"
echo "  - FeedEngine (processamento de feed)"
echo "  - FeedChefBuilderFragment (UI do slider)"
echo ""
echo "Pressione Ctrl+C para parar a coleta"
echo ""
echo "=========================================="
echo ""

# Limpar logs anteriores
adb logcat -c

# Coletar logs com filtros específicos
adb logcat -v time \
  KitchenRanker:D \
  FeedEngine:D \
  FeedChefBuilderFragment:D \
  FeedChefTimelineFragment:D \
  "*:S" \
  | tee heat_filter_logs_$(date +%Y%m%d_%H%M%S).txt
