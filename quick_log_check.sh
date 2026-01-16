#!/bin/bash
# Verificação rápida dos logs mais recentes relacionados ao Heat Filter

echo "=========================================="
echo "Verificação Rápida: Heat Filter = 0"
echo "=========================================="
echo ""

# Verificar se há logs recentes do Heat Filter
echo "1. Verificando logs do KitchenRanker (últimos 50):"
adb logcat -d -v time | grep -i "KitchenRanker" | grep -i "heat" | tail -20

echo ""
echo "2. Verificando logs de 'Off' ou '0':"
adb logcat -d -v time | grep -iE "(off|percentileThreshold.*0|keeping all)" | tail -10

echo ""
echo "3. Verificando logs de filtragem:"
adb logcat -d -v time | grep -iE "(logHeatFilter|filtered)" | tail -10

echo ""
echo "=========================================="
echo "Para captura contínua, execute:"
echo "  ./capture_heat_filter_zero_logs.sh"
echo "=========================================="
