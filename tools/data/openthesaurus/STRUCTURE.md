# Estrutura do Dump OpenThesaurus

## Formato dos Dados

O dump do OpenThesaurus está em formato SQL (MySQL dump).

## Tabelas Principais

### `language`
Armazena os idiomas disponíveis.

**Campos:**
- `id`: ID do idioma
- `version`: Versão
- `name`: Nome do idioma (ex: "English", "German")
- `code`: Código ISO (ex: "en", "de")
- `flag`: Flag booleana

**Idiomas encontrados:**
- ID 1: `en` - English (apenas 3 termos)
- ID 2: `de` - German (200,313 termos)

**Nota:** Não há português no OpenThesaurus.

### `synset`
Armazena os conjuntos de sinônimos (conceitos).

**Campos:**
- `id`: ID do synset
- `version`: Versão
- `evaluation`: Avaliação
- `is_visible`: Se o synset está visível (bit)
- `original_id`: ID original
- `synset_preferred_term`: Termo preferido

**Relacionamento:** Um synset contém múltiplos termos.

### `term`
Armazena os termos (palavras) que pertencem a synsets.

**Campos (ordem no INSERT):**
1. `id`: ID do termo
2. `version`: Versão
3. `language_id`: ID do idioma (FK para `language`)
4. `level_id`: ID do nível (opcional, pode ser NULL)
5. `normalized_word`: Palavra normalizada (pode ser NULL)
6. `original_id`: ID original (pode ser NULL)
7. `synset_id`: ID do synset (FK para `synset`)
8. `user_comment`: Comentário do usuário (pode ser NULL)
9. `word`: Palavra (obrigatório)
10. `normalized_word2`: Segunda palavra normalizada (pode ser NULL)

**Formato no INSERT:**
```sql
INSERT INTO `term` VALUES 
  (1,0,2,NULL,NULL,45861,1,NULL,'Atomspaltung',NULL),
  (2,1,2,5,NULL,1,1,'','Kernspaltung',NULL),
  ...
```

## Estrutura de Relacionamentos

```
synset (1) ----< (N) term
language (1) ----< (N) term
```

- Um `synset` contém múltiplos `term`
- Um `term` pertence a um `synset` e a um `language`
- Termos no mesmo `synset` são sinônimos

## Exemplo de Query para Sinônimos

Para encontrar sinônimos de "Bank":
```sql
SELECT t2.word 
FROM term t1, term t2, synset s
WHERE t1.word = 'Bank'
  AND t1.synset_id = s.id
  AND s.is_visible = 1
  AND t2.synset_id = s.id
  AND t1.id != t2.id;
```

## Estatísticas do Dump

- **Total de termos:** ~200,316
- **Termos em inglês:** 3 (muito pouco)
- **Termos em alemão:** 200,313 (principal)
- **Synsets:** ~50,000+ (estimado)
- **Comprimento médio de termos:** 15.3 caracteres

## Conversão para JSON

Para converter para nosso formato JSON:
```json
{
  "termo": ["sinonimo1", "sinonimo2", "sinonimo3"]
}
```

**Processo:**
1. Agrupar termos por `synset_id`
2. Para cada synset, criar entradas para cada termo
3. Normalizar termos (lowercase, remover acentos opcionalmente)
4. Filtrar qualidade (remover termos muito longos/curtos)
5. Limitar número de sinônimos por termo

## Notas Importantes

1. **Idioma Principal:** Alemão (OpenThesaurus é um projeto alemão)
2. **Português:** Não disponível - precisamos usar outra fonte ou expandir manualmente
3. **Inglês:** Apenas 3 termos - praticamente inútil
4. **Recomendação:** Usar dados em inglês de outra fonte (WordNet) e manter português manualmente

