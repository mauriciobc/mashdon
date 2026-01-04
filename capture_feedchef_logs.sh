#!/bin/bash
# Script para capturar logs do Feed Chef, especialmente FeedChef_Sim

LOG_FILE="feedchef_logs_$(date +%Y%m%d_%H%M%S).txt"
TAG_FILTER="FeedChef_Sim:D FeedEngine:D FeedEngineImpl:D"

echo "=========================================="
echo "Capturando logs do Feed Chef"
echo "Arquivo: $LOG_FILE"
echo "Tags: $TAG_FILTER"
echo ""
echo "Para parar, pressione Ctrl+C"
echo "=========================================="
echo ""

# Limpar buffer de logs antigos
adb logcat -c

# Capturar logs
adb logcat -s $TAG_FILTER | tee "$LOG_FILE"
