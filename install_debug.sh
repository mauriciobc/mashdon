#!/bin/bash
# Script para instalar a versão debug no dispositivo Android

APK_PATH="mastodon/build/outputs/apk/debug/moshidon-debug.apk"

echo "🔍 Verificando dispositivos conectados..."
DEVICES=$(adb devices | grep -v "List" | grep "device$" | wc -l)

if [ "$DEVICES" -eq 0 ]; then
    echo "❌ Nenhum dispositivo conectado!"
    echo ""
    echo "Por favor:"
    echo "1. Conecte seu dispositivo Android via USB"
    echo "2. Ative 'Depuração USB' nas opções de desenvolvedor"
    echo "3. Execute este script novamente: ./install_debug.sh"
    exit 1
fi

echo "✅ Dispositivo encontrado!"
echo ""
echo "📦 Instalando APK debug..."
adb install -r "$APK_PATH"

if [ $? -eq 0 ]; then
    echo ""
    echo "✅ Instalação concluída com sucesso!"
    echo ""
    echo "O app foi atualizado com as novas funcionalidades:"
    echo "  - Re-ranking híbrido (More Like This)"
    echo "  - Cache de similaridade"
    echo "  - Telemetria de relevância"
else
    echo ""
    echo "❌ Falha na instalação. Verifique se:"
    echo "  - O dispositivo está conectado"
    echo "  - A depuração USB está ativada"
    echo "  - O dispositivo permite instalação de apps desconhecidos"
fi
