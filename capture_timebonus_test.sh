#!/bin/bash
# Script para capturar logs de validação do TimeBonus Adaptativo

echo "=== Captura de Logs: TimeBonus Adaptativo ==="
echo ""
echo "Instruções:"
echo "1. Abra o app no dispositivo"
echo "2. Navegue até a timeline da recipe 'Fed Trendy'"
echo "3. Faça pull-to-refresh para atualizar a timeline"
echo "4. Aguarde 10 segundos após o refresh"
echo "5. Pressione Ctrl+C para parar a captura"
echo ""
echo "Iniciando captura de logs..."
echo ""

# Limpar logs antigos
adb logcat -c

# Capturar logs em tempo real
adb logcat -v time | grep -E "(TimeBonus adaptativo|KITCHEN base_score|Extended fetch|Smart Decay|FeedEngine|KitchenRanker)" | tee /tmp/timebonus_test.log
