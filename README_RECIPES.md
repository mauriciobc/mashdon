# 📖 Como Ler Receitas do Feed Chef no Emulador

Este guia explica como ler as receitas de feed criadas no app Moshidon diretamente do emulador Android ou decodificar links de compartilhamento.

## 🛠️ Pré-requisitos

1. **Emulador Android rodando** ou dispositivo físico conectado via USB
2. **ADB instalado e funcionando** (geralmente vem com o Android SDK)
3. **Python 3** (para o script Python) ou **bash** (para o script shell)

## 📋 Verificando se está tudo pronto

```bash
# Verifica se há dispositivos conectados
adb devices

# Verifica se o app está instalado
adb shell pm list packages | grep moshidon
```

## 🚀 Como Usar

### Opção 1: Ler Receitas do Emulador

#### Script Python (Recomendado)

O script Python é mais robusto e fácil de usar:

```bash
# Lista todas as contas que têm receitas
python3 read_recipes.py

# Lê receitas de uma conta específica
python3 read_recipes.py <account_id>
```

**Exemplo:**
```bash
python3 read_recipes.py ursal.zone_106461974410609533
```

#### Script Bash

```bash
# Lista todas as contas que têm receitas
./read_recipes.sh

# Lê receitas de uma conta específica
./read_recipes.sh <account_id>
```

**Exemplo:**
```bash
./read_recipes.sh ursal.zone_106461974410609533
```

### Opção 2: Decodificar Links de Compartilhamento

Quando você compartilha uma receita no app, ele gera um link como:
```
moshidon://feedchef?recipe=eyJkaWV0Ijp7...
```

Use o script `decode_recipe_link.py` para decodificar:

```bash
# Decodifica um link completo
python3 decode_recipe_link.py "moshidon://feedchef?recipe=eyJkaWV0Ijp7..."

# Ou apenas o base64
python3 decode_recipe_link.py "eyJkaWV0Ijp7..."
```

O script exibirá:
- 📝 Nome da receita
- 📦 Configurações do Pantry (scope, hashtags)
- 🥗 Filtros do Diet (alt text, palavras bloqueadas)
- 🍳 Configurações do Kitchen (ordenação, modificadores)
- 📄 JSON completo formatado

## 📊 O que o script faz?

1. **Conecta ao emulador** via ADB
2. **Acessa os SharedPreferences** do app (onde as receitas são armazenadas)
3. **Extrai o JSON** das receitas
4. **Salva em arquivo** `recipes_<account_id>.json` para fácil leitura
5. **Exibe um resumo** formatado no terminal

## 🔍 Encontrando o Account ID

Se você não souber o Account ID, o script pode listar todos os disponíveis:

```bash
python3 read_recipes.py
```

Isso mostrará algo como:
```
📦 Contas com receitas encontradas:
   - Account ID: 1234567890123456789
   - Account ID: 9876543210987654321
```

## 📝 Estrutura das Receitas

As receitas são salvas em formato JSON com a seguinte estrutura:

```json
[
  {
    "id": "uuid-v4-string",
    "meta": {
      "name": "Nome da Receita",
      "icon": "🧬",
      "author": "@usuario@instancia.social",
      "version": 1
    },
    "pantry": {
      "scope": "federated",
      "list_id": null,
      "hashtags_include": ["science", "tech"],
      "hashtags_exclude": [],
      "fetch_strategy": "mix"
    },
    "diet": {
      "hard_filters": {
        "must_have_media": false,
        "must_have_alt_text": true,
        "no_sensitive_media": true,
        "min_content_length": 20
      },
      "keyword_blocklist": ["politics", "crypto"]
    },
    "kitchen": {
      "base_sort": "score",
      "modifiers": [
        {
          "type": "freshness",
          "decay_minutes": 360
        },
        {
          "type": "connection",
          "bonus_score": 50
        },
        {
          "type": "heat",
          "percentile_threshold": 90
        }
      ]
    }
  }
]
```

## 🔧 Troubleshooting

### "Nenhum dispositivo/emulador conectado"

- Certifique-se de que o emulador está rodando
- Verifique se o ADB está funcionando: `adb devices`
- Tente reiniciar o servidor ADB: `adb kill-server && adb start-server`

### "Nenhuma receita encontrada"

- Certifique-se de que você já criou pelo menos uma receita no app
- Abra o app e vá em "Feed Chef" para criar uma receita
- Verifique se está usando o package name correto (pode variar entre `.debug`, `.nightly`, etc.)

### "Não foi possível ler o arquivo"

- O app precisa estar instalado no emulador
- Verifique se está usando o Account ID correto
- Tente reinstalar o app se necessário

### Package Name Incorreto

Se o script não encontrar as receitas, pode ser que o package name esteja diferente. Verifique qual está instalado:

```bash
adb shell pm list packages | grep moshidon
```

E então edite o script para usar o package name correto:
- `org.joinmastodon.android.moshinda` (release)
- `org.joinmastodon.android.moshinda.debug` (debug)
- `org.joinmastodon.android.moshinda.nightly` (nightly)

## 💡 Dicas Úteis

### Usar jq para filtrar receitas

Se você tem `jq` instalado, pode fazer queries interessantes:

```bash
# Ver apenas nomes das receitas
jq '.[].meta.name' recipes_1234567890123456789.json

# Filtrar receitas por scope
jq '.[] | select(.pantry.scope == "federated")' recipes_1234567890123456789.json

# Ver receitas com hashtags específicas
jq '.[] | select(.pantry.hashtags_include | contains(["science"]))' recipes_1234567890123456789.json
```

### Backup das Receitas

Você pode fazer backup de todas as receitas:

```bash
# Lista todas as contas
python3 read_recipes.py > accounts.txt

# Para cada conta, salva as receitas
for account in $(grep "Account ID:" accounts.txt | awk '{print $3}'); do
    python3 read_recipes.py $account
done
```

## 📚 Referências

- As receitas são armazenadas em `SharedPreferences` via `FeedRecipeStorage.java`
- O formato JSON segue o schema definido em `FeedRecipe.java`
- Para mais detalhes sobre a estrutura, veja `Feature.md`

