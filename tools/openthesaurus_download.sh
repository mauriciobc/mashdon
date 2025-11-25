#!/bin/bash
# Script para baixar dados do OpenThesaurus
# Licença: LGPL (mesma dos dados)

set -e

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
DATA_DIR="$SCRIPT_DIR/data/openthesaurus"
BASE_URL="https://www.openthesaurus.de"

echo "=== OpenThesaurus Download Script ==="
echo ""

# Criar diretório de dados
mkdir -p "$DATA_DIR"

# URLs identificadas
DUMP_URL="$BASE_URL/export/openthesaurus_dump.tar.bz2"
TEXT_URL="$BASE_URL/export/OpenThesaurus-Textversion.zip"

echo "URLs identificadas:"
echo "  Dump completo: $DUMP_URL"
echo "  Versão texto: $TEXT_URL"
echo ""

# Baixar dump completo (contém todos os dados)
echo "Baixando dump completo do OpenThesaurus..."
if command -v wget &> /dev/null; then
    wget -O "$DATA_DIR/openthesaurus_dump.tar.bz2" "$DUMP_URL" || {
        echo "Erro ao baixar com wget, tentando curl..."
        curl -L -o "$DATA_DIR/openthesaurus_dump.tar.bz2" "$DUMP_URL"
    }
elif command -v curl &> /dev/null; then
    curl -L -o "$DATA_DIR/openthesaurus_dump.tar.bz2" "$DUMP_URL"
else
    echo "Erro: wget ou curl não encontrado"
    exit 1
fi

# Verificar se download foi bem-sucedido
if [ ! -f "$DATA_DIR/openthesaurus_dump.tar.bz2" ]; then
    echo "Erro: Download falhou"
    exit 1
fi

FILE_SIZE=$(du -h "$DATA_DIR/openthesaurus_dump.tar.bz2" | cut -f1)
echo "✓ Dump baixado: $FILE_SIZE"
echo ""

# Extrair dump
echo "Extraindo dump..."
cd "$DATA_DIR"
tar -xjf openthesaurus_dump.tar.bz2 || {
    echo "Erro ao extrair. Verificando se é necessário bzip2..."
    bzip2 -d openthesaurus_dump.tar.bz2
    tar -xf openthesaurus_dump.tar
}

echo "✓ Extração concluída"
echo ""

# Listar arquivos extraídos
echo "Arquivos extraídos:"
ls -lh "$DATA_DIR" | grep -v "^d" | tail -n +2
echo ""

# Verificar formato (SQL, XML, ou texto)
if [ -f "$DATA_DIR"/*.sql ]; then
    SQL_FILE=$(ls "$DATA_DIR"/*.sql | head -1)
    echo "Formato identificado: SQL"
    echo "Arquivo: $SQL_FILE"
    echo "Tamanho: $(du -h "$SQL_FILE" | cut -f1)"
elif [ -f "$DATA_DIR"/*.xml ]; then
    XML_FILE=$(ls "$DATA_DIR"/*.xml | head -1)
    echo "Formato identificado: XML"
    echo "Arquivo: $XML_FILE"
    echo "Tamanho: $(du -h "$XML_FILE" | cut -f1)"
else
    echo "Formato: Outro (verificar manualmente)"
fi

echo ""
echo "=== Download concluído ==="
echo "Dados salvos em: $DATA_DIR"

