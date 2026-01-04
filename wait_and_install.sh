#!/bin/bash
# Script que aguarda dispositivo conectar e instala automaticamente

APK_PATH="mastodon/build/outputs/apk/debug/moshidon-debug.apk"

echo "🔍 Aguardando dispositivo Android conectar..."
echo ""
echo "Por favor:"
echo "1. Conecte seu dispositivo via USB"
echo "2. Ative 'Depuração USB' nas opções de desenvolvedor"
echo "3. Autorize este computador no popup do dispositivo"
echo ""
echo "Aguardando conexão..."

# Aguarda até encontrar um dispositivo
while true; do
    DEVICES=$(adb devices | grep -v "List" | grep "device$" | wc -l)
    
    if [ "$DEVICES" -gt 0 ]; then
        echo ""
        echo "✅ Dispositivo detectado!"
        DEVICE_INFO=$(adb devices -l | grep "device$" | head -1)
        echo "   $DEVICE_INFO"
        echo ""
        
        echo "📦 Instalando APK debug..."
        adb install -r "$APK_PATH"
        
        if [ $? -eq 0 ]; then
            echo ""
            echo "✅ Instalação concluída com sucesso!"
            echo ""
            echo "O app foi atualizado com as novas funcionalidades:"
            echo "  ✨ Re-ranking híbrido (More Like This)"
            echo "  ⚡ Cache de similaridade"
            echo "  📊 Telemetria de relevância"
            exit 0
        else
            echo ""
            echo "❌ Falha na instalação. Tentando novamente em 2 segundos..."
            sleep 2
        fi
    else
        # Mostra um ponto a cada 3 segundos para indicar que está aguardando
        sleep 3
        echo -n "."
    fi
done
