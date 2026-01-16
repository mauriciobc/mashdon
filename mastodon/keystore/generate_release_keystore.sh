#!/bin/bash

# Script para gerar keystore de release do Moshidon
# 
# Este script gera um keystore para assinar APKs de release.
# IMPORTANTE: Mantenha este keystore seguro e faça backup!
# Sem ele, você não poderá atualizar o app na Google Play Store.

KEYSTORE_FILE="release_keystore.jks"
KEYSTORE_PATH="$(dirname "$0")/$KEYSTORE_FILE"
ALIAS="moshidon-release"

echo "🔐 Gerador de Keystore de Release - Moshidon"
echo "=============================================="
echo ""

# Verificar se o keystore já existe
if [ -f "$KEYSTORE_PATH" ]; then
    echo "⚠️  AVISO: Um keystore já existe em: $KEYSTORE_PATH"
    read -p "Deseja sobrescrever? (digite 'sim' para confirmar): " overwrite
    if [ "$overwrite" != "sim" ]; then
        echo "Operação cancelada."
        exit 1
    fi
    rm "$KEYSTORE_PATH"
fi

# Solicitar informações do usuário
echo "Por favor, forneça as informações para o keystore:"
echo ""

read -sp "Digite a senha do keystore (será ocultada): " KEYSTORE_PASSWORD
echo ""
read -sp "Confirme a senha do keystore: " KEYSTORE_PASSWORD_CONFIRM
echo ""

if [ "$KEYSTORE_PASSWORD" != "$KEYSTORE_PASSWORD_CONFIRM" ]; then
    echo "❌ Erro: As senhas não coincidem!"
    exit 1
fi

read -sp "Digite a senha da chave (pode ser a mesma do keystore): " KEY_PASSWORD
echo ""

read -p "Nome e sobrenome (CN): " CN
read -p "Unidade organizacional (OU): " OU
read -p "Organização (O): " O
read -p "Cidade ou localidade (L): " L
read -p "Estado ou província (ST): " ST
read -p "Código do país (2 letras, ex: BR): " C

# Validação básica
if [ -z "$KEYSTORE_PASSWORD" ] || [ -z "$CN" ] || [ -z "$C" ]; then
    echo "❌ Erro: CN, código do país e senha são obrigatórios!"
    exit 1
fi

# Gerar o keystore
echo ""
echo "Gerando keystore..."
keytool -genkeypair -v \
    -keystore "$KEYSTORE_PATH" \
    -alias "$ALIAS" \
    -keyalg RSA \
    -keysize 2048 \
    -validity 10000 \
    -storepass "$KEYSTORE_PASSWORD" \
    -keypass "$KEY_PASSWORD" \
    -dname "CN=$CN, OU=$OU, O=$O, L=$L, ST=$ST, C=$C"

if [ $? -eq 0 ]; then
    echo ""
    echo "✅ Keystore gerado com sucesso!"
    echo ""
    echo "📁 Localização: $KEYSTORE_PATH"
    echo "🏷️  Alias: $ALIAS"
    echo "⏰ Válido por: 10000 dias (~27 anos)"
    echo ""
    echo "📝 PRÓXIMOS PASSOS:"
    echo ""
    echo "1. Adicione as seguintes propriedades ao arquivo local.properties:"
    echo ""
    echo "   RELEASE_SIGNING_STORE_PASSWORD=$KEYSTORE_PASSWORD"
    echo "   RELEASE_SIGNING_KEY_ALIAS=$ALIAS"
    echo "   RELEASE_SIGNING_KEY_PASSWORD=$KEY_PASSWORD"
    echo ""
    echo "2. IMPORTANTE: Faça backup deste keystore!"
    echo "   Sem ele, você não poderá atualizar o app na Play Store."
    echo ""
    echo "3. Execute: ./gradlew assembleRelease"
    echo ""
else
    echo ""
    echo "❌ Erro ao gerar keystore!"
    exit 1
fi
