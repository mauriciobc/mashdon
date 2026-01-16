#!/bin/bash

# Script para verificar e diagnosticar problemas com o keystore de release

KEYSTORE_FILE="release_keystore.jks"
KEYSTORE_PATH="$(dirname "$0")/$KEYSTORE_FILE"

echo "🔍 Verificador de Keystore de Release - Moshidon"
echo "================================================"
echo ""

# Verificar se o keystore existe
if [ ! -f "$KEYSTORE_PATH" ]; then
    echo "❌ Erro: O keystore não existe em: $KEYSTORE_PATH"
    exit 1
fi

echo "✅ Keystore encontrado: $KEYSTORE_PATH"
echo ""

# Ler configurações do local.properties
LOCAL_PROPERTIES="$(cd "$(dirname "$0")/../.." && pwd)/local.properties"

if [ ! -f "$LOCAL_PROPERTIES" ]; then
    echo "❌ Erro: Arquivo local.properties não encontrado em: $LOCAL_PROPERTIES"
    echo "   Por favor, crie o arquivo com as credenciais."
    exit 1
fi

echo "✅ Arquivo local.properties encontrado"
echo ""

# Extrair propriedades (básico, sem espaços)
STORE_PASSWORD=$(grep "^RELEASE_SIGNING_STORE_PASSWORD=" "$LOCAL_PROPERTIES" | cut -d'=' -f2- | sed 's/^[[:space:]]*//;s/[[:space:]]*$//')
KEY_ALIAS=$(grep "^RELEASE_SIGNING_KEY_ALIAS=" "$LOCAL_PROPERTIES" | cut -d'=' -f2- | sed 's/^[[:space:]]*//;s/[[:space:]]*$//')
KEY_PASSWORD=$(grep "^RELEASE_SIGNING_KEY_PASSWORD=" "$LOCAL_PROPERTIES" | cut -d'=' -f2- | sed 's/^[[:space:]]*//;s/[[:space:]]*$//')

# Verificar se as propriedades foram encontradas
echo "📋 Propriedades lidas do local.properties:"
if [ -z "$STORE_PASSWORD" ]; then
    echo "   ❌ RELEASE_SIGNING_STORE_PASSWORD: NÃO ENCONTRADO"
else
    echo "   ✅ RELEASE_SIGNING_STORE_PASSWORD: ${#STORE_PASSWORD} caracteres"
fi

if [ -z "$KEY_ALIAS" ]; then
    echo "   ❌ RELEASE_SIGNING_KEY_ALIAS: NÃO ENCONTRADO"
else
    echo "   ✅ RELEASE_SIGNING_KEY_ALIAS: $KEY_ALIAS"
fi

if [ -z "$KEY_PASSWORD" ]; then
    echo "   ❌ RELEASE_SIGNING_KEY_PASSWORD: NÃO ENCONTRADO"
else
    echo "   ✅ RELEASE_SIGNING_KEY_PASSWORD: ${#KEY_PASSWORD} caracteres"
fi

echo ""

# Verificar informações básicas do keystore
if [ -z "$STORE_PASSWORD" ]; then
    echo "⚠️  Não é possível verificar o keystore sem a senha do store."
    echo "   Por favor, adicione RELEASE_SIGNING_STORE_PASSWORD ao local.properties"
    exit 1
fi

echo "🔐 Tentando verificar o keystore..."
echo ""

# Tentar listar as chaves do keystore
if keytool -list -v -keystore "$KEYSTORE_PATH" -storepass "$STORE_PASSWORD" > /dev/null 2>&1; then
    echo "✅ Senha do keystore está CORRETA"
    echo ""
    echo "📋 Chaves encontradas no keystore:"
    keytool -list -keystore "$KEYSTORE_PATH" -storepass "$STORE_PASSWORD" | grep -v "Warning:" | grep -v "^$"
    echo ""
    
    # Verificar se o alias existe
    if [ ! -z "$KEY_ALIAS" ]; then
        if keytool -list -keystore "$KEYSTORE_PATH" -storepass "$STORE_PASSWORD" | grep -q "$KEY_ALIAS"; then
            echo "✅ Alias '$KEY_ALIAS' encontrado no keystore"
            echo ""
            
            # Tentar verificar a senha da chave
            if [ ! -z "$KEY_PASSWORD" ]; then
                echo "🔐 Verificando senha da chave..."
                if keytool -list -keystore "$KEYSTORE_PATH" -storepass "$STORE_PASSWORD" -alias "$KEY_ALIAS" -keypass "$KEY_PASSWORD" > /dev/null 2>&1; then
                    echo "✅ Senha da chave está CORRETA"
                    echo ""
                    echo "✅ TUDO CORRETO! O keystore está configurado corretamente."
                    echo ""
                    echo "📝 Informações do keystore:"
                    keytool -list -v -keystore "$KEYSTORE_PATH" -storepass "$STORE_PASSWORD" -alias "$KEY_ALIAS" -keypass "$KEY_PASSWORD" | grep -E "(Alias name|Creation date|Entry type|Valid from|Valid until|Certificate fingerprints)" | head -10
                else
                    echo "❌ Senha da chave está INCORRETA"
                    echo ""
                    echo "💡 Solução: Verifique a propriedade RELEASE_SIGNING_KEY_PASSWORD no local.properties"
                    echo "   A senha da chave pode ser diferente da senha do keystore"
                    exit 1
                fi
            else
                echo "⚠️  Não é possível verificar a senha da chave sem RELEASE_SIGNING_KEY_PASSWORD"
            fi
        else
            echo "❌ Alias '$KEY_ALIAS' NÃO encontrado no keystore"
            echo ""
            echo "💡 Chaves disponíveis:"
            keytool -list -keystore "$KEYSTORE_PATH" -storepass "$STORE_PASSWORD" | grep -v "Warning:" | grep -v "^$" | grep -v "^Keystore"
            echo ""
            echo "💡 Solução: Verifique a propriedade RELEASE_SIGNING_KEY_ALIAS no local.properties"
            exit 1
        fi
    else
        echo "⚠️  Não é possível verificar o alias sem RELEASE_SIGNING_KEY_ALIAS"
    fi
else
    echo "❌ Senha do keystore está INCORRETA ou o keystore está corrompido"
    echo ""
    echo "💡 Possíveis causas:"
    echo "   1. A senha no local.properties está incorreta"
    echo "   2. O keystore foi corrompido"
    echo "   3. O arquivo não é um keystore válido"
    echo ""
    echo "💡 Solução:"
    echo "   1. Verifique RELEASE_SIGNING_STORE_PASSWORD no local.properties"
    echo "   2. Se necessário, gere um novo keystore: ./generate_release_keystore.sh"
    exit 1
fi
