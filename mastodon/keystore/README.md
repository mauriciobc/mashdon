# 🔐 Configuração do Keystore de Release

Este diretório contém os keystores usados para assinar os APKs de produção do Moshidon.

## ⚠️ IMPORTANTE: Segurança do Keystore

**FAÇA BACKUP DO KEYSTORE DE RELEASE!**

- Sem o keystore de release, você **NÃO poderá atualizar** o app na Google Play Store
- Guarde uma cópia segura em um local confiável
- **NUNCA** faça commit do keystore ou senhas no git
- Adicione `keystore/*.jks` ao `.gitignore` (já está configurado)

## 📋 Gerando o Keystore de Release

### Opção 1: Usando o Script Automático (Recomendado)

```bash
cd mastodon/keystore
./generate_release_keystore.sh
```

O script irá:
1. Solicitar as informações necessárias
2. Gerar o keystore `release_keystore.jks`
3. Fornecer instruções para atualizar o `local.properties`

### Opção 2: Gerando Manualmente

Se preferir gerar manualmente:

```bash
cd mastodon/keystore

keytool -genkeypair -v \
    -keystore release_keystore.jks \
    -alias moshidon-release \
    -keyalg RSA \
    -keysize 2048 \
    -validity 10000 \
    -storepass SUA_SENHA_KEYSTORE \
    -keypass SUA_SENHA_CHAVE \
    -dname "CN=Seu Nome, OU=Unidade, O=Organização, L=Cidade, ST=Estado, C=BR"
```

## 🔧 Configurando as Credenciais

Após gerar o keystore, adicione as seguintes propriedades ao arquivo `local.properties` na raiz do projeto:

```properties
RELEASE_SIGNING_STORE_PASSWORD=sua_senha_do_keystore
RELEASE_SIGNING_KEY_ALIAS=moshidon-release
RELEASE_SIGNING_KEY_PASSWORD=sua_senha_da_chave
```

### Alternativa: Variáveis de Ambiente

Você também pode usar variáveis de ambiente em vez de `local.properties`:

```bash
export RELEASE_SIGNING_STORE_PASSWORD=sua_senha_do_keystore
export RELEASE_SIGNING_KEY_ALIAS=moshidon-release
export RELEASE_SIGNING_KEY_PASSWORD=sua_senha_da_chave
```

## 🏗️ Build de Release Assinado

Depois de configurar o keystore, você pode gerar um APK de release assinado:

```bash
./gradlew assembleRelease
```

O APK assinado será gerado em:
```
mastodon/build/outputs/apk/release/moshidon-release.apk
```

## 🔍 Verificando o Keystore

Para verificar informações do keystore:

```bash
keytool -list -v -keystore mastodon/keystore/release_keystore.jks
```

## 📝 Notas

- **Alias padrão:** `moshidon-release`
- **Validade padrão:** 10000 dias (~27 anos)
- **Algoritmo:** RSA 2048 bits
- O keystore só será usado se existir o arquivo `keystore/release_keystore.jks`
- Se o keystore não existir, o APK será gerado sem assinatura (unsigned)

## 🆘 Problemas Comuns

### Erro: "Keystore was tampered with, or password was incorrect"
- Verifique se as senhas no `local.properties` estão corretas
- Certifique-se de não ter espaços extras ou caracteres especiais incorretos

### Erro: "Alias does not exist"
- Verifique se o alias no `local.properties` corresponde ao usado ao criar o keystore
- O alias padrão é `moshidon-release`

### APK gerado não está assinado
- Verifique se o arquivo `keystore/release_keystore.jks` existe
- Verifique se as credenciais no `local.properties` estão corretas
- Execute `./gradlew clean` e tente novamente
