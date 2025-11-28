# Plano de Implementação: Suporte Multilíngue com OpenThesaurus

## Objetivo

Implementar suporte multilíngue completo para o banco de dados de sinônimos usando dados do OpenThesaurus, incluindo português (pt-BR/pt-PT), alemão (de), inglês (en), e outros idiomas suportados.

## Situação Atual

- ✅ Dump SQL baixado contém apenas: **Alemão (de)** e **Inglês (en)**
- ✅ Conversor criado (`openthesaurus_converter.py`)
- ✅ `SynonymDatabase.java` funcional para um único idioma
- ❌ Dados em português não encontrados no dump atual
- ❌ Sistema não suporta múltiplos idiomas simultaneamente

## Análise: Por que o dump não tem português?

O dump SQL principal (`openthesaurus_dump.tar.bz2`) parece ser focado no alemão (principal idioma do projeto). Outros idiomas podem estar em:
1. **Dumps separados por idioma** (mais provável)
2. **API REST do OpenThesaurus** (para consultas dinâmicas)
3. **Repositórios GitHub separados** por idioma
4. **Formato diferente** (XML, texto) para outros idiomas

## Estratégia de Implementação

### Fase 1: Descoberta e Exploração

#### 1.1 Explorar Site OpenThesaurus
- [ ] Acessar https://www.openthesaurus.de/
- [ ] Verificar seção de downloads/export
- [ ] Identificar URLs para dumps de outros idiomas
- [ ] Verificar se há API REST disponível
- [ ] Documentar formatos disponíveis por idioma

#### 1.2 Pesquisar Repositórios e Fontes Alternativas
- [ ] Buscar repositórios GitHub relacionados ao OpenThesaurus
- [ ] Verificar se há forks/projetos separados por idioma
- [ ] Identificar projetos relacionados (ex: OpenThesaurus-PT para português)
- [ ] Verificar se há colaboração com outros projetos multilíngues

#### 1.3 Verificar Estrutura do Dump Atual
- [ ] Analisar se há referências a outros idiomas no dump SQL
- [ ] Verificar tabela `language` para ver todos os idiomas suportados
- [ ] Verificar se há links/cross-references entre idiomas

**Artefatos Esperados:**
- Documento com URLs de download por idioma
- Lista de formatos disponíveis
- Estrutura de dados identificada

### Fase 2: Download e Análise de Dados Multilíngues

#### 2.1 Baixar Dados de Múltiplos Idiomas
- [ ] Criar script `openthesaurus_multilingual_download.sh`
- [ ] Baixar dados para idiomas prioritários:
  - Português (pt-BR ou pt-PT)
  - Inglês (já temos, mas verificar se há versão mais completa)
  - Alemão (já temos)
  - Outros idiomas conforme disponibilidade
- [ ] Organizar arquivos por idioma em `tools/data/openthesaurus/{lang}/`

#### 2.2 Analisar Estrutura de Cada Idioma
- [ ] Executar `analyze_openthesaurus.py` para cada idioma
- [ ] Comparar estruturas entre idiomas
- [ ] Identificar diferenças de formato
- [ ] Documentar particularidades de cada idioma

**Artefatos Esperados:**
- Dados baixados organizados por idioma
- Relatórios de análise por idioma
- Documentação de diferenças estruturais

### Fase 3: Extensão do Conversor

#### 3.1 Suportar Múltiplos Idiomas no Conversor
- [ ] Modificar `openthesaurus_converter.py` para:
  - Aceitar lista de idiomas (`--languages pt,en,de`)
  - Processar múltiplos dumps em sequência
  - Mesclar dados de diferentes idiomas
  - Manter rastreamento de origem (idioma) de cada sinônimo
- [ ] Adicionar opção `--multilingual` para modo multilíngue
- [ ] Implementar detecção automática de idioma no dump

#### 3.2 Estrutura JSON Multilíngue
- [ ] Definir formato JSON para múltiplos idiomas:
  ```json
  {
    "_metadata": {
      "languages": ["pt", "en", "de"],
      "license": "LGPL",
      "source": "OpenThesaurus"
    },
    "gato": {
      "pt": ["felino", "gatinho", "michano"],
      "en": ["cat", "kitty", "feline"],
      "de": ["katze", "kater"]
    },
    "cat": {
      "en": ["kitty", "feline", "kitten"],
      "pt": ["gato", "felino", "gatinho"],
      "de": ["katze"]
    }
  }
  ```
  
  **OU** formato mais simples (termos por idioma):
  ```json
  {
    "_metadata": {...},
    "pt": {
      "gato": ["felino", "gatinho", "cat"],
      "cachorro": ["cão", "dog", "canino"]
    },
    "en": {
      "cat": ["kitty", "feline", "gato"],
      "dog": ["puppy", "canine", "cachorro"]
    },
    "de": {
      "katze": ["kater", "mieze", "cat"],
      "hund": ["köter", "dog"]
    }
  }
  ```

- [ ] Escolher formato baseado em:
  - Facilidade de consulta
  - Tamanho do arquivo
  - Performance de busca

#### 3.3 Cross-Language Linking
- [ ] Implementar detecção de termos equivalentes entre idiomas
- [ ] Criar links bidirecionais entre termos traduzidos
- [ ] Exemplo: "cat" (en) ↔ "gato" (pt) ↔ "katze" (de)

**Artefatos Esperados:**
- `openthesaurus_converter.py` estendido
- Formato JSON multilíngue definido
- Script de teste atualizado

### Fase 4: Extensão do SynonymDatabase

#### 4.1 Suporte a Múltiplos Idiomas
- [ ] Modificar `SynonymDatabase.java` para:
  - Carregar dados multilíngues do JSON
  - Manter índice por idioma
  - Detectar idioma do termo de consulta
  - Retornar sinônimos no idioma apropriado
- [ ] Adicionar método `getSynonyms(String term, String language)`
- [ ] Adicionar método `getSynonyms(String term)` com detecção automática
- [ ] Implementar fallback para inglês se termo não encontrado no idioma

#### 4.2 Integração com Sistema de Idioma do App
- [ ] Usar `MastodonLanguage` para detectar idioma do usuário
- [ ] Usar `Locale.getDefault()` como fallback
- [ ] Permitir busca cross-language (ex: buscar "cat" e retornar "gato" se usuário está em pt-BR)
- [ ] Implementar cache por idioma

#### 4.3 Otimizações
- [ ] Lazy loading por idioma (carregar apenas idiomas usados)
- [ ] Cache em memória por idioma
- [ ] Compressão de dados se arquivo ficar muito grande (>1MB)

**Artefatos Esperados:**
- `SynonymDatabase.java` estendido
- Testes atualizados
- Integração com sistema de idioma do app

### Fase 5: Atualização do QueryExpander

#### 5.1 Expansão Multilíngue
- [ ] Modificar `QueryExpander.java` para:
  - Detectar idioma da query
  - Expandir com sinônimos no mesmo idioma
  - Opcionalmente incluir sinônimos em outros idiomas (cross-language)
- [ ] Adicionar parâmetro de idioma preferido
- [ ] Implementar estratégia de expansão:
  - **Modo 1**: Apenas sinônimos no mesmo idioma
  - **Modo 2**: Sinônimos no mesmo idioma + termos traduzidos
  - **Modo 3**: Todos os sinônimos (multilíngue completo)

**Artefatos Esperados:**
- `QueryExpander.java` atualizado
- Testes de expansão multilíngue

### Fase 6: Testes e Validação

#### 6.1 Testes Unitários
- [ ] Atualizar `SynonymDatabaseTest.java` para múltiplos idiomas
- [ ] Testar detecção de idioma
- [ ] Testar fallback entre idiomas
- [ ] Testar cross-language linking

#### 6.2 Testes de Integração
- [ ] Testar busca semântica com queries em diferentes idiomas
- [ ] Validar performance com arquivo maior
- [ ] Testar com diferentes configurações de idioma do app

#### 6.3 Testes de Qualidade
- [ ] Validar qualidade dos sinônimos por idioma
- [ ] Verificar se há termos duplicados entre idiomas
- [ ] Estatísticas por idioma (número de termos, sinônimos médios)

**Artefatos Esperados:**
- Testes passando
- Relatório de qualidade
- Estatísticas por idioma

### Fase 7: Documentação e Processo de Atualização

#### 7.1 Documentação
- [ ] Atualizar `UPDATE_PROCESS.md` com processo multilíngue
- [ ] Documentar formato JSON multilíngue
- [ ] Adicionar exemplos de uso
- [ ] Documentar estratégias de expansão

#### 7.2 Processo de Atualização
- [ ] Criar script para atualizar dados de múltiplos idiomas
- [ ] Automatizar download e conversão
- [ ] Versionar dados por idioma
- [ ] Criar processo de validação multilíngue

**Artefatos Esperados:**
- Documentação atualizada
- Scripts de atualização automatizados

## Priorização de Idiomas

### Fase 1 (Alta Prioridade)
1. **Português (pt-BR/pt-PT)** - Principal objetivo
2. **Inglês (en)** - Já temos, melhorar
3. **Alemão (de)** - Já temos, melhorar

### Fase 2 (Média Prioridade)
4. **Espanhol (es)** - Próximo idioma mais usado
5. **Francês (fr)** - Idioma importante

### Fase 3 (Baixa Prioridade)
6. Outros idiomas conforme disponibilidade e demanda

## Riscos e Mitigações

### Risco 1: Dados em português não disponíveis no OpenThesaurus
**Mitigação:**
- Verificar projetos alternativos (ex: OpenThesaurus-PT)
- Considerar combinar com outras fontes (Wiktionary, WordNet)
- Manter dados manuais como fallback

### Risco 2: Formato diferente por idioma
**Mitigação:**
- Criar parsers específicos por formato
- Normalizar para formato interno comum
- Documentar diferenças

### Risco 3: Arquivo JSON muito grande
**Mitigação:**
- Implementar lazy loading
- Comprimir dados
- Separar por idioma em arquivos diferentes (se necessário)

### Risco 4: Performance degradada
**Mitigação:**
- Cache agressivo
- Índices por idioma
- Carregamento sob demanda

## Métricas de Sucesso

- ✅ Dados em português integrados
- ✅ Suporte a pelo menos 3 idiomas (pt, en, de)
- ✅ Busca semântica funciona em múltiplos idiomas
- ✅ Performance aceitável (<500ms para expansão de query)
- ✅ Tamanho do APK não aumenta significativamente (<5MB adicional)

## Próximos Passos Imediatos

1. **Explorar site OpenThesaurus** para encontrar dados em português
2. **Pesquisar repositórios** relacionados ao OpenThesaurus em português
3. **Verificar API REST** do OpenThesaurus para consultas dinâmicas
4. **Criar script de exploração** para identificar todas as fontes disponíveis

## Referências

- OpenThesaurus: https://www.openthesaurus.de/
- Wikipedia: https://en.wikipedia.org/wiki/OpenThesaurus
- Licença: LGPL
- Idiomas suportados: de, en, nl, no, pl, pt, sk, sl, es, el

