# Oportunidades de Melhoria com Java 21

## 📋 Visão Geral

Este documento identifica oportunidades de modernização do código aproveitando recursos do **Java 21 LTS**. O projeto já está configurado para usar Java 21 no toolchain, mas ainda há várias áreas que podem ser melhoradas.

**Status Atual:**
- ✅ Toolchain: Java 21 (`JavaLanguageVersion.of(21)`)
- ⚠️ Source/Target Compatibility: Java 17 (precisa atualizar)
- ✅ Já usa: Switch expressions, Pattern matching com instanceof
- ⚠️ Oportunidades: Records, Sequenced Collections, Text Blocks, List.of/Set.of/Map.of

---

## 🎯 Prioridade Alta: Configurações Críticas

### 1. Atualizar Source e Target Compatibility

**Arquivo:** `mastodon/build.gradle`

**Problema:**
```gradle
compileOptions {
    sourceCompatibility JavaVersion.VERSION_17  // ❌ Deveria ser VERSION_21
    targetCompatibility JavaVersion.VERSION_17  // ❌ Deveria ser VERSION_21
    coreLibraryDesugaringEnabled true
}
```

**Solução:**
```gradle
compileOptions {
    sourceCompatibility JavaVersion.VERSION_21  // ✅
    targetCompatibility JavaVersion.VERSION_21  // ✅
    coreLibraryDesugaringEnabled true  // Pode ser desabilitado se não precisar de APIs antigas
}
```

**Impacto:** Permite usar todas as features do Java 21 sem limitações.

---

## 🔥 Prioridade Alta: Modernização de Código

### 2. Converter Classes de Dados para Records

Records são perfeitos para classes imutáveis que apenas carregam dados. Java 21 melhorou ainda mais o suporte a Records.

#### 2.1 `FeedResult` → Record

**Arquivo:** `mastodon/src/main/java/org/joinmastodon/android/algorithm/FeedResult.java`

**Atual:**
```java
public class FeedResult {
    public final List<Status> items;
    public final String nextPageMaxID;
    public final boolean hasMore;
    public final Map<String, Double> scoreMap;
    
    public FeedResult(List<Status> items, String nextPageMaxID, boolean hasMore) {
        this(items, nextPageMaxID, hasMore, Collections.emptyMap());
    }
    
    public FeedResult(List<Status> items, String nextPageMaxID, boolean hasMore, Map<String, Double> scoreMap) {
        this.items = items;
        this.nextPageMaxID = nextPageMaxID;
        this.hasMore = hasMore;
        this.scoreMap = scoreMap != null ? scoreMap : Collections.emptyMap();
    }
}
```

**Melhorado:**
```java
public record FeedResult(
    List<Status> items,
    String nextPageMaxID,
    boolean hasMore,
    Map<String, Double> scoreMap
) {
    // Constructor compacto com validação
    public FeedResult {
        items = items != null ? List.copyOf(items) : List.of();
        scoreMap = scoreMap != null ? Map.copyOf(scoreMap) : Map.of();
    }
    
    // Constructor de conveniência
    public FeedResult(List<Status> items, String nextPageMaxID, boolean hasMore) {
        this(items, nextPageMaxID, hasMore, Map.of());
    }
}
```

**Benefícios:**
- ✅ Código mais conciso (reduz ~50% das linhas)
- ✅ Imutabilidade garantida
- ✅ `equals()`, `hashCode()`, `toString()` gerados automaticamente
- ✅ Melhor performance em alguns casos

#### 2.2 `PostCluster` → Record

**Arquivo:** `mastodon/src/main/java/org/joinmastodon/android/algorithm/PostCluster.java`

**Atual:**
```java
public class PostCluster {
    public final int id;
    public final List<Status> posts;
    public final Status centroid;
    public final double cohesion;

    public PostCluster(int id, List<Status> posts, Status centroid, double cohesion) {
        this.id = id;
        this.posts = posts != null 
            ? Collections.unmodifiableList(new ArrayList<>(posts))
            : Collections.emptyList();
        this.centroid = centroid;
        this.cohesion = cohesion;
    }
}
```

**Melhorado:**
```java
public record PostCluster(
    int id,
    List<Status> posts,
    Status centroid,
    double cohesion
) {
    public PostCluster {
        // Validação e cópia defensiva
        posts = posts != null 
            ? List.copyOf(posts)  // List.copyOf() cria lista imutável
            : List.of();
    }
}
```

#### 2.3 Outras Classes Candidatas

Procurar por classes com padrão similar:
- Classes com apenas campos `final` e construtores
- Classes sem lógica de negócio complexa
- Classes usadas principalmente para transporte de dados

**Busca sugerida:**
```bash
grep -r "public final" mastodon/src/main/java | grep -v "static final"
```

---

### 3. Usar Sequenced Collections (Java 21)

Java 21 introduziu a API de **Sequenced Collections** que fornece métodos padronizados para acessar primeiro/último elemento.

#### 3.1 Substituir `get(0)` e `get(size()-1)`

**Oportunidades encontradas:**
- `mastodon/src/main/java/org/joinmastodon/android/model/Instance.java:137` - `languages.get(0)`
- Vários lugares usando `list.get(0)` ou `list.get(list.size()-1)`

**Antes:**
```java
if(languages!=null&&languages.size()>0){
    ci.language=languages.get(0);  // ❌
    ci.languages=languages;
}
```

**Depois:**
```java
if(languages!=null && !languages.isEmpty()){
    ci.language=languages.getFirst();  // ✅ Mais expressivo
    ci.languages=languages;
}
```

**Benefícios:**
- ✅ Código mais legível e expressivo
- ✅ API padronizada para todas as collections sequenciadas
- ✅ Melhor suporte para LinkedHashSet/LinkedHashMap

#### 3.2 Usar SequencedSet e SequencedMap

**Onde usar:**
- `LinkedHashMap` → `SequencedMap` (quando ordem importa)
- `LinkedHashSet` → `SequencedSet` (quando ordem importa)

**Exemplo:**
```java
// Antes
LinkedHashMap<String, String> map = new LinkedHashMap<>();
String first = map.entrySet().iterator().next().getKey();  // ❌ Verboso

// Depois
SequencedMap<String, String> map = new LinkedHashMap<>();
String first = map.firstEntry().getKey();  // ✅ Claro e direto
```

---

### 4. Expandir Uso de `List.of()`, `Set.of()`, `Map.of()`

**Estatísticas:**
- Encontrados: 63 usos de `List.of/Set.of/Map.of` (já está sendo usado!)
- Oportunidades: 387 usos de `new ArrayList/HashMap/HashSet` que poderiam ser imutáveis

#### 4.1 Quando Usar Collections Imutáveis

**Usar `List.of()` quando:**
- A lista não precisa ser modificada após criação
- A lista é pequena (até ~10 elementos)
- A lista é passada como parâmetro e não deve ser modificada

**Exemplo:**
```java
// Antes
List<String> emptyList = new ArrayList<>();  // ❌ Mutável desnecessariamente
List<String> smallList = new ArrayList<>();
smallList.add("a");
smallList.add("b");

// Depois
List<String> emptyList = List.of();  // ✅ Imutável e mais eficiente
List<String> smallList = List.of("a", "b");  // ✅ Mais conciso
```

#### 4.2 Quando NÃO Usar

**NÃO usar quando:**
- A lista precisa ser modificada depois
- A lista é muito grande (performance)
- Precisa de `null` (List.of não aceita null)

---

### 5. Usar Text Blocks para Strings Multi-linha

Java 15+ introduziu Text Blocks (`"""..."""`) que são muito mais legíveis para strings multi-linha.

#### 5.1 Oportunidades Identificadas

**Buscar por:**
- Strings com `\n` explícitos
- Concatenação de strings com `+`
- Strings SQL ou JSON inline

**Exemplo:**
```java
// Antes
String sql = "SELECT * FROM users\n" +
             "WHERE id = ?\n" +
             "AND active = true";  // ❌ Difícil de ler

// Depois
String sql = """
    SELECT * FROM users
    WHERE id = ?
    AND active = true
    """;  // ✅ Muito mais legível
```

**Arquivos para verificar:**
- `mastodon/src/main/java/org/joinmastodon/android/api/CacheController.java` - Queries SQL
- Qualquer lugar com strings de formatação complexa

---

### 6. Melhorar Pattern Matching

Java 21 melhorou o pattern matching. O código já usa alguns, mas pode expandir.

#### 6.1 Pattern Matching em Switch (já usado, mas pode melhorar)

**Já está usando:**
```java
return switch (feature) {
    case BUBBLE_TIMIMELINE -> pleromaFeatures
            .map(f -> f.contains("bubble_timeline"))
            .orElse(false);
    case MACHINE_TRANSLATION -> pleromaFeatures
            .map(f -> f.contains("akkoma:machine_translation"))
            .orElse(false);
};
```

**Pode melhorar com guards:**
```java
return switch (feature) {
    case BUBBLE_TIMELINE when pleromaFeatures.isPresent() -> 
        pleromaFeatures.get().contains("bubble_timeline");
    case MACHINE_TRANSLATION when pleromaFeatures.isPresent() -> 
        pleromaFeatures.get().contains("akkoma:machine_translation");
    default -> false;
};
```

#### 6.2 Pattern Matching com instanceof (já usado, mas pode expandir)

**Já está usando:**
```java
if(fragments[pager.getCurrentItem()] instanceof BaseStatusListFragment<?> l) 
    l.showFab();
```

**Pode melhorar com pattern matching em mais lugares:**
```java
// Antes
if (obj instanceof String) {
    String str = (String) obj;
    // usar str
}

// Depois (já está usando em alguns lugares, expandir)
if (obj instanceof String str) {
    // usar str diretamente
}
```

---

## 🟡 Prioridade Média: Otimizações e Melhorias

### 7. Considerar Sealed Classes para Hierarquias Fechadas

Sealed classes (Java 17) são perfeitas para hierarquias onde você quer controlar quais classes podem estender uma classe base.

#### 7.1 Candidatos Potenciais

**Buscar por:**
- Classes abstratas com poucas subclasses conhecidas
- Hierarquias de tipos (ex: tipos de notificação, tipos de status)

**Exemplo hipotético:**
```java
// Se houver uma hierarquia de tipos de display items
public sealed class StatusDisplayItem 
    permits HeaderStatusDisplayItem, 
             FooterStatusDisplayItem, 
             TextStatusDisplayItem {
    // ...
}
```

**Benefícios:**
- ✅ Compilador garante que todos os casos são tratados em switch
- ✅ Melhor type safety
- ✅ Documentação implícita de hierarquia

---

### 8. Usar `String.formatted()` ao invés de `String.format()`

Java 15+ introduziu `String.formatted()` que é mais fluente.

**Antes:**
```java
String message = String.format("User %s has %d posts", username, count);
```

**Depois:**
```java
String message = "User %s has %d posts".formatted(username, count);
```

**Benefícios:**
- ✅ Mais fluente e legível
- ✅ Menos verboso

---

### 9. Usar `Optional.isEmpty()` ao invés de `!isPresent()`

**Antes:**
```java
if (!optional.isPresent()) {  // ❌
    // ...
}
```

**Depois:**
```java
if (optional.isEmpty()) {  // ✅ Mais legível
    // ...
}
```

---

### 10. Considerar Virtual Threads para Operações Assíncronas

Java 21 introduziu **Virtual Threads** (Project Loom) que são muito mais eficientes para I/O-bound operations.

#### 10.1 Onde Considerar

**Candidatos:**
- Operações de rede (API calls)
- Operações de I/O (file, database)
- Operações que fazem blocking I/O

**Exemplo:**
```java
// Antes (thread pool tradicional)
ExecutorService executor = Executors.newFixedThreadPool(10);
executor.submit(() -> {
    // operação I/O
});

// Depois (virtual threads - muito mais eficiente)
ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();
executor.submit(() -> {
    // operação I/O - pode ter milhares de threads virtuais
});
```

**⚠️ Atenção:**
- Verificar compatibilidade com Android
- Testar performance antes de aplicar amplamente
- Pode não estar disponível em todas as versões do Android

---

## 🟢 Prioridade Baixa: Refinamentos

### 11. Usar `var` para Inferência de Tipo (quando apropriado)

Java 10+ introduziu `var` para inferência de tipo local.

**Quando usar:**
- Tipos complexos e verbosos
- Quando o tipo é óbvio do contexto

**Quando NÃO usar:**
- Quando reduz legibilidade
- Em APIs públicas

**Exemplo:**
```java
// Bom uso
var statusList = new ArrayList<Status>();  // ✅ Tipo óbvio
var result = processData(input);  // ✅ Se o tipo é claro do contexto

// Evitar
var x = getValue();  // ❌ Tipo não é claro
```

---

### 12. Melhorar Tratamento de Exceções

Java 21 melhorou o tratamento de exceções com pattern matching.

**Exemplo:**
```java
// Antes
try {
    // código
} catch (IOException e) {
    if (e instanceof FileNotFoundException) {
        // tratar FileNotFoundException
    } else {
        // tratar outros IOExceptions
    }
}

// Depois (Java 21)
try {
    // código
} catch (FileNotFoundException e) {
    // tratar FileNotFoundException
} catch (IOException e) {
    // tratar outros IOExceptions
}
```

---

## 📊 Resumo de Oportunidades por Prioridade

### 🔴 Crítico (Fazer Primeiro)
1. ✅ Atualizar `sourceCompatibility` e `targetCompatibility` para Java 21
2. ✅ Converter `FeedResult` para Record
3. ✅ Converter `PostCluster` para Record

### 🟠 Alta (Impacto Significativo)
4. ✅ Usar Sequenced Collections (`getFirst()`, `getLast()`)
5. ✅ Expandir uso de `List.of()`, `Set.of()`, `Map.of()`
6. ✅ Usar Text Blocks para strings multi-linha

### 🟡 Média (Melhorias Incrementais)
7. ⚠️ Considerar Sealed Classes (avaliar caso a caso)
8. ✅ Usar `String.formatted()` ao invés de `String.format()`
9. ✅ Usar `Optional.isEmpty()` ao invés de `!isPresent()`

### 🟢 Baixa (Refinamentos)
10. ⚠️ Considerar Virtual Threads (verificar compatibilidade Android)
11. ✅ Usar `var` quando apropriado
12. ✅ Melhorar tratamento de exceções

---

## 🛠️ Plano de Ação Sugerido

### Fase 1: Configuração (1-2 horas)
- [ ] Atualizar `sourceCompatibility` e `targetCompatibility` para Java 21
- [ ] Testar build completo
- [ ] Verificar se `coreLibraryDesugaringEnabled` ainda é necessário

### Fase 2: Records (2-4 horas)
- [ ] Converter `FeedResult` para Record
- [ ] Converter `PostCluster` para Record
- [ ] Identificar e converter outras classes candidatas
- [ ] Executar testes para garantir compatibilidade

### Fase 3: Collections Modernas (3-5 horas)
- [ ] Substituir `get(0)` por `getFirst()`
- [ ] Substituir `get(size()-1)` por `getLast()`
- [ ] Expandir uso de `List.of()`, `Set.of()`, `Map.of()`
- [ ] Usar Sequenced Collections onde apropriado

### Fase 4: Strings e Text Blocks (2-3 horas)
- [ ] Identificar strings multi-linha
- [ ] Converter para Text Blocks
- [ ] Usar `String.formatted()` onde apropriado

### Fase 5: Refinamentos (2-4 horas)
- [ ] Melhorar pattern matching
- [ ] Usar `Optional.isEmpty()`
- [ ] Aplicar outras melhorias menores

---

## 📝 Notas Importantes

### Compatibilidade Android
- Java 21 features estão disponíveis através do toolchain
- Algumas features podem não estar disponíveis em runtime Android (depende da versão)
- `coreLibraryDesugaringEnabled` pode ser necessário para algumas APIs

### Testes
- **Sempre** executar testes após cada mudança
- Verificar comportamento em diferentes versões do Android
- Monitorar performance

### Migração Gradual
- Não precisa fazer tudo de uma vez
- Priorizar mudanças de alto impacto
- Fazer commits pequenos e testáveis

---

## 🔗 Referências

- [Java 21 Release Notes](https://openjdk.org/projects/jdk/21/)
- [JEP 441: Pattern Matching for switch](https://openjdk.org/jeps/441)
- [JEP 431: Sequenced Collections](https://openjdk.org/jeps/431)
- [JEP 394: Pattern Matching for instanceof](https://openjdk.org/jeps/394)
- [JEP 395: Records](https://openjdk.org/jeps/395)
- [JEP 378: Text Blocks](https://openjdk.org/jeps/378)

---

**Última atualização:** 2024  
**Status:** 🟡 Pronto para implementação  
**Prioridade:** Alta - Modernização importante para manter código atualizado

