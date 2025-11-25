# Fontes de Dados OpenThesaurus - Análise Multilíngue

## Data de Exploração
2025-01-25

## URLs Identificadas

### Dump Principal
- **URL**: https://www.openthesaurus.de/export/openthesaurus_dump.tar.bz2
- **Formato**: Tar.bz2 (contém dump SQL MySQL)
- **Idiomas no Dump**: 
  - Alemão (de): ~200,313 termos
  - Inglês (en): 3 termos (praticamente vazio)
- **Português**: ❌ Não disponível no dump

### API REST
- **URL Base**: https://www.openthesaurus.de/synonyme/suche
- **Formato de Resposta**: JSON
- **Exemplo**: `https://www.openthesaurus.de/synonyme/suche?q=termo&format=application/json`
- **Idiomas Suportados**: Apenas alemão (retorna sinônimos em alemão mesmo para termos em outros idiomas)
- **Limitação**: API não suporta consultas multilíngues diretamente

### Outros Formatos Disponíveis
- **Versão Texto**: https://www.openthesaurus.de/export/OpenThesaurus-Textversion.zip
  - Formato: ZIP (texto simples para OpenOffice/LibreOffice)
  - Idioma: Alemão
  
- **OXT Alemão**: https://www.openthesaurus.de/export/Deutscher-Thesaurus.oxt
- **OXT Suíço**: https://www.openthesaurus.de/export/Schweizer-Thesaurus.oxt

## Análise do Dump SQL

### Tabela `language`
```sql
INSERT INTO `language` VALUES 
  (1,0,'English','en','\0'),
  (2,0,'German','de','\0');
```

**Conclusão**: O dump contém apenas 2 idiomas, sendo o alemão o principal.

### Estrutura de Dados
- **Tabela `synset`**: Conjuntos de sinônimos (conceitos)
- **Tabela `term`**: Termos individuais ligados a synsets
- **Relacionamento**: `term.synset_id` → `synset.id`
- **Filtro por Idioma**: `term.language_id` → `language.id`

## Projetos Relacionados

### OpenThesaurus em Outros Idiomas
- **Esloveno**: Mencionado no site oficial (https://www.openthesaurus.de/about)
- **Português**: ❌ Não encontrado
- **Repositórios GitHub**: Verificar manualmente em https://github.com/search?q=openthesaurus

## Estratégia para Português

Como o OpenThesaurus não possui dados em português:

1. **Manter dados manuais existentes** em `synonyms.json`
2. **Usar API REST dinamicamente** (se implementado no futuro)
3. **Considerar contribuir** com dados em português para o projeto OpenThesaurus

## Próximos Passos

1. ✅ Explorar site e API - Concluído
2. ✅ Analisar dump SQL - Concluído
3. ⏳ Estender conversor para múltiplos idiomas (en, de)
4. ⏳ Modificar SynonymDatabase para estrutura multilíngue
5. ⏳ Manter dados manuais em português separados

## Notas Importantes

- OpenThesaurus é um projeto alemão, focado principalmente em alemão
- Dados em inglês são muito limitados (apenas 3 termos)
- Para português, precisamos manter dados manuais ou encontrar outra fonte
- A API REST pode ser usada para consultas dinâmicas, mas apenas retorna alemão

