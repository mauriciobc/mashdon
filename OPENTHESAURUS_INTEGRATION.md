# Integração OpenThesaurus - Requisitos e Tratamento de Dados

## 1. Informações Gerais

### Licença
- **Tipo**: GNU Lesser General Public License (LGPL)
- **Requisitos**:
  - Uso, modificação e distribuição permitidos
  - Modificações devem manter a mesma licença LGPL
  - Atribuição adequada ao OpenThesaurus
  - Compatível com projetos proprietários (desde que código modificado seja LGPL)

### Idiomas Disponíveis
- Alemão (principal, 280.000+ sinônimos)
- Holandês
- Norueguês
- Polonês
- **Português** ✅
- Eslovaco
- Esloveno
- Espanhol
- Grego

### Site Oficial
- URL: https://www.openthesaurus.de/
- Dados: Dumps completos disponíveis para download

## 2. Formatos de Dados

### Formatos Disponíveis
1. **Formato OpenOffice/LibreOffice**
   - Arquivo de índice (termos conhecidos)
   - Arquivo de dados (sinônimos correspondentes)
   - Formato texto simples

2. **Dump Completo do Banco de Dados**
   - Formato SQL ou XML
   - Estrutura completa com todas as relações

3. **Formato XML** (assumido)
   - Estrutura hierárquica com entradas
   - Sinônimos e relações taxonômicas

## 3. Estrutura de Dados Esperada

### Estrutura Assumida (baseada em thesaurus padrão)
```xml
<thesaurus>
  <entry>
    <term>palavra</term>
    <synonyms>
      <synonym>sinônimo1</synonym>
      <synonym>sinônimo2</synonym>
    </synonyms>
    <relations>
      <!-- relações taxonômicas opcionais -->
    </relations>
  </entry>
</thesaurus>
```

**Nota**: A estrutura exata precisa ser verificada após download dos dados.

## 4. Requisitos para Integração

### 4.1 Download dos Dados
- [ ] Acessar site oficial do OpenThesaurus
- [ ] Localizar seção de downloads
- [ ] Baixar dump completo em português (e inglês se disponível)
- [ ] Verificar formato exato dos arquivos

### 4.2 Análise da Estrutura
- [ ] Examinar estrutura XML/SQL dos dados
- [ ] Identificar campos relevantes:
  - Termo principal
  - Lista de sinônimos
  - Idioma
  - Metadados adicionais
- [ ] Verificar encoding (UTF-8 esperado)

### 4.3 Conversão para Formato JSON
- [ ] Criar script de conversão (Python/Java)
- [ ] Mapear estrutura OpenThesaurus → nosso formato:
  ```json
  {
    "termo": ["sinônimo1", "sinônimo2", "sinônimo3"]
  }
  ```
- [ ] Tratar casos especiais:
  - Termos compostos
  - Variações de gênero/número
  - Caracteres especiais
  - Normalização (lowercase, acentos)

### 4.4 Filtragem e Limpeza
- [ ] Remover termos muito raros (opcional)
- [ ] Filtrar por relevância (frequência de uso)
- [ ] Validar qualidade dos sinônimos
- [ ] Remover duplicatas

### 4.5 Integração com Código Existente
- [ ] Adaptar `SynonymDatabase.java` se necessário
- [ ] Testar carregamento do novo arquivo JSON
- [ ] Validar performance com arquivo maior
- [ ] Implementar cache se necessário

## 5. Formato JSON Alvo

### Estrutura Atual
```json
{
  "cat": ["kitty", "feline", "kitten", "gato", "gatinho", "felino"],
  "dog": ["puppy", "canine", "hound", "cachorro", "cão", "doguinho"]
}
```

### Estrutura Expandida (com OpenThesaurus)
```json
{
  "gato": ["felino", "gatinho", "michano", "bichano", "cat", "kitty"],
  "cachorro": ["cão", "cãozinho", "dog", "puppy", "canino"],
  "feliz": ["alegre", "contente", "satisfeito", "radiante", "happy", "joyful"]
}
```

## 6. Scripts Necessários

### 6.1 Script de Download
```bash
# Verificar URL exato após análise do site
wget https://www.openthesaurus.de/download/...
```

### 6.2 Script de Conversão (Python sugerido)
```python
# openthesaurus_converter.py
# - Parse XML/SQL do OpenThesaurus
# - Converter para JSON no formato desejado
# - Filtrar e limpar dados
# - Gerar synonyms.json final
```

### 6.3 Script de Validação
```python
# validar_synonyms.py
# - Verificar formato JSON válido
# - Validar encoding UTF-8
# - Checar duplicatas
# - Estatísticas (número de termos, sinônimos médios)
```

## 7. Próximos Passos Imediatos

1. **Acessar site oficial**
   - Verificar seção de downloads
   - Identificar formato exato dos dados
   - Verificar disponibilidade de português

2. **Baixar dados de teste**
   - Pequeno sample para análise
   - Verificar estrutura real

3. **Criar script de conversão**
   - Baseado na estrutura real encontrada
   - Converter para nosso formato JSON

4. **Testar integração**
   - Carregar no SynonymDatabase
   - Validar performance
   - Testar busca semântica

## 8. Considerações Técnicas

### Performance
- Arquivo grande pode impactar tempo de carregamento
- Considerar lazy loading ou cache
- Limitar número de sinônimos por termo (ex: top 10)

### Qualidade dos Dados
- OpenThesaurus é colaborativo - qualidade pode variar
- Validar sinônimos relevantes
- Filtrar termos muito técnicos ou obsoletos

### Manutenção
- Estabelecer processo de atualização periódica
- Versionar arquivo synonyms.json
- Documentar origem dos dados (atribuição LGPL)

## 9. Atribuição e Licença

### Créditos Necessários
Ao usar dados do OpenThesaurus, incluir atribuição:

```
Sinônimos fornecidos por OpenThesaurus (https://www.openthesaurus.de/)
Licenciado sob GNU Lesser General Public License (LGPL)
```

### Localização da Atribuição
- README.md do projeto
- Comentário no código SynonymDatabase.java
- Arquivo LICENSE ou NOTICE

## 10. Alternativas Consideradas

Se OpenThesaurus não atender completamente:
- **WordNet** (inglês) + dados manuais (português)
- **Wiktionary** (mais complexo, mas mais completo)
- **BabelNet** (requer API key, mas muito completo)

## 11. Checklist de Implementação

- [ ] Verificar site OpenThesaurus e localizar downloads
- [ ] Baixar dados em português
- [ ] Analisar estrutura dos dados
- [ ] Criar script de conversão
- [ ] Converter dados para formato JSON
- [ ] Validar qualidade dos dados
- [ ] Integrar com SynonymDatabase
- [ ] Testar performance
- [ ] Adicionar atribuição LGPL
- [ ] Documentar processo de atualização

