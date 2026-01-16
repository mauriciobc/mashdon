#!/bin/bash
# Script para capturar logs do Extended Fetch após correção

echo "=== Captura de Logs: Extended Fetch + TimeBonus Adaptativo ==="
echo ""
echo "Instruções:"
echo "1. Abra o app no dispositivo"
echo "2. Navegue até a timeline da recipe 'Fed Trendy'"
echo "3. Faça pull-to-refresh para atualizar a timeline"
echo "4. Aguarde 15-20 segundos após o refresh"
echo "5. Pressione Ctrl+C para parar a captura"
echo ""
echo "Iniciando captura de logs em tempo real..."
echo ""

# Limpar logs antigos
adb logcat -c

# Capturar logs em tempo real
adb logcat -v time | grep -E "(FEED_TRACE|TimeBonus adaptativo|Extended fetch|Smart Decay|KITCHEN base_score|Pass 2|FeedEngine)" | tee /tmp/extended_fetch_test.log
