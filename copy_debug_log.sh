#!/bin/bash
# Script para copiar o arquivo de debug.log do app Android para o caminho de debug

APP_PACKAGE="org.joinmastodon.android"
DEVICE_LOG_PATH="/data/data/${APP_PACKAGE}/files/debug.log"
LOCAL_LOG_PATH="/home/mauriciobc/Documentos/Code/moshidon/.cursor/debug.log"

echo "Copiando arquivo de log do dispositivo..."
echo "Origem: ${DEVICE_LOG_PATH}"
echo "Destino: ${LOCAL_LOG_PATH}"

# Criar diretório de destino se não existir
mkdir -p "$(dirname "$LOCAL_LOG_PATH")"

# Copiar arquivo via ADB
adb shell "run-as ${APP_PACKAGE} cat ${DEVICE_LOG_PATH}" > "$LOCAL_LOG_PATH" 2>/dev/null

if [ $? -eq 0 ] && [ -s "$LOCAL_LOG_PATH" ]; then
    echo "✓ Arquivo de log copiado com sucesso!"
    echo "  Tamanho: $(wc -l < "$LOCAL_LOG_PATH") linhas"
else
    echo "✗ Erro ao copiar arquivo de log"
    echo "  Verifique se:"
    echo "  1. O dispositivo está conectado via ADB"
    echo "  2. O app foi executado e gerou logs"
    echo "  3. O arquivo existe no dispositivo"
    exit 1
fi
