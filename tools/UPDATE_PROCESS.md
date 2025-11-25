# Processo de Atualização do Banco de Dados de Sinônimos

Este documento descreve o processo para atualizar o arquivo `synonyms.json` usado pelo `SynonymDatabase` no Moshidon.

## Visão Geral

O banco de dados de sinônimos é usado para expandir consultas de busca semântica com suporte multilíngue. Ele contém:
- **Dados em inglês**: Extraídos do OpenThesaurus (LGPL)
- **Dados em alemão**: Extraídos do OpenThesaurus (LGPL)
- **Dados em português**: Mantidos manualmente

O sistema suporta dois formatos:
- **Formato monolíngue legado**: Compatível com versões antigas
- **Formato multilíngue**: Estrutura organizada por idioma (recomendado)

## Fontes de Dados

### OpenThesaurus (Inglês e Alemão)

- **URL**: https://www.openthesaurus.de/export/openthesaurus_dump.tar.bz2
- **Licença**: LGPL
- **Idiomas**: Alemão (de) e Inglês (en)
- **Formato**: Dump SQL (MySQL)

**Nota**: OpenThesaurus não possui dados em português. Os dados em português devem ser mantidos manualmente.

## Processo de Atualização

### 1. Preparação

```bash
cd /home/mauriciobc/Documentos/Code/moshidon
```

### 2. Fazer Backup

```bash
cp mastodon/src/main/res/raw/synonyms.json mastodon/src/main/res/raw/synonyms.json.backup
```

### 3. Baixar Dados do OpenThesaurus (Opcional)

Se quiser atualizar os dados em inglês:

```bash
# Baixar dump
./tools/openthesaurus_download.sh

# O arquivo será salvo em: tools/data/openthesaurus/openthesaurus_dump.sql
```

### 4. Converter Dados do OpenThesaurus

#### Modo Multilíngue (Recomendado)

```bash
# Converter todos os idiomas disponíveis de uma vez
python3 tools/openthesaurus_converter.py \
  --input tools/data/openthesaurus/openthesaurus_dump.sql \
  --output mastodon/src/main/res/raw/synonyms.json \
  --multilingual \
  --max-synonyms 15 \
  --merge-existing

# Ou especificar idiomas específicos
python3 tools/openthesaurus_converter.py \
  --input tools/data/openthesaurus/openthesaurus_dump.sql \
  --output mastodon/src/main/res/raw/synonyms.json \
  --languages en,de \
  --max-synonyms 15 \
  --merge-existing
```

#### Modo Monolíngue (Compatibilidade)

```bash
# Converter apenas um idioma
python3 tools/openthesaurus_converter.py \
  --input tools/data/openthesaurus/openthesaurus_dump.sql \
  --output mastodon/src/main/res/raw/synonyms.json \
  --language en \
  --max-synonyms 15 \
  --merge-existing
```

**Parâmetros:**
- `--input`: Caminho para o dump SQL do OpenThesaurus
- `--output`: Caminho para o arquivo JSON de saída
- `--language`: Idioma a processar (`en` ou `de`) - modo monolíngue
- `--languages`: Lista de idiomas separados por vírgula (ex: `en,de`) - modo multilíngue
- `--multilingual`: Processa todos os idiomas disponíveis no dump
- `--max-synonyms`: Número máximo de sinônimos por termo (padrão: 20)
- `--merge-existing`: Mesclar com arquivo JSON existente (preserva dados manuais)

### 5. Migrar para Formato Multilíngue (Opcional)

Se você tem um arquivo no formato monolíngue legado e quer migrar para multilíngue:

```bash
python3 tools/migrate_to_multilingual.py \
  --input mastodon/src/main/res/raw/synonyms.json \
  --output mastodon/src/main/res/raw/synonyms.json \
  --validate
```

O script:
- Detecta automaticamente o idioma de cada termo
- Separa termos por idioma
- Cria backup automático
- Valida a migração

### 6. Adicionar/Editar Dados em Português (Manual)

#### Formato Multilíngue (Recomendado)

Edite manualmente o arquivo `mastodon/src/main/res/raw/synonyms.json`:

```json
{
  "_metadata": {
    "languages": ["pt", "en", "de"],
    "license": "LGPL + Manual",
    "source": "OpenThesaurus + Manual",
    "last_updated": "2025-01-25",
    "format": "multilingual"
  },
  "pt": {
    "gato": ["felino", "gatinho"],
    "cachorro": ["cão", "doguinho"]
  },
  "en": {
    "cat": ["kitty", "feline"],
    "dog": ["puppy", "canine"]
  },
  "de": {
    "katze": ["kater"],
    "hund": ["köter"]
  }
}
```

#### Formato Monolíngue Legado (Compatibilidade)

```json
{
  "_license": "LGPL (dados OpenThesaurus) + Manual (português)",
  "_source": "OpenThesaurus (https://www.openthesaurus.de/) + Manual",
  "_note": "Dados processados e convertidos. Inglês do OpenThesaurus (LGPL), português mantido manualmente.",
  "_last_updated": "2025-11-25",
  "gato": ["felino", "gatinho", "cat"],
  "cachorro": ["cão", "doguinho", "dog"],
  ...
}
```

**Formato:**
- **Multilíngue**: `{idioma: {termo: [sinônimos]}}`
- **Monolíngue**: `{termo: [sinônimos]}`
- Chave: termo principal (lowercase)
- Valor: array de sinônimos (lowercase)

### 6. Validar Arquivo JSON

```bash
python3 tools/test_converter.py mastodon/src/main/res/raw/synonyms.json
```

O script verifica:
- ✅ JSON válido
- ✅ Estrutura correta
- ✅ Tipos de dados corretos
- ✅ Sem duplicatas
- ✅ Encoding UTF-8

### 7. Testar no App

1. Compile o app: `./gradlew assembleDebug`
2. Instale e teste a busca semântica
3. Verifique logs: `adb logcat | grep SynonymDatabase`

## Estrutura do Arquivo JSON

### Formato Multilíngue (Recomendado)

```json
{
  "_metadata": {
    "languages": ["pt", "en", "de"],
    "license": "LGPL + Manual",
    "source": "OpenThesaurus + Manual",
    "last_updated": "YYYY-MM-DD",
    "format": "multilingual"
  },
  "pt": {
    "gato": ["felino", "gatinho"],
    "cachorro": ["cão"]
  },
  "en": {
    "cat": ["kitty", "feline"],
    "dog": ["puppy"]
  },
  "de": {
    "katze": ["kater"],
    "hund": ["köter"]
  }
}
```

### Formato Monolíngue Legado (Compatibilidade)

```json
{
  "_license": "LGPL (dados OpenThesaurus) + Manual (português)",
  "_source": "OpenThesaurus (https://www.openthesaurus.de/) + Manual",
  "_note": "...",
  "_last_updated": "YYYY-MM-DD",
  "termo_chave": ["sinonimo1", "sinonimo2", "sinonimo3"],
  "outra_palavra": ["sinonimo_a", "sinonimo_b"]
}
```

**Regras:**
- Campos começando com `_` são metadados
- Formato multilíngue: chaves de idioma (`pt`, `en`, `de`) no nível raiz
- Formato monolíngue: termos diretamente no nível raiz
- Todos os termos devem estar em lowercase
- Sinônimos são bidirecionais (se A é sinônimo de B, B é sinônimo de A)
- Um termo não deve estar na própria lista de sinônimos
- O sistema detecta automaticamente o formato ao carregar

## Manutenção

### Adicionar Novos Termos

1. Edite `synonyms.json` manualmente
2. Execute `test_converter.py` para validar
3. Teste no app

### Atualizar Dados do OpenThesaurus

1. Execute `openthesaurus_download.sh` para baixar nova versão
2. Execute `openthesaurus_converter.py` com `--merge-existing`
3. Valide com `test_converter.py`
4. Teste no app

### Limpar Duplicatas

O script `test_converter.py` detecta duplicatas. Para corrigir:

```python
import json

with open('mastodon/src/main/res/raw/synonyms.json', 'r', encoding='utf-8') as f:
    data = json.load(f)

# Remover campos de metadados
metadata = {k: v for k, v in data.items() if k.startswith('_')}
terms = {k: v for k, v in data.items() if not k.startswith('_')}

# Limpar duplicatas e remover termo da própria lista
for term, synonyms in terms.items():
    if term in synonyms:
        synonyms.remove(term)
    terms[term] = list(set(synonyms))  # Remove duplicatas

# Reconstruir
data = {**metadata, **terms}

with open('mastodon/src/main/res/raw/synonyms.json', 'w', encoding='utf-8') as f:
    json.dump(data, f, ensure_ascii=False, indent=2)
```

## Troubleshooting

### Erro: "synonyms.json not found in resources"

Verifique se o arquivo está em `mastodon/src/main/res/raw/synonyms.json` e se o nome do recurso está correto no código.

### Erro: "JSON inválido"

Execute `test_converter.py` para identificar o problema. Comum: vírgulas extras, chaves não fechadas.

### Performance: Carregamento lento

O arquivo atual (~2.3 KB) é pequeno. Se crescer muito (>1 MB), considere:
- **Lazy loading**: O sistema já suporta carregamento por idioma sob demanda
- **Cache em memória**: Implementado automaticamente
- **Compressão do JSON**: Considerar se arquivo >5MB
- **Formato multilíngue**: Permite carregar apenas idiomas necessários

### Migração de Formato

Para migrar de formato monolíngue para multilíngue:

```bash
python3 tools/migrate_to_multilingual.py \
  --input mastodon/src/main/res/raw/synonyms.json \
  --output mastodon/src/main/res/raw/synonyms.json \
  --validate
```

O script cria backup automático antes de migrar.

## Licença e Atribuição

- **OpenThesaurus**: LGPL - https://www.openthesaurus.de/
- **Dados manuais**: Mantidos pela comunidade Moshidon

Atribuição deve ser mantida no código (`SynonymDatabase.java`) e no README.

