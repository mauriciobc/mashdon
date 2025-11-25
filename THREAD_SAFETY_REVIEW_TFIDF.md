# Análise de Thread-Safety: TFIDFCalculator

## Resumo do Problema

O `TFIDFCalculator` possui um estado mutável compartilhado (`idfMap`) que pode ser acessado concorrentemente por múltiplas threads, potencialmente causando:
- `ConcurrentModificationException`
- Leituras inconsistentes durante reconstrução do índice
- Race conditions entre `buildIDFIndex()` (modificação) e `calculateTFIDFVector()` (leitura)

---

## Evidências Encontradas

### 1. Estrutura do Problema

**Arquivo:** `mastodon/src/main/java/org/joinmastodon/android/algorithm/TFIDFCalculator.java`

```17:36:mastodon/src/main/java/org/joinmastodon/android/algorithm/TFIDFCalculator.java
public void buildIDFIndex(List<Status> corpus) {
    idfMap.clear();
    // ... reconstrói o mapa ...
}
```

```39:63:mastodon/src/main/java/org/joinmastodon/android/algorithm/TFIDFCalculator.java
public Map<String, Double> calculateTFIDFVector(Status status) {
    // ... lê de idfMap ...
    double idf = idfMap.getOrDefault(term, 0.0);
    // ...
}
```

**Problema identificado:**
- `idfMap` é um `HashMap` (não thread-safe)
- `buildIDFIndex()` **limpa** e **modifica** o mapa
- `calculateTFIDFVector()` **lê** do mapa
- Nenhuma sincronização entre essas operações

### 2. Contexto de Uso

**Arquivo:** `mastodon/src/main/java/org/joinmastodon/android/algorithm/SemanticSearchEngine.java`

```41:64:mastodon/src/main/java/org/joinmastodon/android/algorithm/SemanticSearchEngine.java
// 2. Prepare Corpus & TF-IDF
tfidfCalc.buildIDFIndex(localPosts);

// ... mais código ...

// 4. Score each post
for (Status post : localPosts) {
    // ...
    Map<String, Double> vector = tfidfCalc.calculateTFIDFVector(post);
    // ...
}
```

**Análise do fluxo:**
1. `buildIDFIndex()` é chamado **uma vez** no início
2. `calculateTFIDFVector()` é chamado **múltiplas vezes** em sequência
3. Atualmente executado em `Executors.newSingleThreadExecutor()` (thread única)

### 3. Uso no SearchFragment

**Arquivo:** `mastodon/src/main/java/org/joinmastodon/android/fragments/discover/SearchFragment.java`

```240:248:mastodon/src/main/java/org/joinmastodon/android/fragments/discover/SearchFragment.java
backgroundExecutor.execute(() -> {
    // ...
    if (localPosts != null && !localPosts.isEmpty()) {
        List<SemanticSearchEngine.SearchResultWithScore> semanticResults = 
            engine.search(query, localPosts, 50);
        // ...
    }
});
```

**Observações:**
- Executor é `single-threaded` (linha 82: `Executors.newSingleThreadExecutor()`)
- `SemanticSearchEngine` é marcado como `volatile`, mas a instância interna de `TFIDFCalculator` não é thread-safe
- Se o executor mudar para multi-threaded no futuro, haverá problemas

### 4. Padrões de Thread-Safety no Projeto

**Exemplo positivo:** `SynonymDatabase.java`

```43:46:mastodon/src/main/java/org/joinmastodon/android/algorithm/SynonymDatabase.java
// Estrutura multilíngue: language -> term -> synonyms
private final Map<String, Map<String, Set<String>>> synonymsByLanguage = new ConcurrentHashMap<>();

// Estrutura monolíngue legada (para compatibilidade)
private final Map<String, Set<String>> legacySynonyms = new ConcurrentHashMap<>();
```

**Observação:** O projeto já usa `ConcurrentHashMap` em outros lugares onde há estado compartilhado.

---

## Avaliação de Impacto

### Severidade: **MÉDIA → ALTA** (dependendo do contexto futuro)

**Fatores que reduzem o risco atual:**
- ✅ Executor é single-threaded
- ✅ `buildIDFIndex()` é chamado antes de qualquer `calculateTFIDFVector()` no mesmo contexto
- ✅ Cada `SemanticSearchEngine` tem sua própria instância de `TFIDFCalculator`

**Fatores que aumentam o risco:**
- ⚠️ Código não documenta que não é thread-safe
- ⚠️ Refatoração futura pode introduzir concorrência
- ⚠️ Pode ser usado em outros contextos sem garantia de single-thread
- ⚠️ `PostSimilarityCalculator` também usa `TFIDFCalculator` e pode ter cenários diferentes

### Áreas Afetadas

1. **SemanticSearchEngine**: Busca semântica (risco médio - executor single-threaded)
2. **PostSimilarityCalculator**: Cálculo de similaridade (risco desconhecido - precisa verificar uso)
3. **Futuras extensões**: Qualquer uso multi-threaded será problemático

### Cenários de Falha

1. **Cenário 1 - Execução Multi-threaded:**
   ```java
   // Thread A
   tfidfCalc.buildIDFIndex(corpus); // Limpa o mapa
   
   // Thread B (simultânea)
   tfidfCalc.calculateTFIDFVector(post); // Lê mapa parcialmente limpo
   // Resultado: ConcurrentModificationException ou dados inconsistentes
   ```

2. **Cenário 2 - Múltiplas Buscas Concorrentes:**
   ```java
   // Busca 1 em background
   executor.execute(() -> engine.search("query1", posts1, 50));
   
   // Busca 2 em background (mesma instância de engine)
   executor.execute(() -> engine.search("query2", posts2, 50));
   
   // Ambas chamam buildIDFIndex() simultaneamente
   // Resultado: Race condition no idfMap
   ```

---

## Recomendação

### **FIX RECOMENDADO** ✅

**Justificativa:**
1. Problema real que pode causar falhas em produção
2. Solução é relativamente simples
3. Alinha com padrões já usados no projeto (`ConcurrentHashMap`)
4. Previne bugs futuros durante refatorações
5. Documentação clara melhora manutenibilidade

### Abordagem Recomendada: **ConcurrentHashMap + Operações Atômicas**

**Vantagens:**
- ✅ Thread-safe por design
- ✅ Performance adequada (leitura não bloqueia)
- ✅ Não requer sincronização explícita
- ✅ Consistente com padrão do projeto (`SynonymDatabase`)

**Implementação:**
- Substituir `HashMap` por `ConcurrentHashMap`
- Usar `putIfAbsent()` ou operações atômicas se necessário
- Adicionar documentação sobre thread-safety

### Alternativas Consideradas

1. **Sincronização explícita (`synchronized`)**
   - ❌ Pode causar contenção em leituras frequentes
   - ❌ Mais propenso a deadlocks se mal implementado

2. **Documentação apenas (marcar como não thread-safe)**
   - ❌ Não resolve o problema
   - ❌ Depende de desenvolvedores futuros lerem a documentação
   - ❌ Não previne bugs

3. **Snapshots imutáveis (criar novo mapa e trocar atomicamente)**
   - ✅ Mais seguro
   - ⚠️ Mais complexo
   - ⚠️ Overhead de memória adicional

4. **ConcurrentHashMap** ⭐ **RECOMENDADO**
   - ✅ Melhor equilíbrio entre segurança e simplicidade
   - ✅ Padrão já usado no projeto

---

## Solução Proposta

### Mudanças Necessárias

1. **Trocar `HashMap` por `ConcurrentHashMap`**
   ```java
   private final Map<String, Double> idfMap = new ConcurrentHashMap<>();
   ```

2. **Adicionar documentação de thread-safety**
   ```java
   /**
    * Calcula vetores TF-IDF para busca semântica.
    * 
    * Thread-safety: Esta classe é thread-safe. O índice IDF pode ser
    * reconstruído enquanto cálculos de vetores estão em andamento.
    */
   public class TFIDFCalculator {
   ```

3. **Considerar sincronização no `buildIDFIndex()` se necessário**
   - `ConcurrentHashMap.clear()` é thread-safe, mas pode haver race condition
   - Opção: usar `Collections.synchronizedMap()` apenas durante rebuild, ou
   - Opção: construir novo mapa e trocar atomicamente

### Testes Recomendados

1. Teste de concorrência: múltiplas threads chamando `buildIDFIndex()` e `calculateTFIDFVector()` simultaneamente
2. Teste de integração: garantir que busca semântica funciona corretamente
3. Teste de performance: verificar impacto do `ConcurrentHashMap` vs `HashMap`

---

## Próximos Passos

1. ✅ **Análise completa** (este documento)
2. ⏭️ **Decisão do desenvolvedor**: Prosseguir com fix, ignorar, ou adiar?
3. ⏭️ **Implementação** (se aprovado)
4. ⏭️ **Testes** (se aprovado)
5. ⏭️ **Code review** (se aprovado)

---

**Data da Análise:** 2024-12-19  
**Analisado por:** AI Code Review Assistant  
**Status:** Aguardando decisão do desenvolvedor

