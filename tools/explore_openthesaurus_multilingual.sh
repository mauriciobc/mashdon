#!/bin/bash
# Script para explorar fontes multilíngues do OpenThesaurus

echo "=== Exploração de Fontes Multilíngues do OpenThesaurus ==="
echo ""

BASE_URL="https://www.openthesaurus.de"
EXPORT_URL="${BASE_URL}/export"

echo "1. Verificando página de export..."
echo "   URL: ${EXPORT_URL}"
echo ""

# Tentar baixar página de export para ver links disponíveis
echo "2. Analisando página de export..."
curl -s "${EXPORT_URL}" | grep -i "href\|download\|export" | head -20

echo ""
echo "3. URLs conhecidas para verificar:"
echo "   - Dump principal: ${EXPORT_URL}/openthesaurus_dump.tar.bz2"
echo "   - Versão texto: ${EXPORT_URL}/OpenThesaurus-Textversion.zip"
echo ""

# Verificar se há dumps por idioma
LANGUAGES=("pt" "pt-BR" "pt-PT" "en" "de" "es" "fr" "nl" "pl" "sk" "sl" "el" "no")

echo "4. Verificando dumps por idioma..."
for lang in "${LANGUAGES[@]}"; do
    echo -n "   Verificando ${lang}... "
    if curl -s --head "${EXPORT_URL}/openthesaurus_${lang}_dump.tar.bz2" | head -1 | grep -q "200 OK"; then
        echo "✓ ENCONTRADO"
    else
        echo "✗ não encontrado"
    fi
done

echo ""
echo "5. Verificando API REST..."
API_URL="${BASE_URL}/synonyme/suche"
echo "   URL base da API: ${API_URL}"
echo "   Testando consulta de exemplo..."
curl -s "${API_URL}?q=cat&format=application/json" | head -5

echo ""
echo "6. Verificando repositórios GitHub relacionados..."
echo "   Buscando: openthesaurus github"
echo "   (Execute manualmente: https://github.com/search?q=openthesaurus)"

echo ""
echo "=== Exploração concluída ==="
echo ""
echo "Próximos passos:"
echo "1. Verificar manualmente a página ${EXPORT_URL}"
echo "2. Testar API REST para consultas dinâmicas"
echo "3. Buscar repositórios GitHub por idioma"
echo "4. Verificar se há projetos separados (ex: OpenThesaurus-PT)"

